(ns ai.obney.orc.ontology.ev9d-review-exact-replay-regression-test
  "DET-E2E-216 public Grain tracer for exact ReviewDecision replay.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Exact obligation propagated by this tracer:
;; - rule-success.ReplayCompetencyQuestionUnanswerableReviewDecision
;;
;; Changed-tuple replay rejection, concurrent delivery, the identity invariant,
;; and post-close fences remain separate obligations and receive no credit here.

(def review-event-type
  :ontology/competency-question-unanswerable-review-decision-recorded)

(defn- exactly-one [values]
  (when (= 1 (count values))
    (first values)))

(defn- matching-question [questions question-id]
  (exactly-one (filterv #(= question-id (:question-id %)) questions)))

(defn- replayed-question [events run-id question-id]
  (matching-question
   (get (reduce read-models/question-evidence* {} events) run-id)
   question-id))

(defn- public-snapshot [ctx run-id question-id]
  (let [events (vec (h/read-all-events ctx))
        run (ontology/get-evolver-run ctx run-id)]
    {:events events
     :run run
     :questions (ontology/get-evolution-competency-questions ctx run-id)
     :question (ontology/get-evolution-competency-question
                ctx run-id question-id)
     :replayed-question (replayed-question events run-id question-id)
     :reservations (ontology/get-budget-reservations ctx run-id)}))

(defn- question-views [{:keys [run questions question replayed-question]}
                       question-id]
  [question
   (matching-question questions question-id)
   (matching-question (:questions run) question-id)
   replayed-question])

(deftest exact-review-decision-retry-returns-the-stored-decision-as-a-no-op
  (testing "same immutable Review tuple replays without mutable effects"
    (h/with-async-test-context [ctx]
      (let [seed "ev9d-review-exact-replay"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9D exact ReviewDecision replay"
                   :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                reviewer-id (ownership/stable-uuid [seed :trusted-reviewer])
                decision-id (ownership/stable-uuid [seed :decision])
                decided-at "2042-10-19T20:21:22Z"
                reason "Exact immutable rationale retained for replay."
                command {:command/id decision-id
                         :run-id run-id
                         :question-id question-id
                         :reason reason}
                authorization-requests (atom [])
                clock-calls (atom 0)
                append-calls (atom 0)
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
                         decided-at)
                       :ontology/before-question-review-append!
                       (fn [] (swap! append-calls inc)))
                expected-authorization
                {:tenant-id (:tenant-id ctx)
                 :reviewer-id reviewer-id
                 :ontology-id ontology-id
                 :run-id run-id
                 :question-id question-id
                 :action :ontology/declare-competency-question-unanswerable}
                first-result
                (ontology/declare-competency-question-unanswerable!
                 authorized-ctx command)
                after-first (public-snapshot ctx run-id question-id)
                decision-event
                (exactly-one
                 (filterv #(and (= review-event-type (:event/type %))
                                (= decision-id (:decision-id %)))
                          (:events after-first)))
                stored-decision
                (exactly-one
                 (:review-decisions
                  (ontology/get-evolution-competency-question
                   ctx run-id question-id)))
                effects-after-first
                {:authorization-requests @authorization-requests
                 :clock-calls @clock-calls
                 :append-calls @append-calls}
                retry-result
                (ontology/declare-competency-question-unanswerable!
                 authorized-ctx command)
                after-retry (public-snapshot ctx run-id question-id)
                expected-replay-result
                {:decision-id decision-id
                 :run-id run-id
                 :question-id question-id
                 :reviewer reviewer-id
                 :decision :unanswerable
                 :reason reason
                 :decided-at decided-at
                 :answerable-by-landed-graph false
                 :replayed? true
                 :events []}
                views-after-retry
                (question-views after-retry question-id)]
            ;; The first authorized request establishes the sole immutable
            ;; decision and all public projections agree on its exact body.
            (is (nil? (::anom/category first-result)) (pr-str first-result))
            (is (= false (:replayed? first-result)))
            (is (= {:authorization-requests [expected-authorization]
                    :clock-calls 1
                    :append-calls 1}
                   effects-after-first))
            (is (= {:decision-id decision-id
                    :run run-id
                    :question question-id
                    :reviewer reviewer-id
                    :decision :unanswerable
                    :reason reason
                    :decided-at decided-at}
                   stored-decision))
            (is (= decided-at (:decided-at decision-event)))
            (is (= [stored-decision stored-decision
                    stored-decision stored-decision]
                   (mapv (comp exactly-one :review-decisions)
                         (question-views after-first question-id))))

            ;; The exact retry is routed from immutable evidence before any
            ;; mutable authorization, time or append capability is consulted.
            ;; Its public result is the stored account with an explicit replay
            ;; marker and no appendable events.
            (is (nil? (::anom/category retry-result)) (pr-str retry-result))
            (is (= expected-replay-result retry-result))
            (is (= stored-decision
                   {:decision-id (:decision-id retry-result)
                    :run (:run-id retry-result)
                    :question (:question-id retry-result)
                    :reviewer (:reviewer retry-result)
                    :decision (:decision retry-result)
                    :reason (:reason retry-result)
                    :decided-at (:decided-at retry-result)}))
            (is (= 1 (count @authorization-requests))
                "replay must not re-read mutable authorization state")
            (is (= 1 @clock-calls)
                "replay must return the stored decision time")
            (is (= 1 @append-calls)
                "replay must not cross the append seam")

            ;; No-op means byte-for-value preservation of the entire tenant
            ;; history and every live/list/run-nested/rebuilt Question view,
            ;; including all neighboring run and reservation state.
            (is (= after-first after-retry))
            (is (apply = views-after-retry))
            (is (= [false false false false]
                   (mapv :answerable-by-landed-graph views-after-retry)))
            (is (= [decision-id decision-id decision-id decision-id]
                   (mapv (comp :decision-id exactly-one :review-decisions)
                         views-after-retry)))
            (is (= 1
                   (count
                    (filter #(= review-event-type (:event/type %))
                            (:events after-retry)))))
            (is (= 1
                   (count
                    (filter #(= decision-id (:decision-id %))
                            (:events after-retry))))))
          (finally
            (ownership/release-run! scenario)))))))
