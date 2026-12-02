(ns ai.obney.orc.orc-service.ontology-indexes-support
  "The learning ontology's description, family and claim indexes for an async test context, built as
   `ontology-host-context` of orc-dev builds them. Loading this namespace registers it as the
   provider of `test-helpers/create-async-test-context`'s `:ontology-indexes?`, which a
   real-LLM run turns on by default. The ontology's ColBERT companion stays off the classpath
   of every run that never loads it."
  (:require [ai.obney.ontology.colbert :as colbert]
            [ai.obney.ontology.index-store :as index-store]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def ^:private encoder
  "One encoder of the default checkpoint for the JVM, loaded on first use."
  (delay (colbert/encoder {})))

(defn indexes-context
  "The context keys: a store id, an index store in a fresh temporary directory
   (`::h/index-root`, deleted when the context stops), the three indexes on the companion's
   model, and the domain-penalty model."
  []
  (let [root (.toFile (java.nio.file.Files/createTempDirectory
                       "orc-test-ontology-indexes-"
                       (make-array java.nio.file.attribute.FileAttribute 0)))
        description-model (colbert/model @encoder ontology/description-model-settings)]
    {:ontology/store-id (random-uuid)
     :ontology/index-store (index-store/directory-index-store root)
     :ontology/indexes {ontology/family-index-id
                        (ontology/family-index-definition description-model)
                        ontology/description-index-id
                        (ontology/description-index-definition description-model)
                        ontology/claim-index-id
                        (ontology/claim-index-definition description-model)}
     :domain-penalty-model (colbert/model @encoder ontology/domain-penalty-model-settings)
     ::h/index-root root}))

(reset! h/ontology-indexes-provider indexes-context)
