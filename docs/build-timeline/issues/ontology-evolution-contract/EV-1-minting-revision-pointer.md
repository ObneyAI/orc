# EV-1 — Minting-revision pointer

**Type:** AFK
**Blocked by:** None — can start immediately.

## Parent

[`ontology-evolution-contract.md`](../../prd/ontology-evolution-contract.md)

## Source of truth

[`specs/ontology.allium`](../../../../specs/ontology.allium), specifically `Concept`,
`MintResolvedConceptWithRevision`, and `EvolutionMintingRevisionIsImmutableAndDirect`.

## What to build

Complete the narrow identity path in which a resolved draft is committed through the public
ontology boundary and the resulting projected Concept directly identifies the accepted Model-spec
revision that minted it. The pointer is immutable lineage, not a copied Model-spec body. A caller
must be able to start from the persisted Concept and read back the governing revision, including its
Declared grain and Identity keying scheme, while concepts minted under later revisions retain their
own provenance. Legacy Concepts with genuinely unknown provenance remain unknown; do not guess.

## Acceptance criteria

- [x] Committing a resolved draft through the public command path emits a schema-valid event and the
      projected Concept contains the exact accepted Minting revision.
- [x] Reading the Concept projection and then its revision recovers the governing Identity keying
      scheme and Declared grain without copying the full Model-spec onto the Concept.
- [x] A draft that is unresolved, belongs to another ontology, or names a revision for another Source
      is rejected without landing a Concept.
- [x] Later Model-spec revisions do not rewrite the Minting revision of already landed Concepts.
- [x] Legacy unknown provenance remains explicitly absent and is never inferred.
- [x] The generated obligation tests and focused ontology tests pass, and the proof reads the
      projection back rather than trusting a command return value.

## Spec obligations covered

Exactly **5** stable obligations from `allium plan specs/ontology.allium`:

- `entity-fields.Concept`
- `rule-success.MintResolvedConceptWithRevision`
- `rule-failure.MintResolvedConceptWithRevision.2`
- `rule-failure.MintResolvedConceptWithRevision.3`
- `invariant.EvolutionMintingRevisionIsImmutableAndDirect`

## Prototype cadence

No prototype. The direct immutable pointer and its ownership are ratified in the spec; this slice is
a public command/event/projection tracer bullet, not an unresolved state- or data-shape question. If
implementation evidence falsifies that premise, stop and report it. The orchestrator decides whether
a focused prototype is then warranted and uses `/tend` to capture either the locked or falsified
decision before re-propagating.

## Handoff dependency and dispatch gate

This slice is unblocked, but its handoff is not ready merely because this issue exists. The
orchestrator first runs `/propagate` against only the five currently owned obligations above, maps existing coverage,
and confirms every newly generated contract test is genuinely RED. The handoff is then written from
today's real public signatures and includes the relevant Allium excerpt verbatim, the observed RED
tests as the ordered TDD cycle list, the read-first list, and the orchestrator's live-QA plan.

If a generated test is already green, investigate whether the behavior is already covered or the test
is vacuous before dispatch. Never carry an unexplained false green into the handoff.

## TDD and `/inspect-orc` stage gate

The subagent implements one generated RED test at a time: RED → minimal GREEN → read the projection
back → refactor while green → next test. Generated tests are contract and must never be weakened,
deleted, skipped, over-mocked, or narrowed merely to pass.

After report-back, the orchestrator independently runs `/inspect-orc` before EV-1 can unblock EV-3:
re-run the proof, re-read the diff, attack the acceptance criteria, verify real Grain
command → event → projection behavior, run `/weed` in check mode with every divergence classified,
re-run `allium check` and `allium analyse` against `specs/COVERAGE.md`, audit all five obligations,
and confirm no generated test or `.allium` file changed.

## Do NOT touch

- `specs/*.allium` — report divergences; the orchestrator is the only spec writer.
- `components/ontology/CONTEXT.md` or ontology ADRs.
- EV-2 or later slices' territory, including Keying proposal, Carry-forward, canonical Evolution
  execution, lifecycle, budgets, extraction attempts, review, retrieval, SHACL, and RDF export.
- Existing generated tests except to add the scoped RED tests supplied in the handoff; never weaken
  their assertions.

## Report back

- The exact tests and live/public probes run, including proof that the expected suites actually ran.
- The line `5 obligations, M covered, K uncovered`, with a reason for every uncovered obligation.
- Every generated mock, stub, TODO, skeleton, skip, or infrastructure gap as a tracked gap—not inside
  a done claim.
- Every observed divergence classified as **spec bug**, **code bug**, **aspirational design**, or
  **intentional gap**.
- Projection readback evidence for the Concept → Minting revision → identity/grain chain.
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
