# SIO-1 — Current structured-output contract evaluation

**Type:** HITL prototype and dependency decision — independently inspected  
**Blocked by:** UP-1 independently inspected  
**Blocks:** EV-4Q and EV-15

## Parent

[`ontology-evolution-contract.md`](../../prd/ontology-evolution-contract.md)

## What to evaluate

Evaluate current SIO main `0e5e635113dbd4b833b82effa92969f096f3de7c` against the ORC-main pin
`91e7d10090b7d4fd6e389425dbeb7ce411aea9af`. Determine whether truthful union prompt rendering, sibling description
preservation, and scalar-to-vector repair across marker, streaming, and function-call paths improve the ontology
Survey/Model/Extract boundary without weakening strict missing-field validation or replacing PF-2/PF-3 recursive
depth salvage.

This is a controlled prototype. Run it in an isolated dependency workspace first. The decision destination is the
orchestrator-owned SIO/LLM spec via `/tend`; only a ratified pin is then applied to the shared branch. Current SIO has
no release/tag or independently visible CI result, so commit messages alone cannot satisfy acceptance.

## Acceptance criteria

- [x] SIO and ORC LLM/structured-output suites pass at the candidate SHA.
- [x] Marker, streaming, and function-call paths are tested with the same nullable union and scalar-for-vector cases.
- [x] `:map-of`, nested map/vector, schema descriptions, ref inlining, and strict missing-field rejection remain
      behaviorally equivalent or improve with an explicit ratified difference.
- [x] PF-2/PF-3 tests prove singleton wrapping does not replace recursive element-depth and final-map-field salvage.
- [x] Survey, Model, and Extract focused suites pass against the candidate.
- [x] Any provider-live claim is measured through a real configured provider; otherwise it is explicitly deferred to
      EV-15 and not inferred from deterministic fixtures.
- [x] The ratified and falsified decisions are incorporated by the orchestrator with `/tend`, then check/analyse and
      obligation planning are rerun before EV-4Q propagation.

## Prototype decision

Qualified accept of exact SIO pin `0e5e635113dbd4b833b82effa92969f096f3de7c`. Against baseline
`91e7d10090b7d4fd6e389425dbeb7ce411aea9af`, the identical deterministic probe moved from 5 failures to green while
the SIO, LLM, strict normalization, PF-2/PF-3, Survey, Model, and Extract suites remained green. The selected behavior
is tended into `specs/llm.allium`; provider-live behavior remains deferred to EV-15. The controlled ORC comparison used
an isolated snapshot of the current uncommitted feature source with only the SIO SHA varied, so it is not reproducible
from one committed ORC SHA; the implementation handoff therefore re-runs the same contract in the shared tree.

Independent inspection found and repaired one pre-existing boundary bug before accepting the pin: a provider response
containing only the completion marker was synthesized by SIO's useful one-string fallback as an empty required string.
ORC now distinguishes an absent field marker from an explicitly authored empty field at the shared blocking/streaming
validation seam. Nonempty unmarked prose and explicitly marker-authored empty strings remain valid. DET-E2E-154, the
LLM brick, strict normalization, PF-2/PF-3, and focused Survey/Model/Extract suites are green. Allium check/analyse
remain at one accepted LLM warning and zero findings. The two claimed signatures are covered; provider-live remains
the EV-15 intentional gap.

## Blocked by

- UP-1 — current ORC main reconciliation, landed and independently inspected.

## Handoff cadence

Do not write a dependency-bump implementation handoff in advance. First run the isolated prototype and capture its
answer. If the candidate is accepted, the orchestrator tends the relevant spec obligations, records the exact pin,
and only then writes a fresh handoff from the real integrated ORC/SIO APIs. If rejected, retain the ORC-main pin and
record the falsified candidate; EV-15 must test the pin actually selected.

## Do NOT touch

- `specs/*.allium` from a subagent.
- PF-2/PF-3 tests, strict ORC output validation, or provider-failure evidence merely to accommodate the candidate.
- LiteLLM beyond the ORC-main pin; its current upstream history is divergent and was not approved for this slice.
- Git staging, commits, pushes, deployments, or unrelated dirty files.

## Report back

- Exact candidate/base SHAs and ancestry.
- RED/GREEN commands and totals for every parsing path and ontology consumer suite.
- Divergences classified as **spec bug**, **code bug**, **aspirational design**, or **intentional gap**.
- A pin recommendation with evidence, plus every mock, provider-live gap, harness limitation, and misstep.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
