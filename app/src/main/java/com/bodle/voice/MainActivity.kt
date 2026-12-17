package com.bodle.voice

import android.Manifest
import android.app.Activity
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Bodle 配音: offline voice cloning with ZipVoice-Distill (int8 ONNX)
 * via sherpa-onnx. The reference voice (Bodle's own recording, B version)
 * and the model are bundled in assets; everything runs on-device.
 */
class MainActivity : Activity() {

    private val executor = Executors.newSingleThreadExecutor()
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        setStatus("输入文字，点「生成配音」就行。第一次生成要先加载模型，稍等一下。")
    }

    override fun onDestroy() {
        player?.release()
        executor.shutdownNow()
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
            setPadding(0, dp(4), 0, dp(16))
        })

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
