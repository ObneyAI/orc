(ns ai.obney.orc.orc-service.executor-complex-write-salvage-test
  "PF-1 — parse fidelity for collection-schema LLM writes.

   An output key whose DECLARED schema is a collection (:map / :map-of /
   :vector / :sequential / :set / :tuple) must NEVER land on the blackboard
   as a raw String. The structured-output parser's lenient fallback returns the
   raw text when the model answers a complex-spec field with non-JSON (the
   live incident: a Clojure map literal with ;; comments — valid EDN). The
   executor now:
     1. SALVAGES via a safe EDN parse (clojure.edn/read-string, markdown
        fences stripped) when it yields a collection — no retry burn;
     2. otherwise fails LOUDLY through the same unparseable-output shape
        (raw-response carried) so the node-level :retry re-asks.
   Scalar-spec keys are untouched — a string is the correct value there."
  (:require [ai.obney.orc.orc-service.core.executor :as executor]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]))

(def test-blackboard
  {:question {:key :question :schema :string :value "Profile the source." :version 1}
   :profile {:key :profile :schema [:map-of :keyword :any] :value nil :version 0}})

(def base-node
  {:id #uuid "00000000-0000-0000-0000-00000000f001"
   :type :leaf
   :executor :ai
   :model "fake/model"
   :instruction "Build the source profile map."
   :reads [:question]
   :writes [:profile]})

(def edn-map-response
  "The incident's shape: the model obeyed a 'Return a VALID Clojure map'
   instruction — a Clojure map literal with ;; comments. Valid EDN, not JSON,
   so the structured-output boundary returns it as a raw String."
  "{;; source metadata gathered upstream
 :source-name \"onet\" ;; the registered source
 :tables [\"occupation\" \"task\"]
 :row-count 42}")

(deftest complex-write-edn-response-is-salvaged
  (testing "a collection-schema write answered with an EDN map literal (with
            ;; comments) lands on the blackboard as the PARSED map — leaf
            :success, single predict call, no retry burn"
    (let [call-count (atom 0)]
      (with-redefs [llm/predict
                    (fn [_provider _module _inputs _options]
                      (swap! call-count inc)
                      ;; Structured-output lenient fallback: JSON parse threw,
                      ;; the RAW STRING comes back as the field value.
                      {:outputs {:profile edn-map-response}
                       :usage {:prompt-tokens 100 :completion-tokens 60 :total-tokens 160}
                       :model "fake/model"
                       :raw-response edn-map-response})]
        (let [result (executor/execute-leaf base-node test-blackboard :openrouter)]
          (is (= 1 @call-count) "salvage costs zero extra LLM calls")
          (is (= :success (:status result)))
          (is (map? (get-in result [:outputs :profile]))
              "the blackboard value is the PARSED map, never the raw String")
          (is (= "onet" (get-in result [:outputs :profile :source-name])))
          (is (= ["occupation" "task"] (get-in result [:outputs :profile :tables])))
          (is (= 42 (get-in result [:outputs :profile :row-count]))))))))

(deftest complex-write-garbage-text-fails-loudly
  (testing "a collection-schema write answered with non-JSON/non-EDN prose is a
            LOUD :failure (never success-with-String) — error names the key,
            raw response carried, single predict call (re-asking is the
            node-level :retry primitive's job)"
    (let [call-count (atom 0)
          raw "I could not build the profile map; here is a prose summary instead."]
      (with-redefs [llm/predict
                    (fn [_provider _module _inputs _options]
                      (swap! call-count inc)
                      {:outputs {:profile raw}
                       :usage {:prompt-tokens 90 :completion-tokens 40 :total-tokens 130}
                       :model "fake/model"
                       :raw-response raw})]
        (let [result (executor/execute-leaf base-node test-blackboard :openrouter)]
          (is (= 1 @call-count) "no internal retry — semantic failure, not transport")
          (is (= :failure (:status result)))
          (is (str/includes? (:error result) ":profile")
              "error names the offending key")
          (is (str/includes? (:error result) "neither valid JSON nor valid EDN")
              "error says WHY: the model returned non-JSON/non-EDN text")
          (is (= raw (:raw-response result))
              "full verbatim raw response on the result for the re-ask")
          (is (= 130 (get-in result [:usage :total-tokens]))
              "usage preserved — these tokens were spent"))))))

(deftest scalar-string-write-is-untouched
  (testing "a plain :string write stays exactly the model's text — even text
            that LOOKS like an EDN/JSON opener — a string is the correct value
            for a scalar spec (regression guard: no behavior change)"
    (doseq [prose ["Ordinary prose answer with no structure at all."
                   "{waves} hello — an opener brace that is NOT a collection"]]
      (let [node (assoc base-node
                        :writes [:answer]
                        :instruction "Answer as text.")
            bb (assoc test-blackboard
                      :answer {:key :answer :schema :string :value nil :version 0})]
        (with-redefs [llm/predict
                      (fn [_provider _module _inputs _options]
                        {:outputs {:answer prose}
                         :usage {:prompt-tokens 10 :completion-tokens 5 :total-tokens 15}
                         :model "fake/model"
                         :raw-response prose})]
          (let [result (executor/execute-leaf node bb :openrouter)]
            (is (= :success (:status result)))
            (is (= prose (get-in result [:outputs :answer]))
                "the string passes through verbatim — scalar specs never parse")
            (is (nil? (:error result)))))))))

(deftest json-parsed-collection-write-suffers-no-double-parse
  (testing "when SIO's JSON path already parsed the complex field (the
            value arrives as a map, today's happy path), the salvage layer does
            not touch it — no double-parse damage"
    (let [parsed {:source-name "onet" :tables ["occupation"] :row-count 7}]
      (with-redefs [llm/predict
                    (fn [_provider _module _inputs _options]
                      {:outputs {:profile parsed}
                       :usage {:prompt-tokens 10 :completion-tokens 5 :total-tokens 15}
                       :model "fake/model"
                       :raw-response "{\"source-name\": \"onet\", \"tables\": [\"occupation\"], \"row-count\": 7}"})]
        (let [result (executor/execute-leaf base-node test-blackboard :openrouter)]
          (is (= :success (:status result)))
          (is (= parsed (get-in result [:outputs :profile]))
              "the already-parsed value is byte-identical — untouched by salvage")
          (is (nil? (:error result))))))))

(deftest flattened-nested-collection-field-is-salvaged-in-place
  (testing "the flattening subtlety: a [:map …] write is flattened into per-field
            structured outputs, so a NESTED [:vector …] field can come back as a raw
            String inside the reassembled map — the salvage must address it via
            :original-key + :nested-key, fixing ONLY that nested slot"
    (let [node (assoc base-node
                      :writes [:report]
                      :instruction "Report with evidence.")
          bb (assoc test-blackboard
                    :report {:key :report
                             :schema [:map
                                      [:summary :string]
                                      [:evidence [:vector :string]]]
                             :value nil :version 0})
          ;; The public LLM seam returns per-FIELD outputs for a flattened map; the vector
          ;; field came back as an EDN vector literal in a ```edn fence.
          evidence-raw "```edn\n[\"row 1\" ;; first hit\n \"row 2\"]\n```"]
      (with-redefs [llm/predict
                    (fn [_provider _module _inputs _options]
                      {:outputs {:summary "Two supporting rows found."
                                 :evidence evidence-raw}
                       :usage {:prompt-tokens 20 :completion-tokens 9 :total-tokens 29}
                       :model "fake/model"
                       :raw-response (str "[[ ## summary ## ]]\nTwo supporting rows found.\n"
                                          "[[ ## evidence ## ]]\n" evidence-raw)})]
        (let [result (executor/execute-leaf node bb :openrouter)]
          (is (= :success (:status result)))
          (is (= "Two supporting rows found."
                 (get-in result [:outputs :report :summary]))
              "the scalar nested field is untouched")
          (is (= ["row 1" "row 2"]
                 (get-in result [:outputs :report :evidence]))
              "the nested collection field is the PARSED vector (fence + ;; comment handled)"))))))
