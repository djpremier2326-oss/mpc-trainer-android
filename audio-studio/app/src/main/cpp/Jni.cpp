#include "Dsp.h"
#include <jni.h>
#include <new>

#define DSP_JNI(name) JNICALL Java_studio_smoky_Native_##name

extern "C" JNIEXPORT jlong DSP_JNI(allocate)(JNIEnv *, jobject, jint rate) {
    if (rate < 8000 || rate > 192000) return 0;
    try {
        return reinterpret_cast<jlong>(new smoky::Processor(rate));
    } catch (const std::bad_alloc &) {
        return 0;
    }
}

extern "C" JNIEXPORT jfloat DSP_JNI(process)(JNIEnv *env, jobject, jlong handle, jfloatArray samples,
                                            jint frames, jfloatArray parameters) {
    if (!handle || !samples || frames < 1 || frames > env->GetArrayLength(samples) / 2 ||
        !parameters || env->GetArrayLength(parameters) != smoky::ParameterCount) return 0;
    smoky::Params params;
    env->GetFloatArrayRegion(parameters, 0, smoky::ParameterCount, params.data());
    auto *data = env->GetFloatArrayElements(samples, nullptr);
    if (!data) return 0;
    float peak = 0;
    try {
        peak = reinterpret_cast<smoky::Processor *>(handle)->process(data, frames, params);
    } catch (const std::bad_alloc &) {
        env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"), "Smoky FX");
    }
    env->ReleaseFloatArrayElements(samples, data, 0);
    return peak;
}

extern "C" JNIEXPORT void DSP_JNI(release)(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<smoky::Processor *>(handle);
}
