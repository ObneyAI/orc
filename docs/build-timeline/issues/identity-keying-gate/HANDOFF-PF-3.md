# Handoff — PF-3: expand a `final!` map write per declared field before salvage

Implementation brief for a fresh agent. Shared checkout,
`feature/ontology-architecture` @ `287b4acf` plus uncommitted work. Self-contained;
do not dereference `specs/`. Commit nothing, stage nothing.

## ⚠ orc-service again — shared engine, two gates

Same blast radius as PF-2: this is the executor every ORC consumer runs through.
Gate **`brick:orc-service`** (~99 namespaces) *and* **`brick:ontology`** (~146),
each from the repo root. **Run them ONE AT A TIME** — running both concurrently
produces load-sensitive flakes (`concurrent-rebuild-no-anomalies-in-memory` and
`det-e2e-081-seed-bootstrap` both failed that way today and neither reproduced in
isolation). A failure you cannot reproduce in isolation is a flake, not your bug —
but confirm it, do not assume it.

## Why this exists (measured on a real build)

The survey — the **one sanctioned repl-researcher** in the ontology pipeline —
called `final!` with a proper MAP whose **seven fields were each a String of valid
JSON**:

```
:entity-candidates  "[\"Institution\", \"Educational Program\"]"
:linking-keys       "[\"instid\", \"cipcode\"]"
```

`salvage-final-collection-writes` (`executor.clj:1296`, SURVEY-MAP(C)) builds its
field list as:

```clojure
(for [k (:writes node)]
  {:original-key k :nested-key nil :spec (get-in blackboard [k :schema])})
```

`:nested-key nil` is **hardcoded**, so it only ever asks "is `:profile` ITSELF a
String?". `:profile` *is* a proper map — the strings are one level in. Nothing
fired, the write failed blackboard validation at the delegate seam, model-extract
never ran, and the source landed **zero concepts**.

**Three depth cases; this is the uncovered one:**

| case | status |
|---|---|
| the whole value is text | PF-1 ✅ |
| a vector's ELEMENTS are text | PF-2 ✅ |
| a declared MAP's FIELDS are text, via `final!` | **PF-3 — this slice** |

The `:ai` leaf path already expands a closed `[:map …]` write per field via
`flatten-output-schema`. The `final!` path does not. **The obligation is
indifferent to which node kind produced the write; the implementation is not.**

## The change

Expand a `final!` write whose declared schema is a closed `[:map …]` into its
**per-field** specs before handing them to the salvage — the same expansion the
leaf path gets.

- **Reuse `flatten-output-schema`** (or whatever the leaf path already uses) rather
  than writing a second walker. A second walker is how these three cases drifted
  apart in the first place.
- A field whose declared spec is a collection and whose value is text gets
  EDN-salvaged; PF-2's element depth then applies **inside** that field, so the
  two compose (there is a test for this).
- Non-map schemas and scalar fields are untouched.

**SALVAGE IS NOT TOLERANCE.** A field that cannot be parsed into its declared
shape stays unsalvageable and takes the existing loud-failure path so the node
re-asks. Do not drop it, and do not coerce it to something that merely validates.

## TDD cycle list

Propagated tests:
`docs/build-timeline/issues/identity-keying-gate/propagated-tests/pf3_final_map_field_salvage_test.clj`.
Copy into `components/orc-service/test/ai/obney/orc/orc_service/` as your first act.

**Verified RED before dispatch** — the incident reproduced in a unit test
(`(not (vector? "[\"Institution\" \"Educational Program\"]"))`). Note which are
already green and must STAY green: `whole-final-value-string-salvage-still-works`
and `already-correct-fields-are-untouched` (SURVEY-MAP(C)'s regression net).

Order:
1. `final-map-fields-that-arrive-as-text-are-salvaged` — the incident.
2. `no-declared-field-of-a-final-map-lands-as-text` — the invariant.
3. `an-unsalvageable-field-fails-loudly-and-is-not-dropped`.
4. `depth-composes-inside-a-final-map-field` — PF-2 must still apply one level in.
5. Re-confirm the two guards.

Then hand-authored cycles: a `final!` map with a mix of scalar and collection
fields (scalars untouched); an empty map; a field declared `[:map-of …]` rather
than `[:vector …]`; and a node with MULTIPLE `:writes` where only one is a map.

**Tests are contract. Never weaken one.** Green-before-implementing is a finding.

## Spec excerpt (verbatim — `specs/orc-service.allium`)

```
invariant NoDeclaredCollectionLandsAsText {
    for value in ExecutionValues:
        value.declared_as_collection implies not value.is_text
}

invariant FinalWritesAreExpandedLikeLeafWrites {
    for node_execution in NodeExecutions:
        node_execution.produced_final_write implies
            node_execution.writes_expanded_per_declared_field
}

rule SalvageDeclaredCollectionWrites {
    when: NodeCompletes(node_execution, outputs, usage)

    ensures:
        for write in declared_collection_writes(node_execution.node, outputs):
            write.value_is_text implies
                SalvageAttempted(write: write, depth: write.declared_depth)
}
```

**Obligations covered:** `invariant.FinalWritesAreExpandedLikeLeafWrites`,
`invariant.NoDeclaredCollectionLandsAsText`,
`rule-success.SalvageDeclaredCollectionWrites`.

## Do NOT touch

- `specs/*.allium` — **report divergences, never edit.**
- `CONTEXT.md`.
- Any existing test file, especially `survey_map_final_salvage_test.clj`,
  `executor_complex_write_salvage_test.clj`, and PF-2's two namespaces — they are
  the regression net for all three depth cases.
- PF-1's or PF-2's behaviour, return shapes, or loud-failure branches. You are
  adding **expansion**, not changing salvage.
- The ontology brick. The survey's profile schema is CORRECT as written — the fix
  belongs in the executor.

## Live QA the orchestrator will run

- A real pseo build. **This slice is the current blocker for it**, so the survey
  profile landing with real collection fields — and the source finally extracting
  concepts — IS the proof. Note the model's output shape varies run to run, so a
  single green run is suggestive, not conclusive; I will judge it against the
  store, not the console.
- Both brick gates, each asserted to have ACTUALLY run.

## Disciplines (binding — verbatim)

- **Never assume. Chase every bug to its ROOT CAUSE.** Reproduce → minimize → fix
  the actual cause. Rule out the *harness itself* — distinguish "the work is
  wrong" from "my measurement is wrong."
- **TDD: red → green → refactor, one test at a time.** Vertical tracer bullets.
  Test **behavior through public interfaces**.
- **Durable tests AND live QA.**
- **No hardcoded phrase lists, per-source rules, domain names or tuned constants.**
  Expansion is driven by the DECLARED schema, never by field names.
- **Gate ONE AT A TIME via `clj -M:poly test brick:<x>` from the repo root.**
  Never `:dev:test` alone — false-green. Zero output is a harness fault, not a pass.
- **Report faithfully**, including your own mis-steps.
- **Commit nothing. Stage nothing.**

## Report back

- What you **independently** verified — both gates (run separately), namespace
  counts, output read.
- Coverage line: `N obligations, M covered, K uncovered`, reason per uncovered.
- Whether expansion reuses the leaf path's existing walker or duplicates it — and
  if it duplicates, why that was unavoidable.
- Confirmation the SURVEY-MAP(C), PF-1 and PF-2 regression namespaces are green
  and **unmodified**.
- **Anything a consumer outside this repo could notice** — shared engine code.
- Any mock/stub/TODO as a tracked gap; proposed divergence classifications; your
  own mis-steps and anything unverified.
