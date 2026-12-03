(ns ai.obney.orc.ontology.learning-live-path-test
  "Slice 27b: every ORC command that records a learning decision also writes the
   learning ontology in the same append. The real commands are driven on a fresh
   in-memory store and the learning ontology is compared with today's fold of the events
   the store actually holds."
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.ontology.interface]
            [ai.obney.orc.ontology.core.learning-ontology]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]))

(defn- fresh-ctx
  "A fresh in-memory store and cache with only the sheet tick processors running, so a
   stubbed reflection can execute and nothing else reacts asynchronously."
  []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/learning-live-path-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
        base-ctx {:event-store event-store :cache cache :tenant-id (random-uuid)
                  :event-pubsub ps
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  ::cache-dir cache-dir}
        sheet-processors (filter (fn [[n _]] (= "sheet" (namespace n)))
                                 @tp/processor-registry*)
        started (reduce (fn [acc [n {:keys [handler-fn topics]}]]
                          (assoc acc n (tp/start {:event-pubsub ps :topics topics
                                                  :handler-fn handler-fn
                                                  :context base-ctx})))
                        {} sheet-processors)]
    (rmp/l1-clear!)
    (assoc base-ctx :processors started)))

(defn- stop-ctx [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [e (:event-store ctx)] (es/stop e))
  (rmp/l1-clear!)
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f) (doseq [c (.listFiles f)] (.delete c)) (.delete f)))))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defmacro ^:private with-reflection [ops & body]
  `(with-redefs [llm/predict (fn [& _#]
                               {:outputs {:operations ~ops}
                                :usage {:total-tokens 1} :model "stub"})]
     ~@body))

(defn- command!
  ([ctx name params] (command! ctx name params (random-uuid)))
  ([ctx name params command-id]
   (cp/process-command
    (assoc ctx :command
           (merge {:command/name name
                   :command/id command-id
                   :command/timestamp (time/now)}
                  params)))))

(defn- observe! [ctx tree-class-id]
  (let [sheet-id (random-uuid) tick-id (random-uuid)]
    (command! ctx :ontology/assign-task-class
              {:source-sheet-id sheet-id :source-tick-id tick-id
               :source-node-id (random-uuid)
               :assigned-tree-id tree-class-id :confidence 0.95
               :top-candidates [] :reasoning "live path observation"
               :was-fresh-mint? false})
    (command! ctx :evaluation/record-judge-score
              {:sheet-id sheet-id :node-id (random-uuid) :tick-id tick-id
               :judge-name "coding-outcome" :judge-config {} :score 0.8
               :feedback (str "The turn applied the edit to src/util.clj and the "
                              "verification command exited 0, so the assessment is "
                              "grounded in the observed diff and command output.")
               :dimensions []})
    [sheet-id tick-id]))

(defn- with-window! [ctx tree-class-id n]
  (mapv (fn [_] (observe! ctx tree-class-id)) (range n)))

(defn- claim-id-of [ctx target content]
  (:claim-id (first (filter #(= content (:content %))
                            (ontology/get-claims ctx :tree-class target)))))

(defn- consolidate! [ctx target ops]
  (with-reflection ops
    (processors/consolidate! ctx :tree-class target)))

(defn- record-deltas!
  ([ctx target deltas]
   (record-deltas! ctx target deltas (ontology/get-claim-set-version ctx :tree-class target)))
  ([ctx target deltas version]
   (command! ctx :ontology/record-claim-deltas
             {:granularity :tree-class :target-identifier target
              :deltas (vec deltas) :evidence-event-count 0
              :claim-set-version version})))

(defn- judged-delta [op kind content episodes & {:as extra}]
  (merge {:operation op :kind kind :content content :episodes (vec episodes)
          :from-legacy-corpus false :evidence-basis :judged-occurrences}
         extra))

(defn- wholesale-body [summary & {:as extra}]
  (merge {:capabilities ["a capability"] :strengths [] :weaknesses []
          :representative-uses ["a use"] :avoid-when ["a guard"]
          :summary summary :version 1 :consolidated-from-event-count 0}
         extra))

(defn- append-whole-body!
  "Append the whole-body decision of a tree class as an ORC that predates the claim fence
   committed it: the decision event with its learning-ontology writes, in one append. The
   command refuses a tree class that holds claims."
  [ctx target body]
  (let [event (es/->event
               {:type :living-description/tree-description-updated
                :tags #{[:description-target (logic/stable-uuid-from (str "tree-class:" target))]}
                :body {:target-type :tree-class :target-id target :body body
                       :recorded-at (logic/now-str)}})
        prepared (ontology/learning-writes ctx [event])]
    (es/append (:event-store ctx)
               {:tenant-id (:tenant-id ctx)
                :events (into [event] (:command-result/events prepared))
                :cas (:command-result/cas prepared)})))

(defn- store-events [ctx]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))

(defn- folded-targets
  "Today's fold of the learning events the store actually holds: each target's value."
  [ctx]
  (let [state (logic/descriptions
               {} (filter #(contains? (set/union logic/description-events logic/claim-events logic/metadata-events)
                                      (:event/type %))
                          (store-events ctx)))]
    (into {} (for [[granularity by-id] state
                   [target-id node] by-id]
               [[granularity target-id] (logic/description-value node)]))))

(defn- refused-whole-body?
  "Whether a whole-body command was refused because its tree class holds claims: `incorrect`,
   naming the claims, and recorded nowhere."
  [result]
  (and (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category result))
       (boolean (re-find #"holds claims" (str (:cognitect.anomalies/message result))))
       (empty? (:command-result/events result))))

(defn- drive-every-write-path!
  "Consolidator claim path, a retirement at exhausted support, a wholesale body at each
   granularity and a wholesale body refused for a claim-backed target."
  [ctx]
  (let [a (random-uuid) r (random-uuid) g (random-uuid)
        sheet (random-uuid) node (random-uuid)]
    (with-window! ctx a 3)
    (consolidate! ctx a [{:operation :add :kind :weakness :content "claims success on an empty diff"}
                         {:operation :add :kind :strength :content "verifies with a real command"}
                         {:operation :add :kind :capability :content "edits clojure source files"}])
    (with-window! ctx a 2)
    (consolidate! ctx a [{:operation :support :target-claim (claim-id-of ctx a "verifies with a real command")}
                         {:operation :contradict :target-claim (claim-id-of ctx a "claims success on an empty diff")}
                         {:operation :edit :kind :guard
                          :target-claim (claim-id-of ctx a "edits clojure source files")
                          :content "do not use for non-clojure source files"
                          :context-guard "the task names a non-clojure language"}])
    (let [[e1 e2 e3] (with-window! ctx r 3)]
      (record-deltas! ctx r [(judged-delta :add :weakness "loops on ambiguous tasks" [e1])])
      (record-deltas! ctx r [(judged-delta :contradict :weakness "loops on ambiguous tasks" [e2]
                                           :target-claim (claim-id-of ctx r "loops on ambiguous tasks"))])
      (record-deltas! ctx r [(judged-delta :contradict :weakness "loops on ambiguous tasks" [e3]
                                           :target-claim (claim-id-of ctx r "loops on ambiguous tasks"))]))
    (command! ctx :ontology/record-node-type-description {:target-id :llm :body (wholesale-body "llm node type")})
    (command! ctx :ontology/record-node-type-description
              {:target-id :llm :body (wholesale-body "llm node type, revised" :version 2)})
    (command! ctx :ontology/record-node-instance-description
              {:target-id [sheet node] :body (wholesale-body "one llm node instance")})
    (command! ctx :ontology/record-tree-description
              {:target-id "sha-structural-1" :body (wholesale-body "a structural fingerprint")})
    (command! ctx :ontology/record-tree-class-description
              {:target-id (random-uuid) :body (wholesale-body "a tree-class")})
    (command! ctx :ontology/mint-behavioral-subtree
              {:name "live-path-minted-behavior"
               :parent-behavior "bf47c816-2833-320e-9fbd-6ae109275ab0"
               :body (wholesale-body "a minted subbehavior")
               :provenance :agent-minted})
    (with-window! ctx g 2)
    (consolidate! ctx g [{:operation :add :kind :strength :content "g first strength"}])
    (is (refused-whole-body? (command! ctx :ontology/record-tree-class-description
                                       {:target-id g :body (wholesale-body "wholesale over a claim-backed body" :version 9)})))
    (with-window! ctx g 1)
    (consolidate! ctx g [{:operation :support :target-claim (claim-id-of ctx g "g first strength")}])
    (is (refused-whole-body? (command! ctx :ontology/record-tree-class-description
                                       {:target-id g :body (wholesale-body "wholesale again" :version 12)})))))

(deftest the-live-path-writes-the-folds-value
  (with-ctx [ctx]
    (drive-every-write-path! ctx)
    (let [folded (folded-targets ctx)]
      (is (= 8 (count folded)) "every driven target is folded")
      (doseq [[[granularity target-id] value] folded]
        (is (= value (ontology/learning-description ctx granularity target-id))
            (str "the learning ontology holds the fold's value for " granularity " " target-id))))))

(defn- events-of-type [ctx type]
  (filterv #(= type (:event/type %)) (store-events ctx)))

(defn- tx-holding
  "The `:grain/tx` marker of the append that committed the event with `event-id`."
  [ctx event-id]
  (first (filter #(contains? (set (:event-ids %)) event-id)
                 (events-of-type ctx :grain/tx))))

(deftest a-claim-decision-and-its-learning-writes-share-one-append
  (with-ctx [ctx]
    (let [t (random-uuid)
          [e1 e2] (with-window! ctx t 2)]
      (record-deltas! ctx t [(judged-delta :add :strength "pastes the output" [e1])])
      (record-deltas! ctx t [(judged-delta :support :strength "pastes the output" [e2]
                                           :target-claim (claim-id-of ctx t "pastes the output"))])
      (let [decisions (events-of-type ctx :living-description/claim-deltas-recorded)
            by-id (into {} (map (juxt :event/id identity)) (store-events ctx))]
        (is (= 2 (count decisions)))
        (doseq [decision decisions
                :let [tx (tx-holding ctx (:event/id decision))
                      others (remove #{(:event/id decision)} (:event-ids tx))]]
          (is (some? tx) "the decision event sits in one append")
          (is (seq others) "the learning ontology's events are in that same append")
          (is (every? #(not= :living-description/claim-deltas-recorded (:event/type (by-id %))) others)
              "and nothing else that ORC recorded"))))))

(deftest a-wholesale-decision-and-its-learning-writes-share-one-append
  (with-ctx [ctx]
    (command! ctx :ontology/record-tree-class-description
              {:target-id (random-uuid) :body (wholesale-body "first")})
    (command! ctx :ontology/record-tree-class-description
              {:target-id (random-uuid) :body (wholesale-body "second")})
    (doseq [decision (events-of-type ctx :living-description/tree-description-updated)
            :let [tx (tx-holding ctx (:event/id decision))]]
      (is (< 1 (count (:event-ids tx))) "the body event and its learning writes are one append"))))

(deftest claim-identities-are-known-before-commit
  (let [target (random-uuid)
        command-id (random-uuid)
        command-timestamp (time/now)
        drive (fn []
                (with-ctx [ctx]
                  (let [[e1 e2] (with-window! ctx target 2)]
                    (command! ctx :ontology/record-claim-deltas
                              {:granularity :tree-class :target-identifier target
                               :deltas [(judged-delta :add :strength "first" [e1])
                                        (judged-delta :add :guard "second" [e1])]
                               :evidence-event-count 0 :claim-set-version 0
                               :command/timestamp command-timestamp}
                              command-id)
                    (let [recorded (first (events-of-type ctx :living-description/claim-deltas-recorded))
                          ids (:claim-ids recorded)
                          first-id (claim-id-of ctx target "first")
                          support-before (:support (first (filter #(= "first" (:content %))
                                                                  (:claims (ontology/learning-description ctx :tree-class target)))))]
                      (command! ctx :ontology/record-claim-deltas
                                {:granularity :tree-class :target-identifier target
                                 :deltas [(judged-delta :support :strength "first" [e2] :target-claim first-id)
                                          (judged-delta :add :weakness "third" [e2])]
                                 :evidence-event-count 0 :claim-set-version 1})
                      {:ids ids :first-id first-id :support-before support-before
                       :support-after (:support (first (filter #(= "first" (:content %))
                                                               (:claims (ontology/learning-description ctx :tree-class target)))))
                       :stored-ids (mapv :claim-id (:claims (ontology/learning-description ctx :tree-class target)))
                       :second-recorded (second (events-of-type ctx :living-description/claim-deltas-recorded))}))))
        run-one (drive)
        run-two (drive)]
    (is (= [(logic/derived-claim-id :tree-class target command-id command-timestamp 0)
            (logic/derived-claim-id :tree-class target command-id command-timestamp 1)]
           (:ids run-one))
        "each added claim carries the identity derived from target, command and position")
    (is (every? #(some? (parse-uuid %)) (:ids run-one)) "the identity is a UUID string")
    (is (= (:ids run-one) (:ids run-two)) "a retry of the same command derives the same identities")
    (is (= (first (:ids run-one)) (:first-id run-one)) "the read model names the claim by that identity")
    (is (= (inc (:support-before run-one)) (:support-after run-one))
        "a later delta can name the derived identity")
    (is (= (first (:ids run-one)) (first (:stored-ids run-one)))
        "the learning ontology stores the claim under that identity")
    (let [ids (:claim-ids (:second-recorded run-one))]
      (is (and (nil? (first ids)) (some? (parse-uuid (second ids))))
          "a delta that adds no claim carries nil, and one that adds carries its identity"))))

;; --- Claim identities sort in creation order ---

(defn- legacy-claim-id
  "A claim identifier in main's form: a time-ordered (version 7) event id at `at`, `#`, the position."
  [^java.time.Instant at position]
  (str (java.util.UUID. (bit-or (bit-shift-left (.toEpochMilli at) 16) 0x7abc)
                        (unchecked-long 0x8123456789abcdef))
       "#" position))

(deftest claim-identities-sort-in-the-order-claims-are-created
  (let [t0 (java.time.OffsetDateTime/parse "2026-12-01T10:00:00.000Z")
        at (fn [ms] (.plusNanos t0 (* ms 1000000)))
        later-decisions (mapv (fn [i] (logic/derived-claim-id :tree-class "t" (random-uuid) (at (* 3 i)) 0))
                              (range 20))
        one-decision (logic/derived-claim-ids :tree-class "t" (random-uuid) t0
                                              (vec (repeat 12 {:operation :add})))
        command-id (random-uuid)]
    (is (= later-decisions (sort later-decisions))
        "a claim created by a later decision sorts after one created earlier")
    (is (= one-decision (sort one-decision))
        "within one decision, claims sort by delta position, past the ninth")
    (is (= (logic/derived-claim-id :tree-class "t" command-id t0 4)
           (logic/derived-claim-id :tree-class "t" command-id t0 4))
        "the same command derives the same identity")
    (is (every? #(some? (parse-uuid %)) (concat later-decisions one-decision))
        "an identity is a UUID string")
    (is (neg? (compare (legacy-claim-id (.toInstant (at -1000)) 0) (first later-decisions)))
        "a migrated claim created earlier sorts before a new one")
    (is (pos? (compare (legacy-claim-id (.toInstant (at 1000)) 0) (peek later-decisions)))
        "a migrated claim created later sorts after a new one")))

(deftest equally-supported-claims-keep-the-order-they-were-created-in
  (with-ctx [ctx]
    (let [target (random-uuid)
          contents (mapv #(str "worked pattern " %) (range 6))]
      (doseq [content contents]
        (record-deltas! ctx target [{:operation :add :kind :strength :content content :episodes []
                                     :from-legacy-corpus false :evidence-basis :classification-signature}])
        (Thread/sleep 3))
      (is (= contents (mapv :content (ontology/get-claims ctx :tree-class target)))
          "the claim set keeps the order the claims were added")
      (is (= contents (mapv :content (sort-by :claim-id (ontology/get-claims ctx :tree-class target))))
          "ordered by claim identifier, the claims are in creation order")
      (is (= contents (filterv (set contents) (map :trait (:strengths (ontology/get-description ctx :tree-class target)))))
          "the Living Description lists equally supported strengths in creation order"))))

;; --- A claim decision reads its claims in one read ---

(deftest a-claim-decision-reads-its-targets-claims-in-one-read-however-many-it-holds
  (with-ctx [ctx]
    (let [target (random-uuid)
          add! (fn [i] (record-deltas! ctx target [{:operation :add :kind :strength :content (str "claim " i)
                                                     :episodes [] :from-legacy-corpus false
                                                     :evidence-basis :classification-signature}]))
          point-reads-during (fn [i]
                               (let [n (atom 0)
                                     point-read ai.obney.ontology.interface/get-concept-by-uri]
                                 (with-redefs [ai.obney.ontology.interface/get-concept-by-uri
                                               (fn [& args] (swap! n inc) (apply point-read args))]
                                   (add! i))
                                 @n))]
      (dotimes [i 3] (add! i))
      (let [at-four (point-reads-during 3)]
        (doseq [i (range 4 16)] (add! i))
        (let [at-seventeen (point-reads-during 16)]
          (is (= 17 (count (ontology/get-claims ctx :tree-class target))) "the fixture holds seventeen claims")
          (is (= at-four at-seventeen)
              (str "the library point reads one decision makes do not grow with the claim set: "
                   at-four " at four claims, " at-seventeen " at seventeen")))))))

(defn- revision [ctx]
  (:revision (ai.obney.ontology.interface/get-ontology
              ctx ai.obney.orc.ontology.core.learning-ontology/learning-ontology-id)))

(deftest a-stale-decision-writes-nothing-to-the-learning-ontology
  (with-ctx [ctx]
    (let [t (random-uuid)
          [e1 e2] (with-window! ctx t 2)]
      (record-deltas! ctx t [(judged-delta :add :strength "a settled strength" [e1])])
      (let [held (ontology/learning-description ctx :tree-class t)
            revision-before (revision ctx)
            events-before (count (store-events ctx))
            stale-version (dec (ontology/get-claim-set-version ctx :tree-class t))
            result (record-deltas! ctx t [(judged-delta :add :guard "from a stale read" [e2])]
                                   stale-version)
            added (subvec (store-events ctx) events-before)]
        (is (= :stale-claim-set (get-in result [:ontology/refused :reason])) "the decision is refused")
        (is (= [:living-description/claim-deltas-refused]
               (mapv :event/type (remove #(= :grain/tx (:event/type %)) added)))
            "the refusal fact is the only event recorded")
        (is (= 1 (count (ontology/get-claim-delta-refusals ctx :tree-class t))))
        (is (= revision-before (revision ctx)) "the learning ontology's revision is unchanged")
        (is (= held (ontology/learning-description ctx :tree-class t))
            "the learning ontology's representation is unchanged")))))

(defn- handler-result
  "What a command's handler returns for `params`, prepared against the store as it is
   now and not yet appended."
  [ctx name params]
  (let [handler (:handler-fn (get (cp/global-command-registry) name))]
    (handler (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                         :command/timestamp (time/now)}
                                        params)))))

(defn- append-result! [ctx result]
  (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx)
                                 :events (vec (:command-result/events result))
                                 :cas (:command-result/cas result)}))

(defn- conflict? [result]
  (= :cognitect.anomalies/conflict (:cognitect.anomalies/category result)))

(deftest the-merged-guard-conflicts-only-with-the-same-targets-writes
  (testing "a concurrent learning write to another target commits"
    (with-ctx [ctx]
      (let [t (random-uuid) other (random-uuid)
            [e1] (with-window! ctx t 1)
            [o1] (with-window! ctx other 1)
            prepared (handler-result ctx :living-description/record-claim-deltas
                                     {:granularity :tree-class :target-identifier t
                                      :deltas [(judged-delta :add :strength "prepared first" [e1])]
                                      :evidence-event-count 0 :claim-set-version 0})]
        (record-deltas! ctx other [(judged-delta :add :strength "written meanwhile" [o1])])
        (is (not (conflict? (append-result! ctx prepared))))
        (is (= ["prepared first"]
               (mapv :content (:claims (ontology/learning-description ctx :tree-class t)))))
        (is (= ["written meanwhile"]
               (mapv :content (:claims (ontology/learning-description ctx :tree-class other))))))))
  (testing "a concurrent wholesale body written to the same target conflicts, whatever ORC's own guard says"
    (with-ctx [ctx]
      (let [t (random-uuid)
            [e1 e2] (with-window! ctx t 2)
            _ (record-deltas! ctx t [(judged-delta :add :strength "settled" [e1])])
            prepared (handler-result ctx :living-description/record-claim-deltas
                                     {:granularity :tree-class :target-identifier t
                                      :deltas [(judged-delta :add :guard "prepared second" [e2])]
                                      :evidence-event-count 0
                                      :claim-set-version (ontology/get-claim-set-version ctx :tree-class t)})]
        (append-whole-body! ctx t (wholesale-body "written meanwhile"))
        (is (conflict? (append-result! ctx prepared)))
        (is (= ["settled"] (mapv :content (:claims (ontology/learning-description ctx :tree-class t))))
            "the conflicting decision wrote nothing"))))
  (testing "a concurrent claim decision on the same target conflicts"
    (with-ctx [ctx]
      (let [t (random-uuid)
            [e1 e2] (with-window! ctx t 2)
            prepared (handler-result ctx :living-description/record-claim-deltas
                                     {:granularity :tree-class :target-identifier t
                                      :deltas [(judged-delta :add :strength "prepared" [e1])]
                                      :evidence-event-count 0 :claim-set-version 0})]
        (record-deltas! ctx t [(judged-delta :add :guard "written meanwhile" [e2])])
        (is (conflict? (append-result! ctx prepared)))
        (is (= ["written meanwhile"]
               (mapv :content (:claims (ontology/learning-description ctx :tree-class t)))))))))

(defn- learning-events-read-during
  "How many description and claim events the event store hands out while `f` runs, those
   it reads for an append's guard included: the guard's own query is run against the store
   as the store runs it."
  [f]
  (let [read-count (atom 0)
        real-read es/read
        real-append es/append
        learning-types (set/union logic/description-events logic/claim-events)
        count-learning (fn [rows] (swap! read-count + (count (filter #(contains? learning-types (:event/type %)) rows))))]
    (with-redefs [es/read (fn [store query]
                            (let [rows (into [] (real-read store query))]
                              (count-learning rows)
                              rows))
                  es/append (fn [store {:keys [cas tenant-id] :as args}]
                              (when cas
                                (count-learning (into [] (real-read store (-> (select-keys cas [:types :tags :after :as-of :reverse? :limit])
                                                                              (assoc :tenant-id tenant-id))))))
                              (real-append store args))]
      (f))
    @read-count))

(deftest a-decision-reads-only-its-own-targets-events
  (with-ctx [ctx]
    (let [t (random-uuid)
          others (repeatedly 20 random-uuid)
          whole (random-uuid)
          [e1 e2] (with-window! ctx t 2)]
      (doseq [o others]
        (let [[o1] (with-window! ctx o 1)]
          (record-deltas! ctx o [(judged-delta :add :strength "other" [o1])])))
      (command! ctx :ontology/record-tree-class-description {:target-id (random-uuid) :body (wholesale-body "other body")})
      (record-deltas! ctx t [(judged-delta :add :strength "mine" [e1])])
      (append-whole-body! ctx t (wholesale-body "mine, whole"))
      (command! ctx :ontology/record-tree-class-description {:target-id whole :body (wholesale-body "its first body")})
      (let [own (count (filter #(and (contains? (set/union logic/description-events logic/claim-events) (:event/type %))
                                     (= [:tree-class t] (logic/decision-target %)))
                               (store-events ctx)))
            version (ontology/get-claim-set-version ctx :tree-class t)
            claim-reads (learning-events-read-during
                         #(record-deltas! ctx t [(judged-delta :add :guard "mine too" [e2])] version))
            own-whole (count (filter #(= [:tree-class whole] (logic/decision-target %)) (store-events ctx)))
            body-reads (learning-events-read-during
                        #(command! ctx :ontology/record-tree-class-description
                                   {:target-id whole :body (wholesale-body "its second body")}))]
        (is (= 2 own))
        (is (<= claim-reads own) (str "a claim decision reads only its target's events: " claim-reads))
        (is (<= body-reads (* 2 own-whole)) (str "a wholesale decision reads only its target's events: " body-reads))))))
