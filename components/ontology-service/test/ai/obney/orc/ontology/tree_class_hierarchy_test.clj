(ns ai.obney.orc.ontology.tree-class-hierarchy-test
  "Tests for C-2d-1: foundation slice of the hierarchical tree-class
   taxonomy.

   Covers:
   - Optional :parent-tree-id on the description-body schema
   - Tree-class parents stated in the learning ontology
   - Hand-authored parent links on the 5 benchmark seeds
   - End-to-end seed-all → concept graph state

   Walk-down classifier behavior + consolidator parent-inference live
   in C-2d-2; live verify in C-2d-3."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.ontology.interface :as lib]
            [clojure.string :as str]
            [clojure.test :refer [deftest testing is]]
            [malli.core :as m]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas :as ontology-schemas]
            [ai.obney.grain.schema-util.interface :as schema-util]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.schemas]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]))

;; =============================================================================
;; Test context helpers
;; =============================================================================

(defn- create-context []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/c2d1-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
        tenant-id (random-uuid)
        base-ctx {:event-store event-store
                  :cache cache
                  :tenant-id tenant-id
                  :event-pubsub ps
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  ::cache-dir cache-dir}]
    base-ctx))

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

(deftest description-body-schema-accepts-parent-tree-id
  (testing "description-body validates WITHOUT :parent-tree-id (legacy shape)"
    (let [body {:capabilities ["x"]
                :strengths []
                :weaknesses []
                :representative-uses ["x"]
                :avoid-when ["x"]
                :summary "x"
                :version 1
                :consolidated-from-event-count 1}]
      (is (m/validate ontology-schemas/description-body body)
          "Legacy descriptions without :parent-tree-id remain valid")))

  (testing "description-body validates WITH :parent-tree-id as UUID"
    (let [body {:capabilities ["x"]
                :strengths []
                :weaknesses []
                :representative-uses ["x"]
                :avoid-when ["x"]
                :summary "x"
                :version 1
                :consolidated-from-event-count 1
                :parent-tree-id (random-uuid)}]
      (is (m/validate ontology-schemas/description-body body)
          "UUID :parent-tree-id (e.g., a task-class UUID) is accepted")))

  (testing "description-body validates WITH :parent-tree-id as string fingerprint"
    (let [body {:capabilities ["x"]
                :strengths []
                :weaknesses []
                :representative-uses ["x"]
                :avoid-when ["x"]
                :summary "x"
                :version 1
                :consolidated-from-event-count 1
                :parent-tree-id "seed:tree:ChunkedExtraction"}]
      (is (m/validate ontology-schemas/description-body body)
          "String :parent-tree-id (e.g., a stable pattern fingerprint) is accepted")))

  (testing "description-body REJECTS :parent-tree-id that is neither UUID nor string"
    (let [body {:capabilities ["x"]
                :strengths []
                :weaknesses []
                :representative-uses ["x"]
                :avoid-when ["x"]
                :summary "x"
                :version 1
                :consolidated-from-event-count 1
                :parent-tree-id 42}]
      (is (not (m/validate ontology-schemas/description-body body))
          "Integer :parent-tree-id is rejected (only :uuid or :string)"))))


(deftest benchmark-seeds-carry-parent-tree-id
  (let [_ (require 'ai.obney.orc.ontology.test-support.seed-descriptions)
        seeds-ns (find-ns 'ai.obney.orc.ontology.test-support.seed-descriptions)
        seed (fn [sym] @(ns-resolve seeds-ns sym))
        all-tf (seed 'all-tree-fingerprint-seeds)
        all-nt (seed 'all-node-type-seeds)
        chunked-extraction-uuid (seed 'chunked-extraction-task-class-id)
        parallel-fp (seed 'parallel-independent-fp)
        chunked-fp (seed 'chunked-extraction-fp)
        parent-of (fn [seed-sym]
                    (-> (seed seed-sym) :body :parent-tree-id))]

    (testing "5 benchmark-specific tree-fingerprint seeds carry :parent-tree-id"
      (is (= chunked-extraction-uuid (parent-of 'document-analysis-tree-seed))
          "document-analysis → child of chunked-extraction task-class")
      (is (= chunked-extraction-uuid (parent-of 'risk-analysis-tree-seed))
          "risk-analysis → child of chunked-extraction task-class")
      (is (= chunked-extraction-uuid (parent-of 'legal-issue-detection-tree-seed))
          "legal-issue-detection → child of chunked-extraction task-class")
      (is (= parallel-fp (parent-of 'contract-comparison-tree-seed))
          "contract-comparison → child of parallel-independent pattern")
      (is (= chunked-fp (parent-of 'chunked-extraction-tree-seed))
          "chunked-extraction-tree-seed (benchmark instance) → child of chunked-extraction-pattern"))

    (testing "7 abstract pattern seeds remain top-level (no :parent-tree-id)"
      (doseq [sym '[chunked-extraction-pattern-seed
                    sequential-pipeline-pattern-seed
                    parallel-independent-pattern-seed
                    validation-loop-pattern-seed
                    fallback-recovery-pattern-seed
                    map-reduce-pattern-seed
                    research-then-synthesize-pattern-seed]]
        (is (nil? (parent-of sym))
            (str sym " is an abstract pattern; should have no :parent-tree-id"))))

    (testing "10 node-type seeds remain top-level (no :parent-tree-id)"
      (doseq [sym '[llm-node-type-seed
                    code-node-type-seed
                    map-each-node-type-seed
                    parallel-node-type-seed
                    sequence-node-type-seed
                    fallback-node-type-seed
                    condition-node-type-seed
                    chunk-document-node-type-seed
                    aggregate-node-type-seed
                    final-node-type-seed]]
        (is (nil? (parent-of sym))
            (str sym " is a node-type; :parent-tree-id is a tree-class concept"))))

    (testing "Total seed counts after C-2d-1 + R02 additions"
      (is (= 23 (count all-tf))
          "23 tree-fingerprint seeds (12 C-2d-1 baseline + 11 R02 children)")
      (is (= 10 (count all-nt))
          "Still 10 node-type seeds (unaffected by R02)"))))


(deftest end-to-end-seeding-builds-expected-tree-class-graph
  (testing "After running seed-all!, the learning ontology has the expected tree-class hierarchy: a seeded tree is a tree-fingerprint target whose :parent-tree-id is the single tree class it is an instance of (learning:instanceOf)"
    (require 'ai.obney.orc.ontology.test-support.seed-descriptions)
    (let [seed-fn (ns-resolve (find-ns 'ai.obney.orc.ontology.test-support.seed-descriptions) 'seed-all!)
          chunked-extraction-fp (deref (ns-resolve (find-ns 'ai.obney.orc.ontology.test-support.seed-descriptions) 'chunked-extraction-fp))
          chunked-extraction-task-id (deref (ns-resolve (find-ns 'ai.obney.orc.ontology.test-support.seed-descriptions) 'chunked-extraction-task-class-id))]
      (with-test-ctx [ctx]
        (seed-fn ctx)
        (Thread/sleep 500)
        (let [learning-id learning/learning-ontology-id
              seed-ids (set (map :target-id @(ns-resolve (find-ns 'ai.obney.orc.ontology.test-support.seed-descriptions)
                                                         'all-tree-fingerprint-seeds)))
              seeds (filterv #(and (str/starts-with? (str (:uri %)) "learning-target:tree-fingerprint:")
                                           (contains? seed-ids (logic/learning-target-uri->target-id (:uri %))))
                             (lib/get-concepts ctx {:ontology-id learning-id}))
              parent-edges (into #{} (comp (filter #(= learning/instance-of-property (:predicate %)))
                                           (map (juxt :source-uri :target-uri)))
                                 (lib/get-relationships ctx learning-id))
              with-parent (into #{} (map first) parent-edges)
              seed-uri #(logic/learning-target-uri :tree-fingerprint %)
              class-uri #(logic/learning-target-uri :tree-class %)]

          (is (= 23 (count seeds))
              "23 tree-fingerprint seeds (12 C-2d-1 baseline + 11 R02 children) are learning targets")
          (is (= 16 (count (filter #(contains? with-parent (:uri %)) seeds)))
              "16 seeds are an instance of a parent tree class (5 baseline + 11 R02 children)")
          (is (= 7 (count (remove #(contains? with-parent (:uri %)) seeds)))
              "7 pure-top-level seeds (2 baseline + 5 R02-elevated: SP/VL/FR/MR/RTS)")

          (testing "Specific links materialize as expected"
            (is (contains? parent-edges [(seed-uri chunked-extraction-task-id) (class-uri chunked-extraction-fp)])
                "chunked-extraction-task-id is an instance of the chunked-extraction-fp tree class")))))))
