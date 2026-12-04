(ns ai.obney.orc.orc-service.positional-tool-arguments-test
  "PositionalToolArgumentsArriveAsGiven (specs/orc-service.allium): a tool
   called with positional arguments receives them exactly as given, as a
   vector of those arguments. Never wrapped under an invented key, paired into
   keys and values, or dropped. A declared map contract reports them as
   invalid arguments."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.core.logic :as logic]))

(defn- bound-tool
  "The sandbox function bound for the flat tool `lookup`, over a recording
   caller, with optional declared contracts."
  [calls & {:keys [contracts]}]
  (let [caller (fn [tool args & _] (swap! calls conj [tool args]) {:ok true})
        guarded (if contracts (logic/guarded-call-tool-fn caller contracts) caller)]
    (get-in (logic/build-tool-bindings guarded ["lookup"]) [:flat 'lookup])))

(deftest positional-arguments-reach-an-untyped-tool-exactly-as-given
  (let [calls (atom [])
        lookup (bound-tool calls)]
    (lookup "pos")
    (lookup "k" "v")
    (lookup 1 2 3)
    (is (= [["lookup" ["pos"]]
            ["lookup" ["k" "v"]]
            ["lookup" [1 2 3]]]
           @calls))))

(deftest a-single-map-argument-behaves-as-before
  (let [calls (atom [])
        lookup (bound-tool calls)]
    (lookup {:query "x"})
    (is (= [["lookup" {:query "x"}]] @calls))))

(deftest keyword-arguments-reach-the-tool-as-their-map
  (let [calls (atom [])
        lookup (bound-tool calls)]
    (lookup :query "x")
    (lookup :query "x" :limit 2)
    (is (= [["lookup" {:query "x"}]
            ["lookup" {:query "x" :limit 2}]]
           @calls)))
  (let [calls (atom [])
        lookup (bound-tool calls :contracts {"lookup" {:arguments [:map [:query :string]]}})]
    (is (= {:ok true} (lookup :query "x")) "keyword arguments satisfy a map contract")
    (is (= [["lookup" {:query "x"}]] @calls))))

(deftest only-keyword-keys-make-keyword-arguments
  (let [calls (atom [])
        lookup (bound-tool calls)]
    (lookup :query)
    (lookup :query "x" "limit" 2)
    (lookup "query" "x")
    (is (= [["lookup" [:query]]
            ["lookup" [:query "x" "limit" 2]]
            ["lookup" ["query" "x"]]]
           @calls))))

(deftest a-map-contract-reports-positional-arguments-as-invalid-arguments
  (let [calls (atom [])
        lookup (bound-tool calls :contracts {"lookup" {:arguments [:map [:query :string]]}})]
    (doseq [positional [["secret-value"] ["k" "secret-value"] [1 2 "secret-value"] ["query" "secret-value"]]]
      (testing (pr-str (count positional))
        (let [result (apply lookup positional)]
          (is (= :invalid-arguments (:orc.tool/outcome result)) (pr-str result))
          (is (not (str/includes? (str (:error result)) "secret-value"))
              "the report never echoes what the caller supplied"))))
    (is (empty? @calls) "the tool never ran")
    (is (= {:ok true} (lookup {:query "x"})) "a valid single map still passes")))

(def gate-calls (atom []))

(defn recording-gate [_blackboard _context]
  (fn [tool args _tool-context]
    (swap! gate-calls conj [tool args])
    {:ok true}))

(deftest positional-arguments-from-generated-code-reach-the-consumer-tool
  (reset! gate-calls [])
  (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
    (with-redefs [llm/predict (fn [& _]
                                {:outputs {:code "(do (consumer_lookup \"pos\") (consumer_lookup \"k\" \"v\") (consumer_lookup 1 2 3) (final! {:out \"done\"}))"}
                                 :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}})]
      (let [sheet-id (sheet/build-workflow!
                      ctx (sheet/workflow "positional-tool-args-e2e"
                            (sheet/blackboard {:question :string :out :string})
                            (sheet/repl-researcher "researcher"
                              :instruction "Use the consumer tool."
                              :reads [:question] :writes [:out]
                              :mcp-tools ["consumer_lookup"]
                              :tool-contracts {"consumer_lookup" {:checkpoint-safe? true}}
                              :tool-caller-fn "ai.obney.orc.orc-service.positional-tool-arguments-test/recording-gate"
                              :rlm {:recursive? true}
                              :max-iterations 2)))
            result (sheet/execute ctx sheet-id {:question "q"} :timeout-ms 30000)]
        (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
        (is (= [["consumer_lookup" ["pos"]]
                ["consumer_lookup" ["k" "v"]]
                ["consumer_lookup" [1 2 3]]]
               @gate-calls))))))
