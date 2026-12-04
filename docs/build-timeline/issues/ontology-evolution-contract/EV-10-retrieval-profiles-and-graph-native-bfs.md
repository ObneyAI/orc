# EV-10 — Retrieval profiles and graph-native BFS

**Type:** AFK  
**Blocked by:** EV-4  
**Status:** ready only after the blocker lands and is independently inspected.

## Parent

[PRD — one durable ontology Evolution workflow](../../prd/ontology-evolution-contract.md)

## Source of truth

[`specs/ontology.allium`](../../../../specs/ontology.allium) is the behavioral source of truth, especially `RetrievalSignalDeclaration`, `RetrievalProfile`, `RetrieveEvolutionContext`, `SurfaceOptionalRetrievalDegradation`, `FailOnMissingMandatoryRetrievalSignal`, and `DefaultProfileIncludesGraphAndRequiredStages`.

## What to build end-to-end

Accept an explicit Retrieval profile at the canonical `run-evolution!` boundary and persist it on the Evolution run. Every Evolution retrieval begins with ontology-scoped graph BFS and fuses it, using the existing retrieval contract, with every available declared lexical, embedding, or ColBERT signal. The default profile must include `graph_bfs` and the required Evolution stages.

When a declared optional signal is unavailable, record the degraded signal and continue without claiming it contributed. When a mandatory signal is unavailable, fail the run durably and honestly. Prove ontology isolation and fused behavior through public retrieval plus Grain projection readback; graph BFS is a first-class signal, not a synonym for the whole retrieval system.

## Acceptance criteria

- [ ] `run-evolution!` accepts and persists a Retrieval profile whose signal declarations distinguish mandatory from optional capabilities.
- [ ] The default profile includes `graph_bfs` and all mandatory stages named by the spec.
- [ ] Evolution retrieval always performs BFS scoped to the run's ontology and cannot return a colliding Concept from another ontology or tenant.
- [ ] Results fuse ontology-scoped graph candidates with every available declared signal and apply the requested positive result limit.
- [ ] An unavailable optional signal is added to `degraded_signals`, emits durable degradation evidence, and does not appear as a contributing success.
- [ ] An unavailable mandatory signal terminates the run as failed with the required terminal reason and no false retrieval-success claim.
- [ ] Tests exercise the public Evolution/retrieval boundaries and read the stored Retrieval profile, degradation/failure state, and returned scoped results back from projections.

## Spec obligations covered

Exactly **14** stable obligations from `allium plan specs/ontology.allium`:

- `enum-comparable.RetrievalSignal`
- `enum-comparable.CapabilityRequirement`
- `value-equality.RetrievalSignalDeclaration`
- `entity-fields.RetrievalSignalDeclaration`
- `value-equality.RetrievalProfile`
- `entity-fields.RetrievalProfile`
- `rule-success.RetrieveEvolutionContext`
- `rule-failure.RetrieveEvolutionContext.1`
- `rule-failure.RetrieveEvolutionContext.2`
- `rule-success.SurfaceOptionalRetrievalDegradation`
- `rule-failure.SurfaceOptionalRetrievalDegradation.1`
- `rule-success.FailOnMissingMandatoryRetrievalSignal`
- `rule-failure.FailOnMissingMandatoryRetrievalSignal.1`
- `invariant.DefaultProfileIncludesGraphAndRequiredStages`

## Prototype decision and cadence

No per-slice prototype. Ontology-scoped BFS as a first-class signal, profile declaration, RRF fusion, and mandatory/optional degradation behavior are ratified and use existing retrieval/projection seams. EV-4 supplies the canonical run and tenant/ontology scope. If implementation reveals that an advertised signal cannot state or prove availability, stop and classify the capability mismatch; do not silently drop it or invent a private profile.

## Handoff dependency and dispatch gate

Do not prewrite this blocked slice's handoff. After EV-4 has landed and been independently inspected, the orchestrator must run `/propagate` for only the obligation IDs above, confirm the first generated public-boundary test is genuinely RED, and only then write the implementation brief from EV-4's real produced signatures. The brief must contain a read-first list, exact change, one-test-at-a-time TDD cycle list, do-not-touch list, live-QA plan, these disciplines verbatim, and the dependency rule.

## TDD and `/inspect-orc` stage gate

Implement one public behavior at a time: persist profile/defaults, ontology-scoped BFS, fuse one additional available signal, optional degradation, then mandatory failure. RED → minimum GREEN → refactor for each tracer. After dispatched work, the orchestrator must run `/inspect-orc`, create colliding ontology/tenant fixtures, remove optional and mandatory capabilities in turn, inspect events/projections, and verify signal provenance in returned results. Do not commit before independent inspection, and commit only when explicitly asked.

## Do NOT touch

- Do not edit `specs/*.allium`; ambiguity or mismatch returns to the grill/tend loop.
- Do not treat graph BFS as the whole retrieval system or demote it to an indexing aid.
- Do not widen ontology or tenant scope to obtain results.
- Do not silently ignore unavailable declared signals or claim degraded signals contributed.
- Do not tune retrieval weights/models or change SHACL, RDF, identity, budgets, CQ interventions, or legacy builders in this slice.

## Report back

- Report the exact tests and live/public probes run, including proof that the expected suites actually ran.
- Include the line `14 obligations, M covered, K uncovered`, with a reason for every uncovered obligation.
- Report every generated mock, stub, TODO, skeleton, skip, or infrastructure gap.
- Classify every divergence as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- Include persisted profile/degradation/failure evidence and scoped results with signal provenance.
- Include this coverage-ledger line for the orchestrator to apply when verified: `EV-10 — Retrieval profiles and graph-native BFS: <implemented/partial/blocked>; 14 obligations, M covered, K uncovered; ontology/tenant-scoped BFS + declared-signal degradation read back <yes/no>.`
- Report mis-steps and anything not independently verified.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify both projections and returned values; preserve generated tests; do not commit, stage, or deploy unless asked.
