(ns ai.obney.orc.orc-service.recovery-scan-quiet-test
  "Generated from ExecutionRecovery invariant
   PeriodicRecoveryWritesOnlyWhenWorkIsAbandoned (specs/orc-service.allium).

   Drives the registered periodic recovery scan the way Grain does: the
   handler is called with a tenant id and a time and its events are appended.
   A consumer that registers its tenant context gets a scan that records
   nothing unless a start is abandoned."
  {:clj-kondo/config '{:lint-as {ai.obney.orc.orc-service.recovery-scan-quiet-test/with-registered clojure.core/let}}}
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.periodic-task.interface :as periodic]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.orc-service.core.commands :as service-commands]
            [ai.obney.orc.orc-service.core.logic :as service-logic]
            [ai.obney.orc.orc-service.core.todo-processors :as service-processors]))

(def invocations (atom 0))
(def gate (atom (promise)))

(defn gated-double
  [{:keys [inputs]}]
  (swap! invocations inc)
  (when (= ::timeout (deref @gate 20000 ::timeout))
    (throw (ex-info "test gate never released" {})))
  {:out (* 2 (:n inputs))})

(defn gated-item
  [{:keys [inputs]}]
  (swap! invocations inc)
  (when (= ::timeout (deref @gate 20000 ::timeout))
    (throw (ex-info "test gate never released" {})))
  {:item (* 2 (:item inputs))})

(defn- fq [f] (str "ai.obney.orc.orc-service.recovery-scan-quiet-test/" f))

(defn- workflow [workflow-name]
  (sheet/workflow workflow-name
    (sheet/blackboard {:n :int :out :int})
    (sheet/code "double" :fn (fq "gated-double") :reads [:n] :writes [:out])))

(defn- reset-gate! []
  (reset! invocations 0)
  (reset! gate (promise)))

(defn- forget-owner!
  "Stand in for an owner that died: this process's queued-lease renewer stops
   renewing every start it tracks, so only the recorded lease remains."
  []
  (reset! @#'service-logic/queued {})
  (Thread/sleep 300))

(defn- all-events [ctx]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))

(defn- scan-triggers [ctx]
  (filterv #(= :sheet/recovery-scan-triggered (:event/type %)) (all-events ctx)))

(defn- starts [ctx]
  (filterv #(= :sheet/node-execution-started (:event/type %)) (all-events ctx)))

(defn- owner-renewal-transaction? [start [renewal tx]]
  (and (= :sheet/node-execution-lease-renewed (:event/type renewal))
       (= (:event/id start) (:start-event-id renewal))
       (= (select-keys start [:sheet-id :tick-id :node-id :lease-owner])
          (select-keys renewal [:sheet-id :tick-id :node-id :lease-owner]))
       (= :grain/tx (:event/type tx))
       (= #{(:event/id renewal)} (:event-ids tx))))

(defn- handler []
  (:handler-fn (get @periodic/periodic-trigger-registry* :sheet/recover-active-executions)))

(defn- beat!
  "One scheduler beat, as Grain's start-periodic-triggers! performs it."
  [ctx]
  (let [result ((handler) (:tenant-id ctx) (java.time.Instant/now))]
    (when-let [events (:result/events result)]
      (es/append (:event-store ctx)
                 (cond-> {:tenant-id (:tenant-id ctx) :events events}
                   (:result/cas result) (assoc :cas (:result/cas result)))))
    result))

(defmacro ^:private with-registered [[unreg ctx-expr] & body]
  `(let [~unreg (sheet/register-recovery-scan-context-fn! ~ctx-expr)]
     (try ~@body (finally (~unreg)))))

(defn- restart-leaf-processor! [ctx]
  (let [{:keys [handler-fn topics]} (get @tp/processor-registry* :sheet/execute-leaf-node)]
    (tp/start {:event-pubsub (:event-pubsub ctx) :topics topics :handler-fn handler-fn
               :context (dissoc ctx :processors)})))

(deftest idle-tenant-records-nothing-over-an-hour-of-scans
  (testing "120 beats (one hour at 30 s) leave the tenant's store untouched"
    (h/with-async-test-context [ctx]
      (with-registered [_ (constantly ctx)]
        (dotimes [_ 120] (beat! ctx))
        (Thread/sleep 500)
        (is (empty? (all-events ctx))
            "no trigger, no processor checkpoint, no transaction marker")))))

(deftest only-live-lease-work-records-nothing
  (testing "a healthy leaf running in this process"
    (reset-gate!)
    (h/with-async-test-context [ctx {:context {:orc/instance-id (random-uuid)
                                               :orc/execution-lease-ms 60000}}]
      (with-registered [_ (constantly ctx)]
        (let [sheet-id (sheet/build-workflow! ctx (workflow "quiet-live"))
              run (future (sheet/execute ctx sheet-id {:n 21} :timeout-ms 30000))]
          (is (h/settle-until! #(= 1 @invocations) :timeout-ms 10000))
          (let [before (count (all-events ctx))]
            (dotimes [_ 20] (beat! ctx))
            (Thread/sleep 500)
            (is (empty? (scan-triggers ctx)))
            (is (= before (count (all-events ctx)))
                "scans added no event of any kind while the lease is live"))
          (deliver @gate :go)
          (is (= 42 (get-in (deref run 20000 ::timeout) [:outputs :out])))))))
  (testing "a start recorded but not yet run, under its owner's live lease"
    (reset-gate!)
    (deliver @gate :go)
    (h/with-async-test-context [ctx {:context {:orc/instance-id (random-uuid)
                                               :orc/execution-lease-ms 60000}}]
      (with-registered [_ (constantly ctx)]
        (tp/stop (get-in ctx [:processors :sheet/execute-leaf-node]))
        (let [sheet-id (sheet/build-workflow! ctx (workflow "quiet-queued"))
              run (future (sheet/execute ctx sheet-id {:n 3} :timeout-ms 30000))]
          (is (h/settle-until! #(= 1 (count (starts ctx))) :timeout-ms 10000))
          (let [start (first (starts ctx))
                before (count (all-events ctx))]
            (service-commands/renew! ctx (assoc (select-keys start [:sheet-id :tick-id :node-id])
                                                :start-event-id (:event/id start)))
            (dotimes [_ 20] (is (nil? (beat! ctx))))
            (Thread/sleep 500)
            (is (empty? (scan-triggers ctx)))
            (let [appended (drop before (all-events ctx))]
              (is (seq appended) "the owner renewed the queued start during this interval")
              (is (every? #(owner-renewal-transaction? start %)
                          (partition-all 2 appended))
                  (pr-str appended))))
          (future-cancel run))))))

(deftest abandoned-start-is-recorded-and-resumed-as-before
  (testing "quiet while the lease is live; recorded and resumed on the first beat after it lapses"
    (reset-gate!)
    (deliver @gate :go)
    (h/with-async-test-context [ctx {:context {:orc/instance-id (random-uuid)
                                               :orc/execution-lease-ms 500}}]
      (let [view (atom ctx)]
        (with-registered [_ (fn [_] @view)]
          (tp/stop (get-in ctx [:processors :sheet/execute-leaf-node]))
          (let [sheet-id (sheet/build-workflow! ctx (workflow "quiet-abandoned"))
                run (future (sheet/execute ctx sheet-id {:n 3} :timeout-ms 30000))]
            (is (h/settle-until! #(= 1 (count (starts ctx))) :timeout-ms 10000))
            (forget-owner!)
            (beat! ctx)
            (Thread/sleep 100)
            (is (empty? (scan-triggers ctx)) "lease still live: quiet")
            (Thread/sleep 800)
            (let [restarted (restart-leaf-processor! ctx)]
              (try
                (beat! ctx)
                (is (= 6 (get-in (deref run 20000 ::timeout) [:outputs :out]))
                    "the abandoned start was recovered by the recorded trigger")
                (is (= 1 (count (scan-triggers ctx))))
                (is (= 2 (count (starts ctx))) "original plus exactly one resumed start")
                (testing "repeated scans stay idempotent"
                  (beat! ctx)
                  (beat! ctx)
                  (Thread/sleep 500)
                  (is (= 1 (count (scan-triggers ctx))))
                  (is (= 2 (count (starts ctx))))
                  (is (= 1 @invocations)))
                (finally (tp/stop restarted))))))))))

(deftest startup-run-still-recovers-abandoned-work
  (testing "the real scheduler's first beat records the trigger when a start is abandoned"
    (reset-gate!)
    (deliver @gate :go)
    (h/with-async-test-context [ctx {:context {:orc/instance-id (random-uuid)
                                               :orc/execution-lease-ms 500}}]
      (with-registered [_ (constantly ctx)]
        (tp/stop (get-in ctx [:processors :sheet/execute-leaf-node]))
        (let [sheet-id (sheet/build-workflow! ctx (workflow "quiet-startup"))
              run (future (sheet/execute ctx sheet-id {:n 5} :timeout-ms 30000))]
          (is (h/settle-until! #(= 1 (count (starts ctx))) :timeout-ms 10000))
          (forget-owner!)
          (Thread/sleep 800)
          (let [restarted (restart-leaf-processor! ctx)
                triggers (periodic/start-periodic-triggers!
                          {:append-fn #(es/append (:event-store ctx) %)
                           :tenant-ids-fn #(set (keys (es/tenants (:event-store ctx))))})]
            (try
              (is (= 10 (get-in (deref run 20000 ::timeout) [:outputs :out])))
              (is (seq (scan-triggers ctx)))
              (finally
                (periodic/stop-periodic-triggers! triggers)
                (tp/stop restarted)))))))))

(deftest unreadable-state-records-the-trigger
  (testing "a context function that throws"
    (h/with-async-test-context [ctx]
      (with-registered [_ (fn [_] (throw (ex-info "no context" {})))]
        (beat! ctx)
        (is (h/settle-until! #(= 1 (count (scan-triggers ctx))))))))
  (testing "a context whose projection cannot be read"
    (h/with-async-test-context [ctx]
      (with-registered [_ (fn [_] (assoc ctx :cache nil :event-store nil))]
        (beat! ctx)
        (is (h/settle-until! #(= 1 (count (scan-triggers ctx))))))))
  (testing "a tenant the consumer does not know"
    (h/with-async-test-context [ctx]
      (with-registered [_ (fn [_] nil)]
        (beat! ctx)
        (is (h/settle-until! #(= 1 (count (scan-triggers ctx)))))))))

(deftest without-registration-every-beat-is-recorded-as-before
  (h/with-async-test-context [ctx]
    (beat! ctx)
    (beat! ctx)
    (is (h/settle-until! #(= 2 (count (scan-triggers ctx)))))))

(deftest running-map-coordinator-is-recovered-once-then-scans-are-quiet
  (testing "recovery rebuilds a map coordinator it has not resumed; once resumed, scans are quiet"
    (reset-gate!)
    (h/with-async-test-context [ctx {:context {:orc/instance-id (random-uuid)
                                               :orc/execution-lease-ms 60000}}]
      (with-registered [_ (constantly ctx)]
        (let [wf (sheet/workflow "quiet-map"
                   (sheet/blackboard {:items [:vector :int] :item :int :results [:vector :int]})
                   (sheet/map-each "each" :from :items :as :item :into :results :parallel 1
                     (sheet/code "item" :fn (fq "gated-item") :reads [:item] :writes [:item])))
              sheet-id (sheet/build-workflow! ctx wf)
              run (future (sheet/execute ctx sheet-id {:items [1 2]} :timeout-ms 30000))]
          (is (h/settle-until! #(= 1 @invocations) :timeout-ms 10000))
          (beat! ctx)
          (is (h/settle-until! #(= 1 (count (scan-triggers ctx)))) "unresumed coordinator: recorded")
          (Thread/sleep 800)
          (let [before (count (all-events ctx))]
            (dotimes [_ 10] (beat! ctx))
            (Thread/sleep 500)
            (is (= 1 (count (scan-triggers ctx))) "coordinator resumed; leaf lease live: quiet")
            (is (= before (count (all-events ctx)))))
          (deliver @gate :go)
          (is (= [2 4] (get-in (deref run 20000 ::timeout) [:outputs :results]))))))))

(deftest recovery-reads-only-frontier-events-and-honors-renewals
  (reset-gate!)
  (deliver @gate :go)
  (let [now (java.time.Instant/now)
        owner {:orc/instance-id (random-uuid) :orc/clock-fn (constantly now)
               :orc/execution-lease-ms 60000}]
    (h/with-async-test-context [ctx {:context owner}]
      (tp/stop (get-in ctx [:processors :sheet/execute-leaf-node]))
      (let [sheet-id (sheet/build-workflow! ctx (workflow "typed-frontier"))
            tick (random-uuid)
            at (fn [s] (assoc ctx :orc/clock-fn (constantly (.plusSeconds now s))))
            requests (atom [])
            caller (Thread/currentThread)
            read! es/read
            frontier-types #{:sheet/node-execution-started :sheet/node-execution-completed
                             :sheet/node-execution-lease-renewed}]
        (h/run-command ctx (assoc (h/make-tick-tree-command sheet-id :tick-id tick) :inputs {:n 7}))
        (is (h/settle-until! #(= 1 (count (starts ctx)))))
        (let [start (first (starts ctx))]
          (service-commands/renew! (at 50) (assoc (select-keys start [:sheet-id :tick-id :node-id])
                                                :start-event-id (:event/id start)))
          (is (some #(and (= :sheet/node-execution-lease-renewed (:event/type %))
                          (= (:event/id start) (:start-event-id %))) (h/read-tick-events ctx tick)))
          (with-registered [_ (constantly (at 70))]
            (with-redefs [es/read (fn [store query]
                                    (when (and (= caller (Thread/currentThread))
                                               (= #{[:tick tick]} (:tags query)))
                                      (swap! requests conj query))
                                    (read! store query))]
              (is (nil? ((handler) (:tenant-id ctx) now)))
              (is (empty? (sheet/resume-in-progress! (at 70))))))
          (is (every? :types @requests) "Neither scan should replay all values or trace evidence")
          (is (= 2 (count (filter #(= frontier-types (:types %)) @requests))))
          (with-registered [_ (constantly (at 120))]
            (is (seq (:result/events ((handler) (:tenant-id ctx) now)))))
          (let [restarted (restart-leaf-processor! ctx)]
            (try
              (is (= [(:event/id start)]
                     (mapv :original-start-event-id (filter :resumed? (sheet/resume-in-progress! (at 120))))))
              (is (h/settle-until! #(= 14 (get-in (sheet/get-execution-result ctx tick) [:outputs :out]))))
              (is (empty? (sheet/resume-in-progress! (at 200))))
              (is (= 1 @invocations))
              (finally (tp/stop restarted)))))))))

(defn- with-staged-queue
  "Hold starts in the queue and release their leases after the test.
   The stopped leaf processor cannot release them itself."
  [lease-ms run]
  (h/with-async-test-context [ctx {:context {:orc/instance-id (random-uuid)
                                            :orc/execution-lease-ms lease-ms}}]
    (tp/stop (get-in ctx [:processors :sheet/execute-leaf-node]))
    (try
      (run ctx)
      (finally
        (doseq [{:keys [tick-id node-id inputs]} (starts ctx)]
          (service-logic/untrack-queued!
           (service-logic/queued-key tick-id node-id (service-logic/exec-context inputs))))))))

(defn- resume-start! [ctx tick-id start]
  (h/run-command ctx {:command/name :sheet/resume-node-execution
                      :command/id (random-uuid) :command/timestamp (time/now)
                      :sheet-id (:sheet-id start) :tick-id tick-id :node-id (:node-id start)
                      :original-start-event-id (:event/id start) :inputs (:inputs start)}))

(defn- queue-parent-and-child! [ctx sheet-id root child]
  (h/run-command ctx (assoc (h/make-tick-tree-command sheet-id :tick-id root)
                            :inputs {:n 1} :options {:llm-call-budget 3}))
  (is (h/settle-until! #(= 1 (count (starts ctx)))))
  (h/run-command ctx (assoc (h/make-tick-tree-command sheet-id :tick-id child)
                            :parent-tick-id root :inputs {:n 2} :options {:checkpointed-campaign? true}))
  (is (h/settle-until! #(= 2 (count (starts ctx)))))
  (starts ctx))

(deftest a-resume-checks-only-the-original-node-and-projects-its-snapshot-once
  (with-staged-queue 60000
    (fn [ctx]
      (let [sid (sheet/build-workflow! ctx (workflow "typed-resume"))
            tick (random-uuid)
            queries (atom [])
            snapshots (atom 0)
            caller (Thread/currentThread)
            read! es/read
            project rmp/project]
        (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tick) :inputs {:n 9}))
        (is (h/settle-until! #(= 1 (count (starts ctx)))))
        (let [start (first (starts ctx))
              node-id (:node-id start)
              resume! #(resume-start! ctx tick start)]
          (with-redefs [es/read (fn [store query]
                                  (when (and (= caller (Thread/currentThread))
                                             (contains? (:tags query) [:tick tick]))
                                    (swap! queries conj query))
                                  (read! store query))
                        rmp/project (fn [context model & opts]
                                      (when (and (= caller (Thread/currentThread))
                                                 (= :sheet/tick-blackboards model))
                                        (swap! snapshots inc))
                                      (apply project context model opts))]
            (is (nil? (:cognitect.anomalies/category (resume!)))))
          (is (= [nil (:event/id start)] (mapv :resumed-from-event-id (starts ctx))))
          (is (some? (:lease-expires-at (last (starts ctx)))))
          (is (= 1 @snapshots))
          (is (every? :types @queries))
          (is (some #(and (= #{[:tick tick] [:node node-id]} (:tags %))
                          (= #{:sheet/node-execution-started :sheet/node-execution-completed} (:types %)))
                    @queries))
          (is (nil? (:cognitect.anomalies/category (resume!))))
          (is (= 2 (count (starts ctx))))
          (let [current (last (starts ctx))]
            (is (= [tick] (:cancelled (sheet/cancel! ctx tick))))
            (is (nil? (:cognitect.anomalies/category (resume-start! ctx tick current))))
            (is (= 2 (count (starts ctx))))))))))

(deftest shared-budget-tags-do-not-transfer-a-child-start-to-its-parent
  (with-staged-queue 60000
    (fn [ctx]
      (let [sid (sheet/build-workflow! ctx (workflow "nested-recovery"))
            root (random-uuid)
            child (random-uuid)
            later (assoc ctx :orc/clock-fn (constantly (.plusSeconds (java.time.Instant/now) 3600)))
            [parent-start child-start] (queue-parent-and-child! ctx sid root child)]
        (is (= (:node-id parent-start) (:node-id child-start)))
        (is (contains? (:event/tags child-start) [:tick root]))
        (let [wrong (resume-start! later root child-start)]
          (is (= :cognitect.anomalies/not-found (:cognitect.anomalies/category wrong)))
          (is (= 2 (count (starts ctx)))))
        (is (= {root (:event/id parent-start) child (:event/id child-start)}
               (into {} (map (juxt :tick-id :original-start-event-id))
                     (filter :resumed? (sheet/resume-in-progress! later)))))
        (is (= {root (:event/id parent-start) child (:event/id child-start)}
               (into {} (map (juxt :tick-id :resumed-from-event-id)) (drop 2 (starts ctx)))))
        (is (empty? (sheet/resume-in-progress! later)))))))

(deftest queued-renewals-belong-to-the-right-start-under-a-shared-budget
  (with-staged-queue 1200
    (fn [ctx]
      (let [sid (sheet/build-workflow! ctx (workflow "nested-queue"))
            root (random-uuid)
            child (random-uuid)
            [parent-start child-start] (queue-parent-and-child! ctx sid root child)
            requests (atom [])
            read! es/read
            before (count (all-events ctx))
            renewed #(into #{}
                           (comp (filter (fn [e] (= :sheet/node-execution-lease-renewed (:event/type e))))
                                 (map (juxt :tick-id :start-event-id)))
                           (drop before (all-events ctx)))]
        (is (contains? (:event/tags child-start) [:tick root]))
        (with-redefs [es/read (fn [store query]
                                (doseq [q (if (vector? query) query [query])
                                        :when (contains? (:tags q) [:tick root])]
                                  (swap! requests conj q))
                                (read! store query))]
          (is (h/settle-until! #(= #{root child} (set (map first (renewed)))) :timeout-ms 10000)))
        (is (= #{[root (:event/id parent-start)] [child (:event/id child-start)]} (renewed)))
        (is (every? :types @requests))
        (is (some #(and (= #{[:tick root] [:node (:node-id parent-start)]} (:tags %))
                        (= #{:sheet/node-execution-started :sheet/node-execution-completed} (:types %)))
                  @requests))
        (is (some #(and (= #{[:tick root]} (:tags %))
                        (= #{:sheet/tree-tick-completed :sheet/tick-cancelled} (:types %)))
                  @requests))))))

(deftest a-new-iteration-keeps-its-own-queued-start-leased
  (reset-gate!)
  (deliver @gate :go)
  (let [now (java.time.Instant/now)
        clock (atom now)]
    (h/with-async-test-context [ctx {:context {:orc/instance-id (random-uuid)
                                              :orc/clock-fn #(deref clock)
                                              :orc/execution-lease-ms 1200}}]
      (let [wf (sheet/workflow "retick-queue"
                 (sheet/blackboard {:n :int :out :int})
                 (sheet/sequence "main"
                   (sheet/code "double" :fn (fq "gated-double") :reads [:n] :writes [:out])
                   (sheet/condition "again" :check {:key :out :op :equals :value -1 :on-fail :running})))
            sid (sheet/build-workflow! ctx wf)
            tick (random-uuid)
            queued (promise)
            execute service-processors/execute-leaf-node]
        (try
          (with-redefs [service-processors/execute-leaf-node
                        (fn [{:keys [event] :as context}]
                          (if (and (= tick (:tick-id event)) (= 1 @invocations))
                            (do (deliver queued event) nil)
                            (execute context)))]
            (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tick) :inputs {:n 9}))
            (let [start (deref queued 5000 nil)]
              (is (some? start) "The second leaf is queued and the worker has yet to acquire it")
              (is (= [:running] (mapv :root-status (filter #(= :sheet/tree-tick-completed (:event/type %))
                                                            (h/read-tick-events ctx tick)))))
              (reset! clock (.plusSeconds now 1))
              (is (h/settle-until!
                   #(some (fn [e] (and (= :sheet/node-execution-lease-renewed (:event/type e))
                                       (= (:event/id start) (:start-event-id e))
                                       (= (str (.plusMillis now 2200)) (:lease-expires-at e))))
                          (h/read-tick-events ctx tick))
                   :timeout-ms 5000))
              (is (empty? (sheet/resume-in-progress!
                           (assoc ctx :orc/clock-fn (constantly (.plusMillis now 1400))))))))
          (finally
            (when-let [{:keys [node-id inputs]} (deref queued 0 nil)]
              (service-logic/untrack-queued!
               (service-logic/queued-key tick node-id (service-logic/exec-context inputs))))))))))

(deftest unavailable-frontier-evidence-is-neither-an-idle-tick-nor-a-missing-start
  (with-staged-queue 60000
    (fn [ctx]
      (let [sid (sheet/build-workflow! ctx (workflow "unreadable-frontier"))
            tick (random-uuid)
            caller (Thread/currentThread)
            read! es/read
            unavailable {:cognitect.anomalies/category :cognitect.anomalies/unavailable
                         :cognitect.anomalies/message "Lifecycle temporarily unavailable"}]
        (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tick) :inputs {:n 9}))
        (is (h/settle-until! #(= 1 (count (starts ctx)))))
        (let [start (first (starts ctx))]
          (with-registered [_ (constantly ctx)]
            (with-redefs [es/read (fn [store {:keys [tags types] :as query}]
                                    (if (and (= caller (Thread/currentThread))
                                             (contains? tags [:tick tick])
                                             (or (nil? types) (contains? types :sheet/node-execution-started)))
                                      unavailable
                                      (read! store query)))]
              (is (seq (:result/events ((handler) (:tenant-id ctx) (java.time.Instant/now)))))
              (is (= unavailable (try (sheet/resume-in-progress! ctx)
                                      (catch clojure.lang.ExceptionInfo e (ex-data e)))))
              (is (= unavailable (resume-start! ctx tick start)))))
          (is (= [start] (starts ctx))))))))

(deftest active-dashboard-reads-authored-node-names-once-per-sheet
  (with-staged-queue 60000
    (fn [ctx]
      (let [sid (sheet/build-workflow! ctx (workflow "queued"))
            root (random-uuid)
            child (random-uuid)
            queued (queue-parent-and-child! ctx sid root child)
            caller (Thread/currentThread)
            requests (atom [])
            read! es/read
            screen (with-redefs [es/read
                                  (fn [store q]
                                    (when (and (= caller (Thread/currentThread))
                                               (= #{[:sheet sid]} (:tags q))
                                               (contains? (:types q) :sheet/node-created))
                                      (swap! requests conj q))
                                    (read! store q))]
                     (:query/result (h/run-query ctx {:query/name :sheet/active-executions-screen})))
            entries (:executions screen)]
        (is (= 2 (:total screen) (count entries)))
        (is (= #{root child} (set (map :tick-id entries))))
        (is (= (set (map :node-id queued)) (set (map :current-node-id entries))))
        (is (every? #(= ["queued" "double" :leaf 1 :running]
                        ((juxt :sheet-name :current-node-name :current-node-type
                               :nodes-in-progress-count :status) %))
                    entries))
        (is (= 1 (count @requests)))
        (is (every? #(not-any? (:types %) [:sheet/node-execution-started
                                           :sheet/node-execution-completed]) @requests))))))
