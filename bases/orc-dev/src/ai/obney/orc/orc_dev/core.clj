(ns ai.obney.orc.orc-dev.core
  "Minimal Integrant system for ORC development.

   No web server, no auth, no external services. Just:
   - Event store (in-memory)
   - LMDB cache
   - Control plane (pull-based todo processors)
   - Periodic task triggers
   - All ORC component registrations
   - The ontology library's derived indexes (`::ontology-indexes`): a store id names one
     event store, and this system's event store is in memory, so every start is a new store.
     It gets a new store id and a directory of its own for the indexes, removed when it
     stops. Configure `:ontology-store-id` (a UUID string) and an index root (the
     `ontology.index.root` system property, or `:ontology-index-root`) only for a durable
     store; a configured root is used and kept.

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
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.mcp-sheet-builder.interface]
            [ai.obney.orc.mcp-sheet-builder.interface.schemas]
            [ai.obney.orc.langfuse.interface]

            [ai.obney.ontology.colbert :as colbert]
            [ai.obney.ontology.index-store :as index-store]

            [integrant.core :as ig]
            [clojure.java.io :as io]
            [config.core :refer [env]]))

;; =============================================================================
;; Integrant System
;; =============================================================================

(def system-tenant-id #uuid "00000000-0000-0000-0000-000000000000")

(defn- configured-ontology-store-id
  "The `:ontology-store-id` of the configuration (a UUID string), or nil."
  []
  (when-let [id (:ontology-store-id env)]
    (java.util.UUID/fromString (str id))))

(defn- configured-ontology-index-root
  "The directory of the ontology library's derived indexes named by the `ontology.index.root`
   system property or `:ontology-index-root` in the configuration, or nil."
  []
  (or (System/getProperty "ontology.index.root")
      (:ontology-index-root env)))

(def default-cache-map-size
  "The size in bytes of the LMDB map the read-model cache reserves when the configuration
   names no `:cache-map-size`: 16 GiB. Grain's own default is 10 MB, a size for a short
   test fixture; a long-lived process outgrows it and every cache write then fails with
   \"Environment mapsize reached\". The reservation is virtual address space: the data
   file stays sparse and costs no disk until entries are written."
  (* 16 1024 1024 1024))

(def system
  {::logger {}

   ::description-encoder {}

   ::ontology-indexes {}

   ::event-store {:logger (ig/ref ::logger)
                  :event-pubsub (ig/ref ::event-pubsub)
                  :conn {:type :in-memory}}

   ::event-pubsub {:type :core-async
                   :topic-fn :event/type}

   ::cache {:storage-dir "storage/cache"
            :db-name "read-model-cache"
            :map-size (:cache-map-size env)}

   ::control-plane {:event-store (ig/ref ::event-store)
                    :cache (ig/ref ::cache)
                    :context (ig/ref ::context)}

   ::periodic-tasks {:context (ig/ref ::context)}

   ::context {:tenant-id system-tenant-id
              :system-tenant-id system-tenant-id
              :event-store (ig/ref ::event-store)
              :cache (ig/ref ::cache)
              :event-pubsub (ig/ref ::event-pubsub)
              :description-encoder (ig/ref ::description-encoder)
              :ontology-indexes (ig/ref ::ontology-indexes)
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
  (kv/start (lmdb/->KV-Store-LMDB {:storage-dir storage-dir
                                   :db-name db-name
                                   :map-size (long (or map-size default-cache-map-size))})))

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

(defn- description-encoder-options
  "The ColBERT encoder's checkpoint location: the `-Dcolbert.model.path` directory when set,
   otherwise ORC's own cache of the default checkpoint, so no new download is needed."
  []
  (if-let [model-dir (System/getProperty "colbert.model.path")]
    {:model-dir model-dir}
    {:cache-dir (io/file (System/getProperty "user.home") ".cache" "orc" "colbert"
                         "answerai-colbert-small-v1")}))

(defn description-encoder
  "The ColBERT companion's encoder, on the checkpoint of `description-encoder-options`. It is
   AutoCloseable and does no IO until first used: close it when its context stops."
  []
  (colbert/encoder (description-encoder-options)))

(defmethod ig/init-key ::description-encoder [_ _]
  (description-encoder))

(defmethod ig/halt-key! ::description-encoder [_ encoder]
  (.close ^java.lang.AutoCloseable encoder))

(defn- delete-tree!
  "Delete `root` and everything under it."
  [^java.io.File root]
  (doseq [^java.io.File f (reverse (file-seq root))]
    (.delete f)))

(defmethod ig/init-key ::ontology-indexes [_ _]
  (let [store-id (or (configured-ontology-store-id) (random-uuid))
        configured-root (configured-ontology-index-root)
        root (if configured-root
               (io/file configured-root)
               (.toFile (java.nio.file.Files/createTempDirectory
                         "orc-dev-ontology-indexes-"
                         (make-array java.nio.file.attribute.FileAttribute 0))))]
    (with-meta {:store-id store-id
                :index-store (index-store/directory-index-store root)
                :root root}
      {::owned-root? (nil? configured-root)})))

(defmethod ig/halt-key! ::ontology-indexes [_ indexes]
  (when (::owned-root? (meta indexes))
    (delete-tree! (:root indexes))))

(defn- with-query-row-override
  "`settings` with the operator's `-Dcolbert.query.max-tokens` as the query rows, when set: the
   override the retired colbert-service honoured, applied to both the description and the
   domain-penalty model."
  [settings]
  (if-let [rows (System/getProperty "colbert.query.max-tokens")]
    (assoc settings :maximum-query-tokens (Long/parseLong rows))
    settings))

(defn ontology-host-context
  "What the ontology library needs of its host, as context keys: the store id, the index store,
   ORC's family, description and claim indexes on the companion's description model, the domain-penalty
   model and the query-length check. `encoder` is the companion's encoder (`description-encoder`),
   `store-id` names the event store the indexes derive from, and `index-store` holds their
   snapshots. One function builds it for orc-dev and for the bench runner."
  [{:keys [encoder store-id index-store]}]
  (let [description-model (colbert/model encoder
                                         (with-query-row-override ontology/description-model-settings))]
    {:ontology/store-id store-id
     :ontology/index-store index-store
     :ontology/indexes {ontology/family-index-id
                        (ontology/family-index-definition description-model)
                        ontology/description-index-id
                        (ontology/description-index-definition description-model)
                        ontology/claim-index-id
                        (ontology/claim-index-definition description-model)}
     :domain-penalty-model (colbert/model encoder
                                          (with-query-row-override
                                            ontology/domain-penalty-model-settings))
     :description-query-truncation (fn [text]
                                     (colbert/query-truncation description-model text))}))

(defmethod ig/init-key ::context [_ {:keys [description-encoder ontology-indexes] :as context}]
  (-> context
      (dissoc :description-encoder :ontology-indexes)
      (merge (ontology-host-context {:encoder description-encoder
                                     :store-id (:store-id ontology-indexes)
                                     :index-store (:index-store ontology-indexes)}))))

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
