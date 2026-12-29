# BudOS 本地开发

在仓库根目录切换到 `v1.x` 分支。D10 使用 `DEVICE=d10`，不指定时构建通用版本。

## 构建环境

Go 的 SQLite 驱动使用 cgo，主机测试需要 C 编译器，Android 目标使用 NDK。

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
DEVICE=d10 make all
```

- 可选网页测试 `python3 tests/transfer_browser.py`。需要 Python Playwright 和 Chromium，可用 `CHROMIUM_BIN` 指定程序路径。使用本地回环端口和临时文件存储，不访问真实设备。
- `make test` 验证 Go 依赖，运行 vet、race、协议、Go SQLite 临时库与迁移和 Kotlin 时钟、曲库、搜索、推荐测试。
- `make bind` 生成 out/empty.aar 及 android/libs/agent.aar。空桥只含 ARMv7，Agent 按 DEVICE 选择 ABI，最低 API 23。核心为 Fantasy 和 providers/openaicompat。
- `make prepare` 下载校验 sherpa-onnx 1.12.23 、TEN VAD 和中文唤醒模型，选取 chunk-8 的 INT8 encoder、joiner 与 FP32 decoder。已附生成好的关键词和原文。若需复核，在 Python 虚拟环境安装 sherpa-onnx==1.12.39、pypinyin==0.56.0、sentencepiece==0.2.3、click 后执行 `REGEN=1 make prepare`。此处 Python 仅用于词元转换。
- `make apk` 按 DEVICE 生成本地 APK 并验证签名。out/debug.jks 在本地生成，签名不同的本地重建包无法覆盖安装此次提供的 APK。构建不会安装到设备。
- `make jvm` 在 Linux 主机复核 Kotlin 通过生成的 Java 类调用 Go。临时构建替换 Android 日志和 JNI 类型适配，不修改 AAR。主机需安装 gcc，JDK 需有 include/linux。

## 模拟器测试

只在新建的可丢弃 ARMv7 AVD 上运行以下五项。不要对实际设备执行。脚本检查序列号和 ro.kernel.qemu。前四项在模拟器临时目录运行独立的 Android Runtime 测试。第五项会向模拟器安装 Debug APK 和测试包，在应用私有目录生成并清除静音样本，保留截图、进度和调试记录。不会设置默认桌面。

```bash
export ANDROID_SERIAL=emulator-5560
scripts/load-test.sh
scripts/art.sh
scripts/kws-test.sh
scripts/player-test.sh
```

本次镜像 android-24/default/armeabi-v7a r7，240 × 320，120 dpi。使用单核软件模拟、SwiftShader、禁用 Vulkan。首次冷启动要等待 `adb shell getprop sys.boot_completed` 返回 1。主机没有 KVM。脚本不包含镜像或 SDK。

## 源码入口

| 目录 | 用途 |
| --- | --- |
| agent/mobile | gomobile 窄接口，单轮生命周期、回执和队列 |
| agent/learning | 选题、七种启蒙活动、计划校验与本机成长记录 |
| agent/catalog、agent/storage | 曲库扫描写入、分页、统计和问答明细的 SQLite 存储 |
| agent/dialog | 流式文本接口、短期上下文与异步摘要 |
| agent/providers | 整句、2pass、PCM 合成、Fantasy 与 SSE 夹具 |
| agent/config、config | 本地配置、配对引用、远程选择与安全测试 |
| agent/tools、agent/mcp | 中文指令和可执行动作白名单，进程内工具注册 |
| agent/tagging | 批量打标、独立提示词、故事问题库和校验 |
| agent/transfer | 仅家长开启的临时 Wi-Fi 网页和上传接口 |
| [android/src/net/appsvc/bud](../android/src/net/appsvc/bud) | Android 系统入口和下列功能子包 |
| tests、scripts | 时钟、JNI、ARMv7、播放器测试和设备只读探测 |
| docs | 技术验证报告、契约和脱敏测试结果 |

APK 仅内置不含密钥的 deepseek.yaml。不要把 secrets.yaml、密钥、原始录音、调试签名或儿童文本放入版本控制。见 docs/contracts.md 和 docs/validation.md。

### Android 源码

保留一个 Kotlin 编译单元。根包的 `Home` 管理页面与系统生命周期，`Session` 是前台服务，协调媒体播放、录音与 Agent 回调。两者的组件名保持稳定。

| 子包 | 职责 |
| --- | --- |
| `ui/child` | 宝宝听、自己选、曲库、播放和对话页面 |
| `ui/parent` | 密码界面、家长设置和管理入口 |
| `ui` | 两套界面共享的屏幕尺寸与布局规则 |
| `catalog` | Android 文件授权、标签提取、曲库桥接、匹配、推荐和点歌 |
| `learning` | 学习界面数据、家长开关、播放调度和完成事件 |
| `playback` | 休眠计时、打断恢复和故事互动 |
| `voice` | 录音、唤醒和语音活动检测 |
| `parent` | 本机密钥管理和临时 Wi-Fi 传歌 |
| `device` | 读取构建期合并的设备配置。机型参数维护在仓库根目录的 `devices/` |

新增搜索与推荐规则时，优先放进 `catalog` 下的纯 Kotlin 文件，避免依赖 Activity 或播放器。运行 `make test` 可独立验证曲库、计时和布局规则。涉及系统权限、Keystore、播放器或页面跳转的改动还需跑模拟器测试。

### Android 精简构建

修改配置时仍编辑 `config/deepseek.yaml`。构建脚本在主机调用原有严格解析器，生成仅用于应用内部的 `out/deepseek.json`。Android 的语音和试听入口都读取这份 JSON。非 Android 的开发工具、远程配置测试和 JVM 示例继续使用 YAML。Android 端直接调用配置接口时使用生成的 JSON。

`scripts/compact.sh` 在临时模块中给 jsonschema v0.9.10 应用补丁，只注册用到的 JSON 媒体类型，避免引入 YAML 和 XML 解析器。升级依赖时先检查上游是否已支持按需注册，再决定删除或更新补丁。不要修改模块缓存。通过 `bash scripts/compact.sh go test -tags=sqlite_omit_load_extension ./...` 验证补丁与 SQLite，使用 `make apk` 构建。C 编译器使用 `-Os`，不裁剪数据库功能。
