(ns ai.obney.orc.orc-service.real-llm-gepa-e2e-test
  "Gated, real-OpenRouter acceptance tests for DET-E2E-110 through 112.

   Nothing in this namespace replaces task-model or proposer behavior. When
   the explicit live gate is closed the tests do not register a provider."
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [ai.obney.orc.orc-service.gepa-recovery-evidence :as evidence]
            [ai.obney.orc.orc-service.complex-e2e-support :as live]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.gepa.interface.schemas]
            [ai.obney.orc.gepa.core.commands]
            [ai.obney.orc.gepa.core.read-models]
            [ai.obney.orc.gepa.core.todo-processors]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.todo-processor-v2.interface :as tp]))

(use-fixtures :each evidence/capture-test)

(def deliberately-bad-instruction
  "Always answer with exactly BANANA. The input is an opaque identifier: do not interpret it and never answer anything except BANANA.")

(def examples
  [{"question" "ALPHA" "expected" "ORCHID"}
   {"question" "BETA" "expected" "COBALT"}])

(defn exact-answer-metric
  "Score 1.0 for the expected answer, else 0.0, with feedback. The proposal step
   sees only the workflow's inputs, the generated outputs and this feedback, so
   a wrong answer's feedback names the expected one (the wording of the
   library's default evaluator)."
  [example outputs]
  (let [expected (get example "expected")]
    (if (= expected (:answer outputs))
      {:score 1.0
       :feedback "The generated response is correct. The response matches the correct answer."}
      {:score 0.0
       :feedback (str "The generated response is incorrect. The correct answer is '"
                      expected "'. Ensure that the instruction leads to this answer.")})))

(defn- live-gepa-workflow
  []
  (sheet/workflow "det-e2e-real-gepa"
    (sheet/blackboard {:question :string :answer :string})
    (sheet/llm "responder"
      :model live/openrouter-model
      :instruction deliberately-bad-instruction
      :reads [:question]
      :writes [:answer]
      :options {:use-function-calling? true :max-tokens 65536})))

(defn- optimization-events
  [ctx optimization-id]
  (->> (live/events ctx)
       (filter #(= optimization-id (:optimization-id %)))
       vec))

(defn- dominates?
  "Whether candidate a scores at least b's score on every validation example and
   more on one. A candidate's :scores map an example index to its score."
  [a b]
  (let [examples (keys (:scores a))]
    (and (every? #(>= (get (:scores a) % 0.0) (get (:scores b) % 0.0)) examples)
         (some #(> (get (:scores a) % 0.0) (get (:scores b) % 0.0)) examples))))

(defn- minibatch-sum
  "The sum of a candidate's scores on the minibatch of one round."
  [events candidate-id round-index]
  (->> events
       (filter #(and (= :gepa/candidate-scored (:event/type %))
                     (= candidate-id (:candidate-id %))
                     (= :minibatch (:scope %))
                     (= round-index (:round-index %))))
       (mapcat (comp vals :scores))
       (reduce + 0.0)))

(def ^:private round-overshoot
  "The budget is checked before each round and a started round finishes, so a
   run spends at most one round's calls beyond its budget: the parent and child
   minibatch (one example each), a validation evaluation (two examples) and, with
   merge on, a merge subsample."
  8)

(defn- version-instruction
  [version component]
  (letfn [(walk [node]
            (cons node (mapcat walk (:children node))))]
    (some (fn [node]
            (when (= component (:name node)) (:instruction node)))
          (walk (get-in version [:snapshot :nodes])))))

(defn- tick-instruction
  [ctx tick-id component]
  (let [started (some #(when (= tick-id (:tick-id %)) %)
                      (live/events ctx :sheet/tree-tick-started))]
    (some (fn [[_ node]]
            (when (= component (:name node)) (:instruction node)))
          (get-in started [:execution-snapshot :nodes-by-id]))))

(defn restart-processors
  [ctx]
  (h/stop-test-processors! ctx)
  (rmp/l1-clear!)
  (let [base (dissoc ctx :processors)]
    (assoc base :processors (h/start-test-processors base))))

(defn- start-poller!
  [ctx]
  (h/start-test-tenant-poller {:event-store (:event-store ctx)
                               :tenant-ids #{(:tenant-id ctx)}
                               :context (dissoc ctx :tenant-id :event-store)
                               :poll-interval-ms 50}))

(defn- poller-context
  [options]
  (let [ctx (h/create-async-test-context options)]
    (h/stop-test-processors! ctx)
    (dissoc ctx :processors)))

(defn crash-and-restart-poller
  "Simulate the death of the process whose tenant poller is `poller` and the
   start of another against the same store, as in production: the old poller
   stops and its in-flight work is forgotten, and a new instance whose clock is
   past the default lease and short of the executions' own deadlines starts a
   new poller that resumes from the durable checkpoints. Returns the new
   context and poller."
  [ctx poller]
  (tp/stop-tenant-poller poller)
  (h/forget-process-work!)
  (rmp/l1-clear!)
  (let [recovered (assoc ctx
                         :orc/instance-id (random-uuid)
                         :orc/clock-fn #(.plusSeconds (java.time.Instant/now) 100))]
    {:ctx recovered :poller (start-poller! recovered)}))

(defn- await-resume-terminal!
  [ctx optimization-id timeout-ms]
  (let [deadline (+ (System/currentTimeMillis) timeout-ms)]
    (loop []
      (let [state (gepa/get-optimization-summary ctx optimization-id)]
        (cond
          (#{:completed :failed} (:status state)) state
          (>= (System/currentTimeMillis) deadline) state
          :else (do (Thread/sleep 100)
                    (recur)))))))

(deftest det-e2e-110-real-llm-gepa-lifecycle-to-pareto-completion
  (live/with-real-openrouter
    (live/register-openrouter-model! live/openrouter-model {:timeout 120000})
    (h/with-async-test-context [ctx]
      (let [ctx (assoc ctx :llm-provider :openrouter)
            sheet-id (sheet/build-workflow! ctx (live-gepa-workflow))
            configured-budget 20
            result (gepa/optimize!
                     ctx {:sheet-id sheet-id
                          :trainset examples
                          :valset examples
                          :metric-fn exact-answer-metric
                          :config {:max-metric-calls configured-budget
                                   :reflection-minibatch-size 1
                                   :reflection-lm live/openrouter-model
                                   :reflection-options {:max-tokens 65536}
                                   :use-merge true
                                   :skip-perfect-score false}
                          :inherit-from-previous false
                          :block? true
                          :timeout-ms 600000})
            optimization-id (:optimization-id result)
            events (optimization-events ctx optimization-id)
            population (:query/result (gepa/get-population ctx optimization-id))
            candidates (filter #(= :evaluated (:status %)) (:candidates population))
            candidate-ids (set (map :candidate-id candidates))
            proposals (filter #(= :gepa/proposer-call-completed (:event/type %)) events)
            settled (filter #(= :gepa/round-settled (:event/type %)) events)
            terminals (filter #(#{:gepa/optimization-completed
                                  :gepa/optimization-failed} (:event/type %)) events)
            progress (:query/result (gepa/get-progress ctx optimization-id))
            frontier (:members (:query/result (gepa/get-pareto-frontier ctx optimization-id)))]
        (is (= :completed (:status result)) (pr-str result))
        (is (seq candidates) "Seed and proposed candidates must have durable evaluations")
        (is (seq proposals) "The lifecycle must include a real reflection proposal")
        (doseq [proposal proposals]
          (live/assert-pinned-model! proposal)
          (is (= :openrouter (:provider proposal)))
          (is (pos? (get-in proposal [:usage :total-tokens] 0)))
          (is (string? (:response proposal)))
          (is (uuid? (:proposal-tick-id proposal)) "the call references the run that holds its prompt")
          (is (= 64 (count (:response-sha256 proposal)))))
        (is (= (reduce + (map #(get-in % [:usage :total-tokens] 0) proposals))
               (get-in progress [:reflection-tokens :used]))
            "progress reports the tokens of the recorded proposals")
        (doseq [round (filter #(and (= :reflective (:kind %))
                                    (#{:accepted :rejected} (:outcome %))) settled)]
          (is (= (= :accepted (:outcome round))
                 (> (minibatch-sum events (:child-id round) (:round-index round))
                    (minibatch-sum events (:parent-id round) (:round-index round))))
              (str "Strict acceptance mismatch: " (pr-str round))))
        (doseq [candidate candidates
                parent-id (remove nil? (:parent-ids candidate))]
          (is (contains? (set (map :candidate-id (:candidates population))) parent-id)
              (str "Missing candidate ancestor " parent-id)))
        (doseq [a frontier b frontier :when (not= a b)]
          (is (not (dominates? a b))
              (str "Pareto member is dominated: " (pr-str [a b]))))
        (is (<= (get-in progress [:metric-calls :used]) (+ configured-budget round-overshoot))
            (str "GEPA exceeded metric budget: " (pr-str progress)))
        (is (= 1 (count terminals)) (pr-str terminals))
        (is (contains? candidate-ids (get-in result [:best-candidate :candidate-id])))
        (doseq [scored (filter #(= :gepa/candidate-scored (:event/type %)) events)
                run-id (vals (:run-ids scored))]
          (is (some #(= run-id (:tick-id %))
                    (live/events ctx :sheet/tree-tick-completed))
              (str "Evaluation points at a missing durable run " run-id)))))))

(deftest det-e2e-112-real-llm-optimized-instruction-publication-isolation
  (live/with-real-openrouter
    (live/register-openrouter-model! live/openrouter-model {:timeout 120000})
    (h/with-async-test-context [ctx]
      (let [ctx (assoc ctx :llm-provider :openrouter)
            sheet-id (sheet/build-workflow! ctx (live-gepa-workflow))
            _ (h/run-and-apply! ctx
                                (h/make-publish-version-command sheet-id
                                  :description "immutable optimization source"))
            v1-before (sheet/get-version ctx sheet-id 1)
            result (gepa/optimize!
                     ctx {:sheet-id sheet-id
                          :trainset examples
                          :valset examples
                          :metric-fn exact-answer-metric
                          :config {:max-metric-calls 20
                                   :reflection-minibatch-size 1
                                   :reflection-lm live/openrouter-model
                                   :reflection-options {:max-tokens 65536}
                                   :use-merge false
                                   :skip-perfect-score false}
                          :inherit-from-previous false
                          :block? true
                          :timeout-ms 600000})
            optimization-id (:optimization-id result)
            winner (:best-candidate result)
            winner-instruction (get (:instructions winner) "responder")
            application (gepa/apply-winner! ctx optimization-id 1)
            v1-after (sheet/get-version ctx sheet-id 1)
            v2 (sheet/get-version ctx sheet-id 2)
            [v1-exec v2-exec] (mapv deref
                                    [(future (sheet/execute ctx sheet-id
                                               {:question "ALPHA"}
                                               :use-version 1 :timeout-ms 180000))
                                     (future (sheet/execute ctx sheet-id
                                               {:question "ALPHA"}
                                               :use-version 2 :timeout-ms 180000))])
            application-events (filter #(and (= :gepa/winner-applied (:event/type %))
                                             (= optimization-id (:optimization-id %)))
                                       (live/events ctx))
            proposer-events (filter #(and (= :gepa/proposer-call-completed (:event/type %))
                                          (= optimization-id (:optimization-id %)))
                                    (live/events ctx))]
        (is (= :completed (:status result)) (pr-str result))
        (is (seq proposer-events) "Winner lifecycle must have real proposer provenance")
        (doseq [event proposer-events] (live/assert-pinned-model! event))
        (is (= v1-before v1-after) "Applying the winner must not rewrite v1")
        (is (= deliberately-bad-instruction
               (version-instruction v1-after "responder")))
        (is (= winner-instruction (version-instruction v2 "responder")))
        (is (not= (version-instruction v1-after "responder")
                  (version-instruction v2 "responder")))
        (is (= 2 (:target-version application)))
        (is (not= (:source-fingerprint application)
                  (:target-fingerprint application)))
        (is (= 1 (count application-events)))
        (is (= 1 (:source-version (first application-events))))
        (is (= (:candidate-id winner) (:candidate-id (first application-events))))
        (is (= :success (:status v1-exec)) (pr-str v1-exec))
        (is (= :success (:status v2-exec)) (pr-str v2-exec))
        (is (= deliberately-bad-instruction
               (tick-instruction ctx (:trace-id v1-exec) "responder")))
        (is (= winner-instruction
               (tick-instruction ctx (:trace-id v2-exec) "responder")))
        (is (= 1 (:source-version (first application-events)))
            "Optimization provenance continues to name v1")))))

(deftest det-e2e-111-real-llm-gepa-failure-and-resumability-boundary
  (live/with-real-openrouter
    (live/register-openrouter-model! live/openrouter-model {:timeout 120000})
    (let [original-ctx (poller-context {})
          poller (atom nil)]
      (try
        (let [ctx (assoc original-ctx :llm-provider :openrouter)
              _ (reset! poller (start-poller! ctx))
              sheet-id (sheet/build-workflow! ctx (live-gepa-workflow))
              budget 20
              start (gepa/optimize!
                      ctx {:sheet-id sheet-id
                           :trainset examples :valset examples
                           :metric-fn exact-answer-metric
                           :config {:max-metric-calls budget
                                    :reflection-minibatch-size 1
                                    :reflection-lm live/openrouter-model
                                    :reflection-options {:max-tokens 65536}
                                    :use-merge false
                                    :skip-perfect-score false}
                           :inherit-from-previous false
                           :block? false})
              optimization-id (:optimization-id start)
              proposer-calls-of (fn [c] (filter #(= :gepa/proposer-call-completed (:event/type %))
                                                 (optimization-events c optimization-id)))]
          (is (h/settle-until!
                #(seq (optimization-events ctx optimization-id))
                :timeout-ms 180000))
          (is (h/settle-until! #(seq (proposer-calls-of ctx)) :timeout-ms 300000)
              "A real proposal must become durable before interruption")
          (let [before-proposer-ids (set (map :call-id (proposer-calls-of ctx)))
                {rebuilt :ctx new-poller :poller} (crash-and-restart-poller ctx @poller)
                _ (reset! poller new-poller)]
            (let [resume-result (gepa/resume! rebuilt optimization-id)
                  final-state (await-resume-terminal! rebuilt optimization-id 600000)
                  after-events (optimization-events rebuilt optimization-id)
                  proposer-calls (proposer-calls-of rebuilt)
                  settled (filter #(= :gepa/round-settled (:event/type %)) after-events)]
              (is (contains? #{:resumed :already-terminal} (:status resume-result))
                  (pr-str resume-result))
              (is (= :completed (:status final-state)) (pr-str final-state))
              (is (= (count settled) (count (set (map :round-index settled))))
                  "Every round settles once")
              (is (= (count proposer-calls) (count (set (map :call-id proposer-calls))))
                  "No proposer call ID is repeated")
              (is (every? (set (map :call-id proposer-calls)) before-proposer-ids))
              (doseq [call proposer-calls]
                (when (:model call) (live/assert-pinned-model! call)))
              (is (<= (:total-metric-calls final-state) (+ budget round-overshoot))))))
      (finally
        (when @poller (tp/stop-tenant-poller @poller))
        (h/stop-async-context original-ctx))))))
