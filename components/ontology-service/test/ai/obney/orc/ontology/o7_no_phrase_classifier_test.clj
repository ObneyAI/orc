(ns ai.obney.orc.ontology.o7-no-phrase-classifier-test
  "O7 — the phrase-list failure classifier is removed: the ontology interface
   no longer exposes `classify-evaluation` or `classify-trace-evaluations`."
  (:require [ai.obney.orc.ontology.interface]
            [clojure.test :refer [deftest testing is]]))

(deftest phrase-list-classifier-not-exposed-test
  (testing "the ontology interface does not resolve the removed classifier vars"
    (is (nil? (ns-resolve 'ai.obney.orc.ontology.interface 'classify-evaluation)))
    (is (nil? (ns-resolve 'ai.obney.orc.ontology.interface 'classify-trace-evaluations)))
    (is (nil? (ns-resolve 'ai.obney.orc.ontology.interface 'estimate-severity)))
    (is (nil? (ns-resolve 'ai.obney.orc.ontology.interface 'extract-triggers)))))
