# BudOS 静态课程语音

默认使用 speech-2.8-turbo、温暖少女、0.9 倍速和单声道 Ogg Opus 16 kbps VBR。首次生成前可调整 config.json。请确认音色和音频的分发授权。示例在仓库根目录运行，Python 3.10+，合成需要带 libopus 的 FFmpeg。

## 课程维护

1. 修改 courses/starter/*.tsv 或常规课程。运行 `python3 scripts/sync_course_tts.py` 预览。源文件变化会自动重建 catalog.json，需项目使用的 kotlinc、JDK、Go 和 SQLite 的编译依赖。已有快照未变时仅需 Python。
2. 检查 budos_voice/plan.csv。ready 可复用，missing 缺少音频，retired 是已移除的台词，untracked 是未登记文件。音频 ID 为实际朗读原文的 UTF-8 SHA-256，标点变化也会生成新 ID。同一句在多个活动中只合成一次。
3. 运行 `python3 scripts/sync_course_tts.py --run` 仅为缺失且没有缓存的台词调用付费 API，并生成 ZIP。密钥用 MINIMAX_API_KEY 或终端隐藏输入，不上传到 CI。中断后保持目录和配置不变重跑。请求结果不明时核对账单后再使用 --retry-uncertain。
4. 检查输出 ZIP 后将其复制到 courses/voice/starter.zip 并随 catalog.json 和 config.json 提交。只保留这个固定文件名，禁止提交本地缓存、WAV、密钥或重复的版本包。旧音频留在本地工作目录供复用。仓库版默认从 starter.zip 恢复到 budos_voice/voice，不要在已有同名录音的工作目录中混用不同批次。
5. 运行 `python3 scripts/sync_course_tts.py --check` 查看覆盖率。--strict 遇缺失、过期或未登记项时失败。CI 始终重新运行 Kotlin 和 Go 导出器并检查快照，数据损坏或配置冲突会失败。缺音频仅警告，允许先提交课程。CI 不调用 MiniMax。

## 独立生成与交接

- `python3 scripts/sync_course_tts.py --standalone sync_course_tts.py` 导出带当前台词和默认配置的单文件脚本。独立版默认使用当前目录下的 budos_voice/voice，保留这个目录即可增量生成。换机器时先用 --import-zip 导入上一版完整 ZIP。独立版不会自行从网络更新课程。
- `python3 scripts/sync_course_tts.py --import-zip 上一版.zip` 支持原先的 BudOS 1.1.2 ZIP，只导入当前课程需要且未登记或缺失的同配置音频，核对文件摘要。导入后运行 --run 补齐，或 --pack 仅离线打包。
- 试听用 --demo。正式使用其他音色时把完整 ID 写入 config.json，或每次传相同的 --voice。旧 HD 包须指定 --model speech-2.8-hd，切换模型或音色请用不同 --dest 目录，避免混用。重新生成前核对费用。
- 构建时从 starter.zip 提取通过校验的 Opus，APK 无压缩存储供 openFd 直接播放。内置课程和配音合计上限 5,000,000 字节。更新语音时需同步替换 starter.zip，构建会拒绝台词缺失、过期或音色不一致的包。

## 覆盖范围

scripts/CourseText.kt 调用客户端的 spokenText，覆盖中英文、翻面与积木数量。agent/cmd/course-text 遍历 ForAge 和 Plan 的主题、月龄及种子奇偶两种说法。扩展包、用户歌曲和动态聊天不纳入。新增交互状态或随机分支时同步扩展枚举器。可用 `python3 scripts/export_course_tts.py` 强制重新生成。
