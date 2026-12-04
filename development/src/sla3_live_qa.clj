(ns sla3-live-qa
  "SL-A3 live-QA (dry, no-LLM): over the REAL O*NET excel-dir containers, classify
   structurally, compute SL-A1's reference-signal (REAL roles), then run the
   role-aware select-containers and report the selected set + subordinate
   ride-alongs + any orphan-subordinate. Cross-source ride-along is shown with a
   FAKED graph-context. No live LLM: the relevance rank is nil → survivor list
   order, so this isolates the SL-A3 role-aware budget + ride-along mechanics."
  (:require [ai.obney.orc.ontology.core.container-select :as csel]
            [ai.obney.orc.ontology.core.central-evolver :as ce]))

(def onet-dir "/Users/darylroberts/Downloads/db_30_1_excel")

(defn- contract-for [descriptor]
  ((requiring-resolve 'ai.obney.orc.orc-service.core.source-tools/container-contract)
   {:type (:type descriptor) :format (:format descriptor) :path (:path descriptor)}))

(defn -main [& _]
  (let [source {:type :excel :path onet-dir}
        contract (contract-for source)
        all-containers (vec ((:list-containers contract)))
        ;; BOUNDED to a REAL representative subset: the occupation ENTITY table +
        ;; its real FK detail tables (no cherry-pick of outcome — the roles are still
        ;; DISCOVERED by SL-A1's reference-signal from real value-overlap). The full
        ;; 40-workbook fold is impractical (rating tables run to 10^5+ rows each).
        chosen #{"Occupation Data" "Skills" "Knowledge" "Interests" "Task Statements"}
        containers (filterv #(chosen (:name %)) all-containers)
        _ (println (format "\n===== SL-A3 LIVE-QA — %d of %d O*NET containers (occupation entity + FK detail); classifying (real fold) ..."
                           (count containers) (count all-containers)))
        candidates (csel/classify-source-containers source {:list-fn (constantly containers)})
        survivors (filterv :keep? candidates)
        ref-signal (csel/reference-signal candidates)
        role-of (fn [nm] (get-in ref-signal [nm :role]))
        parents-of (fn [nm] (get-in ref-signal [nm :parents]))
        subs (filter #(= :subordinate (role-of (:name %))) survivors)
        ents (filter #(not= :subordinate (role-of (:name %))) survivors)]
    (println (format "  candidates=%d survivors=%d  entity-role=%d subordinate-role=%d"
                     (count candidates) (count survivors) (count ents) (count subs)))
    (println "\n--- per-survivor ROLE (from SL-A1 reference-signal) ---")
    (doseq [c (sort-by :name survivors)]
      (let [nm (:name c)]
        (println (format "  %-40s role=%-12s parents=%s"
                         (pr-str nm) (str (role-of nm)) (pr-str (parents-of nm))))))

    ;; ---- (A) default cap 25 ----
    (let [out (csel/select-containers candidates
                                      {:goal "connect occupations to skills/tasks/knowledge"
                                       :cqs [] :cap 25 :rank-fn nil
                                       :reference-signal ref-signal})
          selnames (mapv :name (:selected out))
          sel-subs (filter #(= :subordinate (role-of %)) selnames)
          orphans (get-in out [:report :orphan-subordinate])]
      (println "\n===== (A) role-aware select, cap=25, nil rank (list order) =====")
      (println (format "  selected=%d  (entity=%d + subordinate ride-along=%d)"
                       (count selnames) (- (count selnames) (count sel-subs)) (count sel-subs)))
      (println "  SELECTED:")
      (doseq [n selnames] (println (format "     %-40s [%s]" (pr-str n) (str (role-of n)))))
      (println "  ORPHAN-SUBORDINATE:" (if (seq orphans)
                                         (pr-str (mapv (juxt :name :unmet-parents) orphans))
                                         "none")))

    ;; ---- (B) crowding-out demo: a TIGHT cap that would starve entities under blind take-cap ----
    (let [ent-names (mapv :name ents)
          occ (first (filter #(re-find #"(?i)occupation" (str %)) ent-names))
          tight (max 1 (- (count ents) 2))
          today (csel/select-containers candidates
                                        {:goal "g" :cqs [] :cap tight :rank-fn
                                         (fn [_ svs] (mapv :name svs))}) ; blind take-cap, subs interleaved
          aware (csel/select-containers candidates
                                        {:goal "g" :cqs [] :cap tight :rank-fn
                                         (fn [_ svs] (mapv :name svs))
                                         :reference-signal ref-signal})
          in? (fn [out nm] (boolean (some #{nm} (mapv :name (:selected out)))))]
      (println (format "\n===== (B) crowding-out demo, cap=%d (< entity-count so blind take-cap starves) =====" tight))
      (println "  occupation-entity container:" (pr-str occ))
      (when occ
        (println (format "  blind take-cap (no role-signal): occupation selected? %s   selected=%d"
                         (in? today occ) (count (:selected today))))
        (println (format "  role-aware (SL-A3):              occupation selected? %s   selected=%d (+ride-alongs)"
                         (in? aware occ) (count (:selected aware))))))

    ;; ---- (C) cross-source ride-along via a FAKED graph-context ----
    (let [some-sub (first subs)]
      (println "\n===== (C) cross-source ride-along (FAKED graph-context) =====")
      (if-not some-sub
        (println "  (no subordinate container present to demo)")
        (let [nm (:name some-sub)
              parent (first (parents-of nm))
              ;; faked snapshot whose entity-types carry the parent → resolver matches.
              faked-gc {:entity-types [{:type (str parent)}] :content-sample []}
              resolver (#'ce/graph-parent-resolver faked-gc)
              empty-resolver (#'ce/graph-parent-resolver {:entity-types [] :content-sample []})]
          (println (format "  subordinate=%s  same-source parent=%s" (pr-str nm) (pr-str parent)))
          (println (format "  graph-parent-resolver(faked entity-type=%s) on parent → %s"
                           (pr-str (str parent)) (resolver parent)))
          (println (format "  graph-parent-resolver(empty graph) → %s (nil = no cross-source)" (some? empty-resolver)))
          ;; select the lone subordinate with NO same-source parent selected, only the graph resolver.
          (let [lone [(assoc some-sub :keep? true)]
                lone-ref {nm {:role :subordinate :parents [parent]}}
                rode (csel/select-containers lone {:goal "g" :cqs [] :cap 5 :rank-fn nil
                                                   :reference-signal lone-ref
                                                   :parent-in-graph? resolver})
                orphaned (csel/select-containers lone {:goal "g" :cqs [] :cap 5 :rank-fn nil
                                                       :reference-signal lone-ref
                                                       :parent-in-graph? nil})]
            (println (format "  lone subordinate WITH graph resolver → selected=%s"
                             (pr-str (mapv :name (:selected rode)))))
            (println (format "  lone subordinate WITHOUT resolver    → selected=%s orphan=%s"
                             (pr-str (mapv :name (:selected orphaned)))
                             (pr-str (mapv :name (get-in orphaned [:report :orphan-subordinate])))))))))
    (println "\n===== SL-A3 LIVE-QA DONE =====")))
