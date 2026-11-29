(ns ai.obney.orc.orc-service.tool-contract-legacy-untyped-test
  "A stored tool contract that still carries `:untyped` (written by an older
   ORC; authoring now rejects it) fails BEFORE the tool runs, on either side,
   with a message naming the tool and the side."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.protocol :as store-protocol]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def tool-calls (atom 0))

(defn- tool-caller [& _]
  (swap! tool-calls inc)
  {:hits ["revenue-q3"]})

(defn legacy-code-leaf
  "Consumer code: reports the message the contract seam raised."
  [{:keys [call-tool-fn]}]
  (try
    {:out (pr-str (call-tool-fn "send-invoice" {"query" "q3"}))}
    (catch clojure.lang.ExceptionInfo e
      {:out (str (:orc.tool/outcome (ex-data e)) " | " (ex-message e))})))

(def ^:private valid-contract
  {"send-invoice" {:arguments [:map {:closed true} [:query :string]]
                   :result [:map [:hits [:vector :string]]]}})

(defn- legacy-workflow!
  "Build with a valid contract, then rewrite the stored contract the way an
   older ORC left it. The legacy event goes straight to the store protocol,
   bypassing the schema-validating `es/append`, because the current authoring
   path and event schema refuse `:untyped` and therefore cannot produce this
   stored state."
  [ctx workflow-name legacy-contract]
  (let [sheet-id (sheet/build-workflow!
                  ctx (sheet/workflow workflow-name
                        (sheet/blackboard {:out :string})
                        (sheet/code "invoice-leaf"
                          :fn "ai.obney.orc.orc-service.tool-contract-legacy-untyped-test/legacy-code-leaf"
                          :reads [] :writes [:out]
                          :tool-contracts valid-contract)))
        node (some #(when (= "invoice-leaf" (:name %)) %) (sheet/get-nodes-for-sheet ctx sheet-id))]
    (let [appended (store-protocol/append
                    (:event-store ctx)
                    {:tenant-id (:tenant-id ctx)
                     :events [(es/->event
                               {:type :sheet/node-executor-set
                                :tags #{[:sheet sheet-id] [:node (:id node)]}
                                :body {:sheet-id sheet-id :node-id (:id node)
                                       :executor :code
                                       :fn (:fn node)
                                       :tool-contracts legacy-contract}})]})]
      (assert (not (:cognitect.anomalies/category appended)) (pr-str appended)))
    sheet-id))

(deftest legacy-untyped-result-side-fails-before-the-tool-runs
  (h/with-async-test-context [ctx {:context {:call-tool-fn tool-caller}}]
    (reset! tool-calls 0)
    (let [legacy {"send-invoice" {:arguments [:map {:closed true} [:query :string]]
                                  :result :untyped}}
          sheet-id (legacy-workflow! ctx "legacy-untyped-result" legacy)
          stored (some #(when (= "invoice-leaf" (:name %)) %) (sheet/get-nodes-for-sheet ctx sheet-id))
          result (sheet/execute ctx sheet-id {} :timeout-ms 10000 :force-draft true)
          out (get-in result [:outputs :out])]
      (testing "the fixture really stored the legacy contract"
        (is (= :untyped (get-in stored [:tool-contracts "send-invoice" :result]))))
      (testing "the tool is never called"
        (is (zero? @tool-calls)))
      (testing "the message names the tool and the side"
        (is (str/includes? out "send-invoice") out)
        (is (str/includes? out "result contract") out)
        (is (str/includes? out ":untyped") out)))))

(deftest legacy-untyped-arguments-side-names-the-arguments-side
  (h/with-async-test-context [ctx {:context {:call-tool-fn tool-caller}}]
    (reset! tool-calls 0)
    (let [legacy {"send-invoice" {:arguments :untyped
                                  :result [:map [:hits [:vector :string]]]}}
          sheet-id (legacy-workflow! ctx "legacy-untyped-arguments" legacy)
          result (sheet/execute ctx sheet-id {} :timeout-ms 10000 :force-draft true)
          out (get-in result [:outputs :out])]
      (is (zero? @tool-calls))
      (is (str/includes? out "send-invoice") out)
      (is (str/includes? out "arguments contract") out))))
