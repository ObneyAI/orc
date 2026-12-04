(ns ai.obney.orc.ontology.ref1-refusal-reasons-test
  "REF-1 (hand-authored) — the coverage the propagated set does NOT reach.

   The propagated tests prove the projection round-trip for the keying and
   empty-extraction reasons. Three gaps remain, and each is load-bearing:

     1. THE GRAIN FLOOR. It is the fourth sibling at this seam and its fixtures
        need a REFERENCE SIGNAL (a subordinate container proven to reference a
        parent), so no propagated fixture reaches it. An unrecorded grain-floor
        refusal is exactly the blind spot this slice exists to close.

     2. REASON-vs-STATUS AGREEMENT. The terminal `:status` and the recorded
        `:reason` are two renderings of ONE decision, computed in two places. If
        their precedence ever drifts, the store would name a different cause than
        the run did — a refusal log that LIES is worse than no log. The
        landed-keying case is where drift is most likely: it fires alongside a
        vocabulary disagreement and must outrank it in BOTH renderings.

     3. RECORDING MUST NOT BECOME A NEW FAILURE MODE. A refusal that cannot be
        written must not mask the refusal itself — the source still fails for its
        ORIGINAL reason, and the unwritten record is SURFACED, never silent.

   Asserted through the PROJECTION and the public accessor — never a return
   value, never a byte-regex."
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

(defn- run-cleanups! [cleanups]
  (let [failure (volatile! nil)
        seen (volatile! [])]
    (doseq [cleanup cleanups]
      (try
        (cleanup)
        (catch Throwable t
          (when-not (some #(identical? t %) @seen)
            (vswap! seen conj t)
            (if-let [first-failure @failure]
              (.addSuppressed ^Throwable first-failure t)
              (vreset! failure t))))))
    (when-let [t @failure]
      (throw t))))

(defn- stop-context! [ctx]
  (run-cleanups!
   [#(when-let [ps (:event-pubsub ctx)]
       (pubsub/stop ps))
    #(rmp/l1-clear!)
    #(when-let [event-store (:event-store ctx)]
       (es/stop event-store))
    #(when-let [cache (:cache ctx)]
       (kv/stop cache))
    #(when-let [cache-dir (cache-dir-key ctx)]
       (delete-dir-recursively! (java.io.File. cache-dir)))]))

(defn- create-context []
  (rmp/l1-clear!)
  (let [cache-dir (str "/tmp/ref1-reasons-test-" (random-uuid))
        owned (volatile! {cache-dir-key cache-dir})]
    (try
      (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
            _ (vswap! owned assoc :event-pubsub ps)
            event-store (es/start {:conn {:type :in-memory}
                                   :event-pubsub ps
                                   :logger nil})
            _ (vswap! owned assoc :event-store event-store)
            cache (kv/start (lmdb/->KV-Store-LMDB
                             {:storage-dir cache-dir :db-name "test"}))
            ctx (assoc @owned
                       :cache cache
                       :tenant-id (random-uuid))]
        ctx)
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
;; Fixtures — generic names only (domain-agnostic: every concrete name is the
;; run's own). The reference signal mirrors `sl_a2_grain_floor_test`: a
;; subordinate detail container whose rows reference a parent entity.
;; ---------------------------------------------------------------------------

(def ^:private vocabulary
  {:canonical-entity-types [{:type "Thing" :uri-keying-fields ["thing id"]}]})

(def ^:private conforming-spec
  {:entity-types [{:type "Thing" :kind "entity" :uri-keying-fields ["thing id"]}]})

(def ^:private disagreeing-spec
  {:entity-types [{:type "Thing" :kind "entity" :uri-keying-fields ["thing code"]}]})

(def ^:private detail-signal
  {"Detail" {:role :subordinate
             :references [{:via "pid" :to "Parent" :fraction 1.0}]
             :referenced-by []
             :has-measures? false
             :parents ["Parent"]
             :cardinality {:row-count 4000 :key-distinct-ratio 1.0}
             :hints {:fk-arity 1 :has-measures? false}}
   "Parent" {:role :referenced
             :references []
             :referenced-by ["Detail"]
             :has-measures? false
             :cardinality {:row-count 800 :key-distinct-ratio 1.0}
             :hints {:fk-arity 0 :has-measures? false}}})

(def ^:private detail-selected
  [{:name "Detail"
    :header ["did" "pid" "note"]
    :stats [{:col "did" :distinct-ratio 1.0 :numeric-frac 0.0}
            {:col "pid" :distinct-ratio 0.2 :numeric-frac 0.0}
            {:col "note" :distinct-ratio 0.1 :numeric-frac 0.0}]}
   {:name "Parent"
    :header ["pid" "pname"]
    :stats [{:col "pid" :distinct-ratio 1.0 :numeric-frac 0.0}
            {:col "pname" :distinct-ratio 0.4 :numeric-frac 0.0}]}])

(def ^:private grain-violating-spec
  "A PLAIN entity keyed on the subordinate container's ROW-UNIQUE key — one node
   per row on a proven-subordinate container, the grain-floor violation."
  {:entity-types [{:type "Detail" :uri-keying-fields ["did"]}]})

(defn- fake-delegate [spec drafts]
  (fn [_ctx _opts]
    {:status :success
     :tick-id (random-uuid)
     :outputs {:model-spec spec :candidate-axioms {:axioms []}
               :concept-drafts drafts :relationship-drafts []
               :extraction-report {}}}))

(defn- run-mx
  "Drive the real Model→Extract seam through its injected `:delegate-fn`."
  [ctx ontology-id spec drafts extra]
  (ce/delegate-model-extract!
   ctx (merge {:source {:type :excel :path "/tmp/x.xlsx"} :goal "g" :profile {}
               :ontology-id ontology-id
               :vocabulary vocabulary
               :pipeline-sheet-id :unused
               :delegate-fn (fake-delegate spec drafts)}
              extra)))

;; ---------------------------------------------------------------------------
;; The FOUR reasons, each with the inputs that make ONLY it fire (the grain
;; floor and the landed re-key both need real threaded state, which is exactly
;; why they are the two the propagated set cannot reach).
;; ---------------------------------------------------------------------------

(def ^:private reason-cases
  [{:label "grain floor"
    :status :failed-at-grain-floor
    :reason :grain-floor
    :spec grain-violating-spec
    :drafts [{:uri "thing/1"}]
    :extra {:reference-signal detail-signal :selected-containers detail-selected}}

   {:label "landed keying"
    :status :failed-at-landed-keying
    :reason :landed-keying-immutable
    :spec disagreeing-spec
    :drafts [{:uri "thing/1"}]
    :extra {:landed-model-spec conforming-spec :landed-types #{"Thing"}}}

   {:label "keying disagreement"
    :status :failed-at-keying-gate
    :reason :keying-disagreement
    :spec disagreeing-spec
    :drafts [{:uri "thing/1"}]
    :extra nil}

   {:label "empty extraction"
    :status :failed-at-empty-extraction
    :reason :empty-extraction
    :spec conforming-spec
    :drafts []
    :extra nil}])

;; ---------------------------------------------------------------------------
;; REQUIRED hand-authored cycle: the GRAIN FLOOR records.
;; ---------------------------------------------------------------------------

(deftest a-grain-floor-refusal-is-recorded
  (testing "the fourth sibling records too — a subordinate container modeled at
            raw-row grain refuses, and the refusal is READ BACK from the store"
    (with-context [ctx]
      (let [oid (random-uuid)
            out (run-mx ctx oid grain-violating-spec [{:uri "thing/1"}]
                        {:reference-signal detail-signal
                         :selected-containers detail-selected})
            refusals (ontology/get-source-refusals ctx oid)
            {:keys [reason evidence reask-count refused-at]} (first refusals)]
        (is (= :failed-at-grain-floor (:status out))
            "the source did fail at the grain floor (behaviour unchanged)")
        (is (= 1 (count refusals)) "exactly one refusal recorded")
        (is (= :grain-floor reason) "and it names the grain floor")
        (is (= "Detail" (:entity-type evidence))
            "the evidence names the type that would have minted at raw-row grain")
        (is (string? (:detail evidence)) "and carries the self-contained reason")
        (is (re-find #"(?i)raw-row grain" (:detail evidence))
            "which states the grain problem, readable without the pipeline in mind")
        (is (number? reask-count) "the re-ask count is carried")
        (is (= (:vocabulary-retries out) reask-count)
            "and it equals the re-asks the run ACTUALLY spent — not a guess")
        (is (some? refused-at) "and when it happened")))))

(deftest a-grain-floor-refusal-records-no-keying
  (testing "the grain floor is not a keying question — the keying fields are
            ABSENT from the evidence, never written as nil"
    (with-context [ctx]
      (let [oid (random-uuid)]
        (run-mx ctx oid grain-violating-spec [{:uri "thing/1"}]
                {:reference-signal detail-signal :selected-containers detail-selected})
        (let [evidence (:evidence (first (ontology/get-source-refusals ctx oid)))]
          (is (not (contains? evidence :expected-keying)) "no expected keying key at all")
          (is (not (contains? evidence :proposed-keying)) "nor a proposed one"))))))

;; ---------------------------------------------------------------------------
;; The evidence shape TOLERATES a reason with no keying at all.
;; ---------------------------------------------------------------------------

(deftest an-empty-extraction-refusal-records-no-keying
  (testing "an empty extraction has no offending type and no keying question —
            the evidence must tolerate that WITHOUT a nil write"
    (with-context [ctx]
      (let [oid (random-uuid)]
        (run-mx ctx oid conforming-spec [] nil)
        (let [evidence (:evidence (first (ontology/get-source-refusals ctx oid)))]
          (is (not (contains? evidence :expected-keying)))
          (is (not (contains? evidence :proposed-keying)))
          (is (not (contains? evidence :entity-type)))
          (is (= ["Thing"] (:declared-entity-types evidence))
              "the DECLARED types that extracted nothing are the whole evidence")
          (is (string? (:detail evidence)) "plus the self-contained reason"))))))

;; ---------------------------------------------------------------------------
;; The anti-drift guard: ONE decision, two renderings.
;; ---------------------------------------------------------------------------

(deftest the-recorded-reason-agrees-with-the-terminal-status
  (testing "the stored reason and the run's own terminal status are two
            renderings of ONE decision — a refusal log that names a different
            cause than the run did would be worse than no log"
    (doseq [{:keys [label status reason spec drafts extra]} reason-cases]
      (with-context [ctx]
        (let [oid (random-uuid)
              out (run-mx ctx oid spec drafts extra)
              refusals (ontology/get-source-refusals ctx oid)]
          (is (= status (:status out)) (str label " — the run's terminal status"))
          (is (= 1 (count refusals)) (str label " — exactly one refusal recorded"))
          (is (= reason (:reason (first refusals)))
              (str label " — the STORED reason names the same cause")))))))

(deftest a-landed-rekey-records-the-landed-keying-as-expected
  (testing "the LANDED keying is a fact where the vocabulary's is an opinion, so
            it is what the evidence reports as EXPECTED — and it outranks the
            vocabulary disagreement that fires alongside it"
    (with-context [ctx]
      (let [oid (random-uuid)
            out (run-mx ctx oid disagreeing-spec [{:uri "thing/1"}]
                        {:landed-model-spec conforming-spec :landed-types #{"Thing"}})
            {:keys [reason evidence]} (first (ontology/get-source-refusals ctx oid))]
        (is (= :failed-at-landed-keying (:status out)))
        (is (= :landed-keying-immutable reason)
            "the landed reason, NOT the vocabulary disagreement it outranks")
        (is (= "Thing" (:entity-type evidence)))
        (is (= ["thing id"] (:expected-keying evidence))
            "expected = the keying the landed concepts were minted under")
        (is (= ["thing code"] (:proposed-keying evidence))
            "proposed = the keying the Model tried to re-key it to")
        (is (seq (:landed-keying-conflicts out))
            "and the returned envelope still carries its own evidence — unchanged")
        ;; RefusalEvidence is a VALUE: it is defined by its fields and nothing
        ;; else, so a round-trip through the store must yield an EQUAL value —
        ;; not merely one whose fields happen to read back the same one at a time.
        (is (= {:entity-type "Thing"
                :expected-keying ["thing id"]
                :proposed-keying ["thing code"]
                :declared-entity-types ["Thing"]
                :detail (:detail evidence)}
               evidence)
            "the stored evidence is EQUAL to its value — no extra fields, none lost")))))

;; ---------------------------------------------------------------------------
;; Attribution — one ontology, several sources.
;; ---------------------------------------------------------------------------

(deftest refusals-are-attributed-to-the-source-that-refused
  (testing "a refusal log for an ontology with several sources must say WHICH
            source refused — an unattributable refusal is not evidence"
    (with-context [ctx]
      (let [oid (random-uuid)
            good {:type :excel :path "/tmp/good.xlsx"}
            bad {:type :excel :path "/tmp/bad.xlsx"}
            ok (run-mx ctx oid conforming-spec [{:uri "thing/1"}] {:source good})
            refused (run-mx ctx oid disagreeing-spec [{:uri "thing/1"}] {:source bad})
            refusals (ontology/get-source-refusals ctx oid)]
        (is (= :success (:status ok)) "the clean source succeeded")
        (is (= :failed-at-keying-gate (:status refused)) "the other refused")
        (is (= 1 (count refusals)) "exactly ONE refusal — the clean source wrote none")
        (is (= "excel:/tmp/bad.xlsx" (:source-id (first refusals)))
            "and it is attributed to the source that actually refused")))))

;; ---------------------------------------------------------------------------
;; Recording must not become a new failure mode.
;; ---------------------------------------------------------------------------

(defn- assert-unrecordable-refusal
  [label ctx oid extra expected-reason]
  (let [out (run-mx ctx oid disagreeing-spec [{:uri "thing/1"}] extra)]
    (is (= :failed-at-keying-gate (:status out))
        (str label " — the source STILL fails for its original reason"))
    (is (= :keying-disagrees-with-vocabulary (:reason (:error out)))
        (str label " — with its original loud error"))
    (is (false? (:recorded? (:refusal-record out)))
        (str label " — and the unwritten record is SURFACED, never silent"))
    (is (= expected-reason (:reason (:refusal-record out)))
        (str label " — saying WHY it could not be written"))))

(deftest an-unrecordable-refusal-still-fails-the-source
  (testing "a refusal that CANNOT be written must not mask the refusal itself —
            the source fails for its ORIGINAL reason, and the unwritten record
            is surfaced rather than silently dropped"
    (assert-unrecordable-refusal
     "no event-store" nil (random-uuid) nil :no-store)
    (with-context [ctx]
      (assert-unrecordable-refusal
       "no ontology-id" ctx nil nil :no-store))
    ;; A descriptor carrying no usable :type and no :path has no derivable
    ;; identity, so the refusal cannot be ATTRIBUTED — better unwritten and
    ;; surfaced than landed as an unattributable entry.
    (with-context [ctx]
      (assert-unrecordable-refusal
       "no source identity" ctx (random-uuid)
       {:source {:type ""}} :no-source-identity))
    ;; The WRITE ITSELF is REJECTED (an unusable store — the command processor
    ;; returns its failures as anomalies rather than throwing them, so a
    ;; recorder that only caught exceptions would claim it wrote a refusal that
    ;; is not in the store).
    (assert-unrecordable-refusal
     "the write is rejected" {:event-store ::unusable} (random-uuid)
     nil :command-rejected)))

(deftest a-recorded-refusal-surfaces-that-it-landed
  (testing "the recording outcome is surfaced on the refused source either way,
            so a silently-inert recorder is impossible to mistake for a working one"
    (with-context [ctx]
      (let [oid (random-uuid)
            out (run-mx ctx oid disagreeing-spec [{:uri "thing/1"}] nil)]
        (is (true? (:recorded? (:refusal-record out))))
        (is (= "excel:/tmp/x.xlsx" (:source-id (:refusal-record out))))))))

(deftest a-successful-source-carries-no-refusal-record
  (testing "REGRESSION GUARD — the clean-path return shape is unchanged: no
            refusal fired, so no recording key appears at all"
    (with-context [ctx]
      (let [oid (random-uuid)
            out (run-mx ctx oid conforming-spec [{:uri "thing/1"}] nil)]
        (is (= :success (:status out)))
        (is (not (contains? out :refusal-record)))))))

;; ---------------------------------------------------------------------------
;; The projection is APPEND-ONLY — a second pass never destroys the first.
;; ---------------------------------------------------------------------------

(deftest refusals-accumulate-append-only
  (testing "the same source refused twice keeps BOTH refusals in order — a
            forensic reading the log sees the history, not just the last word"
    (with-context [ctx]
      (let [oid (random-uuid)]
        (run-mx ctx oid disagreeing-spec [{:uri "thing/1"}] nil)
        (run-mx ctx oid conforming-spec [] nil)
        (let [refusals (ontology/get-source-refusals ctx oid)]
          (is (= 2 (count refusals)) "both refusals survive")
          (is (= [:keying-disagreement :empty-extraction] (mapv :reason refusals))
              "in the chronological order they happened"))))))

(deftest context-cleanup-attempts-every-step-and-preserves-the-first-failure
  (testing "cleanup runs in dependency order, rethrows the first failure, and
            retains every later failure as suppressed diagnostic evidence"
    (let [calls (atom [])
          failure-for (fn [step]
                        (ex-info (name step) {:step step}))
          thrown (with-redefs [pubsub/stop
                               (fn [_]
                                 (swap! calls conj :pubsub)
                                 (throw (failure-for :pubsub)))
                               rmp/l1-clear!
                               (fn []
                                 (swap! calls conj :l1)
                                 (throw (failure-for :l1)))
                               es/stop
                               (fn [_]
                                 (swap! calls conj :event-store)
                                 (throw (failure-for :event-store)))
                               kv/stop
                               (fn [_]
                                 (swap! calls conj :cache)
                                 (throw (failure-for :cache)))
                               delete-dir-recursively!
                               (fn [_]
                                 (swap! calls conj :delete)
                                 (throw (failure-for :delete)))]
                   (try
                     (stop-context! {:event-pubsub ::pubsub
                                     :event-store ::event-store
                                     :cache ::cache
                                     cache-dir-key "/tmp/not-created-by-this-test"})
                     nil
                     (catch Throwable t
                       t)))]
      (is (= [:pubsub :l1 :event-store :cache :delete] @calls)
          "every cleanup is attempted in dependency order")
      (is (= :pubsub (:step (ex-data thrown)))
          "the first cleanup failure remains primary")
      (is (= [:l1 :event-store :cache :delete]
             (mapv (comp :step ex-data) (.getSuppressed thrown)))
          "later cleanup failures remain available in occurrence order"))))
