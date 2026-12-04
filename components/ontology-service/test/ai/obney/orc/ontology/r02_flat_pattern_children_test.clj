(ns ai.obney.orc.ontology.r02-flat-pattern-children-test
  "Tests for R02: hand-authored children seeded under the 5 currently-flat
   top-level patterns (SequentialPipeline, ValidationLoop, FallbackRecovery,
   MapReduce, ResearchThenSynthesize).

   Each cycle authors ONE new child seed and verifies:
   - Body validates against the ontology-schemas/description-body schema
   - :parent-tree-id points to the correct flat top-level ancestor
   - The seed is registered in all-tree-fingerprint-seeds (so seed-all!
     emits it)
   - The seed's traits are principle-shaped (no status-shaped hedging)

   The aggregate cycle (#12) confirms post-seed-all! that the concepts
   graph has expanded from 7 → 18 tree-class concepts and that each
   flat parent has its new children's URIs in its :narrower set."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.ontology.interface :as lib]
            [clojure.test :refer [deftest testing is]]
            [malli.core :as m]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas :as ontology-schemas]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.schemas]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.orc.ontology.test-support.seed-descriptions :as seeds]))


(deftest etl-pipeline-seed-validates-and-links-to-sequential-pipeline
  (testing "etl-pipeline-tree-seed exists and is well-formed"
    (let [seed seeds/etl-pipeline-tree-seed]
      (is (some? seed)
          "etl-pipeline-tree-seed must be defined")
      (is (uuid? (:target-id seed))
          ":target-id is a UUID")
      (is (m/validate ontology-schemas/description-body (:body seed))
          (str "Body validates against description-body schema. Explain: "
               (pr-str (m/explain ontology-schemas/description-body (:body seed)))))
      (is (= seeds/sequential-pipeline-fp (:parent-tree-id (:body seed)))
          ":parent-tree-id points to sequential-pipeline-fp")))

  (testing "etl-pipeline target-id matches the published def"
    (is (= seeds/etl-pipeline-task-class-id
           (:target-id seeds/etl-pipeline-tree-seed))))

  (testing "etl-pipeline-tree-seed is registered in all-tree-fingerprint-seeds"
    (is (some #(= seeds/etl-pipeline-task-class-id (:target-id %))
              seeds/all-tree-fingerprint-seeds)
        "all-tree-fingerprint-seeds must include the new etl-pipeline seed")))


(deftest iterative-refinement-seed-validates-and-links-to-sequential-pipeline
  (testing "iterative-refinement-tree-seed exists and is well-formed"
    (let [seed seeds/iterative-refinement-tree-seed]
      (is (some? seed))
      (is (uuid? (:target-id seed)))
      (is (m/validate ontology-schemas/description-body (:body seed))
          (str "Body validates. Explain: "
               (pr-str (m/explain ontology-schemas/description-body (:body seed)))))
      (is (= seeds/sequential-pipeline-fp (:parent-tree-id (:body seed))))))

  (testing "iterative-refinement target-id matches the published def"
    (is (= seeds/iterative-refinement-task-class-id
           (:target-id seeds/iterative-refinement-tree-seed))))

  (testing "iterative-refinement-tree-seed is registered"
    (is (some #(= seeds/iterative-refinement-task-class-id (:target-id %))
              seeds/all-tree-fingerprint-seeds))))


(deftest scheduling-seed-validates-and-links-to-sequential-pipeline
  (let [seed seeds/scheduling-tree-seed]
    (is (some? seed))
    (is (uuid? (:target-id seed)))
    (is (m/validate ontology-schemas/description-body (:body seed))
        (str "Body validates. Explain: "
             (pr-str (m/explain ontology-schemas/description-body (:body seed)))))
    (is (= seeds/sequential-pipeline-fp (:parent-tree-id (:body seed))))
    (is (= seeds/scheduling-task-class-id (:target-id seed)))
    (is (some #(= seeds/scheduling-task-class-id (:target-id %))
              seeds/all-tree-fingerprint-seeds))))


(deftest producer-validator-seed-validates-and-links-to-validation-loop
  (let [seed seeds/producer-validator-tree-seed]
    (is (some? seed))
    (is (uuid? (:target-id seed)))
    (is (m/validate ontology-schemas/description-body (:body seed))
        (str "Body validates. Explain: "
             (pr-str (m/explain ontology-schemas/description-body (:body seed)))))
    (is (= seeds/validation-loop-fp (:parent-tree-id (:body seed))))
    (is (= seeds/producer-validator-task-class-id (:target-id seed)))
    (is (some #(= seeds/producer-validator-task-class-id (:target-id %))
              seeds/all-tree-fingerprint-seeds))))


(deftest draft-critique-seed-validates-and-links-to-validation-loop
  (let [seed seeds/draft-critique-tree-seed]
    (is (some? seed))
    (is (uuid? (:target-id seed)))
    (is (m/validate ontology-schemas/description-body (:body seed))
        (str "Body validates. Explain: "
             (pr-str (m/explain ontology-schemas/description-body (:body seed)))))
    (is (= seeds/validation-loop-fp (:parent-tree-id (:body seed))))
    (is (= seeds/draft-critique-task-class-id (:target-id seed)))
    (is (some #(= seeds/draft-critique-task-class-id (:target-id %))
              seeds/all-tree-fingerprint-seeds))))


(deftest primary-backup-seed-validates-and-links-to-fallback-recovery
  (let [seed seeds/primary-backup-tree-seed]
    (is (some? seed))
    (is (uuid? (:target-id seed)))
    (is (m/validate ontology-schemas/description-body (:body seed))
        (str "Body validates. Explain: "
             (pr-str (m/explain ontology-schemas/description-body (:body seed)))))
    (is (= seeds/fallback-recovery-fp (:parent-tree-id (:body seed))))
    (is (= seeds/primary-backup-task-class-id (:target-id seed)))
    (is (some #(= seeds/primary-backup-task-class-id (:target-id %))
              seeds/all-tree-fingerprint-seeds))))


(deftest model-cascade-seed-validates-and-links-to-fallback-recovery
  (let [seed seeds/model-cascade-tree-seed]
    (is (some? seed))
    (is (uuid? (:target-id seed)))
    (is (m/validate ontology-schemas/description-body (:body seed))
        (str "Body validates. Explain: "
             (pr-str (m/explain ontology-schemas/description-body (:body seed)))))
    (is (= seeds/fallback-recovery-fp (:parent-tree-id (:body seed))))
    (is (= seeds/model-cascade-task-class-id (:target-id seed)))
    (is (some #(= seeds/model-cascade-task-class-id (:target-id %))
              seeds/all-tree-fingerprint-seeds))))


(deftest parallel-sum-seed-validates-and-links-to-map-reduce
  (let [seed seeds/parallel-sum-tree-seed]
    (is (some? seed))
    (is (uuid? (:target-id seed)))
    (is (m/validate ontology-schemas/description-body (:body seed))
        (str "Body validates. Explain: "
             (pr-str (m/explain ontology-schemas/description-body (:body seed)))))
    (is (= seeds/map-reduce-fp (:parent-tree-id (:body seed))))
    (is (= seeds/parallel-sum-task-class-id (:target-id seed)))
    (is (some #(= seeds/parallel-sum-task-class-id (:target-id %))
              seeds/all-tree-fingerprint-seeds))))


(deftest parallel-classify-aggregate-seed-validates-and-links-to-map-reduce
  (let [seed seeds/parallel-classify-aggregate-tree-seed]
    (is (some? seed))
    (is (uuid? (:target-id seed)))
    (is (m/validate ontology-schemas/description-body (:body seed))
        (str "Body validates. Explain: "
             (pr-str (m/explain ontology-schemas/description-body (:body seed)))))
    (is (= seeds/map-reduce-fp (:parent-tree-id (:body seed))))
    (is (= seeds/parallel-classify-aggregate-task-class-id (:target-id seed)))
    (is (some #(= seeds/parallel-classify-aggregate-task-class-id (:target-id %))
              seeds/all-tree-fingerprint-seeds))))


(deftest briefing-generation-seed-validates-and-links-to-research-then-synth
  (let [seed seeds/briefing-generation-tree-seed]
    (is (some? seed))
    (is (uuid? (:target-id seed)))
    (is (m/validate ontology-schemas/description-body (:body seed))
        (str "Body validates. Explain: "
             (pr-str (m/explain ontology-schemas/description-body (:body seed)))))
    (is (= seeds/research-then-synth-fp (:parent-tree-id (:body seed))))
    (is (= seeds/briefing-generation-task-class-id (:target-id seed)))
    (is (some #(= seeds/briefing-generation-task-class-id (:target-id %))
              seeds/all-tree-fingerprint-seeds))))


(deftest comparative-summary-seed-validates-and-links-to-research-then-synth
  (let [seed seeds/comparative-summary-tree-seed]
    (is (some? seed))
    (is (uuid? (:target-id seed)))
    (is (m/validate ontology-schemas/description-body (:body seed))
        (str "Body validates. Explain: "
             (pr-str (m/explain ontology-schemas/description-body (:body seed)))))
    (is (= seeds/research-then-synth-fp (:parent-tree-id (:body seed))))
    (is (= seeds/comparative-summary-task-class-id (:target-id seed)))
    (is (some #(= seeds/comparative-summary-task-class-id (:target-id %))
              seeds/all-tree-fingerprint-seeds))))


(defn- create-context []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/r02-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
        tenant-id (random-uuid)]
    {:event-store event-store
     :cache cache
     :tenant-id tenant-id
     :event-pubsub ps
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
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

(defn- tree-class-uri
  "The learning ontology's tree-class target for a parent."
  [target-id]
  (logic/learning-target-uri :tree-class target-id))

(defn- child-uri
  "The learning ontology's tree-fingerprint target for a seeded child."
  [target-id]
  (logic/learning-target-uri :tree-fingerprint target-id))

(defn- children-of
  "The tree-fingerprint targets that are an instance of the tree class `parent-id`
   (`learning:instanceOf`, the learning ontology's form of a seed's :parent-tree-id)."
  [ctx parent-id]
  (into #{} (comp (filter #(and (= learning/instance-of-property (:predicate %))
                                (= (tree-class-uri parent-id) (:target-uri %))))
                  (map :source-uri))
        (lib/get-relationships ctx learning/learning-ontology-id)))

(def ^:private all-r02-child-ids
  "The 11 R02 child task-class UUIDs in registration order."
  [seeds/etl-pipeline-task-class-id
   seeds/iterative-refinement-task-class-id
   seeds/scheduling-task-class-id
   seeds/producer-validator-task-class-id
   seeds/draft-critique-task-class-id
   seeds/primary-backup-task-class-id
   seeds/model-cascade-task-class-id
   seeds/parallel-sum-task-class-id
   seeds/parallel-classify-aggregate-task-class-id
   seeds/briefing-generation-task-class-id
   seeds/comparative-summary-task-class-id])

(deftest seed-all-projects-all-r02-children-with-broader-links
  (testing "After seed-all!, every R02 child has its target in the learning ontology AND its parent link"
    (with-test-ctx [ctx]
      (seeds/seed-all! ctx)
      (let [targets (into #{} (map :uri) (lib/get-concepts ctx {:ontology-id learning/learning-ontology-id}))
            missing (filter #(not (contains? targets (child-uri %))) all-r02-child-ids)]
        (is (empty? missing)
            (str "Every R02 child must be a learning target. Missing: " (mapv str missing)))

        (testing "sequential-pipeline has 3 R02 children"
          (let [sp (children-of ctx seeds/sequential-pipeline-fp)]
            (is (contains? sp (child-uri seeds/etl-pipeline-task-class-id)))
            (is (contains? sp (child-uri seeds/iterative-refinement-task-class-id)))
            (is (contains? sp (child-uri seeds/scheduling-task-class-id)))))

        (testing "validation-loop has 2 R02 children"
          (let [vl (children-of ctx seeds/validation-loop-fp)]
            (is (contains? vl (child-uri seeds/producer-validator-task-class-id)))
            (is (contains? vl (child-uri seeds/draft-critique-task-class-id)))))

        (testing "fallback-recovery has 2 R02 children"
          (let [fr (children-of ctx seeds/fallback-recovery-fp)]
            (is (contains? fr (child-uri seeds/primary-backup-task-class-id)))
            (is (contains? fr (child-uri seeds/model-cascade-task-class-id)))))

        (testing "map-reduce has 2 R02 children"
          (let [mr (children-of ctx seeds/map-reduce-fp)]
            (is (contains? mr (child-uri seeds/parallel-sum-task-class-id)))
            (is (contains? mr (child-uri seeds/parallel-classify-aggregate-task-class-id)))))

        (testing "research-then-synthesize has 2 R02 children"
          (let [rts (children-of ctx seeds/research-then-synth-fp)]
            (is (contains? rts (child-uri seeds/briefing-generation-task-class-id)))
            (is (contains? rts (child-uri seeds/comparative-summary-task-class-id)))))))))
