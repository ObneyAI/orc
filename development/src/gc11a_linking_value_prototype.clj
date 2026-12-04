(ns gc11a-linking-value-prototype
  "GC-11a PROTOTYPE — does the Extract AUTHOR reliably carry the discovered
   LINKING-KEY VALUE into every draft's :attributes when the linking key is NOT
   the entity's own keying field?

   The decisive smoke: feed the Extract AUTHOR a real model-spec whose entity is
   keyed by SOC_Code but whose :linking-keys carries CIP_Code (a DIFFERENT column).
   Today GC-1's prompt only mandates carrying KEYING-FIELD + measure values; a
   linking key that is not the keying field is NOT carried. We judge whether the
   PROMPT change (instruct the AUTHOR to carry the model-spec's :linking-keys
   column VALUES into :attributes) reliably lands the linking VALUE — across
   repeated runs — before the full TDD build. If unreliable, the deterministic
   carry is the finding.

   Real Grain, real OpenRouter gemini-3-flash-preview, real source CSV. Bounded
   (future + deref + System/exit)."
  (:require [ai.obney.orc.orc-service.core.dsl :as dsl]
            [ai.obney.orc.orc-service.core.runtime :as runtime]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.orc.orc-service.core.todo-processors]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.discovery-tree :as dt]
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

;; A model-spec where the LINKING key (CIP_Code) is NOT the entity's keying field
;; (SOC_Code). This reproduces the IPEDS gap shape: the linking value is absent
;; unless the AUTHOR is told to carry it.
(def model-spec-linking-not-keying
  {:entity-types
   [{:type "Occupation"
     :uri-keying-fields ["SOC_Code"]
     :grain-strategy :canonical-row-filter}]
   :scope-filter nil
   :edges []
   :embed-fields ["SOC_Title"]
   ;; GC-11a — CIP_Code is the cross-source linking key; it is NOT a keying field.
   :linking-keys ["CIP_Code"]})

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
        dir (str "/tmp/gc11a-proto-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB
                         {:storage-dir dir :db-name "gc11a-proto"
                          :map-size (* 1024 1024 1024)}))
        base-ctx {:event-store store
                  :cache cache
                  :tenant-id (random-uuid)
                  :provider :openrouter
                  :dscloj-provider :openrouter
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  :event-pubsub ps
                  ::cache-dir dir}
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

(defn run-extract-once!
  "Register + run the Extract sheet STANDALONE on the CSV + the linking-not-keying
   model-spec (low caps), read drafts back off the tick blackboard. Returns the
   authored transform-source + a sample of drafts + whether the linking VALUE
   (CIP_Code) landed in :attributes."
  [ctx {:keys [model]}]
  (let [model (or model default-model)
        sub-id (extract/register-extract-subbehavior! ctx {:model model})
        tick-id (random-uuid)
        result (runtime/execute ctx sub-id
                                {"model-spec" model-spec-linking-not-keying
                                 "source" csv-source
                                 "max-containers" 2
                                 "max-windows" 2}
                                :timeout-ms 240000
                                :tick-id tick-id)
        _ (Thread/sleep 300)
        bb (rm/get-tick-blackboard ctx tick-id)
        concept-drafts (vec (get-in bb [:concept-drafts :value]))
        sample (vec (take 6 concept-drafts))
        ;; does the draft's :attributes carry CIP_Code (the linking key, NOT keyed)?
        norm (fn [k] (-> (if (keyword? k) (name k) (str k))
                          str/lower-case (str/replace #"[^a-z0-9]" "")))
        carries-link? (fn [d]
                        (some (fn [[k v]]
                                (and (= "cipcode" (norm k)) (some? v) (seq (str v))))
                              (:attributes d)))
        with-link (filter carries-link? concept-drafts)]
    {:status (:status result)
     :concept-count (count concept-drafts)
     :drafts-with-linking-value (count with-link)
     :sample-attributes (mapv :attributes sample)
     :sample-drafts sample}))

(defn run-trials!
  "Run the AUTHOR carry N times to judge RELIABILITY (Discipline 1 — not 'flaky')."
  [{:keys [model trials] :or {model default-model trials 1}}]
  (let [ctx (make-ctx)]
    (try
      (register-openrouter! model)
      (println "=== GC-11a PROTOTYPE — AUTHOR linking-value carry reliability ===")
      (println "model:" model "trials:" trials)
      (println "model-spec keyed by SOC_Code; linking key CIP_Code (NOT keyed)")
      (let [runs (mapv (fn [i]
                         (println "\n--- trial" (inc i) "---")
                         (let [r (run-extract-once! ctx {:model model})]
                           (println "  status:" (:status r)
                                    "concepts:" (:concept-count r)
                                    "carry linking value:" (:drafts-with-linking-value r))
                           r))
                       (range trials))]
        {:model model :runs runs})
      (finally (stop-ctx ctx)))))

(defn print-summary! [r]
  (println "\n================ GC-11a PROTOTYPE SUMMARY ================")
  (doseq [[i run] (map-indexed vector (:runs r))]
    (println "\nTRIAL" (inc i) "— status:" (:status run)
             "concepts:" (:concept-count run)
             "drafts carrying CIP_Code (linking key):" (:drafts-with-linking-value run))
    (println "  sample :attributes:")
    (doseq [a (take 3 (:sample-attributes run))]
      (println "   " (pr-str a))))
  (let [reliable? (every? #(and (pos? (:concept-count %))
                                (= (:concept-count %) (:drafts-with-linking-value %)))
                          (:runs r))]
    (println "\nRELIABLE (every draft carries the linking value, every trial)?:" reliable?)))

(defn -main [& _]
  (let [fut (future
              (try
                (let [r (run-trials! {})]
                  (print-summary! r)
                  :done)
                (catch Throwable t
                  (println "GC-11a prototype FAILED:" (.getMessage t))
                  (.printStackTrace t)
                  :error)))
        result (deref fut 460000 :timeout)]
    (println "\nGC-11a prototype result:" result)
    (shutdown-agents)
    (System/exit (if (= :done result) 0 1))))
