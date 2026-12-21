(ns ai.obney.orc.orc-service.sandbox-resume-delta-test
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.core.commands :as commands]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.interface.schemas :as schemas]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [malli.core :as m]
            [ai.obney.orc.orc-service.core.logic :as service-logic])
  (:import (java.nio.charset StandardCharsets)))

(defn- resume-state [revision sandbox-vars]
  {:version 2
   :revision revision
   :ownership-epoch 1
   :next-iteration revision
   :sandbox-vars sandbox-vars
   :var-creation-times (zipmap (keys sandbox-vars) (repeat 0))
   :usage {:prompt-tokens revision
           :completion-tokens 0
           :total-tokens revision}
   :cumulative-tree-ms revision
   :iteration-attempts {}
   :campaign-started-at-ms 100
   :campaign-deadline-ms 10000})

(defn- schema-declares-key? [schema key]
  (some (fn [form]
          (and (vector? form)
               (= key (first form))))
        (tree-seq coll? seq (m/form schema))))

(deftest rr18-classifier-payload-is-an-explicit-non-sandbox-resume-field
  (testing "full snapshots and sandbox deltas carry one campaign's exact classifier context"
    (let [classification-context
          {:tree-id (random-uuid)
           :r05-classifier
           {:structural {:assigned-tree-id (random-uuid)
                         :confidence 0.91
                         :was-fresh-mint? false
                         :reasoning "first and only campaign classification"
                         :top-candidates []
                         :rerank-fallback? false}
            :behavioral {:behaviors []
                         :rerank-fallback? false}}}
          before (assoc (resume-state 1 {:memo "before"})
                        :classification-context classification-context)
          after (assoc (resume-state 2 {:memo "after"})
                       :classification-context classification-context)
          full (service-logic/encode before nil nil 3)
          delta (service-logic/encode after full before 3)
          hydrated (service-logic/hydrate-latest [full delta])]
      (is (schema-declares-key? schemas/researcher-resume-state-v2
                                :classification-context)
          "the public V2 continuation contract names the carried classifier payload")
      (is (schema-declares-key? schemas/researcher-resume-state-v3
                                :classification-context)
          "the durable V3 fact contract names the carried classifier payload")
      (is (m/validate schemas/researcher-resume-state-v2 before))
      (is (m/validate schemas/researcher-resume-state-v3 full))
      (is (m/validate schemas/researcher-resume-state-v3 delta))
      (is (= classification-context (:classification-context full)))
      (is (= classification-context (:classification-context delta)))
      (is (= after hydrated))
      (is (= (service-logic/sandbox-hash (:sandbox-vars after))
             (:resulting-state-hash delta))
          "classifier context remains outside the sandbox delta hash"))))

(defn- checkpoint-command [sheet-id tick-id node-id state]
  {:command/id (random-uuid)
   :command/timestamp (time/now)
   :command/name :sheet/checkpoint-researcher-iteration
   :sheet-id sheet-id
   :tick-id tick-id
   :node-id node-id
   :resume-state state
   :iteration-record {:iteration-index (dec (:revision state))
                      :attempt-ordinal 0
                      :status :success}
   :resume? false
   :inputs {}})

(defn- legacy-checkpoint-command [sheet-id tick-id node-id checkpoint]
  {:command/id (random-uuid)
   :command/timestamp (time/now)
   :command/name :sheet/checkpoint-researcher-iteration
   :sheet-id sheet-id
   :tick-id tick-id
   :node-id node-id
   :checkpoint checkpoint
   :resume? false
   :inputs {}})

(defn- resume-events [ctx tick-id node-id]
  (->> (es/read (:event-store ctx)
                {:tenant-id (:tenant-id ctx)
                 :types #{:rlm/researcher-resume-state-saved}
                 :tags #{[:tick tick-id] [:node node-id]}})
       (into [])))

(defn- append-resume-facts! [ctx sheet-id tick-id node-id facts]
  (es/append
   (:event-store ctx)
   {:tenant-id (:tenant-id ctx)
    :events
    (mapv (fn [fact]
            (es/->event
             {:type :rlm/researcher-resume-state-saved
              :tags #{[:sheet sheet-id] [:tick tick-id] [:node node-id]}
              :body {:sheet-id sheet-id
                     :tick-id tick-id
                     :node-id node-id
                     :revision (:revision fact)
                     :next-iteration (:next-iteration fact)
                     :resume-state fact
                     :yielded? false
                     :saved-at "2026-09-08T00:00:00Z"}}))
          facts)}))

(deftest det-e2e-276-first-resume-fact-is-a-hydrated-full-snapshot
  (testing "the durable encoding advances while the public read stays V2-shaped"
    (h/with-async-test-context [ctx]
      (let [sheet-id (random-uuid)
            tick-id (random-uuid)
            node-id (random-uuid)
            submitted (resume-state 1 {:memo "kept" :count 1})]
        (h/run-and-apply! ctx
                          (checkpoint-command sheet-id tick-id node-id submitted))
        (let [events (resume-events ctx tick-id node-id)
              event (first events)
              projected (:resume-state
                         (rm/get-researcher-resume-state
                          ctx sheet-id tick-id node-id))]
          (is (= 1 (count events)))
          (is (= 3 (get-in event [:resume-state :version])))
          (is (= :full-snapshot
                 (get-in event [:resume-state :sandbox-fact-kind])))
          (is (= (:sandbox-vars submitted)
                 (get-in event [:resume-state :sandbox-snapshot])))
          (is (= submitted projected)))))))

(deftest det-e2e-276-explicit-interval-bounds-deltas-between-full-snapshots
  (testing "cadence follows durable revision and every read is fully hydrated"
    (h/with-async-test-context [ctx]
      (let [sheet-id (random-uuid)
            tick-id (random-uuid)
            node-id (random-uuid)
            states [(resume-state 1 {:memo "one" :stable 7})
                    (resume-state 2 {:memo "two" :stable 7 :added true})
                    (resume-state 3 {:memo "three" :stable 7 :added true})]
            projected
            (mapv (fn [state]
                    (h/run-and-apply!
                     ctx
                     (assoc (checkpoint-command sheet-id tick-id node-id state)
                            :sandbox-snapshot-interval 3))
                    (:resume-state
                     (rm/get-researcher-resume-state
                      ctx sheet-id tick-id node-id)))
                  states)
            facts (mapv :resume-state (resume-events ctx tick-id node-id))]
        (is (= states projected))
        (is (= [:full-snapshot :sandbox-delta :full-snapshot]
               (mapv :sandbox-fact-kind facts)))
        (is (= {:memo "two" :added true} (:sandbox-puts (second facts))))
        (is (= 1 (:predecessor-revision (second facts))))
        (is (= (:resulting-state-hash (first facts))
               (:predecessor-state-hash (second facts))))))))

(deftest det-e2e-276-delta-deletes-removed-sandbox-keys
  (testing "a removed key is durable evidence and cannot survive hydration"
    (h/with-async-test-context [ctx]
      (let [sheet-id (random-uuid)
            tick-id (random-uuid)
            node-id (random-uuid)
            before (resume-state 1 {:keep "yes" :remove "gone"})
            after (resume-state 2 {:keep "yes"})]
        (doseq [state [before after]]
          (h/run-and-apply!
           ctx
           (assoc (checkpoint-command sheet-id tick-id node-id state)
                  :sandbox-snapshot-interval 3)))
        (let [delta (:resume-state
                     (second (resume-events ctx tick-id node-id)))
              projected (:resume-state
                         (rm/get-researcher-resume-state
                          ctx sheet-id tick-id node-id))]
          (is (= #{:remove} (:sandbox-deletes delta)))
          (is (= after projected)))))))

(deftest det-e2e-276-corrupt-or-incomplete-delta-chains-fail-loudly
  (testing "the public projection never exposes unverifiable sandbox state"
    (let [before (resume-state 1 {:key "before"})
          after (resume-state 2 {:key "after"})
          full (service-logic/encode before nil nil 3)
          delta (service-logic/encode after full before 3)
          cases [{:label :missing-predecessor
                  :facts [delta]}
                 {:label :predecessor-hash-mismatch
                  :facts [full (assoc delta :predecessor-state-hash
                                      "sha256:wrong")]}
                 {:label :payload-mutation
                  :facts [full (assoc-in delta [:sandbox-puts :key]
                                         "tampered")]}
                 {:label :resulting-hash-mismatch
                  :facts [full (assoc delta :resulting-state-hash
                                      "sha256:wrong")]}]]
      (doseq [{:keys [label facts]} cases]
        (h/with-async-test-context [ctx]
          (let [sheet-id (random-uuid)
                tick-id (random-uuid)
                node-id (random-uuid)]
            (append-resume-facts! ctx sheet-id tick-id node-id facts)
            (is (thrown-with-msg?
                 clojure.lang.ExceptionInfo
                 #"researcher sandbox"
                 (rm/get-researcher-resume-state
                  ctx sheet-id tick-id node-id))
                (name label))))))))

(deftest det-e2e-276-full-and-delta-facts-enforce-their-conditional-shapes
  (testing "durable facts with absent or forbidden kind-specific fields fail loudly"
    (let [state (resume-state 1 {:key "value"})
          next-state (resume-state 2 {:key "value"})
          full (service-logic/encode state nil nil 3)
          delta (service-logic/encode next-state full state 3)
          cases [{:label :full-missing-snapshot
                  :facts [(-> full
                              (dissoc :sandbox-snapshot)
                              (assoc :resulting-state-hash
                                     (service-logic/sandbox-hash nil)))]}
                 {:label :full-with-delta-field
                  :facts [(assoc full :sandbox-puts {})]}
                 {:label :delta-missing-puts
                  :facts [full (dissoc delta :sandbox-puts)]}
                 {:label :delta-with-snapshot
                 :facts [full (assoc delta :sandbox-snapshot {})]}]]
      (doseq [{:keys [label facts]} cases]
        (let [sheet-id (random-uuid)
              tick-id (random-uuid)
              node-id (random-uuid)
              malformed (last facts)
              event-body {:sheet-id sheet-id
                          :tick-id tick-id
                          :node-id node-id
                          :revision (:revision malformed)
                          :next-iteration (:next-iteration malformed)
                          :resume-state malformed
                          :yielded? false
                          :saved-at "2026-09-08T00:00:00Z"}]
          (is (not (m/validate
                    (schemas/events :rlm/researcher-resume-state-saved)
                    event-body))
              (str (name label) " passed the event schema"))
          (is (thrown-with-msg?
               clojure.lang.ExceptionInfo
               #"researcher sandbox resume fact shape"
               (service-logic/hydrate-latest facts))
              (name label)))))))

(deftest det-e2e-276-legacy-checkpoints-remain-readable-across-the-v3-transition
  (testing "V1 stays on its compatibility projection and V2 is re-anchored by V3"
    (h/with-async-test-context [ctx]
      (let [sheet-id (random-uuid)
            legacy-tick-id (random-uuid)
            transition-tick-id (random-uuid)
            node-id (random-uuid)
            checkpoint {:version 1
                        :revision 1
                        :next-iteration 1
                        :sandbox-vars {:legacy true}}
            before (resume-state 1 {:value "v2"})
            after (resume-state 2 {:value "v3"})]
        (h/run-and-apply!
         ctx
         (legacy-checkpoint-command
          sheet-id legacy-tick-id node-id checkpoint))
        (append-resume-facts!
         ctx sheet-id transition-tick-id node-id [before])
        (h/run-and-apply!
         ctx
         (assoc (checkpoint-command sheet-id transition-tick-id node-id after)
                :sandbox-snapshot-interval 3))
        (let [facts (mapv :resume-state
                          (resume-events ctx transition-tick-id node-id))]
          (is (= checkpoint
                 (:checkpoint
                  (rm/get-researcher-checkpoint
                   ctx sheet-id legacy-tick-id node-id))))
          (is (= [2 3] (mapv :version facts)))
          (is (= :full-snapshot (:sandbox-fact-kind (second facts))))
          (is (= after
                 (:resume-state
                  (rm/get-researcher-resume-state
                   ctx sheet-id transition-tick-id node-id)))))))))

(defn- execute-two-revision-campaign [ctx name rlm-config]
  (let [calls (atom 0)
        definition
        (sheet/workflow name
          (sheet/blackboard {:summary :string})
          (sheet/repl-researcher "researcher"
            :instruction "persist one sandbox value, then finish"
            :writes [:summary]
            :max-iterations 2
            :rlm (merge {:checkpointed? true
                         :recursive? false
                         :quantum {:max-iterations 1}
                         :timeouts {:provider-ms 1000
                                    :iteration-ms 5000
                                    :campaign-ms 15000}}
                        rlm-config)))
        sheet-id (sheet/build-workflow! ctx definition)
        researcher-id
        (:id (first (filter #(= :repl-researcher (:type %))
                            (sheet/get-nodes-for-sheet ctx sheet-id))))]
    (with-redefs [llm/predict
                  (fn [& _]
                    (let [call (swap! calls inc)]
                      {:outputs
                       {:code (if (= 1 call)
                                "(store! :memo \"changed\")"
                                "(final! {:summary (get-var :memo)})")}
                       :reasoning "deterministic snapshot-cadence proof"
                       :usage {:prompt_tokens 1
                               :completion_tokens 1
                               :total_tokens 2}}))]
      (let [result (sheet/execute ctx sheet-id {} :timeout-ms 15000)]
        {:result result
         :facts (mapv :resume-state
                      (resume-events ctx (:trace-id result) researcher-id))}))))

(deftest det-e2e-276-node-configuration-controls-cadence-with-a-safe-default
  (testing "node RLM configuration reaches persistence and absence defaults to one"
    (h/with-async-test-context [explicit-ctx {:context {:llm-provider :test}}]
      (h/with-async-test-context [default-ctx {:context {:llm-provider :test}}]
        (let [explicit (execute-two-revision-campaign
                        explicit-ctx "rr14-explicit-cadence"
                        {:sandbox-snapshot-interval 3})
              defaulted (execute-two-revision-campaign
                         default-ctx "rr14-default-cadence" {})]
          (is (= :success (get-in explicit [:result :status])))
          (is (= :success (get-in defaulted [:result :status])))
          (is (= [:full-snapshot :sandbox-delta]
                 (mapv :sandbox-fact-kind (:facts explicit))))
          (is (= [:full-snapshot :full-snapshot]
                 (mapv :sandbox-fact-kind (:facts defaulted)))))))))

(deftest det-e2e-276-snapshot-interval-must-be-positive
  (let [schema (schemas/commands :sheet/set-repl-researcher-config)
        base {:sheet-id (random-uuid)
              :node-id (random-uuid)
              :instruction "validate cadence"
              :reads []
              :writes []
              :mcp-tools []
              :rlm {:checkpointed? true}}]
    (is (m/validate schema (assoc-in base [:rlm :sandbox-snapshot-interval] 1)))
    (is (not (m/validate schema
                         (assoc-in base [:rlm :sandbox-snapshot-interval] 0))))
    (is (not (m/validate schema
                         (assoc-in base [:rlm :sandbox-snapshot-interval] -1))))))

(defn- canonical-edn-bytes [values]
  (reduce +
          (map #(alength (.getBytes (pr-str %) StandardCharsets/UTF_8))
               values)))

(deftest det-e2e-276-deltas-reduce-large-working-set-event-bytes
  (testing "a one-value change is smaller than repeating the complete sandbox"
    (h/with-async-test-context [ctx]
      (let [sheet-id (random-uuid)
            tick-id (random-uuid)
            node-id (random-uuid)
            large-sandbox
            (into {}
                  (map (fn [index]
                         [(keyword (str "value-" index))
                          (apply str (repeat 256 (char (+ 65 (mod index 26)))))]))
                  (range 128))
            before (resume-state 1 large-sandbox)
            after (resume-state 2 (assoc large-sandbox :value-64 "changed"))]
        (doseq [state [before after]]
          (h/run-and-apply!
           ctx
           (assoc (checkpoint-command sheet-id tick-id node-id state)
                  :sandbox-snapshot-interval 3)))
        (let [delta-facts (mapv :resume-state
                                (resume-events ctx tick-id node-id))
              full-facts [(service-logic/encode-full before)
                          (service-logic/encode-full after)]
              delta-by (canonical-edn-bytes delta-facts)
              full-bytes (canonical-edn-bytes full-facts)]
          (is (= [:full-snapshot :sandbox-delta]
                 (mapv :sandbox-fact-kind delta-facts)))
          (is (< delta-by full-bytes)
              (pr-str {:fixture-values 128
                       :bytes-per-value 256
                       :delta-bytes delta-by
                       :full-snapshot-bytes full-bytes})))))))

(deftest det-e2e-276-sqlite-restart-reconstructs-the-exact-sandbox
  (testing "a cold projection verifies and hydrates a serialized delta chain"
    (let [db-file (str "/tmp/rr14-sandbox-delta-" (random-uuid) ".db")
          first-context (atom nil)
          reopened-context (atom nil)
          sheet-id (random-uuid)
          tick-id (random-uuid)
          node-id (random-uuid)
          before (resume-state 1 {:memo "before" :delete-me true})
          expected (resume-state 2 {:memo "after" :added [1 2 3]})]
      (try
        (let [ctx (h/create-async-test-context
                   {:event-store-conn {:type :sqlite
                                       :database-file db-file
                                       :maximum-pool-size 2}})]
          (reset! first-context ctx)
          (doseq [state [before expected]]
            (h/run-and-apply!
             ctx
             (assoc (checkpoint-command sheet-id tick-id node-id state)
                    :sandbox-snapshot-interval 3)))
          (is (= [:full-snapshot :sandbox-delta]
                 (mapv (comp :sandbox-fact-kind :resume-state)
                       (resume-events ctx tick-id node-id))))
          (h/stop-async-context ctx)
          (reset! first-context nil))
        (let [ctx (h/create-async-test-context
                   {:event-store-conn {:type :sqlite
                                       :database-file db-file
                                       :maximum-pool-size 2}})]
          (reset! reopened-context ctx)
          (is (= expected
                 (:resume-state
                  (rm/get-researcher-resume-state
                   ctx sheet-id tick-id node-id)))))
        (finally
          (when-let [ctx @reopened-context]
            (h/stop-async-context ctx))
          (when-let [ctx @first-context]
            (h/stop-async-context ctx))
          (doseq [suffix ["" "-wal" "-shm"]]
            (io/delete-file (str db-file suffix) true)))))))

(deftest det-e2e-276-cold-resume-applies-at-most-k-minus-one-deltas
  (testing "the latest verified full snapshot bounds hydration work"
    (h/with-async-test-context [ctx]
      (let [sheet-id (random-uuid)
            tick-id (random-uuid)
            node-id (random-uuid)
            states (mapv #(resume-state % {:revision % :stable "value"})
                         (range 1 6))]
        (doseq [state states]
          (h/run-and-apply!
           ctx
           (assoc (checkpoint-command sheet-id tick-id node-id state)
                  :sandbox-snapshot-interval 3)))
        (rmp/l1-clear!)
        (let [hydrate service-logic/researcher-resume-state-hydrate
              hydrated-facts (atom 0)
              projected
              (with-redefs [service-logic/researcher-resume-state-hydrate
                            (fn [prior fact]
                              (swap! hydrated-facts inc)
                              (hydrate prior fact))]
                (:resume-state
                 (rm/get-researcher-resume-state
                  ctx sheet-id tick-id node-id)))]
          (is (= (last states) projected))
          (is (<= @hydrated-facts 3)
              (str "interval 3 hydrated " @hydrated-facts
                   " facts instead of the latest snapshot plus two deltas")))))))

(deftest resuming-a-campaign-consumes-only-new-iterations
  (h/with-test-context [ctx]
    (let [sid (random-uuid)
          tid (random-uuid)
          nid (random-uuid)
          commands (mapv #(assoc (checkpoint-command sid tid nid (resume-state % {:round % :same "kept"}))
                                 :sandbox-snapshot-interval 3)
                         (range 1 10))
          lookup #(:resume-state (rm/get-researcher-resume-state ctx sid tid nid))
          read! es/read
          reads (atom [])
          types #{:rlm/researcher-iteration-recorded :rlm/researcher-resume-state-saved}]
      (with-redefs [es/read (fn [store q]
                              (let [result (read! store q)]
                                (if (and (map? q) (some types (:types q))
                                         (contains? (:tags q) [:tick tid]))
                                  (let [facts (into [] result)]
                                    (swap! reads conj [q (mapv :event/id facts)])
                                    facts)
                                  result)))]
        (is (nil? (lookup)))
        (doseq [command commands]
          (let [result (h/run-command ctx command)]
            (is (= [:rlm/researcher-iteration-recorded :rlm/researcher-resume-state-saved]
                   (mapv :event/type (:command-result/events result))))
            (is (= (:resume-state command) (lookup)))))
        (let [facts (filter #(types (:event/type %)) (h/read-tick-events ctx tid))
              observed (mapcat second @reads)]
          (is (= (mapv :event/id facts) (vec observed)) (str (count observed) " live rows fetched"))
          (is (every? #(= #{[:tick tid] [:node nid]} (:tags (first %))) @reads)))
        (reset! reads [])
        (rmp/l1-clear!)
        (is (= (:resume-state (peek commands)) (lookup)))
        (is (empty? @reads) "The keyed checkpoint survives loss of process state")
        (h/with-test-context [empty-cache]
          (let [cold (assoc ctx :cache (:cache empty-cache))
                open #(:resume-state (rm/get-researcher-resume-state cold sid tid nid))]
            (is (= (:resume-state (peek commands)) (open)))
            (is (= [18] (mapv (comp count second) @reads))
                "Losing the durable cache forces one complete campaign replay")
            (rmp/l1-clear!)
            (is (= (:resume-state (peek commands)) (open)))
            (is (= [18] (mapv (comp count second) @reads))
                "An unchanged tenant needs no second event read")))
        (let [retry (h/run-command ctx (assoc (first commands) :command/id (random-uuid)))]
          (is (nil? (:cognitect.anomalies/category retry)))
          (is (empty? (:command-result/events retry))))
        (is (= (:resume-state (peek commands)) (lookup))))
      (let [facts (filter #(types (:event/type %)) (h/read-tick-events ctx tid))
            observed (mapcat second @reads)]
        (is (= 18 (count facts)))
        (is (= (mapv :event/id facts) (vec observed)) (str (count observed) " rows fetched"))
        (is (every? #(= #{[:tick tid] [:node nid]} (:tags (first %))) @reads))
        (is (= [:full-snapshot :sandbox-delta :full-snapshot
                :sandbox-delta :sandbox-delta :full-snapshot
                :sandbox-delta :sandbox-delta :full-snapshot]
               (mapv #(get-in % [:resume-state :sandbox-fact-kind]) (resume-events ctx tid nid))))))))

(deftest terminal-quantum-uses-the-recorded-maximum-and-releases-its-working-state
  (h/with-test-context [ctx]
    (let [sid (random-uuid)
          tid (random-uuid)
          nid (random-uuid)
          event-scope {:tags #{[:tick tid] [:node nid]}}
          issue! (fn [name body]
                   (h/run-command ctx (merge {:command/id (random-uuid)
                                               :command/timestamp (time/now)
                                               :command/name name
                                               :sheet-id sid :tick-id tid}
                                              body)))
          read! es/read
          scope-context rmp/scoped-context
          scopes (atom [])
          requests (atom [])]
      (is (seq (:command-result/events (issue! :sheet/emit-tick-started {}))))
      (is (seq (:command-result/events (issue! :sheet/claim-researcher-frontier
                                               {:node-id nid :ownership-epoch 1
                                                :claimed-at "1970-01-01T00:00:01Z"}))))
      (doseq [revision (range 1 7)]
        (let [observed (if (= 2 revision) 90 10)
              state (assoc (resume-state revision {:memo revision})
                           :observed-quantum-duration-ms observed
                           :max-observed-quantum-duration-ms observed)]
          (is (seq (:command-result/events (h/run-command ctx (checkpoint-command sid tid nid state)))))))
      (is (= 90 (get-in (rm/get-researcher-resume-state ctx sid tid nid)
                         [:resume-state :max-observed-quantum-duration-ms])))
      (let [body {:node-id nid :node-type :repl-researcher :researcher-ownership-epoch 1
                  :status :success :observed-quantum-duration-ms 22 :writes {}}]
        (with-redefs [rmp/scoped-context (fn [c selected]
                                           (when (= selected event-scope) (swap! scopes conj selected))
                                           (scope-context c selected))
                      es/read (fn [store query]
                                (when (contains? (:types query) :rlm/researcher-resume-state-saved)
                                  (swap! requests conj query))
                                (read! store query))]
          (is (seq (:command-result/events (issue! :sheet/complete-node-execution body)))))
        (let [completion (last (h/read-tick-events ctx tid))]
          (is (= :sheet/node-execution-completed (:event/type completion)))
          (is (= [22 90] ((juxt :observed-quantum-duration-ms :max-observed-quantum-duration-ms) completion)))
          (is (= [event-scope] @scopes))
          (is (empty? @requests) "An up-to-date campaign must not replay any iterations")
          (processors/sheet-complete-tree-tick (assoc ctx :event completion))
          (is (false? (h/l1-retained? ctx :sheet/researcher-progress event-scope)))
          (is (= :cognitect.anomalies/conflict
                 (:cognitect.anomalies/category (issue! :sheet/complete-node-execution body))))
          (is (= 90 (get-in (rm/get-researcher-resume-state ctx sid tid nid)
                             [:resume-state :max-observed-quantum-duration-ms]))))))))

(deftest a-timed-out-researcher-releases-its-resume-chain
  (h/with-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "timed-out-researcher"
                  (sheet/blackboard {:answer :string})
                  (sheet/repl-researcher "researcher"
                    :instruction "use the saved sandbox"
                    :writes [:answer] :max-iterations 3
                    :rlm {:checkpointed? true :recursive? false})))
          tid (random-uuid)
          nid (:id (first (filter #(= :repl-researcher (:type %)) (sheet/get-nodes-for-sheet ctx sid))))
          start (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tid) :inputs {}))
          root (first (filter #(= :sheet/tree-tick-started (:event/type %)) (h/read-tick-events ctx tid)))
          node (processors/execute-tree-tick (assoc ctx :event root))
          posted (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx) :events (:result/events node)})
          before (resume-state 1 {:memo "saved"})
          scope {:tags #{[:tick tid] [:node nid]}}
          checkpoint (h/run-command ctx (checkpoint-command sid tid nid before))]
      (is (seq (:command-result/events start)))
      (is (= [nid] (mapv :node-id posted)))
      (is (seq (:command-result/events checkpoint)))
      (is (= before (:resume-state (rm/get-researcher-resume-state ctx sid tid nid))))
      (is (= :timeout (:status (commands/timeout-execution! ctx sid tid {} 30))))
      (is (false? (h/l1-retained? ctx :sheet/researcher-progress scope)))
      (is (= before (:resume-state (rm/get-researcher-resume-state ctx sid tid nid))))
      (let [trace (get-in (h/run-query ctx (h/make-get-trace-query tid)) [:query/result :trace])]
        (is (= :timeout (:status trace)))
        (is (= [[nid :timeout]] (mapv (juxt :node-id :status) (:node-traces trace))))))))

(deftest researcher-progress-keeps-campaigns-independent-in-one-tick
  (h/with-test-context [ctx]
    (let [sid (random-uuid)
          tid (random-uuid)
          a (random-uuid)
          b (random-uuid)
          checkpoint! (fn [nid revision owner]
                        (let [state (resume-state revision {:owner owner :revision revision})]
                          (h/run-command ctx (assoc (checkpoint-command sid tid nid state)
                                                    :sandbox-snapshot-interval 3))))]
      (doseq [revision (range 1 5)]
        (is (seq (:command-result/events (checkpoint! a revision "A"))))
        (when (< revision 3)
          (is (seq (:command-result/events (checkpoint! b revision "B"))))))
      (let [state (rmp/state (rmp/scoped-context ctx {:tags #{[:tick tid]}}) :sheet/researcher-progress :stream)
            facts (fn [nid] (:facts (get state [tid nid])))]
        (is (= #{[tid a] [tid b]} (set (keys state))))
        (is (= [3 4] (mapv :revision (facts a))))
        (is (= [1 2] (mapv :revision (facts b))))
        (is (= #{[0 0] [1 0] [2 0] [3 0]} (:attempts (get state [tid a]))))
        (is (= #{[0 0] [1 0]} (:attempts (get state [tid b]))))
        (is (= {:owner "A" :revision 4} (:sandbox-vars (service-logic/hydrate-latest (facts a)))))
        (is (= {:owner "B" :revision 2} (:sandbox-vars (service-logic/hydrate-latest (facts b)))))))))

(deftest cacheless-resume-reads-only-that-campaign
  (h/with-test-context [ctx]
    (let [sid (random-uuid)
          tid (random-uuid)
          nid (random-uuid)
          expected (resume-state 1 {:memo "saved"})
          direct (dissoc ctx :cache)
          lookup #(rm/get-researcher-resume-state direct sid tid nid)
          read! es/read
          requests (atom [])]
      (is (nil? (lookup)))
      (is (seq (:command-result/events (h/run-command ctx (checkpoint-command sid tid nid expected)))))
      (with-redefs [es/read (fn [store q] (swap! requests conj q) (read! store q))]
        (is (= {:sheet-id sid :resume-state expected} (lookup))))
      (is (= [{:tenant-id (:tenant-id ctx)
               :tags #{[:tick tid] [:node nid]}
               :types #{:rlm/researcher-resume-state-saved}}]
             @requests))
      (let [full (service-logic/encode expected nil nil 3)
            delta (service-logic/encode (resume-state 2 {:memo "next"}) full expected 3)]
        (append-resume-facts! ctx sid tid nid [(assoc-in delta [:sandbox-puts :memo] "altered")])
        (is (thrown-with-msg? clojure.lang.ExceptionInfo #"hash mismatch" (lookup)))))))

(deftest legacy-sandbox-projection-releases-superseded-states
  (h/with-test-context [ctx]
    (let [sid (random-uuid)
          tid (random-uuid)
          nid (random-uuid)
          history (mapv #(resume-state % {:round % :blob (apply str (repeat 8192 "s"))}) (range 1 65))
          direct (dissoc ctx :cache)
          lookup (fn [c] (:resume-state (rm/get-researcher-resume-state c sid tid nid)))]
      (is (= 64 (count (append-resume-facts! ctx sid tid nid history))))
      (is (= (last history) (lookup direct) (lookup ctx)))
      (is (= [64] (mapv :revision (:facts (rm/researcher-progress ctx tid nid)))))
      (rmp/l1-clear!)
      (is (= (last history) (lookup ctx)))
      (let [bad-full (assoc (service-logic/encode-full (resume-state 65 {:v 65}))
                            :resulting-state-hash "sha256:wrong")
            good (resume-state 68 {:v 68})]
        (append-resume-facts! ctx sid tid nid [bad-full (resume-state 66 {:v 66}) (resume-state 67 {:v 67})])
        (doseq [c [direct ctx]]
          (is (thrown-with-msg? clojure.lang.ExceptionInfo #"hash mismatch" (lookup c))))
        (append-resume-facts! ctx sid tid nid [(service-logic/encode-full good)])
        (is (= good (lookup direct) (lookup ctx)))
        (is (= [68] (mapv :revision (:facts (rm/researcher-progress ctx tid nid)))))))))

(deftest durable-projection-preserves-researcher-sandbox-types-and-hashes
  (h/with-test-context [ctx]
    (let [sid (random-uuid)
          tid (random-uuid)
          nid (random-uuid)
          state (fn [revision]
                  (resume-state revision {:saved (first {:answer revision})
                                          :history (list revision "verified")}))
          lookup (fn [c] (:resume-state (rm/get-researcher-resume-state c sid tid nid)))]
      (doseq [revision (range 1 8)]
        (is (seq (:command-result/events
                  (h/run-command ctx
                   (assoc (checkpoint-command sid tid nid (state revision))
                          :sandbox-snapshot-interval 3))))))
      (let [direct (lookup (dissoc ctx :cache))]
        (is (= (state 7) direct))
        (is (map-entry? (get-in direct [:sandbox-vars :saved])))
        (is (list? (get-in direct [:sandbox-vars :history])))
        (is (= [:full-snapshot :sandbox-delta]
               (mapv #(get-in % [:resume-state :sandbox-fact-kind])
                     (take-last 2 (resume-events ctx tid nid)))))
        (dotimes [_ 2]
          (rmp/l1-clear!)
          (let [cached (lookup ctx)]
            (is (= direct cached))
            (is (map-entry? (get-in cached [:sandbox-vars :saved])))
            (is (list? (get-in cached [:sandbox-vars :history]))))))
      (let [fact (:resume-state (last (resume-events ctx tid nid)))
            next-fact (service-logic/encode (state 8) fact (state 7) 3)]
        (append-resume-facts! ctx sid tid nid [(assoc-in next-fact [:sandbox-puts :saved] [:other 8])])
        (rmp/l1-clear!)
        (is (thrown-with-msg? clojure.lang.ExceptionInfo #"hash mismatch" (lookup ctx)))))))
