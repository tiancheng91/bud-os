# Go、Android 和语音服务契约

## 轮次

生命周期为 Mobile.openVoice(profile, deepseekBytes, minimaxBytes, callback) → Engine.startTurn(递增 Long) → 输入 → 收到事件 → cancel 或自动结束 → close。配置调用 configure(yaml, bindings, credentialsJSON, audio, text, private)，最后三个布尔值来自本地授权。凭据参数是仅存在于内存的引用和值映射。Android 仅在家长授权后打开打包的两份配置。Mobile.init 与 config/mock.yaml 供离线测试使用。文字命令接口仅供本地规则测试，对话页没有键盘入口。配置校验失败时保留当前版本，成功只影响后续新轮，切换清空历史。撤销权限应立即 close 并重新初始化本地配置。

| 输入 | 契约 |
| --- | --- |
| SubmitWav | 每轮一次。44 字节标准 RIFF 头，PCM16LE 单声道 16 kHz，非空且最多 15 秒。拒绝任意附加区块 |
| PushPCM → FinishInput | 2pass 专用。每次 1–10 个 20 ms 帧，每帧 640 字节。队列 24 条，满即取消。只结束发送一次，继续接收校正 |
| SubmitText | 整句模式的诊断输入。适合验证文字问答、播放器动作、异常和取消 |
| OnEvent | JSON 字符串，包含 session_id、turn_id、seq、type、payload。识别只向当前轮分发。partial、corrected 只显示。完整 final 最多一次 |
| OnPCM | turn ID 和 PCM16LE 单声道 24 kHz 字节块。适配器将跨 HTTP 块的半个采样点拼齐，残缺尾字节报错。Android 通过 AudioTrack 流式播放，结束后预留外放尾音时间再追问 |
| command → SubmitToolResult | 仅白名单。每轮最多一次只读查库和一次物理动作，command_id 去重，回执只收一次，等待最多 3 秒。模型最多 3 步。返回 pending 不代表已经播出 |
| Cancel / Close | 清除当前轮引用，取消 context，结束 WebSocket，拒绝旧 ID。Kotlin 主线程处理回调前复查 ID。休眠或关麦销毁引擎，问答及摘要只在内存中保留，关闭时清空 |

总轮次截止 35 秒。HTTP 单次 20 秒。Android 本地 TEN VAD 只处理唤醒或主动会话内的音频，按键等待 5 秒，追问等待 8 秒。唤醒词触发后若连续 50 帧（1 秒）没有检测到说话，停止分段并播放本地“我在”。此时录音器不向 VAD 或 KWS 转交扬声器回声。播完并等待 180 ms 后再进入追问。音频仅加载一次，无在线合成费用。关麦或取消后旧回调不得重新开始录音。最短语音 160 ms，尾静音 640 ms，单次窗口最长 15 秒，超时未断句即丢弃。只送出第一段完整 WAV，不根据中间结果执行命令。故事互动单独使用本地持续音量检测。只有有效的整句识别结果才能更新对话的空闲时钟。

## 服务选择和隐私

- config/deepseek.yaml 展示正式配置结构。省略 DeepSeek ASR/TTS protocol 时补 v0.4 默认协议。原厂主机固定，凭据只通过 deepseek.key_ref 提供。DeepSeek 整句 POST /v1/tools/asr，仅传 file。合成 POST /v1/tools/tts，字段 text、voice_id、format=pcm，无模型字段。聊天使用 /chat/completions 和 deepseek-flash。实际请求由 Fantasy 生成，带 stream=true、thinking.type=disabled。无自动重试。
- [混合配置](../config/deepseek-minimax.yaml) 只将 TTS 改为 MiniMax。独立的 `minimax.key_ref` 指向本机提供的凭据，与 DeepSeek 不得同名或同值。需要文本外发授权。只发送待朗读的句子和合成参数，不向合成服务发送麦克风音频或聊天历史。失败直接结束，不回退。
- [MiniMax 国内站 T2A](https://platform.minimax.cn/docs/api-reference/speech-t2a-http) 固定使用 `https://api.minimax.cn/v1/t2a_v2`。示例使用 `speech-2.8-turbo` 及[系统音色](https://platform.minimax.cn/docs/guides/speech-voice-management) `Chinese (Mandarin)_Warm_Girl`。按行处理 SSE 的十六进制数据，单声道 24 kHz PCM，关闭聚合音频，忽略结束帧中的重复内容。单帧上限 512 KiB，每句最多 60 秒音频，沿用 20 秒 HTTP 超时。需真机确认首音、音量、网络连续性和分段边界。
- 已评估 [Jargo 的 MiniMax 适配](https://pkg.go.dev/github.com/gojargo/jargo@v1.6.0/provider/minimax)。它有独立的帧类型和语音管线，默认使用国际站并要求 GroupID。当前直接复用 Speech 的 HTTP 传输及 TTS 回调，无新增运行依赖。新增厂商时按服务协议单独适配，无需切换 Agent。调试 APK 不加载线上配置，家长页已提供独立的 MiniMax 测试密钥入口，尚无音色管理，Android 端未接通实时合成音频播放。
- config/private-http.yaml 和 private-ws.yaml 展示两种 ASR，TTS 示例选局域网 Serena。两版本均为独立示例，连续切换时需递增 revision。服务绑定示例见 bindings.example.yaml。私有服务要求本地配对 HTTPS 或 WSS 与独立设备令牌，拒绝与云端密钥同名或同值。私有语音不等于私有问答，仍需单独授权聊天。可把 chat 改为 mock，或以本地配对的 openaicompat、chat-completions、model、endpoint_ref 配置兼容服务，后者使用基础 URL。
- 生产部署的 Qwen3-TTS 模型由局域网端点映射。LAN TTS 声音由 voice_id 选择，服务负责重采样。FunASR 整句 /v1/audio/transcriptions 上传 file、model、response_format=verbose_json。各私有协议的路径来自绑定。未选择的模型无探活、无回退。
- config.Remote.Fetch 接收家长本地指定地址，ETag、3 秒、64 KiB，不跟随重定向。远程 YAML 仅含 schema、递增 revision、可选 profile。HTTPS 的 profile 是本地 Approved 映射中预审通过的整套选择，显式 Override 优先。示例见 config/remote.yaml。HTTP 仅接受显式同意的私网 IP 和非敏感版本刷新，不得选择服务组合。不会下发授权、麦克风开关、URL 或密钥。远端拉取目前是 Go 配置组件，尚无 Android 导入、远程刷新、持久回滚。家长入口单独管理本机 DeepSeek 和 MiniMax 测试凭据，使用 Android Keystore 和 AES-GCM，未与线上调用接通。调试包声明 INTERNET，只对家长主动开启的家庭 Wi-Fi 服务开放临时端口。
- 生产化前需要纳入凭据管理、使用预算、允许域名校验、授权撤回、错误码和脱敏用量。实际密钥不得写入 APK、日志、git、远端明文或示例文件。

## 双遍 WebSocket

第一帧是 JSON 配置，含 mode=2pass、唯一 wav_name、is_speaking=true、wav_format=pcm、audio_fs=16000、chunk_size=[5,10,5] 和 itn=true。随后发送二进制 PCM，不重放。结束只发一次 is_speaking=false。

下表是为 M4 包装层定义的保守契约。原生 FunASR 不保证提供这些扩展字段，接入时必须按部署版本归一化。

| 服务帧 | 行为 |
| --- | --- |
| mode=2pass-online | 只更新临时文本。即使 is_final=true 也不能提交 |
| mode=2pass-offline | 以零起始 segment_id 和 revision 覆盖对应片段。相同版本、不同文本直接报错。旧版本忽略 |
| mode=end、end=true、segment_count=N | 输入须已结束，按 [0,N) 拼接所有校正片段。最后的离线帧也可附带 end 和计数。缺段、结束不明确、超时和断流都不产生动作 |

每帧必须回显同一 wav_name。单轮连接隔离，最多 64 段。未结束时不向 Agent、历史或执行器传递字幕。示例和断言见 agent/mobile/engine_test.go。

## 对话接口与记忆边界（0.6）

- `dialog.Agent.Stream(ctx, Request, emit)` 接收会话 ID、轮次 ID 和已确认的整句文本。按顺序输出增量文字。回调失败或取消时停止，返回后不得再回调。音频、凭据、工具和设备句柄不属于这个接口。当前只构造本机编排的 `dialog.Local`，未实现远端 Agent 客户端。
- 本地点歌先走规则。模型请求保留固定性格前缀和按当前意图授权的工具。历史摘要放在普通用户消息中，不能授权播放。临时识别、失败、打断以及配置已变更的问答不进入新历史。
- `background_summary` 在 YAML 顶层，缺省为 false。开启后使用同一个已授权的对话模型，可能产生额外请求和费用。仅 Mock 示例开启，摘要内容固定。摘要请求关闭思考，不带工具，不重试，不触发语音合成，不切换供应商。
- 预算按问题和答案的 Unicode 字符数加每轮 12，再加已有摘要字符数估算，不等同模型 token。至少 5 轮且达到 2048 时保留最近 3 轮，后台处理更早的副本。最多一个任务，超时 6 秒，失败后至少再积累 3 轮。读取时只合并已完成结果，摘要期间新增的问答继续保留。
- 超过 4096 或 64 轮时，取消待合并的任务，保留已有摘要和 2048 预算内最近至多 3 轮完整问答。关闭、清空或更新配置后丢弃旧任务结果。摘要不持久化，不能用它承诺次日记得对话。

## 局域网传歌（0.7）

家长授权可写总目录后，传歌页在家庭 Wi-Fi 的私网 IPv4 上临时启动 HTTP 服务。每次生成 4 位随机连接码，左侧补零。连接码只通过请求头传输，不放进 URL 或本地持久存储。5 分钟后、累计错码 5 次、失去 Wi-Fi 或离开页面时关闭。传输不加密，勿开放公网。

- 只有界面静态资源允许匿名读取。`POST /list` 和 `POST /upload` 都检查 Host、来源和 `X-Bud-Code`。
- 每次请求仅发送一个文件。请求头 `X-Bud-Category` 只允许 kids、music、story。`X-Bud-Name` 只接受文件名，`X-Bud-Folder` 可省略，包含以斜线分隔的相对目录。文件名和目录使用 UTF-8 百分号编码，服务端只解码一次。最大 8 层，每段最多 180 字节，目录合计最多 1024 字节。拒绝绝对路径、隐藏目录、反斜线和越界片段。
- Android 校验实际音频格式后通过系统文档树逐级查找或创建目录，不接收客户端提供的 URI。上传字节完成后等待设备返回 201 才算成功。出错不覆盖同名文件，成功项不重复提交。取消只中止当前发送和待传队列，已写入文件保留。重新打开服务后须使用新网址和新连接码。
