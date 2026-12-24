#!/usr/bin/env bash
set -euo pipefail
repo="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd -- "$repo"
if [[ $# == 0 ]]; then
    exec ./gradlew :app:testDebugUnitTest
fi
if [[ $# != 2 || "$1" != --device || -z "$2" ]]; then
    printf 'Usage: bash app/check-preview.sh [--device EMULATOR_SERIAL]\n' >&2
    exit 2
fi

serial="$2"
if [[ ! "$serial" =~ ^emulator-[0-9]+$ ]]; then
    printf 'Device checks require an Android API 17 emulator; physical devices are not supported.\n' >&2
    exit 2
fi
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
adb="adb"
if [[ -n "$sdk" && -x "$sdk/platform-tools/adb" ]]; then
    adb="$sdk/platform-tools/adb"
fi
if ! command -v "$adb" >/dev/null || ! command -v python3 >/dev/null; then
    printf 'Device checks require adb and Python 3 for host timeouts.\n' >&2
    exit 2
fi

run_adb() {
    local seconds="$1"
    shift
    python3 - "$seconds" "$adb" -s "$serial" "$@" <<'PYTHON'
import subprocess
import sys

seconds = int(sys.argv[1])
try:
    sys.exit(subprocess.run(sys.argv[2:], stdin=subprocess.DEVNULL, timeout=seconds).returncode)
except subprocess.TimeoutExpired:
    print(f"ADB did not finish in {seconds} seconds.", file=sys.stderr)
    sys.exit(124)
PYTHON
}

device_property() {
    run_adb 15 shell getprop "$1" | tr -d '\r'
}
require_api17_emulator() {
    local state qemu api hardware
    if ! state="$(run_adb 15 get-state)" || [[ "$state" != device ]] ||
       ! qemu="$(device_property ro.kernel.qemu)" || [[ "$qemu" != 1 ]] ||
       ! api="$(device_property ro.build.version.sdk)" || [[ "$api" != 17 ]] ||
       ! hardware="$(device_property ro.hardware)" || [[ "$hardware" != goldfish ]]; then
        printf 'The selected device is not a ready Android API 17 goldfish emulator: %s\n' "$serial" >&2
        exit 1
    fi
}

require_api17_emulator
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
require_api17_emulator
metadata_app_id() {
    sed -n 's/^[[:space:]]*"applicationId"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' "$1"
}
preview_id="$(metadata_app_id app/build/outputs/apk/debug/output-metadata.json)"
test_id="$(metadata_app_id app/build/outputs/apk/androidTest/debug/output-metadata.json)"
if [[ ! "$preview_id" =~ ^[[:alnum:]_]+(\.[[:alnum:]_]+)+$ ||
      ! "$test_id" =~ ^[[:alnum:]_]+(\.[[:alnum:]_]+)+$ ]]; then
    printf 'Unable to identify the built preview/test packages.\n' >&2
    exit 1
fi
installed="$(run_adb 15 shell pm path "$preview_id" | tr -d '\r')"
if [[ "$installed" == package:* ]]; then
    printf 'Refusing to overwrite the installed application %s.\n' "$preview_id" >&2
    exit 1
fi
run_adb 120 install -r -t app/build/outputs/apk/debug/app-debug.apk
run_adb 120 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
runner="$(run_adb 15 shell pm list instrumentation | tr -d '\r' |
    awk -v test="$test_id" -v target="$preview_id" '
        index($1, "instrumentation:" test "/") == 1 && $2 == "(target=" target ")" {
            sub(/^instrumentation:/, "", $1); print $1
        }')"
if [[ -z "$runner" || "$runner" == *$'\n'* ]]; then
    printf 'Unable to resolve the installed instrumentation for %s.\n' "$test_id" >&2
    exit 1
fi
result="$(mktemp -t car-center-preview-check.XXXXXX)"
trap 'rm -f -- "$result"' EXIT
failed=0
for scale in 1.0 1.3 1.5; do
    printf '\nPreview device checks: fontScale=%s\n' "$scale"
    features=false
    if [[ "$scale" == 1.0 ]]; then
        features=true
    fi
    status=0
    run_adb 300 shell am instrument -w -r -e previewFontScale "$scale" \
        -e previewOfflineFeatures "$features" "$runner" | tr -d '\r' | tee "$result" || status=$?
    if [[ "$status" == 124 ]]; then
        printf 'Instrumentation timed out; skipping remaining font scales.\n' >&2
        exit 1
    fi
    if [[ "$status" != 0 ]] ||
       ! grep -Fxq 'INSTRUMENTATION_CODE: -1' "$result" ||
       ! grep -Fq 'CAR_CENTER_PREVIEW_CHECK PASSED' "$result" ||
       ! grep -Fxq "font_scale=$scale" "$result"; then
        printf '\nPreview device checks failed for fontScale=%s.\n' "$scale" >&2
        failed=1
    elif [[ "$features" == true ]] && ! grep -Fxq 'OFFLINE_FEATURE checked=10 passed=10' "$result"; then
        printf 'Expected all 10 offline features to run and pass at the default font scale.\n' >&2
        failed=1
    fi
done
exit "$failed"
