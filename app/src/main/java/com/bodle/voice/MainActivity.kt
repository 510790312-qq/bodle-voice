package com.bodle.voice

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsZipVoiceModelConfig
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONObject

/**
 * Bodle 配音: offline voice cloning with ZipVoice-Distill (int8 ONNX)
 * via sherpa-onnx. The reference voice (Bodle's own recording, B version)
 * and the model are bundled in assets; everything runs on-device.
 */
class MainActivity : Activity() {

    private val executor = Executors.newSingleThreadExecutor()
    private val updateExecutor = Executors.newSingleThreadExecutor()
    private var checkingUpdate = false
    private var downloadingUpdate = false
    @Volatile private var cancelUpdateDownload = false
    private var pendingUpdate: UpdateInfo? = null
    private var waitingInstallPermission = false
    private var tts: OfflineTts? = null
    private val referenceCache = mutableMapOf<String, FloatArray>()
    private var lastFile: File? = null
    private var player: MediaPlayer? = null
    private var generating = false

    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var generateBtn: Button
    private lateinit var playBtn: Button
    private lateinit var saveBtn: Button
    private lateinit var shareBtn: Button
    private lateinit var voiceGroup: RadioGroup
    private lateinit var qualityGroup: RadioGroup
    private lateinit var speedSpinner: Spinner
    private lateinit var checkUpdateBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        setStatus("输入文字，点「生成配音」就行。第一次生成要先加载模型，稍等一下。")
        checkForUpdates(manual = false)
    }

    override fun onResume() {
        super.onResume()
        val update = pendingUpdate
        if (waitingInstallPermission && update != null && canInstallPackages()) {
            waitingInstallPermission = false
            pendingUpdate = null
            startUpdateDownload(update)
        }
    }

    override fun onDestroy() {
        player?.release()
        executor.shutdownNow()
        updateExecutor.shutdownNow()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- UI

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
            setBackgroundColor(Color.parseColor("#FFF8F1"))
        }

        root.addView(TextView(this).apply {
            text = "Bodle 配音"
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#BF360C"))
        })
        root.addView(TextView(this).apply {
            text = "用你自己的声音念任意文案 · 离线运行，不上传录音"
            textSize = 14f
            setTextColor(Color.parseColor("#6D4C41"))
            setPadding(0, dp(4), 0, dp(8))
        })

        val versionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        versionRow.addView(TextView(this).apply {
            text = "版本 ${currentVersionName()} · 自动检测更新"
            textSize = 13f
            setTextColor(Color.parseColor("#8D6E63"))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        checkUpdateBtn = Button(this).apply {
            text = "检查更新"
            textSize = 13f
            setOnClickListener { checkForUpdates(manual = true) }
        }
        versionRow.addView(checkUpdateBtn, LinearLayout.LayoutParams(-2, dp(40)))
        root.addView(versionRow)

        input = EditText(this).apply {
            hint = "在这里输入要配音的文字…"
            setText("大家好，我是 Bodle。这段配音，是用我自己的声音克隆生成的。")
            minLines = 5
            gravity = Gravity.TOP or Gravity.START
            textSize = 17f
            setBackgroundColor(Color.WHITE)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        root.addView(input, LinearLayout.LayoutParams(-1, -2))

        val voiceRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        voiceRow.addView(TextView(this).apply {
            text = "音色 "
            textSize = 15f
        })
        voiceGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        VOICES.forEachIndexed { index, voice ->
            val btn = RadioButton(this).apply { text = voice.name; id = View.generateViewId() }
            voiceGroup.addView(btn)
            if (index == 0) voiceGroup.check(btn.id)
        }
        voiceRow.addView(voiceGroup)
        root.addView(voiceRow)

        val optionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        qualityGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val fast = RadioButton(this).apply { text = "快速"; id = View.generateViewId() }
        val good = RadioButton(this).apply { text = "高质量"; id = View.generateViewId() }
        qualityGroup.addView(fast)
        qualityGroup.addView(good)
        qualityGroup.check(good.id)
        optionsRow.addView(qualityGroup)

        optionsRow.addView(TextView(this).apply {
            text = "  语速 "
            textSize = 15f
        })
        speedSpinner = Spinner(this)
        speedSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            listOf("0.9x", "1.0x", "1.1x", "1.2x")
        )
        speedSpinner.setSelection(1)
        optionsRow.addView(speedSpinner)
        root.addView(optionsRow)

        generateBtn = Button(this).apply {
            text = "生成配音"
            textSize = 18f
            setOnClickListener { onGenerate() }
        }
        root.addView(generateBtn, LinearLayout.LayoutParams(-1, dp(56)).apply {
            topMargin = dp(10)
        })

        progress = ProgressBar(this).apply { visibility = View.GONE }
        root.addView(progress, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(12)
        })

        status = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.parseColor("#4E342E"))
            setPadding(0, dp(12), 0, dp(8))
        }
        root.addView(status)

        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        playBtn = Button(this).apply {
            text = "▶ 播放"
            isEnabled = false
            setOnClickListener { onPlay() }
        }
        saveBtn = Button(this).apply {
            text = "⬇ 保存到下载"
            isEnabled = false
            setOnClickListener { onSave(shareAfter = false) }
        }
        shareBtn = Button(this).apply {
            text = "分享"
            isEnabled = false
            setOnClickListener { onSave(shareAfter = true) }
        }
        actionRow.addView(playBtn, LinearLayout.LayoutParams(0, dp(52), 1f))
        actionRow.addView(saveBtn, LinearLayout.LayoutParams(0, dp(52), 1.4f))
        actionRow.addView(shareBtn, LinearLayout.LayoutParams(0, dp(52), 1f))
        root.addView(actionRow)

        root.addView(TextView(this).apply {
            text = "小提示：长文案会自动按句拆开逐句生成再拼接。生成速度取决于手机性能，" +
                "大约每 10 秒音频需要 10–40 秒。保存的音频在「下载/Bodle配音」文件夹里（WAV 格式）。"
            textSize = 13f
            setTextColor(Color.parseColor("#8D6E63"))
            setPadding(0, dp(18), 0, 0)
        })

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun setStatus(msg: String) {
        runOnUiThread { status.text = msg }
    }

    private fun toast(msg: String) {
        runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
    }

    // ------------------------------------------------------------ update

    private data class UpdateInfo(
        val version: String,
        val title: String,
        val notes: String,
        val apkName: String,
        val downloadUrl: String,
        val sizeBytes: Long,
        val sha256: String?,
    )

    private fun currentVersionName(): String = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
    } catch (_: Exception) {
        "0"
    }

    private fun checkForUpdates(manual: Boolean) {
        if (checkingUpdate || downloadingUpdate) {
            if (manual) toast("正在检查或下载更新，请稍等")
            return
        }
        checkingUpdate = true
        if (manual) {
            checkUpdateBtn.isEnabled = false
            checkUpdateBtn.text = "检查中…"
        }
        updateExecutor.execute {
            try {
                val latest = fetchLatestRelease()
                runOnUiThread {
                    if (latest != null && compareVersions(latest.version, currentVersionName()) > 0) {
                        showUpdateDialog(latest)
                    } else if (manual) {
                        toast("已经是最新版本 ${currentVersionName()}")
                    }
                }
            } catch (e: Exception) {
                if (manual) toast("检查更新失败：${e.message ?: "网络不可用"}")
            } finally {
                checkingUpdate = false
                runOnUiThread {
                    checkUpdateBtn.isEnabled = true
                    checkUpdateBtn.text = "检查更新"
                }
            }
        }
    }

    private fun fetchLatestRelease(): UpdateInfo? {
        val conn = (URL(UPDATE_API_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "BodleVoice/${currentVersionName()}")
        }
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("GitHub 返回 ${conn.responseCode}")
            }
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null
            val tag = json.optString("tag_name").trim()
            val version = tag.removePrefix("v").removePrefix("V")
            if (version.isEmpty()) return null
            val assets = json.optJSONArray("assets") ?: return null
            var best: JSONObject? = null
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                if (best == null || name.startsWith("BodleVoice", ignoreCase = true)) best = asset
            }
            val asset = best ?: return null
            val digest = asset.optString("digest").trim()
            return UpdateInfo(
                version = version,
                title = json.optString("name").ifBlank { "Bodle 配音 v$version" },
                notes = json.optString("body").trim(),
                apkName = asset.optString("name").ifBlank { "BodleVoice-v$version.apk" },
                downloadUrl = asset.optString("browser_download_url"),
                sizeBytes = asset.optLong("size", -1L),
                sha256 = digest.substringAfter("sha256:", "").ifBlank { null },
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun compareVersions(a: String, b: String): Int {
        fun parts(v: String) = v.substringBefore('-').split('.')
            .map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val diff = (pa.getOrElse(i) { 0 }) - (pb.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }

    private fun showUpdateDialog(update: UpdateInfo) {
        if (isFinishing || isDestroyed) return
        val sizeText = if (update.sizeBytes > 0) {
            "\n安装包约 %.0f MB。".format(update.sizeBytes / 1024.0 / 1024.0)
        } else ""
        val notes = update.notes
            .replace(Regex("(?m)^#{1,6}\\s*"), "")
            .trim()
            .take(900)
        AlertDialog.Builder(this)
            .setTitle("发现新版本 v${update.version}")
            .setMessage(
                "当前版本 ${currentVersionName()}，可以更新到 ${update.version}。$sizeText\n\n" +
                    notes.ifBlank { update.title } +
                    "\n\n点「立即更新」后会自动下载，下载完成会打开系统安装界面，请再点一次安装确认。"
            )
            .setPositiveButton("立即更新") { _, _ -> startUpdateDownload(update) }
            .setNegativeButton("稍后", null)
            .show()
    }

    private fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()

    private fun startUpdateDownload(update: UpdateInfo) {
        if (downloadingUpdate) return
        if (!canInstallPackages()) {
            pendingUpdate = update
            waitingInstallPermission = true
            AlertDialog.Builder(this)
                .setTitle("需要允许安装更新")
                .setMessage("请在系统设置里允许「Bodle 配音」安装未知应用，返回后会自动继续下载更新。")
                .setPositiveButton("去设置") { _, _ ->
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:$packageName")
                            )
                        )
                    } catch (e: Exception) {
                        toast("无法打开设置：${e.message}")
                    }
                }
                .setNegativeButton("取消") { _, _ ->
                    pendingUpdate = null
                    waitingInstallPermission = false
                }
                .show()
            return
        }

        downloadingUpdate = true
        cancelUpdateDownload = false
        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        val progressText = TextView(this).apply {
            text = "正在连接 GitHub…"
            textSize = 14f
            setPadding(0, dp(12), 0, 0)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(4))
            addView(progressBar, LinearLayout.LayoutParams(-1, -2))
            addView(progressText)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("正在下载 v${update.version}")
            .setView(container)
            .setNegativeButton("取消下载") { _, _ -> cancelUpdateDownload = true }
            .setCancelable(false)
            .create()
        dialog.show()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        updateExecutor.execute {
            try {
                val apk = downloadUpdateApk(update) { downloaded, total ->
                    runOnUiThread {
                        if (total > 0) {
                            val percent = (downloaded * 100 / total).toInt().coerceIn(0, 100)
                            progressBar.progress = percent
                            progressText.text = "已下载 %.1f / %.1f MB（%d%%）".format(
                                downloaded / 1024.0 / 1024.0,
                                total / 1024.0 / 1024.0,
                                percent,
                            )
                        } else {
                            progressText.text = "已下载 %.1f MB".format(downloaded / 1024.0 / 1024.0)
                        }
                    }
                }
                runOnUiThread {
                    dialog.dismiss()
                    installApk(apk)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    dialog.dismiss()
                    if (!cancelUpdateDownload) {
                        AlertDialog.Builder(this)
                            .setTitle("更新下载失败")
                            .setMessage("${e.message ?: "网络不可用"}\n\n可以稍后点「检查更新」重试。")
                            .setPositiveButton("知道了", null)
                            .show()
                    } else {
                        toast("已取消更新下载")
                    }
                }
            } finally {
                downloadingUpdate = false
                runOnUiThread { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }
        }
    }

    private fun downloadUpdateApk(
        update: UpdateInfo,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): File {
        val dir = File(getExternalFilesDir(null), "updates").apply { mkdirs() }
        val safeName = update.apkName.substringAfterLast('/').ifBlank { "BodleVoice-update.apk" }
        val dest = File(dir, safeName)
        val part = File(dir, "$safeName.part")
        if (part.exists()) part.delete()

        val conn = (URL(update.downloadUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 60000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "BodleVoice/${currentVersionName()}")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("下载服务器返回 ${conn.responseCode}")
            }
            val total = when {
                conn.contentLengthLong > 0 -> conn.contentLengthLong
                update.sizeBytes > 0 -> update.sizeBytes
                else -> -1L
            }
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(part).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        if (cancelUpdateDownload) throw IllegalStateException("已取消")
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                    output.flush()
                }
            }
            if (update.sizeBytes > 0 && downloaded != update.sizeBytes) {
                throw IllegalStateException("安装包大小不一致，请重试")
            }
            update.sha256?.let { expected ->
                val actual = sha256(part)
                if (!actual.equals(expected, ignoreCase = true)) {
                    throw IllegalStateException("安装包校验失败，请重试")
                }
            }
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true)
                part.delete()
            }
            return dest
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            conn.disconnect()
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

    private fun installApk(apk: File) {
        try {
            val uri = Uri.Builder()
                .scheme("content")
                .authority("$packageName.fileprovider")
                .appendPath("updates")
                .appendPath(apk.name)
                .build()
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            setStatus("新版本已下载，正在打开系统安装界面。安装完成后重新打开 App 即可。")
        } catch (e: Exception) {
            AlertDialog.Builder(this)
                .setTitle("无法打开安装界面")
                .setMessage("更新包已下载，但系统未能打开安装界面：${e.message}\n\n可以稍后点「检查更新」重试。")
                .setPositiveButton("知道了", null)
                .show()
        }
    }

    // ------------------------------------------------------------ engine

    private fun ensureEngine(): OfflineTts {
        tts?.let { return it }
        setStatus("正在加载模型…（第一次可能要十几秒）")
        val zipvoice = OfflineTtsZipVoiceModelConfig(
            tokens = "model/tokens.txt",
            encoder = "model/encoder.int8.onnx",
            decoder = "model/decoder.int8.onnx",
            vocoder = "model/vocoder.onnx",
            lexicon = "model/lexicon.txt",
        )
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                zipvoice = zipvoice,
                numThreads = threads,
                provider = "cpu",
            ),
            maxNumSentences = 1,
        )
        val engine = OfflineTts(assets, config)
        tts = engine
        return engine
    }

    /** Reads a bundled reference WAV (mono PCM16) into floats in [-1, 1]. */
    private fun readReferenceWav(path: String): FloatArray =
        referenceCache.getOrPut(path) { parseWav(path) }

    private fun parseWav(path: String): FloatArray {
        val bytes = assets.open(path).use { it.readBytes() }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12 // skip RIFF header
        while (offset + 8 <= bytes.size) {
            val id = String(bytes, offset, 4, Charsets.US_ASCII)
            val size = buf.getInt(offset + 4)
            if (id == "data") {
                val count = size / 2
                val out = FloatArray(count)
                var p = offset + 8
                for (i in 0 until count) {
                    out[i] = buf.getShort(p) / 32768f
                    p += 2
                }
                return out
            }
            offset += 8 + size + (size % 2)
        }
        throw IllegalStateException("参考音频格式不对")
    }

    private fun splitText(text: String): List<String> {
        val cleaned = text.replace(Regex("\\s+"), " ").trim()
        if (cleaned.isEmpty()) return emptyList()
        val sentences = Regex("(?<=[。！？!?；;…])|(?<=\\n)")
            .split(cleaned).map { it.trim() }.filter { it.isNotEmpty() }
        val chunks = mutableListOf<String>()
        var current = ""
        for (s in sentences) {
            if (s.length > 90) {
                if (current.isNotEmpty()) { chunks.add(current); current = "" }
                // split very long sentence on commas
                var part = ""
                for (piece in Regex("(?<=[，,、])").split(s)) {
                    if (part.length + piece.length > 90 && part.isNotEmpty()) {
                        chunks.add(part); part = piece
                    } else part += piece
                }
                if (part.isNotEmpty()) chunks.add(part)
            } else if (current.length + s.length <= 70) {
                current += s
            } else {
                chunks.add(current); current = s
            }
        }
        if (current.isNotEmpty()) chunks.add(current)
        return chunks
    }

    private fun onGenerate() {
        if (generating) return
        val text = input.text.toString().trim()
        if (text.isEmpty()) {
            toast("先输入要配音的文字")
            return
        }
        val chunks = splitText(text)
        val steps = if (qualityGroup.checkedRadioButtonId ==
            (qualityGroup.getChildAt(0) as RadioButton).id) 4 else 8
        val speed = listOf(0.9f, 1.0f, 1.1f, 1.2f)[speedSpinner.selectedItemPosition]

        generating = true
        generateBtn.isEnabled = false
        progress.visibility = View.VISIBLE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        player?.stop()

        executor.execute {
            val started = System.currentTimeMillis()
            try {
                val engine = ensureEngine()
                val voice = VOICES[voiceGroup.indexOfChild(
                    voiceGroup.findViewById(voiceGroup.checkedRadioButtonId))]
                val ref = readReferenceWav(voice.assetPath)
                val all = ArrayList<Float>()
                var sampleRate = engine.sampleRate()
                chunks.forEachIndexed { index, chunk ->
                    setStatus("正在生成第 ${index + 1}/${chunks.size} 段…\n「${chunk.take(40)}」")
                    val gen = GenerationConfig(
                        silenceScale = 0.2f,
                        speed = speed,
                        referenceAudio = ref,
                        referenceSampleRate = 24000,
                        referenceText = voice.referenceText,
                        numSteps = steps,
                    )
                    val audio = engine.generateWithConfig(chunk, gen)
                    sampleRate = audio.sampleRate
                    if (all.isNotEmpty()) {
                        repeat(sampleRate / 4) { all.add(0f) } // 0.25s pause
                    }
                    for (s in audio.samples) all.add(s)
                }
                val samples = FloatArray(all.size) { all[it] }
                val outFile = File(cacheDir, "last.wav")
                GeneratedAudio(samples, sampleRate).save(outFile.absolutePath)
                lastFile = outFile
                val seconds = samples.size.toFloat() / sampleRate
                val took = (System.currentTimeMillis() - started) / 1000
                runOnUiThread {
                    playBtn.isEnabled = true
                    saveBtn.isEnabled = true
                    shareBtn.isEnabled = true
                    setStatus("生成好了：%.1f 秒音频，用了 %d 秒。点播放试听，或保存到下载文件夹。".format(seconds, took))
                }
            } catch (e: Exception) {
                setStatus("生成失败：${e.message}\n可以换一段短一点的文字再试。")
            } finally {
                generating = false
                runOnUiThread {
                    generateBtn.isEnabled = true
                    progress.visibility = View.GONE
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }
    }

    // ------------------------------------------------------------- play

    private fun onPlay() {
        val file = lastFile ?: return
        try {
            if (player?.isPlaying == true) {
                player?.pause()
                playBtn.text = "▶ 播放"
                return
            }
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { playBtn.text = "▶ 播放" }
                prepare()
                start()
            }
            playBtn.text = "⏸ 暂停"
        } catch (e: Exception) {
            toast("播放失败：${e.message}")
        }
    }

    // ------------------------------------------------------ save / share

    private fun onSave(shareAfter: Boolean) {
        val file = lastFile ?: return
        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
            toast("请先允许存储权限，然后再点一次保存")
            return
        }
        executor.execute {
            try {
                val name = "Bodle配音-" +
                    SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".wav"
                val uri = saveToDownloads(file, name)
                setStatus("已保存到「下载/Bodle配音/$name」")
                if (shareAfter && uri != null) {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "audio/x-wav"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runOnUiThread {
                        startActivity(Intent.createChooser(intent, "分享配音"))
                    }
                }
            } catch (e: Exception) {
                toast("保存失败：${e.message}")
            }
        }
    }

    private fun saveToDownloads(src: File, name: String): Uri? {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "audio/x-wav")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/Bodle配音")
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法创建文件")
            contentResolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { it.copyTo(out) }
            } ?: throw IllegalStateException("无法写入文件")
            return uri
        }
        @Suppress("DEPRECATION")
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Bodle配音"
        )
        dir.mkdirs()
        val dest = File(dir, name)
        src.copyTo(dest, overwrite = true)
        return Uri.fromFile(dest)
    }

    companion object {
        private const val UPDATE_API_URL =
            "https://api.github.com/repos/510790312-qq/bodle-voice/releases/latest"

        private data class Voice(val name: String, val assetPath: String, val referenceText: String)

        // Bundled voices: Bodle's own recording, plus 狗头 and 猛虎虎
        // (both used with permission).
        private val VOICES = listOf(
            Voice(
                "Bodle", "model/reference.wav",
                "我现在觉得康师傅最好吃的泡面就是红烧牛肉面，不接受反驳，为什么呢，康师傅没给我打钱",
            ),
            Voice(
                "狗头", "model/reference-goutou.wav",
                "某种层面上来说这份工作其实还蛮减肥的，并且我是回到房间才拉肚子哦，我并没有影响工作哦",
            ),
            Voice(
                "猛虎虎", "model/reference-menghuhu.wav",
                "我可以给你二十万，但是呢，我有一个你们难以接受的条件，就是你得给我洗一辈子脚",
            ),
        )
    }
}
