(ns ai.obney.orc.evaluation.rr33-judges-told-the-contract-test
  "RR-33 — judges are told the producer's contract.

   Judges run as ORC judge workflows (behaviour trees). Two things the judge
   workflow is told must stay honest:

     1. the assessed node's outputs are described as its declared output
        fields, one value per field (not free-form producer output);
     2. the task (`:host-instruction`) is composed in priority order: the
        node's instruction, else the judge's declared :criteria, else the
        declared write keys, else the 'No instruction provided' sentinel.

   Every test drives the live processor path (RR-31's pattern: attach a
   judge, complete the node, let the evaluation processors run the judge
   workflow) with `llm/predict` as the scripted provider seam, and reads
   what the judge workflow's grading call was handed (its inputs and the
   module's input descriptions)."
  (:require             [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.evaluation.interface]
            [ai.obney.orc.ontology.interface]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]))


(defn- set-learning-judges-enabled!
  "Sets the switch through the LEGACY command name, which external senders still use."
  [ctx]
  (h/run-and-apply! ctx {:command/name :ontology/set-living-description-enabled
                         :command/id (random-uuid)
                         :command/timestamp (time/now)
                         :enabled? true})
  (Thread/sleep 100))

(defn- wait-for-score-event [ctx tick-id]
  (let [deadline (+ (System/currentTimeMillis) 15000)]
    (loop []
      (let [evts (into [] (es/read (:event-store ctx)
                                   {:types #{:judge/score-emitted}
                                    :tenant-id (:tenant-id ctx)}))
            matching (first (filter #(= tick-id (:tick-id %)) evts))]
        (cond
          matching matching
          (>= (System/currentTimeMillis) deadline) nil
          :else (do (Thread/sleep 50) (recur)))))))

(defn- run-judge-capturing-inputs!
  "Drive one default LLM judge through the live processor path with the
   given `judge-config` (carrying :type and, optionally, :criteria) and an
   optional :node-instruction. Returns the `inputs` map (the typed VALUES)
   handed to the stubbed `llm/predict`, or nil if the judge never called it."
  [ctx {:keys [judge-config fake-llm-outputs host-writes node-instruction]}]
  (set-learning-judges-enabled! ctx)
  (let [judge-type (:type judge-config)
        sheet-id (-> (h/run-and-apply!
                       ctx {:command/name :sheet/create-sheet
                            :command/id (random-uuid)
                            :command/timestamp (time/now)
                            :name (str "rr33-task-" (name judge-type) "-" (random-uuid))})
                     :command-result/events first :sheet-id)
        _ (h/run-and-apply!
            ctx {:command/name :sheet/declare-judge
                 :command/id (random-uuid)
                 :command/timestamp (time/now)
                 :sheet-id sheet-id
                 :judge-name "the-judge"
                 :judge-config judge-config})
        node-id (-> (h/run-and-apply!
                      ctx {:command/name :sheet/create-node
                           :command/id (random-uuid)
                           :command/timestamp (time/now)
                           :sheet-id sheet-id
                           :type :leaf})
                    :command-result/events first :node-id)
        _ (when node-instruction
            (h/run-and-apply!
              ctx {:command/name :sheet/set-node-instruction
                   :command/id (random-uuid)
                   :command/timestamp (time/now)
                   :sheet-id sheet-id
                   :node-id node-id
                   :instruction node-instruction}))
        _ (h/run-and-apply!
            ctx {:command/name :sheet/set-node-judges
                 :command/id (random-uuid)
                 :command/timestamp (time/now)
                 :sheet-id sheet-id
                 :node-id node-id
                 :judges ["the-judge"]})
        tick-id (random-uuid)
        captured-inputs (atom nil)
        stub-predict (fn [_provider module inputs _options]
                      (reset! captured-inputs (assoc inputs ::module module))
                      {:outputs fake-llm-outputs :usage {:total-tokens 1}})]
    (Thread/sleep 150)
    (with-redefs [llm/predict stub-predict]
      (h/run-and-apply!
        ctx {:command/name :sheet/complete-node-execution
             :command/id (random-uuid)
             :command/timestamp (time/now)
             :sheet-id sheet-id
             :tick-id tick-id
             :node-id node-id
             :node-type :leaf
             :status :success
             :writes host-writes})
      (wait-for-score-event ctx tick-id))
    @captured-inputs))

(def ^:private grounding-fake-outputs
  {:band 4
   :reasoning "Adversarial review: claims trace to the source."
   :grounded-claims ["cited"]
   :ungrounded-claims []
   :feedback "Well grounded."})

(def ^:private instruction-following-fake-outputs
  {:band 4
   :reasoning "Adversarial compliance audit: directives satisfied."
   :requirements-met ["followed the format"]
   :requirements-missed []
   :feedback "Compliant."})


(deftest rr33-grounding-task-uses-criteria-when-no-instruction
  (testing "grounding judge, node has NO instruction, judge declares :criteria -> :host-instruction equals the criteria verbatim"
    (h/with-async-test-context [ctx]
      (let [criteria "Every routing claim must cite the ticket"
            inputs (run-judge-capturing-inputs!
                     ctx {:judge-config {:type :grounding :criteria criteria}
                          :fake-llm-outputs grounding-fake-outputs
                          :host-writes {:answer "The ticket says billing."}})]
        (is (some? inputs) "the judge workflow must call the provider (llm/predict seam)")
        (is (= criteria (:host-instruction inputs))
            (str "with no instruction and a declared :criteria, :host-instruction must equal the criteria. Got: "
                 (pr-str (:host-instruction inputs))))))))

(deftest rr33-tier1-task-uses-criteria-when-no-instruction
  (testing "instruction-following judge, node has NO instruction, judge declares :criteria -> :host-instruction equals the criteria verbatim"
    (h/with-async-test-context [ctx]
      (let [criteria "Must follow triage protocol accurately"
            inputs (run-judge-capturing-inputs!
                     ctx {:judge-config {:type :instruction-following :criteria criteria}
                          :fake-llm-outputs instruction-following-fake-outputs
                          :host-writes {:answer "Part 1... Part 2..."}})]
        (is (some? inputs) "the judge workflow must call the provider (llm/predict seam)")
        (is (= criteria (:host-instruction inputs))
            (str "with no instruction and a declared :criteria, :host-instruction must equal the criteria. Got: "
                 (pr-str (:host-instruction inputs))))))))


(deftest rr33-grounding-task-names-declared-writes-when-no-instruction-no-criteria
  (testing "grounding judge, node has NO instruction and the judge declares NO criteria -> :host-instruction names the declared write keys and is not blank"
    (h/with-async-test-context [ctx]
      (let [inputs (run-judge-capturing-inputs!
                     ctx {:judge-config {:type :grounding}
                          :fake-llm-outputs grounding-fake-outputs
                          :host-writes {:answer "The ticket says billing." :category "billing"}})
            task (:host-instruction inputs)]
        (is (some? inputs) "the judge workflow must call the provider (llm/predict seam)")
        (is (not (str/blank? task)) "the task must never be blank")
        (is (str/includes? task "answer") (str "task must name write key :answer. Got: " (pr-str task)))
        (is (str/includes? task "category") (str "task must name write key :category. Got: " (pr-str task)))
        (is (not (str/includes? task "No instruction provided"))
            "the sentinel must not fire when write keys are known")))))

(deftest rr33-tier1-task-names-declared-writes-when-no-instruction-no-criteria
  (testing "instruction-following judge, node has NO instruction and the judge declares NO criteria -> :host-instruction names the declared write keys and is not blank"
    (h/with-async-test-context [ctx]
      (let [inputs (run-judge-capturing-inputs!
                     ctx {:judge-config {:type :instruction-following}
                          :fake-llm-outputs instruction-following-fake-outputs
                          :host-writes {:summary "done" :status "ok"}})
            task (:host-instruction inputs)]
        (is (some? inputs) "the judge workflow must call the provider (llm/predict seam)")
        (is (not (str/blank? task)) "the task must never be blank")
        (is (str/includes? task "summary") (str "task must name write key :summary. Got: " (pr-str task)))
        (is (str/includes? task "status") (str "task must name write key :status. Got: " (pr-str task)))
        (is (not (str/includes? task "No instruction provided"))
            "the sentinel must not fire when write keys are known")))))


(deftest rr33-grounding-task-is-exact-instruction-when-present
  (testing "grounding judge, node HAS an instruction -> :host-instruction equals that instruction exactly, even with :criteria also declared"
    (h/with-async-test-context [ctx]
      (let [instruction "Summarize the ticket in one sentence."
            inputs (run-judge-capturing-inputs!
                     ctx {:judge-config {:type :grounding :criteria "irrelevant criteria"}
                          :fake-llm-outputs grounding-fake-outputs
                          :host-writes {:answer "The ticket says billing."}
                          :node-instruction instruction})]
        (is (some? inputs) "the judge workflow must call the provider (llm/predict seam)")
        (is (= instruction (:host-instruction inputs))
            (str "with an instruction present, :host-instruction must be exactly that instruction. Got: "
                 (pr-str (:host-instruction inputs))))))))

(deftest rr33-tier1-task-is-exact-instruction-when-present
  (testing "instruction-following judge, node HAS an instruction -> :host-instruction equals that instruction exactly, even with :criteria also declared"
    (h/with-async-test-context [ctx]
      (let [instruction "Summarize the ticket in one sentence."
            inputs (run-judge-capturing-inputs!
                     ctx {:judge-config {:type :instruction-following :criteria "irrelevant criteria"}
                          :fake-llm-outputs instruction-following-fake-outputs
                          :host-writes {:answer "Part 1... Part 2..."}
                          :node-instruction instruction})]
        (is (some? inputs) "the judge workflow must call the provider (llm/predict seam)")
        (is (= instruction (:host-instruction inputs))
            (str "with an instruction present, :host-instruction must be exactly that instruction. Got: "
                 (pr-str (:host-instruction inputs))))))))

(defn- host-outputs-input-description [inputs]
  (->> (:inputs (::module inputs))
       (filter #(= :host-outputs (:name %)))
       first
       :description))

(deftest rr33-grounding-judge-workflow-describes-outputs-as-declared-fields
  (testing "the grounding judge workflow's :host-outputs input describes the assessed outputs as declared output fields, one value per field (not free-form producer output)"
    (h/with-async-test-context [ctx]
      (let [inputs (run-judge-capturing-inputs!
                     ctx {:judge-config {:type :grounding}
                          :fake-llm-outputs grounding-fake-outputs
                          :host-writes {:answer "The ticket says billing."}})
            desc (host-outputs-input-description inputs)]
        (is (some? inputs) "the judge workflow must call the provider")
        (is (some? desc) "the judge workflow must declare a :host-outputs input")
        (is (str/includes? (str desc) "declared output fields, one value per field")
            (str "description must name the declared-output-fields framing. Got: " (pr-str desc)))
        (is (str/includes? (str desc) "Judge the values, not the object shape")
            (str "description must tell the judge to grade values, not object shape. Got: " (pr-str desc)))))))

(deftest rr33-instruction-following-judge-workflow-describes-outputs-as-declared-fields
  (testing "the instruction-following judge workflow's :host-outputs input describes the assessed outputs as declared output fields, one value per field (not free-form producer output)"
    (h/with-async-test-context [ctx]
      (let [inputs (run-judge-capturing-inputs!
                     ctx {:judge-config {:type :instruction-following}
                          :fake-llm-outputs instruction-following-fake-outputs
                          :host-writes {:answer "Part 1... Part 2..."}})
            desc (host-outputs-input-description inputs)]
        (is (some? inputs) "the judge workflow must call the provider")
        (is (some? desc) "the judge workflow must declare a :host-outputs input")
        (is (str/includes? (str desc) "declared output fields, one value per field")
            (str "description must name the declared-output-fields framing. Got: " (pr-str desc)))
        (is (str/includes? (str desc) "Judge the values, not the object shape")
            (str "description must tell the judge to grade values, not object shape. Got: " (pr-str desc)))))))

(deftest rr33-task-is-the-sentinel-when-nothing-is-known
  (testing "no instruction, no criteria, and no declared writes -> :host-instruction is the 'No instruction provided' sentinel"
    (h/with-async-test-context [ctx]
      (let [inputs (run-judge-capturing-inputs!
                     ctx {:judge-config {:type :grounding}
                          :fake-llm-outputs grounding-fake-outputs
                          :host-writes {}})]
        (is (some? inputs) "the judge workflow must call the provider (llm/predict seam)")
        (is (= "No instruction provided" (:host-instruction inputs))
            (str "with nothing known about the task, the sentinel must be sent. Got: "
                 (pr-str (:host-instruction inputs))))))))
