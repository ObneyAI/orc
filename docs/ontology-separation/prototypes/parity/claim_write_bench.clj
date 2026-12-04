;; Claim-write latency on either side: time ORC's record-claim-deltas command on a seeded
;; tree class, one claim per command, with the claim-set version read just before each.
;;   clojure -M:dev:test claim_write_bench.clj
(require '[dev]
         '[ai.obney.orc.ontology.interface :as ont])

(def branch? (some? (resolve 'ai.obney.orc.orc-service.interface/name-types)))
(defn cname [k] (if branch? ((resolve 'ai.obney.orc.orc-service.interface/canonical-name) k) k))
(def n 80)

(dev/start!)
(try
  (ont/seed-baseline-corpus! (dev/ctx))
  (Thread/sleep 20000)
  (let [target "seed:tree:SequentialPipeline"
        run (fn [label]
              (vec (for [i (range n)]
                     (let [v (ont/get-claim-set-version (dev/ctx) :tree-class target)
                           t0 (System/nanoTime)
                           r (dev/cmd! {:command/name (cname :ontology/record-claim-deltas)
                                        :granularity :tree-class :target-identifier target :claim-set-version v
                                        :deltas [{:operation :add :kind :strength :content (str label " claim " i)
                                                  :episodes [] :from-legacy-corpus false
                                                  :evidence-basis :classification-signature}]})
                           ms (/ (- (System/nanoTime) t0) 1e6)]
                       (when (:cognitect.anomalies/category r)
                         (println "REJECTED" i (:cognitect.anomalies/message r)))
                       ms))))
        stats (fn [xs] (let [s (vec (sort xs))]
                         {:median (nth s (quot (count s) 2)) :p90 (nth s (int (* 0.9 (count s)))) :max (peek s)}))
        warm (run "warm")
        times (run "timed")]
    (println "BENCH" (if branch? :branch :main) "first" (first warm) "warm" (stats warm) "timed" (stats times)))
  (catch Throwable t (println "BENCH ERROR" (.getMessage t)) (.printStackTrace t))
  (finally (try (dev/stop!) (catch Throwable _)) (shutdown-agents) (System/exit 0)))
