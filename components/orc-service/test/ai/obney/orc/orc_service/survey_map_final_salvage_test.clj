(ns ai.obney.orc.orc-service.survey-map-final-salvage-test
  "SURVEY-MAP (C) — loud String→collection salvage on the repl-researcher
   (final! {...}) capture. A declared write whose blackboard schema is a
   collection (:map / :map-of / :vector …) must NEVER cross the :delegate seam
   as a raw String. Gemini (marker parsing) can stringify a model-authored map
   into JSON/EDN text and pass THAT to final!.

   Fix under test (reuses the PF-1 salvage-collection-string-writes helper —
   NOT a new parser): when a collection-schema'd final! write value is a String,
   safe-EDN-parse it to a collection (salvage). On success the blackboard value
   is the PARSED map; on FAILURE the node fails LOUD with the raw captured text
   (the offending key named) — never a silent String across the seam.

   Harness: mock provider (Phase-1 code injector); the final! path needs no
   Grain (no Phase-2 dispatch), so a minimal context suffices."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.core.executor :as executor]))

(defn- profile-blackboard [schema]
  {:profile {:key :profile :schema schema :value nil :version 0}})

(defn- final-code
  "Phase-1 code that calls (final! {:profile <string-literal>}) — the value is a
   real String in the sandbox (pr-str produces a properly-escaped Clojure string
   literal)."
  [profile-string]
  (str "(final! {:profile " (pr-str profile-string) "})"))

(defn- run-final [node-schema profile-string]
  (let [node {:type :repl-researcher
              :instruction "Profile the source"
              :reads []
              :writes [:profile]
              :rlm {:recursive? false :allow-emit-tree? false}
              :max-iterations 3}]
    (with-redefs [llm/predict
                  (fn [_provider _module _inputs _opts]
                    {:outputs {:code (final-code profile-string)}
                     :usage {:prompt_tokens 40 :completion_tokens 20 :total_tokens 60}})]
      (executor/execute-repl-researcher-rlm
        node (profile-blackboard node-schema) :openrouter {}))))

(deftest map-schemad-final-write-string-is-salvaged-to-a-map
  (testing "a :map-of-schema'd final! write whose value is an EDN map STRING is
            salvaged to a real MAP on the blackboard (never a String across seam)"
    (let [edn "{:source-name \"onet\" :tables [\"occupation\" \"task\"] :row-count 42}"
          result (run-final [:map-of :keyword :any] edn)]
      (is (= :success (:status result))
          (str "salvage → success; got " (:status result) " error " (:error result)))
      (is (map? (get-in result [:outputs :profile]))
          "the blackboard value is the PARSED map, never the raw String")
      (is (= "onet" (get-in result [:outputs :profile :source-name])))
      (is (= ["occupation" "task"] (get-in result [:outputs :profile :tables]))))))

(deftest code-fenced-map-string-is-salvaged
  (testing "a code-fenced ```edn map string final! write is salvaged (fence stripped)"
    (let [fenced "```edn\n{:a 1 :b [2 3]}\n```"
          result (run-final [:map {:closed false} [:a {:optional true} :any]] fenced)]
      (is (= :success (:status result))
          (str "fenced salvage → success; got " (:status result) " error " (:error result)))
      (is (= {:a 1 :b [2 3]} (get-in result [:outputs :profile]))
          "the fenced EDN map is parsed to a real map"))))

(deftest unsalvageable-string-fails-loud-not-silent
  (testing "a collection-schema'd final! write whose value is non-JSON/non-EDN
            prose is a LOUD :failure — the key is named, the raw text carried,
            and NO String crosses the seam (never silent-coerce)"
    (let [prose "I could not build the profile; here is a prose summary instead."
          result (run-final [:map-of :keyword :any] prose)]
      (is (= :failure (:status result))
          "unsalvageable String → loud failure, NOT success-with-String")
      (is (str/includes? (str (:error result)) ":profile")
          "the error names the offending key")
      (is (str/includes? (str (:error result)) prose)
          "the raw captured text is carried in the loud error (not silently dropped)")
      ;; The write NEVER crosses the :delegate seam because status is :failure —
      ;; the executor only maps a child's :outputs to the parent on :success.
      (is (str/includes? (str (:error result)) "neither valid JSON nor valid EDN")
          "the error says WHY — a String is not a collection value here"))))

(deftest scalar-schemad-final-write-string-is-untouched
  (testing "regression: a plain :string final! write passes through verbatim —
            a scalar spec never triggers salvage"
    (let [node {:type :repl-researcher
                :instruction "Answer"
                :reads []
                :writes [:answer]
                :rlm {:recursive? false :allow-emit-tree? false}
                :max-iterations 3}
          bb {:answer {:key :answer :schema :string :value nil :version 0}}]
      (with-redefs [llm/predict
                    (fn [_provider _module _inputs _opts]
                      {:outputs {:code "(final! {:answer \"just prose {not a map}\"})"}
                       :usage {:prompt_tokens 10 :completion_tokens 5 :total_tokens 15}})]
        (let [result (executor/execute-repl-researcher-rlm node bb :openrouter {})]
          (is (= :success (:status result)))
          (is (= "just prose {not a map}" (get-in result [:outputs :answer]))
              "the scalar string passes through verbatim — no parse"))))))
