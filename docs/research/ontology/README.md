# Ontology research corpus

This tracked, date-free corpus is the reproducibility anchor for research that informs ORC's ontology architecture. Grills, PRDs, issues, handoffs, and live proofs remain separate decision/work artifacts and link here rather than duplicating research claims.

## Corpus

- [Prior-art inventory](prior-art-and-research-lessons.md) — the complete synthesis of internal reports, external standards, papers, upstream implementations, and lessons considered.
- [Claim ledger](claim-ledger.md) — material claims with validation verdicts and the exact narrower statement ORC may rely on.
- [Provenance manifest](provenance-manifest.md) — source identity sufficient to reproduce the validation.

## Provenance contract

Every material claim records, as applicable:

- authoritative URL;
- title and version or publication identity;
- repository commit SHA for source-code claims;
- page, section, or source-line locator;
- artifact checksum;
- validation date in the manifest metadata, not the narrative filename;
- classification as normative standard, empirical result, tutorial heuristic, upstream implementation fact, or ORC inference;
- verdict: verified, qualified, unverified, or falsified;
- the narrower statement ORC is entitled to rely on.

Large, licensed, private, or otherwise unsuitable raw artifacts may remain outside the repository only when the manifest records an approved immutable location, checksum, and access expectation. A mutable Desktop path or vanished temporary clone is not reproducible provenance by itself.

## Interpretation rules

- Prior art demonstrates feasibility or supplies a mechanism; it does not validate ORC's exact transfer without local evidence.
- Standards claims are separated from tutorials and modeling heuristics.
- A heuristic does not become a correctness gate unless a ratified ORC requirement supplies the missing normative premise.
- Conflicting or falsified claims remain in the ledger with their verdict; they are not deleted from history.
- Current code and live measurements outrank stale status prose about implementation state.

## Artifact boundary

Historical dated records remain unchanged. New research documents use stable,
narrative names. The promoted inventory is preserved byte-for-byte; corrections
and qualifications live in the claim ledger rather than rewriting its history.
