(ns gm1-graph-context-prototype
  "GM-1 /prototype GATE — DOES the Model reliably model pseo earnings as OBSERVATIONS
   whose dimensions resolve to the existing program/institution (not per-row entities,
   not duplicated) once `program` exists in the graph-context, and leave O*NET FLAT?

   Runs the REAL production path (`run-central-evolver!` → the pre-Model graph-context
   step → `delegate-model-extract!` → the real Model :llm) on a pseo-AFTER-ipeds order,
   caps 2/2 in-memory, and DUMPS the pseo model-spec + per-kind draft counts. Wraps the
   model-extract seam to capture the model-spec each source authored (WITH the real
   graph-context it saw). Bounded: future + deref-timeout + (.halt) after.

   Confirm ACROSS ≥2-3 runs (not one). If NOT reliable, STOP + report — do not paper
   over variance.

   USAGE (bounded CLI): clj -M:dev:test -m gm1-graph-context-prototype
   or a single run:      clj -M:dev:test -e \"(require 'gm1-graph-context-prototype) (gm1-graph-context-prototype/one-run! {})\""
  (:require [ai.obney.orc.orc-service.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.core.cq-runner :as cqr]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.orc.ontology.core.graph-context-snapshot :as gcs]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            ;; load the SQLite-v3 store impl so (es/start {:conn {:type :sqlite …}})
            ;; resolves its multimethod (EB12's precedent — pseo needs on-disk events).
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [dscloj.core :as dscloj]
            [litellm.router :as litellm-router]
            [clojure.string :as str]
            [clojure.pprint :as pp]))

(def ipeds-db "/Users/darylroberts/Downloads/output.db")
(def onet-dir "/Users/darylroberts/Downloads/db_30_1_excel")
(def pseo-xlsx "/Users/darylroberts/Downloads/pseo_la.xlsx")
(def default-model "google/gemini-3-flash-preview")

;; The SAME domain goal EB12 uses (the only per-source text; no column names).
(def domain-goal
  (str
   "DOMAIN GOAL — build a comprehensive, connected ontology over these Louisiana "
   "education-and-career sources: the educational programs offered, the fields of "
   "study they belong to, the occupations those fields lead to, the institutions "
   "that offer them, and the earnings / wage outcomes associated with them.\n\n"
   "Where different sources refer to the same real-world entity, MERGE them by "
   "minting the SAME canonical identifier (a stable, shareable id derived from the "
   "code system the source itself uses), so a concept this source contributes and "
   "a concept another source contributes for the same real thing resolve to ONE "
   "node. FIND and USE whatever shared keys or crosswalk information the sources "
   "THEMSELVES provide to connect across sources.\n\n"
   "Carry any numeric OUTCOME a concept has (earnings, wages, employment, growth, "
   "tuition, percentiles) in :attributes as native numbers so they stay queryable.\n\n"
   "This is ONE of several sources that together form the connected graph; mint "
   "your concepts so they will link up with the others by shared canonical id.\n\n"))

(defn register-openrouter! [model]
  (litellm-router/register! :openrouter
                            {:provider :openrouter :model model
                             :config {:api-base "https://openrouter.ai/api/v1"
                                      :api-key (or (System/getenv "OPENROUTER_API_KEY")
                                                   (throw (ex-info "OPENROUTER_API_KEY not set (env only)" {})))}}))

(defn real-llm-judge [{:keys [question evidence]}]
  (let [prompt (cqr/render-judge-prompt question evidence)
        module {:inputs [{:name :request :spec :string :description "The CQ + evidence"}]
                :outputs [{:name :verdict :spec :string}
                          {:name :reasoning :spec :string}
                          {:name :evidence-uris :spec [:vector :string]}
                          {:name :gaps :spec [:vector :string]}]
                :instructions prompt}
        result (dscloj/predict :openrouter module {:request "Evaluate per the rubric above."}
                               {:validate? false :with-metadata? false})
        outputs (or (:outputs result) result)
        raw (str/trim (str/lower-case (or (:verdict outputs) "")))
        verdict (cond (#{"pass" "yes" "true"} raw) :pass
                      (#{"fail" "no" "false"} raw) :fail
                      :else :unknown)]
    {:verdict verdict :reasoning (or (:reasoning outputs) "")
     :evidence-uris (vec (or (:evidence-uris outputs) [])) :gaps (vec (or (:gaps outputs) []))}))

(defn- make-ctx
  "Build the real-Grain harness ctx. `:store` selects the event store — `:sqlite`
   (DEFAULT — the persistent SQLite-v3 file, so pseo's ~10k drafts + events live on
   disk NOT heap; the in-memory store OOMs on a full pseo landing) or `:in-memory`.
   Mirrors EB12's make-ctx (the proven precedent)."
  ([] (make-ctx {}))
  ([{:keys [store] :or {store :sqlite}}]
   (rmp/l1-clear!)
   (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
         dir (str "/tmp/gm1-proto-" (random-uuid))
         db-file (when (= store :sqlite) (str dir "-events.db"))
         store-impl (case store
                      :sqlite (es/start {:conn {:type :sqlite :database-file db-file
                                                :maximum-pool-size 4}
                                         :event-pubsub ps :logger nil})
                      :in-memory (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil}))
         cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir dir :db-name "gm1"
                                                :map-size (* 4 1024 1024 1024)}))
         base-ctx (cond-> {:event-store store-impl :cache cache :tenant-id (random-uuid)
                           :provider :openrouter :dscloj-provider :openrouter
                           :command-registry (cp/global-command-registry)
                           :query-registry (qp/global-query-registry)
                           :event-pubsub ps ::cache-dir dir}
                    db-file (assoc ::db-file db-file))
         processors (reduce-kv (fn [acc pn {:keys [handler-fn topics]}]
                                 (assoc acc pn (tp/start {:event-pubsub ps :topics topics
                                                          :handler-fn handler-fn :context base-ctx})))
                               {} @tp/processor-registry*)]
     (assoc base-ctx :processors processors))))

(defn- stop-ctx [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (rmp/l1-clear!)
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [s (:event-store ctx)] (es/stop s))
  (when-let [d (::cache-dir ctx)]
    (let [f (java.io.File. d)] (when (.exists f) (doseq [c (.listFiles f)] (.delete c)) (.delete f))))
  (when-let [f (::db-file ctx)]
    (doseq [s ["" "-wal" "-shm"]]
      (let [file (java.io.File. (str f s))] (when (.exists file) (.delete file))))))

;; --- model-spec ANALYSIS (schema/format-agnostic — reads whatever was authored) ---

(defn- summarize-model-spec
  "Pull the entity-types (type + keying-fields + grain) an authored model-spec carries,
   plus whether it looks OBSERVATION-shaped (multi-key entity carrying numeric attrs /
   edges to existing entities). Purely descriptive — names no column."
  [model-spec]
  (let [ets (:entity-types model-spec)
        ets (if (sequential? ets) ets [])]
    {:entity-type-count (count ets)
     :entity-types (mapv (fn [e]
                           {:type (:type e)
                            :uri-keying-fields (:uri-keying-fields e)
                            :grain-strategy (:grain-strategy e)
                            :n-keys (count (or (:uri-keying-fields e) []))})
                         ets)
     :edges (mapv (fn [e] [(:source-type e) (:predicate e) (:target-type e)]) (:edges model-spec))}))

(defn one-run!
  "ONE bounded run: by default ipeds THEN pseo THEN onet, caps 2/2, in-memory.
   `:srcs` overrides the source list (e.g. [ipeds pseo] for a fast extra pseo data
   point, or [onet] to confirm the single-subject FLAT arm). Captures each source's
   authored model-spec + the graph-context it saw + the per-kind draft counts."
  [{:keys [model srcs] :or {model default-model}}]
  (register-openrouter! model)
  (let [ctx (make-ctx)
        oid (random-uuid)
        ;; ipeds first (defines program/institution), THEN pseo (earnings — should
        ;; attach as Observations to the now-existing program), THEN onet (flat).
        srcs (or srcs
                 [{:type :sql :path ipeds-db}
                  {:type :excel :path pseo-xlsx}
                  {:type :excel :path onet-dir}])
        captures (atom [])
        ;; wrap the REAL model-extract seam: capture the model-spec + graph-context, then
        ;; delegate to the real production fn (which threads the graph-context to the Model).
        wrapping-mx (fn [c {:keys [source graph-context] :as args}]
                      (let [mx (ce/delegate-model-extract! c args)]
                        (swap! captures conj
                               {:source-type (:type source)
                                :graph-context-seen
                                {:concept-count (:concept-count graph-context)
                                 :relationship-count (:relationship-count graph-context)
                                 :entity-types (mapv (juxt :type :count) (:entity-types graph-context))}
                                :status (:status mx)
                                :model-spec-summary (summarize-model-spec (:model-spec mx))
                                :model-spec (:model-spec mx)
                                :concept-draft-count (count (:concept-drafts mx))
                                :relationship-draft-count (count (:relationship-drafts mx))})
                        mx))]
    (try
      (println "=== GM-1 prototype — ipeds→pseo→onet, caps 2/2, in-memory ===")
      (println "ontology-id:" oid " model:" model)
      (let [result (ce/run-central-evolver!
                    ctx {:ontology-id oid :sources srcs :goal domain-goal :model model
                         :judge-fn real-llm-judge :resilient? true
                         :budget {:max-iterations 4 :total-budget-ms 400000 :max-retries 2}
                         :evolver-config {:max-iterations 1}
                         :max-containers 2 :max-windows 2
                         :model-extract-fn wrapping-mx})
            by-type (into {} (map (juxt :source-type identity) @captures))
            concepts (rm/get-concepts ctx {:ontology-id oid})
            by-scheme (frequencies (map (comp gcs/uri-scheme :uri) concepts))
            earnings-bearing (filter (fn [c] (some (fn [[k _]] (re-find #"(?i)earn|wage" (name k)))
                                                   (:attributes c))) concepts)]
        {:status (:status result)
         :ipeds (get by-type :sql)
         :pseo (get by-type :excel)  ; NOTE: both pseo + onet are :excel — split below
         :captures @captures
         :final-concepts-by-scheme by-scheme
         :final-earnings-bearing (count earnings-bearing)})
      (finally (stop-ctx ctx)))))

(defn print-run! [r]
  (println "\n================ GM-1 PROTOTYPE RUN ================")
  (println "central-evolver status:" (:status r))
  (println "\n--- per-source captures (order = processing order) ---")
  (doseq [c (:captures r)]
    (println "\n### source-type:" (:source-type c) " mx-status:" (:status c))
    (println "  graph-context SEEN:" (pr-str (:graph-context-seen c)))
    (println "  concept-drafts:" (:concept-draft-count c) " relationship-drafts:" (:relationship-draft-count c))
    (println "  model-spec entity-types:")
    (pp/pprint (:model-spec-summary c)))
  (println "\n--- final graph concepts-by-scheme ---")
  (pp/pprint (:final-concepts-by-scheme r))
  (println "final earnings/wage-bearing concepts:" (:final-earnings-bearing r)))

(def results-edn "/tmp/gm1-prototype-results.edn")

(defn- persist!
  "Write the accumulated run summaries to a DURABLE EDN file AND flush stdout. `.halt`
   (below) bypasses stdout buffer flushing + shutdown hooks, so the durable evidence
   MUST be a file written incrementally — not buffered stdout that halt discards
   (the root cause of the first prototype run losing all its output)."
  [summaries]
  (spit results-edn (pr-str summaries))
  (.flush System/out)
  (.flush *out*))

(defn- run-summary [i r]
  ;; pseo is the FIRST :excel in processing order (ipeds→pseo→onet); onet the second.
  (let [excel-caps (filter #(= :excel (:source-type %)) (:captures r))
        pseo-cap (first excel-caps)
        onet-cap (second excel-caps)
        ipeds-cap (first (filter #(= :sql (:source-type %)) (:captures r)))]
    {:run (inc i) :status (:status r)
     :final-earnings-bearing (:final-earnings-bearing r)
     :final-concepts-by-scheme (:final-concepts-by-scheme r)
     :ipeds {:entity-types (mapv :type (get-in ipeds-cap [:model-spec-summary :entity-types]))
             :drafts (:concept-draft-count ipeds-cap)}
     :pseo {:graph-context-seen (:graph-context-seen pseo-cap)
            :entity-types (get-in pseo-cap [:model-spec-summary :entity-types])
            :edges (get-in pseo-cap [:model-spec-summary :edges])
            :drafts (:concept-draft-count pseo-cap)
            :rel-drafts (:relationship-draft-count pseo-cap)}
     :onet {:graph-context-seen (:graph-context-seen onet-cap)
            :entity-types (get-in onet-cap [:model-spec-summary :entity-types])
            :drafts (:concept-draft-count onet-cap)}}))

(def fast-results-edn "/tmp/gm1-prototype-fast-results.edn")

(defn -fast
  "FOCUSED confirmation: 2× [ipeds→pseo] (extra pseo data points, no onet-timeout tax)
   + 1× [onet-only] (confirms the single-subject FLAT arm — no reified Observation, no
   explosion). Durable EDN + flush before halt (the .halt-loses-stdout fix)."
  [& _]
  (let [acc (atom [])
        persist! (fn [] (spit fast-results-edn (pr-str @acc)) (.flush System/out) (.flush *out*))
        fut (future
              (try
                (doseq [i (range 2)]
                  (println "\n\n#### FAST pseo-point RUN" (inc i) "([ipeds pseo]) ####")
                  (let [r (one-run! {:srcs [{:type :sql :path ipeds-db}
                                            {:type :excel :path pseo-xlsx}]})]
                    (print-run! r)
                    (swap! acc conj (assoc (run-summary (+ 2 i) r) :config :ipeds-pseo))
                    (persist!)))
                (println "\n\n#### FAST onet-only RUN (flat-arm confirmation) ####")
                (let [r (one-run! {:srcs [{:type :excel :path onet-dir}]})]
                  (print-run! r)
                  ;; onet is the only source → captured as the first :excel.
                  (let [oc (first (filter #(= :excel (:source-type %)) (:captures r)))]
                    (swap! acc conj {:config :onet-only :status (:status r)
                                     :final-concepts-by-scheme (:final-concepts-by-scheme r)
                                     :final-earnings-bearing (:final-earnings-bearing r)
                                     :onet-entity-types (get-in oc [:model-spec-summary :entity-types])
                                     :onet-edges (get-in oc [:model-spec-summary :edges])
                                     :onet-drafts (:concept-draft-count oc)}))
                  (persist!))
                :done
                (catch Throwable t (println "FAST FAILED:" (.getMessage t)) (.printStackTrace t) :error)))
        result (deref fut 2400000 :timeout)]
    (println "\nGM-1 FAST result:" result "  (durable EDN:" fast-results-edn ")")
    (persist!)
    (shutdown-agents)
    (.halt (Runtime/getRuntime) (if (= :done result) 0 1))))

(defn -main [& _]
  (let [n 3
        summaries (atom [])
        fut (future
              (try
                (doseq [i (range n)]
                  (println "\n\n########## RUN" (inc i) "of" n "##########")
                  (let [r (try (one-run! {})
                               (catch Throwable t
                                 (println "RUN" (inc i) "FAILED:" (.getMessage t))
                                 {:status :run-error :error (.getMessage t) :captures []}))]
                    (print-run! r)
                    ;; persist AFTER EACH RUN so a later crash/halt can't erase earlier evidence.
                    (swap! summaries conj (run-summary i r))
                    (persist! @summaries)))
                (println "\n\n================ ACROSS-RUN SUMMARY ================")
                (doseq [s @summaries]
                  (println (format "RUN %d: status=%s | pseo entity-types=%s drafts=%s | onet entity-types=%s drafts=%s | earnings-bearing=%s"
                                   (:run s) (:status s)
                                   (pr-str (map :type (get-in s [:pseo :entity-types])))
                                   (get-in s [:pseo :drafts])
                                   (pr-str (map :type (get-in s [:onet :entity-types])))
                                   (get-in s [:onet :drafts])
                                   (:final-earnings-bearing s))))
                :done
                (catch Throwable t (println "PROTOTYPE FAILED:" (.getMessage t))
                       (.printStackTrace t) :error)))
        result (deref fut 2700000 :timeout)]  ; 45-min ceiling for 3 runs
    (println "\nGM-1 prototype result:" result "  (durable EDN:" results-edn ")")
    (persist! @summaries)
    (shutdown-agents)
    (.halt (Runtime/getRuntime) (if (= :done result) 0 1))))
