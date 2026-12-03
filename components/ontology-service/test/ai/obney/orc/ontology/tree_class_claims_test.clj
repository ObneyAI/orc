(ns ai.obney.orc.ontology.tree-class-claims-test
  "Every tree class is claim-backed. The baseline corpus records each tree-class seed as
   authored claims with its graph keys and its name, a tenant that holds the seeds as whole
   bodies converts them once at its cutover, a target that holds only graph metadata is not
   legacy, and a target that holds claims takes no whole body. Derived from
   EveryTargetIsClaimBacked, WholeBodiesConvertToClaimsOnce and ClaimsAreTheOnlyWriter."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.orc-service.interface :as names]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.test :refer [deftest is testing]]))

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/tree-class-claims-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (doseq [f (reverse (file-seq (java.io.File. (::cache-dir ctx))))] (.delete f)))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- command! [ctx name params]
  (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                  :command/timestamp (time/now)} params))))

(defn- events [ctx types]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types types})))

(def ^:private seeds (logic/read-seeds "seeds/tree-classes.edn"))
(def ^:private seed-claim-count
  (reduce + (map (fn [{:keys [body]}]
                   (+ (count (:capabilities body)) (count (:representative-uses body)) (count (:avoid-when body))
                      (count (:strengths body)) (count (:weaknesses body))))
                 seeds)))

(defn- all-claims [ctx] (mapcat #(ontology/get-claims ctx :tree-class (:target-id %)) seeds))

(deftest the-baseline-corpus-records-each-tree-class-seed-as-authored-claims
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (is (= 23 (count seeds)))
    (is (= seed-claim-count (count (all-claims ctx))))
    (is (every? #(= :authored (:evidence-basis %)) (all-claims ctx)))
    (is (= seed-claim-count (count (mapcat #(ontology/get-enforcing-claims ctx :tree-class (:target-id %)) seeds)))
        "every claim of every seed enforces")
    (is (empty? (filter #(= :tree-class (:target-type %)) (events ctx #{:living-description/tree-description-updated})))
        "no whole body is recorded for a tree class")
    (doseq [{:keys [target-id body]} seeds]
      (testing (str target-id)
        (is (= (:parent-tree-id body) (:parent-tree-id (ontology/get-description ctx :tree-class target-id))))
        (is (= (set (map :trait (:strengths body)))
               (set (map :trait (:strengths (ontology/get-description ctx :tree-class target-id))))))))))

(deftest a-seed-claim-carries-the-date-the-seed-was-authored
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (let [{:keys [target-id body]} (first seeds)
          dates (into #{} (keep :first-observed-at) (concat (:strengths body) (:weaknesses body)))]
      (is (= dates (into #{} (map :created-at) (ontology/get-claims ctx :tree-class target-id)))))))

(deftest a-seed-is-named-as-r-inject-names-it-today
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (doseq [{:keys [target-id body]} seeds]
      (is (= (or (names/derive-seed-name (:summary body)) (str target-id))
             (ontology/learning-target-label ctx :tree-class target-id))))
    (is (< 15 (count (filter #(names/derive-seed-name (:summary (:body %))) seeds)))
        "most seeds have a name the summary gives")))

(deftest seeding-again-records-nothing-for-a-tree-class
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (let [types #{:living-description/claim-deltas-recorded :living-description/target-metadata-set}
          before (count (events ctx types))]
      (ontology/seed-baseline-corpus! ctx)
      (is (= before (count (events ctx types)))))))

(defn- seed-as-whole-bodies! [ctx & {:keys [edit]}]
  (doseq [{:keys [target-id body]} seeds]
    (command! ctx :living-description/record-tree-class-description
              {:target-id target-id :body (if (and edit (= edit target-id)) (update body :version inc) body)})))

(defn- tree-class-markers
  "The markers of the tree classes' conversion: each granularity converts once, with a marker of its own."
  [ctx]
  (filterv #(= :tree-class (:granularity %)) (events ctx #{:living-description/whole-bodies-converted})))

(deftest the-cutover-converts-the-whole-bodies-of-a-tenant-once
  (with-ctx [ctx]
    (seed-as-whole-bodies! ctx :edit (:target-id (second seeds)))
    (is (empty? (all-claims ctx)))
    (is (not (:cognitect.anomalies/category (ontology/bring-up-to-date! ctx))))
    (let [by-target (group-by :claim-id (all-claims ctx))
          edited (:target-id (second seeds))]
      (is (= seed-claim-count (count (all-claims ctx))))
      (is (every? #(= :legacy-corpus (:evidence-basis %)) (ontology/get-claims ctx :tree-class edited))
          "a seed somebody changed converts as the legacy corpus")
      (is (every? #(= :authored (:evidence-basis %))
                  (mapcat #(ontology/get-claims ctx :tree-class (:target-id %)) (remove #(= edited (:target-id %)) seeds)))
          "an unchanged seed converts as authored knowledge")
      (is (zero? (count (ontology/get-enforcing-claims ctx :tree-class edited))))
      (is (= 1 (count (tree-class-markers ctx))))
      (let [recorded (count (events ctx #{:living-description/claim-deltas-recorded}))]
        (ontology/bring-up-to-date! ctx)
        (is (= recorded (count (events ctx #{:living-description/claim-deltas-recorded})))
            "a second cutover converts nothing")
        (is (= 1 (count (tree-class-markers ctx))))
        (is (= (count by-target) (count (all-claims ctx))))))))

(deftest the-conversion-runs-once-per-tenant
  (with-ctx [ctx]
    (is (empty? (events ctx #{:living-description/whole-bodies-converted}))
        "a tenant with no learning ontology gains no event")
    (ontology/bring-up-to-date! ctx)
    (is (empty? (events ctx #{:living-description/whole-bodies-converted})))
    (command! ctx :living-description/set-target-metadata
              {:granularity :tree-class :target-identifier (random-uuid) :name "an unrelated class"})
    (ontology/bring-up-to-date! ctx)
    (is (= 1 (count (tree-class-markers ctx))))
    (let [{:keys [target-id body]} (first seeds)]
      (command! ctx :living-description/record-tree-class-description {:target-id target-id :body body})
      (ontology/bring-up-to-date! ctx)
      (is (empty? (ontology/get-claims ctx :tree-class target-id))
          "a whole body recorded after the tenant's conversion is left alone by the cutover")
      (is (some? (ontology/convert-whole-body! ctx :tree-class target-id))
          "and converts when its own conversion is asked for"))))

(deftest a-conversion-is-the-same-in-every-process
  (let [ids (fn [] (with-ctx [ctx]
                     (seed-as-whole-bodies! ctx)
                     (ontology/bring-up-to-date! ctx)
                     (mapv :claim-id (ontology/get-claims ctx :tree-class (:target-id (first seeds))))))]
    (is (seq (ids)))
    (is (= (ids) (ids)) "claim identifiers are a function of the target and its body")))

(deftest an-interrupted-conversion-resumes-without-duplicating
  (with-ctx [ctx]
    (seed-as-whole-bodies! ctx)
    (ontology/bring-up-to-date! (assoc ctx :tenant-id (:tenant-id ctx)))
    (let [claims (count (all-claims ctx))]
      (is (= claims seed-claim-count))))
  (with-ctx [ctx]
    (seed-as-whole-bodies! ctx)
    (is (some? (ontology/convert-whole-body! ctx :tree-class (:target-id (first seeds)))))
    (is (nil? (ontology/convert-whole-body! ctx :tree-class (:target-id (first seeds))))
        "a target that holds claims converts nothing")
    (ontology/bring-up-to-date! ctx)
    (is (= seed-claim-count (count (all-claims ctx))) "the rest convert and nothing is duplicated")))

(deftest a-target-with-only-graph-metadata-is-not-a-whole-body
  (with-ctx [ctx]
    (let [class-id (random-uuid)]
      (command! ctx :living-description/set-target-metadata
                {:granularity :tree-class :target-identifier class-id :metadata {:parent-tree-id (random-uuid)}})
      (is (nil? (ontology/convert-whole-body! ctx :tree-class class-id)))
      (is (empty? (ontology/get-claims ctx :tree-class class-id)))
      (is (false? (logic/legacy-knowledge? (ontology/get-description ctx :tree-class class-id)))))))

(deftest an-emitted-shape-is-recorded-on-a-class-that-holds-only-metadata
  (with-ctx [ctx]
    (let [class-id (random-uuid) sheet (random-uuid) tick (random-uuid) node (random-uuid)]
      (command! ctx :living-description/set-target-metadata
                {:granularity :tree-class :target-identifier class-id :metadata {:parent-tree-id (random-uuid)}})
      (command! ctx :classification/assign-task-class
                {:source-sheet-id sheet :source-tick-id tick :source-node-id node :assigned-tree-id class-id
                 :confidence 0.95 :top-candidates [] :reasoning "t" :was-fresh-mint? false})
      (command! ctx :sheet/record-rlm-tree-execution-completion
                {:sheet-id (random-uuid) :tick-id (random-uuid) :source-sheet-id sheet :source-tick-id tick
                 :trajectory [] :total-usage {:total-tokens 0} :tree-fingerprint "shape-A" :status :success
                 :duration-ms 1 :generated-tree [:sequence [:llm {:reads [:d] :writes [:s]}] [:final {:keys [:s]}]]
                 :generated-tree-source "src"})
      (processors/enrich-tree-class-with-emitted-dsl!
       (assoc ctx :event (first (into [] (es/read (:event-store ctx)
                                                  {:tenant-id (:tenant-id ctx) :types #{:sheet/rlm-tree-execution-completed}}))))) 
      (is (= 1 (count (ontology/get-claims ctx :tree-class class-id)))
          "the metadata-only class is not skipped as a legacy body"))))

(deftest a-target-that-holds-claims-takes-no-whole-body
  (with-ctx [ctx]
    (let [class-id (random-uuid)
          body {:capabilities ["c"] :strengths [] :weaknesses [] :representative-uses [] :avoid-when []
                :summary "s" :version 1 :consolidated-from-event-count 0}]
      (testing "a class with no claims takes a whole body"
        (is (not (:cognitect.anomalies/category
                  (command! ctx :living-description/record-tree-class-description {:target-id class-id :body body})))))
      (command! ctx :living-description/record-claim-deltas
                {:granularity :tree-class :target-identifier class-id :evidence-event-count 0 :claim-set-version 0
                 :deltas [{:operation :add :kind :capability :content "x" :episodes []
                           :from-legacy-corpus false :evidence-basis :classification-signature}]})
      (let [before (count (events ctx #{:living-description/tree-description-updated}))
            result (command! ctx :living-description/record-tree-class-description {:target-id class-id :body body})]
        (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category result)))
        (is (re-find #"holds claims" (str (:cognitect.anomalies/message result))))
        (is (= before (count (events ctx #{:living-description/tree-description-updated}))))
        (is (= :cognitect.anomalies/incorrect
               (:cognitect.anomalies/category
                (command! ctx :ontology/record-tree-class-description {:target-id class-id :body body})))
            "the legacy name is fenced as well")))))

;; --- The authored summary stays until learned claims accrue ---

(deftest a-converted-seed-keeps-its-authored-summary-as-its-description-text
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (doseq [{:keys [target-id body]} seeds]
      (is (= (:summary body) (:summary (ontology/get-description ctx :tree-class target-id))))
      (is (= (:summary body) (get-in (lib/get-concept-by-uri ctx learning/learning-ontology-id
                                                             (logic/learning-target-uri :tree-class target-id))
                                     [:attributes :living-description :summary]))
          "the description index covers this attribute"))))

(deftest a-converted-body-keeps-its-authored-summary-whatever-its-basis
  (with-ctx [ctx]
    (seed-as-whole-bodies! ctx :edit (:target-id (second seeds)))
    (ontology/bring-up-to-date! ctx)
    (let [{:keys [target-id body]} (second seeds)]
      (is (= (:summary body) (:summary (ontology/get-description ctx :tree-class target-id)))))))

(deftest a-learned-claim-ends-the-authored-summary
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (let [{:keys [target-id body]} (first seeds)]
      (command! ctx :living-description/record-claim-deltas
                {:granularity :tree-class :target-identifier target-id :evidence-event-count 0
                 :claim-set-version (ontology/get-claim-set-version ctx :tree-class target-id)
                 :deltas [{:operation :add :kind :strength :content "emits the shape-A worked tree" :episodes []
                           :from-legacy-corpus false :evidence-basis :emitted-artifact-outcome}]})
      (let [summary (:summary (ontology/get-description ctx :tree-class target-id))]
        (is (not= (:summary body) summary))
        (is (re-find #"^Capabilities: " summary) "the description is assembled from its claims again")
        (is (re-find #"emits the shape-A worked tree" summary))))))

(deftest the-authored-summary-is-carried-by-every-assembly-until-then
  (let [claims (fn [basis] [{:claim-id "a" :kind :capability :content "c" :support 2 :status :candidate
                             :supporting-episodes [] :contradicting-episodes [] :evidence-basis basis
                             :created-at "t" :updated-at "t"}])]
    (is (= "authored" (:summary (logic/assemble-body (claims :authored) {:authored-summary "authored"} 0))))
    (is (= "authored" (:summary (logic/assemble-body (claims :legacy-corpus) {:authored-summary "authored"} 0))))
    (is (= "Capabilities: c." (:summary (logic/assemble-body (claims :judged-occurrences) {:authored-summary "authored"} 0))))
    (is (= "Capabilities: c." (:summary (logic/assemble-body (claims :authored) {} 0)))
        "a body with no authored summary is assembled")))
