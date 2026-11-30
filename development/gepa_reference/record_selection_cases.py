#!/usr/bin/env python3
"""Record randomized cases of the real Python `gepa` library (v0.1.4) for the
primitives the golden runs only exercise at small sizes: parent selection with
CPython set ordering, the epoch-shuffled batch sampler sharing one random
stream, the best-program policy and CPython 3.12 float summation.

Usage:

    PYTHONHASHSEED=0 <venv>/bin/python record_selection_cases.py [--out FILE]

No network calls are made. No library internals are patched.
"""

from __future__ import annotations

import argparse
import json
import os
import random
import struct
import sys
from pathlib import Path

if os.environ.get("PYTHONHASHSEED") != "0":
    env = dict(os.environ, PYTHONHASHSEED="0")
    os.execvpe(sys.executable, [sys.executable, *sys.argv], env)

import importlib.metadata  # noqa: E402

from gepa.core.state import GEPAState  # noqa: E402
from gepa.gepa_utils import select_program_candidate_from_pareto_front  # noqa: E402
from gepa.strategies.batch_sampler import EpochShuffledBatchSampler  # noqa: E402
from gepa.strategies.eval_policy import FullEvaluationPolicy  # noqa: E402

if importlib.metadata.version("gepa") != "0.1.4" or sys.version_info[:2] != (3, 12):
    raise SystemExit("requires gepa 0.1.4 on CPython 3.12")

HERE = Path(__file__).resolve().parent
DEFAULT_OUT = HERE.parents[1] / "components" / "gepa-service" / "test" / "resources" / "gepa_reference" / "selection_cases.json"


def hexf(x: float) -> str:
    return struct.pack(">d", x).hex()


class RecordingRandom(random.Random):
    def choice(self, seq):
        self.last_sequence = list(seq)
        return super().choice(seq)


class ListLoader:
    def __init__(self, ids):
        self.ids = list(ids)

    def all_ids(self):
        return list(self.ids)

    def __len__(self):
        return len(self.ids)


class FakeState:
    def __init__(self, i):
        self.i = i


def selection_case(gen: random.Random, case_id: int) -> dict:
    n_val = gen.randint(1, 12)
    n_prog = gen.randint(1, 26)
    levels = gen.choice([[0.0, 1.0], [0.0, 0.25, 0.5, 0.75, 1.0], [round(k / 7, 6) for k in range(8)]])
    scores = [[gen.choice(levels) for _ in range(n_val)] for _ in range(n_prog)]
    for p in range(1, n_prog):
        if gen.random() < 0.4:
            parent = gen.randrange(p)
            scores[p] = [max(s, scores[parent][v]) if gen.random() < 0.6 else s for v, s in enumerate(scores[p])]

    best = {}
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
    averages = []
    for p in range(n_prog):
        d = {v: scores[p][v] for v in range(n_val)}
        averages.append(sum(d.values()) / len(d))
    mapping = {v: set(front) for v, front in fronts.items()}
    rng = RecordingRandom(case_id)
    chosen = select_program_candidate_from_pareto_front(mapping, averages, rng)
    after = [rng.getrandbits(32) for _ in range(3)]
    return {
        "id": case_id,
        "scores": scores,
        "pool": rng.last_sequence,
        "chosen": chosen,
        "seed": case_id,
        "next_words": after,
    }


def sampler_case(gen: random.Random, case_id: int) -> dict:
    size = gen.randint(1, 30)
    minibatch = gen.randint(1, 8)
    rounds = gen.randint(1, 45)
    seed = gen.randint(0, 50)
    rng = random.Random(seed)
    sampler = EpochShuffledBatchSampler(minibatch_size=minibatch, rng=rng)
    loader = ListLoader(range(size))
    pool_sizes = []
    batches = []
    for it in range(1, rounds + 1):
        n = gen.randint(1, 30)
        pool_sizes.append(n)
        rng.choice(list(range(n)))
        batches.append(sampler.next_minibatch_ids(loader, FakeState(it)))
    return {
        "id": case_id,
        "trainset_size": size,
        "minibatch_size": minibatch,
        "seed": seed,
        "draw_sizes": pool_sizes,
        "minibatches": batches,
        "next_word": rng.getrandbits(32),
    }


def best_case(gen: random.Random, case_id: int) -> dict:
    n_val = gen.randint(1, 8)
    n_prog = gen.randint(1, 10)
    levels = [0.0, 0.1, 0.2, 0.3, 0.5, 0.7, 1.0, 1 / 3, 2 / 3]
    programs = []
    for _ in range(n_prog):
        coverage = n_val if gen.random() < 0.7 else gen.randint(0, n_val)
        ids = sorted(gen.sample(range(n_val), coverage))
        programs.append({str(v): gen.choice(levels) for v in ids})
    state = GEPAState.__new__(GEPAState)
    state.prog_candidate_val_subscores = [{int(k): v for k, v in p.items()} for p in programs]
    index = FullEvaluationPolicy().get_best_program(state)
    averages = []
    for p in state.prog_candidate_val_subscores:
        averages.append(hexf(sum(p.values()) / len(p)) if p else None)
    return {"id": case_id, "programs": programs, "best": index, "average_hex": averages}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", default=str(DEFAULT_OUT))
    args = parser.parse_args()
    gen = random.Random(2024)
    document = {
        "schema": "gepa-selection-cases/1",
        "library": {"name": "gepa", "version": "0.1.4", "python": "3.12", "pythonhashseed": 0},
        "selection": [selection_case(gen, i) for i in range(300)],
        "sampler": [sampler_case(gen, i) for i in range(120)],
        "best": [best_case(gen, i) for i in range(200)],
    }
    Path(args.out).write_text(json.dumps(document, indent=1, sort_keys=True) + "\n")


if __name__ == "__main__":
    main()
