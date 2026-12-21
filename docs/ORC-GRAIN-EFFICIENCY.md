# How ORC uses Grain more efficiently

ORC runs workflows. Grain stores what happened. The upgrade lets ORC reuse what it already checked while preserving the history needed to explain a result, restart work or retry safely.

**Grain stays on published revision `dfb3c6a`.** ORC and the separate ontology library changed. Existing event IDs, transaction history and stored value files stay in place.

## What changed in one 128-step workflow

| Work per run | Before | After |
|---|---:|---:|
| Requests for events | 2,225 | 793 |
| Separate checks for new activity | 0 | 778 |
| Event records returned, including repeats | 95,200 | 1,043 |
| Estimated data returned | 96.1 MB | 1.01 MB |
| Data written to the local cache | 10.59 MB | 0.61 MB |
| Workflow events stored | 388 | 388 |
| Successful batches | 260 | 259 |
| Refused trace saves | 2 | 0 |

We ran the same 128 code steps on local SQLite and PostgreSQL. Each step wrote one value. Including the small activity checks, ORC made **29% fewer read calls** and received **99% fewer records**. Grain adds one transaction marker per successful batch, so total records stored fell from 648 to 647.

In 20 warmed runs with quiet logging, median execution of the 128 steps fell from 1.85 s to 0.60 s on SQLite and from 4.57 s to 1.95 s on PostgreSQL. Temporary allocations fell by about 84%. **Peak process memory rose in all eight comparisons.** Check the application’s memory limit and tail latency before rollout.

## Where the savings come from

1. **Read less per step.** ORC asks for the current run’s values, routing and cancellation status. Grain remembers how far the workflow definition, draft values and published versions have been checked, including checks that found no edits.
2. **Save one trace.** The old duplicate attempts produced error logs without adding events. An unchanged retry now does nothing. A genuine late result can still update the trace. The last routing decision and completion can share one transaction.
3. **Load only the values needed.** ORC separates the workflow from its changing values. A recovery test opened two needed files instead of fifteen. The evaluator checks a small list of eligible judges instead of loading every node.
4. **Resume safely.** ORC checks who owns each result and skips completed work. A timeout and an operator cancellation keep distinct outcomes. Retrying a learning proposal preserves the original token charge.
5. **Load smaller history pages.** ORC loads details for the runs on screen and groups related lookups. One usage report for 131 related runs went from 262 requests to six with identical totals.
6. **Reuse learning evidence.** A repeated learning lookup read 128 relevant completions instead of 8,320. The first lookup builds an index. The external ontology library manages the graph through Grain’s public snapshot API.

## What to check before rollout

Start each release with a fresh projection cache and keep the old cache for rollback. The first read can rebuild a long history even for a short page. Old-writer, upgrade and rollback tests covered 4,096 traces, interrupted work, child runs, researcher checkpoints and external files on both databases.

**Check real database work as well as returned rows.** In a million-event test, PostgreSQL sometimes examined a million index entries to return just a few records. A common tag was also expensive on SQLite. ORC leaves database settings alone. Rehearse each application on an isolated restore and compare its slowest calls before switching workers. See the [technical walkthrough](GRAIN-UPGRADE.md).
