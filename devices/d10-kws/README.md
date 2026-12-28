# D10 experimental keyword spotters

Available in D10 test and release builds. Sherpa is still the default. No voice recordings are included. The JNI implementation consumes 320 signed 16 kHz mono PCM samples per call. It runs one model at a time. The native detector uses four-score smoothing.

* F2 is archived for training reference only and excluded from both APKs. It uses microWakeWord Inception weights with batch normalization folded into convolutions. Weight layout follows the temporal convolutions, then the 36 by 16 dense head. The frontend is built from the unchanged pymicro-features 2.0.2 source archive (Apache 2.0, includes TensorFlow microfrontend and Kiss FFT). Source https://pypi.org/project/pymicro-features/2.0.2/ and https://github.com/kahrendt/microWakeWord .
* Pinyin uses the original WeKWS example checkpoint from https://modelscope.cn/models/iic/speech_charctc_kws_phone-xiaoyun/files (train/base.pt, Apache 2.0). Build extracts only fixed-size numeric tensor storage after SHA-256 verification. No pickle loading. Decoder sums ni, hao and ya homophones, using a blank between repeated ya syllables. The 0.32 operating point is experimental and was chosen after inspecting the regression set.
* Use HOST_TEST=1 bash devices/d10-kws/build.sh /tmp/budwake for host replay. Records start with a big-endian 32-bit number of frames followed by big-endian PCM16. Output is one native float score per frame. Each record resets the detector.

Verify latency, power and false alarms on real hardware before changing the default.
