(ns ai.obney.orc.orc-service.filtered-trace-page-test
  "ChronologicalTraceQueries through public sheet history after cold replay."
  (:require [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is]]))

(defn- publish! [ctx sid id time fields]
  (let [cmd (merge {:command/name :sheet/store-execution-trace
                    :command/id (random-uuid) :command/timestamp (java.time.OffsetDateTime/now)
                    :trace-id id :sheet-id sid :root-trace-id id :child-trace-ids []
                    :started-at time :completed-at time :duration-ms 0 :status :success
                    :input-snapshot {} :output-snapshot {} :node-traces []}
                   fields)
        result (h/run-command ctx cmd)]
    (is (seq (:command-result/events result)) (pr-str result))))

(defn- history [ctx sid fields]
  (:query/result (h/run-query ctx (merge {:query/name :sheet/get-traces :sheet-id sid} fields))))

(defn- observed [ctx sid fields]
  (let [decoded (atom [])
        record (fn [{:keys [key value] :as entry}]
                 (when (contains? value :node-traces) (swap! decoded conj key))
                 entry)
        point (fn [read]
                (fn [cx model id & args]
                  (let [row (read cx model id (first args))]
                    (when (= :sheet/trace-details model) (record {:key id :value row}))
                    row)))
        values rmp/values
        page rmp/page
        result (with-redefs [rmp/values (fn [cx model & [options]]
                                         (let [rows (values cx model (or options {}))]
                                           (if (= :sheet/trace-details model)
                                             (eduction (map record) rows)
                                             rows)))
                             rmp/page (fn [cx model options]
                                        (let [result (page cx model options)]
                                          (when (= :sheet/trace-details model)
                                            (run! record (:entries result)))
                                          result))
                             rmp/state (point rmp/state)
                             rmp/value (point rmp/value)]
                 (history ctx sid fields))]
    [result @decoded]))

(deftest version-pages-read-only-the-ranked-results-after-reopen
  (let [db (str (System/getProperty "java.io.tmpdir") "/orc-pages-" (random-uuid) ".sqlite")
        opts {:event-store-conn {:type :sqlite :database-file db :maximum-pool-size 3}
              :context {:tenant-id (random-uuid)}}
        sid (random-uuid)
        left #uuid "30000000-0000-4000-8000-000000000025"
        right #uuid "f0000000-0000-4000-8000-000000000025"
        version {:version-number 7}]
    (try
      (h/with-async-test-context [ctx opts]
        (h/run-command ctx (h/make-create-sheet-command :sheet-id sid))
        (publish! ctx sid right "2026-01-01T00:00:00Z" version)
        (publish! ctx sid left "2026-01-01T01:00:00+01:00" version)
        (publish! ctx sid (random-uuid) "2026-01-01T00:00:01Z" {})
        (publish! ctx sid (random-uuid) "2026-01-01T00:00:02Z" {:version-number 9}))
      (h/with-async-test-context [ctx opts]
        (let [[page decoded] (observed ctx sid (assoc version :limit 1))]
          (is (= [left] (mapv :trace-id (:traces page))))
          (is (= 2 (:total page)))
          (is (= [left] decoded)))
        (is (= [left right] (mapv :trace-id (:traces (history ctx sid version)))))
        (doseq [limit [0 -1]]
          (is (= {:total 2 :traces []} (history ctx sid (assoc version :limit limit))))))
      (finally
        (doseq [suffix ["" "-wal" "-shm"]]
          (io/delete-file (str db suffix) true))))))

(deftest combined-filters-exclude-details-before-decoding
  (h/with-async-test-context [ctx]
    (let [sid (random-uuid)
          left #uuid "30000000-0000-4000-8000-000000000026"
          right #uuid "f0000000-0000-4000-8000-000000000026"
          version {:version-number 7}
          cutoff "2026-01-01T00:00:00.000000050Z"
          filters (assoc version :status :success :since cutoff)]
      (h/run-command ctx (h/make-create-sheet-command :sheet-id sid))
      (publish! ctx sid (random-uuid) "2026-01-01T01:00:00.000000050+01:00" version)
      (publish! ctx sid right "2026-01-01T00:00:00.000000051Z" version)
      (publish! ctx sid left "2026-01-01T01:00:00.000000051+01:00" version)
      (publish! ctx sid (random-uuid) "2026-01-01T00:00:03Z" (assoc version :status :failure))
      (publish! ctx sid (random-uuid) "2026-01-01T00:00:04Z" {})
      (let [[page decoded] (observed ctx sid (assoc filters :limit 1))]
        (is (= [left] (mapv :trace-id (:traces page))))
        (is (= 2 (:total page)))
        (is (= [left] decoded)))
      (is (= [left right] (mapv :trace-id (:traces (history ctx sid (assoc filters :limit nil))))))
      (is (= 4 (:total (history ctx sid {:since cutoff}))))
      (is (= 3 (:total (history ctx sid (dissoc filters :since)))))
      (doseq [limit [0 -1]]
        (is (= [{:total 2 :traces []} []] (observed ctx sid (assoc filters :limit limit))))))))

(deftest node-membership-counts-traces-once-without-reading-unselected-details
  (h/with-async-test-context [ctx]
    (let [sid (random-uuid)
          nid (random-uuid)
          left #uuid "30000000-0000-4000-8000-000000000027"
          right #uuid "f0000000-0000-4000-8000-000000000027"
          cutoff "2026-01-01T00:00:00Z"
          node {:node-id nid :node-type :leaf :started-at cutoff :status :success}
          with-node {:version-number 7 :node-traces [node node]}
          filters {:node-id nid :version-number 7 :status :success :since cutoff}]
      (h/run-command ctx (h/make-create-sheet-command :sheet-id sid))
      (publish! ctx sid (random-uuid) cutoff with-node)
      (publish! ctx sid right "2026-01-01T00:00:01Z" with-node)
      (publish! ctx sid left "2026-01-01T01:00:01+01:00" with-node)
      (publish! ctx sid (random-uuid) "2026-01-01T00:00:03Z" (assoc with-node :status :failure))
      (publish! ctx sid (random-uuid) "2026-01-01T00:00:04Z" (dissoc with-node :version-number))
      (publish! ctx sid (random-uuid) "2026-01-01T00:00:05Z" {:version-number 7})
      (let [[page decoded] (observed ctx sid (assoc filters :limit 1))]
        (is (= [left] (mapv :trace-id (:traces page))))
        (is (= [node node] (:node-traces (first (:traces page)))))
        (is (= 2 (:total page)))
        (is (= [left] decoded)))
      (is (= 5 (:total (history ctx sid {:node-id nid}))))
      (is (= [{:total 0 :traces []} []] (observed ctx sid {:node-id (random-uuid)})))
      (is (= [{:total 2 :traces []} []] (observed ctx sid (assoc filters :limit 0)))))))

(deftest historical-string-cutoffs-retain-comparison-semantics
  (h/with-async-test-context [ctx]
    (let [sid (random-uuid)
          tid (random-uuid)]
      (h/run-command ctx (h/make-create-sheet-command :sheet-id sid))
      (publish! ctx sid (random-uuid) "2025-12-31T23:59:59Z" {})
      (publish! ctx sid tid "2026-01-01T00:00:00Z" {})
      (let [[page decoded] (observed ctx sid {:since "2026-01-01"})]
        (is (= 1 (:total page)))
        (is (= [tid] (mapv :trace-id (:traces page))))
        (is (= [tid] decoded)))
      (is (= [{:total 0 :traces []} []] (observed ctx sid {:since "unknown"}))))))

(deftest node-statistics-count-nonmatching-traces-without-loading-their-details
  (h/with-async-test-context [ctx]
    (let [sid (random-uuid)
          nid (random-uuid)
          other (random-uuid)
          tid (random-uuid)
          cutoff "2026-01-01T00:00:00Z"
          node {:node-id nid :node-type :leaf :node-name "Selected"
                :started-at cutoff :status :success :duration-ms 10}
          sibling (assoc node :node-id other :node-name "Other")
          fields {:version-number 7 :node-traces [node (assoc node :status :failure
                                                             :duration-ms 20 :error "timeout") sibling]}
          query {:query/name :sheet/node-stats :version-number 7 :since cutoff}]
      (h/run-command ctx (h/make-create-sheet-command :sheet-id sid))
      (publish! ctx sid (random-uuid) "2026-01-01T01:00:00+01:00" fields)
      (publish! ctx sid (random-uuid) "2026-01-01T00:00:01Z" (dissoc fields :version-number))
      (publish! ctx sid tid "2026-01-01T00:00:02Z" fields)
      (publish! ctx sid (random-uuid) "2026-01-01T00:00:03Z" (assoc fields :node-traces [sibling]))
      (publish! ctx sid (random-uuid) "2026-01-01T00:00:04Z" (assoc fields :node-traces []))
      (let [[stats decoded] (observed ctx sid (assoc query :node-ids [nid]))]
        (is (= {:trace-count 3
                :stats [{:node-id nid :node-name "Selected" :node-type :leaf
                         :execution-count 2 :success-count 1 :failure-count 1
                         :success-rate 0.5 :avg-duration-ms 15.0 :p50-duration-ms 10
                         :p95-duration-ms 10 :common-errors [{:message "timeout" :count 1}]}]}
               stats))
        (is (= [tid] decoded)))
      (is (= [{:trace-count 3 :stats []} []] (observed ctx sid (assoc query :node-ids [(random-uuid)]))))
      (let [all (history ctx sid query)]
        (is (= [nid other] (mapv :node-id (:stats all))))
        (is (= all (history ctx sid (assoc query :node-ids []))))
        (is (= all (history ctx sid (assoc query :node-ids nil)))))
      (is (= 4 (:trace-count (history ctx sid (assoc query :since "2026-01-01"))))))))
