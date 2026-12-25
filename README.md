# 芽芽 BudOS

🌱 芽芽 BudOS，让闲置的安卓学习机、手机和平板变成儿童故事机。支持离线听儿歌、亲子互动和家长管理。

基于 Kotlin 原生 Views 和 Go Fantasy 的轻量 Android 桌面。包名为 `net.appsvc.bud`，可直接作为普通应用打开。运行不依赖电脑、私有服务器或 API Key。首次构建需要下载依赖。

**0.4 是 Mock 调试版。** 本地曲库、收藏、推荐和故事提示可离线使用。点击芽芽演示固定问答，文字点歌可以检索本机曲库。开麦后仅在本地检测唤醒词和语音片段，识别、对话及合成走进程内模拟服务，无法按真实语音点歌。正式云端服务需要网络和家长授权。当前网络权限用于可选的家庭 Wi-Fi 传歌。

## 设备与构建版本

| 构建命令 | 输出 | 设备配置 |
| --- | --- | --- |
| `make apk` | out/BudOS-0.4-debug.apk | 通用版支持 ARMv7 和 ARM64，等比适配屏幕 |
| `make apk DEVICE=d10` | out/BudOS-0.4-d10-debug.apk | 创维 D10 候选配置，仅 ARMv7，竖屏、麦克风及按键覆盖，待真机确认 |

设备差异集中在 [devices](devices/)。从 generic.json 继承，构建时合并指定的 JSON 文件并校验，应用不猜测机型。两个版本共用包名。GitHub Actions 分别构建，产物含调试 APK、Agent AAR 和校验和，不需要 AI 密钥。每次运行单独生成调试签名。

## 语音与隐私

- 默认关麦。开启后单线程监听“你好芽芽”。待机时不运行 VAD 推理，不连接 ASR。唤醒后暂停外放，使用 TEN VAD 检测整句。设备支持时尝试启用系统回声消除与降噪。人声歌曲仍可能误触发，可开启“防误唤醒 · 播放时仅按键”。该选项会跳过播放中的关键词检测，录音器仍在运行。
- 家长 PIN 验证后，可在“DeepSeek 密钥”录入、替换或清除本机测试值。Android Keystore 保管 AES 密钥，凭据经 GCM 加密保存。设备不支持时操作失败，不转为明文。保存不会开启联网。**调试包请勿录入真实密钥。** 不要把凭据放进 YAML、APK 或仓库。

## 试用

1. 先确认设备 API ≥ 23 且支持所选版本的 ABI。可用 `scripts/probe.sh` 只读检查。不需要把应用设为默认桌面。按普通应用启动即可。
2. 长按角色 3 秒，首次设置 4–8 位家长 PIN。推荐通过 USB 把文件放到共享存储 Music/芽芽 目录，选择“授权芽芽总目录”。一级子目录儿歌、音乐、故事用于分类，直接放的文件归音乐。下级目录可以自由命名。也能逐类选择目录。选用一种授权方式即可，切换成总目录会重建索引。当前用 Android 系统文档树选择器，固件裁剪会影响导入。首次没有音频时也可点击底部播放图标进入设置。
3. 主页点分类，再点曲目。点击底部标题进入播放器。原文件交给 MediaPlayer 解码，无需网络。故事记忆分集进度，末集停止。长按进入设置可重扫、限音量、结束会话、查看系统熄屏时间和打开桌面选择界面。
4. 需要本地唤醒时，在可见页面开启并授予录音权限。等待顶部显示麦克风。关闭后会停止采集及会话。关麦时点角色只演示文字。30 秒熄屏依赖系统显示设置，应用不会改写它。默认空闲 15 分钟停播，释放录音和锁。家长设置可改 1–120 分钟或一键恢复 15 分钟，保存即从当前时刻计时。省电选项“熄屏时关麦”默认关闭，开启后熄屏期间不再响应唤醒，亮屏回到应用才恢复已授权的监听。
5. 若将来手动选择芽芽为默认桌面，可在家长设置的系统默认桌面入口选择原来的桌面。不要禁用系统桌面。调试签名仅供本轮开发，生产环境不要使用。

## 曲库与故事

- USB 拷贝后由家长执行“重扫曲库”。无线传输需要可写总目录。在家长设置中打开“Wi-Fi 传歌”，同一可信局域网浏览器输入屏幕上的网址和 8 位临时码。明文 HTTP，勿对公网开放。限时 5 分钟，离开页面即关闭，累积 5 次错码关闭。可以浏览和逐个上传，不能下载、删改或覆盖。支持 MP3、M4A、WAV、FLAC、OGG，单文件不超过 128 MiB。最后一个文件后约 8 秒或关闭时合并重扫。首次 PIN 由家长本人设置，调试包不具备系统级家长控制能力，应用外 USB 权限由固件决定。
- 首页“搜曲库”支持空格组合筛选，如“英文 舒缓”。在播放器点心形收藏，首页可查看“我喜欢”或点“猜你喜欢”。点芽芽，再点“文字点歌”可试“播放专辑春天”“放点我喜欢的儿歌”“放点舒缓的英文儿歌”“猜你喜欢”。管理、授权及修改标签均需要 PIN，孩子可自主播放和收藏。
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
| agent/providers | 整句、2pass、PCM 合成、Fantasy 与 SSE 夹具 |
| agent/config、config | 本地配置、配对引用、远程选择与安全测试 |
| agent/tools、agent/mcp | 中文指令和可执行动作白名单，进程内工具注册 |
| agent/tagging | 批量打标、独立提示词、故事问题库和校验 |
| agent/transfer | 仅家长开启的临时 Wi-Fi 网页和上传接口 |
| android/src/net/appsvc/bud | Home、Session、Ear、Library、Clock 和角色绘制 |
| tests、scripts | 时钟、JNI、ARMv7、播放器测试和设备只读探测 |
| docs | 技术验证报告、契约和脱敏测试结果 |

APK 只打包 mock.yaml。不要把 secrets.yaml、密钥、原始录音、调试签名或儿童文本放入版本控制。见 docs/contracts.md 和 docs/validation.md。

## 模拟器界面

以下图像由测试程序在 240 × 320 的原生 View 上绘制，示例曲名对应静音测试文件。

![桌面](docs/screens/desktop.png) ![播放](docs/screens/player.png) ![互动](docs/screens/story.png) ![模拟对话](docs/screens/dialog.png)
