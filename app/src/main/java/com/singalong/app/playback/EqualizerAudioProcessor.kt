package com.singalong.app.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.singalong.core.EqualizerSettings
import java.nio.ByteBuffer

internal const val FLAT_EQ = 0x666

internal fun EqualizerSettings.pack(): Int = (bassDb + 6) or ((midDb + 6) shl 4) or ((trebleDb + 6) shl 8)

/** Media3 owns the native processor and buffer lifecycle on its playback thread. */
@UnstableApi
internal class EqualizerAudioProcessor : BaseAudioProcessor() {
    @Volatile var capture: com.singalong.app.recording.PlaybackCapture? = null
    @Volatile var settings = FLAT_EQ
    @Volatile var hasPcm = false
        private set
    private var configured = AudioFormat.NOT_SET
    private var handle = 0L

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.channelCount in 1..32 &&
            inputAudioFormat.sampleRate in 1000..384_000) inputAudioFormat else AudioFormat.NOT_SET

    override fun onFlush() {
        hasPcm = false
        if (configured == outputAudioFormat && handle != 0L) {
            NativeMidiBridge.resetPcmEqualizer(handle)
            return
        }
        onReset()
        configured = outputAudioFormat
        if (configured != AudioFormat.NOT_SET) {
            handle = NativeMidiBridge.createPcmEqualizer(configured.sampleRate, configured.channelCount)
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val output = replaceOutputBuffer(bytes)
        if (handle != 0L && NativeMidiBridge.processPcmEqualizer(handle, inputBuffer, inputBuffer.position(), output, bytes, settings)) {
            hasPcm = true
            inputBuffer.position(inputBuffer.limit())
            output.position(bytes)
        } else output.put(inputBuffer)
        output.flip()
        capture?.offer(output, outputAudioFormat.sampleRate, outputAudioFormat.channelCount)
    }

    override fun onReset() {
        if (handle != 0L) NativeMidiBridge.closePcmEqualizer(handle)
        handle = 0
        hasPcm = false
        configured = AudioFormat.NOT_SET
    }
}
