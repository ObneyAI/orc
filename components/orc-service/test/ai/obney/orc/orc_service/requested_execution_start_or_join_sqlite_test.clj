(ns ai.obney.orc.orc-service.requested-execution-start-or-join-sqlite-test
  "SQLite multi-context proof for EV-4R requested execution identity."
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.orc-service.core.queries]
            [ai.obney.orc.orc-service.core.todo-processors]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def sqlite-effect-count (atom 0))
(def sqlite-leaf-entered (atom nil))
(def sqlite-release-leaf (atom nil))

(defn sqlite-visible-effect [{:keys [inputs]}]
  (swap! sqlite-effect-count inc)
  (deliver @sqlite-leaf-entered true)
  (deref @sqlite-release-leaf 5000 ::release-timeout)
  {:output (str (:input inputs) "-sqlite")})

(defn- delete-tree! [path]
  (let [file (io/file path)]
    (when (.exists file)
      (when (.isDirectory file)
        (doseq [child (.listFiles file)]
          (delete-tree! (.getPath child))))
      (.delete file))))

(defmacro with-sqlite-contexts [[ctx-a ctx-b] & body]
  `(let [db-file# (str "/tmp/ev4r-sqlite-" (random-uuid) ".db")
         cache-dir# (str "/tmp/ev4r-sqlite-cache-" (random-uuid))
         ps# (pubsub/start {:type :core-async :topic-fn :event/type})
         store-a# (es/start {:conn {:type :sqlite :database-file db-file#
                                    :maximum-pool-size 4}
                             :event-pubsub ps#})
         store-b# (es/start {:conn {:type :sqlite :database-file db-file#
                                    :maximum-pool-size 4}
                             :event-pubsub ps#})
         cache# (kv/start (lmdb/->KV-Store-LMDB
                           {:storage-dir cache-dir# :db-name "test"}))
         base# {:cache cache#
                :tenant-id #uuid "00000000-0000-0000-0000-000000000000"
                :event-pubsub ps#
                :command-registry (cp/global-command-registry)
                :query-registry (qp/global-query-registry)}
         ~ctx-a (assoc base# :event-store store-a#)
         ~ctx-b (assoc base# :event-store store-b#)
         processors# (reduce-kv
                      (fn [acc# proc-name# proc-def#]
                        (assoc acc# proc-name#
                               (tp/start {:event-pubsub ps#
                                          :topics (:topics proc-def#)
                                          :handler-fn (:handler-fn proc-def#)
                                          :context ~ctx-a})))
                      {}
                      @tp/processor-registry*)]
     (try
       ~@body
       (finally
         (doseq [[_# processor#] processors#] (tp/stop processor#))
         (pubsub/stop ps#)
         (rmp/l1-clear!)
         (kv/stop cache#)
         (es/stop store-b#)
         (es/stop store-a#)
         (delete-tree! cache-dir#)
         (doseq [suffix# ["" "-wal" "-shm"]]
           (io/delete-file (str db-file# suffix#) true))))))

(defn- publish-workflow! [ctx]
  (let [workflow (orc/workflow "ev4r/sqlite-multi-context"
                   (orc/blackboard {:input :string :output :string})
                   (orc/code "one sqlite-visible effect"
                     :fn "ai.obney.orc.orc-service.requested-execution-start-or-join-sqlite-test/sqlite-visible-effect"
                     :reads [:input]
                     :writes [:output]))
        sheet-id (orc/build-workflow! ctx workflow)]
    (h/run-and-apply!
     ctx (h/make-publish-version-command sheet-id :description "EV-4R SQLite"))
    sheet-id))

(defn- root-start-count [ctx tick-id]
  (count
   (into []
         (es/read (:event-store ctx)
                  {:tenant-id (:tenant-id ctx)
                   :types #{:sheet/tree-tick-started}
                   :tags #{[:tick tick-id]}}))))

(deftest sqlite-contexts-atomically-start-or-join-one-requested-execution
  (testing "separate SQLite store contexts converge on one durable execution"
    (with-sqlite-contexts [ctx-a ctx-b]
      (reset! sqlite-effect-count 0)
      (reset! sqlite-leaf-entered (promise))
      (reset! sqlite-release-leaf (promise))
      (let [sheet-id (publish-workflow! ctx-a)
            requested-id (random-uuid)
            first (orc/execute-stream ctx-a sheet-id {:input "same"}
                                      :tick-id requested-id :use-version 1
                                      :timeout-ms 5000)
            _ (is (= true (deref @sqlite-leaf-entered 3000 ::leaf-timeout)))
            second (orc/execute-stream ctx-b sheet-id {:input "same"}
                                       :tick-id requested-id :use-version 1
                                       :timeout-ms 5000)]
        (deliver @sqlite-release-leaf true)
        (let [first-result (deref (:result first) 7000 ::caller-timeout)
              second-result (deref (:result second) 7000 ::caller-timeout)
              recovered (orc/execute ctx-b sheet-id {:input "same"}
                                     :tick-id requested-id :use-version 1
                                     :timeout-ms 5000)]
          ((:close! first))
          ((:close! second))
          (is (= :success (:status first-result)))
          (is (= (dissoc first-result :duration-ms)
                 (dissoc second-result :duration-ms)
                 (dissoc recovered :duration-ms)))
          (is (= requested-id (:trace-id recovered)))
          (is (= 1 @sqlite-effect-count))
          (is (= 1 (root-start-count ctx-b requested-id))))))))
