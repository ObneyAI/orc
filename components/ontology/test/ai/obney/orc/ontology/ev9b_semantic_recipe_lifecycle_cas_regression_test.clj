(ns ai.obney.orc.ontology.ev9b-semantic-recipe-lifecycle-cas-regression-test
  "DET-E2E-194 safeguard: completion is a lifecycle compare-and-set.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-complete-success-regression-test
             :as complete]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test
             :as start]
            [ai.obney.orc.ontology.ev9c-record-competency-question-producer-failure-success-regression-test
             :as failure]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.util.concurrent CountDownLatch TimeUnit)))

;; Final lifecycle safeguard inside the still-open obligation:
;; - rule-success.CompleteCompetencyQuestionIntervention

(def semantic-recipe-version "semantic-recipe-v1")
(def completed-at "2041-05-10T11:12:13Z")

(def semantic-recipe-body-keys
  #{:version :run-id :question-id :evidence-gap :producer-kind :behavior-id
    :behavior-version :scope :input-references :referenced-inputs})

(defn- semantic-recipe-body [producer]
  {:version semantic-recipe-version
   :run-id (:run producer)
   :question-id (:question producer)
   :evidence-gap (:evidence-gap producer)
   :producer-kind (:producer-kind producer)
   :behavior-id (:behavior-id producer)
   :behavior-version (:behavior-version producer)
   :scope (:scope producer)
   :input-references (vec (:input-references producer))
   :referenced-inputs []})

(defn- ledger-reference-set [evaluation]
  (->> (concat (get-in evaluation [:producer-input-frontier :eligible-groups])
               (get-in evaluation
                       [:producer-input-frontier :ineligible-occurrences]))
       (mapcat :occurrence-references)
       set))

(defn- producer-of-kind [evaluation producer-kind]
  (let [matches
        (filterv #(= producer-kind (:producer-kind %))
                 (get-in evaluation [:producer-catalog :producers]))]
    (when (= 1 (count matches))
      (first matches))))

(defn- producer-for [question producer-id]
  (some #(when (= producer-id (:producer-id %)) %) (:producers question)))

(defn- intervention-for-producer [question producer-id]
  (some #(when (= producer-id (:producer %)) %) (:interventions question)))

(defn- raw-event [events event-type id-key id]
  (let [matches
        (filterv #(and (= event-type (:event/type %))
                       (= id (get % id-key)))
                 events)]
    (when (= 1 (count matches))
      (first matches))))

(defn- node-failure-event [events trace-id]
  (let [matches
        (filterv #(and (= :sheet/node-execution-completed (:event/type %))
                       (= trace-id (:tick-id %))
                       (= :failure (:status %))
                       (= [:source-pass-id :evolution-stage
                           :intervention-started]
                          (:read-keys %)))
                 events)]
    (when (= 1 (count matches))
      (first matches))))

(defn- replay-question [events run-id question-id]
  (some #(when (= question-id (:question-id %)) %)
        (get (reduce read-models/question-evidence* {} events) run-id)))

(defn exact-recipe-proof [baseline-evaluation baseline-producer
                           later-evaluation later-producer]
  (let [baseline-body (semantic-recipe-body baseline-producer)
        later-body (semantic-recipe-body later-producer)]
    {:baseline-body baseline-body
     :later-body later-body
     :baseline-bytes (orc/canonical-content-bytes baseline-body)
     :later-bytes (orc/canonical-content-bytes later-body)
     :expected-digest (orc/canonical-content-hash baseline-body)
     :baseline-ledger-references (ledger-reference-set baseline-evaluation)
     :later-ledger-references (ledger-reference-set later-evaluation)}))

(defn- start-run-with-fixed-source-pass!
  "Bind the existing server UUID capability only while RunEvolution authors its
   one Source-pass identity. This lets two isolated public command histories
   share exact domain selectors without copying or rewriting event-store state."
  [ctx fixture ontology-id seed run-budget]
  (let [uuid-capability
        (ns-resolve 'ai.obney.orc.ontology.core.commands 'generate-uuid)
        calls (atom 0)
        source-pass-id (ownership/stable-uuid [seed :source-pass])]
    (when-not uuid-capability
      (throw (ex-info "Server UUID capability is unavailable" {})))
    (with-redefs-fn
      {uuid-capability
       (fn []
         (let [call (swap! calls inc)]
           (when-not (= 1 call)
             (throw
              (ex-info
               "Deterministic UUID seam escaped Source-pass authorship"
               {:calls call})))
           source-pass-id))}
      #(let [scenario
             (ownership/start-run! ctx fixture ontology-id seed run-budget)]
         (when-not (= 1 @calls)
           (throw
            (ex-info
             "RunEvolution did not consume exactly one Source-pass UUID"
             {:calls @calls})))
         scenario))))

(defn- publish-baseline-and-later-evaluation!
  [ctx seed]
  (let [fixture (ownership/publish-fixtures! ctx seed)
        ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:command/id (ownership/stable-uuid [seed :ontology])
               :name "EV-9B semantic recipe lifecycle CAS"
               :scope :custom}))
        run-budget
        (update p5/budget :limits conj
                {:dimension :cq-interventions
                 :amount 2
                 :enforcement :enforced})
        scenario
        (start-run-with-fixed-source-pass!
         ctx fixture ontology-id seed run-budget)
        _baseline
        (ownership/settle-and-evaluate!
         ctx fixture ontology-id seed scenario)
        run-id (:run-id scenario)
        run-trace-id (get-in scenario [:run :execution-trace-id])
        question-id (get-in scenario [:question :question-id])
        question-baseline
        (ontology/get-evolution-competency-question ctx run-id question-id)
        baseline-evaluation (peek (:evaluations question-baseline))
        baseline-producer
        (producer-of-kind baseline-evaluation :remodel-and-extract)
        baseline-focal-sheet
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ev9b/semantic-lifecycle/baseline/" seed)
           (orc/blackboard
            {:evolution-run-id :uuid
             :question-id :uuid
             :producer-id :uuid
             :budget-reservation-id :uuid
             :intervention-id :uuid
             :intervention-started :boolean
             :focal-result :keyword})
           (orc/sequence "start then finish baseline focal work"
             (orc/code "reserve and start baseline intervention"
               :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
               :reads [:evolution-run-id :question-id :producer-id]
               :writes [:budget-reservation-id :intervention-id
                        :intervention-started])
             (orc/code "finish baseline focal work"
               :fn "ai.obney.orc.ontology.ev9b-intervention-complete-success-regression-test/finish-focal-work"
               :reads [:intervention-started]
               :writes [:focal-result]))))
        _ (ownership/publish!
           ctx baseline-focal-sheet
           "EV-9B semantic recipe lifecycle baseline focal fixture")
        baseline-focal-trace-id (ownership/stable-uuid [seed :baseline-focal])
        baseline-focal-result
        (orc/execute
         ctx baseline-focal-sheet
         {:evolution-run-id run-id
          :question-id question-id
          :producer-id (:producer-id baseline-producer)}
         :tick-id baseline-focal-trace-id
         :parent-tick-id run-trace-id)
        question-started
        (ontology/get-evolution-competency-question ctx run-id question-id)
        baseline-intervention
        (intervention-for-producer
         question-started (:producer-id baseline-producer))
        evaluation-trace-id
        (ownership/stable-uuid [seed :resulting-evaluation])
        evaluation-result
        (orc/execute
         ctx (:evaluation fixture)
         {:ontology-id ontology-id
          :question-text (:question question-started)}
         :tick-id evaluation-trace-id
         :parent-tick-id baseline-focal-trace-id)
        reconciled
        (ontology/reconcile-competency-question-evaluation!
         ctx {:command/id
              (ownership/stable-uuid [seed :resulting-evaluation-command])
              :run-id run-id
              :question-id question-id
              :execution-trace-id evaluation-trace-id})
        question-before-later-lifecycle
        (ontology/get-evolution-competency-question ctx run-id question-id)
        later-evaluation (peek (:evaluations question-before-later-lifecycle))
        later-producer
        (producer-of-kind later-evaluation :remodel-and-extract)]
    {:fixture fixture
     :ontology-id ontology-id
     :scenario scenario
     :run-id run-id
     :run-trace-id run-trace-id
     :question-id question-id
     :baseline-evaluation baseline-evaluation
     :baseline-producer baseline-producer
     :baseline-intervention baseline-intervention
     :baseline-focal-trace-id baseline-focal-trace-id
     :baseline-focal-result baseline-focal-result
     :evaluation-trace-id evaluation-trace-id
     :evaluation-result evaluation-result
     :reconciled reconciled
     :later-evaluation later-evaluation
     :later-producer later-producer
     :question-before-later-lifecycle question-before-later-lifecycle}))

(defn record-later-failure-history!
  [ctx seed]
  (let [{:keys [fixture scenario run-id run-trace-id question-id
                baseline-producer baseline-intervention
                baseline-focal-trace-id later-producer]
         :as prepared}
        (publish-baseline-and-later-evaluation! ctx seed)]
    (try
      (let [pass-id (:pass-id (first (ontology/get-source-passes ctx run-id)))
            later-focal-sheet
            (orc/build-workflow!
             ctx
             (orc/workflow (str "ev9b/semantic-lifecycle/failing-later/" seed)
               (orc/blackboard
                {:evolution-run-id :uuid
                 :question-id :uuid
                 :producer-id :uuid
                 :source-pass-id :uuid
                 :evolution-stage :keyword
                 :budget-reservation-id :uuid
                 :intervention-id :uuid
                 :intervention-started :boolean})
               (orc/sequence "claim then fail the later exact recipe"
                 (orc/code "reserve and start later intervention"
                   :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                   :reads [:evolution-run-id :question-id :producer-id]
                   :writes [:budget-reservation-id :intervention-id
                            :intervention-started])
                 (orc/code "fail later focal work"
                   :fn "ai.obney.orc.ontology.ev9c-record-competency-question-producer-failure-success-regression-test/fail-focal-work"
                   :reads [:source-pass-id :evolution-stage
                           :intervention-started]
                   :writes []))))
            _ (ownership/publish!
               ctx later-focal-sheet
               "EV-9B semantic recipe lifecycle failing-later fixture")
            later-focal-trace-id
            (ownership/stable-uuid [seed :later-focal])
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/reconcile-terminal-container-child]))
            later-focal-result
            (orc/execute
             ctx later-focal-sheet
             {:evolution-run-id run-id
              :question-id question-id
              :producer-id (:producer-id later-producer)
              :source-pass-id pass-id
              :evolution-stage :survey}
             :tick-id later-focal-trace-id
             :parent-tick-id run-trace-id)
            events-after-focal (vec (h/read-all-events ctx))
            failed-node (node-failure-event events-after-focal
                                            later-focal-trace-id)
            recorded-execution-failure
            (ontology/record-pre-attempt-execution-failure!
             ctx {:command/id
                  (ownership/stable-uuid [seed :later-execution-failure])
                  :pass-id pass-id
                  :stage :survey
                  :execution-trace-id later-focal-trace-id
                  :failed-node-id (:node-id failed-node)})
            events-before-record-failure (vec (h/read-all-events ctx))
            execution-failure
            (raw-event events-before-record-failure
                       :ontology/execution-failure-recorded
                       :execution-trace-id later-focal-trace-id)
            question-claimed
            (ontology/get-evolution-competency-question ctx run-id question-id)
            later-intervention
            (intervention-for-producer
             question-claimed (:producer-id later-producer))
            record-failure
            (ontology/record-competency-question-producer-failure!
             ctx {:command/id (ownership/stable-uuid [seed :record-later-failure])
                  :run-id run-id
                  :question-id question-id
                  :producer-id (:producer-id later-producer)
                  :intervention-id (:intervention-id later-intervention)
                  :failure-id (:failure-id execution-failure)})
            failed-projected?
            (h/settle-until!
             #(= :failed
                 (:status
                  (producer-for
                   (ontology/get-evolution-competency-question
                    ctx run-id question-id)
                   (:producer-id later-producer))))
             :timeout-ms 5000)
            _ (when-not failed-projected?
                (throw
                 (ex-info "Later Producer failure projection timed out"
                          {:run-id run-id
                           :question-id question-id
                           :producer-id (:producer-id later-producer)
                           :record-failure record-failure})))
            question-failed
            (ontology/get-evolution-competency-question ctx run-id question-id)
            events-before-rejected-complete (vec (h/read-all-events ctx))
            rejected-complete
            (ontology/complete-competency-question-intervention!
             (assoc ctx :ontology/intervention-completion-now
                    (constantly (java.time.Instant/parse completed-at)))
             {:command/id (ownership/stable-uuid [seed :complete])
              :run-id run-id
              :question-id question-id
              :intervention-id (:intervention-id baseline-intervention)
              :execution-trace-id baseline-focal-trace-id})
            events (vec (h/read-all-events ctx))
            producer-failed-event
            (raw-event events
                       :ontology/competency-question-producer-failed
                       :producer-id (:producer-id later-producer))
            later-start-event
            (raw-event events
                       :ontology/competency-question-intervention-started
                       :intervention-id (:intervention-id later-intervention))]
        (merge prepared
               {:pass-id pass-id
                :later-focal-trace-id later-focal-trace-id
                :later-focal-result later-focal-result
                :failed-node failed-node
                :recorded-execution-failure recorded-execution-failure
                :execution-failure execution-failure
                :question-claimed question-claimed
                :later-intervention later-intervention
                :record-failure record-failure
                :question-after question-failed
                :events-before-rejected-complete
                events-before-rejected-complete
                :rejected-complete rejected-complete
                :events events
                :producer-failed-event producer-failed-event
                :later-start-event later-start-event}))
      (finally
        (ownership/release-run! scenario)))))

(defn record-claimed-completion-history!
  [ctx seed]
  (let [{:keys [scenario run-id run-trace-id question-id
                baseline-intervention baseline-focal-trace-id later-producer]
         :as prepared}
        (publish-baseline-and-later-evaluation! ctx seed)]
    (try
      (let [later-focal-sheet
            (orc/build-workflow!
             ctx
             (orc/workflow (str "ev9b/semantic-lifecycle/claimed-later/" seed)
               (orc/blackboard
                {:evolution-run-id :uuid
                 :question-id :uuid
                 :producer-id :uuid
                 :gate-id :uuid
                 :budget-reservation-id :uuid
                 :intervention-id :uuid
                 :intervention-started :boolean
                 :focal-released :boolean})
               (orc/sequence "claim then hold the later exact recipe"
                 (orc/code "reserve and start later intervention"
                   :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                   :reads [:evolution-run-id :question-id :producer-id]
                   :writes [:budget-reservation-id :intervention-id
                            :intervention-started])
                 (orc/code "hold later focal work"
                   :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/hold-focal-work"
                   :reads [:gate-id :intervention-started]
                   :writes [:focal-released]))))
            _ (ownership/publish!
               ctx later-focal-sheet
               "EV-9B semantic recipe lifecycle claimed-later fixture")
            later-focal-trace-id
            (ownership/stable-uuid [seed :later-focal])
            gate-id (ownership/stable-uuid [seed :later-gate])
            entered (CountDownLatch. 1)
            release (CountDownLatch. 1)
            _ (swap! start/focal-gates assoc gate-id
                     {:entered entered :release release})
            later-run
            (future
              (orc/execute
               ctx later-focal-sheet
               {:evolution-run-id run-id
                :question-id question-id
                :producer-id (:producer-id later-producer)
                :gate-id gate-id}
               :tick-id later-focal-trace-id
               :parent-tick-id run-trace-id))
            entered? (.await entered 5 TimeUnit/SECONDS)]
        (try
          (let [claimed-projected?
                (h/settle-until!
                 #(= :claimed
                     (:status
                      (producer-for
                       (ontology/get-evolution-competency-question
                        ctx run-id question-id)
                       (:producer-id later-producer))))
                 :timeout-ms 5000)
                _ (when-not claimed-projected?
                    (throw
                     (ex-info "Later Producer claim projection timed out"
                              {:run-id run-id
                               :question-id question-id
                               :producer-id (:producer-id later-producer)})))
                question-claimed
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                later-intervention
                (intervention-for-producer
                 question-claimed (:producer-id later-producer))
                events-before-completion (vec (h/read-all-events ctx))
                completion-result
                (ontology/complete-competency-question-intervention!
                 (assoc ctx :ontology/intervention-completion-now
                        (constantly (java.time.Instant/parse completed-at)))
                 {:command/id (ownership/stable-uuid [seed :complete])
                  :run-id run-id
                  :question-id question-id
                  :intervention-id (:intervention-id baseline-intervention)
                  :execution-trace-id baseline-focal-trace-id})
                question-after
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                events (vec (h/read-all-events ctx))
                completion-event
                (raw-event
                 events
                 :ontology/competency-question-intervention-completed
                 :intervention-id (:intervention-id baseline-intervention))
                later-start-event
                (raw-event events
                           :ontology/competency-question-intervention-started
                           :intervention-id (:intervention-id later-intervention))
                replayed-question
                (replay-question events run-id question-id)]
            (merge prepared
                   {:later-focal-trace-id later-focal-trace-id
                    :entered? entered?
                    :question-claimed question-claimed
                    :later-intervention later-intervention
                    :events-before-completion events-before-completion
                    :completion-result completion-result
                    :question-after question-after
                    :events events
                    :completion-event completion-event
                    :later-start-event later-start-event
                    :replayed-question replayed-question}))
          (finally
            (.countDown release)
            (deref later-run 10000 ::later-focal-timeout)
            (swap! start/focal-gates dissoc gate-id))))
      (finally
        (ownership/release-run! scenario)))))

(deftest completion-preserves-claimed-and-failed-later-exact-recipes
  (testing "only an available later occurrence may inherit completion"
    ;; Run the failure history first so the second context's real UUIDv7
    ;; completion fact is causally later than every fact used in failed replay.
    ;; The contexts use the same deterministic domain seed but independent Grain
    ;; stores: no event is bare-appended or rewritten to manufacture status.
    (let [seed "ev9b-semantic-recipe-lifecycle-cas"
          failed
          (h/with-async-test-context [ctx]
            (record-later-failure-history! ctx seed))
          claimed
          (h/with-async-test-context [ctx]
            (record-claimed-completion-history! ctx seed))
          failed-proof
          (exact-recipe-proof
           (:baseline-evaluation failed) (:baseline-producer failed)
           (:later-evaluation failed) (:later-producer failed))
          claimed-proof
          (exact-recipe-proof
           (:baseline-evaluation claimed) (:baseline-producer claimed)
           (:later-evaluation claimed) (:later-producer claimed))
          completion-event (:completion-event claimed)
          failed-events (:events failed)
          failed-replay-events (conj failed-events completion-event)
          failed-replayed-question
          (replay-question failed-replay-events
                           (:run-id failed) (:question-id failed))
          claimed-before
          (producer-for (:question-claimed claimed)
                        (get-in claimed [:later-producer :producer-id]))
          claimed-after
          (producer-for (:question-after claimed)
                        (get-in claimed [:later-producer :producer-id]))
          claimed-replayed
          (producer-for (:replayed-question claimed)
                        (get-in claimed [:later-producer :producer-id]))
          failed-before
          (producer-for (:question-after failed)
                        (get-in failed [:later-producer :producer-id]))
          failed-replayed
          (producer-for failed-replayed-question
                        (get-in failed [:later-producer :producer-id]))
          failed-replayed-baseline
          (producer-for failed-replayed-question
                        (get-in failed [:baseline-producer :producer-id]))]
      (is (= :success (get-in failed [:baseline-focal-result :status])))
      (is (= :success (get-in claimed [:baseline-focal-result :status])))
      (is (= :success (get-in failed [:evaluation-result :status])))
      (is (= :success (get-in claimed [:evaluation-result :status])))
      (is (nil? (::anom/category (:reconciled failed)))
          (pr-str (:reconciled failed)))
      (is (nil? (::anom/category (:reconciled claimed)))
          (pr-str (:reconciled claimed)))

      (doseq [[label history proof] [["failed" failed failed-proof]
                                     ["claimed" claimed claimed-proof]]]
        (testing (str label " history has an independently proven exact recipe")
          (is (= 2 (count (get-in history
                                  [:question-before-later-lifecycle
                                   :evaluations]))))
          (is (= [:remodel-and-extract :remodel-and-extract]
                 [(get-in history [:baseline-producer :producer-kind])
                  (get-in history [:later-producer :producer-kind])]))
          (is (not= (get-in history [:baseline-producer :producer-id])
                    (get-in history [:later-producer :producer-id]))
              "Producer identity remains evaluation-scoped")
          (is (not= (get-in history [:baseline-producer :input-digest])
                    (get-in history [:later-producer :input-digest]))
              "input digest remains evaluation-scoped")
          (is (= (get-in history [:later-evaluation :evaluation-id])
                 (get-in history [:later-producer :evaluation])))
          (is (empty?
               (set/intersection
                (:baseline-ledger-references proof)
                (set (get-in history
                             [:baseline-producer :input-references])))))
          (is (empty?
               (set/intersection
                (:later-ledger-references proof)
                (set (get-in history [:later-producer :input-references])))))
          (is (= semantic-recipe-body-keys
                 (set (keys (:baseline-body proof)))
                 (set (keys (:later-body proof)))))
          (is (and (not (identical? (:baseline-body proof)
                                    (:later-body proof)))
                   (= (:baseline-body proof) (:later-body proof))))
          (is (and (not (identical? (:baseline-bytes proof)
                                    (:later-bytes proof)))
                   (java.util.Arrays/equals
                    ^bytes (:baseline-bytes proof)
                    ^bytes (:later-bytes proof))))
          (is (= [semantic-recipe-version semantic-recipe-version]
                 [(get-in history
                          [:baseline-producer :semantic-recipe-version])
                  (get-in history
                          [:later-producer :semantic-recipe-version])]))
          (is (= [(:expected-digest proof) (:expected-digest proof)]
                 [(get-in history
                          [:baseline-producer :semantic-recipe-digest])
                  (get-in history
                          [:later-producer :semantic-recipe-digest])]))))

      (is (= (select-keys (:baseline-producer failed)
                          [:producer-id :run :question :evaluation :catalog
                           :evidence-gap :producer-kind :behavior-id
                           :behavior-version :scope :input-references
                           :semantic-recipe-version
                           :semantic-recipe-digest])
             (select-keys (:baseline-producer claimed)
                          [:producer-id :run :question :evaluation :catalog
                           :evidence-gap :producer-kind :behavior-id
                           :behavior-version :scope :input-references
                           :semantic-recipe-version
                           :semantic-recipe-digest]))
          "both isolated stores derive the same immutable baseline occurrence")
      (is (= (select-keys (:later-producer failed)
                          [:producer-id :run :question :evaluation :catalog
                           :evidence-gap :producer-kind :behavior-id
                           :behavior-version :scope :input-references
                           :semantic-recipe-version
                           :semantic-recipe-digest])
             (select-keys (:later-producer claimed)
                          [:producer-id :run :question :evaluation :catalog
                           :evidence-gap :producer-kind :behavior-id
                           :behavior-version :scope :input-references
                           :semantic-recipe-version
                           :semantic-recipe-digest]))
          "both isolated stores derive the same immutable later occurrence")
      (is (= (select-keys failed
                          [:ontology-id :run-id :run-trace-id :question-id
                           :baseline-focal-trace-id :evaluation-trace-id
                           :later-focal-trace-id])
             (select-keys claimed
                          [:ontology-id :run-id :run-trace-id :question-id
                           :baseline-focal-trace-id :evaluation-trace-id
                           :later-focal-trace-id]))
          "every run, Question, and focal/evaluation trace selector is identical")
      (is (= (mapv :evaluation-id
                   (get-in failed
                           [:question-before-later-lifecycle :evaluations]))
             (mapv :evaluation-id
                   (get-in claimed
                           [:question-before-later-lifecycle :evaluations])))
          "both histories expose the same unique evaluation order")
      (is (= (select-keys (:baseline-evaluation failed)
                          [:evaluation-id :run :question :verdict
                           :evidence-gap :execution-trace])
             (select-keys (:baseline-evaluation claimed)
                          [:evaluation-id :run :question :verdict
                           :evidence-gap :execution-trace])))
      (is (= (select-keys (:later-evaluation failed)
                          [:evaluation-id :run :question :verdict
                           :evidence-gap :execution-trace])
             (select-keys (:later-evaluation claimed)
                          [:evaluation-id :run :question :verdict
                           :evidence-gap :execution-trace])))
      (is (= (select-keys
              (:baseline-intervention failed)
              [:intervention-id :run :question :baseline-evaluation
               :producer :reservation :evidence-gap :producer-kind
               :behavior-id :behavior-version :scope :input-references
               :semantic-recipe-version
               :semantic-recipe-digest :baseline-verdict :execution-trace])
             (select-keys
              (:baseline-intervention claimed)
              [:intervention-id :run :question :baseline-evaluation
               :producer :reservation :evidence-gap :producer-kind
               :behavior-id :behavior-version :scope :input-references
               :semantic-recipe-version
               :semantic-recipe-digest :baseline-verdict :execution-trace]))
          "the completion event selects the same immutable baseline Intervention")
      (is (= (select-keys
              (:later-intervention failed)
              [:intervention-id :run :question :baseline-evaluation
               :producer :reservation :evidence-gap :producer-kind
               :behavior-id :behavior-version :scope :input-references
               :semantic-recipe-version
               :semantic-recipe-digest :baseline-verdict :execution-trace])
             (select-keys
              (:later-intervention claimed)
              [:intervention-id :run :question :baseline-evaluation
               :producer :reservation :evidence-gap :producer-kind
               :behavior-id :behavior-version :scope :input-references
               :semantic-recipe-version
               :semantic-recipe-digest :baseline-verdict :execution-trace]))
          "the lifecycle-divergent occurrence has the same immutable Intervention selectors")
      (is (= [(:baseline-body failed-proof) (:later-body failed-proof)]
             [(:baseline-body claimed-proof) (:later-body claimed-proof)])
          "every canonical field consumed by semantic reconstruction is identical")
      (is (not= [(get-in failed [:baseline-producer :input-digest])
                 (get-in failed [:later-producer :input-digest])]
                [(get-in claimed [:baseline-producer :input-digest])
                 (get-in claimed [:later-producer :input-digest])])
          "the excluded evaluation/frontier-bound input digest is not used as cross-history semantic identity")

      (is (true? (:entered? claimed))
          "the public later Start lands while its focal is still running")
      (is (= :claimed (:status claimed-before)))
      (is (= (:later-focal-trace-id claimed)
             (:execution-trace (:later-intervention claimed))))
      (is (= [semantic-recipe-version
              (get-in claimed [:later-producer :semantic-recipe-digest])]
             [(:semantic-recipe-version (:later-start-event claimed))
              (:semantic-recipe-digest (:later-start-event claimed))])
          "the real raw Start fact freezes the exact later semantic identity")
      (is (nil? (::anom/category (:completion-result claimed)))
          (pr-str (:completion-result claimed)))
      (is (= [:ontology/competency-question-intervention-completed]
             (mapv :event/type
                   (get-in claimed [:completion-result :events])))
          "the public Complete command emits one domain fact")
      (is (= (dissoc completion-event :event/id :event/timestamp)
             (first (get-in claimed [:completion-result :events])))
          "the returned appendable completion body is the exact raw fact landed in Grain")
      (is (= :claimed (:status claimed-after))
          "live public projection never overwrites claimed work")
      (is (= :claimed (:status claimed-replayed))
          "ordinary replay never overwrites claimed work")
      (is (= :completed
             (:status
              (producer-for (:question-after claimed)
                            (get-in claimed
                                    [:baseline-producer :producer-id])))))

      (is (= :failure (get-in failed [:later-focal-result :status])))
      (is (uuid? (get-in failed [:failed-node :node-id])))
      (is (nil? (::anom/category (:recorded-execution-failure failed)))
          (pr-str (:recorded-execution-failure failed)))
      (is (uuid? (get-in failed [:execution-failure :failure-id])))
      (is (= :claimed
             (:status
              (producer-for (:question-claimed failed)
                            (get-in failed [:later-producer :producer-id]))))
          "the later Producer is genuinely claimed before public failure")
      (is (nil? (::anom/category (:record-failure failed)))
          (pr-str (:record-failure failed)))
      (is (= (:producer-failed-event failed)
             (first (get-in failed [:record-failure :events])))
          "the returned failure is the exact raw fact landed in Grain")
      (is (= :failed (:status failed-before))
          "the authorized RecordFailure boundary produces real failed state")
      (is (= [semantic-recipe-version
              (get-in failed [:later-producer :semantic-recipe-digest])]
             [(:semantic-recipe-version (:later-start-event failed))
              (:semantic-recipe-digest (:later-start-event failed))])
          "the failed occurrence was claimed from the exact semantic snapshot")
      (is (= ::anom/conflict
             (::anom/category (:rejected-complete failed)))
          (pr-str (:rejected-complete failed)))
      (is (re-find #"question-system-failure"
                   (or (::anom/message (:rejected-complete failed)) ""))
          "the public command correctly refuses to mint a second completion fact after a Question-focal failure")
      (is (= (:events-before-rejected-complete failed) failed-events)
          "the rejected same-history Complete appends nothing")
      (is (not-any?
           #(= :ontology/competency-question-intervention-completed
               (:event/type %))
           failed-events))

      (is (= {:run-id (:run-id failed)
              :question-id (:question-id failed)
              :intervention-id
              (get-in failed [:baseline-intervention :intervention-id])
              :producer-id (get-in failed [:baseline-producer :producer-id])
              :execution-trace-id (:baseline-focal-trace-id failed)
              :resulting-evaluation-id
              (get-in failed [:later-evaluation :evaluation-id])
              :completed-at completed-at}
             (select-keys completion-event
                          [:run-id :question-id :intervention-id :producer-id
                           :execution-trace-id :resulting-evaluation-id
                           :completed-at]))
          "the unmodified public completion fact addresses the domain-identical failed history")
      (is (pos? (compare (:event/id completion-event)
                         (get-in failed [:producer-failed-event :event/id])))
          "the public completion fact has a later UUIDv7 identity than the failure fact")
      (is (= failed-events (pop failed-replay-events)))
      (is (identical?
           (:producer-failed-event failed)
           (raw-event failed-replay-events
                      :ontology/competency-question-producer-failed
                      :producer-id
                      (get-in failed [:later-producer :producer-id])))
          "failed replay retains the exact command-authored failure fact")
      (is (identical? completion-event (peek failed-replay-events))
          "failed replay appends the genuine immutable fact without rewriting it")
      (is (= :completed (:status failed-replayed-baseline))
          "the genuine completion fact still completes its exact owning Producer")
      (is (= :failed (:status failed-replayed))
          "completion replay never overwrites already-failed exact work"))))
