(ns predict-rlm-comparison.run.recursive.fable-all
  "Standalone -main runner: all 5 predict-rlm comparison benchmarks in
   recursive mode with Claude Fable 5 as the prime (Phase-1 tree designer)
   and Claude Haiku 4.5 as the sub-LM (Phase-2 :llm nodes), via OpenRouter.

   Experimental/local — model-comparison sweep against the gpt-5.4 terminal
   headlines and gemini-3-flash runs. Self-improving loop stays OFF
   (:auto-classify? is never set; recursive mode alone does not enable it).

   Result EDNs land in results/ with slugs like
   image-analysis-fable-recursive_<timestamp>.edn — distinguishable from
   both the terminal headlines and the earlier -recursive experiments.

   Usage:
     export OPENROUTER_API_KEY=sk-or-v1-...
     clj -M:dev:test -m predict-rlm-comparison.run.recursive.fable-all"
  (:require [predict-rlm-comparison.runner :as runner]
            [predict-rlm-comparison.run.recursive._common :as r]
            [predict-rlm-comparison.tasks.image-analysis :as image-analysis]
            [predict-rlm-comparison.tasks.document-redaction :as document-redaction]
            [predict-rlm-comparison.tasks.invoice-processing :as invoice-processing]
            [predict-rlm-comparison.tasks.contract-comparison :as contract-comparison]
            [predict-rlm-comparison.tasks.document-analysis :as document-analysis])
  (:gen-class))

(def prime-model "anthropic/claude-fable-5")
(def sub-model "anthropic/claude-haiku-4.5")

(defn ->fable
  "Fable-5 recursive variant of a benchmark task:
   - :model / :sub-model overridden to the Fable 5 + Haiku 4.5 pair
   - :slug suffixed with -fable, then ->recursive adds -recursive
     (final slug: <slug>-fable-recursive)"
  [task]
  (-> task
      (assoc :model prime-model
             :sub-model sub-model
             :slug (str (:slug task) "-fable")
             :name (str (:name task) " (fable-5)"))
      (r/->recursive)))

(def ^:private tasks
  "Tasks in fastest-first execution order (same as run.all)."
  [image-analysis/task
   document-redaction/task
   invoice-processing/task
   contract-comparison/task
   document-analysis/task])

(defn- check-prerequisites! []
  (when-not (System/getenv "OPENROUTER_API_KEY")
    (binding [*out* *err*]
      (println "ERROR: OPENROUTER_API_KEY environment variable not set.")
      (println "Get a key at https://openrouter.ai and export it:")
      (println "  export OPENROUTER_API_KEY=sk-or-v1-..."))
    (System/exit 1)))

(defn- run-one!
  "Run a single task variant; a hard throw becomes a :failure record so the
   rest of the sweep still runs."
  [task]
  (try
    (runner/run! task)
    (catch Throwable t
      (binding [*out* *err*]
        (println (str "Benchmark threw: " (:name task) " — " (.getMessage t)))
        (.printStackTrace t))
      {:task-name (:name task)
       :status :failure
       :error (.getMessage t)})))

(defn -main [& _args]
  (check-prerequisites!)
  (let [start-ms (System/currentTimeMillis)]
    (println)
    (println "==========================================================================")
    (println "Running all 5 predict-rlm benchmarks — RECURSIVE mode")
    (println (str "Prime: " prime-model "  Sub: " sub-model))
    (println "==========================================================================")
    (try
      (runner/start!)
      (let [results (mapv (comp run-one! ->fable) tasks)
            any-failed? (some #(not= :success (:status %)) results)
            duration-ms (- (System/currentTimeMillis) start-ms)
            mins (long (/ duration-ms 60000))
            secs (long (/ (mod duration-ms 60000) 1000))]
        (println)
        (println "==========================================================================")
        (println (str "All 5 benchmarks complete in " mins "m " secs "s"))
        (println "==========================================================================")
        (println)
        (println "## Per-benchmark status")
        (doseq [r results]
          (println (format "  %-55s %s  duration=%.1fs  tokens=%s"
                           (:task-name r "<unknown>")
                           (:status r)
                           (/ (:duration-ms r 0) 1000.0)
                           (or (get-in r [:usage :total-tokens]) "n/a"))))
        (println)
        (runner/stop!)
        (when any-failed?
          (binding [*out* *err*]
            (println "One or more benchmarks did not return :success — see EDN files for detail."))
          (System/exit 1)))
      (catch Throwable t
        (binding [*out* *err*]
          (println "Run failed:" (.getMessage t))
          (.printStackTrace t))
        (try (runner/stop!) (catch Throwable _))
        (System/exit 1)))))
