#!/usr/bin/env bb

(ns lint-package-disjointness
  "Keep add-on components free of links to ORC bricks.

   tools.deps checks every Git coordinate out under its own library name, so a
   brick reached from two coordinates resolves to two directories and the
   application's `clojure -Stree` fails with `No known ancestor relationship
   between local versions`. An application lists the engine package plus any
   add-on component coordinates, so an add-on component (one that
   `projects/orc` links in `:deps` and `projects/orc-service` does not) must
   declare no `:local/root` entry in `:deps` (the engine it needs at run time
   comes from the engine package; test-alias entries are fine).
   Usage: bb scripts/lint_package_disjointness.bb [workspace-root]"
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.set :as set]
            [clojure.string :as str]))

(defn- read-deps [dir]
  (let [file (fs/path dir "deps.edn")]
    (when (fs/exists? file) (edn/read-string (slurp (str file))))))

(defn- local-roots [dir]
  (->> (:deps (read-deps dir))
       vals
       (keep :local/root)
       (map #(fs/normalize (fs/absolutize (fs/path dir %))))
       vec))

(defn- brick-name [dir]
  (let [parent (some-> (fs/parent dir) fs/file-name str)]
    (when (contains? #{"components" "bases"} parent)
      (str parent "/" (fs/file-name dir)))))

(defn- component-names
  "Names of the `components/*` bricks that `dir`'s deps.edn `:deps` link by `:local/root`."
  [dir]
  (into #{} (keep #(some-> (brick-name %) (str/replace-first "components/" ""))) (local-roots dir)))

(defn add-on-components
  "Components an application adds next to the engine package: those the
   aggregate `projects/orc` links in `:deps` that `projects/orc-service` does
   not. None may link another ORC brick in `:deps`."
  [root]
  (when-not (fs/directory? (fs/path root "projects"))
    (throw (ex-info "Workspace has no projects directory" {:path (str (fs/path root "projects"))})))
  (set/difference (component-names (fs/path root "projects" "orc"))
                  (component-names (fs/path root "projects" "orc-service"))))

(defn link-violations
  "Vector of {:component :links} for add-on components with `:local/root` in `:deps`."
  [root]
  (vec (for [component (sort (add-on-components root))
             :let [dir (fs/path root "components" component)]
             :when (fs/directory? dir)
             :let [links (sort (keep brick-name (local-roots dir)))]
             :when (seq links)]
         {:component component :links links})))

(defn -main [& args]
  (try
    (when (> (count args) 1)
      (throw (ex-info "Usage: bb scripts/lint_package_disjointness.bb [workspace-root]" {})))
    (let [root (or (first args) ".")
          links (link-violations root)
          total (count links)]
      (if (pos? total)
        (do
          (doseq [{:keys [component links]} links]
            (println (format "components/%s: error: :deps links %s" component (str/join ", " links))))
          (println "An application that lists the engine package and add-ons as Git dependencies fails with")
          (println "`No known ancestor relationship between local versions`.")
          (println "REQUIRED: remove the link from :deps (test-alias :extra-deps are fine; register capabilities by calling `register-capabilities!`).")
          (println (format "FAIL: %d add-on component link violation(s)." total))
          1)
        (do (println "OK: add-on components share no ORC brick links.") 0)))
    (catch Exception error
      (println "FAIL:" (ex-message error) (ex-data error))
      1)))

(when (= *file* (System/getProperty "babashka.file"))
  (System/exit (apply -main *command-line-args*)))
