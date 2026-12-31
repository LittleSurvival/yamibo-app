# Yamibo QA and performance benchmark plan

The [Android benchmark](https://github.com/LittleSurvival/yamibo-app/tree/benchmark/main) lives on an independent branch of this repository. The [runner guide](https://github.com/LittleSurvival/yamibo-app/blob/benchmark/main/README.md) covers setup, supported commands and platform requirements. [Validation results](#validation-record-for-2026-12-31) identify the builds and environments tested.

**Goal.** A developer should be able to choose two app revisions, run one command, and get a functional check, a performance comparison and enough evidence to reproduce failures. The next person working on the feature should be able to find and repeat the same interaction without searching old conversations or writing another tap script.

**First release.** The same command-line tool runs locally, on a selected ADB device or in GitHub Actions. It produces `report.html` and `raw.csv`. A dedicated emulator runs one or two debug APKs against an offline thread. An explicitly selected device keeps its existing installation and state.

**Measurement limits.** The runner measures how long it takes to observe the post body in the UI tree. That interval includes ADB and UI inspection overhead. Scrolling includes both drag and momentum. Measuring the exact first frame, separating gesture phases, calibrating physical devices and setting statistical thresholds remain open work.

## 1. Run a benchmark and find the results

Run `python run.py` in the separate `benchmark/main` worktree. Follow the [setup instructions](https://github.com/LittleSurvival/yamibo-app/blob/benchmark/main/README.md) to create it once. You can leave the app worktree on your development branch.

- **Local build.** The runner builds the committed HEAD of the primary app worktree and starts a dedicated Android Virtual Device (AVD).
- **GitHub Actions.** The default candidate is the remote `main` branch. You need Git push access and an authenticated GitHub CLI.
- **Installed app.** You need Python 3.11 or later, ADB and an authorized device with Yamibo in the foreground.

~~~powershell
# Run locally, run in the background, or compare two app revisions.
python run.py
python run.py --target local --background
python run.py --base origin/main --candidate stable/v0.1.2/restful-api --runs 2

# List devices. For automatic input, leave the thread visible in the forum.
# Replace the two strings with the exact title and a distinctive passage on the first screen.
python run.py devices
python run.py --device SERIAL --thread "Exact thread title" --body "Visible passage" --warmup 0 --runs 1

# Customize the scenario, warmup, measured iterations and gestures.
python run.py --scenario reader.long_thread --warmup 2 --runs 10 --swipes 6 --swipe-ms 450

# Operate the device yourself. The recorder collects samples for 30 seconds.
python run.py --device SERIAL --mode record --duration-s 30

# Submit remotely. You can close the terminal and collect the results later.
python run.py --target actions --candidate stable/v0.1.2/restful-api --runs 10 --detach
python run.py results RUN_ID

# Preview resolved settings and workload without building or submitting a run.
python run.py --config profiles/quick.json --runs 3 --plan
~~~

| Task | Options and defaults |
| --- | --- |
| Choose a target | `--target local` uses a private emulator by default. `--target actions` uses a hosted emulator with no access to a phone connected to your computer. |
| Choose a build | `--app installed` uses the selected device's installed package and records available version information. `--app PATH.apk` selects a local debug APK. Otherwise the runner builds the chosen app revision in isolation. |
| Choose coverage | The default scenario is `reader.long_thread`. Run `python run.py list --tag reader` to see available scenarios. Add `--base origin/main` for A/B. The proposed `--suite reader` and `--suite full` options are future work. |
| Adjust the workload | Defaults are `--warmup 1 --runs 5 --swipes 5 --swipe-ms 400` per version. Warmup can be zero. The remaining values must be positive. A single iteration is useful for a quick check. |
| Reuse settings | Command-line arguments override the JSON file passed to `--config`, which overrides `profiles/default.json`. The CLI rejects unknown fields and conflicting options. Use `--plan` to check revisions and workload. |
| Check or recover a run | `status RUN_ID` shows progress, `results RUN_ID` retrieves results and `report RUN_ID` rebuilds the report offline. Planned recovery commands include `retry RUN_ID --failed` and `resume RUN_ID`. |

### Use your own device

The runner binds every operation and sample to the same serial using [ADB device selection](https://developer.android.com/tools/adb) with `adb -s SERIAL`. It stops if that device is offline, unauthorized, busy or disconnected. It never switches to another device.

With `--device SERIAL`, the default is `--app installed`. The runner leaves app data, installation and accounts intact. It does not infer a Git SHA or swap A/B packages. Automatic mode verifies the forum and thread before sending input. The phone's screen is occupied during the test. Use the dedicated emulator or Actions if you need the phone. Results stay local and use a device alias in place of the serial.

### Record a manual interaction

Use `--mode record` to investigate a stall on any screen. The recorder bypasses the controller, collects performance data for the selected app and captures neither screen images nor input content. The default duration is 30 seconds. You can stop early and export the results.

Manual reports show frame times, stalls and available resource samples for the recording. Without reliable events, the runner leaves first-screen timing and scenario correctness unassessed. Manual and automated runs share an output format and remain separate in comparisons. If a UI change breaks automatic targeting, choose manual mode explicitly.

### Collect the outputs

Remote requests accept reachable app revisions and registered data only. Local paths, device serials, manual recording and uncommitted changes cannot be submitted. Check the revisions, target, expected sample count and any excluded working-tree changes before running.

Local runs print absolute paths to both files. Background runs leave the browser closed. Actions shows completion and failure counts and links to one `yamibo-benchmark-<run-id>` artifact. Extract it and open `report.html` beside `raw.csv`. No analysis service is needed. The CLI normally waits and downloads the results. With `--detach` it returns the run ID and link, then exits.

### Open-source references and design choices

The review on 2026-12-31 shortlisted active, widely used GitHub projects. Both projects below had pushes on 2026-12-30. Star counts describe the shortlist at the time of review.

| Project | Design reference | Decision for Yamibo |
| --- | --- | --- |
| [Maestro CLI 2.14.0](https://github.com/mobile-dev-inc/Maestro/releases/tag/cli-2.14.0), about 16,900 stars | [TestCommand](https://github.com/mobile-dev-inc/Maestro/blob/cli-2.14.0/maestro-cli/src/main/java/maestro/cli/command/TestCommand.kt#L101-L230) exposes devices, parameters, tags and output paths through the CLI. [AndroidDriver](https://github.com/mobile-dev-inc/Maestro/blob/cli-2.14.0/maestro-client/src/main/java/maestro/drivers/AndroidDriver.kt#L396-L403) sends gestures through platform input. | Separate mobile actions from scenario selection. Start with ADB for one scenario and reassess Maestro as target selection grows more complex. Measure content visibility independently of command completion. |
| [Grafana k6 v2.4.0](https://github.com/grafana/k6/releases/tag/v2.4.0), about 32,700 stars | The [output manager](https://github.com/grafana/k6/blob/v2.4.0/output/manager.go#L42-L73) distributes samples. The [CSV writer](https://github.com/grafana/k6/blob/v2.4.0/internal/output/csv/output.go#L158-L218) flushes individual observations periodically. k6 also supports [offline HTML reports](https://grafana.com/docs/k6/latest/results-output/web-dashboard/). | Separate collection from reporting. Generate HTML from the CSV so the two views agree. The runner requires no load-testing engine, database or Grafana service. |

## 2. Control the app and define the measurement boundaries

Keep the controller outside the app for performance measurements. Build each revision once and record the APK hash. Use the same artifact for manual and automatic trials. The controller accepts actions such as opening a specific thread from a forum or swiping up through a post. It sends touch sequences through the platform input system. Product branches need no test entry points, UI tags or extra dependencies.

| Execution path | Question | Method |
| --- | --- | --- |
| External input on the original package | How long does a reader wait, and how smoothly does the page scroll? | Locate targets through visible content or existing accessibility information. Send taps and drags through the OS and observe the result externally. |
| Internal diagnostics in a validation build | Is the delay in parsing, caching, navigation or layout? | In an isolated worktree, add events or a controller, open a page directly, replace data sources or test individual functions. Report these results separately. Leave unavailable original-package metrics blank. |

Keep control, recording and analysis independently versioned. The **controller** defines actions and success conditions. The **recorder** samples available input, presentation, frame and resource data from before the action until momentum stops. It needs no knowledge of Yamibo screens or app versions. The **analyzer** uses events and timestamps to identify measurement intervals. Reanalyze existing recordings first and collect new data only when a signal is missing. Platform changes may require a recorder driver update. Screen changes belong in the controller.

### Measure opening and scrolling in the same long thread

**Current coverage.** The runner takes its dedicated emulator offline before installation. It uses the debug package's `run-as` access to preload a synthetic thread with 20 posts. Each iteration starts from the same reading position and enters through the regular home screen and forum. ADB sends the tap and swipes. The controller checks the body marker and compares positions before and after scrolling. Personal devices skip fixture loading.

The following steps define the calibration target. Exact touch events, presented frames and displacement per swipe still need verification.

1. **Prepare the listing.** Navigate to a known thread row through the normal forum entry point. Verify account, forum, reading mode, font size, scroll position, reading progress and cache state. Record setup separately from opening time because it can trigger preloading.
2. **Open the thread.** Start at touch release on the row and stop at the first frame showing the correct post body. Exclude the title, loading indicators and skeleton screen. The [forum click handler](https://github.com/LittleSurvival/yamibo-app/blob/27afb8e3481b1bf4edc422679c85c5c6705abdbf/composeApp/src/commonMain/kotlin/me/thenano/yamibo/yamibo_app/forum/ForumPageScreen.kt#L301-L303) passes the display thread ID (TID), summary, neighboring threads and forum ID. Navigation by TID alone loses this context.
3. **Scroll.** Start at the same passage in continuous reading mode. Replay the same touch path, duration and spacing. Record actual input timing, visible post numbers and displacement. Measure the slow-frame rate, P95 frame duration and longest stall separately during drag and momentum. Use each frame's presentation deadline and count missed presentation opportunities. Reject a smoothness result if the content stayed still, the wrong container moved or the reader hit the end early.
4. **Verify the interaction.** Single-page mode changes both [gesture handling](https://github.com/LittleSurvival/yamibo-app/blob/27afb8e3481b1bf4edc422679c85c5c6705abdbf/composeApp/src/commonMain/kotlin/me/thenano/yamibo/yamibo_app/thread/reader/ThreadReaderScreen.kt#L3119) and [list scrolling](https://github.com/LittleSurvival/yamibo-app/blob/27afb8e3481b1bf4edc422679c85c5c6705abdbf/composeApp/src/commonMain/kotlin/me/thenano/yamibo/yamibo_app/thread/reader/ThreadReaderScreen.kt#L3558). Give page turns their own scenario. Use touch input throughout. Setting a list index, invoking a semantic scroll or calling a click handler directly would bypass the gesture. Report displacement differences for identical gestures and never add corrective swipes.

If the only external signal is a text node, label the result **node visible**. A claim about the first presented frame requires presentation evidence. Calibrate any screen sampling and report its time resolution. Input and presentation timestamps must map to a common clock. When reliable timestamps are missing, retain the functional outcome and mark precise timing unavailable.

### Keep changes local to the component that changed

| Change | Maintenance | Can results be compared? |
| --- | --- | --- |
| A button moves or its text changes | Update the shared locator. Prefer the existing UI structure. | Yes, after calibration if the action and path are unchanged. |
| A list action gains a confirmation step | Add a strategy and keep the old one for historical versions. | Include the extra step in the full journey. Compare individual intervals only when their boundaries match. |
| Continuous scrolling becomes page turning | Add a capability and scenario. Mark the previous scenario unsupported. | Plot separate series. |
| Frame format or timing changes | Update the platform driver or analyzer. Retain versions and raw data. | Combine samples only if both can be recalculated under the same definition. |

Before timing starts, choose a verified strategy from observable UI capabilities and record its ID. Stop the scenario if the screen is unexpected or the target is ambiguous. Where diagnostic capture is permitted, retain redacted evidence and candidate targets. During measurement, prohibit exploratory taps, shortcuts and model-selected actions.

### Calibrate against normal use

Synthetic input can bypass touch hardware. Human speed, scheduling and temperature also vary. Use manual trials on the same physical device as the reference. Evaluate the navigation path, input workload and measurement error separately.

- **Measure collection overhead.** Alternate minimal and full recording with the same APK and automated gestures. Compare signals available in both groups. If full recording introduces meaningful bias, use minimal collection for measured trials and capture detailed traces separately. This step estimates overhead only.
- **Compare manual and automated trials.** Record a range of representative human gestures. Interleave manual trials with automated replays. Check the entry point, target content, gesture speed, displacement, loaded range and final visible position. Exclude time spent deciding when to start.
- **Set equivalence bounds in advance.** Use an independent pilot to estimate variability. Fix a meaningful tolerance and sample size for each device and metric before comparison. Mark a metric calibrated only if the actions match and the entire confidence interval for the difference falls inside the tolerance. A nonsignificant result, a small sample or emulator data alone cannot establish equivalence on hardware.
- **Record the scope.** Include device, OS, input strategy, collection settings and scenario revision. Revalidate affected cases when those conditions change. Routine runs can reuse a valid calibration.

### Maintain one definition per action

Finding an entry point, driving the UI, detecting completion and collecting evidence used to require repeated investigation. A searchable catalog lets functional and performance tests share the same interaction.

| Layer | Responsibility | When to edit it |
| --- | --- | --- |
| Action | Stable ID, parameters, preconditions, success signal, timeout and failure evidence | When the meaning of the action changes |
| Platform adapter | Locate controls, perform input and observe Android or iOS screens | When locators or platform behavior change |
| Scenario | Compose actions, data, state, correctness assertions and measurement windows | When the user journey or product requirement changes |
| Suite | Select cases, platforms, sample counts, resource budgets and required checks | When changing coverage, reuse the scenarios |
| Runner and reporting | Schedule, build, collect, analyze and retain evidence | Keep product buttons and coordinates out of this layer |

### Example design for jumping to a numbered post

This example describes a planned scenario. The first release supports `reader.long_thread`.

~~~yaml
schema: 1
id: reader.jump_floor
revision: 1
tags: [reader, regression, performance]
dataset: thread.multiple_pages.v1
state: process_warm_page_uncached
setup:
  - action: app.launch
  - action: forum.open_thread
    args: { thread: fixture_thread, page: 1 }
measure:
  start: reader.jump_confirmed
  end: reader.target_post_presented
  timeout_ms: 10000
steps:
  - action: reader.jump_to_floor
    args: { floor: 83 }
assert:
  - { check: reader.visible_pid, expected: fixture_floor_83_pid }
  - { check: app.no_crash }
metrics: [elapsed_ms, slow_frame_pct, peak_pss_mb]
~~~

Restore the data and cache state before each sample. Subscribe to the completion event before triggering the action. The dataset supplies the expected post ID (PID) for each post number. Deriving it from the implementation under test would hide mapping errors. Stop timing only when the target post is visible. An API response, a populated list or the start of a scroll is insufficient.

### Add a scenario

1. Search existing actions and scenarios with `list`. The planned catalog will generate machine-readable entries from declarations and support queries by feature, tag, platform and source file.
2. Reuse actions by changing parameters or composing existing steps. If a capability is missing, implement its shared adapter and action contract first. Keep ADB commands, coordinate sequences and arbitrary sleeps out of individual scenarios.
3. Prefer stable semantic identifiers and accessibility information. Use screen structure when necessary. Centralize coordinate fallbacks and document the layouts they support and when to remove them. Keep test-only integration on validation branches.
4. At registration time, check for duplicate IDs, undefined actions, missing data, invalid parameters, unsupported platform capabilities and unmatched events. Detect incompatible scripts before the run starts.
5. A future `--affected` option will select scenarios from changed files and their dependencies and explain each selection. Expand coverage for shared cache changes, SDK upgrades or unknown impact. Always retain required smoke tests.

## 3. Use the same execution plan locally and in Actions

Resolve revisions and freeze the dataset and scenario list before scheduling work by platform and device. Each comparison batch contains both baseline A and candidate B. Run them in alternating order on the same device. Group results by run ID and check received artifacts against expected batches.

| Environment | Execution | Isolation and limits |
| --- | --- | --- |
| Local background | Separate checkout, headless Android emulator, private data directory and ports | Keep the development branch, user input and installed app data untouched. Limit build parallelism and account for background load. |
| GitHub Actions | One Android job runs both variants and uploads one artifact. Separate core batches are planned. | Check hardware acceleration and resources. Report boot failures as environment failures. Local devices are inaccessible. |
| Apple validation | Use a suitable local Mac or the existing manual Apple workflow. | Report simulator and hardware results separately. Physical-device acceptance requires physical-device evidence. |
| Dedicated hardware | Explicitly select a configured test device for release checks and precise comparisons. | Never auto-select a personal phone. |

**Resources and recovery.** Allow one operator per device. A background run still consumes CPU, memory and disk. Queue or stop work if resources are insufficient and record the reason. On cancellation, reclaim only the processes, emulators and temporary resources created by that run. Keep the results and diagnostic evidence.

### Submit a remote run

Use `python run.py --target actions`. The Android workflow lives on `benchmark/main` so product branches need no benchmark workflow.

1. After authorization, the CLI creates a one-off commit from the selected tool SHA. It adds only a validated request file and pushes a unique `benchmark/runs/<run-id>` ref.
2. The workflow runs on creation of a request branch in this namespace. It checks the request, its parent and the tool revision. The CLI associates the run ID with the Actions URL and artifact.
3. Collecting results removes the temporary branch only if it still points to the original request commit. Keep request commits out of long-lived branches. The artifact records tool and app SHAs, parameters and results.

M0 covers triggering, permissions, duplicate submissions, cancellation and cleanup. If submission fails, report the failure and leave the choice of a local run to the operator.

[GitHub's manual dispatch rules](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#workflow_dispatch) require a `workflow_dispatch` workflow on the default branch. For this design, use the CLI to start a run and the Actions page to monitor it or download results. A future web form would require a separate decision about a minimal entry point on `main`. The test logic stays on `benchmark/main`.

**Apple batches.** Follow [Apple validation](../apple-emulator-validation.md) and the [existing workflow](../../.github/workflows/apple-validate.yml). Keep scripts on validation branches under `.github/scripts/apple-validate/<branch-basename>-<NN>.sh`. Replace each `/` in the branch name with `-`. Budget for artifact export within the current 60-minute job and 50-minute script limits using measured build and scenario durations. Correlate workflows by run ID and produce partial reports when a batch is missing.

**Trust boundary.** Pin the tool and product revisions independently. Run trusted test definitions only. Allowlisted request fields cannot carry arbitrary commands. Give the app minimal privileges and withhold release credentials, production cookies and write tokens. Redact artifacts before remote upload.

## 4. Define success for each scenario

| Scenario | Measurement interval | Correctness checks |
| --- | --- | --- |
| Long thread, first release | Host time from requesting the tap until the body is first observed. Frame distribution during scrolling and momentum. | Check the thread title, visible body, starting post in the fixture, swipe count and change in visible content. |
| First screen of a novel, planned | Select a work and wait until the screen with the opening paragraph is displayed. | Check the work, author, chapter and expected body. A skeleton screen cannot end the interval. |
| First comic image, planned | Select a chapter and wait until the first correct image is decoded and visible. | Verify image order, source identity and visibility. Exclude placeholders, hidden images and restricted images. |
| Jump to a numbered post, planned | Confirm the jump and wait until the target post is visible. | Check PID, page and author filter. A permission denial must keep the body hidden. |

Include at least one failure and recovery case per flow. For example, return HTTP 503 on the first request, then use the app's retry control and verify the correct content. Record error feedback, retry success and recovery time separately. Exercise UI regressions in the default theme and a contrasting theme. Compare screenshots on the same device with the same layout and reading mode. Hold the theme constant for performance comparisons.

### Planned coverage order

| Suite | Cases | Primary observations |
| --- | --- | --- |
| `smoke` | Build, launch, data load, events and report generation | Success rate, missing events and available platforms |
| `reader` | Long threads, novels, comics and post jumps. Later, chapter changes, long-text pagination, comic scrolling and back navigation. | Time to first visible content, slow frames, peak memory and error rate |
| `core` | JSON, HTML sanitization, image extraction, text conversion and layout preparation | Duration, throughput, allocations and output consistency |
| `storage` | L1/L2 caches, SQLite, post indexes, bookshelf, history and eviction | Hit rate, read/write time, data volume and account isolation |
| `api` | Forums, threads, search, downloads, messages and user spaces | Request count, bytes transferred, decoding, mapping, retries and fallbacks |
| `stress` | Repeated chapter changes, entering and leaving the reader, cancellation and network recovery | Memory trends, crashes, application-not-responding events and failure rate |
| `release` | Dedicated hardware, cold start, builds, packages and native dependencies | Startup time, package size, build time and trends across versions |

Use `FH_LOAD` from favorites and history, `TR_PROF` from earlier validation branches and `tools/favorite-history-load-performance-qa.ps1` from `archived-tests` as references for event definitions and collection. Check each against the current SDK. Retain verified behavior and retire fixed coordinates and manual aggregation. Historical passes apply only to the builds tested.

## 5. Make two versions comparable

### Data and starting state

- **Fixtures.** Use a fixed seed to generate HTML, image lists and databases at different sizes. Version and hash each dataset. Include expected outputs and visibility rules.
- **Replay.** Fix responses, latency, bandwidth and failure sequences. Fail unmatched requests locally and never forward them to production. Use equivalent content and expected results across API formats. Record response sizes and request counts separately. If the original package cannot use a controlled source, prefer scenarios supported by the app's offline functionality and mark the online entry path unverified. A replay requiring changes to network wiring belongs in validation-build diagnostics.
- **Live checks.** Run read-only production spot checks only when explicitly selected. Keep production variability separate from replay data. Default to synthetic accounts and controlled responses for sign-in, payments, messages and writes.
- **State.** Track the process, memory cache, disk cache, image cache and downloaded copies separately. Restarting a process leaves disk data in place. Verify preconditions before timing and prevent A and B from sharing mutable state.

### Proposed sampling and interpretation

These are research targets. The first release does not use them as release gates.

1. Run the same revision on both sides (A/A) to measure natural variation for each environment. Inject a known delay to verify sensitivity. Treat uncalibrated metrics as descriptive.
2. Fix the dataset, device, execution mode, compilation settings and tool revision. After warming up each batch, balance AB and BA order using a fixed seed. Record temperature, refresh rate, battery level and resource contention when available.
3. Use a monotonic clock and a shared trace ID for requests, decoding, HTML processing, caching, layout and first presentation. Plot overlapping work on a timeline. Adding concurrent intervals would overstate the total. Run detailed tracing and video capture separately.
4. Target 30 valid pairs per scenario for formal studies. Report the median paired difference and its 95% bootstrap confidence interval. Show the sample count with P95 and never block delivery on P95 with fewer than 100 pairs. Report P99 only when a large sample supports a stable tail estimate.
5. A provisional first-screen regression requires a slowdown of at least **10% and 50 ms**, with the entire confidence interval for the paired difference above zero. Calibrate and version thresholds by scenario using A/A results. Express changes in slow-frame rates in percentage points. Use absolute differences when the baseline is zero.
6. Keep failures, timeouts, retries and exclusion reasons. Wrong screens, wrong content and missing events cannot count as speedups. Show functional failures first while retaining other valid scenarios. Distinguish insufficient samples, incompatible environments and missing batches. Leave missing values blank and withhold a pass verdict.

For a Rust evaluation, compare the current Kotlin implementation, Kotlin with redundant parsing removed, and Rust including cross-language conversion costs. Apply identical semantic assertions to each output before comparing end-to-end latency, memory, build cost and package size.

## 6. Read the dashboard and reproduce the report

**Available today.** Filter by measured or warmup iterations and by opening, scrolling or all frames. The histogram shows frame duration or the time to observe the body in each iteration. Select a bin to find the variant, iteration and `seq` of the corresponding CSV rows.

The six-axis radar chart shows frame P50, P95, the slowest frame, deadline miss rate, peak proportional set size (PSS) and frame P90. The eight-axis chart adds mean frame duration and time to observe the body. A single version with multiple iterations compares aggregate values with the first valid iteration. A single iteration shows raw values. A/B comparisons show both values and their differences without a significance verdict.

**Planned views.** The overview should identify affected operations, the size of the change and the supporting evidence. Sort correctness failures first, followed by confirmed regressions, uncertain results and improvements. Show planned, completed, failed, skipped and missing counts. Apply version, platform, device, scenario and cache filters consistently to charts and numeric tables. The proposed CPU, parsing and layout axes require additional reliable signals.

| View | Design and interaction |
| --- | --- |
| Histogram | Share bins and axes across A and B. Plot duration against count or percentage. Mark sample count, P50, P95 and timeouts. Select a slow range to inspect samples. |
| Six-axis radar | Time to first visible content at P50 and P95, CPU time, peak memory, slow-frame rate and content parsing time |
| Eight-axis radar | Add cache write time and layout time. Keep the same scenario, device and versions when switching dimensions. |
| Regression ranking and heatmap | Show absolute and relative changes and uncertainty by scenario and version. Keep filters when opening details. |
| Box plots and trends | Show dispersion, outliers and history. Start a new series when the dataset, metric definition or device changes. |
| Timeline and diagnostics | Show the critical path, memory use and failure steps. Link to screenshots, events, system traces or flame graphs where available. |

**Radar scales.** The baseline is 100 and higher values plot farther out. For costs where lower is better, use `100 × baseline ÷ candidate`. Show raw values, units and direction. Use one scale for both versions and mark clipped values. Leave zero, missing or incomparable axes blank and keep the polygon open. Use the chart for inspection only. Polygon area cannot determine a score or pass verdict.

### Output and reruns

Each run writes to `.tmp/qa/benchmark/<run-id>/`. Two files are intended for direct use.

- **`report.html`** embeds the data and charts. Open it offline to inspect the target, settings, completion, opening times, scrolling stalls, per-iteration details and failures. Use the six- or eight-axis view when a reference exists. Leave unavailable internal metrics blank.
- **`raw.csv`** uses UTF-8, a header and one row per observation. Retain frames, events, resource samples, timeouts and failed operations. Keep warmups and attempts identifiable. Flush data as the run progresses so a failure can still yield samples and a partial report.

The rows below illustrate two measurements of the same scrolling frame. Device frame timestamps use `android_monotonic`. Action events use `host_elapsed` relative to the current iteration. Never subtract timestamps across those clocks. If the interval boundaries are unreliable, inspect all observed frames together.

~~~csv
schema,run_id,variant,device_id,scenario,iteration,attempt,phase,window,seq,t_ns,metric,value,unit,status,reason,clock
1,demo,B,device01,reader.long_thread,1,1,measure,scroll,101,1300000000,frame_duration,18.4,ms,ok,,android_monotonic
1,demo,B,device01,reader.long_thread,1,1,measure,scroll,102,1300000000,frame_deadline_budget,16.7,ms,ok,,android_monotonic
~~~

Each `seq` is unique within an attempt. Measurements for the same frame share its timestamp and window. Leave missing values empty and record the reason. Keep failures and warmups in the CSV and state the inclusion criteria in the report. The `details/` directory holds settings, data revisions, artifact identifiers, clock sources and optional diagnostic evidence. Rebuild HTML from the CSV and `details/manifest.json`, then check values and frame counts across iterations.

**Planned recovery.** Checkpoint each completed batch. Resume only missing complete pairs. Record retries under separate attempts and preserve the first failure. Deduplicate by run, batch, scenario, version, pair and attempt. Create a new run after changes to revisions or data. Keep compact historical summaries and environment fingerprints beyond the Actions artifact retention period and flag expired evidence. Reports have no external CDN dependency and are never published automatically.

## 7. One repository, two working directories

Use `benchmark/main` as the long-lived tool branch with independent history in `yamibo-app`. Open it beside the app with Git worktrees. Reserve the `benchmark/*` namespace and avoid a branch named `benchmark`. Pin the tool and app revisions independently.

~~~text
C:/myprojects/
├── yamibo-app/                   # Daily development on any product branch
└── yamibo-app-benchmark/         # Same repository, benchmark/main worktree
    ├── run.py                    # CLI entry point
    ├── ci.py                     # Validate the remote request and invoke the same CLI
    ├── README.md                 # Three ways to start and common commands
    ├── pyproject.toml            # Python version and tool dependencies
    ├── .github/workflows/
    │   └── benchmark.yml         # Prepare the host, run the CLI and upload results
    ├── profiles/
    │   ├── default.json          # Iterations, gestures and sampling defaults
    │   └── quick.json            # Single-iteration smoke test
    ├── scenarios/
    │   └── reader/
    │       ├── long_thread.yaml  # Scenario revision, targets and gestures
    │       └── empty-pages.json  # Empty page structures for synthetic data
    ├── benchmark/
    │   ├── runner.py             # Run lifecycle and failure handling
    │   ├── cli.py                # Argument parsing and validation
    │   ├── common.py             # Device locks, paths and file I/O
    │   ├── targets.py            # Isolated builds, dedicated AVD and selected device
    │   ├── remote.py             # Submission, status, download, checks and cleanup
    │   ├── versions.py           # Tool revision selection
    │   ├── fixture.py            # Offline cache for the dedicated AVD only
    │   ├── controller.py         # Yamibo UI targets and actions
    │   ├── recorder.py           # Platform sampling, intervals and CSV output
    │   ├── report.py             # Generate the offline report from observations
    │   └── dashboard.html        # Interactive charts and statistics
    ├── tests/                    # Tool tests and small synthetic samples
    └── .tmp/qa/benchmark/        # Ignored by Git
        └── <run-id>/
            ├── report.html
            ├── raw.csv
            └── details/
~~~

### Branches and lifecycle

| Location | Contents | Lifecycle |
| --- | --- | --- |
| `main` and product branches | App, product builds and this plan | Keep controllers, test dependencies and the Android benchmark workflow on the tool branch. |
| `benchmark/main` | Standalone tool, scenarios, report templates and workflow | Integrate tool changes here. This orphan branch tracks tool files and excludes app source. |
| Future tags such as `benchmark/v1.0.0` and `benchmark/v1.1.0` | Fixed tool, cases, defaults and report templates | Tag verified tool commits. Keep published tags immutable and avoid branches with the same names. |
| Optional `benchmark/1.x` branch | Maintenance of an older major version | Branch from the relevant tag only when the older line needs fixes after development moves on. Tag each patch release. |
| `benchmark/runs/<run-id>` | A single remote request | The CLI creates the ref for remote execution and cleans it up when results are collected. No manual checkout is needed. |
| Isolated product checkout | App source at the specified SHA | Create a detached worktree or separate checkout only when building. Skip this for an installed APK. |
| Local results and Actions artifacts | HTML, CSV and reproduction metadata | Keep generated results out of Git history. |

### Choose versions and reproduce results

~~~powershell
# Use benchmark/main today. Select benchmark/vX.Y.Z once the corresponding tag exists.
python run.py --benchmark-ref benchmark/main --candidate stable/v0.1.2/restful-api --plan
~~~

`--benchmark-ref` selects the complete tool independently of the app. The entry point resolves the ref and can run that revision in a temporary directory using its own configuration format and dependencies. Existing worktrees stay on their current branches. Remote requests pin the same tool SHA. If only one scenario's measurement definition changes, increment its `revision`, for example `reader.long_thread@2`. A scenario revision needs no new Git branch.

Record the tool SHA, scenario ID and revision, effective settings and app SHA or package identity. A/B runs must use the same tool SHA and scenario definition. Presentation changes can reuse old data when metric definitions are unchanged. Start a new trend series when timing boundaries or swipe workloads change.

**Pairing example.** Leave the app worktree on `stable/v0.1.2/restful-api` and the tool worktree on `benchmark/main`. By default, local runs read the primary app worktree's committed HEAD. Actions resolves the remote `main` branch. Resolve the candidate, optional baseline and tool revision to full SHAs before running. The tool's HEAD is never an app candidate. Reproduce historical results using the recorded SHAs, settings and package identities.

**Maintenance.** For an app update, select the new app SHA. Keep `main` and `benchmark/main` histories separate. Maintain entry points in `controller.py` or `scenarios/`, disk cache formats in `fixture.py`, and charts in `report.py` and `dashboard.html`. The recorder stays independent of Yamibo screens and versions. Manual recording bypasses screen control.

**Isolation.** Follow [test isolation](../test-isolation.md). Preserve the original package, signature and packaging. If internal instrumentation is necessary, create a short-lived validation worktree from the app SHA and report diagnostics separately. Keep `archived-tests` for historical reference. Never clear the active app directory or switch it to an orphan branch to set up the tool worktree.

## 8. Milestones and acceptance

| Milestone | Scope | Acceptance criteria |
| --- | --- | --- |
| M0. Environment | Tool worktree, remote trigger and cleanup, Android acceleration | Local and hosted runs report their environment. Missing devices, permissions and batches have distinct causes. |
| M1. First release | Android long-thread opening and scrolling, external control, continuous recording, interval analysis, HTML and CSV | Local and Actions runs use the same scenario definition. Keep original-package and diagnostic results separate and disclose missing physical-device calibration. |
| M2. Reader coverage | Novels, comics, numbered post jumps, retries, resume and historical comparisons | Trace a slow sample to its evidence and rebuild the report offline. |
| M3. Platforms and suites | Manual calibration, iOS first screen, core, storage, API, bookshelf, history and themes | Share scenario and result formats. Identify gaps per platform and calibrate with A/A before enabling thresholds. |
| M4. Maintenance | Change-based selection, history, stress and hardware runs, agent guide | Track changes across versions and compose new scenarios from existing actions without modifying the runner. |

### First-release checklist

- [x] Exercise the long thread on a local dedicated AVD and a GitHub Actions emulator. Interpret results separately because the hosts differ.
- [x] Run automatic input and manual recording against an installed app on a selected ADB emulator. Automated tests cover missing devices, focus loss, a selected device disconnecting while another is present, and stopping a recording early.
- [ ] Measure a physical phone, connect two physical devices simultaneously and physically unplug the selected device. Test doubles and emulators do not satisfy these checks.
- [x] Override warmup, iteration count, swipe count and duration. Verify the number of swipes sent in each iteration.
- [x] Find `report.html` and `raw.csv` in the local output directory and at the root of the Actions artifact. Inspect body observations, frames, warmups and failures offline. Leave missing values blank.
- [x] Rebuild the report from the same CSV and settings. Check sample counts and statistics. With no usable frame data, leave the slow-frame rate unavailable.

### Validation record for 2026-12-31

These are the revisions tested on that date. Branches can advance or be rebased. Use the recorded SHAs to identify the original runs.

| Environment | Revisions | Command and outcome |
| --- | --- | --- |
| Windows dedicated AVD | App `c3af6891`, tool `eb45d134` | `python run.py` completed one warmup and five measured iterations. The 25 measured swipes yielded 1,062 scrolling frames. Run `20261231-070043-92d658a2`. |
| Windows background A/B | A `27afb8e3`, B `c3af6891`, tool `11b98954` | `python run.py --background --base 27afb8e3 --candidate c3af6891 --warmup 0 --runs 2 --swipes 4` completed in ABBA order. A recorded 325 scrolling frames and B recorded 313. Run `20261231-065118-82a14ffa`. |
| Actions, RESTful API branch | App `4793ee18`, tool `7bbae170` | [One warmup and two measured iterations](https://github.com/LittleSurvival/yamibo-app/actions/runs/52918241986) used `python run.py --target actions --candidate stable/v0.1.2/restful-api --runs 2 --warmup 1 --swipes 4 --detach`. The `results` command retrieved the report and cleaned up the request. |
| Actions, defaults | App `27afb8e3`, tool `eb45d134` | [Default run](https://github.com/LittleSurvival/yamibo-app/actions/runs/52920043010) with `python run.py --target actions --detach` completed six iterations. The 25 measured swipes yielded 508 scrolling frames. Download and verification succeeded for run `20261231-070035-e1f4e57b`. |
| Actions, A/B | A `27afb8e3`, B `4793ee18`, tool `0ebc84a9` | [Comparison on one hosted emulator](https://github.com/LittleSurvival/yamibo-app/actions/runs/52921797588) used `python run.py --target actions --benchmark-ref benchmark/main --config profiles/quick.json --base main --candidate stable/v0.1.2/restful-api --swipe-ms 450 --detach`. One iteration per version yielded 69 scrolling frames for A and 70 for B. Repeat retrieval verified run `20261231-071400-69538f0e` and the temporary ref was removed. |
| ADB, selected emulator | Installed 0.1.2-debug (14), tool `e155858e` | `python run.py --device SERIAL --board "YB Board" --thread "YB Long Thread" --body "YB passage" --config profiles/quick.json --swipe-ms 450` completed three swipes. `python run.py --device SERIAL --duration-s 12` recorded 172 frames during externally driven gestures. Shutting down the emulator during a separate recording preserved 153 frames and a failure status. |
| Windows, pinned tool | App `c3af6891`, tool `dfdecae5` | `python run.py --benchmark-ref benchmark/main --candidate c3af6891 --config profiles/quick.json --swipe-ms 450` confirmed ADB, display and package services in four consecutive checks and recorded 158 frames. Regenerating HTML produced the same hash. The temporary tool and build directories and AVD were removed automatically. Run `20261231-071652-a7f3af65`. |
| Tool acceptance | Tool `dfdecae5` | `python -m unittest discover -s tests` passed 18 tests. `python tests/verify_dashboard.py RUN_ID` checked offline rendering at widths of 360 and 1,152 pixels, phases, intervals, histograms, six- and eight-axis views, and navigation to CSV samples. |

The local and remote RESTful API builds used different app commits. These checks establish that the workflow runs. They cannot establish physical-device performance, network latency, a winning app revision or the benefit of rewriting code in Rust.

### Further acceptance and research

- [ ] A new developer can run a comparison from a clean validation worktree using only the guide and `list`, without writing an interaction script.
- [ ] One adapter change after a shared button moves restores every scenario that uses the action.
- [x] Local background runs use a private headless emulator and leave the app worktree unchanged. A remote run finishes after the submission command exits and can be retrieved by ID.
- [ ] Manual and automatic trials use matching APK hashes. One long-thread journey reports separate opening and scrolling results, calibration status and error bounds per metric. A stationary swipe fails.
- [ ] Updating locators leaves the recorder unchanged. New percentiles can be calculated from existing frames without restarting the app.
- [ ] Each first-release scenario has evidence of success, failure and recovery. Controlled diagnostics returning a wrong PID or image must fail correctness checks even when faster.
- [ ] A/A estimates noise. Known delays can be traced to the affected interval. Missing samples or timing events cannot yield a false pass.
- [ ] An interrupted batch can resume. Retries preserve original results, and downloading a batch twice adds no samples.
- [ ] Reports work offline. Histogram totals match valid samples, both radar dimensions work, regenerated summaries agree, and no credentials or private content appear.
- [ ] Evidence includes product and validation SHAs, commands, results and limitations. It distinguishes local runs, Actions, emulators, hardware and the live site.
