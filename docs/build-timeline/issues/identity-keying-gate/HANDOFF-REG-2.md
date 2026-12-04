# Handoff — REG-2: an empty extraction must fail the source loudly

Implementation brief for a fresh agent. Shared checkout at
`feature/ontology-architecture` @ `287b4acf` **plus uncommitted work** (IK-1,
IK-3a, IK-4, REG-1 — all landed and green). Self-contained; do not dereference
`specs/`. Commit nothing, stage nothing.

## Why this exists (measured, not hypothesised)

A real pseo build with a real LLM produced this per-source report:

```
:extracted  {:concepts 0, :relationships 0}
:reconcile  {:status :success, :landed 0}
:axiom      {:status :success}
:embed      {:status :success}
:model-spec-revision {:recorded? true, :source-id "excel:…/pseo_la.xlsx"}
```

The Model succeeded and its spec was recorded. Extraction produced **nothing**.
Then reconcile, axiom **and** embed each reported `:success` **on the empty set**.
Nothing failed loudly. The run only died much later at the exit gate, and only
because there was nothing left to ask questions about — so the true cause was
invisible until someone read the per-source report by hand.

A build that completes with zero concepts is a **failure**. The pipeline's own
reporting called it success at every stage. That false-green chain is why nobody
noticed. **This slice makes the first link fail.**

## The change

In `delegate-model-extract!` (`central_evolver.clj`), after the Model's spec is
accepted and extraction returns, fail the source when the extraction is empty:

- **Condition, structural — never a threshold.** The accepted Model-spec declared
  **at least one entity-type**, and extraction produced **zero** concept drafts.
  That is a broken transform, not a legitimately empty source.
- **Outcome:** `:status :failed-at-empty-extraction`, with an `:error` naming
  extraction as the failing stage, surfaced on the envelope so a failed source is
  diagnosable **without re-running the build**.
- **Scope:** a spec declaring **no** entity-types is a *different* failure (the
  ADR-0001 empty-vocabulary hard stop). This rule must not claim it — if it does,
  the two diagnoses become indistinguishable. There is a test for exactly this.

You are adding a third refusal reason to a path that already has two (the keying
gate and the grain floor). **Follow their shape.** Do not invent a parallel
mechanism, and do not add a retry or re-ask — an empty extraction is not
something the Model gets a second attempt at here.

## TDD cycle list

Propagated tests:
`docs/build-timeline/issues/identity-keying-gate/propagated-tests/reg2_empty_extraction_test.clj`.
Copy into `components/ontology/test/ai/obney/orc/ontology/` as your first act.

**Verified RED before dispatch**, and note *which* assertions are red — two are
already green and are regression guards, not work to do:

- RED: `empty-extraction-fails-the-source-loudly` — currently `:success`
  (`(not (= :failed-at-empty-extraction :success))`).
- RED: `the-failure-reason-is-readable` — no `:error` today (`(not (some? nil))`).
- ALREADY GREEN: `a-non-empty-extraction-still-succeeds` (regression guard) and
  `a-spec-declaring-no-types-is-not-this-rules-business` (scope guard). They must
  STAY green — if either goes red you have over-reached.

Order: (1) the loud failure, (2) the readable reason, then re-confirm (3) and (4)
still pass. Then hand-authored cycles: a spec declaring types where extraction
returns nil rather than `[]`; a multi-source run where source A extracts and
source B is empty (does B's failure correctly stop the run without erasing A's
landed work? decide, test it, and say which in your report).

**Tests are contract. Never weaken one to make it pass.** If you believe a test
is wrong, STOP and report it as a proposed spec divergence. A test green before
you implement is a finding — two of these already are, and they are labelled.

## Spec excerpt (verbatim — the obligation you are discharging)

```
-- REG-2 — an extraction that yields NOTHING must fail the source LOUDLY.
-- The test is STRUCTURAL, not a threshold: the accepted Model-spec declared at
-- least one entity-type, so producing no drafts is a broken transform, not an
-- empty source. A spec declaring no types is already a hard stop elsewhere.
rule FailSourceOnEmptyExtraction {
    when: ExtractionCompleted(pass, drafts)
    requires: pass.model_spec != null
    requires: pass.model_spec.entity_types.count > 0
    requires: drafts.count = 0

    ensures: pass.outcome = failed
    ensures: EmptyExtractionRefused(pass: pass, reason: extraction_yielded_no_drafts)
}

-- A source that landed nothing never reports success. Downstream stages must not
-- launder an empty extraction into a green run.
invariant NoSourceSucceedsWithZeroConcepts {
    for pass in SourcePasses:
        pass.outcome = reconciled implies pass.concepts_committed > 0
}
```

**Obligations covered:** `rule-success.FailSourceOnEmptyExtraction`,
`rule-failure.FailSourceOnEmptyExtraction.1/.2/.3`,
`invariant.NoSourceSucceedsWithZeroConcepts`.

## Do NOT touch

- `specs/*.allium` — **report divergences, never edit.**
- `CONTEXT.md`.
- Any existing test file. If `ik3a_keying_gate_test`, `ik4_*`, `ik1_*`,
  `reg1_gate_declared_writes_test` or `sl_a2_grain_floor_test` goes red, that is a
  regression you caused — root-cause it, never adjust the test.
- The keying gate and grain-floor refusal logic — read them as your template,
  leave them alone.
- Reconcile / axiom / embed. It is tempting to also make *them* refuse an empty
  input. **Out of scope here** — fixing the first link is this slice; whether the
  downstream stages should also refuse is a separate decision.

## Live QA the orchestrator will run

- A real pseo build, confirming the source now fails loudly at extraction with a
  readable reason instead of cascading `:success` through three stages.
- `clj -M:poly test brick:ontology` from the repo root, suite asserted to have
  ACTUALLY run (namespace count > 0 + completion marker; expect ~142).

## Disciplines (binding — verbatim)

- **Never assume. Chase every bug to its ROOT CAUSE.** Reproduce → minimize → fix
  the actual cause. Rule out the *harness itself* — distinguish "the work is
  wrong" from "my measurement is wrong."
- **TDD: red → green → refactor, one test at a time.** Vertical tracer bullets.
  Test **behavior through public interfaces**.
- **Injected-capability seams** — the `:delegate-fn` seam already exists, use it.
- **Durable tests AND live QA.**
- **No hardcoded phrase lists, per-source rules, domain names or tuned
  constants.** The condition is structural: declared types > 0 AND drafts = 0.
- **Gate via `clj -M:poly test brick:ontology` from the repo root.** Never
  `:dev:test` alone — false-green. Zero output is a harness fault, not a pass.
- **Report faithfully**, including your own mis-steps.
- **Commit nothing. Stage nothing.**

## Report back

- What you **independently** verified — suites run, output actually read.
- Coverage line: `N obligations, M covered, K uncovered`, reason per uncovered.
- Your answer to the multi-source question above.
- Confirmation the two already-green guard tests are STILL green.
- Any mock/stub/TODO left behind as a tracked gap.
- Proposed divergence classifications where the spec excerpt and code disagree.
- Your own mis-steps and anything unverified.
