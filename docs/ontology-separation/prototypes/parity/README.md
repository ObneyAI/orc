# Behaviour-parity harness

PARITY.md explains the method, the rules and the results. This folder holds the scripts. The recordings (2–42 MB each) and run outputs are not in the repository; they lived in the session scratchpad that produced them.

## Files
**Core:**

| File | What it does |
|---|---|
| `replay.clj` | Record, replay and extend model calls at `litellm.router/completion`. It also holds the noise rules. |
| `replay_selftest.clj` | A self-test of `replay.clj` with a fake provider: `clojure -M replay_selftest.clj`. |
| `driver.clj` | Runs a scenario on main or the branch and writes `observations.edn`. |
| `compare.clj` | Compares two observation files. `PARITY_BRANCH_COMPARE=1` adds the classified differences. |
| `until_clean.sh` | Reruns the driver until a run is clean. |
| `rate.sh` | Runs N replays and classifies their misses. |
| `scenario-t1.edn`, `scenario-t2a.edn`, `scenario-t2b.edn` | The three parity scenarios. Tier 2b never switches learning on, so it shows that nothing counts while learning is off. |
| `scenario-guidance.edn` | A behaviour scenario (not a parity one): the researcher's own node type learns from one run, and the next run's prompt carries its guidance. |
| `equiv.edn` | Branch-only matching rules (empty). |

**Diagnostics:**

| File | What it does |
|---|---|
| `missdiff.py` | Shows where a miss differs from its closest recorded request. |
| `classify_misses.py` | Sorts a run's misses into kinds. |
| `near_twins.py` | Finds recorded requests that still differ after masking. |
| `fired.clj` | Lists which learning behaviours fired in each step. |
| `enrich_timing.clj`, `race_margin.clj`, `corrob.clj` | Timing of enrichment, corroboration and the next prompt. |
| `refusals.clj`, `resv.clj`, `resv2.clj` | Refused appends and rejected provider-call reservations. |
| `state_diff.clj`, `cmp_types.clj`, `cmp_sample.clj` | Read a comparison report. |
| `search_probe.clj`, `search_cmp.clj` | The full ranked description search on each side, and their comparison. |
| `claim_write_bench.clj` | Times ORC's claim-recording command on each side. |

## Running
The shell scripts set `P=` to the scratchpad directory of the session that wrote them; change it to this folder's location first. Each run starts orc-dev in the worktree it runs from, so run one at a time.

Record main live, then extend it until a clean run needs no live call:
```sh
REC=$P/t1/recording.edn $P/until_clean.sh ~/Desktop/Code/orc-main-baseline extend $P/t1/runs/main-ext 8 $P/scenario-t1.edn
```

Two clean replays of main (the control), then the branch:
```sh
REC=... $P/until_clean.sh ~/Desktop/Code/orc-main-baseline replay $P/t1/runs/main-A 8 $P/scenario-t1.edn
REC=... $P/until_clean.sh ~/Desktop/Code/orc-main-baseline replay $P/t1/runs/main-B 8 $P/scenario-t1.edn
REC=... EQUIV=$P/equiv.edn $P/until_clean.sh ~/Desktop/Code/orc-ontology-separation replay $P/t1/runs/branch 8 $P/scenario-t1.edn
```

For tier 2a, add `SYNC=1` to every run, so both sides apply synchronizations S1 and S2.

Compare:
```sh
clojure -M compare.clj <branch>/components/orc-service/src/ai/obney/orc/orc_service/core/names.clj main-A/observations.edn main-B/observations.edn control.edn
PARITY_BRANCH_COMPARE=1 clojure -M compare.clj <names.clj> main-A/observations.edn branch/observations.edn branch.edn
```

The model calls need `OPENROUTER_API_KEY` when recording or extending. Replays use a fake key, so a request with no recorded answer can never reach the provider.
