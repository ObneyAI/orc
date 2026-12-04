(ns ai.obney.orc.ontology.core.read-models
  "Ontology read models - projections built from events.

   Following the crm-service pattern:
   - Event type sets for efficient querying
   - Multimethod projections for each entity type
   - Helper functions for common queries (via rmp/project)

   Three main projections:
   1. concepts - Ontology concept graph with relationships
   2. tree-profiles - Per-tree strengths, weaknesses, problem mappings
   3. node-experiences - Aggregated patterns by node type"
  (:require [ai.obney.grain.read-model-processor-v2.interface :as rmp :refer [defreadmodel]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.ontology.core.evolution-review :as evolution-review]
            [ai.obney.orc.ontology.core.dedup-cascade :as dedup]
            [ai.obney.orc.ontology.core.source-identity :as source-identity]
            ;; IK-1 — the Declared grain is READ from the persisted Model-spec
            ;; through the EXISTING canonical-type readers (`canonical-types`
            ;; exposes :type + :kind + :uri-keying-fields; `observation-type?`
            ;; carries the C1 keyword/string tolerance). No second reader, no
            ;; parallel grain structure.
            [ai.obney.orc.ontology.core.vocabulary-binding :as vb]
            [clojure.set :as set]
            [clojure.string :as str])
  (:import (java.util Base64)))

;; =============================================================================
;; Event Type Sets
;; =============================================================================

(def ontology-events
  "Events that affect the ontology lifecycle"
  #{:ontology/ontology-created})

(def concept-events
  "Events that affect the concept graph read model"
  #{;; Domain events (from commands)
    :ontology/concept-created
    :ontology/concept-updated
    :ontology/relationship-created
    ;; Evolutionary events (from builder)
    :evolutionary/concepts-extracted
    :evolutionary/relationships-extracted})

(def tree-profile-events
  "Events that affect tree profile read model"
  #{:ontology/tree-strength-recorded
    :ontology/tree-weakness-recorded
    :ontology/tree-problem-mapping-created
    :ontology/tree-problem-mapping-updated
    :ontology/domain-knowledge-added})

(def description-events
  "C-2: events that affect the Living Description read model.

   One event type per granularity (node-type, node-instance, tree-fingerprint).
   Append-only — each event is a new version of the target's description;
   the projection maintains both 'current' (latest body) and 'history'
   (chronological vector of all versions)."
  #{:ontology/node-type-description-updated
    :ontology/node-instance-description-updated
    :ontology/tree-description-updated})

(def node-learning-events
  "Events that affect node-level learning read model"
  #{:ontology/node-pattern-learned})

(def discovery-events
  "Events for ontology discovery/extension"
  #{:ontology/failure-subtype-discovered})

(def all-ontology-events
  "All events for full ontology reconstruction"
  (set/union ontology-events
             concept-events
             tree-profile-events
             node-learning-events
             discovery-events))

;; =============================================================================
;; Ontology Lifecycle Projection
;; =============================================================================

(defmulti ontologies* (fn [_state event] (:event/type event)))

(defmethod ontologies* :ontology/ontology-created
  [state event]
  (assoc state (:ontology-id event)
         (cond-> {:ontology-id (:ontology-id event)
                  :name (:name event)
                  :scope (:scope event)
                  :created-at (str (:created-at event))}
           (contains? event :description) (assoc :description (:description event))
           (contains? event :base-uri) (assoc :base-uri (:base-uri event)))))

(defmethod ontologies* :default [state _] state)

(defn ontologies [initial-state events]
  (reduce ontologies* initial-state events))

(defreadmodel :ontology ontologies
  {:events ontology-events, :version 1}
  [state event] (ontologies* state event))

;; =============================================================================
;; Concepts Projection
;; =============================================================================
;; Builds the concept graph with broader/narrower/related relationships

(defmulti concepts*
  "Apply event to concepts read model.
   State: {uri -> concept-map}"
  (fn [_state event] (:event/type event)))

(defmethod concepts* :ontology/concept-created
  [state event]
  ;; SWEEP-4 (DET-120 isolation contract): a SECOND ontology creating the
  ;; SAME URI must not clobber the first — migrate the existing entry to a
  ;; composite [ontology-id uri] key so both remain independently queryable.
  ;; Single-ontology stores (all our builds) never hit the migration branch.
  ;; MERGE: main refactored this same migration behind a `uri` binding — adopted,
  ;; it is identical in effect and reads better.
  (let [uri (:uri event)
        existing (get state uri)
        state (if (and existing (not= (:ontology-id existing) (:ontology-id event)))
                (-> state
                    (dissoc uri)
                    (assoc [(:ontology-id existing) uri] existing))
                state)]
    (assoc state uri
         (cond-> {:uri uri
                  :id (:concept-id event)
                  :concept-id (:concept-id event)
                  :ontology-id (:ontology-id event)
                  :label (:label event)
                  :description (:description event)
                  :scope (:scope event)
                  :broader (set (or (:broader event) []))
                  :narrower #{}
                  :related #{}
                  :indicators (or (:indicators event) [])
                  ;; ADOPT-MAIN: both fields are new upstream. `(count state)`
                  ;; reads the MIGRATED state, matching main's own ordering
                  ;; semantics — do not hoist it above the migration let.
                  :provenance (or (:provenance event) {:kind :system-static})
                  :created-at (str (:created-at event))
                  ::projection-order (count state)}
           ;; PRESERVE-OURS — S04 representation bundle. Only attach when
           ;; present so legacy concepts have no phantom nil entries (the suite
           ;; explicitly checks `(nil? (:model-guidance c))` on legacy fixtures),
           ;; which is why these stay `cond->` rather than joining the base map.
           (seq (:labels event))      (assoc :labels (vec (:labels event)))
           (seq (:comments event))    (assoc :comments (vec (:comments event)))
           (:comment event)           (assoc :comment (:comment event))
           (seq (:see-also event))    (assoc :see-also (vec (:see-also event)))
           (:is-defined-by event)     (assoc :is-defined-by (:is-defined-by event))
           (:model-guidance event)    (assoc :model-guidance (:model-guidance event))
           (seq (:attributes event))  (assoc :attributes (:attributes event))
           (:minting-revision-id event)
           (assoc :minting-revision-id (:minting-revision-id event))
           ;; PRESERVE-OURS — K2: the DECLARED kind + canonical type self-describe
           ;; the concept so the cross-kind KEEP-guard + T5 type-blocking read them
           ;; off the landed light concept. Additive/optional — a legacy
           ;; concept-created event has neither, so the concept omits them.
           (:kind event)              (assoc :kind (:kind event))
           (:type event)              (assoc :type (:type event))))))

(defmethod concepts* :ontology/concept-updated
  [state event]
  (if-let [[concept-key _] (some #(when (= (:concept-id event) (:id (val %))) %)
                                  state)]
    (update state concept-key merge
            (cond-> (:changes event)
              (contains? (:changes event) :broader)
              (update :broader set)
              true
              (assoc :updated-at (str (:updated-at event)))))
    state))

(defn- concept-keys-for-uri
  "SWEEP-4 (main) — all state keys whose concept matches `uri` (and, when
   given, `ontology-id`). Supports the collision-migrated composite
   `[ontology-id uri]` keys main's :evolutionary/* handlers write. Used ONLY
   by those handlers — the evolutionary-pipeline methods keep their O(1)
   direct-keyed updates."
  [state uri ontology-id]
  (->> state
       (keep (fn [[k concept]]
               (when (and (= uri (:uri concept))
                          (or (nil? ontology-id) (= ontology-id (:ontology-id concept))))
                 k)))))

(defn- update-concepts-by-uri
  "SWEEP-4 (main) — apply an edge-bucket update to every state entry matching
   (uri, ontology-id). See concept-keys-for-uri."
  [state uri ontology-id field target-uri]
  (reduce #(update-in %1 [%2 field] (fnil conj #{}) target-uri)
          state
          (concept-keys-for-uri state uri ontology-id)))

(defn- concept-key-for
  "SWEEP-4 (DET-120) — resolve the STATE KEY(s) an edge-bucket update for
   `uri` should land on, honoring per-endpoint ontology scoping under the
   collision-migrated composite keys. FAST PATH (all single-ontology builds):
   the bare `uri` entry exists and its ontology matches the scope (or no
   scope was given) → O(1), returns [uri]. Only when a collision migrated
   entries to composite keys does this fall back to the scan. When the scope
   matches NOTHING, returns [] — an edge scoped to ontology A must never
   mutate ontology B's same-URI concept. Unscoped with no entry → [uri]
   (legacy stub-creating behavior preserved)."
  [state uri scope-oid]
  (let [direct (get state uri)]
    (cond
      (and direct (or (nil? scope-oid) (= scope-oid (:ontology-id direct))))
      [uri]

      (some? scope-oid)
      (vec (concept-keys-for-uri state uri scope-oid))

      (nil? direct)
      [uri]

      :else
      [uri])))

(defn- update-buckets
  "Apply `f` (a state->state update for ONE resolved key) across every key
   `concept-key-for` resolves for (uri, scope)."
  [state uri scope-oid f]
  (reduce f state (concept-key-for state uri scope-oid)))

(defn- edge-metadata
  "S06 — Extract the metadata sub-map from a relationship-created event.
   Returns nil when no metadata fields are present so callers can skip
   the typed-edges-meta annotation entirely for bare edges."
  [event]
  (let [m (cond-> {}
            (:confidence-class event) (assoc :confidence-class (:confidence-class event))
            (seq (:evidence event))   (assoc :evidence (:evidence event))
            (:valid-from event)       (assoc :valid-from (:valid-from event))
            (:valid-to event)         (assoc :valid-to (:valid-to event))
            (:superseded-by event)    (assoc :superseded-by (:superseded-by event))
            (seq (:properties event)) (assoc :properties (:properties event)))]
    (when (seq m)
      (assoc m :relationship-id (:relationship-id event)))))

(defn- with-edge-meta
  "S06 — Attach edge metadata (if any) onto the source concept's
   :typed-edges-meta map. Shape:
   {:typed-edges-meta {<predicate> {<target-uri> #{<meta-map> ...}}}}
   Multiple metadata records can land on the same (predicate, target) pair
   (multi-write edges, supersession chains). Returns state unchanged when
   the event has no metadata to attach."
  [state source-uri predicate target-uri event]
  (if-let [m (edge-metadata event)]
    (update-in state [source-uri :typed-edges-meta predicate target-uri]
               (fnil conj #{}) m)
    state))

(defmethod concepts* :ontology/relationship-created
  [state event]
  (let [{:keys [source-uri target-uri predicate
                source-ontology-id target-ontology-id ontology-id]} event
        ;; SWEEP-4 (DET-120) — per-endpoint ontology scope: main's explicit
        ;; source/target ids win; our S06 single :ontology-id scopes both
        ;; endpoints of a same-ontology edge; absent → legacy unscoped.
        s-scope (or source-ontology-id ontology-id)
        t-scope (or target-ontology-id ontology-id)
        skey (fn [st field val]
               (update-buckets st source-uri s-scope
                               #(update-in %1 [%2 field] (fnil conj #{}) val)))
        tkey (fn [st field val]
               (update-buckets st target-uri t-scope
                               #(update-in %1 [%2 field] (fnil conj #{}) val)))
        ;; S06 — attach edge metadata regardless of predicate type, on the
        ;; RESOLVED source key(s) so isolation holds for metadata too.
        state' (if-let [m (edge-metadata event)]
                 (update-buckets state source-uri s-scope
                                 #(update-in %1 [%2 :typed-edges-meta predicate target-uri]
                                             (fnil conj #{}) m))
                 state)]
    (case predicate
      "skos:broader"
      (-> state'
          (skey :broader target-uri)
          (tkey :narrower source-uri))

      "skos:narrower"
      (-> state'
          (skey :narrower target-uri)
          (tkey :broader source-uri))

      "skos:related"
      (-> state'
          (skey :related target-uri)
          (tkey :related source-uri))

      ;; R05a — behavior:composes-into is the bridge from behavioral
      ;; subtrees (Layer 2) to structural shells (Layer 1). The behavior
      ;; carries an outgoing :composes-into set of shell URIs; the shell
      ;; carries an incoming :composed-by set of behavior URIs. R05b's
      ;; classify-behaviors traverses these edges when narrowing
      ;; candidates by structural-context.
      "behavior:composes-into"
      (-> state'
          (skey :composes-into target-uri)
          (tkey :composed-by source-uri))

      ;; Other predicates (owl:causes, follows, immediately-follows,
      ;; etc.) — preserve TWO views:
      ;; 1. ALSO landed in :related on the source so the default BFS
      ;;    closure (which iterates :broader/:narrower/:related buckets)
      ;;    continues to traverse them — preserves S05's
      ;;    immediately-follows reach.
      ;; 2. ALSO landed in :typed-edges keyed by the original predicate
      ;;    string so S07's axiom-aware BFS — which filters by predicate
      ;;    name — can identify transitive-marked predicates exactly.
      ;;    Without this typed view, the predicate name is erased into
      ;;    the :related bucket and the axiom filter has no key to match.
      (-> state'
          (skey :related target-uri)
          ((fn [st] (update-buckets st source-uri s-scope
                                    #(update-in %1 [%2 :typed-edges predicate]
                                                (fnil conj #{}) target-uri))))))))

;; -----------------------------------------------------------------------------
;; Evolutionary Event Handlers
;; -----------------------------------------------------------------------------
;; These handlers process events from the evolutionary ontology builder,
;; allowing concepts extracted from JSON/CSV/SQL/text sources to be queryable
;; through the same read model as domain-created concepts.

(defmethod concepts* :evolutionary/concepts-extracted
  [state event]
  ;; event has :concepts vector, each with :uri :label :definition :entity-type etc
  (let [ontology-id (:ontology-id event)]
    (reduce (fn [acc concept]
              (let [uri (:uri concept)]
                (let [existing-key (first (concept-keys-for-uri acc uri ontology-id))
                      existing (get acc existing-key)
                      uri-existing (get acc uri)
                      acc (if (and uri-existing
                                   (not= (:ontology-id uri-existing) ontology-id))
                            (-> acc
                                (dissoc uri)
                                (assoc [(:ontology-id uri-existing) uri] uri-existing))
                            acc)]
                  (if existing
                    acc
                    (assoc acc uri
                           {:uri uri
                            ;; Extraction has no separate create command. Use
                            ;; ontology-scoped URI identity so replay is stable.
                            :id (java.util.UUID/nameUUIDFromBytes
                                 (.getBytes (str ontology-id "|" uri) "UTF-8"))
                            :ontology-id ontology-id
                            :label (:label concept)
                            :description (or (:definition concept) "")
                            :scope (keyword (or (:entity-type concept) "entity"))
                            :broader #{}
                            :narrower #{}
                            :related #{}
                            :indicators []
                            :provenance {:kind :source-extracted
                                         :source-reference (some-> (:source-id concept) str)}
                            :alt-labels (or (:alt-labels concept) [])
                            :confidence (:confidence concept 1.0)
                            :source-id (:source-id concept)
                            :created-at (:extracted-at event)
                            ::projection-order (count acc)})))))
            state
            (:concepts event))))

(defmethod concepts* :evolutionary/relationships-extracted
  [state event]
  ;; event has :relationships vector, each with :subject :predicate :object
  (let [ontology-id (:ontology-id event)]
    (reduce (fn [acc {:keys [subject predicate object]}]
            (case predicate
              "skos:broader"
              (-> acc
                  (update-concepts-by-uri subject ontology-id :broader object)
                  (update-concepts-by-uri object ontology-id :narrower subject))

              "skos:narrower"
              (-> acc
                  (update-concepts-by-uri subject ontology-id :narrower object)
                  (update-concepts-by-uri object ontology-id :broader subject))

              "skos:related"
              (-> acc
                  (update-concepts-by-uri subject ontology-id :related object)
                  (update-concepts-by-uri object ontology-id :related subject))

              ;; Other predicates - store as related by default
              (update-concepts-by-uri acc subject ontology-id :related object)))
          state
          (:relationships event))))

(defmethod concepts* :default [state _] state)

(defn concepts
  "Build concepts graph from events."
  [initial-state events]
  (reduce concepts* initial-state events))

(defreadmodel :ontology concepts
  {:events concept-events, :version 2}  ;; v2: Added evolutionary event support
  [state event] (concepts* state event))

;; =============================================================================
;; S02 — Section-keyed parallel concepts projection
;; =============================================================================
;;
;; The URI-keyed :ontology/concepts projection above silently overwrites
;; when two sections mint the same URI. That collapse makes per-section
;; lookup of a colliding URI impossible after-the-fact (no amount of
;; downstream filtering can recover the OTHER section's concept once
;; the URI key has been overwritten).
;;
;; This parallel projection is keyed by [ontology-id uri] — same events,
;; different key shape. Scoped accessors consult it for collision-correct
;; lookups; the URI-keyed projection above is preserved for back-compat
;; with single-tenant callers and as the canonical "URI-keyed view" the
;; merge-projection callers (graph builder, etc.) consume.
;;
;; No new event types are introduced; this is purely a read-side
;; re-projection of the same events.

(defn- assoc-by-section
  "Add a concept under its [ontology-id uri] key in the section-keyed
   state map. The state shape is {ontology-id {uri concept-map}}."
  [state ontology-id uri concept]
  (assoc-in state [ontology-id uri] concept))

(defn- update-by-section
  "Apply f to the concept at [ontology-id uri] in the section-keyed
   state map (no-op when no such concept yet exists)."
  [state ontology-id uri f]
  (if (get-in state [ontology-id uri])
    (update-in state [ontology-id uri] f)
    state))

(defmulti concepts-by-section*
  "Apply event to the section-keyed concepts read model.
   State: {ontology-id {uri -> concept-map}}.

   For per-section concept lookup that survives URI collisions across
   sections. Reduces over the same events as :ontology/concepts."
  (fn [_state event] (:event/type event)))

(defmethod concepts-by-section* :ontology/concept-created
  [state event]
  (assoc-by-section state (:ontology-id event) (:uri event)
                    (cond-> {:uri (:uri event)
                             :id (:concept-id event)
                             :concept-id (:concept-id event)
                             :ontology-id (:ontology-id event)
                             :label (:label event)
                             :description (:description event)
                             :scope (:scope event)
                             :broader (set (or (:broader event) []))
                             :narrower #{}
                             :related #{}
                             :indicators (or (:indicators event) [])
                             :created-at (str (:created-at event))}
                      ;; S04 — ADDITIVE to S02's section-keyed projection.
                      ;; Same shape as the URI-keyed projection above so
                      ;; downstream consumers see the same enriched fields
                      ;; regardless of which projection they consulted.
                      (seq (:labels event))      (assoc :labels (vec (:labels event)))
                      (seq (:comments event))    (assoc :comments (vec (:comments event)))
                      (:comment event)           (assoc :comment (:comment event))
                      (seq (:see-also event))    (assoc :see-also (vec (:see-also event)))
                      (:is-defined-by event)     (assoc :is-defined-by (:is-defined-by event))
                      (:model-guidance event)    (assoc :model-guidance (:model-guidance event))
                      (seq (:attributes event))  (assoc :attributes (:attributes event))
                      (:minting-revision-id event)
                      (assoc :minting-revision-id (:minting-revision-id event))
                      (:provenance event)        (assoc :provenance (:provenance event))
                      (:kind event)              (assoc :kind (:kind event))
                      (:type event)              (assoc :type (:type event)))))

(defmethod concepts-by-section* :ontology/concept-updated
  [state event]
  ;; concept-updated doesn't carry ontology-id directly; find by concept-id
  ;; via a scan. Scanning is fine here — this projection is only consulted
  ;; for scoped accessors, not in hot retrieval paths.
  (let [cid (some-> event :concept-id str)]
    (if cid
      (reduce-kv (fn [acc ont-id by-uri]
                   (reduce-kv (fn [a uri concept]
                                (if (= cid (some-> concept :id str))
                                  (assoc-in a [ont-id uri] (merge concept (:changes event)))
                                  a))
                              acc by-uri))
                 state state)
      state)))

(defn- update-by-section-with-edge-meta
  "S06 — Attach edge metadata onto the section-keyed concept's
   :typed-edges-meta map. Same shape as the URI-keyed projection's
   helper; only the storage layout differs (state is keyed by
   [ontology-id uri] here)."
  [state ontology-id source-uri predicate target-uri event]
  (if-let [m (edge-metadata event)]
    (update-by-section state ontology-id source-uri
                       (fn [c]
                         (update-in c [:typed-edges-meta predicate target-uri]
                                    (fnil conj #{}) m)))
    state))

(defn- apply-section-edge
  "S06 — Helper that applies a single relationship-created event to ONE
   specific section. Extracted out of the legacy multi-section reduce so
   the direct (ontology-id present) path and the legacy
   (find-endpoints-fallback) path can both call it without code
   duplication."
  [state ont-id event]
  (let [{:keys [source-uri target-uri predicate]} event
        state' (update-by-section-with-edge-meta state ont-id source-uri
                                                 predicate target-uri event)]
    (case predicate
      "skos:broader"
      (-> state'
          (update-by-section ont-id source-uri
                             (fn [c] (update c :broader (fnil conj #{}) target-uri)))
          (update-by-section ont-id target-uri
                             (fn [c] (update c :narrower (fnil conj #{}) source-uri))))

      "skos:narrower"
      (-> state'
          (update-by-section ont-id source-uri
                             (fn [c] (update c :narrower (fnil conj #{}) target-uri)))
          (update-by-section ont-id target-uri
                             (fn [c] (update c :broader (fnil conj #{}) source-uri))))

      "skos:related"
      (-> state'
          (update-by-section ont-id source-uri
                             (fn [c] (update c :related (fnil conj #{}) target-uri)))
          (update-by-section ont-id target-uri
                             (fn [c] (update c :related (fnil conj #{}) source-uri))))

      "behavior:composes-into"
      (-> state'
          (update-by-section ont-id source-uri
                             (fn [c] (update c :composes-into (fnil conj #{}) target-uri)))
          (update-by-section ont-id target-uri
                             (fn [c] (update c :composed-by (fnil conj #{}) source-uri))))

      ;; Other predicates (incl. S05 sequence-convention predicates
      ;; "immediately-follows" / "follows", plus any custom predicate,
      ;; including S07 axiom-driven predicates) → land in BOTH :related
      ;; AND :typed-edges. Symmetric with the URI-keyed projection's
      ;; default branch.
      (-> state'
          (update-by-section ont-id source-uri
                             (fn [c] (update c :related (fnil conj #{}) target-uri)))
          (update-by-section ont-id source-uri
                             (fn [c] (update-in c [:typed-edges predicate]
                                                (fnil conj #{}) target-uri)))))))

(defmethod concepts-by-section* :ontology/relationship-created
  [state event]
  ;; S06 — when the event carries `:ontology-id` (the recommended new
  ;; write shape), route the edge to THAT section in O(1) — no scan.
  ;; Legacy events written before S06 (no `:ontology-id`) take the
  ;; fallback path: scan to find sections containing both endpoints and
  ;; apply the edge to each. The fallback preserves back-compat for
  ;; replays of older event streams.
  (if-let [ont-id (or (:ontology-id event)
                      ;; SWEEP-4 (DET-120) — main's per-endpoint scoping: a
                      ;; same-scope edge routes to that section; a genuinely
                      ;; cross-ontology edge (source≠target scope) applies the
                      ;; SOURCE-side view here (the by-section map is
                      ;; source-anchored), never a both-endpoints scan that
                      ;; would mutate an unrelated same-URI section.
                      (:source-ontology-id event))]
    ;; Direct path — O(1) section routing.
    (apply-section-edge state ont-id event)
    ;; Legacy fallback — find sections that contain both endpoints.
    (let [{:keys [source-uri target-uri]} event
          endpoint-sections (fn [uri]
                              (->> state
                                   (filter (fn [[_ by-uri]] (contains? by-uri uri)))
                                   (map first)
                                   set))
          src-sections (endpoint-sections source-uri)
          tgt-sections (endpoint-sections target-uri)
          shared (set/intersection src-sections tgt-sections)]
      (reduce (fn [acc ont-id] (apply-section-edge acc ont-id event))
              state shared))))

(defmethod concepts-by-section* :evolutionary/concepts-extracted
  [state event]
  (let [ontology-id (:ontology-id event)]
    (reduce (fn [acc concept]
              (let [uri (:uri concept)]
                ;; Preserve a manually/domain-created concept at the same scoped
                ;; URI. Evolutionary extraction contributes only genuinely new
                ;; identities; it must not replace stable identity/provenance.
                (if (get-in acc [ontology-id uri])
                  acc
                  (assoc-by-section
                   acc ontology-id uri
                   {:uri uri
                    :id (java.util.UUID/nameUUIDFromBytes
                         (.getBytes (str ontology-id "|" uri) "UTF-8"))
                    :ontology-id ontology-id
                    :label (:label concept)
                    :description (or (:definition concept) "")
                    :scope (keyword (or (:entity-type concept) "entity"))
                    :broader #{}
                    :narrower #{}
                    :related #{}
                    :indicators []
                    :provenance {:kind :source-extracted
                                 :source-reference (some-> (:source-id concept) str)}
                    :alt-labels (or (:alt-labels concept) [])
                    :confidence (:confidence concept 1.0)
                    :source-id (:source-id concept)
                    :created-at (:extracted-at event)}))))
            state
            (:concepts event))))

(defmethod concepts-by-section* :evolutionary/relationships-extracted
  [state event]
  ;; Evolutionary relationship events ARE ontology-id-tagged at the event
  ;; level — apply edges only within that section.
  (let [ontology-id (:ontology-id event)]
    (reduce (fn [acc {:keys [subject predicate object]}]
              (case predicate
                "skos:broader"
                (-> acc
                    (update-by-section ontology-id subject
                                       (fn [c] (update c :broader (fnil conj #{}) object)))
                    (update-by-section ontology-id object
                                       (fn [c] (update c :narrower (fnil conj #{}) subject))))

                "skos:narrower"
                (-> acc
                    (update-by-section ontology-id subject
                                       (fn [c] (update c :narrower (fnil conj #{}) object)))
                    (update-by-section ontology-id object
                                       (fn [c] (update c :broader (fnil conj #{}) subject))))

                "skos:related"
                (-> acc
                    (update-by-section ontology-id subject
                                       (fn [c] (update c :related (fnil conj #{}) object)))
                    (update-by-section ontology-id object
                                       (fn [c] (update c :related (fnil conj #{}) subject))))

                (update-by-section ontology-id subject
                                   (fn [c] (update c :related (fnil conj #{}) object)))))
            state
            (:relationships event))))

(defmethod concepts-by-section* :default [state _] state)

(defn concepts-by-section
  "Build the section-keyed concepts state from events."
  [initial-state events]
  (reduce concepts-by-section* initial-state events))

(defreadmodel :ontology concepts-by-section
  {:events concept-events, :version 1}
  [state event] (concepts-by-section* state event))

;; =============================================================================
;; S06 — Relationships projection (per-edge metadata accessor)
;; =============================================================================
;;
;; MS-4 — keyed by the relationship's IDENTITY
;; [ontology-id source-uri predicate target-uri] (nil ontology-id for
;; legacy pre-S06 events). Each entry carries the full edge record —
;; source-uri, target-uri, predicate, plus the named metadata fields and
;; the `:properties` open bag. Distinct from the URI-keyed
;; :ontology/concepts projection (which is concept-centric) so that
;; downstream consumers can iterate edges as first-class — the HITL
;; ambiguous-edge review queue, the TTL exporter (which needs to walk
;; relationships not concepts to know which to reify), the C5 lint
;; surfaces that operate on edge-level invariants.
;;
;; Identity-keying is the retry-safety fix (MS-4): the projection was
;; previously keyed by the per-landing :relationship-id UUID, so every
;; reconcile RETRY re-appended the same edge under a fresh id (measured
;; live: 31,300 records for 21,420 distinct triples — 1.46x inflation).
;; A re-landed duplicate now MERGES (present fields last-wins; :evidence
;; and :properties union — the concepts* URI-keyed precedent), and
;; HISTORICAL duplicates in an existing store vanish at projection (the
;; event-sourced cure — no store rewrite). Back-compat with legacy events
;; that lack the named metadata is preserved (those fields are simply
;; omitted from the projected record).

(def relationship-events
  "Events that affect the per-edge relationships read model."
  #{:ontology/relationship-created})

(defn relationship-identity
  "MS-4 — the relationship's IDENTITY key: what makes two landings the SAME
   edge. Scoped per ontology (nil for legacy no-ontology-id events, so
   legacy duplicates of one triple also merge). Pure; public so the landing
   site (compile-discovery-source!) and the projection share ONE notion of
   edge identity — never two."
  [{:keys [ontology-id source-uri predicate target-uri]}]
  [ontology-id source-uri predicate target-uri])

(defn- merge-relationship-record
  "MS-4 — union a re-landed edge record into the existing one (the concepts*
   precedent): fields PRESENT on the incoming record win (last-wins);
   fields absent on the incoming record are preserved from the existing;
   :evidence unions (order-preserving distinct) and :properties merges so a
   retry ADDS metadata, never silently drops the first landing's."
  [existing incoming]
  (if (nil? existing)
    incoming
    (cond-> (merge existing incoming)
      (or (seq (:evidence existing)) (seq (:evidence incoming)))
      (assoc :evidence (vec (distinct (concat (:evidence existing)
                                              (:evidence incoming)))))
      (or (seq (:properties existing)) (seq (:properties incoming)))
      (assoc :properties (merge (:properties existing)
                                (:properties incoming))))))

(defmulti relationships*
  "Apply event to relationships read model.
   State: {[ontology-id source-uri predicate target-uri] -> relationship-map}
   (MS-4 identity-keyed; a same-identity event merges, never appends)."
  (fn [_state event] (:event/type event)))

(defmethod relationships* :ontology/relationship-created
  [state event]
  (let [{:keys [relationship-id source-uri target-uri predicate ontology-id
                confidence-class evidence valid-from valid-to superseded-by
                properties created-at]} event
        record (cond-> {:relationship-id relationship-id
                        :source-uri source-uri
                        :target-uri target-uri
                        :predicate predicate
                        :created-at created-at}
                 ontology-id      (assoc :ontology-id ontology-id)
                 confidence-class (assoc :confidence-class confidence-class)
                 (seq evidence)   (assoc :evidence (vec evidence))
                 valid-from       (assoc :valid-from valid-from)
                 valid-to         (assoc :valid-to valid-to)
                 superseded-by    (assoc :superseded-by superseded-by)
                 (seq properties) (assoc :properties properties))]
    (update state (relationship-identity event)
            merge-relationship-record record)))

(defmethod relationships* :default [state _] state)

(defn relationships
  "Build the relationships state from events."
  [initial-state events]
  (reduce relationships* initial-state events))

(defreadmodel :ontology relationships
  ;; MS-4 — :version 2: the identity re-keying changes the FOLDED state
  ;; shape, and grain's L2/LMDB cache keys folded state by (name, version)
  ;; with an event watermark — without the bump an existing store would keep
  ;; serving (and folding onto) the stale relationship-id-keyed, duplicated
  ;; state. Bump = full refold under the new identity semantics.
  {:events relationship-events, :version 2}
  [state event] (relationships* state event))

(defn get-relationship
  "Return the projected relationship-record for a given relationship-id,
   or nil when no such edge has been created. S06. (MS-4: the projection
   is identity-keyed now, so this is a linear scan — fine for its
   consumers, which resolve single ids from just-created events.)"
  [ctx relationship-id]
  (first (filter #(= relationship-id (:relationship-id %))
                 (vals (rmp/project ctx :ontology/relationships)))))

(defn get-relationships
  "Return all projected relationship records as a seq. Use to iterate the
   edge corpus (TTL export, HITL review queues, lint surfaces)."
  [ctx]
  (vals (rmp/project ctx :ontology/relationships)))

(defn get-edges-by-confidence-class
  "S06 — Return all edges with the given confidence-class
   (:extracted / :inferred / :ambiguous). C5's HITL review queue read
   path. Linear scan over the relationships projection — fine for the
   review-queue workload (small N, batched UI).

   Edges that have NO `:confidence-class` field set are NEVER returned
   (i.e. legacy edges and bare-extracted edges with the field omitted are
   excluded). Callers wanting 'all edges' should use `get-relationships`."
  [ctx confidence-class]
  (filterv (fn [rel] (= confidence-class (:confidence-class rel)))
           (vals (rmp/project ctx :ontology/relationships))))

;; =============================================================================
;; S04 — Ontology-level metadata projection
;; =============================================================================
;;
;; Per-ontology-id metadata header (title / version / license / creator)
;; that the TTL exporter emits on the `owl:Ontology` block. Each
;; :ontology/ontology-metadata-recorded event REPLACES the prior state
;; for that ontology-id (latest-wins). Only the fields the command
;; supplied land here — the projection NEVER substitutes empty defaults
;; for absent fields, so the serializer can never accidentally emit
;; `dcterms:creator ""` from a partial command.

(def ontology-metadata-events
  "Events that affect the ontology-level metadata read model."
  #{:ontology/ontology-metadata-recorded})

(defmulti ontology-metadata*
  "Apply event to ontology-metadata read model.
   State: {ontology-id -> {:title ... :version ... :license ... :creator ...}}
   Only the keys present in the event land in the projected map."
  (fn [_state event] (:event/type event)))

(defmethod ontology-metadata* :default [state _] state)

(defmethod ontology-metadata* :ontology/ontology-metadata-recorded
  [state event]
  (assoc state (:ontology-id event)
         (cond-> {:ontology-id (:ontology-id event)
                  :recorded-at (str (:recorded-at event))}
           (:title event)   (assoc :title (:title event))
           (:version event) (assoc :version (:version event))
           (:license event) (assoc :license (:license event))
           (:creator event) (assoc :creator (:creator event)))))

(defn ontology-metadata
  "Build the ontology-metadata state from a seq of events."
  [initial-state events]
  (reduce ontology-metadata* initial-state events))

(defreadmodel :ontology ontology-metadata
  {:events ontology-metadata-events, :version 1}
  [state event] (ontology-metadata* state event))

(defn get-ontology-metadata
  "Return the metadata record for a given ontology-id, or nil if no
   :ontology/ontology-metadata-recorded event has been emitted for it."
  [ctx ontology-id]
  (get (rmp/project ctx :ontology/ontology-metadata) ontology-id))

(defn get-all-ontology-metadata
  "Return the full {ontology-id -> metadata} map across all ontologies."
  [ctx]
  (rmp/project ctx :ontology/ontology-metadata))

;; =============================================================================
;; S07 — Axioms-as-data projection (per-ontology)
;; =============================================================================
;;
;; Four axiom families collapsed into ONE per-ontology projection map so
;; downstream consumers (lints, axiom-aware BFS, OWL serializer) need
;; exactly one lookup per ontology-id. Shape:
;;
;;   {<ontology-id>
;;    {:disjointness     {<class-uri> #{<disjoint-sibling-uri> ...}}    ; symmetric
;;     :characteristics  {<predicate>  #{:functional :transitive :symmetric}}
;;     :inverse-of       {<predicate>  <inverse-predicate>}              ; bidirectional
;;     :sub-property-of  {<sub-pred>   <super-pred>}
;;     :sub-class-of     {<sub-class>  <super-class>}                    ; EB6 mint
;;     :chains           {<derived-pred> [<chain-pred-1> <chain-pred-2> ...]}}}
;;
;; CRITICAL non-goal: this projection does NOT inspect concept state and
;; does NOT mutate the :ontology/concepts projection. A concept whose
;; class membership would be inconsistent under OWL DL given a recorded
;; disjointness axiom REMAINS unchanged in the concept projection. Lints
;; (S11) catch the inconsistency AT VALIDATION TIME by JOINING the two
;; projections — this slice records the DATA only.

(def axiom-events
  "Events that affect the per-ontology axiom projection. Four event
   types, all additive — appending an axiom event NEVER mutates concept
   or relationship state (no inference). Disjointness uses set semantics
   so re-assertion is idempotent; the other three are last-write-wins
   on their key shapes."
  #{:ontology/disjointness-asserted
    :ontology/property-characteristic-asserted
    :ontology/sub-property-asserted
    :ontology/sub-class-asserted
    :ontology/chain-axiom-asserted})

(defmulti axioms*
  "Apply event to per-ontology axiom projection.
   State: {ontology-id -> {:disjointness ... :characteristics ...
                            :inverse-of ... :sub-property-of ...
                            :chains ...}}.
   Each event updates the matching submap under its ontology-id."
  (fn [_state event] (:event/type event)))

(defmethod axioms* :default [state _] state)

(defmethod axioms* :ontology/disjointness-asserted
  [state event]
  ;; Symmetric projection: every URI in the set carries the OTHERS.
  ;; Set semantics make re-assertion of the same set a no-op.
  (let [ontology-id (:ontology-id event)
        uris (:class-uris event)
        pairs (for [a uris, b uris :when (not= a b)] [a b])]
    (reduce (fn [acc [a b]]
              (update-in acc [ontology-id :disjointness a]
                         (fnil conj #{}) b))
            state pairs)))

(defmethod axioms* :ontology/property-characteristic-asserted
  [state event]
  ;; Characteristics accumulate into a per-predicate set; inverse-of is
  ;; recorded bidirectionally so consumers reading either side find the
  ;; pairing. No defensive merge — re-assertion of the same flag is a
  ;; set no-op.
  (let [ontology-id (:ontology-id event)
        predicate (:predicate event)
        flags (set (:characteristic event))
        inverse-of (:inverse-of event)]
    (cond-> state
      (seq flags)
      (update-in [ontology-id :characteristics predicate]
                 (fnil into #{}) flags)
      inverse-of
      (-> (assoc-in [ontology-id :inverse-of predicate] inverse-of)
          (assoc-in [ontology-id :inverse-of inverse-of] predicate)))))

(defmethod axioms* :ontology/sub-property-asserted
  [state event]
  ;; Each sub maps to its super (last-write-wins on conflict — multiple
  ;; supers are NOT supported in this slice's shape; the consumer can
  ;; widen if needed).
  (let [ontology-id (:ontology-id event)
        sub (:sub-predicate event)
        super (:super-predicate event)]
    (assoc-in state [ontology-id :sub-property-of sub] super)))

(defmethod axioms* :ontology/sub-class-asserted
  [state event]
  ;; EB6 MINT — each sub maps to its super class (last-write-wins on
  ;; conflict, the SAME shape as :sub-property-of; the consumer can widen if
  ;; multiple supers are ever needed).
  (let [ontology-id (:ontology-id event)
        sub (:sub-class event)
        super (:super-class event)]
    (assoc-in state [ontology-id :sub-class-of sub] super)))

(defmethod axioms* :ontology/chain-axiom-asserted
  [state event]
  ;; Derived predicate keys the entry; the chain value is the ordered
  ;; vector. Last-write-wins on conflict (a derived predicate has ONE
  ;; chain definition).
  (let [ontology-id (:ontology-id event)
        chain (:chain event)
        derived (:derived-predicate event)]
    (assoc-in state [ontology-id :chains derived] (vec chain))))

(defn axioms
  "Build the per-ontology axiom projection state from a seq of events."
  [initial-state events]
  (reduce axioms* initial-state events))

(defreadmodel :ontology axioms
  {:events axiom-events, :version 1}
  [state event] (axioms* state event))

(defn get-axioms
  "Return the full axiom map (:disjointness / :characteristics /
   :inverse-of / :sub-property-of / :sub-class-of / :chains) for an
   ontology-id, or nil if no axioms have been asserted for it."
  [ctx ontology-id]
  (get (rmp/project ctx :ontology/axioms) ontology-id))

(defn transitive-predicates
  "Return the SET of predicates marked transitive for the given
   ontology-id. Used by axiom-aware BFS to restrict closure to
   transitively-marked edges. Empty set when no characteristics
   have been recorded."
  [ctx ontology-id]
  (let [chars (get-in (rmp/project ctx :ontology/axioms)
                      [ontology-id :characteristics])]
    (set (keep (fn [[pred flags]]
                 (when (contains? flags :transitive) pred))
               chars))))

;; =============================================================================
;; S03 — Alignment-section registry projection
;; =============================================================================
;;
;; Records which alignment sections serve which primary sections. The
;; projection state shape is:
;;
;;   {<primary-id>
;;    {:current  #{<alignment-id> ...}                ; live registrations
;;     :history  [{:action :registered|:deregistered
;;                 :alignment-ontology-id <id>
;;                 :at <ts>
;;                 :event-id <eid>} ...chronological]}}
;;
;; Cycle-tolerant: a registration cycle (P->A, A->P) is recorded as two
;; independent entries — no global invariant check at projection time.
;; Single-hop widening (see `widen-ontology-ids` below) naturally
;; dedupes via set semantics so cycles never produce infinite loops nor
;; surprising fanout.

(def alignment-registry-events
  "Two event types feed the alignment-section registry projection."
  #{:ontology/alignment-section-registered
    :ontology/alignment-section-deregistered})

(defmulti alignment-registry*
  "Apply event to the alignment-registry projection.
   State: {primary-id -> {:current #{alignment-id ...} :history [...]}}"
  (fn [_state event] (:event/type event)))

(defmethod alignment-registry* :default [state _] state)

(defmethod alignment-registry* :ontology/alignment-section-registered
  [state event]
  (let [primary (:primary-ontology-id event)
        alignment (:alignment-ontology-id event)
        history-entry {:action :registered
                       :alignment-ontology-id alignment
                       :at (:registered-at event)
                       :event-id (:event/id event)}]
    (-> state
        (update-in [primary :current] (fnil conj #{}) alignment)
        (update-in [primary :history] (fnil conj []) history-entry))))

(defmethod alignment-registry* :ontology/alignment-section-deregistered
  [state event]
  (let [primary (:primary-ontology-id event)
        alignment (:alignment-ontology-id event)
        history-entry {:action :deregistered
                       :alignment-ontology-id alignment
                       :at (:deregistered-at event)
                       :event-id (:event/id event)}]
    (-> state
        ;; disj from a possibly-nil set: defensive fnil because a
        ;; deregister of a never-registered pair MUST be a no-op on
        ;; :current (idempotent), but the history entry below STILL
        ;; lands so audit records the action.
        (update-in [primary :current] (fnil disj #{}) alignment)
        (update-in [primary :history] (fnil conj []) history-entry))))

(defn alignment-registry
  "Build the alignment-registry state from a seq of events."
  [initial-state events]
  (reduce alignment-registry* initial-state events))

(defreadmodel :ontology alignment-registry
  {:events alignment-registry-events, :version 1}
  [state event] (alignment-registry* state event))

(defn get-alignment-sections
  "Return the SET of currently-registered alignment-section ids for the
   given primary-ontology-id. Empty set when nothing is registered (NOT
   nil — callers can iterate safely).

   This is the live view; the audit history is retrievable separately
   via `get-alignment-registry-history`."
  [ctx primary-ontology-id]
  (or (get-in (rmp/project ctx :ontology/alignment-registry)
              [primary-ontology-id :current])
      #{}))

(defn get-alignment-registry-history
  "Return the chronological history of every register/deregister action
   recorded for the given primary-ontology-id. Each entry is
   `{:action :registered|:deregistered :alignment-ontology-id <id>
     :at <ts> :event-id <eid>}`. Empty vector when none recorded — never
   nil so callers can safely iterate."
  [ctx primary-ontology-id]
  (or (get-in (rmp/project ctx :ontology/alignment-registry)
              [primary-ontology-id :history])
      []))

(defn widen-ontology-ids
  "Expand the given primary ontology-id(s) through the alignment-section
   registry. SINGLE-HOP: registering P->A1 and A1->A2 widens P to
   {P, A1} (NOT {P, A1, A2}). Consumers wanting chain reach must
   register the chain explicitly.

   Accepts either a single id (returns the widened set including the
   id itself) or a collection of ids (returns the UNION of each id's
   widened set). The output is always a set, never nil — empty registry
   returns just the input ids as a set.

   This is the seam the retrieval auto-widen path calls just before
   passing the (expanded) :ontology-ids list down to the three signals
   (BFS + embedding + ColBERT). The S02 multi-section widening
   mechanism takes it from there."
  [ctx ontology-id-or-ids]
  (let [registry (rmp/project ctx :ontology/alignment-registry)
        ids (cond
              (coll? ontology-id-or-ids) (set ontology-id-or-ids)
              (some? ontology-id-or-ids) #{ontology-id-or-ids}
              :else #{})]
    (reduce (fn [acc id]
              (-> acc
                  (conj id)
                  (into (or (get-in registry [id :current]) #{}))))
            #{} ids)))

;; =============================================================================
;; S08 — Per-ontology equivalences projection
;; =============================================================================
;;
;; Records equivalence assertions tagged to an ALIGNMENT section. The
;; projection is keyed by the alignment section's `:ontology-id` and
;; bucketed by kind, so retrieval and TTL export consult one lookup per
;; section:
;;
;;   {<alignment-id>
;;    {:same-as             #{#{<uri-a> <uri-b>} ...}     ; sorted-pair sets
;;     :equivalent-class    #{#{<uri-a> <uri-b>} ...}
;;     :equivalent-property #{#{<uri-a> <uri-b>} ...}}}
;;
;; Sorted-pair canonical form (Clojure set #{a b}) makes the projection
;; idempotent under re-assertion of the same pair under the same kind —
;; set semantics give us the de-dup for free.
;;
;; CRITICAL non-goal: this projection NEVER mutates concept state, NEVER
;; auto-rewrites edges, NEVER silently dedups across kinds. A pair
;; asserted under TWO kinds (e.g. accidentally as both :same-as AND
;; :equivalent-class) lands in BOTH buckets and the lint slice catches
;; it AT VALIDATION TIME — the same axioms-as-data discipline S07
;; established.

(def equivalence-events
  "Single event type drives the per-ontology equivalences projection.
   Appending an equivalence-recorded event is purely additive — never
   mutates concept/relationship state, never alters other kind buckets."
  #{:ontology/equivalence-recorded})

(defmulti equivalences*
  "Apply event to per-ontology equivalences projection.
   State: {ontology-id -> {:same-as #{#{a b} ...}
                            :equivalent-class #{...}
                            :equivalent-property #{...}}}"
  (fn [_state event] (:event/type event)))

(defmethod equivalences* :default [state _] state)

(defmethod equivalences* :ontology/equivalence-recorded
  [state event]
  (let [ontology-id (:ontology-id event)
        source (:source-uri event)
        target (:target-uri event)
        kind (:kind event)
        ;; Sorted-pair set form: #{a b} regardless of which side was
        ;; passed as source — natural Clojure set semantics dedupe
        ;; re-assertion. We use a 2-element set rather than a sorted
        ;; vector because Clojure sets compare equal regardless of
        ;; insertion order, which is exactly the semantic we want for
        ;; "equivalence is symmetric".
        pair #{source target}]
    (update-in state [ontology-id kind] (fnil conj #{}) pair)))

(defn equivalences
  "Build the per-ontology equivalences state from a seq of events."
  [initial-state events]
  (reduce equivalences* initial-state events))

(defreadmodel :ontology equivalences
  {:events equivalence-events, :version 1}
  [state event] (equivalences* state event))

(defn get-equivalences
  "Return the per-kind equivalences map for an alignment section, or
   nil when no equivalences have been recorded under that section.
   Shape: {:same-as #{#{a b} ...} :equivalent-class #{...}
           :equivalent-property #{...}}. Absent kind buckets are simply
   missing (NOT empty sets) — callers should use (get ... #{}) when
   iterating."
  [ctx ontology-id]
  (get (rmp/project ctx :ontology/equivalences) ontology-id))

(defn surface-equivalents
  "Walk the given ontology-id(s) (typically a widened set from
   `widen-ontology-ids`) and collect equivalence partners for `uri`.

   Returns a vector of `{:partner <other-uri> :kind <kind-keyword>
   :ontology-id <alignment-id>}` maps — one entry per (kind, section)
   tuple a partner appears under. Empty vector when no equivalences
   reference `uri` in any of the sections (NEVER nil — callers can
   safely iterate).

   The kind is PRESERVED end-to-end: callers reading the result can
   distinguish a :same-as partner (individual) from an :equivalent-class
   partner (class) without going back to the projection.

   This is the seam the auto-widen path consults to make the equivalent
   visible in retrieval results. The S03 widening surfaces the
   neighbour concept via the cross-section BFS; this accessor surfaces
   the equivalence-kind annotation on top of that."
  [ctx ontology-id-or-ids uri]
  (let [equiv-state (rmp/project ctx :ontology/equivalences)
        ids (cond
              (coll? ontology-id-or-ids) (set ontology-id-or-ids)
              (some? ontology-id-or-ids) #{ontology-id-or-ids}
              :else #{})]
    (vec
     (for [id ids
           :let [by-kind (get equiv-state id)]
           :when by-kind
           [kind pairs] by-kind
           pair pairs
           :when (contains? pair uri)
           :let [partner (first (disj pair uri))]
           :when partner]                ; guard against self-loop pairs
       {:partner partner
        :kind kind
        :ontology-id id}))))

;; =============================================================================
;; SL-B2 (ADR-0005) — RESOLVE-then-COMMIT window watermark projection
;; =============================================================================
;;
;; The durable resume watermark for the WINDOWED resolve-then-commit accretion
;; path. Each `:ontology/reconcile-window-committed` event marks ONE window (of a
;; run identified by `:run-key`) as fully committed. The projection folds the SET
;; of committed window indices per run-key, so a re-entry with the SAME drafts
;; (→ same run-key) SKIPS the already-committed windows and resumes at the next —
;; never double-committing a window. Idempotent (a re-emitted index is a set
;; no-op).
;;
;; State shape: {<run-key> {:committed #{window-index …}
;;                          :window-count <int>
;;                          :ontology-id <uuid>}}

(defmulti reconcile-watermark*
  "Apply an event to the reconcile-watermark read-model state."
  (fn [_state event] (:event/type event)))

(defmethod reconcile-watermark* :default [state _] state)

(defmethod reconcile-watermark* :ontology/reconcile-window-committed
  [state event]
  (let [{:keys [run-key window-index window-count ontology-id]} event]
    (-> state
        (update-in [run-key :committed] (fnil conj #{}) window-index)
        (assoc-in [run-key :window-count] window-count)
        (assoc-in [run-key :ontology-id] ontology-id))))

(defn reconcile-watermark
  "Build the reconcile-watermark state from a seq of events."
  [initial-state events]
  (reduce reconcile-watermark* initial-state events))

(defreadmodel :ontology reconcile-watermark
  {:events #{:ontology/reconcile-window-committed}, :version 1}
  [state event] (reconcile-watermark* state event))

(defn get-committed-windows
  "The SET of window indices already durably committed for `run-key` (empty when
   the run has never committed a window). Reads the `reconcile-watermark`
   projection — the resume watermark `resolve-then-commit!` consults on entry to
   SKIP committed windows."
  [ctx run-key]
  (get-in (rmp/project ctx :ontology/reconcile-watermark) [run-key :committed] #{}))

;; =============================================================================
;; S14 — Ontology Specs (ORSD) Projection
;; =============================================================================
;;
;; Per-ontology-id event-sourced contract — purpose, scope, intended-uses,
;; competency-questions, natural-language-statements, non-functional. The
;; projection mirrors the Living Descriptions shape exactly: each
;; :ontology/ontology-spec-recorded event REPLACES :current with the new
;; body AND APPENDS a versioned history entry. The full revision history
;; is queryable; revisions never destroy history.
;;
;; State shape:
;;   {<ontology-id> {:current <latest-body>
;;                   :history [{:body <body> :recorded-at <ts>
;;                              :event-id <eid>} ...chronological]}}

(def ontology-spec-events
  "Events that affect the ontology-specs read model. Single event type,
   append-only — mirrors the descriptions-events idiom."
  #{:ontology/ontology-spec-recorded})

(defmulti ontology-specs*
  "Apply an event to the ORSD spec read-model state."
  (fn [_state event] (:event/type event)))

(defmethod ontology-specs* :default [state _] state)

(defmethod ontology-specs* :ontology/ontology-spec-recorded
  [state event]
  (let [ontology-id (:ontology-id event)
        body (:body event)
        recorded-at (:recorded-at event)
        history-entry {:body body
                       :recorded-at recorded-at
                       :event-id (:event/id event)}]
    (-> state
        (assoc-in [ontology-id :current] body)
        (update-in [ontology-id :history] (fnil conj []) history-entry))))

(defn ontology-specs
  "Build the ORSD spec state from a seq of events."
  [initial-state events]
  (reduce ontology-specs* initial-state events))

(defreadmodel :ontology ontology-specs
  {:events ontology-spec-events, :version 1}
  [state event] (ontology-specs* state event))

(defn get-ontology-spec
  "Return the CURRENT ORSD spec body for the given ontology-id, or
   nil if no :ontology/ontology-spec-recorded event has been emitted
   for it. The body shape is `ontology-spec-body` — every field is
   optional, so the returned map is whatever the recording caller
   provided (no defaulted fields)."
  [ctx ontology-id]
  (get-in (rmp/project ctx :ontology/ontology-specs)
          [ontology-id :current]))

(defn get-ontology-spec-history
  "Return the chronological vector of all ORSD spec revisions ever
   recorded for the given ontology-id. Each entry carries
   `{:body :recorded-at :event-id}`. Empty vector when no revisions
   recorded — never nil, so callers can safely iterate."
  [ctx ontology-id]
  (or (get-in (rmp/project ctx :ontology/ontology-specs)
              [ontology-id :history])
      []))

;; =============================================================================
;; IK-1 — Model-spec revisions projection (append-only, per ontology + source)
;; =============================================================================
;;
;; The Model-spec decided every entity type, its Identity keying scheme and (for
;; an observation) its Declared grain. Each :ontology/model-spec-recorded event
;; REPLACES :current with the new revision AND APPENDS it to :history, keyed by
;; (ontology-id, source-id) — two sources of one ontology hold independent
;; streams, so a source can never read another source's contract.
;;
;; State shape:
;;   {<ontology-id> {<source-id> {:current <revision>
;;                                :history [<revision> ...chronological]}}}
;;
;; A revision is {:body <spec-as-authored> :recorded-at <ts> :event-id <eid>}
;; plus :supersedes (the event-id of the revision it replaced — absent on the
;; first) and :entity-types-truncated when the defensive cap fired.

(def model-spec-revision-events
  "Events that affect the model-spec-revisions read model. Single event type,
   append-only — the same idiom as the ORSD spec projection."
  #{:ontology/model-spec-recorded})

(defmulti model-spec-revisions*
  "Apply an event to the Model-spec revision read-model state."
  (fn [_state event] (:event/type event)))

(defmethod model-spec-revisions* :default [state _] state)

(defmethod model-spec-revisions* :ontology/model-spec-recorded
  [state event]
  (let [ontology-id (:ontology-id event)
        source-id (:source-id event)
        ;; `:supersedes` — the revision this one replaced, derived HERE from the
        ;; prior :current rather than stamped by the command handler. A handler
        ;; that looked the predecessor up would have to READ the projection and
        ;; decide, turning an append-only side-channel into a read-check-act
        ;; shape that multi-fires under a burst. The projection is a pure ordered
        ;; reduce, so the chain it derives is exact and replayable. Absent on the
        ;; FIRST revision for a (ontology, source) — it supersedes nothing.
        superseded (get-in state [ontology-id source-id :current :event-id])
        revision (cond-> {:body (:body event)
                          :recorded-at (:recorded-at event)
                          :event-id (:event/id event)}
                   (some? superseded)
                   (assoc :supersedes superseded)
                   (some? (:entity-types-truncated event))
                   (assoc :entity-types-truncated (:entity-types-truncated event)))]
    (-> state
        (assoc-in [ontology-id source-id :current] revision)
        (update-in [ontology-id source-id :history] (fnil conj []) revision))))

(defn model-spec-revisions
  "Build the Model-spec revision state from a seq of events."
  [initial-state events]
  (reduce model-spec-revisions* initial-state events))

(defreadmodel :ontology model-spec-revisions
  {:events model-spec-revision-events, :version 1}
  [state event] (model-spec-revisions* state event))

(defn get-current-model-spec
  "IK-1: return the CURRENT Model-spec revision recorded for (ontology-id,
   source-id) — `{:body :recorded-at :event-id (:entity-types-truncated)}` — or
   nil when no revision has ever been recorded for that pair.

   NIL, never an empty spec: a Carry-forward pass would misread `{}` as 'the
   Model declared nothing' rather than 'nothing was recorded'."
  [ctx ontology-id source-id]
  (get-in (rmp/project ctx :ontology/model-spec-revisions)
          [ontology-id source-id :current]))

(defn get-model-spec-history
  "IK-1: return the chronological vector of EVERY Model-spec revision recorded
   for (ontology-id, source-id) — earliest first. Each entry carries
   `{:body :recorded-at :event-id}` (plus `:entity-types-truncated` when the cap
   fired). Empty vector when none recorded — never nil, so callers can safely
   iterate. Append-only: a new revision never destroys an earlier one, so the
   contract a concept was minted under stays readable after the Model is re-run."
  [ctx ontology-id source-id]
  (or (get-in (rmp/project ctx :ontology/model-spec-revisions)
              [ontology-id source-id :history])
      []))

(defn get-model-spec-revision
  "Return the persisted Model-spec revision identified by `revision-id`, together
   with its owning Ontology and Source, or nil when that event is unknown. The
   lookup stays behind the projection boundary so command handlers do not scan
   the raw event store."
  [ctx revision-id]
  (when-let [row
             (some (fn [[ontology-id sources]]
                     (some (fn [[source-id {:keys [history]}]]
                             (when-let [revision
                                        (some #(when (= revision-id
                                                        (:event-id %)) %)
                                              history)]
                               {:ontology-id ontology-id
                                :source-id source-id
                                :revision revision}))
                           sources))
                   (rmp/project ctx :ontology/model-spec-revisions))]
    (let [source
          (some (fn [passes]
                  (some (fn [pass]
                          (when (= (:source-id row)
                                   (source-identity/source-id (:source pass)))
                            (:source pass)))
                        passes))
                (vals (rmp/project ctx :ontology/evolution-source-passes)))]
      (cond-> row source (assoc :source source)))))

(defn declared-grain
  "IK-1 (pure): the Declared grain-tuple `entity-type` carries INSIDE a persisted
   Model-spec revision, or nil.

   The grain is not a stored field — an Observation's `:uri-keying-fields` ARE
   its Grain-tuple, so the tuple is READ back off the declaration the Model
   authored. A plain entity has NO Declared grain (nil, never an empty tuple);
   so does an Observation that declared no keying, and so does an unrecorded
   revision. Matching is on the shared `normalize-name` form, so a case/separator
   variant of the type name resolves to the same declaration that mints its URI.
   Pure + total."
  [revision entity-type]
  (when-let [target (vb/normalize-name entity-type)]
    (some (fn [entry]
            (when (and (= target (vb/normalize-name (:type entry)))
                       (vb/observation-type? entry))
              (when-let [keying (seq (:uri-keying-fields entry))]
                (vec keying))))
          (vb/canonical-types (:body revision)))))

(defn get-declared-grain
  "IK-1: the Declared grain-tuple for `entity-type` under (ontology-id,
   source-id), read from the CURRENT persisted Model-spec revision — from the
   store, with no LLM re-roll. Nil when the type is a plain entity, when no
   revision has been recorded, or when the type is not declared at all."
  [ctx ontology-id source-id entity-type]
  (declared-grain (get-current-model-spec ctx ontology-id source-id) entity-type))

;; =============================================================================
;; REF-1 — Source-refusal log (append-only, per ontology)
;; =============================================================================
;;
;; Four sibling refusals share ONE seam and, until now, ONE blind spot: each
;; failed the source on the returned result and wrote NOTHING, so a store where a
;; source died recorded only that nothing landed — never why. Every
;; :ontology/source-refused event APPENDS to this ontology's refusal log, in the
;; order the refusals happened, so a failed source is explainable FROM EVENTS
;; ALONE.
;;
;; State shape:
;;   {<ontology-id> [<refusal> ...chronological]}
;;
;; A refusal is {:source-id :reason :evidence :reask-count :refused-at
;;               :event-id}.

(def source-refusal-events
  "Events that affect the source-refusals read model. ONE event type for all four
   reasons — a forensic reads a single refusal log, never four."
  #{:ontology/source-refused})

(defmulti source-refusals*
  "Apply an event to the source-refusal log state."
  (fn [_state event] (:event/type event)))

(defmethod source-refusals* :default [state _] state)

(defmethod source-refusals* :ontology/source-refused
  [state event]
  (update state (:ontology-id event) (fnil conj [])
          (cond-> {:source-id (:source-id event)
                   :reason (:reason event)
                   :evidence (:evidence event)
                   :reask-count (:reask-count event)
                   :refused-at (:refused-at event)
                   :event-id (:event/id event)}
            (:run-id event) (assoc :run-id (:run-id event))
            (:pass-id event) (assoc :pass-id (:pass-id event)))))

(defn source-refusals
  "Build the source-refusal log state from a seq of events."
  [initial-state events]
  (reduce source-refusals* initial-state events))

(defreadmodel :ontology source-refusals
  {:events source-refusal-events, :version 2}
  [state event] (source-refusals* state event))

(defn get-source-refusals
  "REF-1: the chronological vector of EVERY refusal recorded under `ontology-id`
   — each `{:source-id :reason :evidence :reask-count :refused-at :event-id}` —
   earliest first. Empty vector when none, never nil, so callers can safely
   iterate (and so an empty log reads as 'nothing refused', which is exactly what
   it means on a clean run)."
  [ctx ontology-id]
  (or (get (rmp/project ctx :ontology/source-refusals) ontology-id)
      []))

;; =============================================================================
;; S13 — Concept Evidence Tier-1 projection
;; =============================================================================
;;
;; Aggregates `:ontology/concept-evidence-aggregated` events (emitted
;; from EVERY S12 cascade run — always-on, NOT R-Inject-gated) AND
;; `:ontology/concept-contradiction-recorded` events into a single per-
;; URI ledger entry.
;;
;; State shape:
;;   {<concept-uri>
;;    {:tier-contributions    {<tier-keyword> int}
;;     :sources-count         int
;;     :source-refs           #{<source-ref> ...}
;;     :dedup-decisions-count int
;;     :equivalence-history   [{:kind kw :alignment-ontology-id uuid
;;                              :recorded-at iso-string} ...]
;;     :contradictions        [{:field kw :existing-value v
;;                              :incoming-value v :existing-source s
;;                              :incoming-source s :recorded-at iso-string
;;                              :ontology-id uuid} ...]
;;     :evidence-score        double
;;     :last-reinforced-at    iso-string
;;     :computed-at           iso-string}}
;;
;; The projection has TWO event types:
;;   - :ontology/concept-evidence-aggregated  → bumps tier-contributions,
;;                                              decisions-count, sources,
;;                                              equivalence-history, score
;;   - :ontology/concept-contradiction-recorded → appends to :contradictions
;;
;; Replay-determinism: any two reductions over the same event sequence
;; produce identical state (binding S13 acceptance criterion d).

(def concept-evidence-events
  "Events that drive the per-concept evidence ledger projection."
  #{:ontology/concept-evidence-aggregated
    :ontology/concept-contradiction-recorded})

(defmulti concept-evidence*
  (fn [_state event] (:event/type event)))

(defmethod concept-evidence* :default [state _] state)

(defmethod concept-evidence* :ontology/concept-evidence-aggregated
  [state event]
  (let [uri (:concept-uri event)
        ;; The event body is the CUMULATIVE aggregate computed by the
        ;; command from prior state + this verdict — so the projection
        ;; simply STORES the latest body. This keeps the projection
        ;; replay-deterministic without needing to re-derive the
        ;; aggregate inside the projection (which would couple it to
        ;; the command's logic). Trade-off: the projection is THIN —
        ;; the command does the math; the projection records the
        ;; result. This is the same pattern S08's equivalences
        ;; projection uses: events carry decided shapes, projections
        ;; record them.
        prior (get state uri {})]
    (assoc state uri
           (merge prior
                  {:tier-contributions    (:tier-contributions event)
                   :sources-count         (:sources-count event)
                   :dedup-decisions-count (:dedup-decisions-count event)
                   :evidence-score        (:evidence-score event)
                   :last-reinforced-at    (:computed-at event)
                   :computed-at           (:computed-at event)}
                  ;; Optional fields the cascade-side helper may include
                  ;; on the event body when source-ref / equivalence /
                  ;; contradiction-tracking is wired up upstream.
                  (when-let [refs (:source-refs event)]
                    {:source-refs (set refs)})
                  (when-let [eh (:equivalence-history event)]
                    {:equivalence-history (vec eh)})))))

(defmethod concept-evidence* :ontology/concept-contradiction-recorded
  [state event]
  (let [uri (:concept-uri event)
        c   {:field           (:field event)
             :existing-value  (:existing-value event)
             :incoming-value  (:incoming-value event)
             :existing-source (:existing-source event)
             :incoming-source (:incoming-source event)
             :ontology-id     (:ontology-id event)
             :recorded-at     (:recorded-at event)}]
    (update-in state [uri :contradictions] (fnil conj []) c)))

(defn concept-evidence
  "Build the per-URI evidence ledger from a seq of events."
  [initial-state events]
  (reduce concept-evidence* initial-state events))

(defreadmodel :ontology concept-evidence
  {:events concept-evidence-events, :version 1}
  [state event] (concept-evidence* state event))

(defn get-concept-evidence
  "Return the structured evidence ledger for a concept URI:

     {:evidence-score        double           ;; ∈ [0.0, 1.0]
      :tier-contributions    {tier-kw int}
      :sources-count         int
      :source-refs           [str ...]        ;; vector for ordering
      :dedup-decisions-count int
      :equivalence-history   [{:kind kw ...}]
      :contradictions        [{:field kw ...}]
      :last-reinforced-at    iso-string | nil
      :computed-at           iso-string | nil}

   When no compare-to-existing run has touched the URI yet, returns a
   structured ZERO record — never nil, never throws. The slice's
   adversarial check explicitly asserts this default.

   This is the public read surface for S13's per-fact provenance
   ledger. Consumers (S17 deterministic-skeleton builder, S18 RLM
   discovery, the review queue UI) call this — they never reach into
   the projection directly."
  [ctx uri]
  (let [entry (get (rmp/project ctx :ontology/concept-evidence) uri {})]
    {:evidence-score        (get entry :evidence-score 0.0)
     :tier-contributions    (get entry :tier-contributions {})
     :sources-count         (get entry :sources-count 0)
     :source-refs           (vec (get entry :source-refs []))
     :dedup-decisions-count (get entry :dedup-decisions-count 0)
     :equivalence-history   (vec (get entry :equivalence-history []))
     :contradictions        (vec (get entry :contradictions []))
     :last-reinforced-at    (get entry :last-reinforced-at)
     :computed-at           (get entry :computed-at)}))

(defn get-contradictions
  "Return all contradiction markers for an ontology-id as a vector.

   Each entry carries {:concept-uri :field :existing-value :incoming-value
   :existing-source :incoming-source :recorded-at}. Empty vector when
   none recorded — never nil. The review-surface read path the slice's
   binding criterion (c) requires."
  [ctx ontology-id]
  (let [state (rmp/project ctx :ontology/concept-evidence)]
    (vec
     (for [[uri entry] state
           c (get entry :contradictions [])
           :when (= ontology-id (:ontology-id c))]
       (assoc c :concept-uri uri)))))

;; =============================================================================
;; Tree Profiles Projection
;; =============================================================================
;; Builds per-tree profiles with strengths, weaknesses, problem mappings

(defmulti tree-profiles*
  "Apply event to tree profiles read model.
   State: {tree-id -> profile-map}"
  (fn [_state event] (:event/type event)))

(defmethod tree-profiles* :ontology/tree-strength-recorded
  [state event]
  (let [tree-id (:tree-id event)]
    (-> state
        (assoc-in [tree-id :tree-id] tree-id)
        (update-in [tree-id :strengths]
                   (fnil conj [])
                   ;; Include rich context fields for actionable rule formatting
                   (cond-> {:pattern (:pattern-uri event)
                            :confidence (:confidence event)
                            :evidence-count (count (:evidence-trace-ids event))
                            :avg-score (:avg-score event)
                            :recorded-at (str (:recorded-at event))}
                     ;; Add context conditions (state at success)
                     (:context-conditions event)
                     (assoc :context-conditions (:context-conditions event))
                     ;; Fallback to state-conditions for backward compat
                     (and (nil? (:context-conditions event)) (:state-conditions event))
                     (assoc :context-conditions (:state-conditions event))
                     ;; Add action taken
                     (:action-taken event)
                     (assoc :action-taken (:action-taken event))
                     ;; Add domain type
                     (:domain-type event)
                     (assoc :domain-type (:domain-type event))
                     ;; Add expected outcome
                     (:expected-outcome event)
                     (assoc :expected-outcome (:expected-outcome event)))))))

(defmethod tree-profiles* :ontology/tree-weakness-recorded
  [state event]
  (let [tree-id (:tree-id event)]
    (-> state
        (assoc-in [tree-id :tree-id] tree-id)
        (update-in [tree-id :weaknesses]
                   (fnil conj [])
                   ;; Include rich context fields for domain-agnostic weakness tracking
                   (cond-> {:failure (:failure-uri event)
                            :subtype (:subtype-uri event)
                            :frequency (:frequency event)
                            :severity (:severity event)
                            :triggers (:triggers event)
                            :recorded-at (str (:recorded-at event))}
                     ;; Add failure context conditions
                     (:failure-context event)
                     (assoc :failure-context (:failure-context event))
                     ;; Fallback to failure-conditions for backward compat
                     (and (nil? (:failure-context event)) (:failure-conditions event))
                     (assoc :failure-context (:failure-conditions event))
                     ;; Add attempted action
                     (:attempted-action event)
                     (assoc :attempted-action (:attempted-action event))
                     ;; Add domain type
                     (:domain-type event)
                     (assoc :domain-type (:domain-type event)))))))

(defmethod tree-profiles* :ontology/tree-problem-mapping-created
  [state event]
  (let [tree-id (:tree-id event)]
    (-> state
        (assoc-in [tree-id :tree-id] tree-id)
        (update-in [tree-id :solves]
                   (fnil conj [])
                   {:problem-uri (:problem-uri event)
                    :success-rate (:success-rate event)
                    :execution-count (:execution-count event)
                    :recorded-at (str (:recorded-at event))}))))

(defmethod tree-profiles* :ontology/tree-problem-mapping-updated
  [state event]
  (let [tree-id (:tree-id event)
        problem-uri (:problem-uri event)]
    ;; Update the existing mapping for this problem type
    (update-in state [tree-id :solves]
               (fn [solves]
                 (mapv (fn [s]
                         (if (= problem-uri (:problem-uri s))
                           {:problem-uri problem-uri
                            :success-rate (:success-rate event)
                            :execution-count (:execution-count event)
                            :updated-at (str (:updated-at event))}
                           s))
                       (or solves []))))))

(defmethod tree-profiles* :ontology/domain-knowledge-added
  [state event]
  (let [tree-id (:tree-id event)]
    (-> state
        (assoc-in [tree-id :tree-id] tree-id)
        (update-in [tree-id :domain-knowledge]
                   (fnil conj [])
                   {:id (:knowledge-id event)
                    :description (:description event)
                    :node-id (:node-id event)
                    :impact-score (:impact-score event)
                    :added-at (str (:added-at event))}))))

(defmethod tree-profiles* :default [state _] state)

(defn tree-profiles
  "Build tree profiles from events."
  [initial-state events]
  (reduce tree-profiles* initial-state events))

(defreadmodel :ontology tree-profiles
  {:events tree-profile-events, :version 1}
  [state event] (tree-profiles* state event))

;; =============================================================================
;; C-2 Living Descriptions Projection
;; =============================================================================
;; State shape:
;;   {<granularity> {<target-id> {:current <latest-body>
;;                                :history [<event-as-map>, ...chronological]}}}
;;
;; Each *-description-updated event REPLACES :current and APPENDS to :history.
;; This is the foundation for `get-description` (latest body) and
;; `get-description-history` (full audit trail) queries.

(defmulti descriptions*
  "Apply an event to the Living Description read-model state."
  (fn [_state event] (:event/type event)))

(defmethod descriptions* :default [state _] state)

(defn- apply-description-event
  "Generic projection: the event has :target-type (granularity), :target-id
   (granularity-specific key), :body (the description body), :recorded-at.
   Replaces :current with the new body; appends a versioned entry to :history."
  [state event]
  (let [granularity (:target-type event)
        target-id (:target-id event)
        body (:body event)
        recorded-at (:recorded-at event)
        history-entry {:body body
                       :recorded-at recorded-at
                       :event-id (:event/id event)}]
    (-> state
        (assoc-in [granularity target-id :current] body)
        (update-in [granularity target-id :history]
                   (fnil conj []) history-entry))))

(defmethod descriptions* :ontology/node-type-description-updated [state event]
  (apply-description-event state event))

(defmethod descriptions* :ontology/node-instance-description-updated [state event]
  (apply-description-event state event))

(defmethod descriptions* :ontology/tree-description-updated [state event]
  (apply-description-event state event))

(defn descriptions
  "Build the Living Description state from a seq of events."
  [initial-state events]
  (reduce descriptions* initial-state events))

(defreadmodel :ontology descriptions
  {:events description-events, :version 1}
  [state event] (descriptions* state event))

(defn get-description
  "Return the CURRENT description body for the (granularity, target-id)
   target, or nil if no description exists.

   Granularity is one of :node-type, :node-instance, :tree-fingerprint.
   The target-id is whatever shape the granularity uses (keyword for
   :node-type, [sheet-id node-id] tuple for :node-instance, string for
   :tree-fingerprint)."
  [ctx granularity target-id]
  (get-in (rmp/project ctx :ontology/descriptions)
          [granularity target-id :current]))

(defn get-description-history
  "Return the chronological vector of all description versions ever
   recorded for the (granularity, target-id) target. Empty vector if
   none recorded."
  [ctx granularity target-id]
  (or (get-in (rmp/project ctx :ontology/descriptions)
              [granularity target-id :history])
      []))

;; =============================================================================
;; C-2a-3a — Consolidation threshold config read-model
;; =============================================================================
;;
;; Event-sourced per-target-type threshold configuration. The
;; threshold-tracking processor reads this to decide when to emit
;; :ontology/consolidation-requested. Unset target-types use the default
;; threshold of 10.

(def ^:private default-consolidation-threshold
  "Default delta-since-last-consolidation count that triggers a
   consolidation request when no per-target-type override has been set."
  10)

(defmulti consolidation-thresholds*
  "Apply an event to the threshold-config state map.
   State: {target-type → int}."
  (fn [_state event] (:event/type event)))

(defmethod consolidation-thresholds* :default [state _] state)

(defmethod consolidation-thresholds* :ontology/consolidation-threshold-set
  [state event]
  (assoc state (:target-type event) (:threshold event)))

(defn consolidation-thresholds
  "Build the threshold-config state from a seq of events."
  [initial-state events]
  (reduce consolidation-thresholds* initial-state events))

(defreadmodel :ontology consolidation-thresholds
  {:events #{:ontology/consolidation-threshold-set} :version 1}
  [state event] (consolidation-thresholds* state event))

(defn get-consolidation-threshold
  "Return the configured threshold for a target-type, or the default 10."
  [ctx target-type]
  (or (get (rmp/project ctx :ontology/consolidation-thresholds) target-type)
      default-consolidation-threshold))

;; =============================================================================
;; Gap-1 — Living Description opt-in flag read-model
;; =============================================================================
;;
;; System-level boolean gating the WRITING side of the Living Description
;; loop. State is a map `{:enabled? boolean}` because read-models always
;; project to a map shape; the lone field is the flag itself.
;; Default false when no event has been emitted (consumer must opt in).

(defmulti living-description-enabled*
  (fn [_state event] (:event/type event)))

(defmethod living-description-enabled* :default [state _] state)

(defmethod living-description-enabled* :ontology/living-description-enabled-set
  [state event]
  (assoc state :enabled? (boolean (:enabled? event))))

(defn living-description-enabled
  "Build the opt-in flag state from a seq of events."
  [initial-state events]
  (reduce living-description-enabled* initial-state events))

(defreadmodel :ontology living-description-enabled
  {:events #{:ontology/living-description-enabled-set} :version 1}
  [state event] (living-description-enabled* state event))

(defn get-living-description-enabled?
  "Return the current Living Description opt-in flag (default false)."
  [ctx]
  (boolean (:enabled? (rmp/project ctx :ontology/living-description-enabled))))

;; =============================================================================
;; C-2a-3c — Consolidation budget config read-model
;; =============================================================================
;;
;; Hourly consolidation budget per target-type. The consolidator gate
;; reads this to decide whether to run the LLM reflection or skip the
;; consolidation due to budget exhaustion. Unset target-types use the
;; default budget of 100/hour.

(def ^:private default-consolidation-budget
  "Default consolidations-per-hour-per-target-type allowed when no
   per-target-type override has been set."
  100)

(defmulti consolidation-budgets*
  (fn [_state event] (:event/type event)))

(defmethod consolidation-budgets* :default [state _] state)

(defmethod consolidation-budgets* :ontology/consolidation-budget-set
  [state event]
  (assoc state (:target-type event) (:budget event)))

(defn consolidation-budgets
  "Build the budget-config state from a seq of events."
  [initial-state events]
  (reduce consolidation-budgets* initial-state events))

(defreadmodel :ontology consolidation-budgets
  {:events #{:ontology/consolidation-budget-set} :version 1}
  [state event] (consolidation-budgets* state event))

(defn get-consolidation-budget
  "Return the configured hourly budget for a target-type, or the default 100."
  [ctx target-type]
  (or (get (rmp/project ctx :ontology/consolidation-budgets) target-type)
      default-consolidation-budget))

;; =============================================================================
;; C-2b-1 — Re-index config read-model
;; =============================================================================
;;
;; Global re-index configuration (not per-target-type). Drives the
;; hybrid threshold-OR-timer trigger in the re-index processor.
;; Defaults: 10 events, 5 minutes.

(def ^:private default-reindex-config
  {:reindex-threshold-events 10
   :reindex-timer-minutes 5})

(defmulti reindex-config*
  (fn [_state event] (:event/type event)))

(defmethod reindex-config* :default [state _] state)

(defmethod reindex-config* :ontology/reindex-config-set
  [_state event]
  {:reindex-threshold-events (:reindex-threshold-events event)
   :reindex-timer-minutes (:reindex-timer-minutes event)})

(defn reindex-config
  "Build the re-index config state from a seq of events."
  [initial-state events]
  (reduce reindex-config* initial-state events))

(defreadmodel :ontology reindex-config
  {:events #{:ontology/reindex-config-set} :version 1}
  [state event] (reindex-config* state event))

(defn get-reindex-config
  "Return the current re-index config (merge of defaults + any
   :ontology/reindex-config-set event)."
  [ctx]
  (merge default-reindex-config
         (rmp/project ctx :ontology/reindex-config)))

;; =============================================================================
;; C-2b-1 — Re-index state read-model
;; =============================================================================
;;
;; Tracks per-rebuild-cycle state:
;;   :events-since-last-rebuild — incremented on each :ontology/*-description-updated
;;   :last-rebuild-timestamp — ISO string, set when :colbert/index-created lands
;;   :index-built? — false until first :colbert/index-created
;;
;; The re-index processor reads this to decide threshold-or-timer trigger
;; firing. The :colbert/index-created event resets the counter and updates
;; the timestamp.

(def ^:private initial-reindex-state
  {:events-since-last-rebuild 0
   :last-rebuild-timestamp nil
   :index-built? false})

(defmulti reindex-state*
  (fn [_state event] (:event/type event)))

(defmethod reindex-state* :default [state _] state)

(defmethod reindex-state* :ontology/node-type-description-updated [state _event]
  (update state :events-since-last-rebuild (fnil inc 0)))

(defmethod reindex-state* :ontology/node-instance-description-updated [state _event]
  (update state :events-since-last-rebuild (fnil inc 0)))

(defmethod reindex-state* :ontology/tree-description-updated [state _event]
  (update state :events-since-last-rebuild (fnil inc 0)))

(defmethod reindex-state* :colbert/index-created [state event]
  ;; Only rebuilds of the ontology-descriptions index reset our state.
  ;; Other indexes (tree-profiles, concepts) don't affect us.
  (if (= "ontology-descriptions" (:index-name event))
    (assoc state
           :events-since-last-rebuild 0
           :last-rebuild-timestamp (str (or (:event/timestamp event)
                                            (java.time.Instant/now)))
           :index-built? true)
    state))

(defn reindex-state
  "Build the re-index state from a seq of events."
  [initial-state events]
  (reduce reindex-state* (or initial-state initial-reindex-state) events))

(defreadmodel :ontology reindex-state
  {:events #{:ontology/node-type-description-updated
             :ontology/node-instance-description-updated
             :ontology/tree-description-updated
             :colbert/index-created}
   :version 1}
  [state event] (reindex-state* state event))

(defn get-reindex-state
  "Return the current re-index state — {:events-since-last-rebuild N
   :last-rebuild-timestamp ISO-string :index-built? bool}."
  [ctx]
  (merge initial-reindex-state
         (rmp/project ctx :ontology/reindex-state)))

;; =============================================================================
;; C-2a-3c — Recent consolidations counter read-model
;; =============================================================================
;;
;; Tracks the timestamps of recent :*-description-updated events per
;; target-type. The budget gate counts entries within the last hour
;; window. Per-target-type granularity (not per-target-id) so a single
;; runaway target can't exhaust the budget for unrelated targets within
;; the same target-type — though in practice a single runaway target
;; WOULD trigger budget cap and stop until the hour rolls.

(defmulti recent-consolidations*
  (fn [_state event] (:event/type event)))

(defmethod recent-consolidations* :default [state _] state)

(defn- record-consolidation-timestamp [state event]
  (let [target-type (:target-type event)
        ts (or (some-> event :event/timestamp str) (str (java.time.Instant/now)))]
    (update state target-type (fnil conj []) ts)))

(defmethod recent-consolidations* :ontology/node-type-description-updated [state event]
  (record-consolidation-timestamp state event))
(defmethod recent-consolidations* :ontology/node-instance-description-updated [state event]
  (record-consolidation-timestamp state event))
(defmethod recent-consolidations* :ontology/tree-description-updated [state event]
  (record-consolidation-timestamp state event))

(defn recent-consolidations
  "Build the recent-consolidations state from a seq of events."
  [initial-state events]
  (reduce recent-consolidations* initial-state events))

(defreadmodel :ontology recent-consolidations
  {:events #{:ontology/node-type-description-updated
             :ontology/node-instance-description-updated
             :ontology/tree-description-updated}
   :version 1}
  [state event] (recent-consolidations* state event))

(defn- ts->instant [^String s]
  (try (java.time.Instant/parse s)
       (catch Exception _
         (try (.toInstant (java.time.OffsetDateTime/parse s))
              (catch Exception _ nil)))))

(defn get-recent-consolidation-count
  "Return how many :*-description-updated events have fired for the
   given target-type in the rolling last-hour window. Used by the
   consolidator's budget gate."
  [ctx target-type]
  (let [now (java.time.Instant/now)
        cutoff (.minusSeconds now 3600)
        all (get (rmp/project ctx :ontology/recent-consolidations) target-type [])]
    (->> all
         (keep ts->instant)
         (filter #(.isAfter ^java.time.Instant % cutoff))
         count)))

;; =============================================================================
;; C-2a-3a — Consolidation delta-counter read-model
;; =============================================================================
;;
;; Tracks per-(target-type, target-id):
;;   :delta — events since last :ontology/consolidation-requested (drives
;;            the threshold-tracking processor's fire decision)
;;   :total — lifetime count of source events for this target (used to
;;            derive the deterministic "crossing-number" that CAS-guards
;;            the consolidation-requested append for exactly-once
;;            semantics across concurrent processor handlers)
;;
;; Four event types project:
;;   :sheet/node-execution-completed     → increments :delta + :total for
;;                                          [:node-type kw] AND
;;                                          [:node-instance [sheet node]]
;;   :sheet/rlm-tree-execution-completed → increments :delta + :total for
;;                                          [:tree-fingerprint fp]
;;   :ontology/task-classified           → increments :delta + :total for
;;                                          [:tree-class assigned-tree-id]
;;                                          (C-Loop-1: drives the Living
;;                                          Description loop at the
;;                                          classifier's substrate)
;;   :ontology/consolidation-requested   → resets :delta to 0 (:total
;;                                          continues climbing)

(defn- bump-counter
  "Increment both :delta and :total at the given target path."
  [state path]
  (-> state
      (update-in (conj path :delta) (fnil inc 0))
      (update-in (conj path :total) (fnil inc 0))))

(defmulti consolidation-delta-counters*
  (fn [_state event] (:event/type event)))

(defmethod consolidation-delta-counters* :default [state _] state)

(defmethod consolidation-delta-counters* :sheet/node-execution-completed
  [state event]
  (let [node-type (:node-type event)
        sheet-id  (:sheet-id event)
        node-id   (:node-id event)]
    (cond-> state
      (some? node-type)
      (bump-counter [:node-type node-type])

      (and (some? sheet-id) (some? node-id))
      (bump-counter [:node-instance [sheet-id node-id]]))))

(defmethod consolidation-delta-counters* :sheet/rlm-tree-execution-completed
  [state event]
  (if-let [fp (:tree-fingerprint event)]
    (bump-counter state [:tree-fingerprint fp])
    state))

(defmethod consolidation-delta-counters* :ontology/task-classified
  [state event]
  (if-let [tree-class-id (:assigned-tree-id event)]
    (bump-counter state [:tree-class tree-class-id])
    state))

(defmethod consolidation-delta-counters* :ontology/consolidation-requested
  [state event]
  (let [target-type (:target-type event)
        target-id   (:target-id event)]
    (assoc-in state [target-type target-id :delta] 0)))

(defn consolidation-delta-counters
  "Build the delta-counter state from a seq of events."
  [initial-state events]
  (reduce consolidation-delta-counters* initial-state events))

(defreadmodel :ontology consolidation-delta-counters
  {:events #{:sheet/node-execution-completed
             :sheet/rlm-tree-execution-completed
             :ontology/task-classified
             :ontology/consolidation-requested}
   :version 2}
  [state event] (consolidation-delta-counters* state event))

(defn get-consolidation-delta
  "Return the current delta-counter (events-since-last-consolidation)
   for the (target-type, target-id) target. Returns 0 when no events
   have ticked the counter."
  [ctx target-type target-id]
  (or (get-in (rmp/project ctx :ontology/consolidation-delta-counters)
              [target-type target-id :delta])
      0))

(defn get-consolidation-total
  "Return the lifetime total count of source events for the
   (target-type, target-id) target. Used by the CAS guard on
   consolidation-requested emissions to derive the crossing-number
   that enforces exactly-once-per-threshold-crossing across
   concurrent processor handlers."
  [ctx target-type target-id]
  (or (get-in (rmp/project ctx :ontology/consolidation-delta-counters)
              [target-type target-id :total])
      0))

;; =============================================================================
;; EL-4 (ADR 0015) — tree-class judge-averages STANDING read-model
;; =============================================================================
;;
;; The consolidator computes per-tree-class judge-averages on demand by
;; scanning the event store (consolidator.clj tree-class-aggregate-metrics),
;; but that private scan is NOT queryable at harvest time. This standing
;; read-model projects the same signal so the harvest gate can read a
;; per-[:tree-class id] per-judge running mean cheaply.
;;
;; It does the sheet -> tree-class JOIN in the reducer by accumulating two
;; order-independent maps:
;;   :sheet->class  {source-sheet-id -> assigned-tree-id}   (task-classified)
;;   :sheet-judge   {sheet-id -> {judge-name -> {:sum :count}}}  (score-emitted)
;; The per-class projection is computed by the accessor, joining the two.
;; This is order-independent: a score seen before its classification (or
;; after) both land correctly, exactly as the aggregate's post-hoc scan does.
;;
;; PARITY ORACLE (el4-harvest-test): the projected per-class mean EQUALS
;; consolidator's tree-class-aggregate-metrics :judge-averages for the same
;; event stream.

(defmulti tree-class-judge-averages*
  (fn [_state event] (:event/type event)))

(defmethod tree-class-judge-averages* :default [state _] state)

(defmethod tree-class-judge-averages* :ontology/task-classified
  [state event]
  (if-let [class-id (:assigned-tree-id event)]
    (-> state
        ;; :sheet->class stays keyed on the bare (possibly shared/static)
        ;; sheet-id — get-tree-class-for-sheet (CV-2's post-emit enrichment
        ;; consumer) relies on this "most recent classification for this
        ;; sheet" semantics and has no per-occurrence tick-id to join on.
        (assoc-in [:sheet->class (:source-sheet-id event)] class-id)
        ;; SJ-1: :occurrence->class is keyed on [sheet-id tick-id] — a
        ;; per-OCCURRENCE identity, unlike :sheet->class above. A static
        ;; task-shape's sheet-id is shared across every turn, so a bare
        ;; sheet-id key silently overwrites earlier occurrences' class
        ;; assignment whenever the same sheet-id is later reclassified to a
        ;; sibling class — corrupting score attribution for every occurrence,
        ;; not just the most recent one. tick-id is the per-turn identity
        ;; already used this way by the consolidator (gather-recent-tree-
        ;; class-events joins judge-scores by (sheet-id, tick-id)).
        (assoc-in [:occurrence->class [(:source-sheet-id event) (:source-tick-id event)]] class-id))
    state))

(defmethod tree-class-judge-averages* :judge/score-emitted
  [state event]
  (let [{:keys [sheet-id tick-id judge-name score]} event]
    (if (and sheet-id tick-id judge-name (number? score))
      (-> state
          (update-in [:sheet-judge [sheet-id tick-id] judge-name :sum] (fnil + 0.0) score)
          (update-in [:sheet-judge [sheet-id tick-id] judge-name :count] (fnil inc 0)))
      state)))

(defn tree-class-judge-averages-projection
  "Join the two accumulated maps into {class-id -> {judge-name -> {:sum :count}}}.
   SJ-1: joined by [sheet-id tick-id] OCCURRENCE identity (via :occurrence->class),
   not bare sheet-id — a static task-shape's sheet-id is shared across every
   turn, so a bare-sheet-id join would misattribute every occurrence's score
   onto whichever class the sheet was MOST RECENTLY (re)classified to. A score
   whose (sheet-id, tick-id) has no matching classification yet is excluded."
  [state]
  (let [{:keys [occurrence->class sheet-judge]} state]
    (reduce-kv
      (fn [acc occurrence-key judges]
        (if-let [class-id (get occurrence->class occurrence-key)]
          (reduce-kv
            (fn [a judge-name {:keys [sum count]}]
              (-> a
                  (update-in [class-id judge-name :sum] (fnil + 0.0) (or sum 0.0))
                  (update-in [class-id judge-name :count] (fnil + 0) (or count 0))))
            acc judges)
          acc))
      {} sheet-judge)))

(defreadmodel :ontology tree-class-judge-averages
  {:events #{:judge/score-emitted :ontology/task-classified}
   :version 1}
  [state event] (tree-class-judge-averages* state event))

(defn get-tree-class-for-sheet
  "CV-2 (ADR 0017 decision 3): return the :tree-class id assigned to
   `source-sheet-id`, or nil when the sheet was never classified.

   Reuses the tree-class-judge-averages read-model's :sheet->class map,
   which the :ontology/task-classified reducer populates UNCONDITIONALLY
   (independent of any judge scores) — exactly the sheet->class join the
   EL-4 read-model already performs. The post-emit enrichment processor
   uses this to route an emitted tree's worked-DSL onto the class the task
   was assigned to."
  [ctx source-sheet-id]
  (get-in (rmp/project ctx :ontology/tree-class-judge-averages)
          [:sheet->class source-sheet-id]))

(defn get-tree-class-judge-averages
  "EL-4: return {judge-name -> mean-score} across this tree-class's lifetime,
   or nil when no scores exist for the class. Parity target: the
   consolidator's tree-class-aggregate-metrics :judge-averages."
  [ctx tree-class-id]
  (let [state (rmp/project ctx :ontology/tree-class-judge-averages)
        by-class (tree-class-judge-averages-projection state)]
    (when-let [judges (get by-class tree-class-id)]
      (not-empty
        (into {}
              (map (fn [[judge-name {:keys [sum count]}]]
                     [judge-name (/ sum (double count))]))
              judges)))))

;; =============================================================================
;; Node Experiences Projection
;; =============================================================================
;; Aggregates patterns by node type across all nodes

(defmulti node-experiences*
  "Apply event to node experiences read model.
   State: {node-type -> {pattern-type -> {:effective [...] :ineffective [...]}}}
   Aggregates across all nodes of the same type."
  (fn [_state event] (:event/type event)))

(defmethod node-experiences* :ontology/node-pattern-learned
  [state event]
  (let [node-type (:node-type event)
        pattern-type (:pattern-type event)
        category (if (:effective? event) :effective :ineffective)]
    (update-in state [node-type pattern-type category]
               (fnil conj [])
               {:pattern (:pattern-description event)
                :metrics (:metrics event)
                :evidence-count (count (:evidence-trace-ids event))
                :node-id (:node-id event)
                :sheet-id (:sheet-id event)
                :learned-at (str (:learned-at event))})))

(defmethod node-experiences* :default [state _] state)

(defn node-experiences
  "Build node experiences from events (aggregated by node-type)."
  [initial-state events]
  (reduce node-experiences* initial-state events))

(defreadmodel :ontology node-experiences
  {:events node-learning-events, :version 1}
  [state event] (node-experiences* state event))

;; =============================================================================
;; Query Helpers
;; =============================================================================

(defn get-concepts
  "Get all concepts, optionally filtered by scope and/or ontology-id.

   Options:
     :scope        - Filter by concept scope
     :broader-uri  - Filter by concepts with this URI in their broader set
     :ontology-id  - Filter by single ontology-id (S02 scoping)
     :ontology-ids - Filter by multiple ontology-ids (returns union, S02 scoping)

   S02: when an :ontology-id or :ontology-ids is passed, the section-keyed
   :ontology/concepts-by-section projection is consulted instead of the
   URI-keyed projection. This defeats the silent-collision failure mode
   where two sections minting the same URI would have ONE silently
   overwrite the other in the URI-keyed projection. Without scoping
   (no :ontology-id / :ontology-ids), today's URI-keyed projection
   behavior is preserved — back-compat for single-tenant consumers."
  [ctx & [{:keys [scope broader-uri ontology-id ontology-ids]}]]
  (let [;; SWEEP-4 union — main's string->namespace-UUID coercion (its fixed
        ;; behavioral/tree-class ontology ids arrive as strings) folded onto
        ;; OUR section-scoped, collision-safe read path.
        normalize-id #(if (string? %)
                        (java.util.UUID/nameUUIDFromBytes (.getBytes ^String % "UTF-8"))
                        %)
        ont-id-set (cond
                     ontology-ids (set (map normalize-id ontology-ids))
                     ontology-id #{(normalize-id ontology-id)}
                     :else nil)
        all-concepts (if ont-id-set
                       ;; Scoped: union the per-section maps' values so
                       ;; collision-bearing URIs surface both copies.
                       (mapcat vals
                               (vals (select-keys
                                      (rmp/project ctx :ontology/concepts-by-section)
                                      ont-id-set)))
                       ;; Unscoped: today's URI-keyed projection
                       (vals (rmp/project ctx :ontology/concepts)))]
    (cond->> all-concepts
      scope (filter #(= scope (:scope %)))
      broader-uri (filter #(contains? (:broader %) broader-uri)))))

(defn get-ontology [ctx ontology-id]
  (get (rmp/project ctx :ontology/ontologies) ontology-id))

(defn list-ontologies [ctx]
  (->> (rmp/project ctx :ontology/ontologies)
       vals
       (sort-by (juxt :created-at :ontology-id))
       vec))

(defn ontology-exists? [ctx ontology-id]
  (boolean (get-ontology ctx ontology-id)))

(defn- concept-locations*
  [state event]
  (if (= :ontology/concept-created (:event/type event))
    (assoc state (:concept-id event) [(:ontology-id event) (:uri event)])
    state))

(defreadmodel :ontology concept-locations
  {:events #{:ontology/concept-created}, :version 1}
  [state event] (concept-locations* state event))

(defn get-concept-by-uri
  "Get a single concept by URI.

   S02: accepts an optional `opts` map with `:ontology-id` or
   `:ontology-ids` for section-scoped lookup (collision-safe via the
   section-keyed projection). SWEEP-4 union: ALSO accepts main's
   positional scoped form `(ctx ontology-id uri)` — the DET-era callers
   (consolidator, evolutionary builder) use it; a string ontology-id is
   coerced to its namespace UUID. Both scoped forms resolve through OUR
   O(1) `:ontology/concepts-by-section` lookup (never an O(n) scan).
   The unscoped 2-arity preserves the URI-keyed last-writer-wins
   behavior for single-tenant callers."
  ([ctx uri]
   ;; SWEEP-4 (DET-120 contract): the unscoped lookup must NOT guess when
   ;; the URI exists in more than one ontology. Fast path: the bare-key hit;
   ;; ambiguity only exists when a collision migrated a copy to a composite
   ;; [ontology-id uri] key, so scan only on that (rare) condition.
   (let [state (rmp/project ctx :ontology/concepts)
         direct (get state uri)]
     (when direct
       (let [others (filter (fn [[k c]] (and (vector? k) (= uri (:uri c)))) state)]
         (when (empty? others) direct)))))
  ([ctx a b]
   (if (map? b)
     ;; our S02 opts form: (ctx uri {:ontology-id .. | :ontology-ids ..})
     (let [{:keys [ontology-id ontology-ids]} b
           uri a]
       (cond
         ontology-id
         (get-in (rmp/project ctx :ontology/concepts-by-section)
                 [ontology-id uri])

         (seq ontology-ids)
         (some (fn [oid]
                 (get-in (rmp/project ctx :ontology/concepts-by-section)
                         [oid uri]))
               ontology-ids)

         :else
         (get (rmp/project ctx :ontology/concepts) uri)))
     ;; main's positional form: (ctx ontology-id uri)
     (let [oid (if (string? a)
                 (java.util.UUID/nameUUIDFromBytes (.getBytes ^String a "UTF-8"))
                 a)]
       (get-in (rmp/project ctx :ontology/concepts-by-section) [oid b])))))

(defn get-concept-by-id
  "Resolve a concept ID through its compact location projection, then read the
   authoritative section projection directly. An ontology-id mismatch returns
   nil. This avoids materializing every concept or projecting the blocking
   index on each lifecycle command."
  [ctx ontology-id concept-id]
  (let [[located-ontology-id uri]
        (get (rmp/project ctx :ontology/concept-locations) concept-id)]
    (when (= ontology-id located-ontology-id)
      (get-in (rmp/project ctx :ontology/concepts-by-section)
              [ontology-id uri]))))

(defn concepts-by-uris-from-section
  "TP1-S2b — the PURE core of `get-concepts-by-uris`: point-lookup `{uri concept}`
   for a SET of URIs against an ALREADY-MATERIALIZED section map
   (`{ontology-id {uri concept}}`) — the `:ontology/concepts-by-section` PROJECTION
   OR the THREADED per-window landed-concepts view `resolve-then-commit!` folds
   forward. No projection read, so a caller inside the reconcile window reduce reads
   the threaded view at O(|uris|) instead of re-projecting the growing section map
   every window (the O(n^2) per-window FLOOR TP1-S2 left). Because the threaded view
   is byte-identical to the projection at every window, the result is byte-identical
   to `get-concepts-by-uris` — only the read cost changes."
  [by-section ontology-id uris]
  (let [section (get by-section ontology-id)]
    (persistent!
     (reduce (fn [m u]
               (if-let [c (get section u)]
                 (assoc! m u c)
                 m))
             (transient {})
             uris))))

(defn get-concepts-by-uris
  "TP1-S2 (occurrence-merge FLOOR delta-scope) — point-lookup the concepts for a
   SET of URIs within one ontology, via a SINGLE section-map read + O(|uris|)
   point lookups — NOT a whole-graph `mapcat vals` materialization + filter.

   Returns `{uri concept}` for exactly the URIs in `uris` that exist in ontology
   `ontology-id`. The returned concepts are the SAME section-keyed maps
   `get-concepts {:ontology-id ontology-id}` returns (S02 collision-safe
   `:ontology/concepts-by-section` projection is consulted), so the result is
   byte-identical to filtering the whole-graph read to `uris` — only the COST
   changes: O(touched) point lookups instead of O(graph) materialization."
  [ctx ontology-id uris]
  (concepts-by-uris-from-section
   (rmp/project ctx :ontology/concepts-by-section) ontology-id uris))

(defn get-tree-profile
  "Get profile for a specific tree."
  [ctx tree-id]
  (get (rmp/project ctx :ontology/tree-profiles {:tags #{[:tree tree-id]}}) tree-id))

(defn get-all-tree-profiles
  "Get all tree profiles."
  [ctx]
  (rmp/project ctx :ontology/tree-profiles))

(defn get-node-type-learnings
  "Get aggregated learnings for a specific node type."
  [ctx node-type]
  (get (rmp/project ctx :ontology/node-experiences {:tags #{[:node-type node-type]}}) node-type))

(defn get-all-node-learnings
  "Get all node learnings aggregated by type."
  [ctx]
  (rmp/project ctx :ontology/node-experiences))

(defn find-trees-by-problem
  "Find trees that solve a specific problem type."
  [ctx problem-uri]
  (let [profiles (get-all-tree-profiles ctx)]
    (->> profiles
         vals
         (filter (fn [p]
                   (some #(= problem-uri (:problem-uri %)) (:solves p)))))))

(defn find-trees-with-weakness
  "Find trees that have a specific weakness."
  [ctx failure-uri]
  (let [profiles (get-all-tree-profiles ctx)]
    (->> profiles
         vals
         (filter (fn [p]
                   (some #(= failure-uri (:failure %)) (:weaknesses p)))))))

(defn get-narrower-concepts
  "Get all concepts that are narrower than the given URI.

   S02: accepts an optional `opts` map with `:ontology-id` or
   `:ontology-ids`. When scoped, consults the section-keyed projection
   so URI collisions resolve correctly; the unscoped 2-arity preserves
   today's URI-keyed behavior (back-compat)."
  ([ctx uri]
   (get-in (rmp/project ctx :ontology/concepts) [uri :narrower] #{}))
  ([ctx uri {:keys [ontology-id ontology-ids]}]
   (cond
     ontology-id
     (get-in (rmp/project ctx :ontology/concepts-by-section)
             [ontology-id uri :narrower] #{})

     (seq ontology-ids)
     (reduce (fn [acc oid]
               (into acc
                     (get-in (rmp/project ctx :ontology/concepts-by-section)
                             [oid uri :narrower] #{})))
             #{} ontology-ids)

     :else
     (get-in (rmp/project ctx :ontology/concepts) [uri :narrower] #{}))))

(defn get-broader-concepts
  "Get all concepts that are broader than the given URI.

   S02: accepts an optional `opts` map with `:ontology-id` or
   `:ontology-ids`. When scoped, consults the section-keyed projection."
  ([ctx uri]
   (get-in (rmp/project ctx :ontology/concepts) [uri :broader] #{}))
  ([ctx uri {:keys [ontology-id ontology-ids]}]
   (cond
     ontology-id
     (get-in (rmp/project ctx :ontology/concepts-by-section)
             [ontology-id uri :broader] #{})

     (seq ontology-ids)
     (reduce (fn [acc oid]
               (into acc
                     (get-in (rmp/project ctx :ontology/concepts-by-section)
                             [oid uri :broader] #{})))
             #{} ontology-ids)

     :else
     (get-in (rmp/project ctx :ontology/concepts) [uri :broader] #{}))))

;; =============================================================================
;; Statistics
;; =============================================================================

(defn concept-statistics
  "Get statistics about the concept graph.

   S02: accepts an optional `opts` map with `:ontology-id` or
   `:ontology-ids`. When scoped, statistics reflect only the requested
   sections (so URI collisions across sections aren't undercounted by
   the URI-keyed projection's last-writer-wins shape); the unscoped
   1-arity preserves today's behavior."
  ([ctx]
   (let [concept-graph (rmp/project ctx :ontology/concepts)
         by-scope (group-by :scope (vals concept-graph))]
     {:total-concepts (count concept-graph)
      :by-scope (into {} (map (fn [[k v]] [k (count v)]) by-scope))
      :with-indicators (count (filter #(seq (:indicators %)) (vals concept-graph)))}))
  ([ctx {:keys [ontology-id ontology-ids]}]
   (let [by-section (rmp/project ctx :ontology/concepts-by-section)
         scope-set (cond
                     ontology-ids (set ontology-ids)
                     ontology-id #{ontology-id}
                     :else nil)
         concepts (if scope-set
                    (mapcat vals (vals (select-keys by-section scope-set)))
                    ;; No scope passed → equivalent to URI-keyed projection
                    (vals (rmp/project ctx :ontology/concepts)))
         by-scope (group-by :scope concepts)]
     {:total-concepts (count concepts)
      :by-scope (into {} (map (fn [[k v]] [k (count v)]) by-scope))
      :with-indicators (count (filter #(seq (:indicators %)) concepts))})))

(defn tree-profile-statistics
  "Get statistics about tree profiles."
  [ctx]
  (let [profiles (get-all-tree-profiles ctx)]
    {:total-profiles (count profiles)
     :with-strengths (count (filter #(seq (:strengths %)) (vals profiles)))
     :with-weaknesses (count (filter #(seq (:weaknesses %)) (vals profiles)))
     :with-problem-mappings (count (filter #(seq (:solves %)) (vals profiles)))}))

(defn node-learning-statistics
  "Get statistics about node learning."
  [ctx]
  (let [learnings (get-all-node-learnings ctx)]
    {:node-types-with-learnings (count learnings)
     :by-node-type (into {}
                         (for [[node-type patterns] learnings]
                           [node-type
                            {:pattern-types (count patterns)
                             :total-patterns (reduce + 0
                                                     (for [[_ {:keys [effective ineffective]}] patterns]
                                                       (+ (count effective) (count ineffective))))}]))}))

;; =============================================================================
;; Embedding Projections (Phase 4)
;; =============================================================================

(def embedding-events
  "Events that affect embedding read models"
  #{:ontology/concept-embedded
    :ontology/tree-profile-embedded
    :ontology/evaluation-embedded
    :ontology/embedding-model-configured})

(defmulti concept-embeddings*
  "Apply event to concept embeddings read model.
   State: {uri -> {:embedding [...] :text-embedded ... :model-id ...}}"
  (fn [_state event] (:event/type event)))

(defmethod concept-embeddings* :ontology/concept-embedded
  [state event]
  ;; v3 event store flattens body fields to top level
  (let [{:keys [uri concept-id embedding text-embedded field-source model-id embedded-at ontology-id]} event]
    (assoc state uri
           {:uri uri
            :concept-id concept-id
            :ontology-id ontology-id
            :embedding embedding
            :text-embedded text-embedded
            :field-source field-source
            :model-id model-id
            :embedded-at (str embedded-at)})))

(defmethod concept-embeddings* :default [state _] state)

(defn concept-embeddings
  "Build concept embeddings from events."
  [initial-state events]
  (reduce concept-embeddings* initial-state events))

(defreadmodel :ontology concept-embeddings
  {:events #{:ontology/concept-embedded}, :version 1}
  [state event] (concept-embeddings* state event))

(defmulti tree-profile-embeddings*
  "Apply event to tree profile embeddings read model.
   State: {tree-id -> {:embedding [...] :text-embedded ...}}"
  (fn [_state event] (:event/type event)))

(defmethod tree-profile-embeddings* :ontology/tree-profile-embedded
  [state event]
  (assoc state (:tree-id event)
         {:tree-id (:tree-id event)
          :embedding (:embedding event)
          :text-embedded (:text-embedded event)
          :model-id (:model-id event)
          :embedded-at (str (:embedded-at event))}))

(defmethod tree-profile-embeddings* :default [state _] state)

(defn tree-profile-embeddings
  "Build tree profile embeddings from events."
  [initial-state events]
  (reduce tree-profile-embeddings* initial-state events))

(defreadmodel :ontology tree-profile-embeddings
  {:events #{:ontology/tree-profile-embedded}, :version 1}
  [state event] (tree-profile-embeddings* state event))

(defmulti embedding-config*
  "Apply event to embedding config read model.
   State: {scope -> {:model-id ... :dimensions ...}}"
  (fn [_state event] (:event/type event)))

(defmethod embedding-config* :ontology/embedding-model-configured
  [state event]
  (assoc state (:scope event)
         {:model-id (:model-id event)
          :dimensions (:dimensions event)
          :configured-at (str (:configured-at event))}))

(defmethod embedding-config* :default [state _] state)

(defn embedding-config
  "Build embedding configuration from events."
  [initial-state events]
  (reduce embedding-config* initial-state events))

(defreadmodel :ontology embedding-config
  {:events #{:ontology/embedding-model-configured}, :version 1}
  [state event] (embedding-config* state event))

;; =============================================================================
;; Embedding Query Helpers
;; =============================================================================

(defn get-concept-embedding
  "Get embedding for a specific concept by URI."
  [ctx uri]
  (get (rmp/project ctx :ontology/concept-embeddings {:tags #{[:uri uri]}}) uri))

(defn get-all-concept-embeddings
  "Get all concept embeddings, optionally filtered by scope and/or ontology-id.

   Options:
     :scope       - Filter by concept scope
     :ontology-id - Filter by single ontology-id
     :ontology-ids - Filter by multiple ontology-ids (returns union)"
  [ctx & [{:keys [scope ontology-id ontology-ids]}]]
  (let [all-embeddings (if scope
                         (rmp/project ctx :ontology/concept-embeddings {:tags #{[:scope scope]}})
                         (rmp/project ctx :ontology/concept-embeddings))
        ont-id-set (cond
                     ontology-ids (set ontology-ids)
                     ontology-id #{ontology-id}
                     :else nil)]
    (if ont-id-set
      (into {} (filter #(contains? ont-id-set (:ontology-id (val %))) all-embeddings))
      all-embeddings)))

(defn get-tree-profile-embedding
  "Get embedding for a specific tree profile."
  [ctx tree-id]
  (get (rmp/project ctx :ontology/tree-profile-embeddings {:tags #{[:tree tree-id]}}) tree-id))

(defn get-all-tree-profile-embeddings
  "Get all tree profile embeddings."
  [ctx]
  (rmp/project ctx :ontology/tree-profile-embeddings))

(defn get-embedding-config
  "Get embedding model configuration for a scope."
  [ctx scope]
  (get (rmp/project ctx :ontology/embedding-config {:tags #{[:scope scope]}}) scope))

(defn embedding-statistics
  "Get statistics about embeddings."
  [ctx]
  (let [embeddings (rmp/project ctx :ontology/concept-embeddings)
        profile-embs (rmp/project ctx :ontology/tree-profile-embeddings)
        configs (rmp/project ctx :ontology/embedding-config)]
    {:concept-embeddings-count (count embeddings)
     :tree-profile-embeddings-count (count profile-embs)
     :configured-scopes (keys configs)
     :by-model (frequencies (map :model-id (vals embeddings)))}))

;; =============================================================================
;; Ontology-ColBERT Index Mapping (Phase 7 Evolutionary Integration)
;; =============================================================================

(def ontology-colbert-events
  "Events that track ontology-to-ColBERT index mappings."
  #{:evolutionary/colbert-indexed
    :evolutionary/colbert-index-updated})

(defn- ontology-colbert-indexes*
  "Reducer for ontology-colbert-indexes read model.
   Tracks which ColBERT index is associated with each ontology.

   NB: events arrive with :event/type and their body flattened to the top level
   (v3 event store), exactly like every other read model here — NOT as a nested
   {:type :body}. Reading :type/:body meant this projection never fired."
  [state event]
  (case (:event/type event)
    :evolutionary/colbert-indexed
    (assoc state (:ontology-id event)
           {:colbert-index-id (:index-id event)
            :index-name (:index-name event)
            :colbert-fields (vec (:colbert-fields event))
            :document-count (:document-count event)
            :indexed-at (:indexed-at event)})

    :evolutionary/colbert-index-updated
    (update state (:ontology-id event) merge
            {:colbert-index-id (:index-id event)
             :updated-at (:updated-at event)})

    ;; Pass through unchanged
    state))

(defreadmodel :ontology ontology-colbert-indexes
  {:events ontology-colbert-events :version 1}
  [state event] (ontology-colbert-indexes* state event))

;; =============================================================================
;; Ontology-ColBERT Query Helpers
;; =============================================================================

(defn get-colbert-index-for-ontology
  "Get the ColBERT index-id and metadata associated with an ontology.

   Returns nil if no ColBERT index exists for this ontology."
  [ctx ontology-id]
  (get (rmp/project ctx :ontology/ontology-colbert-indexes
                    {:tags #{[:ontology ontology-id]}})
       ontology-id))

(defn list-ontology-colbert-indexes
  "List all ontology-to-ColBERT index mappings."
  [ctx]
  (rmp/project ctx :ontology/ontology-colbert-indexes))

;; =============================================================================
;; Ontology-Embedding State (Phase 8 Evolutionary Integration - RRF Support)
;; =============================================================================

(def ontology-embedding-events
  "Events that track ontology embedding state."
  #{:evolutionary/concepts-embedded
    :evolutionary/concepts-embedding-updated})

(defn- ontology-embedding-state*
  "Reducer for ontology-embedding-state read model.
   Tracks which concepts have been embedded for each ontology."
  [state {:keys [type body]}]
  (case type
    :evolutionary/concepts-embedded
    (assoc state (:ontology-id body)
           {:embedded? true
            :build-id (:build-id body)
            :embedded-count (:embedded-count body)
            :embedding-fields (vec (:embedding-fields body))
            :model-id (:model-id body)
            :embedded-at (:embedded-at body)})

    :evolutionary/concepts-embedding-updated
    (update state (:ontology-id body)
            (fn [existing]
              (merge existing
                     {:embedded? true
                      :embedded-count (:total-embedded-count body)
                      :embedding-fields (vec (:embedding-fields body))
                      :updated-at (:updated-at body)})))

    ;; Pass through unchanged
    state))

(defreadmodel :ontology ontology-embedding-state
  {:events ontology-embedding-events :version 1}
  [state event] (ontology-embedding-state* state event))

;; =============================================================================
;; Ontology-Embedding Query Helpers
;; =============================================================================

(defn get-embedding-state-for-ontology
  "Get the embedding state for an ontology.

   Returns nil if no embeddings exist for this ontology.
   Returns map with:
     {:embedded? true
      :embedded-count N
      :embedding-fields [:label :description ...]
      :model-id \"...\"
      :embedded-at \"...\"}"
  [ctx ontology-id]
  (get (rmp/project ctx :ontology/ontology-embedding-state
                    {:tags #{[:ontology ontology-id]}})
       ontology-id))

(defn ontology-has-embeddings?
  "Check if an ontology has been embedded (ready for RRF search)."
  [ctx ontology-id]
  (boolean (:embedded? (get-embedding-state-for-ontology ctx ontology-id))))

(defn list-ontology-embedding-states
  "List all ontology embedding states."
  [ctx]
  (rmp/project ctx :ontology/ontology-embedding-state))

(defn get-embedded-ontologies
  "Get all ontology-ids that have embeddings."
  [ctx]
  (->> (list-ontology-embedding-states ctx)
       (filter (fn [[_id state]] (:embedded? state)))
       (map first)
       set))

;; =============================================================================
;; Learned Rules Projection (Self-Learning)
;; =============================================================================
;; Builds per-tree extracted rules from successful episodes

(def learned-rule-events
  "Events that affect the learned-rules read model"
  #{:ontology/learned-rule-extracted})

(defmulti learned-rules*
  "Apply event to learned rules read model.
   State: {tree-id -> [rule ...]}"
  (fn [_state event] (:event/type event)))

(defmethod learned-rules* :ontology/learned-rule-extracted
  [state event]
  (let [tree-id (:tree-id event)
        rule {:rule-id (:rule-id event)
              :condition (get-in event [:rule :condition])
              :action (get-in event [:rule :action])
              :confidence (get-in event [:rule :confidence])
              :success-rate (get-in event [:rule :success-rate])
              :evidence-episodes (vec (get-in event [:rule :evidence-episodes] []))
              :problem-type (:problem-type event)
              :domain-type (:domain-type event)
              :extracted-at (str (:extracted-at event))}]
    (update state tree-id (fnil conj []) rule)))

(defmethod learned-rules* :default [state _] state)

(defn learned-rules
  "Build learned rules from events."
  [initial-state events]
  (reduce learned-rules* initial-state events))

(defreadmodel :ontology learned-rules
  {:events learned-rule-events, :version 1}
  [state event] (learned-rules* state event))

;; =============================================================================
;; Learned Rules Query Helpers
;; =============================================================================

(defn get-tree-rules
  "Get learned rules for a specific tree."
  [ctx tree-id]
  (get (rmp/project ctx :ontology/learned-rules {:tags #{[:tree tree-id]}}) tree-id))

(defn get-all-learned-rules
  "Get all learned rules for all trees."
  [ctx]
  (rmp/project ctx :ontology/learned-rules))

(defn find-rules-by-problem
  "Find rules that were extracted for a specific problem type."
  [ctx problem-type]
  (let [all-rules (get-all-learned-rules ctx)]
    (->> all-rules
         vals
         (apply concat)
         (filter #(= problem-type (:problem-type %)))
         vec)))

(defn find-rules-by-condition
  "Find rules that match given condition criteria.

   conditions: Map of condition key-value pairs to match
   Returns rules where all specified conditions are present in the rule's condition map."
  [ctx conditions]
  (let [all-rules (get-all-learned-rules ctx)]
    (->> all-rules
         vals
         (apply concat)
         (filter (fn [rule]
                   (let [rule-conditions (:condition rule)]
                     (every? (fn [[k v]]
                               (= v (get rule-conditions k)))
                             conditions))))
         vec)))

(defn learned-rules-statistics
  "Get statistics about learned rules."
  [ctx]
  (let [all-rules (get-all-learned-rules ctx)
        all-rules-flat (apply concat (vals all-rules))]
    {:total-rules (count all-rules-flat)
     :trees-with-rules (count all-rules)
     :by-problem-type (frequencies (map :problem-type all-rules-flat))
     :by-domain-type (frequencies (keep :domain-type all-rules-flat))
     :avg-confidence (when (seq all-rules-flat)
                       (/ (reduce + 0 (map :confidence all-rules-flat))
                          (count all-rules-flat)))
     :avg-success-rate (when (seq all-rules-flat)
                         (/ (reduce + 0 (map :success-rate all-rules-flat))
                            (count all-rules-flat)))}))

;; =============================================================================
;; Site Registry Projection (Generic Site Pattern Learning)
;; =============================================================================
;; Builds site registry with trust scores and learned patterns

(def site-registry-events
  "Events that affect site registry read model"
  #{:site/registered
    :site/trust-updated
    :site/pattern-learned})

(defmulti site-registry*
  "Apply event to site registry read model.
   State: {:by-domain {domain -> site}
           :by-trust [domains sorted by trust]
           :patterns {domain -> [patterns]}}"
  (fn [_state event] (:event/type event)))

(defmethod site-registry* :site/registered
  [state event]
  (let [{:keys [site-id domain display-name category discovered-via
                url-pattern requires-headed known-challenges notes registered-at]} event
        site {:site-id site-id
              :domain domain
              :display-name display-name
              :category category
              :discovered-via discovered-via
              :url-pattern url-pattern
              :requires-headed (boolean requires-headed)
              :known-challenges (vec (or known-challenges []))
              :notes notes
              :trust-score 0.5  ;; Initial trust score
              :extraction-count 0
              :registered-at (str registered-at)}]
    (-> state
        (assoc-in [:by-domain domain] site)
        (update :by-trust (fn [domains]
                            (->> (conj (or domains []) domain)
                                 (sort-by (fn [d]
                                            (- (get-in state [:by-domain d :trust-score] 0.5))))
                                 vec))))))

(defmethod site-registry* :site/trust-updated
  [state event]
  (let [{:keys [domain trust-score extraction-count
                last-success-at last-failure-at updated-at]} event]
    (-> state
        (update-in [:by-domain domain] merge
                   {:trust-score trust-score
                    :extraction-count extraction-count
                    :last-success-at last-success-at
                    :last-failure-at last-failure-at})
        ;; Re-sort by-trust list
        (update :by-trust (fn [domains]
                            (->> (or domains [])
                                 (sort-by (fn [d]
                                            (- (get-in state [:by-domain d :trust-score] 0.5))))
                                 vec))))))

(defmethod site-registry* :site/pattern-learned
  [state event]
  (let [{:keys [domain pattern-type pattern-data confidence learned-at]} event
        pattern {:pattern-type pattern-type
                 :pattern-data pattern-data
                 :confidence confidence
                 :learned-at (str learned-at)}]
    (update-in state [:patterns domain] (fnil conj []) pattern)))

(defmethod site-registry* :default [state _] state)

(defn site-registry
  "Build site registry from events."
  [initial-state events]
  (reduce site-registry* initial-state events))

(defreadmodel :site registry
  {:events site-registry-events, :version 1}
  [state event] (site-registry* state event))

;; =============================================================================
;; Site Registry Query Helpers
;; =============================================================================

(defn get-site-by-domain
  "Get a site by its domain."
  [ctx domain]
  (get-in (rmp/project ctx :site/registry) [:by-domain domain]))

(defn get-all-sites
  "Get all registered sites."
  [ctx]
  (vals (get (rmp/project ctx :site/registry) :by-domain {})))

(defn get-trusted-sites
  "Get sites with trust score above threshold, sorted by trust.

   Args:
   - min-trust: Minimum trust score (default 0.5)
   - limit: Maximum sites to return"
  [ctx & [{:keys [min-trust limit] :or {min-trust 0.5}}]]
  (let [state (rmp/project ctx :site/registry)
        all-sites (vals (:by-domain state))
        trusted (->> all-sites
                     (filter #(>= (:trust-score % 0) min-trust))
                     (sort-by :trust-score >))]
    (if limit
      (take limit trusted)
      trusted)))

(defn get-site-patterns
  "Get learned patterns for a site.

   Args:
   - domain: Site domain
   - pattern-type: Optional filter by pattern type"
  [ctx domain & [{:keys [pattern-type]}]]
  (let [patterns (get-in (rmp/project ctx :site/registry) [:patterns domain] [])]
    (if pattern-type
      (filter #(= pattern-type (:pattern-type %)) patterns)
      patterns)))

(defn get-sites-requiring-headed
  "Get sites that require headed browser mode."
  [ctx]
  (->> (get-all-sites ctx)
       (filter :requires-headed)))

(defn site-registry-statistics
  "Get statistics about the site registry."
  [ctx]
  (let [state (rmp/project ctx :site/registry)
        sites (vals (:by-domain state))
        patterns (get state :patterns {})]
    {:total-sites (count sites)
     :by-category (frequencies (map :category sites))
     :by-discovered-via (frequencies (map :discovered-via sites))
     :sites-requiring-headed (count (filter :requires-headed sites))
     :total-patterns (reduce + (map count (vals patterns)))
     :avg-trust-score (when (seq sites)
                        (/ (reduce + (map :trust-score sites))
                           (count sites)))
     :sites-with-extractions (count (filter #(> (:extraction-count % 0) 0) sites))}))

;; =============================================================================
;; S15 — CQ Evaluations projection + Graph-health derivation
;; =============================================================================
;;
;; Aggregates :ontology/cq-evaluated events per ontology-id. The graph-
;; health metric (pass-rate / unknown-rate / fail-rate + last-evaluation-ts)
;; is DERIVED from the LATEST-run-per-CQ to give the headline metric
;; the round-3 grill specified.
;;
;; State shape (per ontology-id):
;;   {<ontology-id>
;;    {:by-cq-index {<int> [{:verdict :evidence-uris :judged-by? :layer
;;                           :reasoning :evaluated-at (:gaps)
;;                           :event-id} ...history]}
;;     :history     [{:cq-index :verdict ...} ...chronological]}}
;;
;; The :by-cq-index map indexes the FULL history per CQ — the
;; graph-health derivation reads the LATEST entry per CQ, so an
;; improvement run after grow-cycle replaces the prior verdict in
;; the metric without losing the audit trail.

(def cq-evaluation-events
  "Single event type. Append-only — the latest per (ontology-id, cq-index)
   drives the headline metric; the full history is preserved."
  #{:ontology/cq-evaluated})

(defmulti cq-evaluations*
  (fn [_state event] (:event/type event)))

(defmethod cq-evaluations* :default [state _] state)

(defmethod cq-evaluations* :ontology/cq-evaluated
  [state event]
  (let [ontology-id (:ontology-id event)
        cq-index (:cq-index event)
        entry (cond-> {:cq-index      cq-index
                       :cq-text       (:cq-text event)
                       :verdict       (:verdict event)
                       :reasoning     (:reasoning event)
                       :evidence-uris (:evidence-uris event)
                       :judged-by?    (:judged-by? event)
                       :layer         (:layer event)
                       :evaluated-at  (:evaluated-at event)
                       :event-id      (:event/id event)}
                (:gaps event) (assoc :gaps (:gaps event)))]
    (-> state
        (update-in [ontology-id :by-cq-index cq-index]
                   (fnil conj []) entry)
        (update-in [ontology-id :history]
                   (fnil conj []) entry))))

(defn cq-evaluations
  "Build the S15 CQ-evaluations state from a seq of events."
  [initial-state events]
  (reduce cq-evaluations* initial-state events))

(defreadmodel :ontology cq-evaluations
  {:events cq-evaluation-events, :version 1}
  [state event] (cq-evaluations* state event))

(defn get-cq-evaluations
  "Return the full chronological history of CQ evaluations recorded for
   the given ontology-id. Each entry is `{:cq-index :cq-text :verdict
   :reasoning :evidence-uris :judged-by? :layer :evaluated-at :event-id
   (:gaps)}`. Empty vector when none recorded — never nil."
  [ctx ontology-id]
  (or (get-in (rmp/project ctx :ontology/cq-evaluations)
              [ontology-id :history])
      []))

(defn get-cq-evaluation-latest
  "Return ONE entry per cq-index — the LATEST evaluation for that CQ.
   This is the basis the graph-health metric derives from. Empty vector
   when nothing recorded."
  [ctx ontology-id]
  (let [by-index (get-in (rmp/project ctx :ontology/cq-evaluations)
                         [ontology-id :by-cq-index])]
    (vec
     (for [[_cq-idx versions] (sort-by key by-index)
           :let [latest (last versions)]]
       latest))))

(defn get-graph-health
  "S15: derive the graph-health metric for an ontology-id.

   Pass-rate is the headline. Unknown-rate is the 'what does the graph
   not know yet' signal (binding round-3 Q7 explicit-unknown posture)
   and is reported AS ITS OWN METRIC — NOT folded into fail-rate.

   Returned shape:
     {:ontology-id <id>
      :total-cqs   <int>
      :pass-count :unknown-count :fail-count <int>
      :pass-rate :unknown-rate :fail-rate <float [0,1]>
      :last-evaluation-ts <iso-string or nil>
      :layer-counts {:layer-1-structural <int> ...}
      :judge-share <float [0,1]>}        ;; share of latest verdicts that came from a judge

   Returns nil when no CQs have ever been evaluated for the ontology-id."
  [ctx ontology-id]
  (let [latest (get-cq-evaluation-latest ctx ontology-id)
        total (count latest)]
    (when (pos? total)
      (let [counts (frequencies (map :verdict latest))
            pass-c (get counts :pass 0)
            unknown-c (get counts :unknown 0)
            fail-c (get counts :fail 0)
            ratio (fn [n] (double (/ n total)))
            last-ts (->> latest (keep :evaluated-at) sort last)
            layer-counts (frequencies (map :layer latest))
            judge-c (count (filter :judged-by? latest))]
        {:ontology-id        ontology-id
         :total-cqs          total
         :pass-count         pass-c
         :unknown-count      unknown-c
         :fail-count         fail-c
         :pass-rate          (ratio pass-c)
         :unknown-rate       (ratio unknown-c)
         :fail-rate          (ratio fail-c)
         :last-evaluation-ts last-ts
         :layer-counts       layer-counts
         :judge-share        (ratio judge-c)}))))

;; =============================================================================
;; W5-S1 — the persisted BLOCKING INDEX (delta keystone)
;; =============================================================================
;;
;; The accretion hot path `reconcile-graph!` re-blocks the WHOLE in-scope graph
;; per source: `(dedup/lsh-candidate-pairs (current-graph-concepts …))` re-signs
;; + re-bands + re-buckets EVERY concept in memory, per source — O(graph) per
;; source. The bucketing is a PURE FUNCTION of each concept's `:label`, so it is
;; event-foldable. This read model persists that bucketing so a new concept's
;; candidate neighborhood becomes a bucket LOOKUP (O(bucket)) instead of a
;; whole-graph re-block.
;;
;; LOAD-BEARING INVARIANT: the persisted index MUST reproduce
;; `lsh-candidate-pairs`' bucket membership BYTE-FOR-BYTE, so the candidate-pair
;; SET and every downstream dedup VERDICT are identical to today. To guarantee
;; that, the reducer CALLS the promoted `dedup/concept-band-keys` primitive (the
;; SAME banding `lsh-candidate-pairs` computes per concept) and the accessor
;; CALLS the promoted `dedup/candidate-pairs-from-buckets` enumeration — neither
;; reimplements the mechanism (a reimplementation would silently drift).
;;
;; W5-S1 adds the read model + accessors + promotes the private fns with NO
;; behavior change — `reconcile-graph!` still calls `lsh-candidate-pairs` until
;; W5-S2 swaps it to this index.
;;
;; State (keyed by ontology-id, plus a top-level ::id->loc reverse index; the
;; ontology-ids are UUIDs so they never collide with the ::id->loc keyword key):
;;   {<ontology-id>
;;     {:buckets  {<band-key> #{uri …}}   ;; == lsh-candidate-pairs' `buckets`
;;      :by-uri   {uri <light-concept>}   ;; == its `by-uri` side map
;;      :bands-of {uri #{<band-key> …}}}  ;; NEW reverse index (O(bucket) lookup + retraction)
;;    ::id->loc {<concept-id> [<ontology-id> uri]}} ;; concept-updated carries only :concept-id

(defn- blocking-index-coerce-light
  "Coerce a folded concept to the LIGHT-concept shape — BYTE-IDENTICAL to
   `current-graph-concepts` (discovery_tree.clj) and to `lsh-candidate-pairs`'
   own `select-keys` side map. `:type` is intentionally NOT synthesized from
   `:scope` (the concepts projection stores `:scope`, NOT `:type`) — it is dropped
   exactly as today. K2: `:type` + `:kind` ARE now stored on the concept (from the
   declared entity-type) and carried through so the cross-kind KEEP-guard reads them
   off the landed candidate; `select-keys` OMITS an absent `:type`/`:kind` so a
   legacy concept's light shape is byte-identical to before. `:broader` is
   vectorized ONLY when present."
  [c]
  (cond-> (select-keys c [:uri :label :description :type :kind])
    (seq (:broader c)) (assoc :broader (vec (:broader c)))))

(defn- blocking-index-retract
  "Remove `uri` from an ontology's buckets/bands-of/by-uri. Reads the URI's OLD
   band-keys from `:bands-of`, `disj`s the URI from each of those buckets
   (dropping a bucket that empties), and clears the URI's `:bands-of` + `:by-uri`
   entries. The retraction half of concept-updated / re-mint (Risk R4) — without
   it a label change would strand the URI in stale buckets (phantom pairs)."
  [ont-state uri]
  (if-let [old-bands (get-in ont-state [:bands-of uri])]
    (-> (reduce (fn [st bk]
                  (let [remaining (disj (get-in st [:buckets bk]) uri)]
                    (if (empty? remaining)
                      (update st :buckets dissoc bk)
                      (assoc-in st [:buckets bk] remaining))))
                ont-state old-bands)
        (update :bands-of dissoc uri)
        (update :by-uri dissoc uri))
    ont-state))

(defn- blocking-index-add
  "Add `uri`'s light concept to an ontology's index. Computes band keys by
   CALLING `dedup/concept-band-keys` (the promoted primitive — no reimplement),
   conj's the URI into each band-key bucket, and stores the band-key set +
   light concept. A concept whose label yields NO band keys (missing /
   feature-less label) is EXCLUDED entirely — from buckets AND from `:by-uri` —
   matching `lsh-candidate-pairs`' `(filter :label)` + feature guard."
  [ont-state uri light]
  (let [bands (dedup/concept-band-keys light)]
    (if (empty? bands)
      ont-state
      (-> (reduce (fn [st bk] (update-in st [:buckets bk] (fnil conj #{}) uri))
                  ont-state bands)
          (assoc-in [:bands-of uri] bands)
          (assoc-in [:by-uri uri] light)))))

(defn- blocking-index-upsert
  "Retract-then-readd `uri` under `ontology-id` with `light`, updating the
   `::id->loc` reverse index when a concept-id is known. Retract-then-add is
   uniform: on a first create the retract is a no-op; on a re-mint / label change
   it clears the stale membership before recomputing (Risk R4)."
  [state ontology-id uri concept-id light]
  (let [state (cond-> state
                concept-id (assoc-in [::id->loc concept-id] [ontology-id uri]))]
    (update state ontology-id
            (fn [os]
              (-> (or os {:buckets {} :by-uri {} :bands-of {}})
                  (blocking-index-retract uri)
                  (blocking-index-add uri light))))))

(defmulti blocking-index*
  "Apply an event to the blocking-index read model. See the section header for
   the state shape."
  (fn [_state event] (:event/type event)))

(defmethod blocking-index* :ontology/concept-created
  [state event]
  (blocking-index-upsert
   state (:ontology-id event) (:uri event) (:concept-id event)
   (blocking-index-coerce-light
    ;; K2 — thread the DECLARED :kind + canonical :type into the light concept
    ;; (only when present, so an absent key is OMITTED — no phantom nil) so a
    ;; cross-source candidate in the index is kind-aware.
    (cond-> {:uri (:uri event)
             :label (:label event)
             :description (:description event)
             :broader (set (or (:broader event) []))}
      (:kind event) (assoc :kind (:kind event))
      (:type event) (assoc :type (:type event))))))

(defmethod blocking-index* :evolutionary/concepts-extracted
  [state event]
  (let [ontology-id (:ontology-id event)]
    (reduce (fn [st concept]
              (blocking-index-upsert
               st ontology-id (:uri concept) nil
               (blocking-index-coerce-light
                {:uri (:uri concept)
                 :label (:label concept)
                 :description (or (:definition concept) "")
                 :broader #{}})))
            state
            (:concepts event))))

(defmethod blocking-index* :ontology/concept-updated
  [state event]
  (if-let [[ontology-id uri] (get-in state [::id->loc (:concept-id event)])]
    (blocking-index-upsert
     state ontology-id uri (:concept-id event)
     ;; Merge the update's :changes over the stored light concept (mirroring the
     ;; section projection's `(merge concept changes)`), then re-coerce — the
     ;; label may have changed, so the upsert recomputes bands (retract-then-add).
     (blocking-index-coerce-light
      (merge {:uri uri} (get-in state [ontology-id :by-uri uri]) (:changes event))))
    state))

(defmethod blocking-index* :default [state _] state)

(defn blocking-index
  "Build the blocking-index state from a seq of events."
  [initial-state events]
  (reduce blocking-index* initial-state events))

(defreadmodel :ontology blocking-index
  {:events #{:ontology/concept-created
             :ontology/concept-updated
             :evolutionary/concepts-extracted}
   :version 1}
  [state event] (blocking-index* state event))

;; -----------------------------------------------------------------------------
;; Accessors
;; -----------------------------------------------------------------------------

(defn candidate-neighborhood
  "The O(bucket) candidate neighborhood of `uri` in `ontology-id`'s blocking
   index — the shape W5-S2 consumes to avoid re-blocking the whole graph.

   Returns `[self-light-concept #{bucket-mate-light-concepts}]`: the union of
   bucket occupants across the URI's `:bands-of` band-keys, resolved to their
   light concepts via `:by-uri`, minus self. Returns `[nil #{}]` when the URI is
   absent (feature-less / never indexed)."
  [index ontology-id uri]
  (let [{:keys [buckets by-uri bands-of]} (get index ontology-id)
        mates (into #{}
                    (comp (mapcat #(get buckets %))
                          (remove #(= uri %))
                          (keep by-uri))
                    (get bands-of uri))]
    [(get by-uri uri) mates]))

(defn index->all-candidate-pairs
  "Every candidate pair the blocking index implies for `ontology-id` — the
   whole-graph equivalence-proof accessor. Reproduces `lsh-candidate-pairs`
   BYTE-FOR-BYTE by CALLING `dedup/candidate-pairs-from-buckets` (the SAME bounded
   enumeration `lsh-candidate-pairs` uses) over the stored buckets.

   Bucket members are stored as SETS; they are re-ordered here to the graph's
   signed order — the `(keys :by-uri)` iteration order, which equals
   `current-graph-concepts`' order (both are maps over the same URI key set) —
   before enumeration, so the order-dependent per-bucket / total caps truncate
   IDENTICALLY to `lsh-candidate-pairs` (Risk R2). `opts` (`:max-pairs-per-bucket`
   / `:max-candidate-pairs`) pass through so a cap-parity test can force the
   bound on both paths with the same values."
  ([index ontology-id] (index->all-candidate-pairs index ontology-id {}))
  ([index ontology-id opts]
   (let [{:keys [buckets by-uri]} (get index ontology-id)
         ordinal (zipmap (keys by-uri) (range))
         ordered-buckets (persistent!
                          (reduce-kv (fn [m band-key uris]
                                       (assoc! m band-key (vec (sort-by ordinal uris))))
                                     (transient {})
                                     buckets))]
     (dedup/candidate-pairs-from-buckets ordered-buckets by-uri opts))))

;; =============================================================================
;; EV-4 — Canonical Evolution run and Source-pass projections
;; =============================================================================

(def evolution-run-events
  #{:ontology/evolution-run-started
    :ontology/evolution-execution-linked
    :ontology/evolution-stage-completed
    :ontology/fragmentation-finding-recorded
    :ontology/evolution-budget-reserved
    :ontology/evolution-budget-exhausted
    :ontology/evolution-cancellation-requested
    :ontology/evolution-cancellation-resolved
    :ontology/execution-failure-recorded
    :ontology/attributed-relationship-draft-recorded
    :ontology/attributed-model-output-recorded
    :ontology/candidate-axiom-input-recorded
    :ontology/producer-input-intake-failure-recorded
    :ontology/producer-input-intake-recovery-recorded
    :ontology/optional-stage-degraded
    :ontology/evolution-run-terminal})

(defmulti evolver-runs* (fn [_state event] (:event/type event)))

(defmethod evolver-runs* :ontology/evolution-run-started
  [state event]
  (assoc state (:run-id event)
         {:run-id (:run-id event)
          :ontology-id (:ontology-id event)
          :goal (:goal event)
          :sources (vec (:sources event))
          :lifecycle (:lifecycle event)
          :outcome nil
          :termination-reason nil
          :failed-stage nil
          :execution-trace-id nil
          :execution-id nil
          :budget (:budget event)
          :max-container-extraction-attempts
          (:max-container-extraction-attempts event)
          :retrieval-profile (:retrieval-profile event)
          :mandatory-stages (set (:mandatory-stages event))
          :completed-stages #{}
          :fragmentation-findings []
          :degraded-stages #{}
          :stage-degradations []
          :degraded-signals #{}
          :failures []
          :budget-exhaustion nil
          :iterations-used 0
          :question-producer-policy-id (:question-producer-policy-id event)
          :question-producer-policy-version (:question-producer-policy-version event)
          :questions []
          :question-evaluations []
          :question-producers []
          :question-producer-catalogs []
          :question-producer-exclusions []
          :attributed-relationship-drafts []
          :attributed-model-outputs []
          :candidate-axiom-inputs []
          :producer-input-intake-failures []
          :producer-input-intake-recoveries []
          :started-at (:started-at event)
          :completed-at nil}))

(defmethod evolver-runs* :ontology/evolution-execution-linked
  [state event]
  (if (contains? state (:run-id event))
    (-> state
        (assoc-in [(:run-id event) :execution-trace-id]
                  (:execution-trace-id event))
        (assoc-in [(:run-id event) :execution-id]
                  (:execution-id event)))
    state))

(defmethod evolver-runs* :ontology/evolution-stage-completed
  [state event]
  (if (contains? state (:run-id event))
    (update-in state [(:run-id event) :completed-stages] (fnil conj #{})
               (:stage event))
    state))

(defmethod evolver-runs* :ontology/fragmentation-finding-recorded
  [state event]
  (if (contains? state (:run-id event))
    (update-in state [(:run-id event) :fragmentation-findings] (fnil conj [])
               (select-keys event [:finding-id :run-id :identity-scheme
                                   :confidence :evidence :detected-at]))
    state))

(defmethod evolver-runs* :ontology/evolution-budget-reserved
  [state event]
  (if (and (contains? state (:run-id event))
           (= :cq-interventions (:dimension event)))
    (update-in state [(:run-id event) :iterations-used]
               (fnil + 0) (:amount event))
    state))

(defmethod evolver-runs* :ontology/evolution-budget-exhausted
  [state event]
  (if (and (contains? state (:run-id event))
           (nil? (get-in state [(:run-id event) :budget-exhaustion])))
    (assoc-in state [(:run-id event) :budget-exhaustion]
              (select-keys event [:dimension :attempted-amount
                                  :execution-trace-id
                                  :root-execution-trace-id
                                  :exhausted-at]))
    state))

(defmethod evolver-runs* :ontology/evolution-cancellation-requested
  [state event]
  (if (and (contains? state (:run-id event))
           (nil? (get-in state [(:run-id event) :cancellation-request])))
    (assoc-in state [(:run-id event) :cancellation-request]
              {:request-id (:request-id event)
               :run-id (:run-id event)
               :execution-trace-id (:execution-trace-id event)
               :status (:status event)
               :requested-at (:requested-at event)
               :resolved-at (:resolved-at event)})
    state))

(defmethod evolver-runs* :ontology/evolution-cancellation-resolved
  [state event]
  (if (= (:request-id event)
         (get-in state [(:run-id event) :cancellation-request :request-id]))
    (-> state
        (assoc-in [(:run-id event) :cancellation-request :status]
                  (:status event))
        (assoc-in [(:run-id event) :cancellation-request :resolved-at]
                  (:resolved-at event)))
    state))

(defmethod evolver-runs* :ontology/execution-failure-recorded
  [state event]
  (if (contains? state (:run-id event))
    (update-in state [(:run-id event) :failures] (fnil conj [])
               (select-keys event [:failure-id :run-id :pass-id :attempt-id :stage
                                   :execution-trace-id :failed-node-id
                                   :reason :failed-at]))
    state))

(defmethod evolver-runs* :ontology/attributed-relationship-draft-recorded
  [state event]
  (if (contains? state (:run-id event))
    (update-in state [(:run-id event) :attributed-relationship-drafts]
               (fnil conj []) (:relationship-draft-id event))
    state))

(defmethod evolver-runs* :ontology/attributed-model-output-recorded
  [state event]
  (if (contains? state (:run-id event))
    (update-in state [(:run-id event) :attributed-model-outputs]
               (fnil conj []) (:model-output-id event))
    state))

(defmethod evolver-runs* :ontology/candidate-axiom-input-recorded
  [state event]
  (if (contains? state (:run-id event))
    (update-in state [(:run-id event) :candidate-axiom-inputs]
               (fnil conj []) (:candidate-axiom-input-id event))
    state))

(defmethod evolver-runs* :ontology/producer-input-intake-failure-recorded
  [state event]
  (if (contains? state (:run-id event))
    (update-in state [(:run-id event) :producer-input-intake-failures]
               (fnil conj []) (:intake-failure-id event))
    state))

(defmethod evolver-runs* :ontology/producer-input-intake-recovery-recorded
  [state event]
  (if (contains? state (:run-id event))
    (update-in state [(:run-id event) :producer-input-intake-recoveries]
               (fnil conj []) (:recovery-id event))
    state))

(defmethod evolver-runs* :ontology/optional-stage-degraded
  [state event]
  (if (contains? state (:run-id event))
    (-> state
        (update-in [(:run-id event) :degraded-stages] (fnil conj #{})
                   (:stage event))
        (update-in [(:run-id event) :stage-degradations] (fnil conj []) event))
    state))

(defmethod evolver-runs* :ontology/evolution-run-terminal
  [state event]
  (let [run-id (:run-id event)]
    (if (and (contains? state run-id)
             (not= :terminal (get-in state [run-id :lifecycle])))
      (cond-> (-> state
                  (assoc-in [run-id :lifecycle] :terminal)
                  (assoc-in [run-id :outcome] (:outcome event))
                  (assoc-in [run-id :termination-reason]
                            (:termination-reason event))
                  (assoc-in [run-id :failed-stage] (:failed-stage event))
                  (assoc-in [run-id :completed-at] (:completed-at event)))
        (and (:request-id event)
             (= (:request-id event)
                (get-in state [run-id :cancellation-request :request-id])))
        (assoc-in [run-id :cancellation-request :status]
                  (if (= :cancelled (:outcome event)) :confirmed :lost-race))

        (and (:request-id event)
             (= (:request-id event)
                (get-in state [run-id :cancellation-request :request-id])))
        (assoc-in [run-id :cancellation-request :resolved-at]
                  (:completed-at event)))
      state)))

(defmethod evolver-runs* :default [state _] state)

(defreadmodel :ontology evolver-runs
  {:events evolution-run-events, :version 9}
  [state event] (evolver-runs* state event))

(def budget-reservation-events
  #{:ontology/evolution-budget-reserved})

(defn evolution-budget-reservations*
  [state event]
  (update state (:run-id event) (fnil conj [])
          (select-keys event [:reservation-id :run-id :dimension :amount
                              :execution-trace-id :reserved-at])))

(defreadmodel :ontology evolution-budget-reservations
  {:events budget-reservation-events, :version 2}
  [state event] (evolution-budget-reservations* state event))

(def evolution-source-pass-events
  #{:ontology/evolution-source-pass-created
    :ontology/container-selection-recorded
    :ontology/container-extraction-attempt-recorded
    :ontology/attributed-relationship-draft-recorded
    :ontology/attributed-model-output-recorded
    :ontology/candidate-axiom-input-recorded
    :ontology/producer-input-intake-failure-recorded
    :ontology/producer-input-intake-recovery-recorded
    :ontology/source-pass-systemic-malformation-failed
    :ontology/source-pass-reconciled
    :ontology/source-refused
    :ontology/keying-proposal-recorded
    :ontology/prior-model-spec-offered
    :ontology/carry-forward-decisions-recorded})

(defmulti evolution-source-passes* (fn [_state event] (:event/type event)))

(defmethod evolution-source-passes* :ontology/evolution-source-pass-created
  [state event]
  (update state (:run-id event) (fnil conj [])
          {:pass-id (:pass-id event)
           :run-id (:run-id event)
           :source (:source event)
           :model-spec nil
           :selected-containers (vec (:selected-containers event))
           :selection-recorded (:selection-recorded event)
           :outcome (:outcome event)
           :drafts-extracted (:drafts-extracted event)
           :concepts-committed (:concepts-committed event)
           :keying-proposals (vec (:keying-proposals event))
           :windows []
           :refusals []
           :extraction-attempts []
           :attributed-relationship-drafts []
           :attributed-model-outputs []
           :candidate-axiom-inputs []
           :producer-input-intake-failures []
           :producer-input-intake-recoveries []
           :refusal-reason nil}))

(defmethod evolution-source-passes* :ontology/container-selection-recorded
  [state event]
  (update state (:run-id event)
          (fn [passes]
            (mapv (fn [pass]
                    (if (= (:pass-id event) (:pass-id pass))
                      (assoc pass :selection-recorded true
                                  :selected-containers
                                  (vec (:selected-containers event)))
                      pass))
                  passes))))

(defmethod evolution-source-passes* :ontology/container-extraction-attempt-recorded
  [state event]
  (update state (:run-id event)
          (fn [passes]
            (mapv (fn [pass]
                    (if (= (:pass-id event) (:pass-id pass))
                      (update pass :extraction-attempts conj
                              (select-keys event
                                           [:attempt-id :run-id :pass-id :container-key
                                            :execution-trace-id :outcome
                                            :drafts-produced :failure-reason
                                            :started-at :completed-at]))
                      pass))
                  passes))))

(defmethod evolution-source-passes* :ontology/attributed-relationship-draft-recorded
  [state event]
  (update state (:run-id event)
          (fn [passes]
            (mapv
             (fn [pass]
               (if (= (:pass-id event) (:pass-id pass))
                 (-> pass
                     (update :attributed-relationship-drafts
                             (fnil conj []) (:relationship-draft-id event))
                     (update :extraction-attempts
                             (fn [attempts]
                               (mapv
                                (fn [attempt]
                                  (if (= (:attempt-id event) (:attempt-id attempt))
                                    (update attempt :attributed-relationship-drafts
                                            (fnil conj [])
                                            (:relationship-draft-id event))
                                    attempt))
                                attempts))))
                 pass))
             passes))))

(defmethod evolution-source-passes* :ontology/attributed-model-output-recorded
  [state event]
  (update state (:run-id event)
          (fn [passes]
            (mapv (fn [pass]
                    (if (= (:pass-id event) (:pass-id pass))
                      (update pass :attributed-model-outputs
                              (fnil conj []) (:model-output-id event))
                      pass))
                  passes))))

(defmethod evolution-source-passes* :ontology/candidate-axiom-input-recorded
  [state event]
  (update state (:run-id event)
          (fn [passes]
            (mapv (fn [pass]
                    (if (= (:pass-id event) (:pass-id pass))
                      (update pass :candidate-axiom-inputs
                              (fnil conj []) (:candidate-axiom-input-id event))
                      pass))
                  passes))))

(defmethod evolution-source-passes* :ontology/producer-input-intake-failure-recorded
  [state event]
  (update state (:run-id event)
          (fn [passes]
            (mapv (fn [pass]
                    (if (= (:pass-id event) (:pass-id pass))
                      (update pass :producer-input-intake-failures
                              (fnil conj []) (:intake-failure-id event))
                      pass))
                  passes))))

(defmethod evolution-source-passes* :ontology/producer-input-intake-recovery-recorded
  [state event]
  (update state (:run-id event)
          (fn [passes]
            (mapv (fn [pass]
                    (if (= (:pass-id event) (:pass-id pass))
                      (update pass :producer-input-intake-recoveries
                              (fnil conj []) (:recovery-id event))
                      pass))
                  passes))))

(defmethod evolution-source-passes* :ontology/source-refused
  [state event]
  (if (:pass-id event)
    (update state (:run-id event)
            (fn [passes]
              (mapv (fn [pass]
                      (if (= (:pass-id event) (:pass-id pass))
                        (assoc pass :outcome :failed
                                    :refusal-reason (:reason event))
                        pass))
                    passes)))
    state))

(defmethod evolution-source-passes* :ontology/source-pass-systemic-malformation-failed
  [state event]
  (update state (:run-id event)
          (fn [passes]
            (mapv (fn [pass]
                    (if (= (:pass-id event) (:pass-id pass))
                      (assoc pass :outcome :failed
                                  :failure-reason (:reason event))
                      pass))
                  passes))))

(defmethod evolution-source-passes* :ontology/source-pass-reconciled
  [state event]
  (update state (:run-id event)
          (fn [passes]
            (mapv (fn [pass]
                    (if (= (:pass-id event) (:pass-id pass))
                      (assoc pass
                             :outcome (:outcome event)
                             :drafts-extracted (:drafts-extracted event)
                             :concepts-committed (:concepts-committed event))
                      pass))
                  passes))))

(defmethod evolution-source-passes* :ontology/keying-proposal-recorded
  [state event]
  (update state (:run-id event)
          (fn [passes]
            (mapv (fn [pass]
                    (if (= (:pass-id event) (:pass-id pass))
                      (update pass :keying-proposals conj
                              (assoc (:proposal event) :surfaced true))
                      pass))
                  passes))))

(defmethod evolution-source-passes* :ontology/prior-model-spec-offered
  [state event]
  (update state (:run-id event)
          (fn [passes]
            (mapv (fn [pass]
                    (if (= (:pass-id event) (:pass-id pass))
                      (assoc pass
                             :prior-model-spec-revision-id
                             (:prior-revision-id event)
                             :prior-model-spec-revision
                             (:prior-revision event))
                      pass))
                  passes))))

(defmethod evolution-source-passes* :ontology/carry-forward-decisions-recorded
  [state event]
  (update state (:run-id event)
          (fn [passes]
            (mapv (fn [pass]
                    (if (= (:pass-id event) (:pass-id pass))
                      (assoc pass
                             :prior-revision-id (:prior-revision-id event)
                             :carry-forward-decisions (vec (:decisions event)))
                      pass))
                  passes))))

(defmethod evolution-source-passes* :default [state _] state)

(defreadmodel :ontology evolution-source-passes
  {:events evolution-source-pass-events, :version 10}
  [state event] (evolution-source-passes* state event))

(def attributed-relationship-draft-events
  #{:ontology/attributed-relationship-draft-recorded})

(defn attributed-relationship-drafts*
  [state event]
  (update state (:run-id event) (fnil conj [])
          {:relationship-draft-id (:relationship-draft-id event)
           :run (:run-id event)
           :pass (:pass-id event)
           :attempt (:attempt-id event)
           :container-key (:container-key event)
           :execution-trace (:execution-trace-id event)
           :authored-ordinal (:authored-ordinal event)
           :canonical-payload (:canonical-payload event)
           :payload-hash (:payload-hash event)
           :well-formed (:well-formed event)
           :invalidity-reason (:invalidity-reason event)
           :recorded-at (:recorded-at event)}))

(defreadmodel :ontology attributed-relationship-drafts
  {:events attributed-relationship-draft-events, :version 1}
  [state event] (attributed-relationship-drafts* state event))

(defn get-attributed-relationship-drafts
  "Return ordered raw Relationship-draft occurrences owned by one run."
  [ctx run-id]
  (or (get (rmp/project ctx :ontology/attributed-relationship-drafts
                        {:tags #{[:evolution-run run-id]}})
           run-id)
      []))

(def attributed-model-output-events
  #{:ontology/attributed-model-output-recorded
    :ontology/candidate-axiom-input-recorded})

(defn attributed-model-outputs*
  [state event]
  (case (:event/type event)
    :ontology/attributed-model-output-recorded
    (-> state
        (assoc-in [:outputs (:model-output-id event)]
                  {:model-output-id (:model-output-id event)
                   :run (:run-id event)
                   :pass (:pass-id event)
                   :authored-model-trace (:authored-execution-trace-id event)
                   :acceptance-trace (:acceptance-execution-trace-id event)
                   :model-spec-revision (:model-spec-revision-id event)
                   :output-digest (:output-digest event)
                   :accepted-at (:accepted-at event)})
        (assoc-in [:by-pass (:pass-id event)] (:model-output-id event)))

    :ontology/candidate-axiom-input-recorded
    (update-in state [:candidates (:model-output-id event)] (fnil conj [])
               {:candidate-axiom-input-id (:candidate-axiom-input-id event)
                :run (:run-id event)
                :pass (:pass-id event)
                :model-output (:model-output-id event)
                :authored-ordinal (:authored-ordinal event)
                :canonical-payload (:canonical-payload event)
                :payload-hash (:payload-hash event)
                :recorded-at (:recorded-at event)})

    state))

(defreadmodel :ontology attributed-model-outputs
  {:events attributed-model-output-events, :version 1}
  [state event] (attributed-model-outputs* state event))

(defn get-attributed-model-output-for-pass
  [ctx pass-id]
  (let [{:keys [outputs by-pass candidates]}
        (rmp/project ctx :ontology/attributed-model-outputs)
        output-id (get by-pass pass-id)]
    (when-let [output (get outputs output-id)]
      (assoc output :candidate-axiom-inputs
             (vec (sort-by :authored-ordinal (get candidates output-id [])))))))

(declare get-source-passes)

(defn get-attributed-model-outputs
  "Return Attributed Model outputs in their owning run's Source-pass order."
  [ctx run-id]
  (->> (get-source-passes ctx run-id)
       (keep #(get-attributed-model-output-for-pass ctx (:pass-id %)))
       vec))

(def producer-input-ledger-version "producer-input-ledger-v1")

(def ^:private producer-input-payload-prefix
  "base64:nippy-canonical-v1:")

(defn- producer-input-framed-payload [value]
  (str producer-input-payload-prefix
       (.encodeToString (Base64/getEncoder)
                        (orc/canonical-content-bytes value))))

(defn- producer-input-concept-payload [event]
  (select-keys event
               [:uri :label :description :scope :broader :indicators
                :kind :type]))

(defn- producer-input-entry
  [kind payload semantic-hash references eligible reason]
  {:kind kind
   :canonical-payload payload
   :semantic-payload-hash semantic-hash
   :occurrence-references (vec references)
   :eligible eligible
   :ineligibility-reason reason})

(defn- producer-input-occurrences [ctx run-id]
  (let [passes (get-source-passes ctx run-id)
        pass-order (zipmap (map :pass-id passes) (range))
        attempt-by-id
        (into {} (mapcat (fn [pass]
                           (map (juxt :attempt-id identity)
                                (:extraction-attempts pass)))
                         passes))
        selected-container-order
        (into {} (mapcat
                  (fn [pass]
                    (map-indexed
                     (fn [index container]
                       [[(:pass-id pass)
                         (if (map? container) (:name container) container)]
                        index])
                     (:selected-containers pass)))
                  passes))
        starts (into []
                     (es/read (:event-store ctx)
                              {:tenant-id (:tenant-id ctx)
                               :types #{:sheet/tree-tick-started}}))
        trace-order (zipmap (map :tick-id starts) (range))
        drafts (into {} (map (juxt :draft-id identity)
                             (evolution-review/get-concept-drafts ctx run-id)))
        contributions
        (evolution-review/get-accepted-draft-contributions ctx run-id)
        contributed-concept-ids (set (map :concept contributions))
        concept-created-events
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types #{:ontology/concept-created}})
        created-by-id
        (into {} (keep (fn [event]
                         (when (contains? contributed-concept-ids
                                          (:concept-id event))
                           [(:concept-id event) event])))
              concept-created-events)
        relationships (get-attributed-relationship-drafts ctx run-id)
        candidates (mapcat :candidate-axiom-inputs
                           (get-attributed-model-outputs ctx run-id))
        concept-occurrences
        (mapv
         (fn [contribution]
           (let [draft (get drafts (:draft contribution))
                 attempt (get attempt-by-id (:attempt draft))]
             {:coordinate
              [(get pass-order (:pass draft) Long/MAX_VALUE)
               0
               (get selected-container-order
                    [(:pass draft) (:container-key attempt)] Long/MAX_VALUE)
               (get trace-order (:execution-trace-id attempt) Long/MAX_VALUE)
               (:authored-ordinal draft)
               (str (:contribution-id contribution))]
              :kind :accepted-concept
              :payload
              (producer-input-framed-payload
               (producer-input-concept-payload
                (get created-by-id (:concept contribution))))
              :reference (:contribution-id contribution)
              :eligible true}))
         contributions)
        relationship-occurrences
        (mapv
         (fn [occurrence]
           (let [attempt (get attempt-by-id (:attempt occurrence))]
             {:coordinate
              [(get pass-order (:pass occurrence) Long/MAX_VALUE)
               1
               (get selected-container-order
                    [(:pass occurrence) (:container-key occurrence)]
                    Long/MAX_VALUE)
               (get trace-order (:execution-trace-id attempt) Long/MAX_VALUE)
               (:authored-ordinal occurrence)
               (str (:relationship-draft-id occurrence))]
              :kind :attributed-relationship
              :payload (:canonical-payload occurrence)
              :reference (:relationship-draft-id occurrence)
              :eligible (:well-formed occurrence)
              :reason (:invalidity-reason occurrence)}))
         relationships)
        candidate-occurrences
        (mapv
         (fn [occurrence]
           {:coordinate
            [(get pass-order (:pass occurrence) Long/MAX_VALUE)
             2 0 0 (:authored-ordinal occurrence)
             (str (:candidate-axiom-input-id occurrence))]
            :kind :candidate-axiom
            :payload (:canonical-payload occurrence)
            :reference (:candidate-axiom-input-id occurrence)
            :eligible true})
         candidates)]
    {:eligible (sort-by :coordinate
                        (concat concept-occurrences
                                (filter :eligible relationship-occurrences)
                                candidate-occurrences))
     :ineligible (sort-by :coordinate
                          (remove :eligible relationship-occurrences))}))

(declare group-producer-input-occurrences
         apply-producer-input-semantic-hashes)

(defn- compose-producer-input-ledger [ctx run-id {:keys [eligible ineligible]}]
  (let [eligible-groups
        (mapv (fn [group]
                (dissoc
                 (producer-input-entry
                  (:kind group) (:payload group) nil (:references group)
                  true nil)
                 :semantic-payload-hash))
              (group-producer-input-occurrences eligible))
        ineligible-occurrences
        (mapv (fn [occurrence]
                (dissoc
                 (producer-input-entry
                  (:kind occurrence) (:payload occurrence) nil
                  [(:reference occurrence)] false (:reason occurrence))
                 :semantic-payload-hash))
              ineligible)
        hashed (apply-producer-input-semantic-hashes
                ctx eligible-groups ineligible-occurrences)]
    (if (:cognitect.anomalies/category hashed)
      hashed
      (let [body {:run-id run-id
                  :version producer-input-ledger-version
                  :eligible-groups (:eligible-groups hashed)
                  :ineligible-occurrences (:ineligible-occurrences hashed)}]
        (assoc body :digest (orc/canonical-content-hash body))))))

(defn- group-producer-input-occurrences [occurrences]
  (reduce
   (fn [groups occurrence]
     (let [group-key [(:kind occurrence) (:payload occurrence)]
           existing-index
           (first (keep-indexed
                   (fn [index group]
                     (when (= group-key (:group-key group)) index))
                   groups))]
       (if (some? existing-index)
         (update-in groups [existing-index :references]
                    conj (:reference occurrence))
         (conj groups {:group-key group-key
                       :kind (:kind occurrence)
                       :payload (:payload occurrence)
                       :references [(:reference occurrence)]}))))
   [] occurrences))

(defn- apply-producer-input-semantic-hashes
  [ctx eligible-groups ineligible-occurrences]
  (let [configured? (contains? ctx
                               :ontology/producer-input-ledger-semantic-hash-fn)
        semantic-hash-fn
        (get ctx :ontology/producer-input-ledger-semantic-hash-fn
             orc/canonical-content-hash)]
    (if (and configured? (not (fn? semantic-hash-fn)))
      {:cognitect.anomalies/category :cognitect.anomalies/incorrect
       :cognitect.anomalies/message
       "Producer input ledger semantic hash capability must be a function"}
      (try
        (let [hash-entry
              (fn [entry]
                (let [semantic-hash (semantic-hash-fn
                                     (:canonical-payload entry))]
                  (if (and (string? semantic-hash)
                           (not (str/blank? semantic-hash)))
                    (assoc entry :semantic-payload-hash semantic-hash)
                    (throw (ex-info
                            "Producer input ledger semantic hash must be a nonblank String"
                            {:producer-input-ledger/incorrect-result? true})))))]
          {:eligible-groups (mapv hash-entry eligible-groups)
           :ineligible-occurrences (mapv hash-entry ineligible-occurrences)})
        (catch clojure.lang.ExceptionInfo exception
          (if (:producer-input-ledger/incorrect-result? (ex-data exception))
            {:cognitect.anomalies/category :cognitect.anomalies/incorrect
             :cognitect.anomalies/message (.getMessage exception)}
            {:cognitect.anomalies/category :cognitect.anomalies/unavailable
             :cognitect.anomalies/message
             "Producer input ledger semantic hash capability is unavailable"}))
        (catch Throwable _
          {:cognitect.anomalies/category :cognitect.anomalies/unavailable
           :cognitect.anomalies/message
           "Producer input ledger semantic hash capability is unavailable"})))))

(defn get-producer-input-ledger
  "Compose the canonical run-owned Producer input ledger from durable evidence."
  [ctx run-id]
  (compose-producer-input-ledger ctx run-id
                                 (producer-input-occurrences ctx run-id)))

(defn get-bounded-producer-input-ledger
  "Compose the P4 ledger using only occurrence identities admitted by cutoff."
  [ctx run-id occurrence-ids]
  (let [keep? #(contains? occurrence-ids (:reference %))
        occurrences (producer-input-occurrences ctx run-id)]
    (compose-producer-input-ledger
     ctx run-id
     {:eligible (filter keep? (:eligible occurrences))
      :ineligible (filter keep? (:ineligible occurrences))})))

(def producer-input-intake-events
  #{:ontology/producer-input-intake-failure-recorded
    :ontology/producer-input-intake-recovery-recorded})

(defn producer-input-intake-failures*
  [state event]
  (case (:event/type event)
    :ontology/producer-input-intake-failure-recorded
    (update state (:run-id event) (fnil conj [])
            {:intake-failure-id (:intake-failure-id event)
             :run (:run-id event)
             :pass (:pass-id event)
             :intake-kind (:intake-kind event)
             :execution-trace (:execution-trace-id event)
             :reason (:reason event)
             :evidence-digest (:evidence-digest event)
             :failed-at (:failed-at event)
             :recoveries []})

    :ontology/producer-input-intake-recovery-recorded
    (update state (:run-id event)
            (fn [rows]
              (mapv (fn [row]
                      (if (= (:failure-id event) (:intake-failure-id row))
                        (update row :recoveries conj
                                {:recovery-id (:recovery-id event)
                                 :failure (:failure-id event)
                                 :run (:run-id event)
                                 :pass (:pass-id event)
                                 :recovery-execution
                                 (:recovery-execution-trace-id event)
                                 :recovered-at (:recovered-at event)})
                        row))
                    rows)))
    state))

(defreadmodel :ontology producer-input-intake-failures
  {:events producer-input-intake-events, :version 1}
  [state event] (producer-input-intake-failures* state event))

(defn get-producer-input-intake-failures
  "Return immutable Producer-input failures for one run."
  [ctx run-id]
  (let [rows (or (get (rmp/project ctx :ontology/producer-input-intake-failures
                                   {:tags #{[:evolution-run run-id]}})
                      run-id)
                 [])
        passes (or (get (rmp/project ctx :ontology/evolution-source-passes)
                        run-id) [])
        pass-order (zipmap (map :pass-id passes) (range))
        starts (into []
                     (es/read (:event-store ctx)
                              {:tenant-id (:tenant-id ctx)
                               :types #{:sheet/tree-tick-started}}))
        trace-order (zipmap (map :tick-id starts) (range))]
    (->> rows
         (sort-by (juxt #(get pass-order (:pass %) Long/MAX_VALUE)
                        #(get trace-order (:execution-trace %)
                              Long/MAX_VALUE)))
         (mapv #(update % :recoveries
                        (fn [recoveries]
                          (vec (sort-by
                                (fn [recovery]
                                  (get trace-order
                                       (:recovery-execution recovery)
                                       Long/MAX_VALUE))
                                recoveries))))))))

(declare get-evolution-competency-questions)

(defn get-evolver-run
  "Return one projected Evolution run by stable run identity."
  [ctx run-id]
  (when-let [run (get (rmp/project ctx :ontology/evolver-runs) run-id)]
    (let [questions (get-evolution-competency-questions ctx run-id)
          attributed-outputs (get-attributed-model-outputs ctx run-id)
          intake-failures (get-producer-input-intake-failures ctx run-id)]
      (assoc run
             ;; Intake facts may be reconciled in any order. Public run
             ;; navigation follows the durable Source-pass order instead of
             ;; leaking event append order from the run projection.
             :attributed-model-outputs
             (mapv :model-output-id attributed-outputs)
             :candidate-axiom-inputs
             (vec (mapcat (fn [output]
                            (map :candidate-axiom-input-id
                                 (:candidate-axiom-inputs output)))
                          attributed-outputs))
             :producer-input-intake-failures
             (mapv :intake-failure-id intake-failures)
             :producer-input-intake-recoveries
             (vec (mapcat (fn [failure]
                            (map :recovery-id (:recoveries failure)))
                          intake-failures))
             :questions questions
             :question-evaluations (vec (mapcat :evaluations questions))
             :question-producers (vec (mapcat :producers questions))
             :question-producer-catalogs
             (vec (mapcat :producer-catalogs questions))
             :question-producer-exclusions
             (vec (mapcat :producer-exclusions questions))
             :producer-input-frontiers
             (vec (keep #(get-in % [:producer-input-frontier :frontier-id])
                        (mapcat :evaluations questions)))))))

(defn get-budget-reservations
  "Return the durable parent-budget ledger for one Evolution run."
  [ctx run-id]
  (or (get (rmp/project ctx :ontology/evolution-budget-reservations
                        {:tags #{[:evolution-run run-id]}})
           run-id)
      []))

(defn get-source-passes
  "Return the Source passes created by the run producer, in request order."
  [ctx run-id]
  (let [passes (or (get (rmp/project ctx :ontology/evolution-source-passes)
                        run-id) [])
        failures-by-pass
        (group-by :pass (get-producer-input-intake-failures ctx run-id))]
    (mapv (fn [pass]
            (let [failures (get failures-by-pass (:pass-id pass) [])]
              (assoc pass
                     :producer-input-intake-failures
                     (mapv :intake-failure-id failures)
                     :producer-input-intake-recoveries
                     (vec (mapcat (fn [failure]
                                    (map :recovery-id (:recoveries failure)))
                                  failures)))))
          passes)))

(defn get-source-pass
  "Return one tenant-scoped Source pass by stable pass identity."
  [ctx pass-id]
  (some (fn [passes]
          (some #(when (= pass-id (:pass-id %)) %) passes))
        (vals (rmp/project ctx :ontology/evolution-source-passes))))

;; EV-9A — run-owned Question/evaluation/catalog evidence.
(def competency-question-producer-semantic-recipe-version
  "semantic-recipe-v1")

(def ^:private producer-ledger-kinds
  {:reconcile-attributed-inputs #{:accepted-concept :attributed-relationship}
   :apply-axioms #{:candidate-axiom}})

(defn- producer-value-reference?
  [reference]
  (and (string? reference)
       (some #(str/starts-with? reference %)
             ["source-pass/" "container/" "model-spec-revision/"])))

(defn- frozen-frontier-reference-matches
  [frontier reference]
  (into []
        (mapcat
         (fn [{:keys [entry] :as candidate}]
           (keep #(when (= reference %) candidate)
                 (:occurrence-references entry))))
        (concat
         (map (fn [entry] {:entry entry :expected-eligibility true})
              (:eligible-groups frontier))
         (map (fn [entry] {:entry entry :expected-eligibility false})
              (:ineligible-occurrences frontier)))))

(defn- frozen-referenced-input
  [producer-kind frontier reference]
  (let [matches (frozen-frontier-reference-matches frontier reference)]
    (when (= 1 (count matches))
      (let [{:keys [entry expected-eligibility]} (first matches)]
        (when (and (= expected-eligibility (:eligible entry))
                   (contains? (get producer-ledger-kinds producer-kind #{})
                              (:kind entry)))
          {:reference reference
           :kind (:kind entry)
           :canonical-payload (:canonical-payload entry)
           :eligible (:eligible entry)
           :ineligibility-reason (:ineligibility-reason entry)})))))

(defn competency-question-producer-semantic-recipe-body
  "Reconstruct a Producer's v1 semantic recipe from its immutable public facts
   and the exact frozen evaluation frontier. Returns nil when any non-coordinate
   input reference cannot be resolved exactly once with its expected kind and
   frontier eligibility. Stored semantic payload hashes are deliberately absent."
  [producer frontier]
  (when (and (= competency-question-producer-semantic-recipe-version
                (:semantic-recipe-version producer))
             (map? frontier)
             (vector? (:eligible-groups frontier))
             (vector? (:ineligible-occurrences frontier)))
    (let [references (vec (:input-references producer))
          resolved
          (mapv (fn [reference]
                  (if (producer-value-reference? reference)
                    ::value-reference
                    (frozen-referenced-input
                     (:producer-kind producer) frontier reference)))
                references)]
      (when (every? some? resolved)
        {:version (:semantic-recipe-version producer)
         :run-id (:run producer)
         :question-id (:question producer)
         :evidence-gap (:evidence-gap producer)
         :producer-kind (:producer-kind producer)
         :behavior-id (:behavior-id producer)
         :behavior-version (:behavior-version producer)
         :scope (:scope producer)
         :input-references references
         :referenced-inputs (vec (remove #{::value-reference} resolved))}))))

(defn competency-question-producers-exact-semantic-recipe?
  "Return true only when two Producers have the same integrity-valid v1
   semantic recipe. Each body is independently reconstructed from its exact
   frozen frontier; digest equality is only an index/integrity check before
   value- and byte-exact canonical body comparison."
  [left-producer left-frontier right-producer right-frontier]
  (let [left-body
        (competency-question-producer-semantic-recipe-body
         left-producer left-frontier)
        right-body
        (competency-question-producer-semantic-recipe-body
         right-producer right-frontier)
        left-digest (:semantic-recipe-digest left-producer)
        right-digest (:semantic-recipe-digest right-producer)]
    (and (= competency-question-producer-semantic-recipe-version
            (:semantic-recipe-version left-producer)
            (:semantic-recipe-version right-producer))
         left-body
         right-body
         (string? left-digest)
         (string? right-digest)
         (= left-digest right-digest)
         (= left-digest (orc/canonical-content-hash left-body))
         (= right-digest (orc/canonical-content-hash right-body))
         (= left-body right-body)
         (java.util.Arrays/equals
          ^bytes (orc/canonical-content-bytes left-body)
          ^bytes (orc/canonical-content-bytes right-body)))))

(defn- question-producer-frozen-frontier
  [question producer]
  (let [matches
        (filterv #(= (:evaluation producer) (:evaluation-id %))
                 (:evaluations question))]
    (when (= 1 (count matches))
      (:producer-input-frontier (first matches)))))

(defn competency-question-has-completed-exact-semantic-recipe?
  "Return true when the Question already contains an integrity-valid completed
   occurrence that is exactly equivalent to the newly authored Producer.
   Existing frontiers are resolved fail-closed from the Question's immutable
   evaluation history; the candidate frontier is the new frozen snapshot."
  [question candidate candidate-frontier]
  (boolean
   (some
    (fn [producer]
      (and (= :completed (:status producer))
           (competency-question-producers-exact-semantic-recipe?
            producer (question-producer-frozen-frontier question producer)
            candidate candidate-frontier)))
    (:producers question))))

(def question-evidence-events
  #{:ontology/competency-question-derived
    :ontology/competency-question-evaluated
    :ontology/producer-input-frontier-recorded
    :ontology/competency-question-producer-catalog-recorded
    :ontology/competency-question-producer-recorded
    :ontology/competency-question-intervention-started
    :ontology/competency-question-intervention-completed
    :ontology/competency-question-unanswerable-recorded
    :ontology/competency-question-unanswerable-review-decision-recorded
    :ontology/competency-question-producer-failed
    :ontology/competency-question-producer-excluded})

(defn- public-event [event]
  (dissoc event :event/id :event/type :event/timestamp :event/tags))

(defmulti question-evidence* (fn [_ event] (:event/type event)))

(defmethod question-evidence* :ontology/competency-question-derived
  [state event]
  (update state (:run-id event) (fnil conj [])
          (-> (public-event event)
              (assoc :run (:run-id event)
                     :evaluations [] :producers []
                     :producer-catalogs [] :producer-exclusions []
                     :interventions [] :review-decisions [])
              (dissoc :run-id :ontology-id :ordinal
                      :execution-trace-id :derived-at))))

(defn- update-question
  [state run-id question-id f]
  (update state run-id
          (fn [questions]
            (mapv (fn [question]
                    (if (= question-id (:question-id question))
                      (f question)
                      question))
                  questions))))

(defmethod question-evidence* :ontology/competency-question-evaluated
  [state event]
  (let [evaluation {:evaluation-id (:evaluation-id event)
                    :run (:run-id event)
                    :question (:question-id event)
                    :verdict (:verdict event)
                    :evidence-gap (:evidence-gap event)
                    :execution-trace (:execution-trace-id event)
                    :evaluated-at (:evaluated-at event)
                    :producers [] :producer-exclusions []
                    :producer-catalog nil :producer-input-frontier nil}]
    (update-question
     state (:run-id event) (:question-id event)
     #(-> %
          (assoc :verdict (:verdict event)
                 :evaluated-at (:evaluated-at event))
          (update :evaluations conj evaluation)))))

(defmethod question-evidence* :ontology/producer-input-frontier-recorded
  [state event]
  (let [frontier {:frontier-id (:frontier-id event)
                  :run (:run-id event)
                  :question (:question-id event)
                  :evaluation-trace (:evaluation-trace-id event)
                  :eligible-groups (:eligible-groups event)
                  :ineligible-occurrences (:ineligible-occurrences event)
                  :frontier-digest (:frontier-digest event)
                  :frozen-at (:frozen-at event)}]
    (update-question
     state (:run-id event) (:question-id event)
     #(update % :evaluations
              (fn [evaluations]
                (mapv (fn [evaluation]
                        (if (= (:evaluation-trace-id event)
                               (:execution-trace evaluation))
                          (assoc evaluation
                                 :input-frontier frontier
                                 :producer-input-frontier frontier)
                          evaluation))
                      evaluations))))))

(defmethod question-evidence*
  :ontology/competency-question-producer-catalog-recorded
  [state event]
  (let [catalog {:catalog-id (:catalog-id event)
                 :run (:run-id event)
                 :question (:question-id event)
                 :evaluation (:evaluation-id event)
                 :input-frontier-id (:input-frontier-id event)
                 :policy-id (:policy-id event)
                 :policy-version (:policy-version event)
                 :input-digest (:input-digest event)
                 :result-digest (:result-digest event)
                 :created-at (:created-at event)
                 :producers [] :exclusions []}]
    (update-question
     state (:run-id event) (:question-id event)
     (fn [question]
       (let [input-frontier (some #(when (= (:evaluation-id event)
                                                (:evaluation-id %))
                                     (:producer-input-frontier %))
                                  (:evaluations question))
             catalog (assoc catalog :input-frontier input-frontier)]
         (-> question
             (update :producer-catalogs conj catalog)
             (update :evaluations
                     (fn [evaluations]
                       (mapv #(if (= (:evaluation-id event) (:evaluation-id %))
                                (assoc % :producer-catalog catalog)
                                %)
                             evaluations)))))))))

(defn- add-catalog-member [evaluation event collection member]
  (if (= (:evaluation-id event) (:evaluation-id evaluation))
    (-> evaluation
        (update collection conj member)
        (update :producer-catalog
                (fn [catalog]
                  (update catalog
                          (if (= collection :producers) :producers :exclusions)
                          conj member))))
    evaluation))

(defmethod question-evidence* :ontology/competency-question-producer-recorded
  [state event]
  (let [producer {:producer-id (:producer-id event)
                  :run (:run-id event) :question (:question-id event)
                  :evaluation (:evaluation-id event) :catalog (:catalog-id event)
                  :evidence-gap (:evidence-gap event)
                  :producer-kind (:producer-kind event)
                  :behavior-id (:behavior-id event)
                  :behavior-version (:behavior-version event)
                  :scope (:scope event)
                  :input-references (vec (:input-references event))
                  :input-digest (:input-digest event)
                  :semantic-recipe-version (:semantic-recipe-version event)
                  :semantic-recipe-digest (:semantic-recipe-digest event)
                  :status (:status event)}]
    (update-question
     state (:run-id event) (:question-id event)
     #(-> %
          (update :producers conj producer)
          (update :producer-catalogs
                  (fn [catalogs]
                    (mapv (fn [catalog]
                            (if (= (:catalog-id event) (:catalog-id catalog))
                              (update catalog :producers conj producer)
                              catalog)) catalogs)))
          (update :evaluations
                  (fn [evaluations]
                    (mapv (fn [evaluation]
                            (add-catalog-member evaluation event :producers producer))
                          evaluations)))))))

(defn- claim-producer [producer producer-id]
  (if (= producer-id (:producer-id producer))
    (assoc producer :status :claimed)
    producer))

(defn- claim-producer-in-evaluation [evaluation producer-id]
  (-> evaluation
      (update :producers #(mapv claim-producer % (repeat producer-id)))
      (update :producer-catalog
              (fn [catalog]
                (when catalog
                  (update catalog :producers
                          #(mapv claim-producer % (repeat producer-id))))))))

(defmethod question-evidence*
  :ontology/competency-question-intervention-started
  [state event]
  (let [producer-id (:producer-id event)
        intervention
        {:intervention-id (:intervention-id event)
         :run (:run-id event)
         :question (:question-id event)
         :baseline-evaluation (:baseline-evaluation-id event)
         :producer producer-id
         :reservation (:reservation-id event)
         :evidence-gap (:evidence-gap event)
         :producer-kind (:producer-kind event)
         :behavior-id (:behavior-id event)
         :behavior-version (:behavior-version event)
         :scope (:scope event)
         :input-references (vec (:input-references event))
         :input-digest (:input-digest event)
         :semantic-recipe-version (:semantic-recipe-version event)
         :semantic-recipe-digest (:semantic-recipe-digest event)
         :baseline-verdict (:baseline-verdict event)
         :resulting-verdict (:resulting-verdict event)
         :new-distinct-concepts (:new-distinct-concepts event)
         :execution-trace (:execution-trace-id event)
         :started-at (:started-at event)
         :completed-at (:completed-at event)}]
    (update-question
     state (:run-id event) (:question-id event)
     #(-> %
          (update :interventions conj intervention)
          (update :producers
                  (fn [producers]
                    (mapv claim-producer producers (repeat producer-id))))
          (update :producer-catalogs
                  (fn [catalogs]
                    (mapv (fn [catalog]
                            (update catalog :producers
                                    (fn [producers]
                                      (mapv claim-producer producers
                                            (repeat producer-id)))))
                          catalogs)))
          (update :evaluations
                  (fn [evaluations]
                    (mapv (fn [evaluation]
                            (claim-producer-in-evaluation evaluation producer-id))
                          evaluations)))))))

(defmethod question-evidence*
  :ontology/competency-question-intervention-completed
  [state event]
  (let [producer-id (:producer-id event)
        question
        (some #(when (= (:question-id event) (:question-id %)) %)
              (get state (:run-id event)))
        completed-producer-matches
        (filterv #(= producer-id (:producer-id %)) (:producers question))
        completed-producer
        (when (= 1 (count completed-producer-matches))
          (first completed-producer-matches))
        evaluation-positions
        (reduce-kv (fn [positions index evaluation]
                     (update positions (:evaluation-id evaluation)
                             (fnil conj []) index))
                   {} (:evaluations question))
        completed-evaluation-positions
        (get evaluation-positions (:evaluation completed-producer))
        completed-evaluation-position
        (when (= 1 (count completed-evaluation-positions))
          (first completed-evaluation-positions))
        evaluation-by-id
        (into {} (map (juxt :evaluation-id identity)) (:evaluations question))
        semantic-frontier
        (fn [producer]
          (let [positions (get evaluation-positions (:evaluation producer))]
            (when (= 1 (count positions))
              (:producer-input-frontier
               (get evaluation-by-id (:evaluation producer))))))
        completed-frontier (when completed-evaluation-position
                             (semantic-frontier completed-producer))
        later-exact-semantic-recipe?
        (fn [producer]
          (let [positions (get evaluation-positions (:evaluation producer))
                position (when (= 1 (count positions)) (first positions))]
            (and (= :available (:status producer))
                 completed-evaluation-position
                 position
                 (> position completed-evaluation-position)
                 (competency-question-producers-exact-semantic-recipe?
                  completed-producer completed-frontier
                  producer (semantic-frontier producer)))))
        complete-producer
        (fn [producer]
          (cond
            (= producer-id (:producer-id producer))
            (assoc producer :status :completed)

            (later-exact-semantic-recipe? producer)
            (assoc producer :status :completed)

            :else producer))
        complete-evaluation
        (fn [evaluation]
          (-> evaluation
              (update :producers #(mapv complete-producer %))
              (update :producer-catalog
                      (fn [catalog]
                        (when catalog
                          (update catalog :producers
                                  #(mapv complete-producer %)))))))]
    (update-question
     state (:run-id event) (:question-id event)
     (fn [question]
       (-> question
          (update :interventions
                  (fn [interventions]
                    (mapv
                     (fn [intervention]
                       (if (= (:intervention-id event)
                              (:intervention-id intervention))
                         (merge intervention
                                (select-keys
                                 event
                                 [:resulting-verdict :new-distinct-concepts
                                  :completed-at]))
                         intervention))
                     interventions)))
          (update :producers #(mapv complete-producer %))
          (update :producer-catalogs
                  (fn [catalogs]
                    (mapv #(update % :producers
                                  (fn [producers]
                                    (mapv complete-producer producers)))
                          catalogs)))
           (update :evaluations #(mapv complete-evaluation %)))))))

(defmethod question-evidence*
  :ontology/competency-question-producer-failed
  [state event]
  (let [producer-id (:producer-id event)
        fail-producer
        (fn [producer]
          (if (= producer-id (:producer-id producer))
            (assoc producer :status :failed)
            producer))
        fail-evaluation
        (fn [evaluation]
          (-> evaluation
              (update :producers #(mapv fail-producer %))
              (update :producer-catalog
                      (fn [catalog]
                        (when catalog
                          (update catalog :producers
                                  #(mapv fail-producer %)))))))]
    (update-question
     state (:run-id event) (:question-id event)
     #(-> %
          (update :producers (fn [producers]
                               (mapv fail-producer producers)))
          (update :producer-catalogs
                  (fn [catalogs]
                    (mapv (fn [catalog]
                            (update catalog :producers
                                    (fn [producers]
                                      (mapv fail-producer producers))))
                          catalogs)))
          (update :evaluations (fn [evaluations]
                                 (mapv fail-evaluation evaluations)))))))

(defmethod question-evidence*
  :ontology/competency-question-unanswerable-recorded
  [state event]
  (update-question
   state (:run-id event) (:question-id event)
   #(assoc % :answerable-by-landed-graph false)))

(defmethod question-evidence*
  :ontology/competency-question-unanswerable-review-decision-recorded
  [state event]
  (let [decision {:decision-id (:decision-id event)
                  :run (:run-id event)
                  :question (:question-id event)
                  :reviewer (:reviewer event)
                  :decision (:decision event)
                  :reason (:reason event)
                  :decided-at (:decided-at event)}]
    (update-question
     state (:run-id event) (:question-id event)
     #(-> %
          (update :review-decisions conj decision)
          (assoc :answerable-by-landed-graph false)))))

(defmethod question-evidence* :ontology/competency-question-producer-excluded
  [state event]
  (let [exclusion {:exclusion-id (:exclusion-id event)
                   :run (:run-id event) :question (:question-id event)
                   :evaluation (:evaluation-id event) :catalog (:catalog-id event)
                   :producer-kind (:producer-kind event) :scope (:scope event)
                   :reason (:reason event) :input-digest (:input-digest event)}]
    (update-question
     state (:run-id event) (:question-id event)
     #(-> %
          (update :producer-exclusions conj exclusion)
          (update :producer-catalogs
                  (fn [catalogs]
                    (mapv (fn [catalog]
                            (if (= (:catalog-id event) (:catalog-id catalog))
                              (update catalog :exclusions conj exclusion)
                              catalog)) catalogs)))
          (update :evaluations
                  (fn [evaluations]
                    (mapv (fn [evaluation]
                            (add-catalog-member
                             evaluation event :producer-exclusions exclusion))
                          evaluations)))))))

(defmethod question-evidence* :default [state _] state)

(defreadmodel :ontology evolution-question-evidence
  {:events question-evidence-events, :version 10}
  [state event] (question-evidence* state event))

(defn get-evolution-competency-questions [ctx run-id]
  (or (get (rmp/project ctx :ontology/evolution-question-evidence) run-id) []))

(defn get-evolution-competency-question [ctx run-id question-id]
  (some #(when (= question-id (:question-id %)) %)
        (get-evolution-competency-questions ctx run-id)))
