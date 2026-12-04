# Code-node search, end to end

The executable example is `components/ontology-service/test/ai/obney/orc/ontology/e4_code_node_graph_search_test.clj` (experiment E4). It answers one question: does a concept that only a custom predicate reaches arrive at the model?

## The graph

A workshop graph with two custom predicates:

- `shop:partOf`, refined by `shop:fastenedTo`.
- `shop:compatibleWith`, registered with `{:symmetric? true}`.

```clojure
(ontology/create-ontology! ctx {:name "Workshop" :ontology-id "e4-workshop"})
(ontology/register-predicate! ctx "e4-workshop" {:predicate "shop:partOf" :policy {}})
(ontology/register-predicate! ctx "e4-workshop" {:predicate "shop:fastenedTo"
                                                 :policy {:refines ["shop:partOf"]}})
(ontology/register-predicate! ctx "e4-workshop" {:predicate "shop:compatibleWith"
                                                 :policy {:symmetric? true}})
```

Concepts are the bandsaw, a worktable, a trunnion, a riser block and an unrelated sourdough loaf. The relationships are:

- the trunnion `shop:fastenedTo` the worktable
- the worktable `shop:partOf` the bandsaw
- the riser block `shop:compatibleWith` the bandsaw

The question is "Which fittings suit bandsaw?". The riser block's text shares no word with it. Lexical search finds the bandsaw. The embedding signal gives the riser block a score of zero. Only `shop:compatibleWith` connects it to the answer.

## The code node

Four steps: search, walk, fuse, render.

```clojure
(defn graph-context [context on-signal-failure]
  (let [question (get-in context [:inputs :question])
        result (unwrap! (ontology/search context graph-id
                                         {:query-text question
                                          :signals #{:lexical :embedding}
                                          :limit 1
                                          :on-signal-failure on-signal-failure}))
        hits (if (map? result) (:results result) result)
        signals (when (map? result) (:signals result))
        {:keys [concepts relationships]}
        (when (seq hits)
          (unwrap! (ontology/subgraph context graph-id
                                      {:seeds (mapv :uri hits)
                                       :properties ["shop:partOf" "shop:compatibleWith"]
                                       :max-depth 2
                                       :max-concepts 10})))
        reached (remove #(zero? (:depth %)) concepts)
        fused (ontology/fuse {:search hits :graph reached})]
    (render-context context (take 6 fused) relationships signals)))
```

`unwrap!` throws an `ex-info` carrying the anomaly when a result has `:cognitect.anomalies/category`, and returns the result otherwise.

1. **Search.** `search` with `:signals #{:lexical :embedding}` fuses the two signals. `:limit 1` keeps the best hit as the seed.
2. **Walk.** `subgraph` follows the custom predicates from the seeds to depth 2. It reaches the worktable and the riser block at depth 1, and the trunnion at depth 2 through the refinement `shop:fastenedTo`. `subgraph` returns the concepts with `:depth`, so the seeds (depth 0) separate from what the walk reached.
3. **Fuse.** `fuse` takes a map of list name to ranked items. An item needs `:uri` and may carry `:ontology-id`. It returns each item with `:score` and `:ranks`, best first.
4. **Render.** `get-concept-map` returns concepts keyed by `[ontology-id uri]`, where the ontology id is the graph's UUID, even when you created the graph with a string id. Look concepts up with the `:ontology-id` the search, `subgraph` or `fuse` item carries, never with your own id. The node renders one line per concept, one per relationship and one per failed signal (`signals` is present only in `:partial` mode), and returns `{:graph-context text}`.

```clojure
(defn unwrap! [result]
  (if (and (map? result) (:cognitect.anomalies/category result))
    (throw (ex-info (:cognitect.anomalies/message result) result))
    result))

(defn render-context [context items relationships signals]
  (let [concepts (unwrap! (ontology/get-concept-map context {:ontology-ids (vec (distinct (map :ontology-id items)))}))
        line (fn [{:keys [ontology-id uri]}]
               (let [{:keys [label description]} (get concepts [ontology-id uri])]
                 (str "- " label ": " description)))]
    (str/join "\n" (concat (map line items)
                           (map #(str (:source-uri %) " " (:predicate %) " " (:target-uri %)) relationships)
                           (for [[signal {:keys [status message]}] (sort-by key signals)]
                             (str "signal " (name signal) " " (name status) (when message (str ": " message))))))))
```

Use `neighbours` instead of `subgraph` when one hop is enough. Use `expand` when you want activation scores that decay with distance. Use `paths` to show why a concept was included.

## Narrow a search with filters

`search` takes three filters that decide which concepts are candidates at all. They apply to every signal, before floors (`:min-scores`), windows (`:windows`), fusion, reranking and `:limit`. Ranks run 1 to k among the concepts that pass, so a filtered search returns the top `:limit` of what was asked for, never a larger search cut down afterwards.

Filters narrow the candidates; they do not produce them. Candidates come from the signals: query text for the lexical, embedding and late-interaction signals, `:seed-uris` for the graph signal. A search with filters and empty query text returns `[]`. To list concepts by a relationship alone, give the graph signal a seed: `{:signals #{:graph} :seed-uris ["urn:shop:bandsaw"] :related [...]}`.

| Filter | Shape | Keeps a concept when |
| --- | --- | --- |
| `:classes` | `["Tool"]` | It is an instance of a named class or of a sub-class of one. |
| `:exclude-classes` | `["PowerTool"]` | It is not an instance of a named class or of a sub-class of one. Composes with `:classes`: include first, then exclude. |
| `:related` | `[{:property "shop:partOf" :direction :incoming :concepts ["urn:shop:bandsaw"]}]` | It has a relationship through the property, in the direction, to one of the `:concepts`. Every requirement must hold. |
| `:attributes` | `[{:path [:spec :blade] :values ["steel"]}]` | Its value at the path in `:attributes` is one of `:values`. |

Details:

- **`:related`.** Name one `:property`, or `:properties` for several, any of which counts. A requirement counts the property's sub-properties, so naming `shop:partOf` keeps a concept linked through `shop:fastenedTo`. `:direction :outgoing` means the candidate is the subject; `:incoming` means it is the object. `:concepts` is optional: omit it to require only that some such relationship exists. Inverse and symmetric properties count in the direction a read reports.
- **`:attributes`.** A path key is a keyword or a string, either names the same key. Values compare with `=`. An absent value, including one under a missing step, is nil and matches only when `nil` is among `:values`.
- **`:classes` and `:exclude-classes` need no model.** A seed of another class still seeds the `:graph` signal's walk. It is not itself a result.
- **Undeclared names.** An included class the graph does not declare matches nothing, so the result is empty. An excluded class, or a `:related` property, that the graph does not declare is refused with an anomaly that names it, so a misspelling cannot silently leave a filter off. A malformed or empty filter value is refused too.

A complete graph and three filtered searches. `ctx` is the host context; each call returns concept records:

```clojure
(def graph-id (:ontology-id (ontology/create-ontology! ctx {:name "Workshop"})))
(doseq [c [{:class "Tool"} {:class "PowerTool" :super-classes ["Tool"]} {:class "Part"}]]
  (ontology/declare-class! ctx graph-id c))
(ontology/register-predicate! ctx graph-id {:predicate "shop:partOf" :policy {}})
(ontology/register-predicate! ctx graph-id {:predicate "shop:fastenedTo" :policy {:refines ["shop:partOf"]}})
(doseq [[uri label type attrs] [["urn:shop:bandsaw" "Bandsaw" "PowerTool" {:voltage 240 :spec {:blade "steel"}}]
                                ["urn:shop:handsaw" "Handsaw" "Tool" {:voltage nil}]
                                ["urn:shop:blade" "Saw blade" "Part" {:spec {:blade "steel"}}]
                                ["urn:shop:fence" "Saw fence" "Part" nil]]]
  (ontology/create-concept! ctx graph-id (cond-> {:uri uri :label label :description "a saw for timber"
                                                  :entity-type type}
                                           attrs (assoc :attributes attrs))))
(ontology/create-relationship! ctx {:source-ontology-id graph-id :source-uri "urn:shop:blade"
                                    :target-ontology-id graph-id :target-uri "urn:shop:bandsaw"
                                    :predicate "shop:fastenedTo"})

(defn uris [filters]
  (mapv :uri (ontology/search ctx graph-id (merge {:query-text "saw" :signals #{:lexical} :limit 10} filters))))

(uris {:classes ["Tool"] :exclude-classes ["PowerTool"]})
;; => ["urn:shop:handsaw"]   the bandsaw is a PowerTool; the blade and the fence are Parts
(uris {:related [{:property "shop:partOf" :direction :incoming}]})
;; => ["urn:shop:bandsaw"]   the object of a shop:fastenedTo relationship, a sub-property of shop:partOf
(uris {:attributes [{:path [:voltage] :values [nil]}]})
;; => ["urn:shop:blade" "urn:shop:fence" "urn:shop:handsaw"]   each has no :voltage
```

## The sheet

```clojure
(sheet/workflow "e4-main"
  (sheet/blackboard {:question :string :graph-context :string :answer :string})
  (sheet/sequence "main"
    (sheet/code "graph-context" :fn "my.ns/graph-context-node"
                :reads [:question] :writes [:graph-context])
    (sheet/llm "answer" :instruction "Answer the question from the graph context."
               :reads [:question :graph-context] :writes [:answer])))
```

The code node declares exactly the key it writes. The LLM node reads that key and the question.

## What the test asserts

- The recorded prompt contains the best lexical match and the custom-predicate-only concept.
- The code node's write is on the blackboard, and the answer is the LLM node's write.
- A node whose embedding signal has no index fails and names the signal. The LLM node never runs.
- With `:on-signal-failure :partial`, the node succeeds and its context records the failed signal's status.

Read [testing](testing.md) for how the test runs the sheet.
