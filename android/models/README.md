# 芽芽 119
FunASR 中文 FSMN 基模经「你好芽芽」CTC 微调，权重为原版 70% 和第 10 轮近音训练版 30% 的单网络插值。yaya119.bin 依次保存 CMVN 和各层 FP32 参数。上游 FunASR 和模型许可随包分发。训练音频及训练检查点不进入客户端。

输入为 16 kHz 单声道有符号 PCM16，每帧 320 个采样点。原生检测器使用四帧平滑，NativeWake 按 0.5609829425811768 判定。Sherpa 仅负责后续问答的 TEN-VAD。可用 bash android/models/build.sh out/wake host 构建回放工具。
