(ns ai.obney.orc.evaluation.core.queries
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.orc.evaluation.core.logic :as logic]
            [ai.obney.orc.evaluation.core.read-models :as rm]
            [ai.obney.orc.orc-service.interface :as orc]))

;; --- Assessments ---

(defn get-assessments
  "The assessments of the tenant, oldest request first, optionally narrowed by
   any of `:sheet-id :node-id :tick-id :judge-name :status`. Each entry is the
   assessment's current state: its identity (`:assessment-id`,
   `:subject-completion-id`, `:judge-name`, `:judge-revision-number`), its
   `:status` (:pending until it ends :scored, :failed or :ungradable), and the
   outcome's own fields (`:band :score :feedback :dimensions` when scored,
   `:reason :message` otherwise, `:model-provenance`)."
  [ctx filters]
  (let [wanted (select-keys filters [:sheet-id :node-id :tick-id :judge-name :status])]
    (->> (vals (rmp/project ctx :evaluation/assessments (logic/lifecycle-scope wanted)))
         (filter (fn [entry] (every? (fn [[k v]] (= v (get entry k))) wanted)))
         (sort-by (juxt :requested-at :assessment-id))
         vec)))

;; --- Performance ---

(defn- cells [ctx query]
  (let [scope (logic/lifecycle-scope (select-keys query [:sheet-id :node-id]))]
    (vals (:cells (rmp/project ctx :evaluation/performance scope)))))

(defn cell
  "The cell of `cell-key` (see `cell-key`), or nil."
  [ctx cell-key]
  (let [[sheet-id node-id] cell-key
        scope (logic/lifecycle-scope {:sheet-id sheet-id :node-id node-id})]
    (get-in (rmp/project ctx :evaluation/performance scope) [:cells cell-key])))

(defn get-node-performance
  "The performance of a node, version by version. `{:sheet-id :node-id}` are
   required; `:node-version` and `:judge-name` narrow it. Returns
   `{:sheet-id :node-id :versions [{:node-version :first-seen :last-seen :judges [stats]}]
     :rollup [stats]}`: the versions oldest first, each with one stats entry per judge
   and judge revision, and the rollup merging each judge revision across the listed
   versions. Stats are described in `stats`; `:window` sets the trailing window."
  [ctx {:keys [sheet-id node-id window] :as query}]
  (let [window (or window logic/default-window)
        cs (logic/matching query (cells ctx query))
        judge-order (juxt :judge-name :judge-revision-number)
        versions (->> cs
                      (group-by :node-version)
                      (map (fn [[v group]]
                             {:node-version v
                              :version-number (:version-number (first group))
                              :first-seen (first (sort (map :first-seen group)))
                              :last-seen (last (sort (map :last-seen group)))
                              :judges (->> (sort-by judge-order group)
                                           (mapv #(logic/stats % window)))}))
                      (sort-by (juxt :first-seen (comp str :node-version)))
                      vec)
        rollup (->> cs
                    (map logic/chronological)
                    (group-by judge-order)
                    (sort-by key)
                    (mapv (fn [[_ group]] (logic/stats (logic/merge-cells group) window))))]
    {:sheet-id sheet-id :node-id node-id :versions versions :rollup rollup}))

(defn get-low-performing
  "The node versions performing below `:below` (required): each judge revision of
   each node version whose trailing mean is under it, worst first. `:sheet-id`
   narrows the search; `:min-coverage` (default 0) leaves out cells whose coverage
   is lower, since a thin grade is not evidence of poor performance."
  [ctx {:keys [below min-coverage window] :as query}]
  (let [window (or window logic/default-window)
        min-coverage (or min-coverage 0.0)]
    (->> (logic/matching (select-keys query [:sheet-id]) (cells ctx (select-keys query [:sheet-id])))
         (map #(logic/stats % window))
         (filter (fn [s] (and (some? (:trailing-mean s))
                              (< (:trailing-mean s) below)
                              (>= (:coverage s) min-coverage))))
         (sort-by (juxt :trailing-mean :judge-name))
         vec)))

(defn get-performance-trend
  "The ordered outcomes of a node's judge, oldest first: the most recent `:window`
   (default `default-window`) of `{:assessment-id :status :score :band :at
   :node-version :judge-revision-number}`. `:sheet-id :node-id :judge-name` are
   required; `:node-version` narrows to one version."
  [ctx {:keys [window] :as query}]
  (let [window (or window logic/default-window)]
    (->> (logic/matching query (cells ctx query))
         (mapcat (fn [c] (map #(assoc % :node-version (:node-version c)
                                      :judge-revision-number (:judge-revision-number c))
                              (:series c))))
         (sort-by (juxt :at (comp str :assessment-id)))
         (take-last window)
         vec)))

(defn get-assessment-report
  "Coverage and grades over an explicit set of assessments, named by
   `{:assessment-ids [...]}` or `{:subject-ids [...]}` (the completions assessed).
   Separated by judge and judge revision, each with its counts, coverage, band
   counts and the mean of the scored. An id naming no assessment is simply absent
   from the report."
  [ctx {:keys [assessment-ids subject-ids]}]
  (let [wanted-a (set assessment-ids)
        wanted-s (set subject-ids)
        tags (concat (keep #(when % [:assessment %]) wanted-a)
                     (keep #(when % [:subject %]) wanted-s))
        entries (filter (fn [e] (or (contains? wanted-a (:assessment-id e))
                                    (contains? wanted-s (:subject-completion-id e))))
                        (vals (rm/selected-assessments ctx tags)))]
    (->> entries
         (group-by (juxt :judge-name :judge-revision-number))
         (sort-by key)
         (mapv (fn [[[judge-name revision] group]]
                 (let [by (group-by :status group)
                       scored (get by :scored)
                       total (count group)]
                   {:judge-name judge-name
                    :judge-revision-number revision
                    :total total
                    :scored (count scored)
                    :failed (count (get by :failed))
                    :ungradable (count (get by :ungradable))
                    :pending (count (get by :pending))
                    :coverage (/ (double (count scored)) total)
                    :mean-score (logic/mean (keep :score scored))
                    :band-distribution (frequencies (keep :band scored))}))))))

;; --- Trace extraction ---

(defn tick-node-io
  "Rehydrate per-node input/output VALUES for one trace.

   :sheet/execution-traced records only the shape of each node's I/O
   (:read-keys, :write-keys, size profiles); the values live in the tick's
   :sheet/execution-value-written events. A trace-id IS the tick-id (see
   assemble-execution-trace). Match completions before resolving their values.

   Returns {[node-id exec-context] {:inputs {..} :outputs {..}}} — keyed by
   EXECUTION, not by node-id. Two rules drive that:

   - A node-id is not unique within a tick: map-each runs the same child once
     per item, so filing under a bare node-id makes N iterations overwrite
     each other.
   - A key is not unique within a tick either, so reads resolve through
     :read-sources — the write the node actually saw — rather than by key
     name, which yields the last write even if it landed after the node
     finished."
  [{:keys [event-store tenant-id] :as ctx} trace-id node-traces]
  (let [completions (es/read event-store {:tenant-id tenant-id
                                          :types #{:sheet/node-execution-completed}
                                          :tags #{[:tick trace-id]}})
        _ (when (:cognitect.anomalies/category completions)
            (throw (ex-info "Cannot read trace completions" completions)))
        by-execution (reduce (fn [acc c]
                               (if (= trace-id (:tick-id c))
                                 (assoc acc (orc/value-log-execution-key c) c)
                                 acc))
                             {} completions)
        selected (keep #(get by-execution [(:node-id %) (or (:exec-context %) {})]) node-traces)]
    (orc/value-log-resolve-executions ctx tenant-id trace-id selected)))

(defn get-llm-traces
  "Extract LLM node traces for evaluation.

   This is the main entry point for getting evaluation data.

   Args:
     ctx: Grain context with event store, tenant and optional projection cache
     options: Map with keys:
       :sheet-id - (required) The sheet to query traces from
       :node-id - (optional) Filter to specific node
       :node-name - (optional) Filter by node name (substring match)
       :since - (optional) Only traces after this timestamp
       :limit - (optional) Maximum number of traces to return

   Returns:
     Vector of maps, each containing:
       :trace-id - Unique trace identifier
       :sheet-id - Sheet that was executed
       :node-id - The LLM node identifier
       :node-name - Human-readable node name
       :inputs - Map of inputs provided to the node
       :outputs - Map of outputs produced
       :instruction - The prompt/instruction used
       :model - The LLM model used
       :duration-ms - Execution time
       :status - :success or :failure
       :executed-at - Timestamp of execution

   Example:
     (get-llm-traces ctx
       {:sheet-id my-sheet-id
        :node-name \"analyze-lead\"
        :limit 50})"
  [ctx {:keys [sheet-id node-id node-name since limit]}]
  (let [nodes (when (or (nil? limit) (pos? limit)) (rm/trace-node-map ctx sheet-id))
        filters {:node-id node-id :node-name node-name :llm-only? true :nodes-map nodes}
        matches (mapcat (fn [trace]
                          (for [node (logic/filter-node-traces (:node-traces trace) filters)]
                            [trace node])))
        selected (orc/canonical-traces ctx {:sheet-id sheet-id :since since :order :creation
                                            :node-ids (when node-id #{node-id})
                                            :xform matches :limit limit})]
    (into []
          (mapcat (fn [group]
                    (let [trace (ffirst group)
                          io (tick-node-io ctx (:trace-id trace) (map second group))]
                      (for [[_ node] group
                            :let [id (:node-id node)
                                  key [id (or (:exec-context node) {})]]]
                        (logic/extract-node-trace-data trace node (get nodes id) (get io key))))))
          (partition-by (comp :trace-id first) selected))))

(defn get-node-stats
  "Get basic statistics for LLM node executions.

   Args:
     ctx: Grain context with event store, tenant and optional projection cache
     options: Map with keys:
       :sheet-id - (required) The sheet to analyze
       :node-ids - (optional) Vector of specific node IDs to analyze

   Returns:
     Vector of maps, one per node:
       :node-id - Node identifier
       :node-name - Human-readable name
       :execution-count - Total executions
       :success-count - Successful executions
       :failure-count - Failed executions
       :success-rate - Ratio of successes
       :avg-duration-ms - Average execution time"
  [ctx {:keys [sheet-id node-ids]}]
  (let [wanted (when node-ids (set node-ids))
        nodes (when (or (nil? wanted) (seq wanted)) (rm/trace-node-map ctx sheet-id))
        filters {:llm-only? true :nodes-map nodes}
        rows (mapcat (fn [trace]
                       (for [node (logic/filter-node-traces (:node-traces trace) filters)
                             :let [id (:node-id node)]
                             :when (or (nil? wanted) (contains? wanted id))]
                         (select-keys (logic/extract-node-trace-data trace node (get nodes id) nil)
                                      [:node-id :node-name :status :duration-ms]))))
        traces (orc/canonical-traces ctx {:sheet-id sheet-id :order :creation
                                          :node-ids wanted :xform rows})
        by-node (group-by :node-id traces)
        by-node (if node-ids
                  (select-keys by-node node-ids)
                  by-node)]
    (mapv (fn [[node-id traces]]
            (let [total (count traces)
                  successes (count (filter #(= :success (:status %)) traces))
                  failures (- total successes)
                  durations (keep :duration-ms traces)
                  avg-duration (when (seq durations)
                                 (/ (reduce + durations) (count durations)))]
              {:node-id node-id
               :node-name (:node-name (first traces))
               :execution-count total
               :success-count successes
               :failure-count failures
               :success-rate (if (pos? total) (/ successes total) 0.0)
               :avg-duration-ms (or avg-duration 0)}))
          by-node)))

;; --- Judges ---

(defn learning-judges-enabled?
  "True when the learning-judges switch is on (default off). The switch gates
   ONLY the default judges, never an explicitly attached judge."
  [ctx]
  (boolean (:enabled? (rmp/project ctx :evaluation/learning-judges-enabled))))

(defn effective-judges
  "Resolve a candidate from the caller's snapshot of current attachments."
  [ctx sheet-id node completion-kind]
  (let [all-effective
        (cond
          (nil? node) []
          (contains? node :judges)
          (let [sheet-judges (orc/get-judges ctx sheet-id)]
            (into [] (keep (fn [name]
                             (when-let [config (get sheet-judges name)]
                               {:judge-name name :judge-config config})))
                  (:judges node)))
          (and (= :repl-researcher (:type node)) (learning-judges-enabled? ctx))
          logic/default-judges
          :else [])]
    (if (= :ai.obney.orc.evaluation.core.judge-runtime/all-kinds completion-kind)
      all-effective
      (filterv #(logic/applies-to? (:judge-config %) completion-kind) all-effective))))

(defn get-effective-judges-for-node
  "Return the effective judge list for a node — `[{:judge-name :judge-config}...]`.

   Resolution order:
   1. Node has explicit :judges field present (consumer called
      :sheet/set-node-judges, even with []): look up each judge name's
      config from the sheet's :judges read-model. Returns the union.
   2. Else if node type is :repl-researcher AND the Living Description opt-in
      flag is on (the flag gates ONLY these defaults, never an attachment):
      return the default-judges set.
   3. Else: empty vector.

   The 4-arg arity filters by Gap-7's :applies-to-completion-kinds. A
   judge config carrying e.g. `:applies-to-completion-kinds #{:terminal}`
   is excluded from the effective list when the resolver is called
   with completion-kind `:tree-iteration` — or, per CJ-5b, with a nil
   completion-kind (a :blocked completion carries no kind). Backwards-compat:
   the 3-arg arity is UNFILTERED (returns every effective judge regardless
   of kind — the 'what judges are attached' query), and judges WITHOUT
   :applies-to-completion-kinds always apply.

   CJ-5b: the 3-arg 'unfiltered' intent and a real event's nil kind used to
   collapse to the same `nil` argument, so making applies-to? exclude nil
   would have broken the 3-arg query. We disambiguate with an explicit
   ::all-kinds sentinel: the 3-arg arity passes it (skip filtering), while
   the 4-arg arity from `on-node-execution-completed` passes the event's
   real (possibly nil) kind (filter — nil excludes kind-scoped judges).

   Public — callers can query 'what judges WILL run for this node'."
  ([ctx sheet-id node-id]
   (get-effective-judges-for-node ctx sheet-id node-id :ai.obney.orc.evaluation.core.judge-runtime/all-kinds))
  ([ctx sheet-id node-id completion-kind]
   (effective-judges ctx sheet-id (get (orc/judge-candidates ctx sheet-id) node-id) completion-kind)))

(defn get-judge-scores
  "Return the vector of judge score entries (the learning loops' record) for the
   given (sheet-id, node-id, tick-id) tuple, in emission order. Empty vector if
   no learning judge scored for that tick. Entries carry the score, feedback,
   dimensions and :model-provenance (absent for a judge that makes no model
   call). The band, revision and assessment of a score are on its
   `:judge/score-emitted` event and in `:evaluation/assessments`."
  [ctx sheet-id node-id tick-id]
  (or (get (rmp/project ctx :evaluation/judge-scores
                        (logic/lifecycle-scope {:sheet-id sheet-id :node-id node-id :tick-id tick-id}))
           [sheet-id tick-id node-id])
      []))
