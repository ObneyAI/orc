(ns ai.obney.orc.ontology.claim-set-guard-cost-test
  "A claim decision's cost, guard included, does not depend on how much history its target
   has. The store is wrapped so the reads the store makes for an append's guard (its CAS
   query) are counted with every other read: a guard that reads a target's, or the
   tenant's, whole history shows up as rows read."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.protocol :as store-protocol]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [clojure.test :refer [deftest is testing]]))

(def ^:private category :cognitect.anomalies/category)

(defn- counting-store
  "A store that counts every row handed out by a read, and every row the store reads for an
   append's guard. `rows` is an atom of a map {:reads n :guard-rows n}. The guard's rows are
   counted by running the guard's own query (types, tags, position, bound, order, limit)
   against the wrapped store before the append, the query the store itself runs inside its
   transaction."
  [store rows]
  (reify store-protocol/EventStore
    (start [this] this)
    (stop [this] this)
    (tenants [_] (es/tenants store))
    (append [_ {:keys [cas tenant-id] :as args}]
      (when cas
        (let [query (-> (select-keys cas [:types :tags :after :as-of :reverse? :limit])
                        (assoc :tenant-id tenant-id))]
          (swap! rows update :guard-rows + (count (into [] (es/read store query))))))
      (es/append store args))
    (read [_ query]
      (let [result (es/read store query)]
        (reify clojure.lang.IReduceInit
          (reduce [_ f init]
            (reduce (fn [acc e] (swap! rows update :reads inc) (f acc e)) init result)))))))

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/claim-set-guard-cost-" (random-uuid))
        rows (atom {:reads 0 :guard-rows 0})
        inner (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})]
    (rmp/l1-clear!)
    {:event-store (counting-store inner rows)
     ::inner inner
     ::rows rows
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (kv/stop (:cache ctx)) (es/stop (::inner ctx)) (rmp/l1-clear!)
  (doseq [f (reverse (file-seq (java.io.File. ^String (::cache-dir ctx))))] (.delete ^java.io.File f)))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- rows-read [ctx] (let [{:keys [reads guard-rows]} @(::rows ctx)] (+ reads guard-rows)))

(defn- decide!
  "One claim decision adding one claim, carrying the version the projection holds."
  [ctx granularity target i]
  (cp/process-command
   (assoc ctx :command
          {:command/name :living-description/record-claim-deltas
           :command/id (random-uuid) :command/timestamp (java.time.OffsetDateTime/now)
           :granularity granularity :target-identifier target :evidence-event-count 0
           :claim-set-version (ontology/get-claim-set-version ctx granularity target)
           :deltas [{:operation :add :kind :strength :content (str "claim " i)
                     :context-guard nil :recommendation nil :episodes []
                     :from-legacy-corpus false :evidence-basis :classification-signature}]})))

(defn- cost-of
  "The rows read by one decision on `target`, including its append's guard."
  [ctx target i]
  (let [version (ontology/get-claim-set-version ctx :tree-class target)
        before (rows-read ctx)
        result (decide! ctx :tree-class target i)]
    (is (not (category result)) (pr-str result))
    (is (= (inc version) (ontology/get-claim-set-version ctx :tree-class target)))
    (- (rows-read ctx) before)))

(deftest the-counting-store-sees-the-rows-an-appends-guard-reads
  (with-ctx [ctx]
    (let [tag [:claim-target (random-uuid)]
          event #(es/->event {:type :living-description/target-deleted :tags #{tag}
                              :body {:granularity :tree-class :target-identifier (random-uuid)
                                     :recorded-at "t"}})]
      (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx) :events [(event) (event) (event)]})
      (is (zero? (:guard-rows @(::rows ctx))))
      (es/append (:event-store ctx)
                 {:tenant-id (:tenant-id ctx) :events [(event)]
                  :cas {:types #{:living-description/target-deleted} :tags #{tag}
                        :predicate-fn (fn [existing] (= 3 (count (into [] existing))))}})
      (is (= 3 (:guard-rows @(::rows ctx))) "the three rows the guard read are counted"))))

(deftest a-claim-decision-reads-the-same-rows-at-any-depth-of-history
  (with-ctx [ctx]
    (let [target (random-uuid)
          costs (atom {})]
      (dotimes [i 1001]
        (when (#{10 100 1000} i) (swap! costs assoc i (cost-of ctx target i)))
        (when-not (#{10 100 1000} i) (is (not (category (decide! ctx :tree-class target i))))))
      (let [elsewhere (cost-of ctx (random-uuid) 0)]
        (println "rows read per decision, by prior decisions on the target:" @costs
                 "; a fresh target after 1000 elsewhere:" elsewhere)
        (is (apply = (vals @costs)) (str "same rows at 10, 100 and 1000 prior decisions: " @costs))
        (is (= (get @costs 10) elsewhere)
            "a fresh target after 1000 decisions elsewhere reads the same rows")))))

;; --- Behaviour the guard keeps ---

(defn- events-of-type [ctx type]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types #{type}})))

(deftest a-stale-version-is-refused-with-both-versions-and-writes-nothing-else
  (with-ctx [ctx]
    (let [target (random-uuid)]
      (decide! ctx :tree-class target 0)
      (decide! ctx :tree-class target 1)
      (let [result (cp/process-command
                    (assoc ctx :command
                           {:command/name :living-description/record-claim-deltas
                            :command/id (random-uuid) :command/timestamp (java.time.OffsetDateTime/now)
                            :granularity :tree-class :target-identifier target :evidence-event-count 0
                            :claim-set-version 1
                            :deltas [{:operation :add :kind :strength :content "from a stale read"
                                      :context-guard nil :recommendation nil :episodes []
                                      :from-legacy-corpus false :evidence-basis :classification-signature}]}))
            [refusal :as refusals] (events-of-type ctx :living-description/claim-deltas-refused)]
        (is (= {:reason :stale-claim-set :attempted-version 1 :current-version 2} (:ontology/refused result)))
        (is (= 1 (count refusals)))
        (is (= [1 2] ((juxt :attempted-version :current-version) refusal)) "the fact keeps both versions")
        (is (= 2 (count (events-of-type ctx :living-description/claim-deltas-recorded)))
            "nothing was recorded for the refused decision")))))

(deftest a-claim-set-event-recorded-after-the-position-read-conflicts
  (with-ctx [ctx]
    (let [target (random-uuid)
          real-append es/append
          competed? (atom false)]
      (decide! ctx :tree-class target 0)
      (let [result (with-redefs [es/append
                                 (fn [store args]
                                   (when (and (not @competed?) (:cas args))
                                     (reset! competed? true)
                                     (real-append (::inner ctx)
                                                  {:tenant-id (:tenant-id ctx)
                                                   :events [(es/->event
                                                             {:type :living-description/target-deleted
                                                              :tags #{[:claim-target (logic/claim-target-uuid :tree-class target)]}
                                                              :body {:granularity :tree-class :target-identifier target
                                                                     :recorded-at "t"}})]}))
                                   (real-append store args))]
                     (decide! ctx :tree-class target 1))]
        (is @competed?)
        (is (= :cognitect.anomalies/conflict (category result)) (pr-str result))
        (is (= 1 (count (events-of-type ctx :living-description/claim-deltas-recorded)))
            "the losing decision recorded nothing")))))

;; --- One target and one identity ---

(deftest a-uuid-and-its-text-are-one-claim-target
  (with-ctx [ctx]
    (let [target (random-uuid)
          text (str target)]
      (is (not (category (decide! ctx :tree-class text 0))) "a decision by the text spelling")
      (is (not (category (decide! ctx :tree-class target 1))) "a decision by the UUID")
      (is (not (category (decide! ctx :tree-class text 2))) "and by the text again")
      (is (= 3 (ontology/get-claim-set-version ctx :tree-class target)))
      (is (= 3 (ontology/get-claim-set-version ctx :tree-class text)) "both spellings read one version")
      (is (= 3 (count (ontology/get-claims ctx :tree-class target))))
      (is (= (ontology/get-claims ctx :tree-class target) (ontology/get-claims ctx :tree-class text)))
      (is (= #{target} (set (map :target-identifier (events-of-type ctx :living-description/claim-deltas-recorded))))
          "every recorded body names the UUID")
      (is (= 1 (count (set (map :event/tags (events-of-type ctx :living-description/claim-deltas-recorded)))))
          "and one claim-set tag stream")
      (testing "a stale version carried under the text spelling is refused against the one target"
        (let [result (cp/process-command
                      (assoc ctx :command
                             {:command/name :living-description/record-claim-deltas
                              :command/id (random-uuid) :command/timestamp (java.time.OffsetDateTime/now)
                              :granularity :tree-class :target-identifier text :evidence-event-count 0
                              :claim-set-version 1 :deltas []}))]
          (is (= {:reason :stale-claim-set :attempted-version 1 :current-version 3} (:ontology/refused result))))))))

;; --- The version read is fresh ---

(defn- with-l1-ttl
  "Run `f` with the descriptions read model configured with an L1 TTL of `ttl-ms`."
  [ttl-ms f]
  (let [entry-path [:living-description/descriptions :l1-ttl-ms]
        before (get-in @rmp/read-model-registry* entry-path)]
    (swap! rmp/read-model-registry* assoc-in entry-path ttl-ms)
    (try (f)
         (finally (swap! rmp/read-model-registry* update :living-description/descriptions
                         #(if before (assoc % :l1-ttl-ms before) (dissoc % :l1-ttl-ms)))))))

(deftest the-version-check-is-fresh-whatever-l1-ttl-the-read-model-is-given
  (with-ctx [ctx]
    (let [target (random-uuid)]
      (decide! ctx :tree-class target 0)
      (with-l1-ttl 600000
        (fn []
          (rmp/l1-clear!)
          (is (= 1 (get-in (rmp/project ctx :living-description/descriptions) [:tree-class target :claim-set-version]))
              "the projection is cached")
          (es/append (::inner ctx)
                     {:tenant-id (:tenant-id ctx)
                      :events [(es/->event
                                {:type :living-description/target-deleted
                                 :tags #{[:claim-target (logic/claim-target-uuid :tree-class target)]}
                                 :body {:granularity :tree-class :target-identifier target
                                        :recorded-at "t"}})]})
          (is (= 1 (get-in (rmp/project ctx :living-description/descriptions) [:tree-class target :claim-set-version]))
              "the cached projection has not seen the new event")
          (let [result (cp/process-command
                        (assoc ctx :command
                               {:command/name :living-description/record-claim-deltas
                                :command/id (random-uuid) :command/timestamp (java.time.OffsetDateTime/now)
                                :granularity :tree-class :target-identifier target :evidence-event-count 0
                                :claim-set-version 1
                                :deltas [{:operation :add :kind :strength :content "from a stale read"
                                          :context-guard nil :recommendation nil :episodes []
                                          :from-legacy-corpus false
                                          :evidence-basis :classification-signature}]}))]
            (is (= {:reason :stale-claim-set :attempted-version 1 :current-version 2}
                   (:ontology/refused result))
                (pr-str result))
            (is (= 1 (count (events-of-type ctx :living-description/claim-deltas-recorded)))
                "the stale decision recorded nothing")))))))
