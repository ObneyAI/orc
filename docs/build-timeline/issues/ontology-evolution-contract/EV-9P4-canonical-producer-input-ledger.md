# EV-9P4 — Canonical Producer input ledger

**Parent:** [EV-9P PRD](../../prd/ev9p-durable-producer-input-attribution.md)  
**Type:** AFK  
**Status:** implemented and independently inspected  
**Blocked by:** EV-9P3

## What to build

Add the authorized public composed read `(get-producer-input-ledger ctx run-id)` over accepted Concept contributions,
their exact tenant-scoped durable `:ontology/concept-created` facts, and the existing Attributed Relationship-draft
and Candidate-axiom-input projections. It returns one deterministic
run-owned Producer input ledger without appending an event or introducing a stored ledger projection/navigation.
Group value-equal eligible payloads without losing any ordered occurrence or provenance, and retain ineligible
occurrences with their reason outside executable membership.

## Acceptance criteria

- [x] `(get-producer-input-ledger ctx run-id)` returns exactly `run-id`, version `producer-input-ledger-v1`, ordered
      `eligible-groups`, ordered `ineligible-occurrences`, and `digest`; missing tenant or authorization is forbidden,
      while an unknown or wrong-tenant run is not found.
- [x] The query composes existing durable evidence: contribution/input projections plus the exact tenant-scoped
      `:ontology/concept-created` fact resolved by contributed Concept ID. It never reads the current mutable Concept
      projection for creation semantics, and introduces no new ledger event, stored projection/entity, or navigation.
- [x] Kind order is accepted Concept, attributed Relationship, Candidate axiom. Total order is Source-pass coordinate,
      kind, kind-specific immutable coordinate, then stable occurrence UUID; grouped entries are positioned by their
      earliest member and preserve all member references in occurrence order.
- [x] Eligible entries group by kind plus canonical payload value, never by hash alone. Hash collisions cannot alias
      value-distinct payloads, and every invalid Relationship occurrence remains an isolated ineligible row with its reason.
- [x] Optional context capability `:ontology/producer-input-ledger-semantic-hash-fn` has exact unary signature
      `(fn [canonical-payload-string] nonblank-hash-string)`. It is invoked only after the exact public canonical
      payload String is derived, once per returned entry; absence defaults to `orc/canonical-content-hash`.
- [x] A configured non-function or a nil/non-string/blank return produces `::anom/incorrect`; a thrown capability
      failure produces `::anom/unavailable`. Either failure returns no partial ledger. The query remains read-only.
- [x] A collision function returning the same nonblank hash for distinct canonical payloads changes the returned
      entries' `semantic-payload-hash` values. The whole-ledger digest is independently recomputed over that exact
      collision-bearing returned body and therefore changes when the body changes. Kind-plus-payload grouping,
      occurrence/order coordinates, references, eligibility/reasons, upstream stored hashes, and facts remain unchanged.
- [x] An accepted Concept payload contains exactly the immutable `concept-created` semantic fields `uri`, `label`,
      `description`, `scope`, `broader`, `indicators`, `kind`, and `type`. It excludes IDs/provenance, minting revision,
      timestamps, and mutable `narrower`/`related` state.
- [x] After an accepted contribution is recorded, later public Concept updates that change mutable fields do not change
      that ledger entry's creation-time canonical payload, semantic hash, grouping, order, or whole-ledger digest.
- [x] The digest covers the exact canonical body `{run-id, version, eligible-groups, ineligible-occurrences}`, including
      every returned entry's `semantic-payload-hash`, and excludes only itself, timestamps, event IDs,
      projection/delivery order, and caller-supplied representations.
- [x] Projection rebuild, inline storage, and file-backed storage produce byte-equivalent ledger semantics.

## User stories covered

Stories 29–33 and 42, plus Story 8's execute-once grouping of value-equal Relationship evidence while every
provenance occurrence remains retained.

## Spec obligations covered

Exactly **4** IDs:

- `enum-comparable.ProducerInputKind`
- `value-equality.ProducerInputLedgerEntry`
- `entity-fields.ProducerInputLedgerEntry`
- `invariant.ProducerInputLedgerOrderAndGroupingAreCanonical`

## Handoff dependency

The public bridge was propagated against EV-9P3's inspected real projections, implemented through the four declared
production seams, and accepted by fresh `/inspect-orc`. P-9P2 is now the next cadence gate; EV-9P5 remains blocked
until that prototype is captured and independently inspected from this real ledger API.

## Accepted evidence

- The frozen public contract is SHA-256
  `2dc183b039939f8ac0963938cb2f158fffe4623e15429a0433ce93759aade21d` and passed twice at 183 assertions per run.
- The adjacent EV-9P1 through EV-9P4 public contracts passed 1,389 assertions; the full ORC-service brick passed.
- The Ontology brick still stops at the previously documented EV-9A structural-superset blocker; it is not presented
  as a green brick or an EV-9P4 regression.
- Allium remains at the accepted warning-bearing baseline: ontology 94 diagnostics (89 information, 5 warnings), all
  specs 168 diagnostics (135 information, 33 warnings), with zero errors and zero process findings.
- `/weed` and the independent obligation audit report `4 obligations, 4 covered, 0 uncovered`; no Allium file or
  protected test changed during implementation.

## Do NOT touch

- During propagation/implementation, do not edit `specs/*.allium`, weaken generated tests, rewrite upstream occurrence
  facts, or change EV-9A evaluation behavior.
- Do not append ledger facts or introduce a ledger projection merely to serve this composed query.
- Do not allow the semantic-hash capability to participate in canonical payload derivation, grouping, ordering,
  upstream hash validation, or event/projection state. Whole-ledger digest construction remains independent, but its
  exact canonical body includes the capability-produced `semantic-payload-hash` fields.
- Do not use timestamps, map/set iteration order, current graph scans, or endpoint matching as canonical order.

## Report back

Report exact counters, public readbacks, replay/rebuild/file-store parity, grouping adversaries, mocks/stubs/TODOs,
missteps, divergence classifications, and `4 obligations, M covered, K uncovered`.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

Project binding: use `/inspect-orc`; verify returned values plus projections; no commit/stage/deploy/cleanup.
