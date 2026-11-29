(ns ai.obney.orc.ontology.learning-replay-parity-test
  "The replay-parity harness (slice 26, E13): the parity oracle that slices 27, 28
   and 33 must satisfy.

   For each frozen scenario under `fixtures/separation_oracle`, the harness replays
   the scenario's event log into a fresh tenant's learning ontology and compares what
   a reader then gets with the frozen fold's value for every target, field by field.
   The comparison rules are written down in
   `docs/ontology-separation/E13-PARITY-RULES.md`.

   Two seams are resolved at run time, so this namespace loads before they exist:
   `ai.obney.orc.ontology.interface/learning-replay!` and
   `ai.obney.orc.ontology.interface/learning-description`. While either is missing,
   each parity test fails with an assertion naming it. The self-check tests are green
   today and prove the comparison can fail."
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.orc.ontology.separation-oracle-fold :as fold]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]))

(def replay-seam
  "The fully qualified name of the replay write seam (slices 27 and 33)."
  'ai.obney.orc.ontology.interface/learning-replay!)

(def description-seam
  "The fully qualified name of the description read seam (slices 27 and 28)."
  'ai.obney.orc.ontology.interface/learning-description)

(def replay-compared-keys
  "The target fields replay mode compares. `:history` and `:claim-set-version` are
   excluded because they come from ORC's decision events, which stay ORC read models."
  [:current :claims :retired-claims :updated-at])

(defn- seam
  "The var a seam name resolves to now, or nil while the seam does not exist. A load
   error in the namespace is not swallowed."
  [qualified-symbol]
  (require (symbol (namespace qualified-symbol)))
  (find-var qualified-symbol))

(defn- diff-values
  "Differences between `frozen` and `actual` at `path`. Maps are compared key by key,
   so a failure names the field; every other value is compared whole."
  [path frozen actual]
  (if (and (map? frozen) (map? actual))
    (into []
          (mapcat (fn [k]
                    (diff-values (conj path k)
                                 (get frozen k ::absent)
                                 (get actual k ::absent))))
          (sort-by pr-str (distinct (concat (keys frozen) (keys actual)))))
    (if (= frozen actual)
      []
      [{:path path :frozen frozen :actual actual}])))

(defn- claim-identifier
  "A claim's legacy identifier, whether the entry is a live claim or a retirement
   record that wraps one."
  [entry]
  (or (:claim-id entry) (get-in entry [:claim :claim-id])))

(defn- diff-claim-sequence
  "Differences between two claim sequences in the fold's order. Each entry names the
   claim by position and identifier. A reordering with the same members is reported
   on its own."
  [k frozen actual]
  (let [frozen (vec frozen)
        actual (vec actual)
        ids (fn [claims] (mapv claim-identifier claims))]
    (cond-> []
      (not= (count frozen) (count actual))
      (conj {:path [k :count] :frozen (count frozen) :actual (count actual)})

      (and (= (set (ids frozen)) (set (ids actual)))
           (not= (ids frozen) (ids actual)))
      (conj {:path [k :order] :frozen (ids frozen) :actual (ids actual)})

      :always
      (into (mapcat (fn [i]
                      (map #(assoc % :claim-id (claim-identifier (frozen i)))
                           (diff-values [k i] (frozen i) (actual i))))
                    (range (min (count frozen) (count actual)))))

      :always
      (into (map (fn [i] {:path [k i] :claim-id (claim-identifier (frozen i))
                          :frozen (frozen i) :actual ::missing})
                 (range (count actual) (count frozen))))

      :always
      (into (map (fn [i] {:path [k i] :claim-id (claim-identifier (actual i))
                          :frozen ::missing :actual (actual i)})
                 (range (count frozen) (count actual)))))))

(defn diff-description
  "Replay-mode differences between a frozen description `frozen` and the description
   `actual` a reader gets from the learning ontology. Returns a vector of
   `{:path :frozen :actual}`, empty when they agree. `:claim-id` is added for claim
   differences. A field present on one side and absent on the other is a difference,
   so a wholesale target must return no claim fields."
  [frozen actual]
  (into []
        (mapcat (fn [k]
                  (let [f (get frozen k ::absent)
                        a (get actual k ::absent)]
                    (if (and (contains? #{:claims :retired-claims} k)
                             (sequential? f) (sequential? a))
                      (diff-claim-sequence k f a)
                      (diff-values [k] f a)))))
        replay-compared-keys))

(defn- render-difference [{:keys [path claim-id frozen actual]}]
  (str "  " (pr-str path) (when claim-id (str " claim " claim-id))
       "\n    frozen: " (pr-str frozen)
       "\n    actual: " (pr-str actual)))

(defn- render-differences [diffs]
  (apply str (interpose "\n" (map render-difference diffs))))

(defn- scenario-files []
  (let [dir (io/resource "ai/obney/orc/ontology/fixtures/separation_oracle")]
    (if dir
      (->> (.listFiles (io/file dir))
           (filter #(.endsWith (.getName ^java.io.File %) ".edn"))
           (sort-by #(.getName ^java.io.File %)))
      [])))

(defn- load-scenarios []
  (mapv (fn [^java.io.File f]
          (assoc (fold/read-scenario-string (slurp f)) ::file (.getName f)))
        (scenario-files)))

(defn- start []
  {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
   :tenant-id (random-uuid)})

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (start)] (try ~@body (finally (es/stop (:event-store ~sym))))))

(defn- graph-event-count [ctx]
  (count (into [] (es/read (:event-store ctx)
                           {:tenant-id (:tenant-id ctx) :types lib/graph-event-types}))))

(defn- seams-or-fail
  "Both seam functions, or nil after recording a failed assertion that names every
   missing seam."
  []
  (let [replay (seam replay-seam)
        description (seam description-seam)]
    (is (some? replay) (str "missing seam " replay-seam
                            " (slices 27 and 33): the replay write path into the learning ontology"))
    (is (some? description) (str "missing seam " description-seam
                                 " (slices 27 and 28): the learning ontology read path"))
    (when (and replay description) {:replay! @replay :description @description})))

(defn- targets-of [descriptions]
  (for [[granularity by-id] (sort-by (comp pr-str key) descriptions)
        [target-id _] (sort-by (comp pr-str key) by-id)]
    [granularity target-id]))

(defn- read-all
  "Every listed target's description as the seam returns it."
  [description ctx targets]
  (into {} (map (fn [[granularity target-id]]
                  [[granularity target-id] (description ctx granularity target-id)]))
        targets))

(deftest replaying-each-frozen-log-reproduces-the-frozen-descriptions
  (let [scenarios (load-scenarios)]
    (is (seq scenarios) "the frozen oracle scenarios are on the test classpath")
    (doseq [{:keys [scenario events outputs] ::keys [file]} scenarios]
      (testing (str file)
        (when-let [{:keys [replay! description]} (seams-or-fail)]
          (with-ctx [ctx]
            (replay! ctx events)
            (doseq [[granularity target-id] (targets-of (:descriptions outputs))]
              (let [frozen (get-in outputs [:descriptions granularity target-id])
                    actual (description ctx granularity target-id)
                    diffs (diff-description frozen actual)]
                (is (empty? diffs)
                    (str scenario " " granularity " " target-id
                         " differs in " (count diffs) " place(s):\n"
                         (render-differences diffs)))))))))))

(deftest replaying-the-same-log-twice-changes-nothing
  (doseq [{:keys [scenario events outputs] ::keys [file]} (load-scenarios)]
    (testing (str file)
      (when-let [{:keys [replay! description]} (seams-or-fail)]
        (with-ctx [ctx]
          (let [targets (targets-of (:descriptions outputs))
                _ (replay! ctx events)
                before (read-all description ctx targets)
                events-before (graph-event-count ctx)
                _ (replay! ctx events)
                after (read-all description ctx targets)]
            (is (= before after) (str scenario ": descriptions changed on the second replay"))
            (is (= events-before (graph-event-count ctx))
                (str scenario ": the second replay appended graph events"))))))))

(def wholesale-event-types
  "The event type that records a whole body at each wholesale granularity."
  {:node-type :ontology/node-type-description-updated
   :node-instance :ontology/node-instance-description-updated
   :tree-fingerprint :ontology/tree-description-updated
   :tree-class :ontology/tree-description-updated})

(defn legacy-baseline-rows
  "The rows of the legacy baseline fixture: wholesale bodies folded from a production
   dump, each with the pre-CC-22b parent-inference signature that
   `:expected-signature` pins for a different check."
  []
  (:rows (edn/read-string {:readers fold/edn-readers}
                          (slurp (io/resource "cc22b_legacy_baseline.edn")))))

(defn legacy-baseline-events
  "One wholesale description event per baseline row, with deterministic identifiers
   and timestamps."
  [rows]
  (into []
        (map-indexed
         (fn [i {:keys [granularity target-id body]}]
           {:event/id (java.util.UUID/nameUUIDFromBytes (.getBytes (str "cc22b-baseline-" i) "UTF-8"))
            :event/type (wholesale-event-types granularity)
            :target-type granularity
            :target-id target-id
            :body body
            :recorded-at "2026-01-01T00:00:00+00:00"}))
        rows))

(deftest the-legacy-baseline-has-the-shape-the-harness-relies-on
  (let [rows (legacy-baseline-rows)]
    (is (seq rows))
    (is (every? #(contains? wholesale-event-types (:granularity %)) rows)
        "every baseline row is at a wholesale granularity")
    (is (every? (comp map? :body) rows) "every baseline body is a description body")
    (is (every? (comp string? :expected-signature) rows)
        "the expected signature is the output of another check, not a description")
    (is (not-any? #(contains? (:body %) :claims) rows)
        "the baseline holds bodies, not claim sets")))

(deftest the-legacy-baseline-bodies-keep-their-bodies-through-replay
  (let [events (legacy-baseline-events (legacy-baseline-rows))
        frozen (:descriptions (fold/fold-outputs events))]
    (is (seq frozen))
    (when-let [{:keys [replay! description]} (seams-or-fail)]
      (with-ctx [ctx]
        (replay! ctx events)
        (doseq [[granularity target-id] (targets-of frozen)]
          (let [diffs (diff-description (get-in frozen [granularity target-id])
                                        (description ctx granularity target-id))]
            (is (empty? diffs)
                (str "baseline " granularity " " target-id " differs:\n"
                     (render-differences diffs)))))))))

(defn- first-target-where
  "The description of the first frozen target for which `pred` holds."
  [scenarios pred]
  (first (for [{:keys [outputs]} scenarios
               [_ by-id] (:descriptions outputs)
               [_ d] by-id
               :when (pred d)]
           d)))

(deftest the-comparison-reports-exactly-the-difference-it-is-given
  (let [scenarios (load-scenarios)
        with-claims (first-target-where scenarios (comp seq :claims))
        with-retired (first-target-where scenarios (comp seq :retired-claims))
        claim (first (:claims with-claims))
        last-claim (last (:claims with-claims))]
    (testing "the oracle gives the comparison real data"
      (is (some? with-claims) "some frozen target has live claims")
      (is (some? with-retired) "some frozen target has retired claims"))
    (testing "an identical description has no differences"
      (is (= [] (diff-description with-claims with-claims))))
    (testing "one changed claim field is reported as that field of that claim"
      (is (= [{:path [:claims 0 :support]
               :claim-id (:claim-id claim)
               :frozen (:support claim)
               :actual (inc (:support claim))}]
             (diff-description with-claims
                               (assoc-in with-claims [:claims 0 :support] (inc (:support claim)))))))
    (testing "one changed retired-claim field is reported with its nested path"
      (let [retired (first (:retired-claims with-retired))]
        (is (= [{:path [:retired-claims 0 :claim :status]
                 :claim-id (claim-identifier retired)
                 :frozen (get-in retired [:claim :status])
                 :actual :bogus}]
               (diff-description with-retired
                                 (assoc-in with-retired [:retired-claims 0 :claim :status] :bogus))))))
    (testing "a changed body key and a changed update time are each reported alone"
      (is (= [{:path [:current :summary] :frozen (get-in with-claims [:current :summary])
               :actual "x"}]
             (diff-description with-claims (assoc-in with-claims [:current :summary] "x"))))
      (is (= [{:path [:updated-at] :frozen (:updated-at with-claims) :actual "x"}]
             (diff-description with-claims (assoc with-claims :updated-at "x")))))
    (testing "a dropped claim is reported by count and by the claim it was"
      (is (= [{:path [:claims :count] :frozen (count (:claims with-claims))
               :actual (dec (count (:claims with-claims)))}
              {:path [:claims (dec (count (:claims with-claims)))]
               :claim-id (:claim-id last-claim)
               :frozen last-claim :actual ::missing}]
             (diff-description with-claims (update with-claims :claims pop)))))
    (testing "the excluded fields are not compared"
      (is (= [] (diff-description with-claims
                                  (assoc with-claims :history [:other] :claim-set-version 99)))))))
