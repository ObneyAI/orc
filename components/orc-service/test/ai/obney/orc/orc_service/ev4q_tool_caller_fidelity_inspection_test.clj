(ns ai.obney.orc.orc-service.ev4q-tool-caller-fidelity-inspection-test
  "Independent EV-4Q gated tool-caller configuration contract."
  (:require [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]))

(defn gated-builder [_blackboard _context]
  (fn [_tool-name _args] {:answer "gated"}))

(defn invoke-gated-tool [{:keys [call-tool-fn]}]
  {:answer (:answer (call-tool-fn "probe" {}))})

(deftest command-authored-tool-caller-survives-portable-and-immutable-boundaries
  (testing "a serializable builder FQN behaves identically in draft, import, and exact v1"
    (h/with-async-test-context [source-ctx]
      (let [builder-fqn (str `gated-builder)
            leaf-fqn (str `invoke-gated-tool)
            workflow (orc/workflow "ev4q/tool-caller-fidelity"
                       (orc/blackboard {:answer :string})
                       (orc/code "invoke" :fn leaf-fqn :writes [:answer]))
            sheet-id (orc/build-workflow! source-ctx workflow)
            node-id (:id (orc/get-root-node source-ctx sheet-id))
            configured
            (h/run-and-apply!
             source-ctx
             {:command/name :sheet/set-node-executor
              :command/id (random-uuid)
              :command/timestamp (time/now)
              :sheet-id sheet-id
              :node-id node-id
              :executor :code
              :fn leaf-fqn
              :tool-caller-fn builder-fqn})
            draft (orc/get-root-node source-ctx sheet-id)
            draft-result (orc/execute source-ctx sheet-id {}
                                      :force-draft true :timeout-ms 15000)
            exported (orc/export-sheet source-ctx sheet-id)
            published
            (h/run-and-apply!
             source-ctx
             (h/make-publish-version-command
              sheet-id :description "EV-4Q tool caller"))
            immutable (get-in (orc/get-version source-ctx sheet-id 1)
                              [:snapshot :nodes])
            v1-result (orc/execute source-ctx sheet-id {}
                                   :use-version 1 :timeout-ms 15000)]
        (is (nil? (:cognitect.anomalies/category configured)) (str configured))
        (is (= builder-fqn (:tool-caller-fn draft)))
        (is (= "gated" (get-in draft-result [:outputs :answer])))
        (is (= builder-fqn (get-in exported [:nodes :tool-caller-fn])))
        (is (nil? (:cognitect.anomalies/category published)) (str published))
        (is (= builder-fqn (:tool-caller-fn immutable)))
        (is (= :success (:status v1-result)) (str v1-result))
        (is (= "gated" (get-in v1-result [:outputs :answer])))
        (h/with-async-test-context [target-ctx]
          (let [target-id (orc/import-sheet target-ctx exported)
                imported (orc/get-root-node target-ctx target-id)
                imported-result (orc/execute target-ctx target-id {}
                                             :force-draft true :timeout-ms 15000)]
            (is (= builder-fqn (:tool-caller-fn imported)))
            (is (= "gated" (get-in imported-result [:outputs :answer])))))))))
