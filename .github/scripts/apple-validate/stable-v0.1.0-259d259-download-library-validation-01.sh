#!/usr/bin/env bash
set -euo pipefail
tmp=$(mktemp -d)
devices=()
trap 'for d in "${devices[@]-}"; do if [[ -n "$d" ]]; then xcrun simctl shutdown "$d" || :; xcrun simctl delete "$d"; fi; done; rm -rf "$tmp"' EXIT
chmod +x gradlew
xcodebuild -quiet -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' -derivedDataPath "$tmp/build" ARCHS=arm64 CODE_SIGN_IDENTITY=- build
app="$tmp/build/Build/Products/Debug-iphonesimulator/yamibo_app.app"
bid=$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$app/Info.plist")
type=$(xcrun simctl list devices available -j | python3 -c 'import json,sys;print(next(d["deviceTypeIdentifier"] for ds in json.load(sys.stdin)["devices"].values() for d in ds if d["name"].startswith("iPhone")))')
for phase in source destination recover; do
 d=$(xcrun simctl create "transfer-$phase" "$type")
 devices+=("$d")
 xcrun simctl bootstatus "$d" -b
 xcrun simctl install "$d" "$app"
 docs=$(xcrun simctl get_app_container "$d" "$bid" data)/Documents
 mkdir -p "$docs"
 if [[ "$phase" != source ]]; then cp -R "$tmp/package" "$docs/"; fi
 steps=("$phase" "$phase-reopen")
 if [[ "$phase" == recover ]]; then steps=(kill recover recover-reopen); fi
 for step in "${steps[@]}"; do
   echo "$step" > "$docs/phase"
   launch=$(xcrun simctl launch "$d" "$bid")
   for i in {1..90}; do [[ -f "$docs/$step.result" ]] && break; sleep 1; done
   cat "$docs/$step.result"
   if [[ "$step" == kill ]]; then
     grep -qx "STAGED image" "$docs/$step.result"
     pid=${launch##* }
     [[ "$pid" =~ ^[1-9][0-9]+$ ]]
     ps -p "$pid" -o command= | grep -F 'yamibo_app.app/'
     kill -KILL "$pid"
     sleep 2
     ! kill -0 "$pid" 2>/dev/null || exit 1
     echo "SIGKILL after image install confirmed"
     continue
   fi
   grep -qx "PASS $step" "$docs/$step.result"
   sleep 2
   xcrun simctl terminate "$d" "$bid"
 done
 if [[ "$phase" == source ]]; then cp -R "$docs/package" "$tmp/"; fi
 xcrun simctl shutdown "$d"
done
