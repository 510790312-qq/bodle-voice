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
        val loud = peak * 0.25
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
            val noisy = (f until end).any { zcr[it] > 0.08 }
            if (burstFrames in 3..26 && beforeQuiet && afterQuiet &&
                noisy) {
                hits.add(f * frame.toDouble() / sampleRate)
                f = end + 12
            } else {
                f = maxOf(end, f + 1)
            }
        }
        return hits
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
