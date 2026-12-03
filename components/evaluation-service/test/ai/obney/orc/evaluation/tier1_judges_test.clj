(ns ai.obney.orc.evaluation.tier1-judges-test
  "The tier-1 rubric bundle of each built-in judge: a decoupled criteria x stance
   x scale, with no prompt text inside the scale."
  (:require [ai.obney.orc.evaluation.core.logic :as eval-logic]
            [clojure.test :refer [deftest testing is]]))

(deftest get-tier1-rubric-returns-decoupled-bundle-for-each-dimension
  (testing "Each migrated dimension resolves to a decoupled tier-1 bundle"
    (doseq [k [:instruction-following :reasoning :completeness]]
      (let [r (eval-logic/get-tier1-rubric k)]
        (is (some? r) (str k " resolves to a tier-1 rubric"))
        (is (string? (:criteria r)) (str k " carries decoupled :criteria"))
        (is (string? (:stance r)) (str k " carries decoupled :stance"))
        (is (= :discrete (:kind (:scale r))) (str k " carries a discrete Scale"))
        (is (= 5 (count (:bands (:scale r)))) (str k " Scale has 5 bands"))
        (is (nil? (:criteria (:scale r))) "Scale carries no criteria")
        (is (nil? (:stance (:scale r))) "Scale carries no stance")
        (is (nil? (:prompt (:scale r))) "Scale carries no prompt")))))

(deftest get-tier1-rubric-grounding-still-works
  (testing "PA-3 grounding still resolves (no regression)"
    (is (some? (eval-logic/get-tier1-rubric :grounding)))))

(deftest get-tier1-rubric-unknown-returns-nil
  (testing "An unknown key returns nil"
    (is (nil? (eval-logic/get-tier1-rubric :nope)))))
