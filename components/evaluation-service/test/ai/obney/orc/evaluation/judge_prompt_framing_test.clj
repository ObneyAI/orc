(ns ai.obney.orc.evaluation.judge-prompt-framing-test
  "A judge prompt describes field values only; the request mode carries the
   framing, so no prompt may prescribe a JSON object or labelled sections."
  (:require [clojure.test :refer [deftest is]]
            [clojure.string :as str]
            [ai.obney.orc.evaluation.core.logic :as logic]))

(deftest default-rubric-prompts-never-prescribe-a-response-framing
  (doseq [[k {:keys [prompt]}] logic/DEFAULT_RUBRICS]
    (is (not (re-find #"(?i)required output \(json\)|respond with|valid json|return only json|\[\[ ##" prompt)) (name k))
    (is (not (re-find #"\"score\"\s*:" prompt)) (name k))
    (is (str/includes? prompt "Output Fields") (name k))))
