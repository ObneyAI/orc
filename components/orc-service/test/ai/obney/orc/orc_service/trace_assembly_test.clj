(ns ai.obney.orc.orc-service.trace-assembly-test
  "Integration coverage for assemble-execution-trace.

   Two halves, asserted differently:
     - STRUCTURE (node identity, parenthood, status, timing, correlation)
       against the trace read model — that is what the trace is for.
     - VALUES through the :sheet/node-trace-detail query, the supported way
       to get a node's inputs/outputs. Asserting through the query rather
       than off the raw event keeps the storage layer free to stop inlining
       them."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.orc-service.core.logic :as service-logic]))

;; =============================================================================
;; Deterministic executors
;; =============================================================================

(defn upcase [{:keys [inputs]}] {:shout (clojure.string/upper-case (:phrase inputs))})
(defn exclaim [{:keys [inputs]}] {:loud (str (:shout inputs) "!")})
(defn boom [_] (throw (ex-info "deliberate failure" {})))
(defn double-item [{:keys [inputs]}]
  {:current-item (* 2 (:current-item inputs))})

(defn- fq [s] (str "ai.obney.orc.orc-service.trace-assembly-test/" s))

;; =============================================================================
;; Fixtures
;; =============================================================================

(defn- add-leaf!
  [ctx sheet-id parent-id idx fn-name reads writes]
  (let [r (h/run-and-apply! ctx (h/make-create-node-command
                                 sheet-id :leaf :parent-id parent-id :index idx))
        leaf-id (-> r :command-result/events first :node-id)]
    (h/run-and-apply! ctx (h/make-set-node-executor-command
                           sheet-id leaf-id :code :fn (fq fn-name)))
    (h/run-and-apply! ctx (h/make-set-node-io-command sheet-id leaf-id reads writes))
    leaf-id))

(defn- setup-pipeline!
  "sequence[ upcase -> exclaim ], optionally with a failing third leaf."
  [ctx & {:keys [with-failure?]}]
  (let [sr (h/run-and-apply! ctx (h/make-create-sheet-command :name "Trace Pipeline"))
        sheet-id (-> sr :command-result/events first :sheet-id)]
    (doseq [k [:phrase :shout :loud :never]]
      (h/run-and-apply! ctx (h/make-declare-key-command sheet-id k :string)))
    (let [seq-r (h/run-and-apply! ctx (h/make-create-node-command sheet-id :sequence))
          seq-id (-> seq-r :command-result/events first :node-id)
          a (add-leaf! ctx sheet-id seq-id 0 "upcase" [:phrase] [:shout])
          b (add-leaf! ctx sheet-id seq-id 1 "exclaim" [:shout] [:loud])
          c (when with-failure?
              (add-leaf! ctx sheet-id seq-id 2 "boom" [:loud] [:never]))]
      {:sheet-id sheet-id :seq-id seq-id :upcase a :exclaim b :boom c})))

(defn- setup-map-each!
  "map-each over :items, doubling each — the case where one node-id executes
   several times and trace correlation has to keep the iterations apart."
  [ctx]
  (let [sr (h/run-and-apply! ctx (h/make-create-sheet-command :name "Trace MapEach"))
        sheet-id (-> sr :command-result/events first :sheet-id)]
    (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :items [:vector :int]))
    (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :current-item :int))
    (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :results [:vector :int]))
    (let [me-r (h/run-and-apply! ctx (h/make-create-node-command sheet-id :map-each))
          me-id (-> me-r :command-result/events first :node-id)
          child (add-leaf! ctx sheet-id me-id 0 "double-item" [:current-item] [:current-item])]
      (h/run-and-apply! ctx (h/make-set-map-each-config-command
                             sheet-id me-id :items :current-item :results))
      {:sheet-id sheet-id :map-each me-id :child child})))

(defn- run!
  [ctx sheet-id inputs]
  (let [tick-id (random-uuid)
        p (service-logic/register-completion! tick-id)
        res (cp/process-command
             (assoc ctx :command {:command/id (random-uuid)
                                  :command/timestamp (time/now)
                                  :command/name :sheet/tick-tree
                                  :sheet-id sheet-id
                                  :tick-id tick-id
                                  :inputs inputs
                                  :options {:timeout-ms 20000}}))]
    (is (not (:cognitect.anomalies/category res))
        (str "dispatch failed: " (:cognitect.anomalies/message res)))
    (let [result (deref p 20000 ::timeout)]
      (is (h/settle-until! #(h/trace-stored? ctx tick-id))
          "execution trace was not stored before the timeout")
      [result tick-id])))

(defn- node-detail
  "Fetch a node's inputs/outputs the supported way."
  [ctx trace-id trace-instance-id]
  (:query/result
   (h/run-query ctx {:query/name :sheet/node-trace-detail
                     :trace-id trace-id
                     :trace-instance-id trace-instance-id})))

(deftest historical-completions-retain-keys-without-inventing-profiles
  (let [keys-recorded {:read-keys [:question] :write-keys [:answer]
                       :missing-write-keys [:extra] :rejected-write-keys [:invalid]}]
    (is (= keys-recorded
           (service-logic/trace-value-metadata (assoc keys-recorded :write-profile nil))))
    (is (= (assoc keys-recorded :output-profile {})
           (service-logic/trace-value-metadata (assoc keys-recorded :write-profile {}))))))

(deftest trace-storage-uses-the-context-background-supervisor
  (testing "trace work is owned by the execution context instead of an orphan future"
    (let [submitted (atom [])
          submit! (fn [task]
                    (swap! submitted conj task)
                    (future (task)))]
      (h/with-async-test-context
        [ctx {:context {:orc/submit-background! submit!}}]
        (let [{:keys [sheet-id]} (setup-pipeline! ctx)
              [result _trace-id] (run! ctx sheet-id {:phrase "owned"})]
          (is (= :success (:status result)))
          (is (pos? (count @submitted))
              "every asynchronous trace write must pass through the context supervisor"))))))

(deftest async-context-teardown-drains-owned-background-work-before-cache-close
  (testing "LMDB remains open until every supervised trace write has completed"
    (let [release (promise)
          order (atom [])
          worker (future
                   @release
                   (swap! order conj :background-finished))
          ctx {:processors {}
               :cache ::cache
               :orc/background-work (atom [worker])}
          stopper (future
                    (with-redefs [kv/stop (fn [_]
                                            (swap! order conj :cache-closed))]
                      (h/stop-async-context ctx)))]
      (try
        (is (= ::still-draining (deref stopper 100 ::still-draining))
            "teardown must wait while supervised work is still running")
        (finally
          (deliver release true)))
      (is (not= ::stop-timeout (deref stopper 5000 ::stop-timeout)))
      (is (= [:background-finished :cache-closed] @order)))))

(deftest async-context-teardown-fences-late-trace-work
  (testing "trace work submitted after teardown begins cannot touch closed resources"
    (let [ctx (h/create-async-test-context)
          release (promise)
          late-ran? (promise)
          submit! (:orc/submit-background! ctx)
          _first-worker (submit! (fn [] @release))
          stopper (future (h/stop-async-context ctx))]
      (try
        (is (= ::still-draining (deref stopper 100 ::still-draining))
            "the first owned worker holds teardown at the drain fence")
        (submit! #(deliver late-ran? true))
        (is (= ::rejected (deref late-ran? 100 ::rejected))
            "the teardown fence rejects work that arrives after its drain snapshot")
        (finally
          (deliver release true)))
      (is (not= ::stop-timeout (deref stopper 5000 ::stop-timeout))))))

;; =============================================================================
;; Structure
;; =============================================================================

(deftest trace-records-execution-structure
  (testing "a completed tick produces a trace keyed by tick-id with one entry per node"
    (h/with-async-test-context [ctx]
      (let [{:keys [sheet-id seq-id upcase exclaim]} (setup-pipeline! ctx)
            [result trace-id] (run! ctx sheet-id {:phrase "hello"})
            _ (is (h/settle-until!
                    #(= #{seq-id upcase exclaim}
                        (set (map :node-id
                                  (:node-traces (rm/get-trace ctx trace-id))))))
                  "trace must settle with its sequence and both leaves")
            trace (rm/get-trace ctx trace-id)]
        (is (= :success (:status result)))
        (is (some? trace) "trace was stored and is retrievable by tick-id")
        (is (= trace-id (:trace-id trace)))
        (is (= sheet-id (:sheet-id trace)))
        (is (= :success (:status trace)))
        (is (some? (:started-at trace)))
        (is (some? (:completed-at trace)))
        (is (nat-int? (:duration-ms trace)))

        (let [by-id (into {} (map (juxt :node-id identity) (:node-traces trace)))]
          (is (= 3 (count (:node-traces trace)))
              "sequence + two leaves")
          (is (= #{seq-id upcase exclaim} (set (keys by-id))))

          (testing "node identity and parenthood are recorded"
            (is (= :sequence (:node-type (by-id seq-id))))
            (is (= :leaf (:node-type (by-id upcase))))
            (is (= seq-id (:parent-id (by-id upcase))))
            (is (= seq-id (:parent-id (by-id exclaim))))
            (is (= (:trace-instance-id (by-id seq-id))
                   (:parent-trace-instance-id (by-id upcase))))
            (is (= (:trace-instance-id (by-id seq-id))
                   (:parent-trace-instance-id (by-id exclaim)))))

          (testing "per-node status and timing"
            (doseq [nid [seq-id upcase exclaim]]
              (is (= :success (:status (by-id nid)))
                  (str "node " nid " status"))
              (is (some? (:started-at (by-id nid)))
                  (str "node " nid " started-at"))
              (is (uuid? (:trace-instance-id (by-id nid)))
                  (str "node " nid " trace instance")))
            (doseq [nid [upcase exclaim]]
              (is (nat-int? (:duration-ms (by-id nid)))
                  (str "durable node " nid " duration")))
            (is (:ephemeral? (by-id seq-id)))
            (is (not (contains? (by-id seq-id) :duration-ms))
                "summarized routing does not claim independent durable timing")))))))

(deftest trace-records-failure
  (testing "a failing leaf is recorded with :failure and an error string"
    (h/with-async-test-context [ctx]
      (let [{:keys [sheet-id boom]} (setup-pipeline! ctx :with-failure? true)
            [result trace-id] (run! ctx sheet-id {:phrase "hello"})
            trace (rm/get-trace ctx trace-id)
            failed (first (filter #(= boom (:node-id %)) (:node-traces trace)))]
        (is (= :failure (:status result)))
        (is (= :failure (:status trace)))
        (is (some? failed) "the failing leaf has a node-trace entry")
        (is (= :failure (:status failed)))
        (is (string? (:error failed)) "the error is captured as a string")))))

(deftest trace-keeps-map-each-iterations-distinct
  (testing "one child node-id executing N times yields N node-trace entries"
    (h/with-async-test-context [ctx]
      (let [{:keys [sheet-id child]} (setup-map-each! ctx)
            [result trace-id] (run! ctx sheet-id {:items [1 2 3]})
            trace (rm/get-trace ctx trace-id)
            child-entries (filter #(= child (:node-id %)) (:node-traces trace))]
        (is (= :success (:status result)) (str "run failed: " (:error result)))
        (is (= [2 4 6] (:results (:outputs result))) "map-each doubled each item")
        (is (= 3 (count child-entries))
            (str "expected one entry per iteration, got " (count child-entries)))
        (is (= 3 (count (set (map :trace-instance-id child-entries))))
            "each iteration has its own stable execution identity")
        (is (every? #(= :success (:status %)) child-entries))
        (is (= #{{:current-item 1} {:current-item 2} {:current-item 3}}
               (set (map #(-> (node-detail ctx trace-id (:trace-instance-id %)) :inputs)
                         child-entries))))
        (is (= #{{:current-item 2} {:current-item 4} {:current-item 6}}
               (set (map #(-> (node-detail ctx trace-id (:trace-instance-id %)) :outputs)
                         child-entries))))))))


(deftest node-trace-detail-returns-node-io
  (testing "node-trace-detail resolves a node's inputs and outputs"
    (h/with-async-test-context [ctx]
      (let [{:keys [sheet-id upcase exclaim]} (setup-pipeline! ctx)
            [_ trace-id] (run! ctx sheet-id {:phrase "hello"})
            trace (rm/get-trace ctx trace-id)
            by-id (into {} (map (juxt :node-id identity) (:node-traces trace)))]
        (testing "first leaf: reads :phrase, writes :shout"
          (let [d (node-detail ctx trace-id (:trace-instance-id (by-id upcase)))]
            (is (= upcase (:node-id d)))
            (is (= "HELLO" (get-in d [:outputs :shout])))))
        (testing "second leaf: reads the first leaf's output"
          (let [d (node-detail ctx trace-id (:trace-instance-id (by-id exclaim)))]
            (is (= "HELLO!" (get-in d [:outputs :loud])))))))))

(deftest trace-query-contracts-use-exact-identities
  (testing "get-trace uses its declared envelope and node detail rejects unknown instances"
    (h/with-async-test-context [ctx]
      (let [{:keys [sheet-id]} (setup-pipeline! ctx)
            [_ trace-id] (run! ctx sheet-id {:phrase "hello"})
            get-result (h/run-query ctx {:query/name :sheet/get-trace
                                         :trace-id trace-id})
            missing (h/run-query ctx {:query/name :sheet/node-trace-detail
                                      :trace-id trace-id
                                      :trace-instance-id (random-uuid)})]
        (is (= trace-id (get-in get-result [:query/result :trace :trace-id])))
        (is (nil? (get-in get-result [:query/result :trace-id])))
        (is (h/is-anomaly? missing))))))

(deftest trace-snapshots-cover-the-tick-blackboard
  (testing "the trace reports the blackboard keys the tick touched"
    (h/with-async-test-context [ctx]
      (let [{:keys [sheet-id]} (setup-pipeline! ctx)
            [_ trace-id] (run! ctx sheet-id {:phrase "hello"})
            trace (rm/get-trace ctx trace-id)]
        (is (contains? (set (keys (:output-snapshot trace))) :loud)
            "the final written key is covered by the output snapshot")
        (is (contains? (set (keys (:input-snapshot trace))) :phrase)
            "the seeded input key is covered by the input snapshot")))))

(deftest tenant-poller-readers-retire-after-cache-close
  (let [ctx (h/create-async-test-context {:processor-namespaces #{}})
        cache (:cache ctx)
        readers (atom [])
        close! kv/stop
        live? #(every? (fn [^Thread t] (.isAlive t)) @readers)
        k (byte-array [10 20])]
    (try
      (kv/put! cache {:k k :v (byte-array [42])})
      (dotimes [_ 2]
        (let [poller (h/start-test-tenant-poller {:event-store (:event-store ctx)
                                                  :tenant-ids #{} :context ctx :poll-interval-ms 10})
              ^java.util.concurrent.ExecutorService pool (:pool poller)]
          (try
            (let [task (.submit pool ^java.util.concurrent.Callable
                                (fn []
                                  (swap! readers conj (Thread/currentThread))
                                  (vec (kv/get! cache {:k k}))))]
              (is (= [42] (.get task 5 java.util.concurrent.TimeUnit/SECONDS))))
            (finally (tp/stop-tenant-poller poller)))
          (is (.isTerminated pool))))
      (is (= 2 (count (set @readers))))
      (finally
        (with-redefs [kv/stop (fn [store]
                                (if (identical? store cache)
                                  (do
                                    (is (live?) "reader cleanup cannot race cache closure")
                                    (close! store)
                                    (is (live?) "LMDB has now removed its per-thread key"))
                                  (close! store)))]
          (h/stop-async-context ctx))))
    (is (every? (fn [^Thread t] (not (.isAlive t))) @readers))))

(defn- verify-projection-before-close! [dispatch]
  (let [ctx (h/create-async-test-context {:processor-namespaces #{}})
        entered (promise) release (promise) observed (promise) stopping (promise)
        subscriber (h/start-test-subscriber
                     ctx {:topics [:sheet/sheet-created]
                          :handler-fn
                          (fn [{:keys [event] :as runtime}]
                            (dispatch
                              (fn []
                                (deliver entered true)
                                @release
                                (try
                                  (deliver observed
                                    (get-in (h/run-query runtime
                                              {:query/name :sheet/sheet-view-screen
                                               :sheet-id (:sheet-id event)})
                                            [:query/result :sheet :name]))
                                  (catch Throwable t (deliver observed (ex-message t)))))))})
        runtime (assoc-in ctx [:processors :test/projection] subscriber)]
    (h/run-and-apply! ctx (h/make-create-sheet-command :name "Close after projection"))
    (is (= true (deref entered 3000 :timeout)))
    (let [stopper (future (deliver stopping true) (h/stop-async-context runtime) :stopped)]
      (try
        (is (= true (deref stopping 3000 :timeout)))
        (is (h/settle-until! #(false? (:accepting? @(:orc/background-supervisor ctx)))))
        (is (= :waiting (deref stopper 200 :waiting)))
        (finally (deliver release true)))
      (is (= "Close after projection" (deref observed 5000 :timeout)))
      (is (= :stopped (deref stopper 5000 :timeout))))))

(deftest teardown-waits-for-an-already-dispatched-projection
  (verify-projection-before-close! (fn [work] (work) {})))

(deftest teardown-waits-for-a-running-grain-effect
  (verify-projection-before-close! (fn [work] {:result/effect work :result/checkpoint :after})))

(deftest a-delayed-tenant-list-cannot-start-a-poller-after-shutdown
  (let [ctx (h/create-async-test-context {:processor-namespaces #{}})
        owner (Thread/currentThread) entered (promise) release (promise)
        registry {:evaluation/probe {:topics #{:sheet/sheet-created} :handler-fn (fn [_] {})}}]
    (with-redefs [tp/processor-registry* (atom registry)
                  es/tenants (fn [_]
                               (if (identical? owner (Thread/currentThread))
                                 {}
                                 (do (deliver entered true) @release {(:tenant-id ctx) {}})))]
      (let [processors (h/start-test-processors (dissoc ctx ::h/processor-namespaces))
            runtime (assoc ctx :processors processors)
            {:keys [thread pollers running]} (:evaluation/probe processors)]
        (try
          (is (= true (deref entered 3000 :timeout)))
          (h/stop-test-processors! runtime)
          (is (false? @running))
          (deliver release true)
          (.join ^Thread thread 3000)
          (is (not (.isAlive ^Thread thread)))
          (is (empty? (keys @pollers)))
          (is (not-any? #(deref (:running %)) (vals @pollers)))
          (finally
            (deliver release true)
            (h/stop-async-context runtime)))))))

(deftest retention-inspection-detects-live-projections
  (h/with-test-context [ctx]
    (let [created (h/run-command ctx (h/make-create-sheet-command :name "Cache control"))
          sid (get-in created [:command-result/events 0 :sheet-id])
          scope {:tags #{[:sheet sid]}}
          partition (assoc scope :partition-key sid)]
      (is (uuid? sid))
      (is (false? (h/l1-retained? ctx :sheet/sheets scope)))
      (is (= "Cache control" (:name (rm/get-sheet ctx sid))))
      (is (false? (h/l1-retained? ctx :sheet/sheets scope))
          "A keyed detail read must leave the ordinary sheet list untouched")
      (is (= "Cache control" (get-in (rmp/project ctx :sheet/sheets scope) [sid :name])))
      (is (h/l1-retained? ctx :sheet/sheets scope))
      (is (false? (h/l1-retained? (assoc ctx :tenant-id (random-uuid)) :sheet/sheets scope)))
      (h/run-command ctx (h/make-declare-key-command sid :answer :string))
      (is (= [:answer] (mapv :key (rm/get-blackboard-for-sheet ctx sid))))
      (is (h/l1-retained? ctx :sheet/blackboard partition))
      (is (false? (h/l1-retained? ctx :sheet/blackboard (assoc partition :partition-key (random-uuid)))))
      (is (h/l1-retained? ctx :sheet/blackboard partition))
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"Unknown read model"
            (h/l1-retained? ctx :sheet/unknown-model scope))))))

(deftest background-supervisor-retains-only-outstanding-tasks
  (h/with-async-test-context [ctx {:processor-namespaces #{}}]
    (let [acquire (:orc/acquire-background! ctx)
          submit (:orc/submit-background! ctx)
          outstanding #(count (:work @(:orc/background-supervisor ctx)))
          held (acquire)]
      (try
        (dotimes [_ 1000] ((acquire)))
        (is (= :done @(submit (constantly :done))))
        (is (= 1 (outstanding)))
        (finally (held)))
      (is (zero? (outstanding))))))
