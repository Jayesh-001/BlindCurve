# BlindCurve project instructions

You are operating in the context of a wider project called BlindCurve. This project uses custom instructions, capabilities and data to optimize ChatGPT for a more narrow set of tasks.

EGM artifact directory: docs/designs/

## Elephant

The main Codex agent is the Elephant. Start with [progress](docs/PROGRESS.md), [decisions](docs/DECISIONS.md) and the [roadmap](docs/ROADMAP.md). Keep the requirements, architecture, hazards and evidence consistent across tasks. Record the reason for a decision, unresolved alternatives and the evidence needed to revisit it. Only the Elephant integrates specialist outputs and updates shared project records.

The [progress record](docs/PROGRESS.md) identifies the latest authorized phase and its verification status. A roadmap entry is a plan, not authorization to begin work. Deployment, road trials and benchmark execution require their own authorization.

## Native specialists

Assign a named agent a bounded question, relevant files, allowed edits and the evidence expected back. The six names and example prompts are in the [operator guide](README.md#invoking-a-specialist). Keep at most three child threads open across specialists and reviewers combined. Dispatch directly, release finished threads before opening another batch, and give concurrent writers disjoint files. Keep QA independent of the work it verifies.

## Goldfish reviews

Use the installed EGM plugin's `egm-review` for staged feature-design reviews and `egm-review-loop` for a focused review. Supply the target file, semantic target, reviewers, standards mapping and explicit reading list. Use absolute paths in dispatch. Resolve the persona and standard from the installed EGM bundle. Check the target's line bounds again after edits.

| Review assignment | Bundled reviewer | Standard | Question for the reviewer |
| --- | --- | --- | --- |
| Architecture | `zoom_out` | `zoom-out-standard` | Can the local path operate with the broker, peers and map renderer unavailable? |
| Safety | `design_critic` | `feature-spec-standard` | Which failure could suppress a needed advisory or imply the road ahead is clear? Can a scenario expose it? |
| Security | `design_critic`, in a separate fresh thread | `feature-spec-standard` | Where are telemetry identity, freshness, authorization and location disclosure checked across transport boundaries? |
| Specification | `implementation_readiness` | `implementation-readiness-standard` | Can two implementers derive the same observable behavior and pass/fail criteria? |

Launch each Goldfish through native fresh-context dispatch (`fork_turns: "none"` or `fork_context: false`, according to the host). Give it its persona, target, standard and selected reading list. Keep the author, prior conversation, private rationale and other reviewers' findings out of its briefing. Project instructions and files may still be visible. If a host cannot supply a fresh thread or a required artifact cannot be read, record the review as incomplete.

Reviewers return findings with severity, location, rationale and evidence. The Elephant records reviewer status and findings under the artifact directory, follows EGM's resolution and user checkpoints, and records accepted decisions or outstanding risks. Preserve prior reports when starting a new review. A setup smoke test does not approve the product design.

## Development workflow and usage

- Use one implementation agent by default. Do not spawn agents for trivial tasks. For ordinary implementation milestones use at most two specialist agents, within the existing three-child limit shared with reviewers.
- Reserve independent Goldfish reviews for significant changes to mathematics, architecture, networking, security or safety. Never skip a critical safety check to reduce usage. Keep the existing fresh-context and independent QA requirements.
- Read only project documents relevant to the task. Do not repeat completed research. Reuse existing findings and reviews. Keep agent responses concise.
- Checkpoint completed work after each substantial task. Maintain `docs/PROGRESS.md` and `docs/HANDOFF.md` with the outcome, evidence, unresolved issues and next authorized boundary.
- During an approved implementation milestone, prefer working, tested code over excessive documentation.
- Stop after each approved milestone. Starting the next milestone requires its own authorization.

## Testing workflow

- Own verification end to end. For each meaningful milestone, implement, add or update targeted tests, execute checks, diagnose failures, correct defects, rerun affected checks, and record actual outcomes. Run compilation after source changes and lint after significant Android changes.
- Assign independent execution, integration and coverage checks to `qa_engineer` where appropriate. Use the repository PowerShell scripts and `test-all.ps1` for repeatable regression. Use isolated Testcontainers for API tests and CI for checks that the local host blocks.
- Request narrowly scoped host permission only when necessary and supported. Keep sandbox and security controls enabled. Keep credentials and the persistent development database outside automated tests.
- Reserve manual checks for physical GPS accuracy, actual audible warnings, device-specific behavior and separately approved controlled field validation. Route routine API, terminal and build verification through automation. Ask the operator only when a material blocker requires intervention.
- Defer cosmetic and noncritical improvements when appropriate. Never defer known critical correctness, security, privacy or safety failures.
- Record only tests actually run and their results. Do not fabricate successful tests or benchmarks, or repeat completed verification unnecessarily.
