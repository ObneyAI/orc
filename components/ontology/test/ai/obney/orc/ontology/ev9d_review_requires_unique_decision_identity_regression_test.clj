(ns ai.obney.orc.ontology.ev9d-review-requires-unique-decision-identity-regression-test
  "DET-E2E-214 public Grain tracer for Review failure .6: a decision identity
   already recorded for another Question cannot create a second ReviewDecision."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.RecordCompetencyQuestionUnanswerableReviewDecision.6
;;
;; Exact replay and changed-tuple replay rejection remain separate Replay-rule
;; obligations. This tracer credits only Record's first-write identity exclusion.

(def review-event
  :ontology/competency-question-unanswerable-review-decision-recorded)

(defn- exactly-one [values]
  (when (= 1 (count values)) (first values)))

(defn- one-matching [pred values]
  (exactly-one (filterv pred values)))

(defn- replay-question [events run-id question-id]
  (one-matching #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events)
                     run-id)))

(defn- public-snapshot [ctx run-id question-id]
  (let [events (vec (h/read-all-events ctx))
        run (ontology/get-evolver-run ctx run-id)]
    {:events events
     :run run
     :questions (ontology/get-evolution-competency-questions ctx run-id)
     :question (ontology/get-evolution-competency-question
                ctx run-id question-id)
     :replayed-question (replay-question events run-id question-id)
     :reservations (ontology/get-budget-reservations ctx run-id)}))

(defn- question-views [{:keys [run questions question replayed-question]}
                       question-id]
  [question
   (one-matching #(= question-id (:question-id %)) questions)
   (one-matching #(= question-id (:question-id %)) (:questions run))
   replayed-question])

(defn- review-events [snapshot]
  (filterv #(= review-event (:event/type %)) (:events snapshot)))

(defn- expected-authorization [ctx reviewer-id ontology-id run-id question-id]
  {:tenant-id (:tenant-id ctx)
   :reviewer-id reviewer-id
   :ontology-id ontology-id
   :run-id run-id
   :question-id question-id
   :action :ontology/declare-competency-question-unanswerable})

(defn- review-ctx
  [ctx reviewer-id expected-request decided-at requests clock-calls append-calls]
  (assoc ctx
         :reviewer-id reviewer-id
         :ontology-review-authorized?
         (fn [request]
           (swap! requests conj request)
           (= expected-request request))
         :ontology/question-review-now
         (fn []
           (swap! clock-calls inc)
           decided-at)
         :ontology/before-question-review-append!
         (fn [] (swap! append-calls inc))))

(deftest recorded-decision-identity-cannot-create-a-second-review-decision
  (testing "tenant-wide decision identity excludes a second first write"
    (h/with-async-test-context [ctx]
      (let [seed "ev9d-review-unique-decision-identity"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "DET-E2E-214 unique Review decision identity"
                   :scope :custom}))
            first-scenario
            (ownership/start-run! ctx fixture ontology-id (str seed "-first"))
            second-scenario
            (ownership/start-run! ctx fixture ontology-id (str seed "-second"))]
        (try
          (let [first-run-id (:run-id first-scenario)
                first-question-id
                (get-in first-scenario [:question :question-id])
                second-run-id (:run-id second-scenario)
                second-question-id
                (get-in second-scenario [:question :question-id])
                shared-decision-id
                (ownership/stable-uuid [seed :shared-decision])
                fresh-decision-id
                (ownership/stable-uuid [seed :fresh-decision])
                first-reviewer (ownership/stable-uuid [seed :reviewer-a])
                second-reviewer (ownership/stable-uuid [seed :reviewer-b])
                first-reason
                "Reviewer A found the first Question unanswerable."
                second-reason
                "Reviewer B found the second Question unanswerable."
                first-requests (atom [])
                conflict-requests (atom [])
                control-requests (atom [])
                first-clocks (atom 0)
                conflict-clocks (atom 0)
                control-clocks (atom 0)
                first-appends (atom 0)
                conflict-appends (atom 0)
                control-appends (atom 0)
                first-ctx
                (review-ctx
                 ctx first-reviewer
                 (expected-authorization ctx first-reviewer ontology-id
                                         first-run-id first-question-id)
                 "2051-07-08T09:10:11Z"
                 first-requests first-clocks first-appends)
                conflict-ctx
                (review-ctx
                 ctx second-reviewer
                 (expected-authorization ctx second-reviewer ontology-id
                                         second-run-id second-question-id)
                 "2051-07-09T09:10:11Z"
                 conflict-requests conflict-clocks conflict-appends)
                control-ctx
                (review-ctx
                 ctx second-reviewer
                 (expected-authorization ctx second-reviewer ontology-id
                                         second-run-id second-question-id)
                 "2051-07-09T09:10:11Z"
                 control-requests control-clocks control-appends)
                first-command
                {:command/id shared-decision-id
                 :run-id first-run-id
                 :question-id first-question-id
                 :reason first-reason}
                conflicting-command
                {:command/id shared-decision-id
                 :run-id second-run-id
                 :question-id second-question-id
                 :reason second-reason}
                control-command
                (assoc conflicting-command :command/id fresh-decision-id)
                first-before
                (public-snapshot ctx first-run-id first-question-id)
                second-before
                (public-snapshot ctx second-run-id second-question-id)
                first-result
                (ontology/declare-competency-question-unanswerable!
                 first-ctx first-command)
                first-after
                (public-snapshot ctx first-run-id first-question-id)
                second-before-conflict
                (public-snapshot ctx second-run-id second-question-id)
                conflict-result
                (ontology/declare-competency-question-unanswerable!
                 conflict-ctx conflicting-command)
                first-after-conflict
                (public-snapshot ctx first-run-id first-question-id)
                second-after-conflict
                (public-snapshot ctx second-run-id second-question-id)
                control-result
                (ontology/declare-competency-question-unanswerable!
                 control-ctx control-command)
                first-final
                (public-snapshot ctx first-run-id first-question-id)
                second-final
                (public-snapshot ctx second-run-id second-question-id)
                all-review-events (review-events second-final)
                shared-events
                (filterv #(= shared-decision-id (:decision-id %))
                         all-review-events)
                fresh-events
                (filterv #(= fresh-decision-id (:decision-id %))
                         all-review-events)]
            ;; Both Questions begin as otherwise-lawful Record candidates. The
            ;; conflicting request changes run, Question, trusted reviewer and
            ;; reason; only its decision identity was already recorded.
            (doseq [[snapshot question-id]
                    [[first-before first-question-id]
                     [second-before second-question-id]
                     [second-before-conflict second-question-id]]]
              (let [views (question-views snapshot question-id)]
                (is (apply = views))
                (is (every? #(nil? (:answerable-by-landed-graph %)) views))
                (is (every? #(empty? (:producers %)) views))
                (is (every? #(empty? (:review-decisions %)) views))))

            (is (nil? (::anom/category first-result)) (pr-str first-result))
            (is (= shared-decision-id (:decision-id first-result)))
            (is (= first-run-id (:run-id first-result)))
            (is (= first-question-id (:question-id first-result)))
            (is (= first-reviewer (:reviewer first-result)))
            (is (= first-reason (:reason first-result)))

            ;; Do not pin a routing message: the public Record/Replay router may
            ;; later classify this changed tuple through Replay's exact-match
            ;; guard. The durable contract here is no second first-write fact.
            (is (= ::anom/conflict (::anom/category conflict-result))
                (pr-str conflict-result))
            (is (= first-after first-after-conflict)
                "identity rejection cannot disturb its existing decision")
            (is (= second-before-conflict second-after-conflict)
                "identity rejection appends nothing and leaves the target open")
            (is (= 1 (count shared-events)))
            (is (= [first-run-id first-question-id first-reviewer first-reason]
                   ((juxt :run-id :question-id :reviewer :reason)
                    (exactly-one shared-events))))

            ;; A command differing only in its unused identity records the same
            ;; second-run reviewer/reason tuple, isolating the exclusion guard.
            (is (nil? (::anom/category control-result))
                (pr-str control-result))
            (is (= fresh-decision-id (:decision-id control-result)))
            (is (= second-run-id (:run-id control-result)))
            (is (= second-question-id (:question-id control-result)))
            (is (= second-reviewer (:reviewer control-result)))
            (is (= second-reason (:reason control-result)))
            (is (= 1 (count fresh-events)))
            (is (= #{shared-decision-id fresh-decision-id}
                   (set (map :decision-id all-review-events))))
            (is (= 2 (count all-review-events)))

            (doseq [[snapshot question-id expected-decision]
                    [[first-final first-question-id shared-decision-id]
                     [second-final second-question-id fresh-decision-id]]]
              (let [views (question-views snapshot question-id)]
                (is (apply = views))
                (is (every? #(= false (:answerable-by-landed-graph %)) views))
                (is (every? #(= [expected-decision]
                                (mapv :decision-id (:review-decisions %)))
                            views))))

            (is (= (dissoc first-after :events)
                   (dissoc first-final :events))
                "the second Question control cannot mutate the first Question")
            (is (= (:reservations first-before)
                   (:reservations first-final)))
            (is (= (:reservations second-before)
                   (:reservations second-final)))
            (is (= [1 0 1]
                   [(count @first-requests)
                    (count @conflict-requests)
                    (count @control-requests)]))
            (is (= [1 0 1]
                   [@first-clocks @conflict-clocks @control-clocks]))
            (is (= [1 0 1]
                   [@first-appends @conflict-appends @control-appends])))
          (finally
            (ownership/release-run! first-scenario)
            (ownership/release-run! second-scenario)))))))
