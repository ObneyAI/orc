# PRD — Multi-Container Graph Correctness (canonical URIs, bounded relating, scale)

**Status:** ready-for-agent · **Parent of:** the GC-slice issues under
`docs/build-timeline/issues/multi-container-graph-correctness/` · **Capstone of:**
the multi-container-ingestion sprint (MC-0…MC-6 committed; MC-7 acceptance build
proved the architecture works end-to-end but exposed the issues below).

## Problem Statement

We can now build an ontology from a heterogeneous multi-source, multi-container
corpus (the BRYC 5: IPEDS SQLite multi-table, the CIP↔SOC crosswalk CSV, O*NET's
multi-sheet Excel directory, LA-OEWS wages, PSEO). The MC-7 acceptance build ran
the full pipeline end-to-end (4,511 concepts, 1,378 cross-source links, 0 dangling,
honest `:failed-cq` terminal). But the resulting graph B is **not yet correct** —
it is **fragmented into disconnected parallel subgraphs**, so the end-to-end
question we actually care about ("which occupations does this program prepare you
for, at which institutions, with what earnings?") cannot be answered, even though
every needed entity exists in the graph.

Empirically, the SAME real-world entity is minted under MULTIPLE URI conventions by
different per-container AUTHOR steps:

| entity | convention A | convention B |
|---|---|---|
| program | `degree_program:22:52.03:03` (689) | `program/01.0901` (334) |
| field | `field_of_study:…` (282) | `field/…` (37) |
| institution | `higher_education_institution:…` (1) | `institution/<unitid>` (1456) + `inst/…` (501) |
| occupation | — | `occupation/<soc>` (581) + `occupation-element/…` (630) |

This produces two subgraphs that should be one: **A** (`degree_program:` →
`field_of_study:` → `higher_education_institution:`) has programs+fields+
institutions but NO occupations; **B** (`program/` → `field/` → `inst/` →
`occupation/`) has the FULL program→field→occupation→institution chain, INCLUDING
the crosswalk's 500 `program/<cip> --prepares_for--> occupation/<soc>` CIP→SOC
edges. They don't connect because the same CIP program is minted with different
URIs in different containers, so reconcile cannot merge them. The same single cause
also produced: the "NO COMPLETE CHAIN" connectivity result, the mis-measured stats
(a `:`-only `uri-kind` classifier bucketed every `/`-URI as `:other`), and the
`:failed-cq` terminal. The multi-container traversal AMPLIFIED it (one AUTHOR per
source became N AUTHORs per source → N divergent conventions).

Two further issues block a COMPREHENSIVE (uncapped) build: the within-source
relating emits O(A×B) edges per shared key (unbounded → OOM at 9 GB on build #1),
and the dev driver uses an in-memory event store (build #2 only completed with a
20 GB heap + aggressive caps).

## Solution

Make ONE comprehensive build produce a **single connected, correct** graph B —
correct the FIRST time, no iterative patching:

1. **Canonical URIs.** The same real-world entity gets the SAME canonical URI
   regardless of which container/source extracted it — derived DETERMINISTICALLY
   from the model-spec's entity-type + `uri-keying-fields` in ONE standard format,
   NOT the AUTHOR LLM's free choice. Then the crosswalk's program ≡ IPEDS's program,
   occupations and institutions unify across containers, reconcile merges
   duplicates, and the program→field→occupation→institution→earnings chain forms.
2. **Bounded within-source relating.** Cap/canonicalize MC-6 edge emission so a
   high-cardinality many-rows-per-key join can't explode.
3. **Scale.** A persistent (LMDB) event store + adequate heap for an uncapped build.
4. **Honest measurement.** Convention-agnostic graph stats + a graph-health check
   that flags "multiple URI conventions for one entity type" as a fragmentation
   smell (so this class of bug can never again read as a false success).

The acceptance is a single comprehensive build that reaches a terminal CQ verdict
with the program→field→occupation chain reading back and ONE connected graph —
graph B, ready for the A2-vs-B head-to-head.

## Root-cause refinement (post-GC-1 research — the deeper cause)

After GC-1 landed (canonical URI FORMAT) and GC-3 made the measurement honest, a
focused codebase + artifact investigation found that **GC-1 is the necessary floor
but NOT sufficient** to defragment the real BRYC graph. Evidence and mechanism:

- **Model-specs are PER-SOURCE with no shared vocabulary.** `run-central-evolver!`
  runs `survey → model → extract` once per source; each source's Model is an
  independent `:llm` node that names its `:type`s freely from its own profile
  (no controlled vocabulary forces agreement across sources).
- **Identity is keyed by `:uri` exactly; nothing in the live path merges
  same-entity-different-URI nodes.** The concept read-model collapses only on
  identical `:uri`; EB5 reconcile records non-destructive equivalence edges (label
  cascade, LLM budget default 0), never rewriting URIs. The destructive
  entity-resolver/canonical-rewrite path exists only in the OLD evolutionary
  builder, not the central evolver.
- **The MC-7 fragmentation is type-name + key-grain divergence, not just
  separator.** The real artifact shows 37 field pairs with IDENTICAL labels but
  different URIs (`field_of_study:47` vs `field/47`), plus `degree_program` vs
  `program`, `higher_education_institution` vs `inst`/`institution` — different
  sources, different type names, different key grains (2- vs 4- vs 6-digit CIP,
  `STATE:CIP:LEVEL` compounds), **zero bridging edges** between the two subgraphs.

Because GC-1 canonicalizes FROM the per-source `:type`, two sources naming the same
entity `field_of_study` vs `field` still mint `fieldofstudy/47` vs `field/47` — two
nodes. **The fix must make identity correct BEFORE the URI is minted, at source.**

### The chosen approach (decided): prevent via a shared discovered vocabulary

Make identity correct by construction, not repaired after the fact:

- **GC-6 (the new keystone) — shared discovered entity-type + identifying-key
  vocabulary.** A new cross-source synthesis step (mirroring the existing
  all-profiles `derive-CQs` aggregation) takes ALL source profiles and DISCOVERS
  one canonical vocabulary `[{:type … :uri-keying-fields … :aliases […]
  :description …}]` (discovered, domain-agnostic, self-contained descriptions — not
  baked). Each per-source Model is then constrained to MAP its entities onto the
  canonical type + key when they match (mint a new type only when genuinely novel).
  So the same real entity gets the same `(type, keys)` across sources → GC-1 mints
  ONE URI → reconcile merges → connected. GC-1 remains the URI-format floor beneath
  GC-6.
- **Scope boundary (honest):** GC-6 covers type-name + SAME-grain key alignment.
  Cross-GRAIN rollup (a source with only 2-digit family data vs another with
  6-digit detail; `STATE:CIP:LEVEL` compounds) is a deeper hierarchy concern —
  an EXPLICIT follow-up, not silently half-solved inside GC-6.

## User Stories

1. As a builder operator, I want the same real-world entity to get one canonical URI across every container and source, so that reconcile merges duplicates and the graph is connected, not fragmented.
2. As a builder operator, I want the canonical URI derived deterministically from the model-spec's entity-type + keying-fields, so that it does not depend on an LLM's free choice and is stable run-to-run.
3. As an ontology consumer, I want the crosswalk's `program/<cip>` to be the SAME node as IPEDS's program for that CIP, so that the CIP→SOC bridge connects programs to occupations.
4. As an ontology consumer, I want a program→field→occupation→institution→earnings multi-hop path to read back from the graph, so that the recommendation questions can actually be answered.
5. As a builder operator, I want occupations (from the crosswalk + O*NET) and institutions (from IPEDS) to live in the SAME connected graph as the programs, so that there is one graph, not parallel subgraphs.
6. As a builder operator, I want a graph-health check that flags multiple URI conventions for one entity type, so that a fragmented graph fails loudly instead of reading as success.
7. As a builder operator, I want the graph-structure stats (concepts-by-kind, cross-source links, connectivity roles) to be URI-convention-agnostic, so that I never again misread a slash-scheme entity as `:other`/absent.
8. As a builder operator, I want within-source relating to emit a bounded number of edges per shared key, so that a high-cardinality many-rows-per-key join cannot OOM the build.
9. As a builder operator, I want within-source edges emitted at the canonical-entity level (deduped before pairing), so that the edge count reflects distinct entities, not raw rows.
10. As a builder operator, I want a comprehensive (uncapped, or high-cap) build to complete on a persistent event store with adequate memory, so that graph B reflects real coverage, not a tiny sample.
11. As a builder operator, I want reconcile to actually merge the now-canonical duplicate entities across containers/sources, so that institution/program/occupation counts reflect distinct real-world entities.
12. As a reviewer (HITL), I want one final comprehensive acceptance build whose captured graph + CQ verdict I can sign off, so that graph B is trustworthy as the new-side artifact for the A2-vs-B head-to-head.
13. As a builder maintainer, I want the canonical-URI behavior covered by a durable test (two containers extracting the same entity → identical URI → reconcile merges them), so that a future change can't silently re-fragment the graph.
14. As a builder maintainer, I want the canonical URI scheme to be DOMAIN-AGNOSTIC (derived from the model-spec, no baked CIP/SOC/IPEDS), so that it works for any corpus.

## Implementation Decisions

- **Canonical URI minting (the keystone).** Stop trusting the AUTHOR `:llm` node's
  free-form `:uri`. Derive each draft's URI deterministically from the model-spec's
  entity-type + its `uri-keying-fields` value(s) in ONE canonical format
  (e.g. `<canonical-entity-type>/<normalized-key>`), applied as a deterministic
  step over the AUTHOR's drafts. **Design decision to confirm in the grill:**
  deterministic POST-AUTHOR canonicalization (re-key every draft's URI from
  entity-type + keying-fields) is preferred over merely constraining the AUTHOR
  prompt — the post-step is reliable and convention-free; the prompt remains a
  soft hint. The canonical-entity-type comes from the model-spec (EB3), not baked.
  This is where the `degree_program:`/`program/` split is collapsed to one URI.
- **Re-orchestrate, not rewrite.** The fix lives at the Extract draft seam (the
  per-row transform output / the orchestrator's accumulation), reusing the EB3
  model-spec, the MC-5 orchestrator, and EB5 reconcile (which already merges by
  canonical URI — it just never received canonical URIs). No fork.
- **Bounded MC-6 relating.** Emit cross-container edges at the canonical-entity
  level: dedupe each side to one entity per key value before pairing (so the
  product is bounded by DISTINCT key values, not rows), or cap pairs-per-value with
  an honest report of any truncation. Tie into the canonical-URI work (once URIs
  are canonical, two rows for the same key value ARE the same entity → they
  pre-merge → the explosion collapses naturally).
- **Persistent event store at scale.** The acceptance/comprehensive build uses a
  persistent SQLite-v3 EVENT store (the project ships `grain-event-store-sqlite-v3`;
  `es/start {:conn {:type :sqlite …}}`) instead of the dev driver's in-memory store,
  with adequate heap. (LMDB is the KV *cache*, already in use; the events go to
  SQLite.) NOTE: the persistent store fixes the MEMORY ceiling but not the O(n²)
  reconcile compute behind the observed ~125k-draft explosion — that is root-caused
  in GC-4 and bounded via caps / a follow-up, not silently papered over.
- **Convention-agnostic measurement + graph-health.** `uri-kind` and the
  connectivity role-detector classify by the scheme before `:` OR `/`. A
  graph-health metric flags "≥2 URI conventions map to the same logical entity
  type" as a fragmentation smell (a build that fragments must surface it, never
  read as green).

## Testing Decisions

- **Test external behavior at the highest seam, not implementation.** Prior art:
  the MC-1…MC-6 tests (subbehavior `:reads`/`:writes` contract; reconcile
  read-back from the projection — Discipline 7; real-fixture skip-if-absent;
  red→green by reverting the change).
- **Canonical URI (the keystone) — two seams:**
  - *Draft seam:* two containers (or two sources) extracting the SAME real-world
    entity (same entity-type + keying-field value) produce the IDENTICAL canonical
    URI. Domain-agnostic: a synthetic 2-container source with an arbitrary
    entity-type + key proves it with NO baked field names.
  - *Integration seam (read-back, #7):* after Extract → reconcile, the two
    same-key drafts MERGE to one concept (count reflects distinct entities), and a
    cross-container/cross-source edge that previously fell in a different subgraph
    now connects (a program→occupation path reads back on a small real slice:
    crosswalk + the matching IPEDS program container).
- **MC-6 bound:** a synthetic many-rows-per-key source yields a BOUNDED edge count
  (≈ distinct key values, not rows²); a live scale regression guards it.
- **Measurement:** mixed `:`/`/` URIs classify into the right kinds; graph-health
  FLAGS a deliberately-fragmented graph (two conventions for one entity type).
- **Acceptance (HITL):** one comprehensive build on the persistent store reaches a
  terminal CQ verdict; the program→field→occupation chain reads back; ONE connected
  graph (no parallel subgraphs); captured for sign-off.
- **No mocks for "done"; real Grain + real LLM + real source files; no false green**
  (a fragmented graph, an unmerged duplicate, or an unbounded edge set is a FAIL).

## Out of Scope

- The A2-vs-B head-to-head comparison itself (this PRD produces the corrected
  graph B that the comparison consumes; the comparison is the already-locked
  EB12 / BRYC-COMPARISON-RUN-DESIGN work).
- Re-architecting reconcile (it already merges by canonical URI — it just needs to
  receive canonical URIs).
- Comprehensive whole-corpus coverage tuning beyond what proves correctness +
  connectivity (a connected graph at reasonable coverage is the bar; maximal
  coverage is a follow-on).
- The pre-existing s20 orientation-card cache failure (tracked separately).

## Further Notes

- The MC-7 acceptance build already proved the architecture is sound and FAR more
  complete than the first (mis-measured) read suggested: occupations (581 +
  630 elements), institutions (1456), and the crosswalk CIP→SOC bridge (500
  `prepares_for` edges) ALL exist — they are just fragmented across URI
  conventions. This PRD is about CONNECTING what's already there, not building more.
- The 13 Core Disciplines from the multi-container sprint are binding and must be
  embedded verbatim in each issue. Canonical URI scheme is derived from the
  model-spec — domain/format-agnostic, no baked CIP/SOC/IPEDS.
- Related filed issues: `mc6-cross-container-edges-unbounded.md`,
  `mapeach-delegate-leaf-loses-writes.md`, `s20-orientation-card-cache-failure.md`.
