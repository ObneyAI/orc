(ns ai.obney.orc.ontology.ev9d-evaluation-after-question-close-fence-regression-test
  "DET-E2E-220 public Grain tracer for the closed-Question Evaluate fence."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-provenance-regression-test
             :as provenance]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-snapshot-regression-test
             :as snapshot]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.util.concurrent CountDownLatch TimeUnit)))

;; Propagated obligation:
;; - rule-failure.EvaluateCompetencyQuestion.3
;;
;; Review success, Evaluate success, every other Evaluate guard, Start fencing,
;; automatic Close and Close fencing receive no credit here.

(def result-event-types
  #{:ontology/competency-question-evaluated
    :ontology/producer-input-frontier-recorded
    :ontology/competency-question-producer-catalog-recorded
    :ontology/competency-question-producer-recorded
    :ontology/competency-question-producer-excluded})

(defn- one-matching [pred values]
  (let [matches (filterv pred values)]
    (when (= 1 (count matches)) (first matches))))

(defn- replay-question [events run-id question-id]
  (one-matching #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events) run-id)))

(defn- result-events [events run-id question-id]
  (filterv #(and (contains? result-event-types (:event/type %))
                 (= run-id (:run-id %))
                 (= question-id (:question-id %)))
           events))

(defn- stable-evaluation-state [ctx scenario trace-ids]
  (let [run-id (:run-id scenario)
        question-id (get-in scenario [:question :question-id])
        events (h/read-all-events ctx)
        question (ontology/get-evolution-competency-question
                  ctx run-id question-id)]
    {:events events
     :run (ontology/get-evolver-run ctx run-id)
     :question question
     :questions (ontology/get-evolution-competency-questions ctx run-id)
     :rebuilt-question (replay-question events run-id question-id)
     :evaluations (:evaluations question)
     :frontiers (mapv :producer-input-frontier (:evaluations question))
     :catalogs (:producer-catalogs question)
     :producers (:producers question)
     :exclusions (:producer-exclusions question)
     :reservations (ontology/get-budget-reservations ctx run-id)
     :ticks (mapv #(orc/get-tick ctx %) trace-ids)
     :result-events (result-events events run-id question-id)}))

(defn- execute-evaluation! [ctx fixture ontology-id scenario trace-id]
  (orc/execute ctx (:evaluation fixture)
               {:ontology-id ontology-id
                :question-text (get-in scenario [:question :question])}
               :tick-id trace-id
               :parent-tick-id (:execution-trace-id (:run scenario))))

(defn- evaluation-command [seed scenario trace-id]
  {:command/id (ownership/stable-uuid [seed :evaluation-command trace-id])
   :run-id (:run-id scenario)
   :question-id (get-in scenario [:question :question-id])
   :execution-trace-id trace-id})

(defn- close-by-review! [ctx seed scenario ontology-id]
  (let [run-id (:run-id scenario)
        question-id (get-in scenario [:question :question-id])
        reviewer-id (ownership/stable-uuid [seed :reviewer])
        authorization-requests (atom [])
        result
        (ontology/declare-competency-question-unanswerable!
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
                :ontology/question-review-now
                (constantly "2042-10-01T01:02:03Z"))
         {:command/id (ownership/stable-uuid [seed :review-decision])
          :run-id run-id
          :question-id question-id
          :reason "Authorized Review closes this Question before evaluation."})]
    (is (nil? (::anom/category result)) (pr-str result))
    (is (= false (:answerable-by-landed-graph result)))
    (is (= 1 (count @authorization-requests)))
    (is (h/settle-until!
         #(false?
           (:answerable-by-landed-graph
            (ontology/get-evolution-competency-question ctx run-id question-id)))
         :timeout-ms 5000))
    result))

(deftest closed-question-fences-direct-and-stale-evaluations
  (testing "Review closure invalidates a fresh Evaluate and a stale pre-close selection"
    (h/with-async-test-context [ctx]
      (let [closed-seed "ev9d-evaluate-after-review"
            control-seed "ev9d-evaluate-open-control"
            closed-fixture (ownership/publish-fixtures! ctx closed-seed)
            closed-ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [closed-seed :ontology])
                   :name "EV-9D closed Question Evaluate fence"
                   :scope :custom}))
            closed-scenario
            (ownership/start-run! ctx closed-fixture closed-ontology-id closed-seed)
            ;; Each Evolution run captures the currently published canonical
            ;; root. Publish the control only after the closed run owns its root;
            ;; publishing both up front would make the first fixture lookup a
            ;; trace from the replacement root and manufacture nil coordinates.
            control-fixture (ownership/publish-fixtures! ctx control-seed)
            control-ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [control-seed :ontology])
                   :name "EV-9D open Question Evaluate control"
                   :scope :custom}))
            control-scenario
            (ownership/start-run! ctx control-fixture control-ontology-id control-seed)]
        (try
          (let [prepared
                (snapshot/prepare-settled-evaluation!
                 ctx closed-fixture closed-ontology-id closed-seed closed-scenario)
                stale-trace (:evaluation-trace prepared)
                direct-trace (ownership/stable-uuid [closed-seed :direct-evaluation])
                direct-execution
                (execute-evaluation! ctx closed-fixture closed-ontology-id
                                     closed-scenario direct-trace)
                entered (CountDownLatch. 1)
                release (CountDownLatch. 1)
                stale-seam-calls (atom 0)
                stale-policy-calls (atom 0)
                stale-call
                (future
                  (ontology/reconcile-competency-question-evaluation!
                   (assoc ctx
                          :ontology/competency-question-producer-catalog-fn
                          (fn [input]
                            (swap! stale-policy-calls inc)
                            (provenance/canonical-catalog input))
                          :ontology/before-competency-question-evaluation-append!
                          (fn []
                            (swap! stale-seam-calls inc)
                            (.countDown entered)
                            (.await release 30 TimeUnit/SECONDS)))
                   (evaluation-command closed-seed closed-scenario stale-trace)))]
            (try
              (is (= :success (:status (:evaluated prepared))) (pr-str prepared))
              (is (= :success (:status direct-execution)) (pr-str direct-execution))
              (is (= [:completed :success]
                     ((juxt :status :root-status) (orc/get-tick ctx stale-trace))))
              (is (= [:completed :success]
                     ((juxt :status :root-status) (orc/get-tick ctx direct-trace))))
              (is (.await entered 5 TimeUnit/SECONDS)
                  "Evaluate must pause after its lawful policy decision and before Grain CAS")
              (is (= [1 1] [@stale-policy-calls @stale-seam-calls]))

              (close-by-review! ctx closed-seed closed-scenario closed-ontology-id)
              (let [closed-baseline
                    (stable-evaluation-state
                     ctx closed-scenario [stale-trace direct-trace])
                    direct-policy-calls (atom 0)
                    direct-seam-calls (atom 0)
                    direct-result
                    (ontology/reconcile-competency-question-evaluation!
                     (assoc ctx
                            :ontology/competency-question-producer-catalog-fn
                            (fn [input]
                              (swap! direct-policy-calls inc)
                              (provenance/canonical-catalog input))
                            :ontology/before-competency-question-evaluation-append!
                            #(swap! direct-seam-calls inc))
                     (evaluation-command closed-seed closed-scenario direct-trace))
                    after-direct
                    (stable-evaluation-state
                     ctx closed-scenario [stale-trace direct-trace])]
                (is (= ::anom/conflict (::anom/category direct-result))
                    (pr-str direct-result))
                (is (= "A closed Competency question cannot be evaluated"
                       (::anom/message direct-result)))
                (is (= [0 0] [@direct-policy-calls @direct-seam-calls])
                    "direct closure rejection precedes mutable policy and append capabilities")
                (is (= closed-baseline after-direct)
                    "direct post-close rejection appends no event or transaction and changes no view")

                (.countDown release)
                (let [stale-result (deref stale-call 10000 ::stale-timeout)
                      after-stale
                      (stable-evaluation-state
                       ctx closed-scenario [stale-trace direct-trace])]
                  (is (= ::anom/conflict (::anom/category stale-result))
                      (str "a stale open Evaluate must lose CAS after Review closure: "
                           (pr-str stale-result)))
                  (is (= [1 1] [@stale-policy-calls @stale-seam-calls]))
                  (is (= closed-baseline after-stale)
                      "CAS loss preserves raw/live/list/run-nested/rebuilt/frontier/catalog/reservation/tick state")
                  (is (empty? (:result-events after-stale)))
                  (is (empty? (:evaluations (:question after-stale))))
                  (is (empty? (:frontiers after-stale)))
                  (is (empty? (:catalogs after-stale)))
                  (is (empty? (:producers after-stale)))
                  (is (empty? (:exclusions after-stale)))
                  (is (= false
                         (:answerable-by-landed-graph (:question after-stale))
                         (:answerable-by-landed-graph
                          (:rebuilt-question after-stale))))))

              ;; The open control uses the same public settlement and evaluation
              ;; workflow and differs only by closure state and stable IDs.
              (let [control-prepared
                    (snapshot/prepare-settled-evaluation!
                     ctx control-fixture control-ontology-id control-seed
                     control-scenario)
                    control-before
                    (stable-evaluation-state
                     ctx control-scenario [(:evaluation-trace control-prepared)])
                    control-result
                    (ontology/reconcile-competency-question-evaluation!
                     (assoc ctx :ontology/competency-question-producer-catalog-fn
                            provenance/canonical-catalog)
                     (evaluation-command control-seed control-scenario
                                         (:evaluation-trace control-prepared)))
                    control-after
                    (stable-evaluation-state
                     ctx control-scenario [(:evaluation-trace control-prepared)])]
                (is (nil? (::anom/category control-result))
                    (pr-str control-result))
                (is (uuid? (:evaluation-id control-result)))
                (is (empty? (:result-events control-before)))
                (is (seq (:result-events control-after)))
                (is (= 1 (count (:evaluations (:question control-after)))))
                (is (= 1 (count (:frontiers control-after))))
                (is (= 1 (count (:catalogs control-after))))
                (is (= 4 (count (:producers control-after))))
                (is (= (:evaluation-id control-result)
                       (get-in control-after [:question :evaluations 0
                                              :evaluation-id])))
                (is (= (:question control-after)
                       (:rebuilt-question control-after))))
              (finally
                (.countDown release))))
          (finally
            (ownership/release-run! closed-scenario)
            (ownership/release-run! control-scenario)))))))
