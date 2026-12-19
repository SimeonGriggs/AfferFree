#!/usr/bin/env bash
set -euo pipefail

# Run only on the disposable emulator selected by the CI runner.
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb install -r -t client/build/outputs/apk/androidTest/debug/client-debug-androidTest.apk

# am instrument may return zero even if a JUnit assertion failed.
report=$(adb shell am instrument -w -e ipc true org.afferfree.test/androidx.test.runner.AndroidJUnitRunner)
printf '%s\n' "$report"
grep -q 'org.afferfree.ClientIpcTest:\.' <<<"$report"
grep -q 'org.afferfree.DirectUsbTest:\.\.' <<<"$report"
grep -q 'org.afferfree.SensorDataTest:\.' <<<"$report"
grep -q 'org.afferfree.UsbPortTest:\.' <<<"$report"
grep -Eq '^OK \([1-9][0-9]* tests?\)' <<<"$report"
