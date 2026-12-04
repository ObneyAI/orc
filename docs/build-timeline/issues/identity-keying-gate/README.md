# Identity keying gate + Carry-forward — slice index and loop cadence

Arc source of truth: `../../prd/identity-keying-gate-and-carry-forward.md` ·
`components/ontology/docs/adr/0002-identity-keying-is-gated-and-landed-keying-is-immutable.md` ·
`specs/ontology.allium` · grill log `../../grill-sessions/identity-stability-keying-gate.md`.

LOCAL — never staged, never published to an external tracker.

## The slices

| # | Slice | Type | Blocked by |
|---|---|---|---|
| IK-1 | [Model-spec revision persistence](IK-1-model-spec-revision-persistence.md) | AFK · **/prototype first** | none |
| IK-2 | [Concept → minting revision pointer](IK-2-concept-minting-revision-pointer.md) | AFK | IK-1 |
| IK-3a | [The keying gate](IK-3a-keying-gate.md) — **keystone** | AFK | none |
| IK-3b | [Keying proposal](IK-3b-keying-proposal.md) | AFK | IK-3a |
| IK-4 | [Landed-keying immutability](IK-4-landed-keying-immutability.md) | AFK | IK-3a |
| IK-5 | [Carry-forward + abstain](IK-5-carry-forward.md) | AFK | IK-1, IK-3a |
| IK-6 | [Whole-spec integration + live proof](IK-6-whole-spec-integration-and-live-proof.md) | **SOLO** | all |

```
IK-1  persistence  ─┐   (these two can run in parallel)
IK-3a gate         ─┘
  │        │
  │        ├─→ IK-3b  proposal
  │        └─→ IK-4   immutability
  ├─→ IK-2  revision pointer
  └────────┬─→ IK-5   carry-forward
           └─→ IK-6   integration + live proof (SOLO)
```

No HITL slice: all three surviving spec `open question` declarations
(Landing-gate obligation, fragmentation in the exit gate, hand-rolled fan-out)
are **outside** this arc.

## Obligation coverage ledger (no silent caps)

`allium plan` surfaces **27** obligations touching this arc's vocabulary.
**25 are claimed** by exactly one slice each — verified, no duplicates.

**2 are deliberately NOT in this arc**, with reasons:

| Obligation | Why not here |
|---|---|
| `entity-fields.TreatmentProposal` | Belongs to the subordination / reference-signal feature (container role and treatment), already built and specified. Untouched by the keying gate. |
| `value-equality.TreatmentProposal` | Same feature, same reason. |

An earlier draft of this arc quoted "24 obligations" — that count both
over-counted (it swept in the two `TreatmentProposal` entries above) and
under-counted (it missed `entity-fields.IdentityKeyingScheme`,
`entity-fields.DeclaredGrain` and `value-equality.DeclaredGrain`, now claimed by
IK-3a and IK-1). The ledger above is the corrected one; `/inspect-orc` audits
against it, not against the prose.

## Wave plan

- **Wave 1 (parallel):** IK-1 and IK-3a. They share no files and neither blocks
  the other — IK-3a needs only the vocabulary and the proposed spec; IK-1 is a
  pure side-channel. Two agents, isolated worktrees.
- **Wave 2 (parallel, after wave 1 is inspected):** IK-2 (needs IK-1), IK-3b and
  IK-4 (both need IK-3a).
- **Wave 3:** IK-5 (needs both wave-1 slices landed and inspected).
- **Wave 4:** IK-6, orchestrator solo.

## The loop, per slice

For every AFK slice, in this order — no step skipped:

1. **`/propagate` scoped to that slice's obligations** — per-slice, never bulk
   per-spec. Bulk generation would produce all-tests-first, which collides with
   the one-test-at-a-time vertical rule.
2. **Confirm the generated tests are RED.** A generated test green *before*
   implementation is a finding — already-covered or vacuous. Resolve it before
   dispatch; never carry it in.
3. **Write the handoff brief** (see cadence rule below), seeding its TDD cycle
   list with those RED tests plus hand-authored cycles.
4. **Dispatch** to a fresh agent in an isolated worktree.
5. **`/inspect-orc` on the main thread — never skipped.** Re-run the proof
   yourself, re-read the diff, try to break it. Plus the three spec gates:
   spec-conformance (`check`/`analyse` re-run, judged by error-severity count),
   `/weed` check-mode with every divergence classified, and the obligation audit
   (the `N obligations, M covered, K uncovered` line must survive into the slice
   report with a reason per uncovered).
6. Only then mark done and dispatch the next.

## Handoff cadence — the rule that governs it

**Handoffs are NOT pre-written.** A slice's handoff brief is crafted only *after*
its blocker has landed **and been inspected**, from the blocker's **real produced
signatures**. Pre-writing a brief against an API that does not exist yet bakes in
a guess, and the subagent then implements the guess.

So the cadence is:

| When | What gets written |
|---|---|
| Now | IK-1 and IK-3a handoffs — both are unblocked, so their briefs can be written against today's real code |
| After IK-1 lands + is inspected | IK-2 and (with IK-3a) IK-5 briefs, written against IK-1's real revision/projection API |
| After IK-3a lands + is inspected | IK-3b and IK-4 briefs, written against IK-3a's real gate/re-ask signatures |
| After all land | IK-6 is orchestrator-solo — a checklist, not a dispatch brief |

Every brief carries: a read-first list, the exact change, the TDD cycle list
(propagate's RED tests first), a "do NOT touch" including `specs/*.allium`, the
live QA the orchestrator will run, the **relevant spec excerpt verbatim** (briefs
are self-contained — subagents never dereference `specs/`), and the disciplines
block verbatim.

## Where /prototype fires, and why

**IK-1 only.** Prototype the persisted body shape before implementing: what a
revision carries, how a Declared grain is represented inside it, where the caps
apply. An event body is a contract, and a shape pins it more precisely than prose
can. Precedent in this repo: the resolve-identity-then-commit core and the
reconcile-observability evidence shape were both prototyped first for exactly
this reason. The prototype's answer is folded into the spec by the orchestrator
via `/tend`, and the issue then cites the spec rather than inlining a snippet — a
**falsified** shape is as load-bearing as a ratified one.

No other slice needs one: IK-3a/3b/4 extend an existing ratified mechanism whose
shape is already settled, IK-2 is a pointer, and IK-5's open question is prompt
design rather than a data shape.

## Standing rules for this arc

- **The orchestrator is the only spec writer.** Subagents report proposed
  divergence classifications; they never edit `.allium`.
- **Never weaken a generated test to make it pass** — fix the spec, re-propagate.
- **`/weed --update-code` is orchestrator-only**; check-mode is the default inside
  the arc, since an update can widen a slice's diff into another slice's territory.
- The autonomous `/allium <goal>` driver stays **out** of this loop — it announces
  and proceeds past the approval gates.
- Gate with `clj -M:poly test brick:ontology` from the repo root, and assert the
  suite **actually ran** (namespace count > 0 + completion marker). Zero output is
  a harness fault, never a pass.
