(ns ai.obney.orc.orc-service.published-delegate-snapshot-test
  "Propagated regression for immutable published-workflow fidelity.

   A published version must retain the complete delegate configuration that
   makes the node executable. Generated tests are contract: do not weaken them
   merely to make the implementation pass.

   Allium obligations:
   - entity-fields.WorkflowVersion
   - rule-success.PublishWorkflow
   - rule-success.StartWorkflowExecution
   - rule-success.DelegateToWorkflow"
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn copy-input [{:keys [inputs]}]
  {:output (str (:input inputs) "-child")})

(deftest published-delegate-preserves-configuration-and-executes
  (testing "the immutable version definition and execution retain every delegate field"
    (h/with-async-test-context [ctx]
      (let [child (orc/workflow "published-delegate-snapshot/child"
                    (orc/blackboard {:input :string :output :string})
                    (orc/code "copy"
                      :fn "ai.obney.orc.orc-service.published-delegate-snapshot-test/copy-input"
                      :reads [:input]
                      :writes [:output]))
            child-id (orc/build-workflow! ctx child)
            parent (orc/workflow "published-delegate-snapshot/parent"
                     (orc/blackboard {:input :string :output :string})
                     (orc/delegate "child"
                       :target-sheet-id child-id
                       :reads [:input]
                       :writes [:output]
                       :timeout-ms 12345
                       :inherit-ontology? false))
            parent-id (orc/build-workflow! ctx parent)
            publish-result
            (h/run-and-apply!
             ctx
             (h/make-publish-version-command
              parent-id :description "Published delegate fidelity"))
            version (orc/get-version ctx parent-id 1)
            ;; Allium calls this conceptual field `definition`; ORC's stable
            ;; public version vocabulary names it `:snapshot`.
            snapshot-node (get-in version [:snapshot :nodes])]
        (is (nil? (:cognitect.anomalies/category publish-result))
            (str "publishing succeeds: " publish-result))
        (is (= {:target-sheet-id child-id
                :reads [:input]
                :writes [:output]
                :timeout-ms 12345
                :inherit-ontology? false}
               (select-keys snapshot-node
                            [:target-sheet-id :reads :writes :timeout-ms
                             :inherit-ontology?]))
            "the immutable definition retains the executable delegate configuration")
        (let [result (orc/execute ctx parent-id {:input "work"}
                                  :use-version 1 :timeout-ms 15000)]
          (is (= :success (:status result)) (str "published execution succeeds: " result))
          (is (= 1 (:executed-version result)) "the requested immutable version executed")
          (is (= "work-child" (get-in result [:outputs :output])))
          (is (uuid? (:trace-id result))))))))
