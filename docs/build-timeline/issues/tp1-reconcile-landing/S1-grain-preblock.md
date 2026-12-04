# TP-1 S1 — Grain pre-block (keystone) + property test

**Type:** AFK · **Blocked by:** none · **Stories:** 1–9, 15

## What to build
Stop the resolver from scoring candidate pairs the keying-guard already proves
distinct. At candidate generation, SKIP a pair when both URIs share the same
non-nil canonical type-prefix (the EXACT predicate `uri-type-prefix` /
`dedup_cascade.clj:667` feeds the W3 keying-guard). A giant homogeneous same-scheme
LSH bucket then produces ZERO candidate pairs to score. Place it in the reconcile
neighbor enumeration (`draft-neighbors-in-index`, `identity_resolution.clj:110`) on
the URI stream — after the self-URI drop, BEFORE `keep by-uri` (so no light-concept
resolution, no scoring) — and apply the SAME predicate at the greenfield
`candidate-pairs-from-buckets` site (`dedup_cascade.clj`). REUSE `uri-type-prefix`;
never reimplement it.

## /prototype first
Pin the predicate reuse: a snippet computing `same-scheme?` from `uri-type-prefix`
and a small truth table showing `pre-block-skips? ⟺ keying-guard returns
:identity-values` — including the boundaries: nil prefix on either side → NOT
skipped (keep as candidate); different prefix → NOT skipped; SAME non-nil prefix +
different URI → skipped; same URI → not reached (exact-URI fast path). Inspect,
then wire it in.

## Acceptance criteria
- [ ] `/prototype` truth table recorded in the handoff.
- [ ] A homogeneous same-scheme bucket yields ZERO candidate pairs from
      `draft-neighbors-in-index`.
- [ ] A cross-scheme pair (different prefixes) AND a nil-prefix pair are STILL
      candidates (not skipped).
- [ ] The greenfield `candidate-pairs-from-buckets` applies the same skip.
- [ ] PROPERTY TEST: over a generated space of URI pairs, `pre-block-skips? pair
      ⟺ keying-guard(pair) = :identity-values`. They cannot drift.
- [ ] COST-NOT-OUTCOME: a `resolve-then-commit!` fixture of many same-scheme
      distinct observations lands ALL distinct, records ZERO equivalences, and the
      distinct concept set == a pre-change baseline; a fixture with a legitimate
      cross-scheme merge STILL merges.
- [ ] `clj -M:poly test brick:ontology` green.

## TDD cycles (red → green, one at a time)
1. RED: `draft-neighbors-in-index` over a fixture bucket of 3 same-scheme
   different-URI concepts → 0 candidates (today: 3). GREEN.
2. RED: a cross-scheme pair + a nil-prefix pair remain candidates. GREEN.
3. RED: the property test `skip ⟺ keying-guard :identity-values`. GREEN.
4. RED: greenfield `candidate-pairs-from-buckets` skips same-scheme pairs. GREEN.
5. RED (reconcile path): a resolve-then-commit! fixture of N same-scheme distinct
   observations → all land distinct, 0 equivalences, distinct set == baseline;
   a cross-scheme legit-merge fixture STILL merges (cost-not-outcome). GREEN.

## Handoff cadence (dependency rule)
This is the first TP-1 slice — its handoff is craftable now. S2's handoff is
written ONLY AFTER S1 lands + is `/inspect-orc`'d AND the re-measure shows S2 is
needed.

## Live QA (orchestrator — re-measure after inspect)
Re-run the pseo isolation build; read the slice-I per-window intervals: the hump
must be GONE (flat, no 117s peak). If pseo now finishes → go to proof V. If a
~10–25s floor remains → craft S2.

## Do NOT touch
The keying-guard cascade tier (it stays — semantic source of truth); K1/K2/K3/
Slice-I logic; the LSH signing; the identity doctrine. The pre-block is a
cost-only mirror of the keying-guard.

## Disciplines (embedded verbatim — do NOT skip)
- **Never assume; chase every bug to ROOT CAUSE.** No band-aids, no "probably." Reproduce → minimize → fix the actual cause. Rule out the harness itself (a stale fixture, a stuck flag, a tool that stores results oddly can fake a symptom): distinguish "the work is wrong" from "my measurement is wrong."
- **TDD for real logic: red → green → refactor, one test at a time.** Vertical tracer-bullet slice. Test behavior through PUBLIC interfaces so tests survive refactors.
- **Injected-capability seam pattern.** Keep logic pure; inject effects as capabilities that default to the real impl and are faked in tests.
- **Durable tests AND live QA.** A passing unit test is necessary, not sufficient — also drive the real pseo build + the reliable inspector (`development/src/graph_inspect.clj`). Turn what you verified into a durable test.
- **Dispatch sub-work to fresh agents, then INDEPENDENTLY and ADVERSARIALLY verify — run `/inspect-orc`.** Re-run the proof yourself, re-read the code, try to break the claims (especially cost-not-outcome), demand proof. Never trust a subagent's "done / all green."
- **Evidence must be root-traceable from the store alone** (slice-I events; per-window counts). Never a byte-regex over Fressian blobs (the phantom-bug lesson) — read the real projection / decoded event bodies.
- **No hardcoded phrase lists / per-source rules / tuned-per-corpus constants.** The pre-block is purely structural (URI scheme equality).
- **Gate via `clj -M:poly test`** (never `:dev:test` alone — false-green risk).
- **No model-spec mutation by the deterministic layer — gate + re-ask.**
- **Report faithfully** — including your own missteps and anything you couldn't verify.
- **Commit only when asked; keep docs/issues/handoffs LOCAL** (never staged).
- Do NOT delete anything by wildcard in /tmp — remove only exact scratch files you created, by explicit path.
- After dispatch, run `/inspect-orc` (all 12 ORC/Grain disciplines) before marking the slice done.
