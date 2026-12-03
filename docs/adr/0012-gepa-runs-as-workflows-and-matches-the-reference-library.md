# GEPA runs as ORC workflows and matches the gepa reference library

GEPA optimizes a workflow's model instructions by the algorithm of the gepa library, pinned to v0.1.4 (commit
`8b0ce6cd99a234f6b74daf37558a2ac0ce18f975`). ORC runs that algorithm as workflows. An optimization is a workflow
whose root repeats a round: a sequence that delegates one round to a round workflow, records the outcome, and ends in
a condition that returns running while budget remains. A round picks a parent, evaluates it on a training
minibatch, proposes a new instruction with a model step, evaluates the proposal on the same minibatch, and accepts or
rejects it. A failed proposal settles the round as skipped. Every evaluation, grade and proposal is a workflow step
with ORC's contracts, retries, backup models, budgets, recovery and traces.

GEPA keeps its own domain events: candidates, parents, per-example scores, round outcomes and the frontier, with
references to the workflow runs that produced them. Generated outputs and grading feedback stay in those runs'
recorded values. GEPA's queries read its events, and a later run continues an earlier one from them exactly.

"Matches the library" means the same choices. ORC reproduces the library's random-number generator and its use of
it, so a run with the same seed, data, outputs and grades picks the same parents, components, minibatches and merges,
and selects the same best candidate. Recorded runs of the real library, with a scripted model and deterministic
grading, are replayed in ORC step by step to prove it.

ORC's own additions are few and do not change results unless used: exact continuation across runs, durable recovery
after a crash, a reflection token budget, a grading function's identity across restarts, and the reasoning the
proposal step writes before its instruction.

## Considered options

- **Keep the hand-built event loop and replace only its direct model calls.** Rejected: the loop stays outside the
  tree model, so it keeps its own ownership, budget and recovery machinery beside the engine's.
- **A new loop node in the engine.** Rejected: a condition that returns running already makes a root repeat, and the
  engine bounds and recovers repeated ticks.
- **Derive GEPA's records from the workflows' execution events.** Rejected: queries and continuation would then
  depend on the inner structure of GEPA's workflows.
- **Match the library's rules but not its random choices.** Rejected: identity could then be checked only rule by
  rule, not proved on whole runs.
- **Rounds as workflows under a repeating root, GEPA's own events with references, and the library's random
  choices.** Chosen.

## Consequences

- Merge runs as the library runs it and is off by default, as in the library.
- The budget is the library's stopping rule: it is checked before each round, and a started round finishes.
- The proposal step's instruction and input descriptions use the library's reflection template wording; the step
  writes its reasoning before the new instruction.
- The built-in judge metric runs the built-in judge workflows. The judge functions that called the model directly are
  removed.
- GEPA's task ledger is removed; the engine owns and recovers the work.
- GEPA's public interface keeps the calls an application uses and no internal algorithm pieces.
- Moving to a newer library release is a deliberate change that re-runs the parity check.
