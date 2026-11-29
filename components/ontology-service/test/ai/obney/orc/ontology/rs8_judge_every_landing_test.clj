(ns ai.obney.orc.ontology.rs8-judge-every-landing-test
  "CV-D (decision C3', revising C1's landing and C3's 'never on a landing') —
   `specs/ontology.allium`'s `DomainFamilyMergeIsJudged` revised: no task
   enters an existing domain family without the merge judge. The three
   paths that used to land UNJUDGED (a tenant-wide canonical-label match, a
   shape's own existing per-parent child label, and a match/walk-down that
   REACHES a family) now only PROPOSE a family; `nearest-families` always
   shows the judge the proposed family (fetching it directly when the
   hybrid search did not surface it, never dropping it for the bound); a
   reached family is judged as a match on its OWN parent shape
   (`JudgeReachedDomainFamily`) — never mints under the family itself. A
   `:new` verdict whose derived identity collides with an EXISTING family's
   identity defers `:label-taken` instead of silently re-minting it.

   Companion to rs2 (pure classifier), rs7-newborn-reach (the three reach
   routes) and rs7-domain-family-merge (the merge seam itself) — those
   files' existing 'a landing is unjudged' tests are updated in place to
   declare the judge's verdict explicitly (see their own diffs); this file
   holds CV-D's OWN new obligations: the proposed-family guarantee on
   `nearest-families`, the identity-collision guard, and a reached family's
   :new verdict minting under its PARENT, never under the family."
  (:require [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.commands :as commands]
            [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.test-helpers :as th]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.ontology.late-interaction :as li]
            [ai.obney.ontology.index-store :as index-store]))


(defn- tree-class-candidate
  [id fitness & {:keys [domain-coverage domain-label domain-reasoning]}]
  {:content "x" :score fitness :rank 1
   :document-id (str id)
   :document-metadata {:granularity :tree-class :target-id (str id) :confidence 1.0}
   :reasoning "principle-shaped fit"
   :fitness-score fitness
   :rerank-source :reranker
   :domain-coverage domain-coverage
   :domain-label domain-label
   :domain-reasoning domain-reasoning})

(defn- expected-domain-child-id
  "Mirrors the production `stable-domain-child-identity` derivation."
  [parent-id canonical-label]
  (java.util.UUID/nameUUIDFromBytes
    (.getBytes (str "domain-child:" parent-id ":" canonical-label) "UTF-8")))

(defn- family-concept [label]
  {:label label :provenance {:kind :agent-authored}})


(deftest label-proposal-new-verdict-mints-under-the-shape-with-a-different-identity
  (testing "a tenant-wide family already carries the judged label under a
            DIFFERENT parent (proposed, shown to the judge); the judge says
            :new -> mints under THIS shape, a distinct identity from the
            proposed family's own"
    (let [class-id (random-uuid) other-shape (random-uuid) family-f-id (random-uuid)
          candidate (tree-class-candidate class-id 0.95
                      :domain-coverage :partial
                      :domain-label "Recipe Scaling"
                      :domain-reasoning "Shares subject matter but not the output kind.")
          expected-id (expected-domain-child-id class-id "recipe-scaling")
          merge-calls (atom [])]
      (with-redefs [ontology/search-descriptions (fn [_ _] [candidate])
                    queries/get-consolidation-total* (fn [_ _ _] 0)]
        (let [r (ontology/classify-task
                 {:domain-children-fn (fn [_ _] [])
                  :domain-families-fn (fn [_] [{:target-id family-f-id
                                                :domain-label "recipe-scaling"
                                                :parent-id other-shape}])
                  :domain-family-parent-fn (fn [_ _] nil)
                  :domain-merge-fn (fn [_ q] (swap! merge-calls conj q) {:kind :new})}
                 {:task-signature "x" :threshold 0.7})]
          (is (= 1 (count @merge-calls)) "the label proposal was judged")
          (is (= family-f-id (:proposed (first @merge-calls)))
              "the proposed family rode on the query")
          (is (= :mint-domain-child (:assigned-via r)))
          (is (= expected-id (:assigned-tree-id r)))
          (is (not= family-f-id (:assigned-tree-id r)))
          (is (= class-id (:parent-tree-id r)))
          (is (true? (:was-fresh-mint? r))))))))

(deftest label-proposal-new-verdict-with-colliding-identity-defers-label-taken
  (testing "the SAME shape already has a family at the EXACT identity this
            mint would derive (this shape + this canonical label) — the
            judge nonetheless says :new; the derived identity collision is
            caught and the mint defers :label-taken instead of re-minting"
    (let [class-id (random-uuid)
          colliding-id (expected-domain-child-id class-id "recipe-scaling")
          candidate (tree-class-candidate class-id 0.95
                      :domain-coverage :partial
                      :domain-label "Recipe Scaling"
                      :domain-reasoning "Shares subject matter but not the output kind.")]
      (with-redefs [ontology/search-descriptions (fn [_ _] [candidate])
                    queries/get-consolidation-total* (fn [_ _ _] 0)]
        (let [r (ontology/classify-task
                 {:domain-children-fn (fn [_ _] [])
                  :domain-families-fn (fn [_] [{:target-id colliding-id
                                                :domain-label "recipe-scaling"
                                                :parent-id class-id}])
                  :domain-family-parent-fn (fn [_ id] (when (= id colliding-id)
                                                        {:parent-id class-id
                                                         :domain-label "recipe-scaling"}))
                  :domain-merge-fn (fn [_ _] {:kind :new})}
                 {:task-signature "x" :threshold 0.7})]
          (is (= :label-taken (get-in r [:domain-deferral :reason])))
          (is (= :domain (get-in r [:domain-deferral :axis])))
          (is (not= :mint-domain-child (:assigned-via r)) "no re-mint of an existing identity")
          (is (not= colliding-id (:assigned-tree-id r)))
          (is (= {:kind :new} (:merge-verdict r)) "the raw verdict is still carried for RS-3"))))))


(deftest a-family-labeled-top-1-mints-under-itself-not-a-rewritten-parent
  (testing "top-1's own id happens to be one :domain-family-parent-fn calls a
            family (an input production can no longer construct since C5') —
            a :new verdict mints a child under THAT id directly; there is no
            more rewrite to any 'family's own parent shape'"
    (let [family-id (random-uuid) family-parent-id (random-uuid)
          candidate (tree-class-candidate family-id 0.95
                      :domain-coverage :partial
                      :domain-label "Ultra Distance Coaching"
                      :domain-reasoning "A distinct domain from the family's own.")
          expected-id (expected-domain-child-id family-id "ultra-distance-coaching")]
      (with-redefs [ontology/search-descriptions (fn [_ _] [candidate])
                    queries/get-consolidation-total* (fn [_ _ _] 0)]
        (let [r (ontology/classify-task
                 {:domain-children-fn (fn [_ _] [])
                  :domain-families-fn (fn [_] [])
                  :domain-family-parent-fn
                  (fn [_ id] (when (= id family-id)
                              {:parent-id family-parent-id :domain-label "marathon-training-plan"}))
                  :domain-merge-fn (fn [_ _] {:kind :new})}
                 {:task-signature "x" :threshold 0.7})]
          (is (= :mint-domain-child (:assigned-via r)))
          (is (= expected-id (:assigned-tree-id r)))
          (is (= family-id (:parent-tree-id r))
              "minted under top-1's own id directly — no rewrite to any other parent")
          (is (true? (:was-fresh-mint? r))))))))


(defn- mint-command [parent-id child-id label]
  {:command/name :classification/mint-domain-child
   :command/id (random-uuid)
   :command/timestamp (time/now)
   :parent-tree-id parent-id
   :child-tree-id child-id
   :domain-label label
   :source-sheet-id (random-uuid)
   :source-tick-id (random-uuid)
   :source-node-id (random-uuid)})

(defn- dispatch! [ctx command]
  (cp/process-command (assoc ctx :command command)))

(defn- with-family-index
  "The context with the family index of full descriptions, encoded by the late-interaction `model`."
  [ctx model]
  (assoc ctx :ontology/store-id (random-uuid)
         :ontology/index-store (index-store/directory-index-store
                                (.toFile (java.nio.file.Files/createTempDirectory "family-index-" (make-array java.nio.file.attribute.FileAttribute 0))))
         :ontology/indexes {logic/family-index-id (logic/family-index-definition model)}))

(defn- signed-model
  "Texts naming \"unrelated\" point away from every query; all others point toward it."
  []
  (let [rows (fn [t] [(float-array (if (re-find #"unrelated" (str t)) [-1.0 0.0] [1.0 0.0]))])]
    (reify li/LateInteractionModel
      (model-id [_] "fixture-signed")
      (encode-documents [_ texts] (mapv (fn [t] [{:rows (rows t) :skip (boolean-array 1)}]) texts))
      (encode-query [_ t] {:rows (rows t)}))))

(defn- born! [ctx parent child label description]
  (cp/process-command (assoc ctx :command (assoc (mint-command parent child label) :birth-description description))))

(deftest nearest-families-always-includes-the-proposed-family-even-when-omitted
  (testing "the search surfaces 6 OTHER families (more than the default bound of 5) and never
            the proposed one -> nearest-families still returns the proposed family, at the
            bound (5), with one of the 'other' candidates dropped to make room"
    (th/with-test-context [base]
      (let [ctx (with-family-index (assoc base :command-registry (cp/global-command-registry)) (signed-model))
            shape (random-uuid) elsewhere (random-uuid) proposed-id (random-uuid)
            other-ids (vec (repeatedly 6 random-uuid))]
        (doseq [[i id] (map-indexed vector other-ids)]
          (born! ctx shape id (str "other-" i) (str "A family close to the task, number " i)))
        (born! ctx elsewhere proposed-id "proposed-family" "An unrelated family")
        (let [found (logic/nearest-families ctx {:signature "x" :reasoning "y"
                                                 :ranking [{:document-metadata {:granularity :tree-class :target-id shape}}]
                                                 :proposed proposed-id})]
          (is (= 5 (count found)) "still bounded by merge-candidate-count")
          (is (= proposed-id (:id (first found)))
              "the proposed family is present even though the search never ranked it")
          (is (not (every? (set other-ids) (map :id found)))))))))

(deftest nearest-families-does-not-duplicate-an-already-shown-proposed-family
  (testing "when the search DID surface the proposed family, it is not inserted a second time"
    (th/with-test-context [base]
      (let [ctx (with-family-index (assoc base :command-registry (cp/global-command-registry)) (signed-model))
            shape (random-uuid) proposed-id (random-uuid)]
        (born! ctx shape proposed-id "proposed-family" "A family close to the task")
        (let [found (logic/nearest-families ctx {:signature "x" :reasoning "y"
                                                 :ranking [{:document-metadata {:granularity :tree-class :target-id shape}}]
                                                 :proposed proposed-id})]
          (is (= [proposed-id] (mapv :id found)) "shown once"))))))


(defn- concept-created-count [ctx]
  (count (into [] (es/read (:event-store ctx)
                           {:tenant-id (:tenant-id ctx)
                            :types #{:ontology/concept-created}}))))

(defn- assign-command [result]
  (merge {:command/name :classification/assign-task-class
          :command/id (random-uuid)
          :command/timestamp (time/now)
          :source-sheet-id (random-uuid)
          :source-tick-id (random-uuid)
          :source-node-id (random-uuid)}
         (select-keys result [:assigned-tree-id :confidence :top-candidates :reasoning
                              :was-fresh-mint? :parent-tree-id :ranked-candidates
                              :assigned-via :outcome :domain-verdict :domain-label
                              :domain-children-considered :domain-deferral
                              :domain-selection :merge-verdict])))

(deftest exact-label-landing-is-judged-records-verdict-and-creates-no-concept
  (testing "a REAL minted family carries label recipe-scaling; a second task
            on a DIFFERENT shape whose OWN judged label canonicalises to the
            EXACT SAME string is now JUDGED (call count 1, was 0 before this
            bundle) before it lands; no new concept, the verdict carried on
            the classified event"
    (th/with-test-context [base]
      (let [ctx (assoc base :command-registry (cp/global-command-registry))
            family-parent-id (random-uuid)
            family-id (random-uuid)
            other-shape-id (random-uuid)
            candidate (tree-class-candidate other-shape-id 0.95
                        :domain-coverage :partial
                        :domain-label "Recipe Scaling"
                        :domain-reasoning "Shares subject matter but not the output kind.")]
        (dispatch! ctx (mint-command family-parent-id family-id "recipe-scaling"))
        (let [baseline (concept-created-count ctx)
              merge-calls (atom [])
              result (with-redefs [ontology/search-descriptions (fn [_ _] [candidate])
                                   queries/get-consolidation-total* (fn [_ _ _] 0)]
                       (ontology/classify-task
                        (assoc ctx :domain-merge-fn (fn [_ q] (swap! merge-calls conj q) {:kind :same :family family-id}))
                        {:task-signature "batch scaling of recipe quantities"
                         :threshold 0.7}))
              cmd-result (dispatch! ctx (assign-command result))
              events (:command-result/events cmd-result)
              classified-ev (some #(when (= :classification/task-classified (:event/type %)) %) events)]
          (is (= 1 (count @merge-calls))
              "the exact-label landing is now JUDGED — this is the core CV-D flip")
          (is (= family-id (:proposed (first @merge-calls)))
              "the tenant-wide label match rode as the proposed family")
          (is (= :land-on-domain-child (:assigned-via result)))
          (is (= family-id (:assigned-tree-id result)))
          (is (= family-parent-id (:parent-tree-id result)))
          (is (= baseline (concept-created-count ctx)) "a landing records NO new concept")
          (is (some? classified-ev))
          (is (= {:kind :same :family family-id} (:merge-verdict classified-ev))))))))

(deftest a-covered-seed-match-is-never-pulled-into-a-family-by-its-label
  (let [seed-id (random-uuid) fam-id (random-uuid) fam-parent (random-uuid)
        calls (atom 0)
        seed (tree-class-candidate seed-id 1.0
               :domain-coverage :covered
               :domain-label "legal-contract-risk-audit"
               :domain-reasoning "The seed covers this task.")]
    (with-redefs [ontology/search-descriptions (fn [_ _] [seed])
                  queries/get-consolidation-total* (fn [_ _ _] 0)]
      (let [r (ontology/classify-task
               {:domain-families-fn (fn [_] [{:target-id fam-id :domain-label "legal-contract-risk-audit"
                                              :parent-id fam-parent}])
                :domain-children-fn (fn [_ _] [])
                :domain-family-parent-fn (fn [_ id] (when (= id fam-id) {:parent-id fam-parent :domain-label "legal-contract-risk-audit"}))
                :domain-merge-fn (fn [_ _] (swap! calls inc) {:kind :same :family fam-id})}
               {:task-signature "review this NDA for legal issues" :threshold 0.7})]
        (is (= :match (:assigned-via r)))
        (is (= seed-id (:assigned-tree-id r)) "the task stays on the curated seed")
        (is (= 0 @calls) "no judge call on a covered match")))))
