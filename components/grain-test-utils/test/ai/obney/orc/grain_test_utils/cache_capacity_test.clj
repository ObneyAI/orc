(ns ai.obney.orc.grain-test-utils.cache-capacity-test
  "The test context's LMDB cache reserves a map far larger than Grain's 10 MB default,
   so a test that writes a lot of cache entries does not fail with 'Environment mapsize
   reached'."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.orc.grain-test-utils.interface :as tu]))

(def ^:private mib (* 1024 1024))

(defn- write-mib!
  "Writes `n` MiB of entries into `cache`, one 1 MiB entry per transaction."
  [cache n]
  (dotimes [i n]
    (kv/put-batch! cache {:entries [{:k (.getBytes (str "key-" i) "UTF-8")
                                     :v (byte-array mib (byte (mod i 100)))}]})))

(deftest test-context-cache-survives-more-than-the-lmdb-default
  (testing "a cache from create-test-context takes 24 MiB of entries (the default map is 10 MiB)"
    (tu/with-test-context [ctx "cache-capacity"]
      (is (nil? (write-mib! (:cache ctx) 24)))
      (is (= mib (count (kv/get! (:cache ctx) {:k (.getBytes "key-23" "UTF-8")})))))))
