(ns ai.obney.orc.orc-service.trace-publication-efficiency-test
  (:require [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.orc-service.core.commands :as commands]
            [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is]]))

(defn increment-counter [{:keys [inputs]}]
  {:counter (str (inc (parse-long (:counter inputs))))})

(deftest only-terminal-evidence-reaches-storage
  (let [calls (atom [])
        process cp/process-command]
    (with-redefs [cp/process-command
                  (fn [{:keys [command] :as ctx}]
                    (let [result (process ctx)]
                      (when (#{:sheet/store-execution-trace :sheet/refresh-execution-trace}
                              (:command/name command))
                        (swap! calls conj [(:command/name command) (:status command)
                                           (:cognitect.anomalies/category result)]))
                      result))]
      (h/with-async-test-context [ctx]
        (let [sid (sheet/build-workflow! ctx
                    (sheet/workflow "retick-publication"
                      (sheet/blackboard {:counter :string})
                      (sheet/sequence "root"
                        (sheet/code "increment"
                          :fn "ai.obney.orc.orc-service.trace-publication-efficiency-test/increment-counter"
                          :reads [:counter] :writes [:counter])
                        (sheet/condition "done"
                          :check {:key :counter :op :equals :value "2" :on-fail :running}))))
              result (sheet/execute ctx sid {:counter "0"} :max-ticks 3 :timeout-ms 5000)
              id (:trace-id result)
              trace #(get-in (h/run-query ctx (h/make-get-trace-query id)) [:query/result :trace])]
          (is (= :success (:status result)))
          (is (h/settle-until! #(= :success (:status (trace)))))
          (is (= 2 (:consumed-ticks (trace))))
          (is (h/settle-until! #(= 6 (count (:node-traces (trace))))))
          (doseq [event (filter #(= :sheet/tree-tick-completed (:event/type %))
                                (h/read-tick-events ctx id))]
            (processors/assemble-execution-trace
             (assoc ctx :event event :orc/submit-background! (fn [task] (task))))))))
    (is (= [[:sheet/store-execution-trace :success nil]]
           (filter #(= :sheet/store-execution-trace (first %)) @calls)))
    (is (every? #(= [:success nil] (subvec % 1)) @calls))))

(deftest larger-count-cannot-erase-execution-evidence
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "preserve-evidence"
                  (sheet/blackboard {:counter :string})
                  (sheet/code "increment"
                    :fn "ai.obney.orc.orc-service.trace-publication-efficiency-test/increment-counter"
                    :reads [:counter] :writes [:counter])))
          result (sheet/execute ctx sid {:counter "0"} :timeout-ms 5000)
          trace #(get-in (h/run-query ctx (h/make-get-trace-query (:trace-id result)))
                         [:query/result :trace])]
      (is (= :success (:status result)))
      (is (h/settle-until! #(seq (:node-traces (trace)))))
      (let [before (trace)
            rejected (commands/publish! ctx (-> before
                                                (update :source-event-count inc)
                                                (assoc :node-traces [])))]
        (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category rejected)))
        (is (= before (trace)))))))

(deftest settled-redelivery-skips-assembly
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "settled"
                  (sheet/blackboard {:counter :string})
                  (sheet/sequence "root"
                    (sheet/code "increment"
                      :fn "ai.obney.orc.orc-service.trace-publication-efficiency-test/increment-counter"
                      :reads [:counter] :writes [:counter]))))
          result (sheet/execute ctx sid {:counter "0"})
          tid (:trace-id result)
          events #(h/read-tick-events ctx tid)
          trace #(get-in (h/run-query ctx (h/make-get-trace-query tid)) [:query/result :trace])
          builds (atom 0)
          build commands/build-terminal-trace]
      (is (= "1" (get-in result [:outputs :counter])))
      (is (h/settle-until! #(= 2 (count (:node-traces (trace))))))
      (let [saved (trace)
            by-type (group-by :event/type (events))
            terminal (first (:sheet/tree-tick-completed by-type))
            summary (first (:sheet/ephemeral-evaluations-recorded by-type))
            sync-ctx (assoc ctx :orc/submit-background! (fn [task] (task)))]
        (is (some? terminal))
        (is (some? summary))
        (with-redefs [commands/build-terminal-trace
                      (fn [context event]
                        (when (= tid (:tick-id event)) (swap! builds inc))
                        (build context event))]
          (processors/assemble-execution-trace (assoc sync-ctx :event terminal))
          (processors/refresh-terminal-execution-trace (assoc sync-ctx :event summary)))
        (is (zero? @builds))
        (is (= saved (trace)))))))

(defn- occurrence [name]
  {:node-id (random-uuid) :trace-instance-id (random-uuid)
   :node-type :leaf :node-name name :path [name] :status :success
   :started-at "2026-08-26T12:00:00Z" :completed-at "2026-08-26T12:00:01Z"})

(defn- trace-record [nodes]
  (let [id (random-uuid)]
    {:trace-id id :sheet-id (random-uuid) :root-trace-id id :child-trace-ids []
     :started-at "2026-08-26T12:00:00Z" :completed-at "2026-08-26T12:00:01Z"
     :duration-ms 1000 :status :success :source-event-count 4
     :input-snapshot {} :output-snapshot {} :node-traces nodes}))

(defn- revise! [ctx trace]
  (h/run-command ctx
                 (assoc trace :command/id (random-uuid)
                        :command/timestamp (java.time.OffsetDateTime/now)
                        :command/name :sheet/refresh-execution-trace
                        :source-event-count 5)))

(defn- projected [ctx id]
  (get-in (h/run-query ctx (h/make-get-trace-query id)) [:query/result :trace]))

(deftest legacy-trace-rows-gain-instance-ids-without-losing-occurrences
  (h/with-test-context [ctx]
    (let [a (occurrence "first")
          b (assoc a :trace-instance-id (random-uuid) :started-at "2026-08-26T12:00:00.500Z")
          legacy (mapv #(dissoc % :trace-instance-id) [a b])
          prior (trace-record legacy)
          id (:trace-id prior)
          enriched [a (occurrence "inserted") b]]
      (is (nil? (:cognitect.anomalies/category (commands/publish! ctx prior))))
      (is (= legacy (:node-traces (projected ctx id))))
      (is (nil? (:cognitect.anomalies/category (revise! ctx (assoc prior :node-traces enriched)))))
      (is (= enriched (:node-traces (projected ctx id))))
      (is (= [:sheet/execution-traced :sheet/execution-trace-refreshed]
             (mapv :event/type (h/read-tick-events ctx id)))))))

(deftest refresh-must-retain-ordered-unique-executions-and-their-evidence
  (h/with-test-context [ctx]
    (let [a (assoc (occurrence "write") :write-keys [:out] :output-profile {:out {:type :string}})
          b (occurrence "read")
          c (occurrence "more")
          before (assoc (trace-record [a b]) :child-trace-ids [(random-uuid)]
                        :status :failure :terminal-reason :failure :error "parallel failure"
                        :researcher-events [{:type :resume :at "2026-08-26T12:00:00Z"}])]
      (doseq [[reason candidate]
              [[:reordered (assoc before :node-traces [b a c])]
               [:duplicated (assoc before :node-traces [a a b c])]
               [:erased-output (assoc before :node-traces [(dissoc a :write-keys :output-profile) b c])]
               [:changed-root (assoc before :root-trace-id (random-uuid))]
               [:erased-terminal (dissoc before :terminal-reason :error)]
               [:changed-end (assoc before :completed-at "2026-08-26T12:00:02Z")]
               [:missing-child (assoc before :child-trace-ids [])]
               [:missing-history (dissoc before :researcher-events)]]]
        (let [id (random-uuid)]
          (is (nil? (:cognitect.anomalies/category (commands/publish! ctx (assoc before :trace-id id)))))
          (is (= :cognitect.anomalies/conflict
                 (:cognitect.anomalies/category (revise! ctx (assoc candidate :trace-id id))))
              (str reason))
          (is (= [:sheet/execution-traced] (mapv :event/type (h/read-tick-events ctx id))))
          (is (= [a b] (:node-traces (projected ctx id)))))))))

(deftest late-results-preserve-separate-visits-and-can-enrich-evidence
  (h/with-test-context [ctx]
    (let [first-visit (assoc (occurrence "item") :exec-context {:index 0}
                             :write-keys [:out] :output-profile {:out {:type :string}})
          pending (-> first-visit
                      (assoc :trace-instance-id (random-uuid) :exec-context {:index 1} :status :running)
                      (dissoc :completed-at :write-keys :output-profile))
          prior (trace-record [first-visit pending])
          parent (assoc (occurrence "parent") :node-type :map-each)
          completed [(-> first-visit
                         (assoc-in [:output-profile :out :length] 8)
                         (assoc :parent-trace-instance-id (:trace-instance-id parent)))
                     (assoc pending :status :success :completed-at "2026-08-26T12:00:02Z"
                            :parent-trace-instance-id (:trace-instance-id parent))
                     parent]]
      (is (nil? (:cognitect.anomalies/category (commands/publish! ctx prior))))
      (is (nil? (:cognitect.anomalies/category (commands/publish!
                                               ctx (assoc prior :node-traces completed :source-event-count 6)))))
      (is (= completed (:node-traces (projected ctx (:trace-id prior))))))))

(deftest creation-race-compares-the-winner-before-sending-a-refresh
  (h/with-test-context [ctx]
    (doseq [new-evidence? [false true]]
      (let [prior (trace-record [(occurrence "first")])
            tid (:trace-id prior)
            candidate (if new-evidence?
                        (-> prior (update :node-traces conj (occurrence "late"))
                            (update :source-event-count inc))
                        prior)
            commands (atom 0)
            competing (atom nil)
            next-id (fn []
                      (when (= 1 (swap! commands inc))
                        (reset! competing (commands/publish! ctx prior)))
                      (random-uuid))
            outcome (commands/publish! (assoc ctx :orc/new-command-id! next-id) candidate)]
        (is (seq (:command-result/events @competing)))
        (is (= (when-not new-evidence? :cognitect.anomalies/conflict)
               (:cognitect.anomalies/category outcome)))
        (is (= (if new-evidence? 2 1) @commands))
        (is (= (cond-> [:sheet/execution-traced] new-evidence? (conj :sheet/execution-trace-refreshed))
               (mapv :event/type (h/read-tick-events ctx tid))))
        (is (= (:node-traces candidate) (:node-traces (projected ctx tid))))))))

(defn- check-warm-completion [ctx]
  (let [read! es/read
        head es/head
        scoped rmp/scoped-context
        owner (Thread/currentThread)
        record (fn [calls value]
                 (when (identical? owner (Thread/currentThread))
                   (swap! calls conj value)))
        scopes (atom []) heads (atom []) reads (atom [])
        result (with-redefs [es/head (fn [store tenant]
                                       (record heads tenant)
                                       (head store tenant))
                             es/read (fn [store query]
                                       (record reads query)
                                       (read! store query))
                             rmp/scoped-context (fn [c scope]
                                                  (record scopes scope)
                                                  (scoped c scope))]
                 (processors/sheet-complete-tree-tick ctx))]
    (is (= [{:tags #{[:tick (get-in ctx [:event :tick-id])]}}] @scopes))
    (is (= [(:tenant-id ctx)] @heads))
    (is (empty? @reads) "An up-to-date lifecycle needs only a tenant head check")
    result))

(deftest live-child-completion-needs-one-lifecycle-read
  (h/with-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "running-root"
                  (sheet/blackboard {:counter :string})
                  (sheet/sequence "root"
                    (sheet/code "step" :fn "ai.obney.orc.orc-service.trace-publication-efficiency-test/increment-counter"
                      :reads [:counter] :writes [:counter]))))
          tid (random-uuid)
          node-id (:id (first (filter #(= "step" (:name %)) (sheet/get-nodes-for-sheet ctx sid))))
          start (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tid) :inputs {:counter "0"}))
          completed (h/run-command ctx {:command/name :sheet/complete-node-execution
                                        :command/id (random-uuid) :command/timestamp (time/now)
                                        :sheet-id sid :tick-id tid :node-id node-id
                                        :node-type :code :status :success :writes {:counter "1"}})
          history #(h/read-tick-events ctx tid)
          event (first (filter #(= :sheet/node-execution-completed (:event/type %)) (history)))]
      (is (seq (:command-result/events start)))
      (is (seq (:command-result/events completed)))
      (is (uuid? (:event/id event)))
      (is (= :running (:status (sheet/get-tick ctx tid))))
      (is (empty? (:result/events (check-warm-completion (assoc ctx :event event)))))
      (is (not-any? #(#{:sheet/execution-traced :sheet/execution-trace-refreshed}
                       (:event/type %)) (history))))))

(deftest cancellation-keeps-new-routing-evidence-without-empty-transactions
  (doseq [composite? [false true]]
    (h/with-async-test-context [ctx {:processor-namespaces #{}}]
      (let [leaf (sheet/code "step"
                   :fn "ai.obney.orc.orc-service.trace-publication-efficiency-test/increment-counter"
                   :reads [:counter] :writes [:counter])
            sid (sheet/build-workflow! ctx
                  (sheet/workflow "cancel during delivery"
                    (sheet/blackboard {:counter :string})
                    (if composite? (sheet/sequence "root" leaf) leaf)))
            tid (random-uuid)
            node-id (:id (first (filter #(= "step" (:name %)) (sheet/get-nodes-for-sheet ctx sid))))
            handle (if composite? processors/sheet-handle-child-completion processors/sheet-complete-tree-tick)
            history #(h/read-tick-events ctx tid)
            summaries #(filter (comp #{:sheet/ephemeral-evaluations-recorded} :event/type) (history))
            delivered (promise)
            subscriber (h/start-test-subscriber ctx
                         {:topics [:sheet/node-execution-completed]
                          :handler-fn (fn [runtime]
                                        (let [cancelled (sheet/cancel! runtime tid)
                                              reply (handle runtime)]
                                          (deliver delivered [cancelled (:event runtime) reply])
                                          reply))})]
        (try
          (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tid) :inputs {:counter "0"}))
          (h/run-command ctx {:command/name :sheet/complete-node-execution
                              :command/id (random-uuid) :command/timestamp (time/now)
                              :sheet-id sid :tick-id tid :node-id node-id
                              :node-type :code :status :success :writes {:counter "1"}})
          (let [[cancelled event reply] (deref delivered 5000 nil)]
            (is (= {:cancelled [tid]} cancelled))
            (is (uuid? (:event/id event)))
            (if composite?
              (do
                (is (= [:sheet/ephemeral-evaluations-recorded] (mapv :event/type (:result/events reply))))
                (is (h/settle-until! #(seq (summaries))))
                (is (= [:success] (mapv :status (mapcat :steps (summaries))))))
              (is (= {} reply)))
            (is (= {} (handle (assoc ctx :event event))) "No routing evidence remains to append")
            (is (= :cancelled (:status (sheet/get-tick ctx tid))))
            (is (not-any? (comp #{:sheet/tree-tick-completed} :event/type) (history)))
            (let [markers (into [] (es/read (:event-store ctx)
                                     {:tenant-id (:tenant-id ctx) :types #{:grain/tx}}))]
              (is (seq markers))
              (is (every? (comp seq :event-ids) markers))))
          (finally
            (h/stop-test-processors! {:processors {:test/delivery subscriber}})))))))

(deftest terminal-and-final-routing-share-the-guarded-append
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "Single terminal append"
                  (sheet/blackboard {:counter :string})
                  (sheet/sequence "root"
                    (sheet/code "increment"
                      :fn "ai.obney.orc.orc-service.trace-publication-efficiency-test/increment-counter"
                      :reads [:counter] :writes [:counter]))))
          tick (random-uuid)
          writes (atom [])
          append! es/append
          result (with-redefs [es/append
                               (fn [store {:keys [events cas] :as request}]
                                 (when (some #(and (= tick (:tick-id %))
                                                   (#{:sheet/tree-tick-completed
                                                      :sheet/ephemeral-evaluations-recorded}
                                                    (:event/type %))) events)
                                   (swap! writes conj [(mapv :event/type events)
                                                       (boolean (:predicate-fn cas))]))
                                 (append! store request))]
                   (let [run (sheet/execute ctx sid {:counter "0"} :tick-id tick :timeout-ms 10000)]
                     (is (h/settle-until!
                          #(= 2 (count (get-in (h/run-query ctx (h/make-get-trace-query tick))
                                               [:query/result :trace :node-traces])))))
                     run))
          events (h/read-tick-events ctx tick)
          pubs (filter #(#{:sheet/execution-traced :sheet/execution-trace-refreshed}
                         (:event/type %)) events)
          nodes (:node-traces (first pubs))
          root (first (filter #(= "root" (:node-name %)) nodes))
          leaf (first (filter #(= "increment" (:node-name %)) nodes))]
      (is (= :success (:status result)))
      (is (= "1" (get-in result [:outputs :counter])))
      (is (= [[[:sheet/tree-tick-completed :sheet/ephemeral-evaluations-recorded] true]] @writes))
      (is (= [:sheet/tree-tick-completed :sheet/ephemeral-evaluations-recorded :sheet/execution-traced]
             (mapv :event/type (take-last 3 events))))
      (is (= [:sheet/execution-traced] (mapv :event/type pubs)))
      (is (= 2 (count nodes)))
      (is (uuid? (:trace-instance-id root)))
      (is (= (:trace-instance-id root) (:parent-trace-instance-id leaf)))
      (let [summary (last (butlast events))
            duplicate (h/run-command ctx
                        {:command/id (random-uuid) :command/timestamp (time/now)
                         :command/name :sheet/emit-tick-completed
                         :sheet-id sid :tick-id tick :iteration 1 :root-status :success
                         :ephemeral-steps (:steps summary)})]
        (is (= (:event/id summary) (:source-through (first pubs))))
        (is (= :cognitect.anomalies/conflict (:cognitect.anomalies/category duplicate)))
        (is (= (mapv :event/id events) (mapv :event/id (h/read-tick-events ctx tick))))))))

(defn- retick-workflow [ctx]
  (sheet/build-workflow! ctx
    (sheet/workflow "retick-parent-links"
      (sheet/blackboard {:counter :string})
      (sheet/sequence "root"
        (sheet/code "increment"
          :fn "ai.obney.orc.orc-service.trace-publication-efficiency-test/increment-counter"
          :reads [:counter] :writes [:counter])
        (sheet/condition "done"
          :check {:key :counter :op :equals :value "2" :on-fail :running})))))

(deftest a-paused-retick-cannot-reopen-a-cancelled-execution
  (h/with-async-test-context [ctx]
    (let [sid (retick-workflow ctx)
          append! es/append
          gate (Object.)
          reached (promise)
          done (promise)
          types [:sheet/tree-tick-completed :sheet/tree-tick-started
                 :sheet/ephemeral-evaluations-recorded]
          intercept (fn [store args]
                      (if (= types (mapv :event/type (:events args)))
                        (do (deliver reached true)
                            (locking gate
                              (let [result (append! store args)]
                                (deliver done (:cognitect.anomalies/category result))
                                result)))
                        (append! store args)))]
      (with-redefs [es/append intercept]
        (let [{:keys [tick-id result]}
              (locking gate
                (let [run (sheet/execute-stream ctx sid {:counter "0"} :max-ticks 2 :timeout-ms 20000)]
                  (is (= true (deref reached 10000 :timeout)))
                  (is (= {:cancelled [(:tick-id run)]} (sheet/cancel! ctx (:tick-id run))))
                  (is (h/settle-until! #(= :cancelled (:status (projected ctx (:tick-id run))))))
                  run))]
          (is (= :cognitect.anomalies/conflict (deref done 5000 :timeout)))
          (is (= {:status :failure :cancelled? true}
                 (select-keys (deref result 5000 nil) [:status :cancelled?])))
          (let [events (h/read-tick-events ctx tick-id)
                facts #(filter (fn [event] (= % (:event/type event))) events)]
            (is (= 1 (count (facts :sheet/tree-tick-started))))
            (is (empty? (facts :sheet/tree-tick-completed)))
            (is (= ["0" "1"] (mapv :value (facts :sheet/execution-value-written))))
            (is (= :cancelled (:status (sheet/get-tick ctx tick-id))))
            (is (= :cancelled (:status (projected ctx tick-id))))))))))

(deftest a-named-poller-resumes-between-a-retick-and-its-checkpoint
  (let [processor :sheet/handle-child-completion
        registry @tp/processor-registry*
        {:keys [topics handler-fn]} (get registry processor)]
    (is (= #{:sheet/node-execution-completed} topics))
    (with-redefs [tp/processor-registry* (atom (dissoc registry processor))]
      (h/with-async-test-context [ctx {:processor-namespaces #{"sheet"}}]
        (let [sid (retick-workflow ctx)
              poll #(tp/start-polling
                     {:event-store (:event-store ctx) :tenant-id (:tenant-id ctx)
                      :topics topics :processor-name processor :poll-interval-ms 25
                      :handler-fn (fn [input] (handler-fn (merge ctx input)))})
              checkpoint #(->> (h/read-all-events ctx)
                               (filter (fn [event] (and (= :grain/todo-processor-checkpoint (:event/type event))
                                                        (= processor (:processor/name event)))))
                               last :triggered-by)
              stopped (promise)
              append! es/append
              first-poller (poll)
              {:keys [tick-id result]}
              (try
                (with-redefs [es/append
                              (fn [store args]
                                (let [reply (append! store args)]
                                  (when (and (:cas args)
                                             (= :running (:root-status (first (:events args))))
                                             (not (:cognitect.anomalies/category reply)))
                                    (reset! (:running first-poller) false)
                                    (deliver stopped true))
                                  reply))]
                  (let [run (sheet/execute-stream ctx sid {:counter "0"} :max-ticks 2 :timeout-ms 20000)]
                    (is (= true (deref stopped 5000 :timeout)))
                    run))
                (finally (tp/stop-polling first-poller)))
              facts (fn [kind] (filter #(= kind (:event/type %)) (h/read-tick-events ctx tick-id)))]
          (is (nil? (checkpoint)))
          (is (= [1 2] (mapv logic/tick-iteration (facts :sheet/tree-tick-started))))
          (let [resumed (poll)]
            (try
              (let [answer (deref result 10000 nil)
                    leaf-id (:event/id (last (facts :sheet/node-execution-completed)))]
                (is (= :success (:status answer)))
                (is (= "2" (get-in answer [:outputs :counter])))
                (is (uuid? leaf-id))
                (is (h/settle-until! #(= leaf-id (checkpoint))))
                (is (h/settle-until! #(= :success (:status (projected ctx tick-id))))))
              (finally (tp/stop-polling resumed))))
          (is (= [1 2] (mapv logic/tick-iteration (facts :sheet/tree-tick-started))))
          (is (= [:running :success] (mapv :root-status (facts :sheet/tree-tick-completed))))
          (is (= ["0" "1" "2"] (mapv :value (facts :sheet/execution-value-written))))
          (is (= {"root" 2 "increment" 2 "done" 2}
                 (frequencies (map :node-name (:node-traces (projected ctx tick-id)))))))))))

(defn- check-split-retick [legacy?]
  (h/with-async-test-context [ctx]
    (let [sid (retick-workflow ctx)
          process cp/process-command
          withheld (promise)
          result (with-redefs [cp/process-command
                               (fn [{:keys [command] :as context}]
                                 (if (and (= :sheet/emit-tick-completed (:command/name command))
                                          (seq (:ephemeral-steps command)))
                                   (do
                                     (deliver withheld (logic/routing-summary-event
                                                         sid (:tick-id command) (:iteration command)
                                                         (:ephemeral-steps command)))
                                     (process (update context :command dissoc :ephemeral-steps)))
                                   (process context)))]
                   (sheet/execute ctx sid {:counter "0"} :max-ticks 2 :timeout-ms 10000))
          tid (:trace-id result)
          trace #(projected ctx tid)
          by-name #(group-by :node-name (:node-traces (trace)))
          events #(h/read-tick-events ctx tid)
          summary (deref withheld 1000 nil)]
      (is (= :success (:status result)))
      (is (= "2" (get-in result [:outputs :counter])))
      (is (= 2 (:iteration summary)))
      (is (h/settle-until! #(= 4 (count (:node-traces (trace))))))
      (let [before (by-name)
            first-parent (get-in before ["root" 0 :trace-instance-id])]
        (is (uuid? first-parent))
        (is (= [first-parent (when legacy? first-parent)]
               (mapv :parent-trace-instance-id (before "increment"))))
        (when legacy?
          (let [prior (trace)
                invented (assoc (get-in before ["root" 0]) :trace-instance-id (random-uuid))
                proposed (-> prior
                             (update :source-event-count inc)
                             (update :node-traces
                                     (fn [nodes]
                                       (conj (mapv #(if (= 2 (::processors/tick-iteration (:exec-context %)))
                                                      (assoc % :parent-trace-instance-id (:trace-instance-id invented))
                                                      %)
                                                   nodes)
                                             invented))))]
            (is (= :cognitect.anomalies/incorrect
                   (:cognitect.anomalies/category (commands/publish! ctx proposed))))
            (is (= :cognitect.anomalies/conflict
                   (:cognitect.anomalies/category
                    (h/run-command ctx (assoc proposed
                                              :command/id (random-uuid) :command/timestamp (time/now)
                                              :command/name :sheet/refresh-execution-trace)))))
            (is (= prior (trace)))))
        (when summary
          (is (uuid? (:event/id (first (es/append (:event-store ctx)
                                         {:tenant-id (:tenant-id ctx) :events [summary]}))))))
        (is (h/settle-until! #(= 6 (count (:node-traces (trace))))))
        (let [after (by-name)
              parents (mapv :trace-instance-id (after "root"))]
          (is (= 2 (count (set parents))))
          (is (= first-parent (first parents)))
          (is (= parents (mapv :parent-trace-instance-id (after "increment"))))
          (is (= parents (mapv :parent-trace-instance-id (after "done"))))
          (is (= 1 (count (filter #(= :sheet/execution-trace-refreshed (:event/type %))
                                  (events))))))))))

(deftest split-retick-preserves-each-parent-instance
  (check-split-retick false))

(deftest old-mislinked-retick-can-refresh-only-from-durable-assembly
  (let [process cp/process-command]
    (with-redefs [cp/process-command
                  (fn [{:keys [command] :as context}]
                    (if (= :sheet/store-execution-trace (:command/name command))
                      (let [root (first (filter #(= "root" (:node-name %)) (:node-traces command)))
                            old-link (fn [row]
                                       (cond-> row
                                         (:parent-id row)
                                         (assoc :parent-trace-instance-id (:trace-instance-id root))))]
                        (process (-> context
                                     (update :command dissoc :source-through)
                                     (update-in [:command :node-traces] #(mapv old-link %)))))
                      (process context)))]
      (check-split-retick true))))

(deftest a-trace-covers-the-same-output-and-node-evidence
  (h/with-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "parallel-evidence"
                  (sheet/blackboard {:counter :string :out :string})
                  (sheet/parallel "fork" {:success-policy :all :failure-policy :any}
                    (sheet/code "first"
                      :fn "ai.obney.orc.orc-service.trace-publication-efficiency-test/increment-counter"
                      :reads [:counter] :writes [])
                    (sheet/code "late"
                      :fn "ai.obney.orc.orc-service.trace-publication-efficiency-test/increment-counter"
                      :reads [:counter] :writes [:out]))))
          tid (random-uuid)
          nodes (into {} (map (juxt :name :id)) (sheet/get-nodes-for-sheet ctx sid))
          events #(h/read-tick-events ctx tid)
          start (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tid) :inputs {:counter "0"}))
          emit! (fn [processor event]
                  (let [facts (:result/events (processor (assoc ctx :event event)))]
                    (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx) :events facts})))
          complete! (fn [name status writes]
                      (h/run-command ctx
                        {:command/name :sheet/complete-node-execution
                         :command/id (random-uuid) :command/timestamp (time/now)
                         :sheet-id sid :tick-id tid :node-id (nodes name)
                         :node-type (if (= "fork" name) :parallel :code) :status status :writes writes}))
          reads es/read
          finished (atom nil)]
      (is (seq (:command-result/events start)))
      (let [root (first (emit! processors/execute-tree-tick
                               (first (filter #(= :sheet/tree-tick-started (:event/type %)) (events)))))]
        (is (= (nodes "fork") (:node-id root)))
        (is (= #{(nodes "late") (nodes "first")}
               (set (map :node-id (emit! processors/execute-parallel-node root))))))
      (is (seq (:command-result/events (complete! "first" :failure {}))))
      (is (seq (:command-result/events (complete! "fork" :failure {}))))
      (is (seq (:command-result/events
                (h/run-command ctx {:command/name :sheet/emit-tick-completed
                                    :command/id (random-uuid) :command/timestamp (time/now)
                                    :sheet-id sid :tick-id tid :iteration 1 :root-status :failure}))))
      (let [terminal (last (events))
            sync-ctx (assoc ctx :event terminal :orc/submit-background! (fn [task] (task)))]
        (is (= :sheet/tree-tick-completed (:event/type terminal)))
        (with-redefs [es/read (fn [store q]
                               (when (and (= #{[:tick tid]} (:tags q)) (nil? (:types q)) (nil? (:limit q))
                                          (compare-and-set! finished nil :started))
                                 (reset! finished (complete! "late" :success {:out "12345"})))
                               (reads store q))]
          (processors/assemble-execution-trace sync-ctx))
        (is (seq (:command-result/events @finished)))
        (let [all (events)
              publication (last all)
              trace (projected ctx tid)
              late (first (filter #(= "late" (:node-name %)) (:node-traces trace)))]
          (is (= :sheet/execution-traced (:event/type publication)))
          (is (= (:event/id (last (butlast all))) (:source-through publication)))
          (is (= :success (:status late)))
          (is (= 5 (get-in late [:output-profile :out :length])))
          (is (= 5 (get-in trace [:output-snapshot :out :length])))
          (processors/assemble-execution-trace sync-ctx)
          (is (= trace (projected ctx tid)))
          (is (= (mapv :event/id all) (mapv :event/id (events)))))))))

(deftest a-root-leaf-has-one-completion-owner
  (h/with-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "one-root"
                  (sheet/blackboard {:counter :string})
                  (sheet/code "only"
                    :fn "ai.obney.orc.orc-service.trace-publication-efficiency-test/increment-counter"
                    :reads [:counter] :writes [:counter])))
          tid (random-uuid)
          start (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tid)
                                          :inputs {:counter "0"}))
          events #(h/read-tick-events ctx tid)
          event-of (fn [type] (first (filter #(= type (:event/type %)) (events))))
          root-start (processors/execute-tree-tick (assoc ctx :event (event-of :sheet/tree-tick-started)))
          root (first (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx)
                                                     :events (:result/events root-start)}))
          process cp/process-command
          attempts (atom [])]
      (is (seq (:command-result/events start)))
      (is (= :sheet/node-execution-started (:event/type root)))
      (is (seq (:command-result/events
                (h/run-command ctx {:command/name :sheet/complete-node-execution
                                    :command/id (random-uuid) :command/timestamp (time/now)
                                    :sheet-id sid :tick-id tid :node-id (:node-id root)
                                    :node-type :code :status :success :writes {:counter "1"}}))))
      (let [delivery (assoc ctx :event (event-of :sheet/node-execution-completed))]
        (with-redefs [cp/process-command
                      (fn [{:keys [command] :as c}]
                        (let [outcome (process c)]
                          (when (= :sheet/emit-tick-completed (:command/name command))
                            (swap! attempts conj (:cognitect.anomalies/category outcome)))
                          outcome))]
          (processors/sheet-handle-child-completion delivery)
          (is (empty? @attempts))
          (processors/sheet-complete-tree-tick delivery)
          (is (= [nil] @attempts))
          (is (= :success (:root-status (sheet/get-tick ctx tid))))
          (let [before (events)]
            (processors/sheet-handle-child-completion delivery)
            (processors/sheet-complete-tree-tick delivery)
            (is (= [nil] @attempts))
            (is (= (mapv :event/id before) (mapv :event/id (events))))))))))

(deftest an-earlier-completion-cannot-exhaust-the-running-iteration
  (h/with-async-test-context [ctx]
    (let [sid (retick-workflow ctx)
          tid (random-uuid)
          entered (promise)
          release (promise)
          process cp/process-command
          events #(h/read-tick-events ctx tid)
          completions (fn [type] (filter #(= type (:event/type %)) (events)))]
      (with-redefs [cp/process-command
                    (fn [{:keys [command] :as c}]
                      (when (and (= tid (:tick-id command))
                                 (= :sheet/complete-node-execution (:command/name command))
                                 (= 2 (get-in command [:inputs ::processors/tick-iteration])))
                        (deliver entered true)
                        (when (= ::timeout (deref release 30000 ::timeout))
                          (throw (ex-info "Missing iteration release" {}))))
                      (process c))]
        (let [run (future (sheet/execute ctx sid {:counter "0"} :tick-id tid
                                        :max-ticks 2 :timeout-ms 20000))]
          (try
            (is (= true (deref entered 10000 ::timeout)))
            (let [first-step (first (completions :sheet/node-execution-completed))
                  c (assoc ctx :event first-step)
                  before (events)]
              (is (uuid? (:event/id first-step)))
              (is (= [:running] (mapv :root-status (completions :sheet/tree-tick-completed))))
              (when (contains? (:processors ctx) :evaluation/on-node-execution-completed)
                (is (h/settle-until!
                     #(some (fn [e] (and (= :evaluation/on-node-execution-completed (:processor/name e))
                                         (= (:event/id first-step) (:triggered-by e))))
                            (into [] (es/read (:event-store ctx)
                                       {:tenant-id (:tenant-id ctx)
                                        :types #{:grain/todo-processor-checkpoint}}))))
                    "The first step's evaluation checkpoint can advance the tenant head"))
              (is (= {:iteration 2 :status :running}
                     (select-keys (sheet/get-tick ctx tid) [:iteration :status]))
                  "Warm the lifecycle at the settled tenant head before measuring its reuse")
              (check-warm-completion c)
              (is (empty? (:result/events (processors/sheet-handle-child-completion c))))
              (is (= (mapv :event/id before) (mapv :event/id (events))))
              (is (= {:iteration 2 :status :running}
                     (select-keys (sheet/get-tick ctx tid) [:iteration :status]))))
            (finally (deliver release true)))
          (let [result (deref run 25000 ::timeout)]
            (is (= :success (:status result)))
            (is (= "2" (get-in result [:outputs :counter])))
            (is (= [:running :success] (mapv :root-status (completions :sheet/tree-tick-completed))))
            (is (h/settle-until! #(= 2 (:consumed-ticks (projected ctx tid)))))
            (is (= :success (:status (projected ctx tid))))))))))

(deftest completion-names-the-written-keys-without-loading-value-payloads-again
  (h/with-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "written-keys"
                  (sheet/blackboard {:counter :string :output :string :forwarded :string :unused :string})
                  (sheet/code "writer"
                    :fn "ai.obney.orc.orc-service.trace-publication-efficiency-test/increment-counter"
                    :reads [:counter] :writes [:output :forwarded])))
          node-id (:id (first (sheet/get-nodes-for-sheet ctx sid)))
          source (random-uuid)
          tid (random-uuid)
          start! (fn [id] (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id id)
                                                     :inputs {:counter "0"})))
          source-start (start! source)
          source-write (first (filter #(= :counter (:key %)) (h/read-tick-events ctx source)))
          start (start! tid)
          events #(h/read-tick-events ctx tid)
          complete (h/run-command ctx
                     {:command/name :sheet/complete-node-execution
                      :command/id (random-uuid) :command/timestamp (time/now)
                      :sheet-id sid :tick-id tid :node-id node-id
                      :node-type :code :status :success :writes {:output "1"}
                      :write-sources {:forwarded {:tick-id source :event-id (:event/id source-write)}}
                      :write-references? true})
          delivery (first (filter #(= :sheet/node-execution-completed (:event/type %)) (events)))
          blackboard (:blackboard (sheet/get-tick-execution-context ctx tid))
          requests (atom [])
          read! es/read]
      (is (every? #(seq (:command-result/events %)) [source-start start complete]))
      (is (uuid? (:event/id source-write)))
      (is (= [:counter :output :forwarded]
             (mapv :key (filter logic/value-event? (events)))))
      (is (= #{:counter :output :forwarded :unused} (set (keys blackboard))))
      (with-redefs [es/read (fn [store query]
                              (when (and (contains? (:tags query) [:tick tid])
                                         (or (nil? (:types query))
                                             (some #{:sheet/execution-value-written
                                                     :sheet/execution-value-referenced} (:types query)))
                                         (nil? (:after query)))
                                (swap! requests conj query))
                              (read! store query))]
        (processors/sheet-complete-tree-tick (assoc ctx :event delivery)))
      (let [terminal (last (events))]
        (is (= :sheet/tree-tick-completed (:event/type terminal)))
        (is (= (vec (remove #{:unused} (keys blackboard))) (:output-keys terminal)))
        (is (= #{:counter :output :forwarded} (set (:output-keys terminal))))
        (is (empty? @requests) (pr-str @requests))))))

(deftest delegated-traces-read-profiles-from-their-recorded-source-once
  (h/with-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "profile-borrower"
                  (sheet/blackboard {:counter :string :other :string :output :string})
                  (sheet/code "increment"
                    :fn "ai.obney.orc.orc-service.trace-publication-efficiency-test/increment-counter"
                    :reads [:counter] :writes [:output])))
          parent (random-uuid)
          bridge (random-uuid)
          start! (fn [id opts]
                   (let [result (h/run-command ctx (merge (h/make-tick-tree-command sid :tick-id id) opts))]
                     (is (seq (:command-result/events result)))))
          write-of (fn [id k] (first (filter #(= k (:key %)) (h/read-tick-events ctx id))))
          lookup (fn [sources]
                   (let [tid (random-uuid)
                         _ (start! tid {:inputs {} :input-sources sources :parent-tick-id parent})
                         result (h/run-command ctx {:command/name :sheet/emit-tick-completed
                                                    :command/id (random-uuid) :command/timestamp (time/now)
                                                    :sheet-id sid :tick-id tid :iteration 1 :root-status :success})
                         terminal (last (h/read-tick-events ctx tid))
                         requests (atom [])
                         read! es/read]
                     (is (seq (:command-result/events result)))
                     (with-redefs [es/read (fn [store q]
                                             (when (and (some (:tags q) [[:tick parent] [:tick bridge]])
                                                        (or (nil? (:types q))
                                                            (contains? (:types q) :sheet/execution-value-written)))
                                               (swap! requests conj q))
                                             (read! store q))]
                       (processors/assemble-execution-trace
                        (assoc ctx :event terminal :orc/submit-background! (fn [task] (task)))))
                     [(:input-snapshot (projected ctx tid)) @requests]))]
      (start! parent {:inputs {:counter "12" :other "longer"}})
      (start! bridge {:inputs {}})
      (let [a (write-of parent :counter)
            b (write-of parent :other)
            pointer {:tick-id parent :event-id (:event/id a)}
            alias {:tick-id parent :event-id (:value-id b)}
            [single direct] (lookup {:counter pointer})
            [multiple batch] (lookup {:counter pointer :other alias})]
        (is (= 2 (get-in single [:counter :length])))
        (is (= [{:tags #{[:tick parent]} :as-of (:event/id a) :reverse? true :limit 1}]
               (mapv #(select-keys % [:tags :as-of :reverse? :limit]) direct)))
        (is (= {:counter 2 :other 6} (update-vals multiple :length)))
        (is (= 1 (count batch)))
        (is (= {} (first (lookup {:other (assoc alias :event-id (random-uuid))}))))
        (is (seq (:command-result/events
                  (h/run-command ctx
                    {:command/name :sheet/complete-node-execution
                     :command/id (random-uuid) :command/timestamp (time/now)
                     :sheet-id sid :tick-id bridge :node-id (:id (first (sheet/get-nodes-for-sheet ctx sid)))
                     :node-type :code :status :success :writes {}
                     :write-sources {:output pointer} :write-references? true}))))
        (let [link (write-of bridge :output)
              [forwarded chain] (lookup {:counter {:tick-id bridge :event-id (:event/id link)}})]
          (is (= :sheet/execution-value-referenced (:event/type link)))
          (is (= single forwarded))
          (is (= [(:event/id link) (:event/id a)] (mapv :as-of chain)))
          (is (= [1 1] (mapv :limit chain))))))))
