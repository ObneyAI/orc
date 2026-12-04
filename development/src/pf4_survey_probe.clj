(ns pf4-survey-probe
  "TEMP probe (PF-4 grill research): run ONLY the Survey delegate for one source
   and report the RAW shape of the profile it produced — specifically what the
   `:sample` elements actually are.

   WHY: the pseo isolation build failed at model-extract with
   `{:sample [[\"invalid type\"] x10]}`. Malli renders a String, a vector and a
   number identically as \"invalid type\", so the run log cannot distinguish:
     (a) elements arrived as NON-strings  -> salvage's `not-any? string?`
         short-circuit (executor.clj:1237) declared them clean, or
     (b) elements arrived as Strings that EDN-parsed into non-maps -> accepted
         because `safe-edn-collection-parse` only requires `(coll? v)`
         (executor.clj:1178).
   Both share a root cause, but they imply different odds that a feedback-carrying
   re-ask could repair the value, which is the decision the grill must settle.

   Usage:  clj -M:dev:test -m pf4-survey-probe <source-name>
   Delete this dev file after the grill."
  (:require [eb12-graph-b-central-evolver :as b]
            [ai.obney.orc.ontology.core.central-evolver :as ce]))

(defn- describe
  "Structural description of one value — type, and for collections the shape of
   what it holds. Never truncates a scalar we intend to read."
  [x]
  (cond
    (map? x) {:type :map
              :key-types (into (sorted-set) (map (fn [k] (str (type k))) (keys x)))
              :count (count x)}
    (vector? x) {:type :vector :count (count x)
                 :element-types (into (sorted-set) (map (fn [e] (str (type e))) x))}
    (string? x) {:type :string :length (count x)}
    :else {:type (str (type x))}))

(defn -main [& [src-name]]
  (when-not (System/getenv "OPENROUTER_API_KEY")
    (println "OPENROUTER_API_KEY required") (System/exit 2))
  (let [src-kw (keyword (or src-name "pseo"))
        dir (str "/tmp/pf4-probe-" (name src-kw))
        db-file (str dir "-events.db")]
    (doseq [s ["" "-wal" "-shm"]]
      (let [f (java.io.File. (str db-file s))] (when (.exists f) (.delete f))))
    (let [d (java.io.File. dir)]
      (when (.exists d) (doseq [c (.listFiles d)] (.delete c))))
    (b/register-openrouter! b/default-model)
    (let [ctx (#'b/make-ctx {:reuse {:dir dir :db-file db-file
                                     :tenant-id (random-uuid)}})
          src (->> (b/sources) (filter #(= src-kw (:name %))) first
                   ((fn [s] (select-keys s [:type :path]))))]
      (when-not (:path src)
        (println "unknown source" src-kw) (System/exit 3))
      (println "=== PF-4 SURVEY PROBE" src-kw "===")
      (let [fut (future (ce/delegate-survey!
                         ctx {:source src :goal b/domain-goal
                              :model b/default-model}))
            r (deref fut 900000 :PROBE-TIMEOUT)]
        (if (= :PROBE-TIMEOUT r)
          (println "PROBE TIMED OUT")
          (let [profile (:profile r)]
            (println "survey status:" (:status r))
            (when-let [e (:error r)] (println "survey error:" (pr-str e)))
            (println "\n--- profile top level ---")
            (println "  type:" (str (type profile)))
            (when (map? profile)
              (println "  keys:" (pr-str (keys profile)))
              (doseq [[k v] profile]
                (println "   " k "->" (pr-str (describe v)))))
            ;; THE question: what are :sample's elements?
            (let [sample (:sample profile)]
              (println "\n--- :sample detail (the deciding evidence) ---")
              (println "  sample type:" (str (type sample)))
              (when (coll? sample)
                (println "  element count:" (count sample))
                (doseq [[i e] (map-indexed vector (take 3 sample))]
                  (println "  [" i "]" (pr-str (describe e)))
                  ;; VERBATIM, never truncated (discipline 11)
                  (println "       verbatim:" (pr-str e)))))))
        (println "\n=== PROBE DONE ===")
        (shutdown-agents)
        (System/exit 0)))))
