(ns ai.obney.orc.ontology.ev9d-authorized-question-review-success-regression-test
  "DET-E2E-208 compile-surface RED for authorized Question Review closure.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [cognitect.anomalies :as anom]))

;; Obligations propagated by this first authorized-Review vertical tracer:
;; - surface-actor.EvolutionCompetencyQuestionReview
;; - surface-provides.EvolutionCompetencyQuestionReview
;; - surface-exposure.EvolutionCompetencyQuestionReview
;; - entity-relationship.CompetencyQuestion.review_decisions
;; - entity-fields.CompetencyQuestionReviewDecision
;; - rule-success.RecordCompetencyQuestionUnanswerableReviewDecision
;;
;; Cycle zero is intentionally only a compile-time public-surface RED. It earns
;; no behavioral credit until this unchanged journey reaches assertion-level RED.

(def question-review-event
  :ontology/competency-question-unanswerable-review-decision-recorded)

(def question-review-command-keys
  #{:command/id :run-id :question-id :reason})

(def question-review-result-keys
  #{:decision-id :run-id :question-id :reviewer :decision :reason
    :decided-at :answerable-by-landed-graph :replayed? :events})

(def question-review-event-body-keys
  #{:decision-id :run-id :ontology-id :question-id :reviewer :decision
    :reason :decided-at :answerable-by-landed-graph})

(defn- exactly-one [values]
  (when (= 1 (count values))
    (first values)))

(defn- one-matching [pred values]
  (exactly-one (filterv pred values)))

(defn- replay-question [events run-id question-id]
  (one-matching #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events)
                     run-id)))

(deftest authorized-reviewer-closes-an-open-question-with-no-producers
  (testing "trusted reviewer identity records one exact unanswerable decision"
    (h/with-async-test-context [ctx]
      (let [seed "ev9d-authorized-question-review-success"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9D authorized Question Review"
                   :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                reviewer-id (ownership/stable-uuid [seed :reviewer])
                decision-id (ownership/stable-uuid [seed :decision])
                decided-at "2041-09-10T11:12:13Z"
                reason "No admitted Producer can answer this Question."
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
                         (= {:tenant-id (:tenant-id ctx)
                             :reviewer-id reviewer-id
                             :ontology-id ontology-id
                             :run-id run-id
                             :question-id question-id
                             :action
                             :ontology/declare-competency-question-unanswerable}
                            request))
                       :ontology/question-review-now (constantly decided-at))
                unauthorized-ctx
                (assoc ctx
                       :reviewer-id reviewer-id
                       :ontology-review-authorized? (constantly false)
                       :ontology/question-review-now (constantly decided-at))
                question-before
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                run-before (ontology/get-evolver-run ctx run-id)
                reservations-before
                (ontology/get-budget-reservations ctx run-id)
                events-before (h/read-all-events ctx)
                prior-event-ids (set (map :event/id events-before))

                ;; Compile-time cycle-zero RED: this direct public call is the
                ;; intended sole human write. Do not replace it with dynamic
                ;; resolution, fallback, placeholder, sentinel, or test-local
                ;; production code.
                tenantless
                (ontology/declare-competency-question-unanswerable!
                 (dissoc authorized-ctx :tenant-id) command)
                unauthorized
                (ontology/declare-competency-question-unanswerable!
                 unauthorized-ctx command)
                review-result
                (ontology/declare-competency-question-unanswerable!
                 authorized-ctx command)
                events-after (h/read-all-events ctx)
                retained-prior-events
                (filterv #(contains? prior-event-ids (:event/id %))
                         events-after)
                appended-events
                (filterv #(not (contains? prior-event-ids (:event/id %)))
                         events-after)
                review-events
                (filterv #(= question-review-event (:event/type %))
                         events-after)
                review-event (exactly-one review-events)
                review-transaction
                (one-matching #(= :grain/tx (:event/type %)) appended-events)
                returned-review-event (exactly-one (:events review-result))
                question-after
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                replayed-question
                (replay-question events-after run-id question-id)
                run-after (ontology/get-evolver-run ctx run-id)
                nested-question
                (one-matching #(= question-id (:question-id %))
                              (:questions run-after))
                review-decision
                (one-matching #(= decision-id (:decision-id %))
                              (:review-decisions question-after))]
            ;; The public surface is tenant-scoped and deny-by-default. The
            ;; command cannot author reviewer identity or a different action.
            (is (= question-review-command-keys (set (keys command))))
            (is (not (contains? command :reviewer)))
            (is (not (contains? command :reviewer-id)))
            (is (not (contains? command :decision)))
            (is (= ::anom/forbidden (::anom/category tenantless))
                (pr-str tenantless))
            (is (= ::anom/forbidden (::anom/category unauthorized))
                (pr-str unauthorized))
            (is (= [{:tenant-id (:tenant-id ctx)
                     :reviewer-id reviewer-id
                     :ontology-id ontology-id
                     :run-id run-id
                     :question-id question-id
                     :action
                     :ontology/declare-competency-question-unanswerable}]
                   @authorization-requests)
                "the trusted capability receives the exact reviewer/run/question/action")

            ;; The success fixture is one exact open run-owned Question with an
            ;; empty Producer snapshot. Human Review does not depend on the
            ;; automatic-close Producer-exhaustion path.
            (is (= run-id (:run question-before)))
            (is (= question-id (:question-id question-before)))
            (is (nil? (:answerable-by-landed-graph question-before)))
            (is (empty? (:producers question-before)))
            (is (empty? (:producer-catalogs question-before)))
            (is (empty? (:review-decisions question-before)))
            (is (not (str/blank? reason)))

            ;; The server owns identity derivation, reviewer identity, action,
            ;; time, event metadata and the answerability mutation.
            (is (nil? (::anom/category review-result)) (pr-str review-result))
            (is (= question-review-result-keys (set (keys review-result))))
            (is (= {:decision-id decision-id
                    :run-id run-id
                    :question-id question-id
                    :reviewer reviewer-id
                    :decision :unanswerable
                    :reason reason
                    :decided-at decided-at
                    :answerable-by-landed-graph false
                    :replayed? false}
                   (dissoc review-result :events)))
            (is (= [question-review-event :grain/tx]
                   (mapv :event/type appended-events)))
            (is (= 1 (count review-events)))
            (is (uuid? (:event/id review-event)))
            (is (some? (:event/timestamp review-event)))
            (is (= #{(:event/id review-event)}
                   (:event-ids review-transaction)))
            (is (= question-review-event-body-keys
                   (-> review-event
                       (dissoc :event/id :event/type :event/timestamp
                               :event/tags)
                       keys set)))
            (is (= {:decision-id decision-id
                    :run-id run-id
                    :ontology-id ontology-id
                    :question-id question-id
                    :reviewer reviewer-id
                    :decision :unanswerable
                    :reason reason
                    :decided-at decided-at
                    :answerable-by-landed-graph false}
                   (select-keys review-event
                                question-review-event-body-keys)))
            (is (= (dissoc review-event :event/id :event/timestamp)
                   returned-review-event)
                "the returned appendable account equals the fact landed in Grain")
            (is (every? #(contains? (:event/tags review-event) %)
                        [[:ontology ontology-id]
                         [:evolution-run run-id]
                         [:competency-question question-id]
                         [:competency-question-review-decision decision-id]
                         [:ontology-reviewer reviewer-id]
                         [:command decision-id]]))

            ;; Returned, raw, public, nested and replayed state agree exactly.
            (is (= {:decision-id decision-id
                    :run run-id
                    :question question-id
                    :reviewer reviewer-id
                    :decision :unanswerable
                    :reason reason
                    :decided-at decided-at}
                   review-decision))
            (is (= [review-decision]
                   (:review-decisions question-after)
                   (:review-decisions nested-question)
                   (:review-decisions replayed-question)))
            (is (= [false false false false false]
                   [(:answerable-by-landed-graph review-result)
                    (:answerable-by-landed-graph review-event)
                    (:answerable-by-landed-graph question-after)
                    (:answerable-by-landed-graph nested-question)
                    (:answerable-by-landed-graph replayed-question)]))

            ;; One immutable Review account changes only the Question's Review
            ;; navigation and answerability. Every neighboring fact remains.
            (is (= events-before retained-prior-events))
            (is (= (dissoc question-before
                           :review-decisions :answerable-by-landed-graph)
                   (dissoc question-after
                           :review-decisions :answerable-by-landed-graph)
                   (dissoc nested-question
                           :review-decisions :answerable-by-landed-graph)
                   (dissoc replayed-question
                           :review-decisions :answerable-by-landed-graph)))
            (is (= (dissoc run-before :questions)
                   (dissoc run-after :questions)))
            (is (= reservations-before
                   (ontology/get-budget-reservations ctx run-id))))
          (finally
            (ownership/release-run! scenario)))))))
