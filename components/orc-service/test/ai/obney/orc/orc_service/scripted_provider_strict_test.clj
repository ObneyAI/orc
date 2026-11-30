(ns ai.obney.orc.orc-service.scripted-provider-strict-test
  "A scripted provider stands in for a provider kind (OpenRouter by default), so
   request-mode selection, strict compilation and the reply wire form behave as
   they do for that kind."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def ^:private openrouter-config
  {:provider :openrouter :model "fixture/model"
   :config {:api-key "fixture" :api-base "http://127.0.0.1:1"}})

(defn- module [output-spec]
  {:inputs [{:name :q :spec :string}]
   :outputs [{:name :a :spec output-spec}]})

(defn- mode-of [provider output-spec options]
  (select-keys (sheet/preflight-provider! provider (module output-spec) options)
               [:output-mode :mode-source]))

(defn- run [provider workflow inputs]
  (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
    (sheet/execute ctx (sheet/build-workflow! ctx workflow) inputs)))

(defn- count-workflow [workflow-name & [options]]
  (sheet/workflow workflow-name
    (sheet/blackboard {:question :string :count :int})
    (sheet/llm "count" :instruction "How many?" :reads [:question] :writes [:count]
               :options (merge {:max-retries 0} options))))

(deftest a-scripted-provider-selects-the-request-mode-an-openrouter-provider-does
  (sheet/register-provider! :strict-parity-openrouter openrouter-config)
  (sheet/register-provider! :strict-parity-scripted {:provider :scripted :replies []})
  (doseq [[output-spec options] [[:string {}]
                                 [[:vector :string] {}]
                                 [[:fn int?] {}]
                                 [:string {:output-mode :marker}]
                                 [:string {:output-mode :function-calling}]]]
    (is (= (mode-of :strict-parity-openrouter output-spec options)
           (mode-of :strict-parity-scripted output-spec options))
        (pr-str [output-spec options])))
  (is (= :json-schema (:output-mode (mode-of :strict-parity-scripted :string {}))))
  (is (nil? (:output-mode (mode-of :strict-parity-scripted [:fn int?] {})))))

(deftest a-scripted-provider-standing-in-for-another-kind-does-not-use-strict-mode
  (sheet/register-provider! :strict-parity-anthropic
                            {:provider :scripted :stands-in-for :anthropic :replies []})
  (is (nil? (:output-mode (mode-of :strict-parity-anthropic :string {})))))

(deftest a-step-with-no-mode-named-sends-a-strict-request-and-reads-the-strict-reply
  (sheet/register-provider! :strict-step {:provider :scripted :replies [{:count 7}]})
  (let [result (run :strict-step (count-workflow "strict-step") {:question "q"})
        request (first (sheet/scripted-provider-requests :strict-step))]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (= 7 (get-in result [:outputs :count])))
    (is (= "json_schema" (get-in request [:response-format :type])))
    (is (nil? (:tools request)))))

(deftest a-node-naming-marker-mode-sends-a-marker-request
  (sheet/register-provider! :strict-marker {:provider :scripted :replies [{:count 7}]})
  (let [result (run :strict-marker (count-workflow "strict-marker" {:output-mode :marker}) {:question "q"})
        request (first (sheet/scripted-provider-requests :strict-marker))]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (= 7 (get-in result [:outputs :count])))
    (is (nil? (:response-format request)))))

(deftest a-strict-reply-outside-the-contract-fails-as-a-strict-violation
  (sheet/register-provider! :strict-violation {:provider :scripted :replies [{:count "many"}]})
  (let [result (run :strict-violation (count-workflow "strict-violation") {:question "q"})]
    (is (= :failure (:status result)))
    (is (str/includes? (:error result) "Strict response violates the output contract") (:error result))))

(deftest a-paired-function-step-reads-its-scripted-reply
  (sheet/register-provider! :strict-paired {:provider :scripted :replies [{:count 7}]})
  (let [result (run :strict-paired (count-workflow "strict-paired" {:output-mode :function-calling}) {:question "q"})
        request (first (sheet/scripted-provider-requests :strict-paired))]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (= 7 (get-in result [:outputs :count])))
    (is (true? (get-in request [:tools 0 :function :strict])))))

(deftest strict-replies-cover-optional-vector-and-dictionary-outputs
  (sheet/register-provider! :strict-shapes
                            {:provider :scripted
                             :replies [{:tags ["a" "b"] :note nil :scores {"x" 1 "y" 2}}]})
  (let [workflow (sheet/workflow "strict-shapes"
                   (sheet/blackboard {:question :string :tags [:vector :string]
                                      :note [:maybe :string] :scores [:map-of :string :int]})
                   (sheet/llm "shapes" :instruction "Shapes." :reads [:question]
                              :writes [:tags :note :scores] :options {:max-retries 0}))
        result (run :strict-shapes workflow {:question "q"})]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (= ["a" "b"] (get-in result [:outputs :tags])))
    (is (= {"x" 1 "y" 2} (get-in result [:outputs :scores])))))

(deftest strict-replies-round-trip-typed-literal-dictionary-keys
  (sheet/register-provider! :strict-typed-keys
                            {:provider :scripted
                             :replies [{:metrics {:same 11 "same" 21}}]})
  (let [workflow (sheet/workflow "strict-typed-keys"
                   (sheet/blackboard {:question :string
                                      :metrics [:map-of [:enum :same "same"] :int]})
                   (sheet/llm "metrics" :instruction "Metrics." :reads [:question]
                              :writes [:metrics] :options {:max-retries 0}))
        result (run :strict-typed-keys workflow {:question "q"})]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (= {:same 11 "same" 21} (get-in result [:outputs :metrics])))))

(deftest strict-replies-round-trip-alias-encoded-keys
  (sheet/register-provider! :strict-aliases
                            {:provider :scripted
                             :replies [{:identity {:same "label" "same" 0}}]})
  (let [workflow (sheet/workflow "strict-aliases"
                   (sheet/blackboard {:question :string
                                      :identity [:map {:closed true}
                                                 [:same :string]
                                                 ["same" :int]]})
                   (sheet/llm "identity" :instruction "Identity." :reads [:question]
                              :writes [:identity] :options {:max-retries 0}))
        result (run :strict-aliases workflow {:question "q"})]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (= {:same "label" "same" 0} (get-in result [:outputs :identity])))))

(deftest strict-replies-round-trip-a-union-and-an-optional-nullable-field
  (sheet/register-provider! :strict-union
                            {:provider :scripted
                             :replies [{:value "text" :note nil}]})
  (let [workflow (sheet/workflow "strict-union"
                   (sheet/blackboard {:question :string
                                      :value [:or :string :int]
                                      :note [:maybe :string]})
                   (sheet/llm "union" :instruction "Union." :reads [:question]
                              :writes [:value :note] :options {:max-retries 0}))
        result (run :strict-union workflow {:question "q"})]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (= "text" (get-in result [:outputs :value])))))
