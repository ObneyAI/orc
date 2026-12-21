(ns upgrade-replay
  "Run write, upgrade and rollback in distinct JVMs on disposable test stores."
  (:require [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.file-store.interface :as fs]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [clojure.edn :as edn]
            [clojure.java.io :as io]))

(defn upper [{:keys [inputs]}] {:middle (.toUpperCase ^String (:input inputs))})
(defn finish [{:keys [inputs]}] {:output (str (:middle inputs) "!")})

(defn build [ctx]
  (sheet/build-workflow! ctx
    (sheet/workflow "upgrade-replay"
      (sheet/blackboard {:input :string :middle :string :output :string})
      (sheet/sequence "root"
        (sheet/code "upper" :fn "upgrade-replay/upper" :reads [:input] :writes [:middle])
        (sheet/code "finish" :fn "upgrade-replay/finish" :reads [:middle] :writes [:output])))))

(defn trace [ctx id]
  (get-in (h/run-query ctx (h/make-get-trace-query id)) [:query/result :trace]))

(defn observe [ctx id]
  (let [t (trace ctx id)
        detail (fn [node] (select-keys (:query/result
                                        (h/run-query ctx {:query/name :sheet/node-trace-detail
                                                          :trace-id id
                                                          :trace-instance-id (:trace-instance-id node)}))
                                       [:inputs :outputs]))]
    {:trace (select-keys t [:trace-id :sheet-id :status :root-trace-id :child-trace-ids
                            :started-at :completed-at :duration-ms :source-event-count])
     :nodes (mapv #(select-keys % [:node-id :trace-instance-id :node-name :status
                                   :read-keys :write-keys]) (:node-traces t))
     :io (mapv detail (filter #(= :leaf (:node-type %)) (:node-traces t)))}))

(defn ids [ctx]
  (into [] (map :event/id) (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))

(defn verify-unfinished! [ctx mode fixture]
  (let [{:keys [tenant sid tid node-id instance-id] :as fixture}
        (or fixture {:tenant (random-uuid) :sid (random-uuid) :tid (random-uuid)
                     :node-id (random-uuid) :instance-id (random-uuid)})
        ctx (assoc ctx :tenant-id tenant)
        pending {:node-id node-id :trace-instance-id instance-id
                 :node-name "late" :path ["late"] :node-type :leaf :exec-context {}
                 :status :unknown :started-at "2026-08-26T12:00:00Z" :completed-at nil}
        done (assoc pending :status :success :completed-at "2026-08-26T12:00:02Z")
        creating? (= "write" mode)]
    (when (= "upgrade" mode)
      (assert (= [pending] (:node-traces (trace ctx tid)))))
    (when-not (= "rollback" mode)
      (let [result (h/run-command ctx
                     {:command/id (random-uuid) :command/timestamp (java.time.OffsetDateTime/now)
                      :command/name (if creating? :sheet/store-execution-trace :sheet/refresh-execution-trace)
                      :trace-id tid :sheet-id sid :root-trace-id tid :child-trace-ids []
                      :started-at "2026-08-26T12:00:00Z" :completed-at "2026-08-26T12:00:01Z"
                      :duration-ms 1000 :status :failure :source-event-count (if creating? 4 5)
                      :input-snapshot {} :output-snapshot {} :node-traces [(if creating? pending done)]})]
        (assert (nil? (:cognitect.anomalies/category result)) (pr-str result))))
    (let [saved (trace ctx tid)]
      (assert (= :failure (:status saved)))
      (assert (= [(if creating? pending done)] (:node-traces saved)))
      (assert (= (cond-> [:sheet/execution-traced] (not creating?) (conj :sheet/execution-trace-refreshed))
                 (mapv :event/type (h/read-tick-events ctx tid))))
      (println :unfinished-node mode :node-status (get-in saved [:node-traces 0 :status])))
    fixture))

(defn execute! [ctx sid input]
  (let [result (sheet/execute ctx sid {:input input} :timeout-ms 15000)
        id (:trace-id result)]
    (assert (= :success (:status result)) (select-keys result [:status :error]))
    (assert (= (str (.toUpperCase ^String input) "!") (get-in result [:outputs :output])))
    (assert (h/settle-until! #(= 3 (count (:node-traces (trace ctx id)))) :timeout-ms 8000))
    (let [snapshot (observe ctx id)]
      (assert (= input (get-in snapshot [:io 0 :inputs :input])))
      (assert (= (get-in result [:outputs :output]) (get-in snapshot [:io 1 :outputs :output])))
      snapshot)))

(def resumed-inputs (atom []))

(defn resume-leaf [{:keys [inputs]}]
  (swap! resumed-inputs conj (:input inputs))
  {:output (str (:input inputs) "!")})

(defn connection [prefix]
  (if-let [pg-port (System/getenv "ORC_TEST_PG_PORT")]
    {:type :postgres :server-name "127.0.0.1" :port-number pg-port
     :database-name "orc" :username "orc" :password (System/getenv "ORC_TEST_PG_PASSWORD")}
    {:type :sqlite :database-file (str prefix ".sqlite") :maximum-pool-size 3}))

(defn model-snapshot [ctx sid tid writer]
  (let [trace-state (observe ctx tid)
        events (h/read-tick-events ctx tid)
        by-type (group-by :event/type events)
        completions (:sheet/node-execution-completed by-type)
        reservations (sheet/get-provider-call-reservations ctx sid tid)
        expected (case writer :pinned 0 :current 1)]
    (assert (= 1 (count completions)) (str "model completions " (count completions)))
    (assert (= 1 (count (:sheet/provider-attempt-started by-type))
               (count (:sheet/provider-attempt-completed by-type))) (pr-str (frequencies (map :event/type events))))
    (assert (= expected (count (:sheet/provider-call-reserved by-type)) (count reservations))
            (str "model reservations " (count reservations) " from " writer))
    (when (= :current writer)
      (assert (= tid (:budget-tick-id (first reservations))))
      (assert (= sid (:budget-sheet-id (first reservations)))))
    (assert (= 7 (get-in (first completions) [:usage :total-tokens])) (pr-str (:usage (first completions))))
    (assoc trace-state
           :writer writer
           :usage (:usage (first completions))
           :reservations (mapv #(select-keys % [:budget-tick-id :budget-sheet-id :sheet-id
                                                :tick-id :node-id :invocation-identity]) reservations))))

(defn scripted-model! [mode prefix]
  (let [path (str prefix "-model.edn")
        old (when-not (= mode "write") (edn/read-string (slurp path)))
        tenant (or (:tenant old) (random-uuid))
        calls (atom [])]
    (with-redefs [llm/predict
                  (fn [_ _ inputs _]
                    (swap! calls conj (:input inputs))
                    {:outputs {:output (str "answer " (:input inputs))}
                     :usage {:prompt_tokens 5 :completion_tokens 2 :total_tokens 7}})]
      (h/with-async-test-context [ctx {:context {:tenant-id tenant :llm-provider :test}
                                       :event-store-conn (connection prefix)}]
        (let [sid (or (:sheet old)
                      (sheet/build-workflow! ctx
                        (sheet/workflow "upgrade-scripted-reply"
                          (sheet/blackboard {:input :string :output :string})
                          (sheet/llm "answer" :model "scripted-model"
                            :instruction "Answer the input." :reads [:input] :writes [:output]))))]
          (when old
            (assert (= (:events old) (ids ctx)))
            (doseq [snapshot (:runs old)]
              (let [actual (model-snapshot ctx sid (get-in snapshot [:trace :trace-id]) (:writer snapshot))]
                (assert (= snapshot actual) (pr-str [snapshot actual]))))
            (assert (= (:events old) (ids ctx)))
            (assert (empty? @calls)))
          (when-not (= "rollback" mode)
            (let [result (sheet/execute ctx sid {:input mode} :timeout-ms 15000 :llm-call-budget 1)
                  tid (:trace-id result)]
              (assert (= :success (:status result)) (pr-str (select-keys result [:status :error])))
              (assert (= (str "answer " mode) (get-in result [:outputs :output])))
              (assert (= [mode] @calls))
              (assert (h/settle-until! #(= 1 (count (:node-traces (trace ctx tid)))) :timeout-ms 10000))
              (let [snapshot (model-snapshot ctx sid tid (if old :current :pinned))]
                (assert (= mode (get-in snapshot [:io 0 :inputs :input])))
                (assert (= (str "answer " mode) (get-in snapshot [:io 0 :outputs :output])))
                (spit path (pr-str {:tenant tenant :sheet sid :events (ids ctx)
                                    :runs (conj (vec (:runs old)) snapshot)})))))
          (prn :scripted mode :prior-runs (count (:runs old)) :calls @calls :events (count (ids ctx))))))))

(defn recovery! [mode prefix]
  (let [path (str prefix "-recovery.edn")
        prior (when-not (= mode "write") (edn/read-string (slurp path)))
        tenant (or (:tenant prior) (random-uuid))
        tid (or (:tick prior) (random-uuid))
        cancelled (or (:cancelled prior) (random-uuid))]
    (h/with-async-test-context [ctx {:context {:tenant-id tenant} :event-store-conn (connection prefix)}]
      (let [of-type (fn [kind] (filterv #(= kind (:event/type %)) (h/read-tick-events ctx tid)))
            later (assoc ctx :orc/clock-fn #(.plusSeconds (java.time.Instant/now) 3600))]
        (when prior (assert (= (:events prior) (ids ctx))))
        (case mode
          "write"
          (let [sid (sheet/build-workflow! ctx
                      (sheet/workflow "upgrade-recovery"
                        (sheet/blackboard {:input :string :output :string})
                        (sheet/code "resume" :fn "upgrade-replay/resume-leaf"
                          :reads [:input] :writes [:output])))]
            (tp/stop (get-in ctx [:processors :sheet/execute-leaf-node]))
            (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tid)
                                      :inputs {:input "interrupted"}))
            (assert (h/settle-until! #(seq (of-type :sheet/node-execution-started))))
            (assert (empty? (of-type :sheet/node-execution-completed)))
            (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id cancelled)
                                      :inputs {:input "cancelled"}))
            (assert (h/settle-until! #(some (fn [e] (= :sheet/node-execution-started (:event/type e)))
                                            (h/read-tick-events ctx cancelled))))
            (assert (= [cancelled] (:cancelled (sheet/cancel! ctx cancelled))))
            (assert (empty? @resumed-inputs))
            (spit path (pr-str {:tenant tenant :tick tid :events (ids ctx) :cancelled cancelled
                                :cancelled-events (mapv :event/id (h/read-tick-events ctx cancelled))
                                :original (:event/id (first (of-type :sheet/node-execution-started)))})))
          "upgrade"
          (let [resumed (filterv :resumed? (sheet/resume-in-progress! later))]
            (assert (= [(:original prior)] (mapv :original-start-event-id resumed))
                    (pr-str (mapv #(select-keys % [:tick-id :original-start-event-id :resumed?]) resumed)))
            (assert (h/settle-until! #(= :success (:status (trace ctx tid))) :timeout-ms 15000))
            (assert (empty? (sheet/resume-in-progress! later)))
            (assert (= ["interrupted"] @resumed-inputs))
            (let [snapshot (observe ctx tid)]
              (assert (= "interrupted!" (get-in snapshot [:io 0 :outputs :output])))
              (assert (= (:events prior) (vec (take (count (:events prior)) (ids ctx)))))
              (spit path (pr-str (assoc prior :events (ids ctx) :snapshot snapshot)))))
          "rollback"
          (do (assert (= (:snapshot prior) (observe ctx tid)))
              (assert (empty? @resumed-inputs))
              (assert (= (:events prior) (ids ctx)))))
        (when-not (= "write" mode)
          (assert (= 1 (count (of-type :sheet/node-execution-completed))))
          (assert (= 1 (count (of-type :sheet/execution-traced)))))
        (assert (= :cancelled (:status (sheet/get-tick ctx cancelled))))
        (let [history (h/read-tick-events ctx cancelled)]
          (assert (= 1 (count (filter #(= :sheet/tick-cancelled (:event/type %)) history))))
          (assert (not-any? #(= :sheet/node-execution-completed (:event/type %)) history))
          (when prior (assert (= (:cancelled-events prior) (mapv :event/id history)))))
        (prn :recovery mode :cancelled true :leaf-calls (count @resumed-inputs) :events (count (ids ctx)))))))

(defn delegate-snapshot [ctx parent child]
  (let [summaries (mapv #(observe ctx %) [parent child])
        family (mapv #(select-keys % [:tick-id :parent-tick-id :sheet-id :event-id :node-id
                                      :node-name :status :inputs :outputs :exec-context])
                     (sheet/get-execution-family ctx parent))]
    (assert (= [:success :success] (mapv #(get-in % [:trace :status]) summaries)))
    (assert (= parent (:root-trace-id (trace ctx child)) (:parent-trace-id (trace ctx child))))
    (assert (= [child] (:child-trace-ids (trace ctx parent))))
    (assert (= #{parent child} (set (map :tick-id family))))
    {:traces summaries :family family}))

(defn retry-delegate! [ctx mode parent child]
  (let [events (h/read-tick-events ctx parent)
        matches (filter #(and (= parent (:tick-id %)) (= child (:completion-id %))) events)
        delivery (first matches)
        _ (assert (= 1 (count matches)))
        seen (atom [])
        read! es/read
        caller (Thread/currentThread)]
    (with-redefs [es/read (fn [store q]
                            (let [source (read! store q)]
                              (if (and (= caller (Thread/currentThread))
                                       (= #{[:tick parent]} (:tags q))
                                       (= #{:sheet/node-execution-completed} (:types q)))
                                (eduction (map (fn [e] (swap! seen conj (:event/id e)) e)) source)
                                source)))]
      (dotimes [_ 2]
        (let [reply (h/run-command ctx
                      (merge (select-keys delivery [:sheet-id :tick-id :node-id :completion-id
                                                    :node-type :inputs :status])
                             {:command/id (random-uuid) :command/timestamp (java.time.OffsetDateTime/now)
                              :command/name :sheet/complete-node-execution
                              :writes {:output "must not replace recorded output"}}))]
          (assert (nil? (:cognitect.anomalies/category reply)) (pr-str reply))
          (assert (empty? (:command-result/events reply))))))
    (prn :delegate-retries mode :attempts 2 :records (count @seen))
    (when (= mode "upgrade")
      (assert (= 1 (count (filter #{(:event/id delivery)} @seen)))
              "The historical delivery should be folded only once"))))

(defn delegated! [mode prefix storage]
  (let [path (str prefix "-delegated.edn")
        prior (when-not (= "write" mode) (edn/read-string (slurp path)))
        tenant (or (:tenant prior) (random-uuid))]
    (h/with-async-test-context [ctx {:context (assoc storage :tenant-id tenant) :event-store-conn (connection prefix)}]
      (let [sid (or (:sheet prior)
                    (let [child (build ctx)]
                      (sheet/build-workflow! ctx
                        (sheet/workflow "upgrade-parent"
                          (sheet/blackboard {:input :string :output :string})
                          (sheet/delegate "handoff" :target-sheet-id child
                            :reads [:input] :writes [:output])))))]
        (when prior
          (assert (= (:events prior) (ids ctx)))
          (doseq [{:keys [parent child snapshot]} (:runs prior)]
            (when (= mode "upgrade") (retry-delegate! ctx mode parent child))
            (let [actual (delegate-snapshot ctx parent child)]
              (assert (= snapshot actual) (pr-str [snapshot actual])))
            (when (= mode "upgrade")
              (let [rows (get-in (h/run-query ctx {:query/name :sheet/get-trace-family :trace-id child})
                                 [:query/result :traces])]
                (assert (= #{parent child} (set (map :trace-id rows)))))))
          (assert (= (:events prior) (ids ctx))))
        (when-not (= "rollback" mode)
          (let [input (str (if prior "new delegate" "old delegate")
                           (when (:orc/file-store storage) (apply str (repeat 4096 "payload"))))
                output (str (.toUpperCase ^String input) "!")
                result (sheet/execute ctx sid {:input input} :timeout-ms 30000)
                parent (:trace-id result)]
            (assert (= :success (:status result)) (pr-str (select-keys result [:status :error])))
            (assert (= output (get-in result [:outputs :output])))
            (assert (h/settle-until! #(seq (:child-trace-ids (trace ctx parent))) :timeout-ms 15000))
            (let [child (first (:child-trace-ids (trace ctx parent)))]
              (assert (uuid? child) (pr-str child))
              (assert (h/settle-until! #(= 3 (count (:node-traces (trace ctx child)))) :timeout-ms 15000))
              (let [snapshot (delegate-snapshot ctx parent child)
                    run {:parent parent :child child :snapshot snapshot}]
                (assert (= input (get-in snapshot [:traces 1 :io 0 :inputs :input])))
                (assert (= output (get-in snapshot [:traces 1 :io 1 :outputs :output])))
                (spit path (pr-str {:tenant tenant :sheet sid :events (ids ctx)
                                    :runs (conj (vec (:runs prior)) run)}))))))
        (prn :delegated mode :prior-families (count (:runs prior)) :events (count (ids ctx)))))))

(defn release-cache! [ctx mode prefix {:keys [sheet runs]}]
  (let [directory (str prefix ".projections/" (if (= "upgrade" mode) "candidate" "legacy"))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir directory :db-name "projection"
                                                :map-size (* 64 1024 1024)}))
        entries #(kv/transact cache :read
                   (fn [tx] ((:reduce tx) {} (fn [n _] (inc n)) 0)))
        runtime (assoc ctx :cache cache)]
    (try
      (let [before (entries)
            events (ids runtime)]
        (assert (if (= "rollback" mode) (pos? before) (zero? before)) [mode before])
        (doseq [expected runs]
          (assert (= expected (observe runtime (get-in expected [:trace :trace-id])))))
        (assert (= (count runs)
                   (get-in (h/run-query runtime {:query/name :sheet/get-traces
                                                 :sheet-id sheet :limit 100})
                           [:query/result :total])))
        (assert (= events (ids runtime)))
        (let [after (entries)]
          (assert (pos? after))
          (prn :release-cache mode :entries-before before :entries-after after :runs (count runs))))
      (finally (kv/stop cache)))))

(defn shared-cache! [ctx mode prefix {:keys [sheet runs]}]
  (let [cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir (str prefix ".shared")
                                              :db-name "shared" :map-size (* 64 1024 1024)}))
        path (str prefix ".views.edn")
        runtime (assoc ctx :cache cache)
        before (ids runtime)]
    (try
      (let [prior (when-not (= "write" mode) (edn/read-string (slurp path)))
            views (mapv (fn [run]
                          (let [id (get-in run [:trace :trace-id])
                                view (sheet/get-tick-execution-context runtime id)]
                            (assert (= sheet (:sheet-id view)) [mode id])
                            (assert (seq (:nodes-by-id view)))
                            (assert (uuid? (get-in view [:blackboard :output :source :event-id])))
                            (select-keys view [:sheet-id :root-node-id :nodes-by-id :blackboard])))
                        runs)]
        (when prior (assert (= prior (subvec views 0 (count prior))) mode))
        (if (= "rollback" mode)
          (assert (= prior views))
          (spit path (pr-str views)))
        (assert (= before (ids runtime)))
        (prn :shared-cache mode :prior (count prior) :verified (count views)))
      (finally (kv/stop cache)))))

(defn researcher! [mode prefix]
  (let [path (str prefix "-researcher.edn")
        writing? (= mode "write")
        {:keys [tenant target prior] :as fixture}
        (if writing?
          {:tenant (random-uuid)
           :target {:sheet-id (random-uuid) :tick-id (random-uuid) :node-id (random-uuid)}}
          (edn/read-string (slurp path)))
        {:keys [sheet-id tick-id node-id]} target
        store (es/start {:conn (connection prefix) :event-pubsub nil :logger nil})]
    (try
      (h/with-test-context [base]
        (let [ctx (assoc base :event-store store :tenant-id tenant)
              issue! (fn [name subject body]
                       (h/run-command ctx (merge {:command/name name :command/id (random-uuid)
                                                  :command/timestamp (time/now)}
                                                 subject body)))
              finish! #(issue! :sheet/complete-node-execution target
                               {:node-type :repl-researcher :researcher-ownership-epoch 1
                                :status :success :observed-quantum-duration-ms 22 :writes {}})]
          (if writing?
            (do
              (assert (seq (:command-result/events
                            (issue! :sheet/emit-tick-started (dissoc target :node-id) {}))))
              (assert (seq (:command-result/events
                            (issue! :sheet/claim-researcher-frontier target
                                    {:ownership-epoch 1 :claimed-at "1970-01-01T00:00:01Z"}))))
              (doseq [i (range 1 7)]
                (let [observed (if (= 2 i) 90 10)
                      state {:version 2 :revision i :ownership-epoch 1 :next-iteration i
                             :sandbox-vars {:memo i} :var-creation-times {:memo 0}
                             :observed-quantum-duration-ms observed :max-observed-quantum-duration-ms observed
                             :usage {:prompt-tokens i :completion-tokens 0 :total-tokens i}
                             :cumulative-tree-ms i :iteration-attempts {}
                             :campaign-started-at-ms 100 :campaign-deadline-ms 10000}
                      reply (issue! :sheet/checkpoint-researcher-iteration target
                                    {:resume-state state :iteration-record {:iteration-index (dec i)
                                                                           :attempt-ordinal 0 :status :success}
                                     :resume? false :inputs {}})]
                  (assert (= [:rlm/researcher-iteration-recorded :rlm/researcher-resume-state-saved]
                             (mapv :event/type (:command-result/events reply)))))))
            (assert (= prior (ids ctx))))
          (let [state (:resume-state (rm/get-researcher-resume-state ctx sheet-id tick-id node-id))]
            (assert (= [6 {:memo 6} 90] ((juxt :revision :sandbox-vars :max-observed-quantum-duration-ms) state))))
          (when (= mode "upgrade")
            (assert (seq (:command-result/events (finish!))))
            (let [committed (ids ctx)]
              (assert (= prior (subvec committed 0 (count prior))))
              (assert (= :cognitect.anomalies/conflict (:cognitect.anomalies/category (finish!))))
              (assert (= committed (ids ctx)))))
          (when-not writing?
            (let [results (filter #(= :sheet/node-execution-completed (:event/type %))
                                  (h/read-tick-events ctx tick-id))]
              (assert (= [[:success 22 90]]
                         (mapv (juxt :status :observed-quantum-duration-ms :max-observed-quantum-duration-ms)
                               results)))))
          (if (= mode "rollback")
            (assert (= prior (ids ctx)))
            (spit path (pr-str (assoc fixture :prior (ids ctx)))))
          (prn :researcher mode :events (count (ids ctx)))))
      (finally (es/stop store)))))

(defn probe [mode prefix]
  (let [pg-port (System/getenv "ORC_TEST_PG_PORT")
        db (str prefix ".sqlite")
        manifest (str prefix ".edn")
        old (when-not (= mode "write") (edn/read-string (slurp manifest)))
        tenant (or (:tenant old) (random-uuid))]
    (assert (#{"write" "upgrade" "rollback"} mode))
    (when (= mode "write")
      (assert (not-any? #(.exists (io/file %)) [db manifest])))
    (when pg-port (require 'ai.obney.grain.event-store-postgres-v3.interface))
    (println :runtime (str (io/resource "ai/obney/orc/orc_service/core/read_models.clj")))
    (scripted-model! mode prefix)
    (delegated! mode prefix {})
    (recovery! mode prefix)
    (researcher! mode prefix)
    (h/with-async-test-context [ctx {:context {:tenant-id tenant} :event-store-conn (connection prefix)}]
      (let [sid (or (:sheet old) (build ctx))
            unfinished (verify-unfinished! ctx mode (:unfinished old))]
        (when old
          (assert (= (:events old) (ids ctx)))
          (doseq [expected (:runs old)]
            (let [id (get-in expected [:trace :trace-id])
                  actual (observe ctx id)]
              (assert (= expected actual) (pr-str [expected actual]))))
          (let [query (h/run-query ctx {:query/name :sheet/get-traces :sheet-id sid :limit 100})]
            (assert (= (count (:runs old)) (get-in query [:query/result :total]))))
          (when (= mode "upgrade")
            (let [expected (mapv #(get-in % [:trace :trace-id]) (:runs old))
                  canonical (ns-resolve 'ai.obney.orc.orc-service.interface 'canonical-traces)
                  page (:query/result (h/run-query ctx {:query/name :sheet/runs-screen :limit 100}))]
              (assert (= expected (mapv :trace-id (canonical ctx {:sheet-id sid :order :creation}))))
              (assert (= (reverse expected) (map :trace-id (:traces page))))
              (doseq [id expected]
                (assert (= [id] (mapv :trace-id
                                      (get-in (h/run-query ctx {:query/name :sheet/get-trace-family
                                                                :trace-id id})
                                              [:query/result :traces])))))))
          (assert (= (:events old) (ids ctx))))
        (when-not (= mode "rollback")
          (let [runs (into (vec (:runs old))
                           (map #(execute! ctx sid %))
                           (if old ["new"] ["old" "historic" "previous"]))]
            (spit manifest (pr-str {:tenant tenant :sheet sid :runs runs :events (ids ctx) :unfinished unfinished}))))
        (let [recorded (edn/read-string (slurp manifest))]
          (release-cache! ctx mode prefix recorded)
          (shared-cache! ctx mode prefix recorded))
        (println :verified mode :prior-runs (count (:runs old)) :events (count (ids ctx)))))))

(defn verify-legacy-retries!
  "After read-only rollback, verify old commands still write empty transaction markers."
  [prefix]
  (let [{:keys [tenant events runs]} (edn/read-string (slurp (str prefix "-delegated.edn")))]
    (h/with-async-test-context [ctx {:context {:tenant-id tenant} :processor-namespaces #{}
                                     :event-store-conn (connection prefix)}]
      (assert (= events (ids ctx)))
      (doseq [{:keys [parent child snapshot]} runs]
        (retry-delegate! ctx "legacy" parent child)
        (assert (= snapshot (delegate-snapshot ctx parent child))))
      (let [tail (into [] (es/read (:event-store ctx) {:tenant-id tenant :after (peek events)}))]
        (assert (= (into events (map :event/id tail)) (ids ctx)))
        (assert (= (* 2 (count runs)) (count tail)))
        (assert (every? #(and (= :grain/tx (:event/type %)) (= #{} (:event-ids %))) tail))
        (prn :legacy-command-retries :empty-markers (count tail) :workflow-events 0)))))

(defn file-inventory [ctx]
  (let [events (into [] (es/read (:event-store ctx)
                                 {:tenant-id (:tenant-id ctx)
                                  :types #{:sheet/execution-value-written
                                           :sheet/execution-value-referenced}}))
        writes (filterv #(= :sheet/execution-value-written (:event/type %)) events)]
    (assert (<= 3 (count writes)))
    (assert (some :source events))
    (doseq [event writes]
      (assert (not (contains? event :value)))
      (let [{:keys [file-id byte-size content-hash format]} (:value-reference event)
            bytes (fs/get-file (:orc/file-store ctx) {:file-id file-id})
            digest (.digest (java.security.MessageDigest/getInstance "SHA-256") ^bytes bytes)]
        (assert (= :nippy format))
        (assert (= byte-size (alength ^bytes bytes)))
        (assert (= content-hash (str "sha256:" (.formatHex (java.util.HexFormat/of) digest))))))
    (mapv #(select-keys % [:event/id :tick-id :key :value-id :value-reference :source]) events)))

(defn file-probe! [mode prefix]
  (require 'ai.obney.orc.file-store-local.interface)
  (when (System/getenv "ORC_TEST_PG_PORT")
    (require 'ai.obney.grain.event-store-postgres-v3.interface))
  (let [path (str prefix "-objects.edn")
        prior (when-not (= mode "write") (edn/read-string (slurp path)))
        store (fs/start {:type :local :storage-dir-path (str prefix ".values")})
        unavailable (fs/start {:type :local :storage-dir-path (str prefix ".empty")})
        opts {:orc/value-storage {:type :file-store} :orc/file-store store}]
    (try
      (println :runtime (str (io/resource "ai/obney/orc/orc_service/core/read_models.clj")))
      (delegated! mode prefix opts)
      (let [{:keys [tenant events runs]} (edn/read-string (slurp (str prefix "-delegated.edn")))]
        (h/with-async-test-context [ctx {:context (assoc opts :tenant-id tenant)
                                         :processor-namespaces #{}
                                         :event-store-conn (connection prefix)}]
          (let [entries (file-inventory ctx)
                writes (count (filter :value-reference entries))]
            (assert (= (vec prior) (subvec entries 0 (count prior))))
            (if (= mode "rollback")
              (assert (= prior entries))
              (do (assert (< (count prior) (count entries)))
                  (spit path (pr-str entries))))
            (when (= mode "upgrade")
              (assert (try
                        (sheet/get-execution-family (assoc ctx :orc/file-store unavailable) (:parent (first runs)))
                        false
                        (catch java.nio.file.NoSuchFileException _ true))
                      "Missing bytes cannot appear as an empty family"))
            (doseq [{:keys [parent child snapshot]} runs]
              (assert (= snapshot (delegate-snapshot ctx parent child))))
            (assert (= events (ids ctx)))
            (prn :files mode :families (count runs) :objects writes
                 :references (- (count entries) writes) :events (count events)))))
      (finally
        (fs/stop unavailable)
        (fs/stop store)))))

(try
  (if (= "files" (System/getenv "ORC_REPLAY_STORAGE"))
    (apply file-probe! *command-line-args*)
    (do
      (apply probe *command-line-args*)
      (when (= "rollback" (first *command-line-args*))
        (verify-legacy-retries! (second *command-line-args*)))))
  (System/exit 0)
  (catch Throwable e (.printStackTrace e) (System/exit 1)))
