(ns ai.obney.orc.ontology.ev9c-record-competency-question-producer-failure-requires-focal-lineage-regression-test
  "EV-9C public tracer for RecordFailure guard .3: failure evidence belongs to
   the exact Intervention focal subtree.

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
;; - rule-failure.RecordCompetencyQuestionProducerFailure.3

(def producer-immutable-fields
  [:producer-id :run :question :evaluation :catalog :evidence-gap
   :producer-kind :behavior-id :behavior-version :scope :input-references
   :input-digest])

(defn fail-unrelated-work [_]
  (throw (ex-info "EV-9C deterministic same-run failure outside focal"
                  {:kind :unrelated-sibling})))

(defn- producer-for [question producer-id]
  (some #(when (= producer-id (:producer-id %)) %) (:producers question)))

(defn- intervention-for [question intervention-id]
  (some #(when (= intervention-id (:intervention-id %)) %)
        (:interventions question)))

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

(defn- events-of-type [events event-type]
  (filterv #(= event-type (:event/type %)) events))

(defn- empty-transaction-count [events]
  (count
   (filter #(and (= :grain/tx (:event/type %))
                 (empty? (:event-ids %)))
           events)))

(defn- node-failure-event [events trace-id]
  (first
   (filter #(and (= :sheet/node-execution-completed (:event/type %))
                 (= trace-id (:tick-id %))
                 (= :failure (:status %)))
           events)))

(defn- failure-for-trace [events trace-id]
  (first
   (filter #(and (= :ontology/execution-failure-recorded (:event/type %))
                 (= trace-id (:execution-trace-id %)))
           events)))

(defn- record-failure-and-settle! [ctx seed pass-id trace-id failed-node-id]
  (let [empty-before (empty-transaction-count (h/read-all-events ctx))
        result
        (ontology/record-pre-attempt-execution-failure!
         ctx {:command/id (ownership/stable-uuid [seed :execution-failure])
              :pass-id pass-id
              :stage :survey
              :execution-trace-id trace-id
              :failed-node-id failed-node-id})
        settled?
        (h/settle-until!
         #(> (empty-transaction-count (h/read-all-events ctx)) empty-before)
         :timeout-ms 5000)]
    (is (nil? (::anom/category result)) (pr-str result))
    (is settled? "the real stage-failure policy consumed the durable failure")
    result))

(deftest record-failure-rejects-a-same-run-failure-outside-the-focal-subtree
  (testing "only the Intervention's focal failure may fail its claimed Producer"
    (h/with-async-test-context [ctx]
      (let [seed "ev9c-record-producer-failure-requires-focal-lineage"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9C RecordFailure focal-lineage guard"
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
                pass-id (:pass-id (first (ontology/get-source-passes ctx run-id)))
                question-baseline
                (ontology/get-evolution-competency-question ctx run-id question-id)
                producer
                (first (get-in (peek (:evaluations question-baseline))
                               [:producer-catalog :producers]))
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9c/record-failure/focal/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid
                     :question-id :uuid
                     :producer-id :uuid
                     :source-pass-id :uuid
                     :evolution-stage :keyword
                     :budget-reservation-id :uuid
                     :intervention-id :uuid
                     :intervention-started :boolean})
                   (orc/sequence "claim Producer then fail focal"
                     (orc/code "reserve and start intervention"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                       :reads [:evolution-run-id :question-id :producer-id]
                       :writes [:budget-reservation-id :intervention-id
                                :intervention-started])
                     (orc/code "fail exact Producer focal"
                       :fn "ai.obney.orc.ontology.ev9c-record-competency-question-producer-failure-success-regression-test/fail-focal-work"
                       :reads [:source-pass-id :evolution-stage
                               :intervention-started]
                       :writes []))))
                unrelated-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9c/record-failure/unrelated/" seed)
                   (orc/blackboard {:source-pass-id :uuid
                                    :evolution-stage :keyword})
                   (orc/code "fail outside exact Producer focal"
                     :fn "ai.obney.orc.ontology.ev9c-record-competency-question-producer-failure-requires-focal-lineage-regression-test/fail-unrelated-work"
                     :reads [:source-pass-id :evolution-stage]
                     :writes [])))
                _ (ownership/publish! ctx focal-sheet "EV-9C exact failing focal")
                _ (ownership/publish!
                   ctx unrelated-sheet "EV-9C same-run unrelated failing sibling")
                focal-trace-id (ownership/stable-uuid [seed :focal])
                unrelated-trace-id (ownership/stable-uuid [seed :unrelated])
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
                unrelated-result
                (orc/execute
                 ctx unrelated-sheet
                 {:source-pass-id pass-id :evolution-stage :survey}
                 :tick-id unrelated-trace-id
                 :parent-tick-id run-trace-id)
                traces-settled?
                (h/settle-until!
                 #(and (h/trace-stored? ctx focal-trace-id)
                       (h/trace-stored? ctx unrelated-trace-id))
                 :timeout-ms 5000)
                events-after-traces (vec (h/read-all-events ctx))
                focal-node (node-failure-event events-after-traces focal-trace-id)
                unrelated-node
                (node-failure-event events-after-traces unrelated-trace-id)
                _ (record-failure-and-settle!
                   ctx [seed :focal] pass-id focal-trace-id (:node-id focal-node))
                _ (record-failure-and-settle!
                   ctx [seed :unrelated] pass-id unrelated-trace-id
                   (:node-id unrelated-node))
                events-before (vec (h/read-all-events ctx))
                focal-failure (failure-for-trace events-before focal-trace-id)
                unrelated-failure
                (failure-for-trace events-before unrelated-trace-id)
                producer-failures-before
                (events-of-type
                 events-before :ontology/competency-question-producer-failed)
                execution-failures-before
                (events-of-type events-before :ontology/execution-failure-recorded)
                run-before (ontology/get-evolver-run ctx run-id)
                question-before
                (ontology/get-evolution-competency-question ctx run-id question-id)
                producer-before
                (producer-for question-before (:producer-id producer))
                producer-occurrences-before
                (producer-occurrences question-before (:producer-id producer))
                intervention (first (:interventions question-before))
                reservations-before (ontology/get-budget-reservations ctx run-id)
                contributions-before
                (ontology/get-accepted-draft-contributions ctx run-id)
                focal-tick-before (orc/get-tick ctx focal-trace-id)
                unrelated-tick-before (orc/get-tick ctx unrelated-trace-id)
                result
                (ontology/record-competency-question-producer-failure!
                 ctx {:command/id (ownership/stable-uuid [seed :record-failure])
                      :run-id run-id
                      :question-id question-id
                      :producer-id (:producer-id producer)
                      :intervention-id (:intervention-id intervention)
                      :failure-id (:failure-id unrelated-failure)})
                events-after (vec (h/read-all-events ctx))
                run-after (ontology/get-evolver-run ctx run-id)
                question-after
                (ontology/get-evolution-competency-question ctx run-id question-id)
                sensitivity-result
                (ontology/record-competency-question-producer-failure!
                 ctx {:command/id (ownership/stable-uuid [seed :record-failure])
                      :run-id run-id
                      :question-id question-id
                      :producer-id (:producer-id producer)
                      :intervention-id (:intervention-id intervention)
                      :failure-id (:failure-id focal-failure)})
                events-after-sensitivity (vec (h/read-all-events ctx))
                sensitivity-delta
                (subvec events-after-sensitivity (count events-after))
                producer-failed-event (first (:events sensitivity-result))
                sensitivity-tx
                (first (events-of-type sensitivity-delta :grain/tx))
                question-after-sensitivity
                (ontology/get-evolution-competency-question ctx run-id question-id)]
            (is (= :failure (:status focal-result)) (pr-str focal-result))
            (is (= :failure (:status unrelated-result)) (pr-str unrelated-result))
            (is traces-settled? "both exact terminal trace projections landed")
            (is (uuid? (:node-id focal-node)) (pr-str focal-node))
            (is (uuid? (:node-id unrelated-node)) (pr-str unrelated-node))
            (is (= run-trace-id (:parent-tick-id focal-tick-before)))
            (is (= run-trace-id (:parent-tick-id unrelated-tick-before)))
            (is (= {:status :completed :root-status :failure}
                   (select-keys focal-tick-before [:status :root-status])))
            (is (= {:status :completed :root-status :failure}
                   (select-keys unrelated-tick-before [:status :root-status])))
            (is (not= focal-trace-id unrelated-trace-id))
            (is (uuid? (:event/id focal-failure)) (pr-str focal-failure))
            (is (uuid? (:event/id unrelated-failure))
                (pr-str unrelated-failure))
            (is (= {:run-id run-id
                    :pass-id pass-id
                    :stage :survey
                    :execution-trace-id focal-trace-id
                    :failed-node-id (:node-id focal-node)}
                   (select-keys focal-failure
                                [:run-id :pass-id :stage :execution-trace-id
                                 :failed-node-id])))
            (is (= {:run-id run-id
                    :pass-id pass-id
                    :stage :survey
                    :execution-trace-id unrelated-trace-id
                    :failed-node-id (:node-id unrelated-node)}
                   (select-keys unrelated-failure
                                [:run-id :pass-id :stage :execution-trace-id
                                 :failed-node-id])))
            (is (not= (:failure-id focal-failure)
                      (:failure-id unrelated-failure)))
            (is (= {:run run-id
                    :question question-id
                    :status :claimed}
                   (select-keys producer-before [:run :question :status])))
            (is (= {:run run-id
                    :question question-id
                    :producer (:producer-id producer)
                    :execution-trace focal-trace-id}
                   (select-keys intervention
                                [:run :question :producer :execution-trace])))
            (is (= focal-trace-id (:execution-trace intervention)))
            (is (= :claimed (:status producer-before)))
            (is (nil? (:completed-at intervention)))
            (is (empty? producer-failures-before))

            (is (= ::anom/conflict (::anom/category result)) (pr-str result))
            (is (re-find #"failure-outside-focal"
                         (or (::anom/message result) ""))
                (pr-str result))
            (is (empty? (:events result)))
            (is (= events-before events-after)
                "the lineage guard rejects before Grain append")
            (is (= producer-failures-before
                   (events-of-type
                    events-after :ontology/competency-question-producer-failed)))
            (is (= execution-failures-before
                   (events-of-type
                    events-after :ontology/execution-failure-recorded)))

            (is (= run-before run-after))
            (is (= question-before question-after))
            (is (= producer-occurrences-before
                   (producer-occurrences question-after (:producer-id producer))))
            (is (= (mapv #(select-keys % producer-immutable-fields)
                         producer-occurrences-before)
                   (mapv #(select-keys % producer-immutable-fields)
                         (producer-occurrences
                          question-after (:producer-id producer)))))
            (is (= intervention
                   (intervention-for question-after
                                     (:intervention-id intervention))))
            (is (= reservations-before
                   (ontology/get-budget-reservations ctx run-id)))
            (is (= contributions-before
                   (ontology/get-accepted-draft-contributions ctx run-id)))
            (is (= focal-tick-before (orc/get-tick ctx focal-trace-id)))
            (is (= unrelated-tick-before (orc/get-tick ctx unrelated-trace-id)))
            (is (= :claimed
                   (:status
                    (producer-for question-after (:producer-id producer)))))

            ;; Change only the submitted failure identity: the exact focal failure
            ;; must pass the same public command boundary and land one durable fact.
            (is (nil? (::anom/category sensitivity-result))
                (pr-str sensitivity-result))
            (is (= {:run-id run-id
                    :question-id question-id
                    :producer-id (:producer-id producer)
                    :intervention-id (:intervention-id intervention)
                    :failure-id (:failure-id focal-failure)}
                   (select-keys sensitivity-result
                                [:run-id :question-id :producer-id
                                 :intervention-id :failure-id])))
            (is (= 1 (count (:events sensitivity-result)))
                (pr-str sensitivity-result))
            (is (= 2 (count sensitivity-delta)) (pr-str sensitivity-delta))
            (is (= 1
                   (count
                    (events-of-type
                     sensitivity-delta
                     :ontology/competency-question-producer-failed))))
            (is (= 1 (count (events-of-type sensitivity-delta :grain/tx))))
            (is (= :ontology/competency-question-producer-failed
                   (:event/type producer-failed-event)))
            (is (= producer-failed-event (first sensitivity-delta))
                "the sensitivity event is the exact event landed in Grain")
            (is (= #{(:event/id producer-failed-event)}
                   (:event-ids sensitivity-tx))
                "the Grain transaction envelope names only the landed fact")
            (is (= (:failure-id focal-failure)
                   (:failure-id producer-failed-event)))
            (is (= focal-trace-id (:execution-trace-id producer-failed-event)))
            (is (= :failed
                   (:status
                    (producer-for question-after-sensitivity
                                  (:producer-id producer)))))
            (is (= 1
                   (count
                    (filter #(and (= :ontology/competency-question-producer-failed
                                      (:event/type %))
                                  (= (:producer-id producer) (:producer-id %)))
                            events-after-sensitivity)))))
          (finally
            (ownership/release-run! scenario)))))))
