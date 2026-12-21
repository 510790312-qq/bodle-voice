package com.bodle.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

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
    /** Free ASR sessions before Japanese generation (memory). */
    @Synchronized
    fun release() {
        try { recognizer?.release() } catch (e: Exception) {}
        recognizer = null
        try { senseRecognizer?.release() } catch (e: Exception) {}
        senseRecognizer = null
    }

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
        label: String, expectedSha256: String = "",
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
                if (expectedSha256.isNotEmpty() &&
                    sha256(part) != expectedSha256) {
                    part.delete()
                    throw IllegalStateException("下载文件校验失败")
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
                "语音识别模型", "", isCancelled, onStatus)
        }
        if (!tokens.exists() || tokens.length() < 1000) {
            download(TOKENS_URLS, tokens, -1,
                "语音识别词表", "", isCancelled) {}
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

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    // Multilingual SenseVoice small int8 (zh/en/ja/ko/yue, auto
    // language). Paraformer above is Chinese-only, so Japanese
    // clone reference text needs this. ~239MB downloaded once on
    // first multilingual use (hf-mirror first, SHA-256 verified);
    // Whisper-tiny int8 was tested smaller (~103MB) but produced
    // garbage tokens with sherpa-onnx 2.0.4, SenseVoice 2024-07-17
    // transcribed the Japanese test wav correctly (2026-12-21).
    private var senseRecognizer: OfflineRecognizer? = null
    private const val SENSE_SIZE = 239233841L
    private const val SENSE_SHA256 =
        "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"
    private val SENSE_URLS = listOf(
        "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx",
        "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/model.int8.onnx",
    )
    private val SENSE_TOKENS_URLS = listOf(
        "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt",
        "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/tokens.txt",
    )

    @Synchronized
    private fun getSense(
        context: Context,
        isCancelled: () -> Boolean,
        onStatus: (String) -> Unit,
    ): OfflineRecognizer {
        senseRecognizer?.let { return it }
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
        val model = File(dir, "sense-voice.int8.onnx")
        val tokens = File(dir, "sense-voice-tokens.txt")
        if (!model.exists() || model.length() != SENSE_SIZE) {
            download(SENSE_URLS, model, SENSE_SIZE,
                "多语言识别模型（约239MB）", SENSE_SHA256,
                isCancelled, onStatus)
        }
        if (!tokens.exists() || tokens.length() < 1000) {
            download(SENSE_TOKENS_URLS, tokens, -1,
                "多语言识别词表", "", isCancelled) {}
        }
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(
                    model = model.absolutePath,
                    language = "auto",
                    useInverseTextNormalization = true),
                tokens = tokens.absolutePath,
                numThreads = 2,
            ),
        )
        return OfflineRecognizer(null, config).also {
            senseRecognizer = it
        }
    }

    /** True when the SenseVoice model is already on disk, so the
     *  multilingual route costs no download. */
    fun hasSenseModel(context: Context): Boolean {
        val f = File(File(context.filesDir, "asr"),
            "sense-voice.int8.onnx")
        return f.exists() && f.length() == SENSE_SIZE
    }

    /** Multilingual (zh/en/ja/ko/yue) transcription of a 24 kHz
     *  mono PCM16 WAV, for Japanese etc. clone reference text. */
    fun transcribeMultilingual(
        context: Context, wav: File,
        isCancelled: () -> Boolean = { false },
        onStatus: (String) -> Unit = {},
    ): String {
        val samples = readSamples16k(wav)
        val rec = getSense(context, isCancelled, onStatus)
        val stream = rec.createStream()
        stream.acceptWaveform(samples, 16000)
        rec.decode(stream)
        val text = rec.getResult(stream).text
        stream.release()
        // SenseVoice may prefix language/emotion tags like <|ja|>.
        return text.replace(Regex("<\\|[^|]*\\|>"), "").trim()
    }

    private fun readSamples16k(wav: File): FloatArray {
        val bytes = wav.readBytes()
        val pcm = ByteBuffer.wrap(bytes, 44, bytes.size - 44)
            .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples24k = FloatArray(pcm.remaining()) {
            pcm.get(it) / 32768f
        }
        val n = samples24k.size * 2 / 3
        return FloatArray(n) { i ->
            val pos = i * 1.5
            val idx = pos.toInt().coerceAtMost(samples24k.size - 2)
            val frac = (pos - idx).toFloat()
            samples24k[idx] * (1 - frac) + samples24k[idx + 1] * frac
        }
    }
}
