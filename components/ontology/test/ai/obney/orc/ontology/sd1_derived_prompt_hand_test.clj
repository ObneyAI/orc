(ns ai.obney.orc.ontology.sd1-derived-prompt-hand-test
  "SD-1, hand-authored cycles — the cases the propagated contract does not pin.

   The propagated suite proves that TODAY's declared descriptions reach the model
   and that a sentinel description flows through. Three things it leaves open, and
   each is a way the fix could be half-done:

     1. A field that declares NO `:description` could be silently dropped — the
        model would never learn the key exists.
     2. Derivation could be wired for ONE medium (the propagated tests only
        exercise `:excel`) while csv / sql / text keep a hand-written block.
     3. Full descriptions could bloat the instruction past a sane size.

   Plus the strongest anti-coincidence check available: REMOVE a field from the
   declared schema and its text must LEAVE the prompt. A hand-maintained block
   cannot pass that in either direction."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [ai.obney.orc.ontology.core.survey-subbehavior :as survey]))

(def ^:private media
  "Every source medium `survey-prompt` is built for."
  [:csv :sql :excel :text])

(defn- declared-descriptions
  [schema]
  (->> (drop 2 schema)
       (filter vector?)
       (keep (fn [entry]
               (->> (tree-seq coll? seq entry)
                    (filter map?)
                    (some :description))))
       (into [])))

(deftest a-field-with-no-declared-description-is-still-named
  (testing "a declared field that carries no :description must still be NAMED in
            the instruction, with its declared shape — a key the model is never
            told about cannot be filled"
    (let [patched (conj survey/profile-contract-schema
                        [:undescribed-field {:optional true} [:vector :string]])]
      (with-redefs [survey/profile-contract-schema patched]
        (let [prompt (survey/survey-prompt :csv)]
          ;; The rendering comes from orc-service's existing schema describer,
          ;; which names a field and prints its TYPE; only a `:description`, when
          ;; declared, adds the em-dash guidance after it. So the assertion is on
          ;; the describer's rendering (`name?: type`), NOT on raw Malli source.
          ;; Intent unchanged: the field is NAMED and its SHAPE conveyed.
          (is (str/includes? prompt "undescribed-field?")
              "the field is named even though it declares no description")
          (is (str/includes? prompt "undescribed-field?: list of string")
              "its rendered shape stands in for the missing description"))))))

(deftest derivation-applies-to-every-source-medium
  (testing "every medium's prompt carries every declared description — the
            propagated suite only exercises :excel, so a per-medium special case
            would pass it while leaving csv/sql/text hand-maintained"
    (let [descriptions (declared-descriptions survey/model-profile-contract-schema)]
      (is (seq descriptions) "fixture sanity")
      (doseq [fmt media
              d descriptions]
        (is (str/includes? (survey/survey-prompt fmt) d)
            (str "medium " fmt " is missing a declared description: "
                 (subs d 0 (min 60 (count d)))))))))

(deftest the-derived-block-is-identical-across-media
  (testing "the shape instruction is the SAME text for every medium — only the
            tool catalog differs. Any per-medium divergence in the derived block
            is a special case"
    (let [sentinel "MEDIUM-UNIFORMITY-PROBE-51CC"
          patched (mapv (fn [entry]
                          (if (and (vector? entry) (= :scope-fields (first entry)))
                            [:scope-fields {:optional true}
                             [:vector {:description sentinel} :string]]
                            entry))
                        survey/profile-contract-schema)]
      (with-redefs [survey/profile-contract-schema patched]
        (doseq [fmt media]
          (is (str/includes? (survey/survey-prompt fmt) sentinel)
              (str "a schema edit does not reach the " fmt " prompt")))))))

(deftest removing-a-model-authored-field-removes-it-from-the-instruction
  (testing "derivation in the NEGATIVE direction: drop a field from the schema and
            its text must leave the prompt. Hand-maintained text cannot do this —
            it would linger, instructing the model about a key that no longer
            exists"
    (let [scope-description
          (->> (drop 2 survey/profile-contract-schema)
               (filter #(and (vector? %) (= :scope-fields (first %))))
               (mapcat #(->> (tree-seq coll? seq %) (filter map?) (keep :description)))
               (first))
          without-scope (vec (remove #(and (vector? %) (= :scope-fields (first %)))
                                     survey/profile-contract-schema))]
      (is (string? scope-description) "fixture sanity: :scope-fields declares a description")
      (is (str/includes? (survey/survey-prompt :csv) scope-description)
          "baseline: the declared description is present while the field is declared")
      (with-redefs [survey/profile-contract-schema without-scope]
        (is (not (str/includes? (survey/survey-prompt :csv) scope-description))
            "the dropped field's instruction text is gone with it")))))

(deftest the-derived-prompt-stays-a-sane-size
  (testing "carrying the full declared descriptions must not bloat the node's
            instruction to the point of crowding the model's context"
    (doseq [fmt media]
      (let [n (count (survey/survey-prompt fmt))]
        (is (< n 20000)
            (str "the " fmt " prompt is " n " chars — a static node instruction "
                 "this large crowds the tool output the node must reason over"))))))
