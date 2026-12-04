(ns ai.obney.orc.ontology.ev9a-future-semantic-recipe-completion-regression-test
  "DET-E2E-195 public tracer: a future exact semantic recipe inherits an
   already-durable Intervention completion when its Evaluation is recorded.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-complete-success-regression-test
             :as complete]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test
             :as start]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligations propagated by this one vertical tracer:
;; - entity-fields.CompetencyQuestionProducer
;; - rule-success.EvaluateCompetencyQuestion

(def semantic-recipe-version "semantic-recipe-v1")
(def completed-at "2041-05-10T11:12:13Z")
(def changed-evidence-gap
  "The same Question now has different canonical evidence needs.")

(def producer-fields
  #{:producer-id :run :question :evaluation :catalog :evidence-gap
    :producer-kind :behavior-id :behavior-version :scope :input-references
    :input-digest :semantic-recipe-version :semantic-recipe-digest :status})

(def semantic-recipe-body-keys
  #{:version :run-id :question-id :evidence-gap :producer-kind :behavior-id
    :behavior-version :scope :input-references :referenced-inputs})

(defn evaluate-question-with-changed-gap [{:keys [inputs]}]
  {:ontology-id (:ontology-id inputs)
   :cq-verdict [{:cq-index 0
                 :cq-text (:question-text inputs)
                 :verdict :fail
                 :gaps [changed-evidence-gap]}]})

(defn- ledger-reference-set [evaluation]
  (->> (concat (get-in evaluation [:producer-input-frontier :eligible-groups])
               (get-in evaluation
                       [:producer-input-frontier :ineligible-occurrences]))
       (mapcat :occurrence-references)
       set))

(defn- semantic-recipe-body
  "Independent semantic-body oracle for the lawful non-ledger-backed remodel
   recipe used by this first future-order tracer."
  [producer]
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

(defn- producer-of-kind [evaluation producer-kind]
  (let [matches
        (filterv #(= producer-kind (:producer-kind %))
                 (get-in evaluation [:producer-catalog :producers]))]
    (when (= 1 (count matches))
      (first matches))))

(defn- producer-for [question producer-id]
  (let [matches (filterv #(= producer-id (:producer-id %))
                         (:producers question))]
    (when (= 1 (count matches))
      (first matches))))

(defn- intervention-for [question intervention-id]
  (let [matches (filterv #(= intervention-id (:intervention-id %))
                         (:interventions question))]
    (when (= 1 (count matches))
      (first matches))))

(defn- raw-event [events event-type id-key id]
  (let [matches
        (filterv #(and (= event-type (:event/type %))
                       (= id (get % id-key)))
                 events)]
    (when (= 1 (count matches))
      (first matches))))

(defn- replay-question [events run-id question-id]
  (let [matches
        (filterv #(= question-id (:question-id %))
                 (get (reduce read-models/question-evidence* {} events) run-id))]
    (when (= 1 (count matches))
      (first matches))))

(defn- event-position [events event-id]
  (first (keep-indexed #(when (= event-id (:event/id %2)) %1) events)))

(defn- differing-keys [left right]
  (into #{}
        (filter #(not= (get left %) (get right %)))
        (set/union (set (keys left)) (set (keys right)))))

(defn- evaluate-and-reconcile!
  [ctx sheet ontology-id run-id question-id question-text parent-trace-id seed label]
  (let [trace-id (ownership/stable-uuid [seed label :trace])
        execution
        (orc/execute
         ctx sheet
         {:ontology-id ontology-id :question-text question-text}
         :tick-id trace-id
         :parent-tick-id parent-trace-id)
        events-before (h/read-all-events ctx)
        reconciled
        (ontology/reconcile-competency-question-evaluation!
         ctx {:command/id (ownership/stable-uuid [seed label :command])
              :run-id run-id
              :question-id question-id
              :execution-trace-id trace-id})
        events-after (h/read-all-events ctx)
        before-ids (set (map :event/id events-before))]
    {:trace-id trace-id
     :execution execution
     :reconciled reconciled
     :appended-events
     (filterv #(not (contains? before-ids (:event/id %))) events-after)}))

(deftest future-exact-semantic-recipe-inherits-prior-completion
  (testing "future catalog authoring derives completion from the earlier durable fact"
    (h/with-async-test-context [ctx]
      (let [seed "ev9a-future-semantic-recipe-completion"
            fixture (ownership/publish-fixtures! ctx seed)
            changed-evaluation-sheet
            (ownership/code-sheet!
             ctx (str "ev9a/future-semantic-recipe/changed-evaluation/" seed)
             "ai.obney.orc.ontology.ev9a-future-semantic-recipe-completion-regression-test/evaluate-question-with-changed-gap"
             {:ontology-id :uuid
              :question-text :string
              :cq-verdict
              [:vector [:map {:closed false}
                        [:cq-index :int]
                        [:cq-text :string]
                        [:verdict [:enum :pass :fail :unknown]]]]}
             [:ontology-id :question-text]
             [:ontology-id :cq-verdict])
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A future semantic recipe completion"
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
                question-before
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                question-text (:question question-before)
                baseline-evaluation (peek (:evaluations question-before))
                baseline-producer
                (producer-of-kind baseline-evaluation :remodel-and-extract)
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9a/future-semantic-recipe/focal/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid
                     :question-id :uuid
                     :producer-id :uuid
                     :budget-reservation-id :uuid
                     :intervention-id :uuid
                     :intervention-started :boolean
                     :focal-result :keyword})
                   (orc/sequence "start then finish future-order focal work"
                     (orc/code "reserve and start intervention"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                       :reads [:evolution-run-id :question-id :producer-id]
                       :writes [:budget-reservation-id :intervention-id
                                :intervention-started])
                     (orc/code "finish focal work"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-complete-success-regression-test/finish-focal-work"
                       :reads [:intervention-started]
                       :writes [:focal-result]))))
                _ (ownership/publish!
                   ctx focal-sheet
                   "EV-9A future semantic recipe focal fixture")
                focal-trace-id (ownership/stable-uuid [seed :focal])
                focal-result
                (orc/execute
                 ctx focal-sheet
                 {:evolution-run-id run-id
                  :question-id question-id
                  :producer-id (:producer-id baseline-producer)}
                 :tick-id focal-trace-id
                 :parent-tick-id run-trace-id)
                question-started
                (ontology/get-evolution-competency-question ctx run-id question-id)
                intervention (first (:interventions question-started))
                resulting
                (evaluate-and-reconcile!
                 ctx (:evaluation fixture) ontology-id run-id question-id
                 question-text focal-trace-id seed :resulting-evaluation)
                question-before-completion
                (ontology/get-evolution-competency-question ctx run-id question-id)
                resulting-evaluation (peek (:evaluations question-before-completion))
                resulting-producer
                (producer-of-kind resulting-evaluation :remodel-and-extract)
                completion
                (ontology/complete-competency-question-intervention!
                 (assoc ctx :ontology/intervention-completion-now
                        (constantly (java.time.Instant/parse completed-at)))
                 {:command/id (ownership/stable-uuid [seed :complete])
                  :run-id run-id
                  :question-id question-id
                  :intervention-id (:intervention-id intervention)
                  :execution-trace-id focal-trace-id})
                events-after-completion (h/read-all-events ctx)
                completion-event
                (raw-event
                 events-after-completion
                 :ontology/competency-question-intervention-completed
                 :intervention-id (:intervention-id intervention))
                question-after-completion
                (ontology/get-evolution-competency-question ctx run-id question-id)
                completed-baseline-before-future
                (producer-for question-after-completion
                              (:producer-id baseline-producer))
                completed-resulting-before-future
                (producer-for question-after-completion
                              (:producer-id resulting-producer))
                exact-future
                (evaluate-and-reconcile!
                 ctx (:evaluation fixture) ontology-id run-id question-id
                 question-text run-trace-id seed :future-exact-evaluation)
                question-after-exact
                (ontology/get-evolution-competency-question ctx run-id question-id)
                exact-future-evaluation (peek (:evaluations question-after-exact))
                exact-future-producer
                (producer-of-kind exact-future-evaluation :remodel-and-extract)
                exact-future-result-producer
                (producer-of-kind
                 {:producer-catalog (:producer-catalog (:reconciled exact-future))}
                 :remodel-and-extract)
                changed-future
                (evaluate-and-reconcile!
                 ctx changed-evaluation-sheet ontology-id run-id question-id
                 question-text run-trace-id seed :future-changed-evaluation)
                question-after
                (ontology/get-evolution-competency-question ctx run-id question-id)
                changed-future-evaluation (peek (:evaluations question-after))
                changed-future-producer
                (producer-of-kind changed-future-evaluation :remodel-and-extract)
                events (h/read-all-events ctx)
                exact-future-evaluation-event
                (raw-event
                 events :ontology/competency-question-evaluated :evaluation-id
                 (:evaluation-id exact-future-evaluation))
                exact-future-producer-event
                (raw-event
                 events :ontology/competency-question-producer-recorded :producer-id
                 (:producer-id exact-future-producer))
                changed-future-producer-event
                (raw-event
                 events :ontology/competency-question-producer-recorded :producer-id
                 (:producer-id changed-future-producer))
                live-exact-future
                (producer-for question-after (:producer-id exact-future-producer))
                live-changed-future
                (producer-for question-after (:producer-id changed-future-producer))
                live-baseline-after
                (producer-for question-after (:producer-id baseline-producer))
                live-resulting-after
                (producer-for question-after (:producer-id resulting-producer))
                replayed-question
                (replay-question events run-id question-id)
                replayed-exact-future
                (producer-for replayed-question (:producer-id exact-future-producer))
                replayed-changed-future
                (producer-for replayed-question (:producer-id changed-future-producer))
                baseline-body (semantic-recipe-body baseline-producer)
                resulting-body (semantic-recipe-body resulting-producer)
                exact-future-body (semantic-recipe-body exact-future-producer)
                changed-future-body (semantic-recipe-body changed-future-producer)
                baseline-bytes (orc/canonical-content-bytes baseline-body)
                resulting-bytes (orc/canonical-content-bytes resulting-body)
                exact-future-bytes (orc/canonical-content-bytes exact-future-body)
                expected-exact-digest
                (orc/canonical-content-hash baseline-body)
                expected-changed-digest
                (orc/canonical-content-hash changed-future-body)
                exact-future-other-producers
                (filterv #(not= (:producer-id exact-future-producer)
                                (:producer-id %))
                         (get-in exact-future-evaluation
                                 [:producer-catalog :producers]))
                exact-future-domain-events
                (filterv #(= "ontology" (namespace (:event/type %)))
                         (:appended-events exact-future))]
            (is (= :success (:status focal-result)) (pr-str focal-result))
            (is (nil? (::anom/category (:reconciled resulting)))
                (pr-str (:reconciled resulting)))
            (is (nil? (::anom/category completion)) (pr-str completion))
            (is (= 1 (count (:events completion))) (pr-str completion))
            (is (= :completed (:status completed-baseline-before-future)))
            (is (= :completed (:status completed-resulting-before-future))
                "the already-existing exact later occurrence is exhausted by the ordinary completion reducer")

            (is (nil? (::anom/category (:reconciled exact-future)))
                (pr-str (:reconciled exact-future)))
            (is (nil? (::anom/category (:reconciled changed-future)))
                (pr-str (:reconciled changed-future)))
            (is (= [:completed :success]
                   ((juxt :status :root-status)
                    (orc/get-tick ctx (:trace-id exact-future)))))
            (is (= [:completed :success]
                   ((juxt :status :root-status)
                    (orc/get-tick ctx (:trace-id changed-future)))))

            (is (= 7 (.version ^java.util.UUID (:event/id completion-event))))
            (is (= 7 (.version ^java.util.UUID
                               (:event/id exact-future-evaluation-event))))
            (is (= 7 (.version ^java.util.UUID
                               (:event/id exact-future-producer-event))))
            (is (neg? (compare (:event/id completion-event)
                               (:event/id exact-future-evaluation-event)))
                "the real UUIDv7 completion identity predates the future Evaluation fact")
            (is (neg? (compare (:event/id exact-future-evaluation-event)
                               (:event/id exact-future-producer-event)))
                "the real UUIDv7 Evaluation identity predates its Producer fact")
            (is (not (pos? (compare (:event/timestamp completion-event)
                                    (:event/timestamp
                                     exact-future-evaluation-event))))
                "event-store timestamps agree that completion does not follow the future Evaluation")
            (is (not (pos? (compare (:event/timestamp
                                     exact-future-evaluation-event)
                                    (:event/timestamp
                                     exact-future-producer-event))))
                "event-store timestamps preserve Evaluation-before-Producer order")
            (is (< (event-position events (:event/id completion-event))
                   (event-position events
                                   (:event/id exact-future-evaluation-event))
                   (event-position events (:event/id exact-future-producer-event)))
                "the tenant event stream independently preserves completion, Evaluation, Producer order")

            (is (= 1
                   (count
                    (filter #(= :ontology/competency-question-intervention-completed
                                (:event/type %))
                            events)))
                "one immutable completion fact is the sole durable completion cause")
            (is (= [:ontology/competency-question-evaluated
                    :ontology/producer-input-frontier-recorded
                    :ontology/competency-question-producer-catalog-recorded
                    :ontology/competency-question-producer-recorded
                    :ontology/competency-question-producer-recorded
                    :ontology/competency-question-producer-recorded
                    :ontology/competency-question-producer-recorded]
                   (mapv :event/type exact-future-domain-events))
                "the future command records only its ordinary Evaluation/catalog facts, with no carry-forward event")
            (is (not-any?
                 #(= :ontology/competency-question-intervention-completed
                     (:event/type %))
                 (:appended-events exact-future)))

            (is (= 4 (count (get-in exact-future-evaluation
                                    [:producer-catalog :producers]))))
            (is (= producer-fields (set (keys exact-future-producer)))
                "the public future Producer exposes the complete tended entity shape")
            (is (= producer-fields (set (keys exact-future-result-producer)))
                "the authorized command result exposes the same complete Producer shape")
            (is (= [semantic-recipe-version
                    semantic-recipe-version
                    semantic-recipe-version]
                   (mapv :semantic-recipe-version
                         [baseline-producer resulting-producer
                          exact-future-producer])))
            (is (= [expected-exact-digest expected-exact-digest
                    expected-exact-digest]
                   (mapv :semantic-recipe-digest
                         [baseline-producer resulting-producer
                          exact-future-producer]))
                "every exact occurrence carries the independently recomputed semantic digest")
            (is (= semantic-recipe-body-keys
                   (set (keys baseline-body))
                   (set (keys resulting-body))
                   (set (keys exact-future-body))))
            (is (= baseline-body resulting-body exact-future-body)
                "the three complete independently reconstructed semantic bodies are value-identical")
            (is (and (not (identical? baseline-bytes resulting-bytes))
                     (not (identical? resulting-bytes exact-future-bytes))
                     (not (identical? baseline-bytes exact-future-bytes))
                     (java.util.Arrays/equals
                      ^bytes baseline-bytes ^bytes resulting-bytes)
                     (java.util.Arrays/equals
                      ^bytes resulting-bytes ^bytes exact-future-bytes))
                "separate canonical byte arrays are byte-identical")
            (is (= 3
                   (count (set (map :producer-id
                                    [baseline-producer resulting-producer
                                     exact-future-producer]))))
                "Producer identity remains Evaluation-scoped")
            (is (= 3
                   (count (set (map :evaluation
                                    [baseline-producer resulting-producer
                                     exact-future-producer])))))
            (is (= 3
                   (count (set (map :catalog
                                    [baseline-producer resulting-producer
                                     exact-future-producer])))))
            (is (= 3
                   (count (set (map :input-digest
                                    [baseline-producer resulting-producer
                                     exact-future-producer]))))
                "input digest stays Evaluation-scoped and does not become semantic identity")
            (is (= :remodel-and-extract (:producer-kind exact-future-producer)))
            (is (empty?
                 (set/intersection
                  (ledger-reference-set exact-future-evaluation)
                  (set (:input-references exact-future-producer))))
                "this first opposite-order tracer does not pretend empty ledger resolution covers ledger-backed recipes")

            (is (= :completed (:status exact-future-result-producer))
                "the public command result initializes the future exact occurrence completed")
            (is (= :completed (:status exact-future-producer-event))
                "the immutable raw Producer fact records derived completion immediately")
            (is (= :completed (:status live-exact-future))
                "the public live projection exposes derived completion")
            (is (= :completed (:status replayed-exact-future))
                "durable replay derives the same future-order result")

            (is (= :completed (:status live-baseline-after))
                "future authoring cannot rewrite the already-completed baseline")
            (is (= :completed (:status live-resulting-after))
                "future authoring cannot rewrite the already-completed resulting occurrence")
            (is (every? #(= :available (:status %))
                        exact-future-other-producers)
                "nonmatching recipes remain separate available work")

            (is (= changed-evidence-gap (:evidence-gap changed-future-producer)))
            (is (= #{:evidence-gap}
                   (differing-keys exact-future-body changed-future-body))
                "the changed future recipe differs in exactly one canonical semantic field")
            (is (= expected-changed-digest
                   (:semantic-recipe-digest changed-future-producer)
                   (:semantic-recipe-digest changed-future-producer-event)))
            (is (not= expected-exact-digest expected-changed-digest))
            (is (not (java.util.Arrays/equals
                      ^bytes exact-future-bytes
                      ^bytes (orc/canonical-content-bytes changed-future-body))))
            (is (= :available (:status changed-future-producer-event)))
            (is (= :available (:status live-changed-future)))
            (is (= :available (:status replayed-changed-future))
                "changed canonical input never inherits the older completion")

            (is (= completed-at
                   (:completed-at
                    (intervention-for question-after
                                      (:intervention-id intervention))))
                "later Evaluations preserve the immutable completed Intervention"))
          (finally
            (ownership/release-run! scenario)))))))
