package com.bodle.voice

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Offline Chinese ASR (Paraformer small int8) for reference transcripts. */
object Asr {
    private var recognizer: OfflineRecognizer? = null

    @Synchronized
    private fun get(assets: AssetManager): OfflineRecognizer {
        recognizer?.let { return it }
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                paraformer = OfflineParaformerModelConfig(
                    model = "model/asr-paraformer.int8.onnx",
                ),
                tokens = "model/asr-tokens.txt",
                numThreads = 2,
            ),
        )
        return OfflineRecognizer(assets, config).also { recognizer = it }
    }

    /** Transcribe a 24 kHz mono PCM16 WAV file. */
    fun transcribeWav(assets: AssetManager, wav: File): String {
        val bytes = wav.readBytes()
        // skip 44-byte WAV header written by Douyin.extractReferenceWav
        val pcm = ByteBuffer.wrap(bytes, 44, bytes.size - 44)
            .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples24k = FloatArray(pcm.remaining()) { pcm.get(it) / 32768f }
        // resample 24k -> 16k
        val n = samples24k.size * 2 / 3
        val samples = FloatArray(n) { i ->
            val pos = i * 1.5
            val idx = pos.toInt().coerceAtMost(samples24k.size - 2)
            val frac = (pos - idx).toFloat()
            samples24k[idx] * (1 - frac) + samples24k[idx + 1] * frac
        }
        val rec = get(assets)
        val stream = rec.createStream()
        stream.acceptWaveform(samples, 16000)
        rec.decode(stream)
        val text = rec.getResult(stream).text
        stream.release()
        return text.trim()
    }
}
