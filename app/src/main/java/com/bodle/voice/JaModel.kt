package com.bodle.voice

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * GPT-SoVITS Japanese model pack (~620MB), downloaded once on
 * first Japanese generation from the fixed `ja-model-v2` release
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
            "/releases/download/ja-model-v2/"

    data class Entry(val name: String, val size: Long, val sha256: String)

    private const val MANIFEST_NAME = "ja_manifest.json"

    // Fallback only (local-build hashes); manifest wins when present.
    private val FALLBACK = listOf(
        Entry("t2s_encoder_fp32.onnx", 14568L,
            "f6eb1acd47c8e6d36b777886981a49122e8e070a5eb9888d458fb188dc139f75"),
        Entry("t2s_encoder_fp32.bin", 11465732L,
            "26f9894d6d713513516d34e3a20e4a9487b11784c2e17e3177aeb5b8c4e9fb1e"),
        Entry("t2s_first_stage_decoder_fp32.onnx", 416803L,
            "868f395999508905128c5325c5db4f4b37b2e70e04d6e2719fec64cbb60ee7f9"),
        Entry("t2s_stage_decoder_fp32.onnx", 417625L,
            "3f02881c517423deb610f86d5441bd9825937c5069f3887cacefa1e9dc403b0d"),
        Entry("t2s_shared_fp16.bin", 153413634L,
            "52350b81f9a3fbaa0f707c6c45af85f0edec6ec64231440ea75f9b049bffdabd"),
        Entry("vits_fp32.onnx", 1611210L,
            "2f918e08a1bfecc568de4cc5dc96135cb8baf37a07f4eb4ec9258a4854fcd3f3"),
        Entry("vits_fp16.bin", 124345856L,
            "ed4eeaf2b97eeb8779ea07fb704c93f0b55c70f5b345d9dfbeed0f2813ba086d"),
        Entry("prompt_encoder_fp32.onnx", 44464L,
            "c4a3d8c1e385a17aecb7bd9c5ede5707ba390f85c3eb49b388deeaaaf53d2748"),
        Entry("prompt_encoder_fp16.bin", 44262912L,
            "3647875f33deff144581647b0684da4361e5b747395c2639bca9d72e63006e8a"),
        Entry("chinese-hubert-base.onnx", 237741L,
            "f517f4270ed864fd84594662838c581b63ff4178f73572882e3737c4dacd68ac"),
        Entry("chinese-hubert-base_weights_fp16.bin", 188741632L,
            "83abf6483f49d51fa4da5634c7131a2670f01da96b94263cafdb564d24e92cea"),
        Entry("speaker_encoder.onnx", 1845365L,
            "12ce244dfb23e2c30cdc0a3d14b14d87dcf321e24e58a44c64c76c072fa434f1"),
        Entry("speaker_encoder_fp16.bin", 91514718L,
            "ff24b84a1e9d7de89b4755ff3d92d50f3f0c3c4b4fbf11e5eb8245778e788666"),
        // ORT 1.28.0 core+JNI from onnxruntime-android AAR, SONAME/
        // NEEDED renamed libonnxruntime.so -> libort-ja-core.so at
        // pack time so it coexists with sherpa's 1.28.2 core.
        Entry("libonnxruntime.so", 28637280L,
            "124de2729b33e2137a477e46e6a2aebfd8b3593cbcecbaaf10ef7751e7397ff7"),
        Entry("libonnxruntime4j_jni.so", 111648L,
            "63a9057e136593b950e83c971eee2c948ac0668e4870926cc817bf04039e0d90"),
    )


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
        if (!File(d, MANIFEST_NAME).exists()) return false
        return localEntries(context).all { e ->
            val f = File(d, e.name)
            f.exists() && f.length() == e.size
        }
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
                        onStatus("正在下载日语模型 $pct% · " +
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
                        onStatus("镜像下载失败，改直连下载日语模型…")
                        fetch(url)
                    }
                }
            } catch (e: Exception) {
                part.delete()
                if (isCancelled()) {
                    throw IllegalStateException("已取消日语模型下载")
                }
                throw IllegalStateException(
                    "日语模型下载失败：${e.message}，检查网络后重试")
            }
            if (size > 0 && part.length() != size) {
                part.delete()
                throw IllegalStateException(
                    "日语模型文件校验失败，已删除，请重新生成重试")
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
            if (ok) { verified = true; return d }
        }

        // Manifest first: CI-built pack hashes are authoritative.
        var entries = local
        if (entries == null || !ready(context)) {
            onStatus("正在获取日语模型清单…")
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
            // Old pack without "files": still need the manifest
            // itself for JaEngine external-initializer layout.
            fetchOne(MANIFEST_NAME, -1L, manifestFile, 0L, 0L)
            if (JSONObject(manifestFile.readText())
                    .optJSONObject("models") == null) {
                manifestFile.delete()
                throw IllegalStateException(
                    "日语模型清单损坏，请重新生成重试")
            }
        }

        val total = files.sumOf { it.size }
        var done = files.sumOf { e ->
            val f = File(d, e.name)
            if (f.exists() && f.length() == e.size) e.size else 0L
        }
        onStatus("首次日语生成需下载日语克隆模型（约 " +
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
                    "日语模型文件校验失败，已删除，请重新生成重试")
            }
            done += e.size
        }
        verified = true
        onStatus("日语模型下载好了，正在加载…")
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
