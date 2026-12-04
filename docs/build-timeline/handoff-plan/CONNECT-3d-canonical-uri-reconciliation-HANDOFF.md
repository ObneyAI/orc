# HANDOFF — CONNECT-3d: reconcile association-edge URIs to the CANONICAL occupation nodes

> Fresh-context brief to resume after compaction. **Main focus first**; compressed session state at the bottom. Branch `feature/ontology-architecture`, commit-LOCAL only, NEVER push. `pgrep -f` JVM hygiene, one bounded build at a time, detached `nohup … &`. OPENROUTER_API_KEY = shell env var only.

## THE FOCUS (do this)
O*NET graph B is now connected and BFS-traversable, BUT the association edges attach to a **case/scheme-variant `Occupation/<SOC>`** node, while the rich **canonical `occupation/<SOC>`** profile (Title/Description/attributes, minted from Occupation Data) stays **edge-less**. Make the association edges attach to the canonical occupation nodes so a query from a canonical occupation reaches its skills/tasks.

### Root cause (proven — CONNECT-4 live build oid `d750bad2`, 923/923 SOC overlap)
Two code paths build the occupation URI and they don't agree:
- **Per-row transform** (Occupation Data) writes `:uri "occupation/<SOC>"` from the MODEL's own transform code; `bind-draft-types` snaps `:entity-type` to canonical but LEAVES `:uri` untouched → node stays `occupation/<SOC>` (lowercase).
- **Association fold** (`container_aggregate/associate-finalize`) builds the edge source-URI as `<:entity-type>/<SOC>` using the CANONICAL entity-type spelling → `Occupation/<SOC>` (capital).
`resolve-entity-type` (`vocabulary_binding.clj:177`) is already case-insensitive (via `normalize-name`) and IS applied to the association `:entity-type` at `extract_subbehavior.clj:580` — so this is NOT a case-sensitivity bug. It is a **GC-1 canonical-URI reconciliation gap**: the two paths mint the same entity under different URI SCHEMES/case (the exact class in memory `project_graph_fragmentation_root_cause`, and the mt7c variant-scheme-split).

### The fix direction (investigate first — NO band-aid)
Make the association fold's key-node URI use the **same canonical URI keying GC-1 uses for that entity** (its `:uri-keying-fields` → the same construction the per-row/canonical path uses), OR reconcile the association edge ENDPOINT URIs at landing so `source-uri`/`target-uri` resolve to the canonical `occupation/`/`skill/` node URIs. A raw case-lowercase hack is the WRONG fix — it papers over "two paths, two URI schemes." Reuse GC-1/GC-6 (`vocabulary_binding`, the canonical-URI construction), do not fork.

### Read first
- `components/ontology/src/ai/obney/orc/ontology/core/container_aggregate.clj` — `associate-finalize` (~207-266): builds `:concept-drafts` (element nodes) + `:relationship-drafts` (edges) from `<entity-type>/<key>` / `<element-entity-type>/<element>`. The URI construction to align with GC-1.
- `.../extract_subbehavior.clj` ~560-620 — the apply seam: `resolve-entity-type` (580) snaps the spec `:entity-type`; `bind-draft-types` (617) binds concept-drafts (NOT relationship-draft URIs). This is where the vocab is available to reconcile the edge endpoints.
- `.../vocabulary_binding.clj` — `resolve-entity-type` (177, normalized-exact), `bind-draft-types` (202), `canonical-types` (150). GC-1 identity = `normalize-name`.
- How the CANONICAL occupation `:uri` is actually built (per-row transform vs any GC-1 keying) — find where `occupation/<SOC>` is minted so the association matches it EXACTLY (scheme + SOC-value format).
- `development/src/connect4_forensics.clj` + `onet_overmint_forensics.clj` — the edge-scan / URI-scheme breakdown to reuse for the live check (UPDATE db/oid/tenant from the run's `event_tags`; NEVER trust the log-banner oid — a decoy oid was caught).

### TDD + acceptance
1. Unit (deterministic): given a canonical occupation URI scheme + an association spec, `associate-finalize` (or the apply reconcile) emits edges whose `source-uri` EQUALS the canonical `occupation/<SOC>` node URI (same scheme + case + SOC format) — not a `<:entity-type>/<SOC>` variant. Red first against today's `Occupation/<SOC>`.
2. Reuse `connectivity_acceptance/connectivity-verdict` (CONNECT-4, already durable): after the fix, `canonical-source-edges > 0` on the LOWERCASE `occupation/` nodes and `entity-stub-edges = 0`.
3. LIVE bounded O*NET (`{:only [:onet] :max-containers 10 :max-windows 5 :store :sqlite}`, -Xmx6g, detached; read edges AFTER landing — the CQ loop is slow, see below): occupation cross-sheet edge-participation on the CANONICAL `occupation/<SOC>` nodes > 0; BFS from a canonical occupation → its skills → a different canonical occupation. Verify the oid from tags.

### Do NOT
Case-lowercase hack; touch CONNECT-1/2/3a/3b/3c logic beyond the URI reconciliation; fork GC-1/GC-6; bake domain names.

## SECONDARY follow-up (separate, after 3d or standalone)
**The ~13× re-embed perf.** The embed step re-embeds the whole graph each CQ iteration (49,216 DJL calls for 3,852 concepts in one build; the CONNECT-4 build re-embedded 28k concepts and never terminated). This is why full-scale builds don't finish cleanly. Reduce/embed once + reuse (GC-12 incremental exists but the CQ loop still re-embeds). Needed before a practical full A2-vs-B build. Not a correctness bug.

## COMPRESSED SESSION STATE (context you can drop)
All committed local on `feature/ontology-architecture` (NOT pushed). Two initiatives delivered:

**STREAMING — "drop nothing, stream everywhere"** (`project_streaming_initiative`):
- `concept_stream` foundation: `reduce-concepts`/`reduce-relationships`/`reduce-concept-embeddings` — fold the registered read-model reducer over tag-scoped windowed `es/read` (byte-identical to `project`; NO Grain change). Consumers converted (embed, ref-integrity/build, dedup URIs-only bucket, CQ-retrieval streaming top-K). `max-list-size`/top-N → opt-in keep-everything (Slice 7, live-proven: occupation kept all 40 tasks). Proven at 50k concepts in bounded ~1.1 GB heap. Slices 0–7 committed; Slice 6 (per-row ingestion streaming) + Slice 8 (separate attribute facts) deferred.

**CONNECTIVITY** (`project_graph_b_disconnection_root_cause` — has the full chain):
- Root-cause chain (each corrected a wrong assumption via verification): the "49k over-mint" was a 3,852 misread of DJL embed-text calls; the disconnection traced to (a) CONNECT-1 `::name` JSON-round-trip key-mangling that silently dropped the MT-12 container ranking → alphabetical extraction (`8d025f16`), (b) CONNECT-2 the excel container-contract `:relations` op was nil so MC-6 could never derive cross-sheet edges (`98bffae3`), (c) attribute-vs-edge grain.
- CONNECT-3a `9d24d8d9` associative fold (shared element nodes + edges, BFS-proven). CONNECT-3b `a5787f35` the MODEL DISCOVERS associative modeling (domain-agnostic guidance; live: 60,071 edges, 6 junction sheets with its OWN predicates, deduped element nodes, ratings on edges). CONNECT-3c `f3373199` edges off `:entity-type` not the "entity" default (killed the `entity/<SOC>` stub). CONNECT-4 `3aa4c354` durable `connectivity-verdict` fn + tests + the live finding that surfaced THIS case-split.
- Design principle settled: SHARED ENTITIES (skills/tasks) → nodes+edges (BFS needs edges; nodes embeddable for the hybrid ColBERT/embedding retrieval); LITERALS (Title/Description/SOC) → attributes.
- Local issue files: `docs/build-timeline/issues/onet-connectivity/` (CONNECT-1..4). Forensic scripts: `development/src/{onet_overmint_forensics,connect4_forensics,connect3b_*}.clj`.

## DISCIPLINES (verbatim — do not skip)
- **NEVER assume. Chase every bug to its ROOT CAUSE.** No band-aids. Reproduce → minimize → fix the actual cause. RULE OUT THE HARNESS — verify the ontology-id from the SQLite `event_tags`, not the log banner (a false-oid read was caught twice; a decoy alignment-only oid exists per build).
- **TDD: red → green → refactor, one test at a time.** Vertical tracer bullets. Test behavior through public interfaces.
- **Injected-capability seam pattern** for effects.
- **Durable tests AND live QA.** The `connectivity-verdict` guards every run; the bounded live build is the QA.
- **Test the builder, don't feed it the answer** — the model must DISCOVER modeling; never hardcode "Skills→edges" or a URI scheme.
- **Dispatch to fresh agents, then INDEPENDENTLY + ADVERSARIALLY verify** (`/inspect-orc`) — re-run the proof, re-read the edges from the store, try to break the claim.
- **Report faithfully** — incl. your own missteps, LLM hit-rate, and anything unverified. Commit-LOCAL only, never push. `clj -M:poly test brick:ontology` is the gate (`:dev:test` bypasses the brick-boundary check — run poly too).
