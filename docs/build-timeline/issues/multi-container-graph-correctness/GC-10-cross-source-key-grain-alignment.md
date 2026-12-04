# GC-10 — Cross-source key-grain + type-name alignment (connect the chain)

**Type:** investigation-first → AFK · **Blocked by:** GC-9 (✅) · **Blocks:** GC-5
**Parent PRD:** [`../../prd/multi-container-graph-correctness.md`](../../prd/multi-container-graph-correctness.md)

## Symptom (GC-5 reduced-cap acceptance, artifact-traced)

The bounded build COMPLETES (GC-9) — honest `:failed-cq`, 3128 concepts, honest measurement (1360 institutions, 790 occupations), institutions unified — but the program→field→occupation CHAIN does NOT read back. Concrete trace from `EB12-graph-b-central-evolver-artifact.edn`:

- `educationalprogram/157085/01 --belongs_to_field--> fieldofstudy/01` (a 2-DIGIT CIP family, type-name `fieldofstudy`, GC-1-canonicalized).
- the 500 `leads to`→occupation edges originate from `field-of-study/09.0407` (a 6-DIGIT CIP detail, type-name `field-of-study` WITH hyphens).
- `fieldofstudy/01` has NO outgoing edges → the chain dead-ends at the field.

## Two compounding root causes (confirm in the investigation)

1. **DEGRADE:** the `field-of-study/09.0407` form keeps hyphens — GC-1's `normalize-key-name` would strip them to `fieldofstudy`, so those concepts BYPASSED canonicalization (degraded — entity-type unknown or keying value unrecoverable for the crosswalk's field drafts). Confirm via the build's `:canonicalization`/`:degraded` report.
2. **KEY-GRAIN split:** IPEDS keyed fields at 2-DIGIT family (`fieldofstudy/01`), the crosswalk at 6-DIGIT detail (`field-of-study/09.0407`). Same key FIELD (CIP) but different VALUE PRECISION — the synthesis pins the key field name but NOT the grain, so two sources model the same entity at different grains and never connect. Occupations show the same: 160 SOC-keyed (crosswalk) vs 630 O*NET-element-keyed.

## Investigation mandate (confirm BEFORE the fix; root-cause, don't guess — Discipline 1/3)

On a SMALL fast 2-source slice (crosswalk + a CIP-bearing IPEDS table), with instrumentation, confirm:
- Are the crosswalk's field/occupation concepts DEGRADED (kept free-form URI)? Why (entity-type tag? keying-value recovery)? Quote the `:canonicalization`/`:degraded` evidence.
- Did the GC-6 synthesis pin a SINGLE canonical (type, key) for the field/program/occupation, or did the per-source models diverge on grain? Quote the discovered vocabulary.
- Is the chain-break the type-name split, the grain split, or both? Which fix unblocks it?

## Fix direction (to finalize from the investigation — likely a combination)

- **Degrade fix:** ensure cross-source shared entities (the crosswalk's fields/occupations) canonicalize (tag entity-type + recover the keying value) rather than degrade to a free-form URI.
- **Grain alignment:** the synthesis must pin the canonical GRAIN (the finest SHARED linking grain — 6-digit CIP for fields, SOC for occupations) so every source keys the shared entity at the SAME precision. Where a source genuinely models a coarser grain, connect family↔detail via a hierarchy (SKOS broader/narrower) so the chain can traverse — the explicit cross-grain rollup. (Design decision: pin-the-grain vs hierarchy-traversal — settle from the evidence; HITL if it's a real fork.)
- The connectivity-proof / chain detection may also need to tolerate the predicate variant ("leads to" vs "prepares_for") — a minor measurement hardening, NOT the core.

## Acceptance (finalized from the investigation)

- [ ] Root cause confirmed with evidence (degrade + grain).
- [ ] The shared entity (e.g. the CIP field) resolves to ONE canonical (type, key, grain) across sources → the program→field→occupation chain READS BACK on a small real slice (the GC-5 chain criterion passes).
- [ ] No false-green; domain-agnostic (the shared-linking-key is DISCOVERED from the profiles, not baked CIP/SOC); JVM hygiene; no brick regression.

_(Full acceptance + the 13 Core Disciplines verbatim go in the fix handoff, crafted from the investigation.)_
