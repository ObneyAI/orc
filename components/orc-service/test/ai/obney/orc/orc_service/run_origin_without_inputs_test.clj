(ns ai.obney.orc.orc-service.run-origin-without-inputs-test
  "A run started without inputs records its options on its start event, as a run with inputs
   does, so its origin is recorded at start (spec orc-service RunOrigin /
   OriginIsRecordedAndInherited)."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.time.interface :as time]))

(defn leaf [_] {:answer "leaf"})

(defn- leaf-workflow []
  (orc/workflow (str "origin-no-inputs-" (random-uuid))
    (orc/blackboard {:answer [:string {:description "Output"}]})
    (orc/code "leaf" :fn "ai.obney.orc.orc-service.run-origin-without-inputs-test/leaf"
      :writes [:answer])))

(defn- start-of [ctx tick-id]
  (first (filter #(and (= :sheet/tree-tick-started (:event/type %)) (= tick-id (:tick-id %)))
                 (h/read-all-events ctx))))

(deftest a-run-started-without-inputs-records-its-origin
  (h/with-async-test-context [ctx]
    (let [sheet (orc/build-workflow! ctx (leaf-workflow))
          tick-id (random-uuid)
          optimization {:optimization-id (random-uuid)}
          assessment {:assessment-id (random-uuid)}]
      (h/run-command ctx {:command/id (random-uuid)
                          :command/timestamp (time/now)
                          :command/name :sheet/tick-tree
                          :sheet-id sheet
                          :tick-id tick-id
                          :options {:optimization-origin optimization
                                    :assessment-origin assessment}})
      (let [start (start-of ctx tick-id)]
        (is (some? start) "the run started")
        (is (= optimization (get-in start [:options :optimization-origin])))
        (is (= assessment (get-in start [:options :assessment-origin])))
        (is (= optimization (orc/optimization-origin ctx tick-id)))
        (is (= assessment (orc/assessment-origin ctx tick-id)))))))
