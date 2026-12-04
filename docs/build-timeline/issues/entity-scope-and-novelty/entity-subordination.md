# Defect 1 — no signal for entity vs. subordinate-detail; the ranker measures the wrong axis

## What "over-minting" actually is, generally

A source container is treated as one of: an **entity** table (mint one concept
per row), a **long-form** or **wide-stats** measurement table (fold to a
coarser grain), or **noise** (bridge/reference, dropped). The failure is that
a **high-cardinality detail container** — rows that are really attributes of,
qualifiers of, or relationships between a smaller set of goal entities — is
**structurally indistinguishable from a genuine entity catalog** and is minted
one-concept-per-row. Nothing connects the *volume* or *kind* of minting to
(a) the goal's actual entity scope, or (b) whether the container's rows are
subordinate to an entity defined in another container.

## The decision path (cited)

### Structural classify — `container_shape.clj`

`classify-from-stats` (`container_shape.clj:62-103`) decides shape from
structure only — per-column `:distinct-ratio` and `:numeric-frac` plus
`:row-count` — naming no column. It returns `:entity` whenever a **non-numeric
key column** exists (distinct-ratio ≥ `unique-key-threshold` = 0.9), the
container is not tiny (>50 rows), and it has fewer than 5 numeric measure
columns (`:77-93`). Only `:bridge` / `:reference` / `:unreadable` are dropped;
`:entity`, `:wide-stats`, `:long-form` are all `:keep? true`.

**Root structural fact:** a per-row detail container (one distinct detail
string per row → distinct-ratio ≈ 1.0, no ≥5-measure block) is *identical in
shape* to a real entity table. Both present a unique key, so both classify
`:entity`. The classifier explicitly defers the drop decision — its docstring
(`:17-19`) says an entity-shaped container is "left for MT-2's relevance rank
to drop — NOT dropped here."

### Relevance rank — exists, runs, sees the goal, but bounds the wrong thing

The relevance step is real and live: pure logic in `select-containers`
(`container_select.clj:314-441`); production seam `delegate-select-containers!`
(`central_evolver.clj:1283-1442`), wired as the default select-fn (`:1827`),
invoked once per source (`:1909-1912`). The **goal is an input**
(`central_evolver.clj:1388`), along with per-container summaries
(`:name :shape :columns :approx-row-count`, `:1369-1372`) and the competency
questions.

But it only **orders** survivors and keeps `(take cap ordered)` — `cap`
(`max-containers`) defaults to **25** (`central_evolver.clj:1325`;
`extract_subbehavior.clj:96-103`) — plus competency-question coverage
promotions (`container_select.clj:391-416`). **No mechanism drops a
`:keep? true` entity container for being goal-*irrelevant*.** And relevance is
the wrong axis anyway: a subordinate detail container is *highly* relevant
precisely because it details the goal entity, so it ranks high and survives.
For any source with ≤25 relevant containers, every entity-shaped detail
container flows to extraction.

**A rich-signal loss at this boundary:** `selected-entry`
(`container_select.clj:296-301`) forwards only
`(merge (:container c) {:name :shape :roles})`. The candidate map that
`classify-source-containers` computed carries `:row-count`, `:stats`
(per-column distinct-ratios / numeric-fracs), `:header`, `:bounded-sample?`
(`container_select.clj:266-289`) — **all dropped here.** The cardinality
evidence never leaves this function.

### Selected containers → Model — the branches never meet

`delegate-select-containers!` returns `:selected-containers`, threaded **only
into Extract** (`central_evolver.clj:1924`). The **Model node does not receive
it.** The Model's inputs are `:goal :profile :vocabulary :graph-context`
(`central_evolver.clj:1913-1917`; `model_subbehavior.clj:591,625`). Container
selection and entity modeling are computed in isolation from each other.

### The Model's entity/attribute/edge decision — `model_subbehavior.clj`

The Model turns goal × profile into `:entity-types` / `:scope-filter` /
`:edges` (`model_subbehavior.clj:115-199`). It **can** avoid minting an
entity:

- **Edge, not node** — "A RELATIONSHIP BETWEEN TWO ENTITIES IS AN EDGE, NOT A
  NODE" (`:410-417`).
- **Observation (coarse grain)** — mark a type `:kind "observation"` with a
  deliberately coarse grain-tuple (`:164`, `:419-454`); this is what collapses
  row-grain drafts (the declared-grain affordance).
- **Shared vocabulary** — type naming is constrained to a discovered shared
  vocabulary (`:314-352`), but this explicitly *preserves* novel types
  ("STILL model it as a NEW entity type … Real new entities are expected",
  `:348-351`). It de-fragments naming; it does not suppress a detail container
  into a bounded vocabulary.

Three gaps make "mint as entity" the default for a detail container:

1. **The Model sees no cardinality.** Its `:profile` input
   (`survey_subbehavior.clj:83-102`) carries `:entity-candidates`,
   `:grain-signals` (soft prose, not a number), and a `:sample` — **no
   row-counts, no distinct-value counts, no per-container key cardinality.**
   The `:graph-context` carries counts of the graph-so-far, not of the source
   containers. So it cannot know "this detail container is an 18k-row per-row
   log" vs "a 900-row catalog."
2. **`:scope-filter` is a ROW filter, not an entity-TYPE scope**
   (`model_subbehavior.clj:176-181`). Nothing scopes the set of entity
   *types* to the goal's primary entity. There is no step that says "the goal
   is occupations → mint Occupation; model the detail containers as its
   attributes/edges."
3. **The reify guidance biases hard to flat entities** — reification tuned to
   be "a RARE EXCEPTION," default "one node per real entity … keep it FLAT"
   (`:354-408`). A detail container with its own key reads as a legitimate
   entity.

### Extract — no entity-per-container bound

`apply-transform-for-container-code` (`extract_subbehavior.clj:629-891`)
applies the authored per-row transform over the full container. The only
volume bound is `default-max-extract-windows` = 50 (`:162-171`) ≈ 25k rows per
container — far above the observed 18k. Nothing ties entities-per-container to
a declared entity scope or the goal.

### Why W1 and W2 do not catch this (precise)

- **W1 (`exact-container-stats`, `container_select.clj:169-240`)** fixes
  *false* uniqueness — a sorted sheet whose first sampled rows look unique but
  whose key repeats over the full container. A detail row's key is *genuinely*
  unique per row, so W1 *confirms* `:entity` rather than demoting it. It
  catches false-uniqueness, not genuine-uniqueness-of-subordinate-detail.
- **W2 (observation grain-fold)** only fires when the Model declared a type
  `:kind "observation"` (`extract_subbehavior.clj:730-732,826-827`;
  `vocabulary_binding.clj:175-198`). A detail container modeled as a plain
  entity never triggers it — the fold is opt-in via a modeling decision the
  Model, starved of cardinality, did not make.
- **The wide-stats guard** (`extract_subbehavior.clj:797-813`) requires
  `:wide-stats` shape (≥5 measure columns). A key+text detail container has no
  measures → `:entity`, so this guard is inert.
- **The aggregating path** (`container_aggregate.clj:524-535`) requires the
  key to *repeat* in the sample; a unique-per-row detail key does not repeat,
  so it correctly declines — but that is exactly the trap: "one row per key"
  is being read as "one entity per key" when the keys are subordinate detail.

## The missing general signal

There is **no signal today** connecting entity-minting volume to goal scope or
to subordination:

- **Goal entity scope** reaches only the container ranker (relevance order)
  and the Model's `:scope-filter` (a row filter). Neither caps entity *types*
  to the goal's primary entity.
- **Subordinate vs standalone** is decided only by the Model's prompt-level
  judgment, which is LLM-only (no deterministic backstop), starved of
  cardinality, and biased to flat entities.

The one structural fact that would deterministically separate a standalone
entity container from a subordinate detail container — **a container whose key
column's values are a foreign key into another container's key** — is **never
computed.** The classifier finds *within-container* key columns; nothing does
*cross-container* value-overlap analysis.

## Natural general seams (and the signals already available)

1. **`selected-entry` (`container_select.clj:296-301`)** — stop discarding
   each candidate's `:row-count`, `:stats`, `:header`, `:roles :key`. Carrying
   them forward is the minimal change to make cardinality *available*
   downstream. Costs nothing.

2. **`delegate-select-containers!` (`central_evolver.clj:1283-1442`)** — the
   one function where the full `candidates` vector (every container's exact
   per-column stats + key role + row-count), the **goal**, and the competency
   questions are all in scope. The natural home for a general, domain-agnostic
   **cross-container key-overlap / foreign-key analysis**: for each
   container's key column, test whether its values appear as a (non-key)
   column in another container → that container is *subordinate* (model its
   rows as attributes/edges of the referenced entity); a standalone key set →
   entity. Pure structure, names no domain field, reuses computed stats. Can
   also compute a per-container **entity-scale** signal
   (row-count × key-distinct-ratio) to flag "this container would mint N
   entities" against the goal.

3. **The Model node (`model_subbehavior.clj`)** — thread the cardinality +
   subordination signals in as first-class inputs (today it reads none), so
   the existing edge-not-node / observation affordances fire on evidence, and
   an entity-*type*-scope instruction ("the goal's primary entity is X; model
   subordinate containers as attributes/edges of X") is groundable — with a
   deterministic backstop that refuses to mint N entities from a container
   proven subordinate.

4. **The `select-rank` ranker (`central_evolver.clj:1369-1372`)** already
   receives `:columns` and `:approx-row-count`; an LLM seam that judges
   *role* ("primary entity" vs "detail-of") rather than only relevance-order
   already has the inputs — today its output only ranks/bounds container
   count.

**Signals already computed (by seam):** per-column `:distinct-ratio`,
`:numeric-frac`, `:row-count`, key column (`:roles :key`), `:shape`,
`:header`, `:bounded-sample?` (at classify and at select), plus the **goal**
and competency questions (at select). **Not computed anywhere (the missing
general signal):** cross-container key-value overlap — the one structural fact
separating a standalone entity from a subordinate detail container.
