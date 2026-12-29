# 芽芽 BudOS

把 D10 变成孩子的音乐播放器、故事机和语音伙伴。装好就能当普通应用用，也可设为默认桌面。无需刷机或 Root，播放本地音频无需 AI 密钥。

**[下载手机通用版](https://cdn.appsvc.net/apk/bud-os/r.apk)** · [GitHub 正式版本](https://github.com/tiancheng91/bud-os/releases/latest)

手机通用版支持 ARMv7 和 ARM64。1.1.7 之前的手机用户请先手动安装一次通用版，此后可在「家长中心 → 版本更新」检查正式版。D10 请使用下方专用包。两者共用包名，手动安装前请核对机型。

## 安装到 D10

**[下载正式版 r_d10.apk](https://cdn.appsvc.net/apk/bud-os/r_d10.apk)** · [查看界面](#界面预览) · [首次使用](#首次使用) · [常见问题](#常见问题)

本指南按 D10 1.1.7 编写。这台 D10 原厂系统上没找到能直接下载 APK 的内置浏览器。**首次安装推荐在电脑上一键安装**，脚本会下载正式版。没有合适的数据线时可用[蓝牙传包](#蓝牙传包)，速度较慢。

### 1. 打开原生设置，启用 USB 调试

> 仅在自己拥有或获授权的设备上操作。以下点击顺序和设置口令仅在 JXW D10、Android 8.1、固件 `TB-D1B-CW-F18-E2000-LXWB-MC-V2.0-20240129` 上实测。其他批次请先核对版本，入口不同请咨询厂商。

1. 在 D10 自带的设置里打开 **关于本机**。连续点 **SN 号 3 次**，紧接着点 **版本号 1 次**。
2. 弹出验证框后输入 `jxw@2024` 并确认。进入 Android 原生设置后，前两步就完成了。
3. **仅有线 ADB 安装需要以下两步**，使用蓝牙可跳到[蓝牙传包](#蓝牙传包)。在原生 **设置 → 系统 → 关于设备** 中，连续点 **版本号 7 次**，直到提示已进入开发者模式。
4. 返回 **系统 → 开发者选项**，打开总开关和 **USB 调试**，确认提示。等接上电脑后，还要在 D10 上允许这台电脑调试。

### 2. 用数据线一键安装

用 **USB-A 转 Type-C 数据线** 连接电脑，只接一台 D10。Mac 可用带 USB-A 口的扩展坞，部分 D10 用双头 USB-C 线无法连接。

**macOS / Linux** 打开终端，复制下面一行运行。保持 D10 解锁，弹出「允许 USB 调试」时点允许。

```sh
curl -fsSL https://raw.githubusercontent.com/tiancheng91/bud-os/v1.x/install.sh -o install.sh && bash install.sh
```

[安装脚本](install.sh) 优先使用本机 ADB，找不到时自动下载 [Google 官方 Platform-Tools](https://developer.android.com/tools/releases/platform-tools) 到 `~/.cache/budos`。脚本从 CDN 获取最新正式版，核对文件大小和 SHA-256 后覆盖安装。看到「安装成功」即可打开芽芽，之后可以关闭 USB 调试。

<details>
<summary>测试版、系统要求和 Windows 手动安装</summary>

- 已下载脚本时，运行 `bash install.sh test` 安装测试版，运行 `bash install.sh` 安装正式版。切换渠道需注意[版本号](#手动更新)。
- 使用 macOS 12+ 或 Linux（需要 curl、unzip、Python 3 或 jq）。非 x86_64 的 Linux 电脑请提前安装 adb。
- Windows 请下载并解压 [Platform-Tools](https://developer.android.com/tools/releases/platform-tools)，把 [r_d10.apk](https://cdn.appsvc.net/apk/bud-os/r_d10.apk) 放在 `adb.exe` 旁。在该目录打开 PowerShell，先执行第一行并在 D10 确认授权，设备状态为 `device` 后再执行第二行。

```powershell
.\adb.exe devices -l
.\adb.exe install -r r_d10.apk
```

</details>

### 手动下载

| 渠道 | 最新安装包 |
| --- | --- |
| 正式版（日常使用） | [https://cdn.appsvc.net/apk/bud-os/r_d10.apk](https://cdn.appsvc.net/apk/bud-os/r_d10.apk) |
| 测试版（体验新功能） | [https://cdn.appsvc.net/apk/bud-os/d_d10.apk](https://cdn.appsvc.net/apk/bud-os/d_d10.apk) |

### 蓝牙传包

先在电脑上下载上方的正式版 `r_d10.apk`，再通过蓝牙发送。**传输较慢，无需打开 USB 调试**。以下流程在 Mac 与 D10 上实测。

1. 在 D10 原生「设置 → 蓝牙」中打开蓝牙，与电脑配对。传输时让 D10 停留在蓝牙页面并保持亮屏。
2. 在电脑上复制一份 `r_d10.apk`，把副本改名为 `r_d10.txt`，避免蓝牙拒收 APK。只改扩展名，保留原文件内容。
3. Mac 打开「蓝牙共享」，用「蓝牙文件交换」选择 `r_d10.txt`，发送到已配对的 D10。在 D10 上确认接收，等待传输完成。
4. 在 D10 上从原生 **设置 → 存储 → 文件** 进入 `bluetooth` 文件夹，把 `r_d10.txt` 改回 `r_d10.apk`。确认文件名末尾没有多余的 `.txt`。
5. 点开 `r_d10.apk` 安装。若提示需要授权，临时允许当前文件管理器安装未知应用，装好后关闭授权。

之后可直接在芽芽「家长中心 → 版本更新」手动检查更新，无需每次都用蓝牙传包。

## 界面预览

[![芽芽 D10 的自己选首页、正在播放、黑屏听音和家长中心](docs/design/screens/d10-1.1.6.svg)](docs/design/screens/d10-1.1.6.svg)

按 1.1.6 正式版的 480 × 800 布局绘制，点击可放大。曲目、时间和电量为示例。黑屏听音展示的是唤醒时的一帧。

## 首次使用

### 先设置家长密码

首页默认显示「自己选」。点右上角的锁，**3.5 秒内再点一次**，也可以长按芽芽 3 秒。首次进入时自设 **4–8 位数字 PIN**，输入两遍，每次点右下角的对勾。这个 PIN 由家长自己设置，与上面的设备口令分开使用。

如果第一次打开看到芽芽在睡觉，点画面上的「家长中心」。默认可用时间为 **07:00–20:00**，可在「可用时间与内容」调整。关闭某个内容类别后，孩子的页面会隐藏对应入口。

### 放入第一首儿歌

1. 在设备共享存储中建好 `Music/芽芽`，进入「家长中心 → 曲库管理 → 授权芽芽总目录」，选中这个文件夹并允许读写。
2. 用 USB 拷贝音频，或点「曲库管理 → Wi-Fi 传歌」。手机或电脑连同一 Wi-Fi，打开 D10 显示的网址，输入 **4 位传歌码**，选择分类上传。
3. 回到「曲库管理」点「重扫曲库」，再回首页点「儿歌」试听。

| 文件放在哪里 | 孩子从哪里找 |
| --- | --- |
| `Music/芽芽/儿歌/` | 儿歌 |
| `Music/芽芽/音乐/` 或总目录下直接存放 | 音乐 |
| `Music/芽芽/故事/` | 故事，可接着上次的进度听 |

### 用声音操作

允许麦克风权限后，说 **“你好芽芽”** 或单按正面 **A 键**，听到“我在”后再说“播放儿歌”“换一首”或“暂停”。在首页和播放页唤醒时，语音状态会在当前页显示。

需要在线聊天时，进入「家长中心 → AI 语音与对话 → DeepSeek 密钥 → Wi-Fi 配置密钥」。此功能无需先授权曲库。

1. 在可信的家庭 Wi-Fi 下，用手机扫描 D10 上的二维码，或在电脑浏览器打开设备显示的地址。
2. 输入 **6 位配对码**，在手机或电脑上粘贴密钥并提交。
3. 对照两边的核对码，一致后在 D10 确认。配置成功后服务自动关闭。

在线请求可能产生费用。在「AI 用量与费用」查看每日统计。开启问答明细时，问答以明文保存在本机 SQLite，保留 30 天，不记录系统提示词。请勿公开密钥、配对码或孩子的问答记录。

## 日常使用

| 想做什么 | 怎么操作 |
| --- | --- |
| 换成更简单的首页 | 「家长中心 → 首页与动效」选择「宝宝听」，也可调整听音动画 |
| 听歌时少看屏幕 | 播放页点「暗屏听」，或等默认 30 秒无操作后自动进入黑屏听音 |
| 黑屏听音时说话 | 动画开启时单按 A 键或说“你好芽芽”，动画会随聆听、思考和说话变化 |
| 回到之前的页面 | 屏幕还亮时，单点恢复亮度，双击屏幕或连按两次 A 键恢复内容。系统已熄屏时先按电源键亮屏 |
| 亲子一起学 | 在「启蒙与成长」设置阶段，使用「陪我学」。活动覆盖 0–6 岁和入学衔接，首次使用时联网下载整套课程语音，约 3.7 MiB，下载后可离线播放 |
| 查看每天听了多久 | 在「使用时长」查看每日时长、时间分布和音乐、儿歌播放统计 |
| 设为桌面后找系统入口 | 从「家长中心 → 系统设置」打开系统设置或应用列表。访问文件优先走「存储 → 文件」 |

### 黑屏听音和休眠有什么区别

- **黑屏听音**期间仍可播放和监听唤醒词。连续空闲 10 秒后动画停止，亮度降至最低。唤醒后恢复动画，交谈结束重新计时。实际熄屏时间由 Android 系统控制。
- **自动休眠**从最后一次有效互动计时，默认待机 5 分钟，播放或上课时 15 分钟。播放进度和自动切歌不会续时。休眠时停止播放并关麦，此时喊唤醒词没有回应。
- 想连续听更久，在「家长中心 → 唤醒与休眠」调整。升级前已选的固定时长会保留。

## 更新与常见问题

### 手动更新

进入「家长中心 → 版本更新」，点「检查更新」，查看更新说明，再确认下载安装。手机只检查[通用版正式渠道](https://cdn.appsvc.net/apk/bud-os/release.json)，D10 可选择正式版或测试版。只在手动检查时获取更新。

旧 D10 正式版用户先升级到 1.1.7，之后自动使用新目录。旧测试版用户可先切到正式渠道完成迁移。

两个渠道共用包名和签名，能否覆盖安装取决于内部版本号 `versionCode`。例如正式版 1.1.6 为 44，测试版 1.1.6-test.41 为 43，已装正式版要等测试版超过 44 才能通过更新切过去。可查看[正式版清单](https://cdn.appsvc.net/apk/bud-os/release_d10.json)和[测试版清单](https://cdn.appsvc.net/apk/bud-os/test_d10.json)中的版本、更新说明及 SHA-256。

> 从 test.35 或更早版本升级会清空旧问答明细。卸载应用也会删除应用私有数据，遇到更新失败请先核对版本和签名。

### 常见问题

| 现象 | 处理方法 |
| --- | --- |
| ADB 列表为空 | 检查是否能充电，换 USB-A 转 Type-C 数据线和电脑端口，确认 USB 调试已开启 |
| 显示 `unauthorized` | 保持 D10 解锁，重新插线，在设备上确认调试授权 |
| 提示 `VERSION_DOWNGRADE` 或 `UPDATE_INCOMPATIBLE` | 前者检查版本号，后者检查签名。优先使用同一来源的更新包 |
| 直接打开文件管理器或蓝牙接收目录时闪退 | 从原生「设置 → 存储 → 文件」进入 `bluetooth` 文件夹，或改用有线 ADB 安装 |
| Wi-Fi 传歌无法启动 | 先授权可写的芽芽总目录。只授权单个分类目录时，重新选择总目录 |
| 听不到唤醒回应 | 检查使用时段、是否已休眠、麦克风权限和「AI 语音与对话」里的本地语音唤醒开关 |

## 设计与开发

本页介绍芽芽 1.1.7。后续开发见 [v1.x 分支](https://github.com/tiancheng91/bud-os/tree/v1.x)。

- [版本记录](https://github.com/tiancheng91/bud-os/blob/v1.x/CHANGELOG.md) · [设备实测与排障](https://github.com/tiancheng91/bud-os/blob/v1.x/docs/d10-setup.md) · [Android ADB 使用说明](https://developer.android.com/tools/adb)
- [设计文档与界面原型](https://github.com/tiancheng91/bud-os/tree/v1.x/docs/design) · [分龄亲子活动](https://github.com/tiancheng91/bud-os/blob/v1.x/docs/design/family-play.md) · [学习设计](https://github.com/tiancheng91/bud-os/blob/v1.x/docs/design/learning.md)
- [本地构建与测试](https://github.com/tiancheng91/bud-os/blob/v1.x/docs/development.md) · [系统架构](https://github.com/tiancheng91/bud-os/blob/v1.x/docs/architecture.md) · [曲库](https://github.com/tiancheng91/bud-os/blob/v1.x/docs/catalog.md) · [提示词设计](https://github.com/tiancheng91/bud-os/blob/v1.x/docs/prompt-design.md) · [语音状态](https://github.com/tiancheng91/bud-os/blob/v1.x/docs/voice-states.md)
