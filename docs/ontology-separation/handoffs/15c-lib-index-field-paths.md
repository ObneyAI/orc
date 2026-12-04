# Handoff: lib slice 15c (index field paths)

You are a fresh implementation agent in the **ontology library** repository: a general Clojure library for building, keeping and searching knowledge graphs on Grain. This brief is self-contained.

## Goal
An index definition's `:fields` today names only a concept's own top-level fields, such as `:label` and `:description`. Hosts keep derived text inside a concept's attributes, for example a summary at `{:attributes {:notes {:summary "..."}}}`, and need to index it. This slice lets a field be a **path**: a concept field followed by keys into its value. It works for vector and late-interaction indexes alike.

The spec, excerpted verbatim from `specs/ontology.allium` (already tended):

```
    @invariant DerivedIndexes
        -- An index is derived data, never a fact about a concept. A host
        -- defines each index: which fields of which classes it covers, and the
        -- embedder that turns their text into vectors. A field is one of a
        -- concept's fields, or a path from one of them through the keys of its
        -- value, such as a value held in the concept's attributes; a value
        -- absent at a field gives no text. Building, catching up or rebuilding
        -- an index never writes a graph event and never changes a revision or a
        -- guard. A change of embedding model builds a new index from the
        -- concepts' text, with no event written to any concept. Indexes are
        -- isolated by store, tenant, definition and model.
```

## What exists (written by the orchestrator, do not edit)
- **`test/ai/obney/ontology/index_field_paths_test.clj`.** The spec-derived tests, 6 of them. They are red now: 20 assertion failures and 0 errors.
- **`specs/ontology.allium` and `specs/test-coverage.json`.** Tended and mapped.

## The code to change
- **`src/ai/obney/ontology/core/index_layer.clj`:**
  - `covered-text` builds an index's text: for each field, `(get concept field)`, where nil gives nothing, a collection gives its elements' strings sorted, and anything else gives `(str v)`; the parts are joined by a space; blank text means the concept is not covered.
  - `definition` validates an index definition. It requires `:kind`, non-empty `:fields` and the kind's provider.
  - `relationship-fields` (`#{:broader :narrower :related :relations}`) decides, in `touched-keys` and `append!`, whether a field is a view of the concept's relationships and needs the concept view.
  - The index key holds `(pr-str {:kind .. :fields (vec (:fields d)) :classes ..})`, so a different field or path is a different index.
- **`src/ai/obney/ontology/interface.clj`:** the docstring paragraph beginning "An index holds, for each concept it covers, the text of its fields joined in order" (around line 973), and the `:ontology/indexes` description wherever it says what `:fields` holds.

## Design you must follow
**A field is either:**
- a **keyword**, a concept field, exactly as today; or
- a **path**: a non-empty vector whose first element is a keyword (a concept field), followed by zero or more keys, each a keyword or a string. Its value is `(get-in concept path)`.

**Rendering.** A path's value is rendered exactly as a top-level field's value is today: nil gives nothing, a collection gives its elements' strings sorted, and anything else gives `(str v)`. Text joins the fields in order, as today; blank text means the concept is not covered, as today.

**Relationships.** A path counts as a relationship view when its first element is one of `relationship-fields`. Apply this to both uses (`touched-keys` and `append!`) through one helper.

**Validation.** In `definition`, every field must be a keyword or a path. Anything else fails with the existing `errors/require!` (`:incorrect`), naming the index and the field. Ill-formed fields include:
- an empty vector
- a path whose first element is not a keyword
- a key that is neither a keyword nor a string
- a field that is neither a keyword nor a vector, such as a string or a number

**Catch-up.** No change is needed beyond the text. An update of `:attributes` already touches the concept, and rows and vectors are reused by text.

**Docs.** Update the interface docstrings so a reader learns the path form, with one example (`[:attributes :notes :summary]`).

Make no other change.

## TDD
- Make the six tests green one at a time, and report each red-to-green transition honestly.
- If the design states behaviour the tests leave open, add tests in a new file, `test/ai/obney/ontology/index_field_paths_more_test.clj`, red first. Examples:
  - a path rooted at `:broader` is caught up when a relationship changes
  - a path to a collection renders sorted
  - the error names the field

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-15c`, branch `slice/15c-index-field-paths`. Work only there and **do not commit**.
- **Runs:**
  - `clojure -M:test ai.obney.ontology.index-field-paths-test ai.obney.ontology.index-layer-test ai.obney.ontology.index-layer-more-test` (only those suites, plus your more-test)
  - `./scripts/lint.sh` (0 findings)
  - `python3 scripts/check_obligations.py` (pass)
  - Do not run the whole suite; the orchestrator runs it.
- **JVMs:** one at a time, and leave none running.

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `scripts/`, `deps.edn`, `companions/`, the existing test files, and any repository other than this worktree.
- If you believe one of those is wrong, report it with evidence, classified as spec bug, code bug, aspirational or intentional gap.

## Live QA the orchestrator will run
- The whole core suite and the companion suites.
- Mutation tests:
  - a path read as its first key only
  - string keys rejected
  - the relationship check on paths dropped
  - an empty path accepted
  - a nested value rendered with `pr-str`

## Report back
1. Files changed.
2. Test, lint and obligation output, pasted.
3. Red-to-green per test, honestly, including your own mis-steps.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Never edit `.allium` files.
- Report any spec/code divergence as one of: spec bug, code bug, aspirational, or intentional gap.
- Never weaken a generated test to make it pass.
- A test that passes before implementation is a finding, not a success.

**Generality.** The library is general. No vocabulary or assumption of any particular host application enters it.
