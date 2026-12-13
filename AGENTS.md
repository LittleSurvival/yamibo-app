# Repository Instructions

## Data access

- Keep raw persistence in stores such as `UserStore` and `CookieStore`. Put business logic in repositories, where cached data and API responses are combined and mapped to the models the UI needs. Expose operation results through `YamiboResult`.
- Use `io.github.littlesurvival.YamiboClient` and its domain routes and DTOs for Yamibo API calls. To confirm a request or response type, check the matching SDK version under `library/src/commonMain/kotlin` in the `yamibo-api` checkout.
- Provide repositories at the app level with `CompositionLocalProvider`. Screens can access them through locals such as `LocalAuthRepository` and `LocalForumRepository`.

## Kotlin formatting and organization

- Indent with four spaces, add a space after commas, and follow the surrounding bracket layout. Let Kotlin infer straightforward types and specify types where required or ambiguous.
- Remove unused imports before submitting Kotlin changes.
- Remove redundant name qualifiers when the shorter reference is unambiguous.
- When an API offers a `Duration` overload, pass an explicit duration such as `500.milliseconds` or `2.seconds` instead of a raw `Long`.
- Group related declarations together. When a group needs a heading, use a short `/** Description */` comment.
- Keep screen composables focused. When a screen file grows past roughly 300 lines, extract cohesive UI components into the screen's `components/` directory.

## App UI theming

- Use shared Yamibo controls and `YamiboTheme.colors` for user-facing UI. When using Material components directly, set the surface, matching content colors, and action colors for the states the component supports, including selected and disabled states.
- Use `YamiboPrimaryButton` and `YamiboActionChip` where applicable so press and hover feedback stay consistent. Prefer rounded cards and chips (for example, 16 or 24 dp) and use fade or scale transitions with `AnimatedContent` when switching content states.
- When changing a flow, open its affected dialogs and feedback states, including failure details and retry when applicable. Check the rendered controls in the default theme and a contrasting built-in theme, and record which states and themes were verified.

- When the user asks to reuse an existing UI, identify its actual entry point and trigger the reference state on the pre-change version. Compare screenshots of the reference and the new case in the same reader, theme and layout. Reuse the renderer and its existing controls. Verify any new retry or recovery behavior separately.

## Delivery authorization

- When updating an existing pull request, commit and push changes to its existing head branch in its source repository, including when the source is a fork. Do not create a replacement branch or pull request.
- Agents may commit and push work within the requested scope to a validation branch at their discretion. This standing authorization includes candidate fixes needed for validation and follow-up test fixes.
- For other branches, match commits and pushes to the current delivery request. Match manual Actions dispatches to the requested validation, including reruns when asked to verify a fix through completion. An instruction to implement or test also authorizes local edits, builds and tests.
- Use existing delivery authorization for the actions it covers. Ask before the first uncovered publication or dispatch.

## OpenSpec isolation

- Keep `/openspec/` in the repository-local exclude file returned by `git rev-parse --git-path info/exclude`. Unlike `.gitignore`, this rule survives switching to older branches; ensure it is present before switching branches. Local exclude rules are not included in commits and must be set up per clone.
- Ignore rules do not affect files already tracked by an older branch. Remove such files from that branch's index with `git rm --cached` while preserving the local files before including that branch in any integration.
- Never merge any file or change under `openspec/` into the `main` branch.
- Before merging into `main`, run `git diff --name-only main...HEAD -- openspec/` and require empty output.
- If a feature branch contains both implementation and `openspec/` changes, exclude the `openspec/` changes from the commits or history merged into `main`.

## Branch naming isolation

- Before creating any branch, read [Branch Naming Rule Document](dev-docs/branch-naming.md).
- Do not prefix repository branch names with `codex/`; branch names must start directly with the version/lineage pattern defined in the branch naming document.

## Main branch integration

- Commit changes to the root `AGENTS.md` directly on `main` and push them separately from product changes. Limit each such commit to `AGENTS.md`.
- Integrate changes from any other branch into `main` only through a pull request; do not merge locally or push directly to `main` unless the user explicitly authorizes that specific exception.
- Release-preparation changes limited to Gradle app version fields, release/update metadata (including `update/manifest.json` and its generated `update/stable.json`), and `.changelog` files may be committed and pushed directly on `main` without a pull request. This exception does not cover application behavior, build logic, or release workflow changes.
- Treat the PR as a checkpoint. Its description must record the problem and root cause, implementation and design decisions, user-visible behavior, verification evidence, and known risks, limits, or rollback notes.
- Before opening or merging the PR, enforce the OpenSpec isolation guard above. Merge only after required checks pass, and prefer a merge commit to preserve branch lineage unless the user requests another strategy.

## Subagent delegation

- Start subagents with `reasoning_effort="medium"` and `fork_turns="none"` by default. Include the relevant task context in each brief.
- Prefer subagents when unfinished features and validation can proceed independently. Give each agent a concrete deliverable, owned files or a separate worktree, acceptance criteria, and the evidence to return. Check outstanding planning items when assigning work so implementation and verification both have an owner.
- Assign one operator per emulator, simulator or other shared mutable resource. The lead integrates the changes, reviews the combined diff and verifies the complete user flow. Delegation carries the same delivery authorization as the parent task.

## Subagent worktree cleanup

- After the entire task is complete, archive or remove worktrees created for its subagents only after commits are pushed, PRs are recorded, and needed QA artifacts are preserved outside those worktrees. Do not remove active or unrelated worktrees, or lose uncommitted work.

## Test isolation

- Never commit or force-add `.tmp/` contents, including on validation branches. Keep reproducible validation scripts under `.github/scripts/`; keep generated reports, screenshots, traces and fixtures untracked, and publish run evidence through Actions artifacts and PR descriptions.
- Permanent Apple validation infrastructure is an explicit exception: `.github/workflows/apple-validate.yml` and its documentation may be merged through a PR. Validation scripts use `.github/scripts/apple-validate/<branch-basename>-<NN>.sh` (replace each `/` in the full branch name with `-`) and remain on validation branches with their supporting files, test sources, fixtures, QA startup adapters, and one-off workflows. Use the single manual workflow with a validation ref rather than adding a workflow per experiment; see [Apple emulator validation](dev-docs/apple-emulator-validation.md).
- Keep test sources, fixtures, QA receivers, simulator scripts, test-only dependencies, and test run configurations off `main` and production PR branches.
- `archived-tests` is the permanent archive name, exempt from version-based branch naming. Never merge it into `main`, and never merge `main` into it merely to update production code; doing so can remove archived tests.
- Use a separate validation branch/worktree for test commits. Build the production PR branch from current `main` and cherry-pick only production commits. Do not hide test commits by deleting their files in a later PR commit.
- Keep validation evidence in PR descriptions, including the production commit, validation commit/branch, commands, outcomes, and limitations. Do not treat the absence of tests on `main` as a passing test run.
- Before delivering to `main`, run `python .github/scripts/checks/validate_test_isolation.py --base origin/main`. See [Test isolation](dev-docs/test-isolation.md) for recovery and archive maintenance.

## Commit granularity

- Prefer a small number of complete, independently reviewable commits, organized by logical outcome (for example, one product fix and one reusable validation-tooling/documentation change).
- Consolidate implementation adjustments, corrections to earlier edits, naming/path changes, and documentation revisions locally before committing or pushing. Do not create a commit for each small adjustment, investigation attempt, progress note, or intermediate state.
- Apply the same discipline to validation branches. Batch prepared CI fixes into a coherent change; use a rerun of the existing commit for transient infrastructure failures rather than making an empty or cosmetic commit to trigger CI.
- Before PR delivery, review the introduced commit history and consolidate temporary/fixup commits into the final logical changes while preserving unrelated work and test/OpenSpec isolation. Keep validation-only history out of the production PR.
- Do not create a separate commit solely to record this preference or routine validation status. Include policy/documentation updates with the relevant logical change; record run outcomes in PR descriptions and Actions artifacts.

## Script organization

- Keep `.github/scripts/` scripts in purpose-based subfolders; see [Repository scripts](.github/scripts/README.md). Place new scripts in the relevant folder rather than the scripts root.
- When moving scripts, update all callers and paths derived from the script location, including workflows, documentation, and IDE run configurations.

## Local build troubleshooting

- Remove temporary debug text logs such as `build_log.txt` and `compile_test.txt` after diagnosis. Keep the validation evidence required by the test isolation rules.
- On Windows, use `handle.exe` to identify the process holding a build artifact such as `R.jar` or `classes.jar`. If a Gradle daemon owns the lock, stop it with `.\gradlew.bat --stop` and retry. If the lock persists, recheck its owner and target only the confirmed build process.

## Git identity guard

- Before every commit, run `python .github/scripts/checks/validate_git_name.py` from the project root.
- Continue with the commit only when the validator exits successfully. Do not duplicate its identity prompt; its repository-local saved choice is authoritative.
- The validator script is located at [`.github/scripts/checks/validate_git_name.py`](.github/scripts/checks/validate_git_name.py).
