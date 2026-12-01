(ns ai.obney.orc.gepa.judge-request-mode-test
  "GEPA's built-in :judges may declare a request mode (:marker, :json-schema or
   :function-calling) beside their model. It is part of the metric identity
   recorded at the start, and each judge's grading step asks the model that
   way. A judges config without one asks the way any model step does."
  (:require [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(defn- judge-of [text]
  (cond
    (str/includes? text "Grounding measures") :grounding
    (str/includes? text "Completeness measures") :completeness))

(defn- wire-mode [request]
  (cond (get-in request [:response-format :type]) :strict
        (seq (:tools request)) :function
        :else :marker))

(defn- world-reply [request]
  (let [text (request-text request)]
    (cond
      (str/includes? text "write a new instruction")
      {:reasoning "Say more." :new-instruction "Answer the question. TIMES-2"}

      (judge-of text)
      (merge {:reasoning "analysis" :band 4 :feedback "fine"}
             (case (judge-of text)
               :grounding {:grounded-claims ["supported"] :ungrounded-claims []}
               :completeness {:aspects-covered ["main"] :aspects-missing []}))

      :else {:answer "3"})))

(defn- row [n]
  {"question" (str n) "answer" (str (* 3 n))})

(defn- target-workflow []
  (sheet/workflow (str "gepa-judge-request-mode-target-" (random-uuid))
    (sheet/blackboard {:question :string :answer :string})
    (sheet/llm "answer" :instruction "Answer the question. TIMES-1"
               :reads [:question] :writes [:answer])))

(defn- optimized-judge-modes
  "Run an optimization graded by the judges config and return the descriptor
   configuration recorded at the start with the wire mode of each judge request."
  [judges]
  (let [provider (keyword (str "gepa-judge-mode-" (random-uuid)))]
    (sheet/register-provider! provider {:provider :scripted :reply-fn world-reply})
    (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
      (let [sheet-id (sheet/build-workflow! ctx (target-workflow))
            result (gepa/optimize! ctx {:sheet-id sheet-id :trainset (mapv row [1 2]) :valset (mapv row [1 2])
                                        :judges judges :config {:max-metric-calls 2}
                                        :inherit-from-previous false :block? true :timeout-ms 60000})
            [started] (filterv #(and (= :gepa/optimization-started (:event/type %))
                                     (= (:optimization-id result) (:optimization-id %)))
                               (h/read-all-events ctx))
            judge-requests (filterv #(judge-of (request-text %)) (sheet/scripted-provider-requests provider))]
        (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
        {:configuration (get-in started [:metric-descriptor :configuration])
         :wire (set (map wire-mode judge-requests))
         :count (count judge-requests)}))))

(def ^:private weights {:grounding 0.5 :completeness 0.5})

(deftest judges-declaring-function-mode-record-it-in-the-metric-identity-and-ask-that-way
  (let [{:keys [configuration wire count]}
        (optimized-judge-modes {:weights weights :output-mode :function-calling})]
    (is (= :function-calling (:output-mode configuration)))
    (is (= 4 count))
    (is (= #{:function} wire))))

(deftest judges-declaring-marker-mode-ask-for-marker-framing
  (is (= #{:marker} (:wire (optimized-judge-modes {:weights weights :output-mode :marker})))))

(deftest judges-that-declare-no-request-mode-keep-the-metric-identity-and-the-default-way
  (let [{:keys [configuration wire]} (optimized-judge-modes {:weights weights})]
    (is (not (contains? configuration :output-mode)))
    (is (= #{:strict} wire))))

(deftest an-unknown-request-mode-is-refused-naming-the-value-and-the-allowed-ones
  (let [message (logic/judges-config-error {:weights weights :output-mode :bogus})]
    (is (some? message))
    (is (str/includes? (str message) ":bogus"))
    (is (str/includes? (str message) ":function-calling")))
  (is (nil? (logic/judges-config-error {:weights weights :output-mode :json-schema}))))

(deftest a-request-mode-alone-makes-a-structured-judges-config
  (is (= :marker (get-in (meta (logic/make-judge-metric {:output-mode :marker}))
                         [:ai.obney.orc.gepa.core.metrics/descriptor :configuration :output-mode]))))
