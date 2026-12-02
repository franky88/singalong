#include <jni.h>
#include <oboe/Oboe.h>
#include <fluidsynth.h>
#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <sys/stat.h>
#include <thread>
#include <unordered_map>
#include <unordered_set>
#include <vector>
#include "equalizer.h"
#include "recording_tap.h"

namespace {
struct Event { int64_t us; int message; };
bool validMuteChannel(int channel) { return channel >= -1 && channel < 16 && channel != 9; }

// FluidSynth may reopen an SF2 when a preset is selected. Allow reads only during
// preparation, and bound them even when many distinct presets are used in one song.
class LargeFontReads {
    inline static thread_local LargeFontReads* active = nullptr;
    fluid_long_long_t remaining = 256LL * 1024 * 1024;
    const char* error = nullptr;

    static void* open(const char* path) {
        if (!active || active->error) return nullptr;
        auto* file = std::fopen(path, "rb");
        if (!file) active->error = "The soundfont could not be opened.";
        return file;
    }
    static int read(void* buffer, fluid_long_long_t count, void* handle) {
        if (!active || active->error) return FLUID_FAILED;
        if (count < 0 || count > active->remaining) {
            active->error = "This song needs too much sample data from the selected soundfont. Choose a smaller soundfont.";
            return FLUID_FAILED;
        }
        const auto bytes = static_cast<size_t>(count);
        if (std::fread(buffer, 1, bytes, static_cast<FILE*>(handle)) != bytes) {
            active->error = "The soundfont could not be read.";
            return FLUID_FAILED;
        }
        active->remaining -= count;
        return FLUID_OK;
    }
    static int seek(void* handle, fluid_long_long_t offset, int origin) {
        return std::fseek(static_cast<FILE*>(handle), static_cast<long>(offset), origin) == 0 ? FLUID_OK : FLUID_FAILED;
    }
    static fluid_long_long_t tell(void* handle) { return std::ftell(static_cast<FILE*>(handle)); }
    static int close(void* handle) { return std::fclose(static_cast<FILE*>(handle)) == 0 ? FLUID_OK : FLUID_FAILED; }
public:
    LargeFontReads() { active = this; }
    ~LargeFontReads() { active = nullptr; }

    void check() const { if (error) throw std::runtime_error(error); }

    static void install(fluid_synth_t* synth, fluid_settings_t* settings) {
        auto* loader = new_fluid_defsfloader(settings);
        if (!loader) throw std::bad_alloc();
        fluid_sfloader_set_callbacks(loader, open, read, seek, tell, close);
        fluid_synth_add_sfloader(synth, loader);
    }
};

bool needsPresetPreloading(const std::string& path) {
    struct stat file{};
    return stat(path.c_str(), &file) == 0 && file.st_size > 64LL * 1024 * 1024;
}

class Synth {
    std::unique_ptr<fluid_settings_t, decltype(&delete_fluid_settings)> settings{
        new_fluid_settings(), delete_fluid_settings};
    std::unique_ptr<fluid_synth_t, decltype(&delete_fluid_synth)> synth{nullptr, delete_fluid_synth};
    int fontId;
    int fallbackBank = 0, fallbackProgram = 0;
public:
    const bool largeFont;
    int presets = 0;

    Synth(const std::string& path, int rate) : largeFont(needsPresetPreloading(path)) {
        if (!settings) throw std::bad_alloc();
        fluid_settings_setnum(settings.get(), "synth.sample-rate", rate);
        fluid_settings_setint(settings.get(), "synth.polyphony", 128);
        // Seek quiesces rendering before using the synth on the control thread.
        fluid_settings_setint(settings.get(), "synth.threadsafe-api", 0);
        fluid_settings_setstr(settings.get(), "synth.midi-bank-select", "gs");
        if (largeFont) fluid_settings_setint(settings.get(), "synth.dynamic-sample-loading", 1);
        synth.reset(new_fluid_synth(settings.get()));
        if (!synth) throw std::bad_alloc();
        LargeFontReads reads;
        if (largeFont) LargeFontReads::install(synth.get(), settings.get());
        fontId = fluid_synth_sfload(synth.get(), path.c_str(), 0);
        reads.check();
        if (fontId == FLUID_FAILED) return;
        auto* font = fluid_synth_get_sfont_by_id(synth.get(), fontId);
        if (!font) return;
        fluid_sfont_iteration_start(font);
        while (auto* preset = fluid_sfont_iteration_next(font)) {
            if (presets++ == 0) {
                fallbackBank = fluid_preset_get_banknum(preset);
                fallbackProgram = fluid_preset_get_num(preset);
            }
        }
    }

    fluid_synth_t* get() const { return synth.get(); }

    void ensurePreset(int channel) {
        if (!fluid_synth_get_channel_preset(get(), channel))
            fluid_synth_program_select(get(), channel, fontId, fallbackBank, fallbackProgram);
    }

    void pin(fluid_preset_t* preset) {
        if (fluid_synth_pin_preset(get(), fontId, fluid_preset_get_banknum(preset), fluid_preset_get_num(preset)) != FLUID_OK)
            throw std::runtime_error("A soundfont preset could not be prepared.");
    }
};

class Renderer {
    Synth synth;
    ThreeBandEqualizer equalizer;
    std::array<float, 16> baseCoarseTune{};
    int mutedChannel = -1;

    void applyTranspose() {
        for (int ch = 0; ch < 16; ++ch)
            if (ch != 9) fluid_synth_set_gen(synth.get(), ch, GEN_COARSETUNE, baseCoarseTune[ch] + transpose);
    }

    void resetSynth() {
        fluid_synth_system_reset(synth.get());
        baseCoarseTune.fill(0);
        for (int ch = 0; ch < 16; ++ch) synth.ensurePreset(ch);
    }

    void preloadPresets() {
        LargeFontReads reads;
        std::unordered_set<fluid_preset_t*> pinned;
        const auto pinChannel = [&](int channel) {
            reads.check();
            auto* preset = fluid_synth_get_channel_preset(synth.get(), channel);
            if (preset && pinned.insert(preset).second) synth.pin(preset);
        };
        resetSynth();
        for (int ch = 0; ch < 16; ++ch) pinChannel(ch);
        // Replay bank and program changes through the same synth to get its actual fallback presets.
        // Keep them pinned so that program changes during audio rendering perform no disk reads.
        for (const auto& event : events) {
            const int kind = event.message & 0xF0;
            if (kind == 0xB0 || kind == 0xC0) message(event.message);
            if (kind == 0xC0) pinChannel(event.message & 15);
        }
        reads.check();
    }

public:
    std::vector<Event> events;
    int rate;
    double frame = 0;
    int64_t songFrames;
    int64_t totalFrames;
    size_t next = 0;
    bool released = false;
    int transpose = 0;

    Renderer(const std::string& path, std::vector<Event> sequence, int64_t durationUs, int sampleRate)
        : synth(path, sampleRate), equalizer(sampleRate, 2), events(std::move(sequence)), rate(sampleRate),
          songFrames((durationUs * sampleRate + 999999) / 1000000), totalFrames(songFrames + sampleRate) {
        if (synth.presets == 0)
            throw std::runtime_error("The soundfont could not be loaded.");
        if (synth.largeFont) preloadPresets();
        seek(0);
    }

    void setTranspose(int value) {
        if (transpose == value) return;
        transpose = value;
        applyTranspose();
    }
    void setMutedChannel(int channel) {
        if (mutedChannel == channel) return;
        mutedChannel = channel;
        if (channel >= 0) fluid_synth_all_sounds_off(synth.get(), channel);
    }
    void message(int packed) {
        auto* engine = synth.get();
        int status = packed & 255, ch = status & 15;
        int a = (packed >> 8) & 127, b = (packed >> 16) & 127;
        // Keep controllers and preset changes current for the next unmuted note.
        if (ch == mutedChannel && (status & 0xF0) <= 0x90) return;
        switch (status & 0xF0) {
            case 0x80: fluid_synth_noteoff(engine, ch, a); break;
            case 0x90:
                if (b) fluid_synth_noteon(engine, ch, a, b);
                else fluid_synth_noteoff(engine, ch, a);
                break;
            case 0xA0: fluid_synth_key_pressure(engine, ch, a, b); break;
            case 0xB0: {
                // Data Entry and Reset Controllers can overwrite the same coarse-tuning generator.
                const bool canTune = ch != 9 && (a == 6 || a == 38 || a == 121);
                if (canTune && transpose)
                    fluid_synth_set_gen(engine, ch, GEN_COARSETUNE, baseCoarseTune[ch]);
                fluid_synth_cc(engine, ch, a, b);
                if (canTune) {
                    baseCoarseTune[ch] = fluid_synth_get_gen(engine, ch, GEN_COARSETUNE);
                    if (transpose)
                        fluid_synth_set_gen(engine, ch, GEN_COARSETUNE, baseCoarseTune[ch] + transpose);
                }
                break;
            }
            case 0xC0:
                fluid_synth_program_change(engine, ch, a);
                synth.ensurePreset(ch);
                break;
            case 0xD0: fluid_synth_channel_pressure(engine, ch, a); break;
            case 0xE0: fluid_synth_pitch_bend(engine, ch, a | (b << 7)); break;
        }
    }
    int64_t eventFrame(size_t index) const { return events[index].us * rate / 1000000; }
    void seek(int64_t target) {
        resetSynth();
        equalizer.reset();
        next = 0;
        frame = std::clamp<int64_t>(target, 0, songFrames);
        released = false;
        while (next < events.size() && eventFrame(next) < frame) {
            int kind = events[next].message & 0xF0;
            if (kind >= 0xB0) message(events[next].message);
            ++next;
        }
        applyTranspose();
        // Discard FluidSynth's partially consumed pre-seek render block.
        const int frames = fluid_synth_get_internal_bufsize(synth.get());
        std::vector<float> silence(frames * 2);
        fluid_synth_write_float(synth.get(), frames, silence.data(), 0, 2, silence.data(), 1, 2);
    }
    // Called by one audio thread or by the offline probe. Fonts are loaded before rendering.
    void render(float* output, int count, double tempo = 1.0, int eq = ThreeBandEqualizer::Flat) {
        std::fill(output, output + count * 2, 0.0f);
        int written = 0;
        while (written < count && frame < totalFrames) {
            while (next < events.size() && eventFrame(next) <= frame + 0.000001) message(events[next++].message);
            if (!released && frame >= songFrames) {
                for (int ch = 0; ch < 16; ++ch) {
                    fluid_synth_cc(synth.get(), ch, 64, 0); // Sustain
                    fluid_synth_cc(synth.get(), ch, 66, 0); // Sostenuto
                    fluid_synth_all_notes_off(synth.get(), ch);
                }
                released = true;
            }
            double boundary = totalFrames;
            if (next < events.size()) boundary = std::min(boundary, static_cast<double>(eventFrame(next)));
            if (!released) boundary = std::min(boundary, static_cast<double>(songFrames));
            const double ratio = released ? 1.0 : tempo; // Release tail stays one output second.
            int frames = static_cast<int>(std::min<double>(count-written,std::ceil((boundary-frame)/ratio)));
            if (frames <= 0) break;
            float* stereo = output + written * 2;
            fluid_synth_write_float(synth.get(), frames, stereo, 0, 2, stereo, 1, 2);
            frame = std::min(released ? static_cast<double>(totalFrames) : static_cast<double>(songFrames),frame+frames*ratio);
            written += frames;
        }
        equalizer.processFloat(output, written, eq);
        for (int i = 0; i < written * 2; ++i) {
            output[i] = std::isfinite(output[i]) ? std::clamp(output[i], -0.98f, 0.98f) : 0.0f;
        }
    }
};

/** Bounded callback history maps queued output frames across live tempo changes. All shared fields are atomic. */
class FrameHistory {
    struct Entry {
        std::atomic<int64_t> serial{-1}, outputStart{0}, outputEnd{0}, sourceStart{0}, sourceEnd{0};
    };
    std::array<Entry,128> entries;
    std::atomic<int64_t> latest{-1}, written{0}, base{0};
public:
    void reset(int64_t source) { latest.store(-1); written.store(0); base.store(source); }
    void record(int frames, double sourceStart, double sourceEnd) {
        auto id=latest.load()+1, begin=written.load(), end=begin+frames;
        auto& entry=entries[id % entries.size()];
        entry.serial.store(-1,std::memory_order_release);
        entry.outputStart.store(begin); entry.outputEnd.store(end);
        entry.sourceStart.store(static_cast<int64_t>(sourceStart*1000));
        entry.sourceEnd.store(static_cast<int64_t>(sourceEnd*1000));
        entry.serial.store(id,std::memory_order_release);
        latest.store(id,std::memory_order_release); written.store(end,std::memory_order_release);
    }
    int64_t audible(int buffer, int64_t fallback) const {
        const auto target=std::max<int64_t>(0,written.load(std::memory_order_acquire)-buffer);
        const auto newest=latest.load(std::memory_order_acquire);
        if (newest<0) return base.load();
        for (int64_t id=newest;id>=0 && id>newest-static_cast<int64_t>(entries.size());--id) {
            const auto& entry=entries[id % entries.size()];
            if (entry.serial.load(std::memory_order_acquire)!=id) continue;
            const auto start=entry.outputStart.load(), end=entry.outputEnd.load();
            const auto a=entry.sourceStart.load(), b=entry.sourceEnd.load();
            if (entry.serial.load(std::memory_order_acquire)!=id || end<=start) continue;
            if (target>=start && target<=end)
                return (a+(b-a)*(target-start)/(end-start))/1000;
        }
        return std::max<int64_t>(base.load(),fallback);
    }
};

std::mutex tapRegistryMutex;
std::unordered_map<jlong, std::shared_ptr<RecordingTap>> taps;
jlong nextTap = 1;
std::shared_ptr<RecordingTap> findTap(jlong id) {
    std::lock_guard<std::mutex> lock(tapRegistryMutex);
    const auto it = taps.find(id);
    return it == taps.end() ? nullptr : it->second;
}

class Engine : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
    std::shared_ptr<oboe::AudioStream> stream;
    std::atomic<oboe::AudioStream*> activeOutput{nullptr};
    std::unique_ptr<Renderer> renderer;
    std::mutex control; // Never acquired by the audio callback.
    std::atomic<int64_t> position{0}, frozen{0};
    std::atomic<bool> playing{false}, rendering{false}, ended{false}, disconnected{false};
    std::atomic<bool> suspendRequested{false};
    std::atomic<int> peak{0};
    std::atomic<int> streamStarts{0};
    std::atomic<int64_t> callbacks{0};
    std::atomic<int> controls{12 | (100 << 8)};
    std::atomic<int> equalizer{ThreeBandEqualizer::Flat};
    FrameHistory history;
    int rate = 48000;
    std::atomic<int> buffer{0};
    bool outputStarted = false; // Owned by the control thread.
    int64_t totalFrames = 0;
    std::shared_ptr<RecordingTap> recording;

    void applyControls(int requested) {
        renderer->setTranspose((requested & 255) - 12);
        renderer->setMutedChannel((requested >> 16) - 1);
    }

    void openOutput(bool preserveRate) {
        oboe::AudioStreamBuilder builder;
        builder.setDirection(oboe::Direction::Output)
            ->setFormat(oboe::AudioFormat::Float)->setChannelCount(2)
            ->setFormatConversionAllowed(true)->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)->setSharingMode(oboe::SharingMode::Shared)
            ->setUsage(oboe::Usage::Media)->setContentType(oboe::ContentType::Music)
            ->setDataCallback(this)->setErrorCallback(this);
        if (preserveRate) builder.setSampleRate(rate);
        auto result = builder.openStream(stream);
        if (result != oboe::Result::OK) throw std::runtime_error("The audio output could not be opened.");
        if (preserveRate && stream->getSampleRate() != rate) {
            stream->close();
            throw std::runtime_error("The audio output sample rate changed. Reload the song.");
        }
        if (!preserveRate) rate = stream->getSampleRate();
        stream->setBufferSizeInFrames(stream->getFramesPerBurst() * 2);
        buffer = stream->getBufferSizeInFrames();
        outputStarted = false;
        activeOutput.store(stream.get());
    }

    void reopenOutput() {
        activeOutput.store(nullptr);
        stream->stop(500000000);
        stream->close();
        stream.reset();
        try { openOutput(true); }
        catch (...) { disconnected.store(true); throw; }
        const auto source = static_cast<int64_t>(renderer->frame);
        position.store(source);
        frozen.store(source);
        history.reset(source);
    }
public:
    Engine(const std::string& font, std::vector<Event> events, int64_t duration, jlong capture = 0) : recording(findTap(capture)) {
        openOutput(false);
        try { renderer = std::make_unique<Renderer>(font, std::move(events), duration, rate); }
        catch (...) { stream->close(); throw; }
        totalFrames = renderer->totalFrames;
    }
    ~Engine() {
        playing.store(false);
        activeOutput.store(nullptr);
        if (stream) { stream->stop(500000000); stream->close(); }
        // close() joins callbacks before renderer storage is released.
    }
    bool start() {
        std::lock_guard<std::mutex> lock(control);
        if (disconnected.load() || ended.load()) return false;
        const bool wasSuspended = suspendRequested.exchange(false);
        playing.store(true);
        const auto state = stream->getState();
        if (!wasSuspended && (state == oboe::StreamState::Started || state == oboe::StreamState::Starting)) return true;
        if (stream->requestStart() != oboe::Result::OK) { playing.store(false); return false; }
        outputStarted = true;
        ++streamStarts;
        return true;
    }
    void pause(bool suspendStream) {
        frozen.store(history.audible(buffer,position.load()));
        playing.store(false);
        if (!suspendStream) return;
        std::unique_lock<std::mutex> lock(control, std::try_to_lock);
        if (lock.owns_lock() && !disconnected.load() && !suspendRequested.exchange(true)) stream->requestPause();
    }
    bool prepareResume() {
        std::lock_guard<std::mutex> lock(control);
        playing.store(false);
        if (disconnected.load()) return false;
        if (suspendRequested.load() && outputStarted) reopenOutput();
        return true;
    }
    bool seek(int64_t ms) {
        std::lock_guard<std::mutex> lock(control);
        playing.store(false);
        if (disconnected.load()) return false;
        if (suspendRequested.load() && outputStarted) reopenOutput();
        // Keep a running output stream alive during a seek. Once the in-flight callback
        // finishes, later callbacks see playing=false and output silence during the reset.
        const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(500);
        while (rendering.load()) {
            if (std::chrono::steady_clock::now() >= deadline) return false;
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
        applyControls(controls.load(std::memory_order_acquire));
        renderer->seek(ms * rate / 1000);
        position.store(static_cast<int64_t>(renderer->frame));
        frozen.store(static_cast<int64_t>(renderer->frame));
        history.reset(static_cast<int64_t>(renderer->frame));
        ended.store(false);
        return true;
    }
    bool setControls(int key, int tempo, int mutedChannel) {
        if (key < -12 || key > 12 || tempo < 50 || tempo > 150 || !validMuteChannel(mutedChannel)) return false;
        controls.store((key + 12) | (tempo << 8) | ((mutedChannel + 1) << 16), std::memory_order_release);
        return true;
    }
    void setEqualizer(int settings) {
        if (ThreeBandEqualizer::validSettings(settings)) equalizer.store(settings, std::memory_order_relaxed);
    }
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* outputStream, void* audio, int32_t frames) override {
        ++callbacks;
        auto* output = static_cast<float*>(audio);
        rendering.store(true);
        if (!playing.load()) {
            rendering.store(false);
            std::fill(output, output + frames * 2, 0.0f);
            return oboe::DataCallbackResult::Continue;
        }
        const int requested=controls.load(std::memory_order_acquire);
        applyControls(requested);
        const double start=renderer->frame;
        renderer->render(output, frames, ((requested >> 8) & 255) / 100.0, equalizer.load(std::memory_order_relaxed));
        if (recording && recording->enabled.load()) {
            const auto now = std::chrono::duration_cast<std::chrono::nanoseconds>(
                std::chrono::steady_clock::now().time_since_epoch()).count();
            recording->push(output, frames, rate, outputStream->getFramesWritten(),
                now + static_cast<int64_t>(buffer.load()) * 1000000000LL / rate);
        }
        history.record(frames,start,renderer->frame);
        int blockPeak = 0;
        for (int i = 0; i < frames * 2; ++i) blockPeak = std::max(blockPeak, static_cast<int>(std::abs(output[i]) * 32767));
        if (blockPeak > peak.load()) peak.store(blockPeak);
        position.store(static_cast<int64_t>(renderer->frame));
        if (renderer->frame >= totalFrames) { frozen.store(totalFrames); ended.store(true); playing.store(false); }
        rendering.store(false);
        // Oboe <= Android R starts a detached raw-pointer stop thread for callback Stop.
        // Pause/snapshot/destruction stop the stream on control paths.
        return oboe::DataCallbackResult::Continue;
    }
    void onErrorAfterClose(oboe::AudioStream* output, oboe::Result) override {
        if (output != activeOutput.load()) return;
        disconnected.store(true);
        frozen.store(history.audible(buffer,position.load()));
        playing.store(false);
    }
    std::vector<jlong> snapshot() {
        int xruns = -1;
        int state = -1;
        std::unique_lock<std::mutex> lock(control, std::try_to_lock);
        if (lock.owns_lock() && !disconnected.load()) {
            // Timestamp queries can lock on pre-R Android. Keep them off the audio callback.
            if (recording && recording->enabled.load() && recording->firstStreamFrame.load() >= 0 && !recording->hardwareClock.load()) {
                int64_t frame = 0, ns = 0;
                if (stream->getTimestamp(CLOCK_MONOTONIC, &frame, &ns) == oboe::Result::OK) {
                    recording->originNs.store(ns + (recording->firstStreamFrame.load() - frame) * 1000000000LL / rate);
                    recording->hardwareClock.store(true);
                }
            }
            state = static_cast<int>(stream->getState());
            if (ended.load() && !suspendRequested.exchange(true)) stream->requestStop();
            auto result = stream->getXRunCount();
            if (result) xruns = result.value();
        }
        int64_t at = playing.load() ? history.audible(buffer,position.load()) : frozen.load();
        return {at * 1000 / rate, totalFrames * 1000 / rate, playing.load(), ended.load(),
                rate, buffer, xruns, peak.load(), disconnected.load(), streamStarts.load(), callbacks.load(), state};
    }
};

std::mutex registryMutex;
std::unordered_map<jlong, std::shared_ptr<Engine>> engines;
jlong nextHandle = 1;
std::shared_ptr<Engine> find(jlong id) {
    std::lock_guard<std::mutex> lock(registryMutex);
    auto it = engines.find(id);
    return it == engines.end() ? nullptr : it->second;
}
std::string string(JNIEnv* env, jstring value) {
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) throw std::bad_alloc();
    std::string result(chars); env->ReleaseStringUTFChars(value, chars); return result;
}
std::vector<Event> sequence(JNIEnv* env, jlongArray times, jintArray messages, jlong duration) {
    int size = env->GetArrayLength(times);
    if (size <= 0 || size > 150000 || size != env->GetArrayLength(messages) || duration <= 0 || duration > 3600000000LL)
        throw std::runtime_error("Invalid prepared MIDI timeline.");
    std::vector<jlong> us(size); std::vector<jint> packed(size);
    env->GetLongArrayRegion(times, 0, size, us.data()); env->GetIntArrayRegion(messages, 0, size, packed.data());
    std::vector<Event> events; events.reserve(size);
    int windowStart = 0;
    for (int i = 0; i < size; ++i) {
        if (us[i] < 0 || us[i] > duration || (i && us[i] < us[i-1]) ||
            (packed[i] & 255) < 0x80 || (packed[i] & 255) > 0xEF)
            throw std::runtime_error("Invalid MIDI event.");
        while (us[i] - us[windowStart] >= 10000) ++windowStart;
        if (i - windowStart >= 512) throw std::runtime_error("MIDI event density exceeds the playback limit.");
        events.push_back({us[i], packed[i]});
    }
    return events;
}
void fail(JNIEnv* env, const std::exception& error) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), error.what());
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_create(JNIEnv* env, jobject, jstring path, jlongArray times, jintArray messages, jlong duration, jlong capture) {
    try {
        auto engine = std::make_shared<Engine>(string(env,path), sequence(env,times,messages,duration), duration, capture);
        std::lock_guard<std::mutex> lock(registryMutex);
        auto id = nextHandle++; engines.emplace(id, std::move(engine)); return id;
    } catch (const std::exception& error) { fail(env,error); return 0; }
}
extern "C" JNIEXPORT void JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_close(JNIEnv*, jobject, jlong id) {
    std::shared_ptr<Engine> engine;
    { std::lock_guard<std::mutex> lock(registryMutex); auto it=engines.find(id);
      if (it!=engines.end()) { engine=std::move(it->second); engines.erase(it); } }
    // Destruction and audio-thread joining happen after releasing the registry lock.
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_start(JNIEnv*, jobject, jlong id) {
    auto engine=find(id); return engine && engine->start();
}
extern "C" JNIEXPORT void JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_pause(JNIEnv*, jobject, jlong id, jboolean suspendStream) {
    auto engine=find(id); if (engine) engine->pause(suspendStream);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_setControls(JNIEnv*, jobject, jlong id, jint key, jint tempo, jint mutedChannel) {
    auto engine=find(id); return engine && engine->setControls(key, tempo, mutedChannel);
}
extern "C" JNIEXPORT void JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_setEqualizer(JNIEnv*, jobject, jlong id, jint settings) {
    if (auto engine = find(id)) engine->setEqualizer(settings);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_seek(JNIEnv*, jobject, jlong id, jlong ms) {
    try { auto engine=find(id); return engine && ms>=0 && ms<=3601000 && engine->seek(ms); }
    catch (...) { return false; }
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_prepareResume(JNIEnv*, jobject, jlong id) {
    try { auto engine=find(id); return engine && engine->prepareResume(); }
    catch (...) { return false; }
}
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_snapshot(JNIEnv* env, jobject, jlong id) {
    auto engine=find(id); auto values=engine ? engine->snapshot() : std::vector<jlong>(12,0);
    auto result=env->NewLongArray(static_cast<jsize>(values.size()));
    if (result) env->SetLongArrayRegion(result,0,static_cast<jsize>(values.size()),values.data());
    return result;
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_createRecordingTap(JNIEnv* env, jobject) {
    try {
        auto tap = std::make_shared<RecordingTap>();
        std::lock_guard<std::mutex> lock(tapRegistryMutex);
        const auto id = nextTap++; taps.emplace(id, std::move(tap)); return id;
    } catch (const std::exception& error) { fail(env, error); return 0; }
}
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_drainRecordingTap(JNIEnv* env, jobject, jlong id, jobject buffer) {
    const auto tap = findTap(id);
    jlong values[6] = {};
    if (tap && buffer) {
        auto* output = static_cast<float*>(env->GetDirectBufferAddress(buffer));
        const auto capacity = env->GetDirectBufferCapacity(buffer);
        if (output && capacity >= 8 && capacity <= 1048576) {
            values[0] = tap->drain(output, static_cast<int>(capacity / 4));
            values[1] = tap->rate.load(); values[2] = tap->originNs.load();
            values[3] = tap->dropped.load(); values[4] = tap->hardwareClock.load();
            values[5] = tap->written.load() / 2;
        }
    }
    auto result = env->NewLongArray(6);
    if (result) env->SetLongArrayRegion(result, 0, 6, values);
    return result;
}
extern "C" JNIEXPORT void JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_finishRecordingTap(JNIEnv*, jobject, jlong id) {
    if (auto tap = findTap(id)) tap->finish();
}
extern "C" JNIEXPORT void JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_closeRecordingTap(JNIEnv*, jobject, jlong id) {
    std::lock_guard<std::mutex> lock(tapRegistryMutex); taps.erase(id);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_inspectFont(JNIEnv* env, jobject, jstring path) {
    try {
        return Synth(string(env, path), 48000).presets;
    } catch (const std::exception& error) { fail(env,error); return 0; }
}
extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_renderProbe(JNIEnv* env, jobject, jstring path, jlongArray times, jintArray messages,
    jlong duration, jint key, jint tempo, jint mutedChannel, jint muteAtBlock, jint eq) {
    try {
        if (key < -12 || key > 12 || tempo < 50 || tempo > 150 || !validMuteChannel(mutedChannel) ||
            muteAtBlock < 0 || muteAtBlock >= 375 || !ThreeBandEqualizer::validSettings(eq))
            throw std::runtime_error("Invalid MIDI controls.");
        Renderer renderer(string(env,path),sequence(env,times,messages,duration),duration,48000);
        renderer.setTranspose(key);
        float output[256*2]; double sum=0, peak=0; int samples=0, crossings=0, monoFrames=0; float previous=0;
        for (int block=0;block<375;++block) {
            if (block == muteAtBlock) renderer.setMutedChannel(mutedChannel);
            renderer.render(output, 256, tempo / 100.0, eq);
            for (int i=0;i<256;++i) {
                if (monoFrames<9600 && previous<=0 && output[i*2]>0) ++crossings;
                previous=output[i*2]; ++monoFrames;
            }
            for (float sample:output) { sum+=sample*sample; peak=std::max(peak,static_cast<double>(std::abs(sample))); ++samples; }
        }
        jdouble values[]={peak,std::sqrt(sum/samples),static_cast<double>(samples/2),renderer.frame*1000/48000,crossings/0.2};
        auto result=env->NewDoubleArray(5); if (result) env->SetDoubleArrayRegion(result,0,5,values); return result;
    } catch (const std::exception& error) { fail(env,error); return nullptr; }
}

// EqualizerAudioProcessor owns this handle exclusively on Media3's playback thread.
extern "C" JNIEXPORT jlong JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_createPcmEqualizer(JNIEnv* env, jobject, jint rate, jint channels) {
    if (rate < 1000 || rate > 384000 || channels < 1 || channels > ThreeBandEqualizer::MaxChannels) return 0;
    try { return reinterpret_cast<jlong>(new ThreeBandEqualizer(rate, channels)); }
    catch (const std::exception& error) { fail(env, error); return 0; }
}

extern "C" JNIEXPORT void JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_resetPcmEqualizer(JNIEnv*, jobject, jlong handle) {
    if (auto* eq = reinterpret_cast<ThreeBandEqualizer*>(handle)) eq->reset();
}

extern "C" JNIEXPORT void JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_closePcmEqualizer(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<ThreeBandEqualizer*>(handle);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_singalong_app_playback_NativeMidiBridge_processPcmEqualizer(JNIEnv* env, jobject, jlong handle, jobject input,
    jint offset, jobject output, jint bytes, jint settings) {
    auto* eq = reinterpret_cast<ThreeBandEqualizer*>(handle);
    auto* source = static_cast<const uint8_t*>(env->GetDirectBufferAddress(input));
    auto* destination = static_cast<int16_t*>(env->GetDirectBufferAddress(output));
    if (!eq || !source || !destination || offset < 0 || bytes <= 0 ||
        static_cast<jlong>(offset) + bytes > env->GetDirectBufferCapacity(input) ||
        bytes > env->GetDirectBufferCapacity(output) || !ThreeBandEqualizer::validSettings(settings)) return false;
    if (reinterpret_cast<uintptr_t>(source + offset) % alignof(int16_t) != 0 ||
        reinterpret_cast<uintptr_t>(destination) % alignof(int16_t) != 0) return false;
    const int frameBytes = eq->channelCount() * sizeof(int16_t);
    if (bytes % frameBytes != 0) return false;
    eq->processPcm16(reinterpret_cast<const int16_t*>(source + offset), destination, bytes / frameBytes, settings);
    return true;
}
