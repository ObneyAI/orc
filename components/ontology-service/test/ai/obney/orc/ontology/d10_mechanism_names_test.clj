(ns ai.obney.orc.ontology.d10-mechanism-names-test
  "ORC's learning names move from the shared ontology namespace to the names of
   the mechanisms that own them, while history recorded under the earlier names
   stays readable. Derived from LegacyEventNamesStayReadable."
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.separation-oracle-fold :as fold]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]))

(defn- start []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        dir (str (java.nio.file.Files/createTempDirectory "d10-names-" (make-array java.nio.file.attribute.FileAttribute 0)))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
     :tenant-id (random-uuid)
     :event-pubsub ps
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::dir dir}))

(defn- stop [ctx]
  (pubsub/stop (:event-pubsub ctx))
  (kv/stop (:cache ctx))
  (es/stop (:event-store ctx))
  (rmp/l1-clear!)
  (let [d (java.io.File. ^String (::dir ctx))]
    (doseq [f (.listFiles d)] (.delete f))
    (.delete d)))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (start)] (try ~@body (finally (stop ~sym)))))

(defn- command! [ctx name params]
  (cp/process-command
    (assoc ctx :command (merge {:command/name name :command/id (random-uuid) :command/timestamp (time/now)} params))))

(defn- event-types [ctx]
  (into [] (map :event/type) (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))

(defn- authored [content]
  {:operation :add :kind :guard :content content :episodes []
   :from-legacy-corpus false :evidence-basis :authored})

(defn- record-claims [target version deltas]
  {:granularity :tree-class :target-identifier target :deltas deltas
   :evidence-event-count 0 :claim-set-version version})

(defn- frozen-event
  "The first event of `type` frozen in an oracle scenario, recorded under its legacy name."
  [scenario-file type]
  (let [scenario (fold/read-scenario-string
                  (slurp (io/resource (str "ai/obney/orc/ontology/fixtures/separation_oracle/" scenario-file))))]
    (first (filter #(= type (:event/type %)) (:events scenario)))))

(defn- legacy-claim-event []
  (frozen-event "e-claim-lifecycle-edges.edn" :ontology/claim-deltas-recorded))

(defn- append-legacy! [ctx event]
  (es/append (:event-store ctx)
             {:tenant-id (:tenant-id ctx)
              :events [(es/->event {:type (:event/type event) :tags (:event/tags event)
                                    :body (dissoc event :event/id :event/timestamp :event/type :event/tags)})]}))

(deftest new-writes-use-mechanism-names
  (with-ctx [ctx]
    (testing "living descriptions"
      (is (not (:cognitect.anomalies/category
                (command! ctx :living-description/set-consolidation-threshold {:target-type :tree-class :threshold 7}))))
      (is (some #{:living-description/consolidation-threshold-set} (event-types ctx))))
    (testing "classification"
      (is (not (:cognitect.anomalies/category
                (command! ctx :classification/assign-task-class
                          {:source-sheet-id (random-uuid) :source-tick-id (random-uuid) :source-node-id (random-uuid)
                           :assigned-tree-id (random-uuid) :confidence 0.9 :top-candidates []
                           :reasoning "matched" :was-fresh-mint? false}))))
      (is (some #{:classification/task-classified} (event-types ctx))))
    (is (not-any? #{:ontology/consolidation-threshold-set :ontology/task-classified}
                  (event-types ctx))
        "no new write uses a legacy name")))

(deftest legacy-command-names-still-dispatch
  (with-ctx [ctx]
    (let [target (random-uuid)]
      (is (not (:cognitect.anomalies/category
                (command! ctx :ontology/record-claim-deltas (record-claims target 0 [(authored "never force-push")]))))))
    (is (some #{:living-description/claim-deltas-recorded} (event-types ctx)))
    (is (not-any? #{:ontology/claim-deltas-recorded} (event-types ctx)))))

(deftest legacy-and-new-claim-history-count-and-guard-together
  (with-ctx [ctx]
    (let [legacy (legacy-claim-event)
          target (:target-identifier legacy)]
      (is (not (:cognitect.anomalies/category (append-legacy! ctx legacy))))
      (is (not (:cognitect.anomalies/category
                (ontology/learning-replay! ctx (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))))
          "the cutover replays legacy history into the learning ontology, which the readers read")
      (let [legacy-version (ontology/get-claim-set-version ctx :tree-class target)
            legacy-claims (count (ontology/get-claims ctx :tree-class target))]
        (is (pos? legacy-version) "legacy history counts toward the claim-set version")
        (is (= 3 legacy-claims) "legacy claims are readable")
        (is (not (:cognitect.anomalies/category
                  (command! ctx :living-description/record-claim-deltas
                            (record-claims target legacy-version [(authored "keep secrets out of logs")])))))
        (is (= (inc legacy-version) (ontology/get-claim-set-version ctx :tree-class target)))
        (is (= (inc legacy-claims) (count (ontology/get-claims ctx :tree-class target))))
        (testing "a decision reasoned over the legacy-only version is refused"
          (command! ctx :living-description/record-claim-deltas
                    (record-claims target legacy-version [(authored "a stale addition")]))
          (is (= (inc legacy-claims) (count (ontology/get-claims ctx :tree-class target))))
          (is (some #{:living-description/claim-deltas-refused} (event-types ctx))))
        (testing "the derived description assembles legacy and new claims"
          (let [body (str (ontology/get-description ctx :tree-class target))]
            (is (re-find #"never touch the production config" body))
            (is (re-find #"keep secrets out of logs" body))))))))

(deftest legacy-harvest-history-feeds-new-reports
  (with-ctx [ctx]
    (let [occurrence (frozen-event "d-emitted-tree-enrichment-and-corroboration.edn" :ontology/tree-class-occurrence-recorded)]
      (is (not (:cognitect.anomalies/category (append-legacy! ctx occurrence))))
      (let [stored (first (filter #(= :ontology/tree-class-occurrence-recorded (:event/type %))
                                  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))))]
        (is (not (:cognitect.anomalies/category
                  (command! ctx :harvest/report-shape-coherence
                            {:tree-class (:assigned-tree-id occurrence) :source-sheet-id (:source-sheet-id occurrence)
                             :source-tick-id (:source-tick-id occurrence) :source-occurrence-event-id (:event/id stored)}))))
        (let [report (first (filter #(= :harvest/shape-coherence-reported (:event/type %))
                                    (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))))]
          (is (some? report) "the report is written under the harvest name")
          (is (= 1 (:verdict-occurrences report)) "the legacy occurrence counts"))))))

(deftest every-mapped-command-is-registered-under-both-names
  (let [registry (cp/global-command-registry)
        commands (:commands ontology/name-aliases)]
    (is (seq commands))
    (doseq [[legacy current] commands]
      (is (contains? registry legacy) (str legacy " stays registered"))
      (is (contains? registry current) (str current " is registered")))))
