(ns ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test
  "EV-9B public tracer for the successful intervention start and its projection."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.util.concurrent CountDownLatch TimeUnit)))

;; Obligations propagated by this one vertical tracer:
;; - entity-relationship.CompetencyQuestion.interventions
;; - entity-fields.CompetencyQuestionIntervention
;; - entity-optional.CompetencyQuestionIntervention.resulting_verdict
;; - entity-optional.CompetencyQuestionIntervention.new_distinct_concepts
;; - entity-optional.CompetencyQuestionIntervention.completed_at
;; - rule-success.StartCompetencyQuestionIntervention
;; - rule-success.CreateCompetencyQuestionIntervention
;; - rule-entity-creation.CreateCompetencyQuestionIntervention.1

(def declared-intervention-fields
  #{:intervention-id :run :question :baseline-evaluation :producer
    :reservation :evidence-gap :producer-kind :behavior-id :behavior-version
    :scope :input-references :input-digest :semantic-recipe-version
    :semantic-recipe-digest :baseline-verdict
    :resulting-verdict :new-distinct-concepts :execution-trace
    :started-at :completed-at})

(defonce focal-gates (atom {}))

(defn reserve-and-start-intervention
  [{:keys [inputs tick-id] :as ctx}]
  (let [reservation-id (ownership/stable-uuid [tick-id :cq-intervention-reservation])
        reservation
        (ontology/reserve-evolution-budget!
         ctx {:command/id reservation-id
              :run-id (:evolution-run-id inputs)
              :dimension :cq-interventions
              :amount 1
              :execution-trace-id tick-id})]
    (when (::anom/category reservation)
      (throw (ex-info "CQ-intervention reservation failed" reservation)))
    (let [started
          (ontology/start-competency-question-intervention!
           ctx {:command/id
                (ownership/stable-uuid [tick-id :start-cq-intervention])
                :run-id (:evolution-run-id inputs)
                :question-id (:question-id inputs)
                :producer-id (:producer-id inputs)
                :reservation-id reservation-id
                :execution-trace-id tick-id})]
      (when (::anom/category started)
        (throw (ex-info (::anom/message started) started)))
      (let [deadline (+ (System/currentTimeMillis) 5000)
            intervention
            (loop []
              (let [question
                    (ontology/get-evolution-competency-question
                     ctx (:evolution-run-id inputs) (:question-id inputs))
                    projected
                    (some #(when (= tick-id (:execution-trace %)) %)
                          (:interventions question))]
                (cond
                  projected projected
                  (>= (System/currentTimeMillis) deadline)
                  (throw
                   (ex-info "Started intervention projection timed out"
                            {:run-id (:evolution-run-id inputs)
                             :question-id (:question-id inputs)
                             :execution-trace-id tick-id}))
                  :else (do (Thread/sleep 5) (recur)))))]
        {:budget-reservation-id reservation-id
         :intervention-id (:intervention-id intervention)
         :intervention-started true}))))

(defn hold-focal-work [{:keys [inputs]}]
  (let [{:keys [entered release]} (get @focal-gates (:gate-id inputs))]
    (when-not (and entered release)
      (throw (ex-info "EV-9B focal gate is not armed" {})))
    (.countDown ^CountDownLatch entered)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    {:focal-released true}))

(deftest available-producer-starts-one-reservation-bound-intervention
  (testing "authorized start freezes the Producer facts before focal work continues"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-intervention-start"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9B intervention start" :scope :custom}))
            run-budget
            (update p5/budget :limits conj
                    {:dimension :cq-interventions
                     :amount 1
                     :enforcement :enforced})
            scenario
            (ownership/start-run! ctx fixture ontology-id seed run-budget)]
        (try
          (let [evaluation-result
                (ownership/settle-and-evaluate!
                 ctx fixture ontology-id seed scenario)
                question-before
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario) (get-in scenario [:question :question-id]))
                evaluation-before (first (:evaluations question-before))
                producer-before
                (first (get-in evaluation-before [:producer-catalog :producers]))
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9b/intervention/focal/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid
                     :question-id :uuid
                     :producer-id :uuid
                     :gate-id :uuid
                     :budget-reservation-id :uuid
                     :intervention-id :uuid
                     :intervention-started :boolean
                     :focal-released :boolean})
                   (orc/sequence "start before focal knowledge work"
                     (orc/code "reserve and start intervention"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                       :reads [:evolution-run-id :question-id :producer-id]
                       :writes [:budget-reservation-id :intervention-id
                                :intervention-started])
                     (orc/code "hold focal knowledge work"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/hold-focal-work"
                       :reads [:gate-id :intervention-started]
                       :writes [:focal-released]))))
                _ (ownership/publish!
                   ctx focal-sheet "EV-9B ordered focal intervention fixture")
                focal-trace-id (ownership/stable-uuid [seed :focal-trace])
                gate-id (ownership/stable-uuid [seed :gate])
                entered (CountDownLatch. 1)
                release (CountDownLatch. 1)
                _ (swap! focal-gates assoc gate-id
                         {:entered entered :release release})
                focal-run
                (future
                  (orc/execute
                   ctx focal-sheet
                   {:evolution-run-id (:run-id scenario)
                    :question-id (:question-id question-before)
                    :producer-id (:producer-id producer-before)
                    :gate-id gate-id}
                   :tick-id focal-trace-id
                   :parent-tick-id (get-in scenario [:run :execution-trace-id])))
                focal-started? (.await entered 5 TimeUnit/SECONDS)
                focal-failure (when-not focal-started?
                                (deref focal-run 10000 ::focal-timeout))]
            (try
              (let [_ (h/settle-until!
                       #(= 1 (count (ontology/get-budget-reservations
                                     ctx (:run-id scenario))))
                       :timeout-ms 5000)
                    reservations
                    (ontology/get-budget-reservations ctx (:run-id scenario))
                    reservation (first reservations)
                    question-after
                    (ontology/get-evolution-competency-question
                     ctx (:run-id scenario) (:question-id question-before))
                    interventions (vec (:interventions question-after))
                    intervention (first interventions)
                    focal-tick (orc/get-tick ctx focal-trace-id)
                    start-events
                    (filterv
                     #(and (= :ontology/competency-question-intervention-started
                               (:event/type %))
                           (= (:intervention-id intervention)
                              (:intervention-id %)))
                     (h/read-all-events ctx))
                    start-event (first start-events)]
                (is (uuid? (:evaluation-id evaluation-result)))
                (is (= :available (:status producer-before)))
                (is (= 1 (count reservations)) (pr-str reservations))
                (is (= {:reservation-id
                        (ownership/stable-uuid
                         [focal-trace-id :cq-intervention-reservation])
                        :run-id (:run-id scenario)
                        :dimension :cq-interventions
                        :amount 1
                        :execution-trace-id focal-trace-id}
                       (select-keys reservation
                                    [:reservation-id :run-id :dimension :amount
                                     :execution-trace-id])))
                (is (= (get-in scenario [:run :execution-trace-id])
                       (:parent-tick-id focal-tick))
                    "the focal workflow is a real child of the Evolution run")

                ;; Seven assertion-level REDs, one for each propagated obligation.
                (is (and focal-started? (= :running (:status focal-tick)))
                    (str "start must land before focal knowledge work: "
                         (pr-str focal-failure)))
                (is (= 1 (count interventions))
                    "Question navigation reads the created intervention back")
                (is (= declared-intervention-fields (set (keys intervention)))
                    "the projection exposes every declared intervention field")
                (is (= 1 (count start-events))
                    "one closed Intervention-started fact backs the projection")
                (is (= (select-keys producer-before
                                    [:semantic-recipe-version
                                     :semantic-recipe-digest])
                       (select-keys start-event
                                    [:semantic-recipe-version
                                     :semantic-recipe-digest]))
                    "the raw Start fact freezes the exact Producer semantic identity")
                (is (and (contains? intervention :resulting-verdict)
                         (nil? (:resulting-verdict intervention))))
                (is (and (contains? intervention :new-distinct-concepts)
                         (nil? (:new-distinct-concepts intervention))))
                (is (and (contains? intervention :completed-at)
                         (nil? (:completed-at intervention))))
                (is (and
                     (uuid? (:intervention-id intervention))
                     (some? (:started-at intervention))
                     (= {:run (:run-id scenario)
                         :question (:question-id question-before)
                         :baseline-evaluation (:evaluation-id evaluation-before)
                         :producer (:producer-id producer-before)
                         :reservation (:reservation-id reservation)
                         :evidence-gap (:evidence-gap producer-before)
                         :producer-kind (:producer-kind producer-before)
                         :behavior-id (:behavior-id producer-before)
                         :behavior-version (:behavior-version producer-before)
                         :scope (:scope producer-before)
                         :input-references (:input-references producer-before)
                         :input-digest (:input-digest producer-before)
                         :semantic-recipe-version
                         (:semantic-recipe-version producer-before)
                         :semantic-recipe-digest
                         (:semantic-recipe-digest producer-before)
                         :baseline-verdict (:verdict evaluation-before)
                         :execution-trace focal-trace-id}
                        (select-keys
                         intervention
                         [:run :question :baseline-evaluation :producer
                          :reservation :evidence-gap :producer-kind :behavior-id
                          :behavior-version :scope :input-references :input-digest
                          :semantic-recipe-version :semantic-recipe-digest
                          :baseline-verdict :execution-trace]))
                     (= "semantic-recipe-v1"
                        (:semantic-recipe-version intervention))
                     (re-matches #"sha256:[0-9a-f]{64}"
                                 (:semantic-recipe-digest intervention))
                     (= :claimed
                        (-> question-after :evaluations first :producer-catalog
                            :producers first :status)))
                    (str "start creates one UUID-identified intervention from frozen facts and claims its Producer; "
                         "post-start Producer status="
                         (pr-str
                          (-> question-after :evaluations first :producer-catalog
                              :producers first :status)))))
              (finally
                (.countDown release)
                (deref focal-run 10000 ::focal-timeout)
                (swap! focal-gates dissoc gate-id))))
          (finally
            (ownership/release-run! scenario)))))))
