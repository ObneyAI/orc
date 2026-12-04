(ns ai.obney.orc.ontology.r05d-consolidator-behavioral-inference-test
  "R05d — Consolidator behavioral inference + composes-into edge growth.

   Covers:
   - description-body schema accepts optional :behavioral-subtree-ids
   - maybe-hydrate-behavioral-subtree-ids parallel helper (sibling of
     maybe-hydrate-parent-tree-id): first-time, sticky, orphan
   - non-tree-fingerprint passthrough
   - recording a tree's description with inferred behavior ids states the
     composesInto links in the learning ontology
   - idempotency: re-recording the same inference doesn't duplicate"
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.commands]
            [clojure.test :refer [deftest testing is]]
            [malli.core :as m]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.interface.schemas :as ontology-schemas]
            [ai.obney.grain.schema-util.interface :as schema-util]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.schemas]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]))

;; =============================================================================
;; Test context helpers
;; =============================================================================

(defn- create-context []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/r05d-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
        tenant-id (random-uuid)]
    {:event-store event-store
     :cache cache
     :tenant-id tenant-id
     :event-pubsub ps
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-context [ctx]
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [es (:event-store ctx)] (es/stop es))
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f)
        (doseq [c (.listFiles f)] (.delete c))
        (.delete f)))))

(defmacro with-test-ctx [[sym] & body]
  `(let [~sym (create-context)]
     (try ~@body (finally (stop-context ~sym)))))

(defn- base-body []
  {:capabilities ["x"]
   :strengths []
   :weaknesses []
   :representative-uses ["x"]
   :avoid-when ["x"]
   :summary "x"
   :version 1
   :consolidated-from-event-count 1})


(deftest description-body-accepts-behavioral-subtree-ids
  (testing "validates with vector of UUIDs"
    (is (m/validate ontology-schemas/description-body
                    (assoc (base-body) :behavioral-subtree-ids [(random-uuid) (random-uuid)]))
        "UUID-vector :behavioral-subtree-ids accepted"))

  (testing "validates with vector of strings"
    (is (m/validate ontology-schemas/description-body
                    (assoc (base-body) :behavioral-subtree-ids ["seed:behavior:analysis"]))
        "String-vector :behavioral-subtree-ids accepted"))

  (testing "validates with mixed UUIDs and strings"
    (is (m/validate ontology-schemas/description-body
                    (assoc (base-body) :behavioral-subtree-ids [(random-uuid) "seed:behavior:x"]))
        "Mixed vector accepted"))

  (testing "legacy body (no :behavioral-subtree-ids) remains valid"
    (is (m/validate ontology-schemas/description-body (base-body))
        "Absence of :behavioral-subtree-ids is fine — additive only"))

  (testing "rejects non-vector :behavioral-subtree-ids"
    (is (not (m/validate ontology-schemas/description-body
                         (assoc (base-body) :behavioral-subtree-ids "single-string")))
        "Scalar :behavioral-subtree-ids is rejected (must be vector)"))

  (testing "rejects vector of wrong type"
    (is (not (m/validate ontology-schemas/description-body
                         (assoc (base-body) :behavioral-subtree-ids [42 99])))
        "Integer entries are rejected")))

;; =============================================================================
;; classify-behaviors stub
;; =============================================================================

(defn- behavior-candidate [target-id confidence reasoning]
  {:behavior-id target-id
   :confidence confidence
   :was-fresh-mint? false
   :reasoning reasoning
   :rerank-source :reranker})

(defn- fresh-mint-marker []
  {:behavior-id (random-uuid)
   :confidence 0.0
   :was-fresh-mint? true
   :reasoning "No candidate above threshold; minting fresh"
   :rerank-source nil})


(deftest hydrate-behavioral-first-time-stamps-top-n
  (testing "First-time tree-fingerprint: top-N behavior IDs assoc'd onto body"
    (let [target-id (random-uuid)
          b1 (random-uuid)
          b2 (random-uuid)
          calls (atom [])]
      (with-redefs [ontology/classify-behaviors
                    (fn [_ctx opts]
                      (swap! calls conj opts)
                      {:behaviors [(behavior-candidate b1 0.92 "analysis dominates")
                                   (behavior-candidate b2 0.85 "synthesis composes")]
                       :rerank-fallback? false})]
        (let [hydrate #'processors/maybe-hydrate-behavioral-subtree-ids
              result (hydrate {} :tree-fingerprint target-id nil (base-body))]
          (is (= [b1 b2] (:behavioral-subtree-ids result))
              "Top-N behavior IDs assoc'd onto the body, in classifier order")
          (is (= 1 (count @calls))
              "classify-behaviors called once for first-time consolidation")
          (let [opts (first @calls)]
            (is (= target-id (:structural-context opts))
                ":structural-context = the tree-class id being consolidated")
            (is (string? (:task-signature opts))
                "Task signature built from the body's summary + capabilities + uses")
            (is (number? (:threshold opts))
                "Threshold passed explicitly")))))))


(deftest hydrate-behavioral-sticky-on-subsequent-consolidation
  (testing "Existing :behavioral-subtree-ids preserved; classify-behaviors NOT called"
    (let [existing-ids [(random-uuid) (random-uuid)]
          target-id (random-uuid)
          current {:summary "prior" :version 1
                   :behavioral-subtree-ids existing-ids}
          new-body (assoc (base-body) :summary "v2" :version 2 :consolidated-from-event-count 8)
          calls (atom 0)]
      (with-redefs [ontology/classify-behaviors
                    (fn [& _]
                      (swap! calls inc)
                      (throw (ex-info "should not be called on sticky path" {})))]
        (let [hydrate #'processors/maybe-hydrate-behavioral-subtree-ids
              result (hydrate {} :tree-fingerprint target-id current new-body)]
          (is (zero? @calls)
              "classify-behaviors NOT called when current description already has :behavioral-subtree-ids")
          (is (= existing-ids (:behavioral-subtree-ids result))
              "Existing inferred IDs preserved onto the new body"))))))


(deftest hydrate-behavioral-orphan-omits-field-on-fresh-mint
  (testing "Fresh-mint marker → no :behavioral-subtree-ids on body"
    (let [target-id (random-uuid)]
      (with-redefs [ontology/classify-behaviors
                    (fn [& _]
                      {:behaviors [(fresh-mint-marker)]
                       :rerank-fallback? false})]
        (let [hydrate #'processors/maybe-hydrate-behavioral-subtree-ids
              result (hydrate {} :tree-fingerprint target-id nil (base-body))]
          (is (not (contains? result :behavioral-subtree-ids))
              "Orphan path: no :behavioral-subtree-ids field on body"))))))


(deftest hydrate-behavioral-passthrough-for-non-tree-fingerprint
  (let [calls (atom 0)]
    (with-redefs [ontology/classify-behaviors
                  (fn [& _]
                    (swap! calls inc)
                    (throw (ex-info "should not be called for non-tree-fingerprint" {})))]
      (let [hydrate #'processors/maybe-hydrate-behavioral-subtree-ids]

        (testing "node-type target passes through unchanged"
          (let [result (hydrate {} :node-type :llm nil (base-body))]
            (is (= (base-body) result)
                "Node-type body unchanged")))

        (testing "node-instance target passes through unchanged"
          (let [result (hydrate {} :node-instance [(random-uuid) (random-uuid)]
                                nil (base-body))]
            (is (= (base-body) result)
                "Node-instance body unchanged")))

        (testing "classify-behaviors NOT called for either"
          (is (zero? @calls)
              "Helper skips classify-behaviors for non-tree-fingerprint granularities"))))))

;; =============================================================================
;; Helpers for edge-growth tests
;; =============================================================================

(defn- record-shell-description!
  "Record the shell's tree-fingerprint description with the behavior ids the consolidator
   inferred for it. The seed's graph metadata states the shell's learning-ontology links."
  [ctx shell-id behavior-ids]
  (ontology/record-seed! ctx :tree-fingerprint
                         {:target-id shell-id
                          :body (cond-> (base-body)
                                  (some? behavior-ids) (assoc :behavioral-subtree-ids behavior-ids))}))

(defn- restate-shell-behaviors!
  "State again the behavior ids the consolidator inferred for the shell, as the shell's
   graph metadata."
  [ctx shell-id behavior-ids]
  (cp/process-command
    (assoc ctx :command
           {:command/name :living-description/set-target-metadata
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :granularity :tree-fingerprint
            :target-identifier shell-id
            :metadata {:behavioral-subtree-ids behavior-ids}})))

(defn- composes-links
  "The [behavior shell] pairs the learning ontology states as composesInto."
  [ctx]
  (into #{} (comp (filter #(= learning/composes-into-property (:predicate %)))
                  (map (juxt :source-uri :target-uri)))
        (lib/get-relationships ctx learning/learning-ontology-id)))

(defn- behavior-uri [id] (logic/learning-target-uri :tree-fingerprint id))
(defn- shell-uri [id] (logic/learning-target-uri :tree-fingerprint id))


(deftest recording-inferred-behaviors-creates-composes-into-links
  (with-test-ctx [ctx]
    (let [shell-id (random-uuid)
          behavior-id-1 (random-uuid)
          behavior-id-2 (random-uuid)]
      (testing "before recording: no composes-into links"
        (is (empty? (composes-links ctx))))

      (record-shell-description! ctx shell-id [behavior-id-1 behavior-id-2])

      (let [links (composes-links ctx)]
        (testing "behavior 1 composes into the shell"
          (is (contains? links [(behavior-uri behavior-id-1) (shell-uri shell-id)])
              "Link stated"))
        (testing "behavior 2 composes into the shell"
          (is (contains? links [(behavior-uri behavior-id-2) (shell-uri shell-id)])
              "Link stated"))
        (testing "the shell's composedOf reverse links contain both behaviors"
          (is (= #{(behavior-uri behavior-id-1) (behavior-uri behavior-id-2)}
                 (into #{} (comp (filter #(and (= learning/composed-of-property (:predicate %))
                                               (= (shell-uri shell-id) (:source-uri %))))
                                 (map :target-uri))
                       (lib/get-relationships ctx learning/learning-ontology-id)))))))))


(deftest recording-inferred-behaviors-is-idempotent-on-rerun
  (with-test-ctx [ctx]
    (let [shell-id (random-uuid)
          behavior-id (random-uuid)]
      (record-shell-description! ctx shell-id [behavior-id])
      (let [after-first (composes-links ctx)]
        (restate-shell-behaviors! ctx shell-id [behavior-id])
        (testing "one link after the first recording"
          (is (= #{[(behavior-uri behavior-id) (shell-uri shell-id)]} after-first)))
        (testing "re-recording the same inference adds no link"
          (is (= after-first (composes-links ctx))
              "Re-recording the same input doesn't add duplicate links"))))))


(deftest recording-without-inferred-behaviors-creates-no-links
  (with-test-ctx [ctx]
    (let [shell-id (random-uuid)]
      (record-shell-description! ctx shell-id nil)
      (record-shell-description! ctx shell-id [])
      (testing "no composes-into or composedOf links after nil/empty inference"
        (is (empty? (composes-links ctx))
            "No links created for nil/empty input")))))
