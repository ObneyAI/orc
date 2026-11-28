(ns ai.obney.orc.ontology.separation-oracle-test
  "Self-check for the separation oracle (slice 21; E13 learning oracle, E17
   legacy-name oracle).

   The frozen scenario files under
   `fixtures/separation_oracle/*.edn` are the ORACLE that later separation
   slices must reproduce exactly. Each holds the ordered event log today's real
   write paths emitted (`:events`) and what today's read models folded that log
   into (`:outputs`).

   This test proves two things and nothing else:
     1. every frozen log, folded again through TODAY's fold functions (a pure
        reduce, no store), reproduces its frozen `:outputs`;
     2. the scenario set covers every write path in `required-write-paths`.

   It never regenerates anything. Regeneration is a deliberate act, done only
   by `ai.obney.orc.ontology.separation-oracle-capture` (see its docstring)."
  (:require [ai.obney.orc.ontology.separation-oracle-fold :as fold]
            [clojure.java.io :as io]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]))

(def required-write-paths
  "The coverage map: every write path the oracle must freeze. A path missing
   from the union of the scenarios' `:covers` fails the build."
  #{;; consolidator claim path
    :consolidator/add :consolidator/support :consolidator/contradict :consolidator/edit
    :consolidator/legacy-backfill
    ;; classification-time capture
    :classification/cv1-signature :classification/family-birth-claims
    ;; emitted-tree enrichment + campaign corroboration
    :enrichment/emitted-tree-success :enrichment/emitted-tree-failure
    :enrichment/campaign-corroboration
    ;; claim lifecycle edges
    :lifecycle/retirement-at-exhausted-support
    :lifecycle/authored-claim-validated-at-creation
    :lifecycle/status-promotion :lifecycle/status-demotion
    :lifecycle/stale-version-refusal :lifecycle/excluded-ungrounded-delta
    ;; wholesale bodies
    :wholesale/node-type :wholesale/node-instance :wholesale/tree-fingerprint
    :wholesale/behavioral-subtree :wholesale/tree-class
    ;; mints and seeds
    :mint/behavioral-subtree :mint/domain-child :seed/baseline-subset
    ;; interleaving
    :history/interleaved-targets})

(defn- scenario-files []
  (let [dir (io/resource "ai/obney/orc/ontology/fixtures/separation_oracle")]
    (if dir
      (->> (.listFiles (io/file dir))
           (filter #(.endsWith (.getName ^java.io.File %) ".edn"))
           (sort-by #(.getName ^java.io.File %)))
      [])))

(defn- load-scenarios []
  (mapv (fn [f] (assoc (fold/read-scenario-string (slurp f)) ::file (.getName ^java.io.File f)))
        (scenario-files)))

(deftest scenario-set-covers-every-write-path
  (let [covered (into #{} (mapcat :covers) (load-scenarios))
        missing (set/difference required-write-paths covered)]
    (is (empty? missing)
        (str "write paths with no frozen scenario: " (pr-str (sort missing))))
    (is (empty? (set/difference covered required-write-paths))
        "a scenario claims a path the coverage map does not know; add it to the map")))

(deftest every-frozen-log-refolds-to-its-frozen-outputs
  (doseq [{:keys [scenario events outputs] ::keys [file]} (load-scenarios)]
    (testing (str file)
      (is (some? scenario) "scenario file declares its :scenario")
      (is (seq events) "scenario file holds events")
      (is (every? :event/id events) "every event keeps its :event/id")
      (is (= (:descriptions outputs) (:descriptions (fold/fold-outputs events)))
          "descriptions read-model state")
      (is (= (:claim-guard outputs) (:claim-guard (fold/fold-outputs events)))
          "claim-guard read-model state"))))
