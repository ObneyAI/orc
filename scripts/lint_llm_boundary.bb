#!/usr/bin/env bb

(ns lint-llm-boundary
  "Keep the `llm` component an engine-only backend.

   Model calls are tree steps and provider setup goes through the orc-service
   interface (ADR 0011). Only `components/llm` and `components/orc-service`
   may require `ai.obney.orc.llm.interface` or `ai.obney.orc.llm.core`. The
   allowlist names the components that still call the backend directly; an
   entry that matches no component directory is stale and fails the lint.
   Usage: bb scripts/lint_llm_boundary.bb [workspace-root]"
  (:require [babashka.fs :as fs]
            [clojure.string :as str]))

(def allowlist
  #{"evaluation-service" "gepa-service" "mcp-sheet-builder"})

(def owners
  #{"llm" "orc-service"})

(def ^:private backend-namespace
  #"ai\.obney\.orc\.llm\.(?:interface|core)(?![\w.\-])")

(defn- code-only
  "The source text with strings, comments and character literals blanked."
  [text]
  (let [n (count text)
        out (StringBuilder.)]
    (loop [i 0 state :code]
      (when (< i n)
        (let [c (.charAt ^String text i)]
          (case state
            :code (cond
                    (= c \;) (recur (inc i) :comment)
                    (= c \") (recur (inc i) :string)
                    (and (= c \\) (< (inc i) n)) (do (.append out " ") (recur (+ i 2) :code))
                    :else (do (.append out c) (recur (inc i) :code)))
            :comment (if (= c \newline)
                       (do (.append out c) (recur (inc i) :code))
                       (recur (inc i) :comment))
            :string (cond
                      (and (= c \\) (< (inc i) n)) (recur (+ i 2) :string)
                      (= c \") (recur (inc i) :code)
                      :else (recur (inc i) :string))))))
    (str out)))

(defn- source-files [root]
  (for [group ["components" "bases"]
        :let [dir (fs/path root group)]
        :when (fs/directory? dir)
        brick (sort (fs/list-dir dir))
        :when (fs/directory? brick)
        :let [src (fs/path brick "src")]
        :when (fs/directory? src)
        file (fs/glob src "**.{clj,cljc,cljs}")]
    {:brick (str (fs/file-name brick)) :group group :file file}))

(defn violations
  "Vector of {:file :brick} for source files outside the owners and the
   allowlist that mention the backend namespaces in code."
  [root]
  (when-not (fs/directory? (fs/path root "components"))
    (throw (ex-info "Workspace has no components directory" {:path (str root)})))
  (vec (for [{:keys [brick file]} (source-files root)
             :when (not (or (contains? owners brick) (contains? allowlist brick)))
             :when (re-find backend-namespace (code-only (slurp (str file))))]
         {:brick brick
          :file (str (fs/relativize (fs/absolutize root) (fs/absolutize file)))})))

(defn stale-allowlist-entries
  "Allowlist entries that match no directory under components/."
  [root]
  (vec (sort (remove #(fs/directory? (fs/path root "components" %)) allowlist))))

(defn -main [& args]
  (try
    (when (> (count args) 1)
      (throw (ex-info "Usage: bb scripts/lint_llm_boundary.bb [workspace-root]" {})))
    (let [root (or (first args) ".")
          found (violations root)
          stale (stale-allowlist-entries root)
          total (+ (count found) (count stale))]
      (if (pos? total)
        (do
          (doseq [{:keys [file]} found]
            (println (format "%s: error: requires the llm backend; call models through an orc-service tree step" file)))
          (doseq [entry stale]
            (println (format "scripts/lint_llm_boundary.bb: error: allowlist entry %s matches no component; remove it" entry)))
          (println (format "FAIL: %d llm boundary violation(s)." total))
          1)
        (do (println "OK: only llm, orc-service and the allowlisted components require the llm backend.") 0)))
    (catch Exception error
      (println "FAIL:" (ex-message error) (ex-data error))
      1)))

(when (= *file* (System/getProperty "babashka.file"))
  (System/exit (apply -main *command-line-args*)))
