(ns ai.obney.orc.gepa.core.read-models
  "Read models for GEPA.

   A run's state is folded from its GEPA events by the `:gepa/tree-state` read
   model: candidates in creation order, per-example validation scores, the
   frontier, the metric calls spent, the rounds and the seeded random stream.
   The run's datasets and the list of runs are separate read models."
  (:require [ai.obney.grain.event-store-v3.interface :as event-store]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp :refer [defreadmodel]]
            [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.interface.schemas]))

(defn get-tree-state
  "The state of a run, folded from its GEPA events."
  [context optimization-id]
  (rmp/project context :gepa/tree-state {:tags #{[:optimization optimization-id]}}))

(defn get-optimization-summary
  "The overall state of a run: status, configuration, metric, best candidate and
   the metric calls spent. Nil when the run is not found."
  [ctx optimization-id]
  (logic/tree-summary (get-tree-state ctx optimization-id)))

(defn get-best-candidate
  "The best evaluated candidate of a run: the highest mean validation score."
  [ctx optimization-id]
  (logic/tree-best-candidate (get-tree-state ctx optimization-id)))

(defn get-datasets
  "Get the trainset and valset for an optimization.
   Returns {:trainset [...] :valset [...]} or nil if not found."
  [ctx optimization-id]
  (let [state (rmp/project ctx :gepa/datasets {:tags #{[:optimization optimization-id]}})]
    (when (:trainset state)
      {:trainset (:trainset state)
       :valset (:valset state)})))

(defn get-valset
  "Get the valset for an optimization."
  [ctx optimization-id]
  (:valset (get-datasets ctx optimization-id)))

(defn get-trainset
  "Get the trainset for an optimization."
  [ctx optimization-id]
  (:trainset (get-datasets ctx optimization-id)))

(defn get-reflection-tokens-used
  "Tokens spent by the optimization's proposal steps: the sum of `:total-tokens`
   over the proposal calls the run recorded. A proposal a resumed run reuses
   appends no record, so it is counted once."
  [ctx optimization-id]
  (transduce (map #(get-in % [:usage :total-tokens] 0)) + 0
             (into [] (event-store/read (:event-store ctx)
                        {:tenant-id (:tenant-id ctx)
                         :types #{:gepa/proposer-call-completed}
                         :tags #{[:optimization optimization-id]}}))))

(defn get-previous-optimizations
  "Get previous optimization runs for the same sheet.
   Returns most recent first, only completed optimizations."
  [ctx sheet-id & {:keys [limit] :or {limit 5}}]
  (->> (vals (rmp/project ctx :gepa/optimization-list {:tags #{[:sheet sheet-id]}}))
       (filter #(= :completed (:status %)))
       (sort-by :completed-at #(compare %2 %1))
       (take limit)))

(defreadmodel :gepa datasets
  {:events logic/datasets-event-types :version 1}
  [state event] (logic/datasets state [event]))

(defreadmodel :gepa tree-state
  {:events logic/tree-event-types :version 1}
  [state event] (logic/tree-state state event))

(defreadmodel :gepa optimization-list
  {:events logic/optimization-list-event-types :version 1}
  [state event] (logic/optimization-list-reducer state event))

(defreadmodel :gepa active-tree-runs
  {:events logic/optimization-list-event-types :version 1
   :key :optimization-id :include? :active?}
  [_ event]
  (if (and (= :gepa/optimization-started (:event/type event))
           (= :tree (get-in event [:config :runtime])))
    {:active? true :started-at (:started-at event)}
    {:active? false}))

(defn active-tree-runs [ctx]
  (into [] (rmp/values ctx :gepa/active-tree-runs)))

(defreadmodel :gepa proposal-identities
  {:events #{:gepa/proposer-call-completed} :version 1 :key :call-id}
  [_ event] {:call-id (:call-id event)})

(defn proposal-recorded? [ctx call-id]
  (some? (rmp/value ctx :gepa/proposal-identities call-id)))
