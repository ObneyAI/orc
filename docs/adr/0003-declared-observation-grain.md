# ADR 0003 — Observation identity is a declared grain-tuple, not an emergent URI shape

**Status:** Accepted
**Context doc:** [`../build-timeline/grill-sessions/scale-regroup-grill.md`](../build-timeline/grill-sessions/scale-regroup-grill.md)

## Context

Statistical sources land reified Observation nodes (ADR-0001 territory; the
reify-iff-multi-dimension doctrine). But nothing chose the observation's
identifying dimensions: the tuple fell out of whichever URI shape the
extraction author happened to mint. On one run the same earnings source
landed 3,420 observations (4-dimension tuple); on another, 109,965
(6-7-dimension row grain) — a 32× graph explosion followed by 1.14M wrong
merges, from the same data. Both runs were "doctrinally" observation-grain;
neither grain was ever a decision anyone made.

## Decision

The observation grain is a **first-class declared contract in the
model-spec**: the Model declares the observation entity-type and its
grain-tuple (the qualifier dimensions that identify one observation), chosen
deliberately to serve the derived competency questions. Everything downstream
keys off the declaration: canonical URIs are minted FROM the declared
grain-tuple; the deterministic layer VALIDATES landed cardinality against
distinct declared tuples (gate + re-ask on violation — never spec mutation,
per the recorded enforcement-overreach cautionary tale); dimensions left out
of the tuple are carried as qualifier attributes. The dedup cascade treats a
shared keying scheme with differing values as distinct-by-definition (the
identity KEEP-guard).

## Alternatives considered

- **Deterministic heuristic picks the grain** — rejected: violates the
  locked decision-locus doctrine (the Model owns grain; the deterministic
  layer measures and validates) and repeats the GC-16 overreach failure.
- **Emergent grain (status quo)** — rejected by the incident: identity that
  depends on run-to-run authoring variance is not identity.
- **Coarsest-possible grain always** — rejected: the derived competency
  questions sometimes need finer tuples; grain is a modeling decision
  against the questions, not a fixed rule.

## Consequences

Expected observation volume becomes legible BEFORE landing (the product of
declared dimensions bounds it), which is what makes the landing gate
enforceable. Changing a source's declared grain later changes its
observation URIs — a re-land under the idempotent-landing rules, not an
in-place mutation.
