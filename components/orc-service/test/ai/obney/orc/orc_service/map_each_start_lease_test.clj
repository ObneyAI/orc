(ns ai.obney.orc.orc-service.map-each-start-lease-test
  "A windowed map-each item's start carries the ownership lease from the moment
   it is recorded (spec orc-service CheckpointedResearcherExecution /
   OwnedWorkIsNotAbandoned), and a child run inherits its parent's assessment
   origin (RunOrigin / OriginIsRecordedAndInherited)."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def ^:private state (atom nil))

(defn stop-after-first-item [{:keys [inputs]}]
  (let [{:keys [calls leaf-processor]} @state
        item (:item inputs)]
    (when (= 1 (count (swap! calls conj item)))
      (tp/stop leaf-processor))
    {:item (* 10 item)}))

(defn leaf [_] {:answer "leaf"})

(defn- an-hour-later [ctx]
  (assoc ctx :orc/clock-fn #(.plusSeconds (java.time.Instant/now) 3600)))

(defn- tick-events [ctx tick-id]
  (into [] (es/read (:event-store ctx)
                    {:tenant-id (:tenant-id ctx) :tags #{[:tick tick-id]}})))

(defn- child-starts [ctx tick-id child-id]
  (filterv #(and (= :sheet/node-execution-started (:event/type %))
                 (= child-id (:node-id %)))
           (tick-events ctx tick-id)))

(deftest a-windowed-map-each-start-after-a-completion-carries-its-lease
  (h/with-async-test-context [ctx]
    (let [calls (atom [])
          leaf-processor (get-in ctx [:processors :sheet/execute-leaf-node])
          workflow (sheet/workflow "map-each-start-lease"
                     (sheet/blackboard {:items [:vector :int]
                                        :item :int
                                        :results [:vector :int]})
                     (sheet/map-each "leased-map"
                       :from :items :as :item :into :results :parallel 1
                       (sheet/code "multiply"
                         :fn "ai.obney.orc.orc-service.map-each-start-lease-test/stop-after-first-item"
                         :reads [:item] :writes [:item])))
          sheet-id (sheet/build-workflow! ctx workflow)
          child-id (->> (sheet/get-nodes-for-sheet ctx sheet-id)
                        (some #(when (= "multiply" (:name %)) (:id %))))]
      (reset! state {:calls calls :leaf-processor leaf-processor})
      (let [{:keys [tick-id]} (sheet/execute-stream ctx sheet-id {:items [1 2 3]}
                                                    :timeout-ms 10000)]
        (try
          (is (h/settle-until! #(= 2 (count (child-starts ctx tick-id child-id)))
                               :timeout-ms 5000)
              "the second item's start was recorded after the first completed")
          (let [second-start (second (child-starts ctx tick-id child-id))]
            (is (some? (:lease-owner second-start)) "the start names its owner")
            (is (some? (:lease-expires-at second-start)) "the start carries an expiry")
            (testing "recovery honours the lease"
              (is (empty? (filter :resumed? (sheet/resume-in-progress! ctx)))
                  "a scan before the lease expires does not resume the start")
              (is (= 1 (count (filter :resumed?
                                      (sheet/resume-in-progress! (an-hour-later ctx)))))
                  "a scan after the lease expires resumes it")))
          (finally
            (sheet/cancel! ctx tick-id)
            (reset! state nil)))))))

(deftest a-child-run-inherits-its-parents-assessment-origin
  (h/with-async-test-context [ctx]
    (let [sheet-id (sheet/build-workflow!
                     ctx (sheet/workflow (str "assessment-child-" (random-uuid))
                           (sheet/blackboard {:answer [:string {:description "Output"}]})
                           (sheet/code "leaf" :fn "ai.obney.orc.orc-service.map-each-start-lease-test/leaf"
                             :writes [:answer])))
          assessment {:assessment-id (random-uuid)}
          started #(into [] (filter (fn [e] (= :sheet/tree-tick-started (:event/type e))))
                         (h/read-all-events ctx))
          parent-result (sheet/execute ctx sheet-id {} :timeout-ms 30000
                                       :assessment-origin assessment)
          [parent-start] (started)
          child-result (sheet/execute ctx sheet-id {} :timeout-ms 30000
                                      :parent-tick-id (:tick-id parent-start))
          child-start (first (remove #(= (:tick-id parent-start) (:tick-id %)) (started)))]
      (is (= :success (:status parent-result)) (pr-str parent-result))
      (is (= :success (:status child-result)) (pr-str child-result))
      (is (= assessment (sheet/assessment-origin ctx (:tick-id parent-start))))
      (is (= assessment (get-in child-start [:options :assessment-origin]))
          "the child run's start records its parent's assessment origin")
      (is (= assessment (sheet/assessment-origin ctx (:tick-id child-start)))))))
