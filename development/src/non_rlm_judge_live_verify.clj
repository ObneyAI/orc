(ns non-rlm-judge-live-verify
  "LIVE verify that judges fire on a NON-REPL-RESEARCHER sheet — a plain
   `:sequence` of `:llm` leaves with an explicit `:judges` attachment.

   Verifies:
     1. Without Living Description flag → 0 judge events (baseline)
     2. With flag ON + explicit `:judges` on a `:leaf` → judge fires on
        :sheet/node-execution-completed, emits :judge/score-emitted
     3. The rolling-metrics read-model aggregates the score
     4. Multiple runs accumulate rolling counts and judge averages

   Runs against a tiny QA task so wall-clock and OpenRouter spend stay
   small. Uses the bench runner's context-bootstrap for parity with
   other live verifies."
  (:require [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.interface.read-models :as orm]
            [ai.obney.orc.evaluation.interface]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.judge-runtime]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [runner]))

(defn count-events [ctx event-type]
  (count (into [] (es/read (:event-store ctx)
                           {:types #{event-type}
                            :tenant-id (:tenant-id ctx)}))))

(defn build-judged-workflow []
  (sheet/workflow "non-rlm-judge-verify"
    (sheet/blackboard {:question :string
                       :answer :string})
    (sheet/judges
      {:answer-grounding {:type :grounding
                          :criteria "The answer must directly address the question. Penalize off-topic or non-responsive answers."
                          :weight 1.0}})
    (sheet/sequence "main"
      (sheet/llm "answer-it"
        :model "google/gemini-3-flash-preview"
        :instruction "Answer the following question in 1-2 sentences. Be direct."
        :reads [:question]
        :writes [:answer]
        :judges ["answer-grounding"]))))

(defn run-sheet! [ctx sheet-id question wait-ms]
  (cp/process-command
    (assoc ctx :command
           {:command/name :sheet/tick-tree
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :sheet-id sheet-id
            :inputs {:question question}}))
  (Thread/sleep wait-ms))

(defn summarize-rolling [ctx sheet-id]
  {:tree-rolling (orm/get-tree-rolling-metrics ctx sheet-id)})

(defn run-verify! []
  (runner/start!)
  (let [ctx @@#'runner/system-state
        questions ["What is 2 + 2?"
                   "Who wrote Hamlet?"
                   "What color is the sky on a clear day?"]
        wait-ms 18000]

    (println "\n=== Phase A: baseline — flag OFF ===")
    (println "Living-description-enabled?:" (ontology/get-living-description-enabled? ctx))
    (let [workflow (build-judged-workflow)
          sheet-id (sheet/build-workflow! ctx workflow)
          before {:score-events (count-events ctx :judge/score-emitted)
                  :node-completed (count-events ctx :sheet/node-execution-completed)}]
      (println "  Built sheet-id:" sheet-id)
      (println "  Before: " before)
      (run-sheet! ctx sheet-id (first questions) wait-ms)
      (let [after {:score-events (count-events ctx :judge/score-emitted)
                   :node-completed (count-events ctx :sheet/node-execution-completed)}]
        (println "  After:  " after)
        (println "  Δ score-events:" (- (:score-events after) (:score-events before))
                 "(expected 0 — flag off)")))

    (println "\n=== Phase B: flag ON, run 3 questions ===")
    (cp/process-command
      (assoc ctx :command
             {:command/name :ontology/set-living-description-enabled
              :command/id (random-uuid)
              :command/timestamp (time/now)
              :enabled? true}))
    (Thread/sleep 200)
    (println "Living-description-enabled?:" (ontology/get-living-description-enabled? ctx))
    (let [workflow (build-judged-workflow)
          sheet-id (sheet/build-workflow! ctx workflow)
          before {:score-events (count-events ctx :judge/score-emitted)
                  :node-completed (count-events ctx :sheet/node-execution-completed)}]
      (println "  Built sheet-id:" sheet-id)
      (println "  Before: " before)
      (doseq [[i q] (map-indexed vector questions)]
        (println (str "  Run " (inc i) ": " q))
        (run-sheet! ctx sheet-id q wait-ms))
      (let [after {:score-events (count-events ctx :judge/score-emitted)
                   :node-completed (count-events ctx :sheet/node-execution-completed)}]
        (println "  After:  " after)
        (println "  Δ score-events:" (- (:score-events after) (:score-events before))
                 "(expected 3 — one per run)"))

      (println "\n--- Rolling metrics ---")
      (let [rolling (summarize-rolling ctx sheet-id)]
        (clojure.pprint/pprint rolling)))

    (println "\n=== Phase B sanity: re-read score-emitted events ===")
    (let [score-events (into [] (es/read (:event-store ctx)
                                         {:types #{:judge/score-emitted}
                                          :tenant-id (:tenant-id ctx)}))]
      (println "  Total :judge/score-emitted events in store:" (count score-events))
      (doseq [[i e] (map-indexed vector (take 5 score-events))]
        (println (str "  [" (inc i) "] judge=" (:judge-name e)
                      " score=" (:score e)
                      " feedback-preview=" (when-let [f (:feedback e)]
                                             (subs f 0 (min 80 (count f)))))))))

  (runner/stop!)
  (println "\n=== VERIFY COMPLETE ==="))
