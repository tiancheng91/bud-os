# D10 实机参考｜JXW MT6580M 原生设置、蓝牙安装、ADB 与黑屏排查

**适用范围**　2026-12-28 记录，单台 JXW D10，2024 年 1 月固件。其他批次请先核对主板和完整版本号。下文的「进入设置」仅指打开 Android 原生设置，未涉及解锁 Bootloader、Root 或刷机。

**先按现象选路径**

- 只想安装 APK，USB 暂时不通 → 看第 2 节，蓝牙传输已在本机跑通。
- Mac 看不到设备，插线也不充电 → 看第 3 节，先验证供电、线材和数据连接。
- 芽芽能安装，打开后纯黑且双击无响应 → 看第 4 节，可在没有 ADB 时收集启动日志。

## 1. 识别设备与进入设置

- 主板代号为 `s20_tb_d1_cw`，Android 8.1.0，API 27。固件全名为 `TB-D1B-CW-F18-E2000-LXWB-MC-V2.0-20240129`。
- 本机记录为 MediaTek MT6580M、32 位 ARMv7、Mali-400 MP2。含原生库的应用需要覆盖 `armeabi-v7a`。屏幕日常竖用，底层横向驱动的说法待核实。
- 只在本人拥有或获授权的设备上操作。进入厂商「关于本机」，连续点 SN 号 3 次，再点版本号 1 次。出现验证框后，使用该固件对应的授权口令进入原生设置。
- 在原生「设置 → 系统 → 关于设备」连续点版本号 7 次。返回「开发者选项」打开 USB 调试。首次连接时保持设备解锁，只授权自己信任的电脑。

## 2. 用电脑蓝牙发送 APK 并安装

这台 D10 上没找到能直接下载 APK 的内置浏览器。先在电脑上下载[正式版 r_d10.apk](https://cdn.appsvc.net/apk/bud-os/r_d10.apk)。蓝牙传输较慢，有数据线时优先使用 [README 中的有线 ADB 安装方式](../README.md#安装到-d10)。

1. Mac 与 D10 配对。按本次实测流程，Mac 打开蓝牙共享，D10 停留在「设置 → 蓝牙」并保持亮屏。
2. 仅使用可信来源的安装包。若蓝牙文件交换拒收 APK，可将副本的后缀由 `.apk` 改为 `.txt`，用 Mac「蓝牙文件交换」发送，在 D10 确认接收。更名不改变文件内容。
3. 从原生「设置 → 存储 → 文件」打开文件管理器，进入 `bluetooth` 目录。本机直接打开文件管理器或蓝牙接收目录会闪退，请从上述存储入口进入。
4. 将文件名恢复为 `.apk`，确认没有残留 `.txt`，点开安装。如需授权，只允许本次使用的文件管理器安装未知应用，完成后关闭该项。覆盖安装前核对包名与签名，遇到签名冲突先保留数据。

## 3. Mac 无法识别 ADB

**本机观察**　设置工具显示 `adbd=running`、USB 功能为 `mtp,adb`，但 USB 连接为「否」。使用双头 USB-C 线连接 Mac 时未充电，Mac 端也没有看到设备。前两项只能说明设备侧服务已启动并配置了 ADB 功能，不能证明 USB 数据连接已建立。

**建议按顺序验证**

1. 用带 USB-A 口的扩展坞，或 USB-C 转 USB-A 母口适配器，接一根已确认能传数据的 USB-A 转 USB-C 线。先观察是否充电，再看 Mac「系统信息 → USB」是否新增设备。
2. 如果不充电，换已知正常的端口和线材交叉验证。如果只充电，无 USB 设备记录，优先排查线材的数据能力、转接器和接口接触。
3. Mac 安装 Android SDK Platform-Tools 后运行以下只读检查。若连接多台安卓设备，后续命令使用 `adb -s 序列号 shell …` 指定目标。

```bash
adb devices -l
```

- 列表为空 → 确认 Mac 能枚举 USB 设备，再检查开发者选项与 USB 功能。
- `unauthorized` → 解锁 D10，确认本机弹出的调试授权。
- `offline` → 重新插拔，等待设备就绪后复查。
- `device` → 已建立 ADB 连接，继续核对固件、ABI 与显示参数。

```bash
adb shell getprop ro.build.display.id
adb shell getprop ro.product.cpu.abilist
adb shell wm size
adb shell wm density
```

**待验证**　尚未记录换线后出现 `device` 的结果。仅凭 C-to-C 不充电，无法确认主板缺少 CC 下拉电阻，也无法排除固件限制。保留原始显示参数，排查黑屏时先别改分辨率或密度。

## 4. BudOS 1.1.5 打开后纯黑

**复现现象**　D10 专用包可以安装，打开即纯黑，无中央动画，双击无响应。独立设置工具能显示，只能说明该工具的显示路径可用。BudOS 的黑屏根因仍待确认。

**先区分正常状态**　黑底有微光时，在同一位置快速双击，两次间隔不超过 350 毫秒。默认可用时段为设备本地时间 07:00–20:00，时段外应出现「芽芽睡着啦」和家长中心入口。闲置调暗后先轻点恢复亮度。

**没有 ADB 时**　安装同签名的 D10 启动诊断版，打开「芽芽」，等 10 秒，双击屏幕中部，拍下顶部诊断栏。若仍全黑，从系统应用列表打开「芽芽诊断」，先看「本次」，必要时再看「上次」。诊断页使用独立进程和软件绘制。先保留日志再重开，避免覆盖上一轮记录。

- `01–07` 检查窗口创建、时间策略和布局尺寸。尺寸持续为零时先查布局。
- `08–09` 查看绑定请求及返回值。返回 true 后还需等连接回调。
- `10–26` 记录 Session 初始化、媒体会话、广播监听、时段策略和绑定。若记录停住，保留最后几行和主线程堆栈。
- `30–31` 确认服务连接与休眠、使用限制状态。
- `40–43` 核对页面模式、挂载与绘制。只有进入 `quiet` 页面才会记录 `43`，该标记说明进入绘制方法，不能单独证明画面已显示。

诊断版延迟约 450 毫秒再绑定服务，并保留屏幕亮度。若仅诊断版能显示，需对照启动时序。独立诊断页能显示也不能单独证明 GPU 有故障。

**有 ADB 时**　先执行下列命令，再手动打开应用，复现后按 Ctrl+C 停止。分享前检查日志并遮盖设备标识、私人内容和凭据。

```bash
adb logcat -v time AndroidRuntime:E ActivityManager:I WindowManager:I OpenGLRenderer:W '*:S'
```

**代码对照**　1.1.5 的包名为 `net.appsvc.bud`。D10 构建包含 ARMv7 原生库，使用原生 Android Views。基础清单指定方向为 `unspecified`，打包时 D10 配置覆盖为竖屏并开启沉浸显示。首页依赖 Session 连接和有效布局尺寸，未满足时可能只剩黑色背景。首页不等待麦克风或存储授权。

优先检查服务回调、窗口尺寸和页面模式。再按相同固件、相同数据分别测试取消锁定方向、关闭沉浸模式、改用不透明主题、关闭硬件加速，每轮只改一项。当前 `minSdk=23`、`targetSdk=35`，设备 API 27 本身不足以判断需要降低 targetSdk。

## 5. 复测记录

每次记录固件全名、APK 版本、线材与转接方式、是否充电、USB 是否枚举、ADB 状态、最后日志编号、窗口尺寸、双击后触摸计数和本轮唯一改动。保留原始失败记录，成功后补录相同条件下的对比结果。

[Android 开发者选项](https://developer.android.com/studio/debug/dev-options) · [ADB 使用说明](https://developer.android.com/tools/adb) · [Android Platform-Tools](https://developer.android.com/tools/releases/platform-tools)

**版本依据**　设备操作来自单机实测记录。BudOS 对照版本为 1.1.5，见 [D10 配置](https://github.com/tiancheng91/bud-os/blob/ac7b8d48fa5c0a38fba7ab237ab52e2789e33f74/devices/d10.json)、[构建时方向覆盖](https://github.com/tiancheng91/bud-os/blob/ac7b8d48fa5c0a38fba7ab237ab52e2789e33f74/devices/profile.py)、[入口清单](https://github.com/tiancheng91/bud-os/blob/ac7b8d48fa5c0a38fba7ab237ab52e2789e33f74/android/AndroidManifest.xml)、[首页状态判断](https://github.com/tiancheng91/bud-os/blob/ac7b8d48fa5c0a38fba7ab237ab52e2789e33f74/android/src/net/appsvc/bud/Home.kt) 和 [临时诊断版代码](https://github.com/tiancheng91/bud-os/commit/37cc43bd16cf0854269ed00e68f9851966ec01e1)。诊断入口仅在临时包中提供。

## D10 手动更新

从 1.1.5-test.35 起，在「家长中心 → 版本更新」选择正式版或测试版，点「检查更新」。切换渠道只保存偏好。未点检查时不拉取清单。查看变更后可手动下载，校验通过后点安装，由 Android 安装器确认。首次使用可能需要允许芽芽安装未知应用，返回后再次点安装。退出更新页会取消正在进行的操作。

| 渠道 | 编译开关 | 版本与变更来源 | CDN 清单 | 唯一 APK |
| --- | --- | --- | --- | --- |
| 测试版 | D10_TOUCH_DIAG=1 | devices/d10-update/test.json | apk/bud-os/test_d10.json | apk/bud-os/d_d10.apk |
| 正式版 | D10_TOUCH_DIAG=0 | devices/d10-update/release.json | apk/bud-os/release_d10.json | apk/bud-os/r_d10.apk |

### 发布维护

1. 两个渠道使用同一包名和固定签名。每次发布使用比已发布版本更大的 versionCode，避免在切换渠道时降级。测试版的 versionName 含 `-test`。仓库中的正式版配置是构建预设，不表示已经在 CDN 上发布。
2. 编译 D10 目标，完成签名后核验实际包名、版本、设备配置、签名证书及 SHA-256。构建任务不会自行发布。不要上传临时签名的产物。
3. 以渠道配置中的 versionCode、versionName、changelog 为基础生成清单。补充 `device="d10"`、`package="net.appsvc.bud"`、`channel="test"` 或 `"release"`、`available=true`、`size`（最终 APK 字节数）、`sha256`（64 位小写十六进制）和 `commitId`（实际生成该 APK 的 40 位 Git 提交号）。尚未发布时只提供设备、包名、渠道和 `available=false`。清单用 UTF-8 JSON，最大 64 KiB，APK 上限 96 MiB。
4. 在 CDN 的 apk/ 下先覆盖对应 APK，核验回读内容后再覆盖清单。清单设为 no-store，APK 设为 no-cache。清理对应缓存，确认短地址与带版本参数的地址一致。每个渠道只保留一个包。发布过程中若清单与包暂时不一致，客户端校验失败会终止安装，重新检查即可。

客户端只比较 versionCode 判断升级。sha256 用于下载校验，commitId 用于追溯源码。两条清单 URL 在点击检查时追加毫秒时间戳 t，APK 使用 v=sha256。保留查询参数参与缓存键，避免配置忽略查询参数的强制缓存规则。
