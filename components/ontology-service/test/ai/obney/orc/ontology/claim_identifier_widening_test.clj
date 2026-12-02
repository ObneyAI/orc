(ns ai.obney.orc.ontology.claim-identifier-widening-test
  "Claims are recorded against every kind of description target, so the identifier of a claim
   target is the whole range a description target has: a node type is a keyword and a node
   instance is a `[sheet-id node-id]` tuple. The claim decision, its refusal and exclusion
   facts, the claim-set version, the claim-set tag and the learning ontology all name such a
   target by that identifier. Derived from EveryTargetIsClaimBacked."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.test :refer [deftest is testing]]))

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/claim-identifier-widening-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (doseq [f (reverse (file-seq (java.io.File. (::cache-dir ctx))))] (.delete f)))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- command! [ctx name params]
  (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                  :command/timestamp (time/now)} params))))

(defn- add [kind content]
  {:operation :add :kind kind :content content :episodes []
   :from-legacy-corpus false :evidence-basis :classification-signature})

(defn- record! [ctx granularity target version & deltas]
  (command! ctx :living-description/record-claim-deltas
            {:granularity granularity :target-identifier target :deltas (vec deltas)
             :evidence-event-count 0 :claim-set-version version}))

(defn- events [ctx types]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types types})))

(def ^:private targets
  {:node-type :llm
   :node-instance [(random-uuid) (random-uuid)]})

(deftest a-claim-is-recorded-against-each-kind-of-target-and-read-back
  (doseq [[granularity target] targets]
    (testing (str granularity)
      (with-ctx [ctx]
        (let [result (record! ctx granularity target 0 (add :capability "calls a sub-model") (add :guard "no schema"))]
          (is (not (:cognitect.anomalies/category result)) (pr-str result))
          (is (= ["calls a sub-model" "no schema"]
                 (mapv :content (ontology/get-claims ctx granularity target)))
              "the learning ontology holds the claims under the target's own identifier")
          (is (= 1 (ontology/get-claim-set-version ctx granularity target)))
          (is (= "calls a sub-model" (first (:capabilities (ontology/get-description ctx granularity target))))
              "the assembled description is read at the same identifier")
          (let [recorded (events ctx #{:living-description/claim-deltas-recorded})]
            (is (= [target] (mapv :target-identifier recorded)))
            (is (= #{[:claim-target (logic/claim-target-uuid granularity target)]}
                   (into #{} (filter #(= :claim-target (first %))) (:event/tags (first recorded))))
                "the claim-set tag is derived from the identifier")))))))

(deftest a-stale-version-is-refused-for-each-kind-of-target
  (doseq [[granularity target] targets]
    (testing (str granularity)
      (with-ctx [ctx]
        (record! ctx granularity target 0 (add :capability "first"))
        (let [result (record! ctx granularity target 0 (add :capability "second"))]
          (is (= {:reason :stale-claim-set :attempted-version 0 :current-version 1} (:ontology/refused result)))
          (is (= [target] (mapv :target-identifier (events ctx #{:living-description/claim-deltas-refused}))))
          (is (= [{:reason :stale-claim-set :attempted-version 0 :current-version 1}]
                 (mapv #(select-keys % [:reason :attempted-version :current-version])
                       (ontology/get-claim-delta-refusals ctx granularity target)))
              "the refusal is read back under the target's identifier"))))))

(deftest an-ungrounded-delta-is-excluded-for-each-kind-of-target
  (doseq [[granularity target] targets]
    (testing (str granularity)
      (with-ctx [ctx]
        (command! ctx :living-description/record-claim-deltas
                  {:granularity granularity :target-identifier target :evidence-event-count 0 :claim-set-version 0
                   :deltas [(assoc (add :capability "unjudged") :evidence-basis :judged-occurrences)]})
        (is (= [target] (mapv :target-identifier (events ctx #{:living-description/promotion-evidence-excluded}))))
        (is (= 1 (count (ontology/get-excluded-evidence ctx granularity target))))))))

(deftest replay-reproduces-the-claims-of-each-kind-of-target
  (doseq [[granularity target] targets]
    (testing (str granularity)
      (let [[live log] (with-ctx [ctx]
                         (record! ctx granularity target 0 (add :capability "calls a sub-model"))
                         (record! ctx granularity target 1 (add :weakness "truncates"))
                         [(ontology/learning-description ctx granularity target)
                          (into [] (remove #(contains? ai.obney.ontology.interface/graph-event-types (:event/type %)))
                                (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))])]
        (is (= 2 (count (:claims live))))
        (with-ctx [fresh]
          (is (not (:cognitect.anomalies/category (ontology/learning-replay! fresh log))))
          (is (= live (ontology/learning-description fresh granularity target))))))))
