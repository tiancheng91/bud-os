#!/usr/bin/env bash
# BudOS USB installer. Compatible with macOS Bash 3.2.
set -euo pipefail
umask 077
color() {
    if [[ -t 1 && -z "${NO_COLOR:-}" ]]; then printf '\033[%sm%s\033[0m\n' "$1" "$2"
    else echo "$2"; fi
}
ok() { color 32 "✓ $*"; }
warn() { color 33 "· $*"; }
die() { color 31 "安装中止：$*" >&2; exit 1; }
ask() {
    local answer hint=y/N
    if [[ "${2:-}" == yes ]]; then hint=Y/n; fi
    while true; do
        printf '%s [%s] ' "$1" "$hint"
        read -r answer </dev/tty || die "未读取到确认，已停止。"
        case "$answer" in
            [Yy]|[Yy][Ee][Ss]) return 0 ;;
            [Nn]|[Nn][Oo]) return 1 ;;
            "") [[ "$hint" == Y/n ]]; return ;;
        esac
        echo "请输入 y 或 n。"
    done
}
case "$#:${1:-}" in
    0:|1:release) channel=release ;;
    1:test) channel=test ;;
    *) die "用法：bash install.sh [release|test]" ;;
esac
echo "芽芽 BudOS 安装助手"
echo "[1/7] 选择目标设备（安装渠道 $channel）"
echo "  1  创维 D10 / D10 Pro"
echo "  2  通用 Android 手机或平板（仅正式版，不改桌面、应用和音量）"
printf '请输入 1 或 2：'
read -r choice </dev/tty || die "请在交互终端运行。"
case "$choice" in
    1) device=d10; suffix=_d10; label="D10 / D10 Pro"
       if [[ "$channel" == test ]]; then apk=d_d10.apk; else apk=r_d10.apk; fi ;;
    2) [[ "$channel" == release ]] || die "通用版只有正式渠道，请运行 bash install.sh。"
       device=generic; suffix=""; label="通用 Android"; apk=r.apk ;;
    *) die "未选择有效机型，请重新运行。" ;;
esac
echo "[2/7] 检查电脑上的 ADB，首次下载可能需要一点时间。"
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
    unzip -tq "$tmp/tools.zip" platform-tools/adb >/dev/null || die "下载的工具包缺失 ADB 或已损坏。"
    mkdir -p "$cache"
    unzip -qo "$tmp/tools.zip" 'platform-tools/*' -d "$cache" || die "解压 Platform-Tools 失败"
    adb="$cache/platform-tools/adb"
fi
"$adb" version >/dev/null || die "无法执行 $adb"
echo "使用 $adb。
仅连接一台 $label 设备。请使用数据线，保持解锁并允许 USB 调试。"
unset ANDROID_SERIAL
"$adb" start-server
for ((i=0; i<60; i++)); do
    state=$("$adb" -d get-state 2>&1 || true)
    case "$state" in
        device) break ;;
        *more\ than\ one*) die "检测到多台 USB 设备，请只保留目标设备。" ;;
        *unauthorized*) [[ $i != 0 ]] || echo "请在设备上点允许。" ;;
        *permissions*) die "当前用户没有 USB 访问权限，请检查 Linux udev 规则。" ;;
    esac
    sleep 1
done
[[ "$state" == device ]] || die "未找到已授权的设备，请检查数据线、USB 调试和设备授权。"
serial=$("$adb" -d get-serialno)
[[ -n "$serial" && "$serial" != unknown ]] || die "无法识别 USB 设备。"
props=$("$adb" -s "$serial" shell getprop)
grep -E '^\[ro\.product\.(model|device|board)\]' <<<"$props" || true
if [[ "$device" == d10 ]] && ! grep -Ei '^\[ro\.(product\.(board|device|model|name)|build\.product)\]: \[([^]]*s20_tb_d1_cw[^]]*|D10([ _-]?Pro)?)\]' <<<"$props" >/dev/null; then
    printf '未自动识别机型。仅确认是创维 D10 或 D10 Pro 时输入 D10 继续：'
    read -r answer </dev/tty && [[ "$answer" == D10 ]] || die "未确认设备。"
fi
echo "获取 $label 最新 $channel 清单，下载并核对大小和 SHA-256。"
base=https://cdn.appsvc.net/apk/bud-os
manifest="$tmp/version.json"
fetch "$base/${channel}${suffix}.json?t=$(date +%s)" "$manifest"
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
[[ "$(field device)" == "$device" && "$(field package)" == net.appsvc.bud &&
   "$(field channel)" == "$channel" && "$(field available)" == true ]] || die "渠道无可用版本或清单不匹配。"
version=$(field versionName)
size=$(field size)
hash=$(field sha256)
[[ "$version" =~ ^[0-9A-Za-z.-]+$ && "$hash" =~ ^[0-9a-f]{64}$ &&
   "$size" =~ ^[1-9][0-9]{0,8}$ && "$size" -le 100663296 ]] || die "无效的版本或校验信息。"
echo "正在下载芽芽 $label $version…"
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
ok "芽芽 $version 校验通过。"
run_adb() { "$adb" -s "$serial" "$@" </dev/null; }
shell_cmd() { run_adb shell "$@" | tr -d '\r'; }
installed() {
    shell_cmd pm list packages --user 0 "$1" | grep -Fx "package:$1" >/dev/null
}
home_intent=(-a android.intent.action.MAIN -c android.intent.category.HOME)
open_home() {
    local result
    result=$(shell_cmd am start -W --user 0 "${home_intent[@]}" -p "$1") || return 1
    echo "$result"
    grep -Eq '^Status: ok[[:space:]]*$' <<<"$result"
}
set_home() {
    shell_cmd cmd package set-home-activity --user 0 net.appsvc.bud/.Home || true
    if shell_cmd cmd package resolve-activity --brief --user 0 "${home_intent[@]}" |
        grep -Eq '^net\.appsvc\.bud/(net\.appsvc\.bud)?\.Home$'; then
        home_state=芽芽
        ok "已确认默认桌面为芽芽。"
    else
        home_state=待手动确认
        warn "未确认默认桌面。请按设备圆圈键，选择「芽芽 → 始终」，或在系统设置的默认应用中选择桌面。"
    fi
}
remove_app() {
    local result
    echo "正在为用户 0 卸载 $1…"
    # 不加 -k，卸载成功时一并清数据，避免失败前先清空数据。
    result=$(shell_cmd pm uninstall --user 0 "$1") || result="ADB 执行失败：$result"
    echo "$result"
    grep -Fx Success <<<"$result" >/dev/null
}
kiss=fr.neamar.kiss
factory=com.jxw.launcher
kiss_url=https://github.com/Neamar/KISS/releases/download/v3.30.3/KISS-v3.30.3.apk
kiss_state=未验证
factory_state=保留
home_state=未更改
removed=0
sound=未更改
if [[ "$device" == d10 ]]; then
    [[ "$(shell_cmd am get-current-user)" == 0 ]] || die "请切换至设备主用户。"
    echo "Android $(shell_cmd getprop ro.build.version.release) · $(shell_cmd getprop ro.product.cpu.abi)"
    echo "[3/7] 安装备用桌面 KISS（强烈推荐）"
    echo "KISS 可打开其他应用和系统设置，芽芽异常时也能操作设备。"
    if ! installed "$kiss" && ask "安装 KISS 备用桌面吗？" yes; then
        echo "下载 KISS 3.30.3，请在设备上允许安装。"
        if ! (fetch "$kiss_url" "$tmp/kiss.apk") || ! run_adb install -r "$tmp/kiss.apk"; then
            warn "KISS 安装失败，可稍后手动安装：$kiss_url"
        fi
    fi
    if installed "$kiss" && open_home "$kiss"; then
        echo "请完成 KISS 引导，试着打开系统设置并返回 KISS。"
        if ask "确认 KISS 可正常使用吗？" yes; then kiss_state=已验证; fi
    fi
    echo "[4/7] 卸载原厂桌面（推荐）"
    packs=$(shell_cmd pm list packages --user 0) || die "无法检查原厂桌面。"
    if ! grep -Fx "package:$factory" <<<"$packs" >/dev/null; then
        factory_state=未安装
        echo "未安装原厂桌面，跳过。"
    elif [[ "$kiss_state" != 已验证 ]]; then
        warn "未验证 KISS，保留原厂桌面，继续安装芽芽。"
    else
        echo "原厂桌面可能抢占主页。卸载 $factory 将删除其主用户数据。"
        if ask "已备份，确认卸载原厂桌面吗？"; then
            if installed "$kiss" && remove_app "$factory"; then factory_state=已卸载
            else factory_state=未确认; warn "未确认卸载成功，继续安装芽芽。"; fi
        fi
    fi
    echo "[5/7] 安装芽芽 BudOS"
else
    echo "通用 Android 仅安装芽芽，跳过桌面、清理和开机音设置。"
fi
if installed net.appsvc.bud; then echo "已安装芽芽，将覆盖升级并保留数据。"; fi
echo "正在安装芽芽 $version，请在设备上确认安装。不会自动卸载旧版芽芽。"
if ! run_adb install -r "$file"; then
    if [[ "$kiss_state" == 已验证 ]]; then echo "按圆圈键选择 KISS，排查后重新运行本脚本。"; fi
    die "安装失败，请检查空间、版本号和签名。"
fi
ok "芽芽安装成功。"
if [[ "$device" == generic ]]; then
    echo "请从应用列表打开芽芽，使用完毕可关闭 USB 调试。"
    exit 0
fi
echo "打开芽芽，请检查首页和家长中心能否正常使用。"
open_home net.appsvc.bud || die "无法启动芽芽。请按圆圈键返回可用桌面，已停止后续操作。"
ask "已确认芽芽正常打开，继续可选设置吗？" || { echo "已结束，未执行后续设置。"; exit 0; }
if ask "将芽芽设为默认桌面吗？" yes; then set_home; fi
echo "[6/7] 清理预装应用（可选），输入法单独确认。"
extras=(
    com.jxw.bdwp com.jxw.bes.fenci com.jxw.download com.jxw.gpmemorycard
    com.jxw.hzxx com.jxw.jpkc com.jxw.kdxxj.music com.jxw.kdxxjxueqing
    com.jxw.ksb com.jxw.pyxx com.jxw.qwdh com.jxw.scb com.jxw.tbfd
    com.jxw.tbjc com.jxw.yyts com.jxw.zctx com.jxw.zncd
    com.hongyao.hyupdater com.ximalayaos.wearkid
)
keyboard=jp.co.omronsoft.openwnn
other_keyboard() {
    local current
    current=$(shell_cmd settings get secure default_input_method) || return 1
    [[ "$current" == */* && "$current" != "$keyboard/"* ]] &&
        shell_cmd ime list -s | grep -Fx "$current" >/dev/null
}
[[ "$(shell_cmd am get-current-user)" == 0 ]] || die "请切换至设备主用户。"
packs=$(shell_cmd pm list packages --user 0) || die "无法获取应用列表。"
targets=()
for pkg in "${extras[@]}"; do
    if grep -Fx "package:$pkg" <<<"$packs" >/dev/null; then
        targets+=("$pkg")
        echo "  $pkg"
    fi
done
if (( ${#targets[@]} )); then
    echo "将删除以上应用及其主用户数据，可能影响原厂课程、下载和系统更新。请先备份。"
    if ask "确认卸载以上 ${#targets[@]} 个应用吗？"; then
        for pkg in "${targets[@]}"; do
            if remove_app "$pkg"; then removed=$((removed+1)); else warn "卸载失败：$pkg"; fi
        done
    fi
else
    echo "未发现清单中的其他预装应用。"
fi
if installed "$keyboard"; then
    if other_keyboard; then
        if ask "已试用其他默认输入法并确认能打字，卸载 $keyboard 及其数据吗？"; then
            if other_keyboard && remove_app "$keyboard"; then removed=$((removed+1)); else warn "未能安全卸载输入法。"; fi
        fi
    else
        echo "未确认其他默认输入法可用，保留 $keyboard。"
    fi
fi
echo "[7/7] 关闭开机音乐（推荐），不改变系统、铃声或媒体音量。"
if ask "尝试关闭开机音乐吗？" yes; then
    sound=已写入，重启后验证
    for scope in system global; do
        echo "设置 $scope / boot_sound_enabled…"
        if shell_cmd settings put "$scope" boot_sound_enabled 0 &&
            [[ "$(shell_cmd settings get "$scope" boot_sound_enabled)" == 0 ]]; then
            echo "$scope 已回读为 0。"
        else
            sound=部分或全部未确认
            warn "$scope 写入或回读失败，固件可能限制此设置。"
        fi
    done
    echo "设置 persist.sys.boot.sound…"
    if shell_cmd setprop persist.sys.boot.sound 0 &&
        [[ "$(shell_cmd getprop persist.sys.boot.sound)" == 0 ]]; then
        echo "persist.sys.boot.sound 已回读为 0。"
    else
        sound=部分或全部未确认
        warn "系统属性未确认写入，部分固件不允许 ADB 修改。"
    fi
    echo "固件可能忽略这些开关，请下次重启时确认效果。脚本不会自动重启。"
fi
ok "安装完成 · 芽芽 $version"
echo "默认桌面 $home_state · KISS $kiss_state · 原厂桌面 $factory_state"
echo "其他预装应用已卸载 $removed 个 · 开机音乐 $sound"
echo "使用帮助 https://github.com/tiancheng91/bud-os"
echo "可以拔掉数据线，关闭 USB 调试。"
