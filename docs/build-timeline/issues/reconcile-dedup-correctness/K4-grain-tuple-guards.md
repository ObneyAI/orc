# Slice K4 — Grain-tuple-aware KEEP-guards (+ populate `:type`)

**Type:** AFK · **Blocked by:** I · **Stories:** 3, 4, 15, 16

## What to build
Two parts:
1. **Populate `:type`** on concepts at creation from the entity-type / canonical
   URI scheme (both were nil in the pseo store, so the type-blocking guard could
   never fire).
2. **Grain-tuple-aware guards**: extend the identity / number KEEP-guards in
   `run-cascade` to compare the identity-discriminating URI-segment grain-tuple
   (and, where cheap, the discriminating attributes) — not only labels. So two
   observations differing only in a cohort / degree / measure URI segment KEEP,
   even within one keying scheme. (The existing keying-guard fires only for
   same-type-prefix URIs and reads labels; discriminators live in URI segments.)

## /prototype (if needed)
If the URI-segment grain-tuple parse isn't obvious from existing helpers
(`uri-type-prefix`, the canonical-URI minting), prototype the extraction shape
(scheme + ordered key-segments) in a snippet first.

## Acceptance criteria
- [ ] Concepts created in a reconcile carry a non-nil `:type` matching their
      entity-type / URI scheme.
- [ ] `run-cascade` on two observations differing only in a cohort / degree /
      measure URI segment → `:distinct` KEEP (today: reaches T9, merges).
- [ ] Two genuinely identical grain-tuples → still mergeable.
- [ ] The existing number / negation / entity KEEP tiers are unchanged
      (regression guard: their prior test cases still pass).
- [ ] Type-blocking now fires when `:type` differs (regression-verify K2's cases
      still hold; K2 + K4 together cover cross-kind AND same-scheme grain).
- [ ] `clj -M:poly test brick:ontology` green.

## TDD cycles (red → green)
1. RED: a created concept has non-nil `:type` (today: nil). GREEN.
2. RED: two observations differing only in cohort segment → `:distinct` KEEP.
   GREEN.
3. RED: two observations differing only in degree, then only in measure → KEEP.
   GREEN.
4. RED: identical grain-tuple → mergeable; existing number/negation/entity cases
   unchanged (regression). GREEN.

## Handoff cadence (dependency rule)
Craft AFTER slice I lands + is inspected (and after K1/K2, reading their real
guard-chain signatures). The live-QA reads slice I's `:evidence` to confirm the
guard now cites the grain-tuple, not just labels.

## Live QA (orchestrator)
On the pseo re-run, sibling observations (same institution/program, different
cohort/degree/measure) stay DISTINCT; the equivalence `:evidence` shows the
grain-tuple comparison. Concept `:type` is populated across the graph.

## Do NOT touch
K1's budget logic, K3's idempotency. Do not mutate the model-spec — populate
`:type` from the ALREADY-declared entity-type, gate + re-ask if absent.

## Disciplines (embedded verbatim — do NOT skip)
- **Never assume; chase every bug to ROOT CAUSE.** No band-aids, no "probably." Reproduce → minimize → fix the actual cause. Rule out the harness itself (a stale fixture, a stuck flag, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slice. Test behavior through PUBLIC interfaces so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure; inject effects (llm-fn, clock) as capabilities that default to the real impl and are faked in tests.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real pseo build + the reliable inspector (`development/src/graph_inspect.clj`). Turn what you verified into a durable test.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify — run `/inspect-orc`.** Re-run the proof yourself, re-read the code, try to break the claims, demand proof. Never trust a subagent's "done / all green."
- **Evidence must be root-traceable from the store alone** (deciding tier + `:kind` + evidence on events; markers carry counts). Never a byte-regex over Fressian blobs (the phantom-bug lesson) — read the real projection / decoded event bodies.
- **No hardcoded phrase lists / per-source rules / tuned-per-corpus constants.**
- **Gate via `clj -M:poly test`** (never `:dev:test` alone — false-green risk).
- **No model-spec mutation by the deterministic layer — gate + re-ask.**
- **Report faithfully** — including your own missteps and anything you couldn't verify.
- **Commit only when asked; keep docs/issues/handoffs LOCAL** (never staged).
- After dispatch, run `/inspect-orc` (all 12 ORC/Grain disciplines) before marking the slice done.
