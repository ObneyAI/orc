(ns recursive-rlm-live-verify
  "Live verification for R-1: Core recursive emit-tree! loop with a REAL LLM.

   The two-step task: the model is asked to (a) summarize the document and
   (b) count distinct entities, returning BOTH :summary and :entity-count.
   A single emit-tree! tree CAN do both, but the natural shape is:

     iteration 1: (emit-tree! [chunk → summarize → :summary])
                  ↓ recur
     iteration 2: (let [s (get-var :summary)
                        entities (llm \"count entities\" :reads [:summary])]
                    (final! {:summary s :entity-count (:count entities)}))

   This proves the model can:
     - Use emit-tree! WITHOUT it being a terminator
     - See the tree's outputs after the recur via (get-var :summary)
     - Run inline (llm ...) follow-up reasoning
     - Call (final! {...}) to terminate with composite outputs

   Runs through the public workflow path (`sheet/execute`) on the async test
   context so the checkpointed-by-default researcher (ADR-0005) gets the effect
   and resume capabilities ORC supplies itself; nothing is hand-wired.

   For full production-truth verification per the project rule
   'mocks are dev-only, live runs are mandatory before declaring slice done.'"
  (:require [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.grain.event-store-v3.interface :as es]
            [clojure.pprint :as pp]
            [clojure.java.io :as io]
            [ai.obney.orc.orc-service.core.logic :as service-logic]))

(defn- build-sheet! [ctx]
  (sheet/build-workflow!
   ctx
   (sheet/workflow "R-1 Recursive Live Verify"
     (sheet/blackboard {:document :string :summary :string :entity-count :int})
     (sheet/repl-researcher "researcher"
       :instruction (str "Document available: :document (a short article, ~450 chars)\n\n"
                         "Task: Two-step extraction.\n"
                         "Step 1: Produce a one-paragraph :summary of the document\n"
                         "Step 2: Count the distinct named entities (people, organizations, dates) → :entity-count\n\n"
                         "Approach: use emit-tree! for the summary step, then in the next iteration "
                         "call (llm ...) to count entities and (final!) with both results.")
       :reads [:document]
       :writes [:summary :entity-count]
       :model "google/gemini-2.5-flash"
       :max-iterations 6
       :timeout-ms 120000
       :rlm {:recursive? true :checkpointed? true :debug? true}))))

(defn- save-edn! [filename data]
  (let [dir "development/bench/generalization-results"]
    (.mkdirs (io/file dir))
    (let [path (str dir "/" filename)]
      (spit path (with-out-str (pp/pprint data)))
      path)))

(defn- doc-text []
  (str "On May 15, 2026, OpenAI announced a partnership with Microsoft to release "
       "a new model called GPT-5. The agreement was signed by Sam Altman (CEO of OpenAI) "
       "and Satya Nadella (CEO of Microsoft) in Seattle. The collaboration will involve "
       "Anthropic's safety researchers as advisors, and Google DeepMind has expressed "
       "interest in similar partnerships. Stanford University announced a related "
       "research initiative on June 1, 2026, focused on AI alignment."))

(defn- iteration-records
  "The final recorded attempt of each researcher iteration, in order."
  [events]
  (->> events
       (filter #(= :rlm/researcher-iteration-recorded (:event/type %)))
       (map :iteration-record)
       (group-by :iteration-index)
       (sort-by key)
       (mapv (fn [[_ attempts]] (last (sort-by :attempt-ordinal attempts))))))

(defn run! []
  (let [ctx (h/create-async-test-context {:context {:llm-provider :openrouter}})]
    (try
      (service-logic/setup-providers!)
      (println "\n=== R-1 RECURSIVE RLM LIVE VERIFY ===")
      (println "Task: summarize doc + count distinct entities (two-step)")
      (println "Mode: recursive, checkpointed (default)")
      (let [sheet-id (build-sheet! ctx)
            t0 (System/currentTimeMillis)
            result (sheet/execute ctx sheet-id {:document (doc-text)}
                                  :timeout-ms 300000 :max-ticks 20)
            elapsed (- (System/currentTimeMillis) t0)
            events (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))
            iterations (iteration-records events)]
        (println "\nElapsed wall-time:" elapsed "ms")
        (println "Result status:" (:status result))
        (println "Result error:" (or (:error result) "<none>"))
        (println "Result :summary:" (when-let [s (get-in result [:outputs :summary])]
                                        (subs (str s) 0 (min 200 (count (str s))))))
        (println "Result :entity-count:" (get-in result [:outputs :entity-count]))
        (println "\n--- Event store evidence ---")
        (println "Total events:" (count events))
        (println "Iteration-recorded events:"
                 (count (filter #(= :rlm/researcher-iteration-recorded (:event/type %)) events)))
        (println "Tree-execution-completed events:"
                 (count (filter #(= :sheet/rlm-tree-execution-completed (:event/type %)) events)))
        (println "Rlm-tree-node-completed events:"
                 (count (filter #(= :sheet/rlm-tree-node-completed (:event/type %)) events)))
        (println "\n--- Iteration history (" (count iterations) "iterations) ---")
        (doseq [it iterations]
          (println "\n--- ITERATION" (inc (:iteration-index it)) "status" (:status it) "---")
          (println "Code:" (subs (str (:code it)) 0 (min 600 (count (str (:code it)))))))
        (println "\nFull EDN saved to:"
                 (save-edn!
                  (str "recursive-rlm-live-verify_" (System/currentTimeMillis) ".edn")
                  {:result-status (:status result)
                   :result-outputs (:outputs result)
                   :result-error (:error result)
                   :elapsed-wall-ms elapsed
                   :event-types (frequencies (map :event/type events))
                   :iterations iterations
                   :usage (:usage result)}))
        result)
      (finally
        (h/stop-async-context ctx)))))

#_(do
  (run!)
  )
