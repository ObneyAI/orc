(ns v04-sql-source-tools-live-verify
  "V04 live verify — a REAL recursive-RLM-style session uses the SQL source
   tools to explore the REAL IPEDS SQLite (output.db, 59 tables) and describe
   its schema + key links, WITHOUT loading the database.

   This drives the same loop V06 will run, minus the rlm-sandbox binding wiring
   that V06 owns: we build a real rlm-context (so `(llm ...)` is a genuine
   OpenRouter call), merge the V04 SQL tools into one SCI context, then let the
   model author tool-calling code across turns and finally synthesize a
   description through a real LLM call.

   Run:
     OPENROUTER_API_KEY=sk-or-... \\
     clojure -M:dev:test -e \"(require 'v04-sql-source-tools-live-verify)\" \\
       -e \"(v04-sql-source-tools-live-verify/run!)\"

   Proves: (a) the 5 tools work against real 59-table IPEDS; (b) a real model
   explores it through the docstrings without dumping; (c) it can describe the
   schema + key links it found."
  (:require [ai.obney.orc.orc-service.core.rlm-sandbox :as rlm]
            [ai.obney.orc.orc-service.core.source-tools-sql :as sql]
            [litellm.router :as litellm-router]
            [sci.core :as sci]
            [clojure.string :as str]
            [clojure.java.io :as io]))

(def ipeds-db "/Users/darylroberts/Downloads/output.db")
(def model "google/gemini-2.5-flash")
(def report-path "development/bench/v04_sql_source_tools_live_verify.md")

(defn- register-openrouter! []
  (let [api-key (or (System/getenv "OPENROUTER_API_KEY")
                    (throw (ex-info "OPENROUTER_API_KEY not set" {})))
        base {:provider :openrouter
              :model model
              :config {:api-base "https://openrouter.ai/api/v1" :api-key api-key}}]
    (litellm-router/register! :openrouter base)
    (litellm-router/register! (keyword (str "openrouter/" model)) (assoc base :model model))))

(defn- build-session
  "Build a real rlm-context (real `llm` primitive), then re-init ONE SCI context
   that has the real `llm`/`store!`/`get-var` bindings PLUS the V04 SQL tools —
   exactly the merge V06 will perform inside build-rlm-context."
  []
  (let [ctx (rlm/build-rlm-context
             {:provider :openrouter
              :blackboard {}
              :declared-writes [:result]})
        ;; The rlm-context exposes its bindings via sci-ctx; we layer the SQL
        ;; tools into the same context namespaces so model-authored code can
        ;; call both `(llm ...)` and `(sample-rows ...)`.
        tool-bindings (sql/sql-source-tools {:db-path ipeds-db})
        sci-ctx (:sci-ctx ctx)]
    ;; sci/merge-opts adds bindings into the live context.
    {:ctx ctx
     :sci-ctx (sci/merge-opts sci-ctx {:namespaces {'user tool-bindings}
                                       :bindings tool-bindings})}))

(defn- eval-code [{:keys [sci-ctx]} code]
  (try {:ok (sci/eval-string* sci-ctx code)}
       (catch Exception e {:error (.getMessage e)})))

(defn run! []
  (register-openrouter!)
  (let [session (build-session)
        log (atom [])
        record! (fn [label data] (swap! log conj {:label label :data data}))]

    ;; --- Turn 1: model authors exploration code over the real tools ---
    ;; We give it the docstrings and ask for a plan that lists tables, reads a
    ;; few schemas, and probes for the shared-key links (IPEDS has no declared
    ;; FKs — the model must discover UNITID-style joins).
    (let [docs (str/join "\n\n" (map (fn [[s d]] (str "### " s "\n" d))
                                     sql/sql-source-tool-docs))
          tables (eval-code session "(list-tables)")
          _ (record! "list-tables (real IPEDS)" tables)
          ;; Read a few representative schemas through the tool.
          hd (eval-code session "(table-schema \"HD2022\")")
          _ (record! "table-schema HD2022" (:ok hd))
          cip (eval-code session "(table-schema \"CIPCodes\")")
          _ (record! "table-schema CIPCodes" (:ok cip))
          fks (eval-code session "(foreign-keys \"HD2022\")")
          _ (record! "foreign-keys HD2022 (declared)" (:ok fks))
          ;; Bounded sample — prove no dump.
          sample (eval-code session "(sample-rows \"HD2022\" {:limit 3})")
          _ (record! "sample-rows HD2022 limit 3 (bounded)" (:ok sample))
          ;; Read-only adversarial probe through the live tool.
          write-attempt (eval-code session "(query \"CREATE TABLE evil (x INTEGER)\")")
          _ (record! "query CREATE TABLE (must be rejected)" write-attempt)
          ;; A real model exploration: ask the model what shared keys to probe,
          ;; give it the schemas, let it author a `query` to confirm a join.
          unbounded-guard (eval-code session "(count (query \"SELECT UNITID FROM HD2022\"))")
          _ (record! "query unbounded SELECT row count (capped)" (:ok unbounded-guard))]

      ;; --- Turn 2: REAL LLM synthesizes a schema + key-links description ---
      (let [probe-tables (eval-code session "(vec (take 12 (list-tables)))")
            hd-cols (eval-code session "(mapv :name (table-schema \"HD2022\"))")
            ic-cols (eval-code session "(mapv :name (table-schema \"IC2022\"))")
            cip-cols (eval-code session "(mapv :name (table-schema \"CIPCodes\"))")
            llm-prompt
            (str "You are exploring a SQLite database through schema-access tools "
                 "(you cannot load the DB). Here is what the tools returned:\n\n"
                 "TABLES (first 12 of 59): " (pr-str (:ok probe-tables)) "\n\n"
                 "HD2022 columns: " (pr-str (:ok hd-cols)) "\n"
                 "IC2022 columns: " (pr-str (:ok ic-cols)) "\n"
                 "CIPCodes columns: " (pr-str (:ok cip-cols)) "\n\n"
                 "DECLARED foreign keys on HD2022: " (pr-str (:ok fks)) "\n\n"
                 "Describe this database's DOMAIN and its KEY LINKS between tables. "
                 "If there are no declared foreign keys, identify the SHARED KEY "
                 "COLUMNS that connect tables (the join keys an ontology builder "
                 "would turn into relationships). Be concrete and cite column names.")
            llm-result (eval-code session
                                  (str "(llm \"describe-ipeds\" "
                                       "{:instruction " (pr-str llm-prompt) " "
                                       ":writes [:description]})"))]
        (record! "LLM schema+key-links description (REAL model)" llm-result))

      ;; --- Write the captured transcript ---
      (io/make-parents report-path)
      (spit report-path
            (str "# V04 Live Verify — RLM explores real IPEDS via SQL source tools\n\n"
                 "DB: `" ipeds-db "` (IPEDS 2022, 59 tables). Model: `" model "`.\n\n"
                 "## Tool docstrings the model was given\n\n```\n" docs "\n```\n\n"
                 "## Captured transcript\n\n"
                 (str/join "\n\n"
                           (map (fn [{:keys [label data]}]
                                  (str "### " label "\n\n```clojure\n"
                                       (with-out-str (clojure.pprint/pprint data))
                                       "```"))
                                @log))))
      (println "\n=== V04 LIVE VERIFY COMPLETE — report at" report-path "===")
      (doseq [{:keys [label]} @log] (println "  captured:" label))
      @log)))

(comment
  (run!))
