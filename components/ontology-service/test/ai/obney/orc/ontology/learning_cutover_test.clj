(ns ai.obney.orc.ontology.learning-cutover-test
  "The per-tenant cutover: a tenant whose learning history was recorded before the learning
   ontology existed gets that history replayed into it, once, before any learning decision of
   its own is written, so no decision lands on a half-migrated ontology. A host may cut a
   tenant over ahead of time; cutting over again appends nothing, an interrupted cutover
   resumes, and the tenant's other ontologies (the old managed graphs) are never written.
   Derived from the cutover slice (33) of docs/ontology-separation and the E13 parity rules:
   every target then reads exactly as the frozen fold of the tenant's history says."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands :as commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.separation-oracle-fold :as fold]
            [ai.obney.orc.ontology.learning-replay-parity-test :as parity]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.ontology.grain :as grain]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.protocol :as store-protocol]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.java.io :as io]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]))

(def ^:private category :cognitect.anomalies/category)

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/learning-cutover-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (doseq [f (reverse (file-seq (java.io.File. ^String (::cache-dir ctx))))] (.delete ^java.io.File f)))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- cut-over!
  "The cutover seam, `ai.obney.orc.ontology.interface/cut-over!`, resolved when called so
   this namespace loads before the seam exists."
  [ctx]
  (if-let [seam (ns-resolve 'ai.obney.orc.ontology.interface 'cut-over!)]
    (@seam ctx)
    (throw (ex-info "missing seam ai.obney.orc.ontology.interface/cut-over! (slice 33)" {}))))

(defn- scenario [file]
  (fold/read-scenario-string
   (slurp (io/resource (str "ai/obney/orc/ontology/fixtures/separation_oracle/" file)))))

(defn- record-history!
  "The scenario's events in the tenant's store as an earlier ORC recorded them, before the
   learning ontology existed: under their own, earlier names, written as they stand (the
   store gives each its own identifier, in order)."
  [ctx {:keys [events]}]
  (store-protocol/append (:event-store ctx) {:tenant-id (:tenant-id ctx) :events (vec events)}))

(defn- all-events [ctx]
  (into [] (remove (comp #{:grain/tx} :event/type)) (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))

(defn- frozen
  "What the frozen fold makes of the tenant's stored history: every target's description."
  [ctx]
  (fold/fold-descriptions (all-events ctx)))

(defn- targets [descriptions]
  (for [[granularity by-id] descriptions [target-id _] by-id] [granularity target-id]))

(defn- reads-as-frozen
  "Every target of `descriptions` reads from the learning ontology exactly as the frozen fold
   says (the E13 parity rules)."
  [ctx descriptions]
  (is (seq (targets descriptions)) "the history describes targets")
  (doseq [[granularity target-id] (targets descriptions)]
    (let [diffs (@#'parity/diff-description (get-in descriptions [granularity target-id])
                                             (ontology/learning-description ctx granularity target-id))]
      (is (empty? diffs) (str granularity " " target-id ": " (@#'parity/render-differences diffs))))))

(def ^:private mint-types #{:classification/domain-child-minted :ontology/domain-child-minted})

(defn- mints [ctx] (count (filter (comp mint-types :event/type) (all-events ctx))))

(def ^:private scenario-files
  ["a-consolidator-claim-path.edn" "b-legacy-backfill.edn" "f-wholesale-bodies-mints-and-seeds.edn"
   "g-interleaved-targets-history.edn"])

(deftest cutting-a-tenant-over-replays-its-history-and-again-appends-nothing
  (doseq [file scenario-files]
    (testing file
      (with-ctx [ctx]
        (record-history! ctx (scenario file))
        (let [expected (frozen ctx)
              result (cut-over! ctx)]
          (is (not (category result)) (pr-str result))
          (is (pos? (:batches result 0)))
          (reads-as-frozen ctx expected))
        (let [before (count (all-events ctx))]
          (is (= {:batches 0} (cut-over! ctx)) "a tenant already cut over is left as it is")
          (is (= before (count (all-events ctx)))))))))

(deftest a-tenants-first-learning-decision-cuts-it-over-first
  (with-ctx [ctx]
    (record-history! ctx (scenario "g-interleaved-targets-history.edn"))
    (let [expected (frozen ctx)
          [granularity target-id] (first (filter #(seq (get-in expected (conj (vec %) :claims))) (targets expected)))
          claims-before (count (get-in expected [granularity target-id :claims]))]
      (is (some? target-id) "the history holds a claim-backed target")
      (let [result (cp/process-command
                    (assoc ctx :command
                           {:command/name :living-description/record-claim-deltas :command/id (random-uuid)
                            :command/timestamp (time/now) :granularity granularity :target-identifier target-id
                            :evidence-event-count 0
                            :claim-set-version (ontology/get-claim-set-version ctx granularity target-id)
                            :deltas [{:operation :add :kind :capability :content "A claim after the cutover."
                                      :context-guard nil :recommendation nil :episodes []
                                      :from-legacy-corpus false :evidence-basis :classification-signature}]}))]
        (is (not (category result)) (pr-str result))
        (testing "every other target of the history reads as the frozen fold says"
          (reads-as-frozen ctx (update expected granularity dissoc target-id)))
        (testing "the decided target holds its history and the new claim"
          (is (= (inc claims-before) (count (ontology/get-claims ctx granularity target-id))))
          (is (= "A claim after the cutover." (:content (last (ontology/get-claims ctx granularity target-id))))))
        (is (= {:batches 0} (cut-over! ctx)) "the decision left the tenant cut over")))))

(deftest a-target-written-after-the-ontology-was-created-is-not-rolled-back
  (testing "a store an earlier build of the separation wrote: the learning ontology was created,
            and one target written, without its history being replayed"
    (with-ctx [ctx]
      (record-history! ctx (scenario "g-interleaved-targets-history.edn"))
      (let [history (frozen ctx)
            [granularity target-id :as target]
            (first (filter #(seq (get-in history (conj (vec %) :claims))) (targets history)))
            about-target (fn [] (filterv #(some #{target} (logic/touched-targets %)) (all-events ctx)))
            command-id (random-uuid)
            deltas [{:operation :add :kind :capability :content "A claim written after the ontology was created."
                     :context-guard nil :recommendation nil :episodes [] :from-legacy-corpus false
                     :evidence-basis :classification-signature}]]
        (is (not (category (ontology/learning-replay! ctx (about-target)))))
        (store-protocol/append
         (:event-store ctx)
         {:tenant-id (:tenant-id ctx)
          :events [(es/->event {:type :living-description/claim-deltas-recorded
                                :tags #{[:claim-target (logic/claim-target-uuid granularity target-id)]}
                                :body {:granularity granularity :target-identifier target-id :deltas deltas
                                       :evidence-event-count 0
                                       :claim-set-version (ontology/get-claim-set-version ctx granularity target-id)
                                       :claim-ids (logic/derived-claim-ids granularity target-id command-id (time/now) deltas)
                                       :recorded-at (logic/now-str)}})]})
        (is (not (category (ontology/learning-replay! ctx (about-target)))))
        (let [expected (frozen ctx)]
          (is (= "A claim written after the ontology was created."
                 (:content (last (get-in expected [granularity target-id :claims])))))
          (is (not (category (cut-over! ctx))))
          (reads-as-frozen ctx expected))))))

(deftest targets-merged-before-the-cutover-stay-merged
  (testing "a store an earlier build of the separation wrote: two targets of the history were
            written and then merged with no cutover; the cutover neither recreates the merged
            target nor rolls the survivor back"
    (with-ctx [ctx]
      (record-history! ctx (scenario "g-interleaved-targets-history.edn"))
      (let [history (frozen ctx)
            [[_ source] [_ survivor] :as pair] (filter (comp #{:tree-class} first) (targets history))
            about (fn [targets] (filterv #(some (set targets) (logic/touched-targets %)) (all-events ctx)))]
        (is (= 2 (count pair)) "the history describes two tree classes")
        (is (not (category (ontology/learning-replay! ctx (about pair)))))
        (with-redefs [commands/cut-over! (constantly {:batches 0})]
          (is (not (category (cp/process-command
                              (assoc ctx :command {:command/name :living-description/merge-targets
                                                   :command/id (random-uuid) :command/timestamp (time/now)
                                                   :granularity :tree-class :source-identifier source
                                                   :survivor-identifier survivor}))))))
        (let [merged-claims (ontology/get-claims ctx :tree-class survivor)
              merged-body (ontology/get-description ctx :tree-class survivor)]
          (is (seq merged-claims))
          (let [result (cut-over! ctx)]
            (is (not (category result)) (pr-str result)))
          (is (nil? (ontology/learning-description ctx :tree-class source)) "the merged target is not recreated")
          (is (= merged-claims (ontology/get-claims ctx :tree-class survivor)))
          (is (= merged-body (ontology/get-description ctx :tree-class survivor)))
          (reads-as-frozen ctx (update history :tree-class dissoc source survivor)))))))

(deftest a-family-the-history-minted-is-not-minted-again
  (with-ctx [ctx]
    (let [s (scenario "f-wholesale-bodies-mints-and-seeds.edn")
          mint (first (filter (comp mint-types :event/type) (:events s)))]
      (is (some? mint) "the scenario mints a domain family")
      (record-history! ctx s)
      (let [minted-before (mints ctx)
            result (cp/process-command
                    (assoc ctx :command
                           {:command/name :classification/mint-domain-child :command/id (random-uuid)
                            :command/timestamp (time/now) :parent-tree-id (:parent-tree-id mint)
                            :child-tree-id (:child-tree-id mint) :domain-label (:domain-label mint)
                            :birth-description (or (:birth-description mint) "A family minted before the cutover.")}))]
        (is (not (category result)) (pr-str result))
        (is (= minted-before (mints ctx))
            "the history's family is found in the learning ontology, so the mint creates nothing")))))

(deftest an-interrupted-cutover-resumes
  (doseq [[how stop] [["a thrown failure" #(throw (ex-info "the process stopped mid-cutover" {}))]
                      ["a returned anomaly" (constantly {:cognitect.anomalies/category :cognitect.anomalies/unavailable
                                                         :cognitect.anomalies/message "the store went away mid-cutover"})]]]
    (testing how
      (with-ctx [ctx]
        (record-history! ctx (scenario "g-interleaved-targets-history.edn"))
        (let [expected (frozen ctx)
              calls (atom 0)
              prepare grain/prepare]
          (with-redefs [grain/prepare (fn [& args]
                                        (if (= 3 (swap! calls inc)) (stop) (apply prepare args)))]
            (let [stopped (try (cut-over! ctx) (catch Exception e e))]
              (is (or (instance? Exception stopped) (category stopped)) "the interrupted cutover did not finish")))
          (let [result (cut-over! ctx)]
            (is (not (category result)) (pr-str result))
            (is (pos? (:batches result 0)) "the resumed cutover finished the replay"))
          (reads-as-frozen ctx expected)
          (is (= {:batches 0} (cut-over! ctx))))))))

(deftest a-merge-or-delete-cuts-the-tenant-over-first
  (testing "a merge of two targets the history describes"
    (with-ctx [ctx]
      (record-history! ctx (scenario "g-interleaved-targets-history.edn"))
      (let [[a b] (filter (comp #{:tree-class} first) (targets (frozen ctx)))
            result (cp/process-command
                    (assoc ctx :command {:command/name :living-description/merge-targets :command/id (random-uuid)
                                         :command/timestamp (time/now) :granularity :tree-class
                                         :source-identifier (second a) :survivor-identifier (second b)}))]
        (is (and a b) "the history describes two tree classes")
        (is (not (category result)) (pr-str result))
        (is (= {:batches 0} (cut-over! ctx)) "the merge left the tenant cut over"))))
  (testing "a deletion of a target the history describes"
    (with-ctx [ctx]
      (record-history! ctx (scenario "g-interleaved-targets-history.edn"))
      (let [[a] (filter (comp #{:tree-class} first) (targets (frozen ctx)))
            result (cp/process-command
                    (assoc ctx :command {:command/name :living-description/delete-target :command/id (random-uuid)
                                         :command/timestamp (time/now) :granularity :tree-class
                                         :target-identifier (second a)}))]
        (is (not (category result)) (pr-str result))
        (is (= {:batches 0} (cut-over! ctx)) "the deletion left the tenant cut over")))))

(deftest a-cutover-writes-only-the-learning-ontology
  (with-ctx [ctx]
    (let [managed (:ontology-id (lib/create-ontology! ctx {:name "Tree class ontology"}))]
      (lib/create-concept! ctx managed {:uri "tree-class:legacy" :label "A managed concept"})
      (record-history! ctx (scenario "f-wholesale-bodies-mints-and-seeds.edn"))
      (let [revision (lib/get-revision ctx managed)
            concepts (lib/get-concepts ctx {:ontology-id managed})]
        (is (not (category (cut-over! ctx))))
        (is (= revision (lib/get-revision ctx managed)) "the old managed graph is not written")
        (is (= concepts (lib/get-concepts ctx {:ontology-id managed})))))))

(deftest a-tenant-with-no-history-needs-no-cutover
  (with-ctx [ctx]
    (is (= {:batches 0} (cut-over! ctx)))
    (is (= {:batches 0} (cut-over! ctx)))))

(def ^:private learning-types
  (set/union logic/description-events logic/claim-events logic/learning-mint-events))

(defn- learning-events-read-during
  "How many learning events the store returns to reads while `f` runs."
  [f]
  (let [read-count (atom 0)
        real-read es/read]
    (with-redefs [es/read (fn [store query]
                            (let [rows (into [] (real-read store query))]
                              (swap! read-count + (count (filter (comp learning-types :event/type) rows)))
                              rows))]
      (f))
    @read-count))

(deftest after-the-cutover-a-decision-reads-only-its-own-targets-events
  (with-ctx [ctx]
    (doseq [file ["g-interleaved-targets-history.edn" "f-wholesale-bodies-mints-and-seeds.edn"
                  "a-consolidator-claim-path.edn"]]
      (record-history! ctx (scenario file)))
    (is (not (category (cut-over! ctx))))
    (let [expected (frozen ctx)
          [granularity target-id :as target]
          (first (filter #(seq (get-in expected (conj (vec %) :claims))) (targets expected)))
          own (count (filter #(some #{target} (logic/touched-targets %)) (all-events ctx)))
          total (count (filter (comp learning-types :event/type) (all-events ctx)))
          warm-up (cp/process-command
                   (assoc ctx :command
                          {:command/name :living-description/record-claim-deltas :command/id (random-uuid)
                           :command/timestamp (time/now) :granularity granularity :target-identifier target-id
                           :evidence-event-count 0
                           :claim-set-version (ontology/get-claim-set-version ctx granularity target-id)
                           :deltas [{:operation :add :kind :capability :content "A first claim after the cutover."
                                     :context-guard nil :recommendation nil :episodes []
                                     :from-legacy-corpus false :evidence-basis :classification-signature}]}))
          _ (is (not (category warm-up)) "the first decision after the cutover builds the tenant's learning read model once")
          own (count (filter #(some #{target} (logic/touched-targets %)) (all-events ctx)))
          version (ontology/get-claim-set-version ctx granularity target-id)
          reads (learning-events-read-during
                 #(cp/process-command
                   (assoc ctx :command
                          {:command/name :living-description/record-claim-deltas :command/id (random-uuid)
                           :command/timestamp (time/now) :granularity granularity :target-identifier target-id
                           :evidence-event-count 0
                           :claim-set-version version
                           :deltas [{:operation :add :kind :capability :content "A claim after the cutover."
                                     :context-guard nil :recommendation nil :episodes []
                                     :from-legacy-corpus false :evidence-basis :classification-signature}]})))]
      (is (< (inc (* 2 own)) total) "the history holds many more events than the decided target's")
      (is (<= reads (inc (* 2 own)))
          "once the process holds the tenant's learning read model, a decision reads only what is new, never the tenant's whole history"))))

(deftest concurrent-cutovers-all-succeed
  (testing "several decisions start at once on a tenant not yet cut over: every one of them
            cuts over, the history is replayed once and one marker is recorded"
    (with-ctx [ctx]
      (record-history! ctx (scenario "g-interleaved-targets-history.edn"))
      (let [expected (frozen ctx)
            start (promise)
            runs (doall (repeatedly 4 #(future @start (cut-over! ctx))))
            _ (deliver start true)
            results (mapv deref runs)]
        (is (not-any? category results) (pr-str results))
        (reads-as-frozen ctx expected)
        (is (= 1 (count (filter #(= :living-description/learning-history-replayed (:event/type %))
                                (all-events ctx)))))))))

