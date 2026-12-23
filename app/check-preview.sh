#!/usr/bin/env bash
set -euo pipefail
repo="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd -- "$repo"
if [[ $# == 0 ]]; then
    exec ./gradlew :app:testDebugUnitTest
fi
if [[ $# != 2 || "$1" != --device || -z "$2" ]]; then
    printf 'Usage: bash app/check-preview.sh [--device SERIAL]\n' >&2
    exit 2
fi

serial="$2"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
adb="adb"
if [[ -n "$sdk" && -x "$sdk/platform-tools/adb" ]]; then
    adb="$sdk/platform-tools/adb"
fi
if [[ "$("$adb" -s "$serial" get-state)" != device ]]; then
    printf 'The selected device is not ready: %s\n' "$serial" >&2
    exit 1
fi

./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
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
installed="$("$adb" -s "$serial" shell pm path "$preview_id" | tr -d '\r')"
if [[ "$installed" == package:* ]]; then
    printf 'Refusing to overwrite the installed application %s.\n' "$preview_id" >&2
    exit 1
fi
"$adb" -s "$serial" install -r -t app/build/outputs/apk/debug/app-debug.apk
"$adb" -s "$serial" install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
runner="$("$adb" -s "$serial" shell pm list instrumentation | tr -d '\r' |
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
    if ! "$adb" -s "$serial" shell am instrument -w -r -e previewFontScale "$scale" \
        "$runner" | tee "$result" ||
       ! grep -q '^INSTRUMENTATION_CODE: -1' "$result" ||
       ! grep -q 'CAR_CENTER_PREVIEW_CHECK PASSED' "$result" ||
       ! grep -Fq "font_scale=$scale" "$result"; then
        printf '\nPreview device checks failed for fontScale=%s.\n' "$scale" >&2
        failed=1
    fi
done
exit "$failed"
