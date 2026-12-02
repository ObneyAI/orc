#!/usr/bin/env python3
"""Record randomized cases of the real Python `gepa` library (v0.1.4) for the
merge primitives the golden runs only exercise at small sizes: the dominator
programs a merge draws from, the common-ancestor pair search and the merged
program, and the validation subsample of a merge. CPython set ordering and the
shared random stream are part of what is recorded.

Usage:

    PYTHONHASHSEED=0 <venv>/bin/python record_merge_cases.py [--out FILE]

No network calls are made. No library internals are patched.
"""

from __future__ import annotations

import argparse
import json
import os
import random
import sys
from pathlib import Path

if os.environ.get("PYTHONHASHSEED") != "0":
    env = dict(os.environ, PYTHONHASHSEED="0")
    os.execvpe(sys.executable, [sys.executable, *sys.argv], env)

import importlib.metadata  # noqa: E402

from gepa.gepa_utils import find_dominator_programs  # noqa: E402
from gepa.proposer.merge import (  # noqa: E402
    MergeProposer,
    sample_and_attempt_merge_programs_by_common_predictors,
)

if importlib.metadata.version("gepa") != "0.1.4" or sys.version_info[:2] != (3, 12):
    raise SystemExit("requires gepa 0.1.4 on CPython 3.12")

HERE = Path(__file__).resolve().parent
DEFAULT_OUT = HERE.parents[1] / "components" / "gepa-service" / "test" / "resources" / "gepa_reference" / "merge_cases.json"

COMPONENTS = ["planner", "writer", "checker"]


def dominator_case(gen: random.Random, case_id: int) -> dict:
    n_val = gen.randint(1, 12)
    n_prog = gen.randint(1, 26)
    levels = gen.choice([[0.0, 1.0], [0.0, 0.25, 0.5, 0.75, 1.0], [round(k / 7, 6) for k in range(8)]])
    scores = [[gen.choice(levels) for _ in range(n_val)] for _ in range(n_prog)]
    for p in range(1, n_prog):
        if gen.random() < 0.4:
            parent = gen.randrange(p)
            scores[p] = [max(s, scores[parent][v]) if gen.random() < 0.6 else s for v, s in enumerate(scores[p])]
    fronts = {v: {0} for v in range(n_val)}
    best_score = {v: scores[0][v] for v in range(n_val)}
    for p in range(1, n_prog):
        for v in range(n_val):
            s = scores[p][v]
            if s > best_score[v]:
                best_score[v] = s
                fronts[v] = {p}
            elif s == best_score[v]:
                fronts[v].add(p)
    averages = [sum(row) / len(row) for row in scores]
    mapping = {v: set(front) for v, front in fronts.items()}
    return {"id": case_id, "scores": scores, "dominators": find_dominator_programs(mapping, averages)}


def genealogy(gen: random.Random, n: int):
    parents = [[None]]
    texts = [{c: f"{c} v0" for c in COMPONENTS}]
    agg = [round(gen.choice([0.1, 0.2, 0.3, 0.4]), 3)]
    serial = 0
    for k in range(1, n):
        if k >= 3 and gen.random() < 0.3:
            a, b = sorted(gen.sample(range(k), 2))
            parents.append([a, b])
            texts.append({c: texts[gen.choice([a, b])][c] for c in COMPONENTS})
            base = max(agg[a], agg[b])
        else:
            a = gen.randrange(k)
            parents.append([a])
            texts.append(dict(texts[a]))
            base = agg[a]
        if gen.random() < 0.7:
            serial += 1
            texts[k][gen.choice(COMPONENTS)] = f"text {k}.{serial}"
        agg.append(round(min(1.0, max(0.05, base + gen.choice([-0.1, 0.0, 0.05, 0.1, 0.2]))), 3))
    return parents, texts, agg


def attempt_case(gen: random.Random, case_id: int) -> dict:
    n = gen.randint(3, 40)
    parents, texts, agg = genealogy(gen, n)
    size = gen.randint(2, n)
    candidates = gen.sample(range(n), size)
    blocked = {tuple(sorted(gen.sample(range(n), 2))) for _ in range(gen.randint(0, 3))}
    seed = gen.randint(0, 40)
    rng = random.Random(seed)
    performed = ([], [])
    calls = []
    for _ in range(gen.randint(1, 4)):
        out = sample_and_attempt_merge_programs_by_common_predictors(
            agg_scores=agg,
            rng=rng,
            merge_candidates=candidates,
            merges_performed=performed,
            program_candidates=texts,
            parent_program_for_candidate=parents,
            has_val_support_overlap=lambda a, b: tuple(sorted((a, b))) not in blocked,
        )
        if out is None:
            calls.append(None)
        else:
            program, id1, id2, ancestor = out
            performed[0].append((id1, id2, ancestor))
            calls.append({"program": program, "ids": [id1, id2, ancestor], "description": list(performed[1][-1][2])})
    return {
        "id": case_id,
        "seed": seed,
        "components": list(set(texts[0].keys())),
        "parents": parents,
        "texts": texts,
        "agg_scores": agg,
        "candidates": candidates,
        "blocked": sorted([list(p) for p in blocked]),
        "calls": calls,
        "next_word": rng.getrandbits(32),
    }


def subsample_case(gen: random.Random, case_id: int) -> dict:
    n_val = gen.randint(5, 24)
    levels = gen.choice([[0.0, 1.0], [0.0, 0.25, 0.5, 0.75, 1.0]])
    coverage = lambda: sorted(gen.sample(range(n_val), gen.randint(5, n_val)))  # noqa: E731
    first = {v: gen.choice(levels) for v in (range(n_val) if gen.random() < 0.6 else coverage())}
    second = {v: gen.choice(levels) for v in (range(n_val) if gen.random() < 0.6 else coverage())}
    seed = gen.randint(0, 60)
    proposer = MergeProposer(
        logger=None, valset=None, evaluator=None, use_merge=True, max_merge_invocations=1, rng=random.Random(seed)
    )
    chosen = proposer.select_eval_subsample_for_merged_program(first, second)
    return {
        "id": case_id,
        "seed": seed,
        "first": first,
        "second": second,
        "chosen": chosen,
        "next_word": proposer.rng.getrandbits(32),
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", default=str(DEFAULT_OUT))
    args = parser.parse_args()
    gen = random.Random(5150)
    document = {
        "schema": "gepa-merge-cases/1",
        "library": {"name": "gepa", "version": "0.1.4", "python": "3.12", "pythonhashseed": 0},
        "dominators": [dominator_case(gen, i) for i in range(200)],
        "attempts": [attempt_case(gen, i) for i in range(400)],
        "subsamples": [subsample_case(gen, i) for i in range(300)],
    }
    Path(args.out).write_text(json.dumps(document, indent=1, sort_keys=True) + "\n")


if __name__ == "__main__":
    main()
