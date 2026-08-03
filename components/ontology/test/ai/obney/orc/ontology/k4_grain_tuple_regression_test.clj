(ns ai.obney.orc.ontology.k4-grain-tuple-regression-test
  "K4 (reduced to a REGRESSION PIN) — the reconcile-dedup-correctness wave found
   that two observations differing ONLY in a grain-tuple URI segment (institution,
   CIP, degree, or cohort) are ALREADY kept distinct by the pre-existing W3
   identity-keying-guard (`:identity-keying-guard` — same canonical URI type-prefix,
   different key values → KEEP), in BOTH `run-cascade` AND `prefilter-verdict`
   (verdict-invariant). K1/K2/K3 + this pre-existing guard complete the correctness
   fixes; no new grain-tuple guard was needed. These tests PIN that behavior on the
   realistic pseo `academicoutcomecohort/<inst>/<cip>/<degree>/<cohort>` shape so a
   future change to the cascade tiers cannot silently re-open the merge."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.core.dedup-cascade :as d]))

(defn- obs
  "A pseo-shaped observation concept: same label/description across the family
   (the WORST case — byte-equal labels would T6-merge WITHOUT the keying-guard),
   distinguished ONLY by the URI grain-tuple."
  [uri]
  {:uri uri :label "Social Sciences Outcome" :description "graduate outcomes"
   :type "academicoutcomecohort" :kind "observation"})

(def ^:private base "academicoutcomecohort/00200800/45/03/2011")

(deftest grain-tuple-siblings-kept-not-merged-run-cascade
  (testing "same-scheme observations differing in EACH grain-tuple segment are
            KEPT (identity-keying-guard), never T6-merged, in the full cascade"
    (doseq [[seg other] [[:institution "academicoutcomecohort/00200500/45/03/2011"]
                         [:cip         "academicoutcomecohort/00200800/13/03/2011"]
                         [:degree      "academicoutcomecohort/00200800/45/05/2011"]
                         [:cohort      "academicoutcomecohort/00200800/45/03/2016"]]]
      (let [v (d/run-cascade {:a (obs base) :b (obs other)})]
        (is (= :distinct (:verdict v)) (str seg " sibling must be KEPT distinct"))
        (is (= :identity-keying-guard (:tier v))
            (str seg " sibling kept by the identity-keying-guard, not merged"))))))

(deftest grain-tuple-siblings-kept-prefilter-verdict-invariant
  (testing "the pure prefilter reaches the SAME keep verdict (so a sibling never
            survives the prefilter as nil and reaches an LLM/mock tier)"
    (doseq [other ["academicoutcomecohort/00200500/45/03/2011"
                   "academicoutcomecohort/00200800/45/05/2011"
                   "academicoutcomecohort/00200800/45/03/2016"]]
      (let [v (d/prefilter-verdict {:a (obs base) :b (obs other)})]
        (is (= :distinct (:verdict v)) "prefilter keeps the sibling")
        (is (= :identity-keying-guard (:tier v)) "same tier as run-cascade")))))

(deftest identical-grain-tuple-is-mergeable
  (testing "two drafts with the SAME full grain-tuple URI are the SAME identity —
            they MERGE (exact-normalization); K3 makes that recording idempotent"
    (let [v (d/run-cascade {:a (obs base) :b (obs base)})]
      (is (= :merge (:verdict v)) "same grain-tuple = same identity = merge")
      (is (= :exact-normalization (:tier v))))))
