(ns ai.obney.orc.ontology.r05a-behavioral-subtree-foundation-test
  "R05a — Foundation slice of C-2e (behavioral subtree layer).

   Covers:
   - Optional :scope, :composes-into, :parent-behavior on description-body
   - :behavioral-subtree value on the ontology-scope enum
   - Optional :behavioral-subtrees on :classification/task-classified + :classification/assign-task-class
   - Reactive processor projects behavioral-subtree concepts +
     behavior:composes-into edges into :ontology/concepts
   - 11 hand-authored top-level behavioral-subtree seeds with the audit
     table's cross-references to R02 children
   - Every abstract structural pattern is referenced by at least one
     behavioral seed's :composes-into
   - End-to-end: seed-all! + sync processor → concepts graph contains
     the post-R02 tree-class baseline (UNCHANGED) PLUS 11 behavioral-subtree
     concepts PLUS the expected behavior:composes-into edges

   R02 stays UNCHANGED — no R02 seeds deprecated, no R02 tests modified."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.test-support.seed-descriptions]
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


(defn- create-context []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/r05a-test-" (random-uuid))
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

(defn- base-body []
  {:capabilities ["x"]
   :strengths []
   :weaknesses []
   :representative-uses ["x"]
   :avoid-when ["x"]
   :summary "x"
   :version 1
   :consolidated-from-event-count 1})


(deftest description-body-schema-accepts-scope
  (testing "description-body validates WITHOUT :scope (legacy shape)"
    (is (m/validate ontology-schemas/description-body (base-body))
        "Legacy descriptions without :scope remain valid"))

  (testing "description-body validates WITH :scope :behavioral-subtree"
    (is (m/validate ontology-schemas/description-body
                    (assoc (base-body) :scope :behavioral-subtree))
        ":scope :behavioral-subtree is accepted"))

  (testing "description-body validates WITH :scope :tree-class"
    (is (m/validate ontology-schemas/description-body
                    (assoc (base-body) :scope :tree-class))
        ":scope :tree-class remains accepted (existing scope)"))

  (testing "description-body REJECTS :scope with a non-enum value"
    (is (not (m/validate ontology-schemas/description-body
                         (assoc (base-body) :scope :invalid-scope)))
        "Non-enum :scope values are rejected")))


(deftest description-body-schema-accepts-composes-into-and-parent-behavior
  (testing "description-body validates with :composes-into vector of UUIDs"
    (is (m/validate ontology-schemas/description-body
                    (assoc (base-body) :composes-into [(random-uuid) (random-uuid)]))
        "Vector of UUIDs is accepted in :composes-into"))

  (testing "description-body validates with :composes-into vector of strings"
    (is (m/validate ontology-schemas/description-body
                    (assoc (base-body) :composes-into ["seed:tree:ChunkedExtraction"]))
        "Vector of string fingerprints is accepted in :composes-into"))

  (testing "description-body validates with :composes-into mixing UUIDs and strings"
    (is (m/validate ontology-schemas/description-body
                    (assoc (base-body) :composes-into [(random-uuid) "seed:tree:X"]))
        "Mixed UUID + string :composes-into is accepted"))

  (testing "description-body validates with :parent-behavior as UUID"
    (is (m/validate ontology-schemas/description-body
                    (assoc (base-body) :parent-behavior (random-uuid)))
        ":parent-behavior as UUID is accepted"))

  (testing "description-body validates with :parent-behavior as string"
    (is (m/validate ontology-schemas/description-body
                    (assoc (base-body) :parent-behavior "seed:behavior:analysis"))
        ":parent-behavior as string is accepted"))

  (testing "description-body REJECTS :parent-behavior of wrong type"
    (is (not (m/validate ontology-schemas/description-body
                         (assoc (base-body) :parent-behavior 42)))
        "Integer :parent-behavior is rejected")))


(deftest ontology-scope-enum-accepts-behavioral-subtree
  (testing ":behavioral-subtree is a valid ontology-scope value"
    (is (m/validate ontology-schemas/ontology-scope :behavioral-subtree)
        ":behavioral-subtree is accepted by the ontology-scope enum"))

  (testing "Existing scope values remain valid"
    (doseq [scope [:failure :success :problem :node-type :custom :tree-class]]
      (is (m/validate ontology-schemas/ontology-scope scope)
          (str scope " remains a valid ontology-scope value")))))


(defn- valid-task-classified-body []
  {:source-sheet-id (random-uuid)
   :source-tick-id (random-uuid)
   :source-node-id (random-uuid)
   :assigned-tree-id (random-uuid)
   :confidence 0.9
   :top-candidates []
   :reasoning "x"
   :classified-at "2026-05-28T00:00:00Z"
   :was-fresh-mint? false})

(defn- valid-assign-task-class-body []
  {:source-sheet-id (random-uuid)
   :source-tick-id (random-uuid)
   :source-node-id (random-uuid)
   :assigned-tree-id (random-uuid)
   :confidence 0.9
   :top-candidates []
   :reasoning "x"
   :was-fresh-mint? false})

(deftest task-classified-event-body-accepts-behavioral-subtrees
  (let [event-schema (get @schema-util/registry* :classification/task-classified)
        cmd-schema (get @schema-util/registry* :classification/assign-task-class)]

    (testing ":classification/task-classified validates WITHOUT :behavioral-subtrees (legacy)"
      (is (m/validate event-schema (valid-task-classified-body))
          "Legacy task-classified events without :behavioral-subtrees remain valid"))

    (testing ":classification/task-classified validates WITH :behavioral-subtrees"
      (is (m/validate event-schema
                      (assoc (valid-task-classified-body)
                             :behavioral-subtrees
                             [{:behavior-id (random-uuid) :confidence 0.85}]))
          ":behavioral-subtrees vector of maps is accepted"))

    (testing ":classification/assign-task-class validates WITHOUT :behavioral-subtrees"
      (is (m/validate cmd-schema (valid-assign-task-class-body))
          "Legacy command without :behavioral-subtrees remains valid"))

    (testing ":classification/assign-task-class validates WITH :behavioral-subtrees"
      (is (m/validate cmd-schema
                      (assoc (valid-assign-task-class-body)
                             :behavioral-subtrees
                             [{:behavior-id (random-uuid) :confidence 0.85}]))
          ":behavioral-subtrees forwarded through command body is accepted"))))


(defn- emit-behavioral-subtree-description!
  "Dispatch :living-description/record-tree-description with a description body
   carrying :scope :behavioral-subtree. The defcommand wraps it; the
   event lands; we then drive the R05a processor over it."
  [ctx target-id {:keys [parent-behavior composes-into]}]
  (cp/process-command
    (assoc ctx :command
           {:command/name :living-description/record-tree-description
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :target-id target-id
            :body (cond-> {:capabilities ["x"]
                           :strengths []
                           :weaknesses []
                           :representative-uses ["x"]
                           :avoid-when ["x"]
                           :summary "x"
                           :version 1
                           :consolidated-from-event-count 1
                           :scope :behavioral-subtree}
                    parent-behavior (assoc :parent-behavior parent-behavior)
                    composes-into (assoc :composes-into composes-into))})))

(defn- behavioral-subtree-uri
  "A behavior's target in the learning ontology (granularity :tree-fingerprint)."
  [target-id]
  (logic/learning-target-uri :tree-fingerprint target-id))

(defn- tree-class-uri
  "A structural shell's target in the learning ontology."
  [target-id]
  (logic/learning-target-uri :tree-class target-id))

(def ^:private behavior-class (:behavioral-subtree learning/learning-target-classes))

(defn- concept-of [ctx uri]
  (lib/get-concept-by-uri ctx learning/learning-ontology-id uri))

(defn- edges
  "Every stated link of the learning ontology as [source predicate target]."
  [ctx]
  (into #{} (map (juxt :source-uri :predicate :target-uri))
        (lib/get-relationships ctx learning/learning-ontology-id)))


(deftest recording-creates-behavioral-subtree-target
  (with-test-ctx [ctx]
    (let [behavior-id (random-uuid)
          _ (emit-behavioral-subtree-description! ctx behavior-id {})
          uri (behavioral-subtree-uri behavior-id)]
      (testing "a target exists at the behavior's learning URI"
        (is (some? (concept-of ctx uri))
            (str "Expected a learning target at URI " uri)))
      (testing "the target is a BehavioralSubtree, not a plain tree class"
        (is (= behavior-class (:entity-type (concept-of ctx uri))))
        (is (nil? (concept-of ctx (tree-class-uri behavior-id)))
            "the behavior is not a tree-class target")))))


(deftest recording-emits-composes-into-edges
  (with-test-ctx [ctx]
    (let [behavior-id (random-uuid)
          shell-id-1 (random-uuid)
          shell-id-2 (random-uuid)
          _ (emit-behavioral-subtree-description!
              ctx behavior-id
              {:composes-into [shell-id-1 shell-id-2]})
          behavior-uri (behavioral-subtree-uri behavior-id)
          shell-uri-1 (tree-class-uri shell-id-1)
          shell-uri-2 (tree-class-uri shell-id-2)
          composes #(contains? (edges ctx) [%1 learning/composes-into-property %2])]
      (testing "composesInto link to first shell exists"
        (is (composes behavior-uri shell-uri-1)
            "Expected a composesInto link to the first structural shell"))
      (testing "composesInto link to second shell exists"
        (is (composes behavior-uri shell-uri-2)
            "Expected a composesInto link to the second structural shell"))
      (testing "shell's composedOf reverse link contains the behavior"
        (is (contains? (edges ctx) [shell-uri-1 learning/composed-of-property behavior-uri])
            "Expected reverse link from shell back to behavior (for R05b traversal)"))
      (testing "string fingerprint shells also accepted"
        (let [behavior-id-2 (random-uuid)
              shell-str "seed:tree:ChunkedExtraction"]
          (emit-behavioral-subtree-description!
            ctx behavior-id-2
            {:composes-into [shell-str]})
          (is (composes (behavioral-subtree-uri behavior-id-2) (tree-class-uri shell-str))
              "Expected composesInto link to string-fingerprint shell"))))))


(deftest recording-emits-skos-broader-to-parent-behavior
  (with-test-ctx [ctx]
    (let [parent-id (random-uuid)
          child-id (random-uuid)]
      (emit-behavioral-subtree-description! ctx parent-id {})
      (emit-behavioral-subtree-description! ctx child-id
                                            {:parent-behavior parent-id})
      (let [parent-uri (behavioral-subtree-uri parent-id)
            child-uri (behavioral-subtree-uri child-id)]
        (testing "child's broader link points at the parent's URI"
          (is (contains? (edges ctx) [child-uri "skos:broader" parent-uri])
              "Expected SKOS broader link from child to parent"))
        (testing "top-level (no parent-behavior) gets created but no broader link"
          (is (some? (concept-of ctx parent-uri))
              "Top-level parent target exists")
          (is (not-any? #(= parent-uri (first %)) (filter #(= "skos:broader" (second %)) (edges ctx)))
              "Top-level parent has no broader link"))))))


(deftest behavioral-description-does-not-leak-into-the-tree-class-granularity
  (with-test-ctx [ctx]
    (let [behavior-id (random-uuid)
          shell-id (random-uuid)
          _ (emit-behavioral-subtree-description!
              ctx behavior-id
              {:composes-into [shell-id]})]
      (testing "a behavioral description is not a tree-class target of its own id"
        (is (nil? (concept-of ctx (tree-class-uri behavior-id)))
            "Behavioral-subtree event must not leak into the tree-class granularity"))
      (testing "it is a behavior target"
        (is (some? (concept-of ctx (behavioral-subtree-uri behavior-id))))))))


(deftest behavioral-seeds-present-and-well-formed
  (require 'ai.obney.orc.ontology.test-support.seed-descriptions)
  (let [seeds-ns (find-ns 'ai.obney.orc.ontology.test-support.seed-descriptions)
        seed (fn [sym] @(ns-resolve seeds-ns sym))
        all-bh (seed 'all-behavioral-subtree-seeds)
        principle-shaped? (ns-resolve seeds-ns 'principle-shaped?)
        description-body-well-formed? (ns-resolve seeds-ns 'description-body-well-formed?)]

    (testing "all-behavioral-subtree-seeds registry has exactly 12 entries (R05a's 11 + R07 Investigation)"
      (is (= 12 (count all-bh))
          "11 R05a competencies + 1 R07 Investigation seed"))

    (testing "each seed has stable :target-id via stable-uuid-from"
      (doseq [s all-bh]
        (is (uuid? (:target-id s)) "Each behavioral seed's :target-id is a UUID")))

    (testing "each seed body is well-formed + every strength/weakness is principle-shaped"
      (doseq [s all-bh]
        (let [body (:body s)]
          (is (description-body-well-formed? body)
              (str "Body well-formed for " (:target-id s)))
          (is (every? principle-shaped? (:strengths body))
              (str "Every strength is principle-shaped for " (:target-id s)))
          (is (every? principle-shaped? (:weaknesses body))
              (str "Every weakness is principle-shaped for " (:target-id s))))))

    (testing "each seed body declares :scope :behavioral-subtree"
      (doseq [s all-bh]
        (is (= :behavioral-subtree (get-in s [:body :scope]))
            (str (:target-id s) " carries :scope :behavioral-subtree"))))

    (testing "each seed body has nil/absent :parent-behavior (top-level bootstrap)"
      (doseq [s all-bh]
        (is (nil? (get-in s [:body :parent-behavior]))
            (str (:target-id s) " is top-level: :parent-behavior nil/absent"))))

    (testing "each seed body has non-empty :composes-into"
      (doseq [s all-bh]
        (is (seq (get-in s [:body :composes-into]))
            (str (:target-id s) " declares at least one structural shell"))))))


(deftest cross-reference-audit-table
  (require 'ai.obney.orc.ontology.test-support.seed-descriptions)
  (let [seeds-ns (find-ns 'ai.obney.orc.ontology.test-support.seed-descriptions)
        seed (fn [sym] @(ns-resolve seeds-ns sym))
        ci-of (fn [seed-sym]
                (set (get-in (seed seed-sym) [:body :composes-into])))
        etl-pipeline (seed 'etl-pipeline-task-class-id)
        iterative-refinement (seed 'iterative-refinement-task-class-id)
        producer-validator (seed 'producer-validator-task-class-id)
        draft-critique (seed 'draft-critique-task-class-id)
        parallel-classify-aggregate (seed 'parallel-classify-aggregate-task-class-id)
        briefing-generation (seed 'briefing-generation-task-class-id)
        comparative-summary (seed 'comparative-summary-task-class-id)
        parallel-sum (seed 'parallel-sum-task-class-id)
        sp (seed 'sequential-pipeline-fp)
        pi (seed 'parallel-independent-fp)
        vl (seed 'validation-loop-fp)
        fr (seed 'fallback-recovery-fp)
        mr (seed 'map-reduce-fp)
        rts (seed 'research-then-synth-fp)
        ce (seed 'chunked-extraction-fp)]

    (testing "critique includes draft-critique + iterative-refinement"
      (is (contains? (ci-of 'critique-behavior-seed) draft-critique)
          "Critique → draft-critique (R02 VL child)")
      (is (contains? (ci-of 'critique-behavior-seed) iterative-refinement)
          "Critique → iterative-refinement (R02 SP child)"))

    (testing "validation includes producer-validator"
      (is (contains? (ci-of 'validation-behavior-seed) producer-validator)
          "Validation → producer-validator (R02 VL child)"))

    (testing "classification includes parallel-classify-aggregate"
      (is (contains? (ci-of 'classification-behavior-seed) parallel-classify-aggregate)
          "Classification → parallel-classify-aggregate (R02 MR child)"))

    (testing "synthesis includes briefing-generation + comparative-summary"
      (is (contains? (ci-of 'synthesis-behavior-seed) briefing-generation)
          "Synthesis → briefing-generation (R02 RTS child)")
      (is (contains? (ci-of 'synthesis-behavior-seed) comparative-summary)
          "Synthesis → comparative-summary (R02 RTS child)"))

    (testing "research includes briefing-generation"
      (is (contains? (ci-of 'research-behavior-seed) briefing-generation)
          "Research → briefing-generation (overlap with synthesis is fine)"))

    (testing "analysis includes comparative-summary"
      (is (contains? (ci-of 'analysis-behavior-seed) comparative-summary)
          "Analysis → comparative-summary (overlap with synthesis is fine)"))

    (testing "transformation includes etl-pipeline + parallel-sum"
      (is (contains? (ci-of 'transformation-behavior-seed) etl-pipeline)
          "Transformation → etl-pipeline (R02 SP child)")
      (is (contains? (ci-of 'transformation-behavior-seed) parallel-sum)
          "Transformation → parallel-sum (R02 MR child)"))

    (testing "every abstract structural pattern is referenced by ≥1 behavioral seed"
      (let [all-ci (set (mapcat (fn [s] (get-in (seed s) [:body :composes-into]))
                                '[research-behavior-seed
                                  extraction-behavior-seed
                                  analysis-behavior-seed
                                  synthesis-behavior-seed
                                  ideation-behavior-seed
                                  design-behavior-seed
                                  critique-behavior-seed
                                  validation-behavior-seed
                                  code-building-behavior-seed
                                  transformation-behavior-seed
                                  classification-behavior-seed]))]
        (doseq [[name fp] [["SequentialPipeline" sp]
                           ["ParallelIndependent" pi]
                           ["ValidationLoop" vl]
                           ["FallbackRecovery" fr]
                           ["MapReduce" mr]
                           ["ResearchThenSynthesize" rts]
                           ["ChunkedExtraction" ce]]]
          (is (contains? all-ci fp)
              (str name " (" fp ") referenced by at least one behavioral seed's :composes-into")))))))


(deftest end-to-end-seed-all-projects-both-layers
  (with-test-ctx [ctx]
    (require 'ai.obney.orc.ontology.test-support.seed-descriptions)
    (let [seed-all! #'ai.obney.orc.ontology.test-support.seed-descriptions/seed-all!
          _ (seed-all! ctx)
          concepts (lib/get-concepts ctx {:ontology-id learning/learning-ontology-id})
          by-uri (into {} (map (juxt :uri identity)) concepts)
          links (edges ctx)]

      (testing "tree-class target count UNCHANGED from R02 baseline (23 tree-class targets)"
        (is (= 23 (count (filter #(str/starts-with? (str (:uri %)) "learning-target:tree-class:") concepts)))
            "R02 stays unchanged — 23 tree-class targets after seed-all!"))

      (testing "17 behavioral-subtree targets created (12 abstract parents + 5 E3 coding children)"
        (is (= 17 (count (filter #(= behavior-class (:entity-type %)) concepts)))
            "17 behavioral-subtree targets — 12 abstract parents + 5 E3 coding children"))

      (testing "composesInto links exist on every behavioral seed"
        (require 'ai.obney.orc.ontology.test-support.seed-descriptions)
        (let [seeds-ns (find-ns 'ai.obney.orc.ontology.test-support.seed-descriptions)
              seed (fn [sym] @(ns-resolve seeds-ns sym))
              all-bh (seed 'all-behavioral-subtree-seeds)]
          (doseq [s all-bh]
            (let [uri (behavioral-subtree-uri (:target-id s))
                  ci (into #{} (comp (filter #(and (= uri (first %)) (= learning/composes-into-property (second %))))
                                     (map #(nth % 2)))
                           links)]
              (is (= (count (get-in s [:body :composes-into])) (count ci))
                  (str uri " has all " (count (get-in s [:body :composes-into]))
                       " composes-into links from its seed"))))))

      (testing "shells carry composedOf reverse links from behaviors that compose into them"
        (require 'ai.obney.orc.ontology.test-support.seed-descriptions)
        (let [seeds-ns (find-ns 'ai.obney.orc.ontology.test-support.seed-descriptions)
              seed (fn [sym] @(ns-resolve seeds-ns sym))
              draft-critique (seed 'draft-critique-task-class-id)
              critique-uri (behavioral-subtree-uri (seed 'critique-behavior-id))
              shell-uri (tree-class-uri draft-critique)]
          (is (contains? links [shell-uri learning/composed-of-property critique-uri])
              "draft-critique shell's composedOf contains critique behavior")
          (is (some? (get by-uri shell-uri))))))))
