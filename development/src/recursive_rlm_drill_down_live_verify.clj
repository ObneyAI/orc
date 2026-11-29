(ns recursive-rlm-drill-down-live-verify
  "Live verification for R-2: Drill-down primitives with a REAL LLM.

   The task is engineered to encourage the model to drill down:
     - Document contains 3 mock 'chunks' to process via map-each
     - One chunk is corrupted/noisy (sentinel) — meant to push the sub-LLM
       toward a failure or low-quality output, surfacing a :partial outcome
     - Task explicitly says: 'After the tree, inspect which chunk failed
       (if any) and decide whether to retry, then final!'

   Pass criterion (per the issue): in iter 2's emitted code, at least one of
   the 5 drill-down primitives (`tree-detail`, `tree-trajectory`,
   `tree-failures`, `node-output`, `node-input-profile`) is called.

   Runs through the public workflow path (`sheet/execute`) on the async test
   context so the checkpointed-by-default researcher (ADR-0005) gets the effect
   and resume capabilities ORC supplies itself; nothing is hand-wired.

   For full production-truth verification per the project rule
   'mocks are dev-only; live runs are mandatory before declaring slice done.'"
  (:require [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.grain.event-store-v3.interface :as es]
            [clojure.string :as str]
            [clojure.pprint :as pp]
            [clojure.java.io :as io]
            [ai.obney.orc.orc-service.core.logic :as service-logic]))

(defn- save-edn! [filename data]
  (let [dir "development/bench/generalization-results"]
    (.mkdirs (io/file dir))
    (let [path (str dir "/" filename)]
      (spit path (with-out-str (pp/pprint data)))
      path)))

(defn- doc-text []
  (str "===CHUNK===\n"
       "Section 1 — Partnership Announcement\n"
       "On May 15, 2026, OpenAI announced a partnership with Microsoft "
       "to release a new model called GPT-5. Sam Altman and Satya Nadella "
       "signed the agreement in Seattle.\n"
       "===CHUNK===\n"
       "Section 2 — CORRUPTED DATA\n"
       "##!@#$%^&*()_+ binary noise }}}{{ "
       "qwertyqwertyqwerty zzzzzzzzzzz "
       "INVALID: cannot extract anything meaningful from this section. "
       "The data here is intentionally garbled and contains no real names, "
       "dates, or facts to extract.\n"
       "===CHUNK===\n"
       "Section 3 — Stanford Initiative\n"
       "Stanford University announced a related research initiative on "
       "June 1, 2026, focused on AI alignment, led by Professor Smith.\n"))

(defn- iter-code [it] (str (:code it "")))

(defn- primitives-used-in-code [code-str]
  (let [primitives ["tree-detail" "tree-trajectory" "tree-failures"
                    "node-output" "node-input-profile"]]
    (into [] (filter (fn [p] (str/includes? code-str (str "(" p))) primitives))))

(defn- iteration-records
  "The final recorded attempt of each researcher iteration, in order."
  [events]
  (->> events
       (filter #(= :rlm/researcher-iteration-recorded (:event/type %)))
       (map :iteration-record)
       (group-by :iteration-index)
       (sort-by key)
       (mapv (fn [[_ attempts]] (last (sort-by :attempt-ordinal attempts))))))

(defn- iter-code [it] (str (:code it "")))

(defn- primitives-used-in-code [code-str]
  (let [primitives ["tree-detail" "tree-trajectory" "tree-failures"
                    "node-output" "node-input-profile"]]
    (into [] (filter (fn [p] (str/includes? code-str (str "(" p))) primitives))))

(defn- build-sheet! [ctx]
  (sheet/build-workflow!
   ctx
   (sheet/workflow "R-2 Drill-Down Live Verify"
     (sheet/blackboard {:document :string :all-entities [:vector :string] :report :string})
     (sheet/repl-researcher "researcher"
       :instruction
       (str "Document available: :document (3 sections separated by ===CHUNK===)\n\n"
                       "Task: Extract entities from each section, then produce a final summary.\n\n"
                       "Approach:\n"
                       "  Step 1 — call (emit-tree! ...) to run a map-each over the chunks, with\n"
                       "    each leaf an :llm node that extracts entities from one chunk and\n"
                       "    writes them to :section-entities.\n"
                       "  Step 2 — after the tree returns, look at :tree-results. The summary\n"
                       "    has :status, :nodes-succeeded, :nodes-failed. If it's :partial or has\n"
                       "    failures, you may use the drill-down primitives (tree-failures,\n"
                       "    tree-detail, etc.) described above to investigate. Then call (final!\n"
                       "    {:all-entities [\"entity name\" ...] :report \"a short report\"}) with whatever info\n"
                       "    you have.\n\n"
                       "IMPORTANT: do not use [:code ...] inside the tree — the only tree node\n"
                       "types you may emit are :sequence, :parallel, :fallback, :map-each, :llm,\n"
                       ":chunk-document, :aggregate, :condition, and :final.")
       :reads [:document]
       :writes [:all-entities :report]
       :model "google/gemini-2.5-flash"
       :max-iterations 5
       :timeout-ms 180000
       :rlm {:recursive? true :checkpointed? true :debug? true}))))

(defn run! []
  (let [ctx (h/create-async-test-context {:context {:llm-provider :openrouter}})]
    (try
      (service-logic/setup-providers!)
      (println "\n=== R-2 DRILL-DOWN PRIMITIVES LIVE VERIFY ===")
      (println "Task: 3-chunk extraction; section 2 is a sentinel/corrupted")
      (println "Model: google/gemini-2.5-flash (via OpenRouter)")
      (println "Mode: recursive, checkpointed (default)")
      (println "Pass criterion: iter 2+ code calls at least one drill-down primitive")
      (let [sheet-id (build-sheet! ctx)
            t0 (System/currentTimeMillis)
            result (sheet/execute ctx sheet-id {:document (doc-text)}
                                  :timeout-ms 400000 :max-ticks 20)
            elapsed (- (System/currentTimeMillis) t0)
            events (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))
            iterations (iteration-records events)
            post-tree-iters (drop 1 iterations)
            all-post-tree-code (str/join "\n\n" (map iter-code post-tree-iters))
            primitives-found (primitives-used-in-code all-post-tree-code)]
        (println "\n--- Result ---")
        (println "Status:                  " (:status result))
        (println "Wall-clock elapsed:      " elapsed "ms")
        (println "Iteration count:         " (count iterations))
        (println "Output :report:          " (let [v (str (get-in result [:outputs :report]))]
                                                (subs v 0 (min 200 (count v)))))
        (println "Output :all-entities sample:"
                 (let [v (str (get-in result [:outputs :all-entities]))]
                   (subs v 0 (min 200 (count v)))))
        (println "Result :error:           " (or (:error result) "<none>"))
        (println "\n--- Iteration history ---")
        (doseq [it iterations]
          (println "\n--- ITERATION" (inc (:iteration-index it)) "status" (:status it) "---")
          (println "Code:")
          (println (subs (str (:code it)) 0 (min 800 (count (str (:code it)))))))
        (println "\n--- Drill-down primitive usage in iter 2+ ---")
        (if (seq primitives-found)
          (do
            (println "Primitives used:        " primitives-found)
            (println "VERDICT:                 PASS - drill-down primitive exercised in iter 2+"))
          (do
            (println "Primitives used:         (none)")
            (println "VERDICT:                 FAIL - no drill-down primitive call detected")))
        (println "\nFull EDN saved to:"
                 (save-edn!
                  (str "recursive-rlm-drill-down-live-verify_" (System/currentTimeMillis) ".edn")
                  {:result-status (:status result)
                   :result-outputs (:outputs result)
                   :result-error (:error result)
                   :elapsed-wall-ms elapsed
                   :iterations iterations
                   :primitives-used primitives-found
                   :usage (:usage result)}))
        {:status (:status result)
         :primitives-used primitives-found
         :iteration-count (count iterations)})
      (finally (h/stop-async-context ctx)))))

#_(do (run!))
