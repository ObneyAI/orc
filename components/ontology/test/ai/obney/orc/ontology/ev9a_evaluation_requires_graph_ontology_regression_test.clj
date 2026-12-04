(ns ai.obney.orc.ontology.ev9a-evaluation-requires-graph-ontology-regression-test
  "EV-9A propagation for rule-failure.EvaluateCompetencyQuestion.4."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-provenance-regression-test :as provenance]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-snapshot-regression-test :as snapshot]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def result-types
  #{:ontology/competency-question-evaluated
    :ontology/producer-input-frontier-recorded
    :ontology/competency-question-producer-catalog-recorded
    :ontology/competency-question-producer-recorded
    :ontology/competency-question-producer-excluded})

(defn result-events [ctx run-id]
  (filterv #(and (= run-id (:run-id %))
                 (contains? result-types (:event/type %)))
           (h/read-all-events ctx)))

(defn evaluate-question-without-ontology [{:keys [inputs]}]
  {:cq-verdict [{:cq-index 0 :cq-text (:question-text inputs)
                 :verdict :fail :gaps [p5/evidence-gap]}]})

(deftest evaluation-requires-an-exact-graph-ontology-coordinate
  (testing "otherwise valid evaluation evidence cannot omit graph Ontology ownership"
    (h/with-async-test-context [ctx]
      (let [seed "evaluation-missing-graph-ontology"
            shared-fixture (ownership/publish-fixtures! ctx seed)
            omit-coordinate-evaluation
            (ownership/code-sheet!
             ctx (str "ev9a/evaluate-without-ontology/" seed)
             "ai.obney.orc.ontology.ev9a-evaluation-requires-graph-ontology-regression-test/evaluate-question-without-ontology"
             {:question-text :string
              :cq-verdict [:vector [:map {:closed false}
                                   [:cq-index :int] [:cq-text :string]
                                   [:verdict [:enum :pass :fail :unknown]]]]}
             [:question-text] [:cq-verdict])
            fixture (assoc shared-fixture :evaluation omit-coordinate-evaluation)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A evaluation graph ownership" :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [{:keys [selection authored accepted model-result model-output
                        extracted attempt-result attempt drafts-result
                        stage-result evaluation-trace evaluated]}
                (snapshot/prepare-settled-evaluation!
                 ctx fixture ontology-id seed scenario
                 {:include-ontology? false})
                run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                run (ontology/get-evolver-run ctx run-id)
                question-before
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                evaluation-tick (orc/get-tick ctx evaluation-trace)
                evaluation-blackboard
                (orc/get-tick-blackboard ctx evaluation-trace)
                before (result-events ctx run-id)
                policy-calls (atom 0)
                result
                (ontology/reconcile-competency-question-evaluation!
                 (assoc ctx :ontology/competency-question-producer-catalog-fn
                        (fn [input]
                          (swap! policy-calls inc)
                          (provenance/canonical-catalog input)))
                 {:command/id (ownership/stable-uuid [seed :evaluation-command])
                  :run-id run-id :question-id question-id
                  :execution-trace-id evaluation-trace})
                after (result-events ctx run-id)
                question-after
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)]
            (is (nil? (::anom/category selection)) (pr-str selection))
            (is (= :success (:status authored)) (pr-str authored))
            (is (= :success (:status accepted)) (pr-str accepted))
            (is (nil? (::anom/category model-result)) (pr-str model-result))
            (is (uuid? (:model-spec-revision model-output)))
            (is (= :success (:status extracted)) (pr-str extracted))
            (is (nil? (::anom/category attempt-result)) (pr-str attempt-result))
            (is (uuid? (:attempt-id attempt)))
            (is (nil? (::anom/category drafts-result)) (pr-str drafts-result))
            (is (or (nil? (::anom/category stage-result))
                    (some #(and (= :ontology/evolution-stage-completed
                                   (:event/type %))
                                (= run-id (:run-id %))
                                (= :extraction (:stage %)))
                          (h/read-all-events ctx)))
                (pr-str stage-result))
            (is (= :success (:status evaluated)) (pr-str evaluated))
            (is (= [ontology-id :running run-id]
                   [(:ontology-id run) (:lifecycle run) (:run question-before)]))
            (is (= [:completed :success]
                   [(:status evaluation-tick) (:root-status evaluation-tick)]))
            (is (= [{:cq-index 0
                     :cq-text (:question question-before)
                     :verdict :fail
                     :gaps [p5/evidence-gap]}]
                   (get-in evaluation-blackboard [:cq-verdict :value])))
            (is (not (contains? evaluation-blackboard :ontology-id))
                "the sole defect is absence of the graph Ontology coordinate")
            (is (empty? before))
            (is (= [::anom/incorrect 0 0 true]
                   [(::anom/category result) @policy-calls
                    (count after) (= question-before question-after)])
                "missing graph ownership must reject before policy and append no evaluation result facts"))
          (finally
            (ownership/release-run! scenario)))))))
