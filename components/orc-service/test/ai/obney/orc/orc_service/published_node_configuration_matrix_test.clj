(ns ai.obney.orc.orc-service.published-node-configuration-matrix-test
  (:require [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.event-store-v3.interface :as es]
            [clojure.test :refer [deftest is testing]]))

(defn parallel-success [_]
  {:answer "parallel-success"})

(defn parallel-failure [_]
  (throw (ex-info "expected parallel branch failure" {})))

(defn map-item [{:keys [inputs]}]
  (let [item (:item inputs)]
    (if (= "BOOM" item)
      (throw (ex-info "expected map item failure" {:item item}))
      {:item item})))

(defn first-step [{:keys [inputs]}]
  {:middle (str (:input inputs) "-first")})

(defn second-step [{:keys [inputs]}]
  {:answer (str (:middle inputs) "-second")})

(deftest published-llm-leaf-retains-options-and-retry
  (testing "an immutable LLM leaf retains every authored execution field"
    (h/with-async-test-context [ctx]
      (let [expected {:executor :ai
                      :model "test/leaf"
                      :instruction "Answer from the supplied input."
                      :reads [:question]
                      :writes [:answer]
                      :options {:temperature 0 :validate? false}
                      :retry {:max-attempts 2 :backoff-ms [0]}}
            workflow (orc/workflow "published-node-configuration/leaf"
                       (orc/blackboard {:question :string :answer :string})
                       (orc/llm "answer"
                         :model (:model expected)
                         :instruction (:instruction expected)
                         :reads (:reads expected)
                         :writes (:writes expected)
                         :options (:options expected)
                         :retry (:retry expected)))
            sheet-id (orc/build-workflow! ctx workflow)
            publish-result (h/run-and-apply!
                            ctx
                            (h/make-publish-version-command
                             sheet-id :description "EV-4Q leaf configuration"))
            snapshot-node (get-in (orc/get-version ctx sheet-id 1)
                                  [:snapshot :nodes])
            exported-node (get-in (orc/export-sheet ctx sheet-id) [:nodes])]
        (is (nil? (:cognitect.anomalies/category publish-result))
            (str publish-result))
        (is (= expected (select-keys snapshot-node (keys expected))))
        (is (= expected (select-keys exported-node (keys expected))))
        (with-redefs [llm/predict
                      (fn [_provider _module _inputs options]
                        (is (= false (:validate? options)))
                        (is (= 0 (:temperature options)))
                        {:outputs {:answer "published-leaf"}})]
          (let [result (orc/execute ctx sheet-id {:question "question"}
                                    :use-version 1 :timeout-ms 15000)]
            (is (= :success (:status result)) (str result))
            (is (= 1 (:executed-version result)))
            (is (= "published-leaf" (get-in result [:outputs :answer])))))))))

(deftest published-condition-retains-check-and-failure-disposition
  (testing "the ergonomic condition option becomes the durable check contract"
    (h/with-async-test-context [ctx]
      (let [workflow (orc/workflow "published-node-configuration/condition"
                       (orc/blackboard {:allowed :boolean})
                       (orc/condition "allowed?"
                         :check {:key :allowed :op :equals :value true}
                         :on-fail :failure))
            sheet-id (orc/build-workflow! ctx workflow)
            publish-result (h/run-and-apply!
                            ctx
                            (h/make-publish-version-command
                             sheet-id :description "EV-4Q condition configuration"))
            snapshot-node (get-in (orc/get-version ctx sheet-id 1)
                                  [:snapshot :nodes])
            result (orc/execute ctx sheet-id {:allowed false}
                                :use-version 1 :timeout-ms 15000)]
        (is (nil? (:cognitect.anomalies/category publish-result))
            (str publish-result))
        (is (= {:key :allowed :op :equals :value true :on-fail :failure}
               (:check snapshot-node)))
        (is (= :failure (:status result)) (str result))
        (is (= 1 (:executed-version result)))
        (is (uuid? (:trace-id result)))))))

(deftest published-parallel-retains-success-and-failure-policies
  (testing "exact-version execution uses the authored non-default policies"
    (h/with-async-test-context [ctx]
      (let [workflow
            (orc/workflow "published-node-configuration/parallel"
              (orc/blackboard {:answer :string :failed-answer :string})
              (orc/parallel "branches"
                {:success-policy :any :failure-policy :all}
                (orc/code "success"
                  :fn "ai.obney.orc.orc-service.published-node-configuration-matrix-test/parallel-success"
                  :writes [:answer])
                (orc/code "failure"
                  :fn "ai.obney.orc.orc-service.published-node-configuration-matrix-test/parallel-failure"
                  :writes [:failed-answer])))
            sheet-id (orc/build-workflow! ctx workflow)
            publish-result (h/run-and-apply!
                            ctx
                            (h/make-publish-version-command
                             sheet-id :description "EV-4Q parallel configuration"))
            snapshot-node (get-in (orc/get-version ctx sheet-id 1)
                                  [:snapshot :nodes])
            result (orc/execute ctx sheet-id {} :use-version 1 :timeout-ms 15000)]
        (is (nil? (:cognitect.anomalies/category publish-result))
            (str publish-result))
        (is (= {:success-policy :any :failure-policy :all}
               (select-keys snapshot-node [:success-policy :failure-policy])))
        (is (= :success (:status result)) (str result))
        (is (= 1 (:executed-version result)))
        (is (= "parallel-success" (get-in result [:outputs :answer])))))))

(deftest published-map-each-retains-configuration-and-failure-attribution
  (testing "published map-each keeps its iteration contract and durable failure index"
    (h/with-async-test-context [ctx]
      (let [workflow
            (orc/workflow "published-node-configuration/map-each"
              (orc/blackboard {:items [:vector :string]
                               :item :string
                               :results [:vector :string]})
              (orc/map-each "items"
                :from :items
                :as :item
                :into :results
                :parallel 2
                :preserve-failures? false
                (orc/code "item"
                  :fn "ai.obney.orc.orc-service.published-node-configuration-matrix-test/map-item"
                  :reads [:item]
                  :writes [:item])))
            sheet-id (orc/build-workflow! ctx workflow)
            publish-result (h/run-and-apply!
                            ctx
                            (h/make-publish-version-command
                             sheet-id :description "EV-4Q map-each configuration"))
            snapshot-node (get-in (orc/get-version ctx sheet-id 1)
                                  [:snapshot :nodes])
            result (orc/execute ctx sheet-id {:items ["a" "BOOM" "c"]}
                                :use-version 1 :timeout-ms 15000)
            events (into [] (es/read (:event-store ctx)
                                     {:tenant-id (:tenant-id ctx)
                                      :tags #{[:tick (:trace-id result)]}}))
            completion (first (filter :partial-summary events))]
        (is (nil? (:cognitect.anomalies/category publish-result))
            (str publish-result))
        (is (= {:source-key :items
                :item-key :item
                :output-key :results
                :max-concurrency 2
                :preserve-failures? false}
               (select-keys snapshot-node
                            [:source-key :item-key :output-key :max-concurrency
                             :preserve-failures?])))
        (is (= :partial (:status result)) (str result))
        (is (= 1 (:executed-version result)))
        (is (= ["a" "c"] (get-in result [:outputs :results])))
        (is (= [1] (get-in completion [:partial-summary :failure-indices])))
        (is (string? (get-in completion [:partial-summary :failure-reasons 1])))))))

(deftest published-composite-retains-child-identity-and-order
  (testing "immutable child IDs and order retain sequence behavior"
    (h/with-async-test-context [ctx]
      (let [workflow
            (orc/workflow "published-node-configuration/composite"
              (orc/blackboard {:input :string :middle :string :answer :string})
              (orc/sequence "pipeline"
                (orc/code "first"
                  :fn "ai.obney.orc.orc-service.published-node-configuration-matrix-test/first-step"
                  :reads [:input]
                  :writes [:middle])
                (orc/code "second"
                  :fn "ai.obney.orc.orc-service.published-node-configuration-matrix-test/second-step"
                  :reads [:middle]
                  :writes [:answer])))
            sheet-id (orc/build-workflow! ctx workflow)
            draft-ids (into {} (map (juxt :name :id)
                                    (orc/get-nodes-for-sheet ctx sheet-id)))
            publish-result (h/run-and-apply!
                            ctx
                            (h/make-publish-version-command
                             sheet-id :description "EV-4Q composite structure"))
            snapshot-node (get-in (orc/get-version ctx sheet-id 1)
                                  [:snapshot :nodes])
            children (:children snapshot-node)
            result (orc/execute ctx sheet-id {:input "start"}
                                :use-version 1 :timeout-ms 15000)]
        (is (nil? (:cognitect.anomalies/category publish-result))
            (str publish-result))
        (is (= ["first" "second"] (mapv :name children)))
        (is (= [(draft-ids "first") (draft-ids "second")]
               (mapv :id children)))
        (is (= :success (:status result)) (str result))
        (is (= 1 (:executed-version result)))
        (is (= "start-first-second" (get-in result [:outputs :answer])))))))

(deftest researcher-configuration-is-equivalent-across-public-representations
  (testing "draft, export, and immutable definition expose one researcher inventory"
    (h/with-async-test-context [ctx]
      (let [fields [:instruction :reads :writes :model :mcp-tools :browser-tools
                    :max-iterations :rlm :context :timeout-ms :options]
            expected {:instruction "Research without widening scope."
                      :reads []
                      :writes []
                      :model "test/equivalence"
                      :mcp-tools []
                      :browser-tools []
                      :max-iterations 0
                      :rlm {:recursive? false :auto-classify? false}
                      :context {:tree-id "equivalence" :top-k 0}
                      :timeout-ms 0
                      :options {:temperature 0 :validate? false}}
            workflow
            (orc/workflow "published-node-configuration/equivalence"
              (orc/blackboard {})
              (orc/repl-researcher "researcher"
                :instruction (:instruction expected)
                :reads (:reads expected)
                :writes (:writes expected)
                :model (:model expected)
                :mcp-tools (:mcp-tools expected)
                :browser-tools (:browser-tools expected)
                :max-iterations (:max-iterations expected)
                :rlm (:rlm expected)
                :context (:context expected)
                :timeout-ms (:timeout-ms expected)
                :options (:options expected)))
            sheet-id (orc/build-workflow! ctx workflow)
            draft (orc/get-root-node ctx sheet-id)
            exported (get-in (orc/export-sheet ctx sheet-id) [:nodes])
            _ (h/run-and-apply!
               ctx
               (h/make-publish-version-command
                sheet-id :description "EV-4Q mapping equivalence"))
            immutable (get-in (orc/get-version ctx sheet-id 1) [:snapshot :nodes])]
        (is (= expected (select-keys draft fields)))
        (is (= expected (select-keys exported fields)))
        (is (= expected (select-keys immutable fields)))))))
