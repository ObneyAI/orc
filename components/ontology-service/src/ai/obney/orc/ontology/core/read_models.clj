(ns ai.obney.orc.ontology.core.read-models
  "Ontology event projections and tenant-scoped read-model access."
  (:require [ai.obney.orc.orc-service.interface :as names]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.ontology.interface :as ontology-lib]
            [clojure.set :as set]))

;; --- Evidence guard ---

(rmp/defreadmodel :living-description claim-guard
  {:events logic/guard-events :version 1}
  [state event] (logic/claim-guard* state event))

(defn get-excluded-evidence
  "Every delta the evidence guard refused to record for this target,
   oldest first. `[]` when none."
  [ctx granularity target-id]
  (or (get-in (rmp/project ctx :living-description/claim-guard)
              [granularity target-id :excluded-evidence])
      []))

(defn get-claim-delta-refusals
  "Every consolidation refused for this target, oldest first. `[]` when
   none."
  [ctx granularity target-id]
  (or (get-in (rmp/project ctx :living-description/claim-guard)
              [granularity target-id :refusals])
      []))

(rmp/defreadmodel :living-description descriptions
  {:events (set/union logic/description-events logic/claim-events logic/metadata-events logic/lifecycle-events), :version 1}
  [state event] (logic/descriptions* state event))

(rmp/defreadmodel :living-description learning-ledger
  {:events (set/union logic/description-events logic/claim-events logic/metadata-events logic/lifecycle-events), :version 1}
  [state event] (logic/learning-ledger-reduce state event))

(defn get-description
  "Return the CURRENT description body for the (granularity, target-id)
   target, or nil if no description exists.

   Granularity is one of :node-type, :node-instance, :tree-fingerprint.
   The target-id is whatever shape the granularity uses (keyword for
   :node-type, [sheet-id node-id] tuple for :node-instance, string for
   :tree-fingerprint).

   CC-3: the body is either wholesale-recorded (legacy) or ASSEMBLED
   from the target's claims — see `assemble-body`. Same slot, same
   shape, same consumers."
  [ctx granularity target-id]
  (get-in (rmp/project ctx :living-description/descriptions)
          [granularity target-id :current]))

(defn get-description-history
  "Return the chronological vector of all description versions ever
   recorded for the (granularity, target-id) target. Empty vector if
   none recorded."
  [ctx granularity target-id]
  (or (get-in (rmp/project ctx :living-description/descriptions)
              [granularity target-id :history])
      []))

(defn- fresh-descriptions
  "The descriptions read model as of this call, whatever L1 TTL the model is registered
   with: the projection is asked for with a TTL of 0, so it revalidates against the event
   store before it answers. The claim-set version check is sound only on a projection that
   has folded every event recorded before the read. The request is the one `rmp/project`
   builds for this model, so both read the same cache, with only the TTL pinned."
  [ctx]
  (let [entry (get (rmp/global-read-model-registry) :living-description/descriptions)]
    (rmp/p ctx (cond-> {:f (:reducer-fn entry)
                        :query {:types (:events entry)}
                        :name :living-description/descriptions
                        :version (:version entry 1)
                        :scope nil
                        :l1-ttl-ms 0}
                 (:partition-fn entry) (assoc :partition-fn (:partition-fn entry))
                 (:entity-id-fn entry) (assoc :entity-id-fn (:entity-id-fn entry))))))

(defn get-claims
  "CC-1 (ADR 0021): return the (granularity, target-id) target's current
   CLAIM SET — the vector of claims accumulated from every claim-delta
   event recorded against it, in the order they were added. Empty vector
   when the target has no claims.

   Mirrors `get-description`'s arg order; claims and the description body
   hang off the same target key, which is the spec's
   `LivingDescription.claims` relationship. Disjoint targets never share
   claims."
  [ctx granularity target-id]
  (or (logic/claim-target-lookup (rmp/project ctx :living-description/descriptions) granularity target-id :claims) []))

(defn get-retired-claims
  "CC-2 (ADR 0021): return the target's `ClaimRetired` facts, oldest first.
   Empty vector when nothing has retired.

   Each entry is `{:claim <the claim as it stood> :reason :support-exhausted
   :retired-at <recorded-at>}`. Retirement is the ONLY removal path, so
   this vector is the complete record of everything this target has ever
   stopped believing — and it never shrinks. Retired claims are absent
   from `get-claims` deliberately: an assembled body must not have to
   filter tombstones."
  [ctx granularity target-id]
  (or (logic/claim-target-lookup (rmp/project ctx :living-description/descriptions) granularity target-id :retired-claims) []))

(defn get-enforcing-claims
  "CC-7 (ADRs 0021/0022): return only the target's VALIDATED claims — the
   ones that have earned the right to influence retrieval ranking — ordered
   BEST-SUPPORTED FIRST. Empty vector when none.

   This is a SELECTION SURFACE, not a second projection: each element is the
   same claim map `get-claims` returns. What it removes is every claim that
   has not earned enforcement, which under ADR 0022 is the whole safety
   property — a negative claim is a retrieval-SUPPRESSION lever, so an
   unproven assertion reachable by a ranker would be the exact failure this
   arc exists to prevent, wearing new clothes. Candidates stay fully visible
   to the model through `get-claims` and the assembled body; they cannot mute
   anything.

   THE PRODUCTION CONSUMER IS CC-9a, and it is the only one: EL-2's
   `enrich-candidate-evidence` stamps this function's result onto a
   claim-backed candidate as `::domain-penalty/enforcing-avoid-when` — a
   `:guard` claim contributes its `:content`, a `:weakness` claim its
   `:context-guard`, which are precisely the two shapes `assemble-body` writes
   into the body and `avoid-strings` unions. Between CC-7 and CC-9a this
   function had ZERO consumers, so the safety property above was documented
   rather than true: the assembled body carried every claim regardless of
   status straight into the penalty. Guarded now by
   `cc9a-enforcement-gate-test`.

   THE ORDER IS PART OF THE CONTRACT and deliberately differs from
   `get-claims`, which preserves insertion order. The consumer here is a
   RANKER (CC-9 wires this into EL-5's domain penalty), and CC-3 established
   that consumers downstream truncate in the order they are handed — EL-2's
   `enrich-candidate-evidence` takes 3 in body order without sorting. Ranking
   at the source means the strongest claim survives every such truncation.
   The tie-break is `:claim-id`, deterministic from the recording event, so a
   rebuild from the log reproduces a byte-identical order."
  [ctx granularity target-id]
  (logic/enforcing-claims (get-claims ctx granularity target-id)))

(defn get-claim-set-version
  "CC-1 (ADR 0021): return the target's current claim-set version — the
   count of claim-delta events recorded against it. 0 when none.

   This is the value a consolidation must carry back when it records its
   deltas; the command compares it with the version read here, so a
   consolidation that reasoned over a stale claim set loses instead of
   silently overwriting. The read is fresh at call time whatever L1 TTL the
   descriptions model is registered with (see `fresh-descriptions`)."
  [ctx granularity target-id]
  (or (logic/claim-target-lookup (fresh-descriptions ctx) granularity target-id :claim-set-version) 0))

(rmp/defreadmodel :living-description consolidation-thresholds
  {:events (names/name-types :living-description/consolidation-threshold-set) :version 1}
  [state event] (logic/consolidation-thresholds* state event))

(defn get-consolidation-threshold
  "Return the configured threshold for a target-type, or the default 10."
  [ctx target-type]
  (or (get (rmp/project ctx :living-description/consolidation-thresholds) target-type)
      (get logic/default-consolidation-thresholds target-type)
      logic/default-consolidation-threshold))

(rmp/defreadmodel :living-description tree-tracking
  {:events #{:living-description/tree-tracking-set} :version 1}
  [state event] (logic/tree-tracking* state event))

(defn get-tree-tracking?
  "True while tree tracking is switched on for the workflow `sheet-id`;
   false by default."
  [ctx sheet-id]
  (true? (get (rmp/project ctx :living-description/tree-tracking) sheet-id)))

(defn get-tracked-workflows
  "The set of workflow sheet ids tree tracking is switched on for."
  [ctx]
  (into #{} (keep (fn [[sheet-id enabled?]] (when enabled? sheet-id)))
        (rmp/project ctx :living-description/tree-tracking)))

(rmp/defreadmodel :living-description consolidation-budgets
  {:events (names/name-types :living-description/consolidation-budget-set) :version 1}
  [state event] (logic/consolidation-budgets* state event))

(defn get-consolidation-budget
  "Return the configured hourly budget for a target-type, or the default 100."
  [ctx target-type]
  (or (get (rmp/project ctx :living-description/consolidation-budgets) target-type)
      logic/default-consolidation-budget))

(rmp/defreadmodel :living-description node-observations
  {:events (names/name-types :sheet/node-execution-completed) :version 1
   :key :event/id :indexes {:target (comp logic/stable-uuid-from first)}}
  [_ event] (logic/observation-reference :node-type event))

(rmp/defreadmodel :living-description tree-observations
  {:events (names/name-types :sheet/rlm-tree-execution-completed) :version 1
   :key :event/id :indexes {:target (comp logic/stable-uuid-from first)}}
  [_ event] (logic/observation-reference :tree-fingerprint event))

(defn observation-references
  "Route through a fixed-size index even for long historical fingerprints.
   Check the actual identity as well. Ties are in UUIDv7 event order."
  [ctx target-type target-id]
  (let [model (case target-type
                :node-type :living-description/node-observations
                :tree-fingerprint :living-description/tree-observations)]
    (into [] (keep #(logic/observation-for-target target-id %))
          (rmp/values ctx model {:index :target :equals (logic/stable-uuid-from target-id)}))))

(rmp/defreadmodel :living-description evidence-token-budget
  {:events (names/name-types :living-description/evidence-token-budget-set) :version 1}
  [state event] (logic/evidence-token-budget* state event))

(defn get-evidence-token-budget
  "Return the configured evidence token budget, or the DERIVED default
   (`default-evidence-token-budget`) when no override has been set via
   :living-description/set-evidence-token-budget."
  [ctx]
  (or (:budget-tokens (rmp/project ctx :living-description/evidence-token-budget))
      logic/default-evidence-token-budget))

(rmp/defreadmodel :living-description evidence-fact-share
  {:events #{:living-description/evidence-fact-share-set} :version 1}
  [state event] (logic/evidence-fact-share* state event))

(defn get-evidence-fact-share
  "Return the configured evidence fact share (a number from 0 to 1), or
   `logic/default-evidence-fact-share` when none has been set via
   :living-description/set-evidence-fact-share. A share of 0 is a share."
  [ctx]
  (let [share (:share (rmp/project ctx :living-description/evidence-fact-share))]
    (if (some? share) share logic/default-evidence-fact-share)))

(rmp/defreadmodel :living-description learning-run-selection
  {:events #{:living-description/learning-run-selection-set} :version 1}
  [state event] (logic/learning-run-selection* state event))

(defn get-learning-run-selection
  "The counts of chosen runs per class for a target type: the mode's defaults,
   then the tenant-wide record, then the target type's own. `on-demand?`
   selects the explicit-request mode."
  ([ctx target-type] (get-learning-run-selection ctx target-type false))
  ([ctx target-type on-demand?]
   (logic/resolve-learning-run-selection
     (rmp/project ctx :living-description/learning-run-selection) target-type on-demand?)))

(rmp/defreadmodel :living-description reflection-evidence-exclusions
  {:events (names/name-types :living-description/reflection-evidence-excluded) :version 1}
  [state event] (logic/reflection-evidence-exclusions* state event))

(defn get-reflection-evidence-exclusions
  "PR-2 (BoundedReflectionEvidence): every budget-cut exclusion record for
   this target, oldest first; [] when none — a zero-exclusion consolidation
   emitted nothing, so nothing is here to mislead."
  [ctx target-type target-id]
  (or (get (rmp/project ctx :living-description/reflection-evidence-exclusions)
           [target-type target-id])
      []))

(rmp/defreadmodel :living-description recent-consolidations
  {:events (names/name-types :living-description/node-type-description-updated
                        :living-description/node-instance-description-updated
                        :living-description/tree-description-updated
                        :living-description/claim-deltas-recorded
                        :living-description/consolidation-failed)
   :version 1}
  [state event] (logic/recent-consolidations* state event))

(defn get-recent-consolidation-count
  "Return how many consolidation attempts — successes (:*-description-updated,
   and a :living-description/claim-deltas-recorded that answers a consolidation
   request: a claim decision no consolidation drove, such as an emitted-artifact
   enrichment, a classification signature or a campaign verdict, is not counted)
   AND terminal failures
   (:living-description/consolidation-failed, CC-28) — have fired for the
   given target-type in the rolling last-hour window. Used by the
   consolidator's budget gate: FailuresConsumeBudget means a dying target
   is throttled exactly as a busy healthy one is, never reported idle."
  [ctx target-type]
  (let [now (java.time.Instant/now)
        cutoff (.minusSeconds now 3600)
        all (get (rmp/project ctx :living-description/recent-consolidations) target-type [])]
    (->> all
         (keep logic/ts->instant)
         (filter #(.isAfter ^java.time.Instant % cutoff))
         count)))

(rmp/defreadmodel :living-description consolidation-request-ledger
  {:events (conj logic/consolidation-outcome-event-types
                 :living-description/consolidation-requested)
   :version 1}
  [state event] (logic/consolidation-request-ledger* state event))

(defn get-consolidation-outcome
  "PR-2: the durable outcome that answered the given consolidation request.

   Returns {:status <kw> :events [{:event-type … :at … (:reason …)} …]}.
   :status is derived from the outcome events' types, one command batch =
   one outcome (a recorded batch's ride-along exclusions do not make it two):

     :deltas-recorded       — :living-description/claim-deltas-recorded present
     :description-updated   — a *-description-updated present
     :failed                — a failure record present
     :refused               — the stale-refusal fact present
     :skipped               — the budget gate answered
     :claim-set-unchanged   — ONLY promotion-evidence-excluded events (the
                              spec's ClaimSetUnchanged exclusion shape)
     :none                  — NO outcome: the 08-18 defect shape"
  [ctx request-id]
  (let [events (get-in (rmp/project ctx :living-description/consolidation-request-ledger)
                       [:outcomes request-id]
                       [])
        types (into #{} (map (comp names/canonical-name :event-type)) events)
        status (cond
                 (empty? events) :none
                 (types :living-description/claim-deltas-recorded) :deltas-recorded
                 (some types [:living-description/node-type-description-updated
                              :living-description/node-instance-description-updated
                              :living-description/tree-description-updated]) :description-updated
                 (types :living-description/consolidation-failed) :failed
                 (types :living-description/claim-deltas-refused) :refused
                 (types :living-description/consolidation-skipped) :skipped
                 :else :claim-set-unchanged)]
    {:status status :events events}))

(defn get-unanswered-consolidation-requests
  "PR-2: every consolidation request with NO durable outcome, oldest first —
   the query that makes the 08-18 vanished request a detectable defect
   instead of an ambiguity.

   opts:
     :older-than-ms — only requests at least this old (0 = all); callers
                      pass the orphan grace period so an in-flight
                      consolidation is not reported dead while its LLM call
                      is still legitimately running
     :target-type / :target-id — optional scope filters

   Each entry: {:request-id … :target-type … :target-id … :requested-at <str>}."
  [ctx {:keys [older-than-ms target-type target-id]
        :or {older-than-ms 0}}]
  (let [ledger (rmp/project ctx :living-description/consolidation-request-ledger)
        cutoff (.minusMillis (java.time.Instant/now) (long older-than-ms))]
    (->> (:requests ledger)
         (remove (fn [[rid _]] (seq (get-in ledger [:outcomes rid]))))
         (keep (fn [[rid {:keys [requested-at] :as r}]]
                 (let [inst (logic/ts->instant requested-at)]
                   (when (and inst
                              (not (.isAfter ^java.time.Instant inst cutoff))
                              (or (nil? target-type) (= target-type (:target-type r)))
                              (or (nil? target-id) (= target-id (:target-id r))))
                     (assoc r :request-id rid)))))
         (sort-by :requested-at)
         vec)))

(rmp/defreadmodel :living-description relevant-learning-counters
  {:events (names/name-types :living-description/relevant-learning-event-recorded
                             :living-description/consolidation-requested
                             :living-description/consolidation-skipped)
   :version 1}
  [state event] (logic/consolidation-delta-counters* state event))

(defn get-consolidation-delta
  "Return the current delta-counter (relevant learning events since the last
   consolidation request) for the (target-type, target-id) target. Returns 0
   when no event has ticked the counter."
  [ctx target-type target-id]
  (or (get-in (rmp/project ctx :living-description/relevant-learning-counters)
              [target-type target-id :delta])
      0))

(defn- target-counters
  "The counter entry of the (target-type, target-id) target. A `:tree-class`
   target queries ONLY the events tagged with its `:description-target`, through
   the read-model's OWN registered reducer (`rmp/project` `{:queries [...]}`, the
   engine's documented scope override), and yields an entry identical to the
   full unscoped fold's, without growing with other targets' event volume.
   Other target-types stay on the general (unscoped) path."
  [ctx target-type target-id]
  (get-in (if (= target-type :tree-class)
            (rmp/project ctx :living-description/relevant-learning-counters
                         {:queries [{:types (names/name-types :living-description/relevant-learning-event-recorded
                                                              :living-description/consolidation-requested
                                                              :living-description/consolidation-skipped)
                                     :tags #{[:description-target
                                              (logic/relevant-learning-target-uuid
                                                :tree-class target-id)]}}]})
            (rmp/project ctx :living-description/relevant-learning-counters))
          [target-type target-id]))

(defn get-consolidation-total
  "Return the lifetime count of relevant learning events for the
   (target-type, target-id) target. Used by the CAS guard on
   consolidation-requested emissions to derive the crossing-number
   that enforces exactly-once-per-threshold-crossing across
   concurrent processor handlers.

   `[target-type target-id :total]` is bumped only by
   `:living-description/relevant-learning-event-recorded` events whose target
   is that target (`bump-counter`, the `consolidation-delta-counters*`
   multimethod); `:living-description/consolidation-requested` and a skip's
   give-back touch only `:delta`, never `:total`."
  [ctx target-type target-id]
  (or (:total (target-counters ctx target-type target-id)) 0))

(defn get-consolidation-give-backs
  "How many consolidation requests for the target a skip has given the count back
   for. The request command names its crossing by the total and by this number:
   after a give-back the same total crosses the threshold again as a new crossing,
   not as the one whose request was skipped."
  [ctx target-type target-id]
  (or (:given-back (target-counters ctx target-type target-id)) 0))

(rmp/defreadmodel :harvest tree-class-occurrence-totals
  {:events (names/name-types :harvest/tree-class-occurrence-recorded) :version 1}
  [state event] (logic/tree-class-occurrence-totals* state event))

(defn get-tree-class-occurrence-total
  "Lifetime count of verdict occurrences of a tree class, whatever the learning
   setting. Harvest and the retrieval gate read it; it is not the count that
   triggers a consolidation (see `get-consolidation-total`). The query is scoped
   by the `[:description-target tree-class-id]` tag each occurrence carries."
  [ctx tree-class-id]
  (or (get (rmp/project ctx :harvest/tree-class-occurrence-totals
                        {:queries [{:types (names/name-types :harvest/tree-class-occurrence-recorded)
                                    :tags #{[:description-target tree-class-id]}}]})
           tree-class-id)
      0))

(rmp/defreadmodel :harvest tree-class-judge-averages
  {:events (into (names/name-types :classification/task-classified :harvest/tree-class-occurrence-recorded)
                 #{:judge/score-emitted})
   :version 1}
  [state event] (logic/tree-class-judge-averages* state event))

(defn get-tree-class-for-sheet
  "CV-2 (ADR 0017 decision 3): return the :tree-class id assigned to
   `source-sheet-id`, or nil when the sheet was never classified.

   Reuses the tree-class-judge-averages read-model's :sheet->class map,
   which the :classification/task-classified reducer populates UNCONDITIONALLY
   (independent of any judge scores) — exactly the sheet->class join the
   EL-4 read-model already performs. The post-emit enrichment processor
   uses this to route an emitted tree's worked-DSL onto the class the task
   was assigned to."
  [ctx source-sheet-id]
  (get-in (rmp/project ctx :harvest/tree-class-judge-averages)
          [:sheet->class source-sheet-id]))

(defn get-tree-class-for-occurrence
  "RR-20: return the :tree-class id assigned to the
   `[source-sheet-id source-tick-id]` OCCURRENCE, or nil when that occurrence
   was never classified.

   Reuses SJ-1's `:occurrence->class` map (the same per-occurrence join
   `tree-class-judge-averages-projection` already uses to attribute judge
   scores) instead of `get-tree-class-for-sheet`'s bare-sheet-id join. A
   static task-shape's sheet-id is shared across every turn, so a bare-sheet
   join can attribute a Phase-2 bookend to whichever class the shared host
   sheet was MOST RECENTLY (re)classified to — a different turn's class. The
   occurrence pair is what uniquely names the turn the bookend belongs to.
   The post-emit enrichment processor uses this instead of the sheet-only
   join so a bookend can never be attributed to a sibling classification."
  [ctx source-sheet-id source-tick-id]
  (get-in (rmp/project ctx :harvest/tree-class-judge-averages)
          [:occurrence->class [source-sheet-id source-tick-id]]))

(defn get-tree-class-judge-averages
  "EL-4: return {judge-name -> mean-score} across this tree-class's lifetime,
   or nil when no scores exist for the class. Parity target: the
   consolidator's tree-class-aggregate-metrics :judge-averages."
  [ctx tree-class-id]
  (let [state (rmp/project ctx :harvest/tree-class-judge-averages)
        by-class (logic/tree-class-judge-averages-projection state)]
    (when-let [judges (get by-class tree-class-id)]
      (not-empty
        (into {}
              (map (fn [[judge-name {:keys [sum count]}]]
                     [judge-name (/ sum (double count))]))
              judges)))))

(defn get-tree-class-judge-recent-averages
  "CC-24b (ADR 0029) — the DIMENSION axis's input: {judge-name -> mean over
   that judge's most recent `window` scored occurrences of this tree-class},
   or nil when the class has no judge scores in its retained window.

   This is the companion to `get-tree-class-judge-averages`, not its
   replacement: the LIFETIME accessor keeps its meaning (and its parity with
   the consolidator's aggregate) and is still what the harvest log records,
   while the harvest GATE reads this one. Measured (CC-24a): the lifetime mean
   against the floor fired 0 times in 105 real positions at BOTH 0.80 and
   0.75, because a mean can never forget — the dominant class would have
   needed ~97 consecutive perfect occurrences, and its zero-blocks were
   produced by ENGINE defects since fixed. The trailing-10 mean fires 38/105
   and abstains 67/105 on the same data, which is ADR 0027's acceptance bar.

   A judge with fewer than `window` scored occurrences is averaged over what
   it has; requiring a FULL window is the consistency axis's job (ALL-of-W,
   ratified unchanged) and adding it here would change no verdict on the real
   corpus (measured: no prefix shorter than the window clears the floor).

   Bounded by `recent-occurrence-bound` — see its docstring for why the bound
   is where it is."
  [ctx tree-class-id window]
  (let [state (rmp/project ctx :harvest/tree-class-judge-averages)
        by-judge (logic/tree-class-recent-judge-scores-projection state tree-class-id)]
    (not-empty
      (into {}
            (keep (fn [[judge-name scores]]
                    (let [w (take-last window scores)]
                      (when (seq w)
                        [judge-name (/ (reduce + 0.0 w) (double (count w)))]))))
            by-judge))))

;; --- Learning ontology ---

(defn learning-ontology-state
  "Whether the tenant has its learning ontology: `:present`, `:absent`, or the
   anomaly the read returned."
  [ctx]
  (let [found (ontology-lib/get-ontology ctx learning/learning-ontology-id)
        category (:cognitect.anomalies/category found)]
    (cond (= :cognitect.anomalies/not-found category) :absent
          category found
          (nil? found) :absent
          :else :present)))

(defn learning-class-declared?
  "Whether the tenant's learning ontology declares the class `class`. A tenant whose
   learning ontology predates a class does not, until a write that needs it declares it.
   False when the ontology is absent or the read returned an anomaly."
  [ctx class]
  (let [found (ontology-lib/get-ontology ctx learning/learning-ontology-id)]
    (and (map? found)
         (nil? (:cognitect.anomalies/category found))
         (contains? (:classes found) class))))

(def ^:private claim-kinds-by-predicate
  "The claim kind each claim relationship stands for."
  (set/map-invert learning/claim-properties))

(defn read-representation
  "A target's stored representation, read through the library's public reads: the target
   concept and, through the general claim relationship, every claim node of every kind
   (all claim concepts in one read).
   Nil when the target has no concept. Each entry also carries the library identifiers
   (`:concept-id`, and `:relationship-id` for a claim) that operations name."
  [ctx granularity target-id]
  (let [oid learning/learning-ontology-id
        uri (logic/learning-target-uri granularity target-id)
        concept (ontology-lib/get-concept-by-uri ctx oid uri)]
    (when (and (map? concept) (not (:cognitect.anomalies/category concept)))
      (let [relationships (ontology-lib/get-relationships ctx oid {:property learning/description-claim-property
                                                                    :concept uri})
            claim-uris (into [] (comp (keep :target-uri) (distinct)) relationships)
            concepts (when (seq claim-uris)
                       (ontology-lib/get-concepts ctx {:ontology-id oid :uris claim-uris}))
            claims-by-uri (when (sequential? concepts) (into {} (map (juxt :uri identity)) concepts))]
        {:target {:uri uri
                  :concept-id (:concept-id concept)
                  :attributes (:attributes concept)}
         :claims (into []
                       (keep (fn [relationship]
                               (when-let [claim (get claims-by-uri (:target-uri relationship))]
                                 {:uri (:uri claim)
                                  :kind (get claim-kinds-by-predicate (:predicate relationship))
                                  :description (:description claim)
                                  :attributes (:attributes claim)
                                  :concept-id (:concept-id claim)
                                  :relationship-id (:relationship-id relationship)})))
                       relationships)}))))

(defn read-target-state
  "A target's stored concept, read through the library's public point read: its class, label,
   description, attributes and `:concept-id`. Nil when the target has no concept. Its claims and links
   are not read (see `read-target-links`)."
  [ctx granularity target-id]
  (let [concept (ontology-lib/get-concept-by-uri ctx learning/learning-ontology-id
                                                 (logic/learning-target-uri granularity target-id))]
    (when (and (map? concept) (not (:cognitect.anomalies/category concept)))
      {:class (:entity-type concept)
       :label (:label concept)
       :description (:description concept)
       :attributes (:attributes concept)
       :concept-id (:concept-id concept)})))

(defn read-target-links
  "A target's stored links, read through the library's public reads, one per link predicate: the
   `[predicate target-uri]` of every hierarchy and composition link it states, with the
   relationship identifier of each as `:link-ids`. A read of a link predicate returns the
   links alone, never the target's claims."
  [ctx granularity target-id]
  (let [oid learning/learning-ontology-id
        uri (logic/learning-target-uri granularity target-id)
        predicates ["skos:broader" learning/composes-into-property learning/instance-of-property]
        stated (into []
                     (comp (mapcat (fn [property]
                                     (let [found (ontology-lib/get-relationships
                                                  ctx oid {:property property :concept uri :direction :outgoing})]
                                       (when (sequential? found) found))))
                           (filter #(= uri (:source-uri %)))
                           (filter #(contains? (set predicates) (:predicate %))))
                     predicates)]
    {:link-ids (into {} (map (juxt (juxt :predicate :target-uri) :relationship-id)) stated)
     :links (into #{} (map (juxt :predicate :target-uri)) stated)}))

(defn learning-description
  "A target's description as the learning ontology holds it, shaped as today's fold
   value: `{:current :claims :retired-claims :updated-at}` for a claim-backed target and
   `{:current}` for a wholesale one. Nil when the ontology holds no such target."
  [ctx granularity target-id]
  (some-> (read-representation ctx granularity target-id) logic/representation->description))

(defn learning-target-label
  "A target's label in the learning ontology: its concept's own label, read through the
   library's public point read. Nil when the target has no concept."
  [ctx granularity target-id]
  (:label (read-target-state ctx granularity target-id)))

(defn learning-target-name
  "The name a decision gave a target: its concept's label, unless it is the identifier the
   target is labelled by before it is named, or the domain label of a domain family. Nil when
   the target has no name."
  [ctx granularity target-id]
  (let [{:keys [label class]} (read-target-state ctx granularity target-id)]
    (when (and (some? label) (not= label (str target-id)) (not= learning/learning-domain-family-class class))
      label)))

(defn learning-claim-backed?
  "Whether a target holds claims in the learning ontology: its concept is claim-backed,
   whether or not a claim of it is still live. Read through the library's point read of the
   target, so it costs one read."
  [ctx granularity target-id]
  (let [concept (ontology-lib/get-concept-by-uri ctx learning/learning-ontology-id
                                                 (logic/learning-target-uri granularity target-id))]
    (boolean (and (map? concept) (nil? (:cognitect.anomalies/category concept))
                  (:claim-backed? (:attributes concept))))))

(defn learning-current-description
  "A target's current description body from the learning ontology, nil when it holds none.
   The body is the target concept's stored `:living-description`, so this is one library
   point read of the target: the claims are not read. It answers what
   `(:current (learning-description ...))` answers."
  [ctx granularity target-id]
  (let [concept (ontology-lib/get-concept-by-uri ctx learning/learning-ontology-id
                                                 (logic/learning-target-uri granularity target-id))]
    (when (and (map? concept) (not (:cognitect.anomalies/category concept)))
      (:current (logic/representation->description {:target {:attributes (:attributes concept)}})))))

(defn learning-claims
  "A target's claim set from the learning ontology, in creation order; `[]` when it holds none."
  [ctx granularity target-id]
  (or (:claims (learning-description ctx granularity target-id)) []))

(defn learning-retired-claims
  "A target's retirement records from the learning ontology, oldest first; `[]` when it holds none."
  [ctx granularity target-id]
  (or (:retired-claims (learning-description ctx granularity target-id)) []))

(defn learning-enforcing-claims
  "A target's validated claims from the learning ontology, best-supported first: the claims
   `learning-claims` reads, through `enforcing-claims`."
  [ctx granularity target-id]
  (logic/enforcing-claims (learning-claims ctx granularity target-id)))

(defn learning-assembled-body
  "The body `assemble-body` makes from the claims the learning ontology holds for a
   target, carrying forward the keys of the target's stored body. `evidence-event-count`
   is what a claim decision records. Nil when the ontology holds no claim-backed target."
  [ctx granularity target-id evidence-event-count]
  (let [{:keys [current claims]} (learning-description ctx granularity target-id)]
    (when (some? claims)
      (logic/assemble-body claims current evidence-event-count))))
