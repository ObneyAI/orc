(ns ai.obney.orc.orc-service.core.execution-result
  "Reconstruct the public execution result from durable tick facts."
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.orc.orc-service.core.trace-time :as trace-time]
            [ai.obney.orc.orc-service.core.value-log :as value-log]
            [ai.obney.orc.orc-service.core.value-storage :as value-storage]))

(defn- tick-family-ids [event-store tenant-id tick-id]
  (loop [seen #{tick-id}
         frontier [tick-id]]
    (if (empty? frontier)
      seen
      (let [children
            (into #{}
                  (mapcat (fn [parent-id]
                            (into []
                                  (comp (map :tick-id) (remove seen))
                                  (es/read event-store
                                           {:tenant-id tenant-id
                                            :types #{:sheet/tree-tick-started}
                                            :tags #{[:parent-tick parent-id]}}))))
                  frontier)]
        (recur (into seen children) (vec children))))))

(defn- compare-events [left right]
  (let [by-time (trace-time/compare-timestamps (:event/timestamp left)
                                                (:event/timestamp right))]
    (if (zero? by-time)
      (compare (str (:event/id left)) (str (:event/id right)))
      by-time)))

(defn build-node-trace [{:keys [event-store tenant-id] :as context} tick-id]
  (try
    (if-not event-store
      []
      (let [family-events
            (value-storage/hydrate-events
             context
             (into []
                   (mapcat (fn [family-tick-id]
                             (into []
                                   (es/read event-store
                                            {:tenant-id tenant-id
                                             :types #{:sheet/node-execution-completed
                                                      :sheet/execution-value-written}
                                             :tags #{[:tick family-tick-id]}}))))
                   (tick-family-ids event-store tenant-id tick-id)))
            writes-by-execution (value-log/writes-by-execution family-events)]
        (->> family-events
             (filter #(= :sheet/node-execution-completed (:event/type %)))
             (sort compare-events)
             (mapv (fn [event]
                     (let [writes (or (not-empty
                                       (get writes-by-execution
                                            (value-log/execution-key event)))
                                      (:writes event)
                                      {})]
                       (cond-> {:node-id (:node-id event)
                                :sheet-id (:sheet-id event)
                                :tick-id (:tick-id event)
                                :status (:status event)
                                :timestamp (:event/timestamp event)}
                         (:inputs event) (assoc :inputs (:inputs event))
                         (seq writes) (assoc :writes writes)
                         (:usage event) (assoc :usage (:usage event))
                         (:duration-ms event) (assoc :duration-ms (:duration-ms event))
                         (:error event) (assoc :error (:error event))
                         (:block-payload event) (assoc :block-payload (:block-payload event))
                         (:failure-kind event) (assoc :failure-kind (:failure-kind event))
                         (:provider-evidence event) (assoc :provider-evidence
                                                           (:provider-evidence event)))))))))
    (catch Exception _ [])))

(defn- merge-token-usage [left right]
  {:prompt-tokens (+ (:prompt-tokens left 0) (:prompt-tokens right 0))
   :completion-tokens (+ (:completion-tokens left 0) (:completion-tokens right 0))
   :total-tokens (+ (:total-tokens left 0) (:total-tokens right 0))})

(defn- tick-completions [event-store tenant-id tick-id]
  (into []
        (filter #(= :sheet/node-execution-completed (:event/type %)))
        (es/read event-store
                 {:tenant-id tenant-id
                  :tags #{[:tick tick-id]}})))

(defn- aggregate-tick-by-node [completions]
  (reduce
   (fn [acc event]
     (let [node-id (:node-id event)
           inputs (:inputs event)
           usage (:usage event)
           child-by-node (:by-node usage)]
       (cond
         (and node-id (seq child-by-node))
         (merge-with merge-token-usage acc child-by-node)

         (and node-id usage)
         (let [map-each-parent (some (fn [k]
                                       (when (and (keyword? k)
                                                  (= (name k) "map-each-parent"))
                                         (get inputs k)))
                                     (keys (or inputs {})))
               map-each-index (some (fn [k]
                                      (when (and (keyword? k)
                                                 (= (name k) "map-each-index"))
                                        (get inputs k)))
                                    (keys (or inputs {})))
               path (if (and (some? map-each-parent) (some? map-each-index))
                      [{:type :map-each :parent map-each-parent :index map-each-index}
                       {:type :leaf :node-id node-id}]
                      [{:type :leaf :node-id node-id}])]
           (update acc path #(merge-token-usage (or % {}) usage)))

         :else acc)))
   {}
   completions))

(defn- durable-usage [completions]
  (let [usage (reduce (fn [total event]
                        (if-let [node-usage (:usage event)]
                          (merge-token-usage total node-usage)
                          total))
                      {:prompt-tokens 0 :completion-tokens 0 :total-tokens 0}
                      completions)
        by-node (aggregate-tick-by-node completions)]
    (when (pos? (:total-tokens usage))
      (cond-> usage
        (seq by-node) (assoc :by-node by-node)))))

(defn durable-result
  "Return the terminal public result for tick-id, or nil while it is unfinished."
  [{:keys [event-store tenant-id] :as context} tick-id]
  (when event-store
    (let [cancellation
          (last
           (into []
                 (es/read event-store
                          {:tenant-id tenant-id
                           :types #{:sheet/tick-cancelled}
                           :tags #{[:tick tick-id]}})))
          terminal
          (last
           (into []
                 (filter #(and (= :sheet/tree-tick-completed (:event/type %))
                               (not= :running (:root-status %))))
                 (es/read event-store
                          {:tenant-id tenant-id
                           :types #{:sheet/tree-tick-completed}
                           :tags #{[:tick tick-id]}})))]
      ;; Cancellation is monotonic in the ticks projection and wins over a
      ;; late in-flight completion. Timeout uses the same durable cancellation
      ;; event with an explicit reason, so reconstruct its original public
      ;; terminal shape rather than reclassifying it as user cancellation.
      (if cancellation
        (if (= "Execution timed out" (:reason cancellation))
          {:status :timeout
           :trace-id tick-id
           :error "Execution timed out"}
          {:status :failure
           :error (or (:reason cancellation) "tick cancelled")
           :cancelled? true
           :outputs {}
           :trace-id tick-id})
        (when terminal
          (let [tick-context (rm/get-tick-execution-context context tick-id)
                blackboard (:blackboard tick-context)
                outputs (if blackboard
                          (merge (zipmap (keys blackboard) (repeat nil))
                                 (value-log/final-values context tenant-id tick-id))
                          (or (:outputs terminal) {}))
                root-status (:root-status terminal)
                node-trace (build-node-trace context tick-id)
                usage (durable-usage (tick-completions event-store tenant-id tick-id))]
            (cond-> {:status (case root-status
                               :success :success
                               :failure :failure
                               :tree-generated :tree-generated
                               :partial :partial
                               :timeout :timeout
                               :blocked :blocked
                               :failure)
                     :outputs outputs
                     :output-sources (value-log/final-sources context tenant-id tick-id)
                     :generated-tree-raw (get outputs :generated-tree-raw)
                     :trace-id tick-id
                     :error (:error terminal)}
              (:version-number tick-context)
              (assoc :executed-version (:version-number tick-context))
              (= :blocked root-status)
              (assoc :block-payload (:block-payload terminal))
              usage
              (assoc :usage usage)
              (seq node-trace)
              (assoc :node-trace node-trace))))))))

(defn compatible-request?
  "True only when the accepted initial root durably records the same request."
  [{:keys [event-store tenant-id]} tick-id request]
  (when-let [accepted
             (first
              (into []
                    (take 1)
                    (es/read event-store
                             {:tenant-id tenant-id
                              :types #{:sheet/tree-tick-started}
                              :tags #{[:tick tick-id]}})))]
    (= request (:execution-request accepted))))

(defn project-public-result
  "Apply the caller's provenance policy to one canonical assembled result."
  [result return-references?]
  (if return-references?
    result
    (dissoc result :output-sources)))
