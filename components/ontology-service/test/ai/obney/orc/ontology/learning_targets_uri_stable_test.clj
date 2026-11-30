(ns ai.obney.orc.ontology.learning-targets-uri-stable-test
  "ORC finds a description target by computing its URI from its granularity and identifier, so
   every target class of the learning ontology is URI-stable: no writer can rename a target out of
   ORC's addressing, while ORC's own merge and delete decisions still work. Derived from
   LearningOntology and the library's UriStableClasses."
  (:require [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.test-helpers :as h]
            [ai.obney.ontology.interface :as ontology-lib]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [clojure.test :refer [deftest is]]))

(defn- record-tree-class! [ctx target-id]
  (let [result (cp/process-command
                (assoc ctx :command {:command/name :living-description/record-tree-class-description
                                     :command/id (random-uuid) :command/timestamp (time/now)
                                     :target-id target-id
                                     :body {:capabilities ["reconciles payments"] :strengths [] :weaknesses []
                                            :representative-uses ["a use"] :avoid-when ["an unrelated task"]
                                            :summary "Reconciles payments." :version 1 :consolidated-from-event-count 0}}))]
    (when (:cognitect.anomalies/category result) (throw (ex-info "description rejected" {:result result})))))

(deftest every-learning-target-class-is-uri-stable
  (h/with-test-context [ctx]
    (let [{:keys [ontology-id]} (ontology/learning-ontology! ctx)
          classes (:classes (ontology-lib/get-ontology ctx ontology-id))]
      (doseq [granularity [:node-type :node-instance :tree-fingerprint :tree-class :behavioral-subtree]]
        (let [class (ontology/learning-target-class granularity)]
          (is (true? (get-in classes [class :uri-stable?])) (str class " is URI-stable")))))))

(deftest a-learning-target-cannot-be-renamed-out-of-orcs-addressing
  (h/with-test-context [ctx]
    (let [target-id (random-uuid)
          _ (record-tree-class! ctx target-id)
          {:keys [ontology-id]} (ontology/learning-ontology! ctx)
          uri (ontology/learning-target-uri :tree-class target-id)
          concept (ontology-lib/get-concept-by-uri ctx ontology-id uri)
          refused (ontology-lib/rename-concept! ctx ontology-id (:concept-id concept) {:new-uri "learning-target:tree-class:elsewhere"})]
      (is (some? concept) "the target exists")
      (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category refused)) "the rename is refused")
      (is (re-find #"URI-stable" (pr-str refused)) "naming the rule")
      (is (= ["Reconciles payments."] [(get-in (ontology/get-description ctx :tree-class target-id) [:summary])])
          "the target is still found where ORC looks for it"))))
