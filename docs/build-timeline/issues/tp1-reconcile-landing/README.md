# TP-1 — delta-scope the per-window reconcile landing (pseo throughput)

Local working set (never staged/committed). Slices of
`../../prd/tp1-delta-scope-reconcile-landing.md`. Grounded in the TP-1 grill +
the forensic in `../scale-regroup/current-evidence.md` ("TP-1 root cause").

## The story
After the reconcile-dedup correctness wave (proven), pseo still times out at
39 min — pure windowed identity-resolution + landing of ~18k DISTINCT observations
(0 equivalences). Dominant cost: homogeneous wide-stats observations collapse into
a few GIANT LSH buckets → ~17M candidate pairs scored per peak window, EVERY one
`:distinct` — wasted, because the W3 keying-guard already proves same-scheme/
different-URI pairs distinct from the URI alone, before any merge tier. Fix: don't
enqueue those pairs (the keying-guard relocated to blocking-time).

## Slices (build order)
| # | Slice | Type | Blocked by |
|---|---|---|---|
| [S1](S1-grain-preblock.md) | Grain pre-block (keystone) + property test | AFK | none |
| [S2](S2-floor-delta-scope.md) | Floor: point-lookup existing-by-uri + threaded blocking-index | AFK | S1 **+ re-measure gate** |
| [V](V-throughput-proof.md) | Proof: pseo re-measure (flat, finishes, byte-identical) + full accretion | HITL | S1 (+ S2 if built) |

## Cadence (planned ahead)
- **`/handoff`**: craft each slice's brief AFTER the prior lands + is
  `/inspect-orc`'d, from the REAL produced signatures. S1 first; S2 is GATED —
  only craft/build it if the S1 re-measure shows pseo still doesn't finish or the
  per-window floor dominates. V after.
- **`/prototype`**: S1 pins the pre-block predicate reuse first — confirm the
  `uri-type-prefix` nil/boundary handling matches the keying-guard exactly (a
  tiny snippet + the `skip ⟺ keying-guard-KEEP` truth table) before wiring it into
  the transducer. S2 prototypes the point-lookup shape if the touched-URI read
  isn't obvious.
- **`/tdd` + `/inspect-orc`**: every slice runs its red→green cycle list then
  `/inspect-orc` (re-run the gate yourself, re-read, try to break — especially the
  cost-not-outcome invariant) before it's marked done.
- **Re-measure gate**: after S1 lands + is inspected, the orchestrator re-runs the
  pseo isolation build (`development/src/iso_source_verify.clj` + `graph_inspect`)
  and reads the slice-I per-window intervals. Flat + finishes → S2 may be
  unnecessary (proof V). Still humped/floored → build S2.

## Correctness invariant (all slices)
The fix changes COST, never OUTCOME. The distinct concept set, the landed graph,
and any legitimate merges MUST be byte-identical before and after — asserted
against a pre-change baseline. The pre-block reuses `uri-type-prefix` (the
keying-guard's predicate) as the SINGLE source of truth, pinned by a property test.
