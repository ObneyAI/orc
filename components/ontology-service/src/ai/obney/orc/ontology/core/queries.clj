(ns ai.obney.orc.ontology.core.queries
  "Ontology queries and the services that read projected state."
  (:require [ai.obney.orc.orc-service.interface :as names]
            [ai.obney.ontology.interface :as ontology-lib]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.integrations.interface :as integrations]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [clojure.set :as set]
            [clojure.string :as str]
            [com.brunobonacci.mulog :as u]
            [malli.core :as m]
            [malli.error :as me]))

;; --- Claim search ---

(def ^:private claim-kinds-by-property
  "The claim kind each kind relationship stands for."
  (set/map-invert learning/claim-properties))

(defn- family-scope-uris
  "The target URIs of a domain family: the family's own, its sub-families (the concepts that
   reach it through `skos:broader`, transitively, by the library's `descendants`), and the
   observed trees that are `learning:instanceOf` any of them. Two library reads, whatever the
   size of the family."
  [ctx family-id]
  (let [family-uri (logic/learning-target-uri :tree-class family-id)
        subs (logic/checked-graph-result
              (ontology-lib/descendants ctx learning/learning-ontology-id
                                        {:concept family-uri :properties ["skos:broader"]}))
        families (into [family-uri] (map :uri) subs)]
    (into families
          (map :source-uri)
          (logic/checked-graph-result
           (ontology-lib/get-relationships ctx learning/learning-ontology-id
                                           {:property learning/instance-of-property
                                            :concepts families
                                            :direction :incoming})))))

(defn- claim-search-requirements
  "The library's `:related` and `:attributes` requirements of a claim search, so that every
   narrowing is made at the source, before ranking."
  [ctx {:keys [kind targets family status include-retired?]}]
  (let [kinds (when kind (if (set? kind) kind #{kind}))
        unknown (remove learning/claim-properties (sort kinds))
        _ (when (seq unknown)
            (throw (ex-info (str "Unknown claim kind " (pr-str (first unknown)))
                            {:kind (first unknown) :kinds (keys learning/claim-properties)})))
        requirement (if kinds
                      {:properties (mapv learning/claim-properties (sort kinds))}
                      {:property learning/description-claim-property})
        scopes (cond-> []
                 (seq targets) (conj (mapv (fn [[granularity id]] (logic/learning-target-uri granularity id)) targets))
                 family (conj (family-scope-uris ctx family)))
        related (if (seq scopes)
                  (mapv (fn [uris] (assoc requirement :direction :incoming :concepts (vec (distinct uris)))) scopes)
                  (if kinds [(assoc requirement :direction :incoming)] []))]
    (when-not (contains? #{nil :validated :candidate} status)
      (throw (ex-info "Unknown claim status" {:status status})))
    {:related related
     :attributes (cond-> []
                   status (conj {:path [:status] :values [status]})
                   (not include-retired?) (conj {:path [:retired?] :values [nil false]}))}))

(defn- claim-rows
  "The rows of a claim search's hits: each hit's claim, with the kind and the target read from
   the claims' incoming relationships in one batch."
  [ctx hits]
  (let [uris (mapv :uri hits)
        links (into {}
                    (map (juxt :target-uri identity))
                    (logic/checked-graph-result
                     (ontology-lib/get-relationships ctx learning/learning-ontology-id
                                                     {:property learning/description-claim-property
                                                      :concepts uris :direction :incoming})))]
    (into []
          (map-indexed
           (fn [i hit]
             (let [link (get links (:uri hit))
                   [granularity target-id] (when link (logic/learning-target-ref (:source-uri link)))
                   attributes (:attributes hit)]
               {:claim-id (:claim-id attributes)
                :kind (get claim-kinds-by-property (:predicate link))
                :content (:description hit)
                :granularity granularity
                :target-id target-id
                :status (:status attributes)
                :support (:support attributes)
                :retired? (boolean (:retired? attributes))
                :matching-passage (get-in hit [:best-passage :text])
                :score (get-in hit [:signal-scores :late-interaction])
                :rank (inc i)})))
          hits)))

(defn search-claims
  "The top-`k` claims for `query`, ranked by the late-interaction match of the claim's text,
   through the library's claim index (`logic/claim-index-id` in `:ontology/indexes`). Every
   narrowing is made at the source, before ranking, so the result is the top `k` of what was
   asked for, ranked 1 to `k`, whatever else the index holds.

   Options: `:query` (required), `:k` (default 10), `:kind` (one kind of the keys of
   `learning/claim-properties`, or a set of them: any of the kinds counts), `:targets` (a collection of `[granularity target-id]`),
   `:family` (the id of a domain family: the claims of the family, of its sub-families
   transitively, and of the observed trees that are instances of any of them), `:status` (`:validated` or `:candidate`) and `:include-retired?` (retired
   claims are excluded unless true). A context that defines no claim index, and a tenant with no
   learning ontology, give []. A `:k` that is not a positive integer is refused, with or without
   an index: `ex-info` with `:cognitect.anomalies/incorrect`."
  [ctx {:keys [query k] :or {k 10} :as options}]
  (logic/require-positive-limit! options)
  (if-not (contains? (:ontology/indexes ctx) logic/claim-index-id)
    (do (u/log :ai.obney.orc.ontology.interface/search-claims-cold-no-index :query query
               :note "The context defines no claim index. Returning empty results.")
        [])
    (let [{:keys [related attributes]} (claim-search-requirements ctx options)
          result (ontology-lib/search ctx learning/learning-ontology-id
                                      (cond-> {:query-text query :signals #{:late-interaction}
                                               :late-interaction-index logic/claim-index-id :limit k}
                                        (seq related) (assoc :related related)
                                        (seq attributes) (assoc :attributes attributes)))]
      (if (= :cognitect.anomalies/not-found (:cognitect.anomalies/category result))
        []
        (let [hits (vec (logic/checked-graph-result result))]
          (if (seq hits) (claim-rows ctx hits) []))))))

;; --- Interface ---

(defn get-behavior-mint-by-logical-action
  "Return the durable winning mint event for one researcher logical action."
  [ctx logical-action-identity]
  (reduce
   (fn [found event]
     (if (= logical-action-identity (:logical-action-identity event))
       event
       found))
   nil
   (es/read
    (:event-store ctx)
    {:tenant-id (:tenant-id ctx)
     :types (names/name-types :classification/behavioral-subtree-minted)
     :tags #{(logic/researcher-logical-action-tag
              logical-action-identity)}})))

(defn behavior-mint-provenance
  "RR-24: return the researcher attempt provenance recorded on one minted
   behavior — {:iteration-index n :attempt-ordinal n :ownership-epoch n
   :first-attempt? bool} — or nil when the mint carries no researcher
   provenance (a hand-authored or harvested mint, or a pre-RR-24 event that
   predates these fields).

   :first-attempt? is true only when the recorded attempt was the campaign's
   very first attempt (attempt-ordinal 0) on its very first ownership epoch
   (ownership-epoch 1) — a late fallback (a higher attempt ordinal) and a
   first attempt made by a NEW owner after a lease handoff (a higher
   ownership epoch) both carry materially less evidentiary weight than a
   confident, uncontested first try."
  [ctx target-id]
  (when-let [{:keys [researcher-iteration attempt-ordinal ownership-epoch]}
             (reduce
              (fn [found event]
                (if (= target-id (:target-id event)) event found))
              nil
              (es/read
               (:event-store ctx)
               {:tenant-id (:tenant-id ctx)
                :types (names/name-types :classification/behavioral-subtree-minted)
                :tags #{[:behavioral-subtree-minted target-id]}}))]
    (when (and (some? attempt-ordinal) (some? ownership-epoch))
      {:iteration-index researcher-iteration
       :attempt-ordinal attempt-ordinal
       :ownership-epoch ownership-epoch
       :first-attempt? (and (= 0 attempt-ordinal) (= 1 ownership-epoch))})))

(defn- resolve-evidence-source
  "Return `{:body :granularity :target-id}` for the candidate's Living
   Description, fetched from the RIGHT read-model scope. Tries the candidate's
   stated granularity, then :tree-fingerprint, then :tree-class (deduped).
   Returns nil if no scope carries a body.

   CC-9a: this returns the RESOLVED SCOPE, not just the body, because the
   enforcement gate below must read the claim set of the very target the body
   came from. Resolving a body from one scope and its claims from another
   would silently mismatch them — and the failure mode would be an EMPTY
   enforcing set, i.e. a target that quietly stops enforcing."
  [ctx granularity target-id]
  (let [tid (logic/coerce-evidence-target-id target-id)]
    (some (fn [scope]
            (when scope
              (when-let [body (read-models/learning-current-description ctx scope tid)]
                {:body body :granularity scope :target-id tid})))
          (distinct [granularity :tree-fingerprint :tree-class]))))

(defn- enforcing-avoid-strings
  "CC-9a (ADR 0022, `invariant.OnlyValidatedClaimsEnforce`) — THE ENFORCEMENT
   GATE: the subset of a target's negative signals that has EARNED the right
   to suppress retrieval.

   Returns nil for a target with NO claims — the legacy corpus, which is every
   live target until CC-12 migrates it. nil means 'no claim set to gate on',
   and EL-5's `avoid-strings` then reads the body exactly as it did before, so
   a wholesale-recorded body keeps enforcing its guards unchanged. A CLAIM-BACKED
   target returns a vector, possibly EMPTY — and empty means 'nothing here has
   earned enforcement', which is a different statement from nil.

   Both doors, from one source. `assemble-body` puts a `:guard` claim's
   `:content` into the body-level `:avoid-when` and a `:weakness` claim's
   `:context-guard` into that weakness's `:avoid-when`; EL-5's `avoid-strings`
   unions the two. So the gate has to reproduce that union over
   `get-enforcing-claims` — narrowing only the body-level list would leave the
   per-weakness guards as an open second door for exactly the same unproven
   claim."
  [ctx granularity target-id]
  (when (seq (read-models/learning-claims ctx granularity target-id))
    (into []
          (comp (keep (fn [{:keys [kind content context-guard]}]
                        (case kind
                          :guard    content
                          :weakness context-guard
                          nil)))
                (distinct))
          (read-models/learning-enforcing-claims ctx granularity target-id))))

(defn- enrich-candidate-evidence
  "Add :avoid-when (top-level body guards + per-weakness guards) and compact
   :strengths/:weaknesses from the candidate's body to the candidate map.
   No-op (returns the candidate unchanged) when no body is found — the
   reranker simply sees the summary, as before.

   CC-9a: this is where VISIBLE and ENFORCING split. `:avoid-when` and
   `:weaknesses` keep carrying everything the body carries — the reranker
   still reads every caution the target has recorded, proven or not. The
   penalty's negative signal is stamped SEPARATELY, under
   `::domain-penalty/enforcing-avoid-when`, from `get-enforcing-claims`. This
   seam is the one place both facts are in scope: the body (what to show) and
   the claim set behind it (what has earned the right to act)."
  [ctx c]
  (let [{:keys [granularity target-id]} (:document-metadata c)
        source (resolve-evidence-source ctx granularity target-id)
        body (:body source)
        weaknesses (:weaknesses body)
        per-weakness-guards (into [] (keep :avoid-when) weaknesses)
        avoid-when (vec (distinct (concat (:avoid-when body) per-weakness-guards)))
        enforcing (when source
                    (enforcing-avoid-strings ctx (:granularity source) (:target-id source)))
        existing-children (when (= :tree-class granularity)
                            (logic/existing-domain-child-labels ctx target-id))]
    (cond-> c
      (seq existing-children) (assoc :existing-domain-children existing-children)
      (some? enforcing) (assoc :ai.obney.orc.ontology.core.domain-penalty/enforcing-avoid-when enforcing)
      (seq avoid-when)        (assoc :avoid-when avoid-when)
      (seq (:strengths body)) (assoc :strengths (logic/compact-strengths (:strengths body)))
      (seq weaknesses)        (assoc :weaknesses (logic/compact-weaknesses weaknesses))
      (:parent-behavior body) (assoc :ai.obney.orc.ontology.interface/parent-behavior (:parent-behavior body)))))

(defn- apply-rerank
  "JOIN the reranker's delta output back to the original ColBERT
   candidates on :document-id, returning the top-N in the reranker's
   order. Each result carries the original ColBERT fields PLUS
   :reasoning, :fitness-score, and :rerank-source from the reranker.

   EL-2: before reranking, each candidate is enriched with its body's
   judge-grounded evidence (:avoid-when + compact strengths/weaknesses) so
   the reranker can weight DOMAIN fit, not just structural shape. The JOIN
   below still keys on the ORIGINAL candidates, so the enrichment is
   input-only — the returned result shape is unchanged.

   R01: each result is stamped with :rerank-source. On the success
   path the value is :reranker. On the fallback path (reranker threw,
   returned nil, or returned empty) the value is :colbert-fallback
   AND :fitness-score/:reasoning are explicitly nil so downstream
   `(or (:fitness-score x) 0.0)` short-circuits don't mask the
   absence.

   RR-1 (ADR 0020): the fallback path now distinguishes WHY it fired.
   Reached because the rerank call timed out AND its one retry also timed
   out (`reranker/timed-out?`) → :timeout-fallback. Reached because the
   reranker threw / returned nil / returned empty → :colbert-fallback, as
   before. The downstream ACTION is identical for both (ADR 0015's
   detect-and-defer :outcome :uncertain) — this only sharpens what the
   measurement code can observe: 'infra was slow' vs 'the reranker could
   not rank'.

   EL-5 (ADR 0016): AFTER the JOIN, the reranker's :fitness-score is
   passed through the deterministic CONTRASTIVE domain penalty
   (domain-penalty/penalize-candidates). The JOIN below keys back onto
   the ENRICHED candidates (not the raw ColBERT ones) so the penalty
   pass can read each candidate's :avoid-when (negative signal) +
   :good-when (positive signal) — the same EL-2 evidence — and
   bite DETERMINISTICALLY where the LLM ignored the veto. The penalty
   re-sorts by the new fitness BEFORE (take k …). Output contract
   ({:document-id :reasoning :fitness-score}) is UNCHANGED (the extra
   :domain-penalty/:cos-* keys are additive observability).

   CC-16 (ADR 0026 + ADR 0027): the positive signal is now the `:good-when`
   strings ALONE — `:content` (the whole indexed description) was competing
   with its own guard for the shared batch-relative normalizer. BOTH readings
   are computed on every pass at zero extra cost and stamped
   (`:cos-*-with-content` / `:cos-*-sans-content` / the two penalties), and
   `:positive-signal` in `:domain-penalty-config` selects which one is APPLIED.
   The shipped default APPLIES the pre-ADR-0026 reading (Stage 1: no behaviour
   change) and shadows the other; the pass emits `::domain-penalty-pass` with
   the firing rate and contrast distribution, so a silent gate is
   distinguishable from an absent one.

   CC-9a (ADR 0022): on a CLAIM-BACKED candidate the penalty's negative
   signal is no longer the body's `:avoid-when` but the enrichment's
   `::domain-penalty/enforcing-avoid-when` stamp — the VALIDATED subset. The
   reranker prompt is unaffected: it still receives every guard the body
   carries. Visible and enforcing are now different sets, which is exactly
   `invariant.OnlyValidatedClaimsEnforce`.

   RR-2: `model` is an OPTIONAL override for the reranker's :model,
   threaded straight through to `reranker/rerank!`'s own :model opt —
   nil here is a no-op (reranker/rerank! resolves its own default).

   RR-3 (ADR 0020 #4): between enrichment and the LLM call, the candidate
   payload is passed through `shape-candidate-richness` — a STRUCTURAL cap
   that keeps full richness for every parent behavior (and every
   non-behavioral candidate) but cuts all but the top-K CHILDREN by
   pre-rerank score down to content + score + document-id. INPUT-only: the
   count, the order, and the ranking task are unchanged, and the JOIN + the
   EL-5 penalty below key onto the fully-enriched set, not the shaped one."
  [ctx candidates rerank-intent query k model]
  (let [annotated (mapv #(enrich-candidate-evidence ctx %) candidates)
        enriched (mapv #(dissoc % :ai.obney.orc.ontology.interface/parent-behavior) annotated)
        prompt-candidates (logic/shape-candidate-richness annotated)
        family-read (try
                      {:labels (->> (logic/existing-domain-families ctx query)
                                    (mapv :domain-label)
                                    distinct
                                    vec)}
                      (catch Throwable t
                        (u/log :ai.obney.orc.ontology.interface/domain-families-read-failed
                               :query query
                               :error (.getMessage t))
                        {:failure {:reason :family-read-failed :message (.getMessage t)}}))
        rerank (if (:failure family-read)
                 family-read
                 (try
                   {:reranked (logic/reranker-rerank! ctx
                                {:query query
                                 :intent rerank-intent
                                 :candidates prompt-candidates
                                 :existing-domain-labels (:labels family-read)
                                 :model model})}
                   (catch Throwable t
                     (u/log :ai.obney.orc.ontology.interface/rerank-failed
                            :query query
                            :error (.getMessage t))
                     {:failure {:reason :rerank-error :message (.getMessage t)}})))
        reranked (:reranked rerank)]
    (let [by-doc-id (into {} (map (juxt :document-id identity)) enriched)
          joined (vec (keep (fn [r]
                              (when-let [orig (get by-doc-id (:document-id r))]
                                (-> orig
                                    (assoc :reasoning (:reasoning r))
                                    (assoc :fitness-score (:fitness-score r))
                                    (assoc :rerank-source :reranker)
                                    (assoc :domain-coverage (:domain-coverage r))
                                    (assoc :domain-label (:domain-label r))
                                    (assoc :domain-reasoning (:domain-reasoning r))
                                    (cond-> (some? (:domain-description r))
                                      (assoc :domain-description (:domain-description r))))))
                            reranked))]
      (if (seq joined)
        (let [penalty-config (merge logic/default-penalty-config
                                    (:domain-penalty-config ctx))
              penalized (logic/penalize-candidates ctx joined query penalty-config)
              ranked-ids (into #{} (map :document-id) joined)
              unranked (into [] (comp (remove #(contains? ranked-ids (:document-id %)))
                                      (map #(-> %
                                                (assoc :reasoning nil)
                                                (assoc :fitness-score nil)
                                                (assoc :rerank-source :unranked))))
                             enriched)]
          (mapv #(dissoc % :ai.obney.orc.ontology.core.domain-penalty/enforcing-avoid-when)
                (take k (concat penalized unranked))))
        (let [timeout? (logic/timed-out? reranked)
              failure (or (:failure rerank)
                          (:rerank-invalid (meta reranked))
                          (when (seq reranked)
                            {:reason :names-no-candidate
                             :positions (mapv :position reranked)
                             :offered (count candidates)
                             :out-of-range [] :duplicates []}))
              source (if timeout? :timeout-fallback :colbert-fallback)]
          (u/log :ai.obney.orc.ontology.interface/rerank-failed
                 :query query
                 :rerank-source source
                 :rerank-failure failure
                 :note (cond
                         timeout? "Reranker timed out (including its retry); falling back to pure ColBERT ordering."
                         (:failure rerank) "Reranker could not run; falling back to pure ColBERT ordering."
                         failure "Reranker answered but its ranking named no usable offered candidate; falling back to pure ColBERT ordering."
                         :else "Reranker returned no results; falling back to pure ColBERT ordering."))
          (->> candidates
               (take k)
               (mapv (fn [c]
                       (cond-> (-> c
                                   (assoc :reasoning nil)
                                   (assoc :fitness-score nil)
                                   (assoc :rerank-source source))
                         failure (assoc :rerank-failure failure))))))))))

(defn- description-row
  "The row the retired ColBERT description index gave for one hit of the library's index:
   the best passage's text as `:content`, the raw MaxSim as `:score`, the 1-based `:rank`, and
   the document id and metadata `build-document-collection` makes of the description's record,
   its target id as `search-target-id` gives it."
  [ctx rank hit]
  (let [[granularity target-id] (logic/learning-target-ref (:uri hit))
        history (read-models/get-description-history ctx granularity target-id)
        {:keys [document-ids document-metadatas]}
        (logic/build-document-collection
         [{:granularity granularity :target-id target-id
           :body (get-in hit [:attributes :living-description])
           :recorded-at (:recorded-at (last history))}])]
    {:content (get-in hit [:best-passage :text])
     :score (get-in hit [:signal-scores :late-interaction])
     :rank rank
     :document-id (first document-ids)
     :document-metadata (update (first document-metadatas) :target-id logic/search-target-id)}))

(defn recall-descriptions
  "The top-`k` Living Descriptions for `query`, recalled from the learning ontology through the
   library's late-interaction index (`logic/description-index-id` in `:ontology/indexes`), as the
   rows the retired ColBERT description index gave: `:content :score :rank :document-id
   :document-metadata`. Nil when the context defines no description index, and nil when the
   search yields no hit (the learning ontology's `:not-found`, a tenant that has recorded no
   description, or an empty result), so `search-descriptions` takes its cold path as it did
   when no index had been built. Any other failed search throws.

   `:classes` and `:exclude-classes` narrow at the source: only instances of the classes, or of
   their sub-classes, and none of the excluded classes' instances, are candidates. The rows are
   then the top `k` of what was asked for, and `:rank` runs 1 to `k`."
  [ctx {:keys [query k classes exclude-classes]}]
  (when (contains? (:ontology/indexes ctx) logic/description-index-id)
    (let [result (ontology-lib/search ctx learning/learning-ontology-id
                                      (cond-> {:query-text query :signals #{:late-interaction}
                                               :late-interaction-index logic/description-index-id :limit k}
                                        (seq classes) (assoc :classes (vec classes))
                                        (seq exclude-classes) (assoc :exclude-classes (vec exclude-classes))))]
      (when-not (= :cognitect.anomalies/not-found (:cognitect.anomalies/category result))
        (not-empty (into [] (map-indexed (fn [i hit] (description-row ctx (inc i) hit)))
                         (logic/checked-graph-result result)))))))

(defn search-descriptions
  "C-2b-1+C-2b-2: parameterized retrieval over the ColBERT-indexed
   Living Description corpus. Returns top-K results, optionally
   filtered by granularity and optionally reranked by an LLM against
   the caller's intent.

   Args:
     ctx  - context map with :event-store, :tenant-id, etc.
     opts - options map:
       :query              - natural-language query string (REQUIRED)
       :granularity        - narrow to one of :node-type, :node-instance,
                             :tree-fingerprint, :tree-class,
                             :behavioral-subtree, :workflow (a tree
                             summary); OR a SET of those
                             (retrieve across axes); or :all (no
                             narrowing, tree summaries included; default
                             :all). The narrowing is
                             made at the source, as library classes
                             (`logic/granularity-narrowing`): the result
                             is the top k of the granularity, ranked 1 to
                             k. :tree-fingerprint excludes behaviours.
       :exclude-classes    - optional vector of library class names whose
                             instances (and sub-classes' instances) are
                             not candidates, e.g. the domain families.
       :k                  - top-K to return (default 10)
       :rerank-with-intent - optional string. When provided, the
                             ColBERT top-(2k or capped 50) is run
                             through an LLM reranker that returns
                             a reordered list with per-result
                             :reasoning + :fitness-score.
       :model              - optional OpenRouter model id override for
                             the reranker (RR-2). Only meaningful when
                             :rerank-with-intent is also provided; nil
                             is a no-op (the reranker resolves its own
                             evidence-tested default).
   Returns a vector of result maps:
     [{:content \"...\" :score 0.87 :rank 1 :document-id \"...\"
       :document-metadata {:granularity :target-id :confidence :last-update}
       ;; Present only when :rerank-with-intent was provided:
       :reasoning \"...\" :fitness-score 0.87}]

   Fetch size: the caller's k (the reranker's `rerank-fetch-k` pool when reranking). A search
   across both tree axes asks for twice that, because a class is indexed on both axes and the two
   rows fold into one candidate (`tree-class-representatives`).

   Limit: a `:k` that is not a positive integer is refused before anything else,
   with or without an index: `ex-info` with
   `:cognitect.anomalies/category :cognitect.anomalies/incorrect`.

   Cold-search semantics: if the context defines no description index
   (`description-index-id` in `:ontology/indexes`), returns [] and logs
   ::search-cold-no-index. Recall is `recall-descriptions`.

   Rerank-failure semantics: if the LLM call throws or returns nil,
   fall back to the pure-ColBERT top-K + log ::rerank-failed. The
   caller sees no exception."
  [ctx {:keys [query granularity k rerank-with-intent model exclude-classes]
        :or {granularity :all k 10} :as options}]
  (logic/require-positive-limit! options)
  (let [both-axes? (and (set? granularity)
                        (contains? granularity :tree-class)
                        (contains? granularity :tree-fingerprint))
        wanted (if rerank-with-intent (logic/rerank-fetch-k k) k)
        fetch-k (cond-> wanted both-axes? (* 2))
        narrowing (cond-> (logic/granularity-narrowing granularity)
                    (seq exclude-classes) (update :exclude-classes (comp vec distinct into) exclude-classes))]
   (if-let [raw-results (recall-descriptions ctx (assoc narrowing :query query :k fetch-k))]
    (if rerank-with-intent
      (let [{:keys [representatives siblings]} (logic/tree-class-representatives raw-results)
            reranked (apply-rerank ctx (vec (take (logic/rerank-fetch-k k) representatives))
                                   rerank-with-intent query k model)]
        (vec (take k (logic/restore-axis-siblings reranked siblings))))
      (vec (take k raw-results)))
    (do
      (u/log :ai.obney.orc.ontology.interface/search-cold-no-index
             :query query
             :note "The context defines no description index. Returning empty results.")
      []))))

;; --- Interface ---

;; --- Evidence guard ---

(defn judge-evidence-for-occurrence
  "Every judge-score event recorded for the `[sheet-id tick-id]`
   occurrence. Queried by the `:tick` tag — occurrence identity, not event
   identity: a static task-shape's sheet-id is shared across every turn, so
   the tick is what makes the reference resolvable (the SJ-1 join lesson) —
   then confirmed against the sheet so a tick reused under a different
   sheet cannot be mistaken for this occurrence's evidence."
  [{:keys [event-store tenant-id]} [sheet-id tick-id]]
  (when (and event-store tenant-id tick-id)
    (->> (es/read event-store {:types #{logic/judge-score-event-type}
                               :tags #{[:tick tick-id]}
                               :tenant-id tenant-id})
         (into [])
         (filterv #(= sheet-id (:sheet-id %))))))

(defn classify-occurrence
  "The DETERMINISTIC verdict for one occurrence. Never calls a model.

     :no-judge-evidence — nothing judged this occurrence. It is NOT a zero.
                          Conflating 'not judged' with 'judged badly' is
                          precisely what ADR 0023 exists to end.
     :judge-abstained   — judge evidence exists but carries no score (the
                          engine-side `:no-evidence` outcome, CC-14, or any
                          future abstention). Also not a zero.
     :starved-evidence  — a judge reported it had no input to judge. The
                          score, whatever it is, is an artifact of the
                          harness.
     :grounded          — a scored judgement with substantive feedback that
                          says nothing about missing input.
     :unsettled         — scored, but the feedback is too thin for the cheap
                          check to read. The verifier takes over HERE and
                          only here.

   Starvation is judged across ALL of the occurrence's judges, not the
   worst-scoring one: emptiness is a property of the shared input context,
   so one judge naming it condemns the occurrence's evidence even when a
   sibling judge scored 1.0 off the same void — the exact shape of the
   incident."
  [ctx occurrence]
  (let [evidence (judge-evidence-for-occurrence ctx occurrence)]
    (cond
      (empty? evidence)
      {:verdict :excluded :reason :no-judge-evidence :evidence-count 0}

      (some #(logic/starved-feedback? (:feedback %)) evidence)
      {:verdict :excluded :reason :starved-evidence
       :evidence-count (count evidence)
       :judge-names (mapv :judge-name evidence)}

      (every? #(nil? (:score %)) evidence)
      {:verdict :excluded :reason :judge-abstained
       :evidence-count (count evidence)}

      (some (fn [e]
              (and (some? (:score e))
                   (string? (:feedback e))
                   (>= (count (str/trim (:feedback e)))
                       logic/min-substantive-feedback-chars)))
            evidence)
      {:verdict :grounded :evidence-count (count evidence)}

      :else
      {:verdict :unsettled :reason :feedback-too-thin
       :evidence-count (count evidence)
       :evidence evidence})))

(def ^:private descriptive-kinds
  "The claim kinds a run no judge scored can ground: what a target does says nothing of how
   well."
  #{:capability :representative-use})

(defn- run-of-target?
  "Whether the `[sheet-id tick-id]` occurrence is a recorded run of the target: an event of the
   target's source type, tagged with the tick, that names this occurrence and is about the
   target."
  [{:keys [event-store tenant-id]} [granularity target-id] [sheet-id tick-id]]
  (and (some? event-store) (some? tenant-id) (some? granularity) (some? tick-id)
       (let [source-type (logic/source-event-type-for-target granularity)]
         (boolean
           (some (fn [tag]
                   (some (fn [event]
                           (and (= [sheet-id tick-id]
                                   [(or (:source-sheet-id event) (:sheet-id event))
                                    (or (:source-tick-id event) (:tick-id event))])
                                (logic/event-matches-target? granularity target-id event)))
                         (into [] (es/read event-store {:types #{source-type} :tags #{tag}
                                                        :tenant-id tenant-id}))))
                 [[:tick tick-id] [:source-tick tick-id]])))))

(defn- observed-runs-verdict
  "The verdict for a delta that rests on `:observed-runs`: a descriptive claim whose every
   episode is a run of the target stands; any other kind is refused for the reason an
   unjudged run always gave."
  [ctx {:keys [episodes kind]} target]
  (let [episodes (vec episodes)]
    (cond
      (not (contains? descriptive-kinds kind))
      {:grounded? false :reason :no-judge-evidence :settled-by :deterministic :episodes episodes}

      (empty? episodes)
      {:grounded? false :reason :no-episodes :settled-by :deterministic :episodes episodes}

      (every? #(run-of-target? ctx target %) episodes)
      {:grounded? true :settled-by :deterministic :episodes episodes}

      :else
      {:grounded? false :reason :no-judge-evidence :settled-by :deterministic :episodes episodes})))

(defn evidence-verdict
  "The guard's verdict for ONE delta. A delta resting on `:observed-runs` is decided against
   the `[granularity target-id]` target the context names as `:evidence-target`: see
   `observed-runs-verdict`.

   Returns `{:grounded? bool :reason <keyword or nil>
             :settled-by :deterministic|:verifier|:declared-provenance
             :episodes <the delta's episodes>}`.

   A delta stands when AT LEAST ONE of its occurrences is grounded — a
   consolidation that cites three turns, one of which was starved, still
   learned something real from the other two, and rejecting it would be the
   protection-induced starvation ADR 0021 removes. It is excluded only when
   NONE of its occurrences can be established, and the reported reason is
   the first occurrence's, which is what a diagnosis needs.

   A delta that names no occurrence and DECLARES a basis in
   `declared-bases-admitted` is grounded by DECLARED PROVENANCE: it asserts a
   prior corpus, a classifier input or an emitted artifact rather than a judge
   event, so there is no judge evidence to resolve and no starved score to
   catch. A delta that DOES name occurrences is checked normally whatever it
   declares — CC-6's rule adds a category of writer, never an exemption from
   evidence that exists. `:basis` is reported on the verdict so an exclusion
   record says WHICH declaration was (or was not) honoured."
  [ctx {:keys [episodes] :as delta}]
  (let [episodes (vec episodes)
        basis (logic/declared-basis delta)]
    (cond
      (= :observed-runs basis)
      (observed-runs-verdict ctx delta (:evidence-target ctx))

      (and (empty? episodes) (contains? logic/declared-bases-admitted basis))
      {:grounded? true :settled-by :declared-provenance :basis basis
       :episodes episodes}

      (empty? episodes)
      {:grounded? false :reason :no-episodes :settled-by :deterministic
       :episodes episodes}

      :else
      (let [verdicts (mapv #(classify-occurrence ctx %) episodes)]
        (cond
          (some #(= :grounded (:verdict %)) verdicts)
          {:grounded? true :settled-by :deterministic :episodes episodes}

          (some #(= :unsettled (:verdict %)) verdicts)
          (let [unsettled (filterv #(= :unsettled (:verdict %)) verdicts)
                explanations (logic/occurrence-explanations unsettled)
                verified? (boolean
                            (some (fn [explanation]
                                    ((logic/verifier-fn ctx) ctx {:explanation explanation}))
                                  explanations))]
            (if verified?
              {:grounded? true :settled-by :verifier :episodes episodes}
              {:grounded? false :reason :unverified-explanation
               :settled-by :verifier :episodes episodes}))

          :else
          {:grounded? false
           :reason (:reason (first (filterv #(= :excluded (:verdict %)) verdicts)))
           :settled-by :deterministic
           :episodes episodes})))))

;; --- Queries ---

(ai.obney.grain.query-processor.interface/defquery :ontology get-concepts
  "Get concepts from the ontology, optionally filtered by scope or broader URI."
  {:authorized? logic/queries-tenant-scoped?}
  [{query :query :as ctx}]
  (let [concepts (logic/get-concepts ctx (select-keys query [:ontology-id :ontology-ids :scope :broader-uri]))]
    (if (:cognitect.anomalies/category concepts) concepts
      {:query/result (if (:include-narrower? query)
                       (mapv #(assoc % :narrower-concepts (:narrower %)) concepts)
                       concepts)})))

(ai.obney.grain.query-processor.interface/defquery :ontology get-concept
  "Get a stored concept by URI. Unqualified requests also consult the built-in vocabulary."
  {:authorized? logic/queries-tenant-scoped?}
  [{{:keys [ontology-id uri]} :query :as ctx}]
  (let [concept (if ontology-id
                  (logic/get-concept-by-uri ctx ontology-id uri)
                  (let [ontologies (ontology-lib/list-ontologies ctx)]
                    (if (:cognitect.anomalies/category ontologies) ontologies
                      (let [stored (if (and (seq ontologies) (not (str/blank? uri)))
                                     (logic/get-concepts ctx {:ontology-ids (mapv :ontology-id ontologies)
                                                              :uris [uri]})
                                     [])]
                        (if (:cognitect.anomalies/category stored) stored
                          (case (count stored)
                            0 (logic/static-ontology-get-concept-by-uri uri)
                            1 (first stored)
                            nil))))))]
    (cond
      (:cognitect.anomalies/category concept) concept
      concept {:query/result concept}
      :else {:cognitect.anomalies/category :cognitect.anomalies/not-found :cognitect.anomalies/message (str "Concept not found: " uri)})))

;; --- Harvest ---

(defn class-occurrences-through
  "RR-21 (finding, inspection); RR-23 (tag-scoped): this class's
   `:harvest/tree-class-occurrence-recorded` events, in durable order,
   bounded to (and including) the one whose `:event/id` is
   `upper-bound-event-id` — nil bound means unbounded (every occurrence
   recorded so far). PUBLIC: the durable-order 'as of THIS occurrence'
   snapshot both `:verdict-occurrences` and `winning-shape-coherence` are
   computed over, so the report command derives both numbers from the
   identical bounded view — never the store's current state at PROCESSING
   time, which is a race a backlogged/reordered delivery can and does
   expose (reproduced: three verdicts landed before the handler ran on any
   of them; every report read back the FINAL count instead of its own
   occurrence's position).

   RR-23: scoped by the `[:description-target class-id]` tag every
   `:harvest/tree-class-occurrence-recorded` event already carries
   (commands.clj) instead of a type-wide tenant scan — cost no longer
   grows with occurrences belonging to other classes. The `:assigned-
   tree-id` filter stays as a defensive check (tag narrows, filter
   decides); no legacy concern, this tag predates RR-23."
  [ctx class-id upper-bound-event-id]
  (let [this-classes-occurrences
        (->> (es/read (:event-store ctx)
                      {:types (names/name-types :harvest/tree-class-occurrence-recorded)
                       :tenant-id (:tenant-id ctx)
                       :tags #{[:description-target class-id]}})
             (into [])
             (filter #(= class-id (:assigned-tree-id %))))]
    (logic/durable-through this-classes-occurrences upper-bound-event-id)))

(defn- successful-verdict-pairs
  "RR-21: the [source-sheet-id source-tick-id] pairs of this class's
   `:success`-verdict tree-class occurrences ONLY, bounded to
   `upper-bound-event-id` (see `class-occurrences-through`) — the population
   the winning-shape ratio is computed over. Failed, timed-out, cancelled and
   abandoned campaigns never enter this set (cancelled/abandoned campaigns
   have no verdict occurrence at all; failed/timed-out ones are excluded by
   the `:verdict` filter), so they cannot make a failure-heavy class look
   more coherent. HP-2: the bare source-sheet-id is the STATIC
   workflow-definition sheet shared by every turn of a task-shape, so a
   sheet-only set either matches nothing (a bookend's :sheet-id is the
   EPHEMERAL Phase-2 sheet, a disjoint domain) or over-matches across classes
   sharing the host. The pair is what uniquely names one occurrence across
   its classification attribution, explicit verdict fact, and bookend
   (:source-sheet-id/:source-tick-id)."
  [ctx class-id upper-bound-event-id]
  (->> (class-occurrences-through ctx class-id upper-bound-event-id)
       (filter #(= :success (:verdict %)))
       (map (juxt :source-sheet-id :source-tick-id))
       (into #{})))

(defn- winning-shape-bookends
  "RR-23: this `pair`'s (`[source-sheet-id source-tick-id]`) Phase-2 bookends,
   scoped by the `[:source-tick source-tick-id]` tag `record-rlm-tree-
   execution-completion` now writes at its emit site — a targeted read
   instead of a type-wide tenant scan. `:source-sheet-id` stays a defensive
   filter (tag narrows, filter decides).

   Legacy replay: a bookend written BEFORE this slice landed carries no
   `:source-tick` tag and is invisible to the scoped read above. Correctness
   for such pre-existing stores is opt-in only (`legacy-replay?`), never the
   default — falling back to a full type scan on every call would restore
   exactly the O(store) cost this slice removes. When opted in and the
   scoped read finds nothing, fall back once to the old unscoped scan
   filtered by `pair`."
  [ctx pair legacy-replay?]
  (let [[sheet tick] pair
        scoped (->> (es/read (:event-store ctx)
                             {:types #{:sheet/rlm-tree-execution-completed}
                              :tenant-id (:tenant-id ctx)
                              :tags #{[:source-tick tick]}})
                    (into [])
                    (filter #(= sheet (:source-sheet-id %))))]
    (if (and legacy-replay? (empty? scoped))
      (->> (es/read (:event-store ctx)
                    {:types #{:sheet/rlm-tree-execution-completed}
                     :tenant-id (:tenant-id ctx)})
           (into [])
           (filter #(and (= sheet (:source-sheet-id %)) (= tick (:source-tick-id %)))))
      scoped)))

(defn- winning-shape
  "RR-21 + RR-23: the fingerprint of the LAST `:status :success` Phase-2
   bookend, in durable event order, among `pair`'s bookends (see
   `winning-shape-bookends`) — the winning shape that carried that
   successful campaign to success. Shapes the campaign abandoned earlier
   (failed bookends, or earlier success bookends superseded by a later one)
   are process evidence, never winning shapes. nil when the campaign has no
   success bookend at all — it solved by direct tool call, or the (non-nil)
   fingerprint field is simply absent — which is exactly the 'successful
   campaign with no recorded shape' case: it contributes to
   `:successful-campaigns` but not to `:successful-shape-observations`."
  [ctx pair legacy-replay?]
  (->> (winning-shape-bookends ctx pair legacy-replay?)
       (filter #(and (= pair [(:source-sheet-id %) (:source-tick-id %)])
                     (= :success (:status %))))
       last
       :tree-fingerprint))

(defn winning-shape-coherence
  "RR-21 (rule ReportSuccessfulShapeCoherence, dossier G11): the ratified
   coherence measure — distinct successful terminal shapes divided by
   successful campaigns, ONE winning shape per successful campaign (the
   terminal `:success` bookend in durable order; see `winning-shape`).
   Replaces the never-witnessed all-trees `distinct-tree-shapes` measure
   (retired from harvest; the consolidator keeps its own independent
   descriptive aggregate for reflection).

   Measurable iff `successful-campaigns > 0` AND
   `successful-shape-observations > 0` — a class with successful campaigns
   but no recorded shape (every campaign solved by direct tool call) is
   `:not-measurable`, distinct from a real `:qualified`/`:rejected` verdict:
   'harvesting nothing looks identical to nothing qualifying' (ADR 0029),
   so the absence of evidence is never reported as if it were evidence.
   Computed by a targeted scan, like `occurrence-scores`.

   4-arity `upper-bound-event-id` (see `class-occurrences-through`) computes
   the measure strictly AS OF that occurrence's durable position — the fix
   for the scheduling-dependent race a backlogged/reordered delivery
   exposed. The 2- and 3-arities stay unbounded ('everything so far'), used
   by `maybe-harvest!`'s live (non-durable) gate check, which has no single
   occurrence identity to be 'as of'.

   RR-23: bookends are read PER PAIR, scoped by `[:source-tick source-tick-
   id]` (see `winning-shape-bookends`), instead of one type-wide tenant
   scan — cost no longer grows with other classes' bookends. `config`'s
   optional `:legacy-replay?` (default false/absent — never on by default)
   opts every pair's read into a one-time unscoped fallback when its
   scoped read is empty, for stores holding bookends written before this
   slice; `default-harvest-config` does not set it, so the live gate stays
   tag-scoped-only unless a caller explicitly asks for legacy replay."
  ([ctx class-id] (winning-shape-coherence ctx class-id logic/default-harvest-config nil))
  ([ctx class-id config] (winning-shape-coherence ctx class-id config nil))
  ([ctx class-id {:keys [max-shapes-ratio legacy-replay?]} upper-bound-event-id]
   (let [pairs (successful-verdict-pairs ctx class-id upper-bound-event-id)
         successful-campaigns (count pairs)
         winning-shapes (into [] (keep #(winning-shape ctx % legacy-replay?)) pairs)
         successful-shape-observations (count winning-shapes)
         distinct-successful-shapes (count (distinct winning-shapes))
         measurable? (and (pos? successful-campaigns) (pos? successful-shape-observations))
         ratio (when measurable? (/ distinct-successful-shapes successful-campaigns))]
     {:successful-campaigns successful-campaigns
      :successful-shape-observations successful-shape-observations
      :distinct-successful-shapes distinct-successful-shapes
      :ratio ratio
      :status (cond
                (not measurable?) :not-measurable
                (<= ratio max-shapes-ratio) :qualified
                :else :rejected)})))

(defn occurrence-scores
  "CC-26 — the CONSISTENCY axis: this class's per-OCCURRENCE aggregate judge
   score, in temporal order (most recent LAST). Occurrences with no judge
   score are omitted (no signal is not a zero).

   Why this is an event scan and not the standing judge-averages read-model:
   that read-model is an ORDER-FREE aggregate BY CONSTRUCTION (its whole
   design note is that a score seen before or after its classification both
   land correctly), so it cannot answer 'the last N'. Recency has to come from
   event-store order — the same idiom the consolidator's
   gather-recent-tree-class-events uses (a newest-last es/read; since PR-1
   bounded there by the evidence token budget rather than an event count).
   Like distinct-tree-shapes this is reached only past the cheap
   occurrence pre-gate, so it runs rarely.

   The per-occurrence aggregate is the mean of that occurrence's judge scores
   — the marginal along the DIMENSION axis. That is not a re-collapse of the
   two floors: the dimension floor is the OTHER marginal (per judge, over the
   class's lifetime), and the two together constrain both axes of the
   (judge x occurrence) matrix that the old single scalar flattened.

   RR-23: the occurrence scan is scoped by `[:description-target class-id]`
   (the tag `:harvest/tree-class-occurrence-recorded` already carries).
   Judge scores are then read ONCE PER OCCURRENCE, scoped by
   `[:tick tick-id]` (the tag `:judge/score-emitted` already carries), in
   place of one type-wide scan over the tenant's fastest-growing event type
   grouped in memory — cost is now proportional to this class's occurrence
   count, not the store's total score count. `:sheet-id` stays a defensive
   filter (tick alone already names one occurrence; tag narrows, filter
   decides)."
  [ctx class-id]
  (let [ordered-occurrences (->> (es/read (:event-store ctx)
                                          {:types (names/name-types :harvest/tree-class-occurrence-recorded)
                                           :tenant-id (:tenant-id ctx)
                                           :tags #{[:description-target class-id]}})
                                 (into [])
                                 (filter #(= class-id (:assigned-tree-id %)))
                                 (map (juxt :source-sheet-id :source-tick-id))
                                 (distinct))]
    (into []
          (keep (fn [[sheet tick]]
                  (let [scores (->> (es/read (:event-store ctx)
                                             {:types #{:judge/score-emitted}
                                              :tenant-id (:tenant-id ctx)
                                              :tags #{[:tick tick]}})
                                    (into [])
                                    (filter #(and (number? (:score %)) (= sheet (:sheet-id %)))))]
                    (when (seq scores)
                      (/ (reduce + 0.0 (map :score scores))
                         (double (count scores)))))))
          ordered-occurrences)))

(defn- latest-classified-behavior-id
  "The top behavior-id from the most-recent task-classified event for this
   class that carries a non-empty :behavioral-subtrees — the live signal of
   which behavior this class composes into. nil when the class has never been
   behaviorally classified.

   RR-23: scoped by the `[:description-target class-id]` tag
   `:classification/task-classified` already carries."
  [ctx class-id]
  (->> (es/read (:event-store ctx)
                {:types (names/name-types :classification/task-classified) :tenant-id (:tenant-id ctx)
                 :tags #{[:description-target class-id]}})
       (into [])
       (filter #(and (= class-id (:assigned-tree-id %))
                     (seq (:behavioral-subtrees %))))
       last
       :behavioral-subtrees
       first
       :behavior-id))

(defn nearest-abstract-behavior
  "Walk skos:broader UP from the class's classified behavior to the top
   abstract behavior (auto-waterfall). Returns the abstract behavior's id
   (the parent-behavior for the mint), or nil when the class has no
   behavioral signal to anchor under — in which case harvest is skipped
   rather than creating an orphan."
  [ctx class-id]
  (when-let [behavior-id (latest-classified-behavior-id ctx class-id)]
    (or (peek (logic/learning-behavior-ancestor-ids ctx behavior-id))
        behavior-id)))

(defn already-harvested?
  "Fire-once guard, keyed on the STABLE class-id (independent of any name or
   parent drift): true when a :harvested behavioral-subtree already records
   this class as its source.

   RR-23: scoped by the `[:harvested-tree-class ...]` tag the mint command
   already writes on this path (commands.clj's `mint-behavioral-subtree`,
   via the shared `harvested-tree-class-tag` derivation) instead of a
   type-wide scan of every minted behavioral-subtree for the tenant — a
   non-harvested mint carries no such tag at all, so the scoped read never
   sees it. `:provenance`/`:harvested-from-tree-class` stay a defensive
   filter (tag narrows, filter decides). No legacy concern: this tag
   predates RR-23."
  [ctx class-id]
  (boolean
    (some #(and (= :harvested (:provenance %))
                (= class-id (:harvested-from-tree-class %)))
          (into [] (es/read (:event-store ctx)
                            {:types (names/name-types :classification/behavioral-subtree-minted)
                             :tenant-id (:tenant-id ctx)
                             :tags #{(logic/harvested-tree-class-tag class-id)}})))))

;; --- Task classifier ---

(defn get-consolidation-total*
  "The count the retrieval evidence gate reads for a target. A `:tree-class`
   target is counted by its verdict occurrences, whatever the learning setting
   (not by the relevant learning events that trigger a consolidation)."
  [ctx target-type target-id]
  (if (= :tree-class target-type)
    (read-models/get-tree-class-occurrence-total ctx target-id)
    (#'read-models/get-consolidation-total
     ctx target-type target-id)))

(defn- gate-candidates
  "EL-1b Part 2 — EVIDENCE GATE. Filter the candidate set so a RUNTIME-EMERGENT
   :tree-class is only a retrievable candidate once it has RECURRED past the
   retrieval gate.

   The discriminator is the lifetime consolidation total on the
   instruction-aware :tree-class axis (the occurrence total harvest reads,
   ticked on every verdict occurrence — :harvest/tree-class-occurrence-recorded,
   RR-19 — not on classification; recurrence is counted at outcome, never at
   intent). The filter band is the half-open interval (0, retrieval-gate):

     total = 0            → NOT a runtime-accrued class. Either a curated
                            baseline SEED (recorded description, never runtime-
                            classified) or a brand-new mint about to be assigned
                            this tick. Curated baseline is trusted → PASS. (A
                            count-only >= gate filter would wrongly demote every
                            seed, which has total 0 — verified breaking baseline
                            matching in dev; this band keeps seeds reachable.)
                            CV-A item 4 (`NewbornFamilyIsMatchableNotSurfaced`)
                            narrows this: a total-0 class that IS a newborn
                            domain family (the `:newborn?-fn` seam, default:
                            agent-authored provenance) is excluded from this
                            SURFACED view too — matching stays ungated (the
                            gate runs only here, AFTER match/bundle/walk-down
                            already ran on the raw candidates), a curated seed
                            still passes at 0.
     0 < total < gate     → a runtime fresh-mint / bundle that has occurred but
                            NOT yet recurred enough — a possible one-off junk
                            class → FILTER from candidacy. It STILL accrues (the
                            counter keeps ticking); it just doesn't surface as
                            noise. PROVEN: it surfaces once it recurs to >= gate.
     total >= gate        → recurring, established → PASS.

   :tree-fingerprint (and any non-tree-class) candidates pass through untouched
   — the gate rides only the instruction-aware axis the emergence loop accrues
   on."
  [ctx candidates retrieval-gate]
  (let [newborn?-fn (or (:newborn?-fn ctx) logic/default-newborn?-fn)
        newborn? (fn [id]
                   (try (boolean (newborn?-fn ctx id))
                        (catch Throwable _ false)))]
    (filterv (fn [c]
               (if (logic/tree-class-candidate? c)
                 (if-let [id (logic/candidate-class-id c)]
                   (let [total (get-consolidation-total* ctx :tree-class id)]
                     (cond
                       (and (zero? total) (newborn? id)) false
                       (zero? total) true
                       :else (>= total retrieval-gate)))
                   false)
                 true))
             candidates)))

(defn classify-task
  "Pure classification function: given a task signature + optional
   parent-context summary + threshold, returns a tree-class
   assignment (matched corpus entry or fresh UUID mint).

   Args:
     ctx  — context with :event-store / :tenant-id / etc. (passed
            through to search-descriptions)
     opts — {:task-signature :parent-summary :threshold}
       :task-signature  — required string. Caller-built static-config
                          text (instruction + reads + writes + tools).
       :parent-summary  — optional string. Caller-resolved parent-sheet
                          consolidated :summary, or nil/absent when
                          unavailable.
       :threshold       — required double in [0.0, 1.0]. Top-1 below
                          threshold → mint fresh UUID instead of
                          matching.

   Returns:
     {:assigned-tree-id <uuid>    ; matched target or fresh mint
      :confidence       <0.0-1.0> ; top-1 fitness-score (or 0.0 when empty)
      :top-candidates   [{...}]   ; the GATED surfaced view (EL-1b Part 2)
      :ranked-candidates [{...}]  ; CC-23: the PRE-GATE ranking the decision
                                  ; ran on, <= classify-retrieval-k entries,
                                  ; each reduced to identity/axis/scores/
                                  ; rerank-source (never description content)
      :assigned-via     <kw>      ; CC-23: :match | :bundle | :walk-down |
                                  ; :mint (absent on :outcome :uncertain —
                                  ; nothing was assigned)
      :reasoning        <string>  ; top-1's reasoning, or fresh-mint note
      :was-fresh-mint?  <bool>}   ; false on match; true on mint

   Throws ex-info on invalid opts (e.g. threshold out of range)."
  [ctx opts]
  (when-let [err (m/explain logic/classify-opts-schema opts)]
    (throw (ex-info "Invalid classify-task opts"
                    {:explain err
                     :opts opts})))
  (let [{:keys [task-signature parent-summary threshold
                walk-down? specificity-threshold
                bundle-threshold retrieval-gate model]
         :or {walk-down? logic/default-walk-down?
              specificity-threshold logic/default-specificity-threshold
              bundle-threshold logic/default-bundle-threshold
              retrieval-gate logic/default-retrieval-gate}} opts
        signature (logic/build-effective-signature task-signature parent-summary)
        searched (logic/search-descriptions-or-failure ctx
                   {:query signature
                    :granularity #{:tree-fingerprint :tree-class}
                    :rerank-with-intent logic/classifier-intent
                    :k logic/classify-retrieval-k
                    :model model
                    :exclude-classes [learning/learning-domain-family-class]})]
    (if-let [failure (:retrieval-failure searched)]
      {:assigned-tree-id nil
       :confidence       0.0
       :top-candidates   []
       :ranked-candidates []
       :reasoning        (str "Description search failed: " (:message failure)
                              "; classification deferred (uncertain).")
       :outcome          :uncertain
       :was-fresh-mint?  false
       :parent-tree-id   nil
       :rerank-fallback? false
       :retrieval-failure failure}
      (let [raw-candidates (:candidates searched)
        rerank-fallback?-raw (logic/rerank-fallback?* (first raw-candidates))
        ranked-candidates (logic/reduce-ranked-candidates raw-candidates)
        candidates raw-candidates
        surfaced-candidates (gate-candidates ctx raw-candidates retrieval-gate)
        top-1 (first candidates)
        top-score (or (:fitness-score top-1) 0.0)
        matched? (and top-1 (>= top-score threshold))
        rerank-fallback? (or rerank-fallback?-raw
                             (logic/rerank-fallback?* top-1))]
    (logic/log-confidence-gate!
     (logic/maybe-assign-domain-child
      ctx
      (cond
      rerank-fallback?
      {:assigned-tree-id nil
       :confidence       top-score
       :top-candidates   (vec surfaced-candidates)
       :ranked-candidates ranked-candidates
       :reasoning        (or (:reasoning top-1)
                             (some-> (:rerank-failure top-1) logic/rerank-failure-reasoning)
                             "Reranker fell back to raw ColBERT; classification deferred (uncertain).")
       :outcome          :uncertain
       :parent-tree-id   nil
       :rerank-fallback? true}

      (not matched?)
      (if-let [bundle-id (logic/bundle-decision (logic/shape-candidates-only ctx candidates) bundle-threshold threshold)]
        {:assigned-tree-id bundle-id
         :confidence       top-score
         :top-candidates   (vec surfaced-candidates)
         :ranked-candidates ranked-candidates
         :assigned-via     :bundle
         :reasoning        (or (:reasoning top-1)
                               "Below the match threshold but a strong near-miss to an existing tree-class; bundling onto it (convergence) rather than scattering a fresh class.")
         :was-fresh-mint?  false
         :bundled?         true
         :outcome          :novel
         :parent-tree-id   nil
         :rerank-fallback? rerank-fallback?}
        {:assigned-tree-id (random-uuid)
         :confidence       top-score
         :top-candidates   (vec surfaced-candidates)
         :ranked-candidates ranked-candidates
         :assigned-via     :mint
         :reasoning        (or (:reasoning top-1)
                               (if (seq candidates)
                                 "Top candidate did not pass confidence threshold; minting fresh task class."
                                 "No candidates returned; minting fresh task class."))
         :was-fresh-mint?  true
         :outcome          :novel
         :parent-tree-id   nil
         :rerank-fallback? rerank-fallback?})

      (not walk-down?)
      {:assigned-tree-id (logic/coerce-to-uuid
                           (-> top-1 :document-metadata :target-id))
       :confidence       top-score
       :top-candidates   (vec surfaced-candidates)
       :ranked-candidates ranked-candidates
       :assigned-via     :match
       :reasoning        (or (:reasoning top-1) "")
       :was-fresh-mint?  false
       :outcome          :matched
       :parent-tree-id   nil
       :rerank-fallback? rerank-fallback?}

      :else
      (let [top-1-id (logic/coerce-to-uuid (-> top-1 :document-metadata :target-id))
            top-1-confident? (>= top-score specificity-threshold)]
        (if top-1-confident?
          {:assigned-tree-id top-1-id
           :confidence       top-score
           :top-candidates   (vec surfaced-candidates)
           :ranked-candidates ranked-candidates
           :assigned-via     :match
           :reasoning        (or (:reasoning top-1) "")
           :was-fresh-mint?  false
           :outcome          :matched
           :parent-tree-id   nil
           :rerank-fallback? rerank-fallback?}
          (let [walk-result (logic/walk-down-from ctx logic/classifier-intent
                                            {:target-id top-1-id
                                             :fitness-score top-score
                                             :reasoning (:reasoning top-1)}
                                            0
                                            threshold
                                            nil
                                            model)]
            (-> walk-result
                (assoc :top-candidates (vec surfaced-candidates))
                (assoc :ranked-candidates ranked-candidates)
                (assoc :assigned-via
                       (cond
                         (:was-fresh-mint? walk-result) :mint
                         (= (:assigned-tree-id walk-result) top-1-id) :match
                         :else :walk-down))
                (assoc :outcome :matched)
                (assoc :rerank-fallback? rerank-fallback?))))))
      top-1 candidates threshold signature)
     threshold)))))

