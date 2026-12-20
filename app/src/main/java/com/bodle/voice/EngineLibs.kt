package com.bodle.voice

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * Native engine libraries for the mini package.
 *
 * Mini ships no .so files (update APK stays a few MB). On first use
 * the two libraries the Java layer actually needs are downloaded
 * once (~28MB) from the fixed `engine-v1` release, SHA-256 verified,
 * kept in filesDir/engine and copied into codeCacheDir/engine for
 * loading: since Android 10 an app may not dlopen code from its
 * writable data dir, but the code-cache dir is allowed.
 *
 * sherpa-onnx Java classes normally call
 * System.loadLibrary("sherpa-onnx-jni") from static initializers,
 * which only searches the APK native-lib directory. The mini flavor
 * therefore links a patched AAR (scripts/patch-sherpa-aar.py) with
 * those calls neutralized, and this object loads the libraries by
 * absolute path before any sherpa class is touched:
 * libonnxruntime.so first (libsherpa-onnx-jni.so DT_NEEDEDs it, and
 * an already-loaded SONAME satisfies the dependency), then the JNI
 * library. The c-api/cxx-api libraries in the AAR are not needed by
 * the Java layer and are not downloaded.
 *
 * Full/lite packages bundle the libraries in the APK; ensure() is a
 * no-op there.
 */
object EngineLibs {
    private const val ENGINE_BASE_URL =
        "https://github.com/510790312-qq/bodle-voice" +
            "/releases/download/engine-v1/"

    // name, size, sha256 — arm64-v8a files from sherpa-onnx-2.0.4.aar.
    private val ENGINE_FILES = listOf(
        Triple("libonnxruntime.so", 22249560L,
            "33847ad43bffe204699fd4a27f7f3603452a8cdaf2f9a44983a0bc31ffcf2da1"),
        Triple("libsherpa-onnx-jni.so", 6957408L,
            "1df70a2f964d0a5d0ecc91c68fb989c2d3e65a012da20d64e7118994dac49853"),
    )

    @Volatile private var loaded = false

    /**
     * Download (first use only) and load the engine libraries.
     * Must run on a background thread, before any sherpa-onnx class
     * is referenced. [download] fetches url into dest (expectedSize
     * known) reporting (done, total, speedBps); [onStatus] receives
     * user-facing progress text. Throws with a user-readable message
     * on failure; a later call retries.
     */
    @Synchronized
    fun ensure(
        context: Context,
        mirror: String,
        download: (url: String, dest: File, size: Long,
                   onProgress: (Long, Long, Double) -> Unit) -> Unit,
        onStatus: (String) -> Unit,
    ) {
        if (!BuildConfig.MINI || loaded) return
        val storeDir = File(context.filesDir, "engine").apply { mkdirs() }
        val loadDir = File(context.codeCacheDir, "engine").apply { mkdirs() }
        // Two attempts: if loading fails (corrupt copy that still
        // matched size, truncated write, ...), wipe both dirs and
        // re-download once instead of failing every generation with
        // no in-app recovery.
        for (attempt in 0..1) {
            downloadMissing(storeDir, mirror, download, onStatus)
            copyToLoadDir(storeDir, loadDir)
            try {
                System.load(File(loadDir, "libonnxruntime.so").absolutePath)
                System.load(File(loadDir, "libsherpa-onnx-jni.so").absolutePath)
                loaded = true
                return
            } catch (e: UnsatisfiedLinkError) {
                if (attempt == 1) {
                    throw IllegalStateException(
                        "语音引擎加载失败：${e.message}，已清除引擎文件，" +
                            "重新生成会重新下载")
                }
                onStatus("语音引擎文件损坏，正在重新下载…")
                storeDir.listFiles()?.forEach { it.delete() }
                loadDir.listFiles()?.forEach { it.delete() }
            }
        }
    }

    private fun downloadMissing(
        storeDir: File,
        mirror: String,
        download: (url: String, dest: File, size: Long,
                   onProgress: (Long, Long, Double) -> Unit) -> Unit,
        onStatus: (String) -> Unit,
    ) {
        val total = ENGINE_FILES.sumOf { it.second }
        var done = ENGINE_FILES.sumOf { (name, size, sha) ->
            val f = File(storeDir, name)
            if (f.exists() && f.length() == size && sha256(f) == sha) {
                size
            } else 0L
        }
        if (done < total) {
            onStatus("首次使用需下载语音引擎（约 ${total / 1024 / 1024}MB），" +
                "下载后离线可用…")
        }
        for ((name, size, sha) in ENGINE_FILES) {
            val dest = File(storeDir, name)
            if (dest.exists() && dest.length() == size &&
                sha256(dest) == sha) continue
            if (dest.exists()) dest.delete()
            val url = ENGINE_BASE_URL + name
            val part = File(storeDir, "$name.part")
            val baseDone = done
            fun fetch(effective: String) {
                if (part.exists()) part.delete()
                download(effective, part, size) { d, _, speedBps ->
                    val pct = ((baseDone + d) * 100 / total).toInt()
                        .coerceIn(0, 100)
                    onStatus("正在下载语音引擎 $pct% · " +
                        "%.1f MB/s（约 ${total / 1024 / 1024}MB，只下一次）…"
                            .format(speedBps / 1024.0 / 1024.0))
                }
            }
            try {
                if (mirror.isBlank()) {
                    fetch(url)
                } else {
                    try {
                        fetch(mirror + url)
                    } catch (e: Exception) {
                        if (e.message == "已取消") throw e
                        // Mirror dead/stale: fall back to direct
                        // instead of failing the whole first run.
                        onStatus("镜像下载失败，改直连下载语音引擎…")
                        fetch(url)
                    }
                }
            } catch (e: Exception) {
                part.delete()
                if (e.message == "已取消") throw e
                throw IllegalStateException(
                    "语音引擎下载失败：${e.message}，检查网络后重试")
            }
            done = baseDone + size
            if (part.length() != size || sha256(part) != sha) {
                part.delete()
                throw IllegalStateException(
                    "语音引擎文件校验失败，已删除，请重新生成重试")
            }
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true); part.delete()
            }
        }
    }

    /** Copy store -> code-cache, SHA-verifying the copy: a same-size
     *  corrupt copy previously passed the size check and then failed
     *  dlopen forever. */
    private fun copyToLoadDir(storeDir: File, loadDir: File) {
        for ((name, size, sha) in ENGINE_FILES) {
            val src = File(storeDir, name)
            val dst = File(loadDir, name)
            if (!dst.exists() || dst.length() != size ||
                sha256(dst) != sha) {
                val tmp = File(loadDir, "$name.tmp")
                src.copyTo(tmp, overwrite = true)
                if (dst.exists()) dst.delete()
                if (!tmp.renameTo(dst)) {
                    tmp.copyTo(dst, overwrite = true); tmp.delete()
                }
            }
            dst.setReadable(true, false)
        }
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
