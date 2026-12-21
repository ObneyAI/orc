(ns ai.obney.orc.orc-service.run-origin-without-inputs-test
  "A run started without inputs records its options on its start event, as a run with inputs
   does, so its origin is recorded at start (spec orc-service RunOrigin /
   OriginIsRecordedAndInherited)."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]))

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

(deftest a-definition-is-local-unless-a-system-tenant-is-configured
  (h/with-async-test-context [ctx {:context {:tenant-id (random-uuid)}}]
    (let [shared (assoc ctx :tenant-id (random-uuid))
          sid (orc/build-workflow! shared (leaf-workflow))
          issue (fn [context]
                  (h/run-command context {:command/id (random-uuid)
                                          :command/timestamp (time/now)
                                          :command/name :sheet/tick-tree
                                          :tick-id (random-uuid)
                                          :sheet-id sid}))
          foreign (issue ctx)
          delegated (issue (assoc ctx :system-tenant-id (:tenant-id shared)))
          local (issue shared)]
      (is (= :cognitect.anomalies/not-found (:cognitect.anomalies/category foreign)))
      (doseq [[owner result] [[ctx delegated] [shared local]]]
        (let [tid (:tick-id (first (:command-result/events result)))]
          (is (uuid? tid))
          (is (= sid (:sheet-id (start-of owner tid))))
          (is (nil? (start-of (if (= ctx owner) shared ctx) tid))))))))

(deftest repeated-assessment-gates-do-not-reread-the-workflow
  (h/with-test-context [ctx]
    (let [sid (orc/build-workflow! ctx (leaf-workflow))
          tid (random-uuid)
          assessment {:assessment-id (random-uuid)}
          start (assoc (h/make-tick-tree-command sid :tick-id tid)
                       :options {:assessment-origin assessment})
          result (h/run-command ctx start)
          read! es/read
          reads (atom [])
          check (fn [ctx] [(orc/assessment-or-optimization? ctx tid)
                           (orc/assessment-origin ctx tid)
                           (orc/optimization-origin ctx tid)])]
      (is (some :tick-id (:command-result/events result)))
      (is (= [true assessment nil] (check (dissoc ctx :cache))))
      (rmp/l1-clear!)
      (with-redefs [es/read (fn [db args]
                              (when (and (= #{[:tick tid]} (:tags args))
                                         (= #{:sheet/tree-tick-started} (:types args))
                                         (not (:after args)))
                                (swap! reads conj args))
                              (read! db args))]
        (dotimes [_ 6] (is (= [true assessment nil] (check ctx)))))
      (is (= 1 (count @reads))))))
