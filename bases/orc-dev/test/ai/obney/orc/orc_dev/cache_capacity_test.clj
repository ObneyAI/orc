(ns ai.obney.orc.orc-dev.cache-capacity-test
  "The orc-dev cache, started from a config that names no :map-size, reserves a map far
   larger than Grain's 10 MB default, so a long-lived process does not fail every cache
   write with 'Environment mapsize reached'."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.orc.orc-dev.core :as dev]
            [integrant.core :as ig]))

(def ^:private mib (* 1024 1024))

(deftest cache-without-configured-map-size-survives-more-than-the-lmdb-default
  (testing "the ::cache init key, given no :map-size, takes 24 MiB of entries"
    (let [dir (str "/tmp/orc-dev-cache-capacity-" (random-uuid))
          cache (ig/init-key ::dev/cache {:storage-dir dir :db-name "read-model-cache"})]
      (try
        (dotimes [i 24]
          (kv/put-batch! cache {:entries [{:k (.getBytes (str "key-" i) "UTF-8")
                                           :v (byte-array mib (byte (mod i 100)))}]}))
        (is (= mib (count (kv/get! cache {:k (.getBytes "key-23" "UTF-8")}))))
        (finally
          (ig/halt-key! ::dev/cache cache)
          (doseq [f (reverse (file-seq (java.io.File. dir)))] (.delete f)))))))
