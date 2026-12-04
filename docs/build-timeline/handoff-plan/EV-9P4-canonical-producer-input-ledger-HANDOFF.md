# EV-9P4 handoff — Canonical Producer input ledger

## Status and accepted checkpoint

EV-9P1 through EV-9P4 are implemented and independently accepted. The final root-owned protected EV-9P4 contract is
frozen at SHA-256 `2dc183b039939f8ac0963938cb2f158fffe4623e15429a0433ce93759aade21d`. It owns exactly four
Allium obligations and passed twice at 183 assertions per run. The adjacent EV-9P1 through EV-9P4 contracts passed
1,389 assertions, and the ORC-service brick passed. Fresh `/inspect-orc` accepted the implementation; `/weed` reports
`4 obligations, 4 covered, 0 uncovered` with no slice divergence. Do not redispatch or restart this handoff.

The original protected contract first established this genuine compile RED through the intended public interface:

```bash
clojure -M:dev:test -e "(require 'ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test) (let [r (clojure.test/run-tests 'ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test)] (println \"EV9P4-COUNTERS\" (select-keys r [:test :pass :fail :error])))"
```

```text
Syntax error compiling at (ai/obney/orc/ontology/ev9p4_producer_input_ledger_contract_test.clj:679:26).
No such var: ontology/get-producer-input-ledger
```

This was reproduced after propagation before implementation. The failure was the missing production
boundary, not a reflected lookup, sentinel, fixture failure, stale JVM or false-green harness. The test namespace does
not load, so it correctly reported no test counters until the public var existed.

The repository is intentionally dirty with other users' and agents' work. Preserve every unrelated change. Do not
stage, commit, clean, revert, remove or deploy anything.

## Suggested skills for future maintenance

Use `tdd`, `grain-schema`, `grain-read-model`, and `grain-query-handler` for any future behavioral change. This is a
read-only composed query, so `grain-command-handler` is not needed and must not be used to invent writes. Any future
change requires a new main-thread `inspect-orc` pass with independent Allium check/analyse, `/weed` in check mode, and
an exact obligation audit.

Do not invoke `tend` or edit Allium. The observable behavior and bridge are ratified and the protected contract is
already propagated.

## Read first

Read these completely and in order before changing production:

1. `AGENTS.md`, including the spec-integrated inspection extension.
2. `/Users/darylroberts/.codex/memory/orc-grain-onboarding.md`.
3. `docs/ORC-PRINCIPLES.md`, especially events-first state, tenant-scoped reads, public projection readback and
   adversarial verification.
4. `/Users/darylroberts/.agents/skills/tdd/SKILL.md` and its required references.
5. `.agents/skills/grain-schema/SKILL.md`, `.agents/skills/grain-read-model/SKILL.md`, and
   `.agents/skills/grain-query-handler/SKILL.md`.
6. Root `CONTEXT.md` and `components/ontology/CONTEXT.md`; use their ubiquitous language verbatim.
7. `specs/ontology.allium`, focusing only on the four obligations named below.
8. `docs/build-timeline/grill-sessions/ev9p-durable-producer-input-attribution.md`, especially “Ratified EV-9P4
   public bridge” and “Canonical order.”
9. `docs/build-timeline/prd/ev9p-durable-producer-input-attribution.md`.
10. `docs/build-timeline/issues/ontology-evolution-contract/EV-9P4-canonical-producer-input-ledger.md`.
11. `components/ontology/test/ai/obney/orc/ontology/ev9p4_producer_input_ledger_contract_test.clj` in full. It is the
    protected public oracle; do not copy its private helpers into production.
12. The accepted EV-9P1, EV-9P2 and EV-9P3 protected contracts, handoffs and issues for provenance meaning. Their
    historical prose is context only; the current production signatures below are authoritative.
13. Every production file in the editable allowlist, then every frozen source listed below.

## Frozen behavioral inputs and hashes

These hashes identify the accepted closeout checkpoint. Stop and report unexpected drift before using it downstream:

- `specs/ontology.allium` — `85e79efc83b6d344415753a5c5779ced7037fc81c0399af64cb8379751fcd27b`
- protected EV-9P4 contract — `2dc183b039939f8ac0963938cb2f158fffe4623e15429a0433ce93759aade21d`
- EV-9P4 issue — `0a7931578524c6290245ba4cee5843163ff755f3ff47d8486ebac54e650c0ef0`
- EV-9P grill dossier — `cfd80f2691e508550b55ea484d5e53868bdb497c12202af009c217061615ddfe`
- EV-9P PRD — `528129b431cfbf588f508da48b2e59287855ac4aff4191fb118d06207687bc0b`
- root `CONTEXT.md` — `e029dbb80e2a1c5585a41eb716edd1aeede29eab22e459fb3af575727e196fde`
- Ontology `CONTEXT.md` — `f4bde850a454e3d1977a202db854a645bd67cdb87d0dd092341d8a16a4347982`
- `AGENTS.md` — `8cd00bf3560dd29d494091ea6bc21d176b34338ae095b18eee85518b532cdc66`
- `docs/ORC-PRINCIPLES.md` — `6ff6843fe06ae8ef1295ffe002fe2f1cf52a0405397037ddaf5de2d48c9d8d45`
- `specs/COVERAGE.md` — `30c968f6d9ae63bc1fd30672ce15b871e9b1d84418b6efc48ff6b309861e01d8`
- deterministic E2E checklist, with DET-E2E-168 closed and downstream DET-E2E-167/169/170 open —
  `fb35c76f414bfa7a1b4e10cecb35043ef858dd9abe696979b0af4b3936459ef8`

## Accepted real seams and implementation boundary

### Implemented production files — exactly four

- `components/ontology/src/ai/obney/orc/ontology/interface.clj` —
  `a8c4d0ec6a60418249da6827094e8712dada64886b7b92ee221701d5b91fcc87`
- `components/ontology/src/ai/obney/orc/ontology/interface/schemas.clj` —
  `90c5b1e1084e0ffd9b381c266e3dbdc9e88f58df0f22e9e9c6365d03c36e9734`
- `components/ontology/src/ai/obney/orc/ontology/core/read_models.clj` —
  `263c09c2c513d7a1e0645f5d1816b209767db816b8a3f16f34adf6f1dae0a01f`
- `components/ontology/src/ai/obney/orc/ontology/core/queries.clj` —
  `c1bef3ba440b70eb18d1c929d166cb998ccd89c724abaf3761a932203fa0875a`

No new production file was added. These are accepted outputs, not a live edit allowlist.

### Frozen read-only production and upstream

- `components/ontology/src/ai/obney/orc/ontology/core/commands.clj` —
  `1e35a7b4e08546c8291b8aab62ad484ad72d9c0665abc010f05bab4dfefc8d09`
- `components/ontology/src/ai/obney/orc/ontology/core/evolution_review.clj` —
  `04c04e629be05fa04a0aa1960f9d6cb4d5aa776b944b0ca22aaeb39166b22993`
- `components/ontology/src/ai/obney/orc/ontology/core/extraction_attribution.clj` —
  `f55b33afee157279e69ad7b68cb2dd1d3314ac55e711b163bd776bb277d64294`
- ORC public canonical/value-log interface —
  `4884886235a6018e2f9c1a2efc5e763ca4a167b2da37e3c2a37c9dff2134dbdc`
- ORC value-storage implementation —
  `9f0fe9d609539a03c000b4dd1ebd4b0eda6a117cf4a4073f4bec83c833ed45af`
- all commands, events, processors, workflows, prior protected contracts, specs, tests and documents.

The real accepted read seams are:

```clojure
(rm/get-evolver-run ctx run-id)
(rm/get-source-passes ctx run-id)
(rm/get-attributed-relationship-drafts ctx run-id)
(rm/get-attributed-model-outputs ctx run-id)
(evolution-review/get-concept-drafts ctx run-id)
(evolution-review/get-accepted-draft-contributions ctx run-id)
```

The public wrappers already expose the last five through `ontology.interface`. In production `read_models.clj`, use
its existing projections/helpers directly and add only the composed ledger helper. Do not route an internal query
back through the public query processor.

`orc/canonical-content-bytes` and `orc/canonical-content-hash` are the accepted canonical-v1 seams. Direct event-store
reads use the tenant-scoped v3 protocol and must pass `:tenant-id` explicitly.

## Exact change

### 1. Public interface and closed query schema

Add exactly this public read:

```clojure
(get-producer-input-ledger ctx run-id)
```

It dispatches `:ontology/get-producer-input-ledger` through the existing `process-ontology-query`. Like the other
EV-9P public reads, it explicitly returns `::anom/forbidden` when `:tenant-id` is absent. Add the closed query schema:

```clojure
[:map {:closed true}
 [:query/id :uuid]
 [:query/timestamp :any]
 [:query/name [:= :ontology/get-producer-input-ledger]]
 [:run-id :uuid]]
```

The deny-by-default handler must declare `{:authorized? tenant-scoped?}`. It first proves the tenant-visible run with
`rm/get-evolver-run`; an unknown or wrong-tenant UUID returns `::anom/not-found`. Do not make an unknown run look like
an empty ledger. A known run with no inputs returns the exact empty ledger and its digest.

### 2. Exact returned shape

Success has exactly these top-level fields:

```clojure
{:run-id run-id
 :version "producer-input-ledger-v1"
 :eligible-groups [...]
 :ineligible-occurrences [...]
 :digest "sha256:..."}
```

Each entry has exactly:

```clojure
{:kind :accepted-concept|:attributed-relationship|:candidate-axiom
 :canonical-payload "base64:nippy-canonical-v1:<base64 canonical-v1 bytes>"
 :semantic-payload-hash "<nonblank String>"
 :occurrence-references [uuid ...]
 :eligible true|false
 :ineligibility-reason nil|<existing Relationship invalidity keyword>}
```

Use `orc/canonical-content-bytes`, Base64 and the literal prefix `base64:nippy-canonical-v1:` to frame accepted
Concept semantic maps exactly like existing copied Relationship/Candidate payload Strings. Do not serialize with
`pr-str`, JSON, current map order or caller representations.

### 3. Compose exact durable evidence; add no stored ledger

Build the ledger at read time from:

- accepted draft contributions and their Concept drafts;
- accepted EV-9P1 Attributed Relationship-draft occurrences;
- accepted EV-9P2 Attributed Model outputs and their Candidate axiom inputs;
- the exact tenant-scoped durable `:ontology/concept-created` fact for every contribution's `:concept` UUID.

Resolve Concept creation facts with one tenant-scoped v3 read over `:ontology/concept-created`, then index by
`:concept-id`; constrain the read by exact contributed Concept identity tags when supported by the current protocol.
Never read creation semantics from `:ontology/concepts`, `get-concept-by-id`, a URI lookup, current graph state or a
mutable Concept projection. Select exactly `:uri`, `:label`, `:description`, `:scope`, `:broader`, `:indicators`,
`:kind`, and `:type` from the durable creation event. Exclude Concept ID, ontology/provenance, minting revision,
timestamps, event envelope, `:narrower`, `:related`, and every later update.

Do not append a ledger event, register a ledger event schema, add a ledger `defreadmodel`, create a stored ledger
entity, add EvolverRun/SourcePass ledger navigation, or modify a projection version. `read_models.clj` receives a
pure/composed helper only; durable ownership remains in the accepted upstream facts.

### 4. Canonical occurrence coordinates and grouping

Derive Source-pass order from `rm/get-source-passes`, never append/projection arrival order. The kind rank is exactly:

```clojure
{:accepted-concept 0 :attributed-relationship 1 :candidate-axiom 2}
```

The protected oracle fixes total coordinates as follows:

- accepted Concept: Source-pass index, kind rank 0, selected-Container index, attempt Execution causal index,
  Concept-draft `:authored-ordinal`, contribution UUID;
- Attributed Relationship: Source-pass index, kind rank 1, selected-Container index, attempt Execution causal index,
  Relationship occurrence `:authored-ordinal`, Relationship-draft UUID;
- Candidate axiom: Source-pass index, kind rank 2, accepted Model-output coordinate within that pass, Candidate
  `:authored-ordinal`, Candidate-input UUID. The accepted one-output-per-pass invariant makes that Model coordinate
  singular; preserve the protected oracle's equivalent zero placeholders rather than inventing timestamp order.

Resolve attempt/Container and causal Execution coordinates from the accepted run/pass projections plus durable
`:sheet/tree-tick-started` event order, as the protected independent oracle demonstrates. Do not order by timestamps,
UUIDs except the final stable tie-break, map/set iteration, endpoint matching, event reconciliation order or current
graph scans.

Sort all eligible occurrences by the full coordinate. Group only by `[kind canonical-payload]`, retaining the first
occurrence position and every UUID reference in sorted occurrence order. Never group by semantic or upstream hash.
Sort invalid Relationship occurrences by their full coordinate and return each as its own singleton ineligible row;
value equality and collisions do not group them.

### 5. Semantic-hash capability and anomalies

The optional injected capability is exactly:

```clojure
:ontology/producer-input-ledger-semantic-hash-fn
(fn [canonical-payload-string] nonblank-hash-string)
```

Absent capability defaults to `orc/canonical-content-hash`. Validate a configured capability is a function. Invoke it
only after payload derivation, ordering and grouping, exactly once per returned eligible or ineligible entry, passing
the exact final public canonical-payload String. A nil, non-String or blank result returns `::anom/incorrect`; a thrown
invocation returns `::anom/unavailable`. Return only the anomaly—never a partial ledger—and append nothing.

The capability supplies only `:semantic-payload-hash`. It must not affect canonical payload derivation, eligibility,
grouping, ordering, occurrence references, ineligibility reason, upstream `:payload-hash`, facts or projections.
Distinct payloads remain distinct when the capability deliberately returns one colliding String for all entries.

### 6. Whole-ledger digest

After every entry hash is present, compute the digest with `orc/canonical-content-hash` over this exact body:

```clojure
{:run-id run-id
 :version "producer-input-ledger-v1"
 :eligible-groups eligible-groups
 :ineligible-occurrences ineligible-occurrences}
```

The injected entry-hash capability does not replace this digest function. Because the entry hashes are inside the
body, a collision-bearing returned body has its independently recomputed, correspondingly different digest. Exclude
only the digest field itself, timestamps, event IDs, projection/delivery order and caller representations.

### 7. Storage and rebuild independence

The ledger reads copied, bounded domain evidence and exact Concept-creation events; it does not rehydrate the original
ORC value-log payloads. Therefore inline and file-backed intake with the same stable identities must return
byte-equivalent ledgers even while every real descriptor-backed value object is withheld. Repeated reads, invalid or
colliding capability reads, post-Concept-update reads and L1 projection rebuilds append no facts or empty
transactions. Do not add file-store fallback, hydration, retry, cache or current-value dependence to make the test
pass.

## Historical TDD cycle list — completed one protected tracer at a time

Keep one vertical red → green → refactor loop at a time. After every green, re-run the whole protected namespace to
ensure the earlier tracer remains green.

1. **Public boundary RED.** Add only the interface wrapper, closed schema and authorized query handler. The namespace
   must compile; the empty known-run case becomes the next behavioral RED while missing tenant is forbidden and
   unknown/wrong-tenant is not found.
2. **Empty composed ledger.** Add the minimum read helper returning the exact v1 empty body and canonical digest for a
   known run. Prove read-only behavior.
3. **Accepted Concept tracer.** Join contribution → draft → attempt/pass → exact tenant event; frame only the eight
   creation fields. Prove later public Concept mutation cannot affect payload/hash/digest.
4. **Relationship tracer.** Add eligible Attributed Relationship occurrences using copied payloads and exact
   provenance coordinates; retain malformed occurrences as separate reasoned ineligible rows.
5. **Candidate tracer.** Add Candidate axiom occurrences from accepted Attributed Model output in Source-pass/authored
   order.
6. **Canonical ordering tracer.** Reconcile fixtures in deliberately noncanonical order and derive pass, kind,
   Container/attempt/authored/UUID order from durable causal evidence.
7. **Value grouping tracer.** Group equal eligible `[kind payload]` values at earliest occurrence and preserve every
   ordered UUID; keep value-distinct entries separate under colliding upstream hashes.
8. **Injected collision tracer.** Call the unary capability once per returned entry after derivation; prove collision
   changes only returned entry hashes and the digest implied by that body.
9. **Capability failure tracer.** Cover non-function, nil, non-String, blank and thrown cases with exact anomaly
   categories, no partial ledger and zero mutation.
10. **Storage/rebuild tracer.** Withhold real file-backed objects, mutate the public Concept, clear L1 and prove repeated
    inline/file-backed ledgers remain byte-equivalent and facts unchanged.
11. **Refactor.** Remove duplication and improve names only while the complete protected contract stays green. Do not
    broaden semantics or replace the independent test oracle with production helpers.

## Accepted verification and live QA record

The implementation and independent inspection completed these gates:

1. Recompute every frozen input and editable-source pre-hash. Stop on unexpected drift.
2. Capture the initial compile RED exactly as above; do not edit the protected contract.
3. Run the TDD cycles and preserve each observed RED/green transition in the report.
4. Run the protected namespace twice from fresh Clojure invocations. Report exact tests/assertions/failures/errors.
5. Run adjacent EV-9P1, EV-9P2 and EV-9P3 protected namespaces, then the smallest Ontology brick gate. Classify every
   pre-existing/broad failure; do not call a non-zero broad gate green.
6. Live-QA through the public interface using real Grain v3 event storage and projection readback: known empty run,
   populated ledger, missing tenant, unknown run, wrong tenant, Concept update, collision capability, invalid
   capability, L1 rebuild, inline storage and real LocalFileStore with descriptor objects withheld. Confirm event
   counts before/after every read-only adversary.
7. Run `allium check specs` and `allium analyse specs`; compare exact severities/counts with `specs/COVERAGE.md`. The
   accepted warning-bearing baseline is not described as clean.
8. Run `/weed` in check mode across the EV-9P4 spec and the four production seams. Classify every divergence as spec
   bug, code bug, aspirational design or intentional gap. Report exactly
   `4 obligations, M covered, K uncovered`, with a reason for every uncovered item and every mock, stub, TODO or
   skeleton. Confirm no `specs/*.allium` edit and no weakening after RED.
9. Run `git diff --check` over the four editable files and capture their post-change SHA-256 hashes.
10. Check for ORC-working-directory JVMs before and after. Do not leave a stale test process. Do not kill unrelated
    JVMs; if process inspection is unavailable, report that limitation faithfully.

The main-thread orchestrator independently ran `/inspect-orc`, re-ran the proof, re-read all four changed files, tried
to break collision/grouping/event-read/storage claims, and accepted the slice. The Ontology brick retains the known
EV-9A structural-superset failure and is not reported as green. Allium remains at its warning-bearing baseline: 94
ontology diagnostics and 168 across all specs, with zero errors and zero process findings.

## Do NOT touch

- Do not edit `specs/*.allium`, the protected EV-9P4 test, any prerequisite test, issue, PRD, grill dossier, glossary,
  coverage ledger, checklist, README, walkthrough, ADR or this handoff.
- Do not edit commands, events, processors, workflows, `central_evolver.clj`, `evolution_review.clj`,
  `extraction_attribution.clj`, ORC service or Grain.
- Do not add a ledger event, event schema, command, `defreadmodel`, stored entity, run/pass navigation, processor,
  cache, file-store read, hydration path or coordinator.
- Do not use current Concept projections, URI lookup, graph scans, endpoints, timestamps, UUID sort, append order,
  projection order, map/set iteration or caller payloads as semantic truth/order.
- Do not group by hashes, drop provenance references, group malformed occurrences, truncate payloads, or treat
  Candidate axiom inputs as accepted Axioms.
- Do not let the injected capability influence anything except returned entry hashes, and do not use it as the
  whole-ledger digest function.
- Do not add dependencies or generated files. Do not stage, commit, deploy, clean, remove or revert.

## Dependency rule and cadence

P-9P2 is now open as the next planned prototype cadence gate and must use this inspected real public signature,
returned shape and production hashes. EV-9P5 remains downstream of that prototype decision; do not write its handoff
until P-9P2 is captured and independently inspected.

## Accepted report

Accepted evidence: exact changed paths and post-hashes are frozen above; the protected contract passed twice at 183
assertions per run; adjacent EV-9P1 through EV-9P4 passed 1,389 assertions; public readbacks proved zero ledger-read
events, ordering/grouping/collision adversaries, immutable Concept-update semantics and inline/file-store/rebuild
parity. The full ORC-service brick passed. `/weed` found no slice divergence and reports
`4 obligations, 4 covered, 0 uncovered`.

## Disciplines

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions.
  Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or
  the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can
  fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal
  (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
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

Project binding: use `/inspect-orc`; verify returned values plus projections and the event log; no
commit/stage/deploy/cleanup.
