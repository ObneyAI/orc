(ns ai.obney.orc.gepa.tree-judges-test
  "Generated from specs/gepa.allium (BuiltInJudgesRunAsJudgeWorkflows,
   EveryModelCallIsAWorkflowStep, BoundedScore, DiagnosticPreservation,
   PreserveMetricIdentity): with :runtime :tree, the built-in :judges option
   grades each example by running the built-in judge workflows as steps of the
   evaluation workflow. Every test drives the public optimize! with a scripted
   provider that answers the target step, each judge's grading step and the
   proposal step."
  (:require [ai.obney.orc.gepa.interface :as gepa]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(defn- proposal-request? [text]
  (str/includes? text "write a new instruction"))

(defn- judge-of [text]
  (cond
    (str/includes? text "Grounding measures") :grounding
    (str/includes? text "Completeness measures") :completeness
    (str/includes? text "Reasoning quality measures") :reasoning
    (str/includes? text "Instruction-following measures") :instruction-following))

(defn- judge-answer [judge band feedback]
  (merge {:reasoning (str "analysis by " (name judge)) :band band :feedback feedback}
         (case judge
           :grounding {:grounded-claims ["supported"] :ungrounded-claims []}
           :completeness {:aspects-covered ["main"] :aspects-missing []}
           :reasoning {:reasoning-strengths ["clear"] :reasoning-weaknesses []}
           :instruction-following {:requirements-met ["answered"] :requirements-missed []})))

(defn- world-reply [{:keys [bands feedbacks failing-judge]}]
  (fn [request]
    (let [text (request-text request)]
      (cond
        (proposal-request? text)
        {:reasoning "Say more." :new-instruction "Answer the question. TIMES-2"}

        (judge-of text)
        (let [judge (judge-of text)]
          (when (= failing-judge judge)
            (throw (ex-info "scripted judge failure" {:judge judge})))
          (judge-answer judge (get bands judge) (get feedbacks judge)))

        :else {:answer "3"}))))

(defn- row [n]
  {"question" (str n) "answer" (str (* 3 n))})

(defn- target-workflow []
  (sheet/workflow (str "gepa-tree-judges-target-" (random-uuid))
    (sheet/blackboard {:question :string :answer :string})
    (sheet/llm "answer" :instruction "Answer the question. TIMES-1"
               :reads [:question] :writes [:answer])))

(defmacro ^:private with-world [[ctx sheet-id provider] world & body]
  `(let [provider# (keyword (str "gepa-judges-" (random-uuid)))]
     (sheet/register-provider! provider# {:provider :scripted :reply-fn (world-reply ~world)})
     (h/with-async-test-context [~ctx {:context {:llm-provider provider#}}]
       (let [~provider provider#
             ~sheet-id (sheet/build-workflow! ~ctx (target-workflow))]
         ~@body))))

(defn- optimize! [ctx sheet-id judges config]
  (gepa/optimize! ctx {:sheet-id sheet-id
                       :trainset (mapv row [1 2])
                       :valset (mapv row [1 2])
                       :judges judges
                       :config config
                       :runtime :tree
                       :inherit-from-previous false
                       :block? true
                       :timeout-ms 60000}))

(defn- gepa-events [ctx optimization-id event-type]
  (filterv #(and (= event-type (:event/type %)) (= optimization-id (:optimization-id %)))
           (h/read-all-events ctx)))

(def ^:private judges-config
  {:weights {:grounding 0.5 :completeness 0.5} :task "Answer the arithmetic question."})

(def ^:private world
  {:bands {:grounding 5 :completeness 3}
   :feedbacks {:grounding "Grounding is exact." :completeness "Completeness misses the working."}})

(deftest the-score-is-the-weighted-combination-of-the-judges-bands
  (with-world [ctx sheet-id provider] world
    (let [result (optimize! ctx sheet-id judges-config {:max-metric-calls 2})
          [event] (gepa-events ctx (:optimization-id result) :gepa/candidate-scored)]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (= 2 (count (:scores event))))
      (is (every? #(< (Math/abs (- 0.75 (double %))) 1e-9) (vals (:scores event)))
          "grounding band 5 scores 1.0, completeness band 3 scores 0.5, weighted equally"))))

(deftest the-weights-are-normalized
  (with-world [ctx sheet-id provider] world
    (let [result (optimize! ctx sheet-id
                            {:weights {:grounding 3.0 :completeness 1.0} :task "Answer."}
                            {:max-metric-calls 2})
          [event] (gepa-events ctx (:optimization-id result) :gepa/candidate-scored)]
      (is (every? #(< (Math/abs (- 0.875 (double %))) 1e-9) (vals (:scores event)))
          "(3 * 1.0 + 1 * 0.5) / 4"))))

(deftest feedback-reaches-the-proposal-step-joined-weakest-judge-first
  (with-world [ctx sheet-id provider] world
    (let [result (optimize! ctx sheet-id judges-config {:max-metric-calls 4
                                                        :reflection-minibatch-size 2})
          texts (mapv request-text (sheet/scripted-provider-requests provider))
          proposal (first (filter proposal-request? texts))
          weakest (some-> proposal (str/index-of "completeness (0.50): Completeness misses the working."))
          strongest (some-> proposal (str/index-of "grounding (1.00): Grounding is exact."))]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (some? proposal) "a proposal request was made")
      (is (and weakest strongest (< weakest strongest))
          "the weakest judge's feedback comes first"))))

(deftest each-judge-runs-as-a-traced-child-workflow-and-never-as-a-direct-call
  (with-world [ctx sheet-id provider] world
    (let [result (optimize! ctx sheet-id judges-config {:max-metric-calls 2})
          [event] (gepa-events ctx (:optimization-id result) :gepa/candidate-scored)
          judge-requests (filterv judge-of (mapv request-text (sheet/scripted-provider-requests provider)))]
      (is (= :completed (:status result)))
      (is (= 4 (count judge-requests)) "two judges for each of two examples, each a provider request of a workflow step")
      (doseq [run-id (vals (:run-ids event))]
        (let [family (sheet/get-execution-family ctx run-id)
              judge-steps (filterv #(= "judge" (:node-name %)) family)]
          (is (= #{"grounding-judge" "completeness-judge"}
                 (into #{} (comp (filter #(= :delegate (:node-type %)))
                                 (map :node-name)
                                 (filter #(str/ends-with? % "-judge")))
                       family))
              "each judge is a delegate step of the evaluation workflow")
          (is (= 2 (count judge-steps)) "each judge's own workflow ran as a delegated child run")
          (is (every? #(= :success (:status %)) judge-steps))))
      (doseq [dead ['grounding-judge 'instruction-following-judge 'reasoning-judge
                    'completeness-judge 'call-grounding-judge-llm 'call-tier1-judge-llm]]
        (is (nil? (ns-resolve 'ai.obney.orc.evaluation.core.logic dead))
            (str dead " is deleted"))
        (is (nil? (ns-resolve 'ai.obney.orc.evaluation.interface dead))
            (str dead " is not exported"))))))

(deftest a-judge-that-fails-fails-the-evaluation-and-never-becomes-a-zero
  (with-world [ctx sheet-id provider] (assoc world :failing-judge :completeness)
    (let [result (optimize! ctx sheet-id judges-config {:max-metric-calls 2})
          optimization-id (:optimization-id result)]
      (is (= :failed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (empty? (gepa-events ctx optimization-id :gepa/candidate-scored))
          "no partial or zero score was recorded")
      (is (empty? (gepa-events ctx optimization-id :gepa/optimization-completed))))))

(deftest a-judge-band-outside-the-rubric-fails-the-evaluation
  (with-world [ctx sheet-id provider] (assoc-in world [:bands :completeness] 9)
    (let [result (optimize! ctx sheet-id judges-config {:max-metric-calls 2})]
      (is (= :failed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (empty? (gepa-events ctx (:optimization-id result) :gepa/candidate-scored))))))

(deftest the-judge-configuration-is-the-metric-identity-recorded-at-start
  (with-world [ctx sheet-id provider] world
    (let [result (optimize! ctx sheet-id judges-config {:max-metric-calls 2})
          [started] (gepa-events ctx (:optimization-id result) :gepa/optimization-started)
          descriptor (:metric-descriptor started)]
      (is (= :judges (:kind descriptor)))
      (is (= "orc/judges" (:metric-id descriptor)))
      (is (= {:weights {:grounding 0.5 :completeness 0.5}
              :task "Answer the arithmetic question."}
             (:configuration descriptor)))
      (is (= descriptor (:metric-descriptor (gepa/get-optimization-summary ctx (:optimization-id result))))))))

(deftest the-built-in-judges-option-defaults-to-the-four-judges
  (with-world [ctx sheet-id provider] {:bands {:grounding 5 :instruction-following 5
                                               :reasoning 5 :completeness 5}
                                       :feedbacks {:grounding "g" :instruction-following "i"
                                                           :reasoning "r" :completeness "c"}}
    (let [result (optimize! ctx sheet-id true {:max-metric-calls 2})
          [started] (gepa-events ctx (:optimization-id result) :gepa/optimization-started)]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (= #{:grounding :instruction-following :reasoning :completeness}
             (set (keys (get-in started [:metric-descriptor :configuration :weights]))))))))

(deftest the-deleted-direct-call-judges-are-not-in-the-evaluation-interface
  (doseq [dead ['grounding-judge 'instruction-following-judge 'reasoning-judge
                'completeness-judge 'grounding-judge-sheet 'instruction-judge-sheet
                'reasoning-judge-sheet 'completeness-judge-sheet]]
    (is (nil? (ns-resolve 'ai.obney.orc.evaluation.interface dead)) (str dead)))
  (is (some? (resolve 'ai.obney.orc.evaluation.interface/rubric-outcome))))

(defn- judge-requests [provider]
  (filterv #(judge-of (request-text %)) (sheet/scripted-provider-requests provider)))

(deftest the-judges-see-exactly-the-targets-input-keys
  (with-world [ctx sheet-id provider] world
    (let [rows (mapv (fn [n] (assoc (row n) "gold" (str "GOLDVAL-" n))) [1 2])
          result (gepa/optimize! ctx {:sheet-id sheet-id :trainset rows :valset rows
                                      :judges judges-config :config {:max-metric-calls 2}
                                      :runtime :tree :inherit-from-previous false
                                      :block? true :timeout-ms 60000})
          texts (mapv (comp request-text) (judge-requests provider))]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (= 4 (count texts)))
      (is (not-any? #(str/includes? % "GOLDVAL") texts) "an expected field that is not an input never reaches a judge")
      (is (every? #(str/includes? % "\"question\"") texts) "the target's input reaches the judges"))))

(deftest an-input-named-label-reaches-the-judges
  (with-world [ctx sheet-id provider] world
    (let [labelled (sheet/build-workflow! ctx
                     (sheet/workflow (str "gepa-tree-judges-label-" (random-uuid))
                       (sheet/blackboard {:question :string :label :string :answer :string})
                       (sheet/llm "answer" :instruction "Answer the question. TIMES-1"
                                  :reads [:question :label] :writes [:answer])))
          rows (mapv #(assoc (row %) "label" (str "LABELVAL-" %)) [1 2])
          result (gepa/optimize! ctx {:sheet-id labelled :trainset rows :valset rows
                                      :judges judges-config :config {:max-metric-calls 2}
                                      :runtime :tree :inherit-from-previous false
                                      :block? true :timeout-ms 60000})
          texts (mapv request-text (judge-requests provider))]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (every? #(str/includes? % "LABELVAL") texts)))))

(deftest the-judge-model-is-applied-and-recorded-in-the-metric-identity
  (with-world [ctx sheet-id provider] world
    (let [result (optimize! ctx sheet-id (assoc judges-config :model "judge/model-x")
                            {:max-metric-calls 2})
          [started] (gepa-events ctx (:optimization-id result) :gepa/optimization-started)
          requests (sheet/scripted-provider-requests provider)]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (= "judge/model-x" (get-in started [:metric-descriptor :configuration :model])))
      (is (= #{"judge/model-x"} (into #{} (map :model) (judge-requests provider))))
      (is (not-any? #(= "judge/model-x" (:model %))
                    (remove #(judge-of (request-text %)) requests))
          "the target step keeps its own model resolution"))))

(deftest an-invalid-judges-configuration-is-refused-before-any-event
  (with-world [ctx sheet-id provider] world
    (doseq [bad [{:weights {:nope 1.0}}
                 {:weights {:grounding -1.0 :completeness 2.0}}
                 {:weights {:grounding 0.0}}
                 {:weights {:grounding 1.0} :model 7}]]
      (let [result (optimize! ctx sheet-id bad {:max-metric-calls 2})]
        (is (= ::anom/incorrect (::anom/category result)) (pr-str bad result))
        (is (string? (::anom/message result)))))
    (is (empty? (filter #(= "gepa" (namespace (:event/type %))) (h/read-all-events ctx))))))

(deftest the-judges-of-one-example-run-in-parallel
  (with-world [ctx sheet-id provider] world
    (let [result (optimize! ctx sheet-id judges-config {:max-metric-calls 2})
          [event] (gepa-events ctx (:optimization-id result) :gepa/candidate-scored)
          family (sheet/get-execution-family ctx (first (vals (:run-ids event))))]
      (is (some #(= :parallel (:node-type %)) family)))))
