(ns ai.obney.orc.orc-service.execution-lease-recovery-test
  "Generated from ExecutionRecovery invariants OwnedWorkIsNotAbandoned and
   AbandonedWorkStaysRecoverable (specs/orc-service.allium).

   Reproduces the replay defect through the public runtime: a healthy ordinary
   code leaf held at a gate must never be invoked a second time by recovery. Ownership is per worker instance (`:orc/instance-id` in
   the context, defaulting to the real process identity); the lease length is
   `:orc/execution-lease-ms`. A stopped leaf processor stands in for an owner
   that is gone: its starts are recorded but never run or renewed."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.orc-service.core.commands :as commands]
            [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.periodic-task.interface :as periodic]
            [ai.obney.grain.todo-processor-v2.interface :as tp]))

(def invocations (atom 0))
(def gate (atom (promise)))

(defn gated-double
  "Ordinary consumer code that blocks until the test releases it."
  [{:keys [inputs]}]
  (swap! invocations inc)
  (when (= ::timeout (deref @gate 20000 ::timeout))
    (throw (ex-info "test gate never released" {})))
  {:out (* 2 (:n inputs))})

(defn- later
  "The recovering worker's view `hours` after the stopped owner last renewed:
   a still-renewing in-process owner (a queued start) is only observably gone
   from a later clock, never from real sleeping."
  [ctx hours]
  (assoc ctx :orc/clock-fn #(.plusSeconds (java.time.Instant/now) (* 3600 hours))))

(defn- fq [f] (str "ai.obney.orc.orc-service.execution-lease-recovery-test/" f))

(defn- workflow [workflow-name]
  (sheet/workflow workflow-name
    (sheet/blackboard {:n :int :out :int})
    (sheet/code "double" :fn (fq "gated-double") :reads [:n] :writes [:out])))

(defn- sheet-events [ctx sheet-id]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :tags #{[:sheet sheet-id]}})))

(defn- node-id-of [ctx sheet-id]
  (some #(when (= "double" (:name %)) (:id %)) (sheet/get-nodes-for-sheet ctx sheet-id)))

(defn- starts [ctx sheet-id node-id]
  (filterv #(and (= :sheet/node-execution-started (:event/type %)) (= node-id (:node-id %)))
           (sheet-events ctx sheet-id)))

(defn- completions [ctx sheet-id node-id]
  (filterv #(and (= :sheet/node-execution-completed (:event/type %)) (= node-id (:node-id %)))
           (sheet-events ctx sheet-id)))

(defn- renewals [ctx sheet-id node-id]
  (filterv #(and (= :sheet/node-execution-lease-renewed (:event/type %)) (= node-id (:node-id %)))
           (sheet-events ctx sheet-id)))

(defn- resumed [results] (filterv :resumed? results))

(defn- reset-gate! []
  (reset! invocations 0)
  (reset! gate (promise)))

(defn- restart-leaf-processor! [ctx]
  (let [{:keys [handler-fn topics]} (get @tp/processor-registry* :sheet/execute-leaf-node)]
    (tp/start {:event-pubsub (:event-pubsub ctx) :topics topics :handler-fn handler-fn
               :context (dissoc ctx :processors)})))

;; ---------------------------------------------------------------------------
;; OwnedWorkIsNotAbandoned
;; ---------------------------------------------------------------------------

(deftest cancelled-before-dispatch-does-not-renew-an-orphan-lease
  (reset-gate!)
  (h/with-async-test-context [ctx {:context {:orc/execution-lease-ms 300}}]
    (tp/stop (get-in ctx [:processors :sheet/execute-leaf-node]))
    (let [sid (sheet/build-workflow! ctx (workflow "cancel-before-dispatch"))
          node-id (node-id-of ctx sid)
          tick (random-uuid)
          caller (Thread/currentThread)
          submitted (promise)
          schedule future-call
          lease (atom nil)
          begin! processors/begin!]
      (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tick) :inputs {:n 4}))
      (is (h/settle-until! #(seq (starts ctx sid node-id))))
      (try
        (with-redefs [processors/begin! (fn [context ids] (reset! lease (begin! context ids)))
                      future-call (fn [f]
                                    (if (identical? caller (Thread/currentThread))
                                      (let [task (java.util.concurrent.FutureTask.
                                                  ^java.util.concurrent.Callable f)]
                                        (deliver submitted task)
                                        task)
                                      (schedule f)))]
          (processors/execute-leaf-node (assoc ctx :event (first (starts ctx sid node-id)))))
        (let [^java.util.concurrent.FutureTask task (deref submitted 3000 nil)]
          (is (h/settle-until! #(seq (renewals ctx sid node-id))) "healthy queued work stays leased")
          (is (= [tick] (:cancelled (sheet/cancel! ctx tick))))
          (is (h/settle-until! #(.isCancelled task)))
          (.run task)
          (is (zero? @invocations))
          (is (not (logic/live? tick node-id {})))
          (is (h/settle-until! #(not (contains? @logic/queued (logic/queued-key tick node-id {})))))
          (let [n (count (renewals ctx sid node-id))]
            (is (not (h/settle-until! #(< n (count (renewals ctx sid node-id)))
                                      :timeout-ms 600))
                "a task cancelled before entry cannot renew indefinitely")))
        (finally
          (deliver @gate :go)
          (when-let [handle @lease] (logic/end! handle)))))))

(deftest rejected-submission-retires-only-the-abandoned-start
  (reset-gate!)
  (h/with-async-test-context [ctx {:context {:orc/execution-lease-ms 300}}]
    (tp/stop (get-in ctx [:processors :sheet/execute-leaf-node]))
    (let [child (sheet/build-workflow! ctx (workflow "rejection-child"))
          leaf (sheet/code "double" :fn (fq "gated-double") :reads [:n] :writes [:out])
          submit future-call
          caller (Thread/currentThread)]
      (doseq [[node dispatch replace?]
              [[leaf processors/execute-leaf-node false]
               [(sheet/repl-researcher "research" :instruction "Return the number."
                  :reads [:n] :writes [:out] :max-iterations 1)
                processors/execute-repl-researcher-node false]
               [(sheet/delegate "delegate" :target-sheet-id child :reads [:n] :writes [:out])
                processors/execute-delegate-node false]
               [leaf processors/execute-leaf-node true]]]
        (testing (str (:name node) (when replace? " with replacement"))
          (let [sid (sheet/build-workflow! ctx (sheet/workflow (str "rejection-" (:name node) replace?)
                                                 (sheet/blackboard {:n :int :out :int}) node))
                tick (random-uuid)
                rejected (java.util.concurrent.RejectedExecutionException. "submission refused")
                replacement (atom nil)
                started #(some (fn [e] (when (= :sheet/node-execution-started (:event/type e)) e))
                               (h/read-tick-events ctx tick))]
            (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tick) :inputs {:n 4}))
            (is (h/settle-until! started))
            (let [start (started)
                  node-id (:node-id start)
                  k (logic/queued-key tick node-id {})
                  original (get @logic/queued k)
                  definition (sheet/get-node-definition ctx sid node-id)]
              (try
                (is (contains? @logic/queued k))
                (is (identical?
                     rejected
                     (with-redefs [future-call
                                   (fn [task]
                                     (if (identical? caller (Thread/currentThread))
                                       (do
                                         (when replace?
                                           (commands/track-queued! ctx definition start)
                                           (reset! replacement (get @logic/queued k)))
                                         (throw rejected))
                                       (submit task)))]
                       (try (dispatch (assoc ctx :event start))
                            (catch java.util.concurrent.RejectedExecutionException e e)))))
                (is (not (logic/live? tick node-id {})))
                (if replace?
                  (do (is (some? @replacement))
                      (is (not (identical? original @replacement)))
                      (is (true? (identical? @replacement (get @logic/queued k)))))
                  (do
                    (is (not (contains? @logic/queued k)))
                    (let [before (count (renewals ctx sid node-id))]
                      (is (not (h/settle-until! #(< before (count (renewals ctx sid node-id)))
                                                :timeout-ms 450))))))
                (finally
                  (sheet/cancel! ctx tick)
                  (logic/untrack-queued! k))))))))))

(deftest lease-renewal-honors-host-shutdown
  (doseq [queued? [true false]]
    (testing (if queued? "waiting for dispatch" "running in a worker")
      (reset-gate!)
      (let [closing? (atom false)
            refused (promise)
            denied (atom #{})
            active (atom 0)
            acquire! (fn []
                       (if @closing?
                         (do (swap! denied conj (Thread/currentThread))
                             (deliver refused true)
                             nil)
                         (do (swap! active inc)
                             #(swap! active dec))))]
        (h/with-async-test-context [ctx {:context {:orc/execution-lease-ms 300
                                                   :orc/acquire-background! acquire!}}]
          (when queued? (tp/stop (get-in ctx [:processors :sheet/execute-leaf-node])))
          (let [sid (sheet/build-workflow! ctx (workflow (str "renewal-" queued?)))
                node-id (node-id-of ctx sid)
                tick (random-uuid)
                k (logic/queued-key tick node-id {})]
            (try
              (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tick)
                                       :inputs {:n 7}))
              (is (h/settle-until! #(seq (renewals ctx sid node-id))))
              (is (= (if queued? 0 1) @invocations))
              (let [read! es/read
                    late-reads (atom 0)]
                (with-redefs [es/read (fn [store & args]
                                        (when (and (identical? store (:event-store ctx))
                                                   (contains? @denied (Thread/currentThread)))
                                          (swap! late-reads inc))
                                        (apply read! store args))]
                  (reset! closing? true)
                  (is (= true (deref refused 2000 :timeout)))
                  (is (h/settle-until! #(not (contains? @logic/queued k)) :timeout-ms 1000)
                      "a closed host stops holding queued starts")
                  (let [before (count (renewals ctx sid node-id))]
                    (is (not (h/settle-until! #(< before (count (renewals ctx sid node-id)))
                                              :timeout-ms 450))))
                  (is (zero? @late-reads))))
              (finally
                (reset! closing? true)
                (deliver @gate :go)
                (if queued?
                  (do (sheet/cancel! ctx tick)
                      (logic/untrack-queued! k))
                  (is (h/settle-until! #(not (logic/live? tick node-id {})))))
                (is (h/settle-until! #(zero? @active)))))))))))

(deftest healthy-running-leaf-is-never-invoked-twice
  (testing "recovery while the original invocation is still running resumes nothing"
    (reset-gate!)
    (h/with-async-test-context [ctx]
      (let [sheet-id (sheet/build-workflow! ctx (workflow "lease-healthy"))
            node-id (node-id-of ctx sheet-id)
            run (future (sheet/execute ctx sheet-id {:n 21} :timeout-ms 30000))]
        (is (h/settle-until! #(= 1 @invocations) :timeout-ms 10000))
        (is (empty? (resumed (sheet/resume-in-progress! ctx))))
        (is (empty? (resumed (sheet/resume-in-progress! ctx))) "repeated recovery too")
        (is (= 1 @invocations))
        (is (= 1 (count (starts ctx sheet-id node-id))) "no resumed start is recorded")
        (is (not (realized? run)) "the original caller is still pending")
        (deliver @gate :go)
        (let [result (deref run 20000 ::timeout)]
          (is (= :success (:status result)))
          (is (= 42 (get-in result [:outputs :out])))
          (is (= 1 @invocations))
          (is (= 1 (count (completions ctx sheet-id node-id)))))))))

(deftest start-carries-its-ownership-lease
  (reset-gate!)
  (let [instance (random-uuid)]
    (h/with-async-test-context [ctx {:context {:orc/instance-id instance
                                               :orc/execution-lease-ms 5000}}]
      (let [sheet-id (sheet/build-workflow! ctx (workflow "lease-on-start"))
            node-id (node-id-of ctx sheet-id)
            run (future (sheet/execute ctx sheet-id {:n 1} :timeout-ms 30000))]
        (is (h/settle-until! #(= 1 (count (starts ctx sheet-id node-id))) :timeout-ms 10000))
        (let [start (first (starts ctx sheet-id node-id))]
          (is (= instance (:lease-owner start)))
          (is (some? (:lease-expires-at start))))
        (deliver @gate :go)
        (deref run 20000 ::timeout)))))

(deftest long-running-leaf-renews-its-lease-and-is-left-to-finish
  (testing "a leaf running far past one lease length keeps it renewed; another worker's recovery waits"
    (reset-gate!)
    (h/with-async-test-context [ctx {:context {:orc/instance-id (random-uuid)
                                               :orc/execution-lease-ms 300}}]
      (let [sheet-id (sheet/build-workflow! ctx (workflow "lease-renewal"))
            node-id (node-id-of ctx sheet-id)
            other-worker (assoc ctx :orc/instance-id (random-uuid))
            run (future (sheet/execute ctx sheet-id {:n 5} :timeout-ms 30000))]
        (is (h/settle-until! #(= 1 @invocations) :timeout-ms 10000))
        (Thread/sleep 1200)
        (is (<= 2 (count (renewals ctx sheet-id node-id))) "the owner renews durably")
        (is (empty? (resumed (sheet/resume-in-progress! other-worker)))
            "another worker sees a live lease and leaves the work alone")
        (deliver @gate :go)
        (let [result (deref run 20000 ::timeout)]
          (is (= :success (:status result)))
          (is (= 1 @invocations))
          (is (= 1 (count (starts ctx sheet-id node-id)))))))))

(deftest queued-start-under-a-live-foreign-lease-is-not-resumed
  (testing "a recorded start that no worker has picked up yet is owned from the moment it is recorded"
    (reset-gate!)
    (deliver @gate :go)
    (h/with-async-test-context [ctx {:context {:orc/instance-id (random-uuid)
                                               :orc/execution-lease-ms 1500}}]
      (let [leaf-processor (get-in ctx [:processors :sheet/execute-leaf-node])
            _ (tp/stop leaf-processor)
            sheet-id (sheet/build-workflow! ctx (workflow "lease-queued"))
            node-id (node-id-of ctx sheet-id)
            other-worker (assoc ctx :orc/instance-id (random-uuid))
            run (future (sheet/execute ctx sheet-id {:n 4} :timeout-ms 30000))]
        (is (h/settle-until! #(= 1 (count (starts ctx sheet-id node-id))) :timeout-ms 10000))
        (is (empty? (resumed (sheet/resume-in-progress! other-worker)))
            "the lease is live: the start is not abandoned")
        (future-cancel run)))))

;; ---------------------------------------------------------------------------
;; AbandonedWorkStaysRecoverable
;; ---------------------------------------------------------------------------

(deftest expired-foreign-lease-is-resumed-once
  (testing "after the owner's lease expires another worker resumes it exactly once"
    (reset-gate!)
    (deliver @gate :go)
    (h/with-async-test-context [ctx {:context {:orc/instance-id (random-uuid)
                                               :orc/execution-lease-ms 600}}]
      (let [leaf-processor (get-in ctx [:processors :sheet/execute-leaf-node])
            _ (tp/stop leaf-processor)
            sheet-id (sheet/build-workflow! ctx (workflow "lease-expired"))
            node-id (node-id-of ctx sheet-id)
            recoverer-id (random-uuid)
            recoverer (assoc ctx :orc/instance-id recoverer-id)
            run (future (sheet/execute ctx sheet-id {:n 8} :timeout-ms 30000))]
        (is (h/settle-until! #(= 1 (count (starts ctx sheet-id node-id))) :timeout-ms 10000))
        (Thread/sleep 1000)
        (let [restarted (restart-leaf-processor! ctx)]
          (try
            (is (= 1 (count (resumed (sheet/resume-in-progress! (later recoverer 1))))))
            (is (empty? (resumed (sheet/resume-in-progress! recoverer))) "idempotent")
            (let [[original resumed-start] (starts ctx sheet-id node-id)]
              (is (= (:event/id original) (:resumed-from-event-id resumed-start)))
              (is (= recoverer-id (:lease-owner resumed-start)) "the resumed start is itself leased"))
            (let [result (deref run 20000 ::timeout)]
              (is (= :success (:status result)))
              (is (= 16 (get-in result [:outputs :out])))
              (is (= 1 @invocations)))
            (finally (tp/stop restarted))))))))

(deftest own-queued-start-is-not-resumed-under-its-live-lease
  (testing "a start this worker recorded but has not yet run is healthy queued work, not abandoned"
    (reset-gate!)
    (deliver @gate :go)
    (h/with-async-test-context [ctx {:context {:orc/instance-id (random-uuid)
                                               :orc/execution-lease-ms 60000}}]
      (let [leaf-processor (get-in ctx [:processors :sheet/execute-leaf-node])
            _ (tp/stop leaf-processor)
            sheet-id (sheet/build-workflow! ctx (workflow "lease-own-queued"))
            node-id (node-id-of ctx sheet-id)
            run (future (sheet/execute ctx sheet-id {:n 3} :timeout-ms 30000))]
        (is (h/settle-until! #(= 1 (count (starts ctx sheet-id node-id))) :timeout-ms 10000))
        (is (empty? (resumed (sheet/resume-in-progress! ctx)))
            "the owner's own queued start is under a live lease")
        (future-cancel run)))))

(deftest own-start-is-resumed-once-its-lease-expires
  (testing "a start whose owner stopped running it is resumed once its lease lapses"
    (reset-gate!)
    (deliver @gate :go)
    (h/with-async-test-context [ctx {:context {:orc/instance-id (random-uuid)
                                               :orc/execution-lease-ms 500}}]
      (let [leaf-processor (get-in ctx [:processors :sheet/execute-leaf-node])
            _ (tp/stop leaf-processor)
            sheet-id (sheet/build-workflow! ctx (workflow "lease-own"))
            node-id (node-id-of ctx sheet-id)
            run (future (sheet/execute ctx sheet-id {:n 3} :timeout-ms 30000))]
        (is (h/settle-until! #(= 1 (count (starts ctx sheet-id node-id))) :timeout-ms 10000))
        (Thread/sleep 900)
        (let [restarted (restart-leaf-processor! ctx)]
          (try
            (is (= 1 (count (resumed (sheet/resume-in-progress! (later ctx 1))))))
            (is (= 6 (get-in (deref run 20000 ::timeout) [:outputs :out])))
            (finally (tp/stop restarted))))))))

(deftest resumed-start-whose-resumer-stops-is-recoverable-in-turn
  (testing "a resumed start is leased, and resumed again once its lease expires"
    (reset-gate!)
    (deliver @gate :go)
    (h/with-async-test-context [ctx {:context {:orc/instance-id (random-uuid)
                                               :orc/execution-lease-ms 500}}]
      (let [leaf-processor (get-in ctx [:processors :sheet/execute-leaf-node])
            _ (tp/stop leaf-processor)
            sheet-id (sheet/build-workflow! ctx (workflow "lease-chain"))
            node-id (node-id-of ctx sheet-id)
            first-recoverer (assoc ctx :orc/instance-id (random-uuid))
            second-recoverer (assoc ctx :orc/instance-id (random-uuid))
            run (future (sheet/execute ctx sheet-id {:n 10} :timeout-ms 30000))]
        (is (h/settle-until! #(= 1 (count (starts ctx sheet-id node-id))) :timeout-ms 10000))
        (Thread/sleep 900)
        (is (= 1 (count (resumed (sheet/resume-in-progress! (later first-recoverer 1))))))
        (Thread/sleep 900)
        (let [restarted (restart-leaf-processor! ctx)]
          (try
            (is (= 1 (count (resumed (sheet/resume-in-progress! (later second-recoverer 2)))))
                "the first resumer stopped too; its lease expired")
            (is (empty? (resumed (sheet/resume-in-progress! second-recoverer))))
            (let [[_ first-resume second-resume] (starts ctx sheet-id node-id)]
              (is (= (:event/id first-resume) (:resumed-from-event-id second-resume))))
            (is (= 20 (get-in (deref run 20000 ::timeout) [:outputs :out])))
            (is (= 1 @invocations))
            (finally (tp/stop restarted))))))))

(deftest real-periodic-recovery-scan-leaves-a-healthy-leaf-alone
  (testing "the actual registered recovery trigger fires while a healthy leaf runs"
    (reset-gate!)
    (h/with-async-test-context [ctx]
      (let [sheet-id (sheet/build-workflow! ctx (workflow "lease-real-scheduler"))
            node-id (node-id-of ctx sheet-id)
            run (future (sheet/execute ctx sheet-id {:n 21} :timeout-ms 30000))
            scans #(into [] (es/read (:event-store ctx)
                                     {:tenant-id (:tenant-id ctx)
                                      :types #{:sheet/recovery-scan-triggered}}))]
        (is (h/settle-until! #(= 1 @invocations) :timeout-ms 10000))
        (let [triggers (periodic/start-periodic-triggers!
                        {:append-fn #(es/append (:event-store ctx) %)
                         :tenant-ids-fn #(set (keys (es/tenants (:event-store ctx))))})]
          (try
            (is (h/settle-until! #(seq (scans)) :timeout-ms 10000)
                "the registered startup recovery scan actually fired")
            (Thread/sleep 1500)
            (is (= 1 @invocations) "the healthy leaf is not invoked a second time")
            (is (= 1 (count (starts ctx sheet-id node-id))) "no resumed start was recorded")
            (finally (periodic/stop-periodic-triggers! triggers))))
        (deliver @gate :go)
        (let [result (deref run 20000 ::timeout)]
          (is (= :success (:status result)))
          (is (= 42 (get-in result [:outputs :out])))
          (is (= 1 @invocations)))))))
