package com.bodle.voice

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * GPT-SoVITS model pack (~462MB, ja-model-v3), downloaded
 * once on first high-quality (Chinese/Japanese) generation from the fixed `ja-model-v3` release
 * into filesDir/ja-model. Same pattern as EngineLibs / ZipVoice
 * model: mirror prefix, multi-thread Downloader via injected
 * lambda, per-file size+SHA-256, .part + rename, mirror failure
 * falls back to direct, cancel via caller's flag.
 *
 * The pack is built in CI (scripts/ci-ja-model.sh, see
 * scripts/ja-model-workflow.md): conversion hashes may differ
 * from any local build, so verification is manifest-driven.
 * ja_manifest.json is downloaded first; its "files" array
 * (name/size/sha256, written by scripts/make-ja-model.py) is
 * the source of truth for every other asset. The hardcoded
 * FALLBACK list below is only used when the manifest cannot
 * be fetched or parsed (e.g. an older pack without "files").
 */
object JaModel {
    private const val BASE_URL =
        "https://github.com/510790312-qq/bodle-voice" +
            "/releases/download/ja-model-v3/"

    data class Entry(val name: String, val size: Long, val sha256: String)

    private const val MANIFEST_NAME = "ja_manifest.json"

    // Fallback only (local-build hashes); manifest wins when present.
    // v3: int8 MatMul models + fp16-Cast Conv models, external
    // .data files, loaded by path (v2 fp16-bin expansion OOMed).
    private val FALLBACK = listOf(
        Entry("hubert_q8.onnx", 414337L,
            "326bf2ce87792165d92df5b9dc17dccb982a15cbbf74caa04e3869982582ef5c"),
        Entry("hubert_q8.onnx.data", 121503744L,
            "8dcfd9973c2f4cb5bdd284158d13f488772a20aa060bcea5fda6088b727c8898"),
        Entry("libonnxruntime.so", 28637280L,
            "124de2729b33e2137a477e46e6a2aebfd8b3593cbcecbaaf10ef7751e7397ff7"),
        Entry("libonnxruntime4j_jni.so", 111648L,
            "63a9057e136593b950e83c971eee2c948ac0668e4870926cc817bf04039e0d90"),
        Entry("prompt_q8.onnx", 59110L,
            "d3094537d2b54e00fd975256c657250471613634353cb797826925ba937ac0fc"),
        Entry("prompt_q8.onnx.data", 23134208L,
            "6cb60ce6000fa6956cf6c34d6515e0a5c7f9f0546adfaf264e77ba8a05b0d9ad"),
        Entry("speaker_f16c.onnx", 2038119L,
            "735a4333655d572de1468ea27b2f81e515ed724df0af6232f79221f586a164d5"),
        Entry("speaker_f16c.onnx.data", 91491296L,
            "e41abd673ea687ba655e5f2c509102b1f9e7077026962a150f0ce5dfb3d4fa9b"),
        Entry("t2s_enc_q8.onnx", 20957L,
            "edbb949b5aef6806c0e38a17598df08b854c8a346d7b9a7d22f0a6234f1847d7"),
        Entry("t2s_enc_q8.onnx.data", 10680320L,
            "4bbcb350919438f052d669af2153d8643b0080fd44a64744348d73e0a9aa84b9"),
        Entry("t2s_first_q8.onnx", 688393L,
            "75b275ece2e94cc1989c75129b14c5687a8d241713d0f14da5fa907c2338a120"),
        Entry("t2s_shared_q8.data", 78761472L,
            "025f45ff4eb3ec34adc8a6d0391715232e19837cf49ca5fa73064bbe3b14342d"),
        Entry("t2s_stage_q8.onnx", 691616L,
            "249281d847280b30d48cbd68dfbedc6a639abf11434b79485e3c752fdb8b15a6"),
        Entry("vits_f16c.onnx", 1792248L,
            "7b5337113c641e6e5a2f69fc19b611bb274a5c67cf72f6bfed694cbf6e537e83"),
        Entry("vits_f16c.onnx.data", 124414208L,
            "88247222a82ba66b39ae31b8c13cc50b85b84e2f806c159dd616d58dbdbce012"),
    )

    // v2 pack files: deleted once v3 is ready (frees ~617MB).
    private val OLD_PACK_FILES = listOf(
        "t2s_encoder_fp32.onnx", "t2s_encoder_fp32.bin",
        "t2s_first_stage_decoder_fp32.onnx",
        "t2s_stage_decoder_fp32.onnx", "t2s_shared_fp16.bin",
        "vits_fp32.onnx", "vits_fp16.bin",
        "prompt_encoder_fp32.onnx", "prompt_encoder_fp16.bin",
        "chinese-hubert-base.onnx",
        "chinese-hubert-base_weights_fp16.bin",
        "speaker_encoder.onnx", "speaker_encoder_fp16.bin",
    )

    private fun cleanupOldPack(d: File) {
        for (name in OLD_PACK_FILES) {
            try { File(d, name).delete() } catch (e: Exception) {}
        }
    }

    fun dir(context: Context): File =
        File(context.filesDir, "ja-model").apply { mkdirs() }

    /** Parse "files" from a manifest file; null if absent/invalid. */
    private fun parseManifestFiles(manifest: File): List<Entry>? {
        return try {
            if (!manifest.exists() || manifest.length() == 0L) return null
            val root = JSONObject(manifest.readText())
            if (root.optJSONObject("models") == null) return null
            val arr = root.optJSONArray("files") ?: return null
            val out = mutableListOf<Entry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: return null
                val name = o.optString("name").trim()
                val size = o.optLong("size", -1L)
                val sha = o.optString("sha256").trim().lowercase()
                // Plain file names only, sane size, real sha256.
                if (name.isEmpty() || name.contains('/') ||
                    name.contains("..") || name == MANIFEST_NAME ||
                    size <= 0L || !sha.matches(Regex("[0-9a-f]{64}"))) {
                    return null
                }
                out += Entry(name, size, sha)
            }
            // Must cover every asset the engine expects.
            val names = out.map { it.name }.toSet()
            if (!names.containsAll(FALLBACK.map { it.name })) null else out
        } catch (e: Exception) {
            null
        }
    }

    private fun localEntries(context: Context): List<Entry> =
        parseManifestFiles(File(dir(context), MANIFEST_NAME)) ?: FALLBACK

    fun ready(context: Context): Boolean {
        val d = dir(context)
        // A complete FALLBACK pack is usable even if the manifest
        // file is gone (JaEngine loads models by path and never
        // reads the manifest); ensure() hash-verifies it.
        return localEntries(context).all { e ->
            val f = File(d, e.name)
            f.exists() && f.length() == e.size
        } || FALLBACK.all { e ->
            val f = File(d, e.name)
            f.exists() && f.length() == e.size
        }
    }

    /** Every FALLBACK file present with matching size+SHA-256. */
    private fun fallbackVerified(d: File): Boolean =
        FALLBACK.all { e ->
            val f = File(d, e.name)
            f.exists() && f.length() == e.size && sha256(f) == e.sha256
        }

    @Volatile private var verified = false

    /**
     * Download missing/corrupt files. [download] is the caller's
     * Downloader wrapper (url, dest, size, onProgress) honouring
     * its cancel flag; [isCancelled] mirrors that flag so mirror
     * fallback does not retry after a user cancel.
     *
     * Order: fetch ja_manifest.json first (mirror, then direct)
     * and verify everything against its "files" list; if that
     * fails, fall back to the hardcoded list. A complete local
     * pack whose manifest parses needs no network at all.
     */
    @Synchronized
    fun ensure(
        context: Context,
        mirror: String,
        isCancelled: () -> Boolean,
        download: (url: String, dest: File, size: Long,
                   onProgress: (Long, Long, Double) -> Unit) -> Unit,
        onStatus: (String) -> Unit,
    ): File {
        val d = dir(context)
        val manifestFile = File(d, MANIFEST_NAME)

        fun fetchOne(name: String, size: Long, dest: File,
                     baseDone: Long, total: Long) {
            val url = BASE_URL + name
            val part = File(d, "$name.part")
            fun fetch(fetchUrl: String) {
                if (part.exists()) part.delete()
                download(fetchUrl, part, size) { dl, _, speedBps ->
                    if (total > 0) {
                        val pct = ((baseDone + dl) * 100 / total)
                            .toInt().coerceIn(0, 100)
                        onStatus("正在下载高质量克隆模型 $pct% · " +
                            "%.1f MB/s（约 ${total / 1024 / 1024}MB，只下一次）…"
                                .format(speedBps / 1024.0 / 1024.0))
                    }
                }
            }
            try {
                if (mirror.isBlank()) {
                    fetch(url)
                } else {
                    try {
                        fetch(mirror + url)
                    } catch (e: Exception) {
                        if (isCancelled()) throw e
                        onStatus("镜像下载失败，改直连下载高质量克隆模型…")
                        fetch(url)
                    }
                }
            } catch (e: Exception) {
                part.delete()
                if (isCancelled()) {
                    throw IllegalStateException("已取消高质量模型下载")
                }
                throw IllegalStateException(
                    "高质量模型下载失败：${e.message}，检查网络后重试")
            }
            if (size > 0 && part.length() != size) {
                part.delete()
                throw IllegalStateException(
                    "高质量模型文件校验失败，已删除，请重新生成重试")
            }
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true); part.delete()
            }
        }

        // Complete local pack: verify hashes once, no network.
        val local = parseManifestFiles(manifestFile)
        if (local != null && ready(context)) {
            if (verified) return d
            var ok = true
            for (e in local) {
                val f = File(d, e.name)
                if (sha256(f) != e.sha256) { f.delete(); ok = false }
            }
            if (ok) { verified = true; cleanupOldPack(d); return d }
        }

        // Manifest missing/unparseable but the local pack matches
        // the hardcoded FALLBACK hashes exactly: use it as-is.
        // Before this, ensure() forced a manifest re-download and
        // threw when the network was down, so a complete local
        // pack could not generate Japanese offline.
        if (local == null) {
            if (verified) return d
            if (fallbackVerified(d)) {
                verified = true
                cleanupOldPack(d)
                return d
            }
        }

        // Manifest first: CI-built pack hashes are authoritative.
        var entries = local
        if (entries == null || !ready(context)) {
            onStatus("正在获取高质量模型清单…")
            val tmp = File(d, "$MANIFEST_NAME.new")
            try {
                fetchOne(MANIFEST_NAME, -1L, tmp, 0L, 0L)
                val parsed = parseManifestFiles(tmp)
                if (parsed != null) {
                    if (manifestFile.exists()) manifestFile.delete()
                    if (!tmp.renameTo(manifestFile)) {
                        tmp.copyTo(manifestFile, overwrite = true)
                        tmp.delete()
                    }
                    entries = parsed
                } else {
                    tmp.delete()
                }
            } catch (e: Exception) {
                tmp.delete()
                if (isCancelled()) throw e
                // Manifest unreachable: hardcoded fallback below.
            }
        }
        val files = entries ?: FALLBACK
        if (entries == null && !manifestFile.exists()) {
            // Manifest unreachable above. If the local files are
            // complete against FALLBACK, generate with them
            // instead of failing on the manifest download.
            if (fallbackVerified(d)) {
                verified = true
                cleanupOldPack(d)
                return d
            }
            fetchOne(MANIFEST_NAME, -1L, manifestFile, 0L, 0L)
            if (JSONObject(manifestFile.readText())
                    .optJSONObject("models") == null) {
                manifestFile.delete()
                throw IllegalStateException(
                    "高质量模型清单损坏，请重新生成重试")
            }
        }

        val total = files.sumOf { it.size }
        var done = files.sumOf { e ->
            val f = File(d, e.name)
            if (f.exists() && f.length() == e.size) e.size else 0L
        }
        onStatus("首次高质量生成需下载真克隆模型（约 " +
            "${total / 1024 / 1024}MB），下载后离线可用…")
        for (e in files) {
            val dest = File(d, e.name)
            if (dest.exists() && dest.length() == e.size &&
                sha256(dest) == e.sha256) {
                continue
            }
            if (dest.exists()) dest.delete()
            fetchOne(e.name, e.size, dest, done, total)
            if (sha256(dest) != e.sha256) {
                dest.delete()
                throw IllegalStateException(
                    "高质量模型文件校验失败，已删除，请重新生成重试")
            }
            done += e.size
        }
        verified = true
        cleanupOldPack(d)
        onStatus("高质量模型下载好了，正在加载…")
        return d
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
}
