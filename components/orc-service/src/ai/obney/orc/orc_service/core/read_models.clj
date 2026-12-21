(ns ai.obney.orc.orc-service.core.read-models
  "Behavior Tree Sheet read models - projections built from events.

   This namespace provides:
   - Event type sets for querying
   - Multimethod projections for sheets, nodes, blackboard, and ticks
   - defreadmodel registrations for L1/L2 caching
   - Helper functions for common queries (via rmp/project)"
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp :refer [defreadmodel]]
            [ai.obney.orc.orc-service.core.logic :as logic])
  (:import (java.lang.ref WeakReference)))

;; --- Budget facts ---

(defn- read-starts [context tick-id opts]
  (es/read (:event-store context)
           (merge {:tenant-id (:tenant-id context) :tags #{[:tick tick-id]}
                   :types #{:sheet/tree-tick-started}} opts)))

(defn tick-started?
  "An existence test under the same scope as the atomic tick-start guard."
  [ctx tick-id]
  (let [result (read-starts ctx tick-id {:limit 1})]
    (when (:cognitect.anomalies/category result)
      (throw (ex-info "Cannot check for an existing tick" result)))
    (boolean (seq (into [] result)))))

(defn- campaign-starts
  "Return the first tagged start and the first owned start. Checkpointed
   children also carry their budget root's tick tag."
  [context tick-id]
  (when tick-id
    (let [read! (fn [opts]
                  (let [result (read-starts context tick-id opts)]
                    (when (:cognitect.anomalies/category result)
                      (throw (ex-info "Cannot read canonical model campaign start"
                                      {:failure-kind :model-plan-incompatible :reason :canonical-start-unavailable})))
                    result))
          tagged (first (into [] (read! {:limit 1})))]
      [tagged (if (and tagged (not= tick-id (:tick-id tagged)))
                (first (into [] (comp (filter #(= tick-id (:tick-id %))) (take 1)) (read! {})))
                tagged)])))

(defn- first-start [context tick-id]
  (second (campaign-starts context tick-id)))

(defn researcher-campaign
  "Original emitted campaign metadata from the canonical first start.
   This is an index description, not permission to dispatch a model request."
  [context tick-id]
  (logic/campaign-options (first-start context tick-id)))

(defn- budget-start [context tick-id]
  (when tick-id
    (let [result (read-starts context tick-id {:limit 1})]
      (when (:cognitect.anomalies/category result)
        (throw (ex-info "Cannot read LLM budget ancestry" {:failure-kind :budget-history-unavailable :anomaly result})))
      (first (into [] result)))))

(defn- root-from-start [context tick-id tagged]
  (loop [tick-id tick-id seen #{} owner nil]
    (cond
      (nil? tick-id) owner
      (contains? seen tick-id)
      (throw (ex-info "Cyclic LLM budget ancestry" {:failure-kind :budget-history-unavailable}))
      :else
      (let [start (if (seq seen) (budget-start context tick-id) tagged)
            _ (when (and (nil? start) (seq seen))
                (throw (ex-info "Incomplete LLM budget ancestry" {:failure-kind :budget-history-unavailable :tick-id tick-id})))
            budget (get-in start [:options :llm-call-budget])
            owner (if (and (integer? budget) (pos? budget))
                    {:sheet-id (:sheet-id start) :tick-id (:tick-id start)
                     :budget budget :accounting-version (get-in start [:options :llm-budget-accounting-version])}
                    owner)]
        (recur (:parent-tick-id start) (conj seen tick-id) owner)))))

(defn root
  "Resolve a bounded owner through complete canonical first-start lineage.
   Unknown/cyclic ancestry and read anomalies never imply an unlimited family."
  [context tick-id]
  (root-from-start context tick-id (budget-start context tick-id)))

(defn start-options [context sheet-id tick-id parent-tick-id options]
  (let [[tagged parent-start] (campaign-starts context parent-tick-id)
        options (if parent-tick-id
                  (-> options
                      (logic/inherit-origin parent-start :optimization-origin)
                      (logic/inherit-origin parent-start :assessment-origin))
                  options)
        parent-root (root-from-start context parent-tick-id tagged)
        budget (:llm-call-budget options)]
    (cond
      parent-root
      (assoc options :llm-call-budget (:budget parent-root)
                     :llm-budget-root-sheet-id (:sheet-id parent-root)
                     :llm-budget-root-tick-id (:tick-id parent-root))
      (and (integer? budget) (pos? budget))
      (assoc options :llm-budget-root-sheet-id sheet-id :llm-budget-root-tick-id tick-id
                     :llm-budget-accounting-version logic/accounting-version)
      :else options)))

(defn terminal-routing
  "Reuse the admission lookup to distinguish a child from a root. The tagged
   start selects the budget. The owned start identifies the actual parent."
  [ctx tick-id]
  (let [[_ owned :as starts] (campaign-starts ctx tick-id)]
    {::starts starts :parent-tick-id (:parent-tick-id owned)}))

(defn event
  "Construct a canonical admission fact with its dedicated family tag.
   New first starts use their already-derived options; later facts use durable lineage."
  ([context definition] (event context nil definition))
  ([context routing {:keys [type body] :as definition}]
   (let [first? (= :sheet/tree-tick-started type)
         tick-id (:tick-id body)
         projected (:first-start routing)
         [tagged start] (cond
                          first? [nil body]
                          (::starts routing) (::starts routing)
                          (and projected (= tick-id (:tick-id projected))) [projected projected]
                          :else (campaign-starts context tick-id))
         root-id (if first?
                   (or (get-in body [:options :llm-budget-root-tick-id])
                       (:tick-id (root context tick-id)))
                   (:tick-id (root-from-start context tick-id tagged)))]
     (es/->event (update definition :tags
                         (fn [existing]
                           (into (cond-> existing root-id (conj [:llm-budget-root root-id]))
                                 (logic/campaign-tags start body))))))))

(defreadmodel :sheet sheets
  {:events logic/sheet-events :version 1}
  [state event] (logic/sheets* state event))

(defreadmodel :sheet nodes
  {:events logic/node-events :version 1}
  [state event] (logic/nodes* state event))

(defreadmodel :sheet node-definitions
  {:events logic/node-definition-events :version 1
   :key (constantly :stream)
   :result :judge-candidates :include? some?}
  [state event] (logic/node-definitions* state event))

(defreadmodel :sheet blackboard
  {:events logic/blackboard-events :version 1
   :partition-fn :sheet-id
   :entity-id-fn logic/blackboard-entity-id}
  [state event] (logic/blackboard* state event))

(defreadmodel :sheet draft-seeds
  {:events logic/blackboard-events :version 1
   :key (constantly :stream) :include? (constantly false)}
  [state event] (logic/blackboard* state event))

(defreadmodel :sheet judges
  {:events logic/judge-events :version 1
   :partition-fn :sheet-id
   :entity-id-fn logic/judge-entity-id}
  [state event] (logic/judges* state event))

(defreadmodel :sheet callable-owners
  {:events #{:sheet/tree-tick-started :sheet/tree-tick-completed :sheet/tick-cancelled}
   :version 1 :l1-ttl-ms 0}
  [state {:keys [tick-id root-status] :as event}]
  (case (:event/type event)
    :sheet/tree-tick-started (assoc state tick-id true)
    :sheet/tree-tick-completed (if (logic/terminal-root-status->result-status root-status)
                                 (dissoc state tick-id)
                                 state)
    :sheet/tick-cancelled (dissoc state tick-id)))

(defn callable-owners [ctx sheet-id]
  (rmp/project ctx :sheet/callable-owners {:tags #{[:sheet sheet-id]}}))

(defreadmodel :sheet ticks
  {:events logic/tick-events :version 1
   :partition-fn :sheet-id
   :entity-id-fn :tick-id}
  [state event] (logic/ticks* state event))

(defreadmodel :sheet versions
  {:events logic/version-events :version 1}
  [state event] (logic/versions* state event))

(defreadmodel :sheet published-version
  {:events #{:sheet/version-published} :version 1
   :key (juxt :sheet-id :version-number) :include? (constantly false)}
  [_ event] (logic/published-version event))

(defreadmodel :sheet stashes
  {:events logic/version-events :version 1}
  [state event] (logic/stashes* state event))

;; =============================================================================
;; Query Helper Functions
;; =============================================================================

(defn- stream-state
  "Fold one explicitly scoped stream. Tagged events can belong to multiple
   entities, so reducers retain their actual IDs. Only the reducer state is
   needed. No result index or per-scope L1 entry is created."
  [ctx model scope]
  (rmp/state (rmp/scoped-context ctx scope) model :stream {}))

(defreadmodel :sheet sheet-detail
  {:events logic/sheet-events :version 1
   :key (constantly :stream) :include? (constantly false)}
  [state event] (logic/sheets* state event))

(defn get-sheet
  "Read one sheet using the same reducer as the full listing. Grain can skip
   the scoped event query while the tenant head is unchanged."
  [ctx sheet-id]
  (get (stream-state ctx :sheet/sheet-detail {:tags #{[:sheet sheet-id]}}) sheet-id))

(defn get-sheets-all
  "Get all sheets"
  [ctx]
  (vals (rmp/project ctx :sheet/sheets)))

(defn- definitions [ctx sheet-id]
  (stream-state ctx :sheet/node-definitions {:tags #{[:sheet sheet-id]}}))

(defn execution-nodes [ctx sheet-id]
  (logic/declared-nodes (:nodes (definitions ctx sheet-id))))

(defn judge-candidates
  "Authored judge attachments and possible default targets, by node id."
  [ctx sheet-id]
  (when sheet-id
    (rmp/value (rmp/scoped-context ctx {:tags #{[:sheet sheet-id]}})
               :sheet/node-definitions :stream)))

(defn get-node-definition
  "An authored node for validation or editing, independent of previous runs."
  [ctx sheet-id node-id]
  (let [node (get-in (definitions ctx sheet-id) [:nodes node-id])]
    (when (:type node) node)))

(defn get-node
  "Get a single node by ID"
  [ctx sheet-id node-id]
  (let [node (get (rmp/project ctx :sheet/nodes {:tags #{[:sheet sheet-id]}}) node-id)]
    (when (:type node) node)))

(defn get-nodes-for-sheet
  "Get all nodes in a sheet"
  [ctx sheet-id]
  (vals (logic/declared-nodes (rmp/project ctx :sheet/nodes {:tags #{[:sheet sheet-id]}}))))

(defn get-nodes-by-id
  "Get all nodes in a sheet as a map keyed by node-id"
  [ctx sheet-id]
  (logic/declared-nodes (rmp/project ctx :sheet/nodes {:tags #{[:sheet sheet-id]}})))

(defn get-blackboard-for-sheet
  "Get the blackboard for a sheet"
  [ctx sheet-id]
  (vals (rmp/project ctx :sheet/blackboard {:partition-key sheet-id :tags #{[:sheet sheet-id]}})))

(defn get-blackboard-by-key
  "Get the blackboard for a sheet as a map keyed by key name, from the
   :sheet/blackboard projection. Cheap while the sheet is being built: each
   call only applies the events appended since the previous one."
  [ctx sheet-id]
  (into {}
        (map (juxt :key identity))
        (vals (rmp/project ctx :sheet/blackboard {:partition-key sheet-id :tags #{[:sheet sheet-id]}}))))

(defn draft-seeds
  "Build the execution snapshot from the latest entries for one sheet.
   The authoring partition remains independent of this checked stream."
  [ctx sheet-id]
  (into {} (map (juxt :key identity))
        (vals (stream-state ctx :sheet/draft-seeds {:tags #{[:sheet sheet-id]}}))))

(defn get-judges
  "Get all judges declared for a sheet as a map keyed by judge name"
  [ctx sheet-id]
  (into {}
        (map (juxt :judge-name identity))
        (vals (rmp/project ctx :sheet/judges {:partition-key sheet-id :tags #{[:sheet sheet-id]}}))))

(defn get-judge
  "Get a single judge by name"
  [ctx sheet-id judge-name]
  (get (get-judges ctx sheet-id) judge-name))

(defreadmodel :sheet tick-lifecycle
  {:events logic/tick-events :version 1
   :key (constantly :stream) :include? (constantly false)}
  [state event] (logic/tick-lifecycle* state event))

(defn- lifecycle-for [{:keys [ticks roots first-start cancellation-causes]} tick-id]
  (cond-> {:tick (get ticks tick-id) :root (get roots tick-id)}
    (get cancellation-causes tick-id) (assoc :cancellation-cause (get cancellation-causes tick-id))
    (= tick-id (:tick-id first-start)) (assoc :first-start first-start)))

(defn tick-lifecycle
  "Return current status, root and canonical routing facts in one Grain projection.
   Use the full sheet projection only for the sheet-wide tick list."
  [ctx tick-id]
  (lifecycle-for (stream-state ctx :sheet/tick-lifecycle {:tags #{[:tick tick-id]}}) tick-id))

(defn get-tick
  "Get a single tick by ID"
  [ctx tick-id]
  (:tick (tick-lifecycle ctx tick-id)))

(defn is-tick-cancelled?
  "Check if a tick has been cancelled"
  [ctx tick-id]
  (let [tick (get-tick ctx tick-id)]
    (= :cancelled (:status tick))))

(defn uncancelled-lineage
  "Check every ancestor and keep the IDs for the append guard. Visit each
   ID at most once, even in a malformed historical cycle."
  ([ctx tick-id lifecycle]
   (uncancelled-lineage ctx tick-id lifecycle false))
  ([ctx tick-id lifecycle closing-timeout?]
   (loop [id tick-id tick (:tick lifecycle) seen #{}]
     (let [ids (conj seen id)
           parent (:parent-tick-id tick)
           own-deadline? (and closing-timeout? (= id tick-id) (= :timeout (:cancellation-cause lifecycle)))]
       (cond
         (= :timeout (:root-status tick)) nil
         (and (= :cancelled (:status tick)) (not own-deadline?)) nil
         (and parent (not (contains? ids parent)))
         (recur parent (get-tick ctx parent) ids)
         :else ids)))))

(defn is-tick-or-ancestor-cancelled?
  ([ctx tick-id]
   (if tick-id (is-tick-or-ancestor-cancelled? ctx tick-id (tick-lifecycle ctx tick-id)) false))
  ([ctx tick-id lifecycle]
   (nil? (uncancelled-lineage ctx tick-id lifecycle))))

(defn get-ticks-for-sheet
  "Get all ticks for a sheet"
  [ctx sheet-id]
  (vals (rmp/project ctx :sheet/ticks {:partition-key sheet-id :tags #{[:sheet sheet-id]}})))

(defn get-current-tick
  "Get the current running tick for a sheet, if any"
  [ctx sheet-id]
  (->> (get-ticks-for-sheet ctx sheet-id)
       (filter #(= :running (:status %)))
       (sort-by :started-at)
       last))

(defn get-root-node
  "Get the root node for a sheet"
  [ctx sheet-id]
  (let [sheet (get-sheet ctx sheet-id)]
    (when-let [root-id (:root-node-id sheet)]
      (get-node ctx sheet-id root-id))))

(defn get-children
  "Get child nodes of a parent node"
  [ctx sheet-id parent-id]
  (let [parent (get-node ctx sheet-id parent-id)]
    (when parent
      (mapv #(get-node ctx sheet-id %)
            (:children-ids parent)))))

(defn get-descendants
  "Get all descendant nodes of a node (recursive)"
  [ctx sheet-id node-id]
  (let [nodes-by-id (get-nodes-by-id ctx sheet-id)]
    (letfn [(descendants [nid]
              (let [node (get nodes-by-id nid)]
                (cons node
                      (mapcat descendants (:children-ids node)))))]
      (rest (descendants node-id)))))

;; =============================================================================
;; Version Query Helpers
;; =============================================================================

(defn get-versions-for-sheet
  "Get all published versions for a sheet, sorted by version number"
  [ctx sheet-id]
  (->> (get (rmp/project ctx :sheet/versions {:tags #{[:sheet sheet-id]}})
            sheet-id)
       vals
       (sort-by :version-number)))

(defn get-version
  "Get a specific published version by version number"
  [ctx sheet-id version-number]
  (rmp/state (rmp/scoped-context ctx {:tags #{[:sheet sheet-id]}})
             :sheet/published-version [sheet-id version-number]))

(defn get-latest-version
  "Get the latest published version for a sheet"
  [ctx sheet-id]
  (let [sheet (get-sheet ctx sheet-id)
        version-num (:published-version sheet)]
    (when version-num
      (get-version ctx sheet-id version-num))))

(defn get-stash
  "Get the stash for a sheet, if any"
  [ctx sheet-id]
  (get (rmp/project ctx :sheet/stashes {:tags #{[:sheet sheet-id]}})
       sheet-id))

(defreadmodel :sheet traces
  {:events logic/trace-events :version 1
   :partition-fn :sheet-id
   :entity-id-fn :trace-id}
  [state event] (logic/traces* state event))

;; =============================================================================
;; Trace Query Helpers
;; =============================================================================

(defreadmodel :sheet trace-catalog
  {:events logic/trace-events :version 1
   :key :trace-id
   :indexes {:time :time
             :status-time (juxt :status :time)
             :family-time (juxt :root-trace-id :time)}}
  [state event]
  (logic/catalog-entry state event))

(defreadmodel :sheet sheet-names
  {:events #{:sheet/sheet-created :sheet/sheet-renamed :sheet/sheet-deleted :sheet/content-hash-set}
   :key :sheet-id :version 1 :include? :name
   :indexes {:by-name (comp logic/sheet-id-for-name :name)}}
  [state event]
  (case (:event/type event)
    :sheet/sheet-created {:id (:sheet-id event) :name (:name event)}
    :sheet/sheet-renamed (if (:name state) (assoc state :name (:new-name event)) state)
    :sheet/content-hash-set (if (:name state) (assoc state :content-hash (:content-hash event)) state)
    :sheet/sheet-deleted {}))

(defn named-sheet
  "Use a fixed-size name key even for long names. Compare the original string
   and return the recorded ID, including renamed and manually created sheets."
  [ctx name]
  (when (string? name)
    (first (into []
                 (comp (map :value) (filter #(= name (:name %))) (take 1))
                 (rmp/values ctx :sheet/sheet-names
                             {:index :by-name :equals (logic/sheet-id-for-name name)})))))

(defn get-sheet-by-name
  "Resolve one workflow by exact name, then load just its current state."
  [ctx name]
  (when-let [id (:id (named-sheet ctx name))]
    (get-sheet ctx id)))

(defn sheet-identity [ctx sheet-id]
  (rmp/value (rmp/scoped-context ctx {:tags #{[:sheet sheet-id]}})
             :sheet/sheet-names sheet-id))

(defn- selected-names [session rows]
  (into {} (map (fn [id] [id (or (:name (rmp/value session :sheet/sheet-names id)) "Unknown")]))
        (distinct (keep :sheet-id rows))))

(defn active-names [ctx active]
  (when (seq active)
    (rmp/read-session ctx [:sheet/sheet-names] #(selected-names % active))))

(defn trace-page [ctx status limit]
  (rmp/read-session ctx [:sheet/trace-catalog :sheet/sheet-names]
    (fn [session]
      (let [page (rmp/page session :sheet/trace-catalog
                           (cond-> {:index :time :direction :desc :limit (max 1 limit)}
                             status (assoc :index :status-time :prefix [status])))
            traces (mapv :value (take limit (:entries page)))]
        {:total (:total page) :traces traces :sheets-map (selected-names session traces)}))))

(defn family-summaries [ctx root-id]
  (into [] (map #(dissoc (:value %) :time :creation :version-number))
        (rmp/values ctx :sheet/trace-catalog {:index :family-time :prefix [root-id]})))

(defn get-trace
  "Get a single execution trace by ID"
  [ctx trace-id]
  (get (rmp/project ctx :sheet/traces {:tags #{[:trace trace-id]}})
       trace-id))

(defreadmodel :sheet trace-details
  {:events logic/trace-events :version 1
   :key :trace-id :result logic/trace-metadata
   :indexes {:creation ::logic/created
             :time logic/trace-time-key
             :status-time (juxt :status logic/trace-time-key)
             :version-time (juxt :version-number logic/trace-time-key)}}
  [state event]
  (logic/trace-entry state event))

(defn- trace-context [ctx sheet-id]
  (if sheet-id (rmp/scoped-context ctx {:tags #{[:sheet sheet-id]}}) ctx))

(defn- filtered-sheet-keys
  "Use indexed timestamps for instants. Date-only strings retain their historical
   string comparison against the compact result."
  [session {:keys [status version-number since node-id]} limit]
  (let [cutoff (when-let [instant (logic/->instant since)]
                 (logic/trace-time-key {:started-at instant}))
        text-since (when-not cutoff since)]
    (rmp/key-page session :sheet/trace-details
      {:index :time :direction :desc :limit limit
       :indexes [:status-time :version-time]
       :include? (fn [id {:keys [status-time version-time]}]
                   (and (or (nil? status) (= status (first status-time)))
                        (or (nil? version-number) (= version-number (first version-time)))
                        (or (nil? cutoff) (pos? (compare (second status-time) cutoff)))
                        (or (not (or node-id text-since))
                            (let [row (rmp/value session :sheet/trace-details id)]
                              (and (or (nil? node-id) (contains? (:node-ids row) node-id))
                                   (or (nil? text-since)
                                       (pos? (logic/compare-timestamps (:started-at row) text-since))))))))})))

(defn- sheet-detail [session id]
  (logic/sheet-trace (rmp/state session :sheet/trace-details id)))

(defn sheet-page [ctx {:keys [sheet-id status version-number since node-id limit] :as query}]
  (let [limit (or limit 100)]
    (rmp/read-session (trace-context ctx sheet-id) [:sheet/trace-details]
      (fn [session]
        (let [page (if (or since node-id (and (some? version-number) status))
                     (filtered-sheet-keys session query (max 1 limit))
                     (rmp/page session :sheet/trace-details
                               (cond-> {:index :time :direction :desc :limit (max 1 limit)}
                                 status (assoc :index :status-time :prefix [status])
                                 (some? version-number) (assoc :index :version-time :prefix [version-number]))))
              ids (or (:keys page) (map :key (:entries page)))]
          {:total (:total page)
           :traces (mapv #(sheet-detail session %) (take limit ids))})))))

(defn get-traces-for-sheet [ctx sheet-id]
  (rmp/read-session (trace-context ctx sheet-id) [:sheet/trace-details]
    (fn [session]
      (into [] (map #(sheet-detail session (:key %)))
            (rmp/values session :sheet/trace-details)))))

(defn node-stat-rows
  "Keep identity order because the first execution supplies the node name.
   A trace still counts even when none of its nodes was requested."
  [ctx {:keys [sheet-id version-number since node-ids]}]
  (let [wanted (when (seq node-ids) (set node-ids))
        cutoff (or (logic/->instant since) since)]
    (rmp/read-session (trace-context ctx sheet-id) [:sheet/trace-details]
      (fn [session]
        (reduce (fn [stats {:keys [key value]}]
                  (if (and (or (nil? version-number) (= version-number (:version-number value)))
                           (or (nil? cutoff) (pos? (logic/compare-timestamps (:started-at value) cutoff))))
                    (cond-> (update stats :trace-count inc)
                      (logic/trace-has-nodes? value wanted)
                      (update :by-node logic/group-stat-rows
                              (:node-traces (rmp/state session :sheet/trace-details key)) wanted))
                    stats))
                {:trace-count 0 :by-node {}}
                (rmp/values session :sheet/trace-details))))))

(defn get-traces-for-correlation
  "Get traces carrying a caller-defined operation correlation UUID."
  [ctx correlation-id]
  (vals (rmp/project ctx :sheet/traces
                     {:tags #{[:correlation correlation-id]}})))

(defn get-traces-for-version
  "Get all execution traces for a specific version of a sheet"
  [ctx sheet-id version-number]
  (->> (get-traces-for-sheet ctx sheet-id)
       (filter #(= version-number (:version-number %)))))

(defn get-all-traces
  "Get all execution traces across all sheets"
  [ctx]
  (vals (rmp/project ctx :sheet/traces)))

(defn- uncached-evaluation-traces
  "Raw evaluation also accepts a store and tenant without an LMDB cache.
   Use the same latest-revision reducer over the scoped event stream there."
  [{:keys [event-store tenant-id]} sheet-id order]
  (let [events (es/read event-store (cond-> {:tenant-id tenant-id :types logic/trace-events}
                                      sheet-id (assoc :tags #{[:sheet sheet-id]})))]
    (when (:cognitect.anomalies/category events)
      (throw (ex-info "Cannot read evaluation traces" events)))
    (let [traces (vals (reduce (fn [acc event]
                                 (update acc (:trace-id event) logic/trace-entry event))
                               {} events))]
      (if (= :creation order)
        (sort-by ::logic/created traces)
        (sort logic/compare-traces-descending traces)))))

(defn canonical-traces [ctx {:keys [sheet-id since limit order node-ids xform]}]
  (let [cutoff (logic/->instant since)
        wanted (when node-ids (set node-ids))
        select-time (if (and (:cache ctx) (not= :creation order)) take-while filter)
        collect (fn [rows detail]
                  (into [] (comp (if cutoff
                                   (select-time #(when-let [start (logic/->instant (:started-at %))]
                                                   (pos? (compare start cutoff))))
                                   identity)
                                 (if wanted (filter #(logic/trace-has-nodes? % wanted)) identity)
                                 (map #(dissoc (detail %) ::logic/created))
                                 (or xform identity)
                                 (if limit (take limit) identity))
                        rows))]
    (when (and (some? since) (nil? cutoff))
      (throw (ex-info "Invalid trace start timestamp" {:since since})))
    (cond
      (or (and limit (not (pos? limit))) (and wanted (empty? wanted))) []
      (:cache ctx)
      (rmp/read-session (trace-context ctx sheet-id) [:sheet/trace-details]
        (fn [session]
          (let [index (if (= :creation order) {:index :creation} {:index :time :direction :desc})
                rows (rmp/values session :sheet/trace-details index)]
            (collect (eduction (map :value) rows)
                     #(rmp/state session :sheet/trace-details (:trace-id %))))))
      :else (collect (uncached-evaluation-traces ctx sheet-id order) identity))))

(defreadmodel :sheet tick-routing
  {:events #{:sheet/tree-tick-started} :version 1
   :key (constantly :stream) :include? (constantly false)}
  [state {:keys [tick-id execution-snapshot] :as event}]
  (when-not (= :sheet/tree-tick-started (:event/type event))
    (throw (ex-info "Cannot read routing evidence" {:failure-kind :budget-history-unavailable})))
  (cond-> state
    (empty? state) (assoc :first-start (logic/routing-start event))
    (not (contains? (:origins state) tick-id))
    (assoc-in [:origins tick-id] (select-keys (:options event) [:assessment-origin :optimization-origin]))
    execution-snapshot (assoc-in [:roots tick-id]
                                 (merge (select-keys execution-snapshot [:root-node-id])
                                        (select-keys event [:seed-sources])
                                        (select-keys (:options event) [:delegate-parent-node-id
                                                                      :delegate-parent-sheet-id])))))

(defn- tick-routing [ctx tick-id]
  (stream-state ctx :sheet/tick-routing {:tags #{[:tick tick-id]}}))

(defn tick-root
  "A re-tick keeps the snapshot root. Only reuse the first tagged start if
   it belongs to this tick. Checkpointed children can share the budget tag."
  [ctx tick-id]
  (let [{:keys [first-start roots]} (tick-routing ctx tick-id)]
    (when-let [entry (get roots tick-id)]
      (cond-> entry
        (= tick-id (:tick-id first-start)) (assoc :first-start first-start)))))

(defn node-tag-owner
  "Only for indexing a node start. Provider admission still checks durable
   history and performs its atomic reservation separately."
  [ctx tick-id resolved]
  (if-let [start (or (when (= tick-id (:tick-id resolved)) (:first-start resolved))
                     (when (:cache ctx) (:first-start (tick-root ctx tick-id))))]
    (root-from-start ctx tick-id start)
    (root ctx tick-id)))

(defreadmodel :sheet tick-definitions
  {:events #{:sheet/tree-tick-started} :version 1
   :route (fn [start]
            [[:first-start [:tagged start]]
             [(:tick-id start) [:owned start]]])
   :include? (constantly false)}
  "A child can carry its budget owner's tag. Keep the first tagged start for
   budget routing, but read workflow structure by the tick that owns it."
  [state [entry {:keys [options] :as event}]]
  (case entry
    :tagged (if (seq state) state (logic/routing-start event))
    :owned
    (let [definition (logic/tick-definition event)]
      (cond-> state
        (empty? state)
        (assoc :origins (select-keys options [:assessment-origin :optimization-origin]))
        (and definition (nil? (:latest state)))
        (update :origins merge (select-keys event [:parent-tick-id :seed-sources]))
        definition (assoc :latest (:event/id event))
        definition (assoc-in [:definitions (:event/id event)] definition)))))

(defn recorded-execution
  "Return the original origins and most recent recorded definition, even
   for a late reader that opens a completed execution."
  [ctx tick-id]
  (when tick-id
    (let [scoped (rmp/scoped-context ctx {:tags #{[:tick tick-id]}})
          {:keys [latest definitions origins]} (rmp/state scoped :sheet/tick-definitions tick-id)]
      (assoc origins :definition (get definitions latest)))))


(defreadmodel :sheet tick-execution-contexts
  {:events logic/tick-execution-context-events :version 1
   :partition-fn :sheet-id
   :entity-id-fn :tick-id}
  "Preserve the full record and storage identity used by earlier readers."
  [state event] (logic/tick-execution-contexts* state event))

(defreadmodel :sheet tick-blackboards
  {:events logic/tick-execution-context-events :version 1
   :partition-fn :sheet-id
   :entity-id-fn :tick-id}
  [state {:keys [tick-id execution-snapshot] :as event}]
  (let [next-state (logic/tick-execution-contexts* state event)]
    (cond
      (and (= :sheet/tree-tick-started (:event/type event)) execution-snapshot)
      (update next-state tick-id
              #(assoc (select-keys % [:sheet-id :blackboard])
                      :snapshot-id (:event/id event)
                      :written-keys (get-in state [tick-id :written-keys] #{})))

      (and (logic/value-event? event) (contains? next-state tick-id))
      (update-in next-state [tick-id :written-keys] (fnil conj #{}) (:key event))

      :else next-state)))

(defn- tick-metadata [ctx tick-id]
  (get (rmp/project ctx :sheet/tick-blackboards {:tags #{[:tick tick-id]}}) tick-id))

(defn tick-delivery
  "Join the blackboard to the exact start that initialized it. A routing
   delivery can use the recorded definition without reading any values."
  [ctx tick-id include-blackboard?]
  (let [metadata (when include-blackboard? (tick-metadata ctx tick-id))
        scoped (rmp/scoped-context ctx {:tags #{[:tick tick-id]}})]
    (rmp/read-session scoped [:sheet/tick-definitions]
      (fn [session]
        (let [first-start (rmp/state session :sheet/tick-definitions :first-start)
              {:keys [latest definitions]} (rmp/state session :sheet/tick-definitions tick-id)
              id (if include-blackboard? (:snapshot-id metadata) latest)
              definition (get definitions id)]
          (cond-> {:tick-id tick-id
                   :ctx (cond-> definition
                          (and definition metadata) (assoc :blackboard (:blackboard metadata)))}
            metadata (assoc :written-keys (:written-keys metadata))
            (= tick-id (:tick-id first-start)) (assoc :first-start first-start)))))))

(def ^:private ^ThreadLocal last-delivery-view (ThreadLocal.))

(defn get-tick-execution-context
  "Return the recorded workflow with its current blackboard. Within a processor
   invocation, a caller may still hold the same decoded view. Reuse it only for
   the identical delivery and an unchanged Grain tenant head. Neither the store
   nor the view is kept alive by the worker."
  [{:keys [event event-store tenant-id] :as ctx} tick-id]
  (if (and (:event/id event) (= tick-id (:tick-id event)))
    (let [through (es/head event-store tenant-id)
          prior (.get last-delivery-view)]
      (when (:cognitect.anomalies/category through)
        (throw (ex-info "Cannot verify execution context" through)))
      (or (when (and prior (= through (:through prior))
                     (identical? ctx (.get ^WeakReference (:delivery prior))))
            (.get ^WeakReference (:view prior)))
          (let [view (:ctx (tick-delivery ctx tick-id true))]
            (when (and view (uuid? through))
              (.set last-delivery-view {:through through :delivery (WeakReference. ctx)
                                        :view (WeakReference. view)}))
            view)))
    (:ctx (tick-delivery ctx tick-id true))))

(defn- origins [ctx tick-id]
  (when tick-id
    (if (:cache ctx)
      (get-in (tick-routing ctx tick-id) [:origins tick-id])
      (:options (first-start ctx tick-id)))))

(defn assessment-or-optimization? [ctx tick-id]
  (logic/assessment-or-optimization-origin? (origins ctx tick-id)))

(defn assessment-or-optimization-ticks
  "The supplied ticks whose own first starts carry assessment or optimization
   origins. Share Grain catch-up across stable groups, keeping each origin
   under its actual tick even when a child also carries an ancestor's tag."
  [ctx ticks]
  (into #{}
        (mapcat (fn [batch]
                  (if (and (:cache ctx) (next batch))
                    (let [queries (mapv #(hash-map :types #{:sheet/tree-tick-started}
                                                  :tags #{[:tick %]}) batch)
                          by-id (:origins (stream-state ctx :sheet/tick-routing {:queries queries}))]
                      (filter #(logic/assessment-or-optimization-origin? (get by-id %)) batch))
                    (filter #(assessment-or-optimization? ctx %) batch))))
        (logic/origin-batches ticks)))

(defn assessment-origin
  "The durable assessment origin (`{:assessment-id uuid}`) of a tick, or nil when
   the tick is not work done for an assessment. Read from the tick's start event
   (the origin is copied onto every child run), never from in-memory context."
  [ctx tick-id]
  (:assessment-origin (origins ctx tick-id)))

(defn optimization-origin
  "The durable optimization origin (`{:optimization-id uuid}`) of a tick, or nil
   when the tick is not work done for an optimization. Read from the tick's start
   event (the origin is copied onto every child run), never from in-memory
   context."
  [ctx tick-id]
  (:optimization-origin (origins ctx tick-id)))

(defn get-tick-blackboard
  "Get the blackboard for a tick-scoped execution.
   Returns nil if this tick has no snapshot."
  [ctx tick-id]
  (:blackboard (tick-metadata ctx tick-id)))

(defn get-tick-nodes-by-id
  "Get the nodes-by-id for a tick-scoped execution.
   Returns nil if this tick has no snapshot."
  [ctx tick-id]
  (get-in (tick-delivery ctx tick-id false) [:ctx :nodes-by-id]))

(defreadmodel :sheet in-progress-executions
  {:events logic/in-progress-execution-events :version 1
   :partition-fn :sheet-id
   :entity-id-fn :tick-id}
  [state event] (logic/in-progress-executions* state event))

;; =============================================================================
;; In-Progress Execution Query Helpers
;; =============================================================================

(defn get-active-executions
  "Get all currently running executions for a sheet.
   Returns a list of execution contexts with status :running."
  [ctx sheet-id]
  (->> (rmp/project ctx :sheet/in-progress-executions {:partition-key sheet-id :tags #{[:sheet sheet-id]}})
       vals
       (filter #(= :running (:status %)))))

(defreadmodel :sheet active-executions
  {:events (disj logic/in-progress-execution-events :sheet/execution-traced)
   :version 1}
  [state event]
  (if (#{:sheet/tree-tick-completed :sheet/tick-cancelled} (:event/type event))
    (dissoc state (:tick-id event))
    (logic/in-progress-executions* state event)))

(defn get-all-active-executions [ctx]
  (vals (rmp/project ctx :sheet/active-executions)))

(defn recovery-events
  "The starts, completions and renewals owned by this tick. A checkpointed
   child's start also carries its budget root's tag. Only the body identifies
   which execution can resume the start. Active map coordinators also need
   the canonical write envelopes in the same ordered snapshot."
  ([ctx tick-id] (recovery-events ctx tick-id false))
  ([{:keys [event-store tenant-id]} tick-id include-writes?]
   (let [types (cond-> #{:sheet/node-execution-started :sheet/node-execution-completed
                         :sheet/node-execution-lease-renewed}
                 include-writes? (conj :sheet/execution-value-written :sheet/execution-value-referenced))
         events (es/read event-store {:tenant-id tenant-id :tags #{[:tick tick-id]} :types types})]
     (when (:cognitect.anomalies/category events)
       (throw (ex-info "Cannot read the execution recovery frontier" events)))
     (into [] (filter #(= tick-id (:tick-id %))) events))))

(defn get-execution-context
  "Get the execution context for a specific tick.
   Returns nil if not found."
  [ctx tick-id]
  (get (rmp/project ctx :sheet/in-progress-executions {:tags #{[:tick tick-id]}})
       tick-id))

(defn get-in-progress-node
  "Get the current node being executed for a tick.
   Returns the node-id or nil if no node is running."
  [ctx tick-id]
  (:current-node-id (get-execution-context ctx tick-id)))

(defn get-sequence-progress
  "Get sequence progress for a specific node in a tick.
   Returns {:index N :total M} or nil."
  [ctx tick-id node-id]
  (get-in (get-execution-context ctx tick-id) [:sequence-progress node-id]))

(defn get-map-each-progress
  "Get map-each progress for a specific node in a tick.
   Returns {:index N :total M} or nil."
  [ctx tick-id node-id]
  (get-in (get-execution-context ctx tick-id) [:map-each-progress node-id]))

(defreadmodel :sheet tree-metadata
  {:events logic/tree-metadata-events :version 1}
  [state event] (logic/tree-metadata* state event))

(defn get-tree-metadata
  "Get metadata for a specific sheet.
   Returns the most recent metadata or nil."
  [ctx sheet-id]
  (get (rmp/project ctx :sheet/tree-metadata {:tags #{[:sheet sheet-id]}})
       sheet-id))

(defn get-all-tree-metadata
  "Get metadata for all sheets.
   Returns map of sheet-id -> metadata."
  [ctx]
  (rmp/project ctx :sheet/tree-metadata))

(defn find-trees-by-problem-type
  "Find sheets that solve a specific problem type.
   Returns vector of metadata maps (with :sheet-id) sorted by avg-score desc."
  [ctx problem-type {:keys [min-score limit]
                     :or {min-score 0 limit 10}}]
  (let [all-metadata (get-all-tree-metadata ctx)]
    (->> all-metadata
         (filter (fn [[_id meta]]
                   (and (some #{problem-type} (:problem-types meta))
                        (>= (or (:avg-score meta) 0) min-score))))
         (sort-by (comp #(or (:avg-score %) 0) second) >)
         (take limit)
         (mapv (fn [[id meta]] (assoc meta :sheet-id id))))))

(defreadmodel :sheet rolling-metrics
  {:events logic/rolling-metrics-events :version 1
   :partition-fn :sheet-id
   :entity-id-fn (fn [event] [(:sheet-id event) (:node-id event)])}
  [state event] (logic/rolling-metrics* state event))

(defn get-node-rolling-metrics
  "Get rolling metrics for a specific node.
   Returns metrics map or nil if no data."
  [ctx sheet-id node-id]
  (let [all-metrics (rmp/project ctx :sheet/rolling-metrics {:partition-key sheet-id :tags #{[:sheet sheet-id]}})
        metrics (get all-metrics [sheet-id node-id])]
    (when metrics
      (merge {:sheet-id sheet-id
              :node-id node-id}
             (logic/compute-node-metrics metrics)))))

(defn get-tree-rolling-metrics
  "Get rolling metrics for all nodes in a sheet.
   Returns map with :nodes vector and :total-executions."
  [ctx sheet-id]
  (let [all-metrics (rmp/project ctx :sheet/rolling-metrics {:partition-key sheet-id :tags #{[:sheet sheet-id]}})
        sheet-metrics (filter (fn [[[sid _nid] _]] (= sid sheet-id)) all-metrics)]
    {:sheet-id sheet-id
     :nodes (->> sheet-metrics
                 (keep (fn [[[_ nid] metrics]]
                         (when metrics
                           (merge {:node-id nid}
                                  (logic/compute-node-metrics metrics)))))
                 vec)
     :total-executions (->> sheet-metrics
                            (map (comp count :executions second))
                            (reduce + 0))}))

(defreadmodel :sheet node-type-rolling-metrics
  {:events #{:sheet/node-execution-completed} :version 1
   :route #(logic/metric-route :node-type %) :result count}
  [state event] (logic/node-type-rolling-metrics* state event))

(defn get-node-type-metrics
  "Cross-sheet rolling metrics for one node type."
  [ctx node-type]
  (when node-type
    (get (rmp/state ctx :sheet/node-type-rolling-metrics (logic/metric-id node-type)) node-type)))

(defreadmodel :sheet tree-fingerprint-rolling-metrics
  {:events #{:sheet/rlm-tree-execution-completed} :version 1
   :route #(logic/metric-route :tree-fingerprint %) :result count}
  [state event] (logic/tree-fingerprint-rolling-metrics* state event))

(defn get-tree-fingerprint-metrics
  "Cross-sheet rolling metrics for one tree fingerprint."
  [ctx tree-fingerprint]
  (when tree-fingerprint
    (get (rmp/state ctx :sheet/tree-fingerprint-rolling-metrics (logic/metric-id tree-fingerprint))
         tree-fingerprint)))

(defreadmodel :sheet injection-records
  {:events logic/injection-record-events :version 1
   :partition-fn :sheet-id
   :entity-id-fn logic/injection-record-entity-id}
  [state event] (logic/injection-records* state event))

(defn get-injection-records
  "Every injection record for a sheet, as a map of
   [sheet-id tick-id node-id] -> record."
  [ctx sheet-id]
  (rmp/project ctx :sheet/injection-records {:partition-key sheet-id :tags #{[:sheet sheet-id]}}))

(defn get-injection-record
  "The injection record for one render occurrence, or nil."
  [ctx sheet-id tick-id node-id]
  (get (get-injection-records ctx sheet-id) [sheet-id tick-id node-id]))

(defreadmodel :sheet researcher-checkpoints
  {:events #{:rlm/researcher-checkpointed} :version 1
   :partition-fn :sheet-id
   :entity-id-fn (juxt :tick-id :node-id)}
  [state event] (logic/researcher-checkpoints* state event))

(defn get-researcher-checkpoint [ctx sheet-id tick-id node-id]
  (get (rmp/project ctx :sheet/researcher-checkpoints {:partition-key sheet-id :tags #{[:tick tick-id]}})
       [tick-id node-id]))

(defreadmodel :sheet researcher-campaigns
  {:events logic/researcher-campaign-events :version 1
   :partition-fn :sheet-id
   :entity-id-fn :tick-id}
  [state event] (logic/researcher-campaigns* state event))

(defn get-researcher-campaign [ctx tick-id node-id]
  (get-in (rmp/project ctx :sheet/researcher-campaigns
                       {:tags #{[:tick tick-id]}})
          [tick-id :campaigns node-id]))

(defreadmodel :sheet researcher-resume-states
  {:events #{:rlm/researcher-resume-state-saved} :version 1
   :partition-fn :sheet-id
   :entity-id-fn (juxt :tick-id :node-id)}
  [state event] (logic/researcher-resume-states* state event))

(defreadmodel :sheet researcher-progress
  {:events (conj logic/researcher-completion-events :rlm/researcher-iteration-recorded)
   :version 1
   :key (constantly :stream) :include? (constantly false)}
  "Per tick and node. Keep the active sandbox chain, attempts and the small
   ownership record needed for closure. A terminal check can reuse this
   campaign without replaying or deserializing its sandbox a second time."
  [state {:keys [event/type tick-id node-id resume-state iteration-index attempt-ordinal] :as event}]
  (let [id [tick-id node-id]]
    (if (= type :rlm/researcher-iteration-recorded)
      (update-in state [id :attempts] (fnil conj #{}) [iteration-index attempt-ordinal])
      (cond-> (update-in state [id :owner] logic/researcher-completion* event)
        (= type :rlm/researcher-resume-state-saved)
        (update-in [id :facts] logic/advance-resume-chain (logic/cache-resume-fact resume-state))))))

(defn researcher-progress [ctx tick-id node-id]
  (let [progress (stream-state ctx :sheet/researcher-progress {:tags #{[:tick tick-id] [:node node-id]}})]
    (logic/restore-researcher-progress (get progress [tick-id node-id]))))

(defn- resume-facts [{:keys [event-store tenant-id] :as ctx} tick-id node-id]
  (if (:cache ctx)
    (:facts (researcher-progress ctx tick-id node-id))
    (let [events (es/read event-store {:tenant-id tenant-id
                                       :tags #{[:tick tick-id] [:node node-id]}
                                       :types #{:rlm/researcher-resume-state-saved}})]
      (when (:cognitect.anomalies/category events)
        (throw (ex-info "Cannot read researcher sandbox" events)))
      (transduce (map :resume-state) (completing logic/advance-resume-chain) [] events))))

(defn get-researcher-resume-state [ctx sheet-id tick-id node-id]
  (let [facts (resume-facts ctx tick-id node-id)]
    (when (seq facts)
      {:sheet-id sheet-id
       :resume-state (logic/hydrate-latest facts)})))

(defreadmodel :sheet researcher-iteration-records
  {:events #{:rlm/researcher-iteration-recorded} :version 1
   :partition-fn :sheet-id
   :entity-id-fn (juxt :tick-id :node-id :iteration-index :attempt-ordinal)}
  [state event] (logic/researcher-iteration-records* state event))

(defn get-researcher-iteration-records [ctx sheet-id tick-id node-id]
  (->> (rmp/project ctx :sheet/researcher-iteration-records
                    {:partition-key sheet-id :tags #{[:tick tick-id]}})
       (keep (fn [[[event-tick event-node _iteration _attempt] entity]]
               (when (and (= tick-id event-tick) (= node-id event-node))
                 (:iteration-record entity))))
       (sort-by (juxt :iteration-index :attempt-ordinal))
       vec))

(defreadmodel :sheet researcher-actions
  {:events #{:rlm/researcher-action-completed} :version 1
   :partition-fn :sheet-id
   :entity-id-fn (juxt :tick-id :node-id :action-id)}
  [state event] (logic/researcher-actions* state event))

(defn get-researcher-actions [ctx sheet-id tick-id node-id]
  (->> (rmp/project ctx :sheet/researcher-actions {:partition-key sheet-id :tags #{[:tick tick-id]}})
       (keep (fn [[[event-tick event-node action-id] action]]
               (when (and (= tick-id event-tick) (= node-id event-node))
                 [action-id action])))
       (into {})))

(defreadmodel :sheet researcher-effect-claims
  {:events #{:rlm/researcher-effect-claimed
             :rlm/researcher-effect-completed
             :rlm/researcher-effect-indeterminate}
   :version 1
   :partition-fn :sheet-id
   :entity-id-fn (juxt :tick-id :node-id :attempt-identity)}
  [state event] (logic/researcher-effect-claims* state event))

(defn get-researcher-effect-claims [ctx sheet-id tick-id node-id]
  (->> (rmp/project ctx :sheet/researcher-effect-claims
                    {:partition-key sheet-id :tags #{[:tick tick-id]}})
       (keep (fn [[[event-tick event-node _attempt] claim]]
               (when (and (= tick-id event-tick) (= node-id event-node))
                 claim)))
       (sort-by (juxt :ownership-epoch :attempt-ordinal :attempt-identity))
       vec))

(defreadmodel :sheet provider-call-reservations
  {:events #{:sheet/provider-call-reserved}
   :version 1
   :partition-fn :budget-sheet-id
   :entity-id-fn (juxt :budget-tick-id :invocation-identity)}
  [state event]
  (logic/provider-call-reservations* state event))

(defn get-provider-call-reservations
  "Return the immutable reservation ledger for one durable budget root."
  [ctx budget-sheet-id budget-tick-id]
  (->> (rmp/project ctx :sheet/provider-call-reservations
                    {:partition-key budget-sheet-id :tags #{[:tick budget-tick-id]}})
       (keep (fn [[[event-budget-tick-id _invocation] reservation]]
               (when (= budget-tick-id event-budget-tick-id)
                 reservation)))
       (sort-by (juxt :provider-attempt-ordinal :invocation-identity))
       vec))

(defreadmodel :sheet ephemeral-frontier
  {:events #{:sheet/tree-tick-completed :sheet/node-execution-started
             :sheet/node-execution-completed :sheet/ephemeral-evaluations-recorded}
   :version 1
   :key (constantly :stream) :include? (constantly false)}
  "Only the current iteration needs working state. A closed iteration
   stays closed even when a routing summary or a child arrives late."
  [state {:keys [tick-id] :as event}]
  (let [iteration (logic/tick-iteration event)
        node-id (:node-id event)]
    (cond
      (= :sheet/tree-tick-completed (:event/type event))
      (if (= :running (:root-status event))
        (-> state
            (update-in [tick-id :closed-through] (fnil max 0) iteration)
            (update-in [tick-id :iterations] dissoc iteration))
        (assoc state tick-id {:terminal? true}))

      (or (get-in state [tick-id :terminal?])
          (<= iteration (get-in state [tick-id :closed-through] 0)))
      state

      (= :sheet/node-execution-started (:event/type event))
      (update-in state [tick-id :iterations iteration :started] (fnil conj #{}) node-id)

      (= :sheet/node-execution-completed (:event/type event))
      (assoc-in state [tick-id :iterations iteration :completed node-id]
                (select-keys event [:status :error :block-payload]))

      :else
      (update-in state [tick-id :iterations iteration]
                 (fn [current]
                   (reduce (fn [acc {:keys [node-id node-type status] :as step}]
                             (cond-> (update acc :recorded-step-signatures
                                             (fnil conj #{}) [node-id node-type status])
                               (= :condition node-type) (assoc-in [:decisions node-id] step)))
                           current (:steps event)))))))

(defreadmodel :sheet delegate-deliveries
  {:events #{:sheet/node-execution-completed} :version 1
   :route (fn [{:keys [completion-id inputs]}]
            (if completion-id [[completion-id (logic/exec-context inputs)]] []))
   :initial #{}}
  "Parent tick scope, keyed by child. Never cache the child's outputs."
  [visits visit]
  (conj visits visit))

(defn- observed-position [session model]
  (let [{:keys [checked-through watermark]} (rmp/progress session model)]
    (or checked-through watermark)))

(defn completion-view
  "Take one Grain snapshot across the tick and, for researchers, the exact
   campaign. Guard from the earliest position checked by any of the models.
   Reading a new head after the lifecycle could miss a concurrent cancellation."
  [ctx tick-id {:keys [node-id inputs completion-id researcher-ownership-epoch
                       researcher-expected-frontier-epoch]}]
  (let [epoch (or researcher-ownership-epoch researcher-expected-frontier-epoch)
        models (cond-> [:sheet/tick-lifecycle] completion-id (conj :sheet/delegate-deliveries))
        tick (rmp/scoped-context ctx {:tags #{[:tick tick-id]}})
        requests (cond-> [[tick models]]
                   epoch (conj [(rmp/scoped-context ctx {:tags #{[:tick tick-id] [:node node-id]}})
                                [:sheet/researcher-progress]]))]
    (rmp/read-session requests
      (fn [[session campaign]]
        (when-not (and completion-id
                       (contains? (rmp/value session :sheet/delegate-deliveries completion-id)
                                  (logic/exec-context inputs)))
          (let [positions (cond-> (mapv #(observed-position session %) models)
                            campaign (conj (observed-position campaign :sheet/researcher-progress)))
                lifecycle (lifecycle-for (rmp/state session :sheet/tick-lifecycle :stream) tick-id)]
            (cond-> (assoc lifecycle :checked-through (first (sort positions)))
              campaign (assoc :epoch epoch
                              :owner (get-in (rmp/state campaign :sheet/researcher-progress :stream)
                                             [[tick-id node-id] :owner] {})))))))))

(defreadmodel :sheet composite-progress
  {:events #{:sheet/node-execution-completed :sheet/sequence-progress-updated}
   :version 1
   :key (constantly :stream) :include? (constantly false)}
  "Only completion status, iteration identity and the continuations already sent."
  [state {:keys [tick-id node-id child-index exec-context inputs status] :as event}]
  (case (:event/type event)
    :sheet/node-execution-completed
    (update-in state [tick-id :completions node-id] (fnil conj [])
               {:status status :inputs (logic/extract-execution-context inputs)})
    :sheet/sequence-progress-updated
    (update-in state [tick-id :continued] (fnil conj #{})
               [node-id child-index (or exec-context {})])))

(defn composite-progress [ctx tick-id]
  (get (stream-state ctx :sheet/composite-progress {:tags #{[:tick tick-id]}}) tick-id))

(defn get-ephemeral-frontier [ctx tick-id iteration]
  (let [state (get (stream-state ctx :sheet/ephemeral-frontier {:tags #{[:tick tick-id]}}) tick-id)]
    (assoc (get-in state [:iterations iteration])
           :terminal? (or (:terminal? state) (<= iteration (:closed-through state 0))))))

;; --- Value log ---

(defn read-tick-completions
  "Reducible completion evidence for one tick, without value hydration.
   Child ticks can have their budget owner's tick tag too."
  [{:keys [event-store tenant-id]} tick-id {:keys [reverse?]}]
  (let [events (es/read event-store (cond-> {:tenant-id tenant-id :tags #{[:tick tick-id]}
                                            :types #{:sheet/node-execution-completed}}
                                     reverse? (assoc :reverse? true)))]
    (when (:cognitect.anomalies/category events)
      (throw (ex-info "Cannot read tick completions" events)))
    (eduction (filter #(= tick-id (:tick-id %))) events)))

(defn read-tick-events
  "All events for a tick. Event-store read failures return []; external value
   failures propagate so execution never silently substitutes missing data."
  [runtime-source tenant-id tick-id]
  (let [events (try
                 (if-let [event-store (logic/event-store-of runtime-source)]
                   (into [] (es/read event-store (cond-> {:tags #{[:tick tick-id]}}
                                                  tenant-id (assoc :tenant-id tenant-id))))
                   [])
                 (catch Exception _ []))]
    (logic/value-log-hydrate runtime-source events)))

(defn- read-write-events
  "Read canonical write envelopes without loading external blobs. Only mapped
   reads without a source may need an input forwarded on a child start."
  [runtime-source tenant-id tick-id completions]
  (if-let [store (logic/event-store-of runtime-source)]
    (let [nodes (into #{} (keep (fn [{:keys [node-id inputs read-keys read-sources]}]
                                  (when (and (logic/map-each-context inputs)
                                             (some #(not (contains? read-sources %)) read-keys))
                                    node-id))) completions)
          result (es/read store (logic/with-mapped-starts
                                  {:tenant-id tenant-id
                                   :types #{:sheet/execution-value-written :sheet/execution-value-referenced}
                                   :tags #{[:tick tick-id]}}
                                  nodes))]
      (when (:cognitect.anomalies/category result)
        (throw (ex-info "Cannot read execution values" result)))
      (into [] (filter #(= tick-id (:tick-id %))) result))
    []))

(defn- write-sources-in
  "Return {key canonical-source-ref} for a node completion."
  [events completion]
  (let [ek (logic/execution-key completion)]
    (reduce (fn [acc event]
              (if (and (logic/value-event? event)
                       (= ek (logic/execution-key event))
                       (not (logic/input-seed? event)))
                (assoc acc (:key event) (or (:source event) (logic/source-ref event)))
                acc))
            (or (:write-sources completion) {})
            events)))

(defn- read-tick-writes [runtime-source tenant-id tick-id]
  (logic/value-log-hydrate runtime-source
                           (read-write-events runtime-source tenant-id tick-id nil)))

(defn- completion-write-window
  "ORC appends accepted writes immediately before the completion, atomically.
   Treat that ordering as a hint only. Require the exact completion and one
   owned non-seed write for every key in its execution context."
  [{:keys [event-store tenant-id]} {:keys [tick-id write-keys] :as completion}]
  (let [id (:event/id completion)]
    (when (and (seq write-keys) (logic/event-boundary? id)
               (empty? (:write-sources completion)) (empty? (:writes completion)))
      (let [result (es/read event-store {:tenant-id tenant-id :tags #{[:tick tick-id]}
                                         :as-of id :reverse? true :limit (inc (count write-keys))})]
        (when (:cognitect.anomalies/category result)
          (throw (ex-info "Cannot read completion writes" result)))
        (let [[head & writes] (into [] result)
              execution (logic/execution-key completion)]
          (when (and (= id (:event/id head))
                     (= :sheet/node-execution-completed (:event/type head))
                     (= tick-id (:tick-id head))
                     (= execution (logic/execution-key head))
                     (= (count write-keys) (count writes) (count (set write-keys)))
                     (= (set write-keys) (set (map :key writes)))
                     (every? #(and (= tick-id (:tick-id %))
                                   (= :sheet/execution-value-written (:event/type %))
                                   (= execution (logic/execution-key %))
                                   (not (logic/input-seed? %)))
                             writes))
            (reverse writes)))))))

(defn ordered-tick-event
  "Grain v3 orders by ID before limiting. An inclusive bound may return
   an earlier fact. Only the requested ID in the owning tick is a hit."
  [source tenant-id tick-id id]
  (when (logic/event-boundary? id)
    (when-let [store (logic/event-store-of source)]
      (let [result (es/read store {:tenant-id tenant-id :tags #{[:tick tick-id]}
                                   :as-of id :reverse? true :limit 1})]
        (when (:cognitect.anomalies/category result)
          (throw (ex-info "Cannot read tick event" result)))
        (let [event (first (into [] result))]
          (when (and (= id (:event/id event)) (= tick-id (:tick-id event)))
            event))))))

(defn- exact-value-event [source tenant-id tick-id {id :event-id owner :tick-id}]
  (when (= tick-id owner)
    (let [event (ordered-tick-event source tenant-id tick-id id)]
      (when (logic/value-event? event) event))))

(defn- exact-write [source tenant-id tick-id pointer]
  (let [event (exact-value-event source tenant-id tick-id pointer)]
    (when (= :sheet/execution-value-written (:event/type event)) event)))

(defn- forwarded-write
  "A sequence or fallback forwards the selected child's source. Check its
   exact id, key and iteration before accepting a single forwarded output."
  [ctx {:keys [tick-id write-keys write-sources inputs writes]} node-type]
  (when (and (#{:sequence :fallback} node-type)
             (= 1 (count write-keys) (count write-sources))
             (empty? writes))
    (let [k (first write-keys)
          event (exact-write ctx (:tenant-id ctx) tick-id (get write-sources k))]
      (when (and event (= k (:key event)) (not (logic/input-seed? event))
                 (= (logic/exec-context inputs) (logic/exec-context (:exec-context event))))
        [event]))))

(defn- live-write-window [ctx completion node-type]
  (or (completion-write-window ctx completion)
      (forwarded-write ctx completion node-type)))

(defn map-item-write-events
  "Use the exact live output when possible. Older shapes and the iteration
   fallback may still need the complete hydrated set of writes."
  [ctx completion node-type]
  (or (live-write-window ctx completion node-type)
      (read-tick-writes ctx (:tenant-id ctx) (:tick-id completion))))

(defn- write-index
  [cache runtime-source tenant-id tick-id]
  (if-let [idx (get @cache tick-id)]
    idx
    (let [idx (logic/index-writes (read-write-events runtime-source tenant-id tick-id nil))]
      (vswap! cache assoc tick-id idx)
      idx)))

(defn borrowed-input-profiles
  "Read foreign seed profiles without opening value files. One pointer can
   follow exact event IDs. Multiple keys from one owner share an index, as
   do older pointers that use the write's value ID instead of its event ID."
  [{:keys [tenant-id] :as ctx} tick-id seed-sources]
  (let [borrowed (remove #(= tick-id (:tick-id (val %))) seed-sources)
        owners (frequencies (map (comp :tick-id val) borrowed))
        cache (logic/new-write-index-cache)
        profile (fn [pointer]
                  (loop [{:keys [tick-id event-id] :as source} pointer, seen #{}]
                    (when (and tick-id event-id (not (contains? seen source)))
                      (let [event (or (when (and (not (contains? @cache tick-id))
                                                 (= 1 (get owners tick-id (count borrowed))))
                                        (exact-value-event ctx tenant-id tick-id source))
                                      (get (write-index cache ctx tenant-id tick-id) event-id))]
                        (cond
                          (= :sheet/execution-value-referenced (:event/type event))
                          (recur (:source event) (conj seen source))

                          (:value-profile event) (:value-profile event)
                          (contains? event :value) (logic/profile-value (:value event)))))))]
    (into {}
          (keep (fn [[k pointer]]
                  (when-let [value (profile pointer)]
                    [(if (string? k) (keyword k) k) value])))
          borrowed)))

(defn- resolve-source-entry-in
  "A found value envelope, including explicit nil; nil means unresolved.
   Reads each tick's write events at most once per `cache`."
  [cache runtime-source tenant-id {:keys [tick-id event-id] :as source} seen]
  (when (and tick-id event-id (not (contains? seen source)))
    (when-let [event (get (write-index cache runtime-source tenant-id tick-id) event-id)]
      (if (= :sheet/execution-value-referenced (:event/type event))
        (resolve-source-entry-in cache runtime-source tenant-id (:source event) (conj seen source))
        (let [resolved (if (and (:value-reference event) (not (contains? event :value)))
                         (let [hydrated (first (logic/value-log-hydrate runtime-source [event]))]
                           (vswap! cache update tick-id logic/index-hydrated-write event hydrated)
                           hydrated)
                         event)]
          (when (contains? resolved :value) (select-keys resolved [:value])))))))

(defn- resolve-source-entry
  "A found value envelope, including explicit nil; nil means unresolved."
  ([runtime-source tenant-id source]
   (resolve-source-entry runtime-source tenant-id source #{}))
  ([runtime-source tenant-id source seen]
   (resolve-source-entry-in (logic/new-write-index-cache) runtime-source tenant-id source seen)))

(defn resolve-writes-in
  "Resolve one completion using an existing snapshot of the tick's writes."
  [runtime-source tenant-id tick-id completion events]
  (let [sources (write-sources-in events completion)]
    (if (seq sources)
      (let [writes (logic/new-write-index-cache)]
        (vswap! writes assoc tick-id (logic/index-writes (filter logic/value-event? events)))
        (reduce-kv (fn [acc k value-source]
                     (if-let [entry (resolve-source-entry-in writes runtime-source tenant-id value-source #{})]
                       (assoc acc k (:value entry)) acc))
                   {} sources))
      (logic/writes-for events completion))))

(defn live-output
  "Read one active child's evidence once. A parent forwarding sources
   alone needs no external payloads."
  [{:keys [tenant-id] :as ctx} {:keys [tick-id] :as completion} node-type]
  (let [events (or (live-write-window ctx completion node-type)
                   (read-write-events ctx tenant-id tick-id nil))]
    {:sources (write-sources-in events completion)
     :values (delay (resolve-writes-in ctx tenant-id tick-id completion events))}))

(defn resolve-writes
  "Resolve one execution's outputs from its canonical writes and references."
  [runtime-source tenant-id tick-id completion]
  (resolve-writes-in runtime-source tenant-id tick-id completion
                     (read-write-events runtime-source tenant-id tick-id nil)))

(defn resolve-source
  "Resolve a {:tick-id :event-id} reference, following cross-tick references.
   Missing, foreign, and cyclic references resolve to nil. Explicit null also
   returns nil; map-producing resolution APIs preserve its key presence."
  ([runtime-source tenant-id source]
   (:value (resolve-source-entry runtime-source tenant-id source)))
  ([runtime-source tenant-id source seen]
   (:value (resolve-source-entry runtime-source tenant-id source seen))))

(defn tick-started-event
  "The tick's ORIGINATING :sheet/tree-tick-started — the one carrying
   :execution-snapshot and :seed-sources.

   complete-tree-tick emits further events of that type for the SAME tick-id on
   each re-tick, carrying neither, so this returns the snapshot-bearing one."
  [runtime-source tenant-id tick-id]
  (try
    (when-let [event-store (logic/event-store-of runtime-source)]
      (->> (es/read event-store (cond-> {:types #{:sheet/tree-tick-started}
                                          :tags #{[:tick tick-id]}}
                                   tenant-id (assoc :tenant-id tenant-id)))
           (into [])
           (some #(when (and (= tick-id (:tick-id %)) (:execution-snapshot %)) %))))
    (catch Exception _ nil)))

(defn- seed-sources [source tenant-id tick-id]
  (or (:seed-sources
       (if (and (:cache source) (= tenant-id (:tenant-id source)))
         (tick-root source tick-id)
         (tick-started-event source tenant-id tick-id)))
      {}))

(defn tick-seeds
  "Resolve seed pointers only within this store, tenant and operation.
   Grain retains the pointers. No hydrated payload survives this call here."
  [source tenant-id tick-id]
  (let [writes (logic/new-write-index-cache)]
    (logic/resolve-pointers #(resolve-source-entry-in writes source tenant-id % #{})
                      (seed-sources source tenant-id tick-id))))

(defn value-resolver
  "Resolve only selected pointers against one request-local index of the
   tick's write envelopes, sharing hydrated values within this operation."
  [source tenant-id tick-id events]
  (let [writes (logic/new-write-index-cache)]
    (vswap! writes assoc tick-id (logic/index-writes (filter logic/value-event? events)))
    #(resolve-source-entry-in writes source tenant-id % #{})))

(defn- execution-reader [source tenant-id tick-id events]
  (let [seeds (delay (seed-sources source tenant-id tick-id))
        index (logic/execution-source-index events seeds)
        resolve-ref (value-resolver source tenant-id tick-id events)]
    (fn [completion outputs?]
      (cond-> {:inputs (logic/resolved-reads resolve-ref index completion)}
        outputs? (assoc :outputs (logic/resolved-writes resolve-ref index completion))))))

(defn resolve-execution-evidence
  "Resolve the selected reads, one completion's writes and original seeds
   against a single value index. Read keys can belong to different children
   of a composite. Optional :output-keys restricts file reads before decoding."
  [{:keys [tenant-id] :as ctx} {:keys [tick-id] :as completion}
   {:keys [readers seed-sources original-sources output-keys]}]
  (let [events (read-write-events ctx tenant-id tick-id readers)
        index (logic/execution-source-index events (delay seed-sources))
        resolve-ref (value-resolver ctx tenant-id tick-id events)]
    {:inputs (into {} (mapcat #(logic/resolved-reads resolve-ref index %)) readers)
     :outputs (logic/resolved-writes resolve-ref index completion output-keys)
     :original-task (logic/resolve-pointers resolve-ref original-sources)}))

(defn resolve-completion-in
  "Use the same tick read for a detail page's values and rejected evidence.
   Legacy inline outputs take precedence on this surface."
  [source tenant-id tick-id completion events]
  (let [read-io (execution-reader source tenant-id tick-id events)]
    (read-io completion (not (:writes completion)))))

(defn completion-reader
  "Make a request-local reader for the given completions. Each tick shares
   one write index. Resolve a completion only when selected, so one missing
   value does not prevent reading another item of the same mapped node."
  [{:keys [tenant-id] :as ctx} completions]
  (let [readers (into {} (for [[tick group] (group-by :tick-id completions)]
                           [tick (delay (execution-reader ctx tenant-id tick
                                                         (read-write-events ctx tenant-id tick group)))]))]
    (fn [{:keys [tick-id] :as completion}]
      (let [read-io @(get readers tick-id)]
        (read-io completion true)))))

(defn resolve-executions
  "Resolve selected completions against one snapshot of a tick's writes."
  [source tenant-id tick-id completions]
  (if (seq completions)
    (let [events (read-write-events source tenant-id tick-id completions)
          read-io (execution-reader source tenant-id tick-id events)]
      (into {} (map (fn [c] [(logic/execution-key c) (read-io c true)])) completions))
    {}))

(defn resolve-reads
  "Resolve recorded sources first, then iteration seeds and original tick seeds."
  [source tenant-id tick-id completion]
  (if (seq (:read-keys completion))
    (let [read-io (execution-reader source tenant-id tick-id
                                    (read-write-events source tenant-id tick-id [completion]))]
      (:inputs (read-io completion false)))
    {}))

(defn values-by-event-id
  "{event-id value} for specific write events of a tick.

   A single scan covers all requested IDs, including historical value-ID
   aliases. Only matching envelopes hydrate. The exact event lookup used
   for ordered pointers elsewhere also checks equality because the Grain
   as-of bound alone can yield an earlier event."
  [source tenant-id tick-id ids]
  (let [ids (set (remove nil? ids))]
    (if (or (empty? ids) (nil? (logic/event-store-of source)))
      {}
      (reduce (fn [acc e]
                (if-let [id (or (ids (:event/id e)) (ids (:value-id e)))]
                  (assoc acc id (:value (first (logic/value-log-hydrate source [e]))))
                  acc))
              {}
              (read-write-events source tenant-id tick-id nil)))))

(defn resolve-values
  "The values behind a METADATA blackboard, for `ks` (nil = every key).

   `metadata-bb` is the :blackboard of a tick execution context:
   {k {:key :schema :version :source :profile}} with no :value.
   Keys that resolve to nothing are omitted."
  [source tenant-id tick-id metadata-bb ks]
  (let [ks (if (nil? ks) (keys metadata-bb) ks)
        entries (into {} (for [k ks :when (contains? metadata-bb k)]
                           [k (get metadata-bb k)]))
        seeds (delay (seed-sources source tenant-id tick-id))
        single (when (= 1 (count entries))
                 (exact-write source tenant-id tick-id (:source (val (first entries)))))
        writes (logic/new-write-index-cache)]
    (when single
      (vswap! writes assoc tick-id (logic/index-writes [single])))
    (reduce (fn [acc [k e]]
              (let [pointer (or (:source e) (get @seeds k))]
                (if-let [entry (and pointer (resolve-source-entry-in writes source tenant-id pointer #{}))]
                  (assoc acc k (:value entry)) acc)))
            {}
            entries)))

(defn final-result-in
  "Recover outputs and canonical source pointers from the same hydrated tick
   events. Resolve seeds and forwarded values against this snapshot, reading
   another tick only when a reference actually crosses the tick boundary."
  ([source tenant-id tick-id events]
   (final-result-in source tenant-id tick-id events (tick-started-event source tenant-id tick-id)))
  ([source tenant-id tick-id events start]
   (let [seeds (or (:seed-sources start) {})
         writes (logic/new-write-index-cache)
         resolve-entry (fn [pointer]
                         (when (and (= tick-id (:tick-id pointer))
                                    (not (contains? @writes tick-id)))
                           (vswap! writes assoc tick-id (logic/index-writes (filter logic/value-event? events))))
                         (resolve-source-entry-in writes source tenant-id pointer #{}))
         initial (reduce-kv (fn [acc k pointer]
                              (if-let [entry (resolve-entry pointer)]
                                (assoc acc k (:value entry))
                                acc))
                            {} seeds)]
     (reduce (fn [result event]
               (let [k (:key event)
                     entry (if (= :sheet/execution-value-referenced (:event/type event))
                             (resolve-entry (:source event))
                             (when (contains? event :value) event))]
                 (cond-> (assoc-in result [:output-sources k] (or (:source event) (logic/source-ref event)))
                   entry (assoc-in [:outputs k] (:value entry)))))
             {:outputs initial :output-sources seeds}
             (filter logic/value-event? events)))))

(defn final-result
  "Read one authoritative write stream for the terminal result."
  [source tenant-id tick-id]
  (final-result-in source tenant-id tick-id (read-tick-writes source tenant-id tick-id)))

(defn final-values
  "The end state folded directly from the durable log, independent of projection lag."
  [source tenant-id tick-id]
  (:outputs (final-result source tenant-id tick-id)))

(defn final-sources-in
  "Derive canonical source pointers without dereferencing the underlying values."
  [source tenant-id tick-id events]
  (reduce (fn [acc event]
            (assoc acc (:key event) (or (:source event) (logic/source-ref event))))
          (or (:seed-sources (tick-started-event source tenant-id tick-id)) {})
          (filter logic/value-event? events)))

(defn final-sources
  "The canonical source reference currently backing each key at tick end."
  [source tenant-id tick-id]
  (final-sources-in source tenant-id tick-id (read-write-events source tenant-id tick-id nil)))

(defn hydrate-blackboard
  "`metadata-bb` with :value filled in for `ks` (nil = every key).

   THE ENTRY SET IS PRESERVED EXACTLY. A declared-but-unresolvable key keeps
   its metadata and simply gets no :value — which is what the read model
   produced for a declared-but-unwritten key. executor/gather-inputs skips an
   entry with no :value and preserves an explicit :value nil as a native null.
   Shared request presentation renders that value under its declared contract;
   metadata-only declarations must not become supplied null inputs."
  ([source tenant-id tick-id metadata-bb]
   (hydrate-blackboard source tenant-id tick-id metadata-bb nil))
  ([source tenant-id tick-id metadata-bb ks]
   (let [vals* (resolve-values source tenant-id tick-id metadata-bb ks)]
     (reduce-kv (fn [bb k v] (assoc-in bb [k :value] v))
                (or metadata-bb {})
                vals*))))

(defn- family-read [store tenant-id tag ids types]
  (let [query (cond-> {:tenant-id tenant-id} types (assoc :types types))
        tagged #(assoc query :tags #{[tag %]})
        filters (if (next ids) (mapv tagged ids) (tagged (first ids)))
        events (es/read store filters)]
    (when (:cognitect.anomalies/category events)
      (throw (ex-info "Cannot read execution family" events)))
    events))

(defn family-events-by-tick
  "Group a single batch by execution owner. A start may also carry the
   budget owner's tick tag. Finish the read before resolving any values."
  [{:keys [event-store tenant-id]} ids types]
  (let [owners (set ids)]
    (reduce (fn [by-id {:keys [tick-id] :as event}]
              (if (owners tick-id)
                (update by-id tick-id (fnil conj []) event)
                by-id))
            {} (family-read event-store tenant-id :tick ids types))))

(defn tick-family-ids
  "Follow parent tags one level at a time. Batch siblings without changing
   the scope of the walk or visiting the same tick again."
  [event-store tenant-id tick-id]
  (loop [seen #{tick-id}
         frontier [tick-id]]
    (let [children
          (reduce (fn [found ids]
                    (into found (comp (map :tick-id) (remove seen))
                          (family-read event-store tenant-id :parent-tick ids
                                       #{:sheet/tree-tick-started})))
                  #{} (partition-all 128 frontier))]
      (if (seq children)
        (recur (into seen children) children)
        seen))))

(defn- usage-by-tick
  "Keep only the numeric fields. Preserve each tick's original addition
   order even when Grain interleaves completions from different ticks."
  [store tenant-id ids]
  (let [events (family-read store tenant-id :tick ids #{:sheet/node-execution-completed})]
    (reduce (fn [rows {:keys [tick-id own-usage usage]}]
              (if-let [u (or own-usage usage)]
                (update rows tick-id (fnil conj [])
                        [(logic/usage-number u :prompt-tokens :prompt_tokens)
                         (logic/usage-number u :completion-tokens :completion_tokens)
                         (logic/usage-number u :total-tokens :total_tokens)
                         (logic/usage-number u :cost)])
                rows))
            {} events)))

(defn get-family-usage
  "Sum provider usage once per completion across an execution family.
   Prefer own usage when the reported total includes child calls.
   Omit cost if no call reported one."
  [{:keys [event-store tenant-id]} trace-id]
  (let [ticks (tick-family-ids event-store tenant-id trace-id)
        charge (fn [totals [prompt completion total cost]]
                 (cond-> totals
                   prompt (update :prompt-tokens + prompt)
                   completion (update :completion-tokens + completion)
                   total (update :total-tokens + total)
                   cost (update :cost (fnil + 0) cost)))]
    (reduce (fn [totals ids]
              (let [rows (usage-by-tick event-store tenant-id ids)]
                (transduce (mapcat rows) (completing charge) totals ids)))
            {:prompt-tokens 0 :completion-tokens 0 :total-tokens 0}
            (partition-all 128 ticks))))

(defreadmodel :sheet model-candidate-ledger {:events logic/model-call-journal-event-types :version 1} [state event]
  (update state :entries (fnil conj [])
          (select-keys event (concat logic/model-call-journal-owner-keys [:event/type :event/id :candidate-index :entry :request :selection-scope :plan-scope-id :plan]))))

(defreadmodel :sheet provider-attempt-ledger
  {:events logic/provider-observations-event-types :version 1}
  [state event]
  (let [id (:invocation-id event)]
    (case (:event/type event)
      :sheet/provider-attempt-started
      (-> state
          (update :order (fnil conj []) id)
          (assoc-in [:by-id id] (assoc (select-keys event logic/provider-observations-owner-keys) :status :started)))
      :sheet/provider-attempt-completed
      (update-in state [:by-id id] assoc :status :completed :outcome (:outcome event))
      state)))

;; --- Execution family ---

(def ^:private family-detail-types
  #{:sheet/tree-tick-started :sheet/node-execution-started :sheet/node-execution-completed
    :sheet/execution-value-written :sheet/execution-value-referenced :sheet/execution-value-rejected
    :rlm/researcher-effect-claimed :rlm/researcher-effect-completed :rlm/researcher-effect-indeterminate})

(defn- family-evidence
  "Drain the store cursor before opening files or following references.
   Like read-tick-events, a failed read has no events. File errors propagate."
  [ctx ids types]
  (let [events (try (family-events-by-tick ctx ids types)
                    (catch Exception _ {}))]
    (into {} (map (fn [id] [id (logic/tick-evidence ctx (get events id []))])) ids)))

(defn- make-tick-reader
  "Keep one index per tick. Off-family references can only resolve values,
   never add entries to the requested execution family."
  [ctx root ticks]
  (let [evidence (reduce (fn [acc ids] (into acc (family-evidence ctx ids family-detail-types)))
                         {} (cons [root] (partition-all 128 (disj ticks root))))
        external (memoize
                  (fn [id]
                    (get (family-evidence ctx [id] #{:sheet/execution-value-written
                                                   :sheet/execution-value-referenced}) id)))]
    (fn [id] (or (get evidence id) (external id)))))

(defn- tick-entries
  "Every node execution and its lineage. An iteration without a snapshot
   keeps the last recorded definition. Only UI ticks need a draft lookup."
  [ctx read-tick resolve-ref tick-id]
  (let [tick-events (:events (read-tick tick-id))
        starts (filter #(and (= :sheet/tree-tick-started (:event/type %))
                             (= tick-id (:tick-id %)))
                       tick-events)
        started (first starts)
        sheet-id (:sheet-id started)
        snapshot (last (keep :execution-snapshot starts))
        nodes-by-id (or (:nodes-by-id snapshot)
                        (when sheet-id (execution-nodes ctx sheet-id))
                        {})
        options (:options started)
        tick {:tick-id tick-id
              :sheet-id sheet-id
              :parent-tick-id (:parent-tick-id started)
              :nodes-by-id nodes-by-id
              :attributed-to (or (:delegate-parent-node-id options)
                                 (:researcher-campaign-node-id options))}
        index (logic/tick-index tick-events)]
    {:tick tick
     :entries (->> tick-events
                   (filter #(and (= :sheet/node-execution-completed (:event/type %))
                                 (= tick-id (:tick-id %))))
                   (mapv #(logic/entry-for resolve-ref index tick-events tick %)))}))

(defn get-execution-family
  "Every node execution of `trace-id` and of every nested child execution
   (delegated workflows, generated child trees), in durable completion order.

   Each entry: :tick-id :parent-tick-id (child ticks only) :sheet-id :node-id
   :node-name :node-type :executor :instruction :status :exec-context :inputs
   and :outputs (resolved VALUES, never truncated), :failure {:kind :message
   :provider-evidence} when it failed, :tool-receipts when the tick recorded
   tool effects for it, usage/model fields when recorded, :event-id and
   :completed-at.

   Option :node-id scopes the family to the executions beneath the executions
   of that composite or delegate node (the node itself is excluded)."
  ([ctx trace-id] (get-execution-family ctx trace-id {}))
  ([{:keys [event-store tenant-id] :as ctx} trace-id {:keys [node-id]}]
   (let [tick-ids (tick-family-ids event-store tenant-id trace-id)
         read-tick (make-tick-reader ctx trace-id tick-ids)
         resolve-ref (logic/resolver read-tick)
         per-tick (mapv #(tick-entries ctx read-tick resolve-ref %) tick-ids)
         entries (into [] (mapcat :entries) per-tick)
         ticks (mapv :tick per-tick)
         scoped (if node-id (logic/scope-to-node entries ticks node-id) entries)]
     (->> scoped
          (sort-by #(str (:event-id %)))
          vec))))
