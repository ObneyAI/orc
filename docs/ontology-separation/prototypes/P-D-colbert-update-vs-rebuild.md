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
2. **Search is linear and about eight times slower than the arithmetic needs.** Exact MaxSim scores every passage, about 400M multiply-adds for 1000 documents, which should take about 0.3 s.
   - `max-sim` builds a vector of `[skip? row]` pairs per document per query.
   - It destructures them inside a `reduce` whose accumulator is boxed.
   - Only `dot` is primitive.

   When the companion takes the code, its scoring loop should be primitive loops over arrays prepared once per artifact: the rows, and a skip mask from the skiplist. The scores must stay exactly equal, which the golden parity fixtures guard.
3. **Search stays linear in the corpus** without an approximate first stage. That is acceptable at today's description corpus sizes, hundreds to low thousands. Record it as a known bound, not a defect.

**The probe:** `pd.clj` in the session scratchpad, reproduced in this file's table. It needs the ORC classpath (`clojure -M:dev -i pd.clj`).
