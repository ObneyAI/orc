(ns ai.obney.orc.orc-service.pf3-final-map-field-salvage-test
  "PF-3 — a repl-researcher `final!` write must be expanded PER DECLARED FIELD
   before salvage, exactly as a leaf's writes already are.

   MEASURED INCIDENT (real pseo build). The survey — the one sanctioned
   repl-researcher in that pipeline — called `final!` with a proper MAP whose
   SEVEN FIELDS were each a String of valid JSON:

       :entity-candidates  \"[\\\"Institution\\\", \\\"Educational Program\\\"]\"
       :linking-keys       \"[\\\"instid\\\", \\\"cipcode\\\"]\"
       …

   `salvage-final-collection-writes` (SURVEY-MAP(C)) builds its field list with
   `:nested-key nil` HARDCODED, so it only ever asks \"is :profile ITSELF a
   String?\". :profile IS a proper map — the strings are one level in. Nothing
   fired, the write failed blackboard validation, model-extract never ran, and
   the source landed ZERO concepts.

   THREE DEPTH CASES, and this is the uncovered one:
     - the whole value is text                     -> PF-1  ✅
     - a vector's ELEMENTS are text                -> PF-2  ✅
     - a declared MAP's FIELDS are text via final! -> PF-3  ← here

   The `:ai` leaf path already expands a closed `[:map …]` write per field via
   `flatten-output-schema`. The `final!` path does not. The obligation is
   indifferent to which node kind produced the write; the implementation was not.

   SALVAGE IS NOT TOLERANCE — an unparseable field stays unsalvageable and takes
   the existing loud-failure path so the node re-asks, never landing a lie.

   Structure mirrors `survey_map_final_salvage_test` exactly (same
   `execute-repl-researcher-rlm` seam, same redefed `llm/predict`).

   RED BY DESIGN: per-field expansion of a `final!` map write does not exist yet."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.core.executor :as executor]
            [ai.obney.orc.llm.interface :as llm]))

(def ^:private profile-schema
  "A closed map with per-field collection specs — the survey profile's real shape."
  [:map {:closed false}
   [:entity-candidates [:vector :string]]
   [:linking-keys [:vector :string]]
   [:sample [:vector [:map-of :string :any]]]])

(defn- profile-blackboard []
  {:profile {:key :profile :schema profile-schema :value nil :version 0}})

(defn- final-code
  "Phase-1 code calling (final! {:profile <map>}) where the map's FIELDS are
   string literals — the incident's exact shape."
  [profile-map]
  (str "(final! {:profile " (pr-str profile-map) "})"))

(defn- run-final [profile-map]
  (let [node {:type :repl-researcher
              :instruction "Profile the source"
              :reads []
              :writes [:profile]
              :rlm {:recursive? false :allow-emit-tree? false}
              :max-iterations 3}]
    (with-redefs [llm/predict
                  (fn [_provider _module _inputs _opts]
                    {:outputs {:code (final-code profile-map)}
                     :usage {:prompt_tokens 40 :completion_tokens 20 :total_tokens 60}})]
      (executor/execute-repl-researcher-rlm
        node (profile-blackboard) :openrouter {}))))

;; obligation: invariant.FinalWritesAreExpandedLikeLeafWrites
;;             rule-success.SalvageDeclaredCollectionWrites
(deftest final-map-fields-that-arrive-as-text-are-salvaged
  (testing "THE INCIDENT: :profile is a proper map whose FIELDS are JSON strings.
            The top-level check passes, so only per-field expansion can save it"
    (let [result (run-final {:entity-candidates "[\"Institution\" \"Educational Program\"]"
                             :linking-keys "[\"instid\" \"cipcode\"]"})
          profile (get-in result [:outputs :profile])]
      (is (= :success (:status result))
          (str "salvage -> success; got " (:status result) " error " (:error result)))
      (is (vector? (:entity-candidates profile))
          "the field is a real vector, not a String — this is the whole slice")
      (is (= ["Institution" "Educational Program"] (:entity-candidates profile)))
      (is (= ["instid" "cipcode"] (:linking-keys profile))))))

;; obligation: invariant.NoDeclaredCollectionLandsAsText
(deftest no-declared-field-of-a-final-map-lands-as-text
  (testing "the invariant as a property: once the node reports success, NO field
            declared as a collection may still be text"
    (let [result (run-final {:entity-candidates "[\"A\"]"
                             :linking-keys "[\"k\"]"})]
      (when (= :success (:status result))
        (is (not-any? string? (vals (select-keys (get-in result [:outputs :profile])
                                                 [:entity-candidates :linking-keys])))
            "a successful node leaves no declared collection field as text")))))

(deftest an-unsalvageable-field-fails-loudly-and-is-not-dropped
  (testing "SALVAGE IS NOT TOLERANCE — a field that cannot be parsed into its
            declared shape takes the loud-failure path, never silently dropped"
    (let [result (run-final {:entity-candidates "[\"A\"]"
                             :linking-keys "this is not a collection at all"})]
      (is (not= :success (:status result))
          "the node does NOT report success with an unparseable declared field")
      (is (contains? (get-in result [:outputs :profile] {}) :linking-keys)
          "and the bad field was not quietly discarded to make it pass"))))

(deftest depth-composes-inside-a-final-map-field
  (testing "PF-2's element depth must still apply INSIDE a final! map field —
            the two fixes compose rather than shadow each other"
    (let [result (run-final {:sample ["{\"code\" \"15-1252.00\"}"]})
          sample (get-in result [:outputs :profile :sample])]
      (when (= :success (:status result))
        (is (every? map? sample)
            "a vector field's string ELEMENTS are salvaged too")))))

;; --- regression guards: SURVEY-MAP(C)'s existing behaviour must be untouched ---

(deftest whole-final-value-string-salvage-still-works
  (testing "REGRESSION GUARD — SURVEY-MAP(C)'s original case (the ENTIRE :profile
            value is text) must keep working exactly as before"
    (let [node {:type :repl-researcher
                :instruction "Profile the source"
                :reads [] :writes [:profile]
                :rlm {:recursive? false :allow-emit-tree? false}
                :max-iterations 3}
          edn "{:entity-candidates [\"Institution\"] :linking-keys [\"instid\"]}"]
      (with-redefs [llm/predict
                    (fn [_provider _module _inputs _opts]
                      {:outputs {:code (str "(final! {:profile " (pr-str edn) "})")}
                       :usage {:prompt_tokens 40 :completion_tokens 20 :total_tokens 60}})]
        (let [result (executor/execute-repl-researcher-rlm
                       node (profile-blackboard) :openrouter {})]
          (is (= :success (:status result)))
          (is (map? (get-in result [:outputs :profile]))
              "still salvaged from a whole-value String"))))))

(deftest already-correct-fields-are-untouched
  (testing "REGRESSION GUARD — a well-formed final! map is not re-parsed or reshaped"
    (let [m {:entity-candidates ["Institution"] :linking-keys ["instid"]}
          result (run-final m)]
      (is (= :success (:status result)))
      (is (= ["Institution"] (get-in result [:outputs :profile :entity-candidates]))
          "byte-identical to what the model returned"))))
