# Handoff — PF-2: salvage declared collection writes at element depth

Implementation brief for a fresh agent. Shared checkout,
`feature/ontology-architecture` @ `287b4acf` plus uncommitted work. Self-contained;
do not dereference `specs/`. Commit nothing, stage nothing.

## ⚠ This is orc-service — a different blast radius from every recent slice

`components/orc-service` is the **engine every ORC consumer runs through**, not
our ontology brick. A change here reaches bryc, yellow_ventures, obney-ops and
anything else on this executor. Two consequences:

- **Gate BOTH bricks**: `brick:orc-service` (~97 namespaces) *and*
  `brick:ontology` (~146). The ontology brick is the consumer that exercises this
  path in anger.
- Be conservative. The existing PF-1 behaviour is load-bearing for other people's
  workflows; you are extending it, not redesigning it.

## Why this exists (measured, not hypothesised)

PF-1 salvages a collection-schema write that arrives as raw text. Its condition
(`executor.clj`, `salvage-collection-string-writes`) is:

```clojure
(and (collection-spec? spec) (string? v))
```

It fires only when the **whole value** is a String. **It has no notion of depth.**

The incident: a survey profile declared

```clojure
[:sample [:vector [:map-of :string :any]]]
```

and the model returned a **vector of Strings**. The top-level value is a genuine
vector, so `(string? v)` is false, PF-1 never fires, the write fails blackboard
validation, model-extract never runs, and the source lands **zero concepts** — an
empty graph from a real build. It is non-deterministic by nature (the same call
returns maps on some attempts, strings on others), which is why it read as a
transient for a day.

Note the prompt is *already* explicit — the schema description says "each entry a
real map of column-name -> value (NOT a string)" with a worked example. **Do not
attempt to fix this by improving the description.** It is a structural gap.

## The change

Teach the existing salvage to recurse **one declared level**:

- when a declared spec is a collection whose **element spec** is itself a
  collection/map, and an element arrives as a String, EDN-parse that element
  (reuse `safe-edn-collection-parse` and the existing markdown-fence stripping);
- an element that cannot be parsed into its declared shape is
  **`:unsalvageable`**, reported on the existing path so the node re-asks.

**SALVAGE IS NOT TOLERANCE.** Do not drop unparseable elements to make the write
pass. Dropping is the same false-green disease one level down — and there is a
test pinning exactly that. Today the node reports `:success` with a mangled
collection; that is the bug, not just the missing parse.

Keep the return shape (`{:outputs … :salvaged […] :unsalvageable […]}`) and the
existing loud-failure branch. You are adding depth, not a new mechanism.

## TDD cycle list

Propagated tests:
`docs/build-timeline/issues/identity-keying-gate/propagated-tests/pf2_element_depth_salvage_test.clj`.
Copy into `components/orc-service/test/ai/obney/orc/orc_service/` as your first act.

**Verified RED before dispatch** — and note which are already green:

- RED: `vector-of-edn-string-elements-is-salvaged-elementwise` — elements stay text.
- RED: `no-element-of-a-declared-collection-lands-as-text`.
- RED: `an-unsalvageable-element-fails-loudly-and-is-not-dropped` — currently
  `(not (not= :success :success))`, i.e. the node reports SUCCESS with a mangled
  collection.
- ALREADY GREEN, and must stay green: `whole-value-string-salvage-still-works`
  (PF-1's original case) and `already-correct-elements-are-untouched`.

Order: (1) elementwise salvage, (2) the no-text invariant, (3) loud failure for an
unsalvageable element, then re-confirm the two guards.

Then hand-authored cycles: a nested field reached via `:original-key` +
`:nested-key` (the flattened-map path PF-1 already handles — does depth compose
with it?); a `[:map-of :string [:vector :any]]` value whose *values* are text
(does your recursion cover map values, or only vector elements? decide, test it,
and say which in your report); and an empty collection (must not regress).

**Tests are contract. Never weaken one.** Green-before-implementing is a finding.

## Spec excerpt (verbatim — `specs/orc-service.allium`)

```
rule SalvageDeclaredCollectionWrites {
    when: NodeCompletes(node_execution, outputs, usage)

    ensures:
        for write in declared_collection_writes(node_execution.node, outputs):
            write.value_is_text implies
                SalvageAttempted(write: write, depth: write.declared_depth)
}

invariant NoDeclaredCollectionLandsAsText {
    for value in ExecutionValues:
        value.declared_as_collection implies not value.is_text
}
```

**Obligations covered:** `rule-success.SalvageDeclaredCollectionWrites`,
`invariant.NoDeclaredCollectionLandsAsText`.

## Do NOT touch

- `specs/*.allium` — **report divergences, never edit.**
- `CONTEXT.md`.
- Any existing test file, especially
  `executor_complex_write_salvage_test.clj` and
  `survey_map_final_salvage_test.clj` — they are PF-1's regression net. If either
  goes red, that is a regression you caused; root-cause it, never adjust it.
- PF-1's top-level behaviour, its return shape, or its loud-failure branch.
- The ontology brick. The survey schema is CORRECT as written — the fix belongs
  in the executor, which is the whole point of this slice.
- `resolve-fn` / the code-node path (unrelated, recently changed upstream).

## Live QA the orchestrator will run

- A real pseo build, confirming the survey profile now lands with map elements
  and the source extracts concepts. This slice is the current blocker for that
  build, so its success IS the proof.
- Both brick gates, each asserted to have ACTUALLY run (namespace count > 0 +
  completion marker).

## Disciplines (binding — verbatim)

- **Never assume. Chase every bug to its ROOT CAUSE.** Reproduce → minimize → fix
  the actual cause. Rule out the *harness itself* — distinguish "the work is
  wrong" from "my measurement is wrong."
- **TDD: red → green → refactor, one test at a time.** Vertical tracer bullets.
  Test **behavior through public interfaces**.
- **Durable tests AND live QA.**
- **No hardcoded phrase lists, per-source rules, domain names or tuned constants.**
  The recursion is driven by the DECLARED spec, never by field names.
- **Gate via `clj -M:poly test brick:orc-service` AND `brick:ontology` from the
  repo root.** Never `:dev:test` alone — false-green. Zero output is a harness
  fault, not a pass.
- **Report faithfully**, including your own mis-steps.
- **Commit nothing. Stage nothing.**

## Report back

- What you **independently** verified — both gates, namespace counts, output read.
- Coverage line: `N obligations, M covered, K uncovered`, reason per uncovered.
- Your answer to "does the recursion cover map VALUES, or only vector elements?"
- Whether depth composes with PF-1's flattened `:nested-key` path.
- Confirmation both PF-1 regression guards and both existing salvage test
  namespaces are still green, **unmodified**.
- **Anything a consumer outside this repo could notice** — this is shared engine
  code and the change needs relaying.
- Any mock/stub/TODO as a tracked gap; proposed divergence classifications; your
  own mis-steps and anything unverified.
