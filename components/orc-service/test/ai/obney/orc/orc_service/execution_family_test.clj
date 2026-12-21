(ns ai.obney.orc.orc-service.execution-family-test
  "S9a ExecutionFamilyIsQueryable: every node execution beneath an execution,
   including the executions of delegated workflows, is retrievable through the
   public interface in order, each with its node, instruction, status, resolved
   inputs and outputs, failure and tool evidence."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.llm.interface :as llm]
            [litellm.router :as router]
            [ai.obney.orc.orc-service.core.logic :as service-logic]
            [ai.obney.orc.orc-service.core.read-models :as service-read-models]))

(defn one [{:keys [inputs]}] {:mid (str "one:" (:request inputs))})
(defn two [{:keys [inputs]}] {:answer (str "two:" (:mid inputs))})
(defn inner [{:keys [inputs]}] {:answer (str "inner:" (:mid inputs))})
(defn per-item [{:keys [inputs]}] {:result (str "item:" (:item inputs))})
(defn big [_] {:mid (apply str (repeat (* 200 1024) \x))})
(defn measure [{:keys [inputs]}] {:answer (str (count (:mid inputs)))})

(def ^:private bb {:request [:string {:description "Input"}]
                   :mid [:string {:description "Intermediate"}]
                   :answer [:string {:description "Final answer"}]
                   :items [:vector [:string {:description "An item"}]]
                   :item [:string {:description "Current item"}]
                   :result [:string {:description "Item result"}]
                   :results [:vector {:description "Item results"} [:map {:closed true} [:result :string]]]})

(defn- fq [sym] (str "ai.obney.orc.orc-service.execution-family-test/" sym))

(defn- build-child! [ctx]
  (sheet/build-workflow! ctx
    (sheet/workflow "ef-child"
      (sheet/blackboard bb)
      (sheet/code "inner" :fn (fq "inner") :reads [:mid] :writes [:answer]))))


(defn- oracle-mismatches
  "The slow path as oracle: for each entry, the public per-entry value-log
   functions applied to the same completion event."
  [ctx family]
  (let [tenant (:tenant-id ctx)]
    (into []
          (mapcat
           (fn [{:keys [tick-id event-id node-name] :as entry}]
             (let [events (service-read-models/read-tick-events ctx tenant tick-id)
                   completed (some #(when (and (= :sheet/node-execution-completed (:event/type %))
                                               (= event-id (:event/id %)))
                                      %)
                                   events)
                   expect {:inputs (service-read-models/resolve-reads ctx tenant tick-id completed)
                           :outputs (service-read-models/resolve-writes ctx tenant tick-id completed)
                           :rejected-outputs (not-empty (service-logic/rejected-writes-for events completed))}
                   actual {:inputs (:inputs entry)
                           :outputs (:outputs entry)
                           :rejected-outputs (:rejected-outputs entry)}]
               (when (not= expect actual)
                 [{:node node-name :expected expect :actual actual}]))))
          family)))

(defn- family-of
  "get-execution-family, asserting every entry's resolved values equal the
   per-entry value-log oracle."
  [ctx trace-id & opts]
  (let [family (apply sheet/get-execution-family ctx trace-id opts)]
    (is (seq family) "the family is not empty")
    (is (empty? (oracle-mismatches ctx family))
        (pr-str (take 1 (oracle-mismatches ctx family))))
    family))

(defn- names [entries] (mapv :node-name entries))

(deftest the-family-lists-every-execution-in-completion-order-across-delegates
  (h/with-async-test-context [ctx]
    (let [child (build-child! ctx)
          parent (sheet/build-workflow! ctx
                   (sheet/workflow "ef-parent"
                     (sheet/blackboard bb)
                     (sheet/sequence "root"
                       (sheet/code "one" :fn (fq "one") :reads [:request] :writes [:mid])
                       (sheet/delegate "del" :target-sheet-id child
                         :reads [:mid] :writes [:answer]))))
          result (sheet/execute ctx parent {:request "hi"} :timeout-ms 60000)
          family (family-of ctx (:trace-id result))
          by-name (into {} (map (juxt :node-name identity)) family)]
      (is (= :success (:status result)) (pr-str result))
      (is (= ["one" "inner" "del" "root"] (names family))
          "every execution, in durable completion order, children before their parent")
      (testing "resolved input and output VALUES"
        (is (= {:request "hi"} (:inputs (by-name "one"))))
        (is (= {:mid "one:hi"} (:outputs (by-name "one"))))
        (is (= {:mid "one:hi"} (:inputs (by-name "inner"))))
        (is (= {:answer "inner:one:hi"} (:outputs (by-name "inner")))))
      (testing "identity, kind and status"
        (is (= :success (:status (by-name "one"))))
        (is (= :sequence (:node-type (by-name "root"))))
        (is (= :delegate (:node-type (by-name "del"))))
        (is (= (:id (some #(when (= "one" (:name %)) %) (sheet/get-nodes-for-sheet ctx parent)))
               (:node-id (by-name "one"))))
        (is (every? #(some? (:completed-at %)) family)))
      (testing "the delegated execution carries its parent tick"
        (is (= (:trace-id result) (:parent-tick-id (by-name "inner"))))
        (is (= (:trace-id result) (:tick-id (by-name "one"))))
        (is (not= (:trace-id result) (:tick-id (by-name "inner"))))
        (is (nil? (:parent-tick-id (by-name "one"))))))))

(deftest a-failed-leaf-carries-its-failure-kind-and-provider-evidence
  (h/with-async-test-context [ctx]
    (with-redefs [router/completion
                  (fn [& _]
                    {:id "gen-finish-error"
                     :model "deterministic-model"
                     :usage {:prompt_tokens 7 :completion_tokens 0 :total_tokens 7}
                     :choices [{:finish-reason :error
                                :native-finish-reason "MALFORMED_FUNCTION_CALL"
                                :message {:content nil}}]})]
      (let [parent (sheet/build-workflow! ctx
                     (sheet/workflow "ef-failure"
                       (sheet/blackboard bb)
                       (sheet/sequence "root"
                         (sheet/llm "ask" :instruction "Answer the request."
                           :reads [:request] :writes [:answer]
                           :options {:use-function-calling? true :max-retries 0 :retry-delay-ms 1}))))
            result (sheet/execute (assoc ctx :llm-provider :deterministic-provider)
                                  parent {:request "hi"} :timeout-ms 60000)
            family (family-of ctx (:trace-id result))
            ask (some #(when (= "ask" (:node-name %)) %) family)]
        (is (= :failure (:status result)))
        (is (= :failure (:status ask)))
        (is (= :provider-finish-error (get-in ask [:failure :kind])))
        (is (= "MALFORMED_FUNCTION_CALL" (get-in ask [:failure :provider-evidence :native-finish-reason])))
        (is (string? (get-in ask [:failure :message])) (pr-str (:failure ask)))
        (is (= "Answer the request." (:instruction ask)))))))

(deftest map-each-iterations-are-distinct-entries
  (h/with-async-test-context [ctx]
    (let [parent (sheet/build-workflow! ctx
                   (sheet/workflow "ef-map-each"
                     (sheet/blackboard bb)
                     (sheet/map-each "each" :from :items :as :item :into :results
                       (sheet/code "per-item" :fn (fq "per-item") :reads [:item] :writes [:result]))))
          result (sheet/execute ctx parent {:items ["a" "b" "c"]} :timeout-ms 60000)
          family (family-of ctx (:trace-id result))
          iterations (filterv #(= "per-item" (:node-name %)) family)
          expected-rows [{:result "item:a"} {:result "item:b"} {:result "item:c"}]
          events (sheet/value-log-read-tick-events ctx (:tenant-id ctx) (:trace-id result))
          aggregate-writes (filter #(and (= :sheet/execution-value-written (:event/type %))
                                         (= :results (:key %))) events)]
      (is (= :success (:status result)) (pr-str result))
      (is (= expected-rows (get-in result [:outputs :results])))
      (is (= [expected-rows] (mapv :value aggregate-writes)))
      (is (= 3 (count iterations)))
      (is (= 3 (count (distinct (map :exec-context iterations)))) "distinct exec-contexts")
      (is (= #{"item:a" "item:b" "item:c"} (set (map #(get-in % [:outputs :result]) iterations))))
      (is (= #{{:item "a"} {:item "b"} {:item "c"}} (set (map :inputs iterations)))))))

(deftest node-id-scopes-the-family-to-the-executions-beneath-one-composite
  (h/with-async-test-context [ctx]
    (let [child (build-child! ctx)
          parent (sheet/build-workflow! ctx
                   (sheet/workflow "ef-scope"
                     (sheet/blackboard bb)
                     (sheet/sequence "root"
                       (sheet/code "one" :fn (fq "one") :reads [:request] :writes [:mid])
                       (sheet/sequence "sub"
                         (sheet/delegate "del" :target-sheet-id child
                           :reads [:mid] :writes [:answer])
                         (sheet/code "two" :fn (fq "two") :reads [:mid] :writes [:answer])))))
          result (sheet/execute ctx parent {:request "hi"} :timeout-ms 60000)
          node-id (fn [n] (:id (some #(when (= n (:name %)) %) (sheet/get-nodes-for-sheet ctx parent))))
          scoped (fn [n] (names (family-of ctx (:trace-id result) {:node-id (node-id n)})))]
      (is (= :success (:status result)) (pr-str result))
      (is (= ["inner" "del" "two"] (scoped "sub")) "descendants incl. the delegate's child tick, not sub itself")
      (is (= ["inner"] (scoped "del")) "a delegate's family is its child tick's executions")
      (is (= ["one" "inner" "del" "two" "sub"] (scoped "root"))))))

(deftest large-values-come-back-verbatim
  (h/with-async-test-context [ctx]
    (let [parent (sheet/build-workflow! ctx
                   (sheet/workflow "ef-big"
                     (sheet/blackboard bb)
                     (sheet/sequence "root"
                       (sheet/code "big" :fn (fq "big") :reads [] :writes [:mid])
                       (sheet/code "measure" :fn (fq "measure") :reads [:mid] :writes [:answer]))))
          result (sheet/execute ctx parent {} :timeout-ms 60000)
          family (family-of ctx (:trace-id result))
          by-name (into {} (map (juxt :node-name identity)) family)
          expected (apply str (repeat (* 200 1024) \x))]
      (is (= :success (:status result)) (pr-str result))
      (is (= expected (get-in by-name ["big" :outputs :mid])) "output verbatim, no truncation")
      (is (= expected (get-in by-name ["measure" :inputs :mid])) "input verbatim, no truncation")
      (is (= (str (count expected)) (get-in by-name ["measure" :outputs :answer]))))))

(defn- charge-tool [tool args & _]
  {:charged (str tool ":" (get args "amount" (:amount args)))})

(defn charging-child-leaf [{:keys [call-tool-fn]}]
  {:out (:charged (call-tool-fn "charge" {"amount" 5}))})

(deftest tool-receipts-and-generated-child-executions-are-in-the-family
  (h/with-async-test-context [ctx {:context {:llm-provider :test :call-tool-fn charge-tool}}]
    (let [parent (sheet/build-workflow! ctx
                   (sheet/workflow "ef-receipts"
                     (sheet/blackboard {:question :string :out :string})
                     (sheet/repl-researcher "researcher"
                       :instruction "Charge via a generated child."
                       :reads [:question] :writes [:out]
                       :mcp-tools ["charge"]
                       :tool-contracts {"charge" {:checkpoint-safe? true}}
                       :rlm {:checkpointed? true :recursive? false
                             :timeouts {:provider-ms 5000 :iteration-ms 20000 :campaign-ms 60000}}
                       :max-iterations 2)))]
      (with-redefs [llm/predict
                    (fn [& _]
                      {:outputs {:code (str "(emit-tree! [:sequence "
                                            "[:code {:fn \"" (fq "charging-child-leaf") "\" "
                                            ":reads [] :writes [:out]}] "
                                            "[:final {:keys [:out]}]])")}
                       :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}})]
        (let [result (sheet/execute ctx parent {:question "q"} :timeout-ms 60000)
              family (family-of ctx (:trace-id result))
              receipts (into [] (mapcat :tool-receipts) family)]
          (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
          (is (some #(= (:trace-id result) (:parent-tick-id %)) family)
              "the generated child tree's executions are part of the family")
          (is (= 1 (count receipts)) (pr-str receipts))
          (is (= :completed (:status (first receipts))))
          (is (= {:charged "charge:5"} (:result (first receipts)))))))))

(deftest event-store-reads-are-bounded-by-ticks-not-entries
  (h/with-async-test-context [ctx]
    (let [parent (sheet/build-workflow! ctx
                   (sheet/workflow "ef-reads"
                     (sheet/blackboard bb)
                     (sheet/map-each "each" :from :items :as :item :into :results
                       (sheet/code "per-item" :fn (fq "per-item") :reads [:item] :writes [:result]))))
          items (mapv #(str "i" %) (range 200))
          result (sheet/execute ctx parent {:items items} :timeout-ms 120000)
          caller (Thread/currentThread)
          reads (atom 0)
          real-read es/read
          family (with-redefs [es/read (fn [& args]
                                         (when (identical? caller (Thread/currentThread))
                                           (swap! reads inc))
                                         (apply real-read args))]
                   (sheet/get-execution-family ctx (:trace-id result)))
          iterations (filterv #(= "per-item" (:node-name %)) family)
          ticks (count (distinct (map :tick-id family)))]
      (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
      (is (= (mapv (fn [item] {:result (str "item:" item)}) items)
             (get-in result [:outputs :results])))
      (is (= 200 (count iterations)))
      (is (= (set items) (into #{} (map #(get-in % [:inputs :item])) iterations))
          "every iteration still resolves its own input")
      (is (= (set (map #(str "item:" %) items))
             (into #{} (map #(get-in % [:outputs :result])) iterations)))
      (is (pos? @reads) "the instrumentation observed the reads")
      (is (<= @reads (* 10 ticks))
          (str @reads " event-store reads for " ticks " tick(s) and " (count family) " entries")))))

(deftest execution-family-reuses-the-owned-start-in-each-tick
  (h/with-async-test-context [ctx]
    (let [child (build-child! ctx)
          parent (sheet/build-workflow! ctx
                   (sheet/workflow "family snapshots"
                     (sheet/blackboard bb)
                     (sheet/sequence "root"
                       (sheet/code "one" :fn (fq "one") :reads [:request] :writes [:mid])
                       (sheet/delegate "del" :target-sheet-id child
                         :reads [:mid] :writes [:answer]))))
          run (sheet/execute ctx parent {:request "hello"})
          caller (Thread/currentThread)
          reads (atom [])
          read! es/read
          family (with-redefs [es/read (fn [store query]
                                         (when (= caller (Thread/currentThread))
                                           (swap! reads conj query))
                                         (read! store query))]
                   (sheet/get-execution-family ctx (:trace-id run)))
          ticks (set (map :tick-id family))]
      (is (= :success (:status run)))
      (is (= ["one" "inner" "del" "root"] (names family)))
      (is (= 2 (count ticks)))
      (is (= (:trace-id run) (:parent-tick-id (second family))))
      (is (= {:mid "one:hello"} (:outputs (first family)) (:inputs (second family))))
      (is (= "inner:one:hello" (get-in (second family) [:outputs :answer])
             (get-in run [:outputs :answer])))
      (doseq [id ticks]
        (let [queries (filter #(= #{[:tick id]} (:tags %)) @reads)]
          (is (= 1 (count queries)) (pr-str queries))
          (is (= (:tenant-id ctx) (:tenant-id (first queries)))))))))

(def ^:private item-barrier (atom nil))

(defn synchronized-item [args]
  (let [^java.util.concurrent.CountDownLatch gate @item-barrier]
    (.countDown gate)
    (when-not (.await gate 5 java.util.concurrent.TimeUnit/SECONDS)
      (throw (ex-info "Expected all item workers to overlap" {})))
    (per-item args)))

(defn- check-map-reads [parallelism]
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "mapped output reads"
                  (sheet/blackboard bb)
                  (sheet/map-each "each" :from :items :as :item :into :results :parallel parallelism
                    (sheet/code "per-item" :fn (fq "synchronized-item") :reads [:item] :writes [:result]))))
          items (mapv #(str "item-" %) (range 32))
          tick (random-uuid)
          reads (atom [])
          read! es/read
          gate (java.util.concurrent.CountDownLatch. parallelism)
          _ (reset! item-barrier gate)
          result (with-redefs [es/read (fn [store q]
                                         (when (= #{[:tick tick]} (:tags q))
                                           (swap! reads conj q))
                                         (read! store q))]
                   (let [run (sheet/execute ctx sid {:items items} :tick-id tick :timeout-ms 30000)]
                     (is (h/settle-until! #(h/trace-stored? ctx tick)))
                     run))
          expected (mapv #(hash-map :result (str "item:" %)) items)
          family (sheet/get-execution-family ctx tick)
          aggregate (filter #(= "each" (:node-name %)) family)
          full (remove #(or (:types %) (:limit %) (:after %)) @reads)]
      (is (zero? (.getCount gate)))
      (is (= :success (:status result)))
      (is (= expected (get-in result [:outputs :results])))
      (is (= 33 (count family)))
      (is (= [expected] (mapv #(get-in % [:outputs :results]) aggregate)))
      (is (= (set items) (set (keep #(get-in % [:inputs :item]) family))))
      (is (seq @reads))
      (is (<= (count full) 5))
      (let [history (remove #(or (:limit %) (:after %)) @reads)
            completions (filter #(contains? (:types %) :sheet/node-execution-completed) history)
            outputs (filter #(contains? (:types %) :sheet/execution-value-written) history)
            single-inputs (filter #(and (:as-of %) (= 1 (:limit %)) (not (:types %))) @reads)]
        (is (<= (count completions) 6))
        (is (<= (count outputs) 6))
        (is (<= (count single-inputs) 3)))
      (let [contexts (filter #(= service-logic/tick-execution-context-events (:types %)) @reads)
            definitions (filter #(= #{:sheet/tree-tick-started} (:types %)) @reads)]
        (is (<= 1 (count contexts) (+ (count items) 12)))
        (is (<= 1 (count definitions) (+ (* 3 (count items)) 16)))))))

(deftest map-child-delivery-avoids-replaying-the-whole-tick-for-each-item
  (doseq [parallelism [1 4]]
    (testing (str parallelism " workers")
      (try (check-map-reads parallelism)
           (finally (reset! item-barrier nil))))))

(defn item-first [{:keys [inputs]}] {:mid (str "mid:" (:item inputs))})
(defn item-last [{:keys [inputs]}] {:result (str "result:" (:mid inputs))})

(deftest mapped-sequences-forward-only-the-current-item
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "composite map"
                  (sheet/blackboard bb)
                  (sheet/map-each "each" :from :items :as :item :into :results :parallel 4
                    (sheet/sequence "both"
                      (sheet/code "first" :fn (fq "item-first") :reads [:item] :writes [:mid])
                      (sheet/code "last" :fn (fq "item-last") :reads [:mid] :writes [:result])))))
          items (mapv #(str "i" %) (range 20))
          expected (mapv #(hash-map :result (str "result:mid:" %)) items)
          tick (random-uuid)
          reads (atom [])
          read! es/read
          run (with-redefs [es/read (fn [store q]
                                      (when (and (= #{[:tick tick]} (:tags q))
                                                 (not (or (:after q) (:limit q)))
                                                 (or (empty? (:types q))
                                                     (contains? (:types q) :sheet/execution-value-written)))
                                        (swap! reads conj q))
                                      (read! store q))]
                (let [run (sheet/execute ctx sid {:items items} :tick-id tick :timeout-ms 30000)]
                  (is (h/settle-until! #(h/trace-stored? ctx tick)))
                  run))
          family (group-by :node-name (sheet/get-execution-family ctx tick))
          last-id (:node-id (first (family "last")))
          events (filter #(= last-id (:node-id %)) (h/read-tick-events ctx tick))
          starts (filter #(= :sheet/node-execution-started (:event/type %)) events)
          completions (filter #(= :sheet/node-execution-completed (:event/type %)) events)
          read-io (sheet/value-log-resolve-executions ctx (:tenant-id ctx) tick completions)
          start (last starts)
          completion (some #(when (= (sheet/value-log-execution-key start)
                                     (sheet/value-log-execution-key %)) %) completions)
          detail (h/run-query ctx {:query/name :sheet/node-trace-detail :trace-id tick
                                   :trace-instance-id (:event/id start)})]
      (is (= :success (:status run)))
      (is (= expected (get-in run [:outputs :results])))
      (is (= {"each" 1 "both" 20 "first" 20 "last" 20}
             (update-vals family count)))
      (is (= (set items) (set (map #(get-in % [:inputs :item]) (family "first")))))
      (is (= (set (map #(str "mid:" %) items))
             (set (map #(get-in % [:inputs :mid]) (family "last")))))
      (is (= (set expected) (set (map :outputs (family "last"))) (set (map :outputs (family "both")))))
      (is (= [expected] (mapv #(get-in % [:outputs :results]) (family "each"))))
      (is (= 20 (count starts) (count completions) (count read-io)))
      (is (= (set (map #(str "mid:" %) items)) (set (map #(get-in % [:inputs :mid]) starts))))
      (is (= (select-keys (:inputs start) [:mid])
             (sheet/value-log-resolve-reads ctx (:tenant-id ctx) tick completion)
             (get-in detail [:query/result :inputs])))
      (doseq [event starts]
        (let [input (get-in event [:inputs :mid])
              pair {:inputs {:mid input} :outputs {:result (str "result:" input)}}]
          (is (= pair (get read-io (sheet/value-log-execution-key event))))))
      (is (<= 1 (count @reads) 12) (frequencies (map :types @reads))))))
