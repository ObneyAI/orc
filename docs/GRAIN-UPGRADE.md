# Upgrading ORC on published Grain

[One-page overview](ORC-GRAIN-EFFICIENCY.md) · [Coverage ledger](../specs/COVERAGE.md#grain-read-efficiency-and-event-compatibility) · [Rehearsal checklist](DETERMINISTIC-E2E-TEST-CHECKLIST.md#grain-read-efficiency-and-trace-parity)

This change keeps the tenant event store, transaction history and external value files. It changes how ORC reads them and how it decides whether a write is still needed. **Give each release its own projection cache.** No history rewrite or Grain patch is part of this library change. Rehearse any separate application migrations before rollout.

## 1. Check what the application actually loads

| Dependency | Revision used in the rehearsal |
|---|---|
| Published Grain libraries | [dfb3c6a](https://github.com/ObneyAI/grain/commit/dfb3c6aea1190f91b045a74ae49c228cb6dbe852) |
| External graph library, when installed | [962ca24](https://github.com/ObneyAI/ontology/commit/962ca241379f14dcf73c066310701b1a70c58975) |
| ORC before this change, for the cost comparison | [6d8a228](https://github.com/ObneyAI/orc/commit/6d8a228fe05f28a7cfc1d4ee0768e2d968063030) |
| Earlier ORC writer and rollback reader | [7baf037](https://github.com/ObneyAI/orc/commit/7baf0371a23a6671da52ec6f490fcfae152b0144) with the published Grain revision above |

The graph library owns concepts, relationships, graph state and graph queries. ORC's optional learning integration selects workflow evidence, classifications and scores. The graph library now uses Grain’s supported snapshot API, including when no cache is provided. An application using only the engine can keep its existing package selection.

Inspect the assembled application classpath as well as its dependency files. A direct Git pin, an old compatibility directory or a transitive override can load a different implementation. Align all Grain artifacts, schema utilities and installed ORC add-ons. Confirm the resources for the event store, read-model processor, ORC commands and projections resolve from the expected revisions. Consumer imports should use the [public interfaces](../README.md#upgrading-existing-installations).

## 2. What changes during a run

### Workflow and values

ORC keeps the workflow definition recorded at the start of an execution separate from its changing values. It reads the current value references and resolves the keys an operation needs. The original start, execution, node, iteration and visit determine ownership. A shared budget tag can select a child event as well as its parent's events. It cannot transfer the child's values or completion to the parent.

The keyed models for authored nodes, draft seeds and published versions remember the last position checked, even when a lookup finds no edits. Otherwise a run on an unchanged workflow can keep checking the same growing interval. Version lookups retrieve the requested snapshot by sheet and version number. A later edit affects the next draft. Old executions keep their recorded definition. The evaluator can read the small eligibility result of the node model independently of its full state.

A worker can reuse a decoded view while the same context and observed tenant position still match. Weak references allow collection. Grain's scoped keyed projections remain authoritative and can rebuild from events on a cold cache. Late readers can still read a completed run. Code that asks for full execution history or reconstructs a full trace still pays for that history.

### Trace publication

The terminal processor, timeout path and late-evidence handlers can all learn about the same result. A normal run no longer tries to create the same trace repeatedly. The last routing summary and the tree completion can share a guarded append. A new trace has one creation event. An unchanged retry writes nothing. A genuine late summary or result can produce a refresh that retains earlier evidence. Legacy summaries written in separate transactions remain readable. A re-tick keeps its own parent links and running completion.

Coordination inside a worker avoids unnecessary assembly. Grain's conditional append decides races across workers. In a two-process test both writers attempted the same creation and then a refresh. Exactly one of each committed. A conflict is still expected under real contention. Arbitrary errors remain errors.

### Completion, cancellation and recovery

One Grain read session supplies the lifecycle, any delivery identity and, when applicable, the researcher's current campaign. Progress is taken from the earliest checked position of the projections used. A conditional append inspects just the relevant event types after that position. Adding a separate head lookup after validation would leave a gap for a concurrent cancellation.

A parent cancellation may carry only the parent's tag. Grain intersects tags, so a child checks the typed concurrent tail for its actual ancestors instead of asking for events carrying every ancestor tag. A standalone run can also constrain that tail to its own tick. Each ancestor is visited at most once. Concurrent ownership, duplicate visits, stale researcher durations and competing re-ticks are checked at the write boundary.

A manual cancellation stays cancelled. A caller deadline keeps its timeout evidence even if an ancestor then prevents a second terminal fact. Resuming a named poller between a committed iteration and its checkpoint does not start the iteration twice. Ordinary no-op deliveries omit the optional events field, avoiding empty transactions. Required checkpoint writes and explicit conditional appends keep their original semantics. Clients inspecting raw command replies should handle a missing optional events field as no emitted events.

A checkpointed researcher can receive the same start twice. If the first worker has already saved its progress, the second can see a checkpoint that did not exist when the start was recorded. ORC now checks the start against the previous claim during the conditional write. A stale delivery can neither take the next model call nor fail the queued worker if its own claim encounters an error. An explicit recovery still uses its assigned epoch. This check adds no event or separate read.

Recovery starts from active work and reads the typed history it needs for the affected execution. Map recovery preserves dispatch reservations, input identity and per-visit outputs. An interrupted map opened two selected files instead of fifteen in the recording-file-store test. A new worker reconstructs its own state. The existing limits on nested map recovery still apply.

### Shutdown with work in flight

A timeout can return while consumer code is still handling an interrupt. Hosts that supervise shutdown can supply `:orc/acquire-background!`. It takes no arguments and returns a release function, or `nil` once shutdown starts. Stop admitting new work, stop the subscribers, then wait for every release before closing the cache and store. Keep tracking submitted trace tasks through `:orc/submit-background!` as well. Hosts that omit the hooks continue to manage resource lifetime themselves.

Recovery can replace the local promise for a delegated result. A host can provide `:orc/on-background-stop!` to wake a delegate whose old promise would otherwise wait until its deadline. The hook accepts a callback, registers it under the same lock as admission and returns an unregister function. If shutdown already started, run the callback immediately. Retiring a local wait leaves the child, the parent and the replacement observer intact. Ordinary callers still wait for their result.

Queued work keeps its lease until the worker starts. A cancelled or rejected task cannot keep renewing an abandoned start. Running workers release their access after their last command, including failure handling. These checks use process memory and add no events.

The tenant poller tests use Grain’s real executor and LMDB. Its pool can finish draining before native cleanup of a reader thread. The fixture keeps those idle threads alive through cache closure, then joins them. This changes only the test host. Verify the application’s shutdown and restart with its own worker pool and cache.

### History, evaluation and learning

- Trace pages select identities, ordering, filters and totals before loading full details. A repeat of a settled sheet page with 4,096 older traces read zero events on both SQL stores. A first catalog build read 4,098 records. A late revision brought in one new row per affected view. Rename, deletion, time offsets and tenant boundaries are tested separately.
- A family of one parent, 129 children and one grandchild used six batched requests for usage, down from 262. The result stayed at 396 tokens and the same reported cost. Sibling outputs are indexed by their owning execution. Repeated visits to one node retain distinct input and output sources.
- Cached and event-store-only evaluation use the latest durable trace revision. This corrects the old raw path, which could see stale or repeated evidence. The tests cover attachments, origin exclusions, missing files, explicit nulls, rejected writes and score updates. Work on a selected node does not require opening unrelated value files.
- Classification and learning use the recorded assignment, target and occurrence, with incremental indexes and bounded batches for evidence. A repeated proposal keeps its original call identity and token charge. The external graph library continues to handle graph reads.

## 3. What the counters mean

The workload executes one sequence with one value written per code step. It waits for a complete trace. The table shows one local SQLite comparison. PostgreSQL produced the same request, head, event and append counts at 128 steps. Small differences in returned rows can arise from asynchronous delivery.

| Steps | Event requests before → after | Separate head checks after | Records returned before → after | Domain events on both | Successful appends before → after |
|---:|---:|---:|---:|---:|---:|
| 1 | 66 → 31 | 16 | 77 → 27 | 7 | 6 → 5 |
| 8 | 185 → 73 | 58 | 700 → 83 | 28 | 20 → 19 |
| 16 | 321 → 121 | 106 | 2,072 → 147 | 52 | 36 → 35 |
| 32 | 593 → 217 | 202 | 6,929 → 275 | 100 | 68 → 67 |
| 64 | 1,137 → 409 | 394 | 25,088 → 531 | 196 | 132 → 131 |
| 128 | 2,225 → 793 | 778 | 95,200 → 1,043 | 388 | 260 → 259 |

**Why there are still hundreds of requests.** For this sequence, event requests grew by six per step plus 25 per run. Delivery, value metadata, cancellation, routing progress and root completion all need current facts. There were also six tenant-position checks per step plus ten per run. Counting these checks alongside event requests gives 1,571 read operations versus 2,225 on the baseline. These figures count public store calls. A single call can issue several database statements. A head check returns just a position.

**Conditional work.** The baseline invoked five append predicates and consumed two records in them. The new run invoked 131 predicates inside writes. They consumed zero prior records in this uncontested sequence. Checking the write still costs database work. Intervening writes can add matching records. An independent test inserted 32 unrelated completions before another nested handback and confirmed that its guard did not rescan them.

**Storage and cache.** At 128 steps, 388 domain events plus one marker per successful append gave 648 records before and 647 after. Two refused duplicate creates had never added records. Workflow history remained about 293 KB, including about 57 KB for the trace. One legitimate late revision can add a trace-sized record and another marker.

The event records delivered to the application fell from about 96.1 MB to 1.01 MB. These are estimates from uncompressed Nippy serialization, including repeated records. They exclude transport framing, indexes and database pages. The local cache wrote 10.59 MB before and 0.61 MB after. Cache reads fell from 21.47 MB to 14.63 MB by volume, while the number of small cache lookups rose from 1,818 to 18,281. Smaller runs can do more local cache work. Keep the cache local to the worker and measure the actual application.

### Learning has a cold-start cost

The cross-workflow test selected 128 older completions among 8,192 unrelated ones. The earlier implementation made 261 requests and consumed 8,320 completion rows for each inspection. The new cold index made 29 requests and consumed 8,448 rows, including the selected evidence. It wrote about 3.08 MB of cache data. A warm repeat and a read after clearing process memory each made 27 requests, consumed 128 rows and wrote no cache data. Adding one relevant completion required 33 requests and 131 rows. Keep the durable cache between restarts of the same release.

### Latency and memory

Each measurement compares ORC at 6d8a228 with this release. Each combination used separate JVMs on the same machine, a 2 GiB heap limit, three warm-up executions and 20 measured repetitions of a single workflow. We varied the order of the builds. Quiet runs suppressed application logs. Default runs used the normal logging configuration. The program timed the blocking execution and verified the complete trace afterward. The measurements exclude a real model or application network round trip.

| Store | Logging | Steps | Median ms | p95 ms | Median allocated MB | Heap after GC, MB | Peak resident MB |
|---|---|---:|---:|---:|---:|---:|---:|
| SQLite | quiet | 32 | 188 → 127 | 206 → 169 | 496 → 120 | 72 → 75 | 892 → 1,422 |
| SQLite | quiet | 128 | 1,845 → 598 | 1,958 → 682 | 5,836 → 922 | 72 → 76 | 895 → 939 |
| SQLite | default | 32 | 184 → 126 | 208 → 155 | 496 → 119 | 72 → 75 | 891 → 1,357 |
| SQLite | default | 128 | 1,736 → 596 | 1,807 → 686 | 5,838 → 906 | 72 → 75 | 919 → 1,486 |
| PostgreSQL | quiet | 32 | 814 → 501 | 880 → 558 | 504 → 134 | 74 → 77 | 866 → 970 |
| PostgreSQL | quiet | 128 | 4,565 → 1,948 | 5,465 → 2,322 | 5,935 → 962 | 74 → 77 | 900 → 983 |
| PostgreSQL | default | 32 | 736 → 470 | 821 → 556 | 500 → 137 | 73 → 77 | 894 → 1,292 |
| PostgreSQL | default | 128 | 4,419 → 2,018 | 4,980 → 2,312 | 6,018 → 979 | 74 → 77 | 878 → 1,087 |

Allocated bytes are the sum of JVM thread allocations during execution. Objects can be collected and memory reused many times in one run. Heap after a requested collection is a point measurement at the end of the series. Peak resident memory is the high point for the entire process, including JVM startup and native memory, from the macOS `time -l` command. Sizes use decimal MB. These local samples are directional. They do not establish an application memory limit or a production latency target.

At 128 steps on SQLite with quiet logging, median allocation fell from 5.84 GB to 0.92 GB. Peak resident memory rose in all eight comparisons above. We repeated the 128-step quiet SQLite test with GC logging. With a 512 MiB heap limit, peak resident memory went from 692 to 684 MB and collection count during the 20 measured runs fell from 838 to 132. With a 2 GiB limit, peak resident memory went from 868 to 957 MB and collections fell from 564 to 121. The candidate used about 3 MB more heap after collection in both repeats. These measurements establish lower allocation and fewer collections. They do not establish lower peak memory or isolate the cause of every peak. Test under the host’s actual limits before resizing.

### Repeating the same workflow

An intermediate build looked efficient in row counts while repeated calls slowed down. One SQLite query for unchanged definitions took 1.24 seconds on the nineteenth 80-step run and returned zero records. It started after the last edit each time. A lookup for the published version did the same. With the keyed models, both lookups took about 4 ms each at the same point in separate diagnostic runs. The repeated draft lookup also went from loading 81 records for a declaration and 80 edits to loading zero. With the evaluator installed, 80 eligibility checks on a settled 80-step workflow with no judges loaded 86 KB from cache, down from 2.11 MB in the intermediate build.

### Large histories and physical database work

On fresh fixtures with 1,000 and 100,000 unrelated value events, the sequence, map, delegation and large-value cases returned 47, 70, 99 and 43 records respectively. They returned the same counts on a fresh PostgreSQL fixture with one million unrelated value events. Twenty warmed repetitions returned 38 records per run and four concurrent runs returned 152 records on each store.

**A cold page can still read a long history.** The history test requests the global runs page, one sheet page and four execution families. The fresh million-event PostgreSQL fixture returned 103 records on first inspection, 47 on repeat and 130 after reopening with an empty cache. Each invocation of the full test adds relevant workflow activity to the tenant. On reused million-event fixtures, one reopen returned 346 records on SQLite and 454 on PostgreSQL.

In an extra PostgreSQL run after eight batches of workflow activity, the reopen exceeded the 500-record test budget. We accounted for all 508 records in 14 queries. The global catalog read 232 trace events, the selected sheet's detail index read 200 of those again, sheet metadata added 29 records and the four families added 47. None of the million unrelated values reached ORC. The repeat with warm projections needed just the 47 family records. The budget applies to one workload per fresh seed. It does not bound rebuilding both indexes with a growing history of relevant traces. Size that rebuild separately.

**PostgreSQL.** We recorded plans on PostgreSQL 16. On the fresh tenant, 78 of 1,520 tagged reads visited at least one million entries in the tenant/type index and returned just 1–23 records apiece. PostgreSQL combined a selective tag bitmap with a broad tenant or type bitmap. Of those 78 reads, 72 used generic plans for ticks and six used parameter-specific plans for sheets. On the reused tenant, 70 of 1,372 tagged reads reached a million entries. All 70 used generic plans. The diagnostic that checks for this work failed on both tenants. No sequential scan of the events table appeared in either run.

We replayed four query shapes with identical parameters in a read-only transaction. For a representative typed tick lookup the generic plan read 1,000,894 entries from the tenant/type index and took 15–29 ms. A parameter-specific plan took 0.12–0.21 ms. In another workload run forcing parameter-specific plans on the test connections, none of 1,393 tagged reads crossed a million entries. The sheet results above show why that setting cannot guarantee small reads. Planning also has a cost. ORC leaves the host's connection policy alone.

**SQLite.** A separate query-plan probe for a busy sheet tag and an event-type filter returned no matching records but used about 40 million virtual-machine instructions. The tag itself matched one million rows. Tick-scoped lookups on the same dataset were much smaller. A broad tag can still be expensive even with an index.

Repeat the application workload on an isolated restore with enough executions per connection for prepared plans to be reused. Inspect the slowest queries, index rows, buffers, planning time and execution time alongside returned records. Keep parameter logging confined to synthetic fixtures. Treat a large or growing scan on an interactive path as a release issue for that host.

## 4. Replay and rollback

The rehearsal uses isolated tenants, real SQL stores and a fresh JVM for the old writer, upgrade and rollback. No live provider or production service is needed. Each stage compares prior event IDs. The earlier reader verifies the upgraded data before a separate legacy retry probe deliberately exercises the old writer again.

| Scenario | Before | After upgrade | After rollback reads | Evidence |
|---|---:|---:|---:|---|
| Saved code workflow | 87–89 | 105–107 | 105–107 | Three earlier results, one new result, recorded definitions and source IDs |
| Scripted model | 36 | 56 | 56 | One call per execution, seven tokens and no rollback call |
| Interrupted workflow | 28 | 37 | 37 | Resume the pending leaf once and leave cancelled work stopped |
| Delegation | 74 | 103 | 103 | Parent and child links, outputs, usage and idempotent retry |
| File-backed delegation | 74 | 103 | 103 | Original references, file hashes and failure when bytes are missing |
| Researcher | 22 | 24 | 24 | Six checkpoints, restored variables, maximum of 90 ms, last observation of 22 ms, one completion |
| Trace catalog | 8,196 | 8,198 | 8,198 | 4,096 traces, an accepted correction and the same identities on rollback |

These counts include transaction markers. Asynchronous trace publication can produce an extra valid revision. The old writer can still emit an empty marker on a command retry. The upgrade avoids that marker without suppressing the guard or the checkpoint where either is required.

### Reproduce locally

Use a separate checkout of the comparison revision for timing. Run from the new ORC checkout. Set no API keys or live-provider test flags. SQLite is the default. To repeat the same tests on PostgreSQL, supply `ORC_TEST_PG_PORT` and `ORC_TEST_PG_PASSWORD` for a **disposable local** server on `127.0.0.1` with database and user `orc`. The tests append data. Never point them at a shared or deployed database. Run one benchmark JVM at a time when measuring latency. Seed a new tenant for each workload matrix invocation.

```sh
unset OPENROUTER_API_KEY ORC_OPENROUTER_E2E_TESTS ORC_INTEGRATION_TESTS
bench="$PWD/development/bench"
ORC_PROFILE_READ_BYTES=1 ORC_CHECK_READ_BUDGETS=1 \
  clojure -J-Xmx2g -M:dev:test "$bench/grain_reads.clj" 1 8 16 32 64 128
ORC_CHECK_READ_BUDGETS=1 clojure -J-Xmx2g -M:dev:test "$bench/learning_reads.clj"
for steps in 32 128
do
  clojure -J-Xmx2g -M:dev:test "$bench/grain_reads.clj" --steady "$steps" 20
done

scratch=$(mktemp -d)
for n in 1000 100000 1000000
do
  clojure -J-Xmx2g -M:dev:test "$bench/seed_history.clj" "$scratch/load-$n" "$n"
  clojure -J-Xmx2g -M:dev:test "$bench/workload_matrix.clj" "$scratch/load-$n"
done
for scenario in workflows history files
do
  bash "$bench/upgrade-replay.sh" "$scenario"
done
```

For the comparison run, keep `bench` pointing at these scripts and change to the earlier checkout. Omit `ORC_CHECK_READ_BUDGETS` there, run the same counting and steady-state commands, and give `learning_reads.clj` the `--control` argument. The earlier checkout must resolve its own dependencies. Tests also cover genuine two-writer races, late trace corrections, previous projection shapes, single-connection reads and process loss at six optimizer recovery boundaries.

## 5. Application release decision

1. **Archive the actual deployed artifact and configuration.** Record every resolved library, compatibility path, model setting, processor identity and projection directory. Retain the old cache for rollback. Determine whether the host makes direct use of raw command replies, trace revisions or transaction grouping.
2. **Rehearse on an isolated restore.** Preserve the original event store, tenant boundaries, transaction markers, checkpoint positions, references and value objects. Block outbound effects, providers, timers and unsupervised processors. Compare old and new reads of active, cancelled, timed-out, delegated, mapped, refreshed, file-backed and historical runs. Compare outputs, projections and returned IDs.
3. **Test recovery with recorded effects.** Resume interrupted work in the restore, including a retry after a checkpoint. Prove that charges, tool effects and completed items are not duplicated. Verify the old packaged reader against the new writes. Test rollback with the old worker and its own cache. Do not reset processor checkpoints to make a test pass.
4. **Measure cold and warm behavior.** Check the first index build, allocation, cache space, query plans and tail latency at the application's cardinality. Stop old workers, wait for outstanding work to finish and start one release per tenant with exclusive processor ownership. Keep the event store and value files intact.
5. **Stop on a mismatch.** Hold rollout for missing evidence, changed output or identity, repeated effects, stale ownership, unresolved file references, unbounded reads or a failed rollback. A rollback switches workers and releases. It must preserve events written since cutover.

Two limits deserve explicit checks. The SQL event codec can materialize a standalone Clojure map entry as a vector before ORC verifies a sandbox hash. Both cacheless and cached reads of that particular fixture detected a mismatch. ORC preserves exact shapes for intact source facts in its own projection cache. Do not bypass hash verification or silently rewrite historical data. Applications using these values must resolve the mismatch before rollout. Also, a keyed projection or targeted request does not change the physical SQL planner or guarantee the behavior of a custom store. Inspect the query plans and failure semantics in the host.

The library rehearsal does not certify any particular deployed application. **UPGRADE-2 remains open** until that application's packaged runtime, representative stored history and rollback pass together.
