(ns ai.obney.orc.ontology.ref1-source-refusal-events-test
  "REF-1 — a source refusal is a RECORDED FACT, not a return value.

   Four refusal reasons now share one seam (`delegate-model-extract!`): the grain
   floor, a keying disagreement, a landed-keying re-key, and an empty extraction.
   All four surface their reason on the RETURNED RESULT and emit NO event. So a
   store where a source died says only that nothing landed — never why.

   Measured three times in one session: diagnosing a failed pseo build required
   reconstructing the cause from SHEET-layer node-execution events, because the
   ontology layer's own reason was written nowhere. The iso harness printed
   `status` and discarded `:error` entirely.

   This is the same discipline the reconcile cascade already pays: equivalence
   events carry their deciding tier and evidence so forensics READ rather than
   replay. The refusal is the one decision in this arc that does not.

   THE INVARIANT IS THE POINT: a source whose outcome is `failed` MUST have a
   recorded refusal. A failed pass with no refusal is an unreadable failure.

   Asserted through the PROJECTION — never a return value, never a byte-regex.

   RED BY DESIGN: `:ontology/source-refused`, its projection and the public
   accessors do not exist yet. These tests are the contract; do not weaken them."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]))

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
  (let [owned (volatile! {cache-dir-key (str "/tmp/ref1-test-" (random-uuid))})]
    (try
      (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
            _ (vswap! owned assoc :event-pubsub ps)
            event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
            _ (vswap! owned assoc :event-store event-store)
            cache (kv/start (lmdb/->KV-Store-LMDB
                             {:storage-dir (cache-dir-key @owned) :db-name "test"}))]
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

;; ---------------------------------------------------------------------------
;; Fixtures — generic names only (domain-agnostic).
;; ---------------------------------------------------------------------------

(def ^:private vocabulary
  {:canonical-entity-types [{:type "Thing" :uri-keying-fields ["thing id"]}]})

(def ^:private conforming-spec
  {:entity-types [{:type "Thing" :kind "entity" :uri-keying-fields ["thing id"]}]})

(def ^:private disagreeing-spec
  {:entity-types [{:type "Thing" :kind "entity" :uri-keying-fields ["thing code"]}]})

(defn- fake-delegate [spec drafts]
  (fn [_ctx _opts]
    {:status :success
     :tick-id (random-uuid)
     :outputs {:model-spec spec :candidate-axioms {:axioms []}
               :concept-drafts drafts :relationship-drafts []
               :extraction-report {}}}))

(defn- run-mx [ctx ontology-id spec drafts extra]
  (ce/delegate-model-extract!
   ctx (merge {:source {:type :excel :path "/tmp/x.xlsx"} :goal "g" :profile {}
               :ontology-id ontology-id
               :vocabulary vocabulary
               :pipeline-sheet-id :unused
               :delegate-fn (fake-delegate spec drafts)}
              extra)))

;; ---------------------------------------------------------------------------
;; obligation: rule-success.RecordSourceRefusal
;;             rule-entity-creation.RecordSourceRefusal.1
;;             entity-fields.SourceRefusal
;; ---------------------------------------------------------------------------

(deftest a-keying-disagreement-is-recorded-as-a-refusal
  (testing "the refusal is read back FROM THE PROJECTION — the reason must survive
            the run, not live only on the returned map"
    (with-context [ctx]
      (let [oid (random-uuid)]
        (run-mx ctx oid disagreeing-spec [{:uri "thing/1"}] nil)
        (let [refusals (ontology/get-source-refusals ctx oid)]
          (is (= 1 (count refusals)) "exactly one refusal recorded")
          (is (= :keying-disagreement (:reason (first refusals)))
              "and it names WHICH of the four reasons refused the source"))))))

(deftest an-empty-extraction-is-recorded-as-a-refusal
  (testing "every refusal reason records — not just the keying one. Four siblings
            share this seam and a forensic must not have blind spots"
    (with-context [ctx]
      (let [oid (random-uuid)]
        (run-mx ctx oid conforming-spec [] nil)
        (let [refusals (ontology/get-source-refusals ctx oid)]
          (is (= 1 (count refusals)))
          (is (= :empty-extraction (:reason (first refusals)))))))))

(deftest a-landed-rekey-is-recorded-as-a-refusal
  (testing "the landed-keying refusal records too"
    (with-context [ctx]
      (let [oid (random-uuid)]
        (run-mx ctx oid disagreeing-spec [{:uri "thing/1"}]
                {:landed-model-spec conforming-spec :landed-types #{"Thing"}})
        (let [refusals (ontology/get-source-refusals ctx oid)]
          (is (seq refusals) "a refusal was recorded")
          (is (contains? #{:landed-keying-immutable :keying-disagreement}
                         (:reason (first refusals)))
              "recorded under a landed/keying reason — the gate decides precedence"))))))

;; obligation: entity-fields.RefusalEvidence, value-equality.RefusalEvidence
(deftest the-refusal-carries-the-deciding-evidence
  (testing "the recorded refusal EXPLAINS ITSELF — a reader must not need the
            pipeline in their head to interpret it"
    (with-context [ctx]
      (let [oid (random-uuid)]
        (run-mx ctx oid disagreeing-spec [{:uri "thing/1"}] nil)
        (let [{:keys [evidence reask-count refused-at]} (first (ontology/get-source-refusals ctx oid))]
          (is (some? evidence) "evidence is present")
          (is (= "Thing" (:entity-type evidence)) "it names the deciding entity-type")
          (is (some? (:expected-keying evidence)) "the keying the vocabulary declared")
          (is (some? (:proposed-keying evidence)) "and the keying the Model proposed")
          (is (number? reask-count)
              "the re-ask count is carried — 'how many chances did the Model get' is measurable")
          (is (some? refused-at) "and when it happened"))))))

;; obligation: invariant.EveryFailedSourceHasARecordedRefusal
(deftest a-failed-source-always-has-a-recorded-refusal
  (testing "THE INVARIANT: a failed source with no recorded refusal is an
            unreadable failure and must not be possible"
    (doseq [[label spec drafts extra]
            [["keying"  disagreeing-spec [{:uri "thing/1"}] nil]
             ["empty"   conforming-spec  []                 nil]]]
      (with-context [ctx]
        (let [oid (random-uuid)
              out (run-mx ctx oid spec drafts extra)]
          (is (not= :success (:status out)) (str label " — the source did fail"))
          (is (seq (ontology/get-source-refusals ctx oid))
              (str label " — and its refusal IS recorded")))))))

(deftest a-successful-source-records-no-refusal
  (testing "REGRESSION GUARD — a clean run writes no refusal. A refusal log that
            fills up on success is noise, not evidence"
    (with-context [ctx]
      (let [oid (random-uuid)
            out (run-mx ctx oid conforming-spec [{:uri "thing/1"}] nil)]
        (is (= :success (:status out)))
        (is (empty? (ontology/get-source-refusals ctx oid)))))))
