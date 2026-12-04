# Cutting a tenant over to the learning ontology

ORC keeps its learning knowledge in one learning ontology per tenant, in the ontology library. A tenant whose store an earlier ORC wrote holds that knowledge only as ORC events: descriptions, claim deltas and mints, under their earlier `:ontology/*` names. The **cutover** replays that history into the tenant's learning ontology, once.

## What happens without a host doing anything
- The tenant's **first learning decision** runs the cutover before it writes. No decision ever lands on a half-migrated ontology, and a family the history minted is never minted again.
- **Readers see none of the history until the cutover has run.** This covers description search, R-Inject, classification and the family search. A tenant that reads before its first decision therefore classifies and injects as if it had learned nothing.

## What a host should do
Run the cutover for each tenant **before it serves traffic**, for example at deploy:

```clojure
(require '[ai.obney.orc.ontology.interface :as ontology])

(ontology/cut-over! ctx)   ; ctx is the context the host gives ORC commands, for one tenant
;; => {:batches n}         ; n replay batches appended; 0 when there was nothing to do
```

- **Safe to run again.** A tenant already cut over, or with no earlier history, returns `{:batches 0}` and gains no event.
- **Resumes after an interruption.** An interrupted cutover leaves no marker, and the next call, or the next learning decision, finishes it. The replay is idempotent.
- **Concurrent processes are safe.** A second process either finds the marker or finishes the replay itself. The marker is written once.
- **Cost.** The cutover reads the tenant's learning history once and writes one batch per history event that changes the learning ontology. Run it for large tenants in a deploy window.
- **Indexes.** The description and family indexes are derived data, so the first search after the cutover catches them up.
- **The description index rebuilds once.** Its definition names the classes it covers (tree classes, node types, trees and node instances, with their sub-classes), so tree summaries stay out of description search. A host that keeps index files between starts builds a fresh description index once, re-encoding every description; orc-dev builds its indexes at every start anyway. To keep the first classification after a deploy from waiting on the rebuild, catch the index up at deploy (`catch-up-index!` from the ontology library), after the cutover.
- **A tenant's learning ontology gains the workflow class** (`learning:Workflow`) with its first tree summary, in that summary's append. Nothing needs to run for it.

## What the cutover writes, and what it leaves
- **It writes the learning ontology only,** creating it with its schema when it does not exist.
- **Its marker** is one ORC event, `:living-description/learning-history-replayed`, recording the batches and the last event it covered.
- **It never writes a target that a learning decision already wrote after the learning ontology was created.** That decision folded the target's whole history, so the target is current.
- **The managed graphs of earlier versions are left as they are:** "Tree class ontology" (`tree-class:` URIs) and "Behavioral subtree ontology" (`behavioral-subtree:` URIs). Nothing reads or writes them any more. The ontology library cannot delete an ontology, so they and their events stay in the store as history.

## Checking a tenant
- **Cut over:** the store holds a `:living-description/learning-history-replayed` event for the tenant, or the tenant has no learning history.
- **Content:** `(ontology/get-description ctx granularity target-id)` and `(ontology/get-claims ctx granularity target-id)` return what the tenant learned. The managed graphs are not a source to compare against: they never held the descriptions.

## Hosts known today
- **orc-dev** keeps its events in memory, so every start is a fresh tenant with no history. Nothing to do.
- **orc-sessions** has durable stores written by earlier ORC versions. Its migration (slice 39) runs `cut-over!` per tenant before serving.
