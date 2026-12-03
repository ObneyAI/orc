(ns lint-llm-boundary-test
  (:require [babashka.fs :as fs]
            [babashka.process :as process]
            [clojure.string :as str]
            [clojure.test :refer [deftest is run-tests]]))

(load-file "scripts/lint_llm_boundary.bb")
(require '[lint-llm-boundary :as lint])

(defn- write-source! [root brick relative text]
  (let [file (fs/path root brick "src" relative)]
    (fs/create-dirs (fs/parent file))
    (spit (str file) text)))

(def ^:private requiring
  "(ns example.core\n  (:require [ai.obney.orc.llm.interface :as llm]))\n(defn f [] (llm/predict nil nil nil))\n")

(def ^:private comment-only
  "(ns example.core)\n;; ai.obney.orc.llm.interface is the engine backend\n(defn f [] 1)\n")

(def ^:private docstring-only
  "(ns example.core)\n(defn f \"Mentions ai.obney.orc.llm.interface in prose.\" [] 1)\n")

(defn- workspace [root]
  (doseq [brick lint/allowlist]
    (fs/create-dirs (fs/path root "components" brick "src")))
  (write-source! root "components/llm" "ai/obney/orc/llm/core.clj" requiring)
  (write-source! root "components/orc-service" "ai/obney/orc/orc_service/interface.clj" requiring)
  (write-source! root "components/gepa-service" "ai/obney/orc/gepa/core.clj" comment-only)
  (write-source! root "components/evaluation-service" "ai/obney/orc/evaluation/core.clj" comment-only)
  (write-source! root "components/ontology-service" "ai/obney/orc/ontology/core.clj" comment-only)
  (write-source! root "bases/orc-dev" "ai/obney/orc/dev/core.clj" docstring-only))

(defn- with-workspace [f]
  (let [root (fs/create-temp-dir {:prefix "llm-boundary-lint-"})]
    (try (workspace root) (f root) (finally (fs/delete-tree root)))))

(deftest no-component-is-allowlisted
  (is (= #{} lint/allowlist)))

(deftest the-gepa-service-may-not-require-the-backend
  (with-workspace
    (fn [root]
      (write-source! root "components/gepa-service" "ai/obney/orc/gepa/core.clj" requiring)
      (is (= ["components/gepa-service/src/ai/obney/orc/gepa/core.clj"]
             (mapv :file (lint/violations (str root))))))))

(deftest the-evaluation-service-may-not-require-the-backend
  (with-workspace
    (fn [root]
      (write-source! root "components/evaluation-service" "ai/obney/orc/evaluation/core.clj" requiring)
      (is (= ["components/evaluation-service/src/ai/obney/orc/evaluation/core.clj"]
             (mapv :file (lint/violations (str root))))))))

(deftest llm-and-orc-service-may-require-the-backend
  (with-workspace
    (fn [root]
      (is (empty? (lint/violations (str root))))
      (is (= 0 (lint/-main (str root)))))))

(deftest a-comment-or-docstring-mention-passes
  (with-workspace
    (fn [root]
      (is (empty? (lint/violations (str root)))))))

(deftest a-require-in_another_component_fails
  (with-workspace
    (fn [root]
      (write-source! root "components/ontology-service" "ai/obney/orc/ontology/core.clj" requiring)
      (is (= ["components/ontology-service/src/ai/obney/orc/ontology/core.clj"]
             (mapv :file (lint/violations (str root)))))
      (let [{:keys [exit out]} (process/shell {:out :string :err :string :continue true}
                                              "bb" "scripts/lint_llm_boundary.bb" (str root))]
        (is (= 1 exit))
        (is (str/includes? out "components/ontology-service/src/ai/obney/orc/ontology/core.clj"))))))

(deftest a-require-of-the-core-namespace-fails
  (with-workspace
    (fn [root]
      (write-source! root "bases/orc-dev" "ai/obney/orc/dev/core.clj"
                     "(ns example.core\n  (:require [ai.obney.orc.llm.core :as core]))\n")
      (is (= ["bases/orc-dev/src/ai/obney/orc/dev/core.clj"]
             (mapv :file (lint/violations (str root))))))))

(deftest a-stale-allowlist-entry-fails
  (with-workspace
    (fn [root]
      (with-redefs [lint/allowlist #{"ghost-service"}]
        (is (= ["ghost-service"] (lint/stale-allowlist-entries (str root))))
        (let [out (with-out-str (is (= 1 (lint/-main (str root)))))]
          (is (str/includes? out "ghost-service")))))))

(deftest the-real-workspace-passes
  (is (empty? (lint/violations ".")))
  (is (empty? (lint/stale-allowlist-entries ".")))
  (is (= 0 (lint/-main "."))))

(deftest invalid-input-fails-closed
  (is (= 1 (lint/-main "." "extra"))))

(let [{:keys [fail error]} (run-tests 'lint-llm-boundary-test)]
  (System/exit (if (zero? (+ fail error)) 0 1)))
