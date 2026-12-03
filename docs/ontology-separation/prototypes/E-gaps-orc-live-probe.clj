;; E-gaps ORC live probe: E2, E9, E17 and E19 against a running orc-dev with a real model.
;; It prints `PROBE <experiment> <check> PASS|FAIL <evidence>` lines and `PROBE SUMMARY <pass>/<total>`.
;; It writes nothing into the repository.
;;
;; Run from the ORC worktree root (OPENROUTER_API_KEY must be set; it is never printed):
;;   cd /Users/darylroberts/Desktop/Code/orc-ontology-separation
;;   LLM_PROVIDER=openrouter clojure -M:dev:test docs/ontology-separation/prototypes/E-gaps-orc-live-probe.clj \
;;     > <scratch>/egaps-orc/probe.log 2>&1
;;
;; Order: E19 (learning switch off), E17 and E9 (fresh tenants, no model), then E2 (learning on).
(require '[dev]
         '[ai.obney.orc.orc-service.interface :as orc]
         '[ai.obney.orc.ontology.interface :as ont]
         '[ai.obney.orc.evaluation.interface :as evaluation]
         '[ai.obney.grain.event-store-v3.interface :as es]
         '[ai.obney.grain.command-processor-v2.interface :as cp]
         '[ai.obney.grain.time.interface :as time]
         '[litellm.router :as router]
         '[clojure.string :as str]
         '[clojure.set])

(def models ["google/gemini-3-flash-preview" "google/gemini-2.5-flash"])
(defn provider-config [model]
  {:provider :openrouter :model model
   :config {:api-base "https://openrouter.ai/api/v1" :api-key (System/getenv "OPENROUTER_API_KEY")}})
(router/register! :openrouter (provider-config (first models)))
(doseq [m models] (router/register! (keyword "openrouter" m) (provider-config m)))

;; --- reporting
(def results (atom []))
(defn cut [x n] (let [s (if (string? x) x (pr-str x))] (if (> (count s) n) (str (subs s 0 n) "...") s)))
(defn check! [exp name pass? evidence]
  (swap! results conj {:exp exp :name name :pass? (boolean pass?)})
  (println "PROBE" exp name (if pass? "PASS" "FAIL") (cut evidence 900))
  (flush))
(defn note! [exp & xs] (apply println "NOTE" exp (map #(cut % 1500) xs)) (flush))

;; --- helpers
(defn ctx0 [] (dev/ctx))
(defn tenant-ctx [] (assoc (ctx0) :tenant-id (random-uuid)))
(defn events-of
  ([ctx] (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))
  ([ctx types] (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types (set types)}))))
(defn cmd! [ctx name payload]
  (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                  :command/timestamp (time/now)} payload))))
(defn anomaly? [r] (:cognitect.anomalies/category r))
(defn cmd-ok! [ctx name payload]
  (let [r (cmd! ctx name payload)]
    (when (anomaly? r) (throw (ex-info (str "command refused " name) {:result (cut r 1500)})))
    r))
(defn settle!
  "Wait until the tenant's event count has been unchanged for quiet-ms."
  [ctx quiet-ms max-ms]
  (let [start (System/currentTimeMillis)]
    (loop [last -1 since (System/currentTimeMillis)]
      (Thread/sleep 500)
      (let [n (count (events-of ctx)) now (System/currentTimeMillis)]
        (cond (> (- now start) max-ms) false
              (not= n last) (recur n now)
              (>= (- now since) quiet-ms) true
              :else (recur n since))))))
(defn type-name [e] (str (:event/type e)))

(defn researcher-wf [wf-name]
  (orc/workflow wf-name
    (orc/blackboard {:task [:string {:description "The task, with every detail the answer needs."}]
                     :answer [:string {:description "The complete answer to the task."}]})
    (orc/repl-researcher "researcher"
      :model (first models) :reads [:task] :writes [:answer]
      :instruction "Answer the task in one short sentence."
      :max-iterations 3
      :options {:max-tokens 8000 :max-retries 1}
      :rlm {:recursive? true :checkpointed? true :auto-classify? true
            :timeouts {:provider-ms 90000 :iteration-ms 120000 :phase2-ms 180000 :campaign-ms 300000}})))

(defn node-id-of [ctx sheet-id node-name]
  (:id (first (filter #(= node-name (:name %)) (orc/get-nodes-for-sheet ctx sheet-id)))))

(defn authored [content kind]
  {:operation :add :kind kind :content content :episodes []
   :from-legacy-corpus false :evidence-basis :authored})

;; --- instrumentation: observe the researcher prompt block the classification wedge produces
(def injected-blocks (atom []))
(let [v (requiring-resolve 'ai.obney.orc.orc-service.core.todo-processors/apply-r05-classifier-context)]
  (alter-var-root v
    (fn [f]
      (fn [node ctx]
        (let [result (f node ctx)]
          (try (swap! injected-blocks conj {:node-id (:id node) :tick-id (:tick-id ctx)
                                            :suggested-block? (str/includes? (str (:instruction result)) "## Suggested patterns from corpus")
                                            :classified? (some? (get-in node [:orc.runtime/classification :r05-classifier]))})
               (catch Throwable _ nil))
          result)))))

(println "PROBE starting orc-dev")
(dev/start!)
(def main-ctx (ctx0))
(println "PROBE tenant" (:tenant-id main-ctx) "learning-judges-enabled" (evaluation/get-learning-judges-enabled? main-ctx))

;; ============================================================================
;; E19: an authored :context no longer switches auto-classification off
;; ============================================================================
(defn e19 []
  (let [exp "E19"
        ctx main-ctx]
    (ont/seed-baseline-corpus! ctx)
    (settle! ctx 3000 120000)
    (let [wf-plain (orc/build-workflow! ctx (researcher-wf "e19-plain"))
          wf-ctx (orc/build-workflow! ctx (researcher-wf "e19-context"))
          nid-plain (node-id-of ctx wf-plain "researcher")
          nid-ctx (node-id-of ctx wf-ctx "researcher")
          legacy-context {:problem-type "problem:Extraction" :tree-id (random-uuid)
                          :self-learning? true :include-patterns true :include-failures true}
          _ (es/append (:event-store ctx)
                       {:tenant-id (:tenant-id ctx)
                        :events [(es/->event {:type :sheet/node-context-set
                                              :tags #{[:sheet wf-ctx] [:node nid-ctx]}
                                              :body {:sheet-id wf-ctx :node-id nid-ctx :context legacy-context}})]})
          node-ctx (some #(when (= nid-ctx (:id %)) %) (orc/get-nodes-for-sheet ctx wf-ctx))
          legacy-events (events-of ctx [:sheet/node-context-set])]
      (check! exp "legacy-context-event-is-stored-and-ignored-by-the-node"
              (and (= 1 (count legacy-events)) (not (contains? node-ctx :context))
                   (not (contains? node-ctx :orc.runtime/classification)))
              {:legacy-context-events (count legacy-events) :node-has-context? (contains? node-ctx :context)
               :node-keys (sort (keys node-ctx))})
      (let [task "What is 17 multiplied by 23? Reply with the number in a short sentence."
            run (fn [sheet node-id label]
                  (let [tick (random-uuid)
                        t0 (System/currentTimeMillis)
                        result (orc/execute ctx sheet {:task task} :tick-id tick :timeout-ms 600000 :llm-call-budget 40)]
                    (settle! ctx 5000 300000)
                    (let [evs (events-of ctx)
                          classif (filterv #(and (re-find #"task-classified|task-classification-deferred" (type-name %))
                                                 (= node-id (:source-node-id %))) evs)
                          injection (filterv #(and (re-find #"injection" (type-name %)) (= tick (:tick-id %))) evs)
                          blocks (filterv #(= node-id (:node-id %)) @injected-blocks)]
                      (println "PROBE-INFO" label "status" (:status result) "seconds" (quot (- (System/currentTimeMillis) t0) 1000))
                      {:label label :status (:status result) :error (:error result) :answer (get-in result [:outputs :answer])
                       :classification-events (mapv (fn [e] {:type (:event/type e) :assigned (:assigned-tree-id e)
                                                             :confidence (:confidence e) :fresh-mint? (:was-fresh-mint? e)})
                                                    classif)
                       :injection-events (mapv (fn [e] {:type (:event/type e) :arm (:arm e) :rendered-chars (:rendered-chars e)
                                                        :hash (some-> (:prompt-content-hash e) (subs 0 12))})
                                               injection)
                       :blocks (mapv #(select-keys % [:suggested-block? :classified?]) blocks)})))
            plain (run wf-plain nid-plain :plain)
            authored-run (run wf-ctx nid-ctx :with-context)
            wf-plain2 (orc/build-workflow! ctx (researcher-wf "e19-plain-control"))
            plain2 (run wf-plain2 (node-id-of ctx wf-plain2 "researcher") :plain-control)]
        (note! exp "plain-control" plain2)
        (note! exp "plain" plain)
        (note! exp "with-context" authored-run)
        (doseq [r [plain authored-run plain2]]
          (check! exp (str "wedge-ran-" (name (:label r)))
                  (= 1 (count (filter #(= :classification/task-classified (:type %)) (:classification-events r))))
                  (:classification-events r))
          (check! exp (str "prompt-carries-suggested-patterns-" (name (:label r)))
                  (and (seq (:blocks r)) (every? :suggested-block? (:blocks r))
                       (seq (:injection-events r)) (every? #(pos? (or (:rendered-chars %) 0)) (:injection-events r)))
                  {:blocks (:blocks r) :injection (:injection-events r)}))
        (let [shape (fn [r] {:status (:status r)
                             :classification-types (mapv :type (:classification-events r))
                             :arms (vec (distinct (map :arm (:injection-events r))))
                             :every-prompt-has-block? (boolean (and (seq (:blocks r)) (every? :suggested-block? (:blocks r))))
                             :every-prompt-classified? (boolean (and (seq (:blocks r)) (every? :classified? (:blocks r))))})]
          (check! exp "same-run-shape-with-and-without-context"
                  (= (shape plain) (shape authored-run) (shape plain2))
                  {:plain (shape plain) :with-context (shape authored-run) :plain-control (shape plain2)
                   :assigned {:plain (map :assigned (:classification-events plain)) :with-context (map :assigned (:classification-events authored-run))
                              :plain-control (map :assigned (:classification-events plain2))}
                   :confidence {:plain (map :confidence (:classification-events plain)) :with-context (map :confidence (:classification-events authored-run))
                                :plain-control (map :confidence (:classification-events plain2))}
                   :fresh-mint {:plain (map :fresh-mint? (:classification-events plain)) :with-context (map :fresh-mint? (:classification-events authored-run))
                                :plain-control (map :fresh-mint? (:classification-events plain2))}
                   :turn-block-counts {:plain (count (:blocks plain)) :with-context (count (:blocks authored-run)) :plain-control (count (:blocks plain2))}
                   :authored-context-tree-id (str (:tree-id legacy-context))
                   :authored-tree-assigned? (boolean (some #(= (:tree-id legacy-context) (:assigned %)) (:classification-events authored-run)))}))
        (check! exp "both-runs-succeed"
                (and (= :success (:status plain)) (= :success (:status authored-run)) (= :success (:status plain2)))
                {:plain (:status plain) :with-context (:status authored-run) :plain-control (:status plain2)
                 :plain-error (:error plain) :ctx-error (:error authored-run)})))))

;; ============================================================================
;; E17: legacy names and new names give the same learned state and the same guards
;; ============================================================================
(defn claim-view [ctx target]
  (->> (ont/get-claims ctx :tree-class target)
       (map #(select-keys % [:kind :content :status :support :context-guard]))
       (sort-by :content) vec))
(defn claim-ids [ctx target] (set (map :claim-id (ont/get-claims ctx :tree-class target))))

(defn e17 []
  (let [exp "E17"
        a (tenant-ctx) b (tenant-ctx)
        target (random-uuid)
        d1 [(authored "never force-push to a shared branch" :guard)
            (authored "reads the failing test before editing" :strength)
            (authored "loops on ambiguous tasks" :weakness)]
        d2 [(authored "keeps secrets out of logs" :guard)]
        rec (fn [ctx name deltas version]
              (cmd! ctx name {:granularity :tree-class :target-identifier target :deltas deltas
                              :evidence-event-count 0 :claim-set-version version}))]
    ;; tenant B: new names throughout
    (let [r1 (rec b :living-description/record-claim-deltas d1 0)
          r2 (rec b :living-description/record-claim-deltas d2 (ont/get-claim-set-version b :tree-class target))]
      (check! exp "tenant-B-new-name-history-written"
              (and (not (anomaly? r1)) (not (anomaly? r2)) (= 2 (ont/get-claim-set-version b :tree-class target)))
              {:version (ont/get-claim-set-version b :tree-class target) :claims (count (ont/get-claims b :tree-class target))}))
    ;; tenant A: the same history recorded under the legacy event name, then replayed by the documented cutover
    (let [b-claim-events (filterv #(and (= :living-description/claim-deltas-recorded (:event/type %))
                                        (= target (:target-identifier %)))
                                  (events-of b))
          legacy (mapv (fn [e] (es/->event {:type :ontology/claim-deltas-recorded :tags (:event/tags e)
                                            :body (dissoc e :event/id :event/timestamp :event/type :event/tags)}))
                       b-claim-events)
          appended (es/append (:event-store a) {:tenant-id (:tenant-id a) :events legacy})
          cutover (ont/cut-over! a)
          a-types (frequencies (map :event/type (events-of a)))]
      (check! exp "tenant-A-history-holds-only-legacy-event-names"
              (and (not (anomaly? appended)) (not (anomaly? cutover))
                   (= {:ontology/claim-deltas-recorded 2} (select-keys a-types [:ontology/claim-deltas-recorded :living-description/claim-deltas-recorded])))
              {:append-anomaly (anomaly? appended) :cutover cutover :a-event-types a-types})
      ;; guards: stale (version 1 against 2) then fresh (version 2); A uses the legacy COMMAND name, B the new
      (let [stale-d [(authored "a stale addition" :guard)]
            fresh-d [(authored "prefers small reviewable diffs" :strength)]
            a-stale (rec a :ontology/record-claim-deltas stale-d 1)
            b-stale (rec b :living-description/record-claim-deltas stale-d 1)
            a-fresh (rec a :ontology/record-claim-deltas fresh-d (ont/get-claim-set-version a :tree-class target))
            b-fresh (rec b :living-description/record-claim-deltas fresh-d (ont/get-claim-set-version b :tree-class target))
            refused (fn [ctx] (count (filter #(= target (or (:target-identifier %) (:target-id %)))
                                             (events-of ctx [:living-description/claim-deltas-refused :ontology/claim-deltas-refused]))))
            a-types2 (frequencies (map :event/type (events-of a)))]
        (check! exp "legacy-command-name-dispatches-live-and-writes-new-event-name"
                (and (not (anomaly? a-fresh)) (= 1 (get a-types2 :living-description/claim-deltas-recorded 0))
                     (= 2 (get a-types2 :ontology/claim-deltas-recorded 0)))
                {:a-event-types a-types2 :note "the 2 legacy-named events are the replayed history; the 1 new-named event is the legacy command's fresh decision"})
        (check! exp "stale-decision-refused-in-both"
                (and (= (anomaly? a-stale) (anomaly? b-stale)) (= 1 (refused a)) (= 1 (refused b)))
                {:a-stale-anomaly (anomaly? a-stale) :b-stale-anomaly (anomaly? b-stale) :a-refusal-events (refused a) :b-refusal-events (refused b)
                 :a-result (cut (dissoc a-stale :command) 300) :b-result (cut (dissoc b-stale :command) 300)})
        (check! exp "fresh-decision-succeeds-in-both"
                (and (not (anomaly? a-fresh)) (not (anomaly? b-fresh)))
                {:a-fresh-anomaly (anomaly? a-fresh) :b-fresh-anomaly (anomaly? b-fresh)})
        (let [va (ont/get-claim-set-version a :tree-class target) vb (ont/get-claim-set-version b :tree-class target)
              ca (claim-view a target) cb (claim-view b target)
              norm (fn [d] (str/replace (str d) #"\d{4}-\d\d-\d\dT[0-9:.+\-]+" "<timestamp>"))
              da (norm (ont/get-description a :tree-class target)) db (norm (ont/get-description b :tree-class target))]
          (check! exp "identical-claim-set-version" (and (= va vb) (= 3 va)) {:a va :b vb})
          (check! exp "identical-get-claims" (and (= ca cb) (= 5 (count ca)))
                  {:a-count (count ca) :b-count (count cb) :a-kinds (frequencies (map :kind ca)) :b-kinds (frequencies (map :kind cb))
                   :compared "kind content status support context-guard, claim-id excluded"
                   :diff (when (not= ca cb) (cut [(remove (set cb) ca) (remove (set ca) cb)] 600))})
          (check! exp "replayed-history-claim-ids-identical"
                  (= 4 (count (clojure.set/intersection (claim-ids a target) (claim-ids b target))))
                  {:shared-claim-ids (count (clojure.set/intersection (claim-ids a target) (claim-ids b target)))
                   :a-only (count (clojure.set/difference (claim-ids a target) (claim-ids b target)))
                   :note "the fresh decision's claim is minted per tenant, so its id may differ"})
          (check! exp "identical-description" (and (= da db) (str/includes? da "force-push") (str/includes? da "secrets"))
                  {:a-chars (count da) :b-chars (count db) :equal? (= da db)
                   :compared "the whole description body, write timestamps normalised"
                   :diff (when (not= da db)
                           (cut {:a da :b db} 2400))}))))))

;; ============================================================================
;; E9: two tenants search only their own descriptions
;; ============================================================================
(defn e9 []
  (let [exp "E9"
        a (tenant-ctx) b (tenant-ctx)
        ta (random-uuid) tb (random-uuid)
        rec (fn [ctx target deltas]
              (cmd! ctx :living-description/record-claim-deltas
                    {:granularity :tree-class :target-identifier target :deltas deltas
                     :evidence-event-count 0 :claim-set-version 0}))
        ra (rec a ta [(authored "Translates a spreadsheet of supplier invoices into ledger entries" :capability)
                      (authored "Reconciles invoice totals against purchase orders" :strength)])
        rb (rec b tb [(authored "Bakes a sourdough loaf and checks the crumb and crust" :capability)
                      (authored "Proofs the dough overnight in a cold fridge" :strength)])
        search (fn [ctx q] (mapv #(-> % :document-metadata :target-id str) (ont/search-descriptions ctx {:query q :k 10})))
        a-inv (search a "supplier invoices ledger entries") a-bak (search a "sourdough bread baking crust")
        b-inv (search b "supplier invoices ledger entries") b-bak (search b "sourdough bread baking crust")]
    (check! exp "each-tenant-recorded-a-description"
            (and (not (anomaly? ra)) (not (anomaly? rb)))
            {:a-anomaly (anomaly? ra) :b-anomaly (anomaly? rb) :tenant-a (str (:tenant-id a)) :tenant-b (str (:tenant-id b))
             :a-target (str ta) :b-target (str tb)})
    (check! exp "A-finds-its-own-description" (some #{(str ta)} a-inv) {:query "invoices" :hits a-inv})
    (check! exp "B-finds-its-own-description" (some #{(str tb)} b-bak) {:query "sourdough" :hits b-bak})
    (check! exp "A-never-finds-B's" (and (not-any? #{(str tb)} a-inv) (not-any? #{(str tb)} a-bak))
            {:a-invoice-hits a-inv :a-sourdough-hits a-bak :b-target (str tb)})
    (check! exp "B-never-finds-A's" (and (not-any? #{(str ta)} b-inv) (not-any? #{(str ta)} b-bak))
            {:b-invoice-hits b-inv :b-sourdough-hits b-bak :a-target (str ta)})))

;; ============================================================================
;; E2: learning from an ordinary (non-researcher) tree
;; ============================================================================
(defn e2 []
  (let [exp "E2"
        ctx main-ctx
        wf (orc/workflow "e2-summary"
             (orc/blackboard {:text [:string {:description "The text to work on."}]
                              :result [:string {:description "The result the instruction asks for."}]})
             (orc/judges {:fb {:type :grounding}})
             (orc/llm "worker" :model (first models) :reads [:text] :writes [:result]
                      :instruction "Summarise the text in two sentences, keeping every number it gives."
                      :judges ["fb"]))
        sheet (orc/build-workflow! ctx wf)
        node (node-id-of ctx sheet "worker")
        _ (cmd-ok! ctx :evaluation/set-learning-judges-enabled {:enabled? true})
        _ (cmd-ok! ctx :living-description/set-consolidation-threshold {:target-type :node-instance :threshold 2})
        _ (doseq [t [:node-type :tree-fingerprint :tree-class]]
            (cmd-ok! ctx :living-description/set-consolidation-threshold {:target-type t :threshold 1000000}))
        _ (cmd-ok! ctx :living-description/set-tree-tracking {:sheet-id sheet :enabled? true})
        _ (Thread/sleep 1000)
        texts ["The bakery sold 1,240 loaves in March, up 18% on February. Sourdough made up 46% of sales; the new rye loaf sold 95 units in its first week."
               "Club membership reached 312 runners this year. 41 members finished their first marathon and 9 ran an ultra; average weekly volume rose from 28 km to 34 km."
               "The new oven cuts bake time from 42 to 35 minutes and holds 12 loaves. Energy use fell 11% in the first month, saving about 230 euros."]
        node-target [sheet node]]
    (check! exp "setup"
            (and (true? (evaluation/get-learning-judges-enabled? ctx)) (true? (ont/get-tree-tracking? ctx sheet))
                 (= 2 (ont/get-consolidation-threshold ctx :node-instance)) (some? node))
            {:learning (evaluation/get-learning-judges-enabled? ctx) :tracking (ont/get-tree-tracking? ctx sheet)
             :node-instance-threshold (ont/get-consolidation-threshold ctx :node-instance)
             :workflow-threshold (ont/get-consolidation-threshold ctx :workflow) :sheet (str sheet) :node (str node)})
    (doseq [[i t] (map-indexed vector texts)]
      (let [t0 (System/currentTimeMillis)
            r (orc/execute ctx sheet {:text t} :timeout-ms 300000 :llm-call-budget 40)]
        (settle! ctx 8000 420000)
        (println "PROBE-INFO e2 run" (inc i) (:status r) "seconds" (quot (- (System/currentTimeMillis) t0) 1000))))
    (settle! ctx 10000 420000)
    (let [evs (events-of ctx)
          by-type (group-by :event/type evs)
          scores (filterv #(and (= sheet (:sheet-id %)) (= node (:node-id %))) (get by-type :judge/score-emitted))
          relevant (get by-type :living-description/relevant-learning-event-recorded)
          rel-node (filterv #(and (= :node-instance (:target-type %)) (= node-target (:target-id %))) relevant)
          rel-wf (filterv #(and (= :workflow (:target-type %)) (= sheet (:target-id %))) relevant)
          rel-type (filterv #(= :node-type (:target-type %)) relevant)
          deltas (get by-type :living-description/claim-deltas-recorded)
          deltas-of (fn [g id] (filterv #(and (= g (:granularity %)) (= id (:target-identifier %))) deltas))
          node-deltas (deltas-of :node-instance node-target)
          wf-deltas (deltas-of :workflow sheet)
          bases (fn [ds] (frequencies (mapcat #(map :evidence-basis (:deltas %)) ds)))
          kinds (fn [ds] (frequencies (mapcat #(map (juxt :operation :kind) (:deltas %)) ds)))
          claims-of (fn [g id] (mapv #(select-keys % [:kind :status :support]) (ont/get-claims ctx g id)))
          requests (get by-type :living-description/consolidation-requested)
          outcomes (select-keys by-type [:living-description/consolidation-skipped :living-description/consolidation-failed
                                         :living-description/promotion-evidence-excluded :living-description/claim-deltas-refused])]
      (note! exp "event-type-counts" (into {} (map (fn [[k v]] [k (count v)]) (filter (fn [[k _]] (re-find #"judge|living-description|sheet/node-execution-completed" (str k))) by-type))))
      (note! exp "outcome-events" (into {} (map (fn [[k v]] [k (mapv #(select-keys % [:target-type :target-id :reason :error :message :granularity :target-identifier]) v)]) outcomes)))
      (check! exp "judge-scored-results-with-feedback"
              (and (= 3 (count scores)) (every? #(some? (:feedback %)) scores))
              {:scores (count scores) :with-feedback (count (filter :feedback scores)) :values (mapv :score scores)
               :judge-names (distinct (map :judge-name scores))
               :sample-feedback (cut (:feedback (first scores)) 220)})
      (check! exp "scores-count-toward-the-node-instance"
              (= (count scores) (count rel-node))
              {:relevant-learning-events-node-instance (count rel-node) :scores (count scores)
               :source-ids-are-scores? (= (set (map :source-event-id rel-node)) (set (map :event/id scores)))})
      (check! exp "nothing-counts-toward-a-node-type"
              (empty? rel-type) {:relevant-node-type-events (count rel-type)})
      (check! exp "node-instance-consolidates-into-claims"
              (and (seq node-deltas) (seq (ont/get-claims ctx :node-instance node-target)))
              {:requests (count (filter #(and (= :node-instance (:target-type %)) (= node-target (:target-id %))) requests))
               :claim-decisions (count node-deltas) :ops-kinds (kinds node-deltas) :evidence-bases (bases node-deltas)
               :claims (claims-of :node-instance node-target)
               :description-chars (count (str (ont/get-description ctx :node-instance node-target)))})
      (check! exp "node-claims-carry-judged-evidence"
              (boolean (some #(contains? #{:judged-occurrences :judged-runs} (:evidence-basis %))
                             (mapcat :deltas node-deltas)))
              {:evidence-bases (bases node-deltas) :claim-set-version (ont/get-claim-set-version ctx :node-instance node-target)})
      (check! exp "workflow-counts-node-claim-decisions"
              (and (seq rel-wf)
                   (every? (set (map :event/id (concat node-deltas (get by-type :living-description/node-instance-description-updated))))
                           (map :source-event-id rel-wf)))
              {:relevant-workflow-events (count rel-wf) :node-claim-decisions (count node-deltas)
               :workflow-requests (count (filter #(and (= :workflow (:target-type %)) (= sheet (:target-id %))) requests))})
      (check! exp "workflow-consolidates-from-node-claims"
              (and (seq wf-deltas) (seq (ont/get-claims ctx :workflow sheet)) (some? (ont/get-description ctx :workflow sheet)))
              {:claim-decisions (count wf-deltas) :ops-kinds (kinds wf-deltas) :evidence-bases (bases wf-deltas)
               :claims (claims-of :workflow sheet)
               :description-summary (cut (:summary (ont/get-description ctx :workflow sheet)) 300)}))))

;; --- run
(def outcome
  (try
    (doseq [[nm f] [["E19" e19] ["E17" e17] ["E9" e9] ["E2" e2]]]
      (try (f)
           (catch Throwable t
             (check! nm "experiment-ran-without-exception" false (str (.getClass t) " " (.getMessage t) " " (cut (ex-data t) 600)))
             (.printStackTrace t))))
    :done
    (catch Throwable t (.printStackTrace t) :error)))

(let [rs @results n (count rs) p (count (filter :pass? rs))]
  (println "PROBE SUMMARY" (str p "/" n))
  (doseq [exp ["E2" "E9" "E17" "E19"]]
    (let [r (filter #(= exp (:exp %)) rs)]
      (println "PROBE SUMMARY" exp (str (count (filter :pass? r)) "/" (count r))))))
(flush)
(try (dev/stop!) (catch Throwable _))
(shutdown-agents)
(System/exit 0)
