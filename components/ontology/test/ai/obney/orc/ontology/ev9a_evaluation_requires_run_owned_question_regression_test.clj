(ns ai.obney.orc.ontology.ev9a-evaluation-requires-run-owned-question-regression-test
  "EV-9A propagation for rule-failure.EvaluateCompetencyQuestion.2."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-provenance-regression-test :as provenance]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-snapshot-regression-test :as snapshot]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def result-relationship-keys
  [:question-evaluations :question-producers
   :question-producer-catalogs :question-producer-exclusions])

(def question-result-keys
  [:verdict :evaluated-at :evaluations :producers
   :producer-catalogs :producer-exclusions])

(defn public-state [ctx scenarios]
  (mapv
   (fn [{:keys [run-id]}]
     {:run (ontology/get-evolver-run ctx run-id)
      :questions (ontology/get-evolution-competency-questions ctx run-id)
      :result-events (provenance/result-events ctx run-id)})
   scenarios))

(defn assert-canonical-profile! [ctx scenario]
  (let [blackboard (orc/get-tick-blackboard ctx (:derive-trace scenario))
        profiles (get-in blackboard [:profiles :value])]
    (is (= 1 (count profiles)) "the derive trace carries one canonical Source profile")
    (is (= [(:run-id scenario) p5/source]
           [(get-in profiles [0 :run]) (get-in profiles [0 :source])])
        "the Source profile is owned by this exact run and source")))

(defn assert-terminal-success-evidence! [ctx ontology-id scenario prepared]
  (let [trace-id (:evaluation-trace prepared)
        tick (orc/get-tick ctx trace-id)
        blackboard (orc/get-tick-blackboard ctx trace-id)]
    (is (= :success (:status (:authored prepared))) (pr-str prepared))
    (is (= :success (:status (:accepted prepared))) (pr-str prepared))
    (is (nil? (::anom/category (:model-result prepared))) (pr-str prepared))
    (is (uuid? (:model-spec-revision (:model-output prepared))))
    (is (= :success (:status (:extracted prepared))) (pr-str prepared))
    (is (nil? (::anom/category (:attempt-result prepared))) (pr-str prepared))
    (is (uuid? (:attempt-id (:attempt prepared))))
    (is (nil? (::anom/category (:drafts-result prepared))) (pr-str prepared))
    (is (= :success (:status (:evaluated prepared))) (pr-str prepared))
    (is (= [:completed :success ontology-id]
           [(:status tick) (:root-status tick)
            (get-in blackboard [:ontology-id :value])]))
    (is (= [{:cq-index 0
             :cq-text (get-in scenario [:question :question])
             :verdict :fail
             :gaps [p5/evidence-gap]}]
           (get-in blackboard [:cq-verdict :value]))
        "the trace carries otherwise-valid terminal-success evaluation evidence")))

(defn assert-no-partial-result-facts! [state]
  (doseq [{:keys [run questions result-events]} state]
    (is (empty? result-events)
        "no Evaluation, frontier, catalog, Producer, or exclusion event landed")
    (is (every? #(every? empty? (vals (select-keys % question-result-keys)))
                questions)
        "every public Question remains free of partial result facts")
    (is (every? empty? (vals (select-keys run result-relationship-keys)))
        "the public run remains free of partial result relationships")))

(deftest evaluation-requires-the-question-owned-by-the-supplied-run
  (testing "run A cannot evaluate run B's Question with run A's otherwise-valid trace"
    (h/with-async-test-context [ctx]
      (let [seed "evaluation-run-owned-question"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A run-owned evaluation Question" :scope :custom}))
            a (ownership/start-run! ctx fixture ontology-id [seed :a])
            b (ownership/start-run! ctx fixture ontology-id [seed :b])]
        (try
          (let [prepared-a
                (snapshot/prepare-settled-evaluation!
                 ctx fixture ontology-id [seed :a] a)
                prepared-b
                (snapshot/prepare-settled-evaluation!
                 ctx fixture ontology-id [seed :b] b)
                question-a-id (get-in a [:question :question-id])
                question-b-id (get-in b [:question :question-id])
                before (public-state ctx [a b])
                policy-calls (atom 0)
                result
                (ontology/reconcile-competency-question-evaluation!
                 (assoc ctx :ontology/competency-question-producer-catalog-fn
                        (fn [input]
                          (swap! policy-calls inc)
                          (provenance/canonical-catalog input)))
                 {:command/id (ownership/stable-uuid [seed :cross-run-evaluation])
                  :run-id (:run-id a)
                  :question-id question-b-id
                  :execution-trace-id (:evaluation-trace prepared-a)})
                after (public-state ctx [a b])]
            (assert-canonical-profile! ctx a)
            (assert-canonical-profile! ctx b)
            (assert-terminal-success-evidence! ctx ontology-id a prepared-a)
            (assert-terminal-success-evidence! ctx ontology-id b prepared-b)
            (is (= p5/question-text
                   (get-in a [:question :question])
                   (get-in b [:question :question])))
            (is (not= question-a-id question-b-id)
                "equal Question text still has run-owned identity")
            (is (= [(:run-id a) (:run-id b)]
                   [(get-in a [:question :run]) (get-in b [:question :run])]))
            (is (= [:completed :success]
                   ((juxt :status :root-status)
                    (orc/get-tick ctx (:evaluation-trace prepared-a))))
                "run A's own terminal-success trace keeps trace lineage valid")
            (is (= [::anom/not-found
                    (str "Competency question not found: " question-b-id)]
                   [(::anom/category result) (::anom/message result)]))
            (is (zero? @policy-calls)
                "run ownership rejects before catalog policy invocation")
            (is (= before after)
                "the full public run and Questions projections remain unchanged")
            (is (= (mapv :result-events before) (mapv :result-events after))
                "the exact result-event delta is zero across both runs")
            (assert-no-partial-result-facts! after))
          (finally
            (ownership/release-run! a)
            (ownership/release-run! b)))))))
