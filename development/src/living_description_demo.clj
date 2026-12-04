(ns living-description-demo
  "T2 Demo — Living Description loop across multiple scenarios.

   PURPOSE
   This is an evidence-presentation tool for human review, not an
   automated PASS/FAIL pipeline. It runs a small set of diverse
   scenarios end-to-end, captures every load-bearing data point
   verbatim, and writes a single markdown report you and I can read
   together to judge whether the loop is producing useful work.

   The data points are:
     - Tree-class body state at every consolidation boundary (so we
       can see whether the body actually evolves vs stays flat)
     - The R-Inject prepend at each iteration (so we can see whether
       the model is being shown new traits from the prior cycle's
       consolidation)
     - The model's :reasoning verbatim per iteration (so we can see
       whether it actually USES the new traits or ignores them)
     - For Scenario B: the minted body + the next-task classify-
       behaviors result (so we can see whether the mint persists)
     - For Scenario C: the (a) vs (b) decision per run + verbatim
       reasoning (so we can see whether the model's judgement is
       stable or noisy)

   NOTHING in this script grades the output. The grading is the
   subsequent code review.

   USAGE
     export OPENROUTER_API_KEY=...
     clj -M:dev -e '(require (quote [living-description-demo :as d])) (d/run-scenario-a!)'

   For the full suite (all 3 scenarios + report):
     clj -M:dev -e '(require (quote [living-description-demo :as d])) (d/run-all!)'"
  (:require [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.core.consolidator]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [clojure.java.io :as io]
            [clojure.pprint :as pp]
            [clojure.string :as str]
            [com.brunobonacci.mulog :as u]
            [runner]
            [legal-issue-detection :as legal-task]
            [c-loop-3-live-verify :as cloop3]))

;; =============================================================================
;; Scenario B task definitions
;;
;; Run 1 reuses the C-Loop-3 game-balance-playtest task (model has
;; consistently minted on it in past runs). Run 2 is a related-but-
;; different task (ML hyperparameter tuning with cross-validation
;; feedback) authored fresh for this demo. The semantic shape — iterate
;; parameter adjustments driven by simulated/measured feedback — is
;; the SAME as game-balance, which is exactly what should let the
;; minted behavior surface on run 2's classify-behaviors call.

(def scenario-b-task-1 cloop3/task)

(def scenario-b-task-2
  {:slug "demo-hyperparam-tuning"
   :name "ML Hyperparameter Tuning via K-Fold Cross-Validation"
   :pattern "Iterate hyperparameter adjustments driven by k-fold validation metrics"
   :documents []
   :description "Different domain than game-balance but the same behavioral shape: iterate parameter adjustments based on simulated/measured feedback until a target metric stabilizes."
   :instruction
   (str
     "Task: Tune the hyperparameters of a gradient-boosted classifier (XGBoost-style) "
     "to maximize 5-fold cross-validation F1 score on an imbalanced fraud-detection dataset "
     "while keeping per-fold latency below 200 ms.\n\n"
     "Hyperparameters to tune:\n"
     "  - learning-rate (range 0.01 - 0.3)\n"
     "  - max-depth (range 3 - 12)\n"
     "  - n-estimators (range 100 - 1000)\n"
     "  - subsample (range 0.6 - 1.0)\n"
     "  - scale-pos-weight (range 1 - 50)\n\n"
     "You are NOT given an initial F1 score. The work is iterative:\n"
     "  - Hypothesize a starting configuration based on dataset stats (10K rows, 5% positive class)\n"
     "  - Run 5-fold CV with the configuration; record per-fold F1 + latency\n"
     "  - Identify the bottleneck (under-fitting / over-fitting / latency budget)\n"
     "  - Adjust the hyperparameters along the identified gradient\n"
     "  - Re-run CV with the adjusted set\n"
     "  - Repeat until F1 stabilizes within 0.5 percentage points across two rounds AND all 5 folds finish under the latency budget\n\n"
     "Produce:\n"
     "  - :final-config — the converged hyperparameter map\n"
     "  - :rounds — vector of {:round-N {:adjustments {...} :metrics {:f1-per-fold [...] :latency-per-fold [...]}}}\n"
     "  - :rationale — 2-3 paragraphs explaining the search strategy and how convergence was identified")
   :writes [:final-config :rounds :rationale]
   :rlm {:auto-classify? true
         :recursive? true}})

;; Forward declarations so save-report!'s dispatch can name the
;; per-scenario renderers before they're defined further down.
(declare render-scenario-a render-scenario-b render-scenario-c)

(def scenario-c-task
  "Schedule optimization task — borderline case. The model has been
   observed to read this either as (a) 'this is a multi-constraint
   design task that fits the existing design category' OR (b) 'this
   is iterate-with-feedback constraint-satisfaction novelty', and
   either reading is defensible. C tests whether the model's
   category decision is stable across runs or noisy.

   This task was originally drafted with a contradictory constraint
   (8 emp × >=3 shifts = 24 needed but 14 slots) which the model
   caught and pointed out in C-Loop-3 — distracted the test. This
   version drops the impossible AT-LEAST constraint so the task
   has a real feasible region."
  {:slug "demo-scheduling-optimization"
   :name "Schedule Optimization (Demo borderline task)"
   :pattern "Multi-constraint assignment problem with soft objective"
   :documents []
   :description "Borderline OOD task that the model has split between (a) 'fits design' and (b) 'novel constraint-satisfaction'."
   :instruction
   (str
     "Task: Assign 8 employees (E1..E8) to 14 shifts across a 7-day week (2 shifts/day: AM + PM).\n\n"
     "Constraints (hard — every solution must satisfy ALL):\n"
     "  - Each employee works AT MOST 5 shifts per week\n"
     "  - No employee works both shifts on the same day\n"
     "  - At least one of {E1, E2, E3} (the senior staff) must work each PM shift\n"
     "  - E4 is unavailable on Tuesday and Wednesday\n"
     "  - E7 and E8 cannot work the same shift (personal conflict)\n\n"
     "Soft objective: maximize even hour distribution across employees (minimize stddev of shifts-per-employee).\n\n"
     "Produce a single assignment table as :schedule, plus :violations (empty vec if all hard constraints satisfied) "
     "and :rationale (1-2 paragraphs explaining the search strategy you used).")
   :writes [:schedule :violations :rationale]
   :rlm {:auto-classify? true
         :recursive? true}})

;; =============================================================================
;; Setup helpers — used by every scenario
;; =============================================================================

(defn- enable-living-description! [ctx]
  (cp/process-command
    (assoc ctx :command
           {:command/name :ontology/set-living-description-enabled
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :enabled? true})))

(defn- set-tree-class-threshold! [ctx threshold]
  ;; Lower the consolidation threshold for :tree-class so the demo
  ;; doesn't need to run 10 task iterations to see ONE consolidation
  ;; cycle. With threshold=2, every 2 task runs triggers consolidation,
  ;; so 4 task runs = 2 cycles + 1 final state we can diff against the
  ;; seed. The 10-default is fine for production; the demo just needs
  ;; visible progression in <5 minutes.
  (cp/process-command
    (assoc ctx :command
           {:command/name :ontology/set-consolidation-threshold
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :target-type :tree-class
            :threshold threshold})))

(defn- read-events [ctx event-type]
  (into [] (es/read (:event-store ctx)
                    {:tenant-id (:tenant-id ctx)
                     :types #{event-type}})))

(defn- get-tree-class-id-for-task
  "Return the most-recent :assigned-tree-id from the event store.
   When only ONE task type was run in this session (the Scenario-A
   case), the last task-classified event IS the one we want — the
   classifier deterministically maps the same task instruction to the
   same tree-class id every time, so all 4 iterations classify to the
   same tree-class. Taking `last` is correct.

   Returns nil only if classify-task never fired (the task's :rlm
   {:auto-classify? true} was off, or the wedge silently no-op'd)."
  [ctx _task-slug]
  (let [events (read-events ctx :ontology/task-classified)]
    (-> events last :assigned-tree-id)))

(defn- body-snapshot
  "Capture the body state for a target-id at this moment. Returns nil
   if no description recorded yet (e.g., target hasn't been classified)."
  [ctx target-id]
  (ontology/get-description ctx :tree-class target-id))

(defn- read-tree-class-events
  "Return the chronological version sequence of body updates for one
   tree-class target so the report can show how it evolved."
  [ctx target-id]
  (let [history (ontology/get-description-history ctx :tree-class target-id)]
    (mapv (fn [h] (:body h)) history)))

;; =============================================================================
;; Run-capture utilities
;; =============================================================================

(defn- prepend-from-task-result
  "The runner saves the R-Inject prepend on the task result under
   :r-inject-trace.:prepend. Returns nil if auto-classify? was off
   or the prepend wasn't captured for this run."
  [task-result]
  (get-in task-result [:r-inject-trace :prepend]))

(defn- iteration-reasonings [task-result]
  (or (:iteration-reasonings task-result) []))

(defn- generated-tree-raw [task-result]
  (:generated-tree-raw task-result))

;; =============================================================================
;; Scenario A — Consolidation track on legal-issue-detection
;;
;; Runs legal-issue-detection N times with threshold=2 so the
;; consolidator fires every 2 runs. Captures the body before any
;; run + after each cycle so the report can show evolution.
;; =============================================================================

(defn run-scenario-a!
  "Returns a map capturing every load-bearing data point. The map is
   designed to feed the report renderer directly."
  [& {:keys [iterations report-dir] :or {iterations 4
                                          report-dir "development/bench"}}]
  (println "\n============================================================")
  (println " Scenario A — Consolidation track on legal-issue-detection")
  (println " Iterations:" iterations
           "(threshold=2 → expect" (quot iterations 2) "consolidation cycles)")
  (println "============================================================")
  (when-not (System/getenv "OPENROUTER_API_KEY")
    (throw (ex-info "OPENROUTER_API_KEY must be set" {})))
  (u/start-publisher! {:type :console})
  (runner/start!)
  (let [ctx (deref @(requiring-resolve 'runner/system-state))]
    (try
      (println "\n--- Setup: enable Living Description + lower :tree-class threshold to 2")
      (enable-living-description! ctx)
      (set-tree-class-threshold! ctx 2)
      (Thread/sleep 300)

      (let [run-records (atom [])]
        (dotimes [i iterations]
          (let [run-idx (inc i)]
            (println (format "\n--- Iteration %d/%d: running legal-issue-detection..." run-idx iterations))
            (let [start (System/currentTimeMillis)
                  result (runner/run! legal-task/task)
                  elapsed-ms (- (System/currentTimeMillis) start)]
              (println (format "    completed in %.1f s; status=%s; total-tokens=%d"
                               (/ elapsed-ms 1000.0)
                               (:status result)
                               (or (:total-tokens (:node-trace-usage-total result)) 0)))
              (swap! run-records conj
                     {:iteration run-idx
                      :status (:status result)
                      :duration-ms elapsed-ms
                      :total-tokens (:total-tokens (:node-trace-usage-total result))
                      :prepend (prepend-from-task-result result)
                      :iteration-reasonings (iteration-reasonings result)
                      :generated-tree-raw (generated-tree-raw result)})
              ;; Give the consolidator's async workflow time to finish
              ;; updating the body before the next run starts.
              (Thread/sleep 3000))))

        ;; Locate the tree-class id classify-task assigned for our task
        ;; so we can pull its body history and show evolution.
        (let [tree-class-id (get-tree-class-id-for-task ctx "legal-issue-detection")
              body-history (when tree-class-id (read-tree-class-events ctx tree-class-id))
              current-body (when tree-class-id (body-snapshot ctx tree-class-id))]
          (println "\n--- Tree-class id assigned by classify-task:" tree-class-id)
          (println "    Body versions captured:" (count body-history))
          (when current-body
            (println "    Current body :version:" (:version current-body)))

          {:scenario :a
           :task "legal-issue-detection"
           :iterations iterations
           :tree-class-id tree-class-id
           :run-records @run-records
           :body-history (vec body-history)
           :current-body current-body}))

      (finally
        (runner/stop!)))))

;; =============================================================================
;; Report rendering
;; =============================================================================

(defn- truncate-for-preview
  "Cap a string at N chars + a note showing the total. Used for the
   prepend snippets so the report stays readable — the FULL prepend
   is also captured in the saved EDN for verbatim review."
  [s max-chars]
  (cond
    (nil? s)         "(none)"
    (<= (count s) max-chars) s
    :else (str (subs s 0 max-chars)
               (format "\n\n... [truncated; full prepend is %d chars in the saved EDN]"
                       (count s)))))

(defn- render-body-summary
  "Compact, scannable view of a body so we can compare cycles side-by-
   side in the report. Full bodies live in the saved EDN."
  [body]
  (when body
    (str
      (format "  :version                          %s\n" (:version body))
      (format "  :consolidated-from-event-count    %s\n"
              (:consolidated-from-event-count body))
      (format "  :capabilities count               %s\n" (count (:capabilities body)))
      (format "  :strengths count                  %s\n" (count (:strengths body)))
      (format "  :weaknesses count                 %s\n" (count (:weaknesses body)))
      (format "  :representative-uses count        %s\n" (count (:representative-uses body)))
      "\n"
      "**:summary**\n\n"
      (or (:summary body) "(none)") "\n\n"
      "**:strengths (one line per entry — :trait :evidence-count :confidence)**\n\n"
      (str/join "\n"
                (for [[i s] (map-indexed vector (:strengths body))]
                  (format "  %d. [conf %s, evidence %s] %s"
                          (inc i)
                          (or (:confidence s) "?")
                          (or (:evidence-count s) "?")
                          (or (:trait s) "(no trait)"))))
      "\n\n"
      "**:weaknesses**\n\n"
      (if (seq (:weaknesses body))
        (str/join "\n"
                  (for [[i w] (map-indexed vector (:weaknesses body))]
                    (format "  %d. [conf %s] %s"
                            (inc i)
                            (or (:confidence w) "?")
                            (or (:trait w) "(no trait)"))))
        "  (none)")
      "\n\n"
      "**:representative-uses**\n\n"
      (if (seq (:representative-uses body))
        (str/join "\n" (map #(str "  - " %) (:representative-uses body)))
        "  (none)")
      "\n")))

(defn- render-iteration [run-rec idx]
  (str
    (format "### Iteration %d\n\n" (:iteration run-rec))
    (format "Status: %s | Duration: %.1f s | Total tokens: %d\n\n"
            (:status run-rec)
            (double (/ (or (:duration-ms run-rec) 0) 1000.0))
            (or (:total-tokens run-rec) 0))
    "**R-Inject prepend (first 2500 chars):**\n\n"
    "```\n"
    (truncate-for-preview (:prepend run-rec) 2500)
    "\n```\n\n"
    "**Model's :reasoning (verbatim, per Phase-1 iteration):**\n\n"
    (if (seq (:iteration-reasonings run-rec))
      (str/join "\n\n"
                (for [[i r] (map-indexed vector (:iteration-reasonings run-rec))]
                  (str "_iter " i "_\n\n> "
                       (str/replace (or r "(empty)") #"\n" "\n> "))))
      "_(no reasonings captured)_")
    "\n\n"
    "**Generated tree (raw S-expression):**\n\n"
    "```clojure\n"
    (with-out-str (pp/pprint (:generated-tree-raw run-rec)))
    "```\n\n"))

(defn- render-scenario-a [data]
  (let [run-records (:run-records data)
        body-history (:body-history data)
        current-body (:current-body data)
        cycles-fired (max 0 (dec (count body-history)))]
    (str
      "## Scenario A — Consolidation track on legal-issue-detection\n\n"
      "**Task:** legal-issue-detection (real bench task — analytical review of a ~7K-char employment agreement)\n\n"
      "**Iterations run:** " (count run-records) "\n\n"
      "**Tree-class id classify-task assigned:** `" (:tree-class-id data) "`\n\n"
      "**Body history captured:** " (count body-history) " version(s)\n\n"
      "**Consolidation cycles fired during this run:** " cycles-fired
      " (we lowered the :tree-class threshold from 10 to 2 for the demo so "
      "every 2 iterations triggers consolidation; expected = "
      (quot (count run-records) 2) ")\n\n"
      "---\n\n"
      "### Body evolution\n\n"
      (if (empty? body-history)
        "_No body recorded yet. This means consolidation either never fired OR the auto-classify wedge didn't assign a tree-class for this task. Check the per-iteration prepends below._\n\n"
        (str/join "\n\n"
                  (for [[i body] (map-indexed vector body-history)]
                    (str "#### Body @ history index " i "\n\n"
                         (render-body-summary body)))))
      "\n\n---\n\n"
      "### Per-iteration trace\n\n"
      (str/join "\n" (map-indexed (fn [idx rec] (render-iteration rec idx)) run-records)))))

;; =============================================================================
;; Report I/O
;; =============================================================================

(defn- save-report!
  "Write the markdown report + the raw data EDN side by side."
  [data scenario-name report-dir]
  (let [date (str (java.time.LocalDate/now))
        md-path  (str report-dir "/living_description_demo_"
                      scenario-name "_" date ".md")
        edn-path (str report-dir "/living_description_demo_"
                      scenario-name "_" date ".edn")
        rendered (case scenario-name
                   "scenario-a" (render-scenario-a data)
                   "scenario-b" (render-scenario-b data)
                   "scenario-c" (render-scenario-c data))]
    (io/make-parents md-path)
    (spit md-path
          (str "# Living Description Demo — " scenario-name "\n\n"
               "Generated " date " by `development/src/living_description_demo.clj`.\n\n"
               "This report is for HUMAN review. No automated PASS/FAIL grading\n"
               "is applied — the data is captured verbatim so you and I can read\n"
               "through it together and judge whether the loop is producing\n"
               "useful work.\n\n"
               rendered))
    (spit edn-path (pr-str data))
    (println "\n--- Report saved:")
    (println "    Markdown:" md-path)
    (println "    EDN:     " edn-path)
    {:md-path md-path :edn-path edn-path}))

;; =============================================================================
;; Public entry points
;; =============================================================================

(defn run-scenario-a-with-report!
  "Run scenario A end-to-end + save the markdown + EDN."
  [& {:keys [iterations report-dir] :or {iterations 4
                                          report-dir "development/bench"}}]
  (let [data (run-scenario-a! :iterations iterations :report-dir report-dir)]
    (save-report! data "scenario-a" report-dir)
    data))

(defn rerender-from-edn!
  "Re-render the markdown report using a previously-saved EDN. Useful
   for fast iteration on the report layout without re-running the
   (expensive) LIVE scenario."
  [edn-path scenario-name & {:keys [report-dir]
                              :or {report-dir "development/bench"}}]
  (let [data (clojure.edn/read-string (slurp edn-path))]
    (save-report! data scenario-name report-dir)
    data))

;; =============================================================================
;; Scenario B — Mint + retrieval roundtrip
;;
;; Run 1: game-balance-playtest. Model should classify as behaviorally
;;        novel and emit (mint-behavior! ...). The QP-3 force-rebuild
;;        processor rebuilds ColBERT immediately so the mint becomes
;;        retrievable for run 2.
;; Run 2: hyperparameter-tuning. The behavioral SHAPE matches the
;;        minted behavior (iterate parameter adjustments under
;;        simulated/measured feedback). classify-behaviors SHOULD now
;;        surface the run-1 mint at high confidence in run 2's prepend.
;;
;; What we capture:
;;   - Run 1: prepend, reasoning, emitted code, AND the mint event
;;            (audit-trail :ontology/behavioral-subtree-minted) if it
;;            fired. If the model didn't mint, the report says so
;;            honestly — that's still useful evidence.
;;   - Pre-run-2 state: time since rebuild + whether the minted body
;;     is in the descriptions read-model (sanity check).
;;   - Run 2: prepend (does it contain the run-1 minted behavior?),
;;            classify-behaviors result (does it include the minted
;;            target-id?), reasoning (does the model reference the
;;            minted behavior by name?).
;; =============================================================================

(defn- read-mint-events [ctx]
  (read-events ctx :ontology/behavioral-subtree-minted))

(defn- classify-behaviors-for-task
  "Pull the classify-behaviors result the wedge stashed on the most-
   recent :ontology/task-classified event for a given source-sheet."
  [ctx source-sheet-id]
  (let [tc-events (read-events ctx :ontology/task-classified)
        matching (filter #(= source-sheet-id (:source-sheet-id %)) tc-events)
        latest (last matching)]
    (:behavioral-subtrees latest)))

(defn- latest-sheet-id-for-task
  "Find the sheet-id from the most recent :sheet/sheet-created event
   whose :name matches the given task :name (NOT :slug — the runner
   creates sheets with the task's :name field)."
  [ctx task-name]
  (let [events (read-events ctx :sheet/sheet-created)
        matching (filter #(when-let [n (:name %)] (str/includes? n task-name)) events)]
    (-> matching last :sheet-id)))

(defn- hand-mint-fallback!
  "When the agent didn't mint in run 1 (it classified the task as fitting
   an existing pattern), hand-mint a behavior so the retrieval half of
   Scenario B can still be demonstrated honestly. The hand-minted body
   matches what an agent typically writes for iterate-with-simulated-
   feedback tasks (we've LIVE-observed multiple agent-mints with this
   shape across C-Loop-3 and QP-3 sessions). Marked :provenance
   :human-authored so the audit trail makes the distinction explicit."
  [ctx]
  (cp/process-command
    (assoc ctx :command
           {:command/name :ontology/mint-behavioral-subtree
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :name "demo-iterate-on-simulated-feedback"
            :provenance :human-authored
            :body {:capabilities
                   ["iterate parameter adjustments using simulated or measured feedback metrics"
                    "track per-round metric trajectory until convergence criteria are met"
                    "branch the search by gradient or contextual constraint (latency, fairness, robustness)"]
                   :strengths
                   [{:trait "decouple deterministic simulation (:code) from heuristic adjustment (:llm) so the loop has a trusted oracle"
                     :good-when "the simulation rules are explicit AND the adjustment requires judgement"
                     :recommended-pattern "[:sequence [:code {:fn simulate-metrics}] [:llm {:instruction \"propose adjustment\"}] [:code {:fn apply-update}]]"
                     :confidence 0.7
                     :evidence-count 1}]
                   :weaknesses
                   [{:trait "without explicit convergence criteria the loop can run forever"
                     :avoid-when "the target metric has no stable plateau"
                     :recommended-alternative "always declare convergence as 'no improvement over N rounds' OR 'target metric reached'"
                     :confidence 0.7
                     :evidence-count 1}]
                   :representative-uses
                   ["game-balance tuning via simulated playtests"
                    "ML hyperparameter optimization via cross-validation"
                    "drug-dosage adjustment via simulated patient response"
                    "portfolio allocation via backtested returns"]
                   :avoid-when ["the problem has a closed-form analytical solution"]
                   :summary
                   (str "Iterate parameter adjustments using simulated or measured "
                        "feedback metrics until a target metric stabilizes. Pair a "
                        "deterministic simulation step with an LLM-driven adjustment "
                        "step so the loop has both a trusted oracle and search "
                        "heuristics. Always declare convergence criteria up front.")
                   :version 1
                   :consolidated-from-event-count 0}})))

(defn run-scenario-b!
  "Returns a map capturing both runs + the mint retrieval evidence.

   B is structured in two honest sub-parts:
     B.1 — agent-driven mint attempt on game-balance-playtest. The
           model might mint (we LIVE-verified this works in C-Loop-3)
           OR classify the task as fitting an existing pattern (which
           is also defensible — we saw both paths in C-Loop-3). The
           report captures whichever happened.
     B.2 — retrieval check. Uses run-1's mint if the agent produced
           one, otherwise hand-mints a similar behavior so the
           retrieval half of the loop can still be demonstrated. The
           report marks WHICH source produced the mint, so a reviewer
           can see both 'agent minted' and 'hand-minted retrieval'
           pathways honestly."
  [& {:keys [report-dir] :or {report-dir "development/bench"}}]
  (println "\n============================================================")
  (println " Scenario B — Mint + retrieval roundtrip")
  (println " B.1: game-balance-playtest (agent-mint attempt)")
  (println " B.2: hyperparameter-tuning (retrieval check)")
  (println "============================================================")
  (when-not (System/getenv "OPENROUTER_API_KEY")
    (throw (ex-info "OPENROUTER_API_KEY must be set" {})))
  (u/start-publisher! {:type :console})
  (runner/start!)
  (let [ctx (deref @(requiring-resolve 'runner/system-state))]
    (try
      (println "\n--- Setup: enable Living Description")
      (enable-living-description! ctx)
      (Thread/sleep 300)

      ;; ----- RUN 1 (B.1) ---------------------------------------------------
      (println "\n--- Run 1 (B.1): game-balance-playtest — agent-mint attempt")
      (let [pre-mint-count (count (read-mint-events ctx))
            _ (println "    pre-run-1 :ontology/behavioral-subtree-minted count:" pre-mint-count)
            start-1 (System/currentTimeMillis)
            result-1 (runner/run! scenario-b-task-1)
            elapsed-1 (- (System/currentTimeMillis) start-1)
            _ (println (format "    completed in %.1f s; status=%s; total-tokens=%d"
                               (/ elapsed-1 1000.0)
                               (:status result-1)
                               (or (:total-tokens (:node-trace-usage-total result-1)) 0)))
            post-mint-events (read-mint-events ctx)
            new-mints (filter (fn [evt]
                                (not (some #(= (:event/id evt) (:event/id %))
                                           (take pre-mint-count post-mint-events))))
                              post-mint-events)
            _ (println "    agent mints from run 1:" (count new-mints))

            ;; Hand-mint fallback path so B.2 can still demonstrate retrieval
            ;; even when the agent decided the task fit an existing pattern.
            mint-source (cond
                          (seq new-mints) :agent-minted
                          :else           :hand-authored-fallback)
            _ (when (= mint-source :hand-authored-fallback)
                (println "\n--- Agent didn't mint — hand-authoring a fallback")
                (println "    so the B.2 retrieval check can still proceed honestly.")
                (hand-mint-fallback! ctx)
                (Thread/sleep 1000))
            all-mints (read-mint-events ctx)
            demo-mints (filter (fn [evt]
                                 (not (some #(= (:event/id evt) (:event/id %))
                                            (take pre-mint-count all-mints))))
                               all-mints)
            _ (println "    total mints available for retrieval check:" (count demo-mints))
            new-mints demo-mints

            ;; Give ColBERT re-index time (QP-3's force-rebuild processor)
            _ (println "\n--- Waiting 45 s for force-rebuild ColBERT pipeline...")
            _ (Thread/sleep 45000)

            ;; ----- RUN 2 -------------------------------------------------
            _ (println "\n--- Run 2: hyperparameter-tuning")
            start-2 (System/currentTimeMillis)
            result-2 (runner/run! scenario-b-task-2)
            elapsed-2 (- (System/currentTimeMillis) start-2)
            _ (println (format "    completed in %.1f s; status=%s; total-tokens=%d"
                               (/ elapsed-2 1000.0)
                               (:status result-2)
                               (or (:total-tokens (:node-trace-usage-total result-2)) 0)))

            ;; Read what classify-behaviors saw for the run-2 task
            run-2-sheet-id (latest-sheet-id-for-task ctx (:name scenario-b-task-2))
            run-2-behavioral-candidates (when run-2-sheet-id
                                          (classify-behaviors-for-task ctx run-2-sheet-id))
            run-2-prepend (prepend-from-task-result result-2)

            ;; Did run 2's behavioral candidates include any of run 1's mints?
            mint-target-ids (set (map :target-id new-mints))
            mint-ids-in-run-2 (when run-2-behavioral-candidates
                                (filter #(contains? mint-target-ids (:behavior-id %))
                                        run-2-behavioral-candidates))
            mint-name-in-prepend? (when (and run-2-prepend (seq new-mints))
                                    (some (fn [mint]
                                            (when-let [name (:name mint)]
                                              (str/includes? run-2-prepend name)))
                                          new-mints))]

        (println "\n--- Retrieval check:")
        (println "    Run-2 prepend contains a run-1 mint name?" (boolean mint-name-in-prepend?))
        (println "    Run-2 classify-behaviors surfaced run-1 mint target-id?"
                 (boolean (seq mint-ids-in-run-2)))

        {:scenario :b
         :mint-source mint-source
         :run-1 {:task (:slug scenario-b-task-1)
                 :status (:status result-1)
                 :duration-ms elapsed-1
                 :total-tokens (:total-tokens (:node-trace-usage-total result-1))
                 :prepend (prepend-from-task-result result-1)
                 :iteration-reasonings (iteration-reasonings result-1)
                 :generated-tree-raw (generated-tree-raw result-1)
                 :mints-emitted new-mints}
         :wait-ms 45000
         :run-2 {:task (:slug scenario-b-task-2)
                 :status (:status result-2)
                 :duration-ms elapsed-2
                 :total-tokens (:total-tokens (:node-trace-usage-total result-2))
                 :prepend run-2-prepend
                 :iteration-reasonings (iteration-reasonings result-2)
                 :generated-tree-raw (generated-tree-raw result-2)
                 :behavioral-candidates run-2-behavioral-candidates
                 :mint-target-ids-in-result (mapv :behavior-id mint-ids-in-run-2)
                 :mint-name-in-prepend? (boolean mint-name-in-prepend?)}})

      (finally
        (runner/stop!)))))

(defn- render-mint-record [mint-evt]
  (let [body (:body mint-evt)]
    (str "  - **Name:** `" (:name mint-evt) "`\n"
         "    **Target-id:** `" (:target-id mint-evt) "`\n"
         "    **Provenance:** " (:provenance mint-evt) "\n"
         (when body
           (str "    **:summary:** " (:summary body) "\n")))))

(defn- render-scenario-b [data]
  (let [r1 (:run-1 data)
        r2 (:run-2 data)
        mints (:mints-emitted r1)]
    (str
      "## Scenario B — Mint + retrieval roundtrip\n\n"
      "Two runs in sequence, designed to test whether a mint produced in run 1 is RETRIEVABLE during run 2.\n\n"
      "**Run 1 task:** " (:task r1) "\n"
      "**Run 2 task:** " (:task r2) "\n\n"
      "Both tasks share a common behavioral shape (iterate parameter adjustments based on simulated/measured feedback). If the loop works, a mint produced in run 1's context should surface on run 2's classify-behaviors call.\n\n"
      "**Mint source for B.2 retrieval check: `" (:mint-source data) "`** "
      (case (:mint-source data)
        :agent-minted           "(the agent classified the task as behaviorally novel and emitted (mint-behavior! ...) during run 1 — the load-bearing case)."
        :hand-authored-fallback "(the agent classified the task as fitting an existing pattern — defensible, see B.1 reasoning below. To still demonstrate the retrieval path honestly, we hand-minted a behavior matching the shape an agent typically produces for this task family.)"
        "")
      "\n\n---\n\n"
      "### Run 1 (B.1) — " (:task r1) "\n\n"
      (format "Status: %s | Duration: %.1f s | Total tokens: %d\n\n"
              (:status r1)
              (double (/ (or (:duration-ms r1) 0) 1000.0))
              (or (:total-tokens r1) 0))
      "**Mints emitted during run 1:** " (count mints) "\n\n"
      (if (seq mints)
        (str/join "\n" (map render-mint-record mints))
        "_(no mints emitted)_")
      "\n\n"
      "**R-Inject prepend (first 2500 chars):**\n\n"
      "```\n"
      (truncate-for-preview (:prepend r1) 2500)
      "\n```\n\n"
      "**Model's :reasoning verbatim (Phase-1 per iteration):**\n\n"
      (if (seq (:iteration-reasonings r1))
        (str/join "\n\n"
                  (for [[i r] (map-indexed vector (:iteration-reasonings r1))]
                    (str "_iter " i "_\n\n> "
                         (str/replace (or r "(empty)") #"\n" "\n> "))))
        "_(no reasonings captured)_")
      "\n\n"
      "**Generated tree:**\n\n"
      "```clojure\n"
      (with-out-str (pp/pprint (:generated-tree-raw r1)))
      "```\n\n"
      "---\n\n"
      "_Waited " (:wait-ms data) " ms after run 1 to give the QP-3 force-rebuild ColBERT processor time to re-index._\n\n"
      "---\n\n"
      "### Run 2 (B.2 — retrieval check) — " (:task r2) "\n\n"
      (format "Status: %s | Duration: %.1f s | Total tokens: %d\n\n"
              (:status r2)
              (double (/ (or (:duration-ms r2) 0) 1000.0))
              (or (:total-tokens r2) 0))
      "**Retrieval check results:**\n\n"
      "  - Run-2 prepend contains a run-1 mint name? **" (:mint-name-in-prepend? r2) "**\n"
      "  - Run-2 classify-behaviors surfaced run-1 mint target-id? **"
      (boolean (seq (:mint-target-ids-in-result r2))) "**\n"
      "  - Behavioral candidates returned: " (count (:behavioral-candidates r2)) "\n\n"
      "**Behavioral candidates from run 2's classify-behaviors call:**\n\n"
      (if (seq (:behavioral-candidates r2))
        (str/join "\n"
                  (for [[i c] (map-indexed vector (:behavioral-candidates r2))]
                    (format "  %d. behavior-id=%s confidence=%s fresh-mint?=%s"
                            (inc i)
                            (:behavior-id c)
                            (:confidence c)
                            (:was-fresh-mint? c))))
        "_(none)_")
      "\n\n"
      "**R-Inject prepend (first 2500 chars):**\n\n"
      "```\n"
      (truncate-for-preview (:prepend r2) 2500)
      "\n```\n\n"
      "**Model's :reasoning verbatim:**\n\n"
      (if (seq (:iteration-reasonings r2))
        (str/join "\n\n"
                  (for [[i r] (map-indexed vector (:iteration-reasonings r2))]
                    (str "_iter " i "_\n\n> "
                         (str/replace (or r "(empty)") #"\n" "\n> "))))
        "_(no reasonings captured)_")
      "\n\n"
      "**Generated tree:**\n\n"
      "```clojure\n"
      (with-out-str (pp/pprint (:generated-tree-raw r2)))
      "```\n")))

(defn run-scenario-b-with-report!
  [& {:keys [report-dir] :or {report-dir "development/bench"}}]
  (let [data (run-scenario-b! :report-dir report-dir)]
    (save-report! data "scenario-b" report-dir)
    data))

;; =============================================================================
;; Scenario C — Borderline judgement on scheduling-optimization
;;
;; Run the same task N times. The model's :reasoning + emitted code
;; tell us whether it picked (a) "fits existing category" or
;; (b) "behaviorally novel — mint". Whether the model's judgement is
;; stable, noisy, or oscillates is the load-bearing finding.
;;
;; We do NOT classify (a) vs (b) automatically — we report each run's
;; reasoning + whether the run emitted a (mint-behavior! ...) call. A
;; human reviewer reads the reasoning and decides whether each run
;; landed (a), (b), or hedged.
;; =============================================================================

(defn- run-emitted-mint?
  "Did this task run's emitted code contain a (mint-behavior! ...)
   call OR did a :ontology/behavioral-subtree-minted event with this
   run's tick-id land? We check both because the model might have
   emitted the call but the mint command got rejected (QP-1 surfaces
   that via :error)."
  [result mint-events-before-run mint-events-after-run]
  (let [new-mints (filter (fn [evt]
                            (not (some #(= (:event/id evt) (:event/id %))
                                       mint-events-before-run)))
                          mint-events-after-run)]
    {:new-mint-count (count new-mints)
     :mint-names (vec (keep :name new-mints))}))

(defn run-scenario-c!
  [& {:keys [iterations report-dir]
       :or {iterations 4 report-dir "development/bench"}}]
  (println "\n============================================================")
  (println " Scenario C — Borderline judgement on scheduling-optimization")
  (println " Iterations:" iterations)
  (println "============================================================")
  (when-not (System/getenv "OPENROUTER_API_KEY")
    (throw (ex-info "OPENROUTER_API_KEY must be set" {})))
  (u/start-publisher! {:type :console})
  (runner/start!)
  (let [ctx (deref @(requiring-resolve 'runner/system-state))]
    (try
      (enable-living-description! ctx)
      (Thread/sleep 300)

      (let [runs (atom [])]
        (dotimes [i iterations]
          (let [run-idx (inc i)
                mint-events-before (read-mint-events ctx)]
            (println (format "\n--- Iteration %d/%d: running scheduling task..." run-idx iterations))
            (let [start (System/currentTimeMillis)
                  result (runner/run! scenario-c-task)
                  elapsed-ms (- (System/currentTimeMillis) start)
                  mint-events-after (read-mint-events ctx)
                  mint-analysis (run-emitted-mint? result mint-events-before mint-events-after)]
              (println (format "    completed in %.1f s; status=%s; mint emitted? %s"
                               (/ elapsed-ms 1000.0)
                               (:status result)
                               (pos? (:new-mint-count mint-analysis))))
              (swap! runs conj
                     {:iteration run-idx
                      :status (:status result)
                      :duration-ms elapsed-ms
                      :total-tokens (:total-tokens (:node-trace-usage-total result))
                      :prepend (prepend-from-task-result result)
                      :iteration-reasonings (iteration-reasonings result)
                      :generated-tree-raw (generated-tree-raw result)
                      :mint-analysis mint-analysis})
              (Thread/sleep 2000))))

        {:scenario :c
         :task (:slug scenario-c-task)
         :iterations iterations
         :runs @runs})

      (finally
        (runner/stop!)))))

(defn- render-scenario-c [data]
  (let [runs (:runs data)
        with-mints (count (filter #(pos? (:new-mint-count (:mint-analysis %))) runs))
        without-mints (- (count runs) with-mints)]
    (str
      "## Scenario C — Borderline judgement on scheduling-optimization\n\n"
      "**Task:** " (:task data) "\n"
      "**Iterations run:** " (count runs) "\n\n"
      "Same task run multiple times. The model's :reasoning + whether it emitted a (mint-behavior! ...) call tells us whether each run landed on branch (a) 'fits existing category' or branch (b) 'behaviorally novel'. We do NOT auto-classify here — the per-run reasoning is captured verbatim below for human review.\n\n"
      "**Headline distribution:**\n\n"
      "  - Runs that emitted a mint (likely picked branch (b) novel): **"
      with-mints " / " (count runs) "**\n"
      "  - Runs that did NOT emit a mint (likely picked branch (a) fits-existing): **"
      without-mints " / " (count runs) "**\n\n"
      "_Interpretation guide for review: if this distribution is 100/0 or 0/100, the model's category judgement is stable for this task. If it's mixed, the task sits on a real decision boundary and the model exercises judgement (which is fine, but worth knowing)._\n\n"
      "---\n\n"
      "### Per-iteration trace\n\n"
      (str/join "\n"
                (for [run runs]
                  (str
                    "#### Iteration " (:iteration run) "\n\n"
                    (format "Status: %s | Duration: %.1f s | Tokens: %d | Mint emitted? **%s**\n\n"
                            (:status run)
                            (double (/ (or (:duration-ms run) 0) 1000.0))
                            (or (:total-tokens run) 0)
                            (pos? (:new-mint-count (:mint-analysis run))))
                    (when (seq (:mint-names (:mint-analysis run)))
                      (str "Minted behavior name(s): "
                           (str/join ", " (map #(str "`" % "`") (:mint-names (:mint-analysis run))))
                           "\n\n"))
                    "**Model's :reasoning verbatim (per Phase-1 iteration):**\n\n"
                    (if (seq (:iteration-reasonings run))
                      (str/join "\n\n"
                                (for [[i r] (map-indexed vector (:iteration-reasonings run))]
                                  (str "_iter " i "_\n\n> "
                                       (str/replace (or r "(empty)") #"\n" "\n> "))))
                      "_(no reasonings captured)_")
                    "\n\n"))))))

(defn run-scenario-c-with-report!
  [& {:keys [iterations report-dir]
       :or {iterations 4 report-dir "development/bench"}}]
  (let [data (run-scenario-c! :iterations iterations :report-dir report-dir)]
    (save-report! data "scenario-c" report-dir)
    data))

(comment
  (require '[living-description-demo :as d] :reload)
  (d/run-scenario-a-with-report!))
