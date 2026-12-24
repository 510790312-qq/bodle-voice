package com.bodle.voice

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pitch-preserving time stretch (WSOLA) for GPT-SoVITS Chinese
 * rate matching (1.1.15).
 *
 * Desktop measurement on the 狗狗大罗莉 sample: the reference
 * speaks ~5.5 chars/sec but zero-shot GPT output ran ~25%
 * slower, so generated Chinese is tempo-corrected toward the
 * reference rate (slider + emotion multipliers stack on top).
 * WSOLA (waveform-similarity overlap-add) changes duration
 * without shifting pitch, unlike the resampling pitch shift
 * used by emotion presets.
 */
object Tempo {

    /**
     * Stretch [x] by [speed]: speed > 1 = faster/shorter,
     * speed < 1 = slower/longer. Returns a copy when speed is
     * ~1 or the clip is too short to window.
     */
    fun timeStretch(x: FloatArray, sampleRate: Int, speed: Float): FloatArray {
        if (x.isEmpty() || !speed.isFinite() || speed <= 0f) return x.copyOf()
        if (abs(speed - 1f) < 0.01f) return x.copyOf()
        // ~64ms window at 24kHz, 16ms synthesis hop: long enough
        // to contain 2+ pitch periods of a low voice, short
        // enough to track syllable onsets.
        val frame = (sampleRate * 0.064).roundToInt().coerceAtLeast(256)
        val hopSyn = frame / 4
        if (x.size < frame * 2) return x.copyOf()
        val hopAna = hopSyn * speed.toDouble()
        val search = frame / 2
        val window = FloatArray(frame) {
            (0.5 - 0.5 * cos(2 * Math.PI * it / (frame - 1))).toFloat()
        }
        val outLen = (x.size / speed).roundToInt().coerceAtLeast(1)
        val out = FloatArray(outLen + frame)
        val norm = FloatArray(outLen + frame)
        // First frame verbatim (windowed).
        var anaPos = 0.0
        var synPos = 0
        var first = true
        while (synPos < outLen) {
            var start = anaPos.roundToInt()
            if (!first) {
                // WSOLA search: offset near the nominal analysis
                // position whose overlap best continues the
                // already-synthesised tail.
                val overlap = frame - hopSyn
                val tailStart = synPos
                var bestOffset = 0
                var bestScore = Double.NEGATIVE_INFINITY
                var offset = -search
                while (offset <= search) {
                    val cand = start + offset
                    if (cand >= 0 && cand + overlap <= x.size &&
                        tailStart + overlap <= out.size) {
                        var dot = 0.0
                        var e1 = 0.0
                        var e2 = 0.0
                        var i = 0
                        while (i < overlap) {
                            val a = out[tailStart + i].toDouble()
                            val b = x[cand + i].toDouble()
                            dot += a * b
                            e1 += a * a
                            e2 += b * b
                            i += 2 // stride 2: search cost halves
                        }
                        val score = dot / (sqrt(e1 * e2) + 1e-9)
                        if (score > bestScore) {
                            bestScore = score
                            bestOffset = offset
                        }
                    }
                    offset += 4
                }
                // Refine around the coarse winner.
                val coarse = bestOffset
                var fine = coarse - 3
                while (fine <= coarse + 3) {
                    val cand = start + fine
                    if (cand >= 0 && cand + overlap <= x.size &&
                        tailStart + overlap <= out.size) {
                        var dot = 0.0
                        var e1 = 0.0
                        var e2 = 0.0
                        for (i in 0 until overlap) {
                            val a = out[tailStart + i].toDouble()
                            val b = x[cand + i].toDouble()
                            dot += a * b
                            e1 += a * a
                            e2 += b * b
                        }
                        val score = dot / (sqrt(e1 * e2) + 1e-9)
                        if (score > bestScore) {
                            bestScore = score
                            bestOffset = fine
                        }
                    }
                    fine++
                }
                start += bestOffset
            }
            first = false
            for (i in 0 until frame) {
                val idx = synPos + i
                if (idx >= out.size) break
                val srcIdx = start + i
                val v = if (srcIdx in x.indices) x[srcIdx] else 0f
                val clean = if (v.isFinite()) v else 0f
                out[idx] += clean * window[i]
                norm[idx] += window[i]
            }
            anaPos += hopAna
            synPos += hopSyn
            if (anaPos > x.size - frame && speed >= 1f) break
            if (anaPos > x.size && speed < 1f) break
        }
        val result = FloatArray(outLen)
        for (i in 0 until outLen) {
            result[i] = if (norm[i] > 1e-4f) {
                (out[i] / norm[i]).coerceIn(-1.5f, 1.5f)
            } else 0f
        }
        return result
    }

    /**
     * Speed factor that moves [actualCharsPerSec] toward
     * [targetCharsPerSec], clamped so a bad rate estimate can
     * only bend tempo so far (desktop: needed ~1.25).
     */
    fun matchFactor(
        targetCharsPerSec: Double, actualCharsPerSec: Double,
    ): Float {
        if (targetCharsPerSec <= 0 || actualCharsPerSec <= 0 ||
            !targetCharsPerSec.isFinite() ||
            !actualCharsPerSec.isFinite()) return 1f
        return (targetCharsPerSec / actualCharsPerSec)
            .toFloat().coerceIn(0.80f, 1.40f)
    }
}
