(ns ai.obney.orc.orc-service.instruction-map-test
  "Generated from contract RunInstructionMap (specs/orc-service.allium): a run
   may carry an instruction map from model node name to instruction text. The
   named model step, model decision and model-backed condition run with the
   mapped instruction for that run only; the run records the map and each
   node's trace records the instruction it ran with; an unknown target is
   refused before any node runs; a delegate may hand its child a map held in a
   named blackboard value, and the map applies only to the receiving workflow."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.orc-service.core.commands :as service-commands]
            [ai.obney.orc.orc-service.core.logic :as service-logic]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def ^:private resume-state (atom nil))

(defn stop-leaf-processor-after-effect [{:keys [inputs]}]
  (tp/stop (:leaf-processor @resume-state))
  {:middle (str (:input inputs) "-effect")})

(defn- fq [function-name]
  (str "ai.obney.orc.orc-service.instruction-map-test/" function-name))

(defn- register! [provider-name replies]
  (sheet/register-provider! provider-name {:provider :scripted :replies replies}))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(defn- request-texts [provider-name]
  (mapv request-text (sheet/scripted-provider-requests provider-name)))

(defn- all-events [ctx]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))

(defn- events-of-type [ctx event-type]
  (filter #(= event-type (:event/type %)) (all-events ctx)))

(defn- two-step-workflow [workflow-name]
  (sheet/workflow workflow-name
    (sheet/blackboard {:question :string :first :string :second :string})
    (sheet/sequence "both"
      (sheet/llm "one" :instruction "AUTHORED-ONE answer briefly."
                 :reads [:question] :writes [:first])
      (sheet/llm "two" :instruction "AUTHORED-TWO answer briefly."
                 :reads [:question] :writes [:second]))))

(defn- decision-workflow [workflow-name]
  (sheet/workflow workflow-name
    (sheet/blackboard {:request :string :route [:enum "lookup" "research"]})
    (sheet/llm-decision "route"
      :instruction "AUTHORED-DECISION which operation addresses the request?"
      :reads [:request] :writes [:route])))

(defn- condition-workflow [workflow-name]
  (sheet/workflow workflow-name
    (sheet/blackboard {:claim :string})
    (sheet/llm-condition "holds"
      :instruction "AUTHORED-CONDITION is the claim true?"
      :reads [:claim])))

(defn- run-with [provider-name definition inputs & options]
  (h/with-async-test-context [ctx {:context {:llm-provider provider-name}}]
    (let [sheet-id (sheet/build-workflow! ctx definition)]
      (apply sheet/execute ctx sheet-id inputs :timeout-ms 15000 options))))

(defn- trace-detail [ctx sheet-id result node-name]
  (let [trace-id (:trace-id result)
        node-id (:id (first (filter #(= node-name (:name %))
                                    (sheet/get-nodes-for-sheet ctx sheet-id))))
        _ (h/settle-until!
           #(some? (get-in (h/run-query ctx (h/make-get-trace-query trace-id))
                           [:query/result :trace])))
        trace (get-in (h/run-query ctx (h/make-get-trace-query trace-id))
                      [:query/result :trace])
        node-trace (first (filter #(= node-id (:node-id %)) (:node-traces trace)))]
    (:query/result
     (h/run-query ctx {:query/name :sheet/node-trace-detail
                       :trace-id trace-id
                       :trace-instance-id (:trace-instance-id node-trace)}))))

;; =============================================================================
;; InstructionMapReplacesAuthoredInstructionsForOneRun
;; =============================================================================

(deftest a-mapped-step-runs-with-the-mapped-instruction-and-an-unmapped-step-keeps-its-own
  (register! :im-two-step [{:first "a"} {:second "b"}])
  (let [result (run-with :im-two-step (two-step-workflow "im-two-step")
                         {:question "q"}
                         :instructions {"one" "MAPPED-ONE reply in one word."})
        [first-request second-request] (request-texts :im-two-step)]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (str/includes? first-request "MAPPED-ONE reply in one word."))
    (is (not (str/includes? first-request "AUTHORED-ONE")))
    (is (str/includes? second-request "AUTHORED-TWO answer briefly."))))

(deftest a-later-run-without-a-map-uses-the-authored-instruction-and-the-stored-workflow-is-unchanged
  (register! :im-later [{:first "a"} {:second "b"} {:first "c"} {:second "d"}])
  (h/with-async-test-context [ctx {:context {:llm-provider :im-later}}]
    (let [sheet-id (sheet/build-workflow! ctx (two-step-workflow "im-later"))
          mapped (sheet/execute ctx sheet-id {:question "q"} :timeout-ms 15000
                                :instructions {"one" "MAPPED-ONE reply."})
          plain (sheet/execute ctx sheet-id {:question "q"} :timeout-ms 15000)
          texts (request-texts :im-later)
          one (first (filter #(= "one" (:name %)) (sheet/get-nodes-for-sheet ctx sheet-id)))]
      (is (= :success (:status mapped)))
      (is (= :success (:status plain)))
      (is (str/includes? (nth texts 0) "MAPPED-ONE reply."))
      (is (str/includes? (nth texts 2) "AUTHORED-ONE answer briefly."))
      (is (not (str/includes? (nth texts 2) "MAPPED-ONE")))
      (is (= "AUTHORED-ONE answer briefly." (:instruction one))
          "authoring the node is unchanged by a run that maps it"))))

(deftest a-published-version-run-honours-the-map-and-the-version-is-unchanged
  (register! :im-version [{:first "a"} {:second "b"}])
  (h/with-async-test-context [ctx {:context {:llm-provider :im-version}}]
    (let [sheet-id (sheet/build-workflow! ctx (two-step-workflow "im-version"))
          _ (h/run-and-apply! ctx (h/make-publish-version-command sheet-id :description "v1"))
          result (sheet/execute ctx sheet-id {:question "q"} :timeout-ms 15000
                                :use-version 1
                                :instructions {"two" "MAPPED-TWO reply."})
          [first-request second-request] (request-texts :im-version)]
      (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
      (is (str/includes? first-request "AUTHORED-ONE answer briefly."))
      (is (str/includes? second-request "MAPPED-TWO reply.")))))

(deftest a-model-decision-honours-the-map
  (register! :im-decision [{:route "lookup"}])
  (let [result (run-with :im-decision (decision-workflow "im-decision")
                         {:request "r"}
                         :instructions {"route" "MAPPED-DECISION choose."})
        [text] (request-texts :im-decision)]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (str/includes? text "MAPPED-DECISION choose."))
    (is (not (str/includes? text "AUTHORED-DECISION")))))

(deftest a-model-backed-condition-honours-the-map
  (register! :im-condition [{:result true}])
  (let [result (run-with :im-condition (condition-workflow "im-condition")
                         {:claim "c"}
                         :instructions {"holds" "MAPPED-CONDITION judge."})
        [text] (request-texts :im-condition)]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (str/includes? text "MAPPED-CONDITION judge."))
    (is (not (str/includes? text "AUTHORED-CONDITION")))))

(deftest a-streamed-run-honours-the-map
  (register! :im-stream [{:first "a"} {:second "b"}])
  (h/with-async-test-context [ctx {:context {:llm-provider :im-stream}}]
    (let [sheet-id (sheet/build-workflow! ctx (two-step-workflow "im-stream"))
          stream (sheet/execute-stream ctx sheet-id {:question "q"}
                                       :timeout-ms 15000
                                       :instructions {"one" "MAPPED-ONE streamed."})
          result (deref (:result stream) 20000 ::timeout)]
      (is (= :success (:status result)) (pr-str result))
      (is (str/includes? (first (request-texts :im-stream)) "MAPPED-ONE streamed.")))))

;; =============================================================================
;; UnknownInstructionTargetsAreRefused
;; =============================================================================

(defn- refused-workflow [workflow-name]
  (sheet/workflow workflow-name
    (sheet/blackboard {:question :string :first :string :done :string :answer :string})
    (sheet/sequence "all"
      (sheet/llm "one" :instruction "AUTHORED-ONE answer briefly."
                 :reads [:question] :writes [:first])
      (sheet/code "plain-code" :fn (fq "plain-code") :reads [:first] :writes [:done])
      (sheet/repl-researcher "digger"
        :instruction "Dig." :reads [:question] :writes [:answer]
        :max-iterations 1 :rlm {:recursive? true :checkpointed? false}))))

(defn plain-code [_] {:done "done"})

(deftest an-entry-that-names-no-model-node-refuses-the-run-before-any-node-runs
  (doseq [[label bad-map expected]
          [["a nonexistent name" {"nonexistent" "text"} "nonexistent"]
           ["a researcher's name" {"digger" "text"} "digger"]
           ["a code step's name" {"plain-code" "text"} "plain-code"]
           ["one good and one bad entry" {"one" "fine" "ghost" "text"} "ghost"]]]
    (testing label
      (let [provider (keyword (str "im-refuse-" (str/replace label #"\W" "-")))]
        (register! provider [{:first "a"}])
        (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
          (let [sheet-id (sheet/build-workflow! ctx (refused-workflow
                                                     (str "im-refuse-" (random-uuid))))
                result (sheet/execute ctx sheet-id {:question "q"} :timeout-ms 5000
                                      :instructions bad-map)]
            (is (= :failure (:status result)) (pr-str result))
            (is (str/includes? (str (:error result)) expected) (pr-str (:error result)))
            (is (empty? (sheet/scripted-provider-requests provider))
                "no provider request is made")
            (is (empty? (events-of-type ctx :sheet/tree-tick-started))
                "the run never starts")
            (is (empty? (events-of-type ctx :sheet/node-execution-started))
                "no node executes")))))))

(deftest an-instruction-that-is-not-text-refuses-the-run
  (doseq [[label bad-map expected]
          [["a number" {"one" 42} "one"]
           ["a nil" {"one" nil} "one"]
           ["a non-string name" {:one "text"} ":one"]]]
    (testing label
      (let [provider (keyword (str "im-text-" (str/replace label #"\W" "-")))]
        (register! provider [{:first "a"} {:second "b"}])
        (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
          (let [sheet-id (sheet/build-workflow! ctx (two-step-workflow
                                                     (str "im-text-" (random-uuid))))
                result (sheet/execute ctx sheet-id {:question "q"} :timeout-ms 5000
                                      :instructions bad-map)]
            (is (= :failure (:status result)) (pr-str result))
            (is (str/includes? (str (:error result)) expected) (pr-str (:error result)))
            (is (empty? (sheet/scripted-provider-requests provider)))
            (is (empty? (events-of-type ctx :sheet/tree-tick-started)))))))))

(deftest an-empty-or-whitespace-instruction-runs-the-node-with-that-text
  (doseq [[label text] [["an empty string" ""] ["a whitespace string" "   "]]]
    (testing label
      (let [provider (keyword (str "im-blank-" (random-uuid)))]
        (register! provider [{:first "a"} {:second "b"}])
        (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
          (let [sheet-id (sheet/build-workflow! ctx (two-step-workflow (str "im-blank-" (random-uuid))))
                result (sheet/execute ctx sheet-id {:question "q"} :timeout-ms 5000
                                      :instructions {"one" text})
                requests (request-texts provider)]
            (is (= :success (:status result)) (pr-str result))
            (is (= 2 (count requests)))
            (is (not (str/includes? (first requests) "AUTHORED-ONE")))
            (is (str/includes? (second requests) "AUTHORED-TWO"))
            (is (= {:text text :source :run-map}
                   (:instruction (trace-detail ctx sheet-id result "one"))))))))))

;; =============================================================================
;; InstructionMapIsRecorded
;; =============================================================================

(deftest the-start-event-records-the-map-and-each-model-trace-records-the-instruction-and-its-source
  (register! :im-record [{:first "a"} {:second "b"}])
  (h/with-async-test-context [ctx {:context {:llm-provider :im-record}}]
    (let [sheet-id (sheet/build-workflow! ctx (two-step-workflow "im-record"))
          instructions {"one" "MAPPED-ONE reply."}
          result (sheet/execute ctx sheet-id {:question "q"} :timeout-ms 15000
                                :instructions instructions)
          started (first (filter #(= (:trace-id result) (:tick-id %))
                                 (events-of-type ctx :sheet/tree-tick-started)))
          mapped (trace-detail ctx sheet-id result "one")
          authored (trace-detail ctx sheet-id result "two")]
      (is (= instructions (:instructions started)))
      (is (= {:text "MAPPED-ONE reply." :source :run-map} (:instruction mapped)))
      (is (= {:text "AUTHORED-TWO answer briefly." :source :authored}
             (:instruction authored))))))

(deftest a-run-without-a-map-records-none-and-its-traces-show-authored-instructions
  (register! :im-record-none [{:first "a"} {:second "b"}])
  (h/with-async-test-context [ctx {:context {:llm-provider :im-record-none}}]
    (let [sheet-id (sheet/build-workflow! ctx (two-step-workflow "im-record-none"))
          result (sheet/execute ctx sheet-id {:question "q"} :timeout-ms 15000)
          started (first (filter #(= (:trace-id result) (:tick-id %))
                                 (events-of-type ctx :sheet/tree-tick-started)))]
      (is (not (contains? started :instructions)))
      (is (= {:text "AUTHORED-ONE answer briefly." :source :authored}
             (:instruction (trace-detail ctx sheet-id result "one")))))))

(deftest a-decision-and-a-condition-trace-record-their-instruction-source
  (register! :im-record-decision [{:route "lookup"}])
  (h/with-async-test-context [ctx {:context {:llm-provider :im-record-decision}}]
    (let [sheet-id (sheet/build-workflow! ctx (decision-workflow "im-record-decision"))
          result (sheet/execute ctx sheet-id {:request "r"} :timeout-ms 15000
                                :instructions {"route" "MAPPED-DECISION choose."})]
      (is (= {:text "MAPPED-DECISION choose." :source :run-map}
             (:instruction (trace-detail ctx sheet-id result "route"))))))
  (register! :im-record-condition [{:result true}])
  (h/with-async-test-context [ctx {:context {:llm-provider :im-record-condition}}]
    (let [sheet-id (sheet/build-workflow! ctx (condition-workflow "im-record-condition"))
          result (sheet/execute ctx sheet-id {:claim "c"} :timeout-ms 15000)]
      (is (= {:text "AUTHORED-CONDITION is the claim true?" :source :authored}
             (:instruction (trace-detail ctx sheet-id result "holds")))))))

(deftest a-run-resumed-after-a-crash-applies-its-recorded-map
  (register! :im-resume [{:answer "resumed"}])
  (h/with-async-test-context [ctx {:context {:llm-provider :im-resume}}]
    (let [leaf-processor (get-in ctx [:processors :sheet/execute-leaf-node])
          definition (sheet/workflow "im-resume"
                       (sheet/blackboard {:input :string :middle :string :answer :string})
                       (sheet/sequence "main"
                         (sheet/code "effect" :fn (fq "stop-leaf-processor-after-effect")
                           :reads [:input] :writes [:middle])
                         (sheet/llm "model-step" :instruction "AUTHORED-RESUME answer."
                                    :reads [:middle] :writes [:answer])))
          sheet-id (sheet/build-workflow! ctx definition)
          nodes (into {} (map (juxt :name :id)) (sheet/get-nodes-for-sheet ctx sheet-id))]
      (reset! resume-state {:leaf-processor leaf-processor})
      (let [execution (future (sheet/execute ctx sheet-id {:input "x"} :timeout-ms 20000
                                             :instructions {"model-step" "MAPPED-RESUME answer."}))]
        (is (h/settle-until!
             #(some (fn [event]
                      (and (= :sheet/node-execution-started (:event/type event))
                           (= (get nodes "model-step") (:node-id event))))
                    (all-events ctx))
             :timeout-ms 5000)
            "the model step is started but its processor is stopped")
        (is (empty? (sheet/scripted-provider-requests :im-resume)))
        (let [{:keys [handler-fn topics]} (get @tp/processor-registry* :sheet/execute-leaf-node)
              restarted (tp/start {:event-pubsub (:event-pubsub ctx)
                                   :topics topics
                                   :handler-fn handler-fn
                                   :context (dissoc ctx :processors)})]
          (try
            (is (seq (sheet/resume-in-progress!
                      (assoc ctx :orc/clock-fn
                             #(.plusSeconds (java.time.Instant/now) 3600)))))
            (let [result (deref execution 15000 ::timeout)]
              (is (= :success (:status result)) (pr-str result))
              (is (= ["MAPPED-RESUME answer."]
                     (mapv #(re-find #"MAPPED-RESUME answer\." %)
                           (request-texts :im-resume))))
              (is (not (str/includes? (first (request-texts :im-resume)) "AUTHORED-RESUME"))))
            (finally
              (tp/stop restarted)
              (reset! resume-state nil))))))))

;; =============================================================================
;; DelegatedInstructionMap
;; =============================================================================

(defn- child-workflow [workflow-name]
  (sheet/workflow workflow-name
    (sheet/blackboard {:question :string :answer :string})
    (sheet/llm "answer" :instruction "AUTHORED-CHILD answer briefly."
               :reads [:question] :writes [:answer])))

(defn- parent-workflow [workflow-name child-id & [delegate-options]]
  (sheet/workflow workflow-name
    (sheet/blackboard {:question :string :answer :string :instr [:map-of :string :string]})
    (sheet/sequence "main"
      (apply sheet/delegate "hand-over" :target-sheet-id child-id
             :reads [:question] :writes [:answer]
             (mapcat identity delegate-options)))))

(deftest a-delegate-hands-the-parent-blackboard-map-to-its-child
  (register! :im-delegate [{:answer "from-child"}])
  (h/with-async-test-context [ctx {:context {:llm-provider :im-delegate}}]
    (let [child (sheet/build-workflow! ctx (child-workflow "im-delegate-child"))
          parent (sheet/build-workflow!
                  ctx (parent-workflow "im-delegate-parent" child
                                       {:instructions-from :instr}))
          result (sheet/execute ctx parent
                                {:question "q" :instr {"answer" "MAPPED-CHILD reply."}}
                                :timeout-ms 20000)
          [text] (request-texts :im-delegate)
          child-started (first (filter #(= child (:sheet-id %))
                                       (events-of-type ctx :sheet/tree-tick-started)))]
      (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
      (is (str/includes? text "MAPPED-CHILD reply."))
      (is (not (str/includes? text "AUTHORED-CHILD")))
      (is (= {"answer" "MAPPED-CHILD reply."} (:instructions child-started))
          "the child run records the map it received")
      (is (not-any? :instructions (filter #(= parent (:sheet-id %))
                                          (events-of-type ctx :sheet/tree-tick-started)))
          "the parent run did not carry the map"))))

(deftest a-delegate-without-instructions-from-runs-its-child-with-authored-instructions
  (register! :im-delegate-none [{:answer "from-child"}])
  (h/with-async-test-context [ctx {:context {:llm-provider :im-delegate-none}}]
    (let [child (sheet/build-workflow! ctx (child-workflow "im-delegate-none-child"))
          parent (sheet/build-workflow! ctx (parent-workflow "im-delegate-none-parent" child))
          result (sheet/execute ctx parent
                                {:question "q" :instr {"answer" "MAPPED-CHILD reply."}}
                                :timeout-ms 20000)]
      (is (= :success (:status result)))
      (is (str/includes? (first (request-texts :im-delegate-none)) "AUTHORED-CHILD")))))

(deftest a-map-handed-to-a-child-is-validated-against-the-child-workflow
  (register! :im-delegate-bad [{:answer "never"}])
  (h/with-async-test-context [ctx {:context {:llm-provider :im-delegate-bad}}]
    (let [child (sheet/build-workflow! ctx (child-workflow "im-delegate-bad-child"))
          parent (sheet/build-workflow!
                  ctx (parent-workflow "im-delegate-bad-parent" child
                                       {:instructions-from :instr}))
          result (sheet/execute ctx parent
                                {:question "q" :instr {"not-in-child" "text"}}
                                :timeout-ms 20000)]
      (is (= :failure (:status result)) (pr-str result))
      (is (str/includes? (str (:error result)) "not-in-child") (pr-str (:error result)))
      (is (empty? (sheet/scripted-provider-requests :im-delegate-bad))))))

(deftest a-delegate-whose-instruction-key-holds-no-value-fails-and-names-the-key
  (register! :im-delegate-missing [{:answer "never"}])
  (h/with-async-test-context [ctx {:context {:llm-provider :im-delegate-missing}}]
    (let [child (sheet/build-workflow! ctx (child-workflow "im-delegate-missing-child"))
          parent (sheet/build-workflow!
                  ctx (parent-workflow "im-delegate-missing-parent" child
                                       {:instructions-from :instr}))
          result (sheet/execute ctx parent {:question "q"} :timeout-ms 20000)]
      (is (= :failure (:status result)) (pr-str result))
      (is (str/includes? (str (:error result)) ":instr") (pr-str (:error result)))
      (is (empty? (sheet/scripted-provider-requests :im-delegate-missing))))))

(defn- grandchild-workflow [workflow-name]
  (sheet/workflow workflow-name
    (sheet/blackboard {:mid :string :answer :string})
    (sheet/llm "step" :instruction "AUTHORED-GRANDCHILD answer briefly."
               :reads [:mid] :writes [:answer])))

(defn- middle-workflow [workflow-name grandchild-id & [delegate-options]]
  (sheet/workflow workflow-name
    (sheet/blackboard {:question :string :mid :string :answer :string
                       :instr [:map-of :string :string]})
    (sheet/sequence "middle"
      (sheet/llm "step" :instruction "AUTHORED-MIDDLE answer briefly."
                 :reads [:question] :writes [:mid])
      (apply sheet/delegate "inner" :target-sheet-id grandchild-id
             :reads [:mid] :writes [:answer]
             (mapcat identity delegate-options)))))

(defn- top-workflow [workflow-name middle-id]
  (sheet/workflow workflow-name
    (sheet/blackboard {:question :string :answer :string :instr [:map-of :string :string]})
    (sheet/delegate "outer" :target-sheet-id middle-id
                    :reads [:question :instr] :writes [:answer]
                    :instructions-from :instr)))

(deftest a-map-reaches-a-grandchild-only-when-the-child-delegate-hands-it-on
  (testing "the child's delegate does not hand it on"
    (register! :im-grand-stop [{:mid "m"} {:answer "g"}])
    (h/with-async-test-context [ctx {:context {:llm-provider :im-grand-stop}}]
      (let [grand (sheet/build-workflow! ctx (grandchild-workflow "im-grand-stop-g"))
            middle (sheet/build-workflow! ctx (middle-workflow "im-grand-stop-m" grand))
            top (sheet/build-workflow! ctx (top-workflow "im-grand-stop-t" middle))
            result (sheet/execute ctx top {:question "q" :instr {"step" "MAPPED-STEP reply."}}
                                  :timeout-ms 30000)
            [middle-text grand-text] (request-texts :im-grand-stop)]
        (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
        (is (str/includes? middle-text "MAPPED-STEP reply."))
        (is (str/includes? grand-text "AUTHORED-GRANDCHILD answer briefly."))
        (is (not (str/includes? grand-text "MAPPED-STEP"))))))
  (testing "the child's delegate hands it on"
    (register! :im-grand-pass [{:mid "m"} {:answer "g"}])
    (h/with-async-test-context [ctx {:context {:llm-provider :im-grand-pass}}]
      (let [grand (sheet/build-workflow! ctx (grandchild-workflow "im-grand-pass-g"))
            middle (sheet/build-workflow!
                    ctx (middle-workflow "im-grand-pass-m" grand {:instructions-from :instr}))
            top (sheet/build-workflow! ctx (top-workflow "im-grand-pass-t" middle))
            result (sheet/execute ctx top {:question "q" :instr {"step" "MAPPED-STEP reply."}}
                                  :timeout-ms 30000)
            [middle-text grand-text] (request-texts :im-grand-pass)]
        (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
        (is (str/includes? middle-text "MAPPED-STEP reply."))
        (is (str/includes? grand-text "MAPPED-STEP reply."))))))

;; =============================================================================
;; InstructionsFromRoundTrip
;; =============================================================================

(def ^:private delegate-fields
  [:target-sheet-id :reads :writes :timeout-ms :max-ticks :instructions-from])

(deftest instructions-from-survives-export-dsl-and-import
  (h/with-test-context [ctx]
    (let [target-id (service-commands/build-workflow! ctx (child-workflow "im-rt-target"))
          expected {:target-sheet-id target-id
                    :reads [:question :instr]
                    :writes [:answer]
                    :timeout-ms 4321
                    :max-ticks 17
                    :instructions-from :instr}
          definition (service-logic/workflow "im-rt-source"
                       (service-logic/dsl-blackboard
                        {:question :string :answer :string :instr [:map-of :string :string]})
                       (apply service-logic/delegate "child" (mapcat identity expected)))
          source-id (service-commands/build-workflow! ctx definition)
          exported (service-commands/export-sheet ctx source-id)
          dsl-code (service-logic/export-to-dsl exported)
          regenerated (binding [*ns* (find-ns 'ai.obney.orc.orc-service.interface)]
                        (eval (read-string dsl-code)))
          imported-id (service-commands/import-sheet
                       ctx (assoc-in exported [:sheet :name] "im-rt-imported"))
          imported (:nodes (service-commands/export-sheet ctx imported-id))]
      (is (= expected (select-keys (:root-node definition) delegate-fields)))
      (is (= expected (select-keys (:nodes exported) delegate-fields)))
      (is (str/includes? dsl-code ":instructions-from :instr"))
      (is (= expected (select-keys (:root-node regenerated) delegate-fields)))
      (is (= expected (select-keys imported delegate-fields))))))

(deftest a-delegate-without-instructions-from-omits-it
  (is (not (contains? (service-logic/delegate "plain" :target-sheet-id (random-uuid))
                      :instructions-from))))

(deftest a-delegate-instructions-from-must-name-a-declared-key
  (h/with-test-context [ctx]
    (let [target-id (service-commands/build-workflow! ctx (child-workflow "im-undeclared-target"))
          definition (service-logic/workflow "im-undeclared-source"
                       (service-logic/dsl-blackboard {:question :string :answer :string})
                       (service-logic/delegate "child" :target-sheet-id target-id
                                               :reads [:question] :writes [:answer]
                                               :instructions-from :undeclared))
          outcome (try (service-commands/build-workflow! ctx definition)
                       (catch Exception e {:error (ex-message e)}))]
      (is (str/includes? (str (or (:error outcome)
                                  (:cognitect.anomalies/message outcome)))
                         ":undeclared")
          (pr-str outcome)))))
