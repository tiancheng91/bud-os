# Go、Android 和语音服务契约

## 轮次

生命周期为 Mobile.init(mockYaml, callback) → Engine.startTurn(递增 Long) → 输入 → 收到事件 → cancel 或自动结束 → close。配置调用 configure(yaml, bindings, credentialsJSON, audio, text, private)，最后三个布尔值来自本地授权。凭据参数是仅存在于内存的引用和值映射。传入 init 的默认配置应使用 config/mock.yaml。配置校验失败时保留当前版本，成功只影响后续新轮，切换清空历史。撤销权限应立即 close 并重新初始化本地配置。

| 输入 | 契约 |
| --- | --- |
| SubmitWav | 每轮一次。44 字节标准 RIFF 头，PCM16LE 单声道 16 kHz，非空且最多 15 秒。拒绝任意附加区块 |
| PushPCM → FinishInput | 2pass 专用。每次 1–10 个 20 ms 帧，每帧 640 字节。队列 24 条，满即取消。只结束发送一次，继续接收校正 |
| SubmitText | 整句模式的诊断输入。适合验证文字问答、播放器动作、异常和取消 |
| OnEvent | JSON 字符串，包含 session_id、turn_id、seq、type、payload。识别只向当前轮分发。partial、corrected 只显示。完整 final 最多一次 |
| OnPCM | turn ID 和 PCM16LE 单声道 24 kHz 字节块。适配器将跨 HTTP 块的半个采样点拼齐，残缺尾字节报错。当前 APK 为静音夹具，未接 AudioTrack |
| command → SubmitToolResult | 仅白名单。每轮最多一次只读查库和一次物理动作，command_id 去重，回执只收一次，等待最多 3 秒。模型最多 3 步。返回 pending 不代表已经播出 |
| Cancel / Close | 清除当前轮引用，取消 context，结束 WebSocket，拒绝旧 ID。Kotlin 主线程处理回调前复查 ID。休眠或关麦销毁引擎，最多 6 轮内存问答，不落盘 |

总轮次截止 35 秒。HTTP 单次 20 秒。Android 本地 TEN VAD 只处理唤醒或主动会话内的音频，初次等待 5 秒，追问等待 8 秒。最短语音 160 ms，尾静音 640 ms，单次窗口最长 15 秒，超时未断句即丢弃。只送出第一段完整 WAV，不根据中间结果执行命令。故事互动单独使用本地持续音量检测。当前问答为固定测试文本，模拟结果不会把噪声当作有效语音延长默认 900 秒时钟。

## 服务选择和隐私

- config/deepseek.yaml 展示正式配置结构。省略 DeepSeek ASR/TTS protocol 时补 v0.4 默认协议。原厂主机固定，凭据只通过 deepseek.key_ref 提供。DeepSeek 整句 POST /v1/tools/asr，仅传 file。合成 POST /v1/tools/tts，字段 text、voice_id、format=pcm，无模型字段。聊天使用 /chat/completions 和 deepseek-flash。实际请求由 Fantasy 生成，带 stream=true、thinking.type=disabled。无自动重试。
- config/private-http.yaml 和 private-ws.yaml 展示两种 ASR，TTS 示例选局域网 Serena。两版本均为独立示例，连续切换时需递增 revision。服务绑定示例见 bindings.example.yaml。私有服务要求本地配对 HTTPS 或 WSS 与独立设备令牌，拒绝与云端密钥同名或同值。私有语音不等于私有问答，仍需单独授权聊天。可把 chat 改为 mock，或以本地配对的 openaicompat、chat-completions、model、endpoint_ref 配置兼容服务，后者使用基础 URL。
- 生产部署的 Qwen3-TTS 模型由局域网端点映射。LAN TTS 声音由 voice_id 选择，服务负责重采样。FunASR 整句 /v1/audio/transcriptions 上传 file、model、response_format=verbose_json。各私有协议的路径来自绑定。未选择的模型无探活、无回退。
- config.Remote.Fetch 接收家长本地指定地址，ETag、3 秒、64 KiB，不跟随重定向。远程 YAML 仅含 schema、递增 revision、可选 profile。HTTPS 的 profile 是本地 Approved 映射中预审通过的整套选择，显式 Override 优先。示例见 config/remote.yaml。HTTP 仅接受显式同意的私网 IP 和非敏感版本刷新，不得选择服务组合。不会下发授权、麦克风开关、URL 或密钥。远端拉取目前是 Go 配置组件，尚无 Android 导入、远程刷新、持久回滚。家长入口单独管理本机 DeepSeek 测试凭据，使用 Android Keystore 和 AES-GCM，未与线上调用接通。调试包声明 INTERNET，只对家长主动开启的家庭 Wi-Fi 服务开放临时端口。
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
