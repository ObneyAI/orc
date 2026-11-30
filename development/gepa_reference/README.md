# GEPA reference runs

This directory records golden runs of the real Python `gepa` library. ORC's GEPA
is replayed against these files step by step.

- Library: `gepa` 0.1.4, upstream commit `8b0ce6cd99a234f6b74daf37558a2ac0ce18f975`.
- Interpreter: CPython 3.12 (recorded with 3.12.8).
- Recorder: `record_runs.py` (this directory). Task data: `task.json` (this directory).
- Golden files: `components/gepa-service/test/resources/gepa_reference/*.json`.

The recorder makes no network calls and patches nothing in the library. The
reflection LM is a local scripted function. The task is a pure function of the
candidate text and the example.

## Regenerate

The virtual environment lives outside the repository. Create it and install the
exact version:

```sh
python3.12 -m venv /path/to/gepa-venv
/path/to/gepa-venv/bin/pip install gepa==0.1.4
```

Run from the repository root:

```sh
PYTHONHASHSEED=0 /path/to/gepa-venv/bin/python development/gepa_reference/record_runs.py
```

The script re-executes itself with `PYTHONHASHSEED=0` when that variable is not
already `0`. It refuses to run on any `gepa` version other than 0.1.4 or any
interpreter other than CPython 3.12. `--out-dir DIR` writes elsewhere and
`--runs a_defaults_seed0,c_merge_seed0` selects runs.

Two successive runs write byte-identical files. The installed 0.1.4 package is
file-identical to upstream commit `8b0ce6cd` for every library file that was
compared (see "Library identity" below).

## The task

`task.json` holds the fixed inputs.

- Two components: `planner` and `writer`. The seed candidate is
  `planner = "Plan the steps and verify the result."`,
  `writer = "Write the final answer."`.
- Vocabulary: `verify`, `cite`, `units`, `round`, `sign`, `order`.
- Trainset: 10 examples (`split` "train", `index` 0-9). Valset: 8 examples
  (`split` "val", `index` 0-7). Library data ids are the list indices.
- Each example lists required keywords per component (`needs`), 4 in total, so
  every score is a multiple of 0.25.
- Score = (required keywords present in the matching component's text) / 4.
  A keyword is present when its lowercase word appears among the
  `[a-z]+` tokens of the component text.
- Output (the "Generated Outputs" value) names, per component, which vocabulary
  keywords the text contains. Feedback is `All 4 required keywords are present
  (score S).` or `Score S. Missing required keywords - comp: kw, kw; comp: kw.`
- `make_reflective_dataset` mirrors the library's default adapter: one record
  per example with `Inputs`, `Generated Outputs`, `Feedback`, for the single
  selected component.
- Scripted reflection LM: the N-th call (0-based, counting every call including
  retries) returns the N-th entry of `scripted_reflection_responses` (80 entries).
  Entry kinds: fenced response with prose around it, fenced with a language
  tag, unfenced prose, an opening fence only, a closing fence only, two fenced
  blocks, empty text, whitespace only, and `raise`. Entries 6, 7 and 20 raise
  `RuntimeError`. The library retries a failed reflection once per task, so
  entries 6 and 7 together make one iteration produce no proposal, and
  entry 20 fails and is recovered by the retry (entry 21).

## Runs

| File | Configuration (all other arguments are library defaults) |
| --- | --- |
| `a_defaults_seed0.json` | `seed=0, max_metric_calls=220` |
| `b_defaults_seed1.json` | `seed=1, max_metric_calls=220` |
| `c_merge_seed0.json` | `seed=0, max_metric_calls=300, use_merge=True, max_merge_invocations=3` |
| `c2_merge_seed16.json` | `seed=16, max_metric_calls=300, use_merge=True, max_merge_invocations=3` (a merge with a both-parents-differ component and equal parent averages) |
| `d_no_skip_perfect_seed0.json` | `seed=0, max_metric_calls=220, skip_perfect_score=False` |
| `e_minibatch2_seed0.json` | `seed=0, max_metric_calls=220, reflection_minibatch_size=2` |

Each file's `summary` block gives iteration count, outcome counts, program
count, metric calls, best program, frontier ties and dominated programs.

## File schema

Top level (`schema` = `gepa-reference-run/1`): `run_id`, `description`,
`library` (name, version, commit, python major.minor, pythonhashseed),
`inputs`, `initial`, `iterations`, `final`, `summary`.

`inputs`: `task_name`, `vocabulary`, `seed_candidate`, `trainset`, `valset`,
`optimize_kwargs` (arguments that differ from the library default),
`library_defaults_in_effect`, `scripted_reflection_responses`.

`initial`: `seed_valset_evaluation` (scores by val id, average),
`total_metric_calls` (the seed evaluation, equal to the valset size),
`seed_adapter_evaluations`.

Each entry of `iterations` (iteration numbers are 1-based and equal the
library's `state.i + 1`):

| Field | Meaning |
| --- | --- |
| `iteration`, `state_i` | Library event iteration number and 0-based `state.i`. |
| `num_programs_before`, `total_metric_calls_before` | State at iteration start. |
| `selection_pool_at_start` | The list the Pareto selector draws from, with multiplicity (built by the library's own selection function with a stub that captures the list). |
| `frontier_at_start`, `frontier_after` | Per val id: programs on the frontier, best score; `dominators`; fronts after dominated programs are removed. |
| `merge` | `null` when merge is not configured. Otherwise `invoked`, `attempted`, and for an attempt: `parent_ids`, `id1`, `id2`, `ancestor`, `merged_candidate`, `subsample_ids`, `id1_subsample_scores`, `id2_subsample_scores`, `new_program_subsample_scores`, `component_relations`, `parent_average_scores`, `ancestor_average_score`, `accepted`, `rejection_reason` or `new_candidate_idx`. |
| `parent` | `index`, `candidate`, `val_score` of the selected parent. |
| `minibatch_ids`, `trainset_size` | Sampled minibatch (train indices). |
| `parent_minibatch_scores` | Parent scores on the minibatch. |
| `skipped` | `null` or `{reason, scores, candidate_index}`; reason `all_scores_perfect`. |
| `component` | Component(s) selected for reflection (list of one). |
| `reflective_dataset` | The records handed to the proposal step. |
| `reflection_prompt`, `reflection_raw_output`, `proposed_instruction` | Per component: prompt text, raw LM output, extracted instruction. |
| `child` | `candidate` and `minibatch_scores` of the proposed child (reflective iterations that reached evaluation). |
| `accepted`, `rejection_reason` | Reflective acceptance verdict and the library's reason text. |
| `valset_evaluation` | Full valset evaluation of an accepted program: `candidate_index`, scores by val id, `average_score`, `is_best_program`, `parent_ids`. |
| `pareto_front_update` | `new_front`, `displaced_candidates` from the library event. |
| `budget_events` | Each `increment_evals`: used, delta, remaining. |
| `reflection_calls` | Every reflection LM call in the iteration: `call_index`, `prompt` (verbatim), `response`, `error`. |
| `reflection_failed_calls` | Call indices that raised. |
| `adapter_evaluations` | Every adapter `evaluate` call: split, indices, `capture_traces`, candidate, scores. |
| `log` | The library's log lines (tracebacks are replaced by a placeholder). |
| `library_trace` | The library's own `full_program_trace` entry for the iteration. |
| `outcome` | One of `reflective_accepted`, `reflective_rejected`, `skipped_all_scores_perfect`, `reflection_failed_no_proposal`, `no_proposal`, `merge_accepted`, `merge_rejected`. Derived from the events above. |
| `proposal_accepted` | The `on_iteration_end` flag. |
| `num_programs_after`, `program_scores_after`, `total_metric_calls_after` | State at iteration end. |

`final`: `best_program_index`, `best_candidate`, `best_val_aggregate_score`,
`candidates`, `parents`, `val_aggregate_scores`, `val_subscores`,
`per_val_instance_best_candidates`, `discovery_eval_counts`,
`total_metric_calls`, `num_full_val_evals`, `best_outputs_valset`,
`reported_total_iterations_by_library_event`, `iterations_executed`,
`reflection_lm_calls_total`.

## Facts about library behaviour the files show

- Iteration events carry `state.i + 1`, so the first loop iteration is 1.
  `OptimizationEndEvent.total_iterations` is `state.i`, one less than the
  number of iterations executed. The files record both
  (`reported_total_iterations_by_library_event` and `iterations_executed`).
- The seed valset evaluation calls the adapter with `capture_traces=False`.
  Every later valset evaluation (accepted programs) goes through the library's
  default batch evaluation, which calls the adapter with `capture_traces=True`.
  Merge subsample evaluations use `capture_traces=False`.
- The metric-call total includes the parent minibatch evaluation of skipped
  iterations and the minibatch evaluations of rejected children.
- A reflection failure is retried once per task, so a single raising call
  does not skip the iteration.
- The merge code iterates a set of component-name strings, so its behaviour can
  depend on `PYTHONHASHSEED`. The recorder pins it to 0. These six runs gave
  identical iteration records under hash seeds 0, 1, 2, 3, 999 and 12345.

## Not observable without patching the library

- The positions of the shared `random.Random(seed)` stream. Only its effects are
  recorded: selected parent, minibatch ids, merge pair and ancestor, merge
  subsample ids.
- The epoch shuffle order and padding of the minibatch sampler. Consecutive
  `minibatch_ids` show the chunks it produced.
- Which component each merge component came from when two parents hold equal
  text. `component_relations` records equalities between the texts.
- The merge scheduler counters (`merges_due`, `total_merges_tested`,
  `merges_performed`). Their effects show as `merge.invoked` / `merge.attempted`.
- Time and cost. Reflection is scripted and the library's token estimates are
  not recorded.

## Library identity

The installed `gepa` 0.1.4 wheel is compared with a local copy of upstream commit
`8b0ce6cd`: the 21 library files present in the local copy
(`api.py`, `lm.py`, `gepa_utils.py`, `core/{adapter,data_loader,engine,state}.py`,
`adapters/default_adapter/default_adapter.py`,
`proposer/{base,merge}.py`,
`proposer/reflective_mutation/{reflection_lm,reflective_mutation}.py`,
`strategies/{acceptance,batch_sampler,candidate_selector,component_selector,eval_policy,instruction_proposal,proposal_sampling,proposal_selection}.py`,
`utils/stop_condition.py`) are byte-identical to the wheel's files.
The wheel's `core/callbacks.py` and `core/result.py` are not in the local copy and
are not compared.
