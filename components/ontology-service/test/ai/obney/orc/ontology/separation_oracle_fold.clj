(ns ai.obney.orc.ontology.separation-oracle-fold
  "The ONE definition of how a frozen event log is folded for the separation
   oracle (E13/E17). Both the capture namespace and the self-check test use it,
   so the oracle can never be folded two different ways.

   Pure: no store, no clock, no I/O. It applies exactly the multimethods the
   production read models apply (`descriptions` and `claim-guard` in
   `core/read_models.clj`), filtered by exactly the event-type sets those read
   models subscribe to."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [clojure.edn :as edn]
            [clojure.set :as set]))

(def edn-readers
  "Readers for the tagged literals Grain's event store puts on events
   (`:event/timestamp` is a java.time.OffsetDateTime). Reading them back as the
   same types means a frozen event is value-equal to the event the store
   returned."
  {'time/offset-date-time #(java.time.OffsetDateTime/parse %)
   'time/instant #(java.time.Instant/parse %)})

(defn read-scenario-string [s]
  (edn/read-string {:readers edn-readers} s))

(def descriptions-event-types
  "The event types the `:ontology/descriptions` read model subscribes to."
  (set/union logic/description-events logic/claim-events))

(def claim-guard-event-types
  "The event types the `:ontology/claim-guard` read model subscribes to."
  logic/guard-events)

(defn fold-descriptions
  "Fold `events` (append order) through the descriptions read-model fold."
  [events]
  (reduce logic/descriptions* {}
          (filter (comp descriptions-event-types :event/type) events)))

(defn fold-claim-guard
  "Fold `events` (append order) through the claim-guard read-model fold."
  [events]
  (reduce logic/claim-guard* {}
          (filter (comp claim-guard-event-types :event/type) events)))

(defn fold-outputs
  "The oracle's `:outputs` for an event log."
  [events]
  {:descriptions (fold-descriptions events)
   :claim-guard  (fold-claim-guard events)})
