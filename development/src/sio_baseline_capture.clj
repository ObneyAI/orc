(ns sio-baseline-capture
  "SIO-MIGRATION parity harness — capture the LLM-shaped surfaces on the CURRENT
   tree so 'response quality and performance are on par' becomes a MEASURED
   claim instead of an impression.

   Run this BEFORE the sio merge and again AFTER, with the same inputs, and diff
   the two reports.

     clj -M:dev:test -m sio-baseline-capture <out-file> [runs]

   WHY THESE SURFACES. Each exercises a distinct thing the migration changes:

     survey   — repl-researcher + RLM code-gen + MARKER parsing + a structured
                `final!` write validated against a declared Malli schema. This is
                the richest single probe we own, and it currently reproduces a
                KNOWN defect with a known shape (`:sample` arrives as the
                source-tool's pagination ENVELOPE, not its rows), which makes it
                the most sensitive before/after signal available.
     judges   — `:use-function-calling? true` + a provider-facing NUMERIC enum
                (`[:enum 1 2 3 4 5]`), which the migration guide says degrades
                structured-output reliability. `scale/gate-banded-output` throws
                loudly on an unusable `:level`, so a reliability drop shows up as
                a THROW RATE, not as silently wrong scores. That is why every run
                is recorded pass/fail rather than only the happy path.

   DISCIPLINE: outputs are captured VERBATIM and never truncated; every run is
   recorded even when it throws; N runs (default 3) because a single sample
   cannot separate a migration regression from ordinary model variance."
  (:require [clojure.pprint :as pp]
            [eb12-graph-b-central-evolver :as b]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.orc.evaluation.core.judges :as judges]))

(def ^:private trace-data
  "FIXED input for the judges — identical across before/after so any difference
   in the verdict is attributable to the migration, not to the prompt."
  {:instruction "Summarise the key risk in the supplied incident report."
   :inputs "Incident 4417: the nightly export ran twice because the scheduler
            retried after a timeout, so downstream counts were doubled for one
            day. No data was lost. The retry had no idempotency key."
   :response "The main risk is duplicate processing: the scheduler retried a
              timed-out export with no idempotency key, so the same batch was
              applied twice and downstream counts doubled for a day. Nothing was
              lost, but the same class of retry can silently double any
              non-idempotent job."})

(defn- timed
  "Run `f`, returning {:ok? :value :error :ms}. NEVER lets a throw end the run —
   a throw IS the measurement for the judge surface."
  [f]
  (let [start (System/currentTimeMillis)]
    (try
      (let [v (f)]
        {:ok? true :value v :ms (- (System/currentTimeMillis) start)})
      (catch Throwable t
        {:ok? false
         :error {:class (str (class t)) :message (.getMessage t)
                 :data (ex-data t)}
         :ms (- (System/currentTimeMillis) start)}))))

(defn- sample-shape
  "Structural description of the survey's `:sample` — the field carrying the
   known defect. Reports the TYPE of each element, which is exactly what the
   migration could change."
  [sample]
  (cond
    (nil? sample) {:type :nil}
    (coll? sample) {:type (str (type sample))
                    :count (count sample)
                    :element-types (into (sorted-set)
                                         (map (fn [e] (str (type e))) sample))
                    :first-three (vec (take 3 sample))}
    :else {:type (str (type sample))}))

(defn- capture-survey [runs]
  (let [src (->> (b/sources) (filter #(= :pseo (:name %))) first
                 ((fn [s] (select-keys s [:type :path]))))]
    (vec
     (for [i (range runs)]
       (let [dir (str "/tmp/sio-baseline-survey-" i)
             db-file (str dir "-events.db")]
         (doseq [s ["" "-wal" "-shm"]]
           (let [f (java.io.File. (str db-file s))] (when (.exists f) (.delete f))))
         (let [d (java.io.File. dir)]
           (when (.exists d) (doseq [c (.listFiles d)] (.delete c))))
         (let [ctx (#'b/make-ctx {:reuse {:dir dir :db-file db-file
                                          :tenant-id (random-uuid)}})
               r (timed #(deref (future (ce/delegate-survey!
                                         ctx {:source src :goal b/domain-goal
                                              :model b/default-model}))
                                900000 :TIMEOUT))
               profile (get-in r [:value :profile])]
           {:run i
            :ms (:ms r)
            :ok? (:ok? r)
            :error (:error r)
            :status (get-in r [:value :status])
            ;; A no-throw is NOT success here: delegate-survey! returns a
            ;; :failure ENVELOPE rather than throwing, so counting :ok? alone
            ;; reported 3/3 for three failed runs. Success must be asserted
            ;; against the envelope's own status.
            :success? (= :success (get-in r [:value :status]))
            :error-envelope (get-in r [:value :error])
            :profile-keys (when (map? profile) (vec (keys profile)))
            :sample-shape (sample-shape (:sample profile))
            ;; VERBATIM, never truncated (discipline 11)
            :profile-verbatim profile}))))))

(defn- capture-judge [judge-fn label runs]
  (vec
   (for [i (range runs)]
     (let [r (timed #(judge-fn {:inputs {:trace-data trace-data}}))
           result (some-> (:value r) vals first)]
       {:run i
        :judge label
        :ms (:ms r)
        ;; A THROW is the measurement here: gate-banded-output throws when the
        ;; model returns no usable :level. Reliability shows up as this rate.
        :ok? (:ok? r)
        :error (:error r)
        :level (:level result)
        :score (:score result)
        :usage (get-in result [:model-provenance :usage])
        :model (get-in result [:model-provenance :model])
        :verbatim (:value r)}))))

(defn -main [& [out-file runs-str]]
  (when-not (System/getenv "OPENROUTER_API_KEY")
    (println "OPENROUTER_API_KEY required") (System/exit 2))
  (let [out (or out-file "/tmp/sio-capture.edn")
        runs (Integer/parseInt (or runs-str "3"))
        _ (println "=== SIO parity capture ===  runs:" runs "  out:" out)
        ;; HARNESS FAULT FIXED: without this every call died instantly with
        ;; "Configuration not found {:config-name :openrouter :available nil}",
        ;; which the first run reported as 0/3 judges and a bogus 3/3 survey.
        ;; Register BEFORE anything else, and prove the provider is live.
        _ (b/register-openrouter! b/default-model)
        _ (println "    provider registered; model:" b/default-model)
        _ (println "--- judges (function-calling + numeric enum) ---")
        grounding (capture-judge judges/grounding-judge :grounding runs)
        _ (println "    grounding ok:" (count (filter :ok? grounding)) "/" runs)
        reasoning (capture-judge judges/reasoning-judge :reasoning runs)
        _ (println "    reasoning ok:" (count (filter :ok? reasoning)) "/" runs)
        _ (println "--- survey (repl-researcher + markers + structured write) ---")
        survey (capture-survey runs)
        _ (println "    survey ok:" (count (filter :success? survey)) "/" runs)
        report {:captured-at-commit (System/getenv "SIO_CAPTURE_COMMIT")
                :runs runs
                :judges {:grounding grounding :reasoning reasoning}
                :survey survey}]
    (spit out (with-out-str (pp/pprint report)))
    (println "\n=== SUMMARY ===")
    (doseq [[label rows] [["grounding" grounding] ["reasoning" reasoning]]]
      (println (format "  %-10s ok %d/%d   levels %s   median-ms %s"
                       label (count (filter :ok? rows)) runs
                       (pr-str (mapv :level rows))
                       (pr-str (nth (sort (mapv :ms rows)) (quot runs 2))))))
    (println (format "  %-10s ok %d/%d   sample-element-types %s   median-ms %s"
                     "survey" (count (filter :success? survey)) runs
                     (pr-str (mapv #(get-in % [:sample-shape :element-types]) survey))
                     (pr-str (nth (sort (mapv :ms survey)) (quot runs 2)))))
    (println "\nwrote" out)
    (shutdown-agents)
    (System/exit 0)))
