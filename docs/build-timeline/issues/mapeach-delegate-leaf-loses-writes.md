# `:map-each` with a `:delegate` leaf silently loses per-iteration writes

**Type:** bug (framework) · **Found during:** MC-5 prototype (multi-container sprint)

## Symptom
A `:map-each` whose leaf is a `:delegate` to a sub-sheet runs to status `:success`
but collects **empty per-item results** (`[{} {}]`) — the sub-sheet's writes never
make it back into the per-iteration collection. A silent FALSE-GREEN: the run
"succeeds" with zero accumulated output.

## Root cause (traced during MC-5)
In `components/orc-service/.../core/todo_processors.clj`
`handle-map-each-child-completion`: the collector routes a child completion to its
parent + index via `::map-each-parent` / `::map-each-index` markers it reads off
the completion event's `:inputs`. But a `:delegate` child's completion `:inputs`
is its OWN `exec-context`, which does NOT carry those markers — so the
per-iteration writes are dropped on the floor.

## Why it matters (and the §14 connection)
This is a concrete instance of ORC-PRINCIPLES §14 / the inspect-orc map-each
discipline: a `:map-each` leaf must be a PRIMITIVE (`:llm`/`:code` with explicit
`:writes`), NOT a composite/delegated unit. MC-5 hit this directly: the
per-container extraction unit is irreducibly composite (SAMPLE→AUTHOR→APPLY), so
map-each over a `:delegate` leaf false-greened. MC-5 worked around it by using a
`:code` orchestrator driving per-container child ticks instead (committed,
verified). This issue tracks the underlying framework defect so map-each-of-
delegate isn't silently broken for future callers.

## Next
Either (a) make `handle-map-each-child-completion` recover the parent/index
markers for a `:delegate` child completion (propagate the markers across the
delegate boundary), OR (b) make a `:delegate`-leaf `:map-each` fail LOUDLY at
build time (no silent false-green) — diagnose to root cause, do not paper over
(Discipline #5). Add a live multi-iteration regression test (the §14 probe shape).
