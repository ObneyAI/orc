(ns ai.obney.orc.ontology.test-helpers
  "Test helpers for ontology component.

   Provides:
   - In-memory event store test context
   - Command execution helpers
   - Test data factories
   - Event assertion helpers"
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands :as commands]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp])
  (:import [java.io File]))

;; =============================================================================
;; Test Context Management
;; =============================================================================

(defn- delete-dir-recursively
  "Delete a directory and all its contents."
  [^String path]
  (let [f (File. path)]
    (when (.exists f)
      (when (.isDirectory f)
        (doseq [child (.listFiles f)]
          (delete-dir-recursively (.getPath child))))
      (.delete f))))

(defn create-test-context
  "Create a fresh test context with in-memory event store and LMDB cache."
  []
  (rmp/l1-clear!)
  (let [dir (str "/tmp/ontology-test-" (random-uuid))
        event-store (es/start {:conn {:type :in-memory}
                               :event-pubsub nil
                               :logger nil})
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir dir :db-name "test" :map-size (* 8 1024 1024 1024)}))]
    {:event-store event-store
     :cache cache
     :tenant-id #uuid "00000000-0000-0000-0000-000000000000"
     ::cache-dir dir}))

(defn stop-context
  "Stop the test context and clean up resources."
  [ctx]
  (rmp/l1-clear!)
  (when-let [cache (:cache ctx)]
    (kv/stop cache))
  (when-let [event-store (:event-store ctx)]
    (es/stop event-store))
  (when-let [dir (::cache-dir ctx)]
    (delete-dir-recursively dir)))

(defmacro with-test-context
  "Execute body with a fresh test context, cleaning up afterward."
  [[ctx-sym] & body]
  `(let [~ctx-sym (create-test-context)]
     (try
       ~@body
       (finally
         (stop-context ~ctx-sym)))))

;; =============================================================================
;; Event Helpers
;; =============================================================================

(defn apply-events!
  "Apply events from a command result to the event store."
  [ctx result]
  (when-let [events (seq (:command-result/events result))]
    (es/append (:event-store ctx) {:events (vec events) :tenant-id (:tenant-id ctx)}))
  result)

(defn run-and-apply!
  "Run a command and apply its events to the event store.
   Returns the command result."
  [ctx command-fn & args]
  (let [result (apply command-fn (cons ctx args))]
    (apply-events! ctx result)
    result))

(defn get-result-events
  "Get events from a command result."
  [result]
  (:command-result/events result))

(defn event-of-type?
  "Check if result contains an event of the given type."
  [result event-type]
  (some #(= event-type (:event/type %))
        (get-result-events result)))

(defn get-event-by-type
  "Get the first event of a given type from result."
  [result event-type]
  (first (filter #(= event-type (:event/type %))
                 (get-result-events result))))

;; =============================================================================
;; Test Data Factories
;; =============================================================================

(defn make-concept-data
  "Create concept data for testing."
  [& {:keys [ontology-id uri label description scope broader indicators]
      :or {ontology-id (random-uuid)
           scope :custom
           broader []
           indicators []}}]
  {:ontology-id ontology-id
   :uri uri
   :label label
   :description description
   :scope scope
   :broader broader
   :indicators indicators})

(defn make-evaluation-data
  "Create evaluation data for testing classification."
  [& {:keys [score dimensions]
      :or {score 0.5
           dimensions [{:name "Grounding" :score 0.3
                        :feedback "Output contained hallucinated claims"}
                       {:name "Instruction Following" :score 0.9
                        :feedback "Good"}]}}]
  {:score score
   :dimensions dimensions})

;; =============================================================================
;; Read Model Helpers
;; =============================================================================

(defn get-concept-count
  "Get the number of concepts in the event store."
  [ctx]
  (count (logic/get-concept-map ctx)))
