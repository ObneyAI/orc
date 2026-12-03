(ns ai.obney.orc.orc-service.r-inject-once-per-request-test
  "The corpus block R-Inject renders reaches the recursive researcher once per
   request, in the module's task section; the :task input carries the
   instruction as authored."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.core.logic :as service-logic]
            [ai.obney.orc.orc-service.core.todo-processors :as service-processors]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def ^:private header "## Suggested patterns from corpus")
(def ^:private authored "summarise the quarterly report")

(defn- occurrences
  [haystack needle]
  (count (re-seq (re-pattern (java.util.regex.Pattern/quote needle)) haystack)))

(defn- run-researcher
  "Runs one auto-classified researcher turn with the given :rlm options and
   returns the [module inputs] pairs the provider received."
  [rlm]
  (let [requests (atom [])
        tree-id (random-uuid)]
    (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
      (let [definition
            (sheet/workflow "r-inject-once"
              (sheet/blackboard {:summary :string})
              (sheet/repl-researcher "researcher"
                :instruction authored
                :writes [:summary]
                :max-iterations 1
                :rlm rlm))
            sheet-id (sheet/build-workflow! ctx definition)]
        (with-redefs [ontology/classify-task
                      (fn [_ _]
                        {:assigned-tree-id tree-id
                         :confidence 0.9
                         :top-candidates []
                         :ranked-candidates []
                         :reasoning "deterministic match"
                         :was-fresh-mint? false
                         :assigned-via :match
                         :outcome :matched})
                      ontology/classify-behaviors
                      (fn [_ _]
                        {:behaviors [] :rerank-fallback? false :outcome :matched})
                      llm/predict
                      (fn [_provider module inputs _options]
                        (swap! requests conj [module inputs])
                        {:outputs {:code "(final! {:summary \"done\"})"}})]
          (sheet/execute ctx sheet-id {} :timeout-ms 5000))))
    @requests))

(deftest injected-researcher-request-carries-the-block-once
  (let [[[module inputs] :as requests] (run-researcher {:recursive? true :auto-classify? true})
        whole-request (pr-str [module inputs])]
    (is (seq requests))
    (testing "the block header appears exactly once across messages and inputs"
      (is (= 1 (occurrences whole-request header))))
    (testing "the block is in the module's task section"
      (is (= 1 (occurrences (str (:instructions module)) header))))
    (testing "the :task input is the instruction as authored"
      (is (= authored (:task inputs))))))

(deftest holdout-researcher-request-carries-no-block
  (binding [service-logic/*injection-holdout* {:enabled? true :fraction 1.0}]
    (let [[[module inputs] :as requests] (run-researcher {:recursive? true :auto-classify? true})]
      (is (seq requests))
      (is (zero? (occurrences (pr-str [module inputs]) header)))
      (is (= authored (:task inputs))))))

(deftest injected-code-generation-request-carries-the-block-once
  (let [block (str header "\n\nexamples\n---\n")
        node {:type :repl-researcher
              :name "research"
              :instruction (str block authored)
              :authored-instruction authored
              :writes [:summary]
              :max-iterations 1}
        requests (atom [])]
    (with-redefs [llm/predict (fn [_provider module inputs _options]
                                (swap! requests conj [module inputs])
                                {:outputs {:code "(println \"FINAL_ANSWER: done\")"}})]
      (service-processors/execute-repl-researcher node {} :test {}))
    (let [[[module inputs]] @requests]
      (is (= 1 (count @requests)))
      (is (= 1 (occurrences (pr-str [module inputs]) header)))
      (is (= 1 (occurrences (str (:instructions module)) header)))
      (is (= authored (:task inputs))))))
