(ns ai.obney.orc.orc-service.replay-efficiency-test
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn increment-value [{:keys [inputs]}] {:out (inc (:n inputs))})

(defn- completed [ctx]
  (let [sid (orc/build-workflow! ctx
              (orc/workflow "replay-reads"
                (orc/blackboard {:n :int :out :int})
                (orc/code "increment"
                  :fn "ai.obney.orc.orc-service.replay-efficiency-test/increment-value"
                  :reads [:n] :writes [:out])))
        run (orc/execute ctx sid {:n 4})]
    (is (= :success (:status run)))
    [sid (:trace-id run)]))

(defn- replay [ctx tid]
  (let [caller (Thread/currentThread)
        read! es/read
        reads (atom [])
        result (with-redefs [es/read (fn [store q]
                                       (when (= caller (Thread/currentThread)) (swap! reads conj q))
                                       (read! store q))]
                 (processors/execute-tree nil ctx {:stable-tick-id tid :timeout-ms 1000}))]
    (is (= :success (:status result)))
    (is (true? (:replayed? result)))
    (is (= {:n 4 :out 5} (:outputs result)))
    @reads))

(deftest completed-child-reuses-stored-outcomes
  (h/with-async-test-context [ctx]
    (let [[_ tid] (completed ctx)
          reads (filter #(= #{[:tick tid]} (:tags %)) (replay ctx tid))]
      (is (every? :types reads))
      (is (= 1 (count (filter #(contains? (:types %) :sheet/node-execution-completed) reads))))
      (is (= 1 (count (filter #(and (contains? (:types %) :sheet/execution-value-written)
                                     (nil? (:after %))) reads)))))))

(deftest replay-ownership-reads-only-new-sheet-events
  (h/with-async-test-context [ctx]
    (let [[sid tid] (completed ctx)
          ownership #(filter (fn [q] (= #{[:sheet sid]} (:tags q))) (replay ctx tid))]
      (is (seq (ownership)))
      (is (every? :after (ownership))))))
