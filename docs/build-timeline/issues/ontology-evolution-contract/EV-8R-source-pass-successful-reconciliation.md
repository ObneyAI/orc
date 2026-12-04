# EV-8R — SourcePass successful reconciliation

**Type:** AFK  
**Status:** seven behavioral obligations independently accepted; follow-on hardening remains tracked  
**Blocked by:** EV-8 — satisfied  
**Unblocks:** EV-5B no-unreconciled-Source classifiers, then EV-11

## Parent

[EV-8 — Draft quarantine and Review cases](EV-8-draft-quarantine-and-review-cases.md)

## What to build

Complete one SourcePass through its real public draft-reconciliation boundary.
After every authored occurrence has a durable terminal adjudication, a still-running
and pending pass with at least one accepted distinct Concept becomes `reconciled`.
Its counters expose unique evaluated draft occurrences and distinct committed
Concept identities.

A non-systemic quarantined occurrence is settled rather than latent landing work,
so it does not keep the SourcePass pending. Its open or correction-in-progress
Review case independently prevents the owning Evolver Run from claiming
`complete / goal-satisfied`. An all-quarantined or zero-concept pass never
reconciles, systemic malformedness wins, terminal Runs cannot be rewritten, and
retry/concurrency preserves one immutable account.

This behavior belongs at pass-wide draft settlement, after accepted contributions
and quarantines are known. `ExtractionWaveReconciled` proves only terminal
extraction-attempt accounting; the generic ADR-0005 window watermark lacks
Evolver Run and SourcePass ownership. Neither is the success boundary.

## Acceptance criteria

- [ ] Through public Grain/ORC operations, the last settlement of a multi-attempt
      SourcePass emits one schema-valid, tenant-scoped, pass-owned reconciliation
      fact; earlier attempt settlement leaves the pass pending.
- [ ] The public SourcePass projection changes from `pending / 0 / 0` to
      `reconciled / unique evaluated draft count / distinct accepted Concept
      count`, and rebuild produces the exact same projection.
- [ ] Multiple accepted contribution occurrences resolving to one Concept count
      once in `concepts_committed`.
- [x] Mixed accepted plus non-systemic quarantined occurrences reconcile the pass,
      while the open Review independently prevents successful whole-run exit.
- [ ] Empty/all-quarantined, systemic-malformation, refused, terminal, stale,
      replayed, cross-pass, cross-run, and cross-tenant paths cannot create or
      rewrite reconciliation state.
- [ ] The final append is command-owned and CAS-protected; no adapter readback,
      bare append, process-local lock, or caller-authored counts/outcome is used.
- [ ] Once independently inspected, regenerate the rejected MissingMandatoryStage
      failure tracer and blocked EV-5B classifiers from the real `reconciled` API.

## Spec obligations covered

Exactly seven stable obligations from `allium plan specs/ontology.allium`:

- `rule-success.ReconcileSettledSourcePassWithLandedConcepts`
- `rule-failure.ReconcileSettledSourcePassWithLandedConcepts.1`
- `rule-failure.ReconcileSettledSourcePassWithLandedConcepts.2`
- `rule-failure.ReconcileSettledSourcePassWithLandedConcepts.3`
- `rule-failure.ReconcileSettledSourcePassWithLandedConcepts.4`
- `rule-failure.CompleteEvolverRun.9`
- `invariant.CompleteRunHasNoOpenReview`

Current accounting: **7 obligations, 7 covered, 0 uncovered**. DET-E2E-228
accepts `rule-success.ReconcileSettledSourcePassWithLandedConcepts`; DET-E2E-230
accepts its non-running-Run failure `.1`; DET-E2E-231 accepts its zero-accepted-
Concept failure `.3`; DET-E2E-232 accepts systemic-malformation failure `.4`;
DET-E2E-233 accepts non-pending failure `.2` through exact replay.
DET-E2E-234 accepts the final `CompleteEvolverRun.9` Review guard and
`CompleteRunHasNoOpenReview` invariant through public whole-run classification.
Existing EV-8 and
EV-5B obligations receive no duplicate credit.

## Landed evidence

- DET-E2E-228 drives the accepted EV-8 public fixture and attempt-only
  reconciliation boundary. It proves the server returns and durably appends one
  draft, one Concept, one accepted contribution, and one SourcePass reconciliation
  in the same Grain transaction, then projects exactly `reconciled / 1 / 1`.
- The accepted RED was `22 pass / 13 fail`; implementation GREEN is `35 / 35`
  twice after hardening the history oracle. The first repeated inspection run
  exposed unrelated late `evolution-stage-completed` accounting in the run-wide
  delta; the corrected oracle scopes equality to the reconciliation-owning
  transaction and proves no other transaction owns any returned fact.
- The accepted EV-8 contract/adversarial surface remains `44 tests / 415
  assertions`; removing only the reconciliation reducer caused exactly one
  DET-E2E-228 failure before byte-exact restoration.
- Production hashes: commands
  `1acb72513503bd2ebd8f55d2607fbca6d49aa7f298ba74591dbcdbe87194b8fd`,
  read models `07ea2e0379cd20ceb5ebae5dcf0a89fefc26dce1379472bcfffccb2134434409`,
  schemas `dcadf9ecd42d0b0bb36470f47675e2dc5a70e25006c3d48109df40ce47d24e95`,
  and tracer `09572bc6216ba8fd908222bdd4469fbe18c59273c5a6d27e1fa92a5630e0fbe6`.
- Counts are derived from unique pass-owned drafts and distinct accepted Concept
  identities across durable facts plus the pending command batch. The new fact
  is included in frozen Producer-frontier coordinates. Mixed quarantine,
  multi-occurrence identity counting, zero-concept paths, and race/replay
  obligations remain deliberately uncovered.
- A wipeable reachability prototype tested the requested multi-occurrence
  distinct-Concept tracer against the real EV-8 minting rule and was deleted
  after capture. It falsified immediate reachability: every accepted draft now
  derives `concept-id` from its own `draft-id`, and `ev8-records-for-draft`
  ignores `resolve-draft`'s `:merge-into` decision when choosing the contributed
  Concept. Two distinct accepted occurrences therefore necessarily produce two
  Concept identities. The count implementation is correctly distinct, but that
  branch needs a real identity-convergence seam before it can be propagated;
  no fake fixture or caller-authored contribution will be used.
- DET-E2E-229 independently accepts the mixed non-systemic case as a no-credit
  guard: two fresh runs pass at `2 tests / 70 assertions`. One owning Grain
  transaction contains two drafts plus the Concept, contribution, Quarantine,
  open Review and reconciliation with exact legitimate tags; the pass is
  `reconciled / 2 / 1` while the Run stays running. A mixed-disallowing mutation
  leaves DET228 green and produces only DET229's 14 failures. Shared tracer
  SHA-256 is `6f7a7d9a2f8452b947a0b3deefb9cc0c6c5280e1336059115c9449edfb5f7ef8`.
- DET-E2E-230 independently proves a terminal owning Run prevents every landing
  and reconciliation effect through the public boundary. The hardened tracer
  passes at `3 / 88`; removing both lifecycle precheck and terminal CAS defenses
  yields six targeted failures before commands restore to `1acb7251...`.
  Tracer SHA-256 is
  `ad0678546519a8fde4d33d08a49b4b371d3de2990557898b97fb3a07868cec2a`.
  Inspection removed an implementation-detail error-message oracle. It also
  accidentally started the forbidden EV9A namespace via broad Polylith
  selection and interrupted immediately at exit 130; this is not counted as a
  successful suite run.
- DET-E2E-231 proves an all-quarantined, subminimum settled pass remains
  `pending / 0 / 0`. The hardened tracer passes DET231 twice at `1 / 30` and
  the EV8R surface at `4 / 118`; removing only the positive-Concept guard gives
  five DET231-only failures. Inspection removed a run-wide transaction-count
  oracle after unrelated asynchronous accounting reproduced the harness race,
  while preserving exact ownership of all six command facts. Tracer SHA-256 is
  `4f8fd80f12cb11431f5533da52997fd31802a96f679d4324ab3b893baa3d5d79`.
- DET-E2E-232 proves systemic malformedness wins over 24 accepted Concepts at
  the exact 26/50 boundary. The EV8R surface passes twice at `5 / 153`; a
  reconciliation-only precedence mutation creates 13 DET232-only failures.
  Tracer SHA-256 is
  `a14b1eb191856664372681fb754a0c851a64e10d2c6880544419e6ad520ccbc2`.
- DET-E2E-233 fixes the real v3-store replay defect: an explicit empty handler
  vector invoked append and created an empty transaction. The data-only handler
  result preserves public success with `:events []` while Grain skips append.
  DET233 passes twice at `1 / 25`, EV8R at `6 / 178`, and the old empty-vector
  mutation restores the exact two-failure RED. Commands SHA-256 is
  `f46d1d1ce48f02caa72aa3d56a63065a08a4611052914e62c4cdbfe74b521f4e`.
- DET-E2E-234 proves the independently open Review remains load-bearing after
  its SourcePass reaches `reconciled / 2 / 1`. DET234 passes twice at `1 / 26`
  and the EV8R namespace twice at `7 / 204`. Removing only the Review predicate
  produces a durable `complete / goal-satisfied` Terminal and four DET234-only
  failures before byte-exact restoration. Tracer SHA-256 is
  `16f14d633bfa796603946785459779fed3818121e4274f609d8342f5827979ec`.

## Handoff dependencies

The first per-slice handoff is written only after `/propagate` produces a genuine
assertion RED and `/inspect-orc` accepts it. It must use the actual public
`reconcile-attributed-concept-drafts!` fixture, event schema, reducer version, and
tenant-scoped v3 CAS signatures. Do not pre-write later classifier handoffs from a
fictional success API.

## Do NOT touch

- The meaning or timing of `ExtractionWaveReconciled`, the generic reconcile-window
  watermark, caller-authored outcome/counters, or existing failure/refusal facts.
- EV-5B classifier precedence beyond the explicit Review success fence, EV-11
  Fragmentation, EV-9PI, DET170, or the forbidden EV9A catalog suite.
- No commit, stage, deploy, publish, mock processor, stub, TODO, skeleton, direct
  event-store append, process-local lock, or weakened generated test.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

## Report back

- Exact RED/GREEN/mutation outputs, files and hashes.
- Event/command/projection/CAS proof that counts are server-derived.
- Mixed-quarantine and distinct-Concept evidence, plus Review-blocked completion.
- `7 obligations, M covered, K uncovered`; every divergence, mock, stub, TODO,
  skip, skeleton, bare append, misstep, and unverified claim.
