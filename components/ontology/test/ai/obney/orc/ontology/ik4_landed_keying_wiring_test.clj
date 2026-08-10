(ns ai.obney.orc.ontology.ik4-landed-keying-wiring-test
  "IK-4, hand-authored cycles — the cases the propagated contract does not cover,
   and the one that matters most: the refusal must be REACHABLE FROM THE PRODUCTION
   PATH.

   This component already contains a cautionary example — a guard whose only
   callers live under /test/, still documented as live, producing an outcome
   nothing can emit. A landed-keying refusal that only ever fires when a test hands
   it a landed spec would be a second one. So these tests drive the REAL production
   caller (`run-central-evolver!` → `delegate-model-extract!`) against REAL STORE
   STATE: a first pass records its accepted Model-spec revision and lands concepts,
   and a SECOND pass over the same source proposing a different keying for those
   landed concepts is refused. Delete the threading in the caller and this file goes
   red.

   The only fake is the Model itself (`:delegate-fn`) — the injected-capability
   seam. The revision, the graph, the projection read-back and the gate are real."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.vocabulary-binding :as vb]
            [ai.obney.orc.ontology.core.graph-context-snapshot :as gcs]
            [ai.obney.orc.ontology.core.central-evolver :as ce]))

;; ---------------------------------------------------------------------------
;; Pure cycles the propagated set leaves open.
;; ---------------------------------------------------------------------------

(deftest composite-landed-keying-narrowed-to-one-field-is-a-conflict-test
  (testing "a type landed under a COMPOSITE keying, re-proposed as a single field,
            is a re-key — the narrowed key collapses distinct landed concepts onto
            one URI, which is fragmentation's mirror image (false merge)"
    (let [landed {:entity-types [{:type "Pair" :kind "entity"
                                  :uri-keying-fields ["a field" "b field"]}]}
          narrowed {:entity-types [{:type "Pair" :kind "entity"
                                    :uri-keying-fields ["a field"]}]}
          conflicts (vb/landed-keying-conflicts narrowed landed #{"Pair"})]
      (is (= 1 (count conflicts)))
      (is (= ["a field" "b field"] (:landed-keying (first conflicts))))
      (is (= ["a field"] (:proposed-keying (first conflicts))))))
  (testing "and the reverse — a single-field landed type WIDENED to a composite —
            is equally a re-key: the minted URIs would no longer be reachable"
    (let [landed {:entity-types [{:type "Pair" :kind "entity"
                                  :uri-keying-fields ["a field"]}]}
          widened {:entity-types [{:type "Pair" :kind "entity"
                                   :uri-keying-fields ["a field" "b field"]}]}]
      (is (= 1 (count (vb/landed-keying-conflicts widened landed #{"Pair"})))))))

(deftest a-landed-type-absent-from-the-new-spec-is-not-a-conflict-test
  (testing "RETIRE is not a re-key. A landed type the new spec does not declare at
            all re-keys nothing: the concepts already minted keep the URIs and the
            scheme they landed under, and no NEW concept of that type can be minted
            from a spec that never declares it. Refusing here would freeze every
            spec that ever touched the graph into permanently re-declaring every
            type it once had — the general freeze ADR-0002 explicitly rejected"
    (let [landed {:entity-types [{:type "Thing" :kind "entity"
                                  :uri-keying-fields ["thing id"]}
                                 {:type "Other" :kind "entity"
                                  :uri-keying-fields ["other id"]}]}
          retires-thing {:entity-types [{:type "Other" :kind "entity"
                                         :uri-keying-fields ["other id"]}]}]
      (is (empty? (vb/landed-keying-conflicts retires-thing landed #{"Thing" "Other"}))
          "dropping a landed type is silent, not a refusal")))
  (testing "an EMPTY proposed spec is the same case, not a mass conflict"
    (let [landed {:entity-types [{:type "Thing" :kind "entity"
                                  :uri-keying-fields ["thing id"]}]}]
      (is (empty? (vb/landed-keying-conflicts {} landed #{"Thing"}))))))

(deftest landed-types-are-read-uncapped-from-the-graph-test
  (testing "the landed type-set is read UNCAPPED from the concepts themselves. The
            Model-facing graph-context digest is bounded to a preview, and a type
            outside that bound would read as 'nothing landed' — a hole straight
            through the refusal. A gate's input is never sampled"
    (let [concepts (mapv (fn [i] {:uri (str "type" i "/" i)}) (range 40))
          landed (gcs/landed-entity-types-from concepts)]
      (is (= 40 (count landed)) "every landed type is present, not a top-N sample")
      (is (contains? landed "type39"))
      (is (> (count landed)
             (count (:entity-types (gcs/snapshot-from concepts []))))
          "and it is strictly larger than the bounded Model-facing digest"))))

;; ---------------------------------------------------------------------------
;; REACHABILITY — the production path, real store state, real gate.
;; ---------------------------------------------------------------------------

(def ^:private the-source {:type :csv :path "source-a.csv"})

(def ^:private accepted-spec
  {:entity-types [{:type "Thing" :kind "entity" :uri-keying-fields ["thing id"]}]})

(def ^:private rekeying-spec
  {:entity-types [{:type "Thing" :kind "entity" :uri-keying-fields ["thing code"]}]})

(def ^:private the-vocabulary
  {:canonical-entity-types [{:type "Thing" :uri-keying-fields ["thing id"]}]})

(defn- create-test-ontology!
  [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "IK-4 fixture " (random-uuid))
         :scope :custom})))

(defn- fake-model
  "The injected Model seam: returns `spec` for every attempt (so a re-ask that
   changes nothing exhausts the bound, exactly like a Model that will not budge)."
  [spec]
  (fn [_ctx _opts]
    {:status :success
     :tick-id (random-uuid)
     :outputs {:model-spec spec
               :candidate-axioms {:axioms []}
               :concept-drafts [{:uri "thing/1"
                                 :label "T1"
                                 :description "Synthetic thing."
                                 :entity-type "Thing"}]
               :relationship-drafts []
               :extraction-report {}}}))

(defn- run-pass!
  "Drive the REAL production caller for one source. `model-extract-fn` is the REAL
   `delegate-model-extract!` with only the Model faked, so everything the caller
   threads into the gate is exercised for real. `captured` records the gate inputs
   the caller supplied."
  [ctx oid spec captured landed!]
  (ce/run-central-evolver!
   ctx {:ontology-id oid
        :sources [the-source]
        :goal "g"
        :survey-fn (fn [_ _] {:status :success :profile {:entity-candidates ["Thing"]}})
        :derive-cqs-fn (fn [_ _] {:status :success :competency-questions ["Q1"]})
        :synthesize-vocab-fn (fn [_ _] {:status :success :vocabulary the-vocabulary})
        :select-fn (fn [_ _] {:selected-containers nil :selection-report {}})
        :model-extract-fn (fn [c opts]
                            (swap! captured conj
                                   (select-keys opts [:landed-model-spec :landed-types]))
                            (ce/delegate-model-extract!
                             c (assoc opts :delegate-fn (fake-model spec))))
        :reconcile-fn (fn [c {:keys [concept-drafts]}]
                        (landed! c oid concept-drafts)
                        {:status :success})
        :axiom-fn (fn [_ _] {:status :success})
        :embed-fn (fn [_ _] {:status :success})
        :build-fn (fn [_ _] {:status :complete})
        :gate-fn (fn [_ _] {:graph-health {:pass-rate 1.0 :unknown-rate 0.0}
                            :evaluated [{:cq-text "Q1" :verdict :pass}]
                            :cq-verdict [{:cq-text "Q1" :verdict :pass}]})}))

(defn- land-drafts! [c oid drafts]
  (ontology/compile-discovery-source!
   c oid {:status :emitted-drafts
          :emitted-concepts (mapv (fn [d]
                                    (select-keys d [:uri :label :description]))
                                  drafts)
          :emitted-relationships []}))

(deftest first-pass-records-the-accepted-model-spec-revision-test
  (testing "the production caller PERSISTS the accepted Model-spec as an IK-1
            revision. Without this write the landed keying is nil forever and the
            refusal, however correct, can never fire on a real build"
    (h/with-async-test-context [ctx]
      (let [oid (create-test-ontology! ctx)
            captured (atom [])
            result (run-pass! ctx oid accepted-spec captured land-drafts!)]
        (is (= :complete (:status result)) "the greenfield pass completed")
        ;; read the PROJECTION back — never the return value.
        (let [rev (ontology/get-current-model-spec
                   ctx oid (ce/model-spec-source-id the-source))]
          (is (some? rev) "a revision is readable from the projection for this source")
          (is (= ["thing id"]
                 (-> rev :body :entity-types first :uri-keying-fields vec))
              "and it carries the keying FIELD NAMES the gate needs — not URI samples"))
        (is (= 1 (count @captured)))
        (is (nil? (:landed-model-spec (first @captured)))
            "the first pass saw no landed keying (nothing recorded yet)")
        (is (empty? (:landed-types (first @captured)))
            "and no landed types (greenfield graph) — the gate is inert here")))))

(deftest second-pass-over-a-landed-source-is-refused-from-the-production-path-test
  (testing "REACHABILITY. Pass 1 records its revision and lands concepts; pass 2
            proposes a DIFFERENT keying for that landed type and is REFUSED —
            through `run-central-evolver!`, against real store state, with only the
            Model faked. If the caller ever stops threading the landed keying or the
            landed types, this refusal silently disappears and this test fails"
    (h/with-async-test-context [ctx]
      (let [oid (create-test-ontology! ctx)
            captured (atom [])]
        ;; --- pass 1: accepted, recorded, landed ---
        (is (= :complete (:status (run-pass! ctx oid accepted-spec captured land-drafts!))))
        (is (contains? (gcs/landed-entity-types ctx oid) "thing")
            "pass 1 really landed concepts of that type into the graph")
        ;; --- pass 2: the re-key ---
        (reset! captured [])
        (let [result (run-pass! ctx oid rekeying-spec captured land-drafts!)
              gate-inputs (first @captured)]
          ;; the caller supplied the gate's two inputs FROM REAL STATE.
          (is (= ["thing id"]
                 (-> gate-inputs :landed-model-spec :entity-types first
                     :uri-keying-fields vec))
              "the caller read the landed keying in FIELD NAMES from the revision")
          (is (contains? (:landed-types gate-inputs) "thing")
              "and the landed types from the graph it is accreting into")
          ;; and the run was refused, loudly and nameably.
          (is (= :failed-at-model-extract (:status result))
              "the source failed — a re-key is never silently applied")
          (is (= :landed-keying-is-immutable (:reason (:error result)))
              "with the landed-keying reason, distinct from a vocabulary mismatch")
          (is (= [{:type "Thing" :landed-keying ["thing id"]
                   :proposed-keying ["thing code"]}]
                 (vec (:landed-keying-conflicts (:error result))))
              "and the conflict is root-traceable without re-running the build")
          ;; the deterministic layer NEVER rewrote or re-recorded the spec.
          (let [rev (ontology/get-current-model-spec
                     ctx oid (ce/model-spec-source-id the-source))]
            (is (= ["thing id"]
                   (-> rev :body :entity-types first :uri-keying-fields vec))
                "the refused pass recorded NOTHING — the landed revision is intact")))))))

(deftest a-spec-shape-the-closed-revision-schema-would-reject-still-records-test
  (testing "the revision body is a CLOSED schema, so ONE awkward entry would
            otherwise reject the whole revision and leave the gate permanently
            inert on the next pass — silently. A spec carrying an extra top-level
            key, an entity-type with NO keying fields, a keying LIST rather than a
            vector, and a KEYWORD type must all still record, and the recorded
            keying must still be readable"
    (h/with-async-test-context [ctx]
      (let [oid (create-test-ontology! ctx)
            awkward {:entity-types [{:type :Thing :kind "entity"
                                     :uri-keying-fields '("thing id")}
                                    {:type "Unkeyed" :kind "entity"}]
                     :notes "a top-level key the closed revision schema does not hold"}
            captured (atom [])
            result (run-pass! ctx oid awkward captured land-drafts!)]
        (is (= :complete (:status result)))
        (let [rev (ontology/get-current-model-spec
                   ctx oid (ce/model-spec-source-id the-source))]
          (is (some? rev) "the revision recorded despite the awkward shape")
          (is (= ["thing id"]
                 (-> rev :body :entity-types first :uri-keying-fields vec))
              "and the keying is readable — the values are persisted as authored")
          (is (= 2 (count (:entity-types (:body rev))))
              "the unkeyed entity-type is preserved, not dropped"))
        ;; and the outcome is SURFACED, never silent
        (is (true? (-> result :source-reports first :model-spec-revision :recorded?))
            "the record outcome is readable from the per-source report")))))

(deftest a-conforming-second-pass-still-proceeds-test
  (testing "immutability is not a freeze on re-processing: a second pass that keeps
            the landed keying passes the gate and completes"
    (h/with-async-test-context [ctx]
      (let [oid (create-test-ontology! ctx)
            captured (atom [])]
        (is (= :complete (:status (run-pass! ctx oid accepted-spec captured land-drafts!))))
        (reset! captured [])
        (let [result (run-pass! ctx oid accepted-spec captured land-drafts!)]
          (is (contains? (:landed-types (first @captured)) "thing")
              "the gate really was armed on this pass")
          (is (= :complete (:status result))
              "and it let the conforming spec through"))))))
