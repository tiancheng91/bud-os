# Go、Android 和语音服务契约

## 轮次

生命周期为 Mobile.openVoice(profile, deepseekBytes, stage, callback) → Engine.setSkills(band, enabledCSV) → Engine.startSpeechTurn(递增 Long, cacheDir, canPause, fromWake) → 输入 → 收到事件 → cancel 或自动结束 → close。配置调用 configure(yaml, bindings, credentialsJSON, audio, text, private)，最后三个布尔值来自本地授权。凭据参数是仅存在于内存的引用和值映射。Android 仅在家长授权后打开由 config/deepseek.yaml 预编译的 deepseek.json，识别、对话和朗读使用同一份 DeepSeek 凭据。Mobile.init 与 config/mock.yaml 供离线测试使用。文字命令接口仅供本地规则测试，对话页没有键盘入口。配置校验失败时保留当前版本，成功只影响后续新轮，切换清空历史。撤销权限应立即 close 并重新初始化本地配置。

| 输入 | 契约 |
| --- | --- |
| SubmitWav | 每轮一次。44 字节标准 RIFF 头，PCM16LE 单声道 16 kHz，非空且最多 15 秒。拒绝任意附加区块 |
| PushPCM → FinishInput | 2pass 专用。每次 1–10 个 20 ms 帧，每帧 640 字节。队列 24 条，满即取消。只结束发送一次，继续接收校正 |
| SubmitText | 整句模式的诊断输入。适合验证文字问答、播放器动作、异常和取消 |
| OnEvent | JSON 字符串，包含 session_id、turn_id、seq、type、payload。识别只向当前轮分发。partial、corrected 只显示。完整 final 最多一次 |
| OnPCM | turn ID 和 PCM16LE 单声道 24 kHz 字节块。适配器将跨 HTTP 块的半个采样点拼齐，残缺尾字节报错。Android 通过 AudioTrack 流式播放，结束后预留外放尾音时间再追问 |
| command → SubmitToolResult | 仅白名单。每轮最多一次只读查库和一次物理动作，command_id 去重，回执只收一次，等待最多 3 秒。模型最多 3 步。返回 pending 不代表已经播出 |
| Cancel / Close | 清除当前轮引用，取消 context，结束 WebSocket，拒绝旧 ID。Kotlin 主线程处理回调前复查 ID。休眠或关麦销毁引擎，问答及摘要只在内存中保留，关闭时清空 |

普通语音轮次总时限 90 秒，包含朗读回压，HTTP 单次 20 秒。唤醒后约 900 ms 无语音，且家长已允许在线对话时，调用 StartWake(id, cacheDir)。音频按所选 TTS、模型、音色和端点缓存，完成事件为 wake_done。失败时静默继续收音，不切换供应商。固定应答和试听使用原速原调。DeepSeek 原始短句按音色缓存，播放前调整起声、响度和首尾留白。普通朗读保持 0.9 倍，设备不支持时按原速。

### 陪伴与芽芽讲故事

OpenVoice 仅接受 listen、speak、explore 三个阶段标识。阶段提示追加到固定系统提示词之后，切换时重建会话。动作确认与闲聊分开，普通回答没有固定句数上限，模型输出上限 320 tokens，文本队列和单轮时间均有界。流式模型读取与音频写入分离，避免长回复拖住模型连接。

Android 检查「可用时间与内容」中的云故事开关 `media.4`，通过独立引擎调用 StartStory(id, topic)。主题为“自动”或 1 至 64 字创作要求。界面与工具共用 ValidStoryTopic，拒绝控制字符、链接、长数字串等。主题只在用户消息中出现，不拼入系统规则。Stage 作为陪伴偏好，已设置生日时按年龄段选择篇幅与创作风格。轮次封闭，不接收麦克风、历史、工具或额外输入。单步生成，关闭思考，不重试。首句优先，后续可合并相邻短句。故事最多 240 个字符、16 段、110 秒。每段先发送 story_line，再通过 OnPCM 串行播放。终态复用 done、error、Cancel，结束不启动连续收音。固定定时、睡眠和失去音频焦点可以停止播放。模型生成内容不作为用户语音或聊天历史保存。

### 端侧用量

- 引擎在启动前通过 `SetUsageSink` 设置只接收计数的回调。常用应答预览使用 `PrepareMetered`。回调不携带文字、音频、生日、密钥或会话标识。后台摘要和已发起的合成可独立于当前界面返回。
- `OnUsage(kind, units, cached, output)` 在 `llm` 时分别传入未命中输入、命中输入和输出 tokens。每个已完成的模型步骤只计一次，包含工具选择、故事和摘要。兼容嵌套缓存详情和 DeepSeek 顶层命中字段。无回执的已完成步骤计为 `missing`。
- 其余事件只用 units。非空最终输入计 `turn`，故事第一块有效 PCM 计 `story`。识别成功按每个请求的秒数计 `asr`。合成接口返回 HTTP 200 时计 `tts` 字符，缓存读取无事件。中断时可能收不到完整回执。
- Android 独立 SQLite 库按本地日汇总，单线程异步写入，每页按指定截止日期查询 30 天，日汇总不设过期时间。页面只在家长解锁后可见。估价规则见 README，不调用账单接口。

### 本地指令和短语音

- Android 发起语音轮次时指定应用私有缓存目录。识别结果命中本地指令后不进入聊天历史，也不等待模型解释。点播类操作异步准备音频，播放器就绪后才回传 `ready`。Go 发出 `brief` 事件替换状态文字，再按需回传 PCM，Android 在 `done` 和尾音结束后开始播放。准备超过 2.2 秒回传 `pending`，跳过确认，文件准备好后直接播放。切歌成功时无 `brief` 和 PCM。语音调整音量按 `volume:N` 生成百分比回执，不进缓存，0% 不朗读。
- 常用应答通过 `ReplyText` 和 `ReplyCount` 共享 11 句白名单。家长试听只接受索引。唤醒和点播按各自类别轮换，欢快模式对正向应答使用感叹号。缓存键由服务商、协议、端点、模型、音色和固定文本共同决定，应用缓存可被系统回收。每条最多 3 秒，完成后原子写入。指令确认首次合成限时 1.2 秒，失败或超时不写缓存。缓存不保存孩子录音、对话或凭据。
- 原有 `startTurn(id)` 兼容无缓存目录的调用方，保留文字事件。

### 播放权限与记录

两端共用 media_control。关闭音乐、停止播放、获授权的暂停等短指令直接处理。其他候选单独判断 stop、pause、resume、next、previous 或 sleep。停止退出且不续播，暂停保留进度。设备检查播放版本，拒绝过期结果。

家长中心的对话记录与模型上下文分离。记录默认关闭，按轮次接收最终识别和成功结果，丢弃取消、部分和失败的轮次。独立 SQLite 文件按本地日期索引近 30 个自然日的加密记录，每页 20 条，不含提示词、上下文或音频，使用 Android Keystore 独立密钥。停记后仍按期清理，启动、跨日运行及读写时清理。

### 本地监听

普通接话默认 8 秒，点歌不超过 5 秒，控制不超过 4 秒，均受家长设置限制。等待期按单调时钟和帧数限制，已开始的语句可说完。超时后回到唤醒词或按键模式。


TEN VAD 只处理唤醒后的指令和明确开启的会话。600 ms 环形缓冲最多保留命中唤醒词前 200 ms 和随后调度、消除回声的等待片段。只在检测到紧接的有效语音后附带，静音单独不会提交。新语音按 20 ms 帧计数，手动 8 帧，唤醒连说或追问 12 帧，应答后 20 帧。唤醒前缀不参与计数，尾静音 640 ms，单次完整 WAV 最长 15 秒。过期回调按轮次和录音器代次丢弃。追问在播放完毕并预留 180 ms 尾音后开始。处理和播报期间继续本地 KWS。唤醒词命中优先停止回答或故事，作废旧轮次，已授权在线对话时再接收新指令。支持按键和触摸打断。详见[语音流程图](voice-states.md)。

音量工具 volume 接受 target 为 media 或 voice，change 为 up、down、set、mute、unmute。仅 set 接受整数 percent（0 到 100）。保留旧 target 字段兼容旧指令，两者都操作系统 STREAM_MUSIC。按系统真实档位计算，回执为 volume:实际百分比 或 denied。应用内按键和语音不能把档位提高到家长上限以上。家长滑杆可直接设置系统档位。

## 服务选择和隐私

- config/deepseek.yaml 展示正式配置结构。省略 DeepSeek ASR/TTS protocol 时补 v0.4 默认协议。原厂主机固定，凭据只通过 deepseek.key_ref 提供。DeepSeek 整句 POST /v1/tools/asr，仅传 file。合成 POST /v1/tools/tts，字段 text、voice_id、format=pcm，无模型字段。聊天使用 /chat/completions 和 deepseek-flash。实际请求由 Fantasy 生成，带 stream=true、thinking.type=disabled。无自动重试。
- 从 0.12.2 起，Android 仅接入 DeepSeek。旧版选用其他朗读服务的设备会在服务启动时撤销在线授权，避免把原来授权给另一服务的文本自动发送到 DeepSeek。升级不会读取旧朗读密钥。原本使用 DeepSeek 朗读的设备保留授权和已有密钥。已移除的服务配置会被拒绝，不会自动转到新服务。
- config/private-http.yaml 和 private-ws.yaml 展示两种 ASR，TTS 示例选局域网 Serena。两版本均为独立示例，连续切换时需递增 revision。服务绑定示例见 bindings.example.yaml。私有服务要求本地配对 HTTPS 或 WSS 与独立设备令牌，拒绝与云端密钥同名或同值。私有语音不等于私有问答，仍需单独授权聊天。可把 chat 改为 mock，或以本地配对的 openaicompat、chat-completions、model、endpoint_ref 配置兼容服务，后者使用基础 URL。
- 生产部署的 Qwen3-TTS 模型由局域网端点映射。LAN TTS 声音由 voice_id 选择，服务负责重采样。FunASR 整句 /v1/audio/transcriptions 上传 file、model、response_format=verbose_json。各私有协议的路径来自绑定。未选择的模型无探活、无回退。
- config.Remote.Fetch 接收家长本地指定地址，ETag、3 秒、64 KiB，不跟随重定向。远程 YAML 仅含 schema、递增 revision、可选 profile。HTTPS 的 profile 是本地 Approved 映射中预审通过的整套选择，显式 Override 优先。示例见 config/remote.yaml。HTTP 仅接受显式同意的私网 IP 和非敏感版本刷新，不得选择服务组合。不会下发授权、麦克风开关、URL 或密钥。远端拉取目前是 Go 配置组件，尚无 Android 导入、远程刷新、持久回滚。家长入口管理本机 DeepSeek 凭据，使用 Android Keystore 和 AES-GCM。在线语音需家长授权，家庭 Wi-Fi 服务仅按需开放临时端口。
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
- Android 提供 `off` 和默认 `auto`，满 32 轮或估算量达到 4096 时，在预算内保留最近至多 8 轮。距上次成功问答满 10 分钟则下次普通对话不带历史。两者都不请求摘要。详见[提示词设计](prompt-design.md)。
- 非 Android 客户端仍可选长对话模式。该模式的 `background_summary` 在 YAML 顶层，缺省为 false。开启后使用同一个已授权的对话模型，可能产生额外请求和费用。内置 DeepSeek 配置已开启。Mock 测试返回固定摘要。摘要请求关闭思考，不带工具，不重试，不触发语音合成，不切换供应商。
- 预算按问题和答案的 Unicode 字符数加每轮 12，再加已有摘要字符数估算，不等同模型 token。长对话满 16 轮，或至少 6 轮且达到 2048 时保留最近 4 轮，后台处理更早的副本。最多一个任务，超时 6 秒，失败后至少再积累 3 轮。读取时只合并已完成结果，摘要期间新增的问答继续保留。
- 超过 4096 或 64 轮时，取消待合并的任务，保留已有摘要和 2048 预算内最近至多 4 轮完整问答。关闭、清空或更新配置后丢弃旧任务结果。摘要不持久化，不能用它承诺次日记得对话。

## 局域网传歌（0.7）

家长授权可写总目录后，传歌页在家庭 Wi-Fi 的私网 IPv4 上临时启动 HTTP 服务。每次生成 4 位随机连接码，左侧补零。连接码只通过请求头传输，不放进 URL 或本地持久存储。5 分钟后、累计错码 5 次、失去 Wi-Fi 或离开页面时关闭。传输不加密，勿开放公网。

- 只有界面静态资源允许匿名读取。`POST /list` 和 `POST /upload` 都检查 Host、来源和 `X-Bud-Code`。
- 每次请求仅发送一个文件。请求头 `X-Bud-Category` 只允许 kids、music、story。`X-Bud-Name` 只接受文件名，`X-Bud-Folder` 可省略，包含以斜线分隔的相对目录。文件名和目录使用 UTF-8 百分号编码，服务端只解码一次。最大 8 层，每段最多 180 字节，目录合计最多 1024 字节。拒绝绝对路径、隐藏目录、反斜线和越界片段。
- Android 校验实际音频格式后通过系统文档树逐级查找或创建目录，不接收客户端提供的 URI。上传字节完成后等待设备返回 201 才算成功。出错不覆盖同名文件，成功项不重复提交。取消只中止当前发送和待传队列，已写入文件保留。重新打开服务后须使用新网址和新连接码。


## 0.13.0 语音合成时机

- 长回答和故事共用 speechBreak。第一段遇句末就发，长句达到 12 字后可在逗号等停顿处发。后续短句合读，累计 18 字遇句末或 24 字后遇自然停顿分段。结尾剩余文字单独处理，不按字节切断词语。
- Android 用 SetPlaybackGate 注册回调。文字可以先到，音频只合成当前段。下一次 TTS 请求前，Go 在音频线程调用 AwaitPlayback，检查 AudioTrack 剩余帧数和轮次，剩余不超过约 20 毫秒才继续。播放停滞或轮次失效时中止。打断不再提交后续段，已发送的文字仍可能计费。
- 短确认、音量和定时提醒均整句合成。提醒不会走故事分句，也不复用含个人内容的声音。提前准备固定应答需要家长主动操作。

## 0.13.0 技能与提醒

- `ChildAge` 在本机读取可清除的生日。Go 只接收空值或 baby、words、phrases、curious、older，拒绝任意文本。每个引擎在首次请求前配置一次。跨年龄段时下一轮重新建引擎。技能提示在 agent/skills 分目录维护，接在固定提示之后。芽芽讲故事不传聊天记录。
- `mcp.Utilities` 只接收当前轮最终文本。命中确定性指令时直接返回答案或走 command / receipt。复杂点播、计算、芽芽讲故事和新建语音提醒只提供对应工具，不带历史。整次模型请求成功且恰好选择一个合法操作后执行。新建提醒必须由模型确认，时间和事项由当前请求解析，模型不能改写。只处理单条，拒绝重复、过长、冲突或含糊的请求。
- `reminder_set` 二选一传 seconds 或 at，后者形如 tomorrow/08:30。note 可选，不另设字数门槛，仍受整轮输入与消息体大小限制。`reminder_cancel` 省略 note 仅能取消唯一一项。`reminder_list` 返回总数和最近一项。Go 通过 Mobile.planReminder 接收本机时区、时间、加密存储中读取的任务快照，返回 due、cancel 之一或只返回 reply。Android 串行处理，成功登记后才报告已设置。普通对话引擎不保存任务。
- Android 只将随机任务 ID 交给系统。私有存储保留到期时间，内容和临时语音用独立 Keystore 密钥加密。在线对话已获授权时，创建成功后异步合成一句。每项只发一次请求，收到的 PCM 每 96,000 字节独立加密，全部写完才发布文件。取消、授权撤销或超时后不发布残片。到点先取出并删除任务，播放不依赖联网。媒体前台服务先轻响，停约半秒，再顺序解密播报。系统拒绝后台启动服务时在广播中尽力投递，无法保证长音频播完。重复投递不重复播，过期达一小时丢弃。关掉在线对话时不使用缓存语音。计时项按建立时的绝对时间保存，之后手动改系统时间会影响剩余时长。

### 本机用量回调

0.15 起，UsageSink 的识别事件由 asr（计费秒）改为 asr_ms（单次成功识别的毫秒数）。Android 和 Go AAR 同版本构建。SQLite 单次更新同时累加音频毫秒和逐次取整的计费秒。仅 DeepSeek 识别参与费用估算。

## 0.16 学习接口

- 设备读取 `Mobile.lessonCatalog(months)` 获得标签和按龄默认值。月龄来自本地设置，不传生日。学习入口不读取普通聊天的技能提示或历史。
- 未授权 AI 编排时调用 `Mobile.planLessons(path, request)`。单选技能也走此接口。授权且有多种活动时调用独立引擎的 `startLessonPlan(id, path, request)`，只接收一次 `lesson_plan`，其中 payload 是计划 JSON 字符串。path 仅供本机访问，关闭记录时传空串。模型的选择必须通过 Go 的候选集校验。
- 请求包含 months、enabled、topic、today、seed 和 minutes。today 为 Android 当地自然日序号，minutes 仅允许 5、10、15。返回 ai 和 steps，单步包含 skill、topic、text 和 pauseMs。nursery 的 text 为空，客户端从本机曲库选歌。设备可以拒绝执行和提前终止。
- `startLessonAudio` 只在授权后对当前内置文字查缓存或合成。`startCachedLessonAudio` 严格离线。共用轮次取消、PCM 回调和过期丢弃机制，提前结束不继续请求。首句合成失败后，本次陪伴不再尝试联网合成。
- `recordLesson` 只接收完成事件，`recentLessons` 返回日期、技能、内置短文或本地儿歌标题、来源与次数，`clearLessons` 清空本地记录。不会将录音、转写或者学习评分入库。
