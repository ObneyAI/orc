(ns ai.obney.orc.gepa.tree-judge-retry-test
  "Generated from specs/gepa.allium (BoundedSafeMetricRecovery,
   AttemptAccountingSurvivesRecovery): the built-in judges are retry-safe, so
   grading an example with `:judges` is attempted again when a judge fails,
   within the attempt and time limits, against the original workflow output.
   Every test drives the public optimize! with a scripted provider that
   answers the target step and each judge's grading step; a crash is a process
   that stops where a scripted hook parks it."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.core.read-models :as rm]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.gepa.tree-recovery-test :as rec]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(defn- proposal-request? [text]
  (str/includes? text "write a new instruction"))

(defn- judge-of [text]
  (cond
    (str/includes? text "Grounding measures") :grounding
    (str/includes? text "Completeness measures") :completeness
    (str/includes? text "Reasoning quality measures") :reasoning
    (str/includes? text "Instruction-following measures") :instruction-following))

(defn- judge-answer [judge band feedback]
  (merge {:reasoning (str "analysis by " (name judge)) :band band :feedback feedback}
         (case judge
           :grounding {:grounded-claims ["supported"] :ungrounded-claims []}
           :completeness {:aspects-covered ["main"] :aspects-missing []}
           :reasoning {:reasoning-strengths ["clear"] :reasoning-weaknesses []}
           :instruction-following {:requirements-met ["answered"] :requirements-missed []})))

(defn- new-world
  "`fails?` is (fn [judge nth-call]) -> true to fail that call of that judge's
   grading step; `park` is an atom of (fn [judge nth-call]) called before it."
  [fails?]
  {:fails? fails?
   :judge-calls (atom {})
   :target-calls (atom 0)
   :park (atom nil)
   :crashed (promise)
   :gate (promise)})

(defn- world-reply [{:keys [fails? judge-calls target-calls park crashed gate]}]
  (fn [request]
    (let [text (request-text request)]
      (cond
        (proposal-request? text)
        {:reasoning "Say more." :new-instruction "Answer the question. TIMES-2"}

        (judge-of text)
        (let [judge (judge-of text)
              n (get (swap! judge-calls update judge (fnil inc 0)) judge)]
          (when-let [pred @park]
            (when (and (pred judge n) (not (realized? crashed)))
              (deliver crashed [judge n])
              @gate
              (throw (ex-info "released after the crash" {}))))
          (when (fails? judge n)
            (throw (ex-info "scripted judge failure" {:judge judge})))
          (judge-answer judge (case judge :grounding 5 3)
                        (case judge :grounding "Grounding is exact." "Completeness misses the working.")))

        :else (do (swap! target-calls inc) {:answer "3"})))))

(defn- row [n]
  {"question" (str n) "answer" (str (* 3 n))})

(defn- target-workflow []
  (sheet/workflow (str "gepa-judge-retry-target-" (random-uuid))
    (sheet/blackboard {:question :string :answer :string})
    (sheet/llm "answer" :instruction "Answer the question. TIMES-1"
               :reads [:question] :writes [:answer])))

(def ^:private judges-config
  {:weights {:grounding 0.5 :completeness 0.5} :task "Answer the arithmetic question."})

(defn- optimize-options [sheet-id config]
  {:sheet-id sheet-id :trainset (mapv row [1 2]) :valset (mapv row [1 2])
   :judges judges-config
   :config (merge {:max-metric-calls 2 :parallel 1} config)
   :inherit-from-previous false})

(defn- events-of [ctx optimization-id event-type]
  (filterv #(and (= event-type (:event/type %)) (= optimization-id (:optimization-id %)))
           (h/read-all-events ctx)))

(defn- attempts-by-run-and-judge [ctx optimization-id]
  (->> (events-of ctx optimization-id :gepa/metric-attempt-started)
       (group-by (juxt :run-id :judge))
       (into {} (map (fn [[k v]] [k (sort (map :attempt v))])))))

(defn- run!*
  "Run one optimization against a scripted world; returns what it recorded."
  [fails? config]
  (let [world (new-world fails?)
        provider (keyword (str "gepa-judge-retry-" (random-uuid)))]
    (sheet/register-provider! provider {:provider :scripted :reply-fn (world-reply world)})
    (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
      (let [sheet-id (sheet/build-workflow! ctx (target-workflow))
            result (gepa/optimize! ctx (assoc (optimize-options sheet-id config)
                                              :block? true :timeout-ms 60000))
            id (:optimization-id result)]
        {:result result
         :scored (events-of ctx id :gepa/candidate-scored)
         :attempts (attempts-by-run-and-judge ctx id)
         :judge-calls @(:judge-calls world)
         :target-calls @(:target-calls world)}))))

(defn- scores-and-calls [run]
  (mapv #(select-keys % [:scope :scores :metric-calls]) (:scored run)))

(deftest a-judge-that-fails-once-is-graded-again-and-the-grade-is-unchanged
  (let [reference (run!* (fn [_ _] false) {})
        run (run!* (fn [judge n] (and (= :completeness judge) (= 1 n))) {})]
    (is (= :completed (:status (:result run))) (pr-str (dissoc (:result run) :best-candidate)))
    (is (= (scores-and-calls reference) (scores-and-calls run))
        "the example's grade equals the grade from a run with no failure, metric calls unchanged")
    (is (= (:target-calls reference) (:target-calls run))
        "the target workflow was not run again to grade again")
    (is (= (inc (get (:judge-calls reference) :completeness))
           (get (:judge-calls run) :completeness)))
    (is (= (get (:judge-calls reference) :grounding) (get (:judge-calls run) :grounding))
        "only the failed judge was run again")
    (is (= #{[1] [1 2]}
           (into #{} (keep (fn [[[_ judge] attempts]] (when (= :completeness judge) (vec attempts))))
                 (:attempts run)))
        "the failed judge's two attempts were recorded, once per attempt")
    (is (= #{[1]}
           (into #{} (keep (fn [[[_ judge] attempts]] (when (= :grounding judge) (vec attempts))))
                 (:attempts run))))))

(deftest a-judge-that-fails-every-attempt-fails-the-run-naming-the-judge-after-three-attempts
  (let [run (run!* (fn [judge _] (= :completeness judge)) {})
        message (str (:error (:result run)))]
    (is (= :failed (:status (:result run))))
    (is (= 6 (get (:judge-calls run) :completeness))
        "each of the two examples was graded three times")
    (is (str/includes? message "completeness"))
    (is (str/includes? message "scripted judge failure"))
    (is (empty? (:scored run)) "no score was invented for the example")
    (is (= #{[1 2 3]}
           (into #{} (keep (fn [[[_ judge] attempts]] (when (= :completeness judge) (vec attempts))))
                 (:attempts run))))))

(deftest the-configured-attempt-limit-is-honoured
  (let [run (run!* (fn [judge _] (= :completeness judge)) {:metric-max-attempts 2})]
    (is (= :failed (:status (:result run))))
    (is (= 4 (get (:judge-calls run) :completeness))
        "each of the two examples was graded twice")
    (is (str/includes? (str (:error (:result run))) "completeness"))))

;; A crash in a judge's second attempt.

(defn- crash-run [fails? park-when]
  (let [world (new-world fails?)
        provider (keyword (str "gepa-judge-retry-crash-" (random-uuid)))
        _ (sheet/register-provider! provider {:provider :scripted :reply-fn (world-reply world)})
        ctx (h/create-async-test-context
              {:context {:llm-provider provider
                         :orc/instance-id (random-uuid)
                         :orc/execution-lease-ms 400}})
        base (dissoc ctx :processors)
        recovered (atom nil)]
    (try
      (let [sheet-id (sheet/build-workflow! ctx (target-workflow))
            _ (reset! (:park world) park-when)
            started (gepa/optimize! ctx (optimize-options sheet-id {}))
            id (:optimization-id started)
            crashed (deref (:crashed world) 60000 ::never-reached)]
        (is (not= ::never-reached crashed) "the run reached the crash point")
        (@#'rec/crash! ctx)
        (reset! (:park world) nil)
        (let [revived (@#'rec/restart base)
              _ (reset! recovered revived)
              stop-scan (rec/start-recovery-scan! revived)]
          (try
            (let [status (rec/await-status revived id #{:completed :failed} 60000)]
              {:status status
               :state (rm/get-tree-state revived id)
               :scored (events-of revived id :gepa/candidate-scored)
               :attempts (attempts-by-run-and-judge revived id)
               :judge-calls @(:judge-calls world)
               :target-calls @(:target-calls world)})
            (finally (stop-scan)))))
      (finally
        (deliver (:gate world) ::released)
        (h/stop-async-context (or @recovered ctx))))))

(deftest a-crash-in-a-judge-attempt-resumes-within-the-remaining-attempts
  (let [fails-first (fn [judge n] (and (= :completeness judge) (= 1 n)))
        reference (run!* fails-first {})
        run (crash-run fails-first (fn [judge n] (and (= :completeness judge) (= 2 n))))]
    (is (= :completed (:status run)))
    (is (= (scores-and-calls reference) (scores-and-calls run))
        "the final state equals an uninterrupted run with the same failures")
    (is (= (:target-calls reference) (:target-calls run))
        "the target was not run again")
    (is (every? #(<= (count %) 3) (vals (:attempts run)))
        "no judge was attempted more than its attempt limit")
    (is (<= (get (:judge-calls run) :completeness)
            (+ (get (:judge-calls reference) :completeness) 1))
        "only the interrupted attempt ran again")))
