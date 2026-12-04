# 22b. ORC consumes the separation lib through `:local/root`

**Type:** AFK, orchestrator
**Repo / lane:** orc
**User stories:** 41 (PRD)

## Parent
`docs/ontology-separation/PRD.md`

## What to build
ORC's `ontology-service` depends on the lib branch through `:local/root` instead of the port's git SHA, so ORC meets the lib's breaking changes as each lib slice lands. Pushing nothing early is the point; the dependency switches back to a git SHA at release (slice 44).

This step was in the plan's O1a phase but no issue owned it; it was added while preparing slice 25.

## Acceptance criteria
- [x] The new lib is on ORC's classpath (`declare-class!` resolves; projection generation 3).
- [x] Every ORC test namespace loads.
- [x] The wide ontology run matches slice 22's baseline exactly: 5478 passes, the same 7 failures that already fail on the port.
- [x] The frozen oracle and goldens pass (246 of 246).
- [x] The port's known-failing namespaces match exactly (25 failures, 1394 passes).
- [x] Lint and poly check pass, with only the port's existing warnings.
- [x] ORC's lib write call sites send only supported keys.

## Blocked by
03–07 (the first lib wave)

## Notes
- The lib branch is the port's pin `b7147e9c` plus 46 commits, on the same Grain pin, so the switch changes no other dependency.
- `:local/root` points at the lib's main checkout, which stays on `feat/orc-separation-support` with only merged slices. Lib slices are built in their own worktrees.
