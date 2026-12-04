# Handoff: slice 22 (D10 namespace move, alias table and lint)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. This brief is self-contained.

## Goal
ORC's learning names move from the lib-owned `:ontology/*` namespace to the names of the mechanisms that own them: `:living-description/*`, `:classification/*` and `:harvest/*`.
- **New writes use the new names.**
- **History under the legacy names stays readable permanently:** replay, counting and guards treat both names alike. Learning history cannot be rebuilt from sources.
- **Legacy command names stay registered** as aliases, because orc-sessions still sends them.

**The authority is `docs/ontology-separation/D10-ALIAS-TABLE.md`.** Read it in full. It maps every name, lists what stays unchanged (lib-owned, evaluation and legacy-only names), and covers processors.

**The spec guarantee** (`specs/ontology.allium`, verbatim):
```
    @guarantee LegacyEventNamesStayReadable
        -- Learning history recorded under the earlier shared ontology event
        -- names replays, counts and guards exactly as history recorded under
        -- the mechanism-specific names does. Learning history cannot be rebuilt
        -- from sources, so the earlier names stay readable permanently.
```

## What to build
1. **The alias table as data, in one new namespace,** for example `ai.obney.orc.ontology.core.names`. Expose it publicly as `ai.obney.orc.ontology.interface/name-aliases`, shaped `{:commands {legacy new} :events {legacy new} :read-models {legacy new} :schemas {legacy new}}`. Provide helpers, for example `(types :living-description/claim-deltas-recorded ...)`, that return the set of new and legacy names.
2. **Generate everything from the table:**
   - every event-type set (`*-events` defs, read-model `:events` sets, processor topics)
   - every compare-and-set query, such as the claim guard's `{:types #{:ontology/claim-deltas-recorded}}` near `core/commands.clj:123`
   - every `es/read :types` filter, including the harvest occurrence admissibility read of `:ontology/task-classified` in `record-tree-class-occurrence`
   - every multimethod dispatch over event types: either a method for each name, or a dispatch that maps a legacy name to its new one
   Do this in ontology-service, orc-service and evaluation-service.
3. **Writers emit only the new names.** Register each new event name with the same schema as its legacy name, and keep the legacy schemas registered.
4. **Commands are registered under the new names; each legacy name is registered as an alias** with the same handler.
5. **Read models move to their new names** per the table. They are pure folds, so a rebuild under the new name is acceptable.
6. **Schema registry names** `:ontology/claim` and `:ontology/claim-retirement` move per the table.
7. **Processors keep their names.**
   - **Investigate first** how Grain's todo-processor v2 checkpoints. Is a processor's position keyed by its name? Would a rename replay side effects or skip events? Report what you find, with file and line references into Grain at the pinned SHA. The Grain sources are under `~/.gitlibs/libs/obneyai/`; find the pin in `deps.edn` and `workspace.edn`.
   - **Do NOT rename any processor in this slice.** Their topics follow the table.
8. **A lint.** Add `scripts/lint_legacy_ontology_names.bb` and wire it into `scripts/lint.sh`.
   - It rejects any literal mapped legacy name (the left column of the table's three mechanism sections) in `components/*/src` and `bases/*/src`.
   - Only the alias-table namespace and the legacy section of the schema registrations are exempt.
   - It must report file and line. It must pass on the finished tree and fail if a mapped legacy literal is added to a source file; show that it fails.

## Tests
- **Make `components/ontology-service/test/ai/obney/orc/ontology/d10_mechanism_names_test.clj` green.** It is red now: it doesn't load until `name-aliases` exists.
  - It covers new writes using the new names, legacy commands still dispatching, legacy plus new claim history counting and guarding together, legacy harvest history feeding a newly named report, and registry coverage.
  - Do not edit its assertions.
- **These stay green and unchanged (the frozen E13 and E17 learning oracle):** `ai.obney.orc.ontology.separation-oracle-test`, `ai.obney.orc.ontology.separation-goldens-test` and `ai.obney.orc.orc-service.separation-goldens-test`.
  - The oracle folds legacy-named event logs through the production multimethods, so it directly guards legacy readability.
- Update any other test that sends commands or builds events under the old names only where it asserts on new writes. A test that deliberately replays legacy-named history must keep the legacy names.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/orc-sep-22`, branch `slice/22-namespace-move`. Work only there and do not commit; leave the index clean.
- **Focused tests:** `clojure -M:dev:test` with a namespace list.
- **Lint:** `sh scripts/lint.sh`, which passes on your base.
- **Poly check:** `clojure -M:poly check`.
- **JVMs:** one at a time, and leave none running. Another agent may be running in the lib repository.
- **Re-grep scope for outside senders and readers of the moved names:** `/Users/darylroberts/Desktop/Code/orc-sessions`, `/Users/darylroberts/Desktop/Code/sormo` and `/Users/darylroberts/Desktop/Code/agent-console`, excluding caches and copied ORC sources. Report what sends or reads which name.

## Do NOT touch
- `specs/**` and every `.allium` file. Report proposed spec divergences.
- The `separation_oracle` and `separation_goldens` test files and their fixtures.
- `d10_mechanism_names_test.clj` assertions.
- Docs.
- The lib repository.
- Commits.

## Live QA the orchestrator will run
- The 375-namespace load check.
- The oracle, the goldens, the d10 test, and the claim, consolidation, harvest and classification test namespaces.
- The 8 known-failing namespaces against the port baseline (the same 25 failures).
- `sh scripts/lint.sh`, plus a deliberate legacy literal to prove the lint fails.
- `clojure -M:poly check`.
- A re-grep for literal mapped legacy names in sources.

## Report back
1. Files changed.
2. The processor checkpoint finding, with references.
3. The alias table as implemented, and any name found outside the inventory.
4. The test, load-check, lint and poly output, pasted, plus the lint failing on a planted literal.
5. Outside senders and readers.
6. Anything surprising, including your own mis-steps. Follow the TDD order and report it honestly.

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

