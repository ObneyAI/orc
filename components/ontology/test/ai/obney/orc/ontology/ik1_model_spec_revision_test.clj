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
  (let [owned (volatile! {cache-dir-key (str "/tmp/ik1-test-" (random-uuid))})]
    (try
      (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
            _ (vswap! owned assoc :event-pubsub ps)
            event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
            _ (vswap! owned assoc :event-store event-store)
            cache (kv/start (lmdb/->KV-Store-LMDB
                             {:storage-dir (cache-dir-key @owned) :db-name "test"}))]
        ;; HARNESS FIX (IK-1, reported): the propagated fixture omitted
        ;; `:tenant-id`, which the Grain event-store's append-args schema
        ;; REQUIRES as a :uuid. Fixture completion only: NO assertion changed.
        (vswap! owned assoc :cache cache :tenant-id (random-uuid))
        @owned)
      (catch Throwable t
        (try
          (stop-context! @owned)
          (catch Throwable cleanup-failure
            (.addSuppressed t cleanup-failure)))
        (throw t)))))

(defmacro ^:private with-ctx [[binding] & body]
  `(let [~binding (create-context)]
     (try
       ~@body
       (finally
         (stop-context! ~binding)))))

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
              ;; HARNESS FIX (IK-1, reported): `es/read` REQUIRES :tenant-id
              ;; (::single-read-args). Called with `{}` it returned an anomaly
              ;; MAP, which `into []` turned into map-entries — so the filter
              ;; below counted 0 no matter what landed. Call fixed; assertion
              ;; unchanged.
              stored  (into [] (es/read (:event-store ctx)
                                        {:tenant-id (:tenant-id ctx)}))]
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
        ;; HARNESS FIX (IK-1, reported): same `es/read` :tenant-id omission as
        ;; above. Here it made the assertion VACUOUS — the anomaly map filtered
        ;; to empty whether or not an event had landed. Now it is a real check.
        (is (empty? (filter #(= :ontology/model-spec-recorded (:event/type %))
                            (into [] (es/read (:event-store ctx)
                                              {:tenant-id (:tenant-id ctx)}))))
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

;; =============================================================================
;; HAND-AUTHORED cycles (IK-1) — everything below this line was written during
;; implementation, not propagated. The propagated contract above is unchanged
;; except for two documented FIXTURE fixes (`:tenant-id`), no assertion touched.
;; =============================================================================

(deftest a-spec-declaring-no-entity-types-is-legal-and-persisted-as-authored
  (testing "the Model may accept a source without declaring an entity type. That
            is a real contract — 'nothing was modelled here' — and must be
            recorded as authored, with no defaulted-empty artefacts and no
            truncation flag"
    (with-ctx [ctx]
      (let [ontology-id (random-uuid)
            no-types {:linking-keys ["shared code"]}
            result (record-model-spec! ctx ontology-id "source-a" no-types)]
        (is (not (some? (::anom/category result)))
            (str "a spec with no entity types must be accepted — got "
                 (::anom/category result) " : " (::anom/message result)))
        (let [current (ontology/get-current-model-spec ctx ontology-id "source-a")]
          (is (= no-types (:body current))
              "persisted verbatim — :entity-types stays ABSENT, never defaulted to []")
          (is (not (contains? (:body current) :entity-types))
              "absent stays absent")
          (is (nil? (:entity-types-truncated current))
              "no bound fired, so no dropped-count is surfaced")
          (is (nil? (ontology/get-declared-grain ctx ontology-id "source-a" "Anything"))
              "no declaration, so no Declared grain — nil, never an empty tuple"))))))

(deftest a-nil-source-id-is-rejected-and-lands-no-event
  (testing "a revision that cannot say WHICH source's contract it records is not
            a revision. The command gate rejects a nil source-id before the
            handler runs, rather than landing an unattributable event"
    (with-ctx [ctx]
      (let [ontology-id (random-uuid)
            result (record-model-spec! ctx ontology-id nil authored-spec)]
        (is (= ::anom/incorrect (::anom/category result))
            "nil source-id is a schema rejection, not a silent accept")
        (is (empty? (filter #(= :ontology/model-spec-recorded (:event/type %))
                            (into [] (es/read (:event-store ctx)
                                              {:tenant-id (:tenant-id ctx)}))))
            "no event landed")))))

(deftest recording-the-identical-spec-twice-appends-a-second-revision
  (testing "re-recording an UNCHANGED spec is a SECOND REVISION, not a no-op.
            The spec's rule creates a revision on every acceptance, and the
            timeline 'the Model re-derived this contract and reached the same
            answer' is itself the fact IK-1 exists to preserve. Suppressing on
            equality would also force this append-only side-channel to READ the
            projection and decide — a read-check-act shape that multi-fires"
    (with-ctx [ctx]
      (let [ontology-id (random-uuid)]
        (record-model-spec! ctx ontology-id "source-a" authored-spec)
        (record-model-spec! ctx ontology-id "source-a" authored-spec)
        (let [history (ontology/get-model-spec-history ctx ontology-id "source-a")]
          (is (= 2 (count history)) "two revisions, not one")
          (is (= [authored-spec authored-spec] (mapv :body history))
              "both carry the identical body")
          (is (apply distinct? (map :event-id history))
              "they are DISTINCT events — two acceptances, not one replayed")
          (is (= authored-spec
                 (:body (ontology/get-current-model-spec ctx ontology-id "source-a")))
              "current is unchanged in content"))))))

(deftest the-cap-does-not-fire-at-exactly-the-bound
  (testing "boundary — a spec carrying EXACTLY the cap is persisted whole with no
            dropped-count. The bound must not shave the last entry off a spec it
            was never meant to touch"
    (with-ctx [ctx]
      (let [ontology-id (random-uuid)
            cap ontology/max-persisted-entity-types
            at-bound {:entity-types (vec (for [i (range cap)]
                                           {:type (str "Type" i) :kind "entity"
                                            :uri-keying-fields ["id"]}))}]
        (record-model-spec! ctx ontology-id "source-a" at-bound)
        (let [current (ontology/get-current-model-spec ctx ontology-id "source-a")]
          (is (= at-bound (:body current)) "persisted whole")
          (is (nil? (:entity-types-truncated current))
              "no dropped-count when nothing was dropped"))))))

(deftest an-unknown-top-level-key-is-rejected-by-the-closed-body
  (testing "the body is CLOSED over the Model-spec's contract keys — a stray
            top-level key is rejected loudly rather than persisted as silent
            garbage inside the contract an operator will later trust"
    (with-ctx [ctx]
      (let [ontology-id (random-uuid)
            result (record-model-spec! ctx ontology-id "source-a"
                                       (assoc authored-spec :not-a-contract-key "x"))]
        (is (= ::anom/incorrect (::anom/category result))
            "unknown top-level key is a schema rejection")
        (is (nil? (ontology/get-current-model-spec ctx ontology-id "source-a"))
            "no projection state mutated")))))

(deftest a-truncated-revision-keeps-its-dropped-count-in-history
  (testing "the dropped-count is a property of the REVISION, not of the current
            pointer — a forensic reading history must still see that this
            particular revision was bounded"
    (with-ctx [ctx]
      (let [ontology-id (random-uuid)
            cap ontology/max-persisted-entity-types
            huge {:entity-types (vec (for [i (range (inc cap))]
                                       {:type (str "Type" i) :kind "entity"
                                        :uri-keying-fields ["id"]}))}]
        (record-model-spec! ctx ontology-id "source-a" huge)
        (record-model-spec! ctx ontology-id "source-a" authored-spec)
        (let [history (ontology/get-model-spec-history ctx ontology-id "source-a")]
          (is (= 1 (:entity-types-truncated (first history)))
              "the bounded revision still reports its dropped count in history")
          (is (nil? (:entity-types-truncated (second history)))
              "the later, unbounded revision carries no dropped count"))))))

(deftest a-revision-names-the-revision-it-supersedes
  (testing "the revision chain is walkable from the store: each revision points
            at the one it replaced, and the FIRST supersedes nothing. Without it
            'which contract did this one replace?' is only inferable from list
            position, which a partial read cannot see"
    (with-ctx [ctx]
      (let [ontology-id (random-uuid)]
        (record-model-spec! ctx ontology-id "source-a" authored-spec)
        (record-model-spec! ctx ontology-id "source-a" revised-spec)
        (let [[first-rev second-rev]
              (ontology/get-model-spec-history ctx ontology-id "source-a")]
          (is (every? some? (map :recorded-at [first-rev second-rev]))
              "every revision is stamped with WHEN it was recorded")
          (is (apply distinct? (map :event-id [first-rev second-rev]))
              "and identified by its own event")
          (is (nil? (:supersedes first-rev))
              "the first revision supersedes nothing — absent, not a self-reference")
          (is (= (:event-id first-rev) (:supersedes second-rev))
              "the second names the first")
          (is (= (:supersedes second-rev)
                 (:supersedes (ontology/get-current-model-spec
                               ctx ontology-id "source-a")))
              "current carries the same back-pointer as its history entry"))))))

(deftest a-second-source-starts-its-own-chain
  (testing "supersedes is scoped per (ontology, source) — a source's first
            revision must never point at another source's revision"
    (with-ctx [ctx]
      (let [ontology-id (random-uuid)]
        (record-model-spec! ctx ontology-id "source-a" authored-spec)
        (record-model-spec! ctx ontology-id "source-b" revised-spec)
        (is (nil? (:supersedes (ontology/get-current-model-spec
                                ctx ontology-id "source-b")))
            "source-b's first revision supersedes nothing")))))

(deftest two-revisions-declaring-the-same-grain-compare-equal
  (testing "a Declared grain is a VALUE: two revisions (in different ontologies
            and sources) that declare the same Grain-tuple must read back equal,
            so a downstream comparison can be a plain = and not a bespoke matcher"
    (with-ctx [ctx]
      (let [ontology-a (random-uuid)
            ontology-b (random-uuid)]
        (record-model-spec! ctx ontology-a "source-a" authored-spec)
        (record-model-spec! ctx ontology-b "source-z" authored-spec)
        (let [grain-a (ontology/get-declared-grain ctx ontology-a "source-a" "ThingOutcome")
              grain-b (ontology/get-declared-grain ctx ontology-b "source-z" "ThingOutcome")]
          (is (= grain-a grain-b)
              "same declaration, same grain value")
          (is (= ["thing id" "period"] grain-a)
              "and it is the declared tuple, in declaration order")
          (is (not= grain-a (ontology/get-declared-grain
                             ctx ontology-a "source-a" "Thing"))
              "a different declaration does NOT compare equal"))))))
