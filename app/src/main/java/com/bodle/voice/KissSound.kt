package com.bodle.voice

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Synthesised kiss (mua / 么么哒 / 啵) segment.
 *
 * Neither ZipVoice nor GPT-SoVITS can read "mua" (no lexicon
 * entry; the English run drops it), and a phoneme mapping like
 * 木啊 reads as two syllables, not a lip smack. A real kiss is
 * mostly a short suction + lip-release pop: a brief rising
 * breath noise, then a resonant chirp sweeping down
 * (~1300 -> 450 Hz) with a fast decay and a tiny noise burst
 * at the release. That is synthesised here deterministically
 * so every mua sounds the same; count > 1 repeats the pop
 * (么么哒 = two).
 */
object KissSound {

    fun synth(sampleRate: Int = 24000, count: Int = 1): FloatArray {
        val pops = count.coerceIn(1, 4)
        val popLen = (sampleRate * 0.22).toInt()
        val gap = (sampleRate * 0.09).toInt()
        val out = FloatArray(popLen * pops + gap * (pops - 1) +
            sampleRate / 20)
        val rnd = Random(20261225)
        var lp = 0.0
        for (p in 0 until pops) {
            val base = p * (popLen + gap)
            var phase = 0.0
            for (i in 0 until popLen) {
                val t = i.toDouble() / sampleRate
                // Suction (0-55ms): breath noise swelling up,
                // lowpassed so it reads as lips parting, not hiss.
                val suction = if (t < 0.055) {
                    val env = (t / 0.055) * (t / 0.055)
                    lp += 0.18 * ((rnd.nextDouble() * 2 - 1) - lp)
                    lp * env * 0.55
                } else 0.0
                // Pop (from 55ms): chirp down with exp decay.
                val tp = t - 0.055
                val pop = if (tp >= 0) {
                    val freq = 450.0 + 850.0 * exp(-tp * 55.0)
                    phase += 2 * PI * freq / sampleRate
                    val env = exp(-tp * 34.0) *
                        (1 - exp(-tp * 400.0))
                    sin(phase) * env * 0.85
                } else 0.0
                // Release burst: 12ms of bright noise at the pop.
                val burst = if (tp in 0.0..0.012) {
                    (rnd.nextDouble() * 2 - 1) *
                        (1 - tp / 0.012) * 0.22
                } else 0.0
                out[base + i] = (suction + pop + burst)
                    .toFloat().coerceIn(-0.92f, 0.92f)
            }
        }
        return out
    }
}
