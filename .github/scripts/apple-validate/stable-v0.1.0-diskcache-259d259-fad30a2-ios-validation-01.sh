#!/usr/bin/env bash
set -euo pipefail

device=$(xcrun simctl list devices available -j | python3 -c '
import json, sys
print(next(d["udid"] for runtime, devices in sorted(json.load(sys.stdin)["devices"].items(), reverse=True)
           if ".iOS-" in runtime for d in devices if d["name"].startswith("iPhone")))
')
echo "Testing PR #112 on iPhone simulator $device"
reports=shared/build/test-results/iosSimulatorArm64Test
trap 'if [[ -d "$reports" ]]; then cp -R "$reports" "$APPLE_VALIDATE_OUTPUT/test-results"; fi' EXIT

./gradlew --console=plain :composeApp:compileKotlinIosSimulatorArm64 :shared:iosSimulatorArm64Test \
  --device "$device" --tests '*DiskCacheNativeTest*'

python3 - "$reports" <<'PY'
import pathlib, sys, xml.etree.ElementTree as ET

cases = [case for path in pathlib.Path(sys.argv[1]).rglob("*.xml")
         for case in ET.parse(path).iter("testcase") if "DiskCacheNativeTest" in case.get("classname", "")]
for case in cases:
    print("iOS Simulator:", case.attrib["name"])
expected = {"readPromotesEntryBeforeEviction", "overwritePromotesEntryBeforeEviction",
            "concurrentMemoryOperationsPreserveCapacityAndValues", "writeDuringDiskEvictionTriggersAnotherTrim"}
passed = {name for name in expected for case in cases if name in case.attrib["name"]
          and all(case.find(status) is None for status in ("skipped", "failure", "error"))}
if passed != expected:
    raise SystemExit(f"Missing passing iOS cases: {sorted(expected - passed)}")
PY
