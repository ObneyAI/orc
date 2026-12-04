# Handoff: slice 03 (lib: caller-chosen identifiers; unsupported request fields rejected)

You are a fresh implementation agent working in the **ontology library** repository (a Clojure library on Grain, not ORC). This brief is self-contained.

## Goal
Make the red tests in `test/ai/obney/ontology/identity_test.clj` pass. They encode two specified behaviours (`specs/ontology.allium`):
- **CallerChosenIdentifiers.** A caller may choose the identifier of an ontology it creates (`create-ontology!` with `:ontology-id`) or of a concept it creates (`create-concept!` with `:concept-id`). When none is chosen, the library generates one, as today.
  - A chosen identifier that already identifies a **different** entity is a conflict anomaly. The existing entity is unchanged.
  - Repeating a creation with the **same identifier and the same request** returns the original result and records no new events or revisions.
- **UnsupportedFieldsAreRejected.** A request carrying a field its operation does not support returns an `incorrect` anomaly whose message names the field, and records nothing. This applies to `create-ontology!`, `create-concept!`, `update-concept!`, `create-relationship!` and `import-contribution!`.
  - **Today:** `create-concept!` silently drops unknown keys. Imports keep them. `update-concept!` already rejects unknown keys in `:changes`; that assertion is already green.

Relationship identifiers are NOT in this slice; slice 04 handles them.

## Environment
- **Your worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-03`, branch `slice/03-caller-ids`. The spec, the coverage ledger and the red tests are already committed there.
  - Work ONLY there.
  - **Do not commit.**
- **Commands, run from the worktree root:**
  - all tests: `clojure -M:test`
  - one namespace: `clojure -M:test ai.obney.ontology.identity-test`
  - lint: `./scripts/lint.sh` (Babashka lints, including a code-comment policy)
  - ledger: `python3 scripts/check_obligations.py`
- **Reference** (read-only): ADRs in `docs/adr/`; `docs/usage.md`; `docs/development.md`.
- One JVM at a time; leave none running.

## Read first
- `src/ai/obney/ontology/interface.clj`: the public API and its docstrings; each function carries a Malli `:malli/schema`.
- `src/ai/obney/ontology/core.clj`: the wrappers and validation.
- `src/ai/obney/ontology/core/api_schemas.clj` and `core/schemas.clj`: the request schemas. Check which are closed and which are open.
- `src/ai/obney/ontology/core/commands.clj`:
  - `create-ontology-change` and `create-concept-change`, which call `random-uuid`
  - `prepare-change`: idempotent replay by request key and request hash
  - `command-result`
  - `mutation-guard`
- `src/ai/obney/ontology/core/state.clj`: `read-request` and identifier normalisation.
  - Ontology identifiers accept UUIDs or non-blank strings, which normalise deterministically to UUIDs.
  - Concept identifiers are UUIDs.
- `src/ai/obney/ontology/grain.clj` (`prepare-vocabulary` uses `create-ontology-change`): keep it working unchanged.

**Implementation hint (not mandatory).** The existing replay mechanism compares a request key and a request hash. When a caller chooses an identifier and gives no `:request-id`, using the chosen identifier as the request key yields replay-or-conflict for free. Ontology creation keys are tenant-scoped; concept keys are graph-scoped.

## TDD cycle list (one test at a time, red then green)
1. `caller-chosen-ontology-identifier-is-honoured`
2. `chosen-ontology-identifier-already-taken-is-a-conflict`
3. `same-identifier-and-request-replays-the-original-result`
4. `caller-chosen-concept-identifier-is-honoured`
5. `chosen-concept-identifier-already-taken-is-a-conflict`
6. `unsupported-fields-are-rejected`, one operation at a time
7. Keep `generated-identifiers-remain-the-default` green throughout.

Update the public docstrings in `interface.clj` for `create-ontology!` and `create-concept!`, plus the "Identities" and "Command options" text, to describe chosen identifiers and unsupported-field rejection. Update `docs/usage.md` briefly.

## Do NOT touch
- `specs/` and `specs/test-coverage.json`: the orchestrator owns them. If you believe the spec is wrong, report it as one of: spec bug, code bug, aspirational, or intentional gap.
- `docs/adr/`.
- The ORC repository.
- Any other test's assertions. Do not weaken any test.

## Live QA the orchestrator will run
- `clojure -M:test`: the full suite green.
- `check_obligations.py` passes.
- `./scripts/lint.sh`: 0 findings.
- A probe confirming a chosen identifier is returned, and that an unsupported field is rejected by name.
- A review that `prepare-vocabulary` and request-id retries behave as before.

## Report back
1. Files changed.
2. Full-suite, ledger and lint output, pasted.
3. How chosen identifiers interact with `:request-id` retries.
4. Every request schema you closed, and any field you found callers relying on.
5. Anything surprising.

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

