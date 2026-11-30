package com.mototrace.app.ui

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure JVM-testable 8-bit handheld chiptune synthesizer (DMG / NES APU inspired):
 * - Variable-duty pulse wave channels (12.5%, 25%, 50%)
 * - 4-bit 16-step quantized triangle bass channel
 * - 15-bit LFSR pseudo-random percussion clicks
 * Zero external audio assets and zero audio-focus theft so background rider music is never paused.
 */
internal object ChiptuneSynthesizer {
    const val SAMPLE_RATE = 22_050
    private const val MASTER_PEAK = 0.54f

    private data class ScoreNote(
        val freqHz: Float,
        val durationMs: Int,
        val duty: Float = 0.25f,
        val gain: Float = 0.32f,
        val decayRate: Float = 3.2f,
        val vibratoDepth: Float = 0f
    )

    // Pre-step ascending combo blips for taps 1..4 on the "Pixel" theme segment
    private val comboStepFreqs = floatArrayOf(
        523.25f, // Step 1: C5
        659.25f, // Step 2: E5
        783.99f, // Step 3: G5
        987.77f  // Step 4: B5
    )

    fun synthesizeTapBlip(step: Int): ShortArray {
        val idx = (step - 1).coerceIn(0, comboStepFreqs.lastIndex)
        val baseFreq = comboStepFreqs[idx]
        val totalSamples = (SAMPLE_RATE * 0.056f).roundToInt().coerceAtLeast(64)
        val pcm = FloatArray(totalSamples)
        var phase = 0f
        for (i in 0 until totalSamples) {
            val t = i.toFloat() / SAMPLE_RATE
            // Slight upward pitch chirp gives a tactile handheld button feel
            val freq = baseFreq * (1f + 0.06f * (i.toFloat() / totalSamples))
            phase = (phase + freq / SAMPLE_RATE) % 1f
            val pulse = if (phase < 0.25f) 1f else -1f
            val env = noteEnvelope(i, totalSamples, attackMs = 2f, releaseMs = 8f, decayRate = 10f, tSec = t)
            pcm[i] = pulse * env * 0.28f
        }
        return quantizeToPcm16(pcm)
    }

    /**
     * Synthesizes the complete synchronized handheld Easter egg soundtrack:
     * 1. Classic handheld two-tone boot chime ("Ba-DING!") during [bootMs]
     * 2. Upbeat 16-step 2-channel 8-bit road-cruise melody across [growthMs]
     * 3. Goal flag victory arpeggio fanfare across [fanfareMs]
     */
    fun synthesizeEasterEggTrack(
        bootMs: Int = 500,
        growthMs: Int = 3_360,
        fanfareMs: Int = 720
    ): ShortArray {
        val safeBootMs = bootMs.coerceAtLeast(160)
        val safeGrowthMs = growthMs.coerceAtLeast(640)
        val safeFanfareMs = fanfareMs.coerceAtLeast(280)
        val totalMs = safeBootMs + safeGrowthMs + safeFanfareMs
        val totalSamples = ((totalMs / 1000.0) * SAMPLE_RATE).roundToInt().coerceAtLeast(256)
        val mix = FloatArray(totalSamples)

        // 1. Handheld Boot Chime: crisp C6 -> C7 50%-duty bell octave
        val bootSplitMs = (safeBootMs * 0.20f).roundToInt().coerceIn(60, 120)
        renderPulseNote(
            out = mix,
            startMs = 0,
            note = ScoreNote(freqHz = 1046.50f, durationMs = bootSplitMs, duty = 0.50f, gain = 0.34f, decayRate = 4.5f)
        )
        renderPulseNote(
            out = mix,
            startMs = bootSplitMs,
            note = ScoreNote(
                freqHz = 2093.00f,
                durationMs = safeBootMs - bootSplitMs,
                duty = 0.50f,
                gain = 0.36f,
                decayRate = 5.2f
            )
        )
        renderTriangleNote(
            out = mix,
            startMs = bootSplitMs,
            freqHz = 1046.50f,
            durationMs = safeBootMs - bootSplitMs,
            gain = 0.16f,
            decayRate = 5.5f
        )

        // 2. Route Growth Chiptune: 16-step brisk major-pentatonic road adventure
        val leadFreqs = floatArrayOf(
            // Phrase A: Ignition & mountain switchbacks
            523.25f, // C5
            659.25f, // E5
            783.99f, // G5
            880.00f, // A5
            783.99f, // G5
            659.25f, // E5
            587.33f, // D5
            493.88f, // B4
            // Phrase B: Full-throttle climb toward summit goal
            523.25f, // C5
            659.25f, // E5
            783.99f, // G5
            1046.50f, // C6
            987.77f, // B5
            783.99f, // G5
            880.00f, // A5
            987.77f  // B5 -> resolves into C6 fanfare
        )
        val bassFreqs = floatArrayOf(
            130.81f, 261.63f, 130.81f, 261.63f, // C3 - C4
            174.61f, 349.23f, 196.00f, 392.00f, // F3 - F4 - G3 - G4
            220.00f, 440.00f, 174.61f, 349.23f, // A3 - A4 - F3 - F4
            196.00f, 392.00f, 196.00f, 246.94f  // G3 - G4 - G3 - B3
        )

        val steps = leadFreqs.size
        for (s in 0 until steps) {
            val stepStartMs = safeBootMs + (s * safeGrowthMs) / steps
            val stepEndMs = safeBootMs + ((s + 1) * safeGrowthMs) / steps
            val stepDurMs = (stepEndMs - stepStartMs).coerceAtLeast(30)

            renderPulseNote(
                out = mix,
                startMs = stepStartMs,
                note = ScoreNote(
                    freqHz = leadFreqs[s],
                    durationMs = (stepDurMs * 0.90f).roundToInt().coerceAtLeast(24),
                    duty = if (s % 4 == 3) 0.50f else 0.25f,
                    gain = 0.28f,
                    decayRate = 4.0f
                )
            )
            renderTriangleNote(
                out = mix,
                startMs = stepStartMs,
                freqHz = bassFreqs[s],
                durationMs = (stepDurMs * 0.85f).roundToInt().coerceAtLeast(24),
                gain = 0.21f,
                decayRate = 3.0f
            )
            // Crisp LFSR hi-hat tick on off-beats for classic 8-bit road cadence
            if (s % 2 == 1) {
                renderNoiseTick(
                    out = mix,
                    startMs = stepStartMs,
                    durationMs = 22,
                    gain = 0.065f
                )
            }
        }

        // 3. Goal Flag Fanfare: bright C-major victory arpeggio (G5 -> C6 -> E6 -> G6 -> C7)
        val fanfareStart = safeBootMs + safeGrowthMs
        val arpDur = (safeFanfareMs * 0.12f).roundToInt().coerceIn(55, 95)
        val arpNotes = floatArrayOf(783.99f, 1046.50f, 1318.51f, 1567.98f)
        arpNotes.forEachIndexed { idx, hz ->
            renderPulseNote(
                out = mix,
                startMs = fanfareStart + idx * arpDur,
                note = ScoreNote(freqHz = hz, durationMs = arpDur, duty = 0.25f, gain = 0.31f, decayRate = 3.0f)
            )
        }
        val holdOffset = arpNotes.size * arpDur
        val holdDur = (safeFanfareMs - holdOffset).coerceAtLeast(120)
        renderPulseNote(
            out = mix,
            startMs = fanfareStart + holdOffset,
            note = ScoreNote(
                freqHz = 2093.00f, // C7 summit hold with subtle 8-bit vibrato
                durationMs = holdDur,
                duty = 0.50f,
                gain = 0.34f,
                decayRate = 4.2f,
                vibratoDepth = 0.012f
            )
        )
        renderTriangleNote(
            out = mix,
            startMs = fanfareStart + holdOffset,
            freqHz = 523.25f, // C5 warm triangle root
            durationMs = holdDur,
            gain = 0.22f,
            decayRate = 4.0f
        )

        return quantizeToPcm16(mix)
    }

    private fun renderPulseNote(out: FloatArray, startMs: Int, note: ScoreNote) {
        if (note.freqHz <= 0f || note.durationMs <= 0) return
        val startIdx = ((startMs / 1000.0) * SAMPLE_RATE).roundToInt().coerceIn(0, out.size)
        val count = ((note.durationMs / 1000.0) * SAMPLE_RATE).roundToInt()
            .coerceAtMost(out.size - startIdx)
        if (count <= 4) return

        var phase = 0f
        for (i in 0 until count) {
            val tSec = i.toFloat() / SAMPLE_RATE
            val vib = if (note.vibratoDepth > 0f) {
                1f + note.vibratoDepth * sin(2.0 * PI * 7.5 * tSec).toFloat()
            } else {
                1f
            }
            phase = (phase + (note.freqHz * vib) / SAMPLE_RATE) % 1f
            val raw = if (phase < note.duty) 1f else -1f
            val env = noteEnvelope(i, count, attackMs = 3f, releaseMs = 6f, decayRate = note.decayRate, tSec = tSec)
            out[startIdx + i] += raw * env * note.gain
        }
    }

    private fun renderTriangleNote(
        out: FloatArray,
        startMs: Int,
        freqHz: Float,
        durationMs: Int,
        gain: Float,
        decayRate: Float
    ) {
        if (freqHz <= 0f || durationMs <= 0) return
        val startIdx = ((startMs / 1000.0) * SAMPLE_RATE).roundToInt().coerceIn(0, out.size)
        val count = ((durationMs / 1000.0) * SAMPLE_RATE).roundToInt()
            .coerceAtMost(out.size - startIdx)
        if (count <= 4) return

        var phase = 0f
        for (i in 0 until count) {
            val tSec = i.toFloat() / SAMPLE_RATE
            phase = (phase + freqHz / SAMPLE_RATE) % 1f
            // Authentic 4-bit 16-level quantized triangle wave
            val tri = if (phase < 0.5f) phase * 4f - 1f else 3f - phase * 4f
            val quantized = (tri * 7.5f).roundToInt() / 7.5f
            val env = noteEnvelope(i, count, attackMs = 3f, releaseMs = 6f, decayRate = decayRate, tSec = tSec)
            out[startIdx + i] += quantized * env * gain
        }
    }

    private fun renderNoiseTick(out: FloatArray, startMs: Int, durationMs: Int, gain: Float) {
        val startIdx = ((startMs / 1000.0) * SAMPLE_RATE).roundToInt().coerceIn(0, out.size)
        val count = ((durationMs / 1000.0) * SAMPLE_RATE).roundToInt()
            .coerceAtMost(out.size - startIdx)
        if (count <= 4) return

        var lfsr = 0x7FFF
        var hold = 1f
        for (i in 0 until count) {
            // Clock LFSR every 3 samples (~7.3 kHz metallic chiptune hat)
            if (i % 3 == 0) {
                val bit = (lfsr xor (lfsr shr 1)) and 1
                lfsr = (lfsr shr 1) or (bit shl 14)
                hold = if ((lfsr and 1) != 0) 1f else -1f
            }
            val tSec = i.toFloat() / SAMPLE_RATE
            val env = noteEnvelope(i, count, attackMs = 1f, releaseMs = 4f, decayRate = 45f, tSec = tSec)
            out[startIdx + i] += hold * env * gain
        }
    }

    private fun noteEnvelope(
        sampleIdx: Int,
        totalSamples: Int,
        attackMs: Float,
        releaseMs: Float,
        decayRate: Float,
        tSec: Float
    ): Float {
        val attackSamples = ((attackMs / 1000f) * SAMPLE_RATE).coerceAtLeast(1f)
        val releaseSamples = ((releaseMs / 1000f) * SAMPLE_RATE).coerceAtLeast(1f)
        val attack = (sampleIdx / attackSamples).coerceIn(0f, 1f)
        val release = ((totalSamples - 1 - sampleIdx) / releaseSamples).coerceIn(0f, 1f)
        val decay = exp((-decayRate * tSec).toDouble()).toFloat()
        return attack * release * decay
    }

    private fun quantizeToPcm16(mix: FloatArray): ShortArray {
        val out = ShortArray(mix.size)
        val fadeSamples = minOf(64, mix.size / 4)
        for (i in mix.indices) {
            var s = mix[i]
            if (fadeSamples > 0 && i < fadeSamples) {
                s *= i.toFloat() / fadeSamples
            } else if (fadeSamples > 0 && i >= mix.size - fadeSamples) {
                s *= (mix.size - 1 - i).toFloat() / fadeSamples
            }
            // Soft saturator keeps multi-channel peaks clean without harsh digital clipping
            val clamped = (s / (1f + kotlin.math.abs(s) * 0.65f))
                .coerceIn(-MASTER_PEAK, MASTER_PEAK)
            out[i] = (clamped * Short.MAX_VALUE).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return out
    }
}

/**
 * Lifecycle-safe Android static PCM player for 8-bit Easter egg cues.
 * Never requests system AudioFocus so active music playback stays uninterrupted.
 */
internal class ChiptuneSoundPlayer {
    private val activeTracks = mutableListOf<AudioTrack>()

    @Synchronized
    fun playTapBlip(step: Int) {
        pruneFinishedLocked()
        val samples = ChiptuneSynthesizer.synthesizeTapBlip(step)
        playStaticSamplesLocked(samples)
    }

    @Synchronized
    fun playEasterEggSoundtrack(
        bootMs: Int,
        growthMs: Int,
        fanfareMs: Int
    ) {
        stopAll()
        val samples = ChiptuneSynthesizer.synthesizeEasterEggTrack(
            bootMs = bootMs,
            growthMs = growthMs,
            fanfareMs = fanfareMs
        )
        playStaticSamplesLocked(samples)
    }

    @Synchronized
    fun stopAll() {
        activeTracks.forEach { track ->
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                }
                track.flush()
                track.release()
            }
        }
        activeTracks.clear()
    }

    private fun pruneFinishedLocked() {
        val iter = activeTracks.iterator()
        while (iter.hasNext()) {
            val t = iter.next()
            val done = runCatching {
                t.state != AudioTrack.STATE_INITIALIZED ||
                    t.playbackHeadPosition >= t.bufferSizeInFrames
            }.getOrDefault(true)
            if (done) {
                runCatching { t.release() }
                iter.remove()
            }
        }
    }

    private fun playStaticSamplesLocked(samples: ShortArray) {
        if (samples.isEmpty()) return
        runCatching {
            val byteSize = samples.size * 2
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(ChiptuneSynthesizer.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(byteSize)
                .build()

            val written = track.write(samples, 0, samples.size)
            if (written > 0) {
                activeTracks.add(track)
                track.play()
            } else {
                track.release()
            }
        }
    }
}
