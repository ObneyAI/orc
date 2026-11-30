# Tree rerankers

`tree-reranker` turns any ORC tree (a decision model, an LLM judge, a cross-encoder behaviour tree) into a reranker for the ontology library's search. You name the blackboard keys that carry the query, the candidates and the judgments. ORC never infers a shape from the tree's outputs.

```clojure
(def judge
  (sheet/workflow "fit-judge"
    (sheet/blackboard {:query :string
                       :candidates [:vector [:map [:uri :string] [:label :string] [:description :string]]]
                       :judgments  [:vector [:map [:uri :string] [:fitness :double]
                                                  [:unfit? :boolean] [:reason :string]]]})
    (sheet/sequence "main"
      (sheet/code "judge" :fn "my.ns/judge-candidates"
                  :reads [:query :candidates] :writes [:judgments]))))

(let [reranker (ontology/tree-reranker ctx
                 {:id "fit-judge" :tree judge
                  :query :query :candidates :candidates :ranked :judgments
                  :score :fitness :exclude :unfit?})   ; :exclude is optional
      ctx      (assoc ctx :ontology/rerankers {"fit-judge" reranker})]
  (ontology/search ctx graph-id {:query-text "bandsaw table" :signals #{:lexical}
                                 :rerank "fit-judge" :rerank-depth 10}))
```

## What the contract is

The construction call reads the tree's declared blackboard schema and throws an `ex-info` naming the mismatch when:

- `:query` is not declared as a string.
- `:candidates` is not a vector of maps with a string `:uri`.
- `:ranked` is not a vector of maps with a string `:uri`.
- the `:score` field is not a number.
- the `:exclude` field is not a boolean.
- a pointer names a key the tree does not declare.

It builds the tree once, at construction.

## What a rerank does

1. It runs the tree with the query and the candidates. Each candidate carries only the fields the declared candidate map names.
2. It orders the judgments by score, highest first, keeping the tree's order on ties.
3. It drops the judgments whose `:exclude` field is true.
4. Every other declared judgment field (not the URI, the score or the exclusion) comes back as the result's `:rerank-annotations`. The score is the result's `:rerank-score`.
5. A tree run that does not succeed, or a judgment that breaks the contract (no numeric score, a URI that is not a candidate, a URI judged twice), fails the rerank. The search fails and names the reranker, or with `:on-signal-failure :partial` it keeps the fused order.
