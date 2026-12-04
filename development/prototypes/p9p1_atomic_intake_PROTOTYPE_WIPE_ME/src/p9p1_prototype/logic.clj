(ns p9p1-prototype.logic
  "Pure, portable planner for the P-9P1 throwaway mechanism probe. No I/O."
  (:require [clojure.string :as str])
  (:import (java.nio.charset StandardCharsets)
           (java.security MessageDigest)))

(defn- hex [^bytes bytes]
  (apply str (map #(format "%02x" (bit-and (int %) 0xff)) bytes)))

(defn canonical-form [value]
  (cond
    (map? value) (into (sorted-map) (map (fn [[k v]] [k (canonical-form v)])) value)
    (vector? value) (mapv canonical-form value)
    (set? value) (->> value (map canonical-form) (sort-by pr-str) vec)
    (sequential? value) (mapv canonical-form value)
    :else value))

(defn canonical-bytes [value]
  (.getBytes (pr-str (canonical-form value)) StandardCharsets/UTF_8))

(defn canonical-hash [value]
  (str "sha256:"
       (hex (.digest (MessageDigest/getInstance "SHA-256")
                     (canonical-bytes value)))))

(defn occurrence [attempt-id ordinal payload]
  {:ordinal ordinal
   :attempt-id attempt-id
   :canonical-payload (canonical-form payload)
   :payload-hash (canonical-hash payload)
   :encoded-bytes (alength (canonical-bytes payload))})

(defn plan-intake
  "Return a pure append plan from one already-hydrated output. The caller owns
   immutable trace hydration and turns this plan into schema-validated events."
  [{:keys [attempt-id run-id pass-id container-key trace-id output
           max-occurrence-bytes max-intake-bytes]}]
  (let [drafts (:relationship-drafts output)]
    (cond
      (not (and (map? output) (vector? drafts)))
      {:kind :permanent-failure :reason :invalid-outer-envelope}

      :else
      (let [occurrences (mapv #(occurrence attempt-id %1 %2)
                              (range) drafts)
            intake-bytes (reduce + 0 (map :encoded-bytes occurrences))
            per-over? (some #(> (:encoded-bytes %) max-occurrence-bytes)
                            occurrences)]
        (cond
          per-over?
          {:kind :permanent-failure :reason :per-occurrence-overflow}

          (> intake-bytes max-intake-bytes)
          {:kind :permanent-failure :reason :whole-intake-overflow}

          :else
          {:kind :success
           :attempt {:attempt-id attempt-id
                     :run-id run-id
                     :pass-id pass-id
                     :container-key container-key
                     :trace-id trace-id
                     :output-hash (canonical-hash output)
                     :intake-bytes intake-bytes}
           :occurrences occurrences})))))

(defn classify-hydration-failure [throwable]
  (let [data (ex-data throwable)
        message (str/lower-case (or (.getMessage ^Throwable throwable) ""))]
    (if (= :transient (:p9p1/failure data))
      {:kind :transient-failure :reason :value-store-unavailable}
      {:kind :permanent-failure
       :reason (if (or (str/includes? message "missing")
                       (str/includes? message "mismatch")
                       (str/includes? message "no such file"))
                 :corrupt-or-missing-immutable-evidence
                 :invalid-outer-envelope)})))
