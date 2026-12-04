# EV-9C automatic-close reachability dossier

**Status:** resolved and ratified for v1; ready for propagation and implementation.

## Proven contradiction

The pre-repair public EV-9 contract could not reach the success precondition of `CloseUnanswerableQuestion`.

- Every successful Intervention completion requires one unique later Question evaluation descended from its focal
  trace.
- Producer identities are evaluation-scoped. That later evaluation freezes a new catalog whose Producers initially
  have status `available`.
- Close requires that exact resulting evaluation to remain latest and every Producer in it to be `completed`.
- Completing all Producers from one baseline therefore creates a later evaluation generation containing fresh
  available Producers. Sequential latest-generation work repeats the same moving frontier.
- A lawful evaluation cannot escape through an empty catalog: every run owns at least one Source pass, and the v1
  policy admits at least the Source-pass remodel coordinate. The public boundary rejects a run with no Sources.

A throwaway real ORC/Grain public-boundary prototype proved one completion, four same-baseline completions, sequential
latest-evaluation completions, sibling lineage rejection, replay-stable evaluation identity, and the nonempty catalog
invariant. Fresh independent inspection accepted the result and deleted the prototype directory.

This is a specification-design contradiction. Automatic close is still aspirational, so there is no implemented
close defect to patch.

## Rejected simple repair: close against the baseline catalog

Checking only the completed Intervention's baseline catalog is reachable, but unsafe. An earlier focal may land new
evidence and change the successor catalog's immutable inputs. Declaring the old worklist exhausted could close the
Question while the latest evaluation contains genuinely new work. That violates the existing rule that older
Producer history cannot poison a new Evidence gap.

## Superseded first repair: evaluation-bound exact-recipe tuple

The first ratified repair kept Producer identities and membership evaluation-scoped and attempted to make completion
exhaust the same immutable recipe tuple wherever that tuple appeared in later evaluations of the same run-owned
Question. DET-E2E-194 then proved this tuple unreachable because its `input-digest` is evaluation-bound. The later
versioned semantic-recipe refinement below supersedes this tuple; this section is retained only as the narrative step
that exposed why a separate identity was required.

That superseded equivalence tuple included:

- Producer kind;
- behavior identity and version;
- closed scope;
- ordered input references;
- input digest.

Under that first repair, later evaluation-scoped Producer occurrences with the exact tuple would have become
`completed` only while still `available`. Already claimed or failed work would not have been overwritten, and changed
coordinates would have remained `available`. Those safety properties remain ratified below, but equality no longer
depends on the evaluation-bound `input-digest`; it depends on the separate versioned semantic recipe identity and
exact canonical-body equality. The latest resulting evaluation remains the close authority.

The intended repair preserved both requirements:

- unchanged work is not regenerated forever merely because evaluation identity changed;
- new evidence cannot inherit exhaustion from older work.

The completion event remains the durable cause under the refined contract. Projection/replay derives semantically
equivalent completion from the exact completed Producer's frozen facts; callers do not author carry-forward status.

## Other alternatives

- Close against the baseline catalog: smallest code change, but can ignore successor work and is not recommended.
- Separate evaluation from Producer admission: conceptually clean, but changes the current evaluation/catalog atomic
  boundary and is a larger v1 redesign.
- Introduce an explicit terminal/exhausted catalog generation: preserves the latest-catalog rule but adds another
  lifecycle and identity mechanism without solving how unchanged versus changed recipes inherit status.

## First resolution, superseded by the semantic-identity refinement

The first resolution adopted exact immutable-recipe completion carry-forward so the latest catalog could become
honestly exhausted without inheriting completion across changed evidence. Its intended exact-match inheritance and
changed-coordinate non-inheritance remain binding, but the separate versioned semantic identity below supersedes the
evaluation-bound tuple originally chosen to determine a match.

## Propagation finding: the current input digest is evaluation-scoped

DET-E2E-194 reached one genuine prerequisite RED before the intended status assertion. Two real Producer occurrences
from different evaluations matched on Producer kind, behavior identity/version, closed scope, and ordered input
references, but their current `input-digest` values differed. Production derives that digest from canonical catalog
input containing the evaluation-specific frontier identity and digest; the frontier body itself includes the
evaluation trace. Distinct evaluations therefore could not satisfy that then-ratified tuple even when the executable
recipe was otherwise unchanged.

Independent inspection reproduced the exact test twice at `1 test / 50 assertions / 1 failure / 0 errors`, with tuple
equality as the sole failure. DET-E2E-194 remains unchecked and earns no carry-forward credit. The separate
completion-before-future-catalog seam is recorded as unchecked DET-E2E-195.

## Ratified refinement: versioned semantic recipe identity

A throwaway three-evaluation public ORC/Grain prototype compared three repairs. Fresh independent inspection accepted
the direction and deleted the prototype.

- Omitting a digest is unsafe: changing only the Evidence gap left the raw Producer coordinates equal.
- Redefining the existing `input-digest` would break its established evaluation-bound meaning and create mixed-history
  replay semantics.
- A separate versioned semantic recipe identity preserved equality across unchanged later evaluations while detecting
  changed Evidence gaps, canonical values, provenance, eligibility, reasons, and Question identity.

The canonical recipe body includes an explicit recipe version, run and Question identities, Evidence gap,
Producer kind, behavior identity/version, closed scope, ordered references, and the exact frozen kind, canonical
payload, eligibility, and ineligibility reason for ledger-backed referenced inputs. It excludes evaluation, catalog,
frontier, trace and cutoff identities; timestamps; Producer identity; lifecycle/result fields; unrelated frontier
entries; and stored semantic payload hashes.

Safety requirements are part of the ratified contract:

- reconstruct only from immutable Producer/catalog/frontier and durable referenced facts, never the mutable current
  ledger;
- resolve each ledger-backed reference exactly once with its expected kind and eligibility, otherwise fail closed as
  not equivalent;
- expose an explicit `semantic-recipe-version` beside `semantic-recipe-digest`;
- use the versioned digest only as an index/integrity value, then compare exact reconstructed canonical bodies or bytes
  before inheriting completion;
- preserve the current `input-digest` byte-for-byte;
- support both event orders and never overwrite a matching Producer already `claimed` or `failed`.

The product decision is ratified. `specs/ontology.allium` and the story-ordered source documents now carry this exact
contract. The Allium plan remains 915 because the change expands existing Producer/Intervention entity-fields,
Evaluate-success, Complete-success, and frozen-exhaustion obligations rather than adding stable IDs.

## First semantic-identity propagation RED

DET-E2E-194 now translates only the first completion-after-later-evaluation vertical tracer. The real fixture's first
Producer is a lawful non-ledger-backed `remodel-and-extract` recipe, so the test does not infer ledger resolution from
an empty ledger match. It independently constructs each canonical recipe body from public immutable frozen Producer
facts, includes the explicit recipe version, and proves value- and byte-equality across the baseline and later
occurrences while their evaluation-scoped Producer IDs and `input-digest`s remain distinct.

The exact run is `1 test / 59 assertions / 5 failures / 0 errors`. Its 54 passing assertions include the real causal
journey, non-ledger classification, equal reconstructed bodies, and durable completion fact. The five isolated
failures are the missing Producer semantic version, missing Producer semantic digest, missing Intervention semantic
snapshot, later live occurrence remaining `available`, and replayed later occurrence remaining `available`.
DET-E2E-194 therefore remains unchecked with no coverage credit. Ledger-backed exact resolution, digest collision,
changed/unresolved input, claimed/failed preservation, and completion-before-future-evaluation ordering remain
separate pending vertical cycles.

## Completion carry-forward safeguard progression

The first live-order implementation was independently accepted twice at `1 / 59`. A ledger-backed safeguard then
proved exact-once expected-kind/eligibility reconstruction, including missing, duplicate, wrong-kind, and
wrong-eligibility fail-closed histories, at `1 / 57`; changing only stored `semantic-payload-hash` did not change
semantic equality. Weakening exact-once resolution made only the duplicate history complete incorrectly before
byte-exact restoration.

The next collision safeguard drives a real second authorized Evaluation whose non-ledger-backed canonical recipe
changes exactly its Evidence gap and remains available through live projection and ordinary replay. A replay-only
adversary changes no immutable fact except the two Producer semantic digests and the baseline Intervention snapshot,
then assigns the two unequal bodies one controlled digest while recording that both individually pass integrity. Their
independently canonicalized bytes differ, and the later occurrence remains available at `1 / 55`. Removing exact body
and byte comparison makes only that collided occurrence complete incorrectly before byte-exact restoration. This
closes the digest-collision subcase, not DET-E2E-194: changed ledger-backed canonical payload, claimed/failed
preservation, and completion-before-future-evaluation ordering remain pending, with no obligation credit yet.
