(ns ai.obney.orc.evaluation.optimization-origin-test
  "Spec evaluation OptimizationWorkIsNotAutoAssessed: a completion under a run
   done for an optimization, including every child run of it, is never assessed
   by attached judges."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.orc-service.core.read-models]
            [ai.obney.orc.evaluation.interface]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.evaluation.core.judge-runtime]
            [ai.obney.orc.ontology.interface]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.grain.event-store-v3.interface :as es]))

(defn host-work [{:keys [inputs]}] {:answer (str "answer:" (:request inputs))})
(defn child-work [{:keys [inputs]}] {:answer (str "child:" (:request inputs))})
(defn judge-body [_] {:score 0.5 :feedback "ok"})

(def ^:private io [:map-of :keyword [:string {:description "any value"}]])

(defn- judge-workflow []
  (orc/workflow (str "ld1-judge-" (random-uuid))
    (orc/blackboard {:host-inputs io :host-outputs io
                     :host-instruction [:string {:description "Host instruction"}]
                     :host-trace [:vector [:map [:node-id {:optional true} :uuid]]]
                     :score :double
                     :feedback [:string {:description "Feedback"}]})
    (orc/code "judge" :fn "ai.obney.orc.evaluation.optimization-origin-test/judge-body"
      :reads [:host-inputs :host-outputs :host-instruction :host-trace]
      :writes [:score :feedback])))

(defn- child-workflow [judge-sheet]
  (orc/workflow (str "ld1-child-" (random-uuid))
    (orc/blackboard {:request [:string {:description "Input"}]
                     :answer [:string {:description "Output"}]})
    (orc/judges {:j {:type :custom :sheet-id judge-sheet}})
    (orc/code "child-leaf" :fn "ai.obney.orc.evaluation.optimization-origin-test/child-work"
      :reads [:request] :writes [:answer] :judges ["j"])))

(defn- host-workflow [judge-sheet child]
  (orc/workflow (str "ld1-host-" (random-uuid))
    (orc/blackboard {:request [:string {:description "Input"}]
                     :answer [:string {:description "Output"}]})
    (orc/judges {:j {:type :custom :sheet-id judge-sheet}})
    (orc/sequence "pipeline"
      (orc/code "host-leaf" :fn "ai.obney.orc.evaluation.optimization-origin-test/host-work"
        :reads [:request] :writes [:answer] :judges ["j"])
      (orc/delegate "down" :target-sheet-id child :reads [:request] :writes [:answer]))))

(defn- events-of [ctx types]
  (into [] (es/read (:event-store ctx) {:types types :tenant-id (:tenant-id ctx)})))

(defn- requested [ctx] (events-of ctx #{:evaluation/assessment-requested}))

(deftest a-run-without-an-origin-is-assessed
  (h/with-async-test-context [ctx]
    (let [judge (orc/build-workflow! ctx (judge-workflow))
          child (orc/build-workflow! ctx (child-workflow judge))
          host (orc/build-workflow! ctx (host-workflow judge child))
          result (orc/execute ctx host {:request "x"} :timeout-ms 60000)]
      (is (= :success (:status result)) (pr-str result))
      (is (h/settle-until! #(= 2 (count (requested ctx))))
          (str "host leaf and the delegate's leaf are each assessed; requested "
               (count (requested ctx)))))))

(deftest a-run-under-an-optimization-origin-is-never-assessed
  (h/with-async-test-context [ctx]
    (let [judge (orc/build-workflow! ctx (judge-workflow))
          child (orc/build-workflow! ctx (child-workflow judge))
          host (orc/build-workflow! ctx (host-workflow judge child))
          result (orc/execute ctx host {:request "x"} :timeout-ms 60000
                              :optimization-origin {:optimization-id (random-uuid)})]
      (is (= :success (:status result)) (pr-str result))
      (testing "neither the run's own completion nor its child run's is assessed"
        (Thread/sleep 1500)
        (is (empty? (requested ctx)))
        (is (empty? (events-of ctx #{:evaluation/assessment-scored :judge/score-emitted})))))))
