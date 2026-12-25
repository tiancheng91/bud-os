# Go、Android 和语音服务契约

## 轮次

生命周期为 Mobile.openVoice(profile, deepseekBytes, minimaxBytes, callback) → Engine.startMediaTurn(递增 Long, cacheDir, canPause) → 输入 → 收到事件 → cancel 或自动结束 → close。配置调用 configure(yaml, bindings, credentialsJSON, audio, text, private)，最后三个布尔值来自本地授权。凭据参数是仅存在于内存的引用和值映射。Android 仅在家长授权后打开打包的两份配置。Mobile.init 与 config/mock.yaml 供离线测试使用。文字命令接口仅供本地规则测试，对话页没有键盘入口。配置校验失败时保留当前版本，成功只影响后续新轮，切换清空历史。撤销权限应立即 close 并重新初始化本地配置。

| 输入 | 契约 |
| --- | --- |
| SubmitWav | 每轮一次。44 字节标准 RIFF 头，PCM16LE 单声道 16 kHz，非空且最多 15 秒。拒绝任意附加区块 |
| PushPCM → FinishInput | 2pass 专用。每次 1–10 个 20 ms 帧，每帧 640 字节。队列 24 条，满即取消。只结束发送一次，继续接收校正 |
| SubmitText | 整句模式的诊断输入。适合验证文字问答、播放器动作、异常和取消 |
| OnEvent | JSON 字符串，包含 session_id、turn_id、seq、type、payload。识别只向当前轮分发。partial、corrected 只显示。完整 final 最多一次 |
| OnPCM | turn ID 和 PCM16LE 单声道 24 kHz 字节块。适配器将跨 HTTP 块的半个采样点拼齐，残缺尾字节报错。Android 通过 AudioTrack 流式播放，结束后预留外放尾音时间再追问 |
| command → SubmitToolResult | 仅白名单。每轮最多一次只读查库和一次物理动作，command_id 去重，回执只收一次，等待最多 3 秒。模型最多 3 步。返回 pending 不代表已经播出 |
| Cancel / Close | 清除当前轮引用，取消 context，结束 WebSocket，拒绝旧 ID。Kotlin 主线程处理回调前复查 ID。休眠或关麦销毁引擎，问答及摘要只在内存中保留，关闭时清空 |

总轮次截止 35 秒，HTTP 单次 20 秒。唤醒后约 900 ms 无语音，且家长已允许在线对话时，调用 StartWake(id, cacheDir)。音频按所选 TTS、模型、音色和端点缓存，完成事件为 wake_done。失败时静默继续收音，不切换供应商。语速 0.9 倍，设备不支持时按原速。

### 本地指令和短语音

- Android 发起语音轮次时指定应用私有缓存目录。识别结果命中本地指令后不进入聊天历史，也不等待模型解释。点播类操作异步准备音频，播放器就绪后才回传 `ready`。Go 发出 `brief` 事件替换状态文字，再按需回传 PCM，Android 在 `done` 和尾音结束后开始播放。准备超过 2.2 秒回传 `pending`，跳过确认，文件准备好后直接播放。切歌和调音量成功时无 `brief` 和 PCM。
- 固定短句包括“嗯，我在呀！”“好呀”“没找到呢”“有好几首呢”“这首放不了”“暂时调不了”。缓存键由服务商、协议、端点、模型、音色和固定文本共同决定，应用缓存可被系统回收。每条最多 3 秒，完成后原子写入。指令确认首次合成限时 1.2 秒，失败或超时不写缓存。缓存不保存孩子录音、对话或凭据。
- 原有 `startTurn(id)` 兼容无缓存目录的调用方，保留文字事件。

### 播放权限与记录

Android 在有播放、待播或可恢复的临时暂停时授权本轮 pause_media。语义由 Fantasy 模型判断，普通本地规则不再直接执行暂停。Android 在执行时检查轮次与播放版本，避免延迟回复影响新曲目。手动暂停无需模型。原有 startVoiceTurn 不授予媒体暂停权限。

家长中心的对话记录与模型上下文分离。记录默认关闭，按轮次接收最终识别和成功结果，丢弃取消、部分和失败的轮次。独立 SQLite 文件保存最多 50 条加密记录，使用 Android Keystore 独立密钥。停记不删旧记录。

### 本地监听

普通接话默认 8 秒，点歌不超过 5 秒，控制不超过 4 秒，均受家长设置限制。等待期按单调时钟和帧数限制，已开始的语句可说完。超时后回到唤醒词或按键模式。


TEN VAD 只处理唤醒后的指令和明确开启的会话。600 ms 环形缓冲最多保留命中唤醒词前 200 ms 和随后调度、消除回声的等待片段。只在检测到紧接的有效语音后附带，静音单独不会提交。最短语音 160 ms，尾静音 640 ms，单次完整 WAV 最长 15 秒。过期回调按轮次和录音器代次丢弃。追问在播放完毕并预留 180 ms 尾音后开始。按键或轻触可打断播报，处理指令时支持唤醒词取消，暂未提供播报中的全双工打断。

音量工具 volume 接受 target 为 media 或 voice，change 为 up、down、set、mute、unmute。仅 set 接受整数 percent（0 到 100）。先匹配明确指令并由 Android 施加家长上限，回执为 volume:实际百分比 或 denied。工具不能开启系统音量模式或调整上限。

## 服务选择和隐私

- config/deepseek.yaml 展示正式配置结构。省略 DeepSeek ASR/TTS protocol 时补 v0.4 默认协议。原厂主机固定，凭据只通过 deepseek.key_ref 提供。DeepSeek 整句 POST /v1/tools/asr，仅传 file。合成 POST /v1/tools/tts，字段 text、voice_id、format=pcm，无模型字段。聊天使用 /chat/completions 和 deepseek-flash。实际请求由 Fantasy 生成，带 stream=true、thinking.type=disabled。无自动重试。
- [混合配置](../config/deepseek-minimax.yaml) 只将 TTS 改为 MiniMax。独立的 `minimax.key_ref` 指向本机提供的凭据，与 DeepSeek 不得同名或同值。需要文本外发授权。只发送待朗读的句子和合成参数，不向合成服务发送麦克风音频或聊天历史。失败直接结束，不回退。
- [MiniMax 国内站 T2A](https://platform.minimax.cn/docs/api-reference/speech-t2a-http) 固定使用 `https://api.minimax.cn/v1/t2a_v2`。示例使用 `speech-2.8-turbo` 及[系统音色](https://platform.minimax.cn/docs/guides/speech-voice-management) `Chinese (Mandarin)_Warm_Girl`。按行处理 SSE 的十六进制数据，单声道 24 kHz PCM，关闭聚合音频，忽略结束帧中的重复内容。单帧上限 512 KiB，每句最多 60 秒音频，沿用 20 秒 HTTP 超时。需真机确认首音、音量、网络连续性和分段边界。
- 已评估 [Jargo 的 MiniMax 适配](https://pkg.go.dev/github.com/gojargo/jargo@v1.6.0/provider/minimax)。它有独立的帧类型和语音管线，默认使用国际站并要求 GroupID。当前直接复用 Speech 的 HTTP 传输及 TTS 回调，无新增运行依赖。新增厂商时按服务协议单独适配，无需切换 Agent。家长可单独设置 MiniMax 密钥并授权播放合成语音。
- config/private-http.yaml 和 private-ws.yaml 展示两种 ASR，TTS 示例选局域网 Serena。两版本均为独立示例，连续切换时需递增 revision。服务绑定示例见 bindings.example.yaml。私有服务要求本地配对 HTTPS 或 WSS 与独立设备令牌，拒绝与云端密钥同名或同值。私有语音不等于私有问答，仍需单独授权聊天。可把 chat 改为 mock，或以本地配对的 openaicompat、chat-completions、model、endpoint_ref 配置兼容服务，后者使用基础 URL。
- 生产部署的 Qwen3-TTS 模型由局域网端点映射。LAN TTS 声音由 voice_id 选择，服务负责重采样。FunASR 整句 /v1/audio/transcriptions 上传 file、model、response_format=verbose_json。各私有协议的路径来自绑定。未选择的模型无探活、无回退。
- config.Remote.Fetch 接收家长本地指定地址，ETag、3 秒、64 KiB，不跟随重定向。远程 YAML 仅含 schema、递增 revision、可选 profile。HTTPS 的 profile 是本地 Approved 映射中预审通过的整套选择，显式 Override 优先。示例见 config/remote.yaml。HTTP 仅接受显式同意的私网 IP 和非敏感版本刷新，不得选择服务组合。不会下发授权、麦克风开关、URL 或密钥。远端拉取目前是 Go 配置组件，尚无 Android 导入、远程刷新、持久回滚。家长入口单独管理本机 DeepSeek 和 MiniMax 凭据，使用 Android Keystore 和 AES-GCM。在线语音需家长授权，家庭 Wi-Fi 服务仅按需开放临时端口。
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
