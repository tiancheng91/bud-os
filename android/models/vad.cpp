#include <jni.h>
#include <cstdint>
#include <cstddef>
#include "ten_vad.h"

constexpr int hop = 256;
extern "C" JNIEXPORT jlong JNICALL
Java_net_appsvc_bud_voice_NativeVad_create(JNIEnv*, jobject, jfloat threshold) {
    ten_vad_handle_t h = nullptr;
    if (ten_vad_create(&h, hop, threshold) != 0) return 0;
    return reinterpret_cast<jlong>(h);
}

extern "C" JNIEXPORT jfloat JNICALL
Java_net_appsvc_bud_voice_NativeVad_score(JNIEnv* env, jobject, jlong handle, jshortArray samples) {
    if (!handle || !samples || env->GetArrayLength(samples) != hop) return -1;
    int16_t pcm[hop];
    env->GetShortArrayRegion(samples, 0, hop, pcm);
    if (env->ExceptionCheck()) return -1;
    float p = 0;
    int flag = 0;
    auto h = reinterpret_cast<ten_vad_handle_t>(handle);
    return ten_vad_process(h, pcm, hop, &p, &flag) == 0 ? p : -1;
}

extern "C" JNIEXPORT void JNICALL
Java_net_appsvc_bud_voice_NativeVad_release(JNIEnv*, jobject, jlong handle) {
    auto h = reinterpret_cast<ten_vad_handle_t>(handle);
    if (h) ten_vad_destroy(&h);
}
