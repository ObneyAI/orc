(ns ai.obney.orc.orc-service.q6-wedge-walk-down-stopped-test
  "Q6: a walk-down stopped by a reranker failure reaches the classified event
   through the executor's real wedge, maybe-auto-classify-and-set-context.
   The assertion reads the event store back."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.core.todo-processors :as tp]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.schemas]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]))

(defn- create-context []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/q6-wedge-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
        tenant-id (random-uuid)]
    {:event-store event-store
     :cache cache
     :tenant-id tenant-id
     :event-pubsub ps
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     :sheet-id (random-uuid)
     :tick-id (random-uuid)
     ::cache-dir cache-dir}))

(defn- stop-context [ctx]
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [es (:event-store ctx)] (es/stop es))
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f)
        (doseq [c (.listFiles f)] (.delete c))
        (.delete f)))))

(defmacro with-test-ctx [[sym] & body]
  `(let [~sym (create-context)]
     (try ~@body (finally (stop-context ~sym)))))

(defn- task-classified-events [ctx]
  (into [] (es/read (:event-store ctx)
                    {:tenant-id (:tenant-id ctx)
                     :types #{:classification/task-classified}})))

(defn- node []
  {:id (random-uuid)
   :name "test-node"
   :type :repl-researcher
   :instruction "do the thing"
   :reads [] :writes []
   :rlm {:auto-classify? true}})


(deftest wedge-carries-the-walk-down-stop-onto-the-classified-event
  (with-test-ctx [ctx]
    (let [assigned (random-uuid)
          stop {:at assigned :failure {:reason :timeout}}
          structural {:assigned-tree-id assigned
                      :confidence 0.8
                      :top-candidates []
                      :reasoning "Walk-down stopped at the matched class."
                      :outcome :matched
                      :assigned-via :walk-down
                      :was-fresh-mint? false
                      :parent-tree-id nil
                      :rerank-fallback? false
                      :walk-down-stopped stop}
          behavioral {:behaviors [] :outcome :matched :rerank-fallback? false}]
      (with-redefs [ontology/classify-task (fn [_ _] structural)
                    ontology/classify-behaviors (fn [_ _] behavioral)]
        (tp/maybe-auto-classify-and-set-context (node) ctx)
        (let [events (task-classified-events ctx)]
          (is (= 1 (count events)))
          (is (= assigned (:assigned-tree-id (first events))))
          (is (= stop (:walk-down-stopped (first events)))))))))
