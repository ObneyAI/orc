(ns ai.obney.orc.orc-service.read-efficiency-test
  (:require [ai.obney.grain.event-store-sqlite-v3.interface]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is]]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.event-store-v3.interface :as es]))

(defn echo [{:keys [inputs]}] {:output (:input inputs)})

(defn workflow [name]
  (sheet/workflow name
    (sheet/blackboard {:input :string :output :string})
    (sheet/code "echo" :fn "ai.obney.orc.orc-service.read-efficiency-test/echo"
      :reads [:input] :writes [:output])))

(deftest sheet-history-does-not-read-neighbours
  (h/with-async-test-context [ctx]
    (let [ids (mapv #(sheet/build-workflow! ctx (workflow %)) ["one" "two"])
          runs (mapv #(sheet/execute ctx % {:input "ok"}) ids)
          read! es/read
          owner (Thread/currentThread)
          queries (atom [])]
      (doseq [run runs]
        (is (= "ok" (get-in run [:outputs :output])))
        (is (h/settle-until! #(get-in (h/run-query ctx (h/make-get-trace-query (:trace-id run)))
                                      [:query/result :trace]))))
      (let [result (with-redefs [es/read (fn [store q]
                                           (when (= owner (Thread/currentThread))
                                             (swap! queries conj q))
                                           (read! store q))]
                     (:query/result (h/run-query ctx {:query/name :sheet/get-traces
                                                      :sheet-id (first ids) :limit 1})))]
        (is (= 1 (:total result)))
        (is (= [(:trace-id (first runs))] (mapv :trace-id (:traces result))))
        (is (not-any? #(and (contains? (:types %) :sheet/execution-traced)
                            (empty? (:tags %))) @queries))))))

(deftest unchanged-sheet-history-needs-no-event-query
  (h/with-test-context [ctx]
    (let [id (get-in (h/run-command ctx (h/make-create-sheet-command :name "first"))
                     [:command-result/events 0 :sheet-id])
          page #(h/run-query % (h/make-get-traces-query id :limit 1))
          read! es/read
          reads (atom [])
          empty-page {:total 0 :traces []}]
      (is (uuid? id))
      (is (= empty-page (:query/result (page ctx))))
      (with-redefs [es/read (fn [store opts]
                              (swap! reads conj opts)
                              (read! store opts))]
        (is (= empty-page (:query/result (page ctx))))
        (rmp/l1-clear!)
        (is (= empty-page (:query/result (page ctx))))
        (is (empty? @reads)))
      (is (= :cognitect.anomalies/not-found
             (:cognitect.anomalies/category (page (assoc ctx :tenant-id (random-uuid))))))
      (h/run-command ctx (h/make-rename-sheet-command id "renamed"))
      (is (= "renamed" (:name (rm/get-sheet ctx id))))
      (is (= empty-page (:query/result (page ctx))))
      (h/run-command ctx (h/make-delete-sheet-command id))
      (is (= :cognitect.anomalies/not-found (:cognitect.anomalies/category (page ctx))))
      (is (nil? (rm/get-sheet ctx id))))))

(deftest indexed-views-avoid-full-trace-projection
  (h/with-async-test-context [ctx]
    (let [id (sheet/build-workflow! ctx (workflow "index"))
          results (mapv #(sheet/execute ctx id {:input %}) ["a" "b"])
          tid (:trace-id (first results))]
      (doseq [run results]
        (is (h/settle-until! #(get-in (h/run-query ctx (h/make-get-trace-query (:trace-id run)))
                                      [:query/result :trace]))))
      (with-redefs [ai.obney.orc.orc-service.core.read-models/get-all-traces
                    (fn [_] (throw (ex-info "Full history" {})))]
        (is (= [tid] (mapv :trace-id (get-in (h/run-query ctx {:query/name :sheet/get-trace-family
                                                               :trace-id tid}) [:query/result :traces]))))
        (let [page (:query/result (h/run-query ctx {:query/name :sheet/runs-screen
                                                    :limit 1 :status :success}))]
          (is (= 2 (:total page)))
          (is (= [(:trace-id (second results))] (mapv :trace-id (:traces page)))))))))

(deftest idle-recovery-does-not-merge-history
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx (workflow "idle"))
          run (sheet/execute ctx sid {:input "ok"})
          project ai.obney.grain.read-model-processor-v2.interface/project]
      (is (= :success (:status run)))
      (with-redefs [ai.obney.grain.read-model-processor-v2.interface/project
                    (fn [context model & args]
                      (is (not= [:sheet/in-progress-executions nil] [model (first args)]))
                      (apply project context model args))]
        (is (empty? (ai.obney.orc.orc-service.core.read-models/get-all-active-executions ctx)))))))

(deftest blackboard-projections-read-only-own-sheet
  (h/with-async-test-context [ctx]
    (sheet/build-workflow! ctx (workflow "other"))
    (let [project ai.obney.grain.read-model-processor-v2.interface/project
          scopes (atom [])]
      (with-redefs [ai.obney.grain.read-model-processor-v2.interface/project
                    (fn [context model & args]
                      (when (= :sheet/blackboard model)
                        (swap! scopes conj (first args)))
                      (apply project context model args))]
        (let [sid (sheet/build-workflow! ctx (workflow "scope"))
              exported (h/run-query ctx {:query/name :sheet/export-sheet :sheet-id sid})]
          (is (= #{:input :output} (set (keys (get-in exported [:query/result :blackboard-schema])))))
          (is (seq @scopes))
          (is (every? #(= #{[:sheet (:partition-key %)]} (:tags %)) @scopes)))))))

(deftest researcher-recovery-scopes-each-projection
  (h/with-async-test-context [ctx]
    (let [sid (random-uuid)
          tid (random-uuid)
          nid (random-uuid)
          project ai.obney.grain.read-model-processor-v2.interface/project
          scopes (atom [])]
      (with-redefs [ai.obney.grain.read-model-processor-v2.interface/project
                    (fn [context model & args]
                      (when (= sid (:partition-key (first args)))
                        (swap! scopes conj (:tags (first args))))
                      (apply project context model args))]
        (doseq [lookup [ai.obney.orc.orc-service.core.read-models/get-researcher-checkpoint
                        ai.obney.orc.orc-service.core.read-models/get-researcher-iteration-records
                        ai.obney.orc.orc-service.core.read-models/get-researcher-actions
                        ai.obney.orc.orc-service.core.read-models/get-researcher-effect-claims]]
          (is (empty? (lookup ctx sid tid nid))))
        (is (empty? (ai.obney.orc.orc-service.core.read-models/get-provider-call-reservations ctx sid tid)))
        (is (= (repeat 5 #{[:tick tid]}) @scopes))))))

(deftest dashboards-load-only-the-names-they-return
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx (workflow "shown"))
          _ (sheet/build-workflow! ctx (workflow "hidden"))
          tid (:trace-id (sheet/execute ctx sid {:input "ok"}))
          query (fn [q] (:query/result (h/run-query ctx q)))
          page #(query {:query/name :sheet/runs-screen :limit 1})
          detail #(query {:query/name :sheet/run-detail-screen :trace-id tid})
          project ai.obney.grain.read-model-processor-v2.interface/project
          caller (Thread/currentThread)
          scans (atom [])]
      (is (h/settle-until! #(= "shown" (get-in (page) [:traces 0 :sheet-name]))))
      (h/run-command ctx (h/make-rename-sheet-command sid "renamed"))
      (with-redefs [ai.obney.grain.read-model-processor-v2.interface/project
                    (fn [context model & args]
                      (when (and (= caller (Thread/currentThread)) (= :sheet/sheets model)
                                 (empty? (:tags (first args))))
                        (swap! scans conj model))
                      (apply project context model args))]
        (is (= "renamed" (get-in (page) [:traces 0 :sheet-name])))
        (is (= "renamed" (get-in (detail) [:trace :sheet-name])))
        (is (= 0 (:total (query {:query/name :sheet/active-executions-screen}))))
        (is (empty? @scans)))
      (h/run-command ctx (h/make-delete-sheet-command sid))
      (is (= "Unknown" (get-in (page) [:traces 0 :sheet-name]))))))

(deftest sheet-history-reads-request-the-sheet-tag
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx (workflow "history"))
          tid (:trace-id (sheet/execute ctx sid {:input "a"}))
          project ai.obney.grain.read-model-processor-v2.interface/project
          scopes (atom {})
          caller (Thread/currentThread)]
      (with-redefs [ai.obney.grain.read-model-processor-v2.interface/project
                    (fn [context model & args]
                      (when (= caller (Thread/currentThread))
                        (swap! scopes assoc model (first args)))
                      (apply project context model args))]
        (is (= [tid] (mapv :id (ai.obney.orc.orc-service.core.read-models/get-ticks-for-sheet ctx sid))))
        (is (empty? (ai.obney.orc.orc-service.core.read-models/get-active-executions ctx sid)))
        (is (empty? (ai.obney.orc.orc-service.core.read-models/get-judges ctx sid)))
        (is (seq (:nodes (ai.obney.orc.orc-service.core.read-models/get-tree-rolling-metrics ctx sid))))
        (is (empty? (ai.obney.orc.orc-service.core.read-models/get-injection-records ctx sid))))
      (doseq [model [:sheet/ticks :sheet/in-progress-executions :sheet/judges :sheet/rolling-metrics :sheet/injection-records]]
        (is (= {:partition-key sid :tags #{[:sheet sid]}} (@scopes model)) (str model))))))

(defn fail-or-echo [{:keys [inputs]}]
  (if (= "bad" (:input inputs))
    (throw (ex-info "prior execution failed" {}))
    {:output (:input inputs)}))

(deftest reopening-a-workflow-loads-declarations-without-old-attempts
  (let [db (str (System/getProperty "java.io.tmpdir") "/orc-def-" (random-uuid) ".sqlite")
        opts {:event-store-conn {:type :sqlite :database-file db :maximum-pool-size 3}
              :context {:tenant-id (random-uuid)}}]
    (try
      (let [[sid old-id failed-node old-events]
            (h/with-async-test-context [ctx opts]
              (let [sid (sheet/build-workflow! ctx
                          (sheet/workflow "failure-and-restart"
                            (sheet/blackboard {:input :string :output :string})
                            (sheet/code "reply"
                              :fn "ai.obney.orc.orc-service.read-efficiency-test/fail-or-echo"
                              :reads [:input] :writes [:output])))
                    result (sheet/execute ctx sid {:input "bad"})
                    tid (:trace-id result)
                    node (first (sheet/get-nodes-for-sheet ctx sid))]
                (is (= :failure (:status result) (:status node)))
                (is (seq (:last-error node)))
                (is (h/settle-until!
                     #(= :failure (get-in (h/run-query ctx (h/make-get-trace-query tid))
                                         [:query/result :trace :status]))))
                [sid tid node (mapv :event/id (h/read-tick-events ctx tid))]))]
        (h/with-async-test-context [ctx opts]
          (let [read! es/read
                attempts (atom [])
                result (with-redefs [es/read
                                      (fn [store q]
                                        (let [source (read! store q)]
                                          (if (and (= #{[:sheet sid]} (:tags q))
                                                   (some (set (:types q)) [:sheet/node-execution-started
                                                                     :sheet/node-execution-completed]))
                                            (let [rows (into [] source)]
                                              (swap! attempts into (map :tick-id (filter :tick-id rows)))
                                              rows)
                                            source)))]
                         (sheet/execute ctx sid {:input "new"}))
                start (first (filter #(= :sheet/tree-tick-started (:event/type %))
                                     (h/read-tick-events ctx (:trace-id result))))
                node (get-in start [:execution-snapshot :nodes-by-id (:id failed-node)])]
            (is (= :success (:status result)))
            (is (= "new" (get-in result [:outputs :output])))
            (is (empty? @attempts))
            (is (= (:id failed-node) (:id node)))
            (is (= :idle (:status node)))
            (is (nil? (:last-error node)))
            (is (= :success (:status (first (sheet/get-nodes-for-sheet ctx sid)))))
            (is (= old-events (mapv :event/id (h/read-tick-events ctx old-id))))
            (is (= :failure (get-in (h/run-query ctx (h/make-get-trace-query old-id))
                                    [:query/result :trace :status]))))))
      (finally
        (doseq [suffix ["" "-wal" "-shm"]]
          (io/delete-file (str db suffix) true))))))

(deftest one-input-reads-its-own-write-even-after-another-write
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx (workflow "prior write"))
          run (sheet/execute ctx sid {:input "prior"})
          tick (:trace-id run)
          tenant (:tenant-id ctx)
          metadata (rm/get-tick-blackboard ctx tick)
          writes (filter #(= :sheet/execution-value-written (:event/type %))
                         (h/read-tick-events ctx tick))
          input-id (:event/id (first writes))
          read! es/read
          caller (Thread/currentThread)
          reads (atom [])]
      (is (= :success (:status run)))
      (is (= [:input :output] (mapv :key writes)))
      (is (= input-id (get-in metadata [:input :source :event-id])))
      (with-redefs [es/read (fn [store q]
                              (when (= caller (Thread/currentThread))
                                (swap! reads conj q))
                              (read! store q))]
        (is (= {:input "prior"} (rm/resolve-values ctx tenant tick metadata [:input])))
        (is (= [{:tenant-id tenant :tags #{[:tick tick]}
                 :as-of input-id :reverse? true :limit 1}] @reads)))
      (let [legacy (assoc-in metadata [:input :source :event-id] (:value-id (first writes)))
            other (:trace-id (sheet/execute ctx sid {:input "other"}))
            foreign (assoc-in metadata [:input :source :event-id]
                              (get-in (rm/get-tick-blackboard ctx other) [:input :source :event-id]))]
        (is (uuid? (:value-id (first writes))))
        (is (= {:input "prior"} (rm/resolve-values ctx tenant tick legacy [:input])))
        (is (= {} (rm/resolve-values ctx tenant tick foreign [:input])))))))

(deftest editing-and-exporting-share-the-authored-definition
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx (workflow "authoring"))
          old (sheet/execute ctx sid {:input "first"})
          node (first (sheet/get-nodes-for-sheet ctx sid))
          caller (Thread/currentThread)
          reads (atom [])
          read! es/read]
      (is (= :success (:status old) (:status node)))
      (with-redefs [es/read (fn [store q]
                              (when (and (= caller (Thread/currentThread))
                                         (= #{[:sheet sid]} (:tags q))
                                         (contains? (:types q) :sheet/node-created))
                                (swap! reads conj q))
                              (read! store q))]
        (let [renamed (h/run-command ctx (h/make-set-node-name-command sid (:id node) "changed"))
              exported (:query/result (h/run-query ctx {:query/name :sheet/export-sheet :sheet-id sid}))
              published (h/run-command ctx (h/make-publish-version-command sid))
              rerun (sheet/execute ctx sid {:input "second"})]
          (is (= "echo" (-> renamed :command-result/events first :previous-name)))
          (is (= "changed" (get-in exported [:nodes :name])))
          (is (= "changed" (get-in published [:command-result/events 0 :snapshot :nodes :name])))
          (is (= :success (:status rerun)))
          (is (= "second" (get-in rerun [:outputs :output])))
          (is (seq @reads))
          (is (every? #(not-any? (:types %) [:sheet/node-execution-started
                                             :sheet/node-execution-completed]) @reads))))
      (is (= :success (:status (first (sheet/get-nodes-for-sheet ctx sid)))))
      (is (= "echo" (:node-name (first (sheet/get-execution-family ctx (:trace-id old)))))))))

(deftest metadata-uses-the-tenant-definition-once
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "quality"
                  (sheet/blackboard {:input :string :output :string :score :int})
                  (sheet/code "verify" :fn "ai.obney.orc.orc-service.read-efficiency-test/echo"
                    :reads [:input] :writes [:output])))
          other (assoc ctx :tenant-id (random-uuid))
          extract (fn [context fields]
                    (h/run-command context (merge {:command/id (random-uuid)
                                                   :command/timestamp (time/now)
                                                   :command/name :sheet/extract-tree-metadata
                                                   :sheet-id sid} fields)))
          reads (atom [])
          caller (Thread/currentThread)
          read! es/read
          observed (fn [fields]
                     (reset! reads [])
                     (with-redefs [es/read (fn [store query]
                                             (when (= caller (Thread/currentThread))
                                               (swap! reads conj query))
                                             (read! store query))]
                       (extract ctx fields)))
          times-read (fn [t] (count (filter #(contains? (:types %) t) @reads)))]
      (is (= :success (:status (sheet/execute ctx sid {:input "first"}))))
      (is (= :cognitect.anomalies/not-found (:cognitect.anomalies/category (extract other {}))))
      (is (nil? (rm/get-tree-metadata other sid)))
      (let [result (observed {:problem-types ["problem:Manual"] :description "manual"})
            metadata (:command-result/data result)]
        (is (nil? (:cognitect.anomalies/category result)) (pr-str result))
        (is (= {:sheet-id sid :name "quality" :node-types [:code] :node-count 1
                :capabilities ["verification"] :problem-types ["problem:Manual"] :description "manual"}
               (select-keys metadata [:sheet-id :name :node-types :node-count
                                      :capabilities :problem-types :description])))
        (is (= 1 (times-read :sheet/node-created)))
        (is (zero? (times-read :sheet/key-declared)))
        (is (zero? (times-read :sheet/node-execution-completed)))
        (is (= metadata (rm/get-tree-metadata ctx sid))))
      (let [result (observed {})
            metadata (:command-result/data result)]
        (is (nil? (:cognitect.anomalies/category result)) (pr-str result))
        (is (= ["problem:Scoring"] (:problem-types metadata)))
        (is (= 1 (times-read :sheet/node-created) (times-read :sheet/key-declared)))
        (is (= metadata (rm/get-tree-metadata ctx sid)))
        (is (nil? (rm/get-tree-metadata other sid)))))))

(deftest name-lookups-skip-other-workflows-and-keep-original-ids
  (h/with-async-test-context [ctx]
    (let [manual (random-uuid)
          long-name (apply str (repeat 300 "流程"))
          definition (workflow "Same")
          sid (sheet/build-workflow! ctx definition)
          _ (h/run-command ctx (h/make-publish-version-command sid))
          _ (h/run-command ctx (h/make-create-sheet-command :sheet-id manual :name "same"))
          read! es/read
          caller (Thread/currentThread)
          requests (atom [])
          by-name #(sheet/get-sheet-by-name ctx %)]
      (with-redefs [es/read (fn [store q]
                              (when (= caller (Thread/currentThread))
                                (swap! requests into (if (vector? q) q [q])))
                              (read! store q))]
        (is (= (sheet/get-sheet ctx sid) (by-name "Same")))
        (is (= manual (:id (by-name "same"))))
        (is (= :cognitect.anomalies/conflict
               (:cognitect.anomalies/category
                (h/run-command ctx (h/make-rename-sheet-command manual "Same")))))
        (h/run-command ctx (h/make-rename-sheet-command manual long-name))
        (is (nil? (by-name "same")))
        (is (= manual (:id (by-name long-name))))
        (is (nil? (by-name "SAME")))
        (h/run-command ctx (h/make-delete-sheet-command manual))
        (is (nil? (by-name long-name)))
        (let [events (fn [] (into [] (read! (:event-store ctx)
                                            {:tenant-id (:tenant-id ctx) :tags #{[:sheet sid]}})))
              before (events)]
          (is (= sid (sheet/build-workflow! ctx definition)))
          (is (= before (events)))))
      (is (seq @requests))
      (is (empty? (filter #(and (empty? (:tags %))
                                (some (set (:types %)) [:sheet/node-created :sheet/node-name-set
                                                        :sheet/key-declared :sheet/version-published]))
                          @requests))))))
