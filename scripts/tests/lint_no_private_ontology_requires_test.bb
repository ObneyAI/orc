#!/usr/bin/env bb

(ns lint-no-private-ontology-requires-test
  "ORC reaches the ontology library only through its public namespaces (S0): never a
   namespace under ai.obney.ontology.core, by require, by qualified symbol or by keyword."
  (:require [clojure.test :refer [deftest is run-tests]]))

(load-file "scripts/lint_no_private_ontology_requires.bb")
(alias 'lint 'lint-no-private-ontology-requires)

(deftest every-way-of-reaching-a-private-library-namespace-is-banned
  (doseq [source ["(ns example (:require [ai.obney.ontology.core.graph :as graph]))"
                  "(ns example (:require [ai.obney.ontology.core.entity-resolver]))"
                  "(ns example (:require [ai.obney.ontology.core :as core]))"
                  "(ns example (:require (ai.obney.ontology.core [graph :as g])))"
                  "(require '[ai.obney.ontology.core.graph :as g])"
                  "(ns example) (ai.obney.ontology.core.graph/merge-batches [])"
                  "(ns example) (def k :ai.obney.ontology.core.api-schemas/contribution-request)"]]
    (is (= 1 (count (lint/lint-source "components/example/src/example.clj" source))) source)))

(deftest the-public-library-and-orcs-own-namespaces-are-allowed
  (doseq [source ["(ns example (:require [ai.obney.ontology.interface :as lib]
                                         [ai.obney.ontology.grain :as grain]
                                         [ai.obney.ontology.index-store :as index-store]
                                         [ai.obney.ontology.late-interaction :as li]
                                         [ai.obney.ontology.colbert :as colbert]))"
                  "(ns example (:require [ai.obney.orc.ontology.core.logic :as logic]))"
                  "(ns example) (defn f \"Reads like ai.obney.ontology.core.graph, in prose.\" [] 1)"]]
    (is (empty? (lint/lint-source "components/example/src/example.clj" source)) source)))

(deftest test-and-development-code-have-no-exemption
  (doseq [file ["components/ontology-service/test/example_test.clj" "development/bench/probe.clj"
                "bases/orc-dev/src/example.clj"]]
    (is (= 1 (count (lint/lint-source file "(ns example (:require [ai.obney.ontology.core.graph :as g]))"))) file)))

(deftest the-workspace-reaches-no-private-library-namespace
  (is (= 0 (lint/-main))))

(let [{:keys [fail error]} (run-tests 'lint-no-private-ontology-requires-test)]
  (System/exit (if (zero? (+ fail error)) 0 1)))
