# Handoff: ontology-library slice 14b (labels and comments in other languages, annotations, the ontology header, prefixes, Turtle)

You are a fresh implementation agent in the **ontology library** (Clojure, on Grain). The worktree is `/Users/darylroberts/Desktop/Code/ontology-sep-14b`, branch `slice/14b-labels-annotations-header-prefixes`, already checked out. Do not commit; the orchestrator commits after inspection. Do not use `git stash`. This brief is self-contained.

## Goal
Slice 14a made the export lossless for what the library held: an export written by `export-snapshot` (N-Triples, one statement per line, sorted) is read back by `import-rdf!` into a fresh ontology with the same header, which then exports identically. Read `src/ai/obney/ontology/core/lossless.clj` (the writer's statements and the reader, with ONE set of definitions per subject kind of what the reader consumes, shared by the reader and by `consumable-raw?`, which decides when a raw statement must be written in the raw form) and `generate-owl-ttl-snapshot` in `core/graph_evolver.clj`.

This slice adds what the user decided the library should also hold and export, each a general RDF choice.

**1. Concepts gain four optional fields,** accepted by `create-concept!`, `update-concept!` (in `:changes`), contributions (`import-contribution!`) and `prepare`'s operations, stored, returned by every concept read, and exported:
- `:labels`: a map from a language tag to the concept's label in that language, written as `skos:prefLabel "text"@tag`. `:label` stays the untagged label, written untagged as today.
- `:comments`: a map from a language tag to a comment in that language, written as `rdfs:comment "text"@tag`. `:description` stays the untagged `skos:definition`.
- `:see-also`: a vector of names, written as `rdfs:seeAlso <iri>` in their order (keep the order the way 14a keeps alternative labels' order).
- `:is-defined-by`: one name, written as `rdfs:isDefinedBy <iri>`.

A name here is expanded to an IRI the same way concept URIs and predicate names are (item 3).

**2. Ontologies gain four optional header fields,** accepted by `create-ontology!`, `update-ontology!` and `prepare`'s `:create-ontology` and `:update-ontology`, stored, returned by `get-ontology`, and exported on the base IRI:
- `:version`: text, written as `owl:versionInfo "text"`.
- `:license`: written as `<http://purl.org/dc/terms/license>`.
- `:creator`: written as `<http://purl.org/dc/terms/creator>`.

For `:license` and `:creator`: a value that is an absolute IRI is written as an IRI, other text as a plain literal, and either reads back as the same string. `:prefixes` is covered in item 3. Import an export into an ontology whose header the caller created, as today. Importing an export does not change the target's header.

**3. Prefixes.**
- `:prefixes` maps a prefix name to the namespace IRI it abbreviates.
- When the ontology declares a prefix, a compact name `p:local` (a concept URI, predicate name, class name, see-also or is-defined-by name) is written in that namespace. Today such a name is written as an IRI with the scheme `p`, as `<shop:wheel>`.
- The reader compacts an IRI in a declared namespace back to the exact compact name. Keep the 14a exact-name statement as the fallback whenever compaction would not give the stored name, such as overlapping namespaces or a local part that would not read back. When namespaces overlap, the longest one that matches wins.
- The export carries the prefix map in the header so the reader can use it; you choose the encoding, under the library namespace. Names stay stored compact; only their IRIs in the export change.
- Add the Dublin Core terms namespace as the standard prefix `dcterms` beside rdf, rdfs, owl, skos and xsd.

**4. Validation, with refusals that name the offending value** (`incorrect` anomaly, returned, not thrown):
- A language tag must be a well-formed BCP 47 tag: `[A-Za-z]{1,8}(-[A-Za-z0-9]{1,8})*`.
- A prefix name must be a well-formed Turtle prefix: a letter, then letters, digits, `_`, `.` or `-`, not ending in `.`.
- A namespace must be an absolute IRI.
- A standard prefix (rdf, rdfs, owl, skos, xsd, dcterms) cannot be declared with another namespace; with its own, it is accepted.
- Label and comment texts must be nonblank strings.

**5. Turtle.** A new public `export-turtle`, with `[ctx ontology-id]` and `[ctx ontology-id revision]` like `export-snapshot`. It returns `{:ontology-id :revision :turtle-output :triple-count}` and must hold exactly the statements of the N-Triples export:
- `@prefix p: <ns> .` lines first: the ontology's prefixes and every standard prefix the statements use.
- Then one statement per line, in the N-Triples order: three terms separated by single spaces, ending ` .`, with no `;` or `,` grouping. `a` may stand for `rdf:type` in the predicate position.
- An IRI is abbreviated as `p:local` only when it starts with a declared namespace and the rest matches `[A-Za-z0-9_]([A-Za-z0-9_.-]*[A-Za-z0-9_-])?`. Otherwise it stays a full IRI. Datatype IRIs follow the same rule.
- Literals are written exactly as in N-Triples.
- Importing Turtle is not in scope: `import-rdf!` keeps reading N-Triples.

**Behaviour preservation.**
- Every existing test stays green. A graph that uses none of the new fields and declares no prefixes exports byte-identically to today. Check this yourself: export 14a's lossless fixture before and after your change and compare.
- Search does not change: labels in other languages are not searched.
- Foreign (non-export) imports are unchanged.
- Bump `projection/projection-generation`, and pin the new value in its test, only if a cached projection built before your change would now be wrong. Report why you did or did not.

## The spec (tended by the orchestrator, verbatim)
Concept, ConceptDefinition and ConceptChanges gain `labels`, `comments`, `see_also` and `is_defined_by`. Ontology gains `version`, `license`, `creator` and `prefixes`. InitializeOntology and UpdateOntologyMetadata carry them.
```
    @invariant LosslessExport
        -- An export holds everything the graph holds, one RDF statement per
        -- line, in a deterministic order. A concept's description, scope,
        -- entity type, alternative labels, indicators, parents, identifier and
        -- attributes are all written; the label and description carry no
        -- language tag, and the labels and comments given in a language carry
        -- its tag. Its see-also and is-defined-by annotations are written, and
        -- the header's version, license, creator and prefixes. A compact name
        -- whose prefix the ontology declares is written in the namespace that
        -- prefix abbreviates and reads back as the same compact name. A scalar attribute is a typed literal, a keyword or a nil
        -- a literal of a library datatype, a nested value one JSON literal
        -- when JSON represents it exactly and otherwise one literal of the
        -- library's EDN datatype. Each relationship is a statement on a stable
        -- IRI derived from its identifier, carrying its metadata. Declared
        -- classes and predicate policies are written as OWL. Library fields use
        -- one library vocabulary namespace. A statement the library holds
        -- without understanding it is written so that it reads back as that
        -- same statement, never as a concept field or anything else.
        -- Importing an export into a fresh ontology with the same header
        -- reproduces the same concepts, relationships, classes, policies and
        -- such statements (a statement is its subject, predicate, object or
        -- literal, language and datatype; a part that is absent and a part
        -- that is empty are the same), and exporting it again yields the
        -- identical text.

    @invariant TaggedTextAndPrefixesAreChecked
        -- A language tag is a well-formed BCP 47 tag, a prefix name a
        -- well-formed Turtle prefix and its namespace an absolute IRI. A
        -- prefix the library already uses (rdf, rdfs, owl, skos, xsd, dcterms)
        -- cannot be declared with another namespace. A request that breaks
        -- any of these is refused, naming it.

    @invariant TurtleHoldsTheSameStatements
        -- The Turtle rendering of an export declares every prefix it uses and
        -- holds exactly the statements of the N-Triples export, one per line;
        -- a name whose local part Turtle cannot abbreviate is written as a
        -- full IRI.
```

## What exists (written by the orchestrator, do not edit)
- `test/ai/obney/ontology/rich_export_test.clj`: 6 tests, red now:
  - tagged text and annotations exported with their standard predicates and returned unchanged
  - those fields change through `update-concept!`
  - the header exported and returned, and changed through `update-ontology!`
  - compact names written in the declared namespace and read back compact
  - malformed tags and prefixes refused by name
  - the Turtle rendering: expanded through its declarations, it is exactly the N-Triples export, every abbreviation's prefix is declared, and a name Turtle cannot abbreviate stays a full IRI
- `specs/ontology.allium` and `specs/test-coverage.json`, tended and mapped (the ledger passes).

Read the test file in full; it is the contract. If an expectation looks wrong after you trace it, stop and report it with the trace.

## Read first
- `src/ai/obney/ontology/core/lossless.clj`, `core/graph_evolver.clj` (`generate-owl-ttl-snapshot`), `core/operations.clj` (`export-snapshot`, `import-rdf!`, `import-export!`)
- `core/commands.clj`: how concept and ontology commands are planned, `prepare-contribution`, the `:ontology/import-export` command
- `core/prepare.clj` (`stage-operation`), `core/schemas.clj` and `core/api_schemas.clj` (closed request schemas), `core/state.clj` and `core/projection.clj` (how events fold into ontology and concept state)
- `src/ai/obney/ontology/interface.clj`: the docstrings of `create-ontology!`, `update-ontology!`, `create-concept!`, `update-concept!`, `export-snapshot`; `docs/usage.md`, "Export and import"
- `test/ai/obney/ontology/lossless_export_test.clj` (14a's contract, which must stay green)

## TDD order (one test at a time: see it red, make it green, then the next)
1. `the-header-returns-from-an-export-unchanged`: the fields stored and changed, then exported and returned.
2. `tagged-text-and-annotations-can-change`.
3. `tagged-text-and-annotations-return-from-an-export-unchanged`.
4. `malformed-tags-and-prefixes-are-refused-naming-them`.
5. `a-compact-name-is-written-in-the-namespace-its-prefix-declares`.
6. `the-turtle-rendering-holds-the-same-statements`.

## Runs
- **Focused:** `clojure -M:test ai.obney.ontology.rich-export-test ai.obney.ontology.lossless-export-test ai.obney.ontology.rdf-test`.
- **At the end:** the full suite `clojure -M:test`, `./scripts/lint.sh` (0 findings) and `python3 scripts/check_obligations.py` (pass).
- **Docs:** update the docstrings of every public function you change, plus the new `export-turtle`, and `docs/usage.md` "Export and import". Docs state what the library does in plain present tense.
- **Files:** temporary files only under the worktree, in a directory you delete afterwards, never under `/private/tmp/claude-501/`.
- **JVMs:** one at a time, and leave none running. Check with `pgrep -fl java` and `lsof -p <pid> -a -d cwd`; only JVMs whose cwd is this worktree are yours.

## Do NOT touch
`specs/**`, the orchestrator's test file, other worktrees and repositories.

## Report back
1. Files changed.
2. The encodings chosen: the prefix map in the header, how compaction picks a prefix, and when an exact-name statement is still written.
3. The validation rules as implemented.
4. Red to green per test, in order, and the before/after byte comparison of the 14a fixture's export.
5. Whether you bumped the projection generation, and why.
6. Spec divergences, classified (spec bug / code bug / aspirational / intentional gap), and anything you could not confirm.

## Disciplines (verbatim)
- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline:** never edit `.allium` files; report divergences classified; never weaken a test; a test green before implementation is a finding.
