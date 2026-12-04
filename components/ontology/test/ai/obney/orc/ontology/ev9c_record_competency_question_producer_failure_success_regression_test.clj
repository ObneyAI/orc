(ns ai.obney.orc.ontology.ev9c-record-competency-question-producer-failure-success-regression-test
  "EV-9C public tracer for recording one exact Intervention-attributed Producer failure.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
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
;; - rule-success.RecordCompetencyQuestionProducerFailure

(def producer-immutable-fields
  [:producer-id :run :question :evaluation :catalog :evidence-gap
   :producer-kind :behavior-id :behavior-version :scope :input-references
   :input-digest])

(defn fail-focal-work [_]
  (throw (ex-info "EV-9C deterministic Producer focal failure"
                  {:kind :competency-question-producer})))

(defn- producer-for [question producer-id]
  (some #(when (= producer-id (:producer-id %)) %) (:producers question)))

(defn- intervention-for [question intervention-id]
  (some #(when (= intervention-id (:intervention-id %)) %)
        (:interventions question)))

(defn- event-ids [events]
  (set (keep :event/id events)))

(defn- new-events [before after]
  (let [before-ids (event-ids before)]
    (filterv #(not (contains? before-ids (:event/id %))) after)))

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

(deftest claimed-producer-records-one-exact-focal-execution-failure
  (testing "failure evidence advances only its exact claimed Producer to failed"
    (h/with-async-test-context [ctx]
      (let [seed "ev9c-record-question-producer-failure-success"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9C Producer failure" :scope :custom}))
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
                 (orc/workflow (str "ev9c/producer-failure/" seed)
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
                   ctx focal-sheet "EV-9C exact Producer-failure focal fixture")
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
                recorded-failure
                (ontology/record-pre-attempt-execution-failure!
                 ctx {:command/id (ownership/stable-uuid [seed :execution-failure])
                      :pass-id pass-id
                      :stage :survey
                      :execution-trace-id focal-trace-id
                      :failed-node-id (:node-id failed-node)})
                events-before-record-failure (vec (h/read-all-events ctx))
                execution-failure
                (first
                 (filter #(and (= :ontology/execution-failure-recorded
                                   (:event/type %))
                               (= focal-trace-id (:execution-trace-id %)))
                         events-before-record-failure))
                question-before
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                claimed-producer
                (producer-for question-before (:producer-id producer))
                claimed-producer-occurrences
                (producer-occurrences question-before (:producer-id producer))
                intervention
                (first (:interventions question-before))
                reservation-before
                (first (filter #(= (:reservation intervention)
                                   (:reservation-id %))
                               (ontology/get-budget-reservations ctx run-id)))
                focal-tick-before (orc/get-tick ctx focal-trace-id)
                command-id (ownership/stable-uuid [seed :record-producer-failure])
                result
                (ontology/record-competency-question-producer-failure!
                 ctx
                 {:command/id command-id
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
                question-after
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                failed-producer
                (producer-for question-after (:producer-id producer))
                events-after (vec (h/read-all-events ctx))
                delta (new-events events-before-record-failure events-after)
                producer-failed-events
                (filterv #(= :ontology/competency-question-producer-failed
                              (:event/type %))
                         delta)
                producer-failed-event (first producer-failed-events)
                all-producer-failed-events
                (filterv #(and (= :ontology/competency-question-producer-failed
                                   (:event/type %))
                                (= (:producer-id producer) (:producer-id %)))
                         events-after)
                failed-producer-occurrences
                (producer-occurrences question-after (:producer-id producer))]
            (is (= :failure (:status focal-result)) (pr-str focal-result))
            (is (uuid? (:node-id failed-node)) (pr-str failed-node))
            (is (nil? (::anom/category recorded-failure))
                (pr-str recorded-failure))
            (is (uuid? (:failure-id execution-failure))
                (pr-str execution-failure))
            (is (= {:run-id run-id
                    :pass-id pass-id
                    :stage :survey
                    :execution-trace-id focal-trace-id
                    :failed-node-id (:node-id failed-node)}
                   (select-keys execution-failure
                                [:run-id :pass-id :stage :execution-trace-id
                                 :failed-node-id])))
            (is (= :claimed (:status claimed-producer)))
            (is (seq claimed-producer-occurrences))
            (is (= focal-trace-id (:execution-trace intervention)))
            (is (nil? (:completed-at intervention)))

            ;; Assertion-level REDs for rule-success.RecordCompetencyQuestionProducerFailure.
            (is (nil? (::anom/category result)) (pr-str result))
            (is (= {:run-id run-id
                    :question-id question-id
                    :producer-id (:producer-id producer)
                    :intervention-id (:intervention-id intervention)
                    :failure-id (:failure-id execution-failure)}
                   (select-keys result
                                [:run-id :question-id :producer-id
                                 :intervention-id :failure-id])))
            (is (= 1 (count (:events result))) (pr-str result))
            (is (= 1 (count producer-failed-events)) (pr-str delta))
            (is (= 1 (count all-producer-failed-events))
                (pr-str all-producer-failed-events))
            (is (= producer-failed-event (first (:events result)))
                "the returned event is the exact event landed in Grain")
            (is (uuid? (:event/id producer-failed-event))
                (pr-str producer-failed-event))
            (is (some? (:event/timestamp producer-failed-event))
                (pr-str producer-failed-event))
            (is (= {:run-id run-id
                    :question-id question-id
                    :producer-id (:producer-id producer)
                    :intervention-id (:intervention-id intervention)
                    :failure-id (:failure-id execution-failure)
                    :execution-trace-id focal-trace-id}
                   (select-keys
                    producer-failed-event
                    [:run-id :question-id :producer-id :intervention-id
                     :failure-id :execution-trace-id])))
            (is (every? #(contains? (:event/tags producer-failed-event) %)
                        [[:ontology ontology-id]
                         [:evolution-run run-id]
                         [:competency-question question-id]
                         [:competency-question-producer (:producer-id producer)]
                         [:competency-question-intervention
                          (:intervention-id intervention)]
                         [:execution-failure (:failure-id execution-failure)]
                         [:tick focal-trace-id]
                         [:command command-id]]))
            (is (= :failed (:status failed-producer)))
            (is (seq failed-producer-occurrences))
            (is (every? #(= :failed (:status %))
                        failed-producer-occurrences))
            (is (= (mapv #(select-keys % producer-immutable-fields)
                         claimed-producer-occurrences)
                   (mapv #(select-keys % producer-immutable-fields)
                         failed-producer-occurrences))
                "every public Producer navigation preserves its frozen facts")

            (is (= (select-keys claimed-producer producer-immutable-fields)
                   (select-keys failed-producer producer-immutable-fields)))
            (is (= intervention
                   (intervention-for question-after
                                     (:intervention-id intervention))))
            (is (= reservation-before
                   (first
                    (filter #(= (:reservation intervention)
                                (:reservation-id %))
                            (ontology/get-budget-reservations ctx run-id)))))
            (is (= focal-tick-before (orc/get-tick ctx focal-trace-id)))
            (is (= execution-failure
                   (first
                    (filter #(= (:event/id execution-failure) (:event/id %))
                            events-after))))
            (is (not-any? #(contains? #{:ontology/competency-question-intervention-completed
                                        :ontology/competency-question-unanswerable-recorded}
                                      (:event/type %))
                          delta)
                "Producer failure is evidence, never completion or unanswerability"))
          (finally
            (ownership/release-run! scenario)))))))
