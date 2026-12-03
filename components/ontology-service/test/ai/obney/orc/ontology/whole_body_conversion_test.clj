(ns ai.obney.orc.ontology.whole-body-conversion-test
  "A whole body converts to claims once, by one function. A seed the baseline corpus recorded
   and nobody has changed converts as authored knowledge, so its guards enforce as they did
   as a whole body. Any other body converts as the legacy corpus. The claims carry the dates
   of the body; a confidence is never carried, because it is derived. Derived from
   WholeBodiesConvertToClaimsOnce and EveryTargetIsClaimBacked."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.test-support.legacy-history :as legacy-history]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.time.interface :as time]
            [clojure.test :refer [deftest is testing]]))

(defn- fresh-ctx
  "A fresh in-memory store and cache with only the sheet tick processors running, so a
   stubbed reflection can execute and nothing else reacts asynchronously."
  []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/whole-body-conversion-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
        base-ctx {:event-store event-store :cache cache :tenant-id (random-uuid)
                  :event-pubsub ps
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  ::cache-dir cache-dir}
        sheet-processors (filter (fn [[n _]] (= "sheet" (namespace n))) @tp/processor-registry*)
        started (reduce (fn [acc [n {:keys [handler-fn topics]}]]
                          (assoc acc n (tp/start {:event-pubsub ps :topics topics :handler-fn handler-fn
                                                  :context base-ctx})))
                        {} sheet-processors)]
    (rmp/l1-clear!)
    (assoc base-ctx :processors started)))

(defn- stop-ctx [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (doseq [f (reverse (file-seq (java.io.File. (::cache-dir ctx))))] (.delete f)))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- command! [ctx name params]
  (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                  :command/timestamp (time/now)} params))))

(def ^:private seeds (logic/read-seeds "seeds/tree-classes.edn"))

(def ^:private dated-body
  {:capabilities ["reads sheets"]
   :representative-uses ["summarise a workbook"]
   :avoid-when ["the input is an image"]
   :strengths [{:trait "keeps formulas" :good-when "the sheet has formulas" :recommended-pattern "[:llm {}]"
                :confidence 0.9 :evidence-count 7
                :first-observed-at "2026-05-26T00:00:00Z" :last-reinforced-at "2026-06-01T00:00:00Z"}]
   :weaknesses [{:trait "drops merged cells" :avoid-when "cells are merged" :recommended-alternative "unmerge first"
                 :confidence 0.8 :evidence-count 3
                 :first-observed-at "2026-05-27T00:00:00Z" :last-reinforced-at "2026-06-02T00:00:00Z"}]
   :summary "Reads sheets." :version 3 :consolidated-from-event-count 12})

(deftest a-conversion-takes-a-basis-and-carries-the-dates-but-never-a-confidence
  (let [authored (logic/legacy-body->claim-deltas dated-body :authored)
        legacy (logic/legacy-body->claim-deltas dated-body :legacy-corpus)]
    (is (= 5 (count authored) (count legacy)))
    (is (every? #(and (= :authored (:evidence-basis %)) (false? (:from-legacy-corpus %))) authored))
    (is (every? #(and (= :legacy-corpus (:evidence-basis %)) (true? (:from-legacy-corpus %))) legacy))
    (is (every? #(= [] (:episodes %)) authored))
    (is (= "2026-05-26T00:00:00Z" (:created-at (first (filter #(= :strength (:kind %)) authored)))))
    (is (= "2026-05-27T00:00:00Z" (:created-at (first (filter #(= :weakness (:kind %)) authored)))))
    (is (= "2026-05-26T00:00:00Z" (:created-at (first (filter #(= :capability (:kind %)) authored))))
        "an entry with no date of its own takes the earliest date of the body")
    (is (not-any? #(contains? % :confidence) authored))
    (is (= legacy (logic/legacy-body->claim-deltas dated-body)) "a legacy corpus is the default basis")))

(deftest a-delta-dates-its-claim-and-the-fold-uses-the-date
  (with-ctx [ctx]
    (let [result (command! ctx :living-description/record-claim-deltas
                           {:granularity :tree-class :target-identifier (random-uuid) :evidence-event-count 0
                            :claim-set-version 0
                            :deltas (logic/legacy-body->claim-deltas dated-body :authored)})]
      (is (not (:cognitect.anomalies/category result)) (pr-str result)))))

(deftest a-model-proposed-operation-cannot-date-a-claim
  (let [{:keys [deltas rejected]} (logic/prepare-operations
                                   [{:operation :add :kind :capability :content "x" :created-at "2020-01-01T00:00:00Z"}] [] [])]
    (is (empty? deltas))
    (is (= [:unknown-keys] (mapv :reason rejected)))))

(defn- fold-claims [target deltas]
  (let [event {:event/type :living-description/claim-deltas-recorded :event/id (random-uuid)
               :granularity :tree-class :target-identifier target :deltas deltas
               :evidence-event-count 0 :claim-set-version 0
               :recorded-at "2026-12-02T00:00:00Z"}]
    (get-in (logic/descriptions* {} event) [:tree-class target :claims])))

(deftest the-fold-gives-a-claim-the-date-of-its-delta
  (let [claims (fold-claims "t" (logic/legacy-body->claim-deltas dated-body :authored))]
    (is (= ["2026-05-26T00:00:00Z" "2026-05-26T00:00:00Z"] (mapv :created-at (take 2 claims))))
    (is (= ["2026-05-26T00:00:00Z" "2026-05-26T00:00:00Z" "2026-05-26T00:00:00Z" "2026-06-01T00:00:00Z" "2026-06-02T00:00:00Z"]
           (mapv :updated-at claims))
        "an entry the body last reinforced keeps that date as its last update; any other keeps its creation date")
    (is (= "2026-05-27T00:00:00Z" (:created-at (first (filter #(= :weakness (:kind %)) claims)))))))

(defn- enforcing-count [ctx target]
  (count (ontology/get-enforcing-claims ctx :tree-class target)))

(deftest an-unchanged-seed-converts-as-authored-and-its-guards-enforce
  (with-redefs [llm/predict (fn [& _] {:outputs {:operations []} :usage {:total-tokens 1} :model "stub"})]
    (with-ctx [ctx]
      (let [{:keys [target-id body]} (first seeds)]
        (legacy-history/append-whole-bodies! ctx [[:tree-class target-id body]])
        (is (empty? (ontology/get-claims ctx :tree-class target-id)))
        (processors/consolidate! ctx :tree-class target-id)
        (let [claims (ontology/get-claims ctx :tree-class target-id)]
          (is (seq claims))
          (is (every? #(= :authored (:evidence-basis %)) claims))
          (is (= (count claims) (enforcing-count ctx target-id))
              "every claim of an unchanged seed enforces, as the whole body did")
          (is (some #(= :guard (:kind %)) claims)))))))

(deftest a-body-that-is-not-an-unchanged-seed-converts-as-the-legacy-corpus
  (with-redefs [llm/predict (fn [& _] {:outputs {:operations []} :usage {:total-tokens 1} :model "stub"})]
    (with-ctx [ctx]
      (let [{:keys [target-id body]} (first seeds)
            edited (update body :version inc)]
        (legacy-history/append-whole-bodies! ctx [[:tree-class target-id edited]])
        (processors/consolidate! ctx :tree-class target-id)
        (let [claims (ontology/get-claims ctx :tree-class target-id)]
          (is (seq claims))
          (is (every? #(= :legacy-corpus (:evidence-basis %)) claims))
          (is (zero? (enforcing-count ctx target-id))))))))
