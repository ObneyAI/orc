(ns ai.obney.orc.gepa.proposal-step-test
  "Generated from specs/gepa.allium: ProposalIsAModelStep, FailedProposalSkipsTheRound,
   PersistedReflectionPromptTemplate, PersistedReflectionOptions and
   ReflectionBudgetCheckedBeforeEachProposal. The golden runs of the Python gepa
   library (components/gepa-service/test/resources/gepa_reference) say what the
   proposal step must carry and what a round does with each kind of response.
   Requests are read from a scripted provider; provider failures come from a real
   provider whose HTTP transport is replaced."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [cheshire.core :as json]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [hato.client :as http]
            [litellm.router :as router]))

(def ^:private golden-files
  ["a_defaults_seed0" "b_defaults_seed1" "c_merge_seed0" "c2_merge_seed16"
   "d_no_skip_perfect_seed0" "e_minibatch2_seed0"])

(defn- golden-run [file]
  (with-open [reader (io/reader (io/resource (str "resources/gepa_reference/" file ".json")))]
    (json/parse-stream reader false)))

(def ^:private template-parts
  (let [template logic/python-gepa-prompt-template
        [before-current rest-1] (str/split template #"<curr_param>" 2)
        [between after] (str/split rest-1 #"<side_info>" 2)]
    {:before-current before-current :between between :after after}))

(defn- reflected-iterations
  "Every golden iteration that sent a reflection prompt: the instruction it
   rewrote, the examples block it carried, the response it received and the
   instruction the library took from it."
  []
  (vec (for [file golden-files
             iteration (get (golden-run file) "iterations")
             :let [prompts (get iteration "reflection_prompt")]
             :when (seq prompts)
             [component prompt] prompts
             :let [{:keys [before-current between after]} template-parts
                   instruction (get-in iteration ["parent" "candidate" component])
                   head (str before-current instruction between)
                   examples (subs prompt (count head) (- (count prompt) (count after)))]]
         {:file file
          :iteration (get iteration "iteration")
          :component component
          :prompt prompt
          :head head
          :instruction instruction
          :examples examples
          :dataset (get-in iteration ["reflective_dataset" component])
          :raw (get-in iteration ["reflection_raw_output" component])
          :extracted (get-in iteration ["proposed_instruction" component])})))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(defn- proposal-request? [text]
  (str/includes? text "Your task is to write a new instruction for the assistant."))

(defn- times-of [text]
  (some-> (re-find #"TIMES-(\d+)" text) second parse-long))

(defn- question-of [text]
  (some-> (re-find #"question: (\d+)" text) second parse-long))

(defn- register-scripted! [provider reply-fn]
  (sheet/register-provider! provider {:provider :scripted :reply-fn reply-fn})
  provider)

(defn- scripted-proposal-requests [provider]
  (filterv proposal-request? (mapv request-text (sheet/scripted-provider-requests provider))))

(deftest the-proposal-step-carries-what-the-librarys-prompt-carries
  (let [provider (register-scripted! (keyword (str "gepa-proposal-" (random-uuid)))
                                     (fn [_] {:reasoning "reasoned" :new-instruction "x"}))
        golden (reflected-iterations)
        {:keys [before-current between after]} template-parts
        task (subs after (count "\n```\n\n")
                   (- (count after) (count "\n\nProvide the new instructions within ``` blocks.")))
        current-framing (first (str/split-lines before-current))
        examples-framing (first (str/split-lines (str/replace-first between "\n```\n\n" "")))]
    (is (< 100 (count golden)) "the golden runs hold many reflected iterations")
    (is (every? #(str/starts-with? (:prompt %) (:head %)) golden)
        "each golden prompt is the library template around that iteration's instruction")
    (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
      (let [sheet-id (sheet/build-workflow!
                       ctx (sheet/workflow "gepa-proposal-golden"
                             (sheet/blackboard (logic/proposal-blackboard nil))
                             (logic/proposal-step "propose" {})))]
        (doseq [{:keys [file iteration instruction examples dataset]}
                (vals (into {} (map (juxt (juxt :instruction :examples) identity)) golden))
                :let [label (str file " iteration " iteration)
                      rendered (logic/format-reflective-examples dataset)
                      before (count (sheet/scripted-provider-requests provider))
                      result (sheet/execute ctx sheet-id {:current-instruction instruction
                                                          :examples-with-feedback rendered}
                                            :tick-id (random-uuid) :timeout-ms 20000 :max-ticks 1)
                      text (first (filter #(and (proposal-request? %)
                                                (str/includes? % (str "current-instruction: " instruction)))
                                          (map request-text (drop before (sheet/scripted-provider-requests provider)))))]]
          (is (= examples rendered) (str label ": the rendered examples equal the library's block"))
          (is (= :success (:status result)) label)
          (is (some? text) (str label ": the step made a proposal request"))
          (is (str/starts-with? (str text) task) (str label ": the instruction is the template's task text"))
          (is (str/includes? (str text) (str "`current-instruction` (str): " current-framing))
              (str label ": the current instruction is described by the template's framing sentence"))
          (is (str/includes? (str text) (str "`examples-with-feedback` (str): " examples-framing))
              (str label ": the examples are described by the template's framing sentence"))
          (is (str/includes? (str text) (str "current-instruction: " instruction "\n\nexamples-with-feedback: " examples))
              (str label ": the request carries the library's instruction and examples block")))))))

(deftest the-default-template-splits-into-the-task-text-and-its-two-inputs
  (let [{:keys [after]} template-parts
        parts (logic/reflection-template-parts nil)]
    (is (str/starts-with? (:instruction parts) "Your task is to write a new instruction for the assistant."))
    (is (str/ends-with? (:instruction parts) "include that in the instruction as well."))
    (is (not (str/includes? (:instruction parts) "```")))
    (is (str/includes? after (:instruction parts)))
    (is (= [:current-instruction :examples-with-feedback] (:reads parts)))
    (is (= parts (logic/reflection-template-parts logic/python-gepa-prompt-template)))))

(deftest a-custom-template-without-its-placeholders-becomes-the-instruction
  (testing "a template that puts the examples first reads them first"
    (let [parts (logic/reflection-template-parts
                  "Examples:\n<side_info>\nCurrent text: <curr_param>\nRewrite the text so it scores higher.")]
      (is (= [:examples-with-feedback :current-instruction] (:reads parts)))
      (is (= "Examples:\n\nCurrent text: \nRewrite the text so it scores higher." (:instruction parts)))))
  (testing "the library's closing line, which asks for a fenced reply, is dropped because the step has a typed output"
    (let [parts (logic/reflection-template-parts logic/general-rules-prompt-template)]
      (is (not (str/ends-with? (:instruction parts) "Provide the new instructions within ``` blocks.")))
      (is (str/includes? (:instruction parts) "Turn what the feedback shows into general rules")))))

(deftest a-template-missing-a-placeholder-is-refused
  (doseq [[label template]
          {"one template for every component" "Rewrite this: <curr_param>"
           "a template for one component" {"answer" "Examples: <side_info>"}}]
    (h/with-async-test-context [ctx {:context {:llm-provider (register-scripted!
                                                               (keyword (str "gepa-refuse-" (random-uuid)))
                                                               (fn [_] {:answer "1"}))}}]
      (let [sheet-id (sheet/build-workflow! ctx (sheet/workflow (str "gepa-refuse-" (random-uuid))
                                                  (sheet/blackboard {:question :string :answer :string})
                                                  (sheet/llm "answer" :instruction "Answer. TIMES-1"
                                                             :reads [:question] :writes [:answer])))
            result (gepa/optimize! ctx {:sheet-id sheet-id :trainset [{"question" "1" "answer" "1"}]
                                        :valset [{"question" "1" "answer" "1"}]
                                        :metric-fn (fn [_ _] {:score 0.0 :feedback "no"})
                                        :config {:max-metric-calls 3 :reflection-prompt-template template}
                                        :inherit-from-previous false
                                        :block? true :timeout-ms 30000})]
        (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category result)) (str label ": " (pr-str result)))
        (is (re-find #"placeholder" (str (:cognitect.anomalies/message result))) label)
        (is (empty? (filterv #(= "gepa" (namespace (:event/type %))) (h/read-all-events ctx)))
            (str label ": no GEPA event was recorded"))))))

(defn- row [n]
  {"question" (str n) "answer" (str (* 3 n))})

(defn- metric [input output]
  (let [expected (get input "answer")
        actual (or (:answer output) (get output "answer"))]
    {:score (if (= expected (str actual)) 1.0 0.0)
     :feedback (str "expected " expected " but the assistant said " actual)}))

(defn- target-workflow [workflow-name]
  (sheet/workflow workflow-name
    (sheet/blackboard {:question :string :answer :string})
    (sheet/llm "answer" :instruction "Answer the question. TIMES-1"
               :reads [:question] :writes [:answer])))

(defn- gepa-events [ctx optimization-id event-type]
  (filterv #(and (= event-type (:event/type %)) (= optimization-id (:optimization-id %)))
           (h/read-all-events ctx)))

(defn- optimize! [ctx sheet-id {:keys [trainset valset config]}]
  (gepa/optimize! ctx {:sheet-id sheet-id :trainset trainset :valset valset
                       :metric-fn metric :config config
                       :inherit-from-previous false
                       :block? true :timeout-ms 120000}))

(defn- answer-reply [text]
  {:answer (str (* (or (times-of text) 1) (question-of text)))})

(deftest a-round-carries-the-text-the-library-extracted
  (let [golden (reflected-iterations)
        extracted (vec (distinct (map :extracted golden)))
        padded "  Padded text.\n"
        shapes (into extracted ["   \n  " padded])
        texts (mapv str/trim shapes)
        blank? str/blank?
        position (atom -1)
        provider (register-scripted!
                   (keyword (str "gepa-shapes-" (random-uuid)))
                   (fn [request]
                     (let [text (request-text request)]
                       (if (proposal-request? text)
                         {:reasoning "reasoned" :new-instruction (nth shapes (swap! position inc))}
                         (answer-reply text)))))]
    (is (some blank? extracted) "the library's extraction was sometimes empty")
    (is (some #(str/includes? % "```") extracted) "some extracted instructions hold fences of their own")
    (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
      (let [sheet-id (sheet/build-workflow! ctx (target-workflow (str "gepa-shapes-target-" (random-uuid))))
            cost (+ 1 (* 2 (count texts)))
            result (optimize! ctx sheet-id {:trainset [(row 1)] :valset [(row 1)]
                                            :config {:max-metric-calls cost
                                                     :reflection-minibatch-size 1}})
            optimization-id (:optimization-id result)
            created (gepa-events ctx optimization-id :gepa/candidate-created)
            settled (gepa-events ctx optimization-id :gepa/round-settled)]
        (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
        (is (every? #(= :rejected (:outcome %)) settled)
            "an empty proposal is evaluated and rejected, as the library did")
        (is (= texts (mapv #(get-in % [:instructions "answer"]) (rest created)))
            "a child carries exactly the text the model proposed, trimmed as the library trims its extraction")))))

(deftest an-empty-proposal-is-evaluated-as-the-library-evaluated-it
  (let [golden (-> (golden-run "a_defaults_seed0") (get "iterations") second)
        library-calls (- (get golden "total_metric_calls_after") (get golden "total_metric_calls_before"))
        provider (register-scripted!
                   (keyword (str "gepa-empty-" (random-uuid)))
                   (fn [request]
                     (let [text (request-text request)]
                       (if (proposal-request? text)
                         {:reasoning "reasoned" :new-instruction "   \n  "}
                         (answer-reply text)))))]
    (is (= "reflective_rejected" (get golden "outcome")))
    (is (= {"writer" ""} (get golden "proposed_instruction")))
    (is (= 3 (count (get golden "minibatch_ids"))))
    (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
      (let [sheet-id (sheet/build-workflow! ctx (target-workflow (str "gepa-empty-target-" (random-uuid))))
            result (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset (mapv row [4 5])
                                            :config {:max-metric-calls 3 :reflection-minibatch-size 3}})
            optimization-id (:optimization-id result)
            created (gepa-events ctx optimization-id :gepa/candidate-created)
            settled (gepa-events ctx optimization-id :gepa/round-settled)
            spent (get-in (:query/result (gepa/get-progress ctx optimization-id)) [:metric-calls :used])]
        (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
        (is (= [:rejected] (mapv :outcome settled)))
        (is (= {"answer" ""} (:instructions (second created))))
        (is (= library-calls (- spent 2)) "the round spent the metric calls the library spent")))))

(def ^:private http-provider :gepa-proposal-http)

(defn- error-body [message]
  (str "{\"error\":{\"message\":\"" message "\"}}"))

(defn- completion [content tokens]
  {:status 200
   :body {:id "r" :model "controlled/model"
          :choices [{:index 0 :finish_reason "stop"
                     :message {:role "assistant" :content (json/generate-string content)}}]
          :usage {:prompt_tokens 1 :completion_tokens (dec tokens) :total_tokens tokens}}})

(defn- body-text [opts]
  (let [body (json/parse-string (:body opts) true)]
    (str/join "\n" (map (fn [{:keys [content]}]
                          (if (string? content) content (str/join "\n" (keep :text content))))
                        (:messages body)))))

(def ^:private rate-limited {:status 429 :body (error-body "rate limit reached, retry later")})
(def ^:private unavailable {:status 503 :body (error-body "upstream unavailable")})
(def ^:private refused {:status 400 :body (error-body "bad request shape")})

(defn- proposed [instruction & [tokens]]
  {:instruction instruction :tokens (or tokens 10)})

(defn- run-http-world
  "Optimize through a real provider whose transport answers the target model
   from the question and the proposal step from `proposals`, in order (the last
   repeats). Returns the proposal request count, the result and the context's
   events through `inspect`."
  [{:keys [proposals config inspect]}]
  (sheet/register-provider! http-provider {:provider :openrouter :model "controlled/model"
                                           :config {:api-key "synthetic-api-key-not-sent"}})
  (let [proposal-count (atom 0)]
    (try
      (with-redefs [http/post
                    (fn [_ opts]
                      (let [text (body-text opts)]
                        (future
                          (if (proposal-request? text)
                            (let [n (swap! proposal-count inc)
                                  r (nth proposals (min (dec n) (dec (count proposals))))]
                              (if (:status r)
                                r
                                (completion {"reasoning" "reasoned" "new-instruction" (:instruction r)}
                                            (:tokens r))))
                            (completion {"answer" (str (* (or (times-of text) 1) (question-of text)))} 1)))))]
        (h/with-async-test-context [ctx {:context {:llm-provider http-provider :tenant-id (random-uuid)}}]
          (let [sheet-id (sheet/build-workflow! ctx (target-workflow (str "gepa-http-target-" (random-uuid))))
                result (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset (mapv row [4 5])
                                                :config (merge {:max-metric-calls 8
                                                                :reflection-minibatch-size 3
                                                                :reflection-lm "controlled/model"}
                                                               config)})]
            (inspect {:ctx ctx :result result :proposal-requests @proposal-count}))))
      (finally (router/unregister! http-provider)))))

(defn- outcomes [{:keys [ctx result]}]
  (let [optimization-id (:optimization-id result)]
    {:created (gepa-events ctx optimization-id :gepa/candidate-created)
     :settled (gepa-events ctx optimization-id :gepa/round-settled)
     :status (:status result)}))

(deftest a-temporary-provider-failure-is-attempted-once-more
  (testing "a temporary failure then a reply: one more attempt, the proposal is used"
    (run-http-world
      {:proposals [rate-limited (proposed "Answer the question. TIMES-3")]
       :config {:max-metric-calls 5}
       :inspect (fn [{:keys [proposal-requests] :as world}]
                  (let [{:keys [created settled status]} (outcomes world)]
                    (is (= :completed status))
                    (is (= 2 proposal-requests))
                    (is (= [:accepted] (mapv :outcome settled)))
                    (is (= {"answer" "Answer the question. TIMES-3"} (:instructions (second created))))))}))
  (testing "two temporary failures settle the round as skipped, with no candidate"
    (run-http-world
      {:proposals [unavailable unavailable]
       :config {:max-metric-calls 5}
       :inspect (fn [{:keys [proposal-requests] :as world}]
                  (let [{:keys [created settled status]} (outcomes world)]
                    (is (= :completed status))
                    (is (= 2 proposal-requests) "exactly one more attempt, no third")
                    (is (= [:skipped] (mapv :outcome settled)))
                    (is (= 1 (count created)))))})))

(deftest a-permanent-refusal-is-not-sent-again
  (run-http-world
    {:proposals [refused]
     :config {:max-metric-calls 5}
     :inspect (fn [{:keys [proposal-requests] :as world}]
                (let [{:keys [created settled status]} (outcomes world)]
                  (is (= :completed status))
                  (is (= 1 proposal-requests))
                  (is (= [:skipped] (mapv :outcome settled)))
                  (is (= 1 (count created)))))}))

(deftest the-reflection-options-reach-the-proposal-request
  (let [provider (register-scripted!
                   (keyword (str "gepa-options-" (random-uuid)))
                   (fn [request]
                     (let [text (request-text request)]
                       (if (proposal-request? text)
                         {:reasoning "reasoned" :new-instruction "Answer the question. TIMES-3"}
                         (answer-reply text)))))]
    (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
      (let [sheet-id (sheet/build-workflow! ctx (target-workflow (str "gepa-options-target-" (random-uuid))))]
        (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset (mapv row [4 5])
                                 :config {:max-metric-calls 3
                                          :reflection-minibatch-size 3
                                          :reflection-lm "reflector/model"
                                          :reflection-options {:temperature 0.25 :max-tokens 700}}})
        (let [requests (filterv #(proposal-request? (request-text %))
                                (sheet/scripted-provider-requests provider))]
          (is (= 1 (count requests)))
          (is (= "reflector/model" (:model (first requests))))
          (is (= 0.25 (:temperature (first requests))))
          (is (= 700 (:max-tokens (first requests)))))))))

(defn- two-component-workflow [workflow-name]
  (sheet/workflow workflow-name
    (sheet/blackboard {:question :string :middle :string :answer :string})
    (sheet/sequence "chain"
      (sheet/llm "first" :instruction "First step. TIMES-1" :reads [:question] :writes [:middle])
      (sheet/llm "second" :instruction "Second step. TIMES-1" :reads [:middle] :writes [:answer]))))

(deftest a-template-for-one-component-is-used-for-its-proposals-only
  (let [provider (register-scripted!
                   (keyword (str "gepa-per-component-" (random-uuid)))
                   (fn [request]
                     (let [text (request-text request)]
                       (cond
                         (str/includes? text "FIRST-TEMPLATE-TASK") {:reasoning "r" :new-instruction "First step. TIMES-1 revised"}
                         (proposal-request? text) {:reasoning "r" :new-instruction "Second step. TIMES-1 revised"}
                         (str/includes? text "First step") {:middle (str (question-of text))}
                         :else {:answer (str (* (or (times-of text) 1) (parse-long (second (re-find #"middle: (\d+)" text)))))}))))]
    (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
      (let [sheet-id (sheet/build-workflow! ctx (two-component-workflow (str "gepa-two-" (random-uuid))))
            result (optimize! ctx sheet-id
                              {:trainset (mapv row [1 2]) :valset (mapv row [3])
                               :config {:max-metric-calls 7
                                        :reflection-minibatch-size 2
                                        :reflection-prompt-template
                                        {"first" "Before: <curr_param>\nAfter: <side_info>\nFIRST-TEMPLATE-TASK: improve it."}}})
            optimization-id (:optimization-id result)
            started (gepa-events ctx optimization-id :gepa/round-started)
            requests (filterv #(or (proposal-request? %) (str/includes? % "FIRST-TEMPLATE-TASK"))
                              (mapv request-text (sheet/scripted-provider-requests provider)))
            by-component (group-by #(if (str/includes? % "FIRST-TEMPLATE-TASK") "first" "second") requests)]
        (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
        (is (= ["first" "second"] (mapv :component started)))
        (is (= 1 (count (get by-component "first"))))
        (is (= 1 (count (get by-component "second"))))
        (is (str/includes? (first (get by-component "first")) "current-instruction: First step. TIMES-1"))
        (is (str/includes? (first (get by-component "second")) "current-instruction: Second step. TIMES-1"))
        (is (not (proposal-request? (first (get by-component "first"))))
            "the component with its own template does not receive the default template's task")))))

(defn- reflection-tokens [{:keys [ctx result]}]
  (transduce (map #(get-in % [:usage :total-tokens] 0)) +
             (gepa-events ctx (:optimization-id result) :gepa/proposer-call-completed)))

(deftest no-proposal-starts-once-the-recorded-reflection-tokens-reach-the-budget
  (run-http-world
    {:proposals [(proposed "Answer the question. TIMES-1 a" 60)
                 (proposed "Answer the question. TIMES-1 b" 60)
                 (proposed "Answer the question. TIMES-1 c" 60)]
     :config {:max-metric-calls 200 :max-reflection-tokens 100}
     :inspect (fn [{:keys [proposal-requests] :as world}]
                (let [{:keys [settled status]} (outcomes world)]
                  (is (= :completed status))
                  (is (= 2 proposal-requests)
                      "the second call starts at 60 of 100 tokens; the third would start at 120")
                  (is (= 2 (count settled)))
                  (is (= 120 (reflection-tokens world))
                      "one call may take the total past the budget by its own usage")))}))

(deftest progress-reports-the-tokens-the-proposal-steps-recorded
  (run-http-world
    {:proposals [(proposed "Answer the question. TIMES-3" 60)]
     :config {:max-metric-calls 8 :max-reflection-tokens 1000}
     :inspect (fn [{:keys [ctx result proposal-requests] :as world}]
                (let [progress (:query/result (gepa/get-progress ctx (:optimization-id result)))]
                  (is (= :completed (:status result)))
                  (is (= 1 proposal-requests))
                  (is (= 60 (reflection-tokens world)) "the proposal call recorded the provider's usage")
                  (is (= {:used 60 :budget 1000} (:reflection-tokens progress))
                      "progress reports the tokens of the recorded proposal calls")))}))
