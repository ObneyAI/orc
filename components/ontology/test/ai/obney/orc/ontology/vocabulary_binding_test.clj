(ns ai.obney.orc.ontology.vocabulary-binding-test
  "MT-7a — vocabulary binding + enforcement seam (PURE core).

   The model-spec's discovered `:entity-types` is the CANONICAL ENTITY-TYPE
   VOCABULARY for all of a source's containers (ADR-0001). Every per-container
   extraction author must emit a declared type; enforcement is deterministic
   normalized-EXACT matching (the SAME case/separator normalization GC-1's
   identity uses) with snap-to-canonical-spelling. NO fuzzy/substring matching —
   `job-zones/occupation` must NOT resolve to `Occupation` (vocabulary
   freelancing stays excluded + surfaced, never silently over-merged).

   Tracer 1 — `resolve-entity-type` (+ its vocab constructor `canonical-types`):
   exact match; case/separator variants snap to the canonical spelling; alias
   match when aliases are present; the no-fuzzy assertion; unknown → nil."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.java.io :as io]
            [ai.obney.orc.ontology.core.vocabulary-binding :as vb]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.orc-service.interface :as dsl]))

;; Storage-amplification test seam: the real per-container child tick blackboard
;; is metadata only, with values resolved from the value log. These tests inject
;; child results by stubbing dsl/get-tick-blackboard to a value-carrying stub bb
;; {k {:value v}}; this mirrors value-log resolution by reading those values off
;; the stub bb it is handed.
(defn- stub-resolve-writes
  [_es _tenant _tick bb ks]
  (reduce (fn [m k]
            (let [v (:value (get bb k))]
              (if (some? v) (assoc m k v) m)))
          {} ks))

;; ---------------------------------------------------------------------------
;; The vocab fixture — generic names only (#12: domain-agnostic; the vocabulary
;; is the runtime model-spec's, never baked).
;; ---------------------------------------------------------------------------

(def ^:private model-spec
  {:entity-types [{:type "Occupation" :uri-keying-fields ["code"]}
                  {:type "Job Element" :uri-keying-fields ["element id"]}
                  {:type "Scale"
                   :uri-keying-fields ["scale id"]
                   :aliases ["Measurement Scale" "rating-scale"]}]})

(def ^:private vocab (vb/canonical-types model-spec))

(deftest canonical-types-returns-the-declared-vocabulary
  (testing "canonical-types returns one entry per declared entity-type, carrying
            the canonical :type spelling + its keying fields + aliases when present"
    (is (= ["Occupation" "Job Element" "Scale"] (mapv :type vocab))
        "the canonical :type spellings, in declaration order")
    (is (= ["code"] (:uri-keying-fields (first vocab)))
        "each entry carries its uri-keying-fields")
    (is (= ["Measurement Scale" "rating-scale"] (:aliases (nth vocab 2)))
        "aliases are tolerated and carried when present (schema is {:closed false})")
    (is (nil? (:aliases (first vocab)))
        "an entry without aliases simply has none (match on :type only)"))
  (testing "a string-form :entity-types (the C1 parse fragility) is coerced —
            the SAME coercion normalize-model-spec applies (no fork)"
    (is (= ["Occupation"]
           (mapv :type (vb/canonical-types
                        {:entity-types "[{:type \"Occupation\" :uri-keying-fields [\"code\"]}]"})))))
  (testing "entries with no usable :type are dropped honestly (they cannot bind)"
    (is (= ["Occupation"]
           (mapv :type (vb/canonical-types
                        {:entity-types [{:type "Occupation"} {:uri-keying-fields ["x"]} {:type "   "}]}))))))

;; ---------------------------------------------------------------------------
;; MT-10 — coerce-entity-types recovers a JSON-STRING `:entity-types` (the
;; diagnostic-PROVEN empty-vocab root cause). The Model's `:entity-types`
;; intermittently crosses the delegate as a JSON string with STRING keys
;; (`"type":`) that edn/read-string can't parse → today coerces to [] → empty
;; vocabulary → hard stop. Parsing the JSON (key-fn keyword) recovers it.
;; ---------------------------------------------------------------------------

(deftest coerce-entity-types-recovers-json-string-with-string-keys
  (testing "a JSON-string :entity-types (string keys — the crossing shape) is
            parsed to KEYWORD-keyed maps (\"type\"→:type, not string-keyed)"
    (let [json-str "[{\"type\": \"Occupation\", \"uri-keying-fields\": [\"O*NET-SOC Code\"]}]"]
      (is (= [{:type "Occupation" :uri-keying-fields ["O*NET-SOC Code"]}]
             (vb/coerce-entity-types json-str))
          "JSON object keys become KEYWORDS, values preserved")))
  (testing "QUALITY gate (#2/#9): the parsed result is USABLE by canonical-types —
            a keyword :type reads through, empty-vocabulary? is FALSE (not merely
            non-[]; a string-keyed-map parse would be a false green here)"
    (let [model-spec {:entity-types
                      "[{\"type\": \"Occupation\", \"uri-keying-fields\": [\"O*NET-SOC Code\"]}]"}]
      (is (= ["Occupation"] (mapv :type (vb/canonical-types model-spec)))
          "canonical-types reads the keyword :type through — a usable vocabulary")
      (is (false? (vb/empty-vocabulary? model-spec))
          "empty-vocabulary? is FALSE — the hard stop no longer fires on this shape"))))

;; MT-10 REVISION — the LIVE-PROVEN failing shape is a JSON/EDN HYBRID: JSON
;; object syntax (string keys `"type":`) carrying a BARE EDN keyword VALUE
;; (`:canonical-row-filter`, unquoted). edn/read-string rejects the `"key":`
;; colon; json/read-str rejects the bare `:keyword` value → today → [] → the
;; empty-vocab hard stop kills the whole build. The hybrid recovery drops the
;; JSON field-separator colon after each quoted key so it becomes valid EDN.
(deftest coerce-entity-types-recovers-json-edn-hybrid-with-bare-keyword-value
  (testing "the LIVE-captured hybrid (JSON string keys + a BARE EDN keyword
            value) is recovered to a keyword-keyed map, keyword value intact"
    (let [hybrid "[{\"type\": \"Occupation\", \"uri-keying-fields\": [\"O*NET-SOC Code\"], \"grain-strategy\": :canonical-row-filter}]"]
      (is (= [{:type "Occupation"
               :uri-keying-fields ["O*NET-SOC Code"]
               :grain-strategy :canonical-row-filter}]
             (vb/coerce-entity-types hybrid))
          "string keys → keywords; the bare :canonical-row-filter keyword value survives")))
  (testing "QUALITY gate (#2/#9): the hybrid recovery is USABLE by canonical-types
            — a keyword :type reads through, empty-vocabulary? is FALSE (this is
            the #1 reliability blocker: hybrid → [] → hard stop → dead build)"
    (let [model-spec {:entity-types
                      "[{\"type\": \"Occupation\", \"uri-keying-fields\": [\"O*NET-SOC Code\"], \"grain-strategy\": :canonical-row-filter}]"}]
      (is (= ["Occupation"] (mapv :type (vb/canonical-types model-spec)))
          "canonical-types reads the keyword :type through — a usable vocabulary")
      (is (false? (vb/empty-vocabulary? model-spec))
          "empty-vocabulary? is FALSE — the hard stop no longer fires on the hybrid"))))

(deftest coerce-entity-types-hybrid-colon-in-value-survives
  (testing "the colon-drop must NOT corrupt a colon INSIDE a quoted VALUE — a
            value string is followed by ,/}/] (never :), and an internal colon
            lives inside the matched quotes, so it is left verbatim"
    (let [hybrid "[{\"type\": \"Occupation\", \"description\": \"role: important\", \"grain-strategy\": :canonical-row-filter}]"]
      (is (= [{:type "Occupation"
               :description "role: important"
               :grain-strategy :canonical-row-filter}]
             (vb/coerce-entity-types hybrid))
          "the value \"role: important\" keeps its embedded colon intact"))))

(deftest coerce-entity-types-still-recovers-edn-string
  (testing "backward-compat (#8/#10): an EDN-string :entity-types (keyword keys,
            the pre-MT-10 recovery path) still parses to keyword-keyed maps"
    (is (= [{:type "Occupation" :uri-keying-fields ["id"]}]
           (vb/coerce-entity-types "[{:type \"Occupation\" :uri-keying-fields [\"id\"]}]"))
        "EDN is tried FIRST — its keyword keys pass through unchanged")))

(deftest coerce-entity-types-already-parsed-vector-passthrough
  (testing "the common success path: an already-parsed keyword-keyed vector passes
            through unchanged (only map? entries kept)"
    (let [ets [{:type "Occupation" :uri-keying-fields ["code"]}
               {:type "Scale" :aliases ["rating-scale"]}]]
      (is (= ets (vb/coerce-entity-types ets)) "byte-identical passthrough"))
    (is (= [{:type "Thing"}]
           (vb/coerce-entity-types [{:type "Thing"} "junk" 42]))
        "non-map entries in a parsed vector are dropped (as today)")))

(deftest coerce-entity-types-unparseable-and-scalar-are-empty
  (testing "a genuinely-unparseable string honestly → [] (the loud hard stop
            stands — #5); neither EDN nor JSON can read it"
    (is (= [] (vb/coerce-entity-types "{not-parseable-edn")))
    (is (= [] (vb/coerce-entity-types "not json or edn at all"))))
  (testing "a JSON scalar / non-sequential parse → [] (not a vocabulary)"
    (is (= [] (vb/coerce-entity-types "42")) "a bare JSON/EDN number is not a vocabulary")
    (is (= [] (vb/coerce-entity-types "\"just a string\"")) "a JSON string scalar → []")
    (is (= [] (vb/coerce-entity-types "{\"type\": \"Occupation\"}"))
        "a JSON OBJECT (non-sequential) is not a vocabulary vector → []"))
  (testing "degenerate non-string inputs (pure + total)"
    (is (= [] (vb/coerce-entity-types nil)))
    (is (= [] (vb/coerce-entity-types 42)))))

;; ===========================================================================
;; CONNECT-1 — the SHARED leading-colon key normalizer. The C1 `:delegate`-
;; crossing fragility: a keyword MAP KEY `:name` JSON-round-trips to the string
;; `":name"` which `:key-fn keyword` reads back as `(keyword ":name")` —
;; namespace nil, NAME the literal `":name"` (it PRINTS `::name`). So `(:name
;; entry)` reads nil and the read silently drops. `keywordize-entry-keys` used to
;; pass an already-keyword key through UNTOUCHED, so it did NOT repair this
;; shape. It now strips leading colon(s) from the key NAME (dropping any
;; namespace — coverage/entity-type keys are non-namespaced) and re-keywordizes,
;; the ONE normalizer central_evolver's coverage seam also reuses. Domain-
;; agnostic (#7/#12): a general leading-colon strip, no sheet/column names.
;; ===========================================================================

(defn- mangle-keys
  "Reproduce the C1 crossing shape: keywordize every key's NAME with a literal
   leading colon, so `:name` → `(keyword \":name\")` (prints `::name`)."
  [m]
  (into {} (map (fn [[k v]] [(keyword (str ":" (name k))) v])) m))

(deftest keywordize-entry-keys-strips-leading-colon-crossing-shape
  (testing "CONNECT-1 (the C1 `(keyword \":name\")` shape): the leading colon is
            stripped from the key name so downstream reads `:name` (not the
            nil-reading `::name`); string keys keywordize as before; a clean
            keyword key is unchanged"
    (is (= {:name "x" :serves-cqs [1] :relevance "high" :type "T"}
           (#'vb/keywordize-entry-keys
            {(keyword ":name") "x" (keyword ":serves-cqs") [1] :relevance "high" "type" "T"}))
        "the `(keyword \":name\")`/`(keyword \":serves-cqs\")` keys normalize to
         plain :name/:serves-cqs; the clean :relevance and string \"type\" stay/keywordize"))
  (testing "adversarial (#9): a CLEAN keyword key is byte-identical; a string key
            keywordizes as today; a namespaced crossing key normalizes to its
            plain name (the shape MT-12's coverage seam already relies on)"
    (is (= {:name "x"} (#'vb/keywordize-entry-keys {:name "x"}))
        "a clean :name key is unchanged (no regression on the healthy path)")
    (is (= {:type "T"} (#'vb/keywordize-entry-keys {"type" "T"}))
        "a string \"type\" key keywordizes to :type exactly as before")
    (is (= {:name "x"} (#'vb/keywordize-entry-keys {::name "x"}))
        "a namespaced ::name key normalizes to plain :name (namespace dropped)")
    (is (= 42 (#'vb/keywordize-entry-keys 42))
        "a non-map passes through untouched (pure + total)")))

(deftest coerce-entity-types-repairs-crossing-shape-value-keys
  (testing "CONNECT-1 value side: an entity-types vector whose entry keys crossed
            as `(keyword \":type\")`/`(keyword \":uri-keying-fields\")` is repaired
            so canonical-types reads :type — the same family as the model-spec
            :unparseable-proposal (not just the coverage map)"
    (let [mangled [(mangle-keys {:type "Occupation" :uri-keying-fields ["code"]})]]
      (is (= ["Occupation"] (mapv :type (vb/coerce-entity-types mangled)))
          "the crossing-shape :type key is repaired → readable canonical type")
      (is (= [["code"]] (mapv :uri-keying-fields (vb/coerce-entity-types mangled)))
          "the crossing-shape :uri-keying-fields key is repaired too")
      (is (= ["Occupation"] (mapv :type (vb/canonical-types {:entity-types mangled})))
          "canonical-types reads the repaired vocabulary through (not dropped as no-:type)")
      (is (false? (vb/empty-vocabulary? {:entity-types mangled}))
          "the vocabulary is usable — no false empty-vocab hard stop on the crossing shape"))))

(deftest resolve-entity-type-exact-match-returns-canonical-spelling
  (testing "an exact canonical :type resolves to itself (the common case)"
    (is (= "Occupation" (vb/resolve-entity-type vocab "Occupation")))
    (is (= "Job Element" (vb/resolve-entity-type vocab "Job Element")))))

(deftest resolve-entity-type-case-and-separator-variants-snap
  (testing "case/separator variants (the SAME normalization GC-1's identity uses)
            SNAP to the canonical spelling — job-element ≡ Job Element"
    (is (= "Job Element" (vb/resolve-entity-type vocab "job-element")))
    (is (= "Job Element" (vb/resolve-entity-type vocab "job_element")))
    (is (= "Job Element" (vb/resolve-entity-type vocab "JOB ELEMENT")))
    (is (= "Occupation" (vb/resolve-entity-type vocab "occupation")))
    (is (= "Occupation" (vb/resolve-entity-type vocab :occupation))
        "a keyword-form emitted type still resolves (same key-name normalization)")))

(deftest resolve-entity-type-alias-match-when-aliases-present
  (testing "an alias resolves to the entry's CANONICAL :type spelling (not the alias)"
    (is (= "Scale" (vb/resolve-entity-type vocab "Measurement Scale")))
    (is (= "Scale" (vb/resolve-entity-type vocab "rating_scale"))
        "alias matching is the same normalized-EXACT matching"))
  (testing "a C1-mangled NON-sequential :aliases is ignored (never iterated as
            characters) — matching falls back to :type alone for that entry"
    (let [v (vb/canonical-types {:entity-types [{:type "Scale" :aliases "x"}]})]
      (is (= "Scale" (vb/resolve-entity-type v "Scale")))
      (is (nil? (vb/resolve-entity-type v "x"))
          "the mangled alias string does not match (and does not char-iterate)"))))

(deftest resolve-entity-type-no-fuzzy-no-substring
  (testing "NO fuzzy/substring matching — a container-prefixed variant must NOT
            resolve (it would silently over-merge; freelancing must surface)"
    (is (nil? (vb/resolve-entity-type vocab "job-zones/occupation"))
        "\"job-zones/occupation\" does NOT resolve to \"Occupation\"")
    (is (nil? (vb/resolve-entity-type vocab "Occupation Data"))
        "a suffixed variant does not resolve either")
    (is (nil? (vb/resolve-entity-type vocab "Occ"))
        "a prefix/abbreviation does not resolve")))

(deftest resolve-entity-type-unknown-and-degenerate-inputs-are-nil
  (testing "unknown / nil / blank emitted types resolve to nil (pure + total)"
    (is (nil? (vb/resolve-entity-type vocab "Workplace")))
    (is (nil? (vb/resolve-entity-type vocab nil)))
    (is (nil? (vb/resolve-entity-type vocab "")))
    (is (nil? (vb/resolve-entity-type [] "Occupation"))
        "an empty vocabulary resolves nothing (the orchestrator hard-stops upstream)")))

;; ---------------------------------------------------------------------------
;; Tracer 2 — `bind-draft-types`: matching-variant drafts SNAPPED to the
;; canonical spelling; non-matching drafts EXCLUDED + counted per as-emitted
;; type (vocabulary freelancing surfaced, never silently landed); all-match →
;; passthrough; empty drafts → honest zero.
;; ---------------------------------------------------------------------------

(deftest bind-draft-types-snaps-variants-and-excludes-freelancing
  (testing "matching-variant drafts land with :entity-type SNAPPED to the canonical
            spelling; non-matching (freelanced) drafts are EXCLUDED + counted"
    (let [drafts [{:uri "a" :label "a" :entity-type "Occupation"}       ; exact
                  {:uri "b" :label "b" :entity-type "job-element"}      ; variant
                  {:uri "c" :label "c" :entity-type "rating_scale"}     ; alias variant
                  {:uri "d" :label "d" :entity-type "job-zones/occupation"} ; freelanced
                  {:uri "e" :label "e" :entity-type "job-zones/occupation"} ; freelanced (again)
                  {:uri "f" :label "f" :entity-type "Workplace"}        ; freelanced
                  {:uri "g" :label "g"}]                                ; NO declared type
          {:keys [drafts excluded]} (vb/bind-draft-types vocab drafts)]
      (is (= [["a" "Occupation"] ["b" "Job Element"] ["c" "Scale"]]
             (mapv (juxt :uri :entity-type) drafts))
          "matching drafts proceed with the CANONICAL spelling (variant/alias snapped)")
      (is (= {"job-zones/occupation" 2 "Workplace" 1 nil 1}
             (into {} (map (juxt :entity-type :count)) excluded))
          "excluded drafts are COUNTED per as-emitted type — including the
           no-declared-type drafts (every author must emit a declared type)")))
  (testing "non-entity-type fields of a snapped draft are untouched"
    (let [{:keys [drafts]} (vb/bind-draft-types
                            vocab [{:uri "x" :label "X" :entity-type "occupation"
                                    :attributes {"code" "11"} :scope :custom}])]
      (is (= [{:uri "x" :label "X" :entity-type "Occupation"
               :attributes {"code" "11"} :scope :custom}]
             drafts)))))

(deftest bind-draft-types-all-match-is-passthrough
  (testing "drafts already carrying canonical spellings pass through BYTE-IDENTICAL
            (behavior-preserving — the common case)"
    (let [drafts [{:uri "a" :label "a" :entity-type "Occupation" :attributes {"code" "1"}}
                  {:uri "b" :label "b" :entity-type "Job Element"}]
          out (vb/bind-draft-types vocab drafts)]
      (is (= drafts (:drafts out)) "the drafts are unchanged")
      (is (= [] (:excluded out)) "nothing excluded — honest empty"))))

(deftest bind-draft-types-empty-drafts-is-honest-zero
  (testing "no drafts in → no drafts out, nothing excluded (honest zero)"
    (is (= {:drafts [] :excluded []} (vb/bind-draft-types vocab [])))
    (is (= {:drafts [] :excluded []} (vb/bind-draft-types vocab nil)))))

(deftest bind-draft-types-empty-vocabulary-is-passthrough-not-mass-exclusion
  (testing "an EMPTY vocabulary passes drafts through unchanged — enforcement
            against no vocabulary is the ORCHESTRATOR's loud hard stop (piece 4);
            silently excluding 100% here would manufacture a fake 0-draft signal
            that mis-fires the EB9 gate (corrupted measurement, not enforcement)"
    (let [drafts [{:uri "a" :label "a" :entity-type "Anything"}]]
      (is (= {:drafts drafts :excluded []} (vb/bind-draft-types [] drafts)))
      (is (= {:drafts drafts :excluded []} (vb/bind-draft-types nil drafts))))))

;; ---------------------------------------------------------------------------
;; The AUTHOR contract (static prompt, runtime enumeration): the binding block
;; is STATIC text appended to BOTH author prompts (the resilient primary +
;; robust AND the flat path) exactly like `aggregation-author-guidance` — the
;; model-spec (the vocabulary) arrives at RUNTIME as the node's `:model-spec`
;; read. Domain-agnostic (#12).
;; ---------------------------------------------------------------------------

(deftest vocabulary-binding-guidance-is-binding-and-domain-agnostic
  (testing "the guidance requires the entity-type — in the aggregation-spec AND in
            every minted draft — to be a model-spec :type value copied VERBATIM
            (never invented/renamed/prefixed/re-cased), reasoning FIRST, and bakes
            in NO domain term (#12)"
    (let [g (vb/vocabulary-binding-guidance)
          lg (clojure.string/lower-case g)]
      (is (clojure.string/includes? g "entity-type") "names the bound field")
      (is (clojure.string/includes? g "model-spec") "points at the RUNTIME vocabulary input")
      (is (clojure.string/includes? lg "verbatim") "requires the canonical spelling verbatim")
      (is (clojure.string/includes? g "aggregation-spec")
          "binds the aggregating path's spec type too")
      (is (clojure.string/includes? lg "reasoning") "reasoning FIRST (#13)")
      (doseq [banned ["invent" "prefix"]]
        (is (clojure.string/includes? lg banned)
            (str "spells out the banned freelancing move: " banned)))
      (doseq [leak ["o*net" "onet" "occupation" "cip" "soc" "job zone" "scale id"]]
        (is (not (clojure.string/includes? lg leak))
            (str "the binding guidance must not bake in the vertical term: " leak))))))

(deftest binding-guidance-is-appended-to-both-author-paths
  (testing "BOTH the resilient (primary + robust) and the flat author :llm nodes
            carry the binding block — appended like aggregation-author-guidance"
    (let [author-instructions
          (fn [unit-def]
            (let [nodes (atom [])
                  walk (fn walk [n]
                         (when (map? n)
                           (when (:name n) (swap! nodes conj n))
                           (doseq [v (vals n)]
                             (cond (map? v) (walk v)
                                   (sequential? v) (doseq [x v] (walk x))))))]
              (walk (:root-node unit-def))
              (->> @nodes
                   (filter #(re-find #"author$|^author$" (str (:name %))))
                   (mapv (juxt :name :instruction)))))
          marker "CANONICAL ENTITY-TYPE VOCABULARY"
          resilient (author-instructions (extract/extract-per-container-def {}))
          flat (author-instructions (extract/extract-per-container-def {:resilient? false}))]
      (is (= 2 (count resilient)) "the resilient path has primary + robust authors")
      (doseq [[nm instruction] resilient]
        (is (clojure.string/includes? (str instruction) marker)
            (str nm " carries the vocabulary-binding block")))
      (is (= 1 (count flat)) "the flat path has one author")
      (doseq [[nm instruction] flat]
        (is (clojure.string/includes? (str instruction) marker)
            (str nm " carries the vocabulary-binding block"))))))

;; ===========================================================================
;; Tracer 3 — the APPLY seam (public `apply-transform-for-container-code`) over
;; a REAL csv stream (the MT-6 fixture pattern — no mocked source). The binding
;; is a DETERMINISTIC step inside the existing seam (#8, re-orchestrate):
;;   - an aggregation-spec with a VARIANT type → drafts land under the
;;     CANONICAL spelling (snapped BEFORE the aggregating fold);
;;   - a freelanced-type per-row transform → its drafts EXCLUDED +
;;     `:freelanced-drafts` surfaced in the extraction report + the flat
;;     `:concept-count` reflects the exclusion (so the EB9 gate can fire);
;;   - a canonical-type author → behavior-preserving (byte-identical drafts).
;; ===========================================================================

(defn- write-tall-csv!
  "A temp repeating-key csv: entity,element,value. Two entities, several element
   rows each (the tall shape the aggregating path rolls up). Returns the path."
  []
  (let [f (java.io.File/createTempFile "mt7a-tall" ".csv")]
    (.deleteOnExit f)
    (with-open [w (io/writer f)]
      (.write w "entity,element,value\n")
      (.write w "e1,A,5\n")
      (.write w "e1,B,4\n")
      (.write w "e1,C,3\n")
      (.write w "e2,X,7\n")
      (.write w "e2,Y,6\n"))
    (.getAbsolutePath f)))

(def ^:private tall-sample
  ;; a repeating-key sample so the MT-6 gate fires the aggregating path.
  [{"entity" "e1" "element" "A" "value" "5"}
   {"entity" "e1" "element" "B" "value" "4"}
   {"entity" "e2" "element" "X" "value" "7"}])

(def ^:private thing-vocab-model-spec
  ;; generic runtime-discovered vocabulary (#12 — no domain names in code).
  {:entity-types [{:type "Thing" :uri-keying-fields ["entity"]}]})

(defn- per-row-transform
  "A per-row transform-source minting one concept-draft per row under the given
   entity-type (string). csv rows are string-keyed."
  [entity-type]
  (str "(fn [row]
          {:concept-drafts
           [{:uri (str \"row:\" (get row \"entity\") \"-\" (get row \"element\"))
             :label (str (get row \"element\"))
             :entity-type \"" entity-type "\"
             :attributes {\"entity\" (get row \"entity\")}}]
           :relationship-drafts []})"))

(deftest apply-seam-aggregation-spec-variant-type-lands-canonical
  (testing "an aggregation-spec whose :entity-type is a case variant of a declared
            type → the spec is SNAPPED before the fold, so every landed draft
            carries the CANONICAL spelling"
    (let [path (write-tall-csv!)
          out (extract/apply-transform-for-container-code
               {:inputs {:source {:type :csv :path path}
                         :container {:name "c" :shape :long-form}
                         :model-spec thing-vocab-model-spec
                         :sample-rows tall-sample
                         :aggregation-spec {:key-col "entity" :element-col "element"
                                            :value-col "value" :n 10
                                            :attr-name :topElements
                                            ;; the VARIANT spelling — must snap
                                            :entity-type "thing"}}})
          drafts (:concept-drafts out)]
      (is (= 2 (count drafts)) "aggregated per-KEY drafts (the MT-6 path still fires)")
      (is (every? #(= "Thing" (:entity-type %)) drafts)
          "every landed draft carries the CANONICAL spelling, not the variant")
      (is (= {:count 0 :types []} (:freelanced-drafts (:extraction-report out)))
          "binding ran and excluded nothing — surfaced honestly"))))

(deftest apply-seam-freelanced-aggregation-spec-falls-to-per-row
  (testing "an aggregation-spec whose :entity-type does NOT resolve is treated as
            no-valid-spec — the per-row branch runs (a transform-source exists) and
            the rejected type is SURFACED, never a freelanced aggregation"
    (let [path (write-tall-csv!)
          out (extract/apply-transform-for-container-code
               {:inputs {:source {:type :csv :path path}
                         :container {:name "c" :shape :long-form}
                         :model-spec thing-vocab-model-spec
                         :sample-rows tall-sample
                         :transform-source (per-row-transform "Thing")
                         :aggregation-spec {:key-col "entity" :element-col "element"
                                            :value-col "value" :n 10
                                            :attr-name :topElements
                                            ;; freelanced — a container-prefixed scheme
                                            :entity-type "sheet-c/thing"}}})
          drafts (:concept-drafts out)]
      (is (= 5 (count drafts))
          "the PER-ROW branch ran (5 rows) — the freelanced-type aggregation did NOT")
      (is (every? #(= "Thing" (:entity-type %)) drafts)
          "the per-row drafts (canonical type) proceed, bound as usual")
      (is (= "sheet-c/thing"
             (get-in out [:extraction-report :freelanced-drafts :rejected-aggregation-type]))
          "the rejected aggregation-spec type is surfaced in the report"))))

(deftest apply-seam-freelanced-per-row-drafts-excluded-and-surfaced
  (testing "a per-row transform minting a freelanced entity-type → its drafts are
            EXCLUDED, :freelanced-drafts surfaces them, and the flat :concept-count
            reflects the exclusion (0 → the EB9 0-draft gate can fire the re-ask)"
    (let [path (write-tall-csv!)
          out (extract/apply-transform-for-container-code
               {:inputs {:source {:type :csv :path path}
                         :container {:name "c" :shape :entity}
                         :model-spec thing-vocab-model-spec
                         :transform-source (per-row-transform "sheet-c/thing")}})]
      (is (= [] (:concept-drafts out))
          "no freelanced draft lands (they would only be unfixable fragments)")
      (is (= 0 (:concept-count out))
          "the FLAT concept-count (the EB9 resilience gate key) reflects the exclusion")
      (is (= {:count 5 :types ["sheet-c/thing"]}
             (select-keys (get-in out [:extraction-report :freelanced-drafts])
                          [:count :types]))
          "the exclusion is SURFACED per as-emitted type — never silently landed")
      (is (= 0 (get-in out [:extraction-report :concept-count]))
          "the report's concept-count is the post-binding truth"))))

(deftest apply-seam-canonical-per-row-author-is-behavior-preserving
  (testing "a per-row transform already emitting the canonical type → byte-identical
            drafts (the common case — nothing changes but the honest 0-exclusion)"
    (let [path (write-tall-csv!)
          run (fn [model-spec]
                (extract/apply-transform-for-container-code
                 {:inputs {:source {:type :csv :path path}
                           :container {:name "c" :shape :entity}
                           :model-spec model-spec
                           :transform-source (per-row-transform "Thing")}}))
          bound (run thing-vocab-model-spec)
          unbound (run {:entity-types []})]
      (is (= 5 (count (:concept-drafts bound))) "all 5 per-row drafts land")
      (is (= (:concept-drafts unbound) (:concept-drafts bound))
          "byte-identical drafts vs the pre-binding (empty-vocabulary) behavior")
      (is (= {:count 0 :types []}
             (select-keys (get-in bound [:extraction-report :freelanced-drafts])
                          [:count :types]))
          "binding ran with zero exclusions — surfaced honestly")
      (is (nil? (get-in unbound [:extraction-report :freelanced-drafts]))
          "with NO vocabulary the seam does not claim enforcement ran (the empty-
           vocabulary state is the orchestrator's loud hard stop, not this seam's)"))))

;; ===========================================================================
;; Tracer 4 — the EMPTY-VOCABULARY HARD STOP (public orchestrator seam). Today
;; an empty/unparseable :entity-types silently proceeds against [] (guaranteed
;; 100% vocabulary freelancing). MT-7a converts that into a LOUD stop at
;; `orchestrate-extract-containers`, right after normalize-model-spec — the
;; tree fails, the pipeline surfaces :failed-at-model-extract, and ZERO
;; per-container child ticks are driven. (The Model subbehavior's own
;; empty-entity-types re-ask gate is the recovery path UPSTREAM — untouched.)
;; ===========================================================================

(deftest orchestrator-hard-stops-on-empty-vocabulary
  (testing "an EMPTY :entity-types → loud ex-info, ZERO child ticks driven —
            extraction never proceeds container-by-container against no vocabulary"
    (let [driven (atom 0)]
      (with-redefs [dsl/value-log-resolve-values stub-resolve-writes
                    extract/list-source-containers (fn [_] [{:name "c1"} {:name "c2"}])
                    extract/extract-per-container-sheet-id-for (fn [] (random-uuid))
                    dsl/execute (fn [& _] (swap! driven inc) {:status :success})
                    dsl/get-tick-blackboard (fn [_ _] {})]
        (doseq [empty-spec [{} {:entity-types []} nil]]
          (let [thrown (try (extract/orchestrate-extract-containers
                             {:inputs {:source {:type :sql :path "/tmp/x.db"}
                                       :model-spec empty-spec}
                              :tick-id (random-uuid) :event-store :stub})
                            nil
                            (catch clojure.lang.ExceptionInfo e e))]
            (is (some? thrown)
                (str "an empty vocabulary (" (pr-str empty-spec) ") FAILS LOUDLY"))
            (is (= :empty-entity-type-vocabulary (:reason (ex-data thrown)))
                "the ex-data names the honest reason")))
        (is (= 0 @driven)
            "ZERO per-container child ticks were driven before the stop"))))
  (testing "an UNPARSEABLE string :entity-types (the C1 fragility that today
            coerces to [] and silently proceeds) also hard-stops"
    (let [driven (atom 0)]
      (with-redefs [dsl/value-log-resolve-values stub-resolve-writes
                    extract/list-source-containers (fn [_] [{:name "c1"}])
                    extract/extract-per-container-sheet-id-for (fn [] (random-uuid))
                    dsl/execute (fn [& _] (swap! driven inc) {:status :success})
                    dsl/get-tick-blackboard (fn [_ _] {})]
      (is (thrown-with-msg?
           clojure.lang.ExceptionInfo #"vocabulary"
           (extract/orchestrate-extract-containers
            {:inputs {:source {:type :excel :path "/tmp/x"}
                      :model-spec {:entity-types "{not-parseable-edn"}}
             :tick-id (random-uuid) :event-store :stub}))
          "an unparseable vocabulary is a LOUD stop, not a silent [] degrade")
      (is (= 0 @driven) "no child tick ran")))))

(deftest orchestrator-proceeds-unchanged-with-a-non-empty-vocabulary
  (testing "a non-empty discovered vocabulary → the orchestrator behaves exactly
            as before (drives the containers, accumulates, reports honestly)"
    (let [tick->c (atom {})]
      (with-redefs [dsl/value-log-resolve-values stub-resolve-writes
                    extract/list-source-containers (fn [_] [{:name "c1"}])
                    extract/extract-per-container-sheet-id-for (fn [] (random-uuid))
                    dsl/execute (fn [_ _ _ & {:keys [tick-id]}]
                                  (swap! tick->c assoc tick-id "c1")
                                  {:status :success})
                    dsl/get-tick-blackboard
                    (fn [_ _] {:concept-drafts {:value [{:uri "u1" :label "a"}]}
                               :relationship-drafts {:value []}
                               :extraction-report {:value {:rows-streamed 3 :rows-errored 0}}})]
        (let [out (extract/orchestrate-extract-containers
                   {:inputs {:source {:type :sql :path "/tmp/x.db"}
                             :model-spec {:entity-types [{:type "Thing"
                                                          :uri-keying-fields ["id"]}]}}
                    :tick-id (random-uuid) :event-store :stub})]
          (is (= 1 (count (:concept-drafts out))) "the container's drafts accumulate")
          (is (= 1 (get-in out [:extraction-report :containers-processed]))
              "the container was processed — no behavior change for the healthy path"))))))
