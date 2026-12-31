#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cstdint>
#include <cstring>

namespace smoky {

// Exactly one producer and one consumer. The monotonically advancing counters are
// unsigned, so subtraction remains correct when they wrap, even in a long session.
template <uint32_t Channels, uint32_t Capacity>
class FrameQueue {
    static_assert(Capacity > 0 && (Capacity & (Capacity - 1)) == 0);
    static_assert(std::atomic<uint32_t>::is_always_lock_free);
    alignas(64) std::atomic<uint32_t> head{0};
    alignas(64) std::atomic<uint32_t> tail{0};
    std::array<float, Channels * Capacity> data{};

    template <bool Write>
    void transfer(uint32_t pos, uint32_t n, float *to, const float *from) {
        const auto start = pos & (Capacity - 1);
        const auto first = std::min(n, Capacity - start);
        const auto a = first * Channels * sizeof(float);
        const auto b = (n - first) * Channels * sizeof(float);
        if constexpr (Write) {
            std::memcpy(&data[start * Channels], from, a);
            if (b) std::memcpy(data.data(), from + first * Channels, b);
        } else {
            std::memcpy(to, &data[start * Channels], a);
            if (b) std::memcpy(to + first * Channels, data.data(), b);
        }
    }

public:
    uint32_t push(const float *src, uint32_t count, uint32_t limit = Capacity) {
        const auto pos = head.load(std::memory_order_relaxed);
        const auto used = pos - tail.load(std::memory_order_acquire);
        limit = std::min(limit, Capacity);
        const auto n = std::min(count, limit - std::min(limit, used));
        if (n) {
            transfer<true>(pos, n, nullptr, src);
            head.store(pos + n, std::memory_order_release);
        }
        return n;
    }

    uint32_t pop(float *dst, uint32_t count) {
        const auto pos = tail.load(std::memory_order_relaxed);
        const auto n = std::min(count, head.load(std::memory_order_acquire) - pos);
        if (n) {
            transfer<false>(pos, n, dst, nullptr);
            tail.store(pos + n, std::memory_order_release);
        }
        return n;
    }
};

// The recorder only consumes capture. Output samples cannot enter the capture queue.
struct Duplex {
    FrameQueue<2, 32768> playback;
    FrameQueue<1, 65536> capture;
    FrameQueue<1, 4096> monitor;
    std::atomic<bool> monitoring{false};
    std::atomic<uint32_t> underruns{0};
    std::atomic<uint32_t> framesRead{0};

    bool input(const float *mono, uint32_t frames) {
        if (monitoring.load(std::memory_order_relaxed)) monitor.push(mono, frames);
        return capture.push(mono, frames) == frames;
    }

    void output(float *stereo, uint32_t frames) {
        const auto n = playback.pop(stereo, frames);
        if (n < frames) {
            std::memset(stereo + 2 * n, 0, (frames - n) * 2 * sizeof(float));
            underruns.fetch_add(1, std::memory_order_relaxed);
        }
        if (monitoring.load(std::memory_order_relaxed)) {
            float block[256];
            for (uint32_t i = 0; i < frames; i += 256) {
                const auto count = monitor.pop(block, std::min(frames - i, 256U));
                for (uint32_t j = 0; j < count; ++j) {
                    const auto k = 2 * (i + j);
                    stereo[k] += block[j] * 0.6f;
                    stereo[k+1] += block[j] * 0.6f;
                }
            }
        }
        for (uint32_t i = 0; i < 2 * frames; ++i) stereo[i] = std::clamp(stereo[i], -1.f, 1.f);
        framesRead.fetch_add(n, std::memory_order_relaxed);
    }
};
}
