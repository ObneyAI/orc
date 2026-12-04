(ns ai.obney.orc.ontology.learning-write-from-delta-test
  "A learning decision writes the learning ontology from ORC's decision events alone
   (LearningWritesFollowFromDecisions): every concept and relationship identifier it names
   is derived from those events, the same way on the live path and in a replay; a retracted
   relationship is never named again; and a decision reads no claim back before it writes,
   so its cost does not grow with the claims its target holds.

   The written learning ontology is the one the read-back writes, in everything but its
   identifiers: `golden.edn` holds what the code before this change wrote for the scenarios
   below, compared here by URI, class, label, description, attributes, predicate and
   endpoints."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands :as commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.separation-oracle-fold :as fold]
            [ai.obney.orc.ontology.test-support.legacy-history :as legacy-history]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.protocol :as store-protocol]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.set :as set]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.walk :as walk]))

(def ^:private category :cognitect.anomalies/category)
(def ^:private lid learning/learning-ontology-id)

;; --- Harness ---

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/learning-write-from-delta-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (doseq [f (reverse (file-seq (java.io.File. ^String (::cache-dir ctx))))] (.delete ^java.io.File f)))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- uid
  "A fixed identifier, so a scenario names the same targets, commands and episodes on every run."
  [n]
  (java.util.UUID/fromString (format "00000000-0000-4000-8000-%012d" n)))

(defn- stamp
  "A fixed command timestamp, one minute after the one before."
  [i]
  (.plusMinutes (java.time.OffsetDateTime/parse "2026-01-01T00:00:00Z") (long i)))

(defn- body [summary & {:as extra}]
  (merge {:capabilities ["a capability"] :strengths [] :weaknesses [] :representative-uses ["a use"]
          :avoid-when ["a guard"] :summary summary :version 1 :consolidated-from-event-count 0}
         extra))

(defn- graph-free-events
  "The learning events of the tenant's store: ORC's own, without the library's."
  [ctx]
  (into [] (remove #(or (contains? lib/graph-event-types (:event/type %)) (= :grain/tx (:event/type %))))
        (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))

;; --- Scenario ---

(defn- live-scenario!
  "Drive every write path of a learning decision through the real commands, in a fixed
   order with fixed identifiers: claims added, supported, edited (its kind changed, and
   changed back), contradicted to retirement; a history of wholesale bodies, recorded before
   the first decision and replayed by the cutover, with an observed tree moved between tree
   classes and back, which holds the scenario positions its bodies held; a behavior and a domain family minted, the behavior with
   its claims and then the shells it composes into, the family with a birth claim; a target merged into another after a kind change and edited again; a target
   deleted and decided again (those two only when `lifecycle?`, which a replay of the log
   does not reproduce). Returns the identifier the minted behavior was given."
  ([ctx] (live-scenario! ctx {:lifecycle? true}))
  ([ctx {:keys [lifecycle?]}]
  (let [n (atom 0)
        cmd! (fn [name params]
               (let [i (swap! n inc)
                     result (cp/process-command
                             (assoc ctx :command (merge {:command/name name :command/id (uid (+ 1000 i))
                                                         :command/timestamp (stamp i)}
                                                        params)))]
                 (when (category result)
                   (throw (ex-info "scenario command failed" {:command name :params params :result result})))
                 result))
        episode! (fn []
                   (let [i (swap! n inc) sheet (uid (+ 2000 i)) tick (uid (+ 3000 i))]
                     (cmd! :evaluation/record-judge-score
                           {:sheet-id sheet :node-id (uid (+ 4000 i)) :tick-id tick :judge-name "coding-outcome"
                            :judge-config {} :score 0.8 :dimensions []
                            :feedback (str "The turn applied the edit to src/util.clj and the verification "
                                           "command exited 0, so the assessment is grounded in the observed "
                                           "diff and command output.")})
                     [sheet tick]))
        deltas! (fn [target deltas]
                  (cmd! :living-description/record-claim-deltas
                        {:granularity :tree-class :target-identifier target :deltas (vec deltas)
                         :evidence-event-count 0
                         :claim-set-version (ontology/get-claim-set-version ctx :tree-class target)}))
        add! (fn [target kind content]
               (deltas! target [{:operation :add :kind kind :content content :context-guard nil
                                 :recommendation nil :episodes [] :from-legacy-corpus false
                                 :evidence-basis :classification-signature}]))
        claim-id (fn [target content]
                   (:claim-id (first (filter #(= content (:content %)) (ontology/get-claims ctx :tree-class target)))))
        revise! (fn [op target content kind new-content new-kind]
                  (deltas! target [{:operation op :target-claim (claim-id target content) :kind new-kind
                                    :content new-content :episodes [(episode!)] :from-legacy-corpus false}]))
        retire! (fn [target content kind]
                  (loop [guard 0]
                    (when (and (< guard 10) (claim-id target content))
                      (revise! :contradict target content kind content kind)
                      (recur (inc guard)))))
        t1 (uid 1) t2 (uid 2) source (uid 3) survivor (uid 4) doomed (uid 5) family (uid 6)
        parent-1 (uid 11) parent-2 (uid 12) other-behavior (uid 13) shell (uid 14) second-shell (uid 15)
        fingerprint "sha-fixed" parent-behavior "parent-behavior-fixed"
        history [[:node-type :llm (body "llm node type")]
                 [:tree-class t2 (body "a tree class")]
                 [:tree-fingerprint fingerprint (body "an observed tree" :parent-tree-id parent-1
                                                      :behavioral-subtree-ids [other-behavior])]
                 [:tree-fingerprint fingerprint (body "an observed tree" :parent-tree-id parent-2 :version 2
                                                      :behavioral-subtree-ids [other-behavior])]
                 [:tree-fingerprint fingerprint (body "an observed tree" :parent-tree-id parent-1 :version 3
                                                      :behavioral-subtree-ids [other-behavior])]]]
    (legacy-history/append-whole-bodies! ctx history)
    (ontology/cut-over! ctx)
    (add! t1 :strength "Reads a spreadsheet.")
    (add! t1 :capability "Posts invoices.")
    (add! t1 :guard "Avoid when offline.")
    (revise! :support t1 "Reads a spreadsheet." :strength "Reads a spreadsheet." :strength)
    (revise! :edit t1 "Reads a spreadsheet." :strength "Reads a spreadsheet slowly." :weakness)
    (revise! :edit t1 "Reads a spreadsheet slowly." :weakness "Reads a spreadsheet." :strength)
    (revise! :edit t1 "Posts invoices." :capability "Posts supplier invoices." :capability)
    (retire! t1 "Avoid when offline." :guard)
    (add! t1 :weakness "Struggles with scanned pages.")
    (swap! n + (count history))
    (let [minted (cmd! :classification/mint-behavioral-subtree
                       {:name "reads a spreadsheet" :parent-behavior parent-behavior
                        :body (body "a minted behavior" :composes-into [shell]) :provenance :agent-minted})
          behavior (some #(when (= :classification/behavioral-subtree-minted (:event/type %)) (:target-id %))
                         (:command-result/events minted))]
      (cmd! :living-description/set-target-metadata
            {:granularity :tree-fingerprint :target-identifier behavior
             :metadata {:composes-into [shell second-shell]}})
      (cmd! :classification/mint-domain-child
            {:parent-tree-id t2 :child-tree-id family :domain-label "marathon training plan"
             :birth-description "Plans marathon training from a runner's history."})
      (add! family :capability "Plans a marathon block.")
      (add! source :capability "Reconciles payments.")
      (add! source :strength "Flags duplicate payments.")
      (add! survivor :capability "Posts supplier invoices.")
      (revise! :edit source "Reconciles payments." :capability "Reconciles payments." :guard)
      (when lifecycle?
        (cmd! :living-description/merge-targets
              {:granularity :tree-class :source-identifier source :survivor-identifier survivor}))
      (revise! :edit (if lifecycle? survivor source) "Reconciles payments." :guard "Reconciles payments." :capability)
      (add! survivor :weakness "Misses partial payments.")
      (add! doomed :capability "A claim of a target to delete.")
      (when lifecycle?
        (cmd! :living-description/delete-target {:granularity :tree-class :target-identifier doomed}))
      (add! doomed :capability "A claim of the target decided again.")
      {:behavior (str behavior)}))))

(defn- replay-scenario!
  "A frozen history recorded before the learning ontology existed, cut over."
  [ctx file]
  (let [{:keys [events]} (fold/read-scenario-string
                          (slurp (io/resource (str "ai/obney/orc/ontology/fixtures/separation_oracle/" file))))]
    (store-protocol/append (:event-store ctx) {:tenant-id (:tenant-id ctx) :events (vec events)})
    (let [result (ontology/cut-over! ctx)]
      (when (category result) (throw (ex-info "cutover failed" {:file file :result result})))
      {})))

;; --- Ontology value ---

(def ^:private iso-instant #"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?(Z|[+-]\d{2}:\d{2})")

(defn- claim-substitutions
  "A stable name for every claim identifier a store minted for itself: by the target that
   holds the claim and the claim's creation position."
  [concepts relationships]
  (let [holder (into {} (comp (filter #(contains? (set (conj (vals learning/claim-properties)
                                                              learning/description-claim-property))
                                                  (:predicate %)))
                              (map (juxt :target-uri :source-uri)))
                     relationships)
        claims (filter #(= learning/learning-claim-class (:entity-type %)) concepts)
        ordered (sort-by (juxt #(str (get holder (:uri %))) #(get-in % [:attributes :position])) claims)]
    (into {} (map-indexed (fn [i c] [(str (get-in c [:attributes :claim-id])) (str "claim-" i)])) ordered)))

(defn- normalized
  "`x` with every timestamp replaced and every substituted identifier renamed."
  [x substitutions]
  (let [rename (fn [s] (-> (reduce (fn [s [from to]] (str/replace s from to)) s
                                   (sort-by (comp - count key) substitutions))
                           (str/replace iso-instant "<instant>")))]
    (walk/postwalk (fn [v] (cond (string? v) (rename v)
                                 (instance? java.time.temporal.TemporalAccessor v) "<instant>"
                                 :else v))
                   x)))

(defn- ontology-value
  "Every concept and relationship of the tenant's learning ontology, without identifiers:
   `{:concepts #{...} :relationships #{...}}`."
  ([ctx] (ontology-value ctx {}))
  ([ctx substitutions]
   (let [concepts (vec (lib/get-concepts ctx {:ontology-id lid}))
         relationships (vec (lib/get-relationships ctx lid))
         substitutions (merge (claim-substitutions concepts relationships) substitutions)]
     (normalized
      {:concepts (into #{} (map #(select-keys % [:uri :entity-type :label :description :attributes])) concepts)
       :relationships (into #{} (map (juxt :source-uri :predicate :target-uri)) relationships)}
      substitutions))))

(def ^:private replayed-scenarios
  ["a-consolidator-claim-path.edn" "b-legacy-backfill.edn" "c-classification-time-deltas.edn"
   "d-emitted-tree-enrichment-and-corroboration.edn" "e-claim-lifecycle-edges.edn"
   "f-wholesale-bodies-mints-and-seeds.edn" "g-interleaved-targets-history.edn"])

(defn golden-data
  "What the scenarios write, as `ontology-value` shapes it: the live scenario, and each
   frozen history cut over. Captured from the code before this change into `golden.edn`."
  []
  {:live (with-ctx [ctx]
           (let [{:keys [behavior]} (live-scenario! ctx)]
             (ontology-value ctx {behavior "<minted-behavior>"})))
   :cut-over (into (sorted-map)
                   (map (fn [file] (with-ctx [ctx] (replay-scenario! ctx file) [file (ontology-value ctx)])))
                   replayed-scenarios)})

(defn- golden []
  (edn/read-string (slurp (io/resource "ai/obney/orc/ontology/fixtures/learning_write_from_delta/golden.edn"))))

;; --- Equivalence ---

(defn- differences
  "What `expected` holds and `actual` does not, and the reverse, for each part of an ontology value."
  [expected actual]
  (into {} (keep (fn [part]
                   (let [missing (set/difference (get expected part) (get actual part))
                         extra (set/difference (get actual part) (get expected part))]
                     (when (or (seq missing) (seq extra)) [part {:missing missing :extra extra}]))))
        [:concepts :relationships]))

(deftest every-live-write-path-writes-the-ontology-the-read-back-wrote
  (let [expected (:live (golden))]
    (is (seq (:concepts expected)) "the golden holds the live scenario")
    (with-ctx [ctx]
      (let [{:keys [behavior]} (live-scenario! ctx)]
        (is (empty? (differences expected (ontology-value ctx {behavior "<minted-behavior>"}))))))))

(deftest a-cutover-writes-the-ontology-the-read-back-wrote
  (doseq [file replayed-scenarios]
    (testing file
      (let [expected (get-in (golden) [:cut-over file])]
        (is (seq (:concepts expected)) "the golden holds the cutover")
        (with-ctx [ctx]
          (replay-scenario! ctx file)
          (is (empty? (differences expected (ontology-value ctx)))))))))

;; --- Derived identifiers ---

(defn- identifiers
  "The library identifier of every concept and relationship of the learning ontology."
  [ctx]
  {:concepts (into {} (map (juxt :uri :concept-id)) (lib/get-concepts ctx {:ontology-id lid}))
   :relationships (into {} (map (juxt (juxt :source-uri :predicate :target-uri) :relationship-id))
                        (lib/get-relationships ctx lid))})

(defn- decision-log-identifiers
  "A log of every decision a replay reproduces, driven live: the identifiers the live path
   named and the events it recorded."
  []
  (with-ctx [ctx]
    (live-scenario! ctx {:lifecycle? false})
    [(identifiers ctx) (graph-free-events ctx)]))

(defn- differing
  "The keys of one identifier map whose identifier the other names otherwise, or not at all."
  [expected actual]
  (into #{} (remove (fn [k] (= (get expected k) (get actual k)))) (set/union (set (keys expected)) (set (keys actual)))))

(deftest the-same-decision-log-names-the-same-identifiers-live-and-replayed
  (let [[live events] (decision-log-identifiers)]
    (is (seq (:relationships live)) "the live path wrote relationships to compare")
    (testing "through learning-replay!"
      (with-ctx [fresh]
        (is (not (category (ontology/learning-replay! fresh events))))
        (let [replayed (identifiers fresh)]
          (is (zero? (count (differing (:concepts live) (:concepts replayed)))) "concepts named otherwise")
          (is (zero? (count (differing (:relationships live) (:relationships replayed))))
              "relationships named otherwise"))))
    (testing "through the cutover of a tenant whose history this is"
      (with-ctx [fresh]
        (store-protocol/append (:event-store fresh)
                               {:tenant-id (:tenant-id fresh)
                                :events (into [] (remove #(= :living-description/learning-history-replayed (:event/type %)))
                                              events)})
        (let [result (ontology/cut-over! fresh)
              replayed (identifiers fresh)]
          (is (not (category result)) (pr-str result))
          (is (zero? (count (differing (:concepts live) (:concepts replayed)))) "concepts named otherwise")
          (is (zero? (count (differing (:relationships live) (:relationships replayed))))
              "relationships named otherwise"))))))

(deftest a-claim-whose-kind-changes-and-changes-back-is-written-without-a-retired-identifier-error
  (with-ctx [ctx]
    (let [target (uid 1) n (atom 0)
          cmd! (fn [params]
                 (let [i (swap! n inc)
                       result (cp/process-command
                               (assoc ctx :command
                                      (merge {:command/name :living-description/record-claim-deltas
                                              :command/id (uid (+ 500 i)) :command/timestamp (stamp i)
                                              :granularity :tree-class :target-identifier target
                                              :evidence-event-count 0
                                              :claim-set-version (ontology/get-claim-set-version ctx :tree-class target)}
                                             params)))]
                   (is (not (category result)) (pr-str result))
                   result))
          episode! (fn []
                     (let [i (swap! n inc)]
                       (cp/process-command
                        (assoc ctx :command
                               {:command/name :evaluation/record-judge-score :command/id (uid (+ 500 i))
                                :command/timestamp (stamp i) :sheet-id (uid (+ 600 i)) :node-id (uid (+ 700 i))
                                :tick-id (uid (+ 800 i)) :judge-name "coding-outcome" :judge-config {}
                                :score 0.8 :dimensions []
                                :feedback (str "The turn applied the edit to src/util.clj and the verification "
                                               "command exited 0, so the assessment is grounded in the observed "
                                               "diff and command output.")}))
                       [(uid (+ 600 i)) (uid (+ 800 i))]))]
      (cmd! {:deltas [{:operation :add :kind :strength :content "Reads a spreadsheet." :context-guard nil
                       :recommendation nil :episodes [] :from-legacy-corpus false
                       :evidence-basis :classification-signature}]})
      (let [claim-id (:claim-id (first (ontology/get-claims ctx :tree-class target)))
            holder-kinds #(into #{} (comp (filter (fn [r] (str/starts-with? (:target-uri r) "claim:")))
                                          (map :predicate))
                                (lib/get-relationships ctx lid {:concept (logic/learning-target-uri :tree-class target)
                                                                 :direction :outgoing}))]
        (doseq [kind [:weakness :strength :weakness :guard :strength]]
          (cmd! {:deltas [{:operation :edit :target-claim claim-id :kind kind :content "Reads a spreadsheet."
                           :episodes [(episode!)] :from-legacy-corpus false}]})
          (is (= #{(get learning/claim-properties kind)} (holder-kinds))
              "the claim is linked to its target by the relationship of its current kind alone"))))))

;; --- No read-back ---

(defn- claim-deltas!
  "Record `deltas` on a tree class as a command with a fixed identity, and return the result."
  [ctx target i deltas]
  (cp/process-command
   (assoc ctx :command {:command/name :living-description/record-claim-deltas
                        :command/id (uid (+ 9000 i)) :command/timestamp (stamp i)
                        :granularity :tree-class :target-identifier target :deltas (vec deltas)
                        :evidence-event-count 0
                        :claim-set-version (ontology/get-claim-set-version ctx :tree-class target)})))

(defn- add-delta [content]
  {:operation :add :kind :strength :content content :context-guard nil :recommendation nil
   :episodes [] :from-legacy-corpus false :evidence-basis :classification-signature})

(def ^:private link-predicates #{"skos:broader" learning/composes-into-property learning/instance-of-property})

(deftest a-claim-decision-reads-none-of-its-targets-claims-back
  (with-ctx [ctx]
    (let [target (uid 1) reads (atom [])
          record (fn [k f] (fn [& args] (swap! reads conj [k (vec (rest args))]) (apply f args)))
          original-relationships lib/get-relationships
          original-concepts lib/get-concepts
          original-representation ai.obney.orc.ontology.core.read-models/read-representation]
      (dotimes [i 5] (is (not (category (claim-deltas! ctx target (inc i) [(add-delta (str "claim " i))])))))
      (with-redefs [lib/get-relationships (record :get-relationships original-relationships)
                    lib/get-concepts (record :get-concepts original-concepts)
                    ai.obney.orc.ontology.core.read-models/read-representation
                    (record :read-representation original-representation)]
        (testing "adding a claim to a target that holds five"
          (is (not (category (claim-deltas! ctx target 6 [(add-delta "claim 5")]))))
          (is (= [] @reads) "no relationship, concept or representation read of the target's claims")))
      (testing "the claim is written all the same"
        (is (= 6 (count (ontology/get-claims ctx :tree-class target))))
        (is (= 6 (count (filter #(str/starts-with? (:uri %) "claim:") (lib/get-concepts ctx {:ontology-id lid})))))))))

;; --- Cost ---

(defn- history-read?
  "Whether `query` reads one target's own learning history, by the claim-target tag."
  [query]
  (boolean (and (map? query) (some #(= :claim-target (first %)) (:tags query)))))

(defn- decision-work
  "What each of `n` claim decisions does, one after another, on one tree class, as counts: the
   event-store reads and appends it makes; the events those reads return, those of the target's
   own history apart from the rest; and the calls it makes of the ontology library's public
   interface. It is the decision's own work: the claim-set version its command carries is read
   before the count starts."
  [ctx target n]
  (let [counts (atom {})
        tally! (fn [counter by] (swap! counts update counter (fnil + 0) by))
        real-read es/read
        real-append es/append
        library-fns (into {} (filter (comp fn? deref val)) (ns-publics 'ai.obney.ontology.interface))]
    (with-redefs [es/read (fn [store query]
                            (let [rows (into [] (real-read store query))]
                              (tally! :reads 1)
                              (tally! (if (history-read? query) :history-events-read :other-events-read)
                                      (count rows))
                              rows))
                  es/append (fn [store args]
                              (tally! :appends 1)
                              (real-append store args))]
      (with-redefs-fn (into {} (map (fn [[_ v]]
                                      (let [f @v]
                                        [v (fn [& args] (tally! :library-calls 1) (apply f args))])))
                            library-fns)
        (fn []
          (vec (for [i (range n)]
                 (let [command {:command/name :living-description/record-claim-deltas
                                :command/id (uid (+ 9000 i)) :command/timestamp (stamp i)
                                :granularity :tree-class :target-identifier target
                                :deltas [(add-delta (str "claim " i))] :evidence-event-count 0
                                :claim-set-version (ontology/get-claim-set-version ctx :tree-class target)}]
                   (reset! counts {})
                   (let [result (cp/process-command (assoc ctx :command command))]
                     (is (not (category result)) (pr-str result))
                     (merge {:reads 0 :appends 0 :history-events-read 0 :other-events-read 0 :library-calls 0}
                            @counts))))))))))

(deftest a-claim-decision-costs-the-same-for-a-targets-next-forty-claims-as-for-its-first-forty
  (with-ctx [ctx]
    (decision-work ctx (uid 90) 15)
    (let [work (decision-work ctx (uid 100) 80)
          first-forty (subvec work 0 40)
          next-forty (subvec work 40 80)
          constant-work [:reads :appends :other-events-read :library-calls]]
      (println "work of claims 1-40: first decision" (select-keys (first first-forty) constant-work)
               "; the other thirty-nine" (vec (distinct (map #(select-keys % constant-work) (rest first-forty)))))
      (println "work of claims 41-80:" (vec (distinct (map #(select-keys % constant-work) next-forty))))
      (println "history events read, claims 1-40:" (mapv :history-events-read first-forty)
               "claims 41-80:" (mapv :history-events-read next-forty))
      (doseq [counter constant-work]
        (is (pos? (reduce + (map counter work))) (str "the " (name counter) " counter saw something")))
      (doseq [counter constant-work]
        (is (apply = (map counter (rest work)))
            (str "after the first decision, every decision makes the same " (name counter) ": "
                 (mapv counter work))))
      (doseq [[counter ceiling] {:reads 17 :appends 1 :other-events-read 21 :library-calls 3}]
        (is (<= (apply max (map counter work)) ceiling)
            (str "no decision makes more " (name counter) " than " ceiling " (what one costs today): "
                 (mapv counter work))))
      (is (every? zero? (map :history-events-read work))
          "a decision reads none of its target's recorded claim history: its version comes from the read model and its guard covers only what is recorded after the position it read"))))

;; --- Batches ---

(deftest two-decisions-in-one-append-that-flip-a-claims-kind-and-back-leave-a-later-change-nameable
  (with-ctx [ctx]
    (let [target (uid 1)
          holder-kinds #(into #{} (comp (filter (fn [r] (str/starts-with? (:target-uri r) "claim:")))
                                        (map :predicate))
                              (lib/get-relationships ctx lid {:concept (logic/learning-target-uri :tree-class target)
                                                               :direction :outgoing}))
          edit-event (fn [claim-id kind version]
                       (es/->event {:type :living-description/claim-deltas-recorded
                                    :tags #{[:claim-target (logic/claim-target-uuid :tree-class target)]}
                                    :body {:granularity :tree-class :target-identifier target
                                           :deltas [{:operation :edit :target-claim claim-id :kind kind
                                                     :content "Reads a spreadsheet." :episodes []
                                                     :from-legacy-corpus false}]
                                           :evidence-event-count 0 :claim-set-version version :claim-ids [nil]
                                           :recorded-at "2026-01-01T00:00:00Z"}}))]
      (is (not (category (claim-deltas! ctx target 1 [(assoc (add-delta "Reads a spreadsheet.") :kind :strength)]))))
      (let [claim-id (:claim-id (first (ontology/get-claims ctx :tree-class target)))
            events [(edit-event claim-id :weakness 1) (edit-event claim-id :strength 2)]
            prepared (commands/learning-writes ctx events)]
        (is (not (category prepared)) (pr-str prepared))
        (is (not (category (es/append (:event-store ctx)
                                      {:tenant-id (:tenant-id ctx)
                                       :events (into events (:command-result/events prepared))
                                       :cas (:command-result/cas prepared)}))))
        (is (= #{(get learning/claim-properties :strength)} (holder-kinds)))
        (let [later (cp/process-command
                     (assoc ctx :command
                            {:command/name :living-description/record-claim-deltas
                             :command/id (uid 9100) :command/timestamp (stamp 9)
                             :granularity :tree-class :target-identifier target :evidence-event-count 0
                             :claim-set-version (ontology/get-claim-set-version ctx :tree-class target)
                             :deltas [{:operation :edit :target-claim claim-id :kind :guard
                                       :content "Reads a spreadsheet." :episodes []
                                       :from-legacy-corpus false :evidence-basis :classification-signature}]}))]
          (is (not (category later)) (pr-str later))
          (is (= #{(get learning/claim-properties :guard)} (holder-kinds))))))))
