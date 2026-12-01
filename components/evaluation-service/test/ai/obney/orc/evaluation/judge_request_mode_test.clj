(ns ai.obney.orc.evaluation.judge-request-mode-test
  "A built-in judge may declare its request mode (strict :json-schema, function
   :function-calling or marker :marker) beside its model. A judge that declares
   none asks the way any model step does; judges that differ only in their
   request mode are different behaviours."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [ai.obney.orc.evaluation.core.logic :as logic]
            [ai.obney.orc.evaluation.interface :as evaluation]
            [ai.obney.orc.orc-service.core.logic :as service-logic]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def ^:private feedback-rubric
  {:criterion "Is the category the one a support agent would choose?"
   :stance "Be strict."
   :bands {1 "Wrong category." 2 "Defensible." 3 "The category a support agent would choose."}
   :feedback :required})

(def ^:private reply
  {:category "billing"
   :reasoning "The category follows the ticket."
   :requirements-met ["picked a category"]
   :requirements-missed []
   :band 2
   :feedback "Name the billing sub-type next time."})

(defn- workflow [judge-config]
  (sheet/workflow "request-mode-judged"
    (sheet/blackboard {:ticket-message :string :category :string})
    (sheet/judges {:category-check (merge {:type :instruction-following
                                           :rubric feedback-rubric
                                           :purposes #{:learning}}
                                          judge-config)})
    (sheet/llm "classify"
      :instruction "Classify the ticket into one category."
      :reads [:ticket-message]
      :writes [:category]
      :judges ["category-check"])))

(defn- wire-mode [request]
  (cond (get-in request [:response-format :type]) :strict
        (seq (:tools request)) :function
        :else :marker))

(defn- judge-wire-mode
  "Run the judged workflow on a scripted provider and name how the judge's
   request asked for its answer: the second request, after the host's."
  [judge-config]
  (let [provider (keyword (str "judge-request-mode-" (random-uuid)))]
    (sheet/register-provider! provider
                              {:provider :scripted
                               :reply-fn (fn [_] (if (= :none (get-in judge-config [:rubric :feedback]))
                                                   (assoc reply :band "2")
                                                   reply))})
    (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
      (let [sheet-id (sheet/build-workflow! ctx (workflow judge-config))
            result (sheet/execute ctx sheet-id {:ticket-message "URGENT: billing error."})
            settled? #(seq (filter (fn [a] (not= :pending (:status a)))
                                   (evaluation/get-assessments ctx {:sheet-id sheet-id})))]
        (is (= "billing" (get-in result [:outputs :category])))
        (is (h/settle-until! settled? :timeout-ms 60000))
        (let [[assessment] (evaluation/get-assessments ctx {:sheet-id sheet-id})
              requests (sheet/scripted-provider-requests provider)]
          (is (= :scored (:status assessment)) (pr-str assessment))
          (is (= 2 (count requests)))
          (wire-mode (second requests)))))))

(deftest a-judge-that-declares-no-request-mode-asks-the-way-any-model-step-does
  (is (= :strict (judge-wire-mode {}))))

(deftest a-judge-declaring-marker-mode-asks-for-marker-framing
  (is (= :marker (judge-wire-mode {:output-mode :marker}))))

(deftest a-judge-declaring-function-mode-asks-through-a-function-call
  (is (= :function (judge-wire-mode {:output-mode :function-calling}))))

(def ^:private score-only {:rubric (assoc feedback-rubric :feedback :none) :purposes #{:monitoring}})

(deftest a-score-only-judge-declaring-no-request-mode-decides-through-a-native-function
  (is (= :function (judge-wire-mode score-only))))

(deftest a-score-only-judge-honours-a-declared-marker-mode
  (is (= :marker (judge-wire-mode (assoc score-only :output-mode :marker)))))

(deftest a-score-only-judge-honours-a-declared-strict-mode
  (is (= :strict (judge-wire-mode (assoc score-only :output-mode :json-schema)))))

(deftest a-judge-declaring-an-unknown-request-mode-is-refused-up-front
  (h/with-async-test-context [ctx {}]
    (let [message (try (sheet/build-workflow! ctx (workflow {:output-mode :bogus}))
                       nil
                       (catch Throwable t (str (ex-message t) " " (pr-str (ex-data t)))))]
      (is (some? message) "the declaration is refused")
      (is (str/includes? (str message) ":bogus"))
      (is (str/includes? (str message) ":function-calling")))))

(deftest judges-that-differ-only-in-request-mode-are-different-behaviours
  (h/with-async-test-context [ctx {:context {:llm-provider :scripted-modes}}]
    (let [build (fn [form mode]
                  (logic/build-behaviour! ctx :instruction-following form
                                          (cond-> {} mode (assoc :output-mode mode))))]
      (doseq [form [:feedback :score-only]]
        (let [ids (mapv #(build form %) [nil :marker :json-schema :function-calling])]
          (is (= 4 (count (set ids))) (str form " builds four behaviours"))))
      (testing "no declaration keeps today's name"
        (is (= "judge-instruction-following-feedback"
               (:workflow-name (logic/behaviour :instruction-following :feedback {}))))
        (is (= "judge-instruction-following-score-only"
               (:workflow-name (logic/behaviour :instruction-following :score-only {})))))
      (testing "no declaration puts no request mode in the definition"
        (doseq [form [:feedback :score-only]]
          (is (not (str/includes? (pr-str (logic/behaviour :instruction-following form {}))
                                  "output-mode")))))
      (testing "the feedback node carries the declared mode as its own option"
        (let [sheet-id (build :feedback :marker)
              node (first (filter #(= "grade" (:name %)) (sheet/get-nodes-for-sheet ctx sheet-id)))]
          (is (= :marker (get-in node [:options :output-mode]))))))))

(deftest the-attached-judge-config-validator-names-the-allowed-modes
  (let [message (service-logic/config-error {:type :grounding :output-mode :bogus})]
    (is (some? message))
    (is (str/includes? (str message) ":bogus"))
    (is (str/includes? (str message) ":json-schema")))
  (is (nil? (service-logic/config-error {:type :grounding :output-mode :marker}))))
