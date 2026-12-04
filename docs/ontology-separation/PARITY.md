# Behaviour parity: main against the separation branch

This document answers one question: does every part of ORC that used the ontology behave the same now that ORC is a consumer of the ontology library? It describes the harness that tests this, every rule the harness applies and why, and the results. FINDINGS.md holds the investigation as it happened.

## What is compared
- **Main:** `bc8cbe90c`, the branch's merge base, in its own checkout (`~/Desktop/Code/orc-main-baseline`).
- **Branch:** `feature/ontology-separation` (`~/Desktop/Code/orc-ontology-separation`), against the library branch `feat/orc-separation-support`.
- **The parts exercised:**
  - tree-class classification (search, rerank, deferral, fresh mint, landing on an earlier class);
  - domain families;
  - birth claims and campaign claims;
  - emitted-tree enrichment and worked-pattern corroboration;
  - the injection of learned descriptions into later prompts;
  - the learning judges, on and off;
  - tree-class consolidation;
  - harvest;
  - wholesale descriptions for node types, node instances and emitted trees.

## How the harness works
The harness files are in `prototypes/parity/` (the recordings, 2–42 MB each, stay outside the repository).

1. **Record.** `replay.clj` sits at `litellm.router/completion`, the one function every ORC model call goes through. Record mode calls the real provider and writes each request and answer to an EDN-lines file.
2. **Converge.** A replay answers instantly, so it can take a path the live run did not. Extend mode replays what it can and calls the provider only for requests the recording lacks. Main is extended until a clean run makes no live call, so the recording covers the path main takes on replay.
3. **Replay.** Replay mode answers only from the recording, with a fake API key. A request that matches no recorded request is a miss: the request and its closest recorded twin are written to disk and the call throws.
4. **Run the scenario.** `driver.clj` runs a scenario file on either side and waits between steps until no model call is in flight and the event count has been still for 5 s. It records each step's events and the learned state read through ORC's ontology interface.
5. **Compare.** `compare.clj` compares two runs step by step. ORC's own events are compared as multisets, library events by type count, and the learned state target by target.

**A run counts only when it is clean.** In a clean run no checkpointed-researcher race fires (see "Known races in main"), and in replay no request misses. `until_clean.sh` reruns until a run is clean and keeps every discarded run.

**The controls.** Two clean replays of main must agree with each other before a branch comparison means anything. Every masking rule below was added because a main-against-main run differed.

## Matching rules (noise: differs between two runs of main)
| Rule | Why |
|---|---|
| uuids → `<uuid>` (aligned by position; answers' uuids translated) | random ids |
| ISO times → `<time>` | clock |
| `:timeout <n>` | the time left in the run's budget |
| `:orc/idempotency-key "sha256:…"` | a hash over per-run random ids; ORC's own `stable-options` drops it |
| `… succeeded \| <n> ms` | an emitted tree's run time |
| every `*-ms` number | wall-clock durations in traces quoted to judges |
| numbers under `*duration*` keys | `total-duration` in consolidation metrics |
| a description-search row's `"rank":<n>` | the order of exactly tied documents varies between runs of main |

Live answers pass through EDN before ORC sees them, as replayed ones do. A live JSON parse gives Integers where EDN gives Longs, and ORC prints them differently.

## Comparison rules
- **Left out:**
  - Grain's infrastructure events (`:grain/*`);
  - ORC's execution traces, which are built asynchronously from the log;
  - the timer-driven recovery scans.
- **Masked in events:**
  - every uuid except the driver's tick and sheet ids;
  - every `sha256:` value;
  - every `*-ms` and `*duration*` number;
  - every search row's `:rank`.
- **Learned state:** each target is keyed by its granularity, its identifier as recorded (only the driver's per-run sheet and tick ids are labelled) and the identifier's type. A key shared by two targets is reported. Inside a target's state, name-based (v3/v5) uuids are kept and other uuids masked.
- **Classified differences** (branch comparison only; the report counts each):

| Set aside | Decision |
|---|---|
| main's ColBERT index builds, reindex configuration and forced reindexes | D11 |
| the learning-judges switch under `:ontology/*` (main) or `:evaluation/*` (branch) | D10 |
| `:claim-ids` on the claim decision event; a claim's `:claim-id` form | D2 |
| `:birth-description` on the family mint event | D11, slice 30c |
| library event types (learning ontology against managed graphs) | D2, D12 (type counts are reported) |

## Synchronizations (tier 2a only; identical on both sides)
Main's learning system has background processors that react to the same events with nothing ordering them. Their outcome depends on which write lands first. The branch's claim-write path is slower, so the usual winner changes (see FINDINGS). These races are measured separately. To compare everything else, tier 2a enforces the order main usually achieves:
- **S1:** a tree-class description read waits (at most 3 s) until enrichment has handled every emitted tree completed so far.
- **S2:** a harvest decision waits (at most 3 s) until corroboration has handled every occurrence recorded so far.

Each run logs how often each synchronization waited and whether it timed out.

## Results
| Tier | Scenario | Control (main against main) | Branch against main |
|---|---|---|---|
| 1 | seed corpus, judges on, tree-class threshold 3, four researchers | identical | identical, with the classified differences |
| 2b | seed corpus, node-type and node-instance thresholds 3, one ordinary workflow six times | identical | identical, with the classified differences |
| 2a | researchers: consolidation, harvest (test gate: 3 occurrences, floors 0.4), emitted-tree consolidation (threshold 1), judges off | identical except where main takes one of two recorded paths (steps 13 and 15) | identical to the main run on the same path, with the classified differences, after slice 43e |

**Differences found:**
- **Fixed (slice 43e):** equally supported claims were ordered differently, because the separation's claim identities were not time-ordered. New identities sort in creation order (DECISIONS: D2 refinement).
- **Observed, no exercised effect:** a learning read with the string form of a uuid target id returns the target's description on the branch and nothing on main (9 reads in tier 1, 13 in tier 2a). Every prompt matched, so no exercised path reads that way.

**Write cost (fixed in part by lib 43g and ORC 43h):** a claim decision on the branch reads back the target's claims to rewrite the derived Living Description.
- Median claim-write time on orc-dev: main 0.3 ms; branch 24 ms (claims 1–80) and 65 ms (claims 81–160) before the fix, 13.5 ms and 37 ms after.
- Each write growing with the claim set is what changes which background write lands first in the races below.
- The rest of the gap needs a change in how the derived field is maintained (FINDINGS; open for the user).

**Found in main, alike on both sides:**
- Tree-class consolidation fails in tier 2a, because its evidence holds a value ORC cannot store (the durable-value check).
- Emitted-tree consolidation fails with "Input identity cannot be represented losslessly".
- A model-made key can reach a claim as a keyword with spaces.

## Tier 1 again, after the certainty pass and the consolidation port
The branch, with the library's certainty-pass slices, ORC's slices O1 to O10, the consolidation redesign and the fixes for main's bugs, replays main's tier 1 recording:
- **Every model request is identical to main's:** 0 misses, 0 live calls, no race.
- **ORC's events are identical except for three decided additions:** `:living-description/relevant-learning-event-recorded` (the learning gate counts each relevant event), `:living-description/tree-enrichment-considered` (the researcher waits for its tree's enrichment decision), and the lease a researcher's successor start carries (the resume-race fix).
- **The learned state:** no target differs and the families are equal. The branch alone holds the 9 targets read by a uuid's text form (decision 11), as in the first comparison.
- **Not ORC's:** symbols in events and outputs appear as `#sym` text, because the current driver writes them so and main's run predates that; the researchers' outputs differ only in wall-clock fields (start, end, duration and provider latency of each iteration).

## Known races in main (also present on the branch)
1. **Checkpointed-researcher race (fixed on the branch).** A recovery scan took a researcher's lease-less successor start for abandoned and started a duplicate; the loser's node start stayed in the history, and the winner's next provider-call reservation was rejected ("CAS failed"). The branch leases every successor start and admits a campaign reservation for any start of its execution.
2. **Enrichment against the researcher's next prompt (a guarantee on the branch).** On main the claim usually lands 10–20 ms before the read, and misses it in about 1 run in 8. The branch's researcher waits, bounded, for its tree's enrichment decision: 0 misses in 17 live tree completions.
3. **Harvest against corroboration (a guarantee on the branch).** On main both react to the same occurrence event, so which lands first changes the harvested copy (a strength's confidence of 0.40 against 0.50). On the branch corroboration is the first step of the harvest handler.

## Re-running
`prototypes/parity/README.md` gives the commands. The scripts hard-code the scratchpad directory of the session that wrote them, so change `P=` in the shell scripts first.
