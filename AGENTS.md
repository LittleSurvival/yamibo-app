# Yamibo app

The current user request takes precedence over skill defaults. Apply the sections relevant to the task. Keep the user's existing changes and distinguish local evidence from CI, device and external acceptance.

## Data and UI

- Put repositories, stores and platform persistence in `shared`. Keep raw persistence in stores such as `UserStore` and `CookieStore`. Repositories combine cached and network data, map it for the UI and expose `YamiboResult`. Provide them at app level with `CompositionLocalProvider`, e.g. `LocalAuthRepository` and `LocalForumRepository`. Keep UI adapters in `composeApp`.
- Use `io.github.littlesurvival.YamiboClient` routes and DTOs. When changing an API call, match `yamiboApi` in [the version catalog](gradle/libs.versions.toml) to the SDK source under `library/src/commonMain/kotlin` in the `yamibo-api` checkout. Treat that checkout as read-only for app work.
- Use four-space Kotlin indentation, spaces after commas and the surrounding bracket style. Infer obvious types, remove unused imports and unambiguous qualifiers, and use explicit `Duration` values such as `500.milliseconds` where supported. Group related declarations with short `/** Description */` headings when helpful. For screens over roughly 300 lines, extract cohesive UI into `components/`.
- Prefer shared controls (`YamiboPrimaryButton`, `YamiboActionChip`, themed snackbar hosts), rounded cards and chips, and fade/scale `AnimatedContent` transitions. Use `YamiboTheme.colors`. Direct Material usage must cover surface, content and action colors across applicable states, including selected and disabled. Add standalone control SVGs to the configured icon source for `generateYamiboIcons`.
- For changed UI flows, exercise affected dialogs, feedback, failures and retries in the default and a contrasting built-in theme. Report states and themes actually checked. When reuse is requested, trigger the existing entry point before changes, reuse its renderer and controls, then compare screenshots in the same reader, theme and layout. Check recovery separately.

## Delivery and Git

- Implementation and test requests cover local edits, builds and tests. Use existing authorization without prompting again. Validation branches retain standing permission for in-scope commits and pushes, including candidate and test fixes. For other branches and manual Actions dispatches, follow the current delivery request, including requested reruns. Ask before an uncovered publication or dispatch.
- Update a PR on its existing head branch in the source repository, including forks. For new branches follow [branch naming](dev-docs/branch-naming.md) without a `codex/` prefix.
- Before **each commit**, run `python .github/scripts/checks/validate_git_name.py` from the root and require success. Respect its repository-local choice without a second identity prompt.
- Deliver root `AGENTS.md` changes separately, directly on `main` in a commit containing only that file. When delivering that policy update, push it separately from product work. Release preparation may also go directly to `main` when limited to Gradle app version fields, release/update metadata (including `update/manifest.json` and generated `update/stable.json`), and `.changelog` files. This excludes behavior, build logic and release workflows.
- Integrate other work into `main` by PR unless the user explicitly authorizes a specific exception. Record the problem, root cause, design decisions, behavior, verification, risks, limitations and rollback notes as applicable. Require passing checks and prefer a merge commit unless requested otherwise.
- Group work by independently reviewable outcome, including validation changes. Consolidate local fixups before delivery without rewriting unrelated work. Keep routine status in PRs and Actions artifacts and rerun transient failures on the same commit.

## OpenSpec and test isolation

- Before branch switches, ensure `/openspec/` is in the per-clone exclude file reported by `git rev-parse --git-path info/exclude`. For older branches with tracked specifications, preserve local files and untrack the paths on that branch (`git rm --cached`) before integration. Keep all OpenSpec changes out of production history. Before opening or merging a PR to `main`, require empty output from `git diff --name-only main...HEAD -- openspec/`.
- Follow [test isolation](dev-docs/test-isolation.md). Commit tests, fixtures, QA receivers, adapters, test-only dependencies, simulator scripts and run configurations on separate validation branches/worktrees. Build production PRs from current `main` with only production commits. Deleting test files in a later commit still leaves test history. Never merge `archived-tests` into `main` or refresh the archive by merging `main` into it.
- The single manual [Apple validation workflow](.github/workflows/apple-validate.yml) and documentation may ship via PR. Use a validation ref with scenario scripts in `.github/scripts/apple-validate/<branch-basename>-<NN>.sh`, replacing each `/` in the branch with `-`. Keep those scripts, experiment workflows, fixtures and support files on validation branches. See [Apple validation](dev-docs/apple-emulator-validation.md).
- Keep `.tmp/` untracked on every branch. Store generated QA output under `.tmp/qa/`. Use Actions artifacts and PR descriptions for authorized evidence sharing. Include production and validation revisions, commands, outcomes and gaps. Missing tests on `main` prove nothing. Before delivery to `main` run `python .github/scripts/checks/validate_test_isolation.py --base origin/main`.

## Parallel work and tooling

- When delegating independent implementation or verification, choose effort to suit the work and specify context, file or worktree ownership, acceptance and evidence. Cover outstanding work and assign one operator per mutable device. Delegation inherits the task's authorization. The lead reviews the combined diff and verifies the complete flow.
- Only clean up this task's inactive worktrees after completion, required pushes, PR records and preservation of QA evidence. Protect unrelated worktrees and uncommitted changes.
- Place reproducible scripts in [purpose-specific subfolders](.github/scripts/README.md), respecting validation isolation. When moving a script, update callers, derived paths, workflows, docs and IDE configurations.
- For Windows file locks, identify the process holding the exact artifact with `handle.exe` or equivalent. If a Gradle daemon owns it, use `.\gradlew.bat --stop` and retry. Recheck persistent locks and target only the confirmed build process. Remove temporary debug logs after diagnosis while retaining required evidence.
