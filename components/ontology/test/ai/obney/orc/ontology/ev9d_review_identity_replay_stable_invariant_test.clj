(ns ai.obney.orc.ontology.ev9d-review-identity-replay-stable-invariant-test
  "DET-E2E-218 public Grain tracer for the tenant-scoped ReviewDecision
   replay-stability invariant.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.util.concurrent CountDownLatch TimeUnit)))

;; Exact obligation propagated by this tracer:
;; - invariant.CompetencyQuestionReviewIdentityIsReplayStable
;;
;; Record identity exclusion, exact Replay success/mismatch and post-close
;; fences are controls. They receive no additional obligation credit here.

(def review-event-type
  :ontology/competency-question-unanswerable-review-decision-recorded)

(defn- exactly-one [values]
  (when (= 1 (count values))
    (first values)))

(defn- review-events [ctx]
  (filterv #(= review-event-type (:event/type %))
           (h/read-all-events ctx)))

(defn- matching-question [questions question-id]
  (exactly-one (filterv #(= question-id (:question-id %)) questions)))

(defn- durable-question [events run-id question-id]
  (matching-question
   (get (reduce read-models/question-evidence* {} events) run-id)
   question-id))

(defn- question-views [ctx run-id question-id]
  (let [events (vec (h/read-all-events ctx))
        run (ontology/get-evolver-run ctx run-id)]
    [(ontology/get-evolution-competency-question ctx run-id question-id)
     (matching-question
      (ontology/get-evolution-competency-questions ctx run-id)
      question-id)
     (matching-question (:questions run) question-id)
     (durable-question events run-id question-id)]))

(defn- review-entity [event]
  (select-keys event
               [:decision-id :run-id :question-id :reviewer
                :decision :reason :decided-at]))

(defn- projected-entity [decision]
  {:decision-id (:decision-id decision)
   :run-id (:run decision)
   :question-id (:question decision)
   :reviewer (:reviewer decision)
   :decision (:decision decision)
   :reason (:reason decision)
   :decided-at (:decided-at decision)})

(defn- replay-stable-identities? [entities]
  (every?
   true?
   (for [a entities
         b entities
         :when (not= a b)]
     (not= (:decision-id a) (:decision-id b)))))

(defn- review-context [ctx reviewer-id decided-at]
  (assoc ctx
         :reviewer-id reviewer-id
         :ontology-review-authorized? (constantly true)
         :ontology/question-review-now (constantly decided-at)))

(defn- review-command [scenario decision-id reason]
  {:command/id decision-id
   :run-id (:run-id scenario)
   :question-id (get-in scenario [:question :question-id])
   :reason reason})

(defn- concurrent-results [ctx-a command-a ctx-b command-b]
  (let [entered (CountDownLatch. 2)
        release (CountDownLatch. 1)
        hook #(do (.countDown entered)
                  (.await release 30 TimeUnit/SECONDS))
        result-a
        (future
          (ontology/declare-competency-question-unanswerable!
           (assoc ctx-a :ontology/before-question-review-append! hook)
           command-a))
        result-b
        (future
          (ontology/declare-competency-question-unanswerable!
           (assoc ctx-b :ontology/before-question-review-append! hook)
           command-b))]
    (is (.await entered 10 TimeUnit/SECONDS)
        "both candidates must select their pre-append snapshots")
    (.countDown release)
    [(deref result-a 30000 ::timeout)
     (deref result-b 30000 ::timeout)]))

(defn- assert-projection-agreement! [ctx coordinates expected-events]
  (doseq [[run-id question-id] coordinates]
    (let [views (question-views ctx run-id question-id)
          expected
          (->> expected-events
               (filter #(and (= run-id (:run-id %))
                             (= question-id (:question-id %))))
               (mapv review-entity))]
      (is (apply = views)
          "live detail, list, run-nested and durable replay Questions agree")
      (is (= expected
             (mapv projected-entity (:review-decisions (first views))))
          "each projection retains the exact durable ReviewDecision entity"))))

(deftest review-decision-identities-are-replay-stable-within-each-tenant
  (testing "all distinct ReviewDecision entities in a tenant have distinct IDs"
    (h/with-async-test-context [tenant-a]
      (let [seed "ev9d-review-identity-replay-stable"
            fixture (ownership/publish-fixtures! tenant-a seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              tenant-a {:command/id (ownership/stable-uuid [seed :ontology])
                        :name "DET-E2E-218 Review identity invariant"
                        :scope :custom}))
            scenario-a
            (ownership/start-run! tenant-a fixture ontology-id [seed :a])
            scenario-b
            (ownership/start-run! tenant-a fixture ontology-id [seed :b])]
        (try
          (let [shared-id (ownership/stable-uuid [seed :shared-decision])
                fresh-id (ownership/stable-uuid [seed :fresh-decision])
                reviewer-a (ownership/stable-uuid [seed :reviewer-a])
                reviewer-b (ownership/stable-uuid [seed :reviewer-b])
                ctx-a (review-context tenant-a reviewer-a
                                      "2060-01-02T03:04:05Z")
                ctx-b (review-context tenant-a reviewer-b
                                      "2060-01-03T03:04:05Z")
                command-a
                (review-command scenario-a shared-id
                                "Question A is unanswerable by the landed graph.")
                command-b
                (review-command scenario-b shared-id
                                "Question B is unanswerable by the landed graph.")
                race-results (concurrent-results ctx-a command-a ctx-b command-b)
                winner (exactly-one
                        (filterv #(nil? (::anom/category %)) race-results))
                loser-result (exactly-one
                              (filterv #(some? (::anom/category %)) race-results))
                winner-context
                (if (= (:run-id scenario-a) (:run-id winner)) ctx-a ctx-b)
                loser-context
                (if (= (:run-id scenario-a) (:run-id winner)) ctx-b ctx-a)
                winner-command
                (if (= (:run-id scenario-a) (:run-id winner)) command-a command-b)
                loser-command
                (assoc (if (= (:run-id scenario-a) (:run-id winner))
                         command-b command-a)
                       :command/id fresh-id)
                fresh-result
                (ontology/declare-competency-question-unanswerable!
                 loser-context loser-command)
                after-fresh (review-events tenant-a)
                exact-replay
                (ontology/declare-competency-question-unanswerable!
                 (-> winner-context
                     (dissoc :ontology-review-authorized?
                             :ontology/question-review-now)
                     (assoc :ontology/before-question-review-append!
                            #(throw (ex-info "replay appended" {}))))
                 winner-command)
                final-a-events (review-events tenant-a)
                final-a-entities (mapv review-entity final-a-events)
                coordinates-a
                [[(:run-id scenario-a)
                  (get-in scenario-a [:question :question-id])]
                 [(:run-id scenario-b)
                  (get-in scenario-b [:question :question-id])]]]
            (is (= {nil 1 ::anom/conflict 1}
                   (frequencies (map ::anom/category race-results)))
                (pr-str race-results))
            (is (= ::anom/conflict (::anom/category loser-result))
                (pr-str loser-result))
            (is (nil? (::anom/category fresh-result)) (pr-str fresh-result))
            (is (= fresh-id (:decision-id fresh-result)))
            (is (= 2 (count after-fresh)))
            (is (= #{shared-id fresh-id}
                   (set (map :decision-id after-fresh))))

            (is (nil? (::anom/category exact-replay))
                (pr-str exact-replay))
            (is (= true (:replayed? exact-replay)))
            (is (= [] (:events exact-replay)))
            (is (= (:decision-id winner) (:decision-id exact-replay)))
            (is (= (:run-id winner) (:run-id exact-replay)))
            (is (= (:question-id winner) (:question-id exact-replay)))
            (is (= after-fresh final-a-events)
                "exact replay cannot create a new invariant participant")

            ;; This is the propagated invariant oracle, evaluated over every
            ;; durable ReviewDecision fact visible in tenant A.
            (is (= (count final-a-entities)
                   (count (distinct final-a-entities))))
            (is (= (count final-a-entities)
                   (count (distinct (map :decision-id final-a-entities)))))
            (is (replay-stable-identities? final-a-entities))
            (let [[first-entity second-entity] final-a-entities
                  duplicate-id-control
                  [first-entity
                   (assoc second-entity
                          :decision-id (:decision-id first-entity))]]
              (is (not= first-entity (second duplicate-id-control)))
              (is (false? (replay-stable-identities?
                           duplicate-id-control))
                  "the pairwise invariant oracle rejects distinct entities sharing one ID"))
            (assert-projection-agreement!
             tenant-a coordinates-a final-a-events)

            ;; Tenant identity scopes the quantified set. An independently
            ;; authorized runtime points at the same physical store and may
            ;; reuse tenant A's stable identity without observing A's entities.
            (let [tenant-b-id (ownership/stable-uuid [seed :tenant-b])]
              (h/with-async-test-context
                [tenant-b-base {:context {:tenant-id tenant-b-id}}]
                (let [tenant-b
                      (assoc tenant-b-base :event-store (:event-store tenant-a))
                      tenant-b-seed (str seed "-tenant-b")
                      fixture-b (ownership/publish-fixtures! tenant-b tenant-b-seed)
                      ontology-b
                      (:ontology-id
                       (ontology/create-ontology!
                        tenant-b
                        {:command/id
                         (ownership/stable-uuid [tenant-b-seed :ontology])
                         :name "DET-E2E-218 tenant B Review identity"
                         :scope :custom}))
                      scenario-b-tenant
                      (ownership/start-run! tenant-b fixture-b ontology-b
                                            tenant-b-seed)]
                  (try
                    (let [reviewer-b-tenant
                          (ownership/stable-uuid [tenant-b-seed :reviewer])
                          command-b-tenant
                          (review-command
                           scenario-b-tenant shared-id
                           "Tenant B independently finds its Question unanswerable.")
                          result-b-tenant
                          (ontology/declare-competency-question-unanswerable!
                           (review-context tenant-b reviewer-b-tenant
                                           "2060-02-03T04:05:06Z")
                           command-b-tenant)
                          tenant-b-events (review-events tenant-b)
                          tenant-b-entities (mapv review-entity tenant-b-events)]
                      (is (not= (:tenant-id tenant-a) (:tenant-id tenant-b)))
                      (is (empty? (review-events tenant-b-base))
                          "tenant B's original independent store is not the oracle")
                      (is (nil? (::anom/category result-b-tenant))
                          (pr-str result-b-tenant))
                      (is (= [shared-id]
                             (mapv :decision-id tenant-b-events)))
                      (is (= #{shared-id fresh-id}
                             (set (map :decision-id (review-events tenant-a))))
                          "tenant B cannot change tenant A's quantified set")
                      (is (replay-stable-identities? tenant-b-entities))
                      (assert-projection-agreement!
                       tenant-b
                       [[(:run-id scenario-b-tenant)
                         (get-in scenario-b-tenant [:question :question-id])]]
                       tenant-b-events))
                    (finally
                      (ownership/release-run! scenario-b-tenant)))))))
          (finally
            (ownership/release-run! scenario-a)
            (ownership/release-run! scenario-b)))))))
