(ns ai.obney.orc.evaluation.core.read-models
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.orc.evaluation.core.logic :as logic]))

;; --- Assessments ---

(rmp/defreadmodel :evaluation assessments
  {:events logic/lifecycle-event-types :version 1}
  [state event] (logic/assessments* state event))

(defn assessment-rows [store query]
  (let [rows (es/read store query)]
    (when (:cognitect.anomalies/category rows)
      (throw (ex-info "Cannot read assessment evidence" rows)))
    rows))

(defn reduce-tagged-assessments
  "One bounded union of tags at a time. Finish each read before making
   further queries, including when there is just one database connection."
  [{:keys [event-store tenant-id]} tags types step initial]
  (reduce (fn [state batch]
            (let [queries (mapv #(hash-map :tenant-id tenant-id :types types :tags #{%}) batch)]
              (reduce step state (assessment-rows event-store queries))))
          initial (partition-all 128 (distinct tags))))

(defn selected-assessments [ctx tags]
  (reduce-tagged-assessments ctx tags logic/lifecycle-event-types logic/assessments* {}))

;; --- Performance ---

(rmp/defreadmodel :evaluation performance
  {:events logic/lifecycle-event-types :version 1}
  [state event] (logic/performance* state event))

;; --- Judge runtime ---

(rmp/defreadmodel :evaluation judge-scores
  {:events #{:judge/score-emitted} :version 1}
  [state event] (logic/judge-scores* state event))

;; --- Learning-judges switch ---

(rmp/defreadmodel :evaluation learning-judges-enabled
  {:events logic/learning-judges-enabled-event-types :version 1}
  [state event] (logic/learning-judges-enabled* state event))

(rmp/defreadmodel :evaluation trace-node-metadata
  {:events logic/node-events :version 1}
  [state event] (logic/trace-node-metadata* state event))

(defn trace-node-map [{:keys [cache event-store tenant-id] :as ctx} sheet-id]
  (when sheet-id
    (let [scope {:tags #{[:sheet sheet-id]}}]
      (if cache
        (rmp/project ctx :evaluation/trace-node-metadata scope)
        (let [events (es/read event-store (assoc scope :types logic/node-events :tenant-id tenant-id))]
          (when (:cognitect.anomalies/category events)
            (throw (ex-info "Cannot read evaluation node metadata" events)))
          (reduce logic/trace-node-metadata* {} events))))))
