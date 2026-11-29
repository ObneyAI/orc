(ns lint-package-disjointness-test
  (:require [babashka.fs :as fs]
            [babashka.process :as process]
            [clojure.string :as str]
            [clojure.test :refer [deftest is run-tests]]))

(load-file "scripts/lint_package_disjointness.bb")
(require '[lint-package-disjointness :as lint])

(defn- write-deps! [root dir deps]
  (fs/create-dirs (fs/path root dir))
  (spit (str (fs/path root dir "deps.edn")) (pr-str {:deps deps})))

(defn- workspace
  "A workspace whose add-on `orc-colbert` depends on `colbert-service`, which
   depends on whatever `colbert-deps` names; `orc-service` depends on integrations."
  [root colbert-deps]
  (write-deps! root "components/integrations" {})
  (write-deps! root "components/colbert-service" colbert-deps)
  (write-deps! root "components/orc-service" {'orc/integrations {:local/root "../integrations"}})
  (write-deps! root "projects/orc-colbert" {'orc/colbert-service {:local/root "../../components/colbert-service"}})
  (write-deps! root "projects/orc" {'orc/colbert-service {:local/root "../../components/colbert-service"}
                                    'orc/ontology-service {:local/root "../../components/ontology-service"}
                                    'orc/orc-service {:local/root "../../components/orc-service"}})
  (write-deps! root "projects/orc-service" {'orc/orc-service {:local/root "../../components/orc-service"}}))

(defn- with-workspace [colbert-deps f]
  (let [root (fs/create-temp-dir {:prefix "aa-package-lint-"})]
    (try (workspace root colbert-deps) (f root) (finally (fs/delete-tree root)))))

(deftest add-on-components-are-derived-from-the-project-deps
  (with-workspace {}
    (fn [root]
      (is (= #{"colbert-service" "ontology-service"}
             (lint/add-on-components (str root))))))
  (is (= #{"colbert-service" "evaluation-service" "file-store-local" "file-store-s3"
           "gepa-service" "mcp-sheet-builder" "ontology-service"}
         (lint/add-on-components "."))
      "the real workspace derives exactly today's seven add-on components"))

(deftest disjoint-add-on-passes
  (with-workspace {}
    (fn [root]
      (is (empty? (lint/overlap-violations (str root))))
      (is (= 0 (lint/-main (str root)))))))

(deftest add-on-depending-on-a-shared-brick-fails
  (with-workspace {'orc/integrations {:local/root "../integrations"}}
    (fn [root]
      (is (= [{:add-on "orc-colbert" :package "orc-service" :shared ["components/integrations"]}]
             (lint/overlap-violations (str root))))
      (let [{:keys [exit out]} (process/shell {:out :string :err :string :continue true}
                                              "bb" "scripts/lint_package_disjointness.bb" (str root))]
        (is (= 1 exit))
        (is (str/includes? out "projects/orc-colbert: error: shares components/integrations with projects/orc-service"))
        (is (str/includes? out "No known ancestor relationship"))))))

(deftest aliases-are-not-part-of-a-package
  (with-workspace {}
    (fn [root]
      (spit (str (fs/path root "components/colbert-service/deps.edn"))
            (pr-str {:deps {} :aliases {:test {:extra-deps {'orc/integrations {:local/root "../integrations"}}}}}))
      (is (empty? (lint/overlap-violations (str root)))))))

(deftest add-on-component-with-an-engine-link-in-deps-fails
  (with-workspace {}
    (fn [root]
      (write-deps! root "components/ontology-service" {'orc/orc-service {:local/root "../orc-service"}})
      (is (= [{:component "ontology-service" :links ["components/orc-service"]}]
             (lint/link-violations (str root))))
      (let [{:keys [exit out]} (process/shell {:out :string :err :string :continue true}
                                              "bb" "scripts/lint_package_disjointness.bb" (str root))]
        (is (= 1 exit))
        (is (str/includes? out "components/ontology-service: error: :deps links components/orc-service"))))))

(deftest add-on-component-with-links-only-in-test-alias_passes
  (with-workspace {}
    (fn [root]
      (fs/create-dirs (fs/path root "components/ontology-service"))
      (spit (str (fs/path root "components/ontology-service/deps.edn"))
            (pr-str {:deps {} :aliases {:test {:extra-deps {'orc/orc-service {:local/root "../orc-service"}}}}}))
      (is (empty? (lint/link-violations (str root))))
      (is (= 0 (lint/-main (str root)))))))

(deftest invalid-input-fails-closed
  (let [root (fs/create-temp-dir {:prefix "aa-package-lint-"})]
    (try
      (is (thrown? Exception (lint/overlap-violations (str root))))
      (is (= 1 (lint/-main (str root))))
      (is (= 1 (lint/-main (str root) (str root))))
      (finally (fs/delete-tree root)))))

(let [{:keys [fail error]} (run-tests 'lint-package-disjointness-test)]
  (System/exit (if (zero? (+ fail error)) 0 1)))
