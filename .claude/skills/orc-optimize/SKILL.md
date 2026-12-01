---
name: orc-optimize
description: Set up GEPA prompt optimization for an ORC workflow
---

# GEPA Prompt Optimization

Optimize model-step instructions in an ORC workflow using GEPA (Genetic-Pareto Prompt Optimizer). A GEPA run is a set of ORC workflows, so the engine runs, retries, budgets, recovers and traces every evaluation, grade and proposal. Read `docs/GEPA-GUIDE.md` for the full reference.

## Require

```clojure
(require '[ai.obney.orc.gepa.interface :as gepa])
```

## Overview

GEPA improves model-step instructions through:
1. **Reflective mutation**: a proposal step reads the failures and feedback of a training minibatch and writes a better instruction
2. **Pareto selection**: the frontier keeps the candidate that is best on each validation example
3. **Rounds**: each round picks a parent, evaluates it on a minibatch, proposes a child, and accepts the child only when it strictly beats its parent on that minibatch

Parents, components, minibatches and merges follow the gepa library 0.1.4 for a seed. Merge is off by default.

## Setup

### 1. Choose how to grade

A grade is a score from 0.0 through 1.0 with optional feedback.

```clojure
;; A custom function: any score+feedback function, including one that runs
;; your own judge workflow or asks a decision model
(fn [example output] {:score 1.0 :feedback "why"})

;; Structural
(gepa/make-exact-match-metric "answer")
(gepa/make-contains-metric "answer")

;; The built-in judge workflows
(gepa/make-judge-metric
  {:grounding 0.35
   :completeness 0.25
   :instruction-following 0.25
   :reasoning 0.15})
;; or pass :judges {:grounding 0.5 :completeness 0.5} in place of :metric-fn
;; or {:weights {...} :model "..." :output-mode :marker}: :output-mode (:json-schema, :function-calling
;; or :marker) is the request mode the judges ask in. Whether a mode other than the default works
;; better depends on the model; test it on yours.
```

Give a custom function a stable `:metric-id` and `:metric-revision` so a restarted process finds it again.

### 2. Define examples

```clojure
(def examples
  [{"question" "What is 2+2?" "answer" "4"}
   {"question" "Capital of France?" "answer" "Paris"}
   {"question" "Largest ocean?" "answer" "Pacific"}])
```

### 3. Start the optimization

Every model step with a name and an instruction is optimized, keyed by its name.

```clojure
(gepa/optimize! ctx
  {:sheet-id sheet-id
   :trainset examples
   :valset examples
   :metric-fn (gepa/make-exact-match-metric "answer")
   :config {:max-metric-calls 30}
   :block? false})
```

A later `optimize!` of the same workflow continues the latest completed run; pass `:inherit-from-previous false` to start fresh or `:inherit-from optimization-id` to continue a particular run.

### 4. Check results

```clojure
(gepa/get-progress ctx optimization-id)       ;; status, metric calls, reflection tokens, best score
(gepa/get-best-candidate ctx optimization-id)
(gepa/get-population ctx optimization-id)
(gepa/get-pareto-frontier ctx optimization-id)
(gepa/get-continuation ctx optimization-id)   ;; what the run continued
```

A run is a durable ORC execution. If the process stops, register custom metrics again with `gepa/register-metric!`, then:

```clojure
(gepa/resume! ctx optimization-id)
;; => {:status :resumed :boundary :root-run ...}
;; or {:status :already-terminal ...}
```

### 5. Apply and publish the winner

```clojure
;; The exact immutable source version is mandatory.
(gepa/apply-winner! ctx optimization-id 3)
;; => {:source-version 3 :target-version 4
;;     :source-fingerprint ... :target-fingerprint ...}
```

Optimization never silently mutates a published workflow. Applying a completed winner updates the draft and publishes a new immutable version with source and target fingerprints.

## Key Concepts

- **Candidate**: an instruction per model step, with a score per validation example
- **Pareto frontier**: the candidates that are best on at least one validation example
- **Round**: one parent, one component, one training minibatch, one proposal
- **Budget**: `:max-metric-calls` counts graded example runs; `:max-reflection-tokens` counts proposal tokens; it is checked before each round
- **Optimization origin**: workflow runs under an optimization are never assessed automatically and never feed Living Descriptions

## Reference
- `docs/GEPA-GUIDE.md`: full GEPA guide
- `docs/adr/0012-gepa-runs-as-workflows-and-matches-the-reference-library.md`: why GEPA runs as workflows
- `docs/SELF-IMPROVING-LOOP.md`: how evaluation feeds continuous improvement
