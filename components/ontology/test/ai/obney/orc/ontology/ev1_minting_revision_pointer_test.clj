(ns ai.obney.orc.ontology.ev1-minting-revision-pointer-test
  "EV-1 propagated contract — an Evolution-minted Concept points directly at
   the append-only Model-spec revision that minted it.

   These tests intentionally cross the public command boundary and read the
   projections back. Generated tests are contract: do not weaken them to make
   implementation pass.

   Allium obligations:
   - entity-fields.Concept
   - rule-success.MintResolvedConceptWithRevision
   - rule-failure.MintResolvedConceptWithRevision.2
   - rule-failure.MintResolvedConceptWithRevision.3
   - rule-entity-creation.MintResolvedConceptWithRevision.1
   - invariant.EvolutionMintingRevisionIsImmutableAndDirect"
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [cognitect.anomalies :as anom]))

(def ^:private cache-dir-key ::cache-dir)

(defn- delete-dir-recursively! [^java.io.File file]
  (when (.exists file)
    (when (.isDirectory file)
      (doseq [child (.listFiles file)]
        (delete-dir-recursively! child)))
    (.delete file)))

(defn- stop-context! [{:keys [event-pubsub event-store cache]
                       ::keys [cache-dir]}]
  (let [failure (volatile! nil)
        attempt! (fn [f]
                   (try
                     (f)
                     (catch Throwable t
                       (if-let [first-failure @failure]
                         (.addSuppressed ^Throwable first-failure t)
                         (vreset! failure t)))))]
    (attempt! #(when event-pubsub (pubsub/stop event-pubsub)))
    (attempt! #(rmp/l1-clear!))
    (attempt! #(when event-store (es/stop event-store)))
    (attempt! #(when cache (kv/stop cache)))
    (attempt! #(when cache-dir (delete-dir-recursively! (java.io.File. cache-dir))))
    (when-let [t @failure]
      (throw t))))

(defn- create-context []
  (rmp/l1-clear!)
  (let [owned (volatile! {cache-dir-key
                          (str "/tmp/ev1-minting-revision-" (random-uuid))})]
    (try
      (let [event-pubsub (pubsub/start {:type :core-async :topic-fn :event/type})
            _ (vswap! owned assoc :event-pubsub event-pubsub)
            event-store (es/start {:conn {:type :in-memory}
                                   :event-pubsub event-pubsub
                                   :logger nil})
            _ (vswap! owned assoc :event-store event-store)
            cache (kv/start (lmdb/->KV-Store-LMDB
                             {:storage-dir (cache-dir-key @owned)
                              :db-name "test"}))]
        (vswap! owned assoc :cache cache :tenant-id (random-uuid))
        @owned)
      (catch Throwable t
        (try
          (stop-context! @owned)
          (catch Throwable cleanup-failure
            (.addSuppressed t cleanup-failure)))
        (throw t)))))

(defmacro ^:private with-context [[ctx-sym] & body]
  `(let [~ctx-sym (create-context)]
     (try
       ~@body
       (finally
         (stop-context! ~ctx-sym)))))

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-1 fixture " (random-uuid))
         :scope :custom})))

(defn- record-model-spec! [ctx ontology-id source-id body]
  (let [result
        (cp/process-command
         (assoc ctx :command
                {:command/name :ontology/record-model-spec
                 :command/id (random-uuid)
                 :command/timestamp (time/now)
                 :ontology-id ontology-id
                 :source-id source-id
                 :body body}))]
    (is (nil? (::anom/category result))
        (str "revision setup must land, got " result))
    (ontology/get-current-model-spec ctx ontology-id source-id)))

(def ^:private source-spec
  {:entity-types
   [{:type "Thing" :kind "entity" :uri-keying-fields ["thing id"]}
    {:type "ThingReading" :kind "observation"
     :uri-keying-fields ["thing id" "period"]}]})

(defn- create-source-concept! [ctx ontology-id uri revision-id]
  (ontology/create-concept!
   ctx ontology-id
   {:uri uri
    :label "Thing"
    :description "A source-extracted thing."
    :scope :custom
    :provenance {:kind :source-extracted
                 :source-reference "source-a"}
    :minting-revision-id revision-id}))

(deftest evolution-concept-persists-a-resolvable-minting-revision
  (testing "the command event and Concept projection retain the direct revision pointer"
    (with-context [ctx]
      (let [ontology-id (create-ontology! ctx)
            revision (record-model-spec! ctx ontology-id "source-a" source-spec)
            revision-id (:event-id revision)
            result (create-source-concept! ctx ontology-id "thing/1" revision-id)
            event (first (:events result))
            concept (ontology/get-concept-by-uri ctx ontology-id "thing/1")]
        (is (nil? (::anom/category result)) (str "valid mint must succeed: " result))
        (is (= revision-id (:minting-revision-id event))
            "the append-only event owns the direct pointer")
        (is (= revision-id (:minting-revision-id concept))
            "the public Concept projection reads the pointer back")
        (is (= revision
               (first (filter #(= revision-id (:event-id %))
                              (ontology/get-model-spec-history ctx ontology-id "source-a"))))
            "the pointer resolves to the exact persisted revision, not current mutable state")))))

(deftest source-extracted-concept-without-a-revision-is-rejected
  (testing "Evolution cannot silently mint a source-extracted Concept with no provenance revision"
    (with-context [ctx]
      (let [ontology-id (create-ontology! ctx)
            result (create-source-concept! ctx ontology-id "thing/missing" nil)]
        (is (some? (::anom/category result))
            "the public command rejects a missing Minting revision")
        (is (nil? (ontology/get-concept-by-uri ctx ontology-id "thing/missing"))
            "a rejected mint leaves no projected Concept")))))

(deftest revision-from-another-ontology-cannot-mint-the-concept
  (testing "a direct pointer cannot escape the Concept's Ontology scope"
    (with-context [ctx]
      (let [revision-ontology (create-ontology! ctx)
            target-ontology (create-ontology! ctx)
            revision (record-model-spec! ctx revision-ontology "source-a" source-spec)
            result (create-source-concept! ctx target-ontology "thing/cross-scope"
                                           (:event-id revision))]
        (is (some? (::anom/category result))
            "a revision belonging to another Ontology is rejected")
        (is (nil? (ontology/get-concept-by-uri ctx target-ontology "thing/cross-scope"))
            "the invalid cross-scope mint lands no Concept")))))

(deftest revision-from-another-source-cannot-mint-the-concept
  (testing "the revision source must equal the source recorded in Concept provenance"
    (with-context [ctx]
      (let [ontology-id (create-ontology! ctx)
            revision (record-model-spec! ctx ontology-id "source-a" source-spec)
            result
            (ontology/create-concept!
             ctx ontology-id
             {:uri "thing/cross-source"
              :label "Thing"
              :description "A source-extracted thing."
              :scope :custom
              :provenance {:kind :source-extracted
                           :source-reference "source-b"}
              :minting-revision-id (:event-id revision)})]
        (is (some? (::anom/category result))
            "a revision belonging to another source is rejected")
        (is (nil? (ontology/get-concept-by-uri ctx ontology-id "thing/cross-source"))
            "the invalid cross-source mint lands no Concept")))))

(deftest later-model-spec-revision-does-not-repoint-an-existing-concept
  (testing "the Minting revision is immutable even after current advances"
    (with-context [ctx]
      (let [ontology-id (create-ontology! ctx)
            first-revision (record-model-spec! ctx ontology-id "source-a" source-spec)
            first-id (:event-id first-revision)
            result (create-source-concept! ctx ontology-id "thing/immutable" first-id)
            _ (is (nil? (::anom/category result)) (str "valid mint must succeed: " result))
            second-revision
            (record-model-spec! ctx ontology-id "source-a"
                                (update source-spec :entity-types conj
                                        {:type "Other" :kind "entity"
                                         :uri-keying-fields ["other id"]}))
            projected (ontology/get-concept-by-uri ctx ontology-id "thing/immutable")]
        (is (not= first-id (:event-id second-revision)) "the revision stream advanced")
        (is (= first-id (:minting-revision-id projected))
            "the Concept still points to the revision that minted it")))))
