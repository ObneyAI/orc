(ns ai.obney.orc.orc-dev.core
  "Minimal Integrant system for ORC development.

   No web server, no auth, no external services. Just:
   - Event store (in-memory)
   - LMDB cache
   - Control plane (pull-based todo processors)
   - Periodic task triggers
   - All ORC component registrations

   Usage:
     (def service (start))
     (def ctx (::context service))
     (stop service)"
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as ps]
            [ai.obney.grain.control-plane.interface :as control-plane]
            [ai.obney.grain.periodic-task.interface :as pt]

            ;; --- Component registration ---
            [ai.obney.orc.orc-service.interface]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.gepa.interface]
            [ai.obney.orc.gepa.interface.schemas]
            [ai.obney.orc.evaluation.interface]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.colbert.interface]
            [ai.obney.orc.colbert.interface.schemas]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.mcp-sheet-builder.interface]
            [ai.obney.orc.mcp-sheet-builder.interface.schemas]
            [ai.obney.orc.langfuse.interface]

            [ai.obney.ontology.colbert :as colbert]
            [ai.obney.ontology.embed-djl :as embed-djl]
            [ai.obney.ontology.index-store :as index-store]

            [integrant.core :as ig]
            [clojure.java.io :as io]
            [config.core :refer [env]]))

;; =============================================================================
;; Integrant System
;; =============================================================================

(def system-tenant-id #uuid "00000000-0000-0000-0000-000000000000")

(def default-ontology-store-id
  "The stable identifier of this development event store for the ontology library's derived
   indexes. Override it with `:ontology-store-id` in the configuration (a UUID string); every
   process that shares one event store must use the same value."
  #uuid "6f1b7a3e-0c52-4d8e-9a41-5b2d7c0e9f13")

(def default-ontology-index-root
  "The directory of the ontology library's derived indexes. Override it with the
   `ontology.index.root` system property or `:ontology-index-root` in the configuration."
  ".orc-ontology-indexes")

(defn- ontology-store-id []
  (if-let [id (:ontology-store-id env)]
    (java.util.UUID/fromString (str id))
    default-ontology-store-id))

(defn- ontology-index-root []
  (or (System/getProperty "ontology.index.root")
      (:ontology-index-root env)
      default-ontology-index-root))

(def system
  {::logger {}

   ::ontology-embedder {}

   ::description-encoder {}

   ::event-store {:logger (ig/ref ::logger)
                  :event-pubsub (ig/ref ::event-pubsub)
                  :conn {:type :in-memory}}

   ::event-pubsub {:type :core-async
                   :topic-fn :event/type}

   ::cache {:storage-dir "storage/cache"
            :db-name "read-model-cache"
            :map-size (* 1024 1024 512)}

   ::control-plane {:event-store (ig/ref ::event-store)
                    :cache (ig/ref ::cache)
                    :context (ig/ref ::context)}

   ::periodic-tasks {:context (ig/ref ::context)}

   ::context {:tenant-id system-tenant-id
              :system-tenant-id system-tenant-id
              :event-store (ig/ref ::event-store)
              :cache (ig/ref ::cache)
              :event-pubsub (ig/ref ::event-pubsub)
              :ontology-embedder (ig/ref ::ontology-embedder)
              :description-encoder (ig/ref ::description-encoder)
              :command-registry (cp/global-command-registry)
              :query-registry (qp/global-query-registry)
              :llm-provider (when-let [p (:llm-provider env)]
                                 (keyword p))}})

;; =============================================================================
;; Integrant Lifecycle
;; =============================================================================

(defmethod ig/init-key ::logger [_ _]
  nil)

(defmethod ig/halt-key! ::logger [_ _]
  nil)

(defmethod ig/init-key ::event-store [_ config]
  (es/start config))

(defmethod ig/halt-key! ::event-store [_ event-store]
  (es/stop event-store))

(defmethod ig/init-key ::event-pubsub [_ config]
  (ps/start config))

(defmethod ig/halt-key! ::event-pubsub [_ event-pubsub]
  (ps/stop event-pubsub))

(defmethod ig/init-key ::cache [_ {:keys [storage-dir db-name map-size]}]
  (let [dir (clojure.java.io/file storage-dir)]
    (when (.exists dir)
      (doseq [f (reverse (file-seq dir))]
        (.delete f))))
  (rmp/l1-clear!)
  (kv/start (lmdb/->KV-Store-LMDB (cond-> {:storage-dir storage-dir :db-name db-name}
                                     map-size (assoc :map-size map-size)))))

(defmethod ig/halt-key! ::cache [_ cache]
  (kv/stop cache))

(defmethod ig/init-key ::control-plane [_ {:keys [event-store cache context]}]
  (control-plane/start {:event-store event-store
                        :cache cache
                        :context context}))

(defmethod ig/halt-key! ::control-plane [_ cp]
  (control-plane/stop cp))

(defmethod ig/init-key ::periodic-tasks [_ {:keys [context]}]
  (let [event-store (:event-store context)]
    (pt/start-periodic-triggers!
     {:append-fn (fn [args] (es/append event-store args))
      :tenant-ids-fn (fn [] (set (keys (es/tenants event-store))))})))

(defmethod ig/halt-key! ::periodic-tasks [_ triggers]
  (pt/stop-periodic-triggers! triggers))

(defmethod ig/init-key ::ontology-embedder [_ _]
  (embed-djl/embedder))

(defmethod ig/halt-key! ::ontology-embedder [_ embedder]
  (.close ^java.lang.AutoCloseable embedder))

(defn- description-encoder-options
  "The ColBERT encoder's checkpoint location: the `-Dcolbert.model.path` directory when set,
   otherwise ORC's own cache of the default checkpoint, so no new download is needed."
  []
  (if-let [model-dir (System/getProperty "colbert.model.path")]
    {:model-dir model-dir}
    {:cache-dir (io/file (System/getProperty "user.home") ".cache" "orc" "colbert"
                         "answerai-colbert-small-v1")}))

(defmethod ig/init-key ::description-encoder [_ _]
  (colbert/encoder (description-encoder-options)))

(defmethod ig/halt-key! ::description-encoder [_ encoder]
  (.close ^java.lang.AutoCloseable encoder))

(defn- with-query-row-override
  "`settings` with the operator's `-Dcolbert.query.max-tokens` as the query rows, when set: the
   override the retired colbert-service honoured, applied to both the description and the
   domain-penalty model."
  [settings]
  (if-let [rows (System/getProperty "colbert.query.max-tokens")]
    (assoc settings :maximum-query-tokens (Long/parseLong rows))
    settings))

(defmethod ig/init-key ::context [_ {:keys [ontology-embedder description-encoder] :as context}]
  (let [description-model (colbert/model description-encoder
                                         (with-query-row-override ontology/description-model-settings))]
    (-> context
        (dissoc :ontology-embedder :description-encoder)
        (assoc :ontology/store-id (ontology-store-id)
               :ontology/index-store (index-store/directory-index-store
                                      (java.io.File. ^String (ontology-index-root)))
               :ontology/indexes {ontology/family-index-id
                                  (ontology/family-index-definition ontology-embedder)
                                  ontology/description-index-id
                                  (ontology/description-index-definition description-model)}
               :domain-penalty-model (colbert/model description-encoder
                                                    (with-query-row-override
                                                      ontology/domain-penalty-model-settings))
               :description-query-truncation (fn [text]
                                               (colbert/query-truncation description-model text))))))

;; =============================================================================
;; Public API
;; =============================================================================

(defn start
  "Start the ORC development system. Returns the Integrant system map."
  []
  (ig/init system))

(defn stop
  "Stop the ORC development system."
  [system]
  (ig/halt! system))
