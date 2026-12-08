#!/usr/bin/env bash
set -euo pipefail
t=$(mktemp -d)
d=
trap 'if [[ -n "$d" ]]; then xcrun simctl shutdown "$d" || :; xcrun simctl delete "$d"; fi; rm -rf "$t"' EXIT
p="$PWD/.github/scripts/apple-validate/library-latency"
base=${LATENCY_BASE:-259d2598ae2f2f81ae2346b31d996b502d95a301}
candidate=${LATENCY_CANDIDATE:-HEAD}
[[ $candidate == HEAD ]] || git fetch --depth=1 origin "$candidate"
git fetch --depth=1 origin "$base"
for side in old new; do
 ref=$base
 [[ $side == old ]] || ref=$candidate
 mkdir "$t/$side"
 git archive "$ref" | tar -x -C "$t/$side"
 (
 cd "$t/$side"
 if [[ ${LATENCY_VIDEO:-0} == 1 ]]; then python3 "$p/inject.py"; else python3 "$p/inject.py" --stages; fi
 python3 "$p/stages.py"
 if [[ ${LATENCY_TAIL:-0} == 1 ]]; then python3 "$p/tail.py"; fi
 chmod +x gradlew
 xcodebuild -quiet -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' -derivedDataPath "$t/build-$side" ARCHS=arm64 CODE_SIGN_IDENTITY=- PRODUCT_BUNDLE_IDENTIFIER="org.yamibo.latency.$side" build
 )
done
type=$(xcrun simctl list devices available -j | python3 -c 'import json,sys;print(next(d["deviceTypeIdentifier"] for ds in json.load(sys.stdin)["devices"].values() for d in ds if d["name"].startswith("iPhone")))')
echo "$type"
d=$(xcrun simctl create latency "$type")
xcrun simctl bootstatus "$d" -b
for side in old new; do
 bid=org.yamibo.latency.$side
 xcrun simctl install "$d" "$t/build-$side/Build/Products/Debug-iphonesimulator/yamibo_app.app"
 docs=$(xcrun simctl get_app_container "$d" "$bid" data)/Documents
 python3 "$p/fixture.py" "$docs/YamiboApp"
 xcrun simctl launch "$d" "$bid"
 for i in {1..45}; do [[ -f "$docs/seeded" ]] && break; sleep 1; done
 test -f "$docs/seeded"
 xcrun simctl terminate "$d" "$bid"
done
if [[ ${LATENCY_VIDEO:-0} == 1 ]]; then
 python3 -m venv "$t/venv"
 "$t/venv/bin/pip" -q install av numpy
 "$t/venv/bin/python" -u "$p/run.py" "$d" "$APPLE_VALIDATE_OUTPUT"
 exit 0
fi
python3 -u "$p/run_stages.py" "$d" "$APPLE_VALIDATE_OUTPUT"
