# EV-9P5 — Frozen Producer-input frontier and EV-9A consumption

**Parent:** [EV-9P PRD](../../prd/ev9p-durable-producer-input-attribution.md)  
**Type:** AFK  
**Status:** implemented and independently inspected  
**Prerequisites:** EV-9P4, P-9P2 and P-9P3 — independently accepted

## What to build

Freeze one immutable, settled Producer-input frontier when a run-owned Question evaluation is created. The frontier
must include the canonical ledger and unresolved/recovered intake state causally owned through the evaluation trace's
unique successful terminal event. Rewire EV-9A's
catalog input to that frontier, replacing its currently empty hard-coded contribution/Relationship/Candidate inputs.
The user selected **B — trace-bounded frontier**; public P4 ledger semantics do not change.

## Acceptance criteria

- [x] The unchanged `reconcile-competency-question-evaluation!` command resolves exact replay first and returns the
      stored evaluation, full Producer-input frontier and full Producer catalog without settlement, ledger, storage or
      policy reads.
- [x] Before any first-write read, the command resolves exactly one terminal `:sheet/tree-tick-completed` event with
      successful root status for the evaluation trace. Its Grain UUIDv7 `:event/id` is the causal cutoff; zero,
      duplicate or non-successful completions conflict. Timestamp and trace-ID ordering are never substitutes.
- [x] With the cutoff, snapshot terminal fingerprint T: the ordered exact tenant-scoped
      `:sheet/tree-tick-completed` rows for that evaluation trace, including event IDs and required status/root-status
      fields. T must initially equal the one successful cutoff row. Append CAS requires the current fingerprint to
      remain byte-for-byte equal to T as well as satisfying the Ontology coordinate and aggregate predicates.
- [x] Public `(get-producer-input-ledger ctx run-id)` remains current and unbounded. P5 uses only an internal read-model
      helper equivalent to `(get-producer-input-ledger ctx run-id {:causal-through-event-id cutoff})`; it adds no
      public query or public option. The helper consumes provenance-aware event rows because public projections strip
      event IDs, while sharing P4's canonical payload/grouping/order/hash implementation.
- [x] Evaluation rejects while any exact settlement predicate is false or any permanent failure remains unrecovered.
      In particular, empty selected-Container state remains an EV-7 refusal/settlement blocker and a missing immutable
      governing P2 revision remains a P2/BeginExtract blocker; neither reaches policy as a catalog exclusion.
- [x] A successful evaluation appends evaluation → frontier → catalog → ordered Producers → ordered exclusions once.
      The closed `producer-input-frontier-v1` event/body/tags, stable identity and exact digest body match the ratified
      bridge; the catalog binds `:input-frontier-id` and both catalog digests bind the complete ordered bounded
      evidence. The frontier digest excludes the cutoff and every event ID.
- [x] The injected Producer policy receives and returns only the ratified closed shapes. v1 membership, exclusions,
      coordinate uniqueness and ordering match `.11` through `.15` exactly; mandatory settled-pass remodel and
      per-selected-Container Extract coordinates are always present, the only absence exclusions are
      `no-attributed-inputs` and `no-durable-axiom-inputs`, and evidence kinds never cross-feed.
- [x] Failures `.11` through `.14` all return `::anom/incorrect` with the exact stable message
      `Producer catalog must be the complete canonical durable v1 snapshot`; they expose no predicate-specific public
      code or message and append no part of the vector. Isolate each obligation by invoking policy once with every
      generic schema/kind/scope and earlier guard valid, falsifying exactly one semantic predicate, and using an
      independent expected-coordinate/order/superset oracle: `.11` omits one required reachable coordinate with all
      remaining rows valid; `.12` collapses per-selected-Container Extract coordinates into one otherwise-valid
      coordinate covering all selected Containers with complete pass/Container/revision references; `.13` duplicates
      one exact valid coordinate; `.14` keeps the complete unique rows and only reverses or swaps their order.
- [x] Concurrent last-intake/evaluation races use replay → unique successful cutoff → cutoff-filtered coordinate A →
      bounded settlement+ledger → equal cutoff-filtered coordinate B → policy → one CAS append. Coordinate/CAS rows
      use the exact event set but include only facts whose owning causal coordinate is at or before the cutoff. Late
      reconciliation of a pre-cutoff trace causes drift/CAS conflict; genuinely post-cutoff work is excluded. There is
      zero mutation and no internal retry on conflict; no partial frontier lands.
- [x] A protected race appends or otherwise exposes a duplicate/changed terminal completion for the evaluation trace
      after policy returns but before append CAS. Even with unchanged Ontology coordinate B, terminal-fingerprint
      mismatch conflicts with zero evaluation/frontier/catalog facts and no internal retry.
- [x] Occurrence inclusion is trace-owned: Concepts/Relationships use the attempt trace terminal completion,
      Candidates use Model acceptance completion, failures use the failed Execution, and recoveries use the recovery
      Execution. Structural facts without a trace use their own event ID. Settlement enumerates every pre-cutoff
      started/selected/Model/draft path and blocks terminal-but-unreconciled pre-cutoff work; post-cutoff work is irrelevant.
- [x] Question detail embeds a frontier only beneath its evaluation and catalog input-frontier; `get-evolver-run`
      retains run-level frontier navigation. No new frontier query or top-level Question frontier collection exists.
- [x] The closed P5 policy admits graph-wide reconcile/axiom candidates only from exact eligible frozen inputs and
      emits exclusions only for honest absence; ineligible Relationship evidence is neither a candidate nor a failure.
- [x] P5's frozen frontier, closed policy and public API pass independent `/inspect-orc` and are ready to become the
      real dependency for post-P5 EV-9A regeneration. EV-9A owns generating, proving RED, implementing and passing its
      replacement protected/adversarial contracts only after P5 inspection.

## Accepted implementation

Fresh `/inspect-orc` accepted commands SHA-256
`25573ade5b5593cf773bf316db4b80f95267627707419c61f65abbee6404527f`. The corrected protected contract SHA-256
`277cdda7daf2b4c21bb4d3cd4c4f115183d8bb11b423eb5a66f98b85fd6fbe4e` passed as part of **27 tests / 1,005
assertions GREEN twice**; the independent zero-role and post-cutoff-attempt regressions passed **2/79 twice**; EV-9P1
through EV-9P4 passed **4/1,389**. Real LocalFileStore rebuild/replay and a version-1/version-2 cache-key isolation
witness passed. Allium remains warning-bearing at 927/927 unique obligations, ontology 94 diagnostics
(89 information / 5 warnings), all specs 168 (135 information / 33 warnings), zero errors and zero process findings.
`/weed` reports `8 obligations, 8 covered, 0 uncovered` with no slice divergence. The known EV-9A fixture is stale
against this real frontier API and must be regenerated rather than patched.
The closed implementation handoff is saved in-repository and at `/tmp` with byte-identical SHA-256
`027190dbb5b9ae9831453fdeded83018622ce29e9f45b3c82af14dfffc866782`.

## User stories covered

Stories 34–39 and 43.

## Spec obligations covered

Exactly **8** IDs:

- `entity-fields.ProducerInputFrontier`
- `entity-relationship.EvolverRun.producer_input_frontiers`
- `invariant.ProducerInputFrontierIsSettledAndImmutable`
- `rule-failure.EvaluateCompetencyQuestion.10`
- `rule-failure.EvaluateCompetencyQuestion.11`
- `rule-failure.EvaluateCompetencyQuestion.12`
- `rule-failure.EvaluateCompetencyQuestion.13`
- `rule-failure.EvaluateCompetencyQuestion.14`

The later EV-9A tends removed four redundant earlier preconditions, positionally shifting these five unchanged
guards from `.14-.18` to `.10-.14`. The protected contract's metadata-only SHA-256 is now
`18414acc037e975cfff69980542406e6cb2d57966990a4f1d544fd2ea6083bd0`; its assertions and behavior are unchanged.

## Handoff dependency

EV-9P4, historical P-9P2 and P-9P3, and EV-9P5 are independently accepted. EV-9A is now unblocked for scoped
regeneration and propagation from P5's real frontier API; its replacement protected contract must prove a genuine RED
and be independently inspected before its just-in-time handoff is authored. Do not patch the stale pre-P5 test.

The protected contract must preserve the exact event-coordinate set and the five owned failure meanings:
`.11` complete structural superset, `.12` exact v1 expansion, `.13` coordinate uniqueness, `.14` canonical order,
and `.15` first-write absence of the stable evaluation. It must prove the four one-predicate catalog mutations above
through the shared exact public anomaly and prove that exact replay is checked before `.15`.

## Do NOT touch

- Do not edit `specs/*.allium`, weaken generated EV-9A/EV-9P tests, scan the current graph, or infer ownership by URI.
- Do not let budget, free-form gap text, or transient current state change frozen membership on replay.
- Do not add a frontier query, caller-authored frontier/catalog fields, an internal retry loop, a lock/new Grain
  primitive, a post-ledger-only coordinate check, or `concept-created` to the coordinate set.
- Do not change P4's public current ledger, publish the causal cutoff, compare timestamps/trace UUIDs as ordering, or
  silently ignore reconciliation delivered late for a pre-cutoff trace.
- Do not rely on the Ontology A/B coordinate to detect ORC terminal-row changes; terminal fingerprint is an additional
  exact CAS predicate, not a replacement coordinate event type.

## Report back

Report exact counters, frontier/catalog events and projections, race schedules, replay/policy call counts, file-store
parity, mocks/stubs/TODOs/skips, missteps, divergences, and `8 obligations, M covered, K uncovered`.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify returned values plus projections; no commit/stage/deploy/cleanup.
