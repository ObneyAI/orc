(ns ai.obney.orc.ontology.ev9a-evaluation-producer-exclusions-relationship-regression-test
  "EV-9A propagation for
   entity-relationship.CompetencyQuestionEvaluation.producer_exclusions and
   entity-relationship.EvolverRun.question_producer_exclusions."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn author-model-output-without-axioms [{:keys [inputs]}]
  {:source-pass-id (:source-pass-id inputs)
   :reasoning "The settled Model output intentionally has no durable axiom inputs."
   :model-spec p4/accepted-model-spec
   :candidate-axioms {:axioms []}})

(defn author-extraction-without-attributed-inputs [{:keys [inputs]}]
  (merge (select-keys inputs [:source-pass-id :container-key
                              :model-spec-revision-id :model-spec])
         ;; A real positive Concept-draft attempt is required to settle Extract.
         ;; This incomplete occurrence is durably quarantined as ineligible
         ;; evidence, so it supplies no accepted Concept or Relationship input.
         {:concept-drafts [{}]
          :relationship-drafts []}))

(defn publish-exclusion-fixtures! [ctx seed]
  (let [fixture (ownership/publish-fixtures! ctx seed)
        author
        (ownership/code-sheet!
         ctx (str "ev9a/exclusions/model-author/" seed)
         "ai.obney.orc.ontology.ev9a-evaluation-producer-exclusions-relationship-regression-test/author-model-output-without-axioms"
         {:source-pass-id :uuid :fixture-key :keyword :reasoning :string
          :model-spec model/model-spec-contract-schema
          :candidate-axioms model/candidate-axioms-schema}
         [:source-pass-id :fixture-key]
         [:source-pass-id :reasoning :model-spec :candidate-axioms])
        extraction
        (ownership/code-sheet!
         ctx (str "ev9a/exclusions/extract/" seed)
         "ai.obney.orc.ontology.ev9a-evaluation-producer-exclusions-relationship-regression-test/author-extraction-without-attributed-inputs"
         {:source-pass-id :uuid :container-key :string :fixture-key :keyword
          :model-spec-revision-id :uuid :model-spec model/model-spec-contract-schema
          :concept-drafts extract/concept-drafts-schema
          :relationship-drafts extract/relationship-drafts-schema}
         [:source-pass-id :container-key :fixture-key
          :model-spec-revision-id :model-spec]
         [:source-pass-id :container-key :model-spec-revision-id :model-spec
          :concept-drafts :relationship-drafts])]
    (assoc fixture :author author :extraction extraction)))

(defn settle-and-evaluate-with-missing-durable-inputs!
  [ctx fixture ontology-id seed scenario]
  (let [run-id (:run-id scenario)
        pass (first (ontology/get-source-passes ctx run-id))
        selection
        (ontology/record-container-selection!
         ctx {:command/id (ownership/stable-uuid [seed :selection])
              :pass-id (:pass-id pass)
              :selected-containers [p5/selected-container]})
        author-trace (ownership/stable-uuid [seed :author])
        acceptance-trace (ownership/stable-uuid [seed :acceptance])
        authored
        (orc/execute ctx (:author fixture)
                     {:source-pass-id (:pass-id pass) :fixture-key :empty}
                     :tick-id author-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))
        accepted
        (orc/execute ctx (:acceptance fixture)
                     {:source-pass-id (:pass-id pass)
                      :authored-execution-trace-id author-trace
                      :ontology-id ontology-id :source (:source pass)
                      :model-spec p4/accepted-model-spec}
                     :tick-id acceptance-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))
        model-result
        (ontology/reconcile-accepted-model-output!
         ctx {:command/id (ownership/stable-uuid [seed :model-reconcile])
              :pass-id (:pass-id pass)
              :authored-execution-trace-id author-trace
              :acceptance-execution-trace-id acceptance-trace})
        model-output (first (ontology/get-attributed-model-outputs ctx run-id))
        extract-trace (ownership/stable-uuid [seed :extract])
        extracted
        (orc/execute ctx (:extraction fixture)
                     {:source-pass-id (:pass-id pass) :container-key "alpha"
                      :fixture-key :empty
                      :model-spec-revision-id (:model-spec-revision model-output)
                      :model-spec p4/accepted-model-spec}
                     :tick-id extract-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))
        attempt-result
        (ontology/reconcile-container-extraction-attempt!
         ctx {:command/id (ownership/stable-uuid [seed :attempt])
              :pass-id (:pass-id pass) :container-key "alpha"
              :execution-trace-id extract-trace})
        attempt
        (first (filter #(= extract-trace (:execution-trace-id %))
                       (:extraction-attempts
                        (first (ontology/get-source-passes ctx run-id)))))
        drafts-result
        (ontology/reconcile-attributed-concept-drafts!
         ctx {:command/id (ownership/stable-uuid [seed :drafts])
              :attempt-id (:attempt-id attempt)})
        stage-result
        (cp/process-command
         (assoc ctx :ontology/public-api? true
                :command {:command/name :ontology/record-evolution-stage
                          :command/id (ownership/stable-uuid [seed :stage])
                          :command/timestamp (time/now)
                          :run-id run-id :stage :extraction}))
        evaluation-trace (ownership/stable-uuid [seed :evaluation])
        evaluated
        (orc/execute ctx (:evaluation fixture)
                     {:ontology-id ontology-id
                      :question-text (get-in scenario [:question :question])}
                     :tick-id evaluation-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))
        result
        (ontology/reconcile-competency-question-evaluation!
         ctx {:command/id (ownership/stable-uuid [seed :evaluation-command])
              :run-id run-id
              :question-id (get-in scenario [:question :question-id])
              :execution-trace-id evaluation-trace})]
    (is (nil? (::anom/category selection)) (pr-str selection))
    (is (= :success (:status authored)) (pr-str authored))
    (is (= :success (:status accepted)) (pr-str accepted))
    (is (nil? (::anom/category model-result)) (pr-str model-result))
    (is (= :success (:status extracted)) (pr-str extracted))
    (is (nil? (::anom/category attempt-result)) (pr-str attempt-result))
    (is (uuid? (:attempt-id attempt)))
    (is (nil? (::anom/category drafts-result)) (pr-str drafts-result))
    (is (or (nil? (::anom/category stage-result))
            (some #(and (= :ontology/evolution-stage-completed (:event/type %))
                        (= run-id (:run-id %)) (= :extraction (:stage %)))
                  (h/read-all-events ctx)))
        (pr-str stage-result))
    (is (= :success (:status evaluated)) (pr-str evaluated))
    result))

(defn- exact-unordered-membership?
  [expected actual]
  (and (= (count expected) (count actual))
       (every? (fn [expected-value]
                 (some #(= expected-value %) actual))
               expected)
       (every? (fn [actual-value]
                 (some #(= actual-value %) expected))
               actual)))

(defn- exact-run-exclusion-relationship?
  [run question expected-exclusions actual-exclusions]
  (let [run-id (:run-id run)
        question-id (:question-id question)
        evaluations (:evaluations question)
        catalogs (:producer-catalogs question)
        question-exclusions (:producer-exclusions question)
        run-exclusions (:question-producer-exclusions run)]
    (and (seq actual-exclusions)
         (= (count actual-exclusions)
            (count (distinct (map :exclusion-id actual-exclusions))))
         (exact-unordered-membership? expected-exclusions actual-exclusions)
         (exact-unordered-membership? expected-exclusions question-exclusions)
         (exact-unordered-membership? expected-exclusions run-exclusions)
         (every?
          (fn [exclusion]
            (let [evaluation
                  (some #(when (= (:evaluation exclusion) (:evaluation-id %)) %)
                        evaluations)
                  catalog
                  (some #(when (= (:catalog exclusion) (:catalog-id %)) %)
                        catalogs)]
              (and evaluation
                   catalog
                   (= run-id
                      (:run question)
                      (:run evaluation)
                      (:run catalog)
                      (:run exclusion))
                   (= question-id
                      (:question evaluation)
                      (:question catalog)
                      (:question exclusion))
                   (= (:evaluation-id evaluation)
                      (:evaluation catalog)
                      (:evaluation exclusion))
                   (= catalog (:producer-catalog evaluation))
                   (some #(= exclusion %) (:producer-exclusions evaluation))
                   (some #(= exclusion %) (:exclusions catalog)))))
          actual-exclusions))))

(deftest evaluation-navigates-to-its-exact-reasoned-producer-exclusions
  (testing "the public Evaluation navigates to non-vacuous exclusions caused by missing durable inputs"
    (h/with-async-test-context [ctx]
      (let [seed "evaluation-producer-exclusions-relationship"
            fixture (publish-exclusion-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A Evaluation producer exclusions" :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [result
                (settle-and-evaluate-with-missing-durable-inputs!
                 ctx fixture ontology-id seed scenario)
                question
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario) (get-in scenario [:question :question-id]))
                evaluation (first (:evaluations question))
                catalog (:producer-catalog evaluation)
                exclusions (vec (:producer-exclusions evaluation))
                expected-reasons
                [[:reconcile-attributed-inputs
                  {:kind :graph-wide :pass nil :container-names []}
                  :no-attributed-inputs]
                 [:apply-axioms
                  {:kind :graph-wide :pass nil :container-names []}
                  :no-durable-axiom-inputs]]]
            (is (nil? (::anom/category result)) (pr-str result))
            (is (uuid? (:evaluation-id evaluation)))
            (is (empty? (get-in result [:producer-input-frontier :eligible-groups]))
                "the frozen frontier proves both durable graph-input prerequisites are absent")
            (is (= [:structurally-malformed]
                   (mapv :reason
                         (ontology/get-draft-quarantines ctx (:run-id scenario))))
                "the positive malformed draft remains durable quarantined evidence")
            (is (= expected-reasons
                   (mapv (juxt :producer-kind :scope :reason) exclusions))
                "the exclusions are the exact reasoned consequences of those missing prerequisites")
            (is (= exclusions (:exclusions catalog))
                "the nested catalog names the same ordered related exclusions")
            (is (= exclusions
                   (filterv #(= (:evaluation-id evaluation) (:evaluation %))
                            (:producer-exclusions question)))
                "Question-level exclusions navigate back to this exact Evaluation")
            (is (seq exclusions) "relationship coverage must not pass vacuously")
            (is (every? #(and (uuid? (:exclusion-id %))
                              (= (:run-id scenario) (:run %))
                              (= (:question-id question) (:question %))
                              (= (:evaluation-id evaluation) (:evaluation %))
                              (= (:catalog-id catalog) (:catalog %))
                              (string? (:input-digest %)))
                        exclusions)
                "every navigated exclusion carries exact public coordinates and a durable digest"))
          (finally
            (ownership/release-run! scenario)))))))

(deftest producer-exclusions-are-admission-evidence-not-budget-availability
  (testing "the same missing durable inputs produce the same exclusions with and without CQ-intervention capacity"
    (h/with-async-test-context [ctx]
      (let [seed "producer-exclusions-admission-evidence"
            fixture (publish-exclusion-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A exclusion admission evidence" :scope :custom}))
            intervention-limit
            {:dimension :cq-interventions :amount 3 :enforcement :enforced}
            budget-without-interventions p5/budget
            budget-with-interventions
            (update p5/budget :limits conj intervention-limit)
            scenario-a
            (ownership/start-run!
             ctx fixture ontology-id (str seed "/without-interventions")
             budget-without-interventions)
            scenario-b
            (ownership/start-run!
             ctx fixture ontology-id (str seed "/with-interventions")
             budget-with-interventions)]
        (try
          (let [result-a
                (settle-and-evaluate-with-missing-durable-inputs!
                 ctx fixture ontology-id (str seed "/without-interventions")
                 scenario-a)
                result-b
                (settle-and-evaluate-with-missing-durable-inputs!
                 ctx fixture ontology-id (str seed "/with-interventions")
                 scenario-b)
                run-a (ontology/get-evolver-run ctx (:run-id scenario-a))
                run-b (ontology/get-evolver-run ctx (:run-id scenario-b))
                question-a
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario-a)
                 (get-in scenario-a [:question :question-id]))
                question-b
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario-b)
                 (get-in scenario-b [:question :question-id]))
                evaluation-a (first (:evaluations question-a))
                evaluation-b (first (:evaluations question-b))
                catalog-a (:producer-catalog evaluation-a)
                catalog-b (:producer-catalog evaluation-b)
                exclusions-a (vec (:producer-exclusions evaluation-a))
                exclusions-b (vec (:producer-exclusions evaluation-b))
                exclusion-shapes
                (fn [exclusions]
                  (mapv (juxt :producer-kind :scope :reason) exclusions))
                reason-evidence
                (mapcat (fn [[run-id projected-exclusions]]
                          (mapv #(select-keys (assoc % :projected-run run-id)
                                             [:projected-run :reason])
                                projected-exclusions))
                        [[(:run-id scenario-a) exclusions-a]
                         [(:run-id scenario-b) exclusions-b]])
                evidence-by-reason (group-by :reason reason-evidence)
                expected-shapes
                [[:reconcile-attributed-inputs
                  {:kind :graph-wide :pass nil :container-names []}
                  :no-attributed-inputs]
                 [:apply-axioms
                  {:kind :graph-wide :pass nil :container-names []}
                  :no-durable-axiom-inputs]]
                run-exclusions-a (:question-producer-exclusions run-a)
                run-exclusions-b (:question-producer-exclusions run-b)]
            (is (nil? (::anom/category result-a)) (pr-str result-a))
            (is (nil? (::anom/category result-b)) (pr-str result-b))
            (is (= budget-without-interventions (:budget run-a)))
            (is (= budget-with-interventions (:budget run-b)))
            (is (= [p5/source] (:sources run-a) (:sources run-b))
                "both runs carry the same public Source evidence")
            (is (= (:question question-a) (:question question-b))
                "both runs evaluate the same Question text")
            (is (= (select-keys run-a [:question-producer-policy-id
                                       :question-producer-policy-version])
                   (select-keys run-b [:question-producer-policy-id
                                       :question-producer-policy-version]))
                "both runs pin the same catalog-admission policy")
            (is (not-any? #(= :cq-interventions (:dimension %))
                          (get-in run-a [:budget :limits]))
                "run A has no CQ-intervention availability")
            (is (= [intervention-limit]
                   (filterv #(= :cq-interventions (:dimension %))
                            (get-in run-b [:budget :limits])))
                "run B has positive CQ-intervention availability")
            (is (empty? (ontology/get-budget-reservations ctx (:run-id scenario-a))))
            (is (empty? (ontology/get-budget-reservations ctx (:run-id scenario-b))))
            (is (empty? (get-in result-a
                                [:producer-input-frontier :eligible-groups])))
            (is (empty? (get-in result-b
                                [:producer-input-frontier :eligible-groups])))
            (is (= [:structurally-malformed]
                   (mapv :reason
                         (ontology/get-draft-quarantines
                          ctx (:run-id scenario-a)))
                   (mapv :reason
                         (ontology/get-draft-quarantines
                          ctx (:run-id scenario-b))))
                "both frontiers exclude the same positive malformed draft evidence")
            (is (= expected-shapes
                   (exclusion-shapes exclusions-a)
                   (exclusion-shapes exclusions-b))
                "admission evidence, not configured budget availability, fixes exclusions")
            (is (= #{:no-attributed-inputs :no-durable-axiom-inputs}
                   (set (keys evidence-by-reason)))
                "both named exclusion reasons remain distinct equality-comparable map keys")
            (is (= {:no-attributed-inputs 2
                    :no-durable-axiom-inputs 2}
                   (frequencies (map :reason reason-evidence)))
                "grouping exclusions from independent public projections does not collapse either reason")
            (is (every? #(= #{(:run-id scenario-a) (:run-id scenario-b)}
                            (set (map :projected-run %)))
                        (vals evidence-by-reason))
                "each equality-selected reason group retains evidence from both independent runs")
            (is (= exclusions-a (:exclusions catalog-a)))
            (is (= exclusions-b (:exclusions catalog-b)))
            (is (exact-run-exclusion-relationship?
                 run-a question-a exclusions-a run-exclusions-a)
                "EvolverRun A navigates to every run-owned exclusion by exact identity membership")
            (is (exact-run-exclusion-relationship?
                 run-a question-a exclusions-a (vec (reverse run-exclusions-a)))
                "the Allium relationship is unordered; reversing its vector representation remains valid")
            (is (exact-run-exclusion-relationship?
                 run-b question-b exclusions-b run-exclusions-b)
                "the foreign EvolverRun independently navigates only to its own exclusions")
            (is (not-any? (fn [foreign]
                            (some #(= (:exclusion-id foreign) (:exclusion-id %))
                                  run-exclusions-a))
                          run-exclusions-b)
                "independent runs have disjoint durable exclusion identities")
            (doseq [[mutation mutated]
                    [[:extra (conj run-exclusions-a (first run-exclusions-b))]
                     [:missing []]
                     [:truncated-to-first [(first run-exclusions-a)]]
                     [:duplicate
                      [(first run-exclusions-a) (first run-exclusions-a)]]
                     [:foreign
                      [(first run-exclusions-a) (first run-exclusions-b)]]
                     [:wrong-run
                      (assoc run-exclusions-a 0
                             (assoc (first run-exclusions-a)
                                    :run (:run-id scenario-b)))]
                     [:wrong-question
                      (assoc run-exclusions-a 0
                             (assoc (first run-exclusions-a)
                                    :question (:question-id question-b)))]
                     [:wrong-evaluation
                      (assoc run-exclusions-a 0
                             (assoc (first run-exclusions-a)
                                    :evaluation (:evaluation-id evaluation-b)))]
                     [:wrong-catalog
                      (assoc run-exclusions-a 0
                             (assoc (first run-exclusions-a)
                                    :catalog (:catalog-id catalog-b)))]]]
              (is (not (exact-run-exclusion-relationship?
                        run-a question-a exclusions-a mutated))
                  (str mutation
                       " must violate exact membership or its reverse coordinates")))
            (doseq [[scenario question evaluation catalog exclusions]
                    [[scenario-a question-a evaluation-a catalog-a exclusions-a]
                     [scenario-b question-b evaluation-b catalog-b exclusions-b]]]
              (is (= 2 (count exclusions))
                  "each budget branch carries two non-vacuous exclusions")
              (is (every? #(and (= (:run-id scenario) (:run %))
                                (= (:question-id question) (:question %))
                                (= (:evaluation-id evaluation) (:evaluation %))
                                (= (:catalog-id catalog) (:catalog %)))
                          exclusions)
                  "every exclusion navigates through its exact catalog, evaluation, question, and run")))
          (finally
            (ownership/release-run! scenario-a)
            (ownership/release-run! scenario-b)))))))
