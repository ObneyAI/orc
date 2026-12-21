(ns seed-history
  "Create synthetic, unrelated value history in a fresh disposable tenant."
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.orc.orc-service.interface.schemas]
            [clojure.java.io :as io]))

(defn seed [prefix total]
  (let [tenant (random-uuid)
        foreign (random-uuid)
        port (System/getenv "ORC_TEST_PG_PORT")
        file (str prefix ".sqlite")
        manifest (str prefix ".edn")]
    (assert (not-any? #(.exists (io/file %)) [file manifest]))
    (when port (require 'ai.obney.grain.event-store-postgres-v3.interface))
    (let [store (es/start {:conn (if port
                                  {:type :postgres :server-name "127.0.0.1" :port-number port
                                   :database-name "orc" :username "orc"
                                   :password (System/getenv "ORC_TEST_PG_PASSWORD")}
                                  {:type :sqlite :database-file file :maximum-pool-size 3})})]
      (try
        (doseq [base (range 0 total 1000)]
          (let [tick (random-uuid)
                events (mapv (fn [i]
                               (es/->event {:type :sheet/execution-value-written
                                            :tags #{[:sheet foreign] [:tick tick]}
                                            :body {:sheet-id foreign :tick-id tick :key :other :value i}}))
                             (range base (min total (+ base 1000))))
                result (es/append store {:tenant-id tenant :events events})]
            (when (:cognitect.anomalies/category result) (throw (ex-info "Seeding failed" result)))
            (when (zero? (mod base 100000)) (println :seeded (+ base (count events))))))
        (let [n (reduce (fn [n _] (inc n)) 0
                        (es/read store {:tenant-id tenant :tags #{[:sheet foreign]}
                                        :types #{:sheet/execution-value-written}}))]
          (assert (= total n))
          (spit manifest (pr-str {:tenant tenant :foreign foreign :count n :pg-port port}))
          (prn :verified n :manifest manifest))
        (finally (es/stop store))))))

(try (seed (first *command-line-args*) (parse-long (second *command-line-args*)))
     (System/exit 0)
     (catch Throwable e (.printStackTrace e) (System/exit 1)))
