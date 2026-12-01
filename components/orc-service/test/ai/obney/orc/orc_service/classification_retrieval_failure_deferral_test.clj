(ns ai.obney.orc.orc-service.classification-retrieval-failure-deferral-test
  "A researcher whose classification deferred because description search failed records the
   deferral with the retrieval-failure fallback source, naming the failed signal and its cause,
   and runs on unclassified. Derived from DeferralIsVisible."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.orc-service.core.todo-processors :as tp]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.schemas]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]))

(defn- create-context []
  (let [cache-dir (str "/tmp/classification-retrieval-failure-" (random-uuid))]
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     :sheet-id (random-uuid)
     :tick-id (random-uuid)
     ::cache-dir cache-dir}))

(defn- stop-context [ctx]
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx))
  (doseq [f (reverse (file-seq (java.io.File. ^String (::cache-dir ctx))))] (.delete ^java.io.File f)))

(defn- node []
  {:id (random-uuid) :name "classified-node" :type :repl-researcher :instruction "reconcile the payments"
   :reads [] :writes [] :rlm {:auto-classify? true}})

(def ^:private failure {:signal :late-interaction :message "Signal late-interaction failed: the query encoder is down"})

(deftest a-failed-retrieval-is-recorded-as-a-retrieval-failure-deferral
  (let [ctx (create-context)]
    (try
      (with-redefs [ontology/classify-task (fn [_ _] {:assigned-tree-id nil :confidence 0.0 :top-candidates [] :ranked-candidates []
                                                      :reasoning "Description search failed." :outcome :uncertain
                                                      :was-fresh-mint? false :parent-tree-id nil :retrieval-failure failure})
                    ontology/classify-behaviors (fn [_ _] {:behaviors [] :outcome :uncertain :retrieval-failure failure})]
        (let [classified (tp/maybe-auto-classify-and-set-context (node) ctx)
              deferrals (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)
                                                              :types #{:classification/task-classification-deferred}}))
              assignments (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)
                                                                :types #{:classification/task-classified}}))]
          (is (map? classified) "the researcher runs on")
          (is (= 1 (count deferrals)) "one deferral is recorded")
          (is (= :retrieval-failure (:fallback-source (first deferrals))))
          (is (re-find #"late-interaction" (:reasoning (first deferrals))) "the deferral names the failed signal")
          (is (re-find #"query encoder is down" (:reasoning (first deferrals))) "and its cause")
          (is (not-any? :was-fresh-mint? assignments) "nothing is minted")))
      (finally (stop-context ctx)))))
