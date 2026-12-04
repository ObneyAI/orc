# Follow-ups after the ontology separation

Work agreed with the owner for after the separation's pull requests, each its own change.

## The library deletes an ontology
A consumer can delete an ontology it no longer uses. The library has create and update for an ontology, and delete for a concept, but no delete for an ontology, so an ontology a host stops using stays as history. Proposed design, each point to confirm when the work starts:
1. **What delete means.** A recorded decision. Afterwards every read, search, export and write treats the ontology as not found. Its history stays in the event log, because an event store never erases; physically erasing data is a storage operation outside the library.
2. **Its identifier.** A deleted ontology's identifier is not reused, so a new ontology never inherits the old one's history on replay.
3. **Other ontologies that point into it.** A delete is refused while another ontology holds a relationship to one of its concepts, and the refusal lists those relationships, as a schema change that would break existing data is refused with its violations.
4. **Its indexes.** Dropped with it; a search across several ontologies skips it.
5. **A write racing the delete.** A write prepared before the delete and committed after it is refused, like any write whose guard changed.
6. **ORC.** After a tenant's cutover, ORC deletes its two earlier managed graphs as the cutover's last step. They held only projections of ORC's own events, and the learning ontology and ORC's history hold everything learned.

## Legacy tool arguments typed `:any`
A tool bound to a node with only its argument names (`:options :tool-arg-specs`) gets each argument typed `:any` in the contract shown to the model (`bound-tool-contracts` in orc-service). ORC does not use `:any` schemas; legacy tools need a declared argument type, for example by requiring a tool contract.
