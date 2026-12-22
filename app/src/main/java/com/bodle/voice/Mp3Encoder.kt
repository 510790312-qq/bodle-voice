package com.bodle.voice

import de.sciss.jump3r.lowlevel.LameEncoder
import java.io.File
import java.io.FileOutputStream
import javax.sound.sampled.AudioFormat

/** Encodes mono float samples to a 128 kbps MP3 file with Jump3r (pure Java LAME). */
object Mp3Encoder {
    fun encode(samples: FloatArray, sampleRate: Int, outFile: File) {
        val source = AudioFormat(sampleRate.toFloat(), 16, 1, true, false)
        val encoder = LameEncoder(
            source, 128, LameEncoder.CHANNEL_MODE_MONO,
            LameEncoder.QUALITY_HIGH, false,
        )
        try {
            val pcmChunk = ByteArray(encoder.getPCMBufferSize())
            val mp3Chunk = ByteArray(encoder.getMP3BufferSize())
            FileOutputStream(outFile).use { out ->
                var offset = 0
                while (offset < samples.size) {
                    val count = minOf(pcmChunk.size / 2, samples.size - offset)
                    for (i in 0 until count) {
                        val raw = samples[offset + i]
                        val clean = if (raw.isFinite()) raw.coerceIn(-1f, 1f) else 0f
                        val v = kotlin.math.round(clean * 32767f).toInt()
                        pcmChunk[i * 2] = (v and 0xFF).toByte()
                        pcmChunk[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
                    }
                    val written = encoder.encodeBuffer(pcmChunk, 0, count * 2, mp3Chunk)
                    if (written < 0) throw IllegalStateException("MP3 编码失败（$written）")
                    if (written > 0) out.write(mp3Chunk, 0, written)
                    offset += count
                }
                while (true) {
                    val written = encoder.encodeFinish(mp3Chunk)
                    if (written < 0) throw IllegalStateException("MP3 编码失败（$written）")
                    if (written == 0) break
                    out.write(mp3Chunk, 0, written)
                }
            }
        } finally {
            encoder.close()
        }
    }
}
