(ns ai.obney.orc.ontology.ev9d-review-requires-authorized-reviewer-regression-test
  "DET-E2E-209 public Grain tracer for Review authorization.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Sole Allium obligation propagated by this tracer:
;; - rule-failure.RecordCompetencyQuestionUnanswerableReviewDecision.1

(def review-event-type
  :ontology/competency-question-unanswerable-review-decision-recorded)

(defn- exactly-one [values]
  (when (= 1 (count values))
    (first values)))

(defn- one-matching [pred values]
  (exactly-one (filterv pred values)))

(defn- replay-question [events run-id question-id]
  (one-matching #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events)
                     run-id)))

(defn- review-observation [ctx run-id question-id]
  (let [events (h/read-all-events ctx)]
    {:events events
     :question
     (ontology/get-evolution-competency-question ctx run-id question-id)
     :run (ontology/get-evolver-run ctx run-id)
     :reservations (ontology/get-budget-reservations ctx run-id)
     :replayed-question (replay-question events run-id question-id)}))

(deftest review-requires-the-exact-trusted-reviewer-authorization
  (testing "only a true capability decision for the exact Review request may append"
    (h/with-async-test-context [ctx]
      (let [seed "ev9d-review-requires-authorized-reviewer"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9D Review authorization"
                   :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                reviewer-id (ownership/stable-uuid [seed :reviewer])
                decision-id (ownership/stable-uuid [seed :decision])
                decided-at "2041-09-13T11:12:13Z"
                reason "No admitted Producer can answer this Question."
                command {:command/id decision-id
                         :run-id run-id
                         :question-id question-id
                         :reason reason}
                expected-request
                {:tenant-id (:tenant-id ctx)
                 :reviewer-id reviewer-id
                 :ontology-id ontology-id
                 :run-id run-id
                 :question-id question-id
                 :action :ontology/declare-competency-question-unanswerable}
                authorization-calls (atom [])
                recording-capability
                (fn [label decision]
                  (fn [request]
                    (swap! authorization-calls conj [label request])
                    decision))
                exact-capability
                (fn [label expected]
                  (fn [request]
                    (swap! authorization-calls conj [label request])
                    (= expected request)))
                trusted-base
                (assoc ctx
                       :reviewer-id reviewer-id
                       :ontology/question-review-now (constantly decided-at))
                baseline (review-observation ctx run-id question-id)
                question-before (:question baseline)

                missing-reviewer
                (ontology/declare-competency-question-unanswerable!
                 (assoc ctx
                        :ontology-review-authorized?
                        (recording-capability :missing-reviewer true))
                 command)
                after-missing-reviewer
                (review-observation ctx run-id question-id)

                missing-capability
                (ontology/declare-competency-question-unanswerable!
                 trusted-base command)
                after-missing-capability
                (review-observation ctx run-id question-id)

                false-capability
                (ontology/declare-competency-question-unanswerable!
                 (assoc trusted-base :ontology-review-authorized?
                        (recording-capability :false false))
                 command)
                after-false (review-observation ctx run-id question-id)

                nontrue-capability
                (ontology/declare-competency-question-unanswerable!
                 (assoc trusted-base :ontology-review-authorized?
                        (recording-capability :nontrue :authorized))
                 command)
                after-nontrue (review-observation ctx run-id question-id)

                wrong-action-capability
                (ontology/declare-competency-question-unanswerable!
                 (assoc trusted-base :ontology-review-authorized?
                        (exact-capability
                         :wrong-action
                         (assoc expected-request :action
                                :ontology/close-unanswerable-competency-question)))
                 command)
                after-wrong-action (review-observation ctx run-id question-id)

                wrong-context-capability
                (ontology/declare-competency-question-unanswerable!
                 (assoc trusted-base :ontology-review-authorized?
                        (exact-capability
                         :wrong-context
                         (assoc expected-request :question-id
                                (ownership/stable-uuid [seed :other-question]))))
                 command)
                after-wrong-context (review-observation ctx run-id question-id)

                caller-authored-results
                (mapv
                 (fn [[field value]]
                   (ontology/declare-competency-question-unanswerable!
                    (assoc trusted-base :ontology-review-authorized?
                           (recording-capability [:caller-authored field] true))
                    (assoc command field value)))
                 [[:reviewer (ownership/stable-uuid [seed :forged-reviewer])]
                  [:reviewer-id (ownership/stable-uuid [seed :forged-reviewer-id])]
                  [:action :ontology/close-unanswerable-competency-question]])
                after-caller-authored
                (review-observation ctx run-id question-id)
                rejected
                [missing-reviewer missing-capability false-capability
                 nontrue-capability wrong-action-capability
                 wrong-context-capability]
                rejection-observations
                [after-missing-reviewer after-missing-capability after-false
                 after-nontrue after-wrong-action after-wrong-context
                 after-caller-authored]

                authorized-ctx
                (assoc trusted-base :ontology-review-authorized?
                       (exact-capability :authorized expected-request))
                success
                (ontology/declare-competency-question-unanswerable!
                 authorized-ctx command)
                events-after (h/read-all-events ctx)
                appended-events
                (subvec events-after (count (:events baseline)))
                review-event
                (one-matching #(= review-event-type (:event/type %))
                              appended-events)
                question-after
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                run-after (ontology/get-evolver-run ctx run-id)
                nested-question
                (one-matching #(= question-id (:question-id %))
                              (:questions run-after))
                replayed-question
                (replay-question events-after run-id question-id)
                review-decision
                (one-matching #(= decision-id (:decision-id %))
                              (:review-decisions question-after))]
            ;; This is an otherwise-lawful open, run-owned Question with no
            ;; Producer path that could mask an authorization rejection.
            (is (= run-id (:run question-before)))
            (is (nil? (:answerable-by-landed-graph question-before)))
            (is (empty? (:producers question-before)))
            (is (empty? (:producer-catalogs question-before)))
            (is (empty? (:review-decisions question-before)))

            ;; Missing authority and every non-true or mismatched trusted
            ;; decision are forbidden. Closed command input rejects caller-
            ;; authored reviewer/action fields before the capability is called.
            (is (every? #(= ::anom/forbidden (::anom/category %)) rejected)
                (pr-str rejected))
            (is (every? #(= ::anom/incorrect (::anom/category %))
                        caller-authored-results)
                (pr-str caller-authored-results))
            (is (every? #(= baseline %) rejection-observations)
                "every reject preserves raw facts, public live/nested state, replay, and neighbors")
            (is (= [[:false expected-request]
                    [:nontrue expected-request]
                    [:wrong-action expected-request]
                    [:wrong-context expected-request]
                    [:authorized expected-request]]
                   @authorization-calls)
                "only schema-valid contexts call the capability, exactly once each")

            ;; Changing only trusted reviewer/capability context to an exact
            ;; true decision admits one immutable Review account.
            (is (nil? (::anom/category success)) (pr-str success))
            (is (= {:decision-id decision-id
                    :run-id run-id
                    :question-id question-id
                    :reviewer reviewer-id
                    :decision :unanswerable
                    :reason reason
                    :decided-at decided-at
                    :answerable-by-landed-graph false
                    :replayed? false}
                   (dissoc success :events)))
            (is (= [review-event-type :grain/tx]
                   (mapv :event/type appended-events)))
            (is (= {:decision-id decision-id
                    :run-id run-id
                    :ontology-id ontology-id
                    :question-id question-id
                    :reviewer reviewer-id
                    :decision :unanswerable
                    :reason reason
                    :decided-at decided-at
                    :answerable-by-landed-graph false}
                   (select-keys
                    review-event
                    [:decision-id :run-id :ontology-id :question-id :reviewer
                     :decision :reason :decided-at
                     :answerable-by-landed-graph])))
            (is (= (dissoc review-event :event/id :event/timestamp)
                   (exactly-one (:events success))))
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
            (is (= [false false false false]
                   [(:answerable-by-landed-graph success)
                    (:answerable-by-landed-graph question-after)
                    (:answerable-by-landed-graph nested-question)
                    (:answerable-by-landed-graph replayed-question)]))
            (is (= (:events baseline)
                   (subvec events-after 0 (count (:events baseline)))))
            (is (= (dissoc question-before
                           :review-decisions :answerable-by-landed-graph)
                   (dissoc question-after
                           :review-decisions :answerable-by-landed-graph)
                   (dissoc nested-question
                           :review-decisions :answerable-by-landed-graph)
                   (dissoc replayed-question
                           :review-decisions :answerable-by-landed-graph)))
            (is (= (dissoc (:run baseline) :questions)
                   (dissoc run-after :questions)))
            (is (= (:reservations baseline)
                   (ontology/get-budget-reservations ctx run-id))))
          (finally
            (ownership/release-run! scenario)))))))
