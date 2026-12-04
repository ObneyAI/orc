#!/usr/bin/env bb

(ns lint-legacy-ontology-names-test
  (:require [babashka.fs :as fs]
            [clojure.test :refer [deftest is]]))

(load-file "scripts/lint_legacy_ontology_names.bb")
(alias 'lint 'lint-legacy-ontology-names)

(def legacy (lint/legacy-names (slurp lint/alias-table-file)))

(deftest the-legacy-names-come-from-the-alias-table
  (is (= 49 (count legacy)))
  (is (contains? legacy :ontology/claim-deltas-recorded))
  (is (not (contains? legacy :ontology/embedding-model-configured))
      "lib-owned names are not mapped")
  (is (not (contains? legacy :ontology/anti-recency-rejection))
      "legacy-only events keep their names"))

(deftest a-mapped-legacy-literal-is-reported-with-file-and-line
  (let [findings (lint/lint-source "components/x/src/a.clj"
                                   "(ns a)\n(def s #{:ontology/task-classified})" legacy)]
    (is (= [{:file "components/x/src/a.clj" :row 2}]
           (mapv #(select-keys % [:file :row]) findings)))))

(deftest new-unmapped-and-longer-names-are-not-reported
  (is (empty? (lint/lint-source "a.clj"
                                (str ":classification/task-classified :ontology/embedding-model-configured "
                                     ":ontology/anti-recency-rejection :ontology/claim-guard-extra")
                                legacy))
      "a name that merely starts with a mapped legacy name is not that name"))

(deftest the-alias-table-namespace-is-the-only-exemption
  (is (= #{lint/alias-table-file} lint/exempt-files)))

(deftest development-code-is-checked-and-recorded-results-are-not
  (let [files (lint/source-files lint/default-roots)]
    (is (some #(re-find #"^development/src/rs6_specialisation_sweep\.clj$" %) files)
        "development scripts read the store, so they are checked")
    (is (some #(re-find #"^development/bench/runner\.clj$" %) files) "the bench code is checked")
    (is (not-any? #(re-find #"^development/bench/ood-stress-results/" %) files)
        "recorded results keep the names they were recorded with")))

(deftest the-source-tree-is-clean
  (is (empty? (mapcat #(lint/lint-source % (slurp %) legacy) (lint/source-files lint/default-roots)))))

(let [{:keys [fail error]} (clojure.test/run-tests 'lint-legacy-ontology-names-test)]
  (System/exit (if (zero? (+ fail error)) 0 1)))
