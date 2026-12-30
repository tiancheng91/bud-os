#Requires -Version 5.1
param([string]$Channel = 'release')
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

function Confirm-Step($Question, $DefaultYes = $false) {
    $hint = if ($DefaultYes) { 'Y/n' } else { 'y/N' }
    while ($true) {
        $answer = Read-Host "$Question [$hint]"
        if ($null -eq $answer) { throw '未读取到确认，已停止。' }
        switch -Regex ($answer.Trim()) {
            '^y(es)?$' { return $true }
            '^no?$' { return $false }
            '^$' { return $DefaultYes }
            default { Write-Host '请输入 y 或 n。' }
        }
    }
}
function Get-Download($Url, $File) {
    Invoke-WebRequest -UseBasicParsing -Uri $Url -OutFile $File -TimeoutSec 300
}
function Find-Adb {
    $cmd = Get-Command adb.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cmd) { return $cmd.Source }
    $cache = Join-Path $env:LOCALAPPDATA 'BudOS'
    foreach ($sdk in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk", $cache)) {
        if ($sdk -and (Test-Path -LiteralPath "$sdk\platform-tools\adb.exe" -PathType Leaf)) {
            return "$sdk\platform-tools\adb.exe"
        }
    }
    Write-Host '未找到 ADB，正在下载 Google 官方 Platform-Tools…'
    $zip = Join-Path $temp 'tools.zip'
    Get-Download 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip' $zip
    Expand-Archive -LiteralPath $zip -DestinationPath $cache -Force
    return "$cache\platform-tools\adb.exe"
}
function Invoke-Bridge {
    $output = & $adb @args
    if ($LASTEXITCODE -ne 0) { throw "ADB 操作失败 $args $output" }
    return ($output -join "`n").Trim()
}
function Invoke-Device { Invoke-Bridge -s $serial shell @args }
function Test-Package($Package) {
    return ((Invoke-Device pm list packages --user 0 $Package) -split "`n" -contains "package:$Package")
}
function Open-Launcher($Package) {
    $info = Invoke-Device am start -W --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME -p $Package
    if ($info -notmatch '(?m)^Status: ok\s*$') { throw "无法打开 $Package。$info" }
}
function Remove-Preload($Package) {
    Write-Host "正在为用户 0 卸载 $Package…"
    try {
        $result = Invoke-Device pm uninstall --user 0 $Package
        if (($result -split "`n") -contains 'Success') { return $true }
        Write-Warning "$Package 卸载失败 $result"
    } catch { Write-Warning "$_" }
    return $false
}
function Test-OtherKeyboard {
    $current = Invoke-Device settings get secure default_input_method
    return ($current -like '*/*' -and $current -notlike "$keyboard/*" -and
        ((Invoke-Device ime list -s) -split "`n" -contains $current))
}
function Start-Installer {
    if (!$Channel) { $Channel = 'release' }
    if ($Channel -cnotin @('release','test')) { throw '用法 install.ps1 [release|test]' }
    Write-Host '芽芽 BudOS 安装助手' -ForegroundColor Green
    Write-Host "[1/7] 请选择设备类型（安装渠道 $Channel）"
    Write-Host '  1  创维 D10 / D10 Pro'
    Write-Host '  2  通用 Android 手机或平板（仅正式版，不改桌面、应用和音量）'
    switch (Read-Host '请输入 1 或 2') {
        '1' {
            $device = 'd10'
            $suffix = '_d10'
            $apk = if ($Channel -eq 'test') { 'd_d10.apk' } else { 'r_d10.apk' }
        }
        '2' {
            if ($Channel -eq 'test') { throw '通用版只有正式渠道，请重新运行正式版安装。' }
            $device = 'generic'
            $suffix = ''
            $apk = 'r.apk'
        }
        default { throw '未选择有效机型。' }
    }
    Write-Host '[2/7] 检查电脑上的 ADB，首次下载可能需要一点时间。'
    $adb = Find-Adb
    $env:ANDROID_SERIAL = $null
    Invoke-Bridge version | Out-Null
    Write-Host "使用 $adb。仅连接一台设备，保持解锁并允许 USB 调试。"
    Invoke-Bridge start-server | Out-Null
    for ($i = 0; $i -lt 60; $i++) {
        $usb = @(& $adb devices -l | Where-Object { $_ -match '^\S+\s+\S+.*\busb:' })
        if ($usb.Count -gt 1) { throw '请只连接一台 USB 设备。' }
        try { $state = & $adb -d get-state 2>$null } catch { $state = $null }
        if ($LASTEXITCODE -eq 0 -and $state -eq 'device') { break }
        if ($i -eq 0) { Write-Host '等待授权，请在设备上点允许。' }
        Start-Sleep -Seconds 1
    }
    if ($i -eq 60) { throw '找不到唯一的已授权设备，请检查数据线、驱动和 USB 调试。' }
    $serial = Invoke-Bridge -d get-serialno
    if (!$serial -or $serial -eq 'unknown') { throw '无法识别设备。' }
    $props = Invoke-Device getprop
    $props -split "`n" | Where-Object { $_ -match '^\[ro\.product\.(model|device|board)\]' } | Write-Host
    if ($device -eq 'd10' -and $props -notmatch '(?m)^\[ro\.(product\.(board|device|model|name)|build\.product)\]: \[([^\]]*s20_tb_d1_cw[^\]]*|D10([ _-]?Pro)?)\]') {
        if ((Read-Host '仅确认是创维 D10 或 D10 Pro 时输入 D10 继续') -cne 'D10') { throw '未确认设备。' }
    }

    $base = 'https://cdn.appsvc.net/apk/bud-os'
    $manifest = Join-Path $temp 'version.json'
    $file = Join-Path $temp $apk
    Write-Host "获取最新 $device $Channel 清单，校验文件大小和 SHA-256。"
    Get-Download "$base/$Channel$suffix.json?t=$([DateTime]::UtcNow.Ticks)" $manifest
    $m = Get-Content -Raw -Encoding UTF8 -LiteralPath $manifest | ConvertFrom-Json
    if ($m.device -cne $device -or $m.package -cne 'net.appsvc.bud' -or $m.channel -cne $Channel -or
        $m.available -isnot [bool] -or !$m.available -or $m.versionName -notmatch '^[0-9A-Za-z.-]+$' -or
        $m.sha256 -cnotmatch '^[a-f0-9]{64}$' -or $m.size -notmatch '^[1-9][0-9]{0,8}$' -or
        [long]$m.size -gt 100663296) { throw '版本信息无效或渠道不匹配。' }
    Get-Download "$base/${apk}?v=$($m.sha256)" $file
    if ((Get-Item -LiteralPath $file).Length -ne [long]$m.size -or
        (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ne $m.sha256) { throw '安装包校验失败，未安装。' }
    if ((Invoke-Bridge -d get-serialno) -ne $serial) { throw '连接的设备已改变。' }
    Write-Host "✓ 芽芽 $($m.versionName) 校验通过。" -ForegroundColor Green
    $kiss = 'fr.neamar.kiss'
    $factory = 'com.jxw.launcher'
    $url = 'https://github.com/Neamar/KISS/releases/download/v3.30.3/KISS-v3.30.3.apk'
    $verified = $false
    $factoryState = '保留'
    $homeState = '未更改'
    if ($device -eq 'd10') {
        if ((Invoke-Device am get-current-user) -ne '0') { throw '请切换至设备主用户。' }
        Write-Host "Android $(Invoke-Device getprop ro.build.version.release) · $(Invoke-Device getprop ro.product.cpu.abi)"
        Write-Host '[3/7] 安装备用桌面 KISS（强烈推荐）'
        Write-Host 'KISS 可打开其他应用和系统设置，芽芽异常时也能操作设备。'
        try {
            if (!(Test-Package $kiss) -and (Confirm-Step '安装 KISS 备用桌面吗？' $true)) {
                Write-Host '下载 KISS 3.30.3，请在设备上允许安装。'
                $backup = Join-Path $temp 'kiss.apk'
                Get-Download $url $backup
                Invoke-Bridge -s $serial install -r $backup | Write-Host
            }
            if (Test-Package $kiss) {
                Open-Launcher $kiss
                Write-Host '请完成 KISS 引导，试着打开系统设置并返回 KISS。'
                $verified = Confirm-Step '确认 KISS 可正常使用吗？' $true
            }
        } catch { Write-Warning "KISS 未验证，保留原厂桌面。$_ 手动安装 $url" }

        Write-Host '[4/7] 卸载原厂桌面（推荐）'
        if (!(Test-Package $factory)) {
            $factoryState = '未安装'
            Write-Host '未安装原厂桌面，跳过。'
        } elseif (!$verified) {
            Write-Warning '未验证 KISS，保留原厂桌面，继续安装芽芽。'
        } else {
            Write-Host "原厂桌面可能抢占主页。卸载 $factory 将删除其主用户数据。"
            if (Confirm-Step '已备份，确认卸载原厂桌面吗？') {
                if ((Test-Package $kiss) -and (Remove-Preload $factory)) { $factoryState = '已卸载' }
                else { $factoryState = '未确认'; Write-Warning '未确认卸载成功，继续安装芽芽。' }
            }
        }
        Write-Host '[5/7] 安装芽芽 BudOS'
    } else { Write-Host '通用 Android 仅安装芽芽，跳过桌面、清理和开机音设置。' }

    if (Test-Package 'net.appsvc.bud') { Write-Host '已安装芽芽，将覆盖升级并保留数据。' }
    Write-Host '正在安装芽芽，请在设备上确认安装。不会自动卸载旧版芽芽。'
    try { Invoke-Bridge -s $serial install -r $file | Write-Host }
    catch {
        if ($verified) { Write-Warning '按圆圈键选择 KISS，排查后重新运行本脚本。' }
        throw "安装失败，请检查空间、版本号和签名。$_"
    }
    Write-Host '✓ 芽芽安装成功。' -ForegroundColor Green
    if ($device -eq 'generic') { Write-Host '请从应用列表打开芽芽，使用完毕可关闭 USB 调试。'; return }
    Write-Host '打开芽芽，请检查首页和家长中心能否正常使用。'
    Open-Launcher 'net.appsvc.bud'
    if (!(Confirm-Step '已确认芽芽正常打开，继续可选设置吗？')) { Write-Host '已结束，未执行后续设置。'; return }
    if (Confirm-Step '将芽芽设为默认桌面吗？' $true) {
        $homeState = '待手动确认'
        try {
            Invoke-Device cmd package set-home-activity --user 0 net.appsvc.bud/.Home | Write-Host
            $resolved = Invoke-Device cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME
            if ($resolved -match '(?m)^net\.appsvc\.bud/(net\.appsvc\.bud)?\.Home$') {
                $homeState = '芽芽'
                Write-Host '✓ 已确认默认桌面为芽芽。' -ForegroundColor Green
            }
        } catch { Write-Warning "$_" }
        if ($homeState -ne '芽芽') { Write-Warning '请按圆圈键选择「芽芽 → 始终」，或在系统设置中选择默认桌面。' }
    }
    Write-Host '[6/7] 清理预装应用（可选），输入法单独确认。'
    if ((Invoke-Device am get-current-user) -ne '0') { throw '请切换至设备主用户。' }
    $extras = @(
        'com.jxw.bdwp','com.jxw.bes.fenci','com.jxw.download','com.jxw.gpmemorycard',
        'com.jxw.hzxx','com.jxw.jpkc','com.jxw.kdxxj.music','com.jxw.kdxxjxueqing',
        'com.jxw.ksb','com.jxw.pyxx','com.jxw.qwdh','com.jxw.scb','com.jxw.tbfd',
        'com.jxw.tbjc','com.jxw.yyts','com.jxw.zctx','com.jxw.zncd',
        'com.hongyao.hyupdater','com.ximalayaos.wearkid'
    )
    $removed = 0
    $packs = (Invoke-Device pm list packages --user 0) -split "`n"
    $targets = @($extras | Where-Object { $packs -contains "package:$_" })
    if ($targets.Count) {
        $targets | Write-Host
        Write-Warning '将删除以上应用及其主用户数据，可能影响原厂课程、下载和系统更新。请先备份。'
        if (Confirm-Step "确认卸载以上 $($targets.Count) 个应用吗？") {
            foreach ($pkg in $targets) { if (Remove-Preload $pkg) { $removed++ } }
        }
    } else { Write-Host '未发现清单中的其他预装应用。' }
    $keyboard = 'jp.co.omronsoft.openwnn'
    if (Test-Package $keyboard) {
        if (Test-OtherKeyboard) {
            if (Confirm-Step "已试用其他默认输入法并确认能打字，卸载 $keyboard 及其数据吗？") {
                if ((Test-OtherKeyboard) -and (Remove-Preload $keyboard)) { $removed++ }
            }
        } else { Write-Host "未确认其他默认输入法可用，保留 $keyboard。" }
    }

    Write-Host '[7/7] 关闭开机音乐（推荐），不改变系统、铃声或媒体音量。'
    $sound = '未更改'
    if (Confirm-Step '尝试关闭开机音乐吗？' $true) {
        $sound = '已写入，重启后验证'
        foreach ($scope in 'system','global','persist.sys.boot.sound') {
            try {
                if ($scope -eq 'persist.sys.boot.sound') {
                    Invoke-Device setprop $scope 0 | Out-Null
                    $value = Invoke-Device getprop $scope
                } else {
                    Invoke-Device settings put $scope boot_sound_enabled 0 | Out-Null
                    $value = Invoke-Device settings get $scope boot_sound_enabled
                }
                if ($value -ne '0') { throw '请检查固件是否允许修改。' }
                Write-Host "✓ $scope 已回读为 0。" -ForegroundColor Green
            } catch { $sound = '部分或全部未确认'; Write-Warning "$scope 写入或回读失败。$_" }
        }
        Write-Host '固件可能忽略这些开关，请下次重启时确认效果。脚本不会自动重启。'
    }
    $kissState = if ($verified) { '已验证' } else { '未验证' }
    Write-Host "✓ 安装完成 · 芽芽 $($m.versionName)" -ForegroundColor Green
    Write-Host "默认桌面 $homeState · KISS $kissState · 原厂桌面 $factoryState"
    Write-Host "其他预装应用已卸载 $removed 个 · 开机音乐 $sound"
    Write-Host '使用帮助 https://github.com/tiancheng91/bud-os'
    Write-Host '可以拔掉数据线，关闭 USB 调试。'
}

$temp = Join-Path ([IO.Path]::GetTempPath()) ("budos-" + [guid]::NewGuid())
try {
    New-Item -ItemType Directory -Path $temp | Out-Null
    Start-Installer
    exit 0
} catch {
    Write-Host "安装中止：$_" -ForegroundColor Red
    exit 1
} finally {
    Remove-Item -LiteralPath $temp -Recurse -Force -ErrorAction SilentlyContinue
}
