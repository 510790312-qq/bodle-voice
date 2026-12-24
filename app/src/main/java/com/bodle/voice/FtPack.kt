package com.bodle.voice

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.json.JSONObject

/**
 * Fine-tuned voice pack import (1.1.16): parse + extract a
 * "x-voice-ft-pack" v1 zip into filesDir/ft-voices/<pack_id>/.
 * Pure checks live in FtPackValidate; this file does JSON and IO.
 * The pack carries only FT-specific t2s/vits weights + reference;
 * hubert/speaker/prompt/ORT come from the ja-model-v3 base pack.
 */
object FtPack {
    const val ENGINE_FT = "gpt-ft"
    const val ENGINE_FT_MISSING = "gpt-ft-missing"

    fun parseManifest(jsonText: String): FtPackValidate.Manifest {
        val o = JSONObject(jsonText)
        val voice = o.optJSONObject("voice") ?: JSONObject()
        val base = o.optJSONObject("base") ?: JSONObject()
        val filesArr = o.optJSONArray("files")
        val files = ArrayList<FtPackValidate.FileEntry>()
        if (filesArr != null) {
            for (i in 0 until filesArr.length()) {
                val f = filesArr.optJSONObject(i) ?: continue
                files.add(FtPackValidate.FileEntry(
                    f.optString("name"), f.optLong("size", -1),
                    f.optString("sha256").lowercase()))
            }
        }
        return FtPackValidate.Manifest(
            format = o.optString("format"),
            formatVersion = o.optInt("format_version", 0),
            packId = o.optString("pack_id"),
            voiceName = voice.optString("name"),
            referenceText = voice.optString("reference_text"),
            referenceAudio = voice.optString("reference_audio"),
            referenceSampleRate = voice.optInt("reference_sample_rate", 0),
            speed = voice.optDouble("speed", 1.0),
            basePack = base.optString("pack"),
            files = files,
        )
    }

    /** Read + validate manifest and entry list from a local zip. */
    fun inspect(zipFile: File): FtPackValidate.Manifest {
        ZipFile(zipFile).use { zip ->
            val names = zip.entries().toList()
                .filter { !it.isDirectory }.map { it.name }
            val manifestEntry = zip.getEntry("manifest.json")
                ?: throw IllegalStateException("不是微调音色包（没有 manifest.json）")
            val text = zip.getInputStream(manifestEntry).use {
                it.readBytes().toString(Charsets.UTF_8)
            }
            val manifest = try {
                parseManifest(text)
            } catch (e: Exception) {
                throw IllegalStateException("微调包 manifest 读不懂：${e.message}")
            }
            FtPackValidate.validate(manifest)?.let {
                throw IllegalStateException(it)
            }
            FtPackValidate.validateZipEntries(manifest, names)?.let {
                throw IllegalStateException(it)
            }
            // Declared sizes must match the zip central directory
            // too, so a lying manifest is caught before extraction.
            for (f in manifest.files) {
                val entry = zip.getEntry(f.name)
                    ?: throw IllegalStateException("微调包缺文件：${f.name}")
                if (entry.size >= 0 && entry.size != f.size) {
                    throw IllegalStateException("文件大小不符：${f.name}")
                }
            }
            return manifest
        }
    }

    /**
     * Extract declared files into [tmpDir], hashing as we go.
     * [onProgress] gets (doneBytes, totalBytes); return false from
     * [isCancelled] checks between chunks to abort. Throws with a
     * user-facing reason on any mismatch; caller deletes tmpDir.
     */
    fun extract(
        zipFile: File,
        manifest: FtPackValidate.Manifest,
        tmpDir: File,
        isCancelled: () -> Boolean,
        onProgress: (Long, Long) -> Unit,
    ) {
        tmpDir.mkdirs()
        val tmpCanon = tmpDir.canonicalFile
        val actual = HashMap<String, Pair<Long, String>>()
        var done = 0L
        ZipFile(zipFile).use { zip ->
            // Keep the manifest beside the weights: generation does
            // a size-only installed check against it, and backup
            // restore reconnects by pack_id.
            val manifestEntry = zip.getEntry("manifest.json")
            if (manifestEntry != null) {
                zip.getInputStream(manifestEntry).use { input ->
                    File(tmpDir, "manifest.json").outputStream().use {
                        input.copyTo(it)
                    }
                }
            }
            for (f in manifest.files) {
                if (isCancelled()) {
                    throw InterruptedException("导入已取消")
                }
                val entry = zip.getEntry(f.name)
                    ?: throw IllegalStateException("微调包缺文件：${f.name}")
                val dest = File(tmpDir, f.name)
                if (!dest.canonicalFile.path.startsWith(
                        tmpCanon.path + File.separator)) {
                    throw IllegalStateException("微调包路径不合法：${f.name}")
                }
                dest.parentFile?.mkdirs()
                val digest = MessageDigest.getInstance("SHA-256")
                var written = 0L
                zip.getInputStream(entry).use { input ->
                    dest.outputStream().use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            if (isCancelled()) {
                                throw InterruptedException("导入已取消")
                            }
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            written += n
                            done += n
                            onProgress(done, manifest.totalSize)
                        }
                    }
                }
                val sha = digest.digest()
                    .joinToString("") { "%02x".format(it) }
                actual[f.name] = written to sha
            }
        }
        FtPackValidate.validateExtracted(manifest, actual)?.let {
            throw IllegalStateException(it)
        }
        validateReferenceWav(
            File(tmpDir, "reference.wav"), manifest.referenceSampleRate)
    }

    /** RIFF/WAVE header check: PCM16 mono, rate, 1-30s. */
    fun validateReferenceWav(file: File, wantRate: Int) {
        val head = ByteArray(44)
        val read = file.inputStream().use { it.read(head) }
        if (read < 44 ||
            String(head, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(head, 8, 4, Charsets.US_ASCII) != "WAVE") {
            throw IllegalStateException("微调包参考音频不是 WAV")
        }
        fun le16(off: Int) =
            (head[off].toInt() and 0xff) or
                ((head[off + 1].toInt() and 0xff) shl 8)
        fun le32(off: Int) =
            (head[off].toLong() and 0xff) or
                ((head[off + 1].toLong() and 0xff) shl 8) or
                ((head[off + 2].toLong() and 0xff) shl 16) or
                ((head[off + 3].toLong() and 0xff) shl 24)
        val channels = le16(22)
        val rate = le32(24).toInt()
        val bits = le16(34)
        if (channels != 1 || bits != 16) {
            throw IllegalStateException("微调包参考音频必须是单声道 16 位 WAV")
        }
        if (rate != wantRate) {
            throw IllegalStateException(
                "微调包参考音频采样率 $rate 与 manifest 不符")
        }
        val seconds = (file.length() - 44).toDouble() / (rate * 2)
        if (seconds < 1.0 || seconds > 30.0) {
            throw IllegalStateException("微调包参考音频时长不合法")
        }
    }

    /**
     * Installed FT dir usable? Size-only check against the stored
     * manifest (hashing 217MB every generation is too slow).
     * Returns null when usable, else the reason.
     */
    fun installedProblem(ftDir: File): String? {
        val manifestFile = File(ftDir, "manifest.json")
        if (!manifestFile.exists()) return "微调权重目录不完整"
        val manifest = try {
            parseManifest(manifestFile.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            return "微调权重 manifest 损坏"
        }
        FtPackValidate.validate(manifest)?.let { return it }
        val sizes = HashMap<String, Long>()
        for (f in manifest.files) {
            val file = File(ftDir, f.name)
            if (file.exists()) sizes[f.name] = file.length()
        }
        return FtPackValidate.validateInstalled(manifest, sizes)
    }

    fun dirSize(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Copy a picked document to a local file with progress. */
    fun copyToFile(
        input: InputStream, dest: File,
        isCancelled: () -> Boolean,
        onProgress: (Long) -> Unit,
    ) {
        var done = 0L
        input.use { inp ->
            dest.outputStream().use { out ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    if (isCancelled()) {
                        throw InterruptedException("导入已取消")
                    }
                    val n = inp.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    onProgress(done)
                }
            }
        }
    }
}
