(ns ai.obney.orc.ontology.core.survey-subbehavior
  "EB2 — the SURVEY subbehavior as a delegatable ORC sheet.

   The FIRST real subbehavior on the EB1 registry/delegation pattern. A
   subbehavior is a first-class composed ORC sheet, built via the DSL +
   `build-workflow!`, registered under a stable name → deterministic sheet-id,
   and invoked from a central evolver tree via `:delegate` (child tick, isolated
   blackboard, mapped `:reads`/`:writes`).

   ## What Survey does (its ONE job)

   Explore a source BY SHAPE — a few specialist-tool calls (V06/V19: csv / sql /
   excel / text) — and emit the frozen PROFILE CONTRACT that characterizes what
   the source is ABOUT, PLUS the EMBED-WORTHY-FIELD signal that EB7 (Embed+Index
   / P2) consumes. It re-houses the proven DT2 Profile logic
   (`discovery-tree/profile-node-prompt` + the focused per-medium tool catalog),
   adding only the embed-field signal.

   ## The reasoning step warrants a repl-researcher (TERMINAL mode)

   Survey genuinely needs an iterative tool-using session (look at the shape,
   sample some rows, characterize), followed by a deterministic code step that
   re-reads representative rows from the registered source. The researcher is
   TERMINAL, not recursive: a few tool calls then `(final! …)`. The
   executor defaults a `:repl-researcher` to RECURSIVE
   (`recursive-mode? (not= false (get-in node [:rlm :recursive?]))`), so terminal
   mode is the EXPLICIT opt-out `:rlm {:recursive? false …}`. Terminal means the
   model's first `(final! …)` returns directly — NO `emit-tree!`, NO F3 Phase-2
   sub-tick. This is exactly the Survey shape: profile, don't build.

   ## C1 (EB1 carry-forward) — the profile crosses `:delegate` PARSED

   The profile contract is a MAP that crosses the `:delegate` seam back to the
   central tree. Two mechanisms keep it a PARSED MAP (and the EB2 live verify
   confirmed it arrives parsed, not as a JSON string):

     1. PRIMARY: the terminal repl-researcher emits a schema-validated
        `:profile-draft` without evidence. A deterministic code node reads rows
        through the registered source contract, attaches them as `:sample`, and
        writes the public `:profile`. `execute-delegate-node` maps that child's
        output to the parent blackboard verbatim.
     2. DEFENSE-IN-DEPTH: the `:profile` write declares a STRUCTURED Malli
        `[:map …]` schema (`profile-contract-schema`), NEVER a bare `:map`. EB1's
        `/inspect-orc` proved a bare `:map` write arrives across `:delegate` as a
        JSON STRING when the value flows through the AI/`:llm` executor coercion
        path (which coerces only STRUCTURED `[:map …]`/`[:map-of …]` schemas). The
        structured schema makes the contract robust if any sub-step ever routes
        the profile through that path, and documents the contract shape.

   ## Re-orchestration, not rewrite (discipline 8) + domain-agnostic (12)

   The per-medium tool catalog + the profiling instruction are re-housed from
   DT2 verbatim through the discovery-tree promotion seam — no fork. The
   profiling INSTRUCTION is medium-agnostic; the only specialization is naming
   which tools to call for csv vs sql vs excel. No vertical/domain knowledge."
  (:require [ai.obney.orc.orc-service.interface :as dsl]
            [ai.obney.orc.ontology.core.discovery-tree :as dt]
            [clojure.string :as str]))

;; =============================================================================
;; The profile contract (re-housed from DT2) + the EB2 embed-field addition
;; =============================================================================

(def embed-field-signal-key
  "The EB2 addition to the DT2 profile contract: the embed-worthy-field signal
   EB7 (Embed+Index / P2) consumes. It names the field(s) whose VALUES carry
   free-text / natural-language meaning worth embedding for late-interaction
   retrieval (a title / name / description / label column) — as opposed to pure
   codes/ids/numbers (which identify but don't carry embeddable semantics).
   Survey produces it at profile time because it already has the source's shape +
   a real sample in hand; producing it here avoids EB7 re-surveying the source."
  :embed-worthy-fields)

(def profile-contract-keys
  "The EB2 Survey profile contract: the DT2-frozen profile keys PLUS the EB2
   embed-worthy-field signal. The frozen DT2 keys are re-used verbatim (no drift)
   from `discovery-tree/profile-contract-keys`."
  (conj (vec dt/profile-contract-keys) embed-field-signal-key))

(def source-value-schema
  "Finite value contract for rows returned by tabular source tools. Row keys are
   normalized separately; values retain their native scalar type."
  [:or :nil :string :int :double :boolean])

(def source-descriptor-schema
  "Specific source descriptor passed to Survey's deterministic sampling step.
   Structured sources carry a path; inline text carries content instead."
  [:map {:closed false}
   [:name {:optional true} [:or :keyword :string :uuid]]
   [:type [:enum :csv :sql :excel :text]]
   [:format {:optional true} [:enum :csv :sql :excel :text]]
   [:path {:optional true} :string]
   [:content {:optional true} :string]
   [:selector {:optional true} [:maybe :string]]])

(def profile-contract-schema
  "C1 + SURVEY-MAP(A) — the STRUCTURED, DESCRIBED Malli `[:map …]` schema for the
   Survey profile contract. This is the load-bearing C1 fix: declared as the
   deterministic `:profile` write's blackboard schema (on BOTH the Survey sheet and the central
   tree), it makes the contract cross the `:delegate` seam as a PARSED MAP rather
   than a JSON string.

   SURVEY-MAP(A): each entry now carries a REAL COLLECTION type (`[:vector …]` /
   `[:map-of …]`) plus a rich `:description` = the key's MEANING + how-to-build +
   a worked EXAMPLE, and the outer map carries a `:description`. This follows the
   reference pattern (bryc `understand_student` / obney-ops
   `transcript_correction`: schema descriptions ONLY, NO JSON-in-prompt). Two
   payoffs: (1) `executor/malli-schema->description` surfaces the build guidance
   through the structured contract (not only the advisory prompt), and (2) the
   real collection types let the PF-1 String→collection salvage trigger if a
   profile field ever arrives as JSON/EDN text.

   Every entry stays `{:optional true}` while leaf values use explicit finite
   scalar/string shapes. The contract freezes the KEY SET + the
   structured-map SHAPE + the per-key COLLECTION type (what C1 + the salvage
   need), NOT the exact leaf value-shape — a consumer reads each field tolerantly.
   `{:closed false}` tolerates extra keys the model may add."
  [:map {:closed false
         :description
         (str "The frozen Survey PROFILE CONTRACT: a real Clojure MAP characterizing "
              "what THIS source is ABOUT — its candidate entities, how rows are "
              "identified, what could scope it, which keys link to other sources, "
              "grain signals, a small real sample, and which fields are worth "
              "embedding. Build every value from the rows you actually sampled; each "
              "value is real Clojure data (vectors, maps, strings), NEVER a JSON/EDN "
              "string.")}
   [:entity-candidates {:optional true}
    [:vector {:description
              (str "The real-world ENTITY TYPES this source is about — one short "
                   "type-description string per candidate. Build from the columns + "
                   "sampled values by asking 'what thing does each row describe?'. "
                   "Example: [\"product\" \"assembly step performed on a product\"].")}
     :string]]
   [:identifying-keys {:optional true}
    [:map-of {:description
              (str "Which field(s) IDENTIFY each entity candidate — a map from an "
                   "entity-candidate string to the field name(s) that key it. Build "
                   "by matching each candidate to the id/code column(s) that make a "
                   "row unique. Example: {\"product\" [\"product-code\"] "
                   "\"task\" [\"task-id\"]}.")}
     :string [:or :string [:vector :string]]]]
   [:scope-fields {:optional true}
    [:vector {:description
              (str "Field names whose values COULD SCOPE / partition the source (a "
                   "region, year, category, version) — one field name per entry. "
                   "Build from columns that slice the population rather than identify "
                   "a row. Example: [\"data-release-year\" \"state\"].")}
     :string]]
   [:linking-keys {:optional true}
    [:vector {:description
              (str "Code/key field names that likely LINK this source to OTHER "
                   "sources (foreign keys, shared codes) — one field name per entry. "
                   "Build from id/code columns that also appear in or reference other "
                   "datasets. Example: [\"product-code\" \"facility-id\"].")}
     :string]]
   [:grain-signals {:optional true}
    [:vector {:description
              (str "Notes on where ROWS are FINER-GRAINED than the entities — one "
                   "note string per signal. Build by spotting when many rows describe "
                   "one entity (a join/bridge table, a per-year row). Example: "
                   "[\"multiple rows per product — one per assembly step\"].")}
     :string]]
   [:sample {:optional true}
    [:vector {:description
              (str "A few REPRESENTATIVE ROW MAPS read verbatim from the source — "
                   "each entry a real map of column-name -> value (NOT a string). "
                   "Build by copying 2-3 rows you sampled. Example: "
                   "[{\"product-code\" \"PRD-4417\" \"title\" \"Left-hand sprocket\"}].")}
     [:map-of :string source-value-schema]]]
   [embed-field-signal-key {:optional true}
    [:vector {:description
              (str "Field name(s) whose VALUES are FREE-TEXT worth embedding for "
                   "semantic retrieval (a name/title/label/description column), NOT "
                   "pure codes/ids/numbers — one field name per entry; empty [] if "
                   "the source is all codes/ids. Judge by the sampled VALUE, not the "
                   "column name. Example: [\"title\" \"task-description\"].")}
     :string]]])

(defn- without-sample-field
  "Derive the model-authored profile contract from the public contract. Sample
   rows are deliberately absent: they are read from the source after reasoning."
  [schema]
  (into (subvec schema 0 2)
        (remove #(= :sample (first %)) (subvec schema 2))))

(def model-profile-contract-schema
  (without-sample-field profile-contract-schema))

(defn- normalize-row-key [key]
  (if (keyword? key) (name key) (str key)))

(defn- normalize-sample-row [row]
  (into {} (map (fn [[key value]] [(normalize-row-key key) value])) row))

(defn attach-mechanical-sample-code
  "Survey's deterministic final step. Replace any model-authored evidence with
   representative rows read through the existing uniform source contract."
  [{:keys [inputs]}]
  (let [{:keys [source profile-draft]} inputs
        rows (dt/mechanical-sample-rows source (:selector source))]
    {:profile (assoc (or profile-draft {})
                     :sample (mapv normalize-sample-row rows))}))

;; =============================================================================
;; The Survey prompt — re-housed DT2 Profile body + the embed-field instruction
;; =============================================================================

(defn- embed-field-block
  "The ONLY EB2 addition to the DT2 profile prompt: instruct the node to also
   surface the embed-worthy-field signal. Domain-agnostic — it asks WHICH fields
   carry free-text meaning worth embedding (by their value SHAPE: prose/name/
   title/description vs code/id/number), naming no domain field."
  []
  (str "\n\n  - EMBED-WORTHY FIELDS: which field(s) hold FREE-TEXT / "
       "natural-language VALUES whose MEANING is worth embedding for semantic "
       "retrieval later — a name, title, label, or description column whose value "
       "is human-readable prose, NOT a pure code / id / number (those identify but "
       "carry no embeddable semantics). Judge by the VALUE you sampled, not the "
       "column name. List the field name(s); empty if the source is all "
       "codes/ids/numbers with no free-text field. This signal is consumed by a "
       "later embed+index step."))

;; -----------------------------------------------------------------------------
;; SD-1 — the shape instruction the model receives is DERIVED from the declared
;; schema, never maintained alongside it.
;;
;; The `:profile` write is VALIDATED against `profile-contract-schema`, whose
;; entries already carry the meaning + how-to-build + a worked EXAMPLE per key.
;; A separately hand-written per-key block in the prompt is a SECOND text for one
;; contract: the two drift, and the drift is invisible because only one of them is
;; ever read by the model. (Measured: the schema said a `:sample` entry is a real
;; map "(NOT a string)" with a worked example; the hand-written line said only
;; "vector of a few representative row maps"; the model returned strings, the
;; source extracted zero concepts, the run produced an empty graph.)
;;
;; So the block below is RENDERED off the schema value at call time: what
;; validates the write is what instructs the write. Nothing here knows any field
;; by name.
;;
;; The renderer is NOT written here. `orc-service`'s
;; `executor/malli-schema->description` already exists for exactly this purpose
;; ("Generate a human-readable description from a Malli schema for AI context")
;; and already surfaces each field's key, its type, its optionality and its
;; declared `:description` — it is the same function the `:llm`/AI executor path
;; uses to describe a structured write, and this schema's own docstring names it
;; as payoff (1) of SURVEY-MAP(A). A SECOND schema→text renderer would be the
;; very disease this slice cures, one level up: two texts for one contract, free
;; to drift. So we resolve and reuse it, and add only prose around it.
;; -----------------------------------------------------------------------------

(defn- resolve-schema-describer
  "Lazy-resolve orc-service's Malli schema → AI-facing description renderer (a
   peer component; resolved at runtime, the same discipline as the source-tool
   and executor resolutions elsewhere in this component)."
  []
  (requiring-resolve
   'ai.obney.orc.orc-service.core.executor/malli-schema->description))

(defn- schema-derived-shape-text
  "The per-key shape instruction, RENDERED from `schema` by orc-service's
   existing schema describer. Every declared field arrives named, typed, marked
   optional, and carrying its declared `:description` (meaning + how-to-build +
   worked example) VERBATIM.

   A field that declares NO `:description` is still NAMED, with its rendered
   TYPE — the describer's own behaviour, not a special case here: the model
   always learns the key exists and what shape it must take."
  [schema]
  ((resolve-schema-describer) schema))

(def ^:private runtime-goal-sentinel
  "The DT2 Profile body interpolates the goal inline. The Survey subbehavior gets
   its goal at RUNTIME as a `:delegate` :reads input (so one per-source sheet
   serves any goal — the goal is not part of sheet identity). We pass this
   sentinel where the DT2 body expects the goal text, then prepend an explicit
   instruction to read the real goal from `(get-input :goal)`. This keeps the DT2
   body re-housed verbatim (no fork) while sourcing the goal from the blackboard."
  "the goal provided to you at runtime as the input key :goal")

(defn survey-prompt
  "The Survey node prompt: the DT2 Profile body (focused, single-purpose, medium-
   agnostic instruction + the per-medium tool catalog) re-housed through the
   discovery-tree promotion seam, PLUS the EB2 embed-worthy-field instruction and
   an explicit instruction to emit ALL the contract keys (incl. the embed signal)
   with `(final! …)`.

   SD-1: the per-key SHAPE block of that final-output instruction is RENDERED
   from `profile-contract-schema` by orc-service's existing schema describer
   (`schema-derived-shape-text`) — the same schema the `:profile` write is
   validated against — so the model is told exactly what it is judged by, and a
   schema edit cannot silently fail to reach it.

   The goal is read at RUNTIME from `(get-input :goal)` (a `:delegate` :reads
   input) so a single per-source sheet serves any goal; `fmt` selects the
   per-medium tool catalog (csv/sql/excel/text). Domain-agnostic (12): no
   vertical knowledge — characterizes ANY source."
  [fmt]
  (str
   "Your GOAL and a SOURCE DESCRIPTOR are provided as runtime inputs. Read the "
   "GOAL with (get-input :goal) and the source descriptor with "
   "(get-input :source-descriptor) before you begin — the GOAL orients what to "
   "look for; the descriptor tells you the source's format + path (explore it via "
   "the granted source-access tools named below).\n\n"
   ;; HARD anti-emit-tree directive — this is a DIRECT tool-use session, not a
   ;; tree-design session. The framework prompt biases toward emit-tree!; the
   ;; Survey job is a few tool calls then finalize. Emitting a tree routes the
   ;; profile through an :llm leaf that returns JSON TEXT, which then crosses the
   ;; :delegate seam as a STRING instead of a parsed map (the C1 failure). So:
   "*** HOW TO RUN THIS NODE (read carefully) ***\n"
   "This is a DIRECT tool-use session, NOT a tree-design session. DO NOT call "
   "(emit-tree! …). DO NOT design a behavior tree. Ignore any general guidance "
   "above about emitting trees as your main loop — for THIS task you call the "
   "source-access tools DIRECTLY (as bare top-level expressions), look at what "
   "they return, then assemble your answer and call (final! …). A couple of tool "
   "calls then (final! …) — that is the whole loop.\n\n"
   "*** EMIT REAL CLOJURE DATA, NOT JSON TEXT ***\n"
   "Build the profile as a real Clojure MAP whose values are real Clojure data "
   "(vectors, maps, strings) and pass it DIRECTLY to (final! {:profile-draft {…}}). Do "
   "NOT serialize it to a JSON string; do NOT wrap it in quotes; do NOT return a "
   "string that looks like JSON. The downstream consumer reads it as a parsed "
   "Clojure map — a JSON/prose STRING is unusable and will be rejected.\n\n"
   ;; Re-house the DT2 focused Profile body verbatim through the promotion seam
   ;; (discipline 8 — no fork). It already carries: the ONE-job framing, the
   ;; per-medium tool catalog, the "sample by shape, do NOT emit-tree, do NOT
   ;; page the whole source, do NOT mint" guidance, the six frozen contract
   ;; fields, and the (final! …) contract block for those six keys. The goal
   ;; slot gets the runtime-read sentinel (the real goal is read above).
   (dt/assemble-node-prompt :profile {:goal runtime-goal-sentinel
                                      :fmt fmt
                                      :include-sample-output? false})
   ;; The EB2 addition: also surface the embed-worthy-field signal.
   "\n\nADDITIONALLY characterize:"
   (embed-field-block)
   ;; OVERRIDE the DT2 contract-block's per-key (final!) shape: THIS node's sole
   ;; declared write is :profile, so the WHOLE contract is ONE map nested under
   ;; :profile. (The DT2 body above lists the per-key contract for the SHAPE of
   ;; the fields; here we say how to package them for final!.)
   "\n\n*** FINAL OUTPUT — the MODEL-AUTHORED contract goes under ONE key, :profile-draft ***\n"
   "Your node's only declared write is :profile-draft. Call (final! {…}) with EXACTLY "
   "one key, :profile-draft, whose value is a MAP containing these fields (a "
   "real Clojure map, NOT a JSON string):\n"
   "  (final! {:profile-draft {" (str/join " " (map (fn [k] (str k " …"))
                                                       (remove #{:sample} profile-contract-keys))) "}})\n"
   "Do NOT emit :sample; ORC reads representative rows directly from the source "
   "after this reasoning step and attaches them to the public :profile.\n"
   ;; SD-1 — RENDERED from the sample-free draft derived from
   ;; `profile-contract-schema`, the very schema this write
   ;; is validated against, by orc-service's existing schema describer. Do NOT
   ;; hand-write shape text here and do NOT write a second renderer: change the
   ;; schema and this instruction changes with it, which is what makes drift
   ;; impossible.
   "where the :profile-draft map is DECLARED as follows — this is the contract your "
   "answer is validated against, so build each value exactly as its entry says "
   "(a trailing ? marks an optional key; each entry's text after the em-dash is "
   "the key's meaning, how to build it, and a worked example):\n"
   (schema-derived-shape-text (without-sample-field profile-contract-schema))
   "\nDo NOT put these keys at the top level of (final! …); they all live INSIDE "
   "the :profile-draft map."))

;; =============================================================================
;; The delegatable Survey sheet — built on the EB1 registry pattern
;; =============================================================================

(defn source-descriptor-string
  "The declared blackboard input handed to Survey. Structured source content is
   addressed by path and explored with granted tools; text content rides inline
   because that medium intentionally has no source-access tools."
  [{:keys [type path content]}]
  (if (= :text type)
    (str "RAW TEXT SOURCE — content follows inline:\n" (or content ""))
    (str "RAW STRUCTURED SOURCE — format " (name type) ", path " path
         ". This source is NOT provided inline; explore it via the granted "
         "source-access tools (sample, never dump).")))

(defn survey-subbehavior-name
  "Canonical registry name for the Survey subbehavior, specialized per medium so
   each format's sheet (and its baked-in `:granted-source` path) is its own
   deterministic, separately-evolvable sheet. `\"<family>/<behavior>@v<N>\"` with
   the medium + a stable path tag folded in so distinct sources never collide on
   one sheet-id (the path is part of the node's baked `:granted-source`, so it is
   part of identity)."
  [{:keys [type path]}]
  (str "ontology-survey/survey@v1-" (name type) "-"
       (format "%08x" (bit-and (hash path) 0xffffffff))))

(defn survey-sheet-id-for
  "Look up the deterministic sheet-id for a Survey subbehavior by its source
   descriptor (pure — no event-store read). The central tree points its
   `:delegate` `:target-sheet-id` here without rebuilding the subbehavior."
  [source]
  (dsl/sheet-id-for-name (survey-subbehavior-name source)))

(defn survey-subbehavior-def
  "The Survey subbehavior workflow definition for ONE structured source.

   Body: a `:repl-researcher` in TERMINAL mode
   (`:rlm {:recursive? false :granted-source {:format … :path …}}`) followed by
   deterministic sample attachment. It explores via the medium's granted tools,
   then `(final! …)` the profile draft. The `:granted-source` is baked in at build time (it carries
   the source path), which is why the registry name is per-source.

   Contract: the researcher reads goal + source descriptor and writes
   `:profile-draft`; the deterministic step reads source + draft and writes the
   structured public `:profile`."
  [{:keys [source model]}]
  (let [{:keys [type path]} source
        nm (survey-subbehavior-name source)]
    (dsl/workflow nm
      (dsl/blackboard {:goal :string
                       :source-descriptor :string
                       :source source-descriptor-schema
                       :profile-draft model-profile-contract-schema
                       ;; C1 — STRUCTURED schema for the map contract that
                       ;; crosses :delegate; NEVER a bare :map.
                       :profile profile-contract-schema})
      (dsl/sequence "survey-root"
        (dsl/repl-researcher "survey"
          :model (or model "google/gemini-3-flash-preview")
          ;; The goal is read at runtime off the blackboard by the node
          ;; ((get-input :goal)); the prompt body is the static focused profile
          ;; body + the per-medium tool catalog for this format.
          :instruction (survey-prompt type)
          :reads [:goal :source-descriptor]
          :writes [:profile-draft]
          ;; A single-file csv/sql/excel source profiles in 2-3 iterations, but a
          ;; DIRECTORY-of-workbooks source (e.g. O*NET's db_30_1_excel, ~50 sheets)
          ;; needs to enumerate + sample across files — 8 was too tight and the
          ;; survey hit "max iterations reached without final!" intermittently
          ;; (:failed-at-survey). Give the directory case headroom; simple sources
          ;; still finalize early so this only helps the borderline case.
          :max-iterations 20
          ;; TERMINAL mode (explicit opt-out of the recursive default) + V06
          ;; granted source-access tools for this medium.
          ;; SURVEY-MAP(B): :allow-emit-tree? false STRUCTURALLY blocks emit-tree!
          ;; for this profiling node. Gemini (marker parsing) can disobey the
          ;; advisory anti-emit-tree prompt and emit a Phase-2 tree whose leaf
          ;; then runs map ops on a stringified profile (String→Associative). With
          ;; the opt-out, a Phase-1 emit-tree! is a HARD re-prompt iteration error,
          ;; never a dispatch — the profile is built by direct tool calls + final!.
          :rlm {:recursive? false
                :allow-emit-tree? false
                :granted-source {:format type :path path}})
        (dsl/code "attach-mechanical-sample"
          :fn "ai.obney.orc.ontology.core.survey-subbehavior/attach-mechanical-sample-code"
          :reads [:source :profile-draft]
          :writes [:profile])))))

(defn register-survey-subbehavior!
  "REGISTER (build, idempotent) the Survey subbehavior sheet for a source and
   return its deterministic sheet-id. Re-registering an unchanged def is a no-op
   (same id). The central evolver tree resolves the name → id via
   `survey-sheet-id-for` and `:delegate`s to it."
  [ctx {:keys [source model]}]
  (dsl/build-workflow! ctx (survey-subbehavior-def {:source source :model model})))
