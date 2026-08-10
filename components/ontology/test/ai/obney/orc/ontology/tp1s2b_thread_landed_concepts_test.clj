(ns ai.obney.orc.ontology.tp1s2b-thread-landed-concepts-test
  "TP1-S2b — thread the landed-concept view across reconcile windows (cost-only).

   S2 threaded the blocking-index across the window reduce but left the OTHER
   per-window O(graph) read: `compile-discovery-source!`'s occurrence-merge
   `existing-by-uri` still consulted `:ontology/concepts-by-section` via
   `rmp/project` — a full store re-projection ONCE PER WINDOW (O(landed)/window →
   O(n^2) over a run). This is the LAST per-window read that grows with the landed
   graph. The measured symptom: per-window reconcile intervals RAMP (4.9s → 67s)
   over a 36k-concept pseo build that never finishes.

   The fix mirrors S2's `seed-index`: seed a threaded landed-concepts view ONCE
   before the window reduce from the pre-reconcile `concepts-by-section`
   projection, fold each window's landed concept-created events into it per window
   (reusing the read model's own `concepts-by-section` fold), and read the THREADED
   view (a point-lookup) per window instead of re-projecting. On resume the view
   re-seeds from the projection (crash-consistency / chunk-invariance).

   COST-NOT-OUTCOME (load-bearing): the threaded view is BYTE-IDENTICAL to a full
   `concepts-by-section` projection at every window; a duplicate URI landed in an
   earlier window STILL unions with a later window's re-appearance. Distinct set,
   landed graph, equivalences unchanged. Asserted via the projection / decoded
   events (never a byte-regex)."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.reconcile-subbehavior :as recon]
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
;; Real-Grain harness (mirrors tp1s2_floor_delta_scope_test — no ColBERT/LLM)
;; ---------------------------------------------------------------------------

(defn- make-ctx []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        dir (str "/tmp/tp1s2b-" (random-uuid))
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

(defn- new-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "TP1-S2b fixture " (random-uuid))
         :scope :custom})))

(defn- land!
  ([ctx oid concepts rels]
   (ontology/compile-discovery-source!
    ctx oid {:status :emitted-drafts
             :emitted-concepts concepts :emitted-relationships rels}))
  ([ctx oid concepts rels opts]
   (ontology/compile-discovery-source!
    ctx oid {:status :emitted-drafts
             :emitted-concepts concepts :emitted-relationships rels}
    opts)))

;; ===========================================================================
;; Cycle 1 — the threaded landed-concepts view == a full concepts-by-section
;;           projection after the same N windows (BYTE-PARITY).
;; ===========================================================================

(def ^:private c1-seed
  [{:uri "occupation/registered-nurses" :label "Registered Nurses"
    :description "Nursing occupation" :attributes {:soc "29-1141"}}
   {:uri "occupation/civil-engineers" :label "Civil Engineers"
    :description "Designs infrastructure" :attributes {:soc "17-2051"}}])

(def ^:private c1-window
  [{:uri "occupation/data-scientists" :label "Data Scientists"
    :description "Analyzes data" :attributes {:soc "15-2051"}}
   {:uri "occupation/software-developers" :label "Software Developers"
    :description "Writes software"}])

(deftest c1-threaded-view-equals-projection-byte-parity-test
  (testing "folding a window's landed concept-created events onto a SEED
            concepts-by-section view (via the read model's own `concepts-by-section`
            fold, threaded) yields a section map BYTE-IDENTICAL to a full
            reprojection after landing the same window — the delta-fold reuses the
            read model, so it cannot drift from the projection"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid c1-seed [])
            seed-view (rmp/project ctx :ontology/concepts-by-section)
            ;; land the window; the return MUST carry the landed concept-created
            ;; EVENTS (the delta-fold source for the threaded view).
            result (land! ctx oid c1-window [])
            window-events (:landed-concept-events result)
            full-reproject (rmp/project ctx :ontology/concepts-by-section)
            threaded (rm/concepts-by-section seed-view window-events)]
        (is (seq window-events)
            "compile-discovery-source! RETURNS the landed concept-created events")
        (is (= (get full-reproject oid) (get threaded oid))
            "the THREADED section view (seed + window delta-fold) == the full
             reprojection for this ontology — byte-identical concept maps")
        (is (= full-reproject threaded)
            "and byte-identical for the WHOLE section map (all ontologies)")))))

;; ===========================================================================
;; Cycle 2 — the per-window occurrence-merge read no longer re-projects
;;           concepts-by-section: its projection count is INVARIANT to window
;;           count (threaded, not per-window).
;; ===========================================================================

(defn- count-concepts-by-section-projects
  "Run a windowed resolve-then-commit! over `drafts` at `wsize`, counting how many
   times :ontology/concepts-by-section is PROJECTED (a full store scan)."
  [drafts wsize]
  (with-ctx [ctx]
    (let [oid (new-ontology! ctx)
          cbs-projects (atom 0)
          orig-project rmp/project]
      (with-redefs [rmp/project (fn [c rm-name & more]
                                  (when (= rm-name :ontology/concepts-by-section)
                                    (swap! cbs-projects inc))
                                  (apply orig-project c rm-name more))]
        (recon/resolve-then-commit!
         ctx {:ontology-id oid :concept-drafts drafts
              :relationship-drafts [] :source-uri-sets [] :window-size wsize}))
      {:projects @cbs-projects
       :concepts (count (rm/get-concepts ctx {:ontology-id oid}))})))

(deftest c2-concepts-by-section-projection-count-is-window-count-invariant-test
  (testing "the number of :ontology/concepts-by-section PROJECTIONS (each a full
            store scan) does NOT scale with window count — the landed-concepts view
            is seeded once + folded forward, NOT re-projected per window. At
            window-size 12 (1 window) and window-size 1 (12 windows) the projection
            count is IDENTICAL; the landed graph is byte-identical either way"
    (let [drafts (mapv (fn [i]
                         {:uri (str "occupation/occ-" (format "%03d" i))
                          :label (str "Occupation Alpha" i " Bravo" i)
                          :description (str "distinct occupation " i)})
                       (range 12))
          one-window (count-concepts-by-section-projects drafts 12)   ; 1 window
          many-windows (count-concepts-by-section-projects drafts 1)] ; 12 windows
      (is (= (:projects one-window) (:projects many-windows))
          (str "concepts-by-section projection count is INVARIANT to window count "
               "(threaded, not per-window) — 1-window=" (:projects one-window)
               " vs 12-window=" (:projects many-windows)))
      ;; cost-not-outcome: identical landed graph regardless of chunking.
      (is (= 12 (:concepts one-window) (:concepts many-windows))
          "all 12 distinct drafts landed at both window sizes (none lost/dup)"))))

;; ===========================================================================
;; Cycle 3 — cross-window occurrence-merge UNION through the threaded view.
;;
;; A duplicate URI landed in an earlier window and RE-APPEARING in a later window
;; STILL unions with the earlier window's committed landing (attributes merged, one
;; node) — byte-identical to the intra-batch union a SINGLE-window run performs.
;; This proves the threaded landed-concepts view feeds the occurrence-merge exactly
;; as the per-window `concepts-by-section` re-projection did.
;; ===========================================================================

(defn- attrs-of [ctx oid uri]
  (:attributes (first (filter #(= uri (:uri %))
                              (rm/get-concepts ctx {:ontology-id oid})))))

(deftest c3-cross-window-occurrence-merge-unions-test
  (testing "the SAME URI appearing in TWO different windows unions its attributes
            through the THREADED view (later window ⊕ earlier committed landing) —
            BYTE-IDENTICAL to the intra-batch union a single-window run yields"
    ;; uri-sorted: the two occupation/data-scientists drafts are adjacent, so at
    ;; window-size 1 they land in consecutive (DIFFERENT) windows; the later one
    ;; must union with the earlier window's committed node via the threaded view.
    (let [drafts [{:uri "occupation/data-scientists" :label "Data Scientists"
                   :description "Analyzes data" :attributes {:soc "15-2051"}}
                  {:uri "occupation/data-scientists" :label "Data Scientists"
                   :description "Analyzes data" :attributes {:bls "growing"}}
                  {:uri "occupation/registered-nurses" :label "Registered Nurses"
                   :description "Nursing occupation" :attributes {:soc "29-1141"}}]
          ;; many-windows (wsize 1): the duplicate URI spans two windows.
          many-attrs (with-ctx [ctx]
                       (let [oid (new-ontology! ctx)]
                         (recon/resolve-then-commit!
                          ctx {:ontology-id oid :concept-drafts drafts
                               :relationship-drafts [] :source-uri-sets [] :window-size 1})
                         {:ds (attrs-of ctx oid "occupation/data-scientists")
                          :rn (attrs-of ctx oid "occupation/registered-nurses")
                          :n (count (rm/get-concepts ctx {:ontology-id oid}))}))
          ;; one-window (wsize big): intra-batch union — the byte-parity baseline.
          one-attrs (with-ctx [ctx]
                      (let [oid (new-ontology! ctx)]
                        (recon/resolve-then-commit!
                         ctx {:ontology-id oid :concept-drafts drafts
                              :relationship-drafts [] :source-uri-sets [] :window-size 12})
                        {:ds (attrs-of ctx oid "occupation/data-scientists")
                         :rn (attrs-of ctx oid "occupation/registered-nurses")
                         :n (count (rm/get-concepts ctx {:ontology-id oid}))}))]
      (is (= #{"soc" "bls"} (set (map name (keys (:ds many-attrs)))))
          "the cross-window duplicate UNIONED both windows' attributes (soc + bls)")
      (is (= (:ds one-attrs) (:ds many-attrs))
          "cross-window union (wsize 1) is BYTE-IDENTICAL to the intra-batch union
           (wsize 12) for the duplicated concept")
      (is (= (:rn one-attrs) (:rn many-attrs))
          "the untouched concept is byte-identical either way")
      (is (= 2 (:n one-attrs) (:n many-attrs))
          "the duplicate collapsed to ONE node at both window sizes (2 distinct)"))))

;; ===========================================================================
;; Cycle 4 — RESUME re-seeds the threaded landed-concepts view.
;;
;; A crash after window 0 commits (foo{soc} landed), then resume: the threaded view
;; MUST re-seed from the projection (reflecting window 0). Window 1's re-appearing
;; foo{bls} must STILL union with window 0's committed foo{soc} through the re-seeded
;; view → foo{soc,bls}. If the re-seed were broken (seeded empty), window 1 would NOT
;; find the committed foo and its create-concept would CLOBBER foo{soc} → foo{bls}.
;; The final graph must be byte-identical to a no-crash run.
;; ===========================================================================

(def ^:private c4-drafts
  ;; uri-sorted: the two occupation/data-scientists drafts are adjacent (windows 0,1
  ;; at wsize 1); occupation/registered-nurses is window 2.
  [{:uri "occupation/data-scientists" :label "Data Scientists"
    :description "Analyzes data" :attributes {:soc "15-2051"}}
   {:uri "occupation/data-scientists" :label "Data Scientists"
    :description "Analyzes data" :attributes {:bls "growing"}}
   {:uri "occupation/registered-nurses" :label "Registered Nurses"
    :description "Nursing occupation" :attributes {:soc "29-1141"}}])

(deftest c4-resume-reseeds-threaded-view-same-unions-test
  (testing "a crash after window 0 + resume re-seeds the threaded landed-concepts
            view from the projection; the later-window duplicate STILL unions with
            window 0's committed landing (no clobber, no dup) AND the final graph is
            byte-identical to a no-crash run"
    ;; ---- baseline: no-crash run ----
    (let [baseline
          (with-ctx [ctx]
            (let [oid (new-ontology! ctx)]
              (recon/resolve-then-commit!
               ctx {:ontology-id oid :concept-drafts c4-drafts
                    :relationship-drafts [] :source-uri-sets [] :window-size 1})
              {:ds (attrs-of ctx oid "occupation/data-scientists")
               :uris (set (map :uri (rm/get-concepts ctx {:ontology-id oid})))}))]
      (with-ctx [ctx]
        (let [oid (new-ontology! ctx)
              crashed?
              (try
                (recon/resolve-then-commit!
                 ctx {:ontology-id oid :concept-drafts c4-drafts
                      :relationship-drafts [] :source-uri-sets [] :window-size 1
                      :window-hook (fn [i] (when (= i 0)
                                             (throw (ex-info "crash after window 0" {:i i}))))})
                false
                (catch clojure.lang.ExceptionInfo _ true))
              wm (rmp/project ctx :ontology/reconcile-watermark)
              committed (:committed (val (first wm)))]
          (is crashed? "the injected crash surfaced loudly (threw)")
          (is (= #{0} committed) "exactly window 0 committed before the crash")
          ;; ---- resume (no hook): re-seed the threaded view, finish ----
          (recon/resolve-then-commit!
           ctx {:ontology-id oid :concept-drafts c4-drafts
                :relationship-drafts [] :source-uri-sets [] :window-size 1})
          (let [resumed-ds (attrs-of ctx oid "occupation/data-scientists")
                resumed-uris (set (map :uri (rm/get-concepts ctx {:ontology-id oid})))]
            (is (= #{"soc" "bls"} (set (map name (keys resumed-ds))))
                "post-resume the duplicate STILL unioned (soc + bls) — the re-seeded
                 threaded view reflected window 0's committed landing (no clobber)")
            (is (= (:ds baseline) resumed-ds)
                "the resumed run's duplicated concept is BYTE-IDENTICAL to the
                 no-crash run's")
            (is (= (:uris baseline) resumed-uris)
                "the resumed run's distinct concept set == the no-crash baseline
                 (none lost/duplicated)")))))))
