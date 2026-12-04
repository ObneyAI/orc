(ns ai.obney.orc.ontology.ev9b-intervention-complete-requires-unique-resulting-evaluation-regression-test
  "EV-9B public tracer: Complete requires one unique resulting Evaluation.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.CompleteCompetencyQuestionIntervention.5

(defn finish-focal-work [_]
  {:focal-result :success})

(defn- intervention-for [question intervention-id]
  (some #(when (= intervention-id (:intervention-id %)) %)
        (:interventions question)))

(defn- producer-for [question producer-id]
  (some #(when (= producer-id (:producer-id %)) %)
        (:producers question)))

(defn- completion-events [ctx intervention-id]
  (filterv
   #(and (= :ontology/competency-question-intervention-completed
            (:event/type %))
         (= intervention-id (:intervention-id %)))
   (h/read-all-events ctx)))

(defn- evaluation-events [ctx run-id question-id trace-ids]
  (filterv
   #(and (= :ontology/competency-question-evaluated (:event/type %))
         (= run-id (:run-id %))
         (= question-id (:question-id %))
         (contains? trace-ids (:execution-trace-id %)))
   (h/read-all-events ctx)))

(defn- run-cardinality-case! [ctx cardinality]
  (let [seed (str "ev9b-intervention-complete-resulting-evaluation-" cardinality)
        fixture (ownership/publish-fixtures! ctx seed)
        ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:command/id (ownership/stable-uuid [seed :ontology])
               :name (str "EV-9B resulting Evaluation cardinality " cardinality)
               :scope :custom}))
        run-budget
        (update p5/budget :limits conj
                {:dimension :cq-interventions
                 :amount 1
                 :enforcement :enforced})
        scenario (ownership/start-run! ctx fixture ontology-id seed run-budget)]
    (try
      (let [_baseline
            (ownership/settle-and-evaluate!
             ctx fixture ontology-id seed scenario)
            run-id (:run-id scenario)
            run-trace-id (get-in scenario [:run :execution-trace-id])
            question-id (get-in scenario [:question :question-id])
            question-before
            (ontology/get-evolution-competency-question ctx run-id question-id)
            baseline-evaluation (peek (:evaluations question-before))
            producer (first (get-in baseline-evaluation
                                    [:producer-catalog :producers]))
            focal-sheet
            (orc/build-workflow!
             ctx
             (orc/workflow (str "ev9b/intervention/evaluation-cardinality/" seed)
               (orc/blackboard
                {:evolution-run-id :uuid
                 :question-id :uuid
                 :producer-id :uuid
                 :budget-reservation-id :uuid
                 :intervention-id :uuid
                 :intervention-started :boolean
                 :focal-result :keyword})
               (orc/sequence "start then finish focal work"
                 (orc/code "reserve and start intervention"
                   :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                   :reads [:evolution-run-id :question-id :producer-id]
                   :writes [:budget-reservation-id :intervention-id
                            :intervention-started])
                 (orc/code "finish focal work"
                   :fn "ai.obney.orc.ontology.ev9b-intervention-complete-requires-unique-resulting-evaluation-regression-test/finish-focal-work"
                   :reads [:intervention-started]
                   :writes [:focal-result]))))
            _ (ownership/publish!
               ctx focal-sheet "EV-9B resulting Evaluation cardinality fixture")
            focal-trace-id (ownership/stable-uuid [seed :focal])
            focal-result
            (orc/execute
             ctx focal-sheet
             {:evolution-run-id run-id
              :question-id question-id
              :producer-id (:producer-id producer)}
             :tick-id focal-trace-id
             :parent-tick-id run-trace-id)
            question-started
            (ontology/get-evolution-competency-question ctx run-id question-id)
            intervention (first (:interventions question-started))
            evaluation-trace-ids
            (mapv #(ownership/stable-uuid [seed :resulting-evaluation %])
                  (range cardinality))
            evaluation-results
            (mapv
             (fn [index evaluation-trace-id]
               (let [result
                     (orc/execute
                      ctx (:evaluation fixture)
                      {:ontology-id ontology-id
                       :question-text (:question question-started)}
                      :tick-id evaluation-trace-id
                      :parent-tick-id focal-trace-id)
                     reconciled
                     (ontology/reconcile-competency-question-evaluation!
                      ctx {:command/id
                           (ownership/stable-uuid
                            [seed :resulting-evaluation-command index])
                           :run-id run-id
                           :question-id question-id
                           :execution-trace-id evaluation-trace-id})]
                 {:execution result :reconciled reconciled}))
             (range cardinality)
             evaluation-trace-ids)
            question-before-attempt
            (ontology/get-evolution-competency-question ctx run-id question-id)
            intervention-before-attempt
            (intervention-for question-before-attempt
                              (:intervention-id intervention))
            producer-before-attempt
            (producer-for question-before-attempt (:producer-id producer))
            reservations-before
            (ontology/get-budget-reservations ctx run-id)
            contributions-before
            (ontology/get-accepted-draft-contributions ctx run-id)
            focal-before (orc/get-tick ctx focal-trace-id)
            evaluation-ticks-before
            (mapv #(orc/get-tick ctx %) evaluation-trace-ids)
            qualifying-events
            (evaluation-events ctx run-id question-id
                               (set evaluation-trace-ids))
            events-before (h/read-all-events ctx)
            focal-terminal-events
            (filterv
             #(and (= :sheet/tree-tick-completed (:event/type %))
                   (= focal-trace-id (:tick-id %))
                   (= :success (:root-status %)))
             events-before)
            intervention-start-events
            (filterv
             #(and (= :ontology/competency-question-intervention-started
                       (:event/type %))
                   (= run-id (:run-id %))
                   (= question-id (:question-id %))
                   (= (:intervention-id intervention) (:intervention-id %)))
             events-before)
            focal-start-events
            (filterv
             #(and (= :sheet/tree-tick-started (:event/type %))
                   (= focal-trace-id (:tick-id %)))
             events-before)
            evaluation-start-events
            (filterv
             #(and (= :sheet/tree-tick-started (:event/type %))
                   (contains? (set evaluation-trace-ids) (:tick-id %)))
             events-before)
            relevant-cancellations
            (filterv
             #(and (= :sheet/tick-cancelled (:event/type %))
                   (contains? (conj (set evaluation-trace-ids) focal-trace-id)
                              (:tick-id %)))
             events-before)
            system-failure-events
            (filterv
             #(and (= :ontology/execution-failure-recorded (:event/type %))
                   (= run-id (:run-id %)))
             events-before)
            clock-calls (atom 0)
            append-calls (atom 0)
            completion
            (ontology/complete-competency-question-intervention!
             (assoc ctx
                    :ontology/intervention-completion-now
                    (fn []
                      (swap! clock-calls inc)
                      (java.time.Instant/parse "2041-09-10T11:12:13Z"))
                    :ontology/before-intervention-completion-append!
                    #(swap! append-calls inc))
             {:command/id (ownership/stable-uuid [seed :complete])
              :run-id run-id
              :question-id question-id
              :intervention-id (:intervention-id intervention)
              :execution-trace-id focal-trace-id})
            question-after-attempt
            (ontology/get-evolution-competency-question ctx run-id question-id)
            focal-after (orc/get-tick ctx focal-trace-id)
            evaluation-ticks-after
            (mapv #(orc/get-tick ctx %) evaluation-trace-ids)
            events-after (h/read-all-events ctx)]
        (is (= :success (:status focal-result)) (pr-str focal-result))
        (is (= [:completed :success]
               ((juxt :status :root-status) focal-before)))
        (is (nil? (:completed-at intervention-before-attempt)))
        (is (= :claimed (:status producer-before-attempt)))
        (is (= focal-trace-id (:execution-trace intervention-before-attempt)))
        (is (= cardinality (count evaluation-results)))
        (is (every? #(= :success (get-in % [:execution :status]))
                    evaluation-results)
            (pr-str evaluation-results))
        (is (every? #(nil? (::anom/category (:reconciled %)))
                    evaluation-results)
            (pr-str evaluation-results))
        (is (= cardinality (count qualifying-events))
            (pr-str qualifying-events))
        (is (= cardinality
               (count (set (map :evaluation-id qualifying-events))))
            "qualifying facts have distinct stable Evaluation identities")
        (is (= (set evaluation-trace-ids)
               (set (map :execution-trace-id qualifying-events))))
        (is (= 1 (count intervention-start-events))
            (pr-str intervention-start-events))
        (is (= {:run-id run-id
                :question-id question-id
                :producer-id (:producer-id producer)
                :reservation-id (:reservation intervention)
                :execution-trace-id focal-trace-id}
               (select-keys (first intervention-start-events)
                            [:run-id :question-id :producer-id
                             :reservation-id :execution-trace-id]))
            "one durable Start owns the exact lawful completion coordinate")
        (is (= [{:tick-id focal-trace-id
                 :parent-tick-id run-trace-id}]
               (mapv #(select-keys % [:tick-id :parent-tick-id])
                     focal-start-events))
            "the focal trace has one unambiguous raw Start beneath the run")
        (is (= (set evaluation-trace-ids)
               (set (map :tick-id evaluation-start-events))))
        (is (= cardinality (count evaluation-start-events))
            "each Evaluation trace has exactly one raw Start")
        (is (every? #(= focal-trace-id (:parent-tick-id %))
                    evaluation-start-events)
            "raw lineage puts every qualifying Evaluation strictly below the focal")
        (is (empty? relevant-cancellations)
            "no cancellation can make cardinality a secondary failure")
        (is (= 1 (count focal-terminal-events))
            (pr-str focal-terminal-events))
        (is (every? #(pos? (compare (:event/id %)
                                    (:event/id (first focal-terminal-events))))
                    qualifying-events)
            "every qualifying Evaluation fact is durably ordered after focal termination")
        (is (every? #(= focal-trace-id (:parent-tick-id %))
                    evaluation-ticks-before)
            "every qualifying Evaluation trace is a strict focal descendant")
        (is (every? #(= [:completed :success]
                        ((juxt :status :root-status) %))
                    evaluation-ticks-before))
        (is (empty? system-failure-events)
            "no system-failure evidence can preempt the Evaluation-cardinality guard")

        (if (= 1 cardinality)
          (do
            (is (nil? (::anom/category completion)) (pr-str completion))
            (is (= 1 @clock-calls))
            (is (= 1 @append-calls))
            (is (= 1 (count (completion-events
                             ctx (:intervention-id intervention)))))
            (let [intervention-after
                  (intervention-for question-after-attempt
                                    (:intervention-id intervention))
                  producer-after
                  (producer-for question-after-attempt (:producer-id producer))]
              (is (= (dissoc intervention-before-attempt
                             :resulting-verdict :new-distinct-concepts
                             :completed-at)
                     (dissoc intervention-after
                             :resulting-verdict :new-distinct-concepts
                             :completed-at))
                  "lawful completion preserves every immutable Intervention field")
              (is (= (dissoc producer-before-attempt :status)
                     (dissoc producer-after :status))
                  "lawful completion changes only the Producer lifecycle")
              (is (some? (:completed-at intervention-after)))
              (is (= :completed (:status producer-after))))
            (let [prior-event-ids (set (map :event/id events-before))
                  appended (filterv #(not (contains? prior-event-ids
                                                      (:event/id %)))
                                    events-after)
                  completion-fact (first (completion-events
                                          ctx (:intervention-id intervention)))
                  tx (some #(when (= :grain/tx (:event/type %)) %) appended)]
              (is (= [:ontology/competency-question-intervention-completed
                      :grain/tx]
                     (mapv :event/type appended))
                  "Grain adds exactly the completion fact and its transaction envelope")
              (is (= #{(:event/id completion-fact)} (:event-ids tx))
                  "the transaction contains only the completion fact"))
            (is (= reservations-before
                   (ontology/get-budget-reservations ctx run-id)))
            (is (= contributions-before
                   (ontology/get-accepted-draft-contributions ctx run-id)))
            (is (= focal-before focal-after))
            (is (= evaluation-ticks-before evaluation-ticks-after)))
          (do
            (is (= ::anom/conflict (::anom/category completion))
                (pr-str completion))
            (is (re-find #"ambiguous-resulting-evaluation"
                         (or (::anom/message completion) ""))
                (pr-str completion))
            (is (zero? @clock-calls))
            (is (zero? @append-calls))
            (is (empty? (completion-events
                         ctx (:intervention-id intervention))))
            (is (= events-before events-after)
                "rejected cardinality appends no durable fact")
            (is (= question-before-attempt question-after-attempt)
                "Question, Producer, Intervention, and Evaluation projections stay fixed")
            (is (= intervention-before-attempt
                   (intervention-for question-after-attempt
                                     (:intervention-id intervention))))
            (is (= producer-before-attempt
                   (producer-for question-after-attempt
                                 (:producer-id producer))))
            (is (= reservations-before
                   (ontology/get-budget-reservations ctx run-id)))
            (is (= contributions-before
                   (ontology/get-accepted-draft-contributions ctx run-id)))
            (is (= focal-before focal-after))
            (is (= evaluation-ticks-before evaluation-ticks-after)))))
      (finally
        (ownership/release-run! scenario)))))

(deftest completion-requires-exactly-one-qualifying-resulting-evaluation
  (testing "zero and multiple qualifying Evaluations fail closed; one is lawful"
    (doseq [cardinality [0 2 1]]
      (h/with-async-test-context [ctx]
        (run-cardinality-case! ctx cardinality)))))
