(ns ai.obney.orc.ontology.core.source-identity
  "One deterministic identity contract for canonical Evolution Source inputs."
  (:require [clojure.string :as str])
  (:import (java.nio.charset StandardCharsets)
           (java.security MessageDigest)
           (java.util HexFormat)))

(def inline-content-marker
  "A namespace marker impossible in an admitted filesystem path."
  "\u0000content-sha256:")

(defn admissible-path-value?
  "True when an optional path value cannot enter the reserved inline domain."
  [path]
  (or (nil? path)
      (and (string? path) (not (str/includes? path "\u0000")))))

(defn- identity-part [value]
  (let [s (cond
            (keyword? value) (name value)
            (some? value) (str value)
            :else nil)]
    (when-not (str/blank? s)
      (str/trim s))))

(defn- content-hash [content]
  (.formatHex (HexFormat/of)
              (.digest (MessageDigest/getInstance "SHA-256")
                       (.getBytes ^String content StandardCharsets/UTF_8))))

(defn source-id
  "Return the stable Model-spec/provenance coordinate for `source`.

   A nonblank path remains authoritative and preserves the established
   `type:path` identity even when content is also supplied. Pathless inline
   string content uses a bounded SHA-256 digest instead of embedding raw data."
  [{:keys [type path content]}]
  (let [type-part (identity-part type)
        path-part (identity-part path)
        content-value (when (and (string? content) (not (str/blank? content)))
                        content)]
    (cond
      path-part (str/join ":" (keep identity [type-part path-part]))
      content-value (str type-part ":" inline-content-marker
                         (content-hash content-value))
      type-part type-part
      :else nil)))
