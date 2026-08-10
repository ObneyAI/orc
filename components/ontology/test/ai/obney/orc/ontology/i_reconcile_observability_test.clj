(ns ai.obney.orc.ontology.i-reconcile-observability-test
  "Slice I — ROOT-TRACEABLE reconcile observability (ADDITIVE only).

   Makes a slow-or-wrong reconcile explainable FROM THE STORE ALONE:
     1. every `:ontology/equivalence-recorded` event carries a queryable
        `:deciding-tier` + `:kind` + a STRUCTURED `:evidence` map (the reconcile
        path used to store empty evidence + no tier — the pseo forensic's 249,970
        zero-evidence events);
     2. `:ontology/reconcile-window-committed` carries per-window `:concept-count`
        + `:equivalence-count` matching the projected deltas;
     3. embed / index / container-profiling emit paired start+done phase markers.

   Every assertion reads DECODED event bodies off a real in-memory Grain store
   (the `s12_dedup_cascade` / `connectivity_acceptance` pattern) — NEVER a
   byte-regex over Fressian."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.reconcile-subbehavior :as recon]
            [ai.obney.orc.ontology.core.embed-index-subbehavior :as ei]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.orc.ontology.core.discovery-tree :as dt]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]))

;; ---------------------------------------------------------------------------
;; Real-Grain harness (mirrors resolve_then_commit_test — no ColBERT/LLM)
;; ---------------------------------------------------------------------------

(defn- make-ctx []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        dir (str "/tmp/slice-i-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir dir :db-name "test"}))]
    {:event-store store :cache cache :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     :event-pubsub ps ::cache-dir dir}))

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

(defn- create-test-ontology!
  [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "Slice I fixture " (random-uuid))
         :scope :custom})))

(defn- land! [ctx oid concepts rels]
  (ontology/compile-discovery-source!
   ctx oid {:status :emitted-drafts
            :emitted-concepts concepts :emitted-relationships rels}))

(defn- read-events-by-tag [ctx tag]
  (into [] (es/read (:event-store ctx)
                    {:tags #{tag} :tenant-id (:tenant-id ctx)})))

(defn- events-of-type [ctx tag t]
  (filterv #(= t (:event/type %)) (read-events-by-tag ctx tag)))

;; ---------------------------------------------------------------------------
;; Fixture — a reconcile that records ≥1 equivalence (near-match merges).
;; Reuses the resolve_then_commit_test shape: a shared-URI re-mint, a near-match
;; (→ equivalence), a distinct mint, a second near-match dup.
;; ---------------------------------------------------------------------------

(def seed-concepts
  [{:uri "occupation/registered-nurses" :label "Registered Nurses"
    :description "Nursing occupation" :attributes {:soc "29-1141"}}
   {:uri "program/nursing-bsn" :label "Nursing BSN"
    :description "Bachelor of Science in Nursing" :attributes {:cip "51.3801"}}])

(def batch-concepts
  [{:uri "occupation/registered-nurses" :label "Registered Nurses"
    :description "Nursing occupation" :attributes {:bls "growing"}}
   {:uri "src2/registered-nurse" :label "Registered Nurse"
    :description "Nursing occupation" :attributes {:region "north"}}
   {:uri "occupation/civil-engineers" :label "Civil Engineers"
    :description "Designs infrastructure" :attributes {:region "north"}}
   {:uri "srcX/civil-engineer" :label "Civil Engineer"
    :description "Designs infrastructure"}])

(def batch-relationships
  [{:source-uri "src2/registered-nurse" :target-uri "program/nursing-bsn"
    :predicate "qualified-by"}])

(defn- run-reconcile!
  "Land the seed, then window resolve-then-commit! the batch (window size 1 so a
   later window's near-match merges into an earlier committed concept — the
   cross-window equivalence). Returns the ctx for event reads."
  [ctx oid window-size]
  (land! ctx oid seed-concepts [])
  (recon/resolve-then-commit!
   ctx {:ontology-id oid
        :concept-drafts batch-concepts
        :relationship-drafts batch-relationships
        :window-size window-size})
  ctx)

;; ===========================================================================
;; Cycle 1 — every equivalence-recorded event is ROOT-TRACEABLE: non-nil
;; :deciding-tier + :kind + a STRUCTURED :evidence map (not empty / a bare vec).
;; ===========================================================================

(deftest every-recorded-equivalence-carries-tier-kind-and-structured-evidence
  (testing "a windowed reconcile records equivalences; EVERY
            :ontology/equivalence-recorded event carries non-nil :deciding-tier,
            :kind, and a structured :evidence MAP explaining WHY it merged — no
            replay needed (the pseo empty-evidence root cause is fixed)"
    (with-ctx [ctx]
      (let [oid (create-test-ontology! ctx)
            align-oid (dt/default-alignment-section-id oid)
            _ (run-reconcile! ctx oid 1)
            equivs (events-of-type ctx [:ontology align-oid]
                                   :ontology/equivalence-recorded)]
        (is (pos? (count equivs))
            "the fixture reconcile recorded at least one equivalence")
        (doseq [e equivs]
          (is (keyword? (:deciding-tier e))
              (str "equivalence event carries a queryable top-level :deciding-tier — got "
                   (pr-str (:deciding-tier e))))
          (is (keyword? (:kind e))
              (str "equivalence event carries :kind — got " (pr-str (:kind e))))
          (let [ev (:evidence e)]
            (is (map? ev)
                (str "evidence is a STRUCTURED map (not empty / not a bare vector) — got "
                     (pr-str ev)))
            (is (keyword? (:deciding-tier ev)) "evidence carries the deciding tier")
            (is (= :merge (:verdict ev)) "evidence records the merge verdict")
            (is (map? (:compared ev)) "evidence carries the compared endpoints")
            (is (= (:source-uri e) (get-in ev [:compared :source-uri]))
                "evidence.compared source matches the event source-uri")
            (is (= (:target-uri e) (get-in ev [:compared :target-uri]))
                "evidence.compared target matches the event target-uri")))))))

;; ===========================================================================
;; Cycle 2 — reconcile-window-committed carries per-window :concept-count +
;; :equivalence-count that MATCH the projected deltas (so "how big was each
;; window" is answered from the store, not by replay).
;; ===========================================================================

(deftest window-committed-carries-concept-and-equivalence-counts
  (testing "every :ontology/reconcile-window-committed event carries
            :concept-count + :equivalence-count; the per-window concept counts
            sum to the total drafts landed and the per-window equivalence counts
            sum to the recorded equivalence-event count (projected deltas)"
    (with-ctx [ctx]
      (let [oid (create-test-ontology! ctx)
            align-oid (dt/default-alignment-section-id oid)
            _ (run-reconcile! ctx oid 1)
            wc-events (events-of-type ctx [:ontology oid]
                                      :ontology/reconcile-window-committed)
            equiv-events (events-of-type ctx [:ontology align-oid]
                                         :ontology/equivalence-recorded)
            window-count (:window-count (first wc-events))
            ;; the CONCEPT windows are the non-terminal watermarks (window-index
            ;; < window-count); the sentinel terminal commit is window-index ==
            ;; window-count (relationships/V18 — no concepts, no equivalences).
            concept-windows (filterv #(< (:window-index %) window-count) wc-events)]
        (is (pos? (count wc-events)) "window-committed events were recorded")
        (doseq [e wc-events]
          (is (int? (:concept-count e))
              (str "window-committed carries :concept-count — got "
                   (pr-str (:concept-count e))))
          (is (int? (:equivalence-count e))
              (str "window-committed carries :equivalence-count — got "
                   (pr-str (:equivalence-count e)))))
        (is (= (count batch-concepts)
               (reduce + (map :concept-count concept-windows)))
            "per-window :concept-count sums to the total drafts landed")
        (is (= (count equiv-events)
               (reduce + (map :equivalence-count wc-events)))
            "per-window :equivalence-count sums to the recorded equivalence events")))))

;; ===========================================================================
;; Cycle 3 — paired start/done phase markers around the long-running
;; deterministic phases (embed / index / container-profiling) so a forensic
;; bounds each phase's wall-clock cost FROM THE STORE ALONE.
;; ===========================================================================

(def non-embeddable-concepts
  ;; The concepts satisfy the public lifecycle, while the explicitly selected
  ;; absent field yields blank embedding/index content. The orchestration and
  ;; markers therefore run without invoking DJL.
  [{:uri "entity:a" :label "Entity A" :description "Synthetic entity A."}
   {:uri "entity:b" :label "Entity B" :description "Synthetic entity B."}])

(defn- phase-markers [ctx oid]
  (events-of-type ctx [:ontology oid] :ontology/phase-marker))

(defn- states-for [markers phase]
  (->> markers (filter #(= phase (:phase %))) (mapv :state)))

(deftest embed-and-index-emit-paired-phase-markers
  (testing "embed+index! emits :embed started+completed and :index
            started+completed markers (each with a label + timestamp), in order,
            readable off the store"
    (with-ctx [ctx]
      (let [oid (create-test-ontology! ctx)
            _ (land! ctx oid non-embeddable-concepts [])
            _ (ei/embed+index! ctx {:ontology-id oid
                                    :embed-fields ["label" "description"]
                                    :embed-batch-fn (fn [_ _]
                                                      {:embeddings []
                                                       :embedded-count 0})
                                    :index-fn (fn [_ _ _ _]
                                                {:index-skipped-reason :test})})
            markers (phase-markers ctx oid)]
        (is (= [:started :completed] (states-for markers :embed))
            "embed phase emits a start THEN a done marker")
        (is (= [:started :completed] (states-for markers :index))
            "index phase emits a start THEN a done marker")
        (doseq [m markers]
          (is (string? (:label m)) "each marker carries a human label")
          (is (string? (:at m)) "each marker carries a timestamp"))
        ;; embed precedes index in the event stream (ordering intact).
        (let [order (mapv (juxt :phase :state) markers)]
          (is (= [[:embed :started] [:embed :completed]
                  [:index :started] [:index :completed]]
                 order)
              "markers appear in phase order: embed pair then index pair"))))))

;; --- container-profiling markers (mirror the w1b fake multi-container source) ---

(defn- rows [header n gens]
  (mapv (fn [i] (into {} (map (fn [h] [h ((gens h) i)]) header))) (range n)))

(def cp-ent-rows
  (rows ["ent-key" "ent-title" "ent-desc"] 64
        {"ent-key"   #(str "E-" %)
         "ent-title" #(str "title-" (mod % 10))
         "ent-desc"  #(str "desc-" (mod % 7))}))

(def cp-long-rows
  (rows ["long-key" "long-elem" "long-scale" "long-value"] 64
        {"long-key"   (fn [_] "K-1")
         "long-elem"  #(str "elem-" (mod % 15))
         "long-scale" #(if (even? %) "IM" "LV")
         "long-value" #(str (+ 1.0 (* 0.13 %)))}))

(def cp-fake-containers [{:name "ent"} {:name "long"}])
(def cp-fake-samples {"ent" cp-ent-rows "long" cp-long-rows})

(defn- cp-paged-windows [all-rows {:keys [offset max-windows window]}]
  (let [all-rows (vec all-rows)
        total (count all-rows)
        offset (or offset 0)
        window (or window 100)
        max-windows (or max-windows 1000000)]
    (loop [o offset, wins [], nwin 0]
      (if (or (>= nwin max-windows) (>= o total))
        wins
        (let [end (min total (+ o window))]
          (recur end
                 (conj wins {:rows (subvec all-rows o end)
                             :next-offset end :exhausted? (>= end total)})
                 (inc nwin)))))))

(deftest container-profiling-emits-paired-phase-markers
  (testing "delegate-select-containers! on a multi-container source emits a
            :container-profiling started+completed pair (the pseo forensic's
            10.5-min uninstrumented gap is now bounded in the store)"
    (with-ctx [ctx]
      (let [oid (create-test-ontology! ctx)]
        ;; stub the OUTER LLM rank delegate so the wiring stays offline; the
        ;; classification + phase markers run regardless.
        (with-redefs [ce/delegate-subbehavior!
                      (fn [& _] {:status :failed :error :stubbed-no-llm})]
          (ce/delegate-select-containers!
           ctx {:ontology-id oid
                :source {:type :excel :path "/does/not/matter.xlsx"}
                :goal "map occupations"
                :list-fn (fn [_] cp-fake-containers)
                :stream-fn (fn [_s c opts]
                             (cp-paged-windows (get cp-fake-samples (:name c)) opts))
                :max-containers 10 :competency-questions []}))
        (let [markers (phase-markers ctx oid)]
          (is (= [:started :completed] (states-for markers :container-profiling))
              "container-profiling emits a start THEN a done marker in order")
          (doseq [m (filter #(= :container-profiling (:phase %)) markers)]
            (is (string? (:label m)) "the profiling marker carries a label")
            (is (string? (:at m)) "the profiling marker carries a timestamp")))))))
