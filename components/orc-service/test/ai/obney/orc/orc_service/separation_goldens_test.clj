(ns ai.obney.orc.orc-service.separation-goldens-test
  "Slice 21b self-check for the R-Inject behaviour goldens.

   Every golden under
   `ai/obney/orc/orc_service/fixtures/separation_goldens/` is replayed through
   today's `apply-r05-classifier-context` and its exact output compared.
   R-Inject outputs are compared BYTE FOR BYTE (string `=`).

   The coverage map below fails when a required golden is missing, so a later
   slice cannot silently drop one."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.separation-goldens.capture :as capture]))

(def required-goldens
  "Coverage map: the brief's required R-Inject goldens, each keyed to the
   behaviour it freezes."
  {:r-inject/top-structural-match-with-behavioral  "(a) a top structural match with behavioural candidates"
   :r-inject/structural-fresh-mint                 "(b) a fresh-mint (no high-confidence match) payload"
   :r-inject/rerank-fallback-caution               "(c) a rerank-fallback caution"
   :r-inject/domain-child-newborn                  "(d) domain-child line, newborn child"
   :r-inject/domain-child-consolidated             "(d) domain-child line, consolidated child"
   :r-inject/claim-holdout-arm                     "(e) the claim-holdout arm"
   :r-inject/holdout-arm                           "(f) the holdout arm"
   :r-inject/node-type-guidance-present            "(g) node-type guidance present"})

(deftest every-required-golden-exists
  (let [present (capture/golden-keys-on-disk)]
    (doseq [[k why] required-goldens]
      (is (contains? present k)
          (str "missing required golden " k " -- " why)))))

(deftest every-golden-replays-byte-for-byte
  (doseq [k (sort (capture/golden-keys-on-disk))]
    (testing (str k)
      (let [{:keys [seam inputs output]} (capture/read-golden k)
            actual (capture/replay inputs)]
        (is (= 'ai.obney.orc.orc-service.core.todo-processors/apply-r05-classifier-context seam))
        (is (= (:arm output) (:arm actual)) "arm")
        (is (= (:injected-candidates output) (:injected-candidates actual)) "injected candidates")
        (is (= (:instruction output) (:instruction actual))
            "instruction is byte-for-byte identical")))))
