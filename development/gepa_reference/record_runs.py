#!/usr/bin/env python3
"""Record golden reference runs of the real Python `gepa` library (v0.1.4).

Runs `gepa.optimize(...)` on a fully deterministic keyword task with a scripted
reflection LM and writes one JSON trajectory per run configuration. The
trajectory is assembled from the library's own callback events and its
`GEPAState` (read only), never from re-deriving the algorithm.

Usage (see README.md in this directory):

    PYTHONHASHSEED=0 <venv>/bin/python record_runs.py [--out-dir DIR] [--runs a,b,...]

No network calls are made. No library internals are patched.
"""

from __future__ import annotations

import argparse
import copy
import importlib.metadata
import json
import os
import re
import sys
from pathlib import Path
from typing import Any

# The library iterates `set`s of component-name strings when merging, so its
# behaviour can depend on the string hash seed. Pin it by re-executing.
if os.environ.get("PYTHONHASHSEED") != "0":
    env = dict(os.environ, PYTHONHASHSEED="0")
    os.execvpe(sys.executable, [sys.executable, *sys.argv], env)

import gepa  # noqa: E402
from gepa.core.adapter import EvaluationBatch  # noqa: E402
from gepa.gepa_utils import find_dominator_programs, remove_dominated_programs, select_program_candidate_from_pareto_front  # noqa: E402

EXPECTED_GEPA_VERSION = "0.1.4"
EXPECTED_GEPA_COMMIT = "8b0ce6cd99a234f6b74daf37558a2ac0ce18f975"
SCHEMA = "gepa-reference-run/1"

HERE = Path(__file__).resolve().parent
REPO_ROOT = HERE.parents[1]
DEFAULT_OUT_DIR = REPO_ROOT / "components" / "gepa-service" / "test" / "resources" / "gepa_reference"

# ---------------------------------------------------------------------------
# Run configurations. Everything not listed here is the library default.
# ---------------------------------------------------------------------------

RUNS: dict[str, dict[str, Any]] = {
    "a_defaults_seed0": {
        "description": "Library defaults, seed 0.",
        "optimize_kwargs": {"seed": 0, "max_metric_calls": 220},
    },
    "b_defaults_seed1": {
        "description": "Library defaults, another seed (seed 1).",
        "optimize_kwargs": {"seed": 1, "max_metric_calls": 220},
    },
    "c_merge_seed0": {
        "description": "use_merge=True with max_merge_invocations=3.",
        "optimize_kwargs": {"seed": 0, "max_metric_calls": 300, "use_merge": True, "max_merge_invocations": 3},
    },
    "c2_merge_seed16": {
        "description": "use_merge=True, max_merge_invocations=3, seed 16: a merge where both parents differ from the ancestor in a component and have equal average scores (random tie-break).",
        "optimize_kwargs": {"seed": 16, "max_metric_calls": 300, "use_merge": True, "max_merge_invocations": 3},
    },
    "d_no_skip_perfect_seed0": {
        "description": "skip_perfect_score=False, seed 0.",
        "optimize_kwargs": {"seed": 0, "max_metric_calls": 220, "skip_perfect_score": False},
    },
    "e_minibatch2_seed0": {
        "description": "reflection_minibatch_size=2, seed 0.",
        "optimize_kwargs": {"seed": 0, "max_metric_calls": 220, "reflection_minibatch_size": 2},
    },
    "f_duplicate_rows_seed0": {
        "description": "Identical rows in the trainset and the valset (picks of task.json rows by position), seed 0.",
        "optimize_kwargs": {"seed": 0, "max_metric_calls": 220},
        "picks": {"train": [0, 1, 2, 0, 1, 3, 0, 4, 2], "val": [0, 1, 0, 2, 0, 3, 1, 1]},
    },
}

# The optimize() arguments that the recorder sets itself and that are echoed
# into each file next to the per-run overrides, so a reader sees the effective
# configuration without opening the library.
LIBRARY_DEFAULTS_ECHO = {
    "candidate_selection_strategy": "pareto",
    "frontier_type": "instance",
    "module_selector": "round_robin",
    "batch_sampler": "epoch_shuffled",
    "reflection_minibatch_size": 3,
    "perfect_score": 1.0,
    "skip_perfect_score": True,
    "acceptance_criterion": "strict_improvement",
    "val_evaluation_policy": "full_eval",
    "use_merge": False,
    "max_merge_invocations": 5,
    "merge_val_overlap_floor": 5,
    "cache_evaluation": False,
    "track_best_outputs": True,
    "raise_on_exception": True,
}


# ---------------------------------------------------------------------------
# JSON helpers
# ---------------------------------------------------------------------------


def jsonable(x: Any) -> Any:
    """Convert library values to deterministic JSON-safe values."""
    if isinstance(x, dict):
        return {str(k): jsonable(v) for k, v in x.items()}
    if isinstance(x, (list, tuple)):
        return [jsonable(v) for v in x]
    if isinstance(x, (set, frozenset)):
        return sorted(jsonable(v) for v in x)
    if isinstance(x, (str, int, float, bool)) or x is None:
        return x
    raise TypeError(f"not JSON-safe: {type(x)!r}")


def dump_json(obj: Any, path: Path) -> None:
    text = json.dumps(jsonable(obj), indent=2, ensure_ascii=False) + "\n"
    path.write_text(text, encoding="utf-8")


# ---------------------------------------------------------------------------
# The deterministic task: adapter
# ---------------------------------------------------------------------------


def tokens(text: str) -> set[str]:
    return set(re.findall(r"[a-z]+", text.lower()))


class KeywordAdapter:
    """A deterministic GEPAAdapter.

    Each example lists required keywords per component. The output names which
    vocabulary keywords each component's instruction contains. The score is the
    fraction of the example's required keywords present in the matching
    component's instruction (denominator 4 for every example, so scores are
    exact binary fractions). The feedback names the missing keywords.

    `propose_new_texts` is None so the library uses its own default reflective
    proposal (prompt rendering, ``` extraction).
    """

    propose_new_texts = None

    def __init__(self, vocabulary: list[str], recorder: "Recorder"):
        self.vocabulary = vocabulary
        self.recorder = recorder

    def evaluate(self, batch, candidate, capture_traces=False):
        outputs, scores, trajectories = [], [], ([] if capture_traces else None)
        for data in batch:
            found = {comp: [k for k in self.vocabulary if k in tokens(text)] for comp, text in candidate.items()}
            required = {comp: list(data["needs"].get(comp, [])) for comp in candidate}
            total = sum(len(v) for v in required.values())
            present = sum(1 for comp, kws in required.items() for k in kws if k in found[comp])
            score = present / total if total else 1.0
            missing = {comp: [k for k in kws if k not in found[comp]] for comp, kws in required.items()}
            response = "; ".join(f"{comp} covers: {', '.join(found[comp]) if found[comp] else '(none)'}" for comp in candidate)
            if present == total:
                feedback = f"All {total} required keywords are present (score {score})."
            else:
                parts = [f"{comp}: {', '.join(m)}" for comp, m in missing.items() if m]
                feedback = f"Score {score}. Missing required keywords - " + "; ".join(parts) + "."
            outputs.append({"full_assistant_response": response})
            scores.append(score)
            if trajectories is not None:
                trajectories.append({"data": data, "full_assistant_response": response, "feedback": feedback})
        self.recorder.on_adapter_evaluate(batch, candidate, capture_traces, scores)
        return EvaluationBatch(outputs=outputs, scores=scores, trajectories=trajectories)

    def make_reflective_dataset(self, candidate, eval_batch, components_to_update):
        # Same construction as gepa.adapters.default_adapter.DefaultAdapter.make_reflective_dataset
        # (default_adapter.py:176-206): one component, Inputs / Generated Outputs / Feedback.
        assert len(components_to_update) == 1
        comp = components_to_update[0]
        trajectories = eval_batch.trajectories
        assert trajectories is not None, "Trajectories are required to build a reflective dataset."
        items = [
            {
                "Inputs": traj["data"]["input"],
                "Generated Outputs": traj["full_assistant_response"],
                "Feedback": traj["feedback"],
            }
            for traj in trajectories
        ]
        if len(items) == 0:
            raise Exception("No valid predictions found for any module.")
        return {comp: items}


# ---------------------------------------------------------------------------
# Scripted reflection LM
# ---------------------------------------------------------------------------


class ScriptExhausted(Exception):
    pass


class ScriptedReflectionLM:
    """Returns the N-th scripted response for the N-th call (0-based).

    A scripted entry of kind "raise" raises RuntimeError. Every prompt is
    recorded verbatim (before any raise). It exposes no `total_cost` or
    `batch_complete`, so the library wraps it in its TrackingLM and calls it
    once per prompt.
    """

    def __init__(self, script: list[dict[str, Any]], recorder: "Recorder"):
        self.script = script
        self.recorder = recorder
        self.calls = 0
        self.exhausted = False

    def __call__(self, prompt):
        n = self.calls
        self.calls += 1
        assert isinstance(prompt, str), "recorder expects text prompts"
        if n >= len(self.script):
            self.exhausted = True
            self.recorder.on_lm_call(n, prompt, None, "script exhausted")
            raise ScriptExhausted(f"reflection script exhausted at call {n}")
        entry = self.script[n]
        if entry["kind"] == "raise":
            self.recorder.on_lm_call(n, prompt, None, entry["message"])
            raise RuntimeError(entry["message"])
        self.recorder.on_lm_call(n, prompt, entry["text"], None)
        return entry["text"]


# ---------------------------------------------------------------------------
# Recorder: logger + callbacks + adapter/LM hooks
# ---------------------------------------------------------------------------


class Recorder:
    """Collects the trajectory. Acts as the logger and as the GEPACallback."""

    def __init__(self) -> None:
        self.current_iteration = 0
        self.errors: list[str] = []  # exceptions raised inside our own callbacks (the library swallows them)
        self.initial: dict[str, Any] = {}
        self.iterations: list[dict[str, Any]] = []
        self.final: dict[str, Any] = {}
        self.optimization_start: dict[str, Any] = {}
        self._seed_adapter_calls: list[dict[str, Any]] = []
        self._seed_lm_calls: list[dict[str, Any]] = []
        self._seed_log: list[str] = []
        self.cur: dict[str, Any] | None = None
        self.lm_call_count = 0

    # ---- logger protocol -------------------------------------------------
    def log(self, message: str) -> None:
        if message.startswith("Traceback (most recent call last)"):
            message = "[traceback omitted: contains machine-specific paths]"
        (self.cur["log"] if self.cur is not None else self._seed_log).append(message)

    # ---- hooks called from our adapter / LM -------------------------------
    def on_adapter_evaluate(self, batch, candidate, capture_traces, scores) -> None:
        rec = {
            "split": batch[0]["split"] if batch else None,
            "indices": [d["index"] for d in batch],
            "capture_traces": capture_traces,
            "candidate": dict(candidate),
            "scores": list(scores),
        }
        (self.cur["adapter_evaluations"] if self.cur is not None else self._seed_adapter_calls).append(rec)

    def on_lm_call(self, n: int, prompt: str, response: str | None, error: str | None) -> None:
        self.lm_call_count = n + 1
        rec = {"call_index": n, "prompt": prompt, "response": response, "error": error}
        (self.cur["reflection_calls"] if self.cur is not None else self._seed_lm_calls).append(rec)

    # ---- callback plumbing: never let a bug in a handler pass silently ----
    def __getattr__(self, name: str):
        if name.startswith("on_") and ("_handle_" + name) in type(self).__dict__:
            handler = type(self).__dict__["_handle_" + name]

            def guarded(event, _h=handler, _n=name):
                try:
                    _h(self, event)
                except Exception as e:  # the library would swallow this
                    import traceback

                    self.errors.append(f"{_n}: {e!r}\n{traceback.format_exc()}")
                    raise

            return guarded
        raise AttributeError(name)

    # ---- snapshots (read-only views of GEPAState) --------------------------
    @staticmethod
    def frontier_snapshot(state) -> dict[str, Any]:
        ids = sorted(state.program_at_pareto_front_valset)
        mapping = state.get_pareto_front_mapping()
        tracked = list(state.per_program_tracked_scores)
        reduced = remove_dominated_programs(mapping, scores=tracked)
        return {
            "val_ids": ids,
            "per_val_id_front": [sorted(state.program_at_pareto_front_valset[i]) for i in ids],
            "per_val_id_best_score": [state.pareto_front_valset[i] for i in ids],
            "dominators": sorted(find_dominator_programs(mapping, tracked)),
            "per_val_id_front_after_dominated_removed": [sorted(reduced[i]) for i in ids],
        }

    @staticmethod
    def selection_pool(state) -> list[int]:
        """The list the Pareto selector draws from (with multiplicity), built by the
        library's own select_program_candidate_from_pareto_front with a stub rng
        that captures the list instead of drawing."""
        captured: list[list[int]] = []

        class _Capture:
            def choice(self, seq):
                captured.append(list(seq))
                return seq[0]

        select_program_candidate_from_pareto_front(
            state.get_pareto_front_mapping(), list(state.per_program_tracked_scores), _Capture()
        )
        return captured[0]

    # ---- event handlers ---------------------------------------------------
    def _handle_on_optimization_start(self, e):
        self.optimization_start = {
            "seed_candidate": e["seed_candidate"],
            "trainset_size": e["trainset_size"],
            "valset_size": e["valset_size"],
            "config": e["config"],
        }

    def _handle_on_valset_evaluated(self, e):
        rec = {
            "candidate_index": e["candidate_idx"],
            "candidate": e["candidate"],
            "scores_by_val_id": [e["scores_by_val_id"][k] for k in sorted(e["scores_by_val_id"])],
            "val_ids": sorted(e["scores_by_val_id"]),
            "average_score": e["average_score"],
            "num_examples_evaluated": e["num_examples_evaluated"],
            "total_valset_size": e["total_valset_size"],
            "parent_ids": e["parent_ids"],
            "is_best_program": e["is_best_program"],
        }
        if e["iteration"] == 0:
            self.initial["seed_valset_evaluation"] = rec
        else:
            assert self.cur is not None
            self.cur["valset_evaluation"] = rec

    def _handle_on_iteration_start(self, e):
        state = e["state"]
        self.current_iteration = e["iteration"]
        self.cur = {
            "iteration": e["iteration"],
            "state_i": state.i,
            "num_programs_before": len(state.program_candidates),
            "total_metric_calls_before": state.total_num_evals,
            "selection_pool_at_start": self.selection_pool(state),
            "frontier_at_start": self.frontier_snapshot(state),
            "merge": None,
            "parent": None,
            "minibatch_ids": None,
            "parent_minibatch_scores": None,
            "skipped": None,
            "component": None,
            "reflective_dataset": None,
            "reflection_prompt": None,
            "reflection_raw_output": None,
            "proposed_instruction": None,
            "child": None,
            "accepted": None,
            "rejection_reason": None,
            "valset_evaluation": None,
            "pareto_front_update": None,
            "budget_events": [],
            "reflection_calls": [],
            "adapter_evaluations": [],
            "log": [],
        }
        # LM calls / adapter calls made before the first iteration belong to seed setup.
        assert not self._seed_lm_calls

    def _handle_on_candidate_selected(self, e):
        self.cur["parent"] = {"index": e["candidate_idx"], "candidate": e["candidate"], "val_score": e["score"]}

    def _handle_on_minibatch_sampled(self, e):
        self.cur["minibatch_ids"] = e["minibatch_ids"]
        self.cur["trainset_size"] = e["trainset_size"]

    def _handle_on_evaluation_end(self, e):
        n_parents = len(e["parent_ids"])
        if e["candidate_idx"] is not None:
            self.cur["parent_minibatch_scores"] = e["scores"]
        elif n_parents == 1:
            self.cur["child"] = dict(self.cur["child"] or {}, minibatch_scores=e["scores"])
        else:
            self.cur["merge"] = dict(self.cur["merge"] or {}, new_program_subsample_scores_event=e["scores"])

    def _handle_on_evaluation_skipped(self, e):
        self.cur["skipped"] = {"reason": e["reason"], "scores": e["scores"], "candidate_index": e["candidate_idx"]}

    def _handle_on_reflective_dataset_built(self, e):
        self.cur["component"] = e["components"]
        self.cur["reflective_dataset"] = e["dataset"]

    def _handle_on_proposal_end(self, e):
        self.cur["proposed_instruction"] = e["new_instructions"]
        self.cur["reflection_prompt"] = e["prompts"]
        self.cur["reflection_raw_output"] = e["raw_lm_outputs"]

    def _handle_on_candidate_accepted(self, e):
        self.cur["accepted_event"] = {"new_candidate_idx": e["new_candidate_idx"], "new_score": e["new_score"], "parent_ids": e["parent_ids"]}

    def _handle_on_candidate_rejected(self, e):
        self.cur["rejected_event"] = {"old_score": e["old_score"], "new_score": e["new_score"], "reason": e["reason"]}

    def _handle_on_merge_attempted(self, e):
        self.cur["merge"] = dict(self.cur["merge"] or {}, attempted=True, parent_ids=e["parent_ids"], merged_candidate=e["merged_candidate"])

    def _handle_on_merge_accepted(self, e):
        self.cur["merge"] = dict(self.cur["merge"] or {}, accepted=True, new_candidate_idx=e["new_candidate_idx"])

    def _handle_on_merge_rejected(self, e):
        self.cur["merge"] = dict(self.cur["merge"] or {}, accepted=False, rejection_reason=e["reason"])

    def _handle_on_pareto_front_updated(self, e):
        self.cur["pareto_front_update"] = {"new_front": e["new_front"], "displaced_candidates": e["displaced_candidates"]}

    def _handle_on_budget_updated(self, e):
        self.cur["budget_events"].append(
            {"metric_calls_used": e["metric_calls_used"], "metric_calls_delta": e["metric_calls_delta"], "metric_calls_remaining": e["metric_calls_remaining"]}
        )

    def _handle_on_error(self, e):
        self.cur.setdefault("errors", []).append({"exception": repr(e["exception"]), "will_continue": e["will_continue"]})

    def _handle_on_iteration_end(self, e):
        state, cur = e["state"], self.cur
        assert cur is not None and e["iteration"] == cur["iteration"]
        trace = jsonable(copy.deepcopy(state.full_program_trace[state.i]))
        assert trace["i"] == state.i
        cur["library_trace"] = trace

        # Merge bookkeeping that the library only exposes in its trace.
        merge = cur["merge"]
        invoked = bool(trace.get("invoked_merge"))
        if merge is not None or invoked:
            merge = dict(merge or {})
            merge["invoked"] = invoked
            merge.setdefault("attempted", False)
            if merge["attempted"]:
                id1, id2, ancestor = trace["merged_entities"]
                merge.update(
                    {
                        "id1": id1,
                        "id2": id2,
                        "ancestor": ancestor,
                        "subsample_ids": trace["subsample_ids"],
                        "id1_subsample_scores": trace["id1_subsample_scores"],
                        "id2_subsample_scores": trace["id2_subsample_scores"],
                        "new_program_subsample_scores": trace["new_program_subsample_scores"],
                        # Observed facts about the three programs' component texts (data, not library logic).
                        "component_relations": {
                            comp: {
                                "id1_equals_ancestor": state.program_candidates[id1][comp] == state.program_candidates[ancestor][comp],
                                "id2_equals_ancestor": state.program_candidates[id2][comp] == state.program_candidates[ancestor][comp],
                                "id1_equals_id2": state.program_candidates[id1][comp] == state.program_candidates[id2][comp],
                                "merged_equals_id1": merge["merged_candidate"][comp] == state.program_candidates[id1][comp],
                                "merged_equals_id2": merge["merged_candidate"][comp] == state.program_candidates[id2][comp],
                            }
                            for comp in merge["merged_candidate"]
                        },
                        "parent_average_scores": [state.program_full_scores_val_set[id1], state.program_full_scores_val_set[id2]],
                        "ancestor_average_score": state.program_full_scores_val_set[ancestor],
                    }
                )
                merge.pop("new_program_subsample_scores_event", None)
            cur["merge"] = merge

        # Reflective child + acceptance.
        if cur.get("proposed_instruction") is not None:
            parent = cur["parent"]["candidate"]
            child_candidate = dict(parent)
            child_candidate.update(cur["proposed_instruction"])
            cur["child"] = dict(cur["child"] or {}, candidate=child_candidate)
        is_merge_attempt = bool(merge and merge["attempted"])
        accepted_event = cur.pop("accepted_event", None)
        rejected_event = cur.pop("rejected_event", None)
        if not is_merge_attempt:
            if accepted_event is not None:
                cur["accepted"] = True
            elif rejected_event is not None:
                cur["accepted"] = False
                cur["rejection_reason"] = rejected_event["reason"]

        # Harness self-check: the prompt/response our LM saw is what the library reports.
        if cur["reflection_prompt"] is not None:
            (comp,) = cur["reflection_prompt"].keys()
            last_ok = [c for c in cur["reflection_calls"] if not c["error"]][-1]
            assert last_ok["prompt"] == cur["reflection_prompt"][comp], "recorded prompt differs from library event"
            assert last_ok["response"] == cur["reflection_raw_output"][comp], "recorded response differs from library event"

        # Outcome classification, from the library's own events only.
        if is_merge_attempt:
            outcome = "merge_accepted" if merge.get("accepted") else "merge_rejected"
        elif cur["skipped"] is not None:
            outcome = "skipped_" + cur["skipped"]["reason"]
        elif cur["accepted"] is True:
            outcome = "reflective_accepted"
        elif cur["accepted"] is False:
            outcome = "reflective_rejected"
        elif any(c["error"] for c in cur["reflection_calls"]):
            outcome = "reflection_failed_no_proposal"
        else:
            outcome = "no_proposal"
        cur["outcome"] = outcome
        cur["proposal_accepted"] = e["proposal_accepted"]
        cur["reflection_failed_calls"] = [c["call_index"] for c in cur["reflection_calls"] if c["error"]]

        cur["num_programs_after"] = len(state.program_candidates)
        cur["program_scores_after"] = list(state.program_full_scores_val_set)
        cur["frontier_after"] = self.frontier_snapshot(state)
        cur["total_metric_calls_after"] = state.total_num_evals
        self.iterations.append(cur)
        self.cur = None

    def _handle_on_optimization_end(self, e):
        self.final["reported_best_candidate_idx"] = e["best_candidate_idx"]
        self.final["reported_total_iterations"] = e["total_iterations"]
        self.final["reported_total_metric_calls"] = e["total_metric_calls"]
        self.final["final_state_i"] = e["final_state"].i


# ---------------------------------------------------------------------------
# Running
# ---------------------------------------------------------------------------


def run_one(run_id: str, spec: dict[str, Any], task: dict[str, Any]) -> dict[str, Any]:
    if "picks" in spec:
        task = dict(task)
        task["trainset"] = [copy.deepcopy(task["trainset"][i]) for i in spec["picks"]["train"]]
        task["valset"] = [copy.deepcopy(task["valset"][i]) for i in spec["picks"]["val"]]
    recorder = Recorder()
    adapter = KeywordAdapter(task["vocabulary"], recorder)
    lm = ScriptedReflectionLM(task["scripted_reflection_responses"], recorder)

    trainset = copy.deepcopy(task["trainset"])
    valset = copy.deepcopy(task["valset"])
    seed_candidate = dict(task["seed_candidate"])

    result = gepa.optimize(
        seed_candidate=dict(seed_candidate),
        trainset=trainset,
        valset=valset,
        adapter=adapter,
        reflection_lm=lm,
        logger=recorder,
        callbacks=[recorder],
        display_progress_bar=False,
        **spec["optimize_kwargs"],
    )

    if recorder.errors:
        raise RuntimeError("recorder callback errors:\n" + "\n".join(recorder.errors))
    if lm.exhausted:
        raise RuntimeError(f"{run_id}: scripted reflection responses exhausted; lengthen the script")
    assert recorder.cur is None
    n_iter = len(recorder.iterations)
    # The library reports state.i (0-based last iteration index) as total_iterations.
    assert recorder.final["reported_total_iterations"] == n_iter - 1, (recorder.final, n_iter)
    assert recorder.final["reported_total_metric_calls"] == result.total_metric_calls

    # Cross-check the per-iteration frontier against the result's final frontier.
    last = recorder.iterations[-1]["frontier_after"]
    assert last["per_val_id_front"] == [sorted(result.per_val_instance_best_candidates[i]) for i in last["val_ids"]]

    outcomes: dict[str, int] = {}
    for it in recorder.iterations:
        outcomes[it["outcome"]] = outcomes.get(it["outcome"], 0) + 1

    best_idx = result.best_idx
    assert best_idx == recorder.final["reported_best_candidate_idx"]
    final = {
        "best_program_index": best_idx,
        "best_candidate": result.candidates[best_idx],
        "best_val_aggregate_score": result.val_aggregate_scores[best_idx],
        "candidates": result.candidates,
        "parents": result.parents,
        "val_aggregate_scores": result.val_aggregate_scores,
        "val_subscores": [[s[k] for k in sorted(s)] for s in result.val_subscores],
        "per_val_instance_best_candidates": [sorted(result.per_val_instance_best_candidates[k]) for k in sorted(result.per_val_instance_best_candidates)],
        "discovery_eval_counts": result.discovery_eval_counts,
        "total_metric_calls": result.total_metric_calls,
        "num_full_val_evals": result.num_full_val_evals,
        "best_outputs_valset": [
            [[prog, out] for prog, out in result.best_outputs_valset[k]] for k in sorted(result.best_outputs_valset)
        ],
        "reported_total_iterations_by_library_event": recorder.final["reported_total_iterations"],
        "iterations_executed": n_iter,
        "reflection_lm_calls_total": lm.calls,
    }
    summary = {
        "iterations": n_iter,
        "outcomes": dict(sorted(outcomes.items())),
        "programs": len(result.candidates),
        "total_metric_calls": result.total_metric_calls,
        "best_program_index": best_idx,
        "best_val_aggregate_score": result.val_aggregate_scores[best_idx],
        "frontier_entries_with_ties": sum(1 for f in last["per_val_id_front"] if len(f) > 1),
        "programs_not_on_any_frontier": sorted(set(range(len(result.candidates))) - {p for f in last["per_val_id_front"] for p in f}),
        "programs_on_frontier_but_dominated": sorted(
            {p for f in last["per_val_id_front"] for p in f} - set(last["dominators"])
        ),
        "reflection_failure_calls": [c["call_index"] for it in recorder.iterations for c in it["reflection_calls"] if c["error"]],
    }

    return {
        "schema": SCHEMA,
        "run_id": run_id,
        "description": spec["description"],
        "library": {
            "name": "gepa",
            "version": EXPECTED_GEPA_VERSION,
            "commit": EXPECTED_GEPA_COMMIT,
            "python": f"{sys.version_info.major}.{sys.version_info.minor}",
            "pythonhashseed": os.environ["PYTHONHASHSEED"],
        },
        "inputs": {
            "task_name": task["task_name"],
            "vocabulary": task["vocabulary"],
            "seed_candidate": seed_candidate,
            "trainset": task["trainset"],
            "valset": task["valset"],
            "optimize_kwargs": spec["optimize_kwargs"],
            "library_defaults_in_effect": {k: v for k, v in LIBRARY_DEFAULTS_ECHO.items() if k not in spec["optimize_kwargs"]},
            "scripted_reflection_responses": task["scripted_reflection_responses"],
        },
        "initial": {
            "seed_valset_evaluation": recorder.initial["seed_valset_evaluation"],
            "total_metric_calls": recorder.initial["seed_valset_evaluation"]["num_examples_evaluated"],
            "seed_adapter_evaluations": recorder._seed_adapter_calls,
        },
        "iterations": recorder.iterations,
        "final": final,
        "summary": summary,
    }


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out-dir", default=str(DEFAULT_OUT_DIR))
    ap.add_argument("--runs", default=",".join(RUNS))
    args = ap.parse_args()

    version = importlib.metadata.version("gepa")
    if version != EXPECTED_GEPA_VERSION:
        sys.exit(f"gepa {EXPECTED_GEPA_VERSION} required, found {version}")
    if sys.version_info[:2] != (3, 12):
        sys.exit(f"CPython 3.12 required, found {sys.version}")

    task = json.loads((HERE / "task.json").read_text(encoding="utf-8"))
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    for run_id in args.runs.split(","):
        record = run_one(run_id, RUNS[run_id], task)
        dump_json(record, out_dir / f"{run_id}.json")
        print(run_id, json.dumps(record["summary"], sort_keys=True))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
