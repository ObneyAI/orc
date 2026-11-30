"""Generate golden data for the pure-Clojure CPython random.Random port.

Requires CPython 3.12 (the algorithms for choices/sample/randbelow are the
3.12 ones). Verified with 3.12.8. Usage:

    python3.12 development/gepa_golden/generate_python_random_golden.py \
        components/gepa-service/test/resources/python_random_golden/golden.json

Each script is a seed plus an ordered list of operations executed on ONE
random.Random(seed), so interleaved calls share the generator stream. Integers
are decimal strings (JSON cannot carry big integers); floats are the exact
IEEE-754 bits as 16 hex digits.
"""
import json
import random
import struct
import sys

assert sys.version_info[:2] == (3, 12), "requires CPython 3.12, got %s" % (sys.version,)

SEEDS = [0, 1, 42, 2**32 + 5, 2**64 - 1, 12345678901234567890123456789012345678901234567890]


def bits(x):
    return struct.pack(">d", x).hex()


def state_of(r):
    s = r.getstate()[1]
    return {"mt": [str(v) for v in s[:624]], "index": s[624]}


class Recorder:
    def __init__(self, seed):
        self.seed = seed
        self.r = random.Random(seed)
        self.ops = []

    def getstate(self):
        self.ops.append({"op": "getstate", "state": state_of(self.r)})

    def uint32(self, count):
        self.ops.append({"op": "uint32", "count": count,
                         "results": [str(self.r.getrandbits(32)) for _ in range(count)]})

    def random(self, count):
        self.ops.append({"op": "random", "count": count,
                         "results": [bits(self.r.random()) for _ in range(count)]})

    def getrandbits(self, k):
        self.ops.append({"op": "getrandbits", "k": k, "result": str(self.r.getrandbits(k))})

    def randbelow(self, n):
        self.ops.append({"op": "randbelow", "n": str(n), "result": str(self.r._randbelow(n))})

    def randrange(self, n):
        self.ops.append({"op": "randrange", "n": str(n), "result": str(self.r.randrange(n))})

    def randint(self, a, b):
        self.ops.append({"op": "randint", "a": a, "b": b, "result": str(self.r.randint(a, b))})

    def choice(self, seq):
        self.ops.append({"op": "choice", "population": list(seq), "result": self.r.choice(seq)})

    def choices(self, population, weights=None, k=1):
        if weights is None:
            res = self.r.choices(population, k=k)
        else:
            res = self.r.choices(population, weights=weights, k=k)
        self.ops.append({"op": "choices", "population": list(population),
                         "weights": None if weights is None else [bits(float(w)) for w in weights],
                         "k": k, "results": res})

    def sample(self, population, k):
        self.ops.append({"op": "sample", "population": list(population), "k": k,
                         "results": self.r.sample(population, k)})

    def shuffle(self, items):
        x = list(items)
        self.r.shuffle(x)
        self.ops.append({"op": "shuffle", "population": list(items), "results": x})


def build_scripts(seed):
    scripts = []

    s = Recorder(seed)
    s.getstate()
    s.uint32(2000)
    s.getstate()
    scripts.append(("uint32-stream", s))

    s = Recorder(seed)
    s.random(100)
    s.getstate()
    s.random(100)
    scripts.append(("random-floats", s))

    s = Recorder(seed)
    for k in [1, 5, 31, 32, 33, 63, 64, 65, 100, 200]:
        for _ in range(3):
            s.getrandbits(k)
    scripts.append(("getrandbits", s))

    s = Recorder(seed)
    for n in [1, 2, 3, 4, 5, 7, 8, 10, 16, 17, 100, 127, 128, 129, 1000, 1024,
              65535, 65536, 2**32, 2**32 + 1, 2**40 + 3, 10**30]:
        for _ in range(5):
            s.randbelow(n)
    for n in [1, 2, 6, 64, 1000, 2**33]:
        s.randrange(n)
    for a, b in [(0, 0), (0, 1), (0, 9), (3, 8), (-5, 5), (0, 99)]:
        s.randint(a, b)
    scripts.append(("randbelow-randint", s))

    s = Recorder(seed)
    s.choice([7])
    s.choice(list(range(10)))
    s.choice(list(range(1000)))
    s.choice(["a", "b"])
    s.choices(list(range(5)), k=1)
    s.choices(list(range(5)), k=7)
    s.choices(list(range(50)), k=20)
    s.choices(list(range(5)), weights=[1.0, 2.0, 3.0, 4.0, 5.0], k=1)
    s.choices(list(range(5)), weights=[0.5, 0.0, 0.25, 0.125, 0.125], k=12)
    s.choices([10, 20, 30], weights=[0.1, 0.2, 0.7], k=30)
    s.choices([4, 9], weights=[1.0, 1.0], k=10)
    s.choices(list(range(8)), weights=[0.0, 0.0, 0.3, 0.0, 0.3, 0.0, 0.4, 0.0], k=15)
    s.choices([1], weights=[2.5], k=3)
    s.choices(list(range(6)), weights=[0.1, 0.1, 0.1, 0.1, 0.1, 0.5], k=40)
    scripts.append(("choice-choices", s))

    s = Recorder(seed)
    cases = [(10, 3), (10, 10), (10, 0), (2, 2), (1, 1), (21, 5), (22, 5), (21, 21),
             (50, 6), (85, 6), (86, 6), (100, 90), (100, 100), (200, 7), (1000, 10),
             (4117, 1000), (4118, 1000), (5000, 1000), (10000, 100), (300, 299)]
    for n, k in cases:
        s.sample(list(range(n)), k)
    scripts.append(("sample", s))

    s = Recorder(seed)
    for n in [0, 1, 2, 3, 10, 25, 100, 1000]:
        s.shuffle(list(range(n)))
    scripts.append(("shuffle", s))

    s = Recorder(seed)
    for round_ in range(6):
        s.random(1)
        s.randint(0, 6 + round_)
        s.shuffle(list(range(7 + round_ * 3)))
        s.sample(list(range(9 + round_)), 2)
        s.choices(list(range(3)), weights=[0.2 + round_ * 0.1, 0.5, 0.3], k=1)
        s.sample(list(range(12)), 4)
        s.choices(list(range(12)), k=3)
        s.choice([round_, round_ + 100])
        s.choice(list(range(1, 4)) * (round_ + 1))
        s.getstate()
    scripts.append(("gepa-interleaved", s))

    return scripts


def main(out_path):
    out = {"python_version": sys.version.split()[0], "scripts": []}
    for seed in SEEDS:
        for name, rec in build_scripts(seed):
            out["scripts"].append({"name": name, "seed": str(seed), "ops": rec.ops})
    with open(out_path, "w") as f:
        json.dump(out, f, separators=(",", ":"))
    print("wrote", out_path, len(out["scripts"]), "scripts")


if __name__ == "__main__":
    main(sys.argv[1])
