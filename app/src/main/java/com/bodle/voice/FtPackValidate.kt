package com.bodle.voice

/**
 * Pure validation for fine-tuned voice packs (format
 * "x-voice-ft-pack" v1, see gpt-sovits-ft/pack/IMPORT_DESIGN.md).
 * No Android / org.json here so desktop unit tests can compile
 * this file alone; FtPack.kt parses JSON into these types.
 */
object FtPackValidate {
    data class FileEntry(val name: String, val size: Long, val sha256: String)

    data class Manifest(
        val format: String,
        val formatVersion: Int,
        val packId: String,
        val voiceName: String,
        val referenceText: String,
        val referenceAudio: String,
        val referenceSampleRate: Int,
        val speed: Double,
        val basePack: String,
        val files: List<FileEntry>,
    ) {
        val totalSize: Long get() = files.sumOf { it.size }
    }

    /** Files a v1 pack must carry (FT-specific weights + reference). */
    val REQUIRED_FILES = setOf(
        "reference.wav",
        "model/t2s_enc_q8.onnx", "model/t2s_enc_q8.onnx.data",
        "model/t2s_first_q8.onnx", "model/t2s_stage_q8.onnx",
        "model/t2s_shared_q8.data",
        "model/vits_f16c.onnx", "model/vits_f16c.onnx.data",
    )

    private val NAME_RE = Regex(
        """^(reference\.wav|model/[A-Za-z0-9._-]+\.(onnx|data))$""")
    private val SHA_RE = Regex("""^[0-9a-f]{64}$""")
    private val PACK_ID_RE = Regex("""^[A-Za-z0-9_-]{8,64}$""")

    const val MAX_FILES = 32
    const val MAX_TOTAL_BYTES = 1024L * 1024 * 1024

    /** Returns a user-facing rejection reason, or null if valid. */
    fun validate(m: Manifest): String? {
        if (m.format != "x-voice-ft-pack") {
            return "不是微调音色包（format 不对）"
        }
        if (m.formatVersion < 1 || m.formatVersion > 1) {
            return "微调包版本 ${m.formatVersion} 不支持，请升级 App"
        }
        if (!PACK_ID_RE.matches(m.packId)) return "微调包 pack_id 不合法"
        if (m.basePack != "ja-model-v3") {
            return "微调包底座是 ${m.basePack}，本版只支持 ja-model-v3"
        }
        if (m.voiceName.isBlank()) return "微调包缺少音色名字"
        if (m.referenceText.isBlank()) return "微调包缺少参考文字"
        if (m.referenceAudio != "reference.wav") {
            return "微调包参考音频必须是 reference.wav"
        }
        if (m.referenceSampleRate != 24000) {
            return "微调包参考音频采样率必须是 24000"
        }
        if (m.speed < 0.5 || m.speed > 1.5) return "微调包语速不合法"
        if (m.files.isEmpty() || m.files.size > MAX_FILES) {
            return "微调包文件清单不合法"
        }
        val names = HashSet<String>()
        for (f in m.files) {
            if (!NAME_RE.matches(f.name) || f.name.contains("..")) {
                return "微调包含不允许的文件：${f.name}"
            }
            if (!names.add(f.name)) return "微调包文件重复：${f.name}"
            if (f.size <= 0) return "微调包文件大小不合法：${f.name}"
            if (!SHA_RE.matches(f.sha256)) {
                return "微调包文件校验值不合法：${f.name}"
            }
        }
        val missing = REQUIRED_FILES - names
        if (missing.isNotEmpty()) {
            return "微调包缺文件：${missing.sorted().joinToString("、")}"
        }
        if (m.totalSize > MAX_TOTAL_BYTES) return "微调包太大了（超过 1GB）"
        return null
    }

    /** Zip entry names must be exactly manifest + declared files. */
    fun validateZipEntries(m: Manifest, entryNames: List<String>): String? {
        val want = m.files.map { it.name }.toSet() + "manifest.json"
        val got = entryNames.filter { !it.endsWith("/") }
        if (got.size != got.toSet().size) return "微调包内有重复文件"
        val extra = got.toSet() - want
        if (extra.isNotEmpty()) {
            return "微调包含未声明的文件：${extra.sorted().joinToString("、")}"
        }
        val missing = want - got.toSet()
        if (missing.isNotEmpty()) {
            return "微调包缺文件：${missing.sorted().joinToString("、")}"
        }
        return null
    }

    /**
     * After extraction: every declared file present with matching
     * size and sha256. [actual] maps name -> (size, sha256hex).
     */
    fun validateExtracted(
        m: Manifest, actual: Map<String, Pair<Long, String>>,
    ): String? {
        for (f in m.files) {
            val a = actual[f.name]
                ?: return "解压后缺文件：${f.name}"
            if (a.first != f.size) return "文件大小不符：${f.name}"
            if (a.second != f.sha256) return "文件校验不通过：${f.name}"
        }
        return null
    }

    /** Installed-pack quick check (existence + size, no hashing). */
    fun validateInstalled(
        m: Manifest, sizes: Map<String, Long>,
    ): String? {
        for (f in m.files) {
            val s = sizes[f.name] ?: return "微调权重缺文件：${f.name}"
            if (s != f.size) return "微调权重损坏：${f.name}"
        }
        return null
    }
}
