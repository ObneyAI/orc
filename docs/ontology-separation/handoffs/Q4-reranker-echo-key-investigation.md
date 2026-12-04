# Handoff: Q4 (the reranker's candidate echo key: find the root cause first)

You are a fresh agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-q4-echo-key`, branch `fix/q4-reranker-echo-key`. It is based on the branch that carries the typed strict reranker reply (Q1). Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

**Phase 1 only: investigate and report, then stop.** The user asked for the actual root cause before any fix, and for ORC to be used as designed: replies ORC needs as structured data are declared as structured output under strict JSON.

## What was observed (a live run of this branch with `google/gemini-3-flash-preview`)
- The description reranker now replies in typed strict JSON. Its workflow, `ontology-description-reranker` (ontology-service `core/logic.clj`, `reranker-workflow`), declares `:domain_description`, `:domain_label` and `:ranked`, a closed vector of `{document_id, reasoning, fitness_score, domain_reasoning, domain_coverage}`. The join to the candidates is by `document_id` (`parse-reranked-json`, `queries/apply-rerank`).
- Across one live run there were 8 reranker calls. In 7, every ranked `document_id` matched a candidate's `:document-id`. In 1, the classification call for a recipe task, **none did**:
  - The candidates' ids were `":tree-class:\"seed:tree:SequentialPipeline\""` and `":tree-class:#uuid \"fc82d884-…\""`.
  - The model returned the inner ids, `"seed:tree:SequentialPipeline"` and `"fc82d884-…"`.
  - The join found nothing. ORC logged "No candidates returned; minting fresh task class" and minted a new class, confidence 0.0.
  - The same step's second reranker call, over behaviour candidates with ids like `":behavioral-subtree:#uuid \"…\""`, echoed every id.
  - On main, which used a JSON string reply, the same task's ids were echoed and it classified into a recipe class.
- The recorded run is in `~/Desktop/Code/orc-c10-run/runs/q-t1-try1/observations.edn` (EDN; read it with `bb`). The reranker's inputs and outputs are its `:sheet/execution-value-written` events, keyed `:candidates` and `:ranked`.

## Answer, with evidence
1. **Where a candidate's `:document-id` is formed** (grep `document-id` in ontology-service: `description-row`, `recall-descriptions`, `search-hit-key`), and why it has this form: a printed keyword and a quoted literal, with escaped quotes. Use `git log -S`; it may be the retired ColBERT service's document id. Name every consumer of `:document-id` in ORC: search rows, the join, the classification audit, tree-class representatives and sibling restoration, R-Inject, the sandbox's search tool.
2. **How the candidates appear in the reranker's request** in strict mode against the old function-calling mode: the rendered candidate text, and where `document-id` and `document-metadata.target-id` sit. Capture both with the scripted provider (`orc/register-provider!` `{:provider :scripted :reply-fn …}`, `llm/scripted-provider-requests`). Does the request show the bare target id next to the document id, inviting the model to pick it?
3. **Why the echo failed:** what in the request or the key's form makes the model drop the prefix. Measure, don't guess. For example, count echo failures across the recorded live runs in `~/Desktop/Code/orc-c10-run/runs/` (`c10c-try1` used the old mode; `q-t1-try1` the new). Say what you can and cannot establish without more live calls.
4. **Designs, each with its trade-offs.** Each must make an unmatchable reply impossible or visible, and none may silently guess:
   - (a) a key the strict schema constrains to the valid set, such as a static enum of candidate positions with candidates rendered with their position, and the join by position. Consider the risk that a model picks the wrong position;
   - (b) a plain, easy-to-copy id per candidate, without printed keywords or quotes, unique within the request, and what still constrains the reply;
   - (c) an enum of the request's own candidate ids. The workflow is content-named, so a per-request enum builds a new workflow per call: measure what that costs;
   - (d) anything better you find in how ORC or SIO already handles a "choose one of these" reply. Look at ORC's model-decision node and SIO enums.

   Recommend one, grounded in your measurements.
5. **What a reply that still fails to match does today and should do:** the classification falls through to a fresh mint at confidence 0.0, so a lost match silently creates a duplicate class. State whether that path is right when the reranker answered but nothing joined, as against when no candidates existed, and what the spec says (`specs/ontology.allium`: classification, deferral and `DomainCoverageIsJudgedNotInferred`).

## Runs
Probe scripts only, in a temporary directory you delete afterwards: `clojure -A:dev:test -M <script>`, and `bb` for EDN files. Run one JVM at a time. Never stop another process's JVM. Make no live calls.

## Do NOT touch
Any source, test, spec or doc. This is Phase 1: no code changes. Do not touch other worktrees, or the run folder's files except to read them.

## Report back
Answers 1 to 5 and anything you could not determine. Then stop.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
