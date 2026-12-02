# Handoff: Q1 (the description reranker's reply: find the root cause first; port the marker-prompt fix)

You are a fresh agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-q1-reranker`, branch `fix/q1-reranker-strict-reply`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

**This slice has two phases. Phase 1 is investigation only: report, then stop and wait for the orchestrator's go-ahead before Phase 2.** The user asked for the actual root cause, not a rushed fix.

## What was observed (a live run of this branch; main does the same)
- The first task's classification was deferred with "Reranker fell back to raw ColBERT; classification deferred (uncertain)."
- The reranker did not fail. It ran (a one-node workflow named `ontology-description-reranker`, node `rerank`, reads `[:query :intent :candidates :existing-domain-labels]`, writes `[:reranked-json]` declared `:string`). It answered in 97 ms with a well-reasoned top pick (fitness 0.95).
- The candidate ids matched exactly. The candidate `:document-id` was `":tree-class:#uuid \"5a08300e-…\""` and the reply's `document_id` was the same string.
- **The reply was malformed JSON.** Its second object reads `…,"fitness_score":0.8,{"domain_reasoning":…`: an object opened where a key belongs. ORC parses the string itself, the parse fails, and it falls back.

The user's direction: ORC must be used correctly. A model reply that ORC needs as structured data is declared as structured output, so that ORC's strict reply mode (`:json-schema`, the default request mode) makes the provider return valid JSON. No JSON is hidden inside a string.

## Phase 1: investigate and report (no code changes)
Answer each with evidence (file and line, git history, an event or test):
1. **Where the reranker workflow is defined and built,** and every caller: `classify-task`, behaviour classification, the domain-family merge judge (`reranker/merge-family!`), the tree reranker. Grep `ontology-description-reranker`, `reranked-json` and `reranker`.
2. **Why it declares `:reranked-json` as `:string` and parses JSON itself.** Read `git log -S reranked-json` and `git log -S ontology-description-reranker`, and the docstrings and spec (`specs/ontology.allium` and `specs/orc-service.allium`, the reranker and `DomainCoverageIsJudgedNotInferred` parts).
   - Was a structured output tried and dropped? Look for provider limits, such as Anthropic's limit of 16 union fields in strict mode, `[:map-of …]` in strict schemas, or a Python-bridge history.
   - Is it a leftover from before ORC had strict structured replies?
   - State the root cause, not a guess.
3. **The request mode the reranker runs in, and what the model actually receives.** Use the scripted provider (`orc/register-provider!` `{:provider :scripted :reply-fn …}`, `llm/scripted-provider-requests`) to capture the request: the tool or response schema, and the instruction text.
4. **How the reply is parsed and mapped back,** and every path that falls back or defers on a parse failure. Does a lenient JSON parser exist that it bypasses? (`components/llm/src/.../partial_json.clj`.)
5. **The same pattern elsewhere.** Any ORC model step whose output is declared `:string` but holds JSON that ORC parses, or any `json/read-str` of a model's output. Grep `-json` keys, `read-str` and `parse-json` in `components/*/src`. List each, with whether it feeds learning or classification.
6. **A proposed design,** with its trade-offs. The reranker reply as a declared structured output: the fields it carries today (`document_id`, `reasoning`, `fitness_score`, `domain_coverage`, `domain_label`, `domain_reasoning`, and any others), each with a closed schema the strict mode accepts. Say how the classifier maps results back without parsing text, and what happens when a reply still fails its contract. Check the strict schema stays within the providers' documented limits, measuring against the scripted provider's strict mode if possible.

## Also port (Phase 2, with the fix): the marker-prompt fix
The other lane fixed marker prompts so models follow them better. Branch `fix/marker-prompt-asks-for-outputs` in this repository:
- `f424d383a` feat(llm): marker and streaming requests end with their output requirements;
- `fb71a6660`, its test;
- docs `7c2bccb20`, `83f0546e1` and `3296475a8`.

Read them in Phase 1 (`git show <sha>`) and report whether they apply to this branch's `components/llm`. This branch carries the scripted provider and a change to `prepare-request-inputs` that renders durable values. Port the code, test and docs in Phase 2. The spec commit `9f70a5a48` is for the orchestrator; do not edit `.allium` files.

## Phase 2 (only after the go-ahead): fix, test first
The orchestrator confirms or adjusts the design. Then, red first:
- a reranker reply with the malformed shape above no longer costs a classification, because the reply is a structured output the provider validates;
- a valid structured reply classifies exactly as a valid JSON string does today;
- the marker-prompt tests;
- the existing classifier, reranker and domain-family suites stay green.

## Runs (focused only)
`clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards; `./scripts/lint.sh` (check its exit code itself). Run one JVM at a time. A long poly test run is going from another worktree: never stop another process's JVM.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, the other lane's worktree at `~/Desktop/Code/orc-verify/`, and existing tests (report a conflict instead).

## Report back (Phase 1)
Answers 1 to 6, the marker fix's applicability, and anything you could not determine. Then stop.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test.
