# Show a model the graph's schema and its instances

A model traverses a graph well when it knows two things:
- **the schema (T-box):** the classes, the predicates, and what each predicate allows;
- **the instances (A-box):** the concepts and relationships that matter to the task.

A code node reads both through the library's public API and writes text to its own blackboard key, which an LLM node reads, as in [code-node search](code-node-search.md).

## The schema
`(ontology/get-ontology ctx graph-id)` returns the ontology's metadata and two maps:
- `:classes` is keyed by class name. Each class lists its `:super-classes`, `:disjoint-with` and `:equivalent-to`.
- `:predicate-policies` maps each predicate to its rules: `:domain`, `:range`, `:transitive?`, `:symmetric?`, `:inverse`, `:hierarchical?`, `:functional?`, `:inverse-functional?`, `:refines` and `:equivalent-to`. It holds the library's built-in predicates (`skos:broader`, `owl:sameAs`, `rdfs:subClassOf` and others) as well as the graph's own.

The read takes no concepts, so its cost does not grow with the graph.

```clojure
(defn render-schema
  "The graph's classes and its own predicates, one line each, for a prompt."
  [{:keys [classes predicate-policies]} own-predicate?]
  (str/join "\n"
            (concat
             (for [[class {:keys [super-classes]}] (sort-by key classes)]
               (str "class " class (when (seq super-classes) (str " is a " (str/join ", " super-classes)))))
             (for [[predicate {:keys [domain range transitive? symmetric? inverse]}] (sort-by key predicate-policies)
                   :when (own-predicate? predicate)]
               (str "property " predicate
                    (when domain (str " from " domain))
                    (when range (str " to " range))
                    (when transitive? ", transitive")
                    (when symmetric? ", symmetric")
                    (when inverse (str ", inverse " inverse)))))))

;; In the code node: (render-schema (ontology/get-ontology ctx graph-id) #(str/starts-with? % "shop:"))
;; class Engine is a Part
;; class Part
;; property shop:partOf from Part to Part, transitive
```

## The instances
Give the model the part of the graph the task needs, not all of it. `search` finds the starting concepts. `neighbours`, `expand`, `paths` and `subgraph` follow the predicates from there. The table in the skill's main page says which function suits which need, and [code-node search](code-node-search.md) renders the result.

## The whole graph
`(ontology/export-turtle ctx graph-id)` returns:
- `:turtle-output`, the prefixes and then one statement per line;
- `:triple-count`.

It is the schema and every concept and relationship, without loss. Check `:triple-count` before putting it in a prompt. A graph of a few hundred statements fits; a graph of thousands of concepts does not. For a large graph, give the model the schema and the task's part of the instances.
