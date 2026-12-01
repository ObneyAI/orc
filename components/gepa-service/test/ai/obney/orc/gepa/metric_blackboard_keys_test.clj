(ns ai.obney.orc.gepa.metric-blackboard-keys-test
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [clojure.test :refer [deftest is]]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(deftest default-metric-grades-the-answer-not-an-echoed-input
  (let [ctx {:tenant-id (random-uuid)}
        descriptor (logic/prepare! ctx (random-uuid) {})]
    (is (= 1.0 (get-in (logic/invoke-once! ctx descriptor
                         {"expected" "fixed"}
                         (array-map :question "unrelated" :answer "fixed")) [:result :score])))
    (is (= 0.0 (get-in (logic/invoke-once! ctx descriptor
                         {"expected" "fixed"}
                         (array-map :question "fixed" :answer "wrong")) [:result :score])))))

(deftest built-in-factories-accept-canonical-blackboard-keys
  (is (= 1.0 ((gepa/make-exact-match-metric "answer")
              {"answer" "fixed"} {:question "unrelated" :answer "fixed"})))
  (is (= 1.0 ((gepa/make-contains-metric "answer")
              {"answer" "FIXED"} {:question "unrelated" :answer "prefix fixed suffix"}))))

(deftest named-output-presence-prevents-echoed-input-grading
  (is (= 0.0 (logic/default-metric-fn {"expected" "fixed"}
                                    (array-map :question "fixed" :answer nil))))
  (is (= 0.0 (logic/default-metric-fn {"expected" "fixed"}
                                    {:question "fixed" :context "other"})))
  (is (= 0.0 ((gepa/make-exact-match-metric "domain/answer")
              {"domain/answer" "fixed"}
              {"domain/answer" nil :domain/answer "fixed"})))
  (is (= 1.0 ((gepa/make-exact-match-metric "domain/answer")
              {"domain/answer" "fixed"} {:domain/answer "fixed"}))))

(deftest reflection-options-survive-the-start-event-and-projection
  (let [provider (keyword (str "gepa-reflection-options-" (random-uuid)))]
    (sheet/register-provider! provider {:provider :scripted :reply-fn (fn [_] {:answer "fixed"})})
    (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
      (let [options {:max-tokens 65536 :temperature 0.4}
            sheet-id (sheet/build-workflow! ctx
                       (sheet/workflow (str "gepa-reflection-options-" (random-uuid))
                         (sheet/blackboard {:question :string :answer :string})
                         (sheet/llm "answer" :instruction "Answer."
                                    :reads [:question] :writes [:answer])))
            started (gepa/optimize! ctx {:sheet-id sheet-id
                                         :trainset [{"question" "q" "answer" "fixed"}]
                                         :valset [{"question" "q" "answer" "fixed"}]
                                         :metric-fn logic/default-metric-fn
                                         :metric-id "metric-blackboard-keys/default"
                                         :config {:reflection-options options :max-metric-calls 1}})]
        (is (uuid? (:optimization-id started)) (pr-str started))
        (is (= options (get-in (gepa/get-optimization-summary ctx (:optimization-id started))
                               [:config :reflection-options])))))))
