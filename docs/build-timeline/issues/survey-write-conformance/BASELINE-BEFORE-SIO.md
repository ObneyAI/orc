# Stage-1 baseline — PRE-sio-migration

Captured at `b5c3ecd0` (all verified slices banked). LOCAL ONLY.
Raw data: scratchpad `baseline/CAPTURE-BEFORE.edn`, `baseline/GATES-BEFORE.md`.

## 1a. Brick gates — all six green

| brick | namespaces | tests | assertions | FAIL/ERROR | wall-clock |
|---|---|---|---|---|---|
| colbert | 16 | 65 | 686 | 0 | 17s |
| evaluation | 8 | 108 | 425 | 0 | 85s |
| gepa | 8 | 31 | 146 | 0 | 39s |
| mcp-sheet-builder | 9 | 111 | 249 | 0 | 12s |
| ontology | 148 | 1431 | 7076 | 0 | 204s |
| orc-service | 101 | 849 | 4049 | 0 | 470s |
| **total** | **290** | **2595** | **12631** | **0** | — |

Each asserted to have actually run (namespace count > 0, real output, completion
marker). 0 orphan JVMs after.

## 1b. Live LLM surfaces, 3 runs each

**Judges** — `:use-function-calling? true` + the provider-facing numeric enum
`[:enum 1 2 3 4 5]`, gated by `scale/gate-banded-output`:

| surface | ok | levels | median ms |
|---|---|---|---|
| grounding | 3/3 | [5 5 5] | 1606 |
| reasoning | 3/3 | [5 5 5] | 1700 |

No `gate-banded-output` throws. The numeric enum is currently reliable on
`google/gemini-3-flash-preview`. **This is the rate to re-measure after the
migration** — a reliability drop shows up here as throws, not as wrong scores.

Caveat on sensitivity: every run returned level 5 on a deliberately good
response, so this baseline proves the path WORKS but does not probe
discrimination. A post-migration [5 5 5] is necessary, not sufficient.

**Survey** — repl-researcher + RLM code-gen + markers + a structured `final!`
write:

| surface | ok | median ms |
|---|---|---|
| survey (pseo) | **0/3** | 11704 |

## The defect is DETERMINISTIC, not variance

All three runs failed identically, and the raw captured value names the cause:

```
final! write(s) [[:profile :sample]] declare collection schemas but the
captured value is a String that is neither valid JSON nor valid EDN …
Raw captured value(s): {[:profile :sample]
  {:exhausted? false, :next-offset 9, :column-count 48, :offset 0,
   :capped? false, :sheet "Earni…
```

`:sample` is the source-access tool's **whole return envelope** — its pagination
metadata — rather than the `:rows` inside it. Combined with the earlier `pf4`
probe (`[[:exhausted? false] [:next-offset 11] [:column-count 48]]`, the same map
seen as its first three entries), the defect now reproduces **4 times out of 4**.

It is a SOURCING error, not a formatting error. No prompt-shape work addresses it.

## Correction to an earlier claim

The `pf4` probe saw the Survey report `:success` with an invalid `:profile`
(caught later at model-extract). These three runs report `:failure` AT the
Survey. Both happen, by different routes:

- when the bad value arrives **parsed**, nothing validates the repl-researcher's
  write, so it succeeds and the violation surfaces downstream (the validation
  hole — `execute-repl-researcher-node` never calls `validate-leaf-outputs`);
- when it arrives **as text**, PF-1/2/3's loud-failure path catches it at the
  Survey and refuses to land it.

So PF-1/2/3 are working as designed on the path they cover. The validation hole
is real and unchanged, but it is not the only route to the symptom — worth
stating plainly, because the earlier write-up implied a single path.

Secondary oddity, unexplained: the salvage reports the value as "neither valid
JSON nor valid EDN" although the printed form looks like readable EDN. Likely an
elided or non-readable print (`:rows` content), but not yet confirmed. Tracked,
not assumed.

## What this baseline is for

Re-run `clj -M:dev:test -m sio-baseline-capture <out> 3` after the migration and
diff. The questions it answers:

1. Does the judge throw rate change? (numeric-enum reliability under SIO)
2. Does judge latency change?
3. Does `:sample` still arrive as the tool envelope? A change in that shape —
   in either direction — is a finding to root-cause, not a result to accept.
