# EV-9P5 handoff — Frozen Producer-input frontier

## Status and accepted checkpoint

EV-9P5 is implemented and independently accepted at commands SHA-256
`25573ade5b5593cf773bf316db4b80f95267627707419c61f65abbee6404527f`. The contract was re-ratified at the completed
P5 checkpoint as SHA-256 `277cdda7daf2b4c21bb4d3cd4c4f115183d8bb11b423eb5a66f98b85fd6fbe4e` and passed **8 tests / 319 assertions**.
Subsequent obligation-ID-only reconciliation leaves those assertions unchanged; the current protected contract is
SHA-256 `18414acc037e975cfff69980542406e6cb2d57966990a4f1d544fd2ea6083bd0`.
The original genuine RED was
`components/ontology/test/ai/obney/orc/ontology/ev9p5_frozen_producer_input_frontier_contract_test.clj`, SHA-256
`bd009c4013a49954a7185d847868cc17adb90241d634122628a6d61c3bd008c1`. Fresh `/inspect-orc` reproduced it twice at
exactly **8 tests, 306 assertions, 258 passed, 48 failed, 0 errors**. The failures are the absent trace-bounded
frontier behavior, not fixture, authorization, namespace-load, stale-JVM, or measurement failures. Do not edit the
protected contract.

One prerequisite harness defect was already repaired and independently accepted: the exact public evaluation command
had been declared docstring-first, so Grain registered its handler but dropped `:authorized?`. The retained RED was
`1 test, 5 assertions, 3 failures, 0 errors`; reordering only that `defcommand` declaration to opts-first made the
same test green twice at `1 test, 5 assertions, 0 failures, 0 errors`. The handler body did not change. Frozen hashes:

- production `core/commands.clj` — `0198d5300d71cdeff3fc7e8c57506c4a2747546c7f92234c75987ec63a65011a`;
- authorization registration test — `f1efdcbbb1068ace83412c49983a5158bf8c58b165748a658cfb585c7a567b12`.

Implementation then obeyed this handoff's stop rule and isolated one fourth-file contradiction after the local
frontier-tag repair: the cycle-1 named tracer reached exactly **1 failure, 0 errors**. Protected line 656 requires the
successful public result to contain exactly the five ratified keys, while the actual result contained those five plus
`:events`. The root cause is the frozen adapter at `ontology/interface.clj:189–194`, which unconditionally executes
`(assoc result :events [])` on every success. No change in schemas, read models, or the command handler can remove a key
that this wrapper adds afterward; manufacturing a different command result would still receive `:events`, and changing
the protected assertion would weaken the public contract. This paragraph records the historical reason the original
slice expanded to four files; it grants no authority in the current commands-only repair.

The repository is intentionally dirty with other users' and agents' work. Preserve it. Do not stage, commit, deploy,
clean, remove, revert, or edit any path outside the repair allowlist below.

The first implementation reached the protected GREEN but failed independent `/inspect-orc` at the atomic lifecycle
race. The accepted regression is
`components/ontology/test/ai/obney/orc/ontology/ev9p5_lifecycle_cas_regression_test.clj`, SHA-256
`dadec07709d7da03bbc510e492143c9ccfd9a1549e63fd8d9db006dd809475d6`. Two independent runs reproduced exactly
**1 test, 26 assertions, 24 passed, 2 failed, 0 errors**: after policy returned, the real authorized lifecycle command
made the run terminal, yet evaluation succeeded and appended seven result facts. A separate Grain witness proved the
terminal UUIDv7 was strictly after the fixed evaluation cutoff. At that historical checkpoint the checklist hashed
`6265913e6bfc44d30d2539260d0007d30a249abf44fba4a345691f64d0e951ff`; the later settlement witness legitimately
superseded it with the current frozen checklist hash below. DET-E2E-169 remains unchecked. Treat the lifecycle test
and the current checklist revision as frozen inputs and do not edit them during the repair.

The lifecycle repair then landed commands-only and is independently accepted at production SHA-256
`aa5de833b3e040ab4479a759d8e10f3bc87a557e222cb097a22595b4888fb6be`. A subsequent full `/inspect-orc` pass found
the next root defect: `coordinate-settled?` accepts a selected Container with zero Extract attempts and no completed
Extract stage. The accepted public RED is
`ev9p5_settlement_completeness_regression_test.clj`, SHA-256
`599b15752e4375d5d910aa743590c9930a9b1f2617c9c2f25b848f41ca4d9421`, reproduced twice at **1 test, 22 assertions,
19 passed, 3 failed, 0 errors**. Its only failures are missing conflict, policy called once instead of zero, and seven
result facts instead of zero.

Nine additional independently inspected contracts freeze the real repair boundary:

- genuine composed-root provenance RED — `ev9p5_composed_settlement_provenance_regression_test.clj`, SHA-256
  `092ac2622602990033293d66d44d92ee1afbb8cedd72f6206564a4864fbaf002`, twice **1/87, 84 passed, 3 failed**;
- ownership-spoof RED — `ev9p5_settlement_ownership_regression_test.clj`, SHA-256
  `1033c079ea937590c57922a671d84c58309d9f89814915843cccb4d2e11a091c`, twice **3/106, 97 passed, 9 failed**;
- valid retry/recovery positive guard — `ev9p5_settlement_retry_recovery_regression_test.clj`, SHA-256
  `0a31dfe0f637335cd97578442bdf18c4aa4b1fd155850edc7493e229f6cea8aa`, twice **3/117 GREEN**;
- frontier-identity CAS RED — `ev9p5_frontier_identity_cas_regression_test.clj`, SHA-256
  `b30af5712eb0fd6c91cf459ea30578264cda53ec58315edeeca30936139b2af4`, twice **1/39, 37 passed, 2 failed**.
- isolated topology RED — `ev9p5_settlement_topology_regression_test.clj`, SHA-256
  `cb987f71e7f92f4a1d1745eb9aa29d68c426b0f9053e93de2ff7f6f9561eb8e6`, twice **3/97, 88 passed, 9 failed**.
- missing immediate-parent seed RED — `ev9p5_missing_parent_seed_regression_test.clj`, SHA-256
  `7648e739dcd0280d46b6be0d9673f6ae985502536a780d94476a8ef05754c729`, twice **1/38, 35 passed, 3 failed**.
- foreign seed-ancestry RED — `ev9p5_foreign_seed_ancestry_regression_test.clj`, SHA-256
  `226e373e1745994d1689e5f4ef1b70a498361f98b7f9a56e897693ac648cd9b0`, twice **1/47, 44 passed, 3 failed**.
- wrong producer-role positive guard — `ev9p5_wrong_role_seed_regression_test.clj`, SHA-256
  `1d67abee1cffb588d9e9634ccf779cb5a7b6cae675bc559206aced7dc693f71b`, twice **1/56 GREEN**.
- role-map integrity contract — `ev9p5_role_map_integrity_regression_test.clj`, SHA-256
  `6142d547729ec50c96474467dd266b03a655191e47860bda8d04dac20c5c92c9`, twice **2/46, 43 passed, 3 failed**; missing
  required Extract role is RED, while duplicate role names are GREEN at the public workflow-build rejection boundary.

The commands-only role-map repair reached **27 tests / 992 assertions GREEN twice**, but fresh `/inspect-orc`
correctly rejected that apparently green checkpoint. In a root snapshot advertising zero recognized settlement roles,
the production predicate still accepted a distinct run-root-produced `:container-key`; the ratified legacy escape hatch
allows only exact same-tick seed writes and must infer no non-self producer. The accepted public RED is
`ev9p5_legacy_zero_role_seed_regression_test.clj`, SHA-256
`6cbcb19f5062e9d30dd4efe6d48f2bba2d1c2359f211015d3d2f2003eb6bdf58`, reproduced twice at **1 test / 43 assertions /
40 passed / 3 failed / 0 errors**. Its only failures are success instead of conflict, one policy call instead of zero,
and seven result facts instead of zero. All other Extract inputs are exact self-tick seeds and the public settlement
fixture is otherwise complete. This repair is one invariant tracer only; the separately discovered cutoff-bounded
attempt defect remains for the next one-test-at-a-time cycle after this regression is green and independently inspected.

That legacy-mode repair is independently accepted at commands SHA-256
`e9b530048aaa0e29bb1522b450768d931dd92b7c10fe9185108822adcc87d130`; its public regression is GREEN twice at
**1/43**, the prior aggregate remains GREEN twice at **27/992**, and P1–P4 remain GREEN at **4/1,389**. The second
inspector defect now has an independently accepted public RED:
`ev9p5_post_cutoff_attempt_regression_test.clj`, SHA-256
`c4b77a959af806e83d5ac3f5befbf8d76dde7a1e420b5cedc24489a59892b8d5`, reproduced twice at **1 test / 36 assertions /
33 passed / 3 failed / 0 errors**. Its only failures are success instead of conflict, one policy call instead of zero,
and seven result facts instead of zero. A real canonical five-role workflow selects its Container before the evaluation
cutoff, has zero bounded attempts, then produces its sole successful attempt, Extract terminal and extraction-stage
completion strictly after cutoff. Those post-cutoff facts are irrelevant and must not satisfy the pre-cutoff selection.

Applying that exact bounded-attempt rule exposed a contradiction in the earlier protected positive fixture, not in the
ratified behavior: its `:post-cutoff-intake` case selected a Container before cutoff but had no bounded Extract attempt
or stage and nevertheless expected success. Fresh adjudication classified this as a **test translation bug**. The
protected contract is therefore explicitly re-ratified at SHA-256
`277cdda7daf2b4c21bb4d3cd4c4f115183d8bb11b423eb5a66f98b85fd6fbe4e`, **8 tests / 319 assertions GREEN twice**.
Only that positive fixture changed: it now completes and reconciles one selected-Container extraction and stage before
the evaluation cutoff, then adds a distinct second extraction after cutoff while preserving the original success,
policy, frontier, and bounded-versus-current exclusion assertions. The pre-cutoff-unreconciled branch is unchanged.
The aggregate count is consequently **27 tests / 1,005 assertions**. The two-line production repair was deliberately
restored after the shared-worktree collision; current production remains the RED checkpoint `e9b530…` below.

The broader child-terminal-fingerprint experiment was independently rejected as aspirational and its untracked test
was deleted. T remains exactly the evaluation trace fingerprint ratified below. Do not add a child-terminal CAS
fingerprint or widen the event family set beyond the stated initial-snapshot and exact CAS sets.

## Suggested skills

Use `tdd` and `grain-command-handler`. `grain-schema`, `grain-read-model`, and `grain-query-handler` are historical
read-first context only: their files are frozen, P5 must preserve the existing P4 query unchanged, and no frontier
query may be added. After implementation, the main-thread orchestrator must use `/inspect-orc`, including the
repository-owned Allium and `/weed` gates.

Do not invoke `tend`, `propagate`, or `prototype` during implementation. The behavior and protected RED are frozen,
and P-9P3 already supplied the accepted throwaway mechanism proof.

## Read first

Read these completely and in order before editing:

1. `AGENTS.md` and `/Users/darylroberts/AGENTS.md`, including the build-loop dependency rule and spec-integrated
   inspection extension.
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
3. `docs/ORC-PRINCIPLES.md`, especially events-first writes, tenant-scoped v3 reads, and projection readback.
4. `/Users/darylroberts/.agents/skills/tdd/SKILL.md` and its applicable references.
5. `.agents/skills/grain-schema/SKILL.md`, `.agents/skills/grain-read-model/SKILL.md`,
   `.agents/skills/grain-command-handler/SKILL.md`, and `.agents/skills/grain-query-handler/SKILL.md.
6. Root `CONTEXT.md` and `components/ontology/CONTEXT.md`; use **Causal cutoff**, **Producer-input frontier**,
   **Producer input ledger**, **Producer catalog snapshot**, **Producer candidate**, **Producer exclusion**, and
   **Question evaluation** verbatim.
7. `specs/ontology.allium`: `ProducerInputFrontier` around lines 1440–1464, `EvaluateCompetencyQuestion` around
   3383–3530, and `ProducerInputFrontierIsSettledAndImmutable` around 4269–4285.
8. `specs/COVERAGE.md` around lines 315–416 and `docs/DETERMINISTIC-E2E-TEST-CHECKLIST.md` DET-E2E-169.
9. `docs/build-timeline/issues/ontology-evolution-contract/EV-9P5-frozen-producer-input-frontier.md`.
10. `docs/build-timeline/prd/ev9p-durable-producer-input-attribution.md` and
    `docs/build-timeline/grill-sessions/ev9p-durable-producer-input-attribution.md`; use links rather than copying
    their full narrative.
11. `docs/build-timeline/issues/ontology-evolution-contract/P-9P3-trace-bounded-frontier-cutoff-cas.md`, then
    `P-9P2-settled-frontier-race.md`. P-9P3 is the B proof; P-9P2 is only generic historical evidence.
12. `docs/build-timeline/handoff-plan/EV-9P4-canonical-producer-input-ledger-HANDOFF.md`, then the accepted P4
    production files and public seams listed below.
13. The authorization prerequisite test and protected EV-9P5 contract, both in full.
14. All four checkpointed production files, in full, followed by the frozen query seam. Only `core/commands.clj` is
    editable in this repair.

## Frozen behavioral inputs and hashes

Stop and report unexpected drift in any frozen input before implementation:

- `specs/ontology.allium` — `1a7544d0c41c7acdabe46a68a5b55ff5697ac9fb1a11e1ea7bd4b6de854a9215`;
- protected EV-9P5 contract — `277cdda7daf2b4c21bb4d3cd4c4f115183d8bb11b423eb5a66f98b85fd6fbe4e`;
- authorization prerequisite test — `f1efdcbbb1068ace83412c49983a5158bf8c58b165748a658cfb585c7a567b12`;
- EV-9P5 issue — `0d6e68b5fc8e202851d52ff56963cc6d889c104338d714ac0d051fc2951331dc`;
- EV-9P PRD — `8961104a073d1a0e9ea600e41d7a0ff538bfc816cb94dc1efe5e762dcb13f752`;
- EV-9P grill dossier — `d1015d21e48084af351127a04a30333ef227a87046b3087a473c414067b316ee`;
- P-9P3 accepted closeout — `3e280e159c6d96fbce37170157825918a20ec56d0360772afb02b25751c57271`;
- P-9P2 historical closeout — `8c058e1f56209cad2fd02abf1e6ef7e40f1889cda37064e77b1a910b22178616`;
- EV-9P4 handoff — `64709d095245c6c32a47ed4ee4f1e25dbff3e58eeb09605c654f79995290a732`;
- `specs/COVERAGE.md` — `b8f5aeae2d4daeda0da7b9b05d97b6588876ba84217a1f2a3e934502ae243b73`;
- deterministic checklist, with DET-E2E-169 still unchecked —
  `073b3b4a3a0c14fd515570422cefd01a9ea3e73b0251d726b851da9fbe8930ed`;
- root `CONTEXT.md` — `cbe8f61502d56e4052e25bff9f2bed3b8b19517b8dd49a1b93c87c4778da5872`;
- Ontology `CONTEXT.md` — `f4bde850a454e3d1977a202db854a645bd67cdb87d0dd092341d8a16a4347982`;
- project `AGENTS.md` — `8cd00bf3560dd29d494091ea6bc21d176b34338ae095b18eee85518b532cdc66`;
- `docs/ORC-PRINCIPLES.md` — `6ff6843fe06ae8ef1295ffe002fe2f1cf52a0405397037ddaf5de2d48c9d8d45`.

Accepted P4/public source hashes:

- `ontology/interface.clj` — `a8c4d0ec6a60418249da6827094e8712dada64886b7b92ee221701d5b91fcc87`;
- `ontology/interface/schemas.clj` — `90c5b1e1084e0ffd9b381c266e3dbdc9e88f58df0f22e9e9c6365d03c36e9734`;
- `ontology/core/read_models.clj` — `263c09c2c513d7a1e0645f5d1816b209767db816b8a3f16f34adf6f1dae0a01f`;
- `ontology/core/queries.clj` — `c1bef3ba440b70eb18d1c929d166cb998ccd89c724abaf3761a932203fa0875a`;
- current authorized `ontology/core/commands.clj` —
  `0198d5300d71cdeff3fc7e8c57506c4a2747546c7f92234c75987ec63a65011a`.

Those P4 hashes are historical read-first provenance, not the lifecycle-repair checkpoint. Before this repair, the
accepted P5 implementation under inspection has these exact current hashes; stop if any differs before editing:

- `ontology/interface.clj` — `d7a75cb2f8bd5dd77fb583d99681535ef6dc83238e34b28ee06d5525b93b98c5`;
- `ontology/interface/schemas.clj` — `516b620816f610caa8ac9cfdd1b7872663f46330f8f8524b967060147d27b887`;
- `ontology/core/read_models.clj` — `6b06d8f54eeae4cf67daab4a7d648123bd46fafda9a3a1991dcc704a9a37e34e`;
- `ontology/core/commands.clj` — `e9b530048aaa0e29bb1522b450768d931dd92b7c10fe9185108822adcc87d130`.

The lifecycle repair itself is narrower than the original implementation allowlist: after confirming all four
checkpoint hashes, edit only `ontology/core/commands.clj`. The other three production files remain frozen.

## Historical pre-implementation seams — read-only provenance

This section records the real seams from which the original four-file P5 implementation was built. It is historical
context, not a description of the current repair checkpoint and not authorization to redo any landed P5 behavior.
At the checkpoint above, the wrapper already uses `dissoc :events`, replay already returns the complete five-key
result, the frontier schemas and exact two exclusion reasons already exist, the projection is already version 2, and
the P5 append/CAS flow already exists. Do not change those accepted results during this repair.

The public operation and signature remain the same. Before P5 its wrapper used `assoc :events`; the accepted current
checkpoint at `ontology/interface.clj:189–194` already uses this frozen form:

```clojure
(defn reconcile-competency-question-evaluation!
  [ctx params]
  (let [result (process-ontology-command
                ctx :ontology/reconcile-competency-question-evaluation params)]
    (if (::anom/category result) result (dissoc result :events))))
```

This is read-only historical context. Do not edit the wrapper, `process-ontology-command`, sibling wrappers, function
name/arity, or command schema in this repair.

Its closed command remains exactly `run-id`, `question-id`, and `execution-trace-id` plus Grain command envelope
(`interface/schemas.clj:2713–2720`). Do not add caller-authored frontier, cutoff, terminal fingerprint, catalog, or
settlement fields.

The accepted auth prerequisite is now opts-first (`core/commands.clj:2790–2794`):

```clojure
(defcommand :ontology reconcile-competency-question-evaluation
  {:authorized? tenant-scoped?}
  "Freeze one exact evaluation and its complete Producer admission snapshot."
  [{{:keys [run-id question-id execution-trace-id] command-id :command/id}
    :command :as ctx}]
```

The current checkpoint already reconstructs the exact five-key replay before settlement, ledger, storage, or policy
reads. Preserve it byte-for-byte.

The P4 read stays public, current, and unbounded:

```clojure
(ontology/get-producer-input-ledger ctx run-id) ; interface.clj:233–240
(rm/get-producer-input-ledger ctx run-id)       ; read_models.clj:4203–4232
```

The query remains the existing authorized `:ontology/get-producer-input-ledger` handler
(`core/queries.clj:60–70`). The accepted checkpoint already shares P4 composition with the internal bounded helper.
Do not edit it or add an option/new frontier query.

The current P4 composer is factored at `read_models.clj:4025–4232`: `producer-input-occurrences`,
`group-producer-input-occurrences`, `apply-producer-input-semantic-hashes`, and `get-producer-input-ledger`. Public
projections strip event IDs (`public-event`, line 4377), so bounded composition must first retain provenance-aware raw
event rows and causal owners, filter by cutoff, and only then call the shared canonical composer.

The accepted current schemas already include the closed frontier event, catalog `:input-frontier-id`, and exactly the
two successful absence reasons `:no-attributed-inputs` and `:no-durable-axiom-inputs`. They are frozen.

Current question projection events and handlers already embed the frontier under evaluation/catalog and expose only
frontier identity in run navigation. Question detail has no top-level frontier collection. The accepted declaration is:

```clojure
;; read_models.clj:4512–4514
(defreadmodel :ontology evolution-question-evidence
  {:events question-evidence-events, :version 2}
  [state event] (question-evidence* state event))
```

Version 2 is already proven against stale version-1 cache keys and is frozen in this repair.

The accepted current checkpoint already owns closed catalog construction, exact append order, and frontier projection.
Only the private commands-side settlement/topology/ownership and frontier-absence defects identified by the current
REDs remain actionable.

## Exact change

### 1. Resolve replay, Causal cutoff, and terminal fingerprint T

Keep the stable evaluation identity derived from `[run-id question-id execution-trace-id]`. Before every other
first-write read, tenant-scope a v3 event-store read for the exact evaluation trace's
`:sheet/tree-tick-completed` rows. Require one and only one row with `:status :completed` and `:root-status :success`;
zero, duplicate, changed, or nonsuccessful completion state conflicts without policy or mutation. Its store-assigned
UUIDv7 `:event/id` is the internal Causal cutoff. Do not use timestamps or trace UUID ordering.

Snapshot T as the ordered exact terminal rows for that trace, including event IDs and required status/root-status.
Initially T is exactly the successful singleton. Neither the cutoff nor T appears in any public result, event body,
projection, or digest.

### 2. Build one cutoff-bounded coordinate and settled ledger

The internal coordinate event set is exactly these 18 families:

1. `:ontology/evolution-source-pass-created`
2. `:ontology/container-selection-recorded`
3. `:ontology/container-extraction-attempt-recorded`
4. `:ontology/evolution-stage-completed`
5. `:ontology/evolution-stage-failed`
6. `:ontology/optional-stage-degraded`
7. `:ontology/source-refused`
8. `:ontology/source-pass-systemic-malformation-failed`
9. `:ontology/execution-failure-recorded`
10. `:ontology/concept-draft-recorded`
11. `:ontology/draft-quarantined`
12. `:ontology/accepted-draft-contribution-recorded`
13. `:ontology/attributed-relationship-draft-recorded`
14. `:ontology/attributed-model-output-recorded`
15. `:ontology/candidate-axiom-input-recorded`
16. `:ontology/producer-input-intake-failure-recorded`
17. `:ontology/producer-input-intake-recovery-recorded`
18. `:ontology/evolution-run-terminal`

Exclude `:ontology/concept-created`: its accepted contribution lands atomically. Run and tenant ownership are
authoritative from exact tags; reject tag/body spoofing and foreign-tenant rows. Concepts and Relationships are owned
by the attempt trace's terminal completion; Candidates by Model acceptance completion; failures by the failed
Execution; recoveries by the recovery Execution; structural facts without a trace by their own event ID. Compare event
IDs using the v3 UUIDv7 order already proved by P-9P3.

Read cutoff-filtered coordinate A, then enumerate every causally eligible started/selected/Model/draft/failure/recovery
path and fail closed unless it is settled exactly as `EvaluateCompetencyQuestion` specifies. Empty selection and a
missing accepted governing revision are blockers before policy, never exclusions. Compose the bounded P4 ledger only
from eligible provenance rows, preserving P4 payload/group/order/hash semantics, then read coordinate B. Require A=B
before policy. Late reconciliation of pre-cutoff work changes B; genuinely post-cutoff work is absent from both the
bounded frontier and bounded coordinate while remaining visible in the public P4 ledger.

For this repair, the initial tenant snapshot must expose exactly the 18 Ontology coordinate families plus
`:sheet/tree-tick-started`, `:sheet/execution-value-written`, and `:sheet/tree-tick-completed`. Keep the public/digested
coordinate itself exact18. Resolve the following settlement-owning seed keys from the published root topology through
ORC's real tenant-scoped value-log provenance:

- Model author: `:source-pass-id`;
- Model acceptance: `:source-pass-id`, `:authored-execution-trace-id`, and `:model-spec`;
- Extract: `:source-pass-id`, `:container-key`, `:model-spec-revision-id`, and `:model-spec`;
- Question evaluation: `:question-text`.

This enumeration is closed for P5 settlement. Framework/root inputs such as `:ontology-id` and `:evolution-run-id`
may legitimately resolve through the already-published root input context without their own value-write/reference row;
they are outside this settlement proof and must not make the accepted composed-root path fail.

The allowed ultimate producer is also closed:

- Model author `:source-pass-id` comes from the run-root dataflow;
- all three Model-acceptance settlement keys come from the published Model-author delegate role;
- Extract `:source-pass-id`, `:model-spec-revision-id`, and `:model-spec` come from the published Model-acceptance
  delegate role, while `:container-key` comes from the run-root dataflow;
- Question-evaluation `:question-text` comes from the run-root dataflow.

The published role identities must be derived from the immutable root topology, never accepted from caller claims.
When that topology advertises any of the closed settlement role names, it must contain every role required by the
bounded work exactly once; a missing role conflicts rather than acting as a wildcard. Duplicate role names remain
rejected by the existing public workflow-build validation before publication, and settlement must not silently
collapse an ambiguous topology map. A legacy/direct-execute root that advertises none of these role names may settle
only through exact self-tick seeds; it must not infer any non-self root/sibling producer role. This preserves the
frozen protected/retry/topology positive fixtures while making a partially advertised role map fail closed.
Model author, Model acceptance, and Extract are causally ordered sibling delegates under one root, so valid source
ticks need not be ancestors of the consumer. The ultimate writer must instead be the exact allowed root/role above,
belong to the same published root execution, and causally precede the consumer. A same-root earlier sibling with the
wrong published role remains invalid.

For each enumerated key, a declared source may identify a durable write by either its store `:event/id` or its
pre-append `:value-id`; do not use `(or :value-id :event/id)` in a way that hides the other valid identity. Follow
`:sheet/execution-value-referenced` chains, rejecting missing, foreign, ambiguous, or cyclic chains. The ultimate
write's blackboard key must equal the declared seed key. Root/sibling node-output writes legitimately have
`:tick-seed? nil`; require `:tick-seed? true` only for a self-tick seed created for the child. Immediate-parent
provenance is not a fail-open exception for an enumerated key: a declaration whose ID resolves nowhere is invalid
merely being parent-owned. A child-local write cannot satisfy a tuple that declares a different source tick. A
terminal belongs to a classified role only when both tick ID and sheet ID match the start.

Settlement must enumerate all pre-cutoff Source-pass, Model author/acceptance, selected Extract child, attempt, draft,
failure, and recovery work. Each selected key needs at least one successful terminal attempt, but bounded failed →
successful retries and zero-draft recovery remain valid. All bounded work must be terminal and reconciled. Every
successful attempt's `:drafts-produced` equals its exact Concept-draft count, including zero; every produced draft has
one terminal accepted contribution or quarantine. Extract is completed, no extraction failure/degradation/refusal is
left effective, and every intake failure has one valid recovery.

Ownership joins are fail-closed. A Relationship's run/pass/container, referenced attempt, and execution trace must
all agree, and the attempt must be successful. A Candidate's run/pass must equal its referenced accepted Model
output's run/pass. A recovery must reference a failure in the same run/pass, use a distinct valid terminal-success
execution, and be unique for that failure. Do not rely on delivery order or claimed IDs alone. Retain failed attempts
through their exact terminal ownership so a later valid retry can settle them; do not silently drop failed rows or
blanket-reject recovered history.

### 3. Persist and project one immutable Producer-input frontier

No action in this repair. The accepted checkpoint already has the closed
`:ontology/producer-input-frontier-recorded` schema/event with this exact body:

```clojure
{:frontier-id uuid
 :run-id uuid
 :ontology-id uuid
 :question-id uuid
 :evaluation-trace-id uuid
 :eligible-groups [...]
 :ineligible-occurrences [...]
 :frontier-digest-version "producer-input-frontier-v1"
 :frontier-digest "sha256:..."
 :frozen-at string}
```

Its frozen tags are exactly the set asserted at protected lines 680–687. Stable identity derives from
`run-id/question-id/evaluation-trace-id`, and the accepted digest already excludes source ledger digest, cutoff, T,
event IDs, timestamps, and delivery/projection order. Preserve these behaviors.

The accepted projection already embeds this public frontier under evaluation/catalog, exposes only its stable ID in
run navigation, and uses `:ontology/evolution-question-evidence` version 2. Interface schemas and read models are
frozen. Preserve the existing rebuild and stale-version-key proofs; do not edit or migrate them.

### 4. Feed one closed, kind-correct Producer policy

Invoke `:ontology/competency-question-producer-catalog-fn` exactly once only after settlement and A=B. Input keys are
exactly those asserted at protected lines 606–627: policy identity/version, run ID, closed Question data, published
behavior identity/version, ordered pass/selected-Container/governing-revision rows, and the closed public frontier
without cutoff/T. No current graph scan or free-form Evidence-gap authoring of membership.

Canonical candidate order is remodel-and-extract, per-Container extract-under-revision, graph-wide
reconcile-attributed-inputs, then apply-axioms. Reconcile consumes only eligible accepted-Concept/Relationship
references; Axiom consumes only Candidate references. Ineligible Relationships never cross-feed. The only successful
absence exclusions are `:no-attributed-inputs` and `:no-durable-axiom-inputs`.

The same protected failures, now identified as `.10`–`.13`, all return exactly `::anom/incorrect` and
`"Producer catalog must be the complete canonical durable v1 snapshot"`, with no predicate-specific public surface
and zero result facts. Preserve the protected independent one-false-predicate witnesses: missing structural coordinate,
collapsed all-selected-Containers Extract coordinate, duplicate coordinate, and order-only swap.

### 5. One append vector and atomic CAS

Append exactly once in this order: evaluation → frontier → catalog → ordered Producers → ordered exclusions. Catalog
schema/event/projected result adds `:input-frontier-id`; its public projection embeds the same frontier. Both catalog
digests bind the complete ordered bounded evidence and exact result.

CAS must use the atomic `cas-events` snapshot only. A pure reducer must rederive the exact cutoff-filtered Ontology B,
terminal fingerprint T, stable evaluation/frontier absence, and running lifecycle from that snapshot. Never reread the
event store or projections inside the predicate. Both a B-only late reconciliation and a T-only duplicate/changed
completion lose CAS with zero evaluation/frontier/catalog/Producer/exclusion facts. No retry, sleep, lock, process
coordinator, or new Grain primitive.

Running lifecycle is an independent CAS condition, not part of B. Reject the append if `cas-events` contains the
run-owned `:ontology/evolution-run-terminal` fact, even when that fact's store-assigned ID is after the fixed cutoff.
Do not move the terminal into the cutoff-bounded coordinate: the accepted regression specifically proves that a
post-cutoff terminal transition must lose CAS while B and T remain unchanged. Use only the atomic snapshot already
provided to the predicate; do not reread, retry policy, or weaken the regression.

Stable identity absence is also independent. In the atomic `cas-events`, require both no matching `evaluation-id` and
no matching deterministic `frontier-id`. The frontier schema intentionally carries evaluation identity only in tags,
so compare `:frontier-id` directly. Preserve the exact CAS subscription set: exact18 plus
`:sheet/tree-tick-completed`, `:ontology/competency-question-evaluated`, and
`:ontology/producer-input-frontier-recorded`—21 families total. Do not add starts or value writes to CAS, reread them
inside the predicate, or introduce the rejected broader child-terminal fingerprint.

Exact replay reconstructs and returns:

```clojure
{:run-id run-id
 :question-id question-id
 :evaluation-id evaluation-id
 :producer-input-frontier complete-public-frontier
 :producer-catalog complete-public-catalog}
```

It must do so before terminal, settlement, ledger, storage, or policy reads and append nothing.

### 6. Return the exact public success shape

No action: the accepted frozen wrapper already returns anomalies unchanged and removes adapter bookkeeping with
`dissoc :events`. First-write and replay already return exactly the five keys above. Do not edit the interface.

## Strict one-test-at-a-time TDD cycle list

All earlier tests are frozen. The current production checkpoint is `e9b530…`; do not revert it to recreate historical
REDs. Reproduce the corrected aggregate at **27 tests / 1,005 assertions GREEN** and the legacy zero-role regression at
**1/43 GREEN**, then reproduce the post-cutoff-attempt RED exactly at **1 test / 36 assertions / 33 passed / 3 failed /
0 errors**. Never refactor while RED.

1. **Post-cutoff attempt RED.** Change only the commands-side settlement reducer so selected-Container satisfaction
   is derived from the already cutoff-bounded attempt collection, never unbounded settlement events. A selected key
   needs a bounded successful terminal; an empty bounded attempt set is not extraction completion. Post-cutoff attempt,
   terminal and stage facts remain irrelevant.
2. **Focused GREEN.** Require post-cutoff attempt `1/36` GREEN, legacy zero-role `1/43` GREEN, role-map integrity
   `2/46` GREEN, wrong producer-role `1/56` GREEN, genuine composed root `1/87` GREEN, and protected paths GREEN.
3. **Full accepted P5 regression.** Require **27 tests / 1,005 assertions GREEN twice** plus both new regressions
   GREEN twice, covering protected P5,
   lifecycle, authorization, B/T CAS, retry/recovery, composed, topology, missing-parent seed, foreign-seed ancestry,
   wrong producer-role, role-map integrity, ownership, completeness, and frontier identity.
4. **Adjacent contracts.** Rerun EV-9P1–P4 at `4 tests / 1,389 assertions` GREEN.
5. **Concurrency/storage tracer — `concurrent-first-writers-converge-and-file-store-rebuild-is-identical`.** Produce
   one winner/one conflict/exact replay, then clear L1 and prove full frontier/catalog file-store reconstruction without
   recomputation. Seed or retain an old-version cached folded state (or use an equivalent direct version-key witness),
   then prove the version-2 projection cannot consume it and fully refolds the frontier-aware state from the event log.
6. **Obligation-map tracer — `obligation-map-is-the-exact-ev9p5-slice`.** It should remain green throughout; verify it
   still names exactly the eight P5 IDs.
7. **Refactor only at full GREEN.** Remove duplication/deepen private modules without altering public surfaces, then
   rerun protected P5 twice, the auth prerequisite twice, and adjacent EV-9P1–P4.

## Historical original-implementation allowlist

The original P5 implementation changed these four files before this repair checkpoint:

- `components/ontology/src/ai/obney/orc/ontology/interface.clj` — the original slice changed only
  `reconcile-competency-question-evaluation!`, preserving anomalies and stripping `:events` from success.
- `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj` — frontier event schema and frontier-bound
  catalog schema/reason closure.
- `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj` — provenance-aware bounded P4 composition,
  settlement/coordinate reducers, frontier projection, evaluation/catalog nesting, run frontier-ID navigation, and
  the required `:ontology/evolution-question-evidence` Grain version bump from 1 to 2.
- `components/ontology/src/ai/obney/orc/ontology/core/commands.clj` — replay-first command, cutoff/T reads, A/B
  settlement and policy orchestration, ordered event construction, and one atomic CAS predicate.

This four-file list is retained only to explain the already-produced checkpoint. It does not authorize repair edits.

## Editable settlement-repair allowlist

Only `components/ontology/src/ai/obney/orc/ontology/core/commands.clj` may change. In the existing evaluation append
path, deepen the private snapshot classification, `frontier-coordinate`, `coordinate-settled?`, and atomic CAS
predicate exactly as specified above. Public interfaces, schemas, projections, digest shape, exact18 coordinate,
evaluation T, and returned data remain frozen. If any other production or test file appears necessary, stop and report
the root cause to the orchestrator; do not expand scope yourself.

## Do NOT touch

- Do not edit any accepted EV-9P5 regression named in this handoff, the protected contract, authorization prerequisite,
  EV-9P1–P4, or stale EV-9A tests.
- Do not edit `specs/*.allium`, coverage/checklist, issue, PRD, dossier, README, glossary, ADR, this handoff, or any
  other documentation.
- Do not edit anything in `ontology/interface.clj`. Do not edit `core/queries.clj`, ORC service, Grain, processors, workflows,
  `central_evolver.clj`, `evolution_review.clj`, or `extraction_attribution.clj`.
- Do not change `process-ontology-command`, sibling wrappers, the evaluation wrapper's name/arity, anomaly values, or
  any other public signature. Do not retain or re-add `:events` on an evaluation success.
- Do not add a frontier query/public option, caller-authored cutoff/frontier/catalog, current graph scan, URI/endpoint
  ownership inference, timestamp/trace-UUID ordering, or public cutoff/event IDs.
- Do not change the public P4 ledger's current/unbounded meaning or duplicate its canonical implementation.
- Do not turn empty selection or missing revision into exclusions; do not cross-feed evidence kinds.
- Do not add internal retry, lock, sleep, spin, global/process coordinator, new Grain primitive, new ORC node,
  dependency, generated file, cache, or hydration workaround.
- Do not edit the accepted `:ontology/evolution-question-evidence` version 2 declaration, and do not invent a migration,
  cache-clear, or public invalidation command. Its existing Grain `(read-model name, version)` key proof is frozen.
- Do not stage, commit, deploy, clean, remove, revert, or kill unrelated processes.

## Test capabilities, adversarial append seams, and historical prototype evidence

The protected contract uses deterministic published ORC `:code`/`:delegate` fixtures, an injected Producer-policy
capability, P4's injected semantic-hash capability, and latches to place races. These are testability capabilities, not
permission to mock private production collaborators. It uses a real tenant-scoped in-memory Grain store and real local
file store/rebuild. It contains no TODO, stub, or skeleton.

Exactly two protected direct `es/append` calls are intentional adversarial seams, not production write patterns:

- lines 700–711 append a duplicate/changed `:sheet/tree-tick-completed` row to isolate T-only drift;
- lines 713–737 append a schema-valid, distinct Relationship occurrence owned by a pre-cutoff trace to isolate B-only
  drift.

Production must emit domain facts only through the existing command result and one Grain append vector.

P-9P2 is historical generic/unbounded coordinate-sandwich evidence. It did not prove trace-bounded membership,
cutoff-relative recovery, or terminal fingerprint T. P-9P3 is the accepted historical **B — trace-bounded frontier**
mechanism proof: 20 schedules over in-memory and SQLite, byte-identical cold runs, all 18 families/six ownership
classes, B-only and T-only races, and honest LMDB/PostgreSQL unavailability. Its wipe-me source was deleted after 5/5
inspection and is not recoverable from Git. P-9P3 owned `0 obligations, 0 covered, 0 uncovered`; it is evidence for the
mechanism, never a substitute for this protected public production contract.

## Verification and orchestrator live QA

During implementation, run the smallest named protected test for each TDD cycle, then all accumulated P5 tests. At
the end, report exact counters from two fresh full-namespace invocations. Preserve the original accepted RED
`8 tests, 306 assertions, 258 passed, 48 failed, 0 errors` in the report.

The main-thread orchestrator—not the implementer's self-report—will independently:

1. recompute every frozen input and verify only `ontology/core/commands.clj` changed from the four-file P5 repair
   checkpoint; verify `ontology/interface.clj`, `ontology/interface/schemas.clj`, and `ontology/core/read_models.clj`
   retain their frozen checkpoint hashes, and capture the commands file's pre/post SHA-256;
2. rerun settlement completeness, composed provenance, topology, missing-parent seed, foreign-seed ancestry, wrong
   producer-role, role-map integrity, ownership, positive retry/recovery, frontier identity, and lifecycle regressions
   twice; rerun the auth prerequisite twice and P5 protected namespace twice;
3. rerun adjacent EV-9P1–P4 contracts, then the smallest Ontology/ORC gates in proportion to the change, reporting any
   known downstream EV-9A failure rather than calling the brick green;
4. drive live public QA with real Grain command dispatch, event-log readback, Question/run projections, current P4
   versus bounded frontier, pre/post-cutoff races, failure/recovery, exact replay, B-only/T-only/lifecycle CAS, concurrent
   callers, L1 clear, inline storage, and real LocalFileStore physical evidence; seed/read an old version-1 cached
   `:ontology/evolution-question-evidence` fold or an equivalent direct version-key witness, then prove version 2 does
   not return the stale pre-frontier shape and fully refolds the frontier-aware state from the event log;
5. run `allium check specs`, `allium analyse specs`, and `/weed` in check mode, classifying every divergence and
   confirming no spec/test weakening;
6. run `git diff --check` over the allowlist and capture all post-change SHA-256 hashes;
7. inspect for stale ORC-working-directory JVMs before/after without killing unrelated processes.

The expected unchanged Allium baseline for this historical P5 execution was: plan `927 obligations / 927 unique`;
ontology diagnostics `94` (`89` information, `5` warnings); all-spec diagnostics `168` (`135` information,
`33` warnings); `0` errors and `0` process findings. Subsequent inspected EV-9A tends changed only the obligation
partition to the current `922/922`; the diagnostic counts remain unchanged. This warning-bearing baseline is not a
clean check. The historical before-implementation coverage was
`84 obligations, 71 covered, 13 uncovered`. EV-9P5 owns exactly eight; report exactly
`8 obligations, M covered, K uncovered` with a reason for every uncovered obligation and every mock/stub/TODO/skeleton.
The completed inspection reports `8 obligations, 8 covered, 0 uncovered`; current coverage is
`84 obligations, 79 covered, 5 uncovered`, and DET-E2E-169 is checked.

## Dependency rule and cadence

**Dependency rule (verbatim):** if a slice's handoff needs an earlier subagent's *real produced API*, do NOT pre-write
it; craft it **after** the blocker lands and is inspected, from the real signatures.

EV-9P5, EV-9P4, P-9P2 and P-9P3 are independently accepted. The orchestrator may now regenerate EV-9A's protected
contract from P5's real frontier API, but must author EV-9A's handoff only after that genuine RED is independently
inspected. EV-9PI remains later, after EV-9P1–P5, EV-9C, and EV-11. No commit/stage/deploy at any cadence point unless
the user explicitly asks.

## Disciplines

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

Project binding: use `/inspect-orc`; independently verify returned values, event log, projections, Allium check/analyse,
`/weed`, exact obligation accounting, and no protected-test/spec weakening. No commit/stage/deploy/cleanup.
