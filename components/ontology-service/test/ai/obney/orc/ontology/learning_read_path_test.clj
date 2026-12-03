(ns ai.obney.orc.ontology.learning-read-path-test
  "Slice 28: ORC's description and claim readers (`get-description`, `get-claims`,
   `get-retired-claims`, `get-enforcing-claims`) come from the learning ontology, with
   the results the read model gives today. History and the claim-set version keep
   reading ORC's decision events.

   The expected side of every comparison is the read model called directly."
  (:require [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.ontology.grain :as grain]
            [clojure.edn :as edn]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands :as commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.separation-oracle-fold :as fold]
            [clojure.java.io :as io]
            [clojure.set :as set]
            [clojure.string :as str]
            [clojure.walk :as walk]
            [clojure.test :refer [deftest is testing]]))

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/learning-read-path-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (kv/stop (:cache ctx))
  (es/stop (:event-store ctx))
  (rmp/l1-clear!)
  (let [f (java.io.File. ^String (::cache-dir ctx))]
    (when (.exists f) (doseq [c (.listFiles f)] (.delete c)) (.delete f))))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- scenarios []
  (let [dir (io/resource "ai/obney/orc/ontology/fixtures/separation_oracle")]
    (->> (.listFiles (io/file dir))
         (filter #(.endsWith (.getName ^java.io.File %) ".edn"))
         (sort-by #(.getName ^java.io.File %))
         (mapv #(fold/read-scenario-string (slurp %))))))

(defn- targets-of [descriptions]
  (for [[granularity by-id] (sort-by (comp pr-str key) descriptions)
        [target-id _] (sort-by (comp pr-str key) by-id)]
    [granularity target-id]))

(def ^:private learning-event-types
  (set/union logic/description-events logic/claim-events))

(defn- append-events!
  "Append a frozen log to the store as the oracle's live checks do, one event at a time,
   and return the log the store now holds. Append assigns each event's identifier, and a
   legacy claim is identified as `<event-id>#<index>`, so a later event that names a claim
   is rewritten to the identifier its decision was given here. The replay reads the stored
   events and not the frozen ones."
  [ctx events]
  (reduce (fn [renames event]
            (if-not (contains? learning-event-types (:event/type event))
              renames
              (let [frozen-id (str (:event/id event))
                    rewritten (walk/postwalk
                               (fn [x] (if (string? x)
                                         (reduce (fn [acc [old new]] (str/replace acc old new)) x renames)
                                         x))
                               (dissoc event :event/id :event/timestamp))
                    result (es/append (:event-store ctx)
                                      {:tenant-id (:tenant-id ctx) :events [rewritten]})
                    stored (last (filterv #(= (:event/type event) (:event/type %))
                                          (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))))]
                (assert (not (:cognitect.anomalies/category result)) (pr-str result))
                (assoc renames frozen-id (str (:event/id stored))))))
          {}
          events)
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))

(defn- old-reads
  "What the four readers returned before the switch: the read model, called directly."
  [ctx granularity target-id]
  {:description (read-models/get-description ctx granularity target-id)
   :claims (read-models/get-claims ctx granularity target-id)
   :retired-claims (read-models/get-retired-claims ctx granularity target-id)
   :enforcing-claims (read-models/get-enforcing-claims ctx granularity target-id)})

(defn- new-reads [ctx granularity target-id]
  {:description (ontology/get-description ctx granularity target-id)
   :claims (ontology/get-claims ctx granularity target-id)
   :retired-claims (ontology/get-retired-claims ctx granularity target-id)
   :enforcing-claims (ontology/get-enforcing-claims ctx granularity target-id)})

(deftest the-readers-return-the-read-models-results-on-every-frozen-scenario
  (doseq [{:keys [scenario events outputs]} (scenarios)]
    (testing (str scenario)
      (with-ctx [ctx]
        (let [stored (append-events! ctx events)
              _ (ontology/learning-replay! ctx stored)
              targets (targets-of (:descriptions outputs))]
          (is (seq targets))
          (doseq [[granularity target-id] targets]
            (is (= (old-reads ctx granularity target-id) (new-reads ctx granularity target-id))
                (str scenario " " granularity " " target-id))))))))

(deftest the-frozen-scenarios-give-the-parity-check-claims-retirements-and-enforcing-claims
  (let [reads (into []
                    (mapcat (fn [{:keys [events outputs]}]
                              (with-ctx [ctx]
                                (append-events! ctx events)
                                (mapv (fn [[granularity target-id]] (old-reads ctx granularity target-id))
                                      (targets-of (:descriptions outputs))))))
                    (scenarios))]
    (is (some (comp seq :claims) reads) "some target has live claims")
    (is (some (comp seq :retired-claims) reads) "some target has retired claims")
    (is (some (comp seq :enforcing-claims) reads) "some target has enforcing claims")
    (is (some #(< 1 (count (:enforcing-claims %))) reads) "some target has several enforcing claims to order")))

(deftest the-readers-read-the-learning-ontology-and-not-the-read-model
  (testing "with the decision events in the store and the learning ontology empty, the readers find nothing"
    (let [{:keys [events outputs]} (first (filter #(seq (mapcat val (:descriptions (:outputs %)))) (scenarios)))]
      (with-ctx [ctx]
        (append-events! ctx events)
        (doseq [[granularity target-id] (targets-of (:descriptions outputs))]
          (is (some? (:description (old-reads ctx granularity target-id)))
              "the read model does hold the target, so the empty answer is the ontology's")
          (is (= {:description nil :claims [] :retired-claims [] :enforcing-claims []}
                 (new-reads ctx granularity target-id))))))))

;; --- Live writes ---

(defn- command!
  ([ctx name params] (command! ctx name params (random-uuid)))
  ([ctx name params command-id]
   (let [result (cp/process-command
                 (assoc ctx :command (merge {:command/name name
                                             :command/id command-id
                                             :command/timestamp (time/now)}
                                            params)))]
     (assert (not (:cognitect.anomalies/category result)) (pr-str result))
     result)))

(defn- observe!
  "One resolvable observation of `tree-class-id`: a classification and a judge score on
   the same tick. Returns its identifier for use as an episode."
  [ctx tree-class-id]
  (let [sheet-id (random-uuid) tick-id (random-uuid)]
    (command! ctx :ontology/assign-task-class
              {:source-sheet-id sheet-id :source-tick-id tick-id :source-node-id (random-uuid)
               :assigned-tree-id tree-class-id :confidence 0.95 :top-candidates []
               :reasoning "live read path observation" :was-fresh-mint? false})
    (command! ctx :evaluation/record-judge-score
              {:sheet-id sheet-id :node-id (random-uuid) :tick-id tick-id
               :judge-name "coding-outcome" :judge-config {} :score 0.8
               :feedback (str "The turn applied the edit to src/util.clj and the verification "
                              "command exited 0, so the assessment is grounded in the observed "
                              "diff and command output.")
               :dimensions []})
    [sheet-id tick-id]))

(defn- judged-delta [op kind content episodes & {:as extra}]
  (merge {:operation op :kind kind :content content :episodes (vec episodes)
          :from-legacy-corpus false :evidence-basis :judged-occurrences}
         extra))

(defn- record-deltas! [ctx target deltas]
  (command! ctx :ontology/record-claim-deltas
            {:granularity :tree-class :target-identifier target :deltas (vec deltas)
             :evidence-event-count 0
             :claim-set-version (ontology/get-claim-set-version ctx :tree-class target)}))

(defn- claim-id-of [ctx target content]
  (:claim-id (first (filter #(= content (:content %))
                            (read-models/get-claims ctx :tree-class target)))))

(defn- wholesale-body [summary & {:as extra}]
  (merge {:capabilities ["a capability"] :strengths [] :weaknesses []
          :representative-uses ["a use"] :avoid-when ["a guard"]
          :summary summary :version 1 :consolidated-from-event-count 0}
         extra))

(defn- drive-live-writes!
  "Claims that earn enforcement with tied support, a claim that is retired, a wholesale
   body at every granularity, and a wholesale body over a claim-backed target, which is
   refused. Returns the targets it wrote."
  [ctx]
  (let [a (random-uuid) r (random-uuid) g (random-uuid)
        sheet (random-uuid) node (random-uuid)
        episodes (vec (repeatedly 8 #(observe! ctx a)))]
    (record-deltas! ctx a [(judged-delta :add :strength "verifies with a real command" [(episodes 0)])
                           (judged-delta :add :strength "pastes the command output" [(episodes 0)])
                           (judged-delta :add :guard "do not use for prose" [(episodes 0)])
                           (judged-delta :add :weakness "loops on ambiguous tasks" [(episodes 0)])])
    (doseq [i (range 1 8)]
      (record-deltas! ctx a [(judged-delta :support :strength "verifies with a real command" [(episodes i)]
                                           :target-claim (claim-id-of ctx a "verifies with a real command"))
                             (judged-delta :support :strength "pastes the command output" [(episodes i)]
                                           :target-claim (claim-id-of ctx a "pastes the command output"))]))
    (let [rs (vec (repeatedly 4 #(observe! ctx r)))]
      (record-deltas! ctx r [(judged-delta :add :weakness "loops on ambiguous tasks" [(rs 0)])])
      (doseq [i (range 1 4)]
        (record-deltas! ctx r [(judged-delta :contradict :weakness "loops on ambiguous tasks" [(rs i)]
                                             :target-claim (claim-id-of ctx r "loops on ambiguous tasks"))])))
    (command! ctx :ontology/record-node-type-description {:target-id :llm :body (wholesale-body "llm node type")})
    (command! ctx :ontology/record-node-instance-description
              {:target-id [sheet node] :body (wholesale-body "one llm node instance")})
    (command! ctx :ontology/record-tree-description
              {:target-id "sha-structural-1" :body (wholesale-body "a structural fingerprint")})
    (command! ctx :ontology/record-tree-class-description
              {:target-id (random-uuid) :body (wholesale-body "a tree-class")})
    (command! ctx :living-description/record-claim-deltas
              {:granularity :tree-fingerprint :target-identifier g :evidence-event-count 0 :claim-set-version 0
               :deltas [{:operation :add :kind :strength :content "g first strength" :episodes []
                         :from-legacy-corpus false :evidence-basis :classification-signature}]})
    (let [refused (cp/process-command
                   (assoc ctx :command {:command/name :ontology/record-tree-description
                                        :command/id (random-uuid) :command/timestamp (time/now)
                                        :target-id g
                                        :body (wholesale-body "wholesale over a claim-backed body" :version 9)}))]
      (assert (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category refused)) (pr-str refused)))
    {:enforcing a :retiring r :overwritten g
     :wholesale [[:node-type :llm] [:node-instance [sheet node]] [:tree-fingerprint "sha-structural-1"]]}))

(deftest the-readers-return-the-read-models-results-after-live-writes
  (with-ctx [ctx]
    (let [{:keys [enforcing retiring overwritten wholesale]} (drive-live-writes! ctx)
          targets (into [[:tree-class enforcing] [:tree-class retiring] [:tree-fingerprint overwritten]] wholesale)]
      (doseq [[granularity target-id] targets]
        (is (= (old-reads ctx granularity target-id) (new-reads ctx granularity target-id))
            (str granularity " " target-id)))
      (testing "the drive reaches the cases that matter"
        (is (= 2 (count (ontology/get-enforcing-claims ctx :tree-class enforcing))))
        (is (seq (ontology/get-retired-claims ctx :tree-class retiring)))
        (is (re-find #"g first strength"
                     (:summary (ontology/get-description ctx :tree-fingerprint overwritten)))
            "a whole body is refused over a claim-backed target: its claims stay its description")))))

;; --- Assembly parity ---

(defn- write-target!
  "Write one target's fold value into the learning ontology through the representation,
   as the replay does."
  [ctx granularity target-id value]
  (commands/learning-ontology! ctx)
  (let [prepared (grain/prepare ctx (logic/representation-operations
                                     (read-models/read-representation ctx granularity target-id)
                                     granularity target-id value))]
    (assert (not (:cognitect.anomalies/category prepared)) (pr-str prepared))
    (let [result (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx)
                                                :events (vec (:command-result/events prepared))
                                                :cas (:command-result/cas prepared)})]
      (assert (not (:cognitect.anomalies/category result)) (pr-str result)))))

(defn- claimset-fixture [resource]
  (edn/read-string (slurp (io/resource resource))))

(def ^:private carried-body
  "A previous body with every carried key, so assembly has something to carry forward."
  {:version 6 :summary "the previous body" :consolidated-from-event-count 4
   :parent-tree-id "parent-tree" :scope :domain :composes-into ["shell-a"]
   :parent-behavior "parent-behavior" :behavioral-subtree-ids ["bf-1" "bf-2"]})

(deftest the-body-assembled-from-the-ontologys-claims-is-the-body-assembled-from-the-fixtures-claims
  (doseq [resource ["cc22b_claimset_25.edn" "cc22b_claimset_fire.edn"]
          prev [nil carried-body]]
    (testing (str resource (when prev " with a previous body"))
      (let [{[granularity target-id] :target claims :claims} (claimset-fixture resource)]
        (is (< 5 (count claims)) "a real claim set")
        (with-ctx [ctx]
          (write-target! ctx granularity target-id {:current prev :claims claims :retired-claims []
                                                    :updated-at "2026-08-02T22:29:51.779256-05:00"})
          (is (= claims (ontology/get-claims ctx granularity target-id))
              "the ontology hands the claims back as they were recorded")
          (is (= (@#'logic/assemble-body claims prev 9)
                 (read-models/learning-assembled-body ctx granularity target-id 9))))))))

;; --- Wholesale targets ---

(deftest wholesale-targets-return-exactly-the-recorded-body
  (let [baseline (:rows (edn/read-string {:readers fold/edn-readers}
                                         (slurp (io/resource "cc22b_legacy_baseline.edn"))))
        f-scenario (first (filter #(= :f-wholesale-bodies-mints-and-seeds (:scenario %)) (scenarios)))]
    (testing "scenario f: a body at each wholesale granularity, mints and seeds"
      (with-ctx [ctx]
        (ontology/learning-replay! ctx (:events f-scenario))
        (let [wholesale (for [[granularity target-id] (targets-of (:descriptions (:outputs f-scenario)))
                              :let [frozen (get-in f-scenario [:outputs :descriptions granularity target-id])]
                              :when (not (contains? frozen :claims))]
                          [granularity target-id frozen])]
          (is (<= 4 (count (distinct (map first wholesale)))) "several granularities")
          (doseq [[granularity target-id frozen] wholesale]
            (is (= (:current frozen) (ontology/get-description ctx granularity target-id)))
            (is (= [] (ontology/get-claims ctx granularity target-id)))
            (is (= [] (ontology/get-retired-claims ctx granularity target-id)))
            (is (= [] (ontology/get-enforcing-claims ctx granularity target-id)))))))
    (testing "the 86 production bodies"
      (with-ctx [ctx]
        (let [events (into []
                           (map-indexed (fn [i {:keys [granularity target-id body]}]
                                          {:event/id (java.util.UUID/nameUUIDFromBytes (.getBytes (str "read-path-" i) "UTF-8"))
                                           :event/type (case granularity
                                                         :node-type :ontology/node-type-description-updated
                                                         :node-instance :ontology/node-instance-description-updated
                                                         :ontology/tree-description-updated)
                                           :target-type granularity :target-id target-id :body body
                                           :recorded-at "2026-01-01T00:00:00+00:00"}))
                           baseline)
              frozen (:descriptions (fold/fold-outputs events))]
          (is (= 86 (count baseline)))
          (ontology/learning-replay! ctx events)
          (doseq [[granularity target-id] (targets-of frozen)]
            (is (= (get-in frozen [granularity target-id :current])
                   (ontology/get-description ctx granularity target-id))
                (str granularity " " target-id))))))))

;; --- Enforcing order ---

(deftest enforcing-claims-come-best-supported-first-with-ties-broken-by-claim-id
  (let [claim (fn [id support status]
                {:claim-id id :kind :strength :content (str "claim " id) :support support
                 :status status :recommendation nil :context-guard nil
                 :supporting-episodes [] :contradicting-episodes [] :legacy-provenance false
                 :created-at "2026-01-01T00:00:00+00:00" :updated-at "2026-01-01T00:00:00+00:00"
                 :evidence-basis :judged-occurrences})
        claims [(claim "m" 6 :validated) (claim "c" 5 :validated) (claim "z" 9 :validated)
                (claim "a" 5 :validated) (claim "q" 9 :candidate) (claim "b" 6 :validated)
                (claim "k" 5 :candidate)]
        target (random-uuid)]
    (with-ctx [ctx]
      (write-target! ctx :tree-class target {:current {:summary "s"} :claims claims :retired-claims []
                                             :updated-at "2026-01-01T00:00:00+00:00"})
      (is (= ["m" "c" "z" "a" "q" "b" "k"] (mapv :claim-id (ontology/get-claims ctx :tree-class target)))
          "get-claims keeps the insertion order")
      (is (= ["z" "b" "m" "a" "c"] (mapv :claim-id (ontology/get-enforcing-claims ctx :tree-class target)))
          "validated only, support descending, ties by claim identifier"))))
