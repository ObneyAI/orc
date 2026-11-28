(ns manual-verification
  "Manual verification script for ontology-id scoping.

   Usage:
     1. Start REPL: cd orc-main && clj -M:dev
     2. Load this file: (load-file \"components/ontology-service/dev/manual_verification.clj\")
     3. Run the check: (manual-verification/quick-check!)")

(require '[ai.obney.orc.ontology.interface :as ontology])
(require '[ai.obney.grain.event-store-v3.interface :as es])

(defn test-ontology-id-scoping!
  "Verify that graph writes are visible through ORC's scoped concept queries."
  []
  (let [store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
        ctx {:event-store store :tenant-id (random-uuid)}]
    (try
      (let [a (:ontology-id (ontology/create-ontology! ctx {:name "People"}))
            b (:ontology-id (ontology/create-ontology! ctx {:name "Organizations"}))]
        (assert (and (uuid? a) (uuid? b) (not= a b)))
        (doseq [[id uri label scope] [[a "person:alice" "Alice" :person]
                                      [a "person:bob" "Bob" :person]
                                      [b "org:acme" "Acme Corp" :organization]]]
          (let [result (ontology/create-concept! ctx id {:uri uri :label label :scope scope
                                                        :description label})]
            (assert (nil? (:cognitect.anomalies/category result)) (pr-str result))))
        (assert (= a (:ontology-id (ontology/get-concept-by-uri ctx a "person:alice"))))
        (assert (= b (:ontology-id (ontology/get-concept-by-uri ctx b "org:acme"))))
        (assert (= #{"Alice" "Bob"} (set (map :label (ontology/get-concepts ctx {:ontology-id a})))))
        (assert (= ["Acme Corp"] (mapv :label (ontology/get-concepts ctx {:ontology-id b}))))
        (assert (= 3 (count (ontology/get-concepts ctx {:ontology-ids [a b]}))))
        (assert (= 3 (count (ontology/get-concepts ctx))))
        (println "Ontology-ID scoping passed."))
      (finally (es/stop store)))))

(defn quick-check!
  "Quick verification without LLM calls."
  []
  (println "\n=== QUICK CHECK (No LLM) ===\n")
  (test-ontology-id-scoping!)
  (println "\nQuick check complete - all code-level tests passed"))
