(ns ai.obney.orc.orc-service.completion-fence-test
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.orc-service.core.commands :as commands]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is]]))

(defn echo [{:keys [inputs]}] {:value (:value inputs)})

(defn- start! [ctx]
  (let [sid (sheet/build-workflow! ctx
              (sheet/workflow "cancel at append"
                (sheet/blackboard {:value :string})
                (sheet/code "echo" :fn "ai.obney.orc.orc-service.completion-fence-test/echo"
                  :reads [:value] :writes [:value])))
        tick (random-uuid)
        started (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tick)
                                          :inputs {:value "initial"}))
        node (:root-node-id (sheet/get-tick-execution-context ctx tick))]
    (is (seq (:command-result/events started)))
    (is (uuid? node))
    {:command/name :sheet/complete-node-execution :command/id (random-uuid)
     :command/timestamp (time/now) :sheet-id sid :tick-id tick :node-id node
     :node-type :code :status :success :writes {:value "late"}}))

(defn- while-appending [ctx command intervene!]
  (let [append! es/append
        paused? (atom false)
        reply (with-redefs [es/append
                            (fn [store {:keys [events] :as args}]
                              (when (and (some #(= :sheet/node-execution-completed (:event/type %)) events)
                                         (compare-and-set! paused? false true))
                                (intervene!))
                              (append! store args))]
                (h/run-command ctx command))]
    (is @paused? "The write actually reached Grain")
    reply))

(deftest cancellation-wins-after-validation-before-append
  (h/with-test-context [ctx]
    (let [{:keys [tick-id] :as finish} (start! ctx)
          view #(get-in (sheet/get-tick-execution-context ctx tick-id)
                        [:blackboard :value :source :event-id])
          initial (view)
          result (while-appending ctx finish
                   #(is (= {:cancelled [tick-id]} (sheet/cancel! ctx tick-id))))
          events (h/read-tick-events ctx tick-id)]
      (is (uuid? initial))
      (is (= :cognitect.anomalies/conflict (:cognitect.anomalies/category result)))
      (is (= :cancelled (:status (sheet/get-tick ctx tick-id))))
      (is (= initial (view)))
      (is (= 1 (count (filter #(= :sheet/execution-value-written (:event/type %)) events))))
      (is (not-any? #(= :sheet/node-execution-completed (:event/type %)) events)))))

(deftest cancelling-a-handback-keeps-both-guards
  (h/with-test-context [ctx]
    (let [{:keys [tick-id] :as finish} (start! ctx)
          handback (assoc finish :node-type :delegate :completion-id (random-uuid))
          reply (while-appending ctx handback
                  #(is (= {:cancelled [tick-id]} (sheet/cancel! ctx tick-id))))]
      (is (= :cognitect.anomalies/conflict (:cognitect.anomalies/category reply)))
      (is (not-any? :completion-id (h/read-tick-events ctx tick-id)))
      (let [head (es/head (:event-store ctx) (:tenant-id ctx))]
        (is (empty? (:command-result/events (h/run-command ctx handback))))
        (is (= head (es/head (:event-store ctx) (:tenant-id ctx))))))))

(defn- child! [ctx {:keys [sheet-id] parent :tick-id :as root}]
  (let [child (random-uuid)
        started (h/run-command ctx (assoc (h/make-tick-tree-command sheet-id :tick-id child)
                                          :parent-tick-id parent :inputs {:value "child"}))]
    (is (seq (:command-result/events started)))
    (is (= parent (:parent-tick-id (sheet/get-tick ctx child))))
    (assoc root :tick-id child :command/id (random-uuid))))

(deftest concurrent-cancellation-must-belong-to-this-lineage
  (doseq [delegate? [false true] ancestor? [false true]]
    (h/with-test-context [ctx]
      (let [root (start! ctx)
            child (child! ctx root)
            unrelated (child! ctx root)
            stop (:tick-id (if ancestor? root unrelated))
            finish (cond-> child delegate? (assoc :node-type :delegate :completion-id (random-uuid)))
            before (es/head (:event-store ctx) (:tenant-id ctx))
            bound (atom nil)
            append! es/append
            reply (with-redefs [es/append (fn [store args]
                                            (when (some #(= :sheet/node-execution-completed (:event/type %))
                                                        (:events args))
                                              (reset! bound (get-in args [:cas :after])))
                                            (append! store args))]
                    (while-appending ctx finish
                      #(is (= {:cancelled [stop]} (sheet/cancel! ctx stop)))))
            events (h/read-tick-events ctx (:tick-id child))]
        (is (uuid? before))
        (is (= before @bound))
        (is (= (when ancestor? :cognitect.anomalies/conflict)
               (:cognitect.anomalies/category reply)))
        (is (= (if ancestor? 0 1)
               (count (filter #(= :sheet/node-execution-completed (:event/type %)) events))))
        (is (= (if ancestor? ["child"] ["child" "late"])
               (mapv :value (filter #(= :sheet/execution-value-written (:event/type %)) events))))))))

(deftest failure-racing-with-cancellation-cannot-reopen-work
  (doseq [target [:own :parent :none]]
    (h/with-test-context [ctx]
      (let [root (start! ctx)
            {:keys [tick-id node-id sheet-id]} (child! ctx root)
            failure {:command/name :sheet/fail-node-execution :command/id (random-uuid)
                     :command/timestamp (time/now) :sheet-id sheet-id
                     :tick-id tick-id :node-id node-id :error "expected failure"}
            stop (case target :own tick-id :parent (:tick-id root) :none nil)
            reply (while-appending ctx failure
                    #(when stop (is (= {:cancelled [stop]} (sheet/cancel! ctx stop)))))
            completions (filter #(= :sheet/node-execution-completed (:event/type %))
                                (h/read-tick-events ctx tick-id))]
        (if stop
          (let [head (es/head (:event-store ctx) (:tenant-id ctx))]
            (is (= :cognitect.anomalies/conflict (:cognitect.anomalies/category reply)))
            (is (empty? completions))
            (is (empty? (:command-result/events (h/run-command ctx failure))))
            (is (= head (es/head (:event-store ctx) (:tenant-id ctx)))))
          (is (= [{:status :failure :error "expected failure"}]
                 (mapv #(select-keys % [:status :error]) completions))))))))

(deftest a-nested-delivery-does-not-revisit-intervening-siblings
  (h/with-test-context [ctx]
    (let [root (start! ctx)
          target (child! ctx root)
          noise (child! ctx root)
          handback (fn [command]
                     (let [reply (h/run-command ctx (assoc command :node-type :delegate
                                                          :command/id (random-uuid)
                                                          :completion-id (random-uuid)))]
                       (is (= 1 (count (filter :completion-id (:command-result/events reply)))))))
          append! es/append
          rows (atom [])
          boundary (atom nil)]
      (handback target)
      (dotimes [_ 32] (handback noise))
      (let [head (es/head (:event-store ctx) (:tenant-id ctx))]
        (with-redefs [es/append
                      (fn [store {:keys [cas] :as args}]
                        (reset! boundary (:after cas))
                        (append! store
                                 (assoc-in args [:cas :predicate-fn]
                                           (fn [tail]
                                             ((:predicate-fn cas)
                                              (eduction (map #(do (swap! rows conj (:tick-id %)) %))
                                                        tail))))))]
          (handback target))
        (is (uuid? head))
        (is (= head @boundary))
        (is (empty? @rows))))))

(defn- finish-tick [ctx {:keys [sheet-id tick-id]} status]
  (h/run-command ctx {:command/name :sheet/emit-tick-completed
                      :command/id (random-uuid) :command/timestamp (time/now)
                      :sheet-id sheet-id :tick-id tick-id :root-status status}))

(deftest parent-cancellation-closes-a-childs-terminal-append
  (doseq [when-cancelled [:before :during :never :timeout]]
    (h/with-test-context [ctx]
      (let [root (start! ctx)
            child (child! ctx root)
            stop! #(is (= {:cancelled [(:tick-id root)]} (sheet/cancel! ctx (:tick-id root))))
            append! es/append
            paused? (atom false)
            timeout? (= :timeout when-cancelled)
            status (if timeout? :timeout :success)]
        (when (= :before when-cancelled) (stop!))
        (when timeout?
          (is (seq (:command-result/events
                    (h/run-command ctx {:command/name :sheet/cancel-tick
                                        :command/id (random-uuid) :command/timestamp (time/now)
                                        :sheet-id (:sheet-id child) :tick-id (:tick-id child)
                                        :reason "timed out" :cause :timeout})))))
        (let [result (with-redefs [es/append
                                   (fn [store args]
                                     (when (and (= :during when-cancelled)
                                                (some #(= :sheet/tree-tick-completed (:event/type %))
                                                      (:events args))
                                                (compare-and-set! paused? false true))
                                       (stop!))
                                     (append! store args))]
                       (finish-tick ctx child status))
              allowed? (#{:never :timeout} when-cancelled)]
          (is (= (= :during when-cancelled) @paused?))
          (if allowed?
            (do (is (seq (:command-result/events result)))
                (is (= :cognitect.anomalies/conflict
                       (:cognitect.anomalies/category (finish-tick ctx child status)))))
            (is (= :cognitect.anomalies/conflict (:cognitect.anomalies/category result))))
          (is (= (if allowed? [status] [])
                 (mapv :root-status (filter #(= :sheet/tree-tick-completed (:event/type %))
                                            (h/read-tick-events ctx (:tick-id child)))))))))))

(defn- researcher! [ctx]
  (let [sid (sheet/build-workflow! ctx
              (sheet/workflow "researcher ownership"
                (sheet/blackboard {:value :string})
                (sheet/repl-researcher "step" :instruction "Summarize" :writes [:value]
                  :max-iterations 1 :rlm {:recursive? true :checkpointed? true :auto-classify? false})))
        tick (random-uuid)
        start (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tick)
                                        :inputs {:value "initial"}))]
    (is (seq (:command-result/events start)))
    {:sheet-id sid :tick-id tick :node-id (:root-node-id (sheet/get-tick-execution-context ctx tick))
     :command/timestamp (time/now)}))

(defn- claim! [ctx owner epoch]
  (let [claimed (h/run-command ctx (assoc owner :command/name :sheet/claim-researcher-frontier
                                           :command/id (random-uuid) :ownership-epoch epoch
                                           :claimed-at (str (time/now))))]
    (is (seq (:command-result/events claimed)))))

(deftest an-owned-researcher-keeps-the-lineage-and-ownership-checks
  (doseq [failure? [false true] change [:cancel :reclaim :none]]
    (h/with-test-context [ctx]
      (let [parent (researcher! ctx)
            child (child! ctx parent)
            finish (if failure?
                     (assoc child :command/name :sheet/fail-node-execution :error "late"
                                  :researcher-expected-frontier-epoch 1)
                     (assoc child :command/name :sheet/complete-node-execution
                                  :node-type :repl-researcher :status :success
                                  :researcher-ownership-epoch 1 :writes {:value "late"}))
            _ (claim! ctx child 1)
            head (es/head (:event-store ctx) (:tenant-id ctx))
            bound (atom nil)
            append! es/append
            reply (with-redefs [es/append (fn [store args]
                                            (when (some #(= :sheet/node-execution-completed (:event/type %))
                                                        (:events args))
                                              (reset! bound (get-in args [:cas :after])))
                                            (append! store args))]
                    (while-appending ctx finish
                      #(case change
                         :cancel (is (= {:cancelled [(:tick-id parent)]}
                                        (sheet/cancel! ctx (:tick-id parent))))
                         :reclaim (claim! ctx child 2)
                         :none nil)))]
        (is (= head @bound))
        (is (= (when (not= :none change) :cognitect.anomalies/conflict)
               (:cognitect.anomalies/category reply)))
        (when (= :none change)
          (is (= :cognitect.anomalies/conflict
                 (:cognitect.anomalies/category (h/run-command ctx (assoc finish :command/id (random-uuid)))))))
        (let [events (h/read-tick-events ctx (:tick-id child))]
          (is (= (if (= :none change) 1 0)
                 (count (filter #(= :sheet/node-execution-completed (:event/type %)) events))))
          (is (= (if (and (not failure?) (= :none change)) ["child" "late"] ["child"])
                 (mapv :value (filter #(= :sheet/execution-value-written (:event/type %)) events)))))))))

(deftest a-late-timeout-cannot-replace-a-manual-cancellation
  (doseq [delegated? [false true] phase [:before :during :deadline]]
    (h/with-test-context [ctx]
      (let [root (start! ctx)
            {:keys [sheet-id tick-id] :as target} (if delegated? (child! ctx root) root)
            stop! #(is (= {:cancelled [tick-id]} (sheet/cancel! ctx tick-id)))
            append! es/append
            paused? (atom false)]
        (case phase
          :before (stop!)
          :during nil
          :deadline (is (seq (:command-result/events
                               (h/run-command ctx {:command/name :sheet/cancel-tick
                                                   :command/id (random-uuid) :command/timestamp (time/now)
                                                   :sheet-id sheet-id :tick-id tick-id
                                                   :reason "timed out" :cause :timeout})))))
        (let [reply (with-redefs [es/append
                                  (fn [store {:keys [events] :as args}]
                                    (when (and (= phase :during)
                                               (= :sheet/tree-tick-completed (:event/type (first events)))
                                               (compare-and-set! paused? false true))
                                      (stop!))
                                    (append! store args))]
                      (finish-tick ctx target :timeout))
              deadline? (= phase :deadline)
              events (h/read-tick-events ctx tick-id)]
          (is (= (= :during phase) @paused?))
          (is (= (when-not deadline? :cognitect.anomalies/conflict)
                 (:cognitect.anomalies/category reply)))
          (is (= (when-not deadline? :cancelled)
                 (:root-status (commands/cancelled-terminal ctx tick-id))))
          (is (= (if deadline? [:timeout] [])
                 (mapv :root-status (filter #(= :sheet/tree-tick-completed (:event/type %)) events)))))))))

(defn- node-timeout! [ctx {:keys [tick-id] :as target}]
  (let [reply (h/run-command ctx (assoc target :command/name :sheet/complete-node-execution
                                        :command/id (random-uuid) :status :timeout :writes {}
                                        :error "provider timed out"))
        event (last (h/read-tick-events ctx tick-id))]
    (is (seq (:command-result/events reply)))
    (is (= [:sheet/node-execution-completed :timeout] ((juxt :event/type :status) event)))
    (processors/complete-tree-tick (assoc ctx :event event))
    (is (= :timeout (:root-status (sheet/get-tick ctx tick-id))))
    (is (not-any? #(= :sheet/tick-cancelled (:event/type %)) (h/read-tick-events ctx tick-id)))))

(deftest a-parent-node-timeout-also-closes-in-flight-child-work
  (doseq [phase [:before :during] mode [:ordinary :failure :researcher :terminal]]
    (h/with-test-context [ctx]
      (let [root (if (= mode :researcher) (researcher! ctx) (start! ctx))
            {:keys [tick-id] :as child} (child! ctx root)
            request (case mode
                      :ordinary child
                      :failure (assoc (select-keys child [:command/id :command/timestamp :sheet-id :tick-id :node-id])
                                      :command/name :sheet/fail-node-execution :error "late")
                      :researcher (do (claim! ctx child 1)
                                      (assoc child :command/name :sheet/complete-node-execution
                                             :status :success :node-type :repl-researcher
                                             :researcher-ownership-epoch 1 :writes {:value "late"}))
                      :terminal (assoc (select-keys child [:command/id :command/timestamp :sheet-id :tick-id])
                                       :command/name :sheet/emit-tick-completed :root-status :success))
            before (h/read-tick-events ctx tick-id)
            append! es/append
            paused? (atom false)]
        (when (= :before phase) (node-timeout! ctx root))
        (let [reply (with-redefs [es/append
                                  (fn [store {:keys [events] :as args}]
                                    (when (and (= phase :during) (= tick-id (:tick-id (first events)))
                                               (compare-and-set! paused? false true))
                                      (node-timeout! ctx root))
                                    (append! store args))]
                      (h/run-command ctx request))]
          (is (= (= :during phase) @paused?))
          (when (or (= phase :during) (= mode :terminal))
            (is (= :cognitect.anomalies/conflict (:cognitect.anomalies/category reply))))
          (is (= (mapv :event/id before) (mapv :event/id (h/read-tick-events ctx tick-id))))
          (is (seq (:command-result/events (h/run-command ctx (start! ctx))))))))))

(deftest a-deeply-delegated-result-still-belongs-to-its-first-ancestor
  (h/with-test-context [ctx]
    (let [first-run (start! ctx)
          parent (nth (iterate #(child! ctx %) first-run) 16)
          descendant (child! ctx parent)
          prior (h/run-command ctx parent)
          delivery (last (h/read-tick-events ctx (:tick-id parent)))
          before #(mapv :event/id (h/read-tick-events ctx (:tick-id descendant)))
          original (before)
          reply (while-appending ctx descendant
                  #(is (= {:cancelled [(:tick-id first-run)]} (sheet/cancel! ctx (:tick-id first-run)))))]
      (is (seq (:command-result/events prior)))
      (is (= :sheet/node-execution-completed (:event/type delivery)))
      (is (= :cognitect.anomalies/conflict (:cognitect.anomalies/category reply)))
      (is (= original (before)))
      (processors/complete-tree-tick (assoc ctx :event delivery))
      (is (= :running (:status (sheet/get-tick ctx (:tick-id parent)))))
      (is (= (:event/id delivery) (:event/id (last (h/read-tick-events ctx (:tick-id parent)))))))))

(deftest an-overlapping-parent-cancellation-preserves-the-childs-deadline-trace
  (doseq [phase [:before :during :control]]
    (h/with-test-context [ctx]
      (let [{parent :tick-id sid :sheet-id} (start! ctx)
            tick (random-uuid)
            append! es/append
            cancelled (promise)
            stop! #(deliver cancelled (sheet/cancel! ctx parent))
            result (with-redefs [es/append
                                 (fn [store {:keys [events] :as args}]
                                   (let [event (first events)
                                         child? (= tick (:tick-id event))]
                                     (when (and child? (= phase :during)
                                                (= :sheet/tree-tick-completed (:event/type event)))
                                       (stop!))
                                     (let [reply (append! store args)]
                                       (when (and child? (= phase :before)
                                                  (= :sheet/tick-cancelled (:event/type event)))
                                         (stop!))
                                       reply)))]
                     (sheet/execute ctx sid {:value "child"}
                                    :tick-id tick :parent-tick-id parent :timeout-ms 200))
            events (h/read-tick-events ctx tick)
            by-type (group-by :event/type events)
            terminal (if (= :control phase) :sheet/tree-tick-completed :sheet/tick-cancelled)
            trace (get-in (h/run-query ctx (h/make-get-trace-query tick)) [:query/result :trace])
            expected {:status :timeout :trace-id tick :error "Execution timed out"}]
        (when-not (= :control phase)
          (is (= {:cancelled [parent]} (deref cancelled 0 nil))))
        (is (= expected (select-keys result (keys expected))))
        (is (= [:timeout] (mapv :cause (by-type :sheet/tick-cancelled))))
        (is (= (if (= :control phase) 1 0) (count (by-type :sheet/tree-tick-completed))))
        (is (= 1 (count (by-type :sheet/execution-traced))))
        (is (empty? (by-type :sheet/execution-trace-refreshed)))
        (is (= expected (select-keys trace (keys expected))))
        (is (= (str (:event/timestamp (first (by-type terminal)))) (:completed-at trace)))
        (h/with-test-context [fresh]
          (let [recovered (commands/durable-terminal-result (assoc ctx :cache (:cache fresh)) tick)]
            (is (= expected (select-keys recovered (keys expected))))
            (is (= :timeout (:terminal-reason recovered)))))
        (is (= events (h/read-tick-events ctx tick)))))))

(deftest a-manual-cancellation-wins-when-the-deadline-is-still-appending
  (h/with-test-context [ctx]
    (let [sid (:sheet-id (start! ctx))
          tick (random-uuid)
          append! es/append
          won (promise)
          answer (with-redefs [es/append
                               (fn [store {:keys [events] :as args}]
                                 (let [event (first events)]
                                   (when (and (= tick (:tick-id event))
                                              (= :sheet/tick-cancelled (:event/type event))
                                              (= :timeout (:cause event)))
                                     (deliver won (sheet/cancel! ctx tick)))
                                   (append! store args)))]
                   (sheet/execute ctx sid {:value "wait"} :tick-id tick :timeout-ms 200))
          trace (get-in (h/run-query ctx (h/make-get-trace-query tick)) [:query/result :trace])
          by-type (group-by :event/type (h/read-tick-events ctx tick))]
      (is (= {:cancelled [tick]} (deref won 0 nil)))
      (is (= {:status :failure :trace-id tick :cancelled? true :outputs {} :error "cancelled by operator"}
             (select-keys answer [:status :trace-id :cancelled? :outputs :error])))
      (is (= {:status :cancelled :trace-id tick :error "cancelled by operator"}
             (select-keys trace [:status :trace-id :error])))
      (is (= 1 (count (by-type :sheet/tick-cancelled))))
      (is (empty? (by-type :sheet/tree-tick-completed)))
      (is (= 1 (count (by-type :sheet/execution-traced))))
      (is (empty? (by-type :sheet/execution-trace-refreshed))))))
