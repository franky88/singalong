package com.singalong.core

/** Stateful stereo voice effects at RECORDING_RATE. Owned by one offline mixing worker, never an audio callback. */
class VocalEffects(settings: RecordingSettings) {
    private val echoMix = settings.echoPercent / 100f
    private val reverbMix = settings.reverbPercent / 100f
    private val headroom = 1f / (1f + echoMix + reverbMix)
    private val echo = if (echoMix > 0f) Echo() else null
    private val rooms = if (reverbMix > 0f) arrayOf(Room(0), Room(23)) else null
    var left = 0f; private set
    var right = 0f; private set

    /** Results are properties so processing a frame does not allocate a pair or buffer. */
    fun process(voice: Float) {
        val delayed = (echo?.process(voice) ?: 0f) * echoMix
        left = (voice + delayed + (rooms?.get(0)?.process(voice) ?: 0f) * reverbMix) * headroom
        right = (voice + delayed + (rooms?.get(1)?.process(voice) ?: 0f) * reverbMix) * headroom
    }

    private class Echo {
        private val samples = FloatArray(RECORDING_RATE * 240 / 1000)
        private var at = 0
        fun process(input: Float): Float {
            val delayed = samples[at]
            samples[at] = input + delayed * .35f
            if (++at == samples.size) at = 0
            return delayed * .65f
        }
    }

    private class Room(spread: Int) {
        private val combs = intArrayOf(1423, 1601, 1867, 2053).map { Comb(it + spread) }.toTypedArray()
        private val diffusion = arrayOf(AllPass(241 + spread), AllPass(79 + spread))
        fun process(input: Float): Float {
            var value = 0f
            for (comb in combs) value += comb.process(input * .26f) * .25f
            for (filter in diffusion) value = filter.process(value)
            return value
        }
    }

    private class Comb(length: Int) {
        private val samples = FloatArray(length)
        private var at = 0
        private var damped = 0f
        fun process(input: Float): Float {
            val delayed = samples[at]
            damped = delayed * .65f + damped * .35f
            samples[at] = input + damped * .74f
            if (++at == samples.size) at = 0
            return delayed
        }
    }

    private class AllPass(length: Int) {
        private val samples = FloatArray(length)
        private var at = 0
        fun process(input: Float): Float {
            val output = samples[at] - input * .5f
            samples[at] = input + output * .5f
            if (++at == samples.size) at = 0
            return output
        }
    }
}
