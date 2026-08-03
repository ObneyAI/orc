(ns ai.obney.orc.orc-service.w6-throwable-guard-test
  "W6 — Throwable guard on fire-and-forget node-executor futures.

   Root cause (convicted live in the run-10 OOM; see
   docs/build-timeline/issues/survey-hang-root-cause.md 'A second, rarer stall
   mode'): a node-executor processor runs its work in a fire-and-forget future
   whose try/catch catches only `Exception`. An `Error` — `OutOfMemoryError`,
   `StackOverflowError`, a bare `Error` — is NOT an `Exception`, so it ESCAPES
   the catch: the future dies SILENTLY, no `:sheet/fail-node-execution` event is
   emitted, the tick's completion event never fires, and the sync waiter blocks
   for its whole budget. The run read as a HANG.

   W6 makes every fire-and-forget node-executor future convert ANY `Throwable`
   into an honest `:sheet/fail-node-execution`, whose error NAMES the throwable
   class so an OOM node-failure SAYS it was an OOM (not a bare nil). A worker
   death becomes a LOUD failed node, never a silent hang.

   Harness: real Grain (in-memory event store, schema-validated commands ->
   events -> projections), the real execute-* processors + the real runtime
   completion registry (register-completion! + deref p) — the SAME plumbing the
   incident's hang lived in. Assertions read the completion event / delivered
   tick result BACK from grain, never a bare return value.

   Fault injection: the leaf path throws a real `Error` from a `:code` leaf fn
   (the actual convicted path — the Error re-throws out of execute-code's
   Throwable catch, unchanged, and lands in the leaf future). The
   repl-researcher / llm-condition / delegate paths redef the single public
   executor / streaming seam each future calls, to throw an `Error`.

   RED (before the fix): the fault-injected Error escapes the future's
   `catch Exception` (or the leaf future's `:else (throw t)`), the node never
   completes, and (deref p short-budget) falls back to ::timeout -> the delivered
   result is :timeout (the HANG witness). GREEN: the node completes :failure with
   a diagnosable error naming the throwable, and the deref returns promptly."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.core.runtime :as runtime]
            [ai.obney.orc.orc-service.core.executor :as executor]
            [ai.obney.orc.orc-service.core.streaming :as streaming]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]))

;; =============================================================================
;; Test instruments — :code leaf fns (referenced by FQN string so execute-code's
;; resolve-fn path exercises the REAL leaf execution).
;; =============================================================================

(defn oom-error-leaf-fn
  "A :code leaf that throws an ERROR (not an Exception) — stands in for the OOM
   that escaped the future in the run-10 incident. An Error is NOT an Exception,
   so it re-throws out of execute-code (unchanged) and lands in the leaf future."
  [_ctx]
  (throw (Error. "simulated OOM in leaf worker")))

(defn ordinary-exception-leaf-fn
  "A :code leaf that throws an ordinary Exception (backward-compat: -> :failure,
   exactly as before W6)."
  [_ctx]
  (throw (ex-info "ordinary leaf exception" {:some :data})))

(defn success-leaf-fn
  "A :code leaf that succeeds (no-regression witness)."
  [_ctx]
  {:x "ok"})

(def ^:private base "ai.obney.orc.orc-service.w6-throwable-guard-test/")

;; =============================================================================
;; Sheet builders + dispatch plumbing (mirror the async / ws2a harness)
;; =============================================================================

(defn- setup-code-leaf-sheet!
  "Build (sequence (code <fn-sym>)). Returns {:sheet-id :seq-id :leaf-id}."
  [ctx fn-sym]
  (let [sheet-result (h/run-and-apply! ctx (h/make-create-sheet-command :name "W6 Leaf Sheet"))
        sheet-id (-> sheet-result :command-result/events first :sheet-id)]
    (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :x :string))
    (let [seq-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :sequence))
          seq-id (-> seq-result :command-result/events first :node-id)
          leaf-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :leaf :parent-id seq-id))
          leaf-id (-> leaf-result :command-result/events first :node-id)]
      (h/run-and-apply! ctx (h/make-set-node-executor-command sheet-id leaf-id :code :fn fn-sym))
      (h/run-and-apply! ctx (h/make-set-node-io-command sheet-id leaf-id [] [:x]))
      {:sheet-id sheet-id :seq-id seq-id :leaf-id leaf-id})))

(defn- setup-repl-researcher-sheet!
  "Build (sequence (repl-researcher)). Returns {:sheet-id :node-id}."
  [ctx]
  (let [sheet-result (h/run-and-apply! ctx (h/make-create-sheet-command :name "W6 RLM Sheet"))
        sheet-id (-> sheet-result :command-result/events first :sheet-id)]
    (doseq [k [:question :answer]]
      (h/run-and-apply! ctx (h/make-declare-key-command sheet-id k :string)))
    (let [seq-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :sequence))
          seq-id (-> seq-result :command-result/events first :node-id)
          node-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :repl-researcher :parent-id seq-id))
          node-id (-> node-result :command-result/events first :node-id)]
      (h/run-and-apply! ctx (h/make-set-repl-researcher-config-command
                              sheet-id node-id "Do the task." [:question] [:answer] []
                              :max-iterations 2))
      {:sheet-id sheet-id :node-id node-id})))

(defn- setup-llm-condition-sheet!
  "Build (sequence (llm-condition)). Returns {:sheet-id :node-id}."
  [ctx]
  (let [sheet-result (h/run-and-apply! ctx (h/make-create-sheet-command :name "W6 LLM-Cond Sheet"))
        sheet-id (-> sheet-result :command-result/events first :sheet-id)]
    (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :q :string))
    (let [seq-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :sequence))
          seq-id (-> seq-result :command-result/events first :node-id)
          node-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :llm-condition :parent-id seq-id))
          node-id (-> node-result :command-result/events first :node-id)]
      (h/run-and-apply! ctx (h/make-set-llm-condition-config-command
                              sheet-id node-id "Is the sky blue?" [:q]))
      {:sheet-id sheet-id :node-id node-id})))

(defn- setup-delegate-sheet!
  "Build (sequence (delegate -> bogus target)). Returns {:sheet-id :node-id}.
   The delegate future calls streaming/link-child! BEFORE it touches the target,
   so the bogus target-sheet-id is never dereferenced when link-child! is the
   fault-injection seam."
  [ctx]
  (let [sheet-result (h/run-and-apply! ctx (h/make-create-sheet-command :name "W6 Delegate Sheet"))
        sheet-id (-> sheet-result :command-result/events first :sheet-id)]
    (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :x :string))
    (let [seq-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :sequence))
          seq-id (-> seq-result :command-result/events first :node-id)
          node-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :delegate :parent-id seq-id))
          node-id (-> node-result :command-result/events first :node-id)]
      (h/run-and-apply! ctx (h/make-set-delegate-config-command
                              sheet-id node-id (random-uuid)
                              :reads [] :writes [:x] :timeout-ms 5000))
      {:sheet-id sheet-id :node-id node-id})))

(defn- dispatch-tick!
  "Dispatch a :sheet/tick-tree command; return {:tick-id :promise}. Mirrors the
   RLM tree executor's register-completion! + deref plumbing."
  [ctx sheet-id inputs timeout-ms]
  (let [tick-id (random-uuid)
        p (runtime/register-completion! tick-id)]
    (cp/process-command
      (assoc ctx :command
             {:command/id (random-uuid)
              :command/timestamp (time/now)
              :command/name :sheet/tick-tree
              :sheet-id sheet-id
              :tick-id tick-id
              :inputs inputs
              :options {:timeout-ms timeout-ms}}))
    {:tick-id tick-id :promise p}))

(defn- events-of [ctx event-type]
  (->> (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types #{event-type}})
       (into [])))

(defn- completions-for [ctx node-id]
  (->> (events-of ctx :sheet/node-execution-completed)
       (filter #(= node-id (:node-id %)))))

;; A generic reusable assertion body: an Error in a fire-and-forget node-executor
;; future ⇒ the tick is honestly FAILED (not a silent hang), and the node's
;; completion event carries a diagnosable error naming the throwable.
(defn- assert-error-becomes-loud-failure
  [ctx node-id promise budget-ms marker]
  (let [result (deref promise (+ budget-ms 3000) ::timeout)]
    (is (not= ::timeout result)
        "the completion promise was delivered — the tick did NOT hang on the Error")
    (is (= :failure (:status result))
        (str "the tick is honestly FAILED (not left hanging); got " (:status result)))
    (let [completions (completions-for ctx node-id)]
      (is (= 1 (count completions))
          "the node emitted exactly one completion event (the future did NOT die silently)")
      (is (= :failure (:status (first completions)))
          "the node completion event carries :status :failure")
      (let [err (str (:error (first completions)))]
        (is (re-find (re-pattern marker) err)
            (str "the failure message names the throwable's message; got: " err))
        (is (re-find #"Error" err)
            (str "the failure message names the throwable CLASS so an OOM/Error node-failure "
                 "is diagnosable (not a bare nil); got: " err))))))

;; =============================================================================
;; Cycle 1 — LEAF (the incident path, end-to-end, a REAL :code leaf Error)
;; RED on unpatched code: the leaf future's WS-2a catch hits `:else (throw t)`
;; for a non-blocking Error -> the future dies, the leaf never completes, the
;; deref falls back to ::timeout (the silent-hang witness).
;; =============================================================================

(deftest cycle1-leaf-error-becomes-loud-failure-not-hang
  (testing "a :code leaf worker that throws an Error ⇒ the tick completes :failure with a diagnosable error naming the throwable (NOT a silent hang)"
    (h/with-async-test-context [ctx]
      (let [{:keys [sheet-id leaf-id]} (setup-code-leaf-sheet! ctx (str base "oom-error-leaf-fn"))
            budget-ms 4000
            {:keys [promise]} (dispatch-tick! ctx sheet-id {} budget-ms)]
        (assert-error-becomes-loud-failure ctx leaf-id promise budget-ms "simulated OOM in leaf worker")))))

;; =============================================================================
;; Cycle 2 — the sibling node-executor futures (repl-researcher / llm-condition /
;; delegate). Each future currently `catch Exception` only; an Error escapes ->
;; silent hang. RED = ::timeout; GREEN = loud fail-node-execution. Fault is
;; injected at the single public seam each future calls.
;; =============================================================================

(deftest cycle2-repl-researcher-error-becomes-loud-failure-not-hang
  (testing "an Error in the repl-researcher worker future ⇒ loud fail-node-execution, not silence"
    (h/with-async-test-context [ctx]
      (with-redefs [executor/execute-repl-researcher
                    (fn [& _] (throw (Error. "simulated OOM in repl-researcher worker")))]
        (let [{:keys [sheet-id node-id]} (setup-repl-researcher-sheet! ctx)
              budget-ms 4000
              {:keys [promise]} (dispatch-tick! ctx sheet-id {:question "go"} budget-ms)]
          (assert-error-becomes-loud-failure ctx node-id promise budget-ms
                                             "simulated OOM in repl-researcher worker"))))))

(deftest cycle2-llm-condition-error-becomes-loud-failure-not-hang
  (testing "an Error in the llm-condition worker future ⇒ loud fail-node-execution, not silence"
    (h/with-async-test-context [ctx]
      (with-redefs [executor/execute-llm-condition
                    (fn [& _] (throw (Error. "simulated OOM in llm-condition worker")))]
        (let [{:keys [sheet-id node-id]} (setup-llm-condition-sheet! ctx)
              budget-ms 4000
              {:keys [promise]} (dispatch-tick! ctx sheet-id {:q "?"} budget-ms)]
          (assert-error-becomes-loud-failure ctx node-id promise budget-ms
                                             "simulated OOM in llm-condition worker"))))))

(deftest cycle2-delegate-error-becomes-loud-failure-not-hang
  (testing "an Error in the delegate worker future ⇒ loud fail-node-execution, not silence"
    (h/with-async-test-context [ctx]
      (with-redefs [streaming/link-child!
                    (fn [& _] (throw (Error. "simulated OOM in delegate worker")))]
        (let [{:keys [sheet-id node-id]} (setup-delegate-sheet! ctx)
              budget-ms 4000
              {:keys [promise]} (dispatch-tick! ctx sheet-id {} budget-ms)]
          (assert-error-becomes-loud-failure ctx node-id promise budget-ms
                                             "simulated OOM in delegate worker"))))))

;; =============================================================================
;; Cycle 3 — NO REGRESSION. An ordinary Exception still becomes :failure exactly
;; as before (message preserved verbatim, class NOT prepended); a successful node
;; still completes :success.
;; =============================================================================

(deftest cycle3-ordinary-exception-still-fails-unchanged
  (testing "an ordinary Exception in a :code leaf still completes :failure with its bare message (backward-compat, no class prefix)"
    (h/with-async-test-context [ctx]
      (let [{:keys [sheet-id leaf-id]} (setup-code-leaf-sheet! ctx (str base "ordinary-exception-leaf-fn"))
            budget-ms 4000
            {:keys [promise]} (dispatch-tick! ctx sheet-id {} budget-ms)
            result (deref promise (+ budget-ms 3000) ::timeout)]
        (is (not= ::timeout result) "the Exception path completes the node (no hang)")
        (is (= :failure (:status result)) "an ordinary Exception -> :failure")
        (let [completion (first (completions-for ctx leaf-id))]
          (is (= :failure (:status completion)) "the leaf completion is :failure")
          (is (= "ordinary leaf exception" (:error completion))
              "the Exception message is preserved VERBATIM (no throwable-class prefix)"))))))

(deftest cycle3-success-still-succeeds
  (testing "a successful :code leaf still completes :success (the Throwable guard does not disturb the happy path)"
    (h/with-async-test-context [ctx]
      (let [{:keys [sheet-id leaf-id]} (setup-code-leaf-sheet! ctx (str base "success-leaf-fn"))
            budget-ms 4000
            {:keys [promise]} (dispatch-tick! ctx sheet-id {} budget-ms)
            result (deref promise (+ budget-ms 3000) ::timeout)]
        (is (= :success (:status result)) "the happy path still completes :success")
        (is (= :success (:status (first (completions-for ctx leaf-id))))
            "the leaf completion is :success")))))
