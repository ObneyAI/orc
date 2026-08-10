(ns ai.obney.orc.orc-service.pf3-final-map-expansion-test
  "PF-3 (hand-authored) — the SHAPE of `final!` per-field expansion, and where it
   deliberately STOPS.

   The propagated contract (`pf3-final-map-field-salvage-test`) pins the incident
   itself: a `final!` map whose declared collection FIELDS arrived as JSON text.
   This namespace pins the surrounding blast radius, which matters because
   `orc-service` is the engine every ORC consumer runs through:

     1. SCALAR fields of an expanded map are NEVER parsed — a `:string` field
        holding \"[1 2 3]\" stays that exact String. Expansion is driven by the
        DECLARED spec, never by what the value happens to look like;
     2. the three depths COMPOSE on one pass — a whole-value String (PF-1) is
        salvaged into a map, THEN walked per field (PF-3), and PF-2's element
        depth then applies inside a salvaged field;
     3. a field declared `[:map-of …]` is covered, not just `[:vector …]`;
     4. an OPTIONAL field carries its own declared spec and is expanded too;
     5. a node with MULTIPLE `:writes` expands only the map-schema ones; a
        non-map write keeps exactly the single top-level entry it always had;
     6. an EMPTY final! map is untouched and flags nothing;
     7. a write with NO declared schema is untouched (no expansion, no parse).

   Same `execute-repl-researcher-rlm` seam and redefed `llm/predict` as the
   propagated namespace."
  (:require [ai.obney.orc.orc-service.core.executor :as executor]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]))

(defn- bb
  "A blackboard from {write-key schema} pairs."
  [schemas]
  (into {} (for [[k s] schemas]
             [k {:key k :schema s :value nil :version 0}])))

(defn- run-final
  "Run a repl-researcher whose phase-1 code calls (final! <final-map>) with
   `writes` declared against `schemas`."
  [schemas final-map]
  (let [node {:type :repl-researcher
              :instruction "Profile the source"
              :reads []
              :writes (vec (keys schemas))
              :rlm {:recursive? false :allow-emit-tree? false}
              :max-iterations 3}]
    (with-redefs [llm/predict
                  (fn [_provider _module _inputs _opts]
                    {:outputs {:code (str "(final! " (pr-str final-map) ")")}
                     :usage {:prompt_tokens 40 :completion_tokens 20 :total_tokens 60}})]
      (executor/execute-repl-researcher-rlm
        node (bb schemas) :openrouter {}))))

;; --- 1. scalar fields are the boundary -------------------------------------

(deftest scalar-fields-of-an-expanded-map-are-never-parsed
  (testing "a :string field holding text that LOOKS like EDN stays that exact
            String — expansion follows the DECLARED spec, not the value"
    (let [schemas {:profile [:map
                             [:row-count :int]
                             [:notes :string]
                             [:entity-candidates [:vector :string]]]}
          result (run-final schemas {:profile {:row-count 42
                                               :notes "[1 2 3]"
                                               :entity-candidates "[\"A\"]"}})
          profile (get-in result [:outputs :profile])]
      (is (= :success (:status result)) (str "got " (:status result) " " (:error result)))
      (is (= 42 (:row-count profile)) "an :int field is untouched")
      (is (= "[1 2 3]" (:notes profile))
          "a :string field is NOT EDN-parsed even though it would parse")
      (is (= ["A"] (:entity-candidates profile))
          "the collection-spec field on the same map IS salvaged"))))

;; --- 2. the three depths compose on one pass -------------------------------

(deftest whole-value-string-then-per-field-then-element-depth-all-compose
  (testing "PF-1 parses the whole :profile String into a map, PF-3 then walks its
            declared fields, and PF-2 then reaches inside a salvaged field"
    (let [schemas {:profile [:map
                             [:entity-candidates [:vector :string]]
                             [:sample [:vector [:map-of :string :any]]]]}
          inner "{:entity-candidates \"[\\\"Institution\\\"]\" :sample [\"{\\\"code\\\" 1}\"]}"
          result (run-final schemas {:profile inner})
          profile (get-in result [:outputs :profile])]
      (is (= :success (:status result)) (str "got " (:status result) " " (:error result)))
      (is (map? profile) "PF-1: the whole value was text and became a map")
      (is (= ["Institution"] (:entity-candidates profile))
          "PF-3: a field of the freshly salvaged map was text and was salvaged")
      (is (= [{"code" 1}] (:sample profile))
          "PF-2: the element depth still applies inside that salvaged field"))))

;; --- 3. :map-of fields, not only :vector fields ----------------------------

(deftest a-map-of-field-is-expanded-and-salvaged
  (testing "a field declared [:map-of …] is a collection spec like any other"
    (let [schemas {:profile [:map [:by-column [:map-of :string :any]]]}
          result (run-final schemas {:profile {:by-column "{\"instid\" 3}"}})]
      (is (= :success (:status result)) (str "got " (:status result) " " (:error result)))
      (is (= {"instid" 3} (get-in result [:outputs :profile :by-column]))))))

;; --- 4. optional fields carry their own spec -------------------------------

(deftest an-optional-field-is-expanded-with-its-own-declared-spec
  (testing "Malli field options must not shadow the field's spec during expansion"
    (let [schemas {:profile [:map [:linking-keys {:optional true} [:vector :string]]]}
          result (run-final schemas {:profile {:linking-keys "[\"instid\"]"}})]
      (is (= :success (:status result)) (str "got " (:status result) " " (:error result)))
      (is (= ["instid"] (get-in result [:outputs :profile :linking-keys]))))))

;; --- 5. multiple writes; only the map-schema ones expand -------------------

(deftest only-map-schema-writes-expand-and-non-map-writes-are-unchanged
  (testing "a node writing both a map and a vector: the map expands per field,
            the vector keeps exactly the single top-level entry it always had"
    (let [schemas {:profile [:map [:linking-keys [:vector :string]]]
                   :tags [:vector :string]}
          result (run-final schemas {:profile {:linking-keys "[\"instid\"]"}
                                     :tags "[\"pseo\"]"})]
      (is (= :success (:status result)) (str "got " (:status result) " " (:error result)))
      (is (= ["instid"] (get-in result [:outputs :profile :linking-keys]))
          "the map write expanded per declared field")
      (is (= ["pseo"] (get-in result [:outputs :tags]))
          "PF-1's top-level whole-value salvage on the non-map write is intact"))))

(deftest an-unsalvageable-field-of-one-write-does-not-suppress-the-other
  (testing "SALVAGE IS NOT TOLERANCE, per path — the good write still salvages
            and the bad FIELD is named on the loud-failure path, not dropped"
    (let [schemas {:profile [:map [:linking-keys [:vector :string]]]
                   :tags [:vector :string]}
          result (run-final schemas {:profile {:linking-keys "nope not a collection"}
                                     :tags "[\"pseo\"]"})]
      (is (= :failure (:status result)))
      (is (= ["pseo"] (get-in result [:outputs :tags])))
      (is (= "nope not a collection" (get-in result [:outputs :profile :linking-keys]))
          "the raw text is preserved verbatim for the re-ask, never coerced")
      (is (re-find #":profile :linking-keys" (str (:error result)))
          "the error names the NESTED path so the node knows which field to redo"))))

;; --- 6/7. empty map, and a write with no declared schema -------------------

(deftest an-empty-map-write-is-untouched-and-flags-nothing
  (testing "an empty :profile map reaches salvage only alongside a non-empty
            sibling write (the sandbox's pre-existing all-empty final! guard
            rejects an entirely blank final! before salvage is ever consulted).
            Expansion must then find no field present, salvage nothing, and
            flag nothing"
    (let [schemas {:profile [:map [:linking-keys [:vector :string]]]
                   :tags [:vector :string]}
          result (run-final schemas {:profile {} :tags ["pseo"]})]
      (is (= :success (:status result)) (str "got " (:status result) " " (:error result)))
      (is (= {} (get-in result [:outputs :profile]))))))

(deftest an-empty-collection-field-is-untouched
  (testing "an empty vector under a collection spec is a legitimate value —
            never flagged as unsalvageable"
    (let [schemas {:profile [:map
                             [:linking-keys [:vector :string]]
                             [:entity-candidates [:vector :string]]]}
          result (run-final schemas {:profile {:linking-keys []
                                               :entity-candidates "[\"A\"]"}})]
      (is (= :success (:status result)) (str "got " (:status result) " " (:error result)))
      (is (= [] (get-in result [:outputs :profile :linking-keys])))
      (is (= ["A"] (get-in result [:outputs :profile :entity-candidates]))))))

(deftest a-write-with-no-declared-schema-is-untouched
  (testing "expansion is schema-driven; with no schema there is nothing to expand"
    (let [schemas {:profile nil}
          result (run-final schemas {:profile {:linking-keys "[\"instid\"]"}})]
      (is (= :success (:status result)) (str "got " (:status result) " " (:error result)))
      (is (= "[\"instid\"]" (get-in result [:outputs :profile :linking-keys]))
          "no declared spec means no parse — the value crosses verbatim"))))
