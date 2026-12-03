(ns ai.obney.orc.ontology.test-support.legacy-history
  "A tenant's learning history as an ORC from before claims recorded it: a target's knowledge
   as one whole body, in a description event under its earlier name. Nothing reads such a
   history until the tenant's cutover replays it into the learning ontology
   (`ontology/cut-over!`), and `ontology/bring-up-to-date!` then converts each body to
   claims, as a host does before it serves the tenant. The cutover replays only a history
   recorded before the tenant's learning ontology exists, so a test appends it first."
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.ontology.core.logic :as logic]))

(def ^:private event-types
  {:node-type        :ontology/node-type-description-updated
   :node-instance    :ontology/node-instance-description-updated
   :tree-fingerprint :ontology/tree-description-updated
   :tree-class       :ontology/tree-description-updated
   :workflow         :ontology/tree-description-updated})

(defn- tags [granularity target-id]
  (let [description-tag [:description-target (logic/description-target-uuid granularity target-id)]]
    (case granularity
      :node-instance (let [[sheet-id node-id] target-id]
                       #{[:sheet sheet-id] [:node node-id] description-tag})
      :workflow #{[:sheet target-id] description-tag}
      #{description-tag})))

(defn whole-body-event
  "The event an earlier ORC recorded for the whole body `body` of the target `target-id` at
   `granularity`, with any fields of `recorded` it also carried, such as the `:request-id` of
   the consolidation that wrote it or its `:model-provenance`."
  ([granularity target-id body] (whole-body-event granularity target-id body nil))
  ([granularity target-id body recorded]
   (es/->event {:type (event-types granularity)
                :tags (tags granularity target-id)
                :body (merge {:target-type granularity
                              :target-id target-id
                              :body body
                              :recorded-at (logic/now-str)}
                             recorded)})))

(defn append-whole-bodies!
  "Append the whole-body events of `entries`, each `[granularity target-id body]` or
   `[granularity target-id body recorded]` (`whole-body-event`), in order and in one append, to
   the tenant's store, and return the append's result."
  [{:keys [event-store tenant-id]} entries]
  (es/append event-store {:tenant-id tenant-id
                          :events (mapv #(apply whole-body-event %) entries)}))
