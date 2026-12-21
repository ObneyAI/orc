(ns ai.obney.orc.evaluation.trace-read-test
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.evaluation.interface :as evaluation]
            [ai.obney.orc.file-store.interface.protocol :as files]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is]]))

(deftest evaluation-reads-one-current-trace-per-execution
  (h/with-async-test-context [ctx]
    (let [since "2026-01-01T01:00:00+01:00"
          sheet-id (random-uuid)
          tid (random-uuid)
          trace {:trace-id tid :root-trace-id tid :sheet-id sheet-id
                 :child-trace-ids [] :status :success :duration-ms 1000
                 :started-at "2026-01-01T00:00:01Z" :completed-at "2026-01-01T00:00:02Z"
                 :input-snapshot {} :output-snapshot {} :source-event-count 2 :node-traces []}
          publish (fn [name data]
                    (let [result (h/run-command ctx (assoc data :command/name name
                                                           :command/id (random-uuid)
                                                           :command/timestamp (java.time.OffsetDateTime/now)))]
                      (is (seq (:command-result/events result)) (pr-str result))))
          current #(evaluation/get-traces-raw ctx {:sheet-id sheet-id :since %})]
      (is (empty? (current since)))
      (publish :sheet/store-execution-trace trace)
      (is (= [tid] (mapv :trace-id (current since))))
      (is (= {:researcher-events nil :researcher-iterations nil}
             (select-keys (first (current since)) [:researcher-events :researcher-iterations])))
      (publish :sheet/refresh-execution-trace
               (assoc trace :source-event-count 3 :output-snapshot {:result {:size 23}}))
      (is (= [{:result {:size 23}}] (mapv :output-snapshot (current nil))))
      (is (= (current since)
             (evaluation/get-traces-raw (dissoc ctx :cache) {:sheet-id sheet-id :since since})))
      (is (empty? (current "2026-01-01T02:00:01+02:00")))
      (let [other (random-uuid)]
        (publish :sheet/store-execution-trace
                 (assoc trace :trace-id other :root-trace-id other
                        :started-at "2026-01-01T00:00:04Z" :completed-at "2026-01-01T00:00:05Z"))
        (publish :sheet/refresh-execution-trace (assoc trace :source-event-count 4
                                                      :output-snapshot {:result {:size 24}}))
        (is (= [tid other] (mapv :trace-id (current nil))))
        (is (= [other] (mapv :trace-id (current "2026-01-01T00:00:01Z"))))
        (let [visited (atom 0)
              values rmp/values]
          (with-redefs [rmp/values (fn [context model opts]
                                    (eduction (map (fn [entry] (swap! visited inc) entry))
                                              (values context model opts)))]
            (is (empty? (evaluation/get-traces-raw ctx {:sheet-id sheet-id :limit 1
                                                        :since "2026-01-01T02:00:04+02:00"}))))
          (is (= 1 @visited) "Stop at the exclusive cutoff in newest-first order"))
        (is (= [other] (mapv :trace-id (evaluation/get-traces-raw ctx {:sheet-id sheet-id :limit 1}))))))))

(defn- observed-query [ctx options]
  (let [read! es/read
        caller (Thread/currentThread)
        ticks (atom #{})
        rows (with-redefs [es/read (fn [store args]
                                     (when (= caller (Thread/currentThread))
                                       (doseq [q (if (vector? args) args [args])
                                               [kind id] (:tags q)
                                               :when (= :tick kind)]
                                         (swap! ticks conj id)))
                                     (read! store args))]
               (evaluation/get-llm-traces ctx options))]
    [rows @ticks]))

(deftest filters-and-limits-come-before-tick-reads
  (sheet/register-provider! :read-test {:provider :scripted
                                        :reply-fn (fn [_] {:answer "reply"})})
  (h/with-async-test-context [ctx {:context {:llm-provider :read-test}}]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "trace-read"
                  (sheet/blackboard {:question :string :answer :string})
                  (sheet/llm "answer" :instruction "Answer." :reads [:question] :writes [:answer])))
          options {:sheet-id sid :limit 1}]
      (doseq [question ["first" "second"]]
        (let [result (sheet/execute ctx sid {:question question} :timeout-ms 5000)]
          (is (= :success (:status result)))
          (is (h/settle-until! #(h/trace-stored? ctx (:trace-id result))))))
      (is (= 2 (count (evaluation/get-traces-raw ctx {:sheet-id sid}))))
      (let [values rmp/values
            visited (atom 0)
            [rows ticks] (with-redefs [rmp/values
                                       (fn [context model opts]
                                         (let [entries (values context model opts)]
                                           (if (= :sheet/trace-details model)
                                             (eduction (map (fn [entry] (swap! visited inc) entry)) entries)
                                             entries)))]
                           (observed-query ctx options))]
        (is (= 1 @visited) "Stop reducing the trace index once the requested LLM row is found")
        (is (= 1 (count rows)))
        (is (= {:question "first"} (:inputs (first rows))))
        (is (= {:answer "reply"} (:outputs (first rows))))
        (is (= rows (evaluation/get-llm-traces (dissoc ctx :cache)
                                               (assoc options :node-name "ans"))))
        (is (= #{(:trace-id (first rows))} ticks)))
      (is (= [[] #{}] (observed-query ctx (assoc options :node-id (random-uuid)))))
      (let [read! es/read
            caller (Thread/currentThread)]
        (with-redefs [es/read (fn [store args]
                                (if (and (= caller (Thread/currentThread))
                                         (= #{:sheet/node-execution-completed} (:types args)))
                                  {:cognitect.anomalies/category :cognitect.anomalies/unavailable}
                                  (read! store args)))]
          (is (thrown-with-msg? clojure.lang.ExceptionInfo #"Cannot read trace completions"
                                (evaluation/get-llm-traces ctx options)))))
      (is (= {:answer "reply"} (:outputs (first (evaluation/get-llm-traces ctx options))))))))

(defn- recording-store [objects reads caller]
  (reify files/FileStore
    (start [this] this)
    (stop [this] this)
    (put-file [_ {:keys [file-id file-contents]}]
      (swap! objects assoc file-id file-contents)
      {})
    (get-file [_ {:keys [file-id]}]
      (when (= caller (Thread/currentThread)) (swap! reads conj file-id))
      (get @objects file-id))
    (locate-file [_ {:keys [file-id]}] {:file-id file-id})))

(deftest node-statistics-do-not-open-value-files
  (sheet/register-provider! :stats-test {:provider :scripted
                                        :reply-fn (fn [_] {:answer "reply"})})
  (let [objects (atom {})
        reads (atom [])
        caller (Thread/currentThread)
        store (recording-store objects reads caller)]
    (h/with-async-test-context [ctx {:context {:llm-provider :stats-test
                                              :orc/value-storage {:type :file-store}
                                              :orc/file-store store}}]
      (let [sid (sheet/build-workflow! ctx
                  (sheet/workflow "trace-stats"
                    (sheet/blackboard {:question :string :answer :string})
                    (sheet/llm "answer" :instruction "Answer." :reads [:question] :writes [:answer])))
            run (sheet/execute ctx sid {:question "input"} :timeout-ms 10000)
            options {:sheet-id sid}]
        (is (= :success (:status run)))
        (is (h/settle-until! #(h/trace-stored? ctx (:trace-id run))))
        (reset! reads [])
        (let [row (first (evaluation/get-llm-traces ctx options))
              selected (assoc options :node-ids [(:node-id row)])]
          (is (= {:answer "reply"} (:outputs row)))
          (is (seq @reads))
          (reset! reads [])
          (is (= [{:node-id (:node-id row) :node-name "answer"
                   :execution-count 1 :success-count 1 :failure-count 0
                   :success-rate 1 :avg-duration-ms (:duration-ms row)}]
                 (evaluation/get-node-stats ctx selected)))
          (is (empty? (evaluation/get-node-stats ctx (assoc options :node-ids [(random-uuid)]))))
          (is (empty? @reads)))))))

(deftest exact-node-filters-skip-unrelated-trace-details
  (h/with-async-test-context [ctx]
    (let [sid (random-uuid)
          wanted (random-uuid)
          tid (random-uuid)
          time "2026-01-01T00:00:00Z"
          selected {:sheet-id sid :node-id wanted}
          stats {:sheet-id sid :node-ids [wanted]}
          decoded (atom [])
          state rmp/state
          observe (fn [query options]
                    (reset! decoded [])
                    (with-redefs [rmp/state (fn [cx model id & args]
                                             (when (= :sheet/trace-details model)
                                               (swap! decoded conj id))
                                             (state cx model id (first args)))]
                      [(query ctx options) @decoded]))]
      (doseq [[id nid] [[(random-uuid) (random-uuid)] [tid wanted] [(random-uuid) (random-uuid)]]]
        (let [published (h/run-command ctx
                          {:command/name :sheet/store-execution-trace :command/id (random-uuid)
                           :command/timestamp (java.time.OffsetDateTime/now)
                           :trace-id id :sheet-id sid :root-trace-id id :child-trace-ids []
                           :started-at time :completed-at time :duration-ms 1 :status :success
                           :input-snapshot {} :output-snapshot {}
                           :node-traces [{:node-id nid :node-name "answer" :node-type :leaf
                                          :executor :ai :duration-ms 1 :started-at time :status :success}]})]
          (is (seq (:command-result/events published)) (pr-str published))))
      (let [[llm read-ids] (observe evaluation/get-llm-traces (assoc selected :limit 1))
            [rows stat-ids] (observe evaluation/get-node-stats stats)]
        (is (= [tid] (mapv :trace-id llm)))
        (is (= [tid] read-ids))
        (is (= [wanted] (mapv :node-id rows)))
        (is (= [tid] stat-ids))
        (is (= llm (evaluation/get-llm-traces (dissoc ctx :cache) selected)))
        (is (= rows (evaluation/get-node-stats (dissoc ctx :cache) stats))))
      (is (= 3 (count (evaluation/get-traces-raw ctx (assoc stats :xform (take 0)))))
          "Only documented raw-trace options affect callers sharing a stats options map")
      (is (= 3 (count (evaluation/get-node-stats ctx {:sheet-id sid}))))
      (is (= [[] []] (observe evaluation/get-node-stats (assoc stats :node-ids []))))
      (is (= [[] []] (observe evaluation/get-llm-traces (assoc selected :node-id (random-uuid))))))))

(deftest empty-evaluation-windows-open-no-projections-or-event-streams
  (h/with-async-test-context [ctx]
    (let [sid (random-uuid)
          calls (atom [])
          caller (Thread/currentThread)
          record (fn [op f]
                   (fn [& args]
                     (when (= caller (Thread/currentThread)) (swap! calls conj op))
                     (apply f args)))]
      (with-redefs [es/read (record :events es/read)
                    rmp/read-session (record :session rmp/read-session)
                    rmp/project (record :projection rmp/project)]
        (doseq [cx [ctx (dissoc ctx :cache)]]
          (doseq [limit [0 -1]]
            (let [options {:sheet-id sid :limit limit}]
              (is (= [] (evaluation/get-traces-raw cx options)))
              (is (= [] (evaluation/get-llm-traces cx options)))))
          (is (= [] (evaluation/get-node-stats cx {:sheet-id sid :node-ids []})))))
      (is (empty? @calls)))))

(defn unrelated [_] {:blob (apply str (repeat 65536 \x))})

(deftest evaluation-reads-only-the-selected-values
  (sheet/register-provider! :selected-test {:provider :scripted
                                           :reply-fn (fn [_] {:answer "reply"})})
  (let [objects (atom {})
        reads (atom [])
        caller (Thread/currentThread)
        store (recording-store objects reads caller)]
    (h/with-async-test-context [ctx {:context {:llm-provider :selected-test
                                              :orc/value-storage {:type :file-store}
                                              :orc/file-store store}}]
      (let [sid (sheet/build-workflow! ctx
                  (sheet/workflow "selected-files"
                    (sheet/blackboard {:question :string :blob :string :answer :string})
                    (sheet/sequence "main"
                      (sheet/code "unrelated" :fn "ai.obney.orc.evaluation.trace-read-test/unrelated"
                        :reads [] :writes [:blob])
                      (sheet/llm "answer" :instruction "Answer." :reads [:question] :writes [:answer]))))
            run (sheet/execute ctx sid {:question "input"} :timeout-ms 20000)
            tid (:trace-id run)
            query #(evaluation/get-llm-traces ctx {:sheet-id sid :node-name "answer" :limit 1})]
        (is (= :success (:status run)))
        (is (h/settle-until! #(h/trace-stored? ctx tid)))
        (let [files (into {} (for [e (h/read-tick-events ctx tid) :when (:value-reference e)]
                               [(:key e) (get-in e [:value-reference :file-id])]))
              calls (atom [])
              read! es/read
              _ (reset! reads [])
              rows (with-redefs [es/read (fn [db args]
                                           (when (and (= caller (Thread/currentThread))
                                                      (= #{[:tick tid]} (:tags args)))
                                             (swap! calls conj (:types args)))
                                           (read! db args))]
                     (query))]
          (is (every? files [:question :answer :blob]))
          (is (= [{:inputs {:question "input"} :outputs {:answer "reply"}}]
                 (mapv #(select-keys % [:inputs :outputs]) rows)))
          (is (= (frequencies (map files [:question :answer])) (frequencies @reads)))
          (is (every? seq @calls) "Every tick read requests specific event types")
          (is (= 1 (count (filter #(contains? % :sheet/execution-value-written) @calls))))
          (with-redefs [es/read (fn [db args]
                                  (if (and (= caller (Thread/currentThread))
                                           (contains? (:types args) :sheet/execution-value-written))
                                    {:cognitect.anomalies/category :cognitect.anomalies/unavailable}
                                    (read! db args)))]
            (is (thrown-with-msg? clojure.lang.ExceptionInfo #"Cannot read execution values" (query))))
          (swap! objects dissoc (:blob files))
          (is (= rows (query)))
          (let [trace (first (evaluation/get-traces-raw ctx {:sheet-id sid}))
                nt (some #(when (= (:node-id (first rows)) (:node-id %)) %) (:node-traces trace))]
            (is (uuid? (:trace-instance-id nt)))
            (reset! reads [])
            (let [result (h/run-query ctx {:query/name :sheet/node-trace-detail
                                           :trace-id tid :trace-instance-id (:trace-instance-id nt)})]
              (is (= {:inputs {:question "input"} :outputs {:answer "reply"}}
                     (select-keys (:query/result result) [:inputs :outputs])))
              (is (= (frequencies (map files [:question :answer])) (frequencies @reads)))))
          (swap! objects dissoc (:answer files))
          (is (thrown-with-msg? clojure.lang.ExceptionInfo #"missing" (query))))))))

(defn echo [{:keys [inputs]}] {:text (:text inputs)})

(defn- inspect-completion [ctx event]
  (let [read! es/read
        owner (Thread/currentThread)
        calls (atom [])
        handler (get-in @tp/processor-registry* [:evaluation/on-node-execution-completed :handler-fn])]
    (with-redefs [es/read (fn [store query]
                            (when (= owner (Thread/currentThread))
                              (swap! calls conj query))
                            (read! store query))]
      [(handler (assoc ctx :event event)) @calls])))

(deftest unjudged-completions-consult-only-authored-declarations
  (h/with-async-test-context [ctx {:processor-namespaces #{"sheet"}}]
    (let [id (sheet/build-workflow! ctx
               (sheet/workflow "No judges"
                 (sheet/blackboard {:text :string})
                 (sheet/code "echo" :fn "ai.obney.orc.evaluation.trace-read-test/echo"
                   :reads [:text] :writes [:text])))
          result (sheet/execute ctx id {:text "unchanged"} :timeout-ms 15000)
          tid (:trace-id result)
          event (first (filter #(= :sheet/node-execution-completed (:event/type %))
                               (h/read-tick-events ctx tid)))]
      (is (= :success (:status result)))
      (is (= "unchanged" (get-in result [:outputs :text])))
      (is (h/settle-until! #(h/trace-stored? ctx tid)))
      (is (uuid? (:event/id event)))
      (rmp/l1-clear!)
      (let [[response queries] (inspect-completion ctx event)]
        (is (nil? response))
        (is (= 1 (count queries)))
        (is (zero? (:entries (rmp/l1-stats))))
        (is (= [nil []] (inspect-completion ctx event))
            "The settled eligibility check reads no events on redelivery.")
        (is (= #{[:sheet id]} (:tags (first queries))))
        (is (contains? (:types (first queries)) :sheet/node-judges-set))
        (is (not-any? (:types (first queries))
                      [:sheet/node-execution-completed :sheet/node-execution-started]))))))

(deftest published-completions-reuse-their-recorded-node
  (h/with-async-test-context [ctx {:processor-namespaces #{"sheet"}}]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "Current judges"
                  (sheet/blackboard {:text :string})
                  (sheet/judges {:old {:type :heuristic-structural} :new {:type :heuristic-structural}})
                  (sheet/code "echo" :fn "ai.obney.orc.evaluation.trace-read-test/echo"
                    :reads [:text] :writes [:text] :judges ["old"])))
          source (:id (first (sheet/get-nodes-for-sheet ctx sid)))
          _ (is (not (h/is-anomaly? (h/run-command ctx (h/make-publish-version-command sid)))))
          run (sheet/execute ctx sid {:text "original"} :use-version 1)
          tid (:trace-id run)
          event (first (filter #(= :sheet/node-execution-completed (:event/type %))
                               (h/read-tick-events ctx tid)))
          attach! #(h/run-command ctx (h/make-set-node-judges-command sid source %))]
      (is (= :success (:status run)))
      (is (h/settle-until! #(h/trace-stored? ctx tid)))
      (is (not= source (:node-id event)))
      (is (not (h/is-anomaly? (attach! ["new"]))))
      (rmp/l1-clear!)
      (let [[response queries] (inspect-completion ctx event)
            [request] (:result/events response)
            tick-reads (filter #(= #{[:tick tid]} (:tags %)) queries)
            subjects (filter #(= #{[:subject (:event/id event)]} (:tags %)) queries)]
        (is (= ["new"] (mapv :judge-name (:result/events response))))
        (is (= source (:node-id request)))
        (is (= (:node-id event) (:run-node-id request)))
        (is (= 1 (:version-number request)))
        (is (= 64 (count (:node-version request))))
        (is (= 1 (count tick-reads)) (mapv :types tick-reads))
        (is (contains? (:types (first tick-reads)) :sheet/tree-tick-started))
        (is (= [1] (mapv :limit subjects)))
        (is (= #{[:subject (:event/id event)]} (get-in response [:result/cas :tags])))
        (is (false? ((get-in response [:result/cas :predicate-fn]) [request])))
        (doseq [model [:sheet/tick-routing :sheet/tick-lifecycle :sheet/tick-definitions]]
          (is (false? (h/l1-retained? ctx model {:tags #{[:tick tid]}})) model))
        (is (false? (h/l1-retained? ctx :sheet/tick-blackboards
                                     {:tags #{[:tick tid]} :partition-key sid}))))
      (is (not (h/is-anomaly? (attach! []))))
      (is (nil? (first (inspect-completion ctx event)))))))
