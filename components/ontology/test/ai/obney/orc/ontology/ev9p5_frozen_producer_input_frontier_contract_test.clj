(ns ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
  "EV-9P5 propagated public integration contract.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium. This tracer owns exactly the eight
   EV-9P5 obligations below. It deliberately drives only the existing public
   evaluation, P1-P4 intake/query and Grain command boundaries. The causal
   cutoff is never caller-authored or exposed by a new public query."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.file-store.interface :as file-store]
            [ai.obney.orc.file-store-local.interface]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test :as p2]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test :as p4]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [taoensso.nippy :as nippy])
  (:import (java.nio.file Files)
           (java.security MessageDigest)
           (java.util Base64 UUID)
           (java.util.concurrent CountDownLatch TimeUnit)))

(def ev9p5-obligations
  ["entity-fields.ProducerInputFrontier"
   "entity-relationship.EvolverRun.producer_input_frontiers"
   "invariant.ProducerInputFrontierIsSettledAndImmutable"
   "rule-failure.EvaluateCompetencyQuestion.10"
   "rule-failure.EvaluateCompetencyQuestion.11"
   "rule-failure.EvaluateCompetencyQuestion.12"
   "rule-failure.EvaluateCompetencyQuestion.13"
   "rule-failure.EvaluateCompetencyQuestion.14"])

(def question-text "Which durable Person identities are represented?")
(def evidence-gap "The selected source evidence is not yet represented.")
(def source {:type :csv :path "fixtures/ev9p5-people.csv"})
(def selected-container {:name "alpha" :path "alpha.csv" :shape :table})
(def second-selected-container {:name "beta" :path "beta.csv" :shape :table})
(def budget {:limits [{:dimension :model-calls :amount 12 :enforcement :enforced}]})
(def retrieval-profile
  {:name "default" :signals [{:signal :graph-bfs :requirement :mandatory}]})
(def mandatory-stages
  #{:survey :requirements :vocabulary :model :extraction :reconcile
    :axiom-tbox :validation :cq-evaluation :fragmentation-check :export})
(def frontier-version "producer-input-frontier-v1")

(defonce ^:private root-gates (atom {}))
(defonce ^:private policy-controls (atom {}))

(declare oracle-canonical-value)

(defn- oracle-sort-key [value]
  (.encodeToString (Base64/getEncoder) (nippy/freeze value)))

(defn- oracle-map-entries [value]
  (let [entries (mapv (fn [[k v]]
                        [(oracle-canonical-value k) (oracle-canonical-value v)])
                      value)]
    (->> entries
         (group-by (comp oracle-sort-key first))
         (sort-by key)
         (mapcat (fn [[_ same-key]]
                   (if (next same-key)
                     (sort-by oracle-sort-key same-key)
                     same-key)))
         vec)))

(defn- oracle-canonical-value [value]
  (cond
    (record? value) [:record (.getName (class value)) (oracle-map-entries value)]
    (map? value) [:map (oracle-map-entries value)]
    (set? value) [:set (->> value (map oracle-canonical-value)
                            (sort-by oracle-sort-key) vec)]
    (map-entry? value) [:map-entry (mapv oracle-canonical-value value)]
    (vector? value) [:vector (mapv oracle-canonical-value value)]
    (list? value) [:list (mapv oracle-canonical-value value)]
    (sequential? value) [:sequential (mapv oracle-canonical-value value)]
    :else [:scalar value]))

(defn- lowercase-hex [^bytes value]
  (apply str (map #(format "%02x" (bit-and (int %) 0xff)) value)))

(defn- oracle-hash [value]
  (str "sha256:"
       (lowercase-hex
        (.digest (MessageDigest/getInstance "SHA-256")
                 (nippy/freeze (oracle-canonical-value value))))))

(defn- stable-uuid [value]
  (UUID/nameUUIDFromBytes (.getBytes (str value) "UTF-8")))

(defn derive-question [_]
  {:competency-questions [question-text]
   :rationale ["One run-owned evaluation fixture."]})

(def canonical-source-profiles-schema
  [:vector
   [:map
    [:run :uuid]
    [:source schemas/registered-source]
    [:containers [:vector :string]]
    [:sample-rows [:vector [:map [:source-path :string]]]]
    [:reference-signals [:vector [:map [:signal :keyword]]]]
    [:treatment-proposals [:vector [:map [:treatment :keyword]]]]
    [:profiled-at :string]]])

(defn derive-question-with-profiles [{:keys [inputs] :as ctx}]
  (assoc (derive-question ctx)
         :profiles
         (mapv (fn [source]
                 {:run (:evolution-run-id inputs)
                  :source source
                  :containers [(or (:path source) (name (:type source)))]
                  :sample-rows [{:source-path (:path source)}]
                  :reference-signals []
                  :treatment-proposals []
                  :profiled-at "ev9a-public-fixture-v1"})
               (:sources inputs))))

(defn hold-root [{:keys [inputs]}]
  (let [{:keys [entered release]} (get @root-gates (:evolution-run-id inputs))]
    (.countDown ^CountDownLatch entered)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    {:root-released true}))

(defn evaluate-question [{:keys [inputs]}]
  {:ontology-id (:ontology-id inputs)
   :cq-verdict [{:cq-index 0 :cq-text (:question-text inputs)
                 :verdict :fail :gaps [evidence-gap]}]})

(defn producer-behavior [_] {:producer-fixture-marker true})

(defn- candidate-reference-entries [frontier kinds]
  (->> (:eligible-groups frontier)
       (filter #(contains? kinds (:kind %)))
       (mapcat :occurrence-references)
       vec))

(defn catalog-policy
  "Closed policy double. It captures the exact public capability input and can
   pause after policy for CAS races. On pre-P5 production it returns the old
   structurally valid catalog so the test reaches the missing-frontier RED."
  [input]
  (let [run-id (or (:run-id input) (get-in input [:run :run-id]))
        control (get @policy-controls run-id)
        _ (swap! (:calls control) inc)
        _ (reset! (:last-input control) input)
        frontier (:producer-input-frontier input)
        behavior (or (:behavior input) (:behavior control))
        passes (if frontier
                 (:source-passes input)
                 (:source-passes control))
        base-candidates
        (vec
         (concat
          (map (fn [pass]
                 (merge behavior
                        {:producer-kind :remodel-and-extract
                         :scope {:kind :source-pass :pass (:pass-id pass)
                                 :container-names (vec (:selected-containers pass))}
                         :input-references
                         (into [(str "source-pass/" (:pass-id pass))]
                               (map #(str "container/" (:pass-id pass) "/" %)
                                    (:selected-containers pass)))}))
               passes)
          (mapcat
           (fn [pass]
             (map (fn [container]
                    (merge behavior
                           {:producer-kind :extract-under-revision
                            :scope {:kind :container-set :pass (:pass-id pass)
                                    :container-names [container]}
                            :input-references
                            [(str "source-pass/" (:pass-id pass))
                             (str "container/" (:pass-id pass) "/" container)
                             (str "model-spec-revision/"
                                  (:model-spec-revision-id pass))]}))
                  (:selected-containers pass)))
           passes)))
        reconcile-refs
        (candidate-reference-entries
         frontier #{:accepted-concept :attributed-relationship})
        axiom-refs (candidate-reference-entries frontier #{:candidate-axiom})
        candidates
        (cond-> base-candidates
          (seq reconcile-refs)
          (conj (merge behavior
                       {:producer-kind :reconcile-attributed-inputs
                        :scope {:kind :graph-wide :pass nil :container-names []}
                        :input-references reconcile-refs}))
          (seq axiom-refs)
          (conj (merge behavior
                       {:producer-kind :apply-axioms
                        :scope {:kind :graph-wide :pass nil :container-names []}
                        :input-references axiom-refs})))
        exclusions
        (cond-> []
          (empty? reconcile-refs)
          (conj {:producer-kind :reconcile-attributed-inputs
                 :scope {:kind :graph-wide :pass nil :container-names []}
                 :reason :no-attributed-inputs})
          (empty? axiom-refs)
          (conj {:producer-kind :apply-axioms
                 :scope {:kind :graph-wide :pass nil :container-names []}
                 :reason :no-durable-axiom-inputs}))]
    (when-let [entered (:policy-entered control)]
      (.countDown ^CountDownLatch entered))
    (when-let [release (:policy-release control)]
      (.await ^CountDownLatch release 30 TimeUnit/SECONDS))
    {:candidates candidates :exclusions exclusions}))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- code-sheet! [ctx name function-name blackboard reads writes]
  (let [sheet-id
        (orc/build-workflow!
         ctx (orc/workflow name
               (orc/blackboard blackboard)
               (orc/code name :fn function-name :reads reads :writes writes)))]
    (publish! ctx sheet-id name)
    sheet-id))

(defn- publish-fixtures! [ctx seed]
  (let [derive
        (code-sheet!
         ctx (str "ev9p5/derive/" seed)
         "ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test/derive-question-with-profiles"
         {:evolution-run-id :uuid :sources [:vector schemas/registered-source]
          :profiles canonical-source-profiles-schema
          :competency-questions [:vector :string] :rationale [:vector :string]}
         [:evolution-run-id :sources]
         [:profiles :competency-questions :rationale])
        evaluation
        (code-sheet!
         ctx (str "ev9p5/evaluate/" seed)
         "ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test/evaluate-question"
         {:ontology-id :uuid :question-text :string
          :cq-verdict [:vector [:map {:closed false}
                               [:cq-index :int] [:cq-text :string]
                               [:verdict [:enum :pass :fail :unknown]]]]}
         [:ontology-id :question-text] [:ontology-id :cq-verdict])
        author
        (code-sheet!
         ctx (str "ev9p5/model-author/" seed)
         "ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test/author-model-output"
         {:source-pass-id :uuid :fixture-key :keyword :reasoning :string
          :model-spec model/model-spec-contract-schema
          :candidate-axioms model/candidate-axioms-schema}
         [:source-pass-id :fixture-key]
         [:source-pass-id :reasoning :model-spec :candidate-axioms])
        malformed-author
        (code-sheet!
         ctx (str "ev9p5/malformed-model-author/" seed)
         "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/author-malformed-candidate-envelope"
         {:source-pass-id :uuid :reasoning :string
          :model-spec model/model-spec-contract-schema
          :candidate-axioms (get-in model/candidate-axioms-schema [2 2])}
         [:source-pass-id]
         [:source-pass-id :reasoning :model-spec :candidate-axioms])
        acceptance
        (code-sheet!
         ctx (str "ev9p5/model-acceptance/" seed)
         "ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test/accept-and-record-model-output"
         {:source-pass-id :uuid :authored-execution-trace-id :uuid
          :ontology-id :uuid :source schemas/registered-source
          :model-spec model/model-spec-contract-schema
          :model-spec-revision-id :uuid :carry-forward-reconciled? :boolean
          :carry-forward-status :keyword}
         [:source-pass-id :authored-execution-trace-id :ontology-id :source :model-spec]
         [:source-pass-id :authored-execution-trace-id :model-spec
          :model-spec-revision-id :carry-forward-reconciled? :carry-forward-status])
        extraction
        (code-sheet!
         ctx (str "ev9p5/extraction/" seed)
         "ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test/author-extraction"
         {:source-pass-id :uuid :container-key :string :fixture-key :keyword
          :model-spec-revision-id :uuid :model-spec model/model-spec-contract-schema
          :concept-drafts extract/concept-drafts-schema
          :relationship-drafts extract/relationship-drafts-schema}
         [:source-pass-id :container-key :fixture-key
          :model-spec-revision-id :model-spec]
         [:source-pass-id :container-key :model-spec-revision-id
          :model-spec :concept-drafts :relationship-drafts])
        behavior
        (code-sheet!
         ctx (str "ev9p5/producer/" seed)
         "ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test/producer-behavior"
         {:producer-fixture-marker :boolean} [] [:producer-fixture-marker])
        root
        (orc/build-workflow!
         ctx
         (orc/workflow ontology/canonical-evolution-workflow-name
           (orc/blackboard
            {:evolution-run-id :uuid :ontology-id :uuid :goal :string
             :sources [:vector schemas/registered-source]
             :budget [:map [:limits [:vector [:map
                                              [:dimension :keyword]
                                              [:amount :int]
                                              [:enforcement :keyword]]]]]
             :retrieval-profile
             [:map [:name :string]
              [:signals [:vector [:map [:signal :keyword]
                                       [:requirement :keyword]]]]]
             :mandatory-stages [:set :keyword]
             :max-container-extraction-attempts :int
             :profiles canonical-source-profiles-schema
             :competency-questions [:vector :string]
             :rationale [:vector :string]
             :root-released :boolean})
           (orc/sequence "derive then hold"
             (orc/delegate "derive question" :target-sheet-id derive
               :reads [:evolution-run-id :sources]
               :writes [:profiles :competency-questions :rationale])
             (orc/code "hold run"
               :fn "ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test/hold-root"
               :reads [:evolution-run-id] :writes [:root-released]))))]
    (publish! ctx root "EV-9P5 held canonical root")
    {:derive derive :evaluation evaluation :author author
     :malformed-author malformed-author
     :acceptance acceptance :extraction extraction :behavior behavior :root root}))

(defn- run-events [ctx run-id]
  (filterv #(= run-id (:run-id %)) (h/read-all-events ctx)))

(defn- events-of [ctx run-id types]
  (filterv #(contains? types (:event/type %)) (run-events ctx run-id)))

(def result-types
  #{:ontology/competency-question-evaluated
    :ontology/producer-input-frontier-recorded
    :ontology/competency-question-producer-catalog-recorded
    :ontology/competency-question-producer-recorded
    :ontology/competency-question-producer-excluded})

(defn- result-events [ctx run-id]
  (events-of ctx run-id result-types))

(defn- trace-terminal-events [ctx trace-id]
  (filterv #(and (= :sheet/tree-tick-completed (:event/type %))
                 (= trace-id (:tick-id %)))
           (h/read-all-events ctx)))

(defn- start-run! [ctx fixtures seed]
  (let [ontology-id (stable-uuid [seed :ontology])
        run-id (stable-uuid [seed :run])
        entered (CountDownLatch. 1)
        release (CountDownLatch. 1)
        _ (swap! root-gates assoc run-id {:entered entered :release release})
        created (ontology/create-ontology!
                 ctx {:command/id ontology-id :name (str "EV-9P5 " seed)
                      :scope :custom})
        running (future
                  (ontology/run-evolution!
                   ctx {:command/id run-id :ontology-id ontology-id
                        :goal "Freeze one trace-bounded Producer input frontier"
                        :sources [source] :budget budget
                        :retrieval-profile retrieval-profile
                        :mandatory-stages mandatory-stages
                        :max-container-extraction-attempts 3}))
        reached? (.await entered 5 TimeUnit/SECONDS)
        linked? (h/settle-until!
                 #(uuid? (:execution-trace-id
                           (ontology/get-evolver-run ctx run-id)))
                 :timeout-ms 5000)
        run (ontology/get-evolver-run ctx run-id)
        derive-trace
        (:tick-id
         (first
          (filter #(and (= :sheet/tree-tick-started (:event/type %))
                        (= (:execution-trace-id run) (:parent-tick-id %))
                        (= (:derive fixtures) (:sheet-id %)))
                  (h/read-all-events ctx))))
        derived (ontology/reconcile-derived-competency-questions!
                 ctx {:command/id (stable-uuid [seed :derive])
                      :run-id run-id :execution-trace-id derive-trace})
        question (first (ontology/get-evolution-competency-questions ctx run-id))]
    (is (= ontology-id (:ontology-id created)) (pr-str created))
    (is reached?)
    (is linked?)
    (is (nil? (::anom/category derived)) (pr-str derived))
    {:seed seed :ontology-id ontology-id :run-id run-id
     :run run :question question :running running :release release
     :fixtures fixtures}))

(defn- release-run! [{:keys [run-id running release]}]
  (when release (.countDown ^CountDownLatch release))
  (when running (deref running 10000 ::run-timeout))
  (swap! root-gates dissoc run-id)
  (swap! policy-controls dissoc run-id))

(defn- record-extraction-stage! [ctx run-id]
  (cp/process-command
   (assoc ctx :ontology/public-api? true
          :command {:command/name :ontology/record-evolution-stage
                    :command/id (random-uuid)
                    :command/timestamp (time/now)
                    :run-id run-id :stage :extraction})))

(defn- prepare-model! [ctx scenario]
  (let [{:keys [run-id run fixtures seed ontology-id]} scenario
        pass (first (ontology/get-source-passes ctx run-id))
        selection (ontology/record-container-selection!
                   ctx {:command/id (stable-uuid [seed :selection])
                        :pass-id (:pass-id pass)
                        :selected-containers
                        (or (:selected-container-descriptors scenario)
                            [selected-container])})
        author-id (stable-uuid [seed :model-author])
        acceptance-id (stable-uuid [seed :model-acceptance])
        authored (orc/execute ctx (:author fixtures)
                              {:source-pass-id (:pass-id pass)
                               :fixture-key :first}
                              :tick-id author-id
                              :parent-tick-id (:execution-trace-id run))
        accepted (orc/execute ctx (:acceptance fixtures)
                              {:source-pass-id (:pass-id pass)
                               :authored-execution-trace-id author-id
                               :ontology-id ontology-id :source (:source pass)
                               :model-spec p4/accepted-model-spec}
                              :tick-id acceptance-id
                              :parent-tick-id (:execution-trace-id run))
        reconciled (ontology/reconcile-accepted-model-output!
                    ctx {:command/id (stable-uuid [seed :model-reconcile])
                         :pass-id (:pass-id pass)
                         :authored-execution-trace-id author-id
                         :acceptance-execution-trace-id acceptance-id})
        output (first (ontology/get-attributed-model-outputs ctx run-id))]
    (is (nil? (::anom/category selection)) (pr-str selection))
    (is (= :success (:status authored)) (pr-str authored))
    (is (= :success (:status accepted)) (pr-str accepted))
    (is (nil? (::anom/category reconciled)) (pr-str reconciled))
    (assoc scenario :pass pass :model-output output
           :model-author-trace author-id :model-acceptance-trace acceptance-id)))

(defn- reconcile-model-evidence! [ctx scenario author-sheet suffix malformed?]
  (let [{:keys [run-id run fixtures seed ontology-id]} scenario
        pass (or (:pass scenario)
                 (first (ontology/get-source-passes ctx run-id)))
        author-id (stable-uuid [seed suffix :model-author])
        acceptance-id (stable-uuid [seed suffix :model-acceptance])
        authored (orc/execute
                  ctx author-sheet
                  (cond-> {:source-pass-id (:pass-id pass)}
                    (not malformed?) (assoc :fixture-key :first))
                  :tick-id author-id
                  :parent-tick-id (:execution-trace-id run))
        accepted (orc/execute
                  ctx (:acceptance fixtures)
                  {:source-pass-id (:pass-id pass)
                   :authored-execution-trace-id author-id
                   :ontology-id ontology-id :source (:source pass)
                   :model-spec p4/accepted-model-spec}
                  :tick-id acceptance-id
                  :parent-tick-id (:execution-trace-id run))
        reconciled
        (ontology/reconcile-accepted-model-output!
         ctx {:command/id (stable-uuid [seed suffix :model-reconcile])
              :pass-id (:pass-id pass)
              :authored-execution-trace-id author-id
              :acceptance-execution-trace-id acceptance-id})]
    (is (= :success (:status authored)) (pr-str authored))
    (is (= :success (:status accepted)) (pr-str accepted))
    (is (nil? (::anom/category reconciled)) (pr-str reconciled))
    (assoc scenario :pass pass :model-output
           (first (ontology/get-attributed-model-outputs ctx run-id))
           :last-model-result reconciled :model-author-trace author-id
           :model-acceptance-trace acceptance-id)))

(defn- execute-extraction-for!
  [ctx scenario suffix container-key fixture-key]
  (let [{:keys [run fixtures seed pass model-output]} scenario
        trace-id (stable-uuid [seed suffix :extraction])
        executed
        (orc/execute ctx (:extraction fixtures)
                     {:source-pass-id (:pass-id pass) :container-key container-key
                      :fixture-key fixture-key
                      :model-spec-revision-id (:model-spec-revision model-output)
                      :model-spec p4/accepted-model-spec}
                     :tick-id trace-id
                     :parent-tick-id (:execution-trace-id run))]
    (is (= :success (:status executed)) (pr-str executed))
    (assoc scenario :extraction-trace trace-id
           :extraction-container-key container-key)))

(defn- execute-extraction! [ctx scenario suffix]
  (execute-extraction-for!
   ctx scenario suffix "alpha" :first-alpha-1))

(defn- reconcile-extraction! [ctx scenario suffix]
  (let [{:keys [seed pass extraction-trace extraction-container-key run-id]}
        scenario
        attempt (ontology/reconcile-container-extraction-attempt!
                 ctx {:command/id (stable-uuid [seed suffix :attempt])
                      :pass-id (:pass-id pass)
                      :container-key extraction-container-key
                      :execution-trace-id extraction-trace})
        projected
        (first (filter #(= extraction-trace (:execution-trace-id %))
                       (:extraction-attempts
                        (first (ontology/get-source-passes ctx run-id)))))
        drafts (when projected
                 (ontology/reconcile-attributed-concept-drafts!
                  ctx {:command/id (stable-uuid [seed suffix :drafts])
                       :attempt-id (:attempt-id projected)}))]
    (is (nil? (::anom/category attempt)) (pr-str attempt))
    (is (some? projected))
    (is (nil? (::anom/category drafts)) (pr-str drafts))
    (assoc scenario :attempt projected)))

(defn- prepare-complete-input! [ctx scenario]
  (let [prepared (reconcile-extraction!
                  ctx
                  (execute-extraction! ctx (prepare-model! ctx scenario) :initial)
                  :initial)
        completed (record-extraction-stage! ctx (:run-id prepared))]
    (is (or (nil? (::anom/category completed))
            (and (= ::anom/conflict (::anom/category completed))
                 (some #(and (= :ontology/evolution-stage-completed
                                 (:event/type %))
                              (= :extraction (:stage %)))
                       (run-events ctx (:run-id prepared)))))
        (pr-str completed))
    prepared))

(defn- prepare-two-container-input! [ctx scenario]
  (let [modeled
        (prepare-model!
         ctx (assoc scenario :selected-container-descriptors
                    [selected-container second-selected-container]))
        alpha
        (reconcile-extraction!
         ctx (execute-extraction-for!
              ctx modeled :alpha "alpha" :first-alpha-1)
         :alpha)
        beta
        (reconcile-extraction!
         ctx (execute-extraction-for!
              ctx alpha :beta "beta" :first-beta)
         :beta)
        completed (record-extraction-stage! ctx (:run-id beta))]
    (is (or (nil? (::anom/category completed))
            (and (= ::anom/conflict (::anom/category completed))
                 (some #(and (= :ontology/evolution-stage-completed
                                 (:event/type %))
                              (= :extraction (:stage %)))
                       (run-events ctx (:run-id beta)))))
        (pr-str completed))
    beta))

(defn- execute-evaluation! [ctx scenario suffix]
  (let [{:keys [seed run question fixtures]} scenario
        trace-id (stable-uuid [seed suffix :evaluation])
        result (orc/execute ctx (:evaluation fixtures)
                            {:ontology-id (:ontology-id scenario)
                             :question-text (:question question)}
                            :tick-id trace-id
                            :parent-tick-id (:execution-trace-id run))]
    (is (= :success (:status result)) (pr-str result))
    (is (= 1 (count (trace-terminal-events ctx trace-id))))
    (assoc scenario :evaluation-trace trace-id
           :evaluation-command-id (stable-uuid [seed suffix :evaluation-command]))))

(defn- arm-policy! [scenario & {:keys [pause?]}]
  (let [calls (atom 0) last-input (atom nil)
        entered (when pause? (CountDownLatch. 1))
        release (when pause? (CountDownLatch. 1))
        behavior {:behavior-id (str (get-in scenario [:fixtures :behavior]))
                  :behavior-version "1"}
        pass (:pass scenario)
        source-passes
        [{:pass-id (:pass-id pass)
          :selected-containers
          (mapv :name (or (:selected-container-descriptors scenario)
                          [selected-container]))
          :model-spec-revision-id
          (get-in scenario [:model-output :model-spec-revision])}]
        control {:calls calls :last-input last-input :behavior behavior
                 :source-passes source-passes
                 :policy-entered entered :policy-release release}]
    (swap! policy-controls assoc (:run-id scenario) control)
    (assoc scenario :policy control)))

(defn- evaluation-call [ctx scenario]
  (ontology/reconcile-competency-question-evaluation!
   (if (contains? ctx :ontology/competency-question-producer-catalog-fn)
     ctx
     (assoc ctx :ontology/competency-question-producer-catalog-fn catalog-policy))
   {:command/id (:evaluation-command-id scenario)
    :run-id (:run-id scenario)
    :question-id (get-in scenario [:question :question-id])
    :execution-trace-id (:evaluation-trace scenario)}))

(defn- expected-frontier-digest [scenario ledger]
  (oracle-hash
   {:version frontier-version :run-id (:run-id scenario)
    :question-id (get-in scenario [:question :question-id])
    :evaluation-trace-id (:evaluation-trace scenario)
    :eligible-groups (:eligible-groups ledger)
    :ineligible-occurrences (:ineligible-occurrences ledger)}))

(defn- ledger-occurrence-references [ledger]
  (set (mapcat :occurrence-references
               (concat (:eligible-groups ledger)
                       (:ineligible-occurrences ledger)))))

(defn- public-attempt-occurrence-references
  [ctx run-id attempt-id]
  (let [draft-ids
        (->> (ontology/get-concept-drafts ctx run-id)
             (filter #(= attempt-id (:attempt %)))
             (map :draft-id)
             set)
        concept-references
        (->> (ontology/get-accepted-draft-contributions ctx run-id)
             (filter #(contains? draft-ids (:draft %)))
             (map :contribution-id)
             set)
        relationship-references
        (->> (ontology/get-attributed-relationship-drafts ctx run-id)
             (filter #(= attempt-id (:attempt %)))
             (map :relationship-draft-id)
             set)]
    {:concept-references concept-references
     :relationship-references relationship-references
     :all-references (into concept-references relationship-references)}))

(defn- assert-closed-policy-input! [scenario]
  (let [input @(:last-input (:policy scenario))
        frontier (:producer-input-frontier input)]
    (is (= #{:policy-id :policy-version :run-id :question :behavior
             :source-passes :producer-input-frontier}
           (set (keys input))))
    (is (= #{:question-id :question :evidence-gap}
           (set (keys (:question input)))))
    (is (= #{:behavior-id :behavior-version}
           (set (keys (:behavior input)))))
    (is (every? #(= #{:pass-id :selected-containers
                      :model-spec-revision-id}
                    (set (keys %)))
                (:source-passes input)))
    (is (= #{:frontier-id :frontier-digest :eligible-groups
             :ineligible-occurrences}
           (set (keys frontier))))
    (is (= (:run-id scenario) (:run-id input)))
    (is (= (get-in scenario [:question :question-id])
           (get-in input [:question :question-id])))
    (is (not-any? #(contains? input %)
                  [:causal-cutoff :cutoff-event-id :terminal-fingerprint]))))

(defn- assert-frozen-result! [ctx scenario result current-ledger]
  (let [run-id (:run-id scenario)
        question-id (get-in scenario [:question :question-id])
        trace-id (:evaluation-trace scenario)
        evaluation-id
        (stable-uuid (str "competency-question-evaluation/" run-id "/"
                          question-id "/" trace-id))
        frontier-id
        (stable-uuid (str "producer-input-frontier/" run-id "/"
                          question-id "/" trace-id))
        frontier (:producer-input-frontier result)
        catalog (:producer-catalog result)
        result-events (result-events ctx run-id)
        frontier-event
        (first (filter #(= :ontology/producer-input-frontier-recorded
                           (:event/type %)) result-events))
        detail (ontology/get-evolution-competency-question ctx run-id question-id)
        projected-evaluation (first (:evaluations detail))
        projected-catalog (:producer-catalog projected-evaluation)
        run (ontology/get-evolver-run ctx run-id)
        expected-frontier
        {:frontier-id frontier-id :run run-id :question question-id
         :evaluation-trace trace-id
         :eligible-groups (:eligible-groups current-ledger)
         :ineligible-occurrences (:ineligible-occurrences current-ledger)
         :frontier-digest (expected-frontier-digest scenario current-ledger)}]
    (is (nil? (::anom/category result)) (pr-str result))
    (is (= #{:run-id :question-id :evaluation-id
             :producer-input-frontier :producer-catalog}
           (set (keys result))))
    (is (= evaluation-id (:evaluation-id result)))
    (is (= expected-frontier (dissoc frontier :frozen-at)))
    (is (string? (:frozen-at frontier)))
    (is (= frontier-id (:input-frontier-id catalog)))
    (is (= frontier (:input-frontier catalog)))
    (is (= [:ontology/competency-question-evaluated
            :ontology/producer-input-frontier-recorded
            :ontology/competency-question-producer-catalog-recorded
            :ontology/competency-question-producer-recorded
            :ontology/competency-question-producer-recorded
            :ontology/competency-question-producer-recorded
            :ontology/competency-question-producer-recorded]
           (mapv :event/type result-events)))
    (is (= #{:frontier-id :run-id :ontology-id :question-id
             :evaluation-trace-id :eligible-groups :ineligible-occurrences
             :frontier-digest-version :frontier-digest :frozen-at}
           (-> frontier-event
               (dissoc :event/id :event/type :event/timestamp :event/tags)
               keys set)))
    (is (= frontier-version (:frontier-digest-version frontier-event)))
    (is (= (:frontier-digest expected-frontier) (:frontier-digest frontier-event)))
    (is (= #{[:ontology (:ontology-id scenario)] [:evolution-run run-id]
             [:competency-question question-id]
             [:competency-question-evaluation evaluation-id]
             [:producer-input-frontier frontier-id]
             [:competency-question-evaluation-command
              (:evaluation-command-id scenario)]
             [:tick trace-id]}
           (:event/tags frontier-event)))
    (is (= frontier (:producer-input-frontier projected-evaluation)))
    (is (= frontier (:input-frontier projected-catalog)))
    (is (= [frontier-id] (:producer-input-frontiers run)))
    (is (not (contains? detail :producer-input-frontiers)))
    (is (= [:remodel-and-extract :extract-under-revision
            :reconcile-attributed-inputs :apply-axioms]
           (mapv :producer-kind (:producers catalog))))
    (is (empty? (:exclusions catalog)))
    (is (= (:input-digest catalog) (:input-digest projected-catalog)))
    (is (= (:result-digest catalog) (:result-digest projected-catalog)))
    result))

(defn- duplicate-terminal! [ctx scenario]
  (let [original (first (trace-terminal-events ctx (:evaluation-trace scenario)))]
    (es/append
     (:event-store ctx)
     {:tenant-id (:tenant-id ctx)
      :events [(es/->event
                {:type :sheet/tree-tick-completed
                 :tags (:event/tags original)
                 :body (-> original
                           (dissoc :event/id :event/type :event/timestamp
                                   :event/tags)
                           (assoc :status :completed :root-status :failure))})]})))

(defn- append-b-only-coordinate! [ctx scenario]
  ;; Ratified adversarial event seam: copy one schema-valid Relationship fact
  ;; but give it a distinct occurrence identity. Its attempt trace completed
  ;; before the evaluation cutoff, so delivery after policy must change B while
  ;; leaving the terminal fingerprint T unchanged.
  (let [original
        (first (events-of ctx (:run-id scenario)
                          #{:ontology/attributed-relationship-draft-recorded}))
        relationship-id (stable-uuid [(:seed scenario) :b-only-relationship])]
    (is (some? original))
    (es/append
     (:event-store ctx)
     {:tenant-id (:tenant-id ctx)
      :events [(es/->event
                {:type :ontology/attributed-relationship-draft-recorded
                 :tags (-> (:event/tags original)
                           (disj [:attributed-relationship-draft
                                  (:relationship-draft-id original)])
                           (conj [:attributed-relationship-draft relationship-id]))
                 :body (-> original
                           (dissoc :event/id :event/type :event/timestamp
                                   :event/tags)
                           (assoc :relationship-draft-id relationship-id
                                  :authored-ordinal
                                  (inc (:authored-ordinal original))))})]})))

(deftest freezes-one-complete-frontier-and-replay-never-rereads
  (testing "the existing public evaluation command freezes and replays the exact bounded P1-P4 ledger"
    (is (= 8 (count ev9p5-obligations)
           (count (distinct ev9p5-obligations))))
    (h/with-async-test-context [ctx]
      (let [fixtures (publish-fixtures! ctx "complete")
            scenario (arm-policy!
                      (execute-evaluation!
                       ctx
                       (prepare-complete-input!
                        ctx (start-run! ctx fixtures "complete"))
                       :first))]
        (try
          (let [ledger-before (ontology/get-producer-input-ledger
                               ctx (:run-id scenario))
                event-count-before (count (result-events ctx (:run-id scenario)))
                result (evaluation-call ctx scenario)
                accepted (assert-frozen-result! ctx scenario result ledger-before)
                _ (assert-closed-policy-input! scenario)
                calls-before @(:calls (:policy scenario))
                events-after-first (result-events ctx (:run-id scenario))
                replay-ledger-calls (atom 0)
                replay
                (evaluation-call
                 (assoc ctx
                        :ontology/producer-input-ledger-semantic-hash-fn
                        (fn [_]
                          (swap! replay-ledger-calls inc)
                          (throw (ex-info "replay must not read ledger" {})))
                        :ontology/competency-question-producer-catalog-fn
                        (fn [_]
                          (throw (ex-info "replay must not call policy" {}))))
                 scenario)
                events-after-replay (result-events ctx (:run-id scenario))]
            (is (< event-count-before (count events-after-first)))
            (is (= accepted replay))
            (is (= 1 calls-before @(:calls (:policy scenario))))
            (is (zero? @replay-ledger-calls))
            (is (= events-after-first events-after-replay))
            (is (= (:producer-input-frontier accepted)
                   (:producer-input-frontier replay))))
          (finally (release-run! scenario)))))))

(deftest first-write-fails-closed-for-unsettled-and-cutoff-relative-evidence
  (testing "pre-cutoff terminal-but-unreconciled work blocks while post-cutoff work is irrelevant"
    (doseq [case-name [:pre-cutoff-unreconciled :post-cutoff-intake]]
      (h/with-async-test-context [ctx]
        (let [fixtures (publish-fixtures! ctx (name case-name))
              base (prepare-model!
                    ctx (start-run! ctx fixtures (name case-name)))
              scenario
              (case case-name
                :pre-cutoff-unreconciled
                (arm-policy!
                 (execute-evaluation!
                  ctx (execute-extraction! ctx base :late) :first))
                :post-cutoff-intake
                (let [bounded
                      (reconcile-extraction!
                       ctx (execute-extraction! ctx base :bounded) :bounded)
                      completed
                      (record-extraction-stage! ctx (:run-id bounded))
                      _
                      (is (or (nil? (::anom/category completed))
                              (and (= ::anom/conflict (::anom/category completed))
                                   (some #(and
                                           (= :ontology/evolution-stage-completed
                                              (:event/type %))
                                           (= :extraction (:stage %)))
                                         (run-events ctx (:run-id bounded)))))
                          (pr-str completed))
                      bounded-terminal
                      (first (trace-terminal-events
                              ctx (get-in bounded [:attempt :execution-trace-id])))
                      bounded-stage
                      (first (filter #(and
                                      (= :ontology/evolution-stage-completed
                                         (:event/type %))
                                      (= :extraction (:stage %)))
                                    (run-events ctx (:run-id bounded))))
                      evaluated (execute-evaluation! ctx bounded :first)
                      cutoff-terminal
                      (first (trace-terminal-events
                              ctx (:evaluation-trace evaluated)))
                      bounded-ledger
                      (ontology/get-producer-input-ledger ctx (:run-id evaluated))
                      post-executed
                      (execute-extraction! ctx evaluated :post-cutoff)
                      post-terminal
                      (first (trace-terminal-events
                              ctx (:extraction-trace post-executed)))
                      post-settled
                      (reconcile-extraction! ctx post-executed :post-cutoff)]
                  (arm-policy!
                   (assoc post-settled
                          :expected-bounded-ledger bounded-ledger
                          :bounded-attempt (:attempt bounded)
                          :bounded-terminal-id (:event/id bounded-terminal)
                          :bounded-stage-id (:event/id bounded-stage)
                          :cutoff-id (:event/id cutoff-terminal)
                          :post-terminal-id (:event/id post-terminal)))))]
          (try
            (let [before (count (result-events ctx (:run-id scenario)))
                  result (evaluation-call ctx scenario)
                  after (count (result-events ctx (:run-id scenario)))]
              (if (= case-name :pre-cutoff-unreconciled)
                (do
                  (is (= ::anom/conflict (::anom/category result)) (pr-str result))
                  (is (zero? @(:calls (:policy scenario))))
                  (is (= before after)))
                (do
                  (is (nil? (::anom/category result)) (pr-str result))
                  (is (= 1 @(:calls (:policy scenario))))
                  (let [run-id (:run-id scenario)
                        question-id (get-in scenario [:question :question-id])
                        bounded-ledger (:expected-bounded-ledger scenario)
                        current-ledger
                        (ontology/get-producer-input-ledger ctx run-id)
                        bounded-references
                        (ledger-occurrence-references bounded-ledger)
                        current-references
                        (ledger-occurrence-references current-ledger)
                        projected-attempts
                        (:extraction-attempts
                         (first (ontology/get-source-passes ctx run-id)))
                        {:keys [concept-references relationship-references
                                all-references]}
                        (public-attempt-occurrence-references
                         ctx run-id (get-in scenario [:attempt :attempt-id]))
                        frontier (:producer-input-frontier result)
                        catalog (:producer-catalog result)
                        detail
                        (ontology/get-evolution-competency-question
                         ctx run-id question-id)
                        projected-evaluation
                        (some #(when (= (:evaluation-trace scenario)
                                        (:execution-trace %))
                                 %)
                              (:evaluations detail))
                        expected-frontier
                        {:frontier-id
                         (stable-uuid
                          (str "producer-input-frontier/" run-id "/"
                               question-id "/" (:evaluation-trace scenario)))
                         :run run-id
                         :question question-id
                         :evaluation-trace (:evaluation-trace scenario)
                         :eligible-groups (:eligible-groups bounded-ledger)
                         :ineligible-occurrences
                         (:ineligible-occurrences bounded-ledger)
                         :frontier-digest
                         (expected-frontier-digest scenario bounded-ledger)}]
                    (is (= 2 (count projected-attempts))
                        "one bounded and one post-cutoff attempt are public")
                    (is (= #{(get-in scenario [:bounded-attempt :attempt-id])
                             (get-in scenario [:attempt :attempt-id])}
                           (set (map :attempt-id projected-attempts))))
                    (is (not= (get-in scenario [:bounded-attempt :attempt-id])
                              (get-in scenario [:attempt :attempt-id]))
                        "the post-cutoff attempt is genuinely distinct")
                    (is (= #{:succeeded}
                           (set (map :outcome projected-attempts))))
                    (is (neg? (compare (:bounded-terminal-id scenario)
                                       (:cutoff-id scenario)))
                        "the first successful Extract terminal is pre-cutoff")
                    (is (neg? (compare (:bounded-stage-id scenario)
                                       (:cutoff-id scenario)))
                        "the Extract stage is complete before cutoff")
                    (is (neg? (compare (:cutoff-id scenario)
                                       (:post-terminal-id scenario)))
                        "the second successful Extract terminal is post-cutoff")
                    (is (seq bounded-references)
                        "the bounded ledger contains real pre-cutoff intake")
                    (is (seq concept-references)
                        "the public Concept projection identifies post-cutoff occurrences")
                    (is (seq relationship-references)
                        "the public Relationship projection identifies post-cutoff occurrences")
                    (is (= all-references
                           (set (remove bounded-references current-references)))
                        "the unbounded P4 ledger adds exactly the known post-cutoff occurrences")
                    (is (= current-references
                           (into bounded-references all-references)))
                    (is (not= bounded-ledger current-ledger)
                        "the public current P4 ledger is genuinely newer than the cutoff")
                    (is (= expected-frontier (dissoc frontier :frozen-at))
                        "the frozen frontier is independently derived from pre-cutoff P4 evidence")
                    (is (empty? (filter all-references
                                        (ledger-occurrence-references frontier)))
                        "post-cutoff Concept/Relationship occurrences are excluded")
                    (is (= frontier
                           (:producer-input-frontier projected-evaluation)))
                    (is (= frontier (:input-frontier catalog)))
                    (is (= frontier
                           (get-in projected-evaluation
                                   [:producer-catalog :input-frontier])))))))
            (finally (release-run! scenario))))))))

(def catalog-guard-anomaly-message
  "Producer catalog must be the complete canonical durable v1 snapshot")

(defn- descriptor-only-catalog? [catalog]
  (and (= #{:candidates :exclusions} (set (keys catalog)))
       (vector? (:candidates catalog))
       (vector? (:exclusions catalog))
       (every? #(= #{:producer-kind :scope :behavior-id :behavior-version
                      :input-references}
                    (set (keys %)))
               (:candidates catalog))
       (every? #(= #{:producer-kind :scope :reason} (set (keys %)))
               (:exclusions catalog))))

(defn- catalog-coordinate [candidate]
  [(:producer-kind candidate) (:scope candidate) (:input-references candidate)])

(defn- catalog-generic-fields-valid?
  [catalog pass-id selected-container-names]
  (let [selected (set selected-container-names)]
    (and
     (descriptor-only-catalog? catalog)
     (every?
      (fn [{:keys [producer-kind scope behavior-id behavior-version
                   input-references]}]
        (and (string? behavior-id) (not-empty behavior-id)
             (string? behavior-version) (not-empty behavior-version)
             (vector? input-references) (seq input-references)
             (every? #(or (string? %) (uuid? %)) input-references)
             (case producer-kind
               :remodel-and-extract
               (= {:kind :source-pass :pass pass-id
                   :container-names selected-container-names}
                  scope)
               :extract-under-revision
               (and (= :container-set (:kind scope))
                    (= pass-id (:pass scope))
                    (seq (:container-names scope))
                    (every? selected (:container-names scope)))
               :reconcile-attributed-inputs
               (= {:kind :graph-wide :pass nil :container-names []} scope)
               :apply-axioms
               (= {:kind :graph-wide :pass nil :container-names []} scope)
               false)))
      (:candidates catalog))
     (every?
      (fn [{:keys [producer-kind scope reason]}]
        (and (contains? #{:reconcile-attributed-inputs :apply-axioms}
                        producer-kind)
             (= {:kind :graph-wide :pass nil :container-names []} scope)
             (contains? #{:no-attributed-inputs :no-durable-axiom-inputs}
                        reason)))
      (:exclusions catalog)))))

(defn- catalog-complete-structural-superset?
  [catalog selected-container-names]
  (let [candidates (:candidates catalog)
        by-kind (group-by :producer-kind candidates)
        extraction-containers
        (set (mapcat #(get-in % [:scope :container-names])
                     (get by-kind :extract-under-revision)))]
    (boolean
     (and (seq (get by-kind :remodel-and-extract))
          (= (set selected-container-names) extraction-containers)
          (seq (get by-kind :reconcile-attributed-inputs))
          (seq (get by-kind :apply-axioms))))))

(defn- catalog-exact-v1-expansion? [catalog pass-id revision-id]
  (every?
   (fn [candidate]
     (if (= :extract-under-revision (:producer-kind candidate))
       (let [names (get-in candidate [:scope :container-names])
             container (first names)]
         (and (= 1 (count names))
              (= {:kind :container-set :pass pass-id
                  :container-names [container]}
                 (:scope candidate))
              (= [(str "source-pass/" pass-id)
                  (str "container/" pass-id "/" container)
                  (str "model-spec-revision/" revision-id)]
                 (:input-references candidate))))
       true))
   (:candidates catalog)))

(defn- catalog-coordinates-unique? [catalog]
  (let [coordinates (mapv catalog-coordinate (:candidates catalog))]
    (= (count coordinates) (count (distinct coordinates)))))

(defn- catalog-order-key [candidate]
  [(get {:remodel-and-extract 0 :extract-under-revision 1
         :reconcile-attributed-inputs 2 :apply-axioms 3}
        (:producer-kind candidate) 99)
   (pr-str (get-in candidate [:scope :container-names]))])

(defn- catalog-canonically-ordered? [catalog]
  (= (:candidates catalog)
     (vec (sort-by catalog-order-key (:candidates catalog)))))

(defn- catalog-guard-results [catalog selected-container-names pass-id revision-id]
  {:complete-structural-superset
   (catalog-complete-structural-superset? catalog selected-container-names)
   :exact-v1-expansion
   (catalog-exact-v1-expansion? catalog pass-id revision-id)
   :coordinate-uniqueness
   (catalog-coordinates-unique? catalog)
   :canonical-order
   (catalog-canonically-ordered? catalog)})

(defn- replace-extracts-with-all-container-coordinate
  [catalog pass-id revision-id selected-container-names]
  (let [candidates (:candidates catalog)
        first-index (first (keep-indexed
                            #(when (= :extract-under-revision
                                      (:producer-kind %2)) %1)
                            candidates))
        behavior (select-keys (nth candidates first-index)
                              [:behavior-id :behavior-version])
        replacement
        (merge behavior
               {:producer-kind :extract-under-revision
                :scope {:kind :container-set :pass pass-id
                        :container-names selected-container-names}
                :input-references
                (vec (concat [(str "source-pass/" pass-id)]
                             (map #(str "container/" pass-id "/" %)
                                  selected-container-names)
                             [(str "model-spec-revision/" revision-id)]))})
        without-extracts
        (vec (remove #(= :extract-under-revision (:producer-kind %))
                     candidates))]
    (assoc catalog :candidates
           (vec (concat (subvec without-extracts 0 first-index)
                        [replacement]
                        (subvec without-extracts first-index))))))

(defn- catalog-public-snapshot [ctx scenario]
  {:result-events (result-events ctx (:run-id scenario))
   :run-frontiers (:producer-input-frontiers
                   (ontology/get-evolver-run ctx (:run-id scenario)))
   :question (select-keys
              (ontology/get-evolution-competency-question
               ctx (:run-id scenario) (get-in scenario [:question :question-id]))
              [:evaluations :producer-catalogs :producers
               :producer-exclusions :producer-input-frontiers])})

(deftest rejects-each-catalog-guard-with-an-isolating-public-witness
  (testing "each of .11 through .14 alone rejects one otherwise-valid closed catalog"
    (h/with-async-test-context [ctx]
      (let [fixtures (publish-fixtures! ctx "isolated-catalog-guards")
            scenario
            (arm-policy!
             (execute-evaluation!
              ctx
              (prepare-two-container-input!
               ctx (start-run! ctx fixtures "isolated-catalog-guards"))
              :first))
            ledger (ontology/get-producer-input-ledger ctx (:run-id scenario))
            pass-id (get-in scenario [:pass :pass-id])
            revision-id (get-in scenario [:model-output :model-spec-revision])
            container-names ["alpha" "beta"]
            valid
            (catalog-policy
             {:run-id (:run-id scenario)
              :behavior (get-in scenario [:policy :behavior])
              :source-passes (get-in scenario [:policy :source-passes])
              :producer-input-frontier
              {:frontier-id (stable-uuid [(:seed scenario) :oracle-frontier])
               :frontier-digest "sha256:oracle"
               :eligible-groups (:eligible-groups ledger)
               :ineligible-occurrences (:ineligible-occurrences ledger)}})
            _ (reset! (get-in scenario [:policy :calls]) 0)
            extraction-indexes
            (vec (keep-indexed
                  #(when (= :extract-under-revision (:producer-kind %2)) %1)
                  (:candidates valid)))
            mutations
            [[:complete-structural-superset
              #(update % :candidates
                       (fn [rows]
                         (vec (remove
                               (fn [row]
                                 (= :apply-axioms (:producer-kind row)))
                               rows))))]
             [:exact-v1-expansion
              #(replace-extracts-with-all-container-coordinate
                % pass-id revision-id container-names)]
             [:coordinate-uniqueness
              #(update % :candidates
                       (fn [rows]
                         (vec (concat [(first rows) (first rows)]
                                      (rest rows)))))]
             [:canonical-order
              #(update % :candidates
                       (fn [rows]
                         (assoc rows
                                (first extraction-indexes)
                                (nth rows (second extraction-indexes))
                                (second extraction-indexes)
                                (nth rows (first extraction-indexes)))))] ]]
        (try
          (is (descriptor-only-catalog? valid))
          (is (catalog-generic-fields-valid?
               valid pass-id container-names))
          (is (= {:complete-structural-superset true
                  :exact-v1-expansion true
                  :coordinate-uniqueness true
                  :canonical-order true}
                 (catalog-guard-results
                  valid container-names pass-id revision-id)))
          (doseq [[failed-guard mutate] mutations]
            (let [invalid (mutate valid)
                  guard-results
                  (catalog-guard-results
                   invalid container-names pass-id revision-id)
                  calls (atom 0)
                  before (catalog-public-snapshot ctx scenario)
                  result
                  (evaluation-call
                   (assoc ctx
                          :ontology/competency-question-producer-catalog-fn
                          (fn [_]
                            (swap! calls inc)
                            invalid))
                   scenario)]
              (is (descriptor-only-catalog? invalid) (name failed-guard))
              (is (catalog-generic-fields-valid?
                   invalid pass-id container-names)
                  (str (name failed-guard)
                       " retains all generic closed kind/scope fields"))
              (is (= (assoc (zipmap (keys guard-results) (repeat true))
                            failed-guard false)
                     guard-results)
                  (str "only " (name failed-guard) " is false"))
              (is (= 1 @calls) (name failed-guard))
              (is (= ::anom/incorrect (::anom/category result))
                  (str (name failed-guard) ": " (pr-str result)))
              (is (= catalog-guard-anomaly-message (::anom/message result))
                  (name failed-guard))
              (is (= before (catalog-public-snapshot ctx scenario))
                  (str (name failed-guard)
                       " appends no evaluation/frontier/catalog/producer/exclusion facts"))))
          (finally (release-run! scenario)))))))

(deftest unrecovered-failure-and-recovery-are-cutoff-relative
  (testing "a recovery must be causally complete at or before the evaluation terminal"
    (h/with-async-test-context [ctx]
      (let [fixtures (publish-fixtures! ctx "failure-cutoff")
            started (start-run! ctx fixtures "failure-cutoff")
            pass (first (ontology/get-source-passes ctx (:run-id started)))
            selection
            (ontology/record-container-selection!
             ctx {:command/id (stable-uuid ["failure-cutoff" :selection])
                  :pass-id (:pass-id pass)
                  :selected-containers [selected-container]})
            failed
            (reconcile-model-evidence!
             ctx (assoc started :pass pass) (:malformed-author fixtures)
             :failed true)
            failures-before
            (ontology/get-producer-input-intake-failures
             ctx (:run-id failed))
            pre-recovery-evaluation
            (arm-policy! (execute-evaluation! ctx failed :before-recovery))
            pre-recovery-ledger
            (ontology/get-producer-input-ledger ctx (:run-id failed))]
        (try
          (is (nil? (::anom/category selection)) (pr-str selection))
          (is (= 1 (count failures-before)))
          (is (empty? (:recoveries (first failures-before))))
          (let [before (result-events ctx (:run-id failed))
                rejected (evaluation-call ctx pre-recovery-evaluation)]
            (is (= ::anom/conflict (::anom/category rejected)) (pr-str rejected))
            (is (zero? @(get-in pre-recovery-evaluation [:policy :calls])))
            (is (= before (result-events ctx (:run-id failed)))))
          (let [recovered
                (reconcile-model-evidence!
                 ctx failed (:author fixtures) :recovered false)
                failures-after-recovery
                (ontology/get-producer-input-intake-failures
                 ctx (:run-id recovered))
                failure-before (first failures-before)
                failure-after (first failures-after-recovery)
                recovery-row (first (:recoveries failure-after))
                expected-recovery-id
                (stable-uuid
                 (str "producer-input-intake-recovery:"
                      (:intake-failure-id failure-before) "/"
                      (:model-acceptance-trace recovered)))
                recovered-model-output
                (first (ontology/get-attributed-model-outputs
                        ctx (:run-id recovered)))
                candidate-references
                (set (map :candidate-axiom-input-id
                          (:candidate-axiom-inputs recovered-model-output)))
                recovered-ledger
                (ontology/get-producer-input-ledger ctx (:run-id recovered))
                post-cutoff-attempt
                (arm-policy! (assoc recovered
                                    :evaluation-trace
                                    (:evaluation-trace pre-recovery-evaluation)
                                    :evaluation-command-id
                                    (:evaluation-command-id pre-recovery-evaluation)))
                still-rejected (evaluation-call ctx post-cutoff-attempt)
                settled (reconcile-extraction!
                         ctx (execute-extraction! ctx recovered :recovered-input)
                         :recovered-input)
                _ (record-extraction-stage! ctx (:run-id settled))
                {:keys [concept-references relationship-references
                        all-references]}
                (public-attempt-occurrence-references
                 ctx (:run-id settled) (get-in settled [:attempt :attempt-id]))
                later-current-ledger
                (ontology/get-producer-input-ledger ctx (:run-id settled))
                later (arm-policy! (execute-evaluation! ctx settled :after-recovery))
                accepted (evaluation-call ctx later)]
            (is (= (dissoc failure-before :recoveries)
                   (dissoc failure-after :recoveries))
                "the pre-cutoff failure row remains immutable after recovery")
            (is (= #{:recovery-id :failure :run :pass
                     :recovery-execution :recovered-at}
                   (set (keys recovery-row))))
            (is (= {:recovery-id expected-recovery-id
                    :failure (:intake-failure-id failure-before)
                    :run (:run-id recovered)
                    :pass (:pass-id pass)
                    :recovery-execution (:model-acceptance-trace recovered)}
                   (dissoc recovery-row :recovered-at))
                "the public recovery occurrence has the independently derived identity")
            (is (string? (:recovered-at recovery-row)))
            (is (= [(:intake-failure-id failure-before)]
                   (:producer-input-intake-failures
                    (ontology/get-evolver-run ctx (:run-id recovered)))))
            (is (= [expected-recovery-id]
                   (:producer-input-intake-recoveries
                    (ontology/get-evolver-run ctx (:run-id recovered)))))
            (is (= [(:intake-failure-id failure-before)]
                   (:producer-input-intake-failures
                    (first (ontology/get-source-passes
                            ctx (:run-id recovered))))))
            (is (= [expected-recovery-id]
                   (:producer-input-intake-recoveries
                    (first (ontology/get-source-passes
                            ctx (:run-id recovered))))))
            (is (empty? (ledger-occurrence-references pre-recovery-ledger))
                "the failed Model produced no eligible or ineligible P4 occurrence")
            (is (seq candidate-references)
                "the recovered Model publishes durable candidate occurrences")
            (is (= candidate-references
                   (ledger-occurrence-references recovered-ledger))
                "the public current P4 ledger includes exactly the recovered Model evidence")
            (is (not= pre-recovery-ledger recovered-ledger)
                "the unbounded public ledger advances after the earlier cutoff")
            (is (= ::anom/conflict (::anom/category still-rejected))
                "post-cutoff recovery cannot settle the earlier evaluation")
            (is (zero? @(get-in post-cutoff-attempt [:policy :calls]))
                "the rejected earlier coordinate never reaches catalog policy")
            (is (seq concept-references))
            (is (seq relationship-references))
            (is (= (into candidate-references all-references)
                   (ledger-occurrence-references later-current-ledger))
                "the later cutoff includes exactly recovered Model and extraction occurrences")
            (assert-frozen-result!
             ctx later accepted later-current-ledger)
            (is (= failures-after-recovery
                   (ontology/get-producer-input-intake-failures
                    ctx (:run-id recovered)))
                "freezing the later frontier retains the immutable failure/recovery history"))
          (finally (release-run! started)))))))

(deftest evaluation-boundary-is-tenant-scoped-and-command-identity-is-closed
  (testing "adapter authorization, unknown/wrong tenant and changed command facts are closed"
    (h/with-async-test-context [ctx]
      (let [fixtures (publish-fixtures! ctx "boundary")
            scenario (arm-policy!
                      (execute-evaluation!
                       ctx
                       (prepare-complete-input!
                        ctx (start-run! ctx fixtures "boundary"))
                       :first))]
        (try
          (let [params {:command/id (:evaluation-command-id scenario)
                        :run-id (:run-id scenario)
                        :question-id (get-in scenario [:question :question-id])
                        :execution-trace-id (:evaluation-trace scenario)}
                before (result-events ctx (:run-id scenario))
                command-entry
                (get (cp/global-command-registry)
                     :ontology/reconcile-competency-question-evaluation)
                authorized? (:authorized? command-entry)
                unknown
                (ontology/reconcile-competency-question-evaluation!
                 ctx (assoc params :run-id (random-uuid)))
                wrong-tenant
                (ontology/reconcile-competency-question-evaluation!
                 (assoc ctx :tenant-id (random-uuid)) params)]
            (is (map? command-entry)
                "the public command is present in Grain's registry")
            (is (ifn? authorized?)
                "the registered entry exposes its adapter authorization predicate")
            (is (false? (authorized? (dissoc ctx :tenant-id))))
            (is (true? (authorized? ctx)))
            (is (= ::anom/not-found (::anom/category unknown)))
            (is (= ::anom/not-found (::anom/category wrong-tenant)))
            (is (= before (result-events ctx (:run-id scenario))))
            (let [winner (evaluation-call ctx scenario)
                  after-winner (result-events ctx (:run-id scenario))
                  changed
                  (ontology/reconcile-competency-question-evaluation!
                   ctx (assoc params :question-id (random-uuid)))]
              (is (nil? (::anom/category winner)) (pr-str winner))
              (is (contains? #{::anom/conflict ::anom/not-found}
                             (::anom/category changed)))
              (is (= after-winner
                     (result-events ctx (:run-id scenario))))))
          (finally (release-run! scenario)))))))

(deftest append-cas-revalidates-both-ontology-coordinate-and-terminal-fingerprint
  (testing "B-only and T-only mutations after policy each conflict with zero partial facts"
    (doseq [case-name [:b-only :t-only]]
      (h/with-async-test-context [ctx]
        (let [fixtures (publish-fixtures! ctx (name case-name))
              scenario (arm-policy!
                        (execute-evaluation!
                         ctx
                         (prepare-complete-input!
                          ctx (start-run! ctx fixtures (name case-name)))
                         :first)
                        :pause? true)
              call (future (evaluation-call ctx scenario))]
          (try
            (is (.await ^CountDownLatch (get-in scenario [:policy :policy-entered])
                        5 TimeUnit/SECONDS))
            (case case-name
              :b-only
              (append-b-only-coordinate! ctx scenario)
              :t-only (duplicate-terminal! ctx scenario))
            (.countDown ^CountDownLatch (get-in scenario [:policy :policy-release]))
            (let [result (deref call 10000 ::call-timeout)]
              (is (not= ::call-timeout result))
              (is (= ::anom/conflict (::anom/category result)) (pr-str result))
              (is (empty? (result-events ctx (:run-id scenario))))
              (is (= 1 @(:calls (:policy scenario)))))
            (finally
              (.countDown ^CountDownLatch (get-in scenario [:policy :policy-release]))
              (release-run! scenario))))))))

(deftest concurrent-first-writers-converge-and-file-store-rebuild-is-identical
  (testing "one winner, one conflict and exact replay remain storage-independent"
    (let [storage-root
          (Files/createTempDirectory
           "EV9P5-PROTECTED-LOCAL-FILE-STORE-"
           (make-array java.nio.file.attribute.FileAttribute 0))
          store (file-store/start {:type :local :storage-dir-path (str storage-root)})]
      (try
        (h/with-async-test-context
          [ctx {:context {:orc/value-storage
                          {:type :file-store :file-store store :prefix "ev9p5-frontier"}
                          :orc/file-store store}}]
          (let [fixtures (publish-fixtures! ctx "file-race")
                scenario (arm-policy!
                          (execute-evaluation!
                           ctx
                           (prepare-complete-input!
                            ctx (start-run! ctx fixtures "file-race"))
                           :first))]
            (try
              (let [start (CountDownLatch. 1)
                    invoke #(future (.await start 5 TimeUnit/SECONDS)
                                     (evaluation-call ctx scenario))
                    a (invoke) b (invoke)
                    _ (.countDown start)
                    results [(deref a 10000 ::timeout) (deref b 10000 ::timeout)]
                    categories (frequencies (map ::anom/category results))
                    winner (first (remove ::anom/category results))
                    events-after (result-events ctx (:run-id scenario))
                    replay (evaluation-call ctx scenario)
                    question-before-rebuild
                    (ontology/get-evolution-competency-question
                     ctx (:run-id scenario)
                     (get-in scenario [:question :question-id]))
                    run-before-rebuild
                    (ontology/get-evolver-run ctx (:run-id scenario))
                    calls-before-rebuild @(:calls (:policy scenario))]
                (is (= 1 (get categories nil 0)))
                (is (= 1 (get categories ::anom/conflict 0)))
                (is (= winner replay))
                (is (map? (:producer-input-frontier winner)))
                (is (= (:producer-input-frontier winner)
                       (get-in (ontology/get-evolution-competency-question
                                ctx (:run-id scenario)
                                (get-in scenario [:question :question-id]))
                               [:evaluations 0 :producer-input-frontier])))
                (is (= events-after (result-events ctx (:run-id scenario))))
                (is (= 2 @(:calls (:policy scenario)))
                    "both first writers may derive policy; exact redelivery does not")
                (is (seq (file-seq (.toFile storage-root))))
                (rmp/l1-clear!)
                (let [rebuild-ledger-calls (atom 0)
                      rebuilt-replay
                      (evaluation-call
                       (assoc ctx
                              :ontology/producer-input-ledger-semantic-hash-fn
                              (fn [_]
                                (swap! rebuild-ledger-calls inc)
                                (throw (ex-info
                                        "rebuild replay must not read P4 ledger"
                                        {})))
                              :ontology/competency-question-producer-catalog-fn
                              (fn [_]
                                (throw (ex-info
                                        "rebuild replay must not invoke catalog policy"
                                        {}))))
                       scenario)
                      question-after-rebuild
                      (ontology/get-evolution-competency-question
                       ctx (:run-id scenario)
                       (get-in scenario [:question :question-id]))
                      run-after-rebuild
                      (ontology/get-evolver-run ctx (:run-id scenario))
                      projected-evaluation
                      (first (:evaluations question-after-rebuild))]
                  (is (= winner rebuilt-replay)
                      "file-store rebuild replays the full frontier and catalog result")
                  (is (= (:producer-input-frontier winner)
                         (:producer-input-frontier rebuilt-replay)))
                  (is (= (:producer-catalog winner)
                         (:producer-catalog rebuilt-replay)))
                  (is (= question-before-rebuild question-after-rebuild)
                      "the full Question evaluation/catalog projection rebuilds identically")
                  (is (= run-before-rebuild run-after-rebuild)
                      "run navigation rebuilds identically")
                  (is (= (:producer-input-frontier winner)
                         (:producer-input-frontier projected-evaluation)))
                  (is (= (:producer-catalog winner)
                         (:producer-catalog projected-evaluation)))
                  (is (= [(get-in winner [:producer-input-frontier :frontier-id])]
                         (:producer-input-frontiers run-after-rebuild)))
                  (is (= [(:producer-catalog winner)]
                         (:question-producer-catalogs run-after-rebuild)))
                  (is (zero? @rebuild-ledger-calls)
                      "exact replay after rebuild performs no P4 recomputation")
                  (is (= calls-before-rebuild @(:calls (:policy scenario)))
                      "exact replay after rebuild performs no policy recomputation")
                  (is (= events-after
                         (result-events ctx (:run-id scenario)))
                      "rebuild replay appends no facts")))
              (finally (release-run! scenario)))))
        (finally (file-store/stop store))))))

(def ev9p5-obligation->test
  {"entity-fields.ProducerInputFrontier"
   #'freezes-one-complete-frontier-and-replay-never-rereads
   "entity-relationship.EvolverRun.producer_input_frontiers"
   #'freezes-one-complete-frontier-and-replay-never-rereads
   "invariant.ProducerInputFrontierIsSettledAndImmutable"
   #'first-write-fails-closed-for-unsettled-and-cutoff-relative-evidence
   "rule-failure.EvaluateCompetencyQuestion.10"
   #'rejects-each-catalog-guard-with-an-isolating-public-witness
   "rule-failure.EvaluateCompetencyQuestion.11"
   #'rejects-each-catalog-guard-with-an-isolating-public-witness
   "rule-failure.EvaluateCompetencyQuestion.12"
   #'rejects-each-catalog-guard-with-an-isolating-public-witness
   "rule-failure.EvaluateCompetencyQuestion.13"
   #'rejects-each-catalog-guard-with-an-isolating-public-witness
   "rule-failure.EvaluateCompetencyQuestion.14"
   #'concurrent-first-writers-converge-and-file-store-rebuild-is-identical})

(deftest obligation-map-is-the-exact-ev9p5-slice
  (is (= (set ev9p5-obligations) (set (keys ev9p5-obligation->test))))
  (is (= 8 (count ev9p5-obligation->test)))
  (is (every? var? (vals ev9p5-obligation->test))))
