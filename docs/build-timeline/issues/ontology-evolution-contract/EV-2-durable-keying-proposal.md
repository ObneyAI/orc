# EV-2 — Durable Keying proposal

**Type:** AFK — inspected
**Blocked by:** EV-4 — the canonical Evolver-run and Source-pass producer must land and pass independent inspection first.

## Parent

[`ontology-evolution-contract.md`](../../prd/ontology-evolution-contract.md)

## Source of truth

[`specs/ontology.allium`](../../../../specs/ontology.allium), specifically `KeyingProposal` and
`RecordKeyingProposal`.

## What to build

Complete the public Source-pass path for an explicit, justified Keying proposal. When the Model
deliberately disagrees with the discovered vocabulary's Identity keying scheme, the system records
the proposal on the projected Source pass and surfaces its entity type, proposed scheme, and
justification. This is an auditable exception request, not implicit permission: a bare mismatch must
remain on the existing re-ask/refusal path, and a proposal must never be inferred by fuzzy matching.

## Acceptance criteria

- [x] Submitting an explicit justified Keying proposal through the public command path records it on
      the correct tenant-, ontology-, run-, and Source-scoped projection.
- [x] Projection readback exposes the entity type, complete proposed Identity keying scheme, and
      justification, and indicates that the proposal was surfaced.
- [x] Structurally equal proposals compare as equal and keying-field declaration order does not invent
      a different scheme.
- [x] A bare keying mismatch without an explicit justified proposal still follows the existing
      re-ask/refusal contract.
- [x] No proposal is silently accepted, fabricated, fuzzy-matched, or inferred from a mismatch.
- [x] Generated obligation tests and the focused ontology tests pass with proof that the suites
      actually ran.

## Spec obligations covered

Exactly **3** stable obligations from `allium plan specs/ontology.allium`:

- `value-equality.KeyingProposal`
- `entity-fields.KeyingProposal`
- `rule-success.RecordKeyingProposal`

## Prototype cadence

No prototype. The proposal value shape and explicit-vs-bare-disagreement distinction are already
specified. If the real command/event/projection seam exposes an unresolved shape decision, stop and
report it; the orchestrator alone decides whether to prototype, then captures a locked or falsified
answer in the spec with `/tend` before re-propagating.

## Handoff dependency and dispatch gate

After EV-4 exposes the real public Source-pass command/projection seam and passes independent inspection, the orchestrator runs `/propagate` against
only the three obligations above, maps any durable existing coverage, and confirms every newly
generated test is RED for the missing behavior. The brief is written from current real signatures and
contains the relevant spec excerpt verbatim, the RED tests as the ordered TDD cycle list, read-first
material, do-not-touch boundaries, and the orchestrator's live-QA plan.

An already-green generated test is a finding to investigate for existing coverage or vacuity before
dispatch, never a success to wave through.

## TDD and `/inspect-orc` stage gate

The subagent takes one RED test through minimal GREEN and projection readback before starting the next.
Generated tests are part of the contract and cannot be weakened, skipped, deleted, over-mocked, or
narrowed merely to pass.

After report-back, the orchestrator independently runs `/inspect-orc` before EV-2 can unblock EV-3:
re-run and break the proof, inspect the actual diff, read the proposal projection, regression-probe the
bare-disagreement path, run `/weed` in check mode and classify every divergence, re-run `allium check`
and `allium analyse` against the recorded baseline, audit all three obligations, and confirm the
subagent changed neither generated contracts nor `.allium` files.

## Do NOT touch

- `specs/*.allium` — report divergences; the orchestrator is the only spec writer.
- `components/ontology/CONTEXT.md` or ontology ADRs.
- EV-1 or later slices' territory, including Concept Minting-revision lineage, Carry-forward,
  canonical Evolution execution, lifecycle, budgets, extraction attempts, review, retrieval, SHACL,
  and RDF export.
- Generated tests supplied in the handoff except to implement against them; never weaken them.

## Report back

- Exact tests and public/live probes run, including evidence the expected suites actually executed.
- The line `3 obligations, M covered, K uncovered`, with a reason for every uncovered obligation.
- Every generated mock, stub, TODO, skeleton, skip, or infrastructure gap as a tracked gap.
- Every divergence classified as **spec bug**, **code bug**, **aspirational design**, or
  **intentional gap**.
- Projection readback evidence for the recorded and surfaced proposal and the guarded bare-mismatch
  path.
- Mis-steps and anything that could not be independently verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific, equally binding:

- Use real Grain commands, schema-valid events, and projection readback; no bare event-store appends.
- Keep every direct event-store operation tenant-scoped and every adapter-exposed command/query
  deny-by-default with an explicit authorization predicate.
- Gate with the smallest relevant test command and then the appropriate Polylith sweep; verify
  namespace/test counts rather than accepting empty output.
- Commit, stage, deploy, or publish only when explicitly asked.

## Inspected result

The authorized public boundary now records one closed, schema-valid
`:ontology/keying-proposal-recorded` event and projects the complete proposal only onto the addressed
tenant-scoped Source pass. The command derives the Ontology and Evolution-run identities from that pass instead of
trusting caller-supplied scope. The public wrapper rejects a missing tenant before projection access; cross-tenant
and unknown-pass requests return not-found without mutation. Closed proposal schemas reject bare mismatch-shaped,
empty-field, missing-justification, and unknown-key payloads.

The generated contract and adversarial inspection tests pass at 4 tests/32 assertions. The focused EV-2,
identity-gate, refusal, and guard matrix passes at 34 tests/141 assertions. The complete ontology brick passes in
3m47s; Polylith check reports only established warnings 205/207. `allium check` retains its expected non-zero exit
for warnings, while both check and analyse report the recorded 12-spec baseline of 171 diagnostics (31 warnings,
140 information), zero errors, and zero process findings. Protected generated tests and `specs/ontology.allium`
retain their pre-dispatch hashes.

Inspection found and repaired one code bug: a tenantless public call reached the Source-pass lookup and returned
not-found instead of failing authorization. It also exposed three stale ontology test fixtures that asserted the
pre-EV-4Q condition shape; those fixtures now assert the canonical nested `:check :on-fail` representation. No
production condition behavior changed.

The existing Model workflow still has no explicit Keying-proposal producer. That is an **aspirational design** gap,
not silently claimed by this slice: EV-2 establishes the durable public fact boundary, while later composition/live
slices must route a deliberate Model disagreement into it. A bare mismatch remains on the existing re-ask/refusal
path. **3 obligations, 3 covered, 0 uncovered.**
