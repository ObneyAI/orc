# Reconcile dedup correctness + observability — issue set

Local working set (never staged/committed). Slices of
`../../prd/reconcile-dedup-correctness.md`. Tracer bullets, keystone-first.

## The story
pseo's 37m44s reconcile timeout is a CORRECTNESS bug, not a scale wall: 138 wrong
institution-entity → outcome-observation `equivalentClass` merges re-recorded
~1811×, decided by a mock verdict at `:llm-budget 0`. Fix the wrong merges and the
O(n²) evaporates. All four fixes RESTORE existing locked doctrine — no new
architecture, no embed/index rewrite. An observability slice lands first so every
fix is measurable to its root.

## Slices (build order)
| # | Slice | Type | Blocked by |
|---|---|---|---|
| [I](I-observability.md) | Root-traceable reconcile observability | AFK | none (first) |
| [K1](K1-budget-zero-never-merges.md) | Zero real-LLM budget never merges → requires-review | AFK | I |
| [K2](K2-cross-kind-block.md) | Cross-`:kind` block (entity ↔ observation) | AFK | I |
| [K3](K3-idempotent-equivalence-recording.md) | Idempotent equivalence recording | AFK | I |
| [K4](K4-grain-tuple-guards.md) | Grain-tuple-aware KEEP-guards (+ populate `:type`) | AFK | I |
| [V](V-acceptance-proof.md) | Acceptance: pseo re-run + 5-source accretion proof | HITL | I, K1, K2, K3, K4 |

## Cadence (planned ahead)
- **`/handoff`**: craft each slice's brief AFTER the prior slice lands + is
  `/inspect-orc`'d, from the REAL produced signatures — never pre-write a handoff
  that depends on an earlier slice's real API. I lands first; K1→K2→K3→K4 are
  ordered keystone-first and re-measured on pseo (K1+K2 alone should make pseo
  finish); V after all.
- **`/prototype`**: slice I pins the equivalence-event `:evidence` shape in a
  snippet first (cheaper than prose); K4 prototypes the grain-tuple extraction
  shape if the URI-segment parse isn't obvious from existing helpers.
- **`/tdd` + `/inspect-orc`**: every slice runs its red→green cycle list then
  `/inspect-orc` (re-run the proof, re-read, try to break) before it's marked done.
- **Re-measure**: after K1+K2 land, re-run pseo via `development/src/graph_inspect.clj`
  and read the new traceable events to confirm the effect before continuing.
