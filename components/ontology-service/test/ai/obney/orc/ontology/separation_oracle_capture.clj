(ns ai.obney.orc.ontology.separation-oracle-capture
  "CAPTURE for the separation oracle (slice 21; E13 learning oracle, E17
   legacy-name oracle).

   THE FROZEN FILES ARE THE ORACLE. This namespace is the tool that produced
   them; it is NOT run by the test suite. Regenerating replaces the oracle,
   which is a deliberate act: later separation slices must reproduce what these
   files say, so regenerate only to ADD a scenario or to re-baseline after an
   intended, reviewed change of today's behaviour.

   HOW TO REGENERATE (from the worktree root, one JVM):

     clojure -M:dev:test -e \"(require 'ai.obney.orc.ontology.separation-oracle-capture) \\
        (ai.obney.orc.ontology.separation-oracle-capture/capture-all!)\"

   or one scenario:  (capture-scenario! :a-consolidator-claim-path)

   Each scenario runs on a FRESH in-memory Grain store with the reflection LLM
   stubbed (`with-reflection`; no real model call, no model download), reads
   the resulting events back from the store in append order, folds them with
   `separation-oracle-fold` (the same multimethods the production read models
   apply), CROSS-CHECKS that fold against the real `rmp/project` read model, and
   writes `fixtures/separation_oracle/<scenario>.edn`. A scenario whose pure fold
   disagrees with the live read model aborts the capture rather than freezing a
   wrong oracle.

   A regenerated file has NEW random event ids (claim ids derive from them), so
   a regeneration is a different oracle, never a byte-identical one.

   WHICH EVENTS ARE KEPT. Every event in the store whose type is in the
   `ontology` namespace, plus `:judge/score-emitted` (the evidence the guard
   resolved against) and `:sheet/rlm-tree-execution-completed` (the bookend the
   emitted-tree enrichment reads). Sheet-engine bookkeeping from the stubbed reflection run
   (`:sheet/*` etc.) is not learning state, is large, and is excluded.

   EDN: events are written as the store returned them. `:event/timestamp` is a
   java.time.OffsetDateTime, written as `#time/offset-date-time`;
   `separation-oracle-fold/read-scenario-string` reads it back as the same type
   and the capture asserts the written file round-trips to equal data."
  (:require [ai.obney.orc.ontology.separation-oracle-fold :as fold]
            [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands :as commands]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.test-support.legacy-history :as legacy]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.core.todo-processors :as orc-processors]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.java.io :as io]
            [clojure.pprint :as pp]))

;; ---------------------------------------------------------------------------
;; Harness
;; ---------------------------------------------------------------------------

(def fixtures-dir
  "components/ontology-service/test/ai/obney/orc/ontology/fixtures/separation_oracle")

(defn- fresh-ctx
  "A fresh in-memory store + cache. The stubbed reflection still runs a real
   one-node sheet, which needs the SHEET tick processors (they drive the
   execution); ONLY those are started. The ontology processors are deliberately
   NOT started: they react asynchronously (threshold-triggered consolidation,
   reindex, harvest) and would make the captured log nondeterministic. Every
   ontology write in a scenario is therefore driven explicitly, and the ontology
   processor handler functions are invoked directly where a scenario needs them."
  []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/separation-oracle-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
        base-ctx {:event-store event-store :cache cache :tenant-id (random-uuid)
                  :event-pubsub ps
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  ::cache-dir cache-dir}
        sheet-processors (filter (fn [[n _]] (= "sheet" (namespace n)))
                                 @tp/processor-registry*)
        started (reduce (fn [acc [n {:keys [handler-fn topics]}]]
                          (assoc acc n (tp/start {:event-pubsub ps :topics topics
                                                  :handler-fn handler-fn
                                                  :context base-ctx})))
                        {} sheet-processors)]
    (rmp/l1-clear!)
    (assoc base-ctx :processors started)))

(defn- stop-ctx [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [e (:event-store ctx)] (es/stop e))
  (rmp/l1-clear!)
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f) (doseq [c (.listFiles f)] (.delete c)) (.delete f)))))

(defmacro with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defmacro with-reflection
  "Stub the reflection LLM to return a fixed operation list (the cc5 pattern)."
  [ops & body]
  `(with-redefs [llm/predict (fn [& _#]
                               {:outputs {:operations ~ops}
                                :usage {:total-tokens 1} :model "stub"})]
     ~@body))

(defn- command! [ctx name params]
  (cp/process-command
    (assoc ctx :command
           (merge {:command/name name
                   :command/id (random-uuid)
                   :command/timestamp (time/now)}
                  params))))

(defn- record-whole-body!
  "Append a whole body as the pre-claim writer recorded it: the description event alone."
  [ctx granularity {:keys [target-id body]}]
  (legacy/append-whole-bodies! ctx [[granularity target-id body]]))

(defn- observe!
  "One real occurrence for the tree-class plus a substantive judge score
   against it. Returns the [sheet-id tick-id] pair."
  [ctx tree-class-id]
  (let [sheet-id (random-uuid) tick-id (random-uuid)]
    (command! ctx :ontology/assign-task-class
              {:source-sheet-id sheet-id :source-tick-id tick-id
               :source-node-id (random-uuid)
               :assigned-tree-id tree-class-id :confidence 0.95
               :top-candidates [] :reasoning "oracle observation"
               :was-fresh-mint? false})
    (command! ctx :evaluation/record-judge-score
              {:sheet-id sheet-id :node-id (random-uuid) :tick-id tick-id
               :judge-name "coding-outcome" :judge-config {} :score 0.8
               :feedback (str "The turn applied the edit to src/util.clj and the "
                              "verification command exited 0, so the assessment is "
                              "grounded in the observed diff and command output.")
               :dimensions []})
    [sheet-id tick-id]))

(defn- with-window! [ctx tree-class-id n]
  (mapv (fn [_] (observe! ctx tree-class-id)) (range n)))

(defn- claims [ctx target] (ontology/get-claims ctx :tree-class target))

(defn- claim-id-of [ctx target content]
  (:claim-id (first (filter #(= content (:content %)) (claims ctx target)))))

(defn- consolidate! [ctx target ops]
  (with-reflection ops
    (processors/consolidate! ctx :tree-class target)))

;; ---------------------------------------------------------------------------
;; Event capture & serialisation
;; ---------------------------------------------------------------------------

(def ^:private extra-oracle-types
  "Non-ontology events that are INPUTS to an ontology write path and so belong
   in the frozen log: the judge scores the guard resolves against, and the
   Phase-2 bookend the emitted-tree enrichment and campaign corroboration read."
  #{:judge/score-emitted :sheet/rlm-tree-execution-completed})

(defn- oracle-event? [e]
  (or (= "ontology" (namespace (:event/type e)))
      (contains? extra-oracle-types (:event/type e))))

(defn- store-events [ctx]
  (->> (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))
       (filter oracle-event?)
       vec))

(defn- check-fold-against-live-read-models!
  "Rule out the HARNESS: the pure fold must equal the real projected read
   models, or the oracle would freeze the harness's idea of the state."
  [ctx events scenario]
  (rmp/l1-clear!)
  (let [live-d (rmp/project ctx :ontology/descriptions)
        live-g (rmp/project ctx :ontology/claim-guard)
        pure (fold/fold-outputs events)]
    (when-not (= (or live-d {}) (:descriptions pure))
      (throw (ex-info "pure descriptions fold disagrees with live read model"
                      {:scenario scenario})))
    (when-not (= (or live-g {}) (:claim-guard pure))
      (throw (ex-info "pure claim-guard fold disagrees with live read model"
                      {:scenario scenario})))))

(defn- write-scenario! [{:keys [scenario] :as data}]
  (let [file (io/file fixtures-dir (str (name scenario) ".edn"))]
    (io/make-parents file)
    (binding [*print-namespace-maps* false
              *print-length* nil *print-level* nil]
      (spit file (with-out-str (pp/write data :dispatch pp/code-dispatch)
                               (println))))
    (let [back (fold/read-scenario-string (slurp file))]
      (when-not (= data back)
        (throw (ex-info "scenario file does not round-trip through EDN"
                        {:scenario scenario}))))
    file))

;; ---------------------------------------------------------------------------
;; Scenarios
;; ---------------------------------------------------------------------------

(def scenarios
  "scenario-kw -> {:covers #{...} :drive (fn [ctx])}"
  (atom (sorted-map)))

(defmacro defscenario
  "Register scenario `kw`. An optional docstring after `kw` explains what the
   scenario drives and why; it is documentation only."
  [kw & more]
  (let [[doc covers [ctx] & body] (if (string? (first more)) more (cons nil more))]
    `(swap! scenarios assoc ~kw {:doc ~doc :covers ~covers :drive (fn [~ctx] ~@body)})))

(defn capture-scenario! [kw]
  (let [{:keys [covers drive]} (get @scenarios kw)]
    (with-ctx [ctx]
      (drive ctx)
      (let [events (store-events ctx)]
        (check-fold-against-live-read-models! ctx events kw)
        (let [f (write-scenario! {:scenario kw
                                  :covers (vec (sort covers))
                                  :events events
                                  :outputs (fold/fold-outputs events)})]
          {:scenario kw :file (str f) :events (count events)})))))

(defn capture-all! []
  (mapv capture-scenario! (keys @scenarios)))

;; --- Scenario A consolidator claim path ---

(defscenario :a-consolidator-claim-path
  #{:consolidator/add :consolidator/support :consolidator/contradict :consolidator/edit}
  [ctx]
  (let [target (random-uuid)]
    (with-window! ctx target 3)
    (consolidate! ctx target [{:operation :add :kind :weakness
                               :content "claims success on an empty diff"}
                              {:operation :add :kind :strength
                               :content "verifies with a real command"}
                              {:operation :add :kind :capability
                               :content "edits clojure source files"}
                              {:operation :add :kind :representative-use
                               :content "fixing a failing unit test"}])
    (with-window! ctx target 2)
    (consolidate! ctx target
                  [{:operation :support
                    :target-claim (claim-id-of ctx target "verifies with a real command")}
                   {:operation :contradict
                    :target-claim (claim-id-of ctx target "claims success on an empty diff")}
                   {:operation :edit :kind :guard
                    :target-claim (claim-id-of ctx target "edits clojure source files")
                    :content "do not use for non-clojure source files"
                    :context-guard "the task names a non-clojure language"}])
    (with-window! ctx target 2)
    (consolidate! ctx target
                  [{:operation :support
                    :target-claim (claim-id-of ctx target "verifies with a real command")}
                   {:operation :add :kind :weakness
                    :content "skips the verification command on trivial edits"}])))

;; --- Scenario B legacy backfill ---

(def ^:private legacy-body
  "A pre-claim whole-body description, as the legacy writers recorded one."
  {:capabilities ["reads and edits clojure namespaces"]
   :strengths [{:trait "runs the test namespace after each edit"
                :good-when "the change touches logic with unit tests"
                :recommended-pattern "edit, then run the single test ns"
                :confidence 0.8 :evidence-count 6}]
   :weaknesses [{:trait "reports success without running anything"
                 :avoid-when "the task asks for verified output"
                 :recommended-alternative "always paste the command output"
                 :confidence 0.7 :evidence-count 4}]
   :representative-uses ["repairing a failing unit test"]
   :avoid-when ["tasks that need network access"]
   :summary "legacy hand-recorded description of a clojure editing class"
   :version 3
   :consolidated-from-event-count 12})

(defscenario :b-legacy-backfill
  "Steps: a wholesale legacy body lands first (the pre-claim writer) / the first claim-path consolidation converts the body to claims / (maybe-backfill-legacy-body!) and then records its own add"
  #{:consolidator/legacy-backfill :consolidator/add :wholesale/tree-class}
  [ctx]
  (let [target (random-uuid)]
    (record-whole-body! ctx :tree-class
              {:target-id target :body legacy-body})
    (with-window! ctx target 2)
    (consolidate! ctx target [{:operation :add :kind :strength
                               :content "pastes the verification output"}])))

;; --- Scenario C classification-time deltas ---

(defscenario :c-classification-time-deltas
  "Steps: CV-1: the REAL private producer in orc-service / a second capture against the same, now claim-bearing, class / family birth claims: the REAL private producer"
  #{:classification/cv1-signature :classification/family-birth-claims}
  [ctx]
  (let [cv1-class (random-uuid)
        family (random-uuid)]
    (#'orc-processors/capture-classification-signature!
      ctx cv1-class "task: repair a failing clojure unit test in util.clj")
    (#'orc-processors/capture-classification-signature!
      ctx cv1-class "task: add a missing test for the parser")
    (#'orc-processors/birth-description-claims!
      ctx family "subject matter: invoices; material: pdf; output: json"
      "task: extract line items from a pdf invoice")))

;; --- Scenario D emitted-tree enrichment & campaign corroboration ---

(defn- last-event-of [ctx type]
  (last (filterv #(= type (:event/type %))
                 (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))))

(defn- emit-bookend!
  "The REAL `:sheet/record-rlm-tree-execution-completion` command, then the
   event it appended read back from the store (the processor's input)."
  [ctx [source-sheet-id source-tick-id] fingerprint status tree source-text]
  (command! ctx :sheet/record-rlm-tree-execution-completion
            {:sheet-id (random-uuid) :tick-id (random-uuid)
             :trajectory [] :total-usage {} :task-fingerprint "oracle-task"
             :tree-fingerprint fingerprint :status status :duration-ms 10
             :generated-tree tree :generated-tree-source source-text
             :source-sheet-id source-sheet-id :source-tick-id source-tick-id})
  (last-event-of ctx :sheet/rlm-tree-execution-completed))

(defn- append-occurrence-verdict!
  "Append the `:ontology/tree-class-occurrence-recorded` fact EXACTLY as the
   `record-tree-class-occurrence` handler builds it. That command's own
   admissibility check needs a full terminal researcher campaign in the store
   (task-classified + a terminal node completion); this scenario's subject is
   the corroboration writer that CONSUMES the fact, so the fact is appended
   directly (same type, tags and body)."
  [ctx class-id [sheet-id tick-id] verdict]
  (let [node-id (random-uuid)]
    (es/append (:event-store ctx)
               {:tenant-id (:tenant-id ctx)
                :events [(es/->event
                           {:type :ontology/tree-class-occurrence-recorded
                            :tags #{[:tick tick-id] [:node node-id]
                                    [:description-target class-id]}
                            :body {:source-sheet-id sheet-id
                                   :source-tick-id tick-id
                                   :source-node-id node-id
                                   :source-completion-event-id (random-uuid)
                                   :assigned-tree-id class-id
                                   :verdict verdict
                                   :recorded-at "2026-01-01T00:00:00Z"}})]})
    (last-event-of ctx :ontology/tree-class-occurrence-recorded)))

(defn- enrich! [ctx bookend]
  (processors/enrich-tree-class-with-emitted-dsl! (assoc ctx :event bookend)))

(defn- corroborate! [ctx verdict-event]
  (processors/corroborate-worked-patterns-from-occurrence!
    (assoc ctx :event verdict-event)))

(defscenario :d-emitted-tree-enrichment-and-corroboration
  "Steps: success -> :strength add; same source again -> :support / same fingerprint, different exact source -> :edit / failure -> :weakness add; repeat -> :support / a bookend with no fingerprint is a no-op (no event expected) / campaign verdicts corroborate the worked shape (never create one) / a :failure verdict reinforces nothing"
  #{:enrichment/emitted-tree-success :enrichment/emitted-tree-failure
    :enrichment/campaign-corroboration}
  [ctx]
  (let [cls (random-uuid)
        occ1 (observe! ctx cls)
        occ2 (observe! ctx cls)
        worked '(sequence (llm "plan") (llm "act"))]
    (enrich! ctx (emit-bookend! ctx occ1 "fp-worked" :success worked (pr-str worked)))
    (enrich! ctx (emit-bookend! ctx occ2 "fp-worked" :success worked (pr-str worked)))
    (enrich! ctx (emit-bookend! ctx occ2 "fp-worked" :success worked
                                "(sequence (llm \"plan\") (llm \"act\" :retries 1))"))
    (enrich! ctx (emit-bookend! ctx occ1 "fp-failed" :failure '(llm "one-shot") "(llm \"one-shot\")"))
    (enrich! ctx (emit-bookend! ctx occ2 "fp-failed" :failure '(llm "one-shot") "(llm \"one-shot\")"))
    (enrich! ctx (assoc (emit-bookend! ctx occ1 nil :success worked (pr-str worked))
                        :tree-fingerprint nil))
    (corroborate! ctx (append-occurrence-verdict! ctx cls occ1 :success))
    (corroborate! ctx (append-occurrence-verdict! ctx cls occ2 :success))
    (corroborate! ctx (append-occurrence-verdict! ctx cls occ1 :failure))))

;; --- Scenario E claim lifecycle edges ---

(defn- record-deltas!
  "Dispatch `deltas` at the target's CURRENT claim-set version (or `version`)."
  ([ctx target deltas] (record-deltas! ctx target deltas
                                       (ontology/get-claim-set-version ctx :tree-class target)))
  ([ctx target deltas version]
   (command! ctx :ontology/record-claim-deltas
             {:granularity :tree-class :target-identifier target
              :deltas (vec deltas) :evidence-event-count 0
              :claim-set-version version})))

(defn- judged-delta [op kind content episodes & {:as extra}]
  (merge {:operation op :kind kind :content content :episodes (vec episodes)
          :from-legacy-corpus false :evidence-basis :judged-occurrences}
         extra))

(defscenario :e-claim-lifecycle-edges
  "Driven with `:ontology/record-claim-deltas` directly (the one choke point every claim writer goes through) so each delta is exact; the consolidator and mechanical producers are exercised by scenarios A-D. Steps: creation: a judged guard, a judged weakness, and an AUTHORED guard / (born :validated, no episodes) / PROMOTION: support 2 -> 5 with post-guard episodes earns :validated / DEMOTION: one contradiction drops support under the threshold / RETIREMENT: a second contradiction on a support-2 claim exhausts it / the AUTHORED claim stays :validated at low support (one contradiction) / a second claim is promoted and STAYS :validated, so the frozen end state / shows a promotion as well as the demotion above / STALE-VERSION REFUSAL: a consolidation that reasoned over an old version / EXCLUDED UNGROUNDED DELTA, mixed batch: the grounded add is kept, the / ungrounded one (an occurrence nothing ever judged) is excluded + recorded / EXCLUDED, whole batch: nothing is recorded, the version stands still"
  #{:lifecycle/retirement-at-exhausted-support
    :lifecycle/authored-claim-validated-at-creation
    :lifecycle/status-promotion :lifecycle/status-demotion
    :lifecycle/stale-version-refusal :lifecycle/excluded-ungrounded-delta
    :consolidator/add :consolidator/support :consolidator/contradict}
  [ctx]
  (let [t (random-uuid)
        [e1 e2 e3 e4 e5 e6] (with-window! ctx t 6)
        id-of #(claim-id-of ctx t %)]
    (record-deltas! ctx t
                    [(judged-delta :add :guard "do not use on binary files" [e1])
                     (judged-delta :add :weakness "loops on ambiguous tasks" [e1])
                     {:operation :add :kind :guard
                      :content "never touch the production config"
                      :episodes [] :from-legacy-corpus false
                      :evidence-basis :authored}])
    (doseq [e [e2 e3 e4]]
      (record-deltas! ctx t [(judged-delta :support :guard "do not use on binary files" [e]
                                           :target-claim (id-of "do not use on binary files"))]))
    (record-deltas! ctx t [(judged-delta :contradict :guard "do not use on binary files" [e5]
                                         :target-claim (id-of "do not use on binary files"))])
    (doseq [e [e5 e6]]
      (record-deltas! ctx t [(judged-delta :contradict :weakness "loops on ambiguous tasks" [e]
                                           :target-claim (id-of "loops on ambiguous tasks"))]))
    (record-deltas! ctx t [(judged-delta :contradict :guard "never touch the production config" [e6]
                                         :target-claim (id-of "never touch the production config"))])
    (record-deltas! ctx t [(judged-delta :add :capability "reads large diffs" [e1])])
    (doseq [e [e2 e3 e4]]
      (record-deltas! ctx t [(judged-delta :support :capability "reads large diffs" [e]
                                           :target-claim (id-of "reads large diffs"))]))
    (record-deltas! ctx t [(judged-delta :add :strength "reasoned over a stale set" [e1])]
                    (dec (ontology/get-claim-set-version ctx :tree-class t)))
    (record-deltas! ctx t [(judged-delta :add :strength "kept grounded insight" [e2])
                           (judged-delta :add :strength "never judged insight"
                                         [[(random-uuid) (random-uuid)]])])
    (record-deltas! ctx t [(judged-delta :add :weakness "also never judged"
                                         [[(random-uuid) (random-uuid)]])])))

;; --- Scenario F wholesale bodies mints seed subset ---

(defn- wholesale-body [summary & {:as extra}]
  (merge {:capabilities ["a capability"] :strengths [] :weaknesses []
          :representative-uses ["a use"] :avoid-when ["a guard"]
          :summary summary :version 1 :consolidated-from-event-count 0}
         extra))

(defscenario :f-wholesale-bodies-mints-and-seeds
  "Steps: wholesale bodies, one per granularity, as the pre-claim writer recorded them / a second version at the same node-type target: history accumulates / a behavioural-subtree body: a tree-fingerprint write carrying :scope / behavioural-subtree MINT: the real command (audit event + body event) / domain-child MINT: the real command. No birth-description, so no / embedding model is invoked (no model download in this slice). / SEED SUBSET: the real private emitters seed-baseline-corpus! loops over, / applied to the first few seeds of each shipped seed file instead of all 68"
  #{:wholesale/node-type :wholesale/node-instance :wholesale/tree-fingerprint
    :wholesale/behavioral-subtree :wholesale/tree-class
    :mint/behavioral-subtree :mint/domain-child :seed/baseline-subset}
  [ctx]
  (let [sheet (random-uuid) node (random-uuid)]
    (record-whole-body! ctx :node-type
              {:target-id :llm :body (wholesale-body "llm node type")})
    (record-whole-body! ctx :node-instance
              {:target-id [sheet node] :body (wholesale-body "one llm node instance")})
    (record-whole-body! ctx :tree-fingerprint
              {:target-id "sha-structural-1" :body (wholesale-body "a structural fingerprint")})
    (record-whole-body! ctx :node-type
              {:target-id :llm :body (wholesale-body "llm node type, revised" :version 2)})
    (record-whole-body! ctx :tree-fingerprint
              {:target-id "behavioral-oracle-1"
               :body (wholesale-body "a behavioural subtree"
                                     :scope :behavioral-subtree)})
    (record-whole-body! ctx :tree-class
              {:target-id (random-uuid) :body (wholesale-body "a tree-class")})
    (command! ctx :ontology/mint-behavioral-subtree
              {:name "oracle-minted-behavior"
               :parent-behavior "bf47c816-2833-320e-9fbd-6ae109275ab0"
               :body (wholesale-body "a minted subbehavior")
               :provenance :agent-minted})
    (command! ctx :ontology/mint-domain-child
              {:parent-tree-id (random-uuid) :child-tree-id (random-uuid)
               :domain-label "oracle domain family"})
    (let [node-types (logic/read-seeds "seeds/node-types.edn")
          tree-classes (logic/read-seeds "seeds/tree-classes.edn")
          behaviorals (logic/read-seeds "seeds/behavioral-subtrees.edn")
          children (logic/read-seeds "seeds/behavioral-subtree-children.edn")]
      (doseq [seed (take 2 node-types)]
        (record-whole-body! ctx :node-type (select-keys seed [:target-id :body])))
      (doseq [seed (take 1 tree-classes)]
        (record-whole-body! ctx :tree-fingerprint (select-keys seed [:target-id :body]))
        (record-whole-body! ctx :tree-class (select-keys seed [:target-id :body])))
      (doseq [seed (take 1 behaviorals)]
        (record-whole-body! ctx :tree-fingerprint (select-keys seed [:target-id :body])))
      (doseq [seed (take 1 children)] (#'commands/emit-behavioral-child! ctx seed)))))

;; --- Scenario G interleaved targets accumulating history ---

(defscenario :g-interleaved-targets-history
  "Steps: interleave consolidations across two tree-class targets / a WHOLESALE write onto a claim-backed target: replaces :current, leaves / the claims (see the report's findings), then the next claim delta / reassembles :current from the claims again / a tree-fingerprint target mixing a wholesale body and an authored claim"
  #{:history/interleaved-targets :consolidator/add :consolidator/support
    :consolidator/edit :wholesale/tree-class :wholesale/tree-fingerprint}
  [ctx]
  (let [t1 (random-uuid) t2 (random-uuid)]
    (with-window! ctx t1 2)
    (with-window! ctx t2 2)
    (consolidate! ctx t1 [{:operation :add :kind :strength :content "t1 first strength"}
                          {:operation :add :kind :guard :content "t1 first guard"}])
    (consolidate! ctx t2 [{:operation :add :kind :capability :content "t2 first capability"}])
    (with-window! ctx t1 1)
    (consolidate! ctx t1 [{:operation :support
                           :target-claim (claim-id-of ctx t1 "t1 first strength")}
                          {:operation :add :kind :weakness :content "t1 first weakness"}])
    (with-window! ctx t2 1)
    (consolidate! ctx t2 [{:operation :edit :kind :strength
                           :target-claim (claim-id-of ctx t2 "t2 first capability")
                           :content "t2 capability reworded as a strength"}])
    (record-whole-body! ctx :tree-class
              {:target-id t1 :body (wholesale-body "wholesale over a claim-backed body"
                                                   :version 9)})
    (with-window! ctx t1 1)
    (consolidate! ctx t1 [{:operation :support
                           :target-claim (claim-id-of ctx t1 "t1 first guard")}])
    (record-whole-body! ctx :tree-fingerprint
              {:target-id "fp-mixed" :body (wholesale-body "fingerprint body")})
    (command! ctx :ontology/record-claim-deltas
              {:granularity :tree-fingerprint :target-identifier "fp-mixed"
               :deltas [{:operation :add :kind :guard
                         :content "curated guard on a fingerprint"
                         :episodes [] :from-legacy-corpus false
                         :evidence-basis :authored}]
               :evidence-event-count 0
               :claim-set-version (ontology/get-claim-set-version
                                    ctx :tree-fingerprint "fp-mixed")})
    (record-whole-body! ctx :tree-fingerprint
              {:target-id "fp-mixed" :body (wholesale-body "fingerprint body v2" :version 2)})))
