# Graph-B Memory Efficiency (ME) — local issue line

**LOCAL working notes only — never commit (per `project_framework_extension_issues_local_only` discipline).**

## Why

The full uncapped O*NET graph-B build produces a **5.3 GB / 3.4M-event** SQLite store for a
~60k-concept graph — and repeatedly OOM-kills on a **36 GB** machine (macOS jetsam under memory
pressure from the store's mmap + LMDB map + heap projections + DJL native + concurrent JVMs). 36 GB
is gigantic for a 60k-concept graph; the store is **~half dead weight**. Root-caused (evidence below);
this line slims it so the build fits comfortably.

## Root causes (proven — from the built graph `2208e05f`, 59,608 concepts)

Event log composition (top by count / by bytes):

| events | type | finding |
|---|---|---|
| 927,414 | `concept-evidence-aggregated` | LAST-WINS reducer (stores latest cumulative aggregate) → cascade re-emits each concept's FULL aggregate on EVERY pair-comparison (~15×). **~868k are superseded dead weight.** |
| 463,707 | `concept-pair-co-occurrence` | **no reader anywhere** — write-only (aspirational incremental-dedup, unused) |
| 260,118 | `dedup-distinct-recorded` | **no reader anywhere** — write-only |
| 119,216 | `concept-embedded` | **2× the 59,608 concepts** — `auto-embed!` (skeleton) re-embeds what `embed+index!` already did (it lacks the GC-12 already-embedded skip) |
| ~2.3 GB | `sheet/execution-traced` + `node-execution-completed` + `execution-value-written` | orc-service ENGINE event-sources every node's full I/O + RLM trajectories (git dep) |

Consumed events that MUST be preserved byte-identically: `equivalence-recorded` (37,452, read by S08/reconcile),
the FINAL `concept-evidence` aggregate per concept (read by `get-concept-evidence`), `concept-created`,
`relationship-created`, `concept-embedded` (the final set).

## Slices (tracer bullets — dependency order)

| Slice | Type | Blocked by | Win |
|---|---|---|---|
| [ME-1](ME-1-idempotent-auto-embed.md) | AFK | — | 2× embed → 1× (~60k events, ~0.2 GB) |
| [ME-2](ME-2-gate-writeonly-dedup-ledgers.md) | AFK | — | drop write-only co-occurrence + distinct (~723k events) |
| [ME-3](ME-3-evidence-emit-once-per-concept.md) | AFK | ME-2 (touches the same cascade emit path) | evidence 927k → ~59k (~16×) — the big one, needs fold-equivalence /prototype |
| [ME-4](ME-4-execution-trace-trimming.md) | HITL | — | ~2.3 GB engine traces (orc-service git dep — design decision) |
| [ME-5](ME-5-full-build-measure-acceptance.md) | AFK | ME-1..3 | full build completes + measured event-log/db shrink |

Combined ME-1..3: event log ~3.4M → ~1.6M (halved), db 5.3 GB → ~2.5 GB. ME-4 (if pursued) → ~1 GB.

## Cadence (per slice — the build loop)

1. **/handoff** — I (orchestrator) craft a fresh-context brief AFTER any blocker lands and is inspected,
   from the REAL produced signatures (never pre-write a dependent handoff). Read-first list, the exact
   change, the TDD cycle list, a "do NOT touch", the live-QA I'll run, disciplines verbatim.
2. **/prototype** where the tradeoff is non-obvious (ME-3: prove the folded final aggregate == the
   per-pair-emitted read-model, byte-identical, before refactoring).
3. **/tdd** — the subagent runs red→green→refactor, ONE test at a time, behavior through public interfaces.
4. **/inspect-orc** — I re-run the proof, re-read the code, adversarially try to break the claim, run the
   live QA (a bounded build + the event-count forensic) BEFORE committing. Never trust a subagent's "green".

## Disciplines (baked verbatim into every issue — a subagent MUST NOT skip)

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids. Reproduce → minimize → fix the actual
  cause. Rule out the harness (verify counts from the real store; a green on the wrong measurement is a false green).
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer bullets. Test behavior
  through PUBLIC interfaces (the read-model projection result, not the internal event shape) so tests survive refactors.
- **Injected-capability seam pattern** for effects (clock, embed, LLM) — pure logic, faked in tests.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive a bounded real
  build and read the event counts from the store; turn what you verified into a durable test.
- **Behavior-preserving is the bar:** the CONSUMED read-models (`concept-evidence` final aggregate,
  `equivalence`, concepts, relationships, the final embedding set) must be BYTE-IDENTICAL before/after. Prove it.
- **Dispatch to fresh agents, then INDEPENDENTLY + ADVERSARIALLY verify** (`/inspect-orc`).
- **Report faithfully** — incl. missteps and anything unverified.
- **Commit-LOCAL only, NEVER push** (branch `feature/ontology-architecture`). `clj -M:poly test brick:ontology`
  is the gate (`:dev:test` bypasses the brick-boundary check — run poly too). JVM hygiene: `pgrep -f`, ONE
  bounded build at a time, detached `nohup … &`, 0 orphan JVMs. OPENROUTER_API_KEY = shell env only.
- **These issue files are LOCAL working notes — never include in a commit.**
