(ns ai.obney.orc.gepa.optimization-origin-test
  "Spec gepa OptimizationRunsCarryTheirOrigin: every workflow run GEPA starts
   for an optimization carries that optimization's origin on its recorded start
   event, and every child run of it inherits the origin. GEPA runs workflows at
   three sites: the proposer run, an unmanaged example evaluation, and a managed
   task's workflow dispatch. Each is driven here through the real engine."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.core.todo-processors :as gepa-tp]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.event-store-v3.interface :as es]))

(defn leaf [{:keys [inputs]}] {:answer (str "leaf:" (:request inputs))})

(defn propose [_] {:proposed-instruction "a better instruction"})

(def ^:private bb {:request [:string {:description "Input"}]
                   :answer [:string {:description "Output"}]})

(defn- leaf-workflow []
  (sheet/workflow (str "gepa-origin-leaf-" (random-uuid))
    (sheet/blackboard bb)
    (sheet/code "leaf" :fn "ai.obney.orc.gepa.optimization-origin-test/leaf"
      :reads [:request] :writes [:answer])))

(defn- delegating-workflow [child]
  (sheet/workflow (str "gepa-origin-delegating-" (random-uuid))
    (sheet/blackboard bb)
    (sheet/delegate "down" :target-sheet-id child :reads [:request] :writes [:answer])))

(defn- proposer-workflow []
  (sheet/workflow (str "gepa-origin-proposer-" (random-uuid))
    (sheet/blackboard {:current-instruction [:string {:description "Current"}]
                       :reflective-examples [:string {:description "Examples"}]
                       :proposed-instruction [:string {:description "Proposal"}]})
    (sheet/code "propose" :fn "ai.obney.orc.gepa.optimization-origin-test/propose"
      :reads [:current-instruction :reflective-examples]
      :writes [:proposed-instruction])))

(defn- starts [ctx]
  (into [] (filter #(= :sheet/tree-tick-started (:event/type %))) (h/read-all-events ctx)))

(defn- origin-of [start] (get-in start [:options :optimization-origin]))

(deftest the-proposer-run-carries-the-optimization-origin
  (h/with-async-test-context [ctx]
    (let [proposer (sheet/build-workflow! ctx (proposer-workflow))
          optimization-id (random-uuid)
          result (logic/propose-mutation ctx proposer "current" "examples" optimization-id)
          [start :as all] (starts ctx)]
      (is (= :success (:status result)) (pr-str result))
      (is (= 1 (count all)))
      (is (= {:optimization-id optimization-id} (origin-of start))))))

(deftest a-proposer-run-for-no-optimization-has-no-origin
  (h/with-async-test-context [ctx]
    (let [proposer (sheet/build-workflow! ctx (proposer-workflow))
          result (logic/propose-mutation ctx proposer "current" "examples")
          [start] (starts ctx)]
      (is (= :success (:status result)) (pr-str result))
      (is (nil? (origin-of start))))))

(deftest an-unmanaged-example-evaluation-and-its-child-runs-carry-the-origin
  (h/with-async-test-context [ctx]
    (let [grandchild (sheet/build-workflow! ctx (leaf-workflow))
          parent (sheet/build-workflow! ctx (delegating-workflow grandchild))
          optimization-id (random-uuid)
          result (gepa-tp/execute-workflow-with-instructions
                   ctx parent {} {"request" "q"} (fn [_ _] 1.0)
                   {:optimization-id optimization-id :role :candidate :example-index 0
                    :call-scope :origin-test})
          all (starts ctx)]
      (is (= 1.0 (:score result)) (pr-str result))
      (is (= 2 (count all)) "the evaluated run and its delegate child")
      (testing "the evaluated run and the child run carry the same origin"
        (is (every? #(= {:optimization-id optimization-id} (origin-of %)) all)
            (pr-str (map origin-of all)))))))

(deftest a-managed-task-workflow-dispatch-carries-the-origin
  (h/with-async-test-context [ctx]
    (let [grandchild (sheet/build-workflow! ctx (leaf-workflow))
          parent (sheet/build-workflow! ctx (delegating-workflow grandchild))
          optimization-id (random-uuid)
          trace-id (random-uuid)
          task {:sheet-id parent :trace-id trace-id :input {:request "q"} :instructions {}}
          result (@#'gepa-tp/workflow-result! ctx {:optimization-id optimization-id}
                                              task (atom true))
          all (starts ctx)]
      (is (= :success (:status result)) (pr-str result))
      (is (= 2 (count all)) "the dispatched run and its delegate child")
      (is (every? #(= {:optimization-id optimization-id} (origin-of %)) all)
          (pr-str (map origin-of all))))))
