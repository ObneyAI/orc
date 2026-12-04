# The spec-integrated build loop

> How the Allium spec loop (elicit / distill / propagate / tend / weed + the `allium`
> CLI) composes with the established arc: grill-input backbone → /grill-with-docs →
> ADR → /to-prd → /to-issues → per-slice /handoff → /prototype where flagged →
> subagent /tdd → orchestrator /inspect-orc → orchestrator SOLO live proof.
>
> Local planning doc, build-timeline norms: not staged for commit.
> Condensed rules live in the global `~/.claude/CLAUDE.md` Build-loop section
> ("Spec discipline") and in the repository-owned `AGENTS.md` Discipline 13
> overlay applied whenever `/inspect-orc` runs.
> Allium background: `specs/COVERAGE.md`, `.agents/skills/allium/SKILL.md`.

## Why this composition (the gap it closes)

The arc today restates every behavioral obligation three times by hand — PRD
"Load-bearing invariants (proven by test, not asserted)" → issue acceptance
checkboxes → handoff RED→GREEN cycle lists — with no mechanical check that a PRD
invariant actually reached a test. The spec becomes the single formal home:
`allium plan <spec>` emits the obligation ledger (stable IDs), `/propagate` turns
obligations into the RED tests, `/weed` + `check`/`analyse` become inspect gates.
The ADR keeps owning *why*; the spec owns *what*; `CONTEXT.md` keeps owning
*names*.

## The one structural rule

**The orchestrator is the only spec writer.** Allium's skills assume a single
writer per spec file; /to-issues deliberately produces parallel AFK slices. So:

- Subagents NEVER edit `.allium` files — `specs/*.allium` goes in every handoff's
  "Do NOT touch".
- Subagents report divergences they hit as **proposed classifications** (weed's
  own taxonomy: spec bug / code bug / aspirational design / intentional gap) in
  their "Report back" section.
- The orchestrator `/tend`s the spec — at grill-end, after prototypes, after HITL
  slices land, and when confirming a reported classification.
- `/weed --update-code` is orchestrator-only too: inside a slice it can widen the
  diff into other slices' territory and break independent-grabbability.

## Stage by stage

### 0 · Dossier / trigger — add /distill for brownfield

When an arc touches a component with **no or stale spec**, the dossier phase runs
`/distill <area>` first. The distilled spec is the formal companion to the
dossier's "Verified mechanism (code-mapped)" section, and the
intended-vs-accidental review ("don't bless bugs as requirements"; a silent
`except: pass` gets specified as the *intended* behavior) is exactly what a
dossier exists to do. After large arcs, a fresh `/distill` is the drift audit —
done when a pass surfaces nothing new.

Current standing brownfield items: `ontology.allium` was distilled from main's
ontology component and will diverge from the feature/ontology-architecture rework
by design — weed/re-distill lands WITH the rework; orc-sessions'
emergence/harvest components are unspecced — distill on merge toward main.

### 1 · Grill — the spec delta is a grill artifact

- The grill-input backbone gains `## Spec impact`: which entities / rules /
  transitions / surfaces the Q's touch (cite the spec the way code is cited —
  don't re-derive).
- At grill-end, alongside the ADR: orchestrator `/tend`s the ratified decisions
  into the spec. `allium check` + `allium analyse` must be **error-free by
  severity count** — count `"severity": "error"` entries in the JSON; the exit
  code fires on mere warnings and is not a verdict.
- The grill log's "Artifacts of this session" line lists: CONTEXT.md terms +
  ADR(s) + spec delta + check/analyse verdict.
- **`analyse` findings are grill material.** deadlock / invariant_risk /
  missing_producer / dead_transition findings mean the spec is structurally
  unsound in that area — resolve BEFORE /to-issues; slicing a spec with a
  deadlock finding produces AFK issues that cannot converge. Findings also decide
  HITL-vs-AFK typing (a finding that needs a judgment call → HITL slice).
- Terminology: `CONTEXT.md` is the naming authority; a term resolved or renamed
  in the grill propagates into the spec via the same-session `/tend`. One name
  per concept in both files, inline, never batched (Allium's "Equivalent Terms"
  trap and grill-with-docs' inline-update rule are the same discipline).
- ADR test unchanged (hard-to-reverse ∧ surprising ∧ real trade-off). The spec
  does not replace ADRs — a spec rule records the decision, the ADR records why
  the alternatives lost. They link to each other.

### 2 · PRD — invariants live in the spec

- Source-of-truth header adds the spec: `**Source of truth:** ADR 00NN +
  specs/<x>.allium (entities: …) + grill log`.
- `## Load-bearing invariants` lists invariants **by spec name** with a one-line
  gloss each — the formal statement lives in the spec, stated once.
- Testing-Decisions seams (S1…Sn) note which obligation families each seam
  proves.
- Gate before /to-issues: check + analyse clean (by severity), no blocking open
  questions in the touched area.

### 3 · Issues — slices along spec seams; two ledgers become one

- Decompose along the spec's seams where they fit tracer-bullets — Allium's own
  decomposition guidance IS the tracer-bullet rule: one sub-goal per entity
  lifecycle / surface / independent rule-or-dataflow chain, ordered
  topologically producers-before-consumers, which is the "Blocked by" graph.
- Each slice gains `## Spec obligations covered` — obligation IDs from
  `allium plan <spec>` (e.g. `value-equality.ObservabilityConfiguration`,
  `transition.Draft->Published`). /inspect-orc later verifies BOTH ledgers
  (acceptance criteria AND obligations).
- A **HITL slice that holds an unmade decision back-references the spec's
  `open question` declaration** it exists to resolve; when it lands, the
  orchestrator `/tend`s the open question away. (This is the crosswalk between
  the spec's open-questions, the grill's Q's, and the tracker's HITL slices —
  three homes, one registry.)
- **Every arc gets a standing final slice: the whole-spec integration pass** —
  cross-entity/data-flow/reachability propagate tests + a full `/weed` + the
  convergence invariant (tests pass ∧ weed clean ∧ no blocking open questions).
  It is by definition not a vertical slice, so unless created explicitly it
  silently never runs. It folds naturally into the existing orchestrator SOLO
  acceptance live-proof slice.

### 4 · Handoff briefs — propagate seeds the RED list

Before writing a slice's handoff (which is still crafted only after its blockers
land and are inspected, from real APIs), the orchestrator:

1. Runs `/propagate` **scoped to that slice's obligations** (per-slice, never
   bulk-per-spec — this is what reconciles propagate with /tdd's
   anti-horizontal-slicing rule: generation is per-slice, implementation remains
   one-test-at-a-time vertical in the listed order).
2. Confirms the generated tests are RED ("a test already green before you
   implement is already-covered or vacuous" — resolve before dispatch, don't
   carry it in).
3. Seeds the handoff's `## TDD cycle list` with them, plus hand-authored cycles.

Handoff additions:

- `## Spec excerpt (verbatim)` — the relevant entities/rules/transitions inline.
  Briefs stay self-contained; subagents never dereference `specs/`.
- `## Do NOT touch` adds `specs/*.allium — report divergences, never edit`.
- `## Report back` adds: proposed divergence classifications + the propagate
  coverage line (`N obligations, M covered, K uncovered` with a reason per
  uncovered: infrastructure gap / unmappable) + any propagate-emitted mock/stub
  or TODO-skeleton, declared as a tracked gap.
- Standing rule, verbatim from Allium: **never weaken a generated test to make
  it pass** — the fix goes through the orchestrator's `/tend` + re-`/propagate`.

**`/allium <goal>` (the autonomous whole-loop driver) is NOT used inside the
build loop.** It announces-and-proceeds past the approval gates (to-prd's seam
check, to-issues' breakdown approval, tdd's plan approval), and its
`.allium-loop/` ledger is git-ignored so loop state can't travel to worktrees.
It remains fine for small standalone tasks outside grill→issues arcs. The
vendored conversation-compaction `/handoff` skill is unaffected by all of this.

### 5 · Prototype — answers route into the spec

The prototype's "capture the answer" step gains a destination: a locked decision
(calibration bands, a validated state model) is folded into the spec by the
orchestrator via `/tend` — as enums, `config` values, or `transitions` — and the
issue references the spec path instead of inlining a snippet. A **falsified**
design updates the spec too: a killed transition or refuted rule is as
load-bearing as a ratified one (same status as the negative results already
recorded in ADRs).

### 6 · TDD (subagent) — unchanged, plus generated-test rules

RED-first, one at a time, assert by reading the projection back, non-vacuity by
reverting — all unchanged. New: generated tests are **contract, not
suggestion**. Never edited to pass. A generated test green before implementing
is a finding to report, not a success.

### 7 · /inspect-orc — three repository-owned gates (discipline 13)

The Allium loop's internal verify is run by the same agent that implemented, in
the same context — it is the CLAIM. `/inspect-orc` is the falsification. The
vendored skill remains unchanged; canonical `AGENTS.md` supplies this overlay:

- **Spec-conformance sweep:** re-run `check` + `analyse` on touched specs
  yourself; judge by error-severity count.
- **`/weed` check-mode** over the slice's area; every divergence classified and
  orchestrator-confirmed, never silently resolved.
- **Obligation audit:** the coverage line survives into the slice report;
  uncovered obligations carry reasons; propagate-emitted mocks/stubs are tracked
  gaps (discipline 3 — no mocks inside a "done" claim); confirm no subagent
  `.allium` edits and no weakened generated tests (diff against propagate's
  output).

### 8 · Acceptance live-proof + merge gate

The final orchestrator SOLO slice runs the whole-spec integration pass (§3) in
addition to the live proof. The cross-repo merge/pin-bump gate adds: spec changes
travel with the engine merge; a consuming repo whose components are unspecced
schedules its `/distill` at merge time.

## Friction ledger (why each rule exists)

| # | Friction (measured, not hypothetical) | Resolution above |
|---|---|---|
| 1 | Spec-file ownership undefined across parallel slices (tend/weed assume single writer; ledger is per-goal and git-ignored) | Orchestrator-only spec writes; excerpts travel in handoffs |
| 2 | Bulk propagate = all-tests-first, colliding with /tdd's anti-horizontal rule | Propagate per-slice; subagent implements vertically in order |
| 3 | check/analyse gate placement unstated; slicing an unsound spec yields unconvergeable AFK issues | analyse clean before /to-issues; findings drive HITL typing |
| 4 | Open questions have three homes (spec declarations, loop ledger, HITL slices) with no crosswalk | HITL slices back-reference the spec `open question`; landing tends it away |
| 5 | Allium verify is self-reported; propagate parks obligations after 2 attempts and emits mock/TODO stubs — silent-cap and false-green territory | Discipline 13: coverage line + tracked gaps survive into the slice report; inspect-orc re-runs everything |
| 6 | weed --update-code can widen a slice's diff into other slices' territory | Orchestrator-only; check-mode is the default inside arcs |
| 7 | The whole-spec integration pass has no owner in an issues workflow | Standing final slice, folded into the SOLO live proof |
| 8 | /handoff (vendored) writes to OS temp; .allium-loop ledger is git-ignored — neither travels to worktrees | The issue + handoff-brief + inspect report remain the durable state carriers; the autonomous driver stays outside the loop |
| 9 | Two coverage ledgers (acceptance criteria vs spec obligations), unreconciled | Obligation IDs listed per slice; inspect step 4 verifies both |
| 10 | Two vocabulary authorities (CONTEXT.md vs the spec) | CONTEXT.md owns names; same-session /tend propagates renames |
| 11 | /allium announce-and-proceed bypasses the loop's HITL approval gates | Autonomous driver excluded from the build loop |
| 12 | "No snippets in issues/PRDs" vs the spec as the decision-encoding artifact | Prototype answers land in the spec via /tend; issues cite the spec path |

## Worked micro-example (CJ-arc shapes, hypothetical spec layer)

Had the coding-judge arc run spec-integrated: the WS-5 measured wall (harvest
blocked at 0.589 < 0.8 under the chat rubric) triggers the backbone, whose
`## Spec impact` names `evaluation.allium`'s judge/rubric entities. The grill
resolves Q1–Q6; at grill-end the orchestrator tends in the outcome-judge rule
set (discrete bands, verification-cap-at-3 as an invariant, the honesty floor) —
ADR 0019 still records *why* per-node judging and replay were rejected. `analyse`
flags the unreached escalation path → that becomes the CJ-5 HITL slice,
back-referencing the spec's open question on grounding evidence. `allium plan`
emits obligations; CJ-1's slice lists
`rule.FileChangeApplied-carries-diff` + `surface.command-executed`; the CJ-1
handoff's RED list opens with the two propagate-generated tests the orchestrator
confirmed failing. CJ-5b's diagnose handoff reports its finding as a proposed
classification (`code bug: judge fired on :blocked completion`) rather than
editing the spec. The arc's final slice runs the whole-spec pass: full weed +
cross-entity tests + convergence check, inside the existing SOLO live proof.

## Operational notes

- `allium 3.5.2` installed via `brew tap juxt/allium` (tap requires
  `brew trust juxt/allium` once). Subcommands: check, analyse, parse, plan,
  model.
- Claude-visibility: the vendored skills live in `.agents/skills/` (Cameron's
  harness); Claude Code reads `.claude/skills/` — bridged by relative symlinks
  (allium, distill, elicit, propagate, tend, weed), locally git-excluded via
  `.git/info/exclude`. New checkouts/worktrees need the same six symlinks until
  this is settled upstream with Cameron.
- The exit-code gotcha, one more time: `allium check` exits 1 on warnings.
  Verdicts come from counting `"severity": "error"` entries, never from `$?`.
