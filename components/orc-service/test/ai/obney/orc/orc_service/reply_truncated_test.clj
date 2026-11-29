(ns ai.obney.orc.orc-service.reply-truncated-test
  "LengthTruncatedRepliesAreExplained for the researcher and ordinary steps:
   a reply cut off at the provider's length limit is a truncated reply, never
   missing code or missing output."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [hato.client :as http]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]))

(def truncated-body
  {:id "cut-1" :model "controlled/resolved"
   :usage {:prompt_tokens 20 :completion_tokens 4096 :total_tokens 4116
           :completion_tokens_details {:reasoning_tokens 4096}}
   :choices [{:finish_reason "length"
              :message {:role "assistant" :content ""}}]})

(defn- register! []
  (llm/register-provider! :truncation-service-test
                          {:provider :openrouter :model "controlled/model"
                           :config {:api-key "synthetic-not-sent"}}))

(def researcher-node
  {:type :repl-researcher :name "truncated-researcher"
   :instruction "Find the answer" :reads [:question] :writes [:answer]
   :max-iterations 3 :model "controlled/model"})

(def blackboard
  {:question {:key :question :schema :string :value "q" :version 1}
   :answer {:key :answer :schema :string :value nil :version 0}})

(deftest truncated-researcher-reply-is-not-missing-code
  (register!)
  (let [calls (atom 0)
        result (with-redefs [http/post (fn [& _] (swap! calls inc)
                                         (future {:status 200 :body truncated-body}))]
                 (processors/execute-repl-researcher
                  researcher-node blackboard :truncation-service-test
                  {:llm-provider :truncation-service-test}))
        reported (pr-str result)]
    (is (= :failure (:status result)))
    (is (not (str/includes? reported "did not generate code")) reported)
    (is (str/includes? reported "length limit") reported)
    (is (str/includes? reported ":max-tokens") reported)
    (is (str/includes? reported "4096") "hidden reasoning tokens are named")
    (is (= 1 @calls) "recovery is unchanged: the single-pass researcher fails on its first reply")))

(def marker-final
  "[[ ## code ## ]]\n(final! {:answer \"recovered\"})\n\n[[ ## completed ## ]]")

(deftest truncated-recursive-researcher-reply-is-recorded-as-an-iteration-error
  (register!)
  (let [calls (atom 0)
        result (with-redefs [http/post
                             (fn [& _]
                               (let [n (swap! calls inc)]
                                 (future {:status 200
                                          :body (if (= 1 n)
                                                  truncated-body
                                                  {:id "ok" :model "controlled/resolved"
                                                   :usage {:prompt_tokens 5 :completion_tokens 5 :total_tokens 10}
                                                   :choices [{:finish_reason "stop"
                                                              :message {:role "assistant" :content marker-final}}]})})))]
                 (processors/execute-repl-researcher
                  (assoc researcher-node :rlm {:recursive? true})
                  blackboard :truncation-service-test
                  {:llm-provider :truncation-service-test
                   :researcher-ownership-epoch 1
                   :claim-researcher-effect! (fn [_] {:command-result/events []})
                   :complete-researcher-effect! (fn [_] {:command-result/events []})}))
        first-iteration (first (:iterations result))
        reported (pr-str first-iteration)]
    (is (= :running (:status result)) (pr-str result))
    (is (= 1 @calls) "one provider call per quantum; the failure is recorded, not terminal")
    (is (= 1 (count (:iterations result))))
    (is (not (str/includes? reported "did not generate code")) reported)
    (is (str/includes? reported ":max-tokens") reported)))

(deftest truncated-ordinary-step-fails-as-a-truncated-reply
  (register!)
  (let [node {:type :llm :name "truncated-step" :instruction "Answer"
              :reads [:question] :writes [:answer] :model "controlled/model"}
        result (with-redefs [http/post (fn [& _] (future {:status 200 :body truncated-body}))]
                 (processors/execute-ai
                  node blackboard :truncation-service-test
                  :options {:max-retries 0 :max-tokens 4096}))]
    (is (= :failure (:status result)))
    (is (= :reply-truncated (:failure-kind result)))
    (is (str/includes? (:error result) ":max-tokens"))))
