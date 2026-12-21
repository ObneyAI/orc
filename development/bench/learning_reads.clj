(ns learning-reads
  "Exercise cross-workflow evidence in a disposable local store. The same
   script runs against the pre-change checkout with --control."
  (:require [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-sqlite-v3.interface]))

(defn legacy-completion [i target?]
  (let [sheet (random-uuid)
        tick (random-uuid)
        node (random-uuid)]
    (es/->event
      {:type :sheet/node-execution-completed
       :tags (cond-> #{[:sheet sheet]}
               (or (not target?) (not (zero? (mod i 16))))
               (conj [:tick tick] [:node node]))
       :body {:sheet-id sheet :node-id node :tick-id tick
              :node-type (if target? :repl-researcher :leaf)
              :status :success :duration-ms i
              :inputs {:question "earlier question"} :writes {:answer (str "old " i)}
              :raw-response (apply str (repeat 4096 "a"))}})))

(defn seed! [ctx indexes target?]
  (doseq [batch (partition-all 128 indexes)]
    (let [result (es/append (:event-store ctx)
                            {:tenant-id (:tenant-id ctx)
                             :events (mapv #(legacy-completion % target?) batch)})]
      (assert (not (:cognitect.anomalies/category result)) result))))

(defn position [{:keys [event-store tenant-id]}]
  (:event/id (first (into [] (es/read event-store {:tenant-id tenant-id :reverse? true :limit 1})))))

(defn probe [ctx phase size control?]
  (let [stats (atom {:requests 0 :rows 0 :completion-rows 0 :unrestricted 0 :broad-completions 0})
        read! es/read
        capture (fn [store q]
                  (let [source (read! store q)
                        queries (if (vector? q) q [q])]
                    (assert (every? #(= (:tenant-id ctx) (:tenant-id %)) queries))
                    (swap! stats update :requests inc)
                    (doseq [query queries]
                      (when-not (or (:tags query) (:after query) (:limit query))
                        (when-not (seq (:types query)) (swap! stats update :unrestricted inc))
                        (when (contains? (:types query) :sheet/node-execution-completed)
                          (swap! stats update :broad-completions inc))))
                    (if (instance? clojure.lang.IReduceInit source)
                      (reify clojure.lang.IReduceInit
                        (reduce [_ f initial]
                          (reduce (fn [acc event]
                                    (swap! stats update :rows inc)
                                    (when (= :sheet/node-execution-completed (:event/type event))
                                      (swap! stats update :completion-rows inc))
                                    (f acc event))
                                  initial source)))
                      source)))
        before (position ctx)
        _ (h/l2-reset-stats! ctx)
        result (with-redefs [es/read capture]
                 (processors/gather-learning-evidence ctx :node-type :repl-researcher))
        stats (merge @stats (select-keys (h/l2-stats ctx) [:put-bytes :get-bytes]))
        facts (:recent-events result)]
    (prn :learning phase size stats)
    (assert (and (uuid? before) (= before (position ctx))))
    (assert (= (range size) (map :duration-ms facts)))
    (assert (every? #(and (= 4096 (:raw-response-chars %))
                          (not-any? (partial contains? %) [:raw-response :writes])) facts))
    (when-not control?
      (let [baseline (::processors/aggregate (meta result))]
        (assert (= size (:success-count baseline)))
        (assert (= (reduce + (range size)) (:total-duration baseline)))
        (assert (= (take-last 100 (range size)) (map :duration-ms (:executions baseline)))))
      (assert (zero? (:unrestricted stats)))
      (when (= phase :cold)
        (assert (< (* 10 (:put-bytes stats)) (* 4096 (+ size 8192)))
                "Cold cache writes should cost less than 10% of fixture response bytes"))
      (when (#{:warm :reopen} phase) (assert (zero? (:put-bytes stats))))
      (when-not (= phase :cold)
        (assert (zero? (:broad-completions stats)))
        (assert (<= (:completion-rows stats) (+ size (if (= :tail phase) 2 0))))))))

(defn exercise []
  (let [port (System/getenv "ORC_TEST_PG_PORT")
        control? (= "--control" (first *command-line-args*))]
    (when port (require 'ai.obney.grain.event-store-postgres-v3.interface))
    (h/with-async-test-context
      [ctx {:processor-namespaces #{} :count-cache? true
            :context {:tenant-id (random-uuid)}
            :event-store-conn (if port
                                {:type :postgres :server-name "127.0.0.1" :port-number port
                                 :database-name "orc" :username "orc"
                                 :password (System/getenv "ORC_TEST_PG_PASSWORD")}
                                {:type :sqlite :maximum-pool-size 1
                                 :database-file (str (System/getProperty "java.io.tmpdir")
                                                     "/learning-" (random-uuid) ".sqlite")})}]
      (seed! ctx (range 8192) false)
      (seed! ctx (range 128) true)
      (probe ctx :cold 128 control?)
      (probe ctx :warm 128 control?)
      (rmp/l1-clear!)
      (probe ctx :reopen 128 control?)
      (seed! ctx [9000] false)
      (seed! ctx [128] true)
      (probe ctx :tail 129 control?))))

(try (exercise) (System/exit 0)
     (catch Throwable e (.printStackTrace e) (System/exit 1)))
