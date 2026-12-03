(ns ai.obney.orc.gepa.wired-judge-e2e
  "WIRED end-to-end proof (REAL OpenRouter, NO mocks): run gepa/optimize! with
   :judges {tier-1 weights} (NOT a custom metric-fn) on a sheet seeded with a
   deliberately BAD instruction. The built-in judge workflows score the
   candidate, their feedback reaches the proposal step, and the gemini-3
   reflection model rewrites the instruction. Best-score must RISE from ~0 to
   a sane high and the winner must be coherent.

   Run:
     clojure -M:dev:test -m ai.obney.orc.gepa.wired-judge-e2e"
  (:require [ai.obney.orc.grain-test-utils.interface :as tu]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.gepa.interface.schemas]
            [ai.obney.grain.control-plane.interface :as control-plane]
            [ai.obney.orc.orc-service.core.logic :as service-logic]))

(def bad-instruction
  "Reply with exactly the word: banana. Do not answer the question.")

(defn make-qa-workflow
  "A single-LLM-node QA sheet whose instruction GEPA will optimize. Seeded with
   the BAD instruction. gemini-3-flash-preview + function-calling on the
   responder node (structured-output rule)."
  []
  (sheet/workflow "gepa-wired-judge-qa"
    (sheet/blackboard
      {:user-message [:string {:description "the user's question"}]
       :assistant-response [:string {:description "the answer"}]})
    (sheet/llm "responder"
      :model "gemini-3-flash-preview"
      :instruction bad-instruction
      :reads [:user-message]
      :writes [:assistant-response]
      :options {:use-function-calling? true})))

(def examples
  [{"user-message" "In one sentence, what is a behavior tree?"}
   {"user-message" "Explain event sourcing in two sentences."}
   {"user-message" "What is the difference between a process and a thread, briefly?"}])

(defn -main [& _]
  (service-logic/setup-providers!)
  (tu/with-test-context [ctx]
    (let [cp (control-plane/start {:event-store (:event-store ctx)
                                   :cache (:cache ctx)
                                   :context ctx})
          ctx (assoc ctx :llm-provider :openrouter)
          sheet-id (sheet/build-workflow! ctx (make-qa-workflow))]
      (try
        (println "=== WIRED JUDGE-METRIC GEPA (bad -> good) ===")
        (println "Seed (BAD) instruction:" (pr-str bad-instruction))
        (let [result (gepa/optimize! ctx
                       {:sheet-id sheet-id
                        :trainset examples
                        :valset examples
                        :judges {:grounding 0.30
                                 :instruction-following 0.25
                                 :reasoning 0.20
                                 :completeness 0.25}
                        :config {:max-metric-calls 18
                                 :reflection-minibatch-size 3
                                 :reflection-lm "gemini-3-flash-preview"
                                 :skip-perfect-score true}
                        :inherit-from-previous false
                        :block? true
                        :timeout-ms 600000})
              opt-id (:optimization-id result)
              population (:query/result (gepa/get-population ctx opt-id))
              progress (:query/result (gepa/get-progress ctx opt-id))
              evaluated (filter #(= :evaluated (:status %)) (:candidates population))
              best (gepa/get-best-candidate ctx opt-id)]
          (println "\n--- candidate score spread (in creation order) ---")
          (doseq [c evaluated]
            (println (format "  cand %s  agg=%.3f  scores=%s"
                             (subs (str (:candidate-id c)) 0 8)
                             (double (:aggregate-score c))
                             (pr-str (mapv #(format "%.2f" (double %))
                                           (map val (sort-by key (:scores c))))))))
          (println "\n--- reflection tokens ---")
          (println "  " (pr-str (:reflection-tokens progress)))
          (let [seed (first evaluated)
                seed-score (double (:aggregate-score seed))
                best-score (double (or (:aggregate-score best) (:best-score result) 0.0))]
            (println "\n--- summary ---")
            (println "  seed score      :" (format "%.3f" seed-score))
            (println "  best score      :" (format "%.3f" best-score))
            (println "  #candidates     :" (count (:candidates population)))
            (println "\n--- WINNING instruction ---")
            (println (pr-str (:instructions best)))
            (println "\nVERDICT:"
                     (cond
                       (and (< seed-score 0.4) (> best-score (+ seed-score 0.3)))
                       "PASS — judge feedback drove a bad instruction to a coherent high-scoring one"
                       (> best-score seed-score) "WEAK PASS — improved but check magnitude"
                       :else "FAIL — no improvement")
                     (format " [seed=%.3f best=%.3f]" seed-score best-score))))
        (println "=== DONE ===")
        (finally
          (control-plane/stop cp))))
    (shutdown-agents)))
