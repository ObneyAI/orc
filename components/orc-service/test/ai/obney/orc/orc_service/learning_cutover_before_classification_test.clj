(ns ai.obney.orc.orc-service.learning-cutover-before-classification-test
  "Classification reasons over what the learning ontology holds, so a tenant whose learning
   history an earlier ORC recorded is cut over before the classifier reads: the classifier sees
   that history, never a half-migrated ontology, even when its outcome writes nothing. Derived
   from LearningOntology.HistoryIsReplayedBeforeTheFirstDecision."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.orc-service.core.todo-processors :as tp]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.logic :as ontology-logic]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.protocol :as store-protocol]
            [ai.obney.grain.event-store-v3.interface.schemas]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]))

(defn- create-context []
  (let [cache-dir (str "/tmp/cutover-classification-" (random-uuid))]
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

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (create-context)] (try ~@body (finally (stop-context ~sym)))))

(defn- record-legacy-claim!
  "A claim an earlier ORC recorded for a tree class, under its earlier event name, before the
   learning ontology existed."
  [ctx target content]
  (store-protocol/append
   (:event-store ctx)
   {:tenant-id (:tenant-id ctx)
    :events [(es/->event {:type :ontology/claim-deltas-recorded
                          :tags #{[:claim-target (ontology-logic/claim-target-uuid :tree-class target)]}
                          :body {:granularity :tree-class :target-identifier target
                                 :deltas [{:operation :add :kind :capability :content content
                                           :episodes [] :from-legacy-corpus true}]
                                 :evidence-event-count 0 :claim-set-version 0
                                 :recorded-at "2026-01-01T00:00:00Z"}})]}))

(defn- node []
  {:id (random-uuid) :name "classified-node" :type :repl-researcher :instruction "reconcile the payments"
   :reads [] :writes [] :rlm {:auto-classify? true}})

(deftest the-classifier-reads-the-history-a-tenant-recorded
  (with-ctx [ctx]
    (let [target (random-uuid) seen (atom ::not-called)]
      (record-legacy-claim! ctx target "Reconciles payments against a bank statement.")
      (with-redefs [ontology/classify-task (fn [c _]
                                             (reset! seen (mapv :content (ontology/get-claims c :tree-class target)))
                                             {:assigned-tree-id nil :confidence 0.0 :top-candidates [] :reasoning "stub"
                                              :outcome :uncertain :was-fresh-mint? false :parent-tree-id nil
                                              :rerank-fallback? true})
                    ontology/classify-behaviors (fn [_ _] {:behaviors [] :outcome :uncertain :rerank-fallback? true})]
        (tp/maybe-auto-classify-and-set-context (node) ctx))
      (is (= ["Reconciles payments against a bank statement."] @seen)
          "the classifier read the claim the tenant's history recorded")
      (is (= {:batches 0} (ontology/cut-over! ctx)) "the tenant was cut over before the classifier read"))))
