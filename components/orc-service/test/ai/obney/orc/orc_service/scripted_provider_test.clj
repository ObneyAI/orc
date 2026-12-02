(ns ai.obney.orc.orc-service.scripted-provider-test
  "Generated from rule ScriptedProviderAnswersFromItsScript (specs/orc-service.allium):
   an application registers a provider with scripted replies through the
   orc-service interface and runs trees against it with no network call. Every
   reply is a step's output values; it passes through the step's reply contract
   exactly as a real provider reply does."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn- register! [provider-name replies]
  (sheet/register-provider! provider-name {:provider :scripted :replies replies}))

(defn- run [provider-name workflow inputs & execute-options]
  (h/with-async-test-context [ctx {:context {:llm-provider provider-name}}]
    (let [sheet-id (sheet/build-workflow! ctx workflow)]
      (apply sheet/execute ctx sheet-id inputs execute-options))))

(defn- question-workflow [workflow-name & [options]]
  (sheet/workflow workflow-name
    (sheet/blackboard {:question :string :answer :string})
    (sheet/llm "answer"
               (merge {:instruction "Answer the question briefly."
                       :reads [:question] :writes [:answer]}
                      options))))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(deftest a-leaf-step-is-answered-by-its-scripted-reply
  (register! :scripted-leaf [{:answer "forty-two"}])
  (let [result (run :scripted-leaf (question-workflow "scripted-leaf") {:question "What is 6 x 7?"})]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (= "forty-two" (get-in result [:outputs :answer])))))

(deftest the-provider-keeps-the-requests-it-received
  (register! :scripted-requests [{:answer "ok"}])
  (run :scripted-requests (question-workflow "scripted-requests") {:question "What is 6 x 7?"})
  (let [requests (sheet/scripted-provider-requests :scripted-requests)]
    (is (= 1 (count requests)))
    (is (str/includes? (request-text (first requests)) "Answer the question briefly."))
    (is (str/includes? (request-text (first requests)) "What is 6 x 7?"))))

(deftest replies-answer-steps-in-order
  (register! :scripted-order [{:first "one"} {:second "two"}])
  (let [workflow (sheet/workflow "scripted-order"
                   (sheet/blackboard {:question :string :first :string :second :string})
                   (sheet/sequence "both"
                     (sheet/llm "one" :instruction "First." :reads [:question] :writes [:first])
                     (sheet/llm "two" :instruction "Second." :reads [:question] :writes [:second])))
        result (run :scripted-order workflow {:question "q"})]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (= {:first "one" :second "two"} (select-keys (:outputs result) [:first :second])))
    (is (= 2 (count (sheet/scripted-provider-requests :scripted-order))))))

(deftest a-reply-that-breaks-the-reply-contract-fails-the-step
  (register! :scripted-violation [{:count "not a number"}])
  (let [workflow (sheet/workflow "scripted-violation"
                   (sheet/blackboard {:question :string :count :int})
                   (sheet/llm "count" :instruction "How many?" :reads [:question] :writes [:count]
                              :options {:max-retries 0}))
        result (run :scripted-violation workflow {:question "q"})]
    (is (= :failure (:status result)) (pr-str (select-keys result [:status :outputs])))
    (is (str/includes? (:error result) "Strict response violates the output contract") (:error result))))

(deftest a-contract-violation-is-repaired-by-the-next-reply
  (register! :scripted-repair [{:count "not a number"} {:count 7}])
  (let [workflow (sheet/workflow "scripted-repair"
                   (sheet/blackboard {:question :string :count :int})
                   (sheet/llm "count" :instruction "How many?" :reads [:question] :writes [:count]))
        result (run :scripted-repair workflow {:question "q"})]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (= 7 (get-in result [:outputs :count])))
    (is (= 2 (count (sheet/scripted-provider-requests :scripted-repair))))))

(deftest a-step-asking-after-the-script-is-used-up-fails-as-a-provider-failure
  (register! :scripted-exhausted [])
  (let [result (run :scripted-exhausted (question-workflow "scripted-exhausted" {:options {:max-retries 0}})
                    {:question "q"})]
    (is (= :failure (:status result)))
    (is (str/includes? (:error result) "LLM provider call failed") (:error result))
    (is (nil? (get-in result [:outputs :answer])))
    (is (pos? (count (sheet/scripted-provider-requests :scripted-exhausted))))))

(deftest an-llm-condition-is-answered-by-its-scripted-reply
  (doseq [[answer expected] [[true :success] [false :failure]]]
    (testing (str "reply " answer)
      (let [provider (keyword (str "scripted-condition-" answer))
            _ (register! provider [{:result answer}])
            workflow (sheet/workflow (str "scripted-condition-" answer)
                       (sheet/blackboard {:claim :string})
                       (sheet/llm-condition "holds" :instruction "Is the claim true?" :reads [:claim]))
            result (run provider workflow {:claim "c"})]
        (is (= expected (:status result)) (pr-str (select-keys result [:status :error])))))))

(deftest an-llm-decision-is-answered-by-its-scripted-reply
  (register! :scripted-decision [{:route "lookup"}])
  (let [workflow (sheet/workflow "scripted-decision"
                   (sheet/blackboard {:request :string :route [:enum "lookup" "research"]})
                   (sheet/llm-decision "route"
                     :instruction "Which operation addresses the request?"
                     :reads [:request] :writes [:route]))
        result (run :scripted-decision workflow {:request "r"})]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (= "lookup" (get-in result [:outputs :route])))))

(deftest a-reply-function-answers-by-the-instruction-the-step-was-asked
  (sheet/register-provider! :scripted-fn
    {:provider :scripted
     :reply-fn (fn [request]
                 (if (str/includes? (request-text request) "Shout it.")
                   {:answer "LOUD"}
                   {:answer "quiet"}))})
  (doseq [[instruction expected] [["Shout it." "LOUD"] ["Whisper it." "quiet"]]]
    (let [result (run :scripted-fn
                      (sheet/workflow (str "scripted-fn-" expected)
                        (sheet/blackboard {:question :string :answer :string})
                        (sheet/llm "answer" :instruction instruction :reads [:question] :writes [:answer]))
                      {:question "q"})]
      (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
      (is (= expected (get-in result [:outputs :answer])))))
  (is (= 2 (count (sheet/scripted-provider-requests :scripted-fn)))))

(deftest a-failing-reply-function-fails-the-step-as-a-provider-failure
  (sheet/register-provider! :scripted-fn-fails {:provider :scripted :reply-fn (fn [_] (throw (ex-info "boom" {})))})
  (let [result (run :scripted-fn-fails (question-workflow "scripted-fn-fails" {:options {:max-retries 0}})
                    {:question "q"})]
    (is (= :failure (:status result)))
    (is (str/includes? (:error result) "scripted reply function failed") (:error result))
    (is (= 1 (count (sheet/scripted-provider-requests :scripted-fn-fails))))))
