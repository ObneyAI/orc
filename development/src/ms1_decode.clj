(ns ms1-decode
  "MS-1 forensic one-shot: decode SELECTED small events from the preserved
   Graph-B store by direct SQL (never a full es/read of a big type).
   READ-ONLY. Throwaway."
  (:require [ai.obney.grain.fressian-util.interface :as fress]
            [clojure.pprint :as pp])
  (:import [java.sql DriverManager]))

(def db "/tmp/eb12-graph-b-3ab9cc28-c32f-4e0f-9f39-91d0f744a79d-events.db")

(defn q [sql]
  (with-open [conn (DriverManager/getConnection (str "jdbc:sqlite:" db))
              st (.createStatement conn)
              rs (.executeQuery st sql)]
    (loop [acc []]
      (if (.next rs)
        (recur (conj acc {:id (.getString rs "id")
                          :time (.getString rs "time")
                          :len (.getInt rs "len")
                          :data (.getBytes rs "data")}))
        acc))))

(defn decode-window [label from to max-len]
  (println "\n########" label "########")
  (doseq [{:keys [id time len data]}
          (q (str "SELECT id, time, LENGTH(data) AS len, data FROM events "
                  "WHERE type=':sheet/execution-value-written' "
                  "AND time BETWEEN '" from "' AND '" to "' "
                  "AND LENGTH(data) < " max-len " ORDER BY time, id"))]
    (let [ev (try (fress/decode data) (catch Throwable t {:decode-error (.getMessage t)}))
          e (:event ev ev)
          k (:key e)
          v (:value e)]
      (println "---" id time "len" len "key" k)
      (cond
        (= k :extraction-report) (pp/pprint v)
        (= k :model-spec) (pp/pprint v)
        (contains? #{:concept-drafts :relationship-drafts} k)
        (do (println "  count:" (count v))
            (pp/pprint (take 2 v)))
        :else (pp/pprint (if (and (coll? v) (> (count (str v)) 3000))
                           {:summary (str (subs (str v) 0 1000) " …TRUNC")}
                           v))))))

(defn -main [& _]
  ;; ipeds extraction-report + model-spec (10:08:22 writes)
  (decode-window "IPEDS (10:08:00-10:08:30)" "2026-07-11T10:08:00" "2026-07-11T10:08:30" 10000)
  ;; crosswalk cluster
  (decode-window "CROSSWALK (10:13:10-10:13:30)" "2026-07-11T10:13:10" "2026-07-11T10:13:30" 500000)
  ;; onet cluster
  (decode-window "ONET (10:25:00-10:25:40)" "2026-07-11T10:25:00" "2026-07-11T10:25:40" 700000)
  ;; wages cluster
  (decode-window "WAGES (10:31:00-10:31:30)" "2026-07-11T10:31:00" "2026-07-11T10:31:30" 500000)
  ;; pseo cluster
  (decode-window "PSEO (10:37:30-10:38:00)" "2026-07-11T10:37:30" "2026-07-11T10:38:00" 500000)
  (System/exit 0))
