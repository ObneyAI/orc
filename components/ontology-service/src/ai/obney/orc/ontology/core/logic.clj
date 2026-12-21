(ns ai.obney.orc.ontology.core.logic
  "Ontology data, retrieval, classification and source transformations."
  (:require [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.orc-service.interface :as names]
            [ai.obney.ontology.embed-djl :as embed-djl]
            [ai.obney.ontology.embedder :as embedder]
            [ai.obney.ontology.interface :as ontology-lib]
            [ai.obney.ontology.late-interaction :as li]
            [ai.obney.ontology.reranker :as ontology-reranker]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.integrations.interface :as integrations]
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [ai.obney.orc.orc-service.interface :as orc]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.pprint]
            [clojure.set :as set]
            [clojure.string :as str]
            [com.brunobonacci.mulog :as u]
            [malli.core :as m]
            [malli.error :as me]))

;; --- Static ontology ---

(def FAILURE_ONTOLOGY_CORE
  "Static core failure types - maps to 4 evaluation judges.
   Level 1 categories come directly from judges, Level 2 are known subtypes."
  {:concepts
   [
    {:uri "failure:Root"
     :label "Failure"
     :description "Root concept for all failure types"
     :scope :failure}

    {:uri "failure:Grounding"
     :label "Grounding Failure"
     :description "Output not supported by input context - claims without evidence"
     :scope :failure
     :broader ["failure:Root"]}

    {:uri "failure:InstructionFollowing"
     :label "Instruction Following Failure"
     :description "Did not follow given instruction - format, constraints, or requirements violated"
     :scope :failure
     :broader ["failure:Root"]}

    {:uri "failure:Reasoning"
     :label "Reasoning Failure"
     :description "Logical or reasoning defects - gaps, leaps, or circular reasoning"
     :scope :failure
     :broader ["failure:Root"]}

    {:uri "failure:Completeness"
     :label "Completeness Failure"
     :description "Missing required content or aspects - entities, details, or coverage"
     :scope :failure
     :broader ["failure:Root"]}

    {:uri "failure:Hallucination"
     :label "Hallucination"
     :description "Generated claims not present in sources - invented facts or relationships"
     :scope :failure
     :broader ["failure:Grounding"]
     :indicators ["claim not found" "made up" "invented" "no evidence" "fabricated"]}

    {:uri "failure:FactHallucination"
     :label "Fact Hallucination"
     :description "Specific factual claims that are invented"
     :scope :failure
     :broader ["failure:Hallucination"]
     :indicators ["wrong number" "incorrect date" "false claim"]}

    {:uri "failure:RelationshipHallucination"
     :label "Relationship Hallucination"
     :description "Invented relationships between entities"
     :scope :failure
     :broader ["failure:Hallucination"]
     :indicators ["no relationship" "invented connection" "false link"]}

    {:uri "failure:Contradiction"
     :label "Contradiction"
     :description "Output contradicts information in the input"
     :scope :failure
     :broader ["failure:Grounding"]
     :indicators ["contradicts" "opposite" "inconsistent with input"]}

    {:uri "failure:Misattribution"
     :label "Misattribution"
     :description "Correctly stated facts attributed to wrong sources"
     :scope :failure
     :broader ["failure:Grounding"]
     :indicators ["wrong source" "misattributed" "credited to wrong"]}

    {:uri "failure:FormatViolation"
     :label "Format Violation"
     :description "Output in wrong format - JSON instead of markdown, etc."
     :scope :failure
     :broader ["failure:InstructionFollowing"]
     :indicators ["wrong format" "invalid JSON" "not markdown" "malformed"]}

    {:uri "failure:ConstraintViolation"
     :label "Constraint Violation"
     :description "Violated explicit constraints - length, count, or range limits"
     :scope :failure
     :broader ["failure:InstructionFollowing"]
     :indicators ["too long" "too short" "exceeded limit" "out of range"]}

    {:uri "failure:RequirementMissed"
     :label "Requirement Missed"
     :description "Did not include explicitly required elements"
     :scope :failure
     :broader ["failure:InstructionFollowing"]
     :indicators ["missing required" "did not include" "omitted required"]}

    {:uri "failure:ScopeViolation"
     :label "Scope Violation"
     :description "Went outside the specified scope of the task"
     :scope :failure
     :broader ["failure:InstructionFollowing"]
     :indicators ["out of scope" "beyond request" "unasked for"]}

    {:uri "failure:LogicalGap"
     :label "Logical Gap"
     :description "Missing reasoning step - conclusion doesn't follow from premises"
     :scope :failure
     :broader ["failure:Reasoning"]
     :indicators ["missing step" "doesn't follow" "unexplained leap"]}

    {:uri "failure:UnjustifiedLeap"
     :label "Unjustified Leap"
     :description "Conclusion reached without sufficient supporting reasoning"
     :scope :failure
     :broader ["failure:Reasoning"]
     :indicators ["unjustified" "no support" "leap in logic"]}

    {:uri "failure:CircularReasoning"
     :label "Circular Reasoning"
     :description "Conclusion used as premise - tautological reasoning"
     :scope :failure
     :broader ["failure:Reasoning"]
     :indicators ["circular" "tautology" "assumes conclusion"]}

    {:uri "failure:FalseEquivalence"
     :label "False Equivalence"
     :description "Treating unlike things as equivalent"
     :scope :failure
     :broader ["failure:Reasoning"]
     :indicators ["false equivalence" "not comparable" "unlike comparison"]}

    {:uri "failure:MissingEntity"
     :label "Missing Entity"
     :description "Required entity or item not included in output"
     :scope :failure
     :broader ["failure:Completeness"]
     :indicators ["missing" "omitted" "not included" "left out"]}

    {:uri "failure:InsufficientDetail"
     :label "Insufficient Detail"
     :description "Covered topics but with inadequate depth"
     :scope :failure
     :broader ["failure:Completeness"]
     :indicators ["too brief" "lacks detail" "superficial" "shallow"]}

    {:uri "failure:TruncatedOutput"
     :label "Truncated Output"
     :description "Output was cut off before completion"
     :scope :failure
     :broader ["failure:Completeness"]
     :indicators ["truncated" "cut off" "incomplete" "ended abruptly"]}

    {:uri "failure:PartialCoverage"
     :label "Partial Coverage"
     :description "Only some aspects of the request were addressed"
     :scope :failure
     :broader ["failure:Completeness"]
     :indicators ["partial" "only covered" "missed aspects"]}]

   :relationships
   [{:source "failure:Hallucination" :target "failure:Contradiction" :predicate "skos:related"}
    {:source "failure:LogicalGap" :target "failure:UnjustifiedLeap" :predicate "skos:related"}]})

(def SUCCESS_ONTOLOGY_CORE
  "Static core success patterns - what makes trees work well."
  {:concepts
   [
    {:uri "success:Root"
     :label "Success Pattern"
     :description "Root concept for success patterns"
     :scope :success}

    ;; -------------------------------------------------------------------------
    ;; Pattern Categories
    ;; -------------------------------------------------------------------------

    {:uri "success:StructuralPattern"
     :label "Structural Pattern"
     :description "Effective tree structure patterns - how nodes are organized"
     :scope :success
     :broader ["success:Root"]}

    {:uri "success:InstructionPattern"
     :label "Instruction Pattern"
     :description "Effective instruction patterns - how prompts are written"
     :scope :success
     :broader ["success:Root"]}

    {:uri "success:DataFlowPattern"
     :label "Data Flow Pattern"
     :description "Effective data flow patterns - how information moves through the tree"
     :scope :success
     :broader ["success:Root"]}

    ;; -------------------------------------------------------------------------
    ;; Structural Patterns
    ;; -------------------------------------------------------------------------

    {:uri "success:ValidationLoop"
     :label "Validation Loop"
     :description "Including validation step after generation to catch errors"
     :scope :success
     :broader ["success:StructuralPattern"]}

    {:uri "success:FallbackRecovery"
     :label "Fallback Recovery"
     :description "Using fallback nodes to handle failures gracefully"
     :scope :success
     :broader ["success:StructuralPattern"]}

    {:uri "success:ParallelIndependent"
     :label "Parallel Independent"
     :description "Running independent tasks in parallel for efficiency"
     :scope :success
     :broader ["success:StructuralPattern"]}

    {:uri "success:SequentialPipeline"
     :label "Sequential Pipeline"
     :description "Clear sequential steps where each builds on the previous"
     :scope :success
     :broader ["success:StructuralPattern"]}

    {:uri "success:IterativeRefinement"
     :label "Iterative Refinement"
     :description "Multiple passes to improve output quality"
     :scope :success
     :broader ["success:StructuralPattern"]}

    ;; -------------------------------------------------------------------------
    ;; Instruction Patterns
    ;; -------------------------------------------------------------------------

    {:uri "success:ExplicitSchema"
     :label "Explicit Schema Definition"
     :description "Using explicit output schemas with field descriptions"
     :scope :success
     :broader ["success:InstructionPattern"]}

    {:uri "success:FewShotExamples"
     :label "Few-Shot Examples"
     :description "Including examples in the instruction to guide output"
     :scope :success
     :broader ["success:InstructionPattern"]}

    {:uri "success:ChainOfThought"
     :label "Chain of Thought"
     :description "Instructing step-by-step reasoning before conclusions"
     :scope :success
     :broader ["success:InstructionPattern"]}

    {:uri "success:ExplicitConstraints"
     :label "Explicit Constraints"
     :description "Clearly stating constraints and boundaries"
     :scope :success
     :broader ["success:InstructionPattern"]}

    {:uri "success:ContextGrounding"
     :label "Context Grounding"
     :description "Explicitly referencing input data in instructions"
     :scope :success
     :broader ["success:InstructionPattern"]}

    ;; -------------------------------------------------------------------------
    ;; Data Flow Patterns
    ;; -------------------------------------------------------------------------

    {:uri "success:MultiSourceGathering"
     :label "Multi-Source Gathering"
     :description "Gathering information from multiple sources in parallel"
     :scope :success
     :broader ["success:DataFlowPattern"]}

    {:uri "success:ProgressiveEnrichment"
     :label "Progressive Enrichment"
     :description "Building up data through successive enrichment steps"
     :scope :success
     :broader ["success:DataFlowPattern"]}

    {:uri "success:ExplicitBlackboardKeys"
     :label "Explicit Blackboard Keys"
     :description "Clear, typed blackboard keys with descriptions"
     :scope :success
     :broader ["success:DataFlowPattern"]}

    {:uri "success:ScopedContext"
     :label "Scoped Context"
     :description "Passing only relevant context to each node"
     :scope :success
     :broader ["success:DataFlowPattern"]}]

   :relationships
   [{:source "success:ValidationLoop" :target "success:IterativeRefinement" :predicate "skos:related"}
    {:source "success:ExplicitSchema" :target "success:ExplicitBlackboardKeys" :predicate "skos:related"}]})

(def PROBLEM_ONTOLOGY_CORE
  "Static core problem domains - what types of problems trees solve."
  {:concepts
   [
    {:uri "problem:Root"
     :label "Problem Category"
     :description "Root concept for problem types"
     :scope :problem}

    ;; -------------------------------------------------------------------------
    ;; Main Categories
    ;; -------------------------------------------------------------------------

    {:uri "problem:InformationRetrieval"
     :label "Information Retrieval"
     :description "Finding and extracting information from sources"
     :scope :problem
     :broader ["problem:Root"]}

    {:uri "problem:ContentGeneration"
     :label "Content Generation"
     :description "Creating new content based on inputs"
     :scope :problem
     :broader ["problem:Root"]}

    {:uri "problem:Analysis"
     :label "Analysis"
     :description "Analyzing and evaluating data or content"
     :scope :problem
     :broader ["problem:Root"]}

    {:uri "problem:Workflow"
     :label "Workflow"
     :description "Multi-step processes with conditional logic"
     :scope :problem
     :broader ["problem:Root"]}

    ;; -------------------------------------------------------------------------
    ;; Information Retrieval subtypes
    ;; -------------------------------------------------------------------------

    {:uri "problem:DocumentSearch"
     :label "Document Search"
     :description "Finding relevant documents or sections"
     :scope :problem
     :broader ["problem:InformationRetrieval"]}

    {:uri "problem:DataExtraction"
     :label "Data Extraction"
     :description "Extracting structured data from unstructured sources"
     :scope :problem
     :broader ["problem:InformationRetrieval"]}

    {:uri "problem:KnowledgeQuery"
     :label "Knowledge Query"
     :description "Answering questions from a knowledge base"
     :scope :problem
     :broader ["problem:InformationRetrieval"]}

    {:uri "problem:ResearchGathering"
     :label "Research Gathering"
     :description "Collecting information from multiple sources"
     :scope :problem
     :broader ["problem:InformationRetrieval"]}

    ;; -------------------------------------------------------------------------
    ;; Content Generation subtypes
    ;; -------------------------------------------------------------------------

    {:uri "problem:Summarization"
     :label "Summarization"
     :description "Condensing content while preserving key information"
     :scope :problem
     :broader ["problem:ContentGeneration"]}

    {:uri "problem:Translation"
     :label "Translation"
     :description "Converting content between languages or formats"
     :scope :problem
     :broader ["problem:ContentGeneration"]}

    {:uri "problem:CreativeWriting"
     :label "Creative Writing"
     :description "Generating creative or original content"
     :scope :problem
     :broader ["problem:ContentGeneration"]}

    {:uri "problem:StructuredOutput"
     :label "Structured Output"
     :description "Generating structured data (JSON, tables)"
     :scope :problem
     :broader ["problem:ContentGeneration"]}

    ;; -------------------------------------------------------------------------
    ;; Analysis subtypes
    ;; -------------------------------------------------------------------------

    {:uri "problem:Classification"
     :label "Classification"
     :description "Categorizing items into predefined classes"
     :scope :problem
     :broader ["problem:Analysis"]}

    {:uri "problem:Scoring"
     :label "Scoring"
     :description "Assigning numerical scores or ratings"
     :scope :problem
     :broader ["problem:Analysis"]}

    {:uri "problem:Comparison"
     :label "Comparison"
     :description "Comparing multiple items or options"
     :scope :problem
     :broader ["problem:Analysis"]}

    {:uri "problem:QualityAssessment"
     :label "Quality Assessment"
     :description "Evaluating quality or validity"
     :scope :problem
     :broader ["problem:Analysis"]}

    {:uri "problem:SentimentAnalysis"
     :label "Sentiment Analysis"
     :description "Determining sentiment or emotional tone"
     :scope :problem
     :broader ["problem:Analysis"]}

    ;; -------------------------------------------------------------------------
    ;; Workflow subtypes
    ;; -------------------------------------------------------------------------

    {:uri "problem:MultiStepProcess"
     :label "Multi-Step Process"
     :description "Sequential steps with dependencies"
     :scope :problem
     :broader ["problem:Workflow"]}

    {:uri "problem:ConditionalBranching"
     :label "Conditional Branching"
     :description "Different paths based on conditions"
     :scope :problem
     :broader ["problem:Workflow"]}

    {:uri "problem:DataPipeline"
     :label "Data Pipeline"
     :description "Processing data through transformation stages"
     :scope :problem
     :broader ["problem:Workflow"]}]

   :relationships
   [{:source "problem:Classification" :target "problem:Scoring" :predicate "skos:related"}
    {:source "problem:DataExtraction" :target "problem:StructuredOutput" :predicate "skos:related"}]})

(defn get-all-static-concepts
  "Get all concepts from all static ontologies."
  []
  (concat (:concepts FAILURE_ONTOLOGY_CORE)
          (:concepts SUCCESS_ONTOLOGY_CORE)
          (:concepts PROBLEM_ONTOLOGY_CORE)))

(defn get-concepts-by-scope
  "Get concepts filtered by scope."
  [scope]
  (case scope
    :failure (:concepts FAILURE_ONTOLOGY_CORE)
    :success (:concepts SUCCESS_ONTOLOGY_CORE)
    :problem (:concepts PROBLEM_ONTOLOGY_CORE)
    (get-all-static-concepts)))

;; --- Interface ---

(defn get-static-concepts
  "Get concepts from static ontology definitions.
   Options:
   - :scope - Filter by :failure, :success, or :problem"
  ([]
   (get-all-static-concepts))
  ([{:keys [scope]}]
   (if scope
     (get-concepts-by-scope scope)
     (get-all-static-concepts))))

(defn normalize-search-result
  "`colbert/search` returns snake_case keys (`:document_id`,
   `:document_metadata`) — the result shape frozen when the signal moved
   to the pure JVM. Normalize to kebab-case here, and re-keywordize known
   metadata fields so downstream consumers don't have to deal with
   stringified keywords from the artifact's JSON roundtrip."
  [r]
  (let [meta (or (:document-metadata r) (:document_metadata r))
        norm-meta (when meta
                    (cond-> meta
                      (:granularity meta) (update :granularity
                                                   #(if (keyword? %) % (keyword %)))))]
    (-> r
        (assoc :document-id (or (:document-id r) (:document_id r)))
        (assoc :document-metadata norm-meta)
        (dissoc :document_id :document_metadata))))

(def ^:private rerank-over-fetch-multiplier
  "Default over-fetch when reranking: pull 2x the caller's :k from
   ColBERT so the reranker has signal to actually re-order."
  2)

(def ^:private rerank-hard-cap
  "Hard cap on the candidate count fed to the reranker. Bounds the
   structured-output prompt size regardless of caller :k."
  50)

(defn rerank-fetch-k
  "How many candidates to pull from ColBERT when reranking. Caller asks
   for top-:k; we pull 2x that for the reranker to choose from, hard-
   capped at rerank-hard-cap."
  [k]
  (min rerank-hard-cap (max k (* rerank-over-fetch-multiplier k))))

(def ^:private evidence-max-entries
  "Keep the enrichment compact: cap how many strengths/weaknesses ride along
   so the structured-output prompt stays small."
  3)

(defn coerce-evidence-target-id
  "A candidate's :document-metadata :target-id round-trips through ColBERT's
   JSON bridge as a string; coerce to UUID when it parses as one (minted
   bodies key the descriptions read-model by UUID). Non-UUID strings (e.g.
   seed fingerprints like \"seed:tree:ChunkedExtraction\") pass through."
  [tid]
  (cond
    (uuid? tid) tid
    (string? tid) (try (java.util.UUID/fromString tid) (catch Exception _ tid))
    :else tid))

(defn compact-strengths [strengths]
  (->> strengths
       (take evidence-max-entries)
       (mapv (fn [e] (cond-> {:trait (:trait e)}
                       (:good-when e) (assoc :good-when (:good-when e))
                       (:recommended-pattern e) (assoc :recommended-pattern (:recommended-pattern e)))))))

(defn compact-weaknesses [weaknesses]
  (->> weaknesses
       (take evidence-max-entries)
       (mapv (fn [e] (cond-> {:trait (:trait e)}
                       (:avoid-when e) (assoc :avoid-when (:avoid-when e))
                       (:recommended-alternative e) (assoc :recommended-alternative (:recommended-alternative e)))))))

(def family-label-list-bound
  "CV-A (domain-child convergence, item 1 + item 6): the bound on the
   tenant-wide family-label list — one number shared by the classifier's
   tenant-wide family landing (`existing-domain-families`) and the
   reranker's bounded `:existing-domain-labels` blackboard slot, so the two
   never drift apart."
  50)

(defn tree-class-uri->target-id
  "Strip the 'tree-class:' prefix from a concept URI and parse as UUID when
   possible. Mirrors task-classifier's private `uri->target-id` — duplicated
   here rather than shared, matching this codebase's existing precedent for
   this exact derivation (commands.clj's `tree-class-uri` helper)."
  [uri]
  (let [bare (if (and (string? uri) (str/starts-with? uri "tree-class:"))
               (subs uri (count "tree-class:"))
               uri)]
    (try (java.util.UUID/fromString bare)
         (catch Exception _ bare))))

(defn learning-target-uri
  "The identity of a description target in the learning ontology, qualified by its
   granularity, so one identifier at two granularities is two targets. It carries a
   `learning-target:` prefix so it never shares a URI with the managed graph's concept
   for the same tree-class or behavioral subtree, which readers key by URI."
  [granularity id]
  (str "learning-target:" (name granularity) ":" id))

(defn learning-target-uri->target-id
  "The identifier a learning target's URI carries: the part after `learning-target:<granularity>:`,
   as a UUID when it parses as one and the bare string otherwise. The inverse of
   `learning-target-uri` for the identifier, as `tree-class-uri->target-id` is for the managed
   graph's `tree-class:` URI."
  [uri]
  (let [bare (if (string? uri)
               (if-let [[_ id] (re-matches #"learning-target:[^:]+:(.*)" uri)] id uri)
               uri)]
    (try (java.util.UUID/fromString bare)
         (catch Exception _ bare))))

(defn learning-target-ref
  "The `[granularity target-id]` a learning target's URI names: the exact inverse of
   `learning-target-uri` for every identifier the schemas allow. A node type is a keyword
   (the URI holds `(str keyword)`, namespace included); a node instance is a `[uuid uuid]`
   tuple (the URI holds its printed form, read back as EDN); any other identifier is a UUID
   when it parses as one, else the string, as `learning-target-uri->target-id` has it."
  [uri]
  (let [[_ granularity-name id] (re-matches #"(?s)learning-target:([^:]+):(.*)" uri)
        granularity (keyword granularity-name)]
    [granularity
     (case granularity
       :node-type (keyword (subs id 1))
       :node-instance (edn/read-string id)
       (learning-target-uri->target-id id))]))

(defn checked-graph-result [result]
  (if (:cognitect.anomalies/category result)
    (throw (ex-info (:cognitect.anomalies/message result) result))
    result))

(defn retrieval-failure
  "The retrieval-signal failure an exception carries, or nil. Description search recalls through
   the library's late-interaction signal, and a failed signal fails the search with an anomaly of
   category fault naming the signal. Only that anomaly counts: any other exception is not a
   retrieval failure. Returns `{:signal :late-interaction :message <the cause>}`."
  [e]
  (let [data (ex-data e)]
    (when (and (= :cognitect.anomalies/fault (:cognitect.anomalies/category data))
               (= :late-interaction (:signal data)))
      {:signal :late-interaction
       :message (or (:cognitect.anomalies/message data) (ex-message e))})))

(defn- learning-read
  "A read of the learning ontology, checked: an anomaly throws, except that a tenant with no
   learning ontology yet holds no families, so `absent` stands for the read."
  [result absent]
  (if (= :cognitect.anomalies/not-found (:cognitect.anomalies/category result))
    absent
    (checked-graph-result result)))

(defn- learning-families
  "The domain families in the learning ontology, as their concepts: the targets of class
   `learning:DomainFamily`, newest first, at most `limit` of them. A concept carries its
   `:label`, `:description`, `:created-at` and its `:broader` target URIs. A failed read
   propagates."
  [ctx limit]
  (learning-read
   (ontology-lib/get-concepts ctx {:ontology-id learning/learning-ontology-id
                                   :class learning/learning-domain-family-class
                                   :order :newest
                                   :limit limit})
   []))

(def undescribed-attribute
  "The attribute a placeholder target carries, `false`, while it holds only its bare identifier
   as its label: a target a link names before any decision describes it. A target that
   gets its domain label or its description no longer carries it."
  :described?)

(defn- family-concept-id
  "The family identifier of a learning concept, or nil when its label is blank or the concept is
   marked undescribed, the placeholder a target holds before it is labelled."
  [concept]
  (let [label (:label concept)]
    (when (and (string? label) (not (str/blank? label))
               (not (false? (get-in concept [:attributes undescribed-attribute]))))
      (learning-target-uri->target-id (:uri concept)))))

(defn- learning-family-target
  "The learning concept of the target `target-id` when it is a domain family, nil when it is
   another kind of target or does not exist."
  [ctx target-id]
  (let [concept (learning-read
                 (ontology-lib/get-concept-by-uri ctx learning/learning-ontology-id
                                                  (learning-target-uri :tree-class target-id))
                 nil)]
    (when (and (map? concept) (= learning/learning-domain-family-class (:entity-type concept)))
      concept)))

(defn- learning-family-concept
  "The learning concept of the labelled family with `target-id`, nil when the target is not a
   domain family, has no domain label, or does not exist."
  [ctx target-id]
  (when-let [concept (learning-family-target ctx target-id)]
    (when (family-concept-id concept) concept)))

(defn- broader-parent-id [concept]
  (when-let [broader-uri (first (:broader concept))]
    (learning-target-uri->target-id broader-uri)))

(defn- learning-parent-family-concepts
  "The learning concepts of the domain families that are `skos:broader` the tree-class target
   `parent-target-id`: the concepts of class `learning:DomainFamily` whose direct parent is
   its target, in one read of the learning ontology. A failed read propagates."
  [ctx parent-target-id]
  (learning-read
   (ontology-lib/get-concepts ctx {:ontology-id learning/learning-ontology-id
                                   :broader-uri (learning-target-uri :tree-class parent-target-id)
                                   :class learning/learning-domain-family-class})
   []))

(defn- learning-incoming-source-ids
  "The identifiers of the sources of incoming `property` links on the learning targets
   `target-uris`, in the id types the sources carry, read together. A tenant with no learning
   ontology yet holds none. A failed read propagates."
  [ctx property target-uris]
  (into []
        (map (comp learning-target-uri->target-id :source-uri))
        (learning-read
         (ontology-lib/get-relationships ctx learning/learning-ontology-id
                                         {:property property
                                          :concepts (vec target-uris)
                                          :direction :incoming})
         [])))

(defn structural-composers
  "The ids of the behaviors that compose into the structural context `structural-context`: the
   sources of incoming `learning:composesInto` on the tree class of that id and on the observed
   tree of that id, read together. The managed graph conflated the two, so a composer of either
   counts."
  [ctx structural-context]
  (into #{}
        (learning-incoming-source-ids ctx "learning:composesInto"
                                      (mapv #(learning-target-uri % structural-context)
                                            [:tree-class :tree-fingerprint]))))

(defn learning-behavior-ancestor-ids
  "The identifiers, as Strings, of the behaviors above the behavior `behavior-id` in the
   learning ontology, nearest first: the behaviors reached by following `skos:broader` through
   behaviors only, in one walk of the library's `ancestors`. A parent that is not a behavior
   ends the chain, as does a behavior with no parent. Empty when the behavior has no parent
   behavior or does not exist. A failed read propagates."
  [ctx behavior-id]
  (let [prefix "learning-target:tree-fingerprint:"
        found (learning-read
               (ontology-lib/ancestors ctx learning/learning-ontology-id
                                       {:concept (learning-target-uri :tree-fingerprint behavior-id)
                                        :properties ["skos:broader"]})
               [])
        by-depth (->> found
                      (filter #(str/starts-with? (:uri %) prefix))
                      (group-by :depth))]
    (->> (iterate inc 1)
         (map by-depth)
         (take-while some?)
         (mapv #(subs (:uri (first %)) (count prefix))))))

;; --- Task classifier ---

(def default-classify-behaviors-top-n
  "The established top-N surfacing convention for behavioral classification.

   NOT private: RR-3 (ADR 0020 #4) reuses this exact number as K for the
   reranker's structural candidate-richness cap (how many CHILDREN keep full
   richness in the prompt) rather than inventing a second magic number that
   could drift away from this one."
  3)

;; --- Interface ---

(def ^:private child-full-richness-top-n
  "K — how many CHILDREN keep full richness in the reranker prompt. Reuses
   `classify-behaviors`' established `:top-n` surfacing convention rather than
   introducing a second number that could drift from it."
  default-classify-behaviors-top-n)

(def ^:private terse-candidate-keys
  "What a CAPPED candidate carries into the reranker prompt: the content
   SUMMARY (already a one-line summary — it is the description's `:summary`
   field, which is what ColBERT indexes), the raw ColBERT score, and the
   document-id it must echo back. Everything else — :avoid-when, :strengths,
   :weaknesses, :document-metadata, :rank — is dropped. That drop IS the
   shrinkage."
  [:document-id :content :score])

(defn- child-candidate?
  "True when the candidate's Living Description body declares a
   `:parent-behavior` — i.e. it is one of the harvest-grown CHILDREN. The ~12
   curated abstract parents have none, and neither does any non-behavioral
   candidate (tree-class / tree-fingerprint / node-type), so both keep full
   richness. Conservative by construction: only the unbounded, growing side of
   the corpus is ever capped."
  [c]
  (some? (:ai.obney.orc.ontology.interface/parent-behavior c)))

(defn shape-candidate-richness
  "Decide STRUCTURALLY who carries full richness into the reranker prompt.

   Parents (and every non-behavioral candidate) keep everything. Children are
   ordered by their pre-rerank ColBERT score; the top-`child-full-richness-top-n`
   keep everything, the rest are cut to `terse-candidate-keys`.

   Candidate ORDER and COUNT are unchanged — this only shrinks per-candidate
   detail, never the ranking task.

   CC-9a: `::domain-penalty/enforcing-avoid-when` is stripped here alongside
   `::parent-behavior`. It is an internal signal for the deterministic penalty,
   and its strings are already in the candidate's `:avoid-when` — putting it in
   the prompt would duplicate every guard the model reads."
  [annotated]
  (let [keep-ids (into #{}
                       (map :document-id)
                       (->> annotated
                            (filter child-candidate?)
                            (sort-by #(or (:score %) 0.0) >)
                            (take child-full-richness-top-n)))]
    (mapv (fn [c]
            (let [c' (dissoc c :ai.obney.orc.ontology.interface/parent-behavior :ai.obney.orc.ontology.core.domain-penalty/enforcing-avoid-when)]
              (if (and (child-candidate? c)
                       (not (contains? keep-ids (:document-id c))))
                (select-keys c' terse-candidate-keys)
                c')))
          annotated)))

(def ^:private tree-axis-names #{:tree-class :tree-fingerprint})

(defn- tree-axis-target [c]
  (let [g (-> c :document-metadata :granularity)]
    (when (contains? tree-axis-names g)
      (str (-> c :document-metadata :target-id)))))

(defn tree-class-representatives
  "Every tree class is indexed on BOTH tree axes with the same description, so
   a reranker fed raw rows spends two of its slots on each class and sees half
   as many classes as its budget allows (a live in-domain task lost its seed
   this way, ColBERT's near-flat scores deciding which five classes made it).
   Returns `{:representatives :siblings}`: one row per tree class, in ColBERT
   order, preferring the instruction-aware :tree-class row; every other row
   passes through unchanged. `:siblings` maps a class's target id to its other
   axis rows, for `restore-axis-siblings`."
  [rows]
  (let [by-target (group-by tree-axis-target (filter tree-axis-target rows))
        pick (fn [t] (let [rs (get by-target t)]
                       (or (some #(when (= :tree-class (-> % :document-metadata :granularity)) %) rs)
                           (first rs))))
        reps (loop [[r & more] rows seen #{} out []]
               (if-not r
                 out
                 (if-let [t (tree-axis-target r)]
                   (if (seen t) (recur more seen out) (recur more (conj seen t) (conj out (pick t))))
                   (recur more seen (conj out r)))))
        rep-ids (set (map :document-id reps))]
    {:representatives reps
     :siblings (into {} (map (fn [[t rs]] [t (vec (remove #(rep-ids (:document-id %)) rs))])) by-target)}))

(defn restore-axis-siblings
  "After the rerank, give each tree class's other axis row the SAME judgement
   as its representative (fitness, reasoning, domain verdict, enrichment) with
   its own identity fields, placed right after it. Downstream sees both axis
   rows exactly as before, now judged once."
  [reranked siblings]
  (vec (mapcat (fn [r]
                 (cons r (for [sib (get siblings (tree-axis-target r))]
                           (merge r (select-keys sib [:document-id :document-metadata :score :rank :content])))))
               reranked)))

;; --- Serialization ---

(defn- format-prefixes
  "Format prefix declarations for Turtle output."
  [prefixes]
  (->> prefixes
       (map (fn [[prefix uri]]
              (str "@prefix " prefix ": <" uri "> .")))
       (str/join "\n")))

(def standard-prefixes
  "Standard prefixes for ontology export."
  {"rdf" "http://www.w3.org/1999/02/22-rdf-syntax-ns#"
   "rdfs" "http://www.w3.org/2000/01/rdf-schema#"
   "owl" "http://www.w3.org/2002/07/owl#"
   "xsd" "http://www.w3.org/2001/XMLSchema#"
   "skos" "http://www.w3.org/2004/02/skos/core#"
   "dcterms" "http://purl.org/dc/terms/"})

(def domain-prefixes
  "Prefixes for ontology domain namespaces."
  {"failure" "http://obney.ai/workshop/ontology/failure#"
   "success" "http://obney.ai/workshop/ontology/success#"
   "problem" "http://obney.ai/workshop/ontology/problem#"
   "tree" "http://obney.ai/workshop/ontology/tree#"
   "node" "http://obney.ai/workshop/ontology/node#"
   "pattern" "http://obney.ai/workshop/ontology/pattern#"
   "ex" "http://example.org/taxonomy#"})

(defn- all-prefixes []
  (merge standard-prefixes domain-prefixes))

(defn- uri->local-name
  "Extract local name from a URI like 'failure:Hallucination' -> 'Hallucination'"
  [uri]
  (when uri
    (if (str/includes? uri ":")
      (second (str/split uri #":" 2))
      uri)))

(def static-ontology-dimension->failure-uri
  "Maps evaluation dimension names to root failure concept URIs."
  {"Grounding" "failure:Grounding"
   "Source Grounding" "failure:Grounding"
   "Instruction Following" "failure:InstructionFollowing"
   "Reasoning" "failure:Reasoning"
   "Reasoning Quality" "failure:Reasoning"
   "Completeness" "failure:Completeness"})

;; --- Classifier ---

;; --- Interface ---

;; --- Interface ---

;; --- Interface ---

;; --- Interface ---

;; --- Interface ---

;; --- Static ontology ---

(defn get-all-static-relationships
  "Get all relationships from all static ontologies."
  []
  (concat (:relationships FAILURE_ONTOLOGY_CORE)
          (:relationships SUCCESS_ONTOLOGY_CORE)
          (:relationships PROBLEM_ONTOLOGY_CORE)))

;; --- Retrieval ---

;; --- Interface ---

;; --- Interface ---

;; --- Read models ---

;; --- Interface ---

;; --- Read models ---

;; --- Interface ---

;; --- Embedding ---

(defonce ^{:private true
           :doc "model-id -> the library companion's embedder, one per model per process."}
  companion-embedders
  (atom {}))

(defn- companion-embedder
  "The shared companion embedder for model-id, created on first request. Creating one loads
   nothing; its model loads on its first embed and is never closed. The one stored in the atom
   is returned, so a creation lost to a swap! retry is never handed out."
  [model-id]
  (-> (swap! companion-embedders
             (fn [m] (if (contains? m model-id)
                       m
                       (assoc m model-id (embed-djl/embedder {:model-id model-id})))))
      (get model-id)))

(defn penalty-embedder
  "The Embedder the domain penalty embeds with: the context's :domain-penalty-embedder when
   present, else the library's sentence-transformer companion for the config's
   :embedding-model (default: the companion's), shared by the process."
  [ctx config]
  (or (:domain-penalty-embedder ctx)
      (companion-embedder (or (:embedding-model config) embed-djl/default-model-id))))

(defn- embed-one
  "ORC's per-text embedding policy over an Embedder: a nil or blank text has no vector and
   never reaches the embedder; one text per call; a failure is logged and the text has no
   vector. Returns a vector of doubles, or nil."
  [embedder text]
  (when (and text (not (str/blank? text)))
    (try
      (mapv double (first (embedder/embed-texts embedder [text])))
      (catch Exception e
        (u/log :ai.obney.orc.ontology.core.domain-penalty/embedding-failed
               :model-id (try (embedder/model-id embedder) (catch Exception _ nil))
               :error (.getMessage e))
        nil))))

(defn embedding-embed-text
  "Generate an embedding vector for text through the library's companion embedder.

   Args:
     text: String to embed
     opts: Optional map with :model-id (default: the companion's default model)

   Returns:
     Vector of doubles, or nil for a blank text or when embedding fails."
  ([text]
   (embedding-embed-text text {}))
  ([text {:keys [model-id]}]
   (embed-one (penalty-embedder {} {:embedding-model model-id}) text)))

;; --- Field analyzer workflow ---

(def ^:private sampled-field-value-schema
  [:or :string :int :double :boolean :keyword :uuid :inst
   [:vector [:or :string :int :double :boolean :keyword :uuid]]])

(def ^:private sample-record-schema
  [:map-of :keyword sampled-field-value-schema])

(def ^:private schema-form-schema
  [:or :keyword
   [:vector [:or :keyword :string
             [:map-of :keyword [:or :string :boolean]]
             [:vector :keyword]]]])

(def field-analyzer-workflow
  "ORC workflow for LLM-driven field embedding analysis.

   This workflow takes a Malli schema and optional sample data,
   then uses an LLM to determine which fields contain semantic content
   worth embedding for similarity search.

   Input keys:
   - schema: Malli [:map ...] schema to analyze
   - sample-data: Vector of sample records matching the schema (recommended: 3-5)
   - confidence-threshold: Minimum confidence to include (default: 0.7)

   Output keys:
   - embeddable-fields: Vector of field names recommended for embedding
   - confidence-scores: Map of field-name -> confidence score (0.0-1.0)
   - reasoning: Map of field-name -> explanation string"

  (orc/workflow "field-analyzer"

    ;; =========================================================================
    ;; BLACKBOARD SCHEMA
    ;; =========================================================================
    (orc/blackboard
      {
       ;; --- Inputs ---
       :schema schema-form-schema
       :sample-data [:vector sample-record-schema]
       :confidence-threshold [:double {:description "Minimum confidence to include a field (0.0-1.0)"}]

       ;; === Intermediate State ===
       :field-candidates [:vector [:map
                                   [:field-name :keyword]
                                   [:field-type :string]
                                   [:nullable :boolean]
                                   [:description {:optional true} :string]
                                   [:sample-values {:optional true}
                                    [:vector sampled-field-value-schema]]
                                   [:value-stats {:optional true} [:map
                                                                   [:sample-count {:optional true} :int]
                                                                   [:unique-count {:optional true} :int]
                                                                   [:avg-length {:optional true} :double]]]]]

       :llm-assessment [:map
                        [:fields [:vector [:map
                                           [:fieldName :string]
                                           [:shouldEmbed :boolean]
                                           [:confidence :double]
                                           [:reasoning :string]]]]]

       ;; === Outputs ===
       :embeddable-fields [:vector :keyword]
       :confidence-scores [:map-of :keyword :double]
       :reasoning [:map-of :keyword :string]})

    ;; =========================================================================
    ;; MAIN SEQUENCE
    ;; =========================================================================
    (orc/sequence "analyze"

      (orc/code "extract-metadata"
        :fn "ai.obney.orc.ontology.core.field-analyzer/extract-field-metadata"
        :reads [:schema :sample-data]
        :writes [:field-candidates])

      (orc/llm "assess-fields"
        :model "google/gemini-2.5-flash"
        :instruction "You are analyzing database fields to determine which ones contain semantic content worth embedding for similarity search.

For each field in the provided candidates, assess:

1. **Semantic Content**: Does the field contain natural language, meaningful text, or concepts that would benefit from semantic search? Consider the sample values.

2. **Embedding Value**: Would embedding this field help users find similar records? Text descriptions, narratives, and categorizations are good candidates. IDs, timestamps, and pure numbers are not.

3. **Field Type**: String fields and string vectors are candidates. UUIDs, dates, numbers, and enums typically are not worth embedding.

For EACH field, provide:
- fieldName: The field name as a string
- shouldEmbed: true if this field should be embedded, false otherwise
- confidence: Your confidence score from 0.0 to 1.0
- reasoning: Brief explanation of your decision

Examples of good embedding candidates:
- Description fields with narrative text
- Notes or comments with free-form content
- Summary or analysis fields
- Keyword or tag vectors

Examples of poor embedding candidates:
- ID fields (uuid, database IDs)
- Timestamps (created-at, updated-at)
- Status enums (active, pending, closed)
- Numeric metrics without context
- Email addresses, phone numbers, URLs

Return your assessment as a JSON object with a 'fields' array containing one assessment object per field."
        :reads [:field-candidates]
        :writes [:llm-assessment]
        :retry {:max-attempts 2 :backoff-ms [200 1000]})

      (orc/code "filter-results"
        :fn "ai.obney.orc.ontology.core.field-analyzer/filter-embeddable-fields"
        :reads [:llm-assessment :confidence-threshold]
        :writes [:embeddable-fields :confidence-scores :reasoning]))))

(defn build-field-analyzer!
  "Build the field analyzer workflow in the given context.

   Returns the sheet-id for subsequent executions."
  [ctx]
  (orc/build-workflow! ctx field-analyzer-workflow))

(defn analyze-schema
  "Execute field analysis on a schema.

   Args:
     ctx: Application context with sheet service
     sheet-id: Pre-built sheet ID (or nil to build new)
     schema: Malli schema to analyze
     sample-data: Vector of sample records
     opts: {:confidence-threshold 0.7}

   Returns:
     {:embeddable-fields [:field1 :field2]
      :confidence-scores {...}
      :reasoning {...}
      :trace-id ...}"
  [ctx sheet-id schema sample-data & {:keys [confidence-threshold]
                                       :or {confidence-threshold 0.7}}]
  (let [sid (or sheet-id (build-field-analyzer! ctx))
        result (orc/execute ctx sid
                              {:schema schema
                               :sample-data sample-data
                               :confidence-threshold confidence-threshold})]
    (if (:success? result)
      {:embeddable-fields (get-in result [:outputs :embeddable-fields])
       :confidence-scores (get-in result [:outputs :confidence-scores])
       :reasoning (get-in result [:outputs :reasoning])
       :trace-id (:trace-id result)
       :method :llm}
      {:error (:error result)
       :trace-id (:trace-id result)})))

;; --- Interface ---

;; --- Field analyzer ---

(defn- get-type-name
  "Get human-readable type name from Malli schema."
  [schema]
  (when schema
    (let [t (m/type schema)]
      (cond
        (= t :string) "string"
        (= t :int) "integer"
        (= t :double) "number"
        (= t :boolean) "boolean"
        (= t :keyword) "keyword"
        (= t :uuid) "uuid"
        (= t :any) "any"
        (= t :map) "map"
        (= t :vector) (str "vector<" (get-type-name (first (m/children schema))) ">")
        (= t :set) (str "set<" (get-type-name (first (m/children schema))) ">")
        (= t :enum) (str "enum" (vec (m/children schema)))
        (= t :maybe) (str "maybe<" (get-type-name (first (m/children schema))) ">")
        :else (str t)))))

(defn- get-field-description
  "Extract description from Malli schema properties."
  [schema]
  (when schema
    (let [props (m/properties schema)]
      (or (:description props) nil))))

(defn- extract-entry-info
  "Extract metadata from a single Malli schema entry."
  [[field-name props field-schema]]
  (let [actual-schema (if (map? props) field-schema props)
        is-optional (if (map? props) (:optional props) false)]
    {:field-name field-name
     :field-type (get-type-name actual-schema)
     :nullable is-optional
     :description (get-field-description actual-schema)}))

(defn- sample-field-values
  "Extract sample values for a field from data records.
   Returns up to max-samples unique values."
  [field-name records max-samples]
  (when (seq records)
    (->> records
         (map #(get % field-name))
         (remove nil?)
         (distinct)
         (take max-samples)
         vec)))

(defn- compute-value-stats
  "Compute statistics about sampled values."
  [values]
  (when (seq values)
    (let [string-values (filter string? values)]
      {:sample-count (count values)
       :unique-count (count (distinct values))
       :value-lengths (when (seq string-values)
                        (mapv count string-values))
       :avg-length (when (seq string-values)
                     (double (/ (reduce + (map count string-values))
                                (count string-values))))
       :all-strings? (= (count values) (count string-values))})))

(defn analyze-schema-fields
  "Analyze a Malli schema and extract field metadata with sample values.

   Args:
     schema: Malli [:map ...] schema
     sample-data: Collection of sample records (can be empty)
     opts: {:max-samples 5}

   Returns:
     Vector of field info maps, each containing:
     {:field-name :label
      :field-type \"string\"
      :nullable false
      :description \"User-provided label\"
      :sample-values [\"Acme Corp\" \"Beta Inc\"]
      :value-stats {:avg-length 8.5 :unique-count 2}}"
  [schema sample-data & {:keys [max-samples] :or {max-samples 5}}]
  (when (and schema (= :map (m/type schema)))
    (let [entries (m/entries schema)]
      (mapv (fn [entry]
              (let [base-info (extract-entry-info entry)
                    field-name (:field-name base-info)
                    samples (sample-field-values field-name sample-data max-samples)
                    stats (compute-value-stats samples)]
                (merge base-info
                       {:sample-values samples
                        :value-stats stats})))
            entries))))

;; --- Interface ---

;; --- Field analyzer ---

;; --- Interface ---

;; --- Field analyzer ---

(defn- is-optional-field?
  "Check if a schema entry is optional."
  [[_field-name props _schema]]
  (and (map? props) (:optional props)))

(defn extract-field-metadata
  "Code node executor: Extract schema structure and sample values.

   Reads:
     - schema: Malli schema (as data)
     - sample-data: Vector of sample records

   Writes:
     - field-candidates: Vector of field metadata maps

   Each field candidate includes:
     {:field-name :label
      :field-type \"string\"
      :nullable false
      :description \"...\" ;; from Malli metadata
      :sample-values [\"Acme Corp\" \"Beta Inc\" \"Gamma LLC\"]
      :value-stats {:avg-length 9.3 :unique-count 3}}"
  [{:keys [inputs]}]
  (let [schema (get inputs :schema)
        sample-data (get inputs :sample-data)
        normalized-data (when (seq sample-data)
                          (mapv (fn [record]
                                  (if (and (map? record)
                                           (some string? (keys record)))
                                    (into {} (map (fn [[k v]] [(keyword k) v]) record))
                                    record))
                                sample-data))
        field-candidates (analyze-schema-fields schema normalized-data)]
    {:field-candidates (or field-candidates [])}))

(defn filter-embeddable-fields
  "Code node executor: Post-process LLM assessment.

   Applies confidence threshold, sorts by value, returns final list.

   Reads:
     - llm-assessment: Map with :fields vector from LLM
     - confidence-threshold: Double (default 0.7)

   Writes:
     - embeddable-fields: Vector of field names (keywords)
     - confidence-scores: Map of field-name -> confidence
     - reasoning: Map of field-name -> reasoning string"
  [{:keys [inputs]}]
  (let [assessment (get inputs :llm-assessment)
        threshold (or (get inputs :confidence-threshold) 0.7)
        fields (or (:fields assessment)
                   (get assessment "fields")
                   [])
        normalized-fields (mapv (fn [f]
                                  {:field-name (or (:field-name f)
                                                   (keyword (get f "field-name"))
                                                   (keyword (get f "fieldName")))
                                   :confidence (or (:confidence f)
                                                   (get f "confidence")
                                                   0.0)
                                   :should-embed (or (:should-embed f)
                                                     (get f "should-embed")
                                                     (get f "shouldEmbed")
                                                     false)
                                   :reasoning (or (:reasoning f)
                                                  (get f "reasoning")
                                                  "")})
                                fields)
        embeddable (->> normalized-fields
                        (filter #(:should-embed %))
                        (filter #(>= (:confidence %) threshold))
                        (sort-by :confidence >))]
    {:embeddable-fields (mapv :field-name embeddable)
     :confidence-scores (into {}
                              (map (juxt :field-name :confidence)
                                   normalized-fields))
     :reasoning (into {}
                      (map (juxt :field-name :reasoning)
                           normalized-fields))}))

(defn format-field-candidates-for-llm
  "Format field candidates as a readable string for LLM prompts."
  [field-candidates]
  (str/join "\n\n"
            (map (fn [{:keys [field-name field-type description sample-values value-stats]}]
                   (str "Field: " (name field-name) "\n"
                        "Type: " field-type "\n"
                        (when description
                          (str "Description: " description "\n"))
                        (when (seq sample-values)
                          (str "Sample values:\n"
                               (str/join "\n"
                                         (map-indexed
                                          (fn [i v]
                                            (str "  " (inc i) ". "
                                                 (if (string? v)
                                                   (str "\"" (subs v 0 (min 100 (count v)))
                                                        (when (> (count v) 100) "...") "\"")
                                                   (pr-str v))))
                                          sample-values))
                               "\n"))
                        (when (:avg-length value-stats)
                          (str "Avg length: " (format "%.1f" (:avg-length value-stats)) " chars\n"))
                        (when (:unique-count value-stats)
                          (str "Unique values in sample: " (:unique-count value-stats)))))
                 field-candidates)))

(defn schema-hash
  "Generate a hash for caching schema analysis results."
  [schema]
  (str (hash (pr-str schema))))

(def ^:private colbert-semantic-fields
  "Fields that are commonly semantic and good for ColBERT indexing."
  #{:label :name :title :description :definition :summary
    :content :text :explanation :reasoning :notes :comment})

(def ^:private colbert-non-semantic-fields
  "Fields that are NOT good for ColBERT indexing."
  #{:id :uri :uuid :code :created-at :updated-at :timestamp
    :source-id :entity-type :confidence :score})

(defn detect-colbert-fields
  "Detect which fields from concepts should be indexed in ColBERT.

   Analyzes the structure of concept maps to find text-rich semantic fields
   suitable for late-interaction neural retrieval.

   Args:
     concepts - Vector of concept maps

   Returns:
     {:colbert-fields [:label :description ...]
      :reasoning {:field-name \"reason\" ...}}"
  [concepts]
  (if (empty? concepts)
    {:colbert-fields [:label :description]
     :reasoning {:default "No concepts provided, using default fields"}}
    (let [
          sample (take 10 concepts)
          all-keys (into #{} (mapcat keys sample))

          semantic-found (filterv #(contains? all-keys %) colbert-semantic-fields)

          other-keys (set/difference all-keys
                                     colbert-semantic-fields
                                     colbert-non-semantic-fields)

          additional-semantic-strings
          (->> other-keys
               (filter (fn [k]
                         (let [values (keep k sample)
                               string-vals (filter string? values)]
                           (and (seq string-vals)
                                (> (/ (count string-vals) (max 1 (count values))) 0.5)
                                (> (/ (reduce + (map count string-vals))
                                      (max 1 (count string-vals)))
                                   20)))))
               vec)

          additional-semantic-vectors
          (->> other-keys
               (filter (fn [k]
                         (let [values (keep k sample)
                               vector-vals (filter sequential? values)
                               non-empty-vectors (filter seq vector-vals)]
                           (and (seq vector-vals)
                                (> (/ (count vector-vals) (max 1 (count values))) 0.5)
                                (seq non-empty-vectors)
                                (every? (fn [v] (every? string? v))
                                        non-empty-vectors)))))
               vec)

          colbert-fields (vec (concat semantic-found
                                      additional-semantic-strings
                                      additional-semantic-vectors))

          reasoning (into {}
                          (concat
                           (for [f semantic-found]
                             [f "Known semantic field type"])
                           (for [f additional-semantic-strings]
                             [f "String field with substantial average length"])
                           (for [f additional-semantic-vectors]
                             [f "Vector of strings field"])))]

      {:colbert-fields (if (seq colbert-fields)
                         colbert-fields
                         [:label :description])
       :reasoning (if (seq reasoning)
                    reasoning
                    {:default "Using default fields"})})))

(defn detect-embedding-fields-heuristic
  "Detect embedding fields using heuristics (no LLM).

   Uses detect-colbert-fields logic - suitable when LLM is unavailable
   or for performance-critical paths.

   Args:
     concepts - Vector of concept maps

   Returns:
     {:embedding-fields [:label :description ...]
      :reasoning {:field-name \"reason\" ...}
      :method :heuristic}"
  [concepts]
  (let [{:keys [colbert-fields reasoning]} (detect-colbert-fields concepts)]
    {:embedding-fields colbert-fields
     :reasoning reasoning
     :method :heuristic}))

(defn detect-embedding-fields
  "Detect which fields from concepts should be used for embedding.

   When called with ctx (2-arity), uses LLM-driven ORC workflow to analyze
   field samples and determine which are semantically meaningful. Falls back
   to heuristics if workflow execution fails or ctx is not provided.

   The LLM approach:
   - Analyzes actual sample values, not just field names
   - Works with any datasource without hardcoded field lists
   - Provides reasoning for each decision

   Args:
     concepts - Vector of concept maps (1-arity, uses heuristics)
     ctx - Context with :event-store for sheet execution (2-arity, uses LLM)
     concepts - Vector of concept maps

   Returns:
     {:embedding-fields [:label :description ...]
      :reasoning {:field-name \"reason\" ...}
      :confidence-scores {:field-name 0.95 ...}  ;; Only with LLM
      :method :llm|:heuristic}"
  ([concepts]
   (detect-embedding-fields-heuristic concepts))

  ([ctx concepts]
   (if (nil? ctx)
     (detect-embedding-fields-heuristic concepts)
     (try

       (let [analyze-schema #'analyze-schema
             sample-data (vec (take 10 concepts))
             result (analyze-schema ctx nil nil sample-data :confidence-threshold 0.6)]
         (if (:error result)
           (do
             (u/log :ai.obney.orc.ontology.core.field-analyzer/llm-workflow-failed :error (:error result) :trace-id (:trace-id result))
             (detect-embedding-fields-heuristic concepts))
           {:embedding-fields (:embeddable-fields result)
            :reasoning (:reasoning result)
            :confidence-scores (:confidence-scores result)
            :trace-id (:trace-id result)
            :method :llm}))
       (catch Exception e
         (u/log :ai.obney.orc.ontology.core.field-analyzer/llm-workflow-exception :error (.getMessage e))
         (detect-embedding-fields-heuristic concepts))))))

;; --- Evidence guard ---

(def judge-score-event-type
  "The engine's judge-evidence event. The guard reads it by TYPE and TAG
   only — no code dependency on components/evaluation-service, which is deliberate:
   the ontology-side guard ships regardless of whether the engine-side
   `:no-evidence` outcome (ADR 0023, proposed to the maintainer as CC-14)
   ever lands."
  :judge/score-emitted)

(def ^:private starvation-patterns
  "Feedback shapes in which a judge SAYS its input was absent.

   This is not sentiment analysis and not a quality heuristic — every
   pattern here matches a judge REPORTING the absence of the material it
   was asked to judge, which is a fact about the evaluation harness rather
   than about the response. The last pattern is the 1.0-scoring judge from
   the incident: reasoning from an assumed document is the same starvation
   as scoring against an empty one, and it is the arm a score-based filter
   would have missed entirely."
  [#"(?i)\binput\s+context\b[^.]{0,60}?\b(?:was|is)\s+empty\b"
   #"(?i)\bempty\s+input\s+context\b"
   #"(?i)\b(?:no|missing|absent)\s+input\s+context\b"
   #"(?i)\bcontext\b[^.]{0,60}?\b(?:was|is)\s+empty\b"
   #"(?i)\bempty\s*\(\s*json\s*\{\s*\}\s*\)"
   #"(?i)\bcontext\b[^.]{0,40}?\bwas\s+not\s+provided\b"
   #"(?i)\bno\s+(?:source\s+)?(?:document|documents|evidence|context|input|excerpt|excerpts|material)\s+(?:was|were)?\s*(?:provided|supplied|available|given|present)\b"
   #"(?i)\b(?:document|source|context|input)\s+(?:was|is)\s+(?:not\s+provided|unavailable|missing)\b"
   #"(?i)\bnothing\s+(?:was\s+)?(?:provided|supplied)\s+to\s+(?:judge|evaluate|assess|score)\b"
   #"(?i)\bassum(?:e|ed|ing)\s+(?:that\s+)?the\s+(?:document|source|context|input)\s+(?:exists|existed|is\s+correct)\b"])

(def min-substantive-feedback-chars
  "Below this, a judge's feedback is too thin for the cheap check to read
   either way, so the occurrence goes to the verifier instead of being
   guessed at in either direction. Deliberately low: the deterministic
   layer must own the COMMON case, and real judge feedback in this system
   is a paragraph, not a phrase."
  40)

(defn starved-feedback?
  "True when a judge's own feedback reports that it had no input to judge."
  [feedback]
  (boolean (and (string? feedback)
                (some #(re-find % feedback) starvation-patterns))))

(def verifier-model
  "A DIFFERENT model family from the grounding judges under inspection —
   asking a judge from the same family whether a sibling's explanation is
   grounded reproduces the sibling's blind spot. Pinned as a default the
   caller can override, mirroring RR-2's config-slot pattern."
  "qwen/qwen3.5-flash-02-23")

(def ^:private verifier-instruction
  "You are checking whether an evaluation's written explanation REFERENCES REAL
EVIDENCE from the material it was given, or whether it was produced without
anything to look at.

You are NOT judging whether the evaluation's verdict was correct, kind, or
well-calibrated. Exactly one question: does this explanation cite something
concrete that could only have come from real input — a quoted phrase, an
identifier, a number, a named section — or is it generic, hypothetical, or
explicitly reasoning about material it says it did not receive?

Answer with `true` when the explanation is anchored in real material, and
`false` when it is not. When you cannot tell, answer `false` — an evaluation
whose grounding cannot be established must not become a durable claim.")

(def ^:private verdict-schema
  "The verifier's declared reply: one closed field whose value is the word
   `true` or `false`. ORC's strict reply mode holds the provider to it, so a
   verdict is never prose. `grounding-established?` still reads the word."
  [:enum "true" "false"])

(defn- verifier-workflow
  [model]
  (let [orc #'orc/workflow
        blackboard #'orc/blackboard
        llm #'orc/llm]
    (orc "ontology-evidence-explanation-verifier"
         (blackboard {:explanation :string
                      :grounded-verdict verdict-schema})
         (llm "verify-explanation"
              :model model
              :instruction verifier-instruction
              :reads [:explanation]
              :writes [:grounded-verdict]
              :options {:max-retries 3
                        :retry-delay-ms [500 1500 3000]}))))

(def ^:private surrounding-quoting
  "Whitespace and the quoting a model wraps a one-word answer in. Deliberately
   TINY: every character added here is a new way for prose to be mistaken for a
   verdict. Markdown emphasis and trailing punctuation are NOT in it — a field
   that needs them stripped is no longer a one-word answer."
  #"(?:^[\s\"'`]+)|(?:[\s\"'`]+$)")

(defn grounding-established?
  "Did the verifier's `:grounded-verdict` field ESTABLISH grounding?

   True only when the field, after trimming whitespace and any surrounding
   quoting, is exactly the word `true` (any case). Prose, a template echo, a
   multi-word answer, an empty field, `nil` — all of it means grounding was NOT
   established, which is the same answer as `false`.

   WHY SO STRICT (CC-4b measured this; evidence in orc-sessions
   `doc/build-timeline/evidence/cc4b/`). The predecessor asked only whether the
   field contained the token `true` anywhere. On 8 of 30 real verifier calls the
   forced tool call was dropped upstream and dscloj silently reissued in marker
   mode, so the field came back carrying leaked `</think>` reasoning and/or an
   echoed `{grounded-verdict}` template. In three of those the model had stated
   `false` — once six times over — and an incidental `true`, quoted from the
   instruction or from the very explanation under inspection, was enough to
   return GROUNDED. A verdict is a one-word answer; anything longer is the
   model thinking out loud, and thinking out loud is not a verdict.

   This is the contract the guard's fail-CLOSED promise rests on, so it is
   asymmetric ON PURPOSE: a field that fails to parse costs a deferred claim,
   which is re-derivable; a field misread as `true` costs a fabricated one,
   which is not.

   ONE OF THE EIGHT IS NOT OURS, recorded here so it is not re-diagnosed. In
   arm-2 call 04 the field was the literal `{grounded-verdict}` placeholder
   while the model's final block was a correctly formed
   `[[ ## grounded-verdict ## ]] true`. That verdict was lost UPSTREAM:
   `dscloj.core/parse-output`'s `extract-field` (fork 41ef3e20,
   `src/dscloj/core.clj`) selects with `re-find`, which returns the FIRST
   marker occurrence. Replaying that captured 9,643-char response through the
   same regex yields, in order, `{grounded-verdict}`, `{true/false}`, `true`,
   `true` — the two real answers are the last two, and dscloj returns the
   first. Our side never sees the raw text; it reads an already-parsed field,
   so there is no occurrence for us to choose. Strict extraction cannot
   recover a verdict dscloj discarded; it only guarantees the loss lands on
   the safe side. Reported as an upstream finding alongside ADR 0025's
   `tool_choice` key fix, which removes the marker fallback that produces
   these fields in the first place."
  [raw-verdict]
  (= "true" (-> raw-verdict
                str
                (str/replace surrounding-quoting "")
                (str/lower-case))))

(defn default-explanation-verifier
  "The REAL layer-2 verifier: a one-node LLM workflow asking whether an
   explanation references real evidence from the input.

   orc-service is resolved lazily (the ontology's established pattern for
   optional heavy paths) so requiring this namespace never drags an LLM
   stack onto the load path, and so the deterministic layer is provably
   reachable without one.

   Fails CLOSED, and `grounding-established?` is what makes that true rather
   than aspirational: an unreachable verifier, a failed workflow AND a verdict
   field that is anything other than a one-word `true` all return false. An
   evidence-starved claim that slips through is the failure this slice exists
   to prevent; a claim deferred because grounding could not be established is
   recorded as an exclusion and can be re-derived."
  [ctx {:keys [explanation model]}]
  (try
    (let [build! #'orc/build-workflow!
          execute #'orc/execute
          sheet-id (build! ctx (verifier-workflow (or model verifier-model)))
          result (execute ctx sheet-id {:explanation (str explanation)})]
      (if (= :success (:status result))
        (grounding-established? (get-in result [:outputs :grounded-verdict]))
        (do (u/log :ai.obney.orc.ontology.core.evidence-guard/verifier-workflow-failed :status (:status result))
            false)))
    (catch Exception e
      (u/log :ai.obney.orc.ontology.core.evidence-guard/verifier-unavailable :error (.getMessage e))
      false)))

(defn verifier-fn
  "The injected-capability seam: the context may carry
   `:ontology/evidence-verifier`; otherwise the real implementation is
   used."
  [ctx]
  (or (:ontology/evidence-verifier ctx) default-explanation-verifier))

(defn declared-basis
  "What a delta says its content rests on, normalised.

   Absent means DERIVED, never `nil`: a pre-CC-6 delta carrying only
   `:from-legacy-corpus` keeps exactly the meaning it had, and everything else
   defaults to `:judged-occurrences` — the strict arm. A new field cannot
   loosen an old delta."
  [{:keys [evidence-basis from-legacy-corpus]}]
  (or evidence-basis
      (if from-legacy-corpus :legacy-corpus :judged-occurrences)))

(def declared-bases-admitted
  "The bases that stand WITHOUT resolvable judge evidence, because they assert
   something other than a judgement:

     :legacy-corpus             a prior corpus, whose judgements predate the
                                guard and cannot be re-resolved.
     :classification-signature  the deterministic input the classifier keyed
                                on — a fact about what was asked, recorded
                                before anything could have judged the answer.
     :emitted-artifact          a verbatim artifact the engine itself produced,
                                recorded from the completion event that
                                produced it.
     :emitted-artifact-outcome  RR-20: a verbatim artifact PLUS the engine's
                                own deterministic execution-outcome (bookend
                                `:status`) recorded with it — still a fact
                                about what happened, never a judge's verdict.
     :campaign-verdict          RR-20: RR-19's durable campaign verdict
                                (`:harvest/tree-class-occurrence-recorded`
                                `:success`) reinforcing a shape claim a
                                bookend already created — a distinct,
                                LATER mechanical fact from
                                `:emitted-artifact-outcome`, still no
                                occurrence named, still never a judge's
                                verdict.
     :authored                  designer-written corpus knowledge (CC-9d). A
                                curated guard has no occurrences by
                                construction: nothing judged it, because
                                nothing could have. Authorship is a true,
                                auditable statement about where the content
                                came from, which is precisely the category
                                this set exists for.

   `:judged-occurrences` is deliberately ABSENT: it is the arm that means
   'resolve my episodes', and a delta declaring it while naming none is exactly
   the ungrounded assertion this guard exists to refuse.

   CC-9d ADDED `:authored` HERE RATHER THAN BUILDING A SECOND EXEMPTION ROUTE,
   and that is the whole point: the seeding path needs exactly what this set
   already grants — admission for a delta that names no occurrence — so a
   parallel bypass would be a second way past the guard, which is how a guard
   stops meaning anything. What authorship additionally buys (enforcement) is
   granted downstream in the claim fold, where the spec puts it, NOT here. The
   ONE rule below is unchanged: a delta that DOES name occurrences is resolved
   normally whatever it declares."
  #{:legacy-corpus :classification-signature :emitted-artifact
    :emitted-artifact-outcome :campaign-verdict :authored})

(defn occurrence-explanations
  [occurrence-verdicts]
  (->> occurrence-verdicts
       (mapcat (comp #(map :feedback %) :evidence))
       (remove str/blank?)
       vec))

(def guard-events
  (names/name-types :living-description/promotion-evidence-excluded
               :living-description/claim-deltas-refused))

(defmulti claim-guard*
  "Apply one guard event to the claim-guard read-model state.
   State: {granularity {target-id {:excluded-evidence [...] :refusals [...]}}}"
  (fn [_state event] (names/canonical-name (:event/type event))))

(defmethod claim-guard* :default [state _event] state)

(defmethod claim-guard* :living-description/promotion-evidence-excluded
  [state event]
  (update-in state [(:granularity event) (:target-identifier event) :excluded-evidence]
             (fnil conj [])
             {:reason (:reason event)
              :episodes (:episodes event)
              :operation (:operation event)
              :kind (:kind event)
              :content (:content event)
              :settled-by (:settled-by event)
              :excluded-at (:excluded-at event)}))

(defmethod claim-guard* :living-description/claim-deltas-refused
  [state event]
  (update-in state [(:granularity event) (:target-identifier event) :refusals]
             (fnil conj [])
             {:reason (:reason event)
              :attempted-version (:attempted-version event)
              :current-version (:current-version event)
              :delta-count (:delta-count event)
              :refused-at (:refused-at event)}))

;; --- Static ontology ---

(defn static-ontology-get-concept-by-uri
  "Find a concept by its URI across all static ontologies."
  [uri]
  (first (filter #(= uri (:uri %)) (get-all-static-concepts))))

(defn get-failure-concept-for-dimension
  "Map evaluation dimension name to root failure concept URI."
  [dimension-name]
  (get static-ontology-dimension->failure-uri dimension-name))

;; --- Queries ---

(defn queries-tenant-scoped? [ctx]
  (some? (:tenant-id ctx)))

;; --- Retrieval ---

(defn format-rich-pattern
  "Format a pattern with its conditions and actions for LLM injection.

   Produces multi-line entries when the pattern carries rich tree-design
   context (a tree-DSL snippet in :action-taken.target plus a :reason
   and an :expected-outcome at the top level). Lower-fidelity patterns
   fall back to the single-line label format.

   For RLM tree-design principles, the multi-line form surfaces:
     - the named pattern (Action),
     - the WHY behind the rule (Why, from :action-taken.reason),
     - what success looks like (Expected outcome, from :expected-outcome),
     - the tree-DSL snippet rendered as a Clojure code block.

   Works for any domain (drone, legal, sales, construction, RLM tree-design)."
  [pattern]
  (let [{:keys [label context-conditions action-taken confidence avg-score
                count evidence-episodes expected-outcome]} pattern

        conditions-str (when (and context-conditions (seq context-conditions))
                         (->> context-conditions
                              (map (fn [[k v]]
                                     (let [field-name (name k)
                                           value-str (cond
                                                       (number? v) (if (float? v)
                                                                     (format "%.1f" (double v))
                                                                     (str v))
                                                       (coll? v) (str "[" (str/join " " (map #(if (float? %) (format "%.1f" %) %) v)) "]")
                                                       :else (str v))]
                                       (str field-name "=" value-str))))
                              (str/join ", ")))

        {action-type :type
         action-target :target
         action-reason :reason} action-taken

        target-str (when action-target
                     (if (coll? action-target)
                       (str "[" (str/join " " (map #(if (float? %) (format "%.1f" %) %) action-target)) "]")
                       (str action-target)))

        action-summary (when action-type
                         (str action-type (when target-str " (see code block below)")))

        score (or avg-score confidence 0.8)

        episode-count (or evidence-episodes count)]

    (cond
      (and conditions-str
           action-type
           (or action-reason expected-outcome target-str))
      (let [header (str "- **" (or action-type label) "** — when " conditions-str
                        (format " (%.0f%% confidence" (* 100 score))
                        (when (and episode-count (pos? episode-count))
                          (str ", " episode-count " episode" (when (> episode-count 1) "s")))
                        ")")
            target-block (when target-str
                           (str "\n  - Action:\n    ```clojure\n    " target-str "\n    ```"))
            reason-line (when action-reason
                          (str "\n  - Why: " action-reason))
            outcome-line (when expected-outcome
                           (str "\n  - Expected outcome: " expected-outcome))]
        (str header target-block reason-line outcome-line))

      (and conditions-str action-summary)
      (str "- When " conditions-str ": " action-type
           (when target-str (str " to " target-str))
           (format " (%.0f%% success" (* 100 score))
           (when (and episode-count (pos? episode-count))
             (str ", " episode-count " episodes"))
           ")")

      :else
      (str "- **" label "**"
           (format " (%.0f%% confidence" (* 100 (or confidence 0.8)))
           (when (and episode-count (pos? episode-count))
             (str ", " episode-count " episodes"))
           ")"))))

(defn format-context-for-llm
  "Format ontology context for injection into LLM prompts.

   Converts the rich ontology context into a markdown-formatted string
   suitable for inclusion in an LLM system prompt.

   Args:
     context: Map containing:
       - :recommended-patterns - Success patterns to use
       - :patterns-to-avoid - Failure patterns to avoid
       - :related-concepts - Neighborhood expansion results
       - :problem-hierarchy - Problem type with parent/child
       - :few-shot-trees - Similar successful trees
     opts: Configuration map
       :include #{:patterns :failures :related :hierarchy :examples}
       :max-items - Max items per section (default 5)

   Returns:
     Formatted markdown string for prompt injection, or nil if empty"
  [context {:keys [include max-items]
            :or {include #{:patterns :related}
                 max-items 5}}]
  (let [sections (atom [])

        _ (when (and (contains? include :hierarchy)
                     (:problem-hierarchy context))
            (let [h (:problem-hierarchy context)]
              (swap! sections conj
                     (str "### Problem Context\n"
                          "**Type:** " (:label h) "\n"
                          (when (:description h)
                            (str "**Description:** " (:description h) "\n"))
                          (when (seq (:broader h))
                            (str "**Category:** " (str/join ", " (map :label (:broader h)))))))))

        _ (when (and (contains? include :patterns)
                     (seq (:recommended-patterns context)))
            (let [patterns (:recommended-patterns context)
                  has-rich-context? (some #(and (:context-conditions %) (:action-taken %)) patterns)
                  dedupe-key (fn [p]
                               (let [conds (:context-conditions p)
                                     action (:action-taken p)]
                                 (str (pr-str (sort-by first conds))
                                      "|" (:type action) "|" (pr-str (:target action)))))
                  deduped-patterns (->> patterns
                                        (filter #(and (:context-conditions %) (:action-taken %)))
                                        (group-by dedupe-key)
                                        (map (fn [[_ group]]
                                               (let [best (apply max-key :confidence group)]
                                                 (assoc best
                                                        :count (reduce + 0 (keep :count group))
                                                        :evidence-episodes (count group)))))
                                        (sort-by :confidence >)
                                        vec)
                  final-patterns (if (seq deduped-patterns) deduped-patterns patterns)]
              (swap! sections conj
                     (if has-rich-context?
                       (str "### Learned Rules from Success Patterns\n"
                            (->> final-patterns
                                 (take max-items)
                                 (map format-rich-pattern)
                                 (str/join "\n")))
                       (str "### Recommended Patterns\n"
                            (->> final-patterns
                                 (take max-items)
                                 (map #(str "- **" (:label %) "**: " (:description %)))
                                 (str/join "\n")))))))

        _ (when (and (contains? include :failures)
                     (seq (:patterns-to-avoid context)))
            (swap! sections conj
                   (str "### Patterns to Avoid\n"
                        (->> (:patterns-to-avoid context)
                             (take max-items)
                             (map #(str "- **" (or (:description %) (:failure-uri %)) "**"
                                        (when (:frequency %)
                                          (str " (frequency: " (format "%.0f%%" (* 100 (:frequency %))) ")"))))
                             (str/join "\n")))))

        _ (when (and (contains? include :related)
                     (seq (:related-concepts context)))
            (swap! sections conj
                   (str "### Related Concepts\n"
                        (->> (:related-concepts context)
                             (take max-items)
                             (map #(let [concept (static-ontology-get-concept-by-uri (:uri %))]
                                     (str "- **" (or (:label concept) (:uri %)) "**"
                                          (when (:description concept)
                                            (str ": " (:description concept))))))
                             (str/join "\n")))))

        _ (when (and (contains? include :examples)
                     (seq (:few-shot-trees context)))
            (swap! sections conj
                   (str "### Similar Successful Trees\n"
                        (->> (:few-shot-trees context)
                             (take max-items)
                             (map #(str "- Tree `" (:tree-id %) "`"
                                        (when-let [pm (:problem-match %)]
                                          (str " (success rate: " (format "%.0f%%" (* 100 (:success-rate pm))) ")"))
                                        (when (seq (:matching-patterns %))
                                          (str "\n  Patterns: " (str/join ", " (:matching-patterns %))))))
                             (str/join "\n")))))]

    (when (seq @sections)
      (str "## Relevant Knowledge\n\n" (str/join "\n\n" @sections)))))

;; --- Todo processors ---

(def recurrence-verdicts #{:success :failure :timeout})

(defn worked-pattern-trait
  "RR-20: the `:content` of the SHAPE'S `:strength` claim — a class's worked
   pattern for the tree identified by `fingerprint`. Identity is now PER
   SHAPE (`[:strength (worked-pattern-trait fp)]`), not one fixed literal per
   class: a class that succeeds with two shapes keeps two distinct claims,
   and a re-success of one can only ever reinforce its own. Phrased as a
   readable trait (CC-3's `assemble-summary` renders claim content into
   `:summary`, which ColBERT indexes) rather than as a bare sentinel, while
   still embedding the fingerprint so the identity is genuinely per-shape."
  [fingerprint]
  (str "emits the " fingerprint " worked tree for tasks of this class"))

(defn failed-shape-trait
  "RR-20: the `:content` of the SHAPE'S `:weakness` claim — a class's failed
   shape for the tree identified by `fingerprint`. Distinct kind AND distinct
   content from `worked-pattern-trait` at the same fingerprint, so a shape
   that fails once and later succeeds (a repair) records TWO claims that
   never touch each other, per `WorkedPatternsAreProvenNotMerelyRecent`."
  [fingerprint]
  (str "emitted the " fingerprint " tree for tasks of this class and it failed"))

(defn shape-claim
  "The claim this writer owns for `kind`+`trait` (one shape, one section), or
   nil. Identity is `[kind trait]` — the same key every time this exact shape
   recurs in this exact section, which is what makes reinforcement (rather
   than a rival entry) possible."
  [claims kind trait]
  (first (filter #(and (= kind (:kind %)) (= trait (:content %))) claims)))

(defn shape-delta
  "The ONE claim operation one shape's bookend expresses, scoped to a single
   `[kind trait]` identity (one fingerprint, one section — :strength or
   :weakness). RR-20 narrows what the ADR 0021 ratchet-removal note below
   still explains: THIS `:edit` can only ever reword the SAME shape's claim,
   never swap a different shape's source in over it — the class-level 'one
   slot, last write wins' defect CV-2 originally had is gone because the slot
   is now per-shape.

     no claim for THIS shape yet    -> :add
     same source as recorded        -> :support   (a repeat emit is
                                                    CORROBORATION that this
                                                    is the class's worked/
                                                    failed shape)
     different source, SAME shape   -> :edit       (rare: the fingerprint
                                                    normalizes away :fn/
                                                    :instruction content, so
                                                    two emits can share a
                                                    shape while differing in
                                                    exact source text —
                                                    reinforces AND rewords
                                                    in place)

   `evidence-basis` (RR-20) declares what this rests on and DIFFERS by
   caller: the bookend writer (`enrich-tree-class-with-emitted-dsl!`) always
   passes `:emitted-artifact-outcome` — the engine's own deterministic
   execution outcome (the bookend's `:status`) recorded together with the
   artifact it produced. The occurrence-corroboration writer
   (`corroborate-worked-patterns-from-occurrence!`) always passes
   `:campaign-verdict` — a SEPARATE, LATER mechanical fact (the whole
   campaign, not just this Phase-2 execution, reached :success) — and ONLY
   ever reaches the `:support` branch (it reinforces an existing claim, it
   never creates or rewords one). Neither basis names an occurrence, so
   CC-7 can never validate the claim and CC-9's gate can never let it
   enforce from either alone; `:campaign-verdict` support is durable via
   `read-models/reinforce-claim`'s `:verdict-corroborations` counter."
  [existing kind trait source-text evidence-basis]
  (let [base {:kind kind
              :content trait
              :context-guard nil
              :recommendation source-text
              :episodes []
              :from-legacy-corpus false
              :evidence-basis evidence-basis}]
    (cond
      (nil? existing)
      (assoc base :operation :add)

      (= source-text (:recommendation existing))
      (assoc base :operation :support :target-claim (:claim-id existing))

      :else
      (assoc base :operation :edit :target-claim (:claim-id existing)))))

(def claim-delta-retry-attempts
  "RR-20: how many times `record-claim-deltas-with-retry!` re-reads and
   retries after a `:stale-claim-set` refusal before giving up (each retry
   is a fresh read, so this bounds worst-case work, not correctness — the
   loop always converges once writers stop racing)."
  5)

(defn claim-delta-write-lost-the-race?
  "RR-20: true when `record-claim-deltas` needs to be retried against a
   fresh read, on EITHER of the two distinct ways a concurrent writer can
   beat this one to `class-id`'s claim set:

     1. `:ontology/refused` — the HANDLER's own pre-check
        (`recorded-claim-delta-count` vs our `:claim-set-version`) found the
        version already stale before it even tried to append.
     2. `::anom/conflict` — the version was current when the handler
        checked, but a DIFFERENT concurrent append committed between that
        check and this one's own append; the event-store's CAS predicate
        (compared at the `dosync` boundary, not the handler's read) is what
        catches THIS race, and it returns the anomaly directly rather than
        the handler's `:ontology/refused` map — the handler never runs its
        own refusal branch for this case, because ITS pre-check passed.
   Missing either arm silently drops a concurrent writer's delta: this is
   what RR-20's fail-then-repair scenario (two claim-affecting bookends with
   no synchronizing sleep) exercises for real, and is the root cause the
   debug session for this slice traced before landing this function."
  [result]
  (or (boolean (:ontology/refused result))
      (= :cognitect.anomalies/conflict (:cognitect.anomalies/category result))))

(defn emitted-tree-source-text
  "RR-20 (OfferedPatternsAreUsable): the EXACT text to offer, preferring
   RR-6's `:generated-tree-source` (the re-emission authority — real
   production bookends always carry it alongside `:generated-tree`, per
   `rlm-tree-executor`'s `execute-tree`) and falling back to `(pr-str
   generated-tree)` only for a bookend that predates that field entirely
   (replay of pre-RR-6 events). Never prefers `pr-str` when the exact source
   is available — that was the defect this slice's `a-pattern-is-offered-
   as-its-exact-recorded-source` test names."
  [{:keys [generated-tree generated-tree-source]}]
  (or generated-tree-source (some-> generated-tree pr-str)))

(defn- average-confidence
  "Average :confidence across a description body's :strengths vector.
   Returns 0.0 for empty/missing strengths."
  [body]
  (let [strengths (:strengths body)
        confidences (keep :confidence strengths)]
    (if (seq confidences)
      (double (/ (reduce + confidences) (count confidences)))
      0.0)))

(defn- effective-granularity
  "R05b: route per-document granularity by body :scope when set. R05a's
   behavioral seeds are recorded at :tree-fingerprint, but their body carries
   :scope :behavioral-subtree. The indexer surfaces this as a distinct
   metadata granularity so search-descriptions :granularity
   :behavioral-subtree filters cleanly. Legacy descriptions without
   :scope (and explicit :scope :tree-class) keep their original
   granularity — additive routing only kicks in for :behavioral-subtree."
  [d]
  (let [scope (-> d :body :scope)]
    (if (= scope :behavioral-subtree)
      :behavioral-subtree
      (:granularity d))))

(defn search-target-id
  "The identifier of a description's target as a search row's `:document-metadata` carries it:
   a keyword as its name (`:orc/code` as \"code\"), a UUID as its string, a vector of
   identifiers as the vector of theirs, and any other identifier as it is."
  [target-id]
  (cond (keyword? target-id) (name target-id)
        (uuid? target-id) (str target-id)
        (vector? target-id) (mapv search-target-id target-id)
        :else target-id))

(defn build-document-collection
  "Convert the flattened description records into the
   (:collection, :document-ids, :document-metadatas) tuple required by
   colbert/create-index!.

   Document content = the description's :summary (the field designed for
   retrieval embedding). Metadata carries granularity + target-id +
   average confidence + last-update so post-retrieval filtering and the
   downstream LLM reranker (C-2b-2) can reason about each match."
  [descriptions]
  (reduce
    (fn [{:keys [collection document-ids document-metadatas] :as acc} d]
      (let [content (or (-> d :body :summary) "")
            g (effective-granularity d)
            doc-id (str g ":" (pr-str (:target-id d)))
            metadata {:granularity g
                      :target-id (:target-id d)
                      :confidence (average-confidence (:body d))
                      :last-update (str (:recorded-at d))}]
        (-> acc
            (assoc :collection (conj collection content))
            (assoc :document-ids (conj document-ids doc-id))
            (assoc :document-metadatas (conj document-metadatas metadata)))))
    {:collection [] :document-ids [] :document-metadatas []}
    descriptions))

;; --- Serialization ---

(def default-harvest-config
  "Conservative defaults. Only a class with real recurring volume (>= 10),
   EVERY judge dimension clearing :dimension-floor over its most recent
   :dimension-window scored occurrences, EVERY one of its last
   :consistency-window scored occurrences clearing :consistency-floor, is
   harvested. Shape coherence is reported beside the gate and never gates it
   (see the RR-21 note on the harvest gate).

   Mirrors specs/ontology.allium's config block:
     promotion_occurrence_threshold = 10   maximum_shape_ratio = 0.5
     consistency_window = 5                consistency_floor  = 0.75
     dimension_floor = 0.75                dimension_window   = 10

   CC-24b (ADR 0029, MEASURED) moved both floors 0.8 -> 0.75 and made them
   mean something chosen. `evaluation/core/scale.clj` maps a discrete 1-5
   judge scale by (n-1)/(max-min), so the achievable per-occurrence set at one
   judge is exactly {0, 0.25, 0.5, 0.75, 1.0}. 0.8 sat in the GAP between band
   4 (described to the judge as good work) and band 5, so it silently read
   'PERFECT ONLY': every floor in {0.60, 0.70, 0.75} produced identical gate
   behaviour on the real corpus, as did every floor in {0.80, 0.90, 1.00}.
   0.75 is the lattice point that says what we mean — band 4 or better
   qualifies — and 'good work counts' is now an explicit policy rather than an
   accident of where a number fell between bands. If band 4 later proves too
   permissive the lever is one ratified value ON the lattice (0.75 -> 1.00),
   not a redesign. Anything reading these as '80%' is wrong; they are lattice
   points, and the spec says so.

   :dimension-window is new: the dimension axis reads a TRAILING window, never
   a raw lifetime mean (see every-dimension-qualified?)."
  {:min-occurrences    10
   :dimension-floor    0.75
   :dimension-window   10
   :consistency-window 5
   :consistency-floor  0.75
   :max-shapes-ratio   0.5})

(def floor-comparison-tolerance
  "The spec's `config floor_comparison_tolerance` (CC-29): floor verdicts are
   exact on the DISCRETE judge scale. Judge scores are band values on a 1-5
   scale mapped (n-1)/4 — the achievable set is {0, 0.25, 0.5, 0.75, 1.0},
   quantum 0.25 at one judge (0.25/J when J judges are averaged). CORRECTED
   2026-08-12: this said 0.05, which was never true of the shipped scale; the
   tolerance argument only gets SAFER with the real, larger quantum. That the
   FLOORS sit between bands is CC-24's crux, not this tolerance's concern. Any
   legitimate below-floor mean differs from the floor by at
   least quantum/occurrence-count — orders of magnitude above binary-
   representation error, which is what actually produced a rejection: a class
   whose every score was exactly 0.8 projected its lifetime mean as
   0.7999999999999999 (double accumulation) and was rejected by the >= 0.8
   floor (measured, CC-26 real-stream check). A floor comparison therefore
   tolerates representation error strictly smaller than the scale's quantum;
   the tolerance can never change a verdict between two values the scale can
   actually distinguish.

   SAFE WINDOW: legitimate distinctions are >= quantum/count (>= 0.25/40 =
   6.25e-3 at forty occurrences, and larger below that; ~1e-5 even at absurd
   counts —
   realistic counts), representation error is ~1e-13, so 1e-9 keeps at least
   three orders of magnitude of margin on EACH side. Applied at the floor-
   COMPARISON seam only — `x >= floor` becomes `x >= (- floor tolerance)` in
   the two floor predicates below — never exact/rational arithmetic in the
   folds, which would change read-model state shapes (version bumps, cache
   serialization) for a problem the comparison seam fixes completely. The
   gate's integer thresholds (:min-occurrences) and the exactly-computed
   shapes ratio need no tolerance: no comparable artifact is possible there."
  1.0E-9)

(def known-judge-dimension-count
  "LOAD-BEARING ASSUMPTION, recorded so the next change is a DECISION and not
   an accident.

   The corpus this gate was calibrated against has EXACTLY ONE judge
   dimension (implementation-turn/coding-outcome, 120/120 scores). Two things
   depend on that number:

   1. `:dimension-floor` is UNIFORM. The spec's `dimension_floor(dimension)`
      is per-dimension; with one dimension there is nothing to differentiate,
      so a single value is faithful. A SECOND judge makes per-dimension floors
      a real question — a strict judge and a lenient judge cannot share a
      floor without one of them being wrong.
   2. The per-dimension floor is a PROVABLE NO-OP at this count: with one
      value, `every? >= floor` and `mean >= floor` are the same predicate
      (pinned by cc26-dimension-floor-is-a-no-op-at-one-judge). That equality
      is what made the dimensional half of CC-26 safe to ship without
      re-baselining the live corpus. It stops holding at TWO judges, and at
      FIVE judges the collapsed mean promotes a class with a dimension
      scoring ZERO (measured: 3 judges -> 0.667 fails, 4 -> 0.750 fails,
      5 -> exactly 0.800, promotes).

   `maybe-harvest!` logs ::judge-dimension-count-changed whenever the observed
   count differs from this, so the assumption announces its own expiry."
  1)

(defn consistently-qualified?
  "The spec's `consistently_qualified(tree_class, consistency_window)`: the
   LAST `consistency-window` scored occurrences must EACH clear
   `consistency-floor`.

   DELIBERATELY NOT a mean over the window. A mean over the window would
   reintroduce the identical defect one level up — 4 zeros among 20 average to
   0.800 exactly the way they did before, just over a shorter span. 'Has
   qualified repeatedly' is a property of every element of the window, not of
   its average.

   A class with FEWER than `consistency-window` scored occurrences has not yet
   demonstrated repetition and does not qualify — the conservative bar IS the
   safety. Unscored occurrences carry no judge signal and simply do not
   participate in the window (an unscored occurrence is not a zero; cf. the
   spec's ExcludeAbstainedEvaluations).

   CC-29: the floor comparison tolerates representation error — see
   `floor-comparison-tolerance`. A window score is a COMPUTED per-occurrence
   aggregate (mean over that occurrence's judge scores), so a set of band
   values whose true mean sits exactly ON the floor can accumulate to a double
   strictly below the floor literal (e.g. bands 0.6/0.9/0.9 -> 0.7999999999999999)
   and must not be rejected for it. Genuine deficits are >= quantum/judge-count,
   far outside the tolerance."
  [occurrence-scores consistency-window consistency-floor]
  (boolean
    (and (number? consistency-window)
         (pos? consistency-window)
         (number? consistency-floor)
         (sequential? occurrence-scores)
         (let [window (take-last consistency-window occurrence-scores)
               effective-floor (- consistency-floor floor-comparison-tolerance)]
           (and (= (count window) consistency-window)
                (every? #(and (number? %) (>= % effective-floor)) window))))))

(defn every-dimension-qualified?
  "The spec's `quality.all(dimension => dimension.score >= dimension_floor)`:
   EVERY judge dimension clears `dimension-floor`.

   CC-24b (ADR 0029): `judge-averages` is each judge's mean over its most
   recent `dimension_window` SCORED occurrences — a TRAILING WINDOW, never a
   raw lifetime mean. Measured: the lifetime mean against the floor fired 0
   times in 105 real positions at BOTH 0.80 and 0.75 (the dominant class would
   have needed ~97 consecutive perfect occurrences, and its zero-blocks came
   from ENGINE defects since fixed); trailing-10 fires 38/105 and abstains
   67/105 — it can do both on real data, which is ADR 0027's bar. Eligibility
   can therefore be LOST as well as gained; that is intended (enforcement is
   continuously earned).

   One catastrophic dimension vetoes promotion and cannot be compensated for
   by strength elsewhere — which a MEAN over the dimensions does allow
   (measured: at five judges, one dimension scoring ZERO still averages to
   exactly 0.800 and promoted).

   No judge signal at all (nil / empty) never qualifies: a class that was
   never judged has not been judged well.

   Note this is the OTHER axis from consistently-qualified? — per JUDGE over
   the class's recent scored occurrences, versus per OCCURRENCE over the
   consistency window. They are the two marginals of the (judge x occurrence)
   matrix, are not interchangeable, and must not be collapsed back into one
   scalar.

   CC-29: the floor comparison tolerates representation error — see
   `floor-comparison-tolerance`. This is the MEASURED artifact site: a class
   whose every score was exactly 0.8 projected its mean as
   0.7999999999999999 (double accumulation in the standing read-model) and was
   rejected by the raw >= 0.8 floor. An at-floor mean qualifies; a genuinely
   below-floor mean (>= quantum/window short) is still rejected."
  [judge-averages dimension-floor]
  (boolean
    (and (number? dimension-floor)
         (map? judge-averages)
         (seq judge-averages)
         (let [effective-floor (- dimension-floor floor-comparison-tolerance)]
           (every? #(and (number? %) (>= % effective-floor))
                   (vals judge-averages))))))

(defn harvest-candidate?
  "Pure conservative gate. Returns true iff the class is RECURRING and
   well-scored on BOTH axes (every DIMENSION over its recent scored
   occurrences, every recent OCCURRENCE over the consistency window), per
   config.

   Metrics:
     :occurrences               lifetime count of verdict-qualified campaigns
     :judge-trailing-averages   {judge-name -> mean over that judge's most
                                recent :dimension-window scored occurrences} —
                                the DIMENSION axis. CC-24b (ADR 0029) renamed
                                this from :judge-averages, deliberately: the
                                LIFETIME mean is a different projection, is
                                still live for logging/parity, and firing the
                                gate on it measured 0/105 real positions. A
                                name that no longer says which projection it
                                is would let that regression back in silently.
     :occurrence-scores         per-occurrence aggregate judge score, in
                                temporal order (most recent LAST) — the
                                CONSISTENCY axis

   RR-21: the COHERENCE clause (winning-shape-coherence, the ratio of
   distinct successful terminal shapes to successful campaigns) is computed
   and REPORTED (see `winning-shape-coherence` and the durable
   :harvest/shape-coherence-reported event) but never gates here — the
   spec's `rule PromoteWellScoredClass` carries no coherence `requires`, and
   ADR 0029's dossier note is explicit: a threshold that has never fired
   cannot be distinguished from one that never will, so it is measured
   before it is trusted to block. Threshold calibration is a later,
   data-driven slice.

   A non-positive occurrence count never passes (avoids divide-by-zero +
   seeds/total=0 slipping through)."
  [{:keys [occurrences judge-trailing-averages occurrence-scores]}
   {:keys [min-occurrences dimension-floor
           consistency-window consistency-floor]}]
  (boolean
    (and (number? occurrences)
         (pos? occurrences)
         (>= occurrences min-occurrences)
         (every-dimension-qualified? judge-trailing-averages dimension-floor)
         (consistently-qualified? occurrence-scores consistency-window consistency-floor))))

(defn harvest-gate-report
  "The gate's verdict, CLAUSE BY CLAUSE, so a decision nobody watched can be
   read back afterwards. `:candidate?` is `harvest-candidate?` itself — this
   is a lens on the gate, never a second implementation of it.

   RR-21: the `:coherence` clause reports `winning-shape-coherence`'s
   `:status` (`:qualified` | `:rejected` | `:not-measurable` — see that fn)
   verbatim as `:verdict`, alongside the counts and ratio it observed. Unlike
   every other clause here, `:coherence`'s verdict is NEVER folded into
   `:candidate?` — see `harvest-candidate?`. `:not-measurable` replaces the
   pre-RR-21 `:abstained` (the all-trees `distinct-tree-shapes` measure,
   which passed vacuously on 100% of occurrences in both real stores and is
   now retired from harvest — the consolidator keeps its own independent
   descriptive aggregate for reflection)."
  [{:keys [occurrences judge-trailing-averages occurrence-scores winning-shape-coherence]
    :as metrics}
   {:keys [min-occurrences dimension-floor dimension-window
           consistency-window consistency-floor max-shapes-ratio] :as config}]
  {:recurring   {:verdict (if (and (number? occurrences)
                                   (pos? occurrences)
                                   (>= occurrences min-occurrences))
                            :qualified :rejected)
                 :occurrences occurrences
                 :threshold min-occurrences}
   :dimension   {:verdict (cond
                            (not (seq judge-trailing-averages)) :abstained
                            (every-dimension-qualified? judge-trailing-averages
                                                        dimension-floor) :qualified
                            :else :rejected)
                 :trailing-averages judge-trailing-averages
                 :window dimension-window
                 :floor dimension-floor}
   :consistency {:verdict (if (consistently-qualified? occurrence-scores
                                                       consistency-window
                                                       consistency-floor)
                            :qualified :rejected)
                 :window (vec (take-last (or consistency-window 0) occurrence-scores))
                 :floor consistency-floor}
   :coherence   {:verdict (:status winning-shape-coherence)
                 :ratio (:ratio winning-shape-coherence)
                 :successful-campaigns (:successful-campaigns winning-shape-coherence)
                 :successful-shape-observations (:successful-shape-observations
                                                  winning-shape-coherence)
                 :distinct-successful-shapes (:distinct-successful-shapes
                                              winning-shape-coherence)
                 :max-shapes-ratio max-shapes-ratio}
   :candidate?  (harvest-candidate? metrics config)})

(defn durable-through
  "`events` (already in durable event-store order) truncated to include
   everything up to and INCLUDING the event whose `:event/id` is
   `upper-bound-event-id`. nil bound means unbounded — 'everything so far'.
   Falls back to unbounded if the named id is not found (defensive only; the
   report command always names an event it just read from the same store)."
  [events upper-bound-event-id]
  (if (nil? upper-bound-event-id)
    (vec events)
    (let [truncated
          (persistent!
           (reduce (fn [acc event]
                     (let [acc (conj! acc event)]
                       (if (= upper-bound-event-id (:event/id event))
                         (reduced acc)
                         acc)))
                   (transient [])
                   events))]
      (if (and (seq truncated) (= upper-bound-event-id (:event/id (peek truncated))))
        truncated
        (vec events)))))

(defn harvest-name [class-id] (str "harvested-tree-class-" class-id))

;; --- Task classifier ---

(defn require-positive-limit!
  "Refuse a search whose `:k` is given (not nil) and is not a positive integer, before any
   other work, so that a search with an index and one without refuse alike. A nil `:k` is
   not given, and the search takes its default. Throws `ex-info` with
   `:cognitect.anomalies/category :cognitect.anomalies/incorrect`."
  [{:keys [k]}]
  (when (and (some? k) (not (pos-int? k)))
    (throw (ex-info (str "A search limit :k must be a positive integer, got " (pr-str k))
                    {:cognitect.anomalies/category :cognitect.anomalies/incorrect
                     :cognitect.anomalies/message (str "A search limit :k must be a positive integer, got " (pr-str k))
                     :k k}))))

(defn search-descriptions
  [ctx opts]
  ((integrations/capability :ontology :search-descriptions)
   ctx opts))

(defn search-descriptions-or-failure
  "Runs `search-descriptions`. Returns `{:candidates <rows>}`, or `{:retrieval-failure f}` when its
   retrieval signal failed (see `retrieval-failure`). Any other failure propagates."
  [ctx opts]
  (try {:candidates (search-descriptions ctx opts)}
       (catch clojure.lang.ExceptionInfo e
         (if-let [failure (retrieval-failure e)]
           {:retrieval-failure failure}
           (throw e)))))

(def classifier-intent
  "Text passed as :rerank-with-intent to the reranker. Communicates
   that the caller is doing tree-class assignment so the reranker
   reasons about structural fit rather than free-form relevance."
  (str "I'm classifying a task to find the best-matching tree-class. "
       "Return the candidate whose recommended pattern best fits the "
       "task's structural shape and inputs/outputs. Weight domain / "
       "subject-matter fit, not only structural shape: if a candidate's "
       "avoid-when matches what the task is doing, down-rank it even if its "
       "shape fits. Higher fitness = better tree-class match."))

(def behavioral-classifier-intent
  "R05b: text passed as :rerank-with-intent when classify-behaviors
   queries the behavioral-subtree corpus. Shipped INTO the reranker
   prompt verbatim. Shared with R05d (consolidator behavioral
   inference) — defined once here, referenced from both call sites.

   Public (no ^:private) so R05d can require + reuse the same constant
   without copying — drift between R05b and R05d would silently change
   the reranker's interpretation of behavioral matches."
  (str "I'm classifying a task to find behavioral subtrees — reusable "
       "competencies (analysis / validation / research / design / etc.) "
       "— that compose into the structural shape this task needs. Return "
       "candidates whose recommended-pattern best fits what the task "
       "ACCOMPLISHES, not just what shape it has. Weight domain / "
       "subject-matter fit, not only structural shape: if a candidate's "
       "avoid-when matches what the task is doing, down-rank it even if its "
       "shape fits. Higher fitness = better behavioral match."))

(def classify-opts-schema
  [:map
   [:task-signature         :string]
   [:parent-summary         {:optional true} [:maybe :string]]
   [:threshold              [:and number? [:>= 0.0] [:<= 1.0]]]
   [:walk-down?             {:optional true} :boolean]
   [:specificity-threshold  {:optional true}
                            [:and number? [:>= 0.0] [:<= 1.0]]]
   [:bundle-threshold       {:optional true}
                            [:and number? [:>= 0.0] [:<= 1.0]]]
   [:retrieval-gate         {:optional true} [:and int? [:>= 0]]]
   [:model                  {:optional true} [:maybe :string]]])

(def default-walk-down? true)

(def default-specificity-threshold 0.9)

(def default-bundle-threshold 0.6)

(def default-retrieval-gate 3)

(def ^:private default-merge-candidate-count 5)

(def ^:private max-walk-depth
  "Hard depth cap on walk-down recursion (R-C2d-2 mitigation). At
   this depth we stop walking even if more children would fit and log
   ::walk-down-depth-cap-hit so HITL can surface pathological taxonomies."
  5)

(defn build-effective-signature
  "Concatenate the caller's task-signature with the optional parent
   summary. Pure string operation."
  [task-signature parent-summary]
  (if (and parent-summary (pos? (count parent-summary)))
    (str task-signature
         "\n\nPARENT CONTEXT (the surrounding tree this node lives in):\n"
         parent-summary)
    task-signature))

(defn coerce-to-uuid
  "Normalize a target-id to a UUID:
   - already a UUID → return as-is
   - string that PARSES as a UUID (e.g. round-tripped through JSON) →
     parse it back to the original UUID
   - other string (e.g. fingerprint like 'seed:tree:ChunkedExtraction')
     → derive a stable UUID via nameUUIDFromBytes

   The middle case is critical: ColBERT serializes target-id values
   through JSON, so UUID seeds come back as strings like
   '00000000-c1c1-4001-b001-d0c0a0a0a0a1'. Treating those as opaque
   bytes (hashing) produces a DIFFERENT UUID that doesn't match the
   original seed — the walk-down classifier would return the right
   candidate then lose its identity at the coerce step. Parsing first
   preserves the round-trip."
  [v]
  (cond
    (uuid? v) v
    (string? v) (try (java.util.UUID/fromString v)
                     (catch IllegalArgumentException _
                       (java.util.UUID/nameUUIDFromBytes (.getBytes v "UTF-8"))))
    :else (java.util.UUID/nameUUIDFromBytes (.getBytes (str v) "UTF-8"))))

(def ^:private tree-class-uri-prefix "tree-class:")

(defn- uri->target-id
  "Strip the 'tree-class:' prefix from a concept URI and parse as UUID
   when possible (matches the URI scheme set up by C-2d-1's reactive
   processor)."
  [uri]
  (let [bare (cond-> uri
               (str/starts-with? uri tree-class-uri-prefix)
               (subs (count tree-class-uri-prefix)))]
    (try (java.util.UUID/fromString bare)
         (catch Exception _ bare))))

(defn- task-classifier-get-narrower-concepts [ctx uri]
  ((integrations/capability :ontology :get-narrower-concepts)
   ctx uri))

(defn- get-description [ctx granularity target-id]
  ((integrations/capability :ontology :get-description)
   ctx granularity target-id))

(defn default-domain-family-parent-fn
  "CV-A item 3 (`DomainFamilyIsALeafOnTheDomainAxis`) — the real default for
   the `:domain-family-parent-fn` injected capability: when `target-id`'s
   own tree-class concept IS a domain family (a target of class `learning:DomainFamily`
   with a non-blank label, not marked undescribed — the same discriminator
   `default-domain-children-fn` uses per child), returns
   `{:parent-id :domain-label}` — its OWN birth shape (first skos:broader
   edge) and its own concept label. Returns nil when `target-id` is not a
   family (an ordinary shape class), so the caller never mistakes 'not a
   family' for a lookup failure.

   A family is a target of class `learning:DomainFamily` in the learning
   ontology, labelled with its domain label; its parent is its `skos:broader`
   target there."
  [ctx target-id]
  (when-let [concept (learning-family-concept ctx target-id)]
    {:parent-id (broader-parent-id concept)
     :domain-label (:label concept)}))

(defn- non-family-child?
  "CV-E (`DomainFamilyIsALeafOnTheDomainAxis`, revised C5'): true when
   `child-id` is NOT a domain family — walk-down only ever descends into a
   non-family child; a family is a leaf on the domain axis, never a
   shape-ranking or walk-down candidate. Same discriminator CV-A's
   `shape-candidates-only` / the family check's use,
   via the `:domain-family-parent-fn` seam (default: the real store read).
   Fail closed: a failed lookup is NOT knowledge that the child is safe to
   descend into — it is excluded too, same as a confirmed family."
  [ctx child-id]
  (let [family-parent-fn (or (:domain-family-parent-fn ctx) default-domain-family-parent-fn)]
    (try (nil? (family-parent-fn ctx child-id))
         (catch Throwable t
           (u/log :ai.obney.orc.ontology.core.task-classifier/walk-down-family-lookup-failed :target-id child-id :error (.getMessage t))
           false))))

;; --- Reranker ---

(def default-model
  "RR-2 (ADR 0020 decision 5, AMENDED — see grill GR-2 Q2): the reranker's
   default :model when the caller supplies none.

   The original default was `qwen/qwen3.5-flash-02-23`, described as
   validated-by-repro. CH-1 MEASURED that claim false on this path, N=10
   per arm against the real corpus via direct `rerank!`:

     shipped qwen ...... valid ranking  0/10 | silent marker fallback 10/10
     gemini-3-flash .... valid ranking 10/10 | silent marker fallback  0/10

   The model is not the root cause. `dscloj` emits `:tool_choice` while
   litellm-clj's OpenRouter transform reads `:tool-choice`, so the forced
   tool choice is dropped and function-calling silently degrades to the
   marker parsing this node was configured to avoid (ADR 0025 fixes that
   upstream). But qwen is a thinking model, and Alibaba returns HTTP 400
   for a *forced* tool choice in thinking mode — confirmed by raw curl —
   so it is unsuitable BOTH before and after the key fix. Gemini calls
   the offered tool voluntarily today and can be forced tomorrow.

   This is therefore the evidence-based default under the amended
   understanding, not an interim patch. Re-open only if the post-ADR-0025
   re-measurement surprises us."
  "google/gemini-3-flash-preview")

(defn resolve-model
  "RR-CFG: which model the reranker's 'rerank' node is pinned to for THIS
   call. Per-call opt > per-deployment context slot > the ratified default —
   the same precedence `resolve-timeout-ms` gives the reranker's other
   policy knob, and the same CONTEXT-carried seam the ontology's other model
   slot uses (`:ontology-consolidator-model`, consolidator.clj).

   Why this exists: `default-model` alone made the reranker's model
   unreachable from configuration. During the PR-6 free shakeout every model
   slot was set to a `:free` model and the store still recorded PAID
   `google/gemini-3-flash-preview` executions — a run configured entirely
   free silently billed a model outside every configured slot, because there
   was no slot to configure. The ratified default (grill GR-2 Q2 / CC-9c,
   ADR 0025) is UNCHANGED; it is now the FALLBACK rather than the only
   possibility.

   Set `:ontology-reranker-model` on the context wherever the deployment's
   other model slots are wired."
  [ctx model]
  (or model (:ontology-reranker-model ctx) default-model))

(def ^:private domain-coverage-section
  "RS-1 (proven by RS-P1b run 2 — `development/bench/ood-stress-results/rs-p1b2-sibling-reuse-separated-probe/FINDINGS.md`):
   the domain-coverage section of the reranker instruction, and its
   replacement six-key output contract. Inserted into `reranker-instruction`
   VERBATIM, in place of the shipped three-key output-contract paragraph.
   Kept as its own constant (OUR text, not model prose) so a test can assert
   the instruction carries it byte-for-byte without matching on anything the
   model itself produces."
  "DOMAIN COVERAGE — A SEPARATE VERDICT, NOT A NUMBER.
fitness_score means how well the candidate's SHAPE and intent fit the task.
Separately, for each candidate, judge whether the candidate's DECLARED DOMAIN
— its representative uses and its avoid-when guards — covers the DOMAIN of the
task (what the task is about: the subject matter, the material, the kind of
output). Give a discrete verdict:
  covered    — a representative use names this task's SUBJECT MATTER, its
               MATERIAL (what is read) and its OUTPUT KIND. A shared kind of
               processing ('a pipeline', 'a sequence of passes', 'draft then
               revise') is NOT a domain and never makes a candidate covered.
  partial    — a representative use shares the subject matter but not the
               material or the output kind, or the reverse
  uncovered  — nothing the candidate declares names this task's subject
               matter, material or output kind; the fit, if any, is shape only
  unknown    — you cannot tell from what the candidate declares
The label names the FAMILY of task the domain belongs to: its subject matter
and its output kind — never the instance's own material, dates, names or
numbers. \"marathon-training-plan\" names a family; \"16-week marathon plan for
a first-time runner starting June 3\" names one instance of it. Two tasks that
share subject matter and output kind but differ in material (a different
runner's numbers, a different contract's clauses) are the SAME family and
must get the SAME label.

You are shown existing-domain-labels: the tenant's own list of family labels
already in use (bounded, most-recently-minted first) — and a candidate may
ALSO carry existing-domain-children: labels of domain children already minted
under that ONE candidate. Both serve ONE purpose — label reuse, never
coverage. Reuse a listed label VERBATIM as domain_label only when this task
shares BOTH the subject matter AND the output kind of that label's family. If
the subject matter differs, or the output kind differs, it is a different
family: coin a new label, even when the other one matches (a chess study plan
and a language-course curriculum are both structured plans, but their subject
matter differs, so they are different families). When you are unsure whether a
listed label covers this task, coin a new label: a new family can later be
merged by a judge that reads full descriptions, while a wrong reuse is final.
existing-domain-labels and
existing-domain-children MUST NOT influence domain_coverage: coverage is
judged solely against the candidate's OWN representative uses and content. A
child (or a tenant label) naming this task's domain does not make a parent
covered — a parent with a matching child is exactly the case where the task
belongs to the child, not to the parent.
Write domain_reasoning BEFORE choosing the verdict: name the representative use
or guard you matched, or state the gap. Also give domain_label: a 2-4 word
kebab-case label of the TASK's own domain (the same label for every candidate
of this task), e.g. \"marathon-training-plan\", \"recipe-scaling\",
\"security-findings-haiku\".

PRODUCE the ranked vector, descending by fitness_score. Each entry has
EXACTLY these five keys:
  \"position\"         — the candidate's position number, as given in its input entry
  \"reasoning\"        — concrete, actionable; references specific content
  \"fitness_score\"    — a number in [0.0, 1.0]
  \"domain_reasoning\" — the representative use / guard matched, or the gap
  \"domain_coverage\"  — covered|partial|uncovered|unknown
Beside the vector, once for the whole reply:
  \"domain_label\"       — a 2-4 word kebab-case label of the task's domain
  \"domain_description\" — ONE sentence describing the task's domain: its
                          subject matter, the material it reads and the kind
                          of output it produces, naming no instance (no dates,
                          names or numbers)")

(def ^:private reranker-instruction
  (str "You are ranking candidate descriptions by their fitness for a caller's intent.

INPUTS DESCRIBED
- query       — the natural-language query the caller wrote
- intent      — the caller's goal/context: what they are trying to build or decide
- candidates  — a JSON vector of candidate descriptions, each with
                  content (the description's summary text),
                  score (raw ColBERT similarity),
                  position (the candidate's 1-based position in this list;
                    name each ranked entry by it),
                  document-id (the candidate's stable identifier),
                  document-metadata {granularity, target-id, confidence, last-update},
                  avoid-when (OPTIONAL — a vector of judge-grounded DOMAIN
                    guards: contexts where this candidate is the WRONG choice
                    even if its summary/shape looks similar),
                  strengths (OPTIONAL — vector of {trait, good-when,
                    recommended-pattern}: when this candidate is the RIGHT fit),
                  weaknesses (OPTIONAL — vector of {trait, avoid-when,
                    recommended-alternative}).
- existing-domain-labels — a bounded JSON vector of strings: every domain
                  family label already in use across the WHOLE tenant (not
                  just one candidate's own children), most-recently-minted
                  first. See DOMAIN COVERAGE below for how to use it.

YOUR JOB
Rank the candidates by how well they FIT THE INTENT, not by raw lexical
overlap with the query. Cross-reference each candidate's CONTENT
against what the caller is actually trying to accomplish. Weight DOMAIN /
subject-matter fit (what the task IS), not just structural shape (what the
task LOOKS like).

AVOID-WHEN IS A HARD RULE — NOT A HINT.
For each candidate that carries an avoid-when list, read it FIRST, before its
content/strengths. If ANY avoid-when entry describes what the task is actually
doing, DOWN-rank that candidate sharply (assign a low fitness_score) EVEN IF
its structural shape or summary fits well — a strong shape match does NOT
override a matching domain guard. When an avoid-when entry fires, your
reasoning MUST quote it and say the task matches it. Prefer a more general
candidate that has no firing guard over an over-specific one whose avoid-when
matches the task.

"
       domain-coverage-section
       "

SCORE DEFINITION
1.0 = perfect fit for the caller's intent.
0.0 = irrelevant to the intent.

REASONING DISCIPLINE (HARD RULE)
Your reasoning MUST be principle-shaped — concrete and actionable. It
must reference something specific in the candidate's content (a node
type, a structural pattern, a confidence trait, a recommended pattern)
that ties to the caller's intent.

DO NOT produce status-shaped reasoning. Forbidden shapes:
- 'looks ok' / 'seems fine' / 'unclear if relevant'
- 'could investigate' / 'might work' / 'further evaluation needed'
- 'matches the query' (vague) / 'general fit' (vague)
- restating the query or the candidate summary without explaining the FIT

Every reasoning entry must answer: 'Why does THIS candidate's specific
content advance the caller's stated intent?' If you cannot answer that
concretely, assign a low fitness_score and say WHAT is missing.

Return ALL candidates — including low-fitness ones, and ones that arrive
with only content, score and document-id — the caller may want the full
ranking. Do not drop any. The output vector MUST contain exactly one entry
per input candidate."))

(def ^:private compact-principle-entry
  "A strengths/weaknesses entry at the RERANKER's provider boundary: the
   COMPACT principle shape EL-2's enrichment actually sends — an actionable
   :trait plus optional guard/advice — with the body-side weight signal
   (:confidence/:evidence-count) OPTIONAL rather than required. A floor,
   not a dialect: a full `ontology-schemas/principle-entry` also validates."
  [:map
   [:trait :string]
   [:good-when               {:optional true} :string]
   [:avoid-when              {:optional true} :string]
   [:recommended-pattern     {:optional true} :string]
   [:recommended-alternative {:optional true} :string]
   [:confidence              {:optional true} :double]
   [:evidence-count          {:optional true} :int]
   [:first-observed-at       {:optional true} :string]
   [:last-reinforced-at      {:optional true} :string]])

(def ^:private candidate-schema
  [:map
   [:content :string]
   [:score number?]
   [:position {:optional true} :int]
   [:document-id :string]
   [:document-metadata {:optional true}
    [:map
     [:granularity :keyword]
     [:target-id [:or :string :uuid]]
     [:confidence {:optional true} number?]
     [:last-update {:optional true} :string]]]
   [:avoid-when {:optional true} [:vector :string]]
   [:strengths {:optional true} [:vector compact-principle-entry]]
   [:weaknesses {:optional true} [:vector compact-principle-entry]]
   [:existing-domain-children {:optional true} [:vector :string]]])

(defn- reranker-workflow-name
  "The workflow's sheet-identity is deterministic from its NAME
   (orc-service `build-workflow!` derives a v5-UUID sheet-id from the
   name alone, then content-hashes the definition to decide whether to
   rebuild in place). Keep the DEFAULT model's identity pinned to the
   original stable name so existing deployments/dashboards that know it
   as \"ontology-description-reranker\" keep resolving the same sheet.
   A caller-supplied override gets its OWN distinct name/identity —
   never reusing the default sheet's name with different content, which
   would otherwise thrash that sheet's content hash (clear + rebuild in
   place) every time a different model is requested against the same
   name."
  [model]
  (if (= model default-model)
    "ontology-description-reranker"
    (str "ontology-description-reranker--" model)))

(def ^:private position-enum
  "The positions a ranked entry may name: the static enum 1..`rerank-hard-cap`,
   so the workflow stays content-stable. The provider holds the reply to it; a
   position beyond the candidates actually offered is still schema-valid, and
   `check-ranking` refuses it."
  (into [:enum] (range 1 (inc rerank-hard-cap))))

(def ^:private ranked-entry-schema
  "One ranked candidate in the reranker's declared reply, named by its
   `:position` in the candidates offered. Closed, every key required, so ORC's
   strict reply mode holds the provider to it: a reply that does not fit is
   refused before ORC reads it. The keys are the snake_case names the
   instruction uses. `schemas/reranked-result` stays the validation of the
   joined result."
  [:map {:closed true}
   [:position position-enum]
   [:reasoning :string]
   [:fitness_score [:double {:min 0.0 :max 1.0}]]
   [:domain_reasoning :string]
   [:domain_coverage [:enum :covered :partial :uncovered :unknown]]])

(defn reranker-workflow
  "Build the single-:llm-node ORC workflow for the description reranker,
   pinning the 'rerank' node's :model to `model` (RR-2). Pure data — no
   I/O — so tests can assert on the resolved node without a real LLM
   call.

   Inputs (blackboard): :query, :intent, :candidates, :existing-domain-labels
   Output (three :writes slots, in the order the model is asked for them):
     :domain_description — one instance-free sentence on the task's domain
     :domain_label       — the task's domain family label
     :ranked             — the closed vector of ranked entries
   The reply is a declared structured output: the node names no request
   mode, so ORC's strict reply mode applies and the provider returns valid
   JSON matching this contract. Nothing is parsed out of a string;
   `parse-reranked-json` joins the typed entries back by :document_id."
  [model]
  (orc/workflow (reranker-workflow-name model)
    (orc/blackboard
      {:query                   :string
       :intent                  :string
       :candidates              [:vector candidate-schema]
       :existing-domain-labels  [:vector :string]
       :domain_description      :string
       :domain_label            :string
       :ranked                  [:vector ranked-entry-schema]})

    (orc/llm "rerank"
      :model model
      :instruction reranker-instruction
      :reads [:query :intent :candidates :existing-domain-labels]
      :writes [:domain_description :domain_label :ranked]
      :options {:max-retries 3
                :retry-delay-ms [500 1500 3000]})))

(def ^:private max-timeout-retries
  "How many times a TIMED-OUT rerank call is retried (same model, same
   call) before the caller falls through to its fallback path. One retry:
   a timeout is transient infra, not epistemic uncertainty (ADR 0015's
   spirit), and the retry is cheap now that classify is off the blocking
   path. A genuine throw / nil / empty result is NOT retried here — that is
   the reranker failing to rank, and `apply-rerank`'s ColBERT fallback owns
   it (unchanged)."
  1)

(def default-rerank-timeout-ms
  "Fixed, GENEROUS execution budget for one reranker call, replacing the
   generic 300000ms `orc/execute` default the classify->rerank path used to
   inherit (the cliff a live run tripped by ~2s at 302147ms).

   Sizing (from the measured evidence, not a guess):
     - worst controlled-repro completion: 10525 tokens (ARM-E)
     - worst LIVE observed throughput:    ~25 tok/s (the degraded run)
     => worst realistic wall time ~= 10525 / 25 = 421s

   900000ms (15 min) clears that by ~2.1x. The margin is deliberate: this is
   a BACKSTOP against a hung/pathologically-degraded call, not a latency
   control — a bare match to the worst observed case would re-create the
   same cliff one bad provider-hour later. Affordable because RR-1 also
   moves classify off the dispatch thread: a slow rerank now costs turn
   latency only.

   Override per-call with `:timeout-ms` on `rerank!`'s opts, or per-
   deployment with `:rerank-timeout-ms` on the context."
  900000)

(defn- resolve-timeout-ms
  "Per-call opt > per-deployment ctx knob > the fixed default."
  [ctx timeout-ms]
  (or timeout-ms (:rerank-timeout-ms ctx) default-rerank-timeout-ms))

(def ^:private timed-out-result
  "What `rerank!` returns when the call AND its one retry both timed out.

   An EMPTY vector, so every existing caller — all of which test the result
   with `(seq …)` / `(first …)` — behaves exactly as it does for a nil or
   empty reranker result today (fall back / stop descent). The
   `:rerank-timeout? true` metadata is the ADDITIVE signal: a caller that
   cares can ask `timed-out?` and record 'infra was slow' distinctly from
   'the reranker could not rank'. Metadata is invisible to value equality,
   so nothing downstream changes shape."
  (with-meta [] {:rerank-timeout? true}))

(defn timed-out?
  "True when a `rerank!` return value is the exhausted-timeout marker (the
   call timed out and so did its retry). False for every other result,
   including nil, a genuine empty result, and success."
  [rerank-result]
  (boolean (:rerank-timeout? (meta rerank-result))))

(def ^:private domain-coverage-values
  "RS-1: the four values of `specs/ontology.allium`'s `enum DomainCoverage`.
   `parse-reranked-json` reads any `:domain_coverage` outside this set
   (missing, or a string the model sent that is not one of these four) as
   `:unknown` rather than coercing it."
  #{:covered :partial :uncovered :unknown})

(defn rerank-failure-reasoning
  "The words a deferral records for a rerank that failed. For a reranker that answered but
   whose ranking could not be used (`failure` is the `:rerank-invalid` map `check-ranking`
   makes): why, the positions it named, and how many candidates it was offered. For a rerank
   that could not run: the domain families it is shown could not be read
   (`:family-read-failed`), or the reranker raised an error (`:rerank-error`), with the
   error's message."
  [{:keys [reason message positions offered out-of-range duplicates]}]
  (case reason
    :family-read-failed
    (str "Reranker not run: the domain families it is shown could not be read (" message
         "); classification deferred (uncertain).")

    :rerank-error
    (str "Reranker failed with an error (" message "); classification deferred (uncertain).")

    (str "Reranker answered but its ranking was unusable (" (name reason) "): it named positions "
         (pr-str (vec positions)) " of " offered " offered"
         (when (seq out-of-range) (str "; outside 1.." offered ": " (pr-str (vec out-of-range))))
         (when (seq duplicates) (str "; named twice: " (pr-str (vec duplicates))))
         "; classification deferred (uncertain).")))

(defn walk-down-stopped-reasoning
  "The words a classification records when the reranker fails while choosing
   among the children of a class already matched: the walk-down stopped at
   that class, why, and that nothing was minted. `failure` is a map with a
   `:reason`: `:timeout`, `:no-result`, or the `:rerank-invalid` map
   `check-ranking` makes."
  [class-id {:keys [reason positions offered]}]
  (str "Walk-down stopped at already matched class " class-id
       " because the reranker failed while choosing among its children ("
       (case reason
         :timeout "it timed out"
         :no-result "it returned no result"
         (str "its ranking was unusable (" (name reason) ")"
              (when (seq positions)
                (str ": it named positions " (pr-str (vec positions)) " of " offered " offered"))))
       "); the class stays assigned and nothing was minted."))

(defn- check-ranking
  "Check the positions a reranker's ranking names against the `offered` count.
   Returns nil when the ranking is usable, else the failure map
   `{:reason :positions :offered :out-of-range :duplicates}`. A position
   outside 1..offered, a position named twice, and a ranking that names no
   offered candidate each fail it. A candidate the ranking leaves out is not a
   failure."
  [positions offered]
  (let [in-range? #(and (integer? %) (<= 1 % offered))
        out-of-range (vec (remove in-range? positions))
        duplicates (vec (map key (filter #(< 1 (val %)) (frequencies (filter in-range? positions)))))
        reason (cond
                 (seq out-of-range) :position-out-of-range
                 (seq duplicates) :duplicate-position
                 (empty? positions) :names-no-candidate)]
    (when reason
      {:reason reason :positions (vec positions) :offered offered
       :out-of-range out-of-range :duplicates duplicates})))

(defn- parse-reranked-json
  "Join the reranker's typed reply from a SUCCESSFUL execution result into
   canonical entries, mapping each entry's `:position` to the candidate at that
   position in `candidates`, in the order they were offered. Each entry carries
   that candidate's `:document-id` (taken from the offered candidate, never from
   the model) and its `:position`; its keys become kebab-case, and the
   reply-level :domain_label and :domain_description ride on every entry.
   Pure over the result map; there is no text to parse. An entry whose
   :domain_coverage is not one of the four values (or is absent) reads as
   :unknown. Entries that fail `schemas/reranked-result` are dropped and
   logged.

   A ranking that fails `check-ranking` is a reranker failure: an empty vector
   whose metadata `:rerank-invalid` holds the failure, logged with the positions
   named. Callers that test `(seq …)` take their fallback path, as for a
   timeout. Candidates the ranking leaves out are logged with their count."
  [result candidates]
  (let [outputs (:outputs result)
        ranked (:ranked outputs)
        label (:domain_label outputs)
        description (:domain_description outputs)
        offered (count candidates)
        positions (when (sequential? ranked) (mapv :position ranked))
        failure (cond
                  (not (sequential? ranked)) nil
                  (> offered rerank-hard-cap) {:reason :more-candidates-than-positions
                                               :positions positions :offered offered
                                               :out-of-range [] :duplicates []}
                  :else (check-ranking positions offered))]
    (if failure
      (do (u/log :ai.obney.orc.ontology.core.reranker/rerank-ranking-unusable
                 :reason (:reason failure)
                 :positions (:positions failure)
                 :offered offered)
          (with-meta [] {:rerank-invalid failure}))
      (let [canon (when (sequential? ranked)
                    (mapv (fn [e]
                            {:position (:position e)
                             :document-id (:document-id (nth candidates (dec (:position e))))
                             :reasoning (:reasoning e)
                             :fitness-score (:fitness_score e)
                             :domain-coverage (let [v (some-> (:domain_coverage e) name keyword)]
                                                (if (contains? domain-coverage-values v) v :unknown))
                             :domain-label label
                             :domain-description description
                             :domain-reasoning (:domain_reasoning e)})
                          ranked))
            valid (when (sequential? canon)
                    (filterv #(m/validate schemas/reranked-result %) canon))]
        (when (and (sequential? canon)
                   (not= (count canon) (count (or valid []))))
          (u/log :ai.obney.orc.ontology.core.reranker/rerank-dropped-malformed-entries
                  :raw-count (count canon)
                  :valid-count (count valid)))
        (when (and (sequential? valid) (< (count valid) offered))
          (u/log :ai.obney.orc.ontology.core.reranker/rerank-left-candidates-unranked
                  :offered offered
                  :ranked (count valid)
                  :unranked (- offered (count valid))))
        valid))))

(defn reranker-rerank!
  "Invoke the reranker workflow with (query, intent, candidates).

   Returns the :reranked-results vector — a vector of
   {:document-id :reasoning :fitness-score} entries in descending
   :fitness-score order. Returns nil if the workflow fails.

   RR-1: when the call TIMED OUT and the one retry ALSO timed out, the
   return value is an EMPTY vector carrying `{:rerank-timeout? true}`
   metadata (read it with `timed-out?`). Callers that only check
   `(seq …)` — every caller today — see it exactly as they see a nil/empty
   result and take their existing fallback path unchanged; the metadata
   only lets a caller distinguish 'infra was slow' from 'the reranker
   could not rank' when it wants to (see apply-rerank's
   :timeout-fallback stamp).

   Args:
     ctx        — context with :event-store / :llm-provider
     opts       — {:query :intent :candidates :model}
       :query       — original NL query string
       :intent      — caller's goal/context string
       :candidates  — vector of candidate maps (each with at least
                      :content :score :document-id :document-metadata)
       :timeout-ms  — optional explicit execution budget for the rerank
                      workflow. Defaults to default-rerank-timeout-ms
                      (see its docstring for the sizing evidence).
       :model       — OPTIONAL OpenRouter model id override for the
                      'rerank' node (RR-2). RR-CFG: when absent, the
                      model resolves from the context slot
                      `:ontology-reranker-model`, and only then falls
                      back to the ratified `default-model`. See
                      `resolve-model`.
       :existing-domain-labels — CV-A item 6: OPTIONAL bounded vector of
                      the tenant's existing domain-family labels, for the
                      reranker's label-reuse instruction. Defaults to []
                      so every existing caller (walk-down's pick-best-child,
                      every pre-CV-A test) that supplies none still fills
                      the blackboard's required slot."
  [ctx {:keys [query intent candidates timeout-ms model existing-domain-labels]}]
  (let [budget-ms (resolve-timeout-ms ctx timeout-ms)
        resolved-model (resolve-model ctx model)
        sheet-id (orc/build-workflow! ctx (reranker-workflow resolved-model))
        offered  (vec candidates)
        inputs   {:query query
                  :intent intent
                  :candidates (into [] (map-indexed (fn [i c] (assoc c :position (inc i)))) offered)
                  :existing-domain-labels (or existing-domain-labels [])}
        result   (loop [attempt 0]
                   (let [r (orc/execute ctx sheet-id inputs :timeout-ms budget-ms)]
                     (if (and (= :timeout (:status r))
                              (< attempt max-timeout-retries))
                       (do (u/log :ai.obney.orc.ontology.core.reranker/rerank-timed-out-retrying
                                   :attempt (inc attempt)
                                   :timeout-ms budget-ms
                                   :duration-ms (:duration-ms r))
                           (recur (inc attempt)))
                       r)))]
    (when-not (= :success (:status result))
      (u/log :ai.obney.orc.ontology.core.reranker/rerank-workflow-failed
              :status (:status result)
              :error (:error result)
              :terminal-reason (:terminal-reason result)
              :duration-ms (:duration-ms result)))
    (case (:status result)
      :timeout (do (u/log :ai.obney.orc.ontology.core.reranker/rerank-timeout-exhausted
                           :timeout-ms budget-ms
                           :attempts (inc max-timeout-retries))
                   timed-out-result)
      :success (parse-reranked-json result offered)
      nil)))

;; --- Task classifier ---

(defn- task-classifier-rerank! [ctx opts]
  (#'reranker-rerank!
   ctx opts))

(defn- existing-domain-families* [ctx task-text]
  ((integrations/capability :ontology :existing-domain-families)
   ctx task-text))

;; --- Reranker ---

(def ^:private family-schema
  "One candidate family shown to the merge judge — CV-C item 3's
   `nearest-families` retrieval, JOINED back here into the blackboard
   input. `:id` a STRING (JSON round-trip — `default-domain-merge-fn`
   re-derives the typed id from its OWN candidate list by string
   comparison, never trusts the judge's echoed id verbatim)."
  [:map
   [:id :string]
   [:label {:optional true} [:maybe :string]]
   [:description :string]])

(def ^:private family-merge-instruction
  "RS-P3's verdict (`development/bench/ood-stress-results/rs-p3-family-merge-probe/FINDINGS.md`):
   both arms converged 8/8 corpus groups; the ONE cross-group false merge
   (recipe scaling merged into a marathon-plan family) happened because the
   instruction stated 'same family = shared subject matter AND output kind'
   but never stated the CONVERSE — the judge treated a shared output kind
   alone as sufficient. This instruction states both converses explicitly
   (verdict's fix #1); covered-seed protection running BEFORE this judge
   (verdict's fix #2) is CV-A's existing ordering, unchanged here."
  (str "You decide whether a NEW task belongs to an EXISTING domain family or starts a new one.\n\n"
       "A domain family is the set of tasks that share BOTH its SUBJECT MATTER (what the task is "
       "about) AND its OUTPUT KIND (what kind of thing the task produces) — e.g. every request to "
       "scale a tested recipe to a different batch size is ONE family whatever the dish, venue or "
       "equipment; a request to compute nutrition labels is a DIFFERENT family even though it also "
       "involves recipes. The CONCRETE INSTANCE (the dish, the database engine, the runner's age) "
       "never makes a new family.\n\n"
       "BOTH axes must match for \"same\": a DIFFERENT subject matter is a NEW family even when the "
       "output kind matches (a marathon-training plan and a recipe-scaling plan share the output "
       "kind \"a structured, multi-component plan derived from specific input parameters\" but "
       "differ in subject matter — DIFFERENT families); a DIFFERENT output kind is a NEW family "
       "even when the subject matter matches (recipe scaling and nutrition-label computation share "
       "the subject matter \"recipes\" but differ in output kind — DIFFERENT families).\n\n"
       "Judge each axis at the level of the candidate family's OWN label and description, never at an "
       "umbrella category above it. \"Physical activity scheduling\" is an umbrella over marathon "
       "training and injury rehabilitation, which are DIFFERENT subject matters; \"technical "
       "troubleshooting\" is an umbrella over log triage and query optimisation, which are DIFFERENT "
       "subject matters. If you find yourself naming a broader category to make two tasks match, the "
       "axis does not match.\n\n"
       "INPUTS DESCRIBED\n"
       "- task        — the new task's instruction text\n"
       "- reasoning   — the reranker's domain reasoning for the new task (why the matched shape "
       "does not cover this task's domain)\n"
       "- candidates  — a JSON array of the NEAREST EXISTING domain families, each with id, label "
       "and description (its purpose, the shape it was born under, and the signature that minted "
       "it)\n\n"
       "Write merge_reasoning FIRST, before choosing the verdict: name the candidate you compared "
       "against and say explicitly what is SHARED and what DIFFERS on BOTH axes (subject matter and "
       "output kind). Then give the verdict:\n"
       "  same    — with the family id, when exactly one candidate is the SAME family (both axes "
       "match)\n"
       "  new     — when no candidate is the same family (at least one axis differs from every "
       "candidate)\n"
       "  unknown — when you cannot tell from what is shown\n\n"
       "Answer with EXACTLY these five fields, in this order:\n"
       "  \"merge_reasoning\" — name the candidate compared; state what is shared and what "
       "differs in subject matter and output kind\n"
       "  \"subject_matter_same\" — yes or no (for the candidate you compared, at its own level)\n"
       "  \"output_kind_same\" — yes or no (for the candidate you compared)\n"
       "  \"verdict\" — same, new or unknown\n"
       "  \"family\" — the compared candidate's id when verdict is same, otherwise null"))

(defn- domain-family-merge-workflow-name
  "Same deterministic-sheet-identity reasoning as `reranker-workflow-name`:
   keep the DEFAULT model's identity pinned to a stable name; a
   caller-supplied override gets its own distinct sheet identity."
  [model]
  (if (= model default-model)
    "ontology-domain-family-merge"
    (str "ontology-domain-family-merge--" model)))

(defn domain-family-merge-workflow
  "CV-C item 1: the merge judge's single-:llm-node ORC workflow. Pure data
   (no I/O), mirroring `reranker-workflow`'s shape.

   Inputs (blackboard): :task, :reasoning, :candidates
   Output (five :writes slots, in the order the model is asked for them):
     :merge_reasoning, :subject_matter_same, :output_kind_same, :verdict,
     :family. The reply is a declared structured output answered in ORC's
     strict reply mode (the node names no request mode), so each answer
     arrives typed: the axis answers and the verdict as keywords, :family a
     string or nil. Nothing is parsed out of text."
  [model]
  (orc/workflow (domain-family-merge-workflow-name model)
    (orc/blackboard
      {:task                :string
       :reasoning           :string
       :candidates          [:vector family-schema]
       :merge_reasoning     :string
       :subject_matter_same [:enum :yes :no]
       :output_kind_same    [:enum :yes :no]
       :verdict             [:enum :same :new :unknown]
       :family              [:maybe :string]})

    (orc/llm "merge"
      :model model
      :instruction family-merge-instruction
      :reads [:task :reasoning :candidates]
      :writes [:merge_reasoning :subject_matter_same :output_kind_same :verdict :family]
      :options {:max-retries 3
                :retry-delay-ms [500 1500 3000]})))

(defn combine-merge-verdict
  "The judge's verdict, held to its own two axis answers. A \"same\" stands only
   when the judge ALSO answered yes on both subject matter and output kind; a
   \"same\" beside a \"no\" on either axis is the judge's own evidence of a
   different family and becomes :new (live finding: the judge wrote \"the subject
   matter differs\" and still answered same, by lifting both tasks to an umbrella
   category). A \"same\" with a missing or malformed axis answer is :unknown. The
   axis answers are the judge's structured output, not a reading of its prose.
   :new and :unknown pass through; anything out of set is :unknown."
  [verdict-kind subject-matter-same output-kind-same]
  (let [axis (fn [v] ({"yes" :yes "no" :no}
                      (some-> (if (keyword? v) (name v) v) str str/trim str/lower-case)))
        sm (axis subject-matter-same)
        ok (axis output-kind-same)]
    (case verdict-kind
      :same (cond (and (= :yes sm) (= :yes ok)) :same
                  (or (= :no sm) (= :no ok)) :new
                  :else :unknown)
      :new :new
      :unknown)))

(defn merge-family!
  "CV-C item 2: invoke the domain-family-merge workflow with (signature,
   reasoning, candidates). Model resolution like `rerank!` (`resolve-model`
   — per-call opt > per-deployment ctx slot > the ratified default).

   Returns {:kind :same|:new|:unknown :family <id-or-nil> :reasoning
   <string-or-nil> :usage <map-or-nil>} — :kind is ALWAYS one of the three
   verdict values (an out-of-set or missing verdict, or a non-:success
   execution, reads as :unknown, never coerced/guessed).

   Args:
     ctx   — context with :event-store / :llm-provider
     opts  — {:signature :reasoning :candidates :model :timeout-ms}
       :signature   — the new task's signature text
       :reasoning   — the reranker's domain reasoning for the new task
       :candidates  — vector of {:id :label :description} (CV-C item 3's
                      `nearest-families`); :id is coerced to a string for
                      the workflow's :candidates blackboard input
       :model       — OPTIONAL model override (RR-2-style; see `resolve-model`)
       :timeout-ms  — OPTIONAL explicit execution budget (see
                      `resolve-timeout-ms`; shares the reranker's
                      `:rerank-timeout-ms` ctx knob and default budget —
                      this is the same shape of single-:llm-node call)."
  [ctx {:keys [signature reasoning candidates model timeout-ms]}]
  (let [budget-ms (resolve-timeout-ms ctx timeout-ms)
        resolved-model (resolve-model ctx model)
        sheet-id (orc/build-workflow! ctx (domain-family-merge-workflow resolved-model))
        inputs {:task (or signature "")
                :reasoning (or reasoning "")
                :candidates (mapv (fn [{:keys [id label description]}]
                                    {:id (str id)
                                     :label (or label "")
                                     :description (or description "")})
                                  candidates)}
        result (orc/execute ctx sheet-id inputs :timeout-ms budget-ms)]
    (if (not= :success (:status result))
      (do (u/log :ai.obney.orc.ontology.core.reranker/merge-family-workflow-failed
                  :status (:status result)
                  :error (:error result)
                  :terminal-reason (:terminal-reason result)
                  :duration-ms (:duration-ms result))
          {:kind :unknown :family nil :reasoning nil :usage nil})
      (let [parsed (:outputs result)
            verdict-kind (some-> (:verdict parsed) name keyword)
            kind (combine-merge-verdict verdict-kind
                                        (:subject_matter_same parsed)
                                        (:output_kind_same parsed))]
        (cond-> {:kind kind :family nil :reasoning nil :usage (:usage result)}
          (:family parsed) (assoc :family (:family parsed))
          (:merge_reasoning parsed) (assoc :reasoning (:merge_reasoning parsed)))))))

;; --- Task classifier ---

(defn- merge-family!* [ctx opts]
  (#'merge-family!
   ctx opts))

(def rerank-fallback-sources
  "Every :rerank-source value that means THE RERANKER DID NOT RANK — the
   result set is raw ColBERT ordering with nil :fitness-score/:reasoning.

     :colbert-fallback — genuine rerank failure (threw / nil / empty)
     :timeout-fallback — RR-1 (ADR 0020): the call timed out and so did its
                         one retry. Transient infra, not epistemic
                         uncertainty about the corpus — but from the
                         classifier's seat the epistemic state is identical
                         (we do NOT know the fit), so the ACTION is
                         identical: EL-3 / ADR 0015 detect-and-defer.

   Membership, not equality: a new fallback flavour must be added HERE, or
   it silently skips the defer and re-creates the 8/8 fallback-mint
   conflation (a nil fitness reads as 0.0 → below threshold → fresh mint)."
  #{:colbert-fallback :timeout-fallback})

(defn rerank-fallback?*
  "True when a candidate's :rerank-source says the reranker did not rank."
  [candidate]
  (contains? rerank-fallback-sources (:rerank-source candidate)))

(def classify-retrieval-k
  "The classifier's retrieval :k — AND the bound on the audited pre-gate
   ranking snapshot (:ranked-candidates on :classification/task-classified /
   :classification/task-classification-deferred; the schemas' {:max 5} mirrors
   this number). One value so the retrieval and the audit bound cannot
   drift apart."
  5)

(defn reduce-ranked-candidate
  "CC-23, the spec's DecidedRankingIsRecorded: reduce ONE retrieval
   candidate to its audit identity — candidate identity (target-id), the
   granularity/axis, the reranker's :fitness-score, the raw ColBERT
   retrieval :score when present, and the :rerank-source.

   NEVER :content, NEVER :summary, no description text of any kind — the
   CC-21 lesson and the spec's explicit payload bound (measured: candidate
   content was 59.4% of the tree-class evidence payload). Optional fields
   are OMITTED, not nil (the CC-31 idiom): a fallback candidate's nil
   :fitness-score is an absent key, so `(contains? entry :fitness-score)`
   distinguishes 'never scored' from 'scored 0.0'."
  [c]
  (let [granularity (-> c :document-metadata :granularity)]
    (cond-> {:target-id (or (-> c :document-metadata :target-id)
                            (:document-id c))
             :granularity (if (keyword? granularity)
                            granularity
                            (keyword (str granularity)))}
      (some? (:rerank-source c)) (assoc :rerank-source (:rerank-source c))
      (some? (:fitness-score c)) (assoc :fitness-score (:fitness-score c))
      (some? (:score c))         (assoc :score (:score c)))))

(defn reduce-ranked-candidates
  "The bounded pre-gate ranking snapshot for one classification decision:
   the RAW (ungated) candidates, in decision order, capped at
   `classify-retrieval-k`, each entry reduced by `reduce-ranked-candidate`."
  [raw-candidates]
  (into [] (comp (take classify-retrieval-k)
                 (map reduce-ranked-candidate))
        raw-candidates))

(defn- get-tree-class-children
  "Return the children of `parent-target-id` as {:target-id :description}
   maps. Reads the concepts read-model for narrower URIs and pulls each
   child's description from the descriptions read-model, trying :tree-class
   scope FIRST (RS-3: a runtime-emergent domain child describes itself
   through the CV-1 signature claim route, which lands under :tree-class —
   C-Loop-1) and falling back to :tree-fingerprint (the seeded instances,
   C-2d-1's projector). RS-P2's Q-c finding: reading :tree-fingerprint only
   made every domain child invisible to this walk even though its parent
   edge existed. Children without a description under EITHER scope are
   dropped (the rerank step needs content).

   RS-5 (gap A): each returned map also carries `:scope` — the SCOPE the
   description was actually found under (`:tree-class` or
   `:tree-fingerprint`), never hardcoded — so `pick-best-child` can stamp
   the synthetic candidate's `:document-metadata :granularity` with the
   scope it was read under instead of a hardcoded axis.

   CV-E (`DomainFamilyIsALeafOnTheDomainAxis`, revised C5'): a child that IS
   a domain family (`non-family-child?`) is dropped BEFORE its description
   is even read — walk-down never descends into a family, so a shape whose
   only child is a family returns the shape itself (empty children here is
   the genuine-leaf case one level up in `walk-down-from`)."
  [ctx parent-target-id]
  (let [parent-uri (str tree-class-uri-prefix parent-target-id)
        child-uris (or (task-classifier-get-narrower-concepts ctx parent-uri) #{})]
    (vec
      (keep (fn [child-uri]
              (let [child-id (uri->target-id child-uri)]
                (when (non-family-child? ctx child-id)
                (let [tree-class-desc (get-description ctx :tree-class child-id)
                      scope (if tree-class-desc :tree-class :tree-fingerprint)
                      desc (or tree-class-desc
                               (get-description ctx :tree-fingerprint child-id))]
                  (when desc
                    {:target-id child-id
                     :scope scope
                     :description desc})))))
            child-uris))))

(defn- pick-best-child
  "Re-rank a candidate list of children against the caller's intent.
   Returns {:target-id :fitness-score :reasoning} for the best child
   that meets the auto-classify threshold, or nil if no child does. When the
   reranker answered but its ranking named no usable offered child, returns
   {:rerank-failure <the failure>} instead: that is a reranker failure, not
   'no child met the threshold'. A reranker timeout is
   {:rerank-failure {:reason :timeout}} and a reranker that returned nothing
   (a nil, failed execution) is {:rerank-failure {:reason :no-result}}.
   'No children' and 'top child below the threshold' stay nil. The best child is the one whose document-id
   the top entry carries; `parse-reranked-json` takes that id from the child
   offered at the position the reranker named, never from the model.

   RR-2: `model` is an OPTIONAL reranker :model override, threaded
   straight through to `rerank!`'s own :model opt — nil is a no-op.

   RS-5 (gap A): each candidate's `:document-metadata :granularity` is the
   SCOPE `get-tree-class-children` actually read the child's description
   under (`:scope`, RS-5) — `:tree-class` for a runtime-emergent domain
   child (CV-1's signature route) or `:tree-fingerprint` for a seeded
   instance — never a hardcoded axis. Defaults to `:tree-fingerprint` when
   a caller-supplied child map carries no `:scope` (defensive; every child
   `get-tree-class-children` returns carries one)."
  [ctx intent children threshold model]
  (when (seq children)
    (let [candidates (mapv (fn [c]
                             {:content (or (-> c :description :summary) "")
                              :score 0.0
                              :document-id (str (:target-id c))
                              :document-metadata {:granularity (or (:scope c) :tree-fingerprint)
                                                  :target-id (:target-id c)
                                                  :confidence 1.0
                                                  :last-update "—"}})
                           children)
          reranked (task-classifier-rerank! ctx {:query intent
                                 :intent intent
                                 :candidates candidates
                                 :model model})
          top-1 (first reranked)]
      (cond
        (timed-out? reranked)
        {:rerank-failure {:reason :timeout}}

        (nil? reranked)
        {:rerank-failure {:reason :no-result}}

        :else
        (if-let [failure (:rerank-invalid (meta reranked))]
          {:rerank-failure failure}
          (when (and top-1 (>= (or (:fitness-score top-1) 0.0) threshold))
            (let [matching (some (fn [c]
                                   (when (= (str (:target-id c)) (:document-id top-1))
                                     c))
                                 children)]
              {:target-id (:target-id matching)
               :fitness-score (:fitness-score top-1)
               :reasoning (or (:reasoning top-1) "")})))))))

(defn walk-down-from
  "Descend the tree-class hierarchy from `current` until a leaf is
   reached, the depth cap fires, or no child meets the auto-classify
   threshold.

   Returns {:assigned-tree-id :confidence :reasoning :parent-tree-id
            :was-fresh-mint?}. When the reranker fails while choosing among
   the children of the current class (a timeout, no result, an unusable
   ranking), at any depth, the walk stops at the current class (already
   matched, so already assigned, nothing minted) and the result also carries
   :rerank-failure and :walk-down-stopped {:at <target-id> :failure <map>}.

   Specificity-threshold is the ENTRY gate (handled by `classify-task`
   before invoking this fn); it does not affect mid-walk behavior. Once
   a walk starts, it continues as long as some child meets the
   auto-classify threshold or the depth cap is reached.

   Algorithm:
   - Depth cap (>= 5): stop with current as the answer; log.
   - Otherwise: look at children.
     - No children OR no child passes auto-classify-threshold:
       - If we walked here (depth > 0): mint fresh leaf under current
         (current is the deepest matched ancestor per C-2d Decision 3).
       - If we never walked (depth = 0): return current as-is — we only
         LOOKED at children, never committed to descending.
     - A child passes: recurse on it at depth+1, carrying current's
       target-id forward as the new parent for the child.

   RR-2: `model` is an OPTIONAL reranker :model override, threaded
   unchanged through every `pick-best-child` call and the recursion —
   nil is a no-op (each rerank! resolves its own default)."
  [ctx intent current depth auto-threshold parent-id model]
  (cond
    (>= depth max-walk-depth)
    (do (u/log :ai.obney.orc.ontology.core.task-classifier/walk-down-depth-cap-hit
               :depth depth
               :target-id (:target-id current))
        {:assigned-tree-id (:target-id current)
         :confidence (:fitness-score current)
         :reasoning (or (:reasoning current) "")
         :parent-tree-id parent-id
         :was-fresh-mint? false})

    :else
    (let [children (get-tree-class-children ctx (:target-id current))]
      (cond
        (empty? children)
        {:assigned-tree-id (:target-id current)
         :confidence (:fitness-score current)
         :reasoning (or (:reasoning current) "")
         :parent-tree-id parent-id
         :was-fresh-mint? false}

        :else
        (let [best (pick-best-child ctx intent children auto-threshold model)]
          (cond
            (:rerank-failure best)
            {:assigned-tree-id (:target-id current)
             :confidence (:fitness-score current)
             :reasoning (walk-down-stopped-reasoning (:target-id current) (:rerank-failure best))
             :parent-tree-id parent-id
             :was-fresh-mint? false
             :rerank-failure (:rerank-failure best)
             :walk-down-stopped {:at (:target-id current)
                                 :failure (:rerank-failure best)}}

            (nil? best)
            (if (pos? depth)
              {:assigned-tree-id (random-uuid)
               :confidence (:fitness-score current)
               :reasoning "Walk-down considered children of matched ancestor; none met threshold. Minting fresh leaf under the deepest matched ancestor."
               :parent-tree-id (:target-id current)
               :was-fresh-mint? true}
              {:assigned-tree-id (:target-id current)
               :confidence (:fitness-score current)
               :reasoning (or (:reasoning current) "")
               :parent-tree-id parent-id
               :was-fresh-mint? false})

            :else
            (recur ctx intent best (inc depth) auto-threshold
                   (:target-id current) model)))))))

(defn tree-class-candidate? [c]
  (= :tree-class (-> c :document-metadata :granularity)))

(defn candidate-class-id
  "Stable tree-class id for a candidate — reuses coerce-to-uuid so a seed
   tree-class with a string target-id (e.g. 'seed:tree:SequentialPipeline')
   is a valid bundle target rather than being silently dropped (a real
   prototype finding)."
  [c]
  (some-> c :document-metadata :target-id coerce-to-uuid))

(defn bundle-decision
  "EL-1b Part 1. Given the retrieved candidates, decide whether a confident
   no-match (:novel) should BUNDLE onto an existing tree-class instead of
   scattering a fresh random-uuid.

   Multi-signal: rank-fuses (the ontology library's fusion) the :tree-class candidates' reranker fitness
   (intent fit, EL-2-grounded) with their ColBERT raw score (semantic /
   description match) to pick the single best :tree-class candidate, then
   gates that winner on ABSOLUTE fitness in the bundle band
   [bundle-threshold, threshold). (Fusion chooses; the absolute fitness gates —
   pure rank fusion cannot separate a variant from junk, a prototype finding.)
   A tie on the fused score goes to the better fit.

   Returns the existing class's id to bundle onto, or nil to mint fresh.
   Only :tree-class candidates are considered — convergence rides the
   instruction-aware axis, never :tree-fingerprint."
  [candidates bundle-threshold threshold]
  (let [tcs (filterv tree-class-candidate? candidates)
        fit-by-id (into {} (keep (fn [c] (when-let [id (candidate-class-id c)]
                                           [id (or (:fitness-score c) 0.0)]))
                                 tcs))
        sem-by-id (into {} (keep (fn [c] (when-let [id (candidate-class-id c)]
                                           [id (or (:score c) 0.0)]))
                                 tcs))
        ranking (fn [by-id]
                  (->> by-id (sort-by val >) (mapv (fn [[id _]] {:uri (str id)}))))
        lists (into {} (filter (comp seq val))
                    {:fitness (ranking fit-by-id) :match (ranking sem-by-id)})
        fused (when (seq lists) (ontology-lib/fuse lists))
        _ (when (:cognitect.anomalies/category fused)
            (throw (ex-info "Rank fusion of the bundle candidates failed" {:anomaly fused})))
        id-by-uri (into {} (map (fn [id] [(str id) id])) (keys fit-by-id))
        top (->> fused
                 (sort-by (juxt (comp - :score) #(get-in % [:ranks :fitness] Long/MAX_VALUE)))
                 first)
        top-id (some-> top :uri id-by-uri)
        fit (get fit-by-id top-id 0.0)]
    (when (and top-id
               (>= fit bundle-threshold)
               (< fit threshold))
      top-id)))

(defn shape-candidates-only
  "The candidates a SHAPE-axis decision (the bundle) may land on: every
   :tree-class candidate that is not a domain family. A family is never a shape
   class (DomainFamilyIsALeafOnTheDomainAxis) and the bundle must not place a
   task in one unjudged (live finding: a marathon task bundled into a
   recipe-scaling family). CV-E: match and walk-down can no longer reach a
   family at all (search-descriptions excludes them from the ranking, and
   walk-down excludes them from its children), so this is now belt-and-braces
   for the bundle's own candidate set specifically. A failed lookup drops the
   candidate too: a bundle never lands on an unverified class. Non-tree-class
   candidates pass through (bundle-decision ignores them)."
  [ctx candidates]
  (let [family-parent-fn (or (:domain-family-parent-fn ctx) default-domain-family-parent-fn)]
    (filterv (fn [c]
               (or (not (tree-class-candidate? c))
                   (let [id (candidate-class-id c)]
                     (and id
                          (try (nil? (family-parent-fn ctx id))
                               (catch Throwable t
                                 (u/log :ai.obney.orc.ontology.core.task-classifier/bundle-family-lookup-failed :target-id id :error (.getMessage t))
                                 false))))))
             candidates)))

(defn default-newborn?-fn
  "CV-A item 4 (`NewbornFamilyIsMatchableNotSurfaced`) — the real default
   for the `:newborn?-fn` injected capability: true when `target-id` is a
   domain family in the learning ontology (a target of class
   `learning:DomainFamily`, a runtime-minted family), false for a curated/seeded class and for any read that
   cannot be resolved (this seam only governs SURFACING, never an
   identity/mint decision, so it is safe to read a failure as \"not a
   newborn\" rather than deferring the whole classification over it)."
  [ctx target-id]
  (try
    (boolean
     (when (:event-store ctx)
       (some? (learning-family-target ctx target-id))))
    (catch Throwable _ false)))

(defn- format-keys [keys]
  (if (seq keys)
    (str/join " " (map pr-str keys))
    "(none)"))

(defn- format-tools [tools]
  (if (seq tools)
    (str/join " " tools)
    "(none)"))

(defn build-task-signature
  "Pure: build the static-config signature string for classification.

   Contains the node's :instruction, :reads keyword names, :writes
   keyword names and :mcp-tools, one labelled line each (INSTRUCTION,
   READS, WRITES, MCP-TOOLS); a missing list renders as (none). Per the C-2c sub-grill
   Decision 6 (Framing B), this is the static slice of the signature;
   the caller concatenates parent-context separately via classify-task's
   :parent-summary opt.

   Designed for repl-researcher nodes. Works for :llm nodes too (no
   :mcp-tools → '(none)')."
  [node]
  (str "INSTRUCTION:\n"
       (or (:instruction node) "(no instruction)")
       "\n\nREADS: " (format-keys (:reads node))
       "\nWRITES: " (format-keys (:writes node))
       "\nMCP-TOOLS: " (format-tools (:mcp-tools node))))

(defn confidence-gate-report
  "CC-20 (ADR 0027 decision 2): what the classify confidence gate DID on one
   classification — pure over the classify result + the threshold it judged
   against.

   The CC-20 derivation deliberately did NOT migrate this gate's form:
   its property is 'is the BEST match good enough to assign', judged on the
   top-1, and every candidate-set-relative form is degenerate there —
   rank(top-1) is identically 1 and min-max/TMM(top-1) is identically 1.0
   (the CC-20 issue's documented caution verbatim), while z(top-1) measures
   separation-from-the-pack, a different property. The thresholded quantity is
   the reranker's rubric-anchored fitness, not a corpus-scale similarity
   score. What CC-19 DID measure (N=156 real classifications) is that the
   gate is near-inert in [0.4, 0.9] (rejects 2-4 of 156; median 0.98) with
   its real signal in the low tail (the two fresh-mints sat at 0.35 and 0.0)
   — and nothing could report that. This report is the fix ADR 0027 names:
   a gate must be able to say whether it is doing anything."
  [{:keys [outcome confidence top-candidates was-fresh-mint? rerank-fallback?]} threshold]
  (let [top-score (double (or confidence 0.0))]
    (cond-> {:outcome outcome
             :threshold (double threshold)
             :top-score top-score
             :margin-to-threshold (- top-score (double threshold))
             :candidate-count (count top-candidates)
             :rerank-fallback? (boolean rerank-fallback?)}
      (some? was-fresh-mint?) (assoc :was-fresh-mint? (boolean was-fresh-mint?)))))

(defn log-confidence-gate!
  "Emit the ADR-0027 confidence-gate report for one classification."
  [result threshold]
  (let [report (confidence-gate-report result threshold)]
    (u/log :ai.obney.orc.ontology.core.task-classifier/classify-confidence-gate
           :outcome (:outcome report)
           :threshold (:threshold report)
           :top-score (:top-score report)
           :margin-to-threshold (:margin-to-threshold report)
           :candidate-count (:candidate-count report)
           :rerank-fallback? (:rerank-fallback? report)
           :report report)
    result))

(defn- canonicalize-domain-label
  "RS-2: the ONLY normalisation applied to the reranker's JUDGED
   :domain-label — trim, lower-case, then collapse internal whitespace runs
   to a single hyphen. A FORMATTING rule, not a matching rule: no synonym
   lists, no fuzzy/regex matching over model prose (D7/D7b). A nil or blank
   label canonicalises to nil, which callers below treat as an absent label
   (`DomainCoverageIsJudgedNotInferred` — no child is ever minted from an
   empty label)."
  [label]
  (when (and (string? label) (not (str/blank? label)))
    (let [canonical (-> label
                        str/trim
                        str/lower-case
                        (str/replace #"\s+" "-"))]
      (when-not (str/blank? canonical) canonical))))

(defn- stable-domain-child-identity
  "RS-2's `stable_domain_child_identity` (@invariant
   DomainChildIdentityIsStable): the domain-child identity derived
   DETERMINISTICALLY from the parent tree-class id + the CANONICAL (chosen)
   label — same task, same label, same identity every time. Same
   derivation as `commands.clj`'s private `stable-uuid-from`
   (`UUID/nameUUIDFromBytes` over a namespaced string); copied here as a
   one-liner rather than importing `commands` into this pure ns."
  [parent-id canonical-label]
  (java.util.UUID/nameUUIDFromBytes
    (.getBytes (str "domain-child:" parent-id ":" canonical-label) "UTF-8")))

(defn- default-domain-children-fn
  "The real default for the `:domain-children-fn` injected capability: the
   existing domain children of a :tree-class parent, as
   {:target-id :domain-label} maps. Reads the learning ontology: the
   `learning:DomainFamily` targets that are `skos:broader` the parent's
   target, each with the domain label its target carries — RS-3's
   `:classification/mint-domain-child` records the judged domain label on the
   family's target at birth (RS-P2: the command path, never a description body
   write — CC-6). A child whose label is blank, or that is marked
   undescribed, is excluded — absent -> no children.

   Does NOT fail open. A store failure here is not \"no children yet\" —
   reading it that way would mint a fresh sibling for a domain that already
   has a child (the scatter this arc exists to prevent). The failure
   propagates and `assign-domain-child` turns it into a domain-axis deferral
   (`:children-lookup-failed`) that leaves the pre-existing assignment
   untouched and mints nothing (DomainCoverageIsJudgedNotInferred: what
   cannot be resolved defers and records why)."
  [ctx parent-target-id]
  (->> (learning-parent-family-concepts ctx parent-target-id)
       (keep (fn [concept]
               (when-let [child-id (family-concept-id concept)]
                 {:target-id child-id :domain-label (:label concept)})))
       vec))

(defn- domain-deferral
  "RS-2's `:domain-deferral` marker: the domain axis could not be resolved
   (coverage :unknown/missing/malformed, a blank/nil label where a child
   would have been minted — 'no child from an empty label' — a failed
   children/families lookup, an unresolved merge verdict, or CV-D's
   `:label-taken` identity collision). No child is created; the
   pre-existing match/walk-down assignment is left exactly as it was, and
   the reason is recorded."
  ([] (domain-deferral :unknown-coverage))
  ([reason] {:axis :domain :reason reason}))

(defn default-domain-families-fn
  "CV-A item 1 — the real default for the `:domain-families-fn` injected
   capability: every domain family in the tenant, tenant-wide (see
   `ontology/existing-domain-families`): the families nearest the task text the landing put on
   the context under `:family-task-text` when the host defines the family index, the newest
   families otherwise."
  [ctx]
  (existing-domain-families* ctx (:family-task-text ctx)))

(def family-index-id
  "The id of the derived late-interaction index of the domain families' full descriptions: each
   family's birth description plus its learned summary. A host defines it in `:ontology/indexes`
   with `family-index-definition`; without it the nearest-family ranking is the graph signal
   alone."
  "orc-domain-families")

(defn family-index-definition
  "The definition of the family index for a late-interaction `model`: the full description of
   every `learning:DomainFamily`, its birth `:description` and the learned summary of its Living
   Description (`[:attributes :living-description :summary]`, the claims assembled from every
   task that landed on it)."
  [model]
  {:kind :late-interaction
   :fields [:description [:attributes :living-description :summary]]
   :classes [learning/learning-domain-family-class]
   :model model})

(def description-index-id
  "The id of the derived late-interaction index of the learning ontology's Living Descriptions.
   A host defines it in `:ontology/indexes` with `description-index-definition`; without it a
   description search finds nothing."
  "orc-descriptions")

(defn granularity-narrowing
  "The library class narrowing of a description search's `granularity`, a keyword of
   `learning/learning-target-classes`, a set of them, or `:all`: `{:classes [...]
   :exclude-classes [...]}`, with either key absent when it has no entry. A class covers its
   sub-classes, so `:tree-fingerprint` names `learning:TreeFingerprint` and excludes
   `learning:BehavioralSubtree`, a sub-class of it, unless `:behavioral-subtree` is wanted too.
   `:all` is no narrowing."
  [granularity]
  (if (= :all granularity)
    {}
    (let [wanted (if (set? granularity) granularity #{granularity})
          classes (mapv (fn [g] (or (get learning/learning-target-classes g)
                                    (throw (ex-info "Unknown description granularity" {:granularity g}))))
                        (sort wanted))
          behaviours (:behavioral-subtree learning/learning-target-classes)]
      (cond-> {:classes classes}
        (and (contains? wanted :tree-fingerprint) (not (contains? wanted :behavioral-subtree)))
        (assoc :exclude-classes [behaviours])))))

(def description-model-settings
  "The settings of the ColBERT model behind the description index, the ones the retired
   colbert-service description index ran with: 464 query rows, the measured default of
   colbert-service's `default-maximum-query-tokens`, and 256-token passages, the old reindex's
   `:max-document-length`. A host passes them to `ai.obney.ontology.colbert/model`."
  {:maximum-query-tokens 464 :passage-tokens 256})

(defn description-index-definition
  "The definition of the description index for a late-interaction `model`: the `:summary` of the
   Living Description of every learning target that is a description-search document
   (`learning/description-search-classes`), a workflow's tree summary among them, as a document of
   its own kind: only a search that names `:workflow`, or none, returns one."
  [model]
  {:kind :late-interaction
   :fields [[:attributes :living-description :summary]]
   :classes learning/description-search-classes
   :model model})

(def claim-index-id
  "The id of the derived late-interaction index of the learning ontology's claims. A host
   defines it in `:ontology/indexes` with `claim-index-definition`; without it a claim search
   finds nothing."
  "orc-claims")

(defn claim-index-definition
  "The definition of the claim index for a late-interaction `model`: the text of every
   `learning:DescriptionClaim`, which is the claim's concept description (its content, or its
   identifier when the content is blank). The model is the description index's, with the same
   settings."
  [model]
  {:kind :late-interaction
   :fields [:description]
   :classes [learning/learning-claim-class]
   :model model})

(def ^:private nearest-families-expand-properties
  "The hierarchy links, in both of their views: a followed link is a step by the view of the
   concept it leaves, so the inverse names are followed too."
  ["skos:broader" "skos:narrower" learning/instance-of-property learning/has-instance-property])

(def ^:private nearest-families-expand-weights
  "The step weights of the managed hierarchy graph: a step up weighs 0.9 and a step down 0.85,
   for the family-to-class link and the tree-to-class link alike. `skos:narrower` and
   `learning:hasInstance` are the inverse views."
  {"skos:broader" 0.9 "skos:narrower" 0.85
   learning/instance-of-property 0.9 learning/has-instance-property 0.85})

(defn nearest-families
  "CV-C item 3 (`DomainFamilyMergeIsJudged`) — the nearest EXISTING domain
   families BY RANK for a would-be mint's merge judge, read from the learning
   ontology through the ontology library: a graph signal (`expand` over the
   hierarchy links from the RANKING's :tree-class candidates, seeded with both
   the tree class and the observed tree of each id) and, when the context
   defines `family-index-id`, a meaning signal (late-interaction match
   on the families' full descriptions, birth plus learned summary, floor 0.0), rank-fused (k 60, equal
   weights), all in ONE library `search` limited to merge-candidate-count (graph window and meaning window of 2 x limit, meaning floor 0.0). Only families are candidates, by
   `:classes` at the source (an ordinary shape class anywhere in the neighbourhood is
   never shown to the judge, and never takes a place in either signal's window).
   Rank order PRESERVED; no score is ever read for a decision (grill C3) — the
   0.0 similarity floor admits any family a meaning match reaches, never a
   cutoff the spec forbids ('no similarity cutoff').

   `:label`/`:description` are read from the learning ontology's family target.

   CV-D (`DomainFamilyMergeIsJudged`, revised C3'): `:proposed` — the
   family a landing would choose without a judge (a tenant-wide canonical-
   label match, a per-parent existing child, or a match/walk-down that
   REACHES a family) — is ALWAYS included among the returned candidates
   when non-nil. When the hybrid search already surfaced it, nothing
   changes. When it did not, its concept is fetched directly
   (`get-concept-by-uri`) and prepended, and the bound (merge-candidate-
   count) still applies to the REST of the list — the proposed family is
   never the one dropped to make room.

   Returns [{:id :label :description} ...]. Fail closed: any exception
   here PROPAGATES — the caller (`default-domain-merge-fn`, by way of
   `mint-domain-family-via-merge`'s try/catch) reads it as :unknown, never
   as \"no families\"."
  [ctx {:keys [signature reasoning ranking proposed]}]
  (let [merge-candidate-count (or (:merge-candidate-count ctx) default-merge-candidate-count)
        limit merge-candidate-count
        oid learning/learning-ontology-id
        seed-uris (into []
                        (comp (filter tree-class-candidate?)
                              (keep candidate-class-id)
                              (mapcat #(map (fn [g] (learning-target-uri g %)) [:tree-class :tree-fingerprint]))
                              (distinct))
                        ranking)
        query-text (str/trim (str (or signature "") " " (or reasoning "")))
        signals (cond-> #{}
                  (seq seed-uris) (conj :graph)
                  (and (contains? (:ontology/indexes ctx) family-index-id)
                       (not (str/blank? query-text)))
                  (conj :late-interaction))
        fused (if (seq signals)
                (learning-read
                 (ontology-lib/search ctx oid
                                      {:seed-uris seed-uris
                                       :query-text query-text
                                       :classes [learning/learning-domain-family-class]
                                       :signals signals
                                       :late-interaction-index family-index-id
                                       :graph-options {:properties nearest-families-expand-properties
                                                       :direction :both
                                                       :decay 0.6
                                                       :max-depth 2
                                                       :min-activation 0.01
                                                       :weights nearest-families-expand-weights}
                                       :min-scores {:late-interaction 0.0}
                                       :windows {:graph (* 2 limit) :late-interaction (* 2 limit)}
                                       :limit limit})
                 [])
                [])
        family-of (fn [concept]
                    (when (and (map? concept)
                               (= learning/learning-domain-family-class (:entity-type concept))
                               (family-concept-id concept))
                      {:id (learning-target-uri->target-id (:uri concept))
                       :label (:label concept) :description (:description concept)}))
        family (fn [id]
                 (when-let [concept (learning-family-concept ctx id)]
                   {:id id :label (:label concept) :description (:description concept)}))
        found (into []
                    (comp (keep family-of)
                          (take merge-candidate-count))
                    fused)]
    (if (or (nil? proposed) (some #(= proposed (:id %)) found))
      found
      (if-let [proposed-family (family proposed)]
        (into [proposed-family] (take (dec merge-candidate-count) found))
        found))))

(defn default-domain-merge-fn
  "CV-C (`DomainFamilyMergeIsJudged`) — the seam's real default: retrieves
   `nearest-families` and, when the neighbourhood is non-empty, asks ONE
   discrete question (`reranker/merge-family!`) with their full
   descriptions in view. An EMPTY neighbourhood is `:new` WITHOUT a call
   (grill C3 — nothing to compare against yet). `:same` naming a family
   NOT among the candidates actually shown to the judge is read as
   `:unknown` (a hallucinated / out-of-context id never lands); the
   returned `:family` is always OUR OWN copy of the shown candidate's id,
   never the judge's echoed string, so a JSON round-trip can never change
   its type/identity. An out-of-set or malformed verdict kind is
   `:unknown`, never coerced.

   `query` carries `:ranking` (`mint-domain-family-via-merge`'s `candidates`
   — the pre-gate retrieval ranking) alongside `:signature`/`:reasoning`;
   a caller-supplied `:domain-merge-fn` stub that ignores extra keys is
   unaffected (existing CV-A tests stub this seam with a 2-arg `[ctx
   query]` fn exactly as before). CV-D adds `:proposed` — the family a
   landing would choose without a judge — threaded straight to
   `nearest-families` so it is always among the shown candidates."
  [ctx {:keys [signature reasoning ranking proposed]}]
  (let [candidates (nearest-families ctx {:signature signature
                                          :reasoning reasoning
                                          :ranking ranking
                                          :proposed proposed})]
    (if (empty? candidates)
      {:kind :new}
      (let [{judge-kind :kind judge-family :family judge-reasoning :reasoning}
            (merge-family!* ctx {:signature signature
                                 :reasoning reasoning
                                 :candidates candidates})
            shown (some #(when (= (str (:id %)) (str judge-family)) %) candidates)
            kind (cond
                   (not (contains? #{:same :new :unknown} judge-kind)) :unknown
                   (and (= judge-kind :same) (not shown)) :unknown
                   :else judge-kind)]
        (cond-> {:kind kind}
          (and (= kind :same) shown) (assoc :family (:id shown))
          judge-reasoning (assoc :reasoning judge-reasoning))))))

(defn- family-by-canonical-label
  "The tenant-wide family, if any, whose OWN label canonicalises to
   `canonical-label` — the cheap, judge-free landing path (C1)."
  [families canonical-label]
  (some (fn [f]
          (when (= canonical-label (canonicalize-domain-label (:domain-label f)))
            f))
        families))

(defn- family-parented-under?
  [families target-id]
  (some #(= target-id (:parent-id %)) families))

(defn covered-leaf-neighbour
  "CV-A item 2 (`CoveredSeedProtection`): the first :tree-class candidate
   (RANK ORDER — `candidates` is the pre-gate ranking) that is judged
   `:covered`, has no domain families of its own (neither via the
   tenant-wide `families` set nor the legacy per-parent
   `:existing-domain-children` enrichment), and whose fitness is at or
   above `threshold` — or nil.

   Pure: no store access — `candidates` already carry RS-1's per-candidate
   domain verdict (`apply-rerank`'s JOIN) and `:existing-domain-children`
   (EL-2's enrichment); `families` is the tenant-wide set the caller already
   fetched once for the landing step below it."
  [candidates families threshold]
  (some (fn [c]
          (when (and (tree-class-candidate? c)
                     (= :covered (:domain-coverage c))
                     (not (family-parented-under? families (candidate-class-id c)))
                     (empty? (:existing-domain-children c))
                     (>= (or (:fitness-score c) 0.0) threshold))
            {:target-id (candidate-class-id c)}))
        candidates))

(defn- identity-already-taken?
  "CV-D item 4 (`MintDomainFamily`'s identity-collision guard): is a `:new`
   verdict's derived identity (`stable-domain-child-identity` of the shape
   + canonical label) already an EXISTING family's identity? Nothing else
   ever creates a concept at that exact derived URI, so a hit here means
   minting again would silently duplicate/overwrite it — the judge said
   :new, but the identity says otherwise.

   Reuses the `:domain-family-parent-fn` seam (CV-A item 3's own \"is this
   id a family\" check, `default-domain-family-parent-fn`) rather than
   reading the concept directly: every caller already provides or defaults
   this seam, so a pure test's declared world (no store, or a stubbed
   family set) governs this check exactly as it governs every other family
   lookup in this namespace — no second, unseamed store touch. Not
   fail-closed itself — the caller wraps this in its own try/catch and
   treats a failed check as unresolved, never as \"free\"."
  [ctx child-identity]
  (let [family-parent-fn (or (:domain-family-parent-fn ctx) default-domain-family-parent-fn)]
    (boolean (family-parent-fn ctx child-identity))))

(defn- mint-domain-family-via-merge
  "CV-A item 7 / CV-C / CV-D (`DomainFamilyMergeIsJudged`, revised C3') —
   the ONE call site where every proposal and every would-be mint is
   judged via the `:domain-merge-fn` seam (CV-C's `default-domain-merge-fn`
   real implementation, or a caller-supplied stub): `:kind :new` mints
   (guarded by the identity-collision check below), with the raw verdict
   carried on `:merge-verdict` so the wedge knows this is a genuine family
   birth (item 5's rich description + embedding); `:kind :same` lands on
   the named family instead (which may differ from `proposed`); anything
   else — including a seam failure — defers `:merge-unresolved`, mints
   nothing.

   `proposed` (CV-D) is the family a landing would choose WITHOUT a judge —
   a tenant-wide canonical-label match, a per-parent existing child, or a
   match/walk-down that reached a family — or nil for a genuine would-be
   FIRST mint with no such candidate. Threaded to the seam so
   `nearest-families` always shows it to the judge."
  [ctx base parent-id canonical-label verdict signature ranking proposed]
  (let [merge-fn (or (:domain-merge-fn ctx) default-domain-merge-fn)
        query {:signature signature
               :reasoning (:domain-reasoning verdict)
               :label canonical-label
               :ranking ranking
               :proposed proposed}
        verdict* (try (or (merge-fn ctx query) {:kind :unknown})
                      (catch Throwable t
                        (u/log :ai.obney.orc.ontology.core.task-classifier/domain-merge-failed :error (.getMessage t))
                        {:kind :unknown}))]
    (case (:kind verdict*)
      :new
      (let [child-identity (stable-domain-child-identity parent-id canonical-label)
            taken (try {:taken? (identity-already-taken? ctx child-identity)}
                       (catch Throwable t
                         (u/log :ai.obney.orc.ontology.core.task-classifier/domain-identity-check-failed :error (.getMessage t))
                         {:failed? true}))]
        (cond
          (:failed? taken)
          (-> base
              (assoc :domain-deferral (domain-deferral :merge-unresolved))
              (assoc :merge-verdict verdict*))

          (:taken? taken)
          (-> base
              (assoc :domain-deferral (domain-deferral :label-taken))
              (assoc :merge-verdict verdict*))

          :else
          (-> base
              (assoc :assigned-tree-id child-identity)
              (assoc :assigned-via :mint-domain-child)
              (assoc :parent-tree-id parent-id)
              (assoc :domain-label canonical-label)
              (assoc :was-fresh-mint? true)
              (assoc :merge-verdict verdict*))))

      :same
      (let [family-id (:family verdict*)
            family-parent-fn (or (:domain-family-parent-fn ctx) default-domain-family-parent-fn)
            family-parent (when family-id (family-parent-fn ctx family-id))]
        (if-not (:parent-id family-parent)
          (-> base
              (assoc :domain-deferral (domain-deferral :merge-unresolved))
              (assoc :merge-verdict verdict*))
        (-> base
            (assoc :assigned-tree-id family-id)
            (assoc :assigned-via :land-on-domain-child)
            (assoc :parent-tree-id (:parent-id family-parent))
            (assoc :domain-label (or (:domain-label family-parent) canonical-label))
            (assoc :was-fresh-mint? false)
            (assoc :merge-verdict verdict*))))

      (-> base
          (assoc :domain-deferral (domain-deferral :merge-unresolved))
          (assoc :merge-verdict verdict*)))))

(defn- assign-domain-child
  "RS-2 + CV-A: apply the LEGACY per-parent domain-child logic
   (LandOnDomainChild / MintSiblingDomainChild when this shape already has
   domain children of its own; a plain :covered no-op / defer when it does
   not) to a :match result already known to be on the :tree-class axis and
   already known NOT to land on an existing tenant-wide family, with
   `parent-id` = the assigned class and `verdict` = the assigned
   candidate's {:domain-coverage :domain-label :domain-reasoning} (RS-1).

   The one case this delegates onward: NO legacy children AND a would-mint
   coverage — CV-A's `MintDomainFamily`, judged by the merge seam
   (`mint-domain-family-via-merge`) rather than minted unconditionally.

   Every branch carries :domain-verdict (the RAW verdict, unnormalised) and
   :domain-children-considered (the RAW labels the seam returned) so RS-3
   can record them."
  [ctx result parent-id verdict signature ranking]
  (let [children-fn (or (:domain-children-fn ctx) default-domain-children-fn)
        children (try (or (children-fn ctx parent-id) [])
                      (catch Throwable t
                        (u/log :ai.obney.orc.ontology.core.task-classifier/domain-children-lookup-failed
                               :parent-target-id parent-id
                               :error (.getMessage t))
                        :ai.obney.orc.ontology.core.task-classifier/lookup-failed))
        lookup-failed? (= :ai.obney.orc.ontology.core.task-classifier/lookup-failed children)
        children (if lookup-failed? [] children)
        considered (mapv :domain-label children)
        canonical-label (canonicalize-domain-label (:domain-label verdict))
        coverage (:domain-coverage verdict)
        base (-> result
                (assoc :domain-verdict verdict)
                (assoc :domain-children-considered considered))]
    (cond
      lookup-failed?
      (assoc base :domain-deferral (domain-deferral :children-lookup-failed))

      (seq children)
      (if-not canonical-label
        (assoc base :domain-deferral (domain-deferral))
        (let [existing (some (fn [c]
                               (when (= canonical-label
                                       (canonicalize-domain-label (:domain-label c)))
                                 c))
                             children)]
          (mint-domain-family-via-merge ctx base parent-id canonical-label verdict signature ranking
                                        (:target-id existing))))

      :else
      (case coverage
        :covered base

        (:partial :uncovered)
        (if-not canonical-label
          (assoc base :domain-deferral (domain-deferral))
          (mint-domain-family-via-merge ctx base parent-id canonical-label verdict signature ranking nil))

        (assoc base :domain-deferral (domain-deferral))))))

(defn- run-domain-axis-for-match
  "CV-A/CV-D/CV-E: the domain axis for a :match already known to be on the
   :tree-class axis and already known NOT to itself be a domain family
   (`maybe-assign-domain-child` checks that first — DomainFamilyIsALeafOnTheDomainAxis).

   Order (grill C3/C4, `DomainChildrenAreAlwaysConsidered`): covered-seed
   protection → the judged question (a tenant-wide canonical-label match, or
   a genuine would-be mint — the legacy per-parent mechanism's own
   child-label proposal included) — CV-D (`DomainFamilyMergeIsJudged`,
   revised C3'): there is no unjudged landing; a proposed family is always
   among the judge's candidates.

   `families` is fetched ONCE (a failed read defers
   `:families-lookup-failed`, never read as \"no families\") and reused by
   both protection and the tenant-wide proposal, so a pre-existing
   mis-parented family never captures a task a covered seed should have
   kept (`protection-runs-before-family-landing`).

   CV-E (`DomainFamilyIsALeafOnTheDomainAxis`, revised C5'): there is no
   longer a `reached-family-id` — `search-descriptions` excludes every
   family from the ranking and walk-down excludes them from its children,
   so a match can never REACH a family in the first place. A family is
   proposed to the judge only by its label (the tenant-wide match below) or
   a shape's own existing child label (`assign-domain-child`)."
  [ctx result candidates verdict threshold signature]
  (let [parent-id (:assigned-tree-id result)
        canonical-label (canonicalize-domain-label (:domain-label verdict))
        coverage (:domain-coverage verdict)
        base (assoc result :domain-verdict verdict)]
    (if-not canonical-label
      (assign-domain-child ctx base parent-id verdict signature candidates)
      (let [families-fn (or (:domain-families-fn ctx) default-domain-families-fn)
            fetch (try {:families (or (families-fn (assoc ctx :family-task-text signature)) [])}
                       (catch Throwable t
                         (u/log :ai.obney.orc.ontology.core.task-classifier/domain-families-lookup-failed :error (.getMessage t))
                         {:failed? true}))
            families (:families fetch)
            neighbour (when (and (contains? #{:partial :uncovered} coverage) (not (:failed? fetch)))
                        (covered-leaf-neighbour candidates families threshold))
            label-family (when-not (:failed? fetch)
                          (family-by-canonical-label families canonical-label))
            proposed-id (:target-id label-family)]
        (cond
          (:failed? fetch)
          (assoc base :domain-deferral (domain-deferral :families-lookup-failed))

          neighbour
          (-> base
              (assoc :assigned-tree-id (:target-id neighbour))
              (assoc :assigned-via :match)
              (assoc :was-fresh-mint? false)
              (assoc :domain-selection {:preferred (:target-id neighbour)
                                        :over parent-id
                                        :reason :covered-leaf-neighbour}))

          (and proposed-id (contains? #{:partial :uncovered} coverage))
          (mint-domain-family-via-merge ctx base parent-id canonical-label verdict signature candidates proposed-id)

          :else
          (assign-domain-child ctx base parent-id verdict signature candidates))))))

(defn maybe-assign-domain-child
  "RS-2 + CV-A entry point: after the existing match/bundle/walk-down/
   deferral logic produces `result`, widen it with the domain-axis outcome.

   :bundle, walk-down's own :mint, :walk-down proper, :uncertain, and a
   :tree-fingerprint-axis :match pass through UNTOUCHED. Only a :match that
   resolves to a :tree-class candidate runs the domain axis.

   CV-E (`DomainFamilyIsALeafOnTheDomainAxis`, revised C5'): there is no
   longer a family-reach check here. Before this bundle, a :match or
   :walk-down could land ON a domain family (search-descriptions' ranking
   and walk-down's own children both used to include them), so this
   function first asked whether the assigned class was itself a family and,
   if so, rewrote the result into a match on the family's OWN parent shape.
   Now `search-descriptions` excludes every family from the ranking
   (the search's own `:exclude-classes`) and
   walk-down excludes them from its children (`get-tree-class-children`'s
   `non-family-child?`), so neither route can ever hand this function a
   family as the assigned class — the lookup and rewrite are UNREACHABLE
   from any live caller (classify-task is the only caller) and have been
   removed. A family is still reachable, but only as a PROPOSAL to the
   merge judge: its label (`assign-domain-child` / `run-domain-axis-for-
   match`'s tenant-wide match) or a shape's own existing child label
   (`assign-domain-child`)."
  [ctx result top-1 candidates threshold signature]
  (let [via (:assigned-via result)
        tree-class-match? (and (= :match via)
                               (= :tree-class (-> top-1 :document-metadata :granularity)))]
    (if tree-class-match?
      (run-domain-axis-for-match ctx result candidates
                                 (select-keys top-1 [:domain-coverage :domain-label :domain-reasoning :domain-description])
                                 threshold signature)
      result)))

(def classify-behaviors-opts-schema
  [:map
   [:task-signature      :string]
   [:threshold           [:and number? [:>= 0.0] [:<= 1.0]]]
   [:structural-context  {:optional true} [:maybe :uuid]]
   [:top-n               {:optional true} :int]
   [:model               {:optional true} [:maybe :string]]])

;; --- Domain penalty ---

(def default-penalty-config
  "The shipped penalty configuration (CC-20, ADR 0027 — form derived before
   value, both derived ONCE from the banked CC-16 cells:
   doc/build-timeline/evidence/cc16/cc16-cells-{shipped,32}.edn — 559 real
   cells x 2 positive-signal variants x 2 query-token limits, real JVM
   ColBERT, real production bodies).

     :scorer          — :colbert (DEFAULT) | :embedding. Selects the backend.
     :embedding-model — embedding model id when :scorer is :embedding (nil =>
                        the embedding component default).
     :penalty-cap     — caps the penalty so it stays GRADED, never a hard zero
                        (demoted, not annihilated — reversible). Shared by
                        both gate forms.
     :gate            — the CC-20 gate: {:form :z-score ...} (see
                        z-gate-penalty + gate-config). Derived values:
                          :z-threshold 1.5 — inside the measured separability
                            band at the shipped query limit: ABOVE every
                            ground-truth own-domain cell (max witnessed z
                            +1.236, rename-symbol x Rename-move-symbol) and
                            BELOW the refactor force-fit (+1.729 at limit 464,
                            +3.011 at limit 32 — the form survives the ceiling
                            knob that moved the raw contrast 7x). Also the
                            exact bound below which a population of n<=4
                            PROVABLY cannot fire (sample z <= (n-1)/sqrt(n)).
                          :z-scale 0.1 — the demotion contract: the witnessed
                            force-fit excess (1.729-1.5) becomes p=0.0229,
                            1.58x P-B's measured demotion bar (0.0145); the
                            most extreme witnessed cell (z +4.24) stays at
                            p=0.27, well under the cap.
                          :min-population 5 — no population, no z: a
                            single-candidate pass (the banked web-search
                            canary probe) abstains STRUCTURALLY.
                        HOW THE GATE BEHAVES AS N GROWS (the property that
                        motivated CC-20): the population is the pass's own
                        candidates, so corpus growth refines the mean/sd
                        estimate instead of walking a fixed cutoff off the
                        distribution (Lee 2210.13678 §5.1; Hawking & Robertson
                        2003 §5.4), and per-query scale differences divide out
                        (Rossi CIKM'24 — the old margin's 6/559 firings were
                        all on the one longest-query task's scale).
     :positive-signal — CC-16 / ADR 0026: which reading of the positive signal
                        is APPLIED to the fitness (both are ALWAYS computed
                        and stamped; the other is shadow). :good-when is the
                        ADR-0026 reading — the use-case description ADR 0016's
                        contrast actually names. STAGE 2 FLIPPED BY CC-20: the
                        three ADR-0026 watch conditions are met on the banked
                        cells under the z gate — firing rate SEEN (42/559 at
                        the shipped limit); the web-search zero-FP case
                        exactly 0 (the probe pass abstains structurally, the
                        real Research cell sits at z +0.76); the force-fit
                        DEMOTES (p=0.0229 > 0.0145). Under :content+good-when
                        the force-fit contrast is NEGATIVE (-0.0018, rank 8/43
                        — the summary cancels its own guard), so NO gate of
                        any form can demote it: the flip is a precondition of
                        the EL-5 acceptance contract, not a preference.
     :colbert-norm    — {:max-score nil :method :batch-relative} (JVM-ColBERT
                        Slice 3, amended by CC-17 + CC-27): nil means 'the
                        ceiling of the ENCODING THAT PRODUCED THE SCORE' —
                        read per rerank call off the truncation report the
                        encode stamped on the results (CC-25's
                        results-maxsim-ceiling), NEVER the process default.
                        The process default is only that seam's loud,
                        no-identity fallback. Explicit numeric :max-score
                        configs keep their exact old behavior; the default
                        :batch-relative method never touches the ceiling.

   The pre-CC-20 absolute knobs (:margin 0.010, :penalty-scale 10.0) are
   DELIBERATELY ABSENT — not dead config. See legacy-absolute-defaults +
   gate-config: a config that names a :margin explicitly selects the frozen
   absolute form with its historical semantics."
  {:scorer :colbert
   :embedding-model nil
   :penalty-cap 0.6
   :gate {:form :z-score
          :z-threshold 1.5
          :z-scale 0.1
          :min-population 5}
   :positive-signal :good-when
   :colbert-norm {:max-score nil :method :batch-relative}})

(defn clamp
  "Clamp x to [lo, hi]."
  [x lo hi]
  (-> x (max lo) (min hi)))

(def legacy-absolute-defaults
  "The FROZEN pre-CC-20 absolute-gate calibration (Slice-4b margin retune +
   ADR 0016 scale). These are NOT the shipped defaults any more — CC-20
   (ADR 0027 decision 3) removed the absolute form from the default config
   because every value fitted to this scale was measured either inert (0/154,
   then 0/559 at margin 0.010 on the with-content signal) or firing on
   per-query scale rather than signal (6/559, all on the one longest-query
   task). They remain ONLY as the :or fallbacks of the explicit :absolute
   form, so an operator config or test that names a :margin without restating
   every knob keeps its exact historical meaning."
  {:penalty-scale 10.0
   :margin 0.010})

(defn contrast-population
  "CC-20: the population a z-gated pass judges against — {:n :mean :sd} over
   the pass's contrasts. Sample sd (n-1); degenerate populations (n<=1,
   all-equal) report :sd 0.0 rather than fabricating spread."
  [contrasts]
  (let [xs (mapv double contrasts)
        n (count xs)]
    (if (zero? n)
      {:n 0 :mean 0.0 :sd 0.0}
      (let [mean (/ (reduce + xs) (double n))
            sd (if (< n 2)
                 0.0
                 (Math/sqrt (/ (reduce + (map (fn [x] (let [d (- x mean)] (* d d))) xs))
                               (double (dec n)))))]
        {:n n :mean mean :sd sd}))))

(defn z-gate-penalty
  "CC-20: the :z-score gate for ONE candidate's contrast against the pass's
   population. Fires iff ALL of:
     - the population is estimable: n >= :min-population AND sd > 0
       (a single-candidate pass — e.g. the banked web-search canary probe —
       abstains STRUCTURALLY: a z against no population is not a z);
     - contrast > 0 — the ADR 0016 theory anchor: the penalty asserts 'the
       task is more the avoid-condition than the use-case', and a non-positive
       contrast means it is not, however extreme its z within the pass;
     - z = (contrast - mean) / sd  >  :z-threshold.
   Then penalty = clamp(z-scale * (z - z-threshold), 0, penalty-cap) —
   graded by HOW FAR outside the pass's own distribution the cell sits,
   capped so demotion never annihilates."
  [contrast {:keys [n mean sd] :as _population}
   {:keys [z-threshold z-scale min-population]
    :or {z-threshold 1.5 z-scale 0.1 min-population 5}}
   penalty-cap]
  (let [c (double contrast)]
    (if (or (< n (long min-population))
            (not (pos? (double sd)))
            (<= c 0.0))
      0.0
      (let [z (/ (- c (double mean)) (double sd))]
        (clamp (* (double z-scale) (max 0.0 (- z (double z-threshold))))
               0.0
               (double penalty-cap))))))

(defn gate-config
  "CC-20: resolve which gate FORM a config selects, plus that form's knobs.

   An explicit :margin ANYWHERE in the config selects the frozen :absolute
   form — an operator's calibrated pre-CC-20 override (or a test pinning the
   absolute arithmetic) keeps its exact historical meaning; missing absolute
   knobs fall back to legacy-absolute-defaults. Otherwise the config's :gate
   map, defaulted key-by-key from the shipped :z-score gate. The precedence
   matters for the production merge site (interface apply-rerank merges
   default-penalty-config UNDER the operator's :domain-penalty-config): the
   merged map always carries the default :gate, so :margin-present is the only
   honest signal that the operator asked for the absolute form."
  [config]
  (if (contains? config :margin)
    {:form :absolute
     :margin (double (:margin config))
     :penalty-scale (double (get config :penalty-scale
                                 (:penalty-scale legacy-absolute-defaults)))}
    (merge (:gate default-penalty-config) (:gate config))))

(defn domain-penalty
  "The CONTRASTIVE penalty for one candidate, given its two scores.

     cos-avoid — score(:avoid-when, task)  (MAX over the candidate's avoid guards)
     cos-good  — score(:good-when/:summary, task) (MAX over the positive signals)

   Returns a penalty in [0, penalty-cap]. Fires (> 0) ONLY when
   cos-avoid - cos-good > margin: the task is more the avoid-condition than the
   use-case, beyond scorer noise. good >= avoid (or within margin) => 0.

   CC-20: this is the frozen :absolute-form PRIMITIVE — a pure per-cell fn of
   two cosines, reachable only from an explicit-:margin config (gate-config).
   The shipped default gate is population-relative (z-gate-penalty) and does
   not route through here; missing absolute knobs fall back to the frozen
   legacy-absolute-defaults, never to the shipped config (which no longer
   carries them)."
  ([cos-avoid cos-good]
   (domain-penalty cos-avoid cos-good legacy-absolute-defaults))
  ([cos-avoid cos-good {:keys [penalty-scale margin penalty-cap]
                        :or {penalty-scale (:penalty-scale legacy-absolute-defaults)
                             margin (:margin legacy-absolute-defaults)
                             penalty-cap (:penalty-cap default-penalty-config)}}]
   (let [contrast (- (double cos-avoid) (double cos-good) (double margin))]
     (clamp (* (double penalty-scale) (max 0.0 contrast))
            0.0
            (double penalty-cap)))))

(defn apply-penalty
  "final_fitness = llm_fitness * (1 - penalty). nil fitness passes through nil
   (the :colbert-fallback path leaves fitness nil on purpose)."
  [fitness penalty]
  (when (some? fitness)
    (* (double fitness) (- 1.0 (double penalty)))))

(defn avoid-strings
  "The candidate's NEGATIVE signals — the strings allowed to SUPPRESS it.

   CC-9a (ADR 0022, `invariant.OnlyValidatedClaimsEnforce`): when EL-2's
   enrichment stamped `::enforcing-avoid-when`, that vector IS the answer.
   The candidate is CLAIM-BACKED, and the stamp is the subset of its guards
   that reached `:validated` — an unproven claim stays in `:avoid-when` (the
   reranker still reads it) but is not here, so it cannot move the ranking.
   PRESENT-AND-EMPTY is meaningful: 'this target has claims and none of them
   has earned enforcement yet'.

   ABSENT means there is no claim set to gate on — a legacy wholesale-recorded
   body, or a candidate map built by hand — and the reading is unchanged from
   before CC-9a: the top-level :avoid-when vector unioned with any per-weakness
   :avoid-when guards. EL-2's enrichment already folds the per-weakness guards
   into the top-level vector, but we union defensively so the penalty reads
   every guard the body carries."
  [candidate]
  (if (contains? candidate :ai.obney.orc.ontology.core.domain-penalty/enforcing-avoid-when)
    (vec (distinct (:ai.obney.orc.ontology.core.domain-penalty/enforcing-avoid-when candidate)))
    (vec (distinct (concat (:avoid-when candidate)
                           (keep :avoid-when (:weaknesses candidate)))))))

(defn positive-strings
  "The candidate's POSITIVE signal (ADR 0026): every `:good-when` from the
   enriched strengths, and NOTHING else. MAX over these is cos-good — the
   use-case description the avoid-condition must beat for the penalty to fire.

   `:content` — the whole indexed description — used to be in here, and removing
   it is framed as RESTORING ADR 0016's intent rather than changing it: that ADR
   says the avoid-condition must beat 'the use-case description', and
   `:good-when` IS the use-case description; `:content` is the whole document.

   MEASURED CAUSE (P-B / P-C: real 17-behavior corpus, real JVM-native ColBERT).
   The avoid guards and the positive signal go into ONE rerank call, and
   `batch-relative-scores` divides every score in that call by THAT CALL'S max —
   so whichever side scores highest is pinned at exactly 1.0. A ~800-char
   consolidated summary that restates the behavior's own avoid-conditions in
   prose therefore CANCELLED ITS OWN GUARD: `cos-good` was `1.000000` in 153 of
   154 cells and the penalty fired 0 times. A ~1,700-char document was competing
   against ~99-char guards (n=44, mean 99.2) for the same normalizer.

   Dropping `:content` does three things at once: the key stops competing with
   its own guard; the two sides become length-matched (`:good-when` ~=
   `:avoid-when` ~= 99 chars); and any future retrieval-key work is decoupled
   from EL-5 entirely."
  [candidate]
  (vec (distinct (keep :good-when (:strengths candidate)))))

(defn legacy-positive-strings
  "The PRE-ADR-0026 positive signal: the indexed description (`:content`) PLUS
   every `:good-when`. Retained ONLY so the penalty can compute and report BOTH
   readings on every pass — ADR 0027 requires a gate to be able to report
   whether it is doing anything, and silence must stay distinguishable from
   absence.

   This is a SUPERSET of `positive-strings`, which is why the shadow is FREE:
   cos-good is a MAX over already-scored strings, so one rerank call over this
   set yields both variants with zero additional round-trips."
  [candidate]
  (vec (distinct (concat (when (:content candidate) [(:content candidate)])
                         (keep :good-when (:strengths candidate))))))

(def positive-signal-variants
  "The two readings of the positive signal, by name:

     :good-when          — ADR 0026 (`positive-strings`)
     :content+good-when  — pre-ADR-0026 (`legacy-positive-strings`)

   BOTH are computed on every pass; `:positive-signal` in the config selects
   which one is APPLIED to the fitness. The other is stamped as shadow."
  #{:good-when :content+good-when})

(defn positive-strings-for
  "The positive signal under one named variant."
  [variant candidate]
  (case variant
    :good-when (positive-strings candidate)
    (legacy-positive-strings candidate)))

(defn scored-strings
  "Every string ONE rerank/embed call must cover for a candidate: its avoid
   guards plus the UNION of both positive-signal readings. Because the legacy
   reading is a superset of the ADR-0026 one, this is EXACTLY the document set
   the pre-CC-16 code already sent — computing the shadow costs zero extra calls
   AND zero extra documents."
  [candidate]
  (vec (distinct (concat (avoid-strings candidate)
                         (legacy-positive-strings candidate)))))

(defn applied-positive-signal
  "Which positive-signal variant this config APPLIES to the fitness. An
   unrecognised value falls back to the shipped default and is LOGGED — a
   typo'd operator config must never silently change which signal bites."
  [config]
  (let [v (get config :positive-signal (:positive-signal default-penalty-config))]
    (if (positive-signal-variants v)
      v
      (do (u/log :ai.obney.orc.ontology.core.domain-penalty/unknown-positive-signal
                  :positive-signal v
                  :falling-back-to (:positive-signal default-penalty-config))
          (:positive-signal default-penalty-config)))))

(defn- dual-cosines
  "Compute {:cos-avoid :cos-good} under BOTH positive-signal readings from the
   SAME already-scored strings, and alias the APPLIED reading onto the canonical
   :cos-avoid / :cos-good keys so the scorer contract is unchanged for callers
   that only read those two.

   `variant->cosines` is (fn [variant] -> {:cos-avoid :cos-good})."
  [variant->cosines applied]
  (let [with-content (variant->cosines :content+good-when)
        sans-content (variant->cosines :good-when)
        app (if (= :good-when applied) sans-content with-content)]
    {:cos-avoid (:cos-avoid app)
     :cos-good  (:cos-good app)
     :cos-avoid-with-content (:cos-avoid with-content)
     :cos-good-with-content  (:cos-good with-content)
     :cos-avoid-sans-content (:cos-avoid sans-content)
     :cos-good-sans-content  (:cos-good sans-content)
     :positive-signal applied}))

(def domain-penalty-model-settings
  "The settings of the late-interaction model behind the domain penalty, the ones the retired
   colbert-service penalty rerank ran with: 464 query rows (the configured default of
   colbert-service's `default-maximum-query-tokens`) and documents kept WHOLE (no passage
   split, cut at the document length). A host passes them to
   `ai.obney.ontology.colbert/model` and puts the model in the context as
   `:domain-penalty-model`."
  {:maximum-query-tokens 464 :split? false})

(defn penalty-model-rerank
  "Rerank `documents` against `query` in memory through the context's `:domain-penalty-model`,
   a late-interaction model: the library's `score-texts` encodes the query once, the documents
   in one call, and scores each document by exact MaxSim over its passages. The result is what the
   retired colbert-service `rerank` returned: `[{:content doc :score s :rank i}]`, sorted by
   score descending (ties keep the documents' order), the top `k` (default all), `:rank`
   1-based. The collection carries `:query-truncation` as metadata: the encoding's
   `:maximum-query-tokens` (its query rows, the ceiling of every score) and, when the
   encoding reports one, the rest of its truncation report."
  [ctx {:keys [query documents k]}]
  (let [model (:domain-penalty-model ctx)
        k (or k (count documents))
        {:keys [scores truncation query-rows]} (li/score-texts model query (vec documents))]
    (with-meta
      (->> (map (fn [doc score] {:content doc :score score}) documents scores)
           (sort-by :score >)
           (take k)
           (map-indexed (fn [i result] (assoc result :rank (inc i))))
           vec)
      {:query-truncation (merge truncation {:maximum-query-tokens query-rows})})))

(defn- maxsim-ceiling
  "The MaxSim ceiling when no encoding identity exists: the penalty model's configured query
   rows."
  ^double []
  (double (:maximum-query-tokens domain-penalty-model-settings)))

(defn results-maxsim-ceiling
  "The MaxSim ceiling OF THE ENCODING THAT PRODUCED `results`: the `:maximum-query-tokens` of
   the collection's `:query-truncation` metadata, the row count of that very encoding. Falls
   back to the configured default (`domain-penalty-model-settings`) when the collection carries
   no report, and the fallback is logged, never silent. A double, as colbert-service's was."
  ^double [results]
  (if-let [limit (get-in (meta results) [:query-truncation :maximum-query-tokens])]
    (double limit)
    (let [fallback (maxsim-ceiling)]
      (u/log :ai.obney.orc.ontology.core.domain-penalty/maxsim-ceiling-from-process-default
             :reason :no-truncation-report-on-results
             :result-count (count results)
             :process-default-ceiling fallback)
      fallback)))

(defn normalize-colbert-score
  "Normalize a raw MaxSim score to the 0-1 range.
     :max-score - the ceiling (default: the penalty model's configured query rows; an explicit
                  nil also falls back to it, and the fallback is logged, because callers
                  holding an encoding identity pass that encoding's own ceiling via
                  `results-maxsim-ceiling`)
     :method    - :linear (default; clamp score/ceiling) or :sigmoid"
  [score & {:keys [max-score method] :or {method :linear}}]
  (let [max-score (double (or max-score
                              (let [fallback (maxsim-ceiling)]
                                (u/log :ai.obney.orc.ontology.core.domain-penalty/normalize-score-process-default-fallback
                                       :score (double score)
                                       :process-default-ceiling fallback)
                                fallback)))]
    (case method
      :linear
      (min 1.0 (max 0.0 (/ (double score) max-score)))

      :sigmoid
      (let [x (- (/ (double score) max-score) 0.5)]
        (/ 1.0 (+ 1.0 (Math/exp (* -10.0 x)))))

      (min 1.0 (max 0.0 (/ (double score) max-score))))))

(defn- resolve-colbert-fns
  "The scoring fns the :colbert backend needs, for a context. Returns
   {:rerank <var> :normalize <var> :ceiling <var>} when the context holds a
   `:domain-penalty-model`, nil otherwise. Resolving VARS (not fn values) preserves
   with-redefs semantics.

   CC-27: `:ceiling` is `results-maxsim-ceiling` — the ceiling of the encoding that produced a
   result collection, read off its truncation-report metadata. The :linear/:sigmoid scorer
   paths normalize against IT when `:colbert-norm {:max-score nil}` is configured."
  [ctx]
  (when (some? (:domain-penalty-model ctx))
    {:rerank #'penalty-model-rerank
     :normalize #'normalize-colbert-score
     :ceiling #'results-maxsim-ceiling}))

(def ^:dynamic *colbert-resolver*
  "The INJECTABLE resolver seam. A fn of the context returning
   {:rerank <ifn> :normalize <ifn> :ceiling <ifn>}, or nil when the context has no
   `:domain-penalty-model`. Tests bind this to (constantly nil) to simulate the model's absence,
   or to a fake-returning resolver to drive the present path deterministically."
  resolve-colbert-fns)

(defn- colbert-unavailable-ex
  "The precise, loud-at-the-source error for 'colbert explicitly requested but the context has
   no domain-penalty model'."
  []
  (ex-info
   (str "Domain-penalty scorer :colbert was requested, but the context has no "
        ":domain-penalty-model (a late-interaction model, such as the ColBERT companion's, "
        "that the host puts in the context). Either supply one, or configure "
        "{:scorer :embedding} (the embed+cosine backend) in :domain-penalty-config.")
   {:error :colbert-unavailable
    :missing-context-key :domain-penalty-model
    :requested-scorer :colbert
    :alternative {:scorer :embedding}}))

(defn- scorer-explicit?
  "Did the CALLER explicitly choose the scorer, vs inheriting the default?
   Drives the colbert-absent semantics: explicit :colbert => loud ex-info;
   default => graceful :embedding degradation with a warning.

   The public search path (ontology interface apply-rerank) MERGES
   default-penalty-config with the operator's ctx :domain-penalty-config
   BEFORE calling in, so the merged config ALWAYS carries :scorer — there the
   operator's PRE-merge map (still on ctx) is the honest explicitness signal.
   Direct callers may state it outright via a :scorer-explicit? entry in
   config, or implicitly by passing a config that names a :scorer and is not
   just the shipped default map (penalize-candidates' default 3-arity passes
   default-penalty-config itself, which stays the DEFAULT case)."
  [ctx config]
  (cond
    (contains? config :scorer-explicit?)
    (boolean (:scorer-explicit? config))

    (map? (:domain-penalty-config ctx))
    (contains? (:domain-penalty-config ctx) :scorer)

    :else
    (and (contains? config :scorer)
         (not= config default-penalty-config))))

(defn- colbert-backend-or-degrade
  "Availability gate for a :colbert backend selection. Semantics:
     resolvable                => (colbert-ctor) — EXACTLY today's behavior.
     absent + EXPLICIT config  => throw the precise colbert-unavailable ex-info.
     absent + DEFAULT config   => (embedding-ctor) — the existing :embedding
                                  backend — with a mulog warning naming the
                                  substitution (graceful degradation, matching
                                  every other ontology->colbert touchpoint)."
  [ctx config colbert-ctor embedding-ctor]
  (if (*colbert-resolver* ctx)
    (colbert-ctor)
    (if (scorer-explicit? ctx config)
      (throw (colbert-unavailable-ex))
      (do (u/log :ai.obney.orc.ontology.core.domain-penalty/colbert-unavailable-fallback
                  :requested-scorer :colbert
                  :selected-scorer :embedding
                  :reason "context has no :domain-penalty-model; default config degrades to the :embedding backend")
          (embedding-ctor)))))

;; --- Embedding ---

(defn- penalty-cosine
  "Cosine of two vectors by the library's; vectors that cannot be compared give 0.0."
  [a b]
  (or (ontology-lib/cosine-similarity a b) 0.0))

;; --- Domain penalty ---

(defn- penalty-embed-fn
  "The embed function of the :embedding backend: the host's embedder (one text per call; opts
   ignored, since the host's embedder is its own model) when the context has one, else the
   default path, embedding-embed-text."
  [ctx]
  (if-let [host (:domain-penalty-embedder ctx)]
    (fn ([s] (embed-one host s)) ([s _opts] (embed-one host s)))
    embedding-embed-text))

(defn- max-cos
  "MAX cosine of the task embedding against a collection of strings. Embeds each
   non-blank string via the embedding interface; returns 0.0 when there is
   nothing to compare (so a missing signal never fabricates a penalty — a
   candidate with no :avoid-when can't be penalized; a candidate with no
   positive signal has cos-good 0.0, the conservative side)."
  [embed-fn task-embedding strings]
  (let [vals (->> strings
                  (remove (fn [s] (or (nil? s) (str/blank? s))))
                  (keep (fn [s]
                          (when-let [e (embed-fn s)]
                            (penalty-cosine task-embedding e)))))]
    (if (seq vals) (apply max vals) 0.0)))

(defn embedding-scorer
  "The :embedding backend (original (b) path). embed+cosine, MAX over guards.
   The embedding MODEL is config-swappable via :embedding-model (nil => the
   embedding component default). Pure given embed-fn; embeds the task ONCE per
   candidate-batch by closing over a memo. Returns a scorer fn (candidate task).

   In production, embed-fn defaults to the real embedding interface; tests pass a
   deterministic fake embed-fn so no DJL model loads."
  ([config] (embedding-scorer config embedding-embed-text))
  ([{:keys [embedding-model] :as config} embed-fn]
   (let [embed (if embedding-model
                 (fn [s] (embed-fn s {:model-id embedding-model}))
                 embed-fn)
         task->emb (memoize embed)
         applied (applied-positive-signal config)]
     (fn [candidate task]
       (let [task-emb (task->emb task)]
         (if (nil? task-emb)
           {:cos-avoid 0.0 :cos-good 0.0}
           (let [cos-avoid (max-cos embed task-emb (avoid-strings candidate))]
             (dual-cosines
              (fn [variant]
                {:cos-avoid cos-avoid
                 :cos-good (max-cos embed task-emb (positive-strings-for variant candidate))})
              applied))))))))

(defn colbert-rerank-scores
  "Adapter helper (PURE given rerank-fn): given a rerank-fn that maps
   {:query :documents} -> [{:content :score}], the candidate's avoid + positive
   strings, and the task, run ONE rerank call over (concat avoid good) so every
   guard is scored against the SAME query on the SAME scale, split the results
   back BY CONTENT, take MAX over each group, and NORMALIZE each via norm-fn ->
   [0,1]. Returns {:cos-avoid :cos-good}.

   No guards on a side => that side's score is 0.0 (the conservative side: a
   candidate with no :avoid-when can't be penalized). Deterministic given
   rerank-fn, so tests stub rerank-fn and assert split+max+normalize without
   touching the bridge.

   ⚠ CC-27: norm-fn arrives here already CLOSED over its ceiling — this
   adapter cannot thread a per-encoding ceiling itself. Whoever constructs
   norm-fn owns that obligation: a fixed-ceiling norm-fn built from
   normalize-colbert-score must carry the PRODUCING call's ceiling
   (results-maxsim-ceiling), not the process default. The production scorers
   (colbert-scorer / batch-colbert-scorer) do this; only tests call this
   adapter directly today."
  [rerank-fn norm-fn avoid good task]
  (let [avoid (vec (remove (fn [s] (or (nil? s) (str/blank? s))) avoid))
        good  (vec (remove (fn [s] (or (nil? s) (str/blank? s))) good))
        docs  (vec (distinct (concat avoid good)))]
    (if (empty? docs)
      {:cos-avoid 0.0 :cos-good 0.0}
      (let [res (rerank-fn {:query task :documents docs})
            by-content (into {} (map (juxt :content :score)) res)
            max-norm (fn [strings]
                       (let [scores (keep by-content strings)]
                         (if (seq scores)
                           (norm-fn (apply max scores))
                           0.0)))]
        {:cos-avoid (max-norm avoid)
         :cos-good  (max-norm good)}))))

(defn batch-relative-scores
  "The :batch-relative normalization (JVM-ColBERT Slice 3): given one rerank
   call's content->RAW-score map, divide every score by the call's MAX raw
   score (the normalize-result-scores idiom) so each guard expresses affinity
   RELATIVE to the strongest guard in the call. This is what restores the
   contrastive margin on the answerai checkpoint, whose MASK-expansion floor
   (~30/32) makes fixed-ceiling normalization collapse all cosines together.

   Bounds: empty map => {} (nothing fabricated); non-positive max =>
   normalizer 1.0 (raw pass-through — an all-zero call can never fabricate a
   contrast, and division by zero is impossible); all-equal positive scores =>
   every score 1.0 (contrast 0)."
  [content->raw]
  (if (empty? content->raw)
    {}
    (let [mx (apply max (vals content->raw))
          normalizer (if (pos? mx) (double mx) 1.0)]
      (into {} (map (fn [[content score]]
                      [content (/ (double score) normalizer)]))
            content->raw))))

(defn- relative-cosines
  "ONE variant's :batch-relative cosines: normalize the candidate's own
   (avoid ++ good) sub-map by ITS max raw score, then MAX per side.

   CC-16: the variant's own guard set is what defines the normalizer, so
   dropping `:content` from the positive side ALSO drops it from the divisor —
   which is the whole point. When `:content` was the call's max (P-C:
   `:winner-of-normalizer :POSITIVE`), removing it moves cos-avoid to 1.0 and
   un-pins cos-good from 1.0. Both variants are still served from the SAME raw
   scores, because MaxSim is per-document independent: this is arithmetic on
   already-scored strings, not a second rerank call."
  [raw-score-map avoid good]
  (let [sub (into {}
                  (keep (fn [s] (when-some [v (raw-score-map s)] [s v])))
                  (distinct (concat avoid good)))
        rel (batch-relative-scores sub)
        max-over (fn [strings]
                   (let [vs (keep rel strings)]
                     (if (seq vs) (apply max vs) 0.0)))]
    {:cos-avoid (max-over avoid)
     :cos-good  (max-over good)}))

(defn- candidate-relative-cosines-fn
  "Per-candidate :batch-relative lookup: given a SHARED content->RAW-score map
   (from one physical rerank call — per-candidate or batched across candidates;
   raw MaxSim is per-doc independent, so sharing is results-neutral), return
     (fn [candidate] -> {:cos-avoid :cos-good <+ both variants>})
   where each candidate's guards are normalized by the MAX raw score among
   THAT CANDIDATE'S OWN guards (batch-relative-scores over its sub-map), then
   maxed per side. Scoping the normalizer to the candidate keeps the batched
   hot path IDENTICAL to the per-candidate scorer (no cross-candidate
   contamination of the contrast) and matches 'normalize by the call's max' —
   the call being the candidate's own avoid+good rerank. A side with no scored
   guards is 0.0 (the conservative side, never fabricated)."
  [raw-score-map config]
  (let [applied (applied-positive-signal config)]
    (fn [candidate]
      (let [avoid (avoid-strings candidate)]
        (dual-cosines
         (fn [variant] (relative-cosines raw-score-map avoid
                                         (positive-strings-for variant candidate)))
         applied)))))

(defn colbert-scorer
  "The :colbert backend (DEFAULT). In-memory MaxSim via colbert/rerank — NO
   index. Returns a scorer fn (candidate task). Closes over ctx + the
   normalization opts. rerank-fn / norm-fn default to the real colbert interface;
   tests inject stubs.

   NB: one rerank call PER CANDIDATE (its own guard set), each scoring all of
   that candidate's guards against the task in a single bridge round-trip.

   CC-27: on the explicit :linear/:sigmoid paths, a `:max-score nil` config
   means the ceiling of the ENCODING THAT PRODUCED THE SCORES — resolved
   per rerank call by `ceiling-fn` (the real backend wires CC-25's
   `results-maxsim-ceiling`, which reads `maximum_query_tokens` off the
   truncation report the encode call stamped on the result collection). It is
   NOT the process default: an encoding above the default would clamp every
   score to 1.0 (order destroyed — `invariant.BoundedNormalization`), below it
   the scale silently compresses. The process default is reached only when no
   encoding identity exists (no truncation report), and that fallback is LOUD
   (mulogged on the colbert side), never silent.

   The 2-arity resolves the colbert fns via *colbert-resolver* at construction
   time; it IS an explicit colbert request, so it throws the precise
   colbert-unavailable ex-info when the component is absent (make-scorer /
   make-batch-scorer own the default-config graceful degradation). The
   injected arities: the 5-arity takes `ceiling-fn` (results -> ceiling or
   nil); the 4-arity keeps its historical contract — no ceiling-fn, so a nil
   :max-score flows to norm-fn as-is, exactly as before CC-27 (injected
   norm-fn stubs own their ceiling semantics)."
  ([ctx config]
   (let [{:keys [rerank normalize ceiling]} (or (*colbert-resolver* ctx)
                                                (throw (colbert-unavailable-ex)))]
     (colbert-scorer ctx config
                     (fn [opts] (rerank ctx opts))
                     normalize
                     (or ceiling (fn [_results] nil)))))
  ([ctx config rerank-fn norm-fn]
   (colbert-scorer ctx config rerank-fn norm-fn (fn [_results] nil)))
  ([_ctx {:keys [colbert-norm] :as config} rerank-fn norm-fn ceiling-fn]
   (let [{:keys [max-score method]
          :or {max-score (:max-score (:colbert-norm default-penalty-config))
               method (:method (:colbert-norm default-penalty-config))}} colbert-norm
         applied (applied-positive-signal config)]
     (if (= :batch-relative method)
       (fn [candidate task]
         (let [docs (vec (remove (fn [s] (or (nil? s) (str/blank? s)))
                                 (scored-strings candidate)))]
           (if (empty? docs)
             {:cos-avoid 0.0 :cos-good 0.0}
             (let [res (rerank-fn {:query task :documents docs})
                   raw (into {} (map (juxt :content :score)) res)]
               ((candidate-relative-cosines-fn raw config) candidate)))))
       (fn [candidate task]
         (let [avoid (vec (remove (fn [s] (or (nil? s) (str/blank? s)))
                                  (avoid-strings candidate)))
               docs  (vec (remove (fn [s] (or (nil? s) (str/blank? s)))
                                  (scored-strings candidate)))]
           (if (empty? docs)
             {:cos-avoid 0.0 :cos-good 0.0}
             (let [res (rerank-fn {:query task :documents docs})
                   ceiling (if (some? max-score) max-score (ceiling-fn res))
                   norm (fn [score] (norm-fn score :max-score ceiling :method method))
                   by-content (into {} (map (juxt :content :score)) res)
                   max-norm (fn [strings]
                              (let [scores (keep by-content strings)]
                                (if (seq scores) (norm (apply max scores)) 0.0)))
                   cos-avoid (max-norm avoid)]
               (dual-cosines
                (fn [variant]
                  {:cos-avoid cos-avoid
                   :cos-good (max-norm (remove (fn [s] (or (nil? s) (str/blank? s)))
                                               (positive-strings-for variant candidate)))})
                applied)))))))))

(defn make-scorer
  "Select + construct the PER-CANDIDATE scorer from config (ADR 0016 amendment):
   :colbert (DEFAULT) or :embedding. Default real backend; tests bypass this and
   inject a fake scorer directly into score-candidate / penalize-candidates.

   NB: this is the N-call (one bridge round-trip per candidate) seam, retained for
   score-candidate's pure contract + the proto. The HOT PATH uses make-batch-scorer
   (EL-5.1 — one call for the whole batch)."
  [ctx {:keys [scorer] :or {scorer (:scorer default-penalty-config)} :as config}]
  (case scorer
    :embedding (embedding-scorer config (penalty-embed-fn ctx))
    :colbert   (colbert-backend-or-degrade ctx config
                                           #(colbert-scorer ctx config)
                                           #(embedding-scorer config (penalty-embed-fn ctx)))
    (do (u/log :ai.obney.orc.ontology.core.domain-penalty/unknown-scorer :scorer scorer :falling-back-to :colbert)
        (colbert-backend-or-degrade ctx config
                                    #(colbert-scorer ctx config)
                                    #(embedding-scorer config (penalty-embed-fn ctx))))))

(defn- distinct-guards
  "All DISTINCT non-blank guard strings across the candidate set, split into the
   :avoid and :good universes (deduped within each), and the combined distinct
   document set for ONE rerank/embed call.

   CC-16: the :good universe is the LEGACY (superset) reading, so ONE call still
   scores both positive-signal variants — the document set is byte-identical to
   the pre-CC-16 one and the shadow costs nothing."
  [candidates]
  (let [non-blank (fn [ss] (remove (fn [s] (or (nil? s) (str/blank? s))) ss))
        avoid (vec (distinct (non-blank (mapcat avoid-strings candidates))))
        good  (vec (distinct (non-blank (mapcat legacy-positive-strings candidates))))
        docs  (vec (distinct (concat avoid good)))]
    {:avoid avoid :good good :docs docs}))

(defn- candidate-cosines-fn
  "Given a content->normalized-score map (the SHARED scores from the single
   batched call), return a pure per-candidate lookup
     (fn [candidate] -> {:cos-avoid :cos-good <+ both variants>})
   that maxes each candidate's avoid-strings / positive strings over the map.
   A guard absent from the map (e.g. blank, never scored) contributes nothing; a
   side with no scored guards is 0.0 (never fabricated — the conservative side).

   Fixed-ceiling normalization is per-score, so the two positive-signal variants
   differ only in which strings the good-side MAX ranges over."
  [score-map config]
  (let [applied (applied-positive-signal config)
        max-over (fn [strings]
                   (let [vs (keep score-map strings)]
                     (if (seq vs) (apply max vs) 0.0)))]
    (fn [candidate]
      (let [cos-avoid (max-over (avoid-strings candidate))]
        (dual-cosines
         (fn [variant] {:cos-avoid cos-avoid
                        :cos-good (max-over (positive-strings-for variant candidate))})
         applied)))))

(defn batch-colbert-scorer
  "The :colbert BATCH backend (DEFAULT, EL-5.1). Returns a factory
     (fn [candidates task] -> (fn [candidate] {:cos-avoid :cos-good}))
   that makes EXACTLY ONE colbert/rerank call over the DISTINCT guard set across
   ALL candidates (one shared task query), normalizes each score, and serves every
   candidate from the shared map. rerank-fn / norm-fn default to the real colbert
   interface; tests inject a stubbed rerank-fn (with a call counter — the headline
   guardrail).

   RESULTS-NEUTRAL: MaxSim(query, doc) is per-doc independent of the other docs in
   the call, and all candidates share the same task query, so the shared map gives
   the IDENTICAL per-guard scores as the N-call colbert-scorer.

   CC-27: same per-encoding ceiling obligation as colbert-scorer — on the
   explicit :linear/:sigmoid paths a nil :max-score means the ceiling of the
   encoding that produced THIS batch call's scores (`ceiling-fn`, wired to
   CC-25's `results-maxsim-ceiling` by the real resolver), never the process
   default. The 4-arity keeps its historical injected-stub contract (no
   ceiling-fn => a nil :max-score flows to norm-fn as-is).

   The 2-arity resolves the colbert fns via *colbert-resolver* at construction
   time; it IS an explicit colbert request, so it throws the precise
   colbert-unavailable ex-info when the component is absent (make-scorer /
   make-batch-scorer own the default-config graceful degradation)."
  ([ctx config]
   (let [{:keys [rerank normalize ceiling]} (or (*colbert-resolver* ctx)
                                                (throw (colbert-unavailable-ex)))]
     (batch-colbert-scorer ctx config
                           (fn [opts] (rerank ctx opts))
                           normalize
                           (or ceiling (fn [_results] nil)))))
  ([ctx config rerank-fn norm-fn]
   (batch-colbert-scorer ctx config rerank-fn norm-fn (fn [_results] nil)))
  ([_ctx {:keys [colbert-norm] :as config} rerank-fn norm-fn ceiling-fn]
   (let [{:keys [max-score method]
          :or {max-score (:max-score (:colbert-norm default-penalty-config))
               method (:method (:colbert-norm default-penalty-config))}} colbert-norm]
     (fn [candidates task]
       (let [{:keys [docs]} (distinct-guards candidates)]
         (if (empty? docs)
           (fn [_candidate] {:cos-avoid 0.0 :cos-good 0.0})
           (let [res (rerank-fn {:query task :documents docs})]
             (if (= :batch-relative method)
               (candidate-relative-cosines-fn
                (into {} (map (juxt :content :score)) res)
                config)
               (let [ceiling (if (some? max-score) max-score (ceiling-fn res))
                     norm (fn [score] (norm-fn score :max-score ceiling :method method))
                     score-map (into {} (map (juxt :content (comp norm :score))) res)]
                 (candidate-cosines-fn score-map config))))))))))

(defn batch-embedding-scorer
  "The :embedding BATCH backend (EL-5.1). Returns a factory
     (fn [candidates task] -> (fn [candidate] {:cos-avoid :cos-good}))
   that embeds the task ONCE and the DISTINCT guard set ONCE (across ALL
   candidates), builds a content->cosine map, and serves every candidate from it.
   The embedding MODEL is config-swappable via :embedding-model. Pure given
   embed-fn; tests pass a deterministic fake embed-fn so no DJL model loads.

   Same RESULTS-NEUTRAL property as the N-call embedding-scorer: cosine(task,
   guard) is independent of the other guards, so the shared map matches."
  ([config] (batch-embedding-scorer config embedding-embed-text))
  ([{:keys [embedding-model] :as config} embed-fn]
   (let [embed (if embedding-model
                 (fn [s] (embed-fn s {:model-id embedding-model}))
                 embed-fn)]
     (fn [candidates task]
       (let [task-emb (embed task)]
         (if (nil? task-emb)
           (fn [_candidate] {:cos-avoid 0.0 :cos-good 0.0})
           (let [{:keys [docs]} (distinct-guards candidates)
                 score-map (into {}
                                 (keep (fn [s]
                                         (when-let [e (embed s)]
                                           [s (penalty-cosine task-emb e)])))
                                 docs)]
             (candidate-cosines-fn score-map config))))))))

(defn make-batch-scorer
  "Select + construct the BATCH scorer factory from config (EL-5.1): :colbert
   (DEFAULT) or :embedding. Returns (fn [candidates task] -> per-candidate-fn).
   Default real backend; tests bypass this and inject a fake batch factory (or use
   the deterministic stub rerank-fn / embed-fn). Mirrors make-scorer's selection."
  [ctx {:keys [scorer] :or {scorer (:scorer default-penalty-config)} :as config}]
  (case scorer
    :embedding (batch-embedding-scorer config (penalty-embed-fn ctx))
    :colbert   (colbert-backend-or-degrade ctx config
                                           #(batch-colbert-scorer ctx config)
                                           #(batch-embedding-scorer config (penalty-embed-fn ctx)))
    (do (u/log :ai.obney.orc.ontology.core.domain-penalty/unknown-scorer :scorer scorer :falling-back-to :colbert)
        (colbert-backend-or-degrade ctx config
                                    #(batch-colbert-scorer ctx config)
                                    #(batch-embedding-scorer config (penalty-embed-fn ctx))))))

(defn- variant-record
  "The {cos-avoid, cos-good, penalty} record for ONE shadowed positive-signal
   variant, or nil when the scorer did not report that variant. An INJECTED FAKE
   scorer returning only {:cos-avoid :cos-good} therefore stays valid — the
   shadow keys are simply absent, never fabricated."
  [cosines a-key g-key p-key config]
  (when (and (some? (get cosines a-key)) (some? (get cosines g-key)))
    (let [a (double (get cosines a-key))
          g (double (get cosines g-key))]
      {a-key a g-key g p-key (domain-penalty a g config)})))

(defn- contrast-record
  "Normalize a scorer's return into the full contrast+penalty record: the
   APPLIED :cos-avoid / :cos-good / :penalty, plus whichever positive-signal
   variants the scorer reported (CC-16 shadow mode, ADR 0027)."
  [cosines config]
  (let [cos-avoid (double (or (:cos-avoid cosines) 0.0))
        cos-good  (double (or (:cos-good cosines) 0.0))]
    (merge {:cos-avoid cos-avoid
            :cos-good cos-good
            :penalty (domain-penalty cos-avoid cos-good config)}
           (when-let [ps (:positive-signal cosines)] {:positive-signal ps})
           (variant-record cosines :cos-avoid-with-content :cos-good-with-content
                           :domain-penalty-with-content config)
           (variant-record cosines :cos-avoid-sans-content :cos-good-sans-content
                           :domain-penalty-sans-content config))))

(defn- z-contrast-records
  "CC-20 :z-score stamping for a WHOLE PASS: every key-pair's penalties are
   judged against that pair's contrast population across the pass. The applied
   pair's population is all candidates (missing cosines read 0.0, exactly as
   contrast-record always did); a shadow variant's population is the
   candidates that reported that variant (absent stays absent — never
   fabricated). When every candidate reports both variants — every production
   backend does — the applied record's penalty is identical to its aliased
   variant's, because they are the same contrasts against the same population."
  [cosines-seq gate cap]
  (let [applied-contrast (fn [cos] (- (double (or (:cos-avoid cos) 0.0))
                                      (double (or (:cos-good cos) 0.0))))
        applied-pop (contrast-population (map applied-contrast cosines-seq))
        pair-pop (fn [a-key g-key]
                   (contrast-population
                    (keep (fn [cos]
                            (when (and (some? (get cos a-key)) (some? (get cos g-key)))
                              (- (double (get cos a-key)) (double (get cos g-key)))))
                          cosines-seq)))
        with-pop (pair-pop :cos-avoid-with-content :cos-good-with-content)
        sans-pop (pair-pop :cos-avoid-sans-content :cos-good-sans-content)
        vrec (fn [cos a-key g-key p-key pop]
               (when (and (some? (get cos a-key)) (some? (get cos g-key)))
                 (let [a (double (get cos a-key))
                       g (double (get cos g-key))]
                   {a-key a
                    g-key g
                    p-key (z-gate-penalty (- a g) pop gate cap)})))]
    (mapv (fn [cos]
            (merge {:cos-avoid (double (or (:cos-avoid cos) 0.0))
                    :cos-good  (double (or (:cos-good cos) 0.0))
                    :penalty (z-gate-penalty (applied-contrast cos) applied-pop gate cap)}
                   (when-let [ps (:positive-signal cos)] {:positive-signal ps})
                   (vrec cos :cos-avoid-with-content :cos-good-with-content
                         :domain-penalty-with-content with-pop)
                   (vrec cos :cos-avoid-sans-content :cos-good-sans-content
                         :domain-penalty-sans-content sans-pop)))
          cosines-seq)))

(defn- contrast-records
  "The contrast+penalty records for EVERY cosines map in one pass, gate-form
   aware (CC-20): :absolute => the pre-CC-20 per-cell arithmetic, byte for
   byte; :z-score (the default) => population-relative via z-contrast-records."
  [cosines-seq config]
  (let [g (gate-config config)]
    (if (= :absolute (:form g))
      (mapv #(contrast-record % config) cosines-seq)
      (z-contrast-records cosines-seq g
                          (double (get config :penalty-cap
                                       (:penalty-cap default-penalty-config)))))))

(defn- stamp-all
  "Stamp every candidate with its contrast record + :domain-penalty and its
   penalized :fitness-score (the fitness is penalized by the APPLIED variant
   ONLY; the shadow is observability, never behaviour)."
  [candidates cosines-seq config]
  (mapv (fn [c record]
          (let [penalty (:penalty record)]
            (-> c
                (merge (dissoc record :penalty))
                (assoc :domain-penalty penalty)
                (assoc :fitness-score (apply-penalty (:fitness-score c) penalty)))))
        candidates
        (contrast-records cosines-seq config)))

(defn- scorer-cosines
  "Call the injected per-candidate scorer, FAILING OPEN to {0,0} on any throw."
  [candidate task scorer]
  (try
    (scorer candidate task)
    (catch Throwable t
      (u/log :ai.obney.orc.ontology.core.domain-penalty/scorer-failed
              :document-id (:document-id candidate)
              :error (.getMessage t))
      {:cos-avoid 0.0 :cos-good 0.0})))

(defn score-candidate
  "Compute {:cos-avoid :cos-good :penalty} for one enriched candidate against the
   task, using the injected SCORER. The scorer ((scorer candidate task) ->
   {:cos-avoid :cos-good}) is the seam: :colbert / :embedding in production, a
   deterministic fake in tests. Pure given the scorer + config.

   CC-16: when the scorer also reports the two positive-signal variants (every
   production backend does), the record additionally carries
   :cos-avoid/:cos-good/:domain-penalty -with-content and -sans-content. Those
   keys are ADDITIVE — a fake scorer that returns only the two canonical keys is
   still a valid scorer and simply produces no shadow.

   FAIL OPEN: if the scorer throws (e.g. the ColBERT bridge is unavailable), the
   candidate scores {0,0} -> penalty 0 (the LLM ordering is left untouched, never
   a FABRICATED penalty). The penalty layer is BEST-EFFORT/additive — a scoring
   outage must degrade retrieval gracefully, exactly like the reranker's own
   try/catch fallback, not crash it.

   CC-20: under the default :z-score gate a SINGLE candidate is a population
   of one, so this fn's penalties are 0 by construction (no population, no z)
   — the pass-level penalize-candidates is where the shipped gate bites. An
   explicit-:margin config keeps the pre-CC-20 per-cell behavior exactly."
  [candidate task scorer config]
  (first (contrast-records [(scorer-cosines candidate task scorer)] config)))

(defn- percentile
  "Nearest-rank percentile over an already-sorted vector."
  [sorted p]
  (let [n (count sorted)]
    (nth sorted (min (dec n) (max 0 (int (Math/ceil (- (* (/ p 100.0) n) 1))))))))

(defn- distribution
  "min / p25 / p50 / p75 / p95 / max / mean over a collection of numbers, or nil
   when there is nothing to describe (never a fabricated zero)."
  [xs]
  (when (seq xs)
    (let [v (vec (sort (map double xs)))]
      {:n (count v)
       :min (first v)
       :p25 (percentile v 25)
       :p50 (percentile v 50)
       :p75 (percentile v 75)
       :p95 (percentile v 95)
       :max (peek v)
       :mean (/ (reduce + v) (double (count v)))})))

(defn- variant-summary
  "One positive-signal variant's report over a stamped candidate set."
  [stamped a-key g-key p-key]
  (let [rows (keep (fn [c]
                     (when (and (some? (get c a-key)) (some? (get c g-key)))
                       {:contrast (- (double (get c a-key)) (double (get c g-key)))
                        :penalty (double (or (get c p-key) 0.0))}))
                   stamped)]
    (when (seq rows)
      (let [fired (count (filter #(pos? (:penalty %)) rows))]
        {:n (count rows)
         :fired fired
         :fired-rate (/ (double fired) (count rows))
         :contrast (distribution (map :contrast rows))
         :penalty (distribution (map :penalty rows))}))))

(defn penalty-pass-report
  "ADR 0027: what the domain penalty DID on this pass — its firing rate and the
   contrast distribution it saw, per positive-signal variant, alongside the knobs
   it judged against. PURE: takes the stamped candidates, returns the report.

   `:variants` is keyed by `positive-signal-variants`; a variant the scorer did
   not report is ABSENT rather than zero, so 'the shadow was not computed' can
   never be read as 'the shadow never fired'."
  [stamped config]
  (let [g (gate-config config)
        base {:candidate-count (count stamped)
              :applied-positive-signal (applied-positive-signal config)
              :gate-form (:form g)
              :penalty-cap (double (get config :penalty-cap (:penalty-cap default-penalty-config)))
              :variants (into {}
                              (remove (comp nil? val))
                              {:content+good-when
                               (variant-summary stamped :cos-avoid-with-content
                                                :cos-good-with-content :domain-penalty-with-content)
                               :good-when
                               (variant-summary stamped :cos-avoid-sans-content
                                                :cos-good-sans-content :domain-penalty-sans-content)})}]
    (if (= :absolute (:form g))
      (assoc base
             :margin (:margin g)
             :penalty-scale (:penalty-scale g))
      (assoc base
             :z-threshold (double (:z-threshold g))
             :z-scale (double (:z-scale g))
             :min-population (long (:min-population g))
             :population (contrast-population
                          (map (fn [c] (- (double (or (:cos-avoid c) 0.0))
                                          (double (or (:cos-good c) 0.0))))
                               stamped))))))

(defn- log-penalty-pass!
  "Emit the ADR-0027 pass report. The headline firing counts are FLAT so they
   are greppable in a log line without parsing the nested distributions."
  [stamped config]
  (let [report (penalty-pass-report stamped config)]
    (u/log :ai.obney.orc.ontology.core.domain-penalty/domain-penalty-pass
            :candidate-count (:candidate-count report)
            :applied-positive-signal (:applied-positive-signal report)
            :gate-form (:gate-form report)
            :fired-with-content (get-in report [:variants :content+good-when :fired])
            :fired-sans-content (get-in report [:variants :good-when :fired])
            :report report)))

(defn penalize-candidates
  "EL-5 penalty PASS (EL-5.1: ONE bridge call for the whole batch, not N): given
   enriched candidates (each carrying :fitness-score + :avoid-when/:content/
   :strengths from EL-2) and the task string, compute the contrastive domain
   penalty per candidate, multiply it into :fitness-score, stamp :domain-penalty +
   :cos-avoid + :cos-good for observability, and RE-SORT by the new fitness
   (descending). Candidates without a usable fitness (:colbert-fallback, nil) keep
   nil fitness and sort last. Output map shape is otherwise unchanged (the contract
   {:document-id :reasoning :fitness-score} is preserved; the extra keys are
   additive observability).

   EL-5.1 SCORING: the SELECTED backend's BATCH scorer factory (make-batch-scorer)
   is invoked ONCE per pass — it makes EXACTLY ONE colbert/rerank (or one
   embed-task + one embed-distinct-guards) call over the DISTINCT guard set across
   ALL candidates and returns a pure per-candidate lookup. This is RESULTS-NEUTRAL
   vs the old per-candidate (N-call) path (per-doc MaxSim/cosine is set-independent
   under the shared task query) and collapses M bridge round-trips into 1.

   FAIL OPEN: if the single batched call throws (e.g. the ColBERT bridge is
   unavailable), EVERY candidate scores {0,0} -> penalty 0, the LLM ordering is
   left UNTOUCHED (never a fabricated penalty), matching the reranker's own
   try/catch fallback.

   Pure given the backend — the 5-arity injects a PER-CANDIDATE scorer
   ((scorer candidate task) -> {:cos-avoid :cos-good}) for full determinism (no
   ColBERT/LLM/DJL); used by the unit re-sort/fail-open tests + the proto. The
   4-arity is the production hot path (batch)."
  ([ctx candidates task]
   (penalize-candidates ctx candidates task default-penalty-config))
  ([ctx candidates task config]
   (let [per-candidate-cosines
         (try
           (let [batch-factory (make-batch-scorer ctx config)
                 lookup (batch-factory candidates task)]
             (mapv (fn [c] (or (lookup c) {:cos-avoid 0.0 :cos-good 0.0})) candidates))
           (catch Throwable t
             (u/log :ai.obney.orc.ontology.core.domain-penalty/batch-scorer-failed :error (.getMessage t)
                     :candidate-count (count candidates))
             (mapv (constantly {:cos-avoid 0.0 :cos-good 0.0}) candidates)))
         stamped (stamp-all candidates per-candidate-cosines config)]
     (log-penalty-pass! stamped config)
     (vec (sort-by (fn [c] (or (:fitness-score c) -1.0)) > stamped))))
  ([_ctx candidates task config scorer]
   (let [cosines (mapv (fn [c] (scorer-cosines c task scorer)) candidates)
         stamped (stamp-all candidates cosines config)]
     (log-penalty-pass! stamped config)
     (vec (sort-by (fn [c] (or (:fitness-score c) -1.0)) > stamped)))))

;; --- Seeds ---

(defn read-seeds
  "Slurp a seed resource from the classpath, parse as EDN, return the vector
   of seed maps. Throws if the resource is missing — that's a build-time
   error, not a runtime fallback."
  [resource-path]
  (if-let [r (io/resource resource-path)]
    (edn/read-string (slurp r))
    (throw (ex-info (str "Seed resource not found on classpath: " resource-path)
                    {:resource resource-path}))))

(defn baseline-seeds
  "Pure-data query: return the loaded seed catalog as a map of
   {:node-types <vec> :tree-classes <vec> :behavioral-subtrees <vec>}.

   Useful for consumers that want to inspect the corpus without dispatching
   commands (e.g., tests that walk seed bodies for invariants, or tooling
   that diffs the corpus against an app-specific extension)."
  []
  {:node-types (read-seeds "seeds/node-types.edn")
   :tree-classes (read-seeds "seeds/tree-classes.edn")
   :behavioral-subtrees (read-seeds "seeds/behavioral-subtrees.edn")
   :behavioral-subtree-children (read-seeds "seeds/behavioral-subtree-children.edn")})

;; --- Embedding ---

;; --- Classifier ---

;; --- Evidence projection ---

(defn- namespaced-key?
  "The discriminator the emitter uses: blackboard keys are always SIMPLE
   keywords (see `declare-key`); the engine's map-each correlation keys are
   namespaced. So namespaced => correlation metadata that must survive;
   simple => a read value that is durable elsewhere and becomes shape here."
  [k]
  (and (keyword? k) (some? (namespace k))))

(defn- retain
  "assoc that never overwrites. An observation emitted AFTER the producer-side
   fix already carries `:read-keys`/`:input-profile`/`:write-keys`/
   `:write-profile` computed at the source; the source's own account wins over
   anything derived here."
  [m k v]
  (if (contains? m k) m (assoc m k v)))

(defn- usage-by-node-entries
  "A recorded run's per-node usage is a map keyed by node PATHS (vectors of
   segments), which the model call's lossless input identity cannot carry as
   keys. The same information as a vector of {:node path :usage usage} entries,
   in a stable order. A value already a vector, or no map, is returned as is."
  [by-node]
  (if (map? by-node)
    (into [] (map (fn [[path usage]] {:node path :usage usage}))
          (sort-by (comp pr-str key) by-node))
    by-node))

(defn project-observation
  "Reduce one observation's value payloads to shape, keeping every field the
   evidence identity depends on.

   `:inputs` keeps only its namespaced (execution-context) keys; the read
   VALUES become `:read-keys` + `:input-profile`. `:writes` becomes
   `:write-keys` + `:write-profile`. A recorded `:raw-response` becomes its
   size, `:raw-response-chars` (LD-2: facts carry no values; a chosen run
   carries the response whole). Everything else — including the
   `[sheet-id tick-id]` occurrence pair CC-4's guard and CC-7's support counts
   resolve against — is passed through untouched.

   `:total-usage :by-node` (a map keyed by node paths) becomes a vector of
   `{:node path :usage usage}` entries: the usage is kept, in a form the model
   call can carry. The recorded event is unchanged.

   Pure, total, and idempotent: a non-map, or an observation with no value
   payload (every `:tree-class` observation, for instance), comes back
   unchanged."
  [observation]
  (if-not (map? observation)
    observation
    (let [inputs (when (map? (:inputs observation)) (:inputs observation))
          writes (when (map? (:writes observation)) (:writes observation))
          exec-context (into {} (filter (fn [[k _]] (namespaced-key? k))) inputs)
          read-values (into {} (remove (fn [[k _]] (namespaced-key? k))) inputs)]
      (cond-> observation
        (map? (get-in observation [:total-usage :by-node]))
        (update-in [:total-usage :by-node] usage-by-node-entries)
        (some? inputs)     (dissoc :inputs)
        (seq exec-context) (assoc :inputs exec-context)
        (seq read-values)  (-> (retain :read-keys (vec (keys read-values)))
                               (retain :input-profile (orc/profile-values read-values)))
        (some? writes)     (dissoc :writes)
        (seq writes)       (-> (retain :write-keys (vec (keys writes)))
                               (retain :write-profile (orc/profile-values writes)))
        (string? (:raw-response observation))
        (-> (assoc :raw-response-chars (count (:raw-response observation)))
            (dissoc :raw-response))))))

;; --- Consolidator ---

(def ^:private evidence-prompt-overhead-chars
  "CC-21 §1: the measured non-window share of the rendered reflection prompt
   (instruction + claim-set scaffolding). prompt chars ~ window EDN chars +
   THIS, within `evidence-predictor-envelope` on all 10 provider anchors."
  9000)

(def ^:private evidence-predictor-envelope
  "CC-21 §1: the banked relative error of the overhead predictor —
   |measured − predicted| / predicted ≤ 1.6% across all 10 anchors (the
   E-w20 anchor sits at 1.5995%, so the denominator is the PREDICTION;
   dividing by the measurement instead puts E-w20 at 1.6255% and falsifies
   the banked '±1.6%, all 10')."
  0.016)

(def ^:private banked-claim-reflection-instruction-chars
  "The length of the generic claim reflection instruction (`claim-reflection-instruction-for`,
   kind nil) at the time the CC-21 envelope was banked against production prompts. Pinned
   EXACTLY by test: any edit to an instruction changes the +9,000-char overhead, so the
   envelope must be re-measured and this constant re-banked, never silently absorbed."
  3920)

(def ^:private evidence-density-chars-per-token
  "CC-21's banked per-target-type density constants (chars of rendered prompt
   per provider token). Each measured entry is the FLOOR (2 decimals, rounded
   DOWN) of the minimum provider-measured density for that type, so predicted
   tokens are never underestimated by the constant:

     :node-type     1.99 — the E anchor (:repl-researcher), 1,145,212 chars /
                    574,914 provider tokens. The densest payload measured.
     :node-instance 3.17 — the A/B/C anchors (3.175–3.970); the floor is
                    A-w500. CAVEAT, stated not hidden: a :node-instance of a
                    dense node-type (the repl-researcher twin carries the
                    byte-identical 178-event payload as E) tokenises at ~2.0,
                    which this constant under-predicts by ~1.6x. Post-CC-21b
                    projection that window is ~134 KB — bounded far below
                    both provider ceilings — and the exclusion events (PR-2)
                    make any resulting truncation observable.
     :tree-class    3.47 — NO provider anchor exists; this is CC-21 §3's
                    fitted estimate for the join-path window (1,183,844 B →
                    340,207 est tokens, p_cls model, ≤10.8% residual).
                    Weaker provenance than the anchors, flagged as such.
     :tree-fingerprint 1.99 — unmeasurable today (CC-21 adjacent defect B:
                    0 events carry the target), so the global measured floor.
     :workflow      1.99 — a tree summary's window is facts and chosen runs of
                    mixed nodes, with no provider anchor of its own, so the
                    global measured floor; LD-3's measurements compare it with
                    the rendered prompt.

   Recovering headroom for an under-predicted type requires NEW anchors,
   not a bigger constant."
  {:node-type        1.99
   :node-instance    3.17
   :tree-fingerprint 1.99
   :tree-class       3.47
   :workflow         1.99})

(def ^:private evidence-density-fallback-chars-per-token
  "For a target-type outside the table: the global measured floor (the E
   anchor), the conservative direction — more predicted tokens, never fewer."
  1.99)

(defn select-evidence-window
  "PURE selection of the reflection's evidence window (spec invariant
   BoundedReflectionEvidence, ADR 0030).

   `events` is the target's observation window in event-store order (most
   recent LAST — the order `gather-recent-events` produces). The selection
   walks NEWEST-first and keeps the longest contiguous newest suffix whose
   PREDICTED prompt tokens fit `budget-tokens`, where

     predicted chars  = overhead-chars + window EDN chars
                        (window EDN chars = (count (pr-str selected-vector)),
                         accounted incrementally: Σ per-event pr-str chars
                         + n separators/brackets + 1)
     predicted tokens = ⌈predicted chars / chars-per-token⌉

   — CC-21's banked predictor, per-type density supplied by the caller via
   `evidence-density-constants`. The walk stops at the FIRST event that
   overflows (a contiguous suffix, so recency order is never violated by
   skipping a large event to admit an older small one), which also makes the
   split deterministic: a pure function of (events, constants, budget).

   Returns {:selected :excluded :predicted-prompt-chars
   :predicted-prompt-tokens} — both vectors chronological (oldest first);
   `:excluded` is the oldest prefix squeezed out by the budget. PR-2 makes
   every excluded event OBSERVABLE as a durable exclusion event; this slice
   returns them and logs, and MUST NOT emit.

   Degenerate case, deliberate: a budget too small for even the newest event
   (or the bare overhead) selects NOTHING — the empty window then walks into
   CC-4's evidence guard exactly as an empty gather does today, and the
   exclusions carry the why."
  [events {:keys [chars-per-token overhead-chars]} budget-tokens]
  (let [predict-tokens (fn [chars]
                         (long (Math/ceil (/ (double chars)
                                             (double chars-per-token)))))
        window-chars (fn [sum-chars n]
                       (if (zero? n) 2 (+ sum-chars n 1)))
        result (fn [selected excluded sum-chars n]
                 (let [chars (+ overhead-chars (window-chars sum-chars n))]
                   {:selected (vec selected)
                    :excluded excluded
                    :predicted-prompt-chars chars
                    :predicted-prompt-tokens (predict-tokens chars)}))]
    (loop [remaining (reverse events)
           selected ()
           sum-chars 0
           n 0]
      (if-let [ev (first remaining)]
        (let [sum' (+ sum-chars (count (pr-str ev)))
              n' (inc n)]
          (if (<= (predict-tokens (+ overhead-chars (window-chars sum' n')))
                  budget-tokens)
            (recur (rest remaining) (cons ev selected) sum' n')
            (result selected (vec (reverse remaining)) sum-chars n)))
        (result selected [] sum-chars n)))))

(defn walk-evidence-window
  "PURE, LAZY counterpart of `select-evidence-window` for a window whose runs are
   costly to read. `facts-newest-first` is a (lazy) sequence, newest first; it is
   consumed only as far as the first fact that does not fit, which is the last
   one realised. Same arithmetic, so the same newest suffix is selected.
   Returns {:selected (oldest first) :overflow (the first fact that did not fit,
   or nil) :predicted-prompt-chars :predicted-prompt-tokens}."
  [facts-newest-first {:keys [chars-per-token overhead-chars]} budget-tokens]
  (let [predict-tokens (fn [chars] (long (Math/ceil (/ (double chars) (double chars-per-token)))))
        window-chars (fn [sum-chars n] (if (zero? n) 2 (+ sum-chars n 1)))
        result (fn [selected overflow sum-chars n]
                 (let [chars (+ overhead-chars (window-chars sum-chars n))]
                   {:selected (vec selected)
                    :overflow overflow
                    :predicted-prompt-chars chars
                    :predicted-prompt-tokens (predict-tokens chars)}))]
    (loop [remaining facts-newest-first
           selected ()
           sum-chars 0
           n 0]
      (if-let [fact (first remaining)]
        (let [sum' (+ sum-chars (count (pr-str fact)))
              n' (inc n)]
          (if (<= (predict-tokens (+ overhead-chars (window-chars sum' n'))) budget-tokens)
            (recur (rest remaining) (cons fact selected) sum' n')
            (result selected fact sum-chars n)))
        (result selected nil sum-chars n)))))

(def ^:private recent-event-schema
  [:map
   [:event/type {:optional true} :keyword]
   [:status {:optional true} :keyword]
   [:confidence {:optional true} :double]])

(def ^:private learning-node-schema
  "One node of a chosen run on the wire: the facts, and — unless the run was
   narrowed past this node — its recorded inputs and outputs, whole."
  [:map
   [:node-id {:optional true} [:maybe :uuid]]
   [:node-type {:optional true} :keyword]
   [:status {:optional true} [:maybe :keyword]]
   [:duration-ms {:optional true} [:maybe :int]]
   [:error {:optional true} [:maybe :string]]
   [:read-keys {:optional true} [:vector :keyword]]
   [:write-keys {:optional true} [:vector :keyword]]
   [:inputs {:optional true} [:map-of :keyword schemas/evidence-value]]
   [:outputs {:optional true} [:map-of :keyword schemas/evidence-value]]])

(def learning-run-schema
  "One chosen run on the wire (a reflection input). A run whose recorded values
   do not fit it is left out whole and recorded, never reshaped."
  [:map
   [:class [:enum :failed :lowest-scored :highest-scored :recent]]
   [:run [:map
          [:sheet-id {:optional true} [:maybe :uuid]]
          [:tick-id {:optional true} [:maybe :uuid]]
          [:node-id {:optional true} [:maybe :uuid]]]]
   [:status {:optional true} [:maybe :keyword]]
   [:score {:optional true} [:or :int :double]]
   [:duration-ms {:optional true} [:maybe :int]]
   [:judge-scores {:optional true}
    [:vector [:map
              [:judge-name {:optional true} :string]
              [:score {:optional true} [:or :int :double]]
              [:feedback {:optional true} [:maybe :string]]]]]
   [:judged-node-ids {:optional true} [:vector :uuid]]
   [:narrowed? {:optional true} :boolean]
   [:nodes [:vector learning-node-schema]]])

(def ^:private aggregate-metrics-schema
  [:map
   [:success-count {:optional true} :int]
   [:failure-count {:optional true} :int]
   [:total-count {:optional true} :int]
   [:success-rate {:optional true} :double]])

(def ^:private history-delta-schema
  [:map
   [:recent-success-rate :double]
   [:historical-success-rate :double]
   [:delta :double]])

(def ^:private target-identity-schema
  [:or :keyword [:tuple :uuid :uuid] :uuid :string])

(def ^:private reflection-max-retries
  "The executor-level retry budget BOTH reflection workflows configure
   (see the :options on their :llm nodes). Named because CC-28's failure
   accounting derives the terminal attempt count from it: the executor's
   exception path only escapes after exhausting exactly this budget, so
   a terminal exception-class failure consumed (inc reflection-max-retries)
   provider attempts."
  3)

(defn classify-reflection-failure
  "CC-28 (FailureIsVisible) — map a terminal non-:success exec-result from
   a reflection workflow to {:reason <closed-class> :attempts <count>}.

   PURE, and public for test access. The reason classes are the CLOSED set
   `ontology-schemas/consolidation-failure-reason`; the matching here is a
   heuristic over the executor's terminal shapes, but what it PRODUCES is
   always one of five of the six contract classes in `consolidation-failure-reason`
   (the sixth, :invalid-setting, is recorded by `consolidate!` before any
   reflection call, so it is never produced here):

     :timeout           — the exec-result's own :status. The executor does
       not surface which attempt the deadline died on, so :attempts is the
       certain floor of 1.
     :unparseable       — the executor's nil-extraction terminal, matched
       on its verbatim error prefix (\"LLM output unparseable for keys\",
       executor.clj). The provider ANSWERED — one terminal attempt's output
       could not be extracted — so :attempts is the floor of 1.
     :provider-rejected — the provider refused the call outright: token/
       context-length caps, invalid-request shapes. When the terminal carries
       transport evidence (`:provider-evidence :transport`) that
       `orc/temporary-transport?` does not call temporary (an invalid
       request, failed authentication or permission, an unknown model or
       endpoint, an exhausted quota, a content filter), the executor did not
       retry it, so :attempts is 1; the type and HTTP status decide, never the
       message text. A refusal recognised only by its message (a terminal
       without transport evidence) keeps the full budget:
       (inc reflection-max-retries).
     :retries-exhausted — every other EVIDENCED exception-terminal failure:
       the provider kept erroring until the retry budget ran out. Still the
       fallback for an unrecognized but evidenced terminal (an unknown error
       string, an unknown structured kind) — 'died for a reason we could not
       classify' is still 'died', and the closed set means an unknown shape
       maps to the honest superclass rather than minting a new one. It is NO
       LONGER the fallback for an evidence-LESS terminal; that is
       :caller-interrupted. Attempts: (inc reflection-max-retries), because
       reaching this class now REQUIRES evidence the exception path ran.
     :caller-interrupted — the terminal carries no error message, no
       structured :failure-kind and no deadline status: nothing whatsoever
       says a provider attempt was consumed, because the caller killed the
       call before the provider could answer. :attempts is the certain floor
       of 1 — see SIO-4/SIO-4b below.

   SIO-4 (attempt-count honesty). The full budget is a claim about how
   many provider attempts were consumed, and CC-28 stamped it on EVERY
   unrecognized terminal — including terminals carrying no :error, no
   :failure-kind and no deadline status, where nothing whatsoever says the
   executor's retry loop ran. Measured over the durable store: 12 of 43
   real failure records were exactly that shape, each stamped with 4
   consumed attempts on zero evidence. Their terminal is IDENTIFIED, not
   unknown: the harness JVM was stopped mid-consolidation, grain's
   stop-tenant-poller called ExecutorService.shutdownNow, and the
   interrupt made runtime/execute's blocking `deref` throw
   java.lang.InterruptedException — whose .getMessage is nil — which
   `execute-reflection`'s (catch Exception e) turns into
   {:status :failure :error nil}. The executor never returned; zero
   attempts are attributable to a retry budget. So an evidence-free
   terminal reports the CERTAIN FLOOR of 1, the same doctrine :timeout and
   the legacy :unparseable shape already use.

   SIO-4b (reason-class honesty). SIO-4 fixed the COUNT and deliberately
   left the CLASS alone, so the durable store went on saying 'retries
   exhausted' about events where nothing was retried — a false fact in the
   source of truth, and leaning on :attempts 1 to imply 'interrupted' is
   the implicit-meaning trap CC-24 spent a slice removing. The tended spec
   (contract ClaimConsolidation) now names caller interruption as a third
   fact alongside 'produced no trustworthy knowledge' and 'never answered',
   and AttemptCountIsEvidenced states that 'the reason class must carry the
   distinction rather than leaving it implied by an attempt count of 1'. So
   the evidence-free terminal — the one the forensic IDENTIFIED above —
   yields :caller-interrupted with the same floor of 1. The set stays
   CLOSED at five; this mints exactly one named class for a shape we
   measured, and moves no neighbour: a terminal carrying a message, a
   structured kind, or a deadline status classifies exactly as before."
  [{:keys [status error failure-kind provider-evidence]}]
  (let [error-str (some-> error str)
        transport (:transport provider-evidence)
        permanent-refusal? (and (seq transport) (not (orc/temporary-transport? transport)))
        no-evidence? (and (str/blank? error-str) (nil? failure-kind))
        full (inc reflection-max-retries)
        context-rejection? (and error-str
                                (re-find #"(?i)too long|too large|context.{0,8}length|maximum context|token limit|exceeds?.{0,24}(maximum|limit)|invalid_request"
                                         error-str))]
    (cond
      (= :timeout status)
      {:reason :timeout :attempts 1}

      permanent-refusal?
      {:reason :provider-rejected :attempts 1}

      failure-kind
      (case failure-kind
        (:tool-call-parsing-failed
         :missing-forced-tool-call
         :reply-truncated
         :schema-validation-failed) {:reason :unparseable :attempts full}
        :empty-provider-response    {:reason :provider-rejected :attempts full}
        :transport-failure          (if context-rejection?
                                      {:reason :provider-rejected :attempts full}
                                      {:reason :retries-exhausted :attempts full})
        {:reason :retries-exhausted :attempts full})

      (and error-str (re-find #"LLM output unparseable" error-str))
      {:reason :unparseable :attempts 1}

      context-rejection?
      {:reason :provider-rejected :attempts full}

      no-evidence?
      {:reason :caller-interrupted :attempts 1}

      :else
      {:reason :retries-exhausted :attempts full})))

(defn context-limit-exceeded?
  "True when a terminal reflection failure says the provider rejected the
   prompt for exceeding the model's context length (the CC-21 incident shape:
   'This endpoint's maximum context length is 1048576 tokens. However, you
   requested about 1571414 tokens'). Read from the executor's error text, the
   only place a provider's context-length refusal is stated, and only for a
   terminal CC-28 already classifies :provider-rejected."
  [exec-result]
  (boolean
    (and (= :provider-rejected (:reason (classify-reflection-failure exec-result)))
         (some->> (:error exec-result)
                  (re-find #"(?i)too long|too large|context.{0,8}length|maximum context|token limit")))))

(defn context-limit-failure-message
  "The durable failure message for a prompt that exceeded the model's context
   limit: says so plainly, with the model, the predicted prompt tokens, the
   evidence budget in force, and what to change. The provider's own message
   follows whole."
  [{:keys [error model predicted-prompt-tokens budget-tokens]}]
  (str "The reflection prompt exceeded the model's context limit. Model: "
       (or model "(default model)")
       ". Predicted prompt tokens: " predicted-prompt-tokens
       ". Evidence budget in force: " budget-tokens " tokens"
       " (the derived default unless set with :living-description/set-evidence-token-budget)."
       " Lower the budget with :living-description/set-evidence-token-budget, or use a model with a larger context."
       " Provider said: " error))

(defn- failed-attempt-evidence
  "The provider evidence the failed model node recorded on its completion
   event. The executor's terminal carries only the error text; the evidence
   is what lets the failure be classified without reading that text."
  [context {:keys [status trace-id]}]
  (when (and trace-id (not= :success status))
    (try
      (reduce (fn [_ event]
                (when (and (= :failure (:status event)) (:provider-evidence event))
                  (reduced (:provider-evidence event))))
              nil (orc/read-tick-completions context trace-id {:reverse? true}))
      (catch Exception _ nil))))

(defn execute-reflection
  "Run the reflection workflow, converting a THROW from the execute call
   itself into the same terminal shape the executor returns for its own
   failures — so both reflection paths have exactly ONE failure seam and
   a thrown reflection cannot slip past FailureIsVisible into the
   processor's catch-all log line. A failed terminal also carries the
   provider evidence of the node that failed."
  [context sheet-id inputs]
  (try
    (let [result (orc/execute context sheet-id inputs)]
      (if-let [evidence (and (not (:provider-evidence result))
                             (failed-attempt-evidence context result))]
        (assoc result :provider-evidence evidence)
        result))
    (catch Exception e
      (let [{:keys [failure-kind provider-evidence]} (ex-data e)]
        (cond-> {:status :failure :error (.getMessage e)}
          failure-kind (assoc :failure-kind failure-kind)
          provider-evidence (assoc :provider-evidence provider-evidence))))))

(defn sha256
  "Compute SHA-256 hash of a string.
   Returns hex string, matches Python: hashlib.sha256(content.encode()).hexdigest()"
  [^String content]
  (let [digest (java.security.MessageDigest/getInstance "SHA-256")
        bytes (.digest digest (.getBytes content "UTF-8"))]
    (apply str (map #(format "%02x" %) bytes))))

(defn- named-by-content
  "Name a reflection workflow `<base>-<hash of its definition>`. The workflow
   name is the sheet's identity, so two definitions that differ in model,
   instruction or evidence keys must not share one: building the second would
   clear and rebuild the sheet the first is executing."
  [base-name workflow-def]
  (assoc workflow-def :workflow-name
         (str base-name "-" (subs (sha256 (pr-str (assoc workflow-def :workflow-name base-name))) 0 12))))

(defn- reflection-options
  "The executor options of a reflection node: its retries, and the consolidator
   request mode when one is configured."
  [output-mode]
  (cond-> {:max-retries reflection-max-retries
           :retry-delay-ms [500 1500 3000]}
    output-mode (assoc :output-mode output-mode)))

(defn consolidator-output-mode-error
  "nil when the context's :ontology-consolidator-output-mode is absent or a
   request mode (:json-schema, :function-calling or :marker), else a message
   naming the setting, the value and the allowed modes."
  [context]
  (let [mode (:ontology-consolidator-output-mode context)]
    (when (some? mode)
      (orc/request-mode-error ":ontology-consolidator-output-mode" mode))))

(defn consolidator-output-mode
  "The request mode the consolidator's reflection asks in: the context's
   :ontology-consolidator-output-mode, or nil when none is configured, which
   asks the way any model step does. A configured value that is not a request
   mode throws an ex-info carrying `consolidator-output-mode-error`'s message."
  [context]
  (when-let [message (consolidator-output-mode-error context)]
    (throw (ex-info message {:reason :invalid-consolidator-output-mode
                             :setting :ontology-consolidator-output-mode
                             :value (:ontology-consolidator-output-mode context)})))
  (:ontology-consolidator-output-mode context))

(def ^:private workflow-summary-entry-schema
  [:map {:closed false}
   [:node-id {:optional true} :uuid]
   [:sheet-id {:optional true} :uuid]
   [:node-name {:optional true} :string]
   [:node-type {:optional true} :keyword]
   [:body schemas/description-body]])

(def ^:private claim-operation-proposal
  "What ONE reflection operation may look like ON THE WIRE.

   Deliberately a SUPERSET-tolerant shape rather than `claim-delta` itself:
   `:kind` is optional here because a `:support` / `:contradict` / `:edit`
   operation names a claim that already HAS a kind, and demanding the model
   restate it is one more field to get wrong. `prepare-operations` fills it from
   the named claim before anything is dispatched.

   `:episodes` and `:from-legacy-corpus` are absent BY DESIGN — see element 4
   above.

   Explicitly OPEN (`{:closed false}`): an operation carrying an undeclared key
   is admitted on arrival so `prepare-operations` can reject that one operation
   itself, leaving its valid siblings intact."
  [:map {:closed false}
   [:operation      [:enum :add :support :contradict :edit]]
   [:target-claim   {:optional true} [:maybe :string]]
   [:kind           {:optional true} [:maybe [:enum :capability :strength :weakness
                                              :guard :representative-use]]]
   [:content        {:optional true} [:maybe :string]]
   [:context-guard  {:optional true} [:maybe :string]]
   [:recommendation {:optional true} [:maybe :string]]])

(def ^:private descriptive-only-instruction
  (str "\n\nNO RUN IN THIS WINDOW WAS SCORED BY A JUDGE. The runs show what the target "
       "does, not whether it does it well, so propose only DESCRIPTIVE claims: a :capability "
       "(what it does) or a :representative-use (when to reach for it). :kind can only be "
       ":capability or :representative-use; a strength, a weakness or a guard needs a "
       "judge's score and cannot be proposed. :support, :edit and :contradict apply to "
       "descriptive claims only."))

(def ^:private claim-target-framings
  "How a claim reflection is told what its target IS, by the kind of the target, for the
   kinds that have a framing of their own. A tree class, and a target with no kind, are told
   only that it is a behavior-tree component."
  {:node-type
   (str "The target is a NODE TYPE: one kind of behavior-tree node (the :target-id is its "
        "keyword, for example :llm or :code), across every workflow that uses it. A claim "
        "states what this node type does well or badly, when it fits and what to do about "
        "it, whichever workflow it runs in. It is not about one workflow's node, and not "
        "about a tree.")
   :node-instance
   (str "The target is a NODE INSTANCE: one particular node in one particular workflow (the "
        ":target-id is [sheet-id node-id]), with its own instruction, reads and writes. A "
        "claim states what this node does well or badly in its place, which inputs it "
        "handles and which it fails on, and what to do about it. It is not what the node's "
        "type does in general.")
   :tree-fingerprint
   (str "The target is an OBSERVED TREE: the executions of every tree with one canonical "
        "structure (the :target-id is the fingerprint of that structure and "
        ":structural-context is the tree itself). A claim states what this structure "
        "achieves, when it works, where it fails and what to change, as a whole tree and "
        "not as one of its nodes.")
   :workflow
   (str "The target is a WORKFLOW: the whole workflow whose tree summary these claims make up "
        "(the :target-id is the workflow). A claim states how the workflow as a whole "
        "performs, where it is weak and why, CONNECTING CAUSES ACROSS NODES, for example an "
        "unjudged node whose failures, odd output shapes or slowness precede a judged node's "
        "low scores. Name nodes by their :node-name. State patterns and causes, never "
        "recorded data: what kind of input leads to what kind of result. A claim is about "
        "the workflow, not about one node on its own.\n"
        "Beside the inputs below, a workflow is given:\n"
        "  :node-summaries — the current summaries of the workflow's nodes, each with its "
        ":node-name: what each does well and badly. Roll them up; do not repeat them.\n"
        "  :delegated-summaries — the tree summaries of tracked workflows this one delegates "
        "to. They stand for those workflows' runs, which are NOT shown: treat what they say "
        "as given.\n"
        "Here :recent-events has one entry per run of the workflow: a line of facts (:nodes) "
        "for EVERY node that ran, judged or not — status, duration, fallback branch, failure "
        "message, key names and value shapes — plus :judge-scores, each with the :node-id it "
        "judged. A score whose :node-id is the run's :root-node-id is feedback on the WHOLE "
        "run. The run's score is the root judge's when there is one, else the mean of its "
        "judges' scores. A run in :learning-runs marked :narrowed? lists only the nodes whose "
        "values it keeps — the judged nodes, the nodes that produce what they read and the "
        "failed nodes; the facts of its other nodes are in :recent-events under the same "
        ":tick-id. There is no :aggregate-metrics baseline for a workflow.")
   :behavior
   (str "The target is a BEHAVIOR: an accomplishment-shaped competency, such as researching, "
        "extracting or validating, which trees of different structures are composed from "
        "(the :target-id names it). A claim states what it takes to do it well, when to "
        "reach for it and how it fails, in terms that hold across the trees that carry it "
        "and not in terms of one tree's structure.")})

(def ^:private claim-reflection-instruction-body
  (str
    "You are NOT writing a description. You do not rewrite, summarise or "
    "replace anything. You emit a list of OPERATIONS over the numbered claim "
    "set you are given, and deterministic code applies them. A claim you say "
    "nothing about survives unchanged.\n\n"

    "INPUTS:\n"
    "- :claim-set — the target's CURRENT claims, numbered, one per line. Each "
    "line gives the claim's id, its kind, the support it has accumulated, and "
    "its content in quotes. The id is the string you must copy verbatim into "
    ":target-claim.\n"
    "- :recent-events — the observation window this consolidation reasons over. "
    "Each observation may carry :judge-scores (:judge-name, :score 0.0-1.0, "
    ":feedback) from judges attached to the host node.\n"
    "- :aggregate-metrics — accumulated metrics across this target's lifetime, "
    "the STABLE BASELINE. May include :judge-averages, the mean score per judge "
    "across the whole lifetime.\n"
    "- :recent-vs-historical-delta — the computed gap between the recent window "
    "and the historical baseline, or nil on a first consolidation.\n"
    "- :learning-runs — a few CHOSEN runs from the window (the failed, the "
    "lowest scored, the highest scored), each with every recorded input and "
    "output of its nodes, verbatim and complete, and the judge's score and "
    "feedback. Use them to see WHY a run went the way it did. Describe "
    "patterns and causes; NEVER COPY recorded data — names, numbers or quotes "
    "from inputs or outputs — into a claim.\n"
    "- :target-type / :target-id / :structural-context — what the target IS.\n\n"

    "FOLLOW THIS PROCEDURE IN ORDER.\n\n"

    "STEP 1 — MANDATORY, AND YOU MUST DO IT BEFORE STEP 2. Walk the claim set "
    "from claim 1 to the last claim, IN ORDER, and for EACH one ask: does this "
    "evidence window bear on this claim?\n"
    "  - The evidence CORROBORATES it -> emit :support naming its id.\n"
    "  - The evidence corroborates it AND you can state it more precisely, or "
    "it belongs to a different kind now -> emit :edit naming its id, with the "
    "improved :content (and the new :kind if it moved).\n"
    "  - The evidence CONTRADICTS it -> emit :contradict naming its id.\n"
    "  - The evidence says nothing about it -> emit nothing for it.\n"
    "REINFORCING A CLAIM THE EVIDENCE SUPPORTS IS NOT OPTIONAL. Support is how "
    "a claim earns the right to act; a claim that keeps being true and keeps "
    "being passed over in silence decays relative to the ones that are named. "
    "Do not skip a claim because it is 'already obvious' or 'already known' — "
    "if this window shows it again, say so.\n\n"

    "STEP 2 — only now, look for insights in the evidence that NO existing "
    "claim covers. Before proposing one, check it against EVERY claim in the "
    "set, including claims of a different kind: an insight is frequently the "
    "same knowledge as an existing claim wearing different words, and it is far "
    "better to :edit an existing claim than to :add a near-duplicate. Only when "
    "an insight matches nothing in the set, emit :add.\n\n"

    "OPERATIONS — the permitted keys, and NOTHING ELSE:\n"
    "  :operation      — one of :add, :support, :contradict, :edit\n"
    "  :target-claim   — the claim id copied VERBATIM from the claim set. "
    "Required for :support, :contradict and :edit. Omit it for :add.\n"
    "  :kind           — one of :capability, :strength, :weakness, :guard, "
    ":representative-use. Required for :add. Supply it on :edit only when the "
    "claim's kind is changing.\n"
    "  :content        — ONE LINE of plain prose stating the claim itself. Not "
    "a label, not a heading, not a bracketed tag, not a multi-line block, and "
    "never a continuation of another field. Required for :add and :edit.\n"
    "  :context-guard  — optional, one line: when this claim does NOT apply.\n"
    "  :recommendation — optional, one line: what to do about it.\n"
    "Any other key is REJECTED and its operation is discarded.\n\n"

    "Do NOT invent occurrence ids, episode references, event ids, timestamps, "
    "confidences or evidence counts. Those are supplied by the system from the "
    "evidence window. You have no way to know them and a guess is worse than "
    "an omission.\n\n"

    ":content must be a concrete observable pattern with actionable meaning. "
    "Never produce status-shaped content — words like 'investigate', "
    "'observed' or 'unclear' describe your process, not the component.\n\n"

    "Emit an empty operation list only when the evidence genuinely bears on "
    "nothing in the set and contains no new insight."))

(defn behavior-description?
  "Whether a tree-fingerprint target's current description states the scope
   `:behavioral-subtree`, which is what makes the target a behaviour."
  [description]
  (= :behavioral-subtree (:scope description)))

(defn claim-target-kind
  "What a claim reflection is told its target is: a node type, a node instance, a tree
   fingerprint, a behavior (a tree fingerprint whose `description` states the scope
   `:behavioral-subtree`) or a workflow (its tree summary). Nil for a tree class, which keeps
   the generic instruction."
  [target-type description]
  (case target-type
    :tree-class nil
    :tree-fingerprint (if (behavior-description? description) :behavior :tree-fingerprint)
    target-type))

(defn- claim-reflection-instruction-for
  "The instruction of the claim reflection for a target of `kind` (see `claim-target-kind`):
   the same procedure and reply contract for every kind, opened by what the target is. When
   `descriptive-only?` it ends by asking for descriptive claims only."
  [kind & [descriptive-only?]]
  (str "You are updating an accumulated set of CLAIMS about "
       (if (contains? claim-target-framings kind) "one target" "a behavior-tree component")
       " from newly observed execution evidence.\n\n"
       (when-let [framing (get claim-target-framings kind)] (str framing "\n\n"))
       claim-reflection-instruction-body
       (when descriptive-only? descriptive-only-instruction)))

(def ^:private claim-reflection-instruction
  "The generic claim reflection instruction: a target of no kind of its own (a tree class)."
  (claim-reflection-instruction-for nil))

(defn claim-reflection-workflow
  "Single-:llm-node ORC workflow for the CLAIM reflection call.

   `:operations` is typed as a vector of `claim-operation-proposal` so the llm
   structured-output spec tells the model the per-field types. The schema is an
   OPEN malli map — which is exactly why `prepare-operations` has to reject
   unknown keys itself: a drifted key VALIDATES here and would vanish silently.

   The input schemas are those of the evidence the gatherers produce: every kind is fed by
   the same gatherers (`gather-recent-events`, `gather-aggregate-metrics`,
   `compute-delta`, `gather-structural-context`), and the DSL layer rejects
   unconstrained schemas (`:any` / bare `:map`) outright.

   CC-31: parameterized by `model` — the
   node's `:model` is what the engine stamps onto the completion event, and
   that stamp is what makes the recorded deltas' provenance extractable. A
   nil model leaves the node unpinned (ambient provider default), which is
   the pre-CC-31 shape unchanged.

   `output-mode` is the consolidator's configured request mode (nil: the
   reflection asks the way any model step does). `kind` is what the target is
   (`claim-target-kind`); a node type, a node instance, a tree fingerprint, a behavior and a
   workflow are each described as what they are, and any other kind keeps the generic
   instruction. With `descriptive-only?` (a window that holds no judged run) the instruction asks for a
   capability or a representative use only. The reply contract is the same: a model's slip
   then loses one operation, which the evidence guard refuses and records, not the whole
   reply and its retries. A workflow is also given its node summaries and its tracked delegates' tree
   summaries (`:node-summaries`, `:delegated-summaries`). The procedure and the reply contract
   are the same for every kind."
  ([model]
   (claim-reflection-workflow model nil nil))
  ([model output-mode]
   (claim-reflection-workflow model output-mode nil))
  ([model output-mode kind]
   (claim-reflection-workflow model output-mode kind false))
  ([model output-mode kind descriptive-only?]
  (let [workflow? (= :workflow kind)
        summary-keys (when workflow?
                       {:node-summaries [:vector workflow-summary-entry-schema]
                        :delegated-summaries [:vector workflow-summary-entry-schema]})]
  (named-by-content "ontology-consolidator-claim-reflection"
   (orc/workflow "ontology-consolidator-claim-reflection"
    (orc/blackboard
      (merge
        {:target-type [:enum :node-type :node-instance :tree-fingerprint :tree-class :workflow]
         :target-id target-identity-schema
         :claim-set :string
         :recent-events [:vector recent-event-schema]
         :learning-runs [:vector learning-run-schema]
         :aggregate-metrics [:maybe aggregate-metrics-schema]
         :recent-vs-historical-delta [:maybe history-delta-schema]
         :structural-context [:maybe target-identity-schema]
         :operations [:vector claim-operation-proposal]}
        summary-keys))

    (cond->
      (orc/llm "propose-claim-operations"
        :instruction (claim-reflection-instruction-for kind descriptive-only?)
        :reads (into [:target-type :target-id :claim-set
                      :recent-events :learning-runs :aggregate-metrics
                      :recent-vs-historical-delta :structural-context]
                     (keys summary-keys))
        :writes [:operations]
        :options (reflection-options output-mode))
      model (assoc :model model)))))))

(defn unrepresentable-learning-run
  "Why the model call cannot carry this chosen run as it was recorded, or nil
   when it can. Two rules, both the model call's own: the run fits the declared
   input schema, and the model call's lossless input identity can carry every
   key and value in it (`orc/unrepresentable-input`, the check the call itself
   applies to its inputs: a uuid, number or vector key, or two spellings of
   one key, cannot)."
  [record]
  (cond
    (not (m/validate learning-run-schema record))
    {:reason :does-not-fit-the-input-schema}

    :else
    (orc/unrepresentable-input [:vector learning-run-schema] [record])))

(def default-learning-run-counts
  "How many runs of each class an AUTOMATIC (threshold) consolidation's
   reflection receives in full. Two each: the window already carries every run
   as facts, so the chosen runs are the few examples the model reads closely,
   as GEPA's reflective examples are — enough to contrast a failure with a
   success and to see a pattern rather than one incident, few enough that the
   values stay a small share of the budget (a researcher run is ~36 KB, six of
   them ~216 KB). A class absent from the map takes none; a class present as
   nil takes every run of it. Operators change them through
   :living-description/set-learning-run-selection."
  {:failed 2 :lowest-scored 2 :highest-scored 2})

(def default-on-demand-learning-run-counts
  "An ON-DEMAND consolidation fills the budget with complete runs: every failed
   run first, the two lowest and two highest scored (when any run is judged),
   then every other run, most recent first — added until the next would not
   fit (`fit-learning-runs`)."
  {:failed nil :lowest-scored 2 :highest-scored 2 :recent nil})

(def ^:private failed-run-statuses #{:failure :timeout})

(defn learning-run-score
  "The score of a run: the mean of its joined learning-judge scores; nil when
   no judge scored it. A run of a workflow carries `:root-node-id`, and then the
   score is the mean of the scores the judges attached to the ROOT gave it when
   there are any (a root judge grades the whole run), else the mean of all of
   its scores."
  [run]
  (let [entries (:judge-scores run)
        root-id (:root-node-id run)
        root-scores (when root-id
                      (keep :score (filter #(= root-id (:node-id %)) entries)))
        scores (if (seq root-scores) root-scores (keep :score entries))]
    (when (seq scores)
      (/ (reduce + 0.0 scores) (double (count scores))))))

(defn choose-learning-runs
  "PURE, deterministic choice and ORDER of the runs a reflection receives in
   full — one function: a priority order and an optional cap.

   `facts` is the selected window in event-store order (newest last). Returns
   `[{:index i :class c} ...]` in PRIORITY order:
     1. :failed         — the failed, newest first;
     2. :lowest-scored  — ascending score, ties newest first;
     3. :highest-scored — descending score, ties newest first;
     4. :recent         — every other run, newest first.
   Each class takes at most its count from `counts` (a missing class takes
   none, a nil count takes all), and the whole list is then cut to `:cap` runs
   when `:cap` is set — with no cap, the caller's budget decides how many are
   admitted. A run is chosen once, under its highest-priority class; unscored
   runs are never chosen as lowest or highest scored."
  [facts counts]
  (let [indexed (vec (map-indexed (fn [i f] {:index i :score (learning-run-score f) :fact f}) facts))
        limit (fn [k] (get counts k 0))
        pick (fn [taken k sorted]
               (let [available (remove #(contains? taken (:index %)) sorted)
                     n (limit k)]
                 (mapv :index (if (nil? n) available (take n available)))))
        failed-ix (pick #{} :failed
                        (filter #(contains? failed-run-statuses (:status (:fact %)))
                                (reverse indexed)))
        scored (filter #(some? (:score %)) indexed)
        lowest-ix (pick (set failed-ix) :lowest-scored
                        (sort-by (juxt :score (comp - :index)) scored))
        taken2 (into (set failed-ix) lowest-ix)
        highest-ix (pick taken2 :highest-scored
                         (sort-by (juxt (comp - :score) (comp - :index)) scored))
        taken3 (into taken2 highest-ix)
        recent-ix (pick taken3 :recent (reverse indexed))
        ordered (vec (concat (map (fn [i] {:index i :class :failed}) failed-ix)
                             (map (fn [i] {:index i :class :lowest-scored}) lowest-ix)
                             (map (fn [i] {:index i :class :highest-scored}) highest-ix)
                             (map (fn [i] {:index i :class :recent}) recent-ix)))]
    (if-let [cap (:cap counts)] (vec (take cap ordered)) ordered)))

(defn on-demand-request?
  "True when the consolidation answers an explicit on-demand request (the
   request event rides the processor context as :event)."
  [ctx]
  (true? (or (:on-demand? ctx) (get-in ctx [:event :on-demand?]))))

(defn learning-run-ref
  "The identity of one run in a window of facts, from its raw source event."
  [target-type raw]
  (case target-type
    :tree-class {:sheet-id (:source-sheet-id raw) :tick-id (:source-tick-id raw)
                 :node-id (:source-node-id raw)}
    :tree-fingerprint {:sheet-id (:sheet-id raw) :tick-id (:tick-id raw)}
    :workflow {:sheet-id (:sheet-id raw) :tick-id (:tick-id raw)}
    {:sheet-id (:sheet-id raw) :tick-id (:tick-id raw) :node-id (:node-id raw)}))

(defn narrow-learning-run
  "PURE narrowing of a multi-node chosen run: full recorded values stay for
   every node that failed, for the judged nodes, and for the nodes that produce
   what a judged node reads; every other node is kept as FACTS (status,
   duration, key names) with no values. `run` carries `:nodes` (each with
   :node-id :status :read-keys :write-keys, and :inputs/:outputs when full) and
   `:judged-node-ids`."
  [{:keys [nodes judged-node-ids] :as run}]
  (let [judged (set judged-node-ids)
        judged-reads (into #{} (comp (filter #(contains? judged (:node-id %)))
                                     (mapcat :read-keys))
                           nodes)
        keep-full? (fn [n] (or (contains? failed-run-statuses (:status n))
                               (contains? judged (:node-id n))
                               (some judged-reads (:write-keys n))))]
    (assoc run
           :narrowed? true
           :nodes (mapv (fn [n] (if (keep-full? n) n (dissoc n :inputs :outputs))) nodes))))

(def ^:private composite-node-types #{:sequence :fallback :parallel :map-each})

(defn narrow-workflow-run
  "PURE narrowing of a chosen run of a workflow: it keeps ONLY the nodes with
   full recorded values — every node that failed, the judged nodes, and the nodes
   that produce what a judged node reads — in execution order. The other nodes
   are dropped from the record, not repeated as facts: the window already carries
   a line of facts for every node of the run, and the record refers to that run
   by its tick id. A kept node with nothing recorded (a judged composite) is
   dropped too. A judged composite (the root, say)
   reads nothing itself — it grades the whole — so what it reads is what it
   writes: the producers of the workflow's outputs keep their values. `run`
   carries `:nodes` (each with :node-id :node-type :status :read-keys
   :write-keys, and :inputs/:outputs when full) and `:judged-node-ids`."
  [{:keys [nodes judged-node-ids] :as run}]
  (let [judged (set judged-node-ids)
        judged-reads (into #{} (comp (filter #(contains? judged (:node-id %)))
                                     (mapcat (fn [n] (concat (:read-keys n)
                                                             (when (contains? composite-node-types (:node-type n))
                                                               (:write-keys n))))))
                           nodes)
        keep-full? (fn [n] (or (contains? failed-run-statuses (:status n))
                               (contains? judged (:node-id n))
                               (some judged-reads (:write-keys n))))]
    (assoc run
           :narrowed? true
           :nodes (into []
                        (filter (fn [n] (and (keep-full? n)
                                             (or (seq (:inputs n)) (seq (:outputs n)) (:error n)))))
                        nodes))))

(defn fit-learning-runs
  "PURE fitting of the chosen runs into what the facts leave of the budget
   (spec invariant BoundedReflectionEvidence).

   `facts` is the selected window; `candidates` the chosen runs in priority
   order, each `{:id :class :record [:narrowed-record]}`; `constants` as
   `evidence-density-constants`. A value is never cut. In order:
     1. every chosen run in full, when that fits;
     2. else every narrowable run narrowed, when that fits;
     3. else, in priority order, each run (narrowed where narrowable) is
        admitted when it still fits and left out WHOLE when it does not — a
        lower-priority run is the first to be squeezed out, and an oversized
        run does not take the runs below it with it.
   Returns {:learning-runs :narrowed :excluded :predicted-prompt-chars
   :predicted-prompt-tokens}; `:narrowed` is [{:id :class}], `:excluded` is
   [{:id :class :predicted-tokens}] — identity and size, never a value."
  [facts candidates {:keys [chars-per-token overhead-chars]} budget-tokens]
  (let [facts-chars (count (pr-str (vec facts)))
        chars-of (fn [records]
                   (+ overhead-chars facts-chars (if (seq records) (count (pr-str (vec records))) 2)))
        tokens-of (fn [chars] (long (Math/ceil (/ (double chars) (double chars-per-token)))))
        fits? (fn [records] (<= (tokens-of (chars-of records)) budget-tokens))
        full (mapv :record candidates)
        narrowed-form (mapv #(or (:narrowed-record %) (:record %)) candidates)
        result (fn [included excluded]
                 (let [records (mapv :form included)
                       chars (chars-of records)]
                   {:learning-runs records
                    :narrowed (into [] (comp (filter #(and (:narrowed-record (:candidate %))
                                                           (identical? (:form %) (:narrowed-record (:candidate %)))))
                                             (map #(select-keys (:candidate %) [:id :class])))
                                    included)
                    :excluded (mapv (fn [c]
                                      {:id (:id c) :class (:class c)
                                       :predicted-tokens (tokens-of (count (pr-str (:record c))))})
                                    excluded)
                    :predicted-prompt-chars chars
                    :predicted-prompt-tokens (tokens-of chars)}))
        as-included (fn [forms] (mapv (fn [c f] {:candidate c :form f}) candidates forms))]
    (cond
      (fits? full) (result (as-included full) [])
      (fits? narrowed-form) (result (as-included narrowed-form) [])
      :else
      (let [{:keys [included excluded]}
            (reduce (fn [acc [c f]]
                      (if (fits? (conj (mapv :form (:included acc)) f))
                        (update acc :included conj {:candidate c :form f})
                        (update acc :excluded conj c)))
                    {:included [] :excluded []}
                    (map vector candidates narrowed-form))]
        (result included excluded)))))

(defn learning-run-under-class
  "A built run, seen under the class and index it is chosen under in this window
   (the same run can be chosen under another class in another window)."
  [built class index]
  (if (:unavailable built)
    (assoc-in built [:unavailable :class] class)
    (cond-> (assoc built :class class :index index)
      true (assoc-in [:record :class] class)
      (:narrowed-record built) (assoc-in [:narrowed-record :class] class))))

(defn- runs-tokens
  "Predicted tokens of the chosen-run records alone: their EDN chars at the
   target's density."
  [records chars-per-token]
  (long (Math/ceil (/ (double (if (seq records) (count (pr-str (vec records))) 0))
                      (double chars-per-token)))))

(defn runs-guarantee-tokens
  "PURE: the tokens the chosen runs are guaranteed in a split of the evidence
   budget — the runs `fit-learning-runs` would admit, in priority order and each
   in its smallest form (narrowed where narrowable), into the `runs-share-tokens`
   that are theirs; a run that does not fit that share is left out whole and
   takes nothing from the facts."
  [candidates {:keys [chars-per-token]} runs-share-tokens]
  (let [forms (map #(or (:narrowed-record %) (:record %)) candidates)]
    (loop [forms forms admitted [] used 0]
      (if-let [form (first forms)]
        (let [with (conj admitted form)
              tokens (runs-tokens with chars-per-token)]
          (if (<= tokens runs-share-tokens)
            (recur (rest forms) with tokens)
            (recur (rest forms) admitted used)))
        used))))

(def default-evidence-fact-share
  "The most of the evidence budget the facts take when facts and chosen runs
   together exceed it, unless the tenant sets another share from 0 to 1 with
   :living-description/set-evidence-fact-share (spec config default_evidence_fact_share)."
  0.5)

(defn- predict-tokens [chars chars-per-token]
  (long (Math/ceil (/ (double chars) (double chars-per-token)))))

(defn- unread-run-stands-for?
  "True when `entry` is the stand-in of a run left unread (it carries that run's
   tick id as `:unread-tick-id` metadata) whose fact is `fact`."
  [entry fact]
  (let [tick (::unread-tick-id (meta entry))]
    (and (some? tick) (= tick (:tick-id fact)))))

(defn split-evidence-window
  "PURE split of the reflection's evidence budget between the window's facts and
   the chosen runs (spec invariant BoundedReflectionEvidence): when the facts and
   the chosen runs together exceed the budget, the facts take at most `share` of
   what the budget leaves after the fixed prompt (the overhead) and the chosen
   runs are guaranteed the rest; space either side leaves unused goes to the
   other. The chosen runs are chosen from the window the whole budget would hold,
   and a chosen run's facts are sent with it even when the capped facts no longer
   reach that run.

   The effects are seams: `:select-window` is a function of a token budget that
   returns what `select-evidence-window` returns (`:selected :excluded ...`), and
   `:build-runs` is a function of (selected chosen) that returns one candidate
   per chosen run, `{:id :class :record [:narrowed-record]}`. `:counts`,
   `:constants`, `:budget` and `:share` are data.

   1. The window W is selected within the whole budget, the runs C chosen from
      it, and fitted into what its facts leave. When nothing is left out of W and
      no chosen run is left out, everything fits and that is the result; a share
      of 1 is that result too.
   2. Otherwise the runs' guarantee G is what they would take, in their smallest
      form, of the `(1 - share)` of what the budget leaves after the overhead
      (`runs-guarantee-tokens`). The facts window is selected again within the
      budget less G, and less the lines of the chosen runs it no longer reaches;
      those lines are added to the facts sent, in their chronological place, and
      are no longer excluded. The chosen runs stay C and are not rebuilt.
   3. C is fitted into the whole budget with the facts sent.

   Returns {:selected :excluded :chosen :built :fit :facts-cap-tokens}, `:fit`
   being `fit-learning-runs`'s result, `:built` the candidates as the builder
   returned them (a map with `:unavailable` is a run whose values could not be
   read; it is not a candidate)."
  [{:keys [select-window build-runs counts constants budget share]}]
  (let [{:keys [chars-per-token overhead-chars]} constants
        window (select-window budget)
        whole-selected (:selected window)
        chosen (choose-learning-runs whole-selected counts)
        built (build-runs whole-selected chosen)
        candidates (vec (remove :unavailable built))
        whole-fit (fit-learning-runs whole-selected candidates constants budget)
        result (fn [selected excluded fit cap]
                 {:selected selected :excluded excluded :chosen chosen :built built
                  :fit fit :facts-cap-tokens cap})]
    (if (or (>= share 1)
            (and (empty? (:excluded window)) (empty? (:excluded whole-fit))))
      (result whole-selected (:excluded window) whole-fit budget)
      (let [available (max 0 (- budget (predict-tokens overhead-chars chars-per-token)))
            runs-share (long (Math/floor (* (- 1 share) available)))
            guarantee (runs-guarantee-tokens candidates constants runs-share)
            total (count whole-selected)
            chosen-indexes (into (sorted-set) (map :index) chosen)
            added-for (fn [narrow]
                        (let [reached-from (- total (count (:selected narrow)))]
                          (filterv #(< % reached-from) chosen-indexes)))
            added-tokens (fn [indexes]
                           (predict-tokens (+ (reduce + 0 (map #(count (pr-str (nth whole-selected %))) indexes))
                                              (count indexes))
                                           chars-per-token))
            [narrow cap] (loop [cap (- budget guarantee)]
                           (let [narrow (select-window cap)
                                 next-cap (max 0 (- budget guarantee (added-tokens (added-for narrow))))]
                             (if (>= next-cap cap) [narrow cap] (recur next-cap))))
            added (mapv #(nth whole-selected %) (added-for narrow))
            selected (into (vec added) (:selected narrow))
            excluded (into [] (remove (fn [entry]
                                        (some #(or (identical? entry %) (unread-run-stands-for? entry %)) added)))
                           (:excluded narrow))]
        (result selected excluded (fit-learning-runs selected candidates constants budget) cap)))))

(defn- instruction-growth-chars
  "How many chars the claim reflection instructions of `kinds` (see `claim-target-kind`) have
   grown since CC-21 banked the +9,000-char overhead: the instruction text goes into the
   prompt verbatim, so the growth is added EXACTLY (of the kinds, the longest, a framed one;
   the conservative direction) and the banked envelope stays a statement about the rest of
   the prompt."
  [kinds]
  (max 0
       (- (apply max (map #(count (claim-reflection-instruction-for %)) kinds))
          banked-claim-reflection-instruction-chars)))

(def ^:private evidence-instruction-growth-chars
  "The growth of the instruction of every target but a workflow's tree summary."
  (instruction-growth-chars [nil :node-type :node-instance :tree-fingerprint :behavior]))

(def ^:private workflow-evidence-instruction-growth-chars
  "The growth of the instruction of a workflow's tree summary: its framing tells the model
   what the two summary inputs are and how a run's facts read."
  (instruction-growth-chars [:workflow]))

(def ^:private workflow-summary-schema-chars
  "What the rendered prompt of a tree summary's reflection spends describing the
   shape of the two summary keys (`:node-summaries`, `:delegated-summaries`: the
   whole description-body schema, shown in the supplied-evidence listing and in
   the declared contract), measured against the rendered prompt of a small tree
   (`measured-prompt-sizes`): the rendered prompt, less the predicted prompt
   without this constant, was 12,518 chars on the smallest tree (12,170 and 12,043
   on the two other small cases), rounded up to the next hundred. Pinned by
   `measured-prompt-sizes`, which fails when the prediction falls more than the
   predictor's 1.6% envelope below the rendered prompt."
  12600)

(defn evidence-density-constants
  "The CC-21 density constants for one target-type, in the shape
   `select-evidence-window` consumes: {:chars-per-token :overhead-chars}.
   `:overhead-chars` is CC-21's banked overhead plus the exact growth of the
   instruction text since (LD-2). Public for test access."
  [target-type]
  {:chars-per-token (get evidence-density-chars-per-token target-type
                         evidence-density-fallback-chars-per-token)
   :overhead-chars (+ evidence-prompt-overhead-chars
                      (if (= :workflow target-type)
                        (+ workflow-evidence-instruction-growth-chars workflow-summary-schema-chars)
                        evidence-instruction-growth-chars))})

(defn source-event-type-for-target
  "Which source event-type carries observations for a given target-type?"
  [target-type]
  (case target-type
    :node-type        :sheet/node-execution-completed
    :node-instance    :sheet/node-execution-completed
    :tree-fingerprint :sheet/rlm-tree-execution-completed
    :tree-class       :classification/task-classified
    :workflow         :sheet/node-execution-completed))

(defn event-matches-target?
  "Filter predicate for an event against a (target-type, target-id) target."
  [target-type target-id event]
  (case target-type
    :node-type        (= target-id (:node-type event))
    :node-instance    (and (= (first target-id) (:sheet-id event))
                           (= (second target-id) (:node-id event)))
    :tree-fingerprint (= target-id (:tree-fingerprint event))
    :tree-class       (= target-id (:assigned-tree-id event))
    :workflow         (= target-id (:sheet-id event))))

(defn clean-event-for-llm
  "Strip non-JSON-serializable fields (event-store metadata, timestamps,
   tag sets) from a source event before it's passed to the LLM. Keeps
   only the semantic content the LLM needs to reason about — status,
   duration, target identity, usage. Timestamps are stringified."
  [event]
  (cond-> (-> event
              (dissoc :event/id :event/tags :event/timestamp))
    (some? (:event/timestamp event))
    (assoc :timestamp (str (:event/timestamp event)))
    true project-observation))

(defn observation-scope [{:keys [tick-id node-id]}]
  (when tick-id
    (cond-> #{[:tick tick-id]} node-id (conj [:node node-id]))))

(defn observation-facts [events judge-scores]
  (mapv (fn [event]
          (let [scores (get judge-scores [(:sheet-id event) (:tick-id event)])]
            (with-meta
              (cond-> (clean-event-for-llm event)
                (seq scores)
                (assoc :judge-scores
                       (mapv #(select-keys % [:judge-name :judge-config :score :feedback
                                              :dimensions :emitted-at]) scores)))
              #:ai.obney.orc.ontology.core.todo-processors
              {:raw event :judge-node-ids (into #{} (keep :node-id) scores)})))
        events))

(defn learning-node-record
  "One node's recorded execution, values resolved VERBATIM through the value
   log: its inputs, its outputs, its failure, whole."
  [completion {:keys [inputs outputs]}]
  (let [legacy-inputs (into {} (remove (fn [[k _]] (and (keyword? k) (namespace k))))
                            (when (map? (:inputs completion)) (:inputs completion)))
        exec-context (into {} (filter (fn [[k _]] (and (keyword? k) (namespace k))))
                           (when (map? (:inputs completion)) (:inputs completion)))
        inputs (merge legacy-inputs inputs)]
    (cond-> (select-keys completion [:node-id :node-type :status :duration-ms :error
                                     :failure-kind :model-fallback :decision
                                     :condition-answer :raw-response :read-keys])
      (seq (:write-keys completion)) (assoc :write-keys (:write-keys completion))
      (seq exec-context) (assoc :exec-context exec-context)
      (seq inputs) (assoc :inputs inputs)
      (seq outputs) (assoc :outputs outputs))))

(def ^:private workflow-fact-node-keys
  [:node-id :node-type :status :duration-ms :error :failure-kind :model-fallback
   :decision :condition-answer :read-keys :write-keys :input-profile :write-profile
   :rejected-write-keys :missing-write-keys :raw-response-chars])

(defn- workflow-node-fact
  "One node's line of facts in a run of the workflow `sheet-id`: what ran, how it
   ended and how long it took, its fallback branch, its failure message and the
   key names and shapes of its values — never a value. A node that belongs to
   another sheet (an untracked workflow it delegated to) says which."
  [sheet-id node-names tracked-delegates completion]
  (let [node-id (:node-id completion)]
    (cond-> (select-keys (clean-event-for-llm completion) workflow-fact-node-keys)
      (contains? node-names node-id) (assoc :node-name (get node-names node-id))
      (not= sheet-id (:sheet-id completion)) (assoc :sheet-id (:sheet-id completion))
      (contains? tracked-delegates node-id) (assoc :delegated-to-tracked (get tracked-delegates node-id)))))

(defn workflow-run-fact
  "PURE: one run of a workflow as a FACT — a line of facts for every node that
   completed in it, in the order they completed, and the learning-judge results
   joined to it.

   `completions` are the run's node completions in event-store order (those of
   an untracked delegated workflow's nodes included); `node-names` maps a node
   id to its name; `tracked-delegates` maps a delegate node's id to the tracked
   workflow it delegated to; `scores` are the run's learning-judge results. The
   run's `:status` is how its tick ended (`run-status`), else the root node's,
   else :failure when any node failed. A
   result carrying the root's id is the whole-run feedback (`learning-run-score`
   reads `:root-node-id`)."
  [{:keys [sheet-id tick-id root-node-id run-status completions node-names tracked-delegates scores]}]
  (let [root (first (filter #(and (= root-node-id (:node-id %)) (= sheet-id (:sheet-id %))) completions))
        status (or run-status
                   (:status root)
                   (if (some #(contains? #{:failure :timeout} (:status %)) completions) :failure :success))
        started (some :event/timestamp completions)]
    (cond-> {:sheet-id sheet-id
             :tick-id tick-id
             :root-node-id root-node-id
             :status status
             :nodes (mapv #(workflow-node-fact sheet-id (or node-names {}) (or tracked-delegates {}) %) completions)
             :judge-scores (mapv #(select-keys % [:judge-name :node-id :score :feedback :dimensions]) scores)}
      (some? (:duration-ms root)) (assoc :duration-ms (:duration-ms root))
      (some? started) (assoc :timestamp (str started)))))

(defn- success-rate
  "Fraction of events with :status :success. nil for empty input."
  [events]
  (when (seq events)
    (/ (count (filter #(= :success (:status %)) events))
       (double (count events)))))

(defn compute-delta
  "Compute recent-vs-historical comparison for the LLM. Returns a small
   map with :recent-success-rate, :historical-success-rate, and the
   :delta (recent minus historical). Returns nil when aggregate-metrics
   is unavailable (first consolidation) — the prompt then omits the
   delta section."
  [aggregate-metrics recent-events]
  (when (and aggregate-metrics (seq recent-events))
    (let [succ (:success-count aggregate-metrics)
          fail (:failure-count aggregate-metrics)
          total (+ (or succ 0) (or fail 0))]
      (when (pos? total)
        (let [historical (double (/ succ total))
              recent (success-rate recent-events)]
          {:recent-success-rate recent
           :historical-success-rate historical
           :delta (- recent historical)})))))

(defn gather-structural-context
  "Pull structural context for this target (tree-raw / node config / kw)."
  [_ctx _target-type target-id]
  target-id)

(def parent-inference-threshold
  "Confidence threshold used when asking classify-task to identify the
   abstract parent of a brand-new tree-fingerprint. Mirrors the
   :auto-classify-threshold default from the C-2c-2 wedge — one knob
   to tune for both call sites."
  0.7)

(defn- build-parent-inference-signature
  "Build a task-signature for the consolidator's parent-inference call
   from the just-consolidated description body. Uses :summary,
   :capabilities, and :representative-uses so the classifier sees what
   the tree IS rather than what produced it."
  [body]
  (str "TREE SUMMARY:\n"
       (or (:summary body) "(none)")
       "\n\nCAPABILITIES:\n"
       (str/join "\n" (map #(str "- " %) (or (:capabilities body) [])))
       "\n\nREPRESENTATIVE USES:\n"
       (str/join "\n" (map #(str "- " %) (or (:representative-uses body) [])))))

;; --- Read models ---

(defn read-models-by-earned-support
  "Rank claims strongest-first, with `:claim-id` as a deterministic tie-break.

   The ORDER IS LOAD-BEARING and is not cosmetic: EL-2's
   `enrich-candidate-evidence` truncates with `(take 3)` in body order — it
   does NOT sort — so whatever lands first is what the reranker sees. Ranking
   here means the best-supported claims survive every downstream truncation,
   including the ones that do not sort for themselves. Tie-breaking on
   `:claim-id` (deterministic from the recording event) keeps a rebuild from
   the log byte-identical."
  [claims]
  (sort-by (juxt (comp - :support) :claim-id) claims))

(defn enforcing-claims
  "The VALIDATED claims of `claims`, best-supported first with `:claim-id` as the
   tie-break, as a vector. Both `get-enforcing-claims` readers (the read model and the
   learning ontology's) apply this one function to their claim set."
  [claims]
  (into []
        (read-models-by-earned-support
          (filter #(= :validated (:status %)) claims))))

;; --- Consolidator ---

(def ^:private consolidator-by-earned-support
  "read-models' claim ranking (support desc, tie-break :claim-id) — reached
   through its own var so this seam and the fold's rendering order cannot
   drift apart. The order is the spec's `global support-rank` and the
   tie-break keeps a rebuild from the log byte-identical."
  @#'read-models-by-earned-support)

(defn- section-text
  "One section of a summary: `label`, then the contents joined by \"; \". An entry that ends in
   terminal punctuation is not given a second mark: the entries before the last drop theirs
   (the separator marks the boundary), and the last keeps its own or is closed with a period.
   The claim's stored content is not altered."
  [label items]
  (let [terminal #"[.!?]+\s*$"
        items (vec items)
        body (str/join "; " (conj (mapv #(str/replace % terminal "") (pop items)) (peek items)))]
    (str label ": " body (when-not (re-find terminal body) "."))))

(defn- claim-query-render
  "One-pass render of a claim seq for the parent-inference query: the
   assemble-summary section order (Capabilities, Representative uses,
   Strengths, Known weaknesses, Avoid when), each claim's content exactly
   ONCE (invariant.NoDuplicateClaimContent — the measured 1.64x inflation
   was summary+sections double-rendering, not knowledge growth). Bounding
   happens by claim RANK upstream, never by token position, so the guards
   cannot be pushed last-and-truncated by the encoder."
  [claims]
  (let [contents (fn [kind]
                   (into [] (comp (filter #(= kind (:kind %)))
                                  (map :content)
                                  (distinct))
                         claims))
        section (fn [label items]
                  (when (seq items) (section-text label items)))
        parts (remove nil?
                      [(section "Capabilities" (contents :capability))
                       (section "Representative uses" (contents :representative-use))
                       (section "Strengths" (contents :strength))
                       (section "Known weaknesses" (contents :weakness))
                       (section "Avoid when" (contents :guard))])]
    (str "TREE SUMMARY:\n" (str/join " " parts))))

(defn query-fits-fn
  "A predicate `(fits? query-string)` — true when the string fits the encoder's query budget
   (the configured query rows minus the query special tokens), measured by the host's own
   tokenizer: the context's `:description-query-truncation`, a function of a text returning the
   late-interaction companion's truncation report (`:truncated?` among its keys).

   nil when the context holds none — there is then no query budget to enforce (classification
   runs on graph + embedding signals) and the caller LOUDLY reports the unbounded render."
  [ctx]
  (when-let [report (:description-query-truncation ctx)]
    (fn [q] (not (:truncated? (report q))))))

(defn bounded-inference-query
  "CC-22b (contract ParentInferenceQuery): render a target's parent-inference
   query at the signature seam.

   LEGACY (empty claim set — every production target today): delegates to
   `build-parent-inference-signature`, BYTE-IDENTICALLY. Behavior-neutral
   until migration day.

   CLAIM-BACKED: renders the largest global support-rank PREFIX of the claim
   set (tie-break :claim-id; first-overflow stop) whose one-pass render fits
   the configured budget. Exclusion is OBSERVABLE — the unrendered claim ids
   are returned AND logged (`::inference-query-claims-excluded`), never
   silently capped; every excluded claim stays durable in the claim set.

   Returns {:query :rendered-claim-ids :excluded-claim-ids :claim-backed?}.

   The budget predicate arrives as the `:query-fits?` option (the callers pass
   `(query-fits-fn context)`); with none, the render is unbounded and that is reported loudly.

   Public: the production callers are the consolidator's two hydration
   inference calls; tests exercise this seam with the banked real fixtures."
  ([body claims] (bounded-inference-query body claims nil))
  ([body claims {:keys [target-id query-fits?]}]
   (if (empty? claims)
     {:query (build-parent-inference-signature body)
      :rendered-claim-ids []
      :excluded-claim-ids []
      :claim-backed? false}
     (let [ranked (vec (consolidator-by-earned-support claims))
           fits? query-fits?
           kept-n (if fits?
                    (try
                      (loop [n 1]
                        (cond
                          (> n (count ranked)) (count ranked)
                          (fits? (claim-query-render (subvec ranked 0 n))) (recur (inc n))
                          :else (dec n)))
                      (catch Exception e
                        (u/log :ai.obney.orc.ontology.core.consolidator/inference-query-budget-unavailable
                               :target-id target-id
                               :reason :tokenizer-error
                               :error (.getMessage e))
                        (count ranked)))
                    (do (u/log :ai.obney.orc.ontology.core.consolidator/inference-query-budget-unavailable
                               :target-id target-id
                               :reason :colbert-not-on-classpath)
                        (count ranked)))
           kept (subvec ranked 0 kept-n)
           excluded (subvec ranked kept-n)]
       (when (seq excluded)
         (u/log :ai.obney.orc.ontology.core.consolidator/inference-query-claims-excluded
                :target-id target-id
                :rendered-claim-count (count kept)
                :excluded-claim-count (count excluded)
                :excluded-claim-ids (mapv :claim-id excluded)))
       {:query (claim-query-render kept)
        :rendered-claim-ids (mapv :claim-id kept)
        :excluded-claim-ids (mapv :claim-id excluded)
        :claim-backed? true}))))

(def behavioral-inference-threshold
  "Confidence threshold for the consolidator's behavioral inference call.
   Mirrors the classify-behaviors default. Distinct from
   parent-inference-threshold so the two retrieval surfaces can be tuned
   independently as the corpus matures."
  0.7)

(def behavioral-inference-top-n
  "How many top behaviors to stamp on the body. Three keeps the
   downstream display compact while giving the RLM researcher enough
   examples to triangulate."
  3)

(def ^:private permitted-delta-keys
  "The key set an operation may carry, DERIVED from `claim-delta` rather than
   restated, so the two cannot drift apart.

   This exists because the delta schema is an OPEN malli map. A drifted key —
   P-A observed a `:guard` where `:context-guard` belonged, once in 178
   operations — VALIDATES, rides through the command, lands on the event, and
   its data is then never read by anything. Silent. Rejecting the operation
   here is the only place that failure is visible at all."
  (into #{} (comp (map first) (remove #{:created-at :last-reinforced-at})) (m/children (m/schema schemas/claim-delta))))

(def ^:private operation-precedence
  "Which operation wins when a consolidation names the same claim twice.

   `:edit` outranks everything because CC-2 makes an edit a SUPERSET of a
   support — it reinforces AND rewords — so collapsing the `{:support, :edit}`
   pair P-A observed in 4 of 20 rows loses nothing at all. `:contradict`
   outranks a bare `:support` because withheld disagreement is the signal this
   corpus is thinnest on, and with the seed at 2 a single contradiction can no
   longer erase anything."
  {:edit 3 :contradict 2 :support 1})

(defn- collapse-operations
  "ONE CONSOLIDATION IS ONE OCCURRENCE.

   CC-2 applies deltas sequentially, so two operations naming the same claim
   increment its support twice from a single evidence window. That inflation
   feeds straight into CC-7's validation threshold and CC-9's enforcement
   weighting — a claim would earn the right to suppress behaviours by being
   mentioned twice in one paragraph. P-A measured this in 4 of 20 real rows.

   Keeps at most one operation per `:target-claim` (highest precedence, ties
   broken by the model's own last mention) and at most one `:add` per
   (kind, content) pair, and preserves the model's ordering otherwise."
  [ops]
  (let [indexed (vec (map-indexed vector ops))
        add-keep (:keep (reduce (fn [{:keys [seen keep]} [i op]]
                                  (let [k [(:kind op) (:content op)]]
                                    (if (contains? seen k)
                                      {:seen seen :keep keep}
                                      {:seen (conj seen k) :keep (conj keep i)})))
                                {:seen #{} :keep #{}}
                                (filter (fn [[_ op]] (= :add (:operation op))) indexed)))
        other-keep (->> indexed
                        (filter (fn [[_ op]] (not= :add (:operation op))))
                        (group-by (fn [[_ op]] (:target-claim op)))
                        (map (fn [[_ group]]
                               (first (last (sort-by (fn [[i op]]
                                                       [(get operation-precedence (:operation op) 0) i])
                                                     group)))))
                        (into #{}))
        keep (into add-keep other-keep)]
    (mapv second (filter (fn [[i _]] (contains? keep i)) indexed))))

(defn- ->enum-keyword
  "Coerce ONE enum-valued field from the wire.

   The reflection arrives as structured JSON, so its enums come back as STRINGS
   — the live model answers `{:operation \"support\"}` where the schema declares
   `:support`. This is the wire boundary and it belongs here rather than in the
   schema, because the schema is also what documents the value the rest of the
   system passes around.

   A LIVE-QA FINDING, and the reason a stub is never sufficient: every stubbed
   test in this repo hands the consolidator keywords, so the whole contract
   suite was green while the real model's every operation was being rejected as
   malformed. Tolerates `\"support\"`, `\":support\"` and `:support` alike;
   anything else is left untouched so the schema rejects it."
  [v]
  (cond
    (keyword? v) v
    (string? v)  (let [s (str/trim v)]
                   (if (str/blank? s) nil (keyword (str/replace s #"^:" ""))))
    :else v))

(defn- coerce-proposal
  "Normalise one proposed operation off the wire before it is validated."
  [op]
  (cond-> op
    (contains? op :operation) (update :operation ->enum-keyword)
    (contains? op :kind)      (update :kind ->enum-keyword)))

(defn prepare-operations
  "Turn the reflection's proposed operations into dispatchable claim deltas.

   Five things happen here, and none of them can be done by a prompt:

   0. WIRE ENUMS ARE COERCED to keywords (see `->enum-keyword`).
   1. UNKNOWN KEYS ARE REJECTED (see `permitted-delta-keys`).
   2. Malformed operations are rejected against `claim-operation-proposal`
      rather than reaching a command that would take them.
   3. `:kind` AND `:content` are FILLED from the named claim for non-`:add`
      operations. The model is not asked to restate the kind or the wording of a
      claim it is only reinforcing — and observably does not — while
      `claim-delta` requires both.
   4. Operations are COLLAPSED per target claim (see `collapse-operations`).

   Finally the episodes are attached IN CODE from the evidence window — the
   model is never asked for occurrence ids, which is what keeps id fabrication
   at zero. An operation that arrived carrying its own episodes (a mechanical
   writer rather than the reflection LLM) keeps them.

   `basis` is what the deltas rest on: `:judged-occurrences` (the default) when the window
   holds a judged run, `:observed-runs` when it holds none.

   Returns `{:deltas [...] :rejected [{:operation .. :reason ..} ...]}`."
  ([operations claims episodes]
   (prepare-operations operations claims episodes :judged-occurrences))
  ([operations claims episodes basis]
  (let [by-id (into {} (map (juxt :claim-id identity)) claims)
        rejected (volatile! [])
        reject! (fn [op reason] (vswap! rejected conj {:operation op :reason reason}) nil)
        normalized
        (into []
              (keep (fn [raw]
                      (let [op (when (map? raw) (coerce-proposal raw))]
                        (cond
                          (not (map? raw))
                          (reject! raw :not-a-map)

                          (seq (remove permitted-delta-keys (keys op)))
                          (reject! op :unknown-keys)

                          (not (m/validate claim-operation-proposal op))
                          (reject! op :malformed-operation)

                          :else
                          (let [add? (= :add (:operation op))
                                target (:target-claim op)
                                claim (get by-id target)
                                kind (or (:kind op) (:kind claim))
                                content (or (not-empty (str/trim (str (:content op))))
                                            (:content claim))]
                            (cond
                              (and add? (nil? (:kind op)))
                              (reject! op :add-without-kind)

                              (and add? (nil? content))
                              (reject! op :add-without-content)

                              (and (not add?) (str/blank? (str target)))
                              (reject! op :missing-target-claim)

                              (or (nil? kind) (nil? content))
                              (reject! op :unresolvable-target-claim)

                              :else
                              (cond-> (assoc op :kind kind :content content)
                                add? (dissoc :target-claim))))))))
              operations)]
    {:deltas (mapv (fn [op]
                     (assoc op
                            :episodes (vec (or (seq (:episodes op)) episodes))
                            :from-legacy-corpus (boolean (:from-legacy-corpus op))
                            :evidence-basis basis))
                   (collapse-operations normalized))
     :rejected @rejected})))

(def ^:private max-episodes-per-delta
  "How many of the evidence window's occurrences ride on one delta.

   The window itself is bounded by the evidence token budget (PR-1; formerly
   the 500-event `recent-window-size` cap). Filing every windowed occurrence on
   every claim on every consolidation would grow `:supporting-episodes`
   without bound — CC-2's fold appends without de-duplicating, and it is not
   this slice's to change — which is the same unbounded-growth defect CC-13
   found in the injection sidecar, relocated into the claim set. The most
   RECENT occurrences are kept: they are the ones a reader would re-examine and
   the ones most likely to still resolve against judge evidence."
  50)

(defn- occurrence-pair
  "The HP-2 `[sheet-id tick-id]` occurrence pair for one observation.

   Prefers `:source-*`: a bookend's own `:sheet-id` is the EPHEMERAL Phase-2
   sheet, a domain disjoint from the classified HOST sheet, and a static
   task-shape's sheet-id is shared across every turn — the tick is what makes
   the reference resolvable. That is the SJ-1 join lesson, and getting it wrong
   here would hand CC-4's guard occurrences it can never ground."
  [ev]
  (let [s (or (:source-sheet-id ev) (:sheet-id ev))
        t (or (:source-tick-id ev) (:tick-id ev))]
    (when (and (uuid? s) (uuid? t)) [s t])))

(defn occurrence-score-totals
  "Accumulate judge scores without retaining their feedback or other payloads."
  [totals {:keys [sheet-id tick-id score]}]
  (if (number? score)
    (update totals [sheet-id tick-id]
            (fn [[sum n]] [(+ (or sum 0.0) score) (inc (or n 0))]))
    totals))

(defn winning-shape-reducer
  "Retain the last successful fingerprint per requested campaign in durable
   order. A campaign with only failed bookends is present with a nil shape.
   Only a missing entry may be supplied by the legacy replay."
  [pairs]
  (fn [by-pair {:keys [source-sheet-id source-tick-id status tree-fingerprint]}]
    (let [pair [source-sheet-id source-tick-id]]
      (cond
        (not (contains? pairs pair)) by-pair
        (= :success status) (assoc by-pair pair tree-fingerprint)
        (contains? by-pair pair) by-pair
        :else (assoc by-pair pair nil)))))

(defn classified-baseline
  "Count all assignments and all their execution outcomes. The prompt only
   shows the latest outcome per occurrence. Repeated assignments of the
   same occurrence must not multiply either outcomes or judge scores."
  [assignments executions scores]
  (let [pairs (into #{} (map (juxt :source-sheet-id :source-tick-id)) assignments)
        outcomes (mapcat executions pairs)
        totals (frequencies (map :status outcomes))
        judged (mapcat scores pairs)]
    (cond-> {:total-assignments (count assignments)
             :success-count (get totals :success 0)
             :failure-count (get totals :failure 0)
             :distinct-tree-shapes (count (into #{} (keep :tree-fingerprint) outcomes))}
      (seq judged)
      (assoc :judge-averages
             (into {}
                   (map (fn [[judge entries]]
                          [judge (/ (reduce + 0.0 (map :score entries)) (double (count entries)))]))
                   (group-by :judge-name judged))))))

(defn evidence-window-episodes
  "The occurrences this consolidation reasoned over, oldest first, deduped and
   capped. This is what CC-4's guard resolves against judge evidence."
  [recent-events]
  (->> recent-events
       (keep occurrence-pair)
       distinct
       vec
       (take-last max-episodes-per-delta)
       vec))

(defn render-claim-set
  "The numbered pool, ONE LINE PER CLAIM, quoted, in the delta's own
   vocabulary. See the four load-bearing prompt elements above: this rendering
   alone eliminated three of the four failure shapes P-A observed."
  [claims]
  (if (empty? claims)
    "(this target has no claims yet — the set is empty)"
    (->> claims
         (map-indexed
           (fn [i c]
             (str (inc i) ". "
                  "claim-id=" (pr-str (:claim-id c)) " "
                  "kind=" (pr-str (:kind c)) " "
                  "support=" (:support c) " "
                  "content=" (pr-str (:content c)))))
         (str/join "\n"))))

(defn legacy-knowledge?
  "Whether a description body holds knowledge: a capability, a strength, a weakness, a
   representative use or a guard. A body that holds none, such as the graph metadata of a
   target that has no claims yet, is not a whole body to convert."
  [body]
  (boolean (some #(seq (get body %)) [:capabilities :strengths :weaknesses :representative-uses :avoid-when])))

(defn legacy-body->claim-deltas
  "Every insight a whole-body description holds, expressed as `:add` deltas: the body's
   sections mapped onto the claim kinds `assemble-body` assembles them back out of.

   `basis` is what the knowledge rests on: `:authored` for a seed the baseline corpus
   recorded and nobody has changed, which is born validated and enforces as the whole body
   did, and `:legacy-corpus` (the default) for any other body, which is visible and does
   not enforce until it is reinforced by judged occurrences. A mint records a body it was
   given on the basis its provenance gives: `:authored` for a human, `:agent-minted` for the
   researcher, whose claims are candidates that cannot validate by themselves.

   Each delta is dated: a strength or a weakness by its `:first-observed-at` (and its `:last-reinforced-at`, when the body states one), and every
   other entry by the earliest date the body holds. A confidence is never carried, because
   a claim's confidence is derived from its support."
  ([body] (legacy-body->claim-deltas body :legacy-corpus))
  ([body basis]
   (let [earliest (first (sort (keep :first-observed-at (concat (:strengths body) (:weaknesses body)))))
         add (fn [kind content guard recommendation observed reinforced]
               (when-not (str/blank? (str content))
                 (let [created (or observed earliest)]
                   (cond-> {:operation :add
                            :kind kind
                            :content (str content)
                            :context-guard guard
                            :recommendation recommendation
                            :episodes []
                            :from-legacy-corpus (= :legacy-corpus basis)
                            :evidence-basis basis}
                     created (assoc :created-at created)
                     (and created reinforced) (assoc :last-reinforced-at reinforced)))))]
     (vec (concat
            (keep #(add :capability % nil nil nil nil) (:capabilities body))
            (keep #(add :representative-use % nil nil nil nil) (:representative-uses body))
            (keep #(add :guard % nil nil nil nil) (:avoid-when body))
            (keep #(add :strength (:trait %) (:good-when %) (:recommended-pattern %) (:first-observed-at %) (:last-reinforced-at %))
                  (:strengths body))
            (keep #(add :weakness (:trait %) (:avoid-when %) (:recommended-alternative %) (:first-observed-at %) (:last-reinforced-at %))
                  (:weaknesses body)))))))

(defn minted-behavior-id
  "The identifier a mint gives the behavior named `name` under `parent-behavior`: stable, so
   minting it again lands at the same target."
  [name parent-behavior]
  (java.util.UUID/nameUUIDFromBytes (.getBytes (str "mint:" name ":" parent-behavior) "UTF-8")))

(defn minted-behavior-body
  "The body a mint records for a behavior: the given `body` stating its scope, and its parent
   behavior when it has one."
  [body parent-behavior]
  (cond-> (assoc body :scope :behavioral-subtree)
    parent-behavior (assoc :parent-behavior parent-behavior)))

(defn seed-refusal
  "The `incorrect` anomaly that refuses a seed whose body is not a description body, or nil.
   The anomaly carries the schema's explanation."
  [granularity {:keys [target-id body]}]
  (when-let [explained (m/explain schemas/description-body body)]
    {:cognitect.anomalies/category :cognitect.anomalies/incorrect
     :cognitect.anomalies/message "A seed's body is a description body"
     :granularity granularity
     :target-identifier target-id
     :error/explain (me/humanize explained)}))

(defn mint-source-refusal
  "The `incorrect` anomaly that refuses a mint whose sources disagree, or nil when they agree. A
   harvested mint names the tree class it is harvested from, a mint that names a tree class is
   a harvest, and a harvest is never made for a researcher's logical action. A harvest copies
   its class's claims and every other mint records claims on the basis its provenance gives, so
   a disagreement would record claims on a basis neither source supports."
  [provenance harvested-from-tree-class logical-action-identity]
  (when-let [message (cond
                       (and harvested-from-tree-class logical-action-identity)
                       "A harvest is never made for a researcher's logical action"

                       (and (= :harvested provenance) (nil? harvested-from-tree-class))
                       "A harvested mint names the tree class it is harvested from"

                       (and harvested-from-tree-class (not= :harvested provenance))
                       "A mint that names a source tree class has harvested provenance")]
    (cond-> {:cognitect.anomalies/category :cognitect.anomalies/incorrect
             :cognitect.anomalies/message message
             :provenance provenance}
      harvested-from-tree-class (assoc :harvested-from-tree-class harvested-from-tree-class)
      logical-action-identity (assoc :logical-action-identity logical-action-identity))))

(def ^:private seed-bodies
  "The bodies of the seeds the baseline corpus records, by target identifier: node types, the
   structural tree classes (also recorded as tree fingerprints), the behavior parents and the
   behavior children a mint records."
  (delay
    (merge (into {} (map (juxt :target-id :body))
                 (concat (read-seeds "seeds/node-types.edn")
                         (read-seeds "seeds/tree-classes.edn")
                         (read-seeds "seeds/behavioral-subtrees.edn")))
           (into {} (map (fn [{:keys [name parent-behavior body]}]
                           [(minted-behavior-id name parent-behavior) (minted-behavior-body body parent-behavior)]))
                 (read-seeds "seeds/behavioral-subtree-children.edn")))))

(defn seed-body
  "The body the baseline corpus records for the seed `target-id`, or nil when the corpus has no
   such seed."
  [target-id]
  (get @seed-bodies target-id))

(defn conversion-timestamp
  "The timestamp of the command that records the claims a whole body converts to: the
   earliest date its deltas carry, else the epoch. It is a function of the body alone, so
   the claim identifiers derived from it are the same in every process."
  [deltas]
  (or (some->> (keep :created-at deltas) sort first
               (#(try (java.time.OffsetDateTime/parse %) (catch Exception _ nil))))
      (java.time.OffsetDateTime/ofInstant java.time.Instant/EPOCH java.time.ZoneOffset/UTC)))

(def orphan-request-grace-ms
  "How old an unanswered consolidation request must be before the sweep may
   declare it dead. Bounds the false-positive window for a consolidation
   that is legitimately STILL RUNNING: the executor's default 300,000 ms
   deadline times the retry budget (1 + reflection-max-retries attempts)
   plus the inter-attempt delays is < 21 minutes, so 30 minutes is past any
   wall-clock a live reflection can still be inside. Overridable per
   context via :orphan-grace-ms (tests) or per call via :older-than-ms."
  (* 30 60 1000))

;; --- Read models ---

(defn harvested-tree-class-tag
  "Stable event-store tag identifying a `:ontology/behavioral-subtree-
   minted` event as the harvested mint FOR `class-id`. Tag values must be
   UUIDs (event-store-v3), so a non-UUID class-id is not native here —
   class-ids ARE UUIDs, but the derivation still goes through a stable hash
   (matching the idiom `commands.clj`'s other `:description-target` tags
   use) so the emit site (`mint-behavioral-subtree`) and every reader
   (`harvest.clj`'s `already-harvested?`) compute the SAME tag value from
   ONE derivation, never two independently-computed hashes that could
   drift apart."
  [class-id]
  [:harvested-tree-class
   (java.util.UUID/nameUUIDFromBytes
    (.getBytes (str "harvested-tree-class:" class-id) "UTF-8"))])

(def description-events
  "C-2: events that affect the Living Description read model.

   One event type per granularity (node-type, node-instance, tree-fingerprint).
   Append-only — each event is a new version of the target's description;
   the projection maintains both 'current' (latest body) and 'history'
   (chronological vector of all versions)."
  (names/name-types :living-description/node-type-description-updated
               :living-description/node-instance-description-updated
               :living-description/tree-description-updated))

(def claim-events
  "CC-1 (ADR 0021): events that affect the CLAIM side of the Living
   Description read model.

   Claims live in the same versioned read model as descriptions because
   they hang off the same (granularity, target-identifier) key — the
   spec's `LivingDescription.claims` relationship. Keeping them in one
   projection means one rebuild, and means a target's claim set and its
   assembled body can never drift into separate cache generations."
  (names/name-types :living-description/claim-deltas-recorded
                    :living-description/claims-copied))

(def lifecycle-events
  "ORC's own lifecycle decisions about description targets: the merge of one target into
   another of the same granularity, and the deletion of a target with every claim it holds.
   They are read by the description fold and count in a target's claim-set version, but they
   are not learning decisions whose writes `learning-operations` builds."
  (names/name-types :living-description/targets-merged
                    :living-description/target-deleted))

(def metadata-events
  "A learning decision that states a target's place in the graph and its name: its scope,
   parents, compositions and domain label (see `schemas/target-metadata-keys`), and the label
   of its concept. It states no claim, so it does not advance the claim-set version. The
   description fold carries what it states in the target's current description, which is
   where a claim assembly carries the same keys forward from."
  (names/name-types :living-description/target-metadata-set))

(def claim-set-events
  "The events that advance a target's claim-set version: its claim deltas and the lifecycle
   decisions that move or remove its claims."
  (set/union claim-events lifecycle-events))

(defmulti descriptions*
  "Apply an event to the Living Description read-model state."
  (fn [_state event] (names/canonical-name (:event/type event))))

(defmethod descriptions* :default [state _] state)

(defn- apply-description-event
  "Generic projection: the event has :target-type (granularity), :target-id
   (granularity-specific key), :body (the description body), :recorded-at.
   Replaces :current with the new body; appends a versioned entry to :history."
  [state event]
  (let [granularity (:target-type event)
        target-id (:target-id event)
        body (:body event)
        recorded-at (:recorded-at event)
        history-entry {:body body
                       :recorded-at recorded-at
                       :event-id (:event/id event)}]
    (-> state
        (assoc-in [granularity target-id :current] body)
        (update-in [granularity target-id :history]
                   (fnil conj []) history-entry))))

(defmethod descriptions* :living-description/node-type-description-updated [state event]
  (apply-description-event state event))

(defmethod descriptions* :living-description/node-instance-description-updated [state event]
  (apply-description-event state event))

(defmethod descriptions* :living-description/tree-description-updated [state event]
  (apply-description-event state event))

(def ^:private confidence-support-scale
  "`k` in the derived-confidence curve `c(s) = s / (s + k)`. See
   `derive-confidence` for why the curve, and why k = 3."
  3)

(def ^:private enforcement-confidence-floor
  "The derived confidence a claim must reach before it is allowed to ENFORCE.

   0.6 is not a new number invented here: it is the waypoint `derive-confidence`
   is already calibrated around and the one CC-9's guard strength is specified
   against. Naming it makes the coupling explicit instead of leaving two
   literals to agree by coincidence."
  6/10)

(def ^:private validation-support-threshold
  "The spec's `validation_support_threshold` — the net support at which a claim
   that has post-guard evidence earns `:validated`. **It is 5.**

   DERIVED, NOT PLUCKED. It is the least integer support whose derived
   confidence clears `enforcement-confidence-floor`:

       c(s) >= f   <=>   s/(s+k) >= f   <=>   s >= f*k/(1-f)
       f = 0.6, k = 3  ->  s >= 4.5  ->  s = 5,  and c(5) = 0.625

   so `:status = :validated` implies `confidence >= 0.6` BY CONSTRUCTION, for
   whatever k the curve is ever re-calibrated to. The alternative — a literal 5
   sitting next to a literal 3 — makes that implication true today and silently
   false after the first tuning.

   WHY 0.6 IS THE RIGHT PLACE TO PUT THE LINE, which is where the judgement
   actually lives. Support is NET (corroborations minus contradictions, CC-2),
   so s = 5 means 'five more episodes agreed than disagreed', not 'five
   episodes were seen'.

   - LOWER (s = 3, c = 0.50) is precisely even odds — the state in which a
     claim must NOT be acting on retrieval. The forensic behind ADR 0021 found
     low-episode hypotheses to be the noisiest signal in the corpus; a
     threshold of 3 sits inside that noise, and under ADR 0022 a negative claim
     is a suppression lever, so the cost of a false positive is a muted
     behavior rather than a wrong sentence in a prompt.
   - HIGHER (s = 7, c = 0.70) means nothing enforces until a target has been
     consolidated seven net times. Consolidation is low-frequency by design, so
     that is the loop learning and never being permitted to act — the
     protection-induced starvation ADR 0021 exists to end, arriving as a
     threshold instead of as a whole-body validator.
   - AT 5 a thinly-corroborated claim stays fully VISIBLE to the model (it is
     still in the assembled body, still ranked by support, still readable via
     `get-claims`) and cannot mute anything. Visibility and enforcement are
     separated, which is the whole point of the status field.

   WHERE THAT SEPARATION IS ACTUALLY ENFORCED (CC-9a). Until CC-9a it was not:
   this docstring asserted it while `assemble-body` filtered on `:kind` alone,
   so an unproven guard reached EL-5's penalty through the body like any other.
   The threshold is now honoured at ONE seam — EL-2's `enrich-candidate-evidence`
   (ontology `interface`), which stamps the candidate with the
   `get-enforcing-claims` subset for `domain-penalty/avoid-strings` to read
   while `:avoid-when`/`:weaknesses` keep carrying everything for the render.
   A number that nothing reads is not a threshold; if that stamp is ever
   removed, this paragraph is false again.

   NOT A DEADBAND. Promotion and demotion share this one number, because the
   spec declares one threshold and a symmetric pair of transition edges. A
   claim oscillating across exactly 5 therefore flips status. Accepted rather
   than papered over: support moves only on consolidation events, which are
   rare, and a hysteresis band would be a second calibrated number the spec
   does not have and nothing has yet measured a need for."
  (long (Math/ceil (double (/ (* enforcement-confidence-floor confidence-support-scale)
                              (- 1 enforcement-confidence-floor))))))

(def ^:private initial-claim-support
  "The spec's `config.initial_claim_support`. A newly-added claim is seeded
   ABOVE the retirement floor. Support is EARNED from here: incremented by
   support/edit, decremented by contradict, and a claim retires only when a
   contradiction lands on support <= 1 (all CC-2).

   WHY 2 AND NOT 1. At a seed of 1 the very first `:contradict` retires a
   brand-new claim outright, which contradicts ADR 0021's own stated property
   that *no single consolidation and no single judgement can erase accumulated
   knowledge*. That is not theoretical: the CC-5 prototype (P-A) replayed the
   real reflection contract over 20 real consolidations and watched ONE
   consolidation retire SIX of a target's twelve claims in a single fold —
   because that evidence window happened to be all successes, so the model
   contradicted every negative claim at once. Two of those six had already been
   adjudicated as genuinely present. Anti-recency had re-entered through
   `:contradict`, wearing a different hat from the whole-body validator ADR
   0021 retired.

   At 2, one contradiction takes a fresh claim to 1 — visible, weakened, no
   longer enforcing — and a SECOND retires it. That is what \"accumulated
   contradiction\" means, and it is ExpeL's measured design (insights start at
   importance 2; removal requires accumulation).

   Consequence accepted deliberately: under CC-3's `c(s) = s/(s+k)` with k=3, a
   fresh claim now displays at 0.40 confidence rather than 0.25 and needs three
   further supports to validate rather than four. CC-7's threshold is DERIVED
   from the confidence floor, not from this seed, so it is unaffected."
  2)

(defn- claim-id-for
  "Deterministic identity for the claim created by the delta at `idx` of
   `event`. Derived from the recording event's id, which is permanent, so
   a rebuild from the log reproduces byte-identical claim ids — and so a
   later delta can name this claim by string as the spec's
   `ClaimDelta.target_claim` requires.

   An event recorded with `:claim-ids` carries the identity its handler derived before
   the commit, and that identity wins. An event without one keeps the identity the
   event's own id gives, so every earlier recording folds exactly as it did."
  [event idx]
  (or (get (:claim-ids event) idx)
      (str (:event/id event) "#" idx)))

(def ^:private authored-basis
  "The spec's `EvidenceBasis.authored` — designer-written corpus knowledge.

   Named once because THREE spec constructs compare against this exact value
   (`ValidateAuthoredClaimAtCreation`, the `evidence_basis != authored`
   precondition of `DemoteUnderSupportedClaim`, and the widened
   `OnlyValidatedClaimsEnforce`). Three literal keywords agreeing by
   coincidence is how the exemption would half-disappear under a rename."
  :authored)

(def ^:private unjudged-bases
  "The evidence bases of a delta that rests on nothing a judge scored: runs no judge scored
   (`:observed-runs`) and a behavior the researcher minted from its own reasoning
   (`:agent-minted`). Their episodes are counted on the claim apart (`:observed-episodes`) and
   never as post-guard evidence, so such a claim gains support and cannot validate by itself."
  #{:observed-runs :agent-minted})

(defn- authored?
  "CC-9d: does this claim rest on AUTHORSHIP rather than on accrual?

   Reads the claim's own durable `:evidence-basis`, never a delta's — a claim's
   basis is set at creation and an edit preserves it, so a later delta cannot
   argue its way into (or out of) the exemption."
  [claim]
  (= authored-basis (:evidence-basis claim)))

(defn- add-claim
  "Apply an `:add` delta: create a claim carrying the episodes that produced it.
   `recorded-at` comes off the event (the command handler stamped it), never
   from a clock read inside the fold — a fold that reads the wall clock does not
   rebuild to the same state.

   CC-9d: `:evidence-basis` is recorded here and ONLY here — the spec's 'set at
   CREATION only'. It is stored verbatim from the delta (`nil` when the delta
   declared nothing) rather than normalised through the guard's
   `declared-basis`, so `nil` keeps meaning 'declared nothing' on the claim,
   which is exactly the optionality the spec's `evidence_basis: EvidenceBasis?`
   carries.

   STATUS AT CREATION is `:candidate` — EXCEPT for an authored basis, which is
   BORN `:validated` (spec `ValidateAuthoredClaimAtCreation`). A curated guard
   must enforce at full strength from day one; seeding it as a candidate would
   silently disarm the proven regression corpus at the moment of seeding.

   This is deliberately NOT routed through `with-earned-status`. The two paths
   stay distinct for the reason that function's docstring gives — so that
   raising `initial-claim-support` could never quietly mint pre-validated claims
   — and CC-9d does not weaken that: the ONLY thing that mints a validated claim
   here is an explicit, auditable declaration of authorship, which the
   consolidator forbids the reflection LLM from making."
  [claims delta claim-id recorded-at]
  (let [basis (:evidence-basis delta)]
    (conj (or claims [])
          (cond-> {:claim-id               claim-id
           :kind                   (:kind delta)
           :content                (:content delta)
           :context-guard          (:context-guard delta)
           :recommendation         (:recommendation delta)
           :support                initial-claim-support
           :status                 (if (= authored-basis basis) :validated :candidate)
           :supporting-episodes    (vec (:episodes delta))
           :contradicting-episodes []
           :legacy-provenance      (boolean (:from-legacy-corpus delta))
           :evidence-basis         basis
           :created-at             (or (:created-at delta) recorded-at)
           :updated-at             (or (:last-reinforced-at delta) (:created-at delta) recorded-at)}
            (contains? unjudged-bases basis)
            (assoc :observed-episodes (count (:episodes delta)))))))

(defn- post-guard-episode-count
  "The spec's `post_guard_episode_count(claim)` — how many of this claim's
   supporting occurrences were RESOLVED against real judge evidence by CC-4's
   evidence guard.

   Every delta that reaches this fold has already passed the guard, so the
   question is not whether an episode was checked but whether the claim rests
   on any checked episode AT ALL. CC-4's `:from-legacy-corpus` arm is the
   discriminator: a legacy delta naming no occurrence is admitted by DECLARED
   PROVENANCE rather than by resolved judge evidence, contributes no episode
   here, and therefore contributes nothing that can validate.

   That is the second property this slice exists for, and it is not
   bureaucracy. Pre-guard evidence has unknown starvation content BY
   DEFINITION — CC-4 measured three starved judgements in a small historical
   corpus, one of which scored 1.0 while reasoning 'assuming the document
   exists…' against an empty input context. A backfilled claim may be visible,
   well-supported and sorted high, and still must not be able to suppress a
   behavior on the strength of evidence nobody can re-examine."
  [claim]
  (max 0 (- (count (remove nil? (:supporting-episodes claim)))
            (or (:observed-episodes claim) 0))))

(defn- earned-status
  "The spec's `ValidateWellSupportedClaim` rule AND its `validated ->
   candidate` transition edge, expressed as ONE total function of the claim's
   own state.

   Written as a recomputation rather than as two mutating branches, for three
   reasons:

   1. BOTH EDGES ARE DECLARED, so enforcement is continuously earned rather
      than granted once. A claim whose support decays back below the threshold
      returns to candidate — it does not keep a privilege it no longer merits.
   2. IT IS THE ONLY SHAPE IN WHICH NO THIRD STATUS IS REACHABLE. The range of
      this function is literally `#{:candidate :validated}`, so a future
      operation added to the fold cannot invent a status by forgetting a
      check.
   3. A REBUILD FROM THE LOG MUST REPRODUCE IT. Status derived from the
      claim's own support and episodes — both of which are themselves folded
      from permanent events — cannot drift from the events that produced them.

   The apparent asymmetry (promotion needs post-guard evidence, demotion is
   governed by support alone) is not one: `:supporting-episodes` never shrinks,
   because a contradiction files onto `:contradicting-episodes` instead, so the
   post-guard condition is monotone once satisfied.

   CC-9d ADDS ONE ARM: an AUTHORED claim is validated at every support level.
   That is the spec's `evidence_basis != authored` precondition on
   `DemoteUnderSupportedClaim`, expressed in the same total-function shape
   rather than as a branch bolted onto the demotion path — the range is still
   literally `#{:candidate :validated}`, and the exemption is still a pure
   function of the claim's own durable state.

   IT IS NOT IMMORTALITY, and the distinction matters. This function decides
   STATUS, not existence. Contradiction still decrements the claim's support on
   every disagreement, and `apply-claim-delta`'s retirement arm still removes it
   outright when that support is exhausted — the spec's own stated erosion path
   for authored knowledge. What authorship buys is that a curated guard is not
   quietly disarmed by sitting at a support number that was never a threshold
   count for it in the first place."
  [claim]
  (if (or (authored? claim)
          (and (>= (or (:support claim) 0) validation-support-threshold)
               (pos? (post-guard-episode-count claim))))
    :validated
    :candidate))

(defn- with-earned-status
  "Re-derive `:status` after an operation that changed a claim's support —
   the spec rule's `when: ClaimSupportChanged` trigger.

   `:add` deliberately does NOT route through here. A brand-new claim is
   `:candidate` by construction (CC-1), creation is not a support change, and
   keeping the two paths distinct means raising `initial-claim-support` could
   never quietly mint pre-validated claims."
  [claim]
  (assoc claim :status (earned-status claim)))

(def ^:private campaign-verdict-basis
  "RR-20: the evidence basis a shape claim's occurrence-corroboration
   reinforcement declares (`todo-processors/corroborate-worked-patterns-
   from-occurrence!`). Distinct from `authored-basis` above — a different
   axis (`reinforce-claim` below counts it; `earned-status`/`add-claim`
   never treat it specially)."
  :campaign-verdict)

(defn- reinforce-claim
  "CC-2, spec `ReinforceClaim`: a `:support` (or `:edit`) delta earns the
   claim one more unit of support and files the episode that earned it.
   The episodes are what make the support RESOLVABLE — a support count
   with no episodes behind it is an unfalsifiable number.

   CC-7: the earned support may cross the validation threshold, so status is
   re-derived here — after the episodes are filed, because the post-guard
   condition reads them.

   RR-20: when THIS delta declares `:evidence-basis :campaign-verdict`,
   `:verdict-corroborations` is incremented (defaulting an absent/nil prior
   value to 0) — the durable count of how many distinct RR-19 campaign
   verdicts have corroborated this shape. A
   `:support` delta that declares any OTHER (or no) basis leaves this field
   untouched — an ordinary re-emit of the same bookend is not a campaign
   verdict."
  [claim delta recorded-at]
  (cond-> (-> claim
              (update :support inc)
              (update :supporting-episodes (fnil into []) (:episodes delta))
              (cond-> (contains? unjudged-bases (:evidence-basis delta))
                (update :observed-episodes (fnil + 0) (count (:episodes delta))))
              (assoc :updated-at recorded-at)
              (with-earned-status))
    (= campaign-verdict-basis (:evidence-basis delta))
    (update :verdict-corroborations (fnil inc 0))))

(defn- edit-claim
  "CC-2, spec `ReinforceClaim` for `delta.operation = edit`: an edit
   reinforces AND rewords.

   `:kind` is MUTABLE and that is the point. The forensic behind ADR 0021
   found that rephrasings systematically migrate between description
   sections (weakness→guard, strength→capability); treating that as a new
   claim is how accumulated knowledge got lost. Here the claim keeps its
   identity, its provenance and every unit of support it earned, and only
   its wording moves.

   `:context-guard` / `:recommendation` are optional on the delta, so they
   are refreshed only when the delta actually SUPPLIES one — an edit that
   is silent about them must not erase what an earlier delta established.

   CC-9d — `:evidence-basis` IS ABSENT FROM THIS FUNCTION ON PURPOSE, and the
   omission is load-bearing rather than an oversight. The spec says the basis is
   set at CREATION only and that an edit PRESERVES it. That is the
   anti-laundering rule: `:edit` is precisely the operation the reflection LLM
   uses to reword a claim while it keeps its identity and its earned support, so
   an edit that also re-set the basis would let an ordinary rewording of a
   curated guard silently drop it out of enforcement into weaker
   earned-evidence accounting — at a moment nobody is watching. It cuts both
   ways: it also stops a delta asserting its way INTO the curated corpus after
   the fact.

   DO NOT ADD `:evidence-basis` TO THE `assoc` BELOW. If you do, the failure is
   not even loud: `reinforce-claim` re-derives `:status` BEFORE this `assoc`
   runs, so the claim would be left with a status derived from the OLD basis and
   a NEW basis recorded beside it — an internally inconsistent claim that
   violates `OnlyValidatedClaimsEnforce`. Guarded by
   `cc9d-authored-evidence-basis-test`, both directions."
  [claim delta recorded-at]
  (cond-> (-> (reinforce-claim claim delta recorded-at)
              (assoc :content (:content delta)
                     :kind    (:kind delta)))
    (some? (:context-guard delta))  (assoc :context-guard (:context-guard delta))
    (some? (:recommendation delta)) (assoc :recommendation (:recommendation delta))))

(defn- contradict-claim
  "CC-2, spec `ContradictClaim`: disagreement is RECORDED, not resolved by
   whoever wrote last. One unit of support is withdrawn and the episode
   that disagreed is filed on `:contradicting-episodes` — deliberately NOT
   on `:supporting-episodes`, so the two ledgers stay readable against each
   other.

   Only ever called when `support > 1`; at `<= 1` the claim retires
   instead (spec `RetireExhaustedClaim`), which is the complementary arm.

   CC-7: this is the DEMOTION edge. Withdrawn support can carry a claim back
   under the validation threshold, and when it does the claim stops enforcing
   immediately — while remaining present and visible, because demotion is not
   deletion."
  [claim delta recorded-at]
  (-> claim
      (update :support dec)
      (update :contradicting-episodes (fnil into []) (:episodes delta))
      (assoc :updated-at recorded-at)
      (with-earned-status)))

(defn- retire-claim
  "CC-2, spec `RetireExhaustedClaim` — the ONLY path by which a claim
   leaves the projection, and never a single consolidation's decision: it
   fires when accumulated contradiction has exhausted the support a claim
   earned over many episodes.

   The claim VANISHES from `:claims` (so nothing downstream has to filter
   tombstones out of an assembled body) and the retirement FACT is filed on
   `:retired-claims`, carrying the claim exactly as it stood — including
   the contradiction that finished it. Nothing is erased: the deltas that
   built the claim and the delta that retired it are both permanent in the
   log, and a rebuild reproduces this same retirement."
  [claim delta recorded-at]
  {:claim      (-> claim
                   (update :contradicting-episodes (fnil into []) (:episodes delta))
                   (assoc :updated-at recorded-at))
   :reason     :support-exhausted
   :retired-at recorded-at})

(defn- resolve-claim-index
  "Position of the claim named by `:target-claim`, or nil when this target
   has no such claim — the fold tolerance CC-1 established, which CC-2
   makes load-bearing rather than merely defensive: now that claims can
   retire, a delta naming a claim that has since left is a NORMAL
   occurrence, not an error."
  [claims delta]
  (let [target-id (:target-claim delta)]
    (first (keep-indexed (fn [i c] (when (= target-id (:claim-id c)) i)) claims))))

(defn- apply-claim-delta
  "Fold ONE delta into a target's claim NODE — a map of `:claims` and
   `:retired-claims`. Returns the node unchanged for anything it cannot
   apply; never throws.

   Deletion is absent by construction: no branch here removes a claim
   except `retire-claim`, and that one is reachable only through
   `:contradict` against an already-exhausted claim. A delta whose
   `:target-claim` names a claim this target does not have STAYS a no-op —
   resolving it must not become a throw, because the event it came from
   can never be unwritten."
  [node [idx delta] event recorded-at]
  (let [{:keys [claims]} node
        op  (:operation delta)
        pos (when (not= :add op) (resolve-claim-index claims delta))]
    (cond
      (= :add op)
      (update node :claims add-claim delta (claim-id-for event idx) recorded-at)

      (or (nil? pos) (not (contains? #{:support :edit :contradict} op)))
      node

      (= :support op)
      (update-in node [:claims pos] reinforce-claim delta recorded-at)

      (= :edit op)
      (update-in node [:claims pos] edit-claim delta recorded-at)

      (> (:support (nth claims pos)) 1)
      (update-in node [:claims pos] contradict-claim delta recorded-at)

      :else
      (let [claim (nth claims pos)]
        (-> node
            (assoc :claims (into (vec (subvec claims 0 pos)) (subvec claims (inc pos))))
            (update :retired-claims (fnil conj [])
                    (retire-claim claim delta recorded-at)))))))

(defn- derive-confidence
  "Confidence DERIVED from earned support, never asserted by an LLM. This is
   the property ADR 0021 keeps the field for: the number now means something
   because it is a function of how many episodes corroborated the claim minus
   how many contradicted it (`:support` already nets those — CC-2).

   The curve is `c(s) = s / (s + k)` with k = 3:

       s=1 → 0.25   s=2 → 0.40   s=3 → 0.50   s=5 → 0.63
       s=7 → 0.70   s=12 → 0.80  s=27 → 0.90  s→∞ → 1.0 (never reached)

   Why this shape, given it silently governs which traits R-Inject injects
   (`format-seed-body` sorts by :confidence and keeps only the top two per
   candidate) and, after CC-9, how hard a guard suppresses retrieval:

   1. BOUNDED AND MONOTONE BY CONSTRUCTION, not by clamping. s/(s+k) is in
      (0,1) and strictly increasing for every s > 0, so
      `DescriptionConfidenceIsBounded` cannot be violated by any support value
      the fold can produce, and a `max`/`min` clamp — which would silently
      flatten a mis-scaled curve into a plateau and hide the bug — is not
      needed. (A defensive clamp is still applied, but it is dead code for
      every reachable support; see below.)

   2. CONCAVE — the second episode is worth far more than the twentieth. Ten
      repetitions of the same episode is not ten times the knowledge one gave;
      an unbounded or linear curve would let a chatty target out-shout a
      well-corroborated quiet one purely on volume.

   3. NEVER 1.0. No finite pile of episodes proves a claim about a
      probabilistic system. A curve that saturates at exactly 1 invites
      downstream code to treat a claim as a fact.

   4. THE CALIBRATION (k = 3) is where the judgement is, so state it plainly:
      k is the support at which confidence is 0.5 — 'three independent
      corroborations is even odds'. It puts a single-episode claim at 0.25,
      comfortably below anything that reads as advice, and crosses 0.6 at
      s = 5. A smaller k (k=1: one episode → 0.5) would let the
      single-episode hypotheses ADR 0021's forensic found to be the noisiest
      signal in the corpus dominate the R-Inject top-two. A larger k (k=10)
      would leave a genuinely well-established claim below 0.5 after a month
      of episodes and effectively mute the loop.

   NOTE ON THE 0.6 NUMBER: the brief describes 0.6 as R-Inject's 'display
   floor'. Read against the code, R-Inject's 0.6 (`min-seed-score` in
   orc-service `todo_processors.clj`) is a RERANK-SCORE floor on candidates,
   not a confidence floor — confidence there governs RANK (top-two per
   candidate), not admission. The curve is nonetheless calibrated so 0.6 is a
   meaningful waypoint (s=5), because CC-9's guard strength is specified
   against it."
  [support]
  (let [s (double (max 0 (or support 0)))]
    (-> (/ s (+ s (double confidence-support-scale)))
        (max 0.0)
        (min 1.0))))

(defn- claim-contents
  "The de-duplicated contents of every claim of `kind`, best-supported first —
   the shape the string-vector body sections take."
  [ranked-claims kind]
  (into [] (comp (filter #(= kind (:kind %))) (map :content) (distinct))
        ranked-claims))

(def ^:private inline-fn-placeholder
  "The literal `sanitize-tree-for-events` (G6, `rlm_tree_executor.clj`)
   writes in place of an already-compiled `:code` node's `:fn` before the
   tree becomes an event — a placeholder where the runnable logic was. A
   pattern carrying this text cannot be adopted (ADOPT requires runnable
   code), so it declares no bindings either: advertising a rebind for logic
   that is not there would be worse than advertising nothing."
  "<inline-fn>")

(defn- pattern-tree-node?
  [x]
  (and (vector? x) (keyword? (first x))))

(defn- pattern-node-opts
  "The first map among a node's args — every node type that carries
   `:reads`/`:writes`/`:keys` (`:llm`, `:code`, `:chunk-document`,
   `:aggregate`, `:map-each`, `:final`) puts it there; `:sequence` and
   `:parallel` have none."
  [args]
  (first (filter map? args)))

(defn- pattern-node-children
  "A node's child tree nodes, in source order — every arg that is itself a
   parseable tree node. Covers `:sequence`/`:parallel` (all args are
   children) and `:map-each` (opts, then one child) uniformly."
  [args]
  (filterv pattern-tree-node? args))

(defn- flatten-pattern-nodes
  "Every node in the tree, tree order, depth-first parent-before-children —
   the same left-to-right order the source text itself reads in."
  [node]
  (when (pattern-tree-node? node)
    (let [[node-type & args] node]
      (cons {:node-type node-type :opts (pattern-node-opts args)}
            (mapcat flatten-pattern-nodes (pattern-node-children args))))))

(defn- pattern-code-placeholder?
  [{:keys [node-type opts]}]
  (and (= :code node-type) (= inline-fn-placeholder (:fn opts))))

(defn- fold-pattern-bindings
  "Walk `nodes` in tree order, threading forward the set of keys WRITTEN so
   far: a node's `:reads` count as the pattern's external inputs only for
   the keys not already in that set (an earlier node's output, not an
   outside input). `:writes` accumulates every key written, in order.
   `:final`'s `:keys` become `:outputs`."
  [nodes]
  (reduce
   (fn [{:keys [written reads writes] :as acc} {:keys [node-type opts]}]
     (let [
           node-reads  (vec (distinct (concat (when-let [from (:from opts)] [from])
                                              (:reads opts))))
           node-writes (some-> (:writes opts) vec)
           external    (remove written node-reads)]
       (cond-> (assoc acc
                      :written (into written node-writes)
                      :reads   (into reads (remove (set reads) external))
                      :writes  (into writes node-writes))
         (= :final node-type) (assoc :outputs (some-> (:keys opts) vec)))))
   {:written #{} :reads [] :writes [] :outputs nil}
   nodes))

(defn pattern-key-bindings
  "Derive a pattern's declared key bindings from its EXACT source text (a
   `:recommended-pattern` / `:generated-tree-source` string): `:reads` — the
   keys the pattern reads before any node inside it wrote them, i.e. its
   external inputs; `:writes` — every key any node writes; `:outputs` — the
   `[:final {:keys […]}]` node's keys, when the pattern has one.

   Returns nil — never throws — for text that is not a string, that fails
   to parse as Clojure data, or whose code was elided (RR-22's placeholder
   check): an unusable pattern declares nothing rather than a binding that
   would mislead the model rebinding it."
  [source]
  (when (string? source)
    (try
      (let [parsed (binding [*read-eval* false] (read-string source))
            nodes  (seq (flatten-pattern-nodes parsed))]
        (when (and nodes (not-any? pattern-code-placeholder? nodes))
          (let [{:keys [reads writes outputs]} (fold-pattern-bindings nodes)]
            (cond-> {:reads reads :writes writes}
              (seq outputs) (assoc :outputs outputs)))))
      (catch Exception _ nil))))

(defn- principle-entry
  "One `:strengths` / `:weaknesses` entry, principle-shaped per the shipped
   `schemas/principle-entry`: an actionable trait, its context guard, its
   advice, plus the derived weight signal.

   `guard-key` / `advice-key` differ by section — strengths carry
   `:good-when` + `:recommended-pattern`, weaknesses carry `:avoid-when` +
   `:recommended-alternative` — which is exactly the branch R-Inject's
   `format-principle-entry` and EL-5's `avoid-strings` take. Both are
   `{:optional true} :string` (not `:maybe`) on the shipped schema, so a nil
   guard must be ABSENT, not present-and-nil.

   RR-20: `:verdict-corroborations` is forwarded ONLY when positive — a
   claim never corroborated by an RR-19 campaign verdict carries no such
   key at all, matching every claim recorded before this slice and keeping
   the additive-field contract exact (existing consumers see byte-identical
   shapes for every OTHER field).

   RR-22: `:pattern-reads`/`:pattern-writes`/`:pattern-outputs` are
   forwarded ONLY for the strengths branch (`advice-key = :recommended-
   pattern` — a worked-example DSL; weaknesses' `:recommended-alternative`
   is prose, not a pattern to parse) and ONLY when the pattern's exact
   source actually parses. Additive: every other field, and any entry
   whose pattern does not parse, is unchanged."
  [claim guard-key advice-key]
  (let [pattern-text (when (= advice-key :recommended-pattern) (:recommendation claim))
        bindings     (some-> pattern-text pattern-key-bindings)]
    (cond-> {:trait          (:content claim)
             :confidence     (derive-confidence (:support claim))
             :evidence-count (count (:supporting-episodes claim))}
      (:context-guard claim)  (assoc guard-key (:context-guard claim))
      (:recommendation claim) (assoc advice-key (:recommendation claim))
      (:created-at claim)     (assoc :first-observed-at (:created-at claim))
      (:updated-at claim)     (assoc :last-reinforced-at (:updated-at claim))
      (pos? (or (:verdict-corroborations claim) 0))
      (assoc :verdict-corroborations (:verdict-corroborations claim))
      bindings (assoc :pattern-reads (:reads bindings) :pattern-writes (:writes bindings))
      (:outputs bindings) (assoc :pattern-outputs (:outputs bindings)))))

(def ^:private empty-body-summary
  "What `:summary` says for a target whose claim set is empty — reachable
   when every delta in an event was a no-op, or when the last surviving claim
   retired. Honest rather than blank: `:summary` is what ColBERT indexes
   today, and an empty string would index as a match for everything."
  "No claims have been recorded for this target yet.")

(defn- assemble-summary
  "Derive `:summary` from the claims themselves.

   `:summary` is THE ColBERT retrieval key — permanently, not provisionally.
   CC-8 would have replaced it with a synthesised `retrieval_description`;
   CC-8 is CLOSED, not built (ADR 0026: its stated goal measured false and its
   premise was never in the literature). Nothing is scheduled to demolish this,
   so 'don't invest in the phrasing, it's going away' is no longer a reason for
   anything.

   Consumers read it directly (R-Inject's `derive-seed-name` parses it, EL-2's
   terse candidates carry it as `:content`), so it cannot be blank. What it
   must be is FAITHFUL: every sentence is claim content, nothing is invented,
   and the ordering is the support ordering, so the best-corroborated content
   leads. That faithfulness constraint — not an impending replacement — is what
   keeps the assembly mechanical."
  [{:keys [capabilities representative-uses strengths weaknesses avoid-when]}]
  (let [section (fn [label items]
                  (when (seq items) (section-text label items)))
        parts (remove nil?
                      [(section "Capabilities" capabilities)
                       (section "Representative uses" representative-uses)
                       (section "Strengths" (map :trait strengths))
                       (section "Known weaknesses" (map :trait weaknesses))
                       (section "Avoid when" avoid-when)])]
    (if (seq parts) (str/join " " parts) empty-body-summary)))

(def ^:private asserted-bases
  "The evidence bases of claims that state what a body or a mint asserted, not something
   learned: the claims a whole body converts to (`:authored`, `:legacy-corpus`) and those a
   researcher's mint records (`:agent-minted`). Recording them is no consolidation and leaves
   the summary a target was authored with as its description text."
  #{:authored :legacy-corpus :agent-minted})

(def ^:private carried-body-keys
  "Body fields that are NOT derivable from claims and must survive an
   assembly, because they are graph/identity metadata rather than knowledge:
   the SKOS hierarchy axes (`:parent-tree-id`, `:parent-behavior`), the
   retrieval dimension (`:scope`), the behavior→shell edges
   (`:composes-into`) and the consolidator's inferred behavioral ids.

   Dropping these would silently unparent a tree-class the first time a claim
   landed on it — the assembled body replaces the KNOWLEDGE, not the target's
   place in the graph."
  schemas/target-metadata-keys)

(defn assemble-body
  "The spec's `assemble_body(description.claims)` — a pure function of the
   claim set (plus the carried-forward graph metadata and the previous
   version number). Called from the fold, so it must never read a clock or
   any state outside its arguments: a rebuild from the log has to reproduce
   this body exactly.

   The `:strengths` list the claims a campaign verdict corroborated more often
   first (a worked pattern a campaign proved is offered before one only
   emitted, however often), and keep the earned-support order within equal
   corroboration."
  [claims prev-body evidence-event-count]
  (let [ranked     (read-models-by-earned-support claims)
        of-kind    (fn [k] (filter #(= k (:kind %)) ranked))
        sections   {:capabilities        (claim-contents ranked :capability)
                    :representative-uses (claim-contents ranked :representative-use)
                    :avoid-when          (claim-contents ranked :guard)
                    :strengths           (mapv #(principle-entry % :good-when :recommended-pattern)
                                               (sort-by #(- (or (:verdict-corroborations %) 0))
                                                        (of-kind :strength)))
                    :weaknesses          (mapv #(principle-entry % :avoid-when :recommended-alternative)
                                               (of-kind :weakness))}
        prev-version (:version prev-body)
        carried (select-keys (or prev-body {}) carried-body-keys)
        learned? (some #(not (contains? asserted-bases (:evidence-basis %))) claims)]
    (merge carried
           sections
           {:summary (if (and (:authored-summary carried) (not learned?))
                       (:authored-summary carried)
                       (assemble-summary sections))
            :version (inc (if (int? prev-version) prev-version 0))
            :consolidated-from-event-count (or evidence-event-count 0)})))

(defmethod descriptions* :living-description/claim-deltas-recorded
  [state event]
  (let [granularity (:granularity event)
        target-id   (:target-identifier event)
        recorded-at (:recorded-at event)
        path        [granularity target-id]
        node        (reduce (fn [acc indexed-delta]
                              (apply-claim-delta acc indexed-delta event recorded-at))
                            {:claims         (or (get-in state (conj path :claims)) [])
                             :retired-claims (or (get-in state (conj path :retired-claims)) [])}
                            (map-indexed vector (:deltas event)))
        assembled   (assemble-body (:claims node)
                                   (get-in state (conj path :current))
                                   (:evidence-event-count event))]
    (-> state
        (assoc-in (conj path :claims) (:claims node))
        (assoc-in (conj path :retired-claims) (:retired-claims node))
        (assoc-in (conj path :current) assembled)
        (assoc-in (conj path :updated-at) recorded-at)
        (update-in (conj path :history) (fnil conj [])
                   {:body assembled :recorded-at recorded-at :event-id (:event/id event)})
        (update-in (conj path :claim-set-version) (fnil inc 0)))))

(defmethod descriptions* :living-description/claims-copied
  [state event]
  (let [path        [(:granularity event) (:target-identifier event)]
        recorded-at (:recorded-at event)
        claims      (into (vec (get-in state (conj path :claims))) (:claims event))
        assembled   (assemble-body claims
                                   (get-in state (conj path :current))
                                   (:evidence-event-count event))]
    (-> state
        (assoc-in (conj path :claims) claims)
        (update-in (conj path :retired-claims) #(or % []))
        (assoc-in (conj path :current) assembled)
        (assoc-in (conj path :updated-at) recorded-at)
        (update-in (conj path :history) (fnil conj [])
                   {:body assembled :recorded-at recorded-at :event-id (:event/id event)})
        (update-in (conj path :claim-set-version) (fnil inc 0)))))

(defmethod descriptions* :living-description/target-metadata-set
  [state event]
  (let [path [(:granularity event) (:target-identifier event)]
        authored-summary (:authored-summary (:metadata event))]
    (cond-> state
      (seq (:metadata event))
      (update-in (conj path :current) merge (:metadata event))

      (and authored-summary (empty? (get-in state (conj path :claims))))
      (assoc-in (conj path :current :summary) authored-summary))))

(defmethod descriptions* :living-description/targets-merged
  [state event]
  (let [granularity (:granularity event)
        source-path [granularity (:source-identifier event)]
        survivor-path [granularity (:survivor-identifier event)]
        source-value (:source-value event)
        survivor (get-in state survivor-path)
        claim-backed? (or (contains? survivor :claims) (contains? source-value :claims))
        claims (into (vec (:claims survivor)) (:claims source-value))
        retired (into (vec (:retired-claims survivor)) (:retired-claims source-value))
        assembled (when claim-backed?
                    (assemble-body claims (:current survivor) (:consolidated-from-event-count (:current survivor))))
        merged (cond-> (update survivor :claim-set-version (fnil inc 0))
                 claim-backed?
                 (-> (assoc :claims claims :retired-claims retired :current assembled
                            :updated-at (:recorded-at event))
                     (update :history (fnil conj [])
                             {:body assembled :recorded-at (:recorded-at event) :event-id (:event/id event)})))]
    (-> state
        (assoc-in survivor-path merged)
        (update-in source-path #(-> (apply dissoc % [:current :claims :retired-claims :updated-at])
                                    (update :claim-set-version (fnil inc 0)))))))

(defmethod descriptions* :living-description/target-deleted
  [state event]
  (update-in state [(:granularity event) (:target-identifier event)]
             #(-> (apply dissoc % [:current :claims :retired-claims :updated-at])
                  (update :claim-set-version (fnil inc 0)))))

(defn descriptions
  "Build the Living Description state from a seq of events."
  [initial-state events]
  (reduce descriptions* initial-state events))

(defn proposed-body
  "The body a target's description becomes when `deltas` are recorded against an empty claim
   set: the fold's own assembly of them, so a first consolidation's graph keys can be
   inferred from what the consolidation proposes before it is recorded. Pure: nothing of the
   returned body depends on a clock, and the event it folds is never recorded."
  [granularity target-id deltas]
  (get-in (descriptions* {} {:event/type :living-description/claim-deltas-recorded
                             :event/id (random-uuid)
                             :granularity granularity
                             :target-identifier target-id
                             :deltas deltas
                             :evidence-event-count 0
                             :claim-set-version 0
                             :recorded-at "1970-01-01T00:00:00Z"})
          [granularity target-id :current]))

(def default-consolidation-threshold
  "Default delta-since-last-consolidation count that triggers a
   consolidation request when no per-target-type override has been set."
  10)

(def default-consolidation-thresholds
  "Per-target-type defaults that differ from `default-consolidation-threshold`
   (config `tree_summary_threshold`). A tree summary is refreshed by each change
   of one of its node summaries, which is already a consolidation's outcome, so
   the workflow target crosses at one. An operator changes it with
   :living-description/set-consolidation-threshold."
  {:workflow 1})

(defmulti consolidation-thresholds*
  "Apply an event to the threshold-config state map.
   State: {target-type → int}."
  (fn [_state event] (names/canonical-name (:event/type event))))

(defmethod consolidation-thresholds* :default [state _] state)

(defmethod consolidation-thresholds* :living-description/consolidation-threshold-set
  [state event]
  (assoc state (:target-type event) (:threshold event)))

(defn consolidation-thresholds
  "Build the threshold-config state from a seq of events."
  [initial-state events]
  (reduce consolidation-thresholds* initial-state events))

(defmulti tree-tracking*
  "Apply an event to the tree-tracking state: {sheet-id enabled?}."
  (fn [_state event] (names/canonical-name (:event/type event))))

(defmethod tree-tracking* :default [state _] state)

(defmethod tree-tracking* :living-description/tree-tracking-set
  [state event]
  (assoc state (:sheet-id event) (boolean (:enabled? event))))

(defn tree-tracking
  "Build the tree-tracking state from a seq of events."
  [initial-state events]
  (reduce tree-tracking* initial-state events))

(def default-consolidation-budget
  "Default consolidations-per-hour-per-target-type allowed when no
   per-target-type override has been set."
  100)

(defmulti consolidation-budgets*
  (fn [_state event] (names/canonical-name (:event/type event))))

(defmethod consolidation-budgets* :default [state _] state)

(defmethod consolidation-budgets* :living-description/consolidation-budget-set
  [state event]
  (assoc state (:target-type event) (:budget event)))

(defn consolidation-budgets
  "Build the budget-config state from a seq of events."
  [initial-state events]
  (reduce consolidation-budgets* initial-state events))

(def provider-context-token-limit
  "The provider's context ceiling, proved VERBATIM by CC-21 from the real
   rejection message: 'This endpoint's maximum context length is 1048576
   tokens.' (CC21-MEASUREMENT.md §1 — the chars/4 pre-flight identity was
   proved against this same number to within 0.4%.)"
  1048576)

(def smallest-timeout-class-prompt-tokens
  "The floor of the MEASURED failing prompt-size class under the executor's
   default 300,000 ms deadline (orc/execute :timeout-ms): the E-w20 anchor,
   574,914 provider-measured prompt tokens. Prompts of this class are
   failure-dominated today — W39: 0/5 claim-path outcomes since 08-14 with
   3 :timeout at ~600K-token prompts; W25: marker OMISSION observed at the
   same scale. (E-w20 itself completed once in P-E's era; its class no
   longer does.)"
  574914)

(def largest-clean-anchor-prompt-tokens
  "The largest of CC-21's 10 provider anchors BELOW the failing class:
   A-w500, 327,681 provider-measured prompt tokens — accepted, answered,
   no recorded failure mode at any deadline."
  327681)

(def default-evidence-token-budget
  "The DERIVED default evidence budget (predicted prompt tokens) — the
   derivation IS the value, never a bare number:

     (min (quot provider-context-token-limit 2)   ; = 524,288
          largest-clean-anchor-prompt-tokens)     ; = 327,681
     => 327,681

   Ceiling 1 — provider, halved: CC-21's two-ceiling finding is that the
   chars/4 pre-flight gate under-reads real tokens by up to 50% on dense
   (2.0 chars/token) payload, so a prompt at half the nominal limit is the
   largest one that cannot cross the REAL tokenizer ceiling even at maximum
   measured density — and it leaves the other half of the context for the
   completion.

   Ceiling 2 — acceptable generation time: under the executor's default
   300,000 ms deadline the ~575-600K-token class is measured
   failure-dominated (W39 timeouts, W25 marker omission — see
   `smallest-timeout-class-prompt-tokens`), so the time-derived ceiling is
   the largest banked prompt measured CLEAN below that class:
   `largest-clean-anchor-prompt-tokens`.

   The min binds at ceiling 2. Raising it is an operator decision through
   :living-description/set-evidence-token-budget, with the derivation above as the
   thing being consciously overridden."
  (min (quot provider-context-token-limit 2)
       largest-clean-anchor-prompt-tokens))

(defmulti learning-run-selection*
  (fn [_state event] (:event/type event)))

(defmethod learning-run-selection* :default [state _] state)

(defmethod learning-run-selection* :living-description/learning-run-selection-set
  [state event]
  (assoc state [(or (:target-type event) :tenant)
                (if (:on-demand? event) :on-demand :automatic)]
         (select-keys event [:failed :lowest-scored :highest-scored :recent :cap])))

(defn learning-run-selection
  "Build the {[target-type-or-:tenant mode] counts} state from a seq of events."
  [initial-state events]
  (reduce learning-run-selection* initial-state events))

(defn resolve-learning-run-selection
  "The counts for one target-type and mode (`on-demand?` true: an explicit
   consolidation request): the mode's defaults, then the tenant-wide record,
   then the target-type's own record."
  ([state target-type] (resolve-learning-run-selection state target-type false))
  ([state target-type on-demand?]
   (let [mode (if on-demand? :on-demand :automatic)]
     (merge (if on-demand? default-on-demand-learning-run-counts default-learning-run-counts)
            (get state [:tenant mode])
            (get state [target-type mode])))))


(defmulti evidence-token-budget*
  (fn [_state event] (names/canonical-name (:event/type event))))

(defmethod evidence-token-budget* :default [state _] state)

(defmethod evidence-token-budget* :living-description/evidence-token-budget-set
  [_state event]
  {:budget-tokens (:budget-tokens event)})

(defn evidence-token-budget
  "Build the evidence-token-budget config state from a seq of events."
  [initial-state events]
  (reduce evidence-token-budget* initial-state events))

(defmulti evidence-fact-share*
  (fn [_state event] (names/canonical-name (:event/type event))))

(defmethod evidence-fact-share* :default [state _] state)

(defmethod evidence-fact-share* :living-description/evidence-fact-share-set
  [_state event]
  {:share (:share event)})

(defmulti reflection-evidence-exclusions*
  "State: {[target-type target-id] [exclusion-entry ...]} — entries oldest
   first, one per consolidation-with-exclusions."
  (fn [_state event] (names/canonical-name (:event/type event))))

(defmethod reflection-evidence-exclusions* :default [state _event] state)

(defmethod reflection-evidence-exclusions* :living-description/reflection-evidence-excluded
  [state event]
  (update state [(:target-type event) (:target-id event)]
          (fnil conj [])
          (cond-> {:budget-tokens (:budget-tokens event)
                   :selected-count (:selected-count event)
                   :excluded-count (:excluded-count event)
                   :predicted-prompt-tokens (:predicted-prompt-tokens event)
                   :oldest-excluded-at (:oldest-excluded-at event)
                   :newest-excluded-at (:newest-excluded-at event)
                   :excluded-at (:excluded-at event)}
            (some? (:request-id event)) (assoc :request-id (:request-id event))
            true (into (filter (comp some? val))
                       (select-keys event [:chosen-run-count :chosen-runs-included
                                           :chosen-runs-excluded :chosen-runs-narrowed
                                           :excluded-runs :narrowed-runs])))))

(defn reflection-evidence-exclusions
  "Build the reflection-evidence-exclusions state from a seq of events."
  [initial-state events]
  (reduce reflection-evidence-exclusions* initial-state events))

(defmulti recent-consolidations*
  (fn [_state event] (names/canonical-name (:event/type event))))

(defmethod recent-consolidations* :default [state _] state)

(defn- record-consolidation-timestamp [state event]
  (let [target-type (:target-type event)
        ts (or (some-> event :event/timestamp str) (str (java.time.Instant/now)))]
    (update state target-type (fnil conj []) ts)))

(defmethod recent-consolidations* :living-description/node-type-description-updated [state event]
  (record-consolidation-timestamp state event))

(defmethod recent-consolidations* :living-description/node-instance-description-updated [state event]
  (record-consolidation-timestamp state event))

(defmethod recent-consolidations* :living-description/tree-description-updated [state event]
  (record-consolidation-timestamp state event))

(defmethod recent-consolidations* :living-description/claim-deltas-recorded [state event]
  (if (some? (:request-id event))
    (record-consolidation-timestamp state (assoc event :target-type (:granularity event)))
    state))

(defmethod recent-consolidations* :living-description/consolidation-failed [state event]
  (record-consolidation-timestamp state (assoc event :target-type (:granularity event))))

(defn recent-consolidations
  "Build the recent-consolidations state from a seq of events."
  [initial-state events]
  (reduce recent-consolidations* initial-state events))

(defn ts->instant [^String s]
  (try (java.time.Instant/parse s)
       (catch Exception _
         (try (.toInstant (java.time.OffsetDateTime/parse s))
              (catch Exception _ nil)))))

(def consolidation-outcome-event-types
  "Every event type that ANSWERS a consolidation request: deltas recorded,
   the ClaimSetUnchanged exclusion shape, a stale refusal, a failure record,
   a description update, or the budget gate's skip."
  (names/name-types :living-description/claim-deltas-recorded
               :living-description/promotion-evidence-excluded
               :living-description/claim-deltas-refused
               :living-description/consolidation-failed
               :living-description/node-type-description-updated
               :living-description/node-instance-description-updated
               :living-description/tree-description-updated
               :living-description/consolidation-skipped))

(defn consolidation-request-ledger*
  "Apply one event to the ledger state:
   {:requests {request-id {:target-type … :target-id … :requested-at <str>}}
    :outcomes {request-id [{:event-type … :at <str> (:reason …)} …]}}"
  [state event]
  (if (names/same-name? :living-description/consolidation-requested (:event/type event))
    (assoc-in state [:requests (:event/id event)]
              {:target-type (:target-type event)
               :target-id (:target-id event)
               :requested-at (str (:event/timestamp event))})
    (if-let [rid (:request-id event)]
      (update-in state [:outcomes rid]
                 (fnil conj [])
                 (cond-> {:event-type (:event/type event)
                          :at (str (:event/timestamp event))}
                   (some? (:reason event)) (assoc :reason (:reason event))))
      state)))

(defn consolidation-request-ledger
  "Build the ledger state from a seq of events."
  [initial-state events]
  (reduce consolidation-request-ledger* initial-state events))

(defn- bump-counter
  "Increment both :delta and :total at the given target path."
  [state path]
  (-> state
      (update-in (conj path :delta) (fnil inc 0))
      (update-in (conj path :total) (fnil inc 0))))

(defmulti consolidation-delta-counters*
  (fn [_state event] (names/canonical-name (:event/type event))))

(defmethod consolidation-delta-counters* :default [state _] state)

(defmethod consolidation-delta-counters* :living-description/relevant-learning-event-recorded
  [state event]
  (bump-counter state [(:target-type event) (:target-id event)]))

(defn tree-class-occurrence-totals*
  "Apply one verdict occurrence to `{tree-class-id lifetime-occurrences}`. The
   count is of occurrences, whatever the learning setting: harvest and the
   retrieval gate read it."
  [state event]
  (if-let [tree-class-id (and (names/same-name? :harvest/tree-class-occurrence-recorded
                                                (:event/type event))
                              (:assigned-tree-id event))]
    (update state tree-class-id (fnil inc 0))
    state))

(defn learning-setting-on?
  "The tenant's learning setting (`:evaluation/learning-judges-enabled`), read
   through ORC's evaluation capability. It reads as off when evaluation is not
   loaded: nothing then counts and a threshold request ends in a skip."
  [context]
  (if-let [enabled? (integrations/capability :evaluation :learning-judges-enabled?)]
    (boolean (enabled? context))
    false))

(defn relevant-learning-targets
  "The description targets a source event counts toward, as `[target-type
   target-id]` pairs, or [] when it counts toward none. Only the learning setting
   being on and the run carrying no origin let a pair count (decided by the
   caller); this says which targets the event itself is relevant to.

   A completion of a REPL researcher counts toward its node type and its node in
   its workflow; a completion of the tree it emitted counts toward the tree; a
   verdict occurrence counts toward its tree class. A completion of any other
   node counts toward nothing; a learning judge's scored result that carries
   feedback counts toward the judged node in its workflow; a change of a node
   summary, a claim decision on the node that is not the conversion of a whole body, counts toward the workflow the node belongs to (the
   caller keeps it only while tree tracking is switched on for that workflow)."
  [event]
  (case (names/canonical-name (:event/type event))
    :sheet/node-execution-completed
    (if (= :repl-researcher (:node-type event))
      (cond-> [[:node-type :repl-researcher]]
        (and (some? (:sheet-id event)) (some? (:node-id event)))
        (conj [:node-instance [(:sheet-id event) (:node-id event)]]))
      [])

    :sheet/rlm-tree-execution-completed
    (if-let [fingerprint (:tree-fingerprint event)]
      [[:tree-fingerprint fingerprint]]
      [])

    :harvest/tree-class-occurrence-recorded
    (if-let [tree-class-id (:assigned-tree-id event)]
      [[:tree-class tree-class-id]]
      [])

    :judge/score-emitted
    (if (and (some? (:feedback event)) (some? (:sheet-id event)) (some? (:node-id event)))
      [[:node-instance [(:sheet-id event) (:node-id event)]]]
      [])

    :living-description/node-instance-description-updated
    (if-let [sheet-id (when (= :node-instance (:target-type event))
                        (first (:target-id event)))]
      [[:workflow sheet-id]]
      [])

    :living-description/claim-deltas-recorded
    (if (and (= :node-instance (:granularity event))
             (some #(not (contains? asserted-bases (:evidence-basis %))) (:deltas event)))
      [[:workflow (first (:target-identifier event))]]
      [])

    []))

(defn assigned-behavior-ids
  "The behaviours a classification assigned, as distinct ids in the order assigned. A
   fresh-mint marker (the classifier's answer when no behaviour fits) is no behaviour, and
   a classification that assigned none (or no classification) yields []."
  [classification]
  (into [] (comp (remove :was-fresh-mint?) (keep :behavior-id) (distinct))
        (:behavioral-subtrees classification)))

(def ^:private rolling-window-size
  "How many recent executions a baseline keeps (the size the rolling-metrics read
   model keeps)."
  100)

(defn rolling-metrics-of
  "The baseline of a :node-type or :tree-fingerprint target over its source
   events, in the shape of the cross-sheet rolling-metrics read model's entry:
   the success and failure counts, the total duration and the most recent
   executions. Nil when there is no event."
  [target-type target-id events]
  (when (seq events)
    (let [successes (count (filter #(= :success (:status %)) events))]
      {target-type target-id
       :executions (mapv (fn [e] {:status (:status e)
                                   :duration-ms (:duration-ms e)
                                   :timestamp (str (:event/timestamp e))})
                         (take-last rolling-window-size events))
       :success-count successes
       :failure-count (- (count events) successes)
       :total-duration (transduce (map #(or (:duration-ms %) 0)) + 0 events)})))

(defn learning-source-tick-ids
  "The runs a source event belongs to, whose recorded origins decide whether it
   may count: the run it completed in and, for a tree or occurrence, the
   researcher run it was done for."
  [event]
  (into [] (comp (keep identity) (distinct))
        [(:tick-id event) (:source-tick-id event)]))

(def given-back-skip-reasons
  "The reasons of a consolidation skip that mean the consolidation did not run
   over the evidence its request cleared, so the skip gives the count back. A
   skip with any other reason (`:no-operations-proposed`) answers a run that
   did read the evidence."
  #{:budget-exhausted :history-not-cut-over :learning-off})

(defmethod consolidation-delta-counters* :living-description/consolidation-requested
  [state event]
  (let [target-type (:target-type event)
        target-id   (:target-id event)
        path        [target-type target-id]
        cleared     (get-in state (conj path :delta) 0)]
    (cond-> (assoc-in state (conj path :delta) 0)
      (and (pos? cleared) (some? (:event/id event)))
      (assoc-in (conj path :cleared (:event/id event)) cleared))))

(defmethod consolidation-delta-counters* :living-description/consolidation-skipped
  [state event]
  (let [path    [(:target-type event) (:target-id event)]
        rid     (:request-id event)
        cleared (when (some? rid) (get-in state (conj path :cleared rid)))]
    (if (and cleared (contains? given-back-skip-reasons (:reason event)))
      (-> state
          (update-in (conj path :delta) (fnil + 0) cleared)
          (update-in (conj path :cleared) dissoc rid)
          (update-in (conj path :given-back) (fnil inc 0)))
      state)))

(defn consolidation-delta-counters
  "Build the delta-counter state from a seq of events."
  [initial-state events]
  (reduce consolidation-delta-counters* initial-state events))

(def recent-occurrence-bound
  "How many of a class's most recent occurrence keys the read-model retains.
   CC-22's lesson: anything that could grow with history must be bounded
   DELIBERATELY, with the bound argued rather than picked.

   4 x max(dimension_window 10, consistency_window 5) = 40.

   The factor exists because the retained sequence counts OCCURRENCES while
   the dimension window counts SCORED occurrences, and a third of real
   occurrences carry no judge signal at all (measured, CC-24a: 51 of the
   durable dominant class's 156 occurrences are unscored — 32.7% — because
   `ExcludeAbstainedEvaluations` skips rather than zeroes). Measured on that
   real stream, the worst case needs **29 consecutive occurrences** to contain
   ten scored ones; 40 clears that worst case with room, and is still O(1) per
   class. Pinned by cc24b-recent-occurrence-state-is-bounded, which fails if a
   future window makes the bound too small to compute its own answer."
  40)

(defn- conj-recent-occurrence
  "Append `occurrence-key` to a class's bounded recent-occurrence sequence,
   preserving occurrence order and dropping the oldest past the bound. An
   occurrence already inside the retained window is not re-appended (a
   re-delivery of the SAME verdict fact is one occurrence, exactly as
   harvest/occurrence-scores' `distinct` treats it).

   The trim COPIES rather than `subvec`s, and that is load-bearing: `subvec`
   returns a VIEW that pins the whole underlying vector alive, and `conj` on a
   SubVector appends to that underlying vector, so a subvec-based trim keeps a
   window of 40 over a root that grows without limit. Measured directly: 200
   folded keys leave (count v) = 40 with an underlying root of 200. That is
   the CC-22 hazard wearing a bound's clothing — the count says bounded while
   the retention is not. `into []` builds a fresh 40-element vector, which is
   O(bound) work once per event past the bound and genuinely bounded
   retention."
  [v occurrence-key]
  (let [v (or v [])]
    (if (some #(= % occurrence-key) v)
      v
      (let [v (conj v occurrence-key)]
        (if (> (count v) recent-occurrence-bound)
          (into [] (take-last recent-occurrence-bound v))
          v)))))

(defmulti tree-class-judge-averages*
  (fn [_state event] (names/canonical-name (:event/type event))))

(defmethod tree-class-judge-averages* :default [state _] state)

(defmethod tree-class-judge-averages* :classification/task-classified
  [state event]
  (if-let [class-id (:assigned-tree-id event)]
    (-> state
        (assoc-in [:sheet->class (:source-sheet-id event)] class-id)
        (assoc-in [:occurrence->class [(:source-sheet-id event) (:source-tick-id event)]] class-id))
    state))

(defmethod tree-class-judge-averages* :harvest/tree-class-occurrence-recorded
  [state event]
  (if-let [class-id (:assigned-tree-id event)]
    (update-in state [:class->recent-occurrences class-id]
               conj-recent-occurrence
               [(:source-sheet-id event) (:source-tick-id event)])
    state))

(defmethod tree-class-judge-averages* :judge/score-emitted
  [state event]
  (let [{:keys [sheet-id tick-id judge-name score]} event]
    (if (and sheet-id tick-id judge-name (number? score))
      (-> state
          (update-in [:sheet-judge [sheet-id tick-id] judge-name :sum] (fnil + 0.0) score)
          (update-in [:sheet-judge [sheet-id tick-id] judge-name :count] (fnil inc 0)))
      state)))

(defn tree-class-judge-averages-projection
  "Join the two accumulated maps into {class-id -> {judge-name -> {:sum :count}}}.
   SJ-1: joined by [sheet-id tick-id] OCCURRENCE identity (via :occurrence->class),
   not bare sheet-id — a static task-shape's sheet-id is shared across every
   turn, so a bare-sheet-id join would misattribute every occurrence's score
   onto whichever class the sheet was MOST RECENTLY (re)classified to. A score
   whose (sheet-id, tick-id) has no matching classification yet is excluded."
  [state]
  (let [{:keys [occurrence->class sheet-judge]} state]
    (reduce-kv
      (fn [acc occurrence-key judges]
        (if-let [class-id (get occurrence->class occurrence-key)]
          (reduce-kv
            (fn [a judge-name {:keys [sum count]}]
              (-> a
                  (update-in [class-id judge-name :sum] (fnil + 0.0) (or sum 0.0))
                  (update-in [class-id judge-name :count] (fnil + 0) (or count 0))))
            acc judges)
          acc))
      {} sheet-judge)))

(defn tree-class-recent-judge-scores-projection
  "CC-24b: {judge-name -> [score ...]} for one class, in OCCURRENCE order, over
   the retained recent-occurrence window. Each entry is that judge's score at
   that occurrence (its per-occurrence mean when a judge scored the same
   occurrence more than once) — the raw material of the dimension axis's
   trailing mean.

   Occurrences the class no longer owns are skipped: :occurrence->class is
   consulted per key exactly as the lifetime projection does, so a
   re-classification onto a sibling class cannot leak scores across classes
   (SJ-1). An occurrence with no judge score contributes nothing to any
   judge's sequence — an unscored occurrence is not a zero (the spec's
   ExcludeAbstainedEvaluations)."
  [state tree-class-id]
  (let [{:keys [occurrence->class sheet-judge class->recent-occurrences]} state]
    (reduce
      (fn [acc occurrence-key]
        (if (= tree-class-id (get occurrence->class occurrence-key))
          (reduce-kv
            (fn [a judge-name {:keys [sum count]}]
              (if (and (number? sum) (number? count) (pos? count))
                (update a judge-name (fnil conj []) (/ sum (double count)))
                a))
            acc (get sheet-judge occurrence-key))
          acc))
      {} (get class->recent-occurrences tree-class-id []))))

;; --- Commands ---

(defn now-str []
  (str (time/now)))

(defn nonblank? [value]
  (and (string? value) (not (str/blank? value))))

(defn anomaly [category message]
  {:cognitect.anomalies/category category :cognitect.anomalies/message message})

(defn no-events?
  "Return true only when an IReduce event stream is empty, without realizing it."
  [events]
  (reduce (fn [_ _] (reduced false)) true events))

(defn commands-tenant-scoped? [ctx]
  (some? (:tenant-id ctx)))

(defn stable-uuid-from
  "Derive a deterministic UUID from a stringifiable value. Used for
   tag values where the target-id is not natively a UUID (node-type
   keyword, tree-fingerprint hash)."
  [v]
  (java.util.UUID/nameUUIDFromBytes (.getBytes (str v) "UTF-8")))

(def ^:private observation-fields
  [:tick-id :source-tick-id :node-id :status :duration-ms :event/timestamp])

(defn observation-reference
  "One compact row per event ID. The target is first for Grain's index.
   Keep the matching, origin and baseline fields in a fixed order without
   repeating field names. Value payloads stay in the event store."
  [target-type event]
  (into [(get event target-type)] (map #(get event %)) observation-fields))

(defn observation-for-target [target-id {:keys [key value]}]
  (when (= target-id (first value))
    (assoc (zipmap observation-fields (next value)) :event/id key)))

(defn conversion-marker-tag
  "The tag of the marker that records the conversion of the whole bodies of the targets of
   `granularity` for a tenant."
  [granularity]
  [:whole-bodies-converted (stable-uuid-from (str "whole-bodies-converted:" (name granularity)))])

(defn relevant-learning-target-uuid
  "The stable `:description-target` tag value of a counted target."
  [target-type target-id]
  (stable-uuid-from (str (name target-type) ":" target-id)))

(defn researcher-logical-action-tag
  "Stable event-store tag for one researcher-owned ontology action."
  [logical-action-identity]
  [:researcher-logical-action
   (stable-uuid-from
    (str "researcher-logical-action:" logical-action-identity))])

(def ^:private uuid-text-pattern
  #"(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

(defn canonical-target-identifier
  "The identifier a claim target is known by. A tree class and a workflow are identified by
   a UUID, and a UUID and its text are one target: the text spelling is read as the UUID, so
   the claim-set tag, the read model's key and the recorded body all name the same target.
   Every other identifier is returned as given."
  [granularity target-identifier]
  (if (and (contains? #{:tree-class :workflow} granularity)
           (string? target-identifier)
           (re-matches uuid-text-pattern target-identifier))
    (java.util.UUID/fromString target-identifier)
    target-identifier))

(defn claim-target-lookup
  "What the descriptions model `model` holds at `leaf` under the target, read by the
   identifier the target is canonically known by (see `canonical-target-identifier`) and,
   for a target recorded before that, by the identifier as given."
  [model granularity target-id leaf]
  (let [canonical (canonical-target-identifier granularity target-id)]
    (or (get-in model [granularity canonical leaf])
        (when (not= canonical target-id) (get-in model [granularity target-id leaf])))))

(defn claim-target-uuid
  "Tag value for a claim set. Event-store tags must be UUIDs, and a
   target-identifier may be a UUID (tree-class) or a string (fingerprint),
   so derive a stable one. Namespaced by granularity so two granularities
   that happen to share an identifier keep DISJOINT claim sets — the SJ-1
   join lesson applied to the CAS query as well as the projection."
  [granularity target-identifier]
  (stable-uuid-from (str "claims:" (name granularity) ":" target-identifier)))

(defn description-target-uuid
  "Tag value for a consolidation target, derived exactly as the description events an
   earlier ORC recorded for a whole body were tagged (same namespacing, same stable-uuid), so
   a target's failure events land in the same [:description-target …] tag stream as its
   history."
  [granularity target-identifier]
  (case granularity
    :node-instance (let [[sheet-id node-id] target-identifier]
                     (stable-uuid-from (str "node-instance:" sheet-id ":" node-id)))
    (stable-uuid-from (str (name granularity) ":" target-identifier))))

(defn active-researcher-classification-cas
  "Fence a checkpointed classification fact to its active campaign frontier."
  [source-tick-id source-node-id ownership-epoch]
  {:types #{:rlm/researcher-frontier-claimed
            :sheet/node-execution-completed
            :sheet/tick-cancelled
            :sheet/tree-tick-completed}
   :tags #{[:tick source-tick-id]}
   :predicate-fn
   (fn [existing]
     (let [events (into [] existing)
           frontier-epochs
           (keep (fn [event]
                   (when (and (= :rlm/researcher-frontier-claimed
                                  (:event/type event))
                              (= source-node-id (:node-id event)))
                     (:ownership-epoch event)))
                 events)
           terminal?
           (some (fn [event]
                   (or (= :sheet/tick-cancelled (:event/type event))
                       (and (= :sheet/tree-tick-completed (:event/type event))
                            (not= :running (:root-status event)))
                       (and (= :sheet/node-execution-completed
                               (:event/type event))
                            (= source-node-id (:node-id event))
                            (= :terminal (:completion-kind event)))))
                 events)]
       (and (not terminal?)
            (= ownership-epoch
               (when (seq frontier-epochs)
                 (apply max frontier-epochs))))))})

(defn classification-assigned-for-occurrence?
  "True when the durable stream already contains an assignment for one
   campaign occurrence.  Command ids are deliberately not part of this
   identity: retries may carry a fresh command id after recovery."
  [events source-sheet-id source-tick-id]
  (reduce (fn [_ event]
            (if (and (names/same-name? :classification/task-classified (:event/type event))
                     (= source-sheet-id (:source-sheet-id event))
                     (= source-tick-id (:source-tick-id event)))
              (reduced true)
              false))
          false
          events))

(defn task-classification-occurrence-cas
  "First-writer-wins guard for [source-sheet-id source-tick-id].  When the
   assignment belongs to a checkpointed researcher campaign, evaluate the
   existing live-epoch fence against the same append-time snapshot."
  [source-sheet-id source-tick-id source-node-id ownership-epoch]
  (let [active-cas (when (some? ownership-epoch)
                     (active-researcher-classification-cas
                      source-tick-id source-node-id ownership-epoch))]
    {:types (cond-> (names/name-types :classification/task-classified)
              active-cas (into (:types active-cas)))
     :tags #{[:tick source-tick-id]}
     :predicate-fn
     (fn [existing]
       (let [events (into [] existing)]
         (and (not (classification-assigned-for-occurrence?
                    events source-sheet-id source-tick-id))
              (or (nil? active-cas)
                  ((:predicate-fn active-cas) events)))))}))

(defn- tree-class-occurrence-recorded?
  [events source-sheet-id source-tick-id]
  (reduce (fn [_ event]
            (if (and (names/same-name? :harvest/tree-class-occurrence-recorded
                        (:event/type event))
                     (= source-sheet-id (:source-sheet-id event))
                     (= source-tick-id (:source-tick-id event)))
              (reduced true)
              false))
          false
          events))

(defn- infrastructure-terminal-event?
  [event source-sheet-id source-tick-id]
  (and (= source-sheet-id (:sheet-id event))
       (= source-tick-id (:tick-id event))
       (or (= :sheet/tick-cancelled (:event/type event))
           (and (= :sheet/tree-tick-completed (:event/type event))
                (not= :running (:root-status event))))))

(defn- matching-classification?
  [events source-sheet-id source-tick-id source-node-id assigned-tree-id]
  (reduce (fn [_ event]
            (if (and (names/same-name? :classification/task-classified (:event/type event))
                     (= source-sheet-id (:source-sheet-id event))
                     (= source-tick-id (:source-tick-id event))
                     (= source-node-id (:source-node-id event))
                     (= assigned-tree-id (:assigned-tree-id event)))
              (reduced true)
              false))
          false
          events))

(defn- terminal-researcher-completion?
  "A terminal completion of THIS researcher campaign's node, whatever its
   status. The campaign's status has no outbound transition once terminal, so
   the first such completion in durable order is the campaign's only verdict
   (blocked included); any later completion for the same node is a stray fact,
   never a verdict."
  [event source-sheet-id source-tick-id source-node-id]
  (and (= :sheet/node-execution-completed (:event/type event))
       (= source-sheet-id (:sheet-id event))
       (= source-tick-id (:tick-id event))
       (= source-node-id (:node-id event))
       (= :repl-researcher (:node-type event))
       (= :terminal (:completion-kind event))))

(defn- matching-terminal-completion?
  [event source-completion-event-id verdict]
  (and (= source-completion-event-id (:event/id event))
       (= verdict (:status event))))

(defn- valid-completion-before-infrastructure-ending?
  "True only when the named completion is the campaign's FIRST terminal
   completion in durable order and no cancellation or parent termination
   precedes it. An earlier terminal completion for the node — any status —
   settles the campaign, so the named later one is not admissible."
  [events source-sheet-id source-tick-id source-node-id
   source-completion-event-id verdict]
  (reduce (fn [_ event]
            (cond
              (infrastructure-terminal-event?
               event source-sheet-id source-tick-id)
              (reduced false)

              (terminal-researcher-completion?
               event source-sheet-id source-tick-id source-node-id)
              (reduced (matching-terminal-completion?
                        event source-completion-event-id verdict))

              :else false))
          false
          events))

(defn occurrence-admissible?
  [events source-sheet-id source-tick-id source-node-id
   source-completion-event-id assigned-tree-id verdict]
  (and (not (tree-class-occurrence-recorded?
             events source-sheet-id source-tick-id))
       (matching-classification?
        events source-sheet-id source-tick-id source-node-id assigned-tree-id)
       (valid-completion-before-infrastructure-ending?
        events source-sheet-id source-tick-id source-node-id
        source-completion-event-id verdict)))

(defn tree-class-occurrence-cas
  [source-sheet-id source-tick-id source-node-id
   source-completion-event-id assigned-tree-id verdict]
  {:types (into (names/name-types :harvest/tree-class-occurrence-recorded :classification/task-classified)
                #{:sheet/tick-cancelled :sheet/tree-tick-completed :sheet/node-execution-completed})
   :tags #{[:tick source-tick-id]}
   :predicate-fn
   (fn [existing]
     (occurrence-admissible?
      existing source-sheet-id source-tick-id source-node-id
      source-completion-event-id assigned-tree-id verdict))})

(defn shape-coherence-reported?
  [events tree-class source-sheet-id source-tick-id]
  (reduce (fn [_ event]
            (if (and (names/same-name? :harvest/shape-coherence-reported (:event/type event))
                     (= tree-class (:tree-class event))
                     (= source-sheet-id (:source-sheet-id event))
                     (= source-tick-id (:source-tick-id event)))
              (reduced true)
              false))
          false
          events))

(defn shape-coherence-report-cas
  [tree-class source-sheet-id source-tick-id]
  {:types (names/name-types :harvest/shape-coherence-reported)
   :tags #{[:tick source-tick-id]}
   :predicate-fn
   (fn [existing]
     (not (shape-coherence-reported? existing tree-class source-sheet-id source-tick-id)))})

(defn domain-deferral-recorded-for-occurrence?
  "RS-6 weed (ClassificationIsOnePerCampaign): true when the stream already
   carries a domain-axis deferral for this campaign occurrence. Command ids
   are not part of the identity: a retried tick carries a fresh one."
  [events source-sheet-id source-tick-id]
  (boolean
   (some (fn [event]
           (and (names/same-name? :classification/task-classification-deferred (:event/type event))
                (= :domain-coverage (:fallback-source event))
                (= source-sheet-id (:source-sheet-id event))
                (= source-tick-id (:source-tick-id event))))
         events)))

;; --- Reranker ---

;; --- Unified ontology ---

(defn get-concepts [ctx & [opts]] (ontology-lib/get-concepts ctx (or opts {})))

(defn get-concept-by-uri [ctx oid uri]
  (ontology-lib/get-concept-by-uri ctx oid uri))

(defn get-narrower-concepts
  "Get all concepts that are narrower than the given `tree-class:<id>` URI.

   The answer comes from the learning ontology: the observed trees that are
   `learning:instanceOf` the tree class, plus the `learning:DomainFamily` targets that are
   `skos:broader` it, each as `tree-class:<child-id>`. A tenant with no learning ontology reads
   as empty. The URI of any other kind of concept is refused: the classifier's walk-down is the
   one caller and it asks only about tree classes."
  [ctx uri]
  (when-not (and (string? uri) (str/starts-with? uri tree-class-uri-prefix))
    (throw (ex-info "Narrower concepts are read for a tree class only"
                    {:uri uri :expected-prefix tree-class-uri-prefix})))
  (let [parent-id (tree-class-uri->target-id uri)
        instances (learning-incoming-source-ids ctx "learning:instanceOf"
                                                [(learning-target-uri :tree-class parent-id)])
        families (map #(learning-target-uri->target-id (:uri %))
                      (learning-parent-family-concepts ctx parent-id))]
    (into #{} (map #(str tree-class-uri-prefix %)) (concat instances families))))

(defn- nearest-listed-families
  "The listed families nearest `task-text` by meaning, at most `family-label-list-bound`, read
   through the library's search over the family index. A failed search propagates."
  [ctx task-text]
  (let [bound family-label-list-bound
        found (learning-read
               (ontology-lib/search ctx learning/learning-ontology-id
                                    {:query-text task-text
                                     :classes [learning/learning-domain-family-class]
                                     :signals #{:late-interaction}
                                     :late-interaction-index family-index-id
                                     :min-scores {:late-interaction 0.0}
                                     :windows {:late-interaction (* 2 bound)}
                                     :limit bound})
               [])]
    (into [] (comp (filter #(and (map? %)
                                 (= learning/learning-domain-family-class (:entity-type %))
                                 (family-concept-id %)))
                   (map (fn [c]
                          {:target-id (family-concept-id c)
                           :domain-label (:label c)
                           :parent-id (broader-parent-id c)})))
          (sort-by :created-at #(compare %2 %1) found))))

(defn existing-domain-families
  "CV-A item 1 (`DomainChildIdentityIsStable`, `DomainChildrenAreAlwaysConsidered`):
   every domain family, TENANT-WIDE across every parent — a target of class
   `learning:DomainFamily` in the learning ontology with a non-blank :label that is
   not marked undescribed (the placeholder a target holds before it is labelled), bounded by
   `family-label-list-bound`, most-recently-minted first.

   Without a `task-text`, or when the context defines no `family-index-id` in `:ontology/indexes`,
   the list is the newest families. With both, it is the families nearest the task by meaning,
   so an older relevant family is listed whatever the number of newer ones; the order stays
   most-recently-minted first.

   Returns [{:target-id :domain-label :parent-id} ...] — :parent-id is the
   family's own birth shape (its first skos:broader target), nil when the
   target carries none.

   A genuine read failure, a failed search included, PROPAGATES — never caught here. The
   classifier's `:domain-families-fn` seam (and the reranker's label-list builder) decide
   how a failure is handled; a lookup that cannot be resolved must defer,
   never silently read as \"no families\" (DomainCoverageIsJudgedNotInferred).

   The newest read asks the library for the newest `family-label-list-bound` families. A family
   with no label, or marked undescribed, is not listed and no read option says so, so the read
   widens until the bound of listed families is met or the families are exhausted."
  ([ctx] (existing-domain-families ctx nil))
  ([ctx task-text]
   (if (and (string? task-text)
            (not (str/blank? task-text))
            (contains? (:ontology/indexes ctx) family-index-id))
     (nearest-listed-families ctx task-text)
     (let [bound family-label-list-bound
           listed (loop [limit bound]
                    (let [read (learning-families ctx limit)
                          found (into [] (keep (fn [c]
                                                 (when-let [id (family-concept-id c)]
                                                   {:target-id id
                                                    :domain-label (:label c)
                                                    :parent-id (broader-parent-id c)})))
                                      read)]
                      (if (or (>= (count found) bound) (< (count read) limit))
                        found
                        (recur (* 2 limit)))))]
       (into [] (take bound) listed)))))

(defn existing-domain-child-labels
  "R-Inject specialisation (weed 1.1, DomainChildIdentityIsStable): the labels
   of a tree-class candidate's existing domain children — the
   `learning:DomainFamily` targets `skos:broader` it whose :label is a judged
   domain label (non-blank and not marked undescribed). Shown to the reranker so a repeat of a known
   domain REUSES the label instead of coining a variant that would mint a
   sibling. Best-effort: a failed read yields nil (the reranker simply is not
   shown children; RS-2's own lookup still defers on failure)."
  [ctx target-id]
  (try
    (->> (learning-parent-family-concepts ctx target-id)
         (keep (fn [concept] (when (family-concept-id concept) (:label concept))))
         sort
         vec
         not-empty)
    (catch Exception _ nil)))

(defn- domain-label-for
  "RS-5 (gap B): the domain label lives on the class's target in the learning
   ontology — RS-3's `mint-domain-child` records the judged domain label on the
   family's target at birth (RS-P2: the command path, never a description body
   write — CC-6) — never in the class's description. Returns nil (no ctx/class-id, no family target, a blank label,
   or a target marked undescribed) so an ordinary tree-class's harvest
   stays byte-shaped."
  [ctx class-id]
  (when (and ctx class-id)
    (:label (learning-family-concept ctx class-id))))

(defn harvest-body
  "The body a harvest mints its behavior with. A harvest copies the class's claims that are not
   retired and takes its summary from the class, so the body states no knowledge of its own:
   only the occurrence count the copy records and, for a domain family (the 4-arity,
   `domain-label-for`), the family's domain label, which lives on the family's target and not
   in its description. Returns nil when the class has no description yet."
  ([desc occurrences] (harvest-body nil desc occurrences nil))
  ([ctx desc occurrences class-id]
   (when desc
     (cond-> {:capabilities                  []
              :strengths                     []
              :weaknesses                    []
              :representative-uses           []
              :avoid-when                    []
              :summary                       ""
              :version                       1
              :consolidated-from-event-count occurrences}
       (domain-label-for ctx class-id)
       (assoc :domain-label (domain-label-for ctx class-id))))))

(defn classify-behaviors
  "R05b: pure behavioral classification. Given a task signature +
   threshold (+ optional :structural-context + :top-n), returns the
   top-N behavioral-subtree examples from the R05a Layer-2 corpus.

   The corpus is FEW-SHOT EXAMPLE MATERIAL for the recursive RLM
   researcher, NOT a routing taxonomy. classify-behaviors returns
   top-N candidates with reasoning + recommended-pattern snippets;
   the model reasons over them and decides reuse/adapt/mint.

   Args:
     ctx  — context with :event-store / :tenant-id / etc. (passed
            through to search-descriptions)
     opts — {:task-signature :threshold :structural-context :top-n}
       :task-signature      — required string. Caller-built static-config
                              text (same shape classify-task receives).
       :threshold           — required double in [0.0, 1.0]. Candidates
                              below this drop out of the result.
       :structural-context  — optional UUID. The structural tree-class
                              already assigned to this task (typically
                              the :assigned-tree-id from a prior
                              classify-task call). When provided, the
                              candidate set is narrowed via the
                              behavior:composes-into graph to behaviors
                              that compose into this shell. RETRIEVAL
                              HINT — when the narrowed set is empty
                              (no Layer-2 behaviors compose into this
                              shell yet), the result FALLS BACK to the
                              unfiltered candidate set so the model
                              still sees relevant examples.
       :top-n               — optional int. Maximum number of behavioral
                              candidates to return above threshold.
                              Defaults to 3.

   Returns:
     {:behaviors        [{:behavior-id <uuid>
                          :confidence <0.0-1.0>
                          :was-fresh-mint? <bool>
                          :reasoning <string>
                          :rerank-source <:reranker | :colbert-fallback
                                          | :timeout-fallback>}
                         ...]
      :rerank-fallback? <bool>}

   When NO candidate passes :threshold, :behaviors carries exactly one
   fresh-mint marker with :was-fresh-mint? true + a fresh UUID +
   reasoning string. Per R01 (+ RR-1): :rerank-fallback? is derived from
   top-1's :rerank-source — true for any member of
   `rerank-fallback-sources` (:colbert-fallback OR :timeout-fallback)."
  [ctx opts]
  (when-let [err (m/explain classify-behaviors-opts-schema opts)]
    (throw (ex-info "Invalid classify-behaviors opts"
                    {:explain err
                     :opts opts})))
  (let [{:keys [task-signature threshold top-n structural-context model]
         :or {top-n default-classify-behaviors-top-n}} opts
        searched (search-descriptions-or-failure ctx
                   {:query task-signature
                    :granularity :behavioral-subtree
                    :rerank-with-intent behavioral-classifier-intent
                    :k (* 2 top-n)
                    :model model})]
    (if-let [failure (:retrieval-failure searched)]
      {:behaviors []
       :outcome :uncertain
       :rerank-fallback? false
       :retrieval-failure failure}
      (let [candidates (:candidates searched)
            filtered (if structural-context
                   (let [composer-ids (into #{} (map str) (structural-composers ctx structural-context))
                         composer? (fn [c]
                                     (contains? composer-ids
                                                (str (-> c :document-metadata :target-id))))
                         composers (filterv composer? candidates)
                         non-composers (filterv (complement composer?) candidates)]
                     (vec (distinct (concat composers non-composers))))
                   candidates)
        top-1 (first filtered)
        rerank-fallback? (and (some? top-1)
                              (rerank-fallback?* top-1))
        above-threshold (filter #(let [s (or (:fitness-score %) 0.0)]
                                   (>= s threshold))
                                filtered)
        kept (take top-n above-threshold)]
    (cond
      rerank-fallback?
      {:behaviors
       (mapv (fn [c]
               {:behavior-id (coerce-to-uuid
                               (-> c :document-metadata :target-id))
                :confidence (or (:fitness-score c) 0.0)
                :was-fresh-mint? false
                :reasoning (or (:reasoning c)
                               (some-> (:rerank-failure c) rerank-failure-reasoning)
                               "")
                :rerank-source (:rerank-source c)})
             (take top-n filtered))
       :outcome :uncertain
       :rerank-fallback? true}

      (seq kept)
      {:behaviors
       (mapv (fn [c]
               {:behavior-id (coerce-to-uuid
                               (-> c :document-metadata :target-id))
                :confidence (or (:fitness-score c) 0.0)
                :was-fresh-mint? false
                :reasoning (or (:reasoning c) "")
                :rerank-source (:rerank-source c)})
             kept)
       :outcome :matched
       :rerank-fallback? rerank-fallback?}

      :else
      {:behaviors
       [{:behavior-id (random-uuid)
         :confidence 0.0
         :was-fresh-mint? true
         :reasoning (if (seq candidates)
                      "No candidate above threshold; minting fresh"
                      "No behavioral candidates returned; minting fresh")
         :rerank-source (:rerank-source top-1)}]
       :outcome :novel
       :rerank-fallback? rerank-fallback?})))))

;; --- Learning ontology ---

(defn learning-target-class
  "The class of the description targets at a granularity."
  [granularity]
  (get learning/learning-target-classes granularity))

(defn claim-property
  "The relationship that links a claim of a kind to its target."
  [kind]
  (get learning/claim-properties kind))

(defn workflow-class-operation?
  "Whether a learning operation, `[operation request]`, writes a concept of the workflow
   class: it creates one or sets the class of one."
  [[_ request]]
  (or (= learning/workflow-class (:entity-type request))
      (= learning/workflow-class (get-in request [:changes :entity-type]))))

(defn learning-ontology-operations
  "The library operations that create the learning ontology and declare its whole
   schema, for one atomic append."
  []
  (into [[:create-ontology {:ontology-id learning/learning-ontology-id
                            :name "ORC learning ontology"
                            :scope :learning
                            :base-uri "learning:"
                            :description "Every description target, description claim and their relationships for one tenant."}]]
        (map (fn [[op request]] [op (assoc request :ontology-id learning/learning-ontology-id)]))
        learning/schema-operations))

(def ^:private claim-internal-attributes
  "The claim attributes the representation adds to the fold's own fields."
  [:position :retired? :retirement :retirement-position])

(defn description-value
  "The part of a fold node that the learning ontology represents: `:current`, and for a
   claim-backed target `:claims`, `:retired-claims` and `:updated-at`. A wholesale
   target has `:current` alone."
  [node]
  (select-keys node [:current :claims :retired-claims :updated-at]))

(defn learning-claim-uri
  "The identity of a claim node: `claim:` and the claim identifier exactly as recorded."
  [claim-id]
  (str "claim:" claim-id))

(defn- claim-entry-description
  "A claim node's description: its content, or its identifier when the content is blank."
  [claim]
  (let [content (:content claim)]
    (if (and (string? content) (not (str/blank? content)))
      content
      (str (:claim-id claim)))))

(defn- wanted-claim-entries
  "The claim nodes a fold value calls for, live claims first in the fold's order, then
   retired claims in retirement order, each without a position."
  [value]
  (into (mapv (fn [claim]
                {:uri (learning-claim-uri (:claim-id claim))
                 :kind (:kind claim)
                 :description (claim-entry-description claim)
                 :attributes (dissoc claim :kind)})
              (:claims value))
        (map-indexed (fn [i {:keys [claim] :as record}]
                       {:uri (learning-claim-uri (:claim-id claim))
                        :kind (:kind claim)
                        :description (claim-entry-description claim)
                        :attributes (assoc (dissoc claim :kind)
                                           :retired? true
                                           :retirement (dissoc record :claim)
                                           :retirement-position i)}))
        (:retired-claims value)))

(defn- target-entry
  "The target concept a fold value calls for. A target that has no fold value yet, one a
   link or a mint names before any description, is minimal: it holds no description."
  [granularity target-id value]
  {:uri (learning-target-uri granularity target-id)
   :class (learning-target-class granularity)
   :label (str target-id)
   :description (str (name granularity) " " target-id)
   :attributes (if (empty? value)
                 {}
                 (cond-> {:living-description (:current value)}
                   (contains? value :claims) (assoc :claim-backed? true)
                   (contains? value :updated-at) (assoc :description-updated-at (:updated-at value))))})

(defn- with-positions
  "Give each wanted claim its creation position: the one it already has, or the next
   free one, in the order given."
  [wanted existing]
  (let [known (into {} (keep (fn [e] (when-let [p (get-in e [:attributes :position])] [(:uri e) p]))) existing)]
    (first (reduce (fn [[out next-position] entry]
                     (if-let [p (get known (:uri entry))]
                       [(conj out (assoc-in entry [:attributes :position] p)) next-position]
                       [(conj out (assoc-in entry [:attributes :position] next-position)) (inc next-position)]))
                   [[] (inc (reduce max -1 (vals known)))]
                   wanted))))

(defn description->representation
  "The learning-ontology representation of one target's fold value, as the target
   concept and its claim nodes in the order they are created. A fold value is
   `{:current}` for a wholesale target and `{:current :claims :retired-claims
   :updated-at}` for a claim-backed one."
  [granularity target-id value]
  {:target (target-entry granularity target-id value)
   :claims (with-positions (wanted-claim-entries value) nil)})

(defn- entry->claim
  "A claim entry's fold claim: its attributes without the representation's own, and its kind."
  [{:keys [kind attributes]}]
  (assoc (apply dissoc attributes claim-internal-attributes) :kind kind))

(defn representation->description
  "The fold value a representation stands for: live claims by creation position,
   retired claims by retirement position. A minimal target, one a link or a mint created
   before any description, stands for none: nil."
  [{:keys [target claims]}]
  (let [attributes (:attributes target)
        retired? #(get-in % [:attributes :retired?])
        live (sort-by #(get-in % [:attributes :position]) (remove retired? claims))
        retired (sort-by #(get-in % [:attributes :retirement-position]) (filter retired? claims))]
    (when (contains? attributes :living-description)
      (cond-> {:current (:living-description attributes)}
        (:claim-backed? attributes)
        (assoc :claims (mapv entry->claim live)
               :retired-claims (mapv #(assoc (get-in % [:attributes :retirement]) :claim (entry->claim %)) retired))

        (contains? attributes :description-updated-at)
        (assoc :updated-at (:description-updated-at attributes))))))

(defn- derived-uuid
  "A UUID that is a function of `parts` alone: the same parts name the same identifier on every
   path and in every process."
  [& parts]
  (java.util.UUID/nameUUIDFromBytes
   (.getBytes ^String (str/join "\u0001" (cons "orc-learning-ontology" (map str parts))) "UTF-8")))

(defn target-concept-id
  "The library identifier ORC chooses for the concept of the target at `uri` when it creates
   it. `retirements` is the number of earlier concepts of the same target that ORC's own
   lifecycle decisions retired (a merge away, a deletion): the library never reuses a retired
   identifier, so a target decided again after one gets the next."
  [uri retirements]
  (derived-uuid "target" uri retirements))

(defn claim-concept-id
  "The library identifier ORC chooses for a claim's concept. A claim's identity is its own,
   whichever target holds it, so a merge leaves it as it is."
  [claim-uri]
  (derived-uuid "claim" claim-uri))

(defn claim-relationship-id
  "The library identifier ORC chooses for the relationship from a target to a claim of one
   kind. `kind-changes` is the number of times the claim's kind has changed before: a change
   retracts the relationship and the library never reuses a retracted identifier, so each
   kind a claim moves to is named by the count that reaches it, a claim that returns to an
   earlier kind included."
  [claim-uri kind-changes]
  (derived-uuid "claim-link" claim-uri kind-changes))

(defn link-relationship-id
  "The library identifier ORC chooses for a hierarchy, composition or instance link between
   two targets. `departures` is the number of times the link's object was left as the
   source's instance-of parent before: the one link ORC retracts (an observed tree's
   parent) is named anew by that count when the tree returns to a parent it left."
  [source-uri predicate target-uri departures]
  (derived-uuid "link" source-uri predicate target-uri departures))

(defn- claim-operations
  "The operations that bring one stored claim node to the wanted one, or that create it.
   With `derive?`, ORC chooses the identifier of everything it creates; `stored` then
   carries `:kind-changes`, the number of times its kind has changed."
  [oid target-uri stored wanted derive?]
  (let [create-link (fn [kind kind-changes]
                      [:create-relationship (cond-> {:source-ontology-id oid :source-uri target-uri
                                                     :target-ontology-id oid :target-uri (:uri wanted)
                                                     :predicate (claim-property kind)}
                                              derive? (assoc :relationship-id
                                                             (claim-relationship-id (:uri wanted) kind-changes)))])]
    (if (nil? stored)
      [[:create-concept (cond-> {:ontology-id oid :uri (:uri wanted) :label (str (get-in wanted [:attributes :claim-id]))
                                 :description (:description wanted) :entity-type learning/learning-claim-class
                                 :attributes (:attributes wanted)}
                          derive? (assoc :concept-id (claim-concept-id (:uri wanted))))]
       (create-link (:kind wanted) 0)]
      (do
        (when (not= (get (:attributes stored) :evidence-basis ::absent)
                    (get (:attributes wanted) :evidence-basis ::absent))
          (throw (ex-info "A claim's evidence basis is write-once"
                          {:claim (:uri wanted)
                           :stored (get-in stored [:attributes :evidence-basis])
                           :wanted (get-in wanted [:attributes :evidence-basis])})))
        (let [changes (cond-> {}
                        (not= (:attributes stored) (:attributes wanted)) (assoc :attributes (:attributes wanted))
                        (not= (:description stored) (:description wanted)) (assoc :description (:description wanted)))]
          (cond-> []
            (seq changes)
            (conj [:update-concept {:ontology-id oid :concept-id (:concept-id stored) :changes changes}])

            (not= (:kind stored) (:kind wanted))
            (into [[:retract-relationship {:ontology-id oid :relationship-id (:relationship-id stored)}]
                   (create-link (:kind wanted) (inc (or (:kind-changes stored) 0)))])))))))

(defn representation-operations
  "The library operations that turn a target's stored representation (`stored`, from
   `read-representation`, nil when absent) into the representation of the fold value
   `value`: create or update the target, create new claims with their relationship,
   update changed attributes, replace a relationship whose kind changed. Equal values
   give no operations. A new claim's position follows the stored ones. A claim whose
   evidence basis would change is an error, since the basis is write-once. A new target
   takes `:class` when given, its granularity's class otherwise, and `:label` and `:description`
   when given. A stored target's label and description are left as they are. An empty value leaves a
   stored target as it is. With `:derive-ids?`, ORC chooses the identifier of every concept and
   relationship it creates (`target-concept-id` of the new target's `:retirements`, and, for a
   claim, `claim-concept-id` and `claim-relationship-id`), and each stored claim carries
   `:kind-changes`."
  ([stored granularity target-id value]
   (representation-operations stored granularity target-id value nil))
  ([stored granularity target-id value {:keys [class label description derive-ids? retirements]}]
  (let [oid learning/learning-ontology-id
        target (cond-> (target-entry granularity target-id value)
                 label (assoc :label label)
                 description (assoc :description description))
        wanted (with-positions (wanted-claim-entries value) (:claims stored))
        stored-by-uri (into {} (map (juxt :uri identity)) (:claims stored))]
    (into (cond
            (nil? stored)
            [[:create-concept (cond-> {:ontology-id oid :uri (:uri target) :label (:label target)
                                       :description (:description target) :entity-type (or class (:class target))
                                       :attributes (:attributes target)}
                                derive-ids? (assoc :concept-id (target-concept-id (:uri target) (or retirements 0))))]]

            (empty? value) []

            (not= (get-in stored [:target :attributes]) (:attributes target))
            [[:update-concept {:ontology-id oid :concept-id (get-in stored [:target :concept-id])
                               :changes {:attributes (:attributes target)}}]]

            :else [])
          (mapcat #(claim-operations oid (:uri target) (get stored-by-uri (:uri %)) % (boolean derive-ids?)))
          wanted))))

(defn- epoch-millis
  "The epoch milliseconds of a timestamp: an OffsetDateTime, an Instant or a Date."
  ^long [t]
  (cond (instance? java.time.OffsetDateTime t) (.toEpochMilli (.toInstant ^java.time.OffsetDateTime t))
        (instance? java.time.Instant t) (.toEpochMilli ^java.time.Instant t)
        (instance? java.util.Date t) (.getTime ^java.util.Date t)
        :else (throw (ex-info "Unsupported command timestamp" {:timestamp t :type (type t)}))))

(defn derived-claim-id
  "The identity of the claim a command's `idx`th delta creates, known before the decision
   commits, as a version 7 layout UUID string that sorts in creation order: the command's
   timestamp in epoch milliseconds (48 bits), the version, the delta's position (12 bits),
   the RFC 4122 variant, then 62 bits of a SHA-256 hash of the target type, the target
   identifier, the command's identifier and the position."
  [granularity target-id command-id command-timestamp idx]
  (when (>= idx 4096)
    (throw (ex-info (str "Delta position " idx " does not fit the claim identity (limit 4095)")
                    {:position idx})))
  (let [digest (.digest (java.security.MessageDigest/getInstance "SHA-256")
                        (.getBytes (str "claim:" granularity ":" (pr-str target-id) ":" command-id ":" idx)
                                   "UTF-8"))
        hash-bits (.getLong (java.nio.ByteBuffer/wrap digest 0 8))
        msb (bit-or (bit-shift-left (epoch-millis command-timestamp) 16) 0x7000 idx)
        lsb (bit-or (unchecked-long 0x8000000000000000)
                    (bit-and hash-bits 0x3FFFFFFFFFFFFFFF))]
    (str (java.util.UUID. (unchecked-long msb) (unchecked-long lsb)))))

(defn derived-claim-ids
  "The identities a command's deltas carry, a vector aligned with `deltas`: the derived
   identity where a delta adds a claim and nil where it adds none. The same command
   identifier and timestamp derive the same vector."
  [granularity target-id command-id command-timestamp deltas]
  (into [] (map-indexed (fn [idx delta]
                          (when (= :add (:operation delta))
                            (derived-claim-id granularity target-id command-id command-timestamp idx))))
        deltas))

(def learning-mint-events
  "The events that name a target's kind: the minting of a domain family and of a behavior."
  (names/name-types :classification/domain-child-minted
                    :classification/behavioral-subtree-minted))

(def learning-fact-events
  "The decisions that state a fact about a target's kind, name or links that its description
   value does not hold: the minting of a domain family or a behavior, and a metadata decision."
  (set/union learning-mint-events metadata-events))

(defn learning-decision-event?
  "Whether an event records a learning decision: a wholesale description body, a batch
   of claim deltas, a target's metadata, or the minting of a domain family or a behavior."
  [event]
  (contains? (set/union description-events claim-events metadata-events learning-mint-events) (:event/type event)))

(defn decision-target
  "The `[granularity target-id]` a learning decision event is about."
  [event]
  (let [type (:event/type event)]
    (cond (or (contains? claim-events type) (contains? metadata-events type))
          [(:granularity event) (:target-identifier event)]
          (= :classification/domain-child-minted (names/canonical-name type)) [:tree-class (:child-tree-id event)]
          (= :classification/behavioral-subtree-minted (names/canonical-name type)) [:tree-fingerprint (:target-id event)]
          :else [(:target-type event) (:target-id event)])))

(defn lifecycle-result
  "The result of a lifecycle decision: its event, then the prepared events, under the
   prepared guard. An anomaly from the library is the result, and nothing is appended."
  [event prepared]
  (if (:cognitect.anomalies/category prepared)
    prepared
    {:command-result/events (into [event] (:command-result/events prepared))
     :command-result/cas (:command-result/cas prepared)}))

(defn merged-representation
  "The survivor's stored representation as the library's merge leaves it: the survivor's
   claims, then the merged-away target's, which now belong to the survivor. The merged-away
   claims carry no position, so the representation operations number them after the
   survivor's own, in order."
  [source survivor]
  (update survivor :claims into (map #(update % :attributes dissoc :position)) (:claims source)))

(defn misnamed-anomaly [[granularity target-id]]
  {:cognitect.anomalies/category :cognitect.anomalies/incorrect
   :cognitect.anomalies/message "The target is named otherwise than its learning history names it"
   :granularity granularity :target-identifier target-id})

(defn touched-targets
  "The `[granularity target-id]` targets a description or lifecycle event is about: the
   one target of a learning decision, and both the merged-away target and the survivor of
   a merge."
  [event]
  (case (names/canonical-name (:event/type event))
    :living-description/targets-merged
    [[(:granularity event) (:source-identifier event)]
     [(:granularity event) (:survivor-identifier event)]]

    :living-description/target-deleted
    [[(:granularity event) (:target-identifier event)]]

    [(decision-target event)]))

(defn learning-target-tags
  "The event tags under which every learning event about a target is recorded: the
   description tag of a whole body an earlier ORC recorded, the claim-set tag of its
   claim deltas, and, for a target identified by a UUID, the raw description tag that a
   minted behavioral subtree's body carries."
  [granularity target-id]
  (cond-> [[:description-target (description-target-uuid granularity target-id)]
           [:claim-target (claim-target-uuid granularity target-id)]]
    (uuid? target-id) (conj [:description-target target-id])))

(defn claim-set-guard
  "The guard of a decision that changes a target's claim set: no claim-set event for the target
   after `head`, the tenant's latest event as the decision read it BEFORE it read the claim-set
   version it rests on (see `record-claim-deltas`)."
  [target-uuid head]
  (cond-> {:types claim-set-events
           :tags #{[:claim-target target-uuid]}
           :predicate-fn no-events?}
    head (assoc :after head)))

(defn claim-deltas-recorded-event
  "The `claim-deltas-recorded` decision event for `deltas` against a target's claim set at
   `claim-set-version`. The identities of the claims its `:add` deltas create are derived from
   `command-id` and `command-timestamp` before the decision commits."
  [{:keys [granularity target-identifier deltas evidence-event-count claim-set-version
           model-provenance request-id command-id command-timestamp recorded-at]}]
  (es/->event
    {:type :living-description/claim-deltas-recorded
     :tags #{[:claim-target (claim-target-uuid granularity target-identifier)]}
     :body (cond-> {:granularity granularity
                    :target-identifier target-identifier
                    :deltas deltas
                    :evidence-event-count (or evidence-event-count 0)
                    :claim-set-version claim-set-version
                    :claim-ids (derived-claim-ids granularity target-identifier
                                                  command-id command-timestamp deltas)
                    :recorded-at (or recorded-at (now-str))}
             (some? model-provenance) (assoc :model-provenance model-provenance)
             (some? request-id) (assoc :request-id request-id))}))

(defn target-metadata-set-event
  "The `target-metadata-set` decision event: the graph keys `metadata` states, when it states
   any, and the label `name` gives the target's concept, when it is given."
  ([granularity target-identifier metadata name]
   (target-metadata-set-event granularity target-identifier metadata name (now-str)))
  ([granularity target-identifier metadata name recorded-at]
   (es/->event
    {:type :living-description/target-metadata-set
     :tags (set (learning-target-tags granularity target-identifier))
     :body (cond-> {:granularity granularity
                    :target-identifier target-identifier
                    :recorded-at recorded-at}
             (seq metadata) (assoc :metadata metadata)
             (some? name) (assoc :name name))})))

(defn birth-claim-deltas
  "The claim deltas a mint records for the knowledge its `body` states: its capabilities,
   representative uses, guards, strengths and weaknesses, each an `:add` on the basis its
   provenance gives: `:authored` for a human, `:agent-minted` for the researcher. A confidence
   and an evidence count the body states are not carried: a claim's confidence is derived from
   its support. The dates an agent's body states are not carried either, since only a
   conversion of a whole body dates a claim; a claim an agent mints is dated by the mint."
  [body provenance]
  (let [basis (case provenance :agent-minted :agent-minted :authored)
        deltas (legacy-body->claim-deltas body basis)]
    (if (= :agent-minted basis) (mapv #(dissoc % :created-at :last-reinforced-at) deltas) deltas)))

(defn decision-values
  "The fold values the learning decision `events` leave their targets with. `prior` is
   the learning events already recorded, in order; only those about the touched targets
   are folded. Each decision event is then applied with today's fold, and the result
   maps every touched `[granularity target-id]` to its value after, as
   `description-value` shapes it."
  [prior events]
  (let [targets (distinct (mapcat touched-targets events))
        wanted (set targets)
        before (descriptions {} (filter #(some wanted (touched-targets %)) prior))
        after (reduce descriptions* before events)]
    (into {} (map (fn [target] [target (description-value (get-in after target))])) targets)))

(defn target-values
  "The fold values the learning events `prior` leave `targets` with, as `description-value`
   shapes them, for every `[granularity target-id]` in `targets`."
  [prior targets]
  (let [wanted (set targets)
        state (descriptions {} (filter #(some wanted (touched-targets %)) prior))]
    (into {} (map (fn [target] [target (description-value (get-in state target))])) wanted)))

(def empty-ledger
  "What ORC has written about its targets so far, as its decision events imply it. Nothing
   in it is read back from the learning ontology: `:positions` (target URI to claim URI to the
   creation position the write gave it), `:kinds` (claim URI to the kind last written),
   `:kind-changes` (claim URI to the number of times that kind changed), `:parents` (an
   observed tree's URI to the URI of the tree class it was last written an instance of) and
   `:departures` (`[source-uri predicate target-uri]` to the number of times an instance-of
   parent was left) and `:retirements` (target URI to the number of its concepts ORC's own
   lifecycle decisions retired: a merge away and a deletion each retire the one it held)."
  {:positions {} :kinds {} :kind-changes {} :parents {} :departures {} :retirements {}})

(defn- ledger-target-step
  "The ledger after a decision left `target` with fold value `value`."
  [ledger [granularity target-id] value]
  (let [uri (learning-target-uri granularity target-id)
        entries (wanted-claim-entries value)
        known (into [] (map (fn [[claim-uri position]] {:uri claim-uri :attributes {:position position}}))
                    (get-in ledger [:positions uri]))
        positions (into {} (map (juxt :uri #(get-in % [:attributes :position]))) (with-positions entries known))
        ledger (assoc-in ledger [:positions uri] positions)
        ledger (reduce (fn [ledger {claim-uri :uri kind :kind}]
                         (let [written (get-in ledger [:kinds claim-uri])]
                           (cond-> (assoc-in ledger [:kinds claim-uri] kind)
                             (and written (not= written kind)) (update-in [:kind-changes claim-uri] (fnil inc 0)))))
                       ledger entries)
        parent (when (and (= :tree-fingerprint granularity) (some? (:parent-tree-id (:current value))))
                 (learning-target-uri :tree-class (:parent-tree-id (:current value))))
        left (get-in ledger [:parents uri])]
    (cond-> ledger
      parent (assoc-in [:parents uri] parent)
      (and parent left (not= parent left)) (update-in [:departures [uri learning/instance-of-property left]] (fnil inc 0)))))

(defn ledger-step
  "The ledger after `event`, with `state` the description state after it: every target the
   event is about is brought to the value `state` holds for it, and a lifecycle decision
   counts the concept it retires. One event is one step, whether it was committed alone or
   with others."
  [ledger event state]
  (let [ledger (reduce (fn [ledger target] (ledger-target-step ledger target (description-value (get-in state target))))
                       ledger
                       (touched-targets event))]
    (case (names/canonical-name (:event/type event))
      :living-description/targets-merged
      (update-in ledger [:retirements (learning-target-uri (:granularity event) (:source-identifier event))] (fnil inc 0))

      :living-description/target-deleted
      (update-in ledger [:retirements (learning-target-uri (:granularity event) (:target-identifier event))] (fnil inc 0))

      ledger)))

(defn learning-ledger-reduce
  "The reducer of the tenant's learning ledger read model: `{:fold state :ledger ledger}`,
   `state` being the description state without the versions each node keeps in `:history`
   (nothing in a learning decision reads them, and the fold goes on from the state without
   them to the same values), and `ledger` what ORC has written, as `ledger-step` keeps it."
  [model event]
  (let [{:keys [fold ledger]} (or (not-empty model) {:fold {} :ledger empty-ledger})
        after (descriptions* fold event)
        after (reduce (fn [state target] (cond-> state (get-in state target) (update-in target dissoc :history)))
                      after
                      (touched-targets event))]
    {:fold after :ledger (ledger-step ledger event after)}))

(defn learning-fold
  "ORC's fold of the learning decision `events`, in order, over `model`, the learning ledger
   read model's `{:fold state :ledger ledger}` before them. Returns one step per event:
   `{:event event :values [[target value-after]] :before {target value} :ledger ledger}`, with
   `value-after` the value of the event's target after it as `description-value` shapes it,
   `before` its value before it, and `ledger` what ORC had written before the event. A mint
   names a target's kind and states no value: its target's value is empty before and after."
  [{:keys [fold ledger]} events]
  (first
   (reduce (fn [[steps state ledger] event]
             (let [target (decision-target event)
                   after (descriptions* state event)
                   mint? (contains? learning-mint-events (:event/type event))]
               [(conj steps {:event event
                             :values [[target (if mint? {} (description-value (get-in after target)))]]
                             :before {target (if mint? {} (description-value (get-in state target)))}
                             :ledger ledger})
                after
                (ledger-step ledger event after)]))
           [[] (or fold {}) (or ledger empty-ledger)]
           events)))

(def ^:private behavior-class (:behavioral-subtree learning/learning-target-classes))

(defn- id-seq
  "The identifiers a carried key holds, whatever collection holds them."
  [x]
  (cond (nil? x) [] (or (sequential? x) (set? x)) (vec x) :else [x]))

(defn- target-ref [granularity id]
  {:granularity granularity :id id :uri (learning-target-uri granularity id)})

(defn- mint-facts
  "The kinds, links and names the fact events state: a minted family is a domain family under
   its parent, a minted behavior is a behavior, and a metadata decision that names a target
   gives its concept that label."
  [events]
  (reduce (fn [facts event]
            (case (names/canonical-name (:event/type event))
              :classification/domain-child-minted
              (let [family (target-ref :tree-class (:child-tree-id event))]
                (cond-> (-> facts
                            (assoc-in [:kinds (:uri family)] learning/learning-domain-family-class)
                            (assoc-in [:families (:uri family)]
                                      {:label (:domain-label event)
                                       :description (or (:birth-description event)
                                                        (str "Domain child of " (:parent-tree-id event)))}))
                  (some? (:parent-tree-id event))
                  (update :links conj [family "skos:broader" (target-ref :tree-class (:parent-tree-id event))])))

              :classification/behavioral-subtree-minted
              (assoc-in facts [:kinds (:uri (target-ref :tree-fingerprint (:target-id event)))] behavior-class)

              :living-description/target-metadata-set
              (let [target (target-ref (:granularity event) (:target-identifier event))]
                (cond-> facts
                  (some? (:name event)) (assoc-in [:labels (:uri target)] {:ref target :name (:name event)})))

              facts))
          {:kinds {} :links [] :families {} :labels {}}
          events))

(defn- stored-representation
  "What the learning ontology holds of a target before a decision, as ORC's own events say it
   was written, in the shape `read-representation` reads it: the fold value `value` the target
   had, each claim at the position, with the identifiers and the kind changes the `ledger`
   records. Nothing is read from the library but the target's `concept-id`."
  [ledger granularity target-id value concept-id]
  (let [target (target-entry granularity target-id value)
        positions (get-in ledger [:positions (:uri target)] {})]
    {:target {:uri (:uri target) :concept-id concept-id :attributes (:attributes target)}
     :claims (mapv (fn [{claim-uri :uri :as entry}]
                     (let [kind-changes (get-in ledger [:kind-changes claim-uri] 0)]
                       (-> entry
                           (assoc-in [:attributes :position] (get positions claim-uri))
                           (assoc :concept-id (claim-concept-id claim-uri)
                                  :relationship-id (claim-relationship-id claim-uri kind-changes)
                                  :kind-changes kind-changes))))
                   (wanted-claim-entries value))}))

(defn learning-operations
  "The library operations that bring the learning ontology to the state a batch of
   decisions leaves: its targets with their kind, the claims of each, and the links the
   decisions state, in one ordered vector for one prepared batch.
   `values` is an ordered vector of `[[granularity target-id] fold-value]`, each target a
   decision is about with its value after the decision, and `before` maps each of those targets
   to its value before it; `mints` are the mint events among the decisions; `skip-writes` is
   the set of target URIs whose stored representation already holds their value (a replay
   resuming). Nothing about a target's claims is read from the learning ontology: what it
   holds of them is what ORC's events say was written (`before` and the `ledger`, see
   `ledger-step`), and every concept and relationship the operations create is named by ORC
   (`target-concept-id`, `claim-concept-id`, `claim-relationship-id`, `link-relationship-id`),
   from the ledger's counts. `target-state`
   reads a target's concept (its class, label and description) and `target-links` the links it
   states, only for a target whose links the decisions state, as the read models do.
   A minted family's target carries the mint's domain label and its birth description (the
   default one when the mint has none), set when its target is created, or by an update on a
   stored target that is not yet a domain family. A stored domain family keeps the label and
   birth description it was born with, whatever a later mint carries.
   Kinds follow what is known of a target: a domain family once a mint names it, a behavior
   once its body's scope or a mint or a link names it, otherwise its granularity's class. A
   stored specific kind is never moved back. Links are hierarchy (`skos:broader` between
   behaviors and from a family to its parent), composition (`composesInto`, from a behavior
   to a tree class or an observed tree) and an observed tree's single tree class
   (`instanceOf`, which a different parent replaces). Other links are added and never
   removed, a restated link writes nothing, and a
   missing endpoint is created as a minimal target of its kind. Concept operations come
   before relationship operations, so every endpoint exists in its kind when its link is
   made. Returns `{:operations ops :carried carried}`: `carried`, the concepts and links
   these operations leave, passed back as `carried` to the next decision of a batch applied in
   order, which then finds them as they stand after this one."
  [{:keys [target-state target-links]} {:keys [values before ledger carried mints skip-writes]}]
  (let [retirements (:retirements ledger)
        oid learning/learning-ontology-id
        broader "skos:broader"
        composes learning/composes-into-property
        instance-of learning/instance-of-property
        specific #{learning/learning-domain-family-class behavior-class}
        states (atom (or (:states carried) {}))
        state-of (fn [{:keys [uri granularity id]}]
                   (if (contains? @states uri)
                     (get @states uri)
                     (let [state (target-state granularity id)]
                       (swap! states assoc uri state)
                       state)))
        link-cache (atom (or (:links carried) {}))
        links-of (fn [{:keys [uri granularity id] :as ref}]
                   (if (contains? @link-cache uri)
                     (get @link-cache uri)
                     (let [found (when (state-of ref) (target-links granularity id))]
                       (swap! link-cache assoc uri found)
                       found)))
        stored-class (fn [ref] (:class (state-of ref)))
        touched (mapv (fn [[[granularity id] value]] [(target-ref granularity id) value]) values)
        {mint-kinds :kinds mint-links :links mint-families :families labels :labels} (mint-facts mints)
        kinds (reduce (fn [kinds [{:keys [granularity uri]} value]]
                        (let [current (:current value)]
                          (cond-> kinds
                            (and (= :tree-fingerprint granularity) (= :behavioral-subtree (:scope current)))
                            (assoc uri behavior-class)

                            (= :tree-fingerprint granularity)
                            (into (map (fn [b] [(:uri (target-ref :tree-fingerprint b)) behavior-class]))
                                  (id-seq (:behavioral-subtree-ids current))))))
                      mint-kinds touched)
        behavior? (fn [{:keys [uri] :as ref}] (= behavior-class (or (get kinds uri) (stored-class ref))))
        body-links (mapcat
                    (fn [[{:keys [granularity] :as source} value]]
                      (let [current (:current value)]
                        (when (= :tree-fingerprint granularity)
                          (concat (when (some? (:parent-tree-id current))
                                    [[source instance-of (target-ref :tree-class (:parent-tree-id current))]])
                                  (for [b (id-seq (:behavioral-subtree-ids current))]
                                    [(target-ref :tree-fingerprint b) composes source])
                                  (when (behavior? source)
                                    (concat (when (some? (:parent-behavior current))
                                              [[source broader (target-ref :tree-fingerprint (:parent-behavior current))]])
                                            (for [s (id-seq (:composes-into current))]
                                              [source composes (target-ref :tree-class s)])))))))
                    touched)
        links (:out (reduce (fn [{:keys [seen] :as acc} [s p t :as link]]
                              (let [k [(:uri s) p (:uri t)]]
                                (if (contains? seen k)
                                  acc
                                  (-> acc (update :seen conj k) (update :out conj link)))))
                            {:seen #{} :out []}
                            (concat mint-links body-links)))
        kinds (reduce (fn [kinds [s p t]]
                        (cond-> kinds
                          (and (= p broader) (= :tree-fingerprint (:granularity s))) (assoc (:uri t) behavior-class)
                          (= p composes) (assoc (:uri s) behavior-class)))
                      kinds links)
        resolved (fn [{:keys [granularity uri] :as ref}]
                   (let [stored (stored-class ref)
                         wanted (or (get kinds uri) (learning-target-class granularity))]
                     (if (contains? specific stored) stored wanted)))
        promote (fn [ref]
                  (let [stored (stored-class ref) wanted (resolved ref)]
                    (when (and stored (not= stored wanted))
                      [[:update-concept {:ontology-id oid :concept-id (:concept-id (state-of ref))
                                         :changes {:entity-type wanted}}]])))
        touched-ops (into []
                          (mapcat (fn [[{:keys [granularity id uri] :as ref} value]]
                                    (if (and (contains? skip-writes uri) (state-of ref))
                                      (promote ref)
                                      (into (vec (promote ref))
                                            (representation-operations
                                             (when-let [state (state-of ref)]
                                               (stored-representation ledger granularity id
                                                                      (get before [granularity id] {})
                                                                      (:concept-id state)))
                                             granularity id value
                                             (assoc (merge (when-let [named (get labels uri)] {:label (:name named)})
                                                           (get mint-families uri))
                                                    :class (resolved ref) :derive-ids? true
                                                    :retirements (get retirements uri 0)))))))
                          touched)
        family-ops (into []
                         (mapcat (fn [[{:keys [uri] :as ref} _]]
                                   (let [wanted (get mint-families uri)
                                         state (when wanted (state-of ref))]
                                     (when (and state
                                                (not= learning/learning-domain-family-class (:class state))
                                                (or (not= (:label wanted) (:label state))
                                                    (not= (:description wanted) (:description state))))
                                       [[:update-concept {:ontology-id oid :concept-id (:concept-id state)
                                                          :changes (cond-> (select-keys wanted [:label :description])
                                                                     (contains? (:attributes state) undescribed-attribute)
                                                                     (assoc :attributes (dissoc (:attributes state) undescribed-attribute)))}]]))))
                         touched)
        label-ops (into []
                        (mapcat (fn [[_ {:keys [ref name]}]]
                                  (when-let [state (state-of ref)]
                                    (when (not= name (:label state))
                                      [[:update-concept {:ontology-id oid :concept-id (:concept-id state)
                                                         :changes {:label name}}]]))))
                        labels)
        touched-uris (into #{} (map (comp :uri first)) touched)
        endpoints (reduce (fn [seen ref] (if (or (contains? touched-uris (:uri ref)) (contains? seen (:uri ref)))
                                           seen
                                           (assoc seen (:uri ref) ref)))
                          {}
                          (mapcat (fn [[s _ t]] [s t]) links))
        endpoint-ops (into []
                           (mapcat (fn [{:keys [uri granularity id] :as ref}]
                                     (if (state-of ref)
                                       (promote ref)
                                       [[:create-concept {:ontology-id oid :uri uri :label (str id)
                                                          :description (str (name granularity) " " id)
                                                          :entity-type (resolved ref)
                                                          :attributes {undescribed-attribute false}
                                                          :concept-id (target-concept-id uri (get retirements uri 0))}]])))
                           (vals endpoints))
        links (let [last-parent (into {} (keep (fn [[s p t]] (when (= p instance-of) [(:uri s) (:uri t)]))) links)]
                (filterv (fn [[s p t]] (or (not= p instance-of) (= (:uri t) (get last-parent (:uri s))))) links))
        link-ops (into []
                       (mapcat (fn [[s p t]]
                                 (let [{stored :links ids :link-ids} (links-of s)
                                       create [:create-relationship
                                               {:source-ontology-id oid :source-uri (:uri s)
                                                :target-ontology-id oid :target-uri (:uri t)
                                                :predicate p
                                                :relationship-id (link-relationship-id
                                                                  (:uri s) p (:uri t)
                                                                  (get-in ledger [:departures [(:uri s) p (:uri t)]] 0))}]]
                                   (concat
                                    (when (= p instance-of)
                                      (for [[stored-predicate stored-target :as key] stored
                                            :when (and (= stored-predicate instance-of) (not= stored-target (:uri t)))]
                                        [:retract-relationship {:ontology-id oid :relationship-id (get ids key)}]))
                                    (when-not (contains? stored [p (:uri t)]) [create])))))
                       links)
        operations (-> []
                       (into touched-ops)
                       (into family-ops)
                       (into label-ops)
                       (into endpoint-ops)
                       (into link-ops))
        carried-states (into {}
                             (map (fn [{:keys [uri granularity id] :as ref}]
                                    (let [existing (state-of ref)
                                          family (get mint-families uri)
                                          renamed? (and family (not= learning/learning-domain-family-class (:class existing)))]
                                      [uri {:class (resolved ref)
                                            :concept-id (or (:concept-id existing)
                                                            (target-concept-id uri (get retirements uri 0)))
                                            :label (cond (get labels uri) (:name (get labels uri))
                                                         renamed? (:label family)
                                                         existing (:label existing)
                                                         :else (str id))
                                            :description (cond renamed? (:description family)
                                                               existing (:description existing)
                                                               :else (str (name granularity) " " id))
                                            :attributes (cond renamed? (dissoc (:attributes existing) undescribed-attribute)
                                                              existing (:attributes existing)
                                                              (contains? endpoints uri) {undescribed-attribute false})}])))
                             (concat (map first touched) (vals endpoints)))
        carried-links (reduce (fn [acc [s p t]]
                                (let [{stored :links ids :link-ids} (or (get acc (:uri s)) (links-of s))
                                      kept (if (= p instance-of)
                                             (into #{} (remove (fn [[sp st]] (and (= sp instance-of) (not= st (:uri t))))) stored)
                                             (set stored))]
                                  (assoc acc (:uri s)
                                         {:links (conj kept [p (:uri t)])
                                          :link-ids (assoc (select-keys ids kept) [p (:uri t)]
                                                           (link-relationship-id (:uri s) p (:uri t)
                                                                                 (get-in ledger [:departures [(:uri s) p (:uri t)]] 0)))})))
                              {}
                              links)]
    {:operations operations
     :carried {:states (merge (:states carried) carried-states)
               :links (merge (:links carried) carried-links)}}))

(defn description-steps
  "Fold an ordered event log with today's description fold, one event at a time. Returns
   one step per event that changed a target or that names a target's kind: `{:event-index
   i :event event :targets {[granularity target-id] value} :touched [[[granularity
   target-id] value]] :before {[granularity target-id] value} :ledger ledger}`. `targets`
   holds the targets whose value the event changed, `touched` the one target the event is
   about, with its value after the event, `before` that target's value before it, and
   `ledger` what ORC had written before it. Events the description read model and the
   kind-naming mints do not concern are skipped."
  [events]
  (let [subscribed (set/union description-events claim-events metadata-events learning-mint-events)]
    (first
     (reduce (fn [[steps state ledger] [i event]]
               (let [after (descriptions* state event)
                     changed (into {}
                                   (for [[granularity by-id] after
                                         [target-id node] by-id
                                         :let [value (description-value node)]
                                         :when (not= value (description-value (get-in state [granularity target-id])))]
                                     [[granularity target-id] value]))
                     target (decision-target event)]
                 [(cond-> steps
                    (or (seq changed) (contains? learning-fact-events (:event/type event)))
                    (conj {:event-index i :event event :targets changed
                           :touched [[target (description-value (get-in after target))]]
                           :before {target (description-value (get-in state target))}
                           :ledger ledger}))
                  after
                  (ledger-step ledger event after)]))
             [[] {} empty-ledger]
             (keep-indexed (fn [i event] (when (contains? subscribed (:event/type event)) [i event])) events)))))

(defn replay-resume-points
  "For each target in `steps`, the index of the last event whose fold value the target's
   stored description already equals, or -1 when it equals none. `stored` maps a target
   to its stored description. Replay applies only the steps after the resume point."
  [steps stored]
  (reduce (fn [points {:keys [event-index targets]}]
            (reduce-kv (fn [points target value]
                         (cond-> (update points target (fnil identity -1))
                           (= value (get stored target)) (assoc target event-index)))
                       points targets))
          {}
          steps))

;; --- Tree reranker ---

(def ^:private tr-numeric-types
  #{:int :double :float :number :pos-int :neg-int :nat-int :pos? :neg? :zero})

(defn- tr-fail [message data]
  (throw (ex-info (str "tree-reranker: " message) (assoc data :type :tree-reranker/contract-mismatch))))

(defn- tr-schema-of [declared key role]
  (when-not (contains? declared key)
    (tr-fail (str role " pointer " (pr-str key) " is not a key the tree declares on its blackboard")
          {:role role :key key :declared (set (keys declared))}))
  (try (m/deref (m/schema (get declared key)))
       (catch Throwable t
         (tr-fail (str role " " (pr-str key) " has a schema malli cannot read")
               {:role role :key key :cause (ex-message t)}))))

(defn- tr-map-fields
  "The fields of a declared vector-of-maps, `{field {:schema s :optional? b}}`, or a thrown
   mismatch naming the role and key."
  [declared key role]
  (let [s (tr-schema-of declared key role)
        item (when (= :vector (m/type s)) (some-> (first (m/children s)) m/deref))]
    (when-not (and item (= :map (m/type item)))
      (tr-fail (str role " " (pr-str key) " is not declared as a vector of maps") {:role role :key key}))
    (into {} (map (fn [[k props child]] [k {:schema (m/deref child) :optional? (boolean (:optional props))}]))
          (m/children item))))

(defn- tr-field-type [fields field role key]
  (some-> (get-in fields [field :schema]) m/type))

(defn- tr-require-field! [fields field expected? what role key]
  (when-not (contains? fields field)
    (tr-fail (str role " " (pr-str key) " declares no " (pr-str field) " field") {:role role :key key :field field}))
  (when-not (expected? (tr-field-type fields field role key))
    (tr-fail (str "the " (pr-str field) " field of " role " " (pr-str key) " is not " what)
          {:role role :key key :field field :declared (m/form (get-in fields [field :schema]))})))

(defn- tr-check-contract!
  "Throws an ex-info naming the first mismatch between the pointers and the declared blackboard."
  [declared {:keys [query candidates ranked score exclude]}]
  (let [query-schema (tr-schema-of declared query ":query")]
    (when-not (= :string (m/type query-schema))
      (tr-fail (str ":query " (pr-str query) " is not declared as a string") {:key query})))
  (let [cand-fields (tr-map-fields declared candidates ":candidates")]
    (tr-require-field! cand-fields :uri #{:string} "a string" ":candidates" candidates)
    (let [ranked-fields (tr-map-fields declared ranked ":ranked")]
      (tr-require-field! ranked-fields :uri #{:string} "a string" ":ranked" ranked)
      (tr-require-field! ranked-fields score tr-numeric-types "a number" ":ranked" ranked)
      (when exclude
        (tr-require-field! ranked-fields exclude #{:boolean} "a boolean" ":ranked" ranked))
      {:candidate-fields (vec (keys cand-fields))
       :annotation-fields (vec (remove (set [:uri score exclude]) (keys ranked-fields)))})))

(defn- tr-failed [message] {:status :failed :message message})

(defn- tr-read-judgments
  "Validates the tree's judgments against the pointers. Returns `{:judgments [...]}` or a failed answer."
  [judgments candidates {:keys [score exclude]}]
  (let [known (set (map :uri candidates))]
    (cond
      (not (sequential? judgments))
      (tr-failed (str "the tree wrote no judgments (got " (pr-str judgments) ")"))

      :else
      (loop [[j & more] judgments seen #{}]
        (cond
          (nil? j) {:judgments (vec judgments)}
          (not (map? j)) (tr-failed (str "a judgment is not a map: " (pr-str j)))
          (not (string? (:uri j))) (tr-failed (str "a judgment has no string :uri: " (pr-str j)))
          (not (contains? known (:uri j))) (tr-failed (str "a judgment names " (:uri j) ", which is not a candidate"))
          (contains? seen (:uri j)) (tr-failed (str "two judgments name " (:uri j)))
          (not (and (number? (get j score)) (not (Double/isNaN (double (get j score))))))
          (tr-failed (str "the judgment of " (:uri j) " has no numeric " (pr-str score)))
          (and exclude (not (boolean? (get j exclude))))
          (tr-failed (str "the judgment of " (:uri j) " has no boolean " (pr-str exclude)))
          :else (recur more (conj seen (:uri j))))))))

(defn- tr-rank [judgments {:keys [score exclude]} annotation-fields]
  (let [{excluded true kept false} (group-by #(boolean (and exclude (get % exclude))) judgments)]
    {:status :ok
     :ranked (mapv (fn [j]
                     (let [annotations (select-keys j annotation-fields)]
                       (cond-> {:uri (:uri j) :score (double (get j score))}
                         (seq annotations) (assoc :annotations annotations))))
                   (sort-by #(- (double (get % score))) kept))
     :excluded (mapv :uri excluded)}))

(defn tree-reranker
  "A library reranker from a tree and pointers into its declared blackboard. See
   `ai.obney.orc.ontology.interface/tree-reranker`."
  [ctx {:keys [id tree query candidates ranked] :as pointers}]
  (when-not (and (string? id) (map? tree))
    (tr-fail ":id must be a string and :tree a sheet definition" {:id id}))
  (let [{:keys [candidate-fields annotation-fields]} (tr-check-contract! (:blackboard-schema tree) pointers)
        sheet-id (orc/build-workflow! ctx tree)]
    (reify ontology-reranker/Reranker
      (reranker-id [_] id)
      (rerank [_ query-text records]
        (let [cands (mapv #(select-keys % candidate-fields) records)
              result (orc/execute ctx sheet-id {query query-text candidates cands})]
          (if (not= :success (:status result))
            (tr-failed (str "the tree did not succeed (" (name (or (:status result) :unknown))
                         (when-let [e (:error result)] (str ": " e)) ")"))
            (let [read (tr-read-judgments (get-in result [:outputs ranked]) cands pointers)]
              (if (:status read)
                read
                (tr-rank (:judgments read) pointers annotation-fields)))))))))
