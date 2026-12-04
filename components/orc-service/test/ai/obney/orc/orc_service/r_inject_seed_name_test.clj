(ns ai.obney.orc.orc-service.r-inject-seed-name-test
  "R-Inject shows a structural candidate under the name a decision gave its target, which is
   the name its authored summary gave it when the target was converted to claims. A target
   with no name is shown under the name its text gives, as before. Derived from
   EveryTargetIsClaimBacked."
  (:require [clojure.test :refer [deftest is]]
            [clojure.string :as str]
            [ai.obney.orc.orc-service.core.todo-processors :as tp]
            [ai.obney.orc.ontology.interface :as ontology]))

(defn- instruction-for [content named]
  (let [target (random-uuid)
        payload {:structural {:assigned-tree-id target :confidence 0.92 :was-fresh-mint? false
                              :reasoning "fits"
                              :top-candidates [{:content content
                                                :document-id (str ":tree-class:" target)
                                                :document-metadata {:granularity :tree-class :target-id target}
                                                :fitness-score 0.92 :reasoning "fits" :rerank-source :reranker}]
                              :rerank-fallback? false}
                 :behavioral {:behaviors [] :rerank-fallback? false}}
        node {:id (random-uuid) :type :repl-researcher :name "n" :instruction "Do it."
              :orc.runtime/classification {:tree-id target :r05-classifier payload}}]
    (with-redefs [ontology/get-description (fn [& _] nil)
                  ontology/learning-target-name (fn [_ctx granularity id]
                                                  (is (= [:tree-class target] [granularity id]))
                                                  named)]
      (:instruction (tp/apply-r05-classifier-context node {})))))

(deftest a-named-target-is-shown-under-its-name
  (is (str/includes? (instruction-for "Capabilities: reads sheets; writes rows." "Document-analysis")
                     "Top match — Document-analysis")))

(deftest a-target-with-no-name-is-shown-under-the-name-its-text-gives
  (is (str/includes? (instruction-for "Risk-analysis trees identify the risks in a contract." nil)
                     "Top match — Risk-analysis")))
