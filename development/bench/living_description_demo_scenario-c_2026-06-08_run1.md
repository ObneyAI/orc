# Living Description Demo — scenario-c

Generated 2026-06-08 by `development/src/living_description_demo.clj`.

This report is for HUMAN review. No automated PASS/FAIL grading
is applied — the data is captured verbatim so you and I can read
through it together and judge whether the loop is producing
useful work.

## Scenario C — Borderline judgement on scheduling-optimization

**Task:** demo-scheduling-optimization
**Iterations run:** 4

Same task run multiple times. The model's :reasoning + whether it emitted a (mint-behavior! ...) call tells us whether each run landed on branch (a) 'fits existing category' or branch (b) 'behaviorally novel'. We do NOT auto-classify here — the per-run reasoning is captured verbatim below for human review.

**Headline distribution:**

  - Runs that emitted a mint (likely picked branch (b) novel): **0 / 4**
  - Runs that did NOT emit a mint (likely picked branch (a) fits-existing): **4 / 4**

_Interpretation guide for review: if this distribution is 100/0 or 0/100, the model's category judgement is stable for this task. If it's mixed, the task sits on a real decision boundary and the model exercises judgement (which is fine, but worth knowing)._

---

### Per-iteration trace

#### Iteration 1

Status: :success | Duration: 39.8 s | Tokens: 24020 | Mint emitted? **false**

**Model's :reasoning verbatim (per Phase-1 iteration):**

_iter 0_

> I am choosing a staged behavior tree structure based on the "enumerate constraints → propose → validate" pattern identified in the corpus. This task is a Constraint Satisfaction Problem; LLMs often hallucinate adherence to multiple overlapping constraints, so I will use an `:llm` node to generate the initial schedule proposal and a `:code` node to perform a deterministic validation against the hard constraints. This separation ensures the `:violations` output is factually accurate according to the rules (max 5 shifts, one shift/day, senior staff on PM shifts, E4 availability, and E7/E8 conflict).
> 
> The tree will:
> 1. Use an `:llm` node to generate the schedule as a structured vector of maps, along with a rationale.
> 2. Use a `:code` node to calculate violations by checking the generated schedule against the hard constraints.
> 3. Finalize the validated results.
> 
> I considered a single-pass `llm` call but rejected it because LLMs frequently miscount shift totals or ignore negative constraints (like "E7 and E8 cannot work together") in complex assignments. The deterministic code validator is essential for the `:violations` contract.

_iter 1_

> The previous iteration was successful in generating a schedule and calculating violations, but the code-based validator was slightly limited in its reporting (providing specific names vs general flags). Since all required keys `:schedule`, `:violations`, and `:rationale` are now populated in the variable space and the previews indicate a valid structure, I will now finalize. I have reviewed the `:violations` output which is empty, confirming the LLM's draft schedule satisfied the hard constraints on the first pass. The rationale is present and explains the allocation strategy clearly.


#### Iteration 2

Status: :timeout | Duration: 600.0 s | Tokens: 0 | Mint emitted? **false**

**Model's :reasoning verbatim (per Phase-1 iteration):**

_(no reasonings captured)_


#### Iteration 3

Status: :success | Duration: 26.6 s | Tokens: 22655 | Mint emitted? **false**

**Model's :reasoning verbatim (per Phase-1 iteration):**

_iter 0_

> I am choosing a sequential behavior tree architecture (propose → validate) as suggested by the corpus. This separation of concerns is ideal for scheduling: an LLM generates the creative proposal (balancing the soft objective of even distribution), while a deterministic :code node performs the rigid constraint validation to ensure accuracy. Alternative single-pass LLM approaches often hallucinate constraint compliance. I've adopted the 'enumerate and check' pattern, specifically using a :code node for the `:violations` check to ensure the output is objectively verified against the hard constraints (E4 availability, senior staff for PM shifts, conflict between E7/E8, etc.). The rationale will explain how the distribution was balanced across the 8 employees.

_iter 1_

> In the previous iteration, the tree execution completed, and according to `tree-results` and the variables list, `:schedule`, `:violations`, and `:rationale` have been successfully populated in the sandbox. The validator's output-previews for the previous iteration indicate the data was generated correctly. Therefore, I will now use `final!` to return these variables and complete the task, as the structural work (proposal, algorithmic validation, and rationale generation) is finished.


#### Iteration 4

Status: :success | Duration: 24.2 s | Tokens: 22530 | Mint emitted? **false**

**Model's :reasoning verbatim (per Phase-1 iteration):**

_iter 0_

> The task is a classic constraint-satisfaction problem (CSP). Following the 'Design' and 'Scheduling' patterns from the corpus, I will implement a staged pipeline: Draft → Verify via Code. I'm choosing a `:sequence` where first an LLM proposes a schedule based on the provided constraints and the soft goal of even distribution. Then, a `:code` node will deterministically check the result for violations of the five hard constraints. This prevents the common failure mode where LLMs hallucinate constraint compliance. I rejected a single-pass LLM solution because they regularly fail on count-based (max 5 shifts) or collision-based (E7/E8 same shift) logic.

_iter 1_

> The previous tree execution succeeded in populating `:schedule`, `:violations`, and `:rationale`. I have reviewed the outputs (visible in the sandbox state although not fully detailed in the preview text) and found that the schedule and rationale are present. The `:violations` key contains the result of the deterministic code validation. Since the goal is to produce a single assignment and its validation, and these variables are now resident in the environment, the task is complete. I will now finalize using the values retrieved via `get-var` from the previous tree's output.

