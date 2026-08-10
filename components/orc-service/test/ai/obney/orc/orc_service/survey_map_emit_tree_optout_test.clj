(ns ai.obney.orc.orc-service.survey-map-emit-tree-optout-test
  "SURVEY-MAP (B) — structural emit-tree! opt-out for a TERMINAL profiling node.

   Root cause: a terminal repl-researcher (`:rlm {:recursive? false}`) does NOT
   block emit-tree!; terminal only skips the recursive RETURN. Gemini (marker
   parsing) can DISOBEY the advisory 'do not emit-tree!' prompt, emit a Phase-2
   tree, and a model-authored leaf then runs map ops on a profile value the model
   stringified into JSON/EDN text → String cannot be cast to Associative.

   Fix under test: a node opts OUT via `:rlm {:allow-emit-tree? false}`. A
   Phase-1 emit-tree! is then a HARD iteration error that RE-PROMPTS — NEVER a
   Phase-2 execute-tree dispatch. The opt-out DEFAULTS to allow: a node WITHOUT
   it (or a recursive RLM node) STILL dispatches (backward-compat).

   Harness mirrors ce6c-dispatch-guard-test: mock provider (iteration-code
   injector), real Grain (in-memory store), Phase-2 dispatch observed by
   sub-LLM call count AND event-store read-back."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.orc-service.core.executor :as executor]
            [ai.obney.orc.orc-service.core.todo-processors]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as lmdb-store]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]))

(defn- create-test-context []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/survey-map-optout-test-" (random-uuid))
        cache (lmdb-store/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"}))
        tenant-id (random-uuid)
        base-ctx {:event-store event-store
                  :cache cache
                  :tenant-id tenant-id
                  :llm-provider :openrouter
                  :event-pubsub ps
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  ::cache-dir cache-dir}
        processors (reduce-kv
                    (fn [acc proc-name {:keys [handler-fn topics]}]
                      (assoc acc proc-name
                             (tp/start {:event-pubsub ps
                                        :topics topics
                                        :handler-fn handler-fn
                                        :context base-ctx})))
                    {}
                    @tp/processor-registry*)]
    (assoc base-ctx :processors processors)))

(defn- stop-test-context [ctx]
  (doseq [[_ processor] (:processors ctx)] (tp/stop processor))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [cache (:cache ctx)] (lmdb-store/stop cache))
  (when-let [event-store (:event-store ctx)] (es/stop event-store))
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f)
        (doseq [child (.listFiles f)] (.delete child))
        (.delete f)))))

(defmacro with-test-ctx [[ctx-sym] & body]
  `(let [~ctx-sym (create-test-context)]
     (try ~@body
          (finally (stop-test-context ~ctx-sym)))))

(defn- phase1-module? [module]
  (boolean (some #(= :code (:name %)) (:outputs module))))

(defn- events-of-type [ctx event-type]
  (->> (es/read (:event-store ctx)
                {:tenant-id (:tenant-id ctx) :types #{event-type}})
       (into [])))

(def ^:private emit-tree-code
  "(emit-tree!
     [:sequence
       [:llm {:instruction \"summarize\" :reads [:document] :writes [:summary]}]
       [:final {:keys [:summary]}]])")

(def ^:private blackboard
  {:document {:key :document :schema :string :value "doc text" :version 1}
   :summary {:key :summary :schema :string :value nil :version 0}})

;; The re-prompt text the opt-out branch surfaces (distinctive phrase).
(def ^:private optout-marker "does NOT build behavior trees")

(deftest optout-node-emit-tree-does-not-dispatch-reprompts-instead
  (testing "a TERMINAL node with :allow-emit-tree? false whose Phase-1 sets
            :generated-tree does NOT dispatch Phase 2 — a re-prompt iteration
            error surfaces, and a later final! terminates cleanly"
    (with-test-ctx [ctx]
      (let [outer-call-count (atom 0)
            phase2-call-count (atom 0)]
        (with-redefs [llm/predict
                      (fn [_provider module _inputs _opts]
                        (if (phase1-module? module)
                          (let [n (swap! outer-call-count inc)]
                            (if (= 1 n)
                              {:outputs {:code emit-tree-code}
                               :usage {:prompt_tokens 50 :completion_tokens 25 :total_tokens 75}}
                              {:outputs {:code "(final! {:summary \"profiled directly\"})"}
                               :usage {:prompt_tokens 60 :completion_tokens 30 :total_tokens 90}}))
                          (do (swap! phase2-call-count inc)
                              {:outputs {:summary "tree-produced"}
                               :usage {:prompt_tokens 10 :completion_tokens 5 :total_tokens 15}})))]
          (let [node {:type :repl-researcher
                      :instruction "Profile the source"
                      :reads [:document]
                      :writes [:summary]
                      :rlm {:recursive? false :allow-emit-tree? false}
                      :max-iterations 4}
                result (executor/execute-repl-researcher-rlm node blackboard :openrouter ctx)]
            (is (= :success (:status result))
                (str "terminates on the final! after the re-prompt; got "
                     (:status result) " error " (:error result)))
            (is (= "profiled directly" (get-in result [:outputs :summary]))
                "the returned value is the direct final!, not a tree output")
            (is (zero? @phase2-call-count)
                "the emitted tree was NOT dispatched (no Phase-2 sub-LLM calls)")
            (is (empty? (events-of-type ctx :sheet/tree-tick-started))
                "no child tree tick in the event store — emit-tree! was blocked")
            (is (= 2 @outer-call-count)
                "TWO Phase-1 iterations: the opt-out re-prompts instead of dispatching")
            (is (some #(and (string? (:error %))
                            (str/includes? (:error %) optout-marker))
                      (:iterations result))
                "the offending iteration's history carries the opt-out re-prompt error")))))))

(deftest node-without-optout-still-dispatches-emit-tree
  (testing "backward-compat: a terminal node WITHOUT the opt-out STILL dispatches
            emit-tree! (Phase 2 runs) — the default is ALLOW"
    (with-test-ctx [ctx]
      (let [phase2-call-count (atom 0)]
        (with-redefs [llm/predict
                      (fn [_provider module _inputs _opts]
                        (if (phase1-module? module)
                          {:outputs {:code emit-tree-code}
                           :usage {:prompt_tokens 50 :completion_tokens 25 :total_tokens 75}}
                          (do (swap! phase2-call-count inc)
                              {:outputs {:summary "tree-produced"}
                               :usage {:prompt_tokens 10 :completion_tokens 5 :total_tokens 15}})))]
          (let [node {:type :repl-researcher
                      :instruction "Do the task"
                      :reads [:document]
                      :writes [:summary]
                      :rlm {:recursive? false}
                      :max-iterations 3}
                result (executor/execute-repl-researcher-rlm node blackboard :openrouter ctx)]
            (is (= :success (:status result))
                (str "dispatch path succeeds; got " (:status result) " error " (:error result)))
            (is (pos? @phase2-call-count)
                "the emitted tree WAS dispatched (Phase-2 sub-LLM called) — default allow")
            (is (seq (events-of-type ctx :sheet/tree-tick-started))
                "a child tree tick landed in the event store — emit-tree! dispatched")))))))
