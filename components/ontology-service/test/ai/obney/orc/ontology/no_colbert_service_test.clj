(ns ai.obney.orc.ontology.no-colbert-service-test
  "ORC has no ColBERT service of its own: the description search and the domain penalty run on
   the ontology library's ColBERT companion. Derived from decision D1 (ColBERT is a companion of
   the library). ORC's hybrid search, whose ColBERT signal this test once guarded, is gone with
   ORC's own concept search (no_stored_embeddings_test)."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.integrations.interface :as integrations]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is]]))

(deftest no-colbert-service-is-installed
  (is (nil? (io/resource "ai/obney/orc/colbert/interface.clj"))
      "no ORC ColBERT namespace is on the classpath")
  (is (not (contains? @#'integrations/providers :colbert)) "the integrations brick names no :colbert provider")
  (is (nil? (integrations/load-provider! :colbert)) "no :colbert provider exists")
  (is (nil? (integrations/capability :colbert :search-for-rrf))))
