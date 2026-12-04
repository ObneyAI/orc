(ns ai.obney.orc.ontology.o5-library-options-test
  "ORC reads the learning ontology through the library's own options instead of working around
   them: the newest families are read with a limit, the relationships of several targets with one read, and an unqualified concept lookup
   reads only the concepts that carry the URI. Each test counts what ORC asks of the library, so
   a return to a wider read fails it."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.graph-test-support :as g]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.test :refer [deftest is testing]]))

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/o5-library-options-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (let [dir (java.io.File. (::cache-dir ctx))]
    (doseq [f (reverse (file-seq dir))] (.delete f))))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- command! [ctx name params]
  (let [result (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                               :command/timestamp (time/now)} params)))]
    (is (not (:cognitect.anomalies/category result)) (pr-str [name result]))
    result))

(defn- seed! [ctx granularity seed]
  (let [result (ontology/record-seed! ctx granularity seed)]
    (is (not (:cognitect.anomalies/category result)) (pr-str result))
    result))

(defn- body [summary & {:as extra}]
  (merge {:capabilities ["a capability"] :strengths [] :weaknesses [] :representative-uses ["a use"]
          :avoid-when ["a guard"] :summary summary :version 1 :consolidated-from-event-count 0}
         extra))

(defn- mint! [ctx parent child label]
  (command! ctx :classification/mint-domain-child
            {:parent-tree-id parent :child-tree-id child :domain-label label}))

(deftest the-newest-families-are-read-with-a-limit
  (with-ctx [ctx]
    (let [parent (random-uuid)
          ids (vec (repeatedly 4 random-uuid))]
      (doseq [[i id] (map-indexed vector ids)]
        (mint! ctx parent id (str "family " i))
        (Thread/sleep 5))
      (let [read-count (atom 0)
            real lib/get-concepts]
        (with-redefs [logic/family-label-list-bound 2
                      lib/get-concepts (fn [& args]
                                         (let [result (apply real args)]
                                           (when (sequential? result) (swap! read-count + (count result)))
                                           result))]
          (is (= [(ids 3) (ids 2)] (mapv :target-id (ontology/existing-domain-families ctx)))
              "the two newest, newest first"))
        (is (<= @read-count 2) (str "reads only the bound, not every family: " @read-count))))))

(deftest the-composers-of-a-context-are-one-relationship-read
  (with-ctx [ctx]
    (let [context (random-uuid)
          calls (atom 0)
          real lib/get-relationships]
      (seed! ctx :tree-class {:target-id context :body (body "a class")})
      (with-redefs [lib/get-relationships (fn [& args] (swap! calls inc) (apply real args))]
        (is (= #{} (logic/structural-composers ctx context))))
      (is (= 1 @calls) "the tree class and the observed tree are read together"))))

(deftest an-unqualified-lookup-reads-only-the-named-concept
  (g/with-context [ctx]
    (let [a (g/ontology! ctx "A") b (g/ontology! ctx "B")
          query (fn [uri]
                  (qp/process-query (assoc ctx :query {:query/name :ontology/get-concept :query/id (random-uuid)
                                                       :query/timestamp (time/now) :uri uri})))
          read-count (atom 0)
          real lib/get-concepts]
      (doseq [i (range 6)] (g/concept! ctx a (str "urn:filler:" i) (str "Filler " i)))
      (g/concept! ctx a "urn:only" "Only")
      (g/concept! ctx a "urn:shared" "Alpha")
      (g/concept! ctx b "urn:shared" "Beta")
      (with-redefs [lib/get-concepts (fn [& args]
                                       (let [result (apply real args)]
                                         (when (sequential? result) (swap! read-count + (count result)))
                                         result))]
        (testing "exactly one match gives the concept"
          (reset! read-count 0)
          (is (= "Only" (:label (:query/result (query "urn:only")))))
          (is (<= @read-count 1) (str "concepts read: " @read-count)))
        (testing "several matches give nothing"
          (reset! read-count 0)
          (is (= :cognitect.anomalies/not-found (:cognitect.anomalies/category (query "urn:shared"))))
          (is (<= @read-count 2) (str "concepts read: " @read-count)))
        (testing "no match falls back to the static vocabulary"
          (reset! read-count 0)
          (let [static (first (logic/get-all-static-concepts))]
            (is (= (:uri static) (:uri (:query/result (query (:uri static))))))
            (is (zero? @read-count))))))))
