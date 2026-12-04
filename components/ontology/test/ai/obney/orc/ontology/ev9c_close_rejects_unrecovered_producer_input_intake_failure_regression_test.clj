(ns ai.obney.orc.ontology.ev9c-close-rejects-unrecovered-producer-input-intake-failure-regression-test
  "DET-E2E-206 public Grain tracer for Close guard .11. A failure is relevant
   by its output-owning terminal cutoff; only a valid recovery whose distinct
   owning terminal is at or before the focal cutoff settles it for Close."
  (:require [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test
             :as close-success]
            [ai.obney.orc.ontology.ev9c-close-rejects-unresolved-producer-input-intake-regression-test
             :as unresolved]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test
             :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.time Instant OffsetDateTime)
           (java.util UUID)))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.CloseUnanswerableQuestion.11

(def close-event :ontology/competency-question-unanswerable-recorded)
(def attempt-event :ontology/container-extraction-attempt-recorded)
(def failure-event :ontology/producer-input-intake-failure-recorded)
(def recovery-event :ontology/producer-input-intake-recovery-recorded)

(defn author-empty-extraction [{:keys [inputs]}]
  (merge (select-keys inputs
                      [:source-pass-id :container-key
                       :model-spec-revision-id :model-spec])
         {:concept-drafts [] :relationship-drafts []}))

(defn author-oversized-extraction [{:keys [inputs]}]
  (merge (select-keys inputs
                      [:source-pass-id :container-key
                       :model-spec-revision-id :model-spec])
         {:concept-drafts []
          :relationship-drafts [p4/relationship-a]}))

(defn- exactly-one [values]
  (when (= 1 (count values)) (first values)))

(defn- one-matching [pred values]
  (exactly-one (filterv pred values)))

(defn- event-of [events type pred]
  (one-matching #(and (= type (:event/type %)) (pred %)) events))

(defn- event-position [events event]
  (first (keep-indexed #(when (= (:event/id event) (:event/id %2)) %1)
                       events)))

(defn- event-body [event]
  (dissoc event :event/id :event/type :event/timestamp :event/tags))

(defn- uuid-v7? [value]
  (and (instance? UUID value) (= 7 (.version ^UUID value))))

(defn- iso-instant? [value]
  (and (string? value)
       (try (Instant/parse value) true (catch Exception _ false))))

(defn- publish-extraction! [ctx seed kind]
  (let [sheet
        (orc/build-workflow!
         ctx
         (orc/workflow
          (str "ev9c/close-unrecovered-intake/" (name kind) "/" seed)
          (orc/blackboard
           {:source-pass-id :uuid
            :container-key :string
            :model-spec-revision-id :uuid
            :model-spec model/model-spec-contract-schema
            :concept-drafts extract/concept-drafts-schema
            :relationship-drafts extract/relationship-drafts-schema})
          (orc/code "author a valid empty extraction"
            :fn (case kind
                  :oversized
                  "ai.obney.orc.ontology.ev9c-close-rejects-unrecovered-producer-input-intake-failure-regression-test/author-oversized-extraction"
                  :empty
                  "ai.obney.orc.ontology.ev9c-close-rejects-unrecovered-producer-input-intake-failure-regression-test/author-empty-extraction")
            :reads [:source-pass-id :container-key
                    :model-spec-revision-id :model-spec]
            :writes [:source-pass-id :container-key
                     :model-spec-revision-id :model-spec
                     :concept-drafts :relationship-drafts])))]
    (ownership/publish! ctx sheet
                        (str "DET-E2E-206 " (name kind) " extraction " seed))
    sheet))

(defn- execute-recovery!
  [ctx sheet pass model-output run-trace-id trace-id]
  (orc/execute
   ctx sheet
   {:source-pass-id (:pass-id pass)
    :container-key "alpha"
    :model-spec-revision-id (:model-spec-revision model-output)
    :model-spec p4/accepted-model-spec}
   :tick-id trace-id
   :parent-tick-id run-trace-id))

(defn- reconcile-empty! [ctx seed run-id pass-id trace-id]
  (let [attempt-result
        (ontology/reconcile-container-extraction-attempt!
         ctx {:command/id (ownership/stable-uuid [seed :attempt trace-id])
              :pass-id pass-id
              :container-key "alpha"
              :execution-trace-id trace-id})
        attempt
        (one-matching #(= trace-id (:execution-trace-id %))
                      (:extraction-attempts
                       (exactly-one
                        (ontology/get-source-passes
                         ctx run-id))))
        drafts-result
        (when attempt
          (ontology/reconcile-attributed-concept-drafts!
           ctx {:command/id (ownership/stable-uuid [seed :drafts trace-id])
                :attempt-id (:attempt-id attempt)}))]
    {:attempt-result attempt-result
     :attempt attempt
     :drafts-result drafts-result}))

(defn- reconcile-oversized! [ctx seed pass-id trace-id]
  {:result
   (ontology/reconcile-container-extraction-attempt!
    (assoc ctx :ontology/producer-input-evidence-limits
           {:max-occurrence-bytes 1 :max-intake-bytes 1})
    {:command/id (ownership/stable-uuid [seed :failed-attempt trace-id])
     :pass-id pass-id
     :container-key "alpha"
     :execution-trace-id trace-id})})

(defn- run-public-journey! [ctx seed schedule]
  (let [fixture (ownership/publish-fixtures! ctx seed)
        focal-sheet (#'unresolved/publish-focal! ctx seed)
        failure-sheet (publish-extraction! ctx seed :oversized)
        recovery-sheet (publish-extraction! ctx seed :empty)
        ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:command/id (ownership/stable-uuid [seed :ontology])
               :name (str "DET-E2E-206 Close recovery cutoff " seed)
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
               (#'unresolved/run-focal-cycle!
                ctx cycle-input ordinal
                (#'unresolved/current-producer
                 ctx run-id question-id ordinal)))
             (range 3))
            target-producer
            (#'unresolved/current-producer ctx run-id question-id 3)
            failure-trace (ownership/stable-uuid [seed :failed-intake])
            recovery-trace (ownership/stable-uuid [seed :recovery-intake])
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/reconcile-terminal-container-child]))
            failure-execution
            (execute-recovery! ctx failure-sheet pass model-output
                               run-trace-id failure-trace)
            failure-before-focal
            (when (not= :delayed-account schedule)
              (reconcile-oversized! ctx seed (:pass-id pass)
                                    failure-trace))
            recovery-execution-before
            (when (= :recovered-before-focal schedule)
              (execute-recovery! ctx recovery-sheet pass model-output
                                 run-trace-id recovery-trace))
            recovery-before-focal
            (when recovery-execution-before
              (reconcile-empty! ctx seed run-id (:pass-id pass)
                                recovery-trace))
            target-focal
            (#'unresolved/start-focal!
             ctx cycle-input 3 target-producer)
            failure-after-focal
            (when (= :delayed-account schedule)
              (reconcile-oversized! ctx seed (:pass-id pass)
                                    failure-trace))
            failure-account
            (or failure-before-focal failure-after-focal)
            recovery-execution-after
            (when (not= :recovered-before-focal schedule)
              (execute-recovery! ctx recovery-sheet pass model-output
                                 run-trace-id recovery-trace))
            recovery-after-focal
            (when recovery-execution-after
              (reconcile-empty! ctx seed run-id (:pass-id pass)
                                recovery-trace))
            recovery-account
            (or recovery-before-focal recovery-after-focal)
            target-cycle
            (#'unresolved/finish-focal!
             ctx cycle-input 3 target-focal)
            traces (into (mapv :trace-id first-cycles)
                         [(:trace-id target-cycle)
                          failure-trace recovery-trace])
            before (#'unresolved/public-snapshot
                    ctx run-id question-id traces)
            question (:question before)
            latest-evaluation (peek (:evaluations question))
            target-intervention
            (one-matching
             #(= (get-in target-cycle [:intervention :intervention-id])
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
            after (#'unresolved/public-snapshot
                   ctx run-id question-id traces)
            events (:events before)
            failure-row (exactly-one (:intake-failures before))
            recovery-row (exactly-one (:recoveries failure-row))
            failure-fact
            (event-of events failure-event
                      #(= (:intake-failure-id failure-row)
                          (:intake-failure-id %)))
            recovery-fact
            (event-of events recovery-event
                      #(= (:recovery-id recovery-row) (:recovery-id %)))
            failure-terminal
            (event-of events :sheet/tree-tick-completed
                      #(= failure-trace (:tick-id %)))
            recovery-terminal
            (event-of events :sheet/tree-tick-completed
                      #(= recovery-trace (:tick-id %)))
            focal-terminal
            (event-of events :sheet/tree-tick-completed
                      #(= (:trace-id target-cycle) (:tick-id %)))
            failure-attempt
            (event-of events attempt-event
                      #(= failure-trace (:execution-trace-id %)))
            recovery-attempt
            (event-of events attempt-event
                      #(= recovery-trace (:execution-trace-id %)))
            evaluation-fact
            (event-of events :ontology/competency-question-evaluated
                      #(= (:evaluation-id latest-evaluation)
                          (:evaluation-id %)))
            completion-fact
            (event-of events
                      :ontology/competency-question-intervention-completed
                      #(= (:intervention-id target-intervention)
                          (:intervention-id %)))
            prior-event-ids (set (map :event/id events))
            appended-events
            (filterv #(not (contains? prior-event-ids (:event/id %)))
                     (:events after))]
        {:schedule schedule
         :ontology-id ontology-id
         :run-id run-id
         :run-trace-id run-trace-id
         :question-id question-id
         :pass pass
         :first-cycles first-cycles
         :target-cycle target-cycle
         :target-producer target-producer
         :target-intervention target-intervention
         :latest-evaluation latest-evaluation
         :failure-trace failure-trace
         :recovery-trace recovery-trace
         :failure-execution failure-execution
         :recovery-execution
         (or recovery-execution-before recovery-execution-after)
         :failure-account failure-account
         :recovery-account recovery-account
         :failure-row failure-row
         :recovery-row recovery-row
         :failure-fact failure-fact
         :recovery-fact recovery-fact
         :failure-terminal failure-terminal
         :recovery-terminal recovery-terminal
         :focal-terminal focal-terminal
         :failure-attempt failure-attempt
         :recovery-attempt recovery-attempt
         :evaluation-fact evaluation-fact
         :completion-fact completion-fact
         :before before
         :close-result close-result
         :after after
         :prior-event-ids prior-event-ids
         :appended-events appended-events
         :close-events
         (filterv #(and (= close-event (:event/type %))
                        (= run-id (:run-id %)))
                  (:events after))})
      (finally
        (ownership/release-run! scenario)))))

(defn run-scenario! [seed schedule]
  (h/with-async-test-context [ctx]
    (run-public-journey! ctx seed schedule)))

(defn- assert-lawful-pre-close! [journey]
  (is (= :success (get-in journey [:failure-execution :status])))
  (is (= :success (get-in journey [:recovery-execution :status])))
  (is (nil? (::anom/category (get-in journey [:failure-account :result])))
      (pr-str (:failure-account journey)))
  (is (nil? (::anom/category
             (get-in journey [:recovery-account :attempt-result])))
      (pr-str (:recovery-account journey)))
  (is (nil? (::anom/category
             (get-in journey [:recovery-account :drafts-result])))
      (pr-str (:recovery-account journey)))
  (is (= {:outcome :succeeded :drafts-produced 0}
         (select-keys (:failure-attempt journey)
                      [:outcome :drafts-produced])))
  (is (= {:outcome :succeeded :drafts-produced 0}
         (select-keys (:recovery-attempt journey)
                      [:outcome :drafts-produced])))
  (is (= {:run (:run-id journey)
          :pass (get-in journey [:pass :pass-id])
          :intake-kind :extraction-output
          :execution-trace (:failure-trace journey)
          :reason :occurrence-too-large}
         (select-keys (:failure-row journey)
                      [:run :pass :intake-kind :execution-trace :reason])))
  (is (= {:failure (get-in journey [:failure-row :intake-failure-id])
          :run (:run-id journey)
          :pass (get-in journey [:pass :pass-id])
          :recovery-execution (:recovery-trace journey)}
         (select-keys (:recovery-row journey)
                      [:failure :run :pass :recovery-execution])))
  (is (= {:intake-failure-id
          (get-in journey [:failure-row :intake-failure-id])
          :ontology-id (:ontology-id journey)
          :run-id (:run-id journey)
          :pass-id (get-in journey [:pass :pass-id])
          :intake-kind :extraction-output
          :execution-trace-id (:failure-trace journey)
          :reason :occurrence-too-large
          :evidence-digest (get-in journey [:failure-row :evidence-digest])
          :failed-at (get-in journey [:failure-row :failed-at])}
         (event-body (:failure-fact journey))))
  (is (= {:recovery-id (get-in journey [:recovery-row :recovery-id])
          :failure-id (get-in journey [:failure-row :intake-failure-id])
          :ontology-id (:ontology-id journey)
          :run-id (:run-id journey)
          :pass-id (get-in journey [:pass :pass-id])
          :recovery-execution-trace-id (:recovery-trace journey)
          :recovered-at (get-in journey [:recovery-row :recovered-at])}
         (event-body (:recovery-fact journey))))
  (is (every? uuid-v7?
              (map :event/id
                   [(:failure-terminal journey) (:failure-fact journey)
                    (:focal-terminal journey) (:recovery-terminal journey)
                    (:recovery-fact journey) (:evaluation-fact journey)])))
  (is (every? #(instance? OffsetDateTime (:event/timestamp %))
              [(:failure-terminal journey) (:failure-fact journey)
               (:focal-terminal journey) (:recovery-terminal journey)
               (:recovery-fact journey) (:evaluation-fact journey)]))
  (is (iso-instant? (get-in journey [:failure-row :failed-at])))
  (is (iso-instant? (get-in journey [:recovery-row :recovered-at])))
  (is (every?
       #(set/subset?
         #{[:evolution-run (:run-id journey)]
           [:source-pass (get-in journey [:pass :pass-id])]}
         (:event/tags %))
       [(:failure-fact journey) (:recovery-fact journey)]))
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
         (get-in journey [:completion-fact :resulting-evaluation-id])))
  (is (not-any? #(contains?
                  #{(:attempt-id (:failure-attempt journey))
                    (:attempt-id (:recovery-attempt journey))}
                  (:attempt %))
                (get-in journey [:before :concept-drafts])))
  (is (not-any? #(contains?
                  #{(:attempt-id (:failure-attempt journey))
                    (:attempt-id (:recovery-attempt journey))}
                  (:attempt %))
                (get-in journey [:before :relationship-drafts])))
  (is (= (get-in journey [:before :question])
         (get-in journey [:before :replayed-question])
         (one-matching #(= (:question-id journey) (:question-id %))
                       (get-in journey [:before :run :questions])))))

(deftest recovery-must-be-owned-at-or-before-the-focal-cutoff
  (testing "failure relevance and recovery settlement use their owning terminals"
    (let [rejected
          (run-scenario! "ev9c-close-recovery-after-focal"
                         :recovered-after-focal)
          delayed
          (run-scenario! "ev9c-close-delayed-failure-account"
                         :delayed-account)
          control
          (run-scenario! "ev9c-close-recovery-before-focal"
                         :recovered-before-focal)]
      (doseq [journey [rejected delayed control]]
        (assert-lawful-pre-close! journey))

      ;; A: T_failure < failure < F < T_recovery < recovery < E.
      (is (< (event-position (get-in rejected [:before :events])
                             (:failure-terminal rejected))
             (event-position (get-in rejected [:before :events])
                             (:failure-fact rejected))
             (event-position (get-in rejected [:before :events])
                             (:focal-terminal rejected))
             (event-position (get-in rejected [:before :events])
                             (:recovery-terminal rejected))
             (event-position (get-in rejected [:before :events])
                             (:recovery-fact rejected))
             (event-position (get-in rejected [:before :events])
                             (:evaluation-fact rejected))))

      ;; B: T_failure < F < failure < T_recovery < recovery < E. The failure
      ;; remains relevant by T_failure, even though its public account is late.
      (is (< (event-position (get-in delayed [:before :events])
                             (:failure-terminal delayed))
             (event-position (get-in delayed [:before :events])
                             (:focal-terminal delayed))
             (event-position (get-in delayed [:before :events])
                             (:failure-fact delayed))
             (event-position (get-in delayed [:before :events])
                             (:recovery-terminal delayed))
             (event-position (get-in delayed [:before :events])
                             (:recovery-fact delayed))
             (event-position (get-in delayed [:before :events])
                             (:evaluation-fact delayed))))

      ;; C: T_failure < failure < T_recovery < recovery < F < E.
      (is (< (event-position (get-in control [:before :events])
                             (:failure-terminal control))
             (event-position (get-in control [:before :events])
                             (:failure-fact control))
             (event-position (get-in control [:before :events])
                             (:recovery-terminal control))
             (event-position (get-in control [:before :events])
                             (:recovery-fact control))
             (event-position (get-in control [:before :events])
                             (:focal-terminal control))
             (event-position (get-in control [:before :events])
                             (:evaluation-fact control))))

      (doseq [journey [rejected delayed]]
        (is (= ::anom/conflict (::anom/category (:close-result journey)))
            (pr-str (:close-result journey)))
        (is (= "Competency question is not eligible for automatic Close: unrecovered-producer-input-intake-failure"
               (::anom/message (:close-result journey))))
        (is (= (dissoc (:before journey) :events)
               (dissoc (:after journey) :events))
            "rejected Close preserves every public projection")
        (is (= (get-in journey [:before :events])
               (filterv #(contains? (:prior-event-ids journey) (:event/id %))
                        (get-in journey [:after :events])))
            "rejected Close preserves every prior durable fact")
        (is (empty? (filterv #(not= :grain/tx (:event/type %))
                             (:appended-events journey))))
        (is (every? #(set/subset? (:event-ids %)
                                  (:prior-event-ids journey))
                    (filterv #(= :grain/tx (:event/type %))
                             (:appended-events journey))))
        (is (empty? (:close-events journey))))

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
