(ns ai.obney.orc.ontology.ld3-tree-summaries-test
  "LD-3 (spec contract ClaimConsolidation) — the tree summary through the
   PRODUCTION path.

   Runs are real `orc/execute` runs; judge scores are real learning-judge
   results emitted by the evaluation processors; the reflection model is the
   scripted provider, whose captured requests are the reflection's recorded
   inputs. The only direct writes are the node summaries a scenario needs to
   exist already (`ontology/record-seed!`), and the whole body of a delegated child's tree
   summary, as a store from before claims held it (the legacy-history test support).

   Spec invariants, VERBATIM:
     TreeSummariesAreSwitchedOnPerWorkflow — \"A workflow has a tree summary
     only while tree tracking is switched on for it and the learning setting
     is on; judging some of its nodes alone gives only those nodes summaries.
     A tree summary reads the workflow's node summaries, a line of facts for
     every node of each run in its window, its chosen runs in full, and the
     feedback of a judge attached to its root when there is one. It is
     consolidated again when one of its node summaries changes, not on every
     run. A tracked workflow it delegates to contributes its own tree summary,
     not its runs.\"
     BoundedReflectionEvidence — \"When the chosen runs do not fit, each is
     first narrowed to full values for the nodes that produce what a judged
     node reads and for every node that failed, the rest of the run kept as
     facts; then whole chosen runs are left out, lowest priority first. A
     value is never cut short, and every narrowing and exclusion is
     recorded.\""
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.orc-service.core.read-models]
            [ai.obney.orc.evaluation.interface :as evaluation]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.evaluation.core.judge-runtime]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.test-support.legacy-history :as legacy-history]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]))

;; ---------------------------------------------------------------------------
;; The workflows under test
;; ---------------------------------------------------------------------------

(defn prep [{:keys [inputs]}]
  (when (str/starts-with? (:request inputs) "FAIL")
    (throw (ex-info "ld3 prep failure message" {})))
  {:mid (str "MID " (:request inputs))})

(defn side [{:keys [inputs]}] {:side (str "SIDE " (:padding inputs))})
(defn finish [{:keys [inputs]}] {:answer (str "ANSWER " (:draft inputs))})
(defn child-one [{:keys [inputs]}] {:inner (str "CHILD-INNER-ONLY " (:request inputs))})
(defn child-two [{:keys [inputs]}] {:cres (str "CRES " (count (:inner inputs)))})
(defn after-child [{:keys [inputs]}] {:answer (str "AFTER " (:cres inputs))})

(defn echo [{:keys [inputs]}] {:answer (str "E " (:request inputs))})

(defn node-judge [_]
  {:score 0.9
   :feedback "NODE-FEEDBACK: the node produced its expected answer from the draft and the check passed against the observed value."})

(defn root-judge [{:keys [inputs]}]
  (let [request (str (get-in inputs [:host-inputs :request]))]
    {:score (cond (str/includes? request "LOW") 0.1
                  (str/includes? request "HIGH") 0.9
                  :else 0.5)
     :feedback "ROOT-FEEDBACK"}))

(doseq [i (range 45)]
  (intern *ns* (symbol (str "step" i))
          (fn [{:keys [inputs]}]
            {(keyword (str "k" i)) (str "step" i ":" (apply str (vals inputs)))})))

(defn- text-of [description] [:string {:description description}])

(def ^:private io [:map-of :keyword [:string {:description "any value"}]])

(def ^:private judge-inputs
  {:host-inputs io :host-outputs io
   :host-instruction [:string {:description "Host instruction"}]
   :host-trace [:vector [:map [:node-id {:optional true} :uuid]]]})

(defn- judge-workflow [fn-name]
  (orc/workflow (str "ld3-judge-" (random-uuid))
    (orc/blackboard (assoc judge-inputs :score :double :feedback (text-of "Feedback")))
    (orc/code "judge-step" :fn (str "ai.obney.orc.ontology.ld3-tree-summaries-test/" fn-name)
      :reads [:host-inputs :host-outputs :host-instruction :host-trace]
      :writes [:score :feedback])))

(def ^:private learning-judge {:type :custom :purposes #{:learning}})

(def ^:private tree-bb
  {:request (text-of "Input") :padding (text-of "Padding") :mid (text-of "Mid")
   :draft (text-of "Draft") :side (text-of "Side") :answer (text-of "Answer")})

(defn- tree-workflow
  "request -> prep (code) -> draft (llm) -> side (code, reads only :padding) ->
   finish (code, reads :draft). `finish` carries the node judge and the root
   carries the root judge, each only when its judge sheet is given."
  [{:keys [node-judge-sheet root-judge-sheet]}]
  (let [judges (cond-> {}
                 node-judge-sheet (assoc :nj (assoc learning-judge :sheet-id node-judge-sheet))
                 root-judge-sheet (assoc :rj (assoc learning-judge :sheet-id root-judge-sheet)))
        qn (fn [n] (str "ai.obney.orc.ontology.ld3-tree-summaries-test/" n))]
    (apply orc/workflow (str "ld3-tree-" (random-uuid))
           (orc/blackboard tree-bb)
           (concat
             (when (seq judges) [(orc/judges judges)])
             [(apply orc/sequence "root"
                     (concat
                       (when root-judge-sheet [:judges ["rj"]])
                       [(orc/code "prep" :fn (qn "prep") :reads [:request] :writes [:mid])
                        (orc/llm "draft" :instruction "Draft an answer from the mid value."
                                 :reads [:mid] :writes [:draft])
                        (orc/code "side" :fn (qn "side") :reads [:padding] :writes [:side])
                        (orc/code "finish" :fn (qn "finish") :reads [:draft] :writes [:answer]
                                  :judges (if node-judge-sheet ["nj"] []))]))]))))

(defn- child-workflow []
  (orc/workflow (str "ld3-child-" (random-uuid))
    (orc/blackboard {:request (text-of "Input") :inner (text-of "Inner") :cres (text-of "Child result")})
    (orc/sequence "child-root"
      (orc/code "c1" :fn "ai.obney.orc.ontology.ld3-tree-summaries-test/child-one"
        :reads [:request] :writes [:inner])
      (orc/code "c2" :fn "ai.obney.orc.ontology.ld3-tree-summaries-test/child-two"
        :reads [:inner] :writes [:cres]))))

(defn- parent-workflow [child-sheet]
  (orc/workflow (str "ld3-parent-" (random-uuid))
    (orc/blackboard {:request (text-of "Input") :cres (text-of "Child result") :answer (text-of "Answer")})
    (orc/sequence "parent-root"
      (orc/delegate "delegate-child" :target-sheet-id child-sheet :reads [:request] :writes [:cres])
      (orc/code "after" :fn "ai.obney.orc.ontology.ld3-tree-summaries-test/after-child"
        :reads [:cres] :writes [:answer]))))

(defn- chain-workflow
  "A sequence of 45 code nodes, each reading the one before; the nodes at
   `judged` carry a node judge."
  [judge-sheet judged]
  (let [qn (fn [i] (str "ai.obney.orc.ontology.ld3-tree-summaries-test/step" i))
        key* (fn [i] (keyword (str "k" i)))]
    (apply orc/workflow (str "ld3-chain-" (random-uuid))
           (orc/blackboard (into {:request (text-of "Input")}
                                 (map (fn [i] [(key* i) (text-of (str "Step " i))])) (range 45)))
           (orc/judges {:nj (assoc learning-judge :sheet-id judge-sheet)})
           [(apply orc/sequence "chain-root"
                   (for [i (range 45)]
                     (orc/code (str "step" i) :fn (qn i)
                               :reads [(if (zero? i) :request (key* (dec i)))]
                               :writes [(key* i)]
                               :judges (if (contains? judged i) ["nj"] []))))])))

;; ---------------------------------------------------------------------------
;; The harness
;; ---------------------------------------------------------------------------

(def ^:private reply
  {:answer "ok" :draft "DRAFT-FROM-LLM"
   :operations [{:operation :add :kind :capability :content "answers the request from the draft"}]
   :capabilities ["x"]
   :strengths [{:trait "x" :good-when "x" :recommended-pattern "x" :confidence 1.0
                :evidence-count 1 :first-observed-at "2026-06-08T00:00:00Z"
                :last-reinforced-at "2026-06-08T00:00:00Z"}]
   :weaknesses [] :representative-uses ["x"] :avoid-when [] :summary "scripted"})

(defn- provider! []
  (let [provider (keyword (str "ld3-" (random-uuid)))]
    (orc/register-provider! provider {:provider :scripted :reply-fn (fn [_] reply)})
    provider))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [provider# (provider!)]
     (h/with-async-test-context [~sym {:context {:llm-provider provider# ::provider provider#}}]
       ~@body)))

(defn- command! [ctx command]
  (h/run-and-apply! ctx (merge {:command/id (random-uuid) :command/timestamp (time/now)} command)))

(defn- events-of [ctx types]
  (into [] (es/read (:event-store ctx) {:types types :tenant-id (:tenant-id ctx)})))

(defn- relevant-for [ctx target-type]
  (filterv #(= target-type (:target-type %)) (events-of ctx #{:living-description/relevant-learning-event-recorded})))

(defn- node-summary-changes
  "A node summary changes by a claim decision on its node instance."
  [ctx]
  (filterv #(= :node-instance (:granularity %)) (events-of ctx #{:living-description/claim-deltas-recorded})))

(defn- requests-for [ctx target-type]
  (filterv #(= target-type (:target-type %)) (events-of ctx #{:living-description/consolidation-requested})))

(defn- workflow-descriptions
  "A tree summary changes by a claim decision on its workflow."
  ([ctx]
   (filterv #(= :workflow (:granularity %)) (events-of ctx #{:living-description/claim-deltas-recorded})))
  ([ctx sheet-id]
   (filterv #(= sheet-id (:target-identifier %)) (workflow-descriptions ctx))))

(defn- workflow-answers
  "Every durable answer to a consolidation of the workflow: a claim decision, a claim the
   evidence guard excluded, a skip or a failure."
  [ctx sheet-id]
  (filterv #(= sheet-id (or (:target-identifier %) (:target-id %)))
           (events-of ctx #{:living-description/claim-deltas-recorded
                            :living-description/promotion-evidence-excluded
                            :living-description/consolidation-skipped
                            :living-description/consolidation-failed})))

(defn- quiesce! [] (Thread/sleep 2000))

(defn- set-learning! [ctx on?]
  (command! ctx {:command/name :evaluation/set-learning-judges-enabled :enabled? on?})
  (is (h/settle-until! #(= on? (evaluation/get-learning-judges-enabled? ctx)))))

(defn- track! [ctx sheet-id on?]
  (command! ctx {:command/name :living-description/set-tree-tracking :sheet-id sheet-id :enabled? on?})
  (is (h/settle-until! #(= on? (ontology/get-tree-tracking? ctx sheet-id)))))

(defn- quiet-thresholds!
  "Raise every target type's automatic threshold out of reach, so only the
   requested consolidations run."
  [ctx]
  (doseq [target-type [:node-type :node-instance :tree-fingerprint :tree-class :workflow]]
    (command! ctx {:command/name :living-description/set-consolidation-threshold
                   :target-type target-type :threshold 1000000})))

(defn- node-id-of [ctx sheet-id node-name]
  (:id (first (filter #(= node-name (:name %)) (orc/get-nodes-for-sheet ctx sheet-id)))))

(defn- execute! [ctx sheet request & {:keys [padding origin]}]
  (apply orc/execute ctx sheet {:request request :padding (or padding "pad")}
         :timeout-ms 120000
         (when origin [:optimization-origin {:optimization-id (random-uuid)}])))

(defn- body [summary]
  {:capabilities ["c"] :strengths [] :weaknesses [] :representative-uses ["u"]
   :avoid-when ["a"] :summary summary :version 1 :consolidated-from-event-count 0})

(defn- record-node-summary! [ctx sheet-id node-id summary]
  (let [result (ontology/record-seed! ctx :node-instance {:target-id [sheet-id node-id] :body (body summary)})]
    (is (not (:cognitect.anomalies/category result)) (pr-str result))
    result))

(defn- record-workflow-seed! [ctx sheet-id summary]
  (let [result (ontology/record-seed! ctx :workflow {:target-id sheet-id :body (body summary)})]
    (is (not (:cognitect.anomalies/category result)) (pr-str result))
    result))

(defn- long-text [marker n]
  (str marker " " (apply str (repeat (quot n 12) "alpha-bravo-1 ")) marker "-END"))

(defn- reflection-text
  "The text of every reflection request about a workflow the scripted provider received (the
   workflows' own llm nodes are not reflections, and a node's reflection is not a tree
   summary's)."
  [provider]
  (->> (orc/scripted-provider-requests provider)
       (map (fn [r] (->> (:messages r)
                         (map (fn [m] (let [c (:content m)]
                                        (if (string? c) c (apply str (keep :text c)))))))))
       (map #(str/join "\n" %))
       (filter #(str/includes? % "The target is a WORKFLOW"))
       (str/join "\n")))

(defn- consolidate-on-demand! [ctx provider sheet-id]
  (command! ctx {:command/name :living-description/request-consolidation
                 :target-type :workflow :target-id sheet-id :on-demand? true})
  (is (h/settle-until! #(seq (workflow-answers ctx sheet-id)) :timeout-ms 90000) "the consolidation was answered")
  (reflection-text provider))

(defn- await-scores! [ctx n]
  (is (h/settle-until! #(>= (count (events-of ctx #{:judge/score-emitted})) n) :timeout-ms 90000)
      (str n " learning-judge results")))

;; ---------------------------------------------------------------------------
;; Tests
;; ---------------------------------------------------------------------------

(deftest tree-tracking-is-a-per-workflow-idempotent-replayable-per-tenant-switch
  (with-ctx [ctx]
    (let [a (random-uuid) b (random-uuid)]
      (is (false? (ontology/get-tree-tracking? ctx a)) "off by default")
      (track! ctx a true)
      (track! ctx a true)
      (is (= 1 (count (events-of ctx #{:living-description/tree-tracking-set})))
          "switching on twice records the switch once")
      (is (true? (ontology/get-tree-tracking? ctx a)))
      (is (false? (ontology/get-tree-tracking? ctx b)) "per workflow")
      (is (= #{a} (ontology/get-tracked-workflows ctx)))
      (is (false? (ontology/get-tree-tracking? (assoc ctx :tenant-id (random-uuid)) a))
          "per tenant")
      (track! ctx a false)
      (is (false? (ontology/get-tree-tracking? ctx a)))
      (track! ctx a false)
      (is (= 2 (count (events-of ctx #{:living-description/tree-tracking-set}))))
      (testing "the switch is replayable: a read model rebuilt from the store gives the same answer"
        (track! ctx b true)
        (rmp/l1-clear!)
        (is (= #{b} (ontology/get-tracked-workflows ctx)))))))

(deftest the-workflow-target-defaults-to-a-threshold-of-one-and-is-configurable
  (with-ctx [ctx]
    (is (= 1 (ontology/get-consolidation-threshold ctx :workflow)))
    (is (= 10 (ontology/get-consolidation-threshold ctx :node-instance)))
    (command! ctx {:command/name :living-description/set-consolidation-threshold
                   :target-type :workflow :threshold 3})
    (is (h/settle-until! #(= 3 (ontology/get-consolidation-threshold ctx :workflow))))))

(deftest judging-some-nodes-without-tree-tracking-gives-only-node-summaries
  (with-ctx [ctx]
    (set-learning! ctx true)
    (command! ctx {:command/name :living-description/set-consolidation-threshold
                   :target-type :node-instance :threshold 1})
    (let [nj (orc/build-workflow! ctx (judge-workflow "node-judge"))
          sheet (orc/build-workflow! ctx (tree-workflow {:node-judge-sheet nj}))
          finish-id (node-id-of ctx sheet "finish")]
      (is (false? (ontology/get-tree-tracking? ctx sheet)))
      (is (= :success (:status (execute! ctx sheet "plain request"))))
      (is (h/settle-until! #(some? (ontology/get-description ctx :node-instance [sheet finish-id]))
                           :timeout-ms 90000)
          "the judged node has a node summary")
      (quiesce!)
      (is (empty? (relevant-for ctx :workflow)))
      (is (empty? (requests-for ctx :workflow)))
      (is (nil? (ontology/get-description ctx :workflow sheet))
          "no tree summary while tree tracking is off")
      (is (empty? (workflow-descriptions ctx))))))

(deftest each-node-summary-change-of-a-tracked-workflow-refreshes-its-tree-summary-once
  (with-ctx [ctx]
    (set-learning! ctx true)
    (command! ctx {:command/name :living-description/set-consolidation-threshold
                   :target-type :node-instance :threshold 1})
    (let [nj (orc/build-workflow! ctx (judge-workflow "node-judge"))
          sheet (orc/build-workflow! ctx (tree-workflow {:node-judge-sheet nj}))
          finish-id (node-id-of ctx sheet "finish")]
      (track! ctx sheet true)
      (is (= :success (:status (execute! ctx sheet "tracked request"))))
      (is (h/settle-until! #(some? (ontology/get-description ctx :workflow sheet)) :timeout-ms 120000)
          "the tree summary follows the node summary")
      (quiesce!)
      (is (seq (ontology/get-claims ctx :workflow sheet)) "the tree summary is kept as claims")
      (is (every? #(not= :workflow (:target-type %))
                  (events-of ctx #{:living-description/tree-description-updated}))
          "no whole body is written to a workflow")
      (let [updates (node-summary-changes ctx)
            [update] updates
            [relevant] (relevant-for ctx :workflow)]
        (is (= 1 (count updates)))
        (is (= [sheet finish-id] (:target-identifier update)))
        (is (= 1 (count (relevant-for ctx :workflow))) "one node summary change, one relevant learning event")
        (is (= (:event/id update) (:source-event-id relevant))
            "the relevant event names the node summary change it answers")
        (is (= 1 (count (requests-for ctx :workflow))))
        (is (= 1 (count (workflow-descriptions ctx))))
        (testing "a node summary change delivered again records nothing further"
          (processors/on-node-summary-updated (assoc ctx :event update))
          (processors/on-node-summary-updated (assoc ctx :event update))
          (quiesce!)
          (is (= 1 (count (relevant-for ctx :workflow))))
          (is (= 1 (count (requests-for ctx :workflow))))
          (is (= 1 (count (workflow-descriptions ctx)))))
        (testing "a second run does not refresh it: only a node summary change does"
          (command! ctx {:command/name :living-description/set-consolidation-threshold
                         :target-type :node-instance :threshold 1000000})
          (is (h/settle-until! #(= 1000000 (ontology/get-consolidation-threshold ctx :node-instance))))
          (is (= :success (:status (execute! ctx sheet "second request"))))
          (quiesce!)
          (is (= 1 (count (requests-for ctx :workflow)))))))))

(deftest nothing-counts-while-the-learning-setting-is-off-but-an-on-demand-request-is-honoured
  (with-ctx [ctx]
    (let [provider (::provider ctx)
          nj (orc/build-workflow! ctx (judge-workflow "node-judge"))
          sheet (orc/build-workflow! ctx (tree-workflow {:node-judge-sheet nj}))
          finish-id (node-id-of ctx sheet "finish")]
      (is (false? (evaluation/get-learning-judges-enabled? ctx)))
      (track! ctx sheet true)
      (is (= :success (:status (execute! ctx sheet "off request"))))
      (record-node-summary! ctx sheet finish-id "NODE-SUMMARY-WHILE-OFF")
      (is (h/settle-until! #(some? (ontology/get-description ctx :node-instance [sheet finish-id]))))
      (quiesce!)
      (is (empty? (relevant-for ctx :workflow)) "a node summary change counts only while the setting is on")
      (is (empty? (requests-for ctx :workflow)))
      (let [text (consolidate-on-demand! ctx provider sheet)]
        (is (seq (workflow-answers ctx sheet)) "an on-demand request consolidates whatever the setting")
        (is (str/includes? text "NODE-SUMMARY-WHILE-OFF"))))))

(deftest an-on-demand-request-consolidates-an-untracked-workflow-with-no-node-summaries
  (with-ctx [ctx]
    (let [provider (::provider ctx)
          sheet (orc/build-workflow! ctx (tree-workflow {}))]
      (is (false? (ontology/get-tree-tracking? ctx sheet)))
      (is (= :success (:status (execute! ctx sheet "ASK-WITH-NO-JUDGES"))))
      (let [text (consolidate-on-demand! ctx provider sheet)
            ev (processors/gather-learning-evidence ctx :workflow sheet)]
        (is (= [] (:node-summaries ev)) "no node summary exists yet")
        (is (= 1 (count (:recent-events ev))) "the run's facts are the evidence")
        (is (= ["prep" "draft" "side" "finish"]
               (mapv :node-name (:nodes (first (:recent-events ev)))))
            "every node that completed, in order (a composite no judge is attached to records no completion)")
        (is (str/includes? text "ASK-WITH-NO-JUDGES") "an unscored run is still a chosen, complete run on demand")
        (testing "no judged run: the runs ground a descriptive claim, as an unproven candidate"
          (is (= [:observed-runs]
                 (mapv :evidence-basis (mapcat :deltas (workflow-descriptions ctx sheet)))))
          (is (= [:candidate] (mapv :status (ontology/get-claims ctx :workflow sheet))))
          (is (some? (ontology/get-description ctx :workflow sheet)))
          (is (empty? (filter #(= sheet (:target-identifier %))
                              (events-of ctx #{:living-description/promotion-evidence-excluded})))))))))

(deftest runs-under-an-optimization-origin-never-count-or-enter-the-window
  (testing "origin runs never count toward a tree summary"
    (with-ctx [ctx]
      (set-learning! ctx true)
      (command! ctx {:command/name :living-description/set-consolidation-threshold :target-type :node-instance :threshold 1})
      (let [nj (orc/build-workflow! ctx (judge-workflow "node-judge"))
            sheet (orc/build-workflow! ctx (tree-workflow {:node-judge-sheet nj}))]
        (track! ctx sheet true)
        (dotimes [_ 3] (is (= :success (:status (execute! ctx sheet "origin request" :origin true)))))
        (quiesce!)
        (is (empty? (node-summary-changes ctx)))
        (is (empty? (relevant-for ctx :workflow)))
        (is (empty? (requests-for ctx :workflow))))))
  (testing "origin runs are not in the window of a requested consolidation"
    (with-ctx [ctx]
      (let [sheet (orc/build-workflow! ctx (tree-workflow {}))]
        (is (= :success (:status (execute! ctx sheet "ordinary request"))))
        (dotimes [_ 2] (execute! ctx sheet "ORIGIN-RUN-VALUE" :origin true))
        (let [ev (processors/gather-learning-evidence ctx :workflow sheet)]
          (is (= 1 (count (:recent-events ev))))
          (is (not (str/includes? (pr-str ev) "ORIGIN-RUN-VALUE"))))))))

(defn- seed-tree-runs!
  "Five runs of the tree workflow whose root judge scores them by request."
  [ctx sheet]
  (doseq [request ["MID-ONE request" "LOW-B request" "HIGH-C request" "FAIL-D request" "MID-TWO request"]]
    (execute! ctx sheet request))
  (await-scores! ctx 8)
  (Thread/sleep 500))

(deftest the-workflow-evidence-carries-summaries-facts-whole-runs-and-root-feedback
  (with-ctx [ctx]
    (let [provider (::provider ctx)
          nj (orc/build-workflow! ctx (judge-workflow "node-judge"))
          rj (orc/build-workflow! ctx (judge-workflow "root-judge"))
          sheet (orc/build-workflow! ctx (tree-workflow {:node-judge-sheet nj :root-judge-sheet rj}))
          finish-id (node-id-of ctx sheet "finish")
          root-id (node-id-of ctx sheet "root")]
      (set-learning! ctx true)
      (quiet-thresholds! ctx)
      (track! ctx sheet true)
      (command! ctx {:command/name :living-description/set-learning-run-selection
                     :target-type :workflow :failed 1 :lowest-scored 1 :highest-scored 1
                     :recent 0 :on-demand? true})
      (record-node-summary! ctx sheet finish-id "NODE-SUMMARY-FINISH")
      (record-node-summary! ctx sheet root-id "NODE-SUMMARY-ROOT")
      (seed-tree-runs! ctx sheet)
      (let [ev (processors/gather-learning-evidence ctx :workflow sheet)
            by-class (group-by :class (:learning-runs ev))
            facts (:recent-events ev)
            names (fn [f] (set (map :node-name (:nodes f))))]
        (testing "the current node summaries of the workflow's nodes"
          (is (= #{"finish" "root"} (set (map :node-name (:node-summaries ev)))))
          (is (= #{"NODE-SUMMARY-FINISH" "NODE-SUMMARY-ROOT"}
                 (set (map #(get-in % [:body :summary]) (:node-summaries ev))))))
        (testing "a line of facts for every node of every run, judged or not"
          (is (= 5 (count facts)))
          (is (= 4 (count (filter #(= #{"root" "prep" "draft" "side" "finish"} (names %)) facts)))
              "the four successful runs: the unjudged code and llm nodes appear with the judged ones")
          (let [failed (first (filter #(= :failure (:status %)) facts))]
            (is (= #{"root" "prep"} (names failed)))
            (is (= "ld3 prep failure message"
                   (:error (first (filter #(= "prep" (:node-name %)) (:nodes failed)))))))
          (is (every? #(every? (fn [n] (and (:status n)
                                            (or (not= :leaf (:node-type n)) (some? (:duration-ms n)))))
                               (:nodes %))
                      facts)
              "each node's status, and each leaf's duration")
          (is (not (re-find #"MID-ONE|MID-TWO|LOW-B|HIGH-C" (pr-str facts)))
              "facts carry no recorded value"))
        (testing "the root judge's feedback rides the run"
          (is (some #(str/includes? (pr-str (:judge-scores %)) "ROOT-FEEDBACK") facts))
          (is (some #(str/includes? (pr-str (:judge-scores %)) "NODE-FEEDBACK") facts)))
        (testing "chosen runs: the failed, the lowest scored, the highest scored"
          (is (= #{:failed :lowest-scored :highest-scored} (set (keys by-class))))
          (let [low (first (:lowest-scored by-class))
                high (first (:highest-scored by-class))
                prep-of (fn [run] (first (filter #(= "prep" (:node-name %)) (:nodes run))))]
            (testing "the run's score is the root judge's, not the mean of all its scores"
              (is (= 0.1 (:score low)))
              (is (= 0.9 (:score high))))
            (is (= "LOW-B request" (get-in (prep-of low) [:inputs :request])))
            (is (= "HIGH-C request" (get-in (prep-of high) [:inputs :request])))
            (is (= ["prep" "draft" "side" "finish" "root"] (mapv :node-name (:nodes low)))
                "every node's recorded values, in execution order")
            (is (= "DRAFT-FROM-LLM" (get-in (first (filter #(= "draft" (:node-name %)) (:nodes low)))
                                            [:outputs :draft])))
            (is (= "ld3 prep failure message"
                   (:error (prep-of (first (:failed by-class))))))))
        (testing "the reflection reads all of it"
          (let [text (consolidate-on-demand! ctx provider sheet)]
            (doseq [part ["NODE-SUMMARY-FINISH" "NODE-SUMMARY-ROOT" "ROOT-FEEDBACK" "NODE-FEEDBACK"
                          "LOW-B request" "HIGH-C request" "FAIL-D request" "DRAFT-FROM-LLM"
                          "ld3 prep failure message"]]
              (is (str/includes? text part) part))
            (doseq [part ["MID-ONE" "MID-TWO"]]
              (is (not (str/includes? text part)) (str part " belongs to a run that was not chosen")))))))))

(deftest an-over-budget-run-is-narrowed-to-the-data-flow-then-left-out-whole
  (testing "narrowing: judged nodes and their producers keep full values, the rest become facts"
    (with-ctx [ctx]
      (let [provider (::provider ctx)
            nj (orc/build-workflow! ctx (judge-workflow "node-judge"))
            rj (orc/build-workflow! ctx (judge-workflow "root-judge"))
            sheet (orc/build-workflow! ctx (tree-workflow {:node-judge-sheet nj :root-judge-sheet rj}))]
        (set-learning! ctx true)
        (quiet-thresholds! ctx)
        (track! ctx sheet true)
        (command! ctx {:command/name :living-description/set-evidence-token-budget :budget-tokens 30000})
        (execute! ctx sheet "LOW-NARROW-REQUEST" :padding (long-text "UNRELATED-SIDE" 90000))
        (await-scores! ctx 2)
        (let [text (consolidate-on-demand! ctx provider sheet)
              [entry] (ontology/get-reflection-evidence-exclusions ctx :workflow sheet)]
          (is (str/includes? text "ANSWER DRAFT-FROM-LLM") "the judged node keeps its value")
          (is (str/includes? text "DRAFT-FROM-LLM") "the producer of what the judged node reads keeps its value")
          (is (not (str/includes? text "UNRELATED-SIDE")) "the unrelated node is kept as facts only")
          (is (= 1 (:chosen-runs-narrowed entry)))
          (is (= 0 (:chosen-runs-excluded entry)))
          (is (<= (:predicted-prompt-tokens entry) 30000))
          (testing "a narrowed run's record carries only nodes with values: the window holds its facts"
            (let [ev (processors/gather-learning-evidence ctx :workflow sheet)
                  [run :as runs] (:learning-runs ev)]
              (is (= 1 (count runs)))
              (is (true? (:narrowed? run)))
              (is (= ["draft" "finish" "root"] (mapv :node-name (:nodes run)))
                  "the llm producer, the judged node and the judged root (whose output is the workflow's answer)")
              (is (every? #(or (seq (:inputs %)) (seq (:outputs %)) (:error %)) (:nodes run))
                  "no node entry without values")
              (is (= (:tick-id (:run run)) (:tick-id (first (:recent-events ev))))
                  "it refers to its run, whose every node's facts are in the window")
              (is (= 5 (count (:nodes (first (:recent-events ev))))))))))))
  (testing "exclusion: a run whose narrowed form still does not fit is left out whole and recorded"
    (with-ctx [ctx]
      (let [provider (::provider ctx)
            nj (orc/build-workflow! ctx (judge-workflow "node-judge"))
            rj (orc/build-workflow! ctx (judge-workflow "root-judge"))
            sheet (orc/build-workflow! ctx (tree-workflow {:node-judge-sheet nj :root-judge-sheet rj}))]
        (set-learning! ctx true)
        (quiet-thresholds! ctx)
        (track! ctx sheet true)
        (command! ctx {:command/name :living-description/set-evidence-token-budget :budget-tokens 30000})
        (execute! ctx sheet "LOW-SMALL-REQUEST")
        (execute! ctx sheet (long-text "HIGH-HUGE" 200000))
        (await-scores! ctx 4)
        (let [text (consolidate-on-demand! ctx provider sheet)
              [entry] (ontology/get-reflection-evidence-exclusions ctx :workflow sheet)]
          (is (str/includes? text "LOW-SMALL-REQUEST"))
          (is (not (str/includes? text "HIGH-HUGE")) "no part of the left-out run's values")
          (is (= 1 (:chosen-runs-excluded entry)))
          (is (= [:lowest-scored] (mapv :class (:excluded-runs entry)))
              "both runs are scored, so both are lowest scored (two are asked for); the huge one is second and is the one left out")
          (is (not (str/includes? (pr-str entry) "HIGH-HUGE")) "the record carries identity and size, never a value")
          (is (<= (:predicted-prompt-tokens entry) 30000)))))))

(deftest a-tracked-delegated-child-contributes-its-tree-summary-not-its-runs
  (with-ctx [ctx]
    (let [provider (::provider ctx)
          child (orc/build-workflow! ctx (child-workflow))
          parent (orc/build-workflow! ctx (parent-workflow child))]
      (legacy-history/append-whole-bodies! ctx [[:workflow child (body "CHILD-TREE-SUMMARY")]])
      (let [cut (ontology/cut-over! ctx)]
        (is (not (:cognitect.anomalies/category cut)) (pr-str cut)))
      (set-learning! ctx true)
      (quiet-thresholds! ctx)
      (track! ctx parent true)
      (track! ctx child true)
      (is (h/settle-until! #(some? (ontology/get-description ctx :workflow child))))
      (dotimes [i 2] (is (= :success (:status (execute! ctx parent (str "parent request " i))))))
      (let [ev (processors/gather-learning-evidence ctx :workflow parent)
            text (consolidate-on-demand! ctx provider parent)
            nodes (mapcat :nodes (:recent-events ev))]
        (is (= [child] (mapv :sheet-id (:delegated-summaries ev))))
        (is (= "CHILD-TREE-SUMMARY" (get-in (first (:delegated-summaries ev)) [:body :summary])))
        (is (str/includes? text "CHILD-TREE-SUMMARY"))
        (testing "the child's whole body converts at the consolidation and its tree summary reads as it did"
          (is (seq (ontology/get-claims ctx :workflow child)))
          (is (= "CHILD-TREE-SUMMARY" (:summary (ontology/get-description ctx :workflow child)))))
        (is (not-any? #(= child (:sheet-id %)) nodes) "the child's nodes are not in the parent's runs")
        (is (not (str/includes? text "CHILD-INNER-ONLY")) "nor are the child's recorded values")
        (is (= child (:delegated-to-tracked (first (filter #(= "delegate-child" (:node-name %)) nodes))))
            "the delegate's own line says its runs are summarised by the child's tree summary")))))

(deftest an-untracked-delegated-child-is-resolved-through-the-delegate-completion-into-the-run
  (with-ctx [ctx]
    (let [provider (::provider ctx)
          child (orc/build-workflow! ctx (child-workflow))
          parent (orc/build-workflow! ctx (parent-workflow child))]
      (set-learning! ctx true)
      (quiet-thresholds! ctx)
      (track! ctx parent true)
      (is (false? (ontology/get-tree-tracking? ctx child)))
      (is (= :success (:status (execute! ctx parent "parent request"))))
      (let [ev (processors/gather-learning-evidence (assoc ctx :on-demand? true) :workflow parent)
            nodes (:nodes (first (:recent-events ev)))
            chosen (:nodes (first (:learning-runs ev)))
            text (consolidate-on-demand! ctx provider parent)]
        (is (= [] (:delegated-summaries ev)))
        (is (= ["c1" "c2" "delegate-child" "after" "parent-root"] (mapv :node-name nodes))
            "the child's nodes complete inside the delegate, in execution order, then the rest of the parent")
        (is (= #{child} (set (keep :sheet-id nodes))) "and each says it belongs to the child sheet")
        (is (= "CHILD-INNER-ONLY parent request"
               (get-in (first (filter #(= "c1" (:node-name %)) chosen)) [:outputs :inner])))
        (is (str/includes? text "CHILD-INNER-ONLY parent request"))))))

(deftest the-window-of-a-long-history-reads-only-the-runs-it-can-hold
  (let [examined (atom [])
        provider (provider!)]
    (h/with-async-test-context [ctx {:context {:llm-provider provider
                                               :on-workflow-run-examined #(swap! examined conj %)}}]
      (let [sheet (orc/build-workflow! ctx (orc/workflow (str "ld3-long-" (random-uuid))
                                             (orc/blackboard {:request (text-of "Input") :answer (text-of "Answer")})
                                             (orc/code "echo" :fn "ai.obney.orc.ontology.ld3-tree-summaries-test/echo"
                                               :reads [:request] :writes [:answer])))
            ticks (vec (for [i (range 200)] (:trace-id (execute! ctx sheet (str "request " i)))))
            constants (update (logic/evidence-density-constants :workflow) :overhead-chars
                              + (count (pr-str {:node-summaries [] :delegated-summaries []})))
            all (processors/gather-workflow-window-facts ctx sheet)
            budget (:predicted-prompt-tokens
                     (logic/select-evidence-window (take-last 4 all) constants 100000000))
            budget (+ budget 5)
            expected (logic/select-evidence-window all constants budget)]
        (is (= 200 (count all)) "the reference reads every run")
        (is (= 4 (count (:selected expected))) "the budget holds a handful")
        (command! ctx {:command/name :living-description/set-evidence-token-budget :budget-tokens budget})
        (is (h/settle-until! #(= budget (ontology/get-evidence-token-budget ctx))))
        (reset! examined [])
        (let [ev (processors/gather-learning-evidence ctx :workflow sheet)
              [entry] (ontology/get-reflection-evidence-exclusions ctx :workflow sheet)]
          (is (= (:selected expected) (:recent-events ev)) "the window is the one a full read selects")
          (is (= (set (take-last 5 ticks)) (set @examined))
              "only the four runs the window holds and the one that overflowed were read")
          (is (= 5 (count @examined)))
          (is (= 196 (:excluded-count entry)) "every older run is still recorded as excluded")
          (is (<= (:predicted-prompt-tokens ev) budget)))))))

(defn- measure! [label ev]
  (println (format "LD3-MEASURE %-52s runs=%d chosen=%d narrowed=%d excluded=%d node-summaries=%d predicted-prompt-tokens=%d budget=%d"
                   label (count (:recent-events ev)) (count (:learning-runs ev))
                   (count (:narrowed-runs ev)) (count (:excluded-runs ev))
                   (count (:node-summaries ev)) (:predicted-prompt-tokens ev) (:budget-tokens ev))))

(defn- measure-both!
  "Measure what an automatic and an on-demand reflection would be sent; returns
   the on-demand evidence."
  [ctx label sheet]
  (measure! (str label " [automatic]") (processors/gather-learning-evidence ctx :workflow sheet))
  (let [ev (processors/gather-learning-evidence (assoc ctx :on-demand? true) :workflow sheet)]
    (measure! (str label " [on-demand]") ev)
    ev))

(defn- compare-rendered! [ctx provider label sheet]
  (let [ev (processors/gather-learning-evidence (assoc ctx :on-demand? true) :workflow sheet)
        text (consolidate-on-demand! ctx provider sheet)
        ratio (/ (double (count text)) (:predicted-prompt-chars ev))]
    (println (format "LD3-MEASURE %-52s predicted chars=%d rendered reflection chars=%d rendered/predicted=%.3f"
                     (str label " [rendered]") (:predicted-prompt-chars ev) (count text) ratio))
    (is (<= ratio 1.016) (str label ": the prediction is within the predictor's 1.6% envelope of the rendered prompt"))))

(deftest measured-prompt-sizes
  (testing "a small tree (3 nodes)"
    (with-ctx [ctx]
      (let [nj (orc/build-workflow! ctx (judge-workflow "node-judge"))
            sheet (orc/build-workflow! ctx (orc/workflow (str "ld3-small-" (random-uuid))
                                             (orc/blackboard tree-bb)
                                             (orc/judges {:nj (assoc learning-judge :sheet-id nj)})
                                             (orc/sequence "small-root"
                                               (orc/code "prep" :fn "ai.obney.orc.ontology.ld3-tree-summaries-test/prep"
                                                 :reads [:request] :writes [:mid])
                                               (orc/code "side" :fn "ai.obney.orc.ontology.ld3-tree-summaries-test/side"
                                                 :reads [:padding] :writes [:side])
                                               (orc/code "finish" :fn "ai.obney.orc.ontology.ld3-tree-summaries-test/finish"
                                                 :reads [:mid] :writes [:answer] :judges ["nj"]))))]
        (track! ctx sheet true)
        (dotimes [i 5] (execute! ctx sheet (str "small request " i)))
        (await-scores! ctx 5)
        (record-node-summary! ctx sheet (node-id-of ctx sheet "finish") "small tree finish summary")
        (let [ev (measure-both! ctx "small tree (3 nodes, 5 runs)" sheet)]
          (is (<= (:predicted-prompt-tokens ev) (:budget-tokens ev)))
          (compare-rendered! ctx (::provider ctx) "small tree (3 nodes, 5 runs)" sheet)))))
  (testing "a large tree (45 nodes, 3 judged)"
    (with-ctx [ctx]
      (let [provider (::provider ctx)
            nj (orc/build-workflow! ctx (judge-workflow "node-judge"))
            sheet (orc/build-workflow! ctx (chain-workflow nj #{10 25 44}))]
        (dotimes [i 8] (is (= :success (:status (execute! ctx sheet (str "large request " i))))))
        (await-scores! ctx 24)
        (track! ctx sheet true)
        (doseq [i [10 25 44]]
          (record-node-summary! ctx sheet (node-id-of ctx sheet (str "step" i)) (str "summary of step " i)))
        (let [ev (measure-both! ctx "large tree (45 nodes, 3 judged, 8 runs)" sheet)
              text (consolidate-on-demand! ctx provider sheet)]
          (println (format "LD3-MEASURE large tree on-demand: predicted chars=%d, rendered reflection text chars=%d (rendered/predicted=%.3f)"
                           (:predicted-prompt-chars ev) (count text)
                           (/ (double (count text)) (:predicted-prompt-chars ev))))
          (is (<= (count text) (* 1.016 (:predicted-prompt-chars ev)))
              "the prediction is within the predictor's 1.6% envelope of what is rendered")
          (is (= 8 (count (:recent-events ev))))
          (is (every? #(= 45 (count (:nodes %))) (:recent-events ev))
              "a line of facts for every one of the 45 nodes, judged or not")
          (testing "at 60000 tokens"
            (command! ctx {:command/name :living-description/set-evidence-token-budget :budget-tokens 60000})
            (is (h/settle-until! #(= 60000 (ontology/get-evidence-token-budget ctx))))
            (let [tight (measure-both! ctx "large tree, 60000-token budget" sheet)]
              (is (<= (:predicted-prompt-tokens tight) 60000)
                  "the facts of six runs fill this budget, leaving no room for a chosen run")))
          (testing "under a tighter budget the 45-node runs are narrowed to the judged nodes, their producers and failures"
            (command! ctx {:command/name :living-description/set-evidence-token-budget :budget-tokens 100000})
            (is (h/settle-until! #(= 100000 (ontology/get-evidence-token-budget ctx))))
            (let [tight (measure-both! ctx "large tree, 100000-token budget" sheet)]
              (is (pos? (count (:narrowed-runs tight))))
              (is (<= (:predicted-prompt-tokens tight) 100000))))))))
  (testing "a tree with a tracked delegated child"
    (with-ctx [ctx]
      (let [child (orc/build-workflow! ctx (child-workflow))
            parent (orc/build-workflow! ctx (parent-workflow child))]
        (track! ctx parent true)
        (track! ctx child true)
        (record-workflow-seed! ctx child "child tree summary for the measurement")
        (is (h/settle-until! #(some? (ontology/get-description ctx :workflow child))))
        (dotimes [i 5] (execute! ctx parent (str "delegated request " i)))
        (let [ev (measure-both! ctx "tracked delegated child (5 runs)" parent)]
          (is (= 1 (count (:delegated-summaries ev))))
          (compare-rendered! ctx (::provider ctx) "tracked delegated child (5 runs)" parent)))))
  (testing "an oversized case: narrowing, then whole-run exclusion"
    (with-ctx [ctx]
      (let [nj (orc/build-workflow! ctx (judge-workflow "node-judge"))
            rj (orc/build-workflow! ctx (judge-workflow "root-judge"))
            sheet (orc/build-workflow! ctx (tree-workflow {:node-judge-sheet nj :root-judge-sheet rj}))]
        (command! ctx {:command/name :living-description/set-evidence-token-budget :budget-tokens 30000})
        (execute! ctx sheet "LOW-OVERSIZE-A" :padding (long-text "UNRELATED-SIDE" 90000))
        (execute! ctx sheet (long-text "HIGH-HUGE" 200000))
        (execute! ctx sheet "plain small request")
        (await-scores! ctx 6)
        (let [ev (measure-both! ctx "oversized (narrowed run + excluded run)" sheet)]
          (is (pos? (count (:narrowed-runs ev))))
          (is (pos? (count (:excluded-runs ev))))
          (is (<= (:predicted-prompt-tokens ev) (:budget-tokens ev)))
          (compare-rendered! ctx (::provider ctx) "oversized (narrowed run + excluded run)" sheet))))))
