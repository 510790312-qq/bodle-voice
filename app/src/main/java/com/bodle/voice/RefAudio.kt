package com.bodle.voice

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Reference-audio cleanup for voice cloning.
 *
 * 1.1.14 always picked a ~6s window, spectral-gate denoised
 * (floor 0.08) and RMS-normalised, and denoised again at
 * generation time. That fixed the 狗狗大罗莉 hiss (quiet
 * source, peak 0.28, high constant noise/BGM floor) but
 * Bodle judged ordinary voices less alike than 1.1.13.
 * Desktop A/B (speaker-embedding cosine vs held-out original):
 * denoise floor 0.08 cost 0.04-0.09 cosine on both the noisy
 * sample and a clean reference, the shorter window cost
 * ~0.03, RMS vs peak normalisation was minor. The gate eats
 * breath/timbre detail the clone needs.
 *
 * 1.1.18 is adaptive: clean references (frame-RMS p90/p10
 * >= 24dB; clean sample measured 41dB, 狗狗大罗莉 20dB)
 * take the exact 1.1.13 route (first 9.5s, peak normalise,
 * no denoise; generation-time identity). Only noisy sources
 * get window selection + light denoise (floor 0.30), which
 * on 狗狗大罗莉 still moved the generated pause floor from
 * -17.5dB (legacy) to -27.8dB (strong gate: -31.8dB).
 */
object RefAudio {
    private const val SR = 24000

    /** Frame-RMS p90/p10 in dB; >= this counts as clean. */
    private const val CLEAN_SNR_DB = 24.0

    fun snrDb(x: FloatArray): Double {
        val frame = SR / 40 // 25ms
        val frames = x.size / frame
        if (frames < 10) return 99.0
        val fr = DoubleArray(frames)
        for (f in 0 until frames) {
            var acc = 0.0
            val base = f * frame
            for (i in 0 until frame) {
                val v = x[base + i].toDouble()
                if (v.isFinite()) acc += v * v
            }
            fr[f] = sqrt(acc / frame)
        }
        fr.sort()
        val p10 = fr[(frames * 0.10).toInt()]
        val p90 = fr[(frames * 0.90).toInt().coerceAtMost(frames - 1)]
        return 20.0 * kotlin.math.log10(p90 / maxOf(p10, 1e-9))
    }

    fun isClean(x: FloatArray): Boolean = snrDb(x) >= CLEAN_SNR_DB

    /**
     * Clean a 24kHz mono reference, adaptively (see class doc).
     * Extraction (selectWindow=true): clean sources take the
     * 1.1.13 legacy segment; noisy sources get best-window +
     * light denoise. Generation (selectWindow=false): clean
     * stored references pass through untouched (1.1.13 exact);
     * noisy stored references get light denoise only.
     */
    fun clean(x: FloatArray, selectWindow: Boolean): FloatArray {
        if (x.size < SR / 2) return x
        if (isClean(x)) {
            return if (selectWindow) legacySegment(x) else x.copyOf()
        }
        val seg = if (selectWindow) pickWindow(x) else x
        return cleanSegment(seg)
    }

    /** Exact 1.1.13 extraction segment: skip leading silence,
     * up to 9.5s, trim trailing silence, peak-normalise. */
    private fun legacySegment(x: FloatArray): FloatArray {
        val win = SR / 10 // 0.1s
        fun rms(from: Int): Double {
            var acc = 0.0; var n = 0
            for (i in from until minOf(from + win, x.size)) {
                acc += x[i].toDouble() * x[i]; n++
            }
            return if (n == 0) 0.0 else sqrt(acc / n)
        }
        var start = 0
        while (start + win < x.size && rms(start) < 0.02) start += win
        if (start > SR * 4) start = 0
        var end = minOf(x.size, start + SR * 19 / 2)
        while (end - win > start + SR * 3 && rms(end - win) < 0.01) {
            end -= win
        }
        val segment = x.copyOfRange(start, end)
        var peak = 0f
        for (v in segment) peak = maxOf(peak, abs(v))
        val gain = (0.95f / maxOf(peak, 0.001f)).coerceAtMost(4f)
        for (i in segment.indices) {
            segment[i] = (segment[i] * gain).coerceIn(-1f, 1f)
        }
        return segment
    }

    /**
     * Main segment (identical to clean(selectWindow=true), so
     * the ASR transcript still aligns) plus up to
     * [maxSegments]-1 extra clean windows from elsewhere in the
     * source. Extra segments carry no transcript; generation
     * averages their speaker embeddings with the main segment's
     * (1.1.15 multi-segment reference). Short sources return
     * just the main segment.
     */
    fun cleanSegments(
        x: FloatArray, maxSegments: Int = 4,
    ): List<FloatArray> {
        if (x.size < SR / 2) return listOf(x)
        val out = ArrayList<FloatArray>()
        val used = ArrayList<Pair<Int, Int>>()
        var bestScore: Double
        if (isClean(x)) {
            // 1.1.13 main segment; extras (GPT embedding only)
            // come from after it, undenoised like the main.
            out.add(legacySegment(x))
            used.add(0 to minOf(x.size, SR * 19 / 2 + SR * 4))
            bestScore = 1.0
        } else {
            val main = pickWindowRange(x, emptyList())
            out.add(cleanSegment(
                trimEdges(x.copyOfRange(main.first, main.second))))
            used.add(main.first to main.second)
            bestScore = main.third
        }
        if (maxSegments <= 1) return out
        while (out.size < maxSegments) {
            val next = pickWindowRange(x, used)
            // Quality gate: an extra window much worse than the
            // main one (BGM/laughs/long pauses) would drag the
            // averaged embedding away from the voice.
            if (next.third < bestScore * 0.55 || next.third <= 0) break
            used.add(next.first to next.second)
            val seg = trimEdges(x.copyOfRange(next.first, next.second))
            out.add(if (isClean(seg)) peakNormalize(seg)
                else cleanSegment(seg))
            if (next.third > bestScore) bestScore = next.third
        }
        return out
    }

    private fun peakNormalize(input: FloatArray): FloatArray {
        val seg = input.copyOf()
        var peak = 0f
        for (v in seg) peak = maxOf(peak, abs(v))
        val gain = (0.95f / maxOf(peak, 0.001f)).coerceAtMost(4f)
        for (i in seg.indices) {
            seg[i] = (seg[i] * gain).coerceIn(-1f, 1f)
        }
        return seg
    }

    private fun cleanSegment(input: FloatArray): FloatArray {
        // Light gate (floor 0.30, was 0.08 in 1.1.14): strong
        // gating cost measurable speaker similarity.
        var seg = JaEngine.spectralGate(input, SR, hpHz = 70.0, floor = 0.30f)
        // RMS target matches typical ZipVoice prompt level; gain
        // capped so a near-silent clip is not blown up.
        var acc = 0.0
        for (v in seg) if (v.isFinite()) acc += v.toDouble() * v
        val rms = sqrt(acc / seg.size)
        if (rms > 1e-6) {
            val gain = minOf(0.12 / rms, 4.0)
            for (i in seg.indices) {
                seg[i] = if (seg[i].isFinite())
                    (seg[i] * gain).toFloat() else 0f
            }
        }
        var peak = 0f
        for (v in seg) peak = maxOf(peak, abs(v))
        if (peak > 0.95f) {
            val g = 0.95f / peak
            for (i in seg.indices) seg[i] *= g
        }
        // Short edge fades: no click at prompt boundaries.
        val fade = minOf(SR / 50, seg.size / 4)
        for (i in 0 until fade) {
            val g = i.toFloat() / fade
            seg[i] *= g
            seg[seg.size - 1 - i] *= g
        }
        return seg
    }

    /**
     * Best ~6s speech window in the first 30s, cut at a natural
     * pause. Score rewards continuously voiced, high-SNR speech
     * and mildly prefers earlier windows (intro BGM/laughs score
     * low on voiced ratio; late windows with long pauses inflate
     * SNR but starve the clone of speech, so SNR is log-capped).
     */
    private fun pickWindow(x: FloatArray): FloatArray {
        val range = pickWindowRange(x, emptyList())
        return trimEdges(x.copyOfRange(range.first, range.second))
    }

    /**
     * Best ~6s speech window range (start, end, score) avoiding
     * [exclude] ranges. Score -1 when no window fits.
     */
    private fun pickWindowRange(
        x: FloatArray, exclude: List<Pair<Int, Int>>,
    ): Triple<Int, Int, Double> {
        val winLen = SR * 6
        if (x.size <= SR * 17 / 2) {
            return if (exclude.isEmpty()) {
                Triple(0, x.size, 1.0)
            } else Triple(0, 0, -1.0)
        }
        val frame = SR / 40 // 25ms
        val frames = x.size / frame
        val fr = DoubleArray(frames)
        for (f in 0 until frames) {
            var acc = 0.0
            val base = f * frame
            for (i in 0 until frame) {
                val v = x[base + i].toDouble()
                acc += v * v
            }
            fr[f] = sqrt(acc / frame)
        }
        val winFrames = winLen / frame
        var bestStart = -1
        var bestScore = Double.NEGATIVE_INFINITY
        var startF = 0
        val maxStartF = minOf(frames - winFrames, SR * 24 / frame)
        while (startF <= maxStartF) {
            val candStart = startF * frame
            val candEnd = candStart + winLen
            if (exclude.any { candStart < it.second && candEnd > it.first }) {
                startF += SR / 2 / frame
                continue
            }
            val slice = fr.copyOfRange(startF, startF + winFrames)
                .sortedArray()
            val p10 = slice[(slice.size * 0.10).toInt()]
            val p90 = slice[(slice.size * 0.90).toInt()
                .coerceAtMost(slice.size - 1)]
            val snr = p90 / maxOf(p10, 1e-6)
            var voiced = 0
            for (i in startF until startF + winFrames) {
                if (fr[i] > p90 * 0.25) voiced++
            }
            val voicedRatio = voiced.toDouble() / winFrames
            var clip = 0
            var i = startF * frame
            val endI = minOf(x.size, i + winLen)
            while (i < endI) {
                if (abs(x[i]) > 0.98f) clip++
                i += 7
            }
            val score = voicedRatio * ln(1.0 + minOf(snr, 25.0)) -
                (startF * frame / SR) * 0.01 -
                if (clip > 20) 0.3 else 0.0
            if (score > bestScore) {
                bestScore = score
                bestStart = startF * frame
            }
            startF += SR / 2 / frame
        }
        if (bestStart < 0) return Triple(0, 0, -1.0)
        // Cut at the quietest 0.3s stretch between 4.5s and 8s
        // into the window: a sentence boundary, not mid-word.
        var end = minOf(x.size, bestStart + SR * 8)
        val searchFrom = bestStart + SR * 9 / 2
        if (end > searchFrom + SR / 2) {
            var bestCut = end
            var bestEnergy = Double.MAX_VALUE
            var c = searchFrom
            val probe = SR * 3 / 10
            while (c + probe <= end) {
                var acc = 0.0
                for (i in c until c + probe) {
                    val v = x[i].toDouble()
                    acc += v * v
                }
                if (acc < bestEnergy) {
                    bestEnergy = acc
                    bestCut = c + probe / 2
                }
                c += SR / 20
            }
            end = bestCut
        }
        // The 8s end extension must not run into an excluded
        // (already used) segment.
        for (excl in exclude) {
            if (excl.first > bestStart && end > excl.first) {
                end = excl.first
            }
        }
        if (end - bestStart < SR * 3) return Triple(0, 0, -1.0)
        return Triple(bestStart, end, bestScore)
    }

    /** Trim leading/trailing near-silence, keep 0.1s margins. */
    private fun trimEdges(x: FloatArray): FloatArray {
        val win = SR / 10
        fun rms(from: Int): Double {
            var acc = 0.0
            var n = 0
            for (i in from until minOf(from + win, x.size)) {
                acc += x[i].toDouble() * x[i]
                n++
            }
            return if (n == 0) 0.0 else sqrt(acc / n)
        }
        var peakRms = 0.0
        var p = 0
        while (p + win <= x.size) {
            peakRms = maxOf(peakRms, rms(p))
            p += win
        }
        val thresh = maxOf(0.004, peakRms * 0.08)
        var start = 0
        while (start + win < x.size && rms(start) < thresh) start += win
        var end = x.size
        while (end - win > start + SR * 3 && rms(end - win) < thresh) {
            end -= win
        }
        start = maxOf(0, start - win)
        end = minOf(x.size, end + win)
        return if (end - start >= SR * 2) x.copyOfRange(start, end) else x
    }
}
