(ns ai.obney.orc.ontology.no-stored-embeddings-test
  "ORC stores no embedding on a concept and keeps no concept search of its own: concept search
   is the ontology library's, over indexes a host defines (decision D11; the surface guarantee
   ConceptSearchIsTheLibrarys). ORC offers no command that writes a vector onto a concept and no
   function that searches concepts by stored vectors or by its own hybrid fusion."
  (:require [ai.obney.orc.ontology.interface]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.integrations.interface :as integrations]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.query-processor.interface :as qp]
            [clojure.test :refer [deftest is]]))

(deftest no-command-writes-an-embedding-onto-a-concept
  (doseq [name [:ontology/embed-concept :ontology/embed-concepts-batch :ontology/configure-embedding-model]]
    (is (not (contains? (cp/global-command-registry) name)) (str name " is not a command"))))

(deftest orc-keeps-no-concept-search-of-its-own
  (doseq [sym '[hybrid-search hybrid-search-batch hybrid-search-failures hybrid-search-patterns
                semantic-search-concepts get-concept-embedding get-all-concept-embeddings
                embedding-statistics get-embedding-config embedding-events
                bfs-spreading-activation link-expansion compute-rrf-scores merge-batches quick-search
                expand-concept-neighborhood concepts->graph apply-temporal-scoring]]
    (is (nil? (ns-resolve 'ai.obney.orc.ontology.interface sym))
        (str "ai.obney.orc.ontology.interface/" sym " is gone")))
  (is (nil? (integrations/capability :ontology :hybrid-search)))
  (doseq [name [:ontology/hybrid-search :ontology/semantic-search :ontology/get-concept-embedding]]
    (is (not (contains? (qp/global-query-registry) name)) (str name " is not a query"))))
