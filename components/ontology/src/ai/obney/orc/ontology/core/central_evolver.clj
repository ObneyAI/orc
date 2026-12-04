(ns ai.obney.orc.ontology.core.central-evolver
  "EB10 — the CENTRAL evolver loop (the keystone). CQ-satisfaction as the OBJECTIVE.

   This is the RE-ORCHESTRATION slice: it RE-HOUSES DT8's tree-owned adaptive
   CQ-loop + focused-recovery logic and DT9's greenfield-vs-maintain front-of-tree
   decision, and REUSES the deterministic skeleton `build!` (dedup + the S15
   exit-criterion) — but instead of DT1-DT9's INLINE Profile/Model/Transform nodes
   it composes the EB2-EB9 SUBBEHAVIORS via `:delegate`. Nothing here forks the
   subbehaviors or the loop machinery; the new work is the COMPOSITION + the ROUTE.

   ## The central tree (the OBJECTIVE is CQ-satisfaction, not a terminal report)

     :condition greenfield-vs-maintain (re-house DT9 decision)
       → Survey (per source, :delegate ontology-survey/…@v1)
       → derive CQs (Validate+CQ derive, :delegate) + persist ORSD
       → bounded LOOP [
            :map-each sources (delegate Model→Extract; the fixed per-source sheet,
                               optionally :parallel)
            → :code land drafts + delegate Reconcile + delegate Axiom/TBox
            → delegate Embed+Index (guaranteed P2)
            → :code build! (dedup + the S15 exit-criterion)     ; deterministic skeleton
            → run the CQ gate (evaluate-cqs! IN-PROCESS w/ the judge capability —
                               the judge fn CANNOT cross :delegate)
            → :condition on the verdict:
                 pass         → done
                 fail         → ROUTE (ONE adaptive :llm/decision node, :reasoning
                                FIRST: map the failing CQ + graph-health → the
                                subbehavior that closes the gap) → re-invoke FOCALLY
                                → re-gate
                 unanswerable → terminate HONESTLY (no spin, no false-green; reason)
          ]   ; budget-bounded — ALWAYS terminates with a surfaced reason

   ## RE-HOUSE / REUSE (discipline 8 — no fork)

   - The LOOP + the honest-negative ethos + the budget bound + the unanswerable
     detection are DT8's `cq-driven-loop!` SHAPE, re-housed here so each step
     invokes a SUBBEHAVIOR rather than the inline transform node. The DT8 loop's
     `focused-reextract!` re-ran the inline transform node; EB10's ROUTE re-invokes
     the CLOSING SUBBEHAVIOR focally (missing entity → Extract, missing link →
     Reconcile, missing class/attr → Axiom/Model, absent-in-source → terminate).
   - The greenfield-vs-maintain `:condition` is `dt/greenfield-vs-maintain-branch-stub`
     (DT9) — reused verbatim. Maintain short-circuits to the EXPLICIT, NAMED
     `dt/maintain-deferred-stub` (no silent gap, no partial build).
   - `build!` (skeleton) runs UNCHANGED (dedup + S15 exit-criterion + the graph-
     health verdict shape).
   - The CQ gate is the SUBBEHAVIOR's own `run-gate!` (EB8 `evaluate-cqs!` — the S15
     three-layer retrieve-then-judge runner), run IN-PROCESS with the judge
     capability, because the judge is a Clojure FN VALUE that cannot cross the
     `:delegate` blackboard (event-sourced). Survey/Model/Extract/Reconcile/Axiom/
     Embed all cross `:delegate`; the gate's JUDGE does not, so the gate runs
     in-process (the EB8/EB9 fn-value boundary).

   ## The ROUTE — ONE adaptive :llm/decision node (NOT hardcoded phrase matching)

   On a `:failed-cq` verdict the ROUTE reads the FAILING CQ + the graph-health and
   maps the gap to the subbehavior that closes it. It is ONE `:llm`/decision node
   that writes `:reasoning` FIRST (#13). The mapping is the model's reasoning over
   the CQ text + graph-health (NOT a string-equality table, #7/#12). The decision
   space is the closeable subbehaviors + `:terminate` (genuinely-absent-in-source).
   `route-decision` is the injected seam (production wires the real `:llm` route
   node sheet; tests stub the verdict→route mapping deterministically).

   ## Always terminates, never false-greens (#4/#9)

   The loop stops on a gate PASS (`:cq-gate-passed`), on every remaining CQ being
   UNANSWERABLE/terminate-routed (`:all-remaining-unanswerable`), or on budget
   exhaustion (`:budget-exhausted`) — and ALWAYS surfaces a `:termination-reason`.
   An unanswerable/budget termination is `:status :failed-cq` carrying the
   surfaced reason + the unanswered CQs, NEVER a fake `:complete`."
  (:require [ai.obney.orc.orc-service.interface :as dsl]
            [ai.obney.orc.ontology.core.discovery-tree :as dt]
            [ai.obney.orc.ontology.core.deterministic-skeleton :as skeleton]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.core.survey-subbehavior :as survey]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.core.synthesize-vocab-subbehavior :as synth]
            [ai.obney.orc.ontology.core.graph-context-snapshot :as gcs]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.container-select :as csel]
            [ai.obney.orc.ontology.core.reconcile-subbehavior :as reconcile]
            [ai.obney.orc.ontology.core.axiom-tbox-subbehavior :as axiom]
            [ai.obney.orc.ontology.core.embed-index-subbehavior :as embed]
            [ai.obney.orc.ontology.core.validate-cq-subbehavior :as vcq]
            [ai.obney.orc.ontology.core.vocabulary-binding :as vb]
            [ai.obney.orc.ontology.core.commands :as cmds]
            [ai.obney.orc.ontology.core.source-identity :as source-identity]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [clojure.core.async :as async]
            [clojure.set :as set]
            [clojure.string :as str]
            ;; REF-1 — `cp/process-command` RETURNS anomalies (it does not throw
            ;; them), so a recorder that only catches Throwable would report a
            ;; rejected write as recorded. The refusal recorder inspects the
            ;; result.
            [cognitect.anomalies :as anom]))

;; =============================================================================
;; The fixed-composed per-source PIPELINE sheet — Model → Extract via :delegate
;; (the structural :delegate-composition proof; :map-each-able / :parallel-able)
;; =============================================================================
;;
;; The per-source Model → Extract pair is the part of the loop that is a FIXED
;; composition over the subbehaviors (vs. the dynamic land/reconcile/axiom/embed/
;; gate/route steps that read the runtime graph state + the judge). We build it as
;; a real central ORC sheet whose two nodes `:delegate` to the Model + Extract
;; subbehaviors, mapping `:writes`→`:reads` (Model `:model-spec` → Extract) on the
;; ISOLATED child blackboard. The central evolver runs this sheet per source (the
;; `:map-each` over sources; `:parallel` is the executor's per-source concurrency).

;; GC-8 — forward declaration so the fixed pipeline sheet (below) can size its INNER
;; `delegate-extract` `:timeout-ms` to the same cap-scaled budget the OUTER delegate
;; uses (the fn + its knobs are defined later in this ns; resolved at sheet-build
;; time, after ns load). Without this the inner Extract delegate kept a flat 180s and
;; timed out the 25-container serial extract at ~187s BEFORE the outer 810s applied.
(declare model-extract-timeout-ms)

;; MT-2 — the container relevance-RANK subbehavior registrar is defined later in this
;; ns (alongside the other :delegate seams); `register-pipeline-sheets!` (above those
;; defs) registers it, so forward-declare it here (same precedent as the timeout fn).
(declare register-select-rank-subbehavior!)

(def model-extract-pipeline-name
  "Canonical registry name for the fixed Model → Extract per-source pipeline sheet.
   Source-agnostic (Model + Extract are both source-agnostic @v1 sheets), so ONE
   pipeline sheet serves every source — the runtime goal/profile/source are the
   `:reads` inputs."
  "ontology-central/model-extract-pipeline@v1")

(defn model-extract-pipeline-sheet-id-for
  "Pure name→deterministic sheet-id lookup for the Model→Extract pipeline sheet."
  []
  (dsl/sheet-id-for-name model-extract-pipeline-name))

(def default-llm-delegate-timeout-ms
  "MS-5 — the deref-timeout for the SMALL LLM-backed delegates (survey,
   select-rank, synthesize-vocab, derive-CQs, axiom, embed) that previously
   rode `delegate-subbehavior!`'s flat 180s destructuring default. Each is a
   handful of LLM calls (a survey is a recursive-RLM session), so 180s assumed
   a fast provider — on a slow-provider day the survey delegate timed out at
   EXACTLY 180s three times in a row (witnessed live on the incremental
   accretion series), the third member of the flat-180s family after extract
   (GC-8-sized) and reconcile (MS-2-sized). 10 min absorbs provider latency
   while still bounding a genuine hang. The two WORK-SCALED delegates keep
   their derived budgets (`model-extract-timeout-ms`, `reconcile-timeout-ms`)."
  600000)

(defn canonicalize-model-spec-node
  "BUG-B — the pipeline's deterministic TYPE-CANONICALIZATION `:code` node fn. It
   runs BETWEEN Model and Extract on the shared child blackboard: it reads the
   Model's `:model-spec` and the threaded-in `:graph-context` snapshot (the landed
   graph's existing types), snaps any singular/plural (inflection) type variant to
   the ALREADY-LANDED scheme (`vb/canonicalize-model-spec` — same-keying + near-
   inflection-name), and writes the canonicalized `:model-spec` back so Extract
   binds + mints against ONE canonical type per real entity (GC-1 exact-collapse
   across the greenfield + CQ-loop focal re-extract passes).

   It first `extract/normalize-model-spec`s (coerces a C1 string-form
   `:entity-types` to a vector of maps — the SAME coercion the Extract boundary
   does) so canonicalization sees clean data. A nil/EMPTY graph-context (the
   greenfield first-source path, nothing landed yet) is a behavior-preserving
   no-op (nothing to snap against). Pure over its inputs — no Grain, no LLM."
  [{:keys [inputs]}]
  (let [{:keys [model-spec graph-context]} inputs]
    {:model-spec (vb/canonicalize-model-spec
                  (extract/normalize-model-spec model-spec) graph-context)}))

(def ^:private carry-forward-decision-values
  #{:keep :update :retire :uncertain})

(defn- normalized-carry-forward-decision [decision]
  (cond
    (keyword? decision) decision
    (string? decision) (keyword decision)
    :else nil))

(defn- structurally-valid-model-spec? [model-spec]
  (let [entity-types (:entity-types model-spec)
        names (mapv :type entity-types)]
    (and (map? model-spec)
         (vector? entity-types)
         (every? #(and (map? %) (string? (:type %)) (not (str/blank? (:type %))))
                 entity-types)
         (= (count names) (count (set names))))))

(defn- structurally-valid-keying-intents? [intents]
  (and (vector? intents)
       (every? (fn [{:keys [entity-type proposed-keying-fields justification] :as intent}]
                 (and (map? intent)
                      (string? entity-type) (not (str/blank? entity-type))
                      (vector? proposed-keying-fields)
                      (seq proposed-keying-fields)
                      (every? #(and (string? %) (not (str/blank? %)))
                              proposed-keying-fields)
                      (string? justification) (not (str/blank? justification))))
               intents)))

(def ^:private keying-disagreements-schema
  [:vector
   [:map {:closed true}
    [:type :string]
    [:spec-keying [:vector :string]]
    [:vocabulary-keying [:vector :string]]]])

(def ^:private landed-keying-conflicts-schema
  [:vector
   [:map {:closed true}
    [:type :string]
    [:landed-keying [:vector :string]]
    [:proposed-keying [:vector :string]]]])

(defn reconcile-carry-forward-model-spec-node
  "Validate one Model-authored complete current specification and its sibling
   carry-forward ledgers, then compute the vocabulary and landed-keying verdict
   that gates Extract. Pure and total: invalid input returns an attributable
   failure and never rewrites the Model specification. A valid but unresolved
   keying verdict remains a successful code-node result with structured evidence;
   `:carry-forward-status` then makes the following condition fail before Extract."
  [{:keys [inputs]}]
  (let [{:keys [prior-model-spec-revision model-spec carry-forward-decisions
                keying-proposal-intents vocabulary landed-model-spec
                landed-types]} inputs
        decisions (if (vector? carry-forward-decisions)
                    (mapv #(update % :decision normalized-carry-forward-decision)
                          carry-forward-decisions) [])
        intents (if (vector? keying-proposal-intents)
                  keying-proposal-intents [])
        prior-types (if (map? prior-model-spec-revision)
                      (vec (:entity-types prior-model-spec-revision)) [])
        prior-by-type (into {} (map (juxt :type identity)) prior-types)
        current-types (if (map? model-spec) (vec (:entity-types model-spec)) [])
        current-by-type (into {} (map (juxt :type identity)) current-types)
        decision-types (mapv :entity-type decisions)
        decisions-valid?
        (and (vector? carry-forward-decisions)
             (= (count decision-types) (count (set decision-types)))
             (= (set (keys prior-by-type)) (set decision-types))
             (every?
              (fn [{:keys [entity-type decision]}]
                (let [d (normalized-carry-forward-decision decision)
                      prior (get prior-by-type entity-type)
                      current (get current-by-type entity-type)]
                  (and (contains? carry-forward-decision-values d)
                       (case d
                         :keep (= prior current)
                         :uncertain (= prior current)
                         :update (and (some? current) (not= prior current))
                         :retire (nil? current)
                         false))))
              decisions))
        valid? (if (some? prior-model-spec-revision)
                 (and (structurally-valid-model-spec? prior-model-spec-revision)
                      (structurally-valid-model-spec? model-spec)
                      (structurally-valid-keying-intents? intents)
                      decisions-valid?)
                 (and (structurally-valid-model-spec? model-spec)
                      (empty? decisions)
                      (empty? intents)))
        keying-disagreements (when valid?
                               (:disagreements
                                (vb/keying-conformance model-spec vocabulary)))
        landed-keying-conflicts (when valid?
                                  (vb/landed-keying-conflicts
                                   model-spec landed-model-spec landed-types))]
    (if valid?
      {:model-spec model-spec
       :carry-forward-decisions decisions
       :keying-proposal-intents intents
       :carry-forward-reconciled? true
       :keying-disagreements (vec keying-disagreements)
       :landed-keying-conflicts (vec landed-keying-conflicts)
       :carry-forward-status (cond
                               (seq landed-keying-conflicts) :landed-keying-conflict
                               (seq keying-disagreements) :keying-disagreement
                               :else :validated)}
      {:status :failure
       :error {:stage :carry-forward-reconciliation
               :reason :invalid-model-spec-proposal}})))

(defn model-extract-pipeline-def
  "The fixed-composed per-source pipeline sheet: `:delegate` Model → `:delegate`
   Extract, mapping Model's `:model-spec` → Extract's `:reads` on the ISOLATED
   child blackboard.

   Contract (the public `:reads`/`:writes`):
     :reads  [:goal :profile :source]
     :writes [:model-spec :candidate-axioms :embed-fields
              :concept-drafts :relationship-drafts :extraction-report]
   Model writes `:reasoning :model-spec :candidate-axioms` (and `:embed-fields`
   inside the model-spec); we re-surface `:embed-fields` as a top-level write for
   the loop's Embed step. Extract reads `:model-spec :source` and writes the draft
   set. Both delegated sheets must be registered first (the loop registers them)."
  [{:keys [_model _resilient?]}]
  (let [model-sid (model/model-sheet-id-for)
        extract-sid (extract/extract-sheet-id-for)]
    (dsl/workflow model-extract-pipeline-name
      (dsl/blackboard
       {;; public :reads
        :goal :string
        ;; SURVEY-MAP(A) C1-mirror: the delegate-side :profile read schema mirrors
        ;; the Survey sheet's DESCRIBED contract so the Model node sees the same
        ;; per-key build guidance and the profile stays a parsed MAP across :delegate.
        :profile survey/profile-contract-schema
        :source survey/source-descriptor-schema
        ;; GC-6 — the shared discovered vocabulary, delegated IN to the Model so the
        ;; same real entity gets the same canonical type/key across sources. Optional
        ;; ([:maybe …]) so the pre-GC-6 / no-vocab path still runs.
        :vocabulary [:maybe synth/vocabulary-schema]
        ;; GM-1 — the graph-context snapshot (existing entity types + keying + predicates
        ;; + a sample), delegated IN to the Model so it models new data AGAINST the graph
        ;; built so far. Optional ([:maybe …]) so the empty-graph first-source path runs.
        gcs/graph-context-key [:maybe gcs/graph-context-schema]
        ;; SL-A2 — the subordination EVIDENCE (SL-A1 reference signal + treatment
        ;; proposal + optional grain-floor feedback), delegated IN to the Model so
        ;; it models subordinate containers at a non-row grain. Optional ([:maybe …])
        ;; so the no-evidence path is behavior-preserving.
        model/subordination-evidence-key
        [:maybe [:map {:closed false}
                 [:grain-floor-feedback {:optional true} :string]]]
        ;; IK-3a — the identity-KEYING re-ask reason, delegated IN to the Model so its
        ;; ONE re-ask is informed rather than blind. Optional ([:maybe …]) — absent on
        ;; the first attempt and on every conforming path.
        :keying-feedback [:maybe :string]
        ;; GC-9 — the reduced-cap knobs, delegated IN to the Extract step (below) so a
        ;; caller can bound the per-source draft volume for a reduced-cap build.
        ;; Optional ([:maybe …]) so the unset → extract-default path still runs.
        :max-containers [:maybe :int]
        :max-windows [:maybe :int]
        ;; MT-2 — the survey-driven relevance SELECTION (structural pre-filter → LLM
        ;; relevance rank → bounded), delegated IN to the Extract step so the
        ;; orchestrator drives EXACTLY the selected containers. Optional ([:maybe …])
        ;; so the no-selection / csv single-container path falls back to take-cap.
        :selected-containers [:maybe csel/selected-containers-schema]
        :prior-model-spec-revision [:maybe model/model-spec-contract-schema]
        :landed-model-spec [:maybe model/model-spec-contract-schema]
        :landed-types [:maybe [:set :string]]
        ;; Model outputs (cross :delegate as parsed maps — the EB3 C1 schemas)
        :reasoning :string
        :model-spec model/model-spec-contract-schema
        :candidate-axioms model/candidate-axioms-schema
        :carry-forward-decisions model/carry-forward-decisions-schema
        :keying-proposal-intents model/keying-proposal-intents-schema
        :carry-forward-reconciled? :boolean
        :keying-disagreements keying-disagreements-schema
        :landed-keying-conflicts landed-keying-conflicts-schema
        :carry-forward-status :keyword
        ;; Extract outputs
        :concept-drafts extract/concept-drafts-schema
        :relationship-drafts extract/relationship-drafts-schema
        :extraction-report extract/extraction-report-schema})
      (dsl/sequence "model-extract-root"
        ;; STEP 1 — :delegate Model (goal × profile × vocabulary → model-spec +
        ;; candidate-axioms). GC-6 — the shared vocabulary is read into the Model so
        ;; its entity-type naming is constrained to the canonical type/key.
        (dsl/delegate "delegate-model"
          :target-sheet-id model-sid
          ;; GM-1 — also thread the graph-context snapshot into the Model.
          ;; SL-A2 — also thread the subordination evidence + treatment proposal.
          ;; IK-3a — also thread the identity-keying re-ask reason (re-ask only).
          :reads [:goal :profile :vocabulary gcs/graph-context-key
                  model/subordination-evidence-key :keying-feedback
                  :prior-model-spec-revision]
          :writes [:reasoning :model-spec :candidate-axioms
                   :carry-forward-decisions :keying-proposal-intents]
          ;; MS-5b — the LAST flat-180s literal: the Model node is ~10s on a
          ;; fast provider, but on a slow-provider day a single Model call can
          ;; exceed 180s, and every EB9 ladder rung re-pays it (witnessed as a
          ;; 36-min :failed-at-model-extract churn on the accretion series).
          :timeout-ms default-llm-delegate-timeout-ms)
        (dsl/code "reconcile-carry-forward-model-spec"
          :fn "ai.obney.orc.ontology.core.central-evolver/reconcile-carry-forward-model-spec-node"
          :reads [:prior-model-spec-revision :model-spec
                  :carry-forward-decisions :keying-proposal-intents
                  :vocabulary :landed-model-spec :landed-types]
          :writes [:model-spec :carry-forward-decisions
                   :keying-proposal-intents :carry-forward-reconciled?
                   :keying-disagreements :landed-keying-conflicts
                   :carry-forward-status])
        (dsl/condition "carry-forward-reconciliation-passed"
          :check {:key :carry-forward-status :op :eq :value :validated}
          :on-fail :failure)
        ;; STEP 1.5 (BUG-B) — DETERMINISTIC type-canonicalization. Between Model
        ;; and Extract, snap any singular/plural type-name VARIANT the Model just
        ;; declared to the ALREADY-LANDED scheme (from the threaded-in
        ;; :graph-context), so a CQ-loop focal re-extract that names the same
        ;; observation `Occupation Statistics` mints the greenfield-landed
        ;; `occupationstatistic` scheme (GC-1 exact-collapse) instead of forking a
        ;; second scheme. Pure/deterministic (NO LLM, NO pluralization library);
        ;; a nil/empty graph-context (first source) is a no-op.
        (dsl/code "canonicalize-model-spec-types"
          :fn "ai.obney.orc.ontology.core.central-evolver/canonicalize-model-spec-node"
          :reads [:model-spec gcs/graph-context-key]
          :writes [:model-spec])
        ;; STEP 2 — :delegate Extract (model-spec × source → drafts). Reads the
        ;; model-spec Model wrote + STEP-1.5 canonicalized onto the child blackboard.
        (dsl/delegate "delegate-extract"
          :target-sheet-id extract-sid
          ;; GC-9 — cross the reduced-cap knobs onto the Extract sheet (the Extract
          ;; orchestrate node reads :max-containers/:max-windows; unset → its defaults).
          ;; MT-2 — also cross the :selected-containers survey-driven selection so the
          ;; orchestrator drives exactly the selected containers (unset → take-cap).
          :reads [:model-spec :source :max-containers :max-windows :selected-containers]
          :writes [:concept-drafts :relationship-drafts :extraction-report]
          ;; GC-8/GC-13 — the Extract step runs up to default-max-containers
          ;; containers (GC-13: now with BOUNDED CONCURRENCY, was serial); size its
          ;; budget to that work (cap-scaled, = the outer delegate's budget), NOT a
          ;; flat 180s (which cut the 25-container extract at container ~10-11 with 0
          ;; drafts). The budget stays cap-scaled — harmlessly generous under parallel
          ;; extract (the build just finishes sooner). delegate-model above stays 180s
          ;; — the Model node is ~10s.
          :timeout-ms (model-extract-timeout-ms
                       {:max-containers extract/default-max-containers}))))))

(defn register-pipeline-sheets!
  "Register (idempotent) the Model + Extract subbehaviors AND the fixed
   Model→Extract pipeline sheet, returning their deterministic sheet-ids. The
   pipeline `:delegate`s to Model/Extract by their deterministic ids, so they must
   exist first. `resilient?` (EB9) is threaded to Model + Extract."
  [ctx {:keys [model resilient?]}]
  (let [model-sid (model/register-model-subbehavior! ctx {:model model :resilient? resilient?})
        extract-sid (extract/register-extract-subbehavior! ctx {:model model :resilient? resilient?})
        ;; GC-6 — register the synthesize-vocab subbehavior so the real
        ;; `delegate-synthesize-vocab!` seam resolves its sheet by name.
        synth-sid (synth/register-synthesize-vocab-subbehavior! ctx {:model model})
        ;; MT-2 — register the container relevance-RANK subbehavior so the real
        ;; `delegate-select-containers!` seam resolves its sheet by name.
        select-rank-sid (register-select-rank-subbehavior! ctx {:model model})
        pipeline-def (model-extract-pipeline-def {:model model :resilient? resilient?})
        ;; The protected EV-3 definition uses the spec's `:eq` vocabulary while
        ;; the current sheet command schema persists the equivalent `:equals`.
        ;; Adapt only at the persistence boundary; the public definition remains
        ;; the exact behavioral contract inspected by callers.
        pipeline-def
        (update-in pipeline-def [:root-node :children]
                   (fn [children]
                     (mapv (fn [node]
                             (if (= "carry-forward-reconciliation-passed" (:name node))
                               (assoc-in node [:check :op] :equals)
                               node))
                           children)))
        pipeline-sid (dsl/build-workflow! ctx pipeline-def)]
    {:model-sheet-id model-sid
     :extract-sheet-id extract-sid
     :synthesize-vocab-sheet-id synth-sid
     :select-rank-sheet-id select-rank-sid
     :pipeline-sheet-id pipeline-sid}))

;; =============================================================================
;; The ROUTE — one adaptive :llm/decision node (the gap → closing subbehavior map)
;; =============================================================================

(def routable-subbehaviors
  "The decision space the ROUTE node maps a failing CQ + graph-health onto — the
   subbehaviors that can CLOSE a gap, plus `:terminate` for a genuinely-absent-in-
   source CQ. The mapping is the model's reasoning over the CQ text + graph-health
   (NOT a hardcoded phrase table — #7/#12). The four close-paths mirror the handoff:
     :extract   — a MISSING ENTITY the source has but the graph lacks (re-extract).
     :reconcile — a MISSING LINK between entities the graph already holds.
     :axiom     — a MISSING CLASS/ATTRIBUTE constraint (TBox the graph lacks).
     :model     — a MIS-MODELED grain/scope the re-extract needs re-decided first.
     :terminate — the source genuinely lacks the data the CQ needs (honest #4/#9)."
  #{:extract :reconcile :axiom :model :terminate})

(def route-node-name
  "Registry name for the standalone ROUTE :llm/decision sheet (production seam).
   ONE adaptive node, `:reasoning` FIRST (#13), source-agnostic."
  "ontology-central/route-decision@v1")

(defn route-node-sheet-id-for []
  (dsl/sheet-id-for-name route-node-name))

(defn route-prompt
  "The ROUTE node prompt — map a FAILING competency question + the graph-health to
   the subbehavior that CLOSES the gap. The model reasons over the CQ + graph-health
   (NOT a phrase table, #7/#12); `:reasoning` is written FIRST (#13). Domain-
   agnostic (#12) — it names no vertical; it reasons about graph-shape gaps."
  []
  (str
   "*** HOW THIS NODE WORKS (read carefully) ***\n"
   "You are a single ROUTING decision step. You are GIVEN as context a FAILING "
   "competency question (`failing-cq`, a question the built graph could NOT answer) "
   "and the GRAPH-HEALTH metric (`graph-health`, the per-CQ pass/unknown/fail counts "
   "+ rates). You do NOT call tools, you do NOT emit a tree — you THINK over the gap "
   "and DECIDE which ONE focused step is most likely to close it, then PRODUCE the "
   "declared outputs. Ignore any general guidance about tool sessions or "
   "`emit-tree!`.\n\n"
   "*** YOUR OUTPUT — produce these fields, REASONING FIRST (#13) ***\n"
   "  1. `reasoning` — FIRST, before anything else: think through WHY the graph "
   "cannot answer the failing CQ. Is the needed ENTITY missing (the source has it "
   "but it was not extracted)? Is the needed LINK between two entities missing "
   "(both exist but are not connected)? Is a CLASS/ATTRIBUTE-level CONSTRAINT "
   "(disjointness / sub-class / functional key) missing? Was the grain/scope "
   "MIS-MODELED so the right entities were never extracted? Or does the SOURCE "
   "GENUINELY NOT CONTAIN the data the question needs (in which case no re-run can "
   "close it — terminate honestly)? Chain-of-thought BEFORE the decision.\n"
   "  2. `route` — EXACTLY ONE keyword naming the focused step that closes the gap:\n"
   "       :extract   — a MISSING ENTITY the source has but the graph lacks "
   "(re-author + re-apply the per-row extraction).\n"
   "       :reconcile — a MISSING LINK between entities the graph already holds "
   "(re-link / cross-source reconcile).\n"
   "       :axiom     — a MISSING CLASS/ATTRIBUTE CONSTRAINT (a TBox axiom the graph "
   "lacks — disjointness / sub-class / functional).\n"
   "       :model     — a MIS-MODELED grain/scope (re-decide the entity model before "
   "re-extracting).\n"
   "       :terminate — the SOURCE GENUINELY LACKS the data the CQ needs; no re-run "
   "can close it (terminate honestly — do NOT fabricate data, do NOT spin).\n"
   "Emit `route` as a real keyword (one of :extract :reconcile :axiom :model "
   ":terminate), NOT prose and NOT a JSON string."))

(def route-decision-schema
  "Schema for the ROUTE node's `:route` write — a keyword in the decision space.
   Concrete (NOT `:any`) so the `:llm` executor parses it into a real keyword."
  [:enum :extract :reconcile :axiom :model :terminate])

(defn route-node-def
  "The standalone ROUTE :llm/decision sheet — ONE adaptive node, `:reasoning` FIRST.

   Contract:
     :reads  [:failing-cq :graph-health]
     :writes [:reasoning :route]
   `:route` ∈ routable-subbehaviors. Source-agnostic; the central evolver invokes
   it per failing CQ to decide the closing subbehavior (or :terminate)."
  [{:keys [model]}]
  (let [mdl (or model "google/gemini-3-flash-preview")]
    (dsl/workflow route-node-name
      (dsl/blackboard {:failing-cq :string
                       :graph-health vcq/graph-health-schema
                       :reasoning :string
                       :route route-decision-schema})
      (dsl/sequence "route-root"
        (dsl/llm "route"
          :model mdl
          :instruction (route-prompt)
          :reads [:failing-cq :graph-health]
          ;; #13 — :reasoning FIRST (chain-of-thought before the decision).
          :writes [:reasoning :route])))))

(defn register-route-node!
  "Register (idempotent) the ROUTE :llm/decision sheet, returning its sheet-id."
  [ctx {:keys [model]}]
  (dsl/build-workflow! ctx (route-node-def {:model model})))

;; =============================================================================
;; Delegation seams — run a subbehavior via :delegate and read the writes back off
;; the PARENT tick blackboard (discipline 7 — the projection, not the return value)
;; =============================================================================

(def default-delegate-stall-ms
  "PW-1 — the progress-watchdog STALL window: the no-progress span (zero live
   execution-stream envelopes from the delegate tick + its linked children)
   after which a delegate is declared STALLED and cancelled honestly. The
   ratified principle (CONTEXT.md 'Progress watchdog'): abort only when
   progress STOPS, never because a clock ran out while progress continued —
   so slow-but-advancing work finishes, and a genuine stall aborts EARLIER
   than the outer ceiling. A single in-flight LLM call emits nothing mid-call
   (measured slow-provider calls ran ~70s, pathological ones a few minutes),
   so the window must comfortably exceed the longest plausible single call:
   10 min. Runner-overridable like the existing delegate knobs; `:stall-ms`
   is the per-call option on `delegate-subbehavior!`. The existing
   `:timeout-ms` KEEPS its meaning as the outer catastrophic bound — it just
   rarely fires now (the watchdog aborts stalls earlier)."
  600000)

(def ^:private stall-cancel-drain-ms
  "PW-1 — how long the watchdog waits, AFTER cancelling a stalled delegate,
   for the in-flight execute to unblock (streaming/cancel! -> the todo
   processor's deliver-cancellation delivers the completion promise almost
   immediately). Purely a drain bound — the honest stall `:timeout` return
   stands either way, exactly like runtime/execute's own best-effort cancel."
  10000)

(defn execute-with-progress-watchdog
  "PW-1 — run a blocking execute under a PROGRESS watchdog: abort only when
   progress stops (no live-stream envelope for `:stall-ms`), never because a
   clock ran out while progress continued. Injected-capability seams (real
   impls in production `delegate-subbehavior!`, fakes in tests):

     :subscribe! () -> {:events-ch ch :close! fn} | nil | anomaly map
                  the live execution stream for the tick about to be
                  dispatched (call order matters: subscribe BEFORE dispatch
                  so no early events are missed — the watchdog subscribes
                  first, then starts execute).
     :execute!   () -> the blocking execute result map (carries its OWN
                  outer `:timeout-ms` — the unchanged catastrophic bound).
     :cancel!    () -> best-effort cancel of the stalled tick (the existing
                  honest abort path; failures are swallowed).
     :stall-ms   the no-progress window (see `default-delegate-stall-ms`).

   Behavior:
   - DEGRADE SAFELY: when :subscribe! yields no usable stream (nil, anomaly
     map, no :events-ch, or throws), run :execute! plainly — byte-identical
     to the pre-watchdog behavior. Never fail a delegate because the
     watchdog couldn't arm.
   - Completion (any status) beats the watchdog: the result returns as-is
     the moment execute finishes, envelopes or not.
   - Any envelope resets the stall window (an in-flight LLM call emits
     nothing mid-call; the window exceeds the longest plausible single call).
   - A full stall window with NO envelope and execute still pending ->
     :cancel!, brief drain, and the SAME shape today's outer timeout
     produces ({:status :timeout :error ... :duration-ms ...}) with the
     error naming the STALL — downstream `:status` mapping is unchanged.
   - The subscription is closed on EVERY exit path (success, stall, stream
     close, throw): no channel/registry leak across the hundreds of
     delegate calls in a build."
  [{:keys [subscribe! execute! cancel! stall-ms]
    :or {stall-ms default-delegate-stall-ms}}]
  (let [sub (try (subscribe!) (catch Throwable _ nil))
        sub (when (and (map? sub)
                       (not (:cognitect.anomalies/category sub))
                       (:events-ch sub))
              sub)]
    (if-not sub
      ;; Degrade: no watchdog machinery — today's plain blocking execute.
      (execute!)
      (let [events-ch (:events-ch sub)
            close! (or (:close! sub) (fn []))
            start (System/currentTimeMillis)
            done-ch (async/chan 1)
            _fut (future
                   (async/>!! done-ch
                              (try {::result (execute!)}
                                   (catch Throwable t {::error t}))))
            unwrap (fn [{::keys [result error]}]
                     (if error (throw error) result))]
        (try
          (loop []
            (let [[v ch] (async/alts!! [done-ch events-ch (async/timeout stall-ms)]
                                       :priority true)]
              (cond
                ;; Execute finished (any status) — completion beats the watchdog.
                (= ch done-ch)
                (unwrap v)

                ;; Stream envelope: progress -> reset the window and keep
                ;; waiting. A closed stream (nil) means the tick reached a
                ;; terminal state (:stream-closed emitted) — the bounded
                ;; execute result is imminent; just wait for it.
                (= ch events-ch)
                (if (nil? v)
                  (unwrap (async/<!! done-ch))
                  (recur))

                ;; A full stall window with zero envelopes and execute still
                ;; pending: a genuine stall. Cancel honestly (the existing
                ;; abort path — only the TRIGGER changed), drain briefly
                ;; (deliver-cancellation unblocks the waiting deref), and
                ;; return the SAME shape today's outer timeout produces.
                :else
                (do (try (cancel!) (catch Throwable _ nil))
                    (async/alts!! [done-ch (async/timeout stall-cancel-drain-ms)]
                                  :priority true)
                    {:status :timeout
                     :error (str "delegate stalled: no execution events for "
                                 (quot stall-ms 1000) "s — cancelled")
                     :duration-ms (- (System/currentTimeMillis) start)}))))
          (finally (close!)))))))

(def reconcile-error-max-chars
  "MS-4 — the bound on an error string carried in a source-report /
   focal-close / recovered-delegate return. The FULL error lives in the
   node-execution events; the report carries a readable prefix so forensics
   never require decoding those giant payloads (the live accretion series'
   reconcile :failure was unreadable — a targeted 8g es/read OOMed on the
   fressian decode of the node event that held the error). Named, never a
   magic literal. (Moved above `delegate-subbehavior!` for PF-1's recovery;
   value and semantics unchanged.)"
  500)

(defn- bounded-error-str
  "MS-4 — the error as a BOUNDED string: a string error is kept verbatim
   (truncated to `reconcile-error-max-chars`); a non-string error (anomaly
   map, ex-data) travels as its pr-str prefix; nil stays nil."
  [error]
  (when (some? error)
    (let [s (if (string? error) error (pr-str error))]
      (subs s 0 (min (count s) reconcile-error-max-chars)))))

(def recover-delegate-error-max-ticks
  "PF-1 — the bound on how many descendant ticks the nil-error recovery walks.
   A delegation is one central tick → one child tick (→ occasionally an RLM
   Phase-2 grandchild), so 32 is generous headroom, not a scan."
  32)

(defn- recover-failing-leaf-error
  "PF-1 — recover the REAL error for a non-:success delegate result that
   reached the seam with `:error nil` (the live incident: the RLM terminal
   path returns the failed tree's error only as `:phase2-error`, so no
   `:error` rides the leaf-completion → root → child-tick → delegate chain,
   and the pipeline report said `:failed-at-survey :error nil`).

   Reads the tick LINEAGE's `:sheet/node-execution-completed` events:
   1. the central tick's own `:sheet/tree-tick-started` event id is the
      time cursor — every event of this delegation (child + grandchild
      ticks) has a LATER uuid-v7 id, so the tenant-wide tree-tick-started
      read is bounded to this run's window, never the whole store;
   2. descendant ticks come from `:parent-tick-id` on the started events
      (transitive, bounded by `recover-delegate-error-max-ticks`);
   3. per-tick completions are tag+type-scoped reads; the first (earliest)
      failing event carrying `:error` is the root cause — distinct errors
      are joined (bounded per MS-4) when several leaves failed.

   Failure-path-only (never on :success), and NEVER throws — anything
   unrecoverable returns nil so the caller's nil-error shape is unchanged."
  [ctx tick-id]
  (try
    (let [event-store (:event-store ctx)
          tenant-id (:tenant-id ctx)]
      (when (and event-store tenant-id tick-id)
        (let [root-started (first (into [] (es/read event-store
                                             {:tenant-id tenant-id
                                              :tags #{[:tick tick-id]}
                                              :types #{:sheet/tree-tick-started}})))
              cursor (:event/id root-started)
              descendant-ticks
              (when cursor
                (let [started (into [] (es/read event-store
                                         {:tenant-id tenant-id
                                          :types #{:sheet/tree-tick-started}
                                          :after cursor}))
                      children-of (reduce (fn [acc e]
                                            (if-let [p (:parent-tick-id e)]
                                              (update acc p (fnil conj []) (:tick-id e))
                                              acc))
                                          {} started)]
                  (loop [frontier [tick-id] acc [] seen #{tick-id}]
                    (if (or (empty? frontier)
                            (>= (count acc) recover-delegate-error-max-ticks))
                      acc
                      (let [nxt (->> frontier
                                     (mapcat children-of)
                                     (remove seen)
                                     distinct
                                     vec)]
                        (recur nxt (into acc nxt) (into seen nxt)))))))
              lineage (cons tick-id (or descendant-ticks []))
              errors (->> lineage
                          (mapcat (fn [t]
                                    (into [] (es/read event-store
                                               {:tenant-id tenant-id
                                                :tags #{[:tick t]}
                                                :types #{:sheet/node-execution-completed}}))))
                          (filter #(and (some? (:error %))
                                        (not= :success (:status %))))
                          (sort-by :event/timestamp)
                          (map (comp bounded-error-str :error))
                          distinct)]
          (when (seq errors)
            (str/join " | " (take 3 errors))))))
    (catch Throwable _ nil)))

(defn delegate-subbehavior!
  "Run a subbehavior sheet via a CENTRAL `:delegate` tree and read its `:writes`
   back off the PARENT tick blackboard from the projection (discipline 7 — NOT the
   `execute` return value). This is the production delegation seam every subbehavior
   step uses: it builds a thin one-node central `:delegate` sheet for the target,
   executes it with the mapped `:reads`, and returns `{:status … :outputs {…}}`.

   `central-name` is a stable per-target name; `bb-schema` is the central tree's
   blackboard (declaring the SAME key names + schemas as the target — `:delegate`
   maps by name, and the structured schemas keep the contract parsed across the
   seam). `inputs` is the string-keyed `:reads` map dsl/execute wants.

   The judge-fn (a Clojure fn value) CANNOT cross `:delegate` (event-sourced
   blackboard) — so a step needing the judge (the CQ gate) does NOT use this seam;
   it runs in-process (see `run-cq-gate!`).

   PW-1 — the wait runs under `execute-with-progress-watchdog`: the central
   tick's live stream (which covers the target subbehavior's linked child
   ticks) is the progress signal; `:stall-ms` (default
   `default-delegate-stall-ms`) is the no-progress window; the UNCHANGED
   `:timeout-ms` stays the outer catastrophic bound. When no stream is
   available the delegate degrades to today's plain blocking execute."
  [ctx {:keys [central-name target-sheet-id bb-schema reads writes inputs timeout-ms
               stall-ms]
        :or {timeout-ms 180000
             stall-ms default-delegate-stall-ms}}]
  (let [central-id (dsl/build-workflow!
                    ctx (dsl/workflow central-name
                          (dsl/blackboard bb-schema)
                          (dsl/sequence "central-root"
                            (dsl/delegate "to-subbehavior"
                              :target-sheet-id target-sheet-id
                              :reads (vec reads)
                              :writes (vec writes)
                              :timeout-ms timeout-ms))))
        tick-id (random-uuid)
        result (execute-with-progress-watchdog
                {:stall-ms stall-ms
                 ;; Subscribe BEFORE dispatch (the watchdog calls subscribe!
                 ;; first, then starts execute!) so no early events are missed.
                 ;; Light envelopes: node lifecycle/RLM activity is the signal,
                 ;; values are not needed. TTL outlives the outer bound so the
                 ;; hub's backstop close can't beat a legitimate slow run.
                 :subscribe! (fn [] (dsl/subscribe-execution
                                     ctx tick-id
                                     :include-values? false
                                     :ttl-ms (+ timeout-ms 60000)))
                 :execute! (fn [] (dsl/execute ctx central-id inputs
                                               :timeout-ms timeout-ms
                                               :tick-id tick-id))
                 ;; The existing honest abort path (cascades to child ticks;
                 ;; deliver-cancellation unblocks the waiting deref).
                 :cancel! (fn [] (dsl/cancel! ctx tick-id))})
        ;; Discipline 7: read the delegate's :writes back off the PARENT tick
        ;; blackboard from the projection. Under the storage-amplification
        ;; design that projection holds METADATA only (no :value) — the values
        ;; are canonical in the tick's :sheet/execution-value-written log — so
        ;; resolve them through value-log for the declared :writes keys.
        parent-bb (dsl/get-tick-blackboard ctx tick-id)
        resolved (dsl/value-log-resolve-values
                  ctx (:tenant-id ctx) tick-id parent-bb (vec writes))
        outputs (reduce (fn [acc k] (assoc acc k (get resolved k)))
                        {} writes)]
    {:status (:status result)
     :tick-id tick-id
     :outputs outputs
     ;; PF-1 — a non-:success result whose :error is nil (the RLM terminal
     ;; path's `:phase2-error`-only return erases it) recovers the failing
     ;; leaf's error from the tick lineage's node-execution events, so a
     ;; `:failed-at-survey` report carries the real diagnosis instead of nil.
     ;; The status mapping / return contract is otherwise unchanged; nothing
     ;; recoverable keeps nil.
     :error (or (:error result)
                (when (not= :success (:status result))
                  (recover-failing-leaf-error ctx tick-id)))}))

;; ------- the per-subbehavior production delegation seams (default fns) --------

(defn delegate-survey!
  "Production Survey seam: register the per-source Survey sheet + `:delegate` it.
   Returns `{:status … :profile <map>}`.

   MS-5 — sized `:timeout-ms` (`default-llm-delegate-timeout-ms`) instead of the
   flat 180s default, which cut a slow-provider survey three times running."
  [ctx {:keys [source goal model]}]
  (let [sub-id (survey/register-survey-subbehavior! ctx {:source source :model model})
        r (delegate-subbehavior!
           ctx {:central-name (str "ontology-central/survey-" (name (:type source)) "@v1")
                :target-sheet-id sub-id
                :timeout-ms default-llm-delegate-timeout-ms  ;; MS-5 — not the flat 180s
                :bb-schema {:goal :string
                            :source-descriptor :string
                            :source survey/source-descriptor-schema
                            :profile survey/profile-contract-schema}
                :reads [:goal :source-descriptor :source]
                :writes [:profile]
                :inputs {"goal" goal
                         "source-descriptor" (survey/source-descriptor-string source)
                         "source" source}})]
    {:status (:status r)
     :profile (get-in r [:outputs :profile])
     :tick-id (:tick-id r)
     :error (:error r)}))

(def default-per-container-budget-ms
  "GC-8 — the per-container time budget the Model→Extract delegate sizes its
   deref-timeout against. The Extract orchestrator runs up to
   `extract/default-max-containers` containers SERIALLY (`extract_subbehavior.clj`
   `orchestrate-extract-containers` — a `mapv`, NOT parallel), each ~6-22s PLUS the
   EB9 resilience cascade's extra LLM calls on a `:failure` container. This budget
   (30s) covers the observed worst-case ~22s container + that cascade + margin, so
   `(cap × this)` sizes the OUTER delegate deref-timeout to the realistic serial
   work instead of the flat 180s `delegate-subbehavior!` default — which cut the
   build at container ~10-11 and landed 0 drafts at `:failed-at-model-extract`.
   Named + overridable (mirrors `default-max-containers` / `default-max-extract-
   windows`) so the budget is legible + tunable, not a magic literal. DERIVE the
   budget from the cap (below) so it stays correct if the cap changes — do NOT bump
   a literal.

   RECALIBRATED 30s → 60s (2026-07-11): the 30s figure was measured under SERIAL
   extraction with a fast provider. Since then (a) GC-13 made container extraction
   concurrently bounded — the cap-scaled ceiling is margin, not pacing (`central
   -evolver` caller note: 'harmlessly generous under parallel extract — the build
   just finishes sooner'), and (b) the 13.5-min ceiling FIRED on two real uncapped
   O*NET runs (2026-07-08, 2026-07-11 — provider-latency variance + the EB9
   resilience cascade's extra calls on :failure containers), killing 50-80 min
   multi-source builds at :failed-at-model-extract with real drafts on the floor.
   The ceiling exists to prevent HANGS, not to cut slow-but-working extraction;
   60s/container (25-container ceiling: 26 min) absorbs a slow-provider day while
   still bounding a genuine hang."
  60000)

(def model-extract-overhead-budget-ms
  "GC-8 — the Model node + delegation/parse overhead allowance ADDED to the
   serial-container budget (the Model node alone is ~10s; `:delegate` build/execute
   + blackboard read-back add a little). Keeps a small source's ceiling comfortably
   above its real ~12s without depending on a per-container term."
  60000)

(defn model-extract-timeout-ms
  "GC-8 — DERIVE the Model→Extract delegate's deref-timeout from the container cap:
   `(cap × default-per-container-budget-ms) + model-extract-overhead-budget-ms`.
   It SCALES with the cap (a larger `:max-containers` → a larger ceiling), so the
   budget tracks the real serial work rather than a flat 180s. Absent
   `:max-containers`, resolves the cap to `extract/default-max-containers` (NOT a
   hardcoded 25) — the same value the Extract orchestrator reads. Pure + public so
   the budget is assertable (and behavior-preserving: a 1-container source's ceiling
   is `(1 × 30s) + 60s = 90s`, far above its real ~12s, so the ceiling never fires)."
  [{:keys [max-containers]}]
  (let [cap (or max-containers extract/default-max-containers)]
    (+ (* cap default-per-container-budget-ms)
       model-extract-overhead-budget-ms)))

(def max-vocabulary-recovery-retries
  "MT-7d — the BOUND on the vocabulary-recovery retry in `delegate-model-extract!`:
   at most N re-runs of the pipeline delegate when a failure's read-back
   model-spec normalizes to an EMPTY vocabulary (the diagnosed transient C1
   `:delegate`-crossing loss — the Model authors `:entity-types` but they arrive
   degraded to `[]` while sibling fields survive; an immediate re-run typically
   recovers).

   MT-9 — raised 1 → 3 (4 total attempts). The retry mechanism is probe-confirmed
   to fire and recover, but the per-attempt C1 loss rate is high (~0.4–0.6), so a
   double loss at bound=1 killed ~1-in-3 comprehensive runs at
   `:failed-at-model-extract`; 4 attempts drop the all-empty rate to ~6–13%. This
   is the interim reliability lever while the durable SIO `[:vector [:map]]`
   parse root fix is queued.

   After N empty-vocabulary failures the HONEST failure is returned — the MT-7a
   loud stop stands on recurrence (#5); the exhausted retry count is surfaced;
   never an unbounded loop."
  3)

(def max-keying-reask-attempts
  "IK-3a (component-ADR-0002) — the BOUND on the IDENTITY-KEYING re-ask in
   `delegate-model-extract!`: a model-spec whose Identity keying scheme disagrees
   with the shared discovered vocabulary's scheme for the SAME type earns exactly
   ONE re-ask, then the source fails honestly (`:failed-at-keying-gate`).

   DELIBERATELY NOT `max-vocabulary-recovery-retries`. That bound (3) exists for a
   transient C1 `:delegate`-crossing LOSS, where re-running identical inputs is
   the recovery. This one bounds a MODELLING DISAGREEMENT the Model is told about
   and asked to correct — ADR-0001's ratified shape for entity-type names is 'one
   re-ask on mismatch, then honest per-container failure', and ADR-0002 carries it
   forward verbatim to the fields that mint the URI. Two different decisions that
   happen to live at the same seam; they are not collapsed into one constant."
  1)

;; ---------------------------------------------------------------------------
;; IK-4 — the LANDED-KEYING inputs, read from REAL STATE.
;;
;; The refusal is only as real as its inputs. Both are read here, in the
;; production caller, and threaded into `delegate-model-extract!`:
;;   - the LANDED KEYING, in FIELD NAMES, from IK-1's persisted Model-spec
;;     revision for this (ontology, source). Deliberately NOT from the
;;     graph-context snapshot: that snapshot carries URI SAMPLES, so comparing
;;     against it could only compare keying ARITY (`same-keying?`'s weak
;;     fallback), which would call two DIFFERENT single-field schemes "the same"
;;     and wave the exact fragmentation through.
;;   - the LANDED TYPES, from the graph the build is accreting into (uncapped —
;;     see `gcs/landed-entity-types`).
;; ---------------------------------------------------------------------------

(defn model-spec-source-id
  "IK-4 — the stable STRING identity of a `source` for the (ontology-id,
   source-id)-keyed Model-spec revision stream (ADR-0002: the spec is persisted
   append-only per (ontology, source)). Built from the source's OWN descriptor —
   its `:type` and `:path`, the same two fields the container-shape record
   already identifies a source by — joined with a fixed separator, so the SAME
   source re-processed in a later pass reads back the revision its earlier pass
   recorded. nil when the descriptor carries neither (no identity → nothing to
   record against, and nothing to read). Domain-agnostic, no per-source rule.
  Pure + total."
  [source]
  (source-identity/source-id source))

(defn landed-model-spec-for
  "IK-4 — the Model-spec BODY the given (ontology, source) last recorded, or nil
   when no revision has ever been recorded (a first pass — nothing landed to
   conflict with). Reads IK-1's projection; NON-MUTATING. Skipped (nil) when
   `ctx` carries no `:event-store` or the source has no derivable identity, so a
   harness injecting fakes degrades to the pre-IK-4 behavior rather than throwing."
  [ctx ontology-id source]
  (when (and ontology-id (:event-store ctx))
    (when-let [sid (model-spec-source-id source)]
      (:body (rm/get-current-model-spec ctx ontology-id sid)))))

(defn landed-minting-model-spec-for
  "EV-3F — reconstruct the identity declarations that actually minted the
   concepts currently landed in `ontology-id`.

   Each source-extracted Concept owns an immutable `:minting-revision-id`; the
   corresponding append-only EV-1 revision body, rather than the mutable current
   Source revision, is therefore the authority for that concept's landed keying.
   Manual/legacy concepts legitimately have no Minting pointer; for those alone,
   `pointer-free-spec` preserves the pre-EV-3F current-revision baseline without
   assigning or guessing a pointer. A present but unresolvable pointer never
   falls back to mutable current state.

   The returned Model-spec-shaped value contains only declarations selected for
   real landed concepts. Repeated concepts minted by the same declaration are
   deduplicated without changing declaration order.

   Read-only over the Concept and Model-spec revision projections. nil means no
   resolvable minting declaration was present."
  [ctx ontology-id pointer-free-spec]
  (let [declarations
        (->> (rm/get-concepts ctx {:ontology-id ontology-id})
             (keep
              (fn [{:keys [minting-revision-id type uri]}]
                (let [revision-body
                      (if minting-revision-id
                        (when-let [{revision-ontology-id :ontology-id
                                    revision :revision}
                                   (rm/get-model-spec-revision ctx minting-revision-id)]
                          (when (= ontology-id revision-ontology-id)
                            (:body revision)))
                        pointer-free-spec)
                      revision-types (vb/canonical-types revision-body)
                      concept-type (or type (some-> uri gcs/uri-scheme))
                      canonical-type (vb/resolve-entity-type
                                      revision-types concept-type)]
                  (some #(when (= canonical-type (:type %)) %)
                        revision-types))))
             distinct
             vec)]
    (when (seq declarations)
      {:entity-types declarations
       :scope-filter nil
       :edges []
       :embed-fields []
       :linking-keys []})))

(defn record-model-spec-revision!
  "IK-4 — persist the ACCEPTED Model-spec for this (ontology, source) as an
   append-only IK-1 revision, so the NEXT pass over this source can read the
   keying its concepts landed under. This is the WRITE half of the landed-keying
   refusal: without it `landed-model-spec-for` is nil forever and the refusal can
   never fire in production.

   It records; it decides nothing and changes nothing (IK-1's side-channel
   discipline). Only the persisted contract's own keys are sent — the revision
   body is a CLOSED schema, so a spec carrying extra top-level keys would be
   rejected wholesale; selecting the contract keys records what the schema holds
   rather than losing the revision entirely.

   Best-effort, mirroring the container-shape record: skipped entirely when `ctx`
   has no `:event-store`, no ontology-id, no source identity or no spec. Returns
   `{:recorded? bool}` (plus `:error` / `:reason`) so the outcome is SURFACED on
   the source's result — never a silent inert gate."
  [ctx ontology-id source model-spec]
  (let [sid (model-spec-source-id source)
        ;; SHAPE-only coercion for the CLOSED revision schema, which rejects the
        ;; whole revision (and would leave the gate permanently inert) over a
        ;; container-type mismatch: a sequential that arrived as a LIST must be a
        ;; VECTOR, and a `:type` that arrived as a KEYWORD must be a STRING. No
        ;; value is invented, renamed or dropped — an absent key STAYS absent
        ;; (writing `nil` over it would itself fail the schema), and the keying
        ;; fields are persisted exactly as authored.
        vecify (fn [v] (if (and (sequential? v) (not (vector? v))) (vec v) v))
        stringify-type (fn [v] (cond (string? v) v
                                     (keyword? v) (name v)
                                     (some? v) (str v)
                                     :else v))
        entry (fn [e]
                (if (map? e)
                  (cond-> e
                    (contains? e :uri-keying-fields) (update :uri-keying-fields vecify)
                    (contains? e :type) (update :type stringify-type))
                  e))
        body (-> (select-keys model-spec
                              [:entity-types :scope-filter :edges :embed-fields :linking-keys])
                 (update :entity-types (fn [ets] (when ets (mapv entry (vecify ets)))))
                 (update :edges vecify)
                 (update :embed-fields vecify)
                 (update :linking-keys vecify)
                 (->> (into {} (remove (comp nil? val)))))]
    (cond
      (not (and ontology-id (:event-store ctx))) {:recorded? false :reason :no-store}
      (nil? sid) {:recorded? false :reason :no-source-identity}
      ;; nothing keyable to record — a revision declaring no usable entity type
      ;; carries no keying, so it can neither be conflicted with nor read back.
      (empty? (vb/canonical-types model-spec)) {:recorded? false :reason :no-model-spec}
      :else
      (try
        ;; REG-3 — `cp/process-command` RETURNS anomalies; it does not throw them.
        ;; An unknown command, a pre-handler Malli rejection and an event-store
        ;; append failure all come back as `::anom/category` ON THE RESULT. The
        ;; earlier shape discarded that result and answered `:recorded? true`, so
        ;; a refused write reported success while NOTHING LANDED — the exact
        ;; false-green this arc exists to abolish. A catch alone cannot see it.
        (let [recording-id (random-uuid)
              result (cp/process-command
                      (assoc ctx :command {:command/name :ontology/record-model-spec
                                           :command/id recording-id
                                           :command/timestamp (time/now)
                                           :ontology-id ontology-id
                                           :source-id sid
                                           :body body}))]
          (if-let [category (::anom/category result)]
            {:recorded? false :reason :command-rejected
             :error (or (::anom/message result) (str category))}
            (let [events (into []
                               (es/read (:event-store ctx)
                                        {:tenant-id (:tenant-id ctx)
                                         :types #{:ontology/model-spec-recorded}
                                         :tags #{[:model-spec-recording
                                                  recording-id]}}))]
              (if (= 1 (count events))
                {:recorded? true
                 :source-id sid
                 :revision-id (:event/id (first events))}
                {:recorded? false
                 :reason :recording-readback-failed
                 :error (str "Expected one persisted Model-spec recording, found "
                             (count events))}))))
        (catch Throwable t
          {:recorded? false :reason :command-failed :error (ex-message t)})))))

;; =============================================================================
;; REF-1 — a source REFUSAL is a recorded fact, not a return value
;; =============================================================================
;;
;; Four refusal reasons share the Model→Extract seam: the subordination GRAIN
;; FLOOR, a KEYING DISAGREEMENT with the shared vocabulary, a re-key of an
;; already-LANDED keying, and an EMPTY EXTRACTION against a declared vocabulary.
;; Each already fails the source loudly ON THE RETURNED RESULT — and wrote
;; nothing, so a store where a source died recorded only that nothing landed,
;; never why. (Measured three times in one session: the cause had to be
;; reconstructed from the SHEET layer's node-execution events.)
;;
;; The refusal DECISION is untouched here — this is the recording half.

(defn- refusal-name
  "REF-1 (pure): the STRING form of a type name for the refusal record. The
   Model-spec's `:type` is a string by contract but the C1 stringify boundary can
   deliver a keyword, and a refusal must never be lost to a container-type
   mismatch on the closed evidence schema. Shape-only — no value is invented,
   renamed or dropped; nil stays nil so an absent field stays ABSENT."
  [v]
  (cond (string? v) v
        (keyword? v) (name v)
        (some? v) (str v)
        :else nil))

(defn empty-extraction-detail
  "REG-2 (pure) — the self-contained loud reason for an extraction that yielded
   NO concept drafts against a spec that DECLARED entity types. Names EXTRACTION
   as the failing stage and quotes the declared types, so a failed source is
   diagnosable WITHOUT re-running the build.

   REF-1 lifted this out of the `:error` map so the returned error and the
   RECORDED refusal render the identical sentence from one place — two authored
   copies of one reason would drift. Domain-agnostic: every concrete name comes
   from the run's own spec."
  [declared-types]
  (str "Extraction yielded NO concept drafts, "
       "although the accepted Model-spec DECLARED "
       (count declared-types)
       " entity-type(s): "
       (str/join ", " declared-types)
       ". A declared vocabulary that extracts nothing "
       "is a broken extraction transform, not a "
       "legitimately empty source — this source FAILS "
       "AT EXTRACTION instead of passing the empty set "
       "on to reconcile/axiom/embed."))

(defn source-refusal
  "REF-1 (pure): the REFUSAL a Model→Extract outcome earned — `{:reason :evidence}`
   — or nil when nothing refused it.

   ONE reason of four, in the SAME PRECEDENCE the terminal `:status` uses (grain
   floor first — a spec that violates both grain and keying is a grain problem
   first; then the landed keying, which is a FACT where the vocabulary's is an
   opinion; then the vocabulary disagreement; then the residual empty
   extraction). The reason NAMES which sibling refused; it never invents a fifth.

   The evidence EXPLAINS ITSELF: the entity type at issue, the expected and
   proposed keying where the reason is a keying one, the entity types the
   accepted spec declared, and the self-contained human-readable detail — the
   SAME message the re-ask/`:error` path already renders, never a second
   authored string that could drift from it. A field that is not meaningful for a
   reason (an empty extraction has no offending type and no keying question) is
   ABSENT, never written as nil.

   Pure + total; no domain names, no thresholds, no per-source rules."
  [{:keys [grain-violations landed-conflicts keying-disagreements empty-extraction?
           declared-types]}]
  (let [declared (into [] (keep refusal-name) declared-types)
        evidence (fn [m] (into {:declared-entity-types declared}
                               (remove (comp nil? val))
                               m))]
    (cond
      (seq grain-violations)
      ;; the grain floor is not a keying question — the offending fact is the
      ;; TYPE the spec would mint at raw-row grain, and the containers, parents
      ;; and row-grain columns that prove it ride out in the detail. Both keying
      ;; fields stay ABSENT.
      {:reason :grain-floor
       :evidence (evidence {:entity-type (refusal-name
                                          (first (mapcat :offending-types grain-violations)))
                            :detail (extract/grain-floor-feedback grain-violations)})}

      (seq landed-conflicts)
      ;; the EXPECTED keying here is the LANDED one — the scheme this source's
      ;; concepts were already minted under. It is a fact, where the
      ;; vocabulary's is an opinion, which is why it outranks the disagreement
      ;; in the status AND in the reason.
      (let [{:keys [type landed-keying proposed-keying]} (first landed-conflicts)]
        {:reason :landed-keying-immutable
         :evidence (evidence {:entity-type (refusal-name type)
                              :expected-keying (when landed-keying (vec landed-keying))
                              :proposed-keying (when proposed-keying (vec proposed-keying))
                              :detail (vb/landed-keying-feedback landed-conflicts)})})

      (seq keying-disagreements)
      (let [{:keys [type spec-keying vocabulary-keying]} (first keying-disagreements)]
        {:reason :keying-disagreement
         :evidence (evidence {:entity-type (refusal-name type)
                              :expected-keying (when vocabulary-keying (vec vocabulary-keying))
                              :proposed-keying (when spec-keying (vec spec-keying))
                              :detail (vb/keying-disagreement-feedback keying-disagreements)})})

      empty-extraction?
      ;; no offending type and no keying question at all — the evidence is the
      ;; DECLARED types (which extracted nothing) plus the reason. Both keying
      ;; fields stay ABSENT rather than being written as nil.
      {:reason :empty-extraction
       :evidence (evidence {:detail (empty-extraction-detail declared)})}

      :else nil)))

(defn record-source-refusal!
  "REF-1 — record a `source-refusal` under (ontology-id, source) as an
   append-only fact, so a source that died is explainable FROM THE STORE.

   Best-effort, mirroring `record-model-spec-revision!`: skipped entirely when
   there is no refusal, no `:event-store`, no ontology-id or no derivable source
   identity. Returns `{:recorded? bool}` (plus `:reason` / `:error`) so the
   outcome is SURFACED on the source's result — never a silently inert recorder.

   RECORDING MUST NEVER BECOME A NEW FAILURE MODE. Every write path is wrapped:
   a refusal that cannot be written is reported as unwritten and the source
   still fails for its ORIGINAL reason. A recorder that could mask the refusal
   it records would be strictly worse than the blind spot it replaces."
  [ctx ontology-id source refusal]
  (let [sid (model-spec-source-id source)
        {:keys [reason evidence reask-count]} refusal]
    (cond
      (nil? refusal) {:recorded? false :reason :no-refusal}
      (not (and ontology-id (:event-store ctx))) {:recorded? false :reason :no-store}
      (nil? sid) {:recorded? false :reason :no-source-identity}
      :else
      (try
        (let [result (cp/process-command
                      (assoc ctx :command {:command/name :ontology/record-source-refusal
                                           :command/id (random-uuid)
                                           :command/timestamp (time/now)
                                           :ontology-id ontology-id
                                           :source-id sid
                                           :reason reason
                                           :evidence evidence
                                           :reask-count (or reask-count 0)}))]
          ;; `process-command` RETURNS its failures as anomalies rather than
          ;; throwing them — an unknown command, a schema rejection at the
          ;; pre-handler gate, or an event-store append that would not take the
          ;; event. Reporting `:recorded? true` on any of those would be the
          ;; exact false-green this slice exists to abolish, one level up: a
          ;; recorder claiming it wrote a refusal that is not in the store.
          (if-let [category (::anom/category result)]
            {:recorded? false :reason :command-rejected
             :anomaly category :error (::anom/message result)}
            {:recorded? true :source-id sid :reason reason}))
        (catch Throwable t
          {:recorded? false :reason :command-failed :error (ex-message t)})))))

(defn- delegate-model-extract-owned!
  "Production Model→Extract seam: `:delegate` the fixed per-source pipeline sheet
   (Model → Extract). Returns the drafts + the model-spec + candidate-axioms +
   embed-fields the loop's land/axiom/embed steps consume.

   GC-8 — sizes the OUTER delegate `:timeout-ms` to the realistic SERIAL container
   work (`model-extract-timeout-ms`, derived from the container cap) instead of
   inheriting `delegate-subbehavior!`'s flat 180s default, which cut a multi-
   container build at container ~10-11 and landed 0 drafts. `max-containers` is
   threaded from the caller (the same cap the Extract orchestrator reads); absent,
   it resolves to `extract/default-max-containers`.

   MT-7d — bounded vocabulary-recovery retry. When the delegate did NOT succeed
   AND the read-back model-spec normalizes to an EMPTY vocabulary
   (`vb/empty-vocabulary?` — the SAME deterministic predicate as the MT-7a hard
   stop; NEVER matched on the error string, #7), the delegate is re-run up to
   `max-vocabulary-recovery-retries` times with identical inputs. A nil read-back is
   covered honestly by the same predicate (a Model that never wrote a spec could
   not have extracted either way; the retry is equally sane). The retry is
   SURFACED, never silent (#5): every return carries `:vocabulary-retries`
   (0..`max-vocabulary-recovery-retries`),
   and a retried call also carries `:degraded-model-spec-raw` — the FIRST
   attempt's raw PRE-normalize `:model-spec` output VERBATIM (never truncated,
   #11: the dossier for the deeper SIO parse root-cause fix). A failure whose
   read-back vocabulary is NON-empty (a genuine extract-stage failure) never
   retries — behavior-preserving apart from the surfaced `:vocabulary-retries 0`.

   REG-2 — an extraction that yields NOTHING fails the source LOUDLY at
   `:failed-at-empty-extraction`. STRUCTURAL, never a threshold: the delegate
   COMPLETED, the accepted model-spec DECLARED at least one entity-type, and ZERO
   concept drafts came back — a broken transform, not a legitimately empty source.
   A spec declaring NO types is the SEPARATE empty-vocabulary hard stop and this
   rule never claims it (the same `empty-vocabulary?` predicate draws the line, so
   the two diagnoses stay distinguishable). Unlike the grain/keying gates it earns
   NO re-ask. Measured: a real pseo build extracted 0 concepts and reconcile,
   axiom AND embed then each reported `:success` on the empty set — this refusal
   breaks the FIRST link of that false-green chain, and the declared types ride
   out on `:empty-extraction-declared-types` so the source is diagnosable WITHOUT
   a re-run."
  [ctx {:keys [source goal profile vocabulary graph-context pipeline-sheet-id max-containers max-windows
               selected-containers reference-signal delegate-fn
               prior-model-spec-revision landed-model-spec landed-types
               source-pass-id
               ;; REF-1 — the ontology this source is being extracted FOR. Used
               ;; ONLY to key the append-only refusal record; absent (a harness
               ;; that threads no ontology) the recorder is inert and every
               ;; decision below is byte-identical.
               ontology-id]}]
  (let [pass (when source-pass-id (rm/get-source-pass ctx source-pass-id))
        run (when pass (rm/get-evolver-run ctx (:run-id pass)))
        resolved-prior (when (and pass run)
                         (rm/get-current-model-spec
                          ctx (:ontology-id run) (model-spec-source-id (:source pass))))
        offer-result (when resolved-prior
                       (cp/process-command
                        (assoc ctx :command
                               {:command/name :ontology/offer-prior-model-spec
                                :command/id (random-uuid)
                                :command/timestamp (time/now)
                                :pass-id source-pass-id})))
        offered-prior-id (when-not (::anom/category offer-result)
                           (:event-id resolved-prior))
        ;; EV-3D — once a Source pass addresses this seam, prior ownership is
        ;; entirely server-side.  Absence in the pass-owned Ontology+Source
        ;; projection is an honest first pass; caller bodies must not turn it
        ;; into a fabricated carry-forward pass.  The same projected body owns
        ;; the landed comparison so pre-Extract keying cannot mix evidence.
        ;; Preserve the historical injected seam exactly when no pass is
        ;; addressed.
        prior-model-spec-revision
        (if source-pass-id
          (:body resolved-prior)
          (or prior-model-spec-revision landed-model-spec))
        landed-model-spec
        (if source-pass-id
          (landed-minting-model-spec-for
           ctx (:ontology-id run) (:body resolved-prior))
          landed-model-spec)
        ;; EV-3E — landedness is also pass-owned. Read the real, uncapped graph
        ;; projection once and use that same snapshot for both the published
        ;; pre-Extract reconciliation and the wrapper's terminal verdict. The
        ;; projection's URI-scheme normalization is the canonical type-name seam.
        ;; Preserve the caller-injected value only for the legacy no-pass path.
        landed-types
        (if source-pass-id
          (gcs/landed-entity-types ctx (:ontology-id run))
          landed-types)
        ;; SL-A2 — the injectable delegate seam (default: the real central `:delegate`;
        ;; tests inject a fake to drive the grain-floor gate + re-ask deterministically).
        delegate-fn (or delegate-fn delegate-subbehavior!)
        ;; SL-A2 — the deterministic treatment PROPOSAL derived from SL-A1's reference
        ;; signal; bundled with the raw signal as the Model's subordination EVIDENCE
        ;; (guidance only — the deterministic layer NEVER mutates the model-spec, GC-16).
        ;; nil when no signal was threaded (behavior-preserving no-evidence path).
        base-evidence (when (seq reference-signal)
                        {:reference-signal reference-signal
                         :treatment-proposal (extract/treatment-proposal reference-signal)})
        run-delegate!
        (fn [grain-feedback keying-feedback]
          (delegate-fn
           ctx {:timeout-ms (model-extract-timeout-ms {:max-containers max-containers})
                :central-name (str "ontology-central/pipeline-" (name (:type source)) "@v1")
                :target-sheet-id pipeline-sheet-id
                :bb-schema {:goal :string
                            ;; SURVEY-MAP(A) C1-mirror — see model-extract-pipeline-def.
                            :profile survey/profile-contract-schema
                            :source survey/source-descriptor-schema
                            ;; GC-6 — the shared discovered vocabulary (optional;
                            ;; [:maybe …] tolerates the no-vocab path). STRUCTURED so
                            ;; it crosses :delegate parsed into the Model.
                            :vocabulary [:maybe synth/vocabulary-schema]
                            ;; GM-1 — the graph-context snapshot (optional; [:maybe …]
                            ;; tolerates the empty-graph first-source path). STRUCTURED
                            ;; so it crosses :delegate parsed into the Model.
                            gcs/graph-context-key [:maybe gcs/graph-context-schema]
                            ;; GC-9 — the reduced-cap knobs (optional; [:maybe …]
                            ;; tolerates the unset → extract-default path). STRUCTURED
                            ;; so they cross :delegate parsed into the Extract sheet.
                            :max-containers [:maybe :int]
                            :max-windows [:maybe :int]
                            ;; MT-2 — the survey-driven relevance selection (optional;
                            ;; [:maybe …] tolerates the no-select → take-cap path).
                            ;; STRUCTURED so it crosses :delegate parsed into Extract.
                            :selected-containers [:maybe csel/selected-containers-schema]
                            ;; SL-A2 — the subordination evidence (reference signal +
                            ;; treatment proposal + optional grain-floor feedback),
                            ;; optional so the no-evidence path is behavior-preserving.
                            model/subordination-evidence-key
                            [:maybe [:map {:closed false}
                                     [:grain-floor-feedback {:optional true} :string]]]
                            ;; IK-3a — the identity-KEYING re-ask reason (present ONLY
                            ;; on a re-ask; [:maybe …] so the first attempt and every
                            ;; conforming path are behavior-preserving).
                            :keying-feedback [:maybe :string]
                            :prior-model-spec-revision
                            [:maybe model/model-spec-contract-schema]
                            :landed-model-spec
                            [:maybe model/model-spec-contract-schema]
                            :landed-types [:maybe [:set :string]]
                            :model-spec model/model-spec-contract-schema
                            :candidate-axioms model/candidate-axioms-schema
                            :carry-forward-decisions model/carry-forward-decisions-schema
                            :keying-proposal-intents model/keying-proposal-intents-schema
                            :carry-forward-reconciled? :boolean
                            :keying-disagreements keying-disagreements-schema
                            :landed-keying-conflicts landed-keying-conflicts-schema
                            :carry-forward-status :keyword
                            :concept-drafts extract/concept-drafts-schema
                            :relationship-drafts extract/relationship-drafts-schema
                            :extraction-report extract/extraction-report-schema}
                :reads [:goal :profile :source :vocabulary gcs/graph-context-key
                        :max-containers :max-windows :selected-containers
                        model/subordination-evidence-key :keying-feedback
                        :prior-model-spec-revision :landed-model-spec :landed-types]
                :writes [:model-spec :candidate-axioms
                         :carry-forward-decisions :keying-proposal-intents
                         :carry-forward-reconciled? :keying-disagreements
                         :landed-keying-conflicts :carry-forward-status
                         :concept-drafts :relationship-drafts :extraction-report]
                :inputs {"goal" goal "profile" profile "source" source
                         "vocabulary" vocabulary
                         ;; GM-1 — forward the graph-context snapshot to the Model.
                         "graph-context" graph-context
                         ;; GC-9 — forward the caps so they reach the Extract orchestrator
                         ;; (nil → the orchestrator/APPLY falls back to its own defaults).
                         "max-containers" max-containers
                         "max-windows" max-windows
                         ;; MT-2 — forward the survey-driven selection to the Extract
                         ;; orchestrator (nil → the orchestrator falls back to take-cap).
                         "selected-containers" selected-containers
                         ;; SL-A2 — the subordination evidence (nil when no signal was
                         ;; threaded); the grain-floor feedback is added ONLY on a re-ask.
                         "subordination-evidence"
                         (when base-evidence
                           (cond-> base-evidence
                             grain-feedback (assoc :grain-floor-feedback grain-feedback)))
                         ;; IK-3a — the identity-KEYING re-ask reason. Threaded as its OWN
                         ;; top-level input rather than nested inside the subordination
                         ;; evidence: that map is nil whenever no reference signal was
                         ;; measured, which would silently SWALLOW the reason and turn the
                         ;; re-ask into a blind retry. nil on the first attempt.
                         "keying-feedback" keying-feedback
                         "prior-model-spec-revision" prior-model-spec-revision
                         "landed-model-spec" landed-model-spec
                         "landed-types" landed-types}}))]
    ;; MT-7d — bounded retry loop: run the delegate; re-run up to
    ;; `max-vocabulary-recovery-retries` times when EITHER (a) the attempt FAILED and
    ;; its read-back model-spec normalizes to an EMPTY vocabulary (the transient C1
    ;; crossing loss — keep attempt 1's raw PRE-normalize spec verbatim as the
    ;; dossier), OR (b) SL-A2 — the read-back model-spec VIOLATES the subordination
    ;; grain floor (a proven-subordinate container modeled to mint at raw-row grain);
    ;; the re-ask carries the specific reason (the deterministic layer NEVER mutates
    ;; the spec — GC-16 — it gates + re-asks). A persistent grain-floor violation
    ;; after the SAME bound fails the source LOUDLY (never a silent accept — #5).
    ;;
    ;; IK-3a (component-ADR-0002) — the third, INDEPENDENTLY-BOUNDED re-ask driver
    ;; at this same seam: the read-back model-spec keys a type DIFFERENTLY from the
    ;; shared discovered vocabulary's scheme for that same type. That earns exactly
    ;; `max-keying-reask-attempts` (1) re-ask carrying the specific reason, then the
    ;; source fails LOUDLY at `:failed-at-keying-gate` with the disagreements
    ;; surfaced. Like the grain floor it GATES + RE-ASKS + REFUSES; it never edits
    ;; the model-spec. The recovery/grain drivers keep PRECEDENCE (an empty or
    ;; grain-violating spec is not a keying question), so the pre-IK-3a paths are
    ;; behavior-preserving.
    (loop [retries 0
           keying-reasks 0
           first-degraded-raw nil
           grain-feedback nil
           keying-feedback nil]
      (let [r (run-delegate! grain-feedback keying-feedback)
            ev3-output? (or source-pass-id
                            (contains? (:outputs r) :carry-forward-decisions)
                            (contains? (:outputs r) :keying-proposal-intents))
            raw-model-spec (get-in r [:outputs :model-spec])
            ;; GC-10 Fix A — coerce a STRING-form `:entity-types` (the intermittent C1
            ;; parse failure) back to a vector of maps at the model-spec read-back
            ;; boundary, so every downstream consumer of the model-spec (the land/axiom/
            ;; embed steps AND the Extract orchestrator's canonicalizer) sees clean data,
            ;; never a 100%-degrade from a reduce over the string's characters.
            ;; Behavior-preserving for an already-parsed vector.
            model-spec (extract/normalize-model-spec raw-model-spec)
            reconciliation
            (reconcile-carry-forward-model-spec-node
             {:inputs {:prior-model-spec-revision prior-model-spec-revision
                       :model-spec model-spec
                       :carry-forward-decisions
                       (vec (or (get-in r [:outputs :carry-forward-decisions]) []))
                       :keying-proposal-intents
                       (vec (or (get-in r [:outputs :keying-proposal-intents]) []))
                       :vocabulary vocabulary
                       :landed-model-spec landed-model-spec
                       :landed-types landed-types}})
            reconciled? (true? (:carry-forward-reconciled? reconciliation))
            model-spec (if reconciled? (:model-spec reconciliation) model-spec)
            ;; the empty-vocabulary retry condition (MT-7d) — a FAILED attempt whose
            ;; read-back vocabulary is empty (the SAME deterministic predicate as the
            ;; MT-7a hard stop — NEVER the error string, #7).
            empty-vocab? (and (not= :success (:status r))
                              (vb/empty-vocabulary? model-spec))
            ;; SL-A2 — the deterministic subordination GRAIN-FLOOR verdict over the
            ;; read-back model-spec (empty vector = conforms). Measures the read-back
            ;; spec against the signal + selected containers; it NEVER mutates the spec.
            grain-violations (extract/subordinate-grain-floor-violations
                              model-spec reference-signal selected-containers)
            ;; IK-3a — the deterministic IDENTITY-KEYING verdict over the read-back
            ;; model-spec against the shared discovered vocabulary (empty vector =
            ;; conforms; an absent/empty vocabulary yields nothing to compare, so the
            ;; no-vocabulary path is inert). It NEVER mutates the spec.
            keying-disagreements
            (if (contains? (:outputs r) :keying-disagreements)
              (vec (or (get-in r [:outputs :keying-disagreements]) []))
              (vec (:disagreements
                    (vb/keying-conformance model-spec vocabulary))))
            ;; IK-4 — the deterministic LANDED-KEYING verdict: does this spec
            ;; re-key a type that ALREADY HAS CONCEPTS in the graph? Measured
            ;; against the PERSISTED Model-spec revision (`landed-model-spec` —
            ;; keying FIELD NAMES, the strong field-set comparison) intersected
            ;; with the types the graph actually holds (`landed-types`). Absent
            ;; either — a first pass, or a greenfield graph — it is inert and the
            ;; pre-IK-4 path is byte-identical. It NEVER mutates the spec.
            landed-conflicts
            (if (contains? (:outputs r) :landed-keying-conflicts)
              (vec (or (get-in r [:outputs :landed-keying-conflicts]) []))
              (vec (vb/landed-keying-conflicts
                    model-spec landed-model-spec landed-types)))
            ;; REG-2 — the read-back concept drafts, read ONCE here so the
            ;; empty-extraction verdict and the returned envelope agree by
            ;; construction (never two independent reads of the same output).
            concept-drafts (vec (or (get-in r [:outputs :concept-drafts]) []))
            ;; REG-2 — the deterministic EMPTY-EXTRACTION verdict: the delegate
            ;; COMPLETED (a failed delegate already carries the more specific
            ;; diagnosis — extraction never got to yield anything), the accepted
            ;; model-spec DECLARED at least one entity-type, and extraction
            ;; produced ZERO concept drafts. STRUCTURAL, never a threshold: with
            ;; a declared vocabulary, no drafts is a broken transform, not a
            ;; legitimately empty source. The declared-types test REUSES the SAME
            ;; deterministic `empty-vocabulary?` predicate the MT-7a hard stop
            ;; uses (no fork — #8), which is exactly what keeps the two diagnoses
            ;; distinguishable: a spec declaring NO types is the empty-vocabulary
            ;; hard stop and is NOT this rule's business. It NEVER mutates the
            ;; spec, and — unlike the grain/keying gates — it earns NO re-ask: an
            ;; empty extraction is not something the Model gets a second attempt
            ;; at here.
            declared-types (mapv :type (vb/canonical-types model-spec))
            empty-extraction? (and (= :success (:status r))
                                   (not (vb/empty-vocabulary? model-spec))
                                   (empty? concept-drafts))
            ;; the EXISTING (MT-7d / SL-A2) recovery+grain re-ask, unchanged.
            recovery-reask? (and (< retries max-vocabulary-recovery-retries)
                                 (or empty-vocab? (seq grain-violations)))
            ;; IK-3a — the keying re-ask, on its OWN bound, and only once the
            ;; recovery/grain drivers have nothing left to say. A spec that is STILL
            ;; empty-vocabulary or grain-violating at this point has exhausted its
            ;; recovery bound and is already failing, so spending a further model call
            ;; on its keying buys nothing — the disagreement is surfaced as evidence
            ;; instead. Budget is the scarce resource.
            ;; IK-4 — the landed-keying refusal shares the keying re-ask's ONE
            ;; budget (`max-keying-reask-attempts`), never a second one: both are
            ;; the same kind of event (the Model keyed a type wrongly and is told
            ;; exactly how), and a spec that trips both must not earn two model
            ;; calls. The LANDED reason takes precedence in the re-ask AND in the
            ;; terminal status, because a landed keying is the only keying that
            ;; CAN be adopted — asking the Model to also satisfy a vocabulary that
            ;; declares a third scheme for the same landed type would be a
            ;; contradictory instruction.
            keying-reask? (and (not recovery-reask?)
                               (not empty-vocab?)
                               (empty? grain-violations)
                               (< keying-reasks max-keying-reask-attempts)
                               (or (seq landed-conflicts)
                                   (seq keying-disagreements)))]
        (cond
          recovery-reask?
          ;; RE-ASK. The FIRST empty-vocab attempt's raw pre-normalize spec is the
          ;; dossier (#11); the grain-floor re-ask carries the specific reason.
          (recur (inc retries)
                 keying-reasks
                 (cond first-degraded-raw first-degraded-raw
                       empty-vocab? raw-model-spec
                       :else nil)
                 (extract/grain-floor-feedback grain-violations)
                 keying-feedback)

          keying-reask?
          ;; IK-3a RE-ASK — hand the Model the specific keying reason (verbatim) and
          ;; let it re-author. The recovery counter is untouched: a keying
          ;; disagreement is a MODELLING decision, not a transport loss.
          (recur retries
                 (inc keying-reasks)
                 first-degraded-raw
                 grain-feedback
                 (if (seq landed-conflicts)
                   (vb/landed-keying-feedback landed-conflicts)
                   (vb/keying-disagreement-feedback keying-disagreements)))

          :else
          ;; REF-1 — the source is now TERMINAL. Before returning, RECORD the
          ;; refusal (if one fired) as an append-only fact, so the reason, its
          ;; evidence and the re-ask count survive the run instead of living only
          ;; on this returned map. It records; it decides nothing — the statuses
          ;; and the error below are untouched. An unrecordable refusal is
          ;; SURFACED as `:refusal-record` and the source still fails for its
          ;; ORIGINAL reason.
          (let [decisions (:carry-forward-decisions reconciliation)
                intents (:keying-proposal-intents reconciliation)
                decisions-record
                (when (and reconciled? source-pass-id offered-prior-id)
                  (cp/process-command
                   (assoc ctx :command
                          {:command/name :ontology/record-carry-forward-decisions
                           :command/id (random-uuid)
                           :command/timestamp (time/now)
                           :pass-id source-pass-id
                           :prior-revision-id offered-prior-id
                           :decisions decisions})))
                matching-intents
                (when (and reconciled? source-pass-id
                           (empty? landed-conflicts) (seq keying-disagreements))
                  (keep (fn [{:keys [entity-type proposed-keying-fields justification]}]
                          (when-let [disagreement
                                     (some #(when (and (= entity-type (:type %))
                                                       (= (set proposed-keying-fields)
                                                          (set (:spec-keying %)))) %)
                                           keying-disagreements)]
                            {:entity-type entity-type
                             :proposed-keying {:entity-type entity-type
                                               :keying-fields (set proposed-keying-fields)}
                             :justification justification}))
                        intents))
                proposal-records
                (mapv (fn [proposal]
                        (cp/process-command
                         (assoc ctx :command
                                {:command/name :ontology/record-keying-proposal
                                 :command/id (random-uuid)
                                 :command/timestamp (time/now)
                                 :pass-id source-pass-id
                                 :proposal proposal})))
                      matching-intents)
                refusal (source-refusal {:grain-violations grain-violations
                                         :landed-conflicts landed-conflicts
                                         :keying-disagreements keying-disagreements
                                         :empty-extraction? empty-extraction?
                                         :declared-types declared-types})
                ;; every chance the Model was given on this source before the
                ;; refusal became terminal — the recovery/grain re-asks AND the
                ;; keying re-ask, which draw on independent budgets.
                refusal (some-> refusal (assoc :reask-count (+ retries keying-reasks)))
                refusal-record (when refusal
                                 (record-source-refusal! ctx ontology-id source refusal))]
          (cond-> {;; SL-A2 — a PERSISTENT grain-floor violation after the bound fails
                   ;; the source LOUDLY (the per-source loop treats a non-:success mx as
                   ;; a hard failure), never a silent accept of a fragmenting spec.
                   ;; IK-3a — a keying disagreement surviving its own bound fails the
                   ;; source at a NAMEABLE outcome too. The grain floor keeps
                   ;; precedence (a spec that violates both is a grain problem first).
                   :status (cond (seq grain-violations) :failed-at-grain-floor
                                 ;; IK-4 — a landed-keying refusal is its OWN
                                 ;; nameable terminal, and outranks a vocabulary
                                 ;; disagreement: the landed scheme is a fact, the
                                 ;; vocabulary's is an opinion.
                                 (seq landed-conflicts) :failed-at-landed-keying
                                 (seq keying-disagreements) :failed-at-keying-gate
                                 ;; REG-2 — an extraction that yielded NOTHING
                                 ;; against a DECLARED vocabulary fails the source
                                 ;; at its own nameable terminal, so reconcile,
                                 ;; axiom and embed can never launder the empty set
                                 ;; into three green stages (the measured pseo
                                 ;; false-green chain). It ranks LAST of the four
                                 ;; refusals: a grain-floor / keying / landed-keying
                                 ;; violation is a specific defect IN the spec and
                                 ;; the better diagnosis, whereas "declared types,
                                 ;; produced nothing" is the residual symptom.
                                 empty-extraction? :failed-at-empty-extraction
                                 :else (:status r))
                   :model-spec model-spec
                   :candidate-axioms (get-in r [:outputs :candidate-axioms])
                   ;; embed-fields are folded into the model-spec (EB3); surface them for Embed.
                   :embed-fields (vec (or (model/embed-fields-key model-spec) []))
                   :concept-drafts concept-drafts
                   :relationship-drafts (vec (or (get-in r [:outputs :relationship-drafts]) []))
                   :extraction-report (get-in r [:outputs :extraction-report])
                   :tick-id (:tick-id r)
                   ;; SL-A2 — a persistent grain-floor violation carries a self-contained
                   ;; loud reason; otherwise the delegate's own error passes through.
                   :error (cond
                            (seq grain-violations)
                            {:reason :grain-floor-unsatisfied
                             :message (extract/grain-floor-feedback grain-violations)
                             :grain-floor-violations (vec grain-violations)}

                            ;; IK-4 — a persistent LANDED-keying refusal carries its
                            ;; own self-contained loud reason, and outranks the
                            ;; vocabulary disagreement for the same reason the status
                            ;; does. Any underlying delegate error rides along.
                            (seq landed-conflicts)
                            (cond-> {:reason :landed-keying-is-immutable
                                     :message (vb/landed-keying-feedback landed-conflicts)
                                     :landed-keying-conflicts (vec landed-conflicts)}
                              (seq keying-disagreements)
                              (assoc :keying-disagreements (vec keying-disagreements))
                              (:error r) (assoc :delegate-error (:error r)))

                            ;; IK-3a — a persistent keying disagreement carries its own
                            ;; self-contained loud reason. Any underlying delegate error
                            ;; rides along rather than being shadowed, so the failure
                            ;; stays root-traceable.
                            (seq keying-disagreements)
                            (cond-> {:reason :keying-disagrees-with-vocabulary
                                     :message (vb/keying-disagreement-feedback
                                               keying-disagreements)
                                     :keying-disagreements (vec keying-disagreements)}
                              (:error r) (assoc :delegate-error (:error r)))

                            ;; REG-2 — an empty extraction against a DECLARED
                            ;; vocabulary carries its own self-contained loud
                            ;; reason, naming EXTRACTION as the failing stage and
                            ;; quoting the declared types, so a failed source is
                            ;; diagnosable WITHOUT re-running the build (the pseo
                            ;; incident cost a by-hand read of the per-source
                            ;; report to find a cause the pipeline never named).
                            empty-extraction?
                            {:reason :extraction-yielded-no-drafts
                             ;; REF-1 — rendered from the ONE pure detail fn the
                             ;; recorded refusal also uses, so the returned error
                             ;; and the stored fact can never drift apart.
                             :message (empty-extraction-detail declared-types)
                             :declared-entity-types declared-types
                             :concept-drafts 0}

                            :else (:error r))
                   ;; MT-7d — the retry is SURFACED on EVERY return (#5).
                   :vocabulary-retries retries}
            ;; SL-A2 — surface the grain-floor violations (present only when non-empty:
            ;; evidence for the loud fail + observability), never a spec mutation.
            (seq grain-violations) (assoc :grain-floor-violations (vec grain-violations))
            ;; IK-3a — surface the residual keying disagreements as the evidence for the
            ;; loud fail, so a failed source is diagnosable WITHOUT re-running it.
            (seq keying-disagreements) (assoc :keying-disagreements
                                              (vec keying-disagreements))
            ;; IK-4 — surface the residual landed-keying conflicts as the evidence
            ;; for the refusal, so a refused source is diagnosable WITHOUT re-running
            ;; it (and without re-reading the graph). Added only when non-empty, so
            ;; the clean-path return shape is unchanged.
            (seq landed-conflicts) (assoc :landed-keying-conflicts
                                          (vec landed-conflicts))
            ;; REG-2 — surface the types the accepted spec DECLARED while
            ;; extraction produced nothing: the whole evidence for this refusal
            ;; (the draft count is zero by definition), added only when the
            ;; refusal fires so the clean-path return shape is unchanged.
            empty-extraction? (assoc :empty-extraction-declared-types declared-types)
            ;; IK-3a — and the re-ask COUNT whenever one was spent. Added only when
            ;; positive (the `:grain-floor-violations` / `:degraded-model-spec-raw`
            ;; precedent) so the untouched clean-path return shape is byte-identical
            ;; to the pre-IK-3a contract.
            (pos? keying-reasks) (assoc :keying-reasks keying-reasks)
            (pos? retries) (assoc :degraded-model-spec-raw first-degraded-raw)
            ev3-output?
            (assoc :carry-forward-decisions (vec (or decisions []))
                   :keying-proposal-intents (vec (or intents []))
                   :carry-forward-status (:carry-forward-status reconciliation)
                   :carry-forward-record decisions-record
                   :keying-proposal-records proposal-records)
            ;; REF-1 — the OUTCOME of recording this refusal, present only when a
            ;; refusal fired (so the clean-path return shape is unchanged). An
            ;; unrecorded refusal is visible here rather than silent; the source
            ;; fails for its original reason either way.
            refusal (assoc :refusal-record refusal-record))))))))

(defn delegate-model-extract!
  "Run Model→Extract for a caller-supplied Source or, when `:source-pass-id`
   is present, for the Source owned by that projected pass.  The pass also owns
   its Evolution run and Ontology scope; invalid ownership is rejected before
   any delegate or EV-2/EV-3 command can run."
  [ctx {:keys [source-pass-id ontology-id evolution-run-id] :as request}]
  (if-not source-pass-id
    (delegate-model-extract-owned! ctx request)
    (let [pass (rm/get-source-pass ctx source-pass-id)
          run (when pass (rm/get-evolver-run ctx (:run-id pass)))]
      (cond
        (nil? pass)
        {:status :failed-at-source-pass-ownership
         :error {:stage :source-pass-ownership
                 :reason :source-pass-not-found
                 :source-pass-id source-pass-id}}

        (nil? run)
        {:status :failed-at-source-pass-ownership
         :error {:stage :source-pass-ownership
                 :reason :evolution-run-not-found
                 :source-pass-id source-pass-id
                 :evolution-run-id (:run-id pass)}}

        (or (and ontology-id (not= ontology-id (:ontology-id run)))
            (and evolution-run-id (not= evolution-run-id (:run-id pass))))
        {:status :failed-at-source-pass-ownership
         :error {:stage :source-pass-ownership
                 :reason :source-pass-context-mismatch
                 :source-pass-id source-pass-id
                 :expected-ontology-id ontology-id
                 :actual-ontology-id (:ontology-id run)
                 :expected-evolution-run-id evolution-run-id
                 :actual-evolution-run-id (:run-id pass)}}

        :else
        (delegate-model-extract-owned!
         ctx
         (assoc request
                :ontology-id (:ontology-id run)
                :evolution-run-id (:run-id pass)
                :source (:source pass)))))))

(def per-probe-budget-ms
  "MS-2 (GC-8 style) — the per-DRAFT time budget the Reconcile delegate sizes its
   deref-timeout against. Reconcile's dominant cost is the check-before-mint
   probe: up to `reconcile/default-max-probe` SEQUENTIAL P3 hybrid-search probes
   (graph BFS + embedding + ColBERT), observed at ≥1.5s each on an 18k-concept
   populated graph (2026-07-11 all-5-sources forensic — the flat 180s default
   ceiling was exceeded by EVERY post-first source, silently landing ZERO
   concepts). 2s/probe is the honest ceiling until MS-3 shrinks the real cost
   (URI-exact-match fast path + batched probe embedding). Named + overridable-by-
   derivation (mirrors `default-per-container-budget-ms`) — never a magic literal."
  2000)

(def reconcile-overhead-budget-ms
  "MS-2 (GC-8 style) — the non-probe Reconcile allowance ADDED to the per-probe
   budget: landing the drafts (compile-discovery-source!), the DT7 entity
   reconcile, the EB5 attribute reconcile, and the `:delegate` build/execute +
   blackboard read-back. Keeps a small/zero-draft reconcile's ceiling comfortably
   above its real work without depending on a per-probe term (mirrors
   `model-extract-overhead-budget-ms`)."
  120000)

(defn reconcile-timeout-ms
  "MS-2 (GC-8 style) — DERIVE the Reconcile delegate's deref-timeout from the
   DRAFT COUNT it will probe:
   `(min(draft-count, default-max-probe) × per-probe-budget-ms) + overhead`.
   It SCALES with the real probe work (GC-7 caps that work at
   `reconcile/default-max-probe`, so the ceiling caps there too) instead of the
   flat 180s `delegate-subbehavior!` default — which every post-first source's
   reconcile exceeded, timing out SILENTLY with ZERO concepts landed
   (2026-07-11 forensic). Pure + public so the budget is assertable. A
   zero/absent draft-count floors at the overhead (never 0)."
  [{:keys [draft-count]}]
  (+ (* (min (or draft-count 0) reconcile/default-max-probe)
        per-probe-budget-ms)
     reconcile-overhead-budget-ms))

(defn delegate-reconcile!
  "Production Reconcile seam: `:delegate` Reconcile (land + entity/attr reconcile).

   MS-2 — sizes the delegate `:timeout-ms` to the ACTUAL draft count it is handed
   (`reconcile-timeout-ms`) instead of inheriting `delegate-subbehavior!`'s flat
   180s default (the silent-zero-landing root cause)."
  [ctx {:keys [ontology-id concept-drafts relationship-drafts source-uri-sets model]}]
  (let [sub-id (reconcile/register-reconcile-subbehavior! ctx {:model model})
        r (delegate-subbehavior!
           ctx {:central-name "ontology-central/reconcile@v1"
                :target-sheet-id sub-id
                ;; MS-2 — size the deref-timeout to the ACTUAL probe work (the
                ;; concept-draft count is what check-before-mint probes).
                :timeout-ms (reconcile-timeout-ms {:draft-count (count concept-drafts)})
                :bb-schema {:ontology-id :uuid
                            :concept-drafts extract/concept-drafts-schema
                            :relationship-drafts extract/relationship-drafts-schema
                            :source-uri-sets reconcile/source-uri-sets-schema
                            reconcile/reconcile-report-key reconcile/reconcile-report-schema}
                :reads [:ontology-id :concept-drafts :relationship-drafts :source-uri-sets]
                :writes [reconcile/reconcile-report-key]
                :inputs {"ontology-id" ontology-id
                         "concept-drafts" (vec (or concept-drafts []))
                         "relationship-drafts" (vec (or relationship-drafts []))
                         "source-uri-sets" source-uri-sets}})
        report (get-in r [:outputs reconcile/reconcile-report-key])
        report-status (:status report)]
    ;; W4 — surface a REPORT-level failure (`:failed-unverified-landing`: the
    ;; landing gate tripped, nothing landed) as the seam's :status so the manifest
    ;; does NOT advance on it. A `:code` node that RETURNS a failure report still
    ;; completes the tick :success, so `(:status r)` alone would fabricate a green.
    ;; Precedence: a non-:success TICK status (timeout/failure) still wins (it means
    ;; the reconcile never produced a report at all).
    {:status (cond
               (not= :success (:status r)) (:status r)
               (and report-status (not= :success report-status)) report-status
               :else (:status r))
     :reconcile-report report
     :tick-id (:tick-id r)
     :error (:error r)}))

(defn land-family-detail-hierarchy!
  "GC-10 Fix B2 — the GLOBAL family↔detail SKOS hierarchy step. After EVERY source
   has landed + reconciled, the graph holds same-canonical-type concepts at
   DIFFERENT code-system grains (e.g. IPEDS keys a field at the 2-digit family
   `fieldofstudy/01`, the crosswalk at the 6-digit detail `fieldofstudy/01.0407`).
   These are correctly DISTINCT entities (different identity values) but never
   relate — so a program→field(family) chain dead-ends before the
   field(detail)→occupation edges. This DETERMINISTIC step (NO LLM) reads the global
   concept set, runs the pure structural prefix-at-separator detector
   (`extract/hierarchy-relationship-drafts`), and LANDS the `skos:narrower`
   family→detail edges via the SAME Reconcile relationship-draft path (the
   create-relationship command), so the read-model populates family:narrower +
   detail:broader reciprocally and the graph traversal can hop family↔detail.

   Domain-agnostic (#12) + bounded (the detector caps per-parent fan-out + reports
   honestly). Returns the detector's report `{:edge-count :truncated …}` so the
   caller can surface it (no false-green — a high truncated count is a signal)."
  [ctx {:keys [ontology-id model reconcile-fn source-uri-sets]}]
  (let [reconcile-fn (or reconcile-fn delegate-reconcile!)
        concepts (rm/get-concepts ctx {:ontology-id ontology-id})
        ;; the read-model returns a {uri -> concept} map OR a seq of concepts;
        ;; normalize to a seq of {:uri …} so the pure detector reads :uri uniformly.
        concept-seq (cond
                      (map? concepts) (mapv (fn [[uri c]]
                                              (if (map? c) (assoc c :uri (or (:uri c) uri))
                                                  {:uri uri}))
                                            concepts)
                      (sequential? concepts) (vec concepts)
                      :else [])
        {:keys [relationship-drafts truncated-relations pairs-considered]}
        (extract/hierarchy-relationship-drafts concept-seq)]
    (when (seq relationship-drafts)
      ;; LAND via the SAME Reconcile relationship-draft path (no new concepts).
      (reconcile-fn ctx {:ontology-id ontology-id
                         :concept-drafts []
                         :relationship-drafts relationship-drafts
                         :source-uri-sets source-uri-sets :model model}))
    {:edge-count (count relationship-drafts)
     :truncated-count (count truncated-relations)
     :truncated truncated-relations
     :pairs-considered pairs-considered}))

(defn land-linking-key-spine!
  "GC-11b — the GLOBAL deterministic linking-key code-node spine (the cross-source
   JOIN). After EVERY source has landed + reconciled, the graph holds concepts from
   DIFFERENT sources whose `:attributes` carry the SAME cross-source linking-key
   VALUE (GC-11a copies the discovered linking-key values into every draft's
   `:attributes` even when the value is not the keying field). Those concepts are
   correctly DISTINCT entities (different identity URIs) and never relate — so a
   program→…→occupation chain that should hop on a shared code value strands.

   This DETERMINISTIC step (NO LLM) AGGREGATES the discovered linking-key NAMES
   across the per-source model-specs (`:linking-keys` — NO baked key names), reads
   the global concept set, runs the pure spine
   (`extract/linking-key-relationship-drafts`), and LANDS the minted CODE NODES +
   the `identified-by` attach edges via the SAME Reconcile draft path (the
   create-concept / create-relationship commands). The read-model lands
   `identified-by` in `:typed-edges` (keyed by the predicate) AND `:related`, so the
   graph traversal can hop carrier↔code↔carrier and the cross-source join is
   traversable.

   Domain-agnostic (#12) — the linking-key NAMES come from the survey/model-specs
   at runtime; the predicate is a fixed structural label. Bounded (#4/#5) — the
   spine caps per-code attach fan-out + reports honestly. Honest absence — a
   concept with no recoverable linking-key value mints/attaches nothing. Returns
   the spine's report `{:code-node-count :edge-count :linking-keys :truncated …}`
   so the caller can surface it (no false-green — a real linking-key set that mints
   ZERO code nodes is the GC-11a honest-gap signal, not a silent pass).

   `model-specs` is the per-source model-spec seq (each may carry `:linking-keys`);
   the aggregation is the union of their `:linking-keys`, deduped at the spine."
  [ctx {:keys [ontology-id model reconcile-fn source-uri-sets model-specs]}]
  (let [reconcile-fn (or reconcile-fn delegate-reconcile!)
        ;; AGGREGATE the discovered linking-key NAMES across the per-source
        ;; model-specs (NO baked key names — they are the survey's discovery). Union
        ;; + dedup (order-stable); the spine normalizes/dedups again defensively.
        linking-keys (->> (or model-specs [])
                          (mapcat (fn [ms] (or (:linking-keys ms) [])))
                          (remove nil?)
                          (distinct)
                          (vec))
        concepts (rm/get-concepts ctx {:ontology-id ontology-id})
        ;; the read-model returns a {uri -> concept} map OR a seq of concepts;
        ;; normalize to a seq of {:uri … :attributes …} so the pure spine reads
        ;; uniformly (it recovers values from :attributes, not the URI).
        concept-seq (cond
                      (map? concepts) (mapv (fn [[uri c]]
                                              (if (map? c) (assoc c :uri (or (:uri c) uri))
                                                  {:uri uri}))
                                            concepts)
                      (sequential? concepts) (vec concepts)
                      :else [])
        ;; URI-S1 — the ENTITY-KEY-AWARE correspondence: {normalized single-field
        ;; keying-field -> entity-type} from the SAME aggregated model-specs. A
        ;; linking-key that IS an entity's single-field keying field reuses the
        ;; entity's GC-1 canonical URI `<entity-type>/<value>` instead of minting a
        ;; DUPLICATING `<key>/<value>` junction node (the ipeds `unitid` fix). Empty
        ;; when no single-field entity key exists → the spine behaves exactly as before.
        keying-field->entity-type (extract/single-field-keying-index (or model-specs []))
        {:keys [concept-drafts relationship-drafts truncated-relations pairs-considered]}
        (if (seq linking-keys)
          (extract/linking-key-relationship-drafts
           concept-seq linking-keys extract/default-max-attach-per-code
           keying-field->entity-type)
          ;; no discovered linking key on ANY source → no spine (honest no-op,
          ;; behavior-preserving for a single-source / no-cross-source-code run).
          {:concept-drafts [] :relationship-drafts [] :truncated-relations []
           :pairs-considered 0})]
    (when (or (seq concept-drafts) (seq relationship-drafts))
      ;; LAND the code nodes + attach edges via the SAME Reconcile draft path
      ;; (create-concept for the code nodes, create-relationship for the edges).
      (reconcile-fn ctx {:ontology-id ontology-id
                         :concept-drafts concept-drafts
                         :relationship-drafts relationship-drafts
                         :source-uri-sets source-uri-sets :model model}))
    {:code-node-count (count concept-drafts)
     :edge-count (count relationship-drafts)
     :linking-keys linking-keys
     :truncated-count (count truncated-relations)
     :truncated truncated-relations
     :pairs-considered pairs-considered}))

(defn land-value-based-recovery!
  "URI-S2b — the GLOBAL reconcile-time VALUE-BASED RECOVERY NET. After EVERY source
   has landed + reconciled (and after the linking-key spine), a `:no-entity-type`-
   degraded concept may still carry an entity's keying VALUE. This DETERMINISTIC
   step (NO LLM) reads the global concept set, computes the URI-S1
   `single-field-keying-index` from the aggregated model-specs, runs the pure
   matcher `extract/value-recovery-equivalence-drafts`, and records each value-
   identity match via the EXISTING `record-equivalence` path (`:same-as`,
   `reconcile/record-recovery-equivalences!`). No fabrication — a degraded concept
   matching no existing entity is SURFACED. ADDITIVE + global — does NOT touch
   `resolve-then-commit!`'s core, the delegate contract, or the KEEP-guards;
   default no-op when the index (or the degraded set) is empty. Domain-agnostic
   (#12) — names no field. Returns {:recovered-count :surfaced-count :surfaced}."
  [ctx {:keys [ontology-id model-specs]}]
  (let [keying-field->entity-type (extract/single-field-keying-index (or model-specs []))
        concepts (rm/get-concepts ctx {:ontology-id ontology-id})
        concept-seq (cond
                      (map? concepts) (mapv (fn [[uri c]]
                                              (if (map? c) (assoc c :uri (or (:uri c) uri))
                                                  {:uri uri}))
                                            concepts)
                      (sequential? concepts) (vec concepts)
                      :else [])
        {:keys [equivalences surfaced]}
        (extract/value-recovery-equivalence-drafts concept-seq keying-field->entity-type)
        rec (when (seq equivalences)
              (reconcile/record-recovery-equivalences! ctx ontology-id equivalences))]
    {:recovered-count (:recorded-count rec 0)
     :surfaced-count (count surfaced)
     :surfaced surfaced}))

(defn delegate-axiom!
  "Production Axiom/TBox seam: `:delegate` Axiom/TBox (candidate axioms → S07)."
  [ctx {:keys [ontology-id candidate-axioms model-spec model]}]
  (let [sub-id (axiom/register-axiom-tbox-subbehavior! ctx {:model model})
        r (delegate-subbehavior!
           ctx {:central-name "ontology-central/axiom-tbox@v1"
                :target-sheet-id sub-id
                :timeout-ms default-llm-delegate-timeout-ms  ;; MS-5 — not the flat 180s
                :bb-schema {:ontology-id :uuid
                            :candidate-axioms model/candidate-axioms-schema
                            :model-spec [:maybe model/model-spec-contract-schema]
                            axiom/axiom-report-key axiom/axiom-report-schema}
                :reads [:ontology-id :candidate-axioms :model-spec]
                :writes [axiom/axiom-report-key]
                :inputs {"ontology-id" ontology-id
                         "candidate-axioms" (or candidate-axioms {:axioms []})
                         "model-spec" model-spec}})]
    {:status (:status r)
     :axiom-report (get-in r [:outputs axiom/axiom-report-key])
     :tick-id (:tick-id r)
     :error (:error r)}))

(defn delegate-embed!
  "Production Embed+Index seam: `:delegate` Embed+Index (GUARANTEED P2)."
  [ctx {:keys [ontology-id embed-fields model]}]
  (let [sub-id (embed/register-embed-index-subbehavior! ctx {:model model})
        r (delegate-subbehavior!
           ctx {:central-name "ontology-central/embed-index@v1"
                :target-sheet-id sub-id
                :timeout-ms default-llm-delegate-timeout-ms  ;; MS-5 — not the flat 180s
                :bb-schema {:ontology-id :uuid
                            :embed-fields [:maybe [:vector :string]]
                            embed/embed-index-report-key embed/embed-index-report-schema}
                :reads [:ontology-id :embed-fields]
                :writes [embed/embed-index-report-key]
                :inputs {"ontology-id" ontology-id
                         "embed-fields" (vec (or embed-fields []))}})]
    {:status (:status r)
     :embed-index-report (get-in r [:outputs embed/embed-index-report-key])
     :tick-id (:tick-id r)
     :error (:error r)}))

(defn delegate-derive-cqs!
  "Production Validate+CQ DERIVE seam: `:delegate` Validate+CQ to DERIVE the CQs
   from goal × profile(s) and PERSIST them as the ORSD spec. The gate runs there
   with NO judge (the judge can't cross `:delegate`); the IN-PROCESS gate runs the
   judged retrieve-then-judge (`run-cq-gate!`). Returns the persisted CQs."
  [ctx {:keys [ontology-id goal profile consumer-cqs model resilient?]}]
  (let [sub-id (vcq/register-validate-cq-subbehavior! ctx {:model model :resilient? resilient?})
        r (delegate-subbehavior!
           ctx {:central-name "ontology-central/derive-cqs@v1"
                :target-sheet-id sub-id
                :timeout-ms default-llm-delegate-timeout-ms  ;; MS-5 — not the flat 180s
                :bb-schema {:ontology-id :uuid
                            :goal :string
                            :profile vcq/profile-read-schema
                            :consumer-cqs vcq/consumer-cqs-schema
                            vcq/competency-questions-key vcq/competency-questions-schema
                            vcq/cq-verdict-key vcq/cq-verdict-schema
                            vcq/graph-health-key vcq/graph-health-schema}
                :reads [:ontology-id :goal :profile :consumer-cqs]
                :writes [vcq/competency-questions-key]
                :inputs (cond-> {"ontology-id" ontology-id
                                 "goal" goal
                                 "profile" profile}
                          (seq consumer-cqs) (assoc "consumer-cqs" (vec consumer-cqs)))})]
    {:status (:status r)
     :competency-questions (get-in r [:outputs vcq/competency-questions-key])
     :tick-id (:tick-id r)
     :error (:error r)}))

(defn delegate-synthesize-vocab!
  "GC-6 production SYNTHESIZE-VOCAB seam: `:delegate` the synthesize-vocab
   subbehavior to DISCOVER the ONE shared canonical entity-type vocabulary from the
   goal × the FULL per-source `profiles` vector (the same aggregation precedent as
   `delegate-derive-cqs!`). Returns the discovered `:vocabulary` map (read back off
   the parent tick blackboard, discipline 7). A clone of `delegate-derive-cqs!` — no
   fork; the synthesis subbehavior is just another `:delegate`d sheet."
  [ctx {:keys [goal profile model]}]
  (let [sub-id (synth/register-synthesize-vocab-subbehavior! ctx {:model model})
        r (delegate-subbehavior!
           ctx {:central-name "ontology-central/synthesize-vocab@v1"
                :target-sheet-id sub-id
                :timeout-ms default-llm-delegate-timeout-ms  ;; MS-5 — not the flat 180s
                :bb-schema {:goal :string
                            :profile vcq/profile-read-schema
                            synth/vocabulary-key synth/vocabulary-schema}
                :reads [:goal :profile]
                :writes [synth/vocabulary-key]
                :inputs {"goal" goal
                         "profile" profile}})]
    {:status (:status r)
     ;; GC-6 robustness — NORMALIZE at the threading boundary so the Model always
     ;; receives a clean vocabulary even when the :llm-node C1 parse arrives as an
     ;; EDN string / double-nested (else a malformed vocab would silently drop the
     ;; constraint and re-fragment — the exact bug GC-6 closes).
     :vocabulary (synth/normalize-vocabulary (get-in r [:outputs synth/vocabulary-key]))
     :tick-id (:tick-id r)
     :error (:error r)}))

;; =============================================================================
;; MT-2 — the SELECT-CONTAINERS seam: structural pre-filter (MT-1, deterministic) →
;; LLM relevance RANK (a delegated :llm sheet, mirror synthesize-vocab) → bounded
;; take, producing the `:selected-containers` list the Extract orchestrator consumes.
;; =============================================================================

(def select-rank-subbehavior-name
  "Canonical registry name for the MT-2 container relevance-RANK subbehavior. Like
   synthesize-vocab it bakes in NO source path — it ranks the containers it is handed
   by relevance to the GOAL read at runtime, so a SINGLE sheet serves every source."
  "ontology-select-rank/rank@v1")

(defn select-rank-sheet-id-for []
  (dsl/sheet-id-for-name select-rank-subbehavior-name))

(def selected-container-names-key
  "The rank subbehavior's OUTPUT: the container NAMES ordered most-relevant-first.
   Relevance ONLY — the model reorders the names it is GIVEN; it never invents or
   renames a container (the central seam reconciles against the known names)."
  :selected-container-names)

(def selected-container-names-schema
  "C1 — the CONCRETE `[:vector :string]` schema for the `:selected-container-names`
   write (the same load-bearing per-field-type fix competency-questions uses, so the
   `:llm` executor parses the field into real Clojure data, not raw EDN/JSON text).
   MT-12 — SUPERSEDED as the ranker's output by `container-coverage-schema` (the
   coverage MAP); kept for the SLICE-1 back-compat flat-name path + old-caller docs."
  [:vector :string])

(def container-coverage-key
  "MT-12 — the coverage-aware ranker's OUTPUT key: the container COVERAGE MAP (a
   vector of `{:name … :serves-cqs [<idx> …] :relevance …}` entries, vector ORDER =
   relevance ranking, most-relevant FIRST). Replaces the flat `selected-container-
   names-key` so the ranker reports, per container, WHICH numbered competency
   questions it helps answer — the signal SLICE-1 `select-containers` promotes on."
  :container-coverage)

(def container-coverage-schema
  "MT-12 — the coverage-aware ranker output schema. A CONCRETE `[:vector [:map …]]`
   with CONCRETE leaf types + `:description`s + a STRING `:enum` (the MT-11 C1 lesson,
   VERBATIM — a bare `:any`/keyword leaf would render \"any value\" and the `:llm`
   executor would hand back a raw string instead of parsed data). Vector ORDER =
   relevance ranking (most-relevant FIRST); each entry names the container + the
   0-based indices of the numbered competency-questions it helps ANSWER.
   Domain-agnostic (#12): names + indices are runtime-discovered — CODE names none."
  [:vector [:map {:closed false}
            [:name [:string {:description "the container's EXACT :name, copied verbatim from the candidates"}]]
            [:serves-cqs [:vector {:description "0-based indices of the numbered competency-questions this container helps ANSWER (may be empty)"}
                          :int]]
            [:relevance {:optional true}
             [:enum {:description "overall relevance of this container to the goal"} "high" "medium" "low"]]]])

(def rank-candidates-schema
  "The rank node's READ input — a vector of container SUMMARIES (name + structural
   shape + columns + approx-row-count). The model sees the REAL column headers to
   judge relevance, but CODE names none (#12) — every summary is discovered from the
   source at runtime. `{:closed false}` tolerates extra per-medium addressing."
  [:vector [:map {:closed false}
            [:name {:optional true} :string]
            [:shape {:optional true} :keyword]
            [:columns {:optional true} [:vector :string]]
            [:approx-row-count {:optional true} :int]]])

(defn select-rank-prompt
  "MT-12 — the COVERAGE-AWARE relevance-rank node prompt: given the GOAL, a NUMBERED
   list of COMPETENCY QUESTIONS the built ontology must be able to answer, and the
   container SUMMARIES, for EACH container decide its overall relevance + WHICH of the
   numbered competency questions it helps ANSWER (by 0-based index), and order the
   containers most-relevant-FIRST. `:reasoning` FIRST (#13). RELEVANCE + COVERAGE only —
   use the EXACT names given, never rename / invent / merge a container.

   `cq-list` — the CQ strings, rendered into a numbered list here at sheet-build so the
   0-based indices are UNAMBIGUOUS (the same list is ALSO a runtime `:competency-
   questions` read; the SLICE-0 prototype proved rendering + reading both parses).
   nil/empty `cq-list` → NO numbered questions → pure relevance ranking with empty
   `:serves-cqs` (back-compat: SLICE-1 then no-ops promotion → today's take-cap).

   Domain-agnostic (#12): the goal + CQs + summaries are runtime data; no vertical
   entity / column / table name is baked in."
  ([] (select-rank-prompt nil))
  ([cq-list]
   (let [cqs (vec cq-list)
         numbered (if (seq cqs)
                    (str/join "\n" (map-indexed (fn [i q] (str "  " i ". " q)) cqs))
                    "  (none provided — rank on relevance alone; leave :serves-cqs empty)")]
     (str
      "*** HOW THIS NODE WORKS (read carefully) ***\n"
      "You are a single REASONING step. You are GIVEN three inputs as context: the GOAL "
      "(`goal`, provided at runtime), a NUMBERED list of COMPETENCY QUESTIONS the built "
      "ontology must be able to answer (`competency-questions`, provided at runtime and "
      "reproduced below), and a list of container SUMMARIES (`candidates`, one per "
      "structurally-meaningful container that survived the deterministic pre-filter). "
      "Each summary carries the container's `:name` (its EXACT identifier), its "
      "structural `:shape`, its `:columns` (the real column headers), and its "
      "`:approx-row-count`. You do NOT call tools, you do NOT explore the source, and "
      "you do NOT emit a behavior tree — you THINK over the goal + questions + summaries "
      "and PRODUCE the structured output below. Ignore any general guidance about tool "
      "sessions or `emit-tree!`.\n\n"
      "*** THE NUMBERED COMPETENCY QUESTIONS (0-based) ***\n"
      numbered
      "\n\n*** YOUR JOB — RANK by RELEVANCE + map each container to the questions it serves ***\n"
      "Order the containers MOST-RELEVANT-FIRST (judge relevance from each container's "
      "columns + shape + name against what the goal is about — central ranks high, "
      "peripheral/off-topic ranks low). For EACH container, ALSO decide WHICH of the "
      "numbered competency questions it helps ANSWER — by their 0-based indices. Judge "
      "coverage from the container's columns + shape + name: a container may serve zero, "
      "one, or several questions. You MAY omit a container you judge clearly irrelevant "
      "(it will simply be considered last).\n"
      "CRITICAL: this is a RELEVANCE + COVERAGE judgment ONLY. Use the EXACT `:name` "
      "strings you were given — do NOT rename a container, do NOT invent a name, do NOT "
      "merge or split containers. Use each name verbatim exactly as it appears in the "
      "summaries.\n\n"
      "*** YOUR OUTPUT — produce these fields, REASONING FIRST (#13) ***\n"
      "  1. `reasoning` — FIRST, before anything else: think through, per question, "
      "which containers can answer it, and which containers the goal most needs and why "
      "(reading their columns/shape/name). Chain-of-thought BEFORE the ordering.\n"
      "  2. `container-coverage` — a VECTOR of {:name <exact> :serves-cqs [<int idx> …] "
      ":relevance \"high\"|\"medium\"|\"low\"}, ordered MOST-RELEVANT-FIRST. Use the "
      "exact `:name` from the summaries; `:serves-cqs` is the 0-based indices of the "
      "numbered questions above (may be empty). Emit REAL structured Clojure data (a "
      "vector of maps), NOT a JSON string and NOT prose."))))

(defn select-rank-subbehavior-def
  "MT-12 — the COVERAGE-AWARE relevance-rank subbehavior workflow definition — a
   single `:llm` node (single-turn reasoning over goal + numbered CQs + candidate
   summaries; clone of the synthesize-vocab / derive-cqs node shape). NOT a
   `:repl-researcher`.

   `competency-questions` — the runtime CQ set, rendered into the prompt's numbered
   list at sheet-build (unambiguous 0-based indices) AND declared as a runtime
   `:competency-questions` read (the SLICE-0 prototype proved both). nil/empty →
   pure relevance ranking with empty `:serves-cqs` (back-compat).

   Contract (public `:reads`/`:writes`):
     :reads  [:goal :competency-questions :candidates]
     :writes [:reasoning :container-coverage]           (#13 reasoning FIRST)"
  [{:keys [model competency-questions]}]
  (let [nm select-rank-subbehavior-name
        mdl (or model "google/gemini-3-flash-preview")]
    (dsl/workflow nm
      (dsl/blackboard
       {:goal :string
        :competency-questions [:vector :string]
        :candidates rank-candidates-schema
        :reasoning :string
        container-coverage-key container-coverage-schema})
      (dsl/sequence "select-rank-root"
        (dsl/llm "rank"
          :model mdl
          :instruction (select-rank-prompt competency-questions)
          :reads [:goal :competency-questions :candidates]
          ;; #13 — :reasoning FIRST (chain-of-thought before the coverage map).
          :writes [:reasoning container-coverage-key])))))

(defn register-select-rank-subbehavior!
  "REGISTER (build, idempotent) the relevance-rank subbehavior sheet and return its
   deterministic sheet-id. `competency-questions` (MT-12) is threaded into the def so
   the numbered CQ list renders into the prompt; nil/empty → the pure-relevance sheet.
   Re-registering an unchanged def is a no-op (same id); a changed CQ set rebuilds the
   sheet in place (build-workflow! is idempotent + serialized per sheet-id)."
  [ctx {:keys [model competency-questions]}]
  (dsl/build-workflow! ctx (select-rank-subbehavior-def
                            {:model model :competency-questions competency-questions})))

(defn- normalized-tokens
  "The lowercase alphanumeric tokens of a name/scheme, dropping trivially-short
   tokens (< 3 chars — `id`, `of`, `a`) so a match rests on a MEANINGFUL shared
   token, not a stopword. Pure structural string logic — names no domain (#12)."
  [s]
  (->> (str/split (str/lower-case (str s)) #"[^a-z0-9]+")
       (remove str/blank?)
       (filter #(>= (count %) 3))
       set))

(defn- tokens-match?
  "Do two normalized tokens denote the SAME concept? Equal, OR one is a PREFIX of the
   other with the shorter token >= 4 chars — so singular/plural (`occupation` ~
   `occupations`) and stem variants match without a brittle per-word list, while a
   short accidental prefix cannot force a spurious match. Pure structural (#12)."
  [a b]
  (or (= a b)
      (and (>= (min (count a) (count b)) 4)
           (or (str/starts-with? a b) (str/starts-with? b a)))))

(defn- graph-parent-resolver
  "SL-A3 CROSS-SOURCE seam: build a pure `(fn [parent-name] -> boolean)` that answers
   \"does this subordinate's parent entity already EXIST in the accreted graph?\" from
   the GM-1 graph-context SNAPSHOT (the same digest the Model receives — a bounded
   `:entity-types` list, NOT a whole-graph scan). Because SL-A1's parent identifier is
   a same-source CONTAINER NAME while the graph indexes entities by URI SCHEME, the
   match is a GENERAL normalized-token overlap between the parent name and the existing
   entity-type schemes (+ their content-sample types) — no domain literal, no per-source
   rule. Conservative: a parent with no meaningful shared token does NOT resolve (→ the
   subordinate is surfaced as an orphan for the orchestrator, never silently ridden
   along). nil/empty graph-context → nil (no cross-source resolution; same-source only).

   Known limitation (surfaced, not hidden): the container-name ↔ entity-URI-scheme
   bridge is heuristic. The robust seam is to thread the parent's DISCOVERED canonical
   entity-type through the reference-signal so resolution is an EXACT scheme lookup — a
   small future slice; this default is the honest interim."
  [graph-context]
  (let [types (concat (map :type (:entity-types graph-context))
                      (map :type (:content-sample graph-context)))
        type-tokens (into #{} (mapcat normalized-tokens) types)]
    (when (seq type-tokens)
      (fn [parent-name]
        (let [pt (normalized-tokens parent-name)]
          (boolean (some (fn [a] (some #(tokens-match? a %) type-tokens)) pt)))))))

(defn delegate-select-containers!
  "MT-2 production SELECT-CONTAINERS seam: turn a source's containers into the
   SELECTED, ranked, bounded `:selected-containers` list the Extract orchestrator
   consumes. Runs the pure pipeline (`csel/classify-source-containers` →
   `csel/select-containers`) with the delegated `:llm` relevance rank as `rank-fn`.

   - Single-container (or empty) source → NO selection (`:selected-containers` nil),
     so the Extract orchestrator keeps today's take-cap path unchanged (the csv N=1
     path stays green — backward compat).
   - The structural pre-filter drops bridge/reference noise DETERMINISTICALLY (MT-1);
     the survivors are RANKED by the delegated `:llm` sheet, RECONCILED against the
     known survivor names (invented names ignored, omitted survivors appended — never
     a silent drop), and bounded by `cap`.
   - If the rank `:delegate` FAILS, degrade HONESTLY to the structural survivors in
     list order with the reason SURFACED in `:selection-report` (NOT a silent swallow
     — #5). Any hard failure (no contract, unreadable source) likewise degrades to
     NO selection with a surfaced reason (take-cap fallback), never a throw.

   MT-12 — `competency-questions` (the runtime CQ set) is threaded into the ranker
   sheet (the numbered list + a `:competency-questions` read), the rank returns the
   coverage MAP (`:container-coverage`), and `:cqs` is passed to SLICE-1
   `select-containers` so an under-served CQ can PROMOTE its serving container above
   the flat take-cap. nil/empty CQs → empty `:serves-cqs` → no promotion (back-compat).

   Returns `{:selected-containers [<container+shape+roles> …]|nil :selection-report …}`.
   `list-fn`/`stream-fn` default to the uniform container contract; tests inject fakes.

   W1b — when `ctx` (carrying an `:event-store`) and `:ontology-id` are both
   supplied, each classified container's SHAPE verdict is persisted as an
   `:ontology/container-shape-classified` event (pure observability; a future
   forensic reads the shape directly instead of re-inferring it). Emission is
   BEST-EFFORT — a persistence failure NEVER fails selection; the return value
   is unchanged whether or not the events land. Scope boundary: only the
   MULTI-container path classifies, so shape verdicts are persisted only for
   multi-container sources (workbooks / multi-table DBs). The ≤1-container path
   (single CSV/SQL sources) returns early WITHOUT classifying (take-cap), so it
   emits no shape event."
  [ctx {:keys [ontology-id source goal model max-containers list-fn stream-fn
               competency-questions graph-context]}]
  (try
    (let [list-fn (or list-fn csel/default-list-fn)
          all (vec (list-fn source))
          cap (or max-containers extract/default-max-containers)
          ;; MT-12 — normalize the runtime CQ set to a vector ONCE (nil → []), so the
          ;; sheet input satisfies the `[:vector :string]` bb-schema and SLICE-1
          ;; `select-containers` sees a concrete `:cqs` (empty → no-op promotion).
          cqs (vec competency-questions)]
      (if (<= (count all) 1)
        {:selected-containers nil
         :selection-report {:containers-total (count all)
                            :reason (str "single-container (or empty) source — no "
                                         "selection needed; Extract uses take-cap")}}
        (let [;; Slice I — paired phase markers bound the container PROFILING /
              ;; shape-classification + rank phase (the pseo forensic's 10.5-min
              ;; uninstrumented gap). Best-effort; never fails selection.
              _ (cmds/record-phase-marker! ctx ontology-id :container-profiling :started
                                           "profile + shape-classify + rank containers")
              candidates (csel/classify-source-containers
                          source (cond-> {:list-fn (constantly all)}
                                   stream-fn (assoc :stream-fn stream-fn)))
              ;; W1b — BEST-EFFORT persist each container's shape verdict as an
              ;; :ontology/container-shape-classified event. Pure observability;
              ;; a persistence error NEVER fails selection (each dispatch is
              ;; wrapped, and the return value below is independent of this).
              ;; Only when ctx carries an :event-store AND an :ontology-id is
              ;; supplied — tests injecting fakes without a store skip emission
              ;; entirely (skipped, not errored).
              _ (when (and ontology-id (:event-store ctx))
                  (doseq [c candidates]
                    (try
                      (cp/process-command
                       (assoc ctx :command
                              (cond-> {:command/name :ontology/record-container-shape
                                       :command/id (random-uuid)
                                       :command/timestamp (time/now)
                                       :ontology-id ontology-id
                                       :container-name (:name c)
                                       :keep? (:keep? c)
                                       :bounded-sample? (:bounded-sample? c)
                                       :row-count (:row-count c)
                                       :header (vec (:header c))
                                       :stats (vec (:stats c))}
                                (some? (:shape c)) (assoc :shape (:shape c))
                                (some? (:roles c)) (assoc :roles (:roles c))
                                (some? (:type source)) (assoc :source-type (:type source))
                                (some? (:path source)) (assoc :source-path (:path source)))))
                      (catch Throwable _ nil))))
              rank-degrade (atom nil)
              rank-fn
              (fn [g survivors]
                (try
                  (let [summaries (mapv (fn [c] {:name (:name c)
                                                 :shape (:shape c)
                                                 :columns (vec (:header c))
                                                 :approx-row-count (:row-count c)})
                                        survivors)
                        sub-id (register-select-rank-subbehavior!
                                ctx {:model model :competency-questions cqs})
                        r (delegate-subbehavior!
                           ctx {:central-name "ontology-central/select-rank@v1"
                                :target-sheet-id sub-id
                                :timeout-ms default-llm-delegate-timeout-ms  ;; MS-5 — not the flat 180s
                                :bb-schema {:goal :string
                                            :competency-questions [:vector :string]
                                            :candidates rank-candidates-schema
                                            :reasoning :string
                                            container-coverage-key
                                            container-coverage-schema}
                                :reads [:goal :competency-questions :candidates]
                                :writes [container-coverage-key]
                                :inputs {"goal" (or g "")
                                         "competency-questions" cqs
                                         "candidates" summaries}})
                        ;; MT-12 — the coverage MAP is a `[:vector [:map …]]` write that
                        ;; crosses `:delegate`, so (like the model-spec, MT-10) it
                        ;; INTERMITTENTLY arrives as an unparsed STRING (measured ~1/6).
                        ;; Coerce the read-back with the SAME generic string→vector-of-maps
                        ;; coercion (EDN → JSON → hybrid → []; keywordizes keys) so
                        ;; select-containers always sees a real vector, never char-iterates
                        ;; a degraded string. A genuinely-unparseable string → [] (honest
                        ;; degrade → list order), never garbage.
                        ;; MT-12 — the coverage MAP is a `[:vector [:map …]]` write that
                        ;; crosses `:delegate`, so (like model-spec, MT-10) it intermittently
                        ;; degrades in TWO C1-family ways (both measured live): (1) it arrives
                        ;; as an unparsed STRING; (2) it arrives as a vector whose entry keys
                        ;; are NAMESPACED (`::name` instead of `:name`), so plain-key reads
                        ;; return nil. Coerce the string (EDN → JSON → hybrid → []) AND
                        ;; normalize every entry key to a PLAIN keyword (strip any namespace),
                        ;; so select-containers always reads `:name`/`:serves-cqs`. A
                        ;; genuinely-unparseable value → [] (honest degrade → list order).
                        ;; CONNECT-1 — the C1 crossing ALSO mangles keys to
                        ;; `(keyword ":name")` (prints `::name`), which the old
                        ;; `(keyword (name k))` did NOT repair (name is still
                        ;; ":name") → `(:name entry)` nil → ranking DROPPED →
                        ;; alphabetical extract → disconnected graph. Reuse the ONE
                        ;; shared leading-colon-stripping normalizer (no fork).
                        plain-keys (fn [m]
                                     (if (map? m)
                                       (into {} (map (fn [[k v]]
                                                       [(if (or (keyword? k) (string? k))
                                                          (vb/normalize-entry-key k) k)
                                                        v]))
                                             m)
                                       m))
                        coverage (mapv plain-keys
                                       (vb/coerce-entity-types
                                        (get-in r [:outputs container-coverage-key])))]
                    (if (= :success (:status r))
                      ;; the COVERAGE MAP (vector of {:name :serves-cqs …}); SLICE-1
                      ;; select-containers coerces + reconciles it. nil-on-success →
                      ;; select-containers falls back to survivor list order.
                      coverage
                      ;; honest degrade — surface the reason, return nil so
                      ;; select-containers falls back to survivor list order (#5).
                      (do (reset! rank-degrade (or (:error r) :rank-delegate-failed))
                          nil)))
                  (catch Throwable t
                    (reset! rank-degrade (.getMessage t))
                    nil)))
              ;; SL-A1 — the deterministic, domain-agnostic REFERENCE SIGNAL over THIS
              ;; source's containers (per-container role + outgoing/incoming references +
              ;; cardinality + measured hints). Computed here where every candidate's
              ;; stats/signatures are in scope; pure (no store read, no new scan).
              reference-signal (csel/reference-signal candidates)
              ;; SL-A3 — the CROSS-SOURCE parent resolver, built from the GM-1 graph-context
              ;; snapshot ALREADY computed for this source's Model (no extra scan). nil when
              ;; no graph-context is threaded → same-source ride-along only.
              parent-in-graph? (graph-parent-resolver graph-context)
              result (csel/select-containers candidates
                                             {:goal goal :cqs cqs :cap cap
                                              ;; SL-A3 — ROLE-AWARE budget + subordinate
                                              ;; ride-along: the cap is an ENTITY budget;
                                              ;; a subordinate rides along a selected parent
                                              ;; (this source OR the accreted graph) without
                                              ;; consuming a slot; a relevant-but-parentless
                                              ;; subordinate is surfaced as :orphan-subordinate.
                                              :reference-signal reference-signal
                                              :parent-in-graph? parent-in-graph?
                                              :rank-fn rank-fn})
              _ (cmds/record-phase-marker! ctx ontology-id :container-profiling :completed
                                           "profile + shape-classify + rank containers")]
          {:selected-containers (:selected result)
           :reference-signal reference-signal
           :selection-report (assoc (:report result)
                                    :rank-degraded (boolean @rank-degrade)
                                    :rank-degrade-reason @rank-degrade)})))
    (catch Throwable t
      {:selected-containers nil
       :selection-report {:reason (str "container selection failed; Extract falls back "
                                       "to take-cap (honest degrade — #5)")
                          :error (.getMessage t)}})))

;; =============================================================================
;; The CQ gate — run IN-PROCESS with the judge capability (the judge fn cannot
;; cross :delegate). REUSE the EB8 subbehavior's `run-gate!` (S15 evaluate-cqs!).
;; =============================================================================

(defn run-cq-gate!
  "Run the S15 CQ gate IN-PROCESS with the judge capability. REUSES the EB8
   subbehavior's `run-gate!` (which reuses `evaluate-cqs!` — the S15 three-layer
   retrieve-then-judge runner) — NO fork. The judge-fn is a Clojure FN VALUE that
   cannot cross the `:delegate` blackboard, so the gate runs in-process here.

   Returns `{:cq-verdict [...] :graph-health <map> :evaluated <vector>}`. The
   verdict is read back off the projection (discipline 7, inside `run-gate!`).
   `:evaluated` is the per-CQ `{:cq-text :verdict …}` shape `failing-cq-verdicts`
   reads (re-housed from the raw verdict so the DT8 unanswerable read still works)."
  [ctx {:keys [ontology-id judge-fn]}]
  (let [gate (vcq/run-gate! ctx {:ontology-id ontology-id :judge-fn judge-fn})
        verdict (vec (:cq-verdict gate))
        evaluated (mapv (fn [v]
                          {:cq-text (or (:cq-text v) (:cq-index v))
                           :verdict (:verdict v)
                           :reasoning (:reasoning v)
                           :gaps (:gaps v)})
                        verdict)]
    {:cq-verdict verdict
     :graph-health (:graph-health gate)
     :evaluated evaluated
     :run-reason (:run-reason gate)}))

(defn gate-passed?
  "Apply build!'s exit-criterion to a graph-health metric — the SAME gate
   `build!`/the deterministic skeleton uses (REUSE `skeleton/default-exit-criterion`:
   pass-rate ≥ 0.8 AND unknown-rate ≤ 0.3). Domain-agnostic, no fork."
  [graph-health exit-criterion]
  (let [{:keys [pass-rate-min unknown-rate-max]}
        (merge skeleton/default-exit-criterion exit-criterion)
        pass-rate (or (:pass-rate graph-health) 0.0)
        unk-rate (or (:unknown-rate graph-health) 0.0)]
    (and (>= pass-rate pass-rate-min) (<= unk-rate unknown-rate-max))))

;; =============================================================================
;; The ROUTE seam — map a failing CQ + graph-health → the closing subbehavior
;; (production: the :llm/decision sheet; tests stub a deterministic mapping)
;; =============================================================================

(defn route-decision!
  "Production ROUTE seam: invoke the ROUTE `:llm`/decision sheet for ONE failing CQ
   + the graph-health, returning the routed subbehavior keyword (one of
   `routable-subbehaviors`). `:reasoning` is written FIRST on the node (#13). The
   decision is the model's reasoning over the CQ + graph-health (NOT a phrase table,
   #7/#12). The node is invoked DIRECTLY (not via `:delegate`) because a route
   decision needs no isolated child blackboard — it is a single reasoning step on
   the central tree's own scope."
  [ctx {:keys [route-sheet-id failing-cq graph-health]}]
  (let [tick-id (random-uuid)
        result (dsl/execute ctx route-sheet-id
                                {"failing-cq" failing-cq
                                 "graph-health" graph-health}
                                :timeout-ms 120000 :tick-id tick-id)
        ;; Discipline 7: read :route/:reasoning back off the tick blackboard
        ;; projection. That projection is metadata-only (storage-amplification
        ;; design) — resolve the node's written values from the value log.
        parent-bb (dsl/get-tick-blackboard ctx tick-id)
        resolved (dsl/value-log-resolve-values
                  ctx (:tenant-id ctx) tick-id parent-bb [:route :reasoning])
        route (get resolved :route)
        route-kw (cond
                   (keyword? route) route
                   (string? route) (keyword (str/replace route #"^:" ""))
                   :else :terminate)]
    {:status (:status result)
     :route (if (contains? routable-subbehaviors route-kw) route-kw :terminate)
     :reasoning (get resolved :reasoning)
     :tick-id tick-id}))

;; =============================================================================
;; The CENTRAL EVOLVER LOOP — re-house DT8's cq-driven loop; route to subbehaviors
;; =============================================================================

(def default-evolver-config
  "EB10 adaptive-loop budget + gate knobs (re-housed from `dt/default-cq-loop-config`).
   `:max-iterations` is the HARD bound on focused route-and-close iterations after
   the initial build (so the loop ALWAYS terminates regardless of model behavior).

   CQ-1 `:futility-epsilon` — the PRE-RECONCILE futility cost-guard. A focal
   :extract/:model close reconciles every draft against the graph (the dominant
   cost); when the re-extract's drafts add a NEW-distinct-canonical-URI FRACTION
   (new / drafts) BELOW this epsilon, the close is a near-total RE-MINT that cannot
   answer the :extract CQ, so the reconcile+embed are SKIPPED and the CQ is marked
   unanswerable. A documented cost-guard grounded against the real pseo store
   (18,439 landed; the futile iteration-2's +10-new = 0.000542 fraction is 18× below
   0.01; ~185+ new distinct entities on an 18k re-extract stays productive) — NOT a
   constant fitted to any one build's exact new-count."
  {:max-iterations 3
   :futility-epsilon 0.01})

(defn- focal-close!
  "Re-invoke the routed CLOSING subbehavior FOCALLY (NOT a full rebuild) for a
   failing CQ. Maps the ROUTE keyword to the subbehavior seam:
     :extract / :model → re-run the per-source Model→Extract pipeline (re-decide /
                         re-author the extraction), re-land via Reconcile.
     :reconcile        → re-link the current graph (Reconcile over the existing
                         landed drafts — no new extraction).
     :axiom            → re-emit TBox axioms (Axiom/TBox) from the held candidates.
     :terminate        → no close (handled by the caller — the source lacks it).
   Returns `{:status :ok/:failed :closed <route> …}`; honest on failure (#5)."
  [ctx {:keys [route ontology-id source goal profile vocabulary model resilient?
               pipeline-sheet-id source-uri-sets held-candidate-axioms held-model-spec
               held-embed-fields max-containers max-windows
               graph-concept-uris futility-epsilon
               seams]}]
  (let [{:keys [model-extract-fn reconcile-fn axiom-fn embed-fn]} seams
        ;; CQ-1 — the cost-guard epsilon (caller-overridable; default from config).
        futility-epsilon (or futility-epsilon (:futility-epsilon default-evolver-config))]
    (case route
      (:extract :model)
      ;; re-run the per-source pipeline (re-model + re-extract) → re-land + re-embed.
      ;; GC-6 — the re-model/re-extract obeys the SAME shared vocabulary.
      ;; GM-1 — the focal re-model sees the CURRENT (now fully-built) graph in context,
      ;; so a re-model attaches to the existing entities instead of re-minting them.
      (let [graph-context (gcs/graph-context-snapshot ctx ontology-id)
            mx ((or model-extract-fn delegate-model-extract!)
                ctx {:source source :goal goal :profile profile :vocabulary vocabulary
                     :graph-context graph-context
                     ;; REF-1 — the ontology the refusal log is keyed by. A focal
                     ;; re-model is a SECOND pass over an already-landed source,
                     ;; so it is exactly where a refusal most needs to be
                     ;; readable from the store afterwards.
                     :ontology-id ontology-id
                     ;; IK-4 — the focal re-model is a SECOND pass over a source whose
                     ;; concepts are already landed, so it is exactly where a re-key
                     ;; would fragment a live graph. It reads the landed keying (field
                     ;; names, from the persisted revision) + the landed types (from
                     ;; the graph) and gets the SAME refusal the first pass would.
                     :landed-model-spec (landed-model-spec-for ctx ontology-id source)
                     :landed-types (gcs/landed-entity-types ctx ontology-id)
                     ;; GC-9 — the focal re-extract obeys the SAME reduced caps.
                     :max-containers max-containers :max-windows max-windows
                     :pipeline-sheet-id pipeline-sheet-id :model model :resilient? resilient?})]
        (if (not= :success (:status mx))
          {:status :failed :closed route :error (:error mx) :stage :model-extract}
          ;; CQ-1 — the PRE-RECONCILE futility gate. The extract's drafts already
          ;; carry GC-1-canonical URIs (canonicalize-drafts runs INSIDE the extract
          ;; sheet), so the new-distinct-URI fraction vs the CURRENT graph is a valid
          ;; canonical-space measure. `graph-concept-uris` is the loop's pre-close
          ;; snapshot (before the extract could land anything); if absent, read the
          ;; current projection (production model-extract does NOT land, so a fresh
          ;; read is the same set). When the fraction is below the cost-guard epsilon
          ;; the re-extract is a near-total RE-MINT that cannot answer the :extract CQ
          ;; — SKIP the reconcile (the ~18min dominant cost) AND the embed, and return
          ;; :futile? so the loop marks the CQ unanswerable without re-gating.
          (let [draft-uris (into #{} (keep :uri) (:concept-drafts mx))
                graph-uris (or graph-concept-uris
                               (into #{} (map :uri) (rm/get-concepts ctx {:ontology-id ontology-id})))
                new-uris (set/difference draft-uris graph-uris)
                new-count (count new-uris)
                draft-count (count draft-uris)
                new-fraction (if (pos? draft-count) (/ (double new-count) draft-count) 0.0)
                futile? (or (zero? draft-count) (< new-fraction futility-epsilon))]
           (if futile?
             {:status :ok :closed route :futile? true
              :new-concept-uris new-count
              :draft-concept-uris draft-count
              :new-concept-fraction new-fraction
              :reconcile-status :skipped-futile}
             (let [rc ((or reconcile-fn delegate-reconcile!)
                    ctx {:ontology-id ontology-id
                         :concept-drafts (:concept-drafts mx)
                         :relationship-drafts (:relationship-drafts mx)
                         :source-uri-sets source-uri-sets :model model})
                _ ((or embed-fn delegate-embed!)
                   ctx {:ontology-id ontology-id :embed-fields (:embed-fields mx) :model model})]
            (cond-> {:status :ok :closed route
                     :concept-drafts (:concept-drafts mx)
                     ;; MS-2 — THREAD the reconcile's status (previously `rc` was read
                     ;; only for :reconcile-report — a timed-out focal reconcile vanished
                     ;; into :status :ok). Never drop a non-:success.
                     :reconcile-status (:status rc)
                     :reconcile-report (:reconcile-report rc)}
              ;; MS-4 — the reconcile ERROR travels too (bounded) — the loop
              ;; history entry is forensically readable without the giant
              ;; node-execution events.
              (some? (:error rc))
              (assoc :reconcile-error (bounded-error-str (:error rc)))))))))

      :reconcile
      ;; re-link the CURRENT graph (no new extraction — connect what is already
      ;; landed). Reconcile with empty drafts re-runs the entity/attr reconcile.
      (let [rc ((or reconcile-fn delegate-reconcile!)
                ctx {:ontology-id ontology-id
                     :concept-drafts [] :relationship-drafts []
                     :source-uri-sets source-uri-sets :model model})]
        (cond-> {:status (if (= :success (:status rc)) :ok :failed)
                 :closed route
                 ;; MS-2 — the same :reconcile-status key as the :extract/:model route
                 ;; (uniform read across routes).
                 :reconcile-status (:status rc)
                 :reconcile-report (:reconcile-report rc) :error (:error rc)}
          ;; MS-4 — the same :reconcile-error key as the :extract/:model route
          ;; (uniform, bounded).
          (some? (:error rc))
          (assoc :reconcile-error (bounded-error-str (:error rc)))))

      :axiom
      ;; re-emit TBox axioms from the held candidate-axioms (no new extraction).
      (let [ax ((or axiom-fn delegate-axiom!)
                ctx {:ontology-id ontology-id
                     :candidate-axioms held-candidate-axioms
                     :model-spec held-model-spec :model model})]
        {:status (if (= :success (:status ax)) :ok :failed)
         :closed route :axiom-report (:axiom-report ax) :error (:error ax)})

      ;; :terminate or unknown — no close attempted.
      {:status :ok :closed :terminate})))

(defn cq-objective-loop!
  "EB10 — the central evolver's CQ-objective loop. RE-HOUSES DT8's `cq-driven-loop!`
   SHAPE, but each focused close re-invokes the ROUTED SUBBEHAVIOR (not the inline
   transform node). The CQ-gate is the loop OBJECTIVE: a failing CQ ROUTES (the
   adaptive :llm/decision node, `:reasoning` first) to the subbehavior that closes
   it, re-invoked FOCALLY, re-gated → pass; a genuinely-unanswerable / :terminate-
   routed CQ terminates HONESTLY (no spin, no false-green); budget-bounded.

   Each iteration:
     1. read the per-CQ verdicts (the IN-PROCESS S15 gate);
     2. for each STILL-FAILING, not-yet-unanswerable CQ, ROUTE (the :llm/decision
        node) → the closing subbehavior (or :terminate);
     3. re-invoke the routed subbehavior FOCALLY (`focal-close!`);
     4. re-GATE in-process; branch:
          gate now passes        → DONE (:complete);
          route said :terminate, OR the close grew the graph by NOTHING toward the
            CQ                    → that CQ is UNANSWERABLE → surface + stop chasing;
          else loop (budget permitting).

   ALWAYS terminates: stops on a pass, on all-remaining-unanswerable, or on budget
   exhaustion — and ALWAYS surfaces a `:termination-reason` ∈ {:cq-gate-passed
   :all-remaining-unanswerable :budget-exhausted}. NEVER spins; NEVER false-greens
   (an unanswerable/budget termination is `:status :failed-cq` carrying the reason).

   Injected seams (production defaults; tests stub them deterministically):
     :gate-fn   — (fn [ctx {:ontology-id :judge-fn}] {:cq-verdict :graph-health
                  :evaluated}). Default `run-cq-gate!` (in-process S15 + judge).
     :route-fn  — (fn [ctx {:route-sheet-id :failing-cq :graph-health}] {:route kw}).
                  Default `route-decision!` (the :llm/decision node).
     :model-extract-fn / :reconcile-fn / :axiom-fn / :embed-fn — the focal-close
                  subbehavior seams. Defaults delegate to the real subbehaviors."
  [ctx {:keys [ontology-id source goal profile vocabulary judge-fn exit-criterion model
               resilient? evolver-config pipeline-sheet-id route-sheet-id
               source-uri-sets held-candidate-axioms held-model-spec held-embed-fields
               max-containers max-windows
               gate-fn route-fn model-extract-fn reconcile-fn axiom-fn embed-fn]}]
  (let [{:keys [max-iterations futility-epsilon]} (merge default-evolver-config evolver-config)
        gate-fn (or gate-fn run-cq-gate!)
        route-fn (or route-fn route-decision!)
        seams {:model-extract-fn model-extract-fn :reconcile-fn reconcile-fn
               :axiom-fn axiom-fn :embed-fn embed-fn}
        ;; SL-B6 — the PROGRESS signal must reflect GENUINE new entity data toward
        ;; the failing CQ, NOT raw graph-size count churn. The old signal counted
        ;; (concepts + relationships): a focal re-extract aimed at a CQ whose data
        ;; the source LACKS still re-emits edges / re-mints URIs, so the raw count
        ;; ticked up with ZERO new distinct entity → the loop read it as "grew" and
        ;; burned every iteration on slow full re-extracts. We snapshot the set of
        ;; DISTINCT concept URIs instead (exact-URI re-mints collapse — they add no
        ;; member); relationships are OUT of the futility signal (an idempotent /
        ;; re-linked edge is not new entity data). See `made-progress?` below.
        distinct-concept-uris (fn [] (into #{} (map :uri)
                                           (rm/get-concepts ctx {:ontology-id ontology-id})))
        ;; the set of still-failing CQ texts a gate reports (fail/unknown = a gap).
        failing-cq-texts (fn [gate] (into #{} (map :cq-text)
                                          (dt/failing-cq-verdicts (:evaluated gate))))
        ;; the initial gate over the freshly-built graph.
        initial (gate-fn ctx {:ontology-id ontology-id :judge-fn judge-fn})]
    (loop [iteration 0
           gate initial
           history []
           unanswerable #{}]
      (let [passed? (gate-passed? (:graph-health gate) exit-criterion)
            gaps (dt/failing-cq-verdicts (:evaluated gate))
            targetable (filterv #(not (contains? unanswerable (:cq-text %))) gaps)]
        (cond
          ;; the gate passed — DONE (the OBJECTIVE is met).
          passed?
          {:status :complete
           :ontology-id ontology-id
           :graph-health (:graph-health gate)
           :cq-verdict (:cq-verdict gate)
           :cq-loop {:iterations iteration
                     :termination-reason :cq-gate-passed
                     :unanswerable-cqs (vec unanswerable)
                     :history history}}

          ;; budget exhausted — terminate honestly with the still-failing verdict.
          (>= iteration max-iterations)
          {:status :failed-cq
           :ontology-id ontology-id
           :graph-health (:graph-health gate)
           :cq-verdict (:cq-verdict gate)
           :cq-loop {:iterations iteration
                     :termination-reason :budget-exhausted
                     :unanswerable-cqs (vec unanswerable)
                     :history history}}

          ;; every still-failing CQ is already known-unanswerable — terminate
          ;; honestly rather than re-routing for data the sources lack.
          (empty? targetable)
          {:status :failed-cq
           :ontology-id ontology-id
           :graph-health (:graph-health gate)
           :cq-verdict (:cq-verdict gate)
           :cq-loop {:iterations iteration
                     :termination-reason :all-remaining-unanswerable
                     :unanswerable-cqs (vec unanswerable)
                     :history history}}

          :else
          ;; :failed-cq with targetable gaps — ROUTE the first, close it focally,
          ;; re-gate. One CQ per iteration (the most-actionable gap), budget-bounded.
          (let [failing (first targetable)
                cq-text (:cq-text failing)
                before-uris (distinct-concept-uris)
                before-failing (failing-cq-texts gate)
                routed (route-fn ctx {:route-sheet-id route-sheet-id
                                      :failing-cq (str cq-text)
                                      :graph-health (:graph-health gate)})
                route (:route routed)]
            (if (= :terminate route)
              ;; the ROUTE judged the source genuinely lacks the data — UNANSWERABLE.
              (let [unanswerable' (conj unanswerable cq-text)
                    entry {:iteration (inc iteration)
                           :failing-cq cq-text
                           :route :terminate
                           :route-reasoning (:reasoning routed)
                           :graph-grew? false
                           :newly-unanswerable [cq-text]}]
                (recur (inc iteration) gate (conj history entry) unanswerable'))
              ;; a closeable route — re-invoke the subbehavior FOCALLY, re-gate.
              (let [close (focal-close!
                           ctx {:route route :ontology-id ontology-id :source source
                                :goal goal :profile profile :vocabulary vocabulary :model model
                                :resilient? resilient? :pipeline-sheet-id pipeline-sheet-id
                                ;; GC-9 — the focal re-extract obeys the SAME reduced caps.
                                :max-containers max-containers :max-windows max-windows
                                :source-uri-sets source-uri-sets
                                :held-candidate-axioms held-candidate-axioms
                                :held-model-spec held-model-spec
                                :held-embed-fields held-embed-fields
                                ;; CQ-1 — the PRE-close graph URI snapshot (taken BEFORE
                                ;; the extract could land) is the futility baseline; the
                                ;; epsilon is the cost-guard. The focal-close's :extract
                                ;; route compares the drafts against THIS set and skips a
                                ;; futile reconcile.
                                :graph-concept-uris before-uris
                                :futility-epsilon futility-epsilon
                                :seams seams})]
                (if (:futile? close)
                  ;; CQ-1 — the focal :extract close was a near-total RE-MINT: the
                  ;; reconcile+embed were SKIPPED (nothing landed). Treat it as the B6
                  ;; NO-PROGRESS honest-negative WITHOUT re-gating (nothing changed):
                  ;; mark the CQ unanswerable so the loop stops chasing data the source
                  ;; lacks, rather than paying another ~18min futile reconcile.
                  (let [unanswerable' (conj unanswerable cq-text)
                        entry {:iteration (inc iteration)
                               :failing-cq cq-text
                               :route route
                               :route-reasoning (:reasoning routed)
                               :close-status (:status close)
                               :futile? true
                               :made-progress? false
                               :graph-grew? false
                               :new-concept-uris (:new-concept-uris close)
                               :newly-unanswerable [cq-text]}]
                    (recur (inc iteration) gate (conj history entry) unanswerable'))
                  (let [after-uris (distinct-concept-uris)
                        ;; SL-B6 — re-gate ALWAYS (not only on a raw-count bump) so a
                        ;; verdict flip is observable even from a close that added no
                        ;; new concept (an :axiom/:reconcile close that links EXISTING
                        ;; entities can move a verdict). The re-gate is a projection
                        ;; read, cheap relative to a focal re-extract.
                        next-gate (gate-fn ctx {:ontology-id ontology-id :judge-fn judge-fn})
                        after-failing (failing-cq-texts next-gate)
                        ;; PROGRESS = GENUINE new data toward the objective:
                        ;;  - a NEW DISTINCT concept URI landed (re-mints collapse — no
                        ;;    new member), OR
                        ;;  - some CQ moved OUT of the failing set (verdict → pass).
                        ;; Relationships are intentionally NOT in this signal.
                        new-concept? (boolean (seq (set/difference after-uris before-uris)))
                        verdict-improved? (boolean (seq (set/difference before-failing after-failing)))
                        made-progress? (and (= :ok (:status close))
                                            (or new-concept? verdict-improved?))
                        ;; UNANSWERABLE detection (honest negative): a focused close
                        ;; aimed at THIS CQ supplied NO new distinct entity AND moved no
                        ;; verdict → the source genuinely lacks what it needs. Mark it
                        ;; unanswerable so the loop stops chasing it (rather than burning
                        ;; the budget on repeat full re-extracts that only re-mint).
                        newly-unanswerable (if made-progress? #{} #{cq-text})
                        unanswerable' (into unanswerable newly-unanswerable)
                        entry {:iteration (inc iteration)
                               :failing-cq cq-text
                               :route route
                               :route-reasoning (:reasoning routed)
                               :close-status (:status close)
                               :made-progress? made-progress?
                               :new-concept? new-concept?
                               :verdict-improved? verdict-improved?
                               :concepts-before (count before-uris)
                               :concepts-after (count after-uris)
                               :newly-unanswerable (vec newly-unanswerable)}]
                    (recur (inc iteration) next-gate (conj history entry) unanswerable')))))))))))

;; =============================================================================
;; run-evolver-pipeline! — the SHARED per-source subbehavior pipeline (survey →
;; derive CQs → model→extract → reconcile → axiom → embed → build → CQ loop).
;; BOTH the greenfield AND the maintain arm run THIS — the only difference is the
;; recorded branch decision + the `:mode` tag, because the subbehaviors already
;; READ CURRENT GRAPH STATE (EB5 reconcile-drafts! reads pre-existing-uris before
;; landing; greenfield's empty graph and maintain's populated graph are the same
;; code path against a different starting projection). EB11 flips the maintain arm
;; from `dt/maintain-deferred-stub` to THIS shared pipeline — RE-ORCHESTRATION,
;; not a fork (discipline 8): no subbehavior or loop machinery is duplicated.
;; =============================================================================

(defn source-report
  "MS-2 — the PER-SOURCE outcome report (pure). Built from a per-source pipeline
   entry (the model-extract return `mx` augmented with the CAPTURED
   `:reconcile-result` / `:axiom-result` / `:embed-result` seam returns — which
   were previously fire-and-forget: the 2026-07-11 all-5-sources forensic showed
   4 sources extract ~230k drafts and land ZERO concepts because their reconcile
   delegates timed out SILENTLY). A seam that never ran (its model-extract failed,
   or the pipeline aborted upstream) reports `:not-run` — never a fabricated
   status. `:landed` is read from the reconcile subbehavior's PUBLIC report shape
   (`:reconcile-report :landed :concepts-emitted` — `reconcile_subbehavior.clj`
   → `rlm_discovery.clj` discovery-provenance); nil when the reconcile failed or
   the report doesn't carry it (nil, not a fabricated 0)."
  [{:keys [source concept-drafts relationship-drafts
           reconcile-result axiom-result embed-result model-spec-revision]}]
  (cond-> {:source (select-keys source [:type :path])
           :extracted {:concepts (count concept-drafts)
                       :relationships (count relationship-drafts)}
   ;; MS-4 — a non-:success reconcile's ERROR travels IN the report (bounded):
   ;; without it, the only copy lives in a giant node-execution event that a
   ;; forensic es/read cannot cheaply decode. Absent error → no :error key
   ;; (the :success shape is unchanged).
           :reconcile (cond-> {:status (or (:status reconcile-result) :not-run)
                               :landed (get-in reconcile-result
                                               [:reconcile-report :landed :concepts-emitted])}
                        (some? (:error reconcile-result))
                        (assoc :error (bounded-error-str (:error reconcile-result))))
           :axiom {:status (or (:status axiom-result) :not-run)}
           :embed {:status (or (:status embed-result) :not-run)}}
    ;; IK-4 — the Model-spec REVISION outcome for this source. Present only when
    ;; there was an accepted spec to record, so the pre-IK-4 report shape is
    ;; unchanged. Surfaced because a revision that silently failed to record
    ;; leaves the landed-keying refusal permanently inert on the NEXT pass — an
    ;; inert gate must never be invisible.
    (some? model-spec-revision) (assoc :model-spec-revision model-spec-revision)))

(defn- reconcile-not-success?
  "MS-2 — did this per-source pipeline entry's reconcile RUN and return
   non-:success? (`:not-run` — the model-extract failed so reconcile never ran —
   is NOT a reconcile failure; that source surfaces via model-extract's own
   abort semantics.)"
  [{:keys [reconcile-result]}]
  (and (some? reconcile-result)
       (not= :success (:status reconcile-result))))

(defn- run-evolver-pipeline!
  "The shared evolver pipeline (EB10 STEP 2-6) both arms run. `mode` is
   `:greenfield` | `:maintain` (recorded on the result as `:mode`); `gf-branch` is
   the DT9 decision recorded under `:branch-points`. For `:maintain`, the EXISTING
   graph is the starting projection — the per-source reconcile (EB5) reads it and
   reconciles-not-duplicates (idempotent), the new source's NEW classes/attrs land
   ALONGSIDE the existing graph, and the CQ loop re-gates the UPDATED graph. The
   pipeline body is IDENTICAL across modes because the subbehaviors are
   against-graph-state by construction (handoff §3 — the single load-bearing seam).

   Injected seams default to the production `:delegate`s; tests stub them."
  [ctx {:keys [ontology-id sources goal model resilient? judge-fn exit-criterion
               consumer-cqs evolver-config mode gf-branch source-uri-sets
               max-containers max-windows
               survey-fn derive-cqs-fn synthesize-vocab-fn graph-context-fn select-fn
               model-extract-fn reconcile-fn
               axiom-fn embed-fn build-fn gate-fn route-fn]}]
  (let [;; seam defaults (production delegate; tests stub)
        survey-fn (or survey-fn delegate-survey!)
        derive-cqs-fn (or derive-cqs-fn delegate-derive-cqs!)
        synthesize-vocab-fn (or synthesize-vocab-fn delegate-synthesize-vocab!)
        ;; MT-2 — the survey-driven container SELECT step (default: the real
        ;; classify→rank→bound seam; tests stub it). Runs per source (below), next
        ;; to graph-context, producing the `:selected-containers` the Extract consumes.
        select-fn (or select-fn delegate-select-containers!)
        ;; GM-1 — the pre-Model graph-context step (default: the real read-only
        ;; snapshot; tests stub it). Computed FRESH per source (below), so a source
        ;; processed AFTER an entity-defining source sees that entity in context.
        graph-context-fn (or graph-context-fn gcs/graph-context-snapshot)
        model-extract-fn (or model-extract-fn delegate-model-extract!)
        reconcile-fn (or reconcile-fn delegate-reconcile!)
        axiom-fn (or axiom-fn delegate-axiom!)
        embed-fn (or embed-fn delegate-embed!)
        build-fn (or build-fn skeleton/build!)
        ;; register the per-source pipeline + route sheets once (idempotent).
        {:keys [pipeline-sheet-id]}
        (register-pipeline-sheets! ctx {:model model :resilient? resilient?})
        route-sheet-id (register-route-node! ctx {:model model})
        ;; the common result envelope keys (the branch decision + the mode tag are
        ;; recorded identically across modes; only their VALUES differ).
        envelope {:ontology-id ontology-id
                  :goal goal
                  :mode mode
                  :branch-points {:greenfield-vs-maintain gf-branch}}]
    ;; --- STEP 2: SURVEY each source (:delegate) ---
    (let [surveys (mapv (fn [src] (assoc (survey-fn ctx {:source src :goal goal :model model})
                                         :source src))
                        sources)
          survey-fail (first (filter #(not= :success (:status %)) surveys))]
      (if survey-fail
        (merge envelope
               {:status :failed-at-survey
                :error (:error survey-fail)
                :failed-source (:source survey-fail)})

        (let [profiles (mapv :profile surveys)
              ;; --- STEP 3: DERIVE the CQs (:delegate) + persist ORSD ---
              derive (derive-cqs-fn ctx {:ontology-id ontology-id :goal goal
                                         :profile profiles :consumer-cqs consumer-cqs
                                         :model model :resilient? resilient?})]
          (if (not= :success (:status derive))
            (merge envelope
                   {:status :failed-at-derive-cqs
                    :survey-profiles profiles
                    :error (:error derive)})

            ;; --- STEP 3.5: SYNTHESIZE the shared DISCOVERED vocabulary (GC-6, the
            ;; keystone) — consume the SAME full `profiles` vector STEP 3 derived
            ;; the CQs from, DISCOVER one canonical entity-type + key vocabulary, and
            ;; thread it into EVERY per-source Model so the same real entity gets the
            ;; same canonical URI (→ GC-1 mints ONE → reconcile merges → connected).
            ;; Honest terminal mirroring :failed-at-derive-cqs (#5; no model-extract
            ;; runs after a synthesis failure — no false green).
            (let [synth (synthesize-vocab-fn ctx {:goal goal :profile profiles
                                                  :model model :resilient? resilient?})]
              (if (not= :success (:status synth))
                (merge envelope
                       {:status :failed-at-synthesize-vocabulary
                        :survey-profiles profiles
                        :error (:error synth)})

            (let [vocab (:vocabulary synth)
                  ;; --- STEP 4: per-source Model→Extract → land/reconcile/axiom
                  ;;             → embed (the per-source loop body) ---
                  per-source
                  (mapv
                   (fn [src profile]
                     (let [;; GM-1 — snapshot the graph built SO FAR (by the sources
                           ;; already reconciled earlier in this sequential mapv) and
                           ;; thread it into THIS source's Model, so it models new data
                           ;; AGAINST the existing entities (attach/reify, not mint per-row).
                           ;; The mapv is sequential, so an entity-defining source
                           ;; processed FIRST is already landed + in this snapshot.
                           graph-context (graph-context-fn ctx ontology-id)
                           ;; MT-2 — compute the survey-driven container SELECTION for
                           ;; THIS source (structural pre-filter → LLM relevance rank →
                           ;; bounded), next to graph-context. A single-container source
                           ;; / a failed rank degrades HONESTLY to nil selection → the
                           ;; Extract orchestrator falls back to take-cap (#5).
                           ;; MT-12 SLICE 3 — thread the STEP-3-derived competency
                           ;; questions into selection so it is CQ-COVERAGE-AWARE: the
                           ;; ranker judges which CQ each container serves, and a
                           ;; bounded promotion guarantees the selected set covers the
                           ;; goal's facets (any residual uncovered CQ is surfaced in
                           ;; the :selection-report, feeding the STEP-6 CQ-gate loop).
                           ;; nil/empty CQs → today's take-cap (back-compat).
                           sel (select-fn ctx {:ontology-id ontology-id
                                               :source src :goal goal :model model
                                               :max-containers max-containers
                                               :competency-questions (:competency-questions derive)
                                               ;; SL-A3 — thread the SAME graph-context
                                               ;; snapshot (already computed above for the
                                               ;; Model — no extra scan) so cross-source
                                               ;; subordinate ride-along can resolve a parent
                                               ;; entity landed by an earlier source.
                                               :graph-context graph-context})
                           mx (model-extract-fn
                               ctx {:source src :goal goal :profile profile
                                    :vocabulary vocab
                                    ;; REF-1 — the ontology the refusal log is
                                    ;; keyed by, so a source refused on this
                                    ;; build is explainable FROM THE STORE
                                    ;; (reason + evidence + re-ask count)
                                    ;; instead of only from this returned map.
                                    :ontology-id ontology-id
                                    ;; GM-1 — the pre-Model graph-context snapshot.
                                    :graph-context graph-context
                                    ;; GC-9 — thread the reduced-cap knobs into EVERY
                                    ;; per-source Model→Extract (nil → extract defaults).
                                    :max-containers max-containers
                                    :max-windows max-windows
                                    ;; MT-2 — thread the selected containers into Extract
                                    ;; (nil → the orchestrator falls back to take-cap).
                                    :selected-containers (:selected-containers sel)
                                    ;; SL-A2 — thread SL-A1's REFERENCE SIGNAL so the Model
                                    ;; gets it (+ the derived treatment proposal) as evidence
                                    ;; and the grain-floor gate binds on the measured role.
                                    :reference-signal (:reference-signal sel)
                                    ;; IK-4 — the LANDED-KEYING refusal's two inputs,
                                    ;; read from REAL STATE and threaded into the gate:
                                    ;; the keying this source's concepts were minted
                                    ;; under (FIELD NAMES, from IK-1's persisted
                                    ;; revision — never the snapshot's URI samples),
                                    ;; and the types the accreting graph actually holds
                                    ;; concepts for. Both nil/empty on a greenfield
                                    ;; first pass, which leaves the gate inert.
                                    :landed-model-spec (landed-model-spec-for
                                                        ctx ontology-id src)
                                    :landed-types (gcs/landed-entity-types
                                                   ctx ontology-id)
                                    :pipeline-sheet-id pipeline-sheet-id
                                    :model model :resilient? resilient?})]
                       ;; MS-2 — the reconcile/axiom/embed returns are CAPTURED per
                       ;; source (they were fire-and-forget: a reconcile that TIMED
                       ;; OUT left the source "counted" with ZERO concepts landed and
                       ;; the run still claimed the CQ loop's status — the 2026-07-11
                       ;; all-5-sources silent-zero root cause). A non-:success
                       ;; reconcile does NOT abort the run (deliberately unlike
                       ;; model-extract: extraction failing means no data; reconcile
                       ;; failing means data exists but didn't land, and the
                       ;; REMAINING sources are independent — keep landing them).
                       ;; The statuses surface via :source-reports + the final
                       ;; :partial-reconcile status (below).
                       (let [ok? (= :success (:status mx))
                             ;; IK-4 — persist the ACCEPTED Model-spec as an IK-1
                             ;; revision BEFORE anything lands under it, so the
                             ;; keying a concept was minted under is readable from
                             ;; the store on the NEXT pass. This is the WRITE half of
                             ;; the landed-keying refusal: without it the persisted
                             ;; revision is nil forever and the refusal, however
                             ;; correct, could never fire on a real build. It records
                             ;; and decides nothing; the outcome is SURFACED below
                             ;; (never a silently inert gate).
                             spec-rev (when ok?
                                        (record-model-spec-revision!
                                         ctx ontology-id src (:model-spec mx)))
                             minting-revision-id (:revision-id spec-rev)
                             minting-source-id (:source-id spec-rev)
                             concept-drafts
                             (mapv (fn [draft]
                                     (cond-> draft
                                       minting-revision-id
                                       (assoc :provenance
                                              (merge (:provenance draft)
                                                     {:kind :source-extracted
                                                      :source-reference minting-source-id})
                                              :minting-revision-id
                                              minting-revision-id)))
                                   (:concept-drafts mx))
                             ;; LAND + RECONCILE (Reconcile lands the drafts via
                             ;; compile-discovery-source! then entity/attr reconcile
                             ;; AGAINST CURRENT GRAPH STATE — the maintain seam: an
                             ;; existing entity reconciles-not-duplicates, a new
                             ;; class/attr lands alongside the existing graph).
                             rc (when ok?
                                  (reconcile-fn ctx {:ontology-id ontology-id
                                                     :concept-drafts concept-drafts
                                                     :relationship-drafts (:relationship-drafts mx)
                                                     :source-uri-sets source-uri-sets :model model}))
                             ;; AXIOM/TBox from the held candidate-axioms (NEW classes/
                             ;; properties + how they relate to existing — TBox evolution).
                             ax (when ok?
                                  (axiom-fn ctx {:ontology-id ontology-id
                                                 :candidate-axioms (:candidate-axioms mx)
                                                 :model-spec (:model-spec mx) :model model}))
                             ;; EMBED+INDEX (guaranteed P2)
                             em (when ok?
                                  (embed-fn ctx {:ontology-id ontology-id
                                                 :embed-fields (:embed-fields mx) :model model}))]
                         ;; MT-2 — carry THIS source's selection-report (drop reasons +
                         ;; the rank-degraded flag) so the build surfaces it honestly
                         ;; (no false-green: a silently-degraded LLM rank is VISIBLE).
                         (cond-> (assoc mx :source src
                                        :selection-report (:selection-report sel)
                                        ;; MS-2 — the captured per-source seam returns.
                                        :reconcile-result rc :axiom-result ax
                                        :embed-result em)
                           ;; IK-4 — the revision-record outcome, surfaced whenever
                           ;; an accepted spec existed to record. Present only on the
                           ;; ok? path, so the pre-IK-4 failure shape is unchanged.
                           (some? spec-rev)
                           (assoc :model-spec-revision spec-rev)))))
                   sources profiles)
                  ;; MS-2 — the per-source outcome reports + the honest run status.
                  source-reports (mapv source-report per-source)
                  partial-reconcile? (boolean (some reconcile-not-success? per-source))
                  mx-fail (first (filter #(not= :success (:status %)) per-source))
                  ;; hold the last source's model-spec / candidate-axioms /
                  ;; embed-fields for the focal-close re-invokes.
                  last-ok (last (filter #(= :success (:status %)) per-source))]
              (if mx-fail
                (merge envelope
                       {:status :failed-at-model-extract
                        :survey-profiles profiles
                        :error (:error mx-fail)
                        :failed-source (:source mx-fail)
                        ;; MS-2 — the per-source outcomes are surfaced EVEN on the
                        ;; model-extract abort (the mapv ran EVERY source; earlier
                        ;; sources may have landed — that must be readable).
                        :source-reports source-reports})

                (let [;; --- STEP 4.5: GC-10 Fix B2 — GLOBAL family↔detail SKOS
                      ;;     hierarchy. Now that EVERY source has landed + reconciled,
                      ;;     bridge same-canonical-type concepts that sit at DIFFERENT
                      ;;     code-system grains (family `…/01` ↔ detail `…/01.0407`) so
                      ;;     the program→field(family)→field(detail)→occupation chain
                      ;;     connects. Deterministic (NO LLM), domain-agnostic,
                      ;;     bounded — lands skos:narrower via the normal Reconcile path.
                      hierarchy-report
                      (land-family-detail-hierarchy!
                       ctx {:ontology-id ontology-id :model model
                            :reconcile-fn reconcile-fn :source-uri-sets source-uri-sets})
                      ;; --- STEP 4.6: GC-11b — the deterministic linking-key
                      ;;     code-node spine (the cross-source JOIN). Now that
                      ;;     EVERY source has landed + reconciled, AGGREGATE the
                      ;;     discovered linking-key NAMES across the per-source
                      ;;     model-specs (GC-11a's :linking-keys carry-forward),
                      ;;     mint ONE code node per distinct (linking-key, value),
                      ;;     and attach every carrier via identified-by — so two
                      ;;     concepts from DIFFERENT sources sharing a code value
                      ;;     join through the one node. Deterministic (NO LLM),
                      ;;     domain-agnostic, bounded — lands via the normal
                      ;;     Reconcile create-concept / create-relationship path.
                      linking-key-report
                      (land-linking-key-spine!
                       ctx {:ontology-id ontology-id :model model
                            :reconcile-fn reconcile-fn :source-uri-sets source-uri-sets
                            :model-specs (keep :model-spec per-source)})
                      ;; --- STEP 4.7: URI-S2b — the deterministic VALUE-BASED
                      ;;     RECOVERY NET (the safety net BELOW S-2a). Now that
                      ;;     EVERY source has landed + reconciled (and the spine
                      ;;     ran), a `:no-entity-type`-degraded concept may still
                      ;;     carry an entity's keying VALUE. Compute the URI-S1
                      ;;     single-field keying index from the SAME aggregated
                      ;;     model-specs, and for each degraded concept whose
                      ;;     recovered value byte-matches an EXISTING canonical
                      ;;     entity URI `<entity-type>/<value>`, record a `:same-as`
                      ;;     equivalence into that entity via the EXISTING
                      ;;     record-equivalence path. No fabrication — a degraded
                      ;;     concept matching no entity is SURFACED. Additive /
                      ;;     global — default no-op on an empty index.
                      value-recovery-report
                      (land-value-based-recovery!
                       ctx {:ontology-id ontology-id
                            :model-specs (keep :model-spec per-source)})
                      ;; --- STEP 5: build! (deterministic skeleton — dedup +
                      ;;             S15 exit-criterion over the landed graph) ---
                      build-result (build-fn ctx (cond-> {:ontology-id ontology-id
                                                          :sources [{:type :inline-concepts
                                                                     :concepts []}]}
                                                   judge-fn (assoc :judge-fn judge-fn)
                                                   exit-criterion (assoc :exit-criterion exit-criterion)))
                      ;; --- STEP 6: the CQ-OBJECTIVE LOOP ---
                      loop-result (cq-objective-loop!
                                   ctx {:ontology-id ontology-id :source (first sources)
                                        :goal goal :profile (first profiles)
                                        ;; GC-6 — thread the discovered vocabulary into
                                        ;; the focal-close re-invokes (re-model/re-extract
                                        ;; must obey the SAME shared vocabulary).
                                        :vocabulary vocab
                                        ;; GC-9 — the focal-close re-extracts must obey
                                        ;; the SAME reduced caps as the initial extract.
                                        :max-containers max-containers
                                        :max-windows max-windows
                                        :judge-fn judge-fn :exit-criterion exit-criterion
                                        :model model :resilient? resilient?
                                        :evolver-config evolver-config
                                        :pipeline-sheet-id pipeline-sheet-id
                                        :route-sheet-id route-sheet-id
                                        :source-uri-sets source-uri-sets
                                        :held-candidate-axioms (:candidate-axioms last-ok)
                                        :held-model-spec (:model-spec last-ok)
                                        :held-embed-fields (:embed-fields last-ok)
                                        :gate-fn gate-fn :route-fn route-fn
                                        :model-extract-fn model-extract-fn
                                        :reconcile-fn reconcile-fn
                                        :axiom-fn axiom-fn :embed-fn embed-fn})]
                  (merge
                   envelope
                   (select-keys loop-result [:status :graph-health :cq-verdict :cq-loop])
                   ;; MS-2 — HONEST final status: the run "completing" while ≥1
                   ;; source's reconcile was non-:success means that source's
                   ;; drafts NEVER LANDED. Surface :partial-reconcile instead of
                   ;; claiming the CQ loop's status alone; the loop's own status
                   ;; stays observable as :cq-loop-status.
                   (when partial-reconcile?
                     {:status :partial-reconcile
                      :cq-loop-status (:status loop-result)})
                   {:survey-profiles profiles
                    :competency-questions (:competency-questions derive)
                    ;; MS-2 — the per-source outcome reports (extracted counts +
                    ;; reconcile/axiom/embed statuses + landed counts): a
                    ;; zero-landed source is readable at a glance.
                    :source-reports source-reports
                    ;; GC-10 Fix B2 — surface the family↔detail hierarchy bridging
                    ;; report (edge-count + honest truncation) so it is observable.
                    :hierarchy-report hierarchy-report
                    ;; URI-S2b — surface the value-based recovery net's report
                    ;; (recovered-count + surfaced degraded concepts) so the
                    ;; reconcile-time recovery is OBSERVABLE, not a silent step.
                    :value-recovery-report value-recovery-report
                    ;; MT-2 — surface the per-source survey-driven SELECTION reports
                    ;; (containers-total vs selected + drop reasons + rank-degraded)
                    ;; so the dropped noise + any LLM-rank degrade is OBSERVABLE, not a
                    ;; false-green. Keyed by source for legibility; nil for a source
                    ;; that took the take-cap fallback (single-container / no select).
                    :selection-reports (mapv (fn [r] {:source (:source r)
                                                      :selection-report (:selection-report r)})
                                             per-source)
                    :build-result build-result}))))))))))))

;; =============================================================================
;; run-central-evolver! — the keystone entry point (greenfield-vs-maintain →
;; survey → derive CQs → bounded loop → CQ verdict). RE-HOUSES the DT1 spine.
;; =============================================================================

(defn run-central-evolver!
  "EB10 — the CENTRAL evolver. Pursues CQ-satisfaction as its OBJECTIVE over a set
   of sources by COMPOSING the EB2-EB9 subbehaviors via `:delegate` and re-housing
   DT8/DT9's loop + DT9's greenfield-vs-maintain decision. The keystone:

     1. greenfield-vs-maintain `:condition` (DT9 reuse): a graph already exists for
        the ontology-id? BOTH arms run the SAME evolver pipeline below
        (`run-evolver-pipeline!`) — the difference is the recorded branch decision +
        the `:mode` tag. MAINTAIN (EB11) runs the pipeline AGAINST THE EXISTING
        graph: the EB5 reconcile reads current graph state so an existing entity
        reconciles-not-duplicates (idempotent), a NEW source's NEW classes/attrs
        land alongside the existing graph (TBox evolution via EB6), and the CQ loop
        re-gates the UPDATED graph. GREENFIELD runs it against an empty graph. It is
        the SAME code path (handoff §3 — the subbehaviors are against-graph-state by
        construction); EB11 flipped the maintain arm from the deferred stub.
     2. SURVEY each source (`:delegate` ontology-survey/…@v1) → per-source profile.
     3. DERIVE the CQs (`:delegate` Validate+CQ derive) + persist the ORSD spec.
     4. For each source: `:delegate` Model→Extract (the fixed pipeline sheet), then
        `:code` LAND + `:delegate` Reconcile + `:delegate` Axiom/TBox, then
        `:delegate` Embed+Index (guaranteed P2).
     5. `:code` build! (the deterministic skeleton — dedup + the S15 exit-criterion).
     6. the CQ-OBJECTIVE LOOP (`cq-objective-loop!`): run the gate IN-PROCESS w/ the
        judge, route failing CQs to the closing subbehavior, re-invoke focally,
        re-gate — until pass / all-unanswerable / budget. ALWAYS terminates with a
        surfaced reason.

   Required `params`:
     :ontology-id — the granted scope (REQUIRED).
     :sources     — vector of source descriptors `{:type :csv|:sql|:excel :path …}`.
     :goal        — the runtime goal that orients every subbehavior (a string).

   Optional:
     :model :budget :resilient? :judge-fn :exit-criterion :consumer-cqs
     :evolver-config :debug? :mode (force :greenfield/:maintain)
     + the injected loop/seam fns (tests stub them; production delegates for real).

   Returns:
     {:status :complete | :partial-reconcile | :failed-cq | :failed-at-survey
              | :failed-at-derive-cqs | :failed-at-model-extract
      :mode :greenfield | :maintain           ; which arm ran (EB11)
      :ontology-id :goal :graph-health :cq-verdict
      :branch-points {:greenfield-vs-maintain <DT9 decision>}
      :survey-profiles [<per-source profile> …]
      :competency-questions [<CQ> …]
      :source-reports [{:source {:type :path}          ; MS-2 — per-source outcomes
                        :extracted {:concepts N :relationships N}
                        :reconcile {:status <kw> :landed <N-or-nil>}
                        :axiom {:status <kw>} :embed {:status <kw>}} …]
      :build-result <verbatim build! result>
      :cq-loop {:iterations :termination-reason :unanswerable-cqs :history}}
   A subbehavior failure surfaces honestly as :failed-at-<step> (#5; no false green).
   MS-2 — a run that reached the end with ≥1 source's reconcile non-:success is
   :status :partial-reconcile (that source's drafts NEVER landed — never claim the
   CQ loop's status alone); the loop's own status stays on :cq-loop-status, and the
   run CONTINUES past a failed reconcile data-maximizing (later sources are
   independent — unlike model-extract's abort semantics, which are unchanged).

   EB11: BOTH the greenfield AND the maintain arm now run the SHARED
   `run-evolver-pipeline!` (the maintain arm was flipped from `maintain-deferred-
   stub`). The maintain arm runs the pipeline AGAINST THE EXISTING graph (the EB5
   reconcile is against-graph-state, so this is RE-ORCHESTRATION, not a fork — the
   existing graph is the input; the new source's discoveries reconcile-not-
   duplicate and grow the TBox). `:mode` distinguishes which arm ran."
  [ctx {:keys [ontology-id sources goal model budget resilient? judge-fn exit-criterion
               consumer-cqs evolver-config debug? mode source-uri-sets
               max-containers max-windows
               survey-fn derive-cqs-fn synthesize-vocab-fn graph-context-fn select-fn
               model-extract-fn reconcile-fn
               axiom-fn embed-fn build-fn gate-fn route-fn]
        :or {model "google/gemini-3-flash-preview"}}]
  (when-not ontology-id
    (throw (ex-info "run-central-evolver! requires :ontology-id (the granted scope)"
                    {:ontology-id ontology-id})))
  (when-not (and (sequential? sources) (seq sources))
    (throw (ex-info "run-central-evolver! requires a non-empty :sources vector" {:sources sources})))
  (when-not (and (string? goal) (seq goal))
    (throw (ex-info "run-central-evolver! requires :goal (a non-blank string)" {:goal goal})))
  (let [ctx (assoc ctx :granted-ontology-id ontology-id :ontology-id ontology-id)
        ;; --- STEP 1: DT9 greenfield-vs-maintain (re-house the decision) ---
        gf-branch (dt/greenfield-vs-maintain-branch-stub ctx (cond-> {:ontology-id ontology-id}
                                                               mode (assoc :mode mode)))
        ;; EB11: BOTH arms run the SAME pipeline. The maintain arm runs it AGAINST
        ;; THE EXISTING graph (the subbehaviors are against-graph-state by
        ;; construction — handoff §3); the only difference is the `:mode` tag and
        ;; the recorded branch decision. This is the FLIP of the deferred stub:
        ;; re-orchestration (reuse the pipeline + the loop + the subbehaviors),
        ;; NOT a rewrite (discipline 8).
        run-mode (:selected gf-branch)]
    (run-evolver-pipeline!
     ctx {:ontology-id ontology-id :sources sources :goal goal :model model
          :resilient? resilient? :judge-fn judge-fn :exit-criterion exit-criterion
          :consumer-cqs consumer-cqs :evolver-config evolver-config
          ;; GC-9 — the reduced-cap knobs (default nil → the extract uses its own
          ;; defaults — behavior-preserving). Thread them to every per-source extract.
          :max-containers max-containers :max-windows max-windows
          :mode run-mode :gf-branch gf-branch :source-uri-sets source-uri-sets
          :survey-fn survey-fn :derive-cqs-fn derive-cqs-fn
          :synthesize-vocab-fn synthesize-vocab-fn
          ;; GM-1 — the pre-Model graph-context step (default: the real snapshot).
          :graph-context-fn graph-context-fn
          ;; MT-2 — the survey-driven container SELECT step (default: the real seam).
          :select-fn select-fn
          :model-extract-fn model-extract-fn :reconcile-fn reconcile-fn
          :axiom-fn axiom-fn :embed-fn embed-fn
          :build-fn build-fn :gate-fn gate-fn :route-fn route-fn})))
