# BudOS 静态课程语音

默认使用 speech-2.8-turbo、温暖少女、0.9 倍速和单声道 Ogg Opus 16 kbps VBR。首次生成前可调整 config.json。请确认音色和音频的分发授权。示例在仓库根目录运行，Python 3.10+，合成需要带 libopus 的 FFmpeg。

## 课程维护

1. 修改 courses/starter/*.tsv 或常规课程。运行 `python3 scripts/sync_course_tts.py` 预览。源文件变化会自动重建 catalog.json，需项目使用的 kotlinc、JDK、Go 和 SQLite 的编译依赖。已有快照未变时仅需 Python。
2. 检查 budos_voice/plan.csv。ready 可复用，missing 缺少音频，retired 是已移除的台词，untracked 是未登记文件。音频 ID 为实际朗读原文的 UTF-8 SHA-256，标点变化也会生成新 ID。同一句在多个活动中只合成一次。
3. 运行 `python3 scripts/sync_course_tts.py --run` 仅为缺失且没有缓存的台词调用付费 API，并生成 ZIP。密钥用 MINIMAX_API_KEY 或终端隐藏输入，不上传到 CI。中断后保持目录和配置不变重跑。请求结果不明时核对账单后再使用 --retry-uncertain。
4. 提交 catalog.json、config.json、manifest.json 和 audio/*.opus。不要提交本地 WAV、密钥或 ZIP。旧音频默认保留供复用，不进 ZIP。确认废弃后可手动删除对应的清单条目和文件。
5. 运行 `python3 scripts/sync_course_tts.py --check` 查看覆盖率。--strict 遇缺失、过期或未登记项时失败。CI 始终重新运行 Kotlin 和 Go 导出器并检查快照，数据损坏或配置冲突会失败。缺音频仅警告，允许先提交课程。CI 不调用 MiniMax。

## 独立生成与交接

- `python3 scripts/sync_course_tts.py --standalone sync_course_tts.py` 导出带当前台词和默认配置的单文件脚本。独立版默认使用当前目录下的 budos_voice/voice，保留这个目录即可增量生成。换机器时先用 --import-zip 导入上一版完整 ZIP。独立版不会自行从网络更新课程。
- `python3 scripts/sync_course_tts.py --import-zip 上一版.zip` 支持原先的 BudOS 1.1.2 ZIP，只导入当前课程需要且未登记或缺失的同配置音频，核对文件摘要。导入后运行 --run 补齐，或 --pack 仅离线打包。
- 试听用 --demo。正式使用其他音色时把完整 ID 写入 config.json，或每次传相同的 --voice。旧 HD 包须指定 --model speech-2.8-hd，切换模型或音色请用不同 --dest 目录，避免混用。重新生成前核对费用。
- 语音生成清单与安装包分开维护。本工具不改变 Android 播放顺序。首次实际音频交付后再接入客户端。

## 覆盖范围

scripts/CourseText.kt 调用客户端的 spokenText，覆盖中英文、翻面与积木数量。agent/cmd/course-text 遍历 ForAge 和 Plan 的主题、月龄及种子奇偶两种说法。扩展包、用户歌曲和动态聊天不纳入。新增交互状态或随机分支时同步扩展枚举器。可用 `python3 scripts/export_course_tts.py` 强制重新生成。
