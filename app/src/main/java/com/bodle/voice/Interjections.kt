package com.bodle.voice

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Interjection （语气词） handling for ASR reference text.
 *
 * Desktop check (2026-12-25): Paraformer and Whisper both keep
 * 嗯/哎呀/哈哈/哦 in the transcript, and no text cleaning in
 * the app deletes them. The real gap is non-speech sounds:
 * a kiss (mua) has no ASR token, so it vanished from the
 * reference text and the clone never learned it was there.
 * [normalizeAsr] maps the spellings ASR does emit for a kiss
 * to "mua"; [detectKiss] finds an isolated lip-pop burst in
 * the reference audio so the transcript can carry it.
 */
object Interjections {

    /** ASR spellings of a kiss -> mua. Conservative: only
     *  unambiguous forms, never rewrite ordinary words. */
    fun normalizeAsr(text: String): String = text
        .replace("么么哒", "mua")
        .replace("木啊", "mua")
        .replace("么么", "mua")
        .replace(Regex("(?i)\\bmua+\\b"), "mua")

    /**
     * Positions (seconds) of isolated kiss pops: a 30-160ms
     * loud burst surrounded by >=120ms of near-silence on both
     * sides (or the clip edge), with high zero-crossing rate
     * (lip release is noisy, not voiced). Ordinary plosives
     * inside speech have no silence around them, so they do
     * not fire. Returns at most 4 positions.
     */
    fun detectKiss(x: FloatArray, sampleRate: Int): List<Double> {
        if (x.isEmpty() || sampleRate <= 0) return emptyList()
        var peak = 0f
        for (v in x) if (v.isFinite() && abs(v) > peak) peak = abs(v)
        if (peak < 0.05f) return emptyList()
        val frame = (sampleRate / 100).coerceAtLeast(1) // 10ms
        val frames = x.size / frame
        if (frames < 10) return emptyList()
        val rms = DoubleArray(frames)
        val zcr = DoubleArray(frames)
        for (f in 0 until frames) {
            var acc = 0.0; var cross = 0
            val start = f * frame
            for (i in start until start + frame) {
                val v = if (x[i].isFinite()) x[i].toDouble() else 0.0
                acc += v * v
                if (i > start && (x[i] >= 0) != (x[i - 1] >= 0)) cross++
            }
            rms[f] = sqrt(acc / frame)
            zcr[f] = cross.toDouble() / frame
        }
        // Real sample (2026-12-25): pop peak is the clip peak
        // but 10ms RMS only reaches ~18% of it (three short
        // micro-bursts), so 0.25 never fired. 0.10 catches it;
        // the surrounding-silence guard keeps plosives out.
        val loud = peak * 0.10
        val quiet = peak * 0.04
        val hits = mutableListOf<Double>()
        var f = 0
        while (f < frames && hits.size < 4) {
            if (rms[f] < loud) { f++; continue }
            var end = f
            while (end < frames && rms[end] >= quiet) end++
            val burstFrames = end - f
            val beforeQuiet = (maxOf(0, f - 12) until f)
                .all { rms[it] < loud }
            val afterQuiet = (end until minOf(frames, end + 12))
                .all { rms[it] < quiet }
            // Real pop: mean ZCR ~0.45 and crest factor
            // (peak/RMS) ~5; voiced speech that slips past
            // the loud threshold sits at ZCR ~0.1, crest ~2.7.
            var zcrSum = 0.0; for (i in f until end) zcrSum += zcr[i]
            val noisy = end > f && zcrSum / (end - f) > 0.2
            var burstPeak = 0f
            for (i in f * frame until minOf(x.size, end * frame)) {
                if (abs(x[i]) > burstPeak) burstPeak = abs(x[i])
            }
            var rmsSum = 0.0; for (i in f until end) rmsSum += rms[i]
            val burstRms = if (end > f) rmsSum / (end - f) else 0.0
            val crest = burstRms > 0 && burstPeak / burstRms > 3.5
            if (burstFrames in 3..26 && beforeQuiet && afterQuiet &&
                noisy && crest) {
                hits.add(f * frame.toDouble() / sampleRate)
                f = end + 12
            } else {
                f = maxOf(end, f + 1)
            }
        }
        return hits
    }

    /**
     * Extract the speaker's own real kiss segment for reuse
     * at generation time: a synthesised mua still sounded
     * off to Bodle, but the voice's own recorded mua is by
     * definition alike. Segment spans the closed-lip hum
     * before the pop (hit-140ms) through the murmur tail
     * (hit+230ms), edge-faded and peak-normalised to 0.85
     * (generation re-matches level to context). Returns
     * null when no kiss is detected. Picks the loudest hit.
     */
    fun extractKiss(x: FloatArray, sampleRate: Int): FloatArray? =
        extractKissScored(x, sampleRate)?.first

    /**
     * Same extraction across every stored reference segment
     * (main + extras). A voice extracted before 1.1.20 has no
     * stored kiss file, and its mua usually sits at the tail
     * of the clip — outside the main reference window, in an
     * extra segment — so checking only the main reference
     * silently fell back to the synth. Picks the most
     * credible hit across segments (see score in
     * [extractKissScored]).
     */
    fun extractKissFrom(
        refs: List<FloatArray>, sampleRate: Int,
    ): FloatArray? {
        var best: FloatArray? = null
        var bestScore = 0f
        for (ref in refs) {
            val (seg, score) = extractKissScored(ref, sampleRate)
                ?: continue
            if (score > bestScore) {
                bestScore = score
                best = seg
            }
        }
        return best
    }

    /**
     * Segment plus a credibility score for cross-segment
     * comparison: pop peak squared over clip peak. A real
     * mua pop is both loud in absolute terms and the loudest
     * event of its clip (peak/clipPeak near 1); a quiet click
     * in a near-silent extra segment scores low on the first
     * factor, a burst buried under loud speech on the second.
     * Within one clip the score is monotonic in pop peak, so
     * single-clip behaviour (loudest hit wins) is unchanged.
     */
    private fun extractKissScored(
        x: FloatArray, sampleRate: Int,
    ): Pair<FloatArray, Float>? {
        val hits = detectKiss(x, sampleRate)
        if (hits.isEmpty()) return null
        var clipPeak = 0f
        for (v in x) {
            if (v.isFinite() && abs(v) > clipPeak) clipPeak = abs(v)
        }
        if (clipPeak <= 0f) return null
        var best: FloatArray? = null
        var bestPeak = 0f
        for (hit in hits) {
            val start = maxOf(0,
                ((hit - 0.14) * sampleRate).toInt())
            val end = minOf(x.size,
                ((hit + 0.23) * sampleRate).toInt())
            if (end - start < sampleRate / 5) continue
            var peak = 0f
            for (i in start until end) {
                if (x[i].isFinite() && abs(x[i]) > peak) {
                    peak = abs(x[i])
                }
            }
            if (peak <= bestPeak) continue
            bestPeak = peak
            val seg = FloatArray(end - start) {
                val v = x[start + it]
                if (v.isFinite()) v else 0f
            }
            val fade = minOf(sampleRate / 200, seg.size / 4)
            for (i in 0 until fade) {
                val g = i.toFloat() / fade
                seg[i] *= g
                seg[seg.size - 1 - i] *= g
            }
            if (peak > 0f) {
                val scale = 0.85f / peak
                for (i in seg.indices) seg[i] *= scale
            }
            best = seg
        }
        val seg = best ?: return null
        return seg to bestPeak * bestPeak / clipPeak
    }

    /**
     * Insert "mua" into [text] at the rough position of each
     * detected kiss (position fraction of the clip mapped onto
     * the transcript length). Already-present mua is left
     * alone; detection only fills the gap ASR cannot express.
     */
    fun insertKisses(
        text: String, positionsSec: List<Double>, durationSec: Double,
    ): String {
        if (positionsSec.isEmpty() || durationSec <= 0) return text
        if (text.contains("mua", ignoreCase = true)) return text
        var result = text
        // Insert from the end so earlier offsets stay valid.
        for (pos in positionsSec.sortedDescending()) {
            val frac = (pos / durationSec).coerceIn(0.0, 1.0)
            val at = when {
                frac > 0.85 -> result.length
                frac < 0.15 -> 0
                else -> (frac * result.length).toInt()
            }.coerceIn(0, result.length)
            result = result.substring(0, at) + "mua" +
                result.substring(at)
        }
        return result
    }
}
