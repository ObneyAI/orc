# Handoff: slice 35 (retire the author-written `:context` key; R-Inject gets an internal key)

You are a fresh implementation agent. This brief is self-contained.

## Goal (decision D5)
`:context` is a node key that workflow authors can write.
- **Its original purpose is dead.** It injected ontology context through `apply-ontology-context`, which has no callers.
- **One live effect remains:** a node that sets `:context` silently **turns off auto-classification** for repl-researcher nodes.
- **R-Inject reuses the same key internally.** It stashes the classifier output on the node under `:context :r05-classifier`, mixing author input with runtime state.

Retire the author-written key:
1. Remove the legacy context keys (`:problem-type`, `:include-patterns`, `:include-failures`, `:tree-id`, `:self-learning?` as author inputs) and the dead `apply-ontology-context` path in orc-service.
2. R-Inject stores the classifier payload under an **internal runtime key** that authors cannot set. Use a namespaced keyword, for example `:orc.runtime/classification`, and **strip it from author-provided node definitions at build time**, so it truly cannot be authored. Choose the exact name and say what you chose.
3. A node's `:context` no longer turns off auto-classification.
4. The workflow build path stops persisting authored `:context`. Existing persisted `:sheet/node-context-set` events stay readable and are ignored: keep the event schema registered.
5. Decide whether the `:sheet/set-node-context` command can be removed. Re-grep for external senders: `~/Desktop/Code/orc-sessions`, `~/Desktop/Code/sormo`, `~/Desktop/Code/agent-console`, plus `development/` and `orc-skills/`. If anything sends it, keep the command as an ignored legacy command and report it.

**The decided behaviour change (and the only allowed one):** a researcher node that sets `:context` now auto-classifies. Nothing else may change.

## Environment
- **Your worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-35`, branch `slice/35-retire-context`. It already contains the frozen oracle and goldens.
  - Work ONLY there.
  - **Do not commit.**
- **Reference docs** (read-only): `/Users/darylroberts/Desktop/Code/orc-ontology-separation/docs/ontology-separation/` (DECISIONS.md D5, issues/35-*.md, issues/BEHAVIOR-PRESERVATION.md) and `CONTEXT.md` there.
- **Tests:** `clojure -M:dev:test -e "(require 'clojure.test '<ns>) (clojure.test/run-tests '<ns>)"`. Run `clojure -M:poly test brick:orc-service` once at the end; it is slow.
- **Lint:** `sh scripts/lint.sh` must exit 0. It bans code comments: use docstrings or framed section headers. Backend helpers must live in each service's `core/logic.clj`.
- One JVM at a time; leave none running. Another agent works in a sibling worktree.

## Read first (paths relative to the worktree, in `components/orc-service/src/ai/obney/orc/orc_service/core/`)
- `todo_processors.clj`:
  - `maybe-auto-classify-and-set-context` (around 5230-5250; the `already-set?` check on `(:context node)`)
  - where the payload is stashed (search `:r05-classifier`)
  - `apply-r05-classifier-context` (around 5518-5535)
  - `execute-repl-researcher-node`
- `logic.clj`:
  - `apply-ontology-context` (around 10697, dead)
  - every other reader of a node's `:context` (around 5252, 5294 and 5460; trace each)
  - the R-Inject helpers that read the payload
- `commands.clj`:
  - `set-node-context` (around 1388-1415)
  - the workflow build path that emits it (around 3695-3735)
- `dsl.clj`: docstrings mentioning `:context` (around 507 and 889).
- **Tests encoding the old behaviour:**
  - ontology-service `classifier_test` (around 649, the rule that a manually set `:context` wins)
  - the R-Inject classifier-context tests
  - the DSL round-trip tests
  - `repl_researcher_context_test` (dead path)
  - the `:self-learning?` assertions

## Behaviour preservation: critical
- **The R-Inject goldens.** Each golden in `components/orc-service/test/ai/obney/orc/orc_service/fixtures/separation_goldens/` and its self-check `ai.obney.orc.orc-service.separation-goldens-test` replays classifier payloads that today sit under `:context :r05-classifier`.
  - **Do NOT edit any fixture file.**
  - You MAY update the goldens' **replay adapter** (the test capture namespace's `replay` function) to place each golden's payload under the new internal key.
  - Every output must remain **byte-identical**.
- **All other oracles stay green, unchanged:** `ai.obney.orc.ontology.separation-oracle-test` and `ai.obney.orc.ontology.separation-goldens-test`.

## TDD cycle list (one at a time)
1. **E19, red then green:** a repl-researcher node with an authored `:context` (and auto-classify on) now runs classification, and its prepend matches what an identical node without `:context` gets.
2. An authored `:orc.runtime/classification` (or your chosen key) is stripped at build time and has no effect.
3. Move R-Inject's stash and read to the internal key. Update the goldens' replay adapter; the R-Inject goldens stay byte-identical.
4. Delete `apply-ontology-context` and the legacy context keys. Update DSL docstrings.
5. Stop persisting authored `:context` in the build path. Legacy `:sheet/node-context-set` events still replay without effect: add a test.
6. Update the tests that encoded the old rule to the new behaviour. Delete tests of the dead path.

## Do NOT touch
- `.allium` files.
- Docs, except DSL docstrings in source.
- Fixture files.
- ontology-service source, except where a test there encodes the old `:context` rule.
- The arc worktree.

## Live QA the orchestrator will run
- E19.
- All three oracle and golden suites, unchanged.
- `poly test brick:orc-service`.
- Lint.
- The re-grep of external senders.
- Confirmation that no reader of authored `:context` remains.

## Report back
1. The chosen internal key, and how authoring it is prevented.
2. Every reader of `:context` found, and what happened to it.
3. The re-grep table (who sends `:sheet/set-node-context` or authors `:context`).
4. Files changed.
5. Test and lint output, pasted.
6. Anything surprising.

## Disciplines
These are the Core disciplines from the global CLAUDE.md, copied verbatim:

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Subagents never edit `.allium` files. The orchestrator is the only spec writer.
- Report any spec/code divergence as one of: spec bug, code bug, aspirational, or intentional gap.
- Never weaken a generated test to make it pass.
- A generated test that passes before implementation is a finding, not a success.

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).

