(ns ai.obney.orc.orc-service.researcher-browser-tools-test
  "A researcher takes browser capabilities as ordinary tools. Stored definitions
   that carry an empty browser tool list keep loading; definitions that name
   browser tools are refused with a pointer to the ordinary tool route."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [ai.obney.orc.orc-service.core.commands :as service-commands]
            [ai.obney.orc.orc-service.core.logic :as service-logic]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.interface.schemas :as schemas]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn- definition [workflow-name & {:as researcher-options}]
  (service-logic/workflow workflow-name
    (service-logic/dsl-blackboard {:question :string :answer :string})
    (apply service-logic/repl-researcher "researcher"
           (mapcat identity
                   (merge {:model "fixture/model"
                           :instruction "Answer the question."
                           :reads [:question]
                           :writes [:answer]}
                          researcher-options)))))

(defn- refusal [f]
  (try (f) nil
       (catch clojure.lang.ExceptionInfo e e)))

(defn- refusal-message-ok? [e]
  (let [message (str/lower-case (ex-message e))]
    (and (str/includes? message "browser tools were removed from the researcher")
         (str/includes? message ":mcp-tools")
         (str/includes? message ":tool-caller-fn")
         (str/includes? message ":tool-contracts"))))

(deftest naming-browser-tools-is-refused-when-built
  (testing "the DSL refuses a researcher that names browser tools"
    (let [e (refusal #(service-logic/repl-researcher "researcher"
                        :instruction "Browse." :browser-tools ["open"]))]
      (is (some? e))
      (is (refusal-message-ok? e))))
  (testing "build-workflow! refuses a definition whose researcher names browser tools"
    (h/with-test-context [ctx]
      (let [e (refusal #(service-commands/build-workflow!
                         ctx
                         (assoc-in (definition "browser-refused-build")
                                   [:root-node :browser-tools] ["open"])))]
        (is (some? e))
        (is (refusal-message-ok? e))
        (is (nil? (orc/get-sheet-by-name ctx "browser-refused-build"))
            "nothing is built"))))
  (testing "import refuses an exported sheet that names browser tools"
    (h/with-test-context [ctx]
      (let [source-id (service-commands/build-workflow! ctx (definition "browser-import-source"))
            exported (service-commands/export-sheet ctx source-id)
            tampered (-> exported
                         (assoc-in [:sheet :name] "browser-import-refused")
                         (assoc-in [:nodes :browser-tools] ["open"]))
            e (refusal #(service-commands/import-sheet ctx tampered))]
        (is (some? e))
        (is (refusal-message-ok? e))))))

(deftest an-empty-browser-tool-list-still-builds-exports-and-imports
  (h/with-test-context [ctx]
    (let [built (definition "browser-empty-build" :browser-tools [])
          source-id (service-commands/build-workflow! ctx built)
          exported (service-commands/export-sheet ctx source-id)
          legacy (assoc-in exported [:nodes :browser-tools] [])
          imported-id (service-commands/import-sheet
                       ctx (assoc-in legacy [:sheet :name] "browser-empty-imported"))
          legacy-dsl (service-logic/export-to-dsl legacy)
          regenerated (binding [*ns* (find-ns 'ai.obney.orc.orc-service.interface)]
                        (eval (read-string legacy-dsl)))]
      (is (some? source-id))
      (is (some? imported-id))
      (is (= "researcher" (:name (:root-node regenerated)))))))

(deftest new-researchers-do-not-carry-browser-tools
  (h/with-test-context [ctx]
    (let [source-id (service-commands/build-workflow!
                     ctx (definition "browser-absent" :browser-tools []))
          node (first (filter #(= :repl-researcher (:type %))
                              (orc/get-nodes-for-sheet ctx source-id)))
          exported (service-commands/export-sheet ctx source-id)
          dsl (service-logic/export-to-dsl exported)]
      (is (not (contains? node :browser-tools)) "stored node")
      (is (not (contains? (:nodes exported) :browser-tools)) "export")
      (is (not (str/includes? dsl "browser-tools")) "DSL rendering")
      (is (not (contains? (definition "browser-absent-dsl") :browser-tools)))
      (is (not (contains? (:root-node (definition "browser-absent-dsl")) :browser-tools))
          "DSL definition"))))

(deftest an-old-event-carrying-an-empty-browser-tool-list-still-replays
  (let [node-id (random-uuid)
        old-event {:event/type :sheet/repl-researcher-config-set
                   :sheet-id (random-uuid)
                   :node-id node-id
                   :instruction "legacy"
                   :reads []
                   :writes [:answer]
                   :mcp-tools []
                   :browser-tools []
                   :max-iterations 5}
        body (dissoc old-event :event/type)]
    (is (m/validate (get schemas/events :sheet/repl-researcher-config-set) body)
        "event schema accepts the legacy key")
    (is (m/validate (get schemas/commands :sheet/set-repl-researcher-config) body)
        "command schema accepts the legacy key")
    (let [state (#'service-logic/nodes* {node-id {:type :repl-researcher}} old-event)]
      (is (= "legacy" (get-in state [node-id :instruction])))
      (is (= :repl-researcher (get-in state [node-id :type])))
      (is (not (contains? (get state node-id) :browser-tools))))))
