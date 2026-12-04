(ns ai.obney.orc.ontology.ev9c-close-intervention-ownership-regression-test
  "DET-E2E-197 public tracer for Close guard .1: Intervention ownership."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test
             :as close-success]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.CloseUnanswerableQuestion.1

(def close-event :ontology/competency-question-unanswerable-recorded)
(def second-question-text
  "Which second durable Person identities are represented?")

(defn derive-second-question-with-profiles [ctx]
  (assoc (ownership/derive-question-with-profiles ctx)
         :competency-questions [second-question-text]))

(defn- exactly-one [values]
  (when (= 1 (count values)) (first values)))

(defn- one-matching [pred values]
  (exactly-one (filterv pred values)))

(defn- close-events [events]
  (filterv #(= close-event (:event/type %)) events))

(defn- evaluate-question!
  [ctx evaluation-sheet ontology-id run-id run-trace-id question seed]
  (let [trace-id (ownership/stable-uuid [seed :baseline-evaluation :trace])
        execution
        (orc/execute ctx evaluation-sheet
                     {:ontology-id ontology-id
                      :question-text (:question question)}
                     :tick-id trace-id
                     :parent-tick-id run-trace-id)
        result
        (ontology/reconcile-competency-question-evaluation!
         ctx {:command/id (ownership/stable-uuid
                           [seed :baseline-evaluation :command])
              :run-id run-id
              :question-id (:question-id question)
              :execution-trace-id trace-id})]
    (is (= :success (:status execution)) (pr-str execution))
    (is (nil? (::anom/category result)) (pr-str result))
    result))

(defn- evaluate-and-reconcile!
  [ctx evaluation-sheet ontology-id run-id question-id question-text
   focal-trace-id seed ordinal]
  (let [trace-id (ownership/stable-uuid
                  [seed :resulting-evaluation ordinal :trace])
        execution
        (orc/execute ctx evaluation-sheet
                     {:ontology-id ontology-id :question-text question-text}
                     :tick-id trace-id
                     :parent-tick-id focal-trace-id)
        reconciled
        (ontology/reconcile-competency-question-evaluation!
         ctx {:command/id
              (ownership/stable-uuid
               [seed :resulting-evaluation ordinal :command])
              :run-id run-id
              :question-id question-id
              :execution-trace-id trace-id})]
    {:trace-id trace-id :execution execution :reconciled reconciled}))

(defn- derive-second-question!
  [ctx fixture scenario seed]
  (let [run-id (:run-id scenario)
        run-trace-id (get-in scenario [:run :execution-trace-id])
        sheet
        (ownership/code-sheet!
         ctx (str "ev9c/close-ownership/derive-second/" seed)
         "ai.obney.orc.ontology.ev9c-close-intervention-ownership-regression-test/derive-second-question-with-profiles"
         {:evolution-run-id :uuid
          :sources [:vector schemas/registered-source]
          :competency-questions [:vector :string]
          :rationale [:vector :string]
          :profiles ownership/source-profiles-schema}
         [:evolution-run-id :sources]
         [:competency-questions :rationale :profiles])
        trace-id (ownership/stable-uuid [seed :derive-second :trace])
        execution
        (orc/execute ctx sheet
                     {:evolution-run-id run-id :sources [p5/source]}
                     :tick-id trace-id
                     :parent-tick-id run-trace-id)
        reconciled
        (ontology/reconcile-derived-competency-questions!
         ctx {:command/id (ownership/stable-uuid [seed :derive-second :command])
              :run-id run-id
              :execution-trace-id trace-id})
        question
        (one-matching #(= second-question-text (:question %))
                      (ontology/get-evolution-competency-questions ctx run-id))]
    (is (= :success (:status execution)) (pr-str execution))
    (is (nil? (::anom/category reconciled)) (pr-str reconciled))
    (is (some? question) (pr-str reconciled))
    (evaluate-question! ctx (:evaluation fixture)
                        (:ontology-id (:run scenario)) run-id run-trace-id
                        question seed)
    (ontology/get-evolution-competency-question
     ctx run-id (:question-id question))))

(defn- exhaust-question!
  [ctx evaluation-sheet focal-sheet ontology-id run-id run-trace-id
   question-id seed]
  (let [baseline-question
        (ontology/get-evolution-competency-question ctx run-id question-id)
        producers (vec (get-in (peek (:evaluations baseline-question))
                               [:producer-catalog :producers]))
        focal-trace-ids
        (mapv #(ownership/stable-uuid [seed :focal %])
              (range (count producers)))
        focal-results
        (mapv
         (fn [producer trace-id]
           (orc/execute
            ctx focal-sheet
            {:evolution-run-id run-id
             :question-id question-id
             :producer-id (:producer-id producer)}
            :tick-id trace-id
            :parent-tick-id run-trace-id))
         producers focal-trace-ids)
        question-after-starts
        (ontology/get-evolution-competency-question ctx run-id question-id)
        interventions
        (mapv
         (fn [trace-id]
           (one-matching #(= trace-id (:execution-trace %))
                         (:interventions question-after-starts)))
         focal-trace-ids)
        evaluation-results
        (mapv
         (fn [ordinal focal-trace-id]
           (evaluate-and-reconcile!
            ctx evaluation-sheet ontology-id run-id question-id
            (:question baseline-question) focal-trace-id seed ordinal))
         (range (count focal-trace-ids)) focal-trace-ids)
        completion-results
        (mapv
         (fn [ordinal intervention focal-trace-id]
           (ontology/complete-competency-question-intervention!
            (assoc ctx :ontology/intervention-completion-now
                   (constantly
                    (java.time.Instant/parse
                     (format "2042-06-%02dT07:08:09Z" (+ 10 ordinal)))))
            {:command/id (ownership/stable-uuid [seed :complete ordinal])
             :run-id run-id
             :question-id question-id
             :intervention-id (:intervention-id intervention)
             :execution-trace-id focal-trace-id}))
         (range (count interventions)) interventions focal-trace-ids)
        exhausted
        (ontology/get-evolution-competency-question ctx run-id question-id)]
    (is (= close-success/expected-v1-producer-rows
           (mapv (juxt :producer-kind #(get-in % [:scope :kind])) producers)))
    (is (= 4 (count (set (map :producer-id producers)))))
    (is (every? #(= :success (:status %)) focal-results)
        (pr-str focal-results))
    (is (every? some? interventions) (pr-str interventions))
    (is (every? #(and (nil? (::anom/category (:reconciled %)))
                      (= :success (get-in % [:execution :status])))
                evaluation-results)
        (pr-str evaluation-results))
    (is (every? #(and (nil? (::anom/category %))
                      (= 1 (count (:events %))))
                completion-results)
        (pr-str completion-results))
    (is (nil? (:answerable-by-landed-graph exhausted)))
    (is (every? #(= :completed (:status %)) (:producers exhausted)))
    (is (not-any? #(= :claimed (:status %)) (:producers exhausted)))
    {:question exhausted
     :intervention (peek interventions)
     :focal-trace-ids focal-trace-ids}))

(deftest close-rejects-intervention-not-owned-by-submitted-run-and-question
  (testing "both ownership conjuncts reject independently through the public scoped lookup"
    (h/with-async-test-context [ctx]
      (let [seed "ev9c-close-intervention-ownership"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9C Close Intervention ownership"
                   :scope :custom}))
            run-budget
            (update p5/budget :limits conj
                    {:dimension :cq-interventions
                     :amount 12
                     :enforcement :enforced})
            focal-sheet
            (orc/build-workflow!
             ctx
             (orc/workflow (str "ev9c/close-ownership/focal/" seed)
               (orc/blackboard
                {:evolution-run-id :uuid
                 :question-id :uuid
                 :producer-id :uuid
                 :budget-reservation-id :uuid
                 :intervention-id :uuid
                 :intervention-started :boolean
                 :focal-result :keyword})
               (orc/sequence "start then finish Close ownership focal work"
                 (orc/code "reserve and start intervention"
                   :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                   :reads [:evolution-run-id :question-id :producer-id]
                   :writes [:budget-reservation-id :intervention-id
                            :intervention-started])
                 (orc/code "finish focal work without graph growth"
                   :fn "ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test/finish-automatic-close-focal-work"
                   :reads [:intervention-started]
                   :writes [:focal-result]))))
            _ (ownership/publish! ctx focal-sheet
                                  "EV-9C Close Intervention ownership fixture")
            run-a (ownership/start-run! ctx fixture ontology-id
                                        (str seed "-run-a") run-budget)
            run-b (ownership/start-run! ctx fixture ontology-id
                                        (str seed "-run-b") run-budget)]
        (try
          (ownership/settle-and-evaluate!
           ctx fixture ontology-id (str seed "-run-a") run-a)
          (ownership/settle-and-evaluate!
           ctx fixture ontology-id (str seed "-run-b") run-b)
          (let [run-a-id (:run-id run-a)
                run-b-id (:run-id run-b)
                run-a-trace (get-in run-a [:run :execution-trace-id])
                run-b-trace (get-in run-b [:run :execution-trace-id])
                question-a1 (:question run-a)
                question-a2
                (derive-second-question! ctx fixture run-a
                                         (str seed "-run-a-second"))
                exhausted-a2
                (exhaust-question!
                 ctx (:evaluation fixture) focal-sheet ontology-id
                 run-a-id run-a-trace (:question-id question-a2)
                 (str seed "-run-a-second"))
                exhausted-b
                (exhaust-question!
                 ctx (:evaluation fixture) focal-sheet ontology-id
                 run-b-id run-b-trace (get-in run-b [:question :question-id])
                 (str seed "-run-b"))
                intervention-a2 (:intervention exhausted-a2)
                intervention-b (:intervention exhausted-b)
                wrong-question-command
                 {:command/id (ownership/stable-uuid [seed :wrong-question])
                  :run-id run-a-id
                 :question-id (:question-id question-a1)
                  :intervention-id (:intervention-id intervention-a2)}
                wrong-run-command
                {:command/id (ownership/stable-uuid [seed :wrong-run])
                 :run-id run-a-id
                 :question-id (get-in run-b [:question :question-id])
                 :intervention-id (:intervention-id intervention-b)}
                events-before (vec (h/read-all-events ctx))
                runs-before
                [(ontology/get-evolver-run ctx run-a-id)
                 (ontology/get-evolver-run ctx run-b-id)]
                questions-before
                [(ontology/get-evolution-competency-questions ctx run-a-id)
                 (ontology/get-evolution-competency-questions ctx run-b-id)]
                reservations-before
                [(ontology/get-budget-reservations ctx run-a-id)
                 (ontology/get-budget-reservations ctx run-b-id)]
                ticks-before
                (mapv #(orc/get-tick ctx %)
                      (concat (:focal-trace-ids exhausted-a2)
                              (:focal-trace-ids exhausted-b)))
                wrong-question-result
                (ontology/close-unanswerable-competency-question!
                 ctx wrong-question-command)
                events-after-wrong-question (vec (h/read-all-events ctx))
                wrong-run-result
                (ontology/close-unanswerable-competency-question!
                 ctx wrong-run-command)
                events-after-rejections (vec (h/read-all-events ctx))]
            (is (not= run-a-id run-b-id))
            (is (not= (:question-id question-a1)
                      (:question-id question-a2)))
            (is (= run-a-id (:run question-a1) (:run question-a2)))
            (is (= run-b-id (get-in exhausted-b [:question :run])))
            (is (= run-a-id (get-in exhausted-a2 [:question :run])
                   (:run intervention-a2)))
            (is (= (:question-id question-a2) (:question intervention-a2)))
            (is (= run-b-id (:run intervention-b)))
            (is (= (get-in run-b [:question :question-id])
                   (:question intervention-b)))

            ;; Same run, wrong Question: only the Question conjunct is false.
            (is (= ::anom/conflict (::anom/category wrong-question-result))
                (pr-str wrong-question-result))
            (is (= "Competency question is not eligible for automatic Close: intervention-not-found-or-ambiguous"
                   (::anom/message wrong-question-result)))
            (is (= events-before events-after-wrong-question)
                "the rejected public command appends no domain fact or transaction")

            ;; Exact owned Question and Intervention, wrong run: only the run
            ;; conjunct is false; the run-scoped Question lookup rejects first.
            (is (= ::anom/not-found (::anom/category wrong-run-result))
                (pr-str wrong-run-result))
            (is (= (str "Evolution competency question not found: "
                        (get-in run-b [:question :question-id]))
                   (::anom/message wrong-run-result)))
            (is (= events-before events-after-rejections))
            (is (empty? (close-events events-after-rejections)))
            (is (= runs-before
                   [(ontology/get-evolver-run ctx run-a-id)
                    (ontology/get-evolver-run ctx run-b-id)]))
            (is (= questions-before
                   [(ontology/get-evolution-competency-questions ctx run-a-id)
                    (ontology/get-evolution-competency-questions ctx run-b-id)]))
            (is (= reservations-before
                   [(ontology/get-budget-reservations ctx run-a-id)
                    (ontology/get-budget-reservations ctx run-b-id)]))
            (is (= ticks-before
                   (mapv #(orc/get-tick ctx %)
                         (concat (:focal-trace-ids exhausted-a2)
                                 (:focal-trace-ids exhausted-b)))))

            ;; Controls change only the falsified submitted identity. Both
            ;; commands then close the exact Intervention-owned Question.
            (let [question-control
                  (ontology/close-unanswerable-competency-question!
                   ctx (assoc wrong-question-command
                              :question-id (:question-id question-a2)))
                  run-control
                  (ontology/close-unanswerable-competency-question!
                   ctx (assoc wrong-run-command :run-id run-b-id))
                  events-after-controls (vec (h/read-all-events ctx))
                  landed (close-events events-after-controls)]
              (is (nil? (::anom/category question-control))
                  (pr-str question-control))
              (is (nil? (::anom/category run-control))
                  (pr-str run-control))
              (is (= 2 (count landed)))
              (is (= #{[run-a-id (:question-id question-a2)
                         (:intervention-id intervention-a2)]
                       [run-b-id (get-in run-b [:question :question-id])
                        (:intervention-id intervention-b)]}
                     (set (map (juxt :run-id :question-id :intervention-id)
                               landed))))
              (is (nil? (:answerable-by-landed-graph
                         (ontology/get-evolution-competency-question
                          ctx run-a-id (:question-id question-a1))))
                  "the same-run non-owning Question remains open")
              (is (false? (:answerable-by-landed-graph
                           (ontology/get-evolution-competency-question
                            ctx run-a-id (:question-id question-a2)))))
              (is (false? (:answerable-by-landed-graph
                           (ontology/get-evolution-competency-question
                            ctx run-b-id
                            (get-in run-b [:question :question-id])))))
              (is (= reservations-before
                     [(ontology/get-budget-reservations ctx run-a-id)
                      (ontology/get-budget-reservations ctx run-b-id)]))
              (is (= ticks-before
                     (mapv #(orc/get-tick ctx %)
                           (concat (:focal-trace-ids exhausted-a2)
                                   (:focal-trace-ids exhausted-b)))))))
          (finally
            (ownership/release-run! run-a)
            (ownership/release-run! run-b)))))))
