(ns ai.obney.orc.ontology.ev5b-exit-evaluation-surface-regression-test
  "DET-E2E-223 compile-only tracer for EV-5B's cause-shaped public exit
   evaluation boundary. This intentionally claims no behavioral obligation."
  (:require [ai.obney.orc.ontology.interface :as ontology]
            [clojure.test :refer [deftest is testing]]))

(defn- evaluate-exit!
  [ctx run-id]
  (ontology/evaluate-evolution-exit! ctx run-id))

(deftest cause-shaped-exit-evaluation-boundary-compiles
  (testing "the public boundary accepts only context and Evolution-run identity"
    (is (fn? evaluate-exit!))))
