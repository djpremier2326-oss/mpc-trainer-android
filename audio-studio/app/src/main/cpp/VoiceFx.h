#pragma once

#include <algorithm>
#include <array>
#include <cmath>

namespace smoky {
// Monophonic pitch estimate. A box prefilter decimates the detector to about 6 kHz.
// Inspect the strongest early autocorrelation maximum, rejecting weak periodicity.
class PitchTracker {
    std::array<float, 512> history{};
    int index = 0, pending = 0, filled = 0;
    float sum = 0;
    float adjustment = 1;

    static float nearest(float note, int root, int scale) {
        constexpr unsigned major = 0b101010110101;
        constexpr unsigned minor = 0b010110101101;
        int target = int(std::round(note));
        if (scale == 0) return float(target);
        float distance = 12;
        for (int n = int(note)-2; n <= int(note)+3; ++n) {
            unsigned mask = scale == 1 ? major : minor;
            if (!(mask & (1u << ((n-root+120)%12)))) continue;
            if (std::abs(note-n) < distance) {
                target = n;
                distance = std::abs(note-n);
            }
        }
        return float(target);
    }

    float detect(float rate, int key, int scale, float amount) {
        const float *x = history.data() + index;
        float energy = 0;
        for (int i = 0; i < 136; ++i) energy += x[i]*x[i];
        if (energy < 0.0001f) return 1;
        float score[114]{}, top = 0;
        int start = std::max(3, int(rate/900));
        for (int lag = start-1; lag <= 113; ++lag) {
            float dot = 0, power = 0;
            for (int i = 0; i < 136; ++i) {
                dot += x[i]*x[i+lag];
                power += x[i+lag]*x[i+lag];
            }
            score[lag] = 2*dot / (energy+power);
            if (lag >= start) top = std::max(top, score[lag]);
        }
        for (int k = start; k < 113; ++k) {
            const float a=score[k-1], b=score[k], c=score[k+1];
            if (b < std::max(0.74f, 0.93f*top) || a >= b || c > b) continue;
            const float period = k + (a-c) / (2*(a-2*b+c));
            const float note = 69 + 12*std::log2(rate / (440*period));
            return std::exp2((nearest(note,key,scale)-note) * amount / 12);
        }
        return 1;
    }

public:
    float feed(float mono, int rate, int root, int scale, float amount) {
        const int stride = std::max(1, (rate+3000) / 6000);
        sum += mono;
        if (++pending >= stride) {
            history[index] = history[index+256] = sum/pending;
            pending = 0;
            sum = 0;
            filled = std::min(256, filled + 1);
            index = (index + 1) & 255;
            if (filled == 256 && !(index & 63)) {
                adjustment = detect(float(rate)/stride, root, scale, amount);
            }
        }
        return adjustment;
    }
};

// Two variable-speed delay taps, half a window apart with complementary Hann weights.
// The line is allocated only when this channel first uses a pitched voice.
class PitchVoice {
    float phase = 0;
public:
    template <class DelayLine>
    float sample(DelayLine &line, float ratio, int rate) {
        const float window = 0.05f * rate;
        phase += (1-ratio)/window;
        if (phase >= 1) phase -= 1;
        if (phase < 0) phase += 1;
        const float other = phase < 0.5f ? phase+0.5f : phase-0.5f;
        const float a = line.tap(2+phase*window), b = line.tap(2+other*window);
        const float weight = 0.5f - 0.5f*std::cos(6.28318530718f*phase);
        return b + (a-b)*weight;
    }
};
}
