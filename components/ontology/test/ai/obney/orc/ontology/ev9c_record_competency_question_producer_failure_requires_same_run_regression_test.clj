(ns ai.obney.orc.ontology.ev9c-record-competency-question-producer-failure-requires-same-run-regression-test
  "EV-9C public tracer for RecordFailure guard .2: failure and Producer share a run.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9c-record-competency-question-producer-failure-success-regression-test]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.RecordCompetencyQuestionProducerFailure.2

(def producer-immutable-fields
  [:producer-id :run :question :evaluation :catalog :evidence-gap
   :producer-kind :behavior-id :behavior-version :scope :input-references
   :input-digest])

(defn- producer-for [question producer-id]
  (some #(when (= producer-id (:producer-id %)) %) (:producers question)))

(defn- intervention-for [question intervention-id]
  (some #(when (= intervention-id (:intervention-id %)) %)
        (:interventions question)))

(defn- node-failure-event [events trace-id]
  (first
   (filter #(and (= :sheet/node-execution-completed (:event/type %))
                 (= trace-id (:tick-id %))
                 (= :failure (:status %)))
           events)))

(defn- events-of-type [events event-type]
  (filterv #(= event-type (:event/type %)) events))

(defn- empty-transaction-count [events]
  (count
   (filter #(and (= :grain/tx (:event/type %))
                 (empty? (:event-ids %)))
           events)))

(defn- producer-occurrences [question producer-id]
  (filterv
   #(= producer-id (:producer-id %))
   (concat
    (:producers question)
    (mapcat :producers (:producer-catalogs question))
    (mapcat
     (fn [evaluation]
       (concat (:producers evaluation)
               (get-in evaluation [:producer-catalog :producers])))
     (:evaluations question)))))

(defn- establish-failed-focal!
  [ctx fixture ontology-id run-budget seed]
  (let [scenario (ownership/start-run! ctx fixture ontology-id seed run-budget)]
    (ownership/settle-and-evaluate! ctx fixture ontology-id seed scenario)
    (let [run-id (:run-id scenario)
          run-trace-id (get-in scenario [:run :execution-trace-id])
          question-id (get-in scenario [:question :question-id])
          pass-id (:pass-id (first (ontology/get-source-passes ctx run-id)))
          question-baseline
          (ontology/get-evolution-competency-question ctx run-id question-id)
          producer
          (first (get-in (peek (:evaluations question-baseline))
                         [:producer-catalog :producers]))
          focal-sheet
          (orc/build-workflow!
           ctx
           (orc/workflow (str "ev9c/record-failure-run-guard/" seed)
             (orc/blackboard
              {:evolution-run-id :uuid
               :question-id :uuid
               :producer-id :uuid
               :source-pass-id :uuid
               :evolution-stage :keyword
               :budget-reservation-id :uuid
               :intervention-id :uuid
               :intervention-started :boolean})
             (orc/sequence "claim Producer then fail exact focal work"
               (orc/code "reserve and start intervention"
                 :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                 :reads [:evolution-run-id :question-id :producer-id]
                 :writes [:budget-reservation-id :intervention-id
                          :intervention-started])
               (orc/code "fail Producer focal work"
                 :fn "ai.obney.orc.ontology.ev9c-record-competency-question-producer-failure-success-regression-test/fail-focal-work"
                 :reads [:source-pass-id :evolution-stage
                         :intervention-started]
                 :writes []))))
          _ (ownership/publish!
             ctx focal-sheet (str "EV-9C RecordFailure run guard " seed))
          focal-trace-id (ownership/stable-uuid [seed :focal])
          focal-result
          (orc/execute
           ctx focal-sheet
           {:evolution-run-id run-id
            :question-id question-id
            :producer-id (:producer-id producer)
            :source-pass-id pass-id
            :evolution-stage :survey}
           :tick-id focal-trace-id
           :parent-tick-id run-trace-id)
          failed-node
          (node-failure-event (h/read-all-events ctx) focal-trace-id)
          focal-trace-converged?
          (h/settle-until!
           #(h/trace-stored? ctx focal-trace-id)
           :timeout-ms 5000)
          empty-transactions-before
          (empty-transaction-count (h/read-all-events ctx))
          recorded-failure
          (ontology/record-pre-attempt-execution-failure!
           ctx {:command/id (ownership/stable-uuid [seed :execution-failure])
                :pass-id pass-id
                :stage :survey
                :execution-trace-id focal-trace-id
                :failed-node-id (:node-id failed-node)})
          recorded-events (vec (h/read-all-events ctx))
          failure
          (first
           (filter #(and (= :ontology/execution-failure-recorded
                            (:event/type %))
                         (= focal-trace-id (:execution-trace-id %)))
                   recorded-events))
          stage-failure
          (first
           (filter #(and (= :ontology/evolution-stage-failed (:event/type %))
                         (= (:failure-id failure) (:failure-id %)))
                   recorded-events))
          root-failure-request
          (first
           (filter #(and (= :ontology/evolution-root-failure-requested
                            (:event/type %))
                         (= (:failure-id failure) (:failure-id %)))
                   recorded-events))
          failure-frontier-converged?
          (h/settle-until!
           #(> (empty-transaction-count (h/read-all-events ctx))
               empty-transactions-before)
           :timeout-ms 5000)
          events (vec (h/read-all-events ctx))
          question
          (ontology/get-evolution-competency-question ctx run-id question-id)
          intervention (first (:interventions question))]
      (is (= :failure (:status focal-result)) (pr-str focal-result))
      (is (uuid? (:node-id failed-node)) (pr-str failed-node))
      (is focal-trace-converged?
          "the exact focal trace's final durable projection has landed")
      (is (nil? (::anom/category recorded-failure)) (pr-str recorded-failure))
      (is (uuid? (:event/id stage-failure)) (pr-str stage-failure))
      (is (uuid? (:event/id root-failure-request))
          (pr-str root-failure-request))
      (is failure-frontier-converged?
          "the real stage-failure policy consumed the exact durable stimulus")
      (is (= {:run-id run-id
              :pass-id pass-id
              :stage :survey
              :execution-trace-id focal-trace-id
              :failed-node-id (:node-id failed-node)}
             (select-keys failure
                          [:run-id :pass-id :stage :execution-trace-id
                           :failed-node-id])))
      (is (= :claimed (:status (producer-for question (:producer-id producer)))))
      (is (= focal-trace-id (:execution-trace intervention)))
      (is (nil? (:completed-at intervention)))
      {:scenario scenario
       :run-id run-id
       :question-id question-id
       :producer producer
       :intervention intervention
       :failure failure
       :focal-trace-id focal-trace-id})))

(deftest record-failure-rejects-a-lawful-failure-owned-by-another-run
  (testing "an exact focal ExecutionFailure from run B cannot fail run A's Producer"
    (h/with-async-test-context [ctx]
      (let [seed "ev9c-record-producer-failure-requires-same-run"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9C RecordFailure requires same run"
                   :scope :custom}))
            run-budget
            (update p5/budget :limits conj
                    {:dimension :cq-interventions
                     :amount 1
                     :enforcement :enforced})
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/reconcile-terminal-container-child]))
            a (establish-failed-focal!
               ctx fixture ontology-id run-budget [seed :a])
            b (establish-failed-focal!
               ctx fixture ontology-id run-budget [seed :b])]
        (try
          (let [events-before (vec (h/read-all-events ctx))
                producer-failures-before
                (events-of-type
                 events-before :ontology/competency-question-producer-failed)
                execution-failures-before
                (events-of-type events-before :ontology/execution-failure-recorded)
                run-a-before (ontology/get-evolver-run ctx (:run-id a))
                run-b-before (ontology/get-evolver-run ctx (:run-id b))
                question-a-before
                (ontology/get-evolution-competency-question
                 ctx (:run-id a) (:question-id a))
                question-b-before
                (ontology/get-evolution-competency-question
                 ctx (:run-id b) (:question-id b))
                producer-a-before
                (producer-for question-a-before
                              (get-in a [:producer :producer-id]))
                producer-a-occurrences-before
                (producer-occurrences question-a-before
                                      (get-in a [:producer :producer-id]))
                producer-b-occurrences-before
                (producer-occurrences question-b-before
                                      (get-in b [:producer :producer-id]))
                reservations-a-before
                (ontology/get-budget-reservations ctx (:run-id a))
                reservations-b-before
                (ontology/get-budget-reservations ctx (:run-id b))
                contributions-a-before
                (ontology/get-accepted-draft-contributions ctx (:run-id a))
                contributions-b-before
                (ontology/get-accepted-draft-contributions ctx (:run-id b))
                focal-a-before (orc/get-tick ctx (:focal-trace-id a))
                focal-b-before (orc/get-tick ctx (:focal-trace-id b))
                result
                (ontology/record-competency-question-producer-failure!
                 ctx
                 {:command/id (ownership/stable-uuid [seed :cross-run-record])
                  :run-id (:run-id a)
                  :question-id (:question-id a)
                  :producer-id (get-in a [:producer :producer-id])
                  :intervention-id (get-in a [:intervention :intervention-id])
                  :failure-id (get-in b [:failure :failure-id])})
                events-after (vec (h/read-all-events ctx))
                run-a-after (ontology/get-evolver-run ctx (:run-id a))
                run-b-after (ontology/get-evolver-run ctx (:run-id b))
                question-a-after
                (ontology/get-evolution-competency-question
                 ctx (:run-id a) (:question-id a))
                question-b-after
                (ontology/get-evolution-competency-question
                 ctx (:run-id b) (:question-id b))]
            (is (not= (:run-id a) (:run-id b)))
            (is (not= (:focal-trace-id a) (:focal-trace-id b)))
            (is (= (get-in a [:scenario :run :execution-trace-id])
                   (:parent-tick-id focal-a-before)))
            (is (= (get-in b [:scenario :run :execution-trace-id])
                   (:parent-tick-id focal-b-before)))
            (is (= (:run-id a) (get-in a [:failure :run-id])))
            (is (= (:run-id b) (get-in b [:failure :run-id])))
            (is (not= (get-in a [:failure :failure-id])
                      (get-in b [:failure :failure-id])))
            (is (= :claimed (:status producer-a-before)))
            (is (seq producer-a-occurrences-before))
            (is (every? #(= :claimed (:status %))
                        producer-a-occurrences-before))
            (is (seq producer-b-occurrences-before))
            (is (every? #(= :claimed (:status %))
                        producer-b-occurrences-before))
            (is (empty? producer-failures-before)
                "neither real run has a Producer-failed fact before the probe")

            (is (= ::anom/conflict (::anom/category result)) (pr-str result))
            (is (re-find #"failure-run-mismatch"
                         (or (::anom/message result) ""))
                (pr-str result))
            (is (empty? (:events result))
                "run mismatch returns no appendable event")
            (is (= events-before events-after)
                "run mismatch is rejected before the Grain append boundary")
            (is (= producer-failures-before
                   (events-of-type
                    events-after :ontology/competency-question-producer-failed)))
            (is (= execution-failures-before
                   (events-of-type
                    events-after :ontology/execution-failure-recorded)))

            (is (= run-a-before run-a-after))
            (is (= run-b-before run-b-after))
            (is (= question-a-before question-a-after)
                "the target run's complete Question aggregate remains exact")
            (is (= question-b-before question-b-after)
                "the foreign failure's complete Question aggregate remains exact")
            (is (= producer-a-occurrences-before
                   (producer-occurrences
                    question-a-after (get-in a [:producer :producer-id]))))
            (is (= producer-b-occurrences-before
                   (producer-occurrences
                    question-b-after (get-in b [:producer :producer-id]))))
            (is (= (mapv #(select-keys % producer-immutable-fields)
                         producer-a-occurrences-before)
                   (mapv #(select-keys % producer-immutable-fields)
                         (producer-occurrences
                          question-a-after
                          (get-in a [:producer :producer-id])))))
            (is (= (:intervention a)
                   (intervention-for
                    question-a-after
                    (get-in a [:intervention :intervention-id]))))
            (is (= (:intervention b)
                   (intervention-for
                    question-b-after
                    (get-in b [:intervention :intervention-id]))))
            (is (= reservations-a-before
                   (ontology/get-budget-reservations ctx (:run-id a))))
            (is (= reservations-b-before
                   (ontology/get-budget-reservations ctx (:run-id b))))
            (is (= contributions-a-before
                   (ontology/get-accepted-draft-contributions ctx (:run-id a))))
            (is (= contributions-b-before
                   (ontology/get-accepted-draft-contributions ctx (:run-id b))))
            (is (= focal-a-before (orc/get-tick ctx (:focal-trace-id a))))
            (is (= focal-b-before (orc/get-tick ctx (:focal-trace-id b))))
            (is (= :claimed
                   (:status
                    (producer-for question-a-after
                                  (get-in a [:producer :producer-id])))))
            (is (= :claimed
                   (:status
                    (producer-for question-b-after
                                  (get-in b [:producer :producer-id]))))))
          (finally
            (ownership/release-run! (:scenario a))
            (ownership/release-run! (:scenario b))))))))
