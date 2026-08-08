(ns ai.obney.orc.ontology.core.vocabulary-binding
  "MT-7a — vocabulary binding + enforcement (the PURE core).

   ADR-0001: the model-spec's discovered `:entity-types` is the CANONICAL
   ENTITY-TYPE VOCABULARY for every container of a source. Per-container
   extraction authors were freelancing entity-type names (`Occupation` vs
   `job-zones/occupation`; case variants `job-element` vs `Job Element`) — so
   the same real-world entity minted distinct canonical URIs and never merged
   (ENTITY-TYPE FRAGMENTATION: one entity split across thousands of nodes).

   The enforcement is DETERMINISTIC normalized-EXACT matching against the
   vocabulary's `:type` + `:aliases`, using the SAME case/separator
   normalization GC-1 identity uses (`normalize-name`, the shared helper the
   extract subbehavior's `normalize-key-name` delegates to — one normalization,
   never two). A match SNAPS the emitted type to the canonical spelling; a
   non-match is EXCLUDED + surfaced (VOCABULARY FREELANCING — never silently
   landed, never fuzzy-snapped). NO substring/fuzzy matching anywhere:
   `job-zones/occupation` must NOT resolve to `Occupation` (over-merge risk —
   banned, see the ADR's rejected options).

   Empty/unparseable vocabulary = the extract orchestrator HARD-STOPS loudly
   (`empty-vocabulary?`) — extraction against no vocabulary is guaranteed 100%
   freelancing, never a silent proceed.

   Pure + total — NO Grain, NO LLM, unit-testable in isolation. Domain/format-
   agnostic (#12): the vocabulary is the runtime model-spec's own discovery;
   this ns names no domain type or column."
  (:require [clojure.edn :as edn]
            [clojure.data.json :as json]
            [clojure.string :as str]))

;; ---------------------------------------------------------------------------
;; The ONE normalization (shared with GC-1 identity — no fork)
;; ---------------------------------------------------------------------------

(defn normalize-name
  "Normalize a name (an entity-type, a column/attribute key) for case/separator-
   tolerant EXACT matching: lower-case the string form (a keyword's `name`, or
   the string itself) and strip every non-alphanumeric character. So `:MyKey`,
   `\"my_key\"`, `\"MY-KEY\"` all collapse to `\"mykey\"`; `job-element` ≡
   `Job Element`. This IS the GC-1 `normalize-key-name` normalization, housed
   here as the shared public helper (the extract subbehavior delegates to it) so
   vocabulary matching and canonical-URI identity can never drift apart.
   Deliberately NOT a similarity measure — two names either collapse to the
   same normalized string or they do not (normalized-EXACT, no fuzz). Returns
   nil for nil. Pure + total."
  [k]
  (when (some? k)
    (-> (if (keyword? k) (name k) (str k))
        (str/lower-case)
        (str/replace #"[^a-z0-9]" ""))))

;; ---------------------------------------------------------------------------
;; SL-B3 — STRUCTURAL type/URI well-formedness (the shared, domain-agnostic
;; predicate). A concept's entity-type becomes its canonical URI TYPE-PREFIX
;; (`mint-canonical-uri`), and a degenerate type (a single-letter code column
;; used verbatim; a bare column-header / split-token fragment) forms its OWN
;; permanent keying scheme (`dedup-cascade/uri-type-prefix`) and entrenches as
;; irreversible fragmentation. This predicate is the ONE structural gate every
;; type-admitting path shares: the vocabulary builder (`canonical-types`), the
;; proposal admitter (`admit-proposal`), and the universal landing gate
;; (`rlm-discovery/partition-concept-drafts`). Purely structural / relational —
;; NO banned words, NO source names, NO tuned per-corpus constant.
;; ---------------------------------------------------------------------------

(def min-normalized-type-length
  "The minimum char count of a well-formed entity-type's NORMALIZED form. A
   single normalized char (`H`, `C`, `F` — a one-character code column a mis-
   authored transform used verbatim as the type) is rejected: it would become a
   permanent single-char URI keying-scheme prefix that never merges with the
   real entity it was split from and mutually blocks under the identity KEEP-
   guard. A GENERAL structural floor — the shortest a normalized name can be and
   still be a plausible entity-type name, not a per-source/per-domain constant."
  2)

(defn well-formed-type?
  "STRUCTURAL well-formedness of an entity-type NAME (or a URI type-prefix), on
   its `normalize-name` form. Domain-agnostic — NO banned words, NO source
   names, NO tuned per-corpus constant. Two relational checks:

     1. MIN LENGTH — the normalized type is at least `min-normalized-type-length`
        chars (rejects single-letter code-column types).

     2. NOT A BARE COLUMN HEADER — when `headers` (a collection of the origin
        container's real column names) is supplied non-empty, the normalized type
        does not EQUAL the normalized form of any header (rejects a column name
        used verbatim as a type — the split-token / column-fragment shape).

   Check 2 is deliberately EQUALITY, not a substring/affix test: a legitimate
   entity type is COMMONLY a stem of a header (an `Occupation` type alongside an
   `Occupation Title` column), so a substring/prefix/affix test would false-
   positive real types (the cycle-6 regression). Equality isolates the exact
   bare-header-as-type signature with no false positives. `headers` absent/empty
   → check 1 only. A nil / blank / non-normalizable type → NOT well-formed. Pure
   + total."
  ([type] (well-formed-type? type nil))
  ([type headers]
   (let [n (normalize-name type)]
     (boolean
      (and (some? n)
           (>= (count n) min-normalized-type-length)
           (let [hs (into #{} (keep normalize-name) headers)]
             (not (contains? hs n))))))))

;; ---------------------------------------------------------------------------
;; The vocabulary (from the model-spec)
;; ---------------------------------------------------------------------------

(defn normalize-entry-key
  "The ONE shared, robust normalizer for a MAP KEY that crossed a `:delegate`
   boundary (or arrived from a JSON parse) into a clean, plain keyword. The C1
   fragility: a keyword key `:name` JSON-round-trips to the string `\":name\"`
   which `:key-fn keyword` reads back as `(keyword \":name\")` — namespace nil,
   NAME the literal `\":name\"` (it PRINTS `::name`) — so `(:name entry)` reads
   nil and the ranking / vocabulary read silently drops. Strip leading colon(s)
   from the key's NAME (a keyword's `name`, DROPPING any namespace —
   coverage/entity-type keys are non-namespaced; or a string key's own text) and
   re-keywordize:
     (keyword \":name\") → :name   ; the C1 mangled shape — the fix
     ::ns/name           → :name   ; a namespaced crossing key → plain name
     :name               → :name   ; a clean keyword — value UNCHANGED
     \"name\"            → :name   ; a string key (JSON parse) — as today
     \":name\"           → :name   ; a string with a stray leading colon
   A non-keyword, non-string key keywordizes via `str` (today's behavior). Pure
   + total, never throws. Domain-agnostic (#12): a general leading-colon strip,
   no sheet/column names. Reused at BOTH crossing seams (the coverage map in
   central-evolver's delegate-select-containers! + this ns's entry keywordize)."
  [k]
  (cond
    (keyword? k) (keyword (str/replace (name k) #"^:+" ""))
    (string? k)  (keyword (str/replace k #"^:+" ""))
    :else        (keyword (str k))))

(defn- keywordize-entry-keys
  "Defensively normalize a kept entry MAP's TOP-LEVEL keys (via the shared
   `normalize-entry-key`), so downstream (`canonical-types`, GC-1) always reads
   `:type` / `:uri-keying-fields` as PLAIN keywords regardless of the parse path
   — a residual string key `\"type\"` → `:type`, AND a C1-crossing
   `(keyword \":type\")` (prints `::type`) → `:type` (CONNECT-1: previously this
   already-keyword key was passed through untouched, so the crossing shape read
   nil). Non-maps pass through untouched (they are filtered out anyway). A clean
   keyword key is unchanged. Pure + total."
  [m]
  (if (map? m)
    (reduce-kv (fn [acc k v]
                 (assoc acc (normalize-entry-key k) v))
               {} m)
    m))

(defn coerce-entity-types
  "Coerce whatever the `:llm` Model node emitted for `:entity-types` into a
   clean vector of entity-type MAPS — the GC-10 Fix A coercion, housed here as
   the shared helper (`normalize-model-spec` in the extract subbehavior
   delegates to it — one coercion, never two). The C1 parse fragility means the
   SAME write may arrive as parsed Clojure data OR an un-parsed STRING, and the
   string may be EITHER EDN (keyword keys) OR JSON (string keys — the MT-10
   diagnostic-PROVEN crossing shape, e.g. `\"[{\\\"type\\\": \\\"Occupation\\\"}]\"`
   — which `edn/read-string` CANNOT parse because of JSON's `\"key\":` colon).
   A string is recovered by trying, in order: (1) EDN (`edn/read-string`);
   (2) clean JSON (`json/read-str` with `:key-fn keyword`, so object keys become
   keywords); (3) the JSON/EDN HYBRID (the MT-10 REVISION live-PROVEN shape —
   JSON object syntax with string keys `\"type\":` carrying a BARE EDN keyword
   VALUE `:canonical-row-filter`, which NEITHER parser accepts: EDN chokes on
   the `\"key\":` colon, JSON chokes on the unquoted `:keyword`); (4) `[]`
   (honest — genuinely-unparseable → the loud hard stop stands, #4/#5). The
   hybrid step deterministically drops the JSON field-separator colon after each
   quoted KEY (`\"k\":` → `\"k\" `), turning the hybrid into valid EDN (EDN
   allows string keys + keyword values), then reads it as EDN. All parses are
   GUARDED (never throw). Only well-formed MAP entries are kept, and each kept
   entry's top-level keys are keywordized so downstream reads
   `:type`/`:uri-keying-fields` as keywords on EVERY path. Pure + total — never
   throws."
  [ets]
  (letfn [(seq->vec [p] (cond (vector? p) p
                              (sequential? p) (vec p)
                              :else nil))
          (try-edn [s] (try (seq->vec (edn/read-string s)) (catch Throwable _ nil)))
          (try-json [s] (try (seq->vec (json/read-str s :key-fn keyword))
                             (catch Throwable _ nil)))
          ;; HYBRID recovery. Drop the field-separator colon after each quoted
          ;; JSON KEY so the string becomes valid EDN, then read as EDN. The
          ;; regex matches a WHOLE quoted string (escaped-quote-aware:
          ;; `"(?:[^"\\]|\\.)*"`) followed by optional whitespace and `:`; the
          ;; colon is the match's last char, dropped + replaced with a space.
          ;; It CANNOT corrupt a colon inside a quoted VALUE: a value string is
          ;; always followed by `,`/`}`/`]` (never `:`), and any colon WITHIN a
          ;; value lives BETWEEN the matched quotes, never after the closing one
          ;; — so only a genuine `"key":` separator is ever rewritten.
          (try-hybrid [s]
            (try (-> (str/replace s #"\"(?:[^\"\\]|\\.)*\"\s*:"
                                  (fn [m] (str (subs m 0 (dec (count m))) " ")))
                     (edn/read-string)
                     (seq->vec))
                 (catch Throwable _ nil)))]
    (let [ets (cond
                (vector? ets) ets
                (sequential? ets) (vec ets)
                (string? ets) (or (try-edn ets) (try-json ets) (try-hybrid ets) [])
                :else [])]
      (mapv keywordize-entry-keys (filter map? ets)))))

(defn canonical-types
  "The declared CANONICAL ENTITY-TYPE VOCABULARY from a model-spec:
   `[{:type … :uri-keying-fields … :aliases …} …]` in declaration order.
   Tolerates the string-form `:entity-types` (C1 — `coerce-entity-types`) and
   `:aliases` when present (the model-spec schema is `{:closed false}`; absent →
   matching is on `:type` only). An entry with no usable (non-blank) `:type` is
   dropped honestly — it cannot bind anything.

   SL-B3 — the filter is STRENGTHENED from a bare non-blank check to the shared
   `well-formed-type?` predicate: a single-letter (`H`) entry is dropped so a
   malformed type can NEVER ENTER the vocabulary (universality — the bind path
   resolves only against a clean vocabulary, so a draft can never resolve to a
   degenerate canonical type). Pure + total."
  [model-spec]
  (->> (coerce-entity-types (:entity-types model-spec))
       (filter (fn [{:keys [type]}]
                 (well-formed-type? type)))
       (vec)))

;; ---------------------------------------------------------------------------
;; W2a (ADR-0003) — the DECLARED observation-grain marker readers.
;;
;; The Model marks an entity-type `:kind "observation"` when its measures are
;; qualified by MORE THAN ONE subject dimension; its `:uri-keying-fields` ARE the
;; DELIBERATE, COARSE grain-tuple. These readers let W2b (the conformance gate)
;; and W2c (qualifier attributes / labels) tell an observation from a plain entity
;; TOLERANTLY across the C1 stringify boundary — the SAME keyword / string /
;; ":stringified" tolerance `container-aggregate/wide-stats-container?` uses (the
;; child-tick blackboard / C1 map-write fragility can stringify a keyword).
;; ---------------------------------------------------------------------------

(defn observation-type?
  "True iff an entity-type entry declares `:kind` observation. Tolerates the
   marker arriving as the keyword `:observation`, the plain string
   `\"observation\"`, or the C1-stringified `\":observation\"` (a keyword
   stringified across the `:delegate` / map-write boundary). ANY other value —
   `\"entity\"`, an absent `:kind`, an unrecognized string — reads as an ENTITY
   (behavior-preserving: every existing spec carries no `:kind` and stays an
   entity). Pure + total, never throws."
  [entity-type-entry]
  (let [k (:kind entity-type-entry)]
    (boolean (or (= :observation k)
                 (= "observation" (str k))
                 (= ":observation" (str k))))))

(defn observation-types
  "The SET of canonical `:type` NAMES in the model-spec marked `:kind`
   observation (via `observation-type?`), read through `canonical-types` so the
   C1 string-form `:entity-types` + entry-key keywordize are handled on every
   parse path. Empty when the spec declares no observation (or no usable
   `:entity-types`). This is the shape W2b/W2c index observations by. Pure +
   total."
  [model-spec]
  (->> (canonical-types model-spec)
       (filter observation-type?)
       (map :type)
       (set)))

(defn empty-vocabulary?
  "True when the model-spec carries NO usable entity-type vocabulary post-
   normalize (nil / empty / unparseable `:entity-types`, or entries with no
   usable `:type`). An empty vocabulary means extraction would be guaranteed
   100% vocabulary freelancing — the extract orchestrator HARD-STOPS on it
   (loud, never a silent proceed — #5). Pure + total."
  [model-spec]
  (empty? (canonical-types model-spec)))

;; ---------------------------------------------------------------------------
;; Resolution — normalized-EXACT, snap-to-canonical-spelling, NO fuzz
;; ---------------------------------------------------------------------------

(defn resolve-entity-type
  "Resolve an emitted `entity-type` against the vocabulary (`canonical-types`
   output): normalized-EXACT match against each entry's `:type` and `:aliases`
   (the SAME `normalize-name` normalization GC-1 identity uses) → the entry's
   canonical `:type` SPELLING (never the alias/variant as emitted), or nil when
   nothing matches. First matching entry wins (declaration order —
   deterministic). NO substring/fuzzy matching: `job-zones/occupation` does NOT
   resolve to `Occupation`; a freelanced type stays unresolved so the caller
   can EXCLUDE + surface it. Pure + total."
  [vocab entity-type]
  (let [target (normalize-name entity-type)]
    (when (seq target)
      (some (fn [{:keys [type aliases]}]
              ;; aliases are matched ONLY when they arrive as a real collection —
              ;; a C1-mangled non-sequential :aliases is ignored (never iterated
              ;; as characters), so matching stays on :type alone for that entry.
              (let [aliases (when (sequential? aliases) aliases)]
                (when (or (= target (normalize-name type))
                          (some #(= target (normalize-name %)) aliases))
                  type)))
            vocab))))

;; ---------------------------------------------------------------------------
;; BUG-B — SINGULAR/PLURAL TYPE-NAME CANONICALIZATION (deterministic, general,
;; NO pluralization library).
;;
;; ROOT (store-proven, wages greenfield): the SAME observation type is named
;; `Occupation Statistic` by most Model passes but `Occupation Statistics` by a
;; few CQ-loop focal re-extract passes — ALWAYS with the identical
;; `:uri-keying-fields`. Each pass mints under its own spelling → two URI
;; schemes → pure-duplication fragmentation that reconcile is designed NOT to
;; collapse (it keeps near-matches as two-concepts-plus-equivalence). So the two
;; spellings must become ONE canonical type at MINT time.
;;
;; The discriminator (both required): SAME KEYING (the robust structural signal —
;; the same normalized keying-FIELD SET when both entries expose fields, else the
;; same keying ARITY) AND a near-INFLECTION NAME (the singular/plural stem
;; relationship — the guard that keeps two genuinely-DIFFERENT types sharing a
;; key field by coincidence from being merged). `strip-trailing-s` alone is NOT
;; the fix (it would false-merge `analysis`/`analyses`); the same-keying match is
;; the load-bearing signal, the inflection-name a tight tie-break. Pure + total.
;; ---------------------------------------------------------------------------

(defn- singularize
  "Map a NORMALIZED name (`normalize-name` form — lower-case alnum) to a coarse
   STEM by removing ONE trailing plural inflection: `…ies`→`…y` (categories→
   category), a sibilant `…es`→`…` (boxes→box, after s/x/z), else a trailing
   non-`ss` `…s`→`…` (wages→wage, statistics→statistic). Used ONLY for
   near-inflection COMPARISON (never to rename a type — the rename target is
   always an existing spelling verbatim), so an imperfect stem (analysis→analysi)
   is harmless: it simply fails to collide with an unrelated stem. Deterministic,
   no dictionary. Pure + total."
  [n]
  (let [c (count n)]
    (cond
      (and (> c 4) (str/ends-with? n "ies")) (str (subs n 0 (- c 3)) "y")
      (and (> c 3) (str/ends-with? n "es")
           (contains? #{\s \x \z} (nth n (- c 3))))
      (subs n 0 (- c 2))
      (and (> c 2) (str/ends-with? n "s") (not (str/ends-with? n "ss")))
      (subs n 0 (dec c))
      :else n)))

(defn near-inflection?
  "TRUE iff two NORMALIZED names are the SAME stem differing ONLY by a trailing
   plural inflection (singular/plural variants) — `occupationstatistic` ≡
   `occupationstatistics`, `wage` ≡ `wages`, `category` ≡ `categories`. An EXACT
   match is NOT an inflection variant (nothing to canonicalize → false). Names
   that differ by a whole word/stem are NOT near — `occupation` is NOT a near-
   inflection of `occupationstatistics` (a stem-PREFIX coincidence, not an
   inflection). Deterministic (via `singularize`), no fuzzy measure, no
   dictionary. Pure + total."
  [a b]
  (boolean
   (and (seq a) (seq b) (not= a b)
        (= (singularize a) (singularize b)))))

(defn- keying-field-set
  "The NORMALIZED keying-FIELD SET of an entity-type entry, or nil when the entry
   exposes no `:uri-keying-fields` collection (e.g. a graph-context existing type
   that carries only URI samples). Pure + total."
  [entry]
  (let [fs (:uri-keying-fields entry)]
    (when (sequential? fs)
      (let [s (into #{} (keep normalize-name) fs)]
        (when (seq s) s)))))

(defn- keying-arity
  "The keying ARITY (number of key components) of an entity-type entry: the count
   of its `:uri-keying-fields` when present, else the number of `/`-separated key
   segments AFTER the type-prefix of a `:uri-keying-sample` URI (a graph-context
   existing type carries samples, not field names). nil when neither is
   available. Pure + total."
  [entry]
  (let [fs (:uri-keying-fields entry)]
    (cond
      (and (sequential? fs) (seq fs)) (count fs)
      :else
      (when-let [sample (first (:uri-keying-sample entry))]
        (let [s (str sample) i (str/index-of s "/")]
          (when i (count (str/split (subs s (inc i)) #"/"))))))))

(defn same-keying?
  "TRUE iff two entity-type entries have the SAME keying. Robust path: when BOTH
   expose a `:uri-keying-fields` collection, their NORMALIZED keying-field SETS
   are equal (field-name equality — order-independent). Fallback: when at least
   one entry exposes only a URI-sample (a graph-context existing type has no
   field names), compare keying ARITY. The field-set match is the strong signal;
   arity is the best available structural signal cross-pass. Pure + total."
  [a b]
  (let [fa (keying-field-set a) fb (keying-field-set b)]
    (if (and fa fb)
      (= fa fb)
      (let [aa (keying-arity a) ab (keying-arity b)]
        (boolean (and aa ab (= aa ab)))))))

;; ---------------------------------------------------------------------------
;; IK-3a (component-ADR-0002) — the IDENTITY KEYING GATE's pure conformance
;; predicate.
;;
;; ADR-0001 bound entity-type NAMES to the shared discovered vocabulary but left
;; the fields that actually MINT the URI ungated, so a model-spec could key a
;; type on one field while its own constraining vocabulary declared another and
;; nothing objected — measured, one real-world thing split across two permanently
;; unmergeable URI schemes. This predicate is the deterministic verdict the gate
;; acts on; the gate re-asks and refuses, it NEVER rewrites the model-spec.
;; ---------------------------------------------------------------------------

(defn- vocabulary-types
  "The shared discovered vocabulary's canonical entity-type entries
   (`{:canonical-entity-types [{:type … :uri-keying-fields …} …]}`), read through
   the SAME tolerant `coerce-entity-types` reader the model-spec side uses — so a
   C1-stringified vocabulary is parsed identically on both sides of the
   comparison and can never be read two different ways. Pure + total."
  [vocabulary]
  (coerce-entity-types (:canonical-entity-types vocabulary)))

(defn keying-conformance
  "IK-3a — the DETERMINISTIC verdict on whether a model-spec keys every type the
   way the shared discovered `vocabulary` declares for that SAME type. Returns
   `{:conforming? bool
     :disagreements [{:type … :spec-keying […] :vocabulary-keying […]} …]}`
   in the spec's declaration order.

   For each type the spec declares that the vocabulary ALSO declares — matched by
   the SHARED `resolve-entity-type`, so a type declared under one of the
   vocabulary's own `:aliases` (a spelling ADR-0001 already treats as the SAME
   entity) is gated too, and the alias spelling can never become a hole straight
   through the gate — the two Identity keying
   schemes are compared with the SHARED `same-keying?` predicate — never a second
   predicate, so spelling-canonicalization and identity-gating can never drift
   apart. Comparison is on NORMALIZED keying-field SETS, so declaration ORDER
   alone is never a disagreement (a false positive here would burn the source's
   one and only re-ask).

   `same-keying?`'s keying-ARITY fallback is STRUCTURALLY UNREACHABLE from here:
   a pair is compared only when BOTH sides expose a usable `:uri-keying-fields`
   set, which is exactly the predicate's strong field-set branch. The fallback
   exists for `canonicalize-entity-types`, which compares against landed
   graph-context types carrying URI SAMPLES instead of field names.

   NOT a disagreement (each is silent, never a re-ask):
     - a spec type the vocabulary does not declare — that is a Keying PROPOSAL
       question, deliberately out of scope here;
     - either side declaring no usable keying fields — there is nothing to
       compare, and inventing a verdict would spend the source's one retry on a
       measurement gap.

   Pure + total; no domain names, no thresholds."
  [model-spec vocabulary]
  (let [vocab (vocabulary-types vocabulary)
        vocab-by-name (reduce (fn [m e]
                                (let [n (normalize-name (:type e))]
                                  (if (and (seq (str n)) (not (contains? m n)))
                                    (assoc m n e)   ; declaration order — first wins
                                    m)))
                              {}
                              vocab)
        ;; the ONE resolution ADR-0001 already uses (normalized-EXACT on `:type` OR
        ;; `:aliases`, no fuzz) → the vocabulary's canonical entry, or nil.
        vocab-entry-for (fn [t]
                          (some-> (resolve-entity-type vocab t)
                                  (normalize-name)
                                  (vocab-by-name)))
        disagreements
        (into []
              (keep (fn [spec-entry]
                      (when-let [vocab-entry (vocab-entry-for (:type spec-entry))]
                        ;; BOTH sides must expose a usable keying-field set — this is
                        ;; what keeps `same-keying?` on its strong field-set branch.
                        (when (and (keying-field-set spec-entry)
                                   (keying-field-set vocab-entry)
                                   (not (same-keying? spec-entry vocab-entry)))
                          {:type (:type spec-entry)
                           :spec-keying (vec (:uri-keying-fields spec-entry))
                           :vocabulary-keying (vec (:uri-keying-fields vocab-entry))}))))
              (canonical-types model-spec))]
    {:conforming? (empty? disagreements)
     :disagreements disagreements}))

(defn keying-disagreement-feedback
  "IK-3a — a concise, self-contained RE-ASK reason for a set of
   `keying-conformance` `disagreements`. Names each type and BOTH declarations
   (the spec's keying and the vocabulary's), then states what the Model must do.
   Fed to the Model VERBATIM on its one re-ask — the deterministic layer never
   edits the spec itself. nil for an empty disagreement set.

   Self-contained (no file paths, no slice codenames) and domain-agnostic: every
   concrete name in the message comes from the run's OWN spec + vocabulary, never
   from a baked-in list. Pure + total."
  [disagreements]
  (when (seq disagreements)
    (str "A prior modeling attempt keyed entity type(s) DIFFERENTLY from the shared "
         "canonical vocabulary this run already agreed on. The uri-keying fields ARE "
         "the identity of a concept: two declarations of one type under different "
         "keying mint two permanently unmergeable URI schemes for the same real-world "
         "thing. Re-model ONLY the type(s) below so their uri-keying-fields match the "
         "vocabulary's, keeping the rest of the model the same:\n"
         (str/join "\n"
                   (map (fn [{:keys [type spec-keying vocabulary-keying]}]
                          (str "  - type \"" type "\" was keyed on "
                               (str/join ", " (map #(str "\"" % "\"") spec-keying))
                               " but the vocabulary declares it keyed on "
                               (str/join ", " (map #(str "\"" % "\"") vocabulary-keying))
                               "."))
                        disagreements)))))

;; ---------------------------------------------------------------------------
;; IK-4 (component-ADR-0002) — a LANDED Identity keying scheme is IMMUTABLE.
;; ---------------------------------------------------------------------------

(defn landed-keying-conflicts
  "IK-4 — the DETERMINISTIC verdict on whether `proposed-spec` RE-KEYS an entity
   type that already has LANDED concepts. Returns
   `[{:type … :landed-keying […] :proposed-keying […]} …]` in the proposed
   spec's declaration order (empty = nothing re-keyed).

   A conflict exists only when ALL THREE hold for a proposed type:
     - it is in `landed-types` (the set of entity-type names the GRAPH actually
       holds concepts for — the test is the graph, not a document);
     - `landed-spec` (the persisted Model-spec revision that minted them)
       declares a usable keying for that SAME type; and
     - the two keying schemes differ as NORMALIZED field SETS.

   Comparison reuses the SHARED `same-keying?` / `keying-field-set`, so keying
   identity can never fork into a third predicate. Both sides must expose a
   usable `:uri-keying-fields` set, which keeps `same-keying?` on its strong
   field-set branch — the ARITY fallback would call two DIFFERENT single-field
   schemes 'the same', which is precisely the fragmentation this refuses. That is
   why the landed keying is read from the persisted revision (FIELD NAMES) and
   never from the graph-context snapshot (URI SAMPLES only).

   NOT a conflict (each is silent, never a re-ask):
     - a type with nothing landed — immutability is SCOPED to types that have
       concepts, not a general freeze; keep/update/retire stay open;
     - no persisted revision at all (`landed-spec` nil/empty) — a first pass has
       no landed keying to conflict WITH;
     - a landed type ABSENT from the proposed spec — retiring a type from a later
       spec re-keys nothing; the already-minted concepts keep their scheme;
     - either side declaring no usable keying fields — nothing to compare, and
       inventing a verdict would spend the source's one and only re-ask.

   Pure + total; no domain names, no thresholds."
  [proposed-spec landed-spec landed-types]
  (let [landed (canonical-types landed-spec)
        landed-by-name (reduce (fn [m e]
                                 (let [n (normalize-name (:type e))]
                                   (if (and (seq (str n)) (not (contains? m n)))
                                     (assoc m n e)   ; declaration order — first wins
                                     m)))
                               {}
                               landed)
        ;; the ONE resolution ADR-0001 already uses (normalized-EXACT on `:type`
        ;; OR `:aliases`) → the landed revision's canonical entry, or nil. An
        ;; alias spelling therefore cannot become a hole straight through.
        landed-entry-for (fn [t]
                           (some-> (resolve-entity-type landed t)
                                   (normalize-name)
                                   (landed-by-name)))
        landed-names (into #{} (keep normalize-name) landed-types)]
    (into []
          (keep (fn [proposed-entry]
                  (when-let [landed-entry (landed-entry-for (:type proposed-entry))]
                    ;; the graph's landed type-set is matched under EITHER spelling
                    ;; (as proposed, or the revision's canonical `:type`) — the same
                    ;; normalized-EXACT compare, never fuzz.
                    (when (and (or (contains? landed-names
                                              (normalize-name (:type proposed-entry)))
                                   (contains? landed-names
                                              (normalize-name (:type landed-entry))))
                               (keying-field-set proposed-entry)
                               (keying-field-set landed-entry)
                               (not (same-keying? proposed-entry landed-entry)))
                      {:type (:type proposed-entry)
                       :landed-keying (vec (:uri-keying-fields landed-entry))
                       :proposed-keying (vec (:uri-keying-fields proposed-entry))}))))
          (canonical-types proposed-spec))))

(defn landed-keying-feedback
  "IK-4 — a concise, self-contained RE-ASK reason for a set of
   `landed-keying-conflicts`. Names each type, the keying it ALREADY LANDED under
   and the keying now proposed, and states the only acceptable correction. Fed to
   the Model VERBATIM on its one re-ask — the deterministic layer never edits the
   spec itself. nil for an empty conflict set.

   DELIBERATELY DISTINCT from `keying-disagreement-feedback`: a vocabulary
   disagreement is a modelling difference the Model may argue with, whereas a
   landed keying is a FACT about the graph — concepts already carry those URIs and
   nothing in this component can retract them. The message says so, so the Model is
   not asked to reconcile two negotiable opinions.

   Self-contained (no file paths, no slice codenames) and domain-agnostic: every
   concrete name comes from the run's OWN spec + persisted revision, never from a
   baked-in list. Pure + total."
  [conflicts]
  (when (seq conflicts)
    (str "Entity type(s) below ALREADY HAVE LANDED CONCEPTS in this graph, minted "
         "under the uri-keying fields recorded when they landed. A landed keying "
         "scheme is IMMUTABLE: the URIs already exist, and re-keying would either "
         "split one real-world thing across two permanently unmergeable URI schemes "
         "or require retracting every concept already minted, which is not possible. "
         "Re-model ONLY the type(s) below so their uri-keying-fields match the keying "
         "they landed under, keeping the rest of the model the same. Types with no "
         "landed concepts stay entirely free:\n"
         (str/join "\n"
                   (map (fn [{:keys [type landed-keying proposed-keying]}]
                          (str "  - type \"" type "\" has landed concepts keyed on "
                               (str/join ", " (map #(str "\"" % "\"") landed-keying))
                               " but this spec keys it on "
                               (str/join ", " (map #(str "\"" % "\"") proposed-keying))
                               "."))
                        conflicts)))))

(defn- add-alias
  "Fold `variant` (an as-emitted type spelling) into an entity-type entry's
   `:aliases` (deduped, normalized-compare), skipping when it equals the entry's
   own `:type`. So `resolve-entity-type` snaps a draft typed with the variant to
   this entry's canonical `:type`. Pure + total."
  [entry variant]
  (if (and variant (not= (normalize-name variant) (normalize-name (:type entry))))
    (update entry :aliases
            (fn [al]
              (let [al (if (sequential? al) (vec al) [])]
                (if (some #(= (normalize-name %) (normalize-name variant)) al)
                  al
                  (conj al variant)))))
    entry))

(defn canonicalize-entity-types
  "BUG-B — canonicalize a set of NEWLY-declared entity-type entries against an
   EXISTING vocabulary (and against each other), collapsing singular/plural (and
   other inflection) synonyms to ONE canonical type so both mint the SAME URI
   scheme (exact-collapse at GC-1 mint time).

   `existing-vocab` — a collection of already-canonical types the new set must
   defer to (each `{:type … (:uri-keying-fields | :uri-keying-sample)}`). At the
   pipeline seam this is the graph-context's landed entity types (the ground
   truth of what URI schemes already exist), so a focal re-extract's `Occupation
   Statistics` snaps to the greenfield-landed `occupationstatistic`.

   For each new entry, in declaration order:
     1. If an EXISTING type is a near-inflection (`near-inflection?`) of it AND
        shares its keying (`same-keying?`) → SNAP: rewrite `:type` to the
        existing spelling, fold the new spelling into `:aliases`. (Existing/
        landed wins — deterministic + collapse-consistent with prior passes.)
     2. Else if an EARLIER kept new entry is a near-inflection + same-keying →
        FOLD into it (first-wins), the later spelling becomes its alias; the
        later entry is DROPPED (handles two synonyms declared in ONE spec).
     3. Else keep the entry unchanged.

   `existing-vocab` nil/empty still self-dedups (rule 2). A blank-typed entry is
   passed through untouched (nothing to canonicalize). Deterministic, general,
   NO source/type names, NO pluralization library. Pure + total."
  [new-entity-types existing-vocab]
  (let [existing (vec (or existing-vocab []))]
    (:kept
     (reduce
      (fn [{:keys [kept] :as acc} entry]
        (let [nt (normalize-name (:type entry))]
          (cond
            (empty? (str nt))
            (update acc :kept conj entry)

            :else
            (if-let [E (some (fn [e]
                               (when (and (near-inflection? nt (normalize-name (:type e)))
                                          (same-keying? entry e))
                                 e))
                             existing)]
              (update acc :kept conj
                      (-> entry (assoc :type (:type E)) (add-alias (:type entry))))
              (if-let [idx (first (keep-indexed
                                   (fn [i e]
                                     (when (and (near-inflection?
                                                 nt (normalize-name (:type e)))
                                                (same-keying? entry e))
                                       i))
                                   kept))]
                (update-in acc [:kept idx] add-alias (:type entry))
                (update acc :kept conj entry))))))
      {:kept []}
      (vec (or new-entity-types []))))))

(defn canonicalize-model-spec
  "BUG-B pipeline seam — canonicalize a MODEL-SPEC's `:entity-types` against a
   graph-context SNAPSHOT (the landed graph's existing types, threaded into every
   Model→Extract pass). Delegates to `canonicalize-entity-types` with the graph-
   context's `:entity-types` (each `{:type <scheme> :uri-keying-sample [<uri>…]}`)
   as the existing vocabulary, so a focal re-extract's singular/plural variant of
   an already-landed type snaps to the landed spelling BEFORE the Extract step
   binds + mints (→ GC-1 exact-collapse across passes).

   A nil / empty graph-context (the greenfield FIRST-source path, no landed types
   yet) is a behavior-preserving no-op: `canonicalize-entity-types` still self-
   dedups the spec's own entity-types but rewrites nothing against an empty
   existing set. All other model-spec keys are preserved untouched. Tolerates a
   nil `:entity-types` (returns the spec unchanged). Pure + total."
  [model-spec graph-context]
  (if (map? model-spec)
    (let [existing (:entity-types graph-context)
          ets (:entity-types model-spec)]
      ;; only rewrite a REAL vector-of-maps :entity-types; a nil or C1 string-form
      ;; passes through untouched (the Extract boundary's normalize-model-spec is
      ;; the coercion seam — canonicalizing a string would wipe it).
      (if (sequential? ets)
        (assoc model-spec :entity-types
               (canonicalize-entity-types ets existing))
        model-spec))
    model-spec))

;; ---------------------------------------------------------------------------
;; Binding — snap the matching drafts, EXCLUDE + surface the freelanced ones
;; ---------------------------------------------------------------------------

(defn bind-draft-types
  "Bind a concept-draft set to the vocabulary (`canonical-types` output):

     {:drafts   [<matching drafts, :entity-type SNAPPED to the canonical
                  spelling; all other fields untouched> …]
      :excluded [{:entity-type <as-emitted> :count n} …]}   ; appearance order

   A draft whose `:entity-type` resolves (normalized-EXACT — `resolve-entity-
   type`) proceeds with the CANONICAL spelling; a draft whose type does not
   resolve — including a draft with NO declared type (every author must emit a
   declared type, ADR-0001) — is EXCLUDED (it would only land as an unfixable
   fragment) and COUNTED per as-emitted type, so the freelancing is SURFACED,
   never silently landed (#5). All-canonical in → byte-identical out (behavior-
   preserving, the common case). Excluding ALL drafts yields `:drafts []`, so
   the flat `:concept-count` goes to 0 and the EXISTING EB9 0-draft resilience
   gate fires the re-ask — no separate retry loop (#8).

   An EMPTY vocabulary passes drafts through unchanged (`:excluded []`):
   enforcement against no vocabulary is undefined, and the LOUD stop for that
   state is the extract orchestrator's `empty-vocabulary?` hard stop — mass-
   excluding here would manufacture a fake 0-draft signal that mis-fires the
   EB9 gate (a corrupted measurement, not enforcement). Pure + total."
  [vocab drafts]
  (let [drafts (vec (or drafts []))]
    (if (empty? vocab)
      {:drafts drafts :excluded []}
      (let [decided (mapv (fn [draft]
                            (if-let [canon (resolve-entity-type vocab (:entity-type draft))]
                              {:draft (assoc draft :entity-type canon)}
                              {:excluded-type (:entity-type draft)}))
                          drafts)
            kept (into [] (keep :draft) decided)
            excluded-types (into [] (comp (filter #(contains? % :excluded-type))
                                          (map :excluded-type))
                                 decided)
            appearance-order (distinct excluded-types)
            counts (frequencies excluded-types)]
        {:drafts kept
         :excluded (mapv (fn [t] {:entity-type t :count (get counts t)})
                         appearance-order)}))))

;; ---------------------------------------------------------------------------
;; MT-7b — the VOCABULARY PROPOSAL path (ADR-0001, CONTEXT.md §Vocabulary &
;; identity). An author meeting an entity type the vocabulary missed does NOT
;; freelance — it declares an explicit proposal `{:type … :uri-keying-fields …
;; :description …}` (keying fields drawn from the REAL sampled columns).
;; Admission is DETERMINISTIC + LOCAL to the container (no shared mutable
;; vocabulary across concurrent ticks); the orchestrator reconciles the
;; containers' admitted proposals post-extract (`reconcile-proposals`).
;; ---------------------------------------------------------------------------

(defn parse-entity-type-proposal
  "Coerce the AUTHOR's optional `:entity-type-proposal` write into a clean map.
   The `:llm` node may deliver a structured map OR — intermittently (the C1
   map-write fragility) — an un-parsed EDN STRING; MIRROR `parse-aggregation-
   spec`: `edn/read-string` a string back to a map. Distinguishes three states
   honestly (#5):
     - nil / blank string        → nil            (NO proposal was made)
     - a map / parseable string  → the map, with `:uri-keying-fields` coerced
                                   to a vector (a bare string/keyword field is
                                   wrapped — the C1 single-value tolerance)
     - garbage (unparseable non-blank string, a non-map) → `::unparseable` —
       a proposal WAS attempted but cannot be read; the caller REJECTS it with
       a reason (never a silent no-proposal).
   Pure + total — never throws."
  [raw]
  (cond
    (map? raw)
    (update raw :uri-keying-fields
            (fn [fs] (cond
                       (vector? fs) fs
                       (sequential? fs) (vec fs)
                       (or (string? fs) (keyword? fs)) [fs]
                       :else fs)))

    (nil? raw) nil

    (string? raw)
    (if (str/blank? raw)
      nil
      (if-let [p (try (let [p (edn/read-string raw)] (when (map? p) p))
                      (catch Throwable _ nil))]
        (parse-entity-type-proposal p)
        ::unparseable))

    :else ::unparseable))

(defn admit-proposal
  "MT-7b — DETERMINISTIC local admission of an author's vocabulary proposal
   against (vocab × the container's REAL sample-rows). Takes the RAW optional
   `:entity-type-proposal` write (map | C1 string | nil). Returns:

     nil — no proposal was made (nil/blank write; the common case).

     {:outcome :admitted :admitted? true :proposed <type>
      :proposal {:type <type> :uri-keying-fields [<field> …] :description <d>}}
       — valid + novel: the caller binds THIS container's drafts against
         `vocab + [proposal]` LOCALLY (no shared mutable state across
         concurrent ticks); the orchestrator reconciles post-extract.

     {:outcome :snapped-to-existing :admitted? false :proposed <type>
      :canonical-type <existing canonical spelling>}
       — the proposal's name collides with the vocabulary (normalized-EXACT,
         `resolve-entity-type` — :type or :aliases): the proposal IS the
         existing type; NO new type is admitted. The snap wins even over bogus
         keying fields — the EXISTING entry's keying fields govern identity.

     {:outcome :rejected :admitted? false :proposed <type|nil> :reason <kw>
      [:missing-fields [<field> …]]}
       — reasons: `:unparseable-proposal` (garbage write), `:blank-type`,
         `:malformed-type` (SL-B3 — a structurally degenerate type: single-letter,
         or a bare sampled column-header used verbatim), `:no-keying-fields`,
         `:keying-field-not-in-sample` (with the fields
         that resolved against NO sampled column). A rejected proposal's
         drafts stay excluded as vocabulary freelancing (the honest 7a path).

   Keying-field validation MIRRORS `recover-via-value`'s matching: a field
   resolves iff its `normalize-name` equals some sample-row key's
   `normalize-name` (case/separator-tolerant EXACT — NO fuzz). An empty sample
   resolves nothing → rejection (never an unvalidated admit). Pure + total."
  [vocab sample-rows raw-proposal]
  (let [parsed (parse-entity-type-proposal raw-proposal)]
    (cond
      (nil? parsed) nil

      (= ::unparseable parsed)
      {:outcome :rejected :admitted? false
       :proposed (when (string? raw-proposal) raw-proposal)
       :reason :unparseable-proposal}

      :else
      (let [{:keys [type uri-keying-fields description]} parsed
            ;; the container's REAL column-header names, normalized — both the
            ;; SL-B3 bare-header well-formedness check (below) and the keying-field
            ;; validation resolve against this one set (no fork).
            sample-keys (into #{}
                              (comp (filter map?)
                                    (mapcat keys)
                                    (keep normalize-name)
                                    (filter seq))
                              (or sample-rows []))]
        (cond
          (empty? (str (normalize-name type)))
          {:outcome :rejected :admitted? false :proposed type :reason :blank-type}

          ;; SL-B3 — a STRUCTURALLY malformed proposed type is rejected before it
          ;; can be admitted as new vocabulary (the second bind-BYPASS leak the
          ;; dossier names): a single-letter type, or a type that is a bare column
          ;; header used verbatim (relational — against the container's REAL sampled
          ;; keys, not a list). Shares the ONE `well-formed-type?` predicate the
          ;; landing gate + `canonical-types` use — a malformed type cannot enter the
          ;; vocabulary by ANY path.
          (not (well-formed-type? type sample-keys))
          {:outcome :rejected :admitted? false :proposed type :reason :malformed-type}

          ;; name collision — the proposal IS the existing type (snap, no new type;
          ;; drafts typed with this name already resolve via bind-draft-types).
          (some? (resolve-entity-type vocab type))
          {:outcome :snapped-to-existing :admitted? false :proposed type
           :canonical-type (resolve-entity-type vocab type)}

          (not (and (sequential? uri-keying-fields) (seq uri-keying-fields)))
          {:outcome :rejected :admitted? false :proposed type :reason :no-keying-fields}

          :else
          (let [missing (vec (remove (fn [f]
                                       (let [nf (normalize-name f)]
                                         (and (seq nf) (contains? sample-keys nf))))
                                     uri-keying-fields))]
            (if (seq missing)
              {:outcome :rejected :admitted? false :proposed type
               :reason :keying-field-not-in-sample :missing-fields missing}
              {:outcome :admitted :admitted? true :proposed type
               :proposal (cond-> {:type type
                                  :uri-keying-fields (vec uri-keying-fields)}
                           description (assoc :description description))})))))))

(defn reconcile-proposals
  "MT-7b — DETERMINISTIC post-extract reconciliation of the containers' ADMITTED
   proposals (pure set logic — NO LLM, NO fuzz). `proposals` is the admitted
   `{:type … :uri-keying-fields … [:description …]}` maps in CONTAINER ORDER
   (concurrent ticks admit LOCALLY; this is where their proposals meet). Returns:

     {:admitted        [<deduped proposal, container order; a name-merged entry
                         carries the variant spellings in :aliases> …]
      :alias-map       {<variant :type spelling> <winning :type spelling> …}
      :merged          <count of proposals that collapsed into an earlier one>
      :requires-review [{:keying-fields [<normalized, sorted> …]
                         :types [<spelling> …] :reason <string>} …]}

   Two rules (ADR-0001):
     1. NORMALIZED-NAME collision (`normalize-name` — the one normalization) →
        MERGED: the FIRST proposal in container order wins entirely (spelling
        AND keying fields — deterministic); each distinct later spelling is
        recorded in the winner's `:aliases` and in `:alias-map` so the
        orchestrator can snap the variant containers' draft `:entity-type`s to
        the winning spelling before canonicalize.
     2. Same normalized KEYING-FIELD SET under DISTINCT names → BOTH KEPT and
        surfaced `:requires-review` — NEVER auto-merged (two distinct types can
        legitimately share a key field, e.g. two junction roles keyed by the
        same id column; auto-merging would silently collapse them — #2/#5. The
        post-landing dedup cascade is the right court). Pure + total."
  [proposals]
  (let [props (vec (or proposals []))
        ;; group by normalized name, first-wins, preserving first-seen order.
        grouped (reduce
                 (fn [acc p]
                   (let [nk (normalize-name (:type p))]
                     (if (contains? (:by-name acc) nk)
                       (update-in acc [:by-name nk :variants] conj p)
                       (-> acc
                           (update :order conj nk)
                           (assoc-in [:by-name nk] {:winner p :variants []})))))
                 {:order [] :by-name {}}
                 props)
        merged (reduce + 0 (map (comp count :variants) (vals (:by-name grouped))))
        admitted (mapv
                  (fn [nk]
                    (let [{:keys [winner variants]} (get-in grouped [:by-name nk])
                          alias-spellings (->> variants
                                               (map :type)
                                               (remove #(= % (:type winner)))
                                               distinct
                                               vec)]
                      (cond-> winner
                        (seq alias-spellings)
                        (update :aliases (fnil into []) alias-spellings))))
                  (:order grouped))
        alias-map (into {}
                        (mapcat (fn [nk]
                                  (let [{:keys [winner variants]} (get-in grouped [:by-name nk])]
                                    (for [v variants
                                          :when (not= (:type v) (:type winner))]
                                      [(:type v) (:type winner)]))))
                        (:order grouped))
        ;; keying-collision detection over the post-merge ADMITTED set.
        keyset (fn [p] (->> (:uri-keying-fields p)
                            (keep normalize-name)
                            (remove empty?)
                            set))
        requires-review (->> admitted
                             (group-by keyset)
                             (keep (fn [[ks ps]]
                                     (when (and (seq ks) (> (count ps) 1))
                                       {:keying-fields (vec (sort ks))
                                        :types (mapv :type ps)
                                        :reason (str "distinct proposed type names share the same "
                                                     "normalized keying-field set — BOTH kept, never "
                                                     "auto-merged (two distinct types can share a key "
                                                     "field); review via the post-landing dedup cascade")})))
                             (sort-by (comp str :types))
                             vec)]
    {:admitted admitted
     :alias-map alias-map
     :merged merged
     :requires-review requires-review}))

;; ---------------------------------------------------------------------------
;; The AUTHOR contract (static prompt, runtime enumeration)
;; ---------------------------------------------------------------------------

(defn vocabulary-binding-guidance
  "The STATIC prompt block appended to BOTH extraction-author prompts (the
   resilient primary + robust AND the flat path — exactly the way
   `aggregation-author-guidance` is appended). The AUTHOR `:llm` node's
   instruction is baked at sheet build; the vocabulary itself arrives at
   RUNTIME as the node's `:model-spec` read — so the block ENUMERATES nothing
   here, it binds the author to the runtime enumeration. Domain-agnostic
   (#12): it names the discipline, never a domain type."
  []
  (str
   "\n\n*** CANONICAL ENTITY-TYPE VOCABULARY (binding — read carefully) ***\n"
   "The `model-spec` input you receive carries the discovered `:entity-types` — "
   "the canonical entity-type vocabulary for this source. Your `entity-type` — "
   "in the `aggregation-spec` AND in EVERY concept-draft your `transform-source` "
   "mints — MUST be one of the vocabulary's `:type` values, copied VERBATIM "
   "(character-for-character). NEVER invent, rename, prefix, suffix, or re-case "
   "a type; NEVER derive one from a container/sheet/table name. Every "
   "concept-draft MUST carry an `:entity-type`. A draft whose entity-type is "
   "not in the vocabulary is EXCLUDED at apply time (it can never merge with "
   "its entity's other drafts), so a freelanced type produces ZERO landed "
   "drafts. In your `reasoning`, FIRST name which of the model-spec's `:type` "
   "values this container's rows are, then author against exactly those."))

(defn vocabulary-proposal-guidance
  "MT-7b — the STATIC prompt block for the VOCABULARY PROPOSAL path, appended
   to BOTH extraction-author prompts right after `vocabulary-binding-guidance`
   (the same way the binding block itself is appended). It gives the author the
   ONE legitimate alternative to freelancing when this container's rows are an
   entity type the vocabulary genuinely missed (an unsampled container can
   legitimately hold one — ADR-0001): declare it ONCE as an explicit
   `entity-type-proposal` with keying fields copied from the REAL sampled
   columns. Admission is deterministic at apply time — a keying field that is
   not a real sampled column REJECTS the proposal. Domain-agnostic (#12): it
   names the discipline, never a domain type or column."
  []
  (str
   "\n\n*** VOCABULARY PROPOSAL — when NO vocabulary type fits (read carefully) ***\n"
   "If, after honest inspection, this container's rows are an entity type that "
   "is genuinely NOT in the model-spec's `:entity-types` vocabulary — not a "
   "synonym, case variant, or renaming of an existing `:type` (those MUST reuse "
   "the existing spelling verbatim) — do NOT freelance a type name. Instead "
   "declare the new type ONCE via the `entity-type-proposal` output — a DATA "
   "MAP (not code):\n"
   "  {:type              <the new entity-type name — singular, descriptive>\n"
   "   :uri-keying-fields <the column name(s) that uniquely identify ONE such "
   "entity, copied CHARACTER-FOR-CHARACTER from the REAL sampled columns in "
   "`sample-rows`>\n"
   "   :description       <one self-contained sentence: what one instance of "
   "this type is, in this source>}\n"
   "Then type your concept-drafts (and any `aggregation-spec`) with EXACTLY "
   "that proposed `:type` spelling. The proposal is validated deterministically "
   "at apply time: a keying field that is not a real sampled column REJECTS the "
   "proposal and every draft typed with it is EXCLUDED — so copy the keying "
   "fields from the sample verbatim. When ANY existing vocabulary type fits, "
   "use it and emit NO proposal (leave `entity-type-proposal` empty/absent)."))
