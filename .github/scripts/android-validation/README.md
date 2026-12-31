# Android P0 entry checks

Run on the validation branch, on a dedicated Android 35 emulator in English with the app locale set to Traditional Chinese. Use a fresh debug install and no real account. The validation activity injects a fixture session, disables launch reminders and accepts a local case name or a forum-relative deep link. Its REST endpoint is the emulator host at `10.0.2.2:18781`. The test server binds to IPv4 loopback. All writes receive a synthetic HTTP 503 and are discarded. Use the validation APK only on a test emulator.

## Reproduce

Set these values in PowerShell in the validation checkout. Use the same environment in both consoles. Use Python 3.11 or newer. Set `$sdk` and `$plugins` to your local repository paths in the server console. The read-only SDK clone must have the v2.0.5 tag and the Discuz plugin clone must have 9bf892c2.

```powershell
$env:ANDROID_SERIAL = "emulator-5582"
$env:P0_QA = Join-Path $PWD ".tmp/qa/p0"
$env:P0_PHASE = "after"
$drv = ".github/scripts/android-validation"
```

In the server console, adjust both repository paths.

```powershell
$sdk = "C:\path\to\yamibo-api"
$plugins = "C:\path\to\yamibo-dicuz-plugins"
python "$drv/prepare.py" $sdk $plugins
python "$drv/p0_server.py" "$env:P0_QA/samples"
```

In the other console, use JDK 21 and the Android platform tools on PATH. Use the standard debug signing configuration and a separate .debug application ID. Grant notification permission at installation. This driver uses the 720 × 1560 layout.

```powershell
.\gradlew.bat :shared:testDebugUnitTest :composeApp:testDebugUnitTest :composeApp:assembleDebug :composeApp:checkI18n
adb -s $env:ANDROID_SERIAL install -r -g composeApp/build/outputs/apk/debug/composeApp-debug.apk
python "$drv/ui.py" profile
python "$drv/cases.py"
python "$drv/recovery.py"
```

The entry checks navigate through the actual resolver. Recovery tests use separate pages to avoid a cached success when simulating a failure. For repeat runs, use a fresh emulator app data set. The save-dialog check cancels the Android picker. For a byte-level export check, save `example.txt` into an empty Downloads folder and compare it with `file_bytes` in the fixture server. Baseline screenshots use `P0_PHASE=before` and `baseline.py` with the activity, network and server harness applied to 4793ee18. Test output belongs under `.tmp/qa/` only.

The validation branch also contains the production candidate. Do not merge it to a product branch.
