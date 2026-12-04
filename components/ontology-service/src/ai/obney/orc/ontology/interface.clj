(ns ai.obney.orc.ontology.interface
  "Public API for the ontology component.

   Three-layer ontology system:
   1. Failure Ontology - Why things go wrong (maps to 4 evaluation judges)
   2. Success Ontology - What makes things work (structural, instruction, data flow patterns)
   3. Problem Ontology - What types of problems exist (classification, retrieval, generation)

   Main capabilities:
   - Static failure, success and problem concepts, and evaluation
     classification to failure URIs
   - The learning ontology: description targets, description claims and the
     Living Description, held in a graph of the ontology library
     (`ai.obney.ontology`), which ORC reaches through its public API only
   - Task and behavior classification, and description search over a library
     index
   - Consolidation and harvest settings and records
   - Index definitions and settings for the host context
   - Legacy-name aliases and the one-time `cut-over!` of an existing store"
  (:require [ai.obney.ontology.grain :as ontology-grain]
            [ai.obney.orc.integrations.interface :as integrations]
            [ai.obney.orc.ontology.core.commands :as commands]
            [ai.obney.orc.ontology.core.learning-ontology :as learning-ontology]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.orc-service.interface :as names]
            [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.interface.schemas :as schemas]))

(def name-aliases
  "ORC's learning names by owning mechanism (D10): `{:commands {legacy new}
   :events {legacy new} :read-models {legacy new} :schemas {legacy new}}`.
   New writes use the new names (:living-description/*, :classification/*,
   :harvest/*). History under the legacy names stays readable permanently and
   the legacy command names stay registered as aliases."
  names/name-aliases)

(defn get-static-concepts
  "Get concepts from static ontology definitions.
   Options:
   - :scope - Filter by :failure, :success, or :problem"
  {:arglists '([] [{:keys [scope]}])}
  ([]
   (logic/get-static-concepts))
  ([options]
   (logic/get-static-concepts options)))

(defn get-static-relationships
  "Get all relationships from static ontology definitions."
  []
  (logic/get-all-static-relationships))

(defn get-static-concept-by-uri
  "Find a static concept by its URI."
  [uri]
  (logic/static-ontology-get-concept-by-uri uri))

(defn get-behavior-mint-by-logical-action
  "Return the durable winning mint event for one researcher logical action."
  [ctx logical-action-identity]
  (queries/get-behavior-mint-by-logical-action ctx logical-action-identity))

(defn behavior-mint-provenance
  "RR-24: return the researcher attempt provenance recorded on one minted
   behavior — {:iteration-index n :attempt-ordinal n :ownership-epoch n
   :first-attempt? bool} — or nil when the mint carries no researcher
   provenance (a hand-authored or harvested mint, or a pre-RR-24 event that
   predates these fields).

   :first-attempt? is true only when the recorded attempt was the campaign's
   very first attempt (attempt-ordinal 0) on its very first ownership epoch
   (ownership-epoch 1) — a late fallback (a higher attempt ordinal) and a
   first attempt made by a NEW owner after a lease handoff (a higher
   ownership epoch) both carry materially less evidentiary weight than a
   confident, uncontested first try."
  [ctx target-id]
  (queries/behavior-mint-provenance ctx target-id))

(defn get-failure-concept-for-dimension
  "Map evaluation dimension name to failure concept URI.
   E.g., 'Grounding' -> 'failure:Grounding'"
  [dimension-name]
  (logic/get-failure-concept-for-dimension dimension-name))

(defn get-description
  "Return the CURRENT Living Description body for the given target.

   Granularity is one of :node-type, :node-instance, :tree-fingerprint.
   Target-id shape depends on the granularity:
   - :node-type        → keyword (e.g. :llm, :map-each)
   - :node-instance    → [sheet-id node-id] tuple of UUIDs
   - :tree-fingerprint → string (the canonical-tree-raw hash)
   - :workflow         → the workflow's sheet id (a UUID): its tree summary

   Returns nil if no description has been recorded for the target.

   Read from the learning ontology, which every description decision writes in
   the same append as ORC's decision event.

   CC-3 (ADR 0021) — WHERE THE BODY COMES FROM. The returned SHAPE is
   unchanged (`schemas/description-body`), and every existing consumer
   reads it unchanged. What changed is provenance: a target that has
   claims gets an ASSEMBLED body, recomputed from its claim set on every
   `:living-description/record-claim-deltas` (kind → section; strengths/weaknesses
   principle-shaped; `:confidence` DERIVED from earned support rather
   than asserted by an LLM). A target described the legacy wholesale way
   still returns exactly what was recorded. Both paths write the same
   `:current` slot, so the LAST WRITE WINS on a target that uses both —
   except that an assembly carries forward the previous body's graph
   metadata (`:parent-tree-id`, `:scope`, `:composes-into`,
   `:parent-behavior`, `:behavioral-subtree-ids`), which is not
   derivable from claims.

   ORDER IS PART OF THE CONTRACT: `:strengths`, `:weaknesses`,
   `:capabilities`, `:representative-uses` and `:avoid-when` come back
   BEST-SUPPORTED FIRST on an assembled body, so consumers that truncate
   without sorting (EL-2's `enrich-candidate-evidence` takes 3 in body
   order) keep the strongest evidence."
  [ctx granularity target-id]
  (read-models/learning-current-description ctx granularity target-id))

(defn get-description-history
  "Return the full chronological history of every description version
   recorded for the (granularity, target-id) target. Each entry is
   {:body :recorded-at :event-id}. Empty vector if none recorded.

   CC-3: append-only. Each claim-set change appends one entry, as each
   whole body an earlier ORC recorded did, in the same shape, and nothing
   ever rewrites or removes one."
  [ctx granularity target-id]
  (read-models/get-description-history ctx granularity target-id))

(defn get-claims
  "CC-1 (ADR 0021): return the CLAIM SET for the given target — the vector
   of claims accumulated from every claim-delta event recorded against it,
   in the order they were added. Empty vector when the target has none.

   Same (granularity, target-id) key and arg order as `get-description`;
   a target's claims and its assembled body are two views of one Living
   Description. Disjoint targets never share claims. Read from the learning
   ontology.

   Each claim is
   {:claim-id :kind :content :context-guard :recommendation :support
    :status :supporting-episodes :contradicting-episodes
    :legacy-provenance :created-at :updated-at}."
  [ctx granularity target-id]
  (read-models/learning-claims ctx granularity target-id))

(defn get-retired-claims
  "CC-2 (ADR 0021): return the target's ClaimRetired facts, oldest first;
   empty vector when nothing has retired.

   Each entry is
   {:claim <the claim as it stood, including the contradiction that
            finished it>
    :reason :support-exhausted
    :retired-at <string>}.

   Retirement at exhausted support is the ONLY way a claim leaves the
   claim set — there is no delete operation — so this is the complete
   record of everything the target has stopped believing, and it never
   shrinks. Retired claims do NOT appear in `get-claims`. Read from the
   learning ontology."
  [ctx granularity target-id]
  (read-models/learning-retired-claims ctx granularity target-id))

(defn get-enforcing-claims
  "CC-7 (ADRs 0021/0022): return only the target's VALIDATED claims —
   those that have earned the right to influence retrieval ranking —
   BEST-SUPPORTED FIRST. Empty vector when none.

   Same (granularity, target-id) key and arg order as `get-claims`, and the
   claim maps are the identical shape; this is a filtered, ranked VIEW.

   A claim is validated when its net support has reached the validation
   threshold AND at least one of its supporting occurrences was resolved by
   CC-4's evidence guard. Legacy-provenance claims carrying no resolvable
   occurrence therefore accumulate support and stay visible, but never
   appear here: pre-guard evidence has unknown starvation content by
   definition.

   Use this — never `get-claims` — anywhere a claim is allowed to ACT.
   Under ADR 0022 a negative claim suppresses retrieval, so the difference
   between the two functions is the difference between showing the model
   what a target believes and letting a belief mute a behavior.

   Ordering is deliberate and differs from `get-claims`' insertion order:
   the consumer is a ranker, and downstream truncation is unsorted, so the
   strongest claim must arrive first. Tie-break is `:claim-id`, so the order
   is stable across a rebuild from the log.

   The claims are read from the learning ontology; the filter and the order
   are `logic/enforcing-claims`, the function the read model applies too."
  [ctx granularity target-id]
  (read-models/learning-enforcing-claims ctx granularity target-id))

(defn get-claim-set-version
  "CC-1 (ADR 0021): return the target's current claim-set version (0 when
   it has no claim-delta events yet).

   A consolidation reads this BEFORE reasoning and passes it back on
   :living-description/record-claim-deltas; the append CAS compares it, so a
   consolidation that reasoned over a stale claim set loses instead of
   overwriting a concurrent one."
  [ctx granularity target-id]
  (read-models/get-claim-set-version ctx granularity target-id))

(defn pattern-key-bindings
  "RR-22 (`OfferedPatternsAreUsable`): derive a pattern's declared key
   bindings from its EXACT source text (a `:recommended-pattern` /
   `:generated-tree-source` string) — a PURE function, no ctx, no effects.

   Returns `{:reads […] :writes […] :outputs […]}`:
   - `:reads`   — keys the pattern reads before any node inside it wrote
                  them (its external inputs);
   - `:writes`  — every key any node writes;
   - `:outputs` — the `[:final {:keys […]}]` node's keys, present only
                  when the pattern has a `:final` node.

   Returns nil — never throws — for text that is not a string, does not
   parse as Clojure data, or whose code was elided (the RR-6/G6 sanitize
   placeholder `\"<inline-fn>\"` in place of a `:code` node's `:fn`): an
   unusable pattern declares nothing rather than a binding that would
   mislead a model rebinding it."
  [source]
  (logic/pattern-key-bindings source))

(defn get-excluded-evidence
  "CC-4 (ADR 0023): return every claim delta the evidence guard REFUSED to
   record for this target, oldest first; empty vector when none.

   Each entry is
   {:reason <:no-judge-evidence | :starved-evidence | :judge-abstained
             | :no-episodes | :unverified-explanation>
    :episodes <the occurrence pairs whose evidence could not be trusted>
    :operation :kind :content <the delta as proposed>
    :settled-by <:deterministic | :verifier>
    :excluded-at <string>}.

   A silently dropped delta would destroy the ability to measure how much
   of our historical evidence was starved — the number the migration
   (CC-12) and the engine-side proposal (CC-14) both rest on. Exclusion is
   per-DELTA: a batch keeps its grounded deltas and loses only the ones
   listed here."
  [ctx granularity target-id]
  (read-models/get-excluded-evidence ctx granularity target-id))

(defn get-claim-delta-refusals
  "CC-4 (ADR 0021), the spec's `ClaimDeltasRefused`: return every
   consolidation REFUSED for this target, oldest first; empty vector when
   none.

   Each entry is
   {:reason :stale-claim-set
    :attempted-version <the version the loser had read>
    :current-version <the version that had already won>
    :delta-count <how many deltas were lost with it>
    :refused-at <string>}.

   CC-1's CAS already prevented a stale consolidation from corrupting the
   claim set, but the refusal existed only as a command return value — and
   a return value cannot be asserted on or queried later. This turns 'how
   often do concurrent consolidations collide' from a forensic into a
   query."
  [ctx granularity target-id]
  (read-models/get-claim-delta-refusals ctx granularity target-id))

(defn seed-baseline-corpus!
  "C-Baseline: record the baseline seed corpus that ships with the ontology
   component (~45 hand-authored descriptions covering common node-types,
   structural tree-classes, and behavioral subtrees).

   Consumers using ORC via git deps call this on first start to bootstrap
   the description corpus. Without it the R-Inject classifier path has
   nothing to retrieve against and the Living Description loop has no
   starting knowledge for the consolidator to refine.

   Every seed but a child behavior is recorded as authored claims: its graph keys, the name
   R-Inject shows for it and its authored summary, then its knowledge. The 23 structural
   tree-class seeds are recorded under both :tree-fingerprint and :tree-class, so the prepend
   assembler's body-fetch hits from bootstrap onward. The child behaviors are minted, which
   records each as authored claims.

   Returns a vec of the results of the decisions it recorded.

   Idempotent: a seed that already holds claims records nothing, a seed a tenant recorded as a
   whole body converts, and a child that holds claims is not minted again."
  [ctx]
  (commands/seed-baseline-corpus! ctx))

(defn record-seed!
  "Record a seed the host authors: `seed` is `{:target-id ... :body <description-body>}` for a
   target of `granularity` (`:tree-class`, `:tree-fingerprint`, `:node-type`, `:node-instance`
   or `:workflow`). The body's graph keys, the name R-Inject shows for it and its summary are
   recorded as the target's metadata, and its knowledge as authored claims, which enforce at
   once. A body whose `:scope` is `:behavioral-subtree` makes a `:tree-fingerprint` target a
   behavior. The summary stays the description's summary, and the text of the description
   index, until learned claims accrue.

   A target that already holds claims records nothing and returns nil. A body that is not a
   description body is refused as `incorrect` and records nothing. Otherwise the result of the
   claim decision."
  [ctx granularity seed]
  (commands/record-seed! ctx granularity seed))

(defn baseline-seeds
  "Pure-data inspection: return the loaded baseline seed catalog as
   `{:node-types <vec> :tree-classes <vec> :behavioral-subtrees <vec>}`.

   For consumers and tests that want to walk the corpus without
   dispatching commands (e.g., asserting invariants over seed bodies,
   diffing against an app-specific extension)."
  []
  (logic/baseline-seeds))

(defn get-consolidation-threshold
  "C-2a-3a: return the configured consolidation threshold for a
   target-type keyword. Falls back to the default 10 events when no
   per-target-type override has been set via
   :living-description/set-consolidation-threshold."
  [ctx target-type]
  (read-models/get-consolidation-threshold ctx target-type))

(defn get-tree-tracking?
  "LD-3: true while tree tracking is switched on for the workflow `sheet-id`
   (`:living-description/set-tree-tracking`); false by default. A tracked
   workflow has a tree summary, `(get-description ctx :workflow sheet-id)`,
   while the learning setting is on."
  [ctx sheet-id]
  (read-models/get-tree-tracking? ctx sheet-id))

(defn get-tracked-workflows
  "LD-3: the set of workflow sheet ids tree tracking is switched on for."
  [ctx]
  (read-models/get-tracked-workflows ctx))

(defn get-consolidation-delta
  "C-2a-3a: return the current delta-counter (events-since-last-
   consolidation) for the given (target-type, target-id) target.
   Returns 0 when no events have ticked the counter."
  [ctx target-type target-id]
  (read-models/get-consolidation-delta ctx target-type target-id))

(defn get-tree-class-judge-averages
  "EL-4 (ADR 0015): return {judge-name -> mean-score} across a
   :tree-class's lifetime, or nil when no judge scores exist for it.
   Standing read-model queryable at harvest time; parity with the
   consolidator's on-demand tree-class-aggregate-metrics :judge-averages."
  [ctx tree-class-id]
  (read-models/get-tree-class-judge-averages ctx tree-class-id))

(defn get-tree-class-judge-recent-averages
  "CC-24b (ADR 0029): return {judge-name -> mean over that judge's most recent
   `window` scored occurrences of the :tree-class}, or nil when the class has
   no judge scores in its retained window. The harvest gate's DIMENSION axis
   reads this; the lifetime accessor above is unchanged and still live."
  [ctx tree-class-id window]
  (read-models/get-tree-class-judge-recent-averages ctx tree-class-id window))

(defn get-tree-class-for-sheet
  "CV-2 (ADR 0017 decision 3): return the :tree-class id assigned to
   `source-sheet-id` (via the task-classified sheet->class join), or nil
   when the sheet was never classified."
  [ctx source-sheet-id]
  (read-models/get-tree-class-for-sheet ctx source-sheet-id))

(defn get-consolidation-budget
  "C-2a-3c: return the configured hourly consolidation budget for a
   target-type keyword. Falls back to default 100 when no per-target-type
   override has been set via :living-description/set-consolidation-budget."
  [ctx target-type]
  (read-models/get-consolidation-budget ctx target-type))

(defn get-evidence-token-budget
  "PR-1 (ADR 0030): return the consolidator's evidence token budget — the
   predicted-prompt-token bound the newest-first evidence window selection
   respects. Falls back to the DERIVED default
   (read-models/default-evidence-token-budget) when no override has been
   set via :living-description/set-evidence-token-budget."
  [ctx]
  (read-models/get-evidence-token-budget ctx))

(defn get-evidence-fact-share
  "Return the evidence fact share: the most of a reflection's evidence budget the
   run facts take when facts and chosen runs together exceed it. Falls back to
   the default, half, when none has been set via
   :living-description/set-evidence-fact-share."
  [ctx]
  (read-models/get-evidence-fact-share ctx))

(defn get-learning-run-selection
  "LD-2: how many runs of each class a reflection for this target type receives
   in full — {:failed n :lowest-scored n :highest-scored n [:recent n] [:cap n]},
   nil meaning every run of the class. `on-demand?` selects explicit on-demand
   consolidations (which fill the budget by default). Recorded with
   :living-description/set-learning-run-selection; defaults apply when none is."
  ([ctx target-type] (read-models/get-learning-run-selection ctx target-type))
  ([ctx target-type on-demand?] (read-models/get-learning-run-selection ctx target-type on-demand?)))

(defn get-consolidation-outcome
  "PR-2 (spec invariant EveryConsolidationRequestYieldsAnOutcome): the
   durable outcome that answered the given consolidation request (the
   REQUEST EVENT's :event/id).

   Returns {:status <:deltas-recorded | :description-updated | :failed |
                     :refused | :skipped | :claim-set-unchanged | :none>
            :events [{:event-type … :at … (:reason …)} …]}.

   One command batch = one outcome: a recorded batch's ride-along exclusion
   events do not make it two, and the all-excluded ClaimSetUnchanged shape
   (exclusion events only, version unadvanced) reports as ONE
   :claim-set-unchanged outcome. :none is the 08-18 defect shape — a
   request nothing ever answered."
  [ctx request-id]
  (read-models/get-consolidation-outcome ctx request-id))

(defn get-unanswered-consolidation-requests
  "PR-2 (EveryConsolidationRequestYieldsAnOutcome): every consolidation
   request with NO durable outcome, oldest first — the store query that
   makes the 2026-08-18 vanished request (mid-flight JVM death, no event,
   indistinguishable from health) a DETECTABLE defect.

   opts: :older-than-ms (only requests at least this old — pass the orphan
   grace period so an in-flight consolidation is not reported dead),
   :target-type / :target-id scope filters.

   Each entry: {:request-id :target-type :target-id :requested-at}. The
   consolidator's sweep (sweep-orphaned-consolidation-requests!) converts
   these into durable :caller-interrupted failure records."
  [ctx opts]
  (read-models/get-unanswered-consolidation-requests ctx opts))

(defn get-reflection-evidence-exclusions
  "PR-2 (ADR 0030, spec invariant BoundedReflectionEvidence): return every
   durable record of a consolidation whose evidence window the token budget
   CUT for this target, oldest first; [] when none.

   Each entry is
   {:budget-tokens <the bound in force>
    :selected-count :excluded-count
    :predicted-prompt-tokens <what the SELECTED window predicts>
    :oldest-excluded-at :newest-excluded-at <the excluded range's bounds —
      exclusion is a contiguous OLDEST prefix, so these plus the target
      identify every excluded event still durable in the store>
    :excluded-at <string>
    :request-id <uuid, when the consolidation was request-driven>}.

   ONE entry per consolidation-with-exclusions; zero-exclusion
   consolidations record NOTHING."
  [ctx target-type target-id]
  (read-models/get-reflection-evidence-exclusions ctx target-type target-id))

(defn get-recent-consolidation-count
  "C-2a-3c: return how many consolidation attempts have fired for the
   given target-type in the rolling last-hour window — successes
   (:*-description-updated, :living-description/claim-deltas-recorded) and, per
   CC-28's FailuresConsumeBudget, terminal reflection failures
   (:living-description/consolidation-failed). Used by the
   consolidator's budget gate."
  [ctx target-type]
  (read-models/get-recent-consolidation-count ctx target-type))

(def family-label-list-bound
  "CV-A (domain-child convergence, item 1 + item 6): the bound on the
   tenant-wide family-label list — one number shared by the classifier's
   tenant-wide family landing (`existing-domain-families`) and the
   reranker's bounded `:existing-domain-labels` blackboard slot, so the two
   never drift apart."
  logic/family-label-list-bound)

(defn existing-domain-families
  "CV-A item 1 (`DomainChildIdentityIsStable`, `DomainChildrenAreAlwaysConsidered`):
   every tree-class concept minted as a domain family, TENANT-WIDE across
   every parent — provenance :agent-authored, a non-blank :label that is
   not the concept's own bare id (the generic placeholder an ordinary,
   non-domain tree-class concept carries as its label). Most-recently-
   minted first, bounded by `family-label-list-bound`.

   Returns [{:target-id :domain-label :parent-id} ...] — :parent-id is the
   family's own birth shape (its first skos:broader edge), nil when the
   concept carries none.

   A genuine read failure PROPAGATES — never caught here. The classifier's
   `:domain-families-fn` seam (and the reranker's label-list builder) decide
   how a failure is handled; a lookup that cannot be resolved must defer,
   never silently read as \"no families\" (DomainCoverageIsJudgedNotInferred).

   With a `task-text` and a family index in `:ontology/indexes`, the list is the families
   nearest the task by meaning rather than the newest."
  ([ctx]
   (logic/existing-domain-families ctx))
  ([ctx task-text]
   (logic/existing-domain-families ctx task-text)))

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
  (logic/tree-class-representatives rows))

(defn restore-axis-siblings
  "After the rerank, give each tree class's other axis row the SAME judgement
   as its representative (fitness, reasoning, domain verdict, enrichment) with
   its own identity fields, placed right after it. Downstream sees both axis
   rows exactly as before, now judged once."
  [reranked siblings]
  (logic/restore-axis-siblings reranked siblings))

(defn search-descriptions
  "C-2b-1+C-2b-2: parameterized retrieval over the ColBERT-indexed
   Living Description corpus. Returns top-K results, optionally
   filtered by granularity and optionally reranked by an LLM against
   the caller's intent.

   Args:
     ctx  - context map with :event-store, :tenant-id, etc.
     opts - options map:
       :query              - natural-language query string (REQUIRED)
       :granularity        - narrow to one of :node-type, :node-instance,
                             :tree-fingerprint, :tree-class,
                             :behavioral-subtree, :workflow (a tree
                             summary); OR a SET of those
                             (retrieve across axes); or :all (no
                             narrowing, tree summaries included; default
                             :all). The narrowing is
                             made at the source, as library classes: the
                             result is the top k of the granularity,
                             ranked 1 to k. :tree-fingerprint excludes
                             behaviours.
       :exclude-classes    - optional vector of library class names whose
                             instances (and sub-classes' instances) are
                             not candidates, e.g. the domain families.
       :k                  - top-K to return (default 10)
       :rerank-with-intent - optional string. When provided, the
                             ColBERT top-(2k or capped 50) is run
                             through an LLM reranker that returns
                             a reordered list with per-result
                             :reasoning + :fitness-score.
       :model              - optional OpenRouter model id override for
                             the reranker (RR-2). Only meaningful when
                             :rerank-with-intent is also provided; nil
                             is a no-op (the reranker resolves its own
                             evidence-tested default).
   Returns a vector of result maps:
     [{:content \"...\" :score 0.87 :rank 1 :document-id \"...\"
       :document-metadata {:granularity :target-id :confidence :last-update}
       ;; Present only when :rerank-with-intent was provided:
       :reasoning \"...\" :fitness-score 0.87}]

   Fetch size: the caller's k (the reranker's `rerank-fetch-k` pool when reranking). A search
   across both tree axes asks for twice that, because a class is indexed on both axes and the two
   rows fold into one candidate.

   Limit: a `:k` that is not a positive integer is refused before anything else,
   with or without an index: `ex-info` with
   `:cognitect.anomalies/category :cognitect.anomalies/incorrect`.

   Cold-search semantics: if the context defines no description index
   (`description-index-id` in `:ontology/indexes`), returns [] and logs
   ::search-cold-no-index. Recall is `recall-descriptions`.

   Rerank-failure semantics: if the LLM call throws or returns nil,
   fall back to the pure-ColBERT top-K + log ::rerank-failed. The
   caller sees no exception."
  {:arglists '([ctx {:keys [query granularity k rerank-with-intent model exclude-classes]
        :or {granularity :all k 10}}])}
  [ctx options]
  (queries/search-descriptions ctx options))

(defn search-claims
  "Search the text of the learning ontology's claims through the library's claim index
   (`claim-index-id` in `:ontology/indexes`). Every narrowing is made at the source, before
   ranking, through the library's search: the result is the top `k` of what was asked for,
   ranked 1 to `k`, never a bulk fetch filtered afterwards. A claim recorded or changed before
   a search is found, or found changed, by it, with no rebuild in between.

   Options:
     :query            the text to search for (required)
     :k                how many claims to return (default 10)
     :kind             one of :strength :weakness :guard :capability :representative-use, or a
                       set of them: only claims linked to their target by the relationship of
                       any named kind. An unknown kind throws, naming it.
     :targets          a collection of `[granularity target-id]`: only claims of those targets
     :family           the id of a domain family: only claims of its targets: the family,
                       its sub-families (transitively, through skos:broader) and the observed
                       trees that are instances of any of them. `:family` and
                       `:targets` together narrow to the claims both name.
     :status           :validated or :candidate
     :include-retired? retired claims are excluded unless true

   Returns a vector of `{:claim-id :kind :content :granularity :target-id :status :support
   :retired? :matching-passage :score :rank}`, `:rank` from 1. A context that defines no claim
   index, and a tenant that has no learning ontology, give []. A `:k` that is not a positive
   integer is refused, with or without an index: `ex-info` with
   `:cognitect.anomalies/category :cognitect.anomalies/incorrect`."
  [ctx options]
  (queries/search-claims ctx options))

(def classify-task
  "C-2c-1: pure classification function. Given a task signature +
   optional parent-context summary + threshold, returns a tree-class
   assignment (matched corpus entry above threshold OR fresh UUID mint).

   See `ai.obney.orc.ontology.core.task-classifier/classify-task` for
   the full docstring."
  queries/classify-task)

(def classify-behaviors
  "R05b: pure behavioral classification. Given a task signature +
   threshold (+ optional :structural-context + :top-n), returns top-N
   behavioral-subtree examples from the Layer-2 corpus with reasoning.

   The corpus is FEW-SHOT EXAMPLE MATERIAL for the recursive RLM
   researcher; the model decides reuse/adapt/mint. composes-into
   edges in the concept graph are RETRIEVAL HINTS, not gates.

   See `ai.obney.orc.ontology.core.task-classifier/classify-behaviors`
   for the full docstring."
  logic/classify-behaviors)

(defn format-context-for-llm
  "Format ontology context for injection into LLM prompts.

   Converts a rich ontology context map (:recommended-patterns,
   :patterns-to-avoid, :related-concepts, :problem-hierarchy) into a
   markdown-formatted string suitable for inclusion in an LLM system prompt.

   Args:
     context: The context map
     opts: Configuration map
       :include #{:patterns :failures :related :hierarchy :examples}
       :max-items - Max items per section (default 5)

   Returns:
     Formatted markdown string for prompt injection, or nil if empty"
  [context opts]
  (logic/format-context-for-llm context opts))

(defn merge-guards
  "Merge Grain CAS guards into one that rejects exactly when at least one input
   would. Forwards to the ontology library's merge helper; returns an anomaly on
   an invalid input."
  [& guards]
  (apply ontology-grain/merge-guards guards))

(defn merge-anchored-guards
  "Merge Grain CAS guards into one that rejects exactly when at least one input would,
   after bounding each to the events after the tenant's latest event as it is now, so the
   merged guard reads the events since that position and not the tenant's history. Use it
   wherever a host guard is merged with a library guard: a guard without `:after` covers all
   history, and a merged guard reads the widest read of its parts. Returns an anomaly on an
   invalid input."
  [ctx & guards]
  (apply commands/merge-anchored-guards ctx guards))

(defn learning-writes
  "The learning-ontology writes of the learning decisions among `events` (description
   bodies, claim deltas, domain-family and behavior mints), prepared once, in order, for
   one append: `{:command-result/events [...] :command-result/cas guard}`, with no events
   and no guard when nothing changes. A commit of several decisions prepares them here
   together, so a target they all touch is created once, and merges the guard with its
   own. Returns the anomaly the library gives on a refusal."
  [ctx events]
  (commands/learning-writes ctx events))

(defn cut-over!
  "Replay the tenant's learning history, recorded by an earlier ORC as ORC events before the
   learning ontology existed, into its learning ontology. A host runs it for each tenant
   before serving the tenant's traffic, because readers see none of the history until then;
   otherwise the tenant's first learning decision runs it. Running it again writes nothing.
   Returns `{:batches n}`, n being the replay batches this call appended, or the anomaly that
   stopped it; an interrupted cutover resumes on the next call."
  [ctx]
  (commands/cut-over! ctx))

(defn convert-whole-bodies!
  "Convert the whole bodies of the tenant's tree classes to claims, once per tenant, after
   the history replay (`cut-over!`). Each target converts as `convert-whole-body!` converts
   it. Returns `{:converted n}`, or the anomaly that stopped it. A tenant that has no
   learning ontology yet, or whose conversion is recorded by its
   `:living-description/whole-bodies-converted` marker, is left as it is and gains no event.
   The marker is appended after the last target converts, so an interrupted conversion
   resumes on the next call without converting a target twice."
  [ctx]
  (commands/convert-whole-bodies! ctx))

(defn bring-up-to-date!
  "`cut-over!` and then `convert-whole-bodies!`: what a consolidation and a classification run
   before they read, through the `:cut-over!` capability of the `:ontology` integration.
   Returns the replay's `{:batches n}`, or the anomaly that stopped either step."
  [ctx]
  (commands/cut-over-and-convert! ctx))

(defn convert-whole-body!
  "Convert the whole body a target holds to claims. Returns nil when the target holds no
   whole body to convert: it has no capability, strength, weakness, representative use or
   guard, or it already holds claims (a target that has only graph metadata is not legacy).
   A tree-class seed the baseline corpus recorded and nobody has changed converts as authored
   knowledge, whose guards enforce as the whole body's did, and is given the name R-Inject
   shows for it; any other body converts as the legacy corpus. The claims carry the dates of
   the body, and their identifiers are a function of the target and its body. Otherwise
   returns the claim decision's result."
  [ctx granularity target-id]
  (commands/convert-whole-body! ctx granularity target-id))

(defn await-tree-enrichment
  "Wait, within a bound, for the enrichment decision about the Phase-2 tree that
   ran as `tick-id`, so that a researcher which has just completed that tree reads
   descriptions that include what the tree taught. `opts`: `:timeout-ms` (a few
   seconds by default; pass `{}` for the default). Returns `:nothing-to-record` at once when enrichment has
   nothing to record for that tree, `:considered` when the decision is recorded and
   `:timed-out` past the bound, which it logs; it never waits longer than the bound."
  [ctx tick-id opts]
  (processors/await-tree-enrichment ctx tick-id opts))

(defn learning-target-name
  "The name a decision gave a target, as R-Inject shows it: the label of the target's concept
   unless it is still the identifier the target is labelled by before it is named, or the
   domain label of a domain family. Nil when the target has no name."
  [ctx granularity target-id]
  (read-models/learning-target-name ctx granularity target-id))

(integrations/register-capabilities!
 :ontology
 {:await-tree-enrichment #'await-tree-enrichment
  :build-task-signature #'logic/build-task-signature
  :classify-behaviors #'classify-behaviors
  :classify-task #'classify-task
  :cut-over! #'bring-up-to-date!
  :default-rerank-timeout-ms #'logic/default-rerank-timeout-ms
  :existing-domain-families #'existing-domain-families
  :get-behavior-mint-by-logical-action #'get-behavior-mint-by-logical-action
  :get-claim-set-version #'get-claim-set-version
  :get-description #'get-description
  :get-narrower-concepts #'logic/get-narrower-concepts
  :learning-target-name #'learning-target-name
  :learning-writes #'learning-writes
  :merge-guards #'merge-guards
  :merge-anchored-guards #'merge-anchored-guards
  :rerank-fallback-sources #'logic/rerank-fallback-sources
  :search-descriptions #'search-descriptions})

(integrations/register-code-functions!
 :ontology
 {'ai.obney.orc.ontology.core.field-analyzer/extract-field-metadata #'logic/extract-field-metadata
  'ai.obney.orc.ontology.core.field-analyzer/filter-embeddable-fields #'logic/filter-embeddable-fields})

(defn learning-ontology!
  "Return `{:ontology-id uuid}` of the tenant's learning ontology, creating it with
   its whole schema in one append the first time. Idempotent and race-safe: callers
   racing on a new tenant create exactly one ontology. Any other failure is returned
   as the anomaly."
  [ctx]
  (commands/learning-ontology! ctx))

(defn learning-target-uri
  "The identity of a description target: the granularity name, a colon and the
   identifier, so one identifier at two granularities is two targets."
  [granularity id]
  (logic/learning-target-uri granularity id))

(defn learning-target-class
  "The learning ontology class of the description targets at a granularity:
   :node-type, :node-instance, :tree-fingerprint, :tree-class or :behavioral-subtree."
  [granularity]
  (logic/learning-target-class granularity))

(def learning-claim-class
  "The learning ontology class of a description claim."
  learning-ontology/learning-claim-class)

(def learning-domain-family-class
  "The learning ontology class of a domain family, a kind of tree class."
  learning-ontology/learning-domain-family-class)

(def description-claim-property
  "The general relationship from a description target to its claims of every kind."
  learning-ontology/description-claim-property)

(defn claim-property
  "The relationship linking a claim of a kind to its target. Kinds are :capability,
   :strength, :weakness, :guard and :representative-use; each refines
   `description-claim-property`."
  [kind]
  (logic/claim-property kind))

(def composes-into-property
  "The relationship from a behavioral subtree to a tree class it composes into."
  learning-ontology/composes-into-property)

(def composed-of-property
  "The relationship from a tree class to a behavioral subtree composed into it."
  learning-ontology/composed-of-property)

(def instance-of-property
  "The relationship from a tree fingerprint to its tree class."
  learning-ontology/instance-of-property)

(def family-index-id
  "The id of the derived late-interaction index of the domain families' full descriptions
   (birth description plus learned summary), the key a host defines in `:ontology/indexes`."
  logic/family-index-id)

(def family-index-definition
  "The definition of the family index for a late-interaction model: the birth description and
   learned summary of every `learning:DomainFamily`. A host puts it in `:ontology/indexes` under `family-index-id`."
  logic/family-index-definition)

(def description-index-id
  "The id of the derived late-interaction index of the learning ontology's Living Descriptions,
   the key a host defines in `:ontology/indexes`."
  logic/description-index-id)

(def description-model-settings
  "The settings of the ColBERT model behind the description index (464 query rows, 256-token
   passages): what the retired description index ran with."
  logic/description-model-settings)

(def domain-penalty-model-settings
  "The settings of the late-interaction model behind the domain penalty (464 query rows,
   documents kept whole): what the retired colbert-service penalty rerank ran with. A host
   builds the model with them and puts it in the context as `:domain-penalty-model`."
  logic/domain-penalty-model-settings)

(def description-index-definition
  "The definition of the description index for a late-interaction model: the `:summary` of the
   Living Description of every learning target. A host puts it in `:ontology/indexes` under
   `description-index-id`."
  logic/description-index-definition)

(def claim-index-id
  "The id of the derived late-interaction index of the learning ontology's claims (the text of
   each `learning:DescriptionClaim`), the key a host defines in `:ontology/indexes`."
  logic/claim-index-id)

(def claim-index-definition
  "The definition of the claim index for a late-interaction model: the content of every claim.
   A host puts it in `:ontology/indexes` under `claim-index-id`, on the same model as the
   description index."
  logic/claim-index-definition)

(defn learning-description
  "A target's description as the learning ontology holds it, shaped as today's fold
   value: `{:current :claims :retired-claims :updated-at}` for a claim-backed target and
   `{:current}` for a wholesale one. Nil when the ontology holds no such target."
  [ctx granularity target-id]
  (read-models/learning-description ctx granularity target-id))

(defn learning-target-label
  "The label of a target's concept in the learning ontology: the name a metadata decision
   gave it, else its identifier as text. Nil when the ontology holds no such target."
  [ctx granularity target-id]
  (read-models/learning-target-label ctx granularity target-id))

(defn learning-replay!
  "Write the state an ordered learning event log implies into the tenant's learning
   ontology: each target's description and claims, live and retired, as today's fold
   derives them. Events may use legacy or current names, and claims keep the identity they
   were recorded with. Idempotent: replaying the same log again appends nothing. Appends
   no ORC decision events. Returns `{:batches n}`, or the anomaly that stopped the replay."
  [ctx events]
  (commands/learning-replay! ctx events))

(defn tree-reranker
  "Turn any ORC tree (a decision model, an LLM judge, a cross-encoder behaviour tree) into an
   ontology-library reranker, from explicit pointers into the tree's declared blackboard
   contract. Register the result in the context under `:ontology/rerankers`, keyed by `:id`,
   and name it in a search's `:rerank`.

   `:id` the reranker's id; `:tree` a sheet definition as `workflow` builds it; `:query` the
   blackboard key (a string) the search's query text goes to; `:candidates` the key (a vector
   of maps with `:uri`) the candidates go to, each carrying only the fields that map declares;
   `:ranked` the key (a vector of maps with a `:uri` string) the tree writes its per-candidate
   judgments to; `:score` the numeric judgment field that is the score; `:exclude` optionally
   the boolean judgment field that drops a candidate.

   Throws an ex-info naming the mismatch when the declared contract does not fit the pointers
   or a pointer names an undeclared key. Builds the tree once, here. On each rerank it runs
   the tree, orders the judgments by score (highest first, the tree's order on ties), drops
   the excluded ones and returns every other declared judgment field as the result's
   `:rerank-annotations`. A tree that does not succeed, or a judgment that breaks the declared
   contract, fails the rerank."
  [ctx pointers]
  (logic/tree-reranker ctx pointers))
