# 芽芽 BudOS · v0.4 技术验证报告

## 通用版与 D10 版复测

通用 APK 约 30.74 MiB，D10 APK 约 18.10 MiB。两个版本均通过 APK 资源白名单、ABI、签名检查。在 API 24 ARMv7 模拟器上复测配置、密钥库测试值替换、重新读取和清除，以及 TEN VAD 分段。ARM64 仅做构建检查。实际固件仍需确认麦克风音源、按键、Keystore、外放回声与续航。

以下为同一 ARMv7 软件模拟器上单线程处理 5 秒 PCM 的一次耗时，单位为毫秒。复测用 scripts/vad-compare.sh。样本依次是静音、20 ms 方波、合成中文提示音。每种模型依次检出 0、0、1 段。

| 模型 | 静音 | 短噪声 | 中文 |
| --- | ---: | ---: | ---: |
| TEN VAD | 4367 | 4236 | 4342 |
| Silero VAD | 16180 | 14585 | 17031 |

选择 TEN VAD，模型 332,211 字节，复用 sherpa-onnx。样本不足以测准确率，耗时也不能推算真机功耗。请用含人声的音乐、电视声、儿童发声、近场口令和半句停顿分别统计误唤醒、漏检和提前断句。设备支持时启用回声消除和降噪。播放中检测到唤醒词后先暂停，等待 160 ms 再接收问题。可切换为播放时仅按键唤醒。没有采集声纹或引入语义轮次模型。

## 早期 D10 基线记录

以下体积、哈希、截图和旧测试日志均对应设备分层及加入 TEN VAD 之前的 ARMv7 调试包。当前文件名和命令以 README 为准。

2026-12-25 · 调试版 net.appsvc.bud · 范围为模拟服务和一次性 ARMv7 Android 模拟器。

**结论**　Fantasy 经 gomobile 可在 32 位 Android 运行。P1 可以继续真机适配，P2 协议矩阵在 Mock 环境通过。P3 可继续做本地音频输出与授权界面，真实联网语音和 P4 熄屏常听仍待验收。没有连接创维 D10，没有修改默认桌面、刷机、调用付费接口或部署 Mac 服务。

## 实施与复现

安装隔离的 Linux x86_64 工具链，使用 JDK 21、Kotlin CLI 2.2.21、Android Platform 35、Build Tools 36.1.0、NDK 27.2.12479018、Go 1.27.5、x/mobile 8278c22f72ca、Fantasy v0.48.6。源码 README.md 列出环境及完整命令。首次构建需联网取固定依赖，运行时本地功能独立。

从项目根运行 make all 进行测试、依赖校验、绑定及签名。用 make jvm 复核主机桥接。使用独立 ARMv7 AVD 设置 ANDROID_SERIAL 后运行 scripts/load-test.sh、scripts/art.sh、scripts/kws-test.sh 和 scripts/player-test.sh。后两种 JNI 测试及应用测试的原始输出存放在 docs/results。只读真机命令为 bash scripts/probe.sh，其他设备测试脚本限定模拟器。

| 构建产物 | 字节 | 注释 |
| --- | ---: | --- |
| 空 gomobile 桥 | 764,012 | 对照 Echo 方法 |
| agent.aar | 6,328,916 | 6.04 MiB，包含 Fantasy、协议和本地服务，比空桥多约 5.31 MiB |
| Bud-D10-debug.apk | 18,676,696 | 17.81 MiB，仅 armeabi-v7a，minSdk 23，target 35，v1/v2/v3 签名验证通过 |
| libgojni.so | 18,347,500 | 解压后 |
| libonnxruntime.so 与 libsherpa-onnx-jni.so | 14,291,824 | 解压后合计 |
| KWS 模型和词表 | 5,449,078 | 解压后，未包含在 Agent AAR 中 |

APK SHA-256 为 280a83beb522f232f67557b33706aeb618c9a5943bc3a8e8c228f0662b468af8。AAR SHA-256 为 b9ba46517ee68bfb4ac5677f17a2f082daa359b3b0c578fcf377c242f8224a8a。Debug 签名私钥未交付，重新生成签名后不能直接覆盖安装。源码只含 Mock 配置和占位引用。

## 运行证据

- Android 7.0，API 24，ARMv7 系统镜像 r7，240 × 320，120 dpi，约 1 GiB 可见 RAM，单核软件模拟，无真实录音和扬声器。进程总 PSS 由应用内 Instrumentation 采样。桌面含一条静音测试曲，打标已加载 Go，麦克风关闭。以下不是 D10 实测，也不是峰值或系统总用量。
- 最近一次总 PSS 为桌面 20,806 KiB、模拟问答 26,028 KiB、播放 30,509 KiB、故事互动 30,414 KiB。预先加载了 Go 分类模块，样本极小。
- 同一 AVD 单独新建 3 对 ART 进程。反射加载生成桥接类并调用 touch，前后读 /proc/self/smaps。空桥加载中位数 171 ms，PSS 增量 2,958 KiB，功能桥中位数 202 ms，增量 7,797 KiB。使用加入故事问题选择前的桥接版本，最终桥库体积略有变化。此处为类初始化，不等于整机冷启动、模型加载或实际对话延迟。采样次数少且文件页缓存未清除。早期样机程序一次 am start 冷启动约 4 秒，只作软件模拟记录。
- Go 模块校验、vet 和 race 通过，22 个顶层测试，另有 11 个子测试。覆盖 HTTP 与 WebSocket 的 3×2 识别合成组合、分段校正与乱序、临时下一首后否定、缺段、断流、超时、重复回包、取消、旧轮丢弃、401/429/500、配置切换、权限与本地传输。未调用真实 AI 服务。
- Kotlin 主机 JVM 和 Android ART 均通过中文两段流式输出、Fantasy 模拟 SSE、工具回执去重、异常、取消、否定命令、先查库再播放。Android 应用以本地 WAV 验证 MediaPlayer、暂停、恢复、休眠、SQLite 自动标签、人工覆盖、收藏、推荐、早跳和互动。主机另测 SQLite v1 至 v5 表结构及替换保留、双时钟、推荐与检索。实测家长计时设置及默认值、故事默认关闭、预制问题播放、8 秒等待（轮询观察 8,182 ms）、回应、末集停止和暂停取消。麦克风实际应答仍待真机。
- 本地唤醒使用 [sherpa-onnx](https://k2-fsa.github.io/sherpa/onnx/kws/pretrained_models/index.html) 中英 3M 模型，关键词“你好芽芽”。在 ARMv7 ART 创建流，输入 50 个 20 ms 静音帧，完成 5 次解码，未触发，显式释放后正常退出。只证明 JNI、词表和计算路径，未证明中文唤醒率、功耗或真实麦克风可用。

## 兼容性和剩余风险

1. Fantasy 要求 Go 1.27 或以上。固定 Go 与 gomobile 工具版本即可编译。早期 D8 读取 Kotlin 元数据有警告，改用 Build Tools 36.1.0。未更换核心架构。API 24 的 SQLiteOpenHelper 不能按新 SDK 的 AutoCloseable 处理，测试已改为显式 finally 关闭。
2. sherpa-onnx 1.12.39 配套 ONNX Runtime 1.24.3 在 Cortex-A7 用户态模拟中出现 SIGBUS，切换浮点和移除 Go 均未消除。固定 1.12.23 配套 1.17.1 后通过该路径。完整 Android ART 的独立测试曾在主线程退出时于 __cxa_thread_finalize 崩溃。改为专门工作线程，依次释放 stream 和 spotter，等待线程退出后再终止 VM，测试通过。以上均不可直接推断 D10 固件有同样问题。
3. 真机云端对话需要 Wi-Fi。当前 APK 只内置 mock.yaml，录音整句走固定问答，TTS 回调未接 AudioTrack。文字点歌、离线播放、收藏、推荐和本地预制互动可用。Flash 标签请求、真实服务适配、远端 YAML 为 Go 组件与假服务测试。家长导入 YAML、Keystore、持久回滚、真正实时字幕、真实语音打断和回声抑制尚未完成。协议边界见 docs/contracts.md。语音服务失败不自动切云。
4. 已声明 HOME 和普通应用入口。前台录音和播放、限时 PARTIAL_WAKE_LOCK、MediaSession、音频焦点和资源释放已实现。Android [前台服务](https://developer.android.com/develop/background-work/services/fgs/service-types)与 [Doze](https://developer.android.com/training/monitoring-device-state/doze-standby) 受版本与固件限制。30 秒熄屏使用系统超时，未改系统值。家长可选熄屏关麦。默认 15 分钟空闲休眠，可调 1–120 分钟。模拟时钟验证 29/30 秒、899/900 秒及 720 秒有效交互延到 1620 秒，未将模拟时钟当作真实熄屏结果。
5. 传歌以短时明文 HTTP 为限，只宜可信家庭网络。服务端权限、越界文件名、临时码、关闭、上传和列表用本地回环测试，Android 文档树、真实浏览器传歌、USB 传输和量产固件权限待联调。PIN 只限制应用内部管理，家长须首次设定。推荐与标签策略见 docs/catalog.md。

## 真机验收顺序

- 先运行只读探测，确认系统 API、32 位 ABI、CPU 特性、屏幕/触控、按键、存储、系统目录选择器、音频输入、原 Launcher 和超时设置。若 API 低于 23，先重评工具链、库和权限，不能直接安装此包。
- 确认固件允许普通应用启动和桌面候选。默认桌面切换及回退须另行授权。本次保持系统原状。
- 在家长授权目录测试拷入、增量扫描、取卡、坏音频、同名、跨重启、恢复进度、收藏和混合中文标签。测试 100、1000、5000 文件下内存峰值与调度延迟。核对实际扬声器的合成提示清晰度。
- 验证断网播放、物理按键中断目标小于 200 ms、来电焦点、30 秒自然熄屏、锁屏不亮、15 分钟停止。按 docs/power.md 四组分别拔电测至少三轮。核对锁、服务、录音、发热和耗电。先对比关麦基线再决定是否长期开麦。
- 1 米安静与播放环境各 20 次真声唤醒，目标各至少 18 次。另测 60 分钟误唤醒，核实休眠后不可唤醒。经授权再联调真实服务，记录 20 个中文口令、10 段朗读的 ASR、首文本、首音频、首响 P50/P95、费用和失败率。2.5/5 秒是目标，尚无实测。
