(ns ai.obney.orc.ontology.ev9d-review-decision-entity-creation-regression-test
  "DET-E2E-215 direct public Grain tracer for the exact ReviewDecision entity
   created by an authorized unanswerable-Question Review.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Exact obligation propagated by this tracer:
;; - rule-entity-creation.RecordCompetencyQuestionUnanswerableReviewDecision.1
;;
;; DET-E2E-208 retains ownership of the broader Review surface, relationship,
;; entity-field and first-write success obligations. Replay, identity invariant,
;; and post-close fencing remain separate obligations.

(def review-event-type
  :ontology/competency-question-unanswerable-review-decision-recorded)

(def review-event-body-keys
  #{:decision-id :run-id :ontology-id :question-id :reviewer :decision
    :reason :decided-at :answerable-by-landed-graph})

(def review-decision-keys
  #{:decision-id :run :question :reviewer :decision :reason :decided-at})

(defn- exactly-one [values]
  (when (= 1 (count values))
    (first values)))

(defn- matching-question [questions question-id]
  (exactly-one (filterv #(= question-id (:question-id %)) questions)))

(defn- replayed-question [events run-id question-id]
  (matching-question
   (get (reduce read-models/question-evidence* {} events) run-id)
   question-id))

(deftest authorized-review-creates-one-exact-review-decision-entity
  (testing "the command identity and server-owned fields form one durable entity"
    (h/with-async-test-context [ctx]
      (let [seed "ev9d-review-decision-entity-creation"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9D ReviewDecision entity creation"
                   :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                reviewer-id (ownership/stable-uuid [seed :trusted-reviewer])
                decision-id (ownership/stable-uuid [seed :decision])
                decided-at "2041-09-18T19:20:21Z"
                clock-calls (atom 0)
                reason "  Exact reviewer rationale is retained verbatim.  "
                command {:command/id decision-id
                         :run-id run-id
                         :question-id question-id
                         :reason reason}
                authorization-requests (atom [])
                authorized-ctx
                (assoc ctx
                       :reviewer-id reviewer-id
                       :ontology-review-authorized?
                       (fn [request]
                         (swap! authorization-requests conj request)
                         true)
                       :ontology/question-review-now
                       (fn []
                         (swap! clock-calls inc)
                         decided-at))
                events-before (h/read-all-events ctx)
                review-events-before
                (filterv #(= review-event-type (:event/type %)) events-before)
                prior-event-ids (set (map :event/id events-before))
                question-before
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                list-question-before
                (matching-question
                 (ontology/get-evolution-competency-questions ctx run-id)
                 question-id)
                run-before (ontology/get-evolver-run ctx run-id)
                nested-question-before
                (matching-question (:questions run-before) question-id)
                replay-question-before
                (replayed-question events-before run-id question-id)
                reservations-before
                (ontology/get-budget-reservations ctx run-id)

                result
                (ontology/declare-competency-question-unanswerable!
                 authorized-ctx command)
                events-after (h/read-all-events ctx)
                appended-events
                (filterv #(not (contains? prior-event-ids (:event/id %)))
                         events-after)
                review-events
                (filterv #(= review-event-type (:event/type %)) events-after)
                decision-events
                (filterv #(and (= review-event-type (:event/type %))
                               (= decision-id (:decision-id %)))
                         events-after)
                stored-event (exactly-one decision-events)
                returned-event (exactly-one (:events result))
                transaction
                (exactly-one
                 (filterv #(= :grain/tx (:event/type %)) appended-events))
                expected-decision
                {:decision-id decision-id
                 :run run-id
                 :question question-id
                 :reviewer reviewer-id
                 :decision :unanswerable
                 :reason reason
                 :decided-at decided-at}
                expected-event-body
                {:decision-id decision-id
                 :run-id run-id
                 :ontology-id ontology-id
                 :question-id question-id
                 :reviewer reviewer-id
                 :decision :unanswerable
                 :reason reason
                 :decided-at decided-at
                 :answerable-by-landed-graph false}
                question-after
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                list-question-after
                (matching-question
                 (ontology/get-evolution-competency-questions ctx run-id)
                 question-id)
                run-after (ontology/get-evolver-run ctx run-id)
                nested-question-after
                (matching-question (:questions run-after) question-id)
                replay-question-after
                (replayed-question events-after run-id question-id)
                projected-questions
                [question-after list-question-after nested-question-after
                 replay-question-after]
                projected-questions-before
                [question-before list-question-before nested-question-before
                 replay-question-before]
                projected-decisions
                (mapv #(exactly-one (:review-decisions %))
                      projected-questions)]
            ;; The setup contains one authorized, open, run-owned Question and
            ;; no pre-existing ReviewDecision entity in any public projection.
            (is (= [run-id run-id run-id run-id]
                   (mapv :run [question-before list-question-before
                               nested-question-before replay-question-before])))
            (is (= [question-id question-id question-id question-id]
                   (mapv :question-id
                         [question-before list-question-before
                          nested-question-before replay-question-before])))
            (is (= [nil nil nil nil]
                   (mapv :answerable-by-landed-graph
                         [question-before list-question-before
                          nested-question-before replay-question-before])))
            (is (every? #(empty? (:review-decisions %))
                        [question-before list-question-before
                         nested-question-before replay-question-before]))
            (is (empty? review-events-before))

            ;; The caller supplies only intent. Trusted context and the server
            ;; derive reviewer, immutable decision kind, and decided-at.
            (is (= #{:command/id :run-id :question-id :reason}
                   (set (keys command))))
            (is (= [{:tenant-id (:tenant-id ctx)
                     :reviewer-id reviewer-id
                     :ontology-id ontology-id
                     :run-id run-id
                     :question-id question-id
                     :action
                     :ontology/declare-competency-question-unanswerable}]
                   @authorization-requests))
            (is (nil? (::anom/category result)) (pr-str result))
            (is (= 1 @clock-calls))
            (is (uuid? decision-id))
            (is (= decision-id (:decision-id result) (:command/id command)))
            (is (= (dissoc expected-event-body :ontology-id)
                   (select-keys result
                                #{:decision-id :run-id :question-id :reviewer
                                  :decision :reason :decided-at
                                  :answerable-by-landed-graph})))

            ;; Grain stores exactly one enriched fact and one transaction. The
            ;; returned appendable event is byte-for-field equal after removing
            ;; only store-assigned identity and timestamp.
            (is (= [review-event-type :grain/tx]
                   (mapv :event/type appended-events)))
            (is (= 1 (count review-events) (count decision-events)))
            (is (= 2 (count appended-events)))
            (is (uuid? (:event/id stored-event)))
            (is (= 7 (.version ^java.util.UUID (:event/id stored-event))))
            (is (not= decision-id (:event/id stored-event)))
            (is (some? (:event/timestamp stored-event)))
            (is (= 2 (count (set (map :event/id appended-events)))))
            (is (= #{(:event/id stored-event)} (:event-ids transaction)))
            (is (= review-event-body-keys
                   (-> stored-event
                       (dissoc :event/id :event/type :event/timestamp
                               :event/tags)
                       keys set)))
            (is (= expected-event-body
                   (select-keys stored-event review-event-body-keys)))
            (is (= (dissoc stored-event :event/id :event/timestamp)
                   returned-event))
            (is (= #{[:ontology ontology-id]
                     [:evolution-run run-id]
                     [:competency-question question-id]
                     [:competency-question-review-decision decision-id]
                     [:ontology-reviewer reviewer-id]
                     [:command decision-id]}
                   (:event/tags stored-event)))

            ;; Live detail, list, run-nested and replay projections each contain
            ;; exactly one entity with the complete declared body and identity.
            (is (= [review-decision-keys review-decision-keys
                    review-decision-keys review-decision-keys]
                   (mapv (comp set keys) projected-decisions)))
            (is (= [expected-decision expected-decision
                    expected-decision expected-decision]
                   projected-decisions))
            (is (= [false false false false]
                   (mapv :answerable-by-landed-graph projected-questions)))

            ;; Entity creation is additive: all prior facts and every neighboring
            ;; Question/run/reservation field survive exactly.
            (is (= events-before
                   (filterv #(contains? prior-event-ids (:event/id %))
                            events-after)))
            (is (= (mapv #(dissoc % :review-decisions
                                  :answerable-by-landed-graph)
                         projected-questions-before)
                   (mapv #(dissoc % :review-decisions
                                  :answerable-by-landed-graph)
                         projected-questions)))
            (is (= (dissoc run-before :questions)
                   (dissoc run-after :questions)))
            (is (= reservations-before
                   (ontology/get-budget-reservations ctx run-id))))
          (finally
            (ownership/release-run! scenario)))))))
