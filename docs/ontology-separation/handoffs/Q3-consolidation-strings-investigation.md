# Handoff: Q3 (consolidation strengths and weaknesses arriving as strings: find the root cause first)

You are a fresh agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-q3-consolidation`, branch `fix/q3-consolidation-structured`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

**Phase 1 only: investigate and report, then stop.** The user asked for the actual root cause before any fix, and for ORC to be used correctly: a model reply ORC needs as structured data is declared as structured output, so ORC's strict reply mode (`:json-schema`, the default) makes the provider return valid JSON. No JSON is hidden in strings, and no reply is decoded by hand.

## What was found
- ontology-service `core/logic.clj`, around lines 6780–6797, decodes `:strengths` and `:weaknesses` that arrive as strings: `read-string`, then `cheshire/parse-string`. They come from the consolidation (reflection) path.
- A parallel slice found the same class of defect in the description reranker and the domain-family merge judge. Each set `:use-function-calling? true` and declared its reply as one `:string`, so the model wrote JSON inside a string that nothing validated. They are being fixed separately.

## Answer, with evidence (file and line, git history, a captured request)
1. **The decode site,** its caller, and every path that reaches it: the body reflection, `reflection-workflow`, and any other consolidation reply.
2. **Why strengths and weaknesses can arrive as strings.**
   - The reflection workflows' declared output schemas for `:strengths` and `:weaknesses`.
   - Their request mode: any `:use-function-calling?` or explicit mode, the consolidator's configured request mode, and `consolidator-output-mode`.
   - What a model actually receives. Capture it with the scripted provider (`orc/register-provider!` `{:provider :scripted :reply-fn …}`, `llm/scripted-provider-requests`), in the default mode and in the modes the consolidator allows.
   - When does a string arrive: marker mode? function mode? a provider quirk? Read `git log -S` for the decode lines and their docstring or commit rationale.
   - State the root cause, not a guess.
3. **Whether the decode masks a contract violation.** A reply that strict mode would refuse is accepted after hand-decoding. Name what it lets through, and what happens when the decode fails.
4. **Any other hand-decoding of consolidation or claim replies** in ontology-service and orc-service: `read-string`, `parse-string`, `read-str` on model output, `parse-vector-of-maps`.
5. **A proposed design** that uses ORC as designed, with its trade-offs:
   - the declared schemas that make strict mode carry these fields, within the providers' limits (compile them against the scripted provider's strict mode);
   - what happens in marker mode, which the consolidator may be configured to use;
   - which existing tests pin the string shape.

## Runs
Probe scripts only, in a temporary directory you delete afterwards, through `clojure -M:dev:test`. Run one JVM at a time. A long poly test run is going from another worktree: never stop another process's JVM.

## Do NOT touch
Any source, test, spec or doc. This is Phase 1: no code changes. Do not touch other worktrees.

## Report back
Answers 1 to 5 and anything you could not determine. Then stop.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.
