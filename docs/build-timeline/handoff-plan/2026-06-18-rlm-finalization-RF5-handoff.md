# RF5 Handoff — relocate live/slow integration tests out of the ontology fast gate (option a)

Fresh-context brief for RF5 (`docs/build-timeline/issues/rlm-finalization/RF5-ontology-gate-live-test-hygiene.md`).
Work DIRECTLY on `feature/ontology-architecture` (NOT a worktree). DO NOT COMMIT —
leave staged; the orchestrator runs `/inspect-orc` then commits. Approach **(a)**
chosen by the repo owner.

## Goal
Make `clj -M:poly test brick:ontology` **fast, hermetic, and exit 0 WITHOUT a live
ColBERT Python bridge**, by relocating the brick's **live/slow integration tests**
out of `components/ontology/test/...` into a dedicated on-demand location on the
`:dev` classpath. Tests are RELOCATED, never deleted — coverage is preserved, just
moved to an on-demand lane (run via `:dev:test`, with the ColBERT bridge for the
ColBERT-dependent ones).

## Which tests (relocate the CLASS, not just two names)
Known members:
- `s17-deterministic-skeleton-test` — drives `deterministic-skeleton/build!` →
  `:embed`/`:index` → **live ColBERT bridge**; STALLS with no bridge.
- `c2a-live-verify-test` — ~9 min by design (30s/phase sleeps).

**But poly aborted at s17, so tests ordered AFTER it never ran** — there may be more
live-ColBERT / sleep-heavy stallers downstream. So: relocate s17 + c2a, re-run the
gate, and if another test STALLS (idle JVM / live bridge) or is egregiously slow,
relocate it too (same class), **iterating until the gate runs to completion and
exits 0**. A test that genuinely calls the live ColBERT bridge (real `create-index!`
/ `embed` / `index`) or hard-sleeps for minutes belongs in the on-demand lane.
KEEP fast hermetic unit tests in the gate — e.g. `r03-ood-stress-test` (~45ms pure
helper) STAYS. When in doubt (a test is moderately slow but hermetic), KEEP it and
note it; only relocate true live-bridge or minutes-long tests. Log every relocation.

## Read first
1. The two known test files (their `ns` + `:require` — to know what moves with them): `components/ontology/test/.../s17_deterministic_skeleton_test.clj`, `.../c2a_live_verify_test.clj`.
2. `components/ontology/deps.edn` (`:test` paths) + root `deps.edn` (`:dev` `:extra-paths`) — how the gate vs `:dev:test` classpaths are assembled.
3. How `development/ontology-test-support` was added (RF2 precedent) — mirror that pattern for the new on-demand dir.

## STEP 0 — classpath dependency check (before moving anything)
For each test you plan to relocate, enumerate its `:require`s. If it requires a
helper ns that lives in `components/ontology/test/` (a brick-test-only helper not on
`:dev`), that helper must ALSO be reachable from the new location (move it too if
it's only used by relocated tests, or expose it). Ontology *src* nss are already on
the `:dev` classpath; the risk is brick-*test* helpers. Confirm each relocated test
LOADS from the new location before declaring done.

## The change
- Create a dedicated on-demand dir, e.g. `development/ontology-integration` (or reuse
  an existing dev test dir if one fits), and add it to the root `:dev` `:extra-paths`
  (NOT the brick `:paths`/`:test` — keep it test/dev-scoped, off the consumer surface).
- `git mv` the live/slow test files (and any test-only helpers they exclusively need)
  there. Byte-identical moves; no content change.
- Do NOT change the brick's `:paths`/`:deps` (no consumer-surface leak).

## Verify (orchestrator independently re-runs)
- `clj -M:poly test brick:ontology` → runs to completion, **exit 0**, no stall, no
  FileNotFound, every selected namespace 0 failures/0 errors — WITHOUT a ColBERT
  bridge running. This is THE deliverable.
- Each relocated test LOADS + is invokable via `:dev:test` from its new home
  (`clj -M:dev:test -e "(require '<ns>) ..."`). You need NOT run c2a's full 9 min or
  s17 to green (s17 needs the live bridge) — confirm they LOAD + are runnable, and
  note the bridge dependency for s17. `r03` (and other kept tests) still run in-gate.
- JVM hygiene: bounded runs; after each confirm 0 orphan THIS-repo JVMs
  (`ps aux | grep -i 'Desktop/Code/orc' | grep -v grep` — EXCLUDE sibling worktrees
  like `orc-gepa-metric`/`orc-main`/`orc-judge-async`/`orc-predict-rlm`, which belong
  to OTHER terminals — do NOT kill those); kill only your own orphans by PID.
- Capture `docs/build-timeline/live-verify/RF5-gate-hygiene.md`: every test relocated
  + why (live-bridge vs sleep-heavy), the before/after gate behavior, the exit-0
  verbatim totals, and the on-demand run instructions.

## Do NOT
- Delete any test (relocate only). Change production code. Relocate fast hermetic
  tests (only true live/slow ones). Commit. Create a worktree.

## Report back (raw data)
Every file moved (by absolute path) + why; STEP-0 classpath findings; the exact
`deps.edn` edit; `clj -M:poly test brick:ontology` VERBATIM result (runs-to-completion
+ exit 0, no bridge); proof each relocated test loads via `:dev:test` from its new
home; "0 orphan THIS-repo JVMs"; honest negatives. DO NOT COMMIT. Disciplines block 1–13 binding.
