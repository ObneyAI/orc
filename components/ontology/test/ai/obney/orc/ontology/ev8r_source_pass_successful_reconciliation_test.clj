(ns ai.obney.orc.ontology.ev8r-source-pass-successful-reconciliation-test
  "DET-E2E-228/229/230/231/232/233/234 propagated contracts for SourcePass reconciliation.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.

   Stable success obligation (credited once across the first two tracers):
   - rule-success.ReconcileSettledSourcePassWithLandedConcepts

   DET-E2E-229 is a no-new-obligation mixed-settlement acceptance guard.

   DET-E2E-230 covers:
   - rule-failure.ReconcileSettledSourcePassWithLandedConcepts.1

   DET-E2E-231 proposes coverage for:
   - rule-failure.ReconcileSettledSourcePassWithLandedConcepts.3

   DET-E2E-232 proposes coverage for:
   - rule-failure.ReconcileSettledSourcePassWithLandedConcepts.4

   DET-E2E-233 proposes coverage for:
   - rule-failure.ReconcileSettledSourcePassWithLandedConcepts.2

   DET-E2E-234 proposes coverage for:
   - rule-failure.CompleteEvolverRun.9
   - invariant.CompleteRunHasNoOpenReview"
  (:require [ai.obney.grain.event-store-v3.interface.schemas :as event-store-schema]
            [ai.obney.grain.schema-util.interface :as schema-util]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test
             :as ev8]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [malli.core :as m]))

(def reconciliation-event :ontology/source-pass-reconciled)

(def existing-settlement-event-types
  #{:ontology/concept-draft-recorded
    :ontology/concept-created
    :ontology/accepted-draft-contribution-recorded})

(defn- events-of-type [events event-type]
  (filterv #(= event-type (:event/type %)) events))

(defn- events-after [prior-event-ids events]
  (filterv #(not (contains? prior-event-ids (:event/id %))) events))

(defn- without-store-envelope [event]
  (dissoc event :event/id :event/timestamp))

(defn- owning-transactions [events event-id]
  (filterv #(and (= :grain/tx (:event/type %))
                 (contains? (:event-ids %) event-id))
           events))

(deftest settled-source-pass-with-one-landed-concept-reconciles
  (testing "the final public draft reconciliation derives SourcePass outcome and counts"
    (h/with-async-test-context [ctx]
      (#'ev8/publish-malformed-extraction-fixture!
       ctx 'author-one-wellformed-draft)
      (let [ontology-id (#'ev8/create-ontology! ctx)
            run-id (random-uuid)
            execution
            (ontology/run-evolution!
             ctx (#'ev8/run-request ontology-id run-id))
            attempt-ready?
            (h/settle-until!
             #(= 1 (count (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id)))))
             :timeout-ms 5000)
            run-before (ontology/get-evolver-run ctx run-id)
            pass-before (first (ontology/get-source-passes ctx run-id))
            attempt (first (:extraction-attempts pass-before))
            history-before (vec (h/read-all-events ctx))
            prior-event-ids (into #{} (map :event/id) history-before)
            result
            (ontology/reconcile-attributed-concept-drafts!
             ctx {:attempt-id (:attempt-id attempt)})
            returned-events (vec (:events result))
            returned-event-frequencies (frequencies (map :event/type returned-events))
            returned-existing-events
            (filterv #(contains? existing-settlement-event-types (:event/type %))
                     returned-events)
            returned-reconciliations
            (events-of-type returned-events reconciliation-event)
            returned-reconciliation (first returned-reconciliations)
            history-after (vec (h/read-all-events ctx))
            history-delta (events-after prior-event-ids history-after)
            durable-reconciliations
            (events-of-type history-delta reconciliation-event)
            durable-reconciliation (first durable-reconciliations)
            reconciliation-transactions
            (owning-transactions history-delta
                                 (:event/id durable-reconciliation))
            reconciliation-transaction (first reconciliation-transactions)
            reconciliation-event-ids (:event-ids reconciliation-transaction)
            durable-domain-events
            (filterv #(contains? reconciliation-event-ids (:event/id %))
                     history-delta)
            durable-event-frequencies
            (frequencies
             (map :event/type
                  (cond-> durable-domain-events
                    reconciliation-transaction (conj reconciliation-transaction))))
            durable-existing-events
            (filterv #(contains? existing-settlement-event-types (:event/type %))
                     durable-domain-events)
            transactions-owning-command-events
            (filterv #(and (= :grain/tx (:event/type %))
                           (seq (set/intersection reconciliation-event-ids
                                                  (:event-ids %))))
                     history-delta)
            pass-after (first (ontology/get-source-passes ctx run-id))
            drafts-after (ontology/get-concept-drafts ctx run-id)
            contributions-after
            (ontology/get-accepted-draft-contributions ctx run-id)
            concepts-after
            (ontology/get-concepts ctx {:ontology-id ontology-id})
            reconciliation-schema
            (get @schema-util/registry* reconciliation-event)]
        ;; Reach the rule only through accepted public Grain/ORC operations.
        (is (= :success (:status execution)) (pr-str execution))
        (is attempt-ready? "the selected Container attempt must be projected")
        (is (= :running (:lifecycle run-before)))
        (is (= {:selection-recorded true
                :selected-containers ["people"]
                :outcome :pending
                :drafts-extracted 0
                :concepts-committed 0}
               (select-keys pass-before
                            [:selection-recorded :selected-containers :outcome
                             :drafts-extracted :concepts-committed])))
        (is (= 1 (count (:extraction-attempts pass-before)))
            "the only selected Container has exactly one terminal attempt")
        (is (= {:outcome :succeeded :drafts-produced 1}
               (select-keys attempt [:outcome :drafts-produced])))
        (is (= "people" (:container-key attempt)))
        (is (string? (:completed-at attempt)))
        (is (empty? (ontology/get-concept-drafts
                     (assoc ctx :tenant-id (random-uuid)) run-id))
            "the fixture cannot borrow settlement evidence across tenants")

        ;; The caller submits only the accepted attempt identity. The command
        ;; derives one accepted distinct Concept and the pass-wide counters.
        (is (nil? (::anom/category result)) (pr-str result))
        (is (= {:ontology/concept-draft-recorded 1
                :ontology/concept-created 1
                :ontology/accepted-draft-contribution-recorded 1}
               (frequencies (map :event/type returned-existing-events)))
            (pr-str returned-events))
        (is (every? (fn [event]
                      (when-let [schema (get @schema-util/registry*
                                             (:event/type event))]
                        (m/validate schema event)))
                    returned-existing-events)
            "all three pre-existing appendable facts remain schema-valid")
        (is (= {:ontology/concept-draft-recorded 1
                :ontology/concept-created 1
                :ontology/accepted-draft-contribution-recorded 1
                :ontology/source-pass-reconciled 1}
               returned-event-frequencies)
            "the public result is the complete four-fact transaction")
        (is (= 1 (count returned-reconciliations))
            (str "expected one returned SourcePass reconciliation: "
                 (pr-str returned-events)))
        (is (= {:run-id run-id
                :pass-id (:pass-id pass-before)
                :outcome :reconciled
                :drafts-extracted 1
                :concepts-committed 1}
               (select-keys returned-reconciliation
                            [:run-id :pass-id :outcome :drafts-extracted
                             :concepts-committed])))
        (is (string? (:reconciled-at returned-reconciliation)))
        (is (= #{:event/type :event/tags :run-id :pass-id :outcome
                 :drafts-extracted :concepts-committed :reconciled-at}
               (set (keys returned-reconciliation)))
            "the server-derived reconciliation fact has an exact closed body")
        (is (= 1 (count durable-reconciliations))
            (str "expected one durable SourcePass reconciliation: "
                 (pr-str history-delta)))
        (is (= returned-reconciliation
               (without-store-envelope durable-reconciliation))
            "Grain adds only the durable ID/timestamp envelope")
        (is (and reconciliation-schema
                 returned-reconciliation
                 (m/validate reconciliation-schema returned-reconciliation))
            (pr-str (when reconciliation-schema
                      (m/explain reconciliation-schema
                                 returned-reconciliation))))
        (is (and durable-reconciliation
                 (m/validate ::event-store-schema/event
                             durable-reconciliation))
            (pr-str durable-reconciliation))
        (is (= #{[:ontology ontology-id]
                 [:evolution-run run-id]
                 [:source-pass (:pass-id pass-before)]}
               (:event/tags durable-reconciliation))
            "the reconciliation fact has exact Ontology, Run and SourcePass ownership")
        (is (= {:ontology/concept-draft-recorded 1
                :ontology/concept-created 1
                :ontology/accepted-draft-contribution-recorded 1}
               (frequencies (map :event/type durable-existing-events)))
            (pr-str history-delta))
        (is (every? #(m/validate ::event-store-schema/event %)
                    durable-existing-events)
            "all three pre-existing durable facts retain valid Grain envelopes")
        (is (= {:ontology/concept-draft-recorded 1
                :ontology/concept-created 1
                :ontology/accepted-draft-contribution-recorded 1
                :ontology/source-pass-reconciled 1
                :grain/tx 1}
               durable-event-frequencies)
            "the durable delta is exactly four domain facts and one transaction")
        (is (= returned-events
               (mapv without-store-envelope durable-domain-events))
            "the complete returned vector equals the durable vector minus Grain envelopes")
        (is (= 1 (count reconciliation-transactions))
            (pr-str history-delta))
        (is (= 1 (count transactions-owning-command-events))
            "no other transaction owns any fact returned by this command")
        (is (= (set (map :event/id durable-domain-events))
               reconciliation-event-ids)
            "one command transaction atomically owns every reconciliation fact")

        ;; One evaluated occurrence and one accepted distinct Concept are the
        ;; server-derived SourcePass counters; no systemic path was exercised.
        (is (= 1 (count drafts-after)) (pr-str drafts-after))
        (is (= 1 (count contributions-after)) (pr-str contributions-after))
        (is (= 1 (count (set (map :concept contributions-after))))
            (pr-str contributions-after))
        (is (= 1 (count concepts-after)) (pr-str concepts-after))
        (is (empty? (events-of-type
                     history-delta
                     :ontology/source-pass-systemic-malformation-failed))
            "the single accepted draft is below and outside systemic failure")
        (is (= (assoc pass-before
                      :outcome :reconciled
                      :drafts-extracted 1
                      :concepts-committed 1)
               pass-after)
            "the complete public SourcePass projection changes only as specified")))))

(deftest mixed-accepted-and-non-systemic-quarantined-occurrences-reconcile
  (testing "two evaluated occurrences settle to one accepted distinct Concept and one open Review"
    (h/with-async-test-context [ctx]
      (#'ev8/publish-malformed-extraction-fixture! ctx)
      (let [ontology-id (#'ev8/create-ontology! ctx)
            run-id (random-uuid)
            execution
            (ontology/run-evolution!
             ctx (#'ev8/run-request ontology-id run-id))
            attempt-ready?
            (h/settle-until!
             #(= 1 (count (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id)))))
             :timeout-ms 5000)
            run-before (ontology/get-evolver-run ctx run-id)
            pass-before (first (ontology/get-source-passes ctx run-id))
            attempt (first (:extraction-attempts pass-before))
            history-before (vec (h/read-all-events ctx))
            prior-event-ids (into #{} (map :event/id) history-before)
            result
            (ontology/reconcile-attributed-concept-drafts!
             ctx {:attempt-id (:attempt-id attempt)})
            returned-events (vec (:events result))
            returned-event-frequencies (frequencies (map :event/type returned-events))
            returned-reconciliations
            (events-of-type returned-events reconciliation-event)
            returned-reconciliation (first returned-reconciliations)
            history-after (vec (h/read-all-events ctx))
            history-delta (events-after prior-event-ids history-after)
            durable-reconciliations
            (events-of-type history-delta reconciliation-event)
            durable-reconciliation (first durable-reconciliations)
            reconciliation-transactions
            (owning-transactions history-delta
                                 (:event/id durable-reconciliation))
            reconciliation-transaction (first reconciliation-transactions)
            reconciliation-event-ids (:event-ids reconciliation-transaction)
            durable-command-events
            (filterv #(contains? reconciliation-event-ids (:event/id %))
                     history-delta)
            transactions-owning-command-events
            (filterv #(and (= :grain/tx (:event/type %))
                           (seq (set/intersection reconciliation-event-ids
                                                  (:event-ids %))))
                     history-delta)
            drafts-after (ontology/get-concept-drafts ctx run-id)
            quarantines-after (ontology/get-draft-quarantines ctx run-id)
            contributions-after
            (ontology/get-accepted-draft-contributions ctx run-id)
            reviews-after (ontology/get-review-cases ctx run-id)
            concepts-after
            (ontology/get-concepts ctx {:ontology-id ontology-id})
            pass-after (first (ontology/get-source-passes ctx run-id))
            run-after (ontology/get-evolver-run ctx run-id)
            evaluated-draft-count (count (set (map :draft-id drafts-after)))
            malformed-draft-count (count quarantines-after)
            accepted-concept-count
            (count (set (map :concept contributions-after)))
            reconciliation-schema
            (get @schema-util/registry* reconciliation-event)
            contribution (first contributions-after)
            quarantine (first quarantines-after)
            review (first reviews-after)
            accepted-draft-id (:draft contribution)
            malformed-draft-id (:draft-id quarantine)
            concept-id (:concept contribution)
            contribution-id (:contribution-id contribution)
            quarantine-id (:quarantine-id quarantine)
            review-case-id (:review-case-id review)
            draft-tags
            (fn [draft-id]
              #{[:ontology ontology-id]
                [:evolution-run run-id]
                [:source-pass (:pass-id pass-before)]
                [:container-extraction-attempt (:attempt-id attempt)]
                [:tick (:execution-trace-id attempt)]
                [:concept-draft draft-id]})
            expected-durable-tag-contracts
            #{{:event/type :ontology/concept-draft-recorded
               :event/tags (draft-tags accepted-draft-id)}
              {:event/type :ontology/concept-draft-recorded
               :event/tags (draft-tags malformed-draft-id)}
              {:event/type :ontology/concept-created
               :event/tags #{[:ontology ontology-id]
                             [:concept concept-id]}}
              {:event/type :ontology/accepted-draft-contribution-recorded
               :event/tags (conj (draft-tags accepted-draft-id)
                                 [:concept concept-id]
                                 [:accepted-draft-contribution contribution-id])}
              {:event/type :ontology/draft-quarantined
               :event/tags (conj (draft-tags malformed-draft-id)
                                 [:draft-quarantine quarantine-id])}
              {:event/type :ontology/review-case-opened
               :event/tags (conj (draft-tags malformed-draft-id)
                                 [:draft-quarantine quarantine-id]
                                 [:review-case review-case-id])}
              {:event/type :ontology/source-pass-reconciled
               :event/tags #{[:ontology ontology-id]
                             [:evolution-run run-id]
                             [:source-pass (:pass-id pass-before)]}}}]
        ;; Reach the mixed branch only through the accepted public fixture and
        ;; submit only the server-owned terminal attempt identity.
        (is (= :success (:status execution)) (pr-str execution))
        (is attempt-ready? "the selected Container attempt must be projected")
        (is (= :running (:lifecycle run-before)))
        (is (= {:selection-recorded true
                :selected-containers ["people"]
                :outcome :pending
                :drafts-extracted 0
                :concepts-committed 0}
               (select-keys pass-before
                            [:selection-recorded :selected-containers :outcome
                             :drafts-extracted :concepts-committed])))
        (is (= {:outcome :succeeded :drafts-produced 2}
               (select-keys attempt [:outcome :drafts-produced])))
        (is (= "people" (:container-key attempt)))
        (is (nil? (::anom/category result)) (pr-str result))

        ;; The complete mixed settlement and its derived reconciliation are one
        ;; public command result and one exact Grain transaction.
        (is (= {:ontology/concept-draft-recorded 2
                :ontology/concept-created 1
                :ontology/accepted-draft-contribution-recorded 1
                :ontology/draft-quarantined 1
                :ontology/review-case-opened 1
                :ontology/source-pass-reconciled 1}
               returned-event-frequencies)
            (pr-str returned-events))
        (is (every? (fn [event]
                      (when-let [schema (get @schema-util/registry*
                                             (:event/type event))]
                        (m/validate schema event)))
                    returned-events)
            "every returned appendable fact validates against its registered schema")
        (is (= 1 (count returned-reconciliations))
            (pr-str returned-events))
        (is (= {:run-id run-id
                :pass-id (:pass-id pass-before)
                :outcome :reconciled
                :drafts-extracted 2
                :concepts-committed 1}
               (select-keys returned-reconciliation
                            [:run-id :pass-id :outcome :drafts-extracted
                             :concepts-committed])))
        (is (= #{:event/type :event/tags :run-id :pass-id :outcome
                 :drafts-extracted :concepts-committed :reconciled-at}
               (set (keys returned-reconciliation)))
            "the server-derived reconciliation has the exact closed body")
        (is (string? (:reconciled-at returned-reconciliation)))
        (is (and reconciliation-schema
                 (m/validate reconciliation-schema returned-reconciliation))
            (pr-str (when reconciliation-schema
                      (m/explain reconciliation-schema
                                 returned-reconciliation))))
        (is (= 1 (count durable-reconciliations))
            (pr-str history-delta))
        (is (= returned-reconciliation
               (without-store-envelope durable-reconciliation))
            "Grain adds only its durable ID/timestamp envelope")
        (is (every? #(m/validate ::event-store-schema/event %)
                    durable-command-events)
            "every command-owned durable fact has a valid Grain envelope")
        (is (= expected-durable-tag-contracts
               (set (map #(select-keys % [:event/type :event/tags])
                         durable-command-events)))
            "every mixed-settlement fact retains its exact legitimate ownership tags")
        (is (= #{[:ontology ontology-id]
                 [:evolution-run run-id]
                 [:source-pass (:pass-id pass-before)]}
               (:event/tags durable-reconciliation))
            "the reconciliation has exact Ontology, Run and SourcePass ownership")
        (is (= returned-events
               (mapv without-store-envelope durable-command-events))
            "the returned vector equals the durable command vector without store envelopes")
        (is (= 1 (count reconciliation-transactions)) (pr-str history-delta))
        (is (= 1 (count transactions-owning-command-events))
            "no other transaction owns any command fact")
        (is (= (set (map :event/id durable-command-events))
               reconciliation-event-ids)
            "one Grain transaction atomically owns the complete mixed settlement")

        ;; N=2 is below the configured systemic minimum of 50; its one-half
        ;; malformed proportion also does not exceed the strict 0.5 threshold.
        (is (= 2 evaluated-draft-count) (pr-str drafts-after))
        (is (= #{0 1} (set (map :authored-ordinal drafts-after))))
        (is (< evaluated-draft-count 50)
            "the settled population is below the systemic minimum")
        (is (= 1 malformed-draft-count) (pr-str quarantines-after))
        (is (<= (* 2 malformed-draft-count) evaluated-draft-count)
            "the malformed fraction does not exceed one half")
        (is (= 1 accepted-concept-count) (pr-str contributions-after))
        (is (= 1 (count concepts-after)) (pr-str concepts-after))
        (is (empty? (events-of-type
                     history-delta
                     :ontology/source-pass-systemic-malformation-failed))
            "non-systemic quarantine cannot emit the competing failure fact")

        ;; The quarantine is terminal for draft settlement while its Review is
        ;; independently open. This tracer does not invoke or claim run completion.
        (is (= 1 (count reviews-after)) (pr-str reviews-after))
        (is (= {:quarantine (:quarantine-id (first quarantines-after))
                :status :open
                :resolution nil
                :decided-by nil
                :resolved-at nil}
               (select-keys (first reviews-after)
                            [:quarantine :status :resolution :decided-by
                             :resolved-at])))
        (is (= :running (:lifecycle run-after))
            "the open Review is observed without invoking whole-run completion")
        (is (= (assoc pass-before
                      :outcome :reconciled
                      :drafts-extracted 2
                      :concepts-committed 1)
               pass-after)
            "the SourcePass projection counts occurrences separately from Concepts")))))

(deftest settled-source-pass-cannot-reconcile-after-owning-run-is-terminal
  (testing "a non-running owner rejects attempt-only reconciliation without effects"
    (h/with-async-test-context [ctx]
      (#'ev8/publish-malformed-extraction-fixture!
       ctx 'author-one-wellformed-draft)
      (let [ontology-id (#'ev8/create-ontology! ctx)
            run-id (random-uuid)
            execution
            (ontology/run-evolution!
             ctx (#'ev8/run-request ontology-id run-id))
            attempt-ready?
            (h/settle-until!
             #(= 1 (count (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id)))))
             :timeout-ms 5000)
            running-run (ontology/get-evolver-run ctx run-id)
            pending-pass (first (ontology/get-source-passes ctx run-id))
            attempt (first (:extraction-attempts pending-pass))
            exit-result (ontology/evaluate-evolution-exit! ctx run-id)
            terminal-ready?
            (h/settle-until!
             #(= :terminal (:lifecycle
                             (ontology/get-evolver-run ctx run-id)))
             :timeout-ms 5000)
            run-before (ontology/get-evolver-run ctx run-id)
            pass-before (first (ontology/get-source-passes ctx run-id))
            history-before (vec (h/read-all-events ctx))
            drafts-before (ontology/get-concept-drafts ctx run-id)
            contributions-before
            (ontology/get-accepted-draft-contributions ctx run-id)
            concepts-before
            (ontology/get-concepts ctx {:ontology-id ontology-id})
            result
            (ontology/reconcile-attributed-concept-drafts!
             ctx {:attempt-id (:attempt-id attempt)})
            history-after (vec (h/read-all-events ctx))]
        ;; Reach a real settlement-ready pending SourcePass, then make its owner
        ;; non-running only through the public, processor-backed exit boundary.
        (is (= :success (:status execution)) (pr-str execution))
        (is attempt-ready? "the selected Container attempt must be projected")
        (is (= :running (:lifecycle running-run)))
        (is (= {:outcome :pending
                :drafts-extracted 0
                :concepts-committed 0}
               (select-keys pending-pass
                            [:outcome :drafts-extracted :concepts-committed])))
        (is (= {:outcome :succeeded :drafts-produced 1}
               (select-keys attempt [:outcome :drafts-produced])))
        (is (string? (:completed-at attempt)))
        (is (nil? (::anom/category exit-result)) (pr-str exit-result))
        (is terminal-ready? "the legitimate exit path must project Terminal")
        (is (= {:lifecycle :terminal
                :outcome :partial
                :termination-reason :unreconciled-source}
               (select-keys run-before
                            [:lifecycle :outcome :termination-reason])))
        (is (= pending-pass pass-before)
            "the lifecycle transition leaves the pending SourcePass unchanged")

        ;; Failure clause .1 is a typed conflict and is completely effect-free.
        (is (= ::anom/conflict (::anom/category result)) (pr-str result))
        (is (empty? (:events result))
            "the rejected command returns no reconciliation or landing facts")
        (is (= history-before history-after)
            "the rejected command appends neither a domain fact nor an empty transaction")
        (is (= pass-before
               (first (ontology/get-source-passes ctx run-id)))
            "the complete SourcePass projection is unchanged")
        (is (= run-before (ontology/get-evolver-run ctx run-id))
            "the complete owning Run projection is unchanged")
        (is (= drafts-before (ontology/get-concept-drafts ctx run-id))
            "no Concept draft lands")
        (is (= contributions-before
               (ontology/get-accepted-draft-contributions ctx run-id))
            "no accepted contribution lands")
        (is (= concepts-before
               (ontology/get-concepts ctx {:ontology-id ontology-id}))
            "no Concept lands")))))

(deftest settled-all-quarantined-source-pass-remains-pending
  (testing "zero accepted distinct Concepts forbid SourcePass reconciliation"
    (h/with-async-test-context [ctx]
      (#'ev8/publish-malformed-extraction-fixture!
       ctx 'author-two-malformed-drafts)
      (let [ontology-id (#'ev8/create-ontology! ctx)
            run-id (random-uuid)
            execution
            (ontology/run-evolution!
             ctx (#'ev8/run-request ontology-id run-id))
            attempt-ready?
            (h/settle-until!
             #(= 1 (count (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id)))))
             :timeout-ms 5000)
            run-before (ontology/get-evolver-run ctx run-id)
            pass-before (first (ontology/get-source-passes ctx run-id))
            attempt (first (:extraction-attempts pass-before))
            history-before (vec (h/read-all-events ctx))
            prior-event-ids (into #{} (map :event/id) history-before)
            result
            (ontology/reconcile-attributed-concept-drafts!
             ctx {:attempt-id (:attempt-id attempt)})
            returned-events (vec (:events result))
            returned-event-frequencies (frequencies (map :event/type returned-events))
            history-after (vec (h/read-all-events ctx))
            history-delta (events-after prior-event-ids history-after)
            drafts-after (ontology/get-concept-drafts ctx run-id)
            quarantines-after (ontology/get-draft-quarantines ctx run-id)
            reviews-after (ontology/get-review-cases ctx run-id)
            contributions-after
            (ontology/get-accepted-draft-contributions ctx run-id)
            concepts-after
            (ontology/get-concepts ctx {:ontology-id ontology-id})
            pass-after (first (ontology/get-source-passes ctx run-id))
            run-after (ontology/get-evolver-run ctx run-id)
            attempt-tag [:container-extraction-attempt (:attempt-id attempt)]
            durable-command-events
            (filterv #(contains? (:event/tags %) attempt-tag) history-delta)
            durable-command-event-ids (set (map :event/id durable-command-events))
            command-transactions
            (filterv #(and (= :grain/tx (:event/type %))
                           (seq (set/intersection durable-command-event-ids
                                                  (:event-ids %))))
                     history-delta)
            command-transaction (first command-transactions)
            draft-tags
            (fn [draft-id]
              #{[:ontology ontology-id]
                [:evolution-run run-id]
                [:source-pass (:pass-id pass-before)]
                attempt-tag
                [:tick (:execution-trace-id attempt)]
                [:concept-draft draft-id]})
            quarantine-by-draft (into {} (map (juxt :draft-id identity))
                                      quarantines-after)
            review-by-quarantine (into {} (map (juxt :quarantine identity))
                                       reviews-after)
            expected-durable-tag-contracts
            (set
             (mapcat
              (fn [draft]
                (let [draft-id (:draft-id draft)
                      quarantine (get quarantine-by-draft draft-id)
                      quarantine-id (:quarantine-id quarantine)
                      review (get review-by-quarantine quarantine-id)
                      review-case-id (:review-case-id review)]
                  [{:event/type :ontology/concept-draft-recorded
                    :event/tags (draft-tags draft-id)}
                   {:event/type :ontology/draft-quarantined
                    :event/tags (conj (draft-tags draft-id)
                                      [:draft-quarantine quarantine-id])}
                   {:event/type :ontology/review-case-opened
                    :event/tags (conj (draft-tags draft-id)
                                      [:draft-quarantine quarantine-id]
                                      [:review-case review-case-id])}]))
              drafts-after))]
        ;; Reach the guard only through the real public Grain/ORC fixture and
        ;; submit only the server-owned terminal attempt identity.
        (is (= :success (:status execution)) (pr-str execution))
        (is attempt-ready? "the selected Container attempt must be projected")
        (is (= :running (:lifecycle run-before)))
        (is (= {:selection-recorded true
                :selected-containers ["people"]
                :outcome :pending
                :drafts-extracted 0
                :concepts-committed 0}
               (select-keys pass-before
                            [:selection-recorded :selected-containers :outcome
                             :drafts-extracted :concepts-committed])))
        (is (= {:outcome :succeeded :drafts-produced 2}
               (select-keys attempt [:outcome :drafts-produced])))
        (is (= "people" (:container-key attempt)))
        (is (nil? (::anom/category result)) (pr-str result))

        ;; Both authored occurrences settle durably, but no positive accepted
        ;; Concept count exists from which a reconciliation may be derived.
        (is (= {:ontology/concept-draft-recorded 2
                :ontology/draft-quarantined 2
                :ontology/review-case-opened 2}
               returned-event-frequencies)
            (pr-str returned-events))
        (is (every? (fn [event]
                      (when-let [schema (get @schema-util/registry*
                                             (:event/type event))]
                        (m/validate schema event)))
                    returned-events)
            "every returned appendable settlement validates its registered schema")
        (is (= 2 (count drafts-after)))
        (is (= #{0 1} (set (map :authored-ordinal drafts-after))))
        (is (= 2 (count (set (map :draft-id drafts-after))))
            "equal malformed payloads remain distinct evaluated occurrences")
        (is (= 2 (count quarantines-after)))
        (is (= #{:structurally-malformed} (set (map :reason quarantines-after))))
        (is (= 2 (count reviews-after)))
        (is (= #{:open} (set (map :status reviews-after))))
        (is (every? #(= {:resolution nil :decided-by nil :resolved-at nil}
                        (select-keys % [:resolution :decided-by :resolved-at]))
                    reviews-after)
            "the durable Reviews remain open; no completion operation is invoked")
        (is (empty? contributions-after) "accepted distinct Concept count is zero")
        (is (empty? concepts-after) "no Concept is minted")

        ;; Freeze command ownership, registered schemas, durable envelopes and
        ;; legitimate tags without admitting another or empty command transaction.
        (is (= 6 (count durable-command-events)) (pr-str history-delta))
        (is (every? #(m/validate ::event-store-schema/event %)
                    durable-command-events)
            "every command-owned settlement has a valid Grain envelope")
        (is (= returned-events
               (mapv without-store-envelope durable-command-events))
            "the returned vector equals the durable command vector without store envelopes")
        (is (= expected-durable-tag-contracts
               (set (map #(select-keys % [:event/type :event/tags])
                         durable-command-events)))
            "every settlement retains exact Ontology, Run, SourcePass, attempt, draft, Quarantine and Review tags")
        (is (= 1 (count command-transactions)) (pr-str history-delta))
        (is (= durable-command-event-ids (set (:event-ids command-transaction)))
            "one non-empty Grain transaction, and no extra command transaction, owns exactly the six settlement facts")

        ;; This is only the zero-positive-count failure guard. It neither takes
        ;; the systemic branch nor invokes or claims Review or Run completion.
        (is (< (count drafts-after) 50)
            "the all-quarantined population is below the systemic minimum")
        (is (empty? (events-of-type history-delta reconciliation-event))
            "zero accepted Concepts cannot emit reconciliation")
        (is (empty? (events-of-type
                     history-delta
                     :ontology/source-pass-systemic-malformation-failed))
            "the subminimum population cannot emit systemic failure")
        (is (= pass-before pass-after)
            "the SourcePass remains exactly pending / 0 / 0")
        (is (= :running (:lifecycle run-after))
            "the Run remains running without a completion attempt")))))

(deftest systemic-malformation-blocks-reconciliation-despite-accepted-concepts
  (testing "26 malformed occurrences out of 50 take precedence over 24 accepted Concepts"
    (h/with-async-test-context [ctx]
      (#'ev8/publish-malformed-extraction-fixture!
       ctx 'author-systemically-malformed-population)
      (let [ontology-id (#'ev8/create-ontology! ctx)
            run-id (random-uuid)
            execution
            (ontology/run-evolution!
             ctx (#'ev8/run-request ontology-id run-id))
            attempt-ready?
            (h/settle-until!
             #(= 50 (:drafts-produced
                     (first (:extraction-attempts
                             (first (ontology/get-source-passes ctx run-id))))))
             :timeout-ms 5000)
            run-before (ontology/get-evolver-run ctx run-id)
            pass-before (first (ontology/get-source-passes ctx run-id))
            attempt (first (:extraction-attempts pass-before))
            history-before (vec (h/read-all-events ctx))
            prior-event-ids (into #{} (map :event/id) history-before)
            result
            (ontology/reconcile-attributed-concept-drafts!
             ctx {:attempt-id (:attempt-id attempt)})
            returned-events (vec (:events result))
            returned-event-frequencies (frequencies (map :event/type returned-events))
            returned-systemic-events
            (events-of-type returned-events
                            :ontology/source-pass-systemic-malformation-failed)
            returned-systemic-event (first returned-systemic-events)
            history-after (vec (h/read-all-events ctx))
            history-delta (events-after prior-event-ids history-after)
            durable-systemic-events
            (events-of-type history-delta
                            :ontology/source-pass-systemic-malformation-failed)
            durable-systemic-event (first durable-systemic-events)
            command-transactions
            (owning-transactions history-delta (:event/id durable-systemic-event))
            command-transaction (first command-transactions)
            command-event-ids (set (:event-ids command-transaction))
            durable-command-events
            (filterv #(contains? command-event-ids (:event/id %)) history-delta)
            transactions-owning-command-events
            (filterv #(and (= :grain/tx (:event/type %))
                           (seq (set/intersection command-event-ids
                                                  (:event-ids %))))
                     history-delta)
            drafts-after (ontology/get-concept-drafts ctx run-id)
            quarantines-after (ontology/get-draft-quarantines ctx run-id)
            reviews-after (ontology/get-review-cases ctx run-id)
            contributions-after
            (ontology/get-accepted-draft-contributions ctx run-id)
            concepts-after
            (ontology/get-concepts ctx {:ontology-id ontology-id})
            pass-after (first (ontology/get-source-passes ctx run-id))
            run-after (ontology/get-evolver-run ctx run-id)
            systemic-schema
            (get @schema-util/registry*
                 :ontology/source-pass-systemic-malformation-failed)
            attempt-tag [:container-extraction-attempt (:attempt-id attempt)]
            draft-tags
            (fn [draft-id]
              #{[:ontology ontology-id]
                [:evolution-run run-id]
                [:source-pass (:pass-id pass-before)]
                attempt-tag
                [:tick (:execution-trace-id attempt)]
                [:concept-draft draft-id]})
            contribution-by-draft (into {} (map (juxt :draft identity))
                                        contributions-after)
            quarantine-by-draft (into {} (map (juxt :draft-id identity))
                                      quarantines-after)
            review-by-quarantine (into {} (map (juxt :quarantine identity))
                                       reviews-after)
            expected-durable-tag-contracts
            (conj
             (set
              (mapcat
               (fn [draft]
                 (let [draft-id (:draft-id draft)
                       contribution (get contribution-by-draft draft-id)
                       quarantine (get quarantine-by-draft draft-id)]
                   (cond
                     contribution
                     (let [concept-id (:concept contribution)]
                       [{:event/type :ontology/concept-draft-recorded
                         :event/tags (draft-tags draft-id)}
                        {:event/type :ontology/concept-created
                         :event/tags #{[:ontology ontology-id]
                                       [:concept concept-id]}}
                        {:event/type :ontology/accepted-draft-contribution-recorded
                         :event/tags
                         (conj (draft-tags draft-id)
                               [:concept concept-id]
                               [:accepted-draft-contribution
                                (:contribution-id contribution)])}])

                     quarantine
                     (let [quarantine-id (:quarantine-id quarantine)
                           review (get review-by-quarantine quarantine-id)]
                       [{:event/type :ontology/concept-draft-recorded
                         :event/tags (draft-tags draft-id)}
                        {:event/type :ontology/draft-quarantined
                         :event/tags
                         (conj (draft-tags draft-id)
                               [:draft-quarantine quarantine-id])}
                        {:event/type :ontology/review-case-opened
                         :event/tags
                         (conj (draft-tags draft-id)
                               [:draft-quarantine quarantine-id]
                               [:review-case (:review-case-id review)])}]))))
               drafts-after))
             {:event/type :ontology/source-pass-systemic-malformation-failed
              :event/tags #{[:ontology ontology-id]
                            [:evolution-run run-id]
                            [:source-pass (:pass-id pass-before)]}})]
        ;; Reach the competing guards through the public command with a running,
        ;; pending pass and a server-owned terminal attempt identity only.
        (is (= :success (:status execution)) (pr-str execution))
        (is attempt-ready? "the selected attempt must account for all 50 drafts")
        (is (= :running (:lifecycle run-before)))
        (is (= {:outcome :pending
                :drafts-extracted 0
                :concepts-committed 0}
               (select-keys pass-before
                            [:outcome :drafts-extracted :concepts-committed])))
        (is (= {:outcome :succeeded :drafts-produced 50}
               (select-keys attempt [:outcome :drafts-produced])))
        (is (nil? (::anom/category result)) (pr-str result))

        ;; All 50 unique occurrences settle atomically. Twenty-four accepted
        ;; Concepts satisfy the positive guard, but 26 malformed occurrences are
        ;; strictly more than one half, so systemic failure wins.
        (is (= {:ontology/concept-draft-recorded 50
                :ontology/concept-created 24
                :ontology/accepted-draft-contribution-recorded 24
                :ontology/draft-quarantined 26
                :ontology/review-case-opened 26
                :ontology/source-pass-systemic-malformation-failed 1}
               returned-event-frequencies)
            (pr-str returned-event-frequencies))
        (is (= 50 (count drafts-after)))
        (is (= (set (range 50)) (set (map :authored-ordinal drafts-after))))
        (is (= 50 (count (set (map :draft-id drafts-after))))
            "the threshold counts unique evaluated occurrences")
        (is (= 26 (count quarantines-after)))
        (is (= 26 (count reviews-after)))
        (is (= 24 (count contributions-after)))
        (is (= 24 (count (set (map :concept contributions-after)))))
        (is (= 24 (count concepts-after)))
        (is (> (* 2 (count quarantines-after)) (count drafts-after))
            "26/50 is strictly greater than the configured one-half threshold")

        ;; Freeze the exact returned and durable failure fact, registered schema,
        ;; Grain envelopes, ownership tags and transaction membership.
        (is (= 1 (count returned-systemic-events)) (pr-str returned-events))
        (is (= {:run-id run-id
                :pass-id (:pass-id pass-before)
                :outcome :failed
                :reason :systemic-malformed-drafts
                :evaluated-drafts 50
                :malformed-drafts 26}
               (select-keys returned-systemic-event
                            [:run-id :pass-id :outcome :reason
                             :evaluated-drafts :malformed-drafts])))
        (is (string? (:failed-at returned-systemic-event)))
        (is (= #{:event/type :event/tags :run-id :pass-id :outcome :reason
                 :evaluated-drafts :malformed-drafts :failed-at}
               (set (keys returned-systemic-event)))
            "the systemic failure fact has an exact closed body")
        (is (and systemic-schema
                 (m/validate systemic-schema returned-systemic-event))
            (pr-str (when systemic-schema
                      (m/explain systemic-schema returned-systemic-event))))
        (is (= 1 (count durable-systemic-events)) (pr-str history-delta))
        (is (= returned-systemic-event
               (without-store-envelope durable-systemic-event)))
        (is (= returned-events
               (mapv without-store-envelope durable-command-events))
            "the returned vector equals the owning transaction's durable facts")
        (is (= 151 (count durable-command-events)))
        (is (every? #(m/validate ::event-store-schema/event %)
                    durable-command-events))
        (is (every? (fn [event]
                      (when-let [schema (get @schema-util/registry*
                                             (:event/type event))]
                        (m/validate schema (without-store-envelope event))))
                    durable-command-events)
            "every command fact validates its registered appendable schema")
        (is (= expected-durable-tag-contracts
               (set (map #(select-keys % [:event/type :event/tags])
                         durable-command-events)))
            "every fact retains its exact legitimate ownership tags")
        (is (= 1 (count command-transactions)) (pr-str history-delta))
        (is (= 1 (count transactions-owning-command-events))
            "no other transaction owns a command fact")
        (is (= command-event-ids (set (map :event/id durable-command-events)))
            "one non-empty Grain transaction owns exactly all 151 facts")

        ;; Systemic precedence emits no reconciliation and gives no success
        ;; projection credit. This tracer never invokes Run completion.
        (is (empty? (events-of-type returned-events reconciliation-event)))
        (is (empty? (events-of-type history-delta reconciliation-event)))
        (is (= (assoc pass-before
                      :outcome :failed
                      :failure-reason :systemic-malformed-drafts)
               pass-after)
            "the pass fails without reconciliation counters")
        (is (= :running (:lifecycle run-after))
            "the owning Run remains running before and after settlement")))))

(deftest failed-source-pass-exact-replay-does-not-reconcile
  (testing "exact attempt replay is successful but cannot fire the pending-pass rule"
    (h/with-async-test-context [ctx]
      (#'ev8/publish-malformed-extraction-fixture!
       ctx 'author-systemically-malformed-population)
      (let [ontology-id (#'ev8/create-ontology! ctx)
            run-id (random-uuid)
            execution
            (ontology/run-evolution!
             ctx (#'ev8/run-request ontology-id run-id))
            attempt-ready?
            (h/settle-until!
             #(= 50 (:drafts-produced
                     (first (:extraction-attempts
                             (first (ontology/get-source-passes ctx run-id))))))
             :timeout-ms 5000)
            attempt
            (first (:extraction-attempts
                    (first (ontology/get-source-passes ctx run-id))))
            settlement
            (ontology/reconcile-attributed-concept-drafts!
             ctx {:attempt-id (:attempt-id attempt)})
            failed-ready?
            (h/settle-until!
             #(= :failed (:outcome
                           (first (ontology/get-source-passes ctx run-id))))
             :timeout-ms 5000)
            history-before (vec (h/read-all-events ctx))
            run-before (ontology/get-evolver-run ctx run-id)
            passes-before (ontology/get-source-passes ctx run-id)
            drafts-before (ontology/get-concept-drafts ctx run-id)
            quarantines-before (ontology/get-draft-quarantines ctx run-id)
            reviews-before (ontology/get-review-cases ctx run-id)
            contributions-before
            (ontology/get-accepted-draft-contributions ctx run-id)
            concepts-before
            (ontology/get-concepts ctx {:ontology-id ontology-id})
            systemic-before
            (events-of-type
             history-before
             :ontology/source-pass-systemic-malformation-failed)
            reconciliations-before
            (events-of-type history-before reconciliation-event)
            replay
            (ontology/reconcile-attributed-concept-drafts!
             ctx {:attempt-id (:attempt-id attempt)})
            history-after (vec (h/read-all-events ctx))
            history-delta
            (subvec history-after (min (count history-before)
                                       (count history-after)))]
        (is (= :success (:status execution)) (pr-str execution))
        (is attempt-ready? "the public attempt must author all 50 occurrences")
        (is (nil? (::anom/category settlement)) (pr-str settlement))
        (is failed-ready? "the public settlement must project the failed pass")
        (is (= :running (:lifecycle run-before)))
        (is (= {:outcome :failed
                :drafts-extracted 0
                :concepts-committed 0}
               (select-keys (first passes-before)
                            [:outcome :drafts-extracted :concepts-committed])))
        (is (= 50 (count drafts-before)))
        (is (= 26 (count quarantines-before)))
        (is (= 24 (count contributions-before)))
        (is (= 24 (count (set (map :concept contributions-before)))))
        (is (= 1 (count systemic-before)))
        (is (empty? reconciliations-before))

        ;; Replay is accepted at the immutable attempt boundary, while the
        ;; failed pass rejects only the pending-to-reconciled transition.
        (is (nil? (::anom/category replay)) (pr-str replay))
        (is (= {:run-id run-id
                :attempt-id (:attempt-id attempt)
                :events []}
               replay)
            "the same immutable attempt replays successfully with no events")
        (is (empty? history-delta)
            (str "replay appended domain or empty Grain transaction: "
                 (pr-str history-delta)))
        (is (= history-before history-after)
            "the complete ordered durable history is byte-equal")
        (is (= systemic-before
               (events-of-type
                history-after
                :ontology/source-pass-systemic-malformation-failed))
            "the systemic settlement fact is not duplicated")
        (is (= reconciliations-before
               (events-of-type history-after reconciliation-event))
            "the success reconciliation rule does not fire")
        (is (= run-before (ontology/get-evolver-run ctx run-id)))
        (is (= passes-before (ontology/get-source-passes ctx run-id)))
        (is (= drafts-before (ontology/get-concept-drafts ctx run-id)))
        (is (= quarantines-before
               (ontology/get-draft-quarantines ctx run-id)))
        (is (= reviews-before (ontology/get-review-cases ctx run-id)))
        (is (= contributions-before
               (ontology/get-accepted-draft-contributions ctx run-id)))
        (is (= concepts-before
               (ontology/get-concepts ctx {:ontology-id ontology-id})))))))

(deftest open-review-fences-whole-run-success-after-source-pass-reconciles
  (testing "a reconciled SourcePass does not erase its independently open Review"
    (let [raw-ctx (h/create-async-test-context)
          natural-processor-name :ontology/finalize-natural-evolution-completion
          natural-processor (get-in raw-ctx [:processors natural-processor-name])
          ;; Root completion is a separate trigger path. Stop only that consumer
          ;; before publishing the fixture so this tracer proves classification
          ;; from the public exit-evaluation dispatch, not a timing race.
          _ (when natural-processor (tp/stop natural-processor))
          ctx (update raw-ctx :processors dissoc natural-processor-name)]
      (try
        (#'ev8/publish-malformed-extraction-fixture! ctx)
        (let [ontology-id (#'ev8/create-ontology! ctx)
              run-id (random-uuid)
              request (assoc (#'ev8/run-request ontology-id run-id)
                             :mandatory-stages #{:extraction})
              execution (ontology/run-evolution! ctx request)
              attempt-ready?
              (h/settle-until!
               #(= 1 (count (:extraction-attempts
                              (first (ontology/get-source-passes ctx run-id)))))
               :timeout-ms 5000)
              attempt (first (:extraction-attempts
                              (first (ontology/get-source-passes ctx run-id))))
              reconciliation
              (ontology/reconcile-attributed-concept-drafts!
               ctx {:attempt-id (:attempt-id attempt)})
              pass-before-exit (first (ontology/get-source-passes ctx run-id))
              reviews-before-exit (ontology/get-review-cases ctx run-id)
              run-before-exit (ontology/get-evolver-run ctx run-id)
              history-before (vec (h/read-all-events ctx))
              prior-event-ids (into #{} (map :event/id) history-before)
              evaluation (ontology/evaluate-evolution-exit! ctx run-id)
              terminal-ready?
              (h/settle-until!
               #(= :terminal (:lifecycle
                               (ontology/get-evolver-run ctx run-id)))
               :timeout-ms 5000)
              history-after (vec (h/read-all-events ctx))
              history-delta (events-after prior-event-ids history-after)
              dispatches
              (events-of-type history-delta :ontology/evolution-exit-evaluated)
              terminals
              (events-of-type history-delta :ontology/evolution-run-terminal)
              terminal (first terminals)
              terminal-transactions
              (owning-transactions history-delta (:event/id terminal))
              after (ontology/get-evolver-run ctx run-id)
              reviews-after (ontology/get-review-cases ctx run-id)]
          (is (some? natural-processor)
              "the isolated competing root-completion processor must exist")
          (is (= :success (:status execution)) (pr-str execution))
          (is attempt-ready? "the selected Container attempt must be projected")
          (is (nil? (::anom/category reconciliation)) (pr-str reconciliation))
          (is (= {:outcome :reconciled
                  :drafts-extracted 2
                  :concepts-committed 1}
                 (select-keys pass-before-exit
                              [:outcome :drafts-extracted
                               :concepts-committed])))
          (is (= #{:extraction} (:mandatory-stages run-before-exit)))
          (is (contains? (:completed-stages run-before-exit) :extraction))
          (is (not-any? #(= :confirmed (:confidence %))
                        (:fragmentation-findings run-before-exit)))
          (is (empty? (:producer-input-intake-failures run-before-exit)))
          (is (= 1 (count reviews-before-exit)) (pr-str reviews-before-exit))
          (is (= :open (:status (first reviews-before-exit))))
          (is (= :running (:lifecycle run-before-exit)))

          (is (nil? (::anom/category evaluation)) (pr-str evaluation))
          (is (= 1 (count (:events evaluation))) (pr-str evaluation))
          (is terminal-ready?
              "the durable exit dispatch must reach a terminal projection")
          (is (= 1 (count dispatches)) (pr-str history-delta))
          (is (= 1 (count terminals)) (pr-str history-delta))
          (is (= 1 (count terminal-transactions)) (pr-str history-delta))
          (is (= #{(:event/id terminal)}
                 (:event-ids (first terminal-transactions)))
              "the classifier owns exactly one immutable Terminal fact")
          (is (= {:run-id run-id
                  :execution-trace-id (:execution-trace-id run-before-exit)
                  :lifecycle :terminal
                  :outcome :partial
                  :termination-reason :unreconciled-source}
                 (select-keys terminal
                              [:run-id :execution-trace-id :lifecycle
                               :outcome :termination-reason])))
          (is (not= :complete (:outcome terminal)))
          (is (not= :goal-satisfied (:termination-reason terminal)))
          (is (= (select-keys terminal
                              [:lifecycle :outcome :termination-reason
                               :completed-at])
                 (select-keys after
                              [:lifecycle :outcome :termination-reason
                               :completed-at])))
          (is (= pass-before-exit
                 (first (ontology/get-source-passes ctx run-id)))
              "whole-run classification does not rewrite reconciliation")
          (is (= reviews-before-exit reviews-after)
              "the open Review remains independently projected")
          (is (not-any? #(and (= :complete (:outcome %))
                              (= :goal-satisfied (:termination-reason %)))
                        terminals)
              "no durable Terminal fact violates CompleteRunHasNoOpenReview"))
        (finally
          (h/stop-async-context ctx))))))
