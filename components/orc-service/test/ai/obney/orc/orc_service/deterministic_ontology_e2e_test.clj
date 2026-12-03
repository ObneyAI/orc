(ns ai.obney.orc.orc-service.deterministic-ontology-e2e-test
  "Deterministic end-to-end coverage for ontology and self-learning flows."
  (:require [ai.obney.ontology.interface :as ontology-lib]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.todo-processors :as ontology-processors]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn- command! [ctx command-name body]
  (cp/process-command
   (assoc ctx :command
          (merge {:command/name command-name
                  :command/id (random-uuid)
                  :command/timestamp (time/now)}
                 body))))

(defn- events-of-type [ctx event-type]
  (into [] (es/read (:event-store ctx)
                    {:tenant-id (:tenant-id ctx) :types #{event-type}})))

(defn- behavior-uri
  "A behavior's target in the learning ontology."
  [id]
  (logic/learning-target-uri :tree-fingerprint id))

(defn- broader-link?
  "Whether the learning ontology states `child` as skos:broader-linked to `parent`."
  [ctx child parent]
  (some #(and (= (behavior-uri child) (:source-uri %))
              (= "skos:broader" (:predicate %))
              (= (behavior-uri parent) (:target-uri %)))
        (ontology-lib/get-relationships ctx learning/learning-ontology-id)))

(defn- derived-mint-id [name parent]
  (java.util.UUID/nameUUIDFromBytes
   (.getBytes (str "mint:" name ":" parent) "UTF-8")))

(def description-body
  {:capabilities ["deterministic capability"]
   :strengths []
   :weaknesses []
   :representative-uses ["deterministic fixture"]
   :avoid-when ["never in fixture"]
   :summary "Deterministic ontology description."
   :version 1
   :consolidated-from-event-count 1})

(defn- record-description! [ctx target-id body]
  (command! ctx :living-description/record-node-type-description
            {:target-id target-id :body body}))

(defn- classify!
  ([ctx sheet-id tick-id class-id]
   (classify! ctx sheet-id tick-id (random-uuid) class-id nil))
  ([ctx sheet-id tick-id node-id class-id behavioral-subtrees]
   (command! ctx :classification/assign-task-class
             (cond-> {:source-sheet-id sheet-id :source-tick-id tick-id
                      :source-node-id node-id :assigned-tree-id class-id
                      :confidence 0.95 :top-candidates [] :reasoning "deterministic"
                      :was-fresh-mint? false}
               behavioral-subtrees
               (assoc :behavioral-subtrees behavioral-subtrees)))))

(defn- verdict!
  "RR-19: recurrence is counted at outcome, not at classification. Give the
   classified campaign its real terminal researcher completion (the verdict)
   and record the one verdict occurrence that advances recurrence."
  [ctx sheet-id tick-id node-id class-id status]
  (command! ctx :sheet/complete-node-execution
            {:sheet-id sheet-id :tick-id tick-id :node-id node-id
             :node-type :repl-researcher :completion-kind :terminal
             :status status :duration-ms 1})
  (let [completion-id (->> (es/read (:event-store ctx)
                                    {:tenant-id (:tenant-id ctx)
                                     :types #{:sheet/node-execution-completed}
                                     :tags #{[:tick tick-id]}})
                           (into [])
                           last
                           :event/id)]
    (command! ctx :harvest/record-tree-class-occurrence
              {:source-sheet-id sheet-id :source-tick-id tick-id
               :source-node-id node-id
               :source-completion-event-id completion-id
               :assigned-tree-id class-id :verdict status})))

(defn- score! [ctx sheet-id tick-id score]
  (command! ctx :evaluation/record-judge-score
            {:sheet-id sheet-id :node-id (random-uuid) :tick-id tick-id
             :judge-name "quality" :judge-config {} :score score
             :feedback "deterministic" :dimensions []}))

(defn- occurrence!
  "RR-23: the Phase-2 bookend carries :source-sheet-id/:source-tick-id (this
   helper's own sheet-id/tick-id — there is no separate ephemeral Phase-2
   pair here) — production's execute-tree always supplies them alongside
   the execution's own :sheet-id/:tick-id, and RR-23's harvest/consolidator
   reads are now scoped by the [:source-tick ...] tag that pair drives. A
   bookend without it is invisible to those scoped reads, which broke
   det-e2e-091's harvest assertions until this fixture was corrected to
   model production."
  ([ctx class-id sheet-id fingerprint score]
   (occurrence! ctx class-id sheet-id fingerprint score nil))
  ([ctx class-id sheet-id fingerprint score behavioral-subtrees]
   (let [tick-id (random-uuid)
         node-id (random-uuid)]
     (classify! ctx sheet-id tick-id node-id class-id behavioral-subtrees)
     (score! ctx sheet-id tick-id score)
     (verdict! ctx sheet-id tick-id node-id class-id :success)
     (command! ctx :sheet/record-rlm-tree-execution-completion
               {:sheet-id sheet-id :tick-id tick-id
                :source-sheet-id sheet-id :source-tick-id tick-id
                :trajectory []
                :total-usage {:total-tokens 0} :tree-fingerprint fingerprint
                :status :success :duration-ms 1}))))

(defn- learning-ontology-event?
  "Whether an event is one of the ontology library's graph events, which a learning
   decision now writes in the same append as ORC's decision event."
  [event]
  (contains? ontology-lib/graph-event-types (:event/type event)))

(deftest det-e2e-081-seed-bootstrap
  (testing "baseline bootstrap has stable identities and graph edges across reruns"
    (h/with-async-test-context [ctx]
      (let [{:keys [node-types tree-classes behavioral-subtrees
                    behavioral-subtree-children]} (ontology/baseline-seeds)
            expected (+ (count node-types) (* 2 (count tree-classes))
                        (count behavioral-subtrees)
                        (count behavioral-subtree-children))
            first-results (ontology/seed-baseline-corpus! ctx)
            child-ids (mapv #(derived-mint-id (:name %) (:parent-behavior %))
                            behavioral-subtree-children)]
        (is (= expected (count first-results)))
        (is (h/settle-until!
             #(every? (fn [[child id]] (broader-link? ctx id (:parent-behavior child)))
                      (map vector behavioral-subtree-children child-ids))))
        (doseq [[child id] (map vector behavioral-subtree-children child-ids)]
          (is (broader-link? ctx id (:parent-behavior child))))
        (let [second-results (ontology/seed-baseline-corpus! ctx)
              representative (first tree-classes)]
          (is (zero? (count second-results))
              "a second run records nothing: every seed, a child included, holds claims")
          (is (= 1 (count (ontology/get-description-history
                           ctx :tree-class (:target-id representative)))))
          (let [described (ontology/get-description ctx :tree-class (:target-id representative))]
            (is (= (:summary (:body representative)) (:summary described)))
            (is (= (:parent-tree-id (:body representative)) (:parent-tree-id described)))
            (is (= (set (map :trait (:strengths (:body representative))))
                   (set (map :trait (:strengths described))))))
          (doseq [[child id] (map vector behavioral-subtree-children child-ids)]
            (is (= 1 (count (ontology/get-description-history
                             ctx :tree-fingerprint id)))
                "a child's claims are recorded once")))))))

(deftest det-e2e-084-ontology-isolation
  (testing "the same concept URI remains independently queryable in two ontologies"
    (h/with-async-test-context [ctx]
      (let [create! (fn [label] (:ontology-id (ontology-lib/create-ontology! ctx {:name label :scope :custom})))
            ontology-a (create! "Isolation A")
            ontology-b (create! "Isolation B")
            uri "concept:SharedName"
            parent-uri "concept:SharedParent"]
        (is (and (uuid? ontology-a) (uuid? ontology-b) (not= ontology-a ontology-b)))
        (command! ctx :ontology/create-concept
                  {:ontology-id ontology-a :uri uri :label "A"
                   :description "belongs to A" :scope :problem})
        (command! ctx :ontology/create-concept
                  {:ontology-id ontology-b :uri uri :label "B"
                   :description "belongs to B" :scope :problem})
        (doseq [ontology-id [ontology-a ontology-b]]
          (command! ctx :ontology/create-concept
                    {:ontology-id ontology-id :uri parent-uri
                     :label (str "parent-" ontology-id)
                     :description "scoped parent" :scope :problem}))
        (command! ctx :ontology/create-relationship
                  {:source-ontology-id ontology-a
                   :target-ontology-id ontology-a
                   :source-uri uri :target-uri parent-uri
                   :predicate "skos:broader"})
        (is (h/settle-until! #(= "belongs to B"
                                  (:description (ontology-lib/get-concept-by-uri
                                                  ctx ontology-b uri)))))
        (is (= 2 (count (filter #(= uri (:uri %)) (ontology-lib/get-concepts ctx))))
            "the URI is ambiguous without an ontology id")
        (is (= 4 (count (ontology-lib/get-concepts ctx))))
        (is (= [{:ontology-id ontology-a :description "belongs to A"}]
               (mapv #(select-keys % [:ontology-id :description])
                     (filter #(= uri (:uri %))
                             (ontology-lib/get-concepts ctx {:ontology-id ontology-a})))))
        (is (= [{:ontology-id ontology-b :description "belongs to B"}]
               (mapv #(select-keys % [:ontology-id :description])
                     (filter #(= uri (:uri %))
                             (ontology-lib/get-concepts ctx {:ontology-id ontology-b})))))
        (is (h/settle-until!
             #(contains? (:broader (ontology-lib/get-concept-by-uri ctx ontology-a uri))
                         parent-uri)))
        (is (not (contains? (:broader (ontology-lib/get-concept-by-uri ctx ontology-b uri))
                            parent-uri))
            "a relationship in ontology A must not mutate ontology B")))))

(deftest det-e2e-085-string-uuid-normalization
  (testing "string and UUID ontology identifiers select one canonical identity"
    (h/with-async-test-context [ctx]
      (let [string-id "det-e2e-085"
            canonical (java.util.UUID/nameUUIDFromBytes (.getBytes string-id "UTF-8"))]
        (is (= canonical
               (:ontology-id (ontology-lib/create-ontology! ctx {:ontology-id string-id
                                                                 :name "Canonical identity" :scope :custom})))
            "a string ontology id that is not a UUID selects its name-based UUID")
        (command! ctx :ontology/create-concept
                  {:ontology-id canonical :uri "concept:Canonical"
                   :label "canonical" :description "one identity" :scope :problem})
        (is (h/settle-until! #(some? (ontology-lib/get-concept-by-uri
                                      ctx canonical "concept:Canonical"))))
        (is (= (ontology-lib/get-concepts ctx {:ontology-id canonical})
               (ontology-lib/get-concepts ctx {:ontology-id string-id})))))))

(deftest det-e2e-086-concept-graph-export
  (testing "a seeded and extended graph exports stable valid Turtle relationships"
    (h/with-async-test-context [ctx]
      (let [ontology-id (:ontology-id (ontology-lib/create-ontology! ctx {:name "Export graph" :scope :custom}))]
        (is (uuid? ontology-id))
        (command! ctx :ontology/create-concept
                  {:ontology-id ontology-id :uri "problem:Parent"
                   :label "Parent" :description "root" :scope :problem})
        (command! ctx :ontology/create-concept
                  {:ontology-id ontology-id :uri "problem:Child"
                   :label "Child" :description "leaf" :scope :problem
                   :broader ["problem:Parent"]})
        (is (h/settle-until! #(= 2 (count (ontology-lib/get-concepts
                                           ctx {:ontology-id ontology-id})))))
        (let [first-export (:ttl-output (ontology-lib/export-snapshot ctx ontology-id))
              second-export (:ttl-output (ontology-lib/export-snapshot ctx ontology-id))]
          (is (= first-export second-export))
          (is (str/includes? first-export "problem:Parent"))
          (is (str/includes? first-export "problem:Child"))
          (is (str/includes? first-export "<http://www.w3.org/2004/02/skos/core#broader>")))))))

(deftest det-e2e-087-behavioral-subtree-minting
  (testing "minting uses stable identity while retaining provenance audit events"
    (h/with-async-test-context [ctx]
      (let [name "deterministic-specialization"
            parent (random-uuid)
            target-id (derived-mint-id name parent)
            body (assoc description-body :parent-behavior parent)]
        (doseq [expected [[:classification/behavioral-subtree-minted
                           :living-description/target-metadata-set
                           :living-description/claim-deltas-recorded]
                          []]]
          (let [result (command! ctx :classification/mint-behavioral-subtree
                                 {:name name :parent-behavior parent
                                  :body body :provenance :human-authored})]
            (is (not (h/is-anomaly? result)))
            (is (= expected
                   (mapv :event/type (remove learning-ontology-event? (:command-result/events result))))
                "the first mint records the mint, its metadata and its claims; the same name and parent again records nothing")))
        (is (h/settle-until!
             #(and (= 1 (count (ontology/get-description-history
                                ctx :tree-fingerprint target-id)))
                   (broader-link? ctx target-id parent))))
        (let [audits (filterv #(= target-id (:target-id %))
                              (events-of-type ctx :classification/behavioral-subtree-minted))]
          (is (= 1 (count audits)))
          (is (= #{:human-authored} (set (map :provenance audits))))
          (is (= #{target-id} (set (map :target-id audits))))
          (is (= :behavioral-subtree
                 (:scope (ontology/get-description ctx :tree-fingerprint target-id))))
          (is (broader-link? ctx target-id parent)))))))

(deftest det-e2e-088-description-consolidation-event-chain
  (testing "a deterministic reflection adds its claim to the claims the prior body converted to, increments the version, and receives the prior claims"
    (h/with-async-test-context [ctx]
      (let [prior (assoc description-body :summary "prior description" :version 3)
            captured (atom [])
            sheet-id (random-uuid)
            tick-id (random-uuid)]
        (record-description! ctx :code prior)
        (is (h/settle-until! #(= prior (ontology/get-description ctx :node-type :code))))
        (command! ctx :sheet/complete-node-execution
                  {:sheet-id sheet-id :tick-id tick-id :node-id (random-uuid)
                   :node-type :code :status :success :writes {} :duration-ms 100})
        (command! ctx :evaluation/record-judge-score
                  {:sheet-id sheet-id :node-id (random-uuid) :tick-id tick-id
                   :judge-name "verified-work" :judge-config {} :score 0.8
                   :feedback "The execution preserved the verified evidence and its supporting source."
                   :dimensions []})
        (with-redefs [llm/predict
                      (fn [_ _ inputs _]
                        (swap! captured conj inputs)
                        {:outputs {:operations [{:operation :add :kind :capability :content "reflected addition"}]}
                         :usage {:total-tokens 1} :model "deterministic"})]
          (command! ctx :living-description/request-consolidation
                    {:target-type :node-type :target-id :code :on-demand? true})
          (is (h/settle-until!
               #(some #{"reflected addition"}
                      (:capabilities (ontology/get-description ctx :node-type :code)))))
          (let [current (ontology/get-description ctx :node-type :code)
                history (ontology/get-description-history ctx :node-type :code)
                input (first @captured)]
            (is (= 5 (:version current))
                "prior 3, its conversion to claims 4, the consolidation 5: the version is derived")
            (is (= "prior description" (:summary (:body (first history)))))
            (is (= ["deterministic capability" "reflected addition"]
                   (vec (sort (:capabilities (:body (last history)))))))
            (is (str/includes? (str (:claim-set input)) "deterministic capability")
                "the reflection receives the claims the prior body converted to")))))))

(deftest det-e2e-091-harvester-threshold-crossing
  (testing "real observations mint once at the gate and replay cannot harvest twice"
    (h/with-async-test-context [ctx]
      (let [class-id (random-uuid)
            parent-id (random-uuid)
            class-body (assoc description-body
                              :summary "coherent classify then extract"
                              :strengths [{:trait "route before extraction"
                                           :good-when "mixed documents"
                                           :recommended-pattern "[:sequence [:llm] [:map-each]]"
                                           :confidence 0.9 :evidence-count 10
                                           :first-observed-at "2026-08-01T00:00:00Z"
                                           :last-reinforced-at "2026-08-06T00:00:00Z"}]
                              :consolidated-from-event-count 10)]
        (command! ctx :living-description/record-tree-description
                  {:target-id parent-id
                   :body (assoc description-body :scope :behavioral-subtree)})
        (command! ctx :living-description/record-tree-class-description
                  {:target-id class-id :body class-body})
        (dotimes [i 9]
          (occurrence! ctx class-id (random-uuid) "one-shape" 0.9
                       (when (zero? i)
                         [{:behavior-id parent-id :confidence 0.9
                           :reasoning "deterministic anchor"}])))
        (Thread/sleep 200)
        (is (empty? (filter #(= class-id (:harvested-from-tree-class %))
                            (events-of-type ctx :classification/behavioral-subtree-minted))))
        (occurrence! ctx class-id (random-uuid) "one-shape" 0.9)
        (is (h/settle-until!
             #(some? (ontology/get-tree-class-judge-averages ctx class-id))))
        (is (< (Math/abs (- 0.9
                            (get (ontology/get-tree-class-judge-averages ctx class-id)
                                 "quality")))
               1.0e-9))
        (ontology-processors/maybe-harvest! ctx class-id)
        (is (h/settle-until!
             #(= 1 (count (filter (fn [event]
                                    (= class-id (:harvested-from-tree-class event)))
                                  (events-of-type ctx
                                                  :classification/behavioral-subtree-minted))))))
        (ontology-processors/maybe-harvest! ctx class-id)
        (ontology-processors/maybe-harvest! ctx class-id)
        (Thread/sleep 200)
        (is (= 1 (count (filter #(= class-id (:harvested-from-tree-class %))
                                (events-of-type ctx
                                                :classification/behavioral-subtree-minted)))))))))

(deftest det-e2e-092-cross-observation-baseline
  (testing "aggregate judge baselines retain all historical outcomes across observations"
    (h/with-async-test-context [ctx]
      (let [class-id (random-uuid)
            sheet-id (random-uuid)
            scores [0.2 0.6 1.0]]
        (doseq [score scores]
          (let [tick-id (random-uuid)]
            (classify! ctx sheet-id tick-id class-id)
            (score! ctx sheet-id tick-id score)))
        (is (h/settle-until!
             #(= {"quality" 0.6}
                 (ontology/get-tree-class-judge-averages ctx class-id))))
        (let [score-events (filter #(and (= sheet-id (:sheet-id %))
                                         (= "quality" (:judge-name %)))
                                  (events-of-type ctx :judge/score-emitted))]
          (is (= scores (mapv :score score-events)))
          (is (= 3 (count (set (map :tick-id score-events)))))
          (is (= class-id (ontology/get-tree-class-for-sheet ctx sheet-id))))))))
