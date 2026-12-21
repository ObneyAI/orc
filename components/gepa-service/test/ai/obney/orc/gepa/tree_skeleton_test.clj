(ns ai.obney.orc.gepa.tree-skeleton-test
  "Generated from specs/gepa.allium: GEPA runs as ORC workflows. Every test
   drives the public optimize! and GEPA's own
   queries; the target model and the proposal step are a scripted provider whose
   reply is computed from the request, and the metric is a deterministic custom
   function. Facts are asserted by reading GEPA's events and read model back."
  (:require [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.gepa.core.commands :as commands]
            [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.core.read-models :as rm]
            [ai.obney.orc.gepa.core.todo-processors :as processors]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.grain-test-utils.interface :as tu]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [malli.core :as m]))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(defn- proposal-request? [text]
  (str/includes? text "write a new instruction"))

(defn- times-of [text]
  (some-> (re-find #"TIMES-(\d+)" text) second parse-long))

(defn- question-of [text]
  (some-> (re-find #"question: (\d+)" text) second parse-long))

(defn- world-reply
  "The target answers question n with k*n, k read from the instruction in the
   request. The proposal step answers with the configured improved instruction,
   or fails."
  [{:keys [proposal failing-question]}]
  (fn [request]
    (let [text (request-text request)]
      (cond
        (proposal-request? text)
        (case (:mode proposal)
          :throw (throw (ex-info "scripted proposal failure" {}))
          {:reasoning "The answers should be three times the question."
           :new-instruction (:instruction proposal)})

        :else
        (let [n (question-of text)]
          (when (= failing-question n)
            (throw (ex-info "scripted target failure" {:question n})))
          {:answer (str (* (or (times-of text) 1) n))})))))

(defn- register-world! [provider world]
  (sheet/register-provider! provider {:provider :scripted :reply-fn (world-reply world)})
  provider)

(defn- target-workflow [workflow-name]
  (sheet/workflow workflow-name
    (sheet/blackboard {:question :string :answer :string})
    (sheet/llm "answer" :instruction "Answer the question. TIMES-1"
               :reads [:question] :writes [:answer])))

(defn- row [n]
  {"question" (str n) "answer" (str (* 3 n))})

(defn- metric [input output]
  (let [expected (get input "answer")
        actual (or (:answer output) (get output "answer"))]
    {:score (if (= expected (str actual)) 1.0 0.0)
     :feedback (str "expected " expected " but the assistant said " actual)}))

(defn- gepa-events [ctx optimization-id event-type]
  (filterv #(and (= event-type (:event/type %)) (= optimization-id (:optimization-id %)))
           (h/read-all-events ctx)))

(defn- all-gepa-events [ctx]
  (filterv #(= "gepa" (namespace (:event/type %))) (h/read-all-events ctx)))

(defn- optimize! [ctx sheet-id {:keys [trainset valset config]}]
  (gepa/optimize! ctx {:sheet-id sheet-id
                       :trainset trainset
                       :valset valset
                       :metric-fn metric
                       :config config
                       :inherit-from-previous false
                       :block? true
                       :timeout-ms 30000}))

(defn- proposal-requests [provider]
  (filterv proposal-request? (mapv request-text (sheet/scripted-provider-requests provider))))

(defmacro ^:private with-world [[ctx sheet-id provider] world & body]
  `(let [provider# (register-world! (keyword (str "gepa-tree-" (random-uuid))) ~world)]
     (h/with-async-test-context [~ctx {:context {:llm-provider provider#}}]
       (let [~provider provider#
             ~sheet-id (sheet/build-workflow! ~ctx (target-workflow (str "gepa-tree-target-" (random-uuid))))]
         ~@body))))

(deftest a-workflow-with-no-model-node-is-refused-before-any-event
  (h/with-async-test-context [ctx]
    (let [sheet-id (sheet/build-workflow! ctx
                     (sheet/workflow (str "gepa-tree-no-model-" (random-uuid))
                       (sheet/blackboard {:question :string :answer :string})
                       (sheet/code "plain" :fn "ai.obney.orc.gepa.tree-skeleton-test/plain"
                                   :reads [:question] :writes [:answer])))
          result (optimize! ctx sheet-id {:trainset [(row 1)] :valset [(row 1)]
                                          :config {:max-metric-calls 1}})]
      (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category result)) (pr-str result))
      (is (str/includes? (str (:cognitect.anomalies/message result)) "model") (pr-str result))
      (is (empty? (all-gepa-events ctx)) "no GEPA event was recorded"))))

(defn plain [{:keys [inputs]}]
  {:answer (:question inputs)})

(defn- trace-instruction [ctx run-id node-name]
  (let [entry (first (filter #(= node-name (:node-name %)) (sheet/get-execution-family ctx run-id)))
        trace-id (:tick-id entry)
        stored? #(some? (get-in (h/run-query ctx (h/make-get-trace-query trace-id))
                                [:query/result :trace]))]
    (h/settle-until! stored?)
    (let [trace (get-in (h/run-query ctx (h/make-get-trace-query trace-id)) [:query/result :trace])
          node-trace (first (filter #(= (:node-id entry) (:node-id %)) (:node-traces trace)))]
      (:instruction (:query/result
                     (h/run-query ctx {:query/name :sheet/node-trace-detail
                                       :trace-id trace-id
                                       :trace-instance-id (:trace-instance-id node-trace)}))))))

(deftest seed-only-evaluates-every-validation-example-through-delegated-child-runs
  (with-world [ctx sheet-id provider] {}
    (let [valset (mapv row [1 2 3])
          result (optimize! ctx sheet-id {:trainset valset :valset valset
                                          :config {:max-metric-calls 3}})
          optimization-id (:optimization-id result)
          created (gepa-events ctx optimization-id :gepa/candidate-created)
          scored (gepa-events ctx optimization-id :gepa/candidate-scored)
          completed (gepa-events ctx optimization-id :gepa/optimization-completed)]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (= 1 (count created)))
      (is (= {"answer" "Answer the question. TIMES-1"} (:instructions (first created))))
      (is (= 1 (count scored)))
      (let [event (first scored)]
        (is (= :valset (:scope event)))
        (is (= (:candidate-id (first created)) (:candidate-id event)))
        (is (= 3 (:metric-calls event)))
        (is (= 3 (count (:scores event))))
        (is (every? #(= 0.0 %) (vals (:scores event))))
        (is (= (set (keys (:scores event))) (set (keys (:run-ids event)))))
        (is (not-any? #(contains? event %) [:outputs :feedbacks :feedback :output])
            "the event holds scores and run references, never outputs or feedback")
        (doseq [run-id (vals (:run-ids event))]
          (is (= {:text "Answer the question. TIMES-1" :source :run-map}
                 (trace-instruction ctx run-id "answer"))
              "the delegated child run ran the candidate's instruction from the run map")))
      (is (= 1 (count completed)))
      (is (= (:candidate-id (first created)) (:best-candidate-id (first completed))))
      (is (= (:candidate-id (first created))
             (:candidate-id (gepa/get-best-candidate ctx optimization-id))))
      (is (= {"answer" "Answer the question. TIMES-1"}
             (:instructions (gepa/get-best-candidate ctx optimization-id))))
      (let [progress (:query/result (gepa/get-progress ctx optimization-id))]
        (is (= :completed (:status progress)))
        (is (= 3 (get-in progress [:metric-calls :used])))
        (is (= 3 (get-in progress [:metric-calls :budget])))
        (is (empty? (proposal-requests provider)))))))

(def ^:private improving {:instruction "Answer the question. TIMES-3"})

(deftest the-runtime-option-is-refused-and-nothing-is-recorded
  (with-world [ctx sheet-id provider] {:proposal improving}
    (doseq [extra [{:runtime :tree}
                   {:runtime :processor}
                   {:config {:runtime :tree :max-metric-calls 1}}]]
      (let [result (gepa/optimize! ctx (merge {:sheet-id sheet-id
                                               :trainset [(row 1)] :valset [(row 1)]
                                               :metric-fn metric
                                               :config {:max-metric-calls 1}}
                                              extra))]
        (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category result))
            (pr-str extra))
        (is (str/includes? (str (:cognitect.anomalies/message result)) ":runtime")
            "the refusal names the option")))
    (is (empty? (all-gepa-events ctx)) "no GEPA event was recorded")
    (is (empty? (proposal-requests provider)))))

(deftest an-improving-proposal-is-accepted-evaluated-on-the-valset-and-becomes-best
  (with-world [ctx sheet-id provider] {:proposal improving}
    (let [trainset (mapv row [1 2 3])
          valset (mapv row [4 5 6 7])
          result (optimize! ctx sheet-id {:trainset trainset :valset valset
                                          :config {:max-metric-calls 5
                                                   :reflection-minibatch-size 3}})
          optimization-id (:optimization-id result)
          created (gepa-events ctx optimization-id :gepa/candidate-created)
          started (gepa-events ctx optimization-id :gepa/round-started)
          settled (gepa-events ctx optimization-id :gepa/round-settled)
          scored (gepa-events ctx optimization-id :gepa/candidate-scored)
          [seed child] created]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (= 2 (count created)))
      (is (= [(:candidate-id seed)] (:parent-ids child)))
      (is (= {"answer" "Answer the question. TIMES-3"} (:instructions child)))
      (is (= 1 (count started)))
      (is (= (:candidate-id seed) (:parent-id (first started))))
      (is (= "answer" (:component (first started))))
      (is (= 3 (count (:minibatch (first started)))))
      (is (= 624 (count (get-in (first started) [:random-state :mt]))))
      (is (= [[:valset 4] [:minibatch 3] [:minibatch 3] [:valset 4]]
             (mapv (juxt :scope :metric-calls) scored)))
      (is (= [(:candidate-id seed) (:candidate-id seed) (:candidate-id child) (:candidate-id child)]
             (mapv :candidate-id scored)))
      (is (every? #(= 1.0 %) (vals (:scores (nth scored 3)))))
      (is (= 1 (count settled)))
      (is (= :accepted (:outcome (first settled))))
      (is (= (:candidate-id child) (:child-id (first settled))))
      (is (= 1 (count (proposal-requests provider))))
      (is (= (:candidate-id child) (:candidate-id (gepa/get-best-candidate ctx optimization-id))))
      (is (= {"answer" "Answer the question. TIMES-3"}
             (:instructions (gepa/get-best-candidate ctx optimization-id))))
      (let [progress (:query/result (gepa/get-progress ctx optimization-id))]
        (is (= 14 (get-in progress [:metric-calls :used])))
        (is (= 2 (get-in progress [:candidates :total])))
        (is (= 2 (get-in progress [:candidates :evaluated])))
        (is (= 1 (get-in progress [:frontier :size])))
        (is (= 4 (get-in progress [:frontier :instances-covered])))
        (is (= 1.0 (:best-score progress)))
        (is (= (:candidate-id child) (:best-candidate-id progress)))))))

(deftest a-proposal-step-is-a-reasoning-first-model-node
  (with-world [ctx sheet-id provider] {:proposal improving}
    (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset (mapv row [4 5])
                             :config {:max-metric-calls 3}})
    (let [round-sheet (first (filter #(str/starts-with? (str (:name %)) "gepa-round-")
                                     (sheet/get-sheets-all ctx)))
          propose (first (filter #(= "propose" (:name %))
                                 (sheet/get-nodes-for-sheet ctx (:id round-sheet))))]
      (is (some? propose))
      (is (= :ai (:executor propose)))
      (is (= [:reasoning :new-instruction] (:writes propose)))
      (is (str/includes? (str (:instruction propose)) "write a new instruction")))))

(deftest a-non-improving-proposal-is-rejected-without-a-valset-evaluation
  (with-world [ctx sheet-id provider] {:proposal {:instruction "Answer the question. TIMES-1 again"}}
    (let [result (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset (mapv row [4 5 6 7])
                                          :config {:max-metric-calls 5
                                                   :reflection-minibatch-size 3}})
          optimization-id (:optimization-id result)
          scored (gepa-events ctx optimization-id :gepa/candidate-scored)
          settled (gepa-events ctx optimization-id :gepa/round-settled)
          created (gepa-events ctx optimization-id :gepa/candidate-created)]
      (is (= :completed (:status result)))
      (is (= [[:valset 4] [:minibatch 3] [:minibatch 3]] (mapv (juxt :scope :metric-calls) scored)))
      (is (= [:rejected] (mapv :outcome settled)))
      (is (= 2 (count created)))
      (is (= (:candidate-id (first created))
             (:candidate-id (gepa/get-best-candidate ctx optimization-id)))
          "the seed stays best"))))

(deftest a-perfect-parent-skips-the-round-without-a-proposal-request
  (with-world [ctx sheet-id provider] {:proposal improving}
    (let [seed-workflow (sheet/build-workflow! ctx
                          (sheet/workflow (str "gepa-tree-perfect-" (random-uuid))
                            (sheet/blackboard {:question :string :answer :string})
                            (sheet/llm "answer" :instruction "Answer the question. TIMES-3"
                                       :reads [:question] :writes [:answer])))
          result (optimize! ctx seed-workflow {:trainset (mapv row [1 2 3]) :valset (mapv row [4 5 6 7])
                                               :config {:max-metric-calls 5
                                                        :reflection-minibatch-size 3}})
          optimization-id (:optimization-id result)
          settled (gepa-events ctx optimization-id :gepa/round-settled)]
      (is (= :completed (:status result)))
      (is (= [:skipped] (mapv :outcome settled)))
      (is (true? (:perfect? (first settled))))
      (is (false? (:reached-reflection? (first settled))))
      (is (empty? (proposal-requests provider)) "no proposal request was made")
      (is (= 1 (count (gepa-events ctx optimization-id :gepa/candidate-created))))
      (is (= [[:valset 4] [:minibatch 3]]
             (mapv (juxt :scope :metric-calls)
                   (gepa-events ctx optimization-id :gepa/candidate-scored)))))))

(deftest a-failed-proposal-skips-the-round-and-the-run-continues
  (with-world [ctx sheet-id provider] {:proposal {:mode :throw}}
    (let [result (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset (mapv row [4 5 6 7])
                                          :config {:max-metric-calls 8
                                                   :reflection-minibatch-size 3}})
          optimization-id (:optimization-id result)
          started (gepa-events ctx optimization-id :gepa/round-started)
          settled (gepa-events ctx optimization-id :gepa/round-settled)]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (= [0 1] (mapv :round-index started)))
      (is (= [:skipped :skipped] (mapv :outcome settled)))
      (is (= [true true] (mapv :reached-reflection? settled)))
      (is (every? nil? (map :child-id settled)))
      (is (= 1 (count (gepa-events ctx optimization-id :gepa/candidate-created))))
      (is (<= 2 (count (proposal-requests provider))))
      (is (= 10 (get-in (:query/result (gepa/get-progress ctx optimization-id))
                        [:metric-calls :used]))))))

(deftest the-budget-is-a-stopping-rule-checked-before-each-round
  (testing "a round that starts finishes even when it passes the budget"
    (with-world [ctx sheet-id provider] {:proposal {:instruction "Answer the question. TIMES-1 again"}}
      (let [result (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset (mapv row [4 5 6 7])
                                            :config {:max-metric-calls 7
                                                     :reflection-minibatch-size 3}})
            optimization-id (:optimization-id result)]
        (is (= :completed (:status result)))
        (is (= 1 (count (gepa-events ctx optimization-id :gepa/round-started))))
        (is (= 1 (count (gepa-events ctx optimization-id :gepa/round-settled))))
        (is (= 10 (get-in (:query/result (gepa/get-progress ctx optimization-id))
                          [:metric-calls :used]))
            "the count passes the budget of 7 by the one round that had started")
        (is (= 1 (count (gepa-events ctx optimization-id :gepa/optimization-completed)))))))
  (testing "no round starts once the budget is reached"
    (with-world [ctx sheet-id provider] {:proposal {:instruction "Answer the question. TIMES-1 again"}}
      (let [result (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset (mapv row [4 5 6 7])
                                            :config {:max-metric-calls 10
                                                     :reflection-minibatch-size 3}})
            optimization-id (:optimization-id result)]
        (is (= :completed (:status result)))
        (is (= 1 (count (gepa-events ctx optimization-id :gepa/round-started)))
            "the second round would start at 10 of 10, so it does not")
        (is (= 10 (get-in (:query/result (gepa/get-progress ctx optimization-id))
                          [:metric-calls :used])))))))

(defn- redeliver! [ctx command]
  (tu/process-command! ctx (merge {:command/timestamp (time/now)} command)))

(deftest recording-the-same-fact-twice-records-it-once
  (with-world [ctx sheet-id provider] {:proposal improving}
    (let [result (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset (mapv row [4 5 6 7])
                                          :config {:max-metric-calls 5
                                                   :reflection-minibatch-size 3}})
          optimization-id (:optimization-id result)
          count-of #(count (gepa-events ctx optimization-id %))
          before (into {} (map (juxt identity count-of))
                       [:gepa/round-started :gepa/round-settled :gepa/candidate-scored
                        :gepa/candidate-created :gepa/optimization-completed])
          [round] (gepa-events ctx optimization-id :gepa/round-started)
          [settled] (gepa-events ctx optimization-id :gepa/round-settled)
          [_ child-scores] (gepa-events ctx optimization-id :gepa/candidate-scored)
          [_ child] (gepa-events ctx optimization-id :gepa/candidate-created)
          replies [(redeliver! ctx (-> round
                                       (select-keys [:optimization-id :round-index :parent-id :component
                                                     :minibatch :random-state])
                                       (assoc :command/id (random-uuid)
                                              :command/name :gepa/start-tree-round)))
                   (redeliver! ctx (-> child-scores
                                       (select-keys [:optimization-id :candidate-id :scope :round-index
                                                     :scores :run-ids :fingerprints :metric-calls])
                                       (assoc :command/id (random-uuid)
                                              :command/name :gepa/record-candidate-scores)))
                   (redeliver! ctx (-> settled
                                       (select-keys [:optimization-id :round-index :outcome :parent-id
                                                     :child-id :perfect? :reached-reflection?])
                                       (assoc :command/id (random-uuid)
                                              :command/name :gepa/settle-tree-round)))
                   (redeliver! ctx {:command/id (random-uuid)
                                    :command/name :gepa/create-candidate
                                    :optimization-id optimization-id
                                    :candidate-id (:candidate-id child)
                                    :instructions (:instructions child)
                                    :parent-ids (:parent-ids child)
                                    :mutation-reason (:mutation-reason child)})
                   (redeliver! ctx {:command/id (random-uuid)
                                    :command/name :gepa/complete-tree-optimization
                                    :optimization-id optimization-id})]]
      (is (every? #(nil? (:cognitect.anomalies/category %)) replies) (pr-str replies))
      (is (every? #(true? (get-in % [:command/result :reused?])) replies)
          "each command reports that its fact was already recorded")
      (is (= before (into {} (map (juxt identity count-of)) (keys before)))
          "re-dispatching the same facts recorded nothing twice"))))

(deftest candidates-tied-on-an-example-all-stay-on-the-frontier
  (with-world [ctx sheet-id provider] {:proposal improving}
    (let [tied {"question" "0" "answer" "0"}
          valset [tied (row 4) (row 5) (row 6)]
          result (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset valset
                                          :config {:max-metric-calls 5
                                                   :reflection-minibatch-size 3}})
          optimization-id (:optimization-id result)
          [seed child] (gepa-events ctx optimization-id :gepa/candidate-created)
          frontier (:query/result (gepa/get-pareto-frontier ctx optimization-id))
          best-at (:best-at frontier)
          selection-frontier (logic/tree-frontier-view (rm/get-tree-state ctx optimization-id))]
      (is (= :completed (:status result)))
      (is (= #{(:candidate-id seed) (:candidate-id child)}
             (get-in selection-frontier [:best-at 0]))
          "the tied example's entry in the frontier parent selection draws from holds both candidates")
      (is (= #{(:candidate-id child)} (get-in selection-frontier [:best-at 1])))
      (is (= #{(:candidate-id child)} (get best-at 0))
          "the public frontier holds the non-dominated candidates only; the child dominates the seed")
      (is (= #{(:candidate-id child)} (get best-at 1))))))

(deftest a-candidate-on-the-frontier-only-through-ties-stays-there
  (with-world [ctx sheet-id provider] {:proposal improving}
    (let [valset [{"question" "0" "answer" "0"} {"question" "0" "answer" "0" "id" "b"}]
          result (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset valset
                                          :config {:max-metric-calls 3
                                                   :reflection-minibatch-size 3}})
          optimization-id (:optimization-id result)
          [seed child] (gepa-events ctx optimization-id :gepa/candidate-created)
          frontier (:query/result (gepa/get-pareto-frontier ctx optimization-id))
          progress (:query/result (gepa/get-progress ctx optimization-id))]
      (is (= 2 (count (gepa-events ctx optimization-id :gepa/candidate-created))))
      (is (= 2 (:frontier-size frontier)))
      (is (every? #(= #{(:candidate-id seed) (:candidate-id child)} %) (vals (:best-at frontier))))
      (is (= 2 (get-in progress [:frontier :size]))))))

(defn- command! [ctx command]
  (tu/process-command! ctx (merge {:command/id (random-uuid) :command/timestamp (time/now)} command)))

(deftest a-run-has-at-most-one-undecided-round
  (h/with-async-test-context [ctx]
    (let [optimization-id (random-uuid)
          candidate-id (random-uuid)
          random-state {:mt (vec (repeat 624 1)) :index 624}
          round (fn [index] {:command/name :gepa/start-tree-round
                             :optimization-id optimization-id :round-index index
                             :parent-id candidate-id :component "answer"
                             :minibatch [{:index 0 :fingerprint "f"}] :random-state random-state})]
      (command! ctx {:command/name :gepa/start-optimization :optimization-id optimization-id
                     :sheet-id (random-uuid) :trainset [(row 1)] :valset [(row 1)]
                     :config {:max-metric-calls 10}})
      (command! ctx {:command/name :gepa/create-candidate :optimization-id optimization-id
                     :candidate-id candidate-id :instructions {"answer" "x"}
                     :parent-ids [nil] :mutation-reason nil})
      (is (nil? (:cognitect.anomalies/category (command! ctx (round 0)))))
      (let [refused (command! ctx (round 1))]
        (is (= :cognitect.anomalies/conflict (:cognitect.anomalies/category refused)) (pr-str refused))
        (is (str/includes? (str (:cognitect.anomalies/message refused)) "undecided")))
      (is (nil? (:cognitect.anomalies/category
                 (command! ctx {:command/name :gepa/settle-tree-round :optimization-id optimization-id
                                :round-index 0 :outcome :skipped :parent-id candidate-id
                                :perfect? true :reached-reflection? false}))))
      (is (nil? (:cognitect.anomalies/category (command! ctx (round 1))))
          "once round 0 is decided, round 1 may start"))))

(deftest a-round-with-no-reflective-examples-is-not-worth-proposing
  (let [plan (logic/reflection-plan {:trainset [] :results [] :config {}})]
    (is (false? (:worth-proposing? plan)))
    (is (false? (:perfect? plan)))))

(defn- run-probe-workflows! [ctx]
  (let [child-id (sheet/build-workflow! ctx
                   (sheet/workflow (str "probe-child-" (random-uuid))
                     (sheet/blackboard {:item [:map [:index :int]]
                                        :square [:int {:description "the item's index squared"}]})
                     (sheet/code "square" :fn "ai.obney.orc.gepa.tree-skeleton-test/probe-square"
                                 :reads [:item] :writes [:square])))
        parent-id (sheet/build-workflow! ctx
                    (sheet/workflow (str "probe-parent-" (random-uuid))
                      (sheet/blackboard
                        {:items [:vector [:map [:index :int]]]
                         :item [:map [:index :int]]
                         :square [:int {:description "the item's index squared"}]
                         :results [:vector [:map [:index :int]
                                            [:square {:optional true} :int]
                                            [:__status {:optional true} [:= :failure]]
                                            [:__error {:optional true} :string]]]})
                      (sheet/map-each "probe" :from :items :as :item :into :results
                                      :parallel 4 :preserve-failures? true
                        (sheet/delegate "square-one" :target-sheet-id child-id
                                        :reads [:item] :writes [:square]))))]
    (sheet/execute ctx parent-id {:items (mapv (fn [i] {:index i}) (range 8))} :timeout-ms 30000)))

(defn probe-square [{:keys [inputs]}]
  (let [index (get-in inputs [:item :index])]
    (when (= 5 index)
      (throw (ex-info "induced failure for item 5" {})))
    {:square (* index index)}))

(deftest map-each-with-a-delegate-leaf-keeps-every-result-with-its-own-item-under-parallel-four
  (h/with-async-test-context [ctx]
    (let [result (run-probe-workflows! ctx)
          results (get-in result [:outputs :results])]
      (is (= :partial (:status result)) (pr-str (select-keys result [:status :error])))
      (is (= 8 (count results)) "the results stay positional, one slot per item")
      (is (= (range 8) (map :index results)) "every slot holds its own item")
      (doseq [{:keys [index square] :as slot} (remove #(= 5 (:index %)) results)]
        (is (= (* index index) square) (str "item " index " holds its own square"))
        (is (not (contains? slot :__status))))
      (let [failed (nth results 5)]
        (is (= :failure (:__status failed)))
        (is (str/includes? (str (:__error failed)) "induced failure for item 5"))
        (is (not (contains? failed :square)) "no value from another item bleeds into the failed slot")))))

(deftest a-failed-example-fails-the-evaluation-and-never-becomes-a-zero
  (with-world [ctx sheet-id provider] {:failing-question 4}
    (let [valset (mapv row [1 2 3 4 5 6])
          result (optimize! ctx sheet-id {:trainset valset :valset valset
                                          :config {:max-metric-calls 6}})
          optimization-id (:optimization-id result)]
      (is (= :failed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (str/includes? (str (:error result)) "3") "the message names the failed example's index")
      (is (empty? (gepa-events ctx optimization-id :gepa/candidate-scored))
          "no partial or zero score was recorded")
      (is (empty? (gepa-events ctx optimization-id :gepa/optimization-completed)))
      (let [partial-completion (first (filter #(and (= :sheet/node-execution-completed (:event/type %))
                                                    (= :partial (:status %))
                                                    (:partial-summary %))
                                              (h/read-all-events ctx)))]
        (is (= [3] (get-in partial-completion [:partial-summary :failure-indices])))))))

(deftest every-grade-stays-attributed-to-its-own-example-under-parallel-evaluation
  (with-world [ctx sheet-id provider] {}
    (let [valset (mapv row [1 2 3 4 5 6 7 8])
          valset (mapv (fn [r] (if (even? (parse-long (get r "question")))
                                 (assoc r "answer" (get r "question"))
                                 r))
                       valset)
          result (optimize! ctx sheet-id {:trainset valset :valset valset
                                          :config {:max-metric-calls 8}})
          [event] (gepa-events ctx (:optimization-id result) :gepa/candidate-scored)
          by-question (into {} (map (fn [[index run-id]]
                                      (let [entry (first (filter #(and (= "answer" (:node-name %))
                                                                       (= :success (:status %)))
                                                                 (sheet/get-execution-family ctx run-id)))
                                            question (get-in entry [:inputs :question])]
                                        [question (get-in event [:scores index])]))
                                    (:run-ids event)))]
      (is (= :completed (:status result)))
      (is (= 8 (count by-question)))
      (is (= {"1" 0.0 "2" 1.0 "3" 0.0 "4" 1.0 "5" 0.0 "6" 1.0 "7" 0.0 "8" 1.0} by-question)
          "each run's score is the score of the example that run evaluated"))))


(deftest a-run-draws-its-first-round-from-the-seeded-stream-as-the-library-does
  (with-world [ctx sheet-id provider] {:proposal improving}
    (let [trainset (mapv row [1 2 3 4 5 6 7])
          valset (mapv row [8 9 10 11])
          result (optimize! ctx sheet-id {:trainset trainset :valset valset
                                          :config {:max-metric-calls 30
                                                   :reflection-minibatch-size 3
                                                   :seed 5}})
          started (gepa-events ctx (:optimization-id result) :gepa/round-started)
          [_ after-parent] (logic/py-random-randbelow (logic/py-random-seed 5) 4)
          expected (logic/next-minibatch {:rng after-parent :sampler nil :trainset-size 7
                                          :minibatch-size 3 :iteration 0})]
      (is (>= (count started) 2))
      (is (= (:ids expected) (mapv :index (:minibatch (first started)))))
      (is (= (:rng expected) (:random-state (first started))))
      (is (= (:sampler expected) (:sampler (first started))))
      (is (= 9 (count (get-in (first started) [:sampler :shuffled]))))
      (is (= (map :random-state (butlast started))
             (distinct (map :random-state (butlast started))))
          "the stream advances in every round"))))

(deftest identical-validation-rows-are-scored-and-kept-on-the-frontier-by-dataset-index
  (with-world [ctx sheet-id provider] {}
    (let [valset [(row 1) (row 2) (row 1) (row 1)]
          result (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset valset
                                          :config {:max-metric-calls 4}})
          [event] (gepa-events ctx (:optimization-id result) :gepa/candidate-scored)
          frontier (:query/result (gepa/get-pareto-frontier ctx (:optimization-id result)))]
      (is (= :completed (:status result)))
      (is (= #{0 1 2 3} (set (keys (:scores event)))) "one score per dataset index")
      (is (= #{0 1 2 3} (set (keys (:run-ids event)))))
      (is (= (logic/example-fingerprint (row 1)) (get (:fingerprints event) 0) (get (:fingerprints event) 2)))
      (is (not= (get (:fingerprints event) 0) (get (:fingerprints event) 1)))
      (is (= #{0 1 2 3} (set (keys (:best-at frontier)))))
      (is (= 4 (get-in (:query/result (gepa/get-progress ctx (:optimization-id result)))
                       [:frontier :instances-covered]))))))

(deftest a-zero-budget-evaluates-the-seed-and-starts-no-round
  (with-world [ctx sheet-id provider] {:proposal improving}
    (let [valset (mapv row [1 2 3])
          result (optimize! ctx sheet-id {:trainset valset :valset valset
                                          :config {:max-metric-calls 0}})
          optimization-id (:optimization-id result)]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (= 1 (count (gepa-events ctx optimization-id :gepa/candidate-created))))
      (is (= [:valset] (mapv :scope (gepa-events ctx optimization-id :gepa/candidate-scored))))
      (is (empty? (gepa-events ctx optimization-id :gepa/round-started)))
      (is (empty? (proposal-requests provider))))))

(deftest a-negative-budget-or-a-non-positive-minibatch-size-is-refused-before-any-event
  (with-world [ctx sheet-id provider] {:proposal improving}
    (doseq [[setting config] [["max-metric-calls" {:max-metric-calls -3}]
                              ["reflection-minibatch-size" {:max-metric-calls 5 :reflection-minibatch-size 0}]
                              ["reflection-minibatch-size" {:max-metric-calls 5 :reflection-minibatch-size -2}]]]
      (let [result (gepa/optimize! ctx {:sheet-id sheet-id
                                        :trainset [(row 1)] :valset [(row 1)]
                                        :metric-fn metric :config config
                                        :inherit-from-previous false})]
        (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category result))
            (pr-str config result))
        (is (str/includes? (str (:cognitect.anomalies/message result)) setting)
            (str "the refusal names " setting ": " (pr-str result)))))
    (is (empty? (all-gepa-events ctx)) "no GEPA event was recorded")
    (is (empty? (proposal-requests provider)))))

(deftest acceptance-sums-the-way-python-does
  (testing "parent 0.3 0.3 0.0 against child 0.1 0.2 0.3: both sums are exactly 0.6 in CPython 3.12"
    (is (not (logic/strictly-improves? [0.3 0.3 0.0] [0.1 0.2 0.3])))
    (is (not (logic/strictly-improves? [0.3 0.0 0.3] [0.3 0.1 0.2])))
    (is (not (logic/strictly-improves? [0.0 0.3 0.3] [0.2 0.1 0.3]))))
  (testing "a real improvement and a real loss still decide"
    (is (logic/strictly-improves? [0.3 0.3 0.0] [0.1 0.2 0.4]))
    (is (not (logic/strictly-improves? [0.3 0.3 0.1] [0.1 0.2 0.3])))))

(defn- python-tie-metric
  "Parent scores 0.3 0.3 0.0 and the child 0.1 0.2 0.3 on questions 1 2 3."
  [input output]
  (let [question (parse-long (get input "question"))
        actual (parse-long (str (or (:answer output) (get output "answer"))))
        child? (= actual (* 3 question))]
    {:score (get-in {1 [0.3 0.1] 2 [0.3 0.2] 3 [0.0 0.3]} [question (if child? 1 0)])
     :feedback (str "expected " (get input "answer") " but the assistant said " actual)}))

(deftest a-child-whose-python-sum-ties-the-parents-is-rejected-in-a-run
  (with-world [ctx sheet-id provider] {:proposal improving}
    (let [rows (mapv row [1 2 3])
          result (gepa/optimize! ctx {:sheet-id sheet-id :trainset rows :valset rows
                                      :metric-fn python-tie-metric
                                      :config {:max-metric-calls 8 :reflection-minibatch-size 3}
                                      :inherit-from-previous false :block? true :timeout-ms 30000})
          optimization-id (:optimization-id result)
          minibatch (filterv #(= :minibatch (:scope %))
                             (gepa-events ctx optimization-id :gepa/candidate-scored))
          settled (gepa-events ctx optimization-id :gepa/round-settled)]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (= #{[0.3 0.3 0.0] [0.3 0.2 0.1]}
             (into #{} (map #(vec (sort > (vals (:scores %))))) minibatch))
          "the scripted scores reached the round")
      (is (= [:rejected] (mapv :outcome settled)) (pr-str settled)))))

(deftest progress-counts-the-non-dominated-candidates-like-the-public-frontier
  (with-world [ctx sheet-id provider] {:proposal improving}
    (let [tied {"question" "0" "answer" "0"}
          result (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset [tied (row 4) (row 5) (row 6)]
                                          :config {:max-metric-calls 5 :reflection-minibatch-size 3}})
          optimization-id (:optimization-id result)
          frontier (:query/result (gepa/get-pareto-frontier ctx optimization-id))
          progress (:query/result (gepa/get-progress ctx optimization-id))]
      (is (= :completed (:status result)))
      (is (= 2 (count (gepa-events ctx optimization-id :gepa/candidate-created)))
          "the seed ties the child on one example and is dominated by it")
      (is (= 1 (:frontier-size frontier)))
      (is (= (:frontier-size frontier) (get-in progress [:frontier :size])))
      (is (= 4 (get-in progress [:frontier :instances-covered]))))))

(deftest a-write-that-races-a-terminal-outcome-is-refused-and-records-nothing
  (with-world [ctx sheet-id provider] {:proposal improving}
    (let [result (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset (mapv row [4 5 6 7])
                                          :config {:max-metric-calls 5 :reflection-minibatch-size 3}})
          optimization-id (:optimization-id result)
          [seed] (gepa-events ctx optimization-id :gepa/candidate-created)
          [seed-scores] (gepa-events ctx optimization-id :gepa/candidate-scored)
          [round] (gepa-events ctx optimization-id :gepa/round-started)
          [call] (gepa-events ctx optimization-id :gepa/proposer-call-completed)
          fresh-candidate (random-uuid)
          commands [{:command/name :gepa/create-candidate :optimization-id optimization-id
                     :candidate-id fresh-candidate :instructions {"answer" "late"}
                     :parent-ids [(:candidate-id seed)] :mutation-reason "late"}
                    (-> seed-scores
                        (select-keys [:optimization-id :candidate-id :scores :run-ids :fingerprints
                                      :metric-calls])
                        (assoc :command/name :gepa/record-candidate-scores
                               :scope :minibatch :round-index 99))
                    (-> round
                        (select-keys [:optimization-id :parent-id :component :minibatch :random-state])
                        (assoc :command/name :gepa/start-tree-round :round-index 99))
                    (-> call
                        (select-keys [:optimization-id :parent-candidate-id :component :provider
                                      :model :usage :response :response-sha256])
                        (assoc :command/name :gepa/record-proposer-call :call-id (random-uuid)))]
          count-events #(count (all-gepa-events ctx))
          before (count-events)
          stale (assoc (rm/get-tree-state ctx optimization-id) :status :running)]
      (is (= :completed (:status result)))
      (testing "a write the run's own read sees as terminal is refused"
        (doseq [command commands]
          (is (= :cognitect.anomalies/conflict
                 (:cognitect.anomalies/category (command! ctx command)))
              (pr-str (:command/name command))))
        (is (= before (count-events))))
      (testing "a write that read the run before it became terminal is refused when it commits"
        (with-redefs [rm/get-tree-state (fn [_ _] stale)]
          (doseq [command commands]
            (is (= :cognitect.anomalies/conflict
                   (:cognitect.anomalies/category (command! ctx command)))
                (pr-str (:command/name command)))))
        (is (= before (count-events)) "nothing was recorded")))))

(deftest a-proposal-records-the-run-that-holds-its-prompt-and-reply
  (with-world [ctx sheet-id provider] {:proposal improving}
    (let [reads (atom [])
          caller (Thread/currentThread)
          read! es/read
          observe! (fn [store q]
                     (when (= caller (Thread/currentThread)) (swap! reads conj q))
                     (read! store q))
          result (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset (mapv row [4 5 6 7])
                                          :config {:max-metric-calls 5 :reflection-minibatch-size 3}})
          [call] (gepa-events ctx (:optimization-id result) :gepa/proposer-call-completed)
          model-calls (filterv #(and (= :sheet/node-execution-completed (:event/type %))
                                     (= (:proposal-tick-id call) (:tick-id %))
                                     (= (:proposal-node-id call) (:node-id %)))
                               (h/read-all-events ctx))]
      (is (= :completed (:status result)))
      (is (some? call))
      (is (uuid? (:proposal-tick-id call)))
      (is (uuid? (:proposal-node-id call)))
      (is (seq model-calls) "the reference names a recorded model call of the proposal step")
      (is (every? #(= (:model call) (:model %)) model-calls))
      (with-redefs [es/read observe!]
        (is (:gepa-proposed?
             (processors/tree-mark-proposed
              (assoc ctx :tick-id (:proposal-tick-id call)
                     :inputs {:gepa-optimization-id (:optimization-id result)
                              :gepa-round-index 0 :new-instruction (:response call)})))))
      (let [provenance-reads (filter #(= #{:sheet/node-execution-completed} (:types %)) @reads)]
        (is (some #(= #{[:tick (:proposal-tick-id call)]} (:tags %)) provenance-reads))
        (is (every? #(seq (:tags %)) provenance-reads)))
      (let [retry (assoc (select-keys call [:optimization-id :parent-candidate-id :component :call-id
                                            :provider :model :usage :response :response-sha256])
                         :command/name :gepa/record-proposer-call)]
        (is (get-in (command! ctx retry) [:command/result :reused?]))
        (reset! reads [])
        (with-redefs [es/read observe!]
          (is (get-in (command! ctx retry) [:command/result :reused?])))
        (is (not-any? #(and (= #{:gepa/proposer-call-completed} (:types %))
                            (not (:after %)) (not (:tags %))) @reads)))
      (reset! reads [])
      (with-redefs [es/read observe!]
        (is (= [] (commands/recover-in-progress! ctx))))
      (is (not-any? #(contains? (:tags %) [:optimization (:optimization-id result)]) @reads)
          "Recovery needs no detail of a finished optimization")
      (is (not (contains? call :prompt)) "no stand-in prompt is recorded")
      (is (not (contains? call :prompt-sha256))))))

(deftest a-proposal-whose-model-call-left-no-record-fails-its-round-with-a-reason
  (with-world [ctx sheet-id provider] {:proposal improving}
    (with-redefs-fn {#'processors/trace-model-provenance (fn [_ _] nil)}
      (fn []
      (let [result (optimize! ctx sheet-id {:trainset (mapv row [1 2 3]) :valset (mapv row [4 5 6 7])
                                            :config {:max-metric-calls 8 :reflection-minibatch-size 3}})
            optimization-id (:optimization-id result)
            reasons (filterv #(str/includes? (pr-str %) "left no record of its model")
                             (h/read-all-events ctx))]
        (is (= :completed (:status result)))
        (is (every? #(= :skipped %) (map :outcome (gepa-events ctx optimization-id :gepa/round-settled))))
        (is (seq (gepa-events ctx optimization-id :gepa/round-settled)))
        (is (empty? (gepa-events ctx optimization-id :gepa/proposer-call-completed)))
        (is (seq reasons) "the failed step's record carries the reason")
        (is (some #(and (str/includes? (pr-str %) (str optimization-id))
                        (str/includes? (pr-str %) "round 0"))
                  reasons)
            "the reason names the optimization and the round"))))))

(deftest an-earlier-proposer-event-with-a-prompt-stays-valid
  (let [event {:optimization-id (random-uuid) :parent-candidate-id (random-uuid) :component "answer"
               :call-id (random-uuid) :provider :scripted :model "m"
               :usage {:prompt-tokens 1 :completion-tokens 1 :total-tokens 2}
               :prompt "p" :response "r" :prompt-sha256 (logic/sha256-string "p")
               :response-sha256 (logic/sha256-string "r") :completed-at (time/now)}]
    (is (m/validate :gepa/proposer-call-completed event))
    (is (m/validate :gepa/proposer-call-completed
                    (-> event (dissoc :prompt :prompt-sha256)
                        (assoc :proposal-tick-id (random-uuid) :proposal-node-id (random-uuid)))))))

(deftest retrying-a-recorded-proposal-keeps-the-same-tenant-position
  (h/with-test-context [ctx]
    (let [run (random-uuid)
          id (random-uuid)
          call {:command/name :gepa/record-proposer-call
                :optimization-id run :parent-candidate-id (random-uuid) :component "answer"
                :provider :scripted :model "fixture" :call-id id
                :usage {:prompt-tokens 4 :completion-tokens 3 :total-tokens 7}
                :response "recorded" :response-sha256 (logic/sha256-string "recorded")
                :proposal-tick-id (random-uuid) :proposal-node-id (random-uuid)}
          position #(es/head (:event-store ctx) (:tenant-id ctx))]
      (is (= run (get-in (command! ctx {:command/name :gepa/start-optimization
                                        :optimization-id run :sheet-id (random-uuid)
                                        :trainset [(row 1)] :valset [(row 1)]
                                        :config {:max-metric-calls 10}})
                         [:command/result :optimization-id])))
      (is (= {:call-id id} (:command/result (command! ctx call))))
      (let [before (position)]
        (is (some? before))
        (is (= {:call-id id :reused? true} (:command/result (command! ctx call))))
        (is (= before (position)))
        (is (= 7 (rm/get-reflection-tokens-used ctx run)))))))

(deftest historical-proposal-without-tick-reference-is-reused
  (h/with-test-context [ctx]
    (let [run (random-uuid)
          parent (random-uuid)
          call {:optimization-id run :parent-candidate-id parent :component "legacy"
                :provider :scripted :model "fixture" :call-id (random-uuid)
                :usage {:prompt-tokens 4 :completion-tokens 3 :total-tokens 7}
                :prompt "old" :response "recorded" :prompt-sha256 "prompt" :response-sha256 "response"}
          legacy (es/->event {:type :gepa/proposer-call-completed
                              :tags #{[:optimization run] [:parent parent]}
                              :body (assoc call :completed-at (time/now))})
          store (:event-store ctx)
          tenant (:tenant-id ctx)]
      (is (nil? (:cognitect.anomalies/category (es/append store {:tenant-id tenant :events [legacy]}))))
      (let [before (es/head store tenant)
            retry (command! ctx (assoc call :command/name :gepa/record-proposer-call))]
        (is (some? before))
        (is (= (:call-id call) (get-in retry [:command/result :call-id])))
        (is (true? (get-in retry [:command/result :reused?])))
        (is (= before (es/head store tenant)))
        (is (= [] (mapv :event/type (es/read store {:tenant-id tenant :after before})))
            "A retry adds neither another proposal nor an empty transaction")
        (is (= 7 (rm/get-reflection-tokens-used ctx run)))))))
