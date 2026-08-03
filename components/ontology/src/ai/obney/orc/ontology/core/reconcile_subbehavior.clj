(ns ai.obney.orc.ontology.core.reconcile-subbehavior
  "EB5 — the RECONCILE subbehavior as a delegatable ORC sheet.

   The FOURTH real subbehavior on the EB1 registry/delegation pattern (after EB2
   Survey + EB3 Model + EB4 Extract). A subbehavior is a first-class composed ORC
   sheet, built via the DSL + `build-workflow!`, registered under a stable name →
   deterministic sheet-id, and invoked from a central evolver tree via `:delegate`
   (child tick, isolated blackboard, mapped `:reads`/`:writes`).

   ## What Reconcile does (its ONE job)

   Take EB4's per-source DRAFT SET (`:concept-drafts`/`:relationship-drafts`, the
   `compile-discovery-source!` draft shape) + the granted `:ontology-id` (the
   CURRENT-graph scope) and link the new drafts across sources AND against the
   CURRENT graph state, at TWO granularities — ENTITIES and their ATTRIBUTES/
   FEATURES — with CHECK-BEFORE-MINT (probe the existing graph for a match BEFORE
   landing a draft, so identity is evidence-grounded, not label-cosine). It
   re-houses DT7's `reconcile-graph!` (the against-graph-state pass) as its
   entity-reconcile step and ADDS the attribute/feature-granularity logic + the
   check-before-mint probe.

   ## A FOUR-STEP sheet: one `:code` leaf (NOT an `:llm` node) — reconcile is
   DETERMINISTIC

   NOTE: the registered tree is ONE `:code` leaf (`reconcile-subbehavior-def`
   → the dsl/code node named reconcile → `reconcile-code`) whose body runs
   the four steps below in order — not four separate tree nodes.

   Reconcile is largely DETERMINISTIC: the probe is `hybrid-search` (P3 graph BFS
   + embedding + ColBERT via RRF — evidence, not LLM label-cosine), the landing is
   `compile-discovery-source!` (always-on V18), the entity-reconcile is the reused
   `reconcile-graph!` (S03 alignment + S12 dedup cascade + V18 integrity, with
   `:llm-budget` DEFAULT 0 — ambiguities surface as `:requires-review`, never
   silently merged), and the attribute-linker is structural (the SAME jaro-winkler
   structural-similarity primitive S12 uses — no LLM, no hardcoded phrase list).
   So the `:code` leaf's body runs FOUR deterministic steps, NO `:llm` call:

     1. `:code` PROBE  — check-before-mint: for each incoming concept-draft, probe
        the CURRENT graph via `hybrid-search` for an existing match BEFORE it is
        landed. The probe INFORMS the mint/merge decision (evidence-grounded, S13)
        — it is not only a downstream dedup. Native return.
     2. `:code` LAND   — land the drafts via the reused `compile-discovery-source!`
        (NO fork): emits `:ontology/create-concept`/`:ontology/create-relationship`
        commands, with the always-on V18 referential-integrity invariant. Events
        LAND here; the reconcile reads them back from the projection. Native return.
     3. `:code` ENTITY-RECONCILE — the reused DT7 `reconcile-graph!` (NO fork):
        reads the CURRENT graph for `:ontology-id` (NOT empty), links entities
        cross-source (shared-URI collapse + S12 LSH near-match cascade), reuses S03
        + S12 + V18, `:llm-budget` 0 (deterministic; ambiguity-band →
        `:requires-review`). Native return.
     4. `:code` ATTRIBUTE-RECONCILE — DEEPENING 2 (the genuinely-new EB5 logic):
        connect a newly-landed entity's ATTRIBUTES/FEATURES to existing entities'
        attributes/features. Beyond `reconcile-graph!`'s entity-level links — it
        relates concept attributes (the `[:map-of :keyword :any]` carried on each
        concept) across the graph by structural key/value match. Native return.

   The 5th step (assemble the public report) is the APPLY `:code` node's own
   return — the report map combines the probe + entity-reconcile + attribute-
   reconcile signals. It is a `:code`-node output, so it crosses `:delegate` PARSED
   (the C1 `:llm` JSON-string failure mode is node-type-specific to the AI
   executor's schema-coercion path, which a `:code` write does not traverse). The
   blackboard still declares a STRUCTURED schema for the report (the EB2/EB3/EB4
   defense-in-depth).

   ## Re-orchestration, not rewrite (8) + domain-agnostic (12)

   No fork: `compile-discovery-source!` (landing + V18), `reconcile-graph!` (S03 +
   S12 + V18 entity-reconcile), `hybrid-search` (P3 probe), and S12's jaro-winkler
   (the attribute-key structural match) are all REUSED. The only EB5 additions are
   the thin `:code` wrappers (so the reused fns slot into the code-node `:fn`
   calling convention), the check-before-mint orchestration, and the attribute-
   granularity linker — all structural / evidence-grounded, NO vertical knowledge,
   NO hardcoded phrase matching (#7/#12)."
  (:require [ai.obney.orc.orc-service.interface :as dsl]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.discovery-tree :as dt]
            [ai.obney.orc.ontology.core.identity-resolution :as idres]
            [ai.obney.orc.ontology.core.rlm-discovery :as rlm-discovery]
            [ai.obney.orc.ontology.core.deterministic-skeleton :as skeleton]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.core.dedup-cascade :as dedup]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [clojure.set]
            [clojure.string]))

;; =============================================================================
;; The reconcile contract — the public OUTPUT (the reconcile REPORT)
;; =============================================================================

(def reconcile-report-key
  "The Reconcile subbehavior's public OUTPUT contract: a single REPORT map. It
   combines (a) the check-before-mint probe (which drafts matched an existing
   node BEFORE landing), (b) the DT7 entity-reconcile result (shared-URI links,
   near-match merges, `:requires-review` ambiguities, 0-dangling integrity), and
   (c) the attribute/feature-level links the EB5 deepening discovered. It is
   produced by a `:code` node → it crosses `:delegate` PARSED."
  :reconcile-report)

(def reconcile-report-schema
  "STRUCTURED Malli schema for the `:reconcile-report` write. A concrete
   `[:map …]` (NOT a bare `:map`/`:any`) documents the report shape and keeps the
   contract robust across `:delegate` (the EB2/EB3/EB4 defense-in-depth — for a
   `:code` node the natural parse already crosses the seam, but the structured
   schema documents the contract + stays robust if a later AI path routes it).
   `{:closed false}` + `:any` leaf values tolerate the reused fns' rich return
   shapes (the entity-reconcile result, the probe entries, the attribute links)."
  [:map {:closed false}
   [:ontology-id {:optional true} :any]
   ;; W4 — the reconcile OUTCOME: `:success` on a landed pass,
   ;; `:failed-unverified-landing` when the landing gate tripped (nothing landed).
   ;; The delegate seam surfaces it so a failed source does not advance the manifest.
   [:status {:optional true} :any]
   ;; W4 — the count of drafts that reached landing UNVERIFIED (only on the
   ;; gate-failure shape); + the audited override count on an allowed landing.
   [:unverified {:optional true} :any]
   [:unverified-landing-allowed {:optional true} :any]
   [:reason {:optional true} :any]
   [:mint-probe {:optional true} :any]
   [:probe-coverage {:optional true} :any]
   [:entity-reconcile {:optional true} :any]
   [:attribute-reconcile {:optional true} :any]
   [:landed {:optional true} :any]
   [:dangling-edge-count {:optional true} :any]
   [:ambiguities-surfaced {:optional true} :any]])

;; =============================================================================
;; DEEPENING 1 — CHECK-BEFORE-MINT: probe the CURRENT graph for a match BEFORE a
;; draft is landed (REUSE `hybrid-search` — P3 BFS+embedding+ColBERT; no fork)
;; =============================================================================

(def ^:private probe-min-similarity
  "The probe's embedding-signal floor. The probe is a check-before-mint SIGNAL,
   not the mint decision itself (the deterministic S12 cascade still adjudicates
   identity after landing) — so the floor is permissive enough to surface a
   plausible existing match for the model/caller to weigh. Reused default."
  0.3)

(def default-max-probe
  "GC-7 — an OPT-IN ceiling on how many drafts get the FULL P3 `hybrid-search`
   probe (graph BFS + embedding + ColBERT) in one reconcile call. The probe is one
   hybrid-search PER draft.

   W4 — this is NO LONGER the applied DEFAULT. After the embedding-matrix hoist +
   ColBERT probe opt-out, a probe is milliseconds, so the DEFAULT is now unbounded
   probe-to-completion (the probe is a GATE: any draft that reaches landing
   unprobed is UNVERIFIED and fails the source loudly — see `reconcile-drafts!`).
   This named value stays available as a bound a CALLER can opt into via
   `:max-probe`; when the caller passes neither `:max-probe` nor `:probe-budget-ms`
   the probe runs over ALL non-exact candidates (no count cap, no wall clock).

   Crucially a bound never weakens identity: the strongest check-before-mint signal
   — `:exact-uri?` (the draft's URI already resolves in the REAL pre-existing
   graph, a reconcile-not-duplicate) — is a free set lookup and is computed for
   EVERY draft regardless of the cap; AND the deterministic S12 dedup cascade still
   adjudicates identity AFTER landing for all drafts. Only the pre-mint
   embedding/ColBERT SIGNAL is bounded, and the reduction is reported honestly via
   `:probe-coverage` (`:unprobed` counts the drafts left UNVERIFIED — never a
   silent skip, Discipline 5)."
  2000)

(def default-probe-signals
  "The probe's default `hybrid-search` signal set: `#{:graph :embedding}` —
   :colbert is OPT-IN. Exact MaxSim is O(index) per query by design; inside a
   ~2000-candidate probe loop that is O(probes × index) (live conviction,
   2026-07-22 run 12: 361 s CPU inside maxsim before OOM at 13 g). Duplicate
   detection is served by the exact-URI fast path + embedding + graph;
   late-interaction probe precision is opt-in via an explicit `:signals`."
  #{:graph :embedding})

(def default-probe-budget-ms
  "MS-3 — an OPT-IN WALL-CLOCK budget (ms) for the check-before-mint probe's
   hybrid-search loop: 10 minutes.

   W4 — this is NO LONGER the applied DEFAULT. A probe is milliseconds after the
   matrix hoist + ColBERT opt-out, so the DEFAULT probe runs to completion with NO
   wall clock (a managed clock that aborts honest work is exactly what the user
   rejected; a truly HUNG probe is a JVM-level concern handled by W6's guards, NOT
   a per-probe timeout). This named value stays available as a bound a CALLER can
   opt into via `:probe-budget-ms`. When a bound IS opted into and hit, the
   REMAINING drafts are NOT silently landed exact-uri-only — they are UNVERIFIED
   (`:probe-coverage` reports `{:budget-exceeded? true :unprobed N ...}`) and the
   landing gate FAILS the source loudly (see `reconcile-drafts!`). Identity is
   never weakened: `:exact-uri?` stays computed for every draft."
  600000)

(defn check-before-mint-probe
  "DEEPENING 1 — for each incoming concept-draft, probe the CURRENT graph via the
   reused P3 `hybrid-search` (graph BFS + embedding + ColBERT via RRF) for an
   EXISTING match BEFORE the draft is landed. This is the check-before-mint seam:
   identity is grounded in graph EVIDENCE (an existing node the probe surfaces),
   not in a label-cosine guess.

   The probe runs BEFORE landing (the caller calls it with the still-unlanded
   drafts), so a hit means 'an EXISTING node the graph already holds resembles
   this draft' — the mint becomes a reconcile-into-existing rather than a fresh
   node. The probe is scoped to `:ontology-id` (S02; S03 alignment auto-widening
   on by default) so it sees the current graph + its alignment sections.

   Query by the draft's own CONTENT (`:label` + `:description`) — the model's own
   words — NOT by seeding the graph BFS on the draft's own `:uri`. Seeding on the
   draft's own URI is circular: the BFS activation echoes the seed back, so an
   unlanded draft would falsely 'match itself'. The CONTENT signals (embedding /
   ColBERT / lexical) find genuinely-EXISTING nodes the draft is plausibly the
   same as. The draft's own URI is filtered out of the hit list (an echo is not
   evidence of a pre-existing match). Domain-agnostic (#12): names no domain. No
   hardcoded phrase matching (#7) — the match is the P3 retrieval signal, not a
   string-equality table.

   `:exact-uri?` (the strongest case — the draft's URI ALREADY resolves in the
   graph, so landing it is a projection no-op, reconcile-not-duplicate) is judged
   against the REAL pre-existing graph (`pre-existing-uris`, read by the caller
   BEFORE landing), NOT against the BFS echo. When the caller omits
   `pre-existing-uris`, it is read here.

   Optional `:signals` restricts the P3 signal set passed to `hybrid-search`
   (default = all three: graph BFS + embedding + ColBERT). Production leaves it
   nil for full evidence; a hermetic fast-gate caller passes #{:graph :lexical} to
   stay off the embedding model / ColBERT bridge.

   Returns:
     {:probed <int>                       ; how many drafts were probed
      :hits   <int>                        ; how many surfaced an existing match
      :exact-uri-hits <int>                ; how many drafts already resolve
      :entries [{:uri :label
                 :existing-uri :existing-label :score
                 :match?    <bool>         ; an OTHER existing node was surfaced
                 :exact-uri? <bool>         ; draft URI already in the graph
                 :hybrid-probed? <bool>}]   ; the full P3 search ran (vs skipped)
      :probe-coverage {...}}                 ; GC-7 + MS-3 honest coverage report

   MS-3 (1) — EXACT-URI FAST PATH: a draft whose `:uri` is already in the
   pre-existing graph is a reconcile-into-existing REGARDLESS of what the probe
   would say — the hybrid search adds no decision value, so it is SKIPPED
   entirely for that draft (`:exact-uri? true`, `:hybrid-probed? false`) and
   does NOT consume the `:max-probe` cap. On cross-source runs (e.g. crosswalk
   drafts referencing existing occupation/program URIs minted by earlier
   sources — GC-1 canonical URIs make these collide by design) MOST drafts take
   this path. The split is reported in `:probe-coverage :exact-uri-skipped`.

   MS-3 (2) — BATCHED QUERY EMBEDDINGS: the to-probe drafts' query texts are
   embedded in ONE batched call (`embed-texts-batch`) and each `hybrid-search`
   receives its vector via `:query-embedding`, skipping the slow per-call
   single-item embed. Same vector, computed cheaper — no search-semantics
   change. Skipped when the embedding signal is off; a text that embeds to nil
   falls back to per-call behavior.

   HOISTED EMBEDDING MATRIX — the concept-embedding event log is folded into an
   in-memory matrix (`load-embedding-matrix`) AT MOST ONCE per probe pass and
   passed to every `hybrid-search` via `:embedding-matrix`, so the embedding
   signal scores in-memory rows instead of re-streaming + decoding the ENTIRE
   log per candidate (O(probes x store) — the pre-fix CPU/OOM hot spot). Built
   lazily by the first probe that actually runs (an all-exact-uri or
   budget-exhausted pass never pays the stream), scoped to the same auto-widened
   ontology-ids `hybrid-search` resolves, and discarded with the pass — no
   global cache. Byte-identical probe results.

   W4 — UNBOUNDED BY DEFAULT: when the caller passes NEITHER `:max-probe` NOR
   `:probe-budget-ms`, the probe runs over ALL non-exact candidates to completion
   (no count cap, no wall clock). Probes are milliseconds after the matrix hoist +
   ColBERT opt-out, so the default never aborts honest work. Both bounds remain
   ACCEPTED as OPT-IN (a caller can still bound); when a bound IS opted into and
   hit, the remainder is NOT silently landed exact-uri-only — those drafts are
   UNVERIFIED (`:probe-coverage :unprobed`) and the landing gate in
   `reconcile-drafts!` fails the source loudly.

   MS-3 (3) — OPT-IN WALL-CLOCK BUDGET: `:probe-budget-ms` (nil / absent = no
   wall clock — the W4 default) bounds the probe loop by TIME when a caller opts
   in. Once exceeded, the remaining drafts are left UNPROBED and `:probe-coverage`
   carries `:budget-exceeded? true` + a nonzero `:unprobed` — never a silent stop.

   GC-7 — OPT-IN COUNT CAP: `:max-probe` (nil / absent / `:all` = no cap — the W4
   default) bounds the per-draft `hybrid-search` by COUNT when a caller opts in: at
   most that many drafts get the full P3 search (the FIRST `cap` drafts that are
   NOT exact-uri hits — the cap is spent on genuinely-new drafts). The strongest
   signal — `:exact-uri?` (the draft already resolves in the REAL graph) — is a
   free set lookup and is computed for EVERY draft regardless of any cap or budget,
   so the reconcile-not-duplicate seam is never lost; and the deterministic S12
   cascade still adjudicates identity after landing for all drafts. Drafts beyond
   the cap carry `:hybrid-probed? false` (their embedding/ColBERT signal was not
   run) and the reduction is reported honestly in `:probe-coverage :unprobed` (no
   silent skip — Discipline 5)."
  [ctx {:keys [ontology-id concept-drafts pre-existing-uris signals colbert-index-id
               max-probe probe-budget-ms]
        :as _params}]
  (when-not ontology-id
    (throw (ex-info "check-before-mint-probe requires :ontology-id (the granted scope)"
                    {:ontology-id ontology-id})))
  (let [;; PROBE DEFAULT SIGNALS — :colbert is OPT-IN for probes. Exact MaxSim
        ;; is O(index) PER QUERY by design; inside a ~2000-candidate probe loop
        ;; that is O(probes × index) (live conviction, run 12: 361 s CPU inside
        ;; maxsim before OOM). Duplicate detection is served by the exact-URI
        ;; fast path + the embedding + graph signals; a caller that wants
        ;; late-interaction probes passes :signals explicitly (which also
        ;; preserves the hermetic restricted-set use unchanged).
        signals (or signals default-probe-signals)
        pre-existing (set (or pre-existing-uris
                              (map :uri (rm/get-concepts ctx {:ontology-id ontology-id}))))
        ;; default the ColBERT index to the ontology's registered index so the P3
        ;; ColBERT signal can fire when the bridge is up (the caller may override).
        colbert-index-id (or colbert-index-id
                             (:colbert-index-id
                              (ontology/get-colbert-index-for-ontology ctx ontology-id)))
        drafts (vec (or concept-drafts []))
        ;; GC-7 — the hybrid-search cap. nil / :all disables it (full-probe).
        cap (when (and (number? max-probe) (nat-int? max-probe)) max-probe)
        ;; MS-3 (3) — the wall-clock budget. nil disables it (count-cap only).
        budget-ms (when (number? probe-budget-ms) probe-budget-ms)
        ;; MS-3 (1) — the exact-URI fast path. A draft whose :uri is ALREADY in
        ;; the pre-existing graph is a reconcile-into-existing REGARDLESS of what
        ;; the probe would say — the hybrid search adds no decision value, so it
        ;; is skipped entirely and does NOT consume the cap (the cap is spent on
        ;; genuinely-NEW drafts). On cross-source runs (e.g. crosswalk drafts
        ;; referencing occupation/program URIs minted by earlier sources — GC-1
        ;; canonical URIs make these collide by design) MOST drafts take this
        ;; path, which is the big latency win on incremental/maintain runs.
        ;; The FIRST `cap` NON-exact drafts get the full P3 search; the rest get
        ;; only the free exact-uri? lookup (honest coverage reported below).
        probe-candidate-idxs (into []
                                   (keep-indexed
                                    (fn [i d]
                                      (when-not (contains? pre-existing (:uri d)) i))
                                    drafts))
        to-probe-idxs (vec (if cap (take cap probe-candidate-idxs) probe-candidate-idxs))
        to-probe-idx? (set to-probe-idxs)
        ;; the probe's query text — the draft's own CONTENT (see docstring). One
        ;; helper so the batched embed below and the per-draft :query-text are
        ;; guaranteed to embed the SAME string.
        draft-query-text (fn [{:keys [label description]}]
                           (str (or label "") " " (or description "")))
        ;; MS-3 (2) — ONE batched embed for the to-probe drafts' query texts (the
        ;; ME batched DJL path, ~4.5x over single-item), threaded to each
        ;; hybrid-search via :query-embedding so its per-call single-item embed is
        ;; skipped. Same vector, computed cheaper — NO search-semantics change.
        ;; Only when the embedding signal is actually enabled (a restricted
        ;; :signals set without :embedding — e.g. the hermetic #{:graph :lexical}
        ;; gate — must not touch the embedding model at all). Nil-safe: a text
        ;; that embeds to nil simply gets no :query-embedding (per-call fallback).
        embedding-signal? (or (nil? signals) (contains? signals :embedding))
        query-embeddings (when (and embedding-signal? (seq to-probe-idxs))
                           (zipmap to-probe-idxs
                                   (or (ontology/embed-texts-batch
                                        (mapv #(draft-query-text (nth drafts %)) to-probe-idxs))
                                       [])))
        ;; HOIST — the embedding matrix, built AT MOST ONCE per probe pass (the
        ;; per-probe `hybrid-search` embedding signal used to re-stream +
        ;; Fressian-decode the ENTIRE concept-embedding event log PER candidate —
        ;; O(probes x store); a live run burned 461s CPU inside cosine-similarity
        ;; before OOMing). A `delay` gives it an EXPLICIT LIFETIME: it is forced
        ;; by the FIRST probe that actually runs (so an all-exact-uri or
        ;; budget-exhausted pass never pays the stream), lives only for this
        ;; probe pass, and is never cached process-globally. Scope = the SAME
        ;; auto-widened ontology-ids `hybrid-search` will resolve (S03 default-on
        ;; widening), so the in-memory rows are byte-identical to what each
        ;; probe's streaming path would have visited. Only when the embedding
        ;; signal is enabled — a restricted :signals set (e.g. the hermetic
        ;; #{:graph :lexical} gate) never touches the embedding log.
        embedding-matrix (when (and embedding-signal? (seq to-probe-idxs))
                           (delay (ontology/load-embedding-matrix
                                   ctx (vec (rm/widen-ontology-ids ctx ontology-id)))))
        ;; MS-3 (3) — wall-clock accounting for the probe loop. `budget-exceeded?`
        ;; flips (once, monotonically) the first time a WOULD-BE probe finds the
        ;; budget spent; every later draft degrades to the exact-uri-only
        ;; treatment. The check runs ONLY for genuine probe candidates, so a
        ;; probe with nothing left to search never reports a spurious exceed.
        start-ms (System/currentTimeMillis)
        budget-exceeded? (volatile! false)
        within-budget? (fn []
                         (and (not @budget-exceeded?)
                              (or (nil? budget-ms)
                                  (< (- (System/currentTimeMillis) start-ms) budget-ms)
                                  (do (vreset! budget-exceeded? true) false))))
        entries
        (vec
         (map-indexed
          (fn [idx {:keys [uri label] :as draft}]
            (let [exact? (contains? pre-existing uri)
                  run-hybrid? (boolean (and (not exact?)
                                            (to-probe-idx? idx)
                                            (within-budget?)))
                  hits (when run-hybrid?
                         (let [query-embedding (get query-embeddings idx)
                               res (ontology/hybrid-search
                                    ctx (cond-> {:query-text (draft-query-text draft)
                                                 :ontology-id ontology-id
                                                 :limit 5
                                                 :min-similarity probe-min-similarity}
                                          ;; MS-3 (2) — the precomputed (batched)
                                          ;; query vector; absent/nil → hybrid-search
                                          ;; embeds per-call (today's behavior).
                                          query-embedding (assoc :query-embedding query-embedding)
                                          ;; HOIST — the pass-scoped embedding matrix
                                          ;; (forced here, at most once): the embedding
                                          ;; signal scores the in-memory rows instead of
                                          ;; re-streaming the event log per candidate.
                                          embedding-matrix (assoc :embedding-matrix @embedding-matrix)
                                          ;; `signals` lets the caller restrict the probe's
                                          ;; signal set (default = all three P3 signals). A
                                          ;; hermetic gate can pass #{:graph :lexical} to stay off
                                          ;; the embedding model + ColBERT bridge; production
                                          ;; leaves it nil for full P3 evidence.
                                          signals (assoc :signals signals)
                                          ;; the ColBERT signal needs the per-ontology index id;
                                          ;; supply it so P3's ColBERT late-interaction fires.
                                          colbert-index-id (assoc :colbert-index-id colbert-index-id)))]
                           ;; drop the draft's OWN uri — an echo of itself is not
                           ;; evidence of a pre-existing match.
                           (remove #(= uri (:uri %)) (:results res))))
                  best (first hits)]
              {:uri uri
               :label label
               :existing-uri (:uri best)
               :existing-label (:label best)
               :score (:score best)
               :match? (boolean (seq hits))
               :hybrid-probed? run-hybrid?
               ;; the draft's URI already resolves in the REAL pre-existing graph
               :exact-uri? exact?}))
          drafts))
        hybrid-probed (count (filter :hybrid-probed? entries))
        exact-uri-skipped (count (filter :exact-uri? entries))
        ;; W4 — the drafts that reached landing UNVERIFIED: non-exact (the exact-uri
        ;; fast path is a genuine reconcile-into-existing, not "unverified") AND not
        ;; hybrid-probed (a cap/budget bound, or a restricted signal set, left them
        ;; unprobed). 0 on a complete pass. This is the gate signal `reconcile-drafts!`
        ;; reads — an unverified draft is a LOUD source failure, never a silent land.
        unprobed (count (filter #(and (not (:exact-uri? %)) (not (:hybrid-probed? %)))
                                entries))]
    {:probed (count entries)
     :hits (count (filter :match? entries))
     :exact-uri-hits (count (filter :exact-uri? entries))
     :entries entries
     ;; GC-7 + MS-3 — honest coverage report (never a silent skip). The caller
     ;; sees exactly how many drafts got the full P3 signal, how many took the
     ;; exact-uri fast path, and how many were cap-skipped.
     :probe-coverage {:total (count entries)
                      :hybrid-probed hybrid-probed
                      :hybrid-skipped (- (count entries) hybrid-probed)
                      ;; MS-3 (1) — the exact-uri fast-path split (these drafts
                      ;; intentionally skip the probe; they are reconcile-into-
                      ;; existing by definition).
                      :exact-uri-skipped exact-uri-skipped
                      ;; W4 — non-exact drafts left UNVERIFIED (neither exact-resolved
                      ;; nor hybrid-probed). 0 on the unbounded default; > 0 only when
                      ;; an opt-in bound / restricted signal set left work undone.
                      :unprobed unprobed
                      :max-probe cap
                      ;; MS-3 (3) — the wall-clock dimension, reported honestly:
                      ;; when the budget bit, the remaining drafts degraded to
                      ;; the exact-uri-only treatment (never a silent stop).
                      :probe-budget-ms budget-ms
                      :budget-exceeded? @budget-exceeded?
                      ;; full coverage = every draft that NEEDED a probe got one
                      ;; (exact-uri drafts never need it).
                      :full-coverage? (= hybrid-probed
                                         (- (count entries) exact-uri-skipped))}}))

;; =============================================================================
;; DEEPENING 2 — ATTRIBUTE/FEATURE GRANULARITY: connect a NEW entity's attributes
;; to EXISTING entities' attributes (the genuinely-new EB5 logic, beyond
;; reconcile-graph!'s entity-level links)
;; =============================================================================

(def ^:private attr-key-similarity-floor
  "The structural-similarity floor for matching one concept's attribute KEY to
   another concept's attribute key. Reuses the SAME jaro-winkler primitive S12's
   dedup cascade uses for label similarity (no forked similarity notion). A key
   pair at/above this floor is a candidate attribute-level link (e.g. `:region`
   ↔ `:region`, or `:net-cost` ↔ `:netcost`); below it, no link. Deterministic,
   domain-agnostic — names no attribute."
  0.92)

(defn- attr-key-str [k] (if (keyword? k) (name k) (str k)))

(defn attribute-links
  "DEEPENING 2 — the genuinely-new EB5 logic. Connect a NEWLY-landed entity's
   ATTRIBUTES/FEATURES to EXISTING entities' attributes/features.

   `reconcile-graph!` links at the ENTITY level (two nodes are the same thing).
   EB5 adds the ATTRIBUTE level: a new entity carries attributes (the
   `[:map-of :keyword :any]` on each concept — `:region`, `:weight`, `:tier`,
   …); an attribute it carries may already be carried by a DIFFERENT existing
   entity. That is an attribute-level relationship the entity-level pass cannot
   see. This finds those links.

   For each NEW concept (`new-uris`), for each of its attribute key/value pairs,
   scan the EXISTING concepts (those NOT in `new-uris`) for an attribute that
   matches:
     - SAME-VALUE link: the existing entity carries an attribute whose KEY is the
       same (or structurally near, jaro-winkler ≥ floor — the SAME S12 primitive,
       no forked similarity) AND whose VALUE is equal. The strongest signal — two
       entities share a feature value.
     - SHARED-KEY link: the existing entity carries an attribute with a matching
       KEY but a DIFFERENT value (a shared FEATURE dimension, differing value).

   Domain-agnostic (#12): it names no attribute key — it relates whatever
   attributes the drafts carried. Deterministic (#7): structural key match +
   value equality, NO LLM, NO hardcoded phrase list. Self/own-entity pairs are
   excluded (an entity is not linked to itself).

   ## GC-7 — BOUNDED work, IDENTICAL output (scaling fix, behavior-preserving)

   The naive form scanned EVERY new attribute against EVERY existing attribute,
   calling jaro-winkler per pair — `O(new-attrs × existing-attrs)` jaro-winkler
   comparisons. On a comprehensive build (tens of thousands of concepts × several
   attributes) that is billions of comparisons; the comprehensive build never
   finished (root-caused in GC-4).

   The fix is KEY-PAIR MEMOIZATION, NOT a blocking heuristic: the jaro-winkler
   key-similarity is a function of the KEY STRINGS ALONE (`nk-str` vs `key-str`),
   so it is computed ONCE per DISTINCT (new-key-string, existing-key-string) pair
   — at most `distinct-new-keys × distinct-existing-keys`, i.e. schema-width², a
   few hundred, independent of how many CONCEPTS carry those keys. The link set is
   then expanded by pure hash-bucket iteration over the existing attributes grouped
   by key string. Because the FULL key-pair similarity matrix is still evaluated
   (no candidate is pruned by a length/prefix heuristic), the emitted `:links` are
   PROVABLY identical to the naive cross-product, not merely empirically close. The
   reused S12 `jaro-winkler-similarity` + `attr-key-str` are unchanged (no fork).
   `:jw-comparisons` is reported so the bound is observable + guardable.

   Returns:
     {:new-entities-with-attrs <int>
      :links [{:new-uri :new-attr-key :existing-uri :existing-attr-key
               :value :kind (:same-value | :shared-key)}]
      :same-value-link-count <int>
      :shared-key-link-count <int>
      :jw-comparisons <int>}"     ; GC-7 work metric (distinct key-pairs compared)
  [concepts new-uris]
  (let [new-set (set new-uris)
        existing (remove #(contains? new-set (:uri %)) concepts)
        new-concepts (filter #(contains? new-set (:uri %)) concepts)
        ;; index existing attributes for the scan: [{:uri :key :key-str :value}]
        existing-attrs
        (vec (for [c existing
                   [k v] (:attributes c)]
               {:uri (:uri c) :key k :key-str (attr-key-str k) :value v}))
        ;; GC-7 — group existing attributes by their NORMALIZED key string. A key
        ;; string maps to the (possibly many) existing attribute entries carrying
        ;; it; the jaro-winkler near-match is computed against the DISTINCT key
        ;; strings (the bucket keys), never per attribute occurrence.
        existing-by-key (group-by :key-str existing-attrs)
        existing-key-strs (vec (keys existing-by-key))
        ;; GC-7 — memoize, per DISTINCT new key string, the existing key strings
        ;; whose jaro-winkler ≥ floor. This is the ONLY place jaro-winkler runs:
        ;; once per (distinct-new-key × distinct-existing-key) pair. `jw-count`
        ;; tallies the real comparison work (the GC-7 bound metric).
        jw-count (volatile! 0)
        match-cache (volatile! {})
        matching-existing-keys
        (fn [nk-str]
          (if-let [hit (find @match-cache nk-str)]
            (val hit)
            (let [ms (filterv
                      (fn [eks]
                        (vswap! jw-count inc)
                        ;; structural key match — reuse S12's jaro-winkler (no fork)
                        (>= (dedup/jaro-winkler-similarity nk-str eks)
                            attr-key-similarity-floor))
                      existing-key-strs)]
              (vswap! match-cache assoc nk-str ms)
              ms)))
        links
        (vec
         (for [nc new-concepts
               [nk nv] (:attributes nc)
               :let [nk-str (attr-key-str nk)]
               eks (matching-existing-keys nk-str)
               ea (get existing-by-key eks)
               :when (not= (:uri nc) (:uri ea))
               :let [same-value? (= nv (:value ea))]]
           {:new-uri (:uri nc)
            :new-attr-key nk
            :existing-uri (:uri ea)
            :existing-attr-key (:key ea)
            :value (when same-value? nv)
            :kind (if same-value? :same-value :shared-key)}))]
    {:new-entities-with-attrs (count (filter #(seq (:attributes %)) new-concepts))
     :links links
     :same-value-link-count (count (filter #(= :same-value (:kind %)) links))
     :shared-key-link-count (count (filter #(= :shared-key (:kind %)) links))
     :jw-comparisons @jw-count}))

;; =============================================================================
;; RETIRED (SL-B2 cutover) — `reconcile-drafts!` (the LAND-then-reconcile path:
;; PROBE -> GATE -> LAND -> RECONCILE) has been REMOVED. Landing preceded
;; reconcile, so a mid-pass failure stranded physically-landed, un-reconciled
;; concepts (the ADR-0005 hazard). The production accretion node
;; (`reconcile-code`) now runs the WINDOWED + RESUMABLE `resolve-then-commit!`
;; below. `check-before-mint-probe` + `attribute-links` above are RETAINED:
;; `attribute-links` is reused by `resolve-then-commit!`; the probe primitive +
;; its config (`default-max-probe`) remain a documented, directly-tested seam
;; (still consulted by central-evolver MS-2 timeout derivation).
;; =============================================================================

;; =============================================================================
;; SL-B1 (ADR-0005) — RESOLVE-identity-then-COMMIT: the INVERTED accretion path
;; =============================================================================
;;
;; `reconcile-drafts!` (above) is the LAND-then-reconcile path: PROBE → GATE →
;; LAND → RECONCILE. Landing precedes reconcile, so a crash/failure after LAND but
;; before RECONCILE strands physically-landed, un-reconciled concepts.
;;
;; `resolve-then-commit!` inverts it per ADR-0005: each draft's identity is
;; RESOLVED IN MEMORY (blocked against the persisted blocking index + the already-
;; resolved batch drafts) BEFORE any landing event, and only the resolved result
;; commits. The probe + landing gate collapse into the resolver (identity is
;; resolved, not merely probed-as-signal, and the resolution runs before landing
;; so a resolver failure strands NOTHING). Nothing un-reconciled is ever visible.
;;
;; VERDICT-INVARIANCE (the load-bearing acceptance gate): resolve-then-commit!
;; produces BYTE-IDENTICAL final graph state (concepts, relationships,
;; equivalences) to `reconcile-drafts!` on the same drafts + graph. Reuse (no
;; fork): the resolver reuses `dedup/prefilter-verdict` + `run-cascade` +
;; `concept-band-keys` UNCHANGED (the SL-B1 spike proved a draft-vs-landed verdict
;; is byte-identical to the landed-vs-landed verdict); COMMIT reuses
;; `compile-discovery-source!`'s union-fold (exact-URI collapse) + the S08
;; `record-equivalence` command (near-match equivalences) + the V18 integrity pass
;; UNCHANGED. The empirical target: today's land-then-reconcile keeps a near-match
;; (different-URI) merge as its own concept PLUS an S08 equivalence (it does NOT
;; collapse it), while a shared-URI re-mint collapses via the union-fold — so the
;; resolver drives EQUIVALENCES for genuinely-new drafts and COLLAPSE (via land)
;; for exact-URI re-mints, reproducing both.

;; =============================================================================
;; SL-B2 (ADR-0005) — WINDOWED + RESUMABLE resolve-then-commit
;; =============================================================================
;;
;; SL-B1's `resolve-then-commit!` processed a source's WHOLE draft set as ONE
;; window: resolve everything against the seed index (in-memory) → commit
;; everything. SL-B2 windows that into BOUNDED chunks that each RESOLVE-then-
;; COMMIT atomically, and makes the pass RESUMABLE from a durable committed-window
;; watermark. The two load-bearing invariants (unit-tested; live-verified by the
;; orchestrator):
;;
;;  - CHUNK-INVARIANCE: a windowed run produces final graph state BYTE-IDENTICAL
;;    to the un-chunked SL-B1 run over the same drafts + seed graph, at ANY window
;;    size. It holds because (1) the draft batch is resolved in a GLOBAL
;;    deterministic uri-sorted order, so windows are contiguous slices of the SAME
;;    order the un-chunked run threads; (2) after each window commits, the
;;    persisted blocking index folds its `concept-created` events, so the NEXT
;;    window resolves against an index reflecting the prior committed windows —
;;    reproducing the un-chunked run's in-memory `batch-resolved` neighborhood for
;;    a cross-window pair (a window-2 draft merges with a window-1 committed
;;    concept via the updated index, not a duplicate); (3) exact-URI re-mints are
;;    judged against the ORIGINAL seed (not the growing committed set), matching
;;    the un-chunked flag; (4) the committed concept slice carries the FOLDED
;;    `:broader` (edge-sourced broader folded in BEFORE landing), so a later
;;    window's T1 disjointness reads the SAME broader the un-chunked
;;    `batch-resolved` light concept carries.
;;
;;  - CRASH-CONSISTENCY: a failure after window K commits resumes at K+1 — window
;;    K is never double-committed (the watermark skips it) and never half-committed
;;    (the commit ops are idempotent: `compile-discovery-source!`'s union-fold
;;    collapses a re-landed URI, `record-equivalence` is a set no-op, so a crash
;;    BEFORE the watermark re-runs the window harmlessly). The final state is
;;    byte-identical to a no-failure run.
;;
;; RELATIONSHIPS + V18 defer to a TERMINAL commit AFTER all concept windows: a
;; per-window rel land would V18-mint implied endpoints that pollute a later
;; window's resolver view (the un-chunked resolver never sees implied endpoints —
;; it resolves before any land). Deferring keeps each window's land concept-only,
;; so the cross-window index reflects exactly the committed concept drafts. The
;; terminal land sees every concept already present, so it mints the SAME implied
;; endpoints + lands the SAME relationships the un-chunked single land does.
;;
;; NO new managed timeout/ceiling: progress is bounded by the windows + the
;; existing candidate-pair cap (a window's resolution generates at most
;; window-size × its bucket-neighborhood candidate pairs, kept under the reused
;; `dedup/default-max-candidate-pairs`); a failure RESUMES from the watermark
;; rather than retrying from scratch.

(def default-reconcile-window-size
  "SL-B2 — the DEFAULT bound on how many (uri-sorted) concept drafts one
   resolve-then-commit WINDOW resolves + commits atomically. Named + documented +
   runner-overridable via `:window-size`.

   Rationale (the candidate-pair cap is the FLOOR): a window's resolution blocks
   each of its drafts against the persisted index and generates at most
   `window-size × bucket-neighborhood` candidate pairs; the reused dedup cap
   (`dedup/default-max-pairs-per-bucket` = 1000 per bucket,
   `dedup/default-max-candidate-pairs` = 2,000,000 total) already bounds that
   enumeration, so a window MUST stay small enough that its generated pairs do not
   exceed the cap. 2000 drafts/window keeps the generated candidate-pair count
   comfortably under the total cap on any real graph while making each committed
   window a meaningful resumable unit. It is a PROGRESS/RESUME granularity — NOT a
   correctness knob: chunk-invariance holds at ANY size (1 … all)."
  2000)

(defn- reconcile-run-key
  "A deterministic content digest identifying a resolve-then-commit RUN — the
   granted scope (`ontology-id`) + the uri-sorted draft URI vector. A re-entry
   with the SAME drafts derives the SAME key, so its committed-window watermark is
   found and already-committed windows are SKIPPED. A DIFFERENT draft set (e.g. a
   re-extraction) is a DIFFERENT run that starts fresh — the correct behavior."
  [ontology-id ordered-uris]
  (let [content (str ontology-id "|" (clojure.string/join "" ordered-uris))
        md (java.security.MessageDigest/getInstance "SHA-256")
        bytes (.digest md (.getBytes content "UTF-8"))]
    (apply str (map #(format "%02x" %) bytes))))

(defn- mark-window-committed!
  "Emit the durable resume watermark for window `idx` of `run-key` (REUSE the
   `:ontology/reconcile-window-committed` command). Loud on anomaly.

   Slice I — `concept-count` (drafts landed this window) + `equivalence-count`
   (equivalences recorded this window) ride on the watermark so \"how big was
   each window\" is answered FROM THE STORE ALONE. Both nil-safe (the command
   drops absent keys)."
  [ctx ontology-id run-key idx window-count concept-count equivalence-count]
  (let [res (cp/process-command
             (assoc ctx :command
                    {:command/name :ontology/reconcile-window-committed
                     :command/id (random-uuid)
                     :command/timestamp (time/now)
                     :ontology-id ontology-id
                     :run-key run-key
                     :window-index idx
                     :window-count window-count
                     :concept-count concept-count
                     :equivalence-count equivalence-count}))]
    (when (:cognitect.anomalies/category res)
      (throw (ex-info "resolve-then-commit!: window-watermark record anomaly"
                      {:anomaly res :run-key run-key :window-index idx})))))

(defn- emit-window-progress!
  "SL-B5 — emit a LIVE stream progress heartbeat for a committed reconcile
   window so the PW-1 progress watchdog SEES the reconcile's steady progress
   and does not false-cancel it as a stall. The windowed `resolve-then-commit!`
   runs as ONE long-lived `:code` node that records its progress as durable
   `:ontology/reconcile-window-committed` STORE events, NOT stream envelopes —
   so without this heartbeat the watchdog, which watches the EXECUTION-STREAM,
   sees 600s of stream silence and kills a progressing reconcile.

   DEGRADE SILENTLY: emits only when the executor threaded a `:tick-id` onto
   the ctx (the streaming key). No tick-id -> no emit, no throw, byte-identical
   result. `emit-stream!` is itself a no-op when nobody is subscribed. The
   reconcile `:code` node's tick is a `link-child!`-ed descendant of the
   central delegate tick the watchdog subscribes to, so the envelope PROPAGATES
   to the watcher and resets its stall window."
  [ctx window-index window-count]
  (when-let [tick-id (:tick-id ctx)]
    (dsl/emit-stream! tick-id
                      (cond-> {:orc.stream/type :progress
                               :kind :window
                               :index window-index
                               :total window-count}
                        (:sheet-id ctx) (assoc :sheet-id (:sheet-id ctx))
                        (:node-id ctx) (assoc :node-id (:node-id ctx))))))

(defn equivalence-key
  "K3 — the emission-idempotency identity of an equivalence: the SORTED URI pair
   (a `#{source target}` set — order-independent, symmetric, the SAME canonical
   form the `equivalences*` projection keys by) paired with the `kind`. Two
   recordings of the same (source,target,kind) — in either endpoint order — derive
   the SAME key, so a re-derivation is recognised as already-recorded."
  [source-uri target-uri kind]
  [#{source-uri target-uri} kind])

(defn seed-recorded-equivalences
  "K3 — seed the emission-idempotency `recorded?` set ONCE at
   `resolve-then-commit!` start from the equivalences PROJECTION for the alignment
   section. Flattens the per-kind sorted-pair sets (`{kind #{#{a b} ...}}`) into a
   set of `[#{a b} kind]` keys. ONE projection read per RUN — O(1) membership per
   pair thereafter (NOT a per-pair/per-window re-projection, which would reintroduce
   the O(n²) the pseo store paid). A resumed run re-seeds from the projection, so it
   sees the pairs prior committed windows already recorded and never re-emits them."
  [ctx alignment-oid]
  (let [by-kind (get (rmp/project ctx :ontology/equivalences) alignment-oid)]
    (into #{}
          (for [[kind pairs] by-kind
                pair pairs]
            [pair kind]))))

(defn- record-window-equivalences!
  "Record the S08 equivalences a window's resolution adjudged (REUSE
   `record-equivalence`). Each genuinely-new draft the resolver merged records an
   equivalence with the resolver's `:kind` — driven by the resolver's in-memory
   verdicts, NOT a post-land whole-graph re-block.

   K3 — EMISSION-LEVEL IDEMPOTENCY: `recorded?` is a threaded set of
   `[sorted-pair kind]` keys (seeded once from the projection, carried across
   windows). A pair ALREADY in `recorded?` emits NO event (the equivalences
   projection already dedups on READ; K3 removes the duplicate EVENTS a within-run
   re-derivation — e.g. a duplicated draft URI that near-matches the same node once
   per copy — would otherwise emit). A newly-recorded pair is emitted AND added to
   `recorded?`. Returns `{:recorded <updated-set> :emitted <newly-recorded maps>}`;
   `:emitted` (the events actually written this window) drives Slice I's per-window
   `:equivalence-count` so it stays equal to the recorded-event delta.

   Slice I — ROOT-TRACEABLE: each recorded equivalence carries the deciding
   cascade `:deciding-tier` + a STRUCTURED `:evidence` map (`dedup/verdict->
   evidence`) so a forensic explains WHY the merge happened FROM THE STORE ALONE
   (the pseo empty-evidence root cause: this path threaded only `:kind` and NO
   evidence, so `record-equivalence` stored an empty body). `window-drafts` (this
   window's drafts) supply best-effort compared labels."
  [ctx alignment-oid resolution window-drafts recorded?]
  (let [uri->label (into {} (map (juxt :uri :label)) window-drafts)
        merge-equivalences
        (vec (for [dec (:decisions resolution)
                   m (:merges dec)
                   :let [verdict (:verdict m)
                         source-uri (:uri dec)
                         target-uri (:target-uri m)
                         kind (or (:kind verdict) :equivalent-class)
                         ;; the verdict's kind may be nil (non-merge tiers never
                         ;; reach here); ensure the evidence :kind matches what we
                         ;; record so the store is self-consistent.
                         evidence (dedup/verdict->evidence
                                   (assoc verdict :kind kind)
                                   {:source-uri source-uri
                                    :target-uri target-uri
                                    :source-label (get uri->label source-uri)
                                    :target-label (get uri->label target-uri)})]]
               {:source-uri source-uri
                :target-uri target-uri
                :kind kind
                :deciding-tier (:tier verdict)
                :evidence evidence}))]
    (reduce
     (fn [{:keys [recorded emitted] :as acc}
          {:keys [source-uri target-uri kind deciding-tier evidence] :as equiv}]
       (let [k (equivalence-key source-uri target-uri kind)]
         (if (contains? recorded k)
           ;; K3 — already recorded (this run or a prior committed window): the
           ;; projection already holds this sorted pair, so emit NO duplicate event.
           acc
           (let [res (cp/process-command
                      (assoc ctx :command
                             {:command/name :ontology/record-equivalence
                              :command/id (random-uuid)
                              :command/timestamp (time/now)
                              :ontology-id alignment-oid
                              :source-uri source-uri
                              :target-uri target-uri
                              :kind kind
                              :deciding-tier deciding-tier
                              :evidence evidence}))]
             (when (:cognitect.anomalies/category res)
               (throw (ex-info "resolve-then-commit!: equivalence record anomaly"
                               {:anomaly res :source-uri source-uri :target-uri target-uri})))
             {:recorded (conj recorded k)
              :emitted (conj emitted equiv)}))))
     {:recorded recorded? :emitted []}
     merge-equivalences)))

(defn record-recovery-equivalences!
  "URI-S2b — record the VALUE-BASED RECOVERY equivalences (the
   `extract/value-recovery-equivalence-drafts` output) via the EXISTING
   `:ontology/record-equivalence` path — NOT a new merge mechanism. Each pair is a
   `:same-as` (the degraded concept and the canonical entity are the SAME real
   individual). K3 emission-idempotency: seed the recorded set ONCE from the
   equivalences PROJECTION for the alignment section (`seed-recorded-equivalences`
   + `equivalence-key`, the SAME seam `record-window-equivalences!` uses), so
   re-runs record each pair at most once. The `:evidence` is a
   `equivalence-evidence`-schema-aligned STRUCTURED map (known keys only —
   `:deciding-tier`/`:kind`/`:reason`/`:detail`/`:compared`), so the merge is
   root-traceable FROM THE STORE ALONE (never a silent skip — a record anomaly
   throws LOUDLY). Returns {:recorded-count <int> :recorded [{:source-uri
   :target-uri} …]}."
  [ctx ontology-id equivalences]
  (let [alignment-oid (dt/default-alignment-section-id ontology-id)
        seed (seed-recorded-equivalences ctx alignment-oid)]
    (reduce
     (fn [{:keys [recorded recorded-count seen] :as acc}
          {:keys [source-uri target-uri]}]
       (let [k (equivalence-key source-uri target-uri :same-as)]
         (if (or (contains? seen k)
                 (nil? source-uri) (nil? target-uri)
                 (= source-uri target-uri))
           acc
           (let [res (cp/process-command
                      (assoc ctx :command
                             {:command/name :ontology/record-equivalence
                              :command/id (random-uuid)
                              :command/timestamp (time/now)
                              :ontology-id alignment-oid
                              :source-uri source-uri
                              :target-uri target-uri
                              :kind :same-as
                              :deciding-tier :uri-s2b-value-recovery
                              :evidence {:deciding-tier :uri-s2b-value-recovery
                                         :kind :same-as
                                         :reason :value-identity-recovery
                                         :detail (str "value-based recovery: degraded "
                                                      source-uri " byte-matched entity "
                                                      target-uri)
                                         :compared {:source-uri source-uri
                                                    :target-uri target-uri}}}))]
             (when (:cognitect.anomalies/category res)
               (throw (ex-info "record-recovery-equivalences!: record anomaly"
                               {:anomaly res :source-uri source-uri
                                :target-uri target-uri})))
             {:recorded (conj recorded {:source-uri source-uri :target-uri target-uri})
              :recorded-count (inc recorded-count)
              :seen (conj seen k)}))))
     {:recorded [] :recorded-count 0 :seen seed}
     (or equivalences []))))

(defn resolve-then-commit!
  "SL-B2 — the WINDOWED + RESUMABLE resolve-identity-then-commit accretion path
   (ADR-0005). Given the per-source draft set + the granted `:ontology-id`:

   The draft batch is broader-folded (`fold-in-batch-broader` — the SL-B1 T1
   parity fix) and globally uri-SORTED, then partitioned into bounded WINDOWS
   (`:window-size`, default `default-reconcile-window-size`). Each window, in
   order, RESOLVES-then-COMMITS atomically:

     1. RESOLVE (in memory, NO events) — read the persisted blocking index (which
        already reflects the PRIOR committed windows) + the ORIGINAL seed URIs;
        resolve this window's drafts deterministically
        (`identity-resolution/resolve-batch`) against the index + the intra-window
        batch. Each draft merges into an existing concept / an earlier resolved
        draft, or mints new. Because resolution runs BEFORE this window's landing,
        a resolver error fails the source with NOTHING half-landed for the window.
     2. COMMIT the window:
        (a) LAND this window's FOLDED concept slice (REUSE
            `compile-discovery-source!`, concept-only — the union-fold collapses
            exact-URI re-mints; the folded `:broader` keeps a later window's T1
            reading in parity). The committed `concept-created` events fold into
            the blocking index, so the NEXT window sees them.
        (b) EQUIVALENCES from THIS window's resolver merges (REUSE
            `record-equivalence`), NOT a post-land whole-graph re-block.
        (c) WATERMARK — emit the durable committed-window marker. On re-entry the
            `reconcile-watermark` projection folds it so this window is SKIPPED.

   After all concept windows, a TERMINAL commit lands ALL relationships + runs the
   V18 integrity pass ONCE (deferred so no window's land mints implied endpoints
   into a later window's resolver view), then records its own watermark.

   RESUME: on entry the committed-window set for this run (`reconcile-run-key`) is
   read; committed windows (and the terminal commit) are SKIPPED. A failure after
   window K resumes at K+1 — window K is neither double- nor half-committed (the
   commit ops are idempotent + the watermark gates re-entry).

   Required: `:ontology-id`, `:concept-drafts`.
   Optional: `:relationship-drafts`, `:source-uri-sets`, `:llm-budget` (DEFAULT 0
   — deterministic), `:window-size` (runner override of the window bound),
   `:window-hook` (a `(fn [window-index])` injected seam called AFTER a window's
   watermark commits — the crash-consistency test throws from it to simulate a
   post-commit-K failure; production leaves it nil).

   Returns a report with the SAME public shape SL-B1 returned (so the delegate
   seam + callers are unchanged), PLUS `:resolution` (the AGGREGATE of the windows
   RESOLVED THIS INVOCATION — the chunk-ready surface; a resumed run reports only
   its resumed windows, while the GRAPH STATE is complete). `:status` is
   `:success`; a resolver/commit error throws (loud failure — the manifest does
   not advance, MS-2 source-outcome preserved)."
  [ctx {:keys [ontology-id concept-drafts relationship-drafts source-uri-sets
               llm-budget window-size window-hook]
        :or {llm-budget 0}
        :as _params}]
  (when-not ontology-id
    (throw (ex-info "resolve-then-commit! requires :ontology-id (the granted scope)"
                    {:ontology-id ontology-id})))
  (let [concept-drafts (vec (or concept-drafts []))
        relationship-drafts (vec (or relationship-drafts []))
        alignment-oid (dt/default-alignment-section-id ontology-id)

        ;; The ORIGINAL seed URIs (pre-batch) — read ONCE. Exact-URI re-mints are
        ;; judged against the ORIGINAL seed (NOT the growing committed set), so the
        ;; windowed exact-flag matches the un-chunked whole-batch flag.
        seed-uris (set (map :uri (rm/get-concepts ctx {:ontology-id ontology-id})))
        disjointness (or (get-in (rmp/project ctx :ontology/axioms)
                                 [ontology-id :disjointness])
                         {})

        ;; GLOBAL broader-fold (the SL-B1 T1 parity fix — done ONCE over the whole
        ;; batch so a cross-window skos:broader edge folds regardless of windowing)
        ;; then the GLOBAL deterministic uri-sort. Windows are contiguous slices of
        ;; THIS order (the SAME order `resolve-batch` threads un-chunked).
        folded (idres/fold-in-batch-broader concept-drafts relationship-drafts)
        ordered (vec (sort-by :uri folded))
        wsize (max 1 (if (and (integer? window-size) (pos? window-size))
                       window-size
                       default-reconcile-window-size))
        windows (mapv vec (partition-all wsize ordered))
        window-count (count windows)
        run-key (reconcile-run-key ontology-id (mapv :uri ordered))
        committed (rm/get-committed-windows ctx run-key)

        ;; K3 — the emission-idempotency seed: the [sorted-pair kind] keys ALREADY
        ;; recorded for this alignment section, read from the projection ONCE at
        ;; run start (O(1) membership per pair thereafter, threaded through the
        ;; window reduce — NEVER a per-pair/per-window re-projection). A resumed run
        ;; re-seeds here, so it sees prior committed windows' equivalences and never
        ;; re-emits a committed pair (nor drops a genuinely-new one).
        seed-recorded (seed-recorded-equivalences ctx alignment-oid)

        ;; TP1-S2 — the blocking index, THREADED (mirrors K3's `seed-recorded`).
        ;; Read from the projection ONCE at run start (reflecting all PRIOR
        ;; committed windows' concept-created events), then folded forward in the
        ;; reduce with ONLY each just-committed window's delta — NEVER a per-window
        ;; re-projection (each of which was a full es/read SCAN of the disk-backed
        ;; store, the O(total-events) per-window FLOOR). A resumed run re-seeds here
        ;; from the projection, so it reflects every committed window and stays
        ;; byte-identical to an un-chunked run (crash-consistency / chunk-invariance).
        seed-index (rmp/project ctx :ontology/blocking-index)

        ;; TP1-S2b — the landed-concepts SECTION VIEW, THREADED (mirrors `seed-index`
        ;; + K3's `seed-recorded`). Read from the `:ontology/concepts-by-section`
        ;; projection ONCE at run start (reflecting all PRIOR committed windows'
        ;; concept-created events), then folded forward in the reduce with ONLY each
        ;; just-committed window's concept-created delta (reusing the read model's own
        ;; `concepts-by-section` fold). `compile-discovery-source!`'s occurrence-merge
        ;; `existing-by-uri` reads THIS threaded view (a point-lookup) instead of
        ;; re-projecting the growing section map every window — the LAST per-window
        ;; O(graph) read TP1-S2 left. A resumed run re-seeds here from the projection,
        ;; so it reflects every committed window and stays byte-identical to an
        ;; un-chunked run (crash-consistency / chunk-invariance).
        seed-landed (rmp/project ctx :ontology/concepts-by-section)

        ;; register the alignment section ONCE (idempotent; same command
        ;; `reconcile-graph!` uses). A self-section is degenerate + rejected by the
        ;; S03 command — skip it.
        _ (when (not= alignment-oid ontology-id)
            (let [reg (cp/process-command
                       (assoc ctx :command
                              {:command/name :ontology/register-alignment-section
                               :command/id (random-uuid)
                               :command/timestamp (time/now)
                               :primary-ontology-id ontology-id
                               :alignment-ontology-id alignment-oid}))]
              (when (:cognitect.anomalies/category reg)
                (throw (ex-info "resolve-then-commit!: alignment-section registration anomaly"
                                {:anomaly reg :primary ontology-id :alignment alignment-oid})))))

        ;; ---- per-window RESOLVE + COMMIT (skip already-committed windows) ----
        ;; The accumulator threads BOTH the resolutions-committed-this-invocation
        ;; (`:resolutions`) AND the K3 emission-idempotency `:recorded` set (seeded
        ;; from the projection, grown as each window records new pairs) across
        ;; windows, so a pair recorded in one window is not re-emitted in a later one.
        window-acc
        (reduce
         (fn [acc i]
           (if (contains? committed i)
             acc                        ;; RESUME — this window is durably committed
             (let [window (nth windows i)
                   ;; TP1-S2 — the THREADED blocking index REFLECTS the seed graph +
                   ;; every prior window committed THIS invocation (their
                   ;; concept-created deltas folded in below) — the same cross-window
                   ;; dedup mechanism the per-window reprojection provided, at
                   ;; O(delta) fold instead of an O(total-events) store scan.
                   index (:index acc)
                   ;; TP1-S2b — the THREADED landed-concepts view REFLECTS the seed
                   ;; graph + every prior window committed THIS invocation. The
                   ;; landing's occurrence-merge `existing-by-uri` reads it (a
                   ;; point-lookup) instead of re-projecting the growing section map.
                   landed (:landed acc)
                   resolution (idres/resolve-batch index ontology-id window
                                                   seed-uris disjointness)
                   ;; (a) LAND the FOLDED concept slice (concept-only — rels defer);
                   ;; capture the landed concept-created events for the delta-folds.
                   ;; Thread the landed-concepts view so the cross-window occurrence
                   ;; union reads it, NOT a per-window `concepts-by-section` re-project.
                   land-result
                   (ontology/compile-discovery-source!
                    ctx ontology-id
                    {:status :emitted-drafts
                     :emitted-concepts window
                     :emitted-relationships []}
                    {:landed-concepts-view landed})
                   window-events (:landed-concept-events land-result)
                   ;; fold ONLY this window's concept-created delta into the threaded
                   ;; index (reusing the read model's own `blocking-index` fold), so
                   ;; the NEXT window resolves against an index byte-identical to a
                   ;; full reprojection.
                   index' (rm/blocking-index index window-events)
                   ;; fold the SAME delta into the threaded landed-concepts view
                   ;; (reusing `concepts-by-section`), so the NEXT window's
                   ;; occurrence-merge reads a section view byte-identical to a full
                   ;; reprojection — a duplicate URI landed here STILL unions when it
                   ;; re-appears in a later window.
                   landed' (rm/concepts-by-section landed window-events)]
               ;; (b) EQUIVALENCES from this window's resolver merges (Slice I —
               ;; carrying the deciding tier + structured evidence; `window`
               ;; supplies best-effort compared labels). K3 — threads `:recorded`
               ;; so an already-recorded pair emits NO duplicate event.
               (let [{:keys [recorded emitted]}
                     (record-window-equivalences!
                      ctx alignment-oid resolution window (:recorded acc))]
                 ;; (c) WATERMARK — the durable resume point (Slice I — carrying
                 ;; this window's per-window sizing counts: drafts landed +
                 ;; equivalences EMITTED this window, so the count stays equal to
                 ;; the recorded-event delta after K3 skips duplicates).
                 (mark-window-committed! ctx ontology-id run-key i window-count
                                         (count window) (count emitted))
                 ;; SL-B5 — heartbeat the PW-1 watchdog RIGHT AFTER the durable
                 ;; watermark: this window's progress is now committed, so make it
                 ;; VISIBLE on the execution stream (degrades silently sans tick-id).
                 (emit-window-progress! ctx i window-count)
                 ;; injected crash seam (tests only) — fires AFTER the watermark, so
                 ;; the window IS durably committed when it throws.
                 (when window-hook (window-hook i))
                 {:resolutions (conj (:resolutions acc) resolution)
                  :recorded recorded
                  :index index'
                  :landed landed'}))))
         {:resolutions [] :recorded seed-recorded :index seed-index :landed seed-landed}
         (range window-count))
        window-resolutions (:resolutions window-acc)

        ;; ---- TERMINAL commit: relationships + V18 (once; sentinel idx =
        ;;      window-count). Skipped when already committed (full re-entry). ----
        v18 (when-not (contains? committed window-count)
              (ontology/compile-discovery-source!
               ctx ontology-id
               {:status :emitted-drafts
                :emitted-concepts []
                :emitted-relationships relationship-drafts})
              (let [r (rlm-discovery/reconcile-current-graph-integrity! ctx ontology-id)]
                ;; Slice I — the TERMINAL commit lands relationships + V18, no
                ;; concepts and no equivalences → both per-window counts are 0.
                (mark-window-committed! ctx ontology-id run-key window-count window-count
                                        0 0)
                ;; SL-B5 — terminal-commit heartbeat (relationships + V18 landed).
                (emit-window-progress! ctx window-count window-count)
                r))

        ;; ---- REPORT (same public shape SL-B1 returned) ----
        ;; aggregate the resolutions COMMITTED THIS INVOCATION (a resumed run
        ;; reports only its resumed windows; the graph state is complete).
        all-decisions (vec (mapcat :decisions window-resolutions))
        resolution {:decisions all-decisions
                    :order (mapv :uri all-decisions)
                    :mint-count (count (filter #(= :mint-new (:decision %)) all-decisions))
                    :merge-count (count (filter #(= :merge-into (:decision %)) all-decisions))}
        ;; drafts landed THIS invocation (a resumed run counts only its windows;
        ;; a full run counts every draft — matching SL-B1's provenance count).
        concepts-emitted (count all-decisions)
        concepts (rm/get-concepts ctx {:ontology-id ontology-id})
        concept-uris (set (map :uri concepts))
        new-uris (clojure.set/difference concept-uris seed-uris)
        relationships (filterv #(= ontology-id (:ontology-id %)) (rm/get-relationships ctx))
        shared (dt/shared-uri-links source-uri-sets concept-uris)
        integrity (skeleton/referential-integrity-report concepts relationships)
        attrs (attribute-links concepts new-uris)
        merge-equivalences (vec (for [dec all-decisions
                                      m (:merges dec)]
                                  {:source-uri (:uri dec)
                                   :target-uri (:target-uri m)
                                   :kind (or (:kind (:verdict m)) :equivalent-class)}))
        entity-reconcile {:status :ok
                          :ontology-id ontology-id
                          :alignment-ontology-id alignment-oid
                          :concepts-in-scope (count concepts)
                          :relationships-in-scope (count relationships)
                          :shared-uri-links shared
                          :implied-endpoints-minted (:implied-minted v18)
                          :merges (count merge-equivalences)
                          :merge-equivalences merge-equivalences
                          ;; K1 — T9 pairs KEPT for review (no real judge / budget 0)
                          ;; are SURFACED here, never silently dropped. Each such
                          ;; pair landed DISTINCT (it is not a merge → no
                          ;; equivalence recorded); the operator sees the count +
                          ;; the (source→target) pairs awaiting a real judge.
                          :requires-review-count
                          (reduce + 0 (map #(count (:requires-review %)) all-decisions))
                          :requires-review
                          (vec (for [dec all-decisions
                                     rr (:requires-review dec)]
                                 {:source-uri (:uri dec)
                                  :target-uri (:target-uri rr)}))
                          :ambiguities-surfaced (count (:ambiguities v18))
                          :ambiguities (mapv #(assoc % :source :v18-referential-integrity)
                                             (:ambiguities v18))
                          :referential-integrity integrity}]
    {:ontology-id ontology-id
     :status :success
     ;; SL-B2 — the AGGREGATE of the windows resolved this invocation (chunk-ready).
     :resolution resolution
     ;; MS-2 reads `[:landed :concepts-emitted]` — the total concept slice landed.
     :landed {:status :ingested
              :concepts-emitted concepts-emitted
              :relationships-emitted (count relationship-drafts)
              :implied-concepts-minted (:implied-minted v18)}
     :entity-reconcile entity-reconcile
     :attribute-reconcile attrs
     :dangling-edge-count (:dangling-edge-count integrity)
     :ambiguities-surfaced (:ambiguities-surfaced entity-reconcile)}))

;; =============================================================================
;; The `:code` node wrappers (so the orchestration slots into the code-node
;; `:fn` calling convention) + the delegatable sheet
;; =============================================================================

(defn reconcile-code
  "The APPLY `:code` `:fn`. The orc-service `:code` executor calls the `:fn` with
   `(assoc context :inputs <reads-map> :execution-context context)` — so the ctx
   (event-store, cache, registries, …) IS the top-level arg map, and the node's
   `:reads` arrive under `:inputs`.

   SL-B2 CUTOVER — this is the PRODUCTION accretion node. It runs the WINDOWED +
   RESUMABLE `resolve-then-commit!` (ADR-0005) — resolve identity in memory then
   commit in bounded, resumable windows — REPLACING the retired land-then-reconcile
   `reconcile-drafts!` path (which landed BEFORE reconcile, stranding un-reconciled
   concepts on a mid-pass failure). It writes the public `:reconcile-report`
   (native Clojure — crosses `:delegate` parsed) with the SAME shape, so the
   delegate seam + MS-2 source-outcome + manifest-non-advance-on-failure +
   loud-fail contract are preserved: a `:status :success` on a committed pass, a
   thrown error (loud) on a resolver/commit failure so the manifest does not
   advance and the source is retried (RESUMED from its committed-window watermark)
   next invocation."
  [{:keys [inputs] :as ctx}]
  (let [{:keys [ontology-id concept-drafts relationship-drafts source-uri-sets
                llm-budget window-size]} inputs]
    {reconcile-report-key
     (resolve-then-commit!
      ;; ctx is the top-level arg (sans the :inputs/:execution-context envelope
      ;; keys the executor added) — it carries :event-store/:cache/registries.
      (dissoc ctx :inputs :execution-context)
      (cond-> {:ontology-id ontology-id
               :concept-drafts concept-drafts
               :relationship-drafts relationship-drafts
               :source-uri-sets source-uri-sets
               :llm-budget (or llm-budget 0)}
        ;; runner-overridable window bound (default `default-reconcile-window-size`).
        (and (integer? window-size) (pos? window-size)) (assoc :window-size window-size)))}))

(defn reconcile-subbehavior-name
  "Canonical registry name for the Reconcile subbehavior. Like EB3 Model + EB4
   Extract (and UNLIKE per-source Survey), it bakes in NO source path — it
   reconciles the DRAFT SET it is handed against the CURRENT graph for the
   `:ontology-id` it is handed (both `:reads` inputs), so a SINGLE Reconcile sheet
   serves every source and graph. `\"<family>/<behavior>@v<N>\"` — version is part
   of identity (a new version is a new, separately-evolvable sheet)."
  []
  "ontology-reconcile/reconcile@v1")

(defn reconcile-sheet-id-for
  "Look up the deterministic sheet-id for the Reconcile subbehavior (pure — no
   event-store read). The central tree points its `:delegate` `:target-sheet-id`
   here without rebuilding the subbehavior."
  []
  (dsl/sheet-id-for-name (reconcile-subbehavior-name)))

(defn reconcile-subbehavior-def
  "The Reconcile subbehavior workflow definition.

   Body: a single `:code` node — the deterministic reconcile orchestration (probe
   → land → entity-reconcile → attribute-reconcile). NO `:llm` node (reconcile is
   deterministic; the probe is P3 retrieval evidence, the merges are S12 evidence,
   the attribute links are structural — no label-cosine adjudication).

   Contract (the public `:reads`/`:writes`):
     :reads  [:ontology-id :concept-drafts :relationship-drafts :source-uri-sets]
     :writes [:reconcile-report]
   The report is a `:code`-node output → it crosses `:delegate` PARSED; the
   blackboard declares a STRUCTURED schema for it (defense-in-depth)."
  [{:keys [_model]}]
  (let [nm (reconcile-subbehavior-name)]
    (dsl/workflow nm
      (dsl/blackboard {;; public :reads — the EB4 draft set + the current-graph scope
                       :ontology-id :any
                       :concept-drafts [:vector [:map {:closed false}]]
                       :relationship-drafts [:vector [:map {:closed false}]]
                       :source-uri-sets [:maybe [:vector [:map {:closed false}]]]
                       ;; public :write — the reconcile report
                       reconcile-report-key reconcile-report-schema})
      (dsl/sequence "reconcile-root"
        (dsl/code "reconcile"
          :fn "ai.obney.orc.ontology.core.reconcile-subbehavior/reconcile-code"
          :reads [:ontology-id :concept-drafts :relationship-drafts :source-uri-sets]
          :writes [reconcile-report-key])))))

(defn register-reconcile-subbehavior!
  "REGISTER (build, idempotent) the Reconcile subbehavior sheet and return its
   deterministic sheet-id. Re-registering an unchanged def is a no-op (same id).
   The central evolver tree resolves the name → id via `reconcile-sheet-id-for`
   and `:delegate`s to it."
  [ctx {:keys [model]}]
  (dsl/build-workflow! ctx (reconcile-subbehavior-def {:_model model})))
