(ns ai.obney.orc.ontology.core.extract-subbehavior
  "EB4 — the EXTRACT subbehavior as a delegatable ORC sheet.

   The THIRD real subbehavior on the EB1 registry/delegation pattern (after EB2
   Survey + EB3 Model). A subbehavior is a first-class composed ORC sheet, built
   via the DSL + `build-workflow!`, registered under a stable name → deterministic
   sheet-id, and invoked from a central evolver tree via `:delegate` (child tick,
   isolated blackboard, mapped `:reads`/`:writes`).

   ## What Extract does (its ONE job)

   Turn the EB3 MODEL-SPEC × the SOURCE into the actual DRAFT SET — author a
   per-row extraction transform that ENFORCES the model-spec's grain + scope +
   URI-keying + edges, then APPLY it over the FULL source and collect the drafts
   with per-row error counting. It re-houses DT4 (the focused Transform node) +
   the DT4-grounding field-grounding fix (the real-row-key-shape surfacing) as a
   first-class subbehavior. It does NOT re-profile, re-model, or re-decide
   grain/scope (EB2/EB3 own those) — it TRANSLATES the model-spec into executable
   per-row code and applies it.

   ## A THREE-node sheet: :code → :llm → :code (NOT a single node)

   Extract is genuinely a three-step pipeline, and the steps split cleanly across
   node types (the V17/V20/DT4 lessons made first-class):

     1. `:code` SAMPLE — call `discovery-tree/mechanical-sample-rows` on the
        source to pull a small set of REAL rows DIRECTLY from the V06 per-format
        source-tool registry. This is the DT4-grounding fix: the AUTHORITATIVE
        key-shape (csv → string-keyed maps; sql/excel → keyword-keyed maps),
        read from the medium's own tools — NOT trusted from an LLM-emitted
        profile sample (which may re-key / stringify it). The `:code` node returns
        native Clojure, so the rows cross to the next node PARSED (C1: `:code`
        output is parsed naturally — no JSON-string hazard).

     2. `:llm` AUTHOR — author the per-row transform. Given the REAL sample-row
        KEYS (from node 1) + the EB3 model-spec's entity-types/grain/scope, the
        node emits a `(fn [row] -> {:concept-drafts [...] :relationship-drafts [...]})`
        AS A STRING that mints NODES (not edges), honors the grain (one concept
        per entity, not per raw row) + the scope-filter, and grounds every field
        access in the ACTUAL keys. `:reasoning` is written FIRST (#13). The
        transform-source is a STRING, so it crosses `:delegate` fine (no
        structured-map C1 issue — the C1 `:llm` failure mode only bites MAP
        writes that need flatten+reassemble; a string write is returned verbatim).

     3. `:code` APPLY — call `rlm-discovery/apply-extraction-transform!` with the
        source descriptor + the authored transform-source + the selector. It
        streams the FULL source via V19 `stream-all`, applies the transform to
        EVERY row, and returns the FULL draft set + per-row error count (a high
        failure rate surfaces loudly; the source is not aborted). Native return.

   ## Re-orchestration, not rewrite (8) + domain-agnostic (12)

   The transform-authoring PROSE is re-housed from DT4
   (`discovery-tree/transform-node-prompt` + `key-shape-block`) VERBATIM through
   the promotion seam — no fork of the grain/scope/grounding reasoning. The
   sampling + apply are the REUSED DT4-grounding `mechanical-sample-rows` + V20
   `apply-extraction-transform!` (no fork). The only EB4 additions are the thin
   `:code` wrapper fns (so the V06/V20 fns slot into the code-node `:fn` calling
   convention) and the `:llm`-node I/O framing. No vertical knowledge: the entity
   model, scope, and field access are all decided/grounded from the model-spec +
   the real sampled rows at runtime — no CIP/SOC/IPEDS/industry schema baked in.

   ## C1 — what crosses `:delegate` here

   The OUTPUT contract that crosses `:delegate` back to the central tree is the
   draft set + the report. `:concept-drafts` / `:relationship-drafts` are VECTORS
   produced by a `:code` node (apply-extraction-transform! returns real Clojure
   data); a `:code`-node output is parsed naturally across `:delegate` (the C1
   `:llm` JSON-string failure mode is node-type-specific to the AI executor's
   schema-coercion path, which a `:code` write does not traverse). The blackboard
   still declares STRUCTURED schemas for them so the contract shape is documented
   and any later AI-path routing stays robust (the EB2/EB3 defense-in-depth)."
  (:require [ai.obney.orc.orc-service.interface :as dsl]
            [ai.obney.orc.ontology.core.discovery-tree :as dt]
            [ai.obney.orc.ontology.core.rlm-discovery :as rlm-discovery]
            [ai.obney.orc.ontology.core.resilience :as res]
            [ai.obney.orc.ontology.core.container-select :as csel]
            [ai.obney.orc.ontology.core.container-aggregate :as cagg]
            [ai.obney.orc.ontology.core.container-shape :as cs]
            [ai.obney.orc.ontology.core.vocabulary-binding :as vb]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.core.survey-subbehavior :as survey]
            [clojure.edn :as edn]
            [clojure.string :as str]))

;; =============================================================================
;; MC-5 — multi-container traversal helpers
;;
;; A structured source is one OR MANY containers (a csv: one; a relational store:
;; many tables; a workbook directory: many sheets). The uniform container contract
;; (`list-containers` → `[{:name …}]`) makes every format a single code path; the
;; per-container `sample-rows` / `stream-all` already accept a container selector
;; by name. So the multi-container loop iterates the contract's containers and runs
;; the SAME per-container SAMPLE → AUTHOR → APPLY unit once per container, accumu-
;; lating the drafts — never collapsing a many-container source to its largest one.
;; Domain-agnostic (12): it reads container names + keys, names no field/container.
;; =============================================================================

(def default-max-containers
  "The default ceiling on how many containers the multi-container orchestrator
   traverses in one run (MC-0 discipline — every command bounded). A source with
   hundreds of containers would otherwise run hundreds of per-container `:llm`
   authors; this caps it. The report records the TOTAL vs the PROCESSED count so
   the bound is HONEST (no false-green). A caller can raise it via the optional
   `:max-containers` input."
  25)

(def default-max-extract-concurrency
  "GC-13 — the default BOUND on how many per-container extract child ticks run
   CONCURRENTLY in `orchestrate-extract-containers`. model-extract was MEASURED as
   55.6% of build wall-clock because the per-container SAMPLE→AUTHOR→APPLY child
   ticks ran SERIALLY (one `dsl/execute` per container in a `mapv`), each AUTHOR a
   ~10 s `:llm` call → serial time grows LINEARLY with container count. Running the
   ticks with bounded concurrency cuts that wall-clock (a proven ~44% drop on the
   extract phase) WITHOUT scrambling drafts (each child tick has its own
   `child-tick-id` + isolated blackboard). The bound is small-and-sane: it caps
   how many simultaneous `:llm` authors fire so a source with many containers does
   NOT slam the provider's rate limit or balloon memory. A caller can tune it via
   the optional `:max-extract-concurrency` input (like `:max-containers`)."
  5)

(defn bounded-parallel-map
  "GC-13 — run `f` over `coll` with BOUNDED concurrency, returning a vector of the
   results in INPUT order. At most `max-concurrency` invocations of `f` are in
   flight at once (a `Semaphore` gates entry); each item runs in its own
   `(future …)`. ORDER-PRESERVING: results are collected back into their input
   slots regardless of completion order, so a later item finishing first never
   scrambles attribution.

   HONEST FAILURE ISOLATION (#4/#5): if `f` THROWS on an item, that item's slot
   becomes `{::error <Throwable>}` (the throwable surfaced, not swallowed) and the
   batch does NOT abort — every other item still completes and stays correctly
   ordered. The caller decides how to render the marker (the orchestrator turns it
   into that container's honest `:failure` `:extraction-report` entry).

   `max-concurrency` is clamped to at least 1 (a nil/<=0 bound → serial). N=1
   reduces to a single in-order invocation, so a single-container source behaves
   exactly as the prior serial `mapv`. This is a `:code`-orchestrator fan-out over
   the existing child-tick mechanism — NOT a `:map-each` leaf (ORC-PRINCIPLES §14)
   — so it re-orchestrates, it does not fork the pipeline (#8)."
  [max-concurrency f coll]
  (let [items (vec coll)
        n (count items)
        bound (max 1 (or max-concurrency 1))
        sem (java.util.concurrent.Semaphore. bound)
        ;; each item runs in its own future; the semaphore caps how many are in
        ;; flight. A throw is CAPTURED into an ::error marker (never propagated out
        ;; of the future) so one bad item cannot abort the batch (#4/#5).
        futs (mapv
              (fn [item]
                (future
                  (.acquire sem)
                  (try
                    (f item)
                    (catch Throwable t
                      {::error t})
                    (finally
                      (.release sem)))))
              items)]
    ;; deref in INPUT order → results land in their original slots (order-
    ;; preserving). Each deref blocks until that slot's item completes; the
    ;; semaphore already bounded how many ran at once.
    (mapv deref futs)))

(def default-max-extract-windows
  "GC-7 — the default ceiling on `stream-all` windows the per-container extract
   consumes. Each window is one bounded read (the sql per-window hard cap is 100
   rows), so this caps a pathologically large table (IPEDS `C2022_A` ≈ 1.6M rows)
   to a representative sample within the node timeout rather than streaming the
   whole table. The extraction report records `:windows`, `:rows-streamed`, AND a
   `:truncated?` flag (windows hit the ceiling → more rows remained) so the cap is
   HONEST (no false-green, Discipline 4). Behavior-preserving: this is the value
   (50) the two extract apply nodes hardcoded before GC-7 named it."
  50)

(defn extract-truncated?
  "GC-7 — HONEST truncation signal: the stream hit the `:max-windows` ceiling, so
   the table almost certainly had more rows than were sampled. `stream-all` stops
   either at a short/empty window (table exhausted → NOT truncated) or at the
   `:max-windows` guard (ceiling bit → truncated). A windows count at the ceiling
   is the ceiling-bit case."
  [windows max-windows]
  (boolean (and (number? windows) (number? max-windows) (>= windows max-windows))))

(defn list-source-containers
  "Enumerate the source's containers via the uniform container contract
   (`list-containers` → `[{:name …}]`). Returns a vector of container maps (one
   entry for a single-container source, many for a relational store / workbook
   directory), or `[]` when the source exposes no container contract. The result's
   `:name` is the per-container selector the SAMPLE / APPLY steps key on. Domain-
   agnostic + format-agnostic — one code path for every medium."
  [source]
  (let [container-contract (requiring-resolve
                            'ai.obney.orc.orc-service.core.source-tools/container-contract)
        cc (try (container-contract {:type (:type source)
                                     :format (:format source)
                                     :path (:path source)})
                (catch Throwable _ nil))]
    (if (and (map? cc) (fn? (:list-containers cc)))
      (vec (try ((:list-containers cc)) (catch Throwable _ nil)))
      [])))

;; =============================================================================
;; The extract contract — the transform contract (re-housed from DT4) + the
;; apply-step return shape (re-housed from V20)
;; =============================================================================

(def transform-contract-keys
  "The DT4-frozen transform-node output contract, re-used verbatim (no drift)
   from `discovery-tree/transform-contract-keys` — the `:llm` AUTHOR node's
   structured output: the per-row transform SOURCE string + the table/sheet
   selector. The `:llm` node also writes `:reasoning` FIRST (#13)."
  (vec dt/transform-contract-keys))

(def draft-contract-keys
  "The EXTRACT subbehavior's public OUTPUT contract — the draft set the APPLY
   `:code` node produces (the V20 `apply-extraction-transform!` return), surfaced
   to the central tree across `:delegate`. `:concept-drafts` /
   `:relationship-drafts` are the SAME draft shapes `compile-discovery-source!`
   ingests (so the caller flows them through compile + V18 integrity unchanged);
   `:extraction-report` carries the per-row coverage/error counts (the no-false-
   green signal — a high `:rows-errored` or a 0-concept result is a FAIL the
   caller can gate on)."
  [:concept-drafts :relationship-drafts :extraction-report])

(def concept-drafts-schema
  "STRUCTURED Malli schema for the `:concept-drafts` write — a VECTOR of draft
   MAPS (each carries at least `:uri` + `:label`; other fields tolerated). A
   concrete `[:vector [:map …]]` (NOT a bare `:map`/`:any`) documents the shape +
   keeps the contract robust across `:delegate`. `{:closed false}` + `:any` leaf
   values tolerate the model-variable per-draft shape (attributes/evidence)."
  [:vector [:map {:closed false}
            [:uri {:optional true} :string]
            [:label {:optional true} :string]
            [:description {:optional true} :string]]])

(def relationship-drafts-schema
  "STRUCTURED Malli schema for the `:relationship-drafts` write — a VECTOR of
   edge-draft MAPS (each carries `:source-uri` + `:target-uri` + `:predicate`)."
  [:vector [:map {:closed false}
            [:source-uri {:optional true} :string]
            [:target-uri {:optional true} :string]
            [:predicate {:optional true} :string]]])

(def extraction-report-schema
  "STRUCTURED Malli schema for the `:extraction-report` write — the V20
   apply-step coverage/error counts (the no-false-green signal). Mirrors
   `apply-extraction-transform!`'s return minus the verbatim draft vectors
   (those are the sibling writes). `{:closed false}` tolerates extra keys."
  [:map {:closed false}
   [:selector {:optional true} [:maybe :string]]
   [:rows-streamed {:optional true} :int]
   [:rows-ok {:optional true} :int]
   [:rows-errored {:optional true} :int]
   [:windows {:optional true} :int]
   [:concept-count {:optional true} :int]
   [:relationship-count {:optional true} :int]
   ;; MC-6 — the cross-container relating summary (edge count + honest
   ;; unmaterialized-relation surfacing). `:any` tolerates the nested map shape.
   ;; MT-7a — the vocabulary-binding surface: drafts EXCLUDED for a freelanced
   ;; :entity-type (`{:count n :types [<as-emitted> …]}`, plus
   ;; `:rejected-aggregation-type` when an aggregation-spec's type didn't
   ;; resolve). Present whenever a non-empty vocabulary was enforced — never a
   ;; silently-landed freelanced draft (#5).
   ;; MT-7b — the PER-CONTAINER vocabulary-proposal admission outcome
   ;; (`{:outcome :admitted/:snapped-to-existing/:rejected :admitted? … …}`,
   ;; the `admit-proposal` return). Present only when the AUTHOR made a
   ;; proposal.
   ;; MT-7b — the AGGREGATE proposal LEDGER (orchestrator-level reconciliation:
   ;; `{:proposed n :admitted […] :merged n :requires-review […] :rejected […]}`).
   ;; Present only on the aggregate report of a run where ≥1 container proposed.
   ;; wide-stats URI-explosion guard — `{:distinct-uris n :distinct-keys n
   ;; :distinct-types n :exploded? bool}`. Present whenever the container's
   ;; MT-1 shape is :wide-stats and the per-row apply ran (an `:exploded? false`
   ;; entry is evidence the check RAN — never a claimed-but-not-run check).
   ;; W2b observation grain-conformance guard — `{:distinct-uris n
   ;; :distinct-grain-tuples n :distinct-types n :exploded? bool
   ;; :grain-equals-row? bool}`. Present whenever the container produced
   ;; observation-typed drafts and the per-row apply ran (an `:exploded? false`
   ;; entry is evidence the check RAN). `:grain-equals-row?` is a modeling-
   ;; judgment ADVISORY (observability only — never gates).
   ])

(def container-schema
  [:map {:closed false}
   [:name {:optional true} :string]
   [:shape {:optional true} [:or :keyword :string]]])

(def source-row-schema
  [:map-of [:or :string :keyword]
   [:or :nil :string :boolean :int :double [:vector :string]]])

(def aggregation-spec-schema
  [:map {:closed false}
   [:operation {:optional true} [:or :keyword :string]]])

(def entity-type-proposal-schema
  [:map {:closed false}
   [:type {:optional true} :string]
   [:uri-keying-fields {:optional true} [:vector :string]]
   [:description {:optional true} :string]])

;; =============================================================================
;; Node 1 (`:code`) — SAMPLE real rows + their EXACT key-shape (REUSE DT4-grounding
;; `mechanical-sample-rows`; no fork)
;; =============================================================================

(defn sample-rows-code
  "The Node-1 `:code` `:fn`. Reuses `discovery-tree/mechanical-sample-rows` (the
   DT4-grounding fix) to pull REAL rows DIRECTLY from the source's own V06 tools —
   the AUTHORITATIVE key-shape the transform will see at apply time, NOT an
   LLM-re-keyed profile sample. Receives the code-node calling convention
   (`{:inputs {:source <descriptor>}}`) and writes `:sample-rows` (native Clojure
   — crosses to the `:llm` node parsed). Domain-agnostic: it reads keys, names no
   field."
  [{:keys [inputs]}]
  (let [{:keys [source]} inputs
        ;; an authored model-spec MAY carry a selector hint for sql/excel; we let
        ;; mechanical-sample-rows pick the largest table when none is given (its
        ;; documented default), so the surfaced shape is the extraction target.
        selector (:selector source)
        rows (dt/mechanical-sample-rows source selector)]
    {:sample-rows (vec rows)}))

;; =============================================================================
;; Node 2 (`:llm`) — AUTHOR the per-row transform, grounded in the REAL sample-row
;; keys + the model-spec (re-house DT4 `transform-node-prompt` + `key-shape-block`)
;; =============================================================================

(def ^:private runtime-goal-sentinel
  "DT4's `transform-node-prompt` interpolates a goal that ONLY orients. The
   Extract subbehavior gets its modeling decisions from the model-spec (a
   `:delegate` :reads input), so a single sheet serves any goal. We pass this
   sentinel where the DT4 body expects the orienting goal text, then frame the
   `:llm` node to read the model-spec + sample-rows from the blackboard. This
   keeps the DT4 transform-authoring reasoning re-housed verbatim (no fork)."
  "the GOAL is reflected in the model-spec provided to you at runtime")

(defn- llm-io-framing
  "Adapt the DT4 body (written for a `:repl-researcher`'s `(get-input …)` /
   `(final! …)` / source-sampling tool session) to THIS `:llm` node's I/O model.
   An `:llm` node is GIVEN its `:reads` keys as context (the model-spec + the
   REAL sampled rows — already pulled by Node 1) and PRODUCES its `:writes` keys
   as parsed output. There is NO tool session here — the sampling already
   happened in the `:code` node, so the model does NOT sample, does NOT call
   tools, and does NOT emit a tree; it reads the two inputs and emits the
   transform source + selector. This block tells the model exactly that, so the
   re-housed DT4 prose (which references sampling + `final!` + tools) reads
   correctly for an `:llm` node."
  []
  (str "*** HOW THIS NODE WORKS (read carefully) ***\n"
       "You are a single AUTHORING step. You are GIVEN two inputs as context: the "
       "MODEL-SPEC (`model-spec`, the EB3 modeling decision — entity-types with "
       "their grain-strategy + uri-keying-fields, the scope-filter, the edges) and "
       "a set of REAL SAMPLE ROWS (`sample-rows`, pulled DIRECTLY from this source "
       "by the prior step — the EXACT maps the transform will receive at apply "
       "time, with the source's REAL keys). You do NOT call any tools, you do NOT "
       "sample the source yourself (it was already sampled for you), and you do NOT "
       "emit a behavior tree — you AUTHOR a pure per-row transform grounded in "
       "those inputs and PRODUCE the declared output fields below. Ignore any "
       "general guidance about tool sessions, `get-input`, `final!`, `emit-tree!`, "
       "or sampling the source — for THIS node you read the two inputs and emit the "
       "declared output fields.\n\n"
       "GROUND YOUR FIELD ACCESS IN THE PROVIDED `sample-rows`: the REAL ROW KEY "
       "SHAPE block below was derived from those exact sampled rows. Access every "
       "field with the EXACT key (and key TYPE) shown there — a key that does not "
       "appear in the sample is NOT in the row and yields nil for EVERY row "
       "(a 0-concept false-empty). The scope-filter and the in-scope value set, if "
       "any, must likewise be grounded in the real rows' values.\n\n"))

(defn- output-framing
  "Spell out the `:llm` node's declared `:writes` for the model — `:reasoning`
   FIRST (#13), then the transform-source STRING, then the selector. The DT4
   contract-block already lists the transform-source + selector shapes; this
   block names the write keys + the #13 ordering and reiterates that the
   transform-source is a STRING of Clojure source (it crosses `:delegate` as a
   string, not a structured map)."
  []
  (str "\n\n*** YOUR OUTPUT — produce these fields, REASONING FIRST (#13) ***\n"
       "  1. `reasoning` — FIRST, before anything else: briefly think through how "
       "you ground field access in the sampled row keys, how you enforce the "
       "model-spec's grain (one concept per entity, never one-per-raw-row) and "
       "scope-filter, how you key each concept's :uri from the entity's "
       "uri-keying-fields, and which edges you emit. Chain-of-thought BEFORE the "
       "transform.\n"
       "  2. `transform-source` — a STRING of Clojure source that evaluates to a "
       "`(fn [row] {:concept-drafts [...] :relationship-drafts [...]})`. Field "
       "access grounded in the REAL sampled-row keys; grain + scope enforced "
       "(out-of-scope / non-canonical / breakdown rows return EMPTY drafts); every "
       "concept-draft carries :uri + :label; every relationship-draft carries "
       ":source-uri + :target-uri + :predicate. It is a STRING, not a fn value and "
       "not a structured map.\n"
       "  3. `selector` — the EXACT table/sheet name whose ROWS the transform "
       "consumes (for sql/excel, the table/sheet the sample rows came from; omit "
       "or nil for a csv source).\n"
       "Emit the transform-source as a real STRING of Clojure source — do NOT wrap "
       "it in extra quotes or JSON; the downstream apply-step evals it directly."))

(defn transform-author-prompt
  "The EXTRACT AUTHOR node prompt: the DT4 transform-authoring body
   (`discovery-tree/transform-node-prompt` — which already carries the grain/scope/
   URI-keying/edges reasoning AND the DT4-grounding `key-shape-block` when a
   key-shape is provided) re-housed VERBATIM through the promotion seam — wrapped
   with the `:llm`-node I/O framing (no tool session; the rows were pre-sampled by
   Node 1) and the #13 reasoning-first output framing.

   `key-shape` is the REAL sampled-row key shape (`sample-row-key-shape` output);
   when provided, the DT4 body renders the hard grounding block naming the EXACT
   keys + the format's access idiom (the honest-negative fix). With no key-shape
   the block is empty (back-compat). The model-spec is read at runtime from the
   blackboard; the goal is reflected in the model-spec, so the goal slot gets the
   runtime sentinel. Domain-agnostic (12): no vertical knowledge — it authors a
   transform for ANY structured source from the model-spec + the real rows."
  ([] (transform-author-prompt nil))
  ([key-shape]
   (str
    (llm-io-framing)
    ;; Re-house the DT4 transform-authoring body VERBATIM through the promotion
    ;; seam (discipline 8 — no fork of the grain/scope/grounding reasoning). It
    ;; already carries: the ONE-job framing, the grain (canonical-row-filter /
    ;; breakdown-as-entity) + scope enforcement, URI-keying, edges, the EDN/string
    ;; directive, the DT4-grounding key-shape-block (when key-shape is provided),
    ;; and the transform-contract block. The goal slot gets the runtime sentinel.
    (dt/transform-node-prompt runtime-goal-sentinel key-shape)
    ;; The #13 reasoning-first output framing across the two write keys.
    (output-framing))))

(defn- robust-grounding-tail
  "EB9 — the ROBUST author's extra grounding emphasis. The PRIMARY author's most
   common failure (the gate the resilient step checks: a 0-concept false-empty) is
   MIS-GROUNDING — keying field access off a column the rows do not carry, so every
   draft uri is nil. The ROBUST author is the SAME re-housed DT4 body PLUS this
   tail, which spends extra tokens forcing the model to ECHO the real keys it will
   use BEFORE authoring, then ground every access in them. This is a more-robust
   SECOND attempt of the SAME step (re-orchestration, not a new algorithm — #8),
   tried by the `:fallback` only when the primary's output failed the sanity gate.
   Domain-agnostic (#12): it names no field, only the discipline."
  []
  (str "\n\n*** ROBUST GROUNDING (a careful re-attempt) ***\n"
       "A prior attempt at this step produced an EMPTY result — the most likely "
       "cause is mis-grounded field access (a key that is not actually in the "
       "rows). Be EXTRA careful: in your `reasoning`, FIRST list verbatim the EXACT "
       "keys present in the provided `sample-rows` (copy them character-for-"
       "character, with their key TYPE — string vs keyword). Then author the "
       "transform accessing ONLY those exact keys. Do NOT guess, normalize, or "
       "invent a key name; if a field you expect is absent, work from what IS "
       "present. Re-check that the scope-filter value(s) actually occur in the "
       "sampled rows' values before filtering on them — an over-tight or "
       "mis-typed scope filter is the other common cause of an empty result."))

(defn robust-author-prompt
  "The ROBUST author prompt: the primary `transform-author-prompt` PLUS the EB9
   robust-grounding tail. Used as the `:fallback`'s robust alternative for the
   author step."
  ([] (robust-author-prompt nil))
  ([key-shape]
   (str (transform-author-prompt key-shape) (robust-grounding-tail))))

;; =============================================================================
;; Node 3 (`:code`) — APPLY the transform over the FULL source (REUSE V20
;; `apply-extraction-transform!`; no fork) → drafts + per-row error count
;; =============================================================================

(defn apply-transform-code
  "The Node-3 `:code` `:fn`. Reuses `rlm-discovery/apply-extraction-transform!`
   (the V20 apply-step) — NO fork. Receives the code-node calling convention
   (`{:inputs {:source <descriptor> :transform-source <string> :selector <sel>}}`),
   streams the FULL source, applies the authored transform to every row, and
   writes the THREE output-contract keys: the full `:concept-drafts` /
   `:relationship-drafts` vectors (verbatim — never truncated, #11) and the
   `:extraction-report` (the V20 coverage/error counts + the derived
   concept/relationship counts — the no-false-green signal).

   Honest (#5): a transform that throws on some rows increments :rows-errored and
   the source is NOT aborted; the COUNT is returned so a high failure rate (or a
   0-concept result) surfaces loudly for the caller to gate on."
  [{:keys [inputs]}]
  (let [{:keys [source transform-source selector max-windows model-spec]} inputs
        ;; GC-7 — the window ceiling is the named default (50), caller-overridable
        ;; for an even tighter cap on a known-huge table.
        max-windows (or max-windows default-max-extract-windows)
        ;; GC-11a — deterministic linking-key VALUE carry (see the per-container fn).
        linking-keys (:linking-keys model-spec)
        result (rlm-discovery/apply-extraction-transform!
                {:descriptor source
                 :transform-source transform-source
                 :selector selector
                 :linking-keys linking-keys
                 ;; Bound the stream so a pathologically large table (e.g. IPEDS
                 ;; national completions, millions of rows) yields a representative
                 ;; SAMPLE within the node timeout rather than timing out wholesale.
                 ;; Small csv/excel sources finish in far fewer windows, so this only
                 ;; bites the huge-table case. The :extraction-report records
                 ;; :windows + :rows-streamed + :truncated? so the truncation is
                 ;; HONEST (no false-green); the model's :canonical-row-filter grain
                 ;; collapses breakdown rows, the cap is the backstop.
                 :max-windows max-windows})
        concept-drafts (vec (:concept-drafts result))
        relationship-drafts (vec (:relationship-drafts result))]
    {:concept-drafts concept-drafts
     :relationship-drafts relationship-drafts
     ;; EB9 — a FLAT concept-count so a deterministic resilience sanity
     ;; `:condition` can gate the intermediate state (a `:condition` reads the
     ;; blackboard VALUE, not a nested map field). Mirrors :extraction-report's
     ;; nested :concept-count; written only when the apply node declares it.
     :concept-count (count concept-drafts)
     :extraction-report
     {:selector (:selector result)
      :rows-streamed (:rows-streamed result)
      :rows-ok (:rows-ok result)
      :rows-errored (:rows-errored result)
      :windows (:windows result)
      ;; GC-7 — honest truncation signal (the cap bit; more rows remained).
      :max-windows max-windows
      :truncated? (extract-truncated? (:windows result) max-windows)
      :concept-count (count concept-drafts)
      :relationship-count (count relationship-drafts)
      :errors-sample (vec (:errors-sample result))}}))

;; =============================================================================
;; MC-5 — the per-container SAMPLE / APPLY `:code` `:fn`s. These REUSE the SAME
;; `mechanical-sample-rows` (Node 1) + `apply-extraction-transform!` (Node 3) the
;; single-container fns call — no fork — but key the per-row ops on the ONE
;; container the loop is currently traversing (the `:container` map, a
;; `list-containers` entry). The container's `:name` is the selector both ops
;; resolve through the contract.
;; =============================================================================

(defn sample-rows-for-container-code
  "The per-container SAMPLE `:code` `:fn`. REUSES `mechanical-sample-rows` (Node 1,
   no fork) keyed on the CURRENT container's `:name` (a `list-containers` entry,
   passed as `:container`) instead of letting the default-container heuristic pick
   one — so a many-container source grounds EACH container, not just the largest.
   Falls back to the source's own `:selector` (then the default) when no container
   is supplied (a single-container source). Domain-agnostic: reads keys, names no
   field."
  [{:keys [inputs]}]
  (let [{:keys [source container]} inputs
        selector (or (:name container) (:selector source))
        rows (dt/mechanical-sample-rows source selector)]
    {:sample-rows (vec rows)}))

(defn association-element-key-field
  "CONNECT-3e — for an ASSOCIATION spec whose `:element-entity-type` resolves
   (normalized-EXACT, `vb/resolve-entity-type`) to a vocabulary entry with EXACTLY
   ONE `:uri-keying-fields`, return that keying field NAME. The association fold
   stores the element's identity VALUE under this field (instead of the raw
   `:element-col` name), so GC-1 `canonicalize-drafts` recovers it and mints the
   element's CANONICAL URI — the element then MERGES with the referenced entity's
   canonical node (or becomes a proper new canonical node) instead of ORPHANING
   under a variant scheme.

   The failure this fixes (proven live on O*NET `Related Occupations`, an
   occupation→occupation junction): the element value (a related-occupation SOC)
   lands under the source column `Related O*NET-SOC Code`, but the Occupation type
   is keyed on `O*NET-SOC Code` → GC-1 can't recover it → honest-degrade → 920
   orphan `Occupation/<SOC>` duplicates of the canonical `occupation/<SOC>` nodes.
   It ALSO makes the Skills/Knowledge associations correct BY DESIGN rather than by
   the naming coincidence that their element column already equals the element
   type's keying field.

   Returns nil when the spec is not an association, the element type is unknown to
   the vocab, or its key is compound/empty (a compound key cannot be reconstructed
   from a single element value — honest degrade, the draft keeps today's behavior).
   Pure + total. Domain-agnostic (#12): the type, field, and value all come from
   the runtime vocab + spec; names no domain field. `vocab` is `canonical-types`
   output (`[{:type … :uri-keying-fields … :aliases …} …]`, incl. admitted proposals)."
  [vocab spec]
  (when (cagg/association-mode? spec)
    (when-let [canon (vb/resolve-entity-type vocab (:element-entity-type spec))]
      (let [entry  (first (filter #(= canon (:type %)) vocab))
            fields (when (sequential? (:uri-keying-fields entry))
                     (vec (remove #(empty? (str/trim (str %))) (:uri-keying-fields entry))))]
        (when (= 1 (count fields))
          (first fields))))))

(def wide-stats-guard-min-rows
  "The wide-stats URI-explosion guard's minimum streamed-row FLOOR: below this
   the guard never flags (a small container cannot establish a grain violation
   with confidence, and the witnessed failure mode is a large sheet — 85k rows
   minting 256k row-grain drafts). Named like `wide-stats-min-measures` in
   `container-shape` so the threshold is a documented decision, not a magic
   number."
  500)

(def wide-stats-uri-slack
  "The wide-stats guard's slack multiplier on the URI-per-key invariant:
   `distinct-draft-URIs <= distinct-key-values x distinct-entity-types x SLACK`.
   Legitimate subject-grain authoring may mint a couple of extra nodes per
   subject (a shared category/reference node alongside the subject); the
   witnessed row-grain explosion violates the bound by >10x, so 2 separates the
   two cleanly while a legitimate unique-key sheet (distinct keys = rows) always
   passes."
  2)

(defn- col->str
  "Normalize a column name to a plain string for set-membership between a
   container's `:header` column and a declared keying field. A keyword `:G1` →
   `\"G1\"`; a string passes through; a C1-stringified keyword `\":G1\"` (a keyword
   stringified across the child-tick map-write boundary) → `\"G1\"` (strip the
   leading colon, the SAME tolerance `container-aggregate/wide-stats-key-col`
   uses). Pure + total."
  [c]
  (let [s (if (keyword? c) (name c) (str c))]
    (if (str/starts-with? s ":") (subs s 1) s)))

(defn container-observation-grain-tuple
  "W2b — the declared observation GRAIN-TUPLE this container produces, or nil.

   The composite grain-tuple is the RICHER, correct identity key for observation
   drafts (it SUBSUMES the single-column wide-stats key). Determining it PRE-apply
   (so it can be streamed as the composite `:count-distinct-col`) is deterministic:
   pick the model-spec entity-type marked `:kind observation` (W2a
   `vb/observation-type?`) whose declared `:uri-keying-fields` are ALL present as
   REAL columns of THIS container. Columns come from the container's MT-1 `:header`
   (the source's real columns), falling back to the keys present in `sample-rows`.

   When SEVERAL observation types match, the RICHEST grain (most fields) wins;
   declaration order breaks ties (stable). Returns the grain-tuple as a VECTOR of
   column-name strings — the shape `apply-extraction-transform!`'s composite
   `:count-distinct-col` consumes. nil when the spec declares no observation, the
   container exposes no columns, or no observation type's full grain-tuple resolves
   against this container's columns (honest absence — the observation guard then
   does not run; never a guessed key). Pure + total; domain-agnostic (#12) — the
   type + fields all come from the runtime model-spec + container."
  [model-spec container sample-rows]
  (let [cols (let [hdr (or (:header container) (get container "header"))
                   raw (cond
                         (seq hdr) hdr
                         (seq sample-rows) (keys (first sample-rows))
                         :else nil)]
               (set (map col->str raw)))]
    (when (seq cols)
      (->> (vb/canonical-types model-spec)
           (filter vb/observation-type?)
           (keep (fn [{:keys [uri-keying-fields]}]
                   (let [tuple (vec (remove #(str/blank? (str %))
                                            (or uri-keying-fields [])))]
                     (when (and (seq tuple)
                                (every? #(contains? cols (col->str %)) tuple))
                       (mapv col->str tuple)))))
           ;; stable sort → ties keep declaration order; richest grain first
           (sort-by (comp - count))
           (first)))))

;; ===========================================================================
;; SL-A2 — the SUBORDINATION GRAIN FLOOR (deterministic backstop) + the TREATMENT
;; PROPOSAL derived from SL-A1's reference signal.
;;
;; These MEASURE + gate; they NEVER mutate the model-spec (GC-16). The floor binds
;; on GRAIN, not on which treatment the Model chose: a container the SL-A1 signal
;; proves :subordinate is CONFORMANT when modeled at ANY non-row grain (a :kind
;; observation with a coarse grain-tuple, a plain entity keyed on a NON-row-unique
;; column — a bounded vocabulary, an edge, or attributes folded onto a parent — no
;; entity grounded on it at all). It VIOLATES only when a PLAIN entity is grounded
;; on it at its own ROW grain (one node per row). Type<->container association is by
;; COLUMN MEMBERSHIP (a type's uri-keying-fields subset of the container's real
;; columns) — the SAME seam `container-observation-grain-tuple` uses (composed, not
;; forked). Domain-agnostic (#12): the gate reads the measured ROLE + measured
;; per-column distinctness + the runtime model-spec, and reuses the SAME
;; `container-shape/unique-key-threshold` the shape classifier uses — it names no
;; source, no column, no tuned constant.
;; ===========================================================================

(defn container-columns
  "The SET of a container's real column-name STRINGS (normalized via `col->str`),
   from its MT-1 `:header` (the source's real columns), falling back to the keys of
   `sample-rows`. Empty when neither is present. Pure + total."
  ([container] (container-columns container nil))
  ([container sample-rows]
   (let [hdr (or (:header container) (get container "header"))
         raw (cond
               (seq hdr) hdr
               (seq sample-rows) (keys (first sample-rows))
               :else nil)]
     (set (map col->str raw)))))

(defn container-row-grain-columns
  "The SET of a container's ROW-UNIQUE key columns (normalized strings): the
   NON-numeric columns whose sampled `:distinct-ratio` is at/above
   `container-shape/unique-key-threshold` — the SAME notion of a per-row entity key
   the shape classifier uses. Read from the container's carried classify `:stats`
   (`[{:col :distinct-ratio :numeric-frac} …]`). A column at this distinctness mints
   one node per row when keyed on; the FK / low-cardinality columns fall BELOW it
   (many rows per value → a coarser grain). Empty when `:stats` is absent. Pure +
   total."
  [container]
  (->> (or (:stats container) (get container "stats"))
       (filter (fn [{:keys [distinct-ratio numeric-frac]}]
                 (and (number? distinct-ratio)
                      (>= (double distinct-ratio) cs/unique-key-threshold)
                      (< (double (or numeric-frac 0)) cs/numeric-threshold))))
       (map (comp col->str :col))
       (set)))

(defn- fields-mint-at-row-grain?
  "Does the resolved key FIELD-VECTOR, grounded on container `C`, mint at C's ROW
   grain? True iff its fields are all real columns of C AND EITHER (a) at least one
   field is a ROW-UNIQUE column of C (`row-grain-cols`), OR (b) the fields span >= 2
   DISTINCT parent references of C (`ref-col->parent`) — a junction PAIR that mints
   one node per pair. A key confined to a SINGLE parent's non-row-unique FK (attaching
   to that parent) or to low-cardinality columns (a bounded vocabulary / coarse
   observation dimension) is NOT row grain.

   Finding 2 (KNOWN LIMITATION — documented, not fixed here): a key that is a
   COMPOSITE of NON-row-unique columns which is JOINTLY row-unique yet spans only a
   SINGLE parent (e.g. `[ParentFK detail-col]` where neither column alone is
   row-unique) is NOT flagged — per-column `:distinct-ratio` cannot see composite
   cardinality. This is NARROW: the multi-entity over-mint (>= 2 FKs, the pseo
   full-tuple case) IS caught by the >= 2-parents rule; only a single-FK composite
   slips. It is backstopped by the treatment proposal (steers to observation/edge) +
   the SL-B landing bounds + SL-C's measured-delta check. A future enhancement would
   capture the composite grain-tuple's cardinality during the classify fold. Pure +
   total."
  [fields cols row-grain-cols ref-col->parent]
  (let [fields (mapv col->str (remove #(str/blank? (str %)) (or fields [])))]
    (boolean
     (and (seq fields)
          (every? cols fields)
          (or (some row-grain-cols fields)
              (>= (count (distinct (keep ref-col->parent fields))) 2))))))

(defn- type-mints-at-row-grain?
  "Does entity-type `t` (its `:uri-keying-fields`), grounded on container `C`, mint at
   C's ROW grain? Delegates to `fields-mint-at-row-grain?` — applied identically to a
   PLAIN type's key AND (via the caller) to an OBSERVATION's declared grain-tuple: a
   :kind observation whose grain-tuple is row-unique still mints one node per row and
   is just as much a violation as a plain raw-row entity. Pure + total."
  [t cols row-grain-cols ref-col->parent]
  (fields-mint-at-row-grain? (:uri-keying-fields t) cols row-grain-cols ref-col->parent))

(defn subordinate-grain-floor-violations
  "SL-A2 — the deterministic SUBORDINATION GRAIN-FLOOR verdict. Given the MODEL-SPEC,
   the SL-A1 REFERENCE-SIGNAL (`container-name -> signal`), and the SELECTED
   containers (each carrying its real `:header` + classify `:stats` — SL-A1
   carry-forward), return the VECTOR of selected containers the signal proves
   `:subordinate` that the model-spec would nonetheless mint at RAW-ROW grain. Empty
   vector = the spec CONFORMS to the floor.

   A subordinate + selected container VIOLATES when it would mint at its own ROW
   grain via EITHER (a) a PLAIN (non-observation) entity-type grounded on it at row
   grain (`type-mints-at-row-grain?`), OR (b) a `:kind observation` whose declared
   GRAIN-TUPLE is itself row-unique — a fine-grained observation still mints one node
   per row, so relabeling a raw-row type `:kind observation` does NOT evade the floor.
   The observation grain-tuple is the one the container actually mints at
   (`container-observation-grain-tuple` — the richest resolving tuple, the SAME seam
   extraction uses; composed, not forked), and the SAME row-grain test is applied to
   it. It is CONFORMANT only at a genuinely COARSER grain: a coarse observation
   grain-tuple (a non-row-unique keying column / dimension), a plain entity keyed on a
   non-row-unique column (a bounded vocabulary), an edge, or attributes folded onto a
   parent (no entity grounded on it at row grain).

   Each violation entry: `{:container <name> :role :subordinate :parents [<parent> …]
   :row-grain-columns [<col> …] :offending-types [<plain-type> …]
   :offending-observation-grain-tuple [<col> …]?}` — EVIDENCE for the re-ask, never a
   mutation of the spec. Only SELECTED containers are checked (an unselected container
   is never extracted → can never mint). Pure + total."
  [model-spec reference-signal selected-containers]
  (let [types (vb/canonical-types model-spec)
        plain-types (remove vb/observation-type? types)]
    (->> (or selected-containers [])
         (keep (fn [container]
                 (let [nm (or (:name container) (get container "name"))
                       signal (get reference-signal nm)]
                   (when (= :subordinate (:role signal))
                     (let [cols (container-columns container)
                           row-grain-cols (container-row-grain-columns container)
                           ;; each FK column -> its canonical parent (SL-A1 :references).
                           ref-col->parent (into {} (map (fn [{:keys [via to]}]
                                                           [(col->str via) to])
                                                         (:references signal)))
                           ;; (a) PLAIN entity-types grounded on C at row grain.
                           plain-offending (filterv #(type-mints-at-row-grain?
                                                      % cols row-grain-cols ref-col->parent)
                                                    plain-types)
                           ;; (b) the OBSERVATION grain-tuple THIS container would mint
                           ;; at (the richest resolving tuple — the SAME one extraction
                           ;; uses; container-observation-grain-tuple, composed not
                           ;; forked). A ROW-UNIQUE observation grain-tuple still mints
                           ;; one node per row → a violation, exactly like the plain
                           ;; case; a genuinely COARSER tuple passes.
                           obs-tuple (container-observation-grain-tuple
                                      model-spec container nil)
                           obs-row-grain? (and (seq obs-tuple)
                                               (fields-mint-at-row-grain?
                                                obs-tuple cols row-grain-cols ref-col->parent))]
                       (when (or (seq plain-offending) obs-row-grain?)
                         (cond-> {:container nm
                                  :role :subordinate
                                  :parents (vec (:parents signal))
                                  :row-grain-columns (vec row-grain-cols)
                                  :offending-types (mapv :type plain-offending)}
                           obs-row-grain? (assoc :offending-observation-grain-tuple
                                                 (vec obs-tuple)))))))))
         (vec))))

(defn grain-floor-feedback
  "SL-A2 — a concise, self-contained RE-ASK reason for a set of grain-floor
   `violations` (the `subordinate-grain-floor-violations` output). Names each
   floored container, the parent(s) its rows reference, and the offending raw-row
   type(s), then states the allowed non-row grains. Fed back to the Model VERBATIM
   on the re-ask (never a spec mutation). nil for an empty violation set. Pure."
  [violations]
  (when (seq violations)
    (str "A prior modeling attempt minted at RAW-ROW grain from container(s) whose "
         "rows the measured signal proves SUBORDINATE (they reference an entity "
         "defined in another container). Re-model ONLY these at a coarser grain — an "
         "edge, a :kind observation with a COARSE grain-tuple, a bounded vocabulary, "
         "or attributes folded onto the referenced parent — keeping the rest of the "
         "model the same:\n"
         (str/join "\n"
                   (map (fn [{:keys [container parents offending-types]}]
                          (str "  - container \"" container "\" (references "
                               (str/join ", " (map #(str "\"" % "\"") parents))
                               ") was modeled as raw-row entity type(s) "
                               (str/join ", " (map #(str "\"" % "\"") offending-types))
                               " — one node per row fragments the graph."))
                        violations)))))

(defn treatment-proposal
  "SL-A2 — the deterministic TREATMENT PROPOSAL the Model REFINES (never a mutation).
   Derived PURELY from SL-A1's reference signal's measured hints, per container:

     :observation   — a :subordinate container carrying numeric MEASURES (measures
                      need a home → reify to a coarse-grain observation);
     :edge          — a :subordinate container spanning >= 2 parents (fk-arity >= 2)
                      with no measures (a pairing → an edge, not a node);
     :model-choice  — a :subordinate container with a single FK + its own detail (the
                      Model decides: edge, coarse observation, or vocabulary), OR a
                      :referenced container (an entity others point at). The
                      entity-vs-vocabulary split for a :referenced container is
                      DEFERRED to the Model (the grill decision): the PRIMARY entity is
                      also `:referenced`, so it must NOT be nudged toward vocabulary —
                      the Model models it as the primary entity (it mints normally) or,
                      if it is a small controlled hierarchy, a bounded vocabulary.

   Returns `container-name -> {:proposed <keyword> :role <role> :fk-arity <n>
   :has-measures? <bool>}`. A `:standalone` container gets no proposal (it mints
   normally). Guidance ONLY — the Model may override with justification; the grain
   floor still binds. Pure + total; domain-agnostic (#12)."
  [reference-signal]
  (into {}
        (keep (fn [[nm signal]]
                (let [role (:role signal)
                      arity (or (get-in signal [:hints :fk-arity]) 0)
                      measures? (boolean (:has-measures? signal))
                      proposed (cond
                                 ;; the entity-vs-vocabulary split for a :referenced
                                 ;; container is the Model's call — the primary entity
                                 ;; is also :referenced and must mint normally.
                                 (= role :referenced) :model-choice
                                 (and (= role :subordinate) measures?) :observation
                                 (and (= role :subordinate) (>= arity 2)) :edge
                                 (= role :subordinate) :model-choice
                                 :else nil)]
                  (when proposed
                    [nm {:proposed proposed :role role
                         :fk-arity arity :has-measures? measures?}]))))
        (or reference-signal {})))

(defn apply-transform-for-container-code
  "The per-container APPLY `:code` `:fn`. REUSES `apply-extraction-transform!`
   (Node 3, no fork) — same bounded `:max-windows`, same per-row error counting —
   but FORCES the selector to the CURRENT container's `:name` so the authored
   transform is applied to the container it was grounded on (not the author's
   loosely-emitted selector, which is per-container irrelevant in the loop). When
   no container is supplied (single-container source) it falls back to the author's
   `:selector` — the original single-container behavior, unchanged. Writes the
   per-row draft set + a flat `:concept-count` (the resilience sanity-gate key) +
   the `:extraction-report` (the no-false-green coverage signal)."
  [{:keys [inputs]}]
  (let [{:keys [source transform-source selector container max-windows model-spec
                aggregation-spec sample-rows entity-type-proposal]} inputs
        ;; the container's name wins (the loop is traversing it); fall back to the
        ;; author-emitted selector for the single-container path.
        effective-selector (or (:name container) selector)
        ;; GC-7 — named default window ceiling (caller-overridable for tighter caps).
        max-windows (or max-windows default-max-extract-windows)
        ;; GC-11a — the discovered cross-source linking-key COLUMN NAMES carried
        ;; forward on the model-spec (nil/absent → no-op carry). The apply-step
        ;; DETERMINISTICALLY copies their per-row VALUES into each draft's
        ;; :attributes so the spine recovers them even when a linking key is not the
        ;; entity's own keying field. Domain-agnostic: names come from the runtime
        ;; model-spec, never baked here.
        linking-keys (:linking-keys model-spec)
        ;; MT-7a — the CANONICAL ENTITY-TYPE VOCABULARY (the model-spec's own
        ;; discovered :entity-types, ADR-0001). Non-empty → the binding below is
        ;; ENFORCED (normalized-EXACT, snap-to-canonical-spelling, freelancing
        ;; EXCLUDED + surfaced). Empty → no enforcement HERE (the loud stop for an
        ;; empty vocabulary is the orchestrator's `empty-vocabulary?` hard stop;
        ;; this seam stays behavior-preserving for direct callers/tests).
        vocab (vb/canonical-types model-spec)
        enforce? (boolean (seq vocab))
        ;; MT-7b — LOCAL admission of the AUTHOR's optional vocabulary proposal
        ;; (ADR-0001): deterministic validation against THIS container's REAL
        ;; sample-rows + name-collision snap against the vocabulary. An ADMITTED
        ;; proposal extends the binding vocabulary for THIS container ONLY (a
        ;; local value — no shared mutable state across concurrent ticks; the
        ;; orchestrator reconciles the containers' proposals post-extract). A
        ;; REJECTED proposal leaves the vocabulary untouched, so drafts typed
        ;; with it stay excluded as freelancing (the honest 7a path — #5). Only
        ;; attempted when a vocabulary is being enforced (empty vocabulary is
        ;; the orchestrator's hard stop, not this seam's).
        admission (when enforce?
                    (vb/admit-proposal vocab sample-rows entity-type-proposal))
        effective-vocab (if (= :admitted (:outcome admission))
                          (conj vocab (:proposal admission))
                          vocab)
        ;; MT-3/MT-6 — the DETERMINISTIC routing gate. Coerce the AUTHOR's
        ;; aggregation-spec (tolerating the C1 string form) and fire the AGGREGATING
        ;; apply ONLY when the AUTHOR emitted a valid spec AND the spec's key genuinely
        ;; REPEATS in the SAMPLE (MT-6 sample-driven gate — subsumes the old :long-form
        ;; tag, adds the list-collect case, and DECLINES a near-unique key even with a
        ;; spec). The SAMPLE node already wrote :sample-rows; absent → the gate falls
        ;; back to the :long-form tag (behavior-preserving). Every other outcome keeps
        ;; the per-row apply UNCHANGED (#8).
        spec (cagg/parse-aggregation-spec aggregation-spec)
        ;; MT-7a — resolve the spec's :entity-type against the vocabulary BEFORE the
        ;; gate: resolvable → SNAP to the canonical spelling (the fold mints every
        ;; draft under it); unresolvable → do NOT run an aggregation with a freelanced
        ;; type — treat as no-valid-spec (falls to the per-row branch only when a
        ;; transform-source exists, else the container fails honestly) and SURFACE
        ;; the rejected type in the report (#5 — never silently landed).
        ;; MT-7b — the spec resolves against the EFFECTIVE (locally-extended)
        ;; vocabulary, so a long-form container can aggregate under a type it
        ;; just legitimately proposed.
        resolved-agg-type (when (and enforce? spec)
                            (vb/resolve-entity-type effective-vocab (:entity-type spec)))
        rejected-agg-type (when (and enforce? spec (nil? resolved-agg-type))
                            (:entity-type spec))
        spec (cond
               (not enforce?) spec
               resolved-agg-type (assoc spec :entity-type resolved-agg-type)
               :else nil)
        ;; CONNECT-3e — when the association's :element-entity-type is a known vocab
        ;; type keyed by a SINGLE field, record the element identity under THAT field
        ;; (`:element-key-field`) so a REFERENCE element (e.g. a related occupation)
        ;; canonicalizes + MERGES with the referenced entity instead of orphaning
        ;; under a variant scheme. Resolved against the EFFECTIVE vocab (incl. the
        ;; admitted local proposal, so a just-proposed Occupation resolves). nil →
        ;; the raw element-col (behavior-preserving for non-reference elements).
        spec (if (and spec (seq effective-vocab))
               (if-let [ekf (association-element-key-field effective-vocab spec)]
                 (assoc spec :element-key-field ekf)
                 spec)
               spec)
        aggregate? (cagg/aggregating-apply? container spec sample-rows)
        ;; wide-stats URI-explosion guard — on a :wide-stats container the entity
        ;; URIs must be a FUNCTION OF THE KEY ROLE (subject grain). Stream-count
        ;; the key column's distinct values (inside the EXISTING per-row stream —
        ;; no second pass) so the invariant can be checked after apply.
        wide-stats? (cagg/wide-stats-container? container)
        wide-stats-key (when wide-stats? (cagg/wide-stats-key-col container))
        ;; W2b — the observation grain-conformance guard. When this container
        ;; produces drafts of a declared `:kind observation` type, its COMPOSITE
        ;; grain-tuple (`:uri-keying-fields`) is the correct identity key — it
        ;; SUBSUMES the single-column wide-stats key (precedence: observation wins
        ;; for observation-typed drafts, so the single-key wide-stats guard does
        ;; NOT also run — no double-count). nil for every non-observation container
        ;; (the wide-stats single-key path is untouched). The SET of observation
        ;; type NAMES scopes the URI count to observation drafts.
        observation-grain-tuple (container-observation-grain-tuple
                                 model-spec container sample-rows)
        observation? (boolean (seq observation-grain-tuple))
        obs-type-names (when observation? (vb/observation-types model-spec))
        ;; the distinct-key column streamed inside the per-row apply: the composite
        ;; grain-tuple for an observation container (W2b), else the single
        ;; wide-stats key (nil for every other shape → byte-identical behavior).
        count-distinct-col (if observation? observation-grain-tuple wide-stats-key)
        result (if aggregate?
                 (rlm-discovery/apply-aggregation-transform!
                  {:descriptor source
                   :spec spec
                   :selector effective-selector
                   ;; MT-3 — the aggregating fold is BOUNDED-MEMORY, so it must stream
                   ;; the WHOLE container (the per-row `max-windows` cap bounds heap
                   ;; DRAFT-VOLUME, which doesn't apply here; inheriting it truncates
                   ;; a large long-form → missing keys / wrong top-N — #4/#5). Take the
                   ;; MAX so an explicit higher caller override still wins.
                   :max-windows (max (or max-windows 0) cagg/full-coverage-max-windows)})
                 (rlm-discovery/apply-extraction-transform!
                  {:descriptor source
                   :transform-source transform-source
                   :selector effective-selector
                   :max-windows max-windows
                   :linking-keys linking-keys
                   ;; grain guard — accumulate the distinct KEY during the stream:
                   ;; the COMPOSITE observation grain-tuple (W2b) OR the single
                   ;; wide-stats key (W1), nil for every other shape → behavior
                   ;; byte-identical.
                   :count-distinct-col count-distinct-col}))
        ;; MT-7a — the DETERMINISTIC binding over the produced concept-drafts:
        ;; matching drafts SNAP to the canonical spelling; freelanced drafts are
        ;; EXCLUDED (they would only land as unfixable fragments) + surfaced in
        ;; :freelanced-drafts below. The AGGREGATING path's drafts were minted
        ;; under the SNAPPED spec type, so binding them is a passthrough. If
        ;; binding excludes ALL drafts, the flat :concept-count is 0 → the
        ;; EXISTING EB9 0-draft resilience gate fires the re-ask (no retry loop
        ;; here — #8). Empty vocabulary → passthrough (the orchestrator hard
        ;; stop owns that state).
        ;; MT-7b — binding runs against the EFFECTIVE vocabulary (vocab + the
        ;; admitted local proposal, when any), so proposed-type drafts LAND.
        bound (vb/bind-draft-types effective-vocab (vec (:concept-drafts result)))
        concept-drafts (:drafts bound)
        excluded (:excluded bound)
        ;; the honest freelancing surface — present whenever the vocabulary was
        ;; ENFORCED (count 0 is evidence binding ran clean); absent when there
        ;; was no vocabulary to enforce (never a claimed-but-not-run check).
        freelanced (when enforce?
                     (cond-> {:count (reduce + 0 (map :count excluded))
                              :types (mapv :entity-type excluded)}
                       rejected-agg-type
                       (assoc :rejected-aggregation-type rejected-agg-type)))
        relationship-drafts (vec (:relationship-drafts result))
        ;; wide-stats URI-explosion guard — computed over the BOUND drafts (the
        ;; set that would actually land) whenever the container is :wide-stats
        ;; and the PER-ROW path ran (the aggregating fold mints per-key by
        ;; construction). Present with :exploded? false is evidence the check
        ;; RAN — never a claimed-but-not-run check. The invariant: distinct
        ;; draft URIs <= distinct key values x distinct entity types x slack;
        ;; only established when the container is large enough
        ;; (`wide-stats-guard-min-rows`) and the key column actually resolved
        ;; (`:distinct-key-count` positive). A STRUCTURAL check — no phrase
        ;; matching.
        ;; W2b precedence — the single-key wide-stats guard runs ONLY when the
        ;; container is NOT observation-typed; for observation drafts the composite
        ;; grain-guard (below) SUBSUMES it (the grain-tuple is the richer, correct
        ;; key), so it never double-counts.
        wide-stats-guard
        (when (and wide-stats? (not aggregate?) (not observation?))
          (let [distinct-uris (count (distinct (keep :uri concept-drafts)))
                distinct-keys (or (:distinct-key-count result) 0)
                distinct-types (max 1 (count (distinct (keep :entity-type
                                                            concept-drafts))))
                exploded? (boolean
                           (and (>= (or (:rows-streamed result) 0)
                                    wide-stats-guard-min-rows)
                                (pos? distinct-keys)
                                (> distinct-uris
                                   (* distinct-keys distinct-types
                                      wide-stats-uri-slack))))]
            {:distinct-uris distinct-uris
             :distinct-keys distinct-keys
             :distinct-types distinct-types
             :exploded? exploded?}))
        ;; W2b — the OBSERVATION grain-conformance guard. GENERALIZES the wide-stats
        ;; single-key invariant to the declared COMPOSITE grain-tuple: distinct
        ;; author OBSERVATION URIs <= distinct declared grain-TUPLES x distinct-types
        ;; x slack. Runs PRE-canonicalize over the observation drafts that would land
        ;; whenever this container produces observation-typed drafts and the per-row
        ;; path ran. Present with :exploded? false is evidence the check RAN (never a
        ;; claimed-but-not-run check). A STRUCTURAL cardinality invariant — no phrase
        ;; matching. The :grain-equals-row? flag is a MODELING-JUDGMENT ADVISORY
        ;; (distinct tuples ~= rows → the grain doesn't aggregate) — OBSERVABILITY
        ;; ONLY: it false-fires on a clean already-at-grain source, so it NEVER
        ;; affects :extraction-sane (W4 / a human weighs it — neither deterministic
        ;; gate can decide it).
        grain-guard
        (when (and observation? (not aggregate?))
          (let [obs-drafts (filter #(contains? obs-type-names (:entity-type %))
                                   concept-drafts)
                distinct-uris (count (distinct (keep :uri obs-drafts)))
                distinct-grain-tuples (or (:distinct-key-count result) 0)
                distinct-types (max 1 (count (distinct (keep :entity-type
                                                            obs-drafts))))
                rows-streamed (or (:rows-streamed result) 0)
                exploded? (boolean
                           (and (>= rows-streamed wide-stats-guard-min-rows)
                                (pos? distinct-grain-tuples)
                                (> distinct-uris
                                   (* distinct-grain-tuples distinct-types
                                      wide-stats-uri-slack))))
                grain-equals-row? (boolean
                                   (and (pos? rows-streamed)
                                        (>= (/ (double distinct-grain-tuples)
                                               rows-streamed)
                                            0.95)))]
            {:distinct-uris distinct-uris
             :distinct-grain-tuples distinct-grain-tuples
             :distinct-types distinct-types
             :exploded? exploded?
             ;; ADVISORY — observability only, NEVER folded into :extraction-sane.
             :grain-equals-row? grain-equals-row?}))
        ;; the FLAT sanity-gate key: a non-empty draft set that did NOT explode on
        ;; EITHER guard (wide-stats single-key OR observation composite grain).
        ;; For every non-guarded container this is exactly the old
        ;; (pos? concept-count) semantics. The advisory :grain-equals-row? is NOT
        ;; here (advisory != gate — no false-positive re-ask on at-grain sources).
        extraction-sane (boolean (and (pos? (count concept-drafts))
                                      (not (:exploded? wide-stats-guard))
                                      (not (:exploded? grain-guard))))]
    {:concept-drafts concept-drafts
     :relationship-drafts relationship-drafts
     :concept-count (count concept-drafts)
     :extraction-sane extraction-sane
     :extraction-report
     (cond-> {:selector (:selector result)
              :rows-streamed (:rows-streamed result)
              :rows-ok (:rows-ok result)
              :rows-errored (:rows-errored result)
              :windows (:windows result)
              ;; GC-7 — honest truncation signal (the cap bit; more rows remained).
              :max-windows max-windows
              :truncated? (extract-truncated? (:windows result) max-windows)
              :concept-count (count concept-drafts)
              :relationship-count (count relationship-drafts)
              :errors-sample (vec (:errors-sample result))}
       freelanced (assoc :freelanced-drafts freelanced)
       ;; the honest wide-stats guard surface — present WHENEVER the container
       ;; is :wide-stats and the per-row path ran (an :exploded? false entry is
       ;; evidence the check ran).
       wide-stats-guard (assoc :wide-stats-guard wide-stats-guard)
       ;; W2b — the honest OBSERVATION grain-guard surface — present WHENEVER this
       ;; container produced observation-typed drafts and the per-row path ran (an
       ;; :exploded? false entry is evidence the check ran). Mirrors the wide-stats
       ;; surface; carries the :grain-equals-row? modeling-judgment advisory.
       grain-guard (assoc :grain-guard grain-guard)
       ;; MT-7b — the admission outcome (admitted / snapped-to-existing /
       ;; rejected+reason), surfaced per container so the orchestrator can
       ;; reconcile admitted proposals + the ledger can carry every outcome
       ;; honestly. Absent when no proposal was made (never a claimed-but-
       ;; not-made proposal).
       admission (assoc :entity-type-proposal admission))}))

;; =============================================================================
;; The delegatable Extract sheet — built on the EB1/EB2/EB3 registry pattern
;; =============================================================================

(defn extract-subbehavior-name
  "Canonical registry name for the Extract subbehavior. Like the EB3 Model sheet
   (and UNLIKE per-source Survey), the Extract node bakes in NO source path — it
   reasons over the MODEL-SPEC + samples the SOURCE at RUNTIME (both `:reads`
   inputs), so a SINGLE Extract sheet serves every source and goal.
   `\"<family>/<behavior>@v<N>\"` — version is part of identity (a new version is
   a new, separately-evolvable sheet; callers pinned to @v1 are never rebuilt out
   from under them)."
  []
  "ontology-extract/extract@v1")

(defn extract-sheet-id-for
  "Look up the deterministic sheet-id for the Extract subbehavior (pure — no
   event-store read). The central tree points its `:delegate` `:target-sheet-id`
   here without rebuilding the subbehavior."
  []
  (dsl/sheet-id-for-name (extract-subbehavior-name)))

(defn extract-per-container-name
  "Canonical registry name for the PER-CONTAINER Extract unit (MC-5). The public
   `@v1` Extract sheet is a thin orchestrator that drives THIS unit once per
   container; this unit is the SAMPLE → AUTHOR → APPLY pass (with-resilience) over
   ONE container. Separately versioned so the unit can evolve under its own
   identity. Like the public sheet it bakes in NO source path — it reads the
   source + model-spec + the one container it is pointed at, at runtime."
  []
  "ontology-extract/extract-per-container@v1")

(defn extract-per-container-sheet-id-for
  "Look up the deterministic sheet-id for the per-container Extract unit (pure).
   The orchestrator resolves the name → id and drives a child tick per container."
  []
  (dsl/sheet-id-for-name (extract-per-container-name)))

(defn extract-per-container-def
  "The PER-CONTAINER Extract unit (MC-5) — the SAMPLE → AUTHOR → APPLY pass over
   ONE container, the building block the multi-container orchestrator drives once
   per container. This IS the original single-container Extract body, RE-HOUSED to
   key its SAMPLE + APPLY on a `:container` input (a `list-containers` entry) so a
   many-container source grounds + applies EACH container — not just the largest.

   Body: a `:code` → `:llm` → `:code` sequence:
     1. `:code` sample-rows-for-container — REUSE `mechanical-sample-rows` keyed on
        the container (Node 1, no fork — the DT4-grounding fix).
     2. `:llm`  author                    — re-house DT4 `transform-node-prompt`,
        `:reasoning` FIRST (#13). The SAME author prompt — it grounds in whatever
        sample-rows it is GIVEN, so it serves any container's columns.
     3. `:code` apply-transform-for-container — REUSE `apply-extraction-transform!`
        forced to the container (Node 3, no fork — the V20 apply-step).

   Contract (the per-container unit's `:reads`/`:writes`):
     :reads  [:model-spec :source :container]
     :writes [:concept-drafts :relationship-drafts :extraction-report]

   `resilient?` (EB9, default true here — the orchestrator wants per-container
   gating) wraps the failure-prone AUTHOR→APPLY in a `with-resilience` sub-tree:
   the PRIMARY (author → apply) is gated on a non-empty draft set (the 0-concept
   false-empty); on a gate failure a ROBUST author re-attempts; if BOTH produce an
   empty set, a troubleshoot `:llm` lands a structured `:diagnosis` and THIS
   container's unit returns a CLEAN `:failure` (never a poisoned empty success —
   #4/#5) — which the orchestrator records HONESTLY in the per-container report."
  [{:keys [model key-shape resilient?] :or {resilient? true}}]
  (let [;; default-true must survive an EXPLICIT nil too (an orchestrator
        ;; threading an absent option arrives as `:resilient? nil`, and
        ;; map-destructuring `:or` fires only on ABSENT keys) — otherwise the
        ;; unit silently builds FLAT and the sanity gate never runs.
        resilient? (not (false? resilient?))
        nm (extract-per-container-name)
        mdl (or model "google/gemini-3-flash-preview")
        ;; the AUTHOR → APPLY sub-pipeline (the failure-prone unit — the
        ;; concept-count is only known AFTER apply). `author-prompt` selects the
        ;; primary or the robust (extra-grounding) author body. The APPLY node
        ;; reads `:container` so it forces the per-container selector.
        author-apply
        (fn [path-label author-prompt]
          (dsl/sequence (str "extract-" path-label)
            (dsl/llm (str "extract-" path-label "-author")
              :model mdl
              ;; MT-3 — the AUTHOR prompt carries BOTH the per-row DT4 body AND the
              ;; :long-form aggregation-spec extension; the model reads the container's
              ;; :shape tag and authors whichever fits.
              ;; MT-7a — plus the vocabulary-binding block (static text; the canonical
              ;; vocabulary arrives at RUNTIME as the :model-spec read).
              ;; MT-7b — plus the vocabulary-PROPOSAL block (the one legitimate
              ;; alternative to freelancing when the vocabulary missed a type).
              :instruction (str author-prompt
                                (cagg/aggregation-author-guidance)
                                ;; wide-stats grain discipline — one entity per
                                ;; key value; URIs NEVER carry measure/breakdown
                                ;; values (the preventive half of the guard).
                                (cagg/wide-stats-author-guidance)
                                (vb/vocabulary-binding-guidance)
                                (vb/vocabulary-proposal-guidance))
              ;; MT-3 — the AUTHOR now reads :container so it can see the MT-1 :shape
              ;; tag (the aggregation path is gated on :long-form).
              :reads [:model-spec :sample-rows :container]
              ;; #13 — :reasoning FIRST (chain-of-thought before the transform).
              ;; MT-3 — :aggregation-spec is the OPTIONAL rollup-spec write for a
              ;; :long-form container (the model emits this OR the transform-source).
              ;; MT-7b — :entity-type-proposal is the OPTIONAL explicit new-type
              ;; declaration (rides the author contract exactly like :aggregation-spec).
              :writes [:reasoning :transform-source :selector :aggregation-spec
                       :entity-type-proposal])
            (dsl/code (str "extract-" path-label "-apply")
              :fn "ai.obney.orc.ontology.core.extract-subbehavior/apply-transform-for-container-code"
              ;; GC-9 — :max-windows is the per-container window cap (caller-overridable
              ;; for a bounded reduced-cap build). The APPLY :fn reads it from inputs;
              ;; declared here so the orchestrator's forwarded value binds (absent →
              ;; the :fn's `(or max-windows default-max-extract-windows)` default).
              ;; GC-11a — also read :model-spec so the apply step can carry the
              ;; model-spec's discovered :linking-keys VALUES into :attributes.
              ;; MT-3 — :aggregation-spec routes the APPLY to the aggregating fold for
              ;; a :long-form container (the deterministic gate reads :container too).
              ;; MT-6 — :sample-rows lets the gate run the SAMPLE-DRIVEN key-repeats?
              ;; check (the SAMPLE node wrote it); absent → falls back to the tag.
              ;; MT-7b — :entity-type-proposal feeds the LOCAL admission at the seam.
              :reads [:source :transform-source :selector :container :max-windows
                      :model-spec :aggregation-spec :sample-rows :entity-type-proposal]
              ;; EB9 — declare the FLAT :extraction-sane so the sanity :condition
              ;; can gate the intermediate state (non-empty AND no wide-stats
              ;; URI explosion); :concept-count stays written for observability.
              :writes [:concept-drafts :relationship-drafts
                       :extraction-report :concept-count :extraction-sane])))
        resilient-author-apply
        (res/with-resilience
          {:step "extract"
           :primary (author-apply "primary" (transform-author-prompt key-shape))
           :robust  (author-apply "robust"  (robust-author-prompt key-shape))
           ;; deterministic sanity gate — the flat :extraction-sane boolean the
           ;; APPLY :fn computes: a non-empty draft set (the 0-concept
           ;; false-empty, the old :concept-count > 0 check, SUBSUMED) AND no
           ;; wide-stats URI explosion (row-grain minting on a :wide-stats
           ;; container). NO hardcoded phrase matching — a structural check.
           :gate {:check {:key :extraction-sane :op :equals :value true}}
           :troubleshoot
           {:reads [:model-spec :sample-rows :transform-source
                    :concept-count :extraction-report]
            :model mdl
            :step-label "the per-row extraction transform (author → apply)"
            :expectation (str "a NON-EMPTY, scoped set of concept drafts grounded "
                              "in the source's real keys")}})]
    (dsl/workflow nm
      (dsl/blackboard
       (merge
        {;; :reads — the EB3 model-spec + the source descriptor + the ONE container
         :model-spec model/model-spec-contract-schema
         :source survey/source-descriptor-schema
         :container container-schema
         ;; GC-9 — optional per-container window cap (the orchestrator forwards it;
         ;; absent → the APPLY :fn falls back to default-max-extract-windows).
         :max-windows [:maybe :int]
         ;; internal inter-node keys
         :sample-rows [:vector source-row-schema]
         :reasoning :string
         :transform-source :string
         :selector [:maybe :string]
         ;; MT-3 — the OPTIONAL model-authored rollup spec (a :long-form container's
         ;; aggregating-transform). [:maybe …] so the per-row path (no spec) is
         ;; unchanged; {:closed false} + tolerant leaves for the model-variable shape.
         ;; A C1 string-form arrival is coerced back in the APPLY :fn (parse-aggregation-spec).
         :aggregation-spec [:maybe aggregation-spec-schema]
         ;; MT-7b — the OPTIONAL explicit vocabulary proposal ({:type …
         ;; :uri-keying-fields … :description …}). [:maybe …] so the common
         ;; no-proposal path is unchanged; a C1 string-form arrival is coerced
         ;; back in the APPLY :fn (parse-entity-type-proposal, mirroring
         ;; parse-aggregation-spec).
         :entity-type-proposal [:maybe entity-type-proposal-schema]
         ;; EB9 — the flat intermediate-state count (observability; the gate
         ;; formerly checked it directly).
         :concept-count :int
         ;; the flat sanity-gate boolean the APPLY :fn computes: non-empty draft
         ;; set AND no wide-stats URI explosion. The resilience gate checks THIS
         ;; key (structural — no phrase matching).
         :extraction-sane :boolean
         ;; :writes — the draft set + the coverage report (this container's)
         :concept-drafts concept-drafts-schema
         :relationship-drafts relationship-drafts-schema
         :extraction-report extraction-report-schema}
        (when resilient? (res/resilience-blackboard-keys))))
      (if resilient?
        (dsl/sequence "extract-root"
          ;; Node 1 — SAMPLE this container's real rows (REUSE mechanical-sample-rows).
          (dsl/code "sample-rows"
            :fn "ai.obney.orc.ontology.core.extract-subbehavior/sample-rows-for-container-code"
            :reads [:source :container]
            :writes [:sample-rows])
          ;; Node 2/3 — the RESILIENT AUTHOR → APPLY :fallback (EB9), per container.
          resilient-author-apply)
        ;; the flat three-node body (unchanged contract + names) — per container.
        (dsl/sequence "extract-root"
          (dsl/code "sample-rows"
            :fn "ai.obney.orc.ontology.core.extract-subbehavior/sample-rows-for-container-code"
            :reads [:source :container]
            :writes [:sample-rows])
          (dsl/llm "author"
            :model mdl
            ;; MT-3 — the aggregation-spec extension + the :container read (see the
            ;; resilient path above). MT-7a — plus the vocabulary-binding block.
            ;; MT-7b — plus the vocabulary-proposal block + its optional write.
            :instruction (str (transform-author-prompt key-shape)
                              (cagg/aggregation-author-guidance)
                              ;; wide-stats grain discipline (see resilient path).
                              (cagg/wide-stats-author-guidance)
                              (vb/vocabulary-binding-guidance)
                              (vb/vocabulary-proposal-guidance))
            :reads [:model-spec :sample-rows :container]
            :writes [:reasoning :transform-source :selector :aggregation-spec
                     :entity-type-proposal])
          (dsl/code "apply-transform"
            :fn "ai.obney.orc.ontology.core.extract-subbehavior/apply-transform-for-container-code"
            ;; GC-9 — see the resilient path above: declare :max-windows so the
            ;; forwarded window cap binds (absent → the :fn's default applies).
            ;; GC-11a — :model-spec read for the deterministic linking-key carry.
            ;; MT-3 — :aggregation-spec routes to the aggregating fold for :long-form.
            ;; MT-6 — :sample-rows drives the sample-based key-repeats? gate.
            ;; MT-7b — :entity-type-proposal feeds the LOCAL admission at the seam.
            :reads [:source :transform-source :selector :container :max-windows
                    :model-spec :aggregation-spec :sample-rows :entity-type-proposal]
            :writes [:concept-drafts :relationship-drafts :extraction-report]))))))

;; =============================================================================
;; MC-5 — the multi-container ORCHESTRATOR `:code` `:fn`. The public `@v1` Extract
;; sheet is this ONE `:code` node: it enumerates the source's containers and drives
;; the per-container unit (above) once per container via a CHILD TICK, accumulating
;; the drafts across containers + an HONEST per-container report. Why a `:code`
;; orchestrator and not `:map-each`: a `:map-each` leaf must be a PRIMITIVE
;; (ORC-PRINCIPLES §14) — the per-container unit is irreducibly a SAMPLE→AUTHOR→
;; APPLY composite (the AUTHOR is an `:llm`, SAMPLE/APPLY are `:code`), so it cannot
;; be a single primitive leaf; and a `:delegate` map-each leaf was MEASURED (the
;; MC-5 prototype) to collect EMPTY per-iteration writes — a silent false-green
;; (status :success, 0 drafts). A `:code` orchestrator driving N child ticks keeps
;; each container's pass in its OWN isolated blackboard (its OWN resilience gate,
;; its OWN #13 reasoning — no cross-container trample), accumulates explicitly, and
;; cannot scramble or bleed. A single-container source is just N=1.
;; =============================================================================

;; =============================================================================
;; MC-6 — CROSS-CONTAINER relating. The per-container passes (above) yield concepts
;; from N containers but each per-row transform only emits INTRA-row edges, so the
;; cross-table/cross-sheet edges are missing (relationship-count = 0 across the
;; containers). MC-6 fills them in DETERMINISTICALLY (set logic, NO :llm): for each
;; source-level relation {:from "A.col" :to "B.col" :via "key"} it joins entities
;; from container A against entities from container B that share the same `key`
;; VALUE, emitting one relationship-draft per matched pair. Domain-agnostic (#12):
;; the join column comes from the source's OWN `relations`, never a baked field.
;;
;; KEY-VALUE RECOVERY (the wrinkle): each entity needs its `:via` key VALUE to be
;; matched. We recover it from the concept-draft's `:attributes` — the AUTHOR is
;; prompted to "carry the row's measures as :attributes", so the row's key columns
;; live there. We match the `:via` column name case/type-tolerantly against the
;; draft's attribute keys (a keyword vs string vs differently-cased key still
;; resolves), and compare the VALUES as normalized strings. We deliberately do NOT
;; parse the URI: a composite/prefixed URI ties recovery to a minting convention
;; and to which fields are uri-keying-fields, which is brittle + couples this to a
;; vertical. When a draft carries no attribute for the `:via` key, that entity
;; contributes no edge (honest); when an entire relation materializes zero pairs it
;; is surfaced in :unmaterialized-relations — NEVER a fabricated edge (#4/#5).
;; =============================================================================

(defn source-relations-fn
  "Return a `(container-name -> [{:from :to :via} ...])` fn for the source via the
   uniform container contract's `:relations` op (MC-3), or nil when the source
   exposes no relations op (e.g. a csv single container — no cross-container edges,
   not an error). Reuses `container-contract` (no fork). Domain-agnostic — it reads
   the source's own declared/heuristic relations, names no field."
  [source]
  (let [container-contract (requiring-resolve
                            'ai.obney.orc.orc-service.core.source-tools/container-contract)
        cc (try (container-contract {:type (:type source)
                                     :format (:format source)
                                     :path (:path source)})
                (catch Throwable _ nil))
        relations (when (map? cc) (:relations cc))]
    (when (fn? relations)
      (fn relations-for [container-name]
        (try (vec (relations container-name)) (catch Throwable _ []))))))

(defn- normalize-key-name
  "Normalize a column/attribute key NAME for case/type-tolerant matching: lower-case
   the string form (a keyword's `name`, or the string itself) and strip every
   non-alphanumeric character. So `:MyKey`, `\"my_key\"`, `\"MY-KEY\"` all collapse
   to `\"mykey\"`. Domain-agnostic — purely structural normalization.

   MT-7a — DELEGATES to `vocabulary-binding/normalize-name` (the shared public
   helper), so GC-1 canonical-URI identity and vocabulary-binding enforcement use
   ONE normalization and can never drift apart (no fork — #8)."
  [k]
  (vb/normalize-name k))

(defn- normalize-value
  "Normalize a join VALUE to a canonical comparable string: trim + lower-case its
   string form, dropping a trailing `.0` an int-as-double picks up (so `100` and
   `100.0` join). Returns nil for a nil/blank value (no join key → no edge)."
  [v]
  (when (some? v)
    (let [s (-> (str v) str/trim)]
      (when (seq s)
        (-> s str/lower-case (str/replace #"\.0$" ""))))))

(defn- recover-via-value
  "Recover a concept-draft's `:via` key VALUE from its `:attributes`, matching the
   `:via` column name case/type-tolerantly (see `normalize-key-name`). Returns the
   normalized join value, or nil when the draft carries no attribute for that key
   (the honest-negative signal — that entity simply contributes no edge)."
  [draft via]
  (let [target (normalize-key-name via)
        attrs (:attributes draft)]
    (when (and target (map? attrs))
      (some (fn [[k v]]
              (when (= target (normalize-key-name k))
                (normalize-value v)))
            attrs))))

;; =============================================================================
;; GC-1 — CANONICAL URI minting (the keystone). The per-container AUTHOR writes its
;; OWN free-form `:uri` for each concept-draft, so two containers can mint DIFFERENT
;; URIs for the SAME real entity (one keys `program:010000`, another keys
;; `degree_program/01.00.00`). EB5 reconcile merges by canonical `:uri`, so those
;; never collapse → the graph fragments and the cross-container edges strand.
;;
;; The fix: stop trusting the AUTHOR's free `:uri` for IDENTITY. Each concept-draft
;; carries an explicit `:entity-type` (the model-spec `:type` it is — emitted by the
;; AUTHOR's transform, the step that already decided "this row → a program"). This
;; DETERMINISTIC post-step looks up that type's `:uri-keying-fields` in the
;; model-spec, recovers the field VALUES from the draft's `:attributes` (REUSING the
;; SAME `normalize-key-name` / `normalize-value` MC-6 uses — it deliberately does NOT
;; parse the old URI, which would tie identity to a minting convention), and mints a
;; canonical URI `<normalized-entity-type>/<normalized-key-1>[/<normalized-key-2>…]`
;; in ONE format so the SAME entity is byte-identical across containers. It builds an
;; old→canonical rewrite map from the concept-drafts and applies it to concept-draft
;; `:uri` AND relationship-draft `:source-uri`/`:target-uri` together (no dangling
;; edges). It runs BEFORE MC-6 cross-container relating, so MC-6 joins/edges operate
;; on canonical URIs.
;;
;; HONEST DEGRADE (#4/#5): a draft with NO `:entity-type`, or an `:entity-type` not
;; in the model-spec, or whose keying-field VALUES can't be recovered from
;; `:attributes`, keeps its ORIGINAL `:uri` and is SURFACED in `:degraded` — NEVER
;; given a fabricated canonical URI. Domain-agnostic (#12): the entity-type, the
;; keying fields, and the values all come from the model-spec + the draft at runtime;
;; this names NO domain field.
;; =============================================================================

(defn normalize-model-spec
  "GC-10 Fix A — coerce whatever the `:llm` Model node emitted for the model-spec's
   `:entity-types` into a clean vector of entity-type maps (MIRROR GC-6's
   `normalize-vocabulary` in `synthesize_vocab_subbehavior.clj`). The `:llm`-node
   SIO parse of the `[:vector [:map …]]` `:entity-types` field is INTERMITTENT
   for this model (the same C1-class fragility GC-6 defends): the SAME write may
   arrive as parsed Clojure data OR as an un-parsed EDN STRING. When it arrives as a
   STRING, the downstream `(reduce … (or (:entity-types model-spec) []))` runs over
   the string's CHARACTERS → an empty type-index → 100% of that source's drafts
   degrade. This coercion `edn/read-string`s a string back to a vector (tolerating a
   non-parse → `[]`), keeps only well-formed MAP entries (drops garbage honestly,
   #4/#5), and returns the model-spec with `:entity-types` as a clean vector.
   Behavior-preserving for an already-parsed vector. Pure + total — never throws.

   MT-7a — the coercion itself is DELEGATED to
   `vocabulary-binding/coerce-entity-types` (the shared helper), so the
   vocabulary the binding enforces and the entity-types the pipeline consumes
   are coerced by ONE fn (no fork — #8)."
  [model-spec]
  (assoc model-spec :entity-types (vb/coerce-entity-types (:entity-types model-spec))))

(defn- entity-type-keying-fields
  "Build a `{normalized-type -> [uri-keying-field …]}` index from the model-spec's
   `:entity-types`. The lookup key is the entity-type NAME normalized the SAME way
   `normalize-key-name` normalizes any name (case/separator-tolerant) so a draft's
   `:entity-type` matches the spec's `:type` regardless of casing/spacing. A spec
   entry with no `:type` or an empty `:uri-keying-fields` is dropped (it cannot key
   a canonical URI). Reads the spec TOLERANTLY (the DT3 value-shape tolerance:
   `:uri-keying-fields` may be a vector of strings).

   GC-10 Fix A — `normalize-model-spec` coerces a STRING-form `:entity-types` (the
   intermittent C1 parse failure) back to a vector of maps FIRST, so the reduce
   never iterates a string's characters into an empty index (a 100%-degrade)."
  [model-spec]
  (reduce
   (fn [acc {:keys [type uri-keying-fields]}]
     (let [t (normalize-key-name type)
           fields (vec (remove nil? (or uri-keying-fields [])))]
       (if (and t (seq fields))
         (assoc acc t fields)
         acc)))
   {}
   (:entity-types (normalize-model-spec model-spec))))

(defn- mint-canonical-uri
  "Mint the canonical URI for a concept-draft given its entity-type's
   `:uri-keying-fields`. Recover each field's VALUE from the draft's `:attributes`
   (REUSE `recover-via-value` — the SAME MC-6 attribute recovery + normalization;
   NOT parsing the old URI). The canonical URI is
   `<normalized-entity-type>/<normalized-key-1>[/<normalized-key-2>…]` — a FIXED
   separator (`/`), the spec's field ORDER, and per-value normalization, so the SAME
   entity is byte-identical across containers. Returns nil when ANY keying field's
   value cannot be recovered (an honest degrade — a partial key would mis-merge or
   fabricate); the caller keeps the draft's original URI and surfaces it."
  [normalized-type uri-keying-fields draft]
  (let [values (map (fn [field] (recover-via-value draft field)) uri-keying-fields)]
    (when (every? some? values)
      (str normalized-type "/" (str/join "/" values)))))

;; URI-S1's `single-field-keying-index` is defined further down (it composes the
;; GC-11b spine). `canonicalize-drafts` REUSES it (URI-S2a) to close the
;; no-entity-type escape, so forward-declare it here — no reimplementation of the
;; correspondence.
(declare single-field-keying-index)

(defn- stamp-recoverable-entity-type
  "URI-S2a — CLOSE the no-entity-type escape at the GC-1 chokepoint. A concept-draft
   with NO `:entity-type` takes the `:no-entity-type` branch in `canonicalize-drafts`
   and LANDS with its free-form author `:uri` (the ipeds `inst:<unitid>`
   fragmentation) — the SAME entity another draft lands under its canonical
   `<entity-type>/<value>` scheme. When such a no-type draft carries an attribute
   whose NORMALIZED key IS a SINGLE-FIELD entity keying field, that value already
   identifies the entity, so STAMP that field's `:entity-type` on the DRAFT. The
   existing `:else` branch then mints `<entity-type>/<value>` via `mint-canonical-uri`
   and the two same-entity drafts collapse.

   `keying-field->entity-type` is URI-S1's `single-field-keying-index` (the SAME
   `{normalized-single-field-keying-field -> normalized-entity-type}` correspondence
   the linking-key spine reuses) — this does NOT reimplement it. An AMBIGUOUS field
   (≥2 entity-types) and a COMPOSITE key are ALREADY excluded from that index, so
   this inherits that safety (no fabrication). A draft that already carries an
   `:entity-type` is returned UNCHANGED (this fires ONLY on the no-type escape). A
   no-type draft whose attributes match NO single-field entity key is returned
   UNCHANGED → it stays `:no-entity-type` and degrades honestly. NO model-spec
   mutation — the DRAFT is stamped, never the spec. Purely structural (attribute-key
   ↔ single-field keying-field) — names NO domain field (#12)."
  [keying-field->entity-type draft]
  (if (or (some? (:entity-type draft))
          (not (seq keying-field->entity-type))
          (not (map? (:attributes draft))))
    draft
    (if-let [et (some (fn [[k _]]
                        (get keying-field->entity-type (normalize-key-name k)))
                      (:attributes draft))]
      (assoc draft :entity-type et)
      draft)))

(defn canonicalize-drafts
  "GC-1 — the PURE canonicalizer (model-spec + drafts → rewritten drafts). NO Grain,
   NO LLM — unit-testable in isolation.

   URI-S2a — a concept-draft with NO `:entity-type` that carries a SINGLE-FIELD
   entity keying attribute is STAMPED with that `:entity-type` BEFORE classification
   (`stamp-recoverable-entity-type`, REUSING URI-S1's `single-field-keying-index`),
   so it mints its canonical `<entity-type>/<value>` URI here instead of escaping via
   `:no-entity-type` with its free-form author URI. A no-type draft matching NO
   single-field entity key is left as-is → it still degrades honestly.

   For each concept-draft: look up its `:entity-type`'s `:uri-keying-fields` in the
   model-spec, recover those values from `:attributes` (MC-6 helpers — NOT the URI),
   and mint a canonical URI in ONE deterministic format. Build an old→canonical
   rewrite map from the concept-drafts and apply it to concept-draft `:uri` AND
   relationship-draft `:source-uri`/`:target-uri` (so the two same-entity drafts
   collapse AND no edge dangles).

   A draft whose `:entity-type` is ABSENT, or whose keying-field values can't be
   recovered, KEEPS its original `:uri` and is surfaced in `:degraded` (#4/#5 —
   never a fabricated canonical URI). Its URI is therefore NOT in the rewrite map,
   so edges pointing at it stay pointed at its original URI.

   SL-B3 — a draft whose `:entity-type` is UNKNOWN to the spec vocabulary is a
   FREELANCED type (a field VALUE used as a type, or a char-stripped name): its URI
   type-prefix would form its OWN permanent keying-scheme and entrench as
   irreversible fragmentation, so it is EXCLUDED from `:concept-drafts` (never
   landed) while STILL surfaced in `:degraded` with reason `:unknown-entity-type`
   (counted + reasoned — never a silent drop). This enforces, at the ONE chokepoint
   holding both the drafts and the vocabulary, the same contract the transform
   authors are held to (a draft whose entity-type is not in the vocabulary is
   EXCLUDED at apply time).

   Returns:
     {:concept-drafts       [<draft with :uri rewritten where minted> …]
      :relationship-drafts  [<draft with endpoints rewritten via the map> …]
      :uri-rewrite-map      {<old-uri> <canonical-uri> …}   (only the rewrites)
      :degraded             [{:uri <old-uri> :entity-type <as-given> :reason <kw>} …]}"
  [model-spec concept-drafts relationship-drafts]
  (let [type-index (entity-type-keying-fields model-spec)
        ;; URI-S2a — the SINGLE-FIELD entity-key correspondence (REUSE URI-S1's
        ;; `single-field-keying-index`, wrapping the one model-spec in the collection
        ;; it expects). Built ONCE. Used to STAMP a no-entity-type draft that carries
        ;; a single-field entity keying attribute so it mints `<entity-type>/<value>`
        ;; instead of escaping via `:no-entity-type` with its free-form author URI.
        single-field-index (single-field-keying-index [model-spec])
        ;; W2c (ADR-0003) — the set of NORMALIZED entity-type names the model-spec
        ;; declared `:kind observation`. `canonicalize-drafts` is the ONLY step
        ;; that has BOTH the drafts and the model-spec, so it STAMPS each
        ;; observation draft with transient routing markers the union step (which
        ;; sees only drafts) reads to fold non-grain dimensions into multi-valued
        ;; qualifier attributes instead of review-flagged conflicts.
        observation-set (into #{} (map normalize-key-name) (vb/observation-types model-spec))
        ;; Per concept-draft: decide the canonical URI (or an honest-degrade reason).
        decided
        (mapv
         (fn [draft0]
           ;; URI-S2a — stamp a recoverable `:entity-type` on a no-type draft BEFORE
           ;; classification (no-op for a draft that already has one, or that matches
           ;; no single-field entity key). The stamped type is a declared entity-type,
           ;; so the `:else` branch mints its canonical URI.
           (let [draft (stamp-recoverable-entity-type single-field-index draft0)
                 et (:entity-type draft)
                 norm-et (normalize-key-name et)
                 fields (get type-index norm-et)]
             (cond
               (nil? et)
               {:draft draft :canonical nil :reason :no-entity-type}

               (nil? fields)
               {:draft draft :canonical nil :reason :unknown-entity-type}

               :else
               (if-let [canon (mint-canonical-uri norm-et fields draft)]
                 {:draft draft :canonical canon}
                 {:draft draft :canonical nil :reason :unrecoverable-keying-values}))))
         (or concept-drafts []))
        ;; old→canonical rewrite map — only the drafts that successfully minted a
        ;; canonical URI (a degraded draft keeps its original URI, so it is NOT in the
        ;; map; edges to it stay on the original URI — no fabrication, no dangling).
        rewrite-map (reduce (fn [m {:keys [draft canonical]}]
                              (if canonical
                                (assoc m (:uri draft) canonical)
                                m))
                            {}
                            decided)
        rewrite (fn [uri] (get rewrite-map uri uri))
        ;; SL-B3 — EXCLUDE a draft whose `:entity-type` is UNKNOWN to the declared
        ;; vocabulary from landing. Such a type is FREELANCED — a field VALUE used
        ;; as a type, or a char-stripped name (the pseo `Research` → `esearch`
        ;; off-by-one): its URI TYPE-PREFIX would form its OWN permanent identity
        ;; keying-scheme (`dedup-cascade/uri-type-prefix`) and entrench as
        ;; irreversible fragmentation (thousands of one-off type nodes that never
        ;; merge with the real entity). This ENFORCES the extraction contract the
        ;; transform authors are held to ("a draft whose entity-type is not in the
        ;; vocabulary is EXCLUDED at apply time") at the ONE chokepoint that holds
        ;; BOTH the drafts and the vocabulary — the min-length landing gate can't
        ;; catch it (a stripped name is ≥ 2 chars). It is STILL surfaced in
        ;; `:degraded` below (counted + reasoned — never a silent drop). A
        ;; `:no-entity-type` / `:unrecoverable-keying-values` draft is a REAL concept
        ;; that merely can't mint a canonical URI, so it still lands with its
        ;; original URI (behavior-preserving). Purely structural / vocabulary-
        ;; relational — NO source names, NO banned-word list.
        landing-decided (into [] (remove #(= :unknown-entity-type (:reason %))) decided)
        out-concepts (mapv (fn [{:keys [draft canonical]}]
                             (let [d (if canonical (assoc draft :uri canonical) draft)
                                   norm-et (normalize-key-name (:entity-type draft))
                                   known? (contains? type-index norm-et)
                                   observation? (contains? observation-set norm-et)]
                               (cond-> d
                                 ;; K2 (ADR-0003) — STAMP the DECLARED `:kind` +
                                 ;; canonical `:type` on every KNOWN-type draft (entity
                                 ;; AND observation), derived from the declared
                                 ;; entity-type (NOT a model-spec rewrite). The
                                 ;; cross-kind KEEP-guard + T5 type-blocking read them
                                 ;; off the light concept. A no-entity-type draft is
                                 ;; NOT known? → NOT stamped (`:kind` absent so the
                                 ;; guard does not guess). Additive/optional — legacy
                                 ;; concepts stay valid. `:kind` is a STRING ("entity"
                                 ;; / "observation") matching the model-spec enum.
                                 known? (assoc :kind (if observation? "observation" "entity")
                                               :type norm-et)
                                 ;; W2c — ADDITIVE observation routing markers (routing
                                 ;; metadata, NOT domain attributes; namespaced so
                                 ;; unmistakable). A degraded observation draft is
                                 ;; stamped too — its type is still an observation; the
                                 ;; stamp is read by union regardless of whether a
                                 ;; canonical URI minted. Entity drafts are NOT stamped.
                                 ;; This changes NO URI / collapse / degrade behavior.
                                 observation? (assoc :grain/observation? true
                                                     :grain/fields
                                                     (into #{} (map normalize-key-name)
                                                           (get type-index norm-et))))))
                           landing-decided)
        out-rels (mapv (fn [r]
                         (cond-> r
                           (:source-uri r) (update :source-uri rewrite)
                           (:target-uri r) (update :target-uri rewrite)))
                       (or relationship-drafts []))
        degraded (->> decided
                      (remove :canonical)
                      (mapv (fn [{:keys [draft reason]}]
                              {:uri (:uri draft)
                               :entity-type (:entity-type draft)
                               :reason reason})))]
    {:concept-drafts out-concepts
     :relationship-drafts out-rels
     :uri-rewrite-map rewrite-map
     :degraded degraded}))

;; GC-2 — the per-`:via`-value DISTINCT-ENTITY fan-out cap. After GC-1 every draft's
;; `:uri` is canonical, so `index-by-via-value` collapses the rows-per-entity
;; multiplication to ONE draft per distinct `:uri` BEFORE pairing (case (a) — the
;; dominant OOM driver — disappears). This cap bounds the GENUINE distinct-entity
;; 1:many fan-out (case (b)): if a single `:via` value pairs more than this many
;; DISTINCT (source,target) entities, the excess is DROPPED and surfaced HONESTLY in
;; `:truncated-relations` (never a silent top-N). Measured on the REAL IPEDS
;; completions table (`C2022_A`): distinct entities per join key max ≈ 581, and only
;; 3 of 6042 join values exceed 500 distinct pairs against an institution-level
;; table — so 500 admits real fan-out while blocking the combinatorial blow-up (the
;; naive rows×rows pairing reached 1.5M+ pairs / 2929² per single key). Domain-
;; agnostic — a structural bound on pair count, naming no field.
(def default-max-pairs-per-via 500)

(defn- index-by-via-value
  "Build {normalized-via-value -> [draft ...]} for a container's concept-drafts,
   keying each draft by its recovered `:via` value (drafts with no recoverable
   value are omitted — they cannot join).

   GC-2: each bucket is DEDUPED to ONE draft per DISTINCT canonical `:uri` (the
   first draft seen for a `:uri` wins — they are the SAME entity after GC-1, so the
   choice is immaterial). This collapses the rows-per-entity multiplication BEFORE
   the cross-container pairing, so the loop iterates distinct-entities ×
   distinct-entities, not rows × rows — the dominant MC-6 OOM driver."
  [drafts via]
  (reduce-kv
   (fn [acc v ds]
     (assoc acc v (->> ds
                       (reduce (fn [{:keys [seen out] :as a} d]
                                 (let [u (:uri d)]
                                   (if (contains? seen u)
                                     a
                                     {:seen (conj seen u) :out (conj out d)})))
                               {:seen #{} :out []})
                       :out)))
   {}
   (reduce (fn [acc d]
             (if-let [v (recover-via-value d via)]
               (update acc v (fnil conj []) d)
               acc))
           {} drafts)))

(defn- via-predicate
  "Derive the cross-container edge predicate from the relation's `:via` column —
   domain-agnostic (the via name comes from `relations`, not hardcoded). A stable,
   descriptive label so the within-source join is legible in the graph."
  [via]
  (str "related-via-" via))

(defn cross-container-relationship-drafts
  "DETERMINISTIC cross-container relating (MC-6). Given the per-container results
   (each `{:container <name> :concept-drafts [...]}`) and a `relations-fn`
   (`container-name -> [{:from :to :via} ...]`, or nil for a no-relations source),
   join entities ACROSS containers by the shared `:via` key VALUE and return
     {:relationship-drafts        [{:source-uri :target-uri :predicate} ...]
      :unmaterialized-relations   [{:from :to :via :reason} ...]
      :truncated-relations        [{:from :to :via :value :distinct-pairs :cap
                                     :dropped-pairs :reason} ...]
      :pairs-considered           <int>}.

   For each source relation `{:from \"A.col\" :to \"B.col\" :via \"key\"}`: index
   container A's drafts and container B's drafts by their recovered `:via` value,
   then for every shared value emit one edge per (A-entity × B-entity) pair. A SELF
   pair (same URI both sides — the two containers minted the SAME URI for the same
   key, so EB5 reconcile-MERGES them, no edge needed) is dropped. A relation that
   yields zero pairs (no carryable value on a side) surfaces in
   `:unmaterialized-relations` — NEVER a fabricated edge (#4/#5). The container set
   for `:to` is matched on the table/sheet NAME prefix of `:to` (the relation's own
   target). Deterministic order (sorted by source then target URI) so output is
   stable. NO `:llm` — pure set logic over the drafts the per-container passes
   already produced. Domain-agnostic — the join column is the relation's own
   `:via`, not a baked field.

   GC-2 — BOUNDED. `index-by-via-value` dedupes each bucket to one draft per
   DISTINCT canonical `:uri` (post-GC-1) BEFORE pairing, so the loop iterates
   distinct-entities × distinct-entities, not rows × rows (case (a) — pure
   row-multiplication — collapses; the dominant MC-6 OOM driver disappears). Where a
   single `:via` value still pairs more than `max-pairs-per-via` (default
   `default-max-pairs-per-via`) DISTINCT entities (case (b) — a genuine 1:many
   fan-out), the excess pairs are DROPPED and surfaced in `:truncated-relations`
   with the dropped count + reason — an HONEST cap, never a silent top-N (#4/#5).
   `:pairs-considered` reports the bounded distinct-pair work the loop performed."
  ([per-container-results relations-fn]
   (cross-container-relationship-drafts per-container-results relations-fn
                                        default-max-pairs-per-via))
  ([per-container-results relations-fn max-pairs-per-via]
   (let [;; {container-name -> [concept-draft ...]} for the join's two sides.
         by-container (into {}
                            (map (juxt :container #(vec (:concept-drafts %))))
                            per-container-results)
         container-of (fn [table-or-sheet]
                        ;; the relation's :from/:to carry "<container>.<col>"; the
                        ;; container is the part before the first dot.
                        (first (str/split (str table-or-sheet) #"\." 2)))
         edges (atom [])
         unmat (atom [])
         truncated (atom [])
         ;; GC-2 — HONEST accounting of the DISTINCT-entity pairs the bound let
         ;; through (the iteration is now distinct-entities × distinct-entities, not
         ;; rows × rows — `index-by-via-value` deduped the buckets to one draft per
         ;; canonical :uri). Surfaced so the bound is observable, not implicit.
         pairs-considered (atom 0)
         seen (atom #{})]
     (when (fn? relations-fn)
       (doseq [{a-name :container} per-container-results
               rel (relations-fn a-name)
               :let [{:keys [from to via]} rel
                     a-container (or (container-of from) a-name)
                     b-container (container-of to)
                     a-drafts (get by-container a-container)
                     b-drafts (get by-container b-container)]
               ;; only relate containers that are BOTH in this run's result set
               ;; (a relation pointing at an un-processed container can't join here).
               :when (and (seq a-drafts) (seq b-drafts) (some? via))]
         (let [;; GC-2 — buckets are DEDUPED to distinct canonical :uri before
               ;; pairing (case (a) — row-multiplication — collapsed).
               a-idx (index-by-via-value a-drafts via)
               b-idx (index-by-via-value b-drafts via)
               shared (filter #(contains? b-idx %) (keys a-idx))]
           (if (seq shared)
             (doseq [v shared
                     :let [a-ds (get a-idx v)
                           b-ds (get b-idx v)
                           ;; GC-2 — bound the GENUINE distinct-entity fan-out for
                           ;; THIS :via value. After dedup these are distinct
                           ;; entities; if their pair count exceeds the cap we take
                           ;; the cap and surface the dropped count HONESTLY (#4/#5)
                           ;; — never a silent top-N. Deterministic order (sorted by
                           ;; :uri) so the kept pairs are stable.
                           a-sorted (sort-by :uri a-ds)
                           b-sorted (sort-by :uri b-ds)
                           full-pairs (* (count a-sorted) (count b-sorted))
                           pairs (for [a-d a-sorted b-d b-sorted] [a-d b-d])
                           capped? (> full-pairs max-pairs-per-via)
                           kept (if capped? (take max-pairs-per-via pairs) pairs)]]
               (swap! pairs-considered + (count kept))
               (when capped?
                 (swap! truncated conj
                        {:from from :to to :via via :value v
                         :distinct-pairs full-pairs
                         :cap max-pairs-per-via
                         :dropped-pairs (- full-pairs max-pairs-per-via)
                         :reason (str "distinct-entity fan-out " full-pairs
                                      " for this join value exceeds the per-value cap "
                                      max-pairs-per-via
                                      "; the excess pairs are dropped (an entity-merge"
                                      " hint is preferable to N×M weak edges)")}))
               (doseq [[a-d b-d] kept
                       :let [su (:uri a-d) tu (:uri b-d)
                             ;; de-dup symmetric/duplicate edges by an UNDIRECTED
                             ;; pair + via (relations are emitted both A->B and B->A
                             ;; by the shared-key heuristic). A SORTED pair (not a
                             ;; set) is the undirected key — a set of two equal URIs
                             ;; throws.
                             dkey [(sort [su tu]) via]]
                       ;; drop SELF pairs (same URI → reconcile-merge, no edge) + dups
                       :when (and su tu (not= su tu) (not (contains? @seen dkey)))]
                 (swap! seen conj dkey)
                 (swap! edges conj {:source-uri su :target-uri tu
                                    :predicate (via-predicate via)})))
             ;; honest negative — this relation materialized no pair.
             (swap! unmat conj
                    {:from from :to to :via via
                     :reason (cond
                               (empty? a-idx)
                               "no entity in the source container carried the join key value"
                               (empty? b-idx)
                               "no entity in the target container carried the join key value"
                               :else
                               "the two containers share no join key value")})))))
     {:relationship-drafts (vec (sort-by (juxt :source-uri :target-uri) @edges))
      :unmaterialized-relations @unmat
      :truncated-relations @truncated
      :pairs-considered @pairs-considered})))

;; =============================================================================
;; GC-10 Fix B2 — family↔detail SKOS hierarchy (domain-agnostic, bounded,
;; deterministic — NO LLM). After GC-1 canonicalizes URIs and GC-10 Fix A unifies
;; the type name, two SAME-canonical-type concepts can sit at DIFFERENT grains of
;; the same code system: IPEDS keys a field at the 2-digit family (`fieldofstudy/01`)
;; while the crosswalk keys it at the 6-digit detail (`fieldofstudy/01.0407`). These
;; never merge (different identity values — correctly distinct entities) and never
;; relate — so the program→field(family) chain dead-ends before the
;; field(detail)→occupation edges.
;;
;; This DETERMINISTIC step (mirroring GC-2's bounded `cross-container-relationship-
;; drafts`) detects the STRUCTURAL PREFIX-CONTAINMENT between same-type concept keys
;; at a code-system SEPARATOR boundary and emits a `skos:narrower` edge from the
;; family (shorter prefix) to the detail (longer key). The read-model's
;; `skos:narrower` handling sets family:narrower + detail:broader RECIPROCALLY, so
;; the graph traversal can hop family↔detail. NO baked CIP/SOC — the separator is
;; ANY non-alphanumeric char, the prefix is purely structural (#12). ADJACENT
;; LEVELS ONLY (each child links to its LONGEST-prefix parent, not every ancestor) +
;; a per-prefix fan-out CAP with an HONEST `:truncated-relations` report (#4/#5), so
;; it cannot explode.
;; =============================================================================

(def default-max-hierarchy-children-per-parent
  "GC-10 Fix B2 — cap on the family→detail fan-out for a SINGLE parent. A family
   with more immediate children than this emits the cap and surfaces the dropped
   excess in `:truncated-relations` (an honest bound, never a silent top-N — #4/#5).
   A structural bound on edge count, naming no domain (#12)."
  500)

(defn- uri-scheme-and-tail
  "Split a canonical URI `<scheme>/<tail>` at the FIRST `/` into `[scheme tail]`.
   The scheme is the canonical TYPE (post-GC-1/Fix-A unified); the tail is the
   identity value the hierarchy detection compares. Returns nil when the URI has no
   `/` (no tail to compare). Pure structural string logic — names no domain (#12)."
  [uri]
  (let [u (str uri)
        i (str/index-of u "/")]
    (when i [(subs u 0 i) (subs u (inc i))])))

(defn- prefix-at-separator?
  "True iff `parent-tail` is a STRICT prefix of `child-tail` at a code-system
   SEPARATOR boundary: `child-tail` starts with `parent-tail` AND the very next
   char in `child-tail` is a SEPARATOR (any non-alphanumeric char). So `01` is a
   prefix of `01.0407` (next char `.` is a separator) but `010` is NOT a prefix of
   `0104` (next char `4` is alphanumeric — not a boundary). Purely structural,
   names no domain (#12)."
  [parent-tail child-tail]
  (let [pn (count parent-tail)
        cn (count child-tail)]
    (and (< pn cn)
         (str/starts-with? child-tail parent-tail)
         ;; the char immediately after the shared prefix must be a SEPARATOR
         ;; (non-alphanumeric) — that is the code-system boundary.
         (not (re-matches #"[a-zA-Z0-9]" (subs child-tail pn (inc pn)))))))

(defn hierarchy-relationship-drafts
  "GC-10 Fix B2 — DETERMINISTIC family↔detail hierarchy relating (NO LLM). Given a
   collection of concept-drafts (each with a canonical `:uri` `<type>/<tail>`),
   detect the STRUCTURAL PREFIX-CONTAINMENT between SAME-TYPE concept keys at a
   code-system SEPARATOR boundary and return
     {:relationship-drafts  [{:source-uri :target-uri :predicate \"skos:narrower\"} …]
      :truncated-relations  [{:parent :children-total :cap :dropped-edges :reason} …]
      :pairs-considered      <int>}.

   For each concept (the CHILD), find its PARENT = the same-type concept whose tail
   is the LONGEST strict prefix-at-separator of the child's tail. Emit ONE
   `skos:narrower` edge parent→child (ADJACENT LEVELS ONLY — a child links to its
   immediate parent, never every ancestor, so a 6-digit detail links to its 4-digit
   parent which links to the 2-digit family, a bounded chain not a transitive
   fan-out). The read-model populates parent:narrower + child:broader reciprocally.

   BOUNDED (mirror GC-2): a single parent with more children than
   `max-children-per-parent` (default `default-max-hierarchy-children-per-parent`)
   emits the cap (children sorted by tail for stability) and surfaces the dropped
   excess in `:truncated-relations` with the dropped count — an HONEST cap, never a
   silent top-N (#4/#5). `:pairs-considered` reports the candidate child×same-type
   work the detection performed. Domain-agnostic (#12): scheme + tail + separator
   are purely structural; names NO field/code system. Pure — no Grain, no LLM."
  ([concepts] (hierarchy-relationship-drafts concepts default-max-hierarchy-children-per-parent))
  ([concepts max-children-per-parent]
   (let [;; concepts with a parseable canonical URI, grouped by TYPE (scheme).
         parsed (keep (fn [c]
                        (when-let [[scheme tail] (uri-scheme-and-tail (:uri c))]
                          {:uri (:uri c) :scheme scheme :tail tail}))
                      (or concepts []))
         by-type (group-by :scheme parsed)
         pairs-considered (atom 0)
         ;; PARENT→[children …] for the WHOLE corpus first (so the cap can see the
         ;; full fan-out and report the dropped count honestly).
         parent->children
         (reduce
          (fn [acc [_type members]]
            ;; within a single type, find each child's LONGEST-prefix parent.
            (reduce
             (fn [acc2 child]
               ;; candidate parents: same-type concepts whose tail is a strict
               ;; prefix-at-separator of the child's tail (the child×same-type work).
               (let [candidates (filter (fn [p]
                                          (and (not= (:uri p) (:uri child))
                                               (prefix-at-separator? (:tail p) (:tail child))))
                                        members)
                     _ (swap! pairs-considered + (count members))
                     ;; ADJACENT LEVELS ONLY — the LONGEST-tail candidate is the
                     ;; immediate parent (a child links to its nearest ancestor, not
                     ;; every ancestor — no transitive fan-out).
                     parent (last (sort-by (comp count :tail) candidates))]
                 (if parent
                   (update acc2 (:uri parent) (fnil conj []) (:uri child))
                   acc2)))
             acc
             members))
          {}
          by-type)
         edges (atom [])
         truncated (atom [])]
     (doseq [[parent-uri child-uris] parent->children]
       (let [;; deterministic order so the kept edges under the cap are stable.
             sorted-children (sort child-uris)
             total (count sorted-children)
             capped? (> total max-children-per-parent)
             kept (if capped? (take max-children-per-parent sorted-children) sorted-children)]
         (when capped?
           (swap! truncated conj
                  {:parent parent-uri
                   :children-total total
                   :cap max-children-per-parent
                   :dropped-edges (- total max-children-per-parent)
                   :reason (str "family→detail fan-out " total " for this parent exceeds "
                                "the per-parent cap " max-children-per-parent
                                "; the excess narrower edges are dropped (an honest "
                                "bound, never a silent top-N)")}))
         (doseq [child-uri kept]
           (swap! edges conj {:source-uri parent-uri
                              :target-uri child-uri
                              :predicate "skos:narrower"}))))
     {:relationship-drafts (vec (sort-by (juxt :source-uri :target-uri) @edges))
      :truncated-relations @truncated
      :pairs-considered @pairs-considered})))

;; =============================================================================
;; GC-11b — the deterministic linking-key code-node spine (the cross-source join).
;; NO LLM, mirroring the MC-6 cross-container + GC-10 hierarchy deterministic-
;; relating pattern + the GC-2 bounded cap. GC-11a carries each concept's
;; discovered linking-key VALUES in `:attributes` (present even when NOT the keying
;; field). The discovered linking-key NAMES are aggregated from the per-source
;; model-specs. This step recovers each concept's linking-key value via the SAME
;; GC-1 `recover-via-value` helper (case/type-tolerant, NOT URI parsing), mints ONE
;; canonical CODE NODE per distinct (linking-key, normalized-value), and attaches
;; every carrier to it via a domain-agnostic `identified-by` predicate. Two
;; concepts from DIFFERENT sources that share a linking-key value therefore JOIN
;; through the SAME code node, robust to however the LLM modeled the carriers
;; run-to-run.
;;
;; Domain-agnostic (#12): the linking-key NAMES come from the survey/model-specs at
;; runtime and the predicate is a fixed structural label — the impl names NO domain
;; field/code system. Bounded (#4/#5, mirror GC-2): a code value carried by a huge
;; number of concepts caps the attach fan-out + surfaces the dropped count in
;; `:truncated-relations` — never a silent top-N. Honest absence: a concept with no
;; recoverable value contributes NO code-node + NO edge (never a fabricated edge).
;; =============================================================================

(def default-max-attach-per-code
  "GC-11b — cap on the attach fan-out for a SINGLE code-node. A linking-key value
   carried by more concepts than this attaches the cap and surfaces the dropped
   excess in `:truncated-relations` (an honest bound, never a silent top-N —
   #4/#5). A structural bound on edge count, naming no domain (#12)."
  500)

(def linking-key-predicate
  "GC-11b — the domain-agnostic predicate attaching a concept to the code-node that
   identifies it (a generic identifier/code link, NOT a baked CIP/SOC edge). A
   non-SKOS predicate, so the read-model lands it in `:typed-edges` (keyed by this
   predicate) AND `:related` — both views traversable by the graph."
  "identified-by")

(defn- mint-code-node-uri
  "GC-11b — the stable, idempotent code-node URI for a (linking-key, value):
   `<normalized-linking-key>/<normalized-value>`. The key NAME is normalized the
   SAME way `normalize-key-name` normalizes any name (case/separator-tolerant) and
   the value the SAME way `normalize-value` normalizes any join value — so the SAME
   (key,value) across sources/casings/shapes is byte-identical (the cross-source
   join + idempotence). Returns nil when either side normalizes to nil/blank (no
   fabricated node). Purely structural — names NO domain (#12)."
  [linking-key normalized-value]
  (let [nk (normalize-key-name linking-key)]
    (when (and (seq nk) (seq (str normalized-value)))
      (str nk "/" normalized-value))))

(defn single-field-keying-index
  "URI-S1 — the ENTITY-KEY-AWARE spine correspondence. Build a
   `{normalized-single-field-keying-field -> normalized-entity-type}` map from the
   aggregated per-source `model-specs`. An entity-type contributes its keying field
   to this map ONLY when it has EXACTLY ONE `:uri-keying-field` — that single field
   is the entity's whole identity, so the entity's canonical GC-1 URI is
   `<entity-type>/<value>` and a linking-key carrying that same value names the SAME
   entity. A COMPOSITE (multi-field) key is NOT a single value → it can never be an
   entity's identity via one linking-key, so it is EXCLUDED (invariant: composite
   keys don't collapse). A field claimed by >1 DIFFERENT entity-types is AMBIGUOUS
   (we could not know which entity a value belongs to) → EXCLUDED (honest, no
   fabrication). Field NAMES + entity-type NAMES are normalized via the SAME
   `normalize-key-name` GC-1 mints canonical URIs with, so a linking-key that
   normalizes to a field in this map resolves to the byte-identical entity scheme.

   REUSES `entity-type-keying-fields` (the GC-1 model-spec index). Purely structural
   (single keying-field name ↔ entity-type) — names NO domain field (#12)."
  [model-specs]
  (let [field->types
        (reduce
         (fn [acc ms]
           (reduce-kv
            (fn [a norm-type fields]
              (if (= 1 (count fields))
                (update a (normalize-key-name (first fields)) (fnil conj #{}) norm-type)
                a))
            acc
            (entity-type-keying-fields ms)))
         {}
         (or model-specs []))]
    (into {} (keep (fn [[field types]]
                     (when (= 1 (count types)) [field (first types)]))
                   field->types))))

(defn value-recovery-equivalence-drafts
  "URI-S2b — the reconcile-time VALUE-BASED RECOVERY NET (the safety net BELOW
   S-2a). A `:no-entity-type`-degraded concept (canonicalize-drafts minted no
   canonical URI for it, so it kept its free-form `:uri` and carries NO stamped
   `:type`) may still carry an entity's keying VALUE in `:attributes`. If that
   value, under a KNOWN single-field entity keying field (S-1
   `single-field-keying-index`), names an EXISTING canonical entity URI
   `<entity-type>/<value>` in the graph, the degraded concept IS that entity →
   emit an equivalence into the canonical entity URI.

   PURE — no Grain, no LLM. REUSES `recover-via-value` (case/type-tolerant
   attribute recovery — NOT URI parsing, via `mint-canonical-uri`),
   `mint-canonical-uri` (the GC-1 `<entity-type>/<value>` scheme), and (for
   multi-candidate disambiguation only) the S12/`rlm-discovery/nearest-variant`
   alignment primitive — NO new fuzzy matcher. Deterministic value-identity: the
   merge fires ONLY on a BYTE match to an EXISTING canonical entity URI; a
   non-match SURFACES (no fabrication). K2 — an existing `:kind observation` URI
   is NEVER a merge target.

   `concepts` — the graph's concept set (each {:uri :attributes :type? :kind?}).
   `keying-field->entity-type` — the S-1 index (may be {} → a total no-op).

   Returns {:equivalences [{:source-uri <degraded> :target-uri <entity>} …]
            :surfaced      [{:uri <degraded-uri>} …]}."
  [concepts keying-field->entity-type]
  (let [concepts (vec (or concepts []))
        idx (or keying-field->entity-type {})
        uri->concept (into {} (map (juxt :uri identity)) concepts)
        uri-set (set (keys uri->concept))
        observation? (fn [uri] (= "observation" (:kind (get uri->concept uri))))
        ;; a DEGRADED recovery candidate: a concept with NO stamped canonical
        ;; `:type` (the `:no-entity-type` signal — canonicalize-drafts stamps
        ;; `:type` only on known-type drafts). A stamped entity/observation is
        ;; excluded (it already carries identity).
        degraded (filterv (fn [c] (and (:uri c) (nil? (:type c)))) concepts)]
    (if (or (empty? idx) (empty? degraded))
      {:equivalences [] :surfaced []}
      (let [decided
            (mapv
             (fn [c]
               (let [cands (->> idx
                                (keep (fn [[field etype]]
                                        (let [cand (mint-canonical-uri etype [field] c)]
                                          (when (and cand
                                                     (contains? uri-set cand)
                                                     (not= cand (:uri c))
                                                     (not (observation? cand)))
                                            cand))))
                                (distinct)
                                (vec))
                     target (cond
                              (= 1 (count cands)) (first cands)
                              ;; MULTIPLE distinct entity candidates — reuse the
                              ;; existing alignment primitive to pick the nearest;
                              ;; no clear nearest → surface (no fabrication).
                              (> (count cands) 1)
                              (:near-existing-uri
                               (rlm-discovery/nearest-variant (:uri c) cands))
                              :else nil)]
                 (if target
                   {:equivalence {:source-uri (:uri c) :target-uri target}}
                   {:surfaced {:uri (:uri c)}})))
             degraded)]
        {:equivalences (vec (keep :equivalence decided))
         :surfaced (vec (keep :surfaced decided))}))))

(defn- resolve-code-node-uri
  "URI-S1 — resolve the code-node URI for a (linking-key, value), ENTITY-KEY-AWARE.
   When `(normalize-key-name linking-key)` is a single-field entity keying field in
   `keying-field->entity-type`, the value IS that entity, so REUSE the GC-1
   canonical scheme `<entity-type>/<value>` and flag `:reused-entity? true` (the
   spine will NOT mint a separate junction node for it, and drops the degenerate
   self-edge when a carrier's own URI already IS that entity URI). Otherwise fall
   back to the plain `mint-code-node-uri` `<key>/<value>` (CIP/SOC junctions
   UNCHANGED). Returns `{:uri … :reused-entity? bool :linking-key … :value …}` or
   nil when no URI can be minted."
  [keying-field->entity-type linking-key normalized-value]
  (let [nk (normalize-key-name linking-key)]
    (if-let [entity-type (get keying-field->entity-type nk)]
      (when (and (seq entity-type) (seq (str normalized-value)))
        {:uri (str entity-type "/" normalized-value)
         :reused-entity? true :linking-key linking-key :value normalized-value})
      (when-let [uri (mint-code-node-uri linking-key normalized-value)]
        {:uri uri :reused-entity? false :linking-key linking-key :value normalized-value}))))

(defn linking-key-relationship-drafts
  "GC-11b — DETERMINISTIC cross-source linking-key spine (NO LLM). Given a
   collection of concept-drafts/landed-concepts (each `{:uri … :attributes {…}}`)
   and the aggregated `linking-keys` (a vector of the discovered cross-source
   code/key column NAMES — from the model-specs, NOT baked), return
     {:concept-drafts       [{:uri :label :description :scope :attributes} …]  ; code nodes
      :relationship-drafts  [{:source-uri :target-uri :predicate \"identified-by\"} …]
      :truncated-relations  [{:code :carriers-total :cap :dropped-edges :reason} …]
      :pairs-considered      <int>}.

   For each linking-key NAME and each concept, recover the concept's value for that
   key from its `:attributes` via the SAME GC-1 `recover-via-value`
   (case/type-tolerant; NOT URI parsing). Group by the distinct (linking-key,
   normalized-value): mint ONE canonical code node with the idempotent URI
   `<normalized-linking-key>/<normalized-value>` (same value across sources → the
   SAME node — the cross-source join), and emit one `identified-by` edge per
   carrier (carrier → code node). A concept with NO recoverable value for any key
   contributes NOTHING (no code-node, no edge — honest absence, #4/#5).

   BOUNDED (mirror GC-2): a single code node carried by more than
   `max-attach-per-code` (default `default-max-attach-per-code`) DISTINCT carrier
   URIs attaches the cap (carriers sorted by URI for stability) and surfaces the
   dropped excess in `:truncated-relations` with the dropped count — an HONEST cap,
   never a silent top-N. `:pairs-considered` reports the (concept × linking-key)
   recovery work performed. Deterministic order (sorted) so output is stable. Pure
   — no Grain, no LLM. Domain-agnostic (#12): the key names + predicate are
   runtime/structural; this names NO field."
  ([concepts linking-keys]
   (linking-key-relationship-drafts concepts linking-keys default-max-attach-per-code {}))
  ([concepts linking-keys max-attach-per-code]
   (linking-key-relationship-drafts concepts linking-keys max-attach-per-code {}))
  ([concepts linking-keys max-attach-per-code keying-field->entity-type]
   (let [;; URI-S1 — the ENTITY-KEY-AWARE correspondence (may be {}). A linking-key
         ;; whose normalized name is a single-field entity keying field here REUSES
         ;; the entity's GC-1 canonical URI `<entity-type>/<value>` instead of
         ;; minting a duplicating `<key>/<value>` junction node.
         keying-field->entity-type (or keying-field->entity-type {})
         ;; distinct linking-key NAMES that normalize to a real key (drop blanks/dups).
         keys' (->> (or linking-keys [])
                    (keep (fn [k] (when (seq (str (normalize-key-name k))) k)))
                    (reduce (fn [{:keys [seen out]} k]
                              (let [nk (normalize-key-name k)]
                                (if (contains? seen nk)
                                  {:seen seen :out out}
                                  {:seen (conj seen nk) :out (conj out k)})))
                            {:seen #{} :out []})
                    :out)
         pairs-considered (atom 0)
         ;; code-uri -> {:code-uri :linking-key :value :carriers #{carrier-uri …}}
         ;; first-seen linking-key + value win as the node's label material (they are
         ;; the SAME normalized value, so the choice is immaterial — like GC-2's
         ;; first-draft-per-uri dedup).
         code->info
         (reduce
          (fn [acc concept]
            (let [curi (:uri concept)]
              (reduce
               (fn [acc2 lk]
                 (swap! pairs-considered inc)
                 (if-let [v (recover-via-value concept lk)]
                   ;; URI-S1 — entity-key-aware URI choice (reuse `<entity-type>/<v>`
                   ;; for a single-field entity keying field; plain `<key>/<v>` else).
                   (if-let [{:keys [uri reused-entity?]}
                            (resolve-code-node-uri keying-field->entity-type lk v)]
                     (-> acc2
                         (update-in [uri :carriers] (fnil conj #{}) curi)
                         (update uri
                                 (fn [info]
                                   (merge {:code-uri uri :linking-key lk :value v
                                           :reused-entity? reused-entity?}
                                          info))))
                     acc2)
                   acc2))
               acc
               keys')))
          {}
          (or concepts []))
         ;; only mint a code node + edges when the value actually JOINS ≥2 DISTINCT
         ;; carriers — that is the spine's PURPOSE (a cross-source join). A value
         ;; carried by a single concept joins nothing: it is pure overhead AND, for a
         ;; high-cardinality linking-key (e.g. a per-row id), one code-node per unique
         ;; value EXPLODES the graph (embed/working-set blowup). So a single-carrier
         ;; value mints NO node (honest — it was never a join), bounding the spine to
         ;; the genuine cross-source links.
         infos (->> (vals code->info)
                    (filter #(>= (count (:carriers %)) 2))
                    (sort-by :code-uri))
         ;; URI-S1 — a `:reused-entity?` info reuses an EXISTING entity's GC-1
         ;; canonical URI `<entity-type>/<value>` as the join target; the entity
         ;; node already exists, so we mint NO code node for it (minting would either
         ;; re-create a duplicate junction node or fabricate an entity from a foreign
         ;; key). A NON-entity linking-key still mints its plain code node UNCHANGED.
         code-nodes (->> infos
                         (remove :reused-entity?)
                         (mapv (fn [{:keys [code-uri linking-key value]}]
                                 {:uri code-uri
                                  ;; a legible, domain-agnostic label: the raw value as
                                  ;; the model spelled the key (the create-concept
                                  ;; contract requires a non-nil :label).
                                  :label value
                                  :description (str "Cross-source identifier (" linking-key
                                                    "): " value)
                                  :scope :reference
                                  :attributes {:linking-key (str linking-key) :value value}})))
         edges (atom [])
         truncated (atom [])]
     (doseq [{:keys [code-uri carriers]} infos]
       (let [;; deterministic order so the kept edges under the cap are stable;
             ;; carriers is already a set of DISTINCT carrier URIs.
             ;; URI-S1 — DROP the degenerate self-edge: a carrier whose OWN URI IS the
             ;; code URI (the reused entity carrying its own key) would be identified-by
             ;; itself — meaningless. For a plain code node the code URI matches no
             ;; carrier URI, so this removes nothing (CIP/SOC behavior UNCHANGED).
             sorted-carriers (remove #(= % code-uri) (sort carriers))
             total (count sorted-carriers)
             capped? (> total max-attach-per-code)
             kept (if capped? (take max-attach-per-code sorted-carriers) sorted-carriers)]
         (when capped?
           (swap! truncated conj
                  {:code code-uri
                   :carriers-total total
                   :cap max-attach-per-code
                   :dropped-edges (- total max-attach-per-code)
                   :reason (str "identified-by fan-out " total " for this code value "
                                "exceeds the per-code cap " max-attach-per-code
                                "; the excess attach edges are dropped (an honest "
                                "bound, never a silent top-N)")}))
         (doseq [carrier-uri kept]
           (swap! edges conj {:source-uri carrier-uri
                              :target-uri code-uri
                              :predicate linking-key-predicate}))))
     {:concept-drafts code-nodes
      :relationship-drafts (vec (sort-by (juxt :source-uri :target-uri) @edges))
      :truncated-relations @truncated
      :pairs-considered @pairs-considered})))

(defn orchestrate-extract-containers
  "The MC-5 multi-container orchestrator `:code` `:fn`. REUSES the per-container
   Extract unit (`extract-per-container-def`) — no fork — once per container:
   `list-containers` the source, then per container drive a CHILD TICK of the
   per-container unit (the `:code` node receives the full execution `context`,
   which carries the event-store + registries `runtime/execute` needs), read its
   drafts back off the child tick blackboard (discipline 7 — the projection, not a
   bare return), and ACCUMULATE. Writes the public contract: the union of every
   container's `:concept-drafts` / `:relationship-drafts` (verbatim, never
   truncated — #11) + an HONEST `:extraction-report` aggregating per-container
   coverage (containers seen / streamed / with-drafts, rows, and a per-container
   breakdown surfacing a 0-draft OR cleanly-FAILED container — no false-green, #4).

   `model` (optional, in `inputs`) lets the orchestrator pass the model down to the
   per-container unit; defaults to gemini-3-flash-preview. Domain-agnostic (12): it
   names no field/container — the per-container unit grounds in real keys at
   runtime."
  [{:keys [inputs] :as context}]
  (let [{:keys [source max-containers max-windows
                max-extract-concurrency selected-containers]} inputs
        ;; ER-1/ER-2 — NORMALIZE the model-spec at the EXTRACT boundary, before the
        ;; per-container AUTHOR sees it. The Model→Extract pipeline threads the RAW
        ;; model-spec here; `normalize-model-spec` in `delegate-model-extract!` runs
        ;; POST-extraction (on the pipeline OUTPUT, for the land/axiom/embed consumers),
        ;; so it does NOT protect the AUTHOR. For a source whose C1 `:entity-types`
        ;; arrived as an un-parsed EDN STRING (the intermittent parse fragility —
        ;; observed on crosswalk/O*NET), the AUTHOR would ground in GARBAGE (a string
        ;; iterating to nils) and fall back to GENERIC column keys, which don't match a
        ;; heterogeneous sheet's actual columns (O*NET junction sheets: `Abilities
        ;; Element ID` ≠ generic `Element ID`) → 0 concepts (ER-1). Coercing HERE gives
        ;; the AUTHOR clean entity-types → it keys correctly per sheet → the junction
        ;; sheets extract (measured: 0 → 762/278). Behavior-preserving for an already-
        ;; parsed vector; pure + total.
        model-spec (normalize-model-spec (:model-spec inputs))
        ;; MT-7a — the EMPTY-VOCABULARY HARD STOP (ADR-0001). An empty/unparseable
        ;; :entity-types used to silently proceed against [] — guaranteed 100%
        ;; vocabulary freelancing (every per-container author invents its own type
        ;; names → entity-type fragmentation). Extraction must NOT proceed
        ;; container-by-container against no vocabulary: FAIL LOUDLY here (the tree
        ;; fails; the pipeline surfaces :failed-at-model-extract). The Model
        ;; subbehavior's own empty-entity-types re-ask gate is the recovery path
        ;; UPSTREAM — reaching this throw means that gate's output still carried no
        ;; usable vocabulary (#5 — a loud stop, never a silent degrade).
        _ (when (vb/empty-vocabulary? model-spec)
            (throw (ex-info
                    (str "extract cannot proceed: the model-spec carries NO usable "
                         "entity-type vocabulary (:entity-types is empty or "
                         "unparseable after normalization). Extracting against an "
                         "empty vocabulary guarantees 100% vocabulary freelancing "
                         "(fragmented, never-merging entities), so this is a hard "
                         "stop — re-run the Model step to discover a non-empty "
                         ":entity-types.")
                    {:reason :empty-entity-type-vocabulary
                     :entity-types-raw (:entity-types (:model-spec inputs))})))
        ;; the execution context for child ticks = the orchestrator's context minus
        ;; the node-scoped keys (`runtime/execute` needs the event-store + registries
        ;; + pubsub + cache the executor threaded into this `:code` node's context).
        child-ctx (dissoc context :inputs :execution-context)
        sub-sheet-id (extract-per-container-sheet-id-for)
        all-containers (list-source-containers source)
        ;; BOUND the traversal (MC-0 discipline — every command bounded). A source
        ;; with hundreds of containers would run hundreds of per-container :llm
        ;; authors; the bound caps that at a sane ceiling. The report records BOTH
        ;; the total + the processed count so the truncation is HONEST (no
        ;; false-green) — comprehensive whole-source coverage is the deeper follow-up.
        cap (or max-containers default-max-containers)
        ;; MT-2 — CONSUME the survey-driven relevance selection when present. The
        ;; central seam already ran the structural pre-filter (MT-1 shape classify —
        ;; bridge/reference noise dropped) → LLM relevance rank over the survivors →
        ;; bounded take, so `selected-containers` is the SELECTED, ranked, bounded
        ;; container list (each entry carries the medium-specific addressing +
        ;; MT-1's :shape/:roles tags for MT-3). When ABSENT (nil/empty — the csv
        ;; single-container path, a source with no contract, or a caller that didn't
        ;; select), fall back to today's blind `(take cap …)` (back-compat — every
        ;; existing extract test + the csv N=1 path stays green). The report below
        ;; still counts the SOURCE TOTAL (`all-containers`) vs the processed count,
        ;; so the selection is HONEST (no false-green — #4).
        containers (if (seq selected-containers)
                     (vec selected-containers)
                     (vec (take cap all-containers)))
        ;; GC-13 — the per-container child ticks were MEASURED as 55.6% of build
        ;; wall-clock running SERIALLY (each AUTHOR a ~10 s :llm call → linear in
        ;; container count). Run them with BOUNDED concurrency over the SAME
        ;; `dsl/execute` child-tick mechanism (re-orchestrate, not rewrite — #8).
        ;; Each child tick is ALREADY isolated (own `child-tick-id`, own blackboard,
        ;; own resilience gate + #13 reasoning), so concurrent ticks neither race nor
        ;; bleed; accumulation below (canonicalize / MC-6) is post-hoc and untouched.
        ;; The bound caps simultaneous :llm authors (provider rate limit / memory).
        concurrency (or max-extract-concurrency default-max-extract-concurrency)
        ;; each item is [idx container] so a THROWING child tick's slot (an
        ;; ::error marker, which carries no container) can still be attributed back
        ;; to its container by position (order-preserving) — never dropped (#4/#5).
        raw-results
        (bounded-parallel-map
         concurrency
         (fn [container]
           (let [child-tick-id (random-uuid)
                 r (dsl/execute child-ctx sub-sheet-id
                                ;; GC-9 — FORWARD the window cap into the per-container
                                ;; child tick so the APPLY node's `max-windows` binds to
                                ;; the caller's value (nil → the APPLY :fn default).
                                {"model-spec" model-spec
                                 "source" source
                                 "container" container
                                 "max-windows" max-windows}
                                :timeout-ms 280000
                                :tick-id child-tick-id
                                :parent-tick-id (:tick-id context))
                 ;; discipline 7 — read the per-container drafts back off the CHILD
                 ;; tick blackboard (the projection), not the bare execute return.
                 ;; The projection is metadata-only (storage-amplification design);
                 ;; resolve the child's written values from the value log.
                 bb (dsl/get-tick-blackboard child-ctx child-tick-id)
                 resolved (dsl/value-log-resolve-values
                           (:event-store child-ctx) (:tenant-id child-ctx) child-tick-id bb
                           [:concept-drafts :relationship-drafts :extraction-report :diagnosis])
                 concept-drafts (vec (get resolved :concept-drafts))
                 relationship-drafts (vec (get resolved :relationship-drafts))
                 report (get resolved :extraction-report)]
             {:container (:name container)
              :status (:status r)
              :concept-drafts concept-drafts
              :relationship-drafts relationship-drafts
              :concept-count (count concept-drafts)
              :relationship-count (count relationship-drafts)
              :rows-streamed (:rows-streamed report)
              :rows-errored (:rows-errored report)
              ;; MT-7b — this container's LOCAL proposal-admission outcome (the
              ;; APPLY seam surfaced it on the per-container report); nil when
              ;; the author made no proposal. The reconciliation below reads it.
              :entity-type-proposal (:entity-type-proposal report)
              :diagnosis (get resolved :diagnosis)}))
         containers)
        ;; GC-13 — render any HONEST failure marker into that container's :failure
        ;; result. A child tick that THREW (`::error`) keeps its slot (order-
        ;; preserving), so we recover its container by position and produce the SAME
        ;; per-container result SHAPE the clean path produces (#4/#5 — surfaced as a
        ;; :failure with a :diagnosis derived from the throwable, never dropped /
        ;; misattributed / silently swallowed). N=1 is unaffected.
        results
        (mapv
         (fn [container r]
           (if-let [t (::error r)]
             {:container (:name container)
              :status :failure
              :concept-drafts []
              :relationship-drafts []
              :concept-count 0
              :relationship-count 0
              :rows-streamed nil
              :rows-errored nil
              :diagnosis {:root-cause (str "per-container extract child tick threw: "
                                           (.getMessage ^Throwable t))
                          :exception-type (.getName (class t))
                          :recoverable? false}}
             r))
         containers raw-results)
        ;; MT-7b — POST-EXTRACT proposal reconciliation (ADR-0001, deterministic
        ;; set logic — the concurrent child ticks admitted their proposals
        ;; LOCALLY; this is where they meet). Container-ORDER admitted proposals
        ;; → `reconcile-proposals`: normalized-name variants MERGE (first wins
        ;; the spelling; variants become :aliases + the :alias-map draft snap);
        ;; same-keying-different-names stay BOTH kept + :requires-review (never
        ;; auto-merged — #2/#5). The reconciled admitted set extends the
        ;; model-spec's entity-types LOCALLY (a let-binding — the pipeline's own
        ;; :model-spec is NEVER mutated; downstream axiom/embed consumers do NOT
        ;; see proposals) so `canonicalize-drafts` below mints canonical URIs
        ;; for proposed-type drafts (their keying fields are declared).
        proposal-outcomes (into [] (keep :entity-type-proposal) results)
        admitted-proposals (into []
                                 (comp (filter #(= :admitted (:outcome %)))
                                       (keep :proposal))
                                 proposal-outcomes)
        recon (vb/reconcile-proposals admitted-proposals)
        alias-map (:alias-map recon)
        ;; GUARD: only genuinely NOVEL types extend the spec. The local admission
        ;; already snaps vocab-colliding proposals (so this is unreachable via the
        ;; real seam), but a corrupted per-container report claiming an "admitted"
        ;; proposal that collides with an ORIGINAL vocabulary type must NOT
        ;; override that type's declared :uri-keying-fields in the canonicalize
        ;; index (the type index is last-entry-wins) — GC-1 identity is never
        ;; rewritten by a proposal (#2/#5).
        original-type-names (into #{}
                                  (keep (comp vb/normalize-name :type))
                                  (:entity-types model-spec))
        novel-admitted (into []
                             (remove #(contains? original-type-names
                                                 (vb/normalize-name (:type %))))
                             (:admitted recon))
        canon-model-spec (if (seq novel-admitted)
                           (update model-spec :entity-types
                                   (fnil into []) novel-admitted)
                           model-spec)
        ;; GC-1 — CANONICAL URI minting (the keystone), BEFORE MC-6 cross-container
        ;; relating. Each container's AUTHOR minted its OWN free-form :uri, so two
        ;; containers can mint DIFFERENT URIs for the SAME real entity. The pure
        ;; `canonicalize-drafts` rewrites each container's concept-draft :uri (and its
        ;; intra-row edge endpoints) to a canonical URI derived deterministically from
        ;; (model-spec :entity-type + its :uri-keying-fields VALUES recovered from
        ;; :attributes) in ONE byte-identical format — so the SAME entity collapses
        ;; across containers when EB5 reconcile merges by URI, and MC-6 joins/edges
        ;; operate on canonical URIs. Per-container canonicalization is globally
        ;; consistent because the canonical URI is a pure fn of the entity's identity
        ;; values, not of any cross-container map. A draft whose :entity-type is
        ;; missing/unknown (or whose keying values can't be recovered) keeps its
        ;; original URI and is surfaced in :degraded — never fabricated (#4/#5).
        ;; MT-7b — name-MERGED proposal variants are snapped first: a draft whose
        ;; :entity-type is a merged variant spelling is REWRITTEN to the winning
        ;; spelling via the alias map (deterministic, exact — the local binding
        ;; snapped those drafts to exactly the local proposal's spelling), and
        ;; canonicalize runs against the LOCALLY-extended model-spec.
        canon-per-container
        (mapv (fn [r]
                (let [drafts (if (seq alias-map)
                               (mapv (fn [d]
                                       (if-let [win (get alias-map (:entity-type d))]
                                         (assoc d :entity-type win)
                                         d))
                                     (:concept-drafts r))
                               (:concept-drafts r))
                      c (canonicalize-drafts canon-model-spec
                                             drafts
                                             (:relationship-drafts r))]
                  (assoc r
                         :concept-drafts (:concept-drafts c)
                         :relationship-drafts (:relationship-drafts c)
                         :uri-degraded (:degraded c))))
              results)
        results canon-per-container
        canon-degraded (vec (mapcat :uri-degraded results))
        all-concepts (vec (mapcat :concept-drafts results))
        ;; the per-container INTRA-row edges (each transform only emits these) — now
        ;; with canonical endpoints (GC-1 rewrote them above).
        intra-rels (vec (mapcat :relationship-drafts results))
        ;; MC-6 — the CROSS-CONTAINER edges: join entities across containers by the
        ;; source's OWN relations (the shared :via key VALUE). Deterministic set
        ;; logic, NO :llm. nil relations-fn (csv single container) → no edges.
        ;; Operates on the CANONICALIZED results so cross-container edges point at
        ;; canonical URIs (no dangling against the canonical concept set).
        relations-fn (source-relations-fn source)
        cross (cross-container-relationship-drafts results relations-fn)
        cross-rels (:relationship-drafts cross)
        unmaterialized (:unmaterialized-relations cross)
        ;; GC-2 — the HONEST truncation report: any :via value whose genuine
        ;; distinct-entity fan-out exceeded the per-value cap, with its dropped count
        ;; (never a silent top-N — #4/#5), plus the bounded distinct-pair work done.
        truncated (:truncated-relations cross)
        pairs-considered (:pairs-considered cross)
        ;; union the intra-row edges with the cross-container edges.
        all-rels (vec (concat intra-rels cross-rels))
        ;; MT-7b — the aggregate proposal LEDGER: every outcome accounted for
        ;; (proposed = every container that made one; admitted = the reconciled
        ;; set incl. merge aliases; merged/requires-review from reconciliation;
        ;; rejected/snapped attributed to their container). Present only when
        ;; ≥1 container actually proposed (never a claimed-but-empty ledger —
        ;; the no-proposal run's report is byte-preserving).
        vocabulary-proposals
        (when (seq proposal-outcomes)
          {:proposed (count proposal-outcomes)
           :admitted (:admitted recon)
           :merged (:merged recon)
           :requires-review (:requires-review recon)
           :rejected (into []
                           (keep (fn [r]
                                   (let [p (:entity-type-proposal r)]
                                     (when (= :rejected (:outcome p))
                                       (cond-> {:container (:container r)
                                                :proposed (:proposed p)
                                                :reason (:reason p)}
                                         (:missing-fields p)
                                         (assoc :missing-fields (:missing-fields p)))))))
                           results)
           :snapped-to-existing
           (into []
                 (keep (fn [r]
                         (let [p (:entity-type-proposal r)]
                           (when (= :snapped-to-existing (:outcome p))
                             {:container (:container r)
                              :proposed (:proposed p)
                              :canonical-type (:canonical-type p)}))))
                 results)})]
    {:concept-drafts all-concepts
     :relationship-drafts all-rels
     :extraction-report
     (cond->
      {:containers-total (count all-containers)
      :containers-processed (count results)
      ;; back-compat alias — :containers-seen is the processed count.
      :containers-seen (count results)
      :containers-streamed (count (filter #(pos? (or (:rows-streamed %) 0)) results))
      :containers-with-drafts (count (filter #(pos? (or (:concept-count %) 0)) results))
      :containers-failed (count (filter #(= :failure (:status %)) results))
      :rows-streamed (reduce + 0 (keep :rows-streamed results))
      :concept-count (count all-concepts)
      :relationship-count (count all-rels)
      ;; MC-6 — the cross-container relating summary (HONEST: surfaces the edge
      ;; count derived from relations AND any relation that could not be
      ;; materialized — no fabricated edge, no silent drop).
      :cross-container-relations
      {:edge-count (count cross-rels)
       :unmaterialized-count (count unmaterialized)
       :unmaterialized unmaterialized
       ;; GC-2 — the bounded distinct-pair work + the HONEST truncation entries (a
       ;; high truncated-count is a signal that an entity-merge hint beats N×M weak
       ;; edges, never a silent drop — #4/#5).
       :pairs-considered pairs-considered
       :truncated-count (count truncated)
       :truncated truncated}
      ;; GC-1 — the canonical-URI-minting summary (HONEST: surfaces how many drafts
      ;; could NOT be canonicalized and kept their original URI, with the reason —
      ;; a high degrade count is a signal, never a silent fabrication).
      :canonicalization
      {:concepts-total (count all-concepts)
       :degraded-count (count canon-degraded)
       :degraded canon-degraded}
      ;; the HONEST per-container breakdown — a 0-draft / cleanly-FAILED container
      ;; surfaces here (no false-green): its :concept-count is 0 and/or :status is
      ;; :failure with a :diagnosis the troubleshoot landed.
      ;; MT-7b — each entry also carries its own proposal-admission outcome.
      :per-container (mapv #(select-keys % [:container :status :concept-count
                                            :relationship-count :rows-streamed
                                            :rows-errored :diagnosis
                                            :entity-type-proposal])
                           results)}
       ;; MT-7b — the aggregate proposal ledger (only when ≥1 container proposed).
       vocabulary-proposals (assoc :vocabulary-proposals vocabulary-proposals))}))

(defn extract-subbehavior-def
  "The Extract subbehavior workflow definition (MC-5 — MULTI-container).

   The public `@v1` Extract sheet is a thin ORCHESTRATOR: ONE `:code` node that
   enumerates the source's containers and drives the per-container SAMPLE → AUTHOR
   → APPLY unit (`extract-per-container-def`) once per container, accumulating the
   drafts across containers. So a relational store extracts from EVERY table and a
   workbook directory from EVERY sheet — not just the largest container. A single-
   container source (csv / one-table sql / one workbook) is simply N=1: the SAME
   orchestrator, one child tick. The hard, irreducibly-composite per-container unit
   (the `:llm` AUTHOR with `:code` SAMPLE/APPLY around it) runs in its OWN isolated
   child blackboard — its OWN `with-resilience` gate + its OWN `:reasoning` (#13) —
   so the per-container passes never race / bleed (the ORC-PRINCIPLES §14 hazard a
   `:map-each` composite leaf would hit).

   Contract (the public `:reads`/`:writes`) — UNCHANGED from single-container:
     :reads  [:model-spec :source]
     :writes [:concept-drafts :relationship-drafts :extraction-report]
   `:concept-drafts` / `:relationship-drafts` are the UNION across containers; the
   `:extraction-report` aggregates per-container coverage HONESTLY (a 0-draft or
   cleanly-failed container surfaces — no false-green).

   `key-shape` (optional) flows to the per-container unit's author prompt. `model`
   (optional) flows down to the per-container `:llm` author. `resilient?` (default
   true) gates the per-container unit (NOT the orchestrator — resilience is per
   container, so one bad container fails CLEANLY without poisoning the others).

   IMPORTANT: the per-container unit must be REGISTERED before this sheet runs —
   `register-extract-subbehavior!` registers BOTH (the orchestrator resolves the
   unit by its deterministic name at runtime)."
  [{:keys [model key-shape resilient?]}]
  (let [nm (extract-subbehavior-name)]
    (dsl/workflow nm
      (dsl/blackboard
       {;; public :reads — the EB3 model-spec + the source descriptor
        :model-spec model/model-spec-contract-schema
        :source survey/source-descriptor-schema
        ;; optional bound on how many containers to traverse (default ceiling
        ;; applies when unset). Declared so a caller can pass it in via :reads.
        :max-containers [:maybe :int]
        ;; GC-9 — optional per-container window cap. The orchestrator reads it and
        ;; forwards it into EACH per-container child tick (absent → the APPLY :fn's
        ;; default-max-extract-windows). Caps the in-heap draft volume so a bounded
        ;; reduced-cap build can run without OOM.
        :max-windows [:maybe :int]
        ;; MT-2 — the OPTIONAL survey-driven relevance selection (the SELECTED,
        ;; ranked, bounded container list). When present the orchestrator drives
        ;; EXACTLY these containers; when absent it falls back to `(take cap …)`
        ;; ([:maybe …] so the csv single-container / no-select path is unchanged).
        :selected-containers [:maybe csel/selected-containers-schema]
        ;; public :writes — the draft set (union across containers) + the report
        :concept-drafts concept-drafts-schema
        :relationship-drafts relationship-drafts-schema
        :extraction-report extraction-report-schema})
      (dsl/sequence "extract-root"
        ;; the multi-container orchestrator — list-containers + per-container child
        ;; ticks of the per-container unit + accumulation (REUSE, no fork).
        (dsl/code "orchestrate-containers"
          :fn "ai.obney.orc.ontology.core.extract-subbehavior/orchestrate-extract-containers"
          :reads [:source :model-spec :max-containers :max-windows :selected-containers]
          :writes [:concept-drafts :relationship-drafts :extraction-report])))))

(defn register-extract-subbehavior!
  "REGISTER (build, idempotent) the Extract subbehavior sheets and return the
   PUBLIC `@v1` orchestrator's deterministic sheet-id. Registers BOTH the per-
   container unit (the orchestrator drives it by name at runtime) AND the public
   orchestrator sheet. Re-registering unchanged defs is a no-op (same ids). The
   central evolver tree resolves the public name → id via `extract-sheet-id-for`
   and `:delegate`s to it (unchanged from single-container)."
  [ctx {:keys [model key-shape resilient?]}]
  ;; the per-container unit FIRST (the orchestrator resolves it by name at runtime).
  (dsl/build-workflow! ctx (extract-per-container-def
                            {:model model :key-shape key-shape :resilient? resilient?}))
  ;; the public orchestrator sheet — its id is what the central tree delegates to.
  (dsl/build-workflow! ctx (extract-subbehavior-def
                            {:model model :key-shape key-shape :resilient? resilient?})))
