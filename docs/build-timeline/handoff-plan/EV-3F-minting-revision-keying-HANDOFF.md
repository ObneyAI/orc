# EV-3F handoff — landed keying from Minting revisions

## Status

EV-3E made landed type existence server-owned. Final `/inspect-orc` found the remaining semantic defect: the gate
pairs that graph fact with the latest Source Model-spec revision, not the immutable Minting revision on the landed
concept. If Account was minted under revision 1 key `[account id]`, revision 2 later says `[email]`, and Model keeps
revision 2, the current gate permits Extract even though the landed concept remains keyed by revision 1.

## Read first

Read completely: `AGENTS.md`, onboarding memory, ORC principles, `/tdd`, EV-1 and EV-3 through EV-3E issues/handoffs,
the MintingRevisionPointer and landed-keying obligations in `specs/ontology.allium`, ADR-0002, concept/revision read
models and public interfaces, vocabulary-binding keying comparison, central evolver, and protected RED.

## Protected RED

`components/ontology/test/ai/obney/orc/ontology/ev3_landed_minting_revision_inspection_test.clj`

SHA-256 `4eb941cf1a8514722d31d2c831552683335240e5cb2f1831265ddf8a6be244b6`.

Reproduced twice: 1 test / 8 assertions / 3 failures. Actual success, no conflict, Extract 1; expected rev1→rev2
landed-keying refusal and Extract 0.

## Vertical cycles

1. Verify hash and reproduce RED unchanged.
2. Resolve the landed keying evidence for the addressed ontology from real landed concepts' `:minting-revision-id`
   pointers and the corresponding immutable EV-1 revision bodies. Do not substitute the latest Source revision.
3. Feed a deterministic, explicit landed-keying baseline into the published pre-Extract reconciliation and outer
   verdict. The protected stale-history case must GREEN with rev1 evidence, refusal, Extract 0, no EV-2 proposal.
4. Add one public tracer at a time for: multiple concepts of one type under the same revision; concepts of different
   types/revisions; missing Minting pointer (must fail closed or be explicitly classified by the existing contract);
   missing referenced revision; and contradictory landed revisions for one type. Stop if the last three outcomes are
   not specified—do not invent conflict precedence or migration semantics.
5. Prove current Source revision remains the offered Model prior while Minting revision independently governs landed
   identity. These are distinct facts and must never overwrite each other.
6. Preserve first-pass/no-concept and legacy no-pass behavior. Run cumulative EV-1/2/3, IK/refusal/read-model/model/
   pipeline suites, ontology brick, poly check, hashes/diff/JVM hygiene.

This is not behavior-memory or R-inject work. Do not broaden into migration/retraction, EV-14, or a new ontology.

## Do NOT touch

`specs/*.allium`, docs/ledgers/issues/ADR/glossary, protected tests, ORC/SIO, EV14, R-inject/harvesting,
behavior-memory ontology/routing, unrelated dirty work. No stage/commit/deploy.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Use real Grain commands/events/projections. Report exact revision IDs/bodies, concept evidence, RED/GREEN, Extract and
fact projections, unresolved semantic cases, missteps and obligation coverage. No EV-3 acceptance claim.
