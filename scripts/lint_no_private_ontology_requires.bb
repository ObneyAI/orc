#!/usr/bin/env bb

(ns lint-no-private-ontology-requires
  "Ban reaching the ontology library's private namespaces (ai.obney.ontology.core and below)
   by require, qualified symbol or keyword. Strings and comments are ignored.
   Usage: bb scripts/lint_no_private_ontology_requires.bb [directory-or-file ...]"
  (:require [babashka.fs :as fs]
            [rewrite-clj.zip :as z]))

(def default-roots ["components" "bases" "projects" "development"])

(def private-reference #"^:{0,2}ai\.obney\.ontology\.core(\.[^/\s]*)?(/.*)?$")

(defn- nodes [loc]
  (take-while (complement z/end?) (iterate z/next loc)))

(defn lint-source [file source]
  (try
    (binding [*read-eval* false]
      (let [root (z/of-string source {:track-position? true})]
        (vec
         (for [loc (nodes root)
               :when (and (= :token (z/tag loc))
                          (re-matches private-reference (z/string loc)))
               :let [[row col] (z/position loc)]]
           {:file file :row row :col col
            :message (str "private ontology library namespace " (z/string loc)
                          " is banned; use the public ai.obney.ontology.* interface")}))))
    (catch Exception error
      [{:file file :row 1 :col 1 :message (str "Cannot lint source: " (ex-message error))}])))

(defn source-files [roots]
  (->> roots
       (mapcat (fn [root]
                 (when-not (fs/exists? root)
                   (throw (ex-info "Lint input does not exist" {:path root})))
                 (if (fs/directory? root)
                   (fs/glob root "**.{clj,cljc,cljs,bb}")
                   [(fs/path root)])))
       (map str)
       (remove #(re-find #"(^|/)(target|node_modules|\.git)/" %))
       distinct sort))

(defn -main [& args]
  (try
    (let [files (source-files (if (seq args) args default-roots))
          findings (mapcat #(lint-source % (slurp %)) files)]
      (doseq [{:keys [file row col message]} findings]
        (println (format "%s:%s:%s: error: %s" file row col message)))
      (if (seq findings)
        (do (println (format "FAIL: %d private ontology library reference(s)." (count findings))) 1)
        (do (println (format "OK: no private ontology library references (%d source files checked)."
                             (count files))) 0)))
    (catch Exception error
      (println "FAIL:" (ex-message error) (ex-data error)) 1)))

(when (= *file* (System/getProperty "babashka.file"))
  (System/exit (apply -main *command-line-args*)))
