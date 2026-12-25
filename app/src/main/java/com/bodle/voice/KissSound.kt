package com.bodle.voice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Synthesised kiss (mua / 么么哒 / 啵) segment, fallback for
 * voices whose reference contains no real kiss to reuse
 * (see Interjections.extractKiss).
 *
 * Parameters measured from a real sample (k小9, 2026-12-25).
 * Bodle judged the first tonal chirp unlike, and the second
 * synth (loud hum + sustained bandpassed pop) still "还差点
 * 意思". Re-measured against the sample, that version had:
 * hum peak 7% of pop peak (real: 3%), pop RMS ~4x too high
 * (16 ms decay + filter ringing vs real ~6 ms), and no tail.
 * A real mua is: 120 ms closed-lip nasal hum (fundamental
 * dominant, 96% of energy below 500 Hz, peak ~3% of the
 * pop), three lip-release micro-bursts ~15 ms apart
 * (broadband, resonance ~4.8 kHz, centroid ~5.6 kHz, fast
 * decay), then a ~120 ms low murmur/breath tail. Repeats
 * vary slightly (pitch/timing/level) so 么么哒 does not
 * sound like the same sample pasted twice.
 */
object KissSound {

    private var variant = 0

    fun synth(sampleRate: Int = 24000, count: Int = 1): FloatArray {
        val pops = count.coerceIn(1, 4)
        val kissLen = (sampleRate * 0.36).toInt()
        val gap = (sampleRate * 0.16).toInt()
        val out = FloatArray(kissLen * pops + gap * (pops - 1))
        for (p in 0 until pops) {
            val seg = synthOne(sampleRate)
            seg.copyInto(out, p * (kissLen + gap))
        }
        return out
    }

    private fun synthOne(sampleRate: Int): FloatArray {
        val rnd = Random(20261225 + variant++ * 7919)
        val n = (sampleRate * 0.36).toInt()
        val out = FloatArray(n)
        // Nasal hum 0-120 ms: fundamental-dominant harmonic
        // stack, pitch falling ~3%, peak ~2% of pop peak.
        val f0 = 345.0 * rnd.nextDouble(0.97, 1.03)
        val humLen = (sampleRate * 0.12).toInt()
        var phase = 0.0
        for (i in 0 until humLen) {
            val t = i.toDouble() / sampleRate
            phase += 2 * PI * f0 * (1 - 0.03 * t / 0.12) / sampleRate
            val env = minOf(1.0, t / 0.025) *
                minOf(1.0, (0.12 - t) / 0.015 + 0.25)
            val v = sin(phase) + 0.18 * sin(2 * phase) +
                0.05 * sin(3 * phase)
            out[i] += (v * env * 0.016).toFloat()
        }
        // Lip-release noise: resonant bandpass at 4.8 kHz
        // plus differentiated noise for the high-frequency
        // skirt (real centroid ~5.6 kHz, 17% above 8 kHz).
        val w0 = 2 * PI * 4800.0 / sampleRate
        val alpha = sin(w0) / (2 * 0.7)
        val cosw = cos(w0)
        val b0 = alpha; val b2 = -alpha
        val a0 = 1 + alpha; val a1 = -2 * cosw; val a2 = 1 - alpha
        val noise = DoubleArray(n)
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        var prevWhite = 0.0
        for (i in 0 until n) {
            val white = rnd.nextDouble() * 2 - 1
            val y = (b0 * white + b2 * x2 - a1 * y1 -
                a2 * y2) / a0
            x2 = x1; x1 = white; y2 = y1; y1 = y
            noise[i] = y + (white - prevWhite) * 0.35
            prevWhite = white
        }
        val bursts = listOf(0.120 to 0.55, 0.135 to 0.38,
            0.152 to 0.88).map { (off, a) ->
            off * rnd.nextDouble(0.97, 1.03) to
                a * rnd.nextDouble(0.9, 1.1)
        }
        var popPeak = 0.0
        val pop = DoubleArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / sampleRate
            var amp = 0.0
            for ((off, a) in bursts) {
                val tp = t - off
                if (tp >= 0) amp += a * exp(-tp / 0.006) *
                    (1 - exp(-tp / 0.0008))
            }
            pop[i] = noise[i] * amp
            if (kotlin.math.abs(pop[i]) > popPeak) {
                popPeak = kotlin.math.abs(pop[i])
            }
        }
        if (popPeak > 0) {
            val scale = 0.85 / popPeak
            for (i in 0 until n) out[i] += (pop[i] * scale).toFloat()
        }
        // Tail murmur 175-300 ms: low harmonic + breath,
        // decaying; the real sample keeps murmuring after
        // the pop instead of cutting to silence.
        val tailStart = (sampleRate * 0.175).toInt()
        val tailEnd = minOf(n, (sampleRate * 0.30).toInt())
        var breathState = 0.0
        for (i in tailStart until tailEnd) {
            val t = (i - tailStart).toDouble() / sampleRate
            val env = minOf(1.0, t / 0.02) * exp(-t / 0.07)
            val murmur = sin(2 * PI * 305 * t) +
                0.3 * sin(2 * PI * 610 * t)
            breathState += ((rnd.nextDouble() * 2 - 1) -
                breathState) / 24.0
            out[i] += ((murmur * 0.020 + breathState * 0.05) *
                env).toFloat()
        }
        for (i in out.indices) {
            out[i] = out[i].coerceIn(-0.92f, 0.92f)
        }
        return out
    }

    /**
     * Scale a stored real kiss segment so its pop peak sits
     * just above the surrounding speech peak (real sample:
     * pop is the loudest event in the clip). [contextPeak]
     * <= 0 means no context yet: use a plain 0.85 peak.
     * Repeat plays alternate a small level step so 么么哒
     * is not two identical pastes.
     */
    fun matchContext(samples: FloatArray, contextPeak: Float): FloatArray {
        var peak = 0f
        for (v in samples) {
            if (v.isFinite() && kotlin.math.abs(v) > peak) {
                peak = kotlin.math.abs(v)
            }
        }
        if (peak <= 0f) return samples
        val target = if (contextPeak > 0.05f) {
            (contextPeak * 1.05f).coerceIn(0.45f, 0.92f)
        } else 0.85f
        val step = if (variant++ % 2 == 0) 1.0f else 0.96f
        val scale = target * step / peak
        return FloatArray(samples.size) {
            (samples[it] * scale).coerceIn(-0.95f, 0.95f)
        }
    }
}
