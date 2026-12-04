(ns ai.obney.orc.ontology.consolidation-timestamp-trace-test
  "A tree-fingerprint consolidation whose completion event's trace holds
   java.time.OffsetDateTime timestamps, as a live run records it, reaches the
   model with those timestamps rendered as ISO-8601 text."
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]))

(defn- create-context [overrides]
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/cts-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"}))
        base-ctx (merge {:event-store event-store :cache cache :tenant-id (random-uuid)
                         :event-pubsub ps
                         :command-registry (cp/global-command-registry)
                         :query-registry (qp/global-query-registry)
                         ::cache-dir cache-dir}
                        overrides)
        processors (reduce-kv (fn [acc n {:keys [handler-fn topics]}]
                                (assoc acc n (tp/start {:event-pubsub ps :topics topics
                                                        :handler-fn handler-fn :context base-ctx})))
                              {} @tp/processor-registry*)]
    (assoc base-ctx :processors processors)))

(defn- stop-context [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [e (:event-store ctx)] (es/stop e))
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f) (doseq [c (.listFiles f)] (.delete c)) (.delete f)))))

(defmacro ^:private with-ctx [[sym provider reply-fn] & body]
  `(let [provider# (keyword (str "cts-" (random-uuid)))
         _# (llm/register-provider! provider# {:provider :scripted :reply-fn ~reply-fn})
         ~sym (create-context {:llm-provider provider#})
         ~provider provider#]
     (try ~@body (finally (stop-context ~sym)))))

(defn- failures [ctx]
  (into [] (es/read (:event-store ctx) {:types #{:living-description/consolidation-failed}
                                        :tenant-id (:tenant-id ctx)})))

(def ^:private body-reply
  {:capabilities ["c"] :strengths [] :weaknesses []
   :representative-uses ["u"] :avoid-when ["a"] :summary "scripted summary"})

(deftest a-tree-fingerprint-whose-trace-holds-timestamps-reaches-the-model
  (let [stamp (java.time.OffsetDateTime/parse "2026-11-30T10:15:30.123+01:00")]
    (with-ctx [ctx provider (fn [_] {:operations []})]
      (let [r (cp/process-command
                (assoc ctx :command
                       {:command/name :sheet/record-rlm-tree-execution-completion
                        :command/id (random-uuid) :command/timestamp (time/now)
                        :sheet-id (random-uuid) :tick-id (random-uuid)
                        :trajectory [{:type :node-started :timestamp stamp
                                      :trace {:timestamp stamp}}]
                        :total-usage {:total-tokens 18 :by-node {}}
                        :status :success :duration-ms 5 :tree-fingerprint "fp-ts"
                        :generated-tree [:sequence] :generated-tree-source "[:sequence]"}))]
        (is (not (:cognitect.anomalies/category r)) "the completion was recorded"))
      (processors/consolidate! ctx :tree-fingerprint "fp-ts")
      (is (empty? (failures ctx)) "the reflection did not fail before the model answered")
      (is (seq (llm/scripted-provider-requests provider)) "the reflection reached the model")
      (is (str/includes? (apply str (map pr-str (llm/scripted-provider-requests provider)))
                         "2026-11-30T10:15:30.123+01:00")
          "the timestamp reached the model as ISO-8601 text"))))
