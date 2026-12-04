(ns ai.obney.orc.ontology.interface.schemas
  "Ontology component schemas - defines commands, events, and queries for
   the event-sourced ontology system.

   Three-layer ontology system:
   - Failure Ontology: Why things go wrong (Hallucination, InstructionViolation, etc.)
   - Success Ontology: What makes things work (StructuralPatterns, InstructionPatterns)
   - Problem Domain: What types of problems exist (Classification, InformationRetrieval)"
  (:require [ai.obney.grain.schema-util.interface :refer [defschemas]]
            [clojure.string :as str]))

;; =============================================================================
;; Shared Domain Schemas
;; =============================================================================

(def ontology-scope
  "Scope levels for ontology concepts. `:tree-class` is added (C-2d-1)
   for the hierarchical tree-class taxonomy — projects tree-fingerprint
   descriptions into the concepts graph via SKOS broader/narrower.
   `:behavioral-subtree` is added (R05a) for the behavioral retrieval
   dimension — reusable competencies (analysis / validation / research /
   etc.) that compose into structural tree-class shells via
   `behavior:composes-into` edges."
  [:enum :failure :success :problem :node-type :custom :tree-class
   :behavioral-subtree])

(def severity-level
  "Severity levels for failures"
  [:enum :low :medium :high :critical])

(def pattern-type
  "Types of patterns that can be learned"
  [:enum :search :instruction :execution :structural])

(def node-type
  "Node types that can learn patterns"
  [:enum :llm :repl-researcher :code :map-each :condition :llm-condition])

(def concept-drafts-schema
  "Authoritative Extract child write schema for schema-valid authored drafts."
  [:vector [:map {:closed false}
            [:uri {:optional true} :string]
            [:label {:optional true} :string]
            [:description {:optional true} :string]]])

;; =============================================================================
;; Living Descriptions — shared shapes for C-2 description events
;; =============================================================================

(def principle-entry
  "An entry inside :strengths or :weaknesses on a description body.

   Principle-shaped at every confidence level: the entry carries an
   actionable :trait + a context guard (:good-when for strengths,
   :avoid-when for weaknesses) + actionable advice (:recommended-pattern
   for strengths, :recommended-alternative for weaknesses).

   Low-confidence entries remain principle-shaped — never status-shaped
   (no 'investigate' / 'observed' / 'unclear' as the entry's substance).
   Confidence carries the weight signal; content carries actionability."
  [:map
   [:trait :string]
   ;; Strengths carry :good-when + :recommended-pattern.
   ;; Weaknesses carry :avoid-when + :recommended-alternative.
   ;; Either pair may be present; downstream consumers branch on which.
   [:good-when               {:optional true} :string]
   [:avoid-when              {:optional true} :string]
   [:recommended-pattern     {:optional true} :string]
   [:recommended-alternative {:optional true} :string]
   [:confidence              :double]
   [:evidence-count          :int]
   [:first-observed-at       {:optional true} :string]
   [:last-reinforced-at      {:optional true} :string]])

(def description-body
  "The shared body shape across all three description-updated event types.

   The :summary field is the canonical free-text representation that
   downstream ColBERT indexing embeds for semantic retrieval. The
   structured fields (:capabilities, :strengths, :weaknesses, etc.)
   power principle-shaped rendering for direct prompt injection.

   The OPTIONAL :parent-tree-id (added in C-2d-1) carries the
   tree-class parent in the SKOS broader/narrower hierarchy. The raw
   target-id form (UUID or string fingerprint) is stored; the reactive
   processor `on-tree-description-updated-project-concept` translates
   to the `tree-class:<id>` URI when projecting into the concepts
   graph. Only meaningful for :tree-fingerprint descriptions; other
   granularities ignore it."
  [:map
   [:capabilities              [:vector :string]]
   [:strengths                 [:vector principle-entry]]
   [:weaknesses                [:vector principle-entry]]
   [:representative-uses       [:vector :string]]
   [:avoid-when                [:vector :string]]
   [:summary                   :string]
   [:version                   :int]
   [:consolidated-from-event-count :int]
   [:parent-tree-id            {:optional true} [:or :uuid :string]]
   ;; R05a additions — behavioral subtree layer (C-2e foundation):
   ;; `:scope` declares which retrieval dimension this description
   ;; lives in. Absent or `:tree-class` keeps today's structural
   ;; behavior. `:behavioral-subtree` routes the event to the new
   ;; R05a reactive processor that projects under behavioral-subtree:<id>.
   ;; `:composes-into` (only meaningful for behavioral-subtree scope)
   ;; declares the structural tree-class shells the behavior commonly
   ;; composes into; the processor emits behavior:composes-into edges.
   ;; `:parent-behavior` is the SKOS broader axis WITHIN Layer 2 (nil
   ;; for top-level behaviors). Raw target-id form is stored; the
   ;; processor translates to the `behavioral-subtree:<id>` URI.
   [:scope                     {:optional true} ontology-scope]
   [:composes-into             {:optional true} [:vector [:or :uuid :string]]]
   [:parent-behavior           {:optional true} [:or :uuid :string]]
   ;; R05d — consolidator-inferred behavioral subtree IDs.
   ;; When the consolidator processes a first-time tree-fingerprint
   ;; description, it calls classify-behaviors (with the tree-class id
   ;; as :structural-context) and stamps the top-N above-threshold
   ;; behavior IDs here. Sticky on subsequent consolidations. Absent
   ;; for non-tree-fingerprint granularities and on the orphan path
   ;; (classify-behaviors returned the fresh-mint marker).
   [:behavioral-subtree-ids    {:optional true} [:vector [:or :uuid :string]]]])

(def node-instance-target
  "Identity tuple for a node-instance description target —
   [sheet-id node-id]."
  [:tuple :uuid :uuid])

;; =============================================================================
;; S14 — ORSD (Ontology Requirements Specification Document) body
;; =============================================================================
;;
;; The ontology's requirements contract — purpose, scope, intended-uses,
;; competency-questions, natural-language-statements, non-functional. All
;; six fields are OPTIONAL: a spec may start as just CQs (the minimum the
;; CQ evaluator needs to do anything) and grow as the contract sharpens.
;;
;; The map is `{:closed true}` — unknown top-level keys are REJECTED loudly
;; by the Grain command-processor's Malli gate. This is the contract
;; discipline call from the grill: no silent garbage in the spec. If a
;; consumer wants to extend the contract, they widen this schema in a
;; reviewable change; they don't sneak keys past it via an open-map.

(def ontology-spec-body
  "S14 — the ORSD body. Mirrors the grill's spec shape verbatim. All
   fields optional; closed against unknown top-level keys."
  [:map {:closed true}
   [:purpose                     {:optional true} :string]
   [:scope                       {:optional true} :string]
   [:intended-uses               {:optional true} [:vector :string]]
   [:competency-questions        {:optional true} [:vector :string]]
   [:natural-language-statements {:optional true} [:vector :string]]
   [:non-functional              {:optional true} [:map-of :keyword :any]]])

;; =============================================================================
;; IK-1 — Model-spec revision body (persisted per ontology + source)
;; =============================================================================
;;
;; The Model-spec decided every entity type, its Identity keying scheme and (for
;; an observation) its Declared grain. IK-1 persists that decision append-only so
;; an operator can ask "under what contract was this concept minted?" from the
;; store alone, and a later Carry-forward pass has a prior to carry.
;;
;; PERSIST AS AUTHORED. The prototype proved a realistic spec round-trips through
;; the existing normalization with entity-type count and keying preserved
;; verbatim, so the revision stores what the Model wrote — a side-channel that
;; CHANGES NO DECISION must not rewrite its subject.
;;
;; The Declared grain is NOT a field here. An entity-type declaration carries
;; `:type` + `:kind` + `:uri-keying-fields`, and for `:kind` observation the
;; keying IS the Grain-tuple; the grain is READ back from this declaration. A
;; parallel `declared-grains` list would be two sources of truth for one fact.
;;
;; Top level is `{:closed true}` over the Model-spec's contract keys — a garbage
;; shape is rejected by the command-processor's pre-handler Malli gate before the
;; handler runs, so the handler does no defensive parsing. The INNER maps are
;; `{:closed false}` with permissive leaf types, mirroring the model-spec
;; contract's own tolerance (the C1 stringify boundary can deliver `:kind` /
;; `:grain-strategy` as a keyword, a string, or a stringified keyword). Strict
;; leaves here would reject a spec the pipeline itself accepted — recording must
;; never be pickier about a decision than the decision was.

(def max-persisted-entity-types
  "IK-1 — defensive bound on the NUMBER of entity-type entries a single revision
   persists. The prototype measured bytes as a non-risk (a realistic spec ~410
   bytes; a pathological 50-type x 8-keying-field spec ~6.4 KB), so this bounds
   ENTRY COUNT rather than copying the container-shape event's column cap.

   The value is a backstop against a runaway generation, deliberately NOT a tuned
   constant: it sits at twice the prototype's pathological measurement, so it
   cannot fire on any spec a model plausibly authors for one source and only
   engages when generation has genuinely run away. When it fires the DROPPED
   count is surfaced on the event as `:entity-types-truncated` — never a silent
   drop."
  100)

(def model-spec-revision-body
  "IK-1 — the persisted Model-spec body. Closed over the Model-spec contract keys
   (`:entity-types :scope-filter :edges :embed-fields :linking-keys`); inner maps
   open with permissive leaves so the spec is persisted exactly as authored."
  [:map {:closed true}
   [:entity-types {:optional true}
    [:vector [:map {:closed false}
              [:type              {:optional true} :string]
              [:kind              {:optional true} :any]
              [:uri-keying-fields {:optional true} [:vector :any]]
              [:grain-strategy    {:optional true} :any]]]]
   [:scope-filter {:optional true} :any]
   [:edges        {:optional true} [:vector [:map {:closed false}]]]
   [:embed-fields {:optional true} [:vector :any]]
   [:linking-keys {:optional true} [:vector :any]]])

;; =============================================================================
;; REF-1 — a source REFUSAL is a recorded fact, not a return value
;; =============================================================================
;;
;; FOUR refusal reasons share ONE seam (the Model→Extract gate): the
;; subordination grain floor, a keying disagreement with the shared vocabulary, a
;; re-key of an already-landed keying, and an extraction that yielded nothing
;; against a declared vocabulary. Each of them already fails the source loudly on
;; the RETURNED RESULT — and wrote nothing, so a store where a source died
;; recorded only that nothing landed, never why.
;;
;; ONE reason enum + ONE event, never four event types: a forensic must read one
;; refusal log rather than reassemble four. The reason NAMES which sibling
;; refused; the evidence carries the deciding facts so the record explains itself
;; without the pipeline in the reader's head.

(def refusal-reason
  "REF-1 — WHICH of the four sibling refusals ended this source. A closed enum:
   an unknown reason is rejected by the command gate rather than landing an
   uninterpretable refusal. The names are the DECISIONS, not their call sites."
  [:enum :grain-floor :keying-disagreement :landed-keying-immutable
   :no-addressable-containers :empty-extraction])

(def refusal-evidence
  "REF-1 — the deciding facts a recorded refusal carries so it EXPLAINS ITSELF.

   `:entity-type` and the two keying schemes are optional because they are not
   meaningful for every reason (an empty extraction has no offending type and no
   keying question at all) — an absent field STAYS ABSENT rather than being
   written as nil, which is what keeps the shape honest across all four
   siblings. `:declared-entity-types` and `:detail` are always present: the types
   the accepted spec declared and the self-contained human-readable reason, which
   between them make every refusal readable on its own.

   Top level is `{:closed true}` (the IK-1 discipline — the command-processor's
   pre-handler Malli gate rejects a garbage shape before the handler runs);
   keying-field leaves are permissive `:any`, mirroring
   `model-spec-revision-body` — recording must never be pickier about a decision
   than the decision was."
  [:map {:closed true}
   [:entity-type           {:optional true} :string]
   [:expected-keying       {:optional true} [:vector :any]]
   [:proposed-keying       {:optional true} [:vector :any]]
   [:declared-entity-types [:vector :string]]
   [:detail                :string]])

;; =============================================================================
;; EV-4 — Canonical Evolution-run contract
;; =============================================================================

(def registered-source
  "One source descriptor accepted by the canonical Evolution workflow."
  [:map {:closed true}
   [:type [:enum :csv :json :sql :rdf :text]]
   [:path {:optional true} :string]
   [:content {:optional true} :string]])

(def evolution-budget-limit
  "One declared Evolution-budget limit. Enforcement semantics are validated by
   the start command because support depends on the dimension."
  [:map {:closed true}
   [:dimension [:enum :model-calls :tokens :elapsed-milliseconds
                :cq-interventions]]
   [:amount :int]
   [:enforcement [:enum :enforced :observational]]])

(def evolution-budget
  [:map {:closed true}
   [:limits [:vector evolution-budget-limit]]])

(def retrieval-signal-declaration
  [:map {:closed true}
   [:signal :keyword]
   [:requirement [:enum :mandatory :optional]]])

(def evolution-retrieval-profile
  [:map {:closed true}
   [:name :string]
   [:signals [:vector retrieval-signal-declaration]]])

(def evolution-stage
  [:enum :survey :requirements :vocabulary :model :extraction :reconcile
   :axiom-tbox :validation :cq-evaluation :fragmentation-check :export])

(def nonblank-string
  [:and :string
   [:fn {:error/message "must be nonblank"}
    (fn [value] (not (str/blank? value)))]])

(defn nonblank-review-reason?
  "True when a Review reason contains at least one non-space character.

   `clojure.string/blank?` follows `Character/isWhitespace`, which deliberately
   excludes non-breaking space characters. A Review reason made only of such
   Unicode space separators is still blank evidence, so this boundary also
   recognizes `Character/isSpaceChar`."
  [value]
  (and (string? value)
       (some (fn [character]
               (not (or (Character/isWhitespace ^char character)
                        (Character/isSpaceChar ^char character))))
             value)))

(def review-reason-string
  [:and :string
   [:fn {:error/message "must be nonblank"}
    nonblank-review-reason?]])

(def identity-keying-scheme
  [:map {:closed true}
   [:entity-type nonblank-string]
   [:keying-fields
    [:and [:set nonblank-string]
     [:fn {:error/message "must contain at least one keying field"} seq]]]])

(def keying-proposal
  [:map {:closed true}
   [:entity-type nonblank-string]
   [:proposed-keying identity-keying-scheme]
   [:justification nonblank-string]])

(def model-spec-revision
  [:map {:closed true}
   [:body model-spec-revision-body]
   [:recorded-at :string]
   [:event-id :uuid]
   [:supersedes {:optional true} :uuid]
   [:entity-types-truncated {:optional true} :int]])

(def carry-forward-decision
  [:map {:closed true}
   [:entity-type nonblank-string]
   [:decision [:enum :keep :update :retire :uncertain]]])

(def projected-carry-forward-decision
  [:map {:closed true}
   [:entity-type nonblank-string]
   [:decision [:enum :keep :update :retire :uncertain]]
   [:outcome [:enum :kept :updated :retired :retained]]])

;; =============================================================================
;; C-2b-2 — Reranker output shape
;; =============================================================================

(def reranked-result
  "One entry in the C-2b-2 reranker's :reranked-results output vector.

   The reranker is delta-only: it returns just the (document-id,
   reasoning, fitness-score) triple. The full candidate (content,
   ColBERT score, document-metadata) is JOINED back in search-descriptions
   via :document-id, keeping the structured-output prompt small.

   :fitness-score is an absolute [0.0, 1.0] interpretation per the
   reranker instruction (1.0 = perfect fit for the caller's intent,
   0.0 = irrelevant). Kept separate from ColBERT's raw similarity
   :score so downstream consumers can see both signals.

   `:number` (not `:double`) so that JSON-parsed integers (e.g. `1`
   or `0`) round-trip correctly through the LLM's structured output."
  [:map
   [:document-id   :string]
   [:reasoning     :string]
   [:fitness-score [:and number? [:>= 0.0] [:<= 1.0]]]])

(def reranked-results
  "Vector of reranked-result entries, descending by :fitness-score
   per the reranker's instruction."
  [:vector reranked-result])

(def equivalence-evidence
  "Slice I — the STRUCTURED evidence attached to `:ontology/equivalence-recorded`
   so a merge is explainable FROM THE STORE ALONE. Either the legacy string
   vector (pre-Slice-I events / older callers) OR the structured map built by
   `dedup/verdict->evidence`: the deciding tier, the equivalence kind, the
   verdict, the structured reason, the human-readable detail (scores/labels ride
   here), an optional numeric score, and the compared endpoints (uris +
   best-effort labels). Inner keys are OPTIONAL + nil-tolerant — this is
   write-only observability, never a decision input."
  [:or
   [:vector :string]
   [:map
    [:deciding-tier {:optional true} [:maybe :keyword]]
    [:kind          {:optional true} [:maybe :keyword]]
    [:verdict       {:optional true} [:maybe :keyword]]
    ;; `:reason` is a STRUCTURED keyword on the cheap tiers but an LLM-supplied
    ;; free-text STRING on the `:llm-verdict` tier — accept either (nil-safe).
    [:reason        {:optional true} [:maybe [:or :keyword :string]]]
    [:detail        {:optional true} [:maybe :string]]
    [:score         {:optional true} [:maybe number?]]
    [:compared      {:optional true}
     [:map
      [:source-uri   {:optional true} [:maybe :string]]
      [:target-uri   {:optional true} [:maybe :string]]
      [:source-label {:optional true} [:maybe :string]]
      [:target-label {:optional true} [:maybe :string]]]]]])

;; =============================================================================
;; Event Schemas
;; =============================================================================

(defschemas events
  {;; -------------------------------------------------------------------------
   ;; Ontology Lifecycle Events
   ;; -------------------------------------------------------------------------

   :ontology/ontology-created
   [:map
    [:ontology-id :uuid]
    [:name :string]
    [:scope ontology-scope]
    [:description {:optional true} :string]
    [:base-uri {:optional true} :string]
    [:created-at :string]]

   ;; -------------------------------------------------------------------------
   ;; Concept Events
   ;; -------------------------------------------------------------------------

   :ontology/concept-created
   [:map
    [:ontology-id :uuid]
    [:concept-id :uuid]
    [:uri :string]                        ;; e.g., "failure:Hallucination"
    [:label :string]
    [:description :string]
    [:scope ontology-scope]
    [:broader {:optional true} [:vector :string]]  ;; Parent URIs
    [:indicators {:optional true} [:vector :string]]  ;; Text patterns
    ;; K2 (ADR-0003) — the DECLARED :kind + canonical :type, stamped from the
    ;; entity-type by canonicalize-drafts. Optional/additive so legacy
    ;; concept-created events validate unchanged. The cross-kind KEEP-guard +
    ;; T5 type-blocking read these off the landed light concept.
    [:kind {:optional true} [:enum "entity" "observation"]]
    [:type {:optional true} :string]
    ;; S04 — representation bundle additions, ALL optional. Existing
    ;; concept-created events validate unchanged. The shipped serializer
    ;; consumes only the structured shapes — `:label`/`:description`
    ;; remain the back-compat single-value path.
    ;;
    ;; Language-tagged multi-labels: vector of {:value :string :lang :string}
    ;; entries. Same shape applies to multi-comments.
    [:labels   {:optional true} [:vector [:map [:value :string] [:lang :string]]]]
    [:comments {:optional true} [:vector [:map [:value :string] [:lang :string]]]]
    ;; Annotations: comment (rdfs:comment — distinct from skos:definition);
    ;; see-also (vector of URIs); is-defined-by (single URI);
    ;; model-guidance (LLM-facing usage hint).
    [:comment        {:optional true} :string]
    [:see-also       {:optional true} [:vector :string]]
    [:is-defined-by  {:optional true} :string]
    [:model-guidance {:optional true} :string]
    ;; Datatyped + quantity attributes. Each value may be a bare value,
    ;; the S04 `{:value :datatype}` typed shape, OR the S05
    ;; `{:value :unit (:datatype?)}` quantity shape (unit is a string;
    ;; datatype is optional and rides through to the QUDT
    ;; numericValue literal when present). Map-of keyword :any keeps
    ;; the bare-value back-compat path open; the projection +
    ;; serializer branch on shape — presence of :unit triggers the
    ;; QUDT export branch, presence of :datatype alone (no :unit)
    ;; triggers the typed-literal branch, otherwise plain literal.
    [:attributes     {:optional true} [:map-of :keyword :any]]
    [:minting-revision-id {:optional true} :uuid]
    ;; MERGE(sweep-6): ADDITIVE UNION — main's field(s) and ours were
    ;; inserted at the same point in the same map. Neither replaces the other.
    [:provenance {:optional true}
     [:map
      [:kind [:enum :human-authored :agent-authored :source-extracted :imported :system-static]]
      [:source-reference {:optional true} :string]
      [:created-by {:optional true} :string]
      [:trace-id {:optional true} :uuid]]]
    [:created-at :string]]

   :ontology/concept-updated
   [:map
    [:update-id :uuid]
    [:ontology-id :uuid]
    [:concept-id :uuid]
    [:changes
     [:map
      [:label {:optional true} :string]
      [:description {:optional true} :string]
      [:broader {:optional true} [:vector :string]]
      [:indicators {:optional true} [:vector :string]]
      [:attributes {:optional true} [:map-of :keyword :any]]]]
    [:updated-at :string]]

   ;; S04 — Ontology-level metadata for the export header.
   ;; Per-ontology-id, NOT per-concept. All annotation fields optional;
   ;; the projection retains only the supplied fields so the serializer
   ;; never emits empty-string artefacts (the "defaulted-empty" failure
   ;; mode).
   :ontology/ontology-metadata-recorded
   [:map
    [:ontology-id :uuid]
    [:title       {:optional true} :string]
    [:version     {:optional true} :string]
    [:license     {:optional true} :string]
    [:creator     {:optional true} :string]
    [:recorded-at :string]]

   ;; S14 — ORSD spec recorded for an ontology-id. Mirrors the
   ;; descriptions-event pattern: append-only, projection holds
   ;; :current + :history per ontology-id, every revision is
   ;; retrievable. `:body` is the closed-map ontology-spec-body —
   ;; the event-store's append-time validator rejects unknown
   ;; keys here too (defense in depth: the command-processor's
   ;; pre-handler gate is the primary catch).
   :ontology/ontology-spec-recorded
   [:map
    [:ontology-id :uuid]
    [:body        ontology-spec-body]
    [:recorded-at :string]]

   ;; IK-1 — a Model-spec revision recorded for one (ontology, source).
   ;; Append-only: the projection holds :current + the full chronological
   ;; :history per (ontology-id, source-id), so a later pass reads the
   ;; contract a concept was minted under from the store instead of
   ;; re-running the Model. `:body` is the closed-map
   ;; `model-spec-revision-body` (the event-store's append-time validator
   ;; rejects unknown top-level keys here too — defense in depth behind the
   ;; command-processor's pre-handler gate). `:entity-types-truncated` is
   ;; the count of entity-type entries DROPPED by the defensive cap,
   ;; present ONLY when the cap fired (honest surface, never silent).
   :ontology/model-spec-recorded
   [:map
    [:ontology-id            :uuid]
    [:source-id              :string]
    [:body                   model-spec-revision-body]
    [:entity-types-truncated {:optional true} :int]
    [:recorded-at            :string]]

   ;; REF-1 — ONE source was REFUSED, under exactly one of the four sibling
   ;; reasons. Append-only; the source-refusals projection holds the
   ;; chronological refusal log per ontology-id, so a source that died is
   ;; explainable FROM EVENTS ALONE (the reason, the deciding evidence and how
   ;; many re-asks the Model was given) without re-running the build or
   ;; reconstructing the cause from the sheet layer's node-execution events.
   ;; `:reask-count` is the re-asks SPENT before the refusal became terminal —
   ;; 'how many chances did the Model get' as a measured number, not a guess.
   :ontology/source-refused
   [:map
    [:ontology-id :uuid]
    [:source-id   :string]
    [:run-id      {:optional true} :uuid]
    [:pass-id     {:optional true} :uuid]
    [:reason      refusal-reason]
    [:evidence    refusal-evidence]
    [:reask-count :int]
    [:refused-at  :string]]

   ;; W1b — persist the per-container SHAPE verdict W1a's exact-stats
   ;; classifier assigned (pure observability; a future forensic reads the
   ;; verdict directly instead of re-inferring it). One event per classified
   ;; container of a MULTI-container source (workbooks / multi-table DBs);
   ;; single-container sources take the early take-cap path and emit none.
   ;; Types are permissive on the medium-variant fields (container-name / col
   ;; keys / roles vary string↔keyword across excel/csv/sql) — this is a
   ;; side-channel record, not a decision input. `:columns-truncated` is the
   ;; count of columns DROPPED by the defensive cap (present only when the cap
   ;; fired — an honest surface, never a silent drop).
   :ontology/container-shape-classified
   [:map
    [:ontology-id       :uuid]
    [:source-type       {:optional true} :any]
    [:source-path       {:optional true} :any]
    [:container-name    {:optional true} :any]
    [:shape             {:optional true} :keyword]
    [:keep?             {:optional true} :boolean]
    [:roles             {:optional true} :any]
    [:bounded-sample?   {:optional true} :boolean]
    [:row-count         {:optional true} :int]
    [:header            {:optional true} [:vector :any]]
    [:stats             {:optional true} [:vector [:map
                                                   [:col           :any]
                                                   [:distinct-ratio :double]
                                                   [:numeric-frac   :double]]]]
    [:columns-truncated {:optional true} :int]
    [:recorded-at       :string]]

   :ontology/relationship-created
   [:map
    [:relationship-id :uuid]
    ;; S06 — `:ontology-id` is OPTIONAL on the schema so legacy events
    ;; (written before S06) still validate; the section-keyed projection's
    ;; handler falls back to the find-where-endpoints-live scan when the
    ;; field is absent. The command-side handler always supplies it on
    ;; new writes — the optionality is a back-compat affordance only.
    [:ontology-id {:optional true} :uuid]
    ;; SWEEP-4 union — main's per-endpoint ontology scoping (cross-
    ;; ontology bridges / DET-120 isolation). Optional: same-ontology
    ;; writers keep using the single :ontology-id.
    [:source-ontology-id {:optional true} :uuid]
    [:target-ontology-id {:optional true} :uuid]
    [:source-uri :string]
    [:target-uri :string]
    [:predicate :string]                  ;; "skos:broader", "skos:related", "owl:causes"
    ;; S06 — named metadata fields, all optional, promoted out of the
    ;; legacy open `:properties` bag (which stays for arbitrary extras
    ;; and is now ALSO serialized).
    [:confidence-class {:optional true} [:enum :extracted :inferred :ambiguous]]
    [:evidence {:optional true} [:vector [:map
                                          [:source :string]
                                          [:quote :string]]]]
    [:valid-from {:optional true} :string]  ;; xsd:dateTime literal
    [:valid-to   {:optional true} :string]  ;; xsd:dateTime literal
    [:superseded-by {:optional true} :uuid] ;; relationship-id of superseding edge
    [:properties {:optional true} [:map-of :keyword :any]]
    ;; MERGE(sweep-6): ADDITIVE UNION — main's field(s) and ours were
    ;; inserted at the same point in the same map. Neither replaces the other.
    [:metadata {:optional true}
     [:map
      [:source-reference {:optional true} :string]
      [:trace-id {:optional true} :uuid]]]
    [:created-at :string]]

   ;; -------------------------------------------------------------------------
   ;; Tree Profile Events
   ;; -------------------------------------------------------------------------

   :ontology/tree-strength-recorded
   [:map
    [:tree-id :uuid]
    [:pattern-uri :string]                ;; e.g., "success:MultiSourceGathering"
    [:confidence :double]
    [:evidence-trace-ids [:vector :uuid]]
    [:avg-score :double]
    [:recorded-at :string]
    ;; Domain-agnostic rich context fields for self-learning
    [:context-conditions {:optional true} [:map-of :keyword :any]]
    [:state-conditions {:optional true} [:map-of :keyword :any]]  ;; backward compat
    [:action-taken {:optional true} [:map
                                     [:type {:optional true} :string]
                                     [:target {:optional true} :any]
                                     [:reason {:optional true} :string]]]
    [:domain-type {:optional true} :string]
    [:expected-outcome {:optional true} :string]]

   :ontology/tree-weakness-recorded
   [:map
    [:tree-id :uuid]
    [:failure-uri :string]                ;; e.g., "failure:Hallucination"
    [:subtype-uri {:optional true} :string]
    [:frequency :double]
    [:severity severity-level]
    [:triggers [:vector :string]]
    [:evidence-trace-ids [:vector :uuid]]
    [:recorded-at :string]
    ;; Domain-agnostic rich context fields for self-learning
    [:failure-context {:optional true} [:map-of :keyword :any]]
    [:failure-conditions {:optional true} [:map-of :keyword :any]]  ;; backward compat
    [:attempted-action {:optional true} [:map
                                         [:type {:optional true} :string]
                                         [:target {:optional true} :any]
                                         [:reason {:optional true} :string]]]
    [:domain-type {:optional true} :string]]

   :ontology/tree-problem-mapping-created
   [:map
    [:tree-id :uuid]
    [:problem-uri :string]                ;; e.g., "problem:Classification"
    [:success-rate :double]
    [:execution-count :int]
    [:recorded-at :string]]

   :ontology/tree-problem-mapping-updated
   [:map
    [:tree-id :uuid]
    [:problem-uri :string]
    [:success-rate :double]
    [:execution-count :int]
    [:updated-at :string]]

   ;; -------------------------------------------------------------------------
   ;; Learned Rules Events (Self-Learning)
   ;; -------------------------------------------------------------------------

   :ontology/learned-rule-extracted
   [:map
    [:rule-id :uuid]
    [:tree-id :uuid]
    [:rule [:map
            [:condition [:map-of :keyword :any]]
            [:action [:map-of :keyword :any]]
            [:confidence :double]
            [:success-rate :double]
            [:evidence-episodes [:vector :uuid]]]]
    [:problem-type :string]
    [:domain-type {:optional true} :string]
    [:extracted-at :string]]

   :ontology/domain-knowledge-added
   [:map
    [:knowledge-id :uuid]
    [:tree-id :uuid]
    [:node-id {:optional true} :uuid]
    [:description :string]
    [:based-on-failure-traces [:vector :uuid]]
    [:impact-score {:optional true} :double]
    [:added-at :string]]

   ;; -------------------------------------------------------------------------
   ;; C-2 Living Description Events
   ;; -------------------------------------------------------------------------
   ;; Three event types — one per granularity. Each carries the same
   ;; description-body (capabilities, strengths, weaknesses, etc.) but uses
   ;; a granularity-specific target-id type (keyword for node-type,
   ;; [sheet-id node-id] tuple for node-instance, string-hash for tree-fingerprint).
   ;; Append-only; the read-model maintains "current" + "history" per target.

   :ontology/node-type-description-updated
   [:map
    [:target-type [:= :node-type]]
    [:target-id :keyword]                  ;; e.g. :llm, :map-each
    [:body description-body]
    [:model-provenance {:optional true} [:maybe [:map
                                                 [:trace-id :uuid]
                                                 [:model :string]
                                                 [:usage [:map-of :keyword :int]]]]]
    [:recorded-at :string]]

   :ontology/node-instance-description-updated
   [:map
    [:target-type [:= :node-instance]]
    [:target-id node-instance-target]      ;; [sheet-id node-id]
    [:body description-body]
    [:model-provenance {:optional true} [:maybe [:map
                                                 [:trace-id :uuid]
                                                 [:model :string]
                                                 [:usage [:map-of :keyword :int]]]]]
    [:recorded-at :string]]

   :ontology/tree-description-updated
   [:map
    ;; C-Loop-1: `:tree-class` joins `:tree-fingerprint` as a valid
    ;; target-type. Tree-class descriptions are the substrate R-Inject's
    ;; classifier reads — one per assigned tree-class — and are the
    ;; consolidator's update target on the Living Description loop.
    ;; Tree-fingerprint descriptions stay for per-shape cross-sheet
    ;; metrics; they no longer drive R-Inject's prepend.
    [:target-type [:enum :tree-fingerprint :tree-class]]
    ;; Either a SHA hash of canonical tree-raw (production fingerprinting)
    ;; OR a task-class UUID (matches the seed_principles.clj task-class
    ;; identity that C-1 already uses). Both are stable abstract keys the
    ;; model retrieves descriptions against.
    [:target-id [:or :string :uuid]]
    [:body description-body]
    [:model-provenance {:optional true} [:maybe [:map
                                                 [:trace-id :uuid]
                                                 [:model :string]
                                                 [:usage [:map-of :keyword :int]]]]]
    [:recorded-at :string]]

   ;; -------------------------------------------------------------------------
   ;; C-2c-1 — Auto-classifier event
   ;; -------------------------------------------------------------------------
   ;;
   ;; When the C-2c auto-classifier assigns a tree-class to a repl-researcher
   ;; node at first-tick (and dispatches :ontology/assign-task-class), the
   ;; defcommand handler emits this event. The body carries the full
   ;; decision audit trail so downstream consumers can:
   ;;   - replay classifications when the classifier improves
   ;;   - dashboard low-confidence routes
   ;;   - retroactively re-classify when the corpus grows
   ;;
   ;; :was-fresh-mint? distinguishes a confident-match (false; :assigned-tree-id
   ;; matched a corpus entry above threshold) from a novel-task mint (true;
   ;; :assigned-tree-id is a fresh UUID because no candidate passed threshold).

   :ontology/task-classified
   [:map
    [:source-sheet-id   :uuid]
    [:source-tick-id    :uuid]
    [:source-node-id    :uuid]
    [:assigned-tree-id  :uuid]
    [:confidence        [:and number? [:>= 0.0] [:<= 1.0]]]
    [:top-candidates    [:vector :map]]
    [:reasoning         :string]
    [:classified-at     :string]
    [:was-fresh-mint?   :boolean]
    ;; C-2d-2: when the walk-down classifier descends from an abstract
    ;; parent OR fresh-mints under a matched ancestor, the parent's
    ;; tree-id is carried here so the concept-graph projector can wire
    ;; the new tree-class as a child of the parent.
    [:parent-tree-id    {:optional true} [:or :uuid :string]]
    ;; R01: true when the LLM reranker failed (workflow error, JSON
    ;; parse error, all entries dropped, or thrown exception) and the
    ;; classifier saw the pure-ColBERT fallback ordering with no
    ;; :fitness-score / :reasoning. The :assigned-tree-id in this case
    ;; is fresh-mint at root via the not-matched path — but driven by
    ;; reranker failure, not legitimate low confidence. Operators
    ;; monitoring this field can distinguish the two cases.
    [:rerank-failed?    {:optional true} :boolean]
    ;; R05a: optional behavioral-subtree classification result. Each
    ;; entry carries a behavior-id, confidence, optional was-fresh-mint?,
    ;; reasoning, and rerank-source. Populated by R05b's classify-behaviors
    ;; via the wedge; absent on legacy events and on first-tick classify
    ;; calls that opt out of behavioral classification.
    [:behavioral-subtrees {:optional true} [:vector :map]]]

   ;; -------------------------------------------------------------------------
   ;; R05c — Behavioral subtree minting (audit-trail event)
   ;; -------------------------------------------------------------------------
   ;;
   ;; Emitted alongside :ontology/tree-description-updated by the
   ;; :ontology/mint-behavioral-subtree defcommand. Carries provenance
   ;; (agent-minted vs human-authored) so a future C-3 review queue can
   ;; filter on agent-authored content.
   ;;
   ;; :provenance is MANDATORY (no default) — load-bearing for the audit
   ;; trail; mixing the two provenance classes makes the review queue
   ;; meaningless.

   :ontology/behavioral-subtree-minted
   [:map
    [:target-id          :uuid]
    [:name               :string]
    [:parent-behavior    {:optional true} [:or :uuid :string]]
    ;; :harvested (EL-4, ADR 0015) is a DISTINCT provenance so the audit
    ;; trail separates auto-harvested behaviors from human-authored seeds
    ;; and runtime agent-minted behaviors.
    [:provenance         [:enum :agent-minted :human-authored :harvested]]
    [:minted-by-sheet-id {:optional true} :uuid]
    [:minted-by-tick-id  {:optional true} :uuid]
    ;; EL-4: the source :tree-class this behavior was harvested from
    ;; (present only when :provenance :harvested).
    [:harvested-from-tree-class {:optional true} [:or :uuid :string]]
    [:minted-at          :string]]

   ;; -------------------------------------------------------------------------
   ;; Gap-6 — Anti-recency runtime audit events
   ;; -------------------------------------------------------------------------
   ;;
   ;; Emitted by the consolidator's post-LLM validator when a protected
   ;; entry (prior :confidence >= threshold AND :evidence-count >=
   ;; threshold) is at risk in the LLM's output. :anti-recency-rejection
   ;; fires when the entry is missing entirely from the LLM body —
   ;; emission of the new description is blocked. :anti-recency-clamp-
   ;; applied fires when the LLM dropped the entry's confidence by more
   ;; than the configured max — the new body still emits but with the
   ;; clamped confidence value.
   ;;
   ;; Operators can audit these events to see whether the validator is
   ;; intervening (LLM regressions caught) or quiet (LLM compliance).

   :ontology/anti-recency-rejection
   [:map
    [:target-type     [:enum :node-type :node-instance :tree-fingerprint :tree-class]]
    [:target-id       :any]
    [:bucket          [:enum :strengths :weaknesses]]
    [:entry-trait     :string]
    [:prior-confidence number?]
    [:prior-evidence-count :int]
    [:reason          :keyword]
    [:rejected-body   :map]
    [:model-provenance {:optional true} [:maybe [:map
                                                 [:trace-id :uuid]
                                                 [:model :string]
                                                 [:usage [:map-of :keyword :int]]]]]
    [:detected-at     :string]]

   :ontology/anti-recency-clamp-applied
   [:map
    [:target-type     [:enum :node-type :node-instance :tree-fingerprint :tree-class]]
    [:target-id       :any]
    [:bucket          [:enum :strengths :weaknesses]]
    [:entry-trait     :string]
    [:prior-confidence number?]
    [:llm-confidence  number?]
    [:clamped-confidence number?]
    [:reason          :keyword]
    [:detected-at     :string]]

   ;; -------------------------------------------------------------------------
   ;; C-2a-3a — Consolidation trigger events
   ;; -------------------------------------------------------------------------
   ;;
   ;; The Living Description loop fires an :ontology/consolidation-requested
   ;; event when a target has accumulated enough new evidence (default 10
   ;; events) since its last consolidation, OR on-demand via the manual
   ;; REPL command path. The consolidator processor (C-2a-3b) subscribes to
   ;; this event and runs the LLM reflection step.

   :ontology/consolidation-requested
   [:map
    [:target-type [:enum :node-type :node-instance :tree-fingerprint :tree-class]]
    ;; Granularity-specific target-id shape (mirrors the description events):
    ;; - :node-type → keyword (e.g. :llm)
    ;; - :node-instance → [sheet-id node-id] tuple of UUIDs
    ;; - :tree-fingerprint → string OR UUID (production hash or task-class UUID)
    ;; - :tree-class → UUID of an assigned tree-class (the substrate
    ;;   R-Inject's classifier reads via get-description)
    [:target-id [:or :keyword [:tuple :uuid :uuid] :string :uuid]]
    [:on-demand? :boolean]
    [:requested-at :string]]

   :ontology/consolidation-threshold-set
   [:map
    [:target-type [:enum :node-type :node-instance :tree-fingerprint :tree-class]]
    [:threshold :int]
    [:set-at :string]]

   ;; Gap-1: system-level opt-in to the Living Description loop. Gates the
   ;; WRITING side — consolidator activity, threshold-tracking event
   ;; emission, per-event evaluator runtime (judges). Default off when no
   ;; event has been emitted. Forward-compatible for C-3 judge-feedback
   ;; integration and C-Loop-2 minting affordance.
   :ontology/living-description-enabled-set
   [:map
    [:enabled? :boolean]
    [:set-at :string]]

   :ontology/consolidation-budget-set
   [:map
    [:target-type [:enum :node-type :node-instance :tree-fingerprint :tree-class]]
    [:budget :int]
    [:set-at :string]]

   ;; -------------------------------------------------------------------------
   ;; C-2b-1 — Re-index config event
   ;; -------------------------------------------------------------------------
   ;;
   ;; Global re-index configuration for the ColBERT description corpus
   ;; (NOT per-target-type — re-indexing operates over the whole corpus).
   ;; The hybrid threshold-OR-timer trigger from the C-2b sub-grill's
   ;; Decision 2: fire on EITHER N events accumulated OR T minutes
   ;; elapsed since last rebuild, whichever first.

   :ontology/reindex-config-set
   [:map
    [:reindex-threshold-events :int]
    [:reindex-timer-minutes :int]
    [:set-at :string]]

   ;; -------------------------------------------------------------------------
   ;; Node-Level Learning Events
   ;; -------------------------------------------------------------------------

   :ontology/node-pattern-learned
   [:map
    [:node-id :uuid]
    [:sheet-id :uuid]
    [:node-type node-type]
    [:pattern-type pattern-type]
    [:effective? :boolean]
    [:pattern-description :string]
    [:metrics [:map
               [:success-rate {:optional true} :double]
               [:avg-score {:optional true} :double]
               [:failure-rate {:optional true} :double]]]
    [:evidence-trace-ids [:vector :uuid]]
    [:learned-at :string]]

   ;; -------------------------------------------------------------------------
   ;; Discovery Events
   ;; -------------------------------------------------------------------------

   :ontology/failure-subtype-discovered
   [:map
    [:discovery-id :uuid]
    [:parent-uri :string]                 ;; Existing broader concept
    [:proposed-uri :string]
    [:label :string]
    [:description :string]
    [:evidence-count :int]
    [:discovered-at :string]
    [:status [:enum :proposed :approved :rejected]]]

   ;; -------------------------------------------------------------------------
   ;; Embedding Events (Phase 4)
   ;; -------------------------------------------------------------------------

   :ontology/embedding-model-configured
   [:map
    [:ontology-id :uuid]
    [:scope [:enum :failure :success :problem :node-type :custom :all]]
    [:model-id :string]                   ;; "sentence-transformers/all-MiniLM-L6-v2"
    [:dimensions :int]                    ;; 384
    [:configured-at :string]]

   :ontology/concept-embedded
   [:map
    [:uri :string]                        ;; "failure:Hallucination" or "onet:11-1011.00"
    [:ontology-id {:optional true} :uuid] ;; Links to evolutionary ontology
    [:concept-id {:optional true} :uuid]  ;; Legacy individual concept ID
    [:text-embedded :string]              ;; Source text that was embedded
    [:field-source :string]               ;; "label+description" or "triggers"
    [:embedding [:vector :double]]        ;; 384-dim vector (MUST be :double, not Float)
    [:model-id :string]
    [:embedded-at :string]]

   :ontology/tree-profile-embedded
   [:map
    [:tree-id :uuid]
    [:text-embedded :string]              ;; Serialized profile summary
    [:embedding [:vector :double]]
    [:model-id :string]
    [:embedded-at :string]]

   :ontology/evaluation-embedded
   [:map
    [:trace-id :uuid]
    [:dimension :string]                  ;; "Grounding", "Reasoning", etc.
    [:feedback :string]                   ;; Original feedback text
    [:embedding [:vector :double]]
    [:failure-uri {:optional true} :string]  ;; Classified failure
    [:model-id :string]
    [:embedded-at :string]]

   ;; -------------------------------------------------------------------------
   ;; Site Registry Events (Generic Site Pattern Learning)
   ;; -------------------------------------------------------------------------

   :site/registered
   [:map
    [:site-id :uuid]
    [:domain :string]                     ;; "redfin.com"
    [:display-name :string]               ;; "Redfin"
    [:category [:enum :corporate :peer-to-peer :aggregator :local]]
    [:discovered-via [:enum :manual :web-search :referral]]
    [:url-pattern {:optional true} :string]  ;; "https://www.{domain}/{location}/rentals/"
    [:requires-headed {:optional true} :boolean]
    [:known-challenges {:optional true} [:vector :string]]  ;; ["press-hold", "popup"]
    [:notes {:optional true} :string]
    [:registered-at :string]]

   :site/trust-updated
   [:map
    [:site-id :uuid]
    [:domain :string]
    [:trust-score :double]                ;; 0.0-1.0
    [:extraction-count :int]              ;; How many successful extractions
    [:last-success-at {:optional true} :string]
    [:last-failure-at {:optional true} :string]
    [:updated-at :string]]

   :site/pattern-learned
   [:map
    [:site-id :uuid]
    [:domain :string]
    [:pattern-type [:enum :navigation :search :extraction :bot-bypass :pagination]]
    [:pattern-data [:map-of :keyword :any]]  ;; Site-specific tactics
    [:confidence :double]
    [:learned-at :string]]

   ;; -------------------------------------------------------------------------
   ;; S10 — Lint registry + EDN-SHACL interpreter events
   ;; -------------------------------------------------------------------------
   ;;
   ;; A unified validation layer built on the b' grill decision (EDN-SHACL
   ;; bridge): shapes are SHACL-shaped EDN, source-of-truth, Malli-validated
   ;; at registration, interpreted in-JVM, exportable as real SHACL TTL
   ;; (S11). The phase-1 interpreter subset supported by S10:
   ;;   :target-class, :property [:path :min-count :max-count :not], :code,
   ;;   :severity, :message, :deactivated.
   ;; Each violation surfaces as one :ontology/lint-violation event, each
   ;; deactivated shape surfaces as one :ontology/lint-shape-skipped event.
   ;; The validation-report read-model projects current+history per
   ;; ontology-id and shape-id.
   ;;
   ;; :code escape-hatch is supported two ways at registration:
   ;;   - in-process shape with a literal fn under :code (NOT persisted to
   ;;     the event-store because fns aren't EDN-serializable)
   ;;   - persisted shape with a fully-qualified symbol under :code-symbol
   ;;     that requiring-resolve loads at run-time
   ;; The shape-body event field stores the shape sans :code (the symbol
   ;; path is the canonical persisted form).

   :ontology/shape-registered
   [:map
    [:ontology-id   :uuid]
    [:shape-id      :keyword]
    [:shape-body    :map]            ;; the EDN shape (without :code fn)
    [:code-symbol   {:optional true} :symbol]
    [:registered-at :string]]

   :ontology/lint-violation
   [:map
    [:violation-id   :uuid]
    [:ontology-id    :uuid]
    [:shape-id       :keyword]
    [:severity       [:enum :info :warning :violation]]
    [:message        :string]
    [:offending-uri  :string]
    ;; S10 reasons: :min-count-violated :max-count-violated
    ;;              :not-constraint-violated :code-predicate-rejected
    ;; S11 adds :qualified-min-count-violated (qualified-value-shape).
    ;; The 8 new built-in lints REUSE :code-predicate-rejected since
    ;; they're :code-shape implementations — the lint-specific shape-id
    ;; carries the distinguishing identity (e.g. :ontology.lint/disjointness-violation).
    [:reason         [:enum :min-count-violated :max-count-violated
                      :not-constraint-violated :code-predicate-rejected
                      :qualified-min-count-violated]]
    [:detail         :string]
    [:run-id         :uuid]
    [:detected-at    :string]]

   :ontology/lint-shape-skipped
   [:map
    [:skip-id        :uuid]
    [:ontology-id    :uuid]
    [:shape-id       :keyword]
    [:reason         [:enum :deactivated]]
    [:run-id         :uuid]
    [:detected-at    :string]]

   ;; -------------------------------------------------------------------------
   ;; S07 — Axioms-as-data events (formality ceiling: data + lint inputs +
   ;; traversal hints, NEVER an inference engine)
   ;; -------------------------------------------------------------------------
   ;;
   ;; Four axiom families, each as a SEPARATE event type, projected into a
   ;; per-ontology axiom view, consumed by lints (S11) and BFS traversal
   ;; (transitive-only? mode), exported as proper OWL.
   ;;
   ;; CRITICAL non-goal: the projection NEVER auto-reclassifies a concept,
   ;; NEVER auto-emits inconsistency events, NEVER silently dedups. A
   ;; concept asserted under two later-disjoint classes RETAINS both
   ;; assertions in its broader set; the disjointness axiom is recorded
   ;; in parallel as data. The lint slice catches it AT VALIDATION TIME.

   ;; (1) Disjointness sets — "these sibling classes are mutually disjoint".
   ;; The projection treats this symmetrically: each URI in the set maps
   ;; to the OTHER URIs. Minimum 2 URIs (singleton 'disjointness' is
   ;; meaningless — schema-rejected at the command-processor's pre-handler
   ;; gate).
   :ontology/disjointness-asserted
   [:map
    [:ontology-id :uuid]
    [:class-uris  [:and [:vector :string] [:fn {:error/message "need at least 2 class-uris"}
                                           #(>= (count %) 2)]]]
    [:asserted-at :string]]

   ;; (2) Property characteristics — functional / transitive / symmetric /
   ;; inverse-of. The :characteristic vector may be empty when the only
   ;; declaration is inverse-of (a paired predicate with no scalar flag).
   ;; :inverse-of carries the OTHER predicate; the projection records the
   ;; pairing in both directions.
   :ontology/property-characteristic-asserted
   [:map
    [:ontology-id    :uuid]
    [:predicate      :string]
    [:characteristic [:vector [:enum :functional :transitive :symmetric]]]
    [:inverse-of     {:optional true} :string]
    [:asserted-at    :string]]

   ;; (3) Property hierarchies — rdfs:subPropertyOf. The sub is the more
   ;; specific predicate; the super is the broader predicate (e.g.
   ;; hasMother sub-property-of hasParent).
   :ontology/sub-property-asserted
   [:map
    [:ontology-id     :uuid]
    [:sub-predicate   :string]
    [:super-predicate :string]
    [:asserted-at     :string]]

   ;; (3b) EB6 MINT — class subsumption (rdfs:subClassOf). The sub-class is
   ;; the more specific class; the super-class is the broader class. Mirrors
   ;; sub-property exactly. Closes the EB3 `:sub-class` candidate's previously
   ;; pathless silent drop.
   :ontology/sub-class-asserted
   [:map
    [:ontology-id :uuid]
    [:sub-class   :string]
    [:super-class :string]
    [:asserted-at :string]]

   ;; (4) Chain definitions — P∘Q→R rules. Stored as DEFINITIONS now;
   ;; query-time synthesis arrives in a later NEXT-tail slice. The chain
   ;; is a vector of predicates; the derived predicate is the rule head.
   :ontology/chain-axiom-asserted
   [:map
    [:ontology-id        :uuid]
    [:chain              [:and [:vector :string] [:fn {:error/message "chain needs at least 2 predicates"}
                                                  #(>= (count %) 2)]]]
    [:derived-predicate  :string]
    [:asserted-at        :string]]

   ;; -------------------------------------------------------------------------
   ;; S03 — Alignment-section registry events
   ;; -------------------------------------------------------------------------
   ;;
   ;; The registry records which alignment sections serve which primary
   ;; sections. Queries scoped to a primary auto-widen through the
   ;; registry: graph BFS + embedding + ColBERT-index expansion include
   ;; the registered alignment sections (the S02 multi-section widening
   ;; mechanism takes the EXPANDED ontology-id list and does the rest).
   ;;
   ;; Shape decisions (from the S03 prototype):
   ;;   - SINGLE-HOP widening. Registering P->A1 and A1->A2 widens P to
   ;;     {P, A1} (NOT {P, A1, A2}). Consumers wanting chain reach must
   ;;     register that chain explicitly.
   ;;   - CYCLE-TOLERANT registration. Registering P->A1 and A1->P is
   ;;     accepted (no error at registration time); widening terminates
   ;;     and dedupes via set semantics.
   ;;   - Registry projection state shape: {primary-id #{alignment-id ...}}
   ;;     plus a chronological history vector per primary for audit.

   :ontology/alignment-section-registered
   [:map
    [:primary-ontology-id   :uuid]
    [:alignment-ontology-id :uuid]
    [:registered-at         :string]]

   :ontology/alignment-section-deregistered
   [:map
    [:primary-ontology-id   :uuid]
    [:alignment-ontology-id :uuid]
    [:deregistered-at       :string]]

   ;; -------------------------------------------------------------------------
   ;; S08 — Equivalence events with :kind discriminator
   ;; -------------------------------------------------------------------------
   ;;
   ;; A dedicated equivalence event carrying a kind discriminator. The
   ;; kind is REQUIRED — no default — because the three OWL equivalence
   ;; predicates are NOT interchangeable:
   ;;
   ;;   :same-as             → owl:sameAs            (individuals only)
   ;;   :equivalent-class    → owl:equivalentClass   (classes only)
   ;;   :equivalent-property → owl:equivalentProperty (properties only)
   ;;
   ;; CRITICAL semantic note (course-verified, grill round 2): owl:sameAs
   ;; on classes silently MERGES property assertions across the
   ;; equivalence in downstream OWL DL reasoners — an inheritance-merging
   ;; hazard. The discriminator exists to PREVENT a class-level
   ;; equivalence from being expressed as sameAs.
   ;;
   ;; Tagging: the event tags to the ALIGNMENT section's :ontology-id —
   ;; the endpoints live in OTHER sections, but the equivalence itself
   ;; belongs to the alignment. The primary sections' event streams stay
   ;; clean (no equivalence events leak in under their tags). The S08
   ;; prototype's Path B verdict: the equivalence rides as a per-edge
   ;; record in a section-keyed :ontology/equivalences projection — NOT
   ;; as a proxy-concept in the alignment section (that path corrupts the
   ;; URI-keyed concept projection via last-write-wins collapse).
   ;; Slice I — ROOT-TRACEABLE observability. `:deciding-tier` (the cascade tier
   ;; that closed the merge) and a STRUCTURED `:evidence` map make the merge
   ;; explainable FROM THE STORE ALONE (no concept replay). Both ADDITIVE +
   ;; OPTIONAL so pre-Slice-I events (no tier; `:evidence` a bare string vector)
   ;; and the S08 ttl_ingest path (neither key) stay valid — `:evidence` is an
   ;; `:or` of the legacy vector and the structured map.
   :ontology/equivalence-recorded
   [:map
    [:equivalence-id :uuid]
    [:ontology-id    :uuid]    ;; alignment section the event tags to
    [:source-uri     :string]
    [:target-uri     :string]
    [:kind           [:enum :same-as :equivalent-class :equivalent-property]]
    [:deciding-tier  {:optional true} [:maybe :keyword]]
    [:evidence       {:optional true} equivalence-evidence]
    [:recorded-at    :string]]

   ;; -------------------------------------------------------------------------
   ;; SL-B2 (ADR-0005) — RESOLVE-then-COMMIT window watermark
   ;; -------------------------------------------------------------------------
   ;;
   ;; The durable committed-window watermark for the WINDOWED
   ;; resolve-then-commit accretion path. Each window that has fully committed
   ;; (landed its concept slice + recorded its equivalences) emits ONE of these,
   ;; keyed by a deterministic `:run-key` (a content digest of the granted scope
   ;; + the uri-sorted draft set). On re-entry the `reconcile-watermark`
   ;; projection folds these so already-committed windows are SKIPPED (resume at
   ;; the next window; a window is never double-committed). `:window-index` is the
   ;; 0-based window ordinal; the terminal RELATIONSHIP/V18 commit records the
   ;; sentinel index `:window-count` (== the number of concept windows).
   :ontology/reconcile-window-committed
   [:map
    [:ontology-id  :uuid]
    [:run-key      :string]
    [:window-index :int]
    [:window-count :int]
    ;; Slice I — per-window sizing counts (additive + optional so pre-Slice-I
    ;; watermark events stay valid).
    [:concept-count     {:optional true} :int]
    [:equivalence-count {:optional true} :int]
    [:committed-at :string]]

   ;; -------------------------------------------------------------------------
   ;; Slice I — phase-boundary observability marker
   ;; -------------------------------------------------------------------------
   ;;
   ;; A paired (`:started` then `:completed`) timestamped marker around a
   ;; long-running deterministic build phase (embed / late-interaction index
   ;; create / container profiling) so a forensic can bound each phase's
   ;; wall-clock cost FROM THE STORE ALONE. Pure observability.
   :ontology/phase-marker
   [:map
    [:ontology-id :uuid]
    [:phase       :keyword]                 ;; :embed / :index / :container-profiling
    [:state       [:enum :started :completed]]
    [:label       {:optional true} [:maybe :string]]
    [:at          :string]]

   ;; -------------------------------------------------------------------------
   ;; S12 — Dedup cascade verdict events
   ;; -------------------------------------------------------------------------
   ;;
   ;; Two write-only events emitted by the dedup cascade:
   ;;
   ;; 1. :ontology/dedup-distinct-recorded — the cascade decided two
   ;;    candidate URIs are DISTINCT. The :tier records which cascade
   ;;    tier produced the verdict; the :reason carries the structured
   ;;    reason (:number-difference / :negation-difference /
   ;;    :disjointness-guard / :type-mismatch / :below-band / :entity /
   ;;    LLM-supplied keywords). The :evidence is the cascade's detail
   ;;    string (number tokens, polarity-flip, JW score, etc.) — useful
   ;;    for the co-occurrence trail without forcing the consumer to
   ;;    re-derive it.
   ;; 2. :ontology/concept-pair-co-occurrence — write-only stream of pairs
   ;;    the cascade considered (the C1 co-occurrence trail). Context-
   ;;    aware disambiguation activates in a later slice once data
   ;;    accumulates. Shape carries the sorted-pair set, the
   ;;    :context-source (the tier that closed the verdict), and the
   ;;    :verdict (:merge / :distinct / :skip / :requires-review).
   :ontology/dedup-distinct-recorded
   [:map
    [:ontology-id :uuid]      ;; section the candidates were drawn from
    [:source-uri  :string]
    [:target-uri  :string]
    [:tier        :keyword]   ;; which cascade tier produced the verdict
    [:reason      :keyword]   ;; structured reason (see comment above)
    [:evidence    {:optional true} :string]
    [:recorded-at :string]]

   :ontology/concept-pair-co-occurrence
   [:map
    [:ontology-id    :uuid]
    [:source-uri     :string]
    [:target-uri     :string]
    [:context-source :keyword] ;; the tier that closed the verdict
    [:verdict        [:enum :merge :distinct :skip :requires-review]]
    [:recorded-at    :string]]

   ;; -------------------------------------------------------------------------
   ;; S13 — Evidence Tier-1 (deterministic, always-on)
   ;; -------------------------------------------------------------------------
   ;;
   ;; Two event types ride the compare-to-existing path (S12's cascade)
   ;; for free:
   ;;
   ;; 1. :ontology/concept-evidence-aggregated — emitted by
   ;;    `run-dedup-cascade` for EACH side of the candidate pair on
   ;;    every invocation. Mechanism-level functionality, NOT R-Inject-
   ;;    gated. Carries the per-URI tier-contributions tally, the
   ;;    sources-count, the dedup-decisions-count, and the
   ;;    deterministic evidence-score computed from those aggregates.
   ;;
   ;; 2. :ontology/concept-contradiction-recorded — emitted by
   ;;    `record-concept-contradiction` when the builder detects a
   ;;    field-value conflict. Carries BOTH existing + incoming values
   ;;    AND BOTH source-refs. The contradiction is visible and
   ;;    queryable as a marker — the stored field value is NEVER
   ;;    silently overwritten (the slice's load-bearing failure mode
   ;;    under test).
   :ontology/concept-evidence-aggregated
   [:map
    [:ontology-id           :uuid]
    [:concept-uri           :string]
    ;; ME-3 — the event is now emitted ONCE per concept (an accumulated
    ;; rollup over all its cascade comparisons), not per-pair. :tier /
    ;; :verdict are per-comparison scalars that do not apply to a rollup, so
    ;; they are OPTIONAL. The projection (concept-evidence*) never read them.
    [:tier                  {:optional true} :keyword]
    [:verdict               {:optional true} [:enum :merge :distinct :skip :requires-review]]
    ;; Cumulative tier counts. Map from tier-keyword → count.
    [:tier-contributions    [:map-of :keyword :int]]
    [:sources-count         :int]
    [:dedup-decisions-count :int]
    ;; Deterministic score in [0.0, 1.0].
    [:evidence-score        :double]
    [:computed-at           :string]]

   :ontology/concept-contradiction-recorded
   [:map
    [:ontology-id     :uuid]
    [:concept-uri     :string]
    [:field           :keyword] ;; :label / :description / :comment / ...
    [:existing-value  [:or :string :int :double :boolean :keyword]]
    [:incoming-value  [:or :string :int :double :boolean :keyword]]
    [:existing-source :string]
    [:incoming-source :string]
    [:recorded-at     :string]]

   ;; -------------------------------------------------------------------------
   ;; S15 — Competency-question evaluation events
   ;; -------------------------------------------------------------------------
   ;;
   ;; The CQ runner produces one :ontology/cq-evaluated event per CQ
   ;; per run. The event records the three-layer verdict
   ;; (:pass / :fail / :unknown) — the unknown verdict is a REAL outcome,
   ;; not a fallback. The judge layer (Layer 2 or 3) is recorded via
   ;; :judged-by? = true so the projection can derive deterministic vs
   ;; judge-based ratios.
   ;;
   ;; The graph-health metric is DERIVED from these events — pass-rate
   ;; AND unknown-rate are surfaced as separate first-class signals
   ;; (NOT folded into fail-rate).
   :ontology/cq-evaluated
   [:map
    [:ontology-id   :uuid]
    [:cq-index      :int]
    [:cq-text       :string]
    [:verdict       [:enum :pass :fail :unknown]]
    [:reasoning     :string]
    [:evidence-uris [:vector :string]]
    [:judged-by?    :boolean]
    ;; The routing layer the runner used to decide the verdict.
    [:layer         [:enum :layer-1-structural :layer-2-semantic-exists :layer-3-explicit-unknown]]
    ;; :gaps surfaces the SPECIFIC kind of fact the judge said was
    ;; missing when verdict is :unknown — actionable for the next grow
    ;; cycle (binding round-3 explicit-unknown posture).
    [:gaps          {:optional true} [:vector :string]]
    [:evaluated-at  :string]]

   ;; EV-4 — canonical Evolution run and its producer-owned Source passes.
   :ontology/evolution-run-started
   [:map
    [:run-id :uuid]
    [:ontology-id :uuid]
    [:goal :string]
    [:sources [:vector registered-source]]
    [:lifecycle [:enum :running]]
    [:budget evolution-budget]
    [:max-container-extraction-attempts :int]
    [:retrieval-profile evolution-retrieval-profile]
    [:mandatory-stages [:set evolution-stage]]
    [:question-producer-policy-id :string]
    [:question-producer-policy-version :string]
    [:started-at :string]]

   :ontology/fragmentation-finding-recorded
   [:map {:closed true}
    [:event/type [:= :ontology/fragmentation-finding-recorded]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:finding-id :uuid]
    [:run-id :uuid]
    [:identity-scheme
     [:map {:closed true}
      [:entity-type :string]
      [:key-fields [:vector :string]]]]
    [:confidence [:enum :suspected :confirmed]]
    [:evidence
     [:map {:closed true}
      [:kind [:enum :cross-scheme-identity-collision]]
      [:canonical-key :string]]]
    [:detected-at :string]]

   :ontology/competency-question-derived
   [:map {:closed true}
    [:event/type [:= :ontology/competency-question-derived]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:question-id :uuid]
    [:run-id :uuid]
    [:ontology-id :uuid]
    [:ordinal :int]
    [:question :string]
    [:verdict [:maybe [:enum :pass :fail :unknown]]]
    [:answerable-by-landed-graph [:maybe :boolean]]
    [:evaluated-at [:maybe :string]]
    [:execution-trace-id :uuid]
    [:derived-at :string]]

   :ontology/competency-question-evaluated
   [:map {:closed true}
    [:event/type [:= :ontology/competency-question-evaluated]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:evaluation-id :uuid] [:run-id :uuid] [:ontology-id :uuid]
    [:question-id :uuid] [:verdict [:enum :pass :fail :unknown]]
    [:evidence-gap :string] [:execution-trace-id :uuid]
    [:evaluated-at :string]]

   :ontology/producer-input-frontier-recorded
   [:map {:closed true}
    [:event/type [:= :ontology/producer-input-frontier-recorded]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:frontier-id :uuid] [:run-id :uuid] [:ontology-id :uuid]
    [:question-id :uuid] [:evaluation-trace-id :uuid]
    [:eligible-groups [:vector :any]]
    [:ineligible-occurrences [:vector :any]]
    [:frontier-digest-version [:= "producer-input-frontier-v1"]]
    [:frontier-digest :string] [:frozen-at :string]]

   :ontology/competency-question-producer-catalog-recorded
   [:map {:closed true}
    [:event/type [:= :ontology/competency-question-producer-catalog-recorded]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:catalog-id :uuid] [:run-id :uuid] [:ontology-id :uuid]
    [:question-id :uuid] [:evaluation-id :uuid] [:input-frontier-id :uuid]
    [:policy-id :string] [:policy-version :string]
    [:input-digest :string] [:result-digest :string] [:created-at :string]]

   :ontology/competency-question-producer-recorded
   [:map {:closed true}
    [:event/type [:= :ontology/competency-question-producer-recorded]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:producer-id :uuid] [:run-id :uuid] [:ontology-id :uuid]
    [:question-id :uuid] [:evaluation-id :uuid] [:catalog-id :uuid]
    [:evidence-gap :string]
    [:producer-kind [:enum :remodel-and-extract :extract-under-revision
                     :reconcile-attributed-inputs :apply-axioms]]
    [:behavior-id :string] [:behavior-version :string]
    [:scope [:map {:closed true}
             [:kind [:enum :graph-wide :source-pass :container-set]]
             [:pass [:maybe :uuid]] [:container-names [:vector :string]]]]
    [:input-references [:vector [:or :string :uuid]]] [:input-digest :string]
    [:semantic-recipe-version :string] [:semantic-recipe-digest :string]
    [:status [:enum :available :completed]]]

   :ontology/competency-question-intervention-started
   [:map {:closed true}
    [:event/type [:= :ontology/competency-question-intervention-started]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:intervention-id :uuid] [:run-id :uuid] [:ontology-id :uuid]
    [:question-id :uuid] [:baseline-evaluation-id :uuid]
    [:producer-id :uuid] [:reservation-id :uuid]
    [:evidence-gap :string]
    [:producer-kind [:enum :remodel-and-extract :extract-under-revision
                     :reconcile-attributed-inputs :apply-axioms]]
    [:behavior-id :string] [:behavior-version :string]
    [:scope [:map {:closed true}
             [:kind [:enum :graph-wide :source-pass :container-set]]
             [:pass [:maybe :uuid]] [:container-names [:vector :string]]]]
    [:input-references [:vector [:or :string :uuid]]] [:input-digest :string]
    [:semantic-recipe-version :string] [:semantic-recipe-digest :string]
    [:baseline-verdict [:enum :pass :fail :unknown]]
    [:resulting-verdict [:maybe [:enum :pass :fail :unknown]]]
    [:new-distinct-concepts [:maybe :int]]
    [:execution-trace-id :uuid]
    [:started-at :string]
    [:completed-at [:maybe :string]]]

   :ontology/competency-question-intervention-completed
   [:map {:closed true}
    [:event/type [:= :ontology/competency-question-intervention-completed]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:intervention-id :uuid]
    [:run-id :uuid]
    [:ontology-id :uuid]
    [:question-id :uuid]
    [:producer-id :uuid]
    [:reservation-id :uuid]
    [:execution-trace-id :uuid]
    [:resulting-evaluation-id :uuid]
    [:resulting-verdict [:enum :pass :fail :unknown]]
    [:new-distinct-concepts :int]
    [:completed-at :string]]

   :ontology/competency-question-unanswerable-recorded
   [:map {:closed true}
    [:event/type [:= :ontology/competency-question-unanswerable-recorded]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:run-id :uuid]
    [:ontology-id :uuid]
    [:question-id :uuid]
    [:intervention-id :uuid]
    [:resulting-evaluation-id :uuid]
    [:answerable-by-landed-graph [:= false]]]

   :ontology/competency-question-unanswerable-review-decision-recorded
   [:map {:closed true}
    [:event/type
     [:= :ontology/competency-question-unanswerable-review-decision-recorded]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:decision-id :uuid]
    [:run-id :uuid]
    [:ontology-id :uuid]
    [:question-id :uuid]
    [:reviewer :uuid]
    [:decision [:= :unanswerable]]
    [:reason :string]
    [:decided-at :string]
    [:answerable-by-landed-graph [:= false]]]

   :ontology/competency-question-producer-failed
   [:map {:closed true}
    [:event/type [:= :ontology/competency-question-producer-failed]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:run-id :uuid]
    [:ontology-id :uuid]
    [:question-id :uuid]
    [:producer-id :uuid]
    [:intervention-id :uuid]
    [:failure-id :uuid]
    [:execution-trace-id :uuid]]

   :ontology/competency-question-producer-excluded
   [:map {:closed true}
    [:event/type [:= :ontology/competency-question-producer-excluded]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:exclusion-id :uuid] [:run-id :uuid] [:ontology-id :uuid]
    [:question-id :uuid] [:evaluation-id :uuid] [:catalog-id :uuid]
    [:producer-kind [:enum :remodel-and-extract :extract-under-revision
                     :reconcile-attributed-inputs :apply-axioms]]
    [:scope [:map {:closed true}
             [:kind [:enum :graph-wide :source-pass :container-set]]
             [:pass [:maybe :uuid]] [:container-names [:vector :string]]]]
    [:reason [:enum :no-attributed-inputs :no-durable-axiom-inputs]]
    [:input-digest :string]]

   :ontology/evolution-source-pass-created
   [:map
    [:pass-id :uuid]
    [:run-id :uuid]
    [:source registered-source]
    [:selected-containers [:vector :string]]
    [:selection-recorded :boolean]
    [:outcome [:enum :pending]]
    [:drafts-extracted :int]
    [:concepts-committed :int]
    [:keying-proposals [:vector :any]]
    [:created-at :string]]

   :ontology/container-selection-recorded
   [:map
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:selected-containers [:vector :string]]
    [:recorded-at :string]]

   :ontology/container-extraction-attempt-recorded
   [:map
    [:attempt-id :uuid]
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:container-key :string]
    [:execution-trace-id :uuid]
    [:outcome [:enum :succeeded :failed]]
    [:drafts-produced :int]
    [:failure-reason [:maybe :string]]
    [:started-at :string]
    [:completed-at :string]]

   :ontology/attributed-relationship-draft-recorded
   [:map
    [:relationship-draft-id :uuid]
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:attempt-id :uuid]
    [:container-key :string]
    [:execution-trace-id :uuid]
    [:authored-ordinal :int]
    [:canonical-payload :string]
    [:payload-hash :string]
    [:well-formed :boolean]
    [:invalidity-reason [:maybe [:enum :missing-source :missing-target
                                 :missing-predicate :invalid-source
                                 :invalid-target :invalid-predicate]]]
    [:recorded-at :string]]

   :ontology/attributed-model-output-recorded
   [:map {:closed true}
    [:event/type [:= :ontology/attributed-model-output-recorded]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:model-output-id :uuid]
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:authored-execution-trace-id :uuid]
    [:acceptance-execution-trace-id :uuid]
    [:model-spec-revision-id :uuid]
    [:output-digest :string]
    [:accepted-at :string]]

   :ontology/candidate-axiom-input-recorded
   [:map {:closed true}
    [:event/type [:= :ontology/candidate-axiom-input-recorded]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:candidate-axiom-input-id :uuid]
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:model-output-id :uuid]
    [:authored-ordinal :int]
    [:canonical-payload :string]
    [:payload-hash :string]
    [:recorded-at :string]]

   :ontology/producer-input-intake-failure-recorded
   [:map {:closed true}
    [:event/type [:= :ontology/producer-input-intake-failure-recorded]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:intake-failure-id :uuid]
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:intake-kind [:enum :model-output :extraction-output]]
    [:execution-trace-id :uuid]
    [:reason [:enum :immutable-evidence-missing :immutable-evidence-corrupt
              :invalid-output-envelope :occurrence-too-large
              :intake-too-large]]
    [:evidence-digest [:re #"sha256:[0-9a-f]{64}"]]
    [:failed-at :string]]

   :ontology/producer-input-intake-recovery-recorded
   [:map {:closed true}
    [:event/type [:= :ontology/producer-input-intake-recovery-recorded]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:recovery-id :uuid]
    [:failure-id :uuid]
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:recovery-execution-trace-id :uuid]
    [:recovered-at :string]]

   :ontology/execution-failure-recorded
   [:map
    [:failure-id :uuid]
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:attempt-id [:maybe :uuid]]
    [:stage evolution-stage]
    [:execution-trace-id :uuid]
    [:failed-node-id :uuid]
    [:reason :string]
    [:failed-at :string]]

   :ontology/container-extraction-retry-requested
   [:map
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:container-key :string]
    [:prior-attempt-id :uuid]
    [:prior-execution-trace-id :uuid]
    [:requested-at :string]]

   :ontology/container-extraction-recovery-requested
   [:map
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:container-key :string]
    [:prior-attempt-id :uuid]
    [:prior-execution-trace-id :uuid]
    [:requested-at :string]]

   :ontology/evolution-stage-failed
   [:map
    [:failure-id :uuid]
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:attempt-id [:maybe :uuid]]
    [:stage evolution-stage]
    [:execution-trace-id :uuid]
    [:failed-node-id :uuid]
    [:reason :string]
    [:failed-at :string]]

   :ontology/evolution-root-failure-requested
   [:map
    [:run-id :uuid]
    [:failure-id :uuid]
    [:stage evolution-stage]
    [:execution-trace-id :uuid]
    [:failure-execution-trace-id :uuid]
    [:requested-at :string]]

   :ontology/evolution-root-failure-confirmed
   [:map
    [:run-id :uuid]
    [:failure-id :uuid]
    [:stage evolution-stage]
    [:execution-trace-id :uuid]
    [:failure-execution-trace-id :uuid]
    [:confirmed-at :string]]

   :ontology/optional-stage-degraded
   [:map
    [:run-id :uuid]
    [:failure-id :uuid]
    [:stage evolution-stage]
    [:degraded-at :string]]

   :ontology/extraction-wave-reconciled
   [:map
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:frontier-attempt-ids [:vector :uuid]]
    [:reconciled-at :string]]

   :ontology/keying-proposal-recorded
   [:map
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:proposal keying-proposal]
    [:surfaced [:= true]]
    [:recorded-at :string]]

   :ontology/prior-model-spec-offered
   [:map
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:prior-revision-id :uuid]
    [:prior-revision model-spec-revision]
    [:offered-at :string]]

   :ontology/carry-forward-decisions-recorded
   [:map
    [:ontology-id :uuid]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:prior-revision-id :uuid]
    [:decisions [:vector projected-carry-forward-decision]]
    [:recorded-at :string]]

   :ontology/evolution-execution-linked
   [:map
    [:run-id :uuid]
    [:execution-trace-id :uuid]
    [:execution-id :uuid]
    [:linked-at :string]]

   :ontology/evolution-exit-evaluated
   [:map {:closed true}
    [:event/type [:= :ontology/evolution-exit-evaluated]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:run-id :uuid]
    [:execution-trace-id :uuid]
    [:evaluated-at :string]]

   :ontology/evolution-stage-completed
   [:map
    [:run-id :uuid]
    [:stage evolution-stage]
    [:completed-at :string]]

   :ontology/evolution-budget-reserved
   [:map {:closed true}
    [:event/type [:= :ontology/evolution-budget-reserved]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:reservation-id :uuid]
    [:run-id :uuid]
    [:dimension [:enum :model-calls :tokens :elapsed-milliseconds
                 :cq-interventions]]
    [:amount :int]
    [:execution-trace-id :uuid]
    [:reserved-at :string]]

   :ontology/evolution-budget-exhausted
   [:map {:closed true}
    [:event/type [:= :ontology/evolution-budget-exhausted]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:run-id :uuid]
    [:dimension [:enum :model-calls :tokens :elapsed-milliseconds
                 :cq-interventions]]
    [:attempted-amount :int]
    [:execution-trace-id :uuid]
    [:root-execution-trace-id :uuid]
    [:exhausted-at :string]]

   :ontology/evolution-cancellation-requested
   [:map {:closed true}
    [:event/type [:= :ontology/evolution-cancellation-requested]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:run-id :uuid]
    [:execution-trace-id :uuid]
    [:request-id :uuid]
    [:status [:= :requested]]
    [:requested-at :string]
    [:resolved-at [:maybe :string]]]

   :ontology/evolution-cancellation-resolved
   [:map {:closed true}
    [:event/type [:= :ontology/evolution-cancellation-resolved]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:run-id :uuid]
    [:execution-trace-id :uuid]
    [:request-id :uuid]
    [:status [:enum :confirmed :lost-race]]
    [:resolved-at :string]]

   :ontology/evolution-run-terminal
   [:map {:closed true}
    [:event/type [:= :ontology/evolution-run-terminal]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:run-id :uuid]
    [:execution-trace-id :uuid]
    [:execution-id :uuid]
    [:lifecycle [:= :terminal]]
    [:outcome [:enum :complete :partial :failed :cancelled]]
    [:termination-reason
     [:enum :goal-satisfied :cq-exhausted :evolution-budget-exhausted
      :execution-safety-cap-reached :execution-timed-out
      :mandatory-stage-failed :confirmed-fragmentation
      :unreconciled-source :cancelled-by-caller :review-required]]
    [:failed-stage [:maybe evolution-stage]]
    [:completed-at :string]
    [:failure-id {:optional true} [:maybe :uuid]]
    [:request-id [:maybe :uuid]]]

   :ontology/concept-draft-recorded
   [:map [:draft-id :uuid] [:run :uuid] [:pass :uuid] [:attempt :uuid]
    [:model-spec-revision :uuid] [:authored-ordinal :int]
    [:uri {:optional true} [:maybe :string]]
    [:entity-type {:optional true} [:maybe :string]]
    [:kind [:enum :entity :observation]]
    [:keying-scheme {:optional true} :any]
    [:declared-grain {:optional true} :any]
    [:identity-resolved :boolean] [:well-formed :boolean]
    [:resolution {:optional true} :any] [:payload-hash :string]]

   :ontology/draft-quarantined
   [:map [:quarantine-id :uuid] [:draft :uuid] [:draft-id :uuid]
    [:run :uuid] [:pass :uuid] [:attempt :uuid] [:container-key :string]
    [:execution-trace :uuid] [:model-spec-revision :uuid]
    [:reason [:enum :structurally-malformed :identity-requires-review]]
    [:reason-detail :string] [:guard-version :string] [:payload-hash :string]
    [:payload-reference {:optional true} [:maybe :string]]
    [:bounded-payload-sample :string] [:quarantined-at :string]]

   :ontology/accepted-draft-contribution-recorded
   [:map [:contribution-id :uuid] [:draft :uuid] [:concept :uuid]
    [:model-spec-revision :uuid] [:accepted-at :string] [:run :uuid]]

   :ontology/review-case-opened
   [:map [:review-case-id :uuid] [:quarantine :uuid] [:run :uuid]
    [:status [:= :open]] [:resolution [:maybe :string]]
    [:decided-by [:maybe :uuid]] [:opened-at :string]
    [:resolved-at [:maybe :string]]]

   :ontology/source-pass-systemic-malformation-failed
   [:map [:run-id :uuid] [:pass-id :uuid] [:outcome [:= :failed]]
    [:reason [:= :systemic-malformed-drafts]]
    [:evaluated-drafts :int] [:malformed-drafts :int] [:failed-at :string]]

   :ontology/source-pass-reconciled
   [:map {:closed true}
    [:event/type [:= :ontology/source-pass-reconciled]]
    [:event/tags [:set [:tuple :keyword :uuid]]]
    [:run-id :uuid]
    [:pass-id :uuid]
    [:outcome [:= :reconciled]]
    [:drafts-extracted :int]
    [:concepts-committed :int]
    [:reconciled-at :string]]

   :ontology/review-hold-requested
   [:map [:hold-id :uuid] [:review :uuid] [:review-case-id :uuid]
    [:run :uuid] [:reviewer :uuid] [:reason :string]
    [:status [:= :requested]] [:requested-at :string]
    [:resolved-at [:maybe :string]]]

   :ontology/review-case-dismissed
   [:map [:review-case-id :uuid] [:run :uuid] [:status [:= :dismissed]]
    [:resolution :string] [:decided-by :uuid] [:resolved-at :string]]

   :ontology/review-hold-confirmed
   [:map [:hold-id :uuid] [:review :uuid] [:review-case-id :uuid]
    [:run :uuid] [:execution-trace-id :uuid] [:status [:= :confirmed]]
    [:resolved-at :string]]

   :ontology/review-hold-lost-race
   [:map [:hold-id :uuid] [:review :uuid] [:review-case-id :uuid]
    [:run :uuid] [:execution-trace-id :uuid] [:status [:= :lost-race]]
    [:resolved-at :string]]

   :ontology/review-correction-started
   [:map [:correction-id :uuid] [:approval-id :uuid] [:review :uuid]
    [:review-case-id :uuid] [:run :uuid] [:corrective-run :uuid]
    [:reviewer :uuid] [:corrected-source registered-source]
    [:fresh-budget evolution-budget] [:status [:= :active]]
    [:authorized-at :string] [:completed-at [:maybe :string]]]

   :ontology/review-correction-accepted
   [:map [:correction-id :uuid] [:review :uuid] [:review-case-id :uuid]
    [:run :uuid] [:corrective-run :uuid] [:status [:= :accepted]]
    [:completed-at :string]]

   :ontology/review-correction-unsuccessful
   [:map [:correction-id :uuid] [:review :uuid] [:review-case-id :uuid]
    [:run :uuid] [:corrective-run :uuid] [:status [:= :unsuccessful]]
    [:completed-at :string]]

   :ontology/review-case-resolved
   [:map [:review-case-id :uuid] [:run :uuid] [:correction-id :uuid]
    [:status [:= :resolved]] [:resolution [:= :correction-accepted]]
    [:decided-by :uuid] [:resolved-at :string]]

   :ontology/review-case-reopened
   [:map [:review-case-id :uuid] [:run :uuid] [:correction-id :uuid]
    [:status [:= :open]] [:resolution [:maybe :string]]
    [:decided-by [:maybe :uuid]] [:resolved-at [:maybe :string]]]} )

;; =============================================================================
;; Command Schemas
;; =============================================================================

(defschemas commands
  {:ontology/create-ontology
   [:map
    [:name :string]
    [:scope ontology-scope]
    [:description {:optional true} :string]
    [:base-uri {:optional true} :string]]

   :ontology/create-concept
   [:map
    [:ontology-id :uuid]
    [:uri :string]
    [:label :string]
    [:description :string]
    [:scope ontology-scope]
    [:broader {:optional true} [:vector :string]]
    [:indicators {:optional true} [:vector :string]]
    ;; K2 — the declared :kind + canonical :type, forwarded verbatim to the
    ;; emitted concept-created body. Optional/additive.
    [:kind {:optional true} [:enum "entity" "observation"]]
    [:type {:optional true} :string]
    ;; S04 — representation bundle additions. Mirror the event schema;
    ;; the defcommand forwards these to the emitted concept-created body.
    [:labels         {:optional true} [:vector [:map [:value :string] [:lang :string]]]]
    [:comments       {:optional true} [:vector [:map [:value :string] [:lang :string]]]]
    [:comment        {:optional true} :string]
    [:see-also       {:optional true} [:vector :string]]
    [:is-defined-by  {:optional true} :string]
    [:model-guidance {:optional true} :string]
    [:attributes     {:optional true} [:map-of :keyword :any]]
    [:minting-revision-id {:optional true} :uuid]
    ;; MERGE(sweep-6): ADDITIVE UNION — main's field(s) and ours were
    ;; inserted at the same point in the same map. Neither replaces the other.
    [:provenance {:optional true}
     [:map
      [:kind [:enum :human-authored :agent-authored :source-extracted :imported :system-static]]
      [:source-reference {:optional true} :string]
      [:created-by {:optional true} :string]
      [:trace-id {:optional true} :uuid]]]]

   ;; S04 — record (or replace) the ontology-level metadata header.
   ;; Each invocation REPLACES the prior metadata (latest-wins); no
   ;; history beyond the event log itself.
   :ontology/record-ontology-metadata
   [:map
    [:ontology-id :uuid]
    [:title       {:optional true} :string]
    [:version     {:optional true} :string]
    [:license     {:optional true} :string]
    [:creator     {:optional true} :string]]

   ;; S14 — record an ORSD spec revision for an ontology-id.
   ;; Append-only — every revision is preserved in the projection's
   ;; :history vector while :current tracks the latest body. The spec
   ;; itself is carried as :body — same descriptions-pattern shape as
   ;; :ontology/record-tree-description. All ORSD fields inside :body
   ;; are optional (a spec can start as just CQs and grow); unknown
   ;; keys inside :body are REJECTED by `ontology-spec-body`'s
   ;; `{:closed true}` (no silent garbage in the contract — the
   ;; grill's discipline call).
   :ontology/record-ontology-spec
   [:map
    [:ontology-id :uuid]
    [:body        ontology-spec-body]]

   ;; IK-1 — record the accepted Model-spec for one (ontology, source) as an
   ;; append-only revision. `:source-id` is REQUIRED and a string: a revision
   ;; that cannot say WHICH source's contract it records is not a revision, so
   ;; a nil/absent source-id is rejected by this gate rather than landing an
   ;; unattributable event. `:body` is the closed `model-spec-revision-body`;
   ;; a garbage shape is rejected here, BEFORE the handler runs.
   :ontology/record-model-spec
   [:map
    [:ontology-id :uuid]
    [:source-id   :string]
    [:body        model-spec-revision-body]]

   ;; REF-1 — record ONE source refusal. `:source-id` is REQUIRED and a string
   ;; for the IK-1 reason: a refusal that cannot say WHICH source it refused is
   ;; unattributable, so it is rejected here rather than landing as noise in the
   ;; log. `:reason` is the closed `refusal-reason` enum and `:evidence` the
   ;; closed `refusal-evidence` — a garbage shape is rejected at this gate,
   ;; BEFORE the handler runs.
   :ontology/record-source-refusal
   [:map
    [:ontology-id :uuid]
    [:source-id   :string]
    [:reason      refusal-reason]
    [:evidence    refusal-evidence]
    [:reask-count :int]]

   ;; W1b — record ONE container-shape verdict (the fields carried by a
   ;; `classify-source-containers` candidate). All body fields except
   ;; `:ontology-id` are optional; the handler defensively caps `:header` /
   ;; `:stats` and stamps `:recorded-at` + (when the cap fires)
   ;; `:columns-truncated`. Permissive types on the medium-variant fields —
   ;; this is a best-effort observability record, not a decision input.
   :ontology/record-container-shape
   [:map
    [:ontology-id     :uuid]
    [:source-type     {:optional true} :any]
    [:source-path     {:optional true} :any]
    [:container-name  {:optional true} :any]
    [:shape           {:optional true} :keyword]
    [:keep?           {:optional true} :boolean]
    [:roles           {:optional true} :any]
    [:bounded-sample? {:optional true} :boolean]
    [:row-count       {:optional true} :int]
    [:header          {:optional true} [:vector :any]]
    [:stats           {:optional true} [:vector :any]]]


   :ontology/update-concept
   [:map
    [:ontology-id :uuid]
    [:concept-id :uuid]
    [:changes
     [:map
      [:label {:optional true} :string]
      [:description {:optional true} :string]
      [:broader {:optional true} [:vector :string]]
      [:indicators {:optional true} [:vector :string]]
      [:attributes {:optional true} [:map-of :keyword :any]]]]]

   :ontology/create-relationship
   [:map
    ;; S06 — `:ontology-id` is recommended on new writes (the section-
    ;; keyed projection routes in O(1) when present) but marked optional
    ;; on the command schema so callers written before S06 (S02/S07
    ;; tests, etc.) continue to compile. When absent, the section-keyed
    ;; projection's handler falls back to the legacy
    ;; find-where-endpoints-live scan.
    [:ontology-id {:optional true} :uuid]
    ;; SWEEP-4 union — main's per-endpoint scoping. Main declared these
    ;; REQUIRED; unioned as OPTIONAL because every existing evolutionary-
    ;; pipeline caller (spine, hierarchy, recovery, reconcile) writes
    ;; same-ontology edges via :ontology-id alone. If a DET contract
    ;; asserts required-ness, surface it — do not silently break callers.
    [:source-ontology-id {:optional true} :uuid]
    [:target-ontology-id {:optional true} :uuid]
    [:source-uri :string]
    [:target-uri :string]
    [:predicate :string]
    ;; S06 — named metadata fields (all optional). The legacy open
    ;; `:properties` bag is preserved for arbitrary extras.
    [:confidence-class {:optional true} [:enum :extracted :inferred :ambiguous]]
    [:evidence {:optional true} [:vector [:map
                                          [:source :string]
                                          [:quote :string]]]]
    [:valid-from {:optional true} :string]
    [:valid-to   {:optional true} :string]
    [:superseded-by {:optional true} :uuid]
    [:properties {:optional true} [:map-of :keyword :any]]
    ;; MERGE(sweep-6): ADDITIVE UNION — main's field(s) and ours were
    ;; inserted at the same point in the same map. Neither replaces the other.
    [:metadata {:optional true}
     [:map
      [:source-reference {:optional true} :string]
      [:trace-id {:optional true} :uuid]]]]

   :ontology/initialize-static-ontology
   [:map
    [:scope {:optional true} ontology-scope]]  ;; Optional: only initialize specific scope

   :ontology/record-tree-strength
   [:map
    [:tree-id :uuid]
    [:pattern-uri :string]
    [:confidence :double]
    [:evidence-trace-ids [:vector :uuid]]
    [:avg-score :double]
    ;; Domain-agnostic rich context fields
    [:context-conditions {:optional true} [:map-of :keyword :any]]
    [:state-conditions {:optional true} [:map-of :keyword :any]]  ;; backward compat
    [:action-taken {:optional true} [:map
                                     [:type {:optional true} :string]
                                     [:target {:optional true} :any]
                                     [:reason {:optional true} :string]]]
    [:domain-type {:optional true} :string]
    [:expected-outcome {:optional true} :string]]

   :ontology/record-tree-weakness
   [:map
    [:tree-id :uuid]
    [:failure-uri :string]
    [:subtype-uri {:optional true} :string]
    [:frequency :double]
    [:severity severity-level]
    [:triggers [:vector :string]]
    [:evidence-trace-ids [:vector :uuid]]
    ;; Domain-agnostic rich context fields
    [:failure-context {:optional true} [:map-of :keyword :any]]
    [:failure-conditions {:optional true} [:map-of :keyword :any]]  ;; backward compat
    [:attempted-action {:optional true} [:map
                                         [:type {:optional true} :string]
                                         [:target {:optional true} :any]
                                         [:reason {:optional true} :string]]]
    [:domain-type {:optional true} :string]]

   :ontology/record-problem-mapping
   [:map
    [:tree-id :uuid]
    [:problem-uri :string]
    [:success-rate :double]
    [:execution-count :int]]

   :ontology/record-node-pattern
   [:map
    [:node-id :uuid]
    [:sheet-id :uuid]
    [:node-type node-type]
    [:pattern-type pattern-type]
    [:effective? :boolean]
    [:pattern-description :string]
    [:metrics [:map-of :keyword :double]]
    [:evidence-trace-ids [:vector :uuid]]]

   :ontology/add-domain-knowledge
   [:map
    [:tree-id :uuid]
    [:node-id {:optional true} :uuid]
    [:description :string]
    [:based-on-failure-traces [:vector :uuid]]
    [:impact-score {:optional true} :double]]

   ;; -------------------------------------------------------------------------
   ;; C-2 Living Description Commands
   ;; -------------------------------------------------------------------------
   ;; One command per granularity, matching the
   ;; record-tree-strength/record-tree-weakness idiom. Each emits the
   ;; corresponding *-description-updated event.

   :ontology/record-node-type-description
   [:map
    [:target-id :keyword]
    [:body description-body]
    [:model-provenance {:optional true} [:maybe :map]]]

   :ontology/record-node-instance-description
   [:map
    [:target-id node-instance-target]   ;; [sheet-id node-id]
    [:body description-body]
    [:model-provenance {:optional true} [:maybe :map]]]

   :ontology/record-tree-description
   [:map
    ;; Either a SHA hash or a task-class UUID — see the event schema
    ;; for the rationale.
    [:target-id [:or :string :uuid]]
    [:body description-body]
    [:model-provenance {:optional true} [:maybe :map]]]

   :ontology/record-tree-class-description
   [:map
    ;; C-Loop-1: tree-class id (stable seed UUID or fresh-mint root UUID
    ;; the classifier assigned). Distinct from :tree-fingerprint, which
    ;; keys on observed-tree SHA strings.
    [:target-id [:or :string :uuid]]
    [:body description-body]
    [:model-provenance {:optional true} [:maybe :map]]]

   ;; Gap-6: audit-trail commands for the anti-recency validator.
   ;; Dispatched by the consolidator processor when the validator
   ;; intervenes; emit :ontology/anti-recency-rejection or
   ;; :ontology/anti-recency-clamp-applied respectively. These exist
   ;; instead of direct es/append calls so the consolidator follows
   ;; the standard Grain pattern: events flow through command handlers,
   ;; never bypassing them.

   :ontology/record-anti-recency-rejection
   [:map
    [:target-type     [:enum :node-type :node-instance :tree-fingerprint :tree-class]]
    [:target-id       :any]
    [:bucket          [:enum :strengths :weaknesses]]
    [:entry-trait     :string]
    [:prior-confidence number?]
    [:prior-evidence-count :int]
    [:reason          :keyword]
    [:rejected-body   :map]
    [:model-provenance {:optional true} [:maybe :map]]]

   :ontology/record-anti-recency-clamp
   [:map
    [:target-type     [:enum :node-type :node-instance :tree-fingerprint :tree-class]]
    [:target-id       :any]
    [:bucket          [:enum :strengths :weaknesses]]
    [:entry-trait     :string]
    [:prior-confidence number?]
    [:llm-confidence  number?]
    [:clamped-confidence number?]
    [:reason          :keyword]]

   ;; -------------------------------------------------------------------------
   ;; C-2c-1 — Auto-classifier command
   ;; -------------------------------------------------------------------------
   ;;
   ;; Dispatched by the executor wedge at first-tick when a repl-researcher
   ;; with :auto-classify? true has no :context set. The handler (C-2c-2)
   ;; emits :ontology/task-classified.
   ;;
   ;; Mirrors the event body minus :classified-at (the handler stamps that).

   :ontology/assign-task-class
   [:map
    [:source-sheet-id   :uuid]
    [:source-tick-id    :uuid]
    [:source-node-id    :uuid]
    [:assigned-tree-id  :uuid]
    [:confidence        [:and number? [:>= 0.0] [:<= 1.0]]]
    [:top-candidates    [:vector :map]]
    [:reasoning         :string]
    [:was-fresh-mint?   :boolean]
    ;; C-2d-2: optional parent ancestor (UUID or fingerprint string)
    ;; surfaced by walk-down. The defcommand forwards this to the
    ;; emitted task-classified event body.
    [:parent-tree-id    {:optional true} [:or :uuid :string]]
    ;; R01: reranker failure flag forwarded by the executor wedge.
    ;; The defcommand carries this through to the emitted event body
    ;; when present.
    [:rerank-failed?    {:optional true} :boolean]
    ;; R05a: behavioral-subtree classification result forwarded by the
    ;; wedge (set by R05b's classify-behaviors call). The defcommand
    ;; carries this through to the emitted task-classified event body.
    [:behavioral-subtrees {:optional true} [:vector :map]]]

   ;; -------------------------------------------------------------------------
   ;; R05c — Mint a new behavioral-subtree concept
   ;; -------------------------------------------------------------------------
   ;;
   ;; The recursive RLM researcher's affordance for contributing new
   ;; behavioral abstractions to the corpus when no candidate from
   ;; classify-behaviors fits. Hand-authored mints go through the same
   ;; defcommand with :provenance :human-authored.
   ;;
   ;; The handler generates a fresh UUID for the new behavior's target-id
   ;; and emits TWO events:
   ;;   1. :ontology/behavioral-subtree-minted — the provenance-tagged
   ;;      audit-trail event
   ;;   2. :ontology/tree-description-updated — so the R05a reactive
   ;;      processor projects the concept (and any :composes-into edges
   ;;      / :parent-behavior skos:broader link) into :ontology/concepts.
   ;;
   ;; :scope :behavioral-subtree is stamped by the handler. Callers may
   ;; omit it from :body; if they explicitly pass a non-:behavioral-subtree
   ;; scope the defcommand rejects to surface the intent mismatch.

   :ontology/mint-behavioral-subtree
   [:map
    [:name               :string]
    [:body               description-body]
    [:parent-behavior    {:optional true} [:or :uuid :string]]
    ;; :provenance is MANDATORY — never default. Mixing the provenance
    ;; classes would break the audit trail for future review.
    ;; :harvested (EL-4, ADR 0015) is the auto evidence-grounded path.
    [:provenance         [:enum :agent-minted :human-authored :harvested]]
    ;; Sandbox-only fields; absent on hand-authored mints. The sandbox
    ;; primitive (mint-behavior! ...) populates these from the
    ;; build-rlm-context's :sheet-id / :tick-id opts.
    [:minted-by-sheet-id {:optional true} :uuid]
    [:minted-by-tick-id  {:optional true} :uuid]
    ;; EL-4: the source :tree-class id this behavior is harvested from.
    ;; Present only on the :harvested path; the mint command forwards it
    ;; onto the audit event for the fire-once/provenance trail.
    [:harvested-from-tree-class {:optional true} [:or :uuid :string]]]

   ;; -------------------------------------------------------------------------
   ;; C-2a-3a — Consolidation trigger commands
   ;; -------------------------------------------------------------------------

   :ontology/request-consolidation
   [:map
    [:target-type [:enum :node-type :node-instance :tree-fingerprint :tree-class]]
    [:target-id [:or :keyword [:tuple :uuid :uuid] :string :uuid]]
    ;; Defaults to true when invoked through the REPL helper; the
    ;; threshold-tracking processor emits with :on-demand? false.
    [:on-demand? {:optional true} :boolean]]

   :ontology/set-consolidation-threshold
   [:map
    [:target-type [:enum :node-type :node-instance :tree-fingerprint :tree-class]]
    [:threshold :int]]

   :ontology/set-consolidation-budget
   [:map
    [:target-type [:enum :node-type :node-instance :tree-fingerprint :tree-class]]
    [:budget :int]]

   ;; Gap-1: opt-in flag command (see :ontology/living-description-enabled-set
   ;; event for rationale).
   :ontology/set-living-description-enabled
   [:map
    [:enabled? :boolean]]

   :ontology/set-reindex-config
   [:map
    [:reindex-threshold-events :int]
    [:reindex-timer-minutes :int]]

   :ontology/extract-learned-rules
   [:map
    [:tree-id :uuid]
    [:problem-type :string]
    [:min-episodes {:optional true} :int]
    [:domain-type {:optional true} :string]
    [:domain-description {:optional true} :string]]

   :ontology/classify-evaluation
   [:map
    [:trace-id :uuid]
    [:sheet-id :uuid]
    [:node-id :uuid]
    [:evaluation-result [:map
                          [:score :double]
                          [:dimensions [:vector [:map
                                                 [:name :string]
                                                 [:score :double]
                                                 [:feedback :string]]]]]]
    [:auto-record? {:optional true} :boolean]]

   ;; Embedding Commands (Phase 4)

   :ontology/configure-embedding-model
   [:map
    [:scope [:enum :failure :success :problem :node-type :custom :all]]
    [:model-id :string]                   ;; "sentence-transformers/all-MiniLM-L6-v2"
    [:dimensions {:optional true} :int]]  ;; Auto-detected if not provided

   :ontology/embed-concept
   [:map
    [:uri :string]
    [:fields {:optional true} [:set [:enum :label :description :indicators :triggers]]]]

   :ontology/embed-concepts-batch
   [:map
    [:scope {:optional true} ontology-scope]
    [:uris {:optional true} [:vector :string]]  ;; Specific URIs, or all in scope
    [:fields {:optional true} [:set [:enum :label :description :indicators :triggers]]]]

   :ontology/embed-tree-profile
   [:map
    [:tree-id :uuid]]

   :ontology/embed-evaluation-feedback
   [:map
    [:trace-id :uuid]
    [:dimension :string]
    [:feedback :string]
    [:failure-uri {:optional true} :string]]

   ;; Discovery Commands

   :ontology/run-pattern-discovery
   [:map
    [:sheet-id :uuid]
    [:min-traces {:optional true} :int]
    [:score-threshold {:optional true} :double]]

   ;; -------------------------------------------------------------------------
   ;; Evolutionary Builder Commands (CQRS wrappers)
   ;; -------------------------------------------------------------------------

   :ontology/build-from-sources
   [:map
    [:sources [:vector [:map
                        [:path {:optional true} :string]
                        [:content {:optional true} :string]
                        [:type [:enum "csv" "sql" "text" "rdf" "json"]]]]]
    [:config {:optional true} [:map
                               [:base-uri {:optional true} :string]
                               [:similarity-threshold {:optional true} :double]
                               [:emit-owl-sameAs? {:optional true} :boolean]]]]

   :ontology/evolve
   [:map
    [:ontology-id :uuid]
    [:sources [:vector [:map
                        [:path {:optional true} :string]
                        [:content {:optional true} :string]
                        [:type [:enum "csv" "sql" "text" "rdf" "json"]]]]]
    [:config {:optional true} [:map
                               [:prefer-existing-uris? {:optional true} :boolean]
                               [:similarity-threshold {:optional true} :double]]]]

   :ontology/record-colbert-index
   [:map
    [:ontology-id :uuid]
    [:index-id :uuid]
    [:index-name :string]
    [:document-count :int]
    [:colbert-fields [:vector :keyword]]]

   ;; -------------------------------------------------------------------------
   ;; Apartment Search Commands
   ;; -------------------------------------------------------------------------

   ;; -------------------------------------------------------------------------
   ;; Site Registry Commands (Generic Site Pattern Learning)
   ;; -------------------------------------------------------------------------

   :site/register-site
   [:map
    [:domain :string]
    [:display-name :string]
    [:category [:enum :corporate :peer-to-peer :aggregator :local]]
    [:discovered-via [:enum :manual :web-search :referral]]
    [:url-pattern {:optional true} :string]
    [:requires-headed {:optional true} :boolean]
    [:known-challenges {:optional true} [:vector :string]]
    [:notes {:optional true} :string]]

   :site/update-site-trust
   [:map
    [:domain :string]
    [:success? :boolean]                  ;; true = successful extraction, false = failure
    [:listings-extracted {:optional true} :int]]

   :site/record-site-pattern
   [:map
    [:domain :string]
    [:pattern-type [:enum :navigation :search :extraction :bot-bypass :pagination]]
    [:pattern-data [:map-of :keyword :any]]
    [:confidence {:optional true} :double]]

   ;; -------------------------------------------------------------------------
   ;; S10 — Lint registry commands
   ;; -------------------------------------------------------------------------
   ;;
   ;; The :shape sub-schema is the SHACL-shaped EDN format from the grill
   ;; b' decision. Phase-1 supported components:
   ;;   :shape/id (keyword PK)
   ;;   :shape/type (currently only :node-shape)
   ;;   :target-class (keyword scope | URI prefix | exact URI | nil-for-all)
   ;;   :severity (:info | :warning | :violation)
   ;;   :message (string)
   ;;   :deactivated (boolean)
   ;;   :property (vector of property-shapes — :path :min-count :max-count :not)
   ;;   :code (in-process fn) OR :code-symbol (persisted symbol resolved at run-time)
   ;;
   ;; Adversarial requirement: a shape with NEITHER :property NOR
   ;; (:code OR :code-symbol) silently passes everything — Malli rejects
   ;; this shape at registration. The validator uses [:fn ...] guard.

   :ontology/register-shape
   [:and
    [:map
     [:ontology-id  :uuid]
     [:shape        [:map
                     [:shape/id        :keyword]
                     [:shape/type      [:enum :node-shape]]
                     [:target-class    [:or :keyword :string :nil]]
                     [:severity        [:enum :info :warning :violation]]
                     [:message         :string]
                     [:deactivated     {:optional true} :boolean]
                     [:property        {:optional true}
                      [:vector
                       [:map
                        [:path        [:or :string :keyword]]
                        [:min-count   {:optional true} :int]
                        [:max-count   {:optional true} :int]
                        ;; S11 — :not vocabulary expanded. Inner predicate
                        ;; is exactly ONE of :object-exists? (v1) /
                        ;; :datatype (v2) / :pattern (v2). Each carries
                        ;; an optional match? flag for the negated form
                        ;; (default true). The interpreter THROWS on any
                        ;; other inner predicate key (false-green guard).
                        [:not         {:optional true}
                         [:map
                          [:object-exists?  {:optional true} :boolean]
                          [:datatype        {:optional true} [:or :keyword :string]]
                          [:datatype-match? {:optional true} :boolean]
                          [:pattern         {:optional true} [:or :string [:fn (fn [x] (instance? java.util.regex.Pattern x))]]]
                          [:pattern-match?  {:optional true} :boolean]]]
                        ;; S11 — qualified-value-shape. The nested shape
                        ;; is treated as a NodeShape; its :property +
                        ;; :code constraints are evaluated against each
                        ;; resolved value of :path. The :qualified-min-
                        ;; count is the floor; FEWER conforming values
                        ;; emit :qualified-min-count-violated.
                        [:qualified-value-shape {:optional true} :map]
                        [:qualified-min-count   {:optional true} :int]]]]
                     ;; :code is a fn — not Malli-validatable in
                     ;; structure, only by predicate. Optional.
                     [:code           {:optional true} fn?]
                     [:code-symbol    {:optional true} :symbol]]]]
    [:fn {:error/message "shape must declare at least one of :property, :code, :code-symbol"}
     (fn [{:keys [shape]}]
       (boolean (or (seq (:property shape))
                    (:code shape)
                    (:code-symbol shape))))]]

   :ontology/run-validation
   [:map
    [:ontology-id :uuid]]

   ;; -------------------------------------------------------------------------
   ;; S07 — Axiom-assertion commands
   ;; -------------------------------------------------------------------------
   ;;
   ;; Mirror the event shapes; the defcommand stamps :asserted-at.
   ;; Adversarial-rejection rules are baked into the schemas (min-count
   ;; on class-uris/chain; bounded enum on characteristic flags) so the
   ;; Grain command-processor's pre-handler Malli gate catches garbage
   ;; before the handler runs.

   :ontology/assert-disjointness
   [:map
    [:ontology-id :uuid]
    [:class-uris  [:and [:vector :string] [:fn {:error/message "need at least 2 class-uris"}
                                           #(>= (count %) 2)]]]]

   :ontology/assert-property-characteristic
   [:map
    [:ontology-id    :uuid]
    [:predicate      :string]
    [:characteristic [:vector [:enum :functional :transitive :symmetric]]]
    [:inverse-of     {:optional true} :string]]

   :ontology/assert-sub-property
   [:map
    [:ontology-id     :uuid]
    [:sub-predicate   :string]
    [:super-predicate :string]]

   ;; EB6 MINT — subClassOf as a first-class TBox axiom. There was no S07
   ;; command for class subsumption (only the concept-creation :broader
   ;; SKOS field, which cannot be asserted over EXISTING landed concepts at
   ;; axiom time), so an EB3 `:sub-class` candidate had no emission path and
   ;; was silently dropped. This command mirrors `assert-sub-property`
   ;; exactly — a per-ontology sub→super CLASS map — closing that gap with a
   ;; real `rdfs:subClassOf` TBox axiom (NO inference; data + lint input +
   ;; export, the same formality ceiling as the other four families).
   :ontology/assert-sub-class
   [:map
    [:ontology-id :uuid]
    [:sub-class   :string]
    [:super-class :string]]

   :ontology/assert-chain-axiom
   [:map
    [:ontology-id        :uuid]
    [:chain              [:and [:vector :string] [:fn {:error/message "chain needs at least 2 predicates"}
                                                  #(>= (count %) 2)]]]
    [:derived-predicate  :string]]

   ;; -------------------------------------------------------------------------
   ;; S03 — Alignment-section registry commands
   ;; -------------------------------------------------------------------------
   ;;
   ;; The :primary-ontology-id is the section whose scoped queries should
   ;; auto-widen. The :alignment-ontology-id is the section to fold in.
   ;; Both REQUIRED — there is no "default" alignment. The Grain command-
   ;; processor's pre-handler Malli gate rejects malformed commands
   ;; (missing field, non-uuid id) with `::anom/incorrect` before the
   ;; handler runs (no defensive parsing in the handler).

   :ontology/register-alignment-section
   [:map
    [:primary-ontology-id   :uuid]
    [:alignment-ontology-id :uuid]]

   :ontology/deregister-alignment-section
   [:map
    [:primary-ontology-id   :uuid]
    [:alignment-ontology-id :uuid]]

   ;; -------------------------------------------------------------------------
   ;; S08 — Record an equivalence event
   ;; -------------------------------------------------------------------------
   ;;
   ;; `:kind` is REQUIRED — no default. The enum bounds the allowed
   ;; values; an unknown kind is rejected at the pre-handler gate with
   ;; ::anom/incorrect. No silent kind defaulting — forcing the assertion
   ;; to be deliberate per the slice's acceptance criteria.
   ;;
   ;; The `:ontology-id` is the ALIGNMENT section's id (NOT either
   ;; endpoint's primary section). The endpoints' URIs may reference
   ;; concepts in any sections — the equivalence belongs to the
   ;; alignment.
   :ontology/record-equivalence
   [:map
    [:ontology-id :uuid]
    [:source-uri  :string]
    [:target-uri  :string]
    [:kind        [:enum :same-as :equivalent-class :equivalent-property]]
    ;; Slice I — optional root-traceable observability threaded from the
    ;; deciding cascade verdict (the reconcile path). Legacy/S08 callers omit
    ;; both and record the same clean body they always did.
    [:deciding-tier {:optional true} [:maybe :keyword]]
    [:evidence    {:optional true} equivalence-evidence]]

   ;; SL-B2 — mark a resolve-then-commit WINDOW as durably committed (the
   ;; resume watermark). Emitted after a window lands its concept slice +
   ;; records its equivalences (or after the terminal relationship/V18 commit,
   ;; with the sentinel `:window-index` == `:window-count`).
   :ontology/reconcile-window-committed
   [:map
    [:ontology-id  :uuid]
    [:run-key      :string]
    [:window-index :int]
    [:window-count :int]
    ;; Slice I — optional per-window sizing counts passed from the window loop.
    [:concept-count     {:optional true} :int]
    [:equivalence-count {:optional true} :int]]

   ;; Slice I — record a phase-boundary observability marker.
   :ontology/record-phase-marker
   [:map
    [:ontology-id :uuid]
    [:phase       :keyword]
    [:state       [:enum :started :completed]]
    [:label       {:optional true} [:maybe :string]]]

   ;; -------------------------------------------------------------------------
   ;; S12 — Dedup-cascade verdict command
   ;; -------------------------------------------------------------------------
   ;;
   ;; ONE command runs the full tiered cascade for a candidate pair and
   ;; emits whichever events the verdict requires:
   ;;
   ;;   :verdict :merge              → :ontology/equivalence-recorded
   ;;                                  (+ :ontology/concept-pair-co-occurrence *)
   ;;   :verdict :distinct           → (:ontology/dedup-distinct-recorded *)
   ;;                                  (+ :ontology/concept-pair-co-occurrence *)
   ;;   :verdict :skip               → (:ontology/concept-pair-co-occurrence * ONLY)
   ;;   :verdict :requires-review    → (:ontology/concept-pair-co-occurrence * ONLY)
   ;;
   ;; (*) ME-2 — the pair LEDGER events are write-only (no reader) and gated
   ;; behind the OPT-IN `:persist-pair-ledger?` flag (default FALSE). Every
   ;; verdict ALSO emits the S13 evidence events (one per side).
   ;;
   ;; `:ontology-id` is the PRIMARY section the pair was drawn from.
   ;; `:alignment-ontology-id` (optional) is the alignment section equivalence
   ;; events get tagged to — REQUIRED when the verdict is :merge.
   ;; The Malli `:and` enforces this at the pre-handler gate.
   :ontology/run-dedup-cascade
   [:and
    [:map
     [:ontology-id           :uuid]
     [:alignment-ontology-id {:optional true} :uuid]
     [:a [:map
          [:uri :string]
          [:label :string]
          [:description {:optional true} :string]
          [:type {:optional true} [:enum :class :property :individual]]
          [:broader {:optional true} [:vector :string]]
          [:kind-hint {:optional true} [:enum :same-as :equivalent-class :equivalent-property]]]]
     [:b [:map
          [:uri :string]
          [:label :string]
          [:description {:optional true} :string]
          [:type {:optional true} [:enum :class :property :individual]]
          [:broader {:optional true} [:vector :string]]
          [:kind-hint {:optional true} [:enum :same-as :equivalent-class :equivalent-property]]]]
     [:llm-budget   {:optional true} [:int {:min 0}]]
     [:string-merge-threshold {:optional true} :double]
     [:string-ambiguity-lo    {:optional true} :double]
     [:lsh-jaccard-min        {:optional true} :double]
     ;; S13 — optional source-refs the candidates were drawn from.
     ;; When supplied, the evidence aggregator counts these toward
     ;; the URI's :sources-count + :distinct-sources. When omitted,
     ;; the aggregation still fires (deciding cascade events still
     ;; count as evidence) — source-refs simply don't accumulate.
     [:a-source-ref {:optional true} :string]
     [:b-source-ref {:optional true} :string]
     ;; DTscale-1 — project-once: the caller (dedup-stage) MAY thread the
     ;; per-section disjointness map (from the `:ontology/axioms` projection)
     ;; and the existing concept-evidence map, both projected ONCE per stage,
     ;; so the command does NOT re-project per pair. When omitted the command
     ;; projects them itself (defensive — the command stays self-sufficient).
     [:disjointness {:optional true} [:map-of :string [:set :string]]]
     [:existing-evidence {:optional true} [:map-of :string :any]]
     ;; ME-2 — OPT-IN gate for the write-only pair LEDGERS
     ;; (:ontology/concept-pair-co-occurrence + :ontology/dedup-distinct-recorded).
     ;; No read-model / query / reconcile consumer reads either; they are
     ;; aspirational incremental-dedup ledgers. Default FALSE (threaded FALSE by
     ;; dedup-stage) — a normal build does NOT persist them. A future
     ;; incremental-dedup caller opts in with true. The dedup VERDICT and the
     ;; CONSUMED events (equivalence, S13 evidence) are byte-identical either way.
     [:persist-pair-ledger? {:optional true} :boolean]]]

   ;; S13 — record a field-value contradiction the builder detected.
   ;; The contradiction is MARKED (visible, queryable) — the stored
   ;; field value is NEVER silently overwritten. The slice's
   ;; load-bearing failure mode under test is the overwrite path.
   :ontology/record-concept-contradiction
   [:map
    [:ontology-id     :uuid]
    [:concept-uri     :string]
    [:field           :keyword]
    [:existing-value  [:or :string :int :double :boolean :keyword]]
    [:incoming-value  [:or :string :int :double :boolean :keyword]]
    [:existing-source :string]
    [:incoming-source :string]]

   ;; ME-3 — emit ONE accumulated evidence event per concept at the end of a
   ;; dedup stage (replaces run-dedup-cascade's per-pair emission). The
   ;; :aggregate is the folded per-concept body; the command wraps it in a
   ;; :ontology/concept-evidence-aggregated event verbatim.
   :ontology/record-concept-evidence
   [:map
    [:ontology-id :uuid]
    [:concept-uri :string]
    [:aggregate
     [:map
      [:tier-contributions    [:map-of :keyword :int]]
      [:sources-count         :int]
      [:dedup-decisions-count :int]
      [:evidence-score        :double]
      [:computed-at           :string]
      [:source-refs           {:optional true} [:set :string]]
      [:equivalence-history   {:optional true} [:vector :any]]]]]

   ;; S15 — record a single competency-question evaluation result for an
   ;; ontology. The CQ runner emits ONE command per CQ per evaluation
   ;; run; each command emits one :ontology/cq-evaluated event. The
   ;; ledger projection then aggregates per ontology-id so the
   ;; graph-health metric (pass-rate / unknown-rate / fail-rate) can be
   ;; derived from the projected state on demand.
   :ontology/record-cq-evaluation
   [:map
    [:ontology-id   :uuid]
    [:cq-index      :int]
    [:cq-text       :string]
    [:verdict       [:enum :pass :fail :unknown]]
    [:reasoning     :string]
    [:evidence-uris [:vector :string]]
    [:judged-by?    :boolean]
    [:layer         [:enum :layer-1-structural :layer-2-semantic-exists :layer-3-explicit-unknown]]
    [:gaps          {:optional true} [:vector :string]]]

   ;; EV-4 — the public operation owns orchestration; these commands own facts.
   :ontology/start-evolution-run
   [:map
    [:ontology-id :uuid]
    [:goal :string]
    [:sources [:vector registered-source]]
    [:budget evolution-budget]
    [:retrieval-profile evolution-retrieval-profile]
    [:mandatory-stages [:set evolution-stage]]
    [:max-container-extraction-attempts {:optional true} :int]]

   :ontology/evaluate-evolution-exit
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/evaluate-evolution-exit]]
    [:run-id :uuid]]

   :ontology/reconcile-derived-competency-questions
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/reconcile-derived-competency-questions]]
    [:run-id :uuid]
    [:execution-trace-id :uuid]]

   :ontology/reconcile-competency-question-evaluation
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/reconcile-competency-question-evaluation]]
    [:run-id :uuid]
    [:question-id :uuid]
    [:execution-trace-id :uuid]]

   :ontology/record-container-selection
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/record-container-selection]]
    [:pass-id :uuid]
    [:selected-containers [:vector [:map {:closed false} [:name :string]]]]]

   :ontology/reconcile-container-extraction-attempt
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/reconcile-container-extraction-attempt]]
    [:pass-id :uuid]
    [:container-key :string]
    [:execution-trace-id :uuid]]

   :ontology/record-pre-attempt-execution-failure
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/record-pre-attempt-execution-failure]]
    [:pass-id :uuid]
    [:stage evolution-stage]
    [:execution-trace-id :uuid]
    [:failed-node-id :uuid]]

   :ontology/request-container-extraction-retry
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/request-container-extraction-retry]]
    [:pass-id :uuid]
    [:attempt-id :uuid]]

   :ontology/reconcile-zero-draft-extraction-wave
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/reconcile-zero-draft-extraction-wave]]
    [:pass-id :uuid]
    [:frontier-attempt-ids [:vector :uuid]]]

   :ontology/reconcile-extraction-wave
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/reconcile-extraction-wave]]
    [:pass-id :uuid]]

   :ontology/reconcile-evolution-stage-failure
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/reconcile-evolution-stage-failure]]
    [:run-id :uuid]
    [:failure-id :uuid]]

   :ontology/confirm-evolution-root-failure
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/confirm-evolution-root-failure]]
    [:run-id :uuid]
    [:failure-id :uuid]]

   :ontology/link-evolution-execution
   [:map
    [:run-id :uuid]
    [:execution-trace-id :uuid]
    [:execution-id :uuid]]

   :ontology/record-evolution-stage
   [:map
    [:run-id :uuid]
    [:stage evolution-stage]]

   :ontology/record-fragmentation-finding
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/record-fragmentation-finding]]
    [:run-id :uuid]
    [:identity-scheme
     [:map {:closed true}
      [:entity-type :string]
      [:key-fields [:vector :string]]]]
    [:confidence [:enum :suspected :confirmed]]
    [:evidence
     [:map {:closed true}
      [:kind [:enum :cross-scheme-identity-collision]]
      [:canonical-key :string]]]]

   :ontology/reserve-evolution-budget
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/reserve-evolution-budget]]
    [:run-id :uuid]
    [:dimension [:enum :model-calls :tokens :elapsed-milliseconds
                 :cq-interventions]]
    [:amount :int]
    [:execution-trace-id :uuid]]

   :ontology/start-competency-question-intervention
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/start-competency-question-intervention]]
    [:run-id :uuid]
    [:question-id :uuid]
    [:producer-id :uuid]
    [:reservation-id :uuid]
    [:execution-trace-id :uuid]]

   :ontology/complete-competency-question-intervention
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/complete-competency-question-intervention]]
    [:run-id :uuid]
    [:question-id :uuid]
    [:intervention-id :uuid]
    [:execution-trace-id :uuid]]

   :ontology/close-unanswerable-competency-question
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/close-unanswerable-competency-question]]
    [:run-id :uuid]
    [:question-id :uuid]
    [:intervention-id :uuid]]

   :ontology/declare-competency-question-unanswerable
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/declare-competency-question-unanswerable]]
    [:run-id :uuid]
    [:question-id :uuid]
    [:reason review-reason-string]]

   :ontology/record-competency-question-producer-failure
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/record-competency-question-producer-failure]]
    [:run-id :uuid]
    [:question-id :uuid]
    [:producer-id :uuid]
    [:intervention-id :uuid]
    [:failure-id :uuid]]

   :ontology/record-evolution-budget-exhaustion
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/record-evolution-budget-exhaustion]]
    [:run-id :uuid]
    [:dimension [:enum :model-calls :tokens :elapsed-milliseconds
                 :cq-interventions]]
    [:attempted-amount :int]
    [:execution-trace-id :uuid]]

   :ontology/request-evolution-cancellation
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/request-evolution-cancellation]]
    [:run-id :uuid]
    [:execution-trace-id :uuid]]

   :ontology/resolve-evolution-cancellation
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/resolve-evolution-cancellation]]
    [:run-id :uuid]
    [:execution-trace-id :uuid]
    [:request-id :uuid]
    [:status [:enum :confirmed :lost-race]]]

   :ontology/finalize-evolution-terminal
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/finalize-evolution-terminal]]
    [:run-id :uuid]
    [:execution-trace-id :uuid]
    [:cause [:enum :caller-cancellation :execution-timeout
             :evolution-budget-exhaustion :execution-safety-cap
             :mandatory-stage-failure :review-hold :natural-completion]]
    [:failure-id {:optional true} :uuid]
    [:hold-id {:optional true} :uuid]
    [:request-id {:optional true} :uuid]]

   :ontology/record-keying-proposal
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/record-keying-proposal]]
    [:pass-id :uuid]
    [:proposal keying-proposal]]

   :ontology/offer-prior-model-spec
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/offer-prior-model-spec]]
    [:pass-id :uuid]]

   :ontology/record-carry-forward-decisions
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/record-carry-forward-decisions]]
    [:pass-id :uuid]
    [:prior-revision-id :uuid]
    [:decisions [:vector carry-forward-decision]]]

   :ontology/reconcile-attributed-concept-drafts
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/reconcile-attributed-concept-drafts]]
    [:attempt-id :uuid]]

   :ontology/reconcile-accepted-model-output
   [:map {:closed true}
    [:command/id :uuid]
    [:command/timestamp :any]
    [:command/name [:= :ontology/reconcile-accepted-model-output]]
    [:pass-id :uuid]
    [:authored-execution-trace-id :uuid]
    [:acceptance-execution-trace-id :uuid]]

   :ontology/request-review-hold
   [:map {:closed true}
    [:command/id :uuid] [:command/timestamp :any]
    [:command/name [:= :ontology/request-review-hold]]
    [:review-case-id :uuid] [:reason :string]]

   :ontology/dismiss-review-case
   [:map {:closed true}
    [:command/id :uuid] [:command/timestamp :any]
    [:command/name [:= :ontology/dismiss-review-case]]
    [:review-case-id :uuid] [:reason :string]]

   :ontology/confirm-review-hold
   [:map {:closed true}
    [:command/id :uuid] [:command/timestamp :any]
    [:command/name [:= :ontology/confirm-review-hold]]
    [:run-id :uuid] [:execution-trace-id :uuid]
    [:review-case-id :uuid] [:hold-id :uuid]]

   :ontology/record-review-hold-lost-race
   [:map {:closed true}
    [:command/id :uuid] [:command/timestamp :any]
    [:command/name [:= :ontology/record-review-hold-lost-race]]
    [:run-id :uuid] [:execution-trace-id :uuid]
    [:review-case-id :uuid] [:hold-id :uuid]]

   :ontology/reconcile-review-correction-terminal
   [:map {:closed true}
    [:command/id :uuid] [:command/timestamp :any]
    [:command/name [:= :ontology/reconcile-review-correction-terminal]]
    [:correction-id :uuid] [:run-id :uuid]
    [:execution-trace-id :uuid]]

   :ontology/approve-review-correction
   [:map {:closed true}
    [:command/id :uuid] [:command/timestamp :any]
    [:command/name [:= :ontology/approve-review-correction]]
    [:review-case-id :uuid] [:approval-id :uuid]
    [:corrected-source registered-source]
    [:fresh-budget evolution-budget]]})

;; =============================================================================
;; Query Schemas
;; =============================================================================

(defschemas queries
  {:ontology/get-ontology
   [:map [:ontology-id :uuid]]

   :ontology/list-ontologies
   [:map]

   :ontology/get-budget-reservations
   [:map
    [:run-id :uuid]]

   :ontology/get-attributed-relationship-drafts
   [:map
    [:run-id :uuid]]

   :ontology/get-attributed-model-outputs
   [:map {:closed true}
    [:query/id :uuid]
    [:query/timestamp :any]
    [:query/name [:= :ontology/get-attributed-model-outputs]]
    [:run-id :uuid]]

   :ontology/get-producer-input-ledger
   [:map {:closed true}
    [:query/id :uuid]
    [:query/timestamp :any]
    [:query/name [:= :ontology/get-producer-input-ledger]]
    [:run-id :uuid]]

   :ontology/get-producer-input-intake-failures
   [:map {:closed true}
    [:query/id :uuid]
    [:query/timestamp :any]
    [:query/name [:= :ontology/get-producer-input-intake-failures]]
    [:run-id :uuid]]

   :ontology/get-evolution-competency-questions
   [:map
    [:run-id :uuid]]

   :ontology/get-evolution-competency-question
   [:map
    [:run-id :uuid]
    [:question-id :uuid]]

   :ontology/get-concepts
   [:map
    [:ontology-id {:optional true} [:or :uuid :string]]
    [:scope {:optional true} ontology-scope]
    [:broader-uri {:optional true} :string]
    [:include-narrower? {:optional true} :boolean]]

   :ontology/get-concept
   [:map
    [:ontology-id {:optional true} [:or :uuid :string]]
    [:uri :string]]

   :ontology/get-tree-profile
   [:map
    [:tree-id :uuid]]

   :ontology/find-similar-trees
   [:map
    [:problem-type :string]
    [:required-patterns {:optional true} [:set :string]]
    [:min-success-rate {:optional true} :double]
    [:limit {:optional true} :int]]

   :ontology/find-failure-patterns
   [:map
    [:problem-type :string]
    [:min-frequency {:optional true} :double]]

   :ontology/get-node-type-learnings
   [:map
    [:node-type node-type]]

   :ontology/export-ttl
   [:map
    [:scope {:optional true} ontology-scope]
    [:include-instances? {:optional true} :boolean]
    [:base-uri {:optional true} :string]]

   :ontology/build-context
   [:map
    [:problem-type :string]
    [:required-patterns {:optional true} [:set :string]]]

   ;; Embedding Queries (Phase 4)

   :ontology/semantic-search
   [:map
    [:query :string]
    [:scope {:optional true} ontology-scope]
    [:limit {:optional true} :int]
    [:min-similarity {:optional true} :double]]

   :ontology/hybrid-search
   [:map
    [:query :string]
    [:seed-uris {:optional true} [:vector :string]]
    [:scope {:optional true} ontology-scope]
    [:limit {:optional true} :int]]

   :ontology/get-concept-embedding
   [:map
    [:uri :string]]

   ;; -------------------------------------------------------------------------
   ;; Site Registry Queries (Generic Site Pattern Learning)
   ;; -------------------------------------------------------------------------

   :site/get-site
   [:map
    [:domain :string]]

   :site/get-trusted-sites
   [:map
    [:min-trust {:optional true} :double]  ;; Default 0.5
    [:limit {:optional true} :int]]

   :site/get-site-patterns
   [:map
    [:domain :string]
    [:pattern-type {:optional true} [:enum :navigation :search :extraction :bot-bypass :pagination]]]

   ;; -------------------------------------------------------------------------
   ;; S10 — Lint registry queries
   ;; -------------------------------------------------------------------------

   :ontology/get-validation-report
   [:map
    [:ontology-id :uuid]]

   :ontology/get-violation-history
   [:map
    [:ontology-id :uuid]
    [:shape-id    {:optional true} :keyword]
    [:since       {:optional true} :string]   ;; RFC-3339 lower-bound
    [:until       {:optional true} :string]]  ;; RFC-3339 upper-bound

   :ontology/get-registered-shapes
   [:map
    [:ontology-id :uuid]]

   ;; W1b — list the persisted container-shape verdicts for an ontology-id.
   :ontology/list-container-shapes
   [:map
    [:ontology-id :uuid]]})

;; =============================================================================
;; Evolutionary Ontology Builder - Shared Domain Schemas
;; =============================================================================

(def source-type
  "Types of data sources for evolutionary ontology building"
  [:enum "csv" "sql" "text" "rdf" "json"])

(def match-type
  "Types of entity matches during resolution"
  [:enum "exact" "semantic"])

(def resolution-mode
  "Modes for entity resolution"
  [:enum "batch" "incremental"])

(def schema-element-type
  "Types of schema elements that can be extended"
  [:enum "class" "object-property" "datatype-property"])

(def ttl-format
  "Serialization formats for ontology snapshots"
  [:enum "turtle" "rdf-xml" "json-ld"])

;; =============================================================================
;; Evolutionary Ontology Builder - Event Schemas
;; =============================================================================

(defschemas evolutionary-events
  {;; -------------------------------------------------------------------------
   ;; Source Registry Events
   ;; -------------------------------------------------------------------------

   :evolutionary/source-registered
   [:map
    [:source-id :uuid]
    [:source-uri :string]
    [:source-type source-type]
    [:content-hash :string]                  ;; SHA-256
    [:file-size :int]
    [:namespace :string]
    [:metadata {:optional true} [:map-of :keyword :any]]
    [:registered-at :string]]

   :evolutionary/source-stats-updated
   [:map
    [:source-id :uuid]
    [:concepts-extracted :int]
    [:triples-generated :int]
    [:entities-resolved :int]
    [:updated-at :string]]

   ;; -------------------------------------------------------------------------
   ;; Concept Extraction Events
   ;; -------------------------------------------------------------------------

   :evolutionary/concepts-extracted
   [:map
    [:source-id :uuid]
    [:ontology-id :uuid]
    [:concepts [:vector [:map
                         [:uri :string]
                         [:label :string]
                         [:definition {:optional true} :string]
                         [:entity-type :string]
                         [:alt-labels {:optional true} [:vector :string]]
                         [:source-id {:optional true} :uuid]
                         [:confidence {:optional true} :double]]]]
    [:model-provenance {:optional true} [:maybe :map]]
    [:extracted-at :string]]

   :evolutionary/relationships-extracted
   [:map
    [:source-id :uuid]
    [:ontology-id :uuid]
    [:relationships [:vector [:map
                              [:subject :string]
                              [:predicate :string]
                              [:object :string]
                              [:confidence {:optional true} :double]]]]
    [:extracted-at :string]]

   :evolutionary/schema-extracted
   [:map
    [:source-id :uuid]
    [:ontology-id :uuid]
    [:classes [:vector [:map
                        [:uri :string]
                        [:label :string]]]]
    [:object-properties [:vector [:map
                                  [:uri :string]
                                  [:domain :string]
                                  [:range :string]]]]
    [:datatype-properties [:vector [:map
                                    [:uri :string]
                                    [:domain :string]
                                    [:datatype :string]]]]
    [:extracted-at :string]]

   ;; -------------------------------------------------------------------------
   ;; T-box/A-box Events (OWL Schema + Individuals)
   ;; -------------------------------------------------------------------------

   :evolutionary/tbox-extracted
   [:map
    [:source-id :uuid]
    [:ontology-id :uuid]
    [:classes [:vector [:map
                        [:uri :string]
                        [:label {:optional true} :string]
                        [:description {:optional true} :string]]]]
    [:object-properties [:vector [:map
                                  [:uri :string]
                                  [:label {:optional true} :string]
                                  [:domain {:optional true} :string]
                                  [:range {:optional true} :string]]]]
    [:datatype-properties [:vector [:map
                                    [:uri :string]
                                    [:label {:optional true} :string]
                                    [:domain {:optional true} :string]
                                    [:datatype {:optional true} :string]]]]
    [:extracted-at :string]]

   :evolutionary/abox-extracted
   [:map
    [:source-id :uuid]
    [:ontology-id :uuid]
    [:individuals [:vector [:map
                            [:uri :string]
                            [:type :string]
                            [:label :string]
                            [:properties {:optional true} [:map-of [:or :keyword :string] :any]]]]]
    [:extracted-at :string]]

   ;; -------------------------------------------------------------------------
   ;; Entity Resolution Events
   ;; -------------------------------------------------------------------------

   :evolutionary/entities-resolved
   [:map
    [:ontology-id :uuid]
    [:resolution-mode resolution-mode]
    [:matches [:vector [:map
                        [:source1-uri :string]
                        [:source2-uri :string]
                        [:similarity-score :double]
                        [:match-type match-type]]]]
    [:canonical-map [:map-of :string :string]]
    [:alignment-triples [:vector [:tuple :string :string :string]]]
    [:exact-matches :int]
    [:semantic-matches :int]
    [:resolved-at :string]]

   :evolutionary/canonical-uri-assigned
   [:map
    [:original-uri :string]
    [:canonical-uri :string]
    [:reason :string]
    [:assigned-at :string]]

   ;; -------------------------------------------------------------------------
   ;; Graph Evolution Events
   ;; -------------------------------------------------------------------------

   :evolutionary/graph-merged
   [:map
    [:ontology-id :uuid]
    [:source-ids [:vector :uuid]]
    [:triples-before :int]
    [:triples-after :int]
    [:concepts-added :int]
    [:concepts-merged :int]
    [:merged-at :string]]

   :evolutionary/schema-extended
   [:map
    [:ontology-id :uuid]
    [:extensions [:vector [:map
                           [:uri :string]
                           [:element-type schema-element-type]
                           [:label :string]
                           [:source-id :uuid]]]]
    [:extended-at :string]]

   :evolutionary/ttl-snapshot-created
   [:map
    [:ontology-id :uuid]
    [:snapshot-id :uuid]
    [:format ttl-format]
    [:ttl-string :string]
    [:triple-count :int]
    [:checksum :string]
    [:created-at :string]]

   ;; -------------------------------------------------------------------------
   ;; Build Orchestration Events
   ;; -------------------------------------------------------------------------

   :evolutionary/build-started
   [:map
    [:build-id :uuid]
    [:ontology-id :uuid]
    [:mode resolution-mode]
    [:source-count :int]
    [:config [:map-of :keyword :any]]
    [:started-at :string]]

   :evolutionary/build-completed
   [:map
    [:build-id :uuid]
    [:ontology-id :uuid]
    [:total-sources :int]
    [:total-concepts :int]
    [:total-triples :int]
    [:entities-resolved :int]
    [:duration-ms :int]
    [:completed-at :string]]

   :evolutionary/build-failed
   [:map
    [:build-id :uuid]
    [:ontology-id :uuid]
    [:error :string]
    [:failed-at-stage :string]
    [:failed-at :string]]

   ;; -------------------------------------------------------------------------
   ;; ColBERT Integration Events
   ;; -------------------------------------------------------------------------

   :evolutionary/colbert-indexed
   [:map
    [:ontology-id :uuid]
    [:index-id :uuid]
    [:index-name :string]
    [:colbert-fields [:vector :keyword]]
    [:document-count :int]
    [:indexed-at :string]]

   :evolutionary/colbert-index-updated
   [:map
    [:ontology-id :uuid]
    [:index-id :uuid]
    [:added-document-count {:optional true} :int]
    [:updated-at :string]]

   ;; -------------------------------------------------------------------------
   ;; Embedding Integration Events (for RRF hybrid search)
   ;; -------------------------------------------------------------------------

   :evolutionary/concepts-embedded
   [:map
    [:ontology-id :uuid]
    [:build-id :uuid]
    [:embedded-count :int]
    [:embedding-fields [:vector :keyword]]
    [:model-id :string]
    [:embedded-at :string]]

   :evolutionary/concepts-embedding-updated
   [:map
    [:ontology-id :uuid]
    [:new-embedded-count :int]
    [:total-embedded-count :int]
    [:embedding-fields [:vector :keyword]]
    [:updated-at :string]]})

;; =============================================================================
;; Evolutionary Ontology Builder - Command Schemas
;; =============================================================================

(defschemas evolutionary-commands
  {;; -------------------------------------------------------------------------
   ;; Source Management Commands
   ;; -------------------------------------------------------------------------

   :evolutionary/register-source
   [:map
    [:source-uri :string]
    [:source-type source-type]
    [:content {:optional true} :string]       ;; For text/json sources
    [:namespace {:optional true} :string]
    [:metadata {:optional true} [:map-of :keyword :any]]]

   :evolutionary/check-source-processed
   [:map
    [:source-uri {:optional true} :string]
    [:content {:optional true} :string]]      ;; Compute hash from content

   ;; -------------------------------------------------------------------------
   ;; Extraction Pipeline Commands
   ;; -------------------------------------------------------------------------

   :evolutionary/extract-from-csv
   [:map
    [:source-id :string]
    [:csv-path :string]
    [:config {:optional true} [:map
                               [:entity-column {:optional true} :string]
                               [:entity-type {:optional true} :string]
                               [:description-columns {:optional true} [:vector :string]]
                               [:relationship-columns {:optional true} [:vector :string]]]]]

   :evolutionary/extract-from-text
   [:map
    [:source-id :string]
    [:text :string]
    [:config {:optional true} [:map
                               [:domain {:optional true} :string]
                               [:extract-causal? {:optional true} :boolean]
                               [:max-depth {:optional true} :int]]]]

   :evolutionary/extract-from-sql
   [:map
    [:source-id :string]
    [:db-config [:map
                 [:host :string]
                 [:port :int]
                 [:database :string]
                 [:user {:optional true} :string]
                 [:password {:optional true} :string]]]
    [:config {:optional true} [:map
                               [:include-tables {:optional true} [:vector :string]]
                               [:exclude-tables {:optional true} [:vector :string]]
                               [:include-fks? {:optional true} :boolean]]]]

   ;; -------------------------------------------------------------------------
   ;; Entity Resolution Commands
   ;; -------------------------------------------------------------------------

   :evolutionary/resolve-entities-batch
   [:map
    [:ontology-id :uuid]
    [:source-ids [:vector :string]]
    [:config {:optional true} [:map
                               [:similarity-threshold {:optional true} :double]
                               [:emit-owl-sameAs? {:optional true} :boolean]
                               [:use-type-blocking? {:optional true} :boolean]]]]

   :evolutionary/resolve-entities-incremental
   [:map
    [:ontology-id :uuid]
    [:new-source-ids [:vector :string]]
    [:existing-labels [:vector :string]]       ;; Labels from existing ontology
    [:config {:optional true} [:map
                               [:similarity-threshold {:optional true} :double]
                               [:prefer-existing-uris? {:optional true} :boolean]]]]

   ;; -------------------------------------------------------------------------
   ;; Graph Evolution Commands
   ;; -------------------------------------------------------------------------

   :evolutionary/merge-sources
   [:map
    [:ontology-id :uuid]
    [:source-ids [:vector :string]]
    [:resolution-result [:map
                         [:canonical-map [:map-of :string :string]]
                         [:alignment-triples {:optional true} [:vector [:tuple :string :string :string]]]]]]

   :evolutionary/generate-ttl-snapshot
   [:map
    [:ontology-id :uuid]
    [:format {:optional true} ttl-format]
    [:include-metadata? {:optional true} :boolean]]

   ;; -------------------------------------------------------------------------
   ;; Orchestration Commands
   ;; -------------------------------------------------------------------------

   :evolutionary/build-from-sources
   [:map
    [:sources [:vector [:map
                        [:path {:optional true} :string]
                        [:content {:optional true} :string]
                        [:type source-type]]]]
    [:config {:optional true} [:map
                               [:base-uri {:optional true} :string]
                               [:similarity-threshold {:optional true} :double]
                               [:emit-owl-sameAs? {:optional true} :boolean]]]]

   :evolutionary/evolve
   [:map
    [:ontology-id :uuid]
    [:sources [:vector [:map
                        [:path {:optional true} :string]
                        [:content {:optional true} :string]
                        [:type source-type]]]]
    [:config {:optional true} [:map
                               [:prefer-existing-uris? {:optional true} :boolean]
                               [:similarity-threshold {:optional true} :double]]]]})

;; =============================================================================
;; Evolutionary Ontology Builder - Query Schemas
;; =============================================================================

(defschemas evolutionary-queries
  {:evolutionary/get-source
   [:map
    [:source-id :string]]

   :evolutionary/get-source-by-hash
   [:map
    [:content-hash :string]]

   :evolutionary/was-processed?
   [:map
    [:source-uri {:optional true} :string]
    [:content {:optional true} :string]]

   :evolutionary/all-sources
   [:map
    [:source-type {:optional true} source-type]]

   :evolutionary/get-all-concepts
   [:map
    [:ontology-id :uuid]]

   :evolutionary/get-concepts-by-source
   [:map
    [:source-id :string]]

   :evolutionary/get-concepts-by-type
   [:map
    [:entity-type :string]]

   :evolutionary/get-canonical-uri
   [:map
    [:uri :string]]

   :evolutionary/get-all-canonical-mappings
   [:map
    [:ontology-id {:optional true} :uuid]]

   :evolutionary/get-evolution-state
   [:map
    [:ontology-id :uuid]]

   :evolutionary/get-build-history
   [:map
    [:ontology-id :uuid]
    [:limit {:optional true} :int]]})

;; =============================================================================
;; Read Model Schemas
;; =============================================================================

(defschemas read-models
  {;; -------------------------------------------------------------------------
   ;; Evolutionary Ontology Builder Read Models
   ;; -------------------------------------------------------------------------

   :evolutionary/source-registry
   [:map-of :string                            ;; source-id -> source-entry
    [:map
     [:source-id :string]
     [:source-uri :string]
     [:source-type source-type]
     [:content-hash :string]
     [:file-size :int]
     [:namespace :string]
     [:metadata {:optional true} [:map-of :keyword :any]]
     [:concepts-extracted {:optional true} :int]
     [:triples-generated {:optional true} :int]
     [:entities-resolved {:optional true} :int]
     [:registered-at :string]]]

   :evolutionary/content-hash-index
   [:map-of :string :string]                   ;; content-hash -> source-id

   :evolutionary/concept-graph
   [:map-of :string                            ;; uri -> concept-with-relationships
    [:map
     [:uri :string]
     [:label :string]
     [:definition {:optional true} :string]
     [:entity-type :string]
     [:source-id :string]
     [:alt-labels {:optional true} [:vector :string]]
     [:relationships [:vector [:map
                               [:predicate :string]
                               [:object :string]
                               [:confidence {:optional true} :double]]]]]]

   :evolutionary/canonical-uri-map
   [:map-of :string :string]                   ;; original-uri -> canonical-uri

   :evolutionary/evolution-state
   [:map
    [:ontology-id :uuid]
    [:total-sources :int]
    [:total-concepts :int]
    [:total-triples :int]
    [:schema-extensions [:vector [:map
                                  [:uri :string]
                                  [:element-type schema-element-type]
                                  [:source-id :string]]]]
    [:last-evolved-at {:optional true} :string]]

   ;; -------------------------------------------------------------------------
   ;; Original ORC Optimization Read Models
   ;; -------------------------------------------------------------------------

   :ontology/concepts
   [:map-of :string                       ;; URI -> Concept
    [:map
     [:uri :string]
     [:id :uuid]
     [:label :string]
     [:description :string]
     [:scope ontology-scope]
     [:broader [:set :string]]
     [:narrower [:set :string]]
     [:related [:set :string]]
     [:indicators [:vector :string]]
     [:created-at :string]]]

   :ontology/tree-profile
   [:map
    [:tree-id :uuid]
    [:strengths [:vector [:map
                          [:pattern :string]
                          [:confidence :double]
                          [:evidence-count :int]
                          [:avg-score :double]
                          [:recorded-at {:optional true} :string]
                          ;; Domain-agnostic fields
                          [:context-conditions {:optional true} [:map-of :keyword :any]]
                          [:action-taken {:optional true} [:map
                                                           [:type {:optional true} :string]
                                                           [:target {:optional true} :any]
                                                           [:reason {:optional true} :string]]]
                          [:domain-type {:optional true} :string]
                          [:expected-outcome {:optional true} :string]]]]
    [:weaknesses [:vector [:map
                           [:failure :string]
                           [:subtype {:optional true} :string]
                           [:frequency :double]
                           [:severity severity-level]
                           [:triggers [:vector :string]]
                           [:recorded-at {:optional true} :string]
                           ;; Domain-agnostic fields
                           [:failure-context {:optional true} [:map-of :keyword :any]]
                           [:attempted-action {:optional true} [:map
                                                                [:type {:optional true} :string]
                                                                [:target {:optional true} :any]
                                                                [:reason {:optional true} :string]]]
                           [:domain-type {:optional true} :string]]]]
    [:solves [:vector [:map
                       [:problem-uri :string]
                       [:success-rate :double]
                       [:execution-count :int]]]]
    [:domain-knowledge [:vector [:map
                                  [:id :uuid]
                                  [:description :string]
                                  [:impact-score {:optional true} :double]]]]]

   :ontology/learned-rules
   [:map-of :uuid                          ;; tree-id -> rules vector
    [:vector [:map
              [:rule-id :uuid]
              [:condition [:map-of :keyword :any]]
              [:action [:map-of :keyword :any]]
              [:confidence :double]
              [:success-rate :double]
              [:evidence-episodes [:vector :uuid]]
              [:problem-type :string]
              [:domain-type {:optional true} :string]
              [:extracted-at :string]]]]

   :ontology/node-experiences
   [:map-of node-type                     ;; node-type -> experiences
    [:map-of pattern-type                 ;; pattern-type -> by-effectiveness
     [:map
      [:effective [:vector [:map
                            [:pattern :string]
                            [:metrics [:map-of :keyword :double]]
                            [:evidence-count :int]]]]
      [:ineffective [:vector [:map
                              [:pattern :string]
                              [:metrics [:map-of :keyword :double]]
                              [:evidence-count :int]]]]]]]

   ;; Embedding Read Models (Phase 4)

   :ontology/concept-embeddings
   [:map-of :string                       ;; URI -> embedding data
    [:map
     [:uri :string]
     [:embedding [:vector :double]]
     [:text-embedded :string]
     [:model-id :string]
     [:embedded-at :string]]]

   :ontology/embedding-config
   [:map-of ontology-scope                ;; scope -> model config
    [:map
     [:model-id :string]
     [:dimensions :int]
     [:configured-at :string]]]

   ;; -------------------------------------------------------------------------
   ;; Site Registry Read Models (Generic Site Pattern Learning)
   ;; -------------------------------------------------------------------------

   :site/registry
   [:map
    [:by-domain [:map-of :string          ;; domain -> site
                 [:map
                  [:site-id :uuid]
                  [:domain :string]
                  [:display-name :string]
                  [:category [:enum :corporate :peer-to-peer :aggregator :local]]
                  [:discovered-via [:enum :manual :web-search :referral]]
                  [:url-pattern {:optional true} :string]
                  [:requires-headed {:optional true} :boolean]
                  [:known-challenges {:optional true} [:vector :string]]
                  [:notes {:optional true} :string]
                  [:trust-score :double]
                  [:extraction-count :int]
                  [:last-success-at {:optional true} :string]
                  [:last-failure-at {:optional true} :string]
                  [:registered-at :string]]]]
    [:by-trust [:vector :string]]         ;; domains sorted by trust score
    [:patterns [:map-of :string           ;; domain -> patterns
                [:vector [:map
                          [:pattern-type [:enum :navigation :search :extraction :bot-bypass :pagination]]
                          [:pattern-data [:map-of :keyword :any]]
                          [:confidence :double]
                          [:learned-at :string]]]]]]})
