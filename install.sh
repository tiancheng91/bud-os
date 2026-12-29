#!/usr/bin/env bash
# BudOS D10 USB installer. Compatible with macOS Bash 3.2.
set -euo pipefail
umask 077
die() { echo "安装中止：$*" >&2; exit 1; }
case "$#:${1:-}" in
    0:|1:release) channel=release; apk=r_d10.apk ;;
    1:test) channel=test; apk=d_d10.apk ;;
    *) die "用法：bash install.sh [release|test]" ;;
esac
case "$(uname -s)" in
    Darwin) platform=darwin ;;
    Linux) platform=linux ;;
    *) die "请在 macOS 或 Linux 上运行，Windows 请看 README。" ;;
esac
command -v curl >/dev/null || die "请先安装 curl"
tmp=$(mktemp -d "${TMPDIR:-/tmp}/budos.XXXXXXXX")
trap 'rm -rf "$tmp"' EXIT
fetch() {
    curl -q -fLsS --proto '=https' --proto-redir '=https' --retry 2 \
        --connect-timeout 15 --max-time 300 -o "$2" "$1" || die "下载失败，请检查网络后重试。"
}
cache="$HOME/.cache/budos"
adb=$(command -v adb || true)
if [[ -z "$adb" ]]; then
    for sdk in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Library/Android/sdk" "$HOME/Android/Sdk" "$cache"; do
        if [[ -n "$sdk" && -x "$sdk/platform-tools/adb" ]]; then
            adb="$sdk/platform-tools/adb"; break
        fi
    done
fi
if [[ -z "$adb" ]]; then
    command -v unzip >/dev/null || die "请先安装 unzip"
    if [[ "$platform" == linux && "$(uname -m)" != x86_64 ]]; then
        die "此 Linux 架构请先通过系统包管理器安装 adb。"
    fi
    echo "未找到 ADB，正在下载 Google 官方 Platform-Tools…"
    fetch "https://dl.google.com/android/repository/platform-tools-latest-$platform.zip" "$tmp/tools.zip"
    mkdir -p "$cache"
    unzip -qo "$tmp/tools.zip" 'platform-tools/*' -d "$cache" || die "解压 Platform-Tools 失败"
    adb="$cache/platform-tools/adb"
fi
"$adb" version >/dev/null || die "无法执行 $adb"
echo "使用 $adb。请连接一台 D10，保持解锁并允许 USB 调试。"
unset ANDROID_SERIAL
"$adb" start-server
for ((i=0; i<60; i++)); do
    state=$("$adb" -d get-state 2>&1 || true)
    case "$state" in
        device) break ;;
        *more\ than\ one*) die "检测到多台 USB 设备，请只保留 D10。" ;;
        *unauthorized*) [[ $i != 0 ]] || echo "请在 D10 上点允许。" ;;
        *permissions*) die "当前用户没有 USB 访问权限，请检查 Linux udev 规则。" ;;
    esac
    sleep 1
done
[[ "$state" == device ]] || die "未找到已授权的 D10，请检查数据线、USB 调试和设备授权。"
serial=$("$adb" -d get-serialno)
[[ -n "$serial" && "$serial" != unknown ]] || die "无法识别 USB 设备。"
props=$("$adb" -s "$serial" shell getprop)
if ! grep -Ei '^\[ro\.(product\.(board|device|model|name)|build\.product)\]: \[([^]]*s20_tb_d1_cw[^]]*|D10)\]' <<<"$props" >/dev/null; then
    echo "未识别为已知 D10，请确认机型。"
    grep -E '^\[ro\.product\.(model|device|board)\]' <<<"$props" || true
    printf '确认是 D10 才输入 D10 继续：'
    read -r answer </dev/tty && [[ "$answer" == D10 ]] || die "未确认设备。"
fi

base=https://cdn.appsvc.net/apk/bud-os
manifest="$tmp/version.json"
fetch "$base/${channel}_d10.json?t=$(date +%s)" "$manifest"
field() {
    if [[ "$platform" == darwin ]]; then
        /usr/bin/plutil -extract "$1" raw -o - "$manifest"
    elif command -v python3 >/dev/null; then
        python3 -c 'import json,sys; v=json.load(open(sys.argv[1],encoding="utf-8"))[sys.argv[2]]; print(json.dumps(v) if isinstance(v,bool) else v)' "$manifest" "$1"
    elif command -v jq >/dev/null; then
        jq -er --arg k "$1" '.[$k]' "$manifest"
    else
        die "请安装 python3 或 jq"
    fi
}
[[ "$(field device)" == d10 && "$(field package)" == net.appsvc.bud &&
   "$(field channel)" == "$channel" && "$(field available)" == true ]] || die "渠道无可用版本或清单不匹配。"
version=$(field versionName)
size=$(field size)
hash=$(field sha256)
[[ "$version" =~ ^[0-9A-Za-z.-]+$ && "$hash" =~ ^[0-9a-f]{64}$ &&
   "$size" =~ ^[1-9][0-9]{0,8}$ && "$size" -le 100663296 ]] || die "无效的版本或校验信息。"
echo "正在下载芽芽 D10 $version…"
file="$tmp/$apk"
fetch "$base/$apk?v=$hash" "$file"
[[ $(wc -c <"$file") -eq "$size" ]] || die "安装包大小不符，请稍后重试。"
if command -v sha256sum >/dev/null; then
    actual=$(sha256sum <"$file")
else
    actual=$(shasum -a 256 <"$file")
fi
[[ "${actual%% *}" == "$hash" ]] || die "SHA-256 校验失败，未安装。"
[[ "$("$adb" -d get-serialno)" == "$serial" ]] || die "连接的设备已改变。"
echo "校验通过，正在安装，请留意 D10 上的提示…"
"$adb" -s "$serial" install -r "$file" || die "请检查设备空间、版本号和签名。不会自动卸载旧版。"
echo "芽芽 $version 安装成功，可从应用列表打开。使用完毕可关闭 USB 调试。"
