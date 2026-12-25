# BudOS 0.6 语音助手选型与验证

2026-12-25 · 面向 1 GB 内存、ARMv7 的 Android 学习机

**继续使用 Fantasy。** 点歌和播放控制尽量在本机完成。需要模型时关闭思考，增量输出，支持打断。PicoClaw 暂缓接入。应用没有框架切换、动态代码下载或从 GitHub Release 加载插件的入口。云端 Agent 仅保留[文本接口](../agent/dialog/agent.go)。

## 陪伴感从哪里来

- **性格**由[固定提示词](../agent/providers/bud.txt)定义。芽芽喜欢听声音，用短句回应，不主动考孩子，不编造共同经历。调试版只验证提示词确实发出，Mock 不模拟真实模型的语气。
- **刚才聊什么**由[会话窗口](../agent/dialog/window.go)维护。按整轮追加，达到预算才分段。可选后台摘要不阻塞前台等待，开销仍会与对话共享 CPU、网络和模型额度。详细阈值见[接口契约](contracts.md)。
- **下次想听什么**已有 SQLite 收藏、收听记录和播放进度。后续如需记住“喜欢兔子、怕雷声”，建议先做由家长确认、可查看修改和一键删除的本机偏好。只在相关场景读取，默认不发往云端。不能因一次点播推断长期喜好，也不应把成人操作归给孩子。0.6 未实现这类跨会话档案。
- 只有需要跨终端会话、定时任务或多渠道助手时，再评估 PicoClaw。届时优先用独立构建验证固定版本和权限边界。引入可执行包下载还需维护 ABI、签名校验、协议兼容、回滚和离线升级，当前没有相应需求。

## 实测与源码核对

下表体积为独立探针的压缩 AAR 和解压后的 ARMv7 libgojni.so，单位 MiB。框架使用的模型适配、工具、会话能力不同，数值只能估计对应接法的打包成本。没有用包体推算常驻内存。

| 方案 | 记忆与压缩 | ARMv7 AAR / so |
| --- | --- | --- |
| [Fantasy 0.48.6](https://pkg.go.dev/charm.land/fantasy@v0.48.6) | 调用方传入历史，BudOS 自管窗口、摘要和音乐记录 | 5.63 / 16.55 |
| [tRPC-Agent-Go 1.13.0](https://trpc-group.github.io/trpc-agent-go/zh/session/summary/) | 支持记忆提取和异步会话摘要，队列饱和时需注意同步回退 | 8.60 / 23.63 |
| [Eino 0.9.24](https://pkg.go.dev/github.com/cloudwego/eino@v0.9.24/adk) + OpenAI 扩展 0.1.13 | 通过会话状态及模型前钩子管理历史，放在请求前的同步压缩会增加等待 | 原版失败，实验替换后 6.00 / 16.71 |
| [Google ADK Go 2.11.0](https://pkg.go.dev/google.golang.org/adk/v2@v2.11.0) | 有 SQLite 记忆服务和会话压缩，需提供数据库驱动。调用结束阶段的压缩仍占用执行流程 | 构建未完成 |
| [PicoClaw 0.3.1](https://github.com/sipeed/picoclaw/tree/v0.3.1/pkg/agent) | 文件记忆、每日记录，传统上下文路径支持后台摘要 | 14.13 / 45.17 |
| [Gojent 0.7.0 的 compaction 包](https://pkg.go.dev/github.com/ijaidev/gojent@v0.7.0/compaction) + Fantasy | 独立实验中由调用方调度，保留摘要及近期轮次 | 5.65 / 16.67 |

构建使用 Go 1.27.5、NDK 27.2.12479018、GOARM=7、gomobile bind、android/arm、API 23、-trimpath 和 -ldflags="-s -w"。ARM ELF 验证只说明能生成目标二进制。PicoClaw 使用 stdjson、模拟模型和真实 NewAgentLoop + ProcessDirect。未在 D10 上运行这些探针。

- Eino 的依赖 Sonic 1.15.0 在 internal/utils/skip.go:86 通过常量溢出拒绝 32 位构建。用标准库 JSON 代替所需的有限 API 后能编译，未验证兼容性，未带入 BudOS。
- ADK v2 的 OpenAI Go v3 编译进程被终止，降低编译并发、限制 Go 内存后重试仍失败。尚无法据此判定 ARMv7 不受支持。
- PicoClaw 的 [ProcessDirect](https://github.com/sipeed/picoclaw/blob/v0.3.1/pkg/agent/agent_message.go) 返回完整字符串。[流式通道](https://github.com/sipeed/picoclaw/blob/v0.3.1/pkg/agent/pipeline_streaming.go)需支持流的模型及消息总线代理，接入时要把累计文本转为增量，防止重复朗读。[记忆文件](https://github.com/sipeed/picoclaw/blob/v0.3.1/pkg/agent/memory.go)和[后台摘要](https://github.com/sipeed/picoclaw/blob/v0.3.1/pkg/agent/context_legacy.go)仍需配套儿童数据管理。未测其流式首字。
- [Crush 的压缩实现](https://github.com/charmbracelet/crush/blob/12484e5156d24448185dc99647e51c29aea3d1b2/internal/compaction/compaction.go)在 Go internal 下。本项目仅参考按预算切分、保护近期完整轮次的思路。Gojent 实验把摘要延迟设为 1 秒，前台问答在约 4.7 ms 返回，取消也生效。BudOS 没有增加第二套框架依赖。
- [Orca CLI](https://orca.dev/docs/cli/reference)及[Bot 连接器](https://orca.dev/docs/bots/connectors)可操作会话、触发自动化。未确认适用于本项目的公开流式 Bot 对话 API，未集成。

## 首字与缓存

Linux 主机、GOMAXPROCS=2，各组串行。回环 HTTP 服务立即发送“芽”，50 ms 后发送其余文本。预热一次，采集 51 次独立短请求。计时取发起至本地服务收到请求，加上首块写出前至收到首字的时间，包含本机调度抖动。取消为收到首字就取消的一次观测。所有模型请求均为 Mock。

| 框架 | 首字中位数 ms | P95 ms | 取消至返回 ms | 完整保留上一轮消息前缀 |
| --- | ---: | ---: | ---: | ---: |
| Fantasy | 1.45 | 49.12 | 0.018 | 8/8 |
| tRPC | 2.71 | 53.61 | 0.206 | 8/8 |
| Eino | 1.83 | 13.49 | 1.634 | 8/8 |
| ADK v2 | 1.25 | 35.80 | 0.298 | 8/8 |

首字数据不含公网、实际模型推理、ASR、TTS 和设备音频播放。长尾波动明显，不能据此给 D10 上的语音响应速度排序。

前缀实验连续问 9 轮，固定工具与系统提示，逐条比较相邻请求的 messages。四个探针均在未裁剪时保留前缀。BudOS 0.5 的 6 轮滑动窗口在第 8、9 次请求只共享开头 1 条消息。0.6 的[应用回归测试](../agent/dialog/prefix_test.go)在相同短对话下通过 8 次比较。摘要生效、切换工具、修改角色时前缀仍可能改变。

**真实缓存命中率未测。** 获授权后应按[DeepSeek 文档](https://api-docs.deepseek.com/zh-cn/guides/kv_cache/)累计命中与未命中输入 token，用总命中量除以两者总和。没有可用统计时记为未知。避免记录原文。区分首轮、续聊和压缩后的首轮。

## 验证入口与剩余工作

- 仓库执行 `make test`，覆盖配置、Go 竞态、SQLite、上下文、取消及 Kotlin 逻辑。`make jvm` 验证 Linux JVM 上的 Kotlin ↔ Go JNI。打包命令见 [README](../README.md)。独立实验源代码和日志归档在 BudOS-Agent-Probes.zip，未引入应用依赖。
- D10 真机需测冷启动与持续运行 PSS、低电量及熄屏耗电、弱网重连、播放回声、打断到停声、从说完到首字及首个可听音节的 P50/P95。应分别测摘要开关和本地播放路径。当前尚无实测值。
