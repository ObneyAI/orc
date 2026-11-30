# Handoff: library slice 14a (lossless export and round trip)

You are a fresh implementation agent in the **ontology library** (`ObneyAI/ontology`), a standalone Clojure library on Grain. The worktree is `/Users/darylroberts/Desktop/Code/ontology-sep-14a`, branch `slice/14a-lossless-export-and-round-trip`. Do not commit; the orchestrator commits after inspection. This brief is self-contained.

## Goal
`export-snapshot` drops most of what a graph holds. It writes a concept's label (forced to `@en`), alternative labels, entity type and a `:definition` key that concepts do not have. It loses:
- descriptions, scope, indicators, parents, identifiers, attributes
- relationship identifiers and metadata
- declared classes and predicate policies

The user decided export must be **lossless**: export, `import-rdf!` into a fresh ontology with the same header, export again; the two exports are identical and the graph is equal.

This slice does it for everything the library holds today. Slice 14b later adds new fields: language-tagged labels, annotations, header fields and Turtle prefixes.

**The decided encodings:**
- **One RDF statement per line,** full IRIs, deterministic order. That is the N-Triples subset `import-rdf!` already parses; it rejects blank nodes, so none are used.
- **Concepts:**
  - `rdf:type skos:Concept`
  - `skos:prefLabel` and `skos:altLabel` as plain literals with **no language tag**
  - `skos:definition` from `:description`
  - parents as `skos:broader`
  - the library fields (scope, entity type, indicators, concept identifier) under the library vocabulary namespace `urn:ai.obney.ontology:`
- **Attributes,** one statement each, under the ontology's base IRI (one predicate per key):
  - **Scalars:** XSD-typed literals (`xsd:string`, `xsd:integer`, `xsd:double`, `xsd:boolean`).
  - **Keywords and nil:** a keyword is a literal of a library datatype, so it returns as a keyword. A nil is a literal of a library datatype, so the key survives.
  - **Nested values JSON represents exactly** (string keys; numbers, strings, booleans, null, lists): one `rdf:JSON` literal.
  - **Anything else** (keyword keys or values inside, sets, namespaced keywords): one literal of the library's EDN datatype. Choose its IRI under the library namespace.
  - **Keys:** keyword, namespaced-keyword and string keys must each return as they were. Design the predicate encoding so it does, and document it.
- **Relationships:** a reified statement on a stable IRI derived from the relationship identifier, under the library namespace. It carries `rdf:subject`, `rdf:predicate` and `rdf:object`, and its metadata as one value literal (JSON when exact, else EDN). The relationship's own triple is written too, so plain RDF tools see the edge.
- **Classes and policies as OWL:**
  - `owl:Class`, `rdfs:subClassOf`, `owl:disjointWith`, `owl:equivalentClass`
  - `owl:SymmetricProperty`, `owl:TransitiveProperty`, `owl:FunctionalProperty`, `owl:InverseFunctionalProperty`
  - `owl:inverseOf`, `rdfs:subPropertyOf`, `owl:equivalentProperty`, `rdfs:domain`, `rdfs:range`
  - Library-only rules (hierarchical, cross-ontology, exactly-once restrictions, write-once fields, identity-stable, URI-stable when present) are statements under the library namespace.
- **The header:** the ontology's name, description and scope on the `owl:Ontology` subject (the base IRI). No ontology identifier, revision or timestamp is written, so a fresh ontology with the same header exports identically.
- **`import-rdf!`** reads all of this back:
  - the library's own statements become concepts with their identifiers and attributes
  - reified statements become relationships with their identifiers and metadata
  - OWL and library schema statements become class declarations and predicate policies, in one import
  - Foreign RDF keeps importing as it does today.

**The spec** (`specs/ontology.allium`, already tended; the ledger maps the tests), verbatim:

```
    @invariant LosslessExport
        -- An export holds everything the graph holds, one RDF statement per
        -- line, in a deterministic order. A concept's description, scope,
        -- entity type, alternative labels, indicators, parents, identifier and
        -- attributes are all written; labels carry no language tag unless one
        -- was given. A scalar attribute is a typed literal, a keyword or a nil
        -- a literal of a library datatype, a nested value one JSON literal
        -- when JSON represents it exactly and otherwise one literal of the
        -- library's EDN datatype. Each relationship is a statement on a stable
        -- IRI derived from its identifier, carrying its metadata. Declared
        -- classes and predicate policies are written as OWL. Library fields use
        -- one library vocabulary namespace. Importing an export into a fresh
        -- ontology with the same header reproduces the same concepts,
        -- relationships, classes and policies, and exporting it again yields
        -- the identical text.
```

## What exists (written by the orchestrator, do not edit)
`test/ai/obney/ontology/lossless_export_test.clj`: 3 tests, red today.
- **`an-export-imports-into-a-fresh-ontology-unchanged`:** a graph with every field and rule, exported, imported into a fresh tenant's ontology with the same header, and exported again. It checks equal concepts, relationships, classes and policies, and identical text.
- **`an-export-writes-every-field`:** the encodings above, line by line.
- **`attribute-values-of-every-kind-return-exactly`.**

Read it in full; it is the contract.

## Read first
- `src/ai/obney/ontology/core/graph_evolver.clj`: `concept->ttl-triples`, `relationship->ttl-triple`, `tbox->ttl-lines`, `generate-owl-ttl-snapshot`.
- `src/ai/obney/ontology/core/rdf.clj`: `parse-ntriples` (typed and language literals) and `extract-concepts-from-rdf`.
- `src/ai/obney/ontology/core/operations.clj` and `core.clj`: `export-snapshot` and `import-rdf!`, and how an import becomes a contribution, including its `:tbox`.
- `src/ai/obney/ontology/core/state.clj`: what a class declaration and a predicate policy hold.
- `test/ai/obney/ontology/rdf_test.clj` and the export tests (grep `export-snapshot` under `test/`). They must stay green, or change only where they asserted the old lossy output. List each such change, with the old and new assertion.

## Points to get right
- **Determinism:** sorted lines, and stable IRIs for statements and keys. The same graph in two tenants exports the same text.
- **Import order:** schema before data, so policies and classes exist when concepts and relationships land. A schema statement the library cannot express is rejected by name, never dropped silently.
- **Revisions:** `export-snapshot` at a past revision writes that revision's graph in the same encoding.
- **Cross-graph links** (incident relationships to another ontology) are written as today. A single-ontology round trip need not recreate the other graph.
- **Docs:** update the `export-snapshot` and `import-rdf!` docstrings, and add an export section to `docs/usage.md`.

## TDD
Make one test at a time go red to green, in the file's order; report each. If an expectation looks wrong after tracing it, stop and report it. Never change the test.

## Environment and runs
- **Focused tests:** `clojure -M:test ai.obney.ontology.lossless-export-test ai.obney.ontology.rdf-test`, plus every test namespace that calls `export-snapshot` or `import-rdf!`.
- **Checks:**
  - `./scripts/lint.sh` (exit 0)
  - `python3 scripts/check_obligations.py` (pass)
  - `allium check specs/ontology.allium`
- **Full suite:** run it once at the end.
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never in `/private/tmp/claude-501/...`.
- **JVMs:** one at a time, and leave none running (check each Java process's cwd; only one whose cwd is this worktree is yours).

## Do NOT touch
`specs/ontology.allium`, `specs/test-coverage.json`, the orchestrator's test file, other repositories.

## Report back
1. Files changed.
2. The encodings you chose for keys, the EDN and keyword datatypes, nil, statement IRIs and library schema statements.
3. Outputs: focused tests, lint, obligation check, `allium check`, the full suite.
4. Every existing test assertion you changed, with the old and new.
5. Red to green per test, honestly.
6. Any spec divergence, classified.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.

**Generality (library slices).** Tests use a non-ORC fixture. No ORC vocabulary enters the library (P2).
