;; Description-search probe: seed a fresh orc-dev store and print the FULL ranked
;; result of ORC's description search for a few queries, on either side.
;;   PARITY_OUT=<file> clojure -M:dev:test search_probe.clj
(require '[dev]
         '[ai.obney.orc.ontology.interface :as ont]
         '[clojure.java.io :as io]
         '[clojure.walk :as walk])

(def branch? (some? (resolve 'ai.obney.orc.orc-service.interface/name-types)))
(def queries
  ["Produce a week-by-week training plan for the runner described in the task. Give each week's sessions, distances and purpose."
   "Scale the recipe described in the task and list every quantity, with the steps that change at the larger batch."
   "Summarise a set of documents into a report with sections."])

(dev/start!)
(try
  (when-not branch?
    (dev/cmd! {:command/name :ontology/set-reindex-config :reindex-threshold-events 1 :reindex-timer-minutes 0}))
  (ont/seed-baseline-corpus! (dev/ctx))
  (when-not branch? ((resolve 'ai.obney.orc.ontology.interface/bootstrap-reindex!) (dev/ctx)))
  (Thread/sleep 20000)
  (let [results (vec (for [q queries]
                       (let [r (try (ont/search-descriptions (dev/ctx) {:query q :k 60})
                                    (catch Throwable t {:error (.getMessage t)}))]
                         {:query q
                          :result (if (map? r) r
                                      (mapv #(select-keys % [:document-id :score :rank :document-metadata]) r))})))]
    (with-open [w (io/writer (System/getenv "PARITY_OUT"))]
      (binding [*out* w *print-length* nil]
        (pr (walk/postwalk #(if (and (some? %) (not (or (string? %) (number? %) (keyword? %) (coll? %) (map-entry? %) (boolean? %) (uuid? %)))) (str %) %) results))))
    (println "PROBE DONE" (mapv (comp #(if (map? %) % (count %)) :result) results)))
  (catch Throwable t (println "PROBE ERROR" (.getMessage t)) (.printStackTrace t))
  (finally (try (dev/stop!) (catch Throwable _)) (shutdown-agents) (System/exit 0)))
