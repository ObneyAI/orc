(ns ai.obney.orc.ontology.ev9c-close-rejects-unresolved-producer-input-intake-regression-test
  "DET-E2E-205 public tracer for Close guard .10: Producer-input work which
   was terminal but unreconciled at the Intervention focal cutoff blocks Close
   even when that exact empty intake is lawfully reconciled before the later
   causal Evaluation."
  (:require [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test
             :as close-success]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test
             :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.CloseUnanswerableQuestion.10

(def close-event :ontology/competency-question-unanswerable-recorded)
(def attempt-event :ontology/container-extraction-attempt-recorded)
(def intake-failure-event :ontology/producer-input-intake-failure-recorded)
(def intake-recovery-event :ontology/producer-input-intake-recovery-recorded)

(defn finish-focal-work [_]
  {:focal-result :success})

(defn author-empty-extraction [{:keys [inputs]}]
  (merge (select-keys inputs
                      [:source-pass-id :container-key
                       :model-spec-revision-id :model-spec])
         {:concept-drafts []
          :relationship-drafts []}))

(defn- exactly-one [values]
  (when (= 1 (count values)) (first values)))

(defn- one-matching [pred values]
  (exactly-one (filterv pred values)))

(defn- event-of [events type pred]
  (one-matching #(and (= type (:event/type %)) (pred %)) events))

(defn- event-position [events event]
  (first (keep-indexed #(when (= (:event/id event) (:event/id %2)) %1)
                       events)))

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
     :relationship-drafts
     (ontology/get-attributed-relationship-drafts ctx run-id)
     :contributions (ontology/get-accepted-draft-contributions ctx run-id)
     :intake-failures
     (ontology/get-producer-input-intake-failures ctx run-id)
     :reservations (ontology/get-budget-reservations ctx run-id)
     :ticks (into {}
                  (map (fn [trace-id]
                         [trace-id (orc/get-tick ctx trace-id)]))
                  trace-ids)}))

(defn- publish-focal! [ctx seed]
  (let [sheet
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ev9c/close-unresolved-intake/focal/" seed)
           (orc/blackboard
            {:evolution-run-id :uuid
             :question-id :uuid
             :producer-id :uuid
             :budget-reservation-id :uuid
             :intervention-id :uuid
             :intervention-started :boolean
             :focal-result :keyword})
           (orc/sequence "start then finish unresolved-intake focal work"
             (orc/code "reserve and start intervention"
               :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
               :reads [:evolution-run-id :question-id :producer-id]
               :writes [:budget-reservation-id :intervention-id
                        :intervention-started])
             (orc/code "finish focal work without graph growth"
               :fn "ai.obney.orc.ontology.ev9c-close-rejects-unresolved-producer-input-intake-regression-test/finish-focal-work"
               :reads [:intervention-started]
               :writes [:focal-result]))))]
    (ownership/publish! ctx sheet
                        (str "DET-E2E-205 focal fixture " seed))
    sheet))

(defn- publish-empty-extraction! [ctx seed]
  (ownership/code-sheet!
   ctx (str "ev9c/close-unresolved-intake/extraction/" seed)
   "ai.obney.orc.ontology.ev9c-close-rejects-unresolved-producer-input-intake-regression-test/author-empty-extraction"
   {:source-pass-id :uuid
    :container-key :string
    :model-spec-revision-id :uuid
    :model-spec model/model-spec-contract-schema
    :concept-drafts extract/concept-drafts-schema
    :relationship-drafts extract/relationship-drafts-schema}
   [:source-pass-id :container-key :model-spec-revision-id :model-spec]
   [:source-pass-id :container-key :model-spec-revision-id :model-spec
    :concept-drafts :relationship-drafts]))

(defn- current-producer [ctx run-id question-id ordinal]
  (let [question
        (ontology/get-evolution-competency-question ctx run-id question-id)
        [expected-kind expected-scope-kind]
        (nth close-success/expected-v1-producer-rows ordinal)]
    (one-matching
     #(and (= expected-kind (:producer-kind %))
           (= expected-scope-kind (get-in % [:scope :kind])))
     (get-in question
             [:evaluations (dec (count (:evaluations question)))
              :producer-catalog :producers]))))

(defn- start-focal!
  [ctx {:keys [focal-sheet run-id run-trace-id question-id seed]}
   ordinal producer]
  (let [trace-id (ownership/stable-uuid [seed :focal ordinal])
        focal-result
        (orc/execute ctx focal-sheet
                     {:evolution-run-id run-id
                      :question-id question-id
                      :producer-id (:producer-id producer)}
                     :tick-id trace-id
                     :parent-tick-id run-trace-id)
        intervention
        (one-matching #(= trace-id (:execution-trace %))
                      (:interventions
                       (ontology/get-evolution-competency-question
                        ctx run-id question-id)))]
    {:trace-id trace-id
     :producer producer
     :focal-result focal-result
     :intervention intervention}))

(defn- finish-focal!
  [ctx {:keys [evaluation-sheet ontology-id run-id question-id question-text seed]}
   ordinal {:keys [trace-id intervention] :as focal}]
  (let [evaluation-result
        (#'close-success/evaluate-and-reconcile!
         ctx evaluation-sheet ontology-id run-id question-id
         question-text trace-id seed ordinal)
        completion-result
        (ontology/complete-competency-question-intervention!
         (assoc ctx :ontology/intervention-completion-now
                (constantly
                 (java.time.Instant/parse
                  (format "2050-03-%02dT04:05:06Z" (+ 10 ordinal)))))
         {:command/id (ownership/stable-uuid [seed :complete ordinal])
          :run-id run-id
          :question-id question-id
          :intervention-id (:intervention-id intervention)
          :execution-trace-id trace-id})]
    (assoc focal
           :evaluation-result evaluation-result
           :completion-result completion-result)))

(defn- run-focal-cycle! [ctx cycle-input ordinal producer]
  (finish-focal! ctx cycle-input ordinal
                 (start-focal! ctx cycle-input ordinal producer)))

(defn- reconcile-empty-extraction!
  [ctx seed run-id pass-id trace-id]
  (let [attempt-result
        (ontology/reconcile-container-extraction-attempt!
         ctx {:command/id (ownership/stable-uuid [seed :empty-attempt])
              :pass-id pass-id
              :container-key "alpha"
              :execution-trace-id trace-id})
        attempt
        (one-matching #(= trace-id (:execution-trace-id %))
                      (:extraction-attempts
                       (exactly-one (ontology/get-source-passes ctx run-id))))
        drafts-result
        (when attempt
          (ontology/reconcile-attributed-concept-drafts!
           ctx {:command/id (ownership/stable-uuid [seed :empty-drafts])
                :attempt-id (:attempt-id attempt)}))]
    {:attempt-result attempt-result
     :attempt attempt
     :drafts-result drafts-result}))

(defn run-journey! [ctx seed unresolved-at-focal?]
  (let [fixture (ownership/publish-fixtures! ctx seed)
        focal-sheet (publish-focal! ctx seed)
        empty-extraction-sheet (publish-empty-extraction! ctx seed)
        ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:command/id (ownership/stable-uuid [seed :ontology])
               :name (str "DET-E2E-205 Close unresolved intake " seed)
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
            question-text (get-in scenario [:question :question])
            pass (exactly-one (ontology/get-source-passes ctx run-id))
            model-output
            (exactly-one (ontology/get-attributed-model-outputs ctx run-id))
            cycle-input
            {:focal-sheet focal-sheet
             :evaluation-sheet (:evaluation fixture)
             :ontology-id ontology-id
             :run-id run-id
             :run-trace-id run-trace-id
             :question-id question-id
             :question-text question-text
             :seed seed}
            first-cycles
            (mapv
             (fn [ordinal]
               (run-focal-cycle!
                ctx cycle-input ordinal
                (current-producer ctx run-id question-id ordinal)))
             (range 3))
            target-producer
            (current-producer ctx run-id question-id 3)
            intake-trace (ownership/stable-uuid [seed :empty-intake])
            _
            (tp/stop
             (get-in ctx [:processors
                          :ontology/reconcile-terminal-container-child]))
            intake-execution
            (orc/execute
             ctx empty-extraction-sheet
             {:source-pass-id (:pass-id pass)
              :container-key "alpha"
              :model-spec-revision-id (:model-spec-revision model-output)
              :model-spec p4/accepted-model-spec}
             :tick-id intake-trace
             :parent-tick-id run-trace-id)
            pre-focal-reconciliation
            (when-not unresolved-at-focal?
              (reconcile-empty-extraction!
               ctx seed run-id (:pass-id pass) intake-trace))
            target-focal
            (start-focal! ctx cycle-input 3 target-producer)
            post-focal-reconciliation
            (when unresolved-at-focal?
              (reconcile-empty-extraction!
               ctx seed run-id (:pass-id pass) intake-trace))
            reconciliation
            (or pre-focal-reconciliation post-focal-reconciliation)
            target-cycle
            (finish-focal! ctx cycle-input 3 target-focal)
            traces (conj (mapv :trace-id first-cycles)
                         (:trace-id target-cycle) intake-trace)
            before (public-snapshot ctx run-id question-id traces)
            question (:question before)
            latest-evaluation (peek (:evaluations question))
            target-intervention
            (one-matching
             #(= (:intervention-id (:intervention target-cycle))
                 (:intervention-id %))
             (:interventions question))
            close-command
            {:command/id (ownership/stable-uuid [seed :close])
             :run-id run-id
             :question-id question-id
             :intervention-id (:intervention-id target-intervention)}
            close-result
            (ontology/close-unanswerable-competency-question!
             ctx close-command)
            after (public-snapshot ctx run-id question-id traces)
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
                     (:events after))
            intake-terminal
            (event-of (:events before) :sheet/tree-tick-completed
                      #(= intake-trace (:tick-id %)))
            focal-terminal
            (event-of (:events before) :sheet/tree-tick-completed
                      #(= (:trace-id target-cycle) (:tick-id %)))
            attempt-fact
            (event-of (:events before) attempt-event
                      #(= (get-in reconciliation [:attempt :attempt-id])
                          (:attempt-id %)))
            evaluation-fact
            (event-of (:events before)
                      :ontology/competency-question-evaluated
                      #(= (:evaluation-id latest-evaluation)
                          (:evaluation-id %)))
            completion-fact
            (event-of (:events before)
                      :ontology/competency-question-intervention-completed
                      #(= (:intervention-id target-intervention)
                          (:intervention-id %)))]
        {:ontology-id ontology-id
         :run-id run-id
         :run-trace-id run-trace-id
         :question-id question-id
         :pass pass
         :first-cycles first-cycles
         :target-producer target-producer
         :target-cycle target-cycle
         :target-intervention target-intervention
         :latest-evaluation latest-evaluation
         :intake-trace intake-trace
         :intake-execution intake-execution
         :reconciliation reconciliation
         :intake-terminal intake-terminal
         :focal-terminal focal-terminal
         :attempt-fact attempt-fact
         :evaluation-fact evaluation-fact
         :completion-fact completion-fact
         :before before
         :close-result close-result
         :after after
         :prior-event-ids prior-event-ids
         :appended-domain-events appended-domain-events
         :late-prior-transactions late-prior-transactions
         :close-events close-events})
      (finally
        (ownership/release-run! scenario)))))

(deftest unresolved-intake-at-focal-cutoff-blocks-close
  (testing "reconciliation after versus before the focal cutoff isolates Close .10"
    (let [rejected
          (h/with-async-test-context [ctx]
            (run-journey! ctx "ev9c-close-unresolved-intake" true))
          control
          (h/with-async-test-context [ctx]
            (run-journey! ctx "ev9c-close-settled-intake" false))]
      (doseq [journey [rejected control]]
        (is (= :success (get-in journey [:intake-execution :status]))
            (pr-str (:intake-execution journey)))
        (is (nil? (::anom/category
                   (get-in journey [:reconciliation :attempt-result])))
            (pr-str (:reconciliation journey)))
        (is (nil? (::anom/category
                   (get-in journey [:reconciliation :drafts-result])))
            (pr-str (:reconciliation journey)))
        (is (= {:outcome :succeeded :drafts-produced 0}
               (select-keys (get-in journey [:reconciliation :attempt])
                            [:outcome :drafts-produced])))
        (is (= (:run-id journey)
               (get-in journey [:reconciliation :attempt :run-id])))
        (is (= (:pass-id (:pass journey))
               (get-in journey [:reconciliation :attempt :pass-id])))
        (is (= "alpha"
               (get-in journey [:reconciliation :attempt :container-key])))
        (is (= (:intake-trace journey)
               (get-in journey
                       [:reconciliation :attempt :execution-trace-id])))
        (is (= :completed
               (get-in journey [:before :ticks (:intake-trace journey)
                                :status])))
        (is (every? #(and (= :success (get-in % [:focal-result :status]))
                          (nil? (::anom/category (:evaluation-result %)))
                          (nil? (::anom/category (:completion-result %))))
                    (conj (:first-cycles journey) (:target-cycle journey)))
            (pr-str (conj (:first-cycles journey) (:target-cycle journey))))
        (is (= 5 (count (get-in journey [:before :question :evaluations]))))
        (is (= 4 (count (get-in journey [:before :question :interventions]))))
        (is (= 4 (count (set (map :producer-kind
                                  (get-in journey
                                          [:latest-evaluation :producer-catalog
                                           :producers]))))))
        (is (every? #(= :completed (:status %))
                    (get-in journey
                            [:latest-evaluation :producer-catalog :producers])))
        (is (not-any? #(= :claimed (:status %))
                      (get-in journey [:before :question :producers])))
        (is (= 0 (:new-distinct-concepts (:target-intervention journey))))
        (is (= (:baseline-verdict (:target-intervention journey))
               (:resulting-verdict (:target-intervention journey))))
        (is (= (:evaluation-id (:latest-evaluation journey))
               (get-in journey
                       [:completion-fact :resulting-evaluation-id])))
        (is (= (:trace-id (:target-cycle journey))
               (:execution-trace (:target-intervention journey))))
        (is (= (:run-id journey) (:run (:target-intervention journey))))
        (is (= (:question-id journey)
               (:question (:target-intervention journey))))
        (is (empty? (get-in journey [:before :intake-failures]))
            "this is unresolved successful intake, not an unrecovered failure")
        (is (not-any? #(contains? #{intake-failure-event intake-recovery-event}
                                  (:event/type %))
                      (get-in journey [:before :events])))
        (is (= (get-in journey [:before :question])
               (get-in journey [:before :replayed-question])
               (one-matching #(= (:question-id journey) (:question-id %))
                             (get-in journey [:before :run :questions])))))

      ;; Both cases have the same valid empty intake and resulting Evaluation.
      ;; Only the attempt's public reconciliation crosses the target focal
      ;; terminal in the rejected journey.
      (is (< (event-position (get-in rejected [:before :events])
                             (:intake-terminal rejected))
             (event-position (get-in rejected [:before :events])
                             (:focal-terminal rejected))
             (event-position (get-in rejected [:before :events])
                             (:attempt-fact rejected))
             (event-position (get-in rejected [:before :events])
                             (:evaluation-fact rejected))))
      (is (< (event-position (get-in control [:before :events])
                             (:intake-terminal control))
             (event-position (get-in control [:before :events])
                             (:attempt-fact control))
             (event-position (get-in control [:before :events])
                             (:focal-terminal control))
             (event-position (get-in control [:before :events])
                             (:evaluation-fact control))))
      (is (= (select-keys (get-in rejected [:reconciliation :attempt])
                          [:outcome :drafts-produced :container-key])
             (select-keys (get-in control [:reconciliation :attempt])
                          [:outcome :drafts-produced :container-key])))

      (is (= ::anom/conflict (::anom/category (:close-result rejected)))
          (pr-str (:close-result rejected)))
      (is (= "Competency question is not eligible for automatic Close: unresolved-producer-input-intake"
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
                  (:late-prior-transactions rejected)))
      (is (empty? (:close-events rejected)))

      (is (nil? (::anom/category (:close-result control)))
          (pr-str (:close-result control)))
      (is (= 1 (count (:close-events control))))
      (is (= 1 (count (:events (:close-result control)))))
      (is (= [false false false false]
             [(:answerable-by-landed-graph (:close-result control))
              (:answerable-by-landed-graph (first (:close-events control)))
              (get-in control [:after :question :answerable-by-landed-graph])
              (get-in control
                      [:after :replayed-question :answerable-by-landed-graph])]))
      (is (= (dissoc (get-in control [:before :question])
                     :answerable-by-landed-graph)
             (dissoc (get-in control [:after :question])
                     :answerable-by-landed-graph)))
      (is (= (get-in control [:after :question])
             (get-in control [:after :replayed-question])
             (one-matching #(= (:question-id control) (:question-id %))
                           (get-in control [:after :run :questions])))))))
