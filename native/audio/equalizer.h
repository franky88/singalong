#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstring>

class ThreeBandEqualizer {
public:
    static constexpr int Flat = 0x666;
    static constexpr int MaxChannels = 32;

    static bool validSettings(int packed) {
        return packed >= 0 && packed <= 0xccc && bandIndex(packed, 0) <= 12 &&
            bandIndex(packed, 1) <= 12 && bandIndex(packed, 2) <= 12;
    }

    ThreeBandEqualizer(int sampleRate, int channels)
        : channels(channels), fadeFrames(std::max(1, sampleRate / 200)) {
        constexpr std::array<double, 3> centers{150, 1000, 4500};
        for (int band = 0; band < 3; ++band) {
            const double omega = 2 * 3.14159265358979323846 * std::min(centers[band], sampleRate * .45) / sampleRate;
            for (int index = 0; index <= 12; ++index) filters[band][index] = coefficients(band, omega, index - 6);
        }
        for (int i = 0; i < static_cast<int>(headroom.size()); ++i) headroom[i] = std::pow(10., -i / 20.);
    }

    int channelCount() const { return channels; }

    void reset() {
        initialized = false;
        fadeLeft = 0;
    }

    void processFloat(float* samples, int frames, int packed) {
        if (beginBlock(packed)) return;
        for (int frame = 0; frame < frames; ++frame) {
            for (int channel = 0; channel < channels; ++channel) {
                auto& sample = samples[frame * channels + channel];
                sample = processSample(std::isfinite(sample) ? sample : 0.f, channel);
            }
            advanceFade();
        }
    }

    void processPcm16(const int16_t* input, int16_t* output, int frames, int packed) {
        if (beginBlock(packed)) {
            std::memcpy(output, input, static_cast<size_t>(frames) * channels * sizeof(int16_t));
            return;
        }
        for (int frame = 0; frame < frames; ++frame) {
            for (int channel = 0; channel < channels; ++channel) {
                const int index = frame * channels + channel;
                const float sample = processSample(input[index] / 32768.f, channel) * 32768.f;
                output[index] = static_cast<int16_t>(std::clamp(std::round(sample), -32768.f, 32767.f));
            }
            advanceFade();
        }
    }

private:
    struct Coefficients { double b0, b1, b2, a1, a2; };
    struct Delay { double z1 = 0, z2 = 0; };
    struct Chain {
        int packed = Flat;
        double gain = 1;
        std::array<std::array<Delay, MaxChannels>, 3> delays{};
    };

    const int channels;
    const int fadeFrames;
    std::array<std::array<Coefficients, 13>, 3> filters{};
    std::array<double, 19> headroom{};
    Chain active, incoming;
    int fadeLeft = 0;
    bool initialized = false;

    static int bandIndex(int packed, int band) { return (packed >> (band * 4)) & 15; }

    // Shelf and peaking equations from the W3C Audio EQ Cookbook.
    static Coefficients coefficients(int band, double omega, int db) {
        if (db == 0) return {1, 0, 0, 0, 0};
        const double a = std::pow(10., db / 40.);
        const double c = std::cos(omega);
        const double s = std::sin(omega);
        if (band == 1) {
            const double alpha = s / 1.6;
            const double a0 = 1 + alpha / a;
            return {(1 + alpha * a) / a0, -2 * c / a0, (1 - alpha * a) / a0,
                -2 * c / a0, (1 - alpha / a) / a0};
        }
        const double root = s * std::sqrt(2 * a);
        const double sum = a + 1;
        const double diff = a - 1;
        const double sign = band == 0 ? -1 : 1;
        const double a0 = sum - sign * diff * c + root;
        return {a * (sum + sign * diff * c + root) / a0,
            -2 * sign * a * (diff + sign * sum * c) / a0,
            a * (sum + sign * diff * c - root) / a0,
            2 * sign * (diff - sign * sum * c) / a0,
            (sum - sign * diff * c - root) / a0};
    }

    void initialize(Chain& chain, int packed) {
        chain = Chain{};
        chain.packed = packed;
        int boost = 0;
        for (int band = 0; band < 3; ++band) boost += std::max(0, bandIndex(packed, band) - 6);
        chain.gain = headroom[boost];
    }

    bool beginBlock(int packed) {
        if (!initialized) {
            initialize(active, packed);
            initialized = true;
        } else if (fadeLeft == 0 && packed != active.packed) {
            initialize(incoming, packed);
            fadeLeft = fadeFrames;
        }
        return active.packed == Flat && fadeLeft == 0;
    }

    float filter(float sample, int channel, Chain& chain) {
        double value = sample * chain.gain;
        for (int band = 0; band < 3; ++band) {
            const int index = bandIndex(chain.packed, band);
            if (index == 6) continue;
            const auto& coeff = filters[band][index];
            auto& delay = chain.delays[band][channel];
            const double output = coeff.b0 * value + delay.z1;
            const double z1 = coeff.b1 * value - coeff.a1 * output + delay.z2;
            const double z2 = coeff.b2 * value - coeff.a2 * output;
            delay.z1 = std::abs(z1) < 1e-24 ? 0 : z1;
            delay.z2 = std::abs(z2) < 1e-24 ? 0 : z2;
            value = output;
        }
        return static_cast<float>(value);
    }

    float processSample(float sample, int channel) {
        const float previous = filter(sample, channel, active);
        if (fadeLeft == 0) return previous;
        const float mix = static_cast<float>(fadeFrames - fadeLeft + 1) / fadeFrames;
        return previous + (filter(sample, channel, incoming) - previous) * mix;
    }

    void advanceFade() {
        if (fadeLeft > 0 && --fadeLeft == 0) active = incoming;
    }
};
