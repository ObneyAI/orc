(ns ai.obney.orc.ontology.consolidation-inputs-representable-test
  "Consolidation inputs that failed before the model answered. A fact sent to
   the reflection must be a durable value (a vector, never a lazy seq) and one
   the model call's own lossless input identity can carry (no map keyed by a
   vector). Runs go through `consolidate!` with the scripted provider."
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.core.logic :as orc-logic]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]))

(defn- create-context [overrides]
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/cir-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"}))
        base-ctx (merge {:event-store event-store :cache cache :tenant-id (random-uuid)
                         :event-pubsub ps
                         :command-registry (cp/global-command-registry)
                         :query-registry (qp/global-query-registry)
                         ::cache-dir cache-dir}
                        overrides)
        processors (reduce-kv (fn [acc n {:keys [handler-fn topics]}]
                                (assoc acc n (tp/start {:event-pubsub ps :topics topics
                                                        :handler-fn handler-fn :context base-ctx})))
                              {} @tp/processor-registry*)]
    (assoc base-ctx :processors processors)))

(defn- stop-context [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [e (:event-store ctx)] (es/stop e))
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f) (doseq [c (.listFiles f)] (.delete c)) (.delete f)))))

(defmacro ^:private with-ctx [[sym provider reply-fn] & body]
  `(let [provider# (keyword (str "cir-" (random-uuid)))
         _# (llm/register-provider! provider# {:provider :scripted :reply-fn ~reply-fn})
         ~sym (create-context {:llm-provider provider#})
         ~provider provider#]
     (try ~@body (finally (stop-context ~sym)))))

(defn- append! [ctx type body]
  (es/append (:event-store ctx)
             {:tenant-id (:tenant-id ctx)
              :events [(es/->event {:type type
                                    :tags (cond-> #{}
                                            (:tick-id body) (conj [:tick (:tick-id body)])
                                            (:source-tick-id body) (conj [:source-tick (:source-tick-id body)])
                                            (:node-id body) (conj [:node (:node-id body)]))
                                    :body body})]}))

(defn- failures [ctx]
  (into [] (es/read (:event-store ctx) {:types #{:living-description/consolidation-failed}
                                        :tenant-id (:tenant-id ctx)})))

(defn- classify! [ctx class-id sheet tick node]
  (cp/process-command
    (assoc ctx :command
           {:command/name :classification/assign-task-class
            :command/id (random-uuid) :command/timestamp (time/now)
            :source-sheet-id sheet :source-tick-id tick :source-node-id node
            :assigned-tree-id class-id :confidence 0.9 :top-candidates []
            :reasoning "inputs fixture" :was-fresh-mint? false})))

(def ^:private empty-claims {:operations []})

(def ^:private body-reply
  {:capabilities ["c"] :strengths [] :weaknesses []
   :representative-uses ["u"] :avoid-when ["a"] :summary "scripted summary"})

(deftest a-tree-class-with-researcher-iterations-reaches-the-model
  (let [class-id (random-uuid)]
    (with-ctx [ctx provider (fn [_] empty-claims)]
      (let [sheet (random-uuid) tick (random-uuid) node (random-uuid)]
        (classify! ctx class-id sheet tick node)
        (doseq [i (range 2)]
          (append! ctx :rlm/researcher-iteration-recorded
                   {:sheet-id sheet :tick-id tick :node-id node
                    :iteration-index i :attempt-ordinal 0
                    :iteration-record {:iteration-index i :attempt-ordinal 0
                                       :status :success :code (str "(def x" i " true)")}
                    :recorded-at "2026-09-10T00:00:00Z"}))
        (processors/consolidate! ctx :tree-class class-id)
        (is (empty? (failures ctx)) "the consolidation did not fail before the model answered")
        (is (seq (llm/scripted-provider-requests provider)) "the reflection reached the model")
        (let [fact (first (:recent-events (processors/gather-learning-evidence ctx :tree-class class-id)))]
          (is (vector? (:researcher-iterations fact)) "iterations are a vector, a durable value"))))))

(defn- by-node-usage [node-id]
  {[{:type :leaf :node-id node-id}] {:prompt-tokens 10 :completion-tokens 5 :total-tokens 15}
   [{:type :map-each :parent (random-uuid) :index 1} {:type :leaf :node-id (random-uuid)}]
   {:prompt-tokens 1 :completion-tokens 2 :total-tokens 3}})

(defn- append-tree-completion!
  "A tree execution completion recorded through the public command, as the
   engine records it."
  ([ctx fingerprint by-node] (append-tree-completion! ctx fingerprint by-node {}))
  ([ctx fingerprint by-node extra]
   (let [r (cp/process-command
             (assoc ctx :command
                    (merge {:command/name :sheet/record-rlm-tree-execution-completion
                            :command/id (random-uuid) :command/timestamp (time/now)
                            :sheet-id (random-uuid) :tick-id (random-uuid) :trajectory []
                            :total-usage {:total-tokens 18 :by-node by-node}
                            :status :success :duration-ms 5 :tree-fingerprint fingerprint
                            :generated-tree [:sequence] :generated-tree-source "[:sequence]"}
                           extra)))]
     (is (not (:cognitect.anomalies/category r)) "the completion was recorded")
     r)))

(defn- reflection-inputs
  "The text the scripted provider received as the reflection's inputs."
  [provider]
  (apply str (map pr-str (llm/scripted-provider-requests provider))))

(deftest a-tree-fingerprint-with-usage-keyed-by-node-paths-reaches-the-model
  (let [fingerprint "fp-bug3" node-id (random-uuid)]
    (with-ctx [ctx provider (fn [_] {:operations []})]
      (append-tree-completion! ctx fingerprint (by-node-usage node-id))
      (processors/consolidate! ctx :tree-fingerprint fingerprint)
      (is (empty? (failures ctx)) "the reflection ran: no input identity failure")
      (is (seq (llm/scripted-provider-requests provider)) "the reflection reached the model")
      (let [text (reflection-inputs provider)]
        (is (str/includes? text (str node-id)) "the usage of the node reached the model")
        (is (str/includes? text "total-tokens") "the usage numbers reached the model")))))

;; ---------------------------------------------------------------------------
;; Every fact type the consolidator sends is representable
;; ---------------------------------------------------------------------------

(def ^:private recent-event-schema
  "The reflection's declared `:recent-events` input."
  @#'logic/recent-event-schema)

(defn- assert-facts-representable!
  "Every fact of the window is a durable value and one the model call's own
   input identity carries (`orc/unrepresentable-input`)."
  [label facts]
  (is (seq facts) (str label ": the window holds facts"))
  (is (nil? (orc/unrepresentable-input [:vector recent-event-schema] (vec facts)))
      (str label ": the model call can carry the facts"))
  (doseq [fact facts]
    (is (nil? (orc-logic/unsupported-durable-type fact))
        (str label ": every fact is a durable value"))))

(defn- complete-node! [ctx node-type body]
  (let [r (cp/process-command
            (assoc ctx :command
                   (merge {:command/name :sheet/complete-node-execution
                           :command/id (random-uuid) :command/timestamp (time/now)
                           :sheet-id (random-uuid) :tick-id (random-uuid) :node-id (random-uuid)
                           :node-type node-type :status :success :duration-ms 100}
                          body)))]
    (is (not (:cognitect.anomalies/category r)) "the node completion was recorded")
    r))

(def ^:private realistic-node-body
  {:inputs {:request "r" ::map-each-index 1 ::map-each-parent (random-uuid)}
   :writes {:answer "a"}
   :usage {:prompt-tokens 3 :completion-tokens 4 :total-tokens 7}
   :raw-response "raw"})

(deftest node-type-facts-are-representable
  (with-ctx [ctx _ (fn [_] body-reply)]
    (complete-node! ctx :cir-type realistic-node-body)
    (complete-node! ctx :cir-type (assoc realistic-node-body :status :failure :error "boom"
                                         :failure-kind :schema-validation-failed))
    (assert-facts-representable!
      "node-type" (:recent-events (processors/gather-learning-evidence ctx :node-type :cir-type)))))

(deftest node-instance-facts-are-representable
  (with-ctx [ctx _ (fn [_] body-reply)]
    (let [sheet (random-uuid) node (random-uuid)]
      (complete-node! ctx :cir-type (assoc realistic-node-body :sheet-id sheet :node-id node))
      (assert-facts-representable!
        "node-instance"
        (:recent-events (processors/gather-learning-evidence ctx :node-instance [sheet node]))))))

(deftest tree-fingerprint-facts-are-representable
  (with-ctx [ctx _ (fn [_] body-reply)]
    (append-tree-completion! ctx "fp-all" (by-node-usage (random-uuid)))
    (append-tree-completion! ctx "fp-all" {} {:status :failure})
    (assert-facts-representable!
      "tree-fingerprint" (:recent-events (processors/gather-learning-evidence ctx :tree-fingerprint "fp-all")))))

(deftest tree-class-facts-are-representable
  (with-ctx [ctx _ (fn [_] empty-claims)]
    (let [class-id (random-uuid) sheet (random-uuid) tick (random-uuid) node (random-uuid)]
      (classify! ctx class-id sheet tick node)
      (append-tree-completion! ctx "fp-class" (by-node-usage node)
                               {:source-sheet-id sheet :source-tick-id tick})
      (cp/process-command
        (assoc ctx :command {:command/name :evaluation/record-judge-score
                             :command/id (random-uuid) :command/timestamp (time/now)
                             :sheet-id sheet :tick-id tick :node-id node :judge-name "quality"
                             :judge-config {} :score 0.9 :feedback "ok" :dimensions []}))
      (append! ctx :rlm/researcher-iteration-recorded
               {:sheet-id sheet :tick-id tick :node-id node :iteration-index 0 :attempt-ordinal 0
                :iteration-record {:iteration-index 0 :attempt-ordinal 0 :status :success :code "(+ 1 2)"}
                :recorded-at "2026-09-10T00:00:00Z"})
      (let [facts (:recent-events (processors/gather-learning-evidence ctx :tree-class class-id))]
        (assert-facts-representable! "tree-class" facts)
        (is (some :execution facts) "the execution is joined")
        (is (some :researcher-iterations facts) "the iterations are joined")
        (is (some #(vector? (get-in % [:execution :total-usage :by-node])) facts)
            "the execution's usage by node is kept, as entries")))))

(deftest workflow-run-facts-are-representable
  (let [sheet (random-uuid) root (random-uuid) child (random-uuid)
        completion (fn [node-id extra]
                     (merge {:event/id (random-uuid) :event/timestamp (time/now)
                             :sheet-id sheet :tick-id (random-uuid) :node-id node-id
                             :node-type :llm :status :success :duration-ms 3
                             :usage {:total-tokens 7} :raw-response "raw"
                             :read-keys [:a] :write-keys [:b]
                             :input-profile {:a {:type :string}} :write-profile {:b {:type :string}}
                             :decision {:chosen :x} :condition-answer true}
                            extra))
        run (logic/workflow-run-fact
              {:sheet-id sheet :tick-id (random-uuid) :root-node-id root
               :completions [(completion root {}) (completion child {:status :failure :error "e"})]
               :node-names {root "root" child "child"} :tracked-delegates {child (random-uuid)}
               :scores [{:judge-name "j" :node-id root :score 0.5 :feedback "f" :dimensions []}]})]
    (assert-facts-representable! "workflow" [run])))

(defn- spaced-keywords
  "Every keyword in `x`, keys and values, whose name holds whitespace."
  [x]
  (cond
    (keyword? x) (when (re-find #"\s" (str (when (namespace x) (str (namespace x) "/")) (name x))) [x])
    (map? x) (mapcat (fn [[k v]] (concat (spaced-keywords k) (spaced-keywords v))) x)
    (coll? x) (mapcat spaced-keywords x)
    :else nil))

(defn- consolidate-reply-in-mode!*
  "Consolidate a target of `target-type` (a node-type target is `target-id`)
   whose model answers `reply`, in the request `mode` (nil: the default).
   Returns every event recorded."
  [mode target-type target-id reply]
  (let [class-id (if (= :tree-class target-type) (random-uuid) target-id)
        provider (keyword (str "cir-" (random-uuid)))
        _ (llm/register-provider! provider {:provider :scripted :reply-fn (fn [_] reply)})
        ctx (create-context (cond-> {:llm-provider provider}
                              mode (assoc :ontology-consolidator-output-mode mode)))]
    (try
      (when (= :tree-class target-type)
        (classify! ctx class-id (random-uuid) (random-uuid) (random-uuid)))
      (when (= :node-type target-type)
        (complete-node! ctx target-id realistic-node-body))
      (processors/consolidate! ctx target-type class-id)
      (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))
      (finally (stop-context ctx)))))

(defn- consolidate-reply-in-mode! [mode reply]
  (consolidate-reply-in-mode!* mode :tree-class nil reply))

(deftest a-model-made-key-with-spaces-never-becomes-a-keyword-in-a-recorded-claim
  (let [reply {:operations [{"operation" "add" "kind" "strength" "content" "good at x"
                             "context guard" "when y" "some other key" 1}]}]
    (doseq [mode [nil :marker :function-calling]]
      (testing (str "request mode " (or mode "default"))
        (let [events (consolidate-reply-in-mode! mode reply)
              recorded (remove #(#{:sheet/execution-value-written :sheet/node-execution-completed
                                   :sheet/node-io-set :sheet/provider-attempt-completed
                                   :sheet/execution-traced} (:event/type %))
                               events)]
          (is (empty? (mapcat spaced-keywords
                              (filter #(#{:living-description/claim-deltas-recorded
                                          :living-description/consolidation-failed
                                          :living-description/promotion-evidence-excluded
                                          :living-description/claim-deltas-refused} (:event/type %))
                                      recorded)))
              "no claim, failure or exclusion record carries a keyword with spaces"))))
    (testing "marker mode: the operation with the spaced key is refused, visibly"
      (let [events (consolidate-reply-in-mode! :marker reply)
            failed (filter #(= :living-description/consolidation-failed (:event/type %)) events)]
        (is (= [:unparseable] (mapv :reason failed)))
        (is (str/includes? (str (:error (first failed))) ":unknown-keys"))
        (is (empty? (filter #(= :living-description/claim-deltas-recorded (:event/type %)) events)))))))

(def ^:private entry-with-model-authored-pattern-fields
  {:trait "mathematical precision via code nodes" :good-when "arithmetic" :confidence 0.9
   :evidence-count 2 :recommended-pattern "always use code nodes"
   :pattern-reads ["task input (raw)"] :pattern-writes ["final answer"]
   :pattern-outputs ["scaled quantities (g)"]})

(defn- body-reply-with [entry]
  (assoc body-reply :strengths [entry] :weaknesses []))

(deftest model-authored-pattern-fields-never-reach-a-stored-body
  (doseq [mode [nil :marker :function-calling]]
    (testing (str "request mode " (or mode "default"))
      (let [events (consolidate-reply-in-mode!* mode :node-type :cir-body
                                                (body-reply-with entry-with-model-authored-pattern-fields))
            updates (filter #(= :living-description/node-type-description-updated (:event/type %)) events)]
        (is (empty? (mapcat spaced-keywords updates))
            "no stored description holds a keyword with spaces")
        (is (empty? (filter #(some #{:pattern-reads :pattern-writes :pattern-outputs}
                                   (mapcat keys (concat (get-in % [:body :strengths])
                                                        (get-in % [:body :weaknesses]))))
                            updates))
            "no stored entry carries a model-authored pattern field")
        (is (= 1 (count (filter #(#{:living-description/node-type-description-updated
                                    :living-description/consolidation-failed} (:event/type %))
                                events)))
            "the answer is stored without the fields, or refused visibly; never silently lost")))))

