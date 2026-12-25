package com.bodle.voice

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pitch-preserving time stretch (WSOLA) for GPT-SoVITS
 * fine-tuned-voice Chinese rate matching (1.1.15, narrowed
 * to FT voices in 1.1.17).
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
                            i += 4 // stride 4: search cost quarters, offset quality unchanged at 20ms frames
                        }
                        val score = dot / (sqrt(e1 * e2) + 1e-9)
                        if (score > bestScore) {
                            bestScore = score
                            bestOffset = offset
                        }
                    }
                    offset += 8
                }
                // Refine around the coarse winner.
                val coarse = bestOffset
                var fine = coarse - 7
                while (fine <= coarse + 7) {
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
            .toFloat().coerceIn(0.85f, 1.30f)
    }

    /**
     * Correction actually applied to a generated segment.
     * Damped toward 1 (rate estimates from one short reference
     * are noisy; full correction overshot on device in 1.1.15)
     * and skipped for very short text, where fixed head/tail
     * silence dominates the measured rate. FT quantized output
     * ran ~23% slow on desktop (raw factor ~1.25), so the
     * 1.30 clamp still covers it after damping (1.21).
     */
    fun rateFactor(
        targetCharsPerSec: Double, actualCharsPerSec: Double,
        chars: Int,
    ): Float {
        if (chars < 5) return 1f
        val raw = matchFactor(targetCharsPerSec, actualCharsPerSec)
        return 1f + (raw - 1f) * 0.85f
    }

    /**
     * ZipVoice-path correction (1.1.19 语速跟样本一样）.
     * ZipVoice already copies prompt prosody loosely, so this
     * only bends the residual error: half damping and a tight
     * clamp, skipped under 8 chars where silence dominates the
     * measured rate. Desktop A/B (fast/normal/slow references)
     * kept post-correction rate error under 10% without the
     * rushed WSOLA of the full-strength 1.1.15 correction.
     */
    fun zipRateFactor(
        targetCharsPerSec: Double, actualCharsPerSec: Double,
        chars: Int,
    ): Float {
        if (chars < 8) return 1f
        if (targetCharsPerSec <= 0 || actualCharsPerSec <= 0 ||
            !targetCharsPerSec.isFinite() ||
            !actualCharsPerSec.isFinite()) return 1f
        val raw = (targetCharsPerSec / actualCharsPerSec)
            .toFloat().coerceIn(0.90f, 1.15f)
        return 1f + (raw - 1f) * 0.5f
    }

    /**
     * Duration with leading/trailing silence trimmed (20ms
     * frames, threshold relative to the clip peak so a quiet
     * reference and a loud generation trim alike). Internal
     * pauses stay: they are part of the speech rate. Returns
     * 0 for an all-silence clip.
     */
    fun trimmedSeconds(x: FloatArray, sampleRate: Int): Double {
        if (x.isEmpty() || sampleRate <= 0) return 0.0
        var peak = 0f
        for (v in x) if (v.isFinite() && abs(v) > peak) peak = abs(v)
        if (peak <= 0f) return 0.0
        val frame = (sampleRate / 50).coerceAtLeast(1)
        val thresh = peak * 0.06f
        fun framePeak(start: Int): Float {
            var m = 0f
            val end = minOf(start + frame, x.size)
            for (i in start until end) {
                val a = abs(x[i])
                if (a.isFinite() && a > m) m = a
            }
            return m
        }
        var first = 0
        while (first + frame <= x.size &&
            framePeak(first) < thresh) first += frame
        var last = x.size
        while (last - frame >= first &&
            framePeak(last - frame) < thresh) last -= frame
        if (last <= first) return 0.0
        return (last - first).toDouble() / sampleRate
    }
}
