(ns ai.obney.orc.ontology.ev9p5-lifecycle-cas-regression-test
  "Public regression for EvaluateCompetencyQuestion's running-run CAS guard.

   EV-9P5 already owns the Allium obligation; this file is an additional
   durable witness, not a ninth obligation.  The protected P5 namespace keeps
   its fixture constructors private, so setup alone resolves the minimum six
   fixture vars.  The raced evaluation and terminal transition themselves use
   unchanged public command boundaries and real Grain projections."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h])
  (:import (java.util.concurrent CountDownLatch TimeUnit)))

(def ^:private result-types
  #{:ontology/competency-question-evaluated
    :ontology/producer-input-frontier-recorded
    :ontology/competency-question-producer-catalog-recorded
    :ontology/competency-question-producer-recorded
    :ontology/competency-question-producer-excluded})

(defn- fixture-fn [symbol]
  (or (ns-resolve
       'ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
       symbol)
      (throw (ex-info "Protected EV-9P5 setup fixture is unavailable"
                      {:symbol symbol}))))

(defn- setup-scenario! [ctx]
  (let [publish-fixtures! (fixture-fn 'publish-fixtures!)
        start-run! (fixture-fn 'start-run!)
        prepare-complete-input! (fixture-fn 'prepare-complete-input!)
        execute-evaluation! (fixture-fn 'execute-evaluation!)
        arm-policy! (fixture-fn 'arm-policy!)
        fixtures (publish-fixtures! ctx "lifecycle-cas-regression")
        started (start-run! ctx fixtures "lifecycle-cas-regression")
        prepared (prepare-complete-input! ctx started)
        evaluated (execute-evaluation! ctx prepared :first)]
    (arm-policy! evaluated :pause? true)))

(defn- cleanup-scenario! [scenario]
  ((fixture-fn 'release-run!) scenario))

(defn- result-events [ctx run-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types result-types
                  :tags #{[:evolution-run run-id]}})))

(defn- evaluate! [ctx scenario]
  (ontology/reconcile-competency-question-evaluation!
   (assoc ctx :ontology/competency-question-producer-catalog-fn
          p5/catalog-policy)
   {:command/id (:evaluation-command-id scenario)
    :run-id (:run-id scenario)
    :question-id (get-in scenario [:question :question-id])
    :execution-trace-id (:evaluation-trace scenario)}))

(defn- finish-root! [scenario]
  (.countDown ^CountDownLatch (:release scenario))
  (deref (:running scenario) 10000 ::root-timeout))

(defn- finalize-through-public-command! [ctx scenario]
  (cp/process-command
   (assoc ctx
          :ontology/public-api? true
          :command
          {:command/name :ontology/finalize-evolution-terminal
           :command/id (random-uuid)
           :command/timestamp (time/now)
           :run-id (:run-id scenario)
           :execution-trace-id (get-in scenario [:run :execution-trace-id])
           :cause :natural-completion})))

(defn- immutable-terminal-view [run]
  (select-keys run [:run-id :execution-trace-id :lifecycle :outcome
                    :termination-reason :failed-stage :completed-at]))

(deftest append-cas-rederives-running-lifecycle-from-the-atomic-snapshot
  (testing "a run becoming terminal after policy and before CAS conflicts atomically"
    (h/with-async-test-context [ctx]
      (let [scenario (setup-scenario! ctx)
            policy (:policy scenario)
            evaluation (future (evaluate! ctx scenario))]
        (try
          (is (.await ^CountDownLatch (:policy-entered policy)
                      5 TimeUnit/SECONDS)
              "the injected policy must establish the exact pre-CAS race point")
          (is (= 1 @(:calls policy))
              "the policy is invoked exactly once before lifecycle changes")
          (is (not= ::root-timeout (finish-root! scenario))
              "the real public Evolution run must reach a successful terminal root")
          (let [terminal-result (finalize-through-public-command! ctx scenario)]
            (is (nil? (::anom/category terminal-result)) (pr-str terminal-result)))
          (is (h/settle-until!
               #(= :terminal
                   (:lifecycle (ontology/get-evolver-run ctx (:run-id scenario))))
               :timeout-ms 5000))
          (let [terminal-before
                (immutable-terminal-view
                 (ontology/get-evolver-run ctx (:run-id scenario)))]
            (is (= :terminal (:lifecycle terminal-before)))
            (.countDown ^CountDownLatch (:policy-release policy))
            (let [result (deref evaluation 10000 ::evaluation-timeout)
                  terminal-after
                  (immutable-terminal-view
                   (ontology/get-evolver-run ctx (:run-id scenario)))]
              (is (not= ::evaluation-timeout result))
              (is (= ::anom/conflict (::anom/category result))
                  (pr-str (select-keys result
                                       [::anom/category ::anom/message])))
              (is (= 1 @(:calls policy)) "the command does not retry policy")
              (is (zero? (count (result-events ctx (:run-id scenario))))
                  "no evaluation/frontier/catalog/Producer/exclusion fact may land")
              (is (= terminal-before terminal-after)
                  "the losing evaluation cannot rewrite the immutable terminal run")))
          (finally
            (.countDown ^CountDownLatch (:policy-release policy))
            (cleanup-scenario! scenario)))))))
