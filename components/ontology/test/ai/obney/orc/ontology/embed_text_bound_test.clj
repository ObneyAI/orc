(ns ai.obney.orc.ontology.embed-text-bound-test
  "The embed-text length cap that prevents the pad-to-longest sequence-array
   overflow (`OutOfMemoryError: Requested array size exceeds VM limit`) — a
   single pathologically long concept text (e.g. a giant description) padded
   across a `.batchPredict` chunk exceeded the JVM's ~2^31 array limit. The cap
   is lossless (all-MiniLM truncates at 256 tokens, far below the cap)."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [ai.obney.orc.ontology.core.embedding :as e]))

(deftest truncate-for-embed-caps-long-text
  (testing "a text longer than the cap is truncated to exactly the cap"
    (let [long-text (str/join (repeat (* 3 e/max-embed-text-chars) "x"))
          out (e/truncate-for-embed long-text)]
      (is (= e/max-embed-text-chars (count out)))
      (is (= (subs long-text 0 e/max-embed-text-chars) out)
          "truncation keeps the PREFIX (the tokens the model actually uses)"))))

(deftest truncate-for-embed-passes-short-text-through
  (testing "text at/under the cap is returned unchanged (lossless common case)"
    (is (= "hello world" (e/truncate-for-embed "hello world")))
    (let [at-cap (str/join (repeat e/max-embed-text-chars "y"))]
      (is (= at-cap (e/truncate-for-embed at-cap)) "exactly-at-cap unchanged"))))

(deftest truncate-for-embed-nil-and-nonstring-passthrough
  (testing "nil / non-string pass through untouched (order-preserving contract)"
    (is (nil? (e/truncate-for-embed nil)))
    (is (= "" (e/truncate-for-embed "")))))

(deftest cap-is-well-above-model-window-and-below-overflow
  (testing "the cap is comfortably above the model's 256-token useful window
            (~1500 chars) so truncation is lossless for the vector, and far
            below the overflow threshold"
    (is (> e/max-embed-text-chars 1500) "above the 256-token window → lossless")
    (is (< e/max-embed-text-chars 100000) "bounded well below the 2^31 overflow")))
