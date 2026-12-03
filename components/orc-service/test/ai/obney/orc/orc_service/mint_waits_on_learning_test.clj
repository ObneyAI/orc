(ns ai.obney.orc.orc-service.mint-waits-on-learning-test
  "A researcher mints a behaviour only while the tenant's learning setting is on. A mint adds a
   behaviour to the corpus for future tasks, which is learning, so with learning off the sandbox
   has no mint-behavior!, the instructions do not describe it, and the corpus block invites no
   mint."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.evaluation.interface]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.core.logic :as service-logic]
            [ai.obney.orc.orc-service.separation-goldens.capture :as capture]))

(defn- learning-on! [ctx]
  (cp/process-command
    (assoc ctx :command {:command/name :evaluation/set-learning-judges-enabled
                         :command/id (random-uuid)
                         :command/timestamp (time/now)
                         :enabled? true}))
  ctx)

(def ^:private mint-body
  {:capabilities ["reconcile independently verified claims"]
   :strengths [{:trait "keeps branch evidence until a deterministic reconciliation"
                :good-when "independent branches may disagree"
                :recommended-pattern "[:parallel ...] then a reconciliation node"
                :confidence 0.7
                :evidence-count 1}]
   :weaknesses []
   :representative-uses ["independent evidence review"]
   :avoid-when []
   :summary "Reconcile independently verified claims deterministically."
   :version 1
   :consolidated-from-event-count 0})

(defn- minted-events [ctx]
  (into []
        (filter #(= :classification/behavioral-subtree-minted (:event/type %)))
        (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))

(deftest minting-is-offered-only-while-learning-is-on
  (h/with-test-context [ctx]
    (is (false? (service-logic/mint-offered? ctx)) "learning is off by default")
    (learning-on! ctx)
    (is (true? (service-logic/mint-offered? ctx)) "the real command turns learning on")
    (is (false? (service-logic/mint-offered? {})) "with no event store there is no tenant setting")))

(deftest a-researcher-with-learning-off-is-offered-no-mint
  (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
    (let [calls (atom [])
          definition
          (sheet/workflow "mint-waits-on-learning"
            (sheet/blackboard {:question :string :answer :string})
            (sheet/repl-researcher "learning-off-researcher"
              :instruction "Contribute the reusable behavior, then answer the question."
              :reads [:question]
              :writes [:answer]
              :rlm {:recursive? true :auto-classify? false}
              :max-iterations 3))
          sheet-id (sheet/build-workflow! ctx definition)]
      (with-redefs [llm/predict
                    (fn [_ module inputs _]
                      (let [n (count (swap! calls conj {:module module :inputs inputs}))]
                        {:outputs {:reasoning "The behavior is novel."
                                   :code (if (= 1 n)
                                           (str "(mint-behavior! \"learning-off-mint\" "
                                                (pr-str mint-body) " :parent nil)")
                                           "(final! {:answer \"done\"})")}
                         :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}}))]
        (let [result (sheet/execute ctx sheet-id {:question "What pattern should persist?"}
                                    :timeout-ms 30000)]
          (is (= :success (:status result)) (pr-str result))
          (is (<= 2 (count @calls)) "the researcher took a second iteration after the failed mint")
          (is (empty? (minted-events ctx)) "nothing is minted")
          (doseq [{:keys [module inputs]} @calls]
            (is (not (contains? inputs :mint-behavior-contract))
                "the model input carries no mint contract")
            (is (not (some #(= :mint-behavior-contract (:name %)) (:inputs module)))
                "the module declares no mint contract input")
            (is (not (str/includes? (:instructions module) "mint-behavior!"))
                "the instructions do not describe mint-behavior!"))
          (is (str/includes? (str (get-in (second @calls) [:inputs :history]))
                             "Could not resolve symbol: mint-behavior!")
              "the sandbox has no mint-behavior! binding"))))))

(def ^:private rendered-goldens
  [:r-inject/top-structural-match-with-behavioral
   :r-inject/structural-fresh-mint
   :r-inject/rerank-fallback-caution
   :r-inject/domain-child-newborn
   :r-inject/domain-child-consolidated
   :r-inject/node-type-guidance-present
   :r-inject/claim-holdout-arm])

(deftest a-learning-off-corpus-block-invites-no-mint
  (doseq [k rendered-goldens]
    (testing (str k)
      (let [{:keys [inputs]} (capture/read-golden k)
            on (:instruction (capture/replay inputs))
            off (:instruction (capture/replay inputs {:learning-on? false}))]
        (is (str/includes? on "  - MINT — mint a fresh behavior") "with learning on the block offers a mint")
        (is (str/includes? off "## Suggested patterns from corpus") "the corpus block is still read")
        (is (not (str/includes? off "mint-behavior!")) off)
        (is (not (str/includes? off "MINT")) "no MINT or MINT-ADJACENT move")
        (is (not (re-find #"(?i)\bmint (a|an) " off)) "no invitation to mint a child or an adjacent behavior")
        (is (str/includes? off "ADOPT"))
        (is (str/includes? off "ADAPT"))))))

(deftest a-learning-off-block-still-shows-the-runtime-domain-assignment
  (let [{:keys [inputs]} (capture/read-golden :r-inject/domain-child-newborn)
        off (:instruction (capture/replay inputs {:learning-on? false}))]
    (is (str/includes? off "the runtime has already assigned this task to a domain child")
        "the domain child is classification's own record, not a mint offer")))
