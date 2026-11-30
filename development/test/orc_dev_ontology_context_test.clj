(ns orc-dev-ontology-context-test
  "orc-dev and the bench runner give the ontology library one host context, built by one
   function: ORC's description and family indexes on the ColBERT companion's model, the
   domain-penalty model and the query-length check. A store id names one event store. orc-dev's
   event store lives in memory, so every start is a new store: it gets a new store id, and its
   derived indexes are removed when it stops, unless an index root is configured."
  (:require [ai.obney.orc.orc-dev.core :as dev]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.ontology.index-store :as store]
            [ai.obney.ontology.late-interaction :as li]
            [runner]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is]]))

(defn- host-context-present [ctx]
  (is (= #{ontology/family-index-id ontology/description-index-id} (set (keys (:ontology/indexes ctx)))))
  (is (satisfies? li/LateInteractionModel (:domain-penalty-model ctx)))
  (is (ifn? (:description-query-truncation ctx)))
  (is (uuid? (:ontology/store-id ctx)))
  (is (satisfies? store/IndexStore (:ontology/index-store ctx))))

(defn- write-a-snapshot!
  "Write one index generation, so the index root holds nested directories and files."
  [index-store]
  (let [k {:index "fixture" :generation-of (random-uuid)}]
    (store/with-key-lock index-store k
      #(store/write-generation! index-store k {:checkpoint (random-uuid) :entries {}}))))

(defn- delete-tree! [root]
  (doseq [^java.io.File f (reverse (file-seq (io/file root)))] (.delete f)))

(deftest every-orc-dev-start-is-a-new-store-with-its-own-indexes
  (let [first-start (dev/start)
        {:keys [root]} (::dev/ontology-indexes first-start)
        first-id (:ontology/store-id (::dev/context first-start))]
    (try
      (host-context-present (::dev/context first-start))
      (write-a-snapshot! (:ontology/index-store (::dev/context first-start)))
      (is (.isDirectory (io/file root)))
      (finally (dev/stop first-start)))
    (is (not (.exists (io/file root))) "the indexes of an in-memory store are removed when it stops")
    (let [second-start (dev/start)]
      (try
        (is (not= first-id (:ontology/store-id (::dev/context second-start)))
            "a new in-memory store has a new store id")
        (finally (dev/stop second-start))))))

(deftest a-configured-index-root-outlives-the-process
  (let [root (str (java.nio.file.Files/createTempDirectory
                   "orc-dev-configured-indexes-" (make-array java.nio.file.attribute.FileAttribute 0)))]
    (System/setProperty "ontology.index.root" root)
    (try
      (let [system (dev/start)]
        (try
          (is (= root (str (:root (::dev/ontology-indexes system)))))
          (write-a-snapshot! (:ontology/index-store (::dev/context system)))
          (finally (dev/stop system))))
      (is (seq (rest (file-seq (io/file root)))) "a configured index root and its indexes are kept")
      (finally
        (System/clearProperty "ontology.index.root")
        (delete-tree! root)))))

(deftest the-bench-runner-gives-the-library-orc-devs-host-context
  (let [a (runner/create-context)
        b (runner/create-context)]
    (try
      (host-context-present a)
      (is (not= (:ontology/store-id a) (:ontology/store-id b)) "each runner context is its own store")
      (write-a-snapshot! (:ontology/index-store a))
      (is (some #(= "snapshot.fsn" (.getName ^java.io.File %)) (file-seq (io/file (:runner/cache-dir a))))
          "the runner's derived indexes live in its own cache directory")
      (finally
        (#'runner/stop-context a)
        (#'runner/stop-context b)))
    (is (not (.exists (io/file (:runner/cache-dir a))))
        "stopping a runner context leaves nothing behind, its derived indexes included")))
