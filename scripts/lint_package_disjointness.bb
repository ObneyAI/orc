#!/usr/bin/env bb

(ns lint-package-disjointness
  "Keep add-on packages free of ORC bricks shared with any other package.

   tools.deps checks every Git coordinate out under its own library name, so a
   brick reached from two packages resolves to two directories and the
   application's `clojure -Stree` fails with `No known ancestor relationship
   between local versions`. An add-on package (none today: `orc-colbert`, the
   last one, was retired when ColBERT became a companion of the ontology
   library) must therefore have a transitive closure of ORC bricks, taken from the `:deps` of
   its project and component deps.edn files (aliases are not part of a package),
   that is disjoint from the closure of every other package except the
   aggregate ones.
   The same reasoning applies to add-on COMPONENTS: an application lists the
   engine package plus any add-on component coordinates, so an add-on component
   must declare no `:local/root` entry in `:deps` (the engine it needs at run
   time comes from the engine package; test-alias entries are fine).
   Usage: bb scripts/lint_package_disjointness.bb [workspace-root]"
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.set :as set]
            [clojure.string :as str]))

(def add-on-packages
  "Packages that must stay disjoint from every non-aggregate package. None today:
   `orc-colbert`, the last one, was retired when ColBERT became a companion of the
   ontology library. The overlap check stays for the next add-on."
  #{})

(def aggregate-packages
  "Packages that deliberately contain every brick; users pick one of these
   instead of combining packages."
  #{"orc"})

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
  (set/difference (component-names (fs/path root "projects" "orc"))
                  (component-names (fs/path root "projects" "orc-service"))))

(defn closure
  "Names of the ORC bricks reachable from `dir` through `:local/root` `:deps`."
  [dir]
  (loop [pending (local-roots dir) seen #{} bricks #{}]
    (if-let [next-dir (first pending)]
      (if (contains? seen next-dir)
        (recur (rest pending) seen bricks)
        (recur (into (rest pending) (local-roots next-dir))
               (conj seen next-dir)
               (cond-> bricks (brick-name next-dir) (conj (brick-name next-dir)))))
      bricks)))

(defn package-closures [root]
  (let [projects (fs/path root "projects")]
    (when-not (fs/directory? projects)
      (throw (ex-info "Workspace has no projects directory" {:path (str projects)})))
    (into (sorted-map)
          (for [dir (fs/list-dir projects)
                :when (fs/directory? dir)]
            [(str (fs/file-name dir)) (closure dir)]))))

(defn overlap-violations
  "Vector of {:add-on :package :shared} for add-ons sharing bricks with another package."
  [root]
  (let [closures (package-closures root)]
    (vec (for [add-on (sort add-on-packages)
               :when (contains? closures add-on)
               [package bricks] closures
               :when (and (not= package add-on)
                          (not (contains? aggregate-packages package)))
               :let [shared (set/intersection (get closures add-on) bricks)]
               :when (seq shared)]
           {:add-on add-on :package package :shared (sort shared)}))))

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
          overlaps (overlap-violations root)
          links (link-violations root)
          total (+ (count overlaps) (count links))]
      (if (pos? total)
        (do
          (doseq [{:keys [add-on package shared]} overlaps]
            (println (format "projects/%s: error: shares %s with projects/%s"
                             add-on (str/join ", " shared) package)))
          (doseq [{:keys [component links]} links]
            (println (format "components/%s: error: :deps links %s" component (str/join ", " links))))
          (println "An application that lists the engine package and add-ons as Git dependencies fails with")
          (println "`No known ancestor relationship between local versions`.")
          (println "REQUIRED: remove the link from :deps (test-alias :extra-deps are fine; declare an `integration-capabilities` map the integrations brick registers).")
          (println (format "FAIL: %d add-on packaging violation(s)." total))
          1)
        (do (println "OK: add-on packages and components share no ORC brick links.") 0)))
    (catch Exception error
      (println "FAIL:" (ex-message error) (ex-data error))
      1)))

(when (= *file* (System/getProperty "babashka.file"))
  (System/exit (apply -main *command-line-args*)))
