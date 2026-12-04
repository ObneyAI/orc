# Handoff: Q2 (two learned claims that read poorly: find the root cause first)

You are a fresh agent in **ORC**, a Clojure Polylith workspace on Grain. Worktree: `/Users/darylroberts/Desktop/Code/orc-q2-claims`, branch `fix/q2-learned-claim-content`. Do not commit; do not use `git stash`. Other agents work in other worktrees at the same time; touch nothing outside yours. This brief is self-contained.

**This slice has two phases. Phase 1 is investigation only: report, then stop and wait for the orchestrator's go-ahead before Phase 2.** The user asked for the actual root cause, not a rushed fix.

## What was observed (a live run of this branch; main does the same)
A tree class's learned claims, recorded when a domain family was born and when tasks were classified to it:

1. **The family's birth capability claim:** "Domain family born for a task whose subject matter, material and output kind are: The candidate explicitly mentions 'Scheduling tasks' and 'shift assignment' as examples; a training plan is a temporal schedule of sessions and distances, matching the subject matter of resource/time allocation."
   - The template expects a description of the task's domain: its subject matter, material and output kind.
   - It got the reranker's reasoning about a candidate instead. As a capability, it says nothing about what the family covers.
   - The family's label was `marathon-training-plan`. The task was "Produce a week-by-week training plan for the runner described in the task. Give each week's sessions, distances and purpose."
2. **The representative-use claim** stores the classifier's signature verbatim:
   ```
   INSTRUCTION:
   Produce a week-by-week training plan for the runner described in the task. Give each week's sessions, distances and purpose.

   READS: :task
   WRITES: :answer
   MCP-TOOLS: (none)
   BROWSER-TOOLS: (none)
   ```
   Seeded corpus representative uses are short phrases, such as "Professional bakery recipe scaling and logistics planning".

These claims reach later prompts. R-Inject and the reranker read capabilities and representative uses, so their quality matters.

## Phase 1: investigate and report (no code changes)
Answer each with evidence (file and line, git history, spec text, an event or test):
1. **Where the birth claims are composed** (grep `Domain family born`), and from which data: which reply field, from which model step. Is the template meant to receive a domain description that some step produces (for example a field of the reranker's or merge judge's reply) and gets `domain_reasoning` instead? Or does no step produce such a description at all?
   - Read the spec: `specs/ontology.allium`, `DomainFamily…`, the birth-description and birth-claim invariants, and `DomainCoverageIsJudgedNotInferred`.
   - Read `git log -S "Domain family born"`.
   - State the root cause.
2. **Where the representative-use claim content comes from** (grep `representative-use` and the claim kinds in ontology-service), and why it takes the classifier's signature. What the spec says a representative use is.
   - How the signature is built: grep `INSTRUCTION:`, `READS:` and `MCP-TOOLS`.
   - On the consolidation redesign's branch, commit `83e151a42` ("Drop the empty BROWSER-TOOLS line from the ontology task signature", merged in `356e25e6e`) changed that signature. Read it, and say whether it belongs on this branch.
   - State the root cause.
3. **Every other claim or description field built from scaffolding, a template, or another step's reasoning** in the learning paths (birth claims, campaign claims, enrichment, corroboration, mint descriptions). List each, with an example of what it stores, from a test or a fixture.
4. **What changes downstream if each is fixed.** Name the readers: R-Inject rendering (`format-principle-entry` and friends), the reranker's candidate text, description search documents, the family index, the harvest copy. Name the tests and goldens that pin today's text, including the separation goldens and the parity fixtures.
5. **A proposed design for each,** grounded in the spec's intent, with its trade-offs:
   - where the right text comes from;
   - whether a model step must produce it, and with which declared structured output (strict JSON, never JSON in a string);
   - how existing learned data, already recorded with the old text, is treated.

## Phase 2 (only after the go-ahead): fix, test first
The orchestrator confirms or adjusts the designs. Then red tests first for each claim's new content, then the fix. Existing tests that pin the old text are reported, not edited, unless the orchestrator authorises a change.

## Runs (focused only)
`clojure -M:dev:test` with a small runner script in a temporary directory you delete afterwards; `./scripts/lint.sh` (check its exit code itself). Run one JVM at a time. A long poly test run is going from another worktree: never stop another process's JVM.

## Do NOT touch
`specs/**`, any `.allium` file, `docs/ontology-separation/**`, the library checkout, other worktrees, existing tests (report a conflict instead).

## Report back (Phase 1)
Answers 1 to 5, and anything you could not determine. Then stop.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test.
