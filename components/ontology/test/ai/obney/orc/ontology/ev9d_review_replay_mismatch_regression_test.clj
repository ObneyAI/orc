(ns ai.obney.orc.ontology.ev9d-review-replay-mismatch-regression-test
  "DET-E2E-217 public Grain tracer for Replay failure .1: an existing Review
   decision identity replays only when its complete immutable tuple matches.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.event-store-v3.interface :as event-store]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Exact obligation propagated by this tracer:
;; - rule-failure.ReplayCompetencyQuestionUnanswerableReviewDecision.1
;;
;; Record's duplicate-identity guard, exact Replay success, the Review identity
;; invariant and post-close fences are separate obligations and receive no
;; credit here.

(def review-event-type
  :ontology/competency-question-unanswerable-review-decision-recorded)

(def review-command-keys
  #{:command/id :run-id :question-id :reason})

(defn- exactly-one [values]
  (when (= 1 (count values))
    (first values)))

(defn- matching-question [questions question-id]
  (exactly-one (filterv #(= question-id (:question-id %)) questions)))

(defn- replayed-question [events run-id question-id]
  (matching-question
   (get (reduce read-models/question-evidence* {} events) run-id)
   question-id))

(defn- run-snapshot [ctx events run-id question-id]
  (let [run (ontology/get-evolver-run ctx run-id)]
    {:run run
     :questions (ontology/get-evolution-competency-questions ctx run-id)
     :question (ontology/get-evolution-competency-question
                ctx run-id question-id)
     :nested-question (matching-question (:questions run) question-id)
     :replayed-question (replayed-question events run-id question-id)
     :reservations (ontology/get-budget-reservations ctx run-id)}))

(defn- global-snapshot [ctx coordinates]
  (let [events (vec (h/read-all-events ctx))]
    {:events events
     :runs
     (into {}
           (map (fn [[run-id question-id]]
                  [run-id (run-snapshot ctx events run-id question-id)]))
           coordinates)}))

(defn- question-views [snapshot run-id]
  (let [{:keys [question nested-question replayed-question questions]}
        (get-in snapshot [:runs run-id])
        question-id (:question-id question)]
    [question
     (matching-question questions question-id)
     nested-question
     replayed-question]))

(defn- hostile-replay-context [ctx reviewer-id]
  (assoc ctx
         :reviewer-id reviewer-id
         :ontology-review-authorized?
         #(throw (ex-info "mutable authorization consulted" {:request %}))
         :ontology/question-review-now
         #(throw (ex-info "mutable decision clock consulted" {}))
         :ontology/before-question-review-append!
         #(throw (ex-info "append hook consulted" {}))))

(defn- invoke-with-read-audit [original-read requests ctx command]
  (with-redefs
   [event-store/read
    (fn [store request]
      (swap! requests conj request)
      (original-read store request))]
    (ontology/declare-competency-question-unanswerable! ctx command)))

(deftest existing-review-identity-rejects-every-changed-immutable-tuple
  (testing "Replay mismatch is immutable-first, exact and effect-free"
    (h/with-async-test-context [ctx]
      (let [seed "ev9d-review-replay-mismatch"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "DET-E2E-217 exact Review replay tuple"
                   :scope :custom}))
            original-scenario
            (ownership/start-run! ctx fixture ontology-id (str seed "-original"))
            other-scenario
            (ownership/start-run! ctx fixture ontology-id (str seed "-other"))]
        (try
          (let [original-run-id (:run-id original-scenario)
                original-question-id
                (get-in original-scenario [:question :question-id])
                other-run-id (:run-id other-scenario)
                other-question-id (get-in other-scenario [:question :question-id])
                coordinates
                [[original-run-id original-question-id]
                 [other-run-id other-question-id]]
                decision-id (ownership/stable-uuid [seed :decision])
                reviewer-id (ownership/stable-uuid [seed :reviewer])
                other-reviewer-id
                (ownership/stable-uuid [seed :other-reviewer])
                reason "  The graph cannot answer this Question.  "
                other-reason "  The graph cannot answer this Question. "
                command {:command/id decision-id
                         :run-id original-run-id
                         :question-id original-question-id
                         :reason reason}
                first-auth-requests (atom [])
                first-clock-calls (atom 0)
                first-append-calls (atom 0)
                first-context
                (assoc ctx
                       :reviewer-id reviewer-id
                       :ontology-review-authorized?
                       (fn [request]
                         (swap! first-auth-requests conj request)
                         true)
                       :ontology/question-review-now
                       (fn []
                         (swap! first-clock-calls inc)
                         "2059-04-05T06:07:08Z")
                       :ontology/before-question-review-append!
                       #(swap! first-append-calls inc))
                before-first (global-snapshot ctx coordinates)
                first-result
                (ontology/declare-competency-question-unanswerable!
                 first-context command)
                after-first (global-snapshot ctx coordinates)
                original-read event-store/read
                coordinate-read-requests (atom [])
                reviewer-read-requests (atom [])
                reason-read-requests (atom [])
                exact-read-requests (atom [])
                changed-coordinate-result
                (invoke-with-read-audit
                 original-read coordinate-read-requests
                 (hostile-replay-context ctx reviewer-id)
                 (assoc command
                        :run-id other-run-id
                        :question-id other-question-id))
                after-coordinate-mismatch (global-snapshot ctx coordinates)
                changed-reviewer-result
                (invoke-with-read-audit
                 original-read reviewer-read-requests
                 (hostile-replay-context ctx other-reviewer-id)
                 command)
                after-reviewer-mismatch (global-snapshot ctx coordinates)
                changed-reason-result
                (invoke-with-read-audit
                 original-read reason-read-requests
                 (hostile-replay-context ctx reviewer-id)
                 (assoc command :reason other-reason))
                after-reason-mismatch (global-snapshot ctx coordinates)
                exact-replay-result
                (invoke-with-read-audit
                 original-read exact-read-requests
                 (hostile-replay-context ctx reviewer-id)
                 command)
                after-exact-replay (global-snapshot ctx coordinates)
                caller-decision-result
                (ontology/declare-competency-question-unanswerable!
                 (hostile-replay-context ctx reviewer-id)
                 (assoc command :decision :answerable))
                caller-action-result
                (ontology/declare-competency-question-unanswerable!
                 (hostile-replay-context ctx reviewer-id)
                 (assoc command :action :ontology/close-competency-question))
                final-snapshot (global-snapshot ctx coordinates)
                review-events
                (filterv #(= review-event-type (:event/type %))
                         (:events final-snapshot))
                expected-read-request
                {:tenant-id (:tenant-id ctx)
                 :types #{review-event-type}}
                stored-decision
                (exactly-one
                 (:review-decisions
                  (get-in after-first
                          [:runs original-run-id :question])))]
            ;; The first public Review establishes the immutable account. The
            ;; distinct public run/Question remains a lawful open coordinate.
            (is (= review-command-keys (set (keys command))))
            (is (nil? (::anom/category first-result)) (pr-str first-result))
            (is (= false (:replayed? first-result)))
            (is (= [1 1 1]
                   [(count @first-auth-requests)
                    @first-clock-calls
                    @first-append-calls]))
            (is (= {:decision-id decision-id
                    :run original-run-id
                    :question original-question-id
                    :reviewer reviewer-id
                    :decision :unanswerable
                    :reason reason
                    :decided-at "2059-04-05T06:07:08Z"}
                   stored-decision))
            (is (= [false false false false]
                   (mapv :answerable-by-landed-graph
                         (question-views after-first original-run-id))))
            (is (= [nil nil nil nil]
                   (mapv :answerable-by-landed-graph
                         (question-views after-first other-run-id))))
            (is (not= before-first after-first))

            ;; Each one-dimensional immutable mismatch conflicts after only the
            ;; tenant-scoped Review-fact read. No mutable Question eligibility,
            ;; authorization, clock, hook or append path is reached.
            (doseq [result [changed-coordinate-result
                            changed-reviewer-result
                            changed-reason-result]]
              (is (= ::anom/conflict (::anom/category result))
                  (pr-str result)))
            (is (= [[expected-read-request]
                    [expected-read-request]
                    [expected-read-request]]
                   [@coordinate-read-requests
                    @reviewer-read-requests
                    @reason-read-requests]))
            (is (= after-first after-coordinate-mismatch
                   after-reviewer-mismatch after-reason-mismatch))

            ;; The byte-distinct reason is not normalized into an exact match,
            ;; and the public boundary cannot author Replay's server-fixed
            ;; decision/action dimension.
            (is (not= reason other-reason))
            (is (= ::anom/incorrect (::anom/category caller-decision-result))
                (pr-str caller-decision-result))
            (is (= ::anom/incorrect (::anom/category caller-action-result))
                (pr-str caller-action-result))

            ;; The unchanged tuple is the control: it returns the stored account
            ;; as an effect-free Replay through the same immutable-only router.
            (is (nil? (::anom/category exact-replay-result))
                (pr-str exact-replay-result))
            (is (= (-> first-result
                       (assoc :replayed? true :events []))
                   exact-replay-result))
            (is (= [expected-read-request] @exact-read-requests))
            (is (= after-first after-exact-replay final-snapshot))

            ;; Global raw history and every public live/list/nested/rebuilt view
            ;; retain the first decision, the open neighboring Question and all
            ;; run and reservation neighbors exactly.
            (is (= 1 (count review-events)))
            (is (= decision-id (:decision-id (exactly-one review-events))))
            (is (= [stored-decision stored-decision
                    stored-decision stored-decision]
                   (mapv (comp exactly-one :review-decisions)
                         (question-views final-snapshot original-run-id))))
            (is (every? (comp empty? :review-decisions)
                        (question-views final-snapshot other-run-id))))
          (finally
            (ownership/release-run! original-scenario)
            (ownership/release-run! other-scenario)))))))
