package com.bodle.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Offline Chinese ASR (Paraformer small int8) for reference transcripts.
 * The 82MB model is downloaded on first use instead of bundled, keeping
 * the APK small enough for phone installers to parse reliably.
 *
 * First clone on the mini package also downloads the native engine
 * here; progress (percent + speed), cancellation and failures are
 * reported through [onStatus] / exceptions instead of being swallowed
 * (previously the status sat at "识别模型 0%" while the engine
 * downloaded single-threaded with no cancel and no error).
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
        label: String,
        isCancelled: () -> Boolean,
        onStatus: (String) -> Unit,
    ) {
        var lastError: Exception? = null
        for (url in urls) {
            val part = File(dest.parentFile, dest.name + ".part")
            try {
                if (part.exists()) part.delete()
                Downloader.download(
                    url, part, expectedSize,
                    isCancelled = isCancelled,
                ) { done, total, speedBps ->
                    if (total > 0) {
                        val pct = (done * 100 / total).toInt()
                            .coerceIn(0, 100)
                        onStatus("正在下载$label $pct% · " +
                            "%.1f MB/s（只下一次）…"
                                .format(speedBps / 1024.0 / 1024.0))
                    }
                }
                if (expectedSize > 0 && part.length() != expectedSize) {
                    part.delete()
                    throw IllegalStateException("下载不完整")
                }
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true); part.delete()
                }
                return
            } catch (e: Exception) {
                part.delete()
                if (isCancelled() || e.message == "已取消") {
                    throw IllegalStateException("已取消下载")
                }
                lastError = e
            }
        }
        throw IllegalStateException("${label}下载失败：${lastError?.message}")
    }

    @Synchronized
    private fun get(
        context: Context,
        isCancelled: () -> Boolean,
        onStatus: (String) -> Unit,
    ): OfflineRecognizer {
        recognizer?.let { return it }
        // Mini package: native engine libraries are downloaded once
        // and loaded by path before any sherpa class is touched.
        // Real progress + cancel + mirror->direct fallback inside
        // EngineLibs; failures propagate to the caller.
        if (BuildConfig.MINI) {
            val mirror = context.getSharedPreferences(
                "bodle_voice", Context.MODE_PRIVATE)
                .getString("update_mirror", "")?.trim() ?: ""
            EngineLibs.ensure(context, mirror,
                download = { url, dest, size, onDl ->
                    Downloader.download(
                        url, dest, size,
                        isCancelled = isCancelled,
                        onProgress = onDl)
                },
                onStatus = onStatus)
        }
        val dir = File(context.filesDir, "asr").apply { mkdirs() }
        val model = File(dir, "model.int8.onnx")
        val tokens = File(dir, "tokens.txt")
        if (!model.exists() || model.length() != MODEL_SIZE) {
            download(MODEL_URLS, model, MODEL_SIZE,
                "语音识别模型", isCancelled, onStatus)
        }
        if (!tokens.exists() || tokens.length() < 1000) {
            download(TOKENS_URLS, tokens, -1,
                "语音识别词表", isCancelled) {}
        }
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                paraformer = OfflineParaformerModelConfig(
                    model = model.absolutePath),
                tokens = tokens.absolutePath,
                numThreads = 2,
            ),
        )
        return OfflineRecognizer(null, config).also { recognizer = it }
    }

    /** Transcribe a 24 kHz mono PCM16 WAV file. Throws with a
     *  user-readable message when a first-use download fails or is
     *  cancelled; callers must surface it, not swallow it. */
    fun transcribeWav(
        context: Context, wav: File,
        isCancelled: () -> Boolean = { false },
        onStatus: (String) -> Unit = {},
    ): String {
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
        val rec = get(context, isCancelled, onStatus)
        val stream = rec.createStream()
        stream.acceptWaveform(samples, 16000)
        rec.decode(stream)
        val text = rec.getResult(stream).text
        stream.release()
        return text.trim()
    }
}
