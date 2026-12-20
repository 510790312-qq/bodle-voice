package com.bodle.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Offline Chinese ASR (Paraformer small int8) for reference transcripts.
 * The 82MB model is downloaded on first use instead of bundled, keeping
 * the APK small enough for phone installers to parse reliably.
 */
object Asr {
    private var recognizer: OfflineRecognizer? = null
    private const val MODEL_SIZE = 81828675L
    private val MODEL_URLS = listOf(
        "https://hf-mirror.com/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main/model.int8.onnx",
        "https://huggingface.co/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main/model.int8.onnx",
    )
    private val TOKENS_URLS = listOf(
        "https://hf-mirror.com/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main/tokens.txt",
        "https://huggingface.co/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main/tokens.txt",
    )

    private fun download(
        urls: List<String>, dest: File, expectedSize: Long = -1,
        onProgress: (Int) -> Unit,
    ) {
        var lastError: Exception? = null
        for (url in urls) {
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000
                    readTimeout = 60000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "BodleVoice")
                }
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("下载服务器返回 ${conn.responseCode}")
                }
                val total = if (conn.contentLengthLong > 0) conn.contentLengthLong else expectedSize
                val part = File(dest.parentFile, dest.name + ".part")
                var done = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(part).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            done += n
                            if (total > 0) onProgress((done * 100 / total).toInt())
                        }
                    }
                }
                if (expectedSize > 0 && part.length() != expectedSize) {
                    part.delete()
                    throw IllegalStateException("下载不完整")
                }
                if (dest.exists()) dest.delete()
                part.renameTo(dest)
                return
            } catch (e: Exception) { lastError = e }
        }
        throw IllegalStateException("语音识别模型下载失败：${lastError?.message}")
    }

    @Synchronized
    private fun get(context: Context, onProgress: (Int) -> Unit): OfflineRecognizer {
        recognizer?.let { return it }
        // Mini package: native engine libraries are downloaded once
        // and loaded by path before any sherpa class is touched.
        if (BuildConfig.MINI) {
            val mirror = context.getSharedPreferences("bodle_voice", Context.MODE_PRIVATE)
                .getString("update_mirror", "")?.trim() ?: ""
            EngineLibs.ensure(context, mirror,
                download = { url, dest, size, onDl ->
                    download(listOf(url), dest, size) { pct ->
                        onDl(size * pct / 100, size, 0.0)
                    }
                },
                onStatus = { onProgress(0) })
        }
        val dir = File(context.filesDir, "asr").apply { mkdirs() }
        val model = File(dir, "model.int8.onnx")
        val tokens = File(dir, "tokens.txt")
        if (!model.exists() || model.length() != MODEL_SIZE) {
            download(MODEL_URLS, model, MODEL_SIZE, onProgress)
        }
        if (!tokens.exists() || tokens.length() < 1000) {
            download(TOKENS_URLS, tokens, -1) {}
        }
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                paraformer = OfflineParaformerModelConfig(model = model.absolutePath),
                tokens = tokens.absolutePath,
                numThreads = 2,
            ),
        )
        return OfflineRecognizer(null, config).also { recognizer = it }
    }

    /** Transcribe a 24 kHz mono PCM16 WAV file. */
    fun transcribeWav(context: Context, wav: File, onProgress: (Int) -> Unit = {}): String {
        val bytes = wav.readBytes()
        val pcm = ByteBuffer.wrap(bytes, 44, bytes.size - 44)
            .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples24k = FloatArray(pcm.remaining()) { pcm.get(it) / 32768f }
        val n = samples24k.size * 2 / 3
        val samples = FloatArray(n) { i ->
            val pos = i * 1.5
            val idx = pos.toInt().coerceAtMost(samples24k.size - 2)
            val frac = (pos - idx).toFloat()
            samples24k[idx] * (1 - frac) + samples24k[idx + 1] * frac
        }
        val rec = get(context, onProgress)
        val stream = rec.createStream()
        stream.acceptWaveform(samples, 16000)
        rec.decode(stream)
        val text = rec.getResult(stream).text
        stream.release()
        return text.trim()
    }
}
