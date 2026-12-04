(ns ai.obney.orc.ontology.search-limit-refused-test
  "A description or claim search whose limit is not a positive integer is refused, the same way
   with an index and without one. An absent limit is the default of 10."
  (:require [ai.obney.orc.ontology.description-search-parity :as parity]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.ontology.colbert :as colbert]
            [ai.obney.ontology.index-store :as index-store]
            [clojure.test :refer [deftest is testing]]))

(def ^:private encoder (delay (colbert/encoder {})))

(defn- indexed-ctx []
  (let [model (colbert/model @encoder ontology/description-model-settings)]
    (parity/fresh-ctx
     {:ontology/store-id (parity/id 2)
      :ontology/index-store (index-store/directory-index-store
                             (.toFile (java.nio.file.Files/createTempDirectory
                                       "search-limit-" (make-array java.nio.file.attribute.FileAttribute 0))))
      :ontology/indexes {ontology/description-index-id (ontology/description-index-definition model)
                         ontology/claim-index-id (ontology/claim-index-definition model)}})))

(defmacro ^:private with-ctx [[sym form] & body]
  `(let [~sym ~form] (try ~@body (finally (parity/stop-ctx ~sym)))))

(defn- refused? [f]
  (try (f) false
       (catch clojure.lang.ExceptionInfo e
         (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category (ex-data e))))))

(def ^:private searches
  {:search-descriptions #(ontology/search-descriptions %1 {:query "anything" :k %2})
   :search-claims #(ontology/search-claims %1 {:query "anything" :k %2})})

(deftest a-non-positive-limit-is-refused-with-and-without-an-index
  (doseq [[label make-ctx] [["without an index" #(parity/fresh-ctx {})]
                            ["with an index" indexed-ctx]]]
    (with-ctx [ctx (make-ctx)]
      (doseq [[search-name search] searches
              k [0 -1 1.5]]
        (testing (str search-name " " label " k=" k)
          (is (refused? #(search ctx k))))))))

(deftest an-absent-or-nil-limit-is-not-refused
  (with-ctx [ctx (parity/fresh-ctx {})]
    (is (= [] (ontology/search-descriptions ctx {:query "anything"})))
    (is (= [] (ontology/search-claims ctx {:query "anything"})))
    (is (= [] (ontology/search-descriptions ctx {:query "anything" :k nil})))
    (is (= [] (ontology/search-claims ctx {:query "anything" :k nil})))))
