# P-D: ColBERT incremental update against generation rebuild

**The question.** Slice 18 records that the ColBERT companion updates incrementally, adding and removing entries, and compacts into new generations. P-D measures what that saves over rebuilding a generation, and what search costs. It informs the recorded decision; it does not change it.

**The setup.** The pure-JVM encoder (`answerdotai/answerai-colbert-small-v1`, DJL OnnxRuntime, CPU), from ORC's `colbert-service` as it stands. The texts are 90-word description-like documents. Timings are medians in one warmed JVM; another agent's JVM was running, so the absolute numbers are a little high.

| Measure | Result |
|---|---|
| Encode one 90-word description | 11.3 ms |
| Rebuild (encode every document and write the artifact), 200 documents | 2.3 s |
| Rebuild, 1000 documents | 11.4 s |
| Warm search for one query, 200 documents | 0.58 s |
| Warm search for one query, 1000 documents | 2.7 s |

**What it shows.**
1. **A rebuild costs about 11 ms per document.** Encoding dominates. An incremental change costs one document's encoding plus an append, about 11 ms whatever the corpus size. At 1000 documents a rebuild is roughly a thousand times one change, and at 10k documents about two minutes. Incremental update stands.
2. **Search is linear, but `max-sim` is not the bottleneck. I first claimed it was, and I was wrong.**
   - I first read the code and judged ORC's `max-sim` about eight times slower than its arithmetic. A direct microbenchmark (`maxsim_bench.clj`) disproved it: 1000 documents × 128 rows × 96 dimensions × 32 query rows.
   - ORC's `max-sim`, copied verbatim, takes a median of **215 ms**. The library's packed primitive loop (slice 18b) takes **293 ms**, and its scores are exactly equal.
   - So the 2.7 s per search lies elsewhere in ORC's search path, outside the scoring loop. The likely place is per-passage row access in `rank-passages` over the loaded artifact, but I did not verify that.
   - The library's late-interaction index packs rows once per entry, so a search there costs about the scoring loop, roughly 0.3 s at 1000 documents.
   - The library loop is about 35% slower than ORC's in the microbenchmark. A later optimisation could close the gap, provided scores stay exactly equal.
3. **Search stays linear in the corpus** without an approximate first stage. That is acceptable at today's description corpus sizes, hundreds to low thousands. Record it as a known bound, not a defect.

**The probe:** `pd.clj` in the session scratchpad, reproduced in this file's table. It needs the ORC classpath (`clojure -M:dev -i pd.clj`).
