#include "AudioQueue.h"
#include <aaudio/AAudio.h>
#include <jni.h>
#include <memory>
#include <time.h>

namespace {
struct Streams {
    smoky::Duplex buffers;
    std::atomic<int> error{0};
    AAudioStream *input = nullptr, *output = nullptr;
    int rate = 48000;
    uint64_t played = 0;
    uint32_t queueMax = 2048;

    ~Streams() {
        // Closing on the owning worker, never in the error or data callbacks.
        for (auto *s : {input, output}) if (s) {
            AAudioStream_requestStop(s);
            AAudioStream_close(s);
        }
    }

    static aaudio_data_callback_result_t render(AAudioStream *, void *user, void *data, int32_t n) {
        auto &b = static_cast<Streams *>(user)->buffers;
        b.output(static_cast<float *>(data), n);
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    static aaudio_data_callback_result_t capture(AAudioStream *, void *user, void *data, int32_t n) {
        auto &s = *static_cast<Streams *>(user);
        if (!s.buffers.input(static_cast<const float *>(data), n)) {
            s.error.store(AAUDIO_ERROR_OUT_OF_RANGE);
            return AAUDIO_CALLBACK_RESULT_STOP;
        }
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    static void failed(AAudioStream *, void *user, aaudio_result_t result) {
        static_cast<Streams *>(user)->error.store(result);
    }

    int open(bool mic, int id, int frames) {
        AAudioStreamBuilder *builder = nullptr;
        int code = AAudio_createStreamBuilder(&builder);
        if (code != AAUDIO_OK) return code;
        AAudioStreamBuilder_setDirection(builder, mic ? AAUDIO_DIRECTION_INPUT : AAUDIO_DIRECTION_OUTPUT);
        if (id > 0) AAudioStreamBuilder_setDeviceId(builder, id);
        AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
        AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
        AAudioStreamBuilder_setSampleRate(builder, rate);
        AAudioStreamBuilder_setChannelCount(builder, mic ? 1 : 2);
        AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_FLOAT);
        if (mic) {
            AAudioStreamBuilder_setInputPreset(builder, AAUDIO_INPUT_PRESET_VOICE_RECOGNITION);
        } else {
            AAudioStreamBuilder_setUsage(builder, AAUDIO_USAGE_MEDIA);
            AAudioStreamBuilder_setContentType(builder, AAUDIO_CONTENT_TYPE_MUSIC);
        }
        AAudioStreamBuilder_setDataCallback(builder, mic ? capture : render, this);
        AAudioStreamBuilder_setErrorCallback(builder, failed, this);
        auto &s = mic ? input : output;
        code = AAudioStreamBuilder_openStream(builder, &s);
        AAudioStreamBuilder_delete(builder);
        if (code != AAUDIO_OK) return code;
        if (AAudioStream_getFormat(s) != AAUDIO_FORMAT_PCM_FLOAT ||
            AAudioStream_getChannelCount(s) != (mic ? 1 : 2) ||
            AAudioStream_getSampleRate(s) != rate) return AAUDIO_ERROR_INVALID_FORMAT;
        if (!mic) {
            AAudioStream_setBufferSizeInFrames(s, frames);
            queueMax = std::clamp(std::max(frames * 3, 3 * AAudioStream_getFramesPerBurst(s)), 1024, 32768);
        }
        return AAUDIO_OK;
    }
};

// Only the I/O worker owns this instance. Callbacks hold a stable pointer until close.
std::unique_ptr<Streams> streams;
}

#define JNI_AUDIO(name) JNICALL Java_studio_smoky_Native_##name

extern "C" JNIEXPORT jint JNI_AUDIO(open)(JNIEnv *, jobject, jboolean record, jint inId, jint outId,
                                         jint frames, jint rate) {
    streams.reset();
    if (frames < 1 || frames > 32768 || rate < 8000 || rate > 192000) return AAUDIO_ERROR_ILLEGAL_ARGUMENT;
    auto s = std::make_unique<Streams>();
    s->rate = rate;
    int code = s->open(false, outId, frames);
    if (code == AAUDIO_OK && record) code = s->open(true, inId, frames);
    if (code == AAUDIO_OK) streams = std::move(s);
    return code;
}

extern "C" JNIEXPORT void JNI_AUDIO(setMonitor)(JNIEnv *, jobject, jboolean enabled) {
    if (streams && streams->input) streams->buffers.monitoring.store(enabled);
}

extern "C" JNIEXPORT jint JNI_AUDIO(start)(JNIEnv *, jobject) {
    if (!streams) return AAUDIO_ERROR_INVALID_STATE;
    if (streams->input) {
        const int result = AAudioStream_requestStart(streams->input);
        if (result != AAUDIO_OK) return result;
    }
    return AAudioStream_requestStart(streams->output);
}

extern "C" JNIEXPORT void JNI_AUDIO(close)(JNIEnv *, jobject) { streams.reset(); }

extern "C" JNIEXPORT jint JNI_AUDIO(write)(JNIEnv *env, jobject, jfloatArray src, jint n, jint offset) {
    if (!streams || !src || n < 0 || offset < 0 || offset > env->GetArrayLength(src) / 2 - n) return 0;
    float data[4096];
    n = std::min(n, 2048);
    env->GetFloatArrayRegion(src, offset * 2, n * 2, data);
    return streams->buffers.playback.push(data, n, streams->queueMax);
}

extern "C" JNIEXPORT jint JNI_AUDIO(read)(JNIEnv *env, jobject, jfloatArray dst, jint n) {
    if (!streams || !dst || n < 0 || n > env->GetArrayLength(dst)) return 0;
    float data[4096];
    int count = streams->buffers.capture.pop(data, std::min(n, 4096));
    if (count) env->SetFloatArrayRegion(dst, 0, count, data);
    return count;
}

extern "C" JNIEXPORT jlong JNI_AUDIO(played)(JNIEnv *, jobject) {
    if (!streams) return 0;
    // The worker polls frequently, so unwrap a single rollover without a 64-bit callback atomic.
    streams->played += streams->buffers.framesRead.load() - uint32_t(streams->played);
    return streams->played;
}

extern "C" JNIEXPORT jint JNI_AUDIO(error)(JNIEnv *, jobject) {
    return streams ? streams->error.load() : AAUDIO_ERROR_INVALID_STATE;
}

extern "C" JNIEXPORT jint JNI_AUDIO(xruns)(JNIEnv *, jobject) {
    if (!streams) return 0;
    int count = streams->buffers.underruns.load();
    for (auto *s : {streams->input, streams->output}) if (s)
        count += std::max(0, AAudioStream_getXRunCount(s));
    return count;
}

extern "C" JNIEXPORT jint JNI_AUDIO(inputId)(JNIEnv *, jobject) {
    return streams && streams->input ? AAudioStream_getDeviceId(streams->input) : 0;
}

extern "C" JNIEXPORT jint JNI_AUDIO(outputId)(JNIEnv *, jobject) {
    return streams ? AAudioStream_getDeviceId(streams->output) : 0;
}

extern "C" JNIEXPORT jint JNI_AUDIO(latency)(JNIEnv *, jobject) {
    if (!streams || !streams->input) return 0;
    int64_t inPos, inTime, outPos, outTime;
    if (AAudioStream_getTimestamp(streams->input, CLOCK_MONOTONIC, &inPos, &inTime) != AAUDIO_OK ||
        AAudioStream_getTimestamp(streams->output, CLOCK_MONOTONIC, &outPos, &outTime) != AAUDIO_OK) return 0;
    // Convert timestamps to a common clock, compare time of frame zero in either stream.
    auto delta = (outTime - inTime) * (streams->rate / 1e9) + (inPos - outPos);
    return delta > -streams->rate && delta < streams->rate ? int(delta) : 0;
}
