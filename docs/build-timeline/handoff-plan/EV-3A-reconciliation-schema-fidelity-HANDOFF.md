# EV-3A handoff — reconciliation schema fidelity

## Status

Independent `/inspect-orc` stopped EV-3 on a real published-pipeline defect. The protected fake-delegate contracts
are green, but the actual code-node write boundary rejects every valid nonempty Carry-forward ledger after
reconciliation normalizes SIO strings to domain keywords. This prerequisite repair must land and be independently
re-inspected before EV-3 can resume its pre-Extract keying audit.

## Read first

Read completely: `AGENTS.md`, `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`,
`docs/ORC-PRINCIPLES.md`, the EV-3 issue and continuation handoff, `specs/ontology.allium` Carry-forward section,
`core/model_subbehavior.clj`, `core/central_evolver.clj`, and the protected test below. Read the local `/tdd` skill.

## Protected RED

`components/ontology/test/ai/obney/orc/ontology/ev3_reconciliation_schema_inspection_test.clj`

Hash: `6e9bd6a8aa613a9f3f2bea47b5f9561b8b9464582a37ec7873a7327507cee97a`

It runs the actual registered/published Model→reconcile→condition→Extract pipeline through ORC and Grain. A valid
Model string decision `"keep"` becomes canonical `:keep` in reconciliation, then fails the blackboard write schema:

```text
1 test / 2 assertions / 2 failures / 0 errors
Blackboard schema validation failed for :carry-forward-decisions:
  [{:decision ["should be either \"keep\", \"update\", \"retire\" or \"uncertain\""]}]
```

Extract count is zero because execution fails at the reconciliation code node.

## Exact change and TDD cycle

1. Reproduce the unchanged protected RED.
2. Make the smallest schema/normalization correction so the Model/SIO boundary accepts its authored string enum and
   the deterministic reconciliation boundary may write canonical keyword decisions through the same declared
   blackboard key. Preserve closed rows and the exact four enum values; do not widen to arbitrary string/keyword.
3. Rerun the protected test GREEN: success and Extract exactly once.
4. Re-run all EV-3 protected namespaces, Model structured-output tests, registered pipeline tests, and ontology brick.
5. Report exact counts, projection/event evidence, hashes, diff hygiene, and missteps. Do not claim EV-3 acceptance;
   the orchestrator must re-run `/inspect-orc`, including the still-open pre-Extract keying-order attack.

## Do NOT touch

- `specs/*.allium`, docs, ledgers, issues, ADRs, glossary.
- The protected RED or any other generated/inspection EV-3 test.
- EV-1/EV-2 commands, ORC engine, SIO library, canonical-root EV-14, R-inject/harvesting, behavior-memory Ontology.
- Staging, commit, push, deploy, cleanup, unrelated dirty work.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Use real registered/published ORC behavior and Grain projections; no bare appends. Preserve `:reasoning` first,
tenant authorization, exact output without truncation, and the goal-specific Ontology boundary. No commit/stage/deploy.
