(ns ai.obney.orc.ontology.ev9c-frozen-exhaustion-invariant-integration-test
  "DET-E2E-207 direct public Grain proof. Journey helpers arrange real command
   histories; this test owns its evidence and never invokes another deftest."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9b-semantic-recipe-changed-ledger-input-regression-test :as changed]
            [ai.obney.orc.ontology.ev9b-semantic-recipe-lifecycle-cas-regression-test :as lifecycle]
            [ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test :as close-success]
            [ai.obney.orc.ontology.ev9c-close-rejects-question-system-failure-regression-test :as system-failure]
            [ai.obney.orc.ontology.ev9c-close-rejects-unresolved-producer-input-intake-regression-test :as unresolved]
            [ai.obney.orc.ontology.ev9c-close-rejects-unrecovered-producer-input-intake-failure-regression-test :as unrecovered]
            [ai.obney.orc.ontology.ev9c-close-requires-exhausted-latest-catalog-regression-test :as exhaustion]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.nio.charset StandardCharsets)
           (java.security MessageDigest)))

;; Sole obligation: invariant.CompetencyQuestionProducerSetIsFrozenAndExhaustionIsHonest

(defn- one [xs] (when (= 1 (count xs)) (first xs)))
(defn- replay-question [events run-id question-id]
  (one (filterv #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events) run-id))))
(defn- raw-for [events event-type k v]
  (filterv #(and (= event-type (:event/type %)) (= v (get % k))) events))
(defn- sha256 [value]
  (let [digest (.digest (MessageDigest/getInstance "SHA-256")
                        (.getBytes (pr-str value) StandardCharsets/UTF_8))]
    (apply str (map #(format "%02x" (bit-and % 0xff)) digest))))
(defn- value-reference? [reference]
  (and (string? reference)
       (some #(str/starts-with? reference %)
             ["source-pass/" "container/" "model-spec-revision/"])))
(def ledger-kinds
  {:reconcile-attributed-inputs #{:accepted-concept :attributed-relationship}
   :apply-axioms #{:candidate-axiom}})
(defn- reference-matches [frontier reference]
  (into []
        (mapcat (fn [{:keys [entry] :as candidate}]
                  (keep #(when (= reference %) candidate)
                        (:occurrence-references entry))))
        (concat
         (map (fn [entry] {:entry entry :expected-eligibility true})
              (:eligible-groups frontier))
         (map (fn [entry] {:entry entry :expected-eligibility false})
              (:ineligible-occurrences frontier)))))
(defn- referenced-input [producer-kind frontier reference]
  (let [matches (reference-matches frontier reference)]
    (when (= 1 (count matches))
      (let [{:keys [entry expected-eligibility]} (first matches)]
        (when (and (= expected-eligibility (:eligible entry))
                   (contains? (get ledger-kinds producer-kind #{}) (:kind entry)))
          {:reference reference :kind (:kind entry)
           :canonical-payload (:canonical-payload entry)
           :eligible (:eligible entry)
           :ineligibility-reason (:ineligibility-reason entry)})))))
(defn- body [frontier p]
  (let [references (vec (:input-references p))
        resolved (mapv #(if (value-reference? %)
                          ::value-reference
                          (referenced-input (:producer-kind p) frontier %))
                       references)]
    (when (every? some? resolved)
      {:version (:semantic-recipe-version p) :run-id (:run p)
       :question-id (:question p) :evidence-gap (:evidence-gap p)
       :producer-kind (:producer-kind p) :behavior-id (:behavior-id p)
       :behavior-version (:behavior-version p) :scope (:scope p)
       :input-references references
       :referenced-inputs (vec (remove #{::value-reference} resolved))})))
(defn- occurrence-references [frontier kinds]
  (->> (:eligible-groups frontier)
       (filter #(contains? kinds (:kind %)))
       (mapcat :occurrence-references)
       vec))
(defn- canonical-policy-input
  [run question evaluation frontier source-passes model-outputs behavior]
  (let [outputs-by-pass (into {} (map (juxt :pass identity) model-outputs))]
    {:policy-id (:question-producer-policy-id run)
     :policy-version (:question-producer-policy-version run)
     :run-id (:run-id run)
     :question {:question-id (:question-id question)
                :question (:question question)
                :evidence-gap (:evidence-gap evaluation)}
     :behavior behavior
     :source-passes
     (mapv (fn [pass]
             {:pass-id (:pass-id pass)
              :selected-containers (vec (:selected-containers pass))
              :model-spec-revision-id
              (:model-spec-revision (get outputs-by-pass (:pass-id pass)))})
           source-passes)
     :producer-input-frontier
     (select-keys frontier [:frontier-id :frontier-digest :eligible-groups
                            :ineligible-occurrences])}))
(defn- canonical-candidates
  [{:keys [behavior source-passes producer-input-frontier]}]
  (let [remodel
        (mapv (fn [pass]
                (merge {:producer-kind :remodel-and-extract
                        :scope {:kind :source-pass :pass (:pass-id pass)
                                :container-names (vec (:selected-containers pass))}
                        :input-references
                        (into [(str "source-pass/" (:pass-id pass))]
                              (map #(str "container/" (:pass-id pass) "/" %)
                                   (:selected-containers pass)))}
                       behavior))
              source-passes)
        extraction
        (into [] (mapcat
                  (fn [pass]
                    (map (fn [container]
                           (merge {:producer-kind :extract-under-revision
                                   :scope {:kind :container-set :pass (:pass-id pass)
                                           :container-names [container]}
                                   :input-references
                                   [(str "source-pass/" (:pass-id pass))
                                    (str "container/" (:pass-id pass) "/" container)
                                    (str "model-spec-revision/"
                                         (:model-spec-revision-id pass))]}
                                  behavior))
                         (:selected-containers pass)))
                  source-passes))
        reconcile-refs (occurrence-references
                        producer-input-frontier
                        #{:accepted-concept :attributed-relationship})
        axiom-refs (occurrence-references producer-input-frontier #{:candidate-axiom})]
    (cond-> (vec (concat remodel extraction))
      (seq reconcile-refs)
      (conj (merge behavior {:producer-kind :reconcile-attributed-inputs
                             :scope {:kind :graph-wide :pass nil :container-names []}
                             :input-references reconcile-refs}))
      (seq axiom-refs)
      (conj (merge behavior {:producer-kind :apply-axioms
                             :scope {:kind :graph-wide :pass nil :container-names []}
                             :input-references axiom-refs})))))
(defn- candidate-shape [candidate]
  [(:producer-kind candidate) (:scope candidate) (:input-references candidate)])
(def candidate-keys
  [:producer-kind :behavior-id :behavior-version :scope :input-references
   :input-digest :semantic-recipe-version :semantic-recipe-digest])
(defn- collide [events producer-ids intervention-id digest]
  (mapv (fn [event]
          (cond
            (and (= :ontology/competency-question-producer-recorded (:event/type event))
                 (contains? producer-ids (:producer-id event)))
            (assoc event :semantic-recipe-digest digest)
            (and (= :ontology/competency-question-intervention-started (:event/type event))
                 (= intervention-id (:intervention-id event)))
            (assoc event :semantic-recipe-digest digest)
            :else event)) events))

(deftest frozen-producer-set-and-exhaustion-remain-honest-across-the-public-lifecycle
  (let [failed (h/with-async-test-context [ctx]
                 (lifecycle/record-later-failure-history! ctx "det207-failed"))
        claimed (h/with-async-test-context [ctx]
                  (lifecycle/record-claimed-completion-history! ctx "det207-claimed"))
        unrecovered-blocked
        (unrecovered/run-scenario! "det207-unrecovered" :recovered-after-focal)]
    (h/with-async-test-context [ctx]
      (let [related-evidence (atom nil)
            unrelated-evidence (atom nil)
            related-race
            (exhaustion/run-journey!
             ctx "det207-related-cas" 4
             (fn [{:keys [ctx fixture ontology-id scenario run-id run-trace-id
                          question-id question-text]}]
               (let [changed-input
                     (changed/changed-input! ctx fixture scenario "det207-related-cas")
                     trace-id (ownership/stable-uuid ["det207-related-cas" :late-evaluation])
                     execution (orc/execute ctx (:evaluation fixture)
                                            {:ontology-id ontology-id
                                             :question-text question-text}
                                            :tick-id trace-id
                                            :parent-tick-id run-trace-id)
                     reconciled
                     (ontology/reconcile-competency-question-evaluation!
                      ctx {:command/id (ownership/stable-uuid
                                        ["det207-related-cas" :late-command])
                           :run-id run-id :question-id question-id
                           :execution-trace-id trace-id})]
                 (reset! related-evidence
                         {:changed-input changed-input :execution execution
                          :reconciled reconciled :trace-id trace-id}))))
            unrelated-race
            (exhaustion/run-journey!
             ctx "det207-unrelated-cas" 4
             (fn [{:keys [ctx]}]
               (reset!
                unrelated-evidence
                (ontology/create-ontology!
                 ctx {:command/id (ownership/stable-uuid ["det207-unrelated-cas" :other])
                      :name "DET207 unrelated CAS event" :scope :custom}))))
            rejected (exhaustion/run-journey! ctx "det207-not-exhausted" 3)
            accepted (exhaustion/run-journey! ctx "det207-exhausted" 4)
            system-blocked (system-failure/run-journey! ctx "det207-system-failure" true)
            unresolved-blocked (unresolved/run-journey! ctx "det207-unresolved" true)
            evaluation (:latest-evaluation accepted)
            catalog (:producer-catalog evaluation)
            producers (:latest-producers accepted)
            events (get-in accepted [:after :events])
            raw-catalog (one (raw-for events :ontology/competency-question-producer-catalog-recorded
                                      :catalog-id (:catalog-id catalog)))
            raw-producers (raw-for events :ontology/competency-question-producer-recorded
                                   :catalog-id (:catalog-id catalog))
            raw-exclusions (raw-for events :ontology/competency-question-producer-excluded
                                    :catalog-id (:catalog-id catalog))
            all-raw-catalogs
            (filterv #(and (= :ontology/competency-question-producer-catalog-recorded
                              (:event/type %))
                           (= (:run-id accepted) (:run-id %))
                           (= (:question-id accepted) (:question-id %)))
                     events)
            all-raw-producers
            (filterv #(and (= :ontology/competency-question-producer-recorded
                              (:event/type %))
                           (= (:run-id accepted) (:run-id %))
                           (= (:question-id accepted) (:question-id %)))
                     events)
            question (get-in accepted [:after :question])
            replayed (replay-question events (:run-id accepted) (:question-id accepted))
            nested (one (filterv #(= (:question-id accepted) (:question-id %))
                                 (get-in accepted [:after :run :questions])))
            run (get-in accepted [:after :run])
            frontier (:producer-input-frontier evaluation)
            source-passes (ontology/get-source-passes ctx (:run-id accepted))
            model-outputs (ontology/get-attributed-model-outputs ctx (:run-id accepted))
            root-tick (orc/get-tick ctx (:execution-trace-id run))
            raw-root-start
            (one (raw-for events :sheet/tree-tick-started
                          :tick-id (:execution-trace-id run)))
            behavior {:behavior-id (str (:sheet-id root-tick))
                      :behavior-version (str (:version-number raw-root-start))}
            policy-input (canonical-policy-input run question evaluation frontier
                                                 source-passes model-outputs behavior)
            expected-candidates
            (mapv
             (fn [candidate]
               (let [candidate (assoc candidate
                                      :input-digest
                                      (sha256 [policy-input (candidate-shape candidate)])
                                      :semantic-recipe-version "semantic-recipe-v1")
                     recipe-producer
                     (assoc candidate :run (:run-id accepted)
                            :question (:question-id accepted)
                            :evidence-gap (:evidence-gap evaluation))]
                 (assoc candidate :semantic-recipe-digest
                        (orc/canonical-content-hash (body frontier recipe-producer)))))
             (canonical-candidates policy-input))
            frozen-references
            (set (mapcat :occurrence-references
                         (concat (:eligible-groups frontier)
                                 (:ineligible-occurrences frontier))))
            available (one (filterv #(= :available (:status %))
                                    (:latest-producers rejected)))
            completed (first (filter #(= :completed (:status %))
                                     (:latest-producers rejected)))
            intervention (one (filterv #(= (:producer-id completed) (:producer-id %))
                                       (get-in rejected [:before :question :interventions])))
            collision-digest (apply str (repeat 64 "c"))
            collision-inputs (atom [])
            collided-question
            (with-redefs [orc/canonical-content-hash
                          (fn [value] (swap! collision-inputs conj value) collision-digest)]
              (replay-question
               (collide (get-in rejected [:before :events])
                        (set (keep :producer-id [completed available]))
                        (:intervention-id intervention) collision-digest)
               (:run-id rejected) (:question-id rejected)))
            collided-available (one (filterv #(= (:producer-id available) (:producer-id %))
                                             (:producers collided-question)))
            related-latest (peek (get-in related-race [:after :question :evaluations]))
            related-late-facts
            (filterv #(and (= :ontology/competency-question-evaluated (:event/type %))
                           (= (:trace-id @related-evidence) (:execution-trace-id %)))
                     (get-in related-race [:after :events]))
            unrelated-created-id (:ontology-id @unrelated-evidence)
            unrelated-created-facts
            (filterv #(and (= :ontology/ontology-created (:event/type %))
                           (= unrelated-created-id (:ontology-id %)))
                     (get-in unrelated-race [:after :events]))
            failed-proof (lifecycle/exact-recipe-proof
                          (:baseline-evaluation failed) (:baseline-producer failed)
                          (:later-evaluation failed) (:later-producer failed))
            claimed-proof (lifecycle/exact-recipe-proof
                           (:baseline-evaluation claimed) (:baseline-producer claimed)
                           (:later-evaluation claimed) (:later-producer claimed))]
        (testing "1 policy id" (is (= (:question-producer-policy-id run) (:policy-id catalog))))
        (testing "2 policy version" (is (= (:question-producer-policy-version run) (:policy-version catalog))))
        (testing "3 frontier run" (is (= (:run-id accepted) (:run frontier))))
        (testing "4 frontier Question" (is (= (:question-id accepted) (:question frontier))))
        (testing "5 frontier Evaluation trace" (is (= (:execution-trace evaluation) (:evaluation-trace frontier))))
        (testing "6 Evaluation/catalog frontier identity"
          (is (= (:frontier-id frontier) (:input-frontier-id catalog))))
        (testing "7 exact server snapshot"
          (is (and (= close-success/expected-v1-producer-rows
                      (mapv (juxt :producer-kind #(get-in % [:scope :kind])) producers))
                   (= (mapv #(select-keys % candidate-keys) expected-candidates)
                      (mapv #(select-keys % candidate-keys) raw-producers)))))
        (testing "8 exact v1 coordinate expansion"
          (is (= (mapv #(select-keys % [:producer-kind :behavior-id
                                        :behavior-version :scope :input-references])
                       expected-candidates)
                 (mapv #(select-keys % [:producer-kind :behavior-id
                                        :behavior-version :scope :input-references])
                       producers))))
        (testing "9 replay-stable identity and order"
          (is (= (mapv :producer-id producers)
                 (mapv :producer-id (get-in (peek (:evaluations replayed))
                                            [:producer-catalog :producers])))))
        (testing "10 complete candidates and exclusions"
          (is (and (= (mapv :producer-id producers) (mapv :producer-id raw-producers))
                   (= {:available 4} (frequencies (map :status raw-producers)))
                   (empty? raw-exclusions)
                   (empty? (:producer-exclusions evaluation))
                   (= 5 (count all-raw-catalogs))
                   (= 20 (count all-raw-producers)
                      (count (set (map :producer-id all-raw-producers))))
                   (= {:available 20}
                      (frequencies (map :status all-raw-producers))))))
        (testing "11 frozen digests"
          (is (and (= (sha256 policy-input) (:input-digest raw-catalog))
                   (= (sha256 {:candidates expected-candidates :exclusions []})
                      (:result-digest raw-catalog))
                   (= (select-keys raw-catalog [:input-digest :result-digest])
                      (select-keys catalog [:input-digest :result-digest])))))
        (testing "12 versioned canonical recipes"
          (is (and (every? #(and (= "semantic-recipe-v1" (:semantic-recipe-version %))
                                 (re-matches #"sha256:[0-9a-f]{64}"
                                             (:semantic-recipe-digest %)))
                           producers)
                   (= (mapv #(orc/canonical-content-hash (body frontier %)) producers)
                      (mapv :semantic-recipe-digest producers))
                   (= (:expected-digest failed-proof)
                      (get-in failed [:baseline-producer :semantic-recipe-digest])
                      (get-in failed [:later-producer :semantic-recipe-digest])))))
        (testing "13 only frozen exactly-resolved references"
          (is (and (= frozen-references
                      (set (filter uuid? (mapcat :input-references producers))))
                   (every?
                    (fn [producer]
                      (every? #(= 1 (count (reference-matches frontier %)))
                              (filter uuid? (:input-references producer))))
                    producers)
                   (every? some? (map #(body frontier %) producers)))))
        (testing "14 digest collision is index-only"
          (is (and (seq @collision-inputs)
                   (not= (body (:producer-input-frontier (:latest-evaluation rejected)) completed)
                         (body (:producer-input-frontier (:latest-evaluation rejected)) available))
                   (= :available (:status collided-available)))))
        (testing "15 exact completion carries in both temporal orders"
          (is (and (java.util.Arrays/equals ^bytes (:baseline-bytes failed-proof)
                                           ^bytes (:later-bytes failed-proof))
                   (java.util.Arrays/equals ^bytes (:baseline-bytes claimed-proof)
                                           ^bytes (:later-bytes claimed-proof))
                   (= {:completed 20} (frequencies (map :status (:producers question)))))))
        (testing "16 changed/non-available recipes do not inherit"
          (is (and (= [:failed :claimed]
                      [(:status (one (filterv #(= (:producer-id (:later-producer failed)) (:producer-id %))
                                          (get-in failed [:question-after :producers]))))
                  (:status (one (filterv #(= (:producer-id (:later-producer claimed)) (:producer-id %))
                                          (get-in claimed [:question-after :producers]))))])
                   (= :success (get-in @related-evidence [:execution :status]))
                   (nil? (::anom/category (:reconciled @related-evidence)))
                   (some #(= :available (:status %))
                         (get-in related-race [:after :question :producers])))))
        (testing "17 completion derives from durable Intervention completion"
          (is (and (= 4 (count (:completion-events accepted)))
                   (every? :completed-at (:interventions question)))))
        (testing "18 exact latest exhaustion gates Close"
          (is (and (= ::anom/conflict (::anom/category (:result rejected)))
                   (= "Competency question is not eligible for automatic Close: latest-producer-catalog-not-frozen-and-exhausted"
                      (::anom/message (:result rejected)))
                   (= (:before rejected) (:after rejected))
                   (= "Competency question is not eligible for automatic Close: question-system-failure"
                      (::anom/message (:close-result system-blocked)))
                   (= "Competency question is not eligible for automatic Close: unresolved-producer-input-intake"
                      (::anom/message (:close-result unresolved-blocked)))
                   (= "Competency question is not eligible for automatic Close: unrecovered-producer-input-intake-failure"
                      (::anom/message (:close-result unrecovered-blocked)))
                   (= ::anom/conflict (::anom/category (:result related-race)))
                   (empty? (:close-events related-race))
                   (nil? (get-in related-race [:after :question :answerable-by-landed-graph]))
                   (= 1 (count related-late-facts))
                   (= (:trace-id @related-evidence) (:execution-trace related-latest))
                   (not= (:evaluation-id (:latest-evaluation related-race))
                         (:evaluation-id related-latest))
                   (= {:completed 3 :available 1}
                      (frequencies
                       (map :status (get-in related-latest
                                           [:producer-catalog :producers]))))
                   (nil? (::anom/category (:result unrelated-race)))
                   (nil? (::anom/category @unrelated-evidence))
                   (= 1 (count unrelated-created-facts))
                   (= 1 (count (:close-events unrelated-race)))
                   (nil? (::anom/category (:result accepted)))
                   (= 1 (count (:close-events accepted)))
                   (= question nested replayed))))))))
