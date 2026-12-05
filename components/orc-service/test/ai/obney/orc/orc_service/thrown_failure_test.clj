(ns ai.obney.orc.orc-service.thrown-failure-test
  "A :code node whose function throws a non-Exception Throwable
   fails the node and the execution promptly, naming the class."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn throws-assertion-error [_] (throw (AssertionError. "boom")))
(defn throwing-tool-caller [_tool _args & _] (throw (AssertionError. "tool boom")))
(defn throws-stack-overflow [_] (throw (StackOverflowError.)))

(defn- run-throwing [fn-name]
  (h/with-async-test-context [ctx]
    (let [sheet-id (sheet/build-workflow!
                    ctx (sheet/workflow (str "thrown-err-" fn-name)
                          (sheet/blackboard {:q :string :a :string})
                          (sheet/code "boom"
                            :fn (str "ai.obney.orc.orc-service.thrown-failure-test/" fn-name)
                            :reads [:q] :writes [:a])))
          t0 (System/currentTimeMillis)
          result (sheet/execute ctx sheet-id {:q "x"} :timeout-ms 8000)
          elapsed (- (System/currentTimeMillis) t0)]
      {:result result :elapsed elapsed})))

(deftest assertion-error-fails-promptly-naming-class
  (let [{:keys [result elapsed]} (run-throwing "throws-assertion-error")]
    (is (= :failure (:status result)) (pr-str (select-keys result [:status :error])))
    (is (< elapsed 4000) (str "failed within 4s, took " elapsed "ms"))
    (is (some? (re-find #"AssertionError" (str (:error result)))) (pr-str (:error result)))))

(deftest stack-overflow-fails-promptly-naming-class
  (let [{:keys [result elapsed]} (run-throwing "throws-stack-overflow")]
    (is (= :failure (:status result)) (pr-str (select-keys result [:status :error])))
    (is (< elapsed 4000) (str "failed within 4s, took " elapsed "ms"))
    (is (some? (re-find #"StackOverflowError" (str (:error result)))) (pr-str (:error result)))))

(deftest tool-leaf-assertion-error-fails-promptly-naming-class
  (h/with-async-test-context [ctx {:context {:call-tool-fn throwing-tool-caller}}]
    (let [sheet-id (sheet/build-workflow!
                    ctx (sheet/workflow "thrown-err-tool-leaf"
                          (sheet/blackboard {:q :string :a :string})
                          (sheet/tool "lookup" :tool "search" :reads [:q] :writes [:a])))
          t0 (System/currentTimeMillis)
          result (sheet/execute ctx sheet-id {:q "x"} :timeout-ms 8000)
          elapsed (- (System/currentTimeMillis) t0)]
      (is (= :failure (:status result)) (pr-str (select-keys result [:status :error])))
      (is (< elapsed 4000) (str "failed within 4s, took " elapsed "ms"))
      (is (some? (re-find #"AssertionError" (str (:error result)))) (pr-str (:error result))))))
