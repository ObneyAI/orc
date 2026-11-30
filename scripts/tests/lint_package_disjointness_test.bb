(ns lint-package-disjointness-test
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is run-tests]]))

(load-file "scripts/lint_package_disjointness.bb")
(require '[lint-package-disjointness :as lint])

(defn- write-deps! [root dir deps]
  (fs/create-dirs (fs/path root dir))
  (spit (str (fs/path root dir "deps.edn")) (pr-str {:deps deps})))

(def ^:private add-on "orc-addon")

(defn- workspace
  "A workspace whose add-on package `orc-addon` depends on `addon-service`, which
   depends on whatever `addon-deps` names; `orc-service` depends on integrations."
  [root addon-deps]
  (write-deps! root "components/integrations" {})
  (write-deps! root "components/addon-service" addon-deps)
  (write-deps! root "components/orc-service" {'orc/integrations {:local/root "../integrations"}})
  (write-deps! root "projects/orc-addon" {'orc/addon-service {:local/root "../../components/addon-service"}})
  (write-deps! root "projects/orc" {'orc/addon-service {:local/root "../../components/addon-service"}
                                    'orc/ontology-service {:local/root "../../components/ontology-service"}
                                    'orc/orc-service {:local/root "../../components/orc-service"}})
  (write-deps! root "projects/orc-service" {'orc/orc-service {:local/root "../../components/orc-service"}}))

(defn- with-workspace
  "Run f on a fixture workspace whose `orc-addon` project is declared an add-on package."
  [addon-deps f]
  (let [root (fs/create-temp-dir {:prefix "aa-package-lint-"})]
    (try (with-redefs [lint/add-on-packages #{add-on}]
           (workspace root addon-deps) (f root))
         (finally (fs/delete-tree root)))))

(defn- main-output
  "The exit code and printed output of the lint's -main on root, run in this process."
  [root]
  (let [exit (atom nil)
        out (with-out-str (reset! exit (lint/-main root)))]
    {:exit @exit :out out}))

(deftest add-on-components-are-derived-from-the-project-deps
  (with-workspace {}
    (fn [root]
      (is (= #{"addon-service" "ontology-service"}
             (lint/add-on-components (str root))))))
  (is (= #{"evaluation-service" "file-store-local" "file-store-s3"
           "gepa-service" "mcp-sheet-builder" "ontology-service"}
         (lint/add-on-components "."))
      "the real workspace derives exactly today's six add-on components"))

(deftest no-package-of-the-real-workspace-is-an-add-on
  (is (= #{} lint/add-on-packages)
      "orc-colbert was the last add-on package; ColBERT is now a companion of the ontology library"))

(deftest disjoint-add-on-passes
  (with-workspace {}
    (fn [root]
      (is (empty? (lint/overlap-violations (str root))))
      (is (= 0 (lint/-main (str root)))))))

(deftest add-on-depending-on-a-shared-brick-fails
  (with-workspace {'orc/integrations {:local/root "../integrations"}}
    (fn [root]
      (is (= [{:add-on add-on :package "orc-service" :shared ["components/integrations"]}]
             (lint/overlap-violations (str root))))
      (let [{:keys [exit out]} (main-output (str root))]
        (is (= 1 exit))
        (is (str/includes? out "projects/orc-addon: error: shares components/integrations with projects/orc-service"))
        (is (str/includes? out "No known ancestor relationship"))))))

(deftest aliases-are-not-part-of-a-package
  (with-workspace {}
    (fn [root]
      (spit (str (fs/path root "components/addon-service/deps.edn"))
            (pr-str {:deps {} :aliases {:test {:extra-deps {'orc/integrations {:local/root "../integrations"}}}}}))
      (is (empty? (lint/overlap-violations (str root)))))))

(deftest add-on-component-with-an-engine-link-in-deps-fails
  (with-workspace {}
    (fn [root]
      (write-deps! root "components/ontology-service" {'orc/orc-service {:local/root "../orc-service"}})
      (is (= [{:component "ontology-service" :links ["components/orc-service"]}]
             (lint/link-violations (str root))))
      (let [{:keys [exit out]} (main-output (str root))]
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
