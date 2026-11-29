(ns ai.obney.orc.orc-service.import-sheet-returns-id-test
  "DSL-REFERENCE: `(sheet/import-sheet ctx exported-data)` returns the new
   sheet id. A name already in use cannot produce a new sheet, so it must fail
   loudly instead of returning nil and issuing commands against a nil sheet."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn- source! [ctx workflow-name]
  (sheet/build-workflow!
   ctx (sheet/workflow workflow-name
         (sheet/blackboard {:out :string})
         (sheet/llm "say" :instruction "Say hi." :writes [:out]))))

(deftest import-sheet-returns-the-new-sheet-id
  (h/with-async-test-context [ctx]
    (let [source (source! ctx "import-id-source")
          exported (assoc-in (sheet/export-sheet ctx source) [:sheet :name] "import-id-copy")
          imported (sheet/import-sheet ctx exported)]
      (is (uuid? imported))
      (is (not= source imported))
      (is (= "import-id-copy" (:name (sheet/get-sheet ctx imported)))))))

(deftest import-sheet-with-a-name-in-use-fails-loudly-and-creates-nothing
  (h/with-async-test-context [ctx]
    (let [source (source! ctx "import-id-taken")
          exported (sheet/export-sheet ctx source)
          before (count (h/read-all-events ctx))
          failure (try (sheet/import-sheet ctx exported) nil
                       (catch clojure.lang.ExceptionInfo e e))]
      (is (some? failure) "no silent nil")
      (is (re-find #"already exists" (or (ex-message failure) "")))
      (is (= source (:existing-sheet-id (ex-data failure))))
      (is (= before (count (h/read-all-events ctx))) "no commands ran against a nil sheet"))))
