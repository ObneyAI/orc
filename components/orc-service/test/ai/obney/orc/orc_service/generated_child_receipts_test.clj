(ns ai.obney.orc.orc-service.generated-child-receipts-test
  "Generated from CheckpointedResearcherExecution GeneratedChildToolCallsAreCheckpointed
   (specs/orc-service.allium).

   A checkpointed researcher emits a child tree whose code leaf calls a
   checkpoint-safe tool and then parks forever on its first run. The test then
   simulates the process death: it stops the processors and forgets the
   in-flight work (`h/crash-test-processors!`), and restarts processors on a new
   instance id with a clock an hour later, so the dead worker's lease has
   expired. Recovery re-runs the child leaf and the execution's terminal result
   is read through `get-execution-result`. The tool's effect already completed,
   so its durable receipt must be returned instead of calling the tool again.
   The parked first leaf is released at the end to show its late return changes
   nothing. (A thrown Error is not a death: a live worker catches it and fails
   the node.)"
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def tool-calls (atom 0))
(def leaf-runs (atom 0))

(defn- charge-tool [tool args & _]
  (swap! tool-calls inc)
  {:charged (str tool ":" (get args "amount" (:amount args)))})

(def first-leaf-gate (atom (promise)))

(defn crashing-child-leaf
  "Generated child work: charge once, then (first run only) park forever, as a
   worker that never returns because its process is dead."
  [{:keys [call-tool-fn]}]
  (let [run (swap! leaf-runs inc)
        receipt (call-tool-fn "charge" {"amount" 5})]
    (when (= 1 run)
      @@first-leaf-gate)
    {:out (:charged receipt)}))

(defn- an-hour-later-fn []
  (.plusSeconds (java.time.Instant/now) 3600))

(defn- tool-claims [ctx]
  (filterv #(and (= :rlm/researcher-effect-claimed (:event/type %)) (= :tool (:kind %)))
           (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))))

(deftest generated-child-tool-effect-is-not-repeated-after-a-crash
  (reset! tool-calls 0)
  (reset! leaf-runs 0)
  (reset! first-leaf-gate (promise))
  (let [gate @first-leaf-gate
        ctx (h/create-async-test-context {:context {:llm-provider :test :call-tool-fn charge-tool
                                                    :orc/instance-id (random-uuid)}})
        base (dissoc ctx :processors)
        revived (atom nil)
        run (atom nil)]
    (try
      (let [definition
            (sheet/workflow "receipts-generated-child"
              (sheet/blackboard {:question :string :out :string})
              (sheet/repl-researcher "researcher"
                :instruction "Charge via a generated child."
                :reads [:question] :writes [:out]
                :mcp-tools ["charge"]
                :tool-contracts {"charge" {:checkpoint-safe? true}}
                :rlm {:checkpointed? true :recursive? false
                      :timeouts {:provider-ms 5000 :iteration-ms 20000 :campaign-ms 60000}}
                :max-iterations 2))
            sheet-id (sheet/build-workflow! ctx definition)
            tick-id (random-uuid)]
        (with-redefs [llm/predict
                      (fn [& _]
                        {:outputs {:code (str "(emit-tree! [:sequence "
                                              "[:code {:fn \"ai.obney.orc.orc-service.generated-child-receipts-test/crashing-child-leaf\" "
                                              ":reads [] :writes [:out]}] "
                                              "[:final {:keys [:out]}]])")}
                         :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}})]
          (reset! run (future (sheet/execute ctx sheet-id {:question "q"} :tick-id tick-id :timeout-ms 90000)))
          (is (h/settle-until! #(= 1 @leaf-runs) :timeout-ms 20000) "the child leaf ran and is parked")
          (is (h/settle-until! #(= 1 @tool-calls) :timeout-ms 20000)
              "the leaf counts its run before its tool call returns, so the call is awaited")
          (Thread/sleep 500)
          (h/crash-test-processors! ctx)
          (reset! revived (let [r (assoc base :orc/instance-id (random-uuid) :orc/clock-fn an-hour-later-fn)]
                            (assoc r :processors (h/start-test-processors r))))
          (is (h/settle-until!
               #(some :resumed? (sheet/resume-in-progress! @revived))
               :timeout-ms 20000)
              "the dead child leaf is recovered")
          (is (h/settle-until! #(some? (sheet/get-execution-result @revived tick-id)) :timeout-ms 60000)
              "the recovered execution reaches a terminal result")
          (let [result (sheet/get-execution-result @revived tick-id)]
            (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
            (is (= 2 @leaf-runs) "the child leaf ran again after recovery")
            (is (= 1 @tool-calls) "the completed effect was NOT repeated")
            (is (= "charge:5" (get-in result [:outputs :out]))
                "the recorded receipt was returned in its place")
            (is (= 1 (count (tool-claims ctx)))
                "one durable claim for the one logical tool action")
            (deliver gate ::released)
            (Thread/sleep 1000)
            (let [late (sheet/get-execution-result @revived tick-id)]
              (is (= (select-keys result [:status :outputs]) (select-keys late [:status :outputs]))
                  "the dead worker's late return changes no result")
              (is (= 1 (count (tool-claims ctx))) "the late return adds no claim")
              (is (= 1 @tool-calls) "the late return calls no tool")))))
      (finally
        (deliver gate ::released)
        (some-> @run future-cancel)
        (h/stop-async-context (or @revived ctx))))))

(deftest generated-child-requires-checkpoint-safe-tools
  (reset! tool-calls 0)
  (reset! leaf-runs 0)
  (h/with-async-test-context [ctx {:context {:llm-provider :test :call-tool-fn charge-tool}}]
    (let [definition
          (sheet/workflow "receipts-unsafe-tool"
            (sheet/blackboard {:question :string :out :string})
            (sheet/repl-researcher "researcher"
              :instruction "Charge via a generated child."
              :reads [:question] :writes [:out]
              :mcp-tools ["charge"]
              :rlm {:checkpointed? true :recursive? false
                    :timeouts {:provider-ms 5000 :iteration-ms 20000 :campaign-ms 60000}}
              :max-iterations 1))
          sheet-id (sheet/build-workflow! ctx definition)]
      (with-redefs [llm/predict
                    (fn [& _]
                      {:outputs {:code (str "(emit-tree! [:sequence "
                                            "[:code {:fn \"ai.obney.orc.orc-service.generated-child-receipts-test/crashing-child-leaf\" "
                                            ":reads [] :writes [:out]}] "
                                            "[:final {:keys [:out]}]])")}
                       :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}})]
        (let [result (sheet/execute ctx sheet-id {:question "q"} :timeout-ms 30000)]
          (is (zero? @tool-calls) "a tool not declared checkpoint-safe is never called from the child")
          (is (not= :success (:status result))))))))

(defn two-arity-gate
  "A legacy gate whose caller only accepts (tool args)."
  [_blackboard _context]
  (fn [tool args] (charge-tool tool args)))

(defn plain-child-leaf [{:keys [call-tool-fn]}]
  {:out (:charged (call-tool-fn "charge" {"amount" 5}))})

(deftest checkpointed-child-requires-the-context-aware-caller-contract
  (testing "a 2-argument host caller is rejected with the same actionable message as inline calls"
    (reset! tool-calls 0)
    (h/with-async-test-context [ctx {:context {:llm-provider :test :call-tool-fn charge-tool}}]
      (let [definition
            (sheet/workflow "receipts-two-arity-gate"
              (sheet/blackboard {:question :string :out :string})
              (sheet/repl-researcher "researcher"
                :instruction "Charge via a generated child."
                :reads [:question] :writes [:out]
                :tool-contracts {"charge" {:checkpoint-safe? true}}
                :rlm {:checkpointed? true :recursive? false
                      :timeouts {:provider-ms 5000 :iteration-ms 20000 :campaign-ms 60000}}
                :max-iterations 1))
            sheet-id (sheet/build-workflow! ctx definition)
            tree (str "(emit-tree! [:sequence "
                      "[:code {:fn \"ai.obney.orc.orc-service.generated-child-receipts-test/plain-child-leaf\" "
                      ":tool-caller-fn \"ai.obney.orc.orc-service.generated-child-receipts-test/two-arity-gate\" "
                      ":reads [] :writes [:out]}] "
                      "[:final {:keys [:out]}]])")]
        (with-redefs [llm/predict (fn [& _] {:outputs {:code tree}
                                             :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}})]
          (let [result (sheet/execute ctx sheet-id {:question "q"} :timeout-ms 30000)
                errors (->> (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))
                            (keep :error) (map str))]
            (is (not= :success (:status result)))
            (is (zero? @tool-calls) "the tool is never called")
            (is (some #(clojure.string/includes? % "3-argument contract") errors)
                (pr-str (take 5 errors)))))))))
