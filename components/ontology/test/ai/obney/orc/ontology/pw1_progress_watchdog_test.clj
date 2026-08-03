(ns ai.obney.orc.ontology.pw1-progress-watchdog-test
  "PW-1 — the progress watchdog for the delegate seam. The ratified principle
   (CONTEXT.md 'Progress watchdog'): abort only when PROGRESS STOPS, never
   because a clock ran out while progress continued. The progress signal is
   the live execution stream (subscribe-execution envelopes for the delegate
   tick + its linked children); the abort is the EXISTING honest cancel +
   `:timeout` path — only the TRIGGER changes.

   These tests exercise `execute-with-progress-watchdog` through its
   injected-capability seams (the stream, execute, cancel are capabilities —
   real impls in production, fakes here with small ms values), plus one
   real-seam integration test through `delegate-subbehavior!` against the
   real in-memory Grain + streaming hub."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [clojure.core.async :as async]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as dsl]
            [ai.obney.orc.orc-service.core.streaming :as streaming]
            [ai.obney.orc.ontology.core.central-evolver :as ce]))

;; =============================================================================
;; Fake-capability harness (small ms values; no LLM, no sleep-heavy paths)
;; =============================================================================

(defn- fake-sub
  "A fake subscription: the test owns events-ch; close! counts calls."
  [events-ch closes]
  {:events-ch events-ch
   :close! (fn [] (swap! closes inc))})

;; =============================================================================
;; Cycle 1 — slow-but-advancing FINISHES (no cancel), even past the point an
;; old-style wall-clock ceiling of the stall window's magnitude would have fired
;; =============================================================================

(deftest slow-but-advancing-finishes-without-cancel-test
  (testing "a delegate emitting an envelope every stall-window/3 completes long
            after the stall window (the old-style ceiling analog) and returns
            :success — the watchdog never cancels while progress continues"
    (let [events-ch (async/chan 16)
          closes (atom 0)
          cancels (atom 0)
          result-p (promise)
          ;; the fake execution: an envelope every 100ms, completion at ~900ms —
          ;; three full stall windows (300ms) after start.
          feeder (future
                   (dotimes [_ 8]
                     (Thread/sleep 100)
                     (async/>!! events-ch {:orc.stream/type :node-started}))
                   (Thread/sleep 100)
                   (deliver result-p {:status :success :outputs {"k" 1}}))
          r (ce/execute-with-progress-watchdog
             {:stall-ms 300
              :subscribe! (fn [] (fake-sub events-ch closes))
              :execute! (fn [] (deref result-p 2000 {:status :timeout
                                                     :error "outer ceiling"}))
              :cancel! (fn [] (swap! cancels inc))})]
      @feeder
      (is (= :success (:status r))
          "slow-but-advancing completes — no abort while envelopes keep flowing")
      (is (= {"k" 1} (:outputs r))
          "the execute result passes through unchanged")
      (is (zero? @cancels) "cancel! is NEVER invoked while progress continues")
      (is (= 1 @closes) "the subscription is closed exactly once (success path)"))))

;; =============================================================================
;; Cycle 2 — a genuine stall cancels at ~the stall window (NOT the outer
;; ceiling) and returns the SAME shape today's outer timeout produces
;; =============================================================================

(deftest genuine-stall-cancels-at-stall-window-test
  (testing "first envelope(s) then silence -> cancel! at ~stall-window, an
            honest {:status :timeout} whose error NAMES the stall, and the
            same keys downstream consumers read off today's timeout"
    (let [events-ch (async/chan 16)
          closes (atom 0)
          cancels (atom 0)
          cancelled-p (promise) ;; the deliver-cancellation analog
          start (System/currentTimeMillis)
          r (ce/execute-with-progress-watchdog
             {:stall-ms 300
              :subscribe! (fn [] (fake-sub events-ch closes))
              :execute! (fn []
                          ;; initial activity, then a genuine stall: block
                          ;; until cancel unblocks us (deliver-cancellation),
                          ;; outer ceiling 10s (must NOT be what fires).
                          (async/>!! events-ch {:orc.stream/type :node-started})
                          (if (deref cancelled-p 10000 nil)
                            {:status :failure :cancelled? true}
                            {:status :timeout :error "outer ceiling"}))
              :cancel! (fn []
                         (swap! cancels inc)
                         (deliver cancelled-p true))})
          elapsed (- (System/currentTimeMillis) start)]
      (is (= 1 @cancels) "cancel! invoked exactly once on the stall")
      (is (= :timeout (:status r))
          "the stall returns :status :timeout — the SAME status mapping
           downstream (:failed-at-survey / source-report / manifest-retry)
           already reads off today's ceiling timeout")
      (is (str/includes? (:error r) "stalled")
          "the error NAMES the stall (diagnosable in the source report)")
      (is (str/includes? (:error r) "cancelled")
          "the error records that the honest cancel ran")
      (is (contains? r :duration-ms)
          "same shape as runtime/execute's timeout return (:duration-ms present)")
      (is (>= elapsed 280) "the abort waits out the full stall window")
      (is (< elapsed 5000)
          "the abort fires at ~the stall window, far below the 10s outer ceiling")
      (is (= 1 @closes) "the subscription is closed exactly once (stall path)"))))

;; =============================================================================
;; Cycle 3 — quiet-but-quick: completion BEATS the watchdog (zero envelopes)
;; =============================================================================

(deftest quiet-but-quick-completion-beats-the-watchdog-test
  (testing "an execute that finishes before the first stall window with ZERO
            envelopes returns :success immediately — no cancel, no waiting
            out the window (completion beats the watchdog)"
    (let [events-ch (async/chan 16) ;; nothing is ever put on it
          closes (atom 0)
          cancels (atom 0)
          start (System/currentTimeMillis)
          r (ce/execute-with-progress-watchdog
             {:stall-ms 300
              :subscribe! (fn [] (fake-sub events-ch closes))
              :execute! (fn [] (Thread/sleep 50) {:status :success :outputs {}})
              :cancel! (fn [] (swap! cancels inc))})
          elapsed (- (System/currentTimeMillis) start)]
      (is (= :success (:status r)) "the quick result returns as-is")
      (is (zero? @cancels) "no cancel — completion beat the watchdog")
      (is (< elapsed 300)
          "returns the moment execute finishes, not at the window boundary")
      (is (= 1 @closes) "the subscription is closed exactly once"))))

;; =============================================================================
;; Cycle 4 — DEGRADE SAFELY: no usable stream -> plain blocking execute,
;; byte-identical result, no watchdog machinery engaged
;; =============================================================================

(deftest degrade-path-plain-execute-when-stream-unavailable-test
  (testing "nil / anomaly / throwing subscribe! -> the plain blocking execute
            (byte-identical result), and the watchdog NEVER cancels even when
            the run is silent for longer than the stall window"
    (doseq [[label subscribe!] [["nil subscription" (fn [] nil)]
                                ["anomaly map" (fn [] {:cognitect.anomalies/category
                                                       :cognitect.anomalies/incorrect
                                                       :cognitect.anomalies/message "no pubsub"})]
                                ["missing :events-ch" (fn [] {:close! (fn [])})]
                                ["subscribe! throws" (fn [] (throw (ex-info "boom" {})))]]]
      (let [cancels (atom 0)
            expected {:status :success :outputs {"k" 1} :duration-ms 42}
            r (ce/execute-with-progress-watchdog
               {:stall-ms 100
                :subscribe! subscribe!
                ;; silent for 3x the stall window — the degrade path must not
                ;; treat that as a stall (there is no signal to watch).
                :execute! (fn [] (Thread/sleep 300) expected)
                :cancel! (fn [] (swap! cancels inc))})]
        (is (= expected r) (str label ": byte-identical plain-execute result"))
        (is (zero? @cancels) (str label ": no watchdog machinery engaged"))))))

;; =============================================================================
;; Cycle 5 — NO LEAK: every armed subscription is closed on EVERY exit path
;; (success, stall, stream-close, throw) — a build makes hundreds of delegate
;; calls, so one leaked channel per call would poison the streaming registry
;; =============================================================================

(deftest no-subscription-leak-across-many-mixed-calls-test
  (testing "after N delegate calls (success + quiet + stall + stream-closed +
            throw mix), subscribes == closes: every armed subscription was
            released exactly once"
    (let [subscribes (atom 0)
          closes (atom 0)
          arm! (fn [events-ch]
                 (fn [] (swap! subscribes inc) (fake-sub events-ch closes)))
          run! (fn [{:keys [subscribe! execute! cancel!]}]
                 (try (ce/execute-with-progress-watchdog
                       {:stall-ms 150
                        :subscribe! subscribe!
                        :execute! execute!
                        :cancel! (or cancel! (fn []))})
                      (catch Throwable t t)))]
      ;; success with envelopes
      (dotimes [_ 2]
        (let [ch (async/chan 8)]
          (run! {:subscribe! (arm! ch)
                 :execute! (fn []
                             (async/>!! ch {:orc.stream/type :node-started})
                             {:status :success})})))
      ;; quiet-but-quick
      (let [ch (async/chan 8)]
        (run! {:subscribe! (arm! ch)
               :execute! (fn [] {:status :success})}))
      ;; genuine stall (cancel unblocks)
      (let [ch (async/chan 8)
            cancelled-p (promise)]
        (run! {:subscribe! (arm! ch)
               :execute! (fn [] (deref cancelled-p 5000 nil)
                           {:status :failure :cancelled? true})
               :cancel! (fn [] (deliver cancelled-p true))}))
      ;; stream closes mid-run (ttl/terminal envelope path)
      (let [ch (async/chan 8)]
        (run! {:subscribe! (arm! ch)
               :execute! (fn [] (async/close! ch)
                           (Thread/sleep 30) {:status :success})}))
      ;; execute! THROWS — the throw must propagate AND the sub must close
      (let [ch (async/chan 8)
            thrown (run! {:subscribe! (arm! ch)
                          :execute! (fn [] (throw (ex-info "leaf blew up" {})))})]
        (is (instance? clojure.lang.ExceptionInfo thrown)
            "an execute! throw propagates out of the watchdog unchanged"))
      (is (= 6 @subscribes) "every call armed the watchdog")
      (is (= @subscribes @closes)
          "subscribes == closes: no leaked subscription on ANY exit path"))))

;; =============================================================================
;; Wiring — delegate-subbehavior! runs through the watchdog with the REAL
;; seams (subscribe-execution / cancel! / the streaming hub), real in-memory
;; Grain end to end
;; =============================================================================

(defn echo-code
  "Trivial :code target for the wiring tests."
  [{:keys [inputs]}]
  {:out (str "echo:" (:in inputs))})

(defn slow-silent-code
  "A :code target that goes SILENT for far longer than the test stall window
   (a single node emits nothing between :node-started and :node-completed) —
   the hermetic stand-in for a genuinely stalled delegate."
  [{:keys [inputs]}]
  (Thread/sleep 3000)
  {:out (str "late:" (:in inputs))})

(defn slow-but-emitting-code
  "SL-B5 — a :code target that runs FAR LONGER than the test stall window but
   EMITS a live progress heartbeat on its OWN tick (read off `(:tick-id ctx)`,
   the key the executor threads onto the :code node's context) every <
   stall-window. The hermetic stand-in for the windowed reconcile that commits a
   window every 30–60s: a PROGRESSING (but otherwise stream-quiet) code node.
   Proves the watchdog SEES the heartbeat — via the delegate's link-child!
   propagation from this child tick to the subscribed central tick — and does
   NOT false-cancel it, exercising the real executor tick-id threading."
  [{:keys [inputs] :as ctx}]
  (let [tick-id (:tick-id ctx)]
    (dotimes [i 6]
      (Thread/sleep 150)
      (when tick-id
        (streaming/emit! tick-id {:orc.stream/type :progress
                                  :kind :window :index i :total 6})))
    {:out (str "slow-emit:" (:in inputs))}))

(defn- register-target!
  "Register a one-code-node target subbehavior sheet."
  [ctx name' fn-name]
  (dsl/build-workflow!
   ctx (dsl/workflow name'
         (dsl/blackboard {:in :string :out :string})
         (dsl/sequence "target-root"
           (dsl/code "target-code"
             :fn fn-name
             :reads [:in]
             :writes [:out])))))

(defn- eventually-not-wanted?
  "Poll the streaming hub until no subscription covers tick-id (the router
   finalizes asynchronously after close!)."
  [tick-id deadline-ms]
  (let [deadline (+ (System/currentTimeMillis) deadline-ms)]
    (loop []
      (cond
        (not (streaming/wanted? tick-id)) true
        (> (System/currentTimeMillis) deadline) false
        :else (do (Thread/sleep 25) (recur))))))

(deftest delegate-subbehavior-arms-watchdog-and-releases-subscription-test
  (testing "the production seam: delegate-subbehavior! subscribes to the
            central tick, the delegate succeeds as before, and the hub holds
            NO residual subscription afterwards"
    (h/with-async-test-context [ctx]
      (let [target-id (register-target!
                       ctx "pw1/echo-target@v1"
                       "ai.obney.orc.ontology.pw1-progress-watchdog-test/echo-code")
            r (ce/delegate-subbehavior!
               ctx {:central-name "pw1/central-echo@v1"
                    :target-sheet-id target-id
                    :bb-schema {:in :string :out :string}
                    :reads [:in]
                    :writes [:out]
                    :inputs {"in" "hi"}
                    :timeout-ms 20000})]
        (is (= :success (:status r)) "the delegate succeeds exactly as before")
        (is (= "echo:hi" (get-in r [:outputs :out]))
            "the :writes projection off the parent blackboard is unchanged")
        (is (eventually-not-wanted? (:tick-id r) 3000)
            "the watchdog's subscription is released — the hub no longer
             covers the central tick (no leak at the real seam)")))))

(deftest delegate-subbehavior-slow-but-emitting-not-cancelled-test
  (testing "SL-B5 — the production seam under a long-running node that HEARTBEATS:
            a :code node that emits a :progress envelope on its OWN tick every <
            stall-ms runs several stall windows long and still SUCCEEDS. The
            watchdog SEES the progress (executor threads :tick-id onto the code
            ctx; the child tick is link-child!-ed to the subscribed central tick,
            so the envelope propagates) and never cancels — the reconcile
            false-cancel fix end-to-end. Genuine stalls STILL cancel (the
            adjacent slow-silent test), so the watchdog is not defeated."
    (h/with-async-test-context [ctx]
      (let [target-id (register-target!
                       ctx "pw1/slow-emitting-target@v1"
                       "ai.obney.orc.ontology.pw1-progress-watchdog-test/slow-but-emitting-code")
            start (System/currentTimeMillis)
            r (ce/delegate-subbehavior!
               ctx {:central-name "pw1/central-slow-emitting@v1"
                    :target-sheet-id target-id
                    :bb-schema {:in :string :out :string}
                    :reads [:in]
                    :writes [:out]
                    :inputs {"in" "hi"}
                    :timeout-ms 20000   ;; outer ceiling — must NOT fire
                    :stall-ms 400})     ;; run ~900ms >> stall; heartbeat every 150ms < stall
            elapsed (- (System/currentTimeMillis) start)]
        (is (= :success (:status r))
            "the heartbeating node COMPLETES — NOT false-cancelled despite running
             several stall windows long (the SL-B5 fix)")
        (is (= "slow-emit:hi" (get-in r [:outputs :out]))
            "the :writes projection is unchanged (the real work committed)")
        (is (> elapsed 800)
            "the node genuinely ran past several stall windows — the heartbeat is
             what kept it alive (not a fast completion)")
        (is (eventually-not-wanted? (:tick-id r) 3000)
            "the subscription is released on the success path")))))

(deftest delegate-subbehavior-stall-aborts-before-outer-ceiling-test
  (testing "the production seam under a genuine no-progress span: a silent
            long-running node with a small :stall-ms aborts at ~the stall
            window with the honest stall-naming :timeout — NOT at the outer
            ceiling; the subscription is released"
    (h/with-async-test-context [ctx]
      (let [target-id (register-target!
                       ctx "pw1/slow-target@v1"
                       "ai.obney.orc.ontology.pw1-progress-watchdog-test/slow-silent-code")
            start (System/currentTimeMillis)
            r (ce/delegate-subbehavior!
               ctx {:central-name "pw1/central-slow@v1"
                    :target-sheet-id target-id
                    :bb-schema {:in :string :out :string}
                    :reads [:in]
                    :writes [:out]
                    :inputs {"in" "hi"}
                    :timeout-ms 20000   ;; the outer ceiling — must NOT be what fires
                    :stall-ms 400})
            elapsed (- (System/currentTimeMillis) start)]
        (is (= :timeout (:status r))
            "the stall surfaces as :timeout — downstream mapping unchanged")
        (is (str/includes? (str (:error r)) "stalled")
            "the error names the STALL, not a generic ceiling")
        (is (< elapsed 15000)
            "aborts around the stall window, far below the 20s outer ceiling")
        (is (eventually-not-wanted? (:tick-id r) 3000)
            "the subscription is released on the stall path too")))))
