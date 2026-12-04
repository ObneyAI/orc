# GC-8 — Model-extract LLM-authoring timeout (the GC-5 blocker)

**Type:** AFK (investigation-first) · **Blocked by:** GC-7 · **Blocks:** GC-5
**Parent PRD:** [`../../prd/multi-container-graph-correctness.md`](../../prd/multi-container-graph-correctness.md)

## Symptom (surfaced by GC-7's live build)

After GC-7 bounded the reconcile O(n²), the full real-corpus LLM build reaches a
TERMINAL status (no hang — the fix worked) but lands **0 drafts**: it fails at
`:failed-at-model-extract` at ~216s with an "Execution timed out" in the
model→extract LLM-authoring path, UPSTREAM of reconcile. So GC-5's acceptance cannot
run — the per-source `model → extract` never produces drafts at real-table scale.

## What we know (real anchors)

- The per-container Extract sheet is `:code` SAMPLE → `:llm` AUTHOR → `:code` APPLY
  (the AUTHOR is a plain single `:llm`, NOT a recursive RLM). The MC-5 orchestrator
  runs each container with a **280s per-container timeout** (`extract_subbehavior.clj:1063`).
- The Model node (model-spec authoring) is also a plain single `:llm`.
- 216s < 280s, so the per-container 280s ceiling did NOT fire — a DIFFERENT timeout
  (an `:llm`-call / node budget `{:max-iterations :total-budget-ms :max-retries}`,
  `discovery_tree.clj:1397`) is the suspect.
- HYPOTHESIS (verify, do not assume): the C1 structured-schema parse fragility (the
  intermittent `[:vector [:map …]]` parse miss the model-spec AND GC-6 vocabulary
  paths show) → the `:llm` node retries → cumulative time → timeout. Other
  candidates: genuine model latency on a large prompt, an APPLY-over-1.6M-rows cost
  mis-attributed, or a misconfigured node budget.

## Investigation mandate (root-cause BEFORE proposing a fix)

Reproduce the timeout on a real source (IPEDS C2022_A / CIPCodes), instrument the
model→extract path, and report the PRECISE cause: WHICH `:llm` call/node times out,
WHY (retries? latency? parse-retry loop? budget too tight?), with evidence (timings
per node, retry counts, parse successes/failures). Then the fix direction follows
from the cause (Discipline 1/3 — diagnose, don't paper over).

## Acceptance criteria (to be finalized from the root cause)

- [ ] The model→extract timeout is ROOT-CAUSED with evidence (which node, why).
- [ ] The fix lands the per-source drafts at real-table scale within a sane budget
      (no 0-draft false-green), behavior-preserving for small sources.
- [ ] A bounded real `model → extract` on a real source PRODUCES drafts (read back).
- [ ] No brick regression; JVM hygiene; domain-agnostic.

_(Full acceptance + the 13 Core Disciplines verbatim go in the handoff, crafted from
the root-cause findings.)_
