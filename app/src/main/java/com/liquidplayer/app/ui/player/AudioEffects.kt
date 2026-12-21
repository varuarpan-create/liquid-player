package com.liquidplayer.app.ui.player

import android.content.Context
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.util.Log

/**
 * Safe wrapper around Android's LoudnessEnhancer and 5-band Equalizer.
 *
 * Both effects need the audio session id of the active ExoPlayer. Some devices reject an
 * effect (no audio session, bundled effect missing, vendor restriction), so every call is
 * guarded and a failure just leaves that effect off instead of crashing playback.
 */
class AudioEffects(context: Context) {

    companion object {
        private const val TAG = "AudioEffects"
        /** 100% boost -> 0 mB gain, 200% -> +1000 mB (about +10 dB). */
        const val MIN_BOOST_PERCENT = 100
        const val MAX_BOOST_PERCENT = 200

        val PRESETS = listOf("Normal", "Bass Boost", "Vocal / Dialogue", "Cinema", "Custom")
        // Five logical bands: 60 Hz, 230 Hz, 910 Hz, 3.6 kHz, 14 kHz, in dB (-15..+15).
        val PRESET_LEVELS: Map<String, FloatArray> = mapOf(
            "Normal" to floatArrayOf(0f, 0f, 0f, 0f, 0f),
            "Bass Boost" to floatArrayOf(7f, 5f, 1f, 1f, 2f),
            "Vocal / Dialogue" to floatArrayOf(-2f, 3f, 7f, 5f, 2f),
            "Cinema" to floatArrayOf(5f, 2f, 0f, 4f, 6f),
            "Custom" to floatArrayOf(0f, 0f, 0f, 0f, 0f)
        )
        val BAND_LABELS = listOf("60", "230", "910", "3.6k", "14k")
    }

    private val appContext = context.applicationContext
    private var loudness: LoudnessEnhancer? = null
    private var equalizer: Equalizer? = null
    private var sessionId: Int = 0
    private var boostPercent: Int = MIN_BOOST_PERCENT
    private var presetName: String = "Normal"
    private var bandLevels: FloatArray = floatArrayOf(0f, 0f, 0f, 0f, 0f)

    /** Attaches to an audio session id. Idempotent for the same session. */
    fun attach(newSessionId: Int) {
        if (newSessionId == sessionId && (loudness != null || equalizer != null)) return
        releaseEffects()
        sessionId = newSessionId
        if (newSessionId <= 0) return
        runCatching {
            loudness = LoudnessEnhancer(newSessionId).apply {
                setTargetGain(gainForPercent(boostPercent))
                enabled = boostPercent > MIN_BOOST_PERCENT
            }
        }.onFailure { Log.w(TAG, "LoudnessEnhancer unavailable", it) }
        runCatching {
            equalizer = Equalizer(0, newSessionId).apply {
                enabled = true
            }
            applyPresetToEqualizer()
        }.onFailure {
            Log.w(TAG, "Equalizer unavailable", it)
            runCatching { equalizer?.release() }
            equalizer = null
        }
    }

    private fun gainForPercent(percent: Int): Int {
        val clamped = percent.coerceIn(MIN_BOOST_PERCENT, MAX_BOOST_PERCENT)
        // 100% = 0 mB, 200% = 1000 mB. Rounded to 50 mB steps to avoid clipping hot audio.
        val mb = ((clamped - MIN_BOOST_PERCENT) * 10).coerceIn(0, 1000)
        return mb
    }

    fun setBoostPercent(percent: Int) {
        boostPercent = percent.coerceIn(MIN_BOOST_PERCENT, MAX_BOOST_PERCENT)
        runCatching {
            loudness?.setTargetGain(gainForPercent(boostPercent))
            loudness?.enabled = boostPercent > MIN_BOOST_PERCENT
        }.onFailure { Log.w(TAG, "setTargetGain failed", it) }
    }

    fun currentBoostPercent(): Int = boostPercent

    fun setPreset(name: String) {
        presetName = name
        bandLevels = (PRESET_LEVELS[name] ?: PRESET_LEVELS.getValue("Normal")).copyOf()
        applyPresetToEqualizer()
    }

    fun setBand(index: Int, gainDb: Float) {
        if (index !in 0 until 5) return
        bandLevels[index] = gainDb.coerceIn(-15f, 15f)
        presetName = "Custom"
        applyPresetToEqualizer()
    }

    fun currentLevels(): FloatArray = bandLevels.copyOf()

    fun currentPreset(): String = presetName

    private fun applyPresetToEqualizer() {
        val eq = equalizer ?: return
        runCatching {
            val bands = eq.numberOfBands.toInt()
            if (bands <= 0) return
            val range = eq.bandLevelRange
            val min = range[0].toInt()
            val max = range[1].toInt()
            val desiredFreqs = intArrayOf(60, 230, 910, 3600, 14000)
            for (i in 0 until 5) {
                val bandIndex = nearestBand(eq, bands, desiredFreqs[i])
                // Android equalizer band levels are in millibels (1/100 dB).
                val levelMb = (bandLevels[i] * 100f).toInt().coerceIn(min, max)
                runCatching { eq.setBandLevel(bandIndex.toShort(), levelMb.toShort()) }
            }
        }.onFailure { Log.w(TAG, "equalizer preset failed", it) }
    }

    private fun nearestBand(eq: Equalizer, bands: Int, freqHz: Int): Int {
        var best = 0
        var bestDiff = Int.MAX_VALUE
        for (i in 0 until bands) {
            val center = eq.getCenterFreq(i.toShort()) / 1000 // milliHertz -> Hz
            val diff = kotlin.math.abs(center - freqHz)
            if (diff < bestDiff) {
                bestDiff = diff
                best = i
            }
        }
        return best
    }

    private fun releaseEffects() {
        runCatching { loudness?.enabled = false; loudness?.release() }
        loudness = null
        runCatching { equalizer?.enabled = false; equalizer?.release() }
        equalizer = null
    }

    fun release() {
        releaseEffects()
        sessionId = 0
    }
}
