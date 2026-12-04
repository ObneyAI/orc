(ns ai.obney.orc.ontology.ev9p5-settlement-completeness-regression-test
  "Public regression for EV-9P5's complete bounded-settlement guard.

   This is a second durable witness for the existing settlement invariant, not
   a ninth Allium obligation. The protected P5 namespace keeps its fixture
   constructors private, so setup alone resolves the minimum six fixture vars.
   The evaluation request and all observations use unchanged public boundaries."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]))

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
        prepare-model! (fixture-fn 'prepare-model!)
        execute-evaluation! (fixture-fn 'execute-evaluation!)
        arm-policy! (fixture-fn 'arm-policy!)
        fixtures (publish-fixtures! ctx "settlement-completeness-regression")
        started (start-run! ctx fixtures "settlement-completeness-regression")
        modeled (prepare-model! ctx started)
        evaluated (execute-evaluation! ctx modeled :first)]
    (arm-policy! evaluated)))

(defn- cleanup-scenario! [scenario]
  ((fixture-fn 'release-run!) scenario))

(defn- run-events [ctx run-id]
  (filterv #(= run-id (:run-id %)) (h/read-all-events ctx)))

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

(deftest evaluation-rejects-selected-modeled-work-before-extract-settlement
  (testing "selection plus accepted Model output cannot be frozen before Extract runs"
    (h/with-async-test-context [ctx]
      (let [scenario (setup-scenario! ctx)]
        (try
          (let [run-id (:run-id scenario)
                pass-id (get-in scenario [:pass :pass-id])
                pass-before
                (first (filter #(= pass-id (:pass-id %))
                               (ontology/get-source-passes ctx run-id)))
                run-before (ontology/get-evolver-run ctx run-id)
                terminal-rows
                (filterv #(and (= :sheet/tree-tick-completed (:event/type %))
                               (= (:evaluation-trace scenario) (:tick-id %)))
                         (h/read-all-events ctx))
                result (evaluate! ctx scenario)
                facts (result-events ctx run-id)]
            (is (= ["alpha"] (:selected-containers pass-before))
                "the nonempty selected Container set is publicly visible")
            (is (= 1 (count (ontology/get-attributed-model-outputs ctx run-id)))
                "one accepted Model output is publicly visible")
            (is (zero? (count (:extraction-attempts pass-before)))
                "no extraction attempt exists")
            (is (not (contains? (:completed-stages run-before) :extraction))
                "Extract has not completed")
            (is (not-any? #(and (= :ontology/evolution-stage-completed
                                  (:event/type %))
                                (= :extraction (:stage %)))
                          (run-events ctx run-id))
                "no Extract-stage completion fact exists")
            (is (= 1 (count terminal-rows))
                "the evaluation trace has exactly one terminal completion")
            (is (= :success (:root-status (first terminal-rows)))
                "the real evaluation trace completed successfully")

            (is (= ::anom/conflict (::anom/category result))
                (pr-str (select-keys result [::anom/category ::anom/message])))
            (is (zero? @(:calls (:policy scenario)))
                "settlement must fail before policy")
            (is (zero? (count facts))
                "no evaluation/frontier/catalog/Producer/exclusion fact may land")

            ;; Diagnostic guards remain green both before and after the fix. If
            ;; production falsely succeeds, pin the observed public shape and
            ;; exact atomic result vector so this RED cannot be blamed on setup.
            (is (or (::anom/category result)
                    (= #{:run-id :question-id :evaluation-id
                         :producer-input-frontier :producer-catalog}
                       (set (keys result)))))
            (is (or (::anom/category result)
                    (= 7 (count facts)))
                "the current false green lands evaluation + frontier + catalog + two Producers + two exclusions"))
          (finally
            (cleanup-scenario! scenario)))))))
