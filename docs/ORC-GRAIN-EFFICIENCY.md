# How ORC uses Grain more efficiently

ORC runs workflows. Grain stores what happened. The upgrade lets ORC reuse what it already checked while preserving the history needed to explain a result, restart work or retry safely.

**Grain needs no code change or new release.** ORC moves its dependency from `dbf5b52` to the existing [Grain revision `dfb3c6a`](https://github.com/ObneyAI/grain/commit/dfb3c6aea1190f91b045a74ae49c228cb6dbe852). The separate [ontology library](https://github.com/ObneyAI/ontology/pull/3) uses that revision too. Existing event IDs, transaction history and stored value files stay in place.

## What changed in one 128-step workflow

| Work per run | Before | After |
|---|---:|---:|
| Requests for events | 2,225 | 793 |
| Separate checks for new activity | 0 | 778 |
| **All read calls** | **2,225** | **1,571** |
| Event records returned, including repeats | 95,200 | 1,043 |
| Estimated data returned | 96.1 MB | 1.01 MB |
| Data written to the local cache | 10.59 MB | 0.61 MB |
| Workflow events stored | 388 | 388 |
| Successful batches | 260 | 259 |
| Refused trace saves | 2 | 0 |

We ran the same 128 code steps on local SQLite and PostgreSQL. Each step wrote one value. The byte estimates come from SQLite. Including the small activity checks, ORC made **29% fewer read calls** and received **99% fewer records**. Grain adds one transaction marker per successful batch, so total records stored fell from 648 to 647.

In 20 warmed runs with quiet logging, median execution of the 128 steps fell from 1.85 s to 0.60 s on SQLite and from 4.57 s to 1.95 s on PostgreSQL. Temporary allocations fell by about 84%. **Peak process memory rose in all eight comparisons.** Check the application’s memory limit and tail latency before rollout.

## The eight goals

1. **Ask Grain for the right data.** ORC uses Grain’s indexed lookups and reads related facts together. A step asks for the current run’s values, routing and cancellation status.

2. **Skip unnecessary work.** A simple step skips map handling. A root run skips checks for a parent result. The example still needs about six event requests per step to check progress, ownership and whether work should continue.

3. **Reuse progress.** Grain remembers how far each definition, draft and published version has been checked. ORC can skip unchanged history, load just the needed values and release temporary state when work finishes.

4. **Save one accurate trace.** The old duplicate attempts logged errors without adding events. An unchanged retry now writes nothing. Genuine late results can still update the trace. The last routing decision and completion can share one transaction.

5. **Load smaller history pages.** ORC loads full details for the runs on screen. Evaluation checks which judges apply before loading their work. One usage report for 131 related runs went from 262 requests to six with identical totals.

6. **Resume safely.** ORC checks who owns each result, respects cancellations and skips completed work. A delayed copy of a researcher’s start cannot take the next model call or fail its successor. One recovery test opened two files instead of fifteen. Retrying a completed child result adds no empty transaction. Cancelled and rejected jobs stop renewing their leases. Supervised shutdown waits for active workers before closing storage.

7. **Reuse learning evidence.** ORC batches scores and examples. After building the index, a repeated lookup read 128 relevant completions instead of 8,320. A proposal retry keeps the original token charge. The separate ontology library uses Grain’s public snapshot API.

8. **Measure the database work.** Automated tests check ORC’s reads and writes. A million unrelated values stayed out of ORC’s results. PostgreSQL still examined a million index entries on 78 of 1,520 tagged reads. SQLite also did extra work for a common tag. Database planning and indexing stay with the host and Grain.

## What to check before rollout

Start each release with a fresh projection cache and keep the old cache for rollback. The first read can rebuild a long history even for a short page. On both databases, the old version wrote the data, the upgrade used it and the old version read it again. We tested 4,096 traces, interrupted work, child runs, researcher checkpoints and external files.

Rehearse each application on an isolated restore and check database plans, slow calls and memory before switching workers. See the [technical walkthrough](GRAIN-UPGRADE.md).
