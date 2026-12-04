# 31. Description index on the lib index layer; reranker plug-ins

**Type:** AFK
**Repo / lane:** orc
**User stories:** 43, 44 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
The description corpus becomes a lib index over the derived description field, on the ColBERT companion. ORC's LLM reranker and the domain penalty plug in through the Reranker protocol. The projection and reindex processors are deleted.

## Acceptance criteria
- [ ] E15: a just-minted behaviour is searchable on the next search
- [ ] E9: tenant isolation
- [ ] Description search parity on fixtures
- [ ] The processors are deleted
- [ ] Family search on full descriptions: after the parity above, the nearest-family search for the merge judge reads the late-interaction index over each family's birth description and Living Description. The ranking change is measured on the frozen scenarios and reported (see DECISIONS.md, "Found after slice 30c")

## Found while planning
- **What the old index held.** The old reindex indexed each current description body's `:summary` text, one document per target, across every granularity. A behavioural seed's document is routed to `:behavioral-subtree` by its body's `:scope`.
- **Where that text lives now.** In the learning ontology it is the target concept's `[:attributes :living-description :summary]`.
- **Lib need.** An index definition selects only top-level concept fields today. The lib therefore needs a general way for a `:fields` entry to name a path of keys. A family search on full descriptions needs the same thing: `[:description [:attributes :living-description :summary]]`.

## Split (after the production map)
- **Lib 18d (first).** The late-interaction signal names each result's best passage and its text. ORC's `:content` is the matching passage of a 256-token split, not the whole summary.
- **31a: recall through the lib.**
  - **The index.** The description index is a lib late-interaction index:
    - classes `learning:DescriptionTarget`
    - field `[:attributes :living-description :summary]`
    - the ColBERT companion at 464 query rows and 256-token passages, on ORC's cache path or `-Dcolbert.model.path`
  - **The search.** `search-descriptions` recalls through `ontology-lib/search` (`:signals #{:late-interaction}`) and maps each hit to the old row:
    - `:content` from the best passage
    - `:score` from the MaxSim
    - `:rank`
    - `:document-id` in the old format
    - `:document-metadata {:granularity :target-id :confidence :last-update}`, with granularity routed by the body's `:scope`
  - **The pipeline after recall is unchanged.**
  - **Metadata parity: the LLM reranker's prompt includes each candidate's `:document-metadata`.**
    - `:confidence` is the average confidence of the body's strengths.
    - `:last-update` is `(str recorded-at)` of the description's last history entry.
    - A claim-backed target carries that time as the `:description-updated-at` attribute.
    - A wholesale target carries none today, so ORC's learning representation must carry it for wholesale targets too, from the last history entry's `:recorded-at`. Check this against the replay-parity and read-path tests.
  - **Proof.**
    - A parity test runs the old ColBERT index and the new lib index, both real, over the same descriptions and queries: rows, order, scores and content must be identical.
    - The goldens' search stub moves to the new recall seam and records the same `k` values.
- **31b: the domain penalty and query truncation on the companion.**
  - `batch-colbert-scorer` scores through `score-texts`, with texts kept whole at 464 rows; the `:linear` and `:sigmoid` ceiling comes from the truncation report. The banked-cell tests stay unchanged.
  - `bounded-inference-query` measures through the companion's `query-truncation`.
  - The `*colbert-resolver*` seam is replaced by an injected companion capability, with the same absent, explicit and degrade semantics.
- **31c: delete the reindex and projection processors.**
  - The reindex config and state, the mint-reindex marker and the managed-graph projection processors go.
  - E15 (a new description is searchable on the next search) and E9 (per-tenant index) are the decided changes.
- **31e: the managed-graph projections (found while mapping 31c).** This covers the two projection processors, `dispatch-observed-composes-into-edges!` and the `:classification/mint-domain-child` managed-graph write.
  - **What reads them.** No production learning path reads the managed graphs any more: walk-down, structural composers, harvest, R-Inject, nearest families and recall all read the learning ontology. Only generic whole-tenant views (`get-concept-by-uri` with no ontology, `get-concepts` by scope, `get-broader-concepts`) still see managed content, and no production code calls them for it.
  - **The blocker.** `mint-domain-child` uses its managed-graph write as the mint's de-duplication fence: it emits the decision only when that prepare produced new events. It also uses the write as its compare-and-set guard, which `learning_classification_batch_test` relies on.
  - **What 31e must do.** Replace both with the learning ontology's own: a mint whose family already exists under its parent emits nothing, and the learning prepare's guard conflicts a concurrent write to the same family.
  - **Test churn.** The golden harness calls the projector vars as seed operations, and I re-point it. About ten tests call the projectors, and several read the managed graphs; they are re-pointed to the learning ontology or removed with the behaviour.
- **31d: the family search on full descriptions.**
  - After parity, the nearest-family search reads the late-interaction index over `[:description [:attributes :living-description :summary]]`.
  - The change is measured on the frozen scenarios and reported.

## Spec obligations covered
rule-success.SearchLivingDescriptions, prose.SignalFailureIsNeverSilent

## Blocked by
18, 28

## Behaviour preservation
Freshness improves (a decided change). Rankings must otherwise match.

## Handoff dependency
The handoff is written when this slice is picked up, from the real APIs of its blockers. It is never pre-written.

## Process
ORC process: focused tests plus live QA. The port's strict `scripts/lint.sh`. Refresh `target/ontology-spec` after any lib change, then run `allium check` and `allium analyse` (zero errors). Run both `clojure -M:poly test` and the `:dev` focused runs.

## Disciplines
These are the Core disciplines from the global CLAUDE.md, copied verbatim:

- **Never assume. Chase every bug to its ROOT CAUSE.** No band-aids, no "probably," no jumping to conclusions. Reproduce → minimize → fix the actual cause. Don't blame the network or the model — the cause is in the code or the setup. And rule out the *harness itself* (a stuck flag, a stale fixture, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slices, never horizontal (don't write all tests then all code). Test **behavior through public interfaces**, so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure and testable; inject effects (clock, RNG, camera, network, share, storage, QR) as capabilities that **default to the real impl and are faked in tests**. This also dodges React-compiler purity lints on `Date.now()`/`Math.random()`.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real thing (browser/MCP), and a **real device** for hardware paths (camera, share sheet). Then turn what you verified into a durable test so it's guarded on every run.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify it.** Never trust a subagent's "done / all green" report — re-run the proof, re-read the code, try to break the claims, demand proof. **Run the `/inspect` skill** for this.
- **Report faithfully** — including your own mis-steps and anything you couldn't verify.

**Spec discipline**
- Subagents never edit `.allium` files. The orchestrator is the only spec writer.
- Report any spec/code divergence as one of: spec bug, code bug, aspirational, or intentional gap.
- Never weaken a generated test to make it pass.
- A generated test that passes before implementation is a finding, not a success.

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).
