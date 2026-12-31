#pragma once

#include <array>
#include <cstddef>
#include <memory>

namespace smoky {
// Wire order matches Fx.packed. G0 through G7 are the graphic EQ, 63 Hz … 8 kHz.
enum Parameter {
    Bypass, EqDb, EqHz, EqQ, Threshold, Ratio, Reverb, Delay, DelayMs, Drive, Limiter, Mix,
    HpHz, LpHz, Gate, Chorus, Crush, Width, Ceiling, Wow, Tremolo, LowDb, HighDb, Notch,
    Attack, Release, DeEss, Punch, Bands, DriveType, Modulation, Speed, Room, Echo, Feedback,
    Polarity, G0, G1, G2, G3, G4, G5, G6, G7,
    Expansion, Denoise, Hiss, Vinyl, Decimation, Doubler, Harmony, Interval, Tune, Root, Scale,
    Formant, ParameterCount
};
using Params = std::array<float, ParameterCount>;

class Processor {
    struct State;
    std::unique_ptr<State> state;
public:
    explicit Processor(int sampleRate);
    ~Processor();
    float process(float *stereo, size_t frames, const Params &settings);
};
}
