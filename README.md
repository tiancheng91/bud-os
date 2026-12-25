# 芽芽 BudOS

🌱 芽芽 BudOS，让闲置的安卓学习机、手机和平板变成儿童故事机。支持离线听儿歌、亲子互动和家长管理。

基于 Kotlin 原生 Views 和 Go Fantasy 的轻量 Android 桌面。包名为 `net.appsvc.bud`，可直接作为普通应用打开。运行不依赖电脑、私有服务器或 API Key。首次构建需要下载依赖。

**0.9 实机测试版**。本地播放、收藏、推荐和故事互动无需联网。在线语音默认关闭。点右上角的小锁，展开后再点一次进入家长中心。

## 手绘主题

<img src="android/res/mipmap-xxxhdpi/bud.png" width="96" alt="芽芽 App 图标">

[插图、图标与导出方式](artwork/) · [原生界面截图](#模拟器界面)

## 设备与构建版本

| 构建命令 | 输出 | 设备配置 |
| --- | --- | --- |
| `make apk` | out/BudOS-0.9-debug.apk | 通用版支持 ARMv7 和 ARM64，显示系统栏，按屏幕安全区域排版 |
| `make apk DEVICE=d10` | out/BudOS-0.9-d10-debug.apk | 创维 D10 候选配置，仅 ARMv7，竖屏全屏、麦克风及按键覆盖，待真机确认 |

64 位 ARM 设备请选择通用版。通用 APK 包含 `arm64-v8a` 与 `armeabi-v7a` 两套 Go、ONNX Runtime 和 sherpa-onnx JNI 库。CI 校验 ELF 架构和 ARM64 加载段的 16 KB 对齐。当前运行测试使用 ARMv7 模拟器，ARM64 和 16 KB 页设备仍需实测。

设备差异集中在 [devices](devices/)。从 generic.json 继承，构建时合并指定的 JSON 文件并校验，应用不猜测机型。两个版本共用包名。GitHub Actions 分别构建，产物含调试 APK、Agent AAR 和校验和，不需要 AI 密钥。每次运行单独生成调试签名。

## 语音与隐私

- 在「语音与对话」保存 DeepSeek 密钥，打开「允许在线对话」和「本地语音唤醒」，授予录音权限。说“你好芽芽”，或切到「自己选」后点芽芽。唤醒后有效整句发送至 DeepSeek 识别，Flash 负责对话，默认海星朗读。开启[MiniMax 朗读](config/deepseek-minimax.yaml)前需另存国内站密钥，音色为「温暖少女」。更换密钥后需再次授权。开启后可能产生费用。
- Agent 只集成 Fantasy。[芽芽的性格](agent/providers/bud.txt)固定在系统提示词中，Mock 以固定回复验证协议，不能用来评估真实语气。PicoClaw 只在独立实验中编译，详见[框架对比与实测](docs/agent-comparison.md)。
- 成功问答只在内存中按整轮追加。长对话可在后台摘要，`background_summary` 默认关闭，Mock 示例开启。直接命中的本地指令和失败请求不写入对话。取消仅结束当前轮，关麦、休眠、引擎关闭或成功更新配置清空上下文。SQLite 保留曲库、收藏和收听记录，尚无跨会话的儿童偏好档案。
- 默认关麦。开启后单线程监听“你好芽芽”。首页绿色呼吸点表示等待唤醒，灰点旁会显示关麦、按键唤醒或休眠等状态。减少动效时保留静态颜色和文字。待机时不运行 VAD 推理，不连接 ASR。唤醒后暂停外放，使用 TEN VAD 检测整句。直接说“你好芽芽，播放儿歌”即可。只说唤醒词，约 1 秒未接话则本机播放一次“我在”，在线对话已开启时再等待 8 秒。未授权在线服务时也能听到本地应答，语音不上传。按键和追问不重复应答。设备支持时尝试启用系统回声消除与降噪。人声歌曲仍可能误触发，可开启“防误唤醒 · 播放时仅按键”。该选项会跳过播放中的关键词检测，录音器仍在运行。
- 密钥由本机 Android Keystore 加密保存。设备不支持时操作失败，不转为明文。调试包只在可信设备上使用，建议单独设置低额度测试密钥，测试后清除。不要把凭据放进 YAML、APK 或仓库。

## 试用

1. 先确认设备 API ≥ 23 且支持所选版本的 ABI。可用 `scripts/probe.sh` 只读检查。不需要把应用设为默认桌面。按普通应用启动即可。
2. 首页右上角点锁图标，3.5 秒内再点一次，或按住芽芽 3 秒。首次设置 4–8 位家长 PIN，输入两遍，每次点右下角对勾。以后再次进入需要验证。连续输错 5 次暂停 60 秒。离开应用、主动锁定或家长页面闲置 60 秒即重新上锁。从家长中心打开系统配网、权限确认或目录选择，在 60 秒内正常返回可继续操作。临时传歌页最长 5 分钟。
3. 「曲库管理」可授权总目录，也可分别选择分类文件夹。建议 USB 拷入共享存储 Music/芽芽 目录。一级目录儿歌、音乐、故事用于分类，直接放的文件归音乐。更深层的目录可按专辑或喜好命名。切换成总目录会重建索引。Wi-Fi 设置跳到系统配网，传歌入口在曲库管理。固件裁剪可能影响目录选择和系统设置。
4. 「首页与动效」可切换宝宝听和自己选。默认宝宝听，点继续听播放上次的内容，点标题打开播放器。自己选提供三张插图和迷你播放器。两种模式共用曲库和收藏。播放器支持拖动、单曲循环、查看队列。故事保存进度，默认不提问，播完末集自动停播。

   默认关麦。需要时在「语音与对话」中开启本地唤醒并授予录音权限，主动开启「熄屏后唤醒」或关闭它以省电。30 秒无操作时儿童首页或播放页降低窗口亮度并显示黑色遮罩，可点一下恢复，播放器点「暗屏听」立即执行。**真正熄屏由 Android 控制**，建议在「播放与休眠」打开系统显示设置调整为 30 秒。默认 15 分钟无操作或有效互动停播关麦，家长可调 1–120 分钟。休眠后无法通过语音唤醒，点屏或按键恢复。自动换歌不会延长时限。
5. 若将来手动选择芽芽为默认桌面，可在家长设置的系统默认桌面入口选择原来的桌面。不要禁用系统桌面。调试签名仅供本轮开发，生产环境不要使用。

## 曲库与故事

- USB 拷贝后由家长执行“重扫曲库”。无线传输需要可写总目录。在家长设置中打开“Wi-Fi 传歌”，在同一 Wi-Fi 的电脑浏览器打开设备显示的完整网址，输入 4 位临时连接码（保留开头的 0）。明文 HTTP，勿对公网开放。限时 5 分钟，离开页面即关闭，累积 5 次错码关闭。网页支持查看、搜索曲库，拖入多个音频或文件夹，也可以使用文件和目录选择器。点击「开始上传」后按队列逐个写入，显示当前文件和整批进度，可取消、继续和单独重试失败项。不能下载、删改或覆盖。支持 MP3、M4A、WAV、FLAC、OGG，单文件不超过 128 MiB。文件夹最多 8 层，按专辑保留子目录。拖入的顶层目录名为「儿歌」「音乐」「故事」时自动识别分类，其余使用添加时选中的分类。最后一个文件后约 8 秒或关闭时合并重扫。首次 PIN 由家长本人设置，调试包不具备系统级家长控制能力，应用外 USB 权限由固件决定。
- 曲库右上角搜索按钮支持空格组合筛选，如“英文 舒缓”。在播放器点心形收藏，首页可查看“我喜欢”或点“猜你喜欢”。在「自己选」首页点芽芽，再点“文字点歌”可试“播放专辑春天”“放点我喜欢的儿歌”“放点舒缓的英文儿歌”“猜你喜欢”。管理、授权及修改标签均需要 PIN，孩子可自主播放和收藏。
- 家长可开启故事互动，默认关闭。故事自然结束后播放一句亲子邀请，播完等 8 秒。可按屏幕回应、直接切下一集或暂停。已授权且正在录音时，持续出声也可触发一次固定回应，环境音也可能触发。未回应直接续播，末集停播。手动切歌不触发提问。不会为此自动开麦、亮屏或续时。家长可在修正当前曲目标签中为故事选题或重置。
- 详情见 [曲库说明](docs/catalog.md)、[电量对照测量](docs/power.md)、[接口契约](docs/contracts.md) 和 [验证报告](docs/validation.md)。

## 构建环境

本次在 Linux x86_64 上使用 Go 1.27.5、JDK 21、Kotlin CLI 2.2.21、Android Platform 35、Build Tools 36.1.0、NDK 27.2.12479018、platform-tools。需要 Bash、make、curl、tar、bzip2、zip、unzip、shasum、Python 3、C 编译器。Go 模块校验和及 gomobile、gobind 的 tool 版本锁在 agent/go.mod 和 go.sum。建议使用完整 JDK，并让 kotlinc 来自同一版本解压目录。构建直接用 Android SDK 命令行工具。

```bash
# 从项目根目录运行。根据本机工具位置设置以下变量。
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
export JAVA_HOME="/path/to/jdk-21"
export KOTLIN_HOME="/path/to/kotlinc"
export PATH="$JAVA_HOME/bin:$KOTLIN_HOME/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$(go env GOPATH)/bin:$PATH"
sdkmanager 'platform-tools' 'platforms;android-35' 'build-tools;36.1.0' 'ndk;27.2.12479018'
go version
make all
```

- 可选网页测试 `python3 tests/transfer_browser.py`。需要 Python Playwright 和 Chromium，可用 `CHROMIUM_BIN` 指定程序路径。使用本地回环端口和临时文件存储，不访问真实设备。
- `make test` 验证 Go 依赖，运行 vet、race、协议、Python SQLite 迁移和 Kotlin 时钟、曲库、搜索、推荐测试。
- `make bind` 生成 out/empty.aar 及 android/libs/agent.aar。空桥只含 ARMv7，Agent 按 DEVICE 选择 ABI，最低 API 23。核心为 Fantasy 和 providers/openaicompat。
- `make prepare` 下载校验 sherpa-onnx 1.12.23 、TEN VAD 和中文唤醒模型，选取 chunk-8 的 INT8 encoder、joiner 与 FP32 decoder。已附生成好的关键词和原文。若需复核，在 Python 虚拟环境安装 sherpa-onnx==1.12.39、pypinyin==0.56.0、sentencepiece==0.2.3、click 后执行 `REGEN=1 make prepare`。此处 Python 仅用于词元转换。
- `make apk` 按上表输出调试包 并验证签名。out/debug.jks 在本地生成，签名不同的本地重建包无法覆盖安装此次提供的 APK。构建不会安装到设备。
- `make jvm` 在 Linux 主机复核 Kotlin 通过生成的 Java 类调用 Go。临时构建替换 Android 日志和 JNI 类型适配，不修改 AAR。主机需安装 gcc，JDK 需有 include/linux。

## 模拟器测试

只在新建的可丢弃 ARMv7 AVD 上运行以下五项。不要对实际设备执行。脚本检查序列号和 ro.kernel.qemu。前四项在模拟器临时目录运行独立的 Android Runtime 测试。第五项会向模拟器安装 Debug APK 和测试包，在应用私有目录生成并清除静音样本，保留截图、进度和调试记录。不会设置默认桌面。

```bash
export ANDROID_SERIAL=emulator-5560
scripts/load-test.sh
scripts/art.sh
scripts/kws-test.sh
scripts/vad-compare.sh
scripts/player-test.sh
```

本次镜像 android-24/default/armeabi-v7a r7，240 × 320，120 dpi。使用单核软件模拟、SwiftShader、禁用 Vulkan。首次冷启动要等待 `adb shell getprop sys.boot_completed` 返回 1。主机没有 KVM。脚本不包含镜像或 SDK。

## 源码入口

| 目录 | 用途 |
| --- | --- |
| agent/mobile | gomobile 窄接口，单轮生命周期、回执和队列 |
| agent/dialog | 流式文本接口、短期上下文与异步摘要 |
| agent/providers | 整句、2pass、PCM 合成、Fantasy 与 SSE 夹具 |
| agent/config、config | 本地配置、配对引用、远程选择与安全测试 |
| agent/tools、agent/mcp | 中文指令和可执行动作白名单，进程内工具注册 |
| agent/tagging | 批量打标、独立提示词、故事问题库和校验 |
| agent/transfer | 仅家长开启的临时 Wi-Fi 网页和上传接口 |
| [android/src/net/appsvc/bud](android/src/net/appsvc/bud) | Android 系统入口和下列功能子包 |
| tests、scripts | 时钟、JNI、ARMv7、播放器测试和设备只读探测 |
| docs | 技术验证报告、契约和脱敏测试结果 |

APK 只内置 deepseek.yaml 和 deepseek-minimax.yaml 两份无密钥的语音配置。不要把 secrets.yaml、密钥、原始录音、调试签名或儿童文本放入版本控制。见 docs/contracts.md 和 docs/validation.md。

### Android 源码

保留一个 Kotlin 编译单元。根包的 `Home` 管理页面与系统生命周期，`Session` 是前台服务，协调媒体播放、录音与 Agent 回调。两者的组件名保持稳定。

| 子包 | 职责 |
| --- | --- |
| `ui/child` | 宝宝听、自己选、曲库、播放和对话页面 |
| `ui/parent` | 密码界面、家长设置和管理入口 |
| `ui` | 两套界面共享的屏幕尺寸与布局规则 |
| `catalog` | 歌曲、目录扫描、SQLite、标签、匹配、推荐和点歌 |
| `playback` | 休眠计时、打断恢复和故事互动 |
| `voice` | 录音、唤醒和语音活动检测 |
| `parent` | 本机密钥管理和临时 Wi-Fi 传歌 |
| `device` | 读取构建期合并的设备配置。机型参数维护在仓库根目录的 `devices/` |

新增搜索与推荐规则时，优先放进 `catalog` 下的纯 Kotlin 文件，避免依赖 Activity 或播放器。运行 `make test` 可独立验证曲库、计时和布局规则。涉及系统权限、Keystore、播放器或页面跳转的改动还需跑模拟器测试。

## 模拟器界面

以下图像由 ARMv7 模拟器上的测试程序绘制。小屏尺寸为 240 × 320，示例曲名对应静音测试文件，故事互动仅在家长开启后显示。

![宝宝听](docs/screens/desktop.png) ![自己选](docs/screens/choose.png) ![曲库](docs/screens/library.png) ![播放](docs/screens/player.png)

![设置家长密码](docs/screens/pin.png) ![家长中心](docs/screens/parents.png) ![互动](docs/screens/story.png)

测试另将同一个「自己选」页面按 360 × 740 和 742 × 396 两种可用尺寸重新布局，检查竖屏与横屏。

<img src="docs/screens/phone.png" width="216" alt="手机竖屏"> <img src="docs/screens/wide.png" width="520" alt="横屏">
