(ns p9p1-prototype.formatter
  "Pure, diff-friendly formatter for the P-9P1 batch/TUI driver."
  (:require [clojure.string :as str]))

(defn- stable-value [value]
  (cond
    (uuid? value) (str value)
    (map? value) (into (sorted-map) (map (fn [[k v]] [k (stable-value v)])) value)
    (set? value) (->> value (map stable-value) (sort-by pr-str) vec)
    (sequential? value) (mapv stable-value value)
    :else value))

(defn frame [case-name state]
  (str "\n=== " case-name " ===\n"
       (str/join "\n"
                 (for [[k v] (sort-by (comp str key) state)]
                   (str (name k) " = " (pr-str (stable-value v)))))
       "\n"))

(defn render [frames]
  (str "P-9P1 PROTOTYPE — deterministic batch evidence\n"
       "PROTOTYPE ONLY — WIPE ME AFTER CAPTURE AND INSPECTION\n"
       (apply str (map (fn [[name state]] (frame name state)) frames))))
