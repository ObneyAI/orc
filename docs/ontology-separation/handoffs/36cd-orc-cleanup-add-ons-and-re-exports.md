# Handoff: ORC slices 36c and 36d (remove the dead add-on mechanisms; stop re-exporting the library)

You are a fresh implementation agent in **ORC**, a Clojure Polylith workspace on Grain. The worktree is `/Users/darylroberts/Desktop/Code/orc-ontology-separation`, branch `feature/ontology-separation`. Do not commit; the orchestrator commits after inspection. This brief is self-contained.

## Goal
Two cleanups the user decided, both deletions with no behaviour change for any production path.

**36c: two mechanisms only the retired `orc-colbert` package used.** ColBERT now lives in the ontology library's companion, outside ORC, so ORC has no add-on package.
1. **The add-on package overlap rule** in `scripts/lint_package_disjointness.bb`: `add-on-packages` (empty), the package-closure overlap check and its message. Its test cases go too.
   - **Keep the add-on component rule in the same script:** an add-on component, one that `projects/orc` links but `projects/orc-service` does not, must declare no `:local/root` to an ORC brick in its `:deps`. It protects six components today.
   - **Keep the script's name and its place in `scripts/lint.sh`.** Update its docstring to describe only what it checks.
2. **The integrations brick's loader for a declared `integration-capabilities` map:** the part of `load-provider!` in `components/integrations/src/ai/obney/orc/integrations/interface.clj` that resolves `integration-capabilities` in a provider's interface namespace and registers it. No brick declares one; every component registers its capabilities by calling `register-capabilities!`.
   - `load-provider!` keeps requiring the provider's interface namespace (that is how components register).
   - Delete the fixture-based test of the declared map, and keep every other integrations test. Find them under `components/integrations/test`.

**36d: ORC's ontology interface stops re-exporting generic library functions.** ORC's learning system stays exposed. These names leave `components/ontology-service/src/ai/obney/orc/ontology/interface.clj`:
- `create-ontology!`, `create-concept!`, `update-concept!`, `create-relationship!`
- `get-ontology`, `list-ontologies`, `ontology-exists?`
- `get-concepts`, `get-concept-by-uri`, `get-narrower-concepts`, `get-broader-concepts`, `concept-statistics`
- `export-turtle`, `concepts->turtle`

Delete their backing `logic.clj` functions too, when nothing else uses them; grep first. **Keep `validate-turtle`, the static-ontology functions and everything the learning system uses.**

Every caller switches to the library's public `ai.obney.ontology.interface`, which has the same operations: `create-ontology!`, `create-concept!`, `update-concept!`, `create-relationship!`, `get-ontology`, `list-ontologies`, `ontology-exists?`, `get-concepts`, `get-concept-by-uri`. Check each signature against the library's `../ontology-orc-support/src/ai/obney/ontology/interface.clj`.
- **ORC's own code:** about four production calls.
- **ORC tests:** for example `custom_ontology_lifecycle_test.clj` calls `ontology/create-ontology!`, `ontology/get-ontology` and others through ORC's interface.
- **Living docs and skills that show these calls through ORC's interface:**
  - `docs/ONTOLOGY.md` says "ORC's own interface re-exports ...". Delete that sentence; the examples already use the library.
  - Check `docs/GETTING-STARTED.md` and `orc-skills/` too.
- **Narrower and broader concepts:** where a caller needs them, use the library's `neighbours` or `get-relationships` with `skos:broader`. **Report every such replacement**, and keep each one's behaviour, including order.
- `concept-statistics` and `export-turtle` have no callers. Delete them.
- If an integrations capability is registered under one of these names (grep `register-capabilities!` in ontology-service), report it before removing it. A capability lookup by name elsewhere would break.

Do not touch sormo or orc-sessions; their migration is a later slice.

## Checks (focused; the orchestrator runs the full gate)
- Grep `components`, `bases`, `development`, `projects`, `docs/*.md` and `orc-skills` for every removed name, as `ontology/<name>` and through other aliases of ORC's ontology interface, and for `integration-capabilities`. Paste the result. The only hits allowed are history docs (`docs/ontology-separation/**`, `docs/issues/**`, `docs/build-timeline/**`, `docs/archived/**`, ADRs).
- Run every test namespace you changed, plus the integrations tests, plus `bb scripts/tests/lint_package_disjointness_test.bb`, using a script under `clojure -M:dev:test` (with `-Sdeps '{:aliases {:devtest {:extra-paths ["development/test"]}}}' -M:dev:test:devtest` if any is under `development/test`). Paste the outputs.
- **Lint:**
  - `./scripts/lint.sh` (exit 0)
  - `bb scripts/lint_no_private_ontology_requires.bb`
  - `bb scripts/lint_package_disjointness.bb` on the workspace (it must still pass, checking the six add-on components)
- **The load check:** every namespace under `components/*/src`, `components/*/test`, `bases`, `development/src` must still load. Write a small script that requires them all and reports failures. Paste the count.
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never under `/private/tmp/claude-501/`.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/**`, `docs/ontology-separation/**`, the library checkout, sormo, orc-sessions and other repositories.

## Report back
1. Files changed, and every caller you switched (old call → new call), with any order-preserving replacement for narrower and broader concepts.
2. The removed-name grep and its result.
3. Test, lint and load outputs.
4. Anything you could not do.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Behaviour preservation.** These are deletions and call-site moves; behaviour stays identical.
