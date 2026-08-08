(ns ai.obney.orc.orc-service.pf2-element-depth-composition-test
  "PF-2 (hand-authored) — how element-depth salvage COMPOSES, and where it
   deliberately STOPS.

   The propagated contract (`pf2-element-depth-salvage-test`) pins the incident
   itself. This namespace pins the surrounding shape, which matters because
   `orc-service` is the engine every ORC consumer runs through:

     1. it composes with PF-1's FLATTENED nested-field path (:original-key +
        :nested-key), because the flattened field carries its own declared spec;
     2. it composes with PF-1's own salvage — a whole-value String that parses
        into a collection OF TEXT is caught on the same pass, so the
        NoDeclaredCollectionLandsAsText invariant holds at both depths;
     3. it covers a :map-of's VALUES, not just a vector's elements;
     4. an empty collection is untouched (no regression);
     5. IT DOES NOTHING when the DECLARED element spec is not itself a
        collection — [:vector :string] and [:vector :any] elements stay verbatim
        text. This is the blast-radius boundary: recursion is driven by the
        DECLARED spec, never by what the value happens to look like."
  (:require [ai.obney.orc.orc-service.core.executor :as executor]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dscloj.core :as dscloj]))

(def base-node
  {:id #uuid "00000000-0000-0000-0000-00000000f003"
   :type :leaf
   :executor :ai
   :model "fake/model"
   :instruction "Return representative row maps."
   :reads [:question]
   :writes [:sample]})

(def question-entry
  {:key :question :schema :string :value "Profile the source." :version 1})

(defn- bb
  "A blackboard with one declared write `k` of schema `schema`."
  [k schema]
  {:question question-entry
   k {:key k :schema schema :value nil :version 0}})

(defn- predict-returning [outputs]
  (fn [_provider _module _inputs _options]
    {:outputs outputs
     :usage {:prompt-tokens 10 :completion-tokens 10 :total-tokens 20}
     :model "fake/model"
     :raw-response (pr-str outputs)}))

(deftest depth-composes-with-the-flattened-nested-key-path
  (testing "a [:map …] write is flattened into one DSCloj field per nested field,
            each carrying its own declared spec — so a nested [:vector [:map-of …]]
            whose ELEMENTS arrive as text is salvaged in its nested slot, and the
            sibling scalar field is untouched"
    (let [node (assoc base-node :writes [:report] :instruction "Report with rows.")
          board (bb :report [:map
                             [:summary :string]
                             [:sample [:vector [:map-of :string :any]]]])]
      (with-redefs [dscloj/predict
                    (predict-returning
                     {:summary "Two rows sampled."
                      :sample ["{\"code\" \"15-1252.00\"}" "{\"code\" \"29-1141.00\"}"]})]
        (let [result (executor/execute-leaf node board :openrouter)
              sample (get-in result [:outputs :report :sample])]
          (is (= :success (:status result)))
          (is (= "Two rows sampled." (get-in result [:outputs :report :summary]))
              "the sibling scalar nested field is untouched")
          (is (every? map? sample)
              "depth reaches INSIDE the flattened nested field")
          (is (= "15-1252.00" (get (first sample) "code"))))))))

(deftest whole-value-text-that-parses-into-text-elements-is-salvaged-at-both-depths
  (testing "PF-1 and PF-2 run on the same pass: a whole-value String that parses
            into a VECTOR OF STRINGS must not stop half-salvaged — the invariant
            is that NOTHING under a declared collection write remains text"
    (with-redefs [dscloj/predict
                  (predict-returning {:sample "[\"{\\\"a\\\" 1}\" \"{\\\"b\\\" 2}\"]"})]
      (let [result (executor/execute-leaf base-node
                                          (bb :sample [:vector [:map-of :string :any]])
                                          :openrouter)
            sample (get-in result [:outputs :sample])]
        (is (= :success (:status result)))
        (is (= [{"a" 1} {"b" 2}] sample)
            "both depths salvaged in one pass")))))

(deftest map-of-VALUES-are-covered-not-only-vector-elements
  (testing "a [:map-of :string [:vector :any]] declares its VALUE spec as a
            collection, so a value that arrives as text is salvaged. The keys are
            never parsed — they are declared scalars"
    (with-redefs [dscloj/predict
                  (predict-returning {:sample {"cols" "[1 2 3]" "rows" "[\"a\" \"b\"]"}})]
      (let [result (executor/execute-leaf base-node
                                          (bb :sample [:map-of :string [:vector :any]])
                                          :openrouter)
            sample (get-in result [:outputs :sample])]
        (is (= :success (:status result)))
        (is (= {"cols" [1 2 3] "rows" ["a" "b"]} sample)
            "every declared-collection VALUE is parsed; the String keys stay keys")))))

(deftest an-unsalvageable-map-of-value-also-fails-loudly
  (testing "the map-of path obeys the same rule as the vector path — no dropping,
            no coercion, loud failure so the node re-asks"
    (with-redefs [dscloj/predict
                  (predict-returning {:sample {"cols" "[1 2 3]" "rows" "I could not build this"}})]
      (let [result (executor/execute-leaf base-node
                                          (bb :sample [:map-of :string [:vector :any]])
                                          :openrouter)]
        (is (= :failure (:status result)))
        (is (= 2 (count (get-in result [:outputs :sample])))
            "the bad entry is still there — nothing was quietly discarded")))))

(deftest empty-collection-is-untouched
  (testing "an empty declared collection has no elements to salvage and must not
            be mistaken for an unsalvageable one"
    (with-redefs [dscloj/predict (predict-returning {:sample []})]
      (let [result (executor/execute-leaf base-node
                                          (bb :sample [:vector [:map-of :string :any]])
                                          :openrouter)]
        (is (= :success (:status result)))
        (is (= [] (get-in result [:outputs :sample]))
            "byte-identical — empty in, empty out")))))

(deftest an-empty-map-write-is-not-flagged-by-element-salvage
  (testing "an empty MAP write fails on the executor's PRE-EXISTING nil-gate —
            `outputs-have-nil?` reads (every? nil? (vals {})) as vacuously true.
            That predates PF-1/PF-2 and fires identically under a SCALAR element
            spec where element salvage cannot run at all. What PF-2 owns is that
            it does not add a second reason: the empty map is untouched and is
            never named as an unsalvageable collection write"
    (doseq [schema [[:map-of :string [:vector :any]]  ;; PF-2 could fire here
                    [:map-of :string :string]]]       ;; …and cannot fire here
      (with-redefs [dscloj/predict (predict-returning {:sample {}})]
        (let [result (executor/execute-leaf base-node (bb :sample schema) :openrouter)]
          (is (= {} (get-in result [:outputs :sample]))
              "the empty map is passed through untouched by salvage")
          (is (not (str/includes? (str (:error result))
                                  "neither valid JSON nor valid EDN"))
              "and it is never reported as an unsalvageable collection write"))))))

(deftest a-scalar-declared-element-spec-is-never-parsed
  (testing "BLAST-RADIUS BOUNDARY — recursion is driven by the DECLARED element
            spec. [:vector :string] and [:vector :any] elements are legitimately
            text and must survive verbatim, even when they LOOK like EDN"
    (doseq [schema [[:vector :string] [:vector :any] [:map-of :string :string]]]
      (let [text-elements (if (= :map-of (first schema))
                            {"a" "{\"nested\" 1}"}
                            ["{\"nested\" 1}" "plain prose"])]
        (with-redefs [dscloj/predict (predict-returning {:sample text-elements})]
          (let [result (executor/execute-leaf base-node (bb :sample schema) :openrouter)]
            (is (= :success (:status result)) (str "untouched under " (pr-str schema)))
            (is (= text-elements (get-in result [:outputs :sample]))
                "verbatim — a scalar element spec means text IS the correct value")))))))
