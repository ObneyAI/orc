(ns ai.obney.orc.ontology.ev9c-close-rejects-question-system-failure-regression-test
  "DET-E2E-204 public tracer for Close guard .8: a durable system failure in
   any Intervention focal subtree blocks automatic Question closure."
  (:require [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test
             :as close-success]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.CloseUnanswerableQuestion.8

(def close-event :ontology/competency-question-unanswerable-recorded)
(def failure-event :ontology/execution-failure-recorded)

(defn finish-focal-work [_]
  {:focal-result :success})

(defn fail-after-producer-completion [_]
  (throw (ex-info "DET-E2E-204 deterministic post-completion system failure"
                  {:kind :question-system-failure})))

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
     :concept-drafts (ontology/get-concept-drafts ctx run-id)
     :draft-quarantines (ontology/get-draft-quarantines ctx run-id)
     :contributions (ontology/get-accepted-draft-contributions ctx run-id)
     :review-cases (ontology/get-review-cases ctx run-id)
     :review-holds (ontology/get-review-holds ctx run-id)
     :review-corrections (ontology/get-review-corrections ctx run-id)
     :reservations (ontology/get-budget-reservations ctx run-id)
     :intake (ontology/get-producer-input-intake-failures ctx run-id)
     :ticks (into {}
                  (map (fn [trace-id]
                         [trace-id (orc/get-tick ctx trace-id)]))
                  trace-ids)}))

(defn- publish-focal! [ctx seed]
  (let [sheet
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ev9c/close-system-failure/focal/" seed)
           (orc/blackboard
            {:evolution-run-id :uuid
             :question-id :uuid
             :producer-id :uuid
             :budget-reservation-id :uuid
             :intervention-id :uuid
             :intervention-started :boolean
             :focal-result :keyword})
           (orc/sequence "start then finish Close-system-failure focal work"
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
                        (str "DET-E2E-204 completed focal fixture " seed))
    sheet))

(defn- publish-failure! [ctx seed]
  (let [sheet
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ev9c/close-system-failure/failure/" seed)
           (orc/blackboard {:source-pass-id :uuid
                            :evolution-stage :keyword})
           (orc/code "fail after every Producer is completed"
             :fn "ai.obney.orc.ontology.ev9c-close-rejects-question-system-failure-regression-test/fail-after-producer-completion"
             :reads [:source-pass-id :evolution-stage]
             :writes [])))]
    (ownership/publish! ctx sheet
                        (str "DET-E2E-204 real failure fixture " seed))
    sheet))

(defn- node-failure [events trace-id]
  (one-matching #(and (= :sheet/node-execution-completed (:event/type %))
                      (= trace-id (:tick-id %))
                      (= :failure (:status %)))
                events))

(defn run-journey! [ctx seed question-owned-failure?]
  (let [fixture (ownership/publish-fixtures! ctx seed)
        ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:command/id (ownership/stable-uuid [seed :ontology])
               :name (str "DET-E2E-204 Close system-failure " seed)
               :scope :custom}))
        run-budget
        (update p5/budget :limits conj
                {:dimension :cq-interventions
                 :amount 4
                 :enforcement :enforced})
        scenario (ownership/start-run! ctx fixture ontology-id seed run-budget)]
    (try
      (ownership/settle-and-evaluate! ctx fixture ontology-id seed scenario)
      (let [run-id (:run-id scenario)
            run-trace-id (get-in scenario [:run :execution-trace-id])
            question-id (get-in scenario [:question :question-id])
            pass-id (:pass-id (exactly-one
                               (ontology/get-source-passes ctx run-id)))
            baseline-question
            (ontology/get-evolution-competency-question ctx run-id question-id)
            question-text (:question baseline-question)
            baseline-evaluation (peek (:evaluations baseline-question))
            baseline-producers
            (vec (get-in baseline-evaluation [:producer-catalog :producers]))
            focal-sheet (publish-focal! ctx seed)
            focal-traces
            (mapv #(ownership/stable-uuid [seed :focal %]) (range 4))
            focal-results
            (mapv
             (fn [producer trace-id]
               (orc/execute ctx focal-sheet
                            {:evolution-run-id run-id
                             :question-id question-id
                             :producer-id (:producer-id producer)}
                            :tick-id trace-id
                            :parent-tick-id run-trace-id))
             baseline-producers focal-traces)
            question-after-starts
            (ontology/get-evolution-competency-question ctx run-id question-id)
            interventions
            (mapv (fn [trace-id]
                    (one-matching #(= trace-id (:execution-trace %))
                                  (:interventions question-after-starts)))
                  focal-traces)
            evaluation-results
            (mapv
             (fn [ordinal trace-id]
               (#'close-success/evaluate-and-reconcile!
                ctx (:evaluation fixture) ontology-id run-id question-id
                question-text trace-id seed ordinal))
             (range 4) focal-traces)
            completion-results
            (mapv
             (fn [ordinal intervention trace-id]
               (ontology/complete-competency-question-intervention!
                (assoc ctx :ontology/intervention-completion-now
                       (constantly
                        (java.time.Instant/parse
                         (format "2048-02-%02dT03:04:05Z" (+ 10 ordinal)))))
                {:command/id (ownership/stable-uuid [seed :complete ordinal])
                 :run-id run-id
                 :question-id question-id
                 :intervention-id (:intervention-id intervention)
                 :execution-trace-id trace-id}))
             (range 4) interventions focal-traces)
            completed-question
            (ontology/get-evolution-competency-question ctx run-id question-id)
            latest-evaluation (peek (:evaluations completed-question))
            target-intervention (peek (:interventions completed-question))
            completion-events
            (filterv #(and
                       (= :ontology/competency-question-intervention-completed
                          (:event/type %))
                       (= run-id (:run-id %)))
                     (h/read-all-events ctx))
            target-completion
            (one-matching #(= (:intervention-id target-intervention)
                              (:intervention-id %))
                          completion-events)
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/reconcile-terminal-container-child]))
            failure-sheet (publish-failure! ctx seed)
            failure-trace (ownership/stable-uuid [seed :system-failure])
            failure-parent (if question-owned-failure?
                             (first focal-traces)
                             run-trace-id)
            failure-result
            (orc/execute ctx failure-sheet
                         {:source-pass-id pass-id
                          :evolution-stage :survey}
                         :tick-id failure-trace
                         :parent-tick-id failure-parent)
            events-after-failure-tick (vec (h/read-all-events ctx))
            failed-node (node-failure events-after-failure-tick failure-trace)
            recorded-failure
            (ontology/record-pre-attempt-execution-failure!
             ctx {:command/id (ownership/stable-uuid [seed :record-failure])
                  :pass-id pass-id
                  :stage :survey
                  :execution-trace-id failure-trace
                  :failed-node-id (:node-id failed-node)})
            all-traces (conj focal-traces failure-trace)
            before (public-snapshot ctx run-id question-id all-traces)
            failure-facts
            (filterv #(and (= failure-event (:event/type %))
                           (= run-id (:run-id %)))
                     (:events before))
            close-command
            {:command/id (ownership/stable-uuid [seed :close])
             :run-id run-id
             :question-id question-id
             :intervention-id (:intervention-id target-intervention)}
            close-result
            (ontology/close-unanswerable-competency-question!
             ctx close-command)
            after (public-snapshot ctx run-id question-id all-traces)
            prior-event-ids (set (map :event/id (:events before)))
            appended-events
            (filterv #(not (contains? prior-event-ids (:event/id %)))
                     (:events after))
            appended-domain-events
            (filterv #(not= :grain/tx (:event/type %)) appended-events)
            late-prior-transactions
            (filterv #(= :grain/tx (:event/type %)) appended-events)
            close-events
            (filterv #(and (= close-event (:event/type %))
                           (= run-id (:run-id %)))
                     (:events after))]
        {:ontology-id ontology-id
         :run-id run-id
         :run-trace-id run-trace-id
         :question-id question-id
         :baseline-producers baseline-producers
         :focal-traces focal-traces
         :focal-results focal-results
         :interventions interventions
         :evaluation-results evaluation-results
         :completion-results completion-results
         :completed-question completed-question
         :latest-evaluation latest-evaluation
         :target-intervention target-intervention
         :target-completion target-completion
         :completion-events completion-events
         :failure-trace failure-trace
         :failure-parent failure-parent
         :failure-result failure-result
         :failed-node failed-node
         :recorded-failure recorded-failure
         :failure-facts failure-facts
         :before before
         :close-result close-result
         :after after
         :prior-event-ids prior-event-ids
         :appended-domain-events appended-domain-events
         :late-prior-transactions late-prior-transactions
         :close-events close-events})
      (finally
        (ownership/release-run! scenario)))))

(deftest question-owned-post-completion-system-failure-blocks-close
  (testing "Question focal failure rejects Close while a run-sibling failure does not"
    (let [rejected
          (h/with-async-test-context [ctx]
            (run-journey! ctx "ev9c-close-question-system-failure" true))
          control
          (h/with-async-test-context [ctx]
            (run-journey! ctx "ev9c-close-unrelated-system-failure" false))]
      (doseq [journey [rejected control]]
        (is (= close-success/expected-v1-producer-rows
               (mapv (juxt :producer-kind #(get-in % [:scope :kind]))
                     (:baseline-producers journey))))
        (is (= 4 (count (set (map :producer-id
                                  (:baseline-producers journey))))))
        (is (every? #(= :success (:status %)) (:focal-results journey))
            (pr-str (:focal-results journey)))
        (is (every? #(and (= :success (get-in % [:execution :status]))
                          (nil? (::anom/category (:reconciled %))))
                    (:evaluation-results journey))
            (pr-str (:evaluation-results journey)))
        (is (every? #(and (nil? (::anom/category %))
                          (= 1 (count (:events %))))
                    (:completion-results journey))
            (pr-str (:completion-results journey)))
        (is (= 4 (count (:completion-events journey))))
        (is (= 4 (count (set (:focal-traces journey)))
                   (count (set (map :intervention-id
                                    (:interventions journey))))))
        (is (= (:focal-traces journey)
               (mapv :execution-trace (:interventions journey))))
        (is (= :running (get-in journey [:before :run :lifecycle])))
        (is (not-any? #(= :claimed (:status %))
                      (get-in journey [:before :question :producers])))
        (is (every? #(= :completed (:status %))
                    (get-in journey
                            [:latest-evaluation :producer-catalog :producers])))
        (is (= 0 (:new-distinct-concepts (:target-intervention journey))))
        (is (= (:baseline-verdict (:target-intervention journey))
               (:resulting-verdict (:target-intervention journey))))
        (is (= (:evaluation-id (:latest-evaluation journey))
               (:resulting-evaluation-id (:target-completion journey))))
        (is (empty? (get-in journey [:before :intake])))
        (is (= :failure (get-in journey [:failure-result :status]))
            (pr-str (:failure-result journey)))
        (is (uuid? (get-in journey [:failed-node :node-id]))
            (pr-str (:failed-node journey)))
        (is (nil? (::anom/category (:recorded-failure journey)))
            (pr-str (:recorded-failure journey)))
        (is (= 1 (count (:failure-facts journey)))
            (pr-str (:failure-facts journey)))
        (is (= (:failure-trace journey)
               (:execution-trace-id (first (:failure-facts journey)))))
        (is (= (:failure-parent journey)
               (:parent-tick-id
                (one-matching #(and (= :sheet/tree-tick-started
                                         (:event/type %))
                                    (= (:failure-trace journey) (:tick-id %)))
                              (get-in journey [:before :events])))))
        (is (= (get-in journey [:before :question])
               (get-in journey [:before :replayed-question])))
        (is (= (get-in journey [:before :question])
               (one-matching #(= (:question-id journey) (:question-id %))
                             (get-in journey [:before :run :questions])))))

      ;; The failure is a strict descendant of a different completed
      ;; Intervention than the one used to request Close. This proves the
      ;; Question-wide guard rather than a current-focal-only interpretation.
      (is (= (first (:focal-traces rejected)) (:failure-parent rejected)))
      (is (not= (:execution-trace (:target-intervention rejected))
                (:failure-parent rejected)))
      (is (= ::anom/conflict (::anom/category (:close-result rejected)))
          (pr-str (:close-result rejected)))
      (is (= "Competency question is not eligible for automatic Close: question-system-failure"
             (::anom/message (:close-result rejected))))
      (is (= (dissoc (:before rejected) :events)
             (dissoc (:after rejected) :events))
          "rejected Close preserves every public projection")
      (is (= (get-in rejected [:before :events])
             (filterv #(contains? (:prior-event-ids rejected) (:event/id %))
                      (get-in rejected [:after :events])))
          "rejected Close preserves every previously observed durable fact")
      (is (empty? (:appended-domain-events rejected))
          (pr-str (:appended-domain-events rejected)))
      (is (every? #(set/subset? (:event-ids %)
                                (:prior-event-ids rejected))
                  (:late-prior-transactions rejected))
          "any late transaction envelope owns only already-observed facts")
      (is (empty? (:close-events rejected)))

      ;; The control retains a real same-run ExecutionFailure but makes it a
      ;; sibling of every focal trace. Attribution alone changes the outcome.
      (is (= (:run-trace-id control) (:failure-parent control)))
      (is (nil? (::anom/category (:close-result control)))
          (pr-str (:close-result control)))
      (is (= 1 (count (:close-events control))))
      (is (= 1 (count (:events (:close-result control)))))
      (is (= (dissoc (first (:close-events control))
                     :event/id :event/timestamp)
             (first (:events (:close-result control))))
          "the returned appendable event equals the landed event modulo store-owned fields")
      (is (= (:intervention-id (:target-intervention control))
             (:intervention-id (first (:close-events control)))))
      (is (= (:evaluation-id (:latest-evaluation control))
             (:resulting-evaluation-id (first (:close-events control)))))
      (is (= [false false false false]
             [(:answerable-by-landed-graph (:close-result control))
              (:answerable-by-landed-graph (first (:close-events control)))
              (get-in control [:after :question
                               :answerable-by-landed-graph])
              (get-in control [:after :replayed-question
                               :answerable-by-landed-graph])]))
      (is (= (dissoc (get-in control [:before :question])
                     :answerable-by-landed-graph)
             (dissoc (get-in control [:after :question])
                     :answerable-by-landed-graph)))
      (is (= (get-in control [:after :question])
             (get-in control [:after :replayed-question])
             (one-matching #(= (:question-id control) (:question-id %))
                           (get-in control [:after :run :questions])))))))
