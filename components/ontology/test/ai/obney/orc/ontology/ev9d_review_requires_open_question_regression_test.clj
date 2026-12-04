(ns ai.obney.orc.ontology.ev9d-review-requires-open-question-regression-test
  "DET-E2E-213 public Grain tracer for Review failure .5: an already
   unanswerable Question cannot receive a second distinct Review decision."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.RecordCompetencyQuestionUnanswerableReviewDecision.5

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

(defn- nested-question [run question-id]
  (one-matching #(= question-id (:question-id %)) (:questions run)))

(defn- public-snapshot [ctx run-id question-id]
  (let [events (vec (h/read-all-events ctx))
        run (ontology/get-evolver-run ctx run-id)]
    {:events events
     :run run
     :questions (ontology/get-evolution-competency-questions ctx run-id)
     :question (ontology/get-evolution-competency-question
                ctx run-id question-id)
     :replayed-question (replay-question events run-id question-id)}))

(defn- question-views [{:keys [run questions question replayed-question]}
                       question-id]
  [question
   (one-matching #(= question-id (:question-id %)) questions)
   (nested-question run question-id)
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

(deftest distinct-review-is-rejected-after-question-is-unanswerable
  (testing "answerability, not decision identity, rejects the second Review"
    (h/with-async-test-context [ctx]
      (let [seed "ev9d-review-already-unanswerable"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "DET-E2E-213 Review requires open Question"
                   :scope :custom}))
            target (ownership/start-run! ctx fixture ontology-id
                                         (str seed "-target"))
            control (ownership/start-run! ctx fixture ontology-id
                                          (str seed "-control"))]
        (try
          (let [target-run-id (:run-id target)
                target-question-id (get-in target [:question :question-id])
                control-run-id (:run-id control)
                control-question-id (get-in control [:question :question-id])
                reviewer-a (ownership/stable-uuid [seed :reviewer-a])
                reviewer-b (ownership/stable-uuid [seed :reviewer-b])
                decision-a (ownership/stable-uuid [seed :decision-a])
                decision-b (ownership/stable-uuid [seed :decision-b])
                reason-a "Reviewer A found no answer in the landed graph."
                reason-b "Reviewer B independently found the Question unanswerable."
                requests-a (atom [])
                requests-b (atom [])
                requests-control (atom [])
                clocks-a (atom 0)
                clocks-b (atom 0)
                clocks-control (atom 0)
                appends-a (atom 0)
                appends-b (atom 0)
                appends-control (atom 0)
                ctx-a
                (review-ctx
                 ctx reviewer-a
                 (expected-authorization ctx reviewer-a ontology-id
                                         target-run-id target-question-id)
                 "2051-05-06T07:08:09Z"
                 requests-a clocks-a appends-a)
                ctx-b
                (review-ctx
                 ctx reviewer-b
                 (expected-authorization ctx reviewer-b ontology-id
                                         target-run-id target-question-id)
                 "2051-05-07T07:08:09Z"
                 requests-b clocks-b appends-b)
                ctx-control
                (review-ctx
                 ctx reviewer-b
                 (expected-authorization ctx reviewer-b ontology-id
                                         control-run-id control-question-id)
                 "2051-05-08T07:08:09Z"
                 requests-control clocks-control appends-control)
                command-a {:command/id decision-a
                           :run-id target-run-id
                           :question-id target-question-id
                           :reason reason-a}
                command-b {:command/id decision-b
                           :run-id target-run-id
                           :question-id target-question-id
                           :reason reason-b}
                control-command (assoc command-b
                                       :run-id control-run-id
                                       :question-id control-question-id)
                target-before (public-snapshot ctx target-run-id
                                               target-question-id)
                control-before (public-snapshot ctx control-run-id
                                                control-question-id)
                result-a
                (ontology/declare-competency-question-unanswerable!
                 ctx-a command-a)
                target-after-a (public-snapshot ctx target-run-id
                                                target-question-id)
                rejected-b
                (ontology/declare-competency-question-unanswerable!
                 ctx-b command-b)
                target-after-rejection
                (public-snapshot ctx target-run-id target-question-id)
                control-result
                (ontology/declare-competency-question-unanswerable!
                 ctx-control control-command)
                target-final (public-snapshot ctx target-run-id
                                              target-question-id)
                control-final (public-snapshot ctx control-run-id
                                               control-question-id)
                all-review-events (review-events control-final)
                target-review-events
                (filterv #(= target-question-id (:question-id %))
                         all-review-events)
                control-review-events
                (filterv #(= control-question-id (:question-id %))
                         all-review-events)]
            (doseq [[label snapshot question-id]
                    [[:target-before target-before target-question-id]
                     [:control-before control-before control-question-id]]]
              (is (apply = (question-views snapshot question-id))
                  (name label))
              (is (every? #(nil? (:answerable-by-landed-graph %))
                          (question-views snapshot question-id))
                  (name label))
              (is (every? #(empty? (:review-decisions %))
                          (question-views snapshot question-id))
                  (name label)))

            (is (nil? (::anom/category result-a)) (pr-str result-a))
            (is (= false (:answerable-by-landed-graph result-a)))
            (is (= decision-a (:decision-id result-a)))
            (is (= ::anom/conflict (::anom/category rejected-b))
                (pr-str rejected-b))
            (is (= "Competency Question is already unanswerable"
                   (::anom/message rejected-b)))
            (is (= target-after-a target-after-rejection)
                "the rejected distinct Review appends nothing and changes no state")
            (is (= (dissoc target-after-rejection :events)
                   (dissoc target-final :events))
                "the control Review in another run cannot disturb the target")

            ;; Decision B remains unused after rejection. The exact same
            ;; decision identity, reviewer and reason succeeds for an otherwise
            ;; equivalent open Question, ruling out the uniqueness guard.
            (is (nil? (::anom/category control-result))
                (pr-str control-result))
            (is (= decision-b (:decision-id control-result)))
            (is (= reviewer-b (:reviewer control-result)))
            (is (= reason-b (:reason control-result)))
            (is (= false (:answerable-by-landed-graph control-result)))

            (doseq [[snapshot question-id decision-id]
                    [[target-final target-question-id decision-a]
                     [control-final control-question-id decision-b]]]
              (let [views (question-views snapshot question-id)]
                (is (apply = views))
                (is (every? #(= false (:answerable-by-landed-graph %)) views))
                (is (every? #(= [decision-id]
                                (mapv :decision-id (:review-decisions %)))
                            views))))
            (is (= 2 (count all-review-events)))
            (is (= [decision-a] (mapv :decision-id target-review-events)))
            (is (= [decision-b] (mapv :decision-id control-review-events)))
            (is (= [false false]
                   (mapv :answerable-by-landed-graph all-review-events)))

            (is (= 1 (count @requests-a)))
            (is (= 1 (count @requests-b)))
            (is (= 1 (count @requests-control)))
            (is (= [1 0 1] [@clocks-a @clocks-b @clocks-control]))
            (is (= [1 0 1] [@appends-a @appends-b @appends-control])))
          (finally
            (ownership/release-run! target)
            (ownership/release-run! control)))))))

(deftest review-that-becomes-stale-after-selection-loses-cas
  (testing "a concurrent first Review cannot be followed by a partial second append"
    (h/with-async-test-context [ctx]
      (let [seed "ev9d-review-open-question-cas"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "DET-E2E-213 Review open-Question CAS"
                   :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                inner-reviewer (ownership/stable-uuid [seed :inner-reviewer])
                outer-reviewer (ownership/stable-uuid [seed :outer-reviewer])
                inner-command
                {:command/id (ownership/stable-uuid [seed :inner-decision])
                 :run-id run-id
                 :question-id question-id
                 :reason "The first authorized reviewer closes the Question."}
                outer-command
                {:command/id (ownership/stable-uuid [seed :outer-decision])
                 :run-id run-id
                 :question-id question-id
                 :reason "The stale reviewer must not append a second decision."}
                inner-result (atom nil)
                hook-calls (atom 0)
                requests (atom [])
                clocks (atom 0)
                appends (atom 0)
                inner-ctx
                (review-ctx
                 ctx inner-reviewer
                 (expected-authorization ctx inner-reviewer ontology-id
                                         run-id question-id)
                 "2051-06-07T08:09:10Z"
                 requests clocks appends)
                outer-ctx
                (assoc
                 (review-ctx
                  ctx outer-reviewer
                  (expected-authorization ctx outer-reviewer ontology-id
                                          run-id question-id)
                  "2051-06-08T08:09:10Z"
                  requests clocks appends)
                 :ontology/before-question-review-append!
                 (fn []
                   (swap! hook-calls inc)
                   (reset!
                    inner-result
                    (ontology/declare-competency-question-unanswerable!
                     inner-ctx inner-command))))
                before (public-snapshot ctx run-id question-id)
                stale-result
                (ontology/declare-competency-question-unanswerable!
                 outer-ctx outer-command)
                after (public-snapshot ctx run-id question-id)
                events (review-events after)
                views (question-views after question-id)]
            (is (nil? (::anom/category @inner-result))
                (pr-str @inner-result))
            (is (= ::anom/conflict (::anom/category stale-result))
                (pr-str stale-result))
            (is (= "CAS failed" (::anom/message stale-result))
                (pr-str stale-result))
            (is (= 1 @hook-calls))
            (is (= 2 (count @requests)))
            (is (= 2 @clocks))
            (is (= 1 @appends)
                "only the nested first Review reaches its append seam")
            (is (= 1 (count events)))
            (is (= (:command/id inner-command) (:decision-id (first events))))
            (is (not-any? #(= (:command/id outer-command) (:decision-id %))
                          (:events after)))
            (is (apply = views))
            (is (every? #(= false (:answerable-by-landed-graph %)) views))
            (is (every? #(= [(:command/id inner-command)]
                            (mapv :decision-id (:review-decisions %)))
                        views))
            (is (= (dissoc (:question before)
                           :review-decisions :answerable-by-landed-graph)
                   (dissoc (:question after)
                           :review-decisions :answerable-by-landed-graph))))
          (finally
            (ownership/release-run! scenario)))))))
