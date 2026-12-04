# P-9P2 — Settled Producer-input frontier race

**Parent:** [EV-9P PRD](../../prd/ev9p-durable-producer-input-attribution.md)
**Type:** HITL prototype decision gate
**Status:** complete and independently inspected as the historical generic mechanism; throwaway source deleted after durable capture
**Blocked by:** none

## What to prove

Build a throwaway concurrency prototype over the real run-owned Producer input ledger. Race Question evaluation
against the last eligible intake, a permanent failure, recovery on a new Execution, and competing evaluation replay.
Determine the exact CAS/read-snapshot seam that yields one immutable settled frontier without a new Grain primitive.

## Acceptance criteria

- [x] One command deterministically exercises intake-first, evaluation-first, failure-first, recovery-first, and
      simultaneous replay schedules through public interfaces.
- [x] Evaluation either freezes the complete settled ledger/failure frontier or rejects; it never snapshots a partial frontier.
- [x] Exact replay returns the stored frontier without rereading mutable projections or reinvoking catalog policy.
- [x] The result identifies the exact public CAS/projection seam EV-9P5 may consume and is captured durably.
- [x] The throwaway source is deleted or absorbed after independent inspection.

## Captured result

Existing Grain v3 CAS is sufficient; no new Grain primitive, workflow node, global lock or process-local lock is
required. The exact seam is replay-first followed by a **coordinate sandwich** inside the existing public
`reconcile-competency-question-evaluation!` operation:

1. Resolve the exact evaluation identity from its stored frontier before reading mutable projections, external value
   storage or catalog policy.
2. Read the tenant/run-tagged Producer-input event coordinate before and after settlement projections plus the real
   current/unbounded `get-producer-input-ledger` composed query. Reject with zero frontier/catalog facts when the two
   coordinates differ.
3. Invoke catalog policy only from that stable ledger, then append frontier, evaluation, catalog, candidates and
   exclusions as one vector under CAS requiring the coordinate to remain unchanged and no frontier for the exact
   evaluation identity.

A single coordinate read only after the composed query is unsafe: an intake can land while the query is in progress
and make its result stale, or can land between constituent projection reads and make the result torn, before the
later coordinate is sampled. The inspected prototype latched the ratified public
`:ontology/producer-input-ledger-semantic-hash-fn` inside the real `get-producer-input-ledger` query and reconciles a
real terminal Relationship intake through the public P1 path while that query is blocked. The query returned one
coherent but stale three-Candidate ledger, while the current ledger had six groups: one accepted Concept, two
attributed Relationships, and three Candidates. The before/after run coordinates and ledger digests differed, so the
candidate rejected before policy and appended no frontier. This run did not witness a torn mixed-prefix ledger; the
coordinate sandwich rejects both the witnessed stale snapshot and any possible tear. A separate intake after the
second coordinate read but before append loses CAS. Failure-first rejects with one unresolved immutable failure;
recovery on a distinct valid Execution preserves the failure, records one recovery and permits freezing.
Simultaneous identical evaluations produce one winner and one conflict; normal redelivery becomes exact replay with
zero additional ledger reads and zero policy calls.

One invocation performs one bounded snapshot/CAS attempt—no spin, sleep or internal retry. Typed conflict is the
ordinary retry signal. The production settlement predicate must cover every causally preceding Model, selected
Container/attempt, Relationship, accepted Concept and required producer-stage barrier plus unrecovered failure; the
prototype deliberately used a narrower Model-only predicate to expose the CAS safety net and does not substitute for
EV-9P5's complete generated contract.

The one-command normalized transcript reproduced in three cold real-Grain/ORC runs and was independently accepted at
SHA-256 `ee75cee44edf011aeba9ae658d3dc8f36c1fe8b66921c624dd5bcc29af25f675`. Historical artifact hashes verified before
the required throwaway deletion were:

- `development/prototypes/p9p2_settled_frontier_PROTOTYPE_WIPE_ME/README.md` —
  `995bb5dd05a9c79385d95323cb2ea2606535228eecb81d17699e2aae4c730781`
- `development/prototypes/p9p2_settled_frontier_PROTOTYPE_WIPE_ME/EVIDENCE.md` —
  `6fb320a42bed80ec9a8f82ba34802e7a4565a635a24c415d6c74f145197c320d`
- `development/prototypes/p9p2_settled_frontier_PROTOTYPE_WIPE_ME/src/p9p2_prototype/logic.clj` —
  `107f189d403de5de08aa7a2a277cc3fa505feff5f3309a390f3b08b2526cc74b`
- `development/prototypes/p9p2_settled_frontier_PROTOTYPE_WIPE_ME/src/p9p2_prototype/main.clj` —
  `711a1eca1e7a2cf697b81817f74a63ea877f564e4506b29acff27ebd9dae3fc4`

The evidence report records every harness misstep: command-result unwrapping, replacing a generic stage race with a
real intake race, held-run versus projected-run confusion, stable fixture-ID collision across stores, exact
processor arbitration needed for the synchronized schedule, and replacement of the first falsely named
“during-read” post-query latch with the genuine public semantic-hash in-query latch. The fixture reuses accepted
P2/P3/P4 authoring helpers
and stops only the two reconciliation processors also stopped by P4's protected manual-reconciliation contract; no
provider, database, network, file-store or catalog heuristic is mocked. This is a mechanism prototype with
`0 obligations`, not durable coverage.

## Ratified production refinement B

The prototype proved the coordinate-sandwich/CAS mechanism, not the final frontier extent. The user subsequently
selected **B — trace-bounded frontier** for EV-9P5:

- Resolve exactly one successful terminal `:sheet/tree-tick-completed` event for the evaluation trace; its Grain
  UUIDv7 event ID is the causal cutoff. Timestamp and trace-UUID ordering are invalid substitutes.
- Snapshot the ordered exact tenant-scoped terminal rows for that trace—event IDs plus required status/root status—as
  fingerprint T. It must initially be the successful singleton, and append CAS must require exact T equality in
  addition to the unchanged cutoff-filtered Ontology coordinate.
- Leave public P4 `get-producer-input-ledger` current and unbounded. P5 uses an internal provenance-aware equivalent
  with `{:causal-through-event-id cutoff}` while sharing the canonical payload/group/order/hash implementation.
- Filter coordinate A, coordinate B and append CAS by owning causal coordinate at or before the cutoff. Attempts own
  Concept/Relationship evidence, Model acceptance owns Candidates, failed/recovery Executions own their evidence, and
  structural facts use their own event ID.
- Late reconciliation of a pre-cutoff trace changes the filtered coordinate and conflicts; genuinely post-cutoff work
  is excluded. Settlement enumerates all pre-cutoff started/selected/Model/draft work and blocks any terminal but
  unreconciled path.
- The cutoff and all event IDs remain internal and do not enter the public frontier or digest.
- A protected post-policy/pre-CAS race must add or expose a duplicate/changed terminal row while leaving the Ontology
  coordinate unchanged; fingerprint mismatch must conflict with zero mutation and no internal retry.

This refinement preserves the independently inspected replay-first sandwich and one vector CAS, but requires a new
generated RED. The historical prototype is not evidence that the causal filter or terminal-fingerprint CAS already
exists or passed.

Fresh `/inspect-orc` accepted the transcript, source, public calls, projections and race claims. The exact
`development/prototypes/p9p2_settled_frontier_PROTOTYPE_WIPE_ME/` directory was then deleted as required; the
historical hashes above and the durable result remain here. This accepted historical proof opens
[P-9P3](P-9P3-trace-bounded-frontier-cutoff-cas.md), which must prove refinement B's cutoff and terminal-fingerprint
CAS before EV-9P5 propagation. EV-9P5 remains blocked and its handoff remains intentionally unwritten.

## User stories covered

Stories 34–39.

## Spec obligations covered

None. This prototype is a HITL race/mechanism gate and owns `0 obligations`.

## Handoff dependency

The generic mechanism dependency is satisfied, but the trace-bounded production refinement is not. P-9P3 must now
prove the cutoff filter, recovery boundary, adapter ordering parity and terminal-fingerprint CAS. Only after P-9P3
passes independent inspection may EV-9P5 be propagated; author its handoff only after that scoped RED is independently
accepted.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify returned values plus projections; no commit/stage/deploy/cleanup.
