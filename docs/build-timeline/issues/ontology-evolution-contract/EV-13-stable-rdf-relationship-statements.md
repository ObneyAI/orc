# EV-13 — Stable RDF relationship statements

**Parent PRD:** docs/build-timeline/prd/ontology-evolution-contract.md  
**Specification source:** specs/ontology.allium, especially RelationshipMetadata, ConceptRelationship,
RelationshipStatement, and ExportRelationshipAsRdf.  
**Type:** AFK  
**Blocked by:** EV-4 landed and independently accepted through /inspect-orc.

## What to build

Extend the canonical ontology export path so every Concept relationship remains queryable as its ordinary RDF
triple. When and only when the relationship carries metadata, also export a stable-IRI rdf:Statement resource bound
to that same subject, predicate, and object and carrying the supported metadata.

The statement identity must be deterministic and stable across repeated export of the same relationship, distinct
for different relationship identities, and safe for supersession references. Bare relationships must not be
reified. External RDF parsing must prove both the ordinary triple and metadata statement survive round trip; an
internal string/EDN assertion is insufficient. Export remains tenant/ontology scoped and assertion-driven. RDF-star
is outside the default contract.

## Acceptance criteria

- [ ] Every exported relationship produces its ordinary source/predicate/target RDF triple.
- [ ] A metadata-rich relationship additionally produces one stable-IRI rdf:Statement with matching rdf:subject,
      rdf:predicate, and rdf:object plus all supported metadata.
- [ ] Re-export produces the same statement IRI and no duplicate semantic statement.
- [ ] Two distinct relationship identities cannot collide on one statement IRI.
- [ ] A bare relationship produces no rdf:Statement resource.
- [ ] supersedes_statement_uri remains a resolvable stable relationship between statement resources.
- [ ] A real external RDF parser round-trips the ordinary triple and metadata statement without semantic loss.
- [ ] Export/readback is tenant and ontology scoped and reachable through the canonical public path.
- [ ] Tests assert parsed RDF graph facts, not byte substrings or serializer formatting.

## Stable Allium obligations

Exact stable IDs from the current 844-obligation Allium plan:

- value-equality.RelationshipMetadata
- entity-fields.RelationshipMetadata
- entity-fields.ConceptRelationship
- entity-optional.ConceptRelationship.metadata
- entity-fields.RelationshipStatement
- rule-success.ExportRelationshipAsRdf

## Prototype decision and cadence

No prototype. Stable-IRI rdf:Statement plus the ordinary triple is ratified. If the current RDF library cannot
round-trip a specified metadata datatype or IRI form, stop and report the exact unsupported case as a divergence;
do not switch to RDF-star, blank nodes, or a serializer-specific representation.

## Handoff dependency rule

Do not author or dispatch EV-13 until EV-4 has landed and passed /inspect-orc. The handoff must use the canonical
operation's real ontology/run identity and the current serializer's public API. Do not pre-write it against an
assumed relationship/event shape.

## TDD and /inspect-orc stage gate

1. The orchestrator runs /propagate only for the stable IDs owned by this issue and records the original generated output.
2. Run the first generated test before implementation and witness a genuine RED. An already-green test is a finding to investigate.
3. Only after RED is witnessed may the orchestrator write the implementation handoff from the blockers' real inspected APIs.
4. Implement one public-interface behavior at a time: RED → GREEN → REFACTOR.
5. Run focused tests, then clojure -M:poly test brick:ontology and any other affected brick; prove the suites actually ran.
6. The orchestrator independently runs /inspect-orc: re-read the implementation, re-run proof, adversarially exercise failures, and read projections/events back.
7. Re-run allium check specs, allium analyse specs, and /weed in check-only mode; compare with specs/COVERAGE.md and classify every divergence.
8. The next dependent edge opens only after inspection accepts this slice.

## Do NOT touch

- specs/*.allium — report every divergence; do not edit the specification. Only the orchestrator may use /tend.
- components/ontology/CONTEXT.md — glossary changes belong to the orchestrator.
- Another EV slice's behavior or API. If a required blocker API is absent or differs from its issue, stop and report.
- Legacy builders except for a narrowly required deprecation assertion; do not create a compatibility redirect.
- Unrelated tests, docs, ADRs, provider configuration, or generated artifacts.

## Report back

- Classify every spec/code disagreement as exactly one of: spec bug, code bug, aspirational design, or intentional gap.
- Include the propagation coverage line exactly as: N obligations, M covered, K uncovered.
- Give one explicit reason for every uncovered obligation; no silent caps.
- Identify every generated mock, stub, TODO, skipped provider path, or harness limitation as a tracked gap.
- Report commands actually run, projection/event evidence actually read, missteps, and anything not verified.

## Disciplines

The Core disciplines from AGENTS.md are binding and reproduced verbatim:

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or
  the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can
  fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never
  horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive
  refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network,
  share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges
  React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing
  (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a
  durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's
  "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the
  `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project-specific additions:

- Assert Grain events landed by reading projections back; never trust only a function return.
- Use public Polylith interfaces and the command → event → projection path; no bare event-store appends.
- Generated tests are contract. Never weaken, delete, narrow, skip, or over-mock one to obtain green.
- Compare Allium diagnostics with specs/COVERAGE.md; an exit code alone is not a verdict.
- Use /inspect-orc for the independent stage gate after any dispatched ORC/Grain slice.
- Commit, stage, push, deploy, clean, or remove files only when explicitly asked.
