(ns ai.obney.orc.ontology.ev9i-whole-question-intervention-evidence-integration-test
  "DET-E2E-222 public integration tracer for EV-9I's five cross-slice obligations."
  (:require [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.file-store.interface :as file-store]
            [ai.obney.orc.file-store-local.interface]
            [ai.obney.orc.ontology.ev9a-evaluation-producer-exclusions-relationship-regression-test
             :as exclusions]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9c-close-rejects-question-system-failure-regression-test
             :as system-failure]
            [ai.obney.orc.ontology.ev9c-record-competency-question-producer-failure-success-regression-test
             :as producer-failure]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.nio.file Files)))

;; Obligations propagated by this one integration tracer:
;; - surface-actor.EvolutionCompetencyQuestionEvidence
;; - surface-provides.EvolutionCompetencyQuestionEvidence
;; - surface-exposure.EvolutionCompetencyQuestionEvidence
;; - invariant.CompetencyQuestionEvidenceIsRunOwned
;; - invariant.CompetencyQuestionSystemFailureNeverMeansUnanswerable

(def exposed-collection-keys
  [:evaluations :producer-catalogs :producers :producer-exclusions
   :interventions :review-decisions])

(def evidence-event-types
  #{:ontology/competency-question-evaluated
    :ontology/competency-question-producer-catalog-recorded
    :ontology/competency-question-producer-recorded
    :ontology/competency-question-producer-excluded
    :ontology/competency-question-intervention-started
    :ontology/competency-question-intervention-completed
    :ontology/competency-question-unanswerable-recorded
    :ontology/competency-question-unanswerable-review-decision-recorded
    :ontology/execution-failure-recorded})

(defn- exactly-one [xs]
  (when (= 1 (count xs)) (first xs)))

(defn- question-by-id [questions question-id]
  (exactly-one (filterv #(= question-id (:question-id %)) questions)))

(defn- entity-run [entity]
  (or (:run entity) (:run-id entity)))

(defn- all-question-evidence-run-owned? [question]
  (let [run-id (:run question)
        catalogs (concat (:producer-catalogs question)
                         (keep :producer-catalog (:evaluations question)))
        producers (concat (:producers question)
                          (mapcat :producers (:evaluations question))
                          (mapcat :producers catalogs))
        exclusions* (concat (:producer-exclusions question)
                            (mapcat :producer-exclusions (:evaluations question))
                            (mapcat :exclusions catalogs))]
    (and (uuid? run-id)
         (every? #(= run-id (entity-run %)) (:evaluations question))
         (every? #(= run-id (entity-run %)) catalogs)
         (every? #(= run-id (entity-run %)) producers)
         (every? #(= run-id (entity-run %)) exclusions*)
         (every? #(= run-id (entity-run %)) (:interventions question))
         (every? #(= run-id (entity-run %)) (:review-decisions question)))))

(defn- event-count [events event-type run-id]
  (count (filter #(and (= event-type (:event/type %))
                       (= run-id (:run-id %)))
                 events)))

(defn- system-failure-never-means-unanswerable?
  [question failure-facts]
  (or (not= false (:answerable-by-landed-graph question))
      (empty? failure-facts)))

(defn- producer-for [question producer-id]
  (some #(when (= producer-id (:producer-id %)) %) (:producers question)))

(defn- failed-node [events trace-id]
  ;; ORC records the failed leaf and may also bubble failure through composite
  ;; nodes. The first exact tick-local failure is the durable causative node,
  ;; matching the public EV-7 attribution boundary.
  (first
   (filter #(and (= :sheet/node-execution-completed (:event/type %))
                 (= trace-id (:tick-id %))
                 (= :failure (:status %)))
           events)))

(deftest complete-question-intervention-evidence-is-public-run-owned-and-failure-safe
  (testing "the execution-facing public surface composes every Question evidence kind"
    (let [storage-root
          (Files/createTempDirectory
           "EV9I-PROTECTED-LOCAL-FILE-STORE-"
           (make-array java.nio.file.attribute.FileAttribute 0))
          store (file-store/start {:type :local
                                   :storage-dir-path (str storage-root)})]
      (try
        (h/with-async-test-context
          [ctx {:context {:orc/value-storage
                          {:type :file-store :file-store store
                           :prefix "ev9i-question-evidence"}
                          :orc/file-store store}}]
          ;; Equal natural-language Questions are simultaneously live in two
          ;; runs. Their stable identity and public lookup remain run-owned.
          (let [seed "ev9i-equal-question-runs"
                fixture (ownership/publish-fixtures! ctx seed)
                ontology-id
                (:ontology-id
                 (ontology/create-ontology!
                  ctx {:command/id (ownership/stable-uuid [seed :ontology])
                       :name "EV-9I equal Question runs" :scope :custom}))
                run-a (ownership/start-run! ctx fixture ontology-id [seed :a])
                run-b (ownership/start-run! ctx fixture ontology-id [seed :b])]
            (try
              (let [question-a (:question run-a)
                    question-b (:question run-b)]
                (is (= (:question question-a) (:question question-b)))
                (is (not= (:run-id run-a) (:run-id run-b)))
                (is (not= (:question-id question-a) (:question-id question-b)))
                (is (= (:run-id run-a) (:run question-a)))
                (is (= (:run-id run-b) (:run question-b)))
                (is (= ::anom/not-found
                       (::anom/category
                        (ontology/get-evolution-competency-question
                         ctx (:run-id run-b) (:question-id question-a))))
                    "a foreign run cannot navigate to another run's equal Question")
                (let [foreign-ctx
                      (assoc ctx :tenant-id
                             (ownership/stable-uuid [seed :foreign-tenant]))]
                  (is (= ::anom/not-found
                         (::anom/category
                          (ontology/get-evolution-competency-question
                           foreign-ctx (:run-id run-a)
                           (:question-id question-a))))
                      "a tenant sharing the physical store sees no foreign Question")))
              (finally
                (ownership/release-run! run-a)
                (ownership/release-run! run-b))))

          ;; A missing-input evaluation gives the coarse exposure obligation a
          ;; non-vacuous ProducerExclusion witness through only public writes.
          (let [seed "ev9i-exposed-exclusions"
                fixture (exclusions/publish-exclusion-fixtures! ctx seed)
                ontology-id
                (:ontology-id
                 (ontology/create-ontology!
                  ctx {:command/id (ownership/stable-uuid [seed :ontology])
                       :name "EV-9I exposed exclusions" :scope :custom}))
                scenario (ownership/start-run! ctx fixture ontology-id seed)]
            (try
              (let [result
                    (exclusions/settle-and-evaluate-with-missing-durable-inputs!
                     ctx fixture ontology-id seed scenario)
                    detail
                    (ontology/get-evolution-competency-question
                     ctx (:run-id scenario)
                     (get-in scenario [:question :question-id]))]
                (is (nil? (::anom/category result)) (pr-str result))
                (is (= 2 (count (:producer-exclusions detail))))
                (is (all-question-evidence-run-owned? detail)))
              (finally (ownership/release-run! scenario))))

          ;; The automatic path exercises real catalog membership, four
          ;; reservation-bound Starts, focal outputs, resulting Evaluations,
          ;; target Completions, linked ORC ticks and automatic Close.
          (let [journey
                (system-failure/run-journey!
                 ctx "ev9i-whole-automatic-close" false)
                run-id (:run-id journey)
                question-id (:question-id journey)
                events (get-in journey [:after :events])
                question (get-in journey [:after :question])
                run (get-in journey [:after :run])
                evaluation (peek (:evaluations question))
                catalog (:producer-catalog evaluation)
                input-frontier (:producer-input-frontier evaluation)
                producers (:producers catalog)
                focal-ticks (mapv #(orc/get-tick ctx %) (:focal-traces journey))
                before-rebuild question]
            (is (= [:remodel-and-extract :extract-under-revision
                    :reconcile-attributed-inputs :apply-axioms]
                   (mapv :producer-kind (:baseline-producers journey)))
                "free-form Evidence-gap choice never authors or omits the frozen v1 membership")
            (is (= (get-in journey [:baseline-producers 0 :evidence-gap])
                   (:evidence-gap evaluation)))
            (is (every? #(= (:evidence-gap evaluation) (:evidence-gap %))
                        producers)
                "the Evaluation's verbatim gap survives catalog policy and projection")
            (is (= 4 (count producers)
                   (count (:interventions question))))
            (is (= 4 (count (set (map :reservation (:interventions question))))))
            (is (= (set (map :reservation (:interventions question)))
                   (set (map :reservation-id
                             (get-in journey [:after :reservations]))))
                "public Budget reservations agree with every Intervention")
            (is (vector? (get-in journey [:after :contributions]))
                "the public accepted-contribution projection participates in the snapshot")
            (is (= (:focal-traces journey)
                   (mapv :execution-trace (:interventions question))))
            (is (every? #(= :success (:status %)) (:focal-results journey)))
            (is (every? #(= :completed (:status %)) focal-ticks)
                "execution-facing evidence resolves to real public ORC traces")
            (is (every? #(= :completed (:status %)) producers))
            (is (= false (:answerable-by-landed-graph question)))
            (is (= question
                   (question-by-id (ontology/get-evolution-competency-questions
                                    ctx run-id)
                                   question-id)
                   (question-by-id (:questions run) question-id)))
            (is (all-question-evidence-run-owned? question))
            (is (false?
                 (all-question-evidence-run-owned?
                  (assoc-in question [:evaluations 0 :run]
                            (ownership/stable-uuid
                             [run-id :mutated-foreign-run]))))
                "the run-owned invariant oracle rejects one foreign nested Evaluation")
            (doseq [k exposed-collection-keys]
              (is (contains? question k) (str "public Question exposes " k)))
            (is (map? input-frontier)
                "ProducerInputFrontier is exposed beneath its owning Evaluation")
            (is (= input-frontier (:input-frontier catalog)))
            (is (nil? (:producer-input-frontier
                       (dissoc evaluation :producer-input-frontier)))
                "the nested frontier exposure oracle rejects an omitted frontier")
            (is (not-every? #(contains? (dissoc question :interventions) %)
                            exposed-collection-keys)
                "the surface exposure oracle rejects one omitted entity collection")
            (doseq [event-type
                    [:ontology/competency-question-evaluated
                     :ontology/competency-question-producer-catalog-recorded
                     :ontology/competency-question-producer-recorded
                     :ontology/competency-question-intervention-started
                     :ontology/competency-question-intervention-completed
                     :ontology/competency-question-unanswerable-recorded]]
              (is (pos? (event-count events event-type run-id))
                  (str "surface provision landed " event-type)))

            ;; A Review is the independent public closure path. Exact replay is
            ;; effect-free and changed immutable facts conflict.
            (let [review-seed "ev9i-whole-review-close"
                  review-fixture (ownership/publish-fixtures! ctx review-seed)
                  review-ontology-id
                  (:ontology-id
                   (ontology/create-ontology!
                    ctx {:command/id
                         (ownership/stable-uuid [review-seed :ontology])
                         :name "EV-9I Review close" :scope :custom}))
                  review-scenario
                  (ownership/start-run! ctx review-fixture review-ontology-id
                                        review-seed)]
              (try
                (let [review-run-id (:run-id review-scenario)
                      review-question-id
                      (get-in review-scenario [:question :question-id])
                      reviewer-id
                      (ownership/stable-uuid [review-seed :reviewer])
                      decision-id
                      (ownership/stable-uuid [review-seed :decision])
                      command {:command/id decision-id
                               :run-id review-run-id
                               :question-id review-question-id
                               :reason "No admissible evidence can answer this Question."}
                      review-ctx
                      (assoc ctx :reviewer-id reviewer-id
                             :ontology-review-authorized? (constantly true)
                             :ontology/question-review-now
                             (constantly "2055-06-07T08:09:10Z"))
                      result
                      (ontology/declare-competency-question-unanswerable!
                       review-ctx command)
                      replay
                      (ontology/declare-competency-question-unanswerable!
                       review-ctx command)
                      mismatch
                      (ontology/declare-competency-question-unanswerable!
                       review-ctx (assoc command :reason "Changed immutable reason"))
                      review-question
                      (ontology/get-evolution-competency-question
                       ctx review-run-id review-question-id)]
                  (is (nil? (::anom/category result)) (pr-str result))
                  (is (:replayed? replay) (pr-str replay))
                  (is (empty? (:events replay)))
                  (is (= ::anom/conflict (::anom/category mismatch)))
                  (is (= false (:answerable-by-landed-graph review-question)))
                  (is (= 1 (count (:review-decisions review-question))))
                  (is (all-question-evidence-run-owned? review-question)))
                (finally (ownership/release-run! review-scenario))))

            ;; Clear the shared projection cache, then require the public
            ;; event/file-backed views and linked trace identities to rebuild.
            (rmp/l1-clear!)
            (let [after-rebuild
                  (ontology/get-evolution-competency-question
                   ctx run-id question-id)]
              (is (= before-rebuild after-rebuild))
              (is (= question
                     (question-by-id
                      (:questions (ontology/get-evolver-run ctx run-id))
                      question-id)))
              (is (every? #(= :completed (:status (orc/get-tick ctx %)))
                          (:focal-traces journey)))
              (is (every? #(= :success
                              (get-in (orc/get-tick-blackboard ctx %)
                                      [:focal-result :value]))
                          (:focal-traces journey))
                  "real local file storage rehydrates each focal output value")
              (is (> (count (file-seq (.toFile storage-root))) 1)
                  "real local file storage contains externalized workflow values"))))
        (finally (file-store/stop store)))))

  (testing "attributed system failure remains evidence and never becomes unanswerable"
    (h/with-async-test-context [ctx]
      (let [journey
            (system-failure/run-journey!
             ctx "ev9i-system-failure-never-unanswerable" true)
            run-id (:run-id journey)
            question (get-in journey [:after :question])
            events (get-in journey [:after :events])
            reviewer-id
            (ownership/stable-uuid [run-id :system-failure-reviewer])
            review-result
            (ontology/declare-competency-question-unanswerable!
             (assoc ctx :reviewer-id reviewer-id
                    :ontology-review-authorized? (constantly true)
                    :ontology/question-review-now
                    (constantly "2055-06-08T09:10:11Z"))
             {:command/id
              (ownership/stable-uuid [run-id :system-failure-review])
              :run-id run-id
              :question-id (:question-id journey)
              :reason "Infrastructure failure is not domain unanswerability."})]
        (is (= ::anom/conflict (::anom/category (:close-result journey))))
        (is (= ::anom/conflict (::anom/category review-result))
            (pr-str review-result))
        (is (not= false (:answerable-by-landed-graph question))
            "an open Question omits the closed-only answerability field")
        (is (empty? (:review-decisions question)))
        (is (zero? (event-count events
                                :ontology/competency-question-unanswerable-recorded
                                run-id)))
        (is (zero? (event-count
                    events
                    :ontology/competency-question-unanswerable-review-decision-recorded
                    run-id)))
        (is (= 1 (event-count events :ontology/execution-failure-recorded run-id)))
        (is (= 1 (count (:failure-facts journey))))
        (is (= (:failure-trace journey)
               (:execution-trace-id (first (:failure-facts journey)))))
        (is (system-failure-never-means-unanswerable?
             question (:failure-facts journey)))
        (is (false?
             (system-failure-never-means-unanswerable?
              (assoc question :answerable-by-landed-graph false)
              (:failure-facts journey)))
            "the failure invariant oracle rejects a synthetic unanswerable mutation")
        (is (all-question-evidence-run-owned? question)))))

  (testing "the execution surface records an exact focal Producer failure"
    (h/with-async-test-context [ctx]
      (let [seed "ev9i-producer-failure-provision"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9I Producer failure provision" :scope :custom}))
            run-budget
            (update p5/budget :limits conj
                    {:dimension :cq-interventions
                     :amount 1 :enforcement :enforced})
            scenario
            (ownership/start-run! ctx fixture ontology-id seed run-budget)]
        (try
          (ownership/settle-and-evaluate! ctx fixture ontology-id seed scenario)
          (let [run-id (:run-id scenario)
                run-trace-id (get-in scenario [:run :execution-trace-id])
                question-id (get-in scenario [:question :question-id])
                pass-id
                (:pass-id (exactly-one (ontology/get-source-passes ctx run-id)))
                producer
                (first
                 (get-in
                  (peek
                   (:evaluations
                    (ontology/get-evolution-competency-question
                     ctx run-id question-id)))
                  [:producer-catalog :producers]))
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9i/producer-failure/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid :question-id :uuid
                     :producer-id :uuid :source-pass-id :uuid
                     :evolution-stage :keyword :budget-reservation-id :uuid
                     :intervention-id :uuid :intervention-started :boolean})
                   (orc/sequence "claim Producer then fail focal work"
                     (orc/code "reserve and start intervention"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                       :reads [:evolution-run-id :question-id :producer-id]
                       :writes [:budget-reservation-id :intervention-id
                                :intervention-started])
                     (orc/code "fail exact Producer work"
                       :fn "ai.obney.orc.ontology.ev9c-record-competency-question-producer-failure-success-regression-test/fail-focal-work"
                       :reads [:source-pass-id :evolution-stage
                               :intervention-started]
                       :writes []))))
                _ (ownership/publish! ctx focal-sheet
                                      "EV-9I Producer failure fixture")
                failed-leaf-id
                (:id
                 (exactly-one
                  (filterv #(= "fail exact Producer work" (:name %))
                           (orc/get-nodes-for-sheet ctx focal-sheet))))
                focal-trace-id (ownership/stable-uuid [seed :focal])
                _ (tp/stop
                   (get-in ctx [:processors
                                :ontology/reconcile-terminal-container-child]))
                focal-result
                (orc/execute
                 ctx focal-sheet
                 {:evolution-run-id run-id :question-id question-id
                  :producer-id (:producer-id producer)
                  :source-pass-id pass-id :evolution-stage :survey}
                 :tick-id focal-trace-id :parent-tick-id run-trace-id)
                _ (h/settle-until!
                   #(some? (failed-node (h/read-all-events ctx)
                                        focal-trace-id))
                   :timeout-ms 5000)
                node-failure (failed-node (h/read-all-events ctx) focal-trace-id)
                execution-failure-result
                (ontology/record-pre-attempt-execution-failure!
                 ctx {:command/id (ownership/stable-uuid [seed :execution-failure])
                      :pass-id pass-id :stage :survey
                      :execution-trace-id focal-trace-id
                      :failed-node-id (:node-id node-failure)})
                execution-failure
                (exactly-one
                 (filterv #(and (= :ontology/execution-failure-recorded
                                   (:event/type %))
                                (= focal-trace-id (:execution-trace-id %)))
                          (h/read-all-events ctx)))
                claimed-question
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                intervention
                (exactly-one
                 (filterv #(= focal-trace-id (:execution-trace %))
                          (:interventions claimed-question)))
                result
                (ontology/record-competency-question-producer-failure!
                 ctx {:command/id
                      (ownership/stable-uuid [seed :producer-failure])
                      :run-id run-id :question-id question-id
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
                failed-question
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                failed-producer
                (producer-for failed-question (:producer-id producer))
                producer-failure-events
                (filterv #(and (= :ontology/competency-question-producer-failed
                                  (:event/type %))
                               (= (:producer-id producer) (:producer-id %)))
                         (h/read-all-events ctx))]
            (is (= :failure (:status focal-result)))
            (is (uuid? (:node-id node-failure)))
            (is (= failed-leaf-id (:node-id node-failure))
                "causative-first attribution selects the failed leaf, not a bubbled composite")
            (is (nil? (::anom/category execution-failure-result))
                (pr-str execution-failure-result))
            (is (uuid? (:failure-id execution-failure)))
            (is (= :claimed
                   (:status (producer-for claimed-question
                                          (:producer-id producer)))))
            (is (nil? (::anom/category result)) (pr-str result))
            (is (= 1 (count (:events result))))
            (is (= 1 (count producer-failure-events)))
            (is (= (first producer-failure-events) (first (:events result))))
            (is (= :failed (:status failed-producer)))
            (is (= (:failure-id execution-failure)
                   (:failure-id (first producer-failure-events))))
            (is (not= false (:answerable-by-landed-graph failed-question)))
            (is (all-question-evidence-run-owned? failed-question)))
          (finally (ownership/release-run! scenario))))))
)
