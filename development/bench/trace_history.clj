(ns trace-history
  "Exercise real trace commands and pages across three JVMs with disposable stores."
  (:require [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [clojure.edn :as edn]
            [clojure.java.io :as io]))

(defn command! [ctx cmd]
  (let [result (h/run-command ctx cmd)]
    (assert (= 1 (count (:command-result/events result))) (pr-str result))))

(defn query [ctx q]
  (let [result (h/run-query ctx q)]
    (assert (:query/result result) (pr-str result))
    (:query/result result)))

(defn connection [prefix]
  (if-let [pg-port (System/getenv "ORC_TEST_PG_PORT")]
    {:type :postgres :server-name "127.0.0.1" :port-number pg-port
     :database-name "orc" :username "orc" :password (System/getenv "ORC_TEST_PG_PASSWORD")}
    {:type :sqlite :database-file (str prefix ".sqlite") :maximum-pool-size 3}))

(defn event-ids [ctx]
  (into [] (map :event/id) (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))

(defn trace-command [{:keys [sheets nodes ids instance]} i refresh?]
  (let [id (ids i)
        side (mod i 2)
        parent? (zero? side)
        root (if parent? id (ids (dec i)))
        last-parent? (= i (- (count ids) 2))
        status (if (and parent? (= (mod i 4) 2)) :failure :success)
        time (str (java.time.Instant/ofEpochSecond (+ 1750000000 i)))
        row {:node-id (nodes side) :trace-instance-id (if last-parent? instance (random-uuid))
             :node-name "work" :path ["work"] :exec-context {} :node-type :leaf
             :status (if (and last-parent? (not refresh?)) :unknown :success)
             :started-at time :completed-at (when (or refresh? (not last-parent?)) time)}]
    (cond-> {:command/name (if refresh? :sheet/refresh-execution-trace :sheet/store-execution-trace)
             :command/id (random-uuid) :command/timestamp (java.time.OffsetDateTime/now)
             :trace-id id :sheet-id (sheets side) :root-trace-id root
             :child-trace-ids (if parent? [(ids (inc i))] [])
             :started-at time :completed-at time :duration-ms 0 :status status
             :version-number (inc (mod i 4)) :source-event-count (if refresh? 5 4)
             :input-snapshot {} :output-snapshot {} :node-traces [row]}
      (not parent?) (assoc :parent-trace-id root))))

(defn observe [ctx stage work]
  (let [read! es/read
        state rmp/state
        decoded (volatile! [])
        calls (volatile! 0)
        rows (volatile! 0)
        traces (volatile! 0)
        _ (h/l2-reset-stats! ctx)
        start (System/nanoTime)
        result (with-redefs [rmp/state (fn [session model id & args]
                                         (when (= :sheet/trace-details model) (vswap! decoded conj id))
                                         (state session model id (first args)))
                             es/read (fn [store arg]
                                       (doseq [q (if (vector? arg) arg [arg])]
                                         (assert (= (:tenant-id ctx) (:tenant-id q)))
                                         (assert (or (seq (:tags q)) (seq (:types q)) (:after q)) (pr-str q)))
                                       (vswap! calls inc)
                                       (let [events (read! store arg)]
                                         (assert (nil? (:cognitect.anomalies/category events)))
                                         (eduction (map (fn [e]
                                                          (vswap! rows inc)
                                                          (when (#{:sheet/execution-traced :sheet/execution-trace-refreshed}
                                                                 (:event/type e))
                                                            (vswap! traces inc))
                                                          e)) events)))]
                 (work))
        cache (select-keys (h/l2-stats ctx) [:get-count :get-bytes :put-bytes])]
    (when (#{:cold-sheet :warm-sheet :durable-sheet :refresh-sheet :settled-sheet :version} stage)
      (assert (= 1 (count @decoded)) [stage (count @decoded)])
      (assert (= (first @decoded) (get-in result [:traces 0 :trace-id]))))
    (when (#{:warm-sheet :version :durable-sheet :warm-catalog :settled-sheet} stage)
      (assert (zero? @calls) [stage :event-reads @calls]))
    (prn :history stage :calls @calls :rows @rows :traces @traces :details (count @decoded)
         :ms (/ (- (System/nanoTime) start) 1e6) :cache cache)
    [result @traces]))

(defn check! [ctx {:keys [sheets nodes ids] :as fixture} candidate? revised?]
  (let [n (count ids)
        parent (ids (- n 2))
        history #(query ctx {:query/name :sheet/get-traces :sheet-id (first sheets)
                             :version-number 3 :status :failure :node-id (first nodes) :limit 1})
        page #(query ctx {:query/name :sheet/runs-screen :limit 2})
        family #(query ctx {:query/name :sheet/get-trace-family :trace-id (last ids)})
        review (fn [label f expected]
                 (if candidate?
                   (let [[data traces] (observe ctx label f)]
                     (assert (= expected traces) [label expected traces])
                     data)
                   (f)))
        check-page (fn [p updated?]
                     (assert (= (quot n 4) (:total p)))
                     (assert (= [parent] (mapv :trace-id (:traces p))))
                     (assert (= (if updated? :success :unknown)
                                (get-in p [:traces 0 :node-traces 0 :status]))))]
    (check-page (review :cold-sheet history (quot n 2)) revised?)
    (when candidate?
      (check-page (review :warm-sheet history 0) false)
      (check-page (review :version
                          #(query ctx {:query/name :sheet/get-traces :sheet-id (first sheets)
                                       :version-number 3 :limit 1}) 0) false)
      (rmp/l1-clear!)
      (check-page (review :durable-sheet history 0) false))
    (let [runs (review :cold-catalog page n)]
      (assert (= n (:total runs)))
      (assert (= [(last ids) parent] (mapv :trace-id (:traces runs))))
      (assert (= ["child" "parent"] (mapv :sheet-name (:traces runs)))))
    (when candidate?
      (assert (= n (:total (review :warm-catalog page 0))))
      (assert (= [parent (last ids)] (mapv :trace-id (:traces (review :family family 1)))))
      (command! ctx (trace-command fixture (- n 2) true))
      (check-page (review :refresh-sheet history 1) true)
      (assert (= n (:total (review :refresh-catalog page 1))))
      (check-page (review :settled-sheet history 0) true))))

(defn exercise [mode prefix]
  (let [create? (= mode "write")
        upgrade? (= mode "upgrade")
        path (str prefix ".edn")
        n (parse-long (or (System/getenv "ORC_REPLAY_TRACES") "4096"))
        _ (assert (and (pos? n) (zero? (mod n 4))))
        _ (assert (#{"write" "upgrade" "rollback"} mode))
        fixture (if create?
                  {:tenant (random-uuid) :sheets [(random-uuid) (random-uuid)]
                   :nodes [(random-uuid) (random-uuid)] :instance (random-uuid)
                   :ids (vec (repeatedly n random-uuid))}
                  (edn/read-string (slurp path)))]
    (when create? (assert (not-any? #(.exists (io/file %)) [path (str prefix ".sqlite")])))
    (when (System/getenv "ORC_TEST_PG_PORT") (require 'ai.obney.grain.event-store-postgres-v3.interface))
    (println :runtime mode (str (io/resource "ai/obney/orc/orc_service/core/read_models.clj")))
    (h/with-async-test-context [ctx {:context {:tenant-id (:tenant fixture)}
                                     :processor-namespaces #{} :count-cache? upgrade?
                                     :event-store-conn (connection prefix)}]
      (if create?
        (do
          (doseq [[id label] (map vector (:sheets fixture) ["parent" "child"])]
            (command! ctx (h/make-create-sheet-command :sheet-id id :name label)))
          (dotimes [i n] (command! ctx (trace-command fixture i false))))
        (assert (= (:events fixture) (event-ids ctx))))
      (let [before (event-ids ctx)]
        (check! ctx fixture upgrade? (= mode "rollback"))
        (let [after (event-ids ctx)]
          (assert (= before (subvec after 0 (count before))))
          (assert (= (if upgrade? 2 0) (- (count after) (count before))))
          (when (or create? upgrade?)
            (spit path (pr-str (assoc fixture :events after))))
          (prn :verified-history mode :traces n :events (count after)))))))

(try (apply exercise *command-line-args*) (System/exit 0)
     (catch Throwable e (.printStackTrace e) (System/exit 1)))
