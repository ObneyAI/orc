(ns ai.obney.orc.ontology.ev3-carry-forward-contract-test
  "EV-3 propagated contract — a later Source pass is offered its exact current
   Model-spec revision, every prior type receives an explicit decision, and
   uncertainty abstains without minting or bypassing current evidence/keying.

   Generated tests are contract: do not weaken them to make implementation pass.

   Allium obligations:
   - rule-success.CarryForwardPriorModelSpec
   - rule-failure.CarryForwardPriorModelSpec.1
   - rule-success.AbstainRatherThanMintOnUncertainty
   - rule-failure.AbstainRatherThanMintOnUncertainty.1
   - rule-success.ApplyCertainCarryForwardDecision
   - rule-failure.ApplyCertainCarryForwardDecision.1
   - invariant.CarryForwardDoesNotBypassCurrentEvidence"
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [cognitect.anomalies :as anom]))

(def ^:private source {:type :csv :path "fixtures/ev3-source.csv"})

(def ^:private prior-spec
  {:entity-types
   [{:type "Account" :kind "entity" :uri-keying-fields ["account id"]}
    {:type "Customer" :kind "entity" :uri-keying-fields ["customer id"]}
    {:type "Invoice" :kind "entity" :uri-keying-fields ["invoice id"]}
    {:type "LegacyCode" :kind "entity" :uri-keying-fields ["legacy code"]}]})

(defn- invoke-public [symbol ctx params]
  (if-let [f (ns-resolve 'ai.obney.orc.ontology.interface symbol)]
    (f ctx params)
    {:ev3/missing-public-boundary symbol}))

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-3 fixture " (random-uuid)) :scope :custom})))

(defn- start-pass! [ctx ontology-id]
  (let [run-id (random-uuid)
        result (cp/process-command
                (assoc ctx
                       :ontology/public-api? true
                       :command
                       {:command/name :ontology/start-evolution-run
                        :command/id run-id
                        :command/timestamp (time/now)
                        :ontology-id ontology-id
                        :goal "Accrete the current source without speculative types"
                        :sources [source]
                        :budget {:limits [{:dimension :model-calls
                                           :amount 8
                                           :enforcement :enforced}]}
                        :retrieval-profile
                        {:name "default"
                         :signals [{:signal :graph-bfs :requirement :mandatory}]}
                        :mandatory-stages #{:survey :model :extraction :reconcile}}))]
    (is (nil? (::anom/category result)) (str result))
    (is (some? run-id) (str result))
    (first (ontology/get-source-passes ctx run-id))))

(defn- fixture-with-prior [ctx]
  (let [ontology-id (create-ontology! ctx)
        recorded (ce/record-model-spec-revision! ctx ontology-id source prior-spec)
        pass (start-pass! ctx ontology-id)]
    {:ctx ctx
     :ontology-id ontology-id
     :pass pass
     :revision (ontology/get-current-model-spec
                ctx ontology-id (ce/model-spec-source-id source))
     :recorded recorded}))

(deftest later-pass-is-offered-the-exact-current-revision-and-first-pass-is-honest
  (testing "the offer comes from EV-1 projection state, never a caller-authored or cross-scope prior"
    (h/with-test-context [ctx]
      (let [{:keys [pass revision]} (fixture-with-prior ctx)
            offered (invoke-public 'offer-prior-model-spec!
                                   ctx {:pass-id (:pass-id pass)})
            projected (first (filter #(= (:pass-id pass) (:pass-id %))
                                     (ontology/get-source-passes ctx (:run-id pass))))]
        (is (nil? (::anom/category offered)) (str offered))
        (is (= (:event-id revision) (:prior-model-spec-revision-id projected)))
        (is (= revision (:prior-model-spec-revision projected)))
        (is (= prior-spec (get-in projected [:prior-model-spec-revision :body]))))))
  (testing "a true first pass has no fabricated empty prior and remains unmodified"
    (h/with-test-context [ctx]
      (let [ontology-id (create-ontology! ctx)
            pass (start-pass! ctx ontology-id)
            result (invoke-public 'offer-prior-model-spec!
                                  ctx {:pass-id (:pass-id pass)})
            projected (first (ontology/get-source-passes ctx (:run-id pass)))]
        (is (nil? (:prior-model-spec-revision-id projected)))
        (is (nil? (:prior-model-spec-revision projected)))
        (is (or (= :no-prior (:reason result))
                (= ::anom/not-found (::anom/category result)))
            (str "absence must be explicit, never an empty prior: " result))))))

(deftest every-prior-type-has-an-explicit-decision-and-uncertainty-abstains
  (h/with-test-context [ctx]
    (let [{:keys [pass revision]} (fixture-with-prior ctx)
          _offer (invoke-public 'offer-prior-model-spec!
                                ctx {:pass-id (:pass-id pass)})
          decisions [{:entity-type "Account" :decision :keep}
                     {:entity-type "Customer" :decision :update}
                     {:entity-type "Invoice" :decision :uncertain}
                     {:entity-type "LegacyCode" :decision :retire}]
          result (invoke-public 'record-carry-forward-decisions!
                                ctx {:pass-id (:pass-id pass)
                                     :prior-revision-id (:event-id revision)
                                     :decisions decisions})
          projected (first (ontology/get-source-passes ctx (:run-id pass)))
          by-type (into {} (map (juxt :entity-type identity)
                                (:carry-forward-decisions projected)))]
      (is (nil? (::anom/category result)) (str result))
      (is (= (set (map :type (:entity-types prior-spec))) (set (keys by-type)))
          "no prior type may disappear through an omitted decision")
      (is (= #{:keep :update :uncertain :retire}
             (set (map :decision (vals by-type)))))
      (is (= :retained (get-in by-type ["Invoice" :outcome])))
      (is (not (contains? (get by-type "Invoice") :minted-entity-type))
          "uncertainty retains the prior; it never expresses a speculative mint")
      (is (= (:event-id revision) (:prior-revision-id projected))))))

(deftest carry-forward-cannot-ignore-current-evidence-or-bypass-keying
  (h/with-test-context [ctx]
    (let [{:keys [pass revision]} (fixture-with-prior ctx)
          _offer (invoke-public 'offer-prior-model-spec!
                                ctx {:pass-id (:pass-id pass)})
          incomplete (invoke-public 'record-carry-forward-decisions!
                                    ctx {:pass-id (:pass-id pass)
                                         :prior-revision-id (:event-id revision)
                                         :decisions [{:entity-type "Account"
                                                      :decision :keep}]})
          fabricated (invoke-public 'record-carry-forward-decisions!
                                    ctx {:pass-id (:pass-id pass)
                                         :prior-revision-id (:event-id revision)
                                         :decisions [{:entity-type "NovelGuess"
                                                      :decision :uncertain}]})
          bypass (invoke-public 'record-carry-forward-decisions!
                                ctx {:pass-id (:pass-id pass)
                                     :prior-revision-id (:event-id revision)
                                     :decisions (mapv (fn [{:keys [type]}]
                                                        {:entity-type type :decision :keep})
                                                      (:entity-types prior-spec))
                                     :model-spec {:entity-types []}
                                     :keying-proposal
                                     {:entity-type "Account"
                                      :proposed-keying
                                      {:entity-type "Account"
                                       :keying-fields #{"alternate id"}}
                                      :justification "must remain an explicit EV-2 fact"}})
          projected (first (ontology/get-source-passes ctx (:run-id pass)))]
      (is (some? (::anom/category incomplete))
          "every prior entity type requires an explicit decision")
      (is (some? (::anom/category fabricated))
          "uncertain cannot introduce an entity type absent from the prior")
      (is (some? (::anom/category bypass))
          "carry-forward accepts neither replacement Model output nor an inline Keying proposal")
      (is (nil? (:model-spec projected)))
      (is (empty? (:keying-proposals projected))
          "a justified disagreement must use EV-2's distinct public fact boundary")
      (is (empty? (:carry-forward-decisions projected))
          "rejected decisions cannot partially mutate the Source pass"))))
