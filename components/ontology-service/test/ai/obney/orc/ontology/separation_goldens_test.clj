(ns ai.obney.orc.ontology.separation-goldens-test
  "Slice 21b self-check for the ontology-side behaviour goldens.

   Every golden under
   `ai/obney/orc/ontology/fixtures/separation_goldens/` is replayed through
   the public seam it names, against its own seeded in-memory store and its
   own stub tables, and its exact output is compared. The coverage map below
   fails when a required golden is missing, so a later slice cannot silently
   drop one.

   Later slices (which move retrieval, classification and graph operations
   onto the graph library's public API) must keep this namespace green with
   the goldens UNCHANGED."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.separation-goldens.capture :as capture]))

(def required-goldens
  "Coverage map: the brief's required ontology-side goldens, each keyed to the
   behaviour it freezes."
  {:classify/matched-assignment            "classification outcome: a matched assignment"
   :classify/deferral                      "classification outcome: a deferral (reranker fell back)"
   :classify/walk-down                     "classification outcome: a walk-down"
   :classify/domain-family-landing         "classification outcome: a domain-family landing (merge judged same)"
   :classify/domain-family-mint            "classification outcome: a domain-family mint (merge judged new)"
   :classify/covered-seed-protection       "classification outcome: covered-seed protection"
   :classify/behaviors-composes-into       "behaviour classification with a composes-into reorder"
   :nearest/domain-families-ranking        "domain-family nearest: the ranking at the current settings"
   :search/descriptions-granularity-exclude "description search: granularity filter and exclusion"
   :harvest/body-and-worked-pattern        "harvest: the harvest body and the worked-pattern choice"
   :harvest/ancestor-walk                  "harvest: the ancestor walk (BEHAVIOR-PRESERVATION's harvest row names it)"
   :harvest/harvested-mint                 "harvest: the harvested mint through maybe-harvest! (same row)"})

(deftest every-required-golden-exists
  (let [present (capture/golden-keys-on-disk)]
    (doseq [[k why] required-goldens]
      (is (contains? present k)
          (str "missing required golden " k " -- " why)))))

(deftest every-golden-replays-to-its-exact-output
  (doseq [k (sort (capture/golden-keys-on-disk))]
    (testing (str k)
      (let [{:keys [seam inputs output]} (capture/read-golden k)
            actual (capture/replay seam inputs)]
        (is (= output actual)
            (str k " replays to its recorded output"))))))
