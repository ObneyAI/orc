(ns ai.obney.orc.ontology.core.commands
  "Commands for the event-sourced ontology."
  (:require [clojure.set :as set]
            [clojure.string :as str]
            [ai.obney.orc.orc-service.interface :as names]
            [ai.obney.ontology.grain :as grain]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [clj-uuid :as uuid]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.core.read-models :as read-models]))

;; --- Todo processors ---

(defn run-command!
  "Execute a command through the command processor."
  [context command]
  (cp/process-command
    (assoc context :command command)))

(defn evidence-grounded?
  "The spec's `evidence_is_grounded(delta)` precondition — CC-1's seam,
   filled in by CC-4.

   A delta must be trustworthy in provenance before it is recorded: its
   episodes must resolve to occurrences that were actually judged, by a
   judge that actually had input to judge. `evidence-guard/evidence-verdict`
   answers that — deterministically first (no model call, which is what
   makes the starved shape free to catch), then via an injected
   explanation-verifier for the residue the cheap check cannot settle.

   Kept as the same public 2-arity boolean predicate CC-1 published; the
   handler uses the richer verdict directly so it can RECORD why a delta
   was excluded."
  [ctx delta]
  (:grounded? (queries/evidence-verdict ctx delta)))

(defn tenant-head
  "The id of the tenant's latest event, or nil for an empty history: one row, whatever the
   history holds. Read BEFORE the state a guard protects, so the state is at least as new as
   the position, as the ontology library reads its own."
  [{:keys [event-store tenant-id]}]
  (:event/id (first (into [] (es/read event-store {:tenant-id tenant-id :reverse? true :limit 1})))))

(defn anchor-guard
  "`guard` bounded to the events after `head`, with its meaning unchanged. A guard without
   `:after` covers all history, and a merged guard reads the widest read of its parts, so one
   such guard widens the whole append's read to the tenant. Here the guard's own events up to
   and including `head` (its tags bound that read to one target, tick or crossing) are read
   once, now, and its predicate sees them followed by the events after `head`: the same
   events it saw before, now read once at the position they were read at. A guard that has an
   `:after`, a bound, an order, a limit or parts of its own is returned as it is."
  [{:keys [event-store tenant-id]} head guard]
  (if (or (nil? head) (some guard [:after :as-of :limit :reverse? :guards]))
    guard
    (let [prior (into [] (es/read event-store (-> (select-keys guard [:types :tags])
                                                  (assoc :tenant-id tenant-id :as-of head))))
          predicate (:predicate-fn guard)]
      (assoc guard :after head :predicate-fn (fn [after] (predicate (into prior after)))))))

(defn merge-anchored-guards
  "Merge guards into the one guard of an append, every one of them bounded to the events
   after the tenant's head as it is now (see `anchor-guard`), so the merged read is the
   events since that position and not the tenant's history. Returns an anomaly on an invalid
   guard, as `grain/merge-guards` does."
  [ctx & guards]
  (let [head (when (some (complement :after) (mapcat #(or (:guards %) [%]) guards))
               (tenant-head ctx))]
    (apply grain/merge-guards (map #(anchor-guard ctx head %) guards))))

(defn ensure-learning-ontology!
  "Return `{:ontology-id uuid}` of the tenant's learning ontology, creating it with its
   whole schema in one append the first time. When it exists nothing is written. When
   a concurrent caller created it first, the conflict is resolved by reading it back;
   any other failure is returned as the anomaly. Creation only: it never replays the
   tenant's earlier history (see `learning-ontology!`)."
  [ctx]
  (let [created {:ontology-id learning/learning-ontology-id}
        category :cognitect.anomalies/category
        present (read-models/learning-ontology-state ctx)]
    (if (not= :absent present)
      (if (= :present present) created present)
      (let [prepared (grain/prepare ctx (logic/learning-ontology-operations))
            result (if (category prepared)
                     prepared
                     (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx)
                                                    :events (vec (:command-result/events prepared))
                                                    :cas (:command-result/cas prepared)}))]
        (cond
          (nil? (category result)) created
          (and (= :cognitect.anomalies/conflict (category result))
               (= :present (read-models/learning-ontology-state ctx))) created
          :else result)))))

(defn- with-workflow-class
  "The learning operations `operations`, with the declaration of the workflow class first
   when they write a workflow target and the tenant's learning ontology does not declare
   the class yet. The declaration is a schema change, committed with the first write that
   needs it, in the same prepared batch, so the class and the target appear in one append;
   the next write finds the class declared and declares nothing."
  [ctx operations]
  (if (and (some logic/workflow-class-operation? operations)
           (not (read-models/learning-class-declared? ctx learning/workflow-class)))
    (let [[operation request] learning/workflow-class-operation]
      (into [[operation (assoc request :ontology-id learning/learning-ontology-id)]] operations))
    operations))

(defn learning-replay!
  "Write the state an ordered learning event log implies into the tenant's learning
   ontology: each target's kind and description, its claims, live and retired, and the
   links its decisions state, as today's fold derives them. Events are folded one at a time
   and each event's changes are one batch, the difference between what the ontology holds
   and the fold's value, so a claim keeps its recorded identity and a kind change replaces
   its relationship in one commit. A mint event names its target's kind. Kinds and links
   are added and never moved back or removed, and are derived at every event, so a target
   that already holds its description still gains them. Idempotent: a target that already
   holds a state the log reaches resumes from there, so replaying the same log again
   appends nothing. Appends no ORC decision events. Returns `{:batches n}`, or the anomaly
   that stopped the replay."
  [ctx events]
  (let [category :cognitect.anomalies/category
        ensured (ensure-learning-ontology! ctx)]
    (if (category ensured)
      ensured
      (let [steps (logic/description-steps events)
            targets (into #{} (mapcat (comp keys :targets)) steps)
            stored (into {} (map (fn [[granularity target-id :as target]]
                                   [target (read-models/learning-description ctx granularity target-id)]))
                         targets)
            resume (logic/replay-resume-points steps stored)
            last-named (into {} (keep (fn [{:keys [event-index event]}]
                                        (when (and (contains? logic/metadata-events (:event/type event)) (:name event))
                                          [(logic/decision-target event) event-index])))
                             steps)]
        (loop [[{:keys [event event-index touched before ledger] changed :targets} & more] steps
               batches 0]
          (if (nil? event-index)
            {:batches batches}
            (let [{operations :operations} (logic/learning-operations
                              {:target-state #(read-models/read-target-state ctx %1 %2)
                               :target-links #(read-models/read-target-links ctx %1 %2)}
                              {:values touched
                               :before before
                               :ledger ledger
                               :mints (into [] (comp (filter #(contains? logic/learning-fact-events (:event/type %)))
                                                      (map #(cond-> %
                                                              (and (contains? logic/metadata-events (:event/type %))
                                                                   (not= event-index (get last-named (logic/decision-target %))))
                                                              (dissoc :name))))
                                                [event])
                               :skip-writes (into #{}
                                                  (keep (fn [[[granularity target-id :as target] _]]
                                                          (when-not (and (contains? changed target)
                                                                         (> event-index (get resume target -1)))
                                                            (logic/learning-target-uri granularity target-id))))
                                                  touched)})]
              (if (empty? operations)
                (recur more batches)
                (let [prepared (grain/prepare ctx (with-workflow-class ctx operations))
                      result (if (category prepared)
                               prepared
                               (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx)
                                                              :events (vec (:command-result/events prepared))
                                                              :cas (:command-result/cas prepared)}))]
                  (if (category result)
                    result
                    (recur more (inc batches))))))))))))

(def ^:private history-events
  "The learning decision events a cutover replays, under every earlier name."
  (set/union logic/description-events logic/claim-events logic/metadata-events logic/learning-mint-events))

(def ^:private replayed-event
  :living-description/learning-history-replayed)

(defn- first-event
  "The first event of the tenant matching `query`, or nil, read with `:limit 1`."
  [{:keys [event-store tenant-id]} query]
  (first (into [] (es/read event-store (assoc query :tenant-id tenant-id :limit 1)))))

(defn- history-exists?
  "Whether the tenant recorded a learning decision before its learning ontology was created:
   `first-decision`, the tenant's first learning decision event, is earlier, in event-id
   order, than the first event tagged with the learning ontology."
  [ctx first-decision]
  (let [created (first-event ctx {:tags #{[:ontology learning/learning-ontology-id]}})]
    (boolean (and created (uuid/uuid< (:event/id first-decision) (:event/id created))))))

(defn- written-live-targets
  "The targets any learning event recorded after the learning ontology's creation is about.
   A decision wrote each of them folded from its whole history."
  [ctx events]
  (let [created (first-event ctx {:tags #{[:ontology learning/learning-ontology-id]}})]
    (into #{}
          (comp (filter #(uuid/uuid< (:event/id created) (:event/id %)))
                (mapcat logic/touched-targets))
          events)))

(defn- replay-history-once!
  "One pass of the replay: replay the tenant's learning events, minus those about a target a
   decision wrote after the ontology's creation, then append the cutover marker under a guard
   that no marker exists. A conflict on the marker means another process finished first.
   Returns `{:batches n}` or the anomaly that stopped it."
  [ctx]
  (let [category :cognitect.anomalies/category
        marker-tag [:learning-history learning/learning-ontology-id]
        events (into [] (es/read (:event-store ctx)
                                 {:tenant-id (:tenant-id ctx)
                                  :types (set/union history-events logic/lifecycle-events)}))
        live (written-live-targets ctx events)
        replayed (learning-replay! ctx (filterv #(not-any? live (logic/touched-targets %)) events))]
    (if (category replayed)
      replayed
      (let [result (es/append (:event-store ctx)
                              {:tenant-id (:tenant-id ctx)
                               :events [(es/->event {:type replayed-event
                                                     :tags #{marker-tag}
                                                     :body {:through-event-id (:event/id (last events))
                                                            :batches (:batches replayed)
                                                            :replayed-at (logic/now-str)}})]
                               :cas {:types #{replayed-event}
                                     :tags #{marker-tag}
                                     :predicate-fn logic/no-events?}})]
        (if (or (nil? (category result))
                (= :cognitect.anomalies/conflict (category result)))
          {:batches (:batches replayed)}
          result)))))

(defn- replay-history!
  "Replay the tenant's learning history and record the cutover marker, resuming a cutover that
   meets another one in progress rather than failing. When a pass stops on a CAS conflict,
   because a concurrent cutover or decision wrote to the same ontology first, the marker is
   checked again: if another process finished, the cutover is done and this call returns the
   batches it appended itself so far; otherwise the history is read again and replayed again,
   the replay being idempotent, up to `logic/claim-delta-retry-attempts` passes. Any other
   anomaly returns at once, and a conflict on the last pass is returned. Returns `{:batches n}`
   or the anomaly that stopped it."
  [ctx]
  (let [marker-query {:types #{replayed-event}
                      :tags #{[:learning-history learning/learning-ontology-id]}}]
    (loop [attempt 1 appended 0]
      (let [result (replay-history-once! ctx)
            total (+ appended (or (:batches result) 0))]
        (cond
          (not= :cognitect.anomalies/conflict (:cognitect.anomalies/category result))
          (if (:cognitect.anomalies/category result) result {:batches total})

          (first-event ctx marker-query) {:batches total}

          (< attempt logic/claim-delta-retry-attempts) (recur (inc attempt) total)

          :else result)))))

(defn cut-over!
  "Replay the tenant's learning history into its learning ontology, once, before any
   learning decision of the tenant is written, creating the ontology first when a history
   exists and it does not. Returns `{:batches n}`, n being the replay
   batches this call appended, or the anomaly that stopped it. A tenant with the cutover
   marker, or with no learning decision recorded before the ontology's creation, is left as
   it is and gains no event. Events about a target that a decision wrote after the
   ontology's creation are not replayed, which would roll the target back. An interrupted
   cutover leaves no marker and resumes on the next call, the replay being idempotent. The
   marker is appended under a guard that no marker exists; a conflict means another process
   finished first and counts as done."
  [ctx]
  (let [category :cognitect.anomalies/category
        lctx (dissoc ctx :command)]
    (cond
      (first-event lctx {:types #{replayed-event}
                         :tags #{[:learning-history learning/learning-ontology-id]}}) {:batches 0}
      :else
      (let [first-decision (first-event lctx {:types history-events})
            ensured (when first-decision (ensure-learning-ontology! lctx))]
        (cond
          (nil? first-decision) {:batches 0}
          (category ensured) ensured
          (not (history-exists? lctx first-decision)) {:batches 0}
          :else (replay-history! lctx))))))

(defn- record-converted-claims!
  "Record the claims a whole body converts to, by `record-claim-deltas` under the target's
   claim-set version. The command's identifier is a function of the target and its timestamp
   of the body's dates, so every process derives the same claim identifiers."
  [ctx granularity target-id deltas]
  (run-command! ctx
                {:command/name :living-description/record-claim-deltas
                 :command/id (logic/stable-uuid-from (str "whole-body-conversion:" granularity ":" target-id))
                 :command/timestamp (logic/conversion-timestamp deltas)
                 :granularity granularity
                 :target-identifier target-id
                 :deltas deltas
                 :evidence-event-count 0
                 :claim-set-version (read-models/get-claim-set-version ctx granularity target-id)}))

(defn convert-whole-body!
  "Convert the whole body a target holds to claims, once. Returns nil when the target holds
   no whole body to convert: it has no knowledge fields (a target that holds only graph
   metadata is not legacy), or it already holds claims. Otherwise the result of the claim
   decision. A tree-class seed the baseline corpus recorded and nobody has changed converts
   as authored knowledge and is given the name R-Inject shows for it; any other body
   converts as the legacy corpus. The body's graph keys are already in the target's
   description, which the claim assembly carries forward, and the summary it was authored
   with is set beside them as its `:authored-summary`, which stays its summary (and so
   the text of the description index) until learned claims accrue."
  [ctx granularity target-id]
  (let [lctx (dissoc ctx :command :consolidation-request-id)
        body (read-models/learning-current-description lctx granularity target-id)]
    (when (and (logic/legacy-knowledge? body)
               (not (read-models/learning-claim-backed? lctx granularity target-id)))
      (let [seed (logic/seed-body target-id)
            authored? (and (some? seed) (= seed body))
            deltas (logic/legacy-body->claim-deltas body (if authored? :authored :legacy-corpus))
            seed-name (when authored? (names/derive-seed-name (:summary body)))]
        (when (seq deltas)
          (run-command! lctx (cond-> {:command/name :living-description/set-target-metadata
                                      :command/id (random-uuid)
                                      :command/timestamp (time/now)
                                      :granularity granularity :target-identifier target-id
                                      :metadata {:authored-summary (:summary body)}}
                               seed-name (assoc :name seed-name)))
          (record-converted-claims! lctx granularity target-id deltas))))))

(defn seed-target!
  "Record one seed as authored claims: its graph keys, the name R-Inject shows for it and its
   authored summary, by `set-target-metadata`, then its knowledge by `record-claim-deltas`. A
   seed that already holds claims records nothing. A seed a tenant recorded as a whole body
   converts."
  [ctx granularity {:keys [target-id body]}]
  (let [lctx (dissoc ctx :command)]
    (cond
      (read-models/learning-claim-backed? lctx granularity target-id) nil
      (logic/legacy-knowledge? (read-models/learning-current-description lctx granularity target-id))
      (convert-whole-body! lctx granularity target-id)
      :else
      (let [metadata (assoc (select-keys body schemas/target-metadata-keys) :authored-summary (:summary body))
            seed-name (names/derive-seed-name (:summary body))]
        (run-command! lctx (cond-> {:command/name :living-description/set-target-metadata
                                    :command/id (random-uuid)
                                    :command/timestamp (time/now)
                                    :granularity granularity :target-identifier target-id
                                    :metadata metadata}
                             seed-name (assoc :name seed-name)))
        (record-converted-claims! lctx granularity target-id
                                  (logic/legacy-body->claim-deltas body :authored))))))

(def ^:private converted-event :living-description/whole-bodies-converted)

(defn- convert-whole-body-resuming!
  "`convert-whole-body!` for a conversion that may meet another process's conversion of the
   same target. When the conversion stops on a CAS conflict, because the other process
   recorded the target's claims first, the target is read again: if it now holds claims the
   conversion is done, otherwise it is converted again from fresh state (a conversion being
   idempotent), up to `logic/claim-delta-retry-attempts` passes. Any other anomaly returns at
   once, and a conflict on the last pass is returned."
  [ctx granularity target-id]
  (let [category :cognitect.anomalies/category]
    (loop [attempt 1]
      (let [result (convert-whole-body! ctx granularity target-id)]
        (cond
          (not= :cognitect.anomalies/conflict (category result)) result
          (read-models/learning-claim-backed? (dissoc ctx :command) granularity target-id) nil
          (< attempt logic/claim-delta-retry-attempts) (recur (inc attempt))
          :else result)))))

(defn convert-whole-bodies!
  "Convert every whole body of the tenant's targets of `granularity` to claims, once per
   tenant, after the history replay. Returns `{:converted n}`, or the anomaly that stopped
   it. A tenant whose learning ontology does not exist yet, or that carries the conversion
   marker, is left as it is. The marker is appended under a guard that no marker exists, so
   a conversion that is interrupted records none and resumes on the next call, each target's
   conversion being idempotent; a conflict on the marker means another process finished
   first and counts as done."
  ([ctx] (convert-whole-bodies! ctx :tree-class))
  ([ctx granularity]
  (let [category :cognitect.anomalies/category
        lctx (dissoc ctx :command)
        tag (logic/conversion-marker-tag granularity)]
    (cond
      (not= :present (read-models/learning-ontology-state lctx)) {:converted 0}
      (first-event lctx {:types #{converted-event} :tags #{tag}}) {:converted 0}
      :else
      (let [concepts (lib/get-concepts lctx {:ontology-id learning/learning-ontology-id
                                             :class (get learning/learning-target-classes granularity)})]
        (if (category concepts)
          concepts
          (let [targets (into [] (comp (filter #(let [attributes (:attributes %)]
                                                   (and (not (:claim-backed? attributes))
                                                        (logic/legacy-knowledge? (:living-description attributes)))))
                                       (map #(logic/learning-target-ref (:uri %))))
                              concepts)
                results (mapv (fn [[g id]] (convert-whole-body-resuming! lctx g id)) targets)
                failure (some #(when (category %) %) results)]
            (if failure
              failure
              (let [result (es/append (:event-store lctx)
                                      {:tenant-id (:tenant-id lctx)
                                       :events [(es/->event {:type converted-event
                                                             :tags #{tag}
                                                             :body {:granularity granularity
                                                                    :converted (count targets)
                                                                    :converted-at (logic/now-str)}})]
                                       :cas {:types #{converted-event}
                                             :tags #{tag}
                                             :predicate-fn logic/no-events?}})]
                (if (or (nil? (category result)) (= :cognitect.anomalies/conflict (category result)))
                  {:converted (count targets)}
                  result))))))))))

(def converted-granularities
  "The granularities whose whole bodies convert to claims, each once per tenant with a marker
   of its own."
  [:tree-class :node-type :node-instance :tree-fingerprint :workflow])

(defn cut-over-and-convert!
  "Bring the tenant's learning history up to date before a read of it: replay it into the
   learning ontology (`cut-over!`), then convert the whole bodies of its tree classes, node
   types, node instances, tree fingerprints (behaviors included) and workflows' tree
   summaries to claims, each granularity once (`convert-whole-bodies!`). Returns the replay's `{:batches n}`, or the
   anomaly that stopped either step."
  [ctx]
  (let [category :cognitect.anomalies/category
        cut (cut-over! ctx)]
    (if (category cut)
      cut
      (if-let [failed (some #(let [converted (convert-whole-bodies! ctx %)]
                               (when (category converted) converted))
                            converted-granularities)]
        failed
        cut))))

;; --- Seeds ---

(defn- emit-behavioral-child!
  "E3 (ADR 0014): record one DURABLE coding subbehavior through the
   :classification/mint-behavioral-subtree command, which records it as authored claims, its
   graph metadata and its name in one append. The command owns identity: it derives the STABLE
   id (`logic/minted-behavior-id`), so callers pass :name + :parent-behavior + :body, NOT a
   :target-id. Seeding it again lands at the same concept and records nothing, whether the
   behavior holds claims or a whole body its cutover converts. :provenance is :human-authored:
   these are curated bootstrap seeds, not runtime volitional mints."
  [ctx {:keys [name parent-behavior body]}]
  (let [result (cp/process-command
                 (assoc ctx :command {:command/name :classification/mint-behavioral-subtree
                                      :command/id (random-uuid)
                                      :command/timestamp (time/now)
                                      :name name
                                      :parent-behavior parent-behavior
                                      :body body
                                      :provenance :human-authored}))]
    (when (or (:cognitect.anomalies/category result) (seq (:command-result/events result)))
      result)))

(defn seed-baseline-corpus!
  "Record every baseline seed shipped with the ontology component into the caller's event
   store. Returns a vec of the results of the decisions it recorded.

   Every seed but a child behavior is recorded as authored claims (`seed-target!`): its graph
   keys and the name R-Inject shows for it, then its knowledge. A seed that already holds
   claims records nothing, and a seed a tenant recorded as a whole body converts. A child
   behavior is recorded as authored claims by its mint.
     :node-type        — 10 entries from node-types.edn
     :tree-fingerprint — 23 structural seeds + 12 behavioral seeds
                         (behavioral bodies carry :scope :behavioral-subtree,
                         which makes the target a behavior)
     :tree-class       — the same 23 structural seeds, so the prepend assembler's
                         read path (which keys by tree-class) finds them from
                         bootstrap onward.

   E3 (ADR 0014): the durable coding SUBBEHAVIORS (children) from
   behavioral-subtree-children.edn are then minted via the
   :classification/mint-behavioral-subtree command (stable derived id +
   :parent-behavior -> skos:broader), AFTER the abstract behavioral
   parents so the parent concepts exist when the broader edge is drawn. A mint records a
   child as authored claims with its graph metadata and name, and a child that exists, whether
   it holds claims or a whole body its cutover converts, is not minted again."
  [ctx]
  (let [node-types (logic/read-seeds "seeds/node-types.edn")
        tree-classes (logic/read-seeds "seeds/tree-classes.edn")
        behaviorals (logic/read-seeds "seeds/behavioral-subtrees.edn")
        behavioral-children (logic/read-seeds "seeds/behavioral-subtree-children.edn")]
    (vec
      (concat
        (keep #(seed-target! ctx :node-type %) node-types)
        (keep #(seed-target! ctx :tree-fingerprint %) tree-classes)
        (keep #(seed-target! ctx :tree-class %) tree-classes)
        (keep #(seed-target! ctx :tree-fingerprint %) behaviorals)
        (keep #(emit-behavioral-child! ctx %) behavioral-children)))))

(defn learning-ontology!
  "Return `{:ontology-id uuid}` of the tenant's learning ontology, creating it with its
   whole schema in one append the first time and then cutting the tenant over, so the
   history an earlier ORC recorded is replayed before any learning decision reads or writes
   the ontology. When it exists and the tenant is cut over nothing is written. Any failure
   of the creation or the cutover is returned as the anomaly."
  [ctx]
  (let [ensured (ensure-learning-ontology! ctx)]
    (if (:cognitect.anomalies/category ensured)
      ensured
      (let [cut (cut-over! ctx)]
        (if (:cognitect.anomalies/category cut) cut ensured)))))

(defn- tagged-events
  "The learning events recorded under the tags of one target, before any filter on which
   target they are about."
  [{:keys [event-store tenant-id]} [granularity target-id]]
  (let [types (set/union logic/description-events logic/claim-events logic/metadata-events logic/lifecycle-events)]
    (for [tag (logic/learning-target-tags granularity target-id)
          event (into [] (es/read event-store {:types types :tags #{tag} :tenant-id tenant-id}))]
      event)))

(defn- misnamed-target
  "The first of `targets` that is named otherwise than its learning history names it, or
   nil. Two spellings of an identifier, a UUID and its text, give one URI and the same tags,
   but the fold keys a target by the identifier as recorded. A target is misnamed when the
   events under its tags are not empty and none of them is about it exactly. A target with
   no events under its tags cannot be checked and is accepted."
  [ctx targets]
  (first (filter (fn [target]
                   (let [events (tagged-events ctx target)]
                     (and (seq events)
                          (not-any? #(some #{target} (logic/touched-targets %)) events))))
                 targets)))

(defn- target-events
  "The learning events already recorded about `targets`, in order, each read through the
   tags its own target's events carry and never by scanning the tenant."
  [ctx targets]
  (let [wanted (set targets)]
    (->> (mapcat #(tagged-events ctx %) wanted)
         (filter #(some wanted (logic/touched-targets %)))
         (into {} (map (juxt :event/id identity)))
         vals
         (sort-by :event/id)
         vec)))

(defn learning-writes
  "The learning-ontology writes of a batch of events, prepared once: for every learning
   decision among `events` (a wholesale description body, a batch of claim deltas, the
   minting of a domain family or a behavior), in order, the targets with their kind, their
   claims and the links the decisions state, as one prepared batch. Returns
   `{:command-result/events [...] :command-result/cas guard}`; the events and the guard are
   empty and nil when nothing in the batch changes the learning ontology. The decisions are
   applied one after another, each from the fold and the ledger the learning ledger read model
   holds with the decisions before it applied, so a batch counts changes as a replay does;
   nothing is read back from the stored claims. An anomaly from the library is returned as it
   is. A caller that commits several decisions in one append prepares them here together, so a
   target they all touch is created once."
  [ctx events]
  (let [category :cognitect.anomalies/category
        decisions (filterv logic/learning-decision-event? events)
        nothing {:command-result/events []}]
    (if (empty? decisions)
      nothing
      (let [lctx (dissoc ctx :command)
            ensured (learning-ontology! lctx)]
        (if (category ensured)
          ensured
          (let [steps (logic/learning-fold (rmp/project lctx :living-description/learning-ledger) decisions)
                {:keys [operations]}
                (reduce (fn [{:keys [carried operations]} {:keys [event values before ledger]}]
                          (let [step (logic/learning-operations
                                      {:target-state #(read-models/read-target-state lctx %1 %2)
                                       :target-links #(read-models/read-target-links lctx %1 %2)}
                                      {:values values
                                       :before before
                                       :ledger ledger
                                       :carried carried
                                       :mints (filterv #(contains? logic/learning-fact-events (:event/type %)) [event])
                                       :skip-writes #{}})]
                            {:carried (:carried step)
                             :operations (into operations (:operations step))}))
                        {:carried nil :operations []}
                        steps)]
            (if (empty? operations)
              nothing
              (let [prepared (grain/prepare lctx (with-workflow-class lctx operations))]
                (if (category prepared)
                  prepared
                  (select-keys prepared [:command-result/events :command-result/cas]))))))))))

(defn- learning-decision
  "Add the learning-ontology writes of a command's decision to its result, so ORC's
   decision event, the changes to the learning ontology and the re-derived Living
   Description commit in one append under one guard. The command's own guard, when it has
   one, is merged with the prepared guard. A result with no decision event, a refused
   decision, and a decision that changes nothing in the learning ontology pass through
   unchanged. An anomaly from the library is returned as the result. A command that runs
   inside a classification commit (`:defer-learning-writes`) leaves its writes to the
   commit, which prepares those of all its decisions at once."
  [ctx result]
  (if (or (:defer-learning-writes ctx) (:ontology/refused result))
    result
    (let [category :cognitect.anomalies/category
          prepared (learning-writes ctx (:command-result/events result))]
      (cond
        (category prepared) prepared
        (empty? (:command-result/events prepared)) result
        :else (-> result
                  (update :command-result/events into (:command-result/events prepared))
                  (assoc :command-result/cas
                         (if-let [own (:command-result/cas result)]
                           (merge-anchored-guards ctx own (:command-result/cas prepared))
                           (:command-result/cas prepared))))))))

(defn- all-guards
  "`guards` as one guard: the guard itself when there is one, those that are given merged, each
   bounded to the events after the tenant's head as it is now, when there are several."
  [ctx & guards]
  (let [given (remove nil? guards)]
    (if (next given) (apply merge-anchored-guards ctx given) (first given))))

(cp/defcommand :classification mint-domain-child
  "Mint one domain family: its decision event, and the family's target, kind, label, birth
   description and parent link in the learning ontology, born together. The learning
   ontology's own writes are the de-duplication fence: when they would change nothing, because
   the family already exists as a domain family under its parent, the mint emits nothing,
   whatever label and birth description it carries: the family keeps those it was born with. Outside a classification commit the writes and their guard ride on the result;
   inside one (`:defer-learning-writes`) only the decision is emitted and the commit prepares
   the writes under its own guard. No managed graph is written."
  [{{:keys [parent-tree-id child-tree-id domain-label birth-description
            source-sheet-id source-tick-id source-node-id]} :command :as ctx}]
  (let [now (logic/now-str)
        decision (es/->event
                  {:type :classification/domain-child-minted
                   :tags #{[:tree-class-child child-tree-id] [:description-target child-tree-id]}
                   :body (cond-> {:parent-tree-id parent-tree-id :child-tree-id child-tree-id
                                  :domain-label domain-label :minted-at now}
                           (seq birth-description) (assoc :birth-description birth-description)
                           source-sheet-id (assoc :source-sheet-id source-sheet-id)
                           source-tick-id (assoc :source-tick-id source-tick-id)
                           source-node-id (assoc :source-node-id source-node-id))})
        writes (learning-writes ctx [decision])]
    (cond
      (:cognitect.anomalies/category writes) writes
      (empty? (:command-result/events writes)) {:command-result/events []}
      :else (learning-decision
             ctx
             {:command-result/events [decision]
              :command-result/data {:parent-tree-id parent-tree-id :child-tree-id child-tree-id
                                    :domain-label domain-label}}))))

(defn- whole-body-refusal
  "The refusal of a whole body for a target that holds claims, or nil when it holds none: its
   claims are the only writer of its description, so the decision is refused as `incorrect`,
   appending nothing. A target with no claims, one a tenant recorded before its knowledge
   was claims, takes a whole body, which its cutover converts."
  [ctx granularity target-id]
  (when (read-models/learning-claim-backed? ctx granularity (logic/canonical-target-identifier granularity target-id))
    {:cognitect.anomalies/category :cognitect.anomalies/incorrect
     :cognitect.anomalies/message (str "A " (name granularity) " that holds claims takes no whole body: its claims are the only writer of its description")
     :granularity granularity :target-identifier target-id}))

(cp/defcommand :living-description record-node-type-description
  "Record (or update) the description for a node-type — a cross-sheet
   aggregation across every node of this :type. Emits the
   :living-description/node-type-description-updated event.

   Once a node type holds claims, no whole body is written to it: the claims are the only
   writer of its description, and the decision is refused as `incorrect`, appending nothing."
  [{{:keys [target-id body model-provenance request-id]} :command :as ctx}]
  (or
    (whole-body-refusal ctx :node-type target-id)
    (learning-decision ctx
     {:command-result/events
      [(es/->event
        {:type :living-description/node-type-description-updated
         :tags #{[:description-target (logic/stable-uuid-from (str "node-type:" target-id))]}
         :body (cond-> {:target-type :node-type
                        :target-id target-id
                        :body body
                        :recorded-at (logic/now-str)
                        :model-provenance model-provenance}
                 (some? request-id) (assoc :request-id request-id))})]})))

(cp/defcommand :living-description record-node-instance-description
  "Record (or update) the description for a specific node instance —
   keyed by [sheet-id node-id]. Emits the
   :living-description/node-instance-description-updated event.

   Once a node instance holds claims, no whole body is written to it: the decision is
   refused as `incorrect`, appending nothing."
  [{{:keys [target-id body model-provenance request-id]} :command :as ctx}]
  (let [[sheet-id node-id] target-id]
    (or
      (whole-body-refusal ctx :node-instance target-id)
      (learning-decision ctx
       {:command-result/events
        [(es/->event
          {:type :living-description/node-instance-description-updated
           :tags #{[:sheet sheet-id]
                   [:node node-id]
                   [:description-target (logic/stable-uuid-from
                                          (str "node-instance:" sheet-id ":" node-id))]}
           :body (cond-> {:target-type :node-instance
                          :target-id target-id
                          :body body
                          :recorded-at (logic/now-str)
                          :model-provenance model-provenance}
                   (some? request-id) (assoc :request-id request-id))})]}))))

(cp/defcommand :living-description record-tree-description
  "Record (or update) the description for a tree-fingerprint —
   identifying all trees with the same canonical structure. Emits the
   :living-description/tree-description-updated event.

   Once a tree fingerprint (a behavior included) holds claims, no whole body is written to
   it: the decision is refused as `incorrect`, appending nothing. A mint records a behavior as
   claims and writes no whole body."
  [{{:keys [target-id body model-provenance request-id]} :command :as ctx}]
  (or
    (whole-body-refusal ctx :tree-fingerprint target-id)
    (learning-decision ctx
     {:command-result/events
      [(es/->event
        {:type :living-description/tree-description-updated
         :tags #{[:description-target (logic/stable-uuid-from
                                        (str "tree-fingerprint:" target-id))]}
         :body (cond-> {:target-type :tree-fingerprint
                        :target-id target-id
                        :body body
                        :recorded-at (logic/now-str)
                        :model-provenance model-provenance}
                 (some? request-id) (assoc :request-id request-id))})]})))

(cp/defcommand :living-description record-tree-class-description
  "C-Loop-1: record (or update) the description for a tree-class —
   the substrate R-Inject's classifier reads via get-description.
   Distinct from :tree-fingerprint, which keys on canonical-S-expr
   SHAs of observed trees; :tree-class keys on the stable seed UUID
   (or fresh-mint root UUID) the classifier assigns. Emits the same
   :living-description/tree-description-updated event with :target-type :tree-class.

   Once a tree class holds claims, no whole body is written to it: the claims are the
   only writer of its description, and the decision is refused as `incorrect`,
   appending nothing."
  [{{:keys [target-id body model-provenance request-id]} :command :as ctx}]
  (or
    (whole-body-refusal ctx :tree-class target-id)
    (learning-decision ctx
     {:command-result/events
      [(es/->event
        {:type :living-description/tree-description-updated
         :tags #{[:description-target (logic/stable-uuid-from
                                        (str "tree-class:" target-id))]}
         :body (cond-> {:target-type :tree-class
                        :target-id target-id
                        :body body
                        :recorded-at (logic/now-str)
                        :model-provenance model-provenance}
                 (some? request-id) (assoc :request-id request-id))})]})))

(cp/defcommand :living-description record-workflow-description
  "LD-3: record (or update) the TREE SUMMARY of a tracked workflow — keyed by
   the workflow's sheet id. Once a workflow holds claims, no whole body is written to it: the
   decision is refused as `incorrect`, appending nothing. Emits :living-description/tree-description-updated
   with :target-type :workflow, like a tree class's description, so the
   descriptions read model, the re-index state and the consolidation ledger fold
   it as they do every description. It commits, as the other record-*
   commands do, with the learning-ontology writes of the decision (the
   workflow's target, and the workflow class when the tenant's learning
   ontology does not hold it yet)."
  [{{:keys [target-id body model-provenance request-id]} :command :as ctx}]
  (or
    (whole-body-refusal ctx :workflow target-id)
    (learning-decision ctx
     {:command-result/events
     [(es/->event
       {:type :living-description/tree-description-updated
        :tags #{[:sheet target-id]
                [:description-target (logic/stable-uuid-from
                                       (str "workflow:" target-id))]}
        :body (cond-> {:target-type :workflow
                       :target-id target-id
                       :body body
                       :recorded-at (logic/now-str)
                       :model-provenance model-provenance}
                (some? request-id) (assoc :request-id request-id))})]})))

(cp/defcommand :living-description record-claim-deltas
  "CC-1: record a consolidation's proposed claim deltas against a target's
   claim set. Emits :living-description/claim-deltas-recorded.

   Appends under CAS on the claim-set version. The version IS the count of
   claim-set events (claim deltas, merges, deletions) recorded for this
   target, which the descriptions read model holds; the handler compares the
   caller's `:claim-set-version` against it. The tenant's latest event is
   read FIRST, so the version is at least as new as that position, and the
   append's guard is \"no claim-set event for this target after it\". A
   consolidation computed against a stale version writes nothing, and one
   that goes stale between the read and the append loses at the store, rather
   than racing a concurrent consolidation and last-write-winning. Both cost
   what one decision costs, however much history the target has.

   The guard is sound because of two facts. First, event ids follow commit
   order within a tenant: the store assigns them inside the append's own
   serialisation, after the tenant's last committed id, so an event committed
   after the head read here has a greater id and the guard's `:after` sees it,
   and none is ever assigned an id at or below the head after it was read.
   Second, the version read is fresh at call time: `get-claim-set-version`
   asks the projection with an L1 TTL of 0 whatever the model is registered
   with, so it has folded every event up to the head. If it could miss an
   event at or before the head, a stale decision would pass the version check
   and the guard would not see that event either.

   `:metadata` states graph keys (`schemas/target-metadata-keys`) a first consolidation infers.
   They are a `target-metadata-set` decision recorded first, in the same append as the claim
   decision, under its guard: a refused or fully excluded decision leaves no keys behind.

   CC-4 adds the two things that make a REJECTED write observable, since
   both are the same concern and both live on this seam:

   1. The stale-refusal FACT — the spec's `ClaimDeltasRefused`. The
      handler compares the caller's version against the target's current version
      first and emits `:living-description/claim-deltas-refused` (carrying BOTH
      versions) instead of recording. The CAS stays as the authority for
      a consolidation that goes stale between that read and the append:
      that one still loses at the store with ::anom/conflict, and emits
      no fact. Callers that must retry read `:ontology/refused` on the
      result; observers read `get-claim-delta-refusals`.

   2. The evidence guard — the spec's `evidence_is_grounded` precondition
      (see `evidence-grounded?`), applied PER DELTA. A batch keeps its
      grounded deltas and drops only the ungrounded ones, each recorded
      as `:living-description/promotion-evidence-excluded` and readable through
      `get-excluded-evidence`. Rejecting the whole batch (what the
      inert-seam version of this handler did) would be the same
      protection-induced starvation the `claim_exists` decision below
      rejects.

   CC-2 RE-DECISION — no handler-side `claim_exists` guard. The spec's
   `RecordClaimDeltas` has a third precondition, that every non-add delta
   names an existing claim. It stays enforced at the FOLD (an unresolvable
   `:target-claim` merges to nothing) rather than here, and CC-2 makes
   that choice stronger rather than weaker: now that a claim can RETIRE at
   exhausted support, a delta naming a claim that has since left is a
   normal outcome of concurrent learning, not a malformed command.
   Rejecting the command would fail the whole batch — including its valid
   `:add`s — over one stale reference, which is exactly the
   protection-induced starvation ADR 0021 exists to remove. It would also
   make command validity depend on projection freshness. The two
   preconditions that protect the WRITE (`evidence_is_grounded`, the
   claim-set version) are enforced here, where they belong."
  [{{:keys [granularity target-identifier deltas
            evidence-event-count claim-set-version model-provenance
            request-id metadata]} :command
    :as ctx}]
  (let [target-identifier (logic/canonical-target-identifier granularity target-identifier)
        target-uuid (logic/claim-target-uuid granularity target-identifier)
        head (tenant-head ctx)
        current-version (read-models/get-claim-set-version ctx granularity target-identifier)]
    (if (not= claim-set-version current-version)
      {:command-result/events
       [(es/->event
          {:type :living-description/claim-deltas-refused
           :tags #{[:claim-target target-uuid]}
           :body (cond-> {:granularity granularity
                          :target-identifier target-identifier
                          :reason :stale-claim-set
                          :attempted-version claim-set-version
                          :current-version current-version
                          :delta-count (count deltas)
                          :refused-at (logic/now-str)}
                   (some? request-id) (assoc :request-id request-id))})]
       :ontology/refused {:reason :stale-claim-set
                          :attempted-version claim-set-version
                          :current-version current-version}}
      (let [verdicts (mapv #(queries/evidence-verdict (assoc ctx :evidence-target [granularity target-identifier]) %) deltas)
            paired (mapv vector deltas verdicts)
            kept (mapv first (filterv (comp :grounded? second) paired))
            dropped (filterv (comp not :grounded? second) paired)
            exclusion-events
            (mapv (fn [[delta verdict]]
                    (es/->event
                      {:type :living-description/promotion-evidence-excluded
                       :tags #{[:claim-target target-uuid]}
                       :body (cond-> {:granularity granularity
                                      :target-identifier target-identifier
                                      :reason (:reason verdict)
                                      :episodes (vec (:episodes verdict))
                                      :operation (:operation delta)
                                      :kind (:kind delta)
                                      :content (:content delta)
                                      :settled-by (:settled-by verdict)
                                      :excluded-at (logic/now-str)}
                               (some? request-id) (assoc :request-id request-id))}))
                  dropped)]
        (if (empty? kept)
          {:command-result/events exclusion-events}
          (learning-decision ctx
          {:command-result/events
           (into (cond-> []
                   (seq metadata) (conj (logic/target-metadata-set-event granularity target-identifier metadata nil)))
                 (into [(logic/claim-deltas-recorded-event
                          {:granularity granularity :target-identifier target-identifier :deltas kept
                           :evidence-event-count evidence-event-count :claim-set-version claim-set-version
                           :model-provenance model-provenance :request-id request-id
                           :command-id (get-in ctx [:command :command/id])
                           :command-timestamp (get-in ctx [:command :command/timestamp])})]
                       exclusion-events))
           :command-result/cas (logic/claim-set-guard target-uuid head)}))))))

(cp/defcommand :living-description record-tree-enrichment-considered
  "O8: record that the enrichment of a tree class from one Phase-2 tree has
   been decided, whatever the decision was. Emits
   :living-description/tree-enrichment-considered, tagged `[:enriched-tick tick-id]`
   with the Phase-2 tree's tick, so a researcher that has just completed that tree
   can wait for the decision before it reads descriptions again."
  [{{:keys [tick-id class-id]} :command}]
  {:command-result/events
   [(es/->event
      {:type :living-description/tree-enrichment-considered
       :tags #{[:enriched-tick tick-id]}
       :body {:tick-id tick-id
              :class-id class-id
              :considered-at (logic/now-str)}})]})

(cp/defcommand :living-description merge-targets
  "ORC's decision to merge a description target into another of the same granularity, in
   one commit. Emits :living-description/targets-merged carrying the merged-away target's
   fold value, so the survivor's events alone reproduce the merge, then the library's
   merge of the two concepts and the operations that bring the survivor's claims, their
   positions and its description to the merged fold value, prepared together under one
   guard. A target that merges into itself is `incorrect`, and a target absent from the
   learning ontology is `not-found`; neither appends anything. A library anomaly is the
   result."
  [{{:keys [granularity source-identifier survivor-identifier]} :command :as ctx}]
  (let [lctx (dissoc ctx :command)
        ensured (cut-over! lctx)
        source-target [granularity source-identifier]
        survivor-target [granularity survivor-identifier]
        source (when-not (or (:cognitect.anomalies/category ensured) (= source-identifier survivor-identifier))
                 (read-models/read-representation lctx granularity source-identifier))
        survivor (when source (read-models/read-representation lctx granularity survivor-identifier))]
    (cond
      (:cognitect.anomalies/category ensured) ensured

      (= source-identifier survivor-identifier)
      {:cognitect.anomalies/category :cognitect.anomalies/incorrect
       :cognitect.anomalies/message "A description target cannot merge into itself"
       :granularity granularity :target-identifier source-identifier}

      (nil? source)
      {:cognitect.anomalies/category :cognitect.anomalies/not-found
       :cognitect.anomalies/message "The target to merge is not in the learning ontology"
       :granularity granularity :target-identifier source-identifier}

      (nil? survivor)
      {:cognitect.anomalies/category :cognitect.anomalies/not-found
       :cognitect.anomalies/message "The surviving target is not in the learning ontology"
       :granularity granularity :target-identifier survivor-identifier}

      (misnamed-target lctx [source-target survivor-target])
      (logic/misnamed-anomaly (misnamed-target lctx [source-target survivor-target]))

      :else
      (let [prior (target-events lctx [source-target survivor-target])
            event (es/->event
                    {:type :living-description/targets-merged
                     :tags (into #{} (mapcat #(apply logic/learning-target-tags %))
                                 [source-target survivor-target])
                     :body {:granularity granularity
                            :source-identifier source-identifier
                            :survivor-identifier survivor-identifier
                            :source-value (get (logic/target-values prior [source-target]) source-target)
                            :recorded-at (logic/now-str)}})
            merged (get (logic/decision-values prior [event]) survivor-target)
            operations (into [[:merge-concepts {:ontology-id learning/learning-ontology-id
                                                :concept-id (get-in source [:target :concept-id])
                                                :target-concept-id (get-in survivor [:target :concept-id])}]]
                             (logic/representation-operations (logic/merged-representation source survivor)
                                                              granularity survivor-identifier merged))]
        (logic/lifecycle-result event (grain/prepare lctx operations))))))

(cp/defcommand :living-description delete-target
  "ORC's decision to delete a description target with every claim it holds, in one commit.
   Emits :living-description/target-deleted, then the library's deletion of each claim
   concept, live and retired, and last of the target itself, prepared together under one
   guard, so no step leaves a claim without its target. A target absent from the learning
   ontology is `not-found` and appends nothing. A library anomaly is the result."
  [{{:keys [granularity target-identifier]} :command :as ctx}]
  (let [lctx (dissoc ctx :command)
        ensured (cut-over! lctx)
        stored (when-not (:cognitect.anomalies/category ensured)
                 (read-models/read-representation lctx granularity target-identifier))]
    (cond
      (:cognitect.anomalies/category ensured) ensured

      (nil? stored)
      {:cognitect.anomalies/category :cognitect.anomalies/not-found
       :cognitect.anomalies/message "The target to delete is not in the learning ontology"
       :granularity granularity :target-identifier target-identifier}

      (misnamed-target lctx [[granularity target-identifier]])
      (logic/misnamed-anomaly [granularity target-identifier])

      :else
      (let [event (es/->event
                    {:type :living-description/target-deleted
                     :tags (set (logic/learning-target-tags granularity target-identifier))
                     :body {:granularity granularity
                            :target-identifier target-identifier
                            :recorded-at (logic/now-str)}})
            delete (fn [concept-id] [:delete-concept {:ontology-id learning/learning-ontology-id
                                                      :concept-id concept-id}])
            operations (conj (mapv (comp delete :concept-id) (:claims stored))
                             (delete (get-in stored [:target :concept-id])))]
        (logic/lifecycle-result event (grain/prepare lctx operations))))))

(cp/defcommand :living-description set-target-metadata
  "ORC's decision about a target's place in the graph and its name, in one commit. `:metadata`
   states any of the graph keys (`schemas/target-metadata-keys`): what makes the target a
   behavior, its parent tree class or behavior, the shells it composes into, the behaviors an
   observed tree is composed of, its domain label. `:name` is the label of its concept. Emits
   :living-description/target-metadata-set, then the learning-ontology writes of the
   decision, prepared together under one guard like every learning decision. The metadata
   folds into the target's current description, so the kinds and links the learning ontology
   derives from it are those it derives from a body that carries the same keys, and a claim
   assembly carries it forward. The decision states no claim and leaves the claim-set version
   as it is. A decision that states nothing is `incorrect`."
  [{{:keys [granularity target-identifier metadata name]} :command :as ctx}]
  (let [target-identifier (logic/canonical-target-identifier granularity target-identifier)]
    (if (and (empty? metadata) (nil? name))
      {:cognitect.anomalies/category :cognitect.anomalies/incorrect
       :cognitect.anomalies/message "A metadata decision states a graph key or a name"
       :granularity granularity :target-identifier target-identifier}
      (learning-decision ctx
       {:command-result/events
        [(logic/target-metadata-set-event granularity target-identifier metadata name)]}))))

(cp/defcommand :living-description record-consolidation-failure
  "CC-28, the spec's FailureIsVisible: record a reflection call that never
   answered — provider rejection, timeout, exhausted retries, unparseable
   output, caller interruption (SIO-4b). Emits
   :living-description/consolidation-failed.

   ONE command per terminal attempt-set; :attempts carries the count. The
   consolidator dispatches it for every target, a workflow's tree summary
   included. The recent-consolidations read-model folds the event so failures
   consume the same hourly budget successes do (FailuresConsumeBudget)."
  [{{:keys [granularity target-identifier reason error attempts request-id]} :command}]
  {:command-result/events
   [(es/->event
     {:type :living-description/consolidation-failed
      :tags #{[:description-target (logic/description-target-uuid granularity target-identifier)]}
      :body (cond-> {:granularity granularity
                     :target-identifier target-identifier
                     :reason reason
                     :attempts attempts
                     :failed-at (logic/now-str)}
              (some? error) (assoc :error error)
              (some? request-id) (assoc :request-id request-id))})]})

(cp/defcommand :living-description record-relevant-learning-event
  "Record that a source event counts toward a description target, once per
   source event and target: the append is fenced by a CAS on the source event's
   own recorded events, so a source event delivered again (or to concurrent
   handlers) records nothing further. The counters fold these events, so the
   count of any target is auditable from the store."
  [{{:keys [target-type target-id source-event-id]} :command}]
  (let [event (es/->event
                {:type :living-description/relevant-learning-event-recorded
                 :tags #{[:description-target (logic/relevant-learning-target-uuid target-type target-id)]
                         [:learning-source source-event-id]}
                 :body {:target-type target-type
                        :target-id target-id
                        :source-event-id source-event-id
                        :recorded-at (logic/now-str)}})]
    {:command-result/events [event]
     :command-result/cas
     {:types #{:living-description/relevant-learning-event-recorded}
      :tags #{[:learning-source source-event-id]}
      :predicate-fn (fn [existing]
                      (not-any? #(and (= target-type (:target-type %))
                                      (= target-id (:target-id %)))
                                (into [] existing)))}}))

(cp/defcommand :living-description record-consolidation-skip
  "PR-2 (EveryConsolidationRequestYieldsAnOutcome): record a deliberate
   non-write as a durable ANSWER — the budget gate's skip
   (:budget-exhausted, carrying the gate's two numbers), the
   :learning-off skip of a threshold request handled while the learning
   setting is off, and the
   zero-proposal success (:no-operations-proposed, inspection ruling / spec
   tend e8c15571). Emits :living-description/consolidation-skipped — its own event
   type, deliberately NOT a failure record: FailuresConsumeBudget folds
   failure events into the hourly budget, and a budget skip that consumed
   no LLM attempt must not extend the very exhaustion that caused it."
  [{{:keys [target-type target-id reason budget recent-count request-id]} :command}]
  {:command-result/events
   [(es/->event
     {:type :living-description/consolidation-skipped
      :tags #{[:description-target (logic/stable-uuid-from
                                     (str (name target-type) ":" target-id))]}
      :body (cond-> {:target-type target-type
                     :target-id target-id
                     :reason reason
                     :skipped-at (logic/now-str)}
              (some? budget) (assoc :budget budget)
              (some? recent-count) (assoc :recent-count recent-count)
              (some? request-id) (assoc :request-id request-id))})]})

(cp/defcommand :living-description request-consolidation
  "Emit an :living-description/consolidation-requested event for the given target.

   Two paths:

   1. On-demand (:on-demand? true) — always emits. Used by REPL helpers
      and tests that want a consolidation regardless of counter state.

   2. Threshold-driven (:on-demand? false / unset) — uses Grain CAS to
      enforce exactly-once-per-threshold-crossing semantics:

         * Reads the target's lifetime :total relevant-event count and
           configured threshold from read-models.
         * Derives crossing-number = (quot total threshold) — stable
           across all concurrent handlers within the same threshold
           window of source events. The identity names the counter it
           counts (`relevant-learning-counters`): the crossings of the
           counter this one replaced (every completion and occurrence)
           are recorded under their own identity, so a store that holds
           them still requests at the first threshold of relevant events.
         * Tags the event with [:crossing <stable-uuid-from-crossing>]
           and CAS-guards on that tag being absent. The first concurrent
           handler's append succeeds; subsequent handlers' appends get
           ::anom/conflict and emit no event.

      This survives burst-event races where N processor handlers all
      observe delta >= threshold before any prior reset has propagated
      to projections — only the first handler's CAS predicate evaluates
      true at append time inside the event store."
  [{{:keys [target-id target-type on-demand?]} :command :as ctx}]
  (let [target-uuid (logic/stable-uuid-from
                      (str (name target-type) ":" target-id))
        threshold-driven? (not on-demand?)
        crossing-uuid (when threshold-driven?
                        (let [total (read-models/get-consolidation-total
                                      ctx target-type target-id)
                              threshold (read-models/get-consolidation-threshold
                                          ctx target-type)
                              crossing-num (quot total threshold)]
                          (logic/stable-uuid-from
                            (str (name target-type) ":" target-id
                                 ":relevant-learning-counters:crossing-" crossing-num))))
        event (es/->event
                (cond-> {:type :living-description/consolidation-requested
                         :tags (cond-> #{[:description-target target-uuid]}
                                 crossing-uuid (conj [:crossing crossing-uuid]))
                         :body {:target-type target-type
                                :target-id target-id
                                :on-demand? (boolean on-demand?)
                                :requested-at (logic/now-str)}}))]
    (cond-> {:command-result/events [event]}
      threshold-driven?
      (assoc :command-result/cas
             {:types (names/name-types :living-description/consolidation-requested)
              :tags #{[:crossing crossing-uuid]}
              :predicate-fn (fn [existing] (empty? (into [] existing)))}))))

(cp/defcommand :living-description set-consolidation-threshold
  "Set the consolidation threshold for a target-type. Emits
   :living-description/consolidation-threshold-set; the threshold-config read-model
   projects this for runtime threshold lookup."
  [{{:keys [target-type threshold]} :command}]
  {:command-result/events
   [(es/->event
     {:type :living-description/consolidation-threshold-set
      :tags #{[:description-target (logic/stable-uuid-from
                                     (str "threshold:" (name target-type)))]}
      :body {:target-type target-type
             :threshold threshold
             :set-at (logic/now-str)}})]})

(cp/defcommand :living-description set-tree-tracking
  "LD-3: switch tree tracking on or off for one workflow (default off). While
   it is on, and the learning setting is on, each change of one of the
   workflow's node summaries counts toward its tree summary. Switching to the
   state it is already in records nothing, so the switch is idempotent; the
   state is per tenant and replayed from :living-description/tree-tracking-set
   events."
  [{{:keys [sheet-id enabled?]} :command :as ctx}]
  (if (= (boolean enabled?) (read-models/get-tree-tracking? ctx sheet-id))
    {:command-result/events []}
    {:command-result/events
     [(es/->event
       {:type :living-description/tree-tracking-set
        :tags #{[:sheet sheet-id]
                [:description-target (logic/stable-uuid-from
                                       (str "tree-tracking:" sheet-id))]}
        :body {:sheet-id sheet-id
               :enabled? (boolean enabled?)
               :set-at (logic/now-str)}})]}))

(cp/defcommand :living-description set-consolidation-budget
  "C-2a-3c: set the hourly consolidation budget for a target-type.
   Emits :living-description/consolidation-budget-set; the budget-config read-model
   projects this for runtime budget lookup. Default 100/hour applies
   when no override has been set."
  [{{:keys [target-type budget]} :command}]
  {:command-result/events
   [(es/->event
     {:type :living-description/consolidation-budget-set
      :tags #{[:description-target (logic/stable-uuid-from
                                     (str "budget:" (name target-type)))]}
      :body {:target-type target-type
             :budget budget
             :set-at (logic/now-str)}})]})

(cp/defcommand :living-description set-evidence-token-budget
  "PR-1 (ADR 0030): set the consolidator's evidence token budget — the
   predicted-prompt-token bound the newest-first evidence window selection
   respects (spec invariant BoundedReflectionEvidence). GLOBAL, not
   per-target-type. Emits :living-description/evidence-token-budget-set; the
   evidence-token-budget read-model projects it for runtime lookup. The
   DERIVED default (read-models/default-evidence-token-budget) applies when
   no override has been set."
  [{{:keys [budget-tokens]} :command}]
  {:command-result/events
   [(es/->event
     {:type :living-description/evidence-token-budget-set
      :tags #{[:description-target (logic/stable-uuid-from "evidence-token-budget-config")]}
      :body {:budget-tokens budget-tokens
             :set-at (logic/now-str)}})]})

(cp/defcommand :living-description set-evidence-fact-share
  "Set the evidence fact share: the most of a reflection's evidence budget that
   the run facts take when facts and chosen runs together exceed it (spec
   invariant BoundedReflectionEvidence); the chosen runs are guaranteed the rest,
   and space either side leaves unused goes to the other. A number from 0 to 1,
   GLOBAL. Emits :living-description/evidence-fact-share-set; the evidence-fact-share
   read-model projects it. `logic/default-evidence-fact-share` applies when none
   is set."
  [{{:keys [share]} :command}]
  {:command-result/events
   [(es/->event
     {:type :living-description/evidence-fact-share-set
      :tags #{[:description-target (logic/stable-uuid-from "evidence-fact-share-config")]}
      :body {:share share
             :set-at (logic/now-str)}})]})

(cp/defcommand :living-description set-learning-run-selection
  "LD-2: set how many runs of each class (failed, lowest scored, highest
   scored, and optionally the most recent) a reflection receives in full, and
   optionally an overall cap. With :target-type the counts apply to that target
   type; without it, tenant-wide. With :on-demand? true they apply to explicit
   on-demand consolidations (which otherwise fill the budget); without, to
   automatic threshold consolidations. Emits
   :living-description/learning-run-selection-set."
  [{{:keys [target-type failed lowest-scored highest-scored recent cap on-demand?]} :command}]
  {:command-result/events
   [(es/->event
     {:type :living-description/learning-run-selection-set
      :tags #{[:description-target (logic/stable-uuid-from
                                     (str "learning-run-selection:"
                                          (if target-type (name target-type) "tenant")
                                          (when on-demand? ":on-demand")))]}
      :body (cond-> {:failed failed
                     :lowest-scored lowest-scored
                     :highest-scored highest-scored
                     :set-at (logic/now-str)}
              target-type (assoc :target-type target-type)
              (some? recent) (assoc :recent recent)
              (some? cap) (assoc :cap cap)
              on-demand? (assoc :on-demand? true))})]})

(cp/defcommand :living-description record-reflection-evidence-exclusion
  "PR-2 (ADR 0030, spec invariant BoundedReflectionEvidence): record that a
   consolidation's evidence window was CUT by the token budget. ONE compact
   summary event per consolidation-with-exclusions (see the event schema for
   the volume argument); the consolidator dispatches it only when the
   excluded half is non-empty, so a zero-exclusion consolidation emits
   nothing. LD-2: the record also carries the chosen-run counts and the
   identity and size of every chosen run narrowed or left out. Emits
   :living-description/reflection-evidence-excluded."
  [{{:keys [target-type target-id budget-tokens selected-count excluded-count
            predicted-prompt-tokens oldest-excluded-at newest-excluded-at
            request-id chosen-run-count chosen-runs-included chosen-runs-excluded
            chosen-runs-narrowed excluded-runs narrowed-runs]} :command}]
  {:command-result/events
   [(es/->event
     {:type :living-description/reflection-evidence-excluded
      :tags #{[:description-target (logic/stable-uuid-from
                                     (str (name target-type) ":" target-id))]}
      :body (cond-> {:target-type target-type
                     :target-id target-id
                     :budget-tokens budget-tokens
                     :selected-count selected-count
                     :excluded-count excluded-count
                     :predicted-prompt-tokens predicted-prompt-tokens
                     :oldest-excluded-at oldest-excluded-at
                     :newest-excluded-at newest-excluded-at
                     :excluded-at (logic/now-str)}
              (some? request-id) (assoc :request-id request-id)
              (some? chosen-run-count) (assoc :chosen-run-count chosen-run-count)
              (some? chosen-runs-included) (assoc :chosen-runs-included chosen-runs-included)
              (some? chosen-runs-excluded) (assoc :chosen-runs-excluded chosen-runs-excluded)
              (some? chosen-runs-narrowed) (assoc :chosen-runs-narrowed chosen-runs-narrowed)
              (some? excluded-runs) (assoc :excluded-runs excluded-runs)
              (some? narrowed-runs) (assoc :narrowed-runs narrowed-runs))})]})

(cp/defcommand :classification assign-task-class
  "C-2c-2 + C-2d-2: record an auto-classification decision. Takes the
   result of `ontology/classify-task` plus the (source-sheet-id,
   source-tick-id, source-node-id) provenance triple and emits
   :classification/task-classified once per (source-sheet-id, source-tick-id)
   occurrence. The classification machinery (classify-task) is pure and
   runs upstream in the executor wedge.

   C-2d-2 — optional :parent-tree-id forwarded from the walk-down
   classifier when the result is a deep match or fresh-mint under a
   matched ancestor. Omitted on top-level matches and when walk-down
   is disabled."
  [{{:keys [source-sheet-id source-tick-id source-node-id
            assigned-tree-id confidence top-candidates reasoning
            was-fresh-mint? parent-tree-id rerank-failed?
            behavioral-subtrees ranked-candidates assigned-via outcome
            researcher-ownership-epoch classification-context
            domain-verdict domain-label domain-children-considered
            domain-deferral domain-selection merge-verdict walk-down-stopped]} :command
    :keys [event-store tenant-id]}]
  (let [existing (es/read event-store
                          {:tenant-id tenant-id
                           :types (names/name-types :classification/task-classified)
                           :tags #{[:tick source-tick-id]}})]
    (if (logic/classification-assigned-for-occurrence?
         existing source-sheet-id source-tick-id)
      {:command-result/events []}
      {:command-result/events
       [(es/->event
         {:type :classification/task-classified
          :tags (into #{[:tick source-tick-id]
                        [:description-target assigned-tree-id]}
                      (map (fn [behavior-id] [:description-target behavior-id]))
                      (logic/assigned-behavior-ids {:behavioral-subtrees behavioral-subtrees}))
          :body (cond-> {:source-sheet-id source-sheet-id
                         :source-tick-id source-tick-id
                         :source-node-id source-node-id
                         :assigned-tree-id assigned-tree-id
                         :confidence confidence
                         :top-candidates top-candidates
                         :reasoning reasoning
                         :classified-at (logic/now-str)
                         :was-fresh-mint? was-fresh-mint?}
                  (some? researcher-ownership-epoch)
                  (assoc :researcher-ownership-epoch researcher-ownership-epoch)
                  (some? classification-context)
                  (assoc :classification-context classification-context)
                  parent-tree-id (assoc :parent-tree-id parent-tree-id)
                  (some? rerank-failed?) (assoc :rerank-failed? rerank-failed?)
                  (some? behavioral-subtrees)
                  (assoc :behavioral-subtrees behavioral-subtrees)
                  (some? ranked-candidates)
                  (assoc :ranked-candidates ranked-candidates)
                  (some? assigned-via)
                  (assoc :assigned-via assigned-via)
                  (some? outcome)
                  (assoc :outcome outcome)
                  (some? domain-verdict)
                  (assoc :domain-verdict domain-verdict)
                  (some? domain-label)
                  (assoc :domain-label domain-label)
                  (some? domain-children-considered)
                  (assoc :domain-children-considered domain-children-considered)
                  (some? domain-deferral)
                  (assoc :domain-deferral domain-deferral)
                  (some? domain-selection)
                  (assoc :domain-selection domain-selection)
                  (some? merge-verdict)
                  (assoc :merge-verdict merge-verdict)
                  (some? walk-down-stopped)
                  (assoc :walk-down-stopped walk-down-stopped))})]
       :command-result/cas
       (logic/task-classification-occurrence-cas
        source-sheet-id source-tick-id source-node-id
        researcher-ownership-epoch)})))

(cp/defcommand :harvest record-tree-class-occurrence
  "RR-19: record the one recurrence fact for a classified researcher
   campaign after it reaches success, failure, or timeout. The closed schema
   excludes blocked, cancelled, and abandoned endings. Campaign identity is
   [source-sheet-id source-tick-id]; retries with fresh command ids are
   successful no-ops, and append-time CAS makes concurrent contenders
   first-writer-wins. The handler accepts only a matching durable
   classification and exact terminal researcher completion; callers cannot
   manufacture recurrence by naming an unverified verdict."
  [{{:keys [source-sheet-id source-tick-id source-node-id
            source-completion-event-id
            assigned-tree-id verdict]} :command
    :keys [event-store tenant-id]}]
  (let [existing (into []
                       (es/read event-store
                                {:tenant-id tenant-id
                                 :types (into (names/name-types :harvest/tree-class-occurrence-recorded
                                                           :classification/task-classified)
                                              #{:sheet/tick-cancelled :sheet/tree-tick-completed :sheet/node-execution-completed})
                                 :tags #{[:tick source-tick-id]}}))]
    (if-not (logic/occurrence-admissible?
             existing source-sheet-id source-tick-id source-node-id
             source-completion-event-id assigned-tree-id verdict)
      {:command-result/events []}
      {:command-result/events
       [(es/->event
         {:type :harvest/tree-class-occurrence-recorded
          :tags #{[:tick source-tick-id]
                  [:node source-node-id]
                  [:description-target assigned-tree-id]}
          :body {:source-sheet-id source-sheet-id
                 :source-tick-id source-tick-id
                 :source-node-id source-node-id
                 :source-completion-event-id source-completion-event-id
                 :assigned-tree-id assigned-tree-id
                 :verdict verdict
                 :recorded-at (logic/now-str)}})]
       :command-result/cas
       (logic/tree-class-occurrence-cas
        source-sheet-id source-tick-id source-node-id
        source-completion-event-id assigned-tree-id verdict)})))

(cp/defcommand :harvest report-shape-coherence
  "RR-21 (rule ReportSuccessfulShapeCoherence): after EVERY
   :harvest/tree-class-occurrence-recorded verdict (no threshold — this is
   not the harvest gate), record the class's winning-shape coherence measure
   durably: distinct successful terminal shapes divided by successful
   campaigns, one winning shape per successful campaign (the LAST
   `:status :success` Phase-2 bookend in durable order; see
   `harvest/winning-shape-coherence`). Report-only rollout (ADR 0029 dossier
   G11): this axis has never been witnessed, so it is computed and reported
   without ever gating promotion — see `harvest/harvest-candidate?`.

   INSPECTION FINDING (reproduced, fixed): both `:verdict-occurrences` and the
   coherence measure are bounded to `source-occurrence-event-id` — the
   triggering occurrence event's OWN `:event/id` (UUIDv7, durably time-
   ordered) — via `harvest/class-occurrences-through` /
   `harvest/winning-shape-coherence`'s 4-arity. Computing either number from
   the event store's CURRENT state at PROCESSING time is a scheduling-
   dependent race, not a measure of the occurrence being reported on: a
   backlog (several verdicts landing before the handler processes any of
   them, or delivered out of the handler's own pace) made every report read
   back the FINAL count/ratio instead of its own durable position. Both
   numbers are derived from the SAME bounded snapshot, so they can never
   disagree with each other about 'as of when'.

   Idempotent per occurrence — [tree-class source-sheet-id source-tick-id]:
   retries with fresh command ids are successful no-ops, and append-time CAS
   makes concurrent contenders first-writer-wins, mirroring RR-19's
   `record-tree-class-occurrence`."
  [{{:keys [tree-class source-sheet-id source-tick-id source-occurrence-event-id]} :command
    :keys [event-store tenant-id] :as ctx}]
  (let [existing (into []
                       (es/read event-store
                                {:tenant-id tenant-id
                                 :types (names/name-types :harvest/shape-coherence-reported)
                                 :tags #{[:tick source-tick-id]}}))]
    (if (logic/shape-coherence-reported? existing tree-class source-sheet-id source-tick-id)
      {:command-result/events []}
      (let [verdict-occurrences (count (queries/class-occurrences-through
                                         ctx tree-class source-occurrence-event-id))
            {:keys [successful-campaigns successful-shape-observations
                    distinct-successful-shapes ratio status]}
            (queries/winning-shape-coherence
             ctx tree-class logic/default-harvest-config source-occurrence-event-id)]
        {:command-result/events
         [(es/->event
           {:type :harvest/shape-coherence-reported
            :tags #{[:tick source-tick-id] [:description-target tree-class]}
            :body {:tree-class tree-class
                   :source-sheet-id source-sheet-id
                   :source-tick-id source-tick-id
                   :source-occurrence-event-id source-occurrence-event-id
                   :verdict-occurrences verdict-occurrences
                   :successful-campaigns successful-campaigns
                   :successful-shape-observations successful-shape-observations
                   :distinct-successful-shapes distinct-successful-shapes
                   :ratio ratio
                   :status status
                   :maximum-shape-ratio (:max-shapes-ratio logic/default-harvest-config)
                   :recorded-at (logic/now-str)}})]
         :command-result/cas
         (logic/shape-coherence-report-cas tree-class source-sheet-id source-tick-id)}))))

(cp/defcommand :classification record-task-classification-deferral
  "CC-23, the spec's DeferralIsVisible: record a classification that
   DEFERRED on an axis. On the fitness axes (:colbert-fallback,
   :timeout-fallback) the semantic reranker fell back, fitness is unknown,
   and the wedge withholds assignment. On the domain axis
   (:domain-coverage, RS-3) the verdict could not be resolved: the
   structural assignment STANDS and this deferral rides beside it for the
   same occurrence — at most once per occurrence (a retried tick emits
   nothing new). 'Uncertain' and 'nothing happened' are different facts;
   counting :classification/task-classification-deferred events PARTITIONED BY
   :fallback-source is the per-axis deferral rate, never an inference from
   missing :classification/task-classified events and never a count that mixes
   the axes.

   ONE command per deferred axis, dispatched by the classify CALL SITE (the
   C-2c-2 wedge) — the classify fn itself stays a pure decision fn. A
   fitness-axis deferral structurally cannot ride
   :classification/assign-task-class (it REQUIRES an :assigned-tree-id), which is
   why this is its own command + event.

   The [:tick source-tick-id] tag mirrors :classification/task-classified so a
   tick's outcome is one tag-query away — a tick may carry an assignment
   AND a domain-axis deferral."
  [{{:keys [source-sheet-id source-tick-id source-node-id
            fallback-source ranked-candidates reasoning
            researcher-ownership-epoch classification-context]} :command
    :keys [event-store tenant-id]}]
  (if (and (= :domain-coverage fallback-source)
           (logic/domain-deferral-recorded-for-occurrence?
            (into [] (es/read event-store
                              {:tenant-id tenant-id
                               :types (names/name-types :classification/task-classification-deferred)
                               :tags #{[:tick source-tick-id]}}))
            source-sheet-id source-tick-id))
    {:command-result/events []}
  (cond->
   {:command-result/events
    [(es/->event
     {:type :classification/task-classification-deferred
      :tags #{[:tick source-tick-id]}
      :body (cond-> {:source-sheet-id source-sheet-id
                     :source-tick-id source-tick-id
                     :source-node-id source-node-id
                     :fallback-source fallback-source
                     :ranked-candidates ranked-candidates
                     :reasoning reasoning
                     :deferred-at (logic/now-str)}
              (some? researcher-ownership-epoch)
              (assoc :researcher-ownership-epoch researcher-ownership-epoch)
              (some? classification-context)
              (assoc :classification-context classification-context))})]}
   (some? researcher-ownership-epoch)
   (assoc :command-result/cas
          (logic/active-researcher-classification-cas
           source-tick-id source-node-id researcher-ownership-epoch)))))

(defn- copied-claims
  "The claims a harvest copies from the tree class `class-id` into the behavior `target-id`:
   every claim of the class that is not retired, as it stands, under an identity derived from
   the decision, `command-id` and `command-timestamp`."
  [ctx class-id target-id command-id command-timestamp]
  (into []
        (map-indexed (fn [idx claim]
                       (assoc claim :claim-id (logic/derived-claim-id :tree-fingerprint target-id
                                                                      command-id command-timestamp idx))))
        (read-models/learning-claims ctx :tree-class class-id)))

(cp/defcommand :classification mint-behavioral-subtree
  "R05c: mint a new behavioral-subtree concept, born as claims. One decision records, in one
   append: the audit-trail event (:provenance is MANDATORY, never defaulted: mixing
   agent-minted and human-authored entries breaks the audit trail for future C-3 review
   queues), the behavior's graph metadata and name by `target-metadata-set` (its scope, parent,
   the shells it composes into, its domain label, and the summary it was minted with, which is
   its description text until learned claims accrue), and its knowledge as claims: authored for
   a human, agent-minted (candidates that count toward support and never validate alone) for
   the researcher's mint, and, for a harvest, a copy of the claims of the tree class it
   is harvested from that are not retired (`claims-copied`). The body is the input shape the
   sandbox teaches; a confidence or an evidence count it states is accepted and ignored, and a
   behavior never holds a whole body.

   A harvest of a class that holds no claims records nothing. A mint of a name and parent that already exists records nothing, whether the behavior holds
   claims or a whole body its cutover converts: the result carries its `:target-id`. The
   decision is guarded by the claim set of the behavior, by the mint of its target (which covers the existence it read), and by the harvest crossing or the
   researcher's logical action it is made for."
  [{{:keys [name body parent-behavior provenance
            minted-by-sheet-id minted-by-tick-id
            harvested-from-tree-class logical-action-identity
            attempt-identity researcher-iteration
            attempt-ordinal ownership-epoch]
     command-id :command/id command-timestamp :command/timestamp} :command
    :as ctx}]
  (when (and harvested-from-tree-class logical-action-identity)
    (throw (ex-info
            (str "mint-behavioral-subtree cannot combine the harvested "
                 "tree-class fence with a researcher logical-action fence")
            {:cognitect.anomalies/category :cognitect.anomalies/incorrect
             :harvested-from-tree-class harvested-from-tree-class
             :logical-action-identity logical-action-identity})))
  (let [body-scope (:scope body)]
    (when (and (some? body-scope) (not= body-scope :behavioral-subtree))
      (throw (ex-info
               (str "mint-behavioral-subtree rejects body with :scope " body-scope
                    "; mint affordance only routes to :behavioral-subtree.")
               {:cognitect.anomalies/category :cognitect.anomalies/incorrect
                :body-scope body-scope}))))
  (let [category :cognitect.anomalies/category
        lctx (dissoc ctx :command)
        target-id (logic/minted-behavior-id name parent-behavior)
        data {:target-id target-id}
        ensured (learning-ontology! lctx)
        head (when-not (category ensured) (tenant-head lctx))]
    (cond
      (category ensured) ensured

      (some? (read-models/learning-current-description lctx :tree-fingerprint target-id))
      {:command-result/events [] :command-result/data data}

      (and harvested-from-tree-class
           (empty? (read-models/learning-claims lctx :tree-class harvested-from-tree-class)))
      {:command-result/events [] :command-result/data data}

      :else
      (let [minted-at (logic/now-str)
            stamped-body (logic/minted-behavior-body body parent-behavior)
            harvest-crossing (when harvested-from-tree-class
                               (second (logic/harvested-tree-class-tag harvested-from-tree-class)))
            logical-action-tag (when logical-action-identity
                                 (logic/researcher-logical-action-tag logical-action-identity))
            class-current (when harvested-from-tree-class
                            (read-models/learning-current-description lctx :tree-class harvested-from-tree-class))
            copied (when harvested-from-tree-class
                     (copied-claims lctx harvested-from-tree-class target-id command-id command-timestamp))
            deltas (when-not harvested-from-tree-class (logic/birth-claim-deltas stamped-body provenance))
            minted-summary (or (:authored-summary class-current) (when-not harvested-from-tree-class (:summary body)))
            metadata (cond-> (select-keys stamped-body schemas/target-metadata-keys)
                       (not (str/blank? minted-summary)) (assoc :authored-summary minted-summary))
            decision (es/->event
                       {:type :classification/behavioral-subtree-minted
                        :tags (cond-> #{[:behavioral-subtree-minted target-id]}
                                harvest-crossing (conj [:harvested-tree-class harvest-crossing])
                                logical-action-tag (conj logical-action-tag))
                        :body (cond-> {:target-id target-id
                                       :name name
                                       :provenance provenance
                                       :minted-at minted-at}
                                parent-behavior   (assoc :parent-behavior parent-behavior)
                                minted-by-sheet-id (assoc :minted-by-sheet-id minted-by-sheet-id)
                                minted-by-tick-id  (assoc :minted-by-tick-id minted-by-tick-id)
                                logical-action-identity
                                (assoc :logical-action-identity logical-action-identity
                                       :attempt-identity attempt-identity
                                       :researcher-iteration researcher-iteration)
                                (some? attempt-ordinal) (assoc :attempt-ordinal attempt-ordinal)
                                (some? ownership-epoch) (assoc :ownership-epoch ownership-epoch)
                                harvested-from-tree-class (assoc :harvested-from-tree-class
                                                                 harvested-from-tree-class))})
            claims-event (cond
                           (seq copied)
                           (es/->event
                             {:type :living-description/claims-copied
                              :tags #{[:claim-target (logic/claim-target-uuid :tree-fingerprint target-id)]}
                              :body {:granularity :tree-fingerprint
                                     :target-identifier target-id
                                     :source-granularity :tree-class
                                     :source-identifier harvested-from-tree-class
                                     :claims copied
                                     :evidence-event-count (or (:consolidated-from-event-count body) 0)
                                     :recorded-at minted-at}})

                           (seq deltas)
                           (logic/claim-deltas-recorded-event
                             {:granularity :tree-fingerprint :target-identifier target-id :deltas deltas
                              :evidence-event-count 0 :claim-set-version 0
                              :command-id command-id :command-timestamp command-timestamp
                              :recorded-at minted-at}))]
        (learning-decision
          ctx
          {:command-result/events
           (cond-> [decision (logic/target-metadata-set-event :tree-fingerprint target-id metadata name minted-at)]
             claims-event (conj claims-event))
           :command-result/data data
           :command-result/cas
           (all-guards ctx
                       (logic/claim-set-guard (logic/claim-target-uuid :tree-fingerprint target-id) head)
                       (cond-> {:types (names/name-types :classification/behavioral-subtree-minted)
                                :tags #{[:behavioral-subtree-minted target-id]}
                                :predicate-fn logic/no-events?}
                         head (assoc :after head))
                       (when harvest-crossing
                         {:types (names/name-types :classification/behavioral-subtree-minted)
                          :tags #{[:harvested-tree-class harvest-crossing]}
                          :predicate-fn logic/no-events?})
                       (when logical-action-tag
                         {:types (names/name-types :classification/behavioral-subtree-minted)
                          :tags #{logical-action-tag}
                          :predicate-fn logic/no-events?}))})))))

;; --- Legacy command names ---

(defn register-legacy-command-aliases!
  "Every command above is registered under the name of the mechanism that owns
   it. orc-sessions and any stored caller still send the earlier :ontology/*
   names, so register each mapped legacy command name against the SAME handler
   as its new name. The legacy command schemas are registered from the same
   alias table (interface/schemas.clj), and a legacy command emits the new
   event names. Idempotent."
  []
  (let [registry (cp/global-command-registry)]
    (doseq [[legacy current] (:commands names/name-aliases)
            :let [entry (get registry current)]]
      (assert entry (str current " must be registered before its alias " legacy))
      (cp/register-command! legacy
                            (:handler-fn entry)
                            (into {}
                                  (remove (fn [[k _]] (= "definition" (namespace k))))
                                  (dissoc entry :handler-fn))))))

(register-legacy-command-aliases!)
