(ns ai.obney.orc.ontology.bundle-fused-winner-test
  "A non-match bundles onto the shape class ranked first when the candidates' reranker fit
   and description match are rank-fused, by the ontology library's fusion; a tie on the fused
   rank goes to the better fit, whatever the candidates' identities or the order retrieval
   returned them in. Derived from BundleLandsOnTheFusedWinner."
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]))

(use-fixtures :each
  (fn [t]
    (with-redefs [logic/default-domain-family-parent-fn (fn [_ctx _id] nil)
                  logic/default-domain-families-fn (fn [_ctx] [])]
      (t))))

(defn- shape-candidate
  "A reranked shape-class candidate with its reranker fit and its description match score."
  [target-id fitness match-score]
  {:content "x" :score match-score :rank 1
   :document-id (str "tc::" target-id)
   :document-metadata {:granularity :tree-class :target-id target-id :confidence 1.0}
   :reasoning "principle-shaped fit"
   :fitness-score fitness
   :rerank-source :reranker})

(defn- all-above-gate [_ctx _target-type _target-id] 1000)

(defn- classify [candidates]
  (with-redefs [ontology/search-descriptions (fn [_ _] candidates)
                queries/get-consolidation-total* all-above-gate]
    (ontology/classify-task {} {:task-signature "x" :threshold 0.7 :bundle-threshold 0.5 :walk-down? false})))

(def ^:private low-id #uuid "00000000-0000-4000-8000-000000000000")
(def ^:private high-id #uuid "ffffffff-ffff-4fff-bfff-ffffffffffff")

(deftest a-fused-tie-goes-to-the-better-fit
  (doseq [[better worse] [[high-id low-id] [low-id high-id]]
          order [:better-first :worse-first]]
    (testing (str "better fit " better ", " (name order))
      (let [better-fit (shape-candidate better 0.62 9.0)
            worse-fit (shape-candidate worse 0.58 12.0)
            result (classify (if (= order :better-first) [better-fit worse-fit] [worse-fit better-fit]))]
        (is (true? (:bundled? result)) "both are in the bundle band, so the task bundles")
        (is (= better (:assigned-tree-id result))
            "first by fit and second by match ties the other way round; the tie goes to the better fit")))))

(deftest the-bundle-lands-on-the-fused-winner-not-the-best-fit-alone
  (let [best-fit (random-uuid) fused-winner (random-uuid) third (random-uuid)
        result (classify [(shape-candidate best-fit 0.62 1.0)
                          (shape-candidate fused-winner 0.60 12.0)
                          (shape-candidate third 0.55 11.0)])]
    (is (true? (:bundled? result)))
    (is (= fused-winner (:assigned-tree-id result))
        "second by fit and first by match outranks first by fit and third by match")))
