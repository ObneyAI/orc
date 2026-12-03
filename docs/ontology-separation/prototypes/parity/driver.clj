;; Parity driver: the same scenario, run on main (record or replay) and on the
;; separation branch (replay). It writes what the run did to PARITY_OUT:
;;   observations.edn  per-step events, final learned state, replay report
;; Run from a worktree root:
;;   PARITY_HOME=<this dir> PARITY_MODE=record|replay PARITY_RECORDING=<file> PARITY_OUT=<dir> \
;;   PARITY_SCENARIO=<file> clojure -M:dev:test <this dir>/driver.clj
(require '[dev]
         '[ai.obney.orc.orc-service.interface :as orc]
         '[ai.obney.orc.ontology.interface :as ont]
         '[ai.obney.grain.event-store-v3.interface :as es]
         '[litellm.router :as router]
         '[clojure.java.io :as io]
         '[clojure.edn :as edn]
         '[clojure.string :as str]
         '[clojure.walk :as walk])

(def home (System/getenv "PARITY_HOME"))
(load-file (str home "/replay.clj"))
(require '[parity.replay :as replay])

(def mode (keyword (System/getenv "PARITY_MODE")))
(def out-dir (doto (io/file (System/getenv "PARITY_OUT")) (.mkdirs)))
(def recording (io/file (System/getenv "PARITY_RECORDING")))
(def scenario (edn/read-string (slurp (System/getenv "PARITY_SCENARIO"))))
(def branch? (some? (resolve 'ai.obney.orc.orc-service.interface/name-types)))
(def side (if branch? :branch :main))
(println "PARITY side" side "mode" mode)

(defn log [& xs] (apply println "PARITY" xs) (flush))

;; --- providers: registered identically in both modes, because ORC reads a
;; provider's configuration before it calls the model.
(def models ["google/gemini-3-flash-preview" "google/gemini-2.5-flash"])
(defn provider-config [model]
  {:provider :openrouter :model model
   :config {:api-base "https://openrouter.ai/api/v1" :api-key (or (System/getenv "OPENROUTER_API_KEY") "replay")}})
(router/register! :openrouter (provider-config (first models)))
(doseq [m models] (router/register! (keyword "openrouter" m) (provider-config m)))

;; --- diagnostics: every refused append, with the ORC frames that made it
(def current-step (atom :setup))
(def append-times (atom []))
(def trace-desc? (= "1" (System/getenv "PARITY_TRACE_DESC")))
;; Synchronization S1 (PARITY_SYNC_ENRICHMENT=1), identical on both sides: a tree-class
;; description read waits (at most 3 s) until enrichment has handled every emitted tree completed
;; so far, so a tree's enrichment precedes the researcher's next prompt. This removes the
;; within-run enrichment race, which is measured separately.
(def sync-enrichment? (= "1" (System/getenv "PARITY_SYNC_ENRICHMENT")))
(def tree-completions (atom 0))
(def enrichments-handled (atom 0))
(def sync-waits (atom 0))
(def sync-timeouts (atom 0))
;; Synchronization S2 (same switch), identical on both sides: a harvest decision waits (at most
;; 3 s) until campaign corroboration has handled every occurrence recorded so far. Harvest copies
;; the class description, and corroboration reinforces a strength in it; both react to the same
;; occurrence event and nothing orders them (measured separately).
(def occurrences-seen (atom 0))
(def corroborations-handled (atom 0))
(def sync2-waits (atom 0))
(def sync2-timeouts (atom 0))
(defn wait-until! [pred waits timeouts]
  (when-not (pred)
    (swap! waits inc)
    (let [deadline (+ (System/currentTimeMillis) 3000)]
      (loop []
        (cond (pred) nil
              (> (System/currentTimeMillis) deadline) (swap! timeouts inc)
              :else (do (Thread/sleep 5) (recur)))))))
(def refusals (atom []))
(alter-var-root #'es/append
  (fn [append]
    (fn [store args]
      (let [result (append store args)]
        (when (and sync-enrichment? (not (:cognitect.anomalies/category result)))
          (try (swap! tree-completions + (count (filter #(re-find #"rlm-tree-execution-completed" (str (:event/type %))) (:events args))))
               (swap! occurrences-seen + (count (filter #(re-find #"tree-class-occurrence-recorded" (str (:event/type %))) (:events args))))
               (catch Throwable _ nil)))
        ;; instrumentation never changes what is under test: any fault here is swallowed
        (when (and trace-desc? (not (:cognitect.anomalies/category result)))
          (try
            (doseq [e (:events args)
                    :when (re-find #"claim-deltas-recorded|rlm-tree-execution-completed" (str (:event/type e)))]
              (swap! append-times conj {:step @current-step :nanos (System/nanoTime) :type (:event/type e)
                                        :target (:target-id e)}))
            (catch Throwable _ nil)))
        (when (:cognitect.anomalies/category result)
          (swap! refusals conj {:step @current-step
                                :types (mapv :event/type (:events args))
                                :tags (mapv :event/tags (:events args))
                                :cas (some-> (:cas args) (select-keys [:types :tags :after]))
                                :message (:cognitect.anomalies/message result)
                                :explain (when-let [x (:error/explain result)]
                                           (try (pr-str (vec (for [ex x, e (:errors ex)]
                                                               {:in (:in e) :path (:path e) :type (:type e)
                                                                :value (let [v (pr-str (:value e))] (subs v 0 (min 300 (count v))))
                                                                :value-class (str (class (:value e)))})))
                                                (catch Throwable e (str "unprintable: " (.getMessage e)))))
                                :thread (.getName (Thread/currentThread))
                                :stack (->> (.getStackTrace (Thread/currentThread))
                                            (map str)
                                            (filter #(re-find #"ai\.obney\.orc" %))
                                            (take 30) vec)}))
        result))))

;; diagnostics: every provider-call reservation decision that is not :admit
(def reservation-refusals (atom []))
(when-let [v (resolve 'ai.obney.orc.orc-service.core.logic/reservation-decision)]
  (alter-var-root v
    (fn [decide]
      (fn [reservation events]
        (let [events (into [] events)
              d (decide reservation events)]
          (when-not (= :admit (:decision d))
            (swap! reservation-refusals conj
                   {:step @current-step
                    :decision (:decision d) :current (:current d) :budget (:budget d)
                    :reservation (select-keys reservation [:admission-kind :tick-id :node-id :node-start-id :budget-tick-id
                                                           :campaign-tick-id :campaign-node-id :iteration-index :ownership-epoch])
                    :events (mapv (fn [e] (cond-> [(:event/type e) (:tick-id e) (:node-id e)]
                                            (:ownership-epoch e) (conj [:epoch (:ownership-epoch e)])
                                            (:iteration-index e) (conj [:iteration (:iteration-index e)])
                                            (:root-status e) (conj [:root-status (:root-status e)])
                                            (:completion-kind e) (conj [:completion-kind (:completion-kind e)])
                                            (= :sheet/node-execution-started (:event/type e)) (conj [:start-id (:event/id e)])))
                                  events)}))
          d)))))

;; diagnostics (PARITY_TRACE_DESC=1): every tree-class description read, with what the
;; store holds at that moment, to tell a stale read from a late write.
(def desc-reads (atom []))
(when (= "1" (System/getenv "PARITY_TRACE_DESC"))
  (alter-var-root #'ont/get-description
    (fn [get-desc]
      (fn [c g t & more]
        (let [start (System/nanoTime)
              result (apply get-desc c g t more)]
          (try
            (when (= g :tree-class)
              (swap! desc-reads conj {:step @current-step :nanos start :target t
                                      :read-strengths (count (:strengths result))}))
            (catch Throwable _ nil))
          result)))))

;; diagnostics: every rejected command, with its anomaly data
(def rejected-commands (atom []))
(require '[ai.obney.grain.command-processor-v2.interface :as cp])
(alter-var-root #'cp/process-command
  (fn [process]
    (fn [c]
      (let [result (process c)]
        (try
          (when-let [category (:cognitect.anomalies/category result)]
            (swap! rejected-commands conj {:step @current-step :command (get-in c [:command :command/name]) :category category
                                           :anomaly (subs (pr-str (dissoc result :command)) 0 (min 6000 (count (pr-str result))))}))
          (catch Throwable _ nil))
        result))))

(when sync-enrichment?
  (alter-var-root (requiring-resolve 'ai.obney.orc.ontology.core.todo-processors/enrich-tree-class-with-emitted-dsl!)
    (fn [enrich]
      (fn [& args]
        (try (apply enrich args)
             (finally (swap! enrichments-handled inc))))))
  (alter-var-root (requiring-resolve 'ai.obney.orc.ontology.core.todo-processors/corroborate-worked-patterns-from-occurrence!)
    (fn [corroborate]
      (fn [& args]
        (try (apply corroborate args)
             (finally (swap! corroborations-handled inc))))))
  (alter-var-root (requiring-resolve 'ai.obney.orc.ontology.core.todo-processors/maybe-harvest!)
    (fn [harvest]
      (fn [& args]
        (wait-until! #(>= @corroborations-handled @occurrences-seen) sync2-waits sync2-timeouts)
        (apply harvest args))))
  (alter-var-root #'ont/get-description
    (fn [get-desc]
      (fn [c g t & more]
        (when (and (= g :tree-class) (< @enrichments-handled @tree-completions))
          (swap! sync-waits inc)
          (let [deadline (+ (System/currentTimeMillis) 3000)]
            (loop []
              (cond (>= @enrichments-handled @tree-completions) nil
                    (> (System/currentTimeMillis) deadline) (swap! sync-timeouts inc)
                    :else (do (Thread/sleep 5) (recur))))))
        (apply get-desc c g t more)))))

;; --- the store
(defn ctx [] (dev/ctx))
(defn all-events []
  (let [c (ctx)] (into [] (es/read (:event-store c) {:tenant-id (:tenant-id c)}))))
(defn event-count []
  (let [c (ctx)] (transduce (map (constantly 1)) + 0 (es/read (:event-store c) {:tenant-id (:tenant-id c)}))))

(defn settle!
  "Wait until no model call is in flight and the event count has not changed
   for `quiet-ms`, so a step's background learning work finishes before the
   next step starts."
  [quiet-ms max-ms]
  (let [start (System/currentTimeMillis)]
    (loop [last-count -1 since (System/currentTimeMillis)]
      (Thread/sleep 500)
      (let [n (event-count) now (System/currentTimeMillis)]
        (cond
          (> (- now start) max-ms) (do (log "settle timed out after" max-ms "ms; in-flight" @replay/in-flight) false)
          (or (not= n last-count) (pos? @replay/in-flight)) (recur n now)
          (>= (- now since) quiet-ms) true
          :else (recur n since))))))

(defn command! [k payload]
  (let [k (if branch? ((resolve 'ai.obney.orc.orc-service.interface/canonical-name) k) k)
        result (dev/cmd! (assoc payload :command/name k))]
    (when (:cognitect.anomalies/category result)
      (throw (ex-info (str "command refused: " k) {:result result})))
    result))

;; --- ids: driver-chosen ids are the same on both sides
(defn step-uuid [label] (java.util.UUID/nameUUIDFromBytes (.getBytes (str "parity-tick:" label) "UTF-8")))

(defn researcher [label {:keys [instruction max-iterations judges]}]
  (apply orc/workflow (str "parity-" label)
    (concat
      [(orc/blackboard {:task [:string {:description "The task, with every detail the answer needs."}]
                        :answer [:string {:description "The complete answer to the task."}]})]
      (when (seq judges) [(orc/judges judges)])
      [(apply orc/repl-researcher "researcher"
         (concat
           [:model (first models) :reads [:task] :writes [:answer]
            :instruction instruction
            :max-iterations (or max-iterations 6)
            :options {:max-tokens 8000 :max-retries 1}
            :rlm {:recursive? true :checkpointed? true :auto-classify? true
                  :timeouts {:provider-ms 90000 :iteration-ms 120000 :phase2-ms 180000 :campaign-ms 300000}}]
           (when (seq judges) [:judges (mapv name (keys judges))])))])))

(defn llm-workflow [sheet-key {:keys [instruction]}]
  (orc/workflow (str "parity-" sheet-key)
    (orc/blackboard {:text [:string {:description "The text to work on."}]
                     :result [:string {:description "The result the instruction asks for."}]})
    (orc/llm "worker" :model (first models) :reads [:text] :writes [:result] :instruction instruction)))

(def sheets (atom {}))
(def sheet-by-key (atom {}))

(defn run-step! [{:keys [label kind task sheet-key command payload text] :as step}]
  (reset! current-step label)
  (let [before (event-count)
        started (System/currentTimeMillis)]
    (if (= kind :command)
      (let [result (command! command payload)
            settled? (settle! 3000 300000)
            events (subvec (all-events) before)]
        (log "step" label :command command (count events) "events")
        {:label label :status :command :settled? settled? :events events})
      (let [sheet-id (or (get @sheet-by-key sheet-key)
                         (let [id (orc/build-workflow! (ctx) (case kind
                                                               :researcher (researcher label step)
                                                               :llm-workflow (llm-workflow sheet-key step)))]
                           (when sheet-key (swap! sheet-by-key assoc sheet-key id))
                           (swap! sheets assoc id (or sheet-key label))
                           id))
            tick-id (step-uuid label)
            inputs (case kind :researcher {:task task} :llm-workflow {:text text})
            result (orc/execute (ctx) sheet-id inputs :tick-id tick-id :timeout-ms 600000 :llm-call-budget 40)
            settled? (settle! 5000 900000)
            events (subvec (all-events) before)]
        (log "step" label (:status result) (quot (- (System/currentTimeMillis) started) 1000) "s," (count events) "events, settled" settled?)
        {:label label :tick-id tick-id :sheet-id sheet-id :status (:status result) :error (:error result)
         :outputs (:outputs result) :settled? settled? :events events}))))

;; --- the learned state, read through ORC's ontology interface (same names on both sides)
(defn granularity-target-pairs [events]
  (let [pairs (atom #{})]
    (doseq [e events]
      (walk/postwalk (fn [v]
                       ;; a sorted map with non-keyword keys throws on a keyword lookup
                       (when (and (map? v) (not (sorted? v)))
                         (let [g (or (:granularity v) (:target-type v) (:scope v))
                               t (or (:target-id v) (:target-identifier v))]
                           (when (and (keyword? g) (some? t)) (swap! pairs conj [g t])))
                         (when-let [t (:assigned-tree-id v)] (swap! pairs conj [:tree-class t])))
                       v)
                     e))
    @pairs))

(defn read-target [c [g t]]
  (let [safe (fn [f] (try (f) (catch Throwable e {:read-error (.getMessage e)})))]
    {:granularity g :target-id t
     :description (safe #(ont/get-description c g t))
     :claims (safe #(ont/get-claims c g t))
     :retired (safe #(ont/get-retired-claims c g t))
     :enforcing (safe #(ont/get-enforcing-claims c g t))
     :version (safe #(ont/get-claim-set-version c g t))
     :history (safe #(ont/get-description-history c g t))}))

(defn learned-state []
  (let [c (ctx)
        events (all-events)
        pairs (sort-by pr-str (granularity-target-pairs events))]
    {:targets (mapv #(read-target c %) pairs)
     :families (try (ont/existing-domain-families c) (catch Throwable e {:read-error (.getMessage e)}))}))

(defn printable
  "Values EDN can read back; anything else becomes a tagged string."
  [x]
  (walk/postwalk (fn [v]
                   (cond (symbol? v) (str "#sym " v)
                         ;; a keyword that does not read back (a model-made key with spaces, say)
                         (and (keyword? v) (not= v (try (edn/read-string (pr-str v)) (catch Throwable _ nil)))) (str "#kw " (pr-str (str v)))
                         (or (nil? v) (boolean? v) (number? v) (string? v) (keyword? v)
                             (uuid? v) (map? v) (coll? v) (map-entry? v)) v
                         (inst? v) (str "#time " (pr-str v))
                         :else (str "#" (.getName (class v)) " " v)))
                 x))

(defn write-edn! [file x]
  (with-open [w (io/writer file)]
    (binding [*out* w *print-length* nil *print-level* nil] (pr (printable x)))))

;; --- run
(dev/start!)
;; Branch replays only: equivalence rules for analysed, classified differences.
(when-let [f (not-empty (System/getenv "PARITY_EQUIV"))]
  (doseq [[re rep why] (edn/read-string (slurp f))]
    (swap! replay/rules conj [(re-pattern re) rep why]))
  (log "EQUIVALENCE RULES" (count (edn/read-string (slurp f)))))
(replay/install! mode recording)
(def outcome
  (try
    (when-not branch?
      ;; main's description index rebuilds on a threshold and a timer; the branch
      ;; catches up on read (D11). Threshold 1 and timer 0 make main's index current
      ;; after every change, so both sides search the same descriptions.
      (command! :ontology/set-reindex-config {:reindex-threshold-events 1 :reindex-timer-minutes 0}))
    (when (:seed? scenario)
      (ont/seed-baseline-corpus! (ctx))
      (when-not branch? ((resolve 'ai.obney.orc.ontology.interface/bootstrap-reindex!) (ctx))))
    (when-let [hc (:harvest-config scenario)]
      ;; Test setting, identical on both sides: the harvest gate's volume and windows.
      (alter-var-root (resolve 'ai.obney.orc.ontology.core.logic/default-harvest-config) merge hc)
      (log "HARVEST CONFIG" @(resolve 'ai.obney.orc.ontology.core.logic/default-harvest-config)))
    (when (:judges? scenario)
      (command! :ontology/set-living-description-enabled {:enabled? true}))
    (doseq [[target-type threshold] (:thresholds scenario)]
      (command! :ontology/set-consolidation-threshold {:target-type target-type :threshold threshold}))
    (settle! 5000 600000)
    (let [setup-events (all-events)
          steps (reduce (fn [acc step]
                          (try (conj acc (run-step! step))
                               (catch Throwable t
                                 (log "step" (:label step) "THREW" (.getMessage t))
                                 (reduced (conj acc {:label (:label step) :threw (.getMessage t)})))))
                        [] (:steps scenario))]
      {:setup-events setup-events :steps steps
       :state (try (learned-state)
                   (catch Throwable t
                     (log "STATE ERROR" (.getMessage t)) (.printStackTrace t)
                     {:state-error (.getMessage t)}))})
    (catch Throwable t
      (log "DRIVER ERROR" (.getMessage t)) (.printStackTrace t)
      {:driver-error (.getMessage t)})))

(write-edn! (io/file out-dir "observations.edn")
            (assoc outcome :side side :mode mode :sheets @sheets
                   :ticks (into {} (map (fn [s] [(step-uuid (:label s)) (:label s)]) (remove #(= :command (:kind %)) (:steps scenario))))
                   :replay (replay/report)
                   :refusals @refusals
                   :reservation-refusals @reservation-refusals
                   :desc-reads @desc-reads
                   :append-times @append-times
                   :rejected-commands @rejected-commands))
(log "RESERVATION-REFUSALS" (count @reservation-refusals) (pr-str (mapv (juxt :step :decision) @reservation-refusals)))
;; main's checkpointed-researcher race: two resume deliveries for one researcher node
;; (a refused frontier claim, iteration record or node start, or a rejected reservation)
(def race-types #{:rlm/researcher-frontier-claimed :rlm/researcher-iteration-recorded
                  :rlm/researcher-resume-state-saved :sheet/node-execution-started :sheet/provider-call-reserved})
(log "RACE" (boolean (or (seq @reservation-refusals) (some #(some race-types (:types %)) @refusals)))
     (pr-str (vec (distinct (keep #(when (some race-types (:types %)) [(:step %) (:types %)]) @refusals)))))
(log "REFUSALS" (count @refusals) (pr-str (mapv (juxt :step :types) @refusals)))
(log "SYNC-WAITS" @sync-waits "timeouts" @sync-timeouts "tree-completions" @tree-completions "enrichments-handled" @enrichments-handled)
(log "SYNC2-WAITS" @sync2-waits "timeouts" @sync2-timeouts "occurrences" @occurrences-seen "corroborations-handled" @corroborations-handled)
(log "REPORT" (replay/report))
(log "DONE")
(try (dev/stop!) (catch Throwable _))
(shutdown-agents)
(System/exit 0)
