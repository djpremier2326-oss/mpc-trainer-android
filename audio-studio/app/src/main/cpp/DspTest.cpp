#include "AudioQueue.h"
#include "Dsp.h"
#include "VoiceFx.h"
#include <cassert>
#include <cmath>
#include <cstdio>
#include <thread>
#include <vector>

using namespace smoky;

static void rings() {
    FrameQueue<1, 8> q;
    float in[10]{0,1,2,3,4,5,6,7,8,9}, out[10]{};
    assert(q.push(in, 7) == 7);
    assert(q.pop(out, 5) == 5);
    assert(q.push(in + 7, 3) == 3);
    assert(q.pop(out + 5, 6) == 5);
    assert(std::equal(in, in + 10, out));
    assert(q.pop(out, 1) == 0);
    assert(q.push(in, 10) == 8);
    assert(q.push(in, 1) == 0);
    assert(q.pop(out, 10) == 8);

    constexpr int n = 100000;
    std::thread writer([&] {
        for (int i = 0; i < n; ++i) {
            float v = float(i);
            while (!q.push(&v, 1)) std::this_thread::yield();
        }
    });
    for (int i = 0; i < n; ++i) {
        float v;
        while (!q.pop(&v, 1)) std::this_thread::yield();
        assert(v == float(i));
    }
    writer.join();

    Duplex d;
    float beat[6]{0.25f,0.3f,-0.4f,0.5f,-0.7f,0.2f}, mic[3]{0,0.5f,0};
    for (bool monitor : {false,true}) {
        d.monitoring.store(monitor);
        assert(d.playback.push(beat, 3) == 3);
        assert(d.input(mic, 3));
        d.output(out, 4);
        assert(out[0] == beat[0]);
        assert(out[2] == beat[2] + (monitor ? 0.3f : 0));
        assert(out[6] == 0 && out[7] == 0);
        assert(d.capture.pop(out, 3) == 3);
        assert(std::equal(mic, mic + 3, out));
    }
    assert(d.framesRead.load() == 6 && d.underruns.load() == 2);
}

static Params basic() {
    Params p{};
    p[Mix] = p[Width] = p[EqQ] = 1;
    p[Attack] = 8; p[Release] = 125;
    p[EqHz] = 1500; p[DelayMs] = 50;
    p[Ratio] = 4;
    return p;
}

static void impulseAndSilence() {
    Params p = basic();
    Processor dsp(48000);
    std::vector<float> io(96000);
    io[2] = 0.93f;
    const auto original = io;
    dsp.process(io.data(), io.size()/2, p);
    assert(io == original);
    p[Delay] = 0.5f;
    p[Echo] = 2;
    p[Feedback] = 0.5f;
    dsp.process(io.data(), io.size()/2, p);
    assert(std::abs(io[2+4800] - 0.93f * 0.25f) < 0.001f);
    assert(std::abs(io[3+9600] - 0.93f * 0.125f) < 0.001f);
    assert(io[3+4800] == 0);
    p[Reverb] = 0.8f;
    p[Bypass] = 1;
    io = original;
    dsp.process(io.data(), io.size()/2, p);
    assert(io == original);
    Processor room(48000);
    p[Bypass] = p[Delay] = 0;
    room.process(io.data(), io.size()/2, p);
    assert(io[2] == 0.93f);
    assert(std::any_of(io.begin()+100, io.end(), [](float y){ return y != 0; }));
    Processor fresh(48000);
    std::fill(io.begin(), io.end(), 0.f);
    assert(fresh.process(io.data(), io.size()/2, p) == 0);
}

static void levels() {
    auto p = basic();
    Processor dsp(48000);
    std::vector<float> io(96000, 1.f);
    p[Threshold] = -24;
    dsp.process(io.data(), io.size()/2, p);
    assert(std::abs(io.back() - std::pow(10.f, -18.f/20)) < 0.001f);
    p[Threshold] = 0;
    p[Limiter] = 1;
    p[Ceiling] = -1;
    float hi[]{4,1};
    float peak = dsp.process(hi, 1, p);
    assert(std::abs(peak - std::pow(10.f,-1.f/20)) < 1e-6f);
    assert(hi[0] == 4 * hi[1]);
    p[Limiter] = p[Width] = 0;
    float anti[]{-0.8f,0.8f};
    assert(dsp.process(anti, 1, p) == 0);
    p[Width] = 1;
    p[EqDb] = 6;
    for (size_t i = 0; i < io.size(); ++i)
        io[i] = std::sin(2 * 3.14159265359 * 1500 * (i / 2) / 48000);
    dsp.process(io.data(), io.size()/2, p);
    assert(std::abs(io[48016] - std::pow(10.f, 6.f/20)) < 0.002f);
}

static void boundary(int rate) {
    Processor offline(rate), live(rate);
    auto p = basic();
    p[Reverb] = p[Chorus] = p[Crush] = p[Wow] = p[DeEss] = p[Bands] = 0.2f;
    p[Feedback] = p[Punch] = p[Delay] = p[Drive] = p[Tremolo] = 0.6f;
    p[Threshold] = -20; p[Gate] = -60; p[Speed] = 1.2f;
    p[EqDb] = -3; p[G0] = 6; p[G7] = -2; p[LowDb] = 1; p[HighDb] = 2;
    p[HpHz] = 70; p[LpHz] = 14300; p[Notch] = 60;
    p[Ceiling] = -2; p[Limiter] = 1; p[DelayMs] = 42.735f;
    std::vector<float> a(2 * rate);
    for (int i = 0; i < rate; ++i) a[i] = std::sin(i * 0.06f);
    auto b = a;
    const auto peak = offline.process(a.data(), rate, p);
    assert(peak > 0.001f && peak < 0.795f);
    int n = 0;
    while (n < rate) {
        const int count = std::min((n * 7) % 2048 + 1, rate - n);
        live.process(b.data() + n*2, count, p);
        n += count;
    }
    assert(a == b);
    for (float v : b) assert(std::isfinite(v) && std::abs(v) <= peak);
}

static void voiceAndTexture() {
    constexpr int rate = 48000;
    PitchTracker detector;
    float ratio = 0;
    for (int i=0; i<rate; ++i) {
        float value = 0.3f * std::sin(6.28318530718 * 451 * i / rate);
        ratio = detector.feed(value,rate,0,1,1);
    }
    assert(std::abs(451*ratio - 440) < 1.f);
    auto p = basic();
    p[Harmony] = 1;
    p[Interval] = 12;
    std::vector<float> io(2 * rate);
    for (int i=0; i<rate; ++i)
        io[i*2] = 0.15f * std::sin(6.28318530718 * 440 * i / rate);
    Processor octave(rate);
    octave.process(io.data(),rate,p);
    float target=0, wrong=0;
    for (int i=rate/2; i<rate; ++i) {
        target += io[2*i] * std::sin(6.28318530718 * 880 * i / rate);
        wrong += io[2*i] * std::sin(6.28318530718 * 660 * i / rate);
    }
    assert(std::abs(target)>900 && std::abs(wrong)<1);
    for (int mode : {3,4}) {
        p[Modulation] = mode;
        p[Chorus] = 0.5f;
        p[Speed] = 5.f;
        p[Hiss] = p[Vinyl] = p[Decimation] = p[Doubler] = p[Tune] = 0.3f;
        p[Expansion] = -48;
        p[Denoise] = -60;
        p[Room] = 3;
        p[Reverb] = 0.5f;
        p[Formant] = -4;
        auto b = io;
        Processor one(rate), two(rate);
        one.process(io.data(),rate,p);
        for (int i=0; i<rate; i+=320) two.process(&b[i*2],320,p);
        assert(io == b);
        for (float v : io) assert(std::isfinite(v));
    }
}

int main() {
    rings();
    impulseAndSilence();
    levels();
    voiceAndTexture();
    for (int rate : {44100, 48000, 96000}) boundary(rate);
    std::puts("PASS: ring wrap, concurrent SPSC, duplex isolation, monitor, underrun, impulse,"
              " silence, delay, reverb, bypass, compressor, limiter, width, EQ, pitch and texture,"
              " offline/block identity at 44100/48000/96000 Hz");
}
