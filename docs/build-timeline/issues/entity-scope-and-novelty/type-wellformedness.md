# Defect 3 — nothing validates that a concept's type/URI is well-formed

## The short version

A landed concept's identity is `<normalized-entity-type>/<key-values>`
(`mint-canonical-uri`). The **entity-type** in that prefix is a **free string
the model writes** — first as `:type` in the Model node's `:entity-types`,
then as `:entity-type` on each draft the authored transform mints. **No stage
validates that this string is well-formed** (non-single-char, not a raw column
fragment, not a per-row value). The only guards that touch it are a
*membership* check and a *presence* check — never a *shape/quality* check. So a
type built from a column prefix or a split token flows straight into the URI
type-prefix and lands (the observed single-letter and prefix-fragment
artifacts).

## Path from source column → concept type/URI (cited)

1. **Model authors the type — no format constraint.**
   `model-spec-contract-schema` types `:type` as bare `[:string]`
   (`model_subbehavior.clj:158`). The prompt *asks* for real-entity type names
   and never a container/column name, but that is prose. Any string is a
   structurally valid `:type`.

2. **Extract author sets `:entity-type` per draft — the primary leak.** The
   transform-author prompt (`extract_subbehavior.clj:666` →
   `discovery_tree/transform-node-prompt`) tags every draft with `:entity-type`
   = the model-spec `:type`, and the vocabulary-binding guidance
   (`vocabulary_binding.clj:487`) says "NEVER derive one from a
   container/sheet/table name." **But the transform is model-authored Clojure
   and nothing enforces this.** A transform that computes `:entity-type` from a
   per-row **value** or a **column-name fragment** produces exactly the
   observed shapes (a prefix-code column concatenated with a base word; a
   single-letter code column used verbatim). This lives in *how the authored
   transform assigns `:entity-type`*, grounded in row keys/values surfaced by
   `key-shape-block` (`discovery_tree.clj:558-587`).

3. **Apply + bind — a membership gate, not a well-formedness gate.**
   `apply-transform-for-container-code` (`extract_subbehavior.clj:629-891`):
   `bind-draft-types` (`:771`) *excludes* a draft whose `:entity-type` is not
   a normalized-exact member of the vocabulary and surfaces it in
   `:freelanced-drafts` (`:777`). **This is the one real guard — but it only
   asks "is this type in the vocab?", never "is this type well-formed?".** A
   junk type lands iff it is *in* the vocab (i.e. the Model authored it) — a
   single-char or column-fragment vocab entry is honored, not rejected.
   `admit-proposal` (`:672`; `vocabulary_binding.clj:328-401`) is a **second
   leak**: a freelanced type can be *admitted* if it declares
   `:uri-keying-fields` resolving to real sampled columns — it checks
   blank-type, name-collision, missing keying fields, keying-field-not-in-
   sample, but **not the `:type` string's shape**. `{:type "H" :uri-keying-
   fields ["Element ID"]}` against a sheet that really has `Element ID` is
   admitted.

4. **Single-container node bypasses binding entirely.** `apply-transform-code`
   (`extract_subbehavior.clj:447-501`) returns `:concept-drafts` **raw, with no
   `bind-draft-types` call** — whatever the transform emitted lands with zero
   vocabulary enforcement.

5. **Canonicalize turns the type into the URI prefix — no check.**
   `canonicalize-drafts` (`:1298`) → `mint-canonical-uri` (`:1283`): the
   `:entity-type` is normalized (lowercase + strip non-alphanumeric,
   `vocabulary_binding.clj:36-51`) and becomes the URI prefix
   `str normalized-type "/" (join "/" values)` (`:1296`). The only conditions
   checked are "type in the type-index" and "keying values recoverable"
   (`:1335-1345`). A single-char or fragment type satisfies both.

6. **Landing gate checks presence only.** `validate-concept-draft!`
   (`rlm_discovery.clj:1509`) / `partition-concept-drafts` (`:1546`) accept a
   draft iff `(and (map? c) (:uri c) (:label c))`. The concept-created event
   schema (`interface/schemas.clj:197-201`) types `:uri`/`:label` as bare
   `:string` with no min-length/pattern. The junk-typed concept is fully valid
   at landing.

## Is there any well-formedness guard today? No.

The three checks that touch type/URI are all orthogonal to shape:

- **Membership** — `bind-draft-types` (per-container path only): type ∈ vocab.
- **Presence** — `validate-concept-draft!` + schema: `:uri`/`:label` non-nil.
- **Recoverability** — `mint-canonical-uri`: keying values present, else
  honest-degrade (which *keeps the original author URI*, itself possibly junk).

None checks that a type / URI-prefix is more than one char, is not a bare
column header, or looks like a discovered entity rather than a code fragment.
The empty-vocabulary hard stop (`:1909`) catches only a *fully* empty
vocabulary — a vocab with one legit type plus junk sails through.

## Dedup interaction — junk entrenches as permanent fragmentation

`uri-type-prefix` (`dedup_cascade.clj:665`) reads the substring before the
first `/` as the type-prefix; the identity KEEP-guard (`:761` / `:895`) keeps
two same-prefix, different-URI concepts apart. A malformed prefix means each
junk type forms its **own** keying scheme, so the ~200 junk concepts (a) never
merge with the real entity they were split from, and (b) mutually block under
the identity guard — entrenching as permanent fragmentation. A degraded draft
whose kept URI has no `/` yields a nil prefix (`:676`), so the guard silently
falls through for it. The cascade faithfully treats malformed prefixes as
first-class schemes.

## Natural general seam for a well-formedness guard

Two complementary chokepoints, both format/domain-agnostic:

1. **`canonicalize-drafts` / `mint-canonical-uri`
   (`extract_subbehavior.clj:1283-1387`)** — the single deterministic step
   every landed concept's identity passes through, and the last point that
   still has the type string *before* it becomes a URI prefix. It already has
   an honest-degrade channel (`:degraded`, `:1378-1383`). A predicate here that
   routes any draft whose normalized `:entity-type` fails well-formedness to
   `:degraded` catches **all** paths, including the bind-bypassing
   single-container node.

2. **`partition-concept-drafts` / `validate-concept-draft!`
   (`rlm_discovery.clj:1509,1546`)** — the universal landing gate that already
   partitions valid vs malformed, counts, and samples into provenance
   (`:malformed-concepts-skipped` / `:malformed-samples`, `:1471-1475`).
   Extending its validity predicate beyond "has `:uri` + `:label`" routes junk
   into the *existing* quarantine with zero new plumbing — the most general
   seam, downstream of every extraction path.

Supporting: **`vocabulary_binding/canonical-types` (`:150`)** already filters
on `(seq (normalize-name type))` — the exact spot to strengthen so a malformed
type cannot enter the vocabulary; and **`admit-proposal` (`:328`)** should
share the same predicate so a malformed type cannot be admitted as a proposal.

**What the guard checks** (structural, no phrase-matching), on the *normalized*
type / URI type-prefix: (a) **min length ≥ 2** (rejects single-letter types);
(b) **not equal to, nor a trivial affix of, a real source column-header** from
the container's `:header` / sampled keys (rejects column-fragment / split-token
types); (c) most generally, **resolves to the model-spec vocabulary** — which
the per-container bind path already requires, so the fix is to make that
requirement *universal* (enforce at the canonicalize/landing chokepoint, not
only in the per-container branch) plus the shape checks so an
in-vocab-but-degenerate entry is also caught. Violators route to the existing
`:degraded` / `:malformed-concepts-skipped` provenance, never minting a
garbage-prefixed URI.

### Key anchors

- `extract_subbehavior.clj`: `mint-canonical-uri` 1283; `canonicalize-drafts`
  1298; `apply-transform-for-container-code` 629 (bind 771, admit 672,
  freelanced 777); `apply-transform-code` (no-bind) 447; empty-vocab hard stop
  1909.
- `discovery_tree.clj`: `transform-node-prompt` 666; `key-shape-block` 558.
- `model_subbehavior.clj`: `:type` `[:string]` at 158.
- `vocabulary_binding.clj`: `normalize-name` 36; `canonical-types` 150;
  `bind-draft-types` 241; `admit-proposal` 328.
- `dedup_cascade.clj`: `uri-type-prefix` 665; identity guard 761 / 895.
- `rlm_discovery.clj`: `validate-concept-draft!` 1509; `partition-concept-
  drafts` 1546.
- `interface/schemas.clj`: `:ontology/concept-created` 197.
