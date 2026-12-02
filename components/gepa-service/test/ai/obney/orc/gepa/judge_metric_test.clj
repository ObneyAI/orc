(ns ai.obney.orc.gepa.judge-metric-test
  "The deterministic surface of the judge-backed metric: the weighted combine
   and the feedback formatting (weakest first). These tests cover pure logic
   only; the judges themselves run as workflow steps (tree-judges-test)."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [clojure.test :refer [deftest testing is]]
            [clojure.string :as string]))


(deftest weighted-combine-test
  (testing "weights a single dimension at full weight"
    (is (= 0.8 (logic/weighted-combine [{:dim :grounding :score 0.8 :weight 1.0}]))))

  (testing "weights multiple dimensions proportionally"
    (is (= 0.65 (logic/weighted-combine
                  [{:dim :grounding :score 1.0 :weight 0.30}
                   {:dim :instruction-following :score 0.0 :weight 0.25}
                   {:dim :reasoning :score 0.5 :weight 0.20}
                   {:dim :completeness :score 1.0 :weight 0.25}]))))

  (testing "normalizes by the sum of weights (weights need not sum to 1)"
    (is (= 0.5 (logic/weighted-combine
                 [{:dim :a :score 1.0 :weight 2.0}
                  {:dim :b :score 0.0 :weight 2.0}]))))

  (testing "empty dimensions -> 0.0 (no NaN)"
    (is (= 0.0 (logic/weighted-combine []))))

  (testing "all-zero weights -> 0.0 (no divide-by-zero)"
    (is (= 0.0 (logic/weighted-combine [{:dim :a :score 1.0 :weight 0.0}])))))


(deftest format-judge-feedback-test
  (let [dims [{:dim :grounding :score 0.9 :feedback "well grounded" :reasoning "r-g"}
              {:dim :completeness :score 0.1 :feedback "missing aspects" :reasoning "r-c"}
              {:dim :reasoning :score 0.5 :feedback "ok logic" :reasoning "r-r"}]
        out (logic/format-judge-feedback dims)]
    (testing "includes every dimension's feedback"
      (is (string/includes? out "well grounded"))
      (is (string/includes? out "missing aspects"))
      (is (string/includes? out "ok logic")))

    (testing "orders weakest dimension first"
      (let [i-completeness (string/index-of out "missing aspects")
            i-reasoning (string/index-of out "ok logic")
            i-grounding (string/index-of out "well grounded")]
        (is (< i-completeness i-reasoning))
        (is (< i-reasoning i-grounding))))

    (testing "names each dimension and surfaces its score"
      (is (string/includes? out "completeness"))
      (is (string/includes? out "0.10")))

    (testing "includes the reasoning when present"
      (is (string/includes? out "r-c")))))
