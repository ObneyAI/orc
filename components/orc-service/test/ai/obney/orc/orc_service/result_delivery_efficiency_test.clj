(ns ai.obney.orc.orc-service.result-delivery-efficiency-test
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is]]))

(deftest result-delivery-reuses-root-completions-for-usage-and-node-trace
  (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "delivery"
                  (sheet/blackboard {:summary :string})
                  (sheet/repl-researcher "researcher"
                    :instruction "Finish deterministically."
                    :writes [:summary] :max-iterations 1 :rlm {:checkpointed? true} :model "deterministic-model")))
          result (with-redefs [llm/predict (fn [_ _ _ _]
                                            {:outputs {:code "(final! {:summary \"ok\"})"}
                                             :usage {:prompt_tokens 2 :completion_tokens 1 :total_tokens 3}})]
                   (sheet/execute ctx sid {} :timeout-ms 15000))
          tid (:trace-id result)
          terminal (first (filter #(= :sheet/tree-tick-completed (:event/type %))
                                  (h/read-tick-events ctx tid)))
          completion (logic/register-completion! tid)
          owner (Thread/currentThread)
          read! es/read
          reads (atom [])]
      (is (= :success (:status result)))
      (is (= 3 (get-in result [:usage :total-tokens])))
      (is (= 3 (reduce + (map :total-tokens (vals (get-in result [:usage :by-node]))))))
      (is (= "ok" (get-in result [:node-trace 0 :writes :summary])))
      (logic/add-usage! tid (:usage result))
      (with-redefs [es/read (fn [store q]
                              (when (and (= owner (Thread/currentThread))
                                         (= #{[:tick tid]} (:tags q))
                                         (some #{:sheet/node-execution-completed
                                                 :sheet/execution-value-written
                                                 :sheet/execution-value-referenced}
                                               (:types q))
                                         (nil? (:after q)))
                                (swap! reads conj q))
                              (read! store q))]
        (processors/deliver-execution-result (assoc ctx :event terminal)))
      (let [replayed (deref completion 2000 nil)]
        (is (= tid (get-in replayed [:output-sources :summary :tick-id])))
        (is (= (dissoc result :duration-ms) (dissoc replayed :output-sources))))
      (is (= [#{:sheet/node-execution-completed :sheet/execution-value-written
                :sheet/execution-value-referenced}] (mapv :types @reads))))))

(deftest delivery-read-failure-cannot-become-empty-outputs
  (h/with-async-test-context [ctx]
    (let [event {:tick-id (random-uuid) :root-status :success}
          read! es/read]
      (with-redefs [es/read (fn [store q]
                              (if (and (contains? (:types q) :sheet/node-execution-completed)
                                       (= #{[:tick (:tick-id event)]} (:tags q)))
                                {:cognitect.anomalies/category :cognitect.anomalies/fault}
                                (read! store q)))]
        (is (thrown-with-msg? clojure.lang.ExceptionInfo #"Cannot read delivery events"
                              (processors/deliver-execution-result (assoc ctx :event event))))))))

(deftest legacy-delivery-preserves-inline-outputs-with-a-single-read
  (h/with-async-test-context [ctx]
    (let [tid (random-uuid)
          event {:tick-id tid :root-status :success :outputs {:legacy "ok"}}
          completion (logic/register-completion! tid)
          reads (atom [])
          read! es/read]
      (with-redefs [es/read (fn [store q]
                              (when (and (= #{[:tick tid]} (:tags q))
                                         (contains? (:types q) :sheet/node-execution-completed))
                                (swap! reads conj q))
                              (read! store q))]
        (processors/deliver-execution-result (assoc ctx :event event)))
      (is (= (:outputs event) (:outputs (deref completion 2000 nil))))
      (is (= 1 (count @reads))))))

(defn finish [_] {:value "ok"})

(deftest root-completions-skip-delegate-handback
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "ordinary-root"
                  (sheet/blackboard {:value :string})
                  (sheet/code "done"
                    :fn "ai.obney.orc.orc-service.result-delivery-efficiency-test/finish"
                    :writes [:value])))
          result (sheet/execute ctx sid {} :timeout-ms 15000)
          tid (:trace-id result)
          terminal (first (filter #(= :sheet/tree-tick-completed (:event/type %))
                                  (h/read-tick-events ctx tid)))
          read! es/read
          caller (Thread/currentThread)
          reads (atom [])]
      (is (= {:value "ok"} (:outputs result)))
      (is (= :success (:root-status terminal)))
      (is (h/settle-until! #(h/trace-stored? ctx tid)))
      (rmp/l1-clear!)
      (with-redefs [es/read (fn [store q]
                              (when (and (= caller (Thread/currentThread))
                                         (= #{[:tick tid]} (:tags q)))
                                (swap! reads conj (:types q)))
                              (read! store q))]
        (processors/deliver-delegate-child-completion (assoc ctx :event terminal)))
      (is (seq @reads))
      (is (false? (h/l1-retained? ctx :sheet/tick-routing {:tags #{[:tick tid]}}))
          "Late handback must release the routing entry it used")
      (is (every? #(= #{:sheet/tree-tick-started} %) @reads)
          "The handback checks routing only. No terminal replay, values or full context."))))

(defn- delivery-command [sid tid fields]
  (merge {:command/id (random-uuid) :command/timestamp (time/now)
          :sheet-id sid :tick-id tid}
         fields))

(defn- child-result [sid tid nid child inputs]
  (delivery-command sid tid
    {:command/name :sheet/complete-node-execution :node-id nid :node-type :delegate
     :completion-id child :inputs inputs :status :success :writes {:value "done"}}))

(defn- start-parent! [ctx]
  (let [child (sheet/build-workflow! ctx
                (sheet/workflow "delegate-output"
                  (sheet/blackboard {:value :string})
                  (sheet/code "finish"
                    :fn "ai.obney.orc.orc-service.result-delivery-efficiency-test/finish"
                    :writes [:value])))
        sid (sheet/build-workflow! ctx
              (sheet/workflow "delegate-owner"
                (sheet/blackboard {:value :string})
                (sheet/delegate "child" :target-sheet-id child :writes [:value])))
        tid (random-uuid)
        start (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tid) :inputs {}))
        nid (some #(get-in % [:execution-snapshot :root-node-id]) (:command-result/events start))]
    (is (uuid? nid))
    [sid tid nid]))

(deftest delegate-retries-only-check-new-parent-completions
  (h/with-async-test-context [ctx {:processor-namespaces #{}}]
    (let [[sid tid nid] (start-parent! ctx)
          children (vec (repeatedly 32 random-uuid))
          finish! #(h/run-command ctx (child-result sid tid nid %1 %2))
          position #(es/head (:event-store ctx) (:tenant-id ctx))
          retry! (fn [inputs]
                   (let [before (position)
                         retry (finish! (first children) inputs)]
                     (is (nil? (:cognitect.anomalies/category retry)))
                     (is (empty? (:command-result/events retry)))
                     (is (= before (position)) "A retry cannot append an empty transaction")))
          stream? #(and (= #{[:tick tid]} (:tags %))
                        (= #{:sheet/node-execution-completed} (:types %)))
          calls (atom 0) rows (atom 0) guards (atom 0) guard-rows (atom 0)
          counted (fn [counter events]
                    (eduction (map (fn [e] (swap! counter inc) e)) events))
          read! es/read append! es/append
          check (fn [predicate]
                  (fn [events] (predicate (counted guard-rows events))))
          fresh {:ai.obney.orc.orc-service.core.todo-processors/tick-iteration 2}]
      (with-redefs [es/read (fn [store q]
                              (let [events (read! store q)]
                                (if (stream? q)
                                  (do (swap! calls inc) (counted rows events))
                                  events)))
                    es/append (fn [store args]
                                (if (and (= #{[:tick tid]} (get-in args [:cas :tags]))
                                         (= #{:sheet/node-execution-completed :sheet/tick-cancelled
                                              :sheet/tree-tick-completed}
                                            (get-in args [:cas :types])))
                                  (do (swap! guards inc)
                                      (append! store (update-in args [:cas :predicate-fn] check)))
                                  (append! store args)))]
        (doseq [child children]
          (is (= 1 (count (filter :completion-id (:command-result/events (finish! child {})))))))
        (rmp/l1-clear!)
        (retry! {:changed "ignored"})
        (is (= 1 (count (filter :completion-id (:command-result/events (finish! (first children) fresh))))))
        (retry! fresh))
      (let [events (h/read-tick-events ctx tid)]
        (is (= (conj children (first children)) (vec (keep :completion-id events))))
        (is (= 33 (count (filter #(= :sheet/execution-value-written (:event/type %)) events)))))
      (is (pos? @calls))
      (is (= 33 @guards))
      (is (= 33 @rows) "Each prior completion is consumed once, including after clearing memory")
      (is (zero? @guard-rows) "The atomic guard reads only concurrent completions"))))

(deftest concurrent-child-result-cannot-cross-the-checked-boundary
  (h/with-async-test-context [ctx {:processor-namespaces #{}}]
    (let [[sid tid nid] (start-parent! ctx)
          child (random-uuid)
          parent (random-uuid)
          visit {:ai.obney.orc.orc-service.core.todo-processors/map-each-parent parent
                 :ai.obney.orc.orc-service.core.todo-processors/map-each-index 0}
          sibling (assoc visit :ai.obney.orc.orc-service.core.todo-processors/map-each-index 1)
          handback #(h/run-command ctx (child-result sid tid nid child %))
          _ (is (seq (:command-result/events (handback sibling))))
          prior (first (filter :completion-id (h/read-tick-events ctx tid)))
          checked-head (es/head (:event-store ctx) (:tenant-id ctx))
          append! es/append
          armed? (atom true)
          bound (atom nil)
          winner (atom nil)
          losing (with-redefs [es/append
                               (fn [store args]
                                 (when (and (some :completion-id (:events args))
                                            (compare-and-set! armed? true false))
                                   (reset! bound (get-in args [:cas :after]))
                                   (reset! winner (handback visit)))
                                 (append! store args))]
                   (handback visit))]
      (is (uuid? (:event/id prior)))
      (is (pos? (compare checked-head (:event/id prior)))
          "The tenant head includes the prior completion's transaction marker")
      (is (= checked-head @bound) "The guard starts immediately before the concurrent winner")
      (let [recorded (last (filter :completion-id (h/read-tick-events ctx tid)))]
        (is (= visit (:inputs recorded)))
        (is (neg? (compare @bound (:event/id recorded)))))
      (is (seq (:command-result/events @winner)))
      (is (= :cognitect.anomalies/conflict (:cognitect.anomalies/category losing)))
      (rmp/l1-clear!)
      (is (empty? (:command-result/events (handback sibling))))
      (is (empty? (:command-result/events (handback visit))))
      (let [events (h/read-tick-events ctx tid)]
        (is (= [sibling visit] (mapv :inputs (filter :completion-id events))))
        (is (= 2 (count (filter #(= :sheet/execution-value-written (:event/type %)) events))))))))

(defn- record-family! [ctx n]
  (let [sid (sheet/build-workflow! ctx
              (sheet/workflow "family charges"
                (sheet/blackboard {:value :string})
                (sheet/code "finish"
                  :fn "ai.obney.orc.orc-service.result-delivery-efficiency-test/finish"
                  :writes [:value])))
        start! (fn [parent]
                 (let [tid (random-uuid)
                       cmd (assoc (h/make-tick-tree-command sid :tick-id tid) :inputs {})
                       response (h/run-command ctx (cond-> cmd parent (assoc :parent-tick-id parent)))
                       id (some #(get-in % [:execution-snapshot :root-node-id]) (:command-result/events response))]
                   (when-not (uuid? id) (throw (ex-info "Missing workflow start" response)))
                   [tid id]))
        [root :as head] (start! nil)
        children (mapv (fn [_] (start! root)) (range n))
        grandchild (start! (ffirst children))
        charges {:prompt_tokens 1 :completion_tokens 2 :total_tokens 3 :cost 0.25}
        own {:prompt-tokens 4 :completion-tokens 2 :total-tokens 6 :cost 0.5}
        finish! (fn [[tid nid] value]
                  (let [command (cond-> {:command/name :sheet/complete-node-execution
                                         :node-id nid :status :success :writes {:value value}
                                         :usage charges}
                                  (= root tid) (assoc :usage {:total-tokens 999} :own-usage own))
                        reply (h/run-command ctx (delivery-command sid tid command))]
                    (or (some #(when (= :sheet/node-execution-completed (:event/type %)) %)
                              (:command-result/events reply))
                        (throw (ex-info "Missing completion" reply)))))
        ordered (vec (concat [grandchild] children [head]))
        values (mapv #(str "result-" %) (range (count ordered)))]
    (finish! (start! nil) "unrelated")
    {:root root :sheet sid :values values :ticks (mapv first ordered)
     :events (mapv finish! ordered values)}))

(defn- observe-family-reads [ctx f]
  (let [read! es/read
        caller (Thread/currentThread)
        requests (atom [])
        result (with-redefs [es/read (fn [store q]
                                      (when (= caller (Thread/currentThread))
                                        (swap! requests conj (if (vector? q) q [q])))
                                      (read! store q))]
                 (f))]
    (is (every? #(= (:tenant-id ctx) (:tenant-id %)) (mapcat identity @requests)))
    [result @requests]))

(deftest usage-batches-siblings-and-counts-own-usage-once
  (h/with-async-test-context [ctx {:processor-namespaces #{}}]
    (let [{:keys [root ticks]} (record-family! ctx 129)
          [usage requests] (observe-family-reads ctx #(sheet/get-family-usage ctx root))
          by-type (group-by (comp :types first) requests)]
      (is (= {:prompt-tokens 134 :completion-tokens 262 :total-tokens 396 :cost 33.0} usage))
      (is (= {:prompt-tokens 0 :completion-tokens 0 :total-tokens 0}
             (sheet/get-family-usage ctx (random-uuid))))
      (is (= 6 (count requests)))
      (doseq [[type tag sizes] [[:sheet/tree-tick-started :parent-tick [1 1 1 128]]
                                [:sheet/node-execution-completed :tick [3 128]]]]
        (let [batches (get by-type #{type})
              filters (mapcat identity batches)]
          (is (= sizes (sort (map count batches))))
          (is (every? #(= #{type} (:types %)) filters))
          (is (= (frequencies (map #(hash-set [tag %]) ticks))
                 (frequencies (map :tags filters)))))))))

(deftest delivery-keeps-sibling-writes-with-their-own-ticks
  (h/with-async-test-context [ctx {:processor-namespaces #{}}]
    (let [{:keys [root sheet values ticks events]} (record-family! ctx 5)
          reply (h/run-command ctx
                  (delivery-command sheet root
                    {:command/name :sheet/emit-tick-completed :root-status :success}))
          terminal (some #(when (= :sheet/tree-tick-completed (:event/type %)) %)
                         (:command-result/events reply))
          _ (is (= root (:tick-id terminal)))
          pending (logic/register-completion! root)
          [_ requests] (observe-family-reads ctx
                         #(processors/deliver-execution-result (assoc ctx :event terminal)))
          delivered (deref pending 2000 nil)
          trace (:node-trace delivered)
          reads (filter #(and (contains? (:types (first %)) :sheet/node-execution-completed)
                              (nil? (:after (first %)))) requests)]
      (is (= :success (:status delivered)))
      (is (= {:value (peek values)} (:outputs delivered)))
      (is (= ticks (mapv :tick-id trace)))
      (is (= values (mapv #(get-in % [:writes :value]) trace)))
      (is (= (mapv :usage events) (mapv :usage trace)))
      (is (= [1 6] (sort (map count reads))))
      (is (= (frequencies (map #(hash-set [:tick %]) ticks))
             (frequencies (map :tags (mapcat identity reads))))))))

(defn append-mark [{:keys [inputs]}]
  {:value (str (:value inputs) "!")})

(deftest sibling-family-details-use-the-recorded-tick-and-output
  (h/with-async-test-context [ctx]
    (let [child (sheet/build-workflow! ctx
                  (sheet/workflow "reused child"
                    (sheet/blackboard {:value :string})
                    (sheet/code "mark"
                      :fn "ai.obney.orc.orc-service.result-delivery-efficiency-test/append-mark"
                      :reads [:value] :writes [:value])))
          parent (sheet/build-workflow! ctx
                   (sheet/workflow "repeated child"
                     (sheet/blackboard {:value :string})
                     (apply sheet/sequence "series"
                            (for [name ["first" "second" "third"]]
                              (sheet/delegate name :target-sheet-id child
                                :reads [:value] :writes [:value])))))
          result (sheet/execute ctx parent {:value "x"} :timeout-ms 30000)
          root (:trace-id result)
          _ (is (= :success (:status result)))
          _ (is (= {:value "x!!!"} (:outputs result)))
          _ (is (h/settle-until! #(h/trace-stored? ctx root)))
          _ (rmp/l1-clear!)
          [family requests] (observe-family-reads ctx #(sheet/get-execution-family ctx root))
          children (filterv #(= child (:sheet-id %)) family)
          ticks (mapv :tick-id children)
          outputs ["x!" "x!!" "x!!!"]
          trace (filterv #(= child (:sheet-id %)) (:node-trace result))]
      (is (= ["mark" "first" "mark" "second" "mark" "third" "series"] (mapv :node-name family)))
      (is (= 3 (count (set ticks))))
      (is (every? #(= root (:parent-tick-id %)) children))
      (is (= ["x" "x!" "x!!"] (mapv #(get-in % [:inputs :value]) children)))
      (is (= outputs (mapv #(get-in % [:outputs :value]) children)))
      (is (= ticks (mapv :tick-id trace)))
      (is (= outputs (mapv #(get-in % [:writes :value]) trace)))
      (is (= 4 (count requests)))
      (let [tick-queries (filter #(= :tick (ffirst (:tags %))) (mapcat identity requests))]
        (is (every? #(= #{:sheet/tree-tick-started
                          :sheet/node-execution-started :sheet/node-execution-completed
                          :sheet/execution-value-written :sheet/execution-value-referenced
                          :sheet/execution-value-rejected :rlm/researcher-effect-claimed
                          :rlm/researcher-effect-completed :rlm/researcher-effect-indeterminate}
                        (:types %))
                    tick-queries)))
      (doseq [tag [:parent-tick :tick]]
        (let [batches (filter #(= tag (ffirst (:tags (first %)))) requests)]
          (is (= [1 3] (sort (map count batches))))
          (is (= (frequencies (map #(hash-set [tag %]) (conj ticks root)))
                 (frequencies (map :tags (mapcat identity batches))))))))))
