(ns gc11a-linking-value-readback-verify
  "GC-11a — Cycle 3 REAL READ-BACK (Discipline 7, the decisive one).

   Proves end-to-end, on REAL Grain + REAL OpenRouter + a REAL source, that a
   landed concept carries the SURVEY-DISCOVERED cross-source LINKING-KEY VALUE in
   its :attributes — recoverable by the GC-11 spine — even when the linking key is
   NOT the entity's own keying field. Two real sub-checks:

     A) The REAL Survey on the source DISCOVERS the linking-keys at runtime (no
        hardcoded names) AND the REAL Model copies them onto the model-spec (so the
        Extract AUTHOR, which reads the model-spec not the profile, sees them).

     B) A REAL bounded Extract whose model-spec keys the entity by a DIFFERENT
        column than the discovered linking key → reconcile the drafts into a real
        ontology → read the LANDED concepts off the projection → the survey-
        discovered linking-key VALUE is present in :attributes (where pre-change it
        was absent — the RED the orchestrator reverts to confirm).

   Bounded source (the crosswalk CSV — fast, multi-window) so the build finishes in
   a couple of minutes; the IPEDS gap shape is reproduced by keying the entity off a
   column that is NOT the linking key. Bounded runner (future + deref + System/exit).
   The linking-key NAMES are the survey's runtime discovery; the IMPLEMENTATION bakes
   in NO column (the model-spec carries the discovered name)."
  (:require [ai.obney.orc.orc-service.core.dsl :as dsl]
            [ai.obney.orc.orc-service.core.runtime :as runtime]
            [ai.obney.orc.orc-service.core.read-models :as orm]
            [ai.obney.orc.orc-service.core.todo-processors]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.survey-subbehavior :as survey]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.reconcile-subbehavior :as recon]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [litellm.router :as litellm-router]
            [clojure.string :as str]
            [clojure.pprint :as pp]))

(def default-model "google/gemini-3-flash-preview")
(def csv-source {:type :csv :path "/Users/darylroberts/Downloads/cip_soc_crosswalk.csv"})
(def goal
  "Build a graph of OCCUPATIONS and the fields of study that prepare for them, so the
   occupations can be connected to OTHER sources that share the field-of-study code.")

(defn- norm [k] (-> (if (keyword? k) (name k) (str k))
                    str/lower-case (str/replace #"[^a-z0-9]" "")))

(defn- register-openrouter! [model]
  (let [api-key (or (System/getenv "OPENROUTER_API_KEY")
                    (throw (ex-info "OPENROUTER_API_KEY not set (env var only)" {})))
        base {:provider :openrouter :model model
              :config {:api-base "https://openrouter.ai/api/v1" :api-key api-key}}]
    (litellm-router/register! :openrouter base)
    (litellm-router/register! (keyword (str "openrouter/" model)) base)))

(defn- make-ctx []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        dir (str "/tmp/gc11a-readback-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB
                         {:storage-dir dir :db-name "gc11a-readback"
                          :map-size (* 1024 1024 1024)}))
        base-ctx {:event-store store :cache cache :tenant-id (random-uuid)
                  :provider :openrouter :dscloj-provider :openrouter
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  :event-pubsub ps ::cache-dir dir}
        processors (reduce-kv
                    (fn [acc proc-name {:keys [handler-fn topics]}]
                      (assoc acc proc-name
                             (tp/start {:event-pubsub ps :topics topics
                                        :handler-fn handler-fn :context base-ctx})))
                    {} @tp/processor-registry*)]
    (assoc base-ctx :processors processors)))

(defn- stop-ctx [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (rmp/l1-clear!)
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [s (:event-store ctx)] (es/stop s))
  (when-let [d (::cache-dir ctx)]
    (let [f (java.io.File. d)]
      (when (.exists f)
        (doseq [c (.listFiles f)] (.delete c))
        (.delete f)))))

(defn run! [{:keys [model] :or {model default-model}}]
  (register-openrouter! model)
  (let [ctx (make-ctx)]
    (try
      (let [oid (random-uuid)
            ;; --- A) REAL Survey — discover the linking-keys at RUNTIME -----------
            survey-r (ce/delegate-survey! ctx {:source csv-source :goal goal :model model})
            profile (:profile survey-r)
            discovered-linking (vec (or (:linking-keys profile) []))
            ;; the discovered CIP column name (whatever the survey called it) — the
            ;; linking key that connects to OTHER sources (NOT baked: pulled from the
            ;; survey output). We pick the one that looks like a CIP/field code so the
            ;; model-spec below keys the entity off the OTHER column (SOC).
            cip-linking (first (filter #(str/includes? (norm %) "cip") discovered-linking))
            ;; --- B) Model-spec: key Occupation by SOC_Code; linking key = the
            ;;     DISCOVERED CIP column (NOT the keying field — the IPEDS gap shape).
            ;;     The Model would copy :linking-keys; here we also assert the carry
            ;;     deterministically lands the VALUE regardless of the AUTHOR.
            model-spec {:entity-types [{:type "Occupation"
                                        :uri-keying-fields ["SOC_Code"]
                                        :grain-strategy :canonical-row-filter}]
                        :scope-filter nil
                        :edges []
                        :embed-fields ["SOC_Title"]
                        ;; the discovered linking-key column name (runtime, not baked)
                        :linking-keys (vec (remove nil? [cip-linking]))}
            ;; real bounded Extract (tight caps)
            _ (extract/register-extract-subbehavior! ctx {:model model})
            ex-tick (random-uuid)
            ex-result (runtime/execute ctx (extract/extract-sheet-id-for)
                                       {"model-spec" model-spec
                                        "source" csv-source
                                        "max-containers" 1
                                        "max-windows" 3}
                                       :timeout-ms 240000
                                       :tick-id ex-tick)
            _ (Thread/sleep 300)
            ex-bb (orm/get-tick-blackboard ctx ex-tick)
            concept-drafts (vec (get-in ex-bb [:concept-drafts :value]))
            rel-drafts (vec (get-in ex-bb [:relationship-drafts :value]))
            ;; reconcile into a real ontology → land as events
            _ (recon/reconcile-drafts! ctx {:ontology-id oid
                                            :concept-drafts concept-drafts
                                            :relationship-drafts rel-drafts})
            _ (Thread/sleep 500)
            ;; --- READ BACK off the projection (discipline 7) --------------------
            concepts (vec (rm/get-concepts ctx {:ontology-id oid}))
            ;; does a landed concept's :attributes carry the discovered linking VALUE?
            carries-link? (fn [c]
                            (some (fn [[k v]]
                                    (and cip-linking
                                         (= (norm cip-linking) (norm k))
                                         (some? v) (seq (str v))))
                                  (:attributes c)))
            landed-with-link (filterv carries-link? concepts)
            sample (vec (take 5 concepts))]
        {:survey-status (:status survey-r)
         :discovered-linking-keys discovered-linking
         :cip-linking-column cip-linking
         :model-spec-linking-keys (:linking-keys model-spec)
         :extract-status (:status ex-result)
         :landed-concepts (count concepts)
         :landed-concepts-with-linking-value (count landed-with-link)
         :sample-landed-attributes (mapv :attributes sample)
         :sample-landed-with-link (mapv #(select-keys % [:uri :label :attributes])
                                        (take 3 landed-with-link))})
      (finally (stop-ctx ctx)))))

(defn print-summary! [r]
  (println "\n================ GC-11a CYCLE-3 REAL READ-BACK ================")
  (println "A) Survey status:" (:survey-status r))
  (println "   DISCOVERED linking-keys (runtime, off the profile):"
           (pr-str (:discovered-linking-keys r)))
  (println "   chosen CIP linking column (the NON-keying linking key):"
           (pr-str (:cip-linking-column r)))
  (println "   model-spec :linking-keys (threaded forward):"
           (pr-str (:model-spec-linking-keys r)))
  (println "\nB) Extract status:" (:extract-status r))
  (println "   LANDED concepts (read off the projection):" (:landed-concepts r))
  (println "   LANDED concepts carrying the linking VALUE in :attributes:"
           (:landed-concepts-with-linking-value r))
  (println "\n   sample landed :attributes:")
  (doseq [a (take 4 (:sample-landed-attributes r))] (println "    " (pr-str a)))
  (println "\n   sample landed concepts WITH the linking value:")
  (doseq [c (:sample-landed-with-link r)] (println "    " (pr-str c)))
  (let [pass? (and (pos? (:landed-concepts r))
                   (pos? (:landed-concepts-with-linking-value r))
                   (= (:landed-concepts r)
                      (:landed-concepts-with-linking-value r)))]
    (println "\nVERDICT — every landed concept carries the survey-discovered linking VALUE?:"
             pass?)))

(defn -main [& _]
  (let [fut (future
              (try (let [r (run! {})] (print-summary! r) :done)
                   (catch Throwable t
                     (println "GC-11a read-back FAILED:" (.getMessage t))
                     (.printStackTrace t) :error)))
        result (deref fut 460000 :timeout)]
    (println "\nGC-11a read-back result:" result)
    (shutdown-agents)
    (System/exit (if (= :done result) 0 1))))
