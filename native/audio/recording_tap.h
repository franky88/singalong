#pragma once
#include <atomic>
#include <array>
#include <algorithm>
#include <cstdint>
#include <thread>

// One audio producer, one file-worker consumer. No allocation, locks or JNI in the callback.
struct RecordingTap {
    static constexpr int Capacity = 262144;
    std::array<float, Capacity> pcm{};
    std::atomic<int64_t> written{0}, read{0}, originNs{0};
    std::atomic<int> rate{48000}, dropped{0};
    std::atomic<bool> enabled{true}, writing{false}, hardwareClock{false};
    std::atomic<int64_t> firstStreamFrame{-1};

    void push(const float* input, int frames, int sampleRate, int64_t streamFrame,
              int64_t nowNs) {
        writing.store(true);
        if (!enabled.load()) { writing.store(false); return; }
        if (firstStreamFrame.load() < 0) {
            rate.store(sampleRate);
            originNs.store(nowNs);
            firstStreamFrame.store(streamFrame);
        }
        const auto start = written.load(std::memory_order_relaxed);
        if (frames * 2 > Capacity - (start - read.load(std::memory_order_acquire))) {
            dropped.fetch_add(frames); writing.store(false); return;
        }
        for (int i = 0; i < frames * 2; ++i) pcm[(start + i) % Capacity] = input[i];
        written.store(start + frames * 2, std::memory_order_release);
        writing.store(false);
    }
    int drain(float* output, int samples) {
        auto start = read.load(std::memory_order_relaxed);
        const int count = static_cast<int>(std::min<int64_t>(samples, written.load(std::memory_order_acquire) - start)) & ~1;
        for (int i = 0; i < count; ++i) output[i] = pcm[(start + i) % Capacity];
        read.store(start + count, std::memory_order_release);
        return count / 2;
    }
    void finish() {
        enabled.store(false);
        while (writing.load()) std::this_thread::yield();
    }
};
