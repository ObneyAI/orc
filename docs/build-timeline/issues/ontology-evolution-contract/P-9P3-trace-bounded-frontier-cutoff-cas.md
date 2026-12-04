# P-9P3 — Trace-bounded frontier cutoff and terminal-fingerprint CAS

**Parent:** [EV-9P PRD](../../prd/ev9p-durable-producer-input-attribution.md)  
**Type:** HITL prototype decision gate  
**Status:** complete 5/5; independently inspected and accepted  
**Blocked by:** EV-9P4 and P-9P2 — both independently accepted

## Historical question and prototype brief

The slice built a throwaway, deterministic concurrency prototype for the user-ratified **B — trace-bounded frontier** refinement.
It used the real tenant-scoped Grain v3 event-store interfaces to prove that one evaluation terminal UUIDv7 event ID can
bound settlement, Producer-input membership and the A/B/CAS coordinate while an exact terminal-row fingerprint closes
the independent ORC race. This prototype owns the causal-cutoff mechanism question that historical P-9P2 explicitly
did not answer; it must not implement EV-9P5 production behavior or claim any Allium obligation.

The prototype was a logic/state mechanism proof historically located in the exact
`development/prototypes/p9p3_trace_bounded_frontier_PROTOTYPE_WIPE_ME/` directory, was clearly marked throwaway, and
provided one command that printed the complete normalized schedule state after every transition.

## Acceptance criteria

- [x] **Post-cutoff work is irrelevant.** Work whose owning causal terminal or structural event is after the cutoff
      lands while the bounded ledger is being read, appears in the current public P4 ledger, but is absent from the
      bounded frontier and does not perturb the cutoff-filtered A/B coordinate or invoke conflict.
- [x] **Late delivery for pre-cutoff work is detected.** A terminal pre-cutoff Execution reconciled while the bounded
      read is in progress changes the cutoff-filtered coordinate, so B differs from A and the evaluation rejects before
      policy with zero frontier/catalog mutation.
- [x] **Pre-cutoff unresolved work blocks.** Every pre-cutoff started/selected/Model/draft path required by P5
      settlement remains a blocker until its causally owned terminal result has been reconciled; no incomplete path is
      converted to absence or passed to policy.
- [x] **Recovery is cutoff-relative.** A pre-cutoff permanent intake failure followed only by a post-cutoff recovery
      remains unresolved for this evaluation, even though the current public P4/failure views expose both facts. The
      same failure with a distinct valid pre-cutoff recovery settles.
- [x] **The current public ledger stays current.** `(get-producer-input-ledger ctx run-id)` continues to expose all
      eligible and ineligible current occurrences. Only the prototype's internal bounded view filters membership, and
      both views share the canonical P4 grouping/order/hash semantics.
- [x] **Terminal fingerprint closes the ORC race.** After policy returns but before append CAS, a duplicate or changed
      tenant-scoped `:sheet/tree-tick-completed` row for the evaluation trace leaves Ontology coordinate B unchanged
      but changes fingerprint T. Append loses CAS with zero evaluation/frontier/catalog facts and no internal retry.
- [x] **Replay and concurrent callers converge.** Exact replay returns the stored winner without bounded-ledger,
      settlement, storage or policy reads. Simultaneous identical first writers yield one winner and one typed
      conflict; redelivery returns exact replay. Changed identity conflicts without mutation.
- [x] **UUIDv7 cutoff ordering has adapter parity.** Run the same normalized schedules against every v3 adapter actually
      available in this checkout/runtime, including in-memory and SQLite. Exercise LMDB and PostgreSQL-capable v3
      adapters when they are genuinely present and configurable. Record each adapter as proved, unavailable on the
      resolved classpath, or blocked by a named external prerequisite; never infer parity from protocol conformance or
      describe an unavailable adapter as green. Event-ID comparison—not timestamp or trace UUID—must produce the same
      before/through/after classification on every exercised adapter.
- [x] **One bounded attempt.** The mechanism performs replay → cutoff/fingerprint T → filtered coordinate A → bounded
      settlement/ledger → filtered coordinate B → policy → one vector append under CAS for exact B and T. It contains
      no spin, sleep, internal retry, process/global lock, new Grain primitive or new ORC node.
- [x] **Evidence is independently falsified.** Save the one-command normalized transcript, adapter matrix, hashes,
      schedule assertions, all harness missteps, and every mock/stub/TODO/skip in `EVIDENCE.md`; run fresh
      `/inspect-orc`, including the repository's Allium/weed/obligation gates, before accepting any claim.
- [x] **Throwaway source is removed only after acceptance.** After independent inspection accepts the result, capture
      the durable decision and limitations in this issue, the EV-9P dossier and PRD, verify hashes first, then delete
      only the exact wipe-me directory. If inspection rejects, retain the prototype for repair. No production, protected
      test, `specs/*.allium`, EV-9P5 handoff, staging, commit or deployment change belongs to this prototype slice.

## Blocked by

- EV-9P4 supplies the independently accepted public current-ledger semantics and real implementation seams.
- P-9P2 supplies the independently accepted replay-first coordinate-sandwich/vector-CAS mechanism, while remaining
  historical evidence only for the generic unbounded case.

EV-9P5 is ready for scoped propagation from this accepted result. Its just-in-time handoff remains unwritten and must
be authored only after the resulting genuine RED is independently inspected.

## Independently accepted result (5/5)

The exact wipe-me prototype historically reproduced one normalized transcript across three isolated JVM executions. In-memory
and SQLite each passed all ten schedules: UUIDv7 comparator/`:as-of` parity, post-cutoff exclusion with current P4
visibility, late pre-cutoff reconciliation conflict before policy, unresolved blocking, both sides of the recovery
cutoff, terminal-fingerprint CAS loss with B stable and zero result facts, and concurrent winner/conflict/replay.
The repaired measurement derives raw occurrence provenance through contribution/draft/attempt and
candidate/Model-output lineage to the owning execution terminal, then applies the cutoff before calling the production
P4 group/entry/semantic-hash composer. Post-cutoff and recovery schedules assert exact bounded/current eligible and
ineligible membership, group/reference order, entry hashes and independently recomputed digest. In the real P1–P4
witness, both races occur inside `evaluate-once!` after A while its actual bounded settlement and P4-composed ledger
run. Pre-cutoff reconciliation changes B and rejects with zero policy calls; genuinely post-cutoff intake leaves A=B,
runs policy once and wins while current public P4 changes and bounded P4 does not. Settlement, ledger and policy counts
and results are recorded. The Grain predicate derives B and T solely from its atomic `cas-events` snapshot. A B-only
post-policy mutation conflicts with T stable; the terminal-only mutation conflicts with B stable, and both write zero
result facts. The selector/reducer now enumerates all 18 ratified coordinate families and six ownership classes. A
table-driven prototype mirror exercises B sensitivity for every family label with synthetic pre-cutoff owners; this is
not production-command coverage. Separately, schema-valid Source-refused and Container-selection Grain rows prove
that the exact evolution-run tag is authoritative, pre-cutoff target rows are included by exact ID, cross-run
tag/body spoofing and a same-run foreign-tenant row are excluded, and a genuinely post-cutoff structural row leaves
B/T stable because it owns its own event ID. Transcript SHA-256 is
`d0a7cf39956e3793fdd4d3049645950e63aa006babd8c9d077f58edd4b894bee`.

Every successful schedule mutation included its normalized resulting state in the saved transcript. The real public
witness drove P1 reconciliation, P2 Model intake, the P3 failure query and P4 ledger query. LMDB is
honestly unavailable as a v3 event-store adapter in this checkout, and the PostgreSQL v3 adapter is absent from the
resolved project classpath. The earlier coordinate-only capture was an inspector-detected harness defect and is not
evidence for ledger membership.

Fresh `/inspect-orc` independently reproduced and adversarially accepted the result, including the repository-owned
Allium, weed and obligation gates: `0 obligations, 0 covered, 0 uncovered`. Immediately before cleanup, hashes were
README `55637d868c78c018eb34120eca9479d047eec24f628a233588b3ee7a803fc886`, evidence
`286d5bf8df8db6403e8c4eef2a6f4ea5db18ab43b01b9fecdf4551b8967b8960`, transcript
`d0a7cf39956e3793fdd4d3049645950e63aa006babd8c9d077f58edd4b894bee`, logic
`64f6ee8192199c7232be068275bd2c4b91bfcd031195f26f7d25a7d46cfe4fe6`, and driver
`c7539887c66b5019a115733c26f09dbdf33ca798e6f08876aa473429e4820ec6`.

The exact untracked wipe-me directory was then deleted under the accepted cleanup criterion. That deletion is not
recoverable from Git; this issue, the PRD and the dossier retain the result, adapter limitations, twelve harness
missteps, transcript hash and historical source hashes. EV-9P5 may now enter scoped propagation. DET-E2E-169 remains
unchecked, global coverage remains `84 obligations, 71 covered, 13 uncovered`, and the P5 handoff remains unwritten
until an independently accepted genuine RED exists.

## Reconstructed harness history and explicit inventory

Provenance: this exact twelve-item set was reconstructed from retained agent context that included the deleted
`EVIDENCE.md` harness-missteps section verbatim. The untracked prototype itself remains deleted and is not recoverable
from Git; no detail below is inferred or invented.

1. The first invocation put `-Sdeps` after `-M:dev:test`; that CLI treated it as a filename and loaded no prototype.
2. The first code load found one unmatched CAS map delimiter, so no schedule ran.
3. The first schedule assumed `->event` already carried an ID. Grain v3 assigns UUIDv7/timestamp atomically during
   append, so the comparator received nil. The harness was corrected to read back the committed row and could not use
   a caller-supplied cutoff ID.
4. The first three otherwise-green process runs had byte-different raw stdout because of third-party Hikari logging
   and nondeterministic two-key `frequencies` print order. The evidence boundary became the final EDN line and outcomes
   became a sorted map; schedule behavior and assertions were unchanged.
5. The first Allium verification added unsupported `--format json` arguments. The CLI treated both tokens as paths,
   returned its ordinary baseline plus two file errors, and could not be cited. Verification was rerun with the
   documented `allium check specs` command and parsed from its native JSON stream.
6. Independent inspection rejected the first capture because its bounded “ledger” was only a coordinate/event-ID
   view and did not prove cutoff-relative eligible/ineligible membership through P4 canonical grouping and hashing.
   The repair used provenance-first raw-occurrence filtering followed by the production P4 composer; the obsolete
   transcript and claims were discarded.
7. The next repair still chose the last event containing an occurrence reference. Inspection rejected that shortcut:
   intake/reconciliation append IDs are not causal owners. The harness instead joined raw occurrence lineage to the
   owning attempt/acceptance execution and then its unique terminal completion event.
8. The first late-reconciliation witness used fixture keys absent from the protected fixture map, so execution failed
   before producing drafts. It was corrected to use the fixture's real `:first-alpha-2` and `:second-alpha` cases and
   distinct selected Containers; the failed run was not cited.
9. Inspection found that the causal public witness and CAS attempt were separate executions. The runner then injected
   the real public coordinate, bounded-settlement and P4-composed bounded-ledger capabilities into `evaluate-once!`,
   so both public races occurred during that attempt's ledger read and its counters/results were recorded.
10. Inspection found that the public CAS coordinate callback re-read projections/store state inside the predicate
    instead of reducing its atomic snapshot. The predicate was changed to accept a pure snapshot reducer; a B-only
    post-policy adversary proved coordinate mismatch with T unchanged, and non-conflict append anomalies stopped being
    classified as winners.
11. Inspection found that the atomic selector/reducer named only ledger-producing event families. It was expanded to
    every ratified coordinate type and ownership rule. Exact production setup was infeasible for several families in
    the throwaway boundary, so the adversarial table used schema-valid prototype mirror facts labelled by family and
    reported that limitation instead of claiming every production command ran.
12. A requested structural post-policy regression initially implied B drift, contradicting ratified
    structural-own-event cutoff semantics because an event appended after cutoff is ineligible. The corrected
    production-row oracle included exact pre-cutoff IDs, rejected cross-run tag/body spoofing, and proved a real
    after-cutoff append left B/T stable. Trace-owned pre-cutoff work reconciled after policy
    remained the actual B-only conflict.

Explicit inventory retained from the accepted evidence:

- Mocks, stubs, TODOs and skipped runnable adapters: **none**.
- Prototype-only event schemas and append functions were the intentional deterministic measurement boundary.
  Occurrence facts named owner, eligibility, kind, canonical payload, reference and provenance coordinate; filtering
  happened before the real P4 group/entry/hash helpers. They were not production P5 commands or durable coverage.
- The 18-row `:p9p3/ratified-coordinate-fact` mirror used synthetic pre-cutoff owner IDs while CAS selection also
  included the exact production event keywords. It proved selector/reducer sensitivity per family, not every
  production schema/command or post-policy eligibility. Real P1/P2/P4 fixtures covered attempt, Concept, Relationship,
  Model-output and Candidate lineage; actual Source-refused and Container-selection rows covered structural-own-ID
  cutoff and run/tenant isolation.
- The P3 witness read the real empty failure projection. Cutoff-relative failure/recovery timing used prototype facts
  because the P5 provenance-aware helper did not yet exist; production correctness remained assigned to EV-9P5 RED.
- The full public P1–P4 race used the real asynchronous in-memory ORC harness. SQLite parity was proved separately at
  the Grain mechanism boundary; the prototype never claimed the full ORC fixture ran on SQLite.
- LMDB was unavailable as a v3 event-store adapter because this checkout exposed it only as KV/read-model cache.
  PostgreSQL v3 was absent from the resolved project classpath and had no configured scratch connection. Neither was
  reported green or counted as a skipped runnable adapter.
- The prototype owned **0 obligations, 0 covered, 0 uncovered**. The eight EV-9P5 obligations remained uncovered;
  DET-E2E-169 remained unchecked. It changed no production file, protected test, Allium spec, P5 handoff, dependency
  manifest, staged file, commit or deployment. The exact wipe-me directory was deleted only after 5/5 acceptance.


## User stories covered

Stories 34–39 and 43 as a mechanism gate only.

## Spec obligations covered

None. This prototype owns `0 obligations`; the exact eight frontier obligations remain owned and uncovered by EV-9P5.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify returned values plus projections; run independent `allium check`,
`allium analyse`, and `/weed` in check mode; report `0 obligations, 0 covered, 0 uncovered`; no
commit/stage/deploy/cleanup beyond the accepted exact wipe-me deletion.
