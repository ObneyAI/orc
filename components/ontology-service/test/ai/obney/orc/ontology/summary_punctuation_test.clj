(ns ai.obney.orc.ontology.summary-punctuation-test
  "A summary joins claim content into sections: content that ends in terminal punctuation is
   not given a second mark, in the assembled summary and in the parent-inference query, and
   the claim's stored content is not altered."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [clojure.test :refer [deftest is testing]]))

(defn- claim [kind content support]
  {:claim-id (str content) :kind kind :content content :support support :status :candidate
   :supporting-episodes [] :contradicting-episodes [] :legacy-provenance false
   :created-at "2026-12-02T00:00:00Z" :updated-at "2026-12-02T00:00:00Z"})

(def ^:private claims
  [(claim :capability "Posts invoices." 5)
   (claim :capability "Reads a ledger!" 4)
   (claim :capability "Does it match?" 3)
   (claim :capability "Plain" 2)
   (claim :representative-use "Use it monthly." 1)])

(deftest no-entry-of-a-summary-ends-in-doubled-punctuation
  (let [summary (:summary (logic/assemble-body claims nil 0))]
    (is (= "Capabilities: Posts invoices; Reads a ledger; Does it match; Plain. Representative uses: Use it monthly."
           summary))
    (is (not (re-find #"[.!?]{2}|[.!?];" summary)) summary)))

(deftest the-parent-inference-query-has-single-punctuation-too
  (let [query (#'logic/claim-query-render claims)]
    (is (not (re-find #"[.!?]{2}|[.!?];" query)) query)))

(deftest the-stored-content-is-not-altered
  (is (= #{"Posts invoices." "Reads a ledger!" "Does it match?" "Plain"}
         (set (:capabilities (logic/assemble-body claims nil 0))))))
