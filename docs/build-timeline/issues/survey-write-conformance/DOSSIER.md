# Dossier — the Survey write-conformance hole

Consolidated research for `/grill-with-docs`. LOCAL ONLY, never staged.
Branch `feature/ontology-architecture`, working tree (SD-1 landed + verified).

Every claim below is either a code citation or a live run from this session.
Nothing here is inferred without saying so.

---

## 1. The measured failure

`clj -M:dev:test -m iso-source-verify pseo`, SD-1 in place:

```
status: :failed-at-model-extract
"Blackboard schema validation failed for :profile: {:sample [["invalid type"] x10]}"
:extracted {:concepts 0, :relationships 0}
```

`:fragmented? false` in that run is **vacuous** — an empty graph is trivially
unfragmented. It is not evidence of anything.

## 2. What `:sample` actually contained

A focused probe (`development/src/pf4_survey_probe.clj`, one Survey call, no
full build) captured the profile verbatim. Survey reported **`:success`**:

```
:sample -> {:type :vector, :count 3,
            :element-types #{"class clojure.lang.PersistentVector"}}

  [0] verbatim: [:exhausted? false]
  [1] verbatim: [:next-offset 11]
  [2] verbatim: [:column-count 48]
```

Those are **map entries**. The model handed back the source-access tool's
*envelope* — its pagination metadata — instead of the rows inside it. Taking the
first 3 entries of `{:exhausted? false, :next-offset 11, :column-count 48,
:rows [...]}` yields exactly this.

The other six fields were all well-formed (`:entity-candidates` 3 strings,
`:identifying-keys` a string-keyed map, etc.). **Only `:sample` was wrong, and it
was wrong by SOURCING, not by formatting.**

This kills the framing the last five slices were built on. It is not a
text/JSON/parse problem. No amount of "NOT a string" instruction addresses
"you read the wrong key off the tool result".

## 3. Root cause — repl-researcher writes are never schema-validated

`validate-leaf-outputs` (`todo_processors.clj:47`) normalizes and then rejects a
successful leaf result whose writes violate their declared blackboard schema.

It is wired at **exactly one call site**:

- `todo_processors.clj:1325` — inside the leaf processor, wrapping
  `executor/execute-leaf` (which dispatches `:ai` / `:code` / `:tool`).

The repl-researcher has its **own** processor:

- `todo_processors.clj:1446` `execute-repl-researcher-node`
  (registered `defprocessor :sheet` at `:3848`), which calls
  `executor/execute-repl-researcher` at `:1562` — **and never calls
  `validate-leaf-outputs`.**

So: **a `:repl-researcher` node's writes are never checked against their declared
schema.** The Survey is the one sanctioned repl-researcher in this pipeline. It
can, and did, report `:success` with a `:profile` that violates
`profile-contract-schema` — the very schema declared for it on BOTH sides
(`survey_subbehavior.clj:369`, `central_evolver.clj:694` and `:1126`).

The violation is caught only later, when the profile crosses into the
model-extract delegate as a **seed input** (`commands.clj:29-47`
`invalid-seed-input` -> `schema-error`). That is why the failure is reported as
`:failed-at-model-extract` when the defect is in the Survey's write. **Every
diagnosis of this bug has been misattributed to the wrong node.**

This also explains PF-1/2/3: heuristic repair was bolted onto the
repl-researcher path precisely because the real gate was missing there.

## 4. Salvage's acceptance is "not text", never "conforms"

Even inside the repl-researcher path, the repair heuristics never check the
declared spec:

- `executor.clj:1237` — `(not-any? string? (values v))` -> `:salvaged? false,
  :unsalvageable? false`. A value with no string elements is declared clean
  **without being compared to its element spec**. This is the branch pseo hit:
  the elements were MapEntries, never strings, so salvage short-circuited.
- `executor.clj:1178` — `safe-edn-collection-parse` returns the parse only
  `(when (coll? v) v)`. A string element that parses into a *vector* is accepted
  as salvaged where `[:map-of :string :any]` was declared.

`m/validate` appears **zero times** in `executor.clj`. The component that
produces writes never validates them.

The docstring at `executor.clj:1210` already states the correct rule —
"SALVAGE IS NOT TOLERANCE" — the predicate simply does not implement it.

## 5. There is no re-ask; retry is a blind re-run

`executor.clj:1506-1508` explicitly defers repair to the node-level `:retry`
primitive. But:

- `execute-with-retry` (`executor.clj:3622`) calls a **zero-arg** `execute-fn`
  and re-runs it on any non-`:success`. The failure reason goes only to
  `obs/log-retry!`. **No feedback reaches the next attempt** — the prompt is
  byte-identical.
- The comment at `executor.clj:1519-1520` says the error names the offending
  writes "so the node-level `:retry` re-ask names every offending write". Those
  names never reach the model. The claim is aspirational.
- `:retry` is declared **19 times** in `components/ontology/src/**/sheets/**`
  (json / sql / csv / exploration — the older sheets) and **zero times** in
  `core/**`, the evolutionary pipeline. The Survey node declares no `:retry`.

Consequence: making the Survey fail honestly converts "wrong graph" into "no
graph". It does not repair anything.

## 6. The pipeline already has a mechanical row reader

`discovery_tree.clj:465` `mechanical-sample-rows` reads real rows straight from
the medium's own tools via the MC-1 uniform container contract. Its docstring:

> "This is the authoritative key-shape source: it does NOT trust the profile
> node's emitted `:sample` (an LLM may re-key / stringify it), it reads the
> medium's tools directly."

Also present: `map-rows-from-sample` (`:393`) which already unwraps the
`{:rows [...]}` envelope shape for csv/sql/excel.

So the codebase has **already concluded** the LLM's `:sample` is untrustworthy
and built the deterministic alternative — for the DT4 transform-grounding
consumer only. The profile contract still asks the LLM to hand-transcribe rows,
and other consumers still read that field.

## 7. Blast radius

`validate-leaf-outputs` and the salvage chain are in `components/orc-service` —
the engine **every** ORC consumer runs through (bryc, yellow_ventures,
obney-ops). Wiring validation into the repl-researcher processor will cause
nodes that currently "succeed" with non-conforming writes to start failing.
That is correct behaviour, and it is a behaviour change other repos will see.
Cameron relay item.

## 8. Open questions for the grill

- **Q1 (keystone)** — is the fix the structural gate (validate repl-researcher
  writes like leaf writes), the contract change (stop asking the LLM to
  transcribe rows), or both, and in what order?
- **Q2** — should `:sample` be an LLM-authored field at all, given
  `mechanical-sample-rows` exists? If mechanical: post-fill after the node,
  supply as an input, or drop from the contract and let consumers call it?
- **Q3** — does salvage's acceptance predicate become conformance-based, or does
  it become redundant once the write gate exists?
- **Q4** — honest failure vs repair: without feedback-carrying re-ask, a gate
  turns pseo from a wrong graph into no graph. Do we add feedback to the retry
  path in this arc, or accept honest failure and treat feedback as its own arc?
- **Q5** — is `:repl-researcher`-bypasses-validation a spec obligation gap in
  `specs/orc-service.allium` (it has no rule covering write validation at all)?

## 9. What is NOT established

- Whether other `:repl-researcher` nodes elsewhere in ORC currently rely on the
  missing validation to pass. Not surveyed.
- Whether the model would produce correct rows given a feedback re-ask. Untested
  — no feedback path exists to test with.
- Whether the single-long-line rendering SD-1 introduced affects legibility.
  Unmeasured; the profile's other six fields were correct in the probe, which is
  weak evidence against it mattering.
