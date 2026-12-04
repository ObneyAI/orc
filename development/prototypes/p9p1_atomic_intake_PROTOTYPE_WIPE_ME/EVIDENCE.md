# P-9P1 prototype evidence — local, throwaway, WIPE ME

## Answer

The existing Grain primitive is sufficient for the atomicity question. A
tenant-scoped command can return one vector containing an attempt and all of
its occurrences, or one permanent-failure event, with a CAS predicate over the
stable intake tag. Both the in-memory store and SQLite accept the vector as one
append. Under synchronized competing SQLite delivery, exactly one vector lands,
the loser receives `:conflict`, and a normal redelivery reads back
`:exact-replay`. No new Grain primitive is required.

The exact public hydration seam available to EV-9P1 is:

```clojure
(orc/value-log-resolve-writes full-runtime-context tenant-id trace-id
                              terminal-node-completion)
```

`terminal-node-completion` is the exact tagged
`:sheet/node-execution-completed` fact for the output-owning execution. Passing
only the event store is insufficient for file-backed values; the full runtime
context must carry `:orc/value-storage` and its configured file store. The
prototype command accepts only run, pass, Container and terminal Execution
identities, then derives payloads, ordinals, hashes and copied evidence itself.

## Confirmed mechanics

- Inline and local file-backed ORC executions both return the two authored
  Relationship maps and expose the same exact value through the public value
  log. The file-backed write has a descriptor, byte count and content hash.
- A successful intake lands one attempt plus every occurrence as a single
  tagged vector. Returned command data, assigned event IDs, the authorized
  projection and the linked ORC trace all agree. No success case contains a
  failure fact.
- Exact replay appends nothing and returns the already copied facts without
  reading the external value object.
- A typed transient hydration fault returns `:unavailable` and appends zero
  domain facts. Retrying after the capability recovers lands the expected
  attempt and occurrence.
- Corrupting the immutable value before first intake produces exactly one
  permanent-failure fact and no partial occurrence facts.
- Per-occurrence and whole-intake overflow each produce exactly one
  permanent-failure fact and zero partial facts.
- The query is registered deny-by-default with a tenant-scoped
  `:authorized?` predicate. The transport-free driver applies that same gate
  before `query-processor` dispatch; missing tenant is denied and the correct
  tenant is allowed.
- The SQLite competition proof synchronizes two handlers before append. One
  succeeds, one loses CAS, and the retry converges through domain readback.
- Every bounded runner invocation exited normally in roughly eight seconds and
  stopped its processors, pubsub, cache, event stores and file-store wrapper.
  A final direct `pgrep -fal` audit returned exit 1 with no matching process.

## Falsified or narrowed assumptions

“Changed payload under the same stable intake identity conflicts” is not
independently observable after an accepted extraction intake while exact replay
also promises not to rehydrate. The stable extraction-attempt identity includes
the terminal Execution; the event-log descriptor for that Execution is
immutable. If the referenced file bytes are mutated after acceptance, the
stored descriptor is unchanged and copied domain facts correctly make replay a
no-op. Detecting the changed bytes would require rehydrating, contradicting the
replay rule. Before first intake the same mutation is observable as immutable
corruption and becomes a permanent failure.

The orchestrator should decide whether `/tend` needs to narrow “changed replay”
to a changed stable coordinate/competing accepted Model output, or explicitly
state that post-acceptance byte mutation is irrelevant to replay because the
domain copy is authoritative. The prototype did not invent a caller-supplied
digest or payload to force a distinction; either would violate server-owned
intake.

## What remains unverified

- This is a mechanism prototype, not a durable test and not implementation
  coverage. It owns `0 obligations`.
- The pure planner uses deterministic canonical EDN bytes to exercise bounds.
  EV-9P production must choose and test its actual canonical encoding; these
  numeric thresholds are not a product decision.
- The transient/corrupt distinction was exercised through an injected typed
  transient file-store capability plus the real local-store hash mismatch.
  Production needs a stable exception/anomaly taxonomy across configured file
  stores; S3 and network failure classes were not exercised.
- The real HTTP/query-request adapter was not started. Its deny-by-default
  predicate contract was code-read; the transport-free driver applies the same
  gate and verifies the projection. A later integration test must drive the
  actual public adapter.
- Recovery from a different valid Execution is outside this P-9P1 mechanism
  gate and was not implemented.
- The prototype does not decide Relationship structural eligibility or any
  semantic grouping rule.

## Harness findings and missteps

1. The first run used unconstrained `[:vector :map]` blackboard schemas. ORC
   correctly rejected the workflow. The harness now declares the specific
   subject/predicate/object map shape.
2. The first CAS predicate used `empty?`, incorrectly assuming the store passed
   an `ISeq`. Grain passes a reducible stream. The corrected predicate reduces
   the stream to a count, after which both backends ran.
3. The first successful run made empty-event summaries vacuously report that
   event IDs and tags were valid. The formatter now reports both as false when
   zero events landed.
4. The read-model L1 cache is process-global and keyed by tenant rather than by
   event-store identity. Reusing one tenant across the inline and SQLite scratch
   stores could make the harness fake parity. The final probe derives a distinct
   tenant per scratch store.
5. No production, specification, glossary, ADR, issue, PRD, dossier, checklist,
   handoff or test file was edited. No stage, commit, deploy or cleanup ran.
6. The first post-run process audit used an escalated `ps` pipeline. The tool
   invocation itself yielded no output and remained open, so it was terminated
   by its exact tool cell rather than mistaken for a prototype hang. A direct
   `pgrep -fal` replacement then completed immediately with no match.

## Exact command and reproducibility

```bash
clojure -Sdeps '{:paths ["development/prototypes/p9p1_atomic_intake_PROTOTYPE_WIPE_ME/src"]}' -M:dev -m p9p1-prototype.main
```

The normalized transcript below was produced twice consecutively with SHA-256:

```text
aebaa385d2d8cef026c76ac453cd9bd2e8aac969b03d07894275a71bf0f86484
```

The normalization excludes runtime logging and unique scratch paths; it does
not omit any scenario state or result.

## Deterministic transcript

```text
P-9P1 PROTOTYPE — deterministic batch evidence
PROTOTYPE ONLY — WIPE ME AFTER CAPTURE AND INSPECTION

=== inline exact success ===
authorization-allows-tenant? = true
authorization-denies-missing-tenant? = true
event-count = 3
event-ids-assigned? = true
event-types = [:p9p1/attempt-recorded :p9p1/occurrence-recorded :p9p1/occurrence-recorded]
orc-returned-output-count = 2
orc-returned-status = :success
partial-success? = false
projection-count = 3
projection-reasons = []
returned-anomaly = nil
returned-reason = nil
returned-status = :recorded
tagged-to-intake? = true
terminal-event-count = 1
trace-tagged-event-count = 10
value-reference-byte-size = nil
value-reference-content-hash = nil
value-reference? = false
value-write-event-count = 2

=== file-backed exact success ===
authorization-allows-tenant? = true
authorization-denies-missing-tenant? = true
event-count = 3
event-ids-assigned? = true
event-types = [:p9p1/attempt-recorded :p9p1/occurrence-recorded :p9p1/occurrence-recorded]
orc-returned-output-count = 2
orc-returned-status = :success
partial-success? = false
projection-count = 3
projection-reasons = []
returned-anomaly = nil
returned-reason = nil
returned-status = :recorded
tagged-to-intake? = true
terminal-event-count = 1
trace-tagged-event-count = 10
value-reference-byte-size = 92
value-reference-content-hash = "sha256:6c15a9b9b90405ed19054dea59f1bc1e0607fd22d8f6f218421d05b70aa91de7"
value-reference? = true
value-write-event-count = 2

=== exact replay ===
authorization-allows-tenant? = true
authorization-denies-missing-tenant? = true
event-count = 3
event-ids-assigned? = true
event-types = [:p9p1/attempt-recorded :p9p1/occurrence-recorded :p9p1/occurrence-recorded]
partial-success? = false
projection-count = 3
projection-reasons = []
returned-anomaly = nil
returned-reason = nil
returned-status = :exact-replay
tagged-to-intake? = true

=== changed bytes after accepted replay ===
authorization-allows-tenant? = true
authorization-denies-missing-tenant? = true
changed-payload-conflict-observable? = false
event-count = 3
event-ids-assigned? = true
event-types = [:p9p1/attempt-recorded :p9p1/occurrence-recorded :p9p1/occurrence-recorded]
partial-success? = false
projection-count = 3
projection-reasons = []
rehydrated-on-replay? = false
returned-anomaly = nil
returned-reason = nil
returned-status = :exact-replay
stored-descriptor-hash? = true
tagged-to-intake? = true
underlying-bytes-mutated? = true

=== transient hydration failure ===
authorization-allows-tenant? = true
authorization-denies-missing-tenant? = true
event-count = 0
event-ids-assigned? = false
event-types = []
partial-success? = false
projection-count = 0
projection-reasons = []
returned-anomaly = :unavailable
returned-reason = :value-store-unavailable
returned-status = nil
tagged-to-intake? = false

=== retry after transient hydration failure ===
authorization-allows-tenant? = true
authorization-denies-missing-tenant? = true
event-count = 2
event-ids-assigned? = true
event-types = [:p9p1/attempt-recorded :p9p1/occurrence-recorded]
partial-success? = false
projection-count = 2
projection-reasons = []
returned-anomaly = nil
returned-reason = nil
returned-status = :recorded
tagged-to-intake? = true

=== immutable corruption before intake ===
authorization-allows-tenant? = true
authorization-denies-missing-tenant? = true
event-count = 1
event-ids-assigned? = true
event-types = [:p9p1/intake-failure-recorded]
partial-success? = false
projection-count = 1
projection-reasons = [:corrupt-or-missing-immutable-evidence]
returned-anomaly = nil
returned-reason = :corrupt-or-missing-immutable-evidence
returned-status = :failure-recorded
tagged-to-intake? = true

=== per-occurrence overflow ===
authorization-allows-tenant? = true
authorization-denies-missing-tenant? = true
event-count = 1
event-ids-assigned? = true
event-types = [:p9p1/intake-failure-recorded]
partial-success? = false
projection-count = 1
projection-reasons = [:per-occurrence-overflow]
returned-anomaly = nil
returned-reason = :per-occurrence-overflow
returned-status = :failure-recorded
tagged-to-intake? = true

=== whole-intake overflow ===
authorization-allows-tenant? = true
authorization-denies-missing-tenant? = true
event-count = 1
event-ids-assigned? = true
event-types = [:p9p1/intake-failure-recorded]
partial-success? = false
projection-count = 1
projection-reasons = [:whole-intake-overflow]
returned-anomaly = nil
returned-reason = :whole-intake-overflow
returned-status = :failure-recorded
tagged-to-intake? = true

=== competing delivery through SQLite CAS ===
authorization-allows-tenant? = true
authorization-denies-missing-tenant? = true
delivery-anomalies = [nil :conflict]
delivery-statuses = [nil :recorded]
event-count = 2
event-ids-assigned? = true
event-types = [:p9p1/attempt-recorded :p9p1/occurrence-recorded]
one-conflict? = true
partial-success? = false
projection-count = 2
projection-reasons = []
retry-after-conflict-status = :exact-replay
returned-anomaly = nil
returned-reason = nil
returned-status = :recorded
tagged-to-intake? = true

=== mechanism verdict ===
conclusions = ["existing Grain vector append + CAS is sufficient for atomicity" "CAS conflict needs domain readback/retry to converge to exact replay" "public hydration seam: orc/value-log-resolve-writes with full runtime context" "file-backed replay is stable because copied facts avoid rehydration" "changed bytes under an already accepted immutable trace are not distinguishable from exact replay without rehydration"]
exact-public-seam = :orc/value-log-resolve-writes
grain-cas-sufficient? = true
new-grain-primitive-required? = false
scratch-retained? = true
```

## Local artifacts

- `README.md` — question, boundaries and one-command runner.
- `src/p9p1_prototype/logic.clj` — portable pure planner and classifier.
- `src/p9p1_prototype/formatter.clj` — portable pure state/result formatter.
- `src/p9p1_prototype/main.clj` — thin real ORC/Grain batch harness.
- `EVIDENCE.md` — this captured answer and deterministic transcript.

Multiple scratch directories named `P9P1-PROTOTYPE-WIPE-ME-*` remain in the
operating-system temp directory from the compile, diagnosis and reproducibility
runs. They were intentionally not cleaned because the dispatch explicitly
forbade cleanup.
