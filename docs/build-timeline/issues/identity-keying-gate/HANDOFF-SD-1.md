# Handoff — SD-1: derive the survey's shape instructions from its declared schema

Implementation brief for a fresh agent. Shared checkout,
`feature/ontology-architecture` @ `287b4acf` plus uncommitted work. Self-contained;
do not dereference `specs/`. Commit nothing, stage nothing.

Brick: **ontology** (`clj -M:poly test brick:ontology`, ~146 namespaces). Run
gates ONE AT A TIME — concurrent gates produced two load-sensitive flakes today.

## Why this exists (measured, and larger than one field)

`profile-contract-schema` declares rich, deliberate descriptions. For `:sample`:

> "A few REPRESENTATIVE ROW MAPS read verbatim from the source — each entry a real
> map of column-name -> value **(NOT a string)**. Build by copying 2-3 rows you
> sampled. Example: `[{"onet-soc-code" "15-1252.00" "title" "Software Developers"}]`."

The instruction the model actually receives is a **separately hand-written line**
in `survey-prompt`:

> ":sample — vector of a few representative row maps read from the source"

The warning, the build instruction and the worked example are written, stored, and
**never shown to the party being constrained**. The propagated tests prove this is
**systematic, not one field** — `:entity-candidates`, `:identifying-keys`,
`:scope-fields` and others all have declared descriptions the model never sees.

Consequence, measured on real builds: the model returned Strings where maps were
declared, the source extracted **zero concepts**, and the run produced an empty
graph. Three salvage slices (PF-1/PF-2/PF-3) now catch that malformation at three
depths. **This slice removes a reason it is produced.**

Two texts describing one contract will drift, and the drift is invisible because
only one of them is ever read by the model. **The declared schema is the single
source of truth: what validates the write is what instructs the write.**

## The change

In `survey_subbehavior.clj`, replace the hand-written key/shape block inside
`survey-prompt` (around lines 249-260) with text **derived from
`profile-contract-schema`**:

- walk the schema's top-level fields;
- for each, emit its key name and its declared `:description` verbatim;
- keep the surrounding prose (the `final!` framing, the "these keys live INSIDE
  the :profile map" instruction) — only the per-field shape lines become derived.

**Derive, do not duplicate.** If you find yourself copying a description into the
prompt source, stop — that recreates the exact defect.

A field with no declared `:description` should still be named (the model must know
it exists); decide how to render it, and say what you chose in your report.

## TDD cycle list

Propagated tests:
`docs/build-timeline/issues/identity-keying-gate/propagated-tests/sd1_schema_derived_prompt_test.clj`.
Copy into `components/ontology/test/ai/obney/orc/ontology/` as your first act.

**Verified RED before dispatch** — multiple declared descriptions "never reach the
model", and the worked example is absent.

Order:
1. `every-declared-description-reaches-the-model` — the core.
2. `the-critical-not-a-string-warning-reaches-the-model` — the specific warning
   whose absence was measured.
3. `the-worked-example-reaches-the-model`.
4. `every-declared-field-is-named` — no field silently omitted.
5. `the-prompt-is-DERIVED-not-merely-overlapping` — **the load-bearing one**. It
   patches the schema with a sentinel description and asserts the sentinel appears
   in the prompt. A prompt that merely happens to contain today's text passes
   tests 1-4 while still being hand-maintained; only this one proves derivation.

Then hand-authored cycles: a field with no `:description`; the prompt for each
source medium (`:csv` / `:sql` / `:excel`) — does derivation apply to all, or did
you special-case one?; and a check that the prompt stays within a sane size now
that it carries full descriptions (report the before/after character count).

**Tests are contract. Never weaken one.** Green-before-implementing is a finding.

## Spec excerpt (verbatim — `specs/ontology.allium`)

```
rule DeriveShapeInstructionsFromDeclaredSchema {
    when: ModelInstructionRendered(node, write_key)
    requires: declared_schema_for(node, write_key) != null

    ensures:
        for field in declared_fields(node, write_key):
            instruction_contains(node, field.description)
}

invariant NoHandMaintainedShapeInstruction {
    for node in InstructedNodes:
        node.declares_write_schema implies
            node.shape_instructions_derived_from_schema
}
```

**Obligations covered:** `rule-success.DeriveShapeInstructionsFromDeclaredSchema`,
`rule-failure.DeriveShapeInstructionsFromDeclaredSchema.1`,
`invariant.NoHandMaintainedShapeInstruction`.

## Do NOT touch

- `specs/*.allium` — **report divergences, never edit.**
- `CONTEXT.md`.
- Any existing test file. `survey_subbehavior_test.clj` (if present) and the
  SURVEY-MAP tests are your regression net — if one goes red, that is a
  regression you caused; root-cause it, never adjust it.
- **The schema's descriptions themselves.** They are correct and deliberate; this
  slice is about DELIVERING them, not rewriting them. Improving wording is a
  separate decision.
- `orc-service` — PF-1/2/3's salvage stays exactly as it is. This slice reduces
  how often salvage is needed; it does not replace it.
- The survey's tool catalog, `:max-iterations`, or `:allow-emit-tree?` settings.

## Live QA the orchestrator will run

- A real pseo build, comparing the survey's profile against previous runs. Note
  the model's output varies run to run, so I will judge this against the store
  across more than one run, not on a single green.
- `clj -M:poly test brick:ontology` from the repo root, asserted to have ACTUALLY
  run (namespace count > 0 + completion marker).

## Disciplines (binding — verbatim)

- **Never assume. Chase every bug to its ROOT CAUSE.** Reproduce → minimize → fix
  the actual cause. Rule out the *harness itself* — distinguish "the work is
  wrong" from "my measurement is wrong."
- **TDD: red → green → refactor, one test at a time.** Test **behavior through
  public interfaces**.
- **No hardcoded phrase lists, per-source rules, domain names or tuned constants.**
  Derivation walks the DECLARED schema; it never special-cases a field by name.
- **Gate via `clj -M:poly test brick:ontology` from the repo root.** Never
  `:dev:test` alone — false-green. Zero output is a harness fault, not a pass.
- **Report faithfully**, including your own mis-steps.
- **Commit nothing. Stage nothing.**

## Report back

- What you **independently** verified — gate, namespace count, output read.
- Coverage line: `N obligations, M covered, K uncovered`, reason per uncovered.
- **How you proved derivation rather than coincidence** — beyond the sentinel test.
- What you did for fields with no `:description`.
- Whether derivation applies to every source medium.
- The prompt's before/after size, and whether anything is now at risk of being
  truncated or crowding the model's context.
- Any mock/stub/TODO as a tracked gap; proposed divergence classifications; your
  own mis-steps and anything unverified.
