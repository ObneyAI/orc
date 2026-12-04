(ns ai.obney.orc.ontology.ik1-model-spec-revision-test
  "IK-1 — Model-spec revision persistence (component-ADR-0002).

   The Model-spec decided every entity type, Identity keying scheme and Declared
   grain for a source — and is written NOWHERE. Not an event, not a read model,
   not a query. So an operator cannot ask 'under what contract was this concept
   minted?' without re-running the LLM and hoping it decides the same way, and
   Carry-forward has no prior to carry.

   Persist it as an append-only revision per (ontology, source): a projection
   holding the CURRENT revision plus the full chronological history. A
   side-channel that CHANGES NO DECISION — it records what the Model already
   chose.

   PROTOTYPE FINDINGS (binding, verified against the real implementation):
     - The Declared grain is NOT stored separately. An entity-type declaration
       carries type + kind + keying, and for kind = observation the keying IS the
       Grain-tuple. The grain is READ from the persisted spec.
     - Persist AS AUTHORED: normalization round-trips a realistic spec with
       entity-type count and keying preserved verbatim.
     - Caps bound the NUMBER OF ENTITY-TYPE ENTRIES, not bytes (a realistic spec
       is ~410 bytes; a pathological 50-type x 8-key spec ~6.4 KB).

   Structure follows `s14_orsd_spec_storage_test` exactly — the same in-memory
   context so the Grain command-processor's pre-handler Malli gate fires through
   `cp/process-command`, and the same command -> event -> projection round-trip.

   RED BY DESIGN: `:ontology/record-model-spec`, its event, its projection and
   the public-interface accessors do not exist yet. These tests are the contract;
   do not weaken them to make them pass."
  (:require [clojure.test :refer [deftest testing is]]
            ;; Schema registration — required so the command-processor's
            ;; pre-handler Malli gate and the event-store's append-time
            ;; validation see the new schemas.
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

;; =============================================================================
;; Test context — the s14 in-memory pattern, so the Malli command gate fires.
;; =============================================================================

(defn- create-context []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/ik1-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"}))]
    ;; :tenant-id is REQUIRED by Grain's ::append-args — omitting it makes every
    ;; command die at append with ::anom/incorrect, so the handler is never judged.
    {:event-store event-store :event-pubsub ps :cache cache
     :tenant-id (random-uuid)}))

(defmacro ^:private with-ctx [[binding] & body]
  `(let [~binding (create-context)]
     ~@body))

(defn- record-model-spec! [ctx ontology-id source-id specification]
  (cp/process-command
   (assoc ctx :command
          {:command/name :ontology/record-model-spec
           :command/id (random-uuid)
           :command/timestamp (time/now)
           :ontology-id ontology-id
           :source-id source-id
           :body specification})))

;; =============================================================================
;; Fixtures — generic names only (domain-agnostic).
;; =============================================================================

(def ^:private authored-spec
  "What the Model authored: one entity, one Observation whose keying IS its
   Grain-tuple, plus edges and linking keys."
  {:entity-types
   [{:type "Thing" :kind "entity" :uri-keying-fields ["thing id"]}
    {:type "ThingOutcome" :kind "observation"
     :uri-keying-fields ["thing id" "period"]
     :grain-strategy "canonical-row-filter"}]
   :edges [{:source-type "Thing" :target-type "ThingOutcome" :predicate "reports"}]
   :linking-keys ["thing id"]})

(def ^:private revised-spec
  (update authored-spec :entity-types conj
          {:type "Container" :kind "entity" :uri-keying-fields ["container code"]}))

;; =============================================================================
;; obligation: rule-success.RecordModelSpecRevision
;;             rule-entity-creation.RecordModelSpecRevision.1
;;             entity-fields.ModelSpecRevision
;; =============================================================================

(deftest record-model-spec-emits-event-and-projects-current
  (testing "the command emits ONE event and the projection carries the spec as
            current; read back through the PUBLIC INTERFACE, never a return value"
    (with-ctx [ctx]
      (let [ontology-id (random-uuid)
            result (record-model-spec! ctx ontology-id "source-a" authored-spec)]
        (is (not (some? (::anom/category result)))
            (str "well-formed spec must be accepted — got " (::anom/category result)
                 " : " (::anom/message result)))
        (let [events (:command-result/events result)]
          (is (= 1 (count events)) "exactly one event per command")
          (is (= :ontology/model-spec-recorded (:event/type (first events)))))
        (let [current (ontology/get-current-model-spec ctx ontology-id "source-a")]
          (is (some? current) "a revision exists after recording")
          (is (= authored-spec (:body current))
              "the spec is persisted AS AUTHORED — verbatim, never rewritten"))))))

(deftest revisions-are-append-only-with-full-history
  (testing "recording twice APPENDS: current advances, the earlier revision
            remains readable, and the event store carries TWO distinct events —
            not one mutated payload"
    (with-ctx [ctx]
      (let [ontology-id (random-uuid)]
        (record-model-spec! ctx ontology-id "source-a" authored-spec)
        (record-model-spec! ctx ontology-id "source-a" revised-spec)
        (let [current (ontology/get-current-model-spec ctx ontology-id "source-a")
              history (ontology/get-model-spec-history ctx ontology-id "source-a")
              stored  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))]
          (is (= revised-spec (:body current)) "current is the latest revision")
          (is (= 2 (count history)) "both revisions retained")
          (is (= [authored-spec revised-spec] (mapv :body history))
              "history is chronological, earliest first")
          (is (= 2 (count (filter #(= :ontology/model-spec-recorded (:event/type %)) stored)))
              "two distinct events landed — history is real, not overwritten"))))))

(deftest revisions-are-scoped-per-source
  (testing "two sources in one ontology hold independent revision streams — a
            second source must never read the first source's contract"
    (with-ctx [ctx]
      (let [ontology-id (random-uuid)]
        (record-model-spec! ctx ontology-id "source-a" authored-spec)
        (record-model-spec! ctx ontology-id "source-b" revised-spec)
        (is (= authored-spec (:body (ontology/get-current-model-spec ctx ontology-id "source-a"))))
        (is (= revised-spec (:body (ontology/get-current-model-spec ctx ontology-id "source-b"))))))))

(deftest unrecorded-source-returns-nil-not-an-empty-spec
  (testing "a source with no revision returns nil — not an empty spec, which a
            later Carry-forward pass could misread as 'the Model declared nothing'"
    (with-ctx [ctx]
      (is (nil? (ontology/get-current-model-spec ctx (random-uuid) "never-recorded"))))))

;; =============================================================================
;; obligation: entity-fields.DeclaredGrain, value-equality.DeclaredGrain
;; =============================================================================

(deftest declared-grain-is-read-from-the-persisted-spec
  (testing "an Observation's Declared grain is RECOVERABLE from the persisted
            revision — its keying IS the Grain-tuple. This is the point of the
            slice: the grain becomes a durable fact, not an LLM re-roll"
    (with-ctx [ctx]
      (let [ontology-id (random-uuid)]
        (record-model-spec! ctx ontology-id "source-a" authored-spec)
        (is (= ["thing id" "period"]
               (vec (ontology/get-declared-grain ctx ontology-id "source-a" "ThingOutcome")))
            "the Grain-tuple, read from the store, no LLM involved")
        (is (nil? (ontology/get-declared-grain ctx ontology-id "source-a" "Thing"))
            "an entity has no Declared grain — only Observations do")))))

;; =============================================================================
;; Schema gate + honest bounding
;; =============================================================================

(deftest malformed-body-is-rejected-loudly-and-lands-no-event
  (testing "a garbage body is rejected by the command schema BEFORE the handler
            runs, with the standard anomaly shape — and nothing lands"
    (with-ctx [ctx]
      (let [ontology-id (random-uuid)
            result (record-model-spec! ctx ontology-id "source-a" "not-a-spec")]
        (is (= ::anom/incorrect (::anom/category result))
            "schema-rejected commands carry the standard anomaly category")
        (is (empty? (filter #(= :ontology/model-spec-recorded (:event/type %))
                            (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))))
            "no event landed")
        (is (nil? (ontology/get-current-model-spec ctx ontology-id "source-a"))
            "no projection state mutated")))))

(deftest entity-type-cap-drops-are-surfaced-never-silent
  (testing "a pathological spec is bounded by ENTITY-TYPE COUNT (the prototype
            measured bytes as a non-risk), and a bound that fires reports how many
            entries were dropped — honest surface, never silent truncation"
    (with-ctx [ctx]
      (let [ontology-id (random-uuid)
            cap ontology/max-persisted-entity-types
            huge {:entity-types (vec (for [i (range (* 3 cap))]
                                       {:type (str "Type" i) :kind "entity"
                                        :uri-keying-fields ["id"]}))}]
        (record-model-spec! ctx ontology-id "source-a" huge)
        (let [current (ontology/get-current-model-spec ctx ontology-id "source-a")]
          (is (= cap (count (:entity-types (:body current))))
              "the persisted body is bounded")
          (is (= (* 2 cap) (:entity-types-truncated current))
              "the DROPPED COUNT is surfaced on the revision"))))))
