# Source compatibility and evidence boundaries

## Mainline baseline

This collection was imported against ORC [`4966c8e35e3bb5939570bfc645eac52a8d18eb6e`](https://github.com/ObneyAI/orc/commit/4966c8e35e3bb5939570bfc645eac52a8d18eb6e). Its dependency manifest pins SIO `e61e11a9abc6fdad4e19f772d9e32e2edd2dcc3b` and litellm-clj `f5fa99d8df32d0830e972382e8fa6db233622022`. This is a source checkpoint, not a promise that later revisions preserve every behavior.

Configured model fallback is integrated on ordinary LLM, condition, decision and researcher nodes using `:provider`, `:fallback-models` and `:fallback-policy`. It supersedes historical wrapper-based fallback advice. See the [configured fallback reference](orc-model-sio/references/configured-model-fallback.md) for supported policies and recovery boundaries. Strict output profiles and described native inputs must be configured and checked through the consuming source; schema validity, transport fidelity and task correctness are separate properties.

## Historical references

Some focused references retain earlier experiment pins, including ORC `1851212`, the input-field-guide stack `9f7c2735`, and earlier SIO/client revisions. Their observations belong to those exact stacks. Do not reintroduce an obsolete workaround solely because a historical paragraph describes it. Current API guidance must be checked against the loaded implementation. Source-pinned defect observations are not claims that every later revision retains the defect.

The conceptual guide and skill references preserve useful findings and limitations from controlled-provider tests, hosted model calls, datastore readbacks and fresh-author trials. A synthetic response proves mechanics, not model quality; a replay is not a fresh hosted run; a cold readback is not in-flight crash recovery. Private archives and raw captures are excluded from this public collection. Historical results are documented observations, not independently reproduced by the packaging change.

## Unpublished or separately pending work

The prompt-cache message-boundary improvement remains unpublished at this checkpoint. Mainline cache-enabled function/strict-JSON requests put the marked static instruction and dynamic data into two parts of one user message. A separately tested candidate puts them in two user messages under the same `:prompt-cache?` flag, without promoting instruction authority. Do not implement per-model parsing to imitate it or assume it has been adopted. See [cache boundaries](orc-prompt-caching/references/cache-boundaries.md).

[ORC PR #50](https://github.com/ObneyAI/orc/pull/50) remains open at this checkpoint; its timeout classification and fixture corrections are not part of the baseline above. Other references explicitly describing local prototypes or repairs remain qualified experiments unless the current source establishes adoption. This documentation import neither merges those changes nor changes runtime behavior.

## Maintaining the public collection

Maintain these skills in this repository alongside ORC changes. Update the owning reference and this compatibility summary when adoption changes. Keep supported recipes separate from historical evidence, and preserve negative results and known limits. The separate research library may retain private experiments; it is not a runtime or documentation dependency of this collection.

## Resolving references

All relative Markdown links in this collection target tracked files in ORC, including the root `AGENTS.md` and the companion skills. An application’s own instructions and example application modules belong to that consumer; examples do not assume those files already exist.

Source anchors abbreviated as `core/logic.clj`, `core/todo_processors.clj`, `core/commands.clj`, `core/queries.clj` or `core/read_models.clj` refer to files below ORC’s tracked [service source directory](../components/orc-service/src/ai/obney/orc/orc_service/). The evaluation, GEPA, ontology and ColBERT bricks (`components/evaluation-service`, `components/gepa-service`, `components/ontology-service`, `components/colbert-service`) have the same `core/` shape below their own source directories; an abbreviated anchor names the brick when it is not the service. LLM source anchors refer to the tracked [LLM component](../components/llm/src/ai/obney/orc/llm/). Historical line numbers can differ at another revision.

ORC's restructure merged the former per-concern `core/` files into those five files, so anchors written against an earlier revision (`core/executor.clj`, `core/dsl.clj`, `core/runtime.clj`, `core/value_log.clj`, `core/rlm_tree_executor.clj` and similar) no longer name a file. Find the code by function name instead. In `core/logic.clj` each former file is a section headed `;; --- Name ---` (for example `Dsl`, `Executor`, `Runtime`, `Value log`, `Streaming`, `Tool invocation`, `Researcher mode`, `Value storage`); the parts that read the event store or run as processors are in `core/todo_processors.clj` (sections `Executor`, `Rlm tree executor`, `Streaming`), commands in `core/commands.clj`, and value-log reads in `core/read_models.clj`. A function that collided with another file's name gained a prefix naming its former file (`execute-code` is `executor-execute-code`, and `owner-keys` is `provider-observations-owner-keys`). Public functions are re-exported by each brick's `interface.clj` (for the service, `ai.obney.orc.orc-service.interface`); prefer those names when an anchor offers both. The service's read-model (projection) queries such as `get-sheet` and `get-tick` are in `interface/projections.clj`.

Grain, SIO and litellm-clj are public dependencies, not personal worktrees or files bundled inside ORC. Source paths prefixed with those library names resolve within their public repositories at the cited dependency revision:

- [Grain](https://github.com/ObneyAI/grain): event stores, commands, queries, processors and Event Model documentation.
- [SIO](https://github.com/ObneyAI/sio): structured contracts and parsing.
- [litellm-clj](https://github.com/ObneyAI/litellm-clj): provider routing, serialization and usage normalization.

Historical campaign names and unbundled reports identify provenance only. They are not required reading or available repository paths. The relevant technical conclusions and limits remain in the bundled references. No machine-level instruction file, private evidence archive or personal skill installation is required.

Grain also maintains a public [skill collection](https://github.com/ObneyAI/grain/tree/main/skills). Its [Grain entry point](https://github.com/ObneyAI/grain/blob/main/skills/grain/SKILL.md) and [Event Model guidance](https://github.com/ObneyAI/grain/blob/main/skills/event-model/SKILL.md) complement the Grain specialist skills already tracked in ORC. Browse them on GitHub or supply a Grain checkout when an agent needs to read them locally. They are public companion resources, not files assumed to exist in ORC or in a personal configuration directory. Check their instructions against the consuming Grain revision.
