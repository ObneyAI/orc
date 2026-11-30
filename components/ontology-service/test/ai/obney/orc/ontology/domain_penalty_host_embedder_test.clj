(ns ai.obney.orc.ontology.domain-penalty-host-embedder-test
  "The domain penalty's embedding backend embeds through the ontology library's Embedder
   protocol: the host's embedder from the context (:domain-penalty-embedder), else the
   library's sentence-transformer companion, one per model, shared by the process. ORC loads no
   embedding model and computes no cosine or rank fusion of its own (P1; the surface guarantee
   ConceptSearchIsTheLibrarys). Each text is embedded on its own and a blank text never is; a
   text the embedder fails on has no vector, so the comparison it would have fed is left out,
   exactly as before."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.ontology.embedder :as embedder]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.interface]))

(def ^:private vocab
  ["extract" "refactor" "rename" "pure" "helper" "handler" "build" "config" "symbol"])

(defn- bow [s]
  (let [low (str/lower-case (or s ""))]
    (mapv (fn [w] (if (str/includes? low w) 1.0 0.0)) vocab)))

(def ^:private candidates
  [{:document-id "A" :fitness-score 0.95
    :avoid-when ["extract or refactor, not a pure rename"]
    :content "behavior-preserving pure rename of a symbol"
    :strengths [{:good-when "a pure rename across files"}]}
   {:document-id "B" :fitness-score 0.80
    :avoid-when ["a one-line config tweak"]
    :content "build/extract/refactor code structure into a helper"
    :strengths [{:good-when "extract a pure helper from a handler"}]}
   {:document-id "C" :fitness-score 0.70
    :avoid-when ["extract or refactor, not a pure rename"]
    :content "rename a local variable"
    :strengths [{:good-when "a pure rename across files"}]}])

(def ^:private task "refactor: extract a pure helper from the request handler")

(def ^:private config {:scorer :embedding :penalty-scale 2.0 :margin 0.05 :penalty-cap 0.6})

(defn- host-embedder
  "An Embedder that records the texts of each call and gives each text its bag-of-words
   vector, throwing when a call holds a text `fails?` names."
  ([calls] (host-embedder calls (constantly false)))
  ([calls fails?]
   (reify embedder/Embedder
     (model-id [_] "host-bag-of-words")
     (embed-texts [_ texts]
       (swap! calls conj (vec texts))
       (when (some fails? texts) (throw (ex-info "the host embedder failed" {:texts (vec texts)})))
       (mapv bow texts)))))

(defn- penalized-by-default-path
  "The penalty when the default embedding path gives each text (vector-of text): the
   behaviour the host's embedder must reproduce for the same vectors."
  [vector-of task-text cfg]
  (with-redefs [logic/embedding-embed-text (fn ([s] (vector-of s)) ([s _] (vector-of s)))]
    (logic/penalize-candidates nil candidates task-text cfg)))

(defn- penalized-by-host
  [embedder task-text cfg]
  (with-redefs [logic/embedding-embed-text (fn [& _] (throw (ex-info "the default embedder was used" {})))]
    (logic/penalize-candidates {:domain-penalty-embedder embedder} candidates task-text cfg)))

(defn- penalty-embedder
  "logic/penalty-embedder, resolved when called so this namespace loads before it exists."
  [ctx cfg]
  (if-let [f (ns-resolve 'ai.obney.orc.ontology.core.logic 'penalty-embedder)]
    (f ctx cfg)
    (throw (ex-info "logic/penalty-embedder does not exist" {}))))

(deftest orc-loads-no-embedding-model-of-its-own
  (doseq [sym '[embedding-get-embedding-model load-embedding-model-internal embedding-models
                interface-embed-text interface-embed-texts-batch embedding-embed-texts-batch
                embedding-cosine-similarity dot-product magnitude default-model-id rrf-fuse]]
    (is (nil? (ns-resolve 'ai.obney.orc.ontology.core.logic sym)) (str "logic/" sym " is gone")))
  (doseq [sym '[embed-text embed-texts-batch cosine-similarity]]
    (is (nil? (ns-resolve 'ai.obney.orc.ontology.interface sym)) (str "interface/" sym " is gone")))
  (is (not-any? #(str/starts-with? (.getName ^Class %) "ai.djl.")
                (vals (ns-imports 'ai.obney.orc.ontology.core.logic)))
      "ORC imports no class of the embedding runtime"))

(deftest the-penalty-embeds-with-the-hosts-embedder
  (doseq [[label cfg] [["the embedding backend" config]
                       ["the default backend, degraded because the context has no late-interaction model"
                        (dissoc config :scorer)]]]
    (testing label
      (let [calls (atom [])
            expected (penalized-by-default-path bow task config)
            actual (penalized-by-host (host-embedder calls) task cfg)]
        (is (= expected actual) "the host's vectors give the penalty the default path gives the same vectors")
        (is (seq @calls) "the host's embedder was called")
        (is (every? #(= 1 (count %)) @calls) "each text is embedded on its own")
        (is (apply distinct? (map first @calls)) "no text is embedded twice")
        (is (some #{[task]} @calls) "the task is embedded")))))

(deftest a-text-the-embedder-fails-on-has-no-vector
  (let [failing "a one-line config tweak"
        calls (atom [])
        expected (penalized-by-default-path #(when-not (= failing %) (bow %)) task config)
        actual (penalized-by-host (host-embedder calls #{failing}) task config)]
    (is (some #{[failing]} @calls) "the embedder was asked for the text it fails on")
    (is (= expected actual)
        "only that text's comparison is left out; every other text keeps its vector"))
  (testing "an embedder that fails on everything leaves the candidates unpenalized, as no vectors do"
    (is (= (penalized-by-default-path (constantly nil) task config)
           (penalized-by-host (host-embedder (atom []) (constantly true)) task config)))))

(deftest a-blank-text-is-never-embedded
  (doseq [blank ["" "   "]]
    (let [calls (atom [])
          actual (penalized-by-host (host-embedder calls) blank config)]
      (is (not-any? #(some str/blank? %) @calls) "the embedder never sees a blank text")
      (is (= (penalized-by-default-path #(when-not (str/blank? %) (bow %)) blank config) actual)
          "a blank task has no vector, so no candidate is penalized against it"))))

(deftest the-default-embedder-is-the-librarys-companion
  (let [default (penalty-embedder {} {})]
    (is (satisfies? embedder/Embedder default))
    (is (= "sentence-transformers/all-MiniLM-L6-v2" (embedder/model-id default))
        "the companion's default model, the one ORC used before")
    (is (identical? default (penalty-embedder {} {})) "one embedder per model, shared by the process")
    (is (= "sentence-transformers/paraphrase-MiniLM-L3-v2"
           (embedder/model-id (penalty-embedder {} {:embedding-model "sentence-transformers/paraphrase-MiniLM-L3-v2"})))
        "the penalty config's :embedding-model still chooses the model"))
  (let [host (host-embedder (atom []))]
    (is (identical? host (penalty-embedder {:domain-penalty-embedder host} {:embedding-model "ignored"}))
        "the host's embedder is used whenever the context has one")))

(deftest vectors-the-library-cannot-compare-count-as-no-similarity
  (let [vectors {task [1.0 0.0] "a guard with no meaning" [0.0 0.0] "the opposite of the task" [-1.0 0.0]
                 "extract a pure helper" [1.0 0.0] "extract a pure helper from a handler" [1.0 0.0]}
        host (reify embedder/Embedder
               (model-id [_] "fixture-vectors")
               (embed-texts [_ texts] (mapv #(get vectors % [0.0 1.0]) texts)))
        candidate {:document-id "Z" :fitness-score 0.9
                   :avoid-when ["a guard with no meaning" "the opposite of the task"]
                   :content "extract a pure helper"
                   :strengths [{:good-when "extract a pure helper from a handler"}]}]
    (let [[result] (with-redefs [logic/embedding-embed-text (fn [& _] (throw (ex-info "the default embedder was used" {})))]
                     (logic/penalize-candidates {:domain-penalty-embedder host} [candidate] task config))]
      (is (= 0.0 (:cos-avoid result))
          "the all-zero vector cannot be compared and counts as 0.0, above the opposite guard's -1.0"))))
