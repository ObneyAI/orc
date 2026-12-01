(ns ai.obney.orc.gepa.core.queries
  "Query handlers for GEPA optimization state.

   Queries read a run's state from its events through the read models. All
   queries are read-only and return data or anomalies. A run an earlier runtime
   recorded is not queried as a run of this runtime; it is continued by starting
   a new run."
  (:require [ai.obney.grain.query-processor.interface :as query-processor :refer [defquery]]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.core.read-models :as rm]
            [cognitect.anomalies :as anom]))

(defn- query!
  [context query-name data]
  (query-processor/process-query
    (assoc context
           :query (merge {:query/id (random-uuid)
                          :query/timestamp (time/now)
                          :query/name query-name}
                         data))))

(defn get-progress
  "Get progress of an optimization run.

   Returns:
   {:optimization-id uuid
    :status :running | :completed | :failed
    :progress-percentage 0-100
    :metric-calls {:used n :reserved n :available n :budget m}
    :reflection-tokens {:used n :budget m-or-nil}
    :candidates {:total n :evaluated m}
    :frontier {:size n :instances-covered m}
    :best-score double
    :best-candidate-id uuid
    :continues uuid, only for a run that continues another}"
  [context optimization-id]
  (query! context :gepa/get-optimization-progress {:optimization-id optimization-id}))

(defn get-population
  "Get all candidates in an optimization.

   Returns:
   {:optimization-id uuid
    :candidates [{:candidate-id :instructions :parent-ids :generation
                  :aggregate-score :scores :status} ...]
    :total int
    :evaluated int
    :total-metric-calls int}"
  [context optimization-id]
  (query! context :gepa/get-population {:optimization-id optimization-id}))

(defn get-pareto-frontier
  "Get the Pareto frontier candidates.

   Returns:
   {:optimization-id uuid
    :frontier-size int
    :members [candidate-maps]
    :max-scores {instance-idx -> score}
    :best-at {instance-idx -> #{candidate-ids}}}"
  [context optimization-id]
  (query! context :gepa/get-pareto-frontier {:optimization-id optimization-id}))

(defn get-continuation
  "What a run continues: the run it continued, the runtime that recorded it,
   the recorded scores it reused and those it evaluated again, the metric calls
   and rounds it carried, and the mutation and merge history an earlier runtime
   recorded.

   Returns:
   {:optimization-id uuid
    :continues uuid-or-nil
    :continues-runtime :tree | :legacy
    :reused-scores n
    :unidentified-scores n
    :carried-candidates n
    :carried-metric-calls n
    :carried-rounds n
    :history {:mutations [...] :merges [...]}}
   A run that continues nothing returns {:optimization-id uuid :continues nil}."
  [context optimization-id]
  (query! context :gepa/get-continuation {:optimization-id optimization-id}))

(defn list-optimizations
  "List optimization runs.

   Options:
   - :sheet-id - Filter by target workflow
   - :status - Filter by :running, :completed, or :failed
   - :limit - Max results (default 20)

   Returns:
   {:optimizations [{:optimization-id ... :status ...}]
    :total int}"
  [context & {:keys [sheet-id status limit]}]
  (query! context :gepa/list-optimizations
          (cond-> {}
            sheet-id (assoc :sheet-id sheet-id)
            status (assoc :status status)
            limit (assoc :limit limit))))

(defn get-previous-optimizations
  "Get previous completed optimization runs of the same workflow, most recent
   first.

   Options:
   - :limit - Max number of previous runs (default 5)"
  [ctx sheet-id & {:keys [limit] :or {limit 5}}]
  (rm/get-previous-optimizations ctx sheet-id :limit limit))

(defn- run-result
  "The query result for a run `read` extracts from its state: not-found for a
   run never started, incorrect for a run an earlier runtime recorded."
  [ctx optimization-id read]
  (let [state (rm/get-tree-state ctx optimization-id)]
    (cond
      (not (:optimization-id state))
      {::anom/category ::anom/not-found
       ::anom/message "Optimization not found"}

      (not= :tree (get-in state [:config :runtime]))
      {::anom/category ::anom/incorrect
       ::anom/message "The optimization was recorded by an earlier runtime; start a run to continue it"}

      :else
      (if-let [result (read state)]
        {:query/result result}
        {::anom/category ::anom/not-found
         ::anom/message "No evaluated candidates found"}))))

(defquery :gepa get-population
  "Get all candidates in an optimization's population."
  [{{:keys [optimization-id]} :query :as ctx}]
  (run-result ctx optimization-id logic/tree-population))

(defquery :gepa get-pareto-frontier
  "Get the current Pareto frontier for an optimization."
  [{{:keys [optimization-id]} :query :as ctx}]
  (run-result ctx optimization-id
              (fn [state]
                (let [view (logic/tree-frontier-view state)
                      member-ids (into #{} (mapcat identity) (vals (:best-at view)))]
                  {:optimization-id optimization-id
                   :frontier-size (count member-ids)
                   :members (vec (keep #(logic/candidate-view state %) member-ids))
                   :max-scores (:max-scores view)
                   :best-at (:best-at view)}))))

(defquery :gepa get-best-candidate
  "Get the current best candidate by aggregate score."
  [{{:keys [optimization-id]} :query :as ctx}]
  (run-result ctx optimization-id logic/tree-best-candidate))

(defquery :gepa get-optimization-progress
  "Get detailed progress metrics for an optimization."
  [{{:keys [optimization-id]} :query :as ctx}]
  (run-result ctx optimization-id
              (fn [state]
                (assoc (logic/tree-progress state)
                       :reflection-tokens {:used (rm/get-reflection-tokens-used ctx optimization-id)
                                           :budget (get-in state [:config :max-reflection-tokens])}))))

(defquery :gepa get-continuation
  "Get what an optimization continued from earlier runs."
  [{{:keys [optimization-id]} :query :as ctx}]
  (run-result ctx optimization-id logic/tree-continuation))

(defquery :gepa list-optimizations
  "List optimization runs, optionally filtered by sheet or status."
  [{{:keys [sheet-id status limit]
     :or {limit 20}} :query :as ctx}]
  (let [all-opts (vals (rmp/project ctx :gepa/optimization-list
                                    (cond-> {} sheet-id (assoc :tags #{[:sheet sheet-id]}))))
        filtered (cond->> all-opts
                   status (filter #(= status (:status %))))]
    {:query/result {:optimizations (vec (take limit (sort-by :started-at #(compare %2 %1) filtered)))
                    :total (count filtered)}}))
