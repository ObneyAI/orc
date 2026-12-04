(ns ai.obney.orc.orc-service.unknown-node-options-test
  "UnknownNodeOptionsAreRejected (specs/orc-service.allium): a node option the
   engine does not recognise is rejected by name when the definition is built,
   whatever other options the node carries."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.orc-service.interface :as sheet]))

(def ^:private known-options
  {"llm" {:build #(apply sheet/llm "n" %)
          :options {:model "m" :instruction "i" :reads [:a] :writes [:b] :retry {:max-attempts 2}
                    :judges ["j"] :options {:temperature 0.1} :provider :p
                    :fallback-models [{:model "m2"}] :fallback-policy :all-transport}}
   "llm-decision" {:build #(apply sheet/llm-decision "n" %)
                   :options {:model "m" :instruction "i" :reads [:a] :writes [:b]
                             :options-from :a :bands-from :a :min-confidence 0.5 :abstain true
                             :retry {:max-attempts 2} :judges ["j"] :options {:temperature 0.1}
                             :provider :p :fallback-models [{:model "m2"}] :fallback-policy :all-transport}}
   "llm-condition" {:build #(apply sheet/llm-condition "n" %)
                    :options {:model "m" :instruction "i" :reads [:a] :judges ["j"]
                              :options {:temperature 0.1} :provider :p
                              :fallback-models [{:model "m2"}] :fallback-policy :all-transport}}
   "code" {:build #(apply sheet/code "n" %)
           :options {:fn "a.b/c" :reads [:a] :writes [:b] :retry {:max-attempts 2} :judges ["j"]
                     :tool-caller-fn "a.b/g" :tool-contracts {"t" {}}}}
   "tool" {:build #(apply sheet/tool "n" %)
           :options {:tool "t" :reads [:a] :writes [:b] :retry {:max-attempts 2} :judges ["j"]
                     :tool-caller-fn "a.b/g" :tool-contracts {"t" {}}}}
   "condition" {:build #(apply sheet/condition "n" %)
                :options {:check {:key :a :op :equals :value 1} :on-fail :running :judges ["j"]}}
   "repl-researcher" {:build #(apply sheet/repl-researcher "n" %)
                      :options {:model "m" :instruction "i" :reads [:a] :writes [:b]
                                :mcp-tools ["t"] :tool-contracts {"t" {}} :tool-caller-fn "a.b/g"
                                :max-iterations 3 :rlm true :judges ["j"]
                                :options {:temperature 0.1} :provider :p :fallback-models [{:model "m2"}]
                                :fallback-policy :all-transport :timeout-ms 1000}}
   "delegate" {:build #(apply sheet/delegate "n" %)
               :options {:target-sheet-id (random-uuid) :reads [:a] :writes [:b] :timeout-ms 1000
                         :max-ticks 3 :inherit-ontology? false :instructions-from :a :judges ["j"]}}})

(defn- flat [options] (mapcat identity options))

(defn- refusal [build options]
  (try (build (flat options)) nil
       (catch clojure.lang.ExceptionInfo e e)))

(deftest an-unknown-option-is-rejected-by-name-without-fallback-models
  (doseq [[kind {:keys [build options]}] known-options]
    (testing kind
      (let [error (refusal build (assoc options :bogus-option 1))]
        (is (some? error) (str kind " built with an unknown option"))
        (when error
          (is (str/includes? (ex-message error) ":bogus-option") (ex-message error)))))))

(deftest an-unknown-option-is-rejected-even-on-an-otherwise-minimal-node
  (doseq [[kind {:keys [build options]}] known-options
          :let [minimal (select-keys options (case kind
                                               "llm" [:model :instruction :reads :writes]
                                               "llm-decision" [:model :instruction :reads :writes]
                                               "llm-condition" [:model :instruction :reads]
                                               "code" [:fn :reads :writes]
                                               "tool" [:tool :reads :writes]
                                               "condition" [:check]
                                               "repl-researcher" [:model :instruction]
                                               "delegate" [:target-sheet-id]))]]
    (testing kind
      (let [error (refusal build (assoc minimal :descripton "typo"))]
        (is (some? error))
        (when error
          (is (str/includes? (ex-message error) ":descripton") (ex-message error)))))))

(deftest composite-nodes-reject-unknown-leading-options
  (let [child (sheet/code "c" :fn "a.b/c" :reads [:a] :writes [:b])]
    (doseq [[kind build] {"sequence" #(sheet/sequence "n" :bogus-option 1 child)
                          "fallback" #(sheet/fallback "n" :bogus-option 1 child)
                          "parallel" #(sheet/parallel "n" {:bogus-option 1 :judges ["j"]} child)
                          "map-each" #(sheet/map-each "n" :from :a :as :b :into :c :bogus-option 1 child)}]
      (testing kind
        (let [error (try (build) nil (catch clojure.lang.ExceptionInfo e e))]
          (is (some? error))
          (when error
            (is (str/includes? (ex-message error) ":bogus-option") (ex-message error))))))))

(deftest every-known-option-still-builds
  (doseq [[kind {:keys [build options]}] known-options]
    (testing kind
      (is (map? (build (flat options))) kind)))
  (let [child (sheet/code "c" :fn "a.b/c" :reads [:a] :writes [:b])]
    (is (map? (sheet/sequence "n" :judges ["j"] child)))
    (is (map? (sheet/fallback "n" :judges ["j"] child)))
    (is (map? (sheet/parallel "n" {:success-policy :any :failure-policy :all :judges ["j"]} child)))
    (is (map? (sheet/map-each "n" :from :a :as :b :into :c :parallel 2 :preserve-failures? true :judges ["j"] child)))))

(deftest the-retired-context-option-is-still-tolerated-on-model-nodes
  (is (not (contains? (sheet/llm "l" :model "m" :instruction "i" :context {:tree-id 1}) :context)))
  (is (not (contains? (sheet/repl-researcher "r" :model "m" :instruction "i" :context {:tree-id 1}) :context))))
