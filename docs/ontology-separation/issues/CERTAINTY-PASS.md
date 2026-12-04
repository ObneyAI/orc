# The certainty pass: decided work, in build order

The user asked for certainty that nothing ORC does with the ontology is lost, that the library holds everything ORC and the builder need, and that nothing in ORC works around the library. The decisions are in DECISIONS.md ("Decided with the user …" and decisions 2 to 13). This is the order the work lands in. Independent slices run in parallel worktrees, sized to free memory; each is test-first and inspected before it merges, and benchmarks run on a quiet machine.

## Library slices
| Slice | What | Decision | Status |
|---|---|---|---|
| 43i | A batch concept read keeps a stable cache name | 1 | Done |
| 43j | A read checks the store once; the schema check asks by type; proven on in-memory, SQLite and Postgres | 4 | Done |
| 43k | Point reads use the ontology's one read model | 6 | Done |
| 43l | Read options: `:uris` across `:ontology-ids`; `get-concepts` `:order` and `:limit`; `get-relationships` `:concepts` | 9, 2 | Done |
| 43m | Search options: `:classes`; graph-signal options mirroring `expand`; `get-concepts` `:classes` | 2 | Done |
| 43n | A generic `score-texts` over any late-interaction model; the protocol documents the truncation report | 2 | Done |
| 43p | The bounded-read tests measure work (store calls, events read and applied), not wall time; the timing version failed about 1 run in 3 on an unchanged tree | quality | Done |
| 43q | `search` takes a floor and a window per signal (`:min-scores`, `:windows`); `score-texts` reports `:query-rows` | attribution | Done (O5b uses it) |
| 43o | Host-defined index kinds: an `Indexer` protocol and a public read of an index's entries; catch-up reads touched concepts in one read | 10 | Done |

## ORC slices
| Slice | What | Decision | Status |
|---|---|---|---|
| O1 | Cache capacity: orc-dev reserves a large, configurable LMDB map; test caches reserve a large map | 1 | Done |
| O2 | `get-description` reads only the target (one point read) | attribution | Done |
| O3 | A claim decision is written from its delta and ORC's fold, with caller-chosen derived ids on the live path and in cutover | 1 | Done |
| O4 | Attribution fixes on existing library reads: walk-down children, harvest's climb (`ancestors`), the legacy whole-tenant children read, family reads, the per-hit family re-read, explicit not-yet-described targets, description search through `search :rerank` where its fallback allows, the Python-bridge shims removed | attribution | Done |
| O5 | ORC uses the library additions: search `:classes` and graph options, generic `score-texts`, `:order`/`:limit`, `:concepts`, cross-graph `:uris` for the unqualified `:ontology/get-concept` | 2, 9 | Done except description search (decision 14) |
| O6 | Remove the exact-token shortcut; fix the E2E gate that relied on it | 5 | Done (its live gate waits on O10) |
| O7 | Remove the phrase-list failure classifier and its tests, with `estimate-severity` and `extract-triggers`, which read only its output | 7 | Done |
| O9 | Tests that read events by a renamed `:ontology/*` type (D10) read what production emits: 53 test files still name renamed events; the event reads among them (7 are live or real-LLM tests) find nothing on this branch. Found when `det-e2e-102` waited for `:ontology/behavioral-subtree-minted` | D10 | Done (four vacuous guards fixed) |
| O10 | A behaviour an agent mints is found by description search: on this branch `search-descriptions` for `:behavioral-subtree` returns nothing after a sandbox `mint-behavior!` (live, `det-e2e-102`); main finds it. Root cause: the live test context lacked the host's index (production unaffected); fixed, and the sandbox mint's bare context fixed | regression | Done |
| O8 | Ordering guarantees: the researcher's next iteration after its tree's enrichment; harvest after corroboration | 3 | Done |

## Consolidation and main's bugs
| Step | What | Decision | Status |
|---|---|---|---|
| C0 | Live check of main's four bugs on the redesign branch's head (tier 2a's scenario, detached worktree) | 12 | Done: bugs 1–3 present with exact causes (FINDINGS) |
| C1–C8 | Port the consolidation redesign from `feat/gepa-as-trees` (its latest head), slices S0–S7 of the port map | port | After O3 |
| C9 | Each bug that remains: diagnosis to the root cause, then a test-first fix; offered to main | 12 | After the port |
| C10 | A successful tree-class consolidation, proven live | 12 | Last before the gate |

## Close
- Parity re-run on the result (tiers 1, 2b, 2a), the enrichment race re-measured, the integrated gate once, then release slice 44.

## Consolidation port and main's bugs
| Slice | What | Status |
|---|---|---|
| S0 | Scripted provider | Done |
| S1 | Optimization origin, recorded at start and inherited; a run started without inputs records its options | Done |
| S2 | The learning gate; the new counter's crossings have their own identity | Done |
| S3 | Consolidator request mode; an invalid setting is a failure with no attempts; reflection workflows named by content | Done |
| S4 | Recorded values for chosen runs; origin-free windows; an unrepresentable chosen run is left out and recorded | Done |
| S5 | Tree tracking and tree summaries; `learning:Workflow` for existing tenants; description search unchanged | Done |
| S6 | The evidence fact share | Done |
| S7a | Docs, `orc-skills` and the live tests | Done |
| S7b | Live runs with a real model, including a successful tree-class consolidation | Done: tier 2a live, both consolidations complete; living-description live tests pass |
| Bug 1 / 1b | The resume race: successor starts leased; campaign reservations name any start | Done |
| Bugs 2, 3 | Lazy researcher iterations; vector-keyed usage in facts | Done |
| Bug 4 | Model-authored pattern fields in whole bodies | Done |
| Bug 5 | A model step cannot render a durable timestamp (found live) | Done |
| O3b | The write-cost test counts work | Done |
| Bug 6 | A windowed map-each item's start carried no lease; children inherit both origins (found by the whole-spec weed) | Done |
| Parity | Tier 1 replayed on the branch against main's recording | Done: every request identical; decided additions only |
| Gate | `poly test :all-bricks`, once, after the last fix | Running |

