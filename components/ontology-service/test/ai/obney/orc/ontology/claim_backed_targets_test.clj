(ns ai.obney.orc.ontology.claim-backed-targets-test
  "Every learning target but a workflow's tree summary keeps its knowledge as claims: node
   types, node instances, tree fingerprints and behaviors. The baseline corpus records their
   seeds as authored claims, a tenant that holds their whole bodies converts them once per
   granularity, a consolidation proposes claim operations, a first consolidation of a tree
   fingerprint states its graph keys by a decision of its own, and a target that holds claims
   takes no whole body. Derived from EveryTargetIsClaimBacked, WholeBodiesConvertToClaimsOnce
   and LivingDescriptionIsDerived."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.orc-service.interface :as names]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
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
            [clojure.test :refer [deftest is testing]]))

(defn- fresh-ctx
  "A fresh in-memory store and cache with only the sheet tick processors running, so a
   stubbed reflection can execute and nothing else reacts asynchronously."
  []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/claim-backed-targets-" (random-uuid))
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

(defmacro ^:private with-silent-reflection [& body]
  `(with-redefs [llm/predict (fn [& _#] {:outputs {:operations []} :usage {:total-tokens 1} :model "stub"})]
     ~@body))

(def ^:private node-instance-id [(random-uuid) (random-uuid)])

(def ^:private workflow-id (random-uuid))

(def ^:private targets
  {:node-type :llm
   :node-instance node-instance-id
   :tree-fingerprint "fingerprint-A"})

(deftest a-consolidation-of-these-targets-proposes-claim-operations-not-a-whole-body
  (doseq [[granularity target-id] targets]
    (testing (str granularity)
      (with-ctx [ctx]
        (with-silent-reflection
          (processors/consolidate! ctx granularity target-id))
        (is (= [:no-operations-proposed]
               (mapv :reason (events ctx #{:living-description/consolidation-skipped})))
            "the claim reflection ran and proposed nothing")
        (is (empty? (events ctx #{:living-description/consolidation-failed}))
            "the whole-body reflection did not run")))))

(deftest a-workflows-tree-summary-consolidates-as-claim-operations
  (with-ctx [ctx]
    (with-silent-reflection
      (processors/consolidate! ctx :workflow (random-uuid)))
    (is (= [:no-operations-proposed]
           (mapv :reason (events ctx #{:living-description/consolidation-skipped})))
        "the claim reflection ran and proposed nothing")
    (is (empty? (events ctx #{:living-description/consolidation-failed}))
        "the whole-body reflection did not run")))

;; --- The baseline corpus ---

(def ^:private node-type-seeds (logic/read-seeds "seeds/node-types.edn"))
(def ^:private structural-seeds (logic/read-seeds "seeds/tree-classes.edn"))
(def ^:private behavior-seeds (logic/read-seeds "seeds/behavioral-subtrees.edn"))
(def ^:private child-seeds (logic/read-seeds "seeds/behavioral-subtree-children.edn"))

(def ^:private schemas-keys [:scope :parent-tree-id :composes-into :parent-behavior :domain-label])

(defn- knowledge-count [body]
  (reduce + (map #(count (get body %)) [:capabilities :representative-uses :avoid-when :strengths :weaknesses])))

(defn- claims-of [ctx granularity seeds]
  (mapcat #(ontology/get-claims ctx granularity (:target-id %)) seeds))

(deftest the-baseline-corpus-records-node-types-fingerprints-and-behaviors-as-authored-claims
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (doseq [[granularity seeds] [[:node-type node-type-seeds]
                                 [:tree-fingerprint structural-seeds]
                                 [:tree-fingerprint behavior-seeds]]]
      (testing (str granularity " " (count seeds))
        (is (= (reduce + (map (comp knowledge-count :body) seeds))
               (count (claims-of ctx granularity seeds))))
        (is (every? #(= :authored (:evidence-basis %)) (claims-of ctx granularity seeds)))
        (is (= (count (claims-of ctx granularity seeds))
               (count (mapcat #(ontology/get-enforcing-claims ctx granularity (:target-id %)) seeds)))
            "every claim of every seed enforces, as the whole body did")
        (doseq [{:keys [target-id body]} seeds]
          (is (= (:summary body) (:summary (ontology/get-description ctx granularity target-id)))
              "the authored summary stays the description text")
          (is (= (select-keys body schemas-keys)
                 (select-keys (ontology/get-description ctx granularity target-id) schemas-keys))
              "the graph keys are carried"))))
    (is (= 10 (count node-type-seeds)))
    (is (empty? (filter #(not= :tree-fingerprint (:target-type %))
                        (events ctx #{:living-description/tree-description-updated})))
        "no whole body is recorded for a node type or a tree class")
    (is (empty? (events ctx #{:living-description/node-type-description-updated})))))

(deftest a-seed-is-named-as-r-inject-names-it
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (doseq [[granularity seeds] [[:node-type node-type-seeds]
                                 [:tree-fingerprint structural-seeds]
                                 [:tree-fingerprint behavior-seeds]]
            {:keys [target-id body]} seeds]
      (is (= (or (names/derive-seed-name (:summary body)) (str target-id))
             (ontology/learning-target-label ctx granularity target-id))
          (str granularity " " target-id)))))

(deftest a-behavior-seed-is-a-behavior-and-its-children-are-born-as-claims
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (is (= 5 (count child-seeds)))
    (is (empty? (filter #(and (= :tree-fingerprint (:target-type %))
                              (= :behavioral-subtree (:scope (:body %)))
                              (:parent-behavior (:body %)))
                        (events ctx #{:living-description/tree-description-updated})))
        "a child is born as claims, by a mint, and holds no whole body")
    (is (= 5 (count (events ctx #{:classification/behavioral-subtree-minted}))))))

(deftest a-child-behavior-is-born-as-authored-claims-and-the-cutover-converts-nothing
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (let [claim-counts (fn [] (into {} (map (fn [{:keys [name parent-behavior]}]
                                              (let [id (logic/minted-behavior-id name parent-behavior)]
                                                [id (count (ontology/get-claims ctx :tree-fingerprint id))])))
                                    child-seeds))
          born (claim-counts)]
      (ontology/bring-up-to-date! ctx)
      (is (= born (claim-counts)) "a child born as claims is not converted again"))
    (doseq [{:keys [name parent-behavior body]} child-seeds
            :let [id (logic/minted-behavior-id name parent-behavior)
                  claims (ontology/get-claims ctx :tree-fingerprint id)]]
      (testing name
        (is (= (knowledge-count body) (count claims)))
        (is (every? #(= :authored (:evidence-basis %)) claims))
        (is (= :behavioral-subtree (:scope (ontology/get-description ctx :tree-fingerprint id))))
        (is (= parent-behavior (:parent-behavior (ontology/get-description ctx :tree-fingerprint id))))))))

(deftest seeding-again-records-nothing-once-the-targets-hold-claims
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (ontology/bring-up-to-date! ctx)
    (let [types #{:living-description/claim-deltas-recorded :living-description/target-metadata-set
                  :living-description/tree-description-updated :living-description/node-type-description-updated
                  :classification/behavioral-subtree-minted}
          before (count (events ctx types))]
      (ontology/seed-baseline-corpus! ctx)
      (is (= before (count (events ctx types)))))))

;; --- Conversion ---

(def ^:private whole-body
  {:capabilities ["calls a model"] :representative-uses ["classify a document"] :avoid-when ["the input is binary"]
   :strengths [{:trait "bounded fan-out" :good-when "items are independent" :recommended-pattern "[:map-each {}]"
                :confidence 0.9 :evidence-count 7
                :first-observed-at "2026-05-26T00:00:00Z" :last-reinforced-at "2026-06-01T00:00:00Z"}]
   :weaknesses [{:trait "drops formatting" :avoid-when "layout matters" :recommended-alternative "pass the raw text"
                 :confidence 0.8 :evidence-count 3
                 :first-observed-at "2026-05-27T00:00:00Z" :last-reinforced-at "2026-06-02T00:00:00Z"}]
   :summary "Calls a model." :version 3 :consolidated-from-event-count 12})

(defn- record-whole-bodies! [ctx]
  (command! ctx :living-description/record-node-type-description {:target-id :custom-node :body whole-body})
  (command! ctx :living-description/record-node-instance-description {:target-id node-instance-id :body whole-body})
  (command! ctx :living-description/record-tree-description {:target-id "fingerprint-A" :body whole-body})
  (command! ctx :living-description/record-workflow-description {:target-id workflow-id :body whole-body}))

(defn- markers [ctx]
  (into #{} (map :granularity) (events ctx #{:living-description/whole-bodies-converted})))

(deftest the-cutover-converts-the-whole-bodies-of-every-granularity-once
  (with-ctx [ctx]
    (record-whole-bodies! ctx)
    (is (not (:cognitect.anomalies/category (ontology/bring-up-to-date! ctx))))
    (doseq [[granularity target-id] [[:node-type :custom-node] [:node-instance node-instance-id]
                                     [:tree-fingerprint "fingerprint-A"] [:workflow workflow-id]]]
      (testing (str granularity)
        (let [claims (ontology/get-claims ctx granularity target-id)]
          (is (= 5 (count claims)))
          (is (every? #(= :legacy-corpus (:evidence-basis %)) claims))
          (is (= "Calls a model." (:summary (ontology/get-description ctx granularity target-id)))
              "the authored summary stays until a learned claim accrues")
          (is (= "2026-05-26T00:00:00Z" (:created-at (first (filter #(= :strength (:kind %)) claims))))
              "claims keep the body's dates"))))
    (is (= #{:tree-class :node-type :node-instance :tree-fingerprint :workflow} (markers ctx))
        "each granularity converts once, with its own marker")
    (let [recorded (count (events ctx #{:living-description/claim-deltas-recorded}))]
      (ontology/bring-up-to-date! ctx)
      (is (= recorded (count (events ctx #{:living-description/claim-deltas-recorded})))
          "a second cutover converts nothing")
      (is (= 5 (count (events ctx #{:living-description/whole-bodies-converted})))))))

(deftest an-unchanged-seed-converts-as-authored-and-an-edited-one-as-the-legacy-corpus
  (with-ctx [ctx]
    (let [{llm-id :target-id llm-body :body} (first node-type-seeds)
          {code-id :target-id code-body :body} (second node-type-seeds)
          {parent-id :target-id parent-body :body} (first behavior-seeds)
          {class-id :target-id class-body :body} (first structural-seeds)]
      (command! ctx :living-description/record-node-type-description {:target-id llm-id :body llm-body})
      (command! ctx :living-description/record-node-type-description {:target-id code-id :body (update code-body :version (fnil inc 0))})
      (command! ctx :living-description/record-tree-description {:target-id parent-id :body parent-body})
      (command! ctx :living-description/record-tree-description {:target-id class-id :body class-body})
      (ontology/bring-up-to-date! ctx)
      (doseq [[granularity id basis] [[:node-type llm-id :authored]
                                      [:node-type code-id :legacy-corpus]
                                      [:tree-fingerprint parent-id :authored]
                                      [:tree-fingerprint class-id :authored]]]
        (let [claims (ontology/get-claims ctx granularity id)]
          (is (seq claims) (str granularity " " id))
          (is (every? #(= basis (:evidence-basis %)) claims) (str granularity " " id))))
      (is (= :behavioral-subtree (:scope (ontology/get-description ctx :tree-fingerprint parent-id)))
          "a behavior stays a behavior")
      (is (= (or (names/derive-seed-name (:summary llm-body)) (str llm-id))
             (ontology/learning-target-label ctx :node-type llm-id))
          "an unchanged seed is given the name a seed has"))))

;; --- The fence ---

(deftest a-target-that-holds-claims-takes-no-whole-body
  (doseq [[granularity command target-id] [[:node-type :living-description/record-node-type-description :llm]
                                           [:node-instance :living-description/record-node-instance-description node-instance-id]
                                           [:tree-fingerprint :living-description/record-tree-description "fingerprint-A"]
                                           [:workflow :living-description/record-workflow-description workflow-id]]]
    (testing (str granularity)
      (with-ctx [ctx]
        (testing "a target with no claims takes a whole body"
          (is (not (:cognitect.anomalies/category (command! ctx command {:target-id target-id :body whole-body})))))
        (command! ctx :living-description/record-claim-deltas
                  {:granularity granularity :target-identifier target-id :evidence-event-count 0
                   :claim-set-version (ontology/get-claim-set-version ctx granularity target-id)
                   :deltas [{:operation :add :kind :capability :content "x" :episodes []
                             :from-legacy-corpus false :evidence-basis :classification-signature}]})
        (let [body-events #{:living-description/node-type-description-updated
                            :living-description/node-instance-description-updated
                            :living-description/tree-description-updated}
              before (count (events ctx body-events))
              result (command! ctx command {:target-id target-id :body whole-body})]
          (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category result)))
          (is (re-find #"holds claims" (str (:cognitect.anomalies/message result))))
          (is (= before (count (events ctx body-events)))))))))

(deftest a-birth-is-not-refused-by-the-fence
  (with-ctx [ctx]
    (let [result (command! ctx :classification/mint-behavioral-subtree
                           {:name "a-new-behavior" :parent-behavior (:target-id (first behavior-seeds))
                            :body (:body (first child-seeds)) :provenance :human-authored})]
      (is (not (:cognitect.anomalies/category result))))))

;; --- Hydration is a decision of its own ---

(defn- observe-fingerprint!
  "Record one run of a tree with `fingerprint` and one substantive judge score against the
   occurrence it names, so a consolidation's claims are grounded."
  [ctx fingerprint]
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

(defn- behavior-candidate [id]
  {:behavior-id id :confidence 0.9 :was-fresh-mint? false :reasoning "fits" :rerank-source :reranker})

(defmacro ^:private with-reflection [ops & body]
  `(with-redefs [llm/predict (fn [& _#] {:outputs {:operations ~ops} :usage {:total-tokens 1} :model "stub"})]
     ~@body))

(def ^:private one-strength
  [{:operation :add :kind :strength :content "merges the answers of the chunks into one table"}])

(deftest a-first-consolidation-of-a-tree-fingerprint-states-its-graph-keys-before-its-claims
  (with-ctx [ctx]
    (let [class-id (random-uuid) b1 (random-uuid) b2 (random-uuid)]
      (observe-fingerprint! ctx "fp-new")
      (with-reflection one-strength
        (with-redefs [ontology/classify-task (fn [_ _] {:assigned-tree-id class-id :was-fresh-mint? false :confidence 0.9})
                      ontology/classify-behaviors (fn [_ _] {:behaviors [(behavior-candidate b1) (behavior-candidate b2)]
                                                             :rerank-fallback? false})]
          (processors/consolidate! ctx :tree-fingerprint "fp-new")))
      (let [description (ontology/get-description ctx :tree-fingerprint "fp-new")
            decisions (events ctx #{:living-description/target-metadata-set :living-description/claim-deltas-recorded})]
        (is (= 1 (count (ontology/get-claims ctx :tree-fingerprint "fp-new"))))
        (is (= [:living-description/target-metadata-set :living-description/claim-deltas-recorded]
               (mapv :event/type decisions))
            "the graph keys are stated by a decision of their own, before the claim decision")
        (is (= {:parent-tree-id class-id :behavioral-subtree-ids [b1 b2]}
               (:metadata (first decisions))))
        (is (= class-id (:parent-tree-id description)))
        (is (= [b1 b2] (:behavioral-subtree-ids description)) "the claim assembly carries the keys forward")
        (is (empty? (events ctx #{:living-description/tree-description-updated}))
            "no whole body is written")
        (let [links (into #{} (map (juxt :source-uri :predicate :target-uri))
                          (lib/get-relationships ctx learning/learning-ontology-id))
              fingerprint-uri (logic/learning-target-uri :tree-fingerprint "fp-new")]
          (is (contains? links [fingerprint-uri learning/instance-of-property
                                (logic/learning-target-uri :tree-class class-id)]))
          (is (contains? links [(logic/learning-target-uri :tree-fingerprint b1) learning/composes-into-property
                                fingerprint-uri])))))))

(deftest a-fingerprint-nothing-classifies-states-no-graph-keys-and-keeps-its-claims
  (with-ctx [ctx]
    (observe-fingerprint! ctx "fp-orphan")
    (with-reflection one-strength
      (with-redefs [ontology/classify-task (fn [_ _] {:assigned-tree-id (random-uuid) :was-fresh-mint? true :confidence 0.1})
                    ontology/classify-behaviors (fn [_ _] {:behaviors [{:behavior-id (random-uuid) :confidence 0.0
                                                                         :was-fresh-mint? true :reasoning "" :rerank-source nil}]})]
        (processors/consolidate! ctx :tree-fingerprint "fp-orphan")))
    (is (= 1 (count (ontology/get-claims ctx :tree-fingerprint "fp-orphan"))))
    (is (empty? (events ctx #{:living-description/target-metadata-set})))))

(deftest a-second-consolidation-does-not-classify-again
  (with-ctx [ctx]
    (let [class-id (random-uuid) calls (atom 0)]
      (observe-fingerprint! ctx "fp-sticky")
      (with-reflection one-strength
        (with-redefs [ontology/classify-task (fn [_ _] (swap! calls inc) {:assigned-tree-id class-id :was-fresh-mint? false :confidence 0.9})
                      ontology/classify-behaviors (fn [_ _] (swap! calls inc) {:behaviors [(behavior-candidate (random-uuid))]})]
          (processors/consolidate! ctx :tree-fingerprint "fp-sticky")
          (is (= 2 @calls))
          (observe-fingerprint! ctx "fp-sticky")
          (processors/consolidate! ctx :tree-fingerprint "fp-sticky")))
      (is (= 2 @calls) "the graph keys are stated once")
      (is (= class-id (:parent-tree-id (ontology/get-description ctx :tree-fingerprint "fp-sticky")))))))

(deftest a-node-type-and-a-node-instance-state-no-graph-keys
  (doseq [[granularity target-id] [[:node-type :llm] [:node-instance node-instance-id]]]
    (with-ctx [ctx]
      (with-silent-reflection
        (with-redefs [ontology/classify-task (fn [& _] (throw (ex-info "never" {})))
                      ontology/classify-behaviors (fn [& _] (throw (ex-info "never" {})))]
          (processors/consolidate! ctx granularity target-id)))
      (is (empty? (events ctx #{:living-description/target-metadata-set}))))))

;; --- A node summary change counts toward its workflow ---


(defn- claim-event [granularity target-id basis episodes]
  {:event/type :living-description/claim-deltas-recorded
   :event/id (random-uuid)
   :granularity granularity :target-identifier target-id
   :deltas [{:operation :add :kind :capability :content "x" :episodes episodes
             :from-legacy-corpus false :evidence-basis basis}]
   :evidence-event-count 0 :claim-set-version 0 :recorded-at "2026-12-02T00:00:00Z"})

(deftest a-learned-claim-decision-on-a-node-instance-counts-toward-its-workflow
  (let [instance [workflow-id (random-uuid)]]
    (is (= [[:workflow workflow-id]]
           (logic/relevant-learning-targets (claim-event :node-instance instance :judged-occurrences [[(random-uuid) (random-uuid)]]))))
    (testing "a conversion of a whole body is not a change of the summary"
      (is (= [] (logic/relevant-learning-targets (claim-event :node-instance instance :authored []))))
      (is (= [] (logic/relevant-learning-targets (claim-event :node-instance instance :legacy-corpus [])))))
    (testing "a claim decision at another granularity is relevant to no workflow"
      (is (= [] (logic/relevant-learning-targets (claim-event :node-type :llm :judged-occurrences [])))))))

(defn- relevant-for-workflow [ctx]
  (filterv #(= :workflow (:target-type %)) (events ctx #{:living-description/relevant-learning-event-recorded})))

(deftest a-node-summary-change-counts-once-toward-its-tracked-workflow
  (with-ctx [ctx]
    (let [instance [workflow-id (random-uuid)]
          handler (:handler-fn (get @tp/processor-registry* :ontology/on-execution-completed-check-threshold))]
      (command! ctx :evaluation/set-learning-judges-enabled {:enabled? true})
      (command! ctx :living-description/set-tree-tracking {:sheet-id workflow-id :enabled? true})
      (testing "the processor listens for claim decisions"
        (is (contains? (:topics (get @tp/processor-registry* :ontology/on-execution-completed-check-threshold))
                       :living-description/claim-deltas-recorded)))
      (command! ctx :living-description/record-claim-deltas
                {:granularity :node-instance :target-identifier instance :evidence-event-count 0
                 :claim-set-version 0
                 :deltas [{:operation :add :kind :capability :content "x" :episodes []
                           :from-legacy-corpus false :evidence-basis :classification-signature}]})
      (let [[decision] (events ctx #{:living-description/claim-deltas-recorded})]
        (handler (assoc ctx :event decision))
        (handler (assoc ctx :event decision))
        (is (= [(:event/id decision)] (mapv :source-event-id (relevant-for-workflow ctx)))
            "one change, one relevant learning event, however often it is delivered")))))

;; --- Each target is described as what it is ---

(deftest a-claim-reflection-frames-its-target-as-what-it-is
  (let [instruction (fn [kind] (pr-str (logic/claim-reflection-workflow nil nil kind)))]
    (testing "each kind is described as what it is"
      (is (re-find #"NODE TYPE" (instruction :node-type)))
      (is (re-find #"NODE INSTANCE" (instruction :node-instance)))
      (is (re-find #"OBSERVED TREE" (instruction :tree-fingerprint)))
      (is (re-find #"BEHAVIOR" (instruction :behavior)))
      (is (re-find #"WORKFLOW" (instruction :workflow))))
    (testing "only its own"
      (is (not (re-find #"NODE INSTANCE|OBSERVED TREE|BEHAVIOR\b" (instruction :node-type))))
      (is (not (re-find #"NODE TYPE|OBSERVED TREE|BEHAVIOR\b" (instruction :node-instance))))
      (is (not (re-find #"NODE TYPE|NODE INSTANCE|BEHAVIOR\b" (instruction :tree-fingerprint))))
      (is (not (re-find #"NODE TYPE|NODE INSTANCE|OBSERVED TREE" (instruction :behavior))))
      (is (not (re-find #"NODE TYPE|NODE INSTANCE|OBSERVED TREE|BEHAVIOR\b" (instruction :workflow))))
      (is (not-any? #(re-find #"WORKFLOW" (instruction %)) [:node-type :node-instance :tree-fingerprint :behavior nil])))
    (testing "the reply contract is the same for every kind"
      (let [contract (fn [kind] (re-find #"OPERATIONS — the permitted keys.*Emit an empty operation list[^\"]*" (instruction kind)))]
        (is (some? (contract :node-type)))
        (is (apply = (map contract [:node-type :node-instance :tree-fingerprint :behavior :workflow :tree-class])))))
    (testing "a tree class and no kind keep the generic instruction"
      (is (= (instruction nil) (instruction :tree-class)))
      (is (= (pr-str (logic/claim-reflection-workflow nil nil)) (instruction nil))))))

(deftest a-failed-consolidation-of-a-workflow-records-its-failure
  (with-ctx [ctx]
    (with-redefs [llm/predict (fn [& _] (throw (ex-info "connection reset by peer" {})))]
      (processors/consolidate! ctx :workflow workflow-id))
    (let [[failure :as failures] (events ctx #{:living-description/consolidation-failed})]
      (is (= 1 (count failures)) "one terminal failure record, as for every other target")
      (is (= :workflow (:granularity failure)))
      (is (= workflow-id (:target-identifier failure)))
      (is (= :retries-exhausted (:reason failure))))))

(deftest a-workflows-claim-reflection-reads-its-node-and-delegated-summaries
  (let [reads-in (fn [kind] (let [text (pr-str (logic/claim-reflection-workflow nil nil kind))]
                              (into #{} (filter #(re-find (re-pattern (str ":reads \\[[^\\]]*" %)) text))
                                    [":node-summaries" ":delegated-summaries"])))]
    (is (= #{":node-summaries" ":delegated-summaries"} (reads-in :workflow)))
    (testing "no other kind is given them"
      (is (every? empty? (map reads-in [:node-type :node-instance :tree-fingerprint :behavior :tree-class nil]))))))

(deftest a-behavior-is-a-tree-fingerprint-that-states-its-scope
  (is (= :behavior (logic/claim-target-kind :tree-fingerprint {:scope :behavioral-subtree})))
  (is (= :tree-fingerprint (logic/claim-target-kind :tree-fingerprint {:scope :tree-class})))
  (is (= :tree-fingerprint (logic/claim-target-kind :tree-fingerprint nil)))
  (is (= :node-type (logic/claim-target-kind :node-type nil)))
  (is (= :node-instance (logic/claim-target-kind :node-instance nil)))
  (is (nil? (logic/claim-target-kind :tree-class nil))))

(deftest a-consolidation-reflects-over-the-kind-of-its-target
  (doseq [[granularity target-id framing] [[:node-type :llm #"NODE TYPE"]
                                           [:node-instance node-instance-id #"NODE INSTANCE"]
                                           [:tree-fingerprint "fp-kind" #"OBSERVED TREE"]]]
    (testing (str granularity)
      (with-ctx [ctx]
        (let [seen (atom [])]
          (with-redefs [llm/predict (fn [& args] (swap! seen conj (pr-str args))
                                      {:outputs {:operations []} :usage {:total-tokens 1} :model "stub"})]
            (processors/consolidate! ctx granularity target-id))
          (is (some #(re-find framing %) @seen)))))))

(deftest a-consolidation-of-a-behavior-reflects-over-a-behavior
  (with-ctx [ctx]
    (let [{:keys [target-id body]} (first behavior-seeds)
          seen (atom [])]
      (ontology/seed-baseline-corpus! ctx)
      (with-redefs [llm/predict (fn [& args] (swap! seen conj (pr-str args))
                                  {:outputs {:operations []} :usage {:total-tokens 1} :model "stub"})]
        (processors/consolidate! ctx :tree-fingerprint target-id))
      (is (some #(re-find #"BEHAVIOR" %) @seen))
      (is (not-any? #(re-find #"OBSERVED TREE" %) @seen))
      (is (= :behavioral-subtree (:scope body))))))

;; --- A conversion is not a consolidation ---

(deftest converting-whole-bodies-uses-none-of-the-hourly-consolidation-budget
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (record-whole-bodies! ctx)
    (let [counts (fn [] (into {} (map (fn [g] [g (read-models/get-recent-consolidation-count ctx g)]))
                              [:tree-class :node-type :node-instance :tree-fingerprint :workflow]))
          before (counts)
          claim-decisions (count (events ctx #{:living-description/claim-deltas-recorded}))]
      (ontology/bring-up-to-date! ctx)
      (is (< claim-decisions (count (events ctx #{:living-description/claim-deltas-recorded})))
          "the cutover recorded claim decisions")
      (is (= before (counts))
          "recording a whole body's claims is no model call: none of them is counted against the budget"))))

(deftest a-learned-claim-decision-is-a-consolidation
  (with-ctx [ctx]
    (command! ctx :living-description/record-claim-deltas
              {:granularity :node-type :target-identifier :llm :evidence-event-count 0 :claim-set-version 0
               :deltas [{:operation :add :kind :capability :content "x" :episodes []
                         :from-legacy-corpus false :evidence-basis :classification-signature}]})
    (is (= 1 (read-models/get-recent-consolidation-count ctx :node-type)))))
