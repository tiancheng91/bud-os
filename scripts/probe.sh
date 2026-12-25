#!/usr/bin/env bash
# Read-only. No install, settings writes, key injection, recording or launcher changes.
set -eu
adb get-state
for key in ro.product.model ro.build.version.release ro.build.version.sdk ro.product.cpu.abi ro.product.cpu.abilist ro.product.cpu.abilist32 ro.config.low_ram ro.sf.lcd_density; do
    printf '%s ' "$key"
    adb shell getprop "$key"
done
adb shell 'grep -E "^(Hardware|Features|CPU architecture)" /proc/cpuinfo | head -5; grep -E "^(MemTotal|MemAvailable|SwapTotal)" /proc/meminfo; df /data' || true
adb shell wm size || true
adb shell wm density || true
adb shell settings get system screen_off_timeout || true
adb shell 'pm list features | grep -Ei "microphone|audio|touchscreen|low_ram"' || true
adb shell 'pm list packages | grep -Ei "documentsui|externalstorage" || true' || true
adb shell 'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null || pm resolve-activity -a android.intent.action.MAIN -c android.intent.category.HOME' || true
adb shell 'getevent -lp 2>/dev/null | grep -E "name:|KEY_(POWER|VOICE|MEDIA|PLAY|VOLUME|HEADSET)" | head -50' || true
adb shell 'dumpsys power | grep -E "mWakefulness|mScreenOffTimeout|bud:session"' || true
adb shell 'dumpsys meminfo net.appsvc.bud | grep -E "TOTAL|Native Heap|Dalvik Heap|Graphics|Code:"' || true
adb shell 'dumpsys activity services net.appsvc.bud | grep -E "ServiceRecord|isForeground|foregroundId"' || true
adb shell 'dumpsys audio | grep -i -E "recording activity|net.appsvc.bud" | head -12' || true
adb shell 'dumpsys battery | grep -E "level:|temperature:|voltage:|powered:"' || true
