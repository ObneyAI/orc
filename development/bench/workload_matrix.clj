(ns workload-matrix
  "Dedicated JVM only. Pass the prefix created by seed_history.clj."
  (:require [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.execution-family-test]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [clojure.edn :as edn]))

(defn measure [ctx foreign label work]
  (let [original es/read
        calls (atom 0)
        rows (atom 0)
        invalid (atom 0)
        observe (fn [store q]
                  (let [source (original store q)]
                    (if (instance? clojure.lang.IReduceInit source)
                      (reify clojure.lang.IReduceInit
                        (reduce [_ f init]
                          (swap! calls inc)
                          (doseq [query (if (vector? q) q [q])]
                            (when-not (and (= (:tenant-id ctx) (:tenant-id query))
                                           (some query [:tags :types :after :limit]))
                              (swap! invalid inc)))
                          (reduce (fn [a e]
                                    (swap! rows inc)
                                    (when (= foreign (:sheet-id e)) (swap! invalid inc))
                                    (f a e)) init source)))
                      source)))
        _ (h/l2-reset-stats! ctx)
        start (System/nanoTime)
        result (with-redefs [es/read observe] (work))]
    (prn :matrix label :ms (/ (- (System/nanoTime) start) 1e6)
         :calls @calls :rows @rows :invalid @invalid
         (select-keys (h/l2-stats ctx) [:get-bytes :put-bytes]))
    (assert (zero? @invalid))
    (let [[max-calls max-rows] (case label
                                (:seq :warm :large) [110 160]
                                (:map :delegate) [250 400]
                                :concurrent [500 750]
                                (:history :repeat :reopen) [200 500])]
      (assert (<= @calls max-calls) [label @calls])
      (assert (<= @rows max-rows) [label @rows]))
    result))

(defn build [ctx]
  (let [make (fn [name node]
               (sheet/build-workflow! ctx
                 (sheet/workflow name
                   (sheet/blackboard {:request :string :mid :string :answer :string
                                      :items [:vector :string] :item :string :result :string
                                      :results [:vector [:map {:closed true} [:result :string]]]})
                   node)))
        code (fn [name reads writes]
               (sheet/code name :fn (str "ai.obney.orc.orc-service.execution-family-test/" name)
                 :reads reads :writes writes))
        child (make "child" (code "inner" [:mid] [:answer]))]
    {:seq (make "linear" (sheet/sequence "root" (code "one" [:request] [:mid]) (code "two" [:mid] [:answer])))
     :large (make "large" (sheet/sequence "root" (code "big" [] [:mid]) (code "measure" [:mid] [:answer])))
     :delegate (make "parent" (sheet/sequence "root" (code "one" [:request] [:mid])
                                (sheet/delegate "del" :target-sheet-id child :reads [:mid] :writes [:answer])))
     :map (make "mapped" (sheet/map-each "each" :from :items :as :item :into :results :parallel 2
                           (code "per-item" [:item] [:result])))}))

(defn execute [ctx ids kind x]
  (let [inputs (case kind :map {:items ["a" "b" "c"]} :large {} {:request x})
        r (sheet/execute ctx (ids kind) inputs :timeout-ms 60000)
        tid (:trace-id r)]
    (assert (= :success (:status r)) (pr-str (dissoc r :outputs)))
    (assert (case kind
              :map (= [{:result "item:a"} {:result "item:b"} {:result "item:c"}] (get-in r [:outputs :results]))
              (= (case kind :large "204800" :delegate (str "inner:one:" x) :seq (str "two:one:" x))
                 (get-in r [:outputs :answer]))))
    (assert (h/settle-until! #(seq (get-in (h/run-query ctx (h/make-get-trace-query tid))
                                           [:query/result :trace :node-traces]))))
    tid))

(defn inspect-history [ctx tids sid]
  (let [page (:query/result (h/run-query ctx {:query/name :sheet/runs-screen :limit 2}))]
    (assert (= 2 (count (:traces page))))
    (assert (every? #(and (uuid? (:trace-id %)) (= "linear" (:sheet-name %))) (:traces page)))
    (let [local (:query/result (h/run-query ctx {:query/name :sheet/get-traces :sheet-id sid :limit 2}))]
      (assert (= (mapv :trace-id (:traces page)) (mapv :trace-id (:traces local))))
      (assert (<= 25 (:total local) (:total page))))
    (doseq [[kind tid] tids]
      (let [family (sheet/get-execution-family ctx tid)]
        (prn :family kind (mapv :node-name family))
        (assert (= (case kind :seq ["one" "two"] :large ["big" "measure"] :delegate ["one" "inner" "del" "root"] :map ["per-item" "per-item" "per-item" "each"]) (mapv :node-name family)))
        (when (= kind :large)
          (assert (= (apply str (repeat 204800 \x))
                     (get-in (first family) [:outputs :mid])
                     (get-in (second family) [:inputs :mid]))))))
    (mapv :trace-id (:traces page))))

(defn exercise [prefix]
  (let [{:keys [tenant foreign pg-port] :as info} (edn/read-string (slurp (str prefix ".edn")))
        _ (assert (= pg-port (System/getenv "ORC_TEST_PG_PORT")))
        _ (when pg-port (require 'ai.obney.grain.event-store-postgres-v3.interface))
        opts {:context {:tenant-id tenant} :count-cache? true
              :event-store-conn (if pg-port
                                  {:type :postgres :server-name "127.0.0.1" :port-number pg-port
                                   :database-name "orc" :username "orc" :password (System/getenv "ORC_TEST_PG_PASSWORD")}
                                  {:type :sqlite :maximum-pool-size 5 :database-file (str prefix ".sqlite")})}
        _ (prn :history (:count info))
        [tids sid page]
        (h/with-async-test-context [ctx opts]
          (let [ids (build ctx)
                run (fn [k x] (execute ctx ids k x))
                tids (into {} (for [k [:seq :map :delegate :large]]
                                [k (measure ctx foreign k #(run k "first"))]))]
            (dotimes [i 20] (measure ctx foreign :warm #(run :seq (str i))))
            (let [batch (measure ctx foreign :concurrent
                          #(mapv deref (mapv (fn [i] (future (run :seq (str i)))) (range 4))))]
              (assert (= 4 (count (set batch)))))
            (doseq [[kind tid] tids]
              (let [events (h/read-tick-events ctx tid)]
                (prn :events kind (count events))
                (assert (= 1 (count (filter #(= :sheet/execution-traced (:event/type %)) events))))))
            (let [history #(inspect-history ctx tids (:seq ids))
                  page (measure ctx foreign :history history)]
              (assert (= page (measure ctx foreign :repeat history)))
              [tids (:seq ids) page])))]
    (h/with-async-test-context [ctx opts]
      (assert (= page (measure ctx foreign :reopen #(inspect-history ctx tids sid)))))))

(try (exercise (first *command-line-args*)) (System/exit 0)
     (catch Throwable e (.printStackTrace e) (System/exit 1)))
