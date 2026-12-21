(ns ai.obney.orc.orc-service.ancestry-efficiency-test
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(deftest one-canonical-start-read-for-completion
  (h/with-async-test-context [ctx]
    (let [sid (random-uuid)
          tid (random-uuid)
          issue! (fn [name fields]
                   (cp/process-command
                    (assoc ctx :command
                           (merge {:command/id (random-uuid) :command/timestamp (time/now)
                                   :command/name name :sheet-id sid :tick-id tid} fields))))
          read! es/read
          caller (Thread/currentThread)
          requests (atom [])]
      (issue! :sheet/emit-tick-started {})
      (is (some #(= :sheet/tree-tick-started (:event/type %)) (h/read-tick-events ctx tid)))
      (with-redefs [es/read (fn [store q]
                              (when (and (= caller (Thread/currentThread))
                                         (= #{:sheet/tree-tick-started} (:types q))
                                         (= #{[:tick tid]} (:tags q)))
                                (swap! requests conj q))
                              (read! store q))]
        (issue! :sheet/emit-tick-completed {:root-status :success}))
      (is (some #(= :sheet/tree-tick-completed (:event/type %)) (h/read-tick-events ctx tid)))
      (is (= [1] (mapv :limit @requests))))))

(defn increment-value [{:keys [inputs]}]
  {:counter (str (inc (parse-long (:counter inputs))))})

(deftest routing-reuses-start-evidence-and-preserves-budget-tags
  (h/with-async-test-context [ctx]
    (let [n 16
          sid (sheet/build-workflow! ctx
                (sheet/workflow "budget-tags"
                  (sheet/blackboard {:counter :string})
                  (apply sheet/sequence "steps"
                         (for [i (range n)]
                           (sheet/code (str "step-" i)
                             :fn "ai.obney.orc.orc-service.ancestry-efficiency-test/increment-value"
                             :reads [:counter] :writes [:counter])))))
          tid (random-uuid)
          read! es/read
          cold (atom 0)
          result (with-redefs [es/read
                               (fn [store q]
                                 (when (and (= #{:sheet/tree-tick-started} (:types q))
                                            (= #{[:tick tid]} (:tags q))
                                            (not (:after q)))
                                   (swap! cold inc))
                                 (read! store q))]
                   (sheet/execute ctx sid {:counter "0"} :tick-id tid :llm-call-budget 3 :timeout-ms 30000))
          nodes (filter #(#{:sheet/node-execution-started :sheet/node-execution-completed} (:event/type %))
                        (h/read-tick-events ctx tid))]
      (is (= :success (:status result)))
      (is (= "16" (get-in result [:outputs :counter])))
      (is (= (* 2 n) (count nodes)))
      (is (every? #(contains? (:event/tags %) [:llm-budget-root tid]) nodes))
      (is (<= 1 @cold 8)))))

(deftest status-reads-only-the-tick-lifecycle
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "tick-state"
                  (sheet/blackboard {:counter :string})
                  (sheet/code "step" :fn "ai.obney.orc.orc-service.ancestry-efficiency-test/increment-value"
                    :reads [:counter] :writes [:counter])))
          result (sheet/execute ctx sid {:counter "0"} :timeout-ms 10000)
          done (:trace-id result)
          cancelled (random-uuid)
          caller (Thread/currentThread)
          reads (atom [])
          read! es/read]
      (is (= "1" (get-in result [:outputs :counter])))
      (is (seq (:command-result/events
                (cp/process-command
                 (assoc ctx :command {:command/id (random-uuid) :command/timestamp (time/now)
                                      :command/name :sheet/emit-tick-started
                                      :sheet-id sid :tick-id cancelled})))))
      (is (= {:cancelled [cancelled]} (sheet/cancel! ctx cancelled)))
      (with-redefs [es/read (fn [store q]
                              (when (= caller (Thread/currentThread))
                                (swap! reads conj q))
                              (read! store q))]
        (let [statuses (mapv #(sheet/get-tick ctx %) [done cancelled])]
          (is (= [:completed :cancelled] (mapv :status statuses)))
          (is (= [done cancelled] (mapv :id statuses)))
          (is (= :success (:root-status (first statuses))))))
      (is (= [#{[:tick done]} #{[:tick cancelled]}] (mapv :tags @reads)))
      (is (every? #(= #{:sheet/tree-tick-started :sheet/tree-tick-completed :sheet/tick-cancelled}
                      (:types %)) @reads)))))

(deftest completing-a-node-shares-one-current-lifecycle-read
  (h/with-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "completion-routing"
                  (sheet/blackboard {:counter :string})
                  (sheet/code "step" :fn "ai.obney.orc.orc-service.ancestry-efficiency-test/increment-value"
                    :reads [:counter] :writes [:counter])))
          tid (random-uuid)
          start (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tid)
                                          :inputs {:counter "0"} :options {:llm-call-budget 3}))
          node-id (some #(get-in % [:execution-snapshot :root-node-id]) (:command-result/events start))
          complete #(h/run-command ctx {:command/name :sheet/complete-node-execution
                                        :command/id (random-uuid) :command/timestamp (time/now)
                                        :sheet-id sid :tick-id tid :node-id node-id
                                        :node-type :code :status :success :writes {:counter "1"}})
          requests (atom [])
          read! es/read]
      (is (uuid? node-id) (pr-str (mapv keys (:command-result/events start))))
      (let [completed (with-redefs [es/read (fn [store q]
                                              (when (= #{[:tick tid]} (:tags q))
                                                (swap! requests conj q))
                                              (read! store q))]
                        (:command-result/events (complete)))]
        (is (= [:sheet/execution-value-written :sheet/node-execution-completed]
               (mapv :event/type completed)))
        (is (contains? (:event/tags (last completed)) [:llm-budget-root tid]))
        (is (= 1 (count @requests)) (pr-str (mapv :types @requests))))
      (is (= {:cancelled [tid]} (sheet/cancel! ctx tid)))
      (let [before (es/head (:event-store ctx) (:tenant-id ctx))
            late (complete)]
        (is (nil? (:cognitect.anomalies/category late)))
        (is (empty? (:command-result/events late)))
        (is (= before (es/head (:event-store ctx) (:tenant-id ctx))))
        (is (= :cancelled (:status (sheet/get-tick ctx tid)))))
      (is (= 1 (count (filter #(= :sheet/node-execution-completed (:event/type %))
                              (h/read-tick-events ctx tid))))))))

(deftest a-checkpointed-child-cannot-advance-the-budget-owners-frontier
  (let [parent (random-uuid)
        child (random-uuid)
        deferred (promise)
        registry @tp/processor-registry*
        handler (get-in registry [:sheet/start-tree-tick :handler-fn])
        defer-once (fn [{:keys [event] :as ctx}]
                     (if (and (= parent (:tick-id event)) (not (realized? deferred)))
                       (do (deliver deferred event) nil)
                       (handler ctx)))]
    (with-redefs [tp/processor-registry*
                  (atom (assoc-in registry [:sheet/start-tree-tick :handler-fn] defer-once))]
      (h/with-async-test-context [ctx {:processor-namespaces #{"sheet"}}]
        (let [sid (sheet/build-workflow! ctx
                    (sheet/workflow "Shared budget"
                      (sheet/blackboard {:counter :string})
                      (sheet/sequence "steps"
                        (sheet/code "inc" :fn "ai.obney.orc.orc-service.ancestry-efficiency-test/increment-value"
                          :reads [:counter] :writes [:counter]))))
              start! (fn [id n opts]
                       (h/run-command ctx
                         (cond-> (assoc (h/make-tick-tree-command sid :tick-id id)
                                        :inputs {:counter n} :options opts)
                           (= child id) (assoc :parent-tick-id parent))))
              starts (fn []
                       (filter #(= :sheet/node-execution-started (:event/type %))
                               (h/read-tick-events ctx parent)))
              finish? #(h/trace-stored? ctx %)]
          (is (seq (:command-result/events (start! parent "0" {:llm-call-budget 2}))))
          (is (= parent (:tick-id (deref deferred 3000 nil))))
          (is (seq (:command-result/events (start! child "20" {:checkpointed-campaign? true}))))
          (is (h/settle-until! #(finish? child)))
          (is (= [child] (mapv :tick-id (starts))))
          (when (realized? deferred)
            (rmp/l1-clear!)
            (pubsub/pub (:event-pubsub ctx)
                        {:message (assoc @deferred :grain/tenant-id (:tenant-id ctx))})
            (is (h/settle-until! #(finish? parent) :timeout-ms 4000))
            (is (= [child parent] (mapv :tick-id (starts))))
            (is (= 1 (count (set (map :node-id (starts))))))
            (is (every? #(contains? (:event/tags %) [:llm-budget-root parent]) (starts)))
            (is (= {parent "1" child "21"}
                   (into {} (for [entry (sheet/get-execution-family ctx parent)]
                              [(:tick-id entry) (get-in entry [:outputs :counter])]))))
            (doseq [{:keys [tick-id node-id] :as start} (starts)]
              (let [trace (get-in (h/run-query ctx (h/make-get-trace-query tick-id))
                                  [:query/result :trace])
                    entries (filter #(= node-id (:node-id %)) (:node-traces trace))]
                (is (= :success (:status trace)))
                (is (= parent (:root-trace-id trace)))
                (is (= (when (= child tick-id) parent) (:parent-trace-id trace)))
                (is (= [(:event/id start)] (mapv :trace-instance-id entries)))))
            (rmp/l1-clear!)
            (is (nil? (handler (assoc ctx :event @deferred))))))))))

(deftest reattaching-an-existing-run-only-checks-for-one-start
  (h/with-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "Reattach"
                  (sheet/blackboard {:counter :string})
                  (sheet/code "inc" :fn "ai.obney.orc.orc-service.ancestry-efficiency-test/increment-value"
                    :reads [:counter] :writes [:counter])))
          tid (random-uuid)
          start #(h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tid)
                                           :inputs {:counter "0"}))
          read! es/read
          seen (atom [])]
      (is (seq (:command-result/events (start))))
      (let [original (h/read-tick-events ctx tid)]
        (with-redefs [es/read (fn [store q]
                                (swap! seen conj q)
                                (read! store q))]
          (is (empty? (:command-result/events (start)))))
        (is (= original (h/read-tick-events ctx tid)))
        (is (= [{:tenant-id (:tenant-id ctx) :types #{:sheet/tree-tick-started}
                 :tags #{[:tick tid]} :limit 1}] @seen))))))

(deftest researcher-retries-check-only-the-latest-checkpoint-and-action
  (h/with-test-context [ctx]
    (let [sid (random-uuid)
          tid (random-uuid)
          nid (random-uuid)
          request (fn [cmd fields]
                    (h/run-command ctx (merge {:command/id (random-uuid) :command/timestamp (time/now)
                                               :command/name cmd :sheet-id sid :tick-id tid :node-id nid}
                                              fields)))
          checkpoint #(request :sheet/checkpoint-researcher-iteration
                               {:checkpoint {:version 1 :next-iteration %} :resume? false :inputs {}})
          receipt #(request :sheet/record-researcher-action
                            {:action-id "tool-receipt" :action-kind :tool :iteration 4
                             :result {:content "ok"} :completed-at (str (time/now))})
          read! es/read
          calls (atom [])]
      (doseq [n (range 1 5)]
        (is (= [:rlm/researcher-checkpointed] (mapv :event/type (:command-result/events (checkpoint n))))))
      (is (= [:rlm/researcher-action-completed] (mapv :event/type (:command-result/events (receipt)))))
      (let [before (h/read-tick-events ctx tid)]
        (with-redefs [es/read (fn [store query]
                                (swap! calls conj query)
                                (read! store query))]
          (is (= [] (:command-result/events (checkpoint 2))))
          (is (= [] (:command-result/events (receipt)))))
        (is (= before (h/read-tick-events ctx tid))))
      (let [by-node (filter #(= #{[:tick tid] [:node nid]} (:tags %)) @calls)
            by-action (filter #(= #{:rlm/researcher-action-completed} (:types %)) @calls)
            scope {:tags #{[:tick tid]} :partition-key sid}]
        (is (= 1 (count by-node) (count by-action)))
        (is (= #{:rlm/researcher-checkpointed} (:types (first by-node))))
        (is (true? (:reverse? (first by-node))))
        (is (= 1 (:limit (first by-node)) (:limit (first by-action))))
        (is (= 4 (get-in (rmp/project ctx :sheet/researcher-checkpoints scope)
                         [[tid nid] :checkpoint :next-iteration])))
        (is (= {:content "ok"} (get-in (rmp/project ctx :sheet/researcher-actions scope)
                                       [[tid nid "tool-receipt"] :result])))))))
