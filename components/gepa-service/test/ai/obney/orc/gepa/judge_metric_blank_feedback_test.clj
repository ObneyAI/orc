(ns ai.obney.orc.gepa.judge-metric-blank-feedback-test
  "A judge never leaves a placeholder where its feedback belongs.

   GEPA's reflective dataset falls back to the score string with the Expected
   output (`reflective-feedback-for-instance`) when an instance has no rich
   feedback. A built-in judge's rubric requires written feedback, so a judge
   that writes none does not grade: the metric fails and no placeholder such as
   \"(no feedback)\" reaches the proposer. Driven through `make-judge-metric`
   with a scripted provider answering the judge workflow's grading step."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as string]
            [clojure.test :refer [deftest is testing]]))

(defn- judge-answer [feedback]
  {:band 4
   :reasoning "The answer is supported."
   :grounded-claims ["supported"]
   :ungrounded-claims []
   :feedback feedback})

(defmacro ^:private with-judge [[ctx] feedback & body]
  `(let [provider# (keyword (str "gepa-blank-feedback-" (random-uuid)))]
     (sheet/register-provider! provider# {:provider :scripted
                                          :reply-fn (fn [_#] (judge-answer ~feedback))})
     (h/with-async-test-context [~ctx {:context {:llm-provider provider#}}]
       ~@body)))

(deftest a-judge-that-writes-no-feedback-does-not-grade
  (testing "blank feedback violates the rubric's required feedback: the metric fails, with no placeholder"
    (with-judge [ctx] "   "
      (let [metric (logic/make-judge-metric ctx {:grounding 1.0})
            failure (try (metric {"q" "what?"} {:answer "supported"})
                         nil
                         (catch Exception e e))]
        (is (some? failure) "the metric did not return a grade")
        (is (= :judge-dimension-failed (:reason (ex-data failure))))))))

(deftest real-judge-feedback-is-threaded
  (testing "non-blank feedback is rendered with its judge and score"
    (with-judge [ctx] "Cite the ticket."
      (let [metric (logic/make-judge-metric ctx {:grounding 1.0})
            {:keys [score feedback]} (metric {"q" "what?"} {:answer "supported"})]
        (is (= 0.75 score))
        (is (string/includes? feedback "Cite the ticket.") (pr-str feedback))
        (is (not (string/includes? feedback "(no feedback)")))
        (is (string/includes?
              (logic/reflective-feedback-for-instance {0 feedback} 0 score "the expected answer")
              "Cite the ticket.")
            "the judge's feedback replaces GEPA's Expected fallback")))))
