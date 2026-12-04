(ns ai.obney.orc.orc-service.node-type-guidance-test
  "LearnedGuidanceShowsKnowledge. The learned guidance a researcher sees for its node
   type shows that type's knowledge as its description holds it, and never the
   description's internal bookkeeping."
  (:require [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.ontology.core.logic :as ontology-logic]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.evaluation.interface]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(defn- fresh-ctx []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/node-type-guidance-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"
                                               :map-size (* 8 1024 1024 1024)}))]
    (rmp/l1-clear!)
    {:event-store event-store :cache cache :tenant-id (random-uuid)
     :event-pubsub ps
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (pubsub/stop (:event-pubsub ctx))
  (kv/stop (:cache ctx))
  (es/stop (:event-store ctx))
  (rmp/l1-clear!)
  (doseq [f (reverse (file-seq (java.io.File. (::cache-dir ctx))))] (.delete f)))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(def ^:private node-type-seeds (ontology-logic/read-seeds "seeds/node-types.edn"))

(defn- guidance-of
  "The guidance text a researcher sees for `node-type`, through the two public
   functions R-Inject uses."
  [ctx node-type]
  (logic/format-node-type-guidance
    (logic/current-node-type-guidance ctx {:type node-type})))

(defn- rendered-body
  "The EDN map the guidance prints: everything after its two header lines."
  [guidance]
  (edn/read-string (str/join "\n" (drop 2 (str/split-lines guidance)))))

(def ^:private bookkeeping
  [:authored-summary :pattern-reads :pattern-writes :pattern-outputs
   :first-observed-at :last-reinforced-at :version :consolidated-from-event-count
   :scope :parent-tree-id :composes-into :parent-behavior :behavioral-subtree-ids :domain-label])

(defn- no-bookkeeping? [text]
  (every? #(not (str/includes? text (str % " "))) bookkeeping))

(def ^:private entry-keys
  [:trait :good-when :avoid-when :recommended-pattern :recommended-alternative
   :confidence :evidence-count])

(defn- knowledge-of
  "What the description holds, in its own order."
  [body]
  {:summary (:summary body)
   :capabilities (:capabilities body)
   :representative-uses (:representative-uses body)
   :strengths (mapv #(select-keys % entry-keys) (:strengths body))
   :weaknesses (mapv #(select-keys % entry-keys) (:weaknesses body))
   :avoid-when (:avoid-when body)})

(defn- present [m] (into {} (remove (fn [[_ v]] (or (nil? v) (and (coll? v) (empty? v))))) m))

(deftest a-converted-seed-node-type-shows-its-knowledge-and-no-bookkeeping
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (is (= 10 (count node-type-seeds)))
    (doseq [{:keys [target-id]} node-type-seeds
            :let [description (ontology/get-description ctx :node-type target-id)
                  guidance (guidance-of ctx target-id)]]
      (testing (str target-id)
        (is (some? (:authored-summary description)) "the seeded description is converted")
        (is (no-bookkeeping? guidance))
        (is (= (present (knowledge-of description)) (rendered-body guidance))
            "the summary, capabilities, uses, strengths, weaknesses and guards, in order")))))

(def ^:private converted-body
  {:summary "Use evaluated evidence."
   :authored-summary "Use evaluated evidence."
   :capabilities ["retain evidence" "cite sources"]
   :representative-uses ["answer a question from a long document"]
   :avoid-when ["answering from memory"]
   :strengths [{:trait "cites its evidence" :good-when "the source is long"
                :recommended-pattern "[:llm {:reads [:doc] :writes [:answer]}]"
                :confidence 0.9 :evidence-count 7
                :first-observed-at "2026-05-26T00:00:00Z" :last-reinforced-at "2026-06-01T00:00:00Z"
                :pattern-reads [:doc] :pattern-writes [:answer] :pattern-outputs [:answer]}]
   :weaknesses [{:trait "drops formatting" :avoid-when "layout matters"
                 :recommended-alternative "pass the raw text"
                 :confidence 0.6 :evidence-count 2
                 :first-observed-at "2026-05-26T00:00:00Z" :last-reinforced-at "2026-06-01T00:00:00Z"}]
   :version 7 :consolidated-from-event-count 4
   :scope :behavioral-subtree :parent-tree-id "t" :composes-into ["a"] :parent-behavior "b"
   :behavioral-subtree-ids ["c"] :domain-label "d"})

(defn- guidance-of-body [body]
  (logic/format-node-type-guidance
    {:target-id :repl-researcher :version (:version body) :body body}))

(deftest a-body-with-every-bookkeeping-key-shows-only-its-knowledge
  (let [guidance (guidance-of-body converted-body)]
    (is (str/includes? guidance "(version 7)"))
    (is (no-bookkeeping? guidance))
    (is (= (present (knowledge-of converted-body)) (rendered-body guidance)))))

(deftest a-whole-body-written-before-conversion-is-rendered-the-same-way
  (let [whole (dissoc converted-body :authored-summary)]
    (is (= (rendered-body (guidance-of-body converted-body))
           (rendered-body (guidance-of-body whole))))))

(defn- whole-body-rendering
  "Today's rendering before this change: the header and the whole body, printed."
  [target-id body]
  (str "### Current learned guidance for node type `" target-id "` (version " (:version body) ")\n"
       "This is the current persisted Living Description for the executor "
       "you are using. Apply it alongside the retrieved corpus examples.\n"
       (pr-str body) "\n"))

(deftest the-guidance-for-the-seeded-node-types-is-no-longer-than-the-whole-body-rendering
  (with-ctx [ctx]
    (ontology/seed-baseline-corpus! ctx)
    (let [converted (for [{:keys [target-id]} node-type-seeds]
                      (whole-body-rendering target-id (ontology/get-description ctx :node-type target-id)))
          authored (for [{:keys [target-id body]} node-type-seeds]
                     (whole-body-rendering target-id body))
          now (for [{:keys [target-id]} node-type-seeds] (guidance-of ctx target-id))
          total #(reduce + (map count %))]
      (println "SIZE converted whole-body:" (total converted)
               "| authored seed whole-body:" (total authored)
               "| knowledge only:" (total now))
      (is (<= (total now) (total converted)))
      (is (<= (total now) (total authored)))
      (is (every? true? (map (fn [n c] (<= (count n) (count c))) now converted))
          "no single node type's guidance grows"))))
