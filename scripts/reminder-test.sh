#!/usr/bin/env bash
# Disposable AVD only. Run with a clean install and the test APK already installed.
# Instrumentation finishes its process. The OS must start a fresh receiver process.
set -euo pipefail
: "${ANDROID_SERIAL:?choose a disposable ARM emulator}"
[[ $ANDROID_SERIAL =~ ^emulator-[0-9]+$ ]]
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
read_ledger() {
    adb exec-out run-as net.appsvc.bud cat shared_prefs/reminders.xml
}
adb shell am instrument -w -e reminderProbe true net.appsvc.bud.test/.PlayerTest | tee out/reminder-probe.log
grep -q 'result=ARMED' out/reminder-probe.log
sleep 2
ledger=$(read_ledger)
[[ $ledger == *'<string name='* && $ledger != *'喝水'* ]]
if adb shell ps | tr -d '\r' | grep -E '[[:space:]]net\.appsvc\.bud$'; then
    echo "The instrumentation process is still present"
    exit 1
fi
echo "PASS pending encrypted reminder with no running BudOS process"
for attempt in $(seq 1 40); do
    sleep 2
    ledger=$(read_ledger)
    if [[ $ledger == *'<map'* && $ledger != *'<string name='* ]]; then
        echo "PASS Android delivered the reminder to the cold receiver"
        exit 0
    fi
done
echo "No delivery before deadline"
exit 1
