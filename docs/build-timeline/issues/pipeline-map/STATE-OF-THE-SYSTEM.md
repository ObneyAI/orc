# The evolutionary ontology builder — state of the system

> Consolidated at HEAD `287b4acf`. Companion to the FROZEN forensic record
> (`README.md` / Artifact `3fba5225` @ `c7189a18`), which this supersedes on
> *status* but not on *evidence*.
> Artifact: https://claude.ai/code/artifact/71b53dc3-d569-492f-b8d3-6c9e042f6940
> LOCAL — never staged.

Assembled from the existing record (three dossiers, 5 ADRs, 12 PRDs, 5 grill
sessions, the decisions ledger, the O(G) inventory, CONTEXT.md, the spec) and
reconciled against itself. **Six claims were re-verified in code at HEAD this
session; two of them changed meaning as a result.** Nothing was re-researched
from scratch.

## 0. Reading this against the frozen map

The frozen map's headline numbers come from the **pre-fix ipeds** run (39 min,
reconcile #3 killed, 0 equivalences on a re-pass that should have merged
everything). The numbers below come mostly from a **post-fix pseo** isolation
build. The two documents disagree only because they describe different sources
in different eras — every number below names its run.

## 1. Where we actually are

### Correctness — PROVEN (retires the frozen map's central alarm)

Re-measured on a fresh pseo isolation build after RDC-I + K1–K4, read from the
store's own slice-I-traceable events:

| Metric | Buggy | Fixed |
|---|---|---|
| `:ontology/equivalence-recorded` | 249,970 | **0** |
| wrong entity→observation merges | 138 (re-recorded ×1811) | **0** |
| `:grain/tx` total appends | 269,269 | 18,674 (~14× less churn) |
| `:ontology/concept-created` | 18,708 | 18,062 (~1:1 w/ 18,025 distinct) |
| `:fragmented?` | dirty | **false** |

The store-poisoning failure mode is closed.

### Throughput — root-caused, fixed in code, NEVER RE-MEASURED

Reconcile is now pure windowed identity-resolution + landing of 18k **distinct**
observations with zero equivalence work — and pseo still times out at 39 min,
reaching 43/~65 windows (up from 24/65).

1. **The hump is a container boundary.** Win 1–22 land 17,758 dense
   `educationaloutcome` (ramp to 117s @ win21); win 23–43 land 303 sparse
   `instructionalprogram` (collapse to ~10s). Peak+drop coincide exactly with
   the type mix flipping.
2. **Dominant cost ~103s of the 117s peak: wasted blocking.** Homogeneous
   wide-stats share label tokens → a few giant LSH buckets → ~17M pairs scored
   at the peak, **every verdict `:distinct`**.
3. **Already decidable for free** — the W3 keying-guard proves those pairs
   distinct deterministically from the URI (same scheme + different grain-tuple
   → KEEP). Blocking was re-deriving what the guard knows.
4. **Secondary floor ~10–25s/window:** per-window O(graph) reads
   (`existing-by-uri` full materialize; blocking-index re-projection).

**Status stated plainly:** TP1-S1 is present in code (verified today,
`identity_resolution.clj:113`), as are TP1-S2/S2b. **TP1-V has not run.** We do
not know whether pseo finishes. Cheapest unknown on the board.

### The capstone — unproven

`:completed-sources []` — zero sources have ever completed inside one accretion.
crosswalk + wages last ran on the Jul-31 stack; onet never isolated on any
stack. Fixes are designed against 2 of 5 input shapes.

## 2. W1–W14 live status board

Legend: **VERIFIED@HEAD** re-checked today · **CARRIED** from dossier ·
**BY DESIGN** ratified, not a defect · **SUPERSEDED** mechanism moved.

| # | Weakness | Status |
|---|---|---|
| W1 | Identity-scheme instability (5/3/1 types, keying, grain — across runs AND passes) | CARRIED — untouched by any wave; still THE upstream cause |
| W2·W12 | Keying unenforced; `same-keying?` decides spelling not identity | **VERIFIED@HEAD** |
| W3 | CQ loop amplifies | PARTIALLY ADDRESSED — futility gate landed (SL-B6/CQ-1); gate retrieval, starved Route, scheme continuity all remain |
| W4 | Orchestration-around-the-tree | CARRIED — 15 waves landed inside this shape without changing it |
| W5 | 3 of 5 sources have no current-stack evidence | CARRIED |
| W6 | "Complete" ≠ clean (`:fragmented?` not in the gate) | **VERIFIED@HEAD** |
| W7 | No merge path when schemes drift | **BY DESIGN** (RDC-K1) — reclassified |
| W8 | No leaf armor | **CORRECTED** — claim was overstated; substance holds and is sharper |
| W9 | Believed budgets ≠ actual budgets | CARRIED |
| W10 | Landing gate | **SUPERSEDED — claim corrected** |
| W11 | Declared grain leaves no record | **VERIFIED@HEAD** |
| W13 | No retraction/tombstone/supersession | CARRIED |
| W14 | Zero aggregation safety | CARRIED |

### The verifications, with evidence

- **W2/W12 — VERIFIED.** `same-keying?` defined `vocabulary_binding.clj:375`,
  called at exactly **:442 and :451, both inside the name-snapping heuristic**
  (its docstring: "shares its keying → SNAP: rewrite `:type`"). **Zero gate or
  re-ask call sites.** The machinery that would enforce identity is used to fix
  spelling. Cheapest structural hole in W1.
- **W6 — VERIFIED.** `:fragmented?` computed in `dedup_cascade.clj` (:765,
  :789); **zero occurrences in `central_evolver.clj`**. Not in the exit gate.
- **W11 — VERIFIED.** `:grain/observation?` / `:grain/fields` stamped at
  `extract_subbehavior.clj:1681-2`, documented as transient and **STRIPPED**
  before landing. `commands.clj` has **no `:grain/` reference** (its 4 "grain"
  matches are Grain *library* imports). Hard prerequisite for Q9 carry-forward.
- **W8 — CORRECTED.** `:retry` is NOT "only in field_analyzer": 7 files have it
  (legacy `sheets/`, reranker, consolidator, field_analyzer_workflow). **But all
  8 evolutionary-pipeline core namespaces have `:retry` = 0**, and
  `:preserve-failures?` is **0 across the whole component**. The pipeline's own
  leaves are unarmored; the legacy sheets around it are not.
- **W7 — RECLASSIFIED as BY DESIGN.** RDC-K1 deliberately made zero-LLM-budget
  never merge, restoring the cascade's documented contract: ambiguity surfaces
  as `requires-review`, never a silent merge, because identity errors are
  unrecoverable. It reads as a weakness only because W1 breaks prevent-at-source
  upstream. **Fix W1 and W7 is correct; "fix" W7 directly and the poisoning mode
  returns.**
- **W10 — SUPERSEDED; the dossier framing was materially misleading and I
  relayed it as-is.** It is literally true that `check-before-mint-probe` has no
  non-test callers and nothing produces `:failed-unverified-landing`. But the
  cause is not neglect: the whole PROBE→GATE→LAND→RECONCILE path
  (`reconcile-drafts!`) was **deliberately removed at the SL-B2 cutover** —
  landing preceded reconcile, so a mid-pass failure stranded un-reconciled
  concepts (the ADR-0005 hazard). The probe is **explicitly RETAINED** as a
  documented, directly-tested seam still consulted for MS-2 timeout derivation
  (`reconcile_subbehavior.clj:585-596`).
  **What is actually wrong is documentation debt:** CONTEXT.md still defines
  "Landing gate" as a live mechanism with a recorded override, and the `:status`
  schema still declares an unreachable `:failed-unverified-landing`.
  **Open question for the grill:** does resolve-identity-then-commit discharge
  the gate's obligation by construction ("nothing un-reconciled is ever visible,
  even transiently")? If yes → retire the glossary entry + dead status. If no →
  the obligation was lost in the cutover.

## 3. The tensions underneath (from the decisions ledger)

| # | Tension | Where it stands |
|---|---|---|
| T1 | Keep-everything vs bounded verification | The store poisoning was T1 realized. Delta-scoping is the documented resolution — verification cost must track change rate. |
| T2 | Comprehensiveness vs grain discipline | Resolved by moving comprehensiveness into aggregation (top-N arrays on one node); uncapping re-opened unbounded per-key lists. |
| T3 | Model freedom vs deterministic enforcement | **The rule the grill must not break:** Model owns relevance + grain (wrong ≠ fragmenting); the deterministic layer owns identity (wrong = fragmenting). Enforcement is **gate + re-ask, never spec mutation** — a post-model grain-repair guardrail once regressed clean sources and was removed. |
| T4 | Maintain-native intent vs batch-rebuild machinery | The O(G) inventory: ~7 whole-graph actions per incremental source. |
| T5 | Order-independence is partial | True order-independence is the accepted-but-unbuilt mention-log re-architecture (ADR-0001). spine-then-enrich is the workaround. |
| T6 | Done-ness vs bounded budgets | Manifest advances only on reconcile success, but bounded budgets can stop a large source ever succeeding. **This is exactly pseo.** |
| T7 | The one sanctioned heavy node meets the ceiling | Survey is the only repl-researcher by design; the largest store met the first stall there. |

### The per-source accretion bill (T4 concrete)

| Stage | Whole-graph action | Cost | Seam / status |
|---|---|---|---|
| Landing | occurrence-merge `existing-by-uri`; relationship-dedup over whole-store triples | O(G)/landing | touched-uris IS the delta → point lookups — **TP1-S2 landed** |
| Pre-Model | graph-context snapshot scans all concepts + relationships | O(G)/source | streamed folds; watermark digest — not built |
| Reconcile | referential integrity; `pre-existing-uris`; cascade re-blocks every concept | O(G)/source | persisted blocking index **landed**; grain pre-block **TP1-S1 landed** |
| Embed+Index | whole-STORE concept load; index rebuilt from scratch every call | O(store), O(corpus) | incremental/append indexing — **not built** |
| Retrieval | full projection per query; lexical scores every concept per query | O(G)/query, **paid per CQ** | adjacency read model; inverted label index — **not built** |
| CQ gate | evidence render scans all concepts+relationships per CQ; size probe 2×/iteration | O(iterations × CQs × G) | watermark digests; delta-aware gate — **not built** |

*Caveat carried from the inventory: its file:line cites predate the fix waves —
treat each row as a pointer to the FUNCTION, re-confirm before acting.*

## 4. The spec-coverage gap (measured this session)

`specs/ontology.allium` (610 lines) has **zero coverage of the pipeline's
decision layer**. Occurrence counts: competency **0**, vocabulary **0**, keying
**0**, grain **0**, model-spec **0**, reconcile **0**, survey **0**, CQ **0**,
fragmentation **0**, equivalence **0**. Its 7 invariants govern URI uniqueness,
relationship scoping, description history/confidence, content hashes, build
scores and snapshots — the *substrate the pipeline writes into*, never the
pipeline.

This is the **predicted brownfield divergence**, not a surprise:
`spec-integrated-build-loop.md:51` already records that `ontology.allium` "was
distilled from main's ontology component and will diverge from the
feature/ontology-architecture rework by design — weed/re-distill lands WITH the
rework." Now measured rather than anticipated.

**Consequence:** every obligation in this document lives only in prose across
~300 local docs. A grill that ratifies them has nowhere to `/tend` them. So
`/distill` runs in the dossier phase, BEFORE the grill, applying the
intended-vs-accidental review — keying going unenforced is **accidental** (must
not be blessed as a requirement); budget-0-never-merges is **intentional** (must
be specified).

## 5. The decision agenda — ranked, de-duplicated

Q1–Q10, F1–F16 and the datastore adoptables overlap heavily; merged into one
ordered list.

1. **Bind identity: is a landed keying scheme binding on later passes?** Gate +
   re-ask on the model-spec, prior spec carried forward in-prompt as
   keep/update/retire, uncertainty **abstains** rather than minting a new type.
   Confronts component-ADR-0001 (which ratified that cross-run structural
   reproducibility is NOT required). Reversing it for identity-bearing fields
   only is hard-to-reverse + surprising + a real trade-off — an ADR by
   definition. — *W1 · W2 · W12 · Q1 · Q9 · F5 · F10 · datastore identity-rules*
   — **GRILL TARGET**
2. **Prove the throughput fix, then finish a source.** Run TP1-V. If pseo
   finishes the capstone unblocks; if not we learn it before designing anything
   else. — *TP1-V · RDC-V · SL-C · T6 · W5*
3. **Make the exit gate mean "clean", and make verification self-proving.**
   `:fragmented?` into the exit criterion; "did-it-actually-run" gate assertions
   (a suite that fails to load must never read as zero failures — hit 3× in two
   days). — *W6 · Q6 · F7 · datastore gate.sh*
4. **Retire the stale contracts; persist the declared grain.** Resolve W10 then
   retire the glossary entry + unreachable status; persist `:grain/` on the
   concept (hard prerequisite for item 1's carry-forward). — *W10 · W11 ·
   CONTEXT.md debt*
5. **Un-starve the loop.** ColBERT + attributes + descriptions into the CQ gate;
   `:unanswerable-yet` as a NON-targetable verdict; persist
   retrieval/degradation facts on events; widen Route's reads; circuit-trip on
   judge degradation. — *W3 · Q2 · Q7 · Q8 · F1–F4 · F12*
6. **Decide the architecture question: should the pipeline BE a tree?** Collapse
   steps 2→6 onto one persistent blackboard (bryc orchestrator shape) — a
   re-orchestration, not a rewrite. Ranked below the above deliberately: largest
   change, and every item lands inside it either way. — *W4 · Q3 · F11 · F13 ·
   F16 · W8*
7. **Open the axes we never opened.** Retraction/supersession (W13),
   aggregation safety — additivity/frames/units (W14), description-synthesis
   contract (Q10/F9). — *genuinely new capability, not repair*
