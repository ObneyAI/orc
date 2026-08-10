(ns ai.obney.orc.ontology.resolve-then-commit-test
  "SL-B1 + SL-B2 (ADR-0005) — RESOLVE-identity-then-COMMIT, WINDOWED + RESUMABLE.

   The resolver (`identity-resolution`) resolves each draft's identity IN MEMORY
   against the persisted blocking index + the already-resolved batch, BEFORE any
   landing event; `resolve-then-commit!` commits only the resolved result.

   SL-B1 established the resolver + commit machinery (resolve-draft / resolve-batch
   / broader-fold / commit-parity / nothing-un-reconciled-visible / loud-fail —
   the cycles below). SL-B2 WINDOWS the commit into bounded, RESUMABLE chunks. The
   load-bearing SL-B2 acceptance gates, proven here with a DIFFERENTIAL over a REAL
   in-memory Grain store (real commands → events → projection; no bare appends;
   state asserted by reading the projection back — Discipline #7):

     - CHUNK-INVARIANCE: a windowed run is BYTE-IDENTICAL to the un-chunked SL-B1
       run at ANY window size (1, intermediate, all), with dedup complete across
       window boundaries (a later window's draft merges with an earlier window's
       committed concept via the index-folded commit).
     - CRASH-CONSISTENCY: a failure after window K commits resumes at K+1 (the
       durable watermark is honored) — window K is neither double- nor
       half-committed, and the final state is byte-identical to a no-failure run.

   NOTE: the retired land-then-reconcile path (`reconcile-drafts!`) was the SL-B1
   verdict-invariance BASELINE; it retired with the SL-B2 production cutover, so
   the un-chunked resolve-then-commit! (window = all) is now the byte-invariance
   baseline the windowed run is differenced against."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.orc-service.interface :as dsl]
            [ai.obney.orc.ontology.core.reconcile-subbehavior :as recon]
            [ai.obney.orc.ontology.core.identity-resolution :as idres]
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
;; Real-Grain harness (mirrors reconcile_subbehavior_test — no ColBERT/LLM)
;; ---------------------------------------------------------------------------

(defn- make-ctx []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        dir (str "/tmp/slb1-" (random-uuid))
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
    ctx {:name (str "Resolve-then-commit fixture " (random-uuid))
         :scope :custom})))

(defn- land! [ctx oid concepts rels]
  (ontology/compile-discovery-source!
   ctx oid {:status :emitted-drafts
            :emitted-concepts concepts :emitted-relationships rels}))

(defn- graph-state
  "The NORMALIZED final graph state the verdict-invariance gate compares:
   concepts (uri/label/description/attributes/broader), relationships
   (source/target/predicate), and equivalences (kind → set-of-URI-pair-sets, an
   order-independent set). Read off the projection (Discipline #7)."
  [ctx oid]
  {:concepts (->> (rm/get-concepts ctx {:ontology-id oid})
                  (map #(-> (select-keys % [:uri :label :description :attributes])
                            (assoc :broader (set (:broader %)))))
                  (sort-by :uri) vec)
   :relationships (->> (rm/get-relationships ctx)
                       (filter #(= oid (:ontology-id %)))
                       (map #(select-keys % [:source-uri :target-uri :predicate]))
                       (sort-by (juxt :source-uri :target-uri :predicate)) vec)
   :equivalences (rm/get-equivalences ctx (dt/default-alignment-section-id oid))})

;; ===========================================================================
;; Cycle 1 — resolve-draft: merge / mint / T-identity (key IS identity)
;; ===========================================================================

(defn- build-index [ctx oid concepts]
  (land! ctx oid concepts [])
  (rmp/project ctx :ontology/blocking-index))

(deftest resolve-draft-merge-mint-and-t-identity-test
  (testing "resolve-draft against a persisted index: a surface-variant draft
            merges into the right target; a distinct draft mints; a same-scheme
            different-key draft mints (key IS identity — T-identity never merges)"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            index (build-index ctx oid
                               [{:uri "occupation/registered-nurses" :label "Registered Nurses"
                                 :description "Nursing occupation"}])
            merge-draft {:uri "src2/registered-nurse" :label "Registered Nurse"
                         :description "Nursing occupation"}
            distinct-draft {:uri "occupation/civil-engineers" :label "Civil Engineers"
                            :description "Designs infrastructure"}
            identity-draft {:uri "occupation/registered-nurses-2019" :label "Registered Nurses"
                            :description "Nursing occupation"}
            r-merge (idres/resolve-draft index oid merge-draft [] {})
            r-distinct (idres/resolve-draft index oid distinct-draft [] {})
            r-identity (idres/resolve-draft index oid identity-draft [] {})]
        (is (= :merge-into (:decision r-merge)) "surface-variant draft resolves :merge-into")
        (is (= "occupation/registered-nurses"
               (:target-uri (first (:merges r-merge))))
            "merges into the right existing target")
        (is (= :mint-new (:decision r-distinct)) "a genuinely-distinct draft mints")
        (is (= :mint-new (:decision r-identity))
            "same-scheme different-key (occupation/…) mints — key IS identity (T-identity)")))))

;; ===========================================================================
;; Cycle 2 — intra-batch dedup (the second duplicate merges into the first mint)
;; ===========================================================================

(deftest resolve-batch-intra-batch-dedup-test
  (testing "two duplicate drafts in ONE batch over an EMPTY graph: the first mints,
            the second merges into the first's URI (blocked against the batch, not
            just the store)"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            index (build-index ctx oid [])
            drafts [{:uri "srcA/data-scientist" :label "Data Scientist" :description "Analyzes data"}
                    {:uri "srcB/data-scientists" :label "Data Scientists" :description "Analyzes data"}]
            res (idres/resolve-batch index oid drafts #{} {})
            by-uri (into {} (map (juxt :uri identity) (:decisions res)))]
        ;; deterministic order is by :uri → srcA before srcB
        (is (= ["srcA/data-scientist" "srcB/data-scientists"] (:order res))
            "resolution order is deterministic (by draft :uri)")
        (is (= :mint-new (:decision (get by-uri "srcA/data-scientist"))) "first mints")
        (is (= :merge-into (:decision (get by-uri "srcB/data-scientists")))
            "the second draft merges IN-BATCH")
        (is (= "srcA/data-scientist"
               (:target-uri (first (:merges (get by-uri "srcB/data-scientists")))))
            "the second merges into the first's minted URI")))))

(deftest resolve-batch-intra-batch-dedup-survives-noise-test
  (testing "SL-B4 — the intra-batch dedup is a BUCKETED neighborhood lookup (not a
            flat scan of every prior draft): an in-batch near-match pair STILL
            merges even when the batch also carries many band-DISJOINT noise drafts
            the resolver must never compare it against. Proves the intra-batch
            bucketing preserves the in-batch merge while dropping the O(n^2) scan."
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            index (build-index ctx oid [])
            ;; band-DISJOINT noise (distinct multi-word labels) sorted around the
            ;; near-match pair so a flat scan would compare the pair against all of
            ;; them; a bucketed lookup compares only the band-sharing member.
            noise (mapv (fn [i]
                          {:uri (str "noise/item-" (format "%03d" i))
                           :label (str "Alpha" i " Bravo" i " Charlie" i)
                           :description (str "unrelated concept " i)})
                        (range 200))
            pair [{:uri "srcA/data-scientist" :label "Data Scientist"
                   :description "Analyzes data"}
                  {:uri "srcB/data-scientists" :label "Data Scientists"
                   :description "Analyzes data"}]
            drafts (into noise pair)
            res (idres/resolve-batch index oid drafts #{} {})
            by-uri (into {} (map (juxt :uri identity) (:decisions res)))]
        (is (= :mint-new (:decision (get by-uri "srcA/data-scientist")))
            "the first of the near-match pair mints")
        (is (= :merge-into (:decision (get by-uri "srcB/data-scientists")))
            "the second still merges IN-BATCH via the bucketed neighborhood (amid 200 noise drafts)")
        (is (= "srcA/data-scientist"
               (:target-uri (first (:merges (get by-uri "srcB/data-scientists")))))
            "it merges into the first's minted URI")
        (is (every? #(= :mint-new (:decision %))
                    (vals (select-keys by-uri (map :uri noise))))
            "every band-disjoint noise draft mints (no spurious merge from the bucketed scan)")))))

;; ===========================================================================
;; Cycle 4 — edge-sourced :broader fold: T1 disjointness parity
;; ===========================================================================

(deftest broader-edge-fold-gives-t1-verdict-parity-test
  (testing "a draft whose disjointness-determining :broader arrives as an in-batch
            skos:broader relationship-draft resolves with the SAME T1 verdict as if
            the broader were already on the draft (fold-in-batch-broader restores
            the broader T1 reads)"
    (let [concept-drafts [{:uri "alpha/thing" :label "Widget A" :description "a widget"}]
          rel-drafts [{:source-uri "alpha/thing" :target-uri "class/hardware"
                       :predicate "skos:broader"}]
          folded (idres/fold-in-batch-broader concept-drafts rel-drafts)]
      (is (= #{"class/hardware"} (:broader (first folded)))
          "the in-batch skos:broader edge is folded into the draft's :broader")
      ;; T1 parity: a disjointness map making the draft's broader disjoint from a
      ;; candidate's broader must KEEP them distinct — reading the FOLDED broader.
      ;; (different URI schemes so T-identity does NOT pre-empt the T1 test.)
      (let [disjointness {"class/hardware" #{"class/software"}
                          "class/software" #{"class/hardware"}}
            draft (first folded)
            candidate {:uri "beta/other" :label "Widget A" :description "a widget"
                       :broader ["class/software"]}
            pf-folded (idres/resolve-draft
                       {} nil draft [candidate] disjointness)
            ;; without the fold the draft has NO broader → T1 cannot fire → it would
            ;; survive to the string tiers and MERGE (identical labels).
            unfolded (first concept-drafts)
            pf-unfolded (idres/resolve-draft
                         {} nil unfolded [candidate] disjointness)]
        (is (= :mint-new (:decision pf-folded))
            "WITH the folded broader, T1 disjointness KEEPS the draft distinct (mint-new)")
        (is (= :merge-into (:decision pf-unfolded))
            "WITHOUT the fold the same draft would wrongly merge (proving the fold is load-bearing for T1)")))))

;; ===========================================================================
;; Cycle 5 — VERDICT-INVARIANCE differential (THE load-bearing acceptance gate)
;; ===========================================================================

(def seed-concepts
  [{:uri "occupation/registered-nurses" :label "Registered Nurses"
    :description "Nursing occupation" :attributes {:soc "29-1141"}}
   {:uri "program/nursing-bsn" :label "Nursing BSN"
    :description "Bachelor of Science in Nursing" :attributes {:cip "51.3801"}}])

(def batch-concepts
  ;; (a) shared-URI re-mint (collapses via union) ; (b) near-match different-URI
  ;; (kept + equivalence) ; (c) genuinely-distinct mint ; (d) a second batch dup.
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
    :predicate "skos:related"}])

(def source-uri-sets
  [{:source :a :uris #{"occupation/registered-nurses" "occupation/civil-engineers"}}
   {:source :b :uris #{"src2/registered-nurse" "srcX/civil-engineer"}}])

(defn- run-rtc
  "Run WINDOWED resolve-then-commit! over a FRESH store seeded with `seed`, at the
   given `window-size` (nil → the default = one window for these small batches),
   then read the normalized final graph state back. The SL-B2 chunk-invariance
   differential compares this across window sizes."
  ([_requested-oid seed batch rels suris window-size]
   (with-ctx [ctx]
     (let [oid (new-ontology! ctx)]
       (land! ctx oid seed [])
       (recon/resolve-then-commit!
        ctx (cond-> {:ontology-id oid
                     :concept-drafts batch
                     :relationship-drafts rels
                     :source-uri-sets suris}
              window-size (assoc :window-size window-size)))
       (graph-state ctx oid)))))

;; ===========================================================================
;; Cycle 1 + 3 — CHUNK-INVARIANCE: a WINDOWED run is BYTE-IDENTICAL to the
;; un-chunked run at ANY window size (1, intermediate, all). THE load-bearing
;; SL-B2 acceptance gate (the un-chunked SL-B1 resolve-then-commit! is the
;; baseline; windowing must reproduce it byte-for-byte).
;; ===========================================================================

(deftest chunk-invariance-across-window-sizes-test
  (testing "windowed resolve-then-commit! is byte-identical to the un-chunked run
            at window sizes 1, 2 (intermediate), and all — final concepts,
            relationships, AND equivalences identical (dedup complete across
            window boundaries via the committed blocking index)"
    (let [oid (random-uuid)
          all (run-rtc oid seed-concepts batch-concepts batch-relationships
                       source-uri-sets nil)      ; one window (un-chunked SL-B1)
          w1  (run-rtc oid seed-concepts batch-concepts batch-relationships
                       source-uri-sets 1)        ; every draft its own window
          w2  (run-rtc oid seed-concepts batch-concepts batch-relationships
                       source-uri-sets 2)]       ; intermediate
      (is (= (:concepts all) (:concepts w1)) "CONCEPTS byte-identical at window size 1")
      (is (= (:relationships all) (:relationships w1)) "RELATIONSHIPS byte-identical at window size 1")
      (is (= (:equivalences all) (:equivalences w1))
          "EQUIVALENCES byte-identical at window size 1 (cross-window dedup complete)")
      (is (= all w1) "the ENTIRE normalized graph state is byte-identical at window size 1")
      (is (= all w2) "the ENTIRE normalized graph state is byte-identical at window size 2"))))

;; ===========================================================================
;; Cycle 2 — CROSS-WINDOW DEDUP: a draft in a LATER window merges with a concept
;; committed by an EARLIER window (via the updated blocking index), producing an
;; S08 equivalence — NOT a duplicate concept.
;; ===========================================================================

(deftest cross-window-dedup-merges-via-committed-index-test
  (testing "at window size 1, the uri-sorted batch places `occupation/civil-engineers`
            (window 0, mints) BEFORE `srcX/civil-engineer` (a later window). The
            later near-match draft must merge with the EARLIER committed concept
            through the index-folded commit — an equivalence, not a duplicate."
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid seed-concepts [])
            _ (recon/resolve-then-commit!
               ctx {:ontology-id oid
                    :concept-drafts batch-concepts
                    :relationship-drafts batch-relationships
                    :source-uri-sets source-uri-sets
                    :window-size 1})
            after (rm/get-concepts ctx {:ontology-id oid})
            ce-nodes (filter #(#{"occupation/civil-engineers" "srcX/civil-engineer"} (:uri %)) after)
            equivs (rm/get-equivalences ctx (dt/default-alignment-section-id oid))]
        (is (= 2 (count ce-nodes))
            "the near-match is KEPT as its own node (near-match → equivalence, not collapse)")
        (is (contains? (set (:equivalent-class equivs))
                       #{"occupation/civil-engineers" "srcX/civil-engineer"})
            "a CROSS-WINDOW S08 equivalence links the later draft to the earlier committed concept")))))

;; ===========================================================================
;; Cycle 4 — CRASH-CONSISTENCY: a failure AFTER window K commits resumes at K+1;
;; the final state is byte-identical to a no-failure run; window K is neither
;; double- nor half-committed (the watermark is honored).
;; ===========================================================================

(deftest crash-consistency-resume-is-byte-identical-test
  (testing "inject a failure right after window 1 commits (its watermark written);
            re-enter (no hook) → resume at window 2 → final graph state
            BYTE-IDENTICAL to a no-failure run; the watermark records exactly the
            committed windows before the crash"
    (let [oid (random-uuid)
          no-fail (run-rtc oid seed-concepts batch-concepts batch-relationships
                           source-uri-sets 1)]
      (with-ctx [ctx]
        (let [oid (new-ontology! ctx)]
          (land! ctx oid seed-concepts [])
        ;; ---- crash AFTER window 1's watermark commits ----
        (let [crashed?
              (try
                (recon/resolve-then-commit!
                 ctx {:ontology-id oid
                      :concept-drafts batch-concepts
                      :relationship-drafts batch-relationships
                      :source-uri-sets source-uri-sets
                      :window-size 1
                      :window-hook (fn [i] (when (= i 1)
                                             (throw (ex-info "injected crash after window 1" {:window i}))))})
                false
                (catch clojure.lang.ExceptionInfo _ true))
              wm (rmp/project ctx :ontology/reconcile-watermark)
              committed (:committed (val (first wm)))]
          (is crashed? "the injected failure surfaced LOUDLY (threw)")
          (is (= #{0 1} committed)
              "exactly windows 0 and 1 were durably committed before the crash (K=1)")
          ;; ---- RESUME (no hook) — must skip windows 0,1 and finish ----
          (recon/resolve-then-commit!
           ctx {:ontology-id oid
                :concept-drafts batch-concepts
                :relationship-drafts batch-relationships
                :source-uri-sets source-uri-sets
                :window-size 1})
          (let [resumed (graph-state ctx oid)]
            (is (= (:concepts no-fail) (:concepts resumed))
                "CONCEPTS byte-identical after resume (window 1 not double-committed → no duplicates)")
            (is (= (:equivalences no-fail) (:equivalences resumed))
                "EQUIVALENCES byte-identical after resume (no lost/duplicated merges)")
            (is (= no-fail resumed)
                "the ENTIRE normalized graph state is byte-identical to the no-failure run"))))))))

;; ===========================================================================
;; Cycle 5 — RESUME skips already-committed windows (watermark honored; no
;; re-resolve of committed drafts).
;; ===========================================================================

(deftest resume-skips-already-committed-windows-test
  (testing "re-invoking a FULLY-committed run is a graph no-op AND re-resolves
            NOTHING — the watermark skips every committed window (+ the terminal
            commit)"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid seed-concepts [])
            _ (recon/resolve-then-commit!
               ctx {:ontology-id oid :concept-drafts batch-concepts
                    :relationship-drafts batch-relationships
                    :source-uri-sets source-uri-sets :window-size 1})
            g1 (graph-state ctx oid)
            report2 (recon/resolve-then-commit!
                     ctx {:ontology-id oid :concept-drafts batch-concepts
                          :relationship-drafts batch-relationships
                          :source-uri-sets source-uri-sets :window-size 1})
            g2 (graph-state ctx oid)]
        (is (= :success (:status report2)) "the resumed no-op run still reports :success")
        (is (empty? (:decisions (:resolution report2)))
            "NO window was re-resolved (every window already committed — watermark honored)")
        (is (= g1 g2) "re-invoking a fully-committed run leaves the graph byte-identical (no double-commit)")))))

;; ===========================================================================
;; Cycle 7 — COMPOSE CHECK: the SL-B3 well-formedness guard STILL FIRES in the
;; windowed path (it lives at the shared `compile-discovery-source!` landing gate
;; every window lands through). The SL-A2 grain floor is UPSTREAM (the model
;; step, unchanged by windowing) so it composes trivially — this asserts the
;; landing-gate guard, the one windowing routes through.
;; ===========================================================================

(deftest wellformedness-guard-still-fires-in-windowed-path-test
  (testing "a single-letter-type URI draft is quarantined at the landing gate even
            through the WINDOWED resolve-then-commit! (SL-B3 composes — each window
            lands via compile-discovery-source!), while the well-formed drafts land"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            drafts [{:uri "occupation/151234" :label "Software Developers"
                     :description "Software development occupation" :scope :custom}
                    ;; malformed — single-letter code-column type used verbatim
                    {:uri "h/151234" :label "Bogus H artifact"
                     :description "Malformed fixture" :scope :custom}
                    {:uri "program/010000" :label "Agriculture"
                     :description "Agriculture program" :scope :custom}]
            _ (recon/resolve-then-commit!
               ctx {:ontology-id oid :concept-drafts drafts
                    :relationship-drafts [] :window-size 1})
            by-uri (into {} (map (juxt :uri identity))
                         (rm/get-concepts ctx {:ontology-id oid}))]
        (is (some? (get by-uri "occupation/151234")) "well-formed occupation draft landed")
        (is (some? (get by-uri "program/010000")) "well-formed program draft landed")
        (is (nil? (get by-uri "h/151234"))
            "the single-letter-type draft was quarantined at the landing gate — SL-B3 fired in the windowed path")))))

;; A RICHER, real-source-shaped fixture — many concepts with cross-references, an
;; in-batch skos:broader edge (exercises the broader-fold through the FULL commit),
;; multiple near-matches, intra-batch duplicates, and a shared-URI re-mint — all at
;; once, so the differential stresses byte-invariance the way an accreting source
;; does (the hermetic proxy for the live-LLM source in the integration lane).
(def rich-seed
  [{:uri "occupation/registered-nurses" :label "Registered Nurses"
    :description "Nursing occupation" :attributes {:soc "29-1141"}}
   {:uri "occupation/software-developers" :label "Software Developers"
    :description "Writes software" :attributes {:soc "15-1252"}}
   {:uri "skill/critical-thinking" :label "Critical Thinking"
    :description "Reasoning skill"}])

(def rich-batch
  [{:uri "occupation/registered-nurses" :label "Registered Nurses"
    :description "Nursing occupation" :attributes {:bls "growing"}}          ; shared-URI re-mint
   {:uri "src2/registered-nurse" :label "Registered Nurse"
    :description "Nursing occupation" :attributes {:region "north"}}          ; near-match #1
   {:uri "src3/software-developer" :label "Software Developer"
    :description "Writes software"}                                          ; near-match #2
   {:uri "occupation/civil-engineers" :label "Civil Engineers"
    :description "Designs infrastructure"}                                    ; distinct mint
   {:uri "srcX/civil-engineer" :label "Civil Engineer"
    :description "Designs infrastructure"}                                    ; intra-batch dup of the mint
   {:uri "occupation/data-scientists" :label "Data Scientists"
    :description "Analyzes data"}])                                          ; distinct mint w/ broader edge

(def rich-batch-rels
  [{:source-uri "src2/registered-nurse" :target-uri "skill/critical-thinking"
    :predicate "skos:related"}
   ;; an in-batch skos:broader edge whose target is an EXISTING seed concept
   {:source-uri "occupation/data-scientists" :target-uri "skill/critical-thinking"
    :predicate "skos:broader"}])

(def rich-source-uri-sets
  [{:source :a :uris #{"occupation/registered-nurses" "occupation/civil-engineers"
                       "occupation/data-scientists"}}
   {:source :b :uris #{"src2/registered-nurse" "src3/software-developer"
                       "srcX/civil-engineer"}}])

(deftest chunk-invariance-rich-source-across-window-sizes-test
  (testing "on a RICH, real-source-shaped batch (cross-refs, an in-batch
            skos:broader edge exercised THROUGH window boundaries, multiple
            near-matches, an intra-batch dup, a shared-URI re-mint) the WINDOWED
            run stays byte-identical to the un-chunked run at window sizes 1, 3,
            and all — proving cross-window broader-fold + dedup parity on a hard
            fixture"
    (let [oid (random-uuid)
          all (run-rtc oid rich-seed rich-batch rich-batch-rels rich-source-uri-sets nil)
          w1  (run-rtc oid rich-seed rich-batch rich-batch-rels rich-source-uri-sets 1)
          w3  (run-rtc oid rich-seed rich-batch rich-batch-rels rich-source-uri-sets 3)]
      (is (= (:concepts all) (:concepts w1)) "CONCEPTS byte-identical at size 1 (rich)")
      (is (= (:relationships all) (:relationships w1)) "RELATIONSHIPS byte-identical at size 1 (rich)")
      (is (= (:equivalences all) (:equivalences w1)) "EQUIVALENCES byte-identical at size 1 (rich)")
      (is (= all w1) "the ENTIRE normalized graph state is byte-identical at size 1 (rich)")
      (is (= all w3) "the ENTIRE normalized graph state is byte-identical at size 3 (rich)"))))

;; ===========================================================================
;; Cycle 3 — commit parity: a merge-resolved draft, after commit, is one node +
;; an equivalence for the near-match, and a collapse for the shared-URI re-mint.
;; ===========================================================================

(deftest commit-parity-shared-uri-collapses-near-match-equivalence-test
  (testing "shared-URI re-mint collapses to ONE unioned node (no duplicate); a
            near-match different-URI draft is kept as its own node PLUS an S08
            equivalence — matching land-then-reconcile"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid seed-concepts [])
            before (count (rm/get-concepts ctx {:ontology-id oid}))
            report (recon/resolve-then-commit!
                    ctx {:ontology-id oid
                         :concept-drafts batch-concepts
                         :relationship-drafts batch-relationships
                         :source-uri-sets source-uri-sets})
            after (rm/get-concepts ctx {:ontology-id oid})
            rn-nodes (filter #(= "occupation/registered-nurses" (:uri %)) after)
            equivs (rm/get-equivalences ctx (dt/default-alignment-section-id oid))]
        (is (= :success (:status report)) "commit succeeds")
        ;; shared-URI collapse: exactly one registered-nurses node, unioned attrs.
        (is (= 1 (count rn-nodes)) "the shared-URI re-mint collapsed to ONE node")
        (is (= #{"soc" "bls"} (set (map name (keys (:attributes (first rn-nodes))))))
            "the collapsed node carries the UNION of seed + re-mint attributes")
        ;; near-match: src2/registered-nurse kept as its own node + an equivalence.
        (is (some #(= "src2/registered-nurse" (:uri %)) after)
            "the near-match draft is kept as its OWN node (not collapsed)")
        (is (contains? (set (:equivalent-class equivs))
                       #{"occupation/registered-nurses" "src2/registered-nurse"})
            "an S08 equivalence links the near-match to the existing node")
        ;; the batch grew by the genuinely-new nodes (near-match RN + 2 civil), not
        ;; the shared-URI re-mint.
        (is (= (+ before 3) (count after))
            "the graph grew by exactly the 3 genuinely-new URIs (shared-URI collapsed)")))))

;; ===========================================================================
;; Cycle 6 — nothing un-reconciled is visible: a resolver failure (before commit)
;; lands NOTHING; a success lands the fully-resolved batch.
;; ===========================================================================

(deftest nothing-unreconciled-visible-resolver-failure-lands-nothing-test
  (testing "a failure during RESOLVE (before any commit) lands NOTHING — the store
            is never dirtied with un-reconciled concepts (the ADR-0005 hazard the
            inversion removes)"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid seed-concepts [])
            before-uris (set (map :uri (rm/get-concepts ctx {:ontology-id oid})))
            ;; force a RESOLVE-phase failure by making the resolver throw (a bad
            ;; disjointness map the cascade chokes on is hard to force; instead
            ;; redef resolve-batch to throw AFTER the point where land would run in
            ;; the old path — proving the inversion never reached land).
            threw? (try
                     (with-redefs [idres/resolve-batch
                                   (fn [& _] (throw (ex-info "resolver boom" {})))]
                       (recon/resolve-then-commit!
                        ctx {:ontology-id oid
                             :concept-drafts batch-concepts
                             :relationship-drafts batch-relationships}))
                     false
                     (catch clojure.lang.ExceptionInfo _ true))
            after-uris (set (map :uri (rm/get-concepts ctx {:ontology-id oid})))]
        (is threw? "a resolver failure surfaces LOUDLY (throws) — no false green")
        (is (= before-uris after-uris)
            "NOTHING landed on a resolver failure — no un-reconciled concept is visible")
        ;; the genuinely-NEW batch URIs (excluding the shared-URI re-mint that
        ;; pre-exists from the seed) must NOT have reached the projection.
        (let [new-batch-uris (clojure.set/difference (set (map :uri batch-concepts))
                                                     before-uris)]
          (is (empty? (clojure.set/intersection after-uris new-batch-uris))
              "specifically: not one un-resolved NEW batch URI reached the projection"))))))

(deftest nothing-unreconciled-visible-success-lands-resolved-batch-test
  (testing "on a successful pass the fully-resolved batch IS committed (the new
            URIs appear only AFTER commit) — the positive of the same invariant"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid seed-concepts [])
            report (recon/resolve-then-commit!
                    ctx {:ontology-id oid
                         :concept-drafts batch-concepts
                         :relationship-drafts batch-relationships
                         :source-uri-sets source-uri-sets})
            after-uris (set (map :uri (rm/get-concepts ctx {:ontology-id oid})))]
        (is (= :success (:status report)))
        (is (contains? after-uris "src2/registered-nurse")
            "the resolved near-match node is visible after commit")
        (is (contains? after-uris "occupation/civil-engineers")
            "the resolved mint is visible after commit")))))

;; ===========================================================================
;; Cycle 7 — loud failure: a commit error surfaces (no silent success)
;; ===========================================================================

(deftest loud-failure-commit-error-throws-test
  (testing "a commit-phase error (landing anomaly) surfaces LOUDLY (throws) rather
            than reporting a false :success"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid seed-concepts [])]
        (is (thrown? clojure.lang.ExceptionInfo
                     (with-redefs [ontology/compile-discovery-source!
                                   (fn [& _] (throw (ex-info "land boom" {})))]
                       (recon/resolve-then-commit!
                        ctx {:ontology-id oid
                             :concept-drafts batch-concepts}))))))))

(deftest resolve-then-commit-requires-ontology-id-test
  (testing "resolve-then-commit! fails loudly without a granted scope (Discipline #5)"
    (with-ctx [ctx]
      (is (thrown? clojure.lang.ExceptionInfo
                   (recon/resolve-then-commit! ctx {:ontology-id nil :concept-drafts []}))))))

;; ===========================================================================
;; SL-B5 — PROGRESS VISIBILITY: the windowed resolve-then-commit! runs as ONE
;; long-lived :code node that records progress as durable STORE events (window
;; watermarks) but NO stream envelopes — so the PW-1 watchdog, which watches the
;; EXECUTION-STREAM, sees 600s of stream silence and false-cancels a PROGRESSING
;; reconcile. The fix: a live :progress heartbeat per committed window (+ the
;; terminal commit) keyed by the node's tick-id, so the watchdog SEES progress.
;; ===========================================================================

(deftest per-window-progress-heartbeat-emits-per-committed-window-test
  (testing "over a multi-window batch, resolve-then-commit! emits ONE live
            :progress/:window heartbeat per committed window PLUS the terminal
            commit — keyed by the node's tick-id — matching the durable watermark
            commits one-for-one (the PW-1 watchdog's progress signal)"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            tick-id (random-uuid)
            emits (atom [])
            _ (land! ctx oid seed-concepts [])]
        (with-redefs [dsl/emit-stream! (fn [tid m] (swap! emits conj [tid m]))]
          (recon/resolve-then-commit!
           ;; the executor threads :tick-id/:sheet-id/:node-id onto the :code
           ;; node's ctx (SL-B5 seam) — mirror that here.
           (assoc ctx :tick-id tick-id :sheet-id (random-uuid) :node-id (random-uuid))
           {:ontology-id oid
            :concept-drafts batch-concepts
            :relationship-drafts batch-relationships
            :source-uri-sets source-uri-sets
            :window-size 1}))
        (let [wm (rmp/project ctx :ontology/reconcile-watermark)
              committed (:committed (val (first wm)))]
          (is (seq @emits) "the windowed run emitted heartbeats (was ZERO before SL-B5)")
          (is (= (count committed) (count @emits))
              "exactly one heartbeat per durable window watermark (each committed
               window + the terminal commit)")
          (is (>= (count @emits) 2)
              "the multi-window batch heartbeats more than once (real progress signal)")
          (is (every? (fn [[tid _]] (= tick-id tid)) @emits)
              "every heartbeat is keyed by the node's tick-id (the streaming key the
               watchdog subscribes to via the linked child tick)")
          (is (every? (fn [[_ m]] (and (= :progress (:orc.stream/type m))
                                       (= :window (:kind m)))) @emits)
              "each heartbeat is a :progress envelope with :kind :window"))))))

(deftest progress-heartbeat-degrades-silently-without-tick-id-test
  (testing "SL-B5 degrade — no :tick-id on ctx (no stream context) → emit-stream!
            is NEVER called, nothing throws, and the committed graph state is
            BYTE-IDENTICAL to a run that heartbeats"
    (let [oid (random-uuid)
          baseline (run-rtc oid seed-concepts batch-concepts batch-relationships
                            source-uri-sets 1)]
      (with-ctx [ctx]
        (let [oid (new-ontology! ctx)
              _ (land! ctx oid seed-concepts [])
              emits (atom 0)]
          (with-redefs [dsl/emit-stream! (fn [& _] (swap! emits inc))]
            ;; NO :tick-id on ctx — the degrade path
            (recon/resolve-then-commit!
             ctx {:ontology-id oid
                  :concept-drafts batch-concepts
                  :relationship-drafts batch-relationships
                  :source-uri-sets source-uri-sets
                  :window-size 1}))
          (is (zero? @emits)
              "no tick-id → emit-stream! is never invoked (silent degrade, no throw)")
          (is (= baseline (graph-state ctx oid))
              "the committed graph is byte-identical to a heartbeating run"))))))

;; ===========================================================================
;; K1 — zero real-LLM budget NEVER merges (the pseo incident, reconcile path).
;;
;; The reconcile resolver calls `run-cascade` with `:llm-budget 0` and NO judge.
;; A near-pair that would merge ONLY at T9 (the LLM tier) must be KEPT at budget
;; 0 — pre-K1 the silent mock default MERGED it (the pseo incident: 138
;; entity→observation merges). Post-K1: ZERO equivalence recorded, both concepts
;; survive DISTINCT, and the pair is SURFACED :requires-review. Asserted via the
;; projection + DECODED store events (never a byte-regex).
;; ===========================================================================

(deftest k1-zero-budget-t9-pair-never-merges-in-reconcile-test
  (testing "a T9-only near-pair (hasAuthor / hasWriter, descriptions AGREE — the
            exact shape the mock WOULD have merged) is KEPT at budget 0: no
            equivalence, both concepts distinct, surfaced :requires-review"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            ;; camelCase word-token blocking gets the pair past T7; JW lands in
            ;; the ambiguity band → T9 (the ONLY LLM tier). Different URI schemes
            ;; (src-a / src-b) so T-identity does not fire; no numbers/negation.
            seed [{:uri "src-a/hasAuthor" :label "hasAuthor"
                   :description "links a work to its author"}]
            draft {:uri "src-b/hasWriter" :label "hasWriter"
                   :description "links a work to its author"}
            _ (land! ctx oid seed [])
            report (recon/resolve-then-commit!
                    ctx {:ontology-id oid
                         :concept-drafts [draft]
                         :source-uri-sets [{:source :a :uris #{"src-a/hasAuthor"}}
                                           {:source :b :uris #{"src-b/hasWriter"}}]})
            concepts (rm/get-concepts ctx {:ontology-id oid})
            pair-nodes (filter #(#{"src-a/hasAuthor" "src-b/hasWriter"} (:uri %)) concepts)
            equivs (rm/get-equivalences ctx (dt/default-alignment-section-id oid))
            equiv-events (->> (es/read (:event-store ctx)
                                       {:tags #{[:ontology (dt/default-alignment-section-id oid)]}})
                              (filter #(= :ontology/equivalence-recorded (:event/type %))))
            er (:entity-reconcile report)]
        ;; both concepts survive DISTINCT — the T9 pair was KEPT, never merged.
        (is (= 2 (count pair-nodes))
            "both concepts survive as distinct nodes (T9 pair KEPT, not collapsed)")
        (is (empty? (mapcat val equivs))
            "ZERO equivalences recorded for the T9 pair at budget 0 (projection)")
        (is (zero? (count equiv-events))
            "ZERO :ontology/equivalence-recorded events (DECODED from the store)")
        ;; the KEEP is SURFACED, not silently dropped.
        (is (= 0 (:merges er)) "no merge for the T9 pair")
        (is (>= (:requires-review-count er) 1)
            "the KEPT T9 pair is SURFACED as :requires-review (operator-visible)")
        (is (some #(= #{"src-a/hasAuthor" "src-b/hasWriter"}
                      #{(:source-uri %) (:target-uri %)})
                  (:requires-review er))
            "the surfaced requires-review entry names the two KEPT concepts")))))

;; ===========================================================================
;; K3 — IDEMPOTENT equivalence recording (emission-level).
;;
;; The equivalences PROJECTION already dedups on READ (sorted-pair sets per kind).
;; K3 removes the duplicate EVENTS: recording an equivalence for a sorted
;; (source,target,kind) that ALREADY has one is a no-op AT THE EVENT LEVEL.
;;
;; The WITHIN-RUN re-emission mechanism (measured, not assumed): a source's
;; concept-drafts can carry the SAME draft URI more than once (pseo row-grain
;; over-minting). Each duplicate copy is genuinely-NEW relative to the ORIGINAL
;; seed graph (the exact-uri guard `seed-uris` is read ONCE at the ORIGINAL graph
;; state), so each copy independently near-matches the same existing concept and
;; records the SAME sorted (source,target,kind) equivalence — once per copy. At
;; window-size 1 the duplicates split into SEPARATE windows yet STILL each
;; re-record (a duplicate landed by an earlier window is not "exact" to a later
;; window, since the seed set is frozen). N duplicate copies → N identical events
;; for ONE distinct pair (the pseo store's 138 distinct edges × ~1811 copies).
;;
;; The fix: seed a `recorded?` set of [sorted-pair kind] from the equivalences
;; PROJECTION ONCE at resolve-then-commit! start, thread it through the window
;; reduce; a pair already recorded emits NO event. Asserted via DECODED store
;; events (never a byte-regex). The DISTINCT projection set is UNCHANGED.
;; ===========================================================================

(defn- equiv-events-decoded
  "Every :ontology/equivalence-recorded event for `oid`'s alignment section,
   decoded from the store (never a byte-regex)."
  [ctx oid]
  (->> (es/read (:event-store ctx)
                {:tags #{[:ontology (dt/default-alignment-section-id oid)]}
                 :tenant-id (:tenant-id ctx)})
       (into [])
       (filterv #(= :ontology/equivalence-recorded (:event/type %)))))

(defn- decoded-pair [e] #{(:source-uri e) (:target-uri e)})

;; A near-match draft that RELIABLY T6-merges into `occupation/registered-nurses`
;; (the proven commit-parity near-match). Duplicated to force re-recording.
(def ^:private k3-seed
  [{:uri "occupation/registered-nurses" :label "Registered Nurses"
    :description "Nursing occupation" :attributes {:soc "29-1141"}}])

(def ^:private k3-near-match-draft
  {:uri "src2/registered-nurse" :label "Registered Nurse"
   :description "Nursing occupation" :attributes {:region "north"}})

(def ^:private k3-pair
  #{"occupation/registered-nurses" "src2/registered-nurse"})

(deftest k3-duplicate-draft-records-equivalence-once-single-window-test
  (testing "cycle 1: a source whose draft set carries the SAME near-match draft
            URI TWICE records the equivalence for that pair EXACTLY ONCE (today:
            twice) — emission-level idempotency, one window. Asserted via DECODED
            store events; the DISTINCT projection set is unchanged."
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid k3-seed [])
            ;; the SAME near-match draft URI, twice, in ONE source draft set.
            _ (recon/resolve-then-commit!
               ctx {:ontology-id oid
                    :concept-drafts [k3-near-match-draft k3-near-match-draft]
                    :relationship-drafts []
                    :source-uri-sets []})
            events (equiv-events-decoded ctx oid)
            pair-events (filterv #(= k3-pair (decoded-pair %)) events)
            equivs (rm/get-equivalences ctx (dt/default-alignment-section-id oid))]
        (is (= 1 (count pair-events))
            (str "EXACTLY one equivalence-recorded event for the duplicated pair "
                 "(K3 emission-level idempotency) — got " (count pair-events)))
        ;; the DISTINCT set is preserved — the pair is still an equivalence.
        (is (contains? (set (:equivalent-class equivs)) k3-pair)
            "the distinct equivalence is still recorded (no pair lost)")))))

(deftest k3-duplicate-draft-records-once-across-multiple-windows-test
  (testing "cycle 2: the WITHIN-RUN reproduction — a legit dup near-match draft
            split across ≥2 SEPARATE windows (window-size 1) STILL records its
            equivalence EXACTLY ONCE. Without K3 each window re-emits (the seed
            exact-uri guard is frozen at the ORIGINAL graph, so a duplicate landed
            by window 0 is still 'new' to window 1). The threaded recorded? set —
            NOT the projection re-read — carries the pair across the window boundary."
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid k3-seed [])
            report (recon/resolve-then-commit!
                    ctx {:ontology-id oid
                         :concept-drafts [k3-near-match-draft k3-near-match-draft]
                         :relationship-drafts []
                         :source-uri-sets []
                         :window-size 1})           ; each dup its OWN window
            wm (rmp/project ctx :ontology/reconcile-watermark)
            committed (:committed (val (first wm)))
            events (equiv-events-decoded ctx oid)
            pair-events (filterv #(= k3-pair (decoded-pair %)) events)]
        (is (= :success (:status report)))
        ;; the two duplicate drafts landed in DISTINCT windows (0 and 1) + terminal.
        (is (>= (count committed) 3)
            "the duplicated drafts committed across ≥2 concept windows (+ terminal)")
        (is (= 1 (count pair-events))
            (str "EXACTLY one equivalence-recorded event ACROSS windows (K3 threads "
                 "recorded? across the window boundary) — got " (count pair-events)))))))

;; A 2-seed fixture with a DUPLICATED near-match (×3) AND a genuinely-distinct
;; near-match, so the recorded EVENT stream (without K3) inflates the FIRST pair
;; while the DISTINCT set stays exactly the two real equivalences.
(def ^:private k3-multi-seed
  [{:uri "occupation/registered-nurses" :label "Registered Nurses"
    :description "Nursing occupation" :attributes {:soc "29-1141"}}
   {:uri "occupation/civil-engineers" :label "Civil Engineers"
    :description "Designs infrastructure" :attributes {:soc "17-2051"}}])

(def ^:private k3-nurse-pair
  #{"occupation/registered-nurses" "src2/registered-nurse"})
(def ^:private k3-civil-pair
  #{"occupation/civil-engineers" "srcX/civil-engineer"})

(deftest k3-distinct-equivalence-set-unchanged-no-pair-lost-test
  (testing "cycle 3: after a FULL reconcile over a duplicate-heavy batch (a
            near-match draft duplicated ×3 + a distinct near-match), the DISTINCT
            equivalence set (the projection) equals the two real pairs — NO pair
            lost, NO pair added — and the emitted EVENT count now EQUALS the
            distinct-pair count (each distinct pair recorded exactly once)."
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid k3-multi-seed [])
            _ (recon/resolve-then-commit!
               ctx {:ontology-id oid
                    :concept-drafts [k3-near-match-draft
                                     k3-near-match-draft
                                     k3-near-match-draft
                                     {:uri "srcX/civil-engineer" :label "Civil Engineer"
                                      :description "Designs infrastructure"}]
                    :relationship-drafts []
                    :source-uri-sets []})
            equivs (rm/get-equivalences ctx (dt/default-alignment-section-id oid))
            distinct-pairs (set (:equivalent-class equivs))
            events (equiv-events-decoded ctx oid)]
        ;; the DISTINCT set is EXACTLY the two real equivalences (baseline-invariant:
        ;; K3 removes duplicate EVENTS, never a pair).
        (is (= #{k3-nurse-pair k3-civil-pair} distinct-pairs)
            "the DISTINCT equivalence set is exactly the two real pairs (no pair lost/added)")
        ;; each distinct pair is now emitted EXACTLY once — event count == distinct.
        (is (= (count distinct-pairs) (count events))
            (str "emitted equivalence-recorded events (" (count events) ") now EQUAL the "
                 "distinct-pair count (" (count distinct-pairs) ") — no re-emission"))))))

(deftest k3-resumed-run-reseeds-recorded-no-reemit-still-emits-new-test
  (testing "cycle 4 (RESUME-CORRECTNESS): a mid-run crash + resume emits ZERO new
            events for a pair a committed window already recorded, and STILL emits
            a genuinely-NEW pair from a later window. Two independent belts hold
            this: (1) the watermark skips the committed window; (2) on re-entry the
            resumed run re-reads seed-uris, so a duplicate landed by that window is
            now EXACT-URI → its merge is cleared (no adjudication to re-record); AND
            (3) recorded? is re-seeded from the projection as a defensive third belt.
            The load-bearing K3 fix for the MEASURED within-run mechanism (duplicate
            draft URIs) is the THREADED set (cycles 1-3); this pins resume-safety."
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid k3-multi-seed [])
            ;; sorted by :uri → w0=[src2 dup#1], w1=[src2 dup#2], w2=[srcX civil].
            drafts [k3-near-match-draft
                    k3-near-match-draft
                    {:uri "srcX/civil-engineer" :label "Civil Engineer"
                     :description "Designs infrastructure"}]
            ;; ---- run 1: crash right after window 0 commits (its pair recorded) ----
            crashed?
            (try
              (recon/resolve-then-commit!
               ctx {:ontology-id oid :concept-drafts drafts
                    :relationship-drafts [] :source-uri-sets [] :window-size 1
                    :window-hook (fn [i] (when (= i 0)
                                           (throw (ex-info "crash after window 0" {:i i}))))})
              false
              (catch clojure.lang.ExceptionInfo _ true))
            after-crash (equiv-events-decoded ctx oid)]
        (is crashed? "the injected crash surfaced loudly (threw)")
        (is (= 1 (count (filterv #(= k3-nurse-pair (decoded-pair %)) after-crash)))
            "window 0 recorded the nurse pair exactly once before the crash")
        (is (zero? (count (filterv #(= k3-civil-pair (decoded-pair %)) after-crash)))
            "the civil pair (a later window) was NOT yet recorded pre-resume")
        ;; ---- resume (no hook): re-seed recorded? from projection, finish ----
        (recon/resolve-then-commit!
         ctx {:ontology-id oid :concept-drafts drafts
              :relationship-drafts [] :source-uri-sets [] :window-size 1})
        (let [events (equiv-events-decoded ctx oid)
              nurse-events (filterv #(= k3-nurse-pair (decoded-pair %)) events)
              civil-events (filterv #(= k3-civil-pair (decoded-pair %)) events)]
          ;; the resumed window 1 RE-RESOLVES the duplicate nurse draft; without the
          ;; re-seed it would re-emit. With it, the nurse pair stays at ONE event.
          (is (= 1 (count nurse-events))
              (str "the committed nurse pair is NOT re-emitted on resume (recorded? "
                   "re-seeded from the projection) — got " (count nurse-events)))
          ;; the genuinely-new civil pair (window 2, never recorded pre-crash) IS emitted.
          (is (= 1 (count civil-events))
              (str "the genuinely-new civil pair IS emitted post-resume (not dropped) — got "
                   (count civil-events))))))))
