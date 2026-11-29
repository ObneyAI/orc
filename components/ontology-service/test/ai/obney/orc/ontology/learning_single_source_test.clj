(ns ai.obney.orc.ontology.learning-single-source-test
  "ORC reads current descriptions and claims from one source, the learning ontology. Only the
   read model's own namespace may read them from the description read model; history and the
   claim-set version are read from ORC's decision events by design."
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is]]))

(def ^:private read-model-reader
  #"read-models/get-(?:description|claims|retired-claims|enforcing-claims)(?![\w-])")

(defn- source-files []
  (->> (file-seq (io/file "components"))
       (filter #(and (.isFile %) (.endsWith (.getName %) ".clj")
                     (re-find #"/src/" (.getPath %))))))

(deftest descriptions-and-claims-are-read-from-the-learning-ontology-only
  (let [files (source-files)
        offenders (for [f files
                        :when (not (.endsWith (.getPath f) "core/read_models.clj"))
                        [line-number line] (map-indexed vector (line-seq (io/reader f)))
                        :when (re-find read-model-reader line)]
                    (str (.getPath f) ":" (inc line-number)))]
    (is (< 50 (count files)) "the scan sees the workspace's sources")
    (is (empty? offenders) (str "read the learning readers instead: " (vec offenders)))))
