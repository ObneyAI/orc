(ns ai.obney.orc.orc-service.optimization-origin-test
  "Work done for an optimization carries a durable optimization origin
   (spec orc-service RunOrigin / OriginIsRecordedAndInherited): recorded on the
   run's start, inherited by every child run, read back from the store."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]))

(defn- optimization-origin [ctx tick-id]
  ((requiring-resolve 'ai.obney.orc.orc-service.interface/optimization-origin) ctx tick-id))

(defn leaf [{:keys [inputs]}] {:answer (str "leaf:" (:request inputs))})

(def ^:private bb {:request [:string {:description "Input"}]
                   :answer [:string {:description "Output"}]})

(defn- leaf-workflow []
  (orc/workflow (str "ld1-leaf-" (random-uuid))
    (orc/blackboard bb)
    (orc/code "leaf" :fn "ai.obney.orc.orc-service.optimization-origin-test/leaf"
      :reads [:request] :writes [:answer])))

(defn- delegating-workflow [child]
  (orc/workflow (str "ld1-delegating-" (random-uuid))
    (orc/blackboard bb)
    (orc/delegate "down" :target-sheet-id child :reads [:request] :writes [:answer])))

(defn- started-ticks [ctx]
  (into [] (filter #(= :sheet/tree-tick-started (:event/type %))) (h/read-all-events ctx)))

(deftest optimization-origin-is-recorded-on-the-run-start
  (h/with-async-test-context [ctx]
    (let [sheet (orc/build-workflow! ctx (leaf-workflow))
          origin {:optimization-id (random-uuid)}
          result (orc/execute ctx sheet {:request "a"} :timeout-ms 30000 :optimization-origin origin)
          [start] (started-ticks ctx)]
      (is (= :success (:status result)) (pr-str result))
      (is (= origin (get-in start [:options :optimization-origin]))
          "the origin is on the recorded start event")
      (is (= origin (optimization-origin ctx (:tick-id start)))))))

(deftest a-run-without-an-origin-has-none
  (h/with-async-test-context [ctx]
    (let [sheet (orc/build-workflow! ctx (leaf-workflow))
          result (orc/execute ctx sheet {:request "a"} :timeout-ms 30000)
          [start] (started-ticks ctx)]
      (is (= :success (:status result)) (pr-str result))
      (is (nil? (optimization-origin ctx (:tick-id start)))))))

(deftest optimization-origin-is-inherited-by-delegate-children-and-grandchildren
  (h/with-async-test-context [ctx]
    (let [grandchild (orc/build-workflow! ctx (leaf-workflow))
          child (orc/build-workflow! ctx (delegating-workflow grandchild))
          parent (orc/build-workflow! ctx (delegating-workflow child))
          origin {:optimization-id (random-uuid)}
          result (orc/execute ctx parent {:request "a"} :timeout-ms 60000 :optimization-origin origin)
          starts (started-ticks ctx)]
      (is (= :success (:status result)) (pr-str result))
      (is (= 3 (count starts)) "parent, child and grandchild each started a run")
      (is (every? #(= origin (optimization-origin ctx (:tick-id %))) starts)
          "every run in the family carries the same origin")
      (is (every? #(= origin (get-in % [:options :optimization-origin])) starts)
          "each start event records it"))))

(deftest optimization-origin-is-read-from-the-store-not-process-memory
  (h/with-async-test-context [ctx]
    (let [grandchild (orc/build-workflow! ctx (leaf-workflow))
          parent (orc/build-workflow! ctx (delegating-workflow grandchild))
          origin {:optimization-id (random-uuid)}
          _ (orc/execute ctx parent {:request "a"} :timeout-ms 60000 :optimization-origin origin)
          starts (started-ticks ctx)
          _ (rmp/l1-clear!)
          resumed (dissoc ctx :processors)]
      (testing "a context that holds nothing of the run reads the origin back"
        (is (= 2 (count starts)))
        (is (every? #(= origin (optimization-origin resumed (:tick-id %))) starts))))))
