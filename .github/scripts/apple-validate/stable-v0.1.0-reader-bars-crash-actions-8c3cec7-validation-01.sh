#!/usr/bin/env bash
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
out="${APPLE_VALIDATE_OUTPUT:?}"
support=.github/scripts/apple-validate/manga-bars
mkdir -p "$out"
derived="$(mktemp -d)"
udid=
origin_pid=
cleanup() {
  if [[ -n "$origin_pid" ]]; then kill "$origin_pid" || true; fi
  if [[ -n "$udid" ]]; then
    xcrun simctl shutdown "$udid" || true
    xcrun simctl delete "$udid"
  fi
  rm -rf "$derived"
}
trap cleanup EXIT
echo "::group::Prepare isolated UI target and offline Smart Comic fixture"
gem install xcodeproj -v 1.27.0 --no-document --user-install
python3 -m venv "$derived/py"
py="$derived/py/bin/python"
"$py" -m pip install --disable-pip-version-check Pillow
"$py" "$support/instrument.py" "$derived/origin"
"$py" -u -m http.server 18928 --bind 127.0.0.1 --directory "$derived/origin" > "$out/image-origin.log" 2>&1 &
origin_pid=$!
curl --fail --silent --retry 6 --retry-connrefused "http://127.0.0.1:18928/qa-comic.png" -o "$out/origin-image.png"
cmp "$derived/origin/qa-comic.png" "$out/origin-image.png"
ruby "$support/configure_tests.rb"
echo "::endgroup::"
echo "::group::Prepare arm64 simulator framework"
products="$derived/Build/Products/Debug-iphonesimulator"
mkdir -p "$products"
SDK_NAME="iphonesimulator$(xcrun --sdk iphonesimulator --show-sdk-version)" \
  PLATFORM_NAME=iphonesimulator CONFIGURATION=Debug ARCHS=arm64 \
  BUILT_PRODUCTS_DIR="$products" TARGET_BUILD_DIR="$products" \
  FRAMEWORKS_FOLDER_PATH=yamibo_app.app/Frameworks UNLOCALIZED_RESOURCES_FOLDER_PATH=yamibo_app.app \
  ENABLE_USER_SCRIPT_SANDBOXING=NO \
  bash gradlew :composeApp:embedAndSignAppleFrameworkForXcode --console=plain --max-workers=2
bash gradlew --stop
echo "::endgroup::"
echo "::group::Build test bundle and boot owned iPhone"
xcrun simctl list devices available -j > "$out/devices.json"
read -r runtime model < <(python3 - "$out/devices.json" <<'PY'
import json, sys
for runtime, devices in reversed(list(json.load(open(sys.argv[1]))["devices"].items())):
    for device in devices:
        if "iPhone" in device["name"] and "SE" not in device["name"] and ".iOS-" in runtime:
            print(runtime, device["deviceTypeIdentifier"])
            sys.exit(0)
raise SystemExit("No available iPhone")
PY
)
udid="$(xcrun simctl create "YamiboMangaBarsQA-$$" "$model" "$runtime")"
echo "Simulator $udid $runtime $model"
export OVERRIDE_KOTLIN_BUILD_IDE_SUPPORTED=YES
build=(xcodebuild -project iosApp/iosApp.xcodeproj -scheme MangaBarsQA -configuration Debug
       -destination "id=$udid" -derivedDataPath "$derived" CODE_SIGNING_ALLOWED=NO)
"${build[@]}" -sdk iphonesimulator build-for-testing
xcrun simctl boot "$udid"
xcrun simctl bootstatus "$udid" -b
echo "::endgroup::"
bundle=com.yamibo.bbs
status=0
for theme in DEFAULT CLASSIC_BLACK; do
  mkdir -p "$out/$theme"
  if [[ "$theme" = DEFAULT ]]; then test_case=testDefaultBars; else test_case=testClassicBlackBars; fi
  if ! "${build[@]}" -parallel-testing-enabled NO -only-testing:"MangaBarsUITests/MangaBarsUITests/$test_case" \
      -resultBundlePath "$out/$theme.xcresult" test-without-building; then status=1; fi
  runner="$(xcrun simctl get_app_container "$udid" com.yamibo.bbs.mangabarsqa.uitests.xctrunner data)"
  container="$(xcrun simctl get_app_container "$udid" "$bundle" data)"
  plutil -extract mangaBarsPainter raw "$container/Library/Preferences/$bundle.plist" > "$out/$theme/painter.txt" || true
  if ! grep -F "GET /qa-comic.png?theme=$theme HTTP/1." "$out/image-origin.log" | grep -q ' 200 '; then status=1; fi
  for name in reader toolbar catalog; do
    if [[ -f "$runner/tmp/$theme-$name.png" ]]; then cp "$runner/tmp/$theme-$name.png" "$out/$theme/$name.png"; fi
  done
  if [[ -f "$container/tmp/manga-window.json" ]]; then cp "$container/tmp/manga-window.json" "$out/$theme/window.json"; fi
  "$py" "$support/verify_pixels.py" "$out/$theme" || status=1
done
exit "$status"
