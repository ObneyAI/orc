(ns grain-reads
  "Run in a dedicated JVM. Count public reads, tenant heads and records
   consumed by conditional append predicates separately."
  (:require [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.running-retick-test :as counter]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [taoensso.nippy :as nippy]))

(defn allocated []
  (let [bean (java.lang.management.ManagementFactory/getThreadMXBean)]
    (when (and (instance? com.sun.management.ThreadMXBean bean)
               (.isThreadAllocatedMemoryEnabled ^com.sun.management.ThreadMXBean bean))
      (.getTotalThreadAllocatedBytes ^com.sun.management.ThreadMXBean bean))))

(defn gc-count []
  (reduce + (map #(.getCollectionCount %) (java.lang.management.ManagementFactory/getGarbageCollectorMXBeans))))

(defn encoded-size [event]
  (alength (nippy/freeze event {:compressor nil})))

(defn payload-stats
  "An uncompressed Nippy estimate of the returned event maps. This opt-in
   measurement runs separately from timing and allocation samples."
  [events stored]
  (let [sizes (mapv (fn [[_ [event n]]] [(encoded-size event) n]) events)
        bytes (reduce (fn [acc event]
                        (update acc (:event/type event) (fnil + 0) (encoded-size event)))
                      {} stored)]
    {:domain-bytes (reduce + (vals (dissoc bytes :grain/tx)))
     :marker-bytes (:grain/tx bytes 0)
     :trace-bytes (+ (:sheet/execution-traced bytes 0) (:sheet/execution-trace-refreshed bytes 0))
     :unique-records (count events)
     :unique-bytes (reduce + (map first sizes))
     :returned-bytes (reduce + (map (fn [[size n]] (* size n)) sizes))}))

(defn reader [read! tenant reads rows unscoped payloads]
  (fn [store q]
    (let [source (read! store q)]
      (if (instance? clojure.lang.IReduceInit source)
        (reify clojure.lang.IReduceInit
          (reduce [_ f initial]
            (swap! reads inc)
            (doseq [query (if (vector? q) q [q])]
              (when-not (and (= tenant (:tenant-id query))
                             (or (seq (:tags query)) (:after query) (:limit query)))
                (swap! unscoped inc)))
            (reduce (fn [a e]
                      (swap! rows inc)
                      (when payloads
                        (swap! payloads update (:event/id e)
                               (fn [[_ n]] [e (inc (or n 0))])))
                      (f a e))
                    initial source)))
        source))))

(defn build-counter! [ctx n]
  (let [wf (sheet/workflow (str "audit-" n)
             (sheet/blackboard {:counter :string})
             (apply sheet/sequence "main"
                    (for [i (range n)]
                      (sheet/code (str "c" i)
                        :fn "ai.obney.orc.orc-service.running-retick-test/increment-counter"
                        :writes [:counter]))))
        id (sheet/build-workflow! ctx wf)]
    id))

(defn run-size [ctx n]
  (reset! counter/tick-counter 0)
  (let [id (build-counter! ctx n)
        store (:event-store ctx)
        tenant (:tenant-id ctx)
        boundary (:event/id (first (into [] (es/read store {:tenant-id tenant :reverse? true :limit 1}))))
        _ (assert (uuid? boundary))
        reads (atom 0)
        heads (atom 0)
        head-var (ns-resolve 'ai.obney.grain.event-store-v3.interface 'head)
        head (some-> head-var deref)
        rows (atom 0)
        unscoped (atom 0)
        payloads (when (= "1" (System/getenv "ORC_PROFILE_READ_BYTES")) (atom {}))
        _ (h/l2-reset-stats! ctx)
        published (promise)
        append! es/append
        appends (atom 0)
        rejected (atom 0)
        conditional (atom 0)
        guard-rows (atom 0)
        count-predicate (fn [predicate]
                          (fn [history]
                            (swap! conditional inc)
                            (predicate (eduction (map (fn [event]
                                                        (swap! guard-rows inc)
                                                        event))
                                                 history))))
        observe-append (fn [store args]
                         (let [result (append! store
                                               (cond-> args
                                                 (get-in args [:cas :predicate-fn])
                                                 (update-in [:cas :predicate-fn] count-predicate)))]
                           (swap! (if (:cognitect.anomalies/category result) rejected appends) inc)
                           (when-not (:cognitect.anomalies/category result)
                             (doseq [e (:events args)]
                               (when (and (= id (:sheet-id e))
                                          (#{:sheet/execution-traced :sheet/execution-trace-refreshed}
                                           (:event/type e))
                                          (= (inc n) (count (:node-traces e))))
                                 (deliver published (:trace-id e)))))
                           result))
        [result metrics]
        (with-redefs-fn
          (cond-> {#'es/read (reader es/read tenant reads rows unscoped payloads)
                   #'es/append observe-append}
            head-var (assoc head-var (fn [source tenant-id]
                                       (assert (= tenant tenant-id))
                                       (swap! heads inc)
                                       (head source tenant-id))))
          #(let [gc (gc-count)
                before (allocated)
                start (System/nanoTime)
                r (sheet/execute ctx id {} :timeout-ms 60000)
                elapsed (- (System/nanoTime) start)
                bytes (when before (- (allocated) before))
                collections (- (gc-count) gc)]
            (assert (= :success (:status r)) (select-keys r [:status :error]))
            (assert (= (:trace-id r) (deref published 15000 ::timeout))
                    "The benchmark never observed a successful complete trace append")
            (Thread/sleep 600)
            [r {:execute-ms (/ elapsed 1e6) :allocated-bytes bytes :collections collections}]))
        tid (:trace-id result)
        cache (select-keys (h/l2-stats ctx) [:get-count :put-count :get-bytes :put-bytes])
        events (h/read-tick-events ctx tid)
        stored (into [] (es/read store {:tenant-id tenant :after boundary}))
        kinds (frequencies (map :event/type stored))
        markers (get kinds :grain/tx 0)
        revisions (get kinds :sheet/execution-trace-refreshed 0)]
    (assert (= n @counter/tick-counter))
    (assert (= (str n) (get-in result [:outputs :counter])))
    (assert (h/settle-until!
             #(= (inc n) (count (get-in (h/run-query ctx (h/make-get-trace-query tid))
                                         [:query/result :trace :node-traces])))))
    (let [sample (merge (if payloads (assoc (payload-stats @payloads stored) :cache cache) metrics)
                        {:steps n :events (count events)
                         :domain-events (- (count stored) markers)
                         :transaction-markers markers :appends @appends
                         :conditional-appends @conditional :guard-rows @guard-rows
                         :refused-appends @rejected :trace-revisions revisions
                         :reads @reads :head-checks @heads :records @rows :unscoped @unscoped})]
      (prn :measurement sample)
      (when (= "1" (System/getenv "ORC_CHECK_READ_BUDGETS"))
        (assert (and (pos? @reads) (pos? @rows)) sample)
        (assert (pos? (:conditional-appends sample 0)) sample)
        (assert (<= 0 (:guard-rows sample -1) (+ 64 n)) sample)
        (assert (zero? @rejected) sample)
        (assert (zero? revisions) sample)
        (assert (= @appends (+ 3 (* 2 n))) sample)
        (assert (<= @reads (+ 64 (* 6 n))) sample)
        (assert (<= @rows (+ 64 (* 10 n))) sample)
        (when payloads
          (assert (<= (:returned-bytes sample)
                      (+ 100000 (* 10000 n))) sample))))
    (assert (zero? @unscoped))
    (assert (= 1 (get kinds :sheet/execution-traced)))
    (assert (= @appends markers))
    (assert (= (count stored) (+ (count events) markers)))
    (assert (= (count events) (+ 4 (* 3 n) revisions)))))

(defn heap-after-collection []
  (System/gc)
  (.getUsed (.getHeapMemoryUsage (java.lang.management.ManagementFactory/getMemoryMXBean))))

(defn steady-sample
  "Execute without read interception. Observe the complete trace after the
   timed region and require exactly one invocation of each workflow step."
  [ctx id steps]
  (reset! counter/tick-counter 0)
  (let [collections (gc-count)
        before (allocated)
        start (System/nanoTime)
        result (sheet/execute ctx id {} :timeout-ms 60000)
        elapsed (- (System/nanoTime) start)
        bytes (when before (- (allocated) before))
        cycles (- (gc-count) collections)
        tid (:trace-id result)]
    (assert (= :success (:status result)) (select-keys result [:status :error]))
    (assert (= (str steps) (get-in result [:outputs :counter])))
    (assert (= steps @counter/tick-counter))
    (assert (h/settle-until!
             #(= (inc steps) (count (get-in (h/run-query ctx (h/make-get-trace-query tid))
                                             [:query/result :trace :node-traces])))
             :timeout-ms 15000))
    {:execute-ms (/ elapsed 1e6) :allocated-bytes bytes :collections cycles}))

(defn steady-state [ctx steps repeats]
  (assert (and (pos-int? steps) (pos-int? repeats)))
  (let [id (build-counter! ctx steps)
        run! #(steady-sample ctx id steps)
        percentile (fn [xs p] (nth (sort xs) (dec (long (Math/ceil (* p (count xs)))))))]
    (dotimes [_ 3] (run!))
    (let [heap (heap-after-collection)
          samples (mapv (fn [i]
                          (let [sample (run!)]
                            (prn :sample i sample)
                            sample))
                        (range repeats))
          later (heap-after-collection)
          elapsed (mapv :execute-ms samples)
          sizes (keep :allocated-bytes samples)]
      (prn :warm {:steps steps :samples repeats
                  :p50-ms (percentile elapsed 0.5) :p95-ms (percentile elapsed 0.95)
                  :p50-allocated-bytes (when (seq sizes) (percentile sizes 0.5))
                  :collections (reduce + (map :collections samples))
                  :heap-before heap :heap-after later}))))

(defn measure []
  (let [port (System/getenv "ORC_TEST_PG_PORT")]
    (when port (require 'ai.obney.grain.event-store-postgres-v3.interface))
    (h/with-async-test-context
      [ctx {:context {:tenant-id (random-uuid)}
            :count-cache? (and (not= "--steady" (first *command-line-args*))
                               (= "1" (System/getenv "ORC_PROFILE_READ_BYTES")))
            :event-store-conn (if port
                                {:type :postgres :server-name "127.0.0.1" :port-number port
                                 :database-name "orc" :username "orc"
                                 :password (System/getenv "ORC_TEST_PG_PASSWORD")}
                                {:type :sqlite :maximum-pool-size 3
                                 :database-file (str (System/getProperty "java.io.tmpdir")
                                                     "/orc-" (random-uuid) ".sqlite")})}]
      (if (= "--steady" (first *command-line-args*))
        (apply steady-state ctx (map parse-long (rest *command-line-args*)))
        (doseq [n (if (seq *command-line-args*) (map parse-long *command-line-args*) [4 16 32 32 64 128])]
          (assert (pos-int? n))
          (run-size ctx n))))))

(try (measure) (System/exit 0)
     (catch Throwable e (.printStackTrace e) (System/exit 1)))
