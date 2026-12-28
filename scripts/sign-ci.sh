#!/usr/bin/env bash
# Re-sign the aligned APK only in the final, trusted workflow step.
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ "${GITHUB_REF:-}" != @(refs/heads/main|refs/heads/v1.x) || "${GITHUB_EVENT_NAME:-}" != @(push|workflow_dispatch) ]]; then
    echo "非受信构建保留临时调试签名"
    exit 0
fi
if [[ -z "${BUDOS_DEBUG_KEYSTORE_BASE64:-}" ]]; then
    echo "::error::缺少 BUDOS_DEBUG_KEYSTORE_BASE64，停止发布。"
    exit 1
fi
umask 077
key=$(mktemp "${RUNNER_TEMP:?}/bud-debug.XXXXXX")
trap 'rm -f -- "$key"' EXIT
printf '%s' "$BUDOS_DEBUG_KEYSTORE_BASE64" | base64 --decode > "$key"
unset BUDOS_DEBUG_KEYSTORE_BASE64
signer="$ANDROID_HOME/build-tools/36.1.0/apksigner"
apk="out/$(python3 devices/profile.py "${DEVICE:-generic}" apk)"
"$signer" sign --ks "$key" --ks-key-alias androiddebugkey --ks-pass pass:android --out "$apk" out/apk/aligned.apk
"$signer" verify --print-certs "$apk"
