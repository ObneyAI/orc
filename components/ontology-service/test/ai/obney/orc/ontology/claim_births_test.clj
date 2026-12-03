(ns ai.obney.orc.ontology.claim-births-test
  "A behavior is born as claims. A mint records the mint, the behavior's graph metadata and name,
   and its claims in one append: authored claims for a human, agent-minted claims for the
   researcher, and nothing when the name and parent already exist. A harvest copies the
   class's claims that are not retired with their support, evidence and status. Derived from
   EveryTargetIsClaimBacked, HarvestCopiesCorroboratedDescriptions and the EvidenceBasis
   values `authored` and `agent_minted`."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.test-support.legacy-history :as legacy-history]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.orc.evaluation.interface]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.time.interface :as time]
            [clojure.set :as set]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.walk :as walk]))

(defn- fresh-ctx []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/claim-births-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
        base-ctx {:event-store event-store :cache cache :tenant-id (random-uuid)
                  :event-pubsub ps
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  ::cache-dir cache-dir}
        sheet-processors (filter (fn [[n _]] (= "sheet" (namespace n))) @tp/processor-registry*)
        started (reduce (fn [acc [n {:keys [handler-fn topics]}]]
                          (assoc acc n (tp/start {:event-pubsub ps :topics topics :handler-fn handler-fn
                                                  :context base-ctx})))
                        {} sheet-processors)]
    (rmp/l1-clear!)
    (assoc base-ctx :processors started)))

(defn- stop-ctx [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (doseq [f (reverse (file-seq (java.io.File. (::cache-dir ctx))))] (.delete f)))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- command! [ctx name params]
  (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                  :command/timestamp (time/now)} params))))

(defn- events [ctx types]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types types})))

(defmacro ^:private recording-appends
  "Run `body` and bind `appends` to the event types of every append the store received, one
   vector per append, in order."
  [[appends] & body]
  `(let [log# (atom [])
         original# es/append]
     (with-redefs [es/append (fn [store# args#]
                               (swap! log# conj (mapv :event/type (:events args#)))
                               (original# store# args#))]
       ~@body)
     (let [~appends @log#] ~appends)))

(def ^:private initial-support @#'logic/initial-claim-support)

(def ^:private parent-id (:target-id (first (logic/read-seeds "seeds/behavioral-subtrees.edn"))))

(def ^:private body
  {:capabilities ["Reconcile a bank statement against the ledger" "Flag unmatched payments"]
   :strengths [{:trait "match by amount and date first" :good-when "one currency"
                :recommended-pattern "[:code {:reads [:s] :writes [:m]}]"
                :confidence 0.7 :evidence-count 1}]
   :weaknesses [{:trait "fuzzy payee matching alone" :avoid-when "payees are abbreviated"
                 :recommended-alternative "match amount and date first"
                 :confidence 0.7 :evidence-count 1}]
   :representative-uses ["monthly bank reconciliation"]
   :avoid-when ["the ledger is not double-entry"]
   :summary "Reconciles a bank statement against the ledger. Prefer it for finance close tasks."
   :version 1 :consolidated-from-event-count 0
   :composes-into [(random-uuid)] :domain-label "finance"})

(defn- mint! [ctx name provenance & {:as extra}]
  (command! ctx :classification/mint-behavioral-subtree
            (merge {:name name :body body :provenance provenance :parent-behavior parent-id} extra)))

(def ^:private minted-types
  [:classification/behavioral-subtree-minted :living-description/target-metadata-set
   :living-description/claim-deltas-recorded])

(defn- behavior-id [name] (logic/minted-behavior-id name parent-id))

(defn- claims [ctx id] (ontology/get-claims ctx :tree-fingerprint id))

;; --- A human-authored mint ---

(deftest a-human-authored-mint-records-metadata-and-authored-claims-in-one-append
  (with-ctx [ctx]
    (let [appends (recording-appends [appends]
                    (is (not (:cognitect.anomalies/category (mint! ctx "operator-curated" :human-authored)))))
          id (behavior-id "operator-curated")
          cs (claims ctx id)
          description (ontology/get-description ctx :tree-fingerprint id)]
      (testing "one append holds the mint, its metadata and its claims"
        (is (= 1 (count (filter #(some #{:classification/behavioral-subtree-minted} %) appends))))
        (is (every? (set (first (filter #(some #{:classification/behavioral-subtree-minted} %) appends)))
                    minted-types)))
      (testing "no whole body is written"
        (is (empty? (events ctx #{:living-description/tree-description-updated}))))
      (testing "the claims are authored and enforce"
        (is (= 6 (count cs)))
        (is (every? #(= :authored (:evidence-basis %)) cs))
        (is (every? #(= :validated (:status %)) cs))
        (is (every? (complement :legacy-provenance) cs)))
      (testing "the description shows the knowledge the body gave, in the body's order"
        (is (= (:capabilities body) (:capabilities description)))
        (is (= (:representative-uses body) (:representative-uses description)))
        (is (= (:avoid-when body) (:avoid-when description)))
        (is (= ["match by amount and date first"] (mapv :trait (:strengths description))))
        (is (= ["fuzzy payee matching alone"] (mapv :trait (:weaknesses description))))
        (is (= (:summary body) (:summary description)) "the authored summary is the description text"))
      (testing "the graph metadata and the name are set by the decision of their own"
        (is (= :behavioral-subtree (:scope description)))
        (is (= parent-id (:parent-behavior description)))
        (is (= (:composes-into body) (:composes-into description)))
        (is (= "finance" (:domain-label description)))
        (is (= "operator-curated" (ontology/learning-target-label ctx :tree-fingerprint id)))))))

;; --- An agent mint ---

(deftest an-agent-mint-records-agent-minted-claims-that-are-candidates
  (with-ctx [ctx]
    (mint! ctx "researcher-behavior" :agent-minted
           :minted-by-sheet-id (random-uuid) :minted-by-tick-id (random-uuid))
    (let [id (behavior-id "researcher-behavior")
          cs (claims ctx id)
          description (ontology/get-description ctx :tree-fingerprint id)]
      (is (= 6 (count cs)))
      (is (every? #(= :agent-minted (:evidence-basis %)) cs))
      (is (every? #(= :candidate (:status %)) cs) "a minted claim cannot validate by itself")
      (is (every? #(= initial-support (:support %)) cs) "it counts toward support")
      (is (empty? (ontology/get-enforcing-claims ctx :tree-fingerprint id))
          "a minted guard enforces only once evidence validates it")
      (is (every? (complement :legacy-provenance) cs))
      (testing "the model's confidence and evidence count are accepted and ignored"
        (let [strength (first (:strengths description))]
          (is (not= 0.7 (:confidence strength)))
          (is (= 0 (:evidence-count strength)))))
      (is (= (:summary body) (:summary description))
          "the summary the agent wrote is the description text until learned claims accrue"))))

(deftest a-judged-run-reinforces-a-minted-claim-and-a-run-no-judge-scored-never-validates-it
  (let [target [:tree-fingerprint "t"]
        add {:event/type :living-description/claim-deltas-recorded :event/id (random-uuid)
             :granularity :tree-fingerprint :target-identifier "t"
             :deltas [{:operation :add :kind :guard :content "never on binary input" :episodes []
                       :from-legacy-corpus false :evidence-basis :agent-minted}]
             :evidence-event-count 0 :claim-set-version 0 :recorded-at "2026-12-02T00:00:00Z"}
        claim-id (-> (logic/descriptions {} [add]) (get-in (conj target :claims)) first :claim-id)
        reinforce (fn [basis n]
                    {:event/type :living-description/claim-deltas-recorded :event/id (random-uuid)
                     :granularity :tree-fingerprint :target-identifier "t"
                     :deltas (vec (repeat n {:operation :support :target-claim claim-id :kind :guard
                                             :content "never on binary input"
                                             :episodes [[(random-uuid) (random-uuid)]]
                                             :from-legacy-corpus false :evidence-basis basis}))
                     :evidence-event-count 0 :claim-set-version 1 :recorded-at "2026-12-02T00:00:01Z"})
        claim-after (fn [basis n]
                      (-> (logic/descriptions {} [add (reinforce basis n)]) (get-in (conj target :claims)) first))]
    (testing "unjudged evidence on the minted basis counts toward support and validates nothing"
      (let [claim (claim-after :agent-minted 10)]
        (is (= (+ initial-support 10) (:support claim)))
        (is (= :candidate (:status claim)))
        (is (= 10 (:observed-episodes claim)))))
    (testing "judged occurrences validate it"
      (is (= :validated (:status (claim-after :judged-occurrences 10)))))))

;; --- A mint of a name and parent that exists ---

(deftest a-mint-of-an-existing-name-and-parent-records-nothing
  (doseq [provenance [:human-authored :agent-minted]]
    (testing (str provenance)
      (with-ctx [ctx]
        (let [first-result (mint! ctx "twice" provenance)
              before (count (events ctx (set (conj minted-types :living-description/tree-description-updated))))
              again (mint! ctx "twice" provenance :body (assoc body :capabilities ["a different one"]))]
          (is (not (:cognitect.anomalies/category first-result)))
          (is (not (:cognitect.anomalies/category again)))
          (is (empty? (:command-result/events again)))
          (is (= (behavior-id "twice") (:target-id (:command-result/data again)))
              "the result still names the behavior")
          (is (= before (count (events ctx (set (conj minted-types :living-description/tree-description-updated)))))
              "nothing is recorded")
          (is (= (:capabilities body) (:capabilities (ontology/get-description ctx :tree-fingerprint (behavior-id "twice"))))))))))

(deftest a-mint-of-a-behavior-that-holds-a-whole-body-records-nothing
  (with-ctx [ctx]
    (legacy-history/append-whole-bodies!
     ctx [[:tree-fingerprint (behavior-id "legacy")
           (assoc body :scope :behavioral-subtree :parent-behavior parent-id)]])
    (ontology/cut-over! ctx)
    (let [before (count (events ctx #{:classification/behavioral-subtree-minted
                                      :living-description/claim-deltas-recorded}))
          result (mint! ctx "legacy" :human-authored)]
      (is (empty? (:command-result/events result)))
      (is (= before (count (events ctx #{:classification/behavioral-subtree-minted
                                         :living-description/claim-deltas-recorded}))))
      (is (empty? (claims ctx (behavior-id "legacy")))
          "its whole body converts at the cutover, once"))))

;; --- The guards of a mint ---

(deftest a-mint-under-a-logical-action-fence-loses-to-a-concurrent-mint-of-the-same-action
  (with-ctx [ctx]
    (let [tag-args {:minted-by-sheet-id (random-uuid) :minted-by-tick-id (random-uuid)
                    :logical-action-identity "action-1" :attempt-identity "attempt-1" :researcher-iteration 0}
          first-mint (mint! ctx "fenced" :agent-minted tag-args)
          second-mint (mint! ctx "fenced-too" :agent-minted tag-args)]
      (is (not (:cognitect.anomalies/category first-mint)))
      (is (= :cognitect.anomalies/conflict (:cognitect.anomalies/category second-mint))
          "the logical action's fence still holds, beside the claim-set fence"))))

;; --- A harvest copies the claims of its class ---

(def ^:private class-id (java.util.UUID. 0x31a0000000000000 4242))

(defn- observe! [ctx n]
  (let [sheet (random-uuid) tick (random-uuid)]
    (command! ctx :ontology/assign-task-class
              {:source-sheet-id sheet :source-tick-id tick :source-node-id (random-uuid)
               :assigned-tree-id class-id :confidence 0.95 :top-candidates []
               :reasoning (str "obs " n) :was-fresh-mint? false})
    (command! ctx :evaluation/record-judge-score
              {:sheet-id sheet :node-id (random-uuid) :tick-id tick
               :judge-name "coding-outcome" :judge-config {} :score 0.8
               :feedback (str "The turn applied the edit to src/util.clj and the verification command "
                              "exited 0, so the assessment is grounded in the observed diff and output.")
               :dimensions []})
    [sheet tick]))

(defn- class-deltas! [ctx deltas]
  (let [r (command! ctx :living-description/record-claim-deltas
                    {:granularity :tree-class :target-identifier class-id :deltas deltas
                     :evidence-event-count 12
                     :claim-set-version (ontology/get-claim-set-version ctx :tree-class class-id)})]
    (is (not (:cognitect.anomalies/category r)))
    r))

(defn- add [kind content guard recommendation basis episodes]
  {:operation :add :kind kind :content content :context-guard guard :recommendation recommendation
   :episodes (vec episodes) :from-legacy-corpus false :evidence-basis basis})

(defn- earned-class!
  "A tree class with a claim set that has earned something: judged episodes, a corroborated
   strength, an authored guard and a claim that retired."
  [ctx]
  (let [e1 (observe! ctx 1) e2 (observe! ctx 2)]
    (class-deltas! ctx [(add :strength "route by class before extraction" "documents fall into a few classes"
                             "[:llm {:reads [:doc] :writes [:class]}]" :judged-occurrences [e1])
                        (add :strength "validate fields before emit" "outputs feed a system"
                             "[:code {:reads [:f] :writes [:ok]}]" :judged-occurrences [e1 e2])
                        (add :capability "classify a document then extract fields" nil nil :judged-occurrences [e1])
                        (add :representative-use "mixed-format intake" nil nil :judged-occurrences [e1])
                        (add :guard "single-class corpora waste the routing" nil nil :authored [])
                        (add :weakness "one prompt for every class" "layouts differ" "split the prompt" :judged-occurrences [e1 e2])
                        (add :weakness "a claim that will retire" "x" "y" :judged-occurrences [e1])])
    (let [by (fn [prefix] (some #(when (str/starts-with? (:content %) prefix) %) (ontology/get-claims ctx :tree-class class-id)))
          strength (by "route by class")
          doomed (by "a claim that will retire")
          op (fn [claim operation basis episodes]
               {:operation operation :target-claim (:claim-id claim) :kind (:kind claim) :content (:content claim)
                :episodes episodes :from-legacy-corpus false :evidence-basis basis})]
      (class-deltas! ctx [(op strength :support :judged-occurrences [e2])
                          (op strength :support :campaign-verdict [])])
      (class-deltas! ctx [(op doomed :contradict :judged-occurrences [e2])])
      (class-deltas! ctx [(op doomed :contradict :judged-occurrences [e2])]))))

(defn- harvest! [ctx name]
  (command! ctx :classification/mint-behavioral-subtree
            {:name name :parent-behavior parent-id :provenance :harvested :harvested-from-tree-class class-id
             :body (logic/harvest-body ctx (ontology/get-description ctx :tree-class class-id) 12 class-id)}))

(def ^:private compared [:kind :content :context-guard :recommendation :support :status :evidence-basis
                         :supporting-episodes :contradicting-episodes :verdict-corroborations
                         :observed-episodes :legacy-provenance :created-at :updated-at])

(deftest a-harvest-copies-the-claims-of-the-class-that-are-not-retired
  (with-ctx [ctx]
    (earned-class! ctx)
    (let [source (ontology/get-claims ctx :tree-class class-id)
          appends (recording-appends [appends] (is (not (:cognitect.anomalies/category (harvest! ctx "harvested-1")))))
          id (behavior-id "harvested-1")
          copies (claims ctx id)]
      (testing "the class holds a retired claim, which is not copied"
        (is (= 1 (count (ontology/get-retired-claims ctx :tree-class class-id))))
        (is (= 6 (count source)))
        (is (= 6 (count copies))))
      (testing "each copy equals its source in content, guard, recommendation, support, evidence, status and dates"
        (is (= (mapv #(select-keys % compared) source) (mapv #(select-keys % compared) copies))))
      (testing "a corroborated strength keeps its corroboration"
        (is (= 1 (:verdict-corroborations (first (filter #(= :strength (:kind %)) copies))))))
      (testing "the copies are new claims with identities derived from the decision"
        (is (empty? (set/intersection (set (map :claim-id source)) (set (map :claim-id copies)))))
        (let [event (first (events ctx #{:living-description/claims-copied}))]
          (is (= (mapv :claim-id copies) (mapv :claim-id (:claims event))))
          (is (= :tree-class (:source-granularity event)))
          (is (= class-id (:source-identifier event)))))
      (testing "the mint, the metadata and the copy are one append"
        (let [one (first (filter #(some #{:classification/behavioral-subtree-minted} %) appends))]
          (is (every? (set one) [:classification/behavioral-subtree-minted
                                 :living-description/target-metadata-set
                                 :living-description/claims-copied]))))
      (testing "the claim-set version counts the copy, so the next decision is not stale"
        (is (= 1 (ontology/get-claim-set-version ctx :tree-fingerprint id)))
        (let [next-decision (command! ctx :living-description/record-claim-deltas
                                      {:granularity :tree-fingerprint :target-identifier id :evidence-event-count 0
                                       :claim-set-version 1
                                       :deltas [(add :capability "later" nil nil :classification-signature [])]})]
          (is (not (:ontology/refused next-decision)))
          (is (= 7 (count (claims ctx id)))))
        (is (:ontology/refused (command! ctx :living-description/record-claim-deltas
                                         {:granularity :tree-fingerprint :target-identifier id :evidence-event-count 0
                                          :claim-set-version 0
                                          :deltas [(add :capability "stale" nil nil :classification-signature [])]}))))
      (testing "the copy replays to the stored claims"
        (let [log (events ctx (set/union logic/claim-events logic/metadata-events logic/learning-mint-events
                                         logic/description-events))
              folded (get-in (logic/descriptions {} log) [:tree-fingerprint id])]
          (is (= (mapv #(select-keys % compared) (claims ctx id))
                 (mapv #(select-keys % compared) (:claims folded)))))))))

(deftest a-harvest-of-a-class-whose-claims-are-not-yet-corroborated-copies-them-as-they-stand
  (with-ctx [ctx]
    (class-deltas! ctx [(add :capability "route documents" nil nil :classification-signature [])])
    (harvest! ctx "as-they-stand")
    (is (= ["route documents"] (mapv :content (claims ctx (behavior-id "as-they-stand")))))))

(deftest a-harvest-states-the-class-domain-label-and-keeps-its-authored-summary
  (with-ctx [ctx]
    (class-deltas! ctx [(add :capability "route documents" nil nil :legacy-corpus [])])
    (command! ctx :living-description/set-target-metadata
              {:granularity :tree-class :target-identifier class-id :metadata {:authored-summary "Routes documents."}})
    (harvest! ctx "summary-kept")
    (is (= "Routes documents." (:summary (ontology/get-description ctx :tree-fingerprint (behavior-id "summary-kept")))))
    (is (= :behavioral-subtree (:scope (ontology/get-description ctx :tree-fingerprint (behavior-id "summary-kept")))))))

(def ^:private fixed-at (time/now))

(defn- undated
  "`x` without the keys that name a date, at any depth."
  [x]
  (walk/postwalk #(if (map? %) (into {} (remove (fn [[k _]] (and (keyword? k) (str/ends-with? (name k) "-at")))) %) %)
                 x))

(defn- harvest-outcome
  "A fresh tenant whose class holds the same claims, recorded by the same decision, harvested by
   the same command with the body `body-of` makes from the class's description: the harvested
   behavior's claims, description and metadata decision, without their dates."
  [body-of]
  (with-ctx [ctx]
    (let [recorded (command! ctx :living-description/record-claim-deltas
                             {:command/id (java.util.UUID. 0x31a0000000000001 1) :command/timestamp fixed-at
                              :granularity :tree-class :target-identifier class-id
                              :evidence-event-count 12 :claim-set-version 0
                              :deltas [(add :capability "route documents" nil nil :legacy-corpus [])
                                       (add :strength "route by class before extraction" "documents fall into a few classes"
                                            "[:llm {:reads [:doc] :writes [:class]}]" :legacy-corpus [])
                                       (add :weakness "one prompt for every class" "layouts differ" "split the prompt"
                                            :legacy-corpus [])
                                       (add :representative-use "mixed-format intake" nil nil :legacy-corpus [])
                                       (add :guard "single-class corpora waste the routing" nil nil :authored [])]})
          minted (command! ctx :classification/mint-behavioral-subtree
                           {:command/id (java.util.UUID. 0x31a0000000000001 2) :command/timestamp fixed-at
                            :name "parity" :parent-behavior parent-id :provenance :harvested
                            :harvested-from-tree-class class-id
                            :body (body-of (ontology/get-description ctx :tree-class class-id))})
          id (behavior-id "parity")]
      (is (not (:cognitect.anomalies/category recorded)))
      (is (not (:cognitect.anomalies/category minted)))
      (undated {:claims (claims ctx id)
                :description (ontology/get-description ctx :tree-fingerprint id)
                :metadata (into []
                                (comp (filter #(= id (:target-identifier %)))
                                      (map #(dissoc % :event/id :event/timestamp)))
                                (events ctx #{:living-description/target-metadata-set}))}))))

(deftest a-harvest-records-the-same-behavior-whatever-knowledge-its-body-states
  (let [stating-all (harvest-outcome (fn [desc]
                                       {:capabilities (vec (:capabilities desc))
                                        :strengths (vec (:strengths desc))
                                        :weaknesses (vec (:weaknesses desc))
                                        :representative-uses (vec (:representative-uses desc))
                                        :avoid-when (vec (:avoid-when desc))
                                        :summary (or (:summary desc) "")
                                        :version 1 :consolidated-from-event-count 12
                                        :recommended-pattern "[:llm {:reads [:doc] :writes [:class]}]"}))
        stating-none (harvest-outcome (fn [_]
                                        {:capabilities [] :strengths [] :weaknesses [] :representative-uses []
                                         :avoid-when [] :summary "" :version 1 :consolidated-from-event-count 12}))]
    (testing "the harvest copied the class's five claims and recorded its metadata"
      (is (= 5 (count (:claims stating-all))))
      (is (= 1 (count (:metadata stating-all))))
      (is (seq (:strengths (:description stating-all)))))
    (testing "the claims, the description and its search text, and the metadata are the same"
      (is (= stating-all stating-none)))))

(deftest a-mint-whose-provenance-and-source-class-disagree-is-refused-and-records-nothing
  (with-ctx [ctx]
    (class-deltas! ctx [(add :capability "route documents" nil nil :classification-signature [])])
    (let [incorrect? #(= :cognitect.anomalies/incorrect (:cognitect.anomalies/category %))
          recorded #(count (events ctx #{:classification/behavioral-subtree-minted
                                         :living-description/claims-copied
                                         :living-description/target-metadata-set}))
          before (recorded)]
      (testing "a harvested mint names the tree class it is harvested from"
        (is (incorrect? (mint! ctx "harvested-from-nothing" :harvested))))
      (testing "a mint that names a source class is a harvest"
        (is (incorrect? (mint! ctx "agent-from-a-class" :agent-minted :harvested-from-tree-class class-id)))
        (is (incorrect? (mint! ctx "human-from-a-class" :human-authored :harvested-from-tree-class class-id))))
      (testing "a harvest is never made for a researcher's logical action"
        (is (incorrect? (mint! ctx "harvest-for-an-action" :harvested
                               :harvested-from-tree-class class-id :logical-action-identity "action-1"
                               :attempt-identity "attempt-1" :researcher-iteration 0))))
      (testing "nothing is recorded"
        (is (= before (recorded)))
        (is (every? #(empty? (claims ctx (behavior-id %)))
                    ["harvested-from-nothing" "agent-from-a-class" "human-from-a-class" "harvest-for-an-action"]))))))

(deftest a-seed-a-host-records-is-authored-claims-and-recording-it-again-records-nothing
  (with-ctx [ctx]
    (let [class-target (random-uuid)
          behavior-target (random-uuid)
          seed-body (dissoc body :composes-into :domain-label)
          recorded (ontology/record-seed! ctx :tree-class {:target-id class-target :body seed-body})
          seeded-claims (ontology/get-claims ctx :tree-class class-target)]
      (testing "the knowledge is recorded as authored claims"
        (is (not (:cognitect.anomalies/category recorded)))
        (is (= 6 (count seeded-claims)))
        (is (= #{:capability :strength :weakness :representative-use :guard} (set (map :kind seeded-claims))))
        (is (every? #(= :authored (:evidence-basis %)) seeded-claims)))
      (testing "the summary it was authored with is the description's summary"
        (is (= (:summary seed-body) (:summary (ontology/get-description ctx :tree-class class-target)))))
      (testing "recording it again records nothing"
        (let [before (count (events ctx #{:living-description/claim-deltas-recorded
                                          :living-description/target-metadata-set}))]
          (is (nil? (ontology/record-seed! ctx :tree-class {:target-id class-target :body seed-body})))
          (is (= before (count (events ctx #{:living-description/claim-deltas-recorded
                                             :living-description/target-metadata-set}))))))
      (testing "a body scoped as a behavioral subtree makes a tree-fingerprint target a behavior"
        (ontology/record-seed! ctx :tree-fingerprint {:target-id behavior-target
                                                      :body (assoc seed-body :scope :behavioral-subtree)})
        (is (= :behavioral-subtree (:scope (ontology/get-description ctx :tree-fingerprint behavior-target))))
        (is (= 6 (count (ontology/get-claims ctx :tree-fingerprint behavior-target)))))
      (testing "a body that is not a description body is refused and records nothing"
        (let [refused (ontology/record-seed! ctx :tree-class {:target-id (random-uuid) :body {:summary 7}})]
          (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category refused))))))))

(deftest a-target-that-states-no-knowledge-reads-its-authored-summary-as-its-description-text
  (with-ctx [ctx]
    (let [no-knowledge (assoc (dissoc body :composes-into :domain-label)
                              :capabilities [] :strengths [] :weaknesses [] :representative-uses [] :avoid-when []
                              :summary "Describes a class by its summary alone.")
          seeded (random-uuid)
          recorded #(count (events ctx #{:living-description/target-metadata-set
                                         :living-description/claim-deltas-recorded}))]
      (testing "a seed with no knowledge"
        (is (not (:cognitect.anomalies/category (ontology/record-seed! ctx :tree-class {:target-id seeded :body no-knowledge}))))
        (is (empty? (ontology/get-claims ctx :tree-class seeded)))
        (is (= (:summary no-knowledge) (:summary (ontology/get-description ctx :tree-class seeded)))
            "the summary it was authored with is its description text, the text search reads"))
      (testing "recording that seed again records nothing"
        (let [before (recorded)]
          (is (nil? (ontology/record-seed! ctx :tree-class {:target-id seeded :body no-knowledge})))
          (is (= before (recorded)))))
      (testing "a mint whose body states no knowledge"
        (mint! ctx "summary-only" :agent-minted :body no-knowledge)
        (is (= (:summary no-knowledge)
               (:summary (ontology/get-description ctx :tree-fingerprint (behavior-id "summary-only")))))))))

;; --- The baseline corpus ---

(def ^:private child-seeds (logic/read-seeds "seeds/behavioral-subtree-children.edn"))

(defn- knowledge-count [b]
  (reduce + (map #(count (get b %)) [:capabilities :representative-uses :avoid-when :strengths :weaknesses])))

(deftest seeding-records-each-child-as-authored-claims-and-seeding-again-records-nothing
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (doseq [{:keys [name parent-behavior body]} child-seeds
            :let [id (logic/minted-behavior-id name parent-behavior)
                  cs (claims ctx id)
                  description (ontology/get-description ctx :tree-fingerprint id)]]
      (testing name
        (is (= (knowledge-count body) (count cs)))
        (is (every? #(= :authored (:evidence-basis %)) cs))
        (is (= (count cs) (count (ontology/get-enforcing-claims ctx :tree-fingerprint id))))
        (is (= (:summary body) (:summary description)))
        (is (= :behavioral-subtree (:scope description)))
        (is (= parent-behavior (:parent-behavior description)))))
    (is (empty? (filter #(and (= :tree-fingerprint (:target-type %)) (:parent-behavior (:body %)))
                        (events ctx #{:living-description/tree-description-updated})))
        "no child is born as a whole body")
    (let [types #{:living-description/claim-deltas-recorded :living-description/target-metadata-set
                  :living-description/tree-description-updated :classification/behavioral-subtree-minted}
          before (count (events ctx types))]
      (ontology/seed-baseline-corpus! ctx)
      (is (= before (count (events ctx types)))))))

(deftest a-tenant-seeded-before-keeps-its-whole-bodied-children-until-the-cutover-converts-them
  (with-ctx [ctx]
    (legacy-history/append-whole-bodies!
     ctx (mapv (fn [{:keys [name parent-behavior body]}]
                 [:tree-fingerprint (logic/minted-behavior-id name parent-behavior)
                  (logic/minted-behavior-body body parent-behavior)])
               child-seeds))
    (ontology/cut-over! ctx)
    (ontology/seed-baseline-corpus! ctx)
    (is (empty? (events ctx #{:classification/behavioral-subtree-minted}))
        "a child that exists is not minted again")
    (ontology/bring-up-to-date! ctx)
    (doseq [{:keys [name parent-behavior]} child-seeds]
      (is (every? #(= :authored (:evidence-basis %))
                  (claims ctx (logic/minted-behavior-id name parent-behavior)))))))

;; --- A first consolidation and its graph keys ---

(defn- observe-fingerprint! [ctx fingerprint]
  (let [sheet (random-uuid) tick (random-uuid)]
    (command! ctx :sheet/record-rlm-tree-execution-completion
              {:sheet-id (random-uuid) :tick-id (random-uuid) :source-sheet-id sheet :source-tick-id tick
               :trajectory [] :total-usage {:total-tokens 0} :tree-fingerprint fingerprint :status :success
               :duration-ms 1 :generated-tree [:sequence [:llm {:reads [:d] :writes [:s]}] [:final {:keys [:s]}]]
               :generated-tree-source "src"})
    (command! ctx :evaluation/record-judge-score
              {:sheet-id sheet :node-id (random-uuid) :tick-id tick
               :judge-name "coding-outcome" :judge-config {} :score 0.8
               :feedback (str "The turn applied the edit to src/util.clj and the verification command "
                              "exited 0, so the assessment is grounded in the observed diff and output.")
               :dimensions []})))

(deftest a-first-consolidations-graph-keys-commit-with-its-claims-in-one-append
  (with-ctx [ctx]
    (let [tree-class (random-uuid) b1 (random-uuid)]
      (observe-fingerprint! ctx "fp-one-append")
      (let [appends (recording-appends [appends]
                      (with-redefs [llm/predict (fn [& _] {:outputs {:operations [{:operation :add :kind :strength
                                                                                  :content "merges the chunk answers"}]}
                                                          :usage {:total-tokens 1} :model "stub"})
                                    ontology/classify-task (fn [_ _] {:assigned-tree-id tree-class :was-fresh-mint? false :confidence 0.9})
                                    ontology/classify-behaviors (fn [_ _] {:behaviors [{:behavior-id b1 :confidence 0.9 :was-fresh-mint? false
                                                                                       :reasoning "fits" :rerank-source :reranker}]})]
                        (processors/consolidate! ctx :tree-fingerprint "fp-one-append")))
            metadata-appends (filter #(some #{:living-description/target-metadata-set} %) appends)]
        (is (= 1 (count metadata-appends)))
        (is (some #{:living-description/claim-deltas-recorded} (first metadata-appends))
            "the graph keys and the claim decision are one append")
        (is (= tree-class (:parent-tree-id (ontology/get-description ctx :tree-fingerprint "fp-one-append"))))))))

(deftest a-refused-claim-decision-leaves-no-graph-keys-behind
  (with-ctx [ctx]
    (let [result (command! ctx :living-description/record-claim-deltas
                           {:granularity :tree-fingerprint :target-identifier "fp-stale" :evidence-event-count 0
                            :claim-set-version 5
                            :metadata {:parent-tree-id (random-uuid)}
                            :deltas [(add :capability "x" nil nil :classification-signature [])]})]
      (is (:ontology/refused result))
      (is (empty? (events ctx #{:living-description/target-metadata-set}))))))

(deftest a-claim-decision-states-the-graph-keys-it-is-given-in-the-same-append
  (with-ctx [ctx]
    (let [tree-class (random-uuid)
          appends (recording-appends [appends]
                    (is (not (:cognitect.anomalies/category
                              (command! ctx :living-description/record-claim-deltas
                                        {:granularity :tree-fingerprint :target-identifier "fp-keys"
                                         :evidence-event-count 0 :claim-set-version 0
                                         :metadata {:parent-tree-id tree-class}
                                         :deltas [(add :capability "x" nil nil :classification-signature [])]})))))
          decision-append (first (filter #(some #{:living-description/target-metadata-set} %) appends))]
      (is (= [:living-description/target-metadata-set :living-description/claim-deltas-recorded]
             (filterv #{:living-description/target-metadata-set :living-description/claim-deltas-recorded}
                      decision-append)))
      (is (= tree-class (:parent-tree-id (ontology/get-description ctx :tree-fingerprint "fp-keys")))))))

(deftest two-concurrent-mints-of-a-body-with-no-knowledge-record-once
  (with-ctx [ctx]
    (let [barrier (java.util.concurrent.CyclicBarrier. 2)
          original read-models/learning-current-description
          empty-body (assoc body :capabilities [] :strengths [] :weaknesses []
                            :representative-uses [] :avoid-when [])
          run (fn [] (future (mint! ctx "no-knowledge" :human-authored :body empty-body)))]
      (with-redefs [read-models/learning-current-description
                    (fn [c g t]
                      (let [seen (original c g t)]
                        (when (= :tree-fingerprint g) (.await barrier 5 java.util.concurrent.TimeUnit/SECONDS))
                        seen))]
        (let [results (mapv deref [(run) (run)])]
          (is (= 1 (count (events ctx #{:classification/behavioral-subtree-minted})))
              "the existence read is guarded: only one of two concurrent mints records")
          (is (= 1 (count (remove :cognitect.anomalies/category results))))
          (is (= [:cognitect.anomalies/conflict]
                 (vec (keep :cognitect.anomalies/category results)))))))))

(deftest a-mint-guards-the-existence-it-read-by-the-mint-of-its-target
  (with-ctx [ctx]
    (let [cas (atom nil)
          original es/append]
      (with-redefs [es/append (fn [store args]
                                (when (some #(= :classification/behavioral-subtree-minted (:event/type %)) (:events args))
                                  (reset! cas (:cas args)))
                                (original store args))]
        (mint! ctx "guarded" :human-authored))
      (let [target-id (behavior-id "guarded")
            parts (or (:guards @cas) [@cas])]
        (is (some #(and (contains? (:tags %) [:behavioral-subtree-minted target-id])
                        (contains? (:types %) :classification/behavioral-subtree-minted))
                  parts))))))

;; --- Converted dates ---

(def ^:private dated-body
  {:capabilities ["c"] :representative-uses [] :avoid-when []
   :strengths [{:trait "s" :good-when "g" :recommended-pattern "[:llm {}]" :confidence 0.9 :evidence-count 3
                :first-observed-at "2026-06-01T00:00:00Z" :last-reinforced-at "2026-06-20T00:00:00Z"}]
   :weaknesses [{:trait "w" :avoid-when "a" :recommended-alternative "r" :confidence 0.8 :evidence-count 2
                 :first-observed-at "2026-06-02T00:00:00Z"}]
   :summary "d" :version 1 :consolidated-from-event-count 0})

(defn- converted [basis]
  (let [event {:event/type :living-description/claim-deltas-recorded :event/id (random-uuid)
               :granularity :tree-fingerprint :target-identifier "t"
               :deltas (logic/legacy-body->claim-deltas dated-body basis)
               :evidence-event-count 0 :claim-set-version 0 :recorded-at "2026-12-02T00:00:00Z"}]
    [event (get-in (logic/descriptions {} [event]) [:tree-fingerprint "t"])]))

(deftest a-converted-strength-keeps-the-date-its-body-last-reinforced-it
  (doseq [basis [:authored :legacy-corpus]]
    (testing (str basis)
      (let [[_ node] (converted basis)
            strength (first (:strengths (:current node)))
            weakness (first (:weaknesses (:current node)))]
        (is (= "2026-06-01T00:00:00Z" (:first-observed-at strength)))
        (is (= "2026-06-20T00:00:00Z" (:last-reinforced-at strength)))
        (is (= "2026-06-02T00:00:00Z" (:last-reinforced-at weakness))
            "an entry that states no last-reinforced date keeps its first-observed date")))))

(deftest a-later-judged-support-moves-the-reinforced-date-forward
  (let [[event node] (converted :authored)
        claim (first (filter #(= :strength (:kind %)) (:claims node)))
        support {:event/type :living-description/claim-deltas-recorded :event/id (random-uuid)
                 :granularity :tree-fingerprint :target-identifier "t"
                 :deltas [{:operation :support :target-claim (:claim-id claim) :kind :strength :content "s"
                           :episodes [[(random-uuid) (random-uuid)]] :from-legacy-corpus false
                           :evidence-basis :judged-occurrences}]
                 :evidence-event-count 0 :claim-set-version 1 :recorded-at "2026-12-03T00:00:00Z"}
        after (get-in (logic/descriptions {} [event support]) [:tree-fingerprint "t"])]
    (is (= "2026-12-03T00:00:00Z" (:last-reinforced-at (first (:strengths (:current after))))))))

(deftest an-agent-minted-claim-stays-undated
  (is (every? #(and (nil? (:created-at %)) (nil? (:last-reinforced-at %)))
              (logic/birth-claim-deltas dated-body :agent-minted))))
