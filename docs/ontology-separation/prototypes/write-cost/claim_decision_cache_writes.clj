(require 'ai.obney.orc.ontology.learning-live-path-test)
(require '[ai.obney.grain.kv-store.interface.protocol :as kvp])
(def T 'ai.obney.orc.ontology.learning-live-path-test)
(def fresh-ctx @(ns-resolve T 'fresh-ctx))
(def stop-ctx @(ns-resolve T 'stop-ctx))
(def record-deltas! @(ns-resolve T 'record-deltas!))
(defn wrap-cache [cache log]
  (reify kvp/KVStore
    (start [this] this) (stop [this] (kvp/stop cache))
    (get! [_ args] (kvp/get! cache args))
    (put! [_ args] (swap! log conj args) (kvp/put! cache args))
    (put-batch! [_ args] (swap! log conj {:batch args}) (kvp/put-batch! cache args))))
(let [base (fresh-ctx) log (atom [])
      ctx (assoc base :cache (wrap-cache (:cache base) log))
      target (random-uuid)]
  (try
    (doseq [i (range 60)]
      (reset! log [])
      (record-deltas! ctx target [{:operation :add :kind :strength :content (str "claim " i)
                                   :episodes [] :from-legacy-corpus false :evidence-basis :classification-signature}])
      (when (#{0 9 10 19 29 39 49 59} i)
        (let [entries (mapcat (fn [e] (if (:batch e) (:batch e) [e])) @log)
              size (fn [v] (cond (bytes? v) (alength ^bytes v) (string? v) (count v) :else (count (pr-str v))))
              summarize (fn [e] (let [k (let [kk (:k e)] (if (bytes? kk) (String. ^bytes kk "UTF-8") (str kk))) bytes (size (:v e))]
                                  [(subs k 0 (min 90 (count k))) bytes]))]
          (when (= i 0) (println "put! arg keys:" (keys (first entries))))
          (println "decision" (inc i) "cache writes:" (count entries)
                   "| bytes written:" (reduce + (map (comp second summarize) entries)))
          (doseq [[k b] (take 4 (sort-by (comp - second) (map summarize entries)))]
            (println "    " b "bytes  key" k)))))
    (finally (stop-ctx base))))
(shutdown-agents) (System/exit 0)
