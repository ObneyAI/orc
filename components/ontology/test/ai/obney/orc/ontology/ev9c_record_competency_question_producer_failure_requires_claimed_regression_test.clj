(ns ai.obney.orc.ontology.ev9c-record-competency-question-producer-failure-requires-claimed-regression-test
  "EV-9C public tracer for RecordFailure guard .1: Producer must be claimed.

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
;; - rule-failure.RecordCompetencyQuestionProducerFailure.1

(def producer-immutable-fields
  [:producer-id :run :question :evaluation :catalog :evidence-gap
   :producer-kind :behavior-id :behavior-version :scope :input-references
   :input-digest])

(defn- producer-for [question producer-id]
  (some #(when (= producer-id (:producer-id %)) %) (:producers question)))

(defn- intervention-for [question intervention-id]
  (some #(when (= intervention-id (:intervention-id %)) %)
        (:interventions question)))

(defn- events-of-type [events event-type]
  (filterv #(= event-type (:event/type %)) events))

(defn- node-failure-event [events trace-id]
  (first
   (filter #(and (= :sheet/node-execution-completed (:event/type %))
                 (= trace-id (:tick-id %))
                 (= :failure (:status %)))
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

(deftest record-failure-rejects-an-exact-producer-that-is-already-failed
  (testing "a lawful first RecordFailure makes the exact Producer non-claimed"
    (h/with-async-test-context [ctx]
      (let [seed "ev9c-record-producer-failure-requires-claimed"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9C RecordFailure requires claimed Producer"
                   :scope :custom}))
            run-budget
            (update p5/budget :limits conj
                    {:dimension :cq-interventions
                     :amount 1
                     :enforcement :enforced})
            scenario
            (ownership/start-run! ctx fixture ontology-id seed run-budget)]
        (try
          (let [_baseline
                (ownership/settle-and-evaluate!
                 ctx fixture ontology-id seed scenario)
                run-id (:run-id scenario)
                run-trace-id (get-in scenario [:run :execution-trace-id])
                question-id (get-in scenario [:question :question-id])
                pass-id (:pass-id (first (ontology/get-source-passes ctx run-id)))
                question-baseline
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                producer
                (first (get-in (peek (:evaluations question-baseline))
                               [:producer-catalog :producers]))
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9c/record-failure-claimed-guard/" seed)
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
                   ctx focal-sheet "EV-9C RecordFailure claimed-guard fixture")
                focal-trace-id (ownership/stable-uuid [seed :focal])
                _ (tp/stop
                   (get-in ctx [:processors
                                :ontology/reconcile-terminal-container-child]))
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
                events-after-focal (vec (h/read-all-events ctx))
                failed-node (node-failure-event events-after-focal focal-trace-id)
                recorded-execution-failure
                (ontology/record-pre-attempt-execution-failure!
                 ctx {:command/id (ownership/stable-uuid
                                   [seed :execution-failure])
                      :pass-id pass-id
                      :stage :survey
                      :execution-trace-id focal-trace-id
                      :failed-node-id (:node-id failed-node)})
                execution-failure
                (first
                 (filter #(and (= :ontology/execution-failure-recorded
                                   (:event/type %))
                               (= focal-trace-id (:execution-trace-id %)))
                         (h/read-all-events ctx)))
                question-claimed
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                intervention (first (:interventions question-claimed))
                first-record
                (ontology/record-competency-question-producer-failure!
                 ctx
                 {:command/id (ownership/stable-uuid [seed :first-record])
                  :run-id run-id
                  :question-id question-id
                  :producer-id (:producer-id producer)
                  :intervention-id (:intervention-id intervention)
                  :failure-id (:failure-id execution-failure)})
                _ (h/settle-until!
                   #(= :failed
                       (:status
                        (producer-for
                         (ontology/get-evolution-competency-question
                          ctx run-id question-id)
                         (:producer-id producer))))
                   :timeout-ms 5000)
                run-before (ontology/get-evolver-run ctx run-id)
                question-before
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                failed-producer
                (producer-for question-before (:producer-id producer))
                failed-occurrences
                (producer-occurrences question-before (:producer-id producer))
                intervention-before
                (intervention-for question-before (:intervention-id intervention))
                reservations-before
                (ontology/get-budget-reservations ctx run-id)
                contributions-before
                (ontology/get-accepted-draft-contributions ctx run-id)
                focal-before (orc/get-tick ctx focal-trace-id)
                events-before (vec (h/read-all-events ctx))
                execution-failures-before
                (events-of-type events-before :ontology/execution-failure-recorded)
                producer-failures-before
                (events-of-type
                 events-before :ontology/competency-question-producer-failed)
                second-record
                (ontology/record-competency-question-producer-failure!
                 ctx
                 {:command/id (ownership/stable-uuid [seed :second-record])
                  :run-id run-id
                  :question-id question-id
                  :producer-id (:producer-id producer)
                  :intervention-id (:intervention-id intervention)
                  :failure-id (:failure-id execution-failure)})
                events-after (vec (h/read-all-events ctx))
                run-after (ontology/get-evolver-run ctx run-id)
                question-after
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)]
            (is (= :failure (:status focal-result)) (pr-str focal-result))
            (is (uuid? (:node-id failed-node)) (pr-str failed-node))
            (is (nil? (::anom/category recorded-execution-failure))
                (pr-str recorded-execution-failure))
            (is (uuid? (:failure-id execution-failure))
                (pr-str execution-failure))
            (is (= :claimed
                   (:status
                    (producer-for question-claimed (:producer-id producer))))
                "the public Start claims the exact owning Producer")
            (is (= focal-trace-id (:execution-trace intervention)))
            (is (nil? (:completed-at intervention)))
            (is (nil? (::anom/category first-record)) (pr-str first-record))
            (is (= 1 (count (:events first-record))) (pr-str first-record))
            (is (= :failed (:status failed-producer)))
            (is (seq failed-occurrences))
            (is (every? #(= :failed (:status %)) failed-occurrences))

            (is (= ::anom/conflict (::anom/category second-record))
                (pr-str second-record))
            (is (re-find #"producer-not-claimed"
                         (or (::anom/message second-record) ""))
                (pr-str second-record))
            (is (empty? (:events second-record))
                "guard rejection returns no appendable event")
            (is (= events-before events-after)
                "guard rejection reaches no durable append effect")
            (is (= 1 (count producer-failures-before)))
            (is (= producer-failures-before
                   (events-of-type
                    events-after :ontology/competency-question-producer-failed)))
            (is (= execution-failures-before
                   (events-of-type
                    events-after :ontology/execution-failure-recorded)))

            (is (= run-before run-after))
            (is (= question-before question-after)
                "the complete Question aggregate remains byte-for-byte exact")
            (is (= failed-occurrences
                   (producer-occurrences question-after (:producer-id producer))))
            (is (every? #(= :failed (:status %))
                        (producer-occurrences
                         question-after (:producer-id producer))))
            (is (= (mapv #(select-keys % producer-immutable-fields)
                         failed-occurrences)
                   (mapv #(select-keys % producer-immutable-fields)
                         (producer-occurrences
                          question-after (:producer-id producer)))))
            (is (= intervention-before
                   (intervention-for question-after
                                     (:intervention-id intervention))))
            (is (= reservations-before
                   (ontology/get-budget-reservations ctx run-id)))
            (is (= contributions-before
                   (ontology/get-accepted-draft-contributions ctx run-id)))
            (is (= focal-before (orc/get-tick ctx focal-trace-id)))
            (is (= execution-failure
                   (first
                    (filter #(= (:event/id execution-failure) (:event/id %))
                            events-after)))))
          (finally
            (ownership/release-run! scenario)))))))
