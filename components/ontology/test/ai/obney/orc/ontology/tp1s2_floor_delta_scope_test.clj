(ns ai.obney.orc.ontology.tp1s2-floor-delta-scope-test
  "TP1-S2 — delta-scope the per-window reconcile LANDING FLOOR (cost-only).

   S1 (grain pre-block) killed the SCORING hump, but the live DISK pseo run still
   times out because the per-window LANDING does O(graph) whole-graph reads that
   re-scan the disk-backed projection every window. Measured (in-memory, n=40 /
   8 windows): 44 es/read FULL-SCANS — each `rmp/project` scans ALL events to
   filter the delta, so the per-window projection reads are O(total-events),
   quadratic over a run.

   The per-window landing (`compile-discovery-source!`, reached per window from
   `resolve-then-commit!`'s window reduce) does FOUR whole-graph reads:
     1. occurrence-merge `existing-by-uri` — `get-concepts {:ontology-id}` then
        `mapcat vals` over ALL concepts, filtered to the ~touched handful.
        → SEAM 1: point-lookup the already-computed touched-URI set. O(touched).
     2. `pre-existing-triples` — `get-relationships` materializes ALL relationships
        every window, but reconcile windows land concepts-only (rels deferred), so
        `validated-relationships` is EMPTY and the whole read is unused waste.
        → guard: only read when there ARE relationship drafts.
     3. `ensure-referential-integrity!` — `get-concepts {}` UNSCOPED whole-graph
        read every window, but `relationship-drafts` is EMPTY so `endpoints` is
        empty and the result is the empty-integrity map regardless.
        → guard: short-circuit to the empty-integrity result when no rel drafts.
     4. blocking-index reprojection (`resolve-then-commit!`) — `rmp/project
        :ontology/blocking-index` re-scans every window.
        → SEAM 2: THREAD the index across the window reduce; fold ONLY the
          just-committed window's concept-created events (reusing the read model's
          own `blocking-index*` fold); re-seed from a full projection once at run
          start (and on resume).

   COST-NOT-OUTCOME (load-bearing): the distinct concept set, landed graph,
   equivalences, and candidate NEIGHBORHOODS are byte-identical before/after. S2
   changes only WHERE the same data is read from, never WHICH concepts/pairs
   result. Asserted via the projection / DECODED events (never a byte-regex)."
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
;; Real-Grain harness (mirrors resolve_then_commit_test — no ColBERT/LLM)
;; ---------------------------------------------------------------------------

(defn- make-ctx []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        dir (str "/tmp/tp1s2-" (random-uuid))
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
    ctx {:name (str "TP1-S2 fixture " (random-uuid))
         :scope :custom})))

(defn- land! [ctx oid concepts rels]
  (ontology/compile-discovery-source!
   ctx oid {:status :emitted-drafts
            :emitted-concepts concepts :emitted-relationships rels}))

;; Whole-graph occurrence-merge read the OLD path used, kept here as the
;; byte-parity BASELINE the point-lookup must reproduce exactly.
(defn- existing-by-uri-whole-graph [ctx oid touched-uris]
  (into {} (comp (filter #(and (= oid (:ontology-id %))
                               (contains? touched-uris (:uri %))))
                 (map (juxt :uri identity)))
        (rm/get-concepts ctx {:ontology-id oid})))

(defn- blocking-index-fingerprint
  "The buckets + by-uri + bands-of of an ontology's blocking index — the parts
   candidate NEIGHBORHOODS are read from. (::id->loc is intentionally excluded:
   the handoff scopes byte-parity to buckets/by-uri/bands-of, and resolve-batch
   never reads ::id->loc.)"
  [index oid]
  (select-keys (get index oid) [:buckets :by-uri :bands-of]))

;; ===========================================================================
;; Cycle 1 — SEAM 1: point-lookup existing-by-uri (O(touched), not O(graph))
;; ===========================================================================

(def ^:private seam1-seed
  [{:uri "occupation/registered-nurses" :label "Registered Nurses"
    :description "Nursing occupation" :attributes {:soc "29-1141"}}
   {:uri "occupation/civil-engineers" :label "Civil Engineers"
    :description "Designs infrastructure" :attributes {:soc "17-2051"}}
   {:uri "occupation/software-developers" :label "Software Developers"
    :description "Writes software" :attributes {:soc "15-1252"}}])

(deftest seam1-get-concepts-by-uris-byte-parity-test
  (testing "get-concepts-by-uris returns the SAME {uri concept} map as the
            whole-graph occurrence-merge read filtered to the touched URIs —
            for a touched set mixing existing + non-existing URIs"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid seam1-seed [])
            touched #{"occupation/registered-nurses"      ; exists
                      "occupation/software-developers"    ; exists
                      "occupation/does-not-exist"}        ; absent
            baseline (existing-by-uri-whole-graph ctx oid touched)
            point-lookup (rm/get-concepts-by-uris ctx oid touched)]
        (is (= #{"occupation/registered-nurses" "occupation/software-developers"}
               (set (keys baseline)))
            "sanity: the whole-graph baseline keeps only the touched URIs that exist")
        (is (= baseline point-lookup)
            "point-lookup existing-by-uri is BYTE-IDENTICAL to the whole-graph read")))))

(deftest seam1-empty-touched-and-fresh-graph-test
  (testing "edge cases: empty touched set → {}, and a fresh (empty) graph → {}"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)]
        (is (= {} (rm/get-concepts-by-uris ctx oid #{}))
            "empty touched set yields {}")
        (land! ctx oid seam1-seed [])
        (is (= {} (rm/get-concepts-by-uris ctx oid #{"nope/absent"}))
            "no touched URI exists → {}")))))

;; ===========================================================================
;; Cycle 1b — the per-window LANDING no longer whole-graph-reads.
;;
;; compile-discovery-source! over a concept-only window (the reconcile per-window
;; shape) invokes NEITHER get-concepts (seam 1's {:ontology-id} occurrence read
;; NOR ensure-referential-integrity!'s {} unscoped read) NOR get-relationships —
;; while landing a BYTE-IDENTICAL concept set. Counted-read seam: spy on the
;; whole-graph read fns and assert ZERO invocations from the landing.
;; ===========================================================================

(def ^:private window-drafts
  [{:uri "occupation/data-scientists" :label "Data Scientists"
    :description "Analyzes data"}
   {:uri "occupation/registered-nurses" :label "Registered Nurses"
    :description "Nursing occupation" :attributes {:bls "growing"}}]) ; shared-URI re-mint

(deftest landing-does-no-whole-graph-reads-counted-test
  (testing "a concept-only compile-discovery-source! (reconcile per-window shape,
            EMPTY rels) does NO whole-graph reads: zero get-concepts (either
            scoping) and zero get-relationships — yet lands the SAME concepts as a
            run WITHOUT the spy (byte-parity)"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid seam1-seed [])
            gc (atom 0)
            gr (atom 0)
            orig-gc rm/get-concepts
            orig-gr rm/get-relationships]
        (with-redefs [rm/get-concepts (fn [c & more]
                                        (swap! gc inc)
                                        (apply orig-gc c more))
                      rm/get-relationships (fn [c] (swap! gr inc) (orig-gr c))]
          (land! ctx oid window-drafts []))
        (is (zero? @gc)
            (str "the concept-only landing does ZERO whole-graph get-concepts reads "
                 "(seam 1 point-lookup + #3 empty-rels guard) — got " @gc))
        (is (zero? @gr)
            (str "the concept-only landing does ZERO get-relationships reads "
                 "(#2 empty-rels guard) — got " @gr))
        ;; byte-parity: the shared-URI re-mint collapsed (union), the new draft landed.
        (let [by-uri (into {} (map (juxt :uri identity))
                           (rm/get-concepts ctx {:ontology-id oid}))
              rn (get by-uri "occupation/registered-nurses")]
          (is (some? (get by-uri "occupation/data-scientists"))
              "the new draft landed")
          (is (= #{"soc" "bls"} (set (map name (keys (:attributes rn)))))
              "the shared-URI re-mint UNIONED attributes (occurrence-merge preserved)"))))))

(deftest landing-still-mints-implied-endpoints-when-rels-present-test
  (testing "the #2/#3 empty-rels guards are EMPTY-INPUT only: a landing WITH a
            relationship whose endpoint is unminted STILL auto-mints the implied
            endpoint (referential integrity preserved when rels ARE present)"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid [{:uri "occupation/data-scientists" :label "Data Scientists"
                               :description "Analyzes data"}] [])
            _ (ontology/compile-discovery-source!
               ctx oid {:status :emitted-drafts
                        :emitted-concepts []
                        :emitted-relationships
                        [{:source-uri "occupation/data-scientists"
                          :target-uri "skill/statistics"   ; unminted endpoint
                          :predicate "skos:related"}]})
            by-uri (into {} (map (juxt :uri identity))
                         (rm/get-concepts ctx {:ontology-id oid}))]
        (is (some? (get by-uri "skill/statistics"))
            "the dangling endpoint was auto-minted (integrity preserved with rels present)")))))

;; ===========================================================================
;; Cycle 2 — SEAM 2: threaded blocking index == full reprojection (byte-parity)
;; ===========================================================================

(def ^:private idx-seed
  [{:uri "occupation/registered-nurses" :label "Registered Nurses"
    :description "Nursing occupation"}
   {:uri "occupation/civil-engineers" :label "Civil Engineers"
    :description "Designs infrastructure"}])

(def ^:private idx-window
  [{:uri "occupation/data-scientists" :label "Data Scientists"
    :description "Analyzes data"}
   {:uri "occupation/software-developers" :label "Software Developers"
    :description "Writes software"}])

(deftest seam2-threaded-fold-equals-reprojection-byte-parity-test
  (testing "folding a window's concept-created events onto a SEED index (via the
            read model's own `blocking-index` fold, threaded) yields buckets +
            by-uri + bands-of BYTE-IDENTICAL to a full reprojection after landing
            the same window — the delta-fold reuses the read model, so it cannot
            drift"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid idx-seed [])
            seed-index (rmp/project ctx :ontology/blocking-index)
            ;; land the window, capture its concept-created event bodies from the
            ;; landing's return (cycle 2b's contract), and reproject.
            result (land! ctx oid idx-window [])
            window-events (:landed-concept-events result)
            full-reproject (rmp/project ctx :ontology/blocking-index)
            threaded (rm/blocking-index seed-index window-events)]
        (is (seq window-events)
            "compile-discovery-source! RETURNS the landed concept-created events
             (the delta-fold source for the threaded index)")
        (is (= (blocking-index-fingerprint full-reproject oid)
               (blocking-index-fingerprint threaded oid))
            "the THREADED index (seed ⊕ window delta-fold) == the full reprojection
             — buckets + by-uri + bands-of byte-identical")))))

(defn- count-blocking-index-projects
  "Run a windowed resolve-then-commit! over `drafts` at `wsize`, counting how many
   times :ontology/blocking-index is PROJECTED (a full es/read scan)."
  [drafts wsize]
  (with-ctx [ctx]
    (let [oid (new-ontology! ctx)
          bi-projects (atom 0)
          orig-project rmp/project]
      (with-redefs [rmp/project (fn [c rm-name & more]
                                  (when (= rm-name :ontology/blocking-index)
                                    (swap! bi-projects inc))
                                  (apply orig-project c rm-name more))]
        (recon/resolve-then-commit!
         ctx {:ontology-id oid :concept-drafts drafts
              :relationship-drafts [] :source-uri-sets [] :window-size wsize}))
      {:projects @bi-projects
       :concepts (count (rm/get-concepts ctx {:ontology-id oid}))
       :index-by-uri (count (:by-uri (get (rmp/project ctx :ontology/blocking-index) oid)))})))

(deftest seam2-blocking-index-projection-count-is-window-count-invariant-test
  (testing "the number of :ontology/blocking-index PROJECTIONS (each a full store
            scan) does NOT scale with window count — the threaded index is seeded
            once + folded forward, NOT re-projected per window. At window-size 12
            (1 window) and window-size 1 (12 windows) the projection count is
            IDENTICAL and small; the landed graph is byte-identical either way."
    (let [drafts (mapv (fn [i]
                         {:uri (str "occupation/occ-" (format "%03d" i))
                          :label (str "Occupation Alpha" i " Bravo" i)
                          :description (str "distinct occupation " i)})
                       (range 12))
          one-window (count-blocking-index-projects drafts 12)   ; 1 window
          many-windows (count-blocking-index-projects drafts 1)] ; 12 windows
      (is (= (:projects one-window) (:projects many-windows))
          (str "blocking-index projection count is INVARIANT to window count "
               "(threaded, not per-window) — 1-window=" (:projects one-window)
               " vs 12-window=" (:projects many-windows)))
      (is (<= (:projects many-windows) 2)
          (str "and it is a small per-INVOCATION constant (seed + report), not "
               "per-window — got " (:projects many-windows) " over 12 windows"))
      ;; cost-not-outcome: identical landed graph + index regardless of chunking.
      (is (= 12 (:concepts one-window) (:concepts many-windows))
          "all 12 distinct drafts landed at both window sizes (none lost/dup)")
      (is (= 12 (:index-by-uri one-window) (:index-by-uri many-windows))
          "the reprojected blocking index has all 12 concepts at both window sizes"))))

(deftest seam2-cross-window-dedup-preserved-via-threaded-index-test
  (testing "COST-NOT-OUTCOME neighborhoods: a later-window near-match STILL merges
            with an earlier-window committed concept through the THREADED index (an
            equivalence, not a duplicate) — proving the threaded index reflects
            prior windows exactly as a per-window reprojection did"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            ;; uri-sorted: occupation/civil-engineers (w0) BEFORE srcX/civil-engineer
            ;; (a later window at window-size 1).
            drafts [{:uri "occupation/civil-engineers" :label "Civil Engineers"
                     :description "Designs infrastructure"}
                    {:uri "srcX/civil-engineer" :label "Civil Engineer"
                     :description "Designs infrastructure"}]
            _ (recon/resolve-then-commit!
               ctx {:ontology-id oid :concept-drafts drafts
                    :relationship-drafts []
                    :source-uri-sets [{:source :a :uris #{"occupation/civil-engineers"}}
                                      {:source :b :uris #{"srcX/civil-engineer"}}]
                    :window-size 1})
            after (rm/get-concepts ctx {:ontology-id oid})
            ce-nodes (filter #(#{"occupation/civil-engineers" "srcX/civil-engineer"} (:uri %)) after)
            equivs (rm/get-equivalences ctx (dt/default-alignment-section-id oid))]
        (is (= 2 (count ce-nodes)) "the near-match is kept as its own node (not collapsed)")
        (is (contains? (set (:equivalent-class equivs))
                       #{"occupation/civil-engineers" "srcX/civil-engineer"})
            "a CROSS-WINDOW equivalence links the later draft to the earlier
             committed concept via the THREADED index")))))

;; ===========================================================================
;; Cycle 3 — RESUME re-seeds the threaded index (crash-consistency).
;;
;; A crash after window 0 commits, then resume: the threaded index re-seeds from
;; the PROJECTION (which reflects the committed window 0). The later-window
;; near-match must STILL merge with window 0's committed concept through the
;; re-seeded index — same neighborhoods, no lost/duplicated candidates. If the
;; re-seed were broken (e.g. seeded empty), the later window would not find the
;; committed concept and would MINT a duplicate instead of an equivalence.
;; ===========================================================================

(def ^:private resume-drafts
  ;; uri-sorted: occupation/civil-engineers (w0) BEFORE srcX/civil-engineer (w1).
  [{:uri "occupation/civil-engineers" :label "Civil Engineers"
    :description "Designs infrastructure"}
   {:uri "srcX/civil-engineer" :label "Civil Engineer"
    :description "Designs infrastructure"}])

(def ^:private resume-suris
  [{:source :a :uris #{"occupation/civil-engineers"}}
   {:source :b :uris #{"srcX/civil-engineer"}}])

(deftest seam2-resume-reseeds-threaded-index-same-neighborhoods-test
  (testing "a crash after window 0 + resume re-seeds the threaded index from the
            projection; the later-window near-match STILL merges with window 0's
            committed concept (cross-window equivalence, no duplicate) AND the
            final blocking index is byte-identical to a no-crash run"
    ;; ---- baseline: no-crash run ----
    (let [base-index
          (with-ctx [ctx]
            (let [oid-base (new-ontology! ctx)]
            (recon/resolve-then-commit!
             ctx {:ontology-id oid-base :concept-drafts resume-drafts
                  :relationship-drafts [] :source-uri-sets resume-suris :window-size 1})
            (blocking-index-fingerprint
             (rmp/project ctx :ontology/blocking-index) oid-base)))]
      (with-ctx [ctx]
        (let [oid (new-ontology! ctx)
              ;; ---- crash right after window 0's watermark commits ----
              crashed?
              (try
                (recon/resolve-then-commit!
                 ctx {:ontology-id oid :concept-drafts resume-drafts
                      :relationship-drafts [] :source-uri-sets resume-suris :window-size 1
                      :window-hook (fn [i] (when (= i 0)
                                             (throw (ex-info "crash after window 0" {:i i}))))})
                false
                (catch clojure.lang.ExceptionInfo _ true))
              wm (rmp/project ctx :ontology/reconcile-watermark)
              committed (:committed (val (first wm)))]
          (is crashed? "the injected crash surfaced loudly (threw)")
          (is (= #{0} committed) "exactly window 0 committed before the crash")
          ;; ---- resume (no hook): re-seed the threaded index, finish ----
          (recon/resolve-then-commit!
           ctx {:ontology-id oid :concept-drafts resume-drafts
                :relationship-drafts [] :source-uri-sets resume-suris :window-size 1})
          (let [after (rm/get-concepts ctx {:ontology-id oid})
                ce-nodes (filter #(#{"occupation/civil-engineers" "srcX/civil-engineer"}
                                    (:uri %)) after)
                equivs (rm/get-equivalences ctx (dt/default-alignment-section-id oid))
                resumed-index (blocking-index-fingerprint
                               (rmp/project ctx :ontology/blocking-index) oid)]
            (is (= 2 (count ce-nodes))
                "both concepts kept as distinct nodes after resume (no duplicate minted)")
            (is (contains? (set (:equivalent-class equivs))
                           #{"occupation/civil-engineers" "srcX/civil-engineer"})
                "the CROSS-WINDOW equivalence STILL forms post-resume — the threaded
                 index re-seeded from the projection reflects window 0")
            (is (= base-index resumed-index)
                "the resumed run's final blocking index (buckets/by-uri/bands-of) is
                 BYTE-IDENTICAL to the no-crash run's")))))))
