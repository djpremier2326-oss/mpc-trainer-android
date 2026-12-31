#include "Dsp.h"
#include "VoiceFx.h"
#include <cstdint>
#include <algorithm>
#include <cmath>
#include <vector>

namespace smoky {
namespace {
constexpr float pi = 3.14159265359f;

float db(float v) { return std::pow(10.f, v / 20.f); }
float clean(float value) {
    return std::isfinite(value) && std::abs(value) >= 1e-25f ?
           std::clamp(value, -256.f, 256.f) : 0.f;
}
float follow(float value, float &env, float attack, float release) {
    env += (value - env) * (value > env ? attack : release);
    if (env < 1e-25f) env = 0;
    return env;
}

enum Kind { Peak, HighPass, LowPass, Reject, LowShelf, HighShelf };

// Normalized biquad in transposed direct form II. Each band has two channel histories.
struct Biquad {
    float b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0;
    float z1[2]{}, z2[2]{};
    bool active = false;

    void configure(Kind kind, int rate, float hz, float gain, float q = 0.707107f) {
        if (hz <= 0 || (gain == 0 && (kind == Peak || kind == LowShelf || kind == HighShelf))) {
            *this = {};
            return;
        }
        active = true;
        const double w = (2 * double(pi) / rate) * std::clamp(hz, 20.f, 0.47f * rate);
        const double c = std::cos(w);
        const double alpha = std::sin(w) / (2 * std::clamp(q, 0.1f, 20.f));
        const double a = std::pow(10., std::clamp(gain, -24.f, 24.f) / 40.);
        double norm = 1 + alpha;
        a1 = b1 = -2 * c;
        a2 = 1 - alpha;
        switch (kind) {
            case Peak:
                norm = 1 + alpha / a;
                a2 = 1 - alpha / a;
                b0 = 1 + alpha * a;
                b2 = 1 - alpha * a;
                break;
            case HighPass:
                b0 = b2 = (1 + c) / 2;
                b1 = -2 * b0;
                break;
            case LowPass:
                b0 = b2 = (1 - c) / 2;
                b1 = 2 * b0;
                break;
            case Reject:
                b0 = b2 = 1;
                break;
            case LowShelf:
            case HighShelf: {
                const double s = kind == LowShelf ? 1 : -1;
                const double k = 2 * std::sqrt(a) * alpha;
                const double v = (a + 1) - s * (a - 1) * c;
                const double u = (a + 1) + s * (a - 1) * c;
                b0 = a * (v + k);
                b1 = 2 * a * (s * (a - 1) - (a + 1) * c);
                b2 = a * (v - k);
                norm = u + k;
                a1 = -2 * (s * (a - 1) + (a + 1) * c);
                a2 = u - k;
                break;
            }
        }
        b0 /= norm; b1 /= norm; b2 /= norm; a1 /= norm; a2 /= norm;
    }
    float tick(float x, int channel) {
        float y = b0 * x + z1[channel];
        z1[channel] = clean(b1 * x - a1 * y + z2[channel]);
        z2[channel] = clean(b2 * x - a2 * y);
        return clean(y);
    }
};

// Circular delay with linear interpolation for modulation and tape flutter.
struct Line {
    std::vector<float> data;
    int pos = 0;
    float damp = 0;
    void size(int n) {
        if (n != int(data.size())) {
            data.assign(n, 0.f);
            pos = 0;
            damp = 0;
        }
    }
    void push(float x) {
        data[pos] = clean(x);
        if (++pos == int(data.size())) pos = 0;
    }
    float tap(float frames) const {
        int whole = int(frames);
        int i = pos - whole;
        if (i < 0) i += int(data.size());
        const int j = i == 0 ? int(data.size()) - 1 : i - 1;
        return data[i] + (frames - whole) * (data[j] - data[i]);
    }
    float comb(float in, float feedback, float damping) {
        float x = data[pos];
        damp = clean(damp + damping * (x - damp));
        push(in + feedback * damp);
        return x;
    }
    float scatter(float in) {
        const float out = data[pos] - 0.55f * in;
        push(in + 0.55f * out);
        return out;
    }
};

struct ReverbNetwork {
    Line combs[4], diffusion[2];
    bool spring = false;
    float dispersive[14]{};
    float feedback = 0, damping = 0;
    void configure(int rate, int space, int channel) {
        constexpr float times[] = {23.9f, 30.1f, 34.3f, 39.7f};
        constexpr float scales[] = {0.64f, 1.53f, 0.95f, 0.86f};
        constexpr float reflections[] = {0.60f, 0.83f, 0.76f, 0.80f};
        constexpr float brightness[] = {0.66f, 0.42f, 0.87f, 0.74f};
        spring = space == 3;
        feedback = reflections[space];
        damping = brightness[space];
        float f = scales[space] * rate * 0.001f;
        for (int i = 0; i < 4; ++i) combs[i].size(int(f * (times[i] + channel * 0.61f)));
        diffusion[0].size(int(5.41f * f));
        diffusion[1].size(int(1.67f * f));
    }
    float tick(float x) {
        if (spring) {
            // Series all-pass sections give different frequencies different flight times.
            for (float &z : dispersive) {
                const float y = z - .82f*x;
                z = clean(x + .82f*y);
                x = y;
            }
        }
        float wet = 0;
        for (auto &line : combs) wet += line.comb(x, feedback, damping);
        for (auto &line : diffusion) wet = line.scatter(wet);
        return wet * 0.25f;
    }
};

struct BandState {
    float low = 0, mid = 0, env[3]{};
    float process(float x, float a, float b, float amount, float attack, float release, float denoise) {
        low = clean(low + a * (x - low));
        mid = clean(mid + b * (x - mid));
        float parts[3] = {low, mid - low, x - mid};
        float result = 0;
        for (int i = 0; i < 3; ++i) {
            float level = follow(std::abs(parts[i]), env[i], attack, release);
            float threshold = i == 0 ? 0.22f : (i == 1 ? 0.14f : 0.08f);
            float gain = level > threshold ? std::sqrt(threshold / level) : 1.f;
            float suppress = denoise > 0 ? std::min(1.f, level / denoise) : 1.f;
            result += parts[i] * (1 + amount * (gain - 1)) * suppress;
        }
        return result;
    }
};

float saturate(float x, float amount, int kind) {
    float v = x * (1 + 8 * amount);
    switch (kind) {
        case 1: return std::tanh(v + 0.3f) - std::tanh(0.3f);
        case 2: return std::clamp(v, -1.f, 1.f);
        case 3: return v / (1 + std::abs(v));
        default: return std::tanh(v);
    }
}
}

struct Processor::State {
    explicit State(int sampleRate) : rate(sampleRate) {}
    const int rate;
    Biquad filters[20];
    float phaser[2][4]{};
    float expansionLevel = 0, dust = 0, tape[2]{}, held[2]{};
    int holdCounter = 0;
    uint32_t seed = 0x4ab1693u;
    float random() {
        seed = 1664525u * seed + 1013904223u;
        return (seed >> 8) * (1.f / 8388608.f) - 1;
    }
    PitchTracker detector;
    PitchVoice tune[2], harmony[2];
    Line pitch[2];
    float correction = 1;
    BandState bands[2];
    ReverbNetwork reverb[2];
    Line delay[2], mod[2];
    float envelope = 0, gateGain = 0, limitGain = 1, fast = 0, slow = 0;
    float deEssLow[2]{}, deEssGain = 0;
    float phases[2]{};
    Params last{};
    bool changed = true;

    void update(const Params &p) {
        if (!changed && p == last) return;
        changed = false;
        last = p;
        filters[0].configure(HighPass, rate, p[HpHz], 0);
        filters[1].configure(LowPass, rate, p[LpHz], 0);
        filters[2].configure(Peak, rate, p[EqHz], p[EqDb], p[EqQ]);
        filters[3].configure(Reject, rate, p[Notch], 0, 7);
        filters[4].configure(LowShelf, rate, 130, p[LowDb]);
        filters[5].configure(HighShelf, rate, 6200, p[HighDb]);
        for (int i = 0; i < 8; ++i) filters[6+i].configure(Peak, rate, 62.5f * (1 << i), p[G0+i], 1.4f);
        constexpr float vowels[] = {620, 1430, 2690};
        const float ratio = std::exp2(p[Formant]/12);
        for (int i=0; i<3; ++i) {
            const float boost = std::min(6.f, std::abs(p[Formant]) * 2);
            filters[14+2*i].configure(Peak, rate, vowels[i], -boost, 3.4f);
            filters[15+2*i].configure(Peak, rate, vowels[i]*ratio, boost, 3.4f);
        }
        for (int ch = 0; ch < 2; ++ch) {
            if (p[Tune] || p[Harmony] || p[Doubler]) pitch[ch].size(rate/16);
            if (p[Reverb] > 0) reverb[ch].configure(rate, int(p[Room]), ch);
            if (p[Delay] > 0) delay[ch].size(rate * 2 + 2);
            else delay[ch] = {};
            if (!p[Reverb]) reverb[ch] = {};
            if (p[Chorus] > 0 || p[Wow] > 0) mod[ch].size(rate / 16);
        }
    }

    float smooth(float ms) const { return 1.f - std::exp(-1000.f / (ms * rate)); }

    float process(float *data, size_t frames, Params p) {
        for (float &v : p) if (!std::isfinite(v)) v = 0;
        for (int i : {Reverb, Delay, Drive, Mix, Chorus, Crush, Wow, Tremolo, DeEss, Punch, Bands,
                      Hiss, Vinyl, Decimation, Doubler, Harmony, Tune})
            p[i] = std::clamp(p[i], 0.f, 1.f);
        float peak = 0;
        if (p[Bypass] || !p[Mix]) {
            for (size_t i = 0; i < frames * 2; ++i) {
                data[i] = clean(data[i]);
                peak = std::max(peak, std::abs(data[i]));
            }
            return peak;
        }
        p[Room] = std::clamp(p[Room], 0.f, 3.f);
        p[Formant] = std::clamp(p[Formant], -12.f, 12.f);
        update(p);
        const int key = int(std::clamp(p[Root],0.f,11.f));
        const int scale = int(std::clamp(p[Scale],0.f,2.f));
        const int reduction = 1 + int(p[Decimation]*15.99f);
        const float interval = std::exp2(std::clamp(p[Interval],-12.f,12.f)/12);
        const float expansion = db(std::clamp(p[Expansion], -90.f, 0.f));
        const float noiseFloor = p[Denoise] < 0 ? db(std::clamp(p[Denoise], -90.f, -12.f)) : 0;
        const float glide = smooth(10.f);
        const int shape = int(std::clamp(p[DriveType], 0.f, 3.f));
        const int mode = int(std::clamp(p[Modulation], 0.f, 4.f));
        const int echo = int(std::clamp(p[Echo], 0.f, 3.f));
        const float threshold = db(std::clamp(p[Threshold], -90.f, 0.f));
        const float knee = 1 / std::clamp(p[Ratio], 1.f, 40.f) - 1;
        const float gate = db(std::clamp(p[Gate], -100.f, 0.f));
        const float ceiling = db(std::clamp(p[Ceiling], -24.f, 0.f));
        const float attack = smooth(std::clamp(p[Attack], 0.1f, 200.f));
        const float release = smooth(std::clamp(p[Release], 1.f, 2000.f));
        const float rise = smooth(0.6f), fall = smooth(55);
        const float low = 1 - std::exp(-2 * pi * 200 / rate);
        const float mid = 1 - std::exp(-2 * pi * 3200 / rate);
        const float ess = 1 - std::exp(-2 * pi * 5700 / rate);
        const float speed = std::clamp(p[Speed], 0.03f, 20.f) * 2 * pi / rate;
        const float flutter = 2 * pi * 5.57f / rate;
        const float wait = rate * 0.001f * std::clamp(p[DelayMs], 1.f, 1999.f);
        const float feedback = std::clamp(p[Feedback], 0.f, 0.9f);
        const float quant = std::exp2(15 - 12 * p[Crush]);
        const float width = std::clamp(p[Width], 0.f, 2.f);
        const bool modulated = p[Chorus] || p[Wow];
        for (size_t i = 0; i < frames; ++i) {
            float dry[] = {clean(data[i*2]), clean(data[i*2+1])};
            float x[] = {dry[0], dry[1]};
            for (auto &f : filters) if (f.active) {
                x[0] = f.tick(x[0], 0);
                x[1] = f.tick(x[1], 1);
            }
            if (p[Tune] || p[Harmony] || p[Doubler]) {
                if (p[Tune]) {
                    const float ratio = detector.feed((x[0]+x[1])*.5f,rate,key,scale,p[Tune]);
                    correction += (ratio - correction)*glide;
                } else correction = 1;
                for (int c=0; c<2; ++c) {
                    pitch[c].push(x[c]);
                    if (p[Tune]) x[c] = tune[c].sample(pitch[c],correction,rate);
                    if (p[Harmony]) x[c] += p[Harmony]*harmony[c].sample(pitch[c],interval*correction,rate);
                    if (p[Doubler]) {
                        const float ms = 16 + (c == 0 ? 1 : -1)*3*std::sin(phases[0]);
                        x[c] += p[Doubler]*pitch[c].tap(ms*0.001f*rate);
                    }
                }
            }
            float level = std::max(std::abs(x[0]), std::abs(x[1]));
            float gain = 1;
            if (p[Expansion] < 0)
                gain *= std::min(1.f, follow(level, expansionLevel, rise, release) / expansion);
            if (p[Gate] < 0) gain *= follow(level > gate ? 1 : 0, gateGain, rise, fall);
            if (p[Threshold] < 0 && follow(level, envelope, attack, release) > threshold)
                gain *= std::pow(envelope / threshold, knee);
            if (p[Punch]) {
                follow(level, fast, rise, fall);
                follow(level, slow, attack, release);
                gain *= 1 + p[Punch] * std::clamp((fast - slow) / (slow + 0.01f), -0.75f, 1.f);
            }
            if (p[DeEss]) {
                float s = 0;
                for (int c = 0; c < 2; ++c) {
                    deEssLow[c] = clean(deEssLow[c] + ess * (x[c] - deEssLow[c]));
                    s = std::max(s, std::abs(x[c] - deEssLow[c]));
                }
                follow(std::min(1.f, s * 8), deEssGain, rise, fall);
                for (int c = 0; c < 2; ++c) x[c] -= (x[c] - deEssLow[c]) * p[DeEss] * deEssGain;
            }
            float lfo = 0;
            if (modulated || p[Tremolo] || p[Doubler]) {
                lfo = std::sin(phases[0]);
                phases[0] += speed;
                phases[1] += flutter;
                if (phases[0] > 2*pi) phases[0] -= 2*pi;
                if (phases[1] > 2*pi) phases[1] -= 2*pi;
                gain *= 1 - p[Tremolo] * (0.5f + 0.5f * lfo);
            }
            if (p[Vinyl]) {
                dust = clean(dust * 0.84f);
                if (random() > 1 - 65.f/rate) dust = random()*0.13f;
            }
            if (++holdCounter >= reduction) holdCounter = 0;
            for (int c = 0; c < 2; ++c) {
                float y = x[c] * gain;
                if (p[Bands] || noiseFloor) y = bands[c].process(y, low, mid, p[Bands], attack, release, noiseFloor);
                if (p[Drive]) y += p[Drive] * (saturate(y, p[Drive], shape) - y);
                if (p[Crush]) y = std::round(y * quant) / quant;
                if (reduction > 1) {
                    if (holdCounter == 0) held[c] = y;
                    y = held[c];
                }
                if (p[Hiss]) {
                    const float value = random();
                    tape[c] += 0.3f * (value-tape[c]);
                    y += p[Hiss]*(value-tape[c])*0.016f;
                }
                if (p[Vinyl]) y += dust*p[Vinyl];
                if (modulated) {
                    float d = mode == 1 ? 2.2f + 1.8f*lfo : 13 + (c == 0 ? 4 : -4)*lfo;
                    float wet = mod[c].tap(rate * 0.001f * d);
                    mod[c].push(y + (mode == 1 ? wet * 0.48f * p[Chorus] : 0.f));
                    if (p[Wow]) {
                        float wobble = 4 + p[Wow] * (2.9f*lfo + 0.18f*std::sin(phases[1]));
                        y = mod[c].tap(rate * 0.001f * wobble);
                    }
                    if (mode == 3) {
                        float a = -0.75f + 0.19f*lfo;
                        wet = y;
                        for (float &z : phaser[c]) {
                            const float stage = z + a*wet;
                            z = clean(wet - a*stage);
                            wet = stage;
                        }
                    } else if (mode == 4) {
                        const float direction = c == 0 ? 1.f : -1.f;
                        wet = mod[c].tap((2.5f + direction*1.5f*lfo)*rate*0.001f);
                        wet *= 0.7f + 0.3f*std::cos(phases[0])*direction;
                    }
                    y += (wet - y) * p[Chorus] * (mode == 2 || mode == 4 ? 1.f : 0.5f);
                }
                x[c] = y;
            }
            if (p[Delay]) {
                float wet[] = {delay[0].tap(wait), delay[1].tap(echo == 1 ? 0.75f * wait : wait)};
                for (int c = 0; c < 2; ++c) {
                    float source = echo == 2 ? (c == 0 ? (x[0] + x[1]) * 0.5f : 0.f) : x[c];
                    float v = source + feedback * wet[echo == 2 ? 1-c : c];
                    if (echo == 3) {
                        auto &d = delay[c].damp;
                        d = clean(d + 0.45f * (v - d));
                        v = std::tanh(d);
                    }
                    delay[c].push(v);
                }
                for (int c = 0; c < 2; ++c) x[c] += p[Delay] * wet[c];
            }
            if (p[Reverb]) {
                const float source = (x[0] + x[1]) * 0.5f;
                for (int c = 0; c < 2; ++c) x[c] += p[Reverb] * reverb[c].tick(source);
            }
            float side = (x[0] - x[1]) * 0.5f * (width - 1);
            x[0] += side;
            x[1] -= side;
            for (int c = 0; c < 2; ++c) {
                if (p[Polarity]) x[c] = -x[c];
                x[c] = clean(x[c] * p[Mix] + dry[c] * (1 - p[Mix]));
            }
            // Final linked sample limiter, also protecting the dry branch when enabled.
            if (p[Limiter]) {
                level = std::max(std::abs(x[0]), std::abs(x[1]));
                limitGain = std::min(limitGain + (1 - limitGain) * fall,
                                     level > ceiling ? ceiling / level : 1.f);
                x[0] *= limitGain;
                x[1] *= limitGain;
            }
            data[i*2] = x[0];
            data[i*2+1] = x[1];
            peak = std::max(peak, std::max(std::abs(x[0]), std::abs(x[1])));
        }
        return peak;
    }
};

Processor::Processor(int rate) : state(std::make_unique<State>(rate)) {}
Processor::~Processor() = default;
float Processor::process(float *stereo, size_t frames, const Params &settings) {
    return state->process(stereo, frames, settings);
}
}
