(ns ai.obney.orc.gepa.published-version-walk-test
  "GEPA reads a workflow's model components from the workflow's recorded root,
   so entries in the node list that are not nodes (left by running a published
   version, or cached before the projection ignored them) neither hide the
   workflow's steps nor change its identity. A run whose target steps fail
   reports the target's failure alone."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.core.read-models :as rm]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(defn split [{:keys [inputs]}] {:items [(:question inputs)]})

(defn- reply [request]
  (let [text (request-text request)]
    (if (str/includes? text "write a new instruction")
      {:reasoning "Because." :new-instruction "Answer the question. TIMES-3"}
      (let [n (some-> (re-find #"(?:question|item): (\d+)" text) second parse-long)]
        (when-not n
          (throw (ex-info "the scripted target found no question" {})))
        {:answer (str (* 3 n)) :beta (str n) :gamma (str n) :delta (str n) :epsilon (str n)}))))

(defn- row [n] {"question" (str n) "answer" (str (* 3 n))})

(defn- metric [input output]
  (let [actual (or (:answer output) (get output "answer"))]
    {:score (if (= (get input "answer") (str actual)) 1.0 0.0) :feedback "multiply"}))

(defn- nested-workflow []
  (sheet/workflow (str "gepa-published-walk-" (random-uuid))
    (sheet/blackboard {:question :string :answer :string
                       :beta :string :gamma :string :delta :string :epsilon :string
                       :items [:vector :string] :item :string
                       :results [:vector [:map [:epsilon :string]]]})
    (sheet/sequence "root"
      (sheet/llm "alpha" :instruction "Answer the question." :reads [:question] :writes [:answer])
      (sheet/parallel "par"
        (sheet/llm "beta" :instruction "Beta step." :reads [:question] :writes [:beta])
        (sheet/llm "gamma" :instruction "Gamma step." :reads [:question] :writes [:gamma]))
      (sheet/fallback "fb"
        (sheet/llm "delta" :instruction "Delta step." :reads [:question] :writes [:delta]))
      (sheet/code "split" :fn "ai.obney.orc.gepa.published-version-walk-test/split"
                  :reads [:question] :writes [:items])
      (sheet/map-each "each" :from :items :as :item :into :results
        (sheet/llm "epsilon" :instruction "Epsilon step." :reads [:item] :writes [:epsilon])))))

(deftest optimize-finds-every-nested-model-step-after-a-version-run
  (let [provider (keyword (str "gepa-walk-" (random-uuid)))]
    (sheet/register-provider! provider {:provider :scripted :reply-fn reply})
    (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
      (let [sheet-id (sheet/build-workflow! ctx (nested-workflow))
            _ (h/run-and-apply! ctx (h/make-publish-version-command sheet-id))
            version-run (sheet/execute ctx sheet-id {:question "2"} :use-version 1)
            _ (h/settle-until! #(some? (:trace-id version-run)))
            _ (Thread/sleep 500)
            result (gepa/optimize! ctx {:sheet-id sheet-id
                                        :trainset [(row 1)] :valset [(row 1)]
                                        :metric-fn metric
                                        :config {:max-metric-calls 1}
                                        :inherit-from-previous false
                                        :block? true :timeout-ms 60000})
            created (filterv #(and (= :gepa/candidate-created (:event/type %))
                                   (= (:optimization-id result) (:optimization-id %)))
                             (h/read-all-events ctx))]
        (is (= :success (:status version-run)) (pr-str version-run))
        (is (nil? (:cognitect.anomalies/category result)) (pr-str result))
        (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
        (is (= #{"alpha" "beta" "gamma" "delta" "epsilon"}
               (set (keys (:instructions (first created)))))
            (pr-str (map :instructions created)))))))

(def ^:private root-id (random-uuid))

(defn- node [id name type & [extra]]
  (merge {:id id :name name :type type :children-ids [] :parent-id nil} extra))

(deftest components-are-walked-from-the-recorded-root-in-declaration-order
  (let [a (random-uuid) b (random-uuid) c (random-uuid) d (random-uuid)
        nodes [{:status :success :last-error nil}
               {:status :success :last-error nil}
               (node c "gamma" :leaf {:executor :ai :instruction "G" :parent-id d})
               (node d "par" :parallel {:children-ids [b c] :parent-id root-id})
               (node b "beta" :leaf {:executor :ai :instruction "B" :parent-id d})
               (node a "alpha" :leaf {:executor :ai :instruction "A" :parent-id root-id})
               (node root-id "root" :sequence {:children-ids [a d]})]]
    (is (= [{:name "alpha" :instruction "A"}
            {:name "beta" :instruction "B"}
            {:name "gamma" :instruction "G"}]
           (logic/model-components nodes root-id)))
    (testing "an unknown or missing root gives no components"
      (is (= [] (logic/model-components nodes (random-uuid))))
      (is (= [] (logic/model-components nodes nil))))
    (testing "the workflow's identity ignores entries that are not nodes"
      (is (= (logic/workflow-fingerprint (remove :type nodes) root-id [])
             (logic/workflow-fingerprint nodes root-id []))))))

(defn silent-failure [_] (throw (Exception.)))

(defn fails-on-two [{:keys [inputs]}]
  (when (= "2" (:question inputs)) (throw (Exception.)))
  {:answer (str (* 3 (parse-long (:question inputs))))})

(defn- optimize-failing! [ctx workflow {:keys [trainset valset]}]
  (let [sheet-id (sheet/build-workflow! ctx workflow)
        result (gepa/optimize! ctx {:sheet-id sheet-id
                                    :trainset trainset :valset valset
                                    :metric-fn metric
                                    :config {:max-metric-calls 8 :parallel 2
                                             :reflection-minibatch-size 1 :seed 0}
                                    :inherit-from-previous false
                                    :block? true :timeout-ms 60000})]
    {:result result
     :reason (str (:error-message (rm/get-tree-state ctx (:optimization-id result))))}))

(defn- no-schema-text [reason]
  (is (not (str/includes? reason "schema validation")) reason)
  (is (not (str/includes? reason "should be a string")) reason))

(deftest a-failing-target-reports-the-target-failure-alone
  (testing "no provider is configured"
    (h/with-async-test-context [ctx]
      (let [{:keys [result reason]}
            (optimize-failing! ctx
              (sheet/workflow (str "gepa-no-provider-" (random-uuid))
                (sheet/blackboard {:question :string :answer :string})
                (sheet/llm "answer" :instruction "Answer." :reads [:question] :writes [:answer]))
              {:trainset (mapv row [1 2]) :valset (mapv row [1 2])})]
        (is (= :failed (:status result)) (pr-str (dissoc result :best-candidate)))
        (is (str/includes? reason "LLM provider is not configured") reason)
        (no-schema-text reason))))
  (testing "a step fails without a message, in the seed evaluation"
    (h/with-async-test-context [ctx]
      (let [{:keys [result reason]}
            (optimize-failing! ctx
              (sheet/workflow (str "gepa-silent-" (random-uuid))
                (sheet/blackboard {:question :string :answer :string})
                (sheet/sequence "root"
                  (sheet/code "boom" :fn "ai.obney.orc.gepa.published-version-walk-test/silent-failure"
                              :reads [:question] :writes [])
                  (sheet/llm "alpha" :instruction "Alpha." :reads [:question] :writes [:answer])))
              {:trainset (mapv row [1 2]) :valset (mapv row [1 2])})]
        (is (= :failed (:status result)) (pr-str (dissoc result :best-candidate)))
        (is (str/includes? reason "Seed evaluation on the validation set failed") reason)
        (no-schema-text reason)))))

(deftest a-failing-round-evaluation-reports-the-target-failure-alone
  (let [provider (keyword (str "gepa-round-" (random-uuid)))]
    (sheet/register-provider! provider {:provider :scripted
                                        :reply-fn (fn [request]
                                                    (if (str/includes? (request-text request)
                                                                       "write a new instruction")
                                                      {:reasoning "Because." :new-instruction "Alpha two."}
                                                      {:x "1"}))})
    (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
      (let [{:keys [result reason]}
            (optimize-failing! ctx
              (sheet/workflow (str "gepa-round-silent-" (random-uuid))
                (sheet/blackboard {:question :string :answer :string :x :string})
                (sheet/sequence "root"
                  (sheet/llm "alpha" :instruction "Alpha." :reads [:question] :writes [:x])
                  (sheet/code "maybe" :fn "ai.obney.orc.gepa.published-version-walk-test/fails-on-two"
                              :reads [:question] :writes [:answer])))
              {:trainset [(row 2)] :valset (mapv row [1 3])})]
        (is (= :failed (:status result)) (pr-str (dissoc result :best-candidate)))
        (is (str/includes? reason "Parent evaluation on the training minibatch failed") reason)
        (no-schema-text reason)))))
