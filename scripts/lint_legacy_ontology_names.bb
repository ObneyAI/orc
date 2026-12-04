#!/usr/bin/env bb

(ns lint-legacy-ontology-names
  "Reject literal legacy `:ontology/*` learning names in component, base and development sources (recorded results under
   development/bench/ood-stress-results/ are data and are not checked).

   ORC's learning names moved from the shared `:ontology/*` namespace to the
   names of the mechanisms that own them (D10). History recorded under the
   legacy names stays readable, but only through the alias table
   (`ai.obney.orc.orc-service.core.names`): every event-type set, compare-and-set
   query, read-model event set, dispatch and schema registration is derived
   from it. A mapped legacy name written as a literal anywhere else would read
   only one generation of history, so it is rejected here.

   The legacy names are read from the alias table itself, so this script and
   the code cannot drift apart. Only the alias-table namespace is exempt.
   Usage: bb scripts/lint_legacy_ontology_names.bb [directory-or-file ...]"
  (:require [babashka.fs :as fs]
            [clojure.string :as str]))

(def default-roots ["components" "bases" "development"])

(def alias-table-file
  "components/orc-service/src/ai/obney/orc/orc_service/core/names.clj")

(def exempt-files #{alias-table-file})

(def recorded-results-dir
  "Recorded experiment results are data, kept under the names of their time."
  "development/bench/ood-stress-results/")

(defn- source-dir? [path]
  (let [path (str path)]
    (and (or (boolean (re-find #"(^|/)(components|bases)/[^/]+/src/" path))
             (boolean (re-find #"(^|/)development/(src|bench)/" path)))
         (not (str/includes? path recorded-results-dir)))))

(defn legacy-names
  "Every mapped legacy name (the keys of the four alias kinds), read from the
   alias table source."
  [table-source]
  (let [forms (binding [*read-eval* false]
                (read-string (str "[" table-source "\n]")))
        table (some (fn [form]
                      (when (and (seq? form) (= 'def (first form))
                                 (= 'name-aliases (second form)))
                        (last form)))
                    forms)]
    (when-not (map? table)
      (throw (ex-info "Cannot find the name-aliases table" {:file alias-table-file})))
    (into (sorted-set) (mapcat keys) (vals table))))

(defn lint-source
  "Findings for `source` read from `file`, given the set of legacy names."
  [file source legacy]
  (let [pattern (re-pattern (str "(" (str/join "|" (map #(java.util.regex.Pattern/quote (str %))
                                                        (sort-by (comp - count str) legacy)))
                                 ")(?![a-z0-9-])"))]
    (vec
     (for [[idx line] (map-indexed vector (str/split-lines source))
           :let [[_ hit] (re-find pattern line)]
           :when hit]
       {:file file :row (inc idx)
        :message (format "legacy name %s written as a literal; use the alias table (names/types, names/canonical) or the new name" hit)}))))

(defn source-files [roots]
  (->> roots
       (mapcat (fn [root]
                 (when-not (fs/exists? root)
                   (throw (ex-info "Lint input does not exist" {:path root})))
                 (if (fs/directory? root)
                   (fs/glob root "**.{clj,cljc,cljs,bb,edn}")
                   [(fs/path root)])))
       (map str)
       (filter source-dir?)
       (remove exempt-files)
       distinct sort))

(defn -main [& args]
  (try
    (let [legacy (legacy-names (slurp alias-table-file))
          files (source-files (if (seq args) args default-roots))
          findings (mapcat #(lint-source % (slurp %) legacy) files)]
      (doseq [{:keys [file row message]} findings]
        (println (format "%s:%s: error: %s" file row message)))
      (if (seq findings)
        (do (println (format "FAIL: %d legacy ontology name literal(s)." (count findings))) 1)
        (do (println (format "OK: no mapped legacy :ontology/* name literals (%d legacy names, %d source files checked)."
                             (count legacy) (count files))) 0)))
    (catch Exception error
      (println "FAIL:" (ex-message error) (ex-data error)) 1)))

(when (= *file* (System/getProperty "babashka.file"))
  (System/exit (apply -main *command-line-args*)))
