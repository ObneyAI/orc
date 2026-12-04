# Handoff: slice 12a (lib: search signals, loud failure, public fusion, BM25 and similarity)

You are a fresh implementation agent in the **ontology library** repository, a Clojure library on Grain. This brief is self-contained.

## Goal
Make the 9 red tests in `test/ai/obney/ontology/signals_test.clj` pass, plus the updated search assertion in `test/ai/obney/ontology/errors_test.clj`, while the whole suite stays green. The spec, excerpted verbatim from `specs/ontology.allium`:

```
    @invariant SignalSelection
        -- A search uses any subset of its signals, graph, lexical, embedding and
        -- late-interaction, and fuses two or more by weighted reciprocal rank
        -- fusion; one signal alone ranks by that signal. With no subset named, a
        -- search uses every signal its request and configuration can serve, as
        -- before. A named signal that cannot be served, because its input is
        -- missing or its provider is not configured, is rejected naming it.
        -- Fusion is also offered alone, over any ranked lists, and so are BM25
        -- scoring and vector similarity, so applications combine signals the
        -- same way the library does.

    @invariant SignalFailureIsLoud
        -- A signal that fails while a search runs fails the search, naming the
        -- signal and the cause. A caller that chooses partial results receives
        -- the ranking of the signals that succeeded together with a status for
        -- every signal, so the gap is visible.

    @invariant SearchValidityAndDeterminism
        -- Traversal depth is a nonnegative integer and the result limit is a
        -- positive integer. Signal weights are finite and nonnegative.
        -- Omitted lexical method uses overlap. BM25 uses document frequencies and
        -- average document length within the requested ontology. Unknown methods reject.
        -- Lexical matching is case-insensitive; equal ranking scores use URI
        -- order. Seeds and the concepts reachable from them over every property
        -- through the requested depth are candidates before the public result
        -- limit is applied. No hidden candidate cap or activation cutoff
        -- removes otherwise reachable concepts. Unknown or foreign seeds are ignored.
        -- Omitted limit and depth use configured defaults. Supplied signal weights
        -- override the default weight independently for lexical, graph and embedding.
        -- Optional query embedding providers are called only with supplied query text.
        -- Ranking combines signal ranks, not probabilities. Unknown request options
        -- are rejected by name.
        -- Vector comparison requires matching named models, equal dimensions,
        -- finite components and nonzero norms. Invalid vectors contribute no
        -- ranking signal; large finite vectors must not overflow comparison.
```

The tests are red today because `o/fuse`, `o/bm25-scores` and `o/cosine-similarity` do not exist and `search` knows no `:signals`. `default-search-ranks-exactly-as-before` pins today's rankings and must stay green throughout. Multi-ontology search and recipes are slice 12b, not this slice.

## What exists (read before you change it)
- **`core/operations.clj` `search`:**
  - the lexical signal: overlap, or `bm25-lexical`
  - the graph signal: `graph/bfs-spreading-activation` over `graph/concepts->graph`, unbounded (`:min-activation nil :max-results nil`) at the request's `:max-depth`
  - the embedding signal: `:embed-query` plus `:embedding-model`, with cosine over stored vectors through `entity-resolver/cosine-similarity`
  - weighted RRF with k = 60, weights per signal defaulting to 1.0, and ties broken by URI
- **Slice 11a:** the public `expand`, plus the private traversal helpers in `core/operations.clj`.
- **`core/schemas.clj`:** the search request schema and the slice 03 closed-schema helpers that reject unknown keys by name.

## Design you must follow
1. **Public helpers** in `interface.clj`, each with a schema and docstring:
   - **`fuse [ranked-lists opts]`**
     - `ranked-lists` maps a list name to items in rank order. An item is identified by `[(:ontology-id item) (:uri item)]`, so items without an ontology are identified by URI.
     - `opts` is `{:weights {name weight} :k 60}`.
     - An item scores the sum over the lists it appears in of `weight / (k + rank)`, where rank starts at 1.
     - It returns each item (its first occurrence, merged) with `:score` and `:ranks {name rank}`, sorted by score descending, then identity.
     - `search` must use this same function, so the library fuses exactly as applications can.
   - **`bm25-scores [documents query opts]`**
     - `documents` is `[{:id :text}]`, and `opts` is `{:k1 1.2 :b 0.75}`.
     - Use the same tokenizer and formula as `bm25-lexical`, over the given documents.
     - It returns `[{:id :score}]` for documents containing at least one query term, sorted by score descending, then id.
     - `search`'s BM25 lexical signal must use it.
   - **`cosine-similarity [a b]`:** today's comparison, with equal dimensions, finite components, nonzero norms and no overflow. It returns a double, or nil when the vectors cannot be compared.
2. **`search` signals.**
   - The request's closed schema gains `:signals`, a set of `:graph`, `:lexical`, `:embedding` and `:late-interaction`, and `:on-signal-failure`, which is `:fail` (the default) or `:partial`.
   - Unknown request keys are rejected naming the key, as in slice 03, and so are unknown signal or failure values.
   - **When a signal can be served:**
     - `:lexical` needs `:query-text`.
     - `:graph` needs non-empty `:seed-uris`.
     - `:embedding` needs `:query-text`, `:embed-query` and `:embedding-model`.
     - `:late-interaction` cannot be served in this slice ("no late-interaction provider is configured"); slice 18 adds it.
   - **With `:signals`,** every named signal must be servable, otherwise `:cognitect.anomalies/incorrect` with a message naming it. Only the named signals run.
   - **Without `:signals`,** every servable signal runs. That is today's behaviour, except that the embedding provider is no longer called when no model is given.
   - **The graph signal** uses the slice 11a traversal over every property: the same algorithm as `expand`, with direction `:both`, the default weights, no minimum and no result cap, at the request's `:max-depth`. Call the internal function directly rather than through the validated public `expand` if that is what it takes to pass no minimum or cap. On graphs of broader, narrower and related links it ranks exactly as before, so `default-search-ranks-exactly-as-before` stays green. Concepts reached only through custom properties are now graph candidates.
   - **Fusion** uses `fuse`, k = 60, with weights from `:weights` defaulting to 1.0 per signal.
3. **Loud failure.**
   - A signal that throws while running, such as `:embed-query`, fails the search with `:cognitect.anomalies/fault` whose message names the signal and includes the cause's message. Include the signal under `:signal`.
   - With `:on-signal-failure :partial` the search returns `{:results [...] :signals {signal {:status :ok|:failed :message string?}}}`. It covers every selected signal, and the ranking is fused from the signals that succeeded.
   - Without `:partial`, a successful search still returns the vector of concept records exactly as today.
   - The errors_test search assertion has been updated by the orchestrator to expect this anomaly. Do not edit it.
4. **Docs.** Update `search`'s docstring (signals, servability, failure and partial results) and its schema signature, and write docstrings for the three helpers.

## Environment
- **Worktree:** `/Users/darylroberts/Desktop/Code/ontology-sep-12a`, branch `slice/12a-signals-and-fusion`. Work only there and **do not commit**.
- **Do not touch the lib's main checkout** at `/Users/darylroberts/Desktop/Code/ontology-orc-support`, which ORC builds against.
- **Commands:**
  - `clojure -M:test ai.obney.ontology.signals-test ai.obney.ontology.search-test ai.obney.ontology.errors-test`, plus the namespaces you touch
  - `./scripts/lint.sh`, which must report 0 findings
  - `python3 scripts/check_obligations.py`

  Run the full `clojure -M:test` once at the end; it must have 0 failures and 0 errors.
- **JVMs:** one at a time, and leave none running. Other JVMs on this machine are not yours.

## Read first
- `src/ai/obney/ontology/core/operations.clj`: `search`, `bm25-lexical`, `tokenize`, and the slice 11a `expand` and its helpers.
- `src/ai/obney/ontology/core/entity_resolver.clj`: `cosine-similarity`.
- `src/ai/obney/ontology/core/schemas.clj`: the search schema and the closed-schema helpers.
- `src/ai/obney/ontology/core.clj`: how requests are validated before `operations`.
- `test/ai/obney/ontology/signals_test.clj`, `search_test.clj` and `errors_test.clj`.

## TDD cycle list: one test at a time, red then green
The test namespace cannot compile until the three helpers exist. So first add thin stubs that return nothing useful and watch each test fail on its assertions. Then make each test go red to green one at a time, watching that single test pass before the next. Report each transition.
1. `fusion-bm25-and-similarity-are-offered-alone`
2. `default-search-ranks-exactly-as-before` (green from the start; keep it green)
3. `unknown-search-options-are-rejected-by-name`
4. `a-search-uses-the-signals-it-is-given`
5. `a-named-signal-that-cannot-be-served-is-rejected-naming-it`
6. `fusion-weights-take-effect`
7. `the-graph-signal-follows-every-property`
8. `a-failing-signal-fails-the-search-unless-partial-results-are-chosen`, plus the errors_test assertion
9. **New tests of your own,** each red first, in `test/ai/obney/ontology/signals_more_test.clj`:
   - partial results when every signal succeeds report all `:ok`
   - a search with only a late-interaction request is rejected
   - `search`'s BM25 equals `bm25-scores` on the same texts
   - fusion with a zero weight drops that list's influence
   - the embedding provider is not called when no model is given

## Do NOT touch
- `specs/`, `specs/test-coverage.json`, `docs/adr/` and `scripts/lint/`. Report any spec issue, classified as spec bug, code bug, aspirational or intentional gap.
- Any existing test's assertions, including the red tests and the updated errors_test assertion. Never weaken a test. If an older test conflicts with the design, report it and do not edit it.
- The existing public functions of `core/graph.clj` and `core/entity_resolver.clj`, which ORC calls; the ORC repository; the lib's main checkout.

## Live QA the orchestrator will run
- The full suite, the ledger and lint.
- The default-ranking parity on random graphs.
- Mutation tests:
  - ignore `:signals`
  - silently drop an unservable named signal
  - swallow a failure
  - a fusion constant other than 60
  - ignore weights
  - the graph signal on concept fields only

## Report back
1. Files changed.
2. Full-suite, ledger and lint output, pasted.
3. How servability, selection, failure and partial results work, and how the graph signal stays at parity.
4. Red-to-green per test, honestly, and anything surprising, including your own mis-steps.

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

**Behaviour preservation.** Behaviour stays identical except for the decided changes listed in `BEHAVIOR-PRESERVATION.md`. Here that means: a search on a graph whose relationships are all broader, narrower or related, with no signals named, ranks exactly as before (the frozen test pins it). The only decided changes are listed in this brief: signals chosen explicitly, loud failure, custom properties in the graph signal, and unknown options rejected. The private `core/graph` and `entity-resolver` functions ORC still calls stay untouched. Any other observed change is a defect.

**Generality (lib slices).** Tests use a non-ORC domain fixture. No ORC vocabulary or assumption enters the lib (P2).
