(ns ai.obney.orc.ontology.origin-windows-test
  "Work done for an assessment or an optimization never feeds a Living
   Description (spec ontology WhatCountsTowardConsolidation: \"Work done for an
   assessment or an optimization, every child run of it, and a consolidation's
   own reflection never count.\"; glossary, Optimization origin: \"work under it
   is never assessed automatically and never feeds Living Descriptions\").

   Every evidence window and every aggregate baseline holds the plain run's
   observations only, for every target type of the evidence windows here
   (node type, node instance, tree fingerprint, tree class). A run under an origin is not a
   candidate, so it is not an exclusion either.

   Runs are real: the three runs (plain, under an optimization origin, under an
   assessment origin) are executed through `orc/execute`, so their origins are
   recorded on their starts. A researcher's completion, a tree bookend and a
   task classification are produced by the real commands that record them, each
   against one of those runs' ticks: producing them from a live researcher needs
   a model."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.file-store.interface.protocol :as files]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.orc-service.core.read-models]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.grain.time.interface :as time]))

(defn leaf [{:keys [inputs]}] {:answer (str "leaf:" (:request inputs))})

(def ^:private reflection-reply
  {:answer "ok" :operations []
   :capabilities ["x"] :strengths [] :weaknesses []
   :representative-uses ["x"] :avoid-when [] :summary "scripted"})

(defmacro ^:private with-ctx [[sym provider] & body]
  `(let [~provider (keyword (str "ow-" (random-uuid)))
         _# (orc/register-provider! ~provider {:provider :scripted :reply-fn (fn [_#] reflection-reply)})]
     (h/with-async-test-context [~sym {:context {:llm-provider ~provider}}]
       ~@body)))

(defn- command! [ctx command]
  (h/run-and-apply! ctx (merge {:command/id (random-uuid) :command/timestamp (time/now)} command)))

(def ^:private leaf-workflow
  (orc/workflow "ow-leaf"
    (orc/blackboard {:request [:string {:description "Input"}]
                     :answer [:string {:description "Output"}]})
    (orc/code "leaf" :fn "ai.obney.orc.ontology.origin-windows-test/leaf"
      :reads [:request] :writes [:answer])))

(defn- run-tick!
  "Execute one real run; returns its tick id. `origin-opts` are the origin options."
  [ctx sheet & origin-opts]
  (let [result (apply orc/execute ctx sheet {:request "x"} :timeout-ms 30000 origin-opts)]
    (is (= :success (:status result)) (pr-str result))
    (:trace-id result)))

(defn- three-ticks!
  "A plain run, a run under an optimization origin and a run under an assessment
   origin. Returns {:sheet :plain :optimization :assessment} (tick ids)."
  [ctx]
  (let [sheet (orc/build-workflow! ctx leaf-workflow)
        plain (run-tick! ctx sheet)
        optimization (run-tick! ctx sheet :optimization-origin {:optimization-id (random-uuid)})
        assessment (run-tick! ctx sheet :assessment-origin {:assessment-id (random-uuid)})]
    (is (nil? (orc/optimization-origin ctx plain)))
    (is (some? (orc/optimization-origin ctx optimization)))
    (is (some? (orc/assessment-origin ctx assessment)))
    {:sheet sheet :plain plain :optimization optimization :assessment assessment}))

(defn- complete-researcher!
  "A REPL researcher's completion on `tick`, marked by its duration."
  [ctx sheet node tick duration-ms]
  (command! ctx {:command/name :sheet/complete-node-execution
                 :sheet-id sheet :tick-id tick :node-id node
                 :node-type :repl-researcher :status :success :writes {}
                 :duration-ms duration-ms}))

(defn- durations [facts] (into #{} (keep :duration-ms) facts))

(defn- aggregate [ctx target-type target-id]
  (#'processors/gather-aggregate-metrics ctx target-type target-id))

(defn- exclusions [ctx target-type target-id]
  (ontology/get-reflection-evidence-exclusions ctx target-type target-id))

(defn- reflection-text [provider]
  (->> (orc/scripted-provider-requests provider)
       (map (fn [r] (->> (:messages r)
                         (map (fn [m] (let [c (:content m)]
                                        (if (string? c) c (apply str (keep :text c)))))))))
       (map #(str/join "\n" %))
       (filter #(or (str/includes? % "consolidating an evolving description")
                    (str/includes? % "updating an accumulated set of CLAIMS")))
       (str/join "\n")))

(deftest a-researcher-under-an-origin-is-not-in-its-node-type-or-node-instance-window
  (with-ctx [ctx _provider]
    (let [{:keys [plain optimization assessment]} (three-ticks! ctx)
          sheet (random-uuid)
          node (random-uuid)]
      (complete-researcher! ctx sheet node plain 11)
      (complete-researcher! ctx sheet node optimization 22)
      (complete-researcher! ctx sheet node assessment 33)
      (testing "node-instance window"
        (let [ev (processors/gather-learning-evidence ctx :node-instance [sheet node])]
          (is (= #{11} (durations (:recent-events ev))))
          (is (= 1 (count (:recent-events ev))))))
      (testing "node-type window"
        (let [ev (processors/gather-learning-evidence ctx :node-type :repl-researcher)]
          (is (= #{11} (durations (:recent-events ev))))
          (is (= 1 (count (:recent-events ev))))))
      (testing "the node-type aggregate baseline counts the plain run only"
        (let [agg (aggregate ctx :node-type :repl-researcher)]
          (is (= 1 (:success-count agg)))
          (is (= 0 (:failure-count agg)))
          (is (= 11 (:total-duration agg)))
          (is (= 1 (count (:executions agg))))))
      (testing "an origin run is not a candidate, so it is no exclusion"
        (is (empty? (exclusions ctx :node-instance [sheet node])))
        (is (empty? (exclusions ctx :node-type :repl-researcher)))))))

(deftest only-origin-runs-leave-an-empty-window-and-no-baseline
  (with-ctx [ctx _provider]
    (let [{:keys [optimization assessment]} (three-ticks! ctx)
          sheet (random-uuid)
          node (random-uuid)]
      (complete-researcher! ctx sheet node optimization 22)
      (complete-researcher! ctx sheet node assessment 33)
      (is (empty? (:recent-events (processors/gather-learning-evidence ctx :node-type :repl-researcher))))
      (is (nil? (aggregate ctx :node-type :repl-researcher))))))

(deftest a-consolidation-reflection-never-sees-an-origin-researcher-completion
  (with-ctx [ctx provider]
    (let [{:keys [plain optimization assessment]} (three-ticks! ctx)
          sheet (random-uuid)
          node (random-uuid)]
      (complete-researcher! ctx sheet node plain 1111)
      (complete-researcher! ctx sheet node optimization 2222)
      (complete-researcher! ctx sheet node assessment 3333)
      (command! ctx {:command/name :living-description/request-consolidation
                     :target-type :node-type :target-id :repl-researcher :on-demand? true})
      (is (h/settle-until! #(seq (orc/scripted-provider-requests provider)) :timeout-ms 60000)
          "the reflection ran")
      (let [text (reflection-text provider)]
        (is (str/includes? text "1111") "the plain run is in the prompt")
        (is (not (str/includes? text (str optimization))) "no optimization run")
        (is (not (str/includes? text (str assessment))) "no assessment run")
        (is (not (str/includes? text "2222")))
        (is (not (str/includes? text "3333"))))
      (let [latest (fn [kind]
                     (first (into [] (es/read (:event-store ctx)
                                              {:tenant-id (:tenant-id ctx)
                                               :types #{kind} :reverse? true :limit 1}))))
            request-id (:event/id (latest :living-description/consolidation-requested))]
        (is (uuid? request-id))
        (is (h/settle-until!
             #(= {:target-id :repl-researcher :request-id request-id :reason :no-operations-proposed}
                 (select-keys (latest :living-description/consolidation-skipped)
                              [:target-id :request-id :reason]))
             :timeout-ms 60000)
            "the reflection workflow durably answered this request before teardown")))))

(defn- bookend!
  "A tree bookend carrying `fingerprint`, completed in `tick` for the campaign
   `source-tick`, marked by its duration."
  [ctx sheet tick source-tick fingerprint duration-ms]
  (command! ctx {:command/name :sheet/record-rlm-tree-execution-completion
                 :sheet-id sheet :tick-id tick :trajectory [] :total-usage {:total-tokens 0}
                 :tree-fingerprint fingerprint :status :success :duration-ms duration-ms
                 :source-sheet-id sheet :source-tick-id source-tick}))

(deftest a-tree-fingerprint-window-and-baseline-hold-the-plain-run-only
  (with-ctx [ctx _provider]
    (let [{:keys [sheet plain optimization assessment]} (three-ticks! ctx)
          fp "ow-fp"]
      (bookend! ctx sheet plain plain fp 11)
      (testing "a bookend whose own run is under an origin"
        (bookend! ctx sheet optimization plain fp 22))
      (testing "a bookend done for a researcher run under an origin"
        (bookend! ctx sheet plain assessment fp 33))
      (let [ev (processors/gather-learning-evidence ctx :tree-fingerprint fp)
            agg (aggregate ctx :tree-fingerprint fp)]
        (is (= #{11} (durations (:recent-events ev))))
        (is (= 1 (count (:recent-events ev))))
        (is (= 1 (:success-count agg)))
        (is (= 11 (:total-duration agg)))
        (is (empty? (exclusions ctx :tree-fingerprint fp)))))))

(defn- observe-learning-reads [ctx f]
  (let [thread (Thread/currentThread)
        read! es/read
        requests (atom [])
        result (with-redefs [es/read (fn [store q]
                                     (when (and (identical? thread (Thread/currentThread))
                                                (identical? store (:event-store ctx)))
                                       (swap! requests conj (if (vector? q) q [q])))
                                     (read! store q))]
                 (f))]
    [result (into [] cat @requests) @requests]))

(deftest cross-workflow-learning-follows-the-target-and-the-tail
  (with-ctx [ctx _provider]
    (let [{:keys [sheet plain optimization assessment]} (three-ticks! ctx)
          node (random-uuid)
          other (random-uuid)
          fp (apply str (repeat 800 "x"))
          gather #(processors/gather-learning-evidence ctx %1 %2)]
      (complete-researcher! ctx sheet node plain 11)
      (bookend! ctx sheet plain plain fp 12)
      (is (= [11] (mapv :duration-ms (:recent-events (gather :node-type :repl-researcher)))))
      (is (= [12] (mapv :duration-ms (:recent-events (gather :tree-fingerprint fp)))))
      (bookend! ctx other (random-uuid) plain "another" 88)
      (complete-researcher! ctx sheet node optimization 22)
      (bookend! ctx other plain assessment fp 23)
      (complete-researcher! ctx other (random-uuid) plain 33)
      (bookend! ctx other (random-uuid) plain fp 34)
      (doseq [[kind target expected] [[:node-type :repl-researcher [11 33]]
                                      [:tree-fingerprint fp [12 34]]
                                      [:tree-fingerprint "another" [88]]]]
        (let [[[window baseline] reads]
              (observe-learning-reads ctx #(vector (gather kind target) (aggregate ctx kind target)))
              completions (filter #(some (:types %) [:sheet/node-execution-completed
                                                      :sheet/rlm-tree-execution-completed]) reads)]
          (is (= expected (mapv :duration-ms (:recent-events window))))
          (is (= expected (mapv :duration-ms (:executions baseline))))
          (is (= baseline (::processors/aggregate (meta window))))
          (is (= (reduce + expected) (:total-duration baseline)))
          (is (every? #(or (:after %) (seq (:tags %)) (and (:as-of %) (= 1 (:limit %))))
                      completions)
              (pr-str completions))
          (is (every? #(= (:tenant-id ctx) (:tenant-id %)) reads)))))))

(deftest cross-workflow-window-opens-only-the-newest-batches
  (with-ctx [ctx _provider]
    (let [sheet (random-uuid)
          source (random-uuid)
          fp (apply str (repeat 750 "w"))
          gather #(processors/gather-learning-evidence ctx :tree-fingerprint fp)
          budget 12000]
      (doseq [i (range 80)]
        (bookend! ctx sheet (random-uuid) source fp i))
      (let [full (gather)
            {:keys [selected excluded]} (logic/select-evidence-window
                                          (:recent-events full)
                                          (logic/evidence-density-constants :tree-fingerprint) budget)]
        (is (= 80 (count (:recent-events full))))
        (is (seq selected))
        (is (> (count excluded) 40))
        (command! ctx {:command/name :living-description/set-evidence-fact-share :share 1})
        (command! ctx {:command/name :living-description/set-evidence-token-budget :budget-tokens budget})
        (let [[result reads] (observe-learning-reads ctx gather)
              [first-exclusion :as entries] (exclusions ctx :tree-fingerprint fp)
              requested (fn [kind]
                          (keep #(when (and (contains? (:types %) kind) (seq (:tags %)))
                                   (:tags %)) reads))]
          (is (= selected (:recent-events result)))
          (is (= (::processors/aggregate (meta full)) (::processors/aggregate (meta result))))
          (is (= 1 (count entries)))
          (is (= (count excluded) (:excluded-count first-exclusion)))
          (is (= (:timestamp (first excluded)) (:oldest-excluded-at first-exclusion)))
          (is (= (:timestamp (peek excluded)) (:newest-excluded-at first-exclusion)))
          (doseq [kind [:sheet/rlm-tree-execution-completed :judge/score-emitted]]
            (let [scopes (requested kind)]
              (is (<= (count scopes) (+ 16 (count selected))) (str kind " " (count scopes)))
              (is (= (count scopes) (count (distinct scopes))))
              (is (not-any? #(contains? % [:tick (:tick-id (first excluded))]) scopes)))))))))

(defn double-item [{:keys [inputs]}] {:item (* 2 (:item inputs))})

(defn- run-map! [ctx items]
  (let [workflow (orc/workflow "ow-mapped"
                   (orc/blackboard {:items [:vector :int] :item :int :results [:vector :int]})
                   (orc/map-each "each" :from :items :as :item :into :results :parallel 2
                     (orc/code "double" :fn "ai.obney.orc.ontology.origin-windows-test/double-item"
                       :reads [:item] :writes [:item])))
        sheet (orc/build-workflow! ctx workflow)
        result (orc/execute ctx sheet {:items items} :timeout-ms 30000)]
    (is (= :success (:status result)))
    [sheet (:trace-id result)]))

(deftest many-observations-on-one-tick-share-their-scope-per-gather
  (with-ctx [ctx _provider]
    (let [[sheet tick] (run-map! ctx (vec (range 20)))
          gather #(processors/gather-learning-evidence ctx :node-type :leaf)
          before (:recent-events (gather))
          node (:node-id (first before))]
      (is (= 20 (count before)))
      (is (every? #(nil? (:judge-scores %)) before))
      (command! ctx {:command/name :evaluation/record-judge-score
                     :sheet-id sheet :tick-id tick :node-id node
                     :judge-name "quality" :judge-config {} :score 0.75
                     :feedback "later" :dimensions []})
      (let [[result reads] (observe-learning-reads ctx gather)
            facts (:recent-events result)]
        (is (= before (mapv #(dissoc % :judge-scores) facts)))
        (is (every? #(= ["later"] (mapv :feedback (:judge-scores %))) facts))
        (doseq [kind [:sheet/node-execution-completed :judge/score-emitted]]
          (let [tagged (filter #(and (contains? (:types %) kind)
                                     (contains? (:tags %) [:tick tick])) reads)]
            (is (= 1 (count tagged)) (pr-str tagged))))))))

(deftest each-chosen-observation-keeps-its-own-mapped-input-and-output
  (with-ctx [ctx _provider]
    (let [[sheet tick] (run-map! ctx [3 8 13])
          gather #(processors/gather-learning-evidence (assoc ctx :on-demand? true) %1 %2)
          node (:node-id (first (:recent-events (gather :node-type :leaf))))]
      (is (uuid? node))
      (doseq [[kind id] [[:node-type :leaf] [:node-instance [sheet node]]]]
        (let [[result reads] (observe-learning-reads ctx #(gather kind id))
              nodes (mapcat :nodes (:learning-runs result))
              values (map #(vector (get-in % [:inputs :item]) (get-in % [:outputs :item])) nodes)
              writes (filter #(and (contains? (:types %) :sheet/execution-value-written)
                                   (contains? (:tags %) [:tick tick])) reads)]
          (is (= 3 (count nodes)))
          (is (= [[3 6] [8 16] [13 26]] (sort values)))
          (is (= 1 (count writes)) (pr-str writes)))))))

(deftest a-missing-mapped-file-excludes-only-that-observation
  (let [objects (atom {})
        files (reify files/FileStore
                (start [this] this)
                (stop [this] this)
                (put-file [_ {:keys [file-id file-contents]}]
                  (swap! objects assoc file-id file-contents)
                  {})
                (get-file [_ {:keys [file-id]}] (get @objects file-id))
                (locate-file [_ {:keys [file-id]}] {:file-id file-id}))]
    (h/with-async-test-context [ctx {:processor-namespaces #{"sheet"}
                                     :context {:orc/value-storage {:type :file-store}
                                               :orc/file-store files}}]
      (let [[_ tick] (run-map! ctx [3 8 13])
            _ (is (h/settle-until! #(h/trace-stored? ctx tick)))
            ids (into [] (keep #(when (and (= :item (:key %)) (not (:input-seed? %)))
                                  (get-in % [:value-reference :file-id])))
                      (h/read-tick-events ctx tick))]
        (is (= 3 (count (distinct ids))))
        (swap! objects dissoc (second ids))
        (let [ev (processors/gather-learning-evidence (assoc ctx :on-demand? true) :node-type :leaf)
              nodes (mapcat :nodes (:learning-runs ev))]
          (is (= 3 (count (:recent-events ev))))
          (is (= [:values-unavailable] (mapv :reason (:excluded-runs ev))))
          (is (= 2 (count (distinct nodes))))
          (is (every? #(= (* 2 (get-in % [:inputs :item])) (get-in % [:outputs :item])) nodes)))))))

(deftest origin-groups-follow-the-first-recorded-start-without-broad-reads
  (with-ctx [ctx _provider]
    (let [sheet (orc/build-workflow! ctx leaf-workflow)
          ticks (repeatedly 32 random-uuid)
          source (run-tick! ctx sheet)
          gather #(processors/gather-learning-evidence % :tree-fingerprint "origin-batch")
          starts (fn [requests]
                   (filter #(contains? (:types (first %)) :sheet/tree-tick-started) requests))]
      (doseq [[i tick] (map-indexed vector ticks)]
        (bookend! ctx sheet tick source "origin-batch" (inc i)))
      (is (= 32 (count (:recent-events (gather ctx)))))
      (is (empty? (:recent-events (gather (assoc ctx :tenant-id (random-uuid))))))
      (is (= (first ticks) (run-tick! ctx sheet :tick-id (first ticks)
                                      :assessment-origin {:assessment-id (random-uuid)})))
      (bookend! ctx sheet (random-uuid) source "origin-batch" 33)
      (let [[result _ requests] (observe-learning-reads ctx #(gather ctx))
            batches (starts requests)]
        (is (= (range 2 34) (map :duration-ms (:recent-events result))))
        (is (= 32 (:success-count (::processors/aggregate (meta result)))))
        (is (<= 1 (count batches) 4) (pr-str (map count batches)))
        (is (= 34 (count (into #{} (map :tags) (apply concat batches)))))
        (is (every? #(and (seq (:tags %)) (= (:tenant-id ctx) (:tenant-id %)))
                    (apply concat batches)))
        (is (some #(and (:after %) (= #{[:tick source]} (:tags %))) (apply concat batches)))))))

(defn- classify!
  "A task classified into `tree-class`, for the campaign of `tick`, with its
   Phase-2 bookend marked by `duration-ms`."
  [ctx sheet tick tree-class duration-ms]
  (command! ctx {:command/name :classification/assign-task-class
                 :source-sheet-id sheet :source-tick-id tick :source-node-id (random-uuid)
                 :assigned-tree-id tree-class :confidence 0.9 :top-candidates []
                 :reasoning "ow" :was-fresh-mint? false})
  (bookend! ctx sheet (random-uuid) tick (str "fp-" duration-ms) duration-ms))

(deftest a-tree-class-window-and-baseline-hold-the-plain-run-only
  (with-ctx [ctx _provider]
    (let [{:keys [sheet plain optimization assessment]} (three-ticks! ctx)
          tree-class (random-uuid)]
      (classify! ctx sheet plain tree-class 11)
      (classify! ctx sheet optimization tree-class 22)
      (classify! ctx sheet assessment tree-class 33)
      (let [ev (processors/gather-learning-evidence ctx :tree-class tree-class)
            agg (aggregate ctx :tree-class tree-class)]
        (is (= [plain] (mapv :source-tick-id (:recent-events ev))))
        (is (= #{11} (into #{} (keep #(get-in % [:execution :duration-ms])) (:recent-events ev))))
        (is (= 1 (:total-assignments agg)))
        (is (= 1 (:success-count agg)))
        (is (= 1 (:distinct-tree-shapes agg)))
        (is (empty? (exclusions ctx :tree-class tree-class)))))))

(deftest the-workflow-window-still-holds-the-plain-run-only
  (with-ctx [ctx _provider]
    (let [{:keys [sheet plain]} (three-ticks! ctx)
          ev (processors/gather-learning-evidence ctx :workflow sheet)]
      (is (= [plain] (mapv :tick-id (:recent-events ev)))))))

(deftest node-window-selects-own-evidence
  (with-ctx [ctx _provider]
    (let [{:keys [plain]} (three-ticks! ctx)
          sheet (random-uuid)
          node (random-uuid)
          read! es/read
          thread (Thread/currentThread)
          requests (atom [])]
      (complete-researcher! ctx sheet node plain 11)
      (let [window (with-redefs [es/read (fn [store q]
                                           (when (= thread (Thread/currentThread))
                                             (swap! requests into (if (vector? q) q [q])))
                                           (read! store q))]
                     (processors/gather-learning-evidence ctx :node-instance [sheet node]))]
        (is (= #{11} (durations (:recent-events window))))
        (is (= 1 (count (filter #(and (= #{:sheet/tree-tick-started} (:types %))
                                     (= #{[:tick plain]} (:tags %))) @requests))))
        (is (empty? (filter #(and (some #{:sheet/node-execution-completed :judge/score-emitted}
                                       (:types %))
                                  (empty? (:tags %))
                                  (nil? (:after %))) @requests)))))))

(deftest learning-replays-scored-node-evidence-after-restart
  (let [path (str (System/getProperty "java.io.tmpdir") "/orc-window-" (random-uuid) ".sqlite")
        opts {:event-store-conn {:type :sqlite :database-file path :maximum-pool-size 3}}
        sheet (random-uuid)
        node (random-uuid)
        window (fn [ctx] (:recent-events (processors/gather-learning-evidence ctx :node-instance [sheet node])))]
    (try
      (let [stored (h/with-async-test-context [ctx opts]
                     (let [{:keys [plain assessment]} (three-ticks! ctx)]
                       (doseq [[tick duration] [[plain 11] [assessment 22]]]
                         (complete-researcher! ctx sheet node tick duration)
                         (is (seq (:command-result/events
                                   (command! ctx {:command/name :evaluation/record-judge-score
                                                  :sheet-id sheet :node-id node :tick-id tick
                                                  :judge-name "quality" :judge-config {} :score 0.8
                                                  :feedback "Evidence verified" :dimensions []})))))
                       (window ctx)))]
        (is (= [11] (mapv :duration-ms stored)))
        (is (= [0.8] (mapv :score (:judge-scores (first stored)))))
        (h/with-async-test-context [ctx opts]
          (is (= stored (window ctx)))
          (let [read! es/read
                thread (Thread/currentThread)]
            (with-redefs [es/read (fn [store q]
                                    (if (and (= thread (Thread/currentThread))
                                             (= #{:sheet/node-execution-completed} (:types q))
                                             (= #{[:node node]} (:tags q)))
                                      {:cognitect.anomalies/category :cognitect.anomalies/unavailable}
                                      (read! store q)))]
              (is (thrown? clojure.lang.ExceptionInfo (window ctx)))))))
      (finally
        (doseq [suffix ["" "-wal" "-shm"]]
          (clojure.java.io/delete-file (str path suffix) true))))))
