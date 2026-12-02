(ns ai.obney.orc.llm.marker-output-requirements-test
  "A marker or streaming request ends, after its input values, with its output
  requirements: every output marker in declared order, a format note beside
  each non-string field, then the completed marker.

  Every test drives the public `predict` / `predict-stream-v2` with the
  provider boundary intercepted and asserts on what the provider would
  receive."
  (:require [clojure.core.async :as async]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [litellm.router :as router]
            [sio.core :as sio]
            [ai.obney.orc.llm.interface :as llm]))

(def ^:private spec
  {:inputs [{:name :claim :spec :string :description "The claim under review"}
            {:name :evidence :spec :string}]
   :outputs [{:name :reasoning :spec :string}
             {:name :sources :spec [:vector :string]}
             {:name :band :spec :int}
             {:name :supported :spec :boolean}
             {:name :verdict :spec [:enum "true" "false" "unclear"]}
             {:name :details :spec [:map [:why :string] [:score :int]]}
             {:name :note :spec :string :optional true}]
   :instructions "Judge the claim."})

(def ^:private values {:claim "Water boils at 100C" :evidence "Textbook chapter 3"})

(def ^:private reply-text "[[ ## reasoning ## ]]\nok")

(defn- marker-request [spec values]
  (let [captured (atom nil)]
    (with-redefs [router/completion (fn [_ request]
                                      (reset! captured request)
                                      {:choices [{:message {:content reply-text}}]})]
      (llm/predict :test spec values {:validate? false :use-function-calling? false}))
    @captured))

(defn- streamed-request [spec values]
  (let [captured (atom nil)]
    (with-redefs [router/completion
                  (fn [_ request]
                    (reset! captured request)
                    (let [ch (async/chan 1)]
                      (async/onto-chan! ch [{:choices [{:delta {:content reply-text}}]}])
                      ch))]
      (async/<!! (async/into [] (llm/predict-stream-v2
                                 :test spec values {:validate? false :debounce-ms 0}))))
    @captured))

(defn- first-text [request]
  (let [content (-> request :messages first :content)]
    (if (string? content) content (:text (first content)))))

(def ^:private requirements
  "What sio renders for this node's outputs. The optional output is wrapped
  the way the provider is offered it, so the expectation is the whole of what
  the request must end with."
  (sio/marker-output-requirements (update spec :outputs #(mapv (fn [f] (if (:optional f) (update f :spec (fn [s] [:maybe s])) f)) %))))

(defn- output-markers [text]
  (let [[_ after] (str/split text #"All interactions will be structured in the following way" 2)
        [format _] (str/split after #"In adhering to this structure" 2)
        [_ outputs] (str/split format #"\{evidence\}\n\n" 2)]
    (mapv second (re-seq #"\[\[ ## (\S+) ## \]\]" outputs))))

(defn- requirement-markers [text]
  (mapv second (re-seq #"`\[\[ ## (\S+) ## \]\]`" (last (str/split text #"\n\n")))))

(defn- check-ends-with-requirements [text]
  (testing "the text ends with the output requirements, after the last input value"
    (is (some? requirements))
    (is (str/ends-with? text (str "\n\n" requirements)))
    (is (< (.lastIndexOf text "Textbook chapter 3")
           (.lastIndexOf text "Respond with the corresponding output fields"))))
  (testing "its markers are the interaction format's output markers, in order"
    (is (= (output-markers text) (butlast (requirement-markers text))))
    (is (= "completed" (last (requirement-markers text))))
    (is (= ["reasoning" "sources" "band" "supported" "verdict" "details" "note" "completed"]
           (requirement-markers text))))
  (testing "a field whose value must be JSON, an integer, a boolean or an enum value notes it"
    (is (str/includes? text "`[[ ## band ## ]]` (must be formatted as a valid integer)"))))

(deftest a-blocking-marker-request-ends-with-its-output-requirements
  (check-ends-with-requirements (first-text (marker-request spec values))))

(deftest a-streaming-request-ends-with-its-output-requirements
  (check-ends-with-requirements (first-text (streamed-request spec values))))

(deftest an-image-input-leaves-the-requirements-in-the-text-part
  (let [photo "data:image/png;base64,iVBORw0KGgo="
        with-photo (update spec :inputs conj {:name :photo :type :image :spec :string})
        content (-> (marker-request with-photo (assoc values :photo photo)) :messages first :content)]
    (is (= "text" (:type (first content))))
    (is (= [{:type "image_url" :image_url {:url photo}}] (rest content)))
    (is (str/ends-with? (:text (first content)) (str "\n\n" requirements)))))
