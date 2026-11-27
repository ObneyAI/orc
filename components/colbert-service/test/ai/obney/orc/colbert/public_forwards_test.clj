(ns ai.obney.orc.colbert.public-forwards-test
  "ColBERT encoder, model-directory, and MaxSim functions are reachable through
   the public interface. No model is loaded or downloaded here."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.colbert.interface :as colbert]
            [ai.obney.orc.colbert.core.logic :as logic]))

(defn- rows [& vs] (mapv float-array vs))

(deftest max-sim-is-public
  (let [q (rows [1 0] [0 1])
        d (rows [1 0] [0 -1] [-1 0])]
    (is (= (logic/max-sim q d [5 999 7] #{999})
           (colbert/max-sim q d [5 999 7] #{999})))
    (is (= 1.0 (colbert/max-sim q d [5 999 7] #{999})))))

(deftest encoder-and-model-dir-functions-are-the-internal-functions
  (testing "the public names are the same function values"
    (is (identical? logic/get-encoder colbert/get-encoder))
    (is (identical? logic/encode-doc colbert/encode-doc))
    (is (identical? logic/encode-query colbert/encode-query))
    (is (identical? logic/resolve-model-dir colbert/resolve-model-dir))))
