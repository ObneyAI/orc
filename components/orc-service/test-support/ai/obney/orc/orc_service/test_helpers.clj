(ns ai.obney.orc.orc-service.test-helpers
  "Test utilities for behavior tree sheet service tests."
  (:require [ai.obney.orc.orc-service.core.commands :as commands]
            [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.orc-service.core.queries]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.orc-service.core.todo-processors]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store.interface.protocol :as kvp]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.read-model-processor-v2.interface.testing :as rmp-testing]
            [ai.obney.grain.read-model-processor-v2.core :as rmp-core]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.fressian-util.interface :as fressian-util]
            [clojure.data.fressian :as fressian]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.walk :as walk])
  (:import [java.io File]))


(defn fresh-jvm-classpath
  "Carry the active test loader's paths into a new process. Polylith loads
   project tests in a URLClassLoader without changing java.class.path."
  []
  (let [loaders (reverse (take-while some?
                                   (iterate #(.getParent ^ClassLoader %)
                                            (clojure.lang.RT/baseLoader))))
        loader-paths (for [loader loaders
                           :when (instance? java.net.URLClassLoader loader)
                           url (.getURLs ^java.net.URLClassLoader loader)]
                       (.getPath (io/file (.toURI url))))
        bootstrap-paths (str/split (System/getProperty "java.class.path")
                                  (re-pattern (java.util.regex.Pattern/quote
                                               java.io.File/pathSeparator)))]
    (str/join java.io.File/pathSeparator (distinct (concat loader-paths bootstrap-paths)))))

(defn worker-diagnostic
  "Describe the child process and include its last console lines in CI output."
  [message ^Process process log-file]
  (str message " ("
       (if (.isAlive process) "still running" (str "exit " (.exitValue process)))
       "), log " log-file
       (when (.isFile (io/file log-file))
         (with-open [reader (io/reader log-file)]
           (str "\n" (str/join "\n" (take-last 30 (line-seq reader))))))))

(defn- record-put
  "Accumulate one put into the stats map, both in total and per cache key.
   Per-key is what names the offending read model in a failure message."
  [s ^String key-str ^long n]
  (-> s
      (update :put-count inc)
      (update :put-bytes + n)
      (update-in [:by-key key-str :n] (fnil inc 0))
      (update-in [:by-key key-str :bytes] (fnil + 0) n)))

(def ^:private empty-kv-stats
  {:put-count 0 :put-bytes 0 :get-count 0 :get-bytes 0 :by-key {}})

(defn- counted-value [stats v]
  (swap! stats (fn [s]
                 (-> s
                     (update :get-count inc)
                     (update :get-bytes + (if v (alength ^bytes v) 0)))))
  v)

(defrecord CountingKV [inner stats]
  kvp/TransactionalStore
  (transact [_ mode f]
    (kvp/transact inner mode
      (fn [ops]
        (f (assoc ops
                  :get (fn [k] (counted-value stats ((:get ops) k)))
                  :put (fn [k v]
                         (swap! stats record-put (String. ^bytes k) (count v))
                         ((:put ops) k v)))))))
  kvp/KVStore
  (start [this] (assoc this :inner (kvp/start inner)))
  (stop [_] (kvp/stop inner))
  (get! [_ args]
    (counted-value stats (kvp/get! inner args)))
  (read-snapshot [_ f]
    (kvp/read-snapshot inner
      (fn [get-in-snapshot]
        (f (fn [args] (counted-value stats (get-in-snapshot args)))))))
  (put! [_ {:keys [k v] :as args}]
    (swap! stats record-put (String. ^bytes k) (count v))
    (kvp/put! inner args))
  (put-batch! [_ {:keys [entries] :as args}]
    (swap! stats (fn [s]
                   (reduce (fn [acc {:keys [k v]}]
                             (record-put acc (String. ^bytes k) (count v)))
                           s entries)))
    (kvp/put-batch! inner args)))

(defn counting-kv
  "Wrap a started KV store so every put/get is accounted. Returns the wrapper;
   read its counters with l2-stats."
  [inner]
  (->CountingKV inner (atom empty-kv-stats)))

(defn l2-stats
  "Current KV accounting for a context whose cache is a counting-kv.
   Returns nil when the cache is not instrumented."
  [ctx]
  (some-> (:cache ctx) :stats deref))

(defn l2-reset-stats!
  "Zero the KV counters. Call after fixture setup so a measurement covers only
   the tick under test, not the sheet-building commands that preceded it."
  [ctx]
  (some-> (:cache ctx) :stats (reset! empty-kv-stats))
  nil)

(defn l2-write-bytes
  "Bytes written to L2, optionally restricted to cache keys beginning with
   `key-prefix` (a read model's QUALIFIED name, e.g.
   :sheet/tick-blackboards — grain keys the cache by the full
   keyword since 5406c93).

   Cache keys are `<qualified-name>-<version>-<scope-hash>` plus a
   `:p<hash>`/`:s<n>`/`:eidx` suffix, so a name prefix selects exactly one
   read model across all its scopes, partitions and segments."
  (^long [ctx] (:put-bytes (l2-stats ctx) 0))
  (^long [ctx key-prefix]
   (->> (:by-key (l2-stats ctx))
        (filter (fn [[k _]] (str/starts-with? k (str key-prefix))))
        (map (comp :bytes val))
        (reduce + 0))))

(defn format-l2-stats
  "Render L2 accounting as a sorted table, biggest writer first."
  [stats]
  (let [rows (sort-by (comp - :bytes val) (:by-key stats))]
    (str (format "%-58s %6s %12s%n" "CACHE KEY" "PUTS" "BYTES")
         (apply str
                (for [[k {:keys [n bytes]}] rows]
                  (format "%-58s %6d %12d%n" k n bytes)))
         (format "%-58s %6d %12d%n" "TOTAL"
                 (:put-count stats) (:put-bytes stats)))))

;; =============================================================================
;; L2 cache entry inspection
;; =============================================================================

(defn l2-cache-key
  "The LMDB key a read model's state is stored under, reconstructed the same
   way read-model-processor-v2 constructs it (core.clj format-scoped-key /
   partition-cache-key). `scope` is the map passed to rmp/project.

   Mirrors p-partitioned's key derivation: :partition-key is stripped from the
   scope hash, because it selects a partition ENTRY rather than a key space."
  ^bytes [ctx rm-name version scope partition-key]
  (let [cache-scope (not-empty (dissoc scope :partition-key))
        base (rmp-testing/format-scoped-key
              rm-name version
              (if cache-scope [(:tenant-id ctx) cache-scope] (:tenant-id ctx)))]
    (if partition-key
      (rmp-core/partition-cache-key base partition-key)
      base)))

(defn l1-retained?
  "Does the scoped ordinary projection have a hot entry for any owner?
   Inspection leaves entries in place."
  [ctx model scope]
  (if-let [definition (get (rmp/global-read-model-registry) model)]
    (let [key (l2-cache-key ctx model (:version definition 1) scope (:partition-key scope))]
      (boolean (rmp-testing/l1-entry (String. ^bytes key))))
    (throw (ex-info "Unknown read model" {:model model}))))

(defn l2-entry-raw
  "Raw stored bytes for a read model entry, or nil if absent."
  ^bytes [ctx rm-name version scope partition-key]
  (kv/get! (:cache ctx) {:k (l2-cache-key ctx rm-name version scope partition-key)}))

(defn l2-entry-bytes
  "Size in bytes of a read model's stored entry, 0 when absent.
   No ^long hint: Clojure allows primitive hints only up to 4 args."
  [ctx rm-name version scope partition-key]
  (if-let [b (l2-entry-raw ctx rm-name version scope partition-key)]
    (alength ^bytes b)
    0))

(defn l2-entry-state
  "Fressian-decoded state of a read model's stored entry, or nil.
   Returns the decoded wrapper — {:data ... :watermark ...} for a partition
   entry, or the manifest for a base key."
  [ctx rm-name version scope partition-key]
  (when-let [b (l2-entry-raw ctx rm-name version scope partition-key)]
    (fressian-util/decode b)))

(defn tick-context-l2-entry
  "The stored tick-execution-contexts entry for one tick.

   get-tick-execution-context projects with {:tags #{[:tick tick-id]}} as
   SCOPE (not :partition-key), so each tick mints its own key space and the
   sheet-id is the partition within it."
  [ctx sheet-id tick-id version]
  (l2-entry-state ctx :sheet/tick-blackboards version
                  {:tags #{[:tick tick-id]}} sheet-id))

(defn tick-context-l2-bytes
  "Size in bytes of one tick's stored execution-context entry."
  [ctx sheet-id tick-id version]
  (l2-entry-bytes ctx :sheet/tick-blackboards version
                  {:tags #{[:tick tick-id]}} sheet-id))

(defn contains-value-key?
  "True when `:value` appears anywhere in x, at any depth. Used to assert that
   a cached blackboard holds metadata only — a top-level check would miss a
   value nested under a per-key entry."
  [x]
  (let [found (volatile! false)]
    (walk/postwalk (fn [node]
                     (when (and (map? node) (contains? node :value))
                       (vreset! found true))
                     node)
                   x)
    @found))

(defn bytes-contain?
  "True when the byte array contains the UTF-8 encoding of `needle`.

   The strongest available proof that a payload is absent from storage: it
   makes no assumption about the stored shape, so it cannot be satisfied by
   moving a value to a different key."
  [^bytes haystack ^String needle]
  (when haystack
    (let [n (.getBytes needle "UTF-8")
          hl (alength haystack)
          nl (alength n)]
      (and (pos? nl)
           (loop [i 0]
             (cond
               (> (+ i nl) hl) false
               (loop [j 0]
                 (cond (= j nl) true
                       (= (aget haystack (+ i j)) (aget n j)) (recur (inc j))
                       :else false)) true
               :else (recur (inc i))))))))

;; =============================================================================
;; Test Context
;; =============================================================================

(defn- delete-dir-recursively
  "Delete a directory and all its contents."
  [^String path]
  (let [f (File. path)]
    (when (.exists f)
      (when (.isDirectory f)
        (doseq [child (.listFiles f)]
          (delete-dir-recursively (.getPath child))))
      (.delete f))))

(defn create-test-context
  "Create a fresh test context with in-memory event store and LMDB cache."
  []
  (rmp/l1-clear!)
  (let [dir (str "/tmp/sheet-test-" (random-uuid))
        event-store (es/start {:conn {:type :in-memory}
                               :event-pubsub nil
                               :logger nil})
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir dir :db-name "test" :map-size (* 8 1024 1024 1024)}))]
    {:event-store event-store
     :cache cache
     :tenant-id #uuid "00000000-0000-0000-0000-000000000000"
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir dir}))

(defn stop-context
  "Stop and clean up test context."
  [ctx]
  (rmp/l1-clear!)
  (when-let [cache (:cache ctx)]
    (kv/stop cache))
  (when-let [event-store (:event-store ctx)]
    (es/stop event-store))
  (when-let [dir (::cache-dir ctx)]
    (delete-dir-recursively dir)))

(defmacro with-test-context
  "Execute body with a fresh test context, cleaning up afterward."
  [[ctx-sym] & body]
  `(let [~ctx-sym (create-test-context)]
     (try
       ~@body
       (finally
         (stop-context ~ctx-sym)))))


(def ^:private checkpointed-poll-interval-ms
  "How often a checkpointed processor looks for new events. A latency knob only:
   delivery semantics do not depend on it."
  25)

(defn- checkpointed-processor?
  "Processors that run with a :processor-name (Grain checkpoints). Production
   runs these through Grain's poller, never through pubsub."
  [proc-name]
  (= "evaluation" (namespace proc-name)))

(defn- start-checkpointed-processor
  "Deliver a checkpointed processor's events the way production does: one poll
   loop per (tenant, processor) handling events strictly one at a time in event
   order (Grain's tenant poller does the same per pair).

   Grain's checkpoint is a gap-free high watermark. Delivering each event on its
   own thread (pubsub) lets a later event checkpoint first, after which
   `process-effect-after` sees the earlier event as already processed and skips
   its effect. A poll loop never has two events of one processor in flight.

   Pubsub served every tenant of the store, so tenants are discovered as they
   appear (a loop is started for each, resuming from its checkpoint). Unlike the
   tenant poller, `start-polling` has no :context, so the base context is merged
   into every handler call here."
  [base-ctx proc-name {:keys [handler-fn topics]}]
  (let [event-store (:event-store base-ctx)
        running (atom true)
        pollers (atom {})
        ensure-pollers!
        (fn []
          (doseq [tenant-id (keys (es/tenants event-store))
                  :when (not (contains? @pollers tenant-id))]
            (locking running
              (when @running
                (swap! pollers assoc tenant-id
                       (tp/start-polling
                        {:event-store event-store
                         :tenant-id tenant-id
                         :topics topics
                         :handler-fn (fn [ctx] (handler-fn (merge base-ctx ctx)))
                         :processor-name proc-name
                         :poll-interval-ms checkpointed-poll-interval-ms}))))))]
    (ensure-pollers!)
    {:running running
     :pollers pollers
     :thread (doto (Thread.
                    (fn []
                      (while @running
                        (try (ensure-pollers!) (catch Throwable _))
                        (Thread/sleep checkpointed-poll-interval-ms))))
               (.setDaemon true)
               (.setName (str "test-tenant-watcher-" (name proc-name)))
               (.start))}))

(defn- stop-checkpointed-processor
  [{:keys [running pollers thread]}]
  (locking running (reset! running false))
  (.join ^Thread thread 2000)
  (doseq [poller (vals @pollers)]
    (tp/stop-polling poller)))

(defn- supervised-call
  [acquire! task]
  (if-let [release! (acquire!)]
    (try (task) (finally (release!)))
    {}))

(defn- supervised-handler
  "Grain calls an effect after its handler returns and may skip it on replay.
   Acquire a separate permit when the effect actually starts."
  [acquire! handler-fn]
  (fn [runtime]
    (let [result (supervised-call acquire! #(handler-fn runtime))]
      (if-let [effect (:result/effect result)]
        (assoc result :result/effect #(supervised-call acquire! effect))
        result))))

(defn start-test-subscriber
  "Start an ordinary Grain subscriber owned by the test context.
   Stopping the subscription can leave already dispatched handlers running."
  [{acquire! :orc/acquire-background! :as ctx} {:keys [topics handler-fn]}]
  (tp/start {:event-pubsub (:event-pubsub ctx)
             :topics topics
             :handler-fn (if acquire! (supervised-handler acquire! handler-fn) handler-fn)
             :context ctx}))

(defn start-test-processors
  "Start the context's configured todo processors.
   Kept separate so recovery tests can tear down and rebuild processors while
   retaining the same strongly consistent event store, cache, and pubsub.

   Checkpointed (`evaluation/*`) processors are polled, as in production;
   every other processor stays on pubsub with no checkpoint.

   `without` (a set of processor names) leaves those processors out, for a test
   that drives one stage itself. The optional namespaces select the consumer's
   processor composition when other components are loaded in the same JVM."
  ([base-ctx] (start-test-processors base-ctx #{}))
  ([{::keys [processor-namespaces] :as base-ctx} without]
  (reduce-kv
   (fn [acc proc-name config]
     (assoc acc proc-name
            (if (checkpointed-processor? proc-name)
              (start-checkpointed-processor base-ctx proc-name config)
              (start-test-subscriber base-ctx config))))
   {}
   (cond->> (apply dissoc @tp/processor-registry* without)
     processor-namespaces (into {} (filter (comp processor-namespaces namespace key)))))))

(defn stop-test-processors! [ctx]
  (doseq [[proc-name processor] (:processors ctx)]
    (if (checkpointed-processor? proc-name)
      (stop-checkpointed-processor processor)
      (tp/stop processor))))

(defn forget-process-work!
  "A thread cannot be killed in-process, so the work a stopped process left
   running is forgotten the way a dead process's would be: it is no longer live
   or leased by this process, it holds no claim on a delegate's child, and its
   leases are no longer renewed."
  []
  (doseq [var-name ["live-work" "queued" "delegate-claims"]]
    (when-let [registry (find-var (symbol "ai.obney.orc.orc-service.core.logic" var-name))]
      (reset! @registry (if (set? @@registry) #{} {}))))
  (doseq [^Thread thread (keys (Thread/getAllStackTraces))
          :when (= "orc-lease-renewer" (.getName thread))]
    (.interrupt thread)))

(defn crash-test-processors!
  "Simulate the death of the process that runs ctx: stop its processors and
   forget its in-flight work. Returns ctx without processors."
  [ctx]
  (stop-test-processors! ctx)
  (forget-process-work!)
  (dissoc ctx :processors))

(def ^:private background-drain-timeout-ms 30000)

(defn- acquire-background-work!
  [supervisor]
  (locking supervisor
    (when (:accepting? @supervisor)
      (let [done (promise)]
        (swap! supervisor update :work conj done)
        #(let [released (deliver done true)]
           (swap! supervisor update :work disj done)
           released)))))

(defn- tracked-background-submitter
  [supervisor]
  (fn [task]
    (if-let [release! (acquire-background-work! supervisor)]
      (future
        (try
          (task)
          (finally
            (release!))))
      (java.util.concurrent.CompletableFuture/completedFuture nil))))

(defn- on-background-stop!
  "Register a local wait under the admission lock. A wait that starts after
   the fence retires immediately. Normal completion unregisters its callback."
  [supervisor retire!]
  (locking supervisor
    (if (:accepting? @supervisor)
      (do (swap! supervisor update :waits conj retire!)
          #(swap! supervisor update :waits disj retire!))
      (do (retire!) nil))))

(defn- fence-background-work!
  [ctx]
  (when-let [supervisor (:orc/background-supervisor ctx)]
    (let [waits (locking supervisor
                  (let [[previous] (swap-vals! supervisor assoc :accepting? false :waits #{})]
                    (:waits previous)))]
      (doseq [retire! waits] (retire!)))))

(defn- drain-background-work!
  [ctx]
  (when-let [background-work (or (some-> ctx :orc/background-supervisor deref :work)
                                 (some-> ctx :orc/background-work deref))]
    (let [deadline (+ (System/currentTimeMillis) background-drain-timeout-ms)]
      (doseq [worker background-work]
        (let [remaining (max 1 (- deadline (System/currentTimeMillis)))
              result (deref worker remaining ::drain-timeout)]
          (when (= ::drain-timeout result)
            (throw (ex-info "Background work did not stop before context teardown"
                            {:timeout-ms background-drain-timeout-ms}))))))))

(defonce ^{:doc "The function that gives an async test context the keys a host gives the
   ontology library to search descriptions, or nil. orc-service does not depend on the
   ontology, so the namespace that does (`ontology-indexes-support`, in the tests)
   registers it on load."}
  ontology-indexes-provider
  (atom nil))

(defn ontology-indexes-default?
  "Whether an async test context defines the learning ontology's description indexes when its
   options do not say. They are defined for the real-LLM runs (`gate` is the value of the
   live-test gate environment variable, `ORC_OPENROUTER_E2E_TESTS`), whose searches read them;
   every other test keeps the context without them, as a description search of such a context
   finds nothing and encoding costs time."
  [gate]
  (= "true" (some-> gate str/trim str/lower-case)))

(defn- ontology-indexes-context
  "The index keys of the registered provider; it is an error to ask for them with none."
  []
  (if-let [provider @ontology-indexes-provider]
    (provider)
    (throw (ex-info "no ontology index provider is registered: require ai.obney.orc.orc-service.ontology-indexes-support"
                    {}))))

(defn create-async-test-context
  "Create a test context with real pubsub and todo processors.
   Events are published and trigger todo processor handlers asynchronously.
   Returns context map with :processors key containing started processors.

   Options:
     :processor-namespaces - set of namespace strings for the processors to start.
                             Defaults to all registered namespaces.
     :count-cache? - wrap the LMDB cache so every put/get is accounted
                     (see l2-stats / l2-write-bytes). The wrapper must be in
                     place BEFORE processors start, since each processor
                     captures the context by value.
     :event-store-conn - Grain event-store connection map. Defaults to an
                         in-memory store; recovery tests use this seam to
                         close and reopen a persistent SQLite store.
     :ontology-indexes? - define the learning ontology's description and family
                          indexes (`ontology-indexes-context`), so a description
                          search finds what the context records. Defaults to
                          `ontology-indexes-default?` of the live-test gate."
  ([] (create-async-test-context {}))
  ([{:keys [count-cache? context event-store-conn processor-namespaces ontology-indexes?]
     :or {ontology-indexes? (ontology-indexes-default? (System/getenv "ORC_OPENROUTER_E2E_TESTS"))}}]
  (rmp/l1-clear!)
  (let [dir (str "/tmp/sheet-async-test-" (random-uuid))
        background-supervisor (atom {:accepting? true :work #{} :waits #{}})
        ps (pubsub/start {:type :core-async
                           :topic-fn :event/type})
        event-store (es/start {:conn (or event-store-conn {:type :in-memory})
                               :event-pubsub ps
                               :logger nil})
        cache (cond-> (kv/start (lmdb/->KV-Store-LMDB {:storage-dir dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
                count-cache? counting-kv)
        base-ctx (merge {:event-store event-store
                         :cache cache
                         :tenant-id #uuid "00000000-0000-0000-0000-000000000000"
                         :event-pubsub ps
                         :command-registry (cp/global-command-registry)
                         :query-registry (qp/global-query-registry)
                         :llm-provider :openrouter
                         :orc/background-supervisor background-supervisor
                         :orc/acquire-background!
                         #(acquire-background-work! background-supervisor)
                         :orc/on-background-stop!
                         #(on-background-stop! background-supervisor %)
                         :orc/submit-background!
                         (tracked-background-submitter background-supervisor)
                         ::cache-dir dir
                         ::processor-namespaces processor-namespaces}
                        (when ontology-indexes? (ontology-indexes-context))
                        context)
        processors (start-test-processors base-ctx)]
    (assoc base-ctx
           :event-pubsub ps
           :processors processors))))

(defn- await-stopped-pollers! [ctx]
  (let [deadline (+ (System/currentTimeMillis) background-drain-timeout-ms)]
    (doseq [[proc-name processor] (:processors ctx)
            :when (checkpointed-processor? proc-name)
            ^Thread thread (cons (:thread processor) (map :thread (vals @(:pollers processor))))]
      (.join thread (long (max 1 (- deadline (System/currentTimeMillis)))))
      (when (.isAlive thread)
        (throw (ex-info "Processor did not stop before context teardown"
                        {:processor proc-name :timeout-ms background-drain-timeout-ms}))))))

(defn start-test-tenant-poller
  "Use Grain's real poller with a fixed set of fixture tenants. The executor
   can report termination before native LMDB reader cleanup runs. Keep its
   idle threads alive until the fixture closes the cache and removes the
   thread-local key. A restart may create several pools for the same cache."
  [{:keys [context tenant-ids] :as config}]
  (let [supervisor (:orc/background-supervisor context)
        tenants (atom #{})
        closed (java.util.concurrent.CompletableFuture.)
        threads (atom [])]
    (when-not (and supervisor (set? tenant-ids))
      (throw (ex-info "Expected an async test context and a set of tenants" {})))
    (let [poller (tp/start-tenant-poller (assoc config :tenant-ids tenants))
          ^java.util.concurrent.ThreadPoolExecutor pool (:pool poller)
          factory (.getThreadFactory pool)]
      (try
        (.setThreadFactory
         pool
         (reify java.util.concurrent.ThreadFactory
           (newThread [_ task]
             (let [worker (.newThread factory
                                      (fn []
                                        (try (.run ^Runnable task)
                                             (finally (.join closed)))))]
               (swap! threads conj worker)
               worker))))
        (swap! supervisor update :poller-readers (fnil conj [])
               {:closed closed :threads threads :pool pool})
        (reset! tenants tenant-ids)
        poller
        (catch Throwable t
          (tp/stop-tenant-poller poller)
          (.complete closed true)
          (throw t))))))

(defn- release-poller-readers! [readers]
  (doseq [{:keys [^java.util.concurrent.CompletableFuture closed]} readers]
    (.complete closed true))
  (let [deadline (+ (System/currentTimeMillis) background-drain-timeout-ms)]
    (doseq [{:keys [threads]} readers
            ^Thread worker @threads]
      (.join worker (long (max 1 (- deadline (System/currentTimeMillis)))))
      (when (.isAlive worker)
        (throw (ex-info "Tenant poller reader did not exit" {:thread (.getName worker)}))))))

(defn stop-async-context
  "Stop and clean up async test context."
  [ctx]
  (fence-background-work! ctx)
  (let [readers (some-> ctx :orc/background-supervisor deref :poller-readers)]
    (try
      (doseq [{:keys [^java.util.concurrent.ExecutorService pool]} readers]
        (when-not (.isTerminated pool)
          (throw (ex-info "Stop the tenant poller before closing its test context" {}))))
      (stop-test-processors! ctx)
      (await-stopped-pollers! ctx)
      (drain-background-work! ctx)
      (when-let [ps (:event-pubsub ctx)]
        (pubsub/stop ps))
      (rmp/l1-clear!)
      (when-let [es (:event-store ctx)]
        (es/stop es))
      (when-let [cache (:cache ctx)]
        (kv/stop cache))
      (when-let [dir (::cache-dir ctx)]
        (delete-dir-recursively dir))
      (when-let [root (::index-root ctx)]
        (delete-dir-recursively (str root)))
      (finally (release-poller-readers! readers)))))

(defmacro with-async-test-context
  "Execute body with an async test context (pubsub + todo processors).
   Cleans up afterward. An optional opts map is passed to
   create-async-test-context (e.g. {:count-cache? true})."
  [[ctx-sym & [opts]] & body]
  `(let [~ctx-sym (create-async-test-context (or ~opts {}))]
     (try
       ~@body
       (finally
         (stop-async-context ~ctx-sym)))))

(defn settle-until!
  "Block until `pred` returns truthy, or the timeout elapses. Returns true if
   the predicate was satisfied.

   Completion processors (trace assembly, result delivery) run in futures off
   the pubsub thread, so a test that accounts for storage must wait for them.
   A fixed sleep either flakes or wastes time; this waits for the actual
   condition and stops as soon as it holds."
  [pred & {:keys [timeout-ms interval-ms] :or {timeout-ms 15000 interval-ms 25}}]
  (let [deadline (+ (System/currentTimeMillis) timeout-ms)]
    (loop []
      (cond
        (pred) true
        (> (System/currentTimeMillis) deadline) false
        :else (do (Thread/sleep interval-ms) (recur))))))

(defn trace-stored?
  "True once the singular execution-trace creation fact exists for `tick-id`.
   Later durable evidence may still produce a distinct trace revision, so
   callers that require a complete trace must also settle on their expected
   evidence (for example, the exact node-trace count).

   Reads directly rather than via read-all-events, which is defined below in
   the byte-accounting section. es/read returns a reducible, not a seq — it
   must be materialized before any seq operation."
  [ctx tick-id]
  (boolean (some #(and (= :sheet/execution-traced (:event/type %))
                       (= tick-id (:trace-id %)))
                 (into [] (es/read (:event-store ctx)
                                   {:tenant-id (:tenant-id ctx)})))))

;; =============================================================================
;; Command/Query Execution
;; =============================================================================

(defn run-command
  "Run a command with the given context and command data.

   Uses command-processor to properly handle:
   - Command execution
   - Event storage (via event-store/append)
   - Error handling

   This is the correct pattern per Grain architecture."
  [ctx command-data]
  (commands/run-command ctx command-data))

(defn apply-events!
  "DEPRECATED: No longer needed - cp/process-command handles event storage.

   Kept for backward compatibility but now just returns result unchanged."
  [_ctx result]
  result)

(defn run-and-apply!
  "Run a command and apply its events to the store.

   Note: Since run-command now uses cp/process-command,
   events are automatically stored. This function exists
   for backward compatibility with existing tests."
  [ctx command-data]
  (run-command ctx command-data))

(defn run-query
  "Run a query with the given context and query data."
  [ctx query-data]
  (let [query-name (:query/name query-data)
        handler-fn (get-in ctx [:query-registry query-name :handler-fn])]
    (if handler-fn
      (handler-fn (assoc ctx :query query-data))
      (throw (ex-info "Unknown query" {:query query-name})))))

;; =============================================================================
;; Event Byte Accounting
;; =============================================================================

(defn event-bytes
  "Serialized size of a single event, in bytes, using grain's Fressian
   write-handlers. Sizes the whole event map (type, tags, timestamp, body)
   — not just the body — to match how the event store persists it."
  ^long [event]
  (let [baos (java.io.ByteArrayOutputStream.)
        writer (fressian/create-writer baos :handlers fressian-util/write-handlers)]
    (.writeObject writer event)
    (.close writer)
    (count (.toByteArray baos))))

(defn read-tick-events
  "All events tagged with the given tick-id, realized into a vector.
   Note this does NOT include events from child ticks (RLM Phase 2 trees,
   delegate nodes) — those carry their own tick-id. Use read-all-events
   when you need the whole run."
  [ctx tick-id]
  (into [] (es/read (:event-store ctx)
                    {:tags #{[:tick tick-id]}
                     :tenant-id (:tenant-id ctx)})))

(defn read-all-events
  "Every event in the store for this tenant, realized into a vector.
   This is the whole-run view: parent tick plus any child ticks spawned
   during it."
  [ctx]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))

(defn install-consumer-code-fixture!
  "Install a callable in a consumer-owned namespace for code-node boundary tests."
  []
  (let [consumer-ns (or (find-ns 'sormo.orc.consumer-code-fixture)
                        (create-ns 'sormo.orc.consumer-code-fixture))]
    (intern consumer-ns 'deterministic-decision
            (fn [{:keys [inputs]}]
              {:decision (str "act:" (:stimulus inputs))}))))

(defn byte-report
  "Per-event-type byte accounting for a collection of events.

   Returns:
     {:total-bytes  <sum over all events>
      :event-count  <n>
      :by-type      {<event-type> {:n <count> :total <bytes> :avg <bytes>}}}

   The :by-type map is what makes a regression legible — it names the event
   type that grew, not just that the total moved."
  [events]
  (let [sized (mapv (fn [e] [(:event/type e) (event-bytes e)]) events)]
    {:total-bytes (reduce + 0 (map second sized))
     :event-count (count sized)
     :by-type (reduce (fn [acc [t b]]
                        (-> acc
                            (update-in [t :n] (fnil inc 0))
                            (update-in [t :total] (fnil + 0) b)))
                      {}
                      sized)}))

(defn- finalize-averages
  [report]
  (update report :by-type
          (fn [m] (reduce-kv (fn [acc t {:keys [n total]}]
                               (assoc acc t {:n n :total total
                                             :avg (long (/ total (max n 1)))}))
                             {} m))))

(defn tick-byte-report
  "byte-report over one tick's events. See read-tick-events for the
   child-tick caveat."
  [ctx tick-id]
  (finalize-averages (byte-report (read-tick-events ctx tick-id))))

(defn run-byte-report
  "byte-report over every event in the store — the whole-run view."
  [ctx]
  (finalize-averages (byte-report (read-all-events ctx))))

(defn bytes-for-type
  "Total bytes attributed to a single event type in a report."
  ^long [report event-type]
  (get-in report [:by-type event-type :total] 0))

(defn- collect-large-strings
  "Every string of at least min-chars appearing anywhere in x, WITH
   repeats. Strings are where LLM payloads live and they do not nest, so
   collecting them avoids the double-counting a general subtree walk would
   produce. Large non-string collections are still covered indirectly —
   they decompose into the strings they contain."
  [x min-chars]
  (let [acc (volatile! [])]
    (walk/postwalk (fn [node]
                     (when (and (string? node) (>= (count node) min-chars))
                       (vswap! acc conj node))
                     node)
                   x)
    @acc))

(defn payload-duplication-report
  "How much of the stored payload mass is the SAME content stored more than
   once, across all the given events.

   This is the measurement that decides whether content-addressed storage
   is worth building: structural de-duplication (removing redundant event
   fields) cannot touch duplication that is semantic — the same document
   re-seeded into several nested ticks.

   Options:
     :min-chars - floor for what counts as a payload (default 512). Small
                  strings are keys, names and statuses; counting them would
                  drown the signal.

   Returns:
     {:payload-bytes    <total bytes of all large-string occurrences>
      :unique-bytes     <bytes if each distinct string were stored once>
      :duplicate-bytes  <payload-bytes minus unique-bytes>
      :ratio            <duplicate-bytes / payload-bytes, 0.0 when none>
      :occurrences      <n large-string occurrences>
      :distinct         <n distinct large strings>}"
  [events & {:keys [min-chars] :or {min-chars 512}}]
  (let [occurrences (mapcat #(collect-large-strings % min-chars) events)
        utf8-len (fn ^long [^String s] (count (.getBytes s "UTF-8")))
        payload-bytes (reduce + 0 (map utf8-len occurrences))
        unique-bytes (reduce + 0 (map utf8-len (distinct occurrences)))
        duplicate-bytes (- payload-bytes unique-bytes)]
    {:payload-bytes payload-bytes
     :unique-bytes unique-bytes
     :duplicate-bytes duplicate-bytes
     :ratio (if (pos? payload-bytes)
              (double (/ duplicate-bytes payload-bytes))
              0.0)
     :occurrences (count occurrences)
     :distinct (count (distinct occurrences))}))

(defn format-byte-report
  "Render a byte-report as a sorted, human-readable table. Handy for
   recording a baseline in a test's output."
  [{:keys [total-bytes event-count by-type]}]
  (let [rows (sort-by (comp - :total val) by-type)]
    (str (format "%-42s %6s %12s %10s%n" "EVENT TYPE" "N" "TOTAL" "AVG")
         (apply str
                (for [[t {:keys [n total avg]}] rows]
                  (format "%-42s %6d %12d %10d%n" (str t) n total avg)))
         (format "%-42s %6d %12d%n" "TOTAL" event-count total-bytes))))

;; =============================================================================
;; Factory Functions - Sheet Commands
;; =============================================================================

(defn make-create-sheet-command
  "Create a create-sheet command with defaults.
   If sheet-id is provided, uses that ID (for deterministic UUIDs)."
  [& opts]
  (apply logic/make-create-sheet-command opts))

(defn make-rename-sheet-command
  "Create a rename-sheet command."
  [sheet-id name]
  {:command/name :sheet/rename-sheet
   :command/id (random-uuid)
   :command/timestamp (time/now)
   :sheet-id sheet-id
   :name name})

(defn make-delete-sheet-command
  "Create a delete-sheet command."
  [sheet-id]
  {:command/name :sheet/delete-sheet
   :command/id (random-uuid)
   :command/timestamp (time/now)
   :sheet-id sheet-id})

;; =============================================================================
;; Factory Functions - Node Commands
;; =============================================================================

(defn make-create-node-command
  "Create a create-node command."
  [sheet-id node-type & opts]
  (apply logic/make-create-node-command sheet-id node-type opts))

(defn make-move-node-command
  "Create a move-node command."
  [sheet-id node-id new-parent-id index]
  {:command/name :sheet/move-node
   :command/id (random-uuid)
   :command/timestamp (time/now)
   :sheet-id sheet-id
   :node-id node-id
   :new-parent-id new-parent-id
   :index index})

(defn make-delete-node-command
  "Create a delete-node command."
  [sheet-id node-id]
  (logic/make-delete-node-command sheet-id node-id))

(defn make-set-node-name-command
  "Create a set-node-name command."
  [sheet-id node-id name]
  (logic/make-set-node-name-command sheet-id node-id name))

(defn make-set-node-instruction-command
  "Create a set-node-instruction command."
  [sheet-id node-id instruction]
  (logic/make-set-node-instruction-command sheet-id node-id instruction))


(defn make-set-node-io-command
  "Create a set-node-io command."
  [sheet-id node-id reads writes]
  (logic/make-set-node-io-command sheet-id node-id reads writes))

(defn make-set-node-executor-command
  "Create a set-node-executor command.
   executor-type: :ai, :code, or :tool
   opts: {:model \"...\", :fn \"...\", :tools [...], :options {...}}"
  [sheet-id node-id executor-type & opts]
  (apply logic/make-set-node-executor-command sheet-id node-id executor-type opts))

(defn make-set-node-retry-command
  "Create a set-node-retry command."
  [sheet-id node-id max-attempts backoff-ms]
  (logic/make-set-node-retry-command sheet-id node-id max-attempts backoff-ms))

(defn make-set-node-check-command
  "Create a set-node-check command."
  [sheet-id node-id check]
  (logic/make-set-node-check-command sheet-id node-id check))

(defn make-set-parallel-config-command
  "Create a set-parallel-config command."
  [sheet-id node-id & opts]
  (apply logic/make-set-parallel-config-command sheet-id node-id opts))

(defn make-set-map-each-config-command
  "Create a set-map-each-config command."
  [sheet-id node-id source-key item-key output-key & opts]
  (apply logic/make-set-map-each-config-command sheet-id node-id source-key item-key output-key opts))

(defn make-set-llm-condition-config-command
  "Create a set-llm-condition-config command."
  [sheet-id node-id instruction reads & opts]
  (apply logic/make-set-llm-condition-config-command sheet-id node-id instruction reads opts))

(defn make-set-repl-researcher-config-command
  "Create a set-repl-researcher-config command."
  [sheet-id node-id instruction reads writes mcp-tools & opts]
  (apply logic/make-set-repl-researcher-config-command sheet-id node-id instruction reads writes mcp-tools opts))

(defn make-set-delegate-config-command
  "Create a set-delegate-config command.
   Delegate nodes execute another sheet with isolated blackboard."
  [sheet-id node-id target-sheet-id & opts]
  (apply logic/make-set-delegate-config-command sheet-id node-id target-sheet-id opts))

;; =============================================================================
;; Factory Functions - Judge Commands
;; =============================================================================

(defn make-declare-judge-command
  "Create a declare-judge command.

   Judge config specifies the judge type and custom criteria:
   {:type :completeness  ;; :grounding, :completeness, :instruction-following, :reasoning, :custom
    :criteria \"Must include X, Y, Z\"
    :weight 0.35
    :sheet-id UUID}  ;; For :custom type only"
  [sheet-id judge-name judge-config]
  (logic/make-declare-judge-command sheet-id judge-name judge-config))

(defn make-revise-judge-command
  "Create a revise-judge command. `judge-config` is the COMPLETE new definition
   (rubric, purposes, model, ...), not a patch."
  [sheet-id judge-name judge-config]
  (logic/make-revise-judge-command sheet-id judge-name judge-config))

(defn make-set-node-judges-command
  "Create a set-node-judges command."
  [sheet-id node-id judges]
  (logic/make-set-node-judges-command sheet-id node-id judges))

;; =============================================================================
;; Factory Functions - Blackboard Commands
;; =============================================================================

(defn make-declare-key-command
  "Create a declare-key command with a Malli schema."
  [sheet-id key schema]
  (logic/make-declare-key-command sheet-id key schema))

(defn make-set-key-value-command
  "Create a set-key-value command."
  [sheet-id key value]
  {:command/name :sheet/set-key-value
   :command/id (random-uuid)
   :command/timestamp (time/now)
   :sheet-id sheet-id
   :key key
   :value value})

(defn make-delete-key-command
  "Create a delete-key command."
  [sheet-id key]
  (logic/make-delete-key-command sheet-id key))

(defn make-set-content-hash-command
  "Create a set-content-hash command."
  [sheet-id content-hash]
  (logic/make-set-content-hash-command sheet-id content-hash))

;; =============================================================================
;; Factory Functions - Execution Commands
;; =============================================================================

(defn make-tick-tree-command
  "Create a tick-tree command."
  [sheet-id & {:keys [tick-id]}]
  (cond-> {:command/name :sheet/tick-tree
           :command/id (random-uuid)
           :command/timestamp (time/now)
           :sheet-id sheet-id}
    tick-id (assoc :tick-id tick-id)))

(defn make-tick-node-command
  "Create a tick-node command."
  [sheet-id node-id & {:keys [tick-id overrides]}]
  (cond-> {:command/name :sheet/tick-node
           :command/id (random-uuid)
           :command/timestamp (time/now)
           :sheet-id sheet-id
           :node-id node-id}
    tick-id (assoc :tick-id tick-id)
    overrides (assoc :overrides overrides)))

;; =============================================================================
;; Factory Functions - Versioning Commands
;; =============================================================================

(defn make-publish-version-command
  "Create a publish-version command."
  [sheet-id & {:keys [description]}]
  (cond-> {:command/name :sheet/publish-version
           :command/id (random-uuid)
           :command/timestamp (time/now)
           :sheet-id sheet-id}
    description (assoc :description description)))

(defn make-revert-to-version-command
  "Create a revert-to-version command."
  [sheet-id version-number]
  {:command/name :sheet/revert-to-version
   :command/id (random-uuid)
   :command/timestamp (time/now)
   :sheet-id sheet-id
   :version-number version-number})

(defn make-restore-stash-command
  "Create a restore-stash command."
  [sheet-id]
  {:command/name :sheet/restore-stash
   :command/id (random-uuid)
   :command/timestamp (time/now)
   :sheet-id sheet-id})

(defn make-set-execution-mode-command
  "Create a set-execution-mode command."
  [sheet-id mode]
  {:command/name :sheet/set-execution-mode
   :command/id (random-uuid)
   :command/timestamp (time/now)
   :sheet-id sheet-id
   :mode mode})

;; =============================================================================
;; Factory Functions - Versioning Queries
;; =============================================================================

(defn make-version-history-query
  "Create a version-history query."
  [sheet-id]
  {:query/name :sheet/version-history
   :sheet-id sheet-id})

(defn make-get-version-query
  "Create a get-version query."
  [sheet-id version-number]
  {:query/name :sheet/get-version
   :sheet-id sheet-id
   :version-number version-number})

(defn make-get-stash-query
  "Create a get-stash query."
  [sheet-id]
  {:query/name :sheet/get-stash
   :sheet-id sheet-id})

;; =============================================================================
;; Assertion Helpers
;; =============================================================================

(defn get-event-type
  "Get the event type from a command result."
  [result]
  (-> result :command-result/events first :event/type))

(defn get-event-body
  "Get the event body from a command result."
  [result]
  (-> result :command-result/events first))

(defn is-anomaly?
  "Check if a result is an anomaly."
  [result]
  (contains? result :cognitect.anomalies/category))

(defn anomaly-category
  "Get the anomaly category from a result."
  [result]
  (:cognitect.anomalies/category result))

;; =============================================================================
;; Factory Functions - Execution Commands
;; =============================================================================

(defn make-execute-version-command
  "Create an execute-version command."
  [sheet-id version-number & {:keys [inputs]}]
  {:command/name :sheet/execute-version
   :command/id (random-uuid)
   :command/timestamp (time/now)
   :sheet-id sheet-id
   :version-number version-number
   :inputs (or inputs {})})

(defn make-batch-execute-command
  "Create a batch-execute command."
  [sheet-id inputs-list & {:keys [version-number]}]
  (cond-> {:command/name :sheet/batch-execute
           :command/id (random-uuid)
           :command/timestamp (time/now)
           :sheet-id sheet-id
           :inputs inputs-list}
    version-number (assoc :version-number version-number)))

;; =============================================================================
;; Factory Functions - Trace Queries
;; =============================================================================

(defn make-get-trace-query
  "Create a get-trace query."
  [trace-id]
  {:query/name :sheet/get-trace
   :trace-id trace-id})

(defn make-get-traces-query
  "Create a get-traces query."
  [sheet-id & {:keys [version-number status node-id since limit]}]
  (cond-> {:query/name :sheet/get-traces
           :sheet-id sheet-id}
    (some? version-number) (assoc :version-number version-number)
    status (assoc :status status)
    node-id (assoc :node-id node-id)
    since (assoc :since since)
    limit (assoc :limit limit)))

(defn make-diff-versions-query
  "Create a diff-versions query."
  [sheet-id from-version to-version]
  {:query/name :sheet/diff-versions
   :sheet-id sheet-id
   :from-version from-version
   :to-version to-version})

(defn make-node-stats-query
  "Create a node-stats query."
  [sheet-id & {:keys [version-number since node-ids]}]
  (cond-> {:query/name :sheet/node-stats
           :sheet-id sheet-id}
    (some? version-number) (assoc :version-number version-number)
    since (assoc :since since)
    (seq node-ids) (assoc :node-ids node-ids)))
