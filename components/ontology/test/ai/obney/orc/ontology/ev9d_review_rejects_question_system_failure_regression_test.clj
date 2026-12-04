(ns ai.obney.orc.ontology.ev9d-review-rejects-question-system-failure-regression-test
  "DET-E2E-211 public Grain tracer for Review failure .3: a Question-owned
   system failure can never be converted into an unanswerable decision."
  (:require [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test
             :as close-success]
            [ai.obney.orc.ontology.ev9c-close-rejects-question-system-failure-regression-test]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.RecordCompetencyQuestionUnanswerableReviewDecision.3

(def review-event
  :ontology/competency-question-unanswerable-review-decision-recorded)

(def failure-event :ontology/execution-failure-recorded)

(defn- exactly-one [values]
  (when (= 1 (count values)) (first values)))

(defn- one-matching [pred values]
  (exactly-one (filterv pred values)))

(defn- replay-question [events run-id question-id]
  (one-matching #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events)
                     run-id)))

(defn- public-snapshot [ctx run-id question-id trace-ids]
  (let [events (vec (h/read-all-events ctx))]
    {:events events
     :run (ontology/get-evolver-run ctx run-id)
     :questions (ontology/get-evolution-competency-questions ctx run-id)
     :question (ontology/get-evolution-competency-question
                ctx run-id question-id)
     :replayed-question (replay-question events run-id question-id)
     :source-passes (ontology/get-source-passes ctx run-id)
     :reservations (ontology/get-budget-reservations ctx run-id)
     :contributions (ontology/get-accepted-draft-contributions ctx run-id)
     :intake-failures (ontology/get-producer-input-intake-failures ctx run-id)
     :ticks (into {}
                  (map (fn [trace-id]
                         [trace-id (orc/get-tick ctx trace-id)]))
                  trace-ids)}))

(defn- publish-completed-focal! [ctx seed]
  (let [sheet
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ev9d/review-system-failure/focal/" seed)
           (orc/blackboard
            {:evolution-run-id :uuid
             :question-id :uuid
             :producer-id :uuid
             :budget-reservation-id :uuid
             :intervention-id :uuid
             :intervention-started :boolean
             :focal-result :keyword})
           (orc/sequence "start then finish one Review-system-failure focal"
             (orc/code "reserve and start intervention"
               :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
               :reads [:evolution-run-id :question-id :producer-id]
               :writes [:budget-reservation-id :intervention-id
                        :intervention-started])
             (orc/code "finish focal work without graph growth"
               :fn "ai.obney.orc.ontology.ev9c-close-rejects-question-system-failure-regression-test/finish-focal-work"
               :reads [:intervention-started]
               :writes [:focal-result]))))]
    (ownership/publish! ctx sheet
                        (str "DET-E2E-211 completed focal " seed))
    sheet))

(defn- publish-failure! [ctx seed]
  (let [sheet
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ev9d/review-system-failure/failure/" seed)
           (orc/blackboard {:source-pass-id :uuid
                            :evolution-stage :keyword})
           (orc/code "fail after Intervention completion"
             :fn "ai.obney.orc.ontology.ev9c-close-rejects-question-system-failure-regression-test/fail-after-producer-completion"
             :reads [:source-pass-id :evolution-stage]
             :writes [])))]
    (ownership/publish! ctx sheet (str "DET-E2E-211 real failure " seed))
    sheet))

(defn- node-failure [events trace-id]
  (one-matching #(and (= :sheet/node-execution-completed (:event/type %))
                      (= trace-id (:tick-id %))
                      (= :failure (:status %)))
                events))

(defn- run-journey! [ctx seed question-owned-failure?]
  (let [fixture (ownership/publish-fixtures! ctx seed)
        ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:command/id (ownership/stable-uuid [seed :ontology])
               :name (str "DET-E2E-211 Question Review " seed)
               :scope :custom}))
        run-budget
        (update p5/budget :limits conj
                {:dimension :cq-interventions
                 :amount 1
                 :enforcement :enforced})
        scenario (ownership/start-run! ctx fixture ontology-id seed run-budget)]
    (try
      (ownership/settle-and-evaluate! ctx fixture ontology-id seed scenario)
      (let [run-id (:run-id scenario)
            run-trace-id (get-in scenario [:run :execution-trace-id])
            question-id (get-in scenario [:question :question-id])
            pass-id (:pass-id (exactly-one
                               (ontology/get-source-passes ctx run-id)))
            question-baseline
            (ontology/get-evolution-competency-question ctx run-id question-id)
            question-text (:question question-baseline)
            producer
            (first (get-in (peek (:evaluations question-baseline))
                           [:producer-catalog :producers]))
            focal-sheet (publish-completed-focal! ctx seed)
            focal-trace (ownership/stable-uuid [seed :focal])
            focal-result
            (orc/execute ctx focal-sheet
                         {:evolution-run-id run-id
                          :question-id question-id
                          :producer-id (:producer-id producer)}
                         :tick-id focal-trace
                         :parent-tick-id run-trace-id)
            question-after-start
            (ontology/get-evolution-competency-question ctx run-id question-id)
            intervention
            (one-matching #(= focal-trace (:execution-trace %))
                          (:interventions question-after-start))
            evaluation-result
            (#'close-success/evaluate-and-reconcile!
             ctx (:evaluation fixture) ontology-id run-id question-id
             question-text focal-trace seed 0)
            completion-result
            (ontology/complete-competency-question-intervention!
             (assoc ctx :ontology/intervention-completion-now
                    (constantly
                     (java.time.Instant/parse "2049-03-04T05:06:07Z")))
             {:command/id (ownership/stable-uuid [seed :complete])
              :run-id run-id
              :question-id question-id
              :intervention-id (:intervention-id intervention)
              :execution-trace-id focal-trace})
            completed-question
            (ontology/get-evolution-competency-question ctx run-id question-id)
            completed-intervention
            (one-matching #(= (:intervention-id intervention)
                              (:intervention-id %))
                          (:interventions completed-question))
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/reconcile-terminal-container-child]))
            failure-sheet (publish-failure! ctx seed)
            failure-trace (ownership/stable-uuid [seed :system-failure])
            failure-parent (if question-owned-failure?
                             focal-trace
                             run-trace-id)
            failure-result
            (orc/execute ctx failure-sheet
                         {:source-pass-id pass-id
                          :evolution-stage :survey}
                         :tick-id failure-trace
                         :parent-tick-id failure-parent)
            events-after-failure (vec (h/read-all-events ctx))
            failed-node (node-failure events-after-failure failure-trace)
            recorded-failure
            (ontology/record-pre-attempt-execution-failure!
             ctx {:command/id (ownership/stable-uuid [seed :record-failure])
                  :pass-id pass-id
                  :stage :survey
                  :execution-trace-id failure-trace
                  :failed-node-id (:node-id failed-node)})
            failure-fact
            (one-matching #(and (= failure-event (:event/type %))
                                (= failure-trace (:execution-trace-id %)))
                          (h/read-all-events ctx))
            traces [focal-trace failure-trace]
            before (public-snapshot ctx run-id question-id traces)
            reviewer-id (ownership/stable-uuid [seed :reviewer])
            decision-id (ownership/stable-uuid [seed :decision])
            decided-at "2049-03-05T06:07:08Z"
            reason "The durable evidence cannot answer this Question."
            authorization-requests (atom [])
            review-ctx
            (assoc ctx
                   :reviewer-id reviewer-id
                   :ontology-review-authorized?
                   (fn [request]
                     (swap! authorization-requests conj request)
                     (= {:tenant-id (:tenant-id ctx)
                         :reviewer-id reviewer-id
                         :ontology-id ontology-id
                         :run-id run-id
                         :question-id question-id
                         :action
                         :ontology/declare-competency-question-unanswerable}
                        request))
                   :ontology/question-review-now (constantly decided-at))
            review-result
            (ontology/declare-competency-question-unanswerable!
             review-ctx
             {:command/id decision-id
              :run-id run-id
              :question-id question-id
              :reason reason})
            after (public-snapshot ctx run-id question-id traces)
            prior-event-ids (set (map :event/id (:events before)))
            appended-events
            (filterv #(not (contains? prior-event-ids (:event/id %)))
                     (:events after))
            appended-domain-events
            (filterv #(not= :grain/tx (:event/type %)) appended-events)
            appended-transactions
            (filterv #(= :grain/tx (:event/type %)) appended-events)
            review-events
            (filterv #(and (= review-event (:event/type %))
                           (= decision-id (:decision-id %)))
                     (:events after))]
        {:tenant-id (:tenant-id ctx)
         :ontology-id ontology-id
         :run-id run-id
         :run-trace-id run-trace-id
         :question-id question-id
         :producer producer
         :focal-trace focal-trace
         :focal-result focal-result
         :intervention completed-intervention
         :evaluation-result evaluation-result
         :completion-result completion-result
         :failure-trace failure-trace
         :failure-parent failure-parent
         :failure-result failure-result
         :failed-node failed-node
         :recorded-failure recorded-failure
         :failure-fact failure-fact
         :reviewer-id reviewer-id
         :decision-id decision-id
         :decided-at decided-at
         :reason reason
         :authorization-requests @authorization-requests
         :before before
         :review-result review-result
         :after after
         :prior-event-ids prior-event-ids
         :appended-events appended-events
         :appended-domain-events appended-domain-events
         :appended-transactions appended-transactions
         :review-events review-events})
      (finally
        (ownership/release-run! scenario)))))

(deftest question-owned-system-failure-blocks-review-but-run-sibling-does-not
  (testing "only exact Question-owned Intervention lineage blocks Review"
    (let [rejected
          (h/with-async-test-context [ctx]
            (run-journey! ctx "ev9d-review-question-system-failure" true))
          control
          (h/with-async-test-context [ctx]
            (run-journey! ctx "ev9d-review-run-sibling-failure" false))]
      (doseq [journey [rejected control]]
        (is (= :success (get-in journey [:focal-result :status]))
            (pr-str (:focal-result journey)))
        (is (= :success (get-in journey [:evaluation-result :execution :status]))
            (pr-str (:evaluation-result journey)))
        (is (nil? (::anom/category
                   (get-in journey [:evaluation-result :reconciled])))
            (pr-str (:evaluation-result journey)))
        (is (nil? (::anom/category (:completion-result journey)))
            (pr-str (:completion-result journey)))
        (is (= 1 (count (:events (:completion-result journey)))))
        (is (= :failure (get-in journey [:failure-result :status]))
            (pr-str (:failure-result journey)))
        (is (uuid? (get-in journey [:failed-node :node-id])))
        (is (nil? (::anom/category (:recorded-failure journey)))
            (pr-str (:recorded-failure journey)))
        (is (uuid? (get-in journey [:failure-fact :failure-id])))
        (is (= (dissoc (:failure-fact journey) :event/id :event/timestamp)
               (first (:events (:recorded-failure journey))))
            "the returned appendable failure is the exact landed EV-7 fact")
        (is (= {:run-id (:run-id journey)
                :pass-id (get-in journey [:failure-fact :pass-id])
                :stage :survey
                :execution-trace-id (:failure-trace journey)
                :failed-node-id (get-in journey [:failed-node :node-id])}
               (select-keys (:failure-fact journey)
                            [:run-id :pass-id :stage :execution-trace-id
                             :failed-node-id])))
        (is (= (:run-id journey)
               (get-in journey [:before :question :run])))
        (is (= (:question-id journey)
               (get-in journey [:before :question :question-id])))
        (is (= (:focal-trace journey)
               (get-in journey [:intervention :execution-trace])))
        (is (some? (get-in journey [:intervention :completed-at])))
        (is (not-any? #(= :claimed (:status %))
                      (get-in journey [:before :question :producers])))
        (is (= {:available 3 :completed 1}
               (frequencies
                (map :status
                     (-> journey :before :question :evaluations peek
                         :producer-catalog :producers))))
            "Review permits open Producer evidence; it does not require exhaustion")
        (is (nil? (get-in journey
                          [:before :question :answerable-by-landed-graph])))
        (is (empty? (get-in journey [:before :question :review-decisions])))
        (is (= (get-in journey [:before :question])
               (get-in journey [:before :replayed-question])))
        (is (= (get-in journey [:before :question])
               (one-matching #(= (:question-id journey) (:question-id %))
                             (get-in journey [:before :run :questions]))))
        (is (= [{:tenant-id (:tenant-id journey)
                 :reviewer-id (:reviewer-id journey)
                 :ontology-id (:ontology-id journey)
                 :run-id (:run-id journey)
                 :question-id (:question-id journey)
                 :action
                 :ontology/declare-competency-question-unanswerable}]
               (:authorization-requests journey))
            "each trusted Review capability is called exactly once"))

      ;; Both journeys have one real failure and one real Intervention. Only
      ;; their raw parent edge changes, so an empty/no-focal ambiguity cannot
      ;; account for the rejection.
      (is (= (:focal-trace rejected) (:failure-parent rejected)))
      (is (= (:run-trace-id control) (:failure-parent control)))
      (doseq [journey [rejected control]]
        (is (= 1
               (count
                (filter #(and (= failure-event (:event/type %))
                              (= (:run-id journey) (:run-id %)))
                        (get-in journey [:before :events])))))
        (is (= (:failure-parent journey)
               (:parent-tick-id
                (one-matching
                 #(and (= :sheet/tree-tick-started (:event/type %))
                       (= (:failure-trace journey) (:tick-id %)))
                 (get-in journey [:before :events]))))))

      (is (= ::anom/conflict (::anom/category (:review-result rejected)))
          (pr-str (:review-result rejected)))
      (is (= "Competency Question has attributed system failure evidence"
             (::anom/message (:review-result rejected))))
      (is (= (dissoc (:before rejected) :events)
             (dissoc (:after rejected) :events))
          "rejected Review preserves every public projection")
      (is (= (get-in rejected [:before :events])
             (filterv #(contains? (:prior-event-ids rejected) (:event/id %))
                      (get-in rejected [:after :events])))
          "rejected Review preserves every previously observed durable fact")
      (is (empty? (:appended-domain-events rejected)))
      (is (every? #(set/subset? (:event-ids %)
                                (:prior-event-ids rejected))
                  (:appended-transactions rejected))
          "late envelopes own no new domain fact")
      (is (empty? (:review-events rejected)))

      (is (nil? (::anom/category (:review-result control)))
          (pr-str (:review-result control)))
      (is (= 1 (count (:review-events control))))
      (is (= [review-event]
             (mapv :event/type (:appended-domain-events control))))
      (let [event (exactly-one (:review-events control))]
        (is (= {:decision-id (:decision-id control)
                :run-id (:run-id control)
                :ontology-id (:ontology-id control)
                :question-id (:question-id control)
                :reviewer (:reviewer-id control)
                :decision :unanswerable
                :reason (:reason control)
                :decided-at (:decided-at control)
                :answerable-by-landed-graph false}
               (select-keys event
                            [:decision-id :run-id :ontology-id :question-id
                             :reviewer :decision :reason :decided-at
                             :answerable-by-landed-graph])))
        (is (= (dissoc event :event/id :event/timestamp)
               (first (:events (:review-result control)))))
        (is (= 1
               (count
                (filter #(= #{(:event/id event)} (:event-ids %))
                        (:appended-transactions control))))
            "exactly one Grain envelope owns the Review fact")
        (is (every? #(contains? (:event/tags event) %)
                    [[:ontology (:ontology-id control)]
                     [:evolution-run (:run-id control)]
                     [:competency-question (:question-id control)]
                     [:competency-question-review-decision
                      (:decision-id control)]
                     [:ontology-reviewer (:reviewer-id control)]
                     [:command (:decision-id control)]])))
      (is (= [false false false false]
             [(:answerable-by-landed-graph (:review-result control))
              (get-in control [:after :question
                               :answerable-by-landed-graph])
              (get-in control [:after :replayed-question
                               :answerable-by-landed-graph])
              (:answerable-by-landed-graph
               (one-matching #(= (:question-id control) (:question-id %))
                             (get-in control [:after :run :questions])))]))
      (is (= (dissoc (get-in control [:before :question])
                     :review-decisions :answerable-by-landed-graph)
             (dissoc (get-in control [:after :question])
                     :review-decisions :answerable-by-landed-graph)
             (dissoc (get-in control [:after :replayed-question])
                     :review-decisions :answerable-by-landed-graph)))
      (is (= (dissoc (get-in control [:before :run]) :questions)
             (dissoc (get-in control [:after :run]) :questions)))
      (is (= (select-keys (:before control)
                          [:source-passes :reservations :contributions
                           :intake-failures :ticks])
             (select-keys (:after control)
                          [:source-passes :reservations :contributions
                           :intake-failures :ticks]))))))
