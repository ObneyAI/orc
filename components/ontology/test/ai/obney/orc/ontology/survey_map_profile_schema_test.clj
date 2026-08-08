(ns ai.obney.orc.ontology.survey-map-profile-schema-test
  "SURVEY-MAP (A) — the Survey :profile write schema must carry, PER KEY, the
   MEANING + how-to-build + a worked EXAMPLE (the reference pattern from
   bryc understand_student / obney-ops transcript_correction: schema
   :description ONLY, NO JSON-in-prompt). Two guarantees:

     1. RENDERING: executor/malli-schema->description on the profile schema
        surfaces each key's rich description (today: a thin \"any value\") so
        the model sees the build guidance through the structured contract, not
        only the advisory prompt.
     2. VALIDATION: the schema accepts a real profile MAP and REJECTS a bare
        String (the C1 map-not-string contract) AND declares real collection
        types per key so the (C) PF-1 salvage can trigger."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [malli.core :as m]
            [ai.obney.orc.ontology.core.survey-subbehavior :as survey]
            [ai.obney.orc.orc-service.core.executor :as executor]))

(deftest profile-schema-rendering-carries-per-key-meaning-and-example
  (testing "malli-schema->description surfaces each profile key's meaning + a worked example"
    (let [rendered (executor/malli-schema->description survey/profile-contract-schema)]
      ;; Each key is present with its type and a description (not \"any value\").
      (is (str/includes? rendered "entity-candidates")
          "the entity-candidates key is named")
      (is (str/includes? rendered "identifying-keys")
          "the identifying-keys key is named")
      (is (str/includes? rendered "embed-worthy-fields")
          "the embed-worthy-fields key is named")
      ;; MEANING phrases from the descriptions surface.
      (is (str/includes? rendered "IDENTIFY")
          "identifying-keys carries its MEANING (which fields identify an entity)")
      (is (str/includes? rendered "FREE-TEXT")
          "embed-worthy-fields carries its MEANING (free-text fields worth embedding)")
      ;; WORKED EXAMPLES from the descriptions surface — the concrete fragments.
      ;; SD-1 renders these descriptions into the Survey node's PROMPT, so the
      ;; schema's examples are now read by the model. They were de-verticalized
      ;; (O*NET occupation/SOC -> a neutral product/assembly-step illustration)
      ;; because a domain-flavoured example anchors the model toward that domain's
      ;; entity shapes on an unrelated source — discipline 12. The fragments below
      ;; are the new neutral literals; the ASSERTION is unchanged in intent: a
      ;; concrete worked example value must surface, not a bare type.
      (is (str/includes? rendered "product-code")
          "a worked example value surfaces (build-guidance, not a bare type)")
      (is (str/includes? rendered "PRD-4417")
          "the :sample worked example surfaces a real row value")
      ;; The thin failure mode is gone: no key renders as the bare
      ;; \"<key>?: any value\" with no description (the pre-enrichment shape).
      (is (not (str/includes? rendered "entity-candidates?: any value"))
          "entity-candidates no longer renders as the thin bare \"any value\"")
      (is (str/includes? rendered "Example:")
          "the rendering carries worked EXAMPLES (build-guidance)"))))

(deftest profile-schema-validates-a-real-map-rejects-a-string
  (testing "the schema accepts a real profile MAP and rejects a bare String"
    (let [real-profile {:entity-candidates ["occupation" "task"]
                        :identifying-keys {"occupation" ["onet-soc-code"]}
                        :scope-fields ["data-release-year"]
                        :linking-keys ["onet-soc-code"]
                        :grain-signals ["multiple rows per occupation"]
                        :sample [{"onet-soc-code" "15-1252.00" "title" "Software Developers"}]
                        :embed-worthy-fields ["title"]}]
      (is (m/validate survey/profile-contract-schema real-profile)
          "a real, model-variable profile map validates")
      (is (m/validate survey/profile-contract-schema {})
          "an empty map validates the SHAPE (degrade-to-empty)")
      (is (not (m/validate survey/profile-contract-schema
                           "{:entity-candidates [\"occupation\"]}"))
          "a bare STRING (the JSON/EDN-text failure mode) is REJECTED — never a String across :delegate"))))

(deftest profile-schema-keys-declare-collection-types
  (testing "each key declares a real collection type (so PF-1 salvage can trigger),
            and the outer schema is a structured [:map …] carrying a :description"
    (is (= :map (first survey/profile-contract-schema))
        "the outer schema is a structured [:map …], never a bare :map keyword")
    (is (string? (:description (second survey/profile-contract-schema)))
        "the outer map carries a :description")
    ;; Every declared key's value schema is a collection ([:vector …]/[:map-of …]).
    (let [entries (filter vector? (drop 2 survey/profile-contract-schema))]
      (is (seq entries) "the schema has typed field entries")
      (doseq [entry entries]
        (let [field-key (first entry)
              field-schema (last entry)]
          (is (and (vector? field-schema)
                   (#{:vector :map-of} (first field-schema)))
              (str "key " field-key " declares a collection type (vector/map-of), not a scalar/:any")))))))
