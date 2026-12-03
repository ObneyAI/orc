# Findings during the separation

This file records current behaviour observed while working the slices. The frozen oracle and goldens capture each behaviour, so behaviour preservation applies unless a decision says otherwise.

## From slice 21 (learning oracle)

1. **A wholesale write over a claim-backed target replaces its Living Description until the next claim decision.** Scenario G, tree class `t1`: a wholesale body becomes current at version 9, and the next claim delta re-assembles the description from claims at version 10. Wholesale tree-class writes come from seeding. Re-seeding an existing tenant would therefore temporarily replace learned descriptions.
   - **Preserved exactly as today.** The invariant `LivingDescriptionIsDerived` was reworded to describe this behaviour. It is not a design change.
2. **The first claim on a target that only has a wholesale body discards the body's content.** Scenario G, `fp-mixed`.
   - The consolidator avoids this by backfilling first. A direct claim-delta write does not.
   - This is consistent with the derived view, and preserved.
3. **Legacy backfill loses evidence strength.** Scenario B: strengths and weaknesses with a confidence and an evidence count of 6 and 4 become candidate claims at the initial support of 2, with no evidence basis. Preserved: changing it is a learning change.
4. **Episode lists grow and repeat.**
   - Each consolidation attaches the whole evidence window to every delta.
   - A single contradict appends every window episode but lowers support by only 1.
   - Repeated supports re-file earlier episodes.

   Preserved. This bears on graph node size (G5, E18).
5. **A completion record with no tree fingerprint produces no enrichment.** This is documented behaviour, and preserved.

**Not captured by slice 21:**
- The embedding path of a domain-family birth description. Loading the embedding model is out of scope; embeddings move to the library's derived index under D11.
- The real occurrence-recording command. Its verdict event was appended in the shape the handler produces.
- The full seed corpus. A representative subset was captured.

## From slice 21b (behaviour goldens)

1. **Family exclusion in description search depends on row order.** The exclusion answer is cached per target, and only tree-class rows count as family candidates. If a family's tree-fingerprint row precedes its tree-class row, the family is not excluded. The golden's fixture constructs that order; whether production indexes produce it is unverified.
   - Preserved, and pinned by the golden.
   - Flagged as a code-bug candidate against the "families are never a ranking candidate" obligation, as a follow-up after the separation.
2. **Walk-down sends a different reranker call from top-level classification:** no existing domain labels, and the intent text reused as the query. Preserved; likely intentional.
3. **Mint identities differ by kind.** A plain behaviour mint takes a random identity. A domain-family mint takes a deterministic name-derived identity. Preserved.

## From slice 34 (A1, tree profiles, static vocabulary initialisation)

1. **The orc-service input-identity contract test fails on the port itself.** It fails 6 assertions, `[:strict Empty label branch]` at `input_identity_contract_test.clj:93`, with the same output on the untouched port and on the arc branch. It is unrelated to the ontology.
   - `poly test brick:orc-service` stops at this namespace, so the brick never runs to completion.
   - The final integrated gate must treat it as a known port failure, or it must be fixed upstream first.
2. **The in-memory static vocabulary is live and stays.** The evaluation classifier, neighbourhood expansion, hybrid search and the concept-graph fallbacks read it. Only the command that wrote it into the store is gone.
3. **`detect-embedding-fields` keeps the field-analyzer workflow.** Its model-driven mode runs that workflow, and the feature-branch builder calls both modes.
4. **Export no longer contains tree profiles or node experiences.** Both came only from the deleted tree-profile and node-pattern commands.
5. **orc-sessions breaks when its pin moves.** It has an end-to-end test that sends the deleted tree-weakness command, and it uses `build-ontology-context` and `format-context-for-llm`. Slice 39 handles this.
6. **The ontology-service `deps.edn` may still carry dependencies only A1 used,** such as SQLite and CSV. Slice 36 reviews them.

## From slice 20 + 34 merge

1. **A lint gap in my slice 21 inspection.** The oracle capture files carried 60 comment-policy violations. My slice 21 inspection did not run the repository lint, and slice 34 found the violations.
   - Fixed by moving the comments into scenario docstrings. The scenario code, coverage sets and fixtures are unchanged, verified by a code diff and a per-scenario coverage comparison.
   - Every later inspection runs `sh scripts/lint.sh` on the merged tree.

## From slice 35 (retire the author-written `:context`)

1. **An authored `:context` is now dropped silently.** The DSL validates unknown keys only when `:fallback-models` is present, so `:context` now behaves like any other unknown key. This DSL leniency predates the arc and is preserved.
   - Candidate follow-up: have the DSL reject unknown node keys by name, matching the library's unsupported-field rule.
2. **Persisted `:sheet/node-context-set` events are ignored on replay,** as D5 decided. The `:sheet/set-node-context` command is gone; no sender exists in ORC, orc-sessions, sormo, agent-console or orc-skills.
3. **A static classification can be authored only through the durable carried-context seam:** the pre-classification event's `:classification-context`, with `:auto-classify? true`. `rr22_pattern_adoption_live_test` moved to that seam with its assertions unchanged.
4. **The R-Inject goldens replay through a key-rename adapter.** The fixtures record the payload under `:context`; the adapter moves it to `:orc.runtime/classification`. The outputs are byte-identical.
5. **Development scripts that relied on authored `:context` are now no-ops.** `development/src/c1_live_verify.clj` and `c1_pipeline_probe.clj` are in this group; slice 36 reviews them.

## Arc gate after slices 20, 34 and 35

- All 375 test namespaces of ontology-service, orc-service and evaluation-service load.
- The focused set passes: 1028 assertions, 0 failures.
- The oracle and both goldens are unchanged, and the repository lint passes.
- **The pre-existing failure set is identical to the untouched port:** 8 namespaces, 1394 passes and the same 25 failures at the same lines. They are input identity, delegate surface, lifecycle e2e, researcher effect claim, RLM DSL retry defaults, checkpointed researcher provider failures, model fallback and decision input guide. None involves the ontology.

## From lib slice 03 (caller-chosen identifiers; unsupported fields)

1. **My brief introduced a defect, and the probe caught it.** The handoff suggested reusing a chosen identifier as the retry key. The first implementation did that. A delete followed by a re-create then returned success for a concept that did not exist, and an unrelated request identifier collided with a concept identifier.
   - The spec now separates entity identity from request identity, and the replacement is a creation fingerprint.
2. **A false green in my first test.** The update case passed before any implementation existed. The changes schema rejects a change set with no mutable field, so the test never proved that unknown fields were rejected. The strengthened test mixes a real change with the unknown field and requires the message to name it.
3. **My brief covered only five operations.** Delete, rename, merge, predicate registration and vocabulary preparation still ignored unknown fields. Round 3 adds them.
4. **Concepts created by an import record no creation fingerprint.** So a later `create-concept!` with the same identifier and definition is a conflict, not a replay. This is consistent with the spec.
5. **Read-model versions are fixed at 1 by lint, while the state projection gains keys.** This is safe today, because projection caches are keyed by a random per-process store key. Once slice L4 makes the store identifier stable, a cache persisted before an upgrade would lack the retired identifiers. L4 must settle read-model versioning, and the lint rule with it.
6. **Two entries with the same URI in one import are not specially handled.** This predates the arc and is preserved.

## From lib slice 04 (relationship identifiers, metadata update, retraction)

1. **Imports created duplicate stored edges for symmetric and inverse relationships.** This predates the arc. Importing `b→a` after `a→b` on a symmetric predicate stored a second edge. Reads hid it, because views dedupe, but export emitted both. `create-relationship!` already rejected the same duplicate.
   - Once retraction existed, the duplicate became a silent failure: retracting the visible ID left the relationship visible under the other ID.
   - Imports now resolve an entry through symmetric and inverse views to the existing relationship. This is the same view identity merge uses for collisions.
   - The one observable change is that export no longer contains the duplicate statement.
2. **A cross-ontology relationship could not be addressed from its target ontology,** although that ontology's reads showed its ID. Identifiers are now unique in every connected ontology, and either one can address the relationship.
3. **Legacy lifecycle events lose relationship-ID continuity.** An edge redirected by a rename or merge recorded before identifiers existed gets an ID derived from its new key, and its old derived ID is retired. Edges redirected by new code keep their IDs.
   - Only stores written by lib main's lifecycle operations before this change are affected. Rebuilding from sources is acceptable.
4. **A re-import still replaces `:created-at` and drops metadata the entry does not repeat.** This predates the arc and is preserved; slice 07's `:on-existing` options govern it.
5. **`merge-keeps-the-identifier-of-a-redirected-relationship` was green before implementation.** Merge already moved the whole stored edge, so the test guards existing behaviour; it is not red-to-green proof.
6. **My spec edit briefly merged an existing invariant into the new one.** The obligation diff showed `ExplicitConceptLifecycle` as obsolete, and I restored it before committing.

## From slice 36 (dead groups)

1. **Removing ontology-service's `sqlite-jdbc` line would silently downgrade the dev and test driver** from 3.47.0.0 to the 3.46.1.3 that Grain brings. The line stays to preserve behaviour. Its proper home is the brick or project that uses SQLite; moving it is a clean-up for the release slice.
2. **Only one capability key was dead,** `:format-context-for-llm`; the issue expected two. `:search-descriptions` is live through `classify-behaviors`.
3. **`apply-temporal-scoring` has no callers but uses lib internals.** Slice 23 removes it with the other private-require users.
4. **The `ontology-id-scoping` test issues the `get-concepts` and `get-concept` queries by name,** so they stay. Five queries with no issuer are gone.
5. **The subagent's own mis-step:** a grep filter hid an unqualified call, so it deleted `search-descriptions` and then restored it when the load check failed. The load check is a gate for exactly this reason.
6. **The docs still link the deleted MCP doc and describe deleted commands:** `docs/README.md` and the ontology-service README. The docs slice handles them.
7. **Arc gate after the merge:**
   - all 375 test namespaces load; the focused set passes (1307 assertions)
   - the pre-existing failures match the port exactly (25)
   - `orc-dev` loads, lint passes, and `poly check` passes
   - the two `poly check` 207 warnings (file stores, `colbert-service`) predate the arc

## From lib slice 04, round 2

1. **My probe misread export.** `export-snapshot` returns logical views, so one symmetric or inverse relationship exports as two records. I read "2 in export" as two stored edges, and my first count assertion encoded that misreading. The subagent caught it, and the assertion now counts distinct identifiers.
   - The defect itself was real: retracting the visible identifier left the relationship visible under another identifier. The retraction assertions are what discriminate it.
2. **Mutation tests:** dropping retirement on retract, or on delete and merge, and ignoring views on import are each caught. Dropping the existing-identifier fallback on re-import is an equivalent mutant, because the in-import match yields the same identifier.

## Prototype P-A

Recorded in `prototypes/P-A-merged-guard.md`. One Grain compare-and-set expresses a merged lib and host guard with identical behaviour on the in-memory and SQLite stores. Revisions per append are derivable from Grain's `:grain/tx` markers. The worst-case read cost was 74 ms on SQLite for 5,000 later events.

## From lib slice 05 (prepare and merge-guards)

1. **My spec and test demanded a nil read position for an empty-history guard, and Grain rejects nil.** Grain's compare-and-set needs a real event id for `:after`, and it forbids `:as-of` together with `:after`. An empty-history guard therefore omits `:after` and covers all history, as does any merge containing it. The spec, test, DECISIONS and P-A record are corrected.
2. **Mutation testing found four gaps in my tests:** types intersected, a guard's own read position ignored, `:as-of` ignored, and the minimum read position taken over only the guards that have one. That last mutant allowed a concurrent duplicate creation. A test now kills each.
3. **The subagent did not follow one-test-at-a-time** and said so. I ran the mutation checks myself.

## From lib slice 06 (footprint guard; one revision per append)

1. **The first revision mechanism read every append marker in the tenant.**
   - Measured with 20,000 unrelated appends on SQLite: a cold revision read went from 2 to 199 ms and a first write from 4 to 134 ms, about 10 ms per thousand tenant appends.
   - The spec now bounds revision derivation by the ontology's own appends, with a test that consumes fewer than 50 events against 300 unrelated appends.
   - Round 2 finds each append's marker with one indexed lookup per ontology append. Cold reads are back to 3 ms, and first writes to 5 ms.
2. **A retry now reads the ontology's append history to report its original revision.** `ScopedIncrementalReads` was reworded: a committed retry reads its request stream and the ontology's own append history, without rebuilding the graph.
3. **Existing lib tests encoded per-event revisions and whole-ontology conflicts,** both of which D8 changes. That is 39 assertions across replay, racing-import, vocabulary-revision, my own slice 05 staleness tests, and retry read isolation.
   - The subagent's edits were blocked by the permission classifier. The proposed changes are reviewed and wait for the user's approval.
   - My slice 05 tests made a batch stale with an unrelated concept write, which D8 deliberately stops blocking. I should have foreseen that when writing them.
4. **Mutation testing:**
   - caught: dropping the hierarchy footprint, endpoint reads, the schema and policy conflict, identifier claims, and counting revisions per event
   - survived at first: dropping the structural footprint, which would let a delete commit beside a fresh link and leave a relationship to a deleted concept; a new test kills it
5. **The marker-cut workaround from round 1 was removed.** Per-event marker lookups after the event is read cannot miss a marker, because an append and its marker commit together on both stores.
6. **Merged into the lib branch** after the user approved the test edits.
   - Suite: 198 tests, 0 failures. Ledger and lint pass. A cold revision read takes 2 ms after 20,000 unrelated appends.
   - All five mutants are now killed, including the hierarchy footprint by the subagent's visited-ancestor test, and the structural footprint by the new structural test.
   - The race test kills a marker-ordering mutant.
   - The one survivor, keeping events whose marker isn't found, is an equivalent mutant. Grain assigns event IDs inside the serialised write on all three stores (in-memory, SQLite and Postgres). The as-of bound is always a revision's marker ID, so the branch is unreachable.
7. **Read-model caches key on query and version, not on the reducer.** Slice 06 changed its reducers together with its query shapes, so hosts' persistent caches were not reused stale.
   - A reducer change with unchanged queries needs a `:version` bump. Slice 07's brief requires one.

## From slice 22 (D10 namespace move)

1. **Processors keep their names, with evidence.**
   - In Grain at the pin, a todo-processor's checkpoint is keyed by a v5 UUID of its name (`todo_processor_v2/core.clj` lines 37–53). Catch-up reads the processor's topics after that checkpoint (lines 241–273).
   - A rename would therefore start with no checkpoint and replay every consolidation, harvest and enrichment from the start of history.
   - The checkpoint is a single event-id watermark, so widening topics to both name generations is safe.
2. **The alias table lives in orc-service, not ontology-service.** ontology-service depends on orc-service and not the reverse, and orc-service needs the table, for example for its classification reads.
3. **The goldens harness read two event types by legacy name only:** tree-description updates and behavioural-subtree mints. With writers on the new names, it found nothing and 3 goldens failed.
   - I widened just those two reads to cover both name generations, as slice 35 did with the `:context` adapter. Fixtures and assertions are unchanged.
4. **The subagent bulk-rewrote 44 test files and checked them only by re-running.** A mechanical diff check shows 456 of 457 changed lines are pure table renames. The remaining line widens a read to both names.
5. **Outside readers break silently.** orc-sessions scripts read seven learning events by legacy name only, and read the renamed `:ontology/recent-consolidations` read model. Slice 39 now owns that migration.
6. **ORC's `development/` scripts still use legacy names.** They are outside the lint scope; the docs and dev slice reviews them.
7. **Unmapped `:ontology/*` keywords remain:** `:ontology/refused` (a command-result key) and `:ontology/evidence-verifier`. Neither is an event, command or read model; they are recorded for the lib-namespace audit.

## While preparing lib slice 07 (import options)

1. **D3 wrongly called import redirects "existing".** A probe of today's lib shows that re-importing a renamed or merged URI creates a duplicate concept at the old URI. The redirect mappings only follow earlier import-resolution mappings.
   - D3's outcome, landing on the surviving concept, is what was decided, so slice 07 introduces it as a behaviour change. A live concept holding the URI again wins over the redirect.
   - DECISIONS is corrected.
2. **Today's default import replaces human edits (H1)** and the result carries no conflict report. `:on-existing :replace` stays the default and gains the report.
3. **Today's re-import quirks stay under the default.**
   - A relationship entry without metadata removes the stored metadata and resets the relationship's `created-at`.
   - A lib-defaulted entity type overwrites a stored one.
   - The report now shows both: a field's incoming value is the value replacing would store.
4. **The spec gained edge cases before dispatch:**
   - redirects follow identities, never URI chains
   - a URI whose survivor was deleted counts as deleted
   - redirects and skips reach parent links and relationships
   - a failed import carries its conflicts
   - a deletion in the same batch has no event to name
   - Three red tests and one sentence each, committed before the handoff.

## From lib slice 07 (import options, conflict report, redirects)

1. **Merged into the lib branch after two rounds.**
   - Suite: 223 tests, 0 failures. Ledger and lint pass.
   - A probe of realistic re-imports showed each option behaves as specified, with no bookkeeping fields in the report. A retry returns the same report, and changed options are rejected as a different payload. A replay into a fresh store gives equal snapshots and contributions, and redirects still resolve.
   - 11 of 12 mutants were killed in round 1. The survivor showed dead code (next item).
2. **The agent's `:unrecorded?` flag was dead code.** Grain's `->event` assigns no `:event/id`; IDs arrive only at append. So a deletion inside an unappended batch already has no ID to report. Round 2 removed the flag.
3. **The lib's lint forbids read-model versions other than 1.** The rule comes from Penny, where page subscriptions name read-model versions. It also blocks Grain's documented cache-invalidation mechanism.
   - Hosts such as ORC keep a persistent projection cache (LMDB), and slice 07 changes a reducer without changing any query. Stale cached state would never gain the redirect index.
   - Instead of bumping versions or changing the coworker's lint, every projection's cache name now includes a library-wide projection generation, raised whenever a reducer's output changes.
   - A test with a fake persistent cache proves that no cache entry is read across generations, and a mutant without the generation fails it.
   - The spec's ScopedIncrementalReads now states this. Raise it with the coworker at PR time.
4. **The agent wrote the whole slice in one pass,** so it could not show red-to-green per test. Its 14 extra tests were mostly written after the code. Mutation testing shows they are meaningful, and the 08a brief insists on one test at a time.
5. **The report stores the replaced values in the import event, for retries.** Until slice 15 removes embeddings from concepts, a re-import that changes embeddings reports full vectors. That is transitional, and `:changes` already stores the new values.

## Preparing lib slice 08 (schema constraints)

1. **Class membership was decided with the user:** a concept's class is its entity type (G7 in DECISIONS). It matches the builder and every ORC target, and adds no type relationships.
2. **Property rules live in predicate policies, and class rules in class declarations.** Imported TBox records stay descriptive, as today. A guard test pins that.
3. **A newly registered property can never have existing relationships.** So the "existing graph breaks it" check applies only to class declarations, where concepts may already carry the class as their entity type.
4. **Hierarchies cannot cycle by construction:** superclasses and refined properties must already be declared, and each is declared once. Slice 10's schema evolution must re-check cycles.
5. **Split into 08a and 08b.** 08a covers declarations, domain and range, functional, inverse-functional and disjointness. 08b covers exactly-once restrictions, which need checks after the whole append and interact with delete, merge and retract. 08b's red tests are committed and its handoff waits for 08a.
6. **Concurrency gaps the tests expose.** Two writes that each add one value of a functional property read the same subject but change different relationships. Slice 06's footprint therefore lets both commit, so 08a adds a counted-relationship footprint. The same holds for an exactly-once restriction and a concurrent change of class.

## From lib slice 08a (declared classes and properties)

1. **Merged into the lib branch after two rounds.**
   - Suite: 248 tests. The only errors are the 5 red tests reserved for 08b. Ledger and lint pass.
   - 11 of my 11 mutants were killed, along with the agent's own 15.
   - Replay into a fresh store keeps declarations and rules.
2. **Round 1 checked stored relationships only.** The lib stores a symmetric relationship in the direction it was written, so a functional symmetric property accepted a–b and then c–a. A reader then saw two values.
   - The spec now says rules cover every relationship a read shows, including symmetric and inverse views. Round 2 checks and footprints over views.
3. **`create-ontology!` accepted the new policy keys unchecked.** Initial policies now follow the registration rules; a new ontology has no classes, so a domain or range there is rejected.
4. **A concept's class falls back to its scope, then "Concept".** That is the lib's existing notion of entity type, and imports already store the scope that way. It is documented on `declare-class!`.
5. **TDD discipline slipped again.** The agent wrote several tests' worth of code in one pass in both rounds, and compensated with a mutation sweep. The 08b brief makes one-at-a-time explicit.
6. **The projection generation rose to 2,** because policies and declarations change reducer output.

## From lib slice 08b (exactly-once restrictions)

1. **Merged in one round.** The lib branch now runs 255 tests with 0 failures and 0 errors, and lint and the ledger pass. Replay keeps restrictions enforceable.
2. **Checks run per append, never per step.**
   - A single operation is checked after its change.
   - A `grain/prepare` batch is checked once, against its final state.
   - A chained batch is checked as its own append, because any prepared batch may be appended alone. ORC's mint-then-claims pattern fits: the mint has no restriction, and the claims arrive with their relationships.
3. **Mutation testing killed 9 of 9 of my mutants.** One gap remained: ignoring superclass restrictions failed only the declaration test. I added a write-path test for a subclass instance and confirmed the mutant now fails it.
4. **TDD discipline slipped a third time.** The agent wrote tests 2 to 5 in one pass. Its mutation runs found that one of its own concurrency tests was vacuous: a guard with no read position covered all history. The agent fixed the test.
5. **Restrictions count only relationships stored by the class's own ontology.** A property is an (ontology, predicate) pair, as for 08a's functional rules, so this is an intentional limit. ORC's learning ontology keeps claims and targets in one ontology.
6. **The single-operation concurrency test uses internals** (`prepare-change` and `operation-plan`), because the only public guard producer is `grain/prepare`. Recorded as a test-design compromise.

## From lib slice 10a (write-once fields, identity-stable classes)

1. **Merged.** The lib branch now runs 267 tests with 0 failures, and lint and the ledger pass. Replay keeps both rules.
2. **Two of my earlier exact-shape tests failed after the change** (08a's Book read-back, 08b's Chapter read-back). Declarations now always read back with `:write-once []` and `:identity-stable? false`.
   - I updated both expected maps myself. The assertions are still exact equality.
   - The agent correctly did not touch them.
3. **Mutation testing:** 6 of my 8 mutants were killed.
   - "Compare by URI instead of identity" survives as an equivalent mutant. Storing a concept at an existing URI keeps that concept's identity, and no single write puts a different identity at the same URI. Comparing by identity stays, as the more robust choice.
   - "Leave the generation at 2" survived until I added a floor test.
4. **The agent skipped the `declare-class!` docstring.** I wrote it.
5. **TDD discipline slipped a fourth time.** Tests 2 to 4 and 5 to 6 went green in pairs, and the agent's own tests were written after the code. Every agent so far has done this despite explicit briefs. Mutation batteries remain the compensating check.

## While inspecting lib slice 10b (schema evolution)

1. **A slice 05 defect: batch operations skipped value validation.**
   - PreparedBatchesChain promises that each batch operation "is validated the same way" as its single form. It wasn't.
     - single operations dispatch through Grain's command processor, which validates the command schema
     - `grain/prepare` staging checked only key names
   - Examples:
     - `create-concept` with `:indicators "x"` was accepted in a batch
     - `:alt-labels 5` threw `IllegalArgumentException` out of `grain/prepare` instead of returning an anomaly
     - `declare-class` accepted invalid write-once paths
   - ORC will send every learning write through `prepare`, so round 2 fixes it at the root: batch operations are validated against the same command schemas.
   - My slice 05 inspection missed this, because I probed guard merging and never value shapes.
2. **Three 10b test gaps from mutation testing:**
   - no batch whose schema change leaves violations
   - no batch `update-predicate` with a view-shaping key
   - no prepared write racing a concurrent predicate or metadata update
   - Round 2 adds the tests.
3. **Merged after round 2.**
   - The lib branch runs 282 tests with 0 failures, and lint and the ledger pass.
   - Batch operations are now validated against the same command schemas as single operations. A probe of every earlier malformed case returns incorrect, and nothing throws.
   - My three surviving mutants are killed by the new tests.
   - The in-change check for view-shaping keys is now a second line of defence behind the command schema.

## From slice 22b (ORC consumes the separation lib)

1. **No issue owned the plan's switch to `:local/root`.** It fell between O1a and the issue split, so I added slice 22b before slice 25.
2. **The switch changes nothing observable.** The arc gate matches the baseline exactly, with the new lib proven on the classpath.
   - The lib's decided breaking changes (one revision per append, unknown keys rejected, footprint guards) touch no tested ORC path.
   - ORC's lib write surface is small and sends only supported keys: `create-ontology!`, `create-concept!`, `update-concept!` and `create-relationship!` for the two managed graphs, plus `grain/prepare-vocabulary`. D12 replaces those writes.
3. **Residual risk:** the wide run covers 97 ontology-related namespaces, not all 376. Untested ORC paths are audited statically above. Slice 23 (S0) re-audits every lib call.

## From slice 25 (the learning ontology)

1. **Merged.** The arc gate matches the baseline exactly: wide run, oracle and goldens, port baseline, lint and poly check. ORC's spec checks clean with the new LearningWritesStayInTheirOntology invariant.
2. **One of my red-test assertions was wrong.** It expected a not-found anomaly from `get-ontology` for an absent ontology, but the lib returns nil, as documented. I corrected it.
   - I also added a test for `learning:instanceOf` (at most one tree class; only a fingerprint is an instance), which nothing exercised.
3. **Where the code lives follows ORC's lint.**
   - Every backend `defn` must be in `core/logic.clj`, and logic files may not append.
   - So the schema data is in `core/learning_ontology.clj`, pure functions in `logic.clj`, and the append in `commands.clj`.
4. **The claim class's exactly-once restriction needs the claim property, which needs the claim class as its range.** The batch declares the class, then the properties, then adds the restriction with `update-class`, all in the same append.
5. **Mutation testing:** 5 of my 7 mutants were killed. Two are equivalent:
   - dropping the `composesInto` domain: the declared inverse `composedOf` checks the same constraint through its range, because rules cover views
   - writing when the ontology exists: the repeat batch conflicts on the duplicate declarations, then resolves to the existing ontology with nothing written
6. **Later schema versions:** `learning-ontology!` returns an existing ontology without checking that its schema is current. A later slice that adds to the schema must evolve existing tenants' ontologies with `update-class!` and `register-predicate!`.

## From lib slice 09a (implying rules applied on read)

1. **Merged after round 2.** The lib branch runs 295 tests with 0 failures, and lint and the ledger pass. All 6 of my mutants were killed, including direct-only refinements, ignored views, defaulting to both directions, repeated inferred pairs, skipping the transitive check and ignoring subclasses.
2. **Round 2 removed inferred self-relationships.** A cycle back to the start inferred a→a, which no write can create.
3. **Selection reads use the connected graph state** (`read-state-for`), not the scoped relationship projection. Bounded reads (slice 13) should revisit the cost for frequent claim reads.
4. **ORC regression after the 09a merge matches the baseline.** The wide failing set is identical, the oracle and goldens pass 246 of 246, slice 25's tests pass, and the refreshed pinned spec checks clean.

## From lib slice 11a (typed traversal)

1. **Merged in one round.** The lib branch runs 311 tests with 0 failures, and lint and the ledger pass.
2. **Parity with the earlier spreading activation is exact.**
   - 108 random cases matched in ranking, scores and depths: 12 random hierarchies with related links, 3 configurations, 3 seed sets each.
   - The key rule is that, with both directions, a relationship is followed once from each end, through its view when one exists. A narrower view therefore weighs 0.85 and is not doubled by the reverse broader at 0.9.
3. **Mutation testing:** every mutant was killed, including the agent's set and my "stop at the first ontology".
4. **A refinement does not inherit its parent's inverse view.**
   - My first test expectation assumed it did, and I corrected it before dispatch.
   - Reads and traversal agree on the views they show. Inheriting inverses would be an implication to add to both together, if ever.
5. **TDD discipline:** the agent wrote the implementation in one pass, because the test namespace cannot compile until all four functions exist, and its extra tests were written after the code. Its mutation table compensates.

## From slice 26 (the replay-parity harness)

1. **Merged.** The harness loads, and its 30 parity assertions fail naming the two missing seams, as designed.
   - The harness self-check and the oracle self-check pass, all 378 namespaces load, and lint passes.
   - With fake seams built from the real fold, the agent showed every parity test can pass.
2. **ORC's lint bans `requiring-resolve`.** The harness resolves seams with `require` plus `find-var` instead, which fails visibly when the namespace itself has a load error.
3. **`cc22b_legacy_baseline.edn` is not a claim set.** It holds 86 legacy wholesale bodies with parent-inference signatures. The harness replays them as wholesale events, and for a true `assemble-body` check proposes the `cc22b_claimset_*.edn` fixtures in slice 28.
4. **Eight carried-key findings for slice 27** (in `E13-PARITY-RULES.md`):
   - both claim identity forms must come back
   - retired claims keep their pre-retirement status (decided above)
   - nil evidence basis is a set value
   - episode lists keep order, duplicates and nils
   - timestamps are not normalised
   - verdict corroborations stay absent until the first
   - claim and retirement order need ordering attributes
   - the stored body is computed by ORC at decision time from the previous body, not derived from live claims alone
5. **ORC regression after the 11a merge matches the baseline.**

## While inspecting lib slice 12a (search signals)

1. **My red test had a zero-argument `#(throw ...)` embedder.** The search called it with the query and got an arity error. The agent caught it, and I fixed the test.
2. **A random-graph comparison of old and new default search found duplicated results.**
   - When the lexical and graph signals both reach a concept, it was fused as two items: graph items carry the qualified identity and lexical items did not.
   - My frozen characterization fixture had no overlap between the two signals, so it missed this.
   - Round 2 fixes it, and the probe must show identical old and new rankings.
3. **Merged after round 2.**
   - Root cause confirmed: candidates from the lexical and embedding signals lacked the qualified identity that graph candidates carried. `search` now gives every candidate the same identity before fusion.
   - The random-graph comparison of old and new default search is identical across 40 searches.
   - All 6 of my mutants were killed: ignoring `:signals`, silently dropping an unservable signal, swallowing a failure, a different fusion constant, ignoring weights, and a graph signal limited to concept fields.
   - The lib branch runs 326 tests with 0 failures.
4. **Accepted judgement calls:**
   - an empty `:signals` set is rejected
   - graph candidates are limited to concepts of the searched ontology before fusion (before, a cross-ontology parent could take a rank slot and then be dropped)
   - a request's `:ontology-id` is accepted and ignored, as the boundary tests require

## From slice 27a (learning-ontology representation, read and replay)

1. **Merged.** The replay-parity harness (E13) passes on all seven frozen scenarios and the legacy baseline.
   - The arc gate matches the baseline exactly: 379 namespaces load, wide run, oracle and goldens, port baseline, lint, poly check. That gate also serves as the post-12a ORC regression.
2. **Design:** today's fold stays the single source of meaning, and the learning ontology stores its value faithfully.
   - Replay writes only the difference from what the ontology holds.
   - It is idempotent by resuming: it finds each target's last fold step already held and applies only what follows. The agent found that a plain per-event difference would write intermediate states back over the final one on a second replay.
3. **Fidelity verified on SQLite as well as in memory:** nil values, vectors with nils and duplicates, ratios, sets, nested maps and offset timestamp strings all survive a reopened store.
4. **Mutation testing:** every mutant was killed: reversed claim order, no resume point, retirement as a status, dropped nil attributes, a kind change that keeps the old relationship.
5. **Write-once and nil.** The library's write-once rule treats nil as no value, so nil may become a value. That is the general rule. ORC's anti-laundering rule (a basis declared nil never changes) is ORC policy, enforced in ORC's difference computation, as G4 intended.
6. **TDD discipline slipped again:** two of the agent's tests and the harness went green without being watched red. The mutation battery compensates.

## While inspecting slice 27b (live decision path)

1. **Round 1 passed its focused run (371 assertions) and the frozen oracle and goldens, but the integrated gate failed.**
   - The wide ontology set showed 102 failures and 2 errors against a baseline of 7. The port's known-failing set showed 46 failures and 1 error against exactly 25.
   - The failures cluster in mint, domain-child, description-event, sandbox and researcher-claim tests, none of which were in the agent's runner.
   - This is why the integrated gate runs on every ORC slice: a focused green run is not evidence of no regression. Round 2 root-causes the clusters, with no test edits.
2. **Recorded design facts:**
   - The six learning commands are the node-type, node-instance, tree and tree-class description writers, `record-claim-deltas` and `mint-behavioral-subtree`.
   - Claim identifiers are name-based (v3, the existing `stable-uuid-from` helper), where D2's note said v5. The spec requires only "derived deterministically", so v3 conforms.

## From lib slice 15a (derived indexes and checkpointed catch-up)

1. **Verified and committed on its branch; the merge is held while slice 27b's regression is diagnosed,** so the lib under that diagnosis does not change.
   - The lib branch with 15a runs 342 tests with 0 failures.
   - A real two-process run through the public API applied each change exactly once, embedded each text once, and indexed every concept.
2. **My mutants found three test gaps, now closed:**
   - re-embedding unchanged texts
   - stale entries for deleted concepts, which search hides by filtering to existing concepts
   - a key without the tenant: my tenant test used different ontology ids, but ORC's learning ontology uses one fixed id in every tenant, so the gap was real
   - The agent added `index-status` and a test that catches the tenant-key mutant.
3. **Catch-up recomputes the ontology's covered entries on every catch-up that has new events,** reusing vectors by text. That is correct, but it costs a state read and O(concepts) work per catch-up. Bounded reads (slice 13) should make catch-up cost proportional to the changes.
3. **Root causes found in round 2, all confirmed by reproduction:**
   - **(A)** The handler read today's read model through `rmp/project`, which needs a cache many ORC command contexts lack. That produced the UUID and Numbers errors and broke the mint and researcher paths.
   - **(B)** Learning-target URIs equalled the managed graphs' URIs, and ORC's tenant-wide URI-keyed readers broke when one URI appeared in two ontologies. Target URIs are now `learning-target:<granularity>:<id>`.
   - **(C)** Nine assertions pinned a command's exact event list or the store's concept events. These change by design (DecisionAndKnowledgeCommitTogether). I updated them to count ORC's decision events and to check that the rest are the learning ontology's writes, which keeps their intent.
   - Two of my three guessed causes were wrong: the handler's bootstrap append and the merged guard broke nothing.
4. **Round 3 bounded the read.**
   - Round 2's first fix read every description and claim event in the tenant on each decision, an unbounded scan of the shape that once hung the survey.
   - The handler now reads only the touched target's events through its tags. A test bounds the reads with 20 other targets present.
   - `mint-behavioral-subtree` tags its body event with the raw target id, while `record-tree-description` uses a derived uuid for the same granularity. The handler queries both.
5. **Merged.** The gate matches the baseline exactly: wide 7 failures, port 25, oracle and goldens 246 of 246, 380 namespaces, lint, poly check. Both of my mutants (claim deltas or mint skipping the learning write) were killed.

## Lib slice 15a merged

Merged after slice 27b.
- **ORC regression after both merges matches the baseline exactly:** wide 7 failures, oracle and goldens 246 of 246, 27b's tests, port 25, and the refreshed pinned spec checks clean.

## Preparing slice 28 (read path)

1. **Carried keys stay in the stored body.** "Carried keys are derived from edges" needs the target-to-target relationships (broader, composes-into) that slice 30 writes. Until then, readers return the body as stored, carried keys included, which matches today exactly.
2. **Read cost to bound in slice 13.** `learning-description` reads a target through the lib's selection path, which loads the connected graph state. Projection caching makes that incremental where the context has a persistent cache, as ORC production does. Slice 13 should still give claim reads scoped cost.

## Lib slice 17 (the `embed-djl` companion), merged

1. **Layout.** The companion lives at `companions/embed-djl`, with its own `deps.edn` (the core by `:local/root "../.."`, DJL 0.31.1). Its tests run with `cognitect.test-runner`, so nothing reaches into the core's test directory. Lint, the obligation checker and `verify-tests.sh` now cover `companions/*`.
2. **E12 holds for this companion:** the core's `clojure -Spath` resolves no DJL, PyTorch or ONNX, and a test pins it.
3. **What was ported, and what deliberately was not.** From ORC's embedder: batched `.batchPredict` in chunks of 64 and the 8000-character cap. Not ported:
   - the per-text fallback after a batch failure
   - `nil` vectors on error
   - the global model cache

   A failure is a single fault naming the model.
4. **Inspection.** All 11 of my mutants were killed. Closing that never releases the model survived the first round; I added `closing-releases-the-model`. My new test also caught a load fault being wrapped twice, which round 2 fixed.
5. **A failed load is remembered by that embedder instance,** so later calls rethrow the same fault. A host retries by making a new embedder. This matches "no retry, no substitute".
6. **The agent reported honestly** that it wrote the whole implementation in one pass, not test by test, and did not mutation-check its own extra tests. My mutants did that check.

## Lib slice 16 (index processor), merged

1. **Design.** `index-processor` returns a Grain todo-processor handler, and the host registers it with `{:topics o/graph-event-types}`. The library requires no Grain processor namespace.
   - For a graph event, the handler returns an effect that catches up the event's ontology for the named indexes, or for every defined one.
   - A failed catch-up throws the anomaly. Grain logs it and checkpoints, no graph event is written, and a later catch-up absorbs what was missed.
2. **My own test bug.** My failure test expected an empty checkpoint. But a processor started after the ontology exists first absorbs the ontology's creation event, which embeds nothing and records a checkpoint. The agent found this and refused to bend the code to my test; I fixed the assertion.
3. **Inspection.** All 5 mutants were killed: a swallowed failure, `:indexes` ignored, nil for a non-ontology event, catch-up skipped, and the wrong ontology caught up.
   - E9b is a durable test: two pollers on two store instances of one SQLite file embedded each text once, and the sampled checkpoints never moved backwards.
4. **Merge.** The spec and ledger edits from slices 16 and 17 overlapped. I merged the two ledgers by key and recomputed the spec hash.
   - Lib suite after the merge: 351 tests, 0 failures. The companion's 15 tests also pass.
   - ORC's regression against the merged lib is the slice 28 gate below.

## Slice 28 (read path), first gate

1. **The gate matches the baseline except for three assertions in one test, `d10_mechanism_names_test`.** That test appends a legacy-named claim event straight to the store and reads claims back. The readers now read the learning ontology, which only a learning command or a replay writes.
   - This is the expected intentional gap until the cutover replay (slice 33).
   - I updated the test to run `learning-replay!` over the stored log first, which is what the cutover does. Its intent, that legacy and new names count and guard together, is kept.
2. **ORC still reads the read model in internal callers that bypass the interface:** the consolidation processors and the retrieval-penalty query. Round 2 switches them, so ORC has one source for descriptions and claims.
3. **A public test seam (`learning-assembled-body`) is being removed** from ORC's interface. Tests inside the component call the logic function directly.

## E18 first measurement (before slice 13)

**The probe:** `prototypes/E18-read-write-scale-probe.clj`. It builds a learning-ontology-shaped graph: targets, each with four claims linked by `hasClaim`. The context has no read cache, and timings are the median of 5 after one warm-up. Concepts total 4k, 20k and 40k.

| ms per call | in-memory 4k | 20k | 40k | SQLite 4k | 20k | 40k |
|---|---|---|---|---|---|---|
| concept by URI | 0.37 | 0.21 | 0.16 | 0.32 | 0.28 | 0.20 |
| a target's claims (relationship selection) | 0.28 | 0.20 | 0.13 | 7.4 | 5.5 | 5.5 |
| neighbours, one hop | 0.36 | 0.18 | 0.14 | 6.3 | 5.3 | 5.5 |
| every concept of a class | 12 | 54 | 117 | 7.4 | 50 | 124 |
| create one concept | 3.1 | 13 | 37 | 4.0 | 17 | 41 |

1. **I was wrong about reads.** From the code, I expected a relationship selection to rebuild the ontology's state on each call without a cache. In a running process the projection is maintained incrementally, so point reads, a target's claims and one-hop neighbours stay flat from 4k to 40k. That holds on both backends; SQLite's flat ~5.5 ms is its per-read event query.
2. **Reading every concept of a class grows with the result,** 32k claims at 40k. That is the expected cost of returning n items, not a defect.
3. **Writes grow with the graph,** from 3 ms to 37 ms per concept between 4k and 40k.
   - **Profile at 40k:** 397 of 417 ms for 10 writes is in `streams/event-tags`, mostly `changed-keys`. For every non-delta event it diffs the whole `:concepts` and `:edges` maps before and after, building a set of every key in both, to find which concepts and edges changed.
   - Every learning decision is such a write, so each decision costs O(learning ontology).
   - **The fix belongs to slice 13:** derive the touched keys from the mutation itself, guarded by a test that the tags equal the whole-state diff on generated sequences.
4. **Still to measure in slice 13:**
   - a cold first read after a process start, which replays everything without an L2 cache
   - the index catch-up cost per change found in slice 15a

## Lib slice 13a (bounded writes), committed on its branch

1. **Two root causes, both found by profiling.**
   - Event tagging compared whole concept and edge maps. Tagging now compares only the keys the event touched, using the state's existing mutation tracking (`delta/track` and `delta/touch`), which the single-command path did not use.
   - The duplicate-relationship check built every logical edge view of the source ontology. It now looks only at the source concept's incident edges.
2. **E18 after the change.** Creating a concept costs:
   - in memory: 1.2, 0.75 and 0.64 ms at 4k, 20k and 40k concepts (was 3.1, 13 and 37)
   - SQLite: 2.3, 1.6 and 1.9 ms (was 4.0, 17 and 41)

   Reads are unchanged and flat.
3. **Inspection.** All 5 mutants were killed: put-concept not recorded, put-edge not recorded, the existence check ignoring views, the existence check always false, and the touched keys not passed. The suite is 356 tests with 0 failures.
4. **The merge is held** until the slice 28 agent returns, because ORC builds against the lib checkout.

## Lib slice 13a merged

Merged after slice 28's round 2: the lib suite passes (356 tests) and the ledger checks. ORC's regression against it is the slice 28 gate.

## Slice 28 rounds 2 and 3: the lint's blind spot

1. **The rule was blind to library calls.** ORC's `lint_logic_files.bb` keeps a function in an orchestration file only when it reaches the Grain runtime. Calls into the ontology library read and append to the event store as Grain calls do, but the rule did not count them. So effectful learning readers were placed in `logic.clj`, and switching the retrieval-penalty and inference sites to them would have forced those functions into `logic.clj` too.
2. **Fixed now, for the orchestration rule only.** A library call other than its pure helpers counts as an effect. `scripts/tests/lint_logic_files_test.bb` gains a test that fails without the change. These rule tests are not wired into `lint.sh` or CI, so I run them by hand.
3. **Not switched on yet: the ban on library calls inside `logic.clj`.** About 50 existing functions in ORC's `logic.clj` reach the library, directly or transitively:
   - the managed-graph writers `ensure-concept!` and `ensure-edge!`
   - `embed-stored-concept!`
   - the hybrid-search wrappers
   - the domain-family helpers
   - the learning readers

   Most of them are removed by slice 23 (S0), the managed-graph retirement and O3. The ban turns on after those deletions; it is recorded as a follow-up in the issues README.
4. **Round 3:**
   - move the learning readers into `read_models.clj`
   - switch the last four sites: the retrieval penalty, evidence resolution, the claims check, and `claims-for-inference`
   - update one test's stub target, which I approved

   `collect-current-descriptions` (the ColBERT rebuild's enumeration of every target) stays on the read model until the slice that replaces that rebuild.

## Slice 28 merged

1. **One source.** Every read of a current description, the claims, the retired claims or the enforcing claims, including the consolidation processors, evidence resolution, `claims-for-inference` and the retrieval penalty, reads the learning ontology. History and the claim-set version read ORC's decision events.
   - A guard test (`learning_single_source_test`) fails if any source outside `read_models.clj` reads them from the description read model. A reverted retrieval-penalty site made it fail.
   - `collect-current-descriptions`, the ColBERT rebuild's enumeration, still projects the read model until that rebuild is replaced. It does not use the guarded readers.
2. **Placement.** The effectful learning readers live in `read_models.clj`; the pure mapping, `enforcing-claims` and `assemble-body` stay in `logic.clj`.
3. **Inspection.**
   - The gate matches the baseline exactly: wide 7 failures, port 25, oracle and goldens 246 of 246, the focused run 563 of 563, all namespaces load, and lint, the lint rule test, poly check and the pinned spec check are clean.
   - All 4 mutants were killed: a reader still reading the read model, the enforcing order changed, retired claims leaking into the claims, and the current body from the wrong field.
4. **The agent reported its own vacuous first parity check honestly.** Appends had been silently failing, so both sides were empty and "equal". It fixed the check and showed it is not vacuous.

## Lib slice 13b merged

1. **Design.** `IndexStore/append-changes!`. Each catch-up's changes go to a change file in the current generation, followed by an atomic pointer move. The pointer names the generation, the change count, the entries changed and the base size.
   - Changes fold into a new generation at 50 change files, or when the changes outnumber the snapshot. The newest two generations are kept.
   - Each store instance caches the snapshot and reads only change files that are new to it.
   - `catch-up!` recomputes only the touched concepts, each read on its own. It rebuilds the whole ontology on the first catch-up, on a class, predicate or schema change, or when the changes touch more than a quarter of the index (at least 100 concepts).
2. **Round 2.** The first version rebuilt above a fixed 100 touched concepts, so a 101-concept catch-up on a 40k index rewrote everything. The limit is now relative to the index size, and a red-first test covers it: 150 of 3000 appends.
3. **Inspection.**
   - The lib suite passes (372 tests), and so does the companion's.
   - All 8 mutants were killed: a fold dropping entries, a stale cache, no removals, a class change not treated as whole, an empty change not recorded, vectors never reused, a backwards checkpoint, and the fixed limit restored.
   - In a real two-OS-process run on SQLite, each change was applied once (30 and 31, plus the ontology's creation), each text was embedded once, and 60 of 60 concepts were indexed.
4. **Host guidance.** A store instance holds its cache, so a host should create one `directory-index-store` per process and reuse it. A store made per request still works, but it reads the snapshot and every change file each time.
5. **Mutant not run: the pointer moved before its change file is written.** A live reader retries through the gap, so only a crash between the two moves would show it. The code writes the change file first.

## Lib slice 18a (Reranker protocol), merged

1. **Design.**
   - The `Reranker` protocol is `reranker-id` and `rerank`. `rerank` returns `{:status :ok :ranked [...]}` or `{:status :failed :message}`, and it may throw.
   - The context holds `:ontology/rerankers`, and a request names one with `:rerank`, optionally with `:rerank-depth` (default 20).
   - Ranked records gain `:rerank-score` and keep `:score`. Unranked candidates follow in fused order.
   - A failure is a fault, or with `:partial` it appears as `:rerank {:status :failed}`.
2. **Round 2.** The first version built a record for every fused URI even without a reranker. Now only `max(limit, depth)` records are built when reranking, and `limit` otherwise. The `take` sits after the `keep`, so ordering is unchanged even when a fused URI has no concept.
3. **Inspection.**
   - The lib suite passes: 384 tests.
   - 5 of 6 mutants were killed: unranked candidates dropped, the depth ignored, a failure swallowed, a malformed answer accepted, and `:rerank-score` missing.
   - The unbounded-candidates mutant survives because only the cost changes, not any behaviour. A lexical search scores every concept anyway, so it is not a bounded read; the bound is a constant-factor saving.
4. **My mis-step.** I merged 18a into the lib checkout while the slice 29a agent was running ORC tests against it, breaking my own hold-merges rule. 18a leaves search unchanged unless `:rerank` is named, and the slice 29a gate re-runs ORC against the merged lib.

## Slice 29a merged

1. **Change.** ORC's guard composer is deleted. The classification commit merges through `:ontology :merge-guards`, which forwards to the library, because orc-service does not depend on the library.
2. **The agent found two bugs in my test** and did not edit it.
   - A 64-bit literal (`0x8000000000000000`) overflowed.
   - My `fn?` check forced the capability to be a function value against ORC's convention of registering Vars.
   - I fixed both (`unchecked-add Long/MIN_VALUE`, and `ifn?`) and registered the capability as a Var.
3. **Gate.** It matches the baseline exactly: wide 7, port 25, oracle and goldens 246, load, lint. The equivalence test passes on 500 generated cases (1003 assertions).
4. **A gap that predates this slice.** No test notices when the commit drops an effect's guard; my mutant dropping the last effect's guard survived.
   - That mutant was weak: the last effect is the classification outcome, which may have no guard.
   - The gap is real either way. Slice 29b adds a test that the commit's merged guard rejects a concurrent claim decision on the captured target.

## Slice 29b merged

1. **My brief was wrong about `:parent-tree-id`.** The agent noticed the managed projection reads it only from tree-fingerprint bodies and flagged it. I traced the data:
   - `:parent-tree-id` and `:behavioral-subtree-ids` are set only on observed trees.
   - The consolidator's inferred behaviors compose into the observed tree.
   - A behavior's `:composes-into` names tree classes.
   - The managed tree-class graph conflates observed trees and tree classes.

   Under preserve-behaviour, the schema gained `learning:Shape`, `composesInto` now ranges over shapes, a behavior is a kind of observed tree, and an observed tree's parent is a functional `instanceOf`. `BehaviorsAreEntities` is tended and the decision is logged.
2. **One batch per classification commit.** It goes through the `:ontology :learning-writes` capability. Without it, a mint and its birth claims created the family three times, with two kinds, in one append; the agent's mutation showed this.
3. **The 29a gap is closed.** A batch test proves the merged guard holds the fence, every effect's guard and the learning guard: each concurrent write that only one guard sees is refused. The agent's mutations of each guard turned it red.
4. **Inspection.**
   - The gate matches the baseline exactly: the focused run of 138 tests shows only the 7 baseline failures; wide 7, port 25, oracle and goldens 246, load, lint, poly, and the spec checks are clean.
   - All 5 of my mutants were killed: a kind moved back, a composition link removed, a missing endpoint not created, replay ignoring mints, and `instanceOf` not replaced.
5. **Known limit.** The live path folds one command's decisions to a final value per target, so two bodies for one target with different parents in one command would derive only the last one's links. No command does this today; replay works event by event.

## Lib slice 18b (late-interaction indexes), committed on its branch

1. **Design.**
   - The `LateInteractionModel` protocol (`model-id`, `encode-documents`, `encode-query`).
   - The index layer generalized by kind: `:vector` and `:late-interaction` share catch-up, change files, folding, the cache, reuse by text and isolation.
   - MaxSim in primitive loops over packed arrays.
   - The `:late-interaction` signal, with `:late-interaction-index`.
   - Fressian storage (`snapshot.fsn`, `change-*.fsn`), with a storage-format version in the key so EDN-era indexes are rebuilt, not misread.
2. **Inspection.**
   - The lib suite passes (405 tests), and so does the companion suite.
   - My 2 new mutants were killed: rows re-encoded for a known text, and the sum replaced by a maximum. The agent's 4 were killed too: the format version left out of the key, a skipped position counted, the first passage instead of the best, and the model id left out of the key.
   - Tenant isolation was proved red-first by dropping the tenant from the key.
3. **Correction to P-D.** The microbenchmark shows ORC's `max-sim` was never the bottleneck. The library loop is correct but about 35% slower than ORC's in the microbenchmark (see the P-D note).
4. **The merge is held** while the slice 30a agent runs ORC against the library checkout.

## Slice 30a merged; lib slice 18b merged

1. **30a.**
   - A family's learning target carries its domain label and birth description, and the mint event carries the birth description for replay.
   - The six family reads use the `DomainFamily` class and its `skos:broader` parent through the library's public API.
   - The reads treat a tenant with no learning ontology yet as having no families, which preserves the managed read's empty answer. The agent found this through one failing test and fixed its root cause.
2. **My test gaps, closed before inspection.**
   - A family recorded before its mint.
   - Replay restoring label and description; my replay test had compared only the reads.
3. **Inspection.**
   - All 4 mutants were killed: a read left on the managed graph, the label not set on an existing target, the birth description ignored, and families oldest first.
   - The gate matches the baseline exactly: wide 7, port 25, oracle and goldens 246, the learning runner of 138 tests at baseline, load, lint, poly and spec clean.
   - No existing test relied on a family set up only in the managed graph.
4. **18b merged** once no ORC agent was running against the library checkout. The ORC regression against it is running.

## Slice 30b round 1: 19 failures, and the seam they show

1. **The first version bypassed the classifier's injection seam.**
   - It read walk-down children directly from the learning ontology, skipping the `:ontology :get-narrower-concepts` capability.
   - The walk-down, cc23, rs2 and rs7 tests stub that capability. Their stubs stopped applying, and the reads threw on stub contexts that have no tenant.
   - Two tests (rs3 birth, rs5 chain) force the family filter open and expect the minted family as a child. In the learning ontology a family hangs off its parent by `skos:broader`, not `instanceOf`.
2. **Round 2 keeps the seam and changes its source.**
   - The capability answers a tree class's narrower set from the learning ontology, in the managed URI form: observed trees by incoming `instanceOf`, plus families by incoming `skos:broader`.
   - That is exactly what the managed graph's narrower set held.
3. **The golden harness's `:ensure-narrower` seed op** wrote a managed-graph edge directly, which production never does.
   - It now writes the edge the production way: the child's observed-tree description with `:parent-tree-id`, then the managed projection.
   - The golden inputs and outputs are unchanged. With the new seed, all 24 golden assertions still pass on the pre-30b code. I changed the harness myself; it is the orchestrator's, and the goldens stay frozen.
4. **Merged after round 2.**
   - The gate matches the baseline exactly: wide 7, port 25, oracle and goldens 246 (all goldens green), the learning runner of 138 at baseline, load, lint and poly.
   - All 5 mutants were killed: observed trees dropped from the narrower set, families dropped, composers from one form only, the walk stopping after one step, and a UUID after a step.

## Lib slice 12c (signal scores) and slice 30c (nearest families), merged

1. **12c.** Every search result carries `:signal-scores`, each ranking signal's own score.
   - It was needed because my 30c brief wrongly assumed a single-signal search's `:score` is the cosine. It is the fused rank score.
   - The 30c agent's first version re-embedded the query and every candidate on each call to recover the cosine. Round 2 replaced that with `:signal-scores`.
2. **30c mirrors the managed ranking through the public API:**
   - `expand` over both views of `skos:broader` and `learning:instanceOf`, weights 0.9 up and 0.85 down, decay 0.6, depth 2;
   - both forms of each candidate id as seeds;
   - an embedding signal from the family index with the 0.0 floor applied to its own score;
   - `fuse` with k = 60 and weights 1.0.

   `expand` needs the inverse view names in `:properties`; the agent found this.
3. **The golden comparison is exact.** The family rankings with and without the proposed family match, and so do every fused score and per-signal rank, matched by id.
   - Only the golden's record of the removed hybrid-search call is re-recorded (`:hybrid-search` becomes `:fused`).
   - The harness gives every golden world the family index with the golden's own fixed-vocabulary vectors. Every other golden is unchanged.
4. **A decided behaviour change.** A family whose birth description cannot be embedded used to be refused at the mint. Now it is born with its description, and a search by meaning fails loudly naming the embedding signal until the embedder works. This follows D11 (embeddings are derived index data).
   - The tests that pinned the managed birth embedding were rewritten to the new contract by me, keeping their intent: rs3 birth, rs3 durable, and the rs7 nearest test (now on the real MiniLM embedder through the index).
   - The rs8 stub-based bound tests are now built on real families.
5. **Inspection.**
   - All 4 mutants were killed: one seed form, no floor, proposed not first, and an inverse weight equal to the forward one.
   - The weight mutant survived until I added a test where a fused tie hinges on one graph rank.
   - The gate matches the baseline exactly: wide 7, port 25, oracle and goldens 246, load, poly and spec clean.


## Lib slice 18c (the ColBERT companion), merged

1. **What it is.** `companions/colbert`: a ColBERT late-interaction model and a reranker for the core's protocols, through DJL with OnnxRuntime.
   - An **encoder** loads the checkpoint once. It comes from a named directory, or is downloaded once into a cache, each file verified by its pinned size.
   - Several **models** share one encoder. Each sets its query rows, its passage size and whether to split.
   - `score-texts` scores texts in memory. `query-truncation` reports what a long query loses. The **reranker** scores each candidate's text.
   - The core gained `late-interaction/score`, the index's MaxSim offered alone. The reranker and `score-texts` use it, so in-memory scores equal index scores.
2. **Parity, held to two frozen fixtures.**
   - **The reference Python rerank:** identical rankings, largest difference 5e-6.
   - **ORC's own encoder** (captured by me from `colbert-service` before any port), over six texts at 32 and 464 query rows, split at 256 tokens and kept whole: passages, skipped positions, row sums, truncation reports and scores. The scores are bit-identical.
   - The fixture shows why passages matter: a long text whose ending answers the query scores 30.59 split and 29.15 whole, because the whole form cuts the ending off.
3. **Live QA.**
   - With the companion's cache emptied, the suite downloaded the real checkpoint from Hugging Face through the default fetch. Every file is byte-identical to ORC's copy, no partial files are left, and all tests pass.
   - The core suite has 413 tests and 0 failures; lint and the obligation check are clean; ORC loads all 388 test namespaces against the merged lib.
4. **Inspection.**
   - 19 mutants: 16 were killed at once.
   - Three survived and now have tests:
     - **Passage snapping:** every boundary in my fixture's long texts happened to fall on a word start. I recaptured the fixture with a text of multi-piece words, where the first raw boundary falls on `##lei`. Every earlier fixture value is unchanged.
     - **A cached file of the wrong size:** no test had one. It is now fetched again, alone.
     - **Close:** after a close, a use failed only because DJL's released resources threw. The test now requires the encoder's own refusal.
   - One mutant is equivalent: never skipping the CLS, `[D]` and SEP positions, which are not punctuation ids.
   - I also fixed a test the agent added: it read the default cache without filling it, and its file sorts first, so it would fail on a fresh machine.
5. **Process.** The agent reported that it wrote the whole namespace before running the tests, rather than one test at a time. The mutation run is the check on the tests.
6. **Defaults that differ from ORC, by design.** The companion defaults to the checkpoint's own 32 query rows and caches under `~/.cache/ai.obney.ontology/`. ORC's 464 rows and its cache path are ORC policy, which slice 31 passes in.

## Lib slice 15c (index field paths), merged

1. **What it is.** An index field is a concept field, or a path from one through keyword or string keys into its value, such as `[:attributes :living-description :summary]`.
   - A value absent or blank at a field gives no text.
   - An ill-formed field is incorrect, naming it.
   - A path rooted at a relationship view is caught up when relationships change.
   - This is what slice 31 needs: the old description index held each body's `:summary`, which the learning ontology keeps in the target's attributes.
2. **Inspection.**
   - The core suite has 422 tests and 0 failures; both companion suites, lint, the obligation check and the spec are clean. ORC's nearest-family and family-read tests pass against the merged lib (35 tests).
   - 7 mutants: 6 were killed (a path read as its first key, string keys rejected, the relationship check on paths dropped, nested values rendered with `pr-str`, validation removed, a non-keyword root accepted).
   - One is equivalent: accepting an empty path changes nothing, because an empty path has no keyword root and is rejected anyway.
3. **Process.** As in 18c, the agent wrote the implementation in one pass rather than one test at a time, and said so. The mutation run is the check on the tests.

## Lib slice 18d (best passage), merged

1. **What it is.**
   - A late-interaction passage may carry its text. Each result the late-interaction signal ranks names its best passage, `{:index i :text t}`, the first of equal ones. A reranked record keeps it.
   - The ColBERT companion gives every passage its verbatim text: the chunk when splitting, the text as given when whole.
   - Index entries now hold passage texts, and rows are reused by text, so the storage format moves to `fressian-2` and older indexes rebuild once.
2. **Why.** ORC's `search-descriptions` returns each hit's best-scoring passage as `:content`, which the LLM reranker, R-Inject and the domain penalty read. Without the passage, slice 31a could not preserve `:content`.
3. **Parity.** I captured from ORC's encoder which passage scored best for every query, text and query-row setting. No two passages tied. A companion test requires the lib search to name the same passage, by position and text.
4. **Inspection.**
   - The core suite has 429 tests and 0 failures. Both companion suites, lint, the obligation check and the spec are clean. ORC's family tests pass against the merged lib (35 tests).
   - All 7 mutants were killed: the last of equal passages chosen, the text not kept, a passage on every result, a passage dropped by rerank, a non-string text accepted, a cut whole-text passage, and a companion passage without text.
   - The storage-format bump is not mutation-tested: that would need an index written by an earlier version. Its reason is in its docstring.
5. **A test of mine was wrong, and the agent stopped on it correctly.** My fault test expected `search` to throw, but the lib returns a signal fault as an anomaly. I fixed the test to read the returned fault, which is the same behaviour.
6. **Process.** The agent watched the first test go red to green step by step. The next four flipped together on the same change, and it said so.

## Slice 31a (description recall through the library), merged

1. **What changed.**
   - `search-descriptions` recalls through `queries/recall-descriptions`: the library's late-interaction search over the learning ontology, on the ColBERT companion at 464 query rows and 256-token passages.
   - Each hit is mapped to the row the old ColBERT index gave:
     - the best passage's text as `:content`
     - the raw MaxSim as `:score`
     - a 1-based `:rank`
     - the old document id and metadata, rebuilt with ORC's own `build-document-collection` from the learning target, ORC's description history and the old JSON round trip
   - Everything after recall is unchanged. orc-dev builds the encoder on ORC's existing model cache, and the ontology-service component does not depend on the companion.
2. **The proof: a frozen capture of the old path.**
   - **The world.** A deterministic tenant written through ORC's real commands, with fixed ids and a fixed clock: a claim-backed tree class, long multi-passage summaries, an observed tree, a seed behavior and a minted behavior, two node types and a node instance.
   - **The old index.** Built through the real reindex command: 9 documents, 14 passages.
   - **The matrix.** 30 searches: 5 queries (one over 464 tokens) by 6 option sets (all, shapes, behaviors, node types, reranked, reranked with exclusion), with a deterministic reranker stub and the real domain penalty.
   - **The capture.** Two captures were byte-identical. The new path reproduces all 30.
3. **The decided changes are tested:** a description is found by the next search (E15), and each tenant searches only its own (E9).
4. **The agent found a gap in my brief, and its fix exposed a second one.**
   - The agent's catch: a tenant with no learning ontology made the library search return not-found, which would have thrown where the old search returned `[]`.
   - Its first fix returned `[]`. That skipped the cold path, so a reranked search called the LLM reranker with zero candidates, which the old search never did. I wrote a test, which was red, and the agent changed it so a recall with no hits takes the cold path.
   - A mutant then showed the test missed a learning ontology that exists but holds no description. I extended the test.
5. **Inspection.**
   - All 12 mutants were killed: content from the whole summary, the fused score, the metadata without the JSON round trip, last-update from the claim attribute or the first version, granularity not routed by scope, rank from 0, `k` ignored, the cold path with an index defined, the node-type and node-instance URI inverses, and an empty recall not cold.
   - The gate matches the baseline exactly: wide 7 (identical failing set), oracle and goldens 246, port 25, the learning runner at 138, load, lint, poly and the spec.
   - The golden harness's recall stub moved to the new seam, recording the same calls. The goldens are unchanged.
6. **Test churn.**
   - Eleven test files that fed `search-descriptions` through `colbert/search` now stub `recall-descriptions` with the same rows. No assertion changed.
   - The dead `list-indexes` fakes are gone.

## Slice 31b (the domain penalty and the query budget on host-supplied models), merged

1. **What changed.**
   - **The penalty's ColBERT backend** scores guards through `:domain-penalty-model`, a late-interaction model the host puts in the context: whole texts at 464 query rows, as the old rerank did. It uses ORC's own `penalty-model-rerank`, `normalize-colbert-score` and `results-maxsim-ceiling` (the ceiling is the encoding's query rows).
   - **The resolver takes the context.** Absent the model, the default config degrades to embeddings, and an explicit `:scorer :colbert` is the precise unavailable error, now naming `:missing-context-key :domain-penalty-model`.
   - **The consolidator's query budget** comes from `:description-query-truncation`.
   - **orc-dev** builds both from the one encoder and honours `-Dcolbert.query.max-tokens`. Checked live: with 96, both models run at 96 rows.
   - ORC's components no longer reach colbert-service for scoring.
2. **Parity.** The 31a frozen fixture holds the real penalty's scores from colbert-service. The parity test passes with the penalty on the companion.
3. **Inspection.**
   - The gate matches the baseline exactly: wide 7 (identical set), oracle and goldens 246, port 25, the learning runner at 138, load, lint, poly and the spec.
   - Of 10 code mutants, 7 were killed at once. The 3 survivors made no difference in the parity world's data, and each now has a test:
     - **A split penalty model.** No guard there is longer than a passage; a real long guard now scores as its cut form.
     - **The linear clamp dropped.** Unit rows keep scores inside the ceiling. ORC's ported normalization now has its own tests, which colbert-service's would have been before slice 24 deletes them.
     - **The result sort dropped.** The penalty reads scores by text, but the documented result order is now pinned.
4. **A test of mine was wrong.** I asserted the ceiling as `7` where colbert-service always returned a double. The agent dropped the double to satisfy it; I restored the double and corrected the test.
5. **Process.** The agent wrote the penalty, resolver and error change in one pass and said so.

## Slice 31c (the reindex machinery deleted; the library's index processor), merged

1. **Deleted.**
   - The threshold, timer and mint-forced reindex of the old "ontology-descriptions" ColBERT index: two processors, five helpers, three read models (including the dead `ontology-colbert-indexes`), two commands, `bootstrap-reindex!` and `preload-ontology-cache!`, and the dead index lookups.
   - Every event schema is kept, because stores hold such events.
2. **Added.** `:ontology/on-learning-change-catch-up-indexes` is the library's index processor. It is filtered to the learning ontology and catches up the description and family indexes the context defines. A search still catches up first.
3. **Live QA.** In a running orc-dev, a recorded description was indexed by the processor before the first read, read with `:freshness :available`.
4. **Inspection.**
   - The gate matches the baseline: wide 7 (identical set), oracle and goldens 246, port 25, the learning runner at 138, load, lint, poly and the spec.
   - The wide count fell by 56 assertions, from the deleted reindex tests.
   - My wide harness named the deleted test namespace and stopped at load the first time. That was a measurement fault, fixed by naming the namespace the live tests moved to.
   - Mutants: the ontology filter and the effect are killed. Ignoring the index list is equivalent in ORC, whose context defines only those two learning indexes.
5. **Tests.**
   - The reindex tests are deleted with the behaviour: the reindex processor tests, det-e2e-089 and 090, the claim-write trigger test, and the mint rebuild count.
   - The live tests are kept:
     - The four `search-descriptions` tests moved to their own namespace.
     - The RR-24 replay test keeps its replay assertions.
     - The rs5 document-collection test now reads what the description index holds.
6. **Follow-ups.** Docs are listed in slice 37. The dead rs7 metric and the bench's missing index context are listed in slice 36. orc-sessions still calls `bootstrap-reindex!`; it pins an older ORC, and its migration is slice 39.

## Slice 31d (the family search on full descriptions), merged

1. **The question, from the user:** do descriptions help the system find the fitting family in different situations? Before this slice the merge judge's meaning signal matched only each family's birth description, embedded with MiniLM.
2. **Measured first** (`prototypes/31d-family-search-measurement.md`):
   - **Convergence corpus** (8 domains, 48 queries): today's search ranked the right family first 45 times. ColBERT, on the birth description or the full one, ranked it first all 48 times.
   - **Traffic corpus** (40 domains with near neighbours, 708 queries):

     | Search | Top-1 (with reasoning at birth) | Top-1 (without reasoning at birth) | Worst rank (with reasoning) | Worst rank (without reasoning) |
     |---|---|---|---|---|
     | Today (MiniLM, birth description) | 91.8% | 90.3% | 19 | 31 |
     | Proposed (ColBERT, full description) | 97.9% | 97.3% | 6 | 3 |

     Without reasoning at birth, the proposal put every right family in the top 3.
   - **Where the gain comes from.** ColBERT carries most of it. The learned text adds more on top, most when the birth description is thin. MiniLM cannot use the learned text at all.
3. **The change.**
   - The family index is a late-interaction index over `[:description [:attributes :living-description :summary]]` of `learning:DomainFamily`, on the description model. The meaning signal is `:late-interaction`, with the 0.0 floor kept. Fusion, bounds and the proposed-family rule are unchanged.
   - orc-dev no longer loads MiniLM, and the embed-djl dependency is gone from ORC.
   - The spec's `DomainFamilyDescribesItselfFromBirth` is tended to the full description.
4. **Live QA, with real ColBERT in a running orc-dev.** A reconciliation situation first found a bakery family, whose birth text mentions "mismatches". After one reconciliation task landed on the ledger family, it found the ledger family first.
5. **Inspection.**
   - The gate matches the baseline exactly. The goldens are unchanged: the fused record's `:embedding` key is ORC's own label for its meaning list, and the word-count fake ranks the golden families as before.
   - All 4 mutants were killed: the learned field dropped, the signal back to embedding, the floor removed, and the fused weights changed.
6. **Process.** The agent re-pointed four tests, keeping their assertions, and said it did not watch red-to-green.

## Slice 31e (learning writes go to the learning ontology alone), merged

1. **The mint.**
   - `:classification/mint-domain-child` builds the same decision event and computes its learning-ontology writes. When those writes are empty, because the family already exists with its kind, label, description and link, it emits nothing.
   - That replaces the managed-graph prepare, which was the old de-duplication fence. The guard is the learning prepare's, which the classification commit already merges.
   - The managed tree-class graph is no longer written.
2. **Deleted.** The tree-class and behavioral-subtree projection processors, the inline composes-into dispatch in `consolidate-body!`, the managed-graph helpers, and two dead functions. The generic whole-tenant read API is kept. Existing managed data stays, unread.
3. **Tests.**
   - 15 files assert the same facts in the learning ontology: kinds, labels, `skos:broader`, `instanceOf`, `composesInto`/`composedOf`.
   - The projector tests are deleted with the behaviour.
   - The commit's concurrent-conflict case now uses a concurrent mint of the same family.
   - The golden harness's seed operations no longer call the projectors; the goldens are unchanged.
4. **Inspection.**
   - The gate matches the baseline: wide 7 (identical set), oracle and goldens 246, port 25, the learning runner at 138, load, lint, poly and the spec. The changed development files load.
   - All 4 mutants were killed: the fence dropped, the fence inverted, the commit's learning guard not merged, and the mint's writes left out outside a commit.
   - One finding was mine: Grain records a `:grain/tx` for an empty command, so "the second mint appends nothing" counts domain events only.
5. **For slice 33.** In a tenant not yet replayed, a mint of a family it minted before emits again, because the fence is now the learning ontology. The cutover's replay must come first, and it must be idempotent over a repeated mint.
6. **Process.** The agent did not watch the main test red, and one of its edits briefly duplicated a file; it reverted that and redid the edit.

## Main merged (PRs 50–60: the service-component restructure, strict replies, temporary-failure retries)

1. **Why.** Main moved on by 78 commits after the arc's base (`b881031a6`):
   - Add-on components no longer link ORC bricks in `:deps`, enforced by the new package-disjointness lint.
   - ColBERT's capabilities are declared as data.
   - Strict JSON-schema replies are the default, reply maps are closed, and reply values travel as plain JSON.
   - Only temporary provider failures are retried, and the agent-browser brick is retired.

   The ontology library repository did not change.
2. **Conflicts (5), resolved so that both sides' decisions hold:**
   - **ontology-service `deps.edn`:** main's add-on layout. The engine bricks are in the test alias. The library stays in `:deps`, since the lint counts only ORC bricks, and the ColBERT companion is in the test alias. The lint passes.
   - **orc-service `logic.clj` and `dsl_roundtrip_test`:** both retired researcher fields go, `:context` (D5) and `:browser-tools` (main).
   - **`scripts/lint.sh`:** both new lints run.
   - **`specs/COVERAGE.md`:** the arc's wording with main's counts.
3. **The new baseline**, measured on main itself first:
   - Main's run of the wide namespaces it shares with the arc (90) and of the port list (8) has 0 failures. The 7 and 25 failures the arc inherited are fixed on main.
   - After the merge, every measure is clean:

     | Measure | Result |
     |---|---|
     | Wide (97 namespaces) | 0 failures |
     | Port | 0 failures |
     | Oracle and goldens | 246 |
     | Learning runner | 138 tests, 0 failures |
     | Lint, poly, load | clean |
     | Spec | 12 files: 0 errors, 35 warnings, 109 info (agent-browser's spec retired with its brick) |
4. **Main's 67 changed test namespaces:** 1 failure, in `unfinished_node_trace_test` `a-cut-off-node-reports-the-budget-left-at-the-cut-off`.
   - It asserts that a starting allowance is strictly greater than the budget remaining, in milliseconds. Under load both read 59998.
   - The test passes alone, on main and on the merge, 4 of 4 each. It is a timing race in main's test, not a merge regression, and the arc does not touch trace code.

## Slice 24 (ORC's ColBERT service removed; the library's companion serves every use), merged

1. **What went.**
   - The `colbert-service` brick, the `orc-colbert` package, the `:colbert` provider, the CI step that ran the brick in its own JVM, and `specs/colbert.allium`. The library's `ColbertCompanion` specifies the companion.
   - Hybrid search's ColBERT signal, which had no production caller. A request that names ColBERT gets what it got whenever the service was absent.
   - Four development benches that measured the service's own internals.
2. **Found while planning, fixed here.**
   - **orc-dev's store id.** orc-dev's event store is in memory, but every start used one fixed store id and one persistent index directory.
     - Reproduced with two starts: the second run's search returned only its own description. A fresh store always declares the learning ontology, and that rebuilds every index, which masks the fault.
     - Fixed: each start gets its own store id and index directory, removed at stop. A configured store id or index root is used and kept.
   - **The bench runner had no index context** (the slice 36 note). It now builds orc-dev's host context through the same function, with its indexes in its own cache directory.
3. **Inspection.**
   - **Gate:** wide 0 failures (96 namespaces: the deleted seam test is gone), port 0, oracle and goldens 246, learning runner 138, main's changed namespaces 0 (65), load 0, lint, poly check, the two bb lint tests. The spec has 11 files: 0 errors, 34 warnings, 109 info.
   - **Live, on the real checkpoint:**
     - orc-dev twice: recall, the domain-penalty rerank and the query check work; the index directory is removed at stop; the second start has a new store id and finds only its own description.
     - The bench runner seeds the corpus, recalls the extraction seeds for an invoice-extraction query, and leaves nothing behind.
     - `projects/orc` resolves with no ColBERT artifact; a poly test run works on the new workspace configuration.
   - **All 10 mutants were killed:** the provider kept, the ColBERT signal kept, a `:colbert-results` key kept, the fixed store id, an owned root kept, a configured root deleted, the runner without the host context, the runner's cache directory deleted one level deep, a fixed runner store id, and runner indexes outside its cache directory.
4. **Found by the gate: the pre-commit hook suite fails on main and on the arc** (19 of 30, unrelated to this slice).
   - Its fixture repository copies a fixed list of lint scripts. Main's PR 59/60 added `lint_package_disjointness.bb` to `lint.sh` but not to the list; the arc's `lint_legacy_ontology_names.bb` (slice 22) and the alias table it reads were missing too.
   - Fixed on the arc in its own commit: the fixture copies all three. 30 of 30 pass. Main has the same failure.
5. **Process.**
   - The agent's first sed edit silently did nothing (a BSD sed pattern); it found that and redid it.
   - It ran only the one pre-commit test it changed, so it did not see the suite's pre-existing failures.
   - It re-pointed `pre_commit_test`'s renamed-service fixture from `colbert-service` to `gepa-service`, which keeps the intent.

## Slice 32 (ORC merges and deletes its own description targets), merged

1. **What was built.**
   - Two learning decisions: `:living-description/merge-targets` and `:living-description/delete-target`. Each is one commit: ORC's decision event, the library's own `:merge-concepts` or `:delete-concept`, and the claims moved or removed.
   - The claim-set version now counts merges and deletions, so a decision based on either claim set is refused.
   - The fold reads both events, and a merge is selected for either of its two targets.
2. **Found live: a target named in two forms forked its description.**
   - A UUID tree class named by the UUID's text has the same URI and event tags, but a different fold key. A merge so named "succeeded" and corrupted the survivor: claims in the wrong order, description not re-assembled, versions disagreeing with the store.
   - Fixed: a merge or deletion must name each target as its history names it, and is otherwise refused.
   - `record-claim-deltas` has accepted both forms since CC-1 and is refused there only by accident, because the fold reads version 0 while the store counts more. Left as it is: it fails safe.
3. **Inspection.**
   - **Gate:** wide 0 failures (96 namespaces), port 0, oracle and goldens 246, learning runner 138, main's changed namespaces 0, load 0 of 375, lint, poly check, pre-commit 30 of 30. The spec has 11 files: 0 errors, 34 warnings, 109 info.
   - **Live on the real checkpoint:** after a merge, the merged target's words find the survivor and never the merged target. A deletion leaves no claim concept. The string-named merge is refused.
   - **Mutants:** 11 of 13 killed by the first tests.
     - The survivor **N9**, retired claims of the merged target dropped from ORC's fold, was a real gap: the library still held them, so the read API could not tell. A new test asserts the fold agrees with the library after a merge with retired claims on both sides, and N9 is now killed.
     - **N6**, claims deleted after the target, is equivalent: the library checks exactly-once restrictions once per prepared batch, so operation order inside a batch cannot matter.
     - The identifier check's mutant is killed.
4. **For slice 33.** The replay's `description-steps` does not read merge and delete events. They can only follow the learning ontology's creation, so a cutover that replays the history recorded before that creation never meets them.
5. **Process.**
   - The agent wrote the whole design before its first run, not one test at a time, and said so. It found its own missed `target-deleted` selection on that run.
   - It overwrote the orchestrator's scratchpad load script with a narrower one; that was restored.

## Slice 33a (the per-tenant cutover), merged

1. **What was built.**
   - `learning-ontology!`, which every learning write path calls, now cuts a tenant over first. It replays, once, the learning history recorded before the learning ontology's creation, and records the marker `:living-description/learning-history-replayed`.
   - `ontology/cut-over!` lets a host do it ahead of time. `docs/ontology-separation/CUTOVER.md` is the host runbook.
   - A tenant with no earlier history gains no event.
   - Merge and delete cut over before reading their targets, and never create the ontology for a tenant with no history.
2. **Found: a regression from slice 31e.**
   - Re-minting an existing domain family appended a second `:classification/domain-child-minted` event and overwrote the family's label and birth description.
   - The managed-graph fence it replaced, `prepare-vocabulary`, retained existing concepts, so a re-mint changed nothing. In production a re-mint's birth description is freshly generated, so this fired.
   - 31e's own test used identical mint parameters and missed it. The cutover test's realistic re-mint exposed it.
   - The agent first called the failure a test bug. The old fence's code showed otherwise.
   - Fixed: a stored domain family keeps its label and birth description, which restores the old behaviour.
3. **Inspection.**
   - **Gate:** wide 0 failures, port 0, oracle and goldens 246, learning runner 138, main's changed namespaces 0, load 0 of 376, lint, poly check, pre-commit 30 of 30. The spec has 11 files: 0 errors, 34 warnings, 109 info.
   - **Live:** a durable SQLite tenant with a pre-separation history cut over in 9 batches, and every target read as the frozen fold says. After a restart, a second cutover wrote nothing and the store holds one marker.
   - **Mutants:** 8 mutants, 6 killed by the first tests.
     - **C3 (the skip of targets written after the creation dropped):** survived because the full-log replay's resume already protects a target written live, unless a merge or deletion happened after the creation, since the replay's steps ignore those. A new test covers an earlier build's merge before any cutover, and kills it.
     - **C2 (the marker written after a failed replay):** equivalent. Such a marker carries a nil batch count, which its schema rejects, so no marker is recorded and the next call resumes.
   - **Found while writing the tests:**
     - A refused merge on a new tenant created the learning ontology, which a refused decision must not record. Fixed: merge and delete call the cutover, not the creation.
     - A test of mine read the claim-set version inside a measured read window. The version's read model folds the whole history; I moved the read out.
4. **For slice 33b.** Readers see none of the history until the cutover. The two decision processes that reason over what they read must cut over before reading:
   - the consolidator, which reflects over a target's claims
   - classification, which reads descriptions before landing or minting

   The LLM consolidator's write also lacks the retry on a lost race that the other claim writers have.
5. **Process.**
   - The agent ran its tests together rather than one red at a time, and said so.
   - It wrote its mint fix before confirming the new test red, then reverted to show the red.

## Slice 33b (decisions reason over a cut-over ontology; a refused consolidation reflects once more), merged

1. **What was built.**
   - `consolidate!` and orc-service's `maybe-auto-classify-and-set-context` cut the tenant over before they read. Classification reaches it through a new `:cut-over!` ontology capability.
   - A consolidation whose write loses a race reflects once more over the fresh claim set, at most once.
2. **Found during inspection.**
   - **The failure reason was misleading.** The first cut recorded a failed cutover as a consolidation failure with `:unparseable`. That closed reason set describes a reflection call that never answered, and no reflection ran. Fixed: such a consolidation is answered by a skip whose reason, `:history-not-cut-over`, says why. The spec's `EveryConsolidationRequestYieldsAnOutcome` is tended to list it.
   - **A defect from 33a: concurrent cutovers failed.** Several decisions starting together on a tenant not yet cut over all failed but one, with a CAS conflict from a replay batch (3 of 3 runs). In orc-service that failed the researcher node. Fixed: a cutover that meets another resumes it, up to the claim-delta retry budget. The new test passed 8 of 8 runs.
   - **A minor imprecision:** a resumed cutover's `{:batches n}` can undercount the batches of the pass that conflicted.
3. **Inspection.**
   - **Gate:** wide 0 failures, port 0, oracle and goldens 246, learning runner 138, main's changed namespaces 0, load 0 of 378, lint, poly check, pre-commit 30 of 30. The spec has 11 files: 0 errors, 34 warnings, 109 info.
   - **Mutants:** all 6 killed:
     - no cutover in consolidation
     - no cutover in classification
     - no second attempt
     - a third attempt
     - concurrent cutovers not resuming
     - a failed cutover still consolidating
4. **Not exercised:** classification's handling of a cutover anomaly, which throws as a classifier exception does, so the node fails. It is rarer now, because concurrent cutovers resume.
5. **Process.**
   - My first context for the consolidation tests had no processors, so the reflection workflow's promise never resolved. pr2's tests start the registered processors for this reason.
   - The agent wrote the cutover and the retry together, not one test at a time, and said so.

## Slice 23 (S0: ORC reaches the library only through its public interface; no stored embeddings), merged

1. **What went.**
   - Every private library require: `core.graph` in three files and `core.entity-resolver` in one.
   - ORC's embed commands, its hybrid and semantic concept searches, the embedding read models, and the re-exports of library internals.
   - Event, command and query schemas nothing used.
   - Tests whose subject was a deleted mechanism, and two tests of the library's private resolver and evolver.
   - In all, 2,072 lines deleted.
2. **The S0 lint.** `scripts/lint_no_private_ontology_requires.bb` runs in `lint.sh`, and the pre-commit fixture copies it. It rejects any require, qualified symbol or keyword under `ai.obney.ontology.core`, in tests and development code too. Its three mutants are killed: a private require in source, in a test, in a development file.
3. **Inspection.**
   - **Gate:** wide 0 failures (93 namespaces), port 0, oracle and goldens 246 (identical), learning runner 138, main's changed namespaces 0, load 0 of 376, lint, poly check, pre-commit 30 of 30. The spec has 11 files: 0 errors.
   - **Live orc-dev:** recall, the domain penalty and the per-start indexes behave as before.
4. **Kept, and why.**
   - The domain penalty's DJL embedding path and its public wrappers (`embed-text`, `embed-texts-batch`, `cosine-similarity`): live, and moving in slice 23b.
   - The D6-kept field-selection helpers, and the field-analyser chain they call.
   - classify-task's `rrf-fuse`: moving in 23b.
5. **Process.**
   - The agent wrote the lint before running its test red, and proved the API tests red afterwards by stashing the source. It said both.
   - I left the repointed development probe out of the slice commit, and committed it after the merge.

## Library slice 15b (a concept carries no vector), merged

1. **What changed.**
   - Concepts carry no `:embedding` or `:embedding-model`. A request naming either is rejected by name, and legacy history is stripped on apply (projection generation 4).
   - The search's embedding signal reads only a vector index.
   - Import resolution matches by meaning through a vector index: the policy's `:index`, or the only one. A threshold with no index is rejected.
2. **Inspection.**
   - **Library:** 434 tests, 0 failures; lint 0 findings; the ledger passes (218 obligations); the `embed-djl` companion passes (15 tests).
   - **ORC built against 15b:** the full gate is identical to slice 23's (goldens 246, wide, port, the learning runner, main's changed namespaces, load, lint, poly check, pre-commit 30 of 30).
   - **Mutants:** 3 of 4 killed (a vector kept on apply, no catch-up, the first of several indexes taken). The survivor, a missing index allowed through, is equivalent: the index lookup then rejects the import naming the index.
   - **The agent's own mutants:** it found the entity-type check doubled, in the candidate filter and in the resolver, so dropping either alone survives.
3. **Not yet run:** `scripts/verify-tests.sh`, which regenerates the tracked `evidence/` files. It belongs to the library's PR-readiness slice (19).
4. **Process.** The agent applied the changes in two groups rather than one test at a time, and said so.

## ORC slice 23b (the penalty embeds through the library; the bundle fuses through the library), merged

1. **What changed.**
   - The domain penalty's embedding backend embeds through the library's `Embedder` protocol: the context's `:domain-penalty-embedder`, else the shared `embed-djl` companion, one text per call.
   - ORC's own DJL code, cosine, RRF and public `embed-text`/`embed-texts-batch`/`cosine-similarity` are gone, and ontology-service depends on the companion instead of DJL.
   - The bundle fuses through the library's `fuse` and breaks a fused tie by fit rank (new invariant `BundleLandsOnTheFusedWinner`).
2. **Measured before the change.**
   - The companion's one-text vectors are bit-identical to ORC's.
   - The library's cosine is bit-identical on every golden.
   - Neither the goldens nor any test reached `bundle-decision`'s fusion, so the two bundle tests are new preservation guards.
3. **Inspection.**
   - **Gate:** identical to slice 23's (goldens 246, wide, port, the learning runner, load 0 of 378, lint, poly check, pre-commit 30 of 30, spec 0 errors). Main's `unfinished_node_trace_test` failed once, and passed on re-run: the known millisecond race.
   - **Real-model run:** penalties identical in structure and order; 120 numbers differ by at most 1.6e-15 (the library cosine's rounding).
   - **Mutants:** 9 of 9 killed after one test was added:
     - host embedder ignored
     - blank check dropped
     - failure catch dropped
     - two texts per call
     - tie order dropped
     - fit rank reversed
     - incomparable cosine not 0.0
     - companion not shared
     - config model ignored
   - **The mutant that first survived:** "incomparable cosine not 0.0". Downstream, a nil cosine is dropped, which differs from 0.0 only when every other cosine on that side is negative, and bag-of-words vectors never are. `vectors-the-library-cannot-compare-count-as-no-similarity` now uses a zero vector and an opposite vector.
4. **Green before implementation, as guards:**
   - `a-blank-text-is-never-embedded`
   - the "fails on everything" case
   - the two bundle tests
5. **Process.** The agent wrote the change in one pass and recovered the red evidence by stashing; it said so.
6. **Pre-existing:**
   - `family_leaf_on_domain_axis_test` loads the real MiniLM model, and `learning_domain_penalty_model_test` the real ColBERT model. Both predate the slice.
   - The re-grep for slice 36b found more leftovers: `default-retrieval-config`, the unread event-set chain, the RS-7 newborn metric, and four unreferenced builder schema defs, which the builder dossier (slice 41) decides.

## ORC slice 36b (dead-code leftovers), merged
- **Deleted:**
  - the RS-7 sweep's `newborn-in-index-rate`, which could only be 0.0 since a search catches the index up, and its synthetic-record assertion
  - the unread `default-retrieval-config` map
  - the event-set chain nothing read: `concept-events`, `all-ontology-events` and the four `logic` defs behind them
- `format-context-for-llm`'s docstrings no longer cite the deleted `build-ontology-context`. The function stays until orc-sessions migrates (slice 39), because its end-to-end test calls it.
- **Kept, by earlier decision:**
  - the `get-concepts` and `get-concept` queries, which a test issues by name
  - event schemas with no writer
  - the four unreferenced "Legacy Evolutionary Builder" schema defs, left to the builder dossier (slice 41)
- **Verified:**
  - no reference to any deleted name in components, bases, development or projects
  - load 0 of 378
  - the touched tests: 34 tests, 0 failures
  - lint and poly check
- **Process.** I implemented this one myself, because it was four mechanical deletions with zero references.

## Library slice 11b (bounded paths and subgraphs), merged
1. **What it adds.**
   - `paths`: simple routes, shortest first, then in step order.
   - `subgraph`: concepts near the seeds, nearest first, with an honest `:truncated?`, plus the stored relationships among them that a followed property shows.
   - Both take exactly the steps `neighbours` and `expand` take, across permitted links too: a probe showed `expand`, `paths` and `subgraph` all reach a concept beyond another graph's own relationships, and a test now pins that agreement.
2. **Inspection.**
   - **Library:** 445 tests, 0 failures; lint 0 findings; ledger 220 obligations.
   - **Mutants:** 10 of 10 killed, after one test was added.
     - The survivor was "step order reversed within a length": no test had two routes of one length.
     - `routes-of-one-length-come-in-step-order` adds a hub, giving a second two-step route.
   - **Bounds probe** (a 25-node complete graph):
     - Toward an unreachable concept, `follow` is called 1, 26 and 603 times at depths 1–3. That growth matches the branching bound and never goes beyond the depth.
     - `:max-paths 10` stops after 11 calls.
     - All 530 routes of length 3 or less come out.
     - `subgraph` stops after one level once its cap is exceeded.
   - **Cleanup:** I removed an unused private `step-order` the agent left.
3. **Process.** The agent wrote the code in one pass and said so.
4. **Pre-existing, for slice 19.** `neighbours` returns `[]` for a missing concept, although its docstring says it returns `incorrect`. Changing it could affect ORC callers that rely on `[]`, so slice 19 decides with an ORC check.

## ORC slice 37 (living docs and skills), merged
1. **What changed.**
   - The ontology, learning, ColBERT, packaging and getting-started docs describe the separated design, and the skills point at existing roots.
   - `ONTOLOGY.md` went from 2,451 lines to about 330. Every deleted section described a removed path.
   - I rewrote `ONTOLOGY-EXTRACTION.md` myself as the boundary page; it was in neither lane.
2. **My brief stated two things that were not true. Both lanes caught them.**
   - **"ORC's classifier asks for a Partial search."** It does not: description search uses one signal, late interaction, so a partial search has nothing to keep. I corrected the preservation ledger and logged the classifier's behaviour on a failed signal for the end-of-arc grill (DECISIONS).
   - **"An authored `:context` is dropped."** Slice 35 removed every reader, so it has no effect and no longer switches auto-classify off. I corrected `RLM-GUIDE.md`'s sentence.
3. **Inspection.**
   - **Examples checked against the source:** return shapes, index definitions, search result records, `directory-index-store`'s argument.
   - **One example was wrong:** it closed the embedder it handed to the context. Fixed.
   - **Removals checked:** the cold-start description generation and the 0.2 confidence floor that `LIVING-DESCRIPTIONS.md` dropped exist nowhere in the source.
   - **Checklist items beyond the brief:** Lane B deleted 082 (tree profiles and learned rules) and 117 (the retired service's atomic rebuild). Both features are gone.
   - **Tests that read the docs:** 19 tests, 0 failures (RR-25 documentation truth, RR-29, RR-32 and the OOD stress test); the service-components lint test passes.
   - **Full gate, identical counts:** focus 120 tests, wide, port, goldens, the learning runner, main's changed namespaces, load, lint, poly check, pre-commit 30 of 30, spec 0 errors.
4. **Left as history:** ADR bodies, PRDs, issues, the build timeline, `docs/archived/` and `docs/FUTURE-VISION.md`.

## Library slice 09b (equivalences), merged
1. **What it adds.**
   - Equivalent classes and properties: the same instances and relationships for every read and every rule. The two closure walks follow equivalence both ways.
   - Declarations the graph or the schema contradicts are rejected.
   - `owl:sameAs` is transitive by default and never merges.
2. **A gap in my brief, found by the agent.** Default predicate policies are merged in on every replay, so every recorded graph, not only new ones, reads `owl:sameAs` as transitive, and old class declarations read back `:equivalent-to []`.
   - Reducer output for existing history changed, so I raised `projection-generation` to 5 and pinned it in a test. A persistent read cache an earlier library wrote would otherwise disagree with a fresh replay.
   - The change only shapes reads: a transitive same-as read becomes allowed.
3. **Inspection.**
   - **Library:** 455 tests, 0 failures; lint; ledger 223.
   - **Mutants:** 9 of 9 killed, after one test was added.
     - The survivor was "the whole-graph check skipped on a class declaration". The existing declaration check looks only up the new class's superclasses.
     - The missed case: `Tome` equivalent to `Book` and disjoint with `Novel`, a subclass of `Book`, would put every novel in two disjoint classes. That case is now tested.
   - **The agent's concurrency test:** two writers of equivalent functional properties, on the memory and SQLite stores, in both write orders. It kills both footprint mutants (refinements, generalisations).
   - **Existing tests:** the agent added only the new key to five exact expectations: `:equivalent-to []`, and `owl:sameAs`'s `:transitive? true`.
4. **Process.** The agent wrote the design in one pass, between an all-red and an all-green run, and said so.
5. **Cost note.** The equivalence step scans every declaration, so `refinements` is quadratic in registered properties. That is acceptable at schema sizes; a reverse index is the fix if it matters.

## Library slice 12b (recipes), merged
- **Recipes in place of new search API.** Multi-ontology search needs no new search surface: `fuse` identifies items by graph and URI, so a host searches each graph and fuses. The usage guide gains four recipes:
  - several graphs at once
  - graph context for a model, from a search plus `subgraph`
  - a host ranking blended into a search
  - explaining a hit, by signal scores and `paths`
- **The promoted helpers** this slice also named (`fuse`, `bm25-scores`, `cosine-similarity`) landed in 12a, and ORC uses them since 23b.
- **The test runs every recipe block as written.** It was red without the section and green with it; I first saw the red after writing the docs. Its one failure on the first run was my own expectation, nested one level too shallow.
- **Library:** 456 tests, 0 failures.

## ORC slice 40a (E7 without export), merged
- **What E7 lands.** The evolutionary builder's real landed graph B (701 concepts and 992 relationships from three sources; the builder branch's `EB12` artifact, fixture `components/ontology-service/test/e7/`) lands through the library's public API:
  - in one prepared batch with its model-authored predicates and entity-type classes
  - with the builder's host event in the same append, under the batch's guard
  - a pass whose guard is stale (a concurrent writer changed an imported concept) lands nothing
  - caller-chosen identifiers make two tenants' landings identical, export checksum included
  - re-landing with `:keep` keeps the stored labels, and the conflict report names exactly the five relabelled concepts
  - `:fail` refuses and names them
  - relationship metadata updates in place, and a retracted identifier is never reused
- **Shape adaptations the host makes,** recorded for the dossier:
  - **Parents:** the builder holds `:broader` as a set, and the library takes a vector of parents.
  - **Entity type:** the landed graph carries no entity type, so the harness reads it from the canonical URI's first segment.
  - **Confidence class:** an edge's confidence class goes into relationship metadata.
  - **Nil attributes:** the library accepts nil attribute values (395 in the graph).
- **Not covered here:** export fidelity, slice 14.

## ORC slice 41 (the builder port dossier), written
- **`BUILDER-PORT.md`** frames the builder as a separate project. It holds:
  - the S01–S21 surface map, each surface marked library or builder-app
  - the builder-need-to-library-API table
  - the mapping from EIS (the builder's embed-and-index step) to library indexes
  - the S19 sandbox tools and S20 orientation card rewrite
  - every `:ontology/*` name of the builder, with an `:evolution/*` replacement
  - the merge strategy, dead code, tests to port, risks, and the vanished-concept removal follow-on
- **What the dossier found that changes the port's size:**
  - Local `main` is stale. `origin/main` is 473 commits past the builder's last merge and renamed the bricks.
  - 20 of the 28 `orc-service` files the builder changed are absent on this branch.
  - The sandbox has no extra-bindings seam for the builder's ontology tools (checked: `build-sci-context` and `build-rlm-context` take tool names and a tool-call function only).
  - Three engine functions the builder calls are gone.
- **Library gaps that block parts of the port:**
  - symmetric and inverse can be set only at registration
  - no chain axioms
  - attribute union by key stays in the host
  - export fidelity is pending its encoding decision
  - RDF import is N-Triples only
  - no ontology header fields (version, licence, creator)
  - no per-signal cap in search
- **Correction.** My research notes listed one legacy-builder test as a Turtle round-trip test; the dossier corrected it.

## Library slice 19a (PR readiness, before export fidelity), merged
- **`verify-tests.sh` passes end to end,** re-run independently:
  - ledger 223
  - the coverage checker's five regressions detected
  - Allium 0 errors and 0 findings
  - 456 library tests; the companions' 31 and 15
  - the 500-trial property campaign
  - mutation audit 12 of 12
- **The four new mutants,** each killed by an existing test:
  - a footprint guard that sees no overlap
  - a guard merge that keeps one guard
  - a write-once rule that never binds
  - an index checkpoint that moves backwards
- **Three latent faults the full verification exposed:**
  1. **The documented audit command no longer loaded** the tests it audits, because the SQLite store is only in the test alias. It now runs through an `:audit` alias.
  2. **The coverage checker's regression copy omitted the companions' tests,** which the ledger maps.
  3. **The 500-trial property campaign failed.** Its independent model predated the import-redirect rule (slice 07, D3): an import naming a renamed URI lands on the survivor. The model now follows the documented redirects; its comparison with the library is unchanged.
- **`neighbours` now rejects a missing concept,** as its docstring always said. ORC never calls it.
- **Usage guide:** sections on prepared batches and merged guards, import options, search signals, indexes and the companions. Every example ran except the two companion ones, which download models.
- **Companion coordinates:** the library documents `ai.obney/embed-djl` and `ai.obney/colbert`. ORC's deps use other names; the release slice aligns them (issue 44).

## ORC slice 42a (E4 and the orc-ontology-graph skill), merged
- **E4 runs a real sheet through ORC's full path** (`sheet/build-workflow!`, `sheet/execute`), with the model faked at the router: a code node searches a custom workshop graph and an LLM node answers.
  - The code node combines lexical and embedding search with traversal over `shop:partOf` (refined by `shop:fastenedTo`) and the symmetric `shop:compatibleWith`, fused with `fuse`.
  - The concept reachable only through `shop:compatibleWith` (the riser block) reaches the model's prompt.
  - A missing index fails the node naming the embedding signal; a partial search succeeds and records the failed signal.
  - Mutants: walking `skos:broader` instead of the custom predicates (5 failures), swallowing the anomaly (4), failing instead of partial (4 and 3).
- **Live QA** (`ORC_OPENROUTER_E2E_TESTS=true`, the real `embed-djl` embedder, OpenRouter): the real model answered from the context and named the riser block; live provenance asserted; 5 tests and 42 assertions passed.
- **A code node's context carries the host's keys** (`:ontology/store-id`, `:ontology/index-store`, `:ontology/indexes`, `:event-store`, `:tenant-id`); a test pins it. It was green before implementation, as expected for existing behaviour.
- **Library behaviour worth knowing,** now in the skill:
  - The embedding signal ranks every index entry, zero similarity included, so a fused search fills `:limit` with filler. Nodes take a small limit or filter by `:signal-scores`.
  - The overlap lexical scorer counts stopwords.
- **The skill:** `SKILL.md` plus four references (code-node search, indexes and embedders, learning consumers, testing). I corrected one sentence that said the library has a single public namespace.
- **Refreshed skills:** pattern reuse and the REPL researcher no longer treat an authored `:context` as configuration, and use the learning-judges switch's current name.

## ORC slice 42b (real-task validation of the orc-ontology-graph skill), merged
- **What was asked.** A fresh agent with only the skill built a kitchen-substitution tree:
  - a recipe graph with `kitchen:usedIn`, its refinement `kitchen:foldedInto` and the symmetric `kitchen:substitutesFor`
  - a code node (lexical search, `subgraph` over the custom predicates, `fuse`)
  - an LLM node
  - a test through ORC's real sheet path
- **The result.** The ingredient reachable only through `kitchen:substitutesFor` reached the model's prompt.
  - Its test fails when the walk drops that predicate (mutation checked).
  - It never needed the E4 test to finish.
  - The test stays as `kitchen_validation_test.clj`; I re-ran it with E4: 6 tests, 0 failures.
- **Gaps it found, now fixed in the skill:**
  - no require block, and no word on where the library comes from
  - no build-a-graph snippet
  - the render and unwrap helpers were described but not shown
  - **one misleading statement:** `get-concept-map` keys hold the graph's UUID, not the string id the graph was created with, so a render keyed by the caller's id finds blank labels
  - no warning that the default lexical matching counts every shared word; `:lexical-method :bm25` is now named
  - how to read a recorded request, and `:max-retries 0` for fakes

## Slice 43 dry run: `poly test :all-bricks`
- **First run.** Every project before `orc-ontology` passed: `orc`, where 544 namespaces ran, including all 116 ontology namespaces; then `orc-evaluation`, `orc-gepa` and `orc-mcp-sheet-builder`. In `orc-ontology`, `cc22b_bounded_inference_query_test` errored three times: "libtokenizers.dylib already loaded in another classloader". poly stops at the first failing project.
- **Root cause.**
  - poly runs every project in one JVM, each in its own classloader, and a JNI library loads into one classloader only.
  - ontology-service's tests ran in both the aggregate `orc` project and `orc-ontology`, and its companions load DJL's native tokenizer.
  - Before the arc the ontology's embedding code swallowed this failure: a false green already recorded during the JVM-ColBERT work. The library companions fail loudly, so the arc surfaced it.
- **Fix,** following the precedent set for `orc-colbert`: `workspace.edn` gives `orc-ontology` an empty test include. ontology-service's tests run once, in the aggregate project, where every one of them passed; no coverage is lost.
- **Second run** (`orc-ontology` and `orc-service`): 269 namespaces, 0 failures, poly exit 0.
- **Result.** The all-bricks suite is green. The input-identity contract failure noted on the port does not occur.

## ORC slices 36c and 36d (dead add-on mechanisms; no library re-exports)
- **36c:**
  - The add-on package overlap rule is gone from `lint_package_disjointness.bb`. The add-on component rule stays, and still derives the six add-on components.
  - The integrations brick no longer loads a declared `integration-capabilities` map. Its only test, the fixture test of that map, is gone.
- **36d:** ORC's ontology interface no longer re-exports the library's graph functions (14 names). Their unused logic backers are gone: broader concepts, statistics, the concept-map export path, the unscoped `get-concept-by-uri`.
  - Every caller uses `ai.obney.ontology.interface` directly: dev scripts, benches, two test namespaces, and the living docs.
  - **One deliberate keep:** the classifier's walk-down reaches `get-narrower-concepts` through the `:ontology` capability of that name, which now points at the logic function, unchanged. The five tests that replaced it with `with-redefs` replace the logic function instead.
  - **Behaviour that left with the re-exports:**
    - an unscoped URI lookup that returned nil when two graphs shared the URI (the library requires the graph)
    - ORC's own Turtle export
    - The tests now assert the ambiguity through `get-concepts`, and the export through the library's `export-snapshot`.
- **Also removed, by me:**
  - ORC's concept-to-Turtle serializer and `validate-turtle`, which only tests and docs reached once ORC's export was gone
  - their two tests, and the docs' mentions
- **Pre-existing, not caused here:** `development/src/rs_p1_coverage_probe.clj` fails to load. Its expected "old contract" text stopped matching the reranker instruction at commit `b881031a6`, from the main merge. My earlier load checks never covered `development/src`. It is a stale development probe.

## Library slices 10c and 10d (URI-stable classes; changeable predicate characteristics), merged
- **10c:** `:uri-stable?` forbids rename for every writer and closes the class-change escape, while merge and delete stay allowed. An identity-stable instance is never renamed either.
- **10d:** `update-predicate!` changes the symmetric, inverse, hierarchical and cross-ontology settings, checked over the whole graph.
  - The schema check gained two named violations: a cross-graph link of a property that is no longer cross-ontology, and a hierarchy cycle.
  - **A latent gap the agent found:** a predicate-updated event never moved the hierarchy index, which only reads healed because read-side projection re-indexes. `update-policy` now re-indexes.
- **Projection generation.** The agent raised the wrong knob: the read-model version, which lint forbids. Class declarations are stored with `:uri-stable?`, so reducer output for existing history changed. I raised `projection-generation` to 6 and pinned it with a test.
- **Inspection:**
  - **Mutants:** 7 of 7 killed (rename not refused, class-change escape open, merge refused too, subclass not bound, cross-ontology breaks unchecked, hierarchy not re-indexed, cycles unchecked).
  - **Library:** 465 tests, 0 failures; lint; ledger 224.
- **Existing tests updated for the decided contract:**
  - declaration maps gain `:uri-stable? false`
  - "symmetric is rejected" became "symmetric succeeds"
  - the batch-rejection example now uses an unregistered inverse
- **Housekeeping:** the 10cd agent left a stash in the library repository; I verified it matched the committed slice and dropped it. Later briefs forbid `git stash`.

## Library slices 11c and 18e (activation-ranked subgraphs; annotating rerankers), merged
- **18e:**
  - A reranker's ranked entries may carry `:annotations`, returned as `:rerank-annotations`.
  - `:excluded` URIs leave the results.
  - Malformed annotations or exclusions, or a URI both ranked and excluded, fail the rerank.
- **11c:** `subgraph :rank :activation` keeps the most strongly activated concepts. It reuses `expand`'s spreading activation, so its order (activation, then identity) is `expand`'s.
- **My test had a wrong expectation.** It expected the seed before a neighbour of equal activation (1.0). The rule I wrote breaks ties by identity, as `expand` does, and the agent stopped and reported the contradiction instead of bending the code. I corrected the expectation, which keeps the exact order the rule states.
- **Inspection:**
  - **Mutants:** 7 of 7 killed (annotations not attached, exclusion ignored, annotation shape unchecked, ranked-and-excluded allowed, activation ignored, scores missing, truncation unreported).
  - **Library:** 471 tests, 0 failures; lint; ledger 224.

## ORC slices 31f and 25b (retrieval-failure deferral; URI-stable learning targets)
- **31f:**
  - `classify-task` and `classify-behaviors` catch only a failed retrieval signal of description search: an `ex-info` whose data is the library's anomaly, with `:cognitect.anomalies/fault` and `:signal :late-interaction`.
  - On that failure they return an uncertain result with `:retrieval-failure {:signal :message}`, before any domain-child or gate step.
  - The wedge records the deferral with `:fallback-source :retrieval-failure` (added to both enums, additively), and its reasoning names the signal and the cause.
  - Any other exception still throws, and a missing index keeps its cold path.
- **25b:**
  - The five description-target classes are declared `:uri-stable? true`. Domain families, a subclass of tree classes, are bound by the rule too.
  - ORC's `merge-targets` and `delete-target` still work.
  - Only `ensure-learning-ontology!` creates the schema, writing it only when absent. A learning ontology created before this change would not gain the flag; none exists, because the arc is unreleased.
- **A stale test, root-caused.**
  - **The symptom:** `classifier-test/concurrent-assignment-contenders-have-one-occurrence-winner` failed in about a third of runs after this change, with both contenders succeeding but one event recorded.
  - **The cause:**
    - The test synchronises two contenders by intercepting a read whose types are exactly `#{:classification/task-classified}`.
    - Since the D10 rename (slice 22, commit `367788046`), `assign-task-class` reads `(names/name-types :classification/task-classified)`, which includes the legacy name. The interception never fired.
    - Since then the test has silently relied on timing: the second contender sometimes read the winner and became a successful no-op.
    - The invariant (one occurrence) always held; the test's contention proof did not.
  - **The fix:** intercept any read whose types include `:classification/task-classified`. Then 10 of 10 runs pass, with the compare-and-set rejecting exactly one contender.
  - The other exact type-set interceptions in the suite use event types the rename did not touch.

## ORC slice 42c (`tree-reranker`)
- **What it does.** `ai.obney.orc.ontology.interface/tree-reranker` turns any ORC tree into a library reranker, from explicit pointers into the tree's declared blackboard contract.
  - At construction it reads the declared Malli schemas and refuses a mismatch, naming the role, key and field.
  - On a rerank it runs the tree through the engine path ontology-service already uses for its own sheets.
  - The judgments are ranked by score (ties keep the tree's order). Unfit candidates are excluded, and the other declared judgment fields return as annotations.
  - A run that does not succeed, or a judgment that breaks the contract, is a failed rerank.
- **Mutants:** 6 of 6 killed after one test was added (exclusion ignored, annotations dropped, score type unchecked, exclusion type unchecked, lowest score first, failed run treated as success).
- **The survivor was "failed run treated as success".** A failed run's outputs are usually empty, so the judgment check backstopped it. `a-tree-that-fails-after-judging-fails-the-rerank` covers a tree that writes valid judgments and then fails, where only the status check stands.
- **Spec:** a new guarantee, `AnyTreeCanRerank`, in ORC's spec.
- **Skill:** `orc-ontology-graph` gains a tree-rerankers reference.

## Slice 43: whole-spec weed of ORC (check mode), first pass
A read-only review compared every recently changed construct of `specs/ontology.allium`, the learning-judge switch in `specs/evaluation.allium` and the classification commit in `specs/orc-service.allium` with the code. I re-checked each divergence in the code before acting.
- **Code bug: StaleDecisionsAreRefused failed for consolidation.**
  - **The cause:** `consolidate-claims-once!` read the claims before its model reflection, but `record-claim-deltas!` read the claim-set version at dispatch. A claim decision landing during the reflection was folded into the version, so stale deltas were accepted and the consolidation never ran once more. The late read predates the arc.
  - **The red test:** `a-claim-decision-during-the-reflection-makes-the-consolidation-reflect-once-more`, where the reflection stub commits a decision while it thinks.
  - **The fix:** slice 43a.
- **Spec bug: DecisionAndKnowledgeCommitTogether over-claimed.** It said a minted family and its birth claims are always one decision. ORC's own spec keeps a researcher that opts out of checkpointing on separate, ordered dispatches (ExplicitOptOutPreservesCompatibility, ClassificationEffectsCommitAsOneBoundedSet). Behaviour preserved; the spec scopes the single decision to checkpointed campaigns.
- **Spec bug: DomainFamilyMergeIsJudged's candidate count.** The judge sees at most `merge_candidate_count` families from the nearest entries of a bounded neighbourhood (four times the count), as before the arc. Behaviour preserved; the wording says so.
- **Spec omission:** the researcher's classification thresholds (0.7 tree class, 0.6 behaviors, overridable per researcher) are now in the classifier config.
- **Stale open question: ConsolidationPolicy.enabled.** Its explanation named the retired judge-runtime gate. It now says what is true: nothing reads the flag, retrieval is per researcher, and the evaluation switch gates only default judges' attachment. **Still open.** The user reports that another lane is aligning consolidation with its intent, which may settle this; this arc leaves the flag alone.
- **Not a divergence:**
  - The bundle winner under an exact tie on both fit and match depends on candidate identity; the spec does not cover full ties.
  - The schemas `:ontology/mint-reindex-forced` and `:ontology/reindex-config-set` were kept on purpose in slice 31c, because stores hold such events.
- **Not determined by this pass:** older claim-lifecycle, harvest and evidence rules. The final weed covers them.
- **My mis-step:** I ran the red test while the library 14a agent's JVMs were running, against the one-JVM-at-a-time rule. I added an assertion that the concurrent decision landed, so a failed injection cannot fake the red. Re-run alone, the decision landed and the test was still red on the missing refusal and the missing second reflection.

## Library slice 14a (lossless export and round trip)
- **Result:** library merge `8e1a23c` (slice commit `c619336`): 479 tests, lint clean, ledger 225 mapped, spec 0 errors.
- **The agent's first round was green, but my inspection found three defects against LosslessExport.** Each was confirmed red by a test I wrote, then fixed:
  - **The import of an export was not atomic.** The schema was dispatched as separate commands before the data, so a refused contribution left classes and policies behind. A pinned `:expected-revision` was checked once up front and then dropped. The agent claimed atomicity needed a larger change; the library's own staging already batches schema and contributions. The fix: one `:ontology/import-export` command, giving one append, one guard and the caller's revision.
  - **A concept with no entity type returned as "Concept".** The contribution default applied to exports too. The fix: an internal flag only the export path sets; foreign imports are unchanged.
  - **Raw statements could be absorbed.** A statement the library did not understand, on a predicate under the base IRI or in the library namespace, came back as an attribute or a library field. The fix: the exporter writes such statements in a raw form on a content-derived IRI. Its rule is the reader's own definitions of what each kind of subject consumes, shared by reader and writer, so the next slice cannot make them drift.
- **Spec tended:** LosslessExport now covers raw statements, and states that a statement is its parts, so an absent part and an empty part are the same statement. The library stores both shapes depending on the import path, and I kept that.
- **Mutants:** 11 of 11 killed after one more test and a fuller fixture. Four survived at first because the fixture had no URI-stable class, no explicitly false rule and no value an export cannot write exactly.
- **Process notes:** the agent did not work test by test in rounds 1 and 2. Three existing tests now compare exports without random identifiers, keeping the triple count.
- **ORC:** E7 and the deterministic-ontology test pass against the merged library.

## ORC slice 43a (a consolidation carries the claim-set version it reasoned over)
- **The fix:**
  - `record-claim-deltas!` takes the version from its caller and no longer reads it at dispatch.
  - `consolidate-claims-once!` and the legacy-body backfill read the version before their claims.
  - `record-claim-deltas-with-retry!` reads the version before the claims, too.
- **Why the version is read first:** a decision landing between the two reads can only make the write stale. That errs toward a second reflection, never toward accepting deltas over a claim set the writer never saw.
- **Mutant "version read at dispatch":** killed by `a-claim-decision-during-the-reflection-makes-the-consolidation-reflect-once-more`.
- **Not testable by the test:** swapping the read order inside one attempt. The window is between two adjacent reads; the order is defensive.

## Library slice 14b (labels and comments in other languages, annotations, header fields, prefixes, Turtle)
- **Result:** library merge `83e8473` (slice commit `df95780`): 492 tests, lint clean, ledger 235 mapped, spec 0 errors.
- **What it adds:**
  - Concepts hold `:labels` and `:comments` (language tag to text), `:see-also` and `:is-defined-by`.
  - Ontologies hold `:version`, `:license`, `:creator` and `:prefixes`.
  - Compact names whose prefix is declared export in its namespace and read back compact. `dcterms` joins the standard prefixes.
  - `export-turtle` renders the same statements as Turtle.
  - Malformed tags and prefixes, and redeclared standard prefixes, are refused by name on every write path.
- **Byte comparison:** the agent compared 14a's lossless fixture before and after. Its export is identical apart from the random identifiers, which differ per run.
- **The agent added one rule, kept and tended into the spec:** an export that would write two names of one kind at one IRI (possible with overlapping namespaces) is refused, naming them. Before, the two would silently merge on import.
- **Also tended:** changing the prefixes replaces the whole map.
- **Mutants:** 12 of 12 killed (labels, comment tags, see-also order, prefix expansion, tag and prefix validation, license IRI, Turtle abbreviation and declarations, header prefixes, is-defined-by names, same-IRI refusal). Three are killed only by the agent's own edge tests, now mapped in the ledger.
- **Projection generation:** not bumped. Only new events carry the new fields, so older cached projections stay correct.
- **Process note:** the agent did not work test by test; the six tests went green together.
- **Behaviour note:** statements a foreign import stored that the reader now consumes are written in the raw form, so they return as the same statements: annotations, tagged comments and header fields.

## ORC slice 40b (E7's export half)
- `the-landed-graph-returns-from-an-export-unchanged` checks that the builder's real landed graph (701 concepts, 992 relationships from three sources) exports with every value written exactly. Imported into a fresh ontology with the same header, it must reproduce every concept (identifier, entity type, attributes), every relationship (identifier and confidence class), the predicates and the classes, and a second export must be identical.
- Result: green in the ORC gate (focus run 185 tests, 0 failures), against the library at `83e8473`.

## Library slice 19b (final verification)
- **Result:** library merge `7911906` (slice commit `8410346`).
- **`verify-tests.sh` passes end to end:**
  - ledger 235 mapped;
  - the coverage checker detects its planted regressions;
  - Allium 0 errors, 0 findings;
  - 492 library tests; the companions' 31 and 15;
  - the 500-trial property campaign;
  - mutation audit 17 of 17.
- **Lint:** 0 findings in 176 files.
- **The audit's five new export mutants,** each detected: raw statements written plain, declared prefixes ignored, language tags unchecked, names at one IRI merged, Turtle abbreviating a local part it cannot write.
- **Docs:** the usage guide now documents `update-ontology!` (header fields, prefixes replaced whole) and the public ranking helpers `fuse`, `bm25-scores` and `cosine-similarity`.
- **My mis-step:** my first background run reported exit 0, but the script had not run. It is not executable (exit 126), and my trailing `echo` masked it. I re-ran it under `bash`.

## Slice 43 weed pass 2
- **ORC spec tended:**
  - DomainChildIdentityIsStable names the most recent `family_label_list_bound` families.
  - DomainFamilyDescribesItselfFromBirth has no slots.
  - `proposed_family` depends on coverage.
  - MintDomainFamily records `entity_type: "learning:DomainFamily"`.
  - MintNovelBehavior takes `BehaviorMintRequested(tree_class, behavior_body, provenance)`, requires provenance and starts with no supporting evidence.
  - ClassificationEffectsCommitAsOneBoundedSet states the non-checkpointed order: a plain fresh mint's capture follows the assignment and the domain-axis deferral.
  - Spec check after the tends: 0 errors, 34 warnings, 109 info.
- **Kept behaviour:** the domain-family label list is bounded at 50. At larger scale the oldest families drop out of the classifier's view. This is a scale limit, recorded here and not changed in this arc.
- **ORC code, for slice 43b:** `existing-domain-labels` in ontology-service `queries.clj` catches every exception and returns an empty list. A failed read looks like "no families". It is older than this arc; 43b logs the failure.
- **Library findings, for slice 43c:**
  - (claimed, to prove red first) a relationship created on `skos:narrower` may skip the hierarchy validation that its `skos:broader` form gets. The affected-key computation uses the raw edge key while the candidate edges are canonical.
  - `export-turtle` is defined twice in the public interface.
  - a search's `:weights` accepts keys that name no signal.
  - docstring and usage drift: the violations list, catch-up wording, `:ttl-output` and `:checksum` naming, and the footprint description in `grain/prepare`.

## Slice 43 integrated gate: `poly test :all-bricks`
- **Scope:** the arc after 43a, 40b, the weed-2 tends and the library at `7911906`. Five projects: `orc`, `orc-evaluation`, `orc-gepa`, `orc-mcp-sheet-builder` and `orc-service`.
- **Result:** every test passed except one, `new-jvm-reconstructs-original-pending-callable-without-prefix-replay` (`recoverable_generated_function_cold_test`) in the `orc-service` project. poly exit 1.
- **Cause:** the test starts a fresh recovery JVM and gives it 90 seconds. In the failing run the worker printed only its logging start-up lines, then nothing for 90 seconds, and never opened its store. At that time the machine's load average was 48 on 14 cores and 21.2 of 22.5 GB swap was in use, from other sessions' JVMs.
- **Evidence it is load, not code:**
  - the same test passed in the same run's `orc` project; its recovery worker took about 10 seconds;
  - run alone on the `orc-service` project's own dependencies, it passes (27 assertions); its recovery worker took 18 seconds;
  - this arc does not change the test or the recovery worker; the last commits to them come from main.
- **Kept as is:** the 90-second cold-start budget is main's. It is sensitive to machine load. It is not an arc defect, so it is not changed here.
- **My mis-step:** the background task reported exit 0 because my trailing `echo` ran last. The log's own `allbricks exit 1` line is the result.

## Library slice 43c (weed fixes)
- **Result:** slice commit `f34ab2b`, library merge `7674c6e`.
- **The `skos:narrower` bypass was real.** Before the fix, in all three cases the broader form was refused and the narrower form was recorded (the revision advanced): a link that closes a cycle, a link to a missing concept, and a hierarchy link into another ontology.
  - **Cause:** `affected-relationship-keys` used the raw event's edge key. `put-edge` stores a narrower link as its broader form, so the lookup missed, and validation, the hierarchy-cycle probe and the footprint all skipped it.
  - **Fix:** the key is taken from `state/canonical-edge`, the function `put-edge` uses. Every predicate whose stored form differs is covered, and no predicate list is written.
- **Unknown weight keys:** `search` refuses a `:weights` key that names no signal, naming it. The agent first wrote the four signal names out a third time in `operations.clj`. On my redirect, the check moved to the `search` boundary next to the `:signals` check, reusing `search-signals`, and the schema's `:weights` keys became `::api/search-signal`.
- **Docs:** `export-turtle` is defined once. The docstrings and the usage guide state the violation rules, catch-up writes, `:ttl-output` and `:checksum`, and the whole-ontology guards as the code does. I checked that `:checksum` is the SHA-256 of the `:ttl-output` text.
- **Checks:**
  - mutants N1 (narrower validated raw), W1 (unknown keys allowed) and W2 (weight check skipped): each caught;
  - `verify-tests.sh` passes: 495 tests; companions 31 and 15; the 500-trial property campaign; mutation audit 17 of 17; ledger 235 mapped; Allium 0 errors;
  - lint: 0 findings in 178 files.
- **Gate harness failure:** the first `verify-tests.sh` run failed in the ColBERT companion's `the-core-library-carries-no-onnx-runtime`. That test runs `clojure -Spath`, and tools.deps crashed inside Maven's `DefaultModelValidator` (`HashMap$Node cannot be cast to HashMap$TreeNode`): two threads writing one `HashMap` during parallel resolution. 43c touches no companion or deps file; the same command then passed three times, and the full re-run passed.
- **Agent mis-steps (disclosed):** it skipped re-running the weights test red. It did not verify the checksum wording (I did).
- **My mis-step:** one throwaway stderr file went to `/tmp` instead of the scratchpad. It was deleted.

## E11: evaluation loads without ontology on the classpath
- **The test:** `loads_without_ontology_test` starts a JVM whose classpath is the test's own, minus every root that provides an ORC ontology or library namespace (found by content, not by name). In that JVM:
  - neither ontology namespace is on the classpath;
  - all 10 evaluation namespaces load;
  - a REPL researcher node has no default judges with the switch off and the five default judges with it on.
- **It passed on its first working run.** The guard E11 targeted was removed in slice 20, so this is a durable proof, not a fix. My first run failed on two mistakes in my own test: the child JVM lacked the `--add-opens` flags LMDB needs, and I had guessed a namespace count. I replaced the count with a check that evaluation's interface namespace is in the list.
- **Not vacuous:** mutant N1 (the filter removes nothing) is caught by the absence check; mutant N2 (an evaluation namespace requires ORC's ontology interface) is caught because the child fails to load.

## ORC slice 43b (a failed domain-family read is logged)
- `apply-rerank` logs `:ai.obney.orc.ontology.interface/domain-families-read-failed` with the query and the error when reading the tenant's domain families fails. The rerank still runs with no labels, as before. Whether that failure should count as a failed rerank is open for the user (DECISIONS, "Open for the user").
- **Checks:** red before (the three log assertions), green after; re-run by me with E11 (2 tests, 12 assertions); mutants "no log" and "no error pair" each caught; lint exit 0.
- **Found while preparing E1:** five development live-verify scripts and the bench runner filter the store on legacy names, so since the rename they find nothing. The legacy-name lint reads only `components/*/src` and `bases/*/src`. Slice 43d extends it to development code and fixes the 76 findings; recorded results under `development/bench/ood-stress-results/` keep their names.

## ORC slice 43d (development code uses the mechanism names)
- The legacy-name lint reads `development/src/` and `development/bench/` code. Recorded results under `development/bench/ood-stress-results/` are data and stay as recorded.
- 84 findings in 15 files are fixed. The agent found four bench files beyond the brief's table (8 findings). Event filters use `orc/name-types`, comparisons `orc/same-name?`, groupings `orc/canonical-name`; sent commands use the new names, each registered in ontology-service.
- **Checks (mine):**
  - the lint test is green: 6 tests, 11 assertions;
  - the lint checks 441 files clean;
  - a legacy literal planted in a development script is reported, and a recorded result file is not selected;
  - all 15 changed namespaces load in one JVM.
- **Not checked:** the scripts' live experiments were not run (they call real models). The two unmapped `anti-recency` events in `gap6_live_verify` keep their names; the agent's bulk replace briefly wrapped them in `name-types` and reverted that.

## E1 live: researcher self-learning with a real model
- **Setup:** orc-dev, in-memory store, `google/gemini-3-flash-preview` through OpenRouter. Each run is a recursive, checkpointed REPL researcher with `:auto-classify? true`. The script wraps `es/append` to record the event types of every append, and reads the learning ontology through the library's public API.
- **Tree-class path:**
  - A 16-week marathon plan, on an empty tenant, is a fresh mint. Its birth claim, the decision, the injection record, two learning concepts (tree class and claim) and their link land in **one append**.
  - A 12-week half-marathon plan with the same instruction lands on that class (confidence 1.0), found through the library's description index: the self-learning step.
  - A sourdough-scaling task is a fresh mint (confidence 0.15), again mint and birth claim in one append.
- **Domain-family path** (the domain written in each instruction):
  - The half-marathon plan is judged a partial fit of the marathon class and mints the domain family "running-training-plan" under it.
  - A bar-exam study plan considers that family, rejects it (different subject matter) and mints "bar-exam-study-plan".
  - Each family mint lands in **one append** with its birth claims, the decision, the injection record, and three concepts and three relationships in the learning ontology.
- **Researcher outcomes are the model's:** some runs ended at the iteration limit or the 30-call budget. The classification and learning writes were complete in every run.
- **Observed for the consolidation lane:** a REPL researcher run appended `:living-description/consolidation-requested`. Whether it should, under the user's intent (researchers consolidate only with the learning setting on), is the other lane's fix, to be carried here.
- **My mis-steps:**
  - My first script registered no model provider, so every researcher run failed at once. Live test helpers register OpenRouter under both addressing forms; the script now does the same.
  - My first domain attempt put the domain only in the task input. The classifier's signature is built from the node's instruction, so every run read as a verbatim match. That was my experiment design, not ORC.

## Intermittent "CAS failed" in one live researcher run (root cause found later, below)
- **What happened:** one of 25 marathon first runs failed with the run error `"CAS failed"`. Its classification commit and learning writes had been accepted. The refused append was not captured: the script recorded only learning appends then.
- **The hunt:** 22 instrumented reruns, then 10 with every refused append and every rejected command recorded, did not reproduce it.
- **What is refused in successful runs:**
  - in every run, `store-execution-trace` and `refresh-execution-trace`: duplicate trace creation, refused by design;
  - sometimes `complete-researcher-effect` and `complete-node-execution` (a conflict on completion means another writer holds the terminal fact, and is not a failure);
  - `reserve-provider-call`, `emit-tick-completed` and `cancel-tick` in a run that exhausted its budget.
- **Code reading:** each path that turns a refusal into a run error either ignores conflicts or uses its own message ("Researcher provider outcome lost ownership", "Completion rejected: ..."). None explains a bare "CAS failed" with an accepted commit.
- **Scope:** this arc changes none of the researcher's effect, lifecycle, budget or trace code (checked against the merge-base `bc8cbe90c`). It is recorded as main's, unreproduced.
- **Root cause (found by the parity harness, on main `bc8cbe90c`):** replaying recorded model answers answers every call at once. The race then fired in 8 of 20 four-researcher replays of main, and in none of 23 of the branch. On the branch, `start-work!`, `reservation-decision` and both reservation functions are byte-identical to main, and `execute-repl-researcher-node` changes only the classification key's name (D5). So the race is still present on the branch, and the difference is most likely timing (not verified). The diagnostics recorded every refused append and every provider-call reservation decision that is not `:admit`. In the failing run:
  1. A checkpointed researcher's Phase 2 child tree completes.
  2. Two executions of the same researcher node start within 74 µs. Each appends a `:sheet/node-execution-started` event before it claims the frontier.
  3. One claims the frontier (epoch 5). The other's `:rlm/researcher-frontier-claimed` append is refused (`todo_processors.clj:6121`, via `start-work!`), but its node start stays in the history.
  4. The winner reserves its next provider call. `reservation-decision` (`logic.clj:9536`) validates the reservation's `node-start-id` against the node's latest start, which is now the loser's. It decides `:rejected`.
  5. `reserve-durable-provider-call-or-cancel!` (`todo_processors.clj:4997`) returns the bare conflict, the run fails with `"CAS failed"`, and the researcher fails though it owns the frontier.
  - A milder form: the loser's combined append of the iteration record, resume state and node start is refused. The run succeeds, but the researcher continues from saved state, its next prompt lists one iteration reasoning fewer, and the run takes a different path.
  - Not yet identified: which two deliveries start the two executions.
- **Scope:** the code is orc-service's checkpointed researcher and provider budget, which the separation does not change. The branch has the same race. The parity harness discards a run in which the race fires, and lists it.
- **Also seen (main's orc-dev):** after `dev/stop!`, node work from the stopped instance kept running. Its `complete-node-execution` and `fail-node-execution` faulted with "Environment has already been closed" during the next instance's run. orc-dev's stop does not wait for in-flight node work.

## Integrated ORC gate after 43b, 43c, 43d and E11
- Against the library at `7674c6e`. Every step matches the previous gate:
  - lint exit 0, with the legacy-name lint checking 441 files;
  - the lint script tests and the 30 pre-commit tests pass; poly check exit 0;
  - focused set 208 tests, 0 failures (it now includes the 43b, E11 and switch tests);
  - 0 of 386 namespaces fail to load;
  - wide 93 namespaces, port 8, arc 246, r29b 138 tests, main-changed 64 namespaces: 0 failures each;
  - spec check 0 errors, 34 warnings, 109 info.
- The missing namespaces reported by the wide and main-changed runners are the same as before: test namespaces deleted earlier in the arc.

## Behaviour parity: main against the branch, tier 1
The question: does every part of ORC that used the ontology behave the same as a consumer of the library? The harness runs the same real scenario on main (`bc8cbe90c`, the merge base) and on the branch, with the same recorded model answers, and compares everything observable. The harness lives in the session scratchpad (`parity/`); its method is below.

**Method:**
- **Record.** Every ORC model call goes through `litellm.router/completion`, so the harness records requests and answers there. The scenario runs on main with gemini-3-flash-preview (researchers and reranker) and gemini-2.5-flash (judges).
- **Converge.** A replay answers instantly, so it can take a path the live run did not (a live call that timed out and was re-sent, for one). Extend mode replays what it can and asks the model only for unrecorded requests. Main is extended until a clean run makes no live call.
- **Clean runs.** A run in which the checkpointed-researcher race fires (above) is discarded and rerun. Every discarded run is kept with its evidence.
- **Match.** A replayed request must equal a recorded one after masking. Each masking rule is justified by a main-against-main run, where the text differed between two runs of the same code: uuids, ISO times, the provider `:timeout` (time left in the run's budget), `:orc/idempotency-key` (ORC's own `stable-options` drops both), each emitted tree's run time, and every `*-ms` number. A live answer passes through EDN before ORC sees it, as a replayed one does: a live JSON parse gives Integers where EDN gives Longs, and ORC's trace printing treats them differently.
- **Compare.** Per step, ORC's own events as multisets. Uuids are masked, except the driver's tick and sheet ids. Times, sha256 identities and `*-ms` numbers are masked. Grain's infrastructure events, ORC's asynchronously built execution traces and timer-driven recovery scans are left out. The learned state is compared target by target through ORC's ontology interface: `get-description`, `get-claims`, `get-retired-claims`, `get-enforcing-claims`, `get-claim-set-version`, `get-description-history` and `existing-domain-families`. Name-based uuids (v3/v5, such as minted class ids) are kept there, so identity is compared too.

**Scenario (tier 1):** the seed corpus; learning judges on; tree-class consolidation threshold 3; four recursive, checkpointed researchers with `:auto-classify? true` (a marathon plan, a half-marathon plan, a sourdough scale-up, a 10 km plan).

**Control.** Two clean replays of main, and a clean extend run, are identical: every prompt matched (0 misses in 55 calls), every ORC event per step matched, the outputs matched, and every target's learned state and the families matched. The only difference is the count of main's own library `concept-created` events in setup (41 against 40). That count comes from main's managed-graph projection, which the branch removes.

**Result.** The branch's clean replay against main's:
- Every one of the branch's 55 model requests equals one of main's. The one extra rule, ignoring a description-search row's rank number, later proved to be noise, because main varies it between its own runs (tier 2b). These prompts carry everything the learning system feeds a model: the injected Living Descriptions, the classifier and reranker candidates, and the judges' inputs.
- Every step's ORC events and outputs are equal, and every target's learned state and the families are equal.
- Set aside as classified differences, with counts: main's ColBERT index builds, reindex configuration and forced reindexes (D11); the learning-judges switch recorded under `:evaluation/*` (D10); claim ids, which the branch computes before commit and carries in the decision event (D2); and the birth description on the family mint event (D11, slice 30c).
- Library events differ by design: the learning ontology replaces the two managed graphs (D2, D12).
- Covered: classification (a deferral, two fresh mints, a landing on an earlier class), two domain-family births, birth and campaign claims, emitted-tree enrichment, the injection of learned descriptions into later prompts, and the learning judges.
- Not covered by tier 1: consolidation (no class reached 3 occurrences), harvest, wholesale descriptions, and agent-minted behaviours. Tier 2 covers them.

**Differences found, each analysed:**
1. **Tie order in description search.** The seed corpus records each tree-class seed twice, as `:tree-fingerprint` and `:tree-class`, with identical text. The two copies therefore score identically. Main lists the fingerprint copy first; the branch lists the class copy first.
   - Everything else is equal. A search probe over the seeded store (`search-descriptions`, k 60, three queries) returns the same documents with the same scores in the same order on both sides.
   - The effect: the reranker sees a tree class's rank number one lower.
   - Main's order came from read-model map iteration in its index rebuild (`collect-current-descriptions`), not from a decision.
   - Production loads no seed corpus, and different texts do not tie exactly.
   - Main's own tie order also differs between runs (tier 2b), so this is not a branch change.
2. **Within-run enrichment timing.** After a researcher's Phase 2 tree completes, enrichment records the tree as a strength claim in a background processor. The researcher's next iteration re-reads the class description for its prompt. Nothing orders the two; main's claim usually lands first.
   - Measured on main: the claim at 246–257 ms after the tree completes, the next prompt's description reads at 264–270 ms.
   - Measured on the branch: the claim at 261–278 ms, the reads at 262–275 ms.
   - Outcome: the next prompt lacked the strength in 1 of 8 main runs and 6 of 8 branch runs. The branch's enrichment write path, from the tree completing to the claim landing, takes about 20 ms longer.
   - The learned end state is the same.
   - Open for the user, with a recommendation: make the ordering a guarantee (the researcher's resume after its tree waits for that tree's enrichment decision), rather than speed the write back under main's margin.
3. **Iteration-reasoning count.** After a failed tree attempt, a prompt lists one or two iteration reasonings, depending on whether the researcher continues in memory or resumes from saved state. Both sides show it (main in 2 of 5 runs). It is recorded as main's timing nondeterminism.

**My mistakes in this work, corrected:**
- My first duplicate check hashed the entry number and thread name with the request, and reported no duplicates where there were some.
- My first comparison labelled uuids by order of first appearance. One extra event shifted every later label. Replaced by masking plus kept name-based ids.
- A tracer of mine called `swap!` on a Var instead of its atom. Every claim and tree-completion append then threw after it succeeded, which broke enrichment in six runs. Those runs are discarded, and the instrumentation now swallows its own faults.

## Behaviour parity, tier 2b: wholesale descriptions
- **Scenario:** the seed corpus; no researchers and no judges; node-type and node-instance consolidation thresholds 3; one ordinary single-`:llm` workflow run six times on one sheet. The only executions are the summary node and the consolidator's own reflection runs, in sequence, so a consolidation's evidence is deterministic.
- **Converge and control:** main needed no live call once one more noise rule was added (`total-duration` and every number under a `*duration*` key, a sum of wall-clock durations in the consolidator's aggregate metrics; main against main differed, 56 against 3). Two clean replays of main agree on every prompt, ORC event, output and target. The one difference is main's own ColBERT index-build event, which snapshots descriptions asynchronously.
- **Result:** the branch's first replay matched every prompt. Every step's ORC events, every output and every target's learned state equal main's. These include the node-type `:leaf` description, the summary node's node-instance description and the reflection runs' own descriptions. Set aside, as in tier 1: main's index builds and reindex events (D11).
- **Why a separate scenario:** with node thresholds lowered while researchers run, main consolidates the `:leaf` node type over its recent executions, which include parallel judge and reranker runs. Their completion order differs between runs, so main does not converge against itself there. This is the internal-workflow consolidation the other lane's consolidation-intent fix removes.
- **Also found:** a description-search row's rank among exactly tied documents differs between two runs of main itself (same score 452.6029380033786, rank 20 against 19). The rank number is now a noise rule, and the tie-order question in DECISIONS needs no decision.

## Behaviour parity, tier 2a: consolidation, harvest, emitted-tree descriptions, judges off
- **Scenario:** the seed corpus; learning judges on; tree-class consolidation threshold 3; eight recursive, checkpointed researchers on running plans and recipe scale-ups.
  - Step 5 is the third landing on one class, so consolidation and harvest fire.
  - Before step 13 the tree-fingerprint threshold drops to 1, so each emitted tree is consolidated, with parent and behaviour inference.
  - Before step 15 the learning judges are switched off.
- **Test settings,** identical on both sides: the harvest gate at 3 occurrences, windows 3, floors 0.4. On these tasks the heuristic-structural judge scores 0.42 and grounding 0.25–0.5 on every run, so the 0.75 floors never open the gate (main's first pass).
- **Synchronizations S1 and S2** (PARITY.md) enforce the order main usually achieves between enrichment and the next prompt, and between corroboration and harvest. In the final branch run S1 waited 5 times in 8 completions and S2 7 times in 7 occurrences, with no timeout. Main waited 0 and 1–2 times.
- **Control:** two clean replays of main agree except in steps 13 and 15. There main takes one of two paths, both recorded and both matched request for request: 218 or 268 events in step 13.

**Result (branch with slice 43e, against main replay B, which took the same path):**
- Every one of the branch's model requests matched one of main's, on its first clean run.
- Every step's ORC events and outputs are equal, every learned target is equal, and the families are equal.
- **What this covers:**
  - the tree-class consolidation request, and its failure (main's own, below);
  - the harvested behaviour and its body;
  - the emitted-tree consolidation requests, and their failures;
  - the run with the judges off, which records no judge events.
- **Set aside,** as in tier 1: main's index builds and forced reindexes (D11), the judge switch's names (D10), claim ids (D2), and the family mint's birth description (D11).

**A regression found and fixed (slice 43e, 76be2395f):**
- Before the fix, two equally supported strengths of one class were listed in a different order on the branch.
- Both sides break support ties by claim identity. Main's identities were time-ordered; the separation's name-based identities were not.
- The order is load-bearing: the reranker sees the first three claims.
- New claim identities are now version 7 layout UUIDs (DECISIONS: D2 refinement). After the fix the tier 2a comparison shows no difference.

**Found in main by this tier (both sides behave alike):**
- **Tree-class consolidation fails in this scenario.** The consolidator's reflection workflow cannot start: its `:recent-events` input fails ORC's durable-value check (`unsupported-durable-type`, `:sheet/execution-value-written`). Something in the evidence is not a value ORC can store. The offending path is not yet located.
- **Emitted-tree consolidation fails too,** with "Input identity cannot be represented losslessly".
- **Living Descriptions grow only through claims recorded outside consolidation:** birth claims, campaign claims, enrichment and corroboration. Consolidation proposes nothing here.
- **Model-made keys reach claims as keywords with spaces.** A claim's `:pattern-outputs` held such a keyword; it prints in a form that does not read back.
- **Harvest and corroboration race.** Both react to the same occurrence event. The harvested behaviour copies the class description, so the winner changes what is copied (a strength's confidence of 0.40 against 0.50). Main usually corroborates first; the branch usually harvests first.

**Corrections to my own harness, made during this tier:**
- **Answer selection.** When several recorded answers share a request (30 such requests), the replay used to prefer the one whose ids fitted its running id map. That choice depended on the order parallel calls were answered. It now takes the first unused answer by recording position.
- **The learned-state comparison merged targets.** It masked every version 4 or 7 uuid in target keys. The seed corpus's fixed ids look like version 4, so those targets merged into one key and only one was compared. Target ids are now compared as they are, and the key also names the id's type. Tiers 1 and 2b were re-compared: tier 2b is unchanged, and tier 1 is unchanged except for the read below.
- **One real difference this exposed:** a learning read with the string form of a uuid target id (`"00000000-c1c1-…"` instead of `#uuid "…"`) returns the target's description on the branch and nothing on main (9 such reads in tier 1, 13 in tier 2a). The string forms come from workflow values (reranker candidate metadata after a JSON round trip). No exercised path reads that way: every prompt matched.

## Integrated ORC gate after slice 43e
Every step matches the previous gate:
- lint and the script tests;
- `poly check`;
- the focused set: 208 tests, 1145 assertions, 0 failures;
- 0 of 386 namespaces fail to load;
- wide: 93 namespaces, 5358 assertions;
- port: 8 namespaces, 1437 assertions;
- arc: 246 assertions;
- main-changed: 64 namespaces, 4419 assertions;
- spec: 0 errors, 34 warnings, 109 info.

The r29b set grows by slice 43e's two tests, to 140 tests and 2455 assertions, all passing.

## The branch's claim-write cost (lib 43g, ORC 43h)
- **Measured** (`prototypes/parity/claim_write_bench.clj`): one `record-claim-deltas` per claim, on one seeded tree class, orc-dev in-memory store, median ms.

| | First claim | Claims 1–80 | Claims 81–160 |
|---|---|---|---|
| Main | 1.6 | 0.3 | 0.3 |
| Branch before 43h | 22 | 24 | 65 |
| Branch after 43h | 19 | 13.5 | 37 |

- **Profile before 43h:** about 80% of the time was in `read-representation`'s one library point read per claim (`get-concept-by-uri` → `point-state`, each rebuilding the ontology's policy state).
- **After 43h:**
  - The claims are read in one `get-concepts :uris` read. A decision now makes the same number of point reads at 4 claims and at 17 (5 against 18 before).
  - About two thirds of the time is in that batch read. Its projection is keyed by the set of URIs, which changes with every decision, so each decision replays all the target's claim events.
  - A decision still does work proportional to the target's claim set. Each decision re-assembles the derived Living Description, which needs every claim, and diffs the full claim set against what is stored.
  - Main does none of this when it writes. It folds claims when a description is read, with a cache.
- **Open for the user:** closing the rest of the gap means writing a decision from its delta and ORC's own cached fold, with deterministic library identifiers, instead of reading back the whole claim set. That changes how D2's derived field is maintained.

## Integrated ORC gate after 43g and 43h
Against the library at `d145fbf`, every step matches the previous gate:
- lint and the script tests;
- `poly check`;
- the focused set: 208 tests, 1145 assertions;
- 0 of 386 namespaces fail to load;
- wide: 93 namespaces, 5358 assertions;
- port: 8 namespaces, 1437 assertions;
- arc: 246 assertions;
- main-changed: 64 namespaces, 4419 assertions;
- spec: 0 errors, 34 warnings, 109 info.

The r29b set holds 43h's test too: 141 tests, 2457 assertions, 0 failures.

## The test-oracle audit: what main's removed tests guarded
- **Method:** every deftest on main (`bc8cbe90c`) that the branch removed (216) was classified by reading both sides and the library's tests. Modified test files were diffed after mapping the D10 names back, so only non-rename changes remained.
- **Result:** 125 removed by a recorded decision (D1, D5, D6, D7, D10, D11, slice 23, the end-of-arc grill), 37 renamed, 36 moved to the library, 11 unclear, 7 lost. A sample of the moved and renamed targets was checked by name.
- **The 7 lost, restored in `domain_penalty_real_encoder_test`:**
  - On the real encoder, the domain penalty separates the force-fit probe set (margin above 0.01) from three clean sets (below 0.005), and the order holds at the shipped 464 rows.
  - The shipped 464 rows fit the measured p50 production query (439 word pieces), for the description index and the domain penalty.
  - The penalty rerank keeps the top k, and returns every document when k exceeds them.
  - Normalizing without a ceiling, and reading a ceiling from results that carry no report, log the value taken.
  - Each restored test fails under a mutant of the behaviour it guards (k removed, either log removed, 400 rows, inverted scores).
- **The 11 unclear:**
  - Truncation on the audit events: the events left with the colbert commands (D1), which no production path sent. The rerank function's truncation report is kept, and `the-rerank-result-reports-whether-the-query-was-truncated` asserts it. Recorded in BEHAVIOR-PRESERVATION.
  - Legacy, foreign or unreadable index directories (7 tests): the library never reads another format and builds a fresh index (D11). Recorded in BEHAVIOR-PRESERVATION.
  - `validate-turtle`: removed against its brief. Open for the user (DECISIONS).
- **Weakened assertions found and restored:**
  - `det-e2e-085` tested a UUID's own string form. It again tests an arbitrary string id, which the library maps to its name-based UUID as main did.
  - The companion's exact truncation boundary (main's `truncation-boundary-is-exact`) gains a library test, `truncation-starts-one-row-past-the-limit`.

## Defect found: a claim decision's batch read fills the read cache (introduced by lib 43g and ORC 43h)
- **Symptom:** on one tree class, 160 claim decisions through the real `record-claim-deltas` command on an in-memory store. From decision 152 on, every decision fails: "Environment mapsize reached (-30792)". The cache is Grain's LMDB store at its 10 MB default, which orc-dev also uses (no `:map-size` is configured).
- **Measured cause:** each decision writes one new cache entry, `ontology-projections/:ontology.graph/concepts-by-key/<digest>`, and its size grows by about 860 bytes per claim (8,148 bytes at decision 10, 51,093 at decision 60). The total crosses 10 MB at about decision 150.
- **Why:** `get-concepts :uris` (lib `state/concepts-state`) projects the named concepts under a cache name that digests the exact query list (`projection/project`). Each decision adds one claim, so each decision reads under a new name: it misses the cache, replays every claim's events from the store, and stores a new entry holding all of them. Time per decision grows with the claim set; cache storage grows with its square.
- **Write-cost breakdown, measured in process (in-memory store, one target; median ms per decision, inclusive):**

| | claims 1–80 | claims 81–160 |
|---|---|---|
| whole decision | 19.2 | 34.6 |
| `read-representation` | 9.4 | 24.0 |
| of which `get-concepts :uris` | 8.5 | 22.0 |
| event-store reads (all) | 7.2 | 17.8 |
| `prepare` | 6.8 | 5.4 |
| ORC fold (`decision-values`) | 1.1 | 3.9 |
| append | 0.8 | 0.7 |

- The append itself is constant. No decision met a guard conflict. The cost is the read-back before the write: the batch read above, and by design (D2) the re-derivation of the Living Description from the whole claim set.
- Before 43h, each claim had its own stable point-read cache name, so storage grew with the claim count, not its square. 43h traded that for one read per decision without noticing the cache name.
- Scripts and their outputs: `prototypes/write-cost/` (`claim_decision_breakdown`, `claim_decision_cache_writes`; run with `clojure -M:dev:test <script>`). The earlier orc-dev measurement is `prototypes/parity/claim_write_bench.clj`.

## Lib slice 43i: a batch concept read keeps a stable cache name (merged, lib fb01744)
- **The fix:** `get-concepts` and `get-concept-map` with `:uris` compose the read from each named concept's own projection, whose cache name follows the concept alone, and apply the ontology's policies once. Each concept's projection keeps only that concept and its incident edges, and every edge change is tagged with both endpoints, so the composed state equals one projection over all the streams.
- **Red, then green** (`concepts_by_uri_cache_test`, sixty reads, each naming one more concept): 381,432 bytes written and 1,889 events read back (61 stored) before; within the bounds after.
- **ORC claim decisions on 43i** (in process, in-memory store, one target, median ms): 13.5 for claims 1–80 and 25.5 for claims 81–160 (19.2 and 34.6 before). All 160 decisions succeed; before, decision 152 on failed with the cache full.
- **What 43i does not solve:** each named concept's projection checks the store for new events separately, so one batch read makes about one store call per named concept. Compared on SQLite, median per read (store calls):

| design | extra concepts | reads 1–80 | reads 81–160 |
|---|---|---|---|
| per concept (43i) | 0 | 6.4 ms (42) | 12.8 ms (122) |
| one whole-ontology projection, selected | 0 | 0.6 ms (3) | 0.9 ms (3) |
| per concept (43i) | 2,000 | 6.3 ms (42) | 13.0 ms (122) |
| whole-ontology | 2,000 | 1.8 ms (3) | 2.2 ms (3) |
| per concept (43i) | 20,000 | 23.9 ms (42) | 30.5 ms (122) |
| whole-ontology | 20,000 | 14.5 ms (3) | 14.3 ms (3) |

  The whole-ontology design makes constant store calls but grows with the graph, which BoundedReads rules out. Neither is bounded in both dimensions; the next design is open for the user.
- **Focused runs:** lib `concepts-by-uri-cache-test`, `concepts-by-uri-test`, `projection-generation-test`, `bounded-reads-more-test` pass. `bounded-reads-test` failed one write-cost assertion in 1 of 3 runs on 43i (ratio 2.01, allowed 2.0) and passed 2 of 2 on the base. `concepts-state` has one caller, `get-concepts :uris`; no write path reaches it, so the write assertion cannot depend on this change. The machine was shared with other projects' JVMs. ORC's focused learning set on the merged library: 75 tests, 762 assertions, 0 failures.

## Lib slice 43j: a read checks the store once; the schema check asks by type (merged, lib d22ccbe)
- **The change:** a batch read of named concepts selects from the ontology's one read model (`graph-state`) and applies its policies from the same state. The schema check of a point read asks for schema events by type instead of filtering the ontology-wide tag by type. No Grain change.
- **Red, then green on all three stores** (`one_check_per_read_test`, run on in-memory, SQLite and a Postgres 17 container): store calls per read ran 2, 3, … 41 before, and are constant after.
- **Measured** (median per read and store calls, before → after; library `evidence/43j/`):

| store | extra concepts | batch, reads 81–160 | point read |
|---|---|---|---|
| in-memory | 20,000 | 10.1 ms, 122.5 calls → 0.39 ms, 2 calls | 0.27 → 0.28 ms |
| SQLite | 20,000 | 13.2 ms, 122.5 calls → 0.51 ms, 2 calls | 0.51 → 0.37 ms |
| Postgres | 20,000 | 167.5 ms, 122.5 calls → 2.49 ms, 2 calls | 4.43 → 2.67 ms |

- In the scenario that exposed the SQLite scan (an old schema behind 20,000 later events, a write before every read), a batch read is 0.93 ms with 2 store calls (14.7 ms before).
- **Memory:** the ontology's read model holds about 1.5 KB per concept: 28.6 MB at 20,000 concepts, 87.7 MB at 59,000.
- **Verification:** the full library suite with Postgres, 502 tests and 3,118 assertions, 0 failures; mutants 17 of 17; obligations pass. The structural test now asserts the decided reads: the concept's own tagged stream, plus the tenant's schema events asked by type.
- **ORC on the merged library:** focused learning set 93 tests, 886 assertions, 0 failures. A claim decision takes 7.4 ms (claims 1–80) and 11.3 ms (81–160), from 19.2 and 34.6 before 43i. Every decision succeeds.
- **Found while inspecting: Grain's in-process cache sorts itself on every insert once full.** `l1_cache.clj` `put-entry!` sorts every entry by last access to evict the oldest whenever the cache holds more than 10,000 entries. The library's per-concept point projections are one entry per concept read, so at 20,000 concepts with writes between reads a point read takes 5.5 ms, almost all in that sort (8,000 concepts: 0.37 ms). This predates 43j. Open for the user.

## Found by O6's live gate: an agent-minted behaviour is not found by description search
- `det-e2e-102` on this branch: a live researcher's `mint-behavior!` is recorded (`:classification/behavioral-subtree-minted`) and `get-description` returns the behaviour's summary, but `search-descriptions` with `:granularity :behavioral-subtree` returns nothing, even after a 60-second wait. `classify-behaviors` then finds no candidate. Main passes this gate.
- First, the gate itself was blind: it waited for `:ontology/behavioral-subtree-minted`, which this branch emits as `:classification/behavioral-subtree-minted`. 53 test files still name renamed events (slice O9).
- Agent-minted behaviours were the one learning path the parity runs never exercised. Root cause and fix: slice O10.

## The bounded-reads timing test is flaky on the base too
`bounded-reads-test` times reads of under half a millisecond (a "large" graph of 84 events in memory). Run back to back, it failed 2 of 6 runs on the library base and 2 of 11 on 43k, each time on a different assertion, including a write test 43k does not touch. Measured per read, 43k does no work that grows with the graph (one store call for a point read where the base makes two). Recorded as a pre-existing flaky test.

## Slice O10's root cause: the live test context, not the product
- A minted behaviour is found by description search once the host defines the description index. The separation moved that index into the host's context (orc-dev's `ontology-host-context`); the live test context had none, so search returned nothing, which is the decided behaviour without an index. Main's live test passed because its search went through the ColBERT service's own index. orc-dev is ORC's only base, so production is unaffected. Live test contexts now get the indexes as orc-dev builds them, and `det-e2e-102` passes live (the minted behaviour ranks first; the reranker answered).
- Composing O3 with O10 found a real defect: the sandbox's `mint-behavior!` sent its command with a bare context (no `:cache`), and O3's write path reads Grain read models, so the mint failed (`KVStore get!` on nil). Fixed: the command context carries the host's cache.

## C0: main's four bugs on the consolidation redesign's head (15c9ecdad), live
- **Resume race (bug 1): present,** in 2 of 4 runs of tier 2a (step r1-marathon fails with "CAS failed"; 2 rejected provider-call reservations; the node holds three `node-execution-started`). Nondeterministic.
- **Tree-class consolidation (bug 2): present.** The reflection workflow starts and fails 4 times ("Failed Schema Validation" on `:sheet/execution-value-written` at `:recent-events`). Exact cause: `[:recent-events i :researcher-iterations]` is a `clojure.lang.PersistentVector$ChunkedSeq`, a lazy seq, which the durable-value check rejects (vectors, sets and lists only).
- **Emitted-tree consolidation (bug 3): present.** "Input identity cannot be represented losslessly" on the reflect node, 4 attempts. Exact cause: `[:recent-events 0 :total-usage :by-node]` is a map keyed by vectors (`[{:type :leaf :node-id #uuid …}]`); SIO's input identity accepts only keyword or string keys.
- **Spaced key in a claim (bug 4): not observed,** but both consolidations that would feed it failed first.
- The redesign does not fix bugs 2 and 3; the fixes follow the consolidation port (decision 12).

## The library's certainty-pass slices, integrated (lib caa1b51)
Lib slices 43i to 43o are merged: a stable batch-read cache (43i); one check per read and a schema check by type (43j); point reads from the ontology's one read model (43k); named concepts across graphs, ordering and limit, relationships of several concepts (43l); search `:classes` and graph-signal options, `get-concepts` `:classes` (43m); a generic `score-texts` (43n); host-defined index kinds and an index-entries read (43o). The full verification of the merged branch, with Postgres: 528 tests, 3,374 assertions, 0 failures; both companion suites; the 500-trial property campaign; mutants 17 of 17; obligations pass (512 referenced tests).

## The two ordering guarantees (O8)
- **The wait works on the production path.** Grain's tenant poller runs each tenant-and-processor pair as its own task on a shared pool, so the enrichment processor runs while a researcher's handler waits. The guarantee does not rely on the test harness's pubsub transport.
- **Where no ontology processors run, a researcher waits the full bound** (3 s by default, `[:rlm :timeouts :enrichment-ms]`) after each Phase-2 tree whose class has something to record. Production and orc-dev always run them; the integrated gate measures the test-suite effect.
- **Corroboration is not idempotent per occurrence (pre-existing, unchanged).** A re-delivered occurrence (a crash before the batch checkpoint) corroborates twice. The separate processor it replaces had the same exposure.
- **Enrichment against corroboration stays unordered (pre-existing).** Corroboration reinforces only an existing shape claim and does nothing when the enrichment's claim has not landed yet. The researcher's wait narrows this; it is not proven closed.

## O5's two deferred items
- **Nearest families** needed a floor and a window per signal that `search` lacked; library slice 43q adds them (`:min-scores`, `:windows`), and `score-texts` reports `:query-rows`, which removes the domain penalty's model wrapper.
- **Description search narrowing** changes results in the under-fetch case and the old goldens' ranks: decision 14, open for the user.

## A native LMDB crash, seen once (unreproduced)
- During port slice S0, one combined test run crashed the JVM inside LMDB's `mdb_txn_end`, partway through `scripted-provider-strict-test`. The crash log was not kept.
- The same seven namespaces then passed in five further runs (two by the slice's agent, three by me), with no crash.
- Not root-caused. A crash in `mdb_txn_end` usually means a transaction ended after its environment closed, for example a cache stopped at test teardown while another thread still used it. That is a hypothesis to check if it recurs, not a finding. The integrated gate watches for `hs_err_pid*.log` files.

## Found while porting the consolidation redesign
- **A run started without inputs dropped its options (main and the source too).** `:sheet/tick-tree`'s branch for nil inputs wrote a start event without `:options`, so an assessment or optimization origin, or any other run option, was lost for that run and its children. Fixed in port slice S1, test first (`run_origin_without_inputs_test`). Every current caller passes inputs, so nothing hit it yet. The same fix suits main and the redesign branch.
- **The learning gate's new counters would collide with existing crossings (the source does not handle it).** A threshold request is fenced by a crossing identity built from the target and `(quot total threshold)`. LD-1's counters start at zero, so an existing target whose old counter reached crossing N would be refused until its new total passed (N+1) × threshold: at threshold 10, a target with 500 old completions would not consolidate for 510 relevant events. Port slice S2 gives the new counter's crossings their own identity and proves it on an existing-tenant history. The same fix suits the redesign branch.
- **The learning gate adds a topic to an existing processor, not a new processor.** Grain's poller reads a processor's topics after its checkpoint, so judge scores recorded before deployment never count. A new processor would have started from the beginning of history.
- **`judges-are-behaviours-test` fails in a combined run, on this branch's head before S3 too.** Run with eight other consolidation and judge namespaces in one JVM, `a-band-answered-as-marker-text-is-read-as-the-integer-band` fails 3 assertions; alone it passes (19 tests). S3's agent reproduced the same 3 failures on an unmodified worktree at the head. A cross-namespace interaction, not root-caused yet; the integrated gate examines it.

## Bug 1, the resume race: the source of the duplicate (fixed)
- **The second execution came from the recovery scan, not a duplicate delivery.** A checkpointed researcher's successor start was recorded without a lease. Recovery treats a lease-less researcher start as expired, so a scan in the quantum's first 30 seconds (before the first renewal) started a duplicate. It happens on the production transport: through Grain's tenant poller with the scan forced, 23 of 24 researchers failed with "CAS failed"; without the scan, or with the fix, 0 of 24. The tenant poller showed no duplicate delivery.
- **Fix:** the quantum's worker leases its successor start (the spec's `OwnedWorkIsNotAbandoned` already required it), and a campaign reservation is admitted for any start recorded for its execution, since the ownership epoch fences a stale owner. Removing the production lease makes the new queued-start test fail.
- **Follow-up (bug 1b):** the command leases only when asked, so a sender without the flag could still record a lease-less start; bug 1b makes the lease unconditional and moves the tests that relied on immediate recovery onto the injected clock.
- **Not reproduced:** the milder form (a refused commit costing the owner an iteration's reasoning); its new test was green before the fix and is kept as a guard.

## Found while porting tree summaries (S5)
- **The description index rebuilds once for a host that keeps its index files.** Its definition now names the classes it covers instead of the description-target class, so tree summaries (class `learning:Workflow`) stay out of description search. The library keys an index directory by its definition, so the next catch-up builds a fresh index; rows are reused by text only within one index. Documented in CUTOVER.md, with catching up at deploy.
- **Two concurrent first tree summaries on a tenant whose learning ontology predates the class** both declare it; the whole-ontology guard refuses the second, which returns a conflict with no retry. It can happen once per tenant; not tested.
- **The write-cost test in `learning_write_from_delta_test` asserted a timing ratio** (claims 41–80 against 1–40, bound 1.3) and failed once at 1.307 under load on unchanged code. O3b replaces it with counted work.

## Bugs 2, 3 and 4: the consolidation inputs
- **Bug 2, exact cause:** the tree-class fact builder bound its researcher iterations with `(seq (mapv :iteration-record …))`; `seq` of a vector is a `ChunkedSeq`, which the durable-value check rejects. The builder binds the vector. No other fact field has the defect.
- **Bug 3, exact cause:** `:total-usage :by-node` on `:sheet/rlm-tree-execution-completed` is keyed by node-path vectors, and the consolidation facts passed it through unchanged; SIO's input identity refuses the keys. It also hit tree-class facts, through the joined execution. The facts now carry it as a vector of `{:node … :usage …}` entries; the recorded event is unchanged. A test proves the facts of all five target types are representable.
- **The durable-value boundary stays strict.** It deliberately refuses unrealised lazy data (a test asserts it), and realising a value to store it would change value writing; fixing the producer was enough.
- **Bug 4 is not where the first brief looked.** Consolidator claim operations cannot carry such a key: claim validation rejects unknown keys, on main too. The parity recording shows the real values: the REPL researcher's node-type description held strengths with `:pattern-outputs [:scaled quantities (g)]` beside prose `:recommended-pattern`s. Those fields are meant to be derived from a pattern that parses (RR-22); here they are model-authored, because the whole-body reply contract offers them as keyword vectors. Being fixed at that contract.

## orc-skills still carries commit pins outside this arc's scope
Eight statements in `orc-skills` (in `orc-runtime-bootstrap/references/concurrent-serving.md`, `orc-compose-specialists/references/authored-controller.md`, `orc-observe-debug/SKILL.md`, `orc-blackboard-contracts/SKILL.md`, `orc-judges/references/gepa-readiness.md`, `orc-model-sio/SKILL.md` twice, `orc-model-sio/references/structured-contract-repairs.md`) frame facts as "at merged ORC `250de6e6…`" or "source review establishes". Skills state what ORC does in present tense, without pins. They are unrelated to the ontology work and were left as they are; the four lines this arc touched are rewritten. Raised for the user.
- S7a carried two provider claims from the redesign's docs without verifying them here: how Haiku 5.5 answers in marker and function modes, and Anthropic's limit of 16 union fields in strict mode.

## The first live run of the merged port (tier 2a, extend mode)
- **Bugs 1, 2 and 4 are gone live.** `r1-marathon` succeeds with no race and no rejected reservation; the tree-class consolidation completes; no keyword containing a space appears in any event. 74 whole descriptions were written (10 node-type, 64 tree), where main's run wrote none.
- **Bug 5 (new, general): a model step cannot render a durable value holding a timestamp.** The tree-fingerprint consolidation failed 4 times with "Don't know how to write JSON of class java.time.OffsetDateTime". Tree completion events carry nested `:timestamp` `OffsetDateTime`s in their trace (203 events), and recorded workflow values carry them too (14). The durable-value check and SIO's input identity both admit them, but the llm component renders collection inputs with `clojure.data.json`, which cannot write them. Bug 3 hid it on main by failing the same calls earlier. Being fixed in the llm component.
- **`r8-hill` failed with a transport failure** on one of 12 live calls (11 succeeded; ORC recorded no provider attempt for the failed one). The call reached the provider boundary (the harness counted it as a miss), so ORC's request preparation did not cause it. A second run, with the harness logging any exception around a live call, passed every step with 20 of 20 live calls answered. Whether the provider or the harness's own answer check failed the first time is unknown, because that run had no logging. Recorded as unexplained; the logging stays for the remaining runs.
- **The living-description live tests pass against the real provider** (OpenRouter, `google/gemini-3.6-flash`, the test's model): 3 tests, 33 assertions. They cover a minted behaviour found by description search, the REPL researcher's threshold consolidation changing its guidance, and a judged node-instance consolidation, all with the learning setting on.

## Bug 5, fixed: a model step renders every durable value
- **Exact cause:** the first throw is in the SIO library: `sio.input-identity/prepare-inputs` writes each collection input with `clojure.data.json`, which refuses `OffsetDateTime`, `URI`, `Character`, a regex `Pattern` and a non-finite float, all of which ORC admits as durable values. So the representability check threw too, rather than admitting them as first thought.
- **Fix:** `prepare-request-inputs` in the llm component, the one function every request builder and the representability check go through, writes those scalars as their text (ISO-8601 for a timestamp) before SIO sees them; keys and collection shapes are kept, a list stays a list. Red then green on a unit test per class and on a tree-fingerprint consolidation whose trace holds timestamps.
- **For the SIO library's owner:** SIO still throws on these values when called directly. A fix there would let callers other than ORC's llm component rely on it.
- **My miss:** the consolidation port's S4 exported `unrepresentable-input` from the llm interface without updating `core-test`'s pinned boundary, so that test failed on the branch from S4 until bug 5's slice updated it. My combined runs did not include `core-test`; the integrated gate runs every test.

## The live proof of the port (tier 2a, extend mode, after bug 5)
- **Every step succeeds** (8 researcher runs, 2 commands), with no checkpointed-researcher race and no rejected provider-call reservation; 20 of 20 live calls answered.
- **Both consolidations main never completed now complete with a real model.** The tree-class consolidation recorded 6 claim deltas (claim-set version 7). The emitted-tree (`:tree-fingerprint`) consolidation wrote a whole tree description (capabilities, strengths, weaknesses, summary). No consolidation failed, and no keyword containing a space appears in any event.
- **The enrichment race is gone (O8).** Across 17 emitted-tree completions in two live runs, the enrichment decision lands about 250 ms after the tree completes and the researcher's next model call follows at about 550 ms, after it: 0 misses, where main missed 1 in 8 and the branch before O8 missed 6 in 8. When there is nothing to record (`r1-marathon`'s first tree), the researcher goes on at once.
- Run outputs: `~/Desktop/Code/orc-c10-run/runs/c10c-try1/` (outside the repository).

## Whole-spec weed (check mode) of the sections this pass tended
- **All touched specs check and analyse with 0 errors** (ontology, llm, orc-service, evaluation, gepa).
- **One code bug:** the windowed map-each handler starts its next item without the lease every leaf, delegate and researcher start carries (`OwnedWorkIsNotAbandoned`); it binds the node it would stamp and never uses it. Recovery could start a second invocation of healthy work from another worker, the class of defect behind the resume race. Bug 6 fixes it.
- **A hazard, closed with bug 6:** assessment origin reached child runs only where each call site passed it; optimization origin is inherited centrally. Bug 6 inherits both centrally.
- **A spec gap, tended:** when corroboration fails, harvest still copies the description as it stands, with the failure logged; `HarvestCopiesCorroboratedDescriptions` says so.
- **Three stale docstrings** (lease renewal names only leaves and delegates; an invalid request mode "refused before anything else", though the budget check runs first; "five" failure classes, now six) are corrected in bug 6.
- Every other checked obligation conforms by reading: the learning-ontology invariants, the consolidation contract, the policy entity and its config, the read/write opt-in separation, rendering of durable values, the scripted provider, run origins, optimization work not auto-assessed, judge request modes, and GEPA's runs carrying their origin.

## Quality review of the live run: learned claims (decision 16, Q2 root causes)
- **A domain family's purpose is never produced.** The birth capability claim and the family concept's own description ("Purpose (subject matter, material, output kind): …") both take the reranker's `domain_reasoning`, which the prompt defines as the justification of a coverage verdict: the representative use or guard matched, or the gap. So a newborn family's purpose is usually a statement about why another candidate did not cover the task. The spec itself names that source (`DomainFamilyDescribesItselfFromBirth`, "drawn from the verdict's reasoning"). The family concept's description is what the merge judge reads and the family index searches, so the defect reaches family matching too. Since CV-A; main does the same.
- **A representative use is the classifier's whole query string.** The convergence capture records `build-task-signature`'s output (`INSTRUCTION:` … `READS:` … `WRITES:` … `MCP-TOOLS:` … `BROWSER-TOOLS:`) as the class's representative use, on every fresh mint; the family's birth description carries it as "Birth task". The spec does not define a representative use as that string. It reaches the indexed summary and R-Inject's "Representative uses" list verbatim.
- **The merge judge returns JSON inside a string,** as the reranker does (Q1).
- **Enrichment traits are scaffolding** ("emits the <hash> worked tree for tasks of this class"), but the text is the claim's identity; left as it is, for a separate decision.

## Quality review: the reranker's reply (decision 16, Q1 root cause)
- **Root cause:** the description reranker and the domain-family merge judge each set `:use-function-calling? true` and declare their whole reply as one `:string` (`:reranked-json`, `:merge-json`). An explicitly named mode overrides ORC's strict default, so the model writes a JSON document inside one tool-argument string that nothing validates; ORC slices it from the first bracket to the last and parses it, and on a parse failure logs and falls back. In the live run the first task's reply opened an object where a key belonged, and a well-reasoned 0.95 top pick was discarded (classification deferred).
- **Why it was built that way:** June 2026 (R-Inject), before ORC had strict structured replies. Its recorded reasons: a provider (gemini-3-flash-preview) "hangs or fails" on nested structured output (no measurement or test was ever recorded), and marker parsing once skipped the reply marker. Strict mode was never tried for it. A leftover, not a deliberate workaround.
- **Fix (Q1, in progress):** each reply is declared as typed fields under strict JSON (the reranker: a reply-level domain description and label, and a closed list of ranked entries; the merge judge: five typed fields), with no hand parsing; a reply that breaks its contract fails visibly and keeps today's fallback. Compiles in strict mode on the scripted provider; a live check with the default model follows.
- **Also ported:** the other lane's marker-prompt fix (marker and streaming requests end with their output requirements), with SIO bumped from `e61e11a` to `37817a0` (its merged PR #16; the range holds only that feature and a JSON-note rewording).
- **Same family, separate look (Q3):** consolidation's strengths and weaknesses sometimes arrive as strings that ORC decodes by hand (`read-string`, then `cheshire`).

## Quality review: consolidation replies decoded by hand (Q3 root cause)
- **The decode is dead code.** `parse-vector-of-maps` (consolidation's whole-body path) decodes `:strengths` and `:weaknesses` arriving as EDN or JSON strings. It dates from the Living Descriptions system's first version (May 2026), when the dscloj marker parser sometimes returned vector-of-map fields as strings. Today the reflection workflows declare both as typed vectors, and the node validates every reply against them before the decode runs: probed in the default, strict, function and marker modes with native, JSON, EDN, garbage, double-encoded and blank replies, 24 calls, none reached it with a string. A string reply fails its contract and retries, as it should. The decode also calls `read-string` on model text without disabling read-eval, a risk if it were ever reached.
- **The reflection instruction is written for that era:** it shows an EDN example and names two keys that are not declared outputs (`:version`, `:consolidated-from-event-count`), in every mode.
- **The evidence verifier has the reranker's setup:** it forces function calling and returns its verdict as a free string.
- **`:verdict-corroborations` sits in the model-facing entry** though it is derived, like the pattern fields of bug 4.
- **To check:** a blank string for an array field decodes as `[]` in strict and function modes on the scripted provider; whether SIO's strict decoder or the scripted provider does it is not yet established.
- **Plan (Q3, after Q1 merges):** delete the decode; describe the declared fields plainly in the instruction; take the derived field out of the model's contract; give the verifier a typed strict reply; establish where the blank-to-empty decode happens.
- **Q1 result (committed on its slice branch, merging with Q2 and Q3 after the gate):** the reranker and merge judge reply in typed strict JSON (snake_case field names, so the instruction's field names are unchanged); a strict-reply test was red first (7 tests); five test files changed only their fake replies, assertions unchanged. `combine-merge-verdict` read a keyword "yes" as unknown (`(str :yes)` is ":yes"), which typed replies would have hit; fixed with a test. Three tests of the deleted string parser (`parse-merge-answer`, in `rs7_domain_family_merge_test`) are removed; the strict-reply tests replace them. Two development probes (`rs_p1_coverage_probe`, `rs_p3_family_merge_probe`) still use the old reply shapes; they are not part of any test run.
- **The ontology skill's testing reference taught forcing function calling** to fake a model at `litellm.router/completion`; it now teaches the scripted provider, which checks each reply against the step's contract in the step's own request mode.
- **Q2 and Q3 results (committed on their slice branches, merging after the gate).** Q2: a newborn family's purpose is the reranker's domain description (absent: no purpose and no capability claim, logged); a representative use is the task's instruction text on every fresh mint; red first (7 tests, 11 failures before the change); stored oracle fixtures keep the old text as frozen history. Q3: the dead decode is deleted; the reflection instruction states its declared fields; `:verdict-corroborations` leaves the model's contract; the evidence verifier replies with a strict enum; the scripted provider no longer turns a blank string into an empty list (red first); prompt-size pins re-measured (node reflection instruction 5705 to 4660 characters).
- **Q3 skipped red-first for its other four items** (tests written after the change). I made up for it by mutation: putting `:verdict-corroborations` back in the model's entry fails 2 assertions; forcing the verifier back to function calling fails 5; putting a non-output key back into the reflection instruction fails 2. My first instruction mutation edited the docstring rather than the instruction and was not detected; the correctly placed one was.

## Live check of the quality fixes (tier 1, extend mode, `gemini-3-flash-preview`)
- **Strict mode works with the default model:** 52 live calls, all answered, every step successful. The claim that this model hangs on strict nested output does not hold here.
- **The first task now classifies** (confidence 0.85) instead of deferring; its family's label is `athlete-training-plan` (main named it `marathon-training-plan`).
- **New learned content is good:** the family's capability claim is "A week-by-week training regimen for an athlete that specifies the focus, distance, and session details for each time block."; representative uses are the task's instruction text; the birth description's purpose is that domain description.
- **A remaining defect (Q4):** in 1 of 8 reranker calls (the recipe task's classification) the model returned the candidates' inner ids (`"seed:tree:SequentialPipeline"`) instead of their full document ids (`":tree-class:\"seed:tree:SequentialPipeline\""`); nothing joined, and ORC minted a fresh class at confidence 0.0 where main classified it. The other 7 calls echoed every id. So strict mode fixed the malformed-JSON loss, but the echo key itself is fragile and nothing constrains the reply to a valid candidate; in this sample the loss rate is still 1 in 8. Being investigated, root cause first.

## The reranker's echo key (Q4 root cause)
- **The structural cause:** a candidate's `:document-id` is the retired ColBERT index's key, `(str granularity ":" (pr-str target-id))`, giving forms like `:tree-class:"seed:tree:SequentialPipeline"` with escaped quotes; it was never designed for a model to copy. The strict reply declares `document_id` as any string, so nothing constrains it, and the same candidate shows its bare target id one field away, which is what the model returned on the failing call.
- **Why that one call failed is not established.** Within the live run, the same id forms echoed correctly on 7 of 8 calls; the failure was all-or-nothing within its call. The old mode's recordings replay a fixed tape (18 distinct replies), so they give no independent failure rate; they also hold an invalid JSON reply and a reply that corrupted a UUID character, so copying long ids is unreliable in either mode.
- **A miss was mishandled:** when the reranker answered but no entry joined, classification treated it as "no candidates existed" and minted a fresh class at confidence 0.0, silently creating a duplicate, against `DeferralIsVisible`. A partial join silently dropped the unmatched entries. Walk-down's own bare-id join returned nil on a miss.
- **Fixed (Q4):** candidates are named by position, from a closed enum (1 to 50) the strict reply contract declares, and ORC takes each entry's document id from the candidate offered at that position. A repeated, out-of-range or absent position is a reranker failure: the classification defers on the fallback source of a reranker that could not rank, its reasoning records the positions named, and nothing is assigned or minted. A candidate left out ranks after the ranked ones and is recorded as unranked. Walk-down defers the same way. Only an empty retrieval mints. Spec tended (`DeferralIsVisible`).
- **Inspection of Q4:**
  - The worker's focused run missed three namespaces whose fake rerankers return the reranker's joined output with a document id and no position (`cc23-ranked-candidates-test`, `rs2-domain-child-classifier-test`, `rs5-domain-child-chain-test`). Walk-down's pick joined by position and threw a null pointer on them: 4 errors in a 51-namespace run.
  - The pick now joins by document id, as search does. That id always comes from the offered candidate, never from the model, so the join is exact.
  - One orc-service test still faked the old reply shape (`document_id`) without asserting on the classification. Its fake now names positions.
  - After both changes: 51 namespaces, 471 tests, 2,802 assertions, 0 failures; lint exits 0.
  - Six mutants, each killed by a named test: walk-down taking the first child, duplicates passing, an off-by-one position, left-out candidates dropped, a walk-down failure not deferred, an empty ranking passing. A first attempt reported the walk-down deferral mutant as surviving. That was the measurement: the ontology interface binds `classify-task` as a value, so redefining it in a running JVM never reached the caller. With the interface binding refreshed, the mutant is killed.
- **Still open:** a reranker that returns nil or times out inside walk-down still mints a leaf at depth greater than 0.
- **Harness note:** the parity harness's extend mode appends every live answer to the recording it is given. The first live check of the strict reranker extended the shared tier 1 recording with 52 branch answers (entries 412–463; main's own recording is entries 1–411). A main replay that must not see branch answers uses those first 411 entries. Later live checks extend a copy.

## Live tier 1 with every quality fix (branch and main, sampled today)
- **Classification (branch, 3 runs, 21 classifications):** every reranker ranking joined; no deferral, no unusable ranking. The running tasks share one training-plan family under the scheduling class (confidence 0.85–1.0), and the recipe task classifies into a recipe-scaling family (0.92–0.95) in all three runs. Before the position fix, the recipe task lost its join and minted a duplicate class at 0.0.
- **Learned content (branch):** each new family's capability claim describes its domain, for example "The domain involves scaling culinary recipes to different batch sizes, reading ingredient lists and preparation instructions to calculate new quantities and identify procedural changes." A consolidation after a failed run recorded the strength "Staged decomposition prevents single-pass model drift by separating strategic volume design from granular session synthesis." and the weakness "Parallelized collection generation is susceptible to type-mismatch failures during aggregation if iterators and outputs do not share explicit, strict numeric schemas."
- **Answers (branch):** the completed half-marathon plan gives 12 weeks of sessions, distances and purposes; the sourdough answer scales 2 loaves to 40 (×20) and plans the bake around the stated oven capacity.
- **Researcher failures are on main too, at the same rate.** Steps fail with "Max iterations reached without final!" when the researcher spends its 6 iterations on emitted code that does not parse.
  - Main, 3 fresh runs: 4 of 12 steps failed; 15 of 46 iterations had unparseable code (33%).
  - Branch, 3 fresh runs: 5 of 12 steps failed; 24 of 50 iterations had unparseable code (48%). The difference is within the noise of these samples.
  - The corruption is at the end of the emitted tree: `[:final {:keys [:answer]}}]))` (an extra brace) or a stray word, `[:final {:keys [:answer]}]Slice]))`. Both forms occur on main. The researcher sees the reader error, says it fixed it, and reproduces it, so a streak of 4 to 6 exhausts the budget.
  - Main's and the branch's researcher requests use the same strict JSON reply mode and the same output contract (code as a JSON string). Main's original recording of this scenario had 0 unparseable iterations in 14, with the same code and model id, so the model's behaviour changed between that recording and today's runs.
  - This is a main defect outside the separation: the researcher cannot recover from a repeated corruption of its own code reply.

## Live tier 2a with every quality fix (branch)
- 7 of 8 tasks completed; the sourdough task failed by the same researcher iteration budget as above (4 unparseable iterations in 24).
- One tree-class and one tree-fingerprint consolidation ran, with no failure and no skip, as in the earlier live proof; 16 claim decisions recorded on the tree class.
- The tree-class consolidation recorded the weaknesses "Specific training distances and physiological explanations are frequently ungrounded or hallucinated relative to the input source." and "The component may fail to enforce mathematical constraints, such as maximum weekly mileage increases, even when those constraints are explicitly identified during the critique stage."
- The tree-fingerprint consolidation wrote typed strengths and weaknesses through the strict reply, for example the weakness "Hardcoded scaling logic in code nodes", with the alternative "Abstract the scaling factor into a dedicated input key rather than hardcoding constants in the anonymous function.", confidence 0.6, evidence from 2 runs.


## A merged append guard reads the whole tenant (found while designing decision 15)
- **The cause:** the library's `merge-guards` combines guards into one Grain query. It keeps only the tags every guard shares, and keeps `:after` only when every guard has one; each guard then re-filters its own view in memory. ORC's claim-set guard carries no `:after` and a `[:claim-target]` tag the library's guard does not share. So the merged check of every claim decision reads the whole tenant's history across the union of about 19 event types.
- **Measured** (in memory, 1,002 real decisions on one target): the append guard read 62, 422 and 4,022 rows at 10, 100 and 1,000 prior decisions, and 4,026 rows for the first decision on a fresh target after 1,000 decisions elsewhere. The command's own count read another 10, 100 and 1,000. The classification commit's tick guard has the same gap.
- **Why tests missed it:** the cost test counted reads through `es/read`; the guard's read happens inside the store's append.
- **Newest-first with limit 1 is not constant on SQLite:** it yields one row but scans the tag's whole index range (1.1 ms at 1,000 events, 26.4 ms at 10,000). Only `:after` bounds the read (0.3 ms at both depths).
- **The fix (decision 15, in progress):** the command reads the tenant head first, takes the version from the projection, and guards "no claim-set event for this target after the head". Every host guard ORC merges with a library guard carries `:after`. The version stays a count, so the consolidator's protocol and the refusal facts do not change.

## The researcher's corrupted code: onset and reply mode (live measurement, main's code)
- **Onset:** across every recording, 0 of 23 tree replies were corrupt before 2026-12-01T07:47:40Z, and 69 of 145 after (checked twice, by the reader plus the tree validator and by a canonical-ending check). The requests' static parts and ORC's code path are the same before and after.
- **Not ORC or the harness:** the corruption is in the provider's JSON string itself (raw bytes `}}]))"}`, no escape in the corrupt region), and record-mode runs corrupt too.
- **Reply mode, today's service, 20 recorded requests × 3 each (314 calls, $2.28):** strict JSON 17 of 60 corrupt (28%); function calling 13 of 60 (22%); strict JSON pinned to Google AI Studio 6 of 60 (10%); marker mode 2 of 60 (3%), 0 of 30 on the post-onset requests. The pre-onset requests, clean on Dec 1, now corrupt 5 of 30 under strict JSON, so the requests are not the cause.
- **Feedback:** precise reader-derived feedback (the unexpected character's position, the open delimiters, the closing sequence the prefix needs; for an invalid tree, the offending value) repaired 14 of 30 retries, and 18 of 30 with a reader-verified candidate repair shown, against 2 of 10 for the recorded feedback. The model often fixes the named spot and breaks the ending another way, so feedback is a second layer, not the fix.
- **Not measured yet:** the quality of marker-mode trees, what 4 non-tree marker replies held, and task success end to end.

## A seeded tree class's guards stop enforcing at its first consolidation (main's code; found mapping A1/A2)
- `maybe-backfill-legacy-body!` converts a seeded tree class's body into claims on its first consolidation. The claims carry no evidence basis, so they are born `:candidate`, and only validated claims enforce. `enforcing-avoid-strings` then returns `[]` instead of nil, so the domain penalty stops using the seed's guards.
- Measured offline on all 50 seeds: converting with today's basis leaves 0 of 645 claims enforcing; converting them as authored leaves 645 of 645 enforcing. A live run (`main-t1-fresh-try1`) already shows 3 guard claims on seeded classes with no basis.
- Main has the same conversion and the same enforcement rule. The fix is part of A1: seeds convert as authored claims, which enforce as today.

## The researcher in marker mode, live (branch from main with the fix)
- Three fresh record-mode runs of tier 1: 0 of 29 researcher iterations had unparseable code (main, the same day: 15 of 46). 10 of 12 steps completed; main completed 8 of 12.
- The two failed steps (sourdough and 10k in one run) never reached the researcher. A reranker call during classification ran 17 minutes (17:19:02 to 17:36:11 UTC), then two more ran 17.5 and 11 minutes, each ending "Execution deadline exhausted before provider retry backoff", and the researcher's classification expired. The same calls normally take 2 to 12 seconds.
- **Correction: the long calls were the host asleep, not a provider stall.** The Mac's power log shows clamshell and maintenance sleep, on battery, over exactly those intervals (11:19:03 to 11:36:09, 11:37:56 to 11:55:25 and 11:55:27 to 12:06:27 local); the JDK HTTP client measures its timeouts by the wall clock, so every pending request expired at wake. Live runs need mains power and the lid open, because battery clamshell sleep overrides caffeinate.
- **Three gaps on main that would make a genuine stall unrecoverable** (found by a loopback reproduction, not the cause of these failures): one provider attempt's timeout is the whole remaining budget, so a node-level retry never fits; the classification's reranker budget is computed once, so a later call can outlast the classification deadline (against `TimeoutScopesRemainIndependent`); and a provider error with no HTTP status is classed permanent and never retried, with its exception class dropped from the evidence.

## Converting tree classes to claims: the retrieval gate
Measured before converting was accepted (the user's condition: nothing gets worse), with separate tenants and stores per world.

| Measure | Authored text vs converted (assembled) | Authored vs converted, keeping the authored summary |
|---|---|---|
| Parity corpus, 30 query × option cells | 21 same order, 30 same members, 28 same top result | 30, 30, 30 |
| Seeded corpus, 148 queries (tree-class, shape and all views) | 1, 4 and 0 identical orders | 148 of 148 identical in every view |
| Own class's rank, 148 seeded queries | MRR 0.681 → 0.962, top 81 → 137 | unchanged (0.681, 81) |
| Classifier's assigned class, 50 queries | 23 of 50 equal | 50 of 50 equal once mint ids are deterministic (the 11 that differed were fresh mints with random ids; outcomes `{:novel 17 :matched 33}` and routes `{:mint 11 :match 33 :bundle 6}` on both sides) |

- The seeded queries are the seeds' own representative uses and capabilities, which assembly keeps verbatim, so they favour the assembled text. The parity corpus holds prose claims cannot carry, so it favours the authored text.
- On the parity corpus the assembled text is worse: the recipe class loses its top place on the `recipe` query, because its authored summary carried a sentence its claims do not.
- So the decided fallback applies: a converted target keeps its body's summary as its description text until a learned claim accrues.

## Claims for node types, node instances, tree fingerprints and behaviours (slice 3a): gates and carried items
- **Retrieval gate** (whole bodies against converted-with-fallback, separate tenants and stores): parity corpus 30 of 30 cells identical in members, order and top result; 536 of 536 seeded cells (node types, behaviours, shapes, all); node-type and behaviour own-rank unchanged (MRR 0.639 and 0.838); `classify-behaviors` 141 of 141 assignments identical (a rank-preserving reranker stub, so the fresh-mint branch is not exercised).
- **Evidence grounding** (offline, the real evidence verdict over 15 recorded runs): node-type windows 15 of 15 deltas accepted, node-instance 67 of 76, tree-fingerprint 57 of 59, tree-class control 18 of 19; every exclusion is an unjudged researcher node, which never consolidates. No learning regression visible.
- **What the researcher sees changes** (decided: confidence is derived): every converted strength and weakness shows confidence 0.40 and evidence 0 instead of the authored 1.00 and 1; 49 strengths gain a pattern-binding line.
- **Must fix before release (readers slice):** node-type guidance prints the whole body with `pr-str`, so a converted node type's guidance also shows the internal `:authored-summary`, derived pattern keys and dates, 16% longer in total (31,843 → 37,086 characters). Guidance must render the knowledge, not internal keys.
- **Carried to the births slice:** a runtime re-mint at an existing name and parent still writes a whole body over a claim-backed behaviour; a first consolidation's hydration records the graph keys and the claim decision as two appends, so a refused claim decision leaves metadata only. Both become one append.
- **Carried to the workflow slice:** `record-consolidation-failure` rejects `:granularity :workflow`, so a failed workflow consolidation records no failure (pre-existing).
- **Changed by the one enforcement rule (decided):** a non-seed whole body converts as legacy claims, which enforce only once validated, so the domain penalty stops reading those guards (`cos-avoid` 1.0 → 0.0 on the parity recipe class and fingerprint); no order changed in the parity corpus.
- **Missed in verification:** slice 2 left 23 assertions red in `description_events_test`, outside the focused sets run before merging; slice 3a fixed them. From slice 3a on, every slice is verified against all ontology-service test namespaces.

## Every target on claims, unjudged runs, and the double period (slice 3b)
- A workflow's tree summary consolidates as claims and the whole-body consolidation path is gone. Verified across all ontology-service namespaces plus the orc-service suites: 164 namespaces, 1209 tests, 0 failures. Five mutants (an unjudged run supporting a quality claim, an unjudged window asking for every kind, unjudged runs validating, tree summaries left unconverted, the double period) are each caught.
- Offline over 16 recorded runs: 190 of 190 unjudged workflows now describe themselves (none did on the claim path), 0 of 190 gain a quality claim, and 71 of 71 judged workflows are unchanged.

## Learned node-type guidance
- The guidance shows only the type's knowledge. Over the 10 seeded node types it is 28,338 characters, against 31,843 before conversion and 37,086 for the converted whole bodies, and no node type's guidance grows. One separation golden (the guidance present) re-captured through its capture code.

## Births as claims
- A mint, a harvest and an agent's mint record the mint, the behaviour's metadata and its claims in one append under one merged guard. A re-mint records nothing and returns the existing id. A harvest copies the class's claims with their support, evidence, status and corroborations (6 of 6 non-retired copied, 15 of 15 fields equal per claim, the retired one left behind).
- **Gates:** summary, capabilities, uses, guards, strengths and weaknesses identical for the 5 seeded children, an agent mint and a harvest; `classify-behaviors` 6 of 6 queries identical (stub reranker); description search 6 of 6 identical, maximum score difference 0.0. The confidence shown follows the decided derivation (0.70 → 0.40 for minted bodies).
- A first consolidation's graph keys now commit with its claims, so a refused decision leaves none; a decision whose deltas are all excluded records no keys either, and the next consolidation infers them again.
- Fixed on the way: chaining two decisions on one target crashed when a carried link was a list, not a set.
- **A subagent stopped its JVM with a pattern-wide `pkill`.** No other project's JVM was hit (every other JVM alive just after it still runs, and the two that vanished earlier had been replaced before that agent started). Briefs now say to stop only a JVM you started, by its PID.

## Behaviours learn from the runs that use them
- A verdict occurrence counts toward each behaviour its classification assigned, fenced on the occurrence, and a behaviour consolidates on its claims at the fingerprint threshold (10), with the counted runs as evidence. A classified run carries a tag per assigned behaviour, so the evidence read stays constant (3 events, then 3 again with 30 unrelated classifications added).
- **A race found and fixed:** two callers bringing a tenant up to date together (consolidation and the classification wedge, or two wedges, both possible in production) raced the conversion of the same target, and the loser's CAS conflict was reported as a failure: the consolidation skipped as "history not cut over", and the wedge failed the campaign's classification. The conversion now re-reads on conflict and treats a target that now holds claims as done, as the history replay already did.
- **Open (pre-existing on main):** a skipped or failed consolidation has already reset its target's counter, so the target needs another threshold's worth of runs before it requests again. Learning is delayed, not lost.
- The recorded runs predate the tag, so their assignments never count toward behaviours; the highest count any behaviour would have reached in them was 7, under the threshold.

## Main merged in (through the researcher code-reply fix)
- **Method:** ontology-service files take the consolidation port's merge as their base, with main's one unported GEPA ontology commit re-applied (its classifier signature, without the browser tools). Every other file takes main's side unless the separation renamed or removed what it touches: the ColBERT service and sheet builder stay removed, the learning-judge switch stays in the evaluation service beside main's `run-judge`, and main's orc-service spec contracts are taken whole.
- **Gate:** 491 namespaces (all of ontology-service, gepa-service, evaluation-service, llm and mcp-client, plus 246 orc-service namespaces) with no model keys: 490 loaded, 3368 tests, 4 failed assertions in 2 tests. Lint 0, `allium check` 0 errors.
- **The load failure:** main's new GEPA test that optimization runs are not judged used the pre-separation names (the learning switch under `:ontology`, the relevant-learning event under `:ontology`). Its "no relevant event" check would also have passed vacuously, because the separation emits that event under `:living-description`. It now uses the evaluation switch and the living-description event; 2 of 2 tests pass.
- **The two failures (pre-existing on main and the branch, a test-isolation leak):** three evaluation test namespaces registered an unreachable `:openrouter` at load time and never removed it. Loading only those three reproduces both failures. The band-marker judge test then runs in strict mode, and the GEPA no-provider test sees a connection error instead of "provider is not configured". CI does not see it because the shards place the polluters (shards 1, 3, 4) apart from both victims (shard 6). An unsharded run, which includes the final all-bricks gate, collides. Each namespace now registers the provider in a `:once` fixture and restores the previous registration: the three namespaces pass (94 tests, 566 assertions), and both victims pass after them in one JVM.

## Live proofs on the merged branch
Every run is fully live (record mode, `gemini-3-flash-preview` through OpenRouter) on the branch with main merged in, through orc-dev's production control plane. Five runs, 26 steps, all succeeded and settled.
- **Researcher learning (E1, E3):** tier 1 and tier 2a consolidate at threshold 3 on judged claims (tier 2a: 8 consolidations; tree classes gain judged adds and supports, fingerprints gain judged adds, edits and supports). Every researcher run carries 5 judge scores. After learning is switched off (the legacy command name dispatches to the evaluation switch), the next run records no assessment and no relevant event.
- **Births:** three agent mints (one in tier 1, two in tier 2a). Each records the behaviour's metadata and then its agent-minted claims (5 or 6 per mint), and the claims read back through ORC's interface (10 agent-minted claims across the two tier 2a behaviours).
- **Harvest:** one harvested mint copies its tree class's 5 claims. Each copy equals its source at the moment of the copy: the source then held its add and its campaign-verdict support, with no episodes; the judged support with 3 episodes arrived after the copy in the same step.
- **Behaviours:** relevant events reach behaviours (tier 1: 12 events across 5 behaviours; tier 2a: 27 across 9). With the fingerprint threshold at 1, four behaviours consolidate on judged claims, one of them a behaviour the researcher minted two runs earlier.
- **Unjudged runs:** three emitted trees no judge scored consolidate as 7 observed-runs claims, all capabilities or representative uses, all candidates, each counting 1 observed episode. None is a strength, weakness or guard.
- **Learned guidance:** the researcher's node type learns 3 judged claims from one run, and the next run's prompt carries its guidance (version 1): summary, capabilities, and weaknesses with their trait, recommended alternative, confidence and evidence count. None of 13 bookkeeping keys (claim ids, episodes, dates, version, corroborations, authored summary, pattern bindings, graph keys) appears.
- **Production path (E8):** orc-dev runs Grain's control plane, so these consolidation requests are consumed by the production processor path.
- **Learning stays off where it should:** tier 2b never switches learning on and records no relevant event. With learning on, the same summary runs still count toward nothing, because only a researcher's completion counts toward a node type or node instance (main's rule).
- **The harness:** the driver read back only targets an event names by `:target-id`, so a minted behaviour, whose claim events name it by `:target-identifier`, was left out of the learned state. It now reads both.
- **Pre-existing on main, carried to the end grill:** every researcher request carries the corpus block, guidance included, twice: under the system message's "Your Task" and in the task field (main's live tier 1: 15 of 15 researcher requests).

## Live probes of the experiment gaps
Two probe scripts cover every experiment that had no live run, except sormo's (a coworker's migration) and a real builder run (the separate builder project). Each was written by a worker and re-run independently here; both re-runs match the workers' results.
- **Library, on a real SQLite store with the real embed-djl and ColBERT models** (`prototypes/E-gaps-library-live-probe.clj`): 67 of 67 checks.
  - **E5:** a model change (MiniLM-L6 to MiniLM-L12, the index's model id) starts a new index, embeds each of 13 texts once, appends no concept event (17 events and revision 17 before and after), leaves the old index intact, and its top-5 for 6 queries equals a fresh build's. The two models score differently, so the equality is not vacuous.
  - **E12:** each of the four signals alone, all 6 pairs, all 4 triples and all four together return results scored by exactly the signals asked for. A signal that cannot be served is rejected by name, even beside a servable one. A failing embedder or late-interaction model fails the search naming the signal and its cause, unless `:on-signal-failure :partial`, which reports the failed signal and the others as ok.
  - **E16:** functional (also through a refinement), inverse-functional, exactly-one (missing and second) and write-once violations are rejected, each naming the property, with nothing appended. A read and a traversal over `hasDescriptionClaim` return the claim written under `hasStrength`.
  - **E20:** rename, merge and delete of an identity-stable concept (and delete of a subclass instance) are rejected with nothing appended; a URI-stable concept refuses rename and allows merge and delete; a plain class still renames.
  - **E21:** two ontologies in one tenant on one store: prepared writes with both read heads taken first commit concurrently in 5 of 5 rounds, a schema write in one does not block a concept write in the other, and 40 writes per thread on two threads all commit. The control (two overlapping updates in one ontology) gives one commit and one conflict.
- **ORC, in a running orc-dev with a real model** (`prototypes/E-gaps-orc-live-probe.clj`): 31 of 31 checks, on two runs with different model answers.
  - **E2:** an ordinary `llm` workflow with an attached grounding judge, learning on, tree tracking on: 3 judge scores with feedback give 3 relevant events for the node instance and none for a node type; the node instance consolidates into a judged candidate claim; its claim decision counts toward the workflow, which consolidates into a judged claim of its own.
  - **E9:** two tenants in one orc-dev each find their own description and never the other's, including when searching the other tenant's topic.
  - **E17:** a history appended under the legacy event name and cut over, against the same history under the new names: identical claim-set version (3), claims (5, by kind, content, status, support and guard), replayed claim ids and description. A stale decision is refused in both and a fresh one commits in both; the legacy command name dispatches live and writes the new event name.
  - **E19:** a researcher node carrying a legacy authored context reads back without it, classifies, and receives the corpus block in every turn, as plain researcher nodes do; all runs succeed. The assigned tree varies between runs with or without the context, so the comparison is on outcome, classification events, injection arms and the block.

## Whole-spec weed after the merge, and the first all-bricks run
- **Library** (check mode, every construct): no spec-violating behaviour on the recent slices. Ten statements had fallen behind the code and are tended to it: selection, search and import fields; eight public functions missing from the contracts; BM25 statistics come from the filtered candidates (the filter slice's own test states this); graph options the request leaves out take the search's defaults; activation must exceed the minimum; late interaction takes a weight; far-end concepts are named by URI in any ontology; a reranker's exclusions are not refilled from beyond its depth; an over-long word is cut inside a passage; a metadata update must name a field. The last had no test: one now pins it, and removing the code's check fails it (4 failed assertions). The ledger maps 244 obligations.
- **ORC** (check mode: ontology.allium whole, evaluation.allium, the guidance invariants of orc-service.allium): eight statements tended to the code. The exact-token shortcut guarantee is replaced by the one decision 5 left (a reranker failure leaves classification uncertain); a repeat mint records nothing; every run that records an occurrence counts toward its behaviours; the classification-signature basis also carries a domain family's birth capability; the outcome enum notes the three-state outcome; a harvest's evidence is the class's unretired claims; structural seeds land at tree-class and tree-fingerprint granularity; a stale decision is refused before any exclusion is recorded.
- **Code items found, all but one pre-existing on main** (carried to the end grill, not changed here):
  - Mechanical claim writers (artifact outcomes, classification signatures, campaign verdicts) count against the hourly consolidation budget. Main counts every claim event; the branch already exempts authored, legacy and agent-minted claims. A consolidation decision carries model provenance and a mechanical one does not, which gives a clean rule.
  - A consolidation's provenance records the requested model, not the resolved one (main does the same).
  - The tree-shape grading of an explicitly attached judge waits on the learning switch (main does the same); the completion path still grades it.
  - A description search does not refuse a non-positive limit, which the spec requires.
  - From this arc, latent: a mint with harvested provenance but no source class would record authored (validated) claims. The only producer always passes both; the command does not cross-check them. Decided with the user: the command refuses a disagreement (DECISIONS, the end grill).
- **The first all-bricks run stopped at a load failure.** `separation_oracle_capture` (the tool that produced the frozen oracle, never run by the suite) called `emit-seed!`, which the node-type slice removed; poly loads every namespace in a test tree and stops the project at a load failure, so the aggregate project ran 244 namespaces and the other projects none. The capture now records each seed's whole body through the whole-body commands, as its neighbouring lines do; it is not re-run, since a run would replace the oracle. Every one of the 552 test-tree namespaces now loads.

## The full all-bricks run
- **Result:** with no model keys, the four projects that run tests (the aggregate project, evaluation, GEPA and orc-service) ran 772 namespaces: 4919 tests, 58762 assertions passed, 0 failures, 2 errors. The aggregate project, which holds every brick, is fully green.
- **The two errors are one test run twice.** The sandbox-minted behaviour search test loads the ColBERT companion's native tokenizer. Poly runs every project in one JVM, each in its own classloader, and a JVM loads a native library into one classloader only. The test passes in the aggregate project and errors ("already loaded in another classloader") when the orc-service project runs it again. CI runs only the aggregate project, so CI does not see it.
- **The fix:** the test sits with the ontology-service tests, which run once, in the aggregate project, by the rule the workspace already states for DJL tests. Poly discovers it there and not under orc-service; it passes alone (2 tests, 8 assertions); the orc-service project's other 162 namespaces passed in the run (7321 assertions).
- **Noise, not failures:** lease-renewer threads log an interrupt when a test context stops (93 lines); that code is unchanged from main.
- **The library gate** (its full verification, on the tended spec): the ledger maps 244 obligations; `allium check` and `analyse` report 0 errors and 0 findings; the core suite (543 tests, 3844 assertions), the ColBERT companion (32 tests, 474 assertions), embed-djl (15 tests, 33 assertions) and a 500-trial property campaign (10 properties) all pass; the mutation audit detects 29 of 29 mutants.

## Carried to the removals
- `harvest-body` still assembles a whole body's knowledge fields, which a harvest mint no longer uses (it copies claims); a frozen golden and the RR-20 tests pin it. Decided with the user: trimmed to what the mint reads (DECISIONS, the end grill).
- The five `record-*-description` whole-body commands have no production caller. 56 test files use them to write pre-claim histories for conversion tests; the fence refuses them on any claim-backed target. Decided with the user: removed (DECISIONS, the end grill).

## The whole-body commands removed
- **Seeds:** a host authors a seed with `record-seed!`, which records authored claims as the baseline seeds are recorded. The guides, the seeds README, the pattern-reuse skill reference and four development scripts taught the removed commands for custom seeds and now use it.
- **Found while doing it, and fixed:** a target that holds metadata and no claims had no description text. A seed or a mint whose body states no knowledge recorded its authored summary as metadata only, so description search and R-Inject could not see it; on main such a mint wrote a readable body, and the spec already says a minted behaviour keeps its summary as its description text. A metadata decision on a target with no claims now makes its authored summary the description's summary, and recording a no-knowledge seed again records nothing.
- **Tests:** 52 test files reworked by two workers in separate worktrees and inspected here. Knowledge set up for other tests goes through `record-seed!`; a store from before claims is the events the commands wrote, appended by a test helper, then the real cutover (for every target kind it reaches the same description and claims as the command did). Deleted: tests of the commands themselves (their events, their provenance, the fence) and tests of a whole body written after the learning ontology exists, which cannot occur after this release. A deleted test of the consolidation outcome of a whole body is restored as history: such an outcome an earlier ORC recorded still reads as `description-updated`.
- **The helper** lives in a new ontology-service `test-support` directory on the brick's paths, as orc-service's test helpers do, so the orc-service project's tests reach it. One worker left an empty stray file in its worktree; it was not carried over.
- **Results:** the 54 affected namespaces run together: 460 tests, 3466 assertions, 0 failures. Every golden replays unchanged and the description-search parity matrix matches its frozen results. Lint 0, `poly check` exit 0, `allium check` 0 errors.

## The end grill's fixes (main's items fixed here)
- **Merged:** the budget counts only requested consolidations; provenance names the answering model; a search refuses a non-positive limit up front; a skipped request gives back its count; the corpus block is sent once; proven patterns are listed first; a failed family read fails the rerank; the family list is the families nearest the task through the family index; attached judges grade a researcher's tree whatever the learning setting; with learning off a classified run writes no learning data. Three workers, each re-run and read here before merging; the 53 namespaces that drive enrichment, corroboration, harvest, judging and classification then run together.
- **Found while merging:** the give-back needed the request's crossing identity to include the give-backs, or the next request conflicted with the skipped one; and with learning off a researcher waited three seconds per iteration for an enrichment decision never written. Both fixed with tests.
- **Found by the combined run:** seven test files failed on the combined tree, though each worker's own run was green. Five describe emitted-pattern enrichment and campaign corroboration, which are learning writes now, and their contexts never turned learning on; they now do, with the real command. Two read the prompt a researcher is sent as its task input only; the corpus block is now in the instructions, so they capture both. No assertion changed.
- **Already fixed in this arc, so not redone:** the consolidation failures (bugs 2, 3, 5) and the checkpointed-researcher race (bugs 1, 1b, 6). The end-grill write-up first called the race open; the later FINDINGS section records its fix.
- **A loophole in the blackboard check:** ORC refuses `:any` and `:some` in a blackboard, but `[:any {:description ...}]` passed, and the judge docs taught that form for a custom judge's evidence. The check now refuses every form, the built-in judges' precise host-value schema is public as `evaluation/host-values`, and the docs and tests use it. The schema lint now reads a schema map wrapped in a call, and the one `:any` it then found (a merged target's current value) has a schema.
- **A rerank fallback explains itself from the store (decided with the owner):** a reranker that throws, and a failed family read, left their reason only in the application log. The fallback candidates now carry the failure (`:rerank-error` or `:family-read-failed`, with the error's message) and the stored reasoning names it, as an unusable ranking already did. The deferral golden, whose reranker returns nothing, is unchanged.

## Live check of the end grill's fixes
Both runs are fully live (record mode, `gemini-3-flash-preview` through OpenRouter) through orc-dev's production control plane, on the branch with every end-grill fix.
- **Tier 1, learning on:** the corpus block reaches each researcher request once (12 of 12; before the fix, 15 of 15 carried it twice). The hourly budget counts 1 of 10 claim decisions, the one consolidation; the 9 mechanical decisions are not counted. The consolidation's provenance names the model that answered. Strengths with verdict corroborations come first in the description. Judge, reranker and consolidation call counts equal the previous tier 1 run.
- **Tier 1, learning off, judges attached:** both attached judges score the researcher's tree. The run writes no learning data: 0 relevant events, 0 consolidations, no harvest and no coherence report. The researcher does not wait on an enrichment decision. Classification still records the occurrence, and the researcher's mint records its 9 agent-minted claims beside the baseline seeds. The owner decided that a mint waits on the learning setting, since it adds a behaviour for future tasks (DECISIONS, the end grill); the section below records the fix.

## ORC depends on the merged library
- **The pin:** the ontology-service brick and the development alias name the library, embed-djl and ColBERT by the merged library commit on GitHub, as ORC names Grain. The merged commit's files equal the verified branch (a zero-line diff), so the library gate stands.
- **A dependency conflict, fixed:** each companion names the core library by a relative path inside the library repository. A relative path and a Git coordinate for one library cannot be compared, so tools.deps refused to build the classpath. Each project, the development alias, and the two brick test aliases that reach a companion now declare the library at the top level, where a top-level coordinate wins without comparison. ORC already does this for Grain.
- **Classpaths:** every project and alias resolves the library, embed-djl and ColBERT from the Git cache, and none names a local checkout.

## The final all-bricks run
- **Result:** with no model keys, the four projects that run tests ran 903 namespaces: 5,715 tests and 65,132 assertions passed, with 0 failures and 0 errors (the aggregate project 554 namespaces and 38,537 assertions; evaluation 32 and 1,528; GEPA 28 and 11,765; orc-service 289 and 13,302).
- **What came after it:** the library pin, the mint gate below and main's merge. The pin changes no library file. The gate and the merge each pass their focused tests, and the pull request's CI runs the whole suite on the final tree.

## A researcher's mint waits on the learning setting
- **The gate:** while the tenant's learning setting is off, the researcher's sandbox has no `mint-behavior!`, its instructions carry no mint contract, and the corpus block offers adopt, adapt or design, with no mint, specialised child or adjacent behaviour. A domain child the runtime assigned is still named. With learning on, the block is unchanged: every golden replays byte for byte.
- **Tests:** a new namespace checks the setting read (off by default, on after the real command, off with no store), a learning-off researcher whose code calls `mint-behavior!` (the call fails to resolve, nothing is minted, and no request carries the contract), and the learning-off block over 7 goldens. Tests of the mint now turn learning on with the real command, or offer the mint to the sandbox they build. 16 namespaces run together: 139 tests, 992 assertions, 0 failures. Lint and `poly check` pass.
- **Mutants:** a setting read that is always on fails 9 assertions; a block that ignores the setting fails 19; a sandbox that binds the mint regardless fails 2.
- **Live, learning off, judges attached (record mode, a real model):** before the gate, the run minted one behaviour with 9 agent-minted claims, and the requests mentioned `mint-behavior!` 93 times. After it, nothing is minted and the requests mention it 0 times. Both judges still score the tree, the run writes 0 relevant events and 0 consolidations, and classification still records the task class, its domain child and the occurrence.

