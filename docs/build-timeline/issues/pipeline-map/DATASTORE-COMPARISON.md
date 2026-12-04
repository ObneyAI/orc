# ORC ontology vs datastore `silver` — independent cross-validated comparison

> LOCAL working document (never staged). Companion to README.md (the pipeline map)
> and RESEARCH-CROSSWALK.md. Produced WITHOUT codex's comparison (no inherited
> framing). ORC read at `def0f6f6`; datastore at `809a491` (depth-1 clone,
> `/tmp/datastore-compare`, read-only). Marking: [STATED] = the codebase asserts
> it; [INFERRED] = derived from reading logic; HONEST-UNKNOWN = code can't settle.
>
> **Explicitly NOT used as evidence:** datastore's `docs/orc-integration-issues.md`
> (one-sided audit of ORC at old commit 4c47c30) and `orc-node-reexecution-report.md`
> (RETRACTED by its own authors). Where silver makes a claim about ORC we
> re-derived it against current ORC code.

## 0. My own adversarial verification record (orchestrator, not the agent)

I re-checked the six most load-bearing / most surprising claims at the byte level.
**All six confirmed.**

| # | Claim | Verdict |
|---|---|---|
| 1 | **`check-before-mint-probe` is DEAD** | ✔ CONFIRMED — only non-test refs are its own `defn` (reconcile_subbehavior.clj:188), its own throw (:288), a comment (:590). ALL callers in `/test/`. `:failed-unverified-landing` appears only in 2 COMMENTS (central_evolver.clj:988, reconcile:112) — **nothing produces it** |
| 2 | grain-tuple does NOT persist | ✔ CONFIRMED — `:grain/observation?`/`:grain/fields` stamped in extract (2 refs), `create-concept` (commands.clj:323-362) persists **0** |
| 3 | `same-keying?` IS called, but for name-snapping | ✔ CONFIRMED — defined vocabulary_binding.clj:375, called ONLY at :442/:451 inside `canonicalize-entity-types` |
| 4 | T9 LLM tier structurally unreachable | ✔ CONFIRMED — identity_resolution.clj:166 `(dedup/run-cascade {:a light :b cand :llm-budget 0})`, **no `:llm-fn` key at all** |
| 5 | datastore has ZERO orc dependency | ✔ CONFIRMED — silver/deps.edn = bronze, file-store, auth only |
| 6 | silver's `register-entity` IS agent-reachable | ✔ CONFIRMED — commands.clj:58 `:mcp/tool true`, :64 "AGENT-REACHABLE", :93 "NEVER self-confirming" |

## 1. FOUR CORRECTIONS to our own premises (established before comparing)

**C1 — "datastore is hand-authored with zero LLM" is WRONG as stated.** It is
**zero LLM *inside the trust boundary***. The registry commands are explicitly
agent-reachable (`commands.clj:58,64` [STATED]: *"AGENT-REACHABLE, because under
BYOA the operator works through their agent and an identity rule is exactly the
kind of thing an agent should draft after profiling the source. What an agent may
NOT do is make it binding."*). The LLM is the **caller**, on the far side of a
command boundary that re-derives everything consequential. This reframes axis H
entirely: it is not LLM-vs-no-LLM, it is **where the boundary sits**.

**C2 — "zero LLM dependency in code" VERIFIED independently.** Whole-workspace
grep for `llm|openai|anthropic|litellm|dscloj|embedding|obneyai/orc` over all
`.clj/.cljc/.edn` outside `docs/`: **6 hits, all prose**.

**C3 — silver's "stable oids" are SPEC, largely UNIMPLEMENTED.** `:attribute/oid`
and `:measure/oid` exist in schemas.clj:95,112; there is **no `:entity/oid`** and
**no command assigns any oid**. Adopt as a design, not as a working mechanism.

**C4 — silver's audit of ORC's entity resolution is accurate but aimed at the
RETIRED module.** Their "one global 0.85 threshold, no per-entity rule, hard-coded
cross-source-only" is verbatim true of `entity_resolver.clj:257,277-279` — which
`central_evolver.clj` **never calls**. The live path is dedup_cascade +
identity_resolution. **Two resolution systems coexist in ORC and silver audited
the wrong one.** Irony: the retired one does union-find transitive closure
(`entity_resolver.clj:295`), which the live cascade does NOT.

**C5 — the division-of-labor table has ZERO implementation.** No orc dep
anywhere; `.clj-kondo/config.edn` still hooks a deleted `app.silver.orc-harness`;
`schemas.clj:736-740` declares an orc-status command with no handler.
`grammar.clj:345` [STATED]: *"This lived in `app.silver.orc.produce`, beside the
behaviour tree that was its only consumer. When role 2 was removed…"*
**The integration was built, run, and torn out.**

## 2. NEW FINDINGS about OUR system (not previously on W1-W9)

**N-A — W4's landing gate is DEAD CODE (verified §0.1).** `check-before-mint-probe`
computes `:unprobed`, its docstrings say it fails the source loudly, the
`:failed-unverified-landing` status exists in the report schema and is mapped to a
seam failure — and **the live `reconcile-code → resolve-then-commit!` path never
calls it**. Nothing can produce that status. The CONTEXT.md glossary still defines
"Landing gate" and "Unverified draft" as live concepts. This is exactly the class
silver's gate.clj:90-107 `:stale-checks` assertion exists to catch (*"the defect
was an ABSENT CALLER, which is invisible to any test of the things that were
present"*).

**N-B — the declared grain leaves NO record (verified §0.2).** ADR-0003 frames the
grain-tuple as "a first-class declared contract," but it is stamped as a
**transient routing marker** (extract_subbehavior.clj:1674-1684) and
`create-concept` persists neither. **The declared grain is unrecoverable from the
event store** — only the URI shape implies it. This materially undercuts ADR-0003's
own framing and is a precondition for Q9 (spec persistence).

**N-C — our W2 wording was imprecise (verified §0.3).** Our README says
`same-keying?` "gates nothing." More accurate and worse: **it is called, but as a
discriminator inside a name-snapping heuristic** — ORC has a keying-comparison
predicate and uses it to decide *spelling*, not *identity*. Its fallback also
degrades to comparing keying ARITY when either side is URI-only
(vocabulary_binding.clj:385-387), so two single-field-keyed types with
inflection-similar names can collapse on arity alone.

**N-D — no retraction exists anywhere.** No retract command, no tombstone, no
supersession for concepts (`:superseded-by` is edge metadata only). Silver
distinguishes `:failed` from `:retracted` at the dataset level and refuses double
retraction. Our merges are non-destructive EXCEPT exact-URI collision, which
collapses via `union-drafts-with-existing` (rlm_discovery.clj:2490-2493) with no undo.

**N-E — ORC has ZERO aggregation-safety concept.** No additivity, no frames, no
validated units. `grep -rni additiv components/ontology/src` returns only "additive
event/field" usages. This is an axis orthogonal to all of W1-W9 (see §3C).

## 3. Axis findings (highlights; every claim double-cited in the full agent report)

**A — Identity/keying.** Silver: a registered, versioned, event-sourced
`identity-rule` with a CLOSED 9-arm `Eq` vocabulary where every member is
`x~y iff f(x)=f(y)` so *"identity rules cannot be malformed"* [STATED]
lineage.clj:33-38; plus **conflict rejection** (commands.clj:81-85 +
read_models.clj:596-604, 9 lines) refusing a second entity with an equal identity
rule over intersecting sources. ORC: `:uri-keying-fields` on a per-run blackboard
spec, **never persisted**, one LLM call deciding types+kind+keying+grain+edges+
axioms, no conflict rejection (two proposals sharing normalized keying are both
kept and merely reported, vocabulary_binding.clj:687-691).
*Adversarial note on silver:* the "closed 9-arm" vocabulary is 9 in schemas.clj but
**8** in `lineage/eq-kinds` (:41-43) — `:eq/projection` missing. Currently inert
(`eq?` has no callers) but latent.

**B — Dedup/merge.** ORC's only two reachable merge tiers are exact-normalized
label (T6) and Jaro-Winkler ≥0.95 (T8a); T9 is structurally unreachable (§0.4).
Silver quarantines fuzziness into ONE operator emitting a **partition**
(interpret.clj:585-587 [STATED]: *"the components it induces ARE a partition…
Everything downstream compares cluster ids with `:eq/exact` and never sees the
relation"*), with three guards we lack entirely:
- **`min-cluster-cohesion`** (interpret.clj:641-662) — *"A clique is 1.0; a
  single-linkage CHAIN of n items is ~2/n… the one metric that SEES chaining,
  which cluster count and largest-share are blind to"* [STATED]
- **`boundary-violations`** (:607-639) — fails materialization on under-merge
- **`:resolve/expect`** plausibility gate, motivated [STATED]
  entity-resolution-plan.md:106-109: *"a resolver that merged all 989 records into
  one cluster would pass every existing check — the arithmetic reconciles
  perfectly… The empirical clauses verify CONSERVATION, never PLAUSIBILITY."*
**Consequence for W7: adding transitive closure to ORC WITHOUT cohesion would make
it worse** — today's un-closed pairs become tomorrow's chained mega-clusters with
nothing to catch them.
Also: silver *published a sensitivity study* showing its threshold sits on a
plateau (empty band 0.20-0.25). Our 0.95/0.78/0.30 are asserted constants with no
equivalent evidence — HONEST-UNKNOWN, cheap to measure.

**C — Grain/observation.** Our grain-tuple ≈ silver's `resolution`. Silver adds a
SECOND ORTHOGONAL AXIS we lack completely: **additivity as a required whitelist**
(`[:additivity/over [:set [:enum :dimension :period :entity]]]`, schemas.clj:104-107
[STATED]: *"an unmentioned dimension is illegal to sum over, which is the inversion
that makes the declaration worth having"*), enforced statically (verify.clj:625-638:
*"Summing a semi-additive measure across time produces a number that is
arithmetically correct and meaningless"*), plus `frame` (zone/currency/scale)
participating in the refinement lattice. **Getting the grain right and then summing
a non-additive measure produces exactly the failure ADR-0003 was written against —
with a perfectly correct grain.** Largest conceptual gap surfaced by this
comparison.

**D — Multi-source/partial state.** Silver's channel accounting
`sum(channels) = input count` is asserted in THREE places and **rejects the write**
at the command (commands.clj:517-531; event_model.clj:785-788 [STATED]:
*"reconciliation is an assertion, not a report"*). It is purchased by the grammar,
not by discipline: **there is no `:op/filter`** — schemas.clj:272-276 [STATED]:
*"every row removal goes through `:op/route`, which partitions into NAMED, COUNTED
channels. That makes S1c a property of the grammar rather than a check, and makes
why-not answerable by construction."* A test asserts filter/limit/drop/sample are
structurally unrepresentable. ORC emits rich counts and **asserts nothing**, with
≥2 drops counted nowhere (single-carrier linking-keys extract:2261-2270;
feature-less-label concepts excluded from the LSH index entirely
dedup_cascade.clj:485-492).
*Honest scope:* silver's equality relaxes to `≥` for base objects and degrades to
`true` for collapsing/expanding terms — exact only for row-local terms.
**DET-115: HONEST-UNKNOWN** — zero occurrences anywhere in the ORC repo.

**E — Trust/grading vs the CQ gate.** Silver's `:grade/checked` requires a check
**capable of contradicting this specific value** (`check-can-falsify?`), non-vacuous
support, and agreement — [STATED] silver-dsl.md:468-471: *"The dominant failure mode
across the entire data-quality market is the vacuous pass… A `:grade/checked` earned
that way is strictly worse than `:grade/unchecked`, because it manufactures
confidence rather than merely lacking it."* Grade is DERIVED AT READ TIME, never
evented, with an explicitly stated soundness boundary (weakest-link is the min-max
semiring — sound through selection/projection/join/union, **breaks under difference
and negation**).
**The sharpest lesson for our Q2/F1:** silver's `:grade/unverifiable` is
structurally identical to our proposed `:unanswerable-yet`, with two refinements we
had NOT specified — it is **terminal and non-actionable** (caps the grade, checked
BEFORE the actionable one because *"the terminal constraint is the binding one"*),
and its existence was **forced by measurement**: the grade was found to be a
CONSTANT across 65 datasets. That is our 18/18-unknown signature one level up.
**A verdict vocabulary that cannot distinguish "not yet" from "never here" collapses
to a constant, and a constant gate is not a gate.**
Also: silver's refusals name WHO CAN FIX THEM (`:missing/route ∈ {provider,
engineer, operator}`, 14 sites) and the live gate FAILS on muted refusals. ORC's
`:requires-review` is a report with no queue, no block, no resume.

**F — Evolution/change control.** ORC has NONE (verified: concept events are
created/updated only; `concept-updated` is a blind merge; no version, no deprecated,
no replaced-by). Silver: three ranked classes, **derived never asserted** (the
command takes no class parameter), **max over evidence**, `:unclassifiable` is
structurally unrecordable so it can only be REFUSED, generating principle
[STATED] evolution.clj:11-19 *"REQUIRE LESS, PROVIDE MORE is growth. REQUIRE MORE,
PROVIDE LESS is breakage"*, **obligations computed not authored**, and an identity
change **invalidates the prior confirmation** (read_models.clj:76-83, from a live
incident). **This supplies the missing BACK HALF of our Q9:** carry-forward
stabilizes future runs but leaves already-landed fragmentation (our 282 dual-scheme
identities) permanently unaddressed unless a keying change computes a re-land
obligation.

**G — Events/provenance.** Silver: `:rests-on` + `:input-positions` +
`:consumed-objects` per materialization, content-hashed terms (`term-hash` =
sha256 over a canonicalized structure, **stamped by the system, never accepted from
the caller**), and a promote gate keyed to that exact hash. ORC's `create-concept`
records no source id, no container, no row index, no tick/node id — **there is no
per-record lineage from a landed concept back to its source rows**. Our ONE place
meeting our own root-traceable-evidence discipline is the equivalence event
(`:deciding-tier` + structured `:evidence`, dedup_cascade.clj:992-1008).
**`bin/gate.sh` is the most stealable artifact in the repo**: 3 stages, `set -uo
pipefail` with NO `-e` so nothing is skipped [STATED] *"a gate that stops at the
first problem hides the other three"*; asserts a brick that failed to COMPILE
(*"reports 0 failures. Totals alone cannot see it"*); asserts the fold-idempotency
namespace **literally appears in the output** (a guard against a green that never
ran); lint baseline pinned to the CURRENT count (*"A threshold with slack is a
threshold that silently absorbs the next error"*); and a live e2e leg whose oracle
is computed **independently from bronze** and which **fails if skipped** (*"a gate
that skips when the app is down is not a gate"*).

**H — The LLM tension (not a winner declaration).** Restated correctly per C1:
- **Silver puts the boundary at the COMMAND.** The LLM may propose anything; the
  system re-derives everything consequential (term hash, entity version, change
  class, grade) and refuses what it cannot license. [STATED] commands.clj:15-20:
  *"a model looking for a shortcut has nothing to shortcut to — no file to write,
  no namespace to load, no path that accepts a transform without a verification of
  its content."*
- **ORC puts the boundary at the NODE.** Each LLM node is armored individually
  (schemas, re-asks, resilience subtrees, sane-gate) and the artifact it produces
  is landed. **There is no single chokepoint through which every consequential fact
  must pass and be re-derived.**
That difference — **one gate that re-derives vs many gates that validate** —
explains most of the deltas in A-G and is portable without adopting anything else.
*Costs, both measured:* ours = B1's 5/3/1 entity types + intra-run scheme split +
53% budget (README.md:159-225). Silver's = two live incidents where the LLM was
outside the boundary but still the only author (a context builder handing the
author FALSE "nothing landed" info → invented field names, context.clj:84-95; and
19 out-of-vocabulary declarations with **0 in vocabulary**, licensing.clj:31-46
[STATED] *"an out-of-vocabulary declaration is not a wrong answer — it is silence"*).
**The closed vocabulary did not stop the LLM being wrong; the closed vocabulary
being ENFORCED IN THE SCHEMA did.**
*What silver CANNOT do that we can:* ingest an unknown source and tell you what is
in it. Their live example has ONE entity type; ours produced 18,338 concepts +
53,712 relationships from pseo in ~18 min. Discovery is what they traded away —
[STATED] book/04:151-157: *"You might expect a data platform to auto-discover
hundreds of entities and fields. This one doesn't, and that's deliberate."*
*What we CANNOT guarantee that they can:* that two runs agree; that a collapse
never merges two things the identity distinguishes; that no row left without
attribution; that a "verified" thing was verified against its own content; that a
change to a definition invalidates what rested on it.

**I — The division table.** Aspirational (C5). But IF real, it changes what our
builder optimizes for in one testable way: **from "a graph that passes a CQ gate"
(a self-assessment) to "a proposal a verifier can adjudicate."** Silver's
`:fallback` design [STATED] silver-plan-def.md:214-221: *"our verifier already
emits a named clause with an explanation, so `:clause/s1a` routes to
fix-the-collapse-key and `:clause/licensing` routes to fix-the-operator-choice.
Different failures, different repairs — not a retry."* Our route node reads
`[:failing-cq :graph-health]` — a CQ string and three rates. **A named clause +
explanation from a DETERMINISTIC judge is strictly richer, and sidesteps our whole
Q7 judge-calibration agenda.**
Note also: silver's plan says of our judges *"do not plan them as a quality
mechanism"* — I did NOT re-verify their five sub-claims (HONEST-UNKNOWN), but our
own Q2 forensic reached the same conclusion by a completely different route.
**Two independent audits converging on "the LLM judge is not a gate" is the
strongest single signal in this comparison.**

## 4. TOP-10 ADOPTABLES (leverage × inverse cost)

| # | Adoptable | Silver citation | ORC seam | Addresses | Cost |
|---|---|---|---|---|---|
| 1 | **`:unanswerable-yet` as a TERMINAL, non-targetable verdict** (checked before the actionable one) | read_models.clj:713-719, :285-288 | cq_runner.clj:584-587 (enum already throws — add the arm); discovery_tree `failing-cq-verdicts`; central_evolver.clj:1922 | Q2/F1, W3 — kills the 53% futile class | S |
| 2 | **Channel accounting as a REJECTED COMMAND, not a report** | interpret.clj:934-969; commands.clj:517-531 | rlm_discovery.clj:2594-2634; extract_subbehavior.clj:2605-2643; close drops at extract:2261-2270 + dedup_cascade:485-492 | F14/D, silent-success class | S |
| 3 | **Refusal routing** — `:missing/route {provider,engineer,operator}` + prose naming the capability; set-of-reasons not first-failure | schemas.clj:596; licensing.clj:10-20 | central_evolver.clj:902,1932-1955; dedup_cascade.clj:963-970 (`:requires-review` has no owner today) | W3/Q8 + gives requires-review an escalation path | S |
| 4 | **"Did it actually run" gate assertions** (compile-failure ≠ 0 failures; property-test ns must appear; stale-check detection) | bin/gate.sh:19-36; gate.clj:90-107, :292-293 | **Our dead `check-before-mint-probe`** (N-A) — would have caught it the day it died | N-A + F15 | S |
| 5 | **Anti-chaining cohesion + a plausibility expectation that FAILS the run** + boundary under-merge check | interpret.clj:641-662, :607-639, :1127-1183 | dedup_cascade.clj:816-979 + identity_resolution.clj:169 + read_models.clj:1068-1081 | W7 — **precondition for ever adding closure safely** | M |
| 6 | **Content-addressed spec identity + a gate keyed to it** (hash stamped by system, never accepted from caller) | lineage.clj:196-222; commands.clj:312-316 | central_evolver.clj:2170-2185 (vocab never persisted); model_subbehavior.clj:641,677 | Q9/F5, W1 — the storage half | M |
| 7 | **Derived change classification that fails closed + computed rebuild obligations + identity-change invalidates confirmation** | evolution.clj:27-33,202-239; read_models.clj:76-83 | sits on #6; new `apply-spec-change` beside commands.clj:372-388 (ORSD already versions append-only) | Q9/F5, W1/W6 — **the missing back half** | M |
| 8 | **Identity-rule conflict rejection at registration** (9 lines) | commands.clj:81-85; read_models.clj:596-604 | vocabulary_binding.clj:667-745 (today both kept + reported) | W1/W2/F5 | S |
| 9 | **Additivity as a required whitelist, checked statically** | schemas.clj:101-118; verify.clj:625-638 | model_subbehavior.clj:165-171 (beside `:uri-keying-fields`); enforce near extract:1042-1067 | **NEW AXIS** — zero aggregation-safety today | M |
| 10 | **One registry-driven fold-idempotency property over EVERY read-model** (+ 3 anti-vacuity companions) | fold_idempotency_test.clj:17-19,91-132,158-201 | read_models.clj — targets :80-128, :1042-1090, :1139-1184, :3009-3161 | W8/F14 + todo-processor multi-fire class | M |

**Deliberately EXCLUDED:** the closed `Eq` vocabulary + `refines?` lattice
(presupposes declared types over known sources — adopt the *shape* for grain-tuples
only); stable oids (unimplemented in silver, C3); the 16-clause verifier (it
verifies *terms*, a transform grammar we don't have — the transferable part is #3
plus named-clause-routes-to-a-repair).

## 5. HONEST-UNKNOWNS

1. **DET-115** — zero occurrences in the ORC repo; unverifiable as briefed.
2. Whether Grain enforces `defreadmodel {:version N}` at boot (outside our brick).
3. Silver's boot guard — asserted in comments but **no `verify-or-throw!` call site
   exists**; real enforcement is gate-time only.
4. Whether ORC's S13 `concept-evidence` ledger is fed by the central-evolver path
   (projection + query exist; no emitter found).
5. Whether our 0.95/0.78/0.30 dedup thresholds sit on a plateau — **unmeasured**.
6. Silver's five sub-claims about ORC judges — not re-verified (our Q2 forensic
   reaches the same conclusion independently).
7. Silver's ORC framework hazards (`:code` control-plane context, `:delegate`
   dropping falsy outputs) — audited at an old commit, not re-verified at def0f6f6.
8. **Silver at scale** — every number in their docs is small (989 transcripts, 65
   datasets, 19 declarations). Whether single-linkage `components`, the O(block²)
   boundary scan, or read-time `grade-of` hold at our 30-50k-concept scale is
   **untested on both sides**. Adoptables #5 and #10 need a cost check first.
9. Silver's `:reconciles?` degrades to `true` under collapse/expand — adopt #2 with
   that scope stated.
10. **Neither system has been run against the other's inputs.** Every "what each
    cannot do" claim in §H is architectural inference, not measurement.
