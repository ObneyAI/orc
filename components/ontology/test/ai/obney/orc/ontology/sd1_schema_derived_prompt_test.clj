(ns ai.obney.orc.ontology.sd1-schema-derived-prompt-test
  "SD-1 — the shape instructions a model receives must be DERIVED from the
   declared schema for that write, never maintained alongside it.

   MEASURED. `profile-contract-schema` declares, for `:sample`:

       \"A few REPRESENTATIVE ROW MAPS read verbatim from the source — each entry
        a real map of column-name -> value (NOT a string). Build by copying 2-3
        rows you sampled. Example: [{\\\"onet-soc-code\\\" \\\"15-1252.00\\\" …}].\"

   The instruction the model actually received was a separately hand-written line:

       \":sample — vector of a few representative row maps read from the source\"

   The \"NOT a string\" warning, the build instruction and the worked example were
   written, stored, and NEVER SHOWN to the party being constrained. The model
   returned strings; the source extracted zero concepts; the run produced an empty
   graph. Three salvage slices (PF-1/PF-2/PF-3) now catch that malformation — this
   slice removes a reason it is produced.

   Two texts describing one contract will drift, and the drift is INVISIBLE
   because only one of them is ever read by the model. The declared schema is the
   single source of truth: what validates the write is what instructs the write.

   RED BY DESIGN: `survey-prompt` does not reference `profile-contract-schema`."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [ai.obney.orc.ontology.core.survey-subbehavior :as survey]))

(defn- schema-descriptions
  "Every `:description` declared on a top-level field of the profile contract."
  [schema]
  (->> (drop 2 schema)                     ; skip :map + its properties map
       (keep (fn [entry]
               (let [spec (last entry)]
                 (when (vector? spec)
                   (some #(when (and (map? %) (:description %)) (:description %))
                         spec)))))
       (into [])))

;; obligation: rule-success.DeriveShapeInstructionsFromDeclaredSchema
(deftest every-declared-description-reaches-the-model
  (testing "each field's declared :description appears VERBATIM in the instruction
            the model receives — otherwise the constraint exists only where the
            model cannot read it"
    (let [prompt (survey/survey-prompt :excel)
          descriptions (schema-descriptions survey/model-profile-contract-schema)]
      (is (seq descriptions) "the schema does declare descriptions (fixture sanity)")
      (doseq [d descriptions]
        (is (str/includes? prompt d)
            (str "this declared description never reaches the model: "
                 (subs d 0 (min 70 (count d)))))))))

;; obligation: invariant.NoHandMaintainedShapeInstruction
(deftest mechanical-evidence-is-not-model-authored
  (testing "Survey still samples for reasoning but cannot emit its own evidence"
    (let [prompt (survey/survey-prompt :excel)]
      (is (str/includes? prompt "SAMPLE a few real rows"))
      (is (str/includes? prompt "Do NOT emit :sample"))
      (is (not (str/includes? prompt "SAMPLE: keep a few representative"))
          "the inherited Profile output block must not contradict the mechanical seam"))))

(deftest the-worked-example-reaches-the-model
  (testing "the schema carries a worked example; an example is the single most
            effective instruction for a shape, and it was being withheld"
    (let [prompt (survey/survey-prompt :excel)]
      (is (str/includes? prompt "product-code")
          "the declared example appears in the instruction. NOTE: the example is
           deliberately DOMAIN-FREE — an O*NET-flavoured example in a
           general-purpose builder is real leakage that can anchor the model
           toward occupation-shaped entities on an unrelated source, and the
           existing domain-agnostic test correctly forbids it."))))

;; obligation: rule-failure.DeriveShapeInstructionsFromDeclaredSchema.1
(deftest the-prompt-is-DERIVED-not-merely-overlapping
  (testing "THE PROOF OF DERIVATION: change the declared schema and the
            instruction must change with it. Without this, a prompt that happens
            to contain today's text passes while still being hand-maintained"
    (let [sentinel "SENTINEL-DERIVATION-PROOF-9F3A"
          patched (mapv (fn [entry]
                          (if (and (vector? entry) (= :scope-fields (first entry)))
                            [:scope-fields {:optional true}
                             [:vector {:description sentinel} :string]]
                            entry))
                        survey/profile-contract-schema)]
      (with-redefs [survey/profile-contract-schema patched]
        (is (str/includes? (survey/survey-prompt :excel) sentinel)
            "a schema edit must flow into the instruction — this is what makes
             drift structurally impossible")))))

(deftest every-declared-field-is-named
  (testing "no declared field is silently omitted from the instruction — a field
            the model is never told about cannot be filled correctly"
    (let [prompt (survey/survey-prompt :excel)
          field-keys (->> (drop 2 survey/model-profile-contract-schema)
                          (keep #(when (vector? %) (first %)))
                          (filter keyword?))]
      (is (seq field-keys) "fixture sanity")
      (doseq [k field-keys]
        (is (str/includes? prompt (name k))
            (str "declared field never named in the instruction: " k))))))
