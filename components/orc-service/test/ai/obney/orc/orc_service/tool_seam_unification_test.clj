(ns ai.obney.orc.orc-service.tool-seam-unification-test
  "Generated from orc-service DeclaredToolContractsAreEnforced (generated
   subtree clause). The case runs through the public workflow."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def caller-calls (atom []))

(defn- node-caller [tool args & _]
  (swap! caller-calls conj [tool args])
  {:via "node-caller"})

(defn- reset-recorders! [] (reset! caller-calls []))


(defn generated-leaf
  "Code a researcher's generated child runs: calls the tool with arguments that
   violate the researcher's declared contract, reporting what it observed."
  [{:keys [call-tool-fn]}]
  (try
    {:out (pr-str (call-tool-fn "search" {"query" 42}))}
    (catch clojure.lang.ExceptionInfo e
      {:out (str "caught " (:orc.tool/outcome (ex-data e)))})))

(deftest generated-child-tool-calls-honour-the-researchers-contracts
  (reset-recorders!)
  (h/with-async-test-context [ctx {:context {:llm-provider :test :call-tool-fn node-caller}}]
    (let [definition
          (sheet/workflow "seam-generated-contracts"
            (sheet/blackboard {:question :string :out :string})
            (sheet/repl-researcher "researcher"
              :instruction "Delegate the search to a generated child."
              :reads [:question] :writes [:out]
              :mcp-tools ["search"]
              :tool-contracts {"search" {:arguments [:map {:closed true} [:query :string]]}}
              :rlm {:recursive? false}
              :max-iterations 2))
          sheet-id (sheet/build-workflow! ctx definition)]
      (with-redefs [llm/predict
                    (fn [& _]
                      {:outputs {:code (str "(emit-tree! [:sequence "
                                            "[:code {:fn \"ai.obney.orc.orc-service.tool-seam-unification-test/generated-leaf\" "
                                            ":reads [] :writes [:out]}] "
                                            "[:final {:keys [:out]}]])")}
                       :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}})]
        (let [result (sheet/execute ctx sheet-id {:question "q"} :timeout-ms 30000)]
          (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
          (is (= "caught :invalid-arguments" (get-in result [:outputs :out])))
          (is (empty? @caller-calls) "the tool is never invoked"))))))
