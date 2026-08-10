(ns ai.obney.orc.ontology.malformed-draft-accounting-test
  "Malformed-draft LOUD ACCOUNTING in `compile-discovery-source!`.

   The old semantics threw on the FIRST malformed draft, aborting the ENTIRE
   source landing — witnessed live: a 256,410-draft extraction landed ZERO
   concepts because one draft was malformed. The new semantics partition:
   valid drafts land exactly as before; malformed drafts are EXCLUDED,
   COUNTED, and SAMPLED (up to 3 raw drafts, pr-str-truncated) in the
   provenance — never a silent drop, never a whole-source abort.

   Tracers (each through the PUBLIC `compile-discovery-source!` seam,
   asserted via the concepts PROJECTION read-back + provenance):
     1. One concept draft missing :label among N valid → the N valid land,
        provenance carries :malformed-concepts-skipped 1 + a sample.
     2. One relationship draft missing :predicate → valid relationships
        land, :malformed-relationships-skipped 1.
     3. EVERY draft malformed → completes (no throw) with zero landings and
        counts equal to totals."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]))

;; ===========================================================================
;; Test context (mirrors the mt4 / v18 / s18 harness)
;; ===========================================================================

(defn- make-ctx []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        dir (str "/tmp/malformed-draft-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir dir :db-name "test"}))]
    {:event-store store
     :cache cache
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     :event-pubsub ps
     ::cache-dir dir}))

(defn- stop-ctx [ctx]
  (rmp/l1-clear!)
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [s (:event-store ctx)] (es/stop s))
  (when-let [d (::cache-dir ctx)]
    (let [f (java.io.File. d)]
      (when (.exists f)
        (doseq [c (.listFiles f)] (.delete c))
        (.delete f)))))

(defmacro with-ctx [[sym] & body]
  `(let [~sym (make-ctx)]
     (try ~@body (finally (stop-ctx ~sym)))))

(defn- concepts-by-uri [ctx oid]
  (into {} (map (juxt :uri identity))
        (filter #(= oid (:ontology-id %)) (rm/get-concepts ctx {}))))

(defn- create-test-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "Malformed draft fixture " (random-uuid))
         :scope :custom})))

(defn- land! [ctx oid concepts relationships]
  (ontology/compile-discovery-source!
   ctx oid {:status :emitted-drafts
            :emitted-concepts concepts
            :emitted-relationships relationships
            :emitted-axioms []
            :rlm-trace []}))

;; ===========================================================================
;; Tracer 1 — a malformed CONCEPT draft is skipped + counted + sampled,
;; while the valid drafts still land (no whole-source abort).
;; ===========================================================================

(deftest malformed-concept-draft-is-skipped-counted-and-sampled
  (testing "One draft missing :label among two valid ones: the source landing
            COMPLETES, both valid concepts land, and the provenance carries
            :malformed-concepts-skipped 1 plus a non-empty :malformed-samples
            (the raw offending draft, pr-str form)."
    (with-ctx [ctx]
      (let [oid (create-test-ontology! ctx)
            stub (land! ctx oid
                        [{:uri "ent/1" :label "Alpha Entity" :description "Alpha fixture" :scope :custom
                          :attributes {:code "1"}}
                         ;; malformed: no :label and no :name/:title synonym
                         {:uri "ent/broken" :scope :custom
                          :attributes {:code "?"}}
                         {:uri "ent/2" :label "Beta Entity" :description "Beta fixture" :scope :custom
                          :attributes {:code "2"}}]
                        [])
            prov (:discovery-provenance stub)
            by-uri (concepts-by-uri ctx oid)]
        ;; the two VALID drafts landed (projection read-back, not just counters)
        (is (= 2 (count by-uri)) "both valid drafts landed")
        (is (= "Alpha Entity" (:label (get by-uri "ent/1"))))
        (is (= "Beta Entity" (:label (get by-uri "ent/2"))))
        (is (nil? (get by-uri "ent/broken")) "the malformed draft did NOT land")
        (is (= 2 (:concepts-emitted prov)))
        ;; the malformed draft is COUNTED + SAMPLED — never silently dropped
        (is (= 1 (:malformed-concepts-skipped prov)))
        (is (= 0 (:malformed-relationships-skipped prov)))
        (is (vector? (:malformed-samples prov)) ":malformed-samples present")
        (is (= 1 (count (:malformed-samples prov))))
        (is (string? (first (:malformed-samples prov))))
        (is (re-find #"ent/broken" (first (:malformed-samples prov)))
            "the sample carries the offending raw draft")))))

;; ===========================================================================
;; Tracer 2 — a malformed RELATIONSHIP draft is skipped + counted, while the
;; valid relationship still lands.
;; ===========================================================================

(deftest malformed-relationship-draft-is-skipped-and-counted
  (testing "One relationship draft missing :predicate (and every predicate
            synonym) among one valid: the landing COMPLETES, the valid
            relationship lands, and provenance carries
            :malformed-relationships-skipped 1 + a sample."
    (with-ctx [ctx]
      (let [oid (create-test-ontology! ctx)
            stub (land! ctx oid
                        [{:uri "ent/1" :label "Alpha Entity" :description "Alpha fixture" :scope :custom}
                         {:uri "ent/2" :label "Beta Entity" :description "Beta fixture" :scope :custom}]
                        [{:source-uri "ent/1" :target-uri "ent/2"
                          :predicate "relates-to"}
                         ;; malformed: no :predicate, no :via/:type/:relation
                         {:source-uri "ent/1" :target-uri "ent/2"}])
            prov (:discovery-provenance stub)
            rels (filter #(= oid (:ontology-id %)) (rm/get-relationships ctx))]
        ;; the VALID relationship landed (projection read-back)
        (is (= 1 (count rels)) "exactly the one valid relationship landed")
        (is (= "relates-to" (:predicate (first rels))))
        (is (= 1 (:relationships-emitted prov)))
        ;; the malformed one is COUNTED + SAMPLED
        (is (= 1 (:malformed-relationships-skipped prov)))
        (is (= 0 (:malformed-concepts-skipped prov)))
        (is (= 1 (count (:malformed-samples prov))))
        (is (re-find #":source-uri" (first (:malformed-samples prov)))
            "the sample carries the offending raw relationship draft")))))

;; ===========================================================================
;; Tracer 3 — EVERY draft malformed: complete (no throw) with ZERO landings,
;; counts equal to totals, samples capped at 3.
;; ===========================================================================

(deftest all-malformed-drafts-complete-with-zero-landings-and-loud-counts
  (testing "A source whose every draft is malformed (the live 256k-draft
            zero-landing shape) COMPLETES: zero concepts/relationships land,
            the skip counts equal the totals, and the samples cap at 3."
    (with-ctx [ctx]
      (let [oid (create-test-ontology! ctx)
            stub (land! ctx oid
                        [{:uri "ent/a" :scope :custom}          ; no :label
                         {:uri "ent/b" :scope :custom}          ; no :label
                         {:label "No URI" :scope :custom}       ; no :uri
                         "not-even-a-map"]                      ; not a map
                        [{:source-uri "ent/a" :target-uri "ent/b"} ; no :predicate
                         {:predicate "relates-to"}])               ; no endpoints
            prov (:discovery-provenance stub)]
        ;; zero landings, via the projection — not just counters
        (is (empty? (concepts-by-uri ctx oid)) "no concept landed")
        (is (empty? (filter #(= oid (:ontology-id %)) (rm/get-relationships ctx)))
            "no relationship landed")
        (is (= 0 (:concepts-emitted prov)))
        (is (= 0 (:relationships-emitted prov)))
        ;; counts equal totals — nothing silently vanished
        (is (= 4 (:malformed-concepts-skipped prov)))
        (is (= 2 (:malformed-relationships-skipped prov)))
        ;; samples are capped at 3 raw drafts
        (is (= 3 (count (:malformed-samples prov))))
        (is (every? string? (:malformed-samples prov)))))))

;; ===========================================================================
;; Guard — a fully-valid landing carries ZERO counts and NO :malformed-samples
;; key (present only when non-zero).
;; ===========================================================================

(deftest clean-landing-has-zero-counts-and-no-samples-key
  (testing "When every draft is valid the counters read 0 and the
            :malformed-samples key is ABSENT."
    (with-ctx [ctx]
      (let [oid (create-test-ontology! ctx)
            stub (land! ctx oid
                        [{:uri "ent/1" :label "Alpha Entity" :description "Alpha fixture" :scope :custom}]
                        [])
            prov (:discovery-provenance stub)]
        (is (= 1 (:concepts-emitted prov)))
        (is (= 0 (:malformed-concepts-skipped prov)))
        (is (= 0 (:malformed-relationships-skipped prov)))
        (is (not (contains? prov :malformed-samples))
            ":malformed-samples present only when non-zero")))))
