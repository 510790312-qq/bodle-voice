package com.bodle.voice

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.animation.OvershootInterpolator
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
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
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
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

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.bodle.voice.glass.FloatingBottomBar
import com.bodle.voice.glass.FloatingBottomBarItem
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

/**
 * X配音: offline voice cloning with ZipVoice-Distill (int8 ONNX)
 * via sherpa-onnx. The reference voice (Bodle's own recording, B version)
 * and the model are bundled in assets; everything runs on-device.
 */
class MainActivity : ComponentActivity() {

    private val executor = Executors.newSingleThreadExecutor()
    private val updateExecutor = Executors.newSingleThreadExecutor()
    private var checkingUpdate = false
    private var downloadingUpdate = false
    @Volatile private var cancelUpdateDownload = false
    private var pendingUpdate: UpdateInfo? = null
    private var waitingInstallPermission = false
    private var tts: OfflineTts? = null
    private val referenceCache = mutableMapOf<String, FloatArray>()
    private val cleanReferenceCache = mutableMapOf<String, FloatArray>()
    @Volatile private var lastFile: File? = null
    private var player: MediaPlayer? = null
    // Explicit player state: which file is loaded and whether it is
    // paused mid-play. Guessing from MediaPlayer state was the
    // "生成后播放不了" bug: after onGenerate stopped the old player,
    // onPlay tried to resume that stopped player (holding the old,
    // since-overwritten last.mp3) instead of loading the new take.
    private var playerFilePath: String? = null
    private var playerPaused = false
    @Volatile private var generating = false
    // Script the current lastFile was actually generated from; the
    // saved/shared MP3 name comes from this, not the (possibly since
    // edited) input box, so name and content always match.
    private var generatedScript: String? = null
    @Volatile private var cancelModelDownload = false
    @Volatile private var cancelCloneDownload = false
    @Volatile private var downloadingModel = false

    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var playBtn: Button
    private var shareBtn: Button? = null
    private lateinit var checkUpdateBtn: TextView
    private val navState = mutableIntStateOf(0)
    // Dock appearance as Compose state so the transparency slider and the
    // glass-style switch update the dock live, without recreating the page.
    private val dockAlphaState = mutableFloatStateOf(0.25f)
    private val liquidGlassState = mutableStateOf(true)
    private var selectedVoiceIndex = 0
    private var qualitySteps = 8
    // 情绪预设：0 平静（默认）/ 1 开心 / 2 兴奋 / 3 笑声 / 4 害羞 /
    // 5 诱惑 / 6 难过 / 7 悲伤 / 8 生气 / 9 愤怒 / 10 偷摸 /
    // 11 低语 / 12 叹息 / 13 休息 / 14 重点 / 15 哼 / 16 御姐音 / 17 妩媚
    private var emotionPreset = 0
    private val emotionNames = listOf(
        "平静", "开心", "兴奋", "笑声", "害羞", "诱惑", "难过", "悲伤",
        "生气", "愤怒", "偷摸", "低语", "叹息", "休息", "重点", "哼", "御姐音", "妩媚")
    private var speed = 1.0f
    // 音效：0 录音室 / 1 浴室 / 2 电影院 / 3 广场 / 4 酒吧（随机音乐）/
    // 5 雨天 / 6 室内 / 7 车内 / 8 楼梯 / 9 商场 / 10 海边
    private var effectPreset = 0
    private val effectNames = listOf("录音室", "浴室", "电影院", "广场", "酒吧", "雨天", "室内", "车内", "楼梯", "商场", "海边")
    private var restoredSpeed: Float? = null
    private var darkMode = true
    private var liquidGlass = true
    private var glassTransparency = 75
    private var speedSeek: SeekBar? = null
    private var speedValueLabel: TextView? = null
    private var savedSpeedLabel: TextView? = null
    private var voicesScroll: ScrollView? = null
    private var voiceCardsContainer: LinearLayout? = null
    private var voiceSearchEmpty: TextView? = null
    private var backToTopBtn: Button? = null
    private var generateFab: FabIconView? = null
    private var regenBtn: Button? = null
    private var previewPlayer: android.media.MediaPlayer? = null
    // assetPath of the voice currently previewing, so tapping a
    // different voice switches straight to it and tapping the
    // same voice stops (the old code stopped on any tap).
    private var previewVoicePath: String? = null
    // Floating button state: false = 🎙 generate, true = ▶ play the
    // just-generated MP3 (long-press downloads it). Any script/voice/
    // speed change resets it back to 🎙.
    @Volatile private var fabPlayReady = false
    // Last auto-filled script (voice reference text / default). If the
    // script still equals this, switching voice refills it; user edits
    // are never overwritten.
    private var autoScriptText: String? = null
    private var autoCheckUpdate = true
    private var currentPage = 0
    private var homeVoiceBox: LinearLayout? = null
    private val pageViews = mutableListOf<View>()
    private val voiceCards = mutableListOf<LinearLayout>()
    private var restoredInput: String? = null
    private var restoredStatus: String? = null
    private var restoredLastFile: String? = null

    private fun prefs() = getSharedPreferences("bodle_voice", MODE_PRIVATE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = prefs()
        darkMode = p.getBoolean("dark_mode", true)
        liquidGlass = p.getBoolean("liquid_glass", true)
        glassTransparency = p.getInt("glass_transparency", 75)
        dockAlphaState.floatValue = alphaFromTransparency(glassTransparency)
        liquidGlassState.value = liquidGlass
        autoCheckUpdate = p.getBoolean("auto_check_update", true)
        // v1.3.11 removed the 9 built-in voices; drop their leftover
        // favorites/pins/saved speeds so they cannot resurface.
        run {
            val builtins = setOf("Bodle", "狗头", "猛虎虎", "蛋挞", "小栖",
                "佐佐", "池子", "拿子", "困了怎么办")
            val customNames = allVoices().map { it.name }.toSet()
            val ed = p.edit()
            for (key in listOf("favorite_voices", "pinned_voices")) {
                val cur = p.getStringSet(key, emptySet()) ?: emptySet()
                val kept = cur.filter { it in customNames }.toSet()
                if (kept != cur) ed.putStringSet(key, kept)
            }
            for (name in builtins) {
                if (name !in customNames) ed.remove("voice_speed_$name")
            }
            ed.apply()
        }
        // Cold start restores the last selected voice / generation mode from
        // prefs; a saved instance state (recreate) takes priority below.
        // Clamp the index in case the saved voice has since been deleted.
        selectedVoiceIndex = p.getInt("selected_voice", 0)
            .coerceIn(0, (allVoices().size - 1).coerceAtLeast(0))
        qualitySteps = if (p.getInt("quality_steps", 8) == 4) 4 else 8
        effectPreset = p.getInt("effect_preset", 0).coerceIn(0, 10)
        if (savedInstanceState != null) {
            restoredInput = savedInstanceState.getString("input")
            autoScriptText = savedInstanceState.getString("auto_script")
            generatedScript = savedInstanceState.getString("generated_script")
            fabPlayReady = savedInstanceState.getBoolean("fab_play_ready", false)
            restoredStatus = savedInstanceState.getString("status")
            restoredLastFile = savedInstanceState.getString("last_file")
            selectedVoiceIndex = savedInstanceState.getInt("voice", selectedVoiceIndex)
                .coerceIn(0, (allVoices().size - 1).coerceAtLeast(0))
            qualitySteps = if (savedInstanceState.getInt("steps", qualitySteps) == 4) 4 else 8
            restoredSpeed = savedInstanceState.getFloat("speed", 1.0f)
            speed = restoredSpeed ?: 1.0f
            currentPage = savedInstanceState.getInt("page", 2)
            restoredLastFile?.let { lastFile = File(it) }
            // Just added+selected a voice: script becomes its
            // recognised reference text, not the restored old script.
            if (p.getBoolean("script_reset_to_voice", false)) {
                p.edit().remove("script_reset_to_voice").apply()
                restoredInput = null
                autoScriptText = null
                // New voice: FAB must be the generate button, not
                // the previous take's play button, and the old
                // status line must not claim a finished take.
                fabPlayReady = false
                restoredStatus = null
                // The previous voice's take must not stay playable/
                // shareable under the new voice: clear it so play/
                // regenerate/share start disabled (buildUi reads
                // restoredLastFile) and the FAB is the generate icon.
                restoredLastFile?.let { path ->
                    val f = File(path)
                    if (f.parentFile == cacheDir) {
                        try { f.delete() } catch (e: Exception) {}
                    }
                }
                restoredLastFile = null
                lastFile = null
                generatedScript = null
                currentPage = 0
                // Newly selected voice (added / previous deleted): its
                // saved speed applies, not the previous voice's slider.
                restoredSpeed = null
                speed = 1.0f
            }
        }
        buildUi()
        if (generationBusy) {
            setStatus("上一条还在后台生成/下载模型，好了之后再点生成。")
        } else if (restoredStatus == null) {
            setStatus("输入文字，点「生成配音」就行。第一次生成要先加载模型，稍等一下。")
        }
        if (autoCheckUpdate) checkForUpdates(manual = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::input.isInitialized) outState.putString("input", input.text.toString())
        // Recreate (e.g. theme switch) shuts the executor down in onDestroy,
        // so a "正在生成…" status would lie after restore; say it was cut off.
        if (generating) outState.putString("status", "生成已中断，请重新生成。")
        else if (::status.isInitialized) outState.putString("status", status.text.toString())
        outState.putString("last_file", lastFile?.absolutePath)
        outState.putString("auto_script", autoScriptText)
        outState.putString("generated_script", generatedScript)
        outState.putBoolean("fab_play_ready", fabPlayReady)
        outState.putInt("voice", selectedVoiceIndex)
        outState.putInt("steps", qualitySteps)
        outState.putFloat("speed", speed)
        outState.putInt("page", currentPage)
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
        stopPreview()
        releasePlayer()
        executor.shutdownNow()
        updateExecutor.shutdownNow()
        super.onDestroy()
    }

// ---------------------------------------------------------------- UI

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun bgColor() = if (darkMode) Color.parseColor("#060607") else Color.parseColor("#F2F2F7")
    private fun cardColor() = if (darkMode) Color.parseColor("#17171A") else Color.WHITE
    private fun innerColor() = if (darkMode) Color.parseColor("#101013") else Color.parseColor("#F7F7FA")
    private fun textColor() = if (darkMode) Color.WHITE else Color.parseColor("#111114")
    private fun subColor() = if (darkMode) Color.parseColor("#9A9AA3") else Color.parseColor("#6E6E78")
    private fun strokeColor() = if (darkMode) Color.parseColor("#2B2B30") else Color.parseColor("#E3E3EA")
    private fun accentColor() = prefs().getInt("theme_color", Color.parseColor("#5EA8FF"))
    /** Pick black/white text by WCAG contrast ratio against the accent.
     *  Light accents (teal #2ED3B7, fluorescent #C8F542, blue #5EA8FF)
     *  get black text; only truly dark accents get white. */
    private fun onAccentColor(): Int {
        val lum = Color.luminance(accentColor()).toDouble()
        val contrastBlack = (lum + 0.05) / 0.05
        val contrastWhite = 1.05 / (lum + 0.05)
        return if (contrastBlack >= contrastWhite) Color.parseColor("#111114") else Color.WHITE
    }

    private fun rounded(color: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
            if (stroke != null) setStroke(dp(1), stroke)
        }

    private fun label(text: String, size: Float = 16f, bold: Boolean = false, color: Int = textColor()): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(cardColor(), 24, strokeColor())
        setPadding(dp(18), dp(18), dp(18), dp(18))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
        elevation = dp(2).toFloat()
    }

    private fun styleSegment(tv: TextView, selected: Boolean, accent: Boolean = false) {
        tv.background = if (selected) {
            if (accent) rounded(accentColor(), 20)
            else rounded(if (darkMode) Color.parseColor("#4A4A50") else Color.WHITE, 20,
                if (darkMode) Color.parseColor("#5C5C63") else strokeColor())
        } else null
        tv.setTextColor(when {
            selected && accent -> Color.WHITE
            selected -> textColor()
            else -> subColor()
        })
        tv.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        // White selected label on a bright accent pill needs a soft shadow.
        if (selected && accent) tv.setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(),
            Color.argb(110, 0, 0, 0))
        else tv.setShadowLayer(0f, 0f, 0f, 0)
    }

    private fun segmented(options: List<String>, selected: Int, accentSelected: Boolean = false, onSelect: (Int) -> Unit): LinearLayout {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(if (darkMode) Color.parseColor("#232327") else Color.parseColor("#E9E9EF"), 24, strokeColor())
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(14) }
        }
        val buttons = mutableListOf<TextView>()
        fun refresh(sel: Int) { buttons.forEachIndexed { i, tv -> styleSegment(tv, i == sel, accentSelected) } }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        options.forEachIndexed { index, option ->
            val tv = TextView(this).apply {
                text = option
                textSize = 15f
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(dp(14), dp(11), dp(14), dp(11))
                setOnClickListener { refresh(index); onSelect(index) }
            }
            buttons.add(tv)
            if (options.size > 4) {
                row.addView(tv, LinearLayout.LayoutParams(-2, -2))
            } else {
                row.addView(tv, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
        refresh(selected)
        if (options.size > 4) {
            val scroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row, LinearLayout.LayoutParams(-2, -2))
            }
            container.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        } else {
            container.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        container.tag = buttons
        return container
    }

    private fun refreshSegmented(container: LinearLayout?, selected: Int) {
        container ?: return
        @Suppress("UNCHECKED_CAST")
        val buttons = container.tag as? List<TextView> ?: return
        buttons.forEachIndexed { i, tv -> styleSegment(tv, i == selected) }
    }

    /**
     * Sliding capsule toggle (single custom view, see CapsuleToggleView):
     * tap a side or drag the pill. Unselected label is medium gray
     * (#8A8A93, readable in both modes); selected stays white.
     */
    private fun capsuleToggle(
        left: String, right: String, selected: Int,
        onSelect: (Int) -> Unit, onSettled: ((Int) -> Unit)? = null,
    ): CapsuleToggleView {
        val unselected = Color.parseColor("#8A8A93")
        return CapsuleToggleView(
            this, left, right, selected,
            trackColor = if (darkMode) Color.parseColor("#232327") else Color.parseColor("#E9E9EF"),
            strokeColor = strokeColor(),
            pillColor = accentColor(),
            selectedTextColor = Color.WHITE,
            unselectedTextColor = unselected,
            onSelect = onSelect, onSettled = onSettled,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply {
                topMargin = dp(8); bottomMargin = dp(14)
            }
        }
    }


    /** Voice card avatar: Douyin author photo (circular crop) when the
     *  custom voice has one saved, otherwise the first-letter default. */
    private fun voiceAvatarView(voice: Voice): View {
        val bmp = if (voice.avatarPath.isNotEmpty()) {
            try {
                // Sample down first: a large avatar (or one from a
                // restored backup) must not be decoded full-size on
                // the UI thread for a 40dp circle.
                val bounds = android.graphics.BitmapFactory.Options()
                    .apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(voice.avatarPath, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 96 &&
                    bounds.outHeight / (sample * 2) >= 96) sample *= 2
                android.graphics.BitmapFactory.decodeFile(
                    voice.avatarPath,
                    android.graphics.BitmapFactory.Options()
                        .apply { inSampleSize = sample })
            } catch (e: Exception) { null }
        } else null
        if (bmp != null) {
            val size = dp(40)
            val cropped = android.graphics.Bitmap.createBitmap(
                size, size, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(cropped)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                shader = android.graphics.BitmapShader(
                    bmp, android.graphics.Shader.TileMode.CLAMP,
                    android.graphics.Shader.TileMode.CLAMP).apply {
                    val scale = maxOf(size.toFloat() / bmp.width, size.toFloat() / bmp.height)
                    val matrix = android.graphics.Matrix()
                    matrix.setScale(scale, scale)
                    matrix.postTranslate(
                        (size - bmp.width * scale) / 2f,
                        (size - bmp.height * scale) / 2f)
                    setLocalMatrix(matrix)
                }
            }
            canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
            return android.widget.ImageView(this).apply {
                setImageBitmap(cropped)
                contentDescription = "${voice.name}头像"
            }
        }
        return label(voice.name.take(1), 16f, bold = true, color = Color.WHITE).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(accentColor())
            }
        }
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(strokeColor())
        layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply {
            topMargin = dp(6); bottomMargin = dp(6); leftMargin = dp(38)
        }
    }

    private fun settingRow(
        icon: String, title: String, subtitle: String? = null,
        right: String? = null, onClick: (() -> Unit)? = null,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(13), 0, dp(13))
            if (onClick != null) setOnClickListener { onClick() }
        }
        row.addView(label(icon, 18f, color = subColor()).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(dp(38), -2))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(label(title, 17f))
        if (subtitle != null) column.addView(label(subtitle, 13f, color = subColor()).apply {
            setPadding(0, dp(3), dp(8), 0)
        })
        row.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        if (right != null) {
            val rightView = label(right, 15f, color = subColor())
            row.addView(rightView)
            if (title == "检查更新") checkUpdateBtn = rightView
        }
        if (onClick != null) row.addView(label("  ›", 20f, color = subColor()))
        return row
    }

    /** Transparency % -> dock background alpha (more % = more see-through). */
    private fun alphaFromTransparency(pct: Int): Float =
        (1f - pct / 100f).coerceIn(0.05f, 0.95f)

    private fun formatSpeed(v: Float): String = String.format(Locale.US, "%.2fx", v)

    private fun currentVoiceName(): String =
        allVoices().getOrNull(selectedVoiceIndex)?.name ?: ""

    private fun savedSpeedFor(name: String): Float? {
        val key = "voice_speed_$name"
        return if (prefs().contains(key)) prefs().getFloat(key, 1.0f) else null
    }

    private fun refreshSavedSpeedLabel() {
        val label = savedSpeedLabel ?: return
        val name = currentVoiceName()
        val saved = savedSpeedFor(name)
        label.text = when {
            name.isEmpty() -> "还没有音色"
            saved == null -> "未保存（$name）"
            kotlin.math.abs(saved - speed) > 0.001f ->
                "已保存 ${formatSpeed(saved)}，当前 ${formatSpeed(speed)} 未保存"
            else -> "已保存 ${formatSpeed(saved)}（$name）"
        }
    }

    /** Load the saved speed for the selected voice (default 1.0x). */
    private fun applySavedSpeedForCurrentVoice(initial: Boolean = false) {
        speed = if (initial && restoredSpeed != null) restoredSpeed!!
            else savedSpeedFor(currentVoiceName()) ?: 1.0f
        speedSeek?.progress = Math.round((speed - 0.5f) / 0.05f).coerceIn(0, 20)
        speedValueLabel?.text = formatSpeed(speed)
        refreshSavedSpeedLabel()
    }

    private fun pinnedNames(): Set<String> =
        prefs().getStringSet("pinned_voices", emptySet()) ?: emptySet()

    /**
     * Pinned voice paths. Pins used to be keyed by name, so
     * re-extracting a voice under the same name made the old
     * and new copies share one pin: pinning/unpinning either
     * moved both. Entries containing "/" are paths (new);
     * a bare name is a legacy/backup entry and expands to
     * every voice with that name, preserving old state until
     * the next toggle rewrites the set as paths.
     */
    private fun pinnedPaths(voices: List<Voice>): Set<String> {
        val raw = pinnedNames()
        val out = mutableSetOf<String>()
        for (v in voices) {
            if (v.assetPath in raw || v.name in raw) out.add(v.assetPath)
        }
        return out
    }

    /**
     * Pinned voice cards first, newest first within each group
     * (voices are appended in creation order, so reverse index =
     * creation descending; old voices reverse their existing
     * order). voiceCards indices (allVoices order) unchanged.
     */
    private fun reorderVoiceCards() {
        val container = voiceCardsContainer ?: return
        // Empty state: the container holds the guidance label, not cards.
        if (voiceCards.isEmpty()) return
        val voices = allVoices()
        val ordered = VoiceOrder.orderedIndices(
            voices.map { it.assetPath }, pinnedPaths(voices))
            .mapNotNull { voiceCards.getOrNull(it) }
        container.removeAllViews()
        ordered.forEach { container.addView(it) }
    }

    private fun togglePinned(voice: Voice, pinBadge: PinIconView) {
        // Rewrite as paths so a same-name sibling keeps its
        // own pin state instead of sharing this toggle.
        val pinned = pinnedPaths(allVoices()).toMutableSet()
        val added = if (voice.assetPath in pinned) {
            pinned.remove(voice.assetPath); false
        } else { pinned.add(voice.assetPath); true }
        prefs().edit().putStringSet("pinned_voices", pinned).apply()
        pinBadge.pinned = added
        reorderVoiceCards()
        toast(if (added) "已置顶音色：${voice.name}"
            else "已取消置顶：${voice.name}")
    }

    private fun filterVoiceCards(query: String) {
        val q = query.trim().lowercase()
        val voices = allVoices()
        var visible = 0
        voiceCards.forEachIndexed { i, cardView ->
            val match = q.isEmpty() ||
                (voices.getOrNull(i)?.name?.lowercase()?.contains(q) == true)
            cardView.visibility = if (match) View.VISIBLE else View.GONE
            if (match) visible++
        }
        voiceSearchEmpty?.visibility =
            if (visible == 0 && voices.isNotEmpty()) View.VISIBLE else View.GONE
    }

    /**
     * 配音页音色区两行：「全部音色」在上、「收藏」在下。每行置顶在前、组内新音色在前，选中不改变顺序；
     * 点选切换音色，高亮同步，顺序不变。
     */
    private fun refreshHomeVoiceRows() {
        val box = homeVoiceBox ?: return
        box.removeAllViews()
        val voices = allVoices()
        // Stable order (pinned, then newest first), same as the
        // voice page. Selection does not reorder: putting the
        // selected voice first made it and every newer voice
        // after it jump to the top together (1.1.18 bug report).
        fun ordered(indices: List<Int>): List<Int> =
            VoiceOrder.orderedSubset(
                voices.map { it.assetPath }, pinnedPaths(voices), indices)
        fun addRow(title: String, indices: List<Int>, emptyHint: String?) {
            box.addView(label(title, 16f, bold = true))
            if (indices.isEmpty()) {
                if (emptyHint != null) box.addView(
                    label(emptyHint, 13f, color = subColor()).apply {
                        setPadding(dp(2), dp(8), dp(2), dp(14))
                    })
                return
            }
            val rowIndices = ordered(indices)
            box.addView(segmented(
                rowIndices.map { voices[it].name },
                rowIndices.indexOf(selectedVoiceIndex),
            ) { selectVoice(rowIndices[it]) })
        }
        addRow("全部音色", voices.indices.toList(),
            "还没有音色，去音色页录音克隆/上传文件，或到解析页提取声音")
        val favs = favoriteNames()
        addRow(
            "收藏",
            voices.indices.filter { voices[it].name in favs },
            "暂无收藏，在音色页点 ☆ 收藏后会显示在这里",
        )
    }

    private fun selectVoice(index: Int) {
        if (index == selectedVoiceIndex) return
        resetFabToGenerate()
        selectedVoiceIndex = index
        // Script follows the voice's recognised reference text unless
        // the user has edited it themselves.
        if (::input.isInitialized) {
            val cur = input.text.toString()
            if (cur.isBlank() || cur == autoScriptText ||
                cur == "[平静]你好。这是我生成的声音。") {
                val next = allVoices().getOrNull(index)
                    ?.referenceText?.trim()?.ifEmpty { null }
                    ?: "[平静]你好。这是我生成的声音。"
                autoScriptText = next
                if (cur != next) {
                    input.setText(next)
                    input.setSelection(next.length)
                }
            }
        }
        prefs().edit().putInt("selected_voice", index).apply()
        refreshHomeVoiceRows()
        voiceCards.forEachIndexed { i, cardView ->
            cardView.background = rounded(cardColor(), 20,
                if (i == index) accentColor() else strokeColor())
            (cardView.getChildAt(2) as? TextView)?.apply {
                text = if (i == index) "✓" else ""
                setTextColor(accentColor())
            }
        }
        applySavedSpeedForCurrentVoice()
    }

    private fun stopPreview() {
        try { previewPlayer?.release() } catch (e: Exception) {}
        previewPlayer = null
        previewVoicePath = null
    }

    /** 试听: play a voice's stored reference recording. Tapping
     *  the same voice stops; tapping another switches to it. */
    private fun previewVoice(voice: Voice) {
        try {
            val wasPlaying = previewPlayer?.isPlaying == true
            val sameVoice = previewVoicePath == voice.assetPath
            stopPreview()
            if (wasPlaying && sameVoice) return
            if (!voice.assetPath.startsWith("/")) {
                toast("这个音色没有可试听的参考音")
                return
            }
            previewVoicePath = voice.assetPath
            previewPlayer = android.media.MediaPlayer().apply {
                setDataSource(voice.assetPath)
                setOnCompletionListener {
                    it.release()
                    if (previewPlayer === it) {
                        previewPlayer = null
                        previewVoicePath = null
                    }
                }
                setOnErrorListener { mp, _, _ ->
                    mp.release()
                    if (previewPlayer === mp) {
                        previewPlayer = null
                        previewVoicePath = null
                    }
                    toast("试听失败")
                    true
                }
                prepare()
                start()
            }
            toast("试听参考音：${voice.name}（再点一次停止）")
        } catch (e: Exception) {
            stopPreview()
            toast("试听失败：${e.message}")
        }
    }

    private fun showPage(index: Int) {
        // Leaving the page stops any voice preview.
        if (index != currentPage) stopPreview()
        currentPage = index
        navState.intValue = index
        pageViews.forEachIndexed { i, page -> page.visibility = if (i == index) View.VISIBLE else View.GONE }
        backToTopBtn?.visibility = if (index == 1) View.VISIBLE else View.GONE
        generateFab?.visibility = if (index == 0) View.VISIBLE else View.GONE
    }

    private fun buildUi() {
        window.statusBarColor = bgColor()
        window.navigationBarColor = bgColor()
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (darkMode) 0 else
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val root = FrameLayout(this).apply { setBackgroundColor(bgColor()) }
        pageViews.clear(); voiceCards.clear()

        fun page(): Pair<ScrollView, LinearLayout> {
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(26), dp(18), dp(118))
            }
            val scroll = ScrollView(this).apply {
                setBackgroundColor(bgColor())
                isFillViewport = true
                addView(content, FrameLayout.LayoutParams(-1, -2))
            }
            root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
            pageViews.add(scroll)
            return scroll to content
        }

        // ---------------------------------------------------------- 配音页
        val (_, home) = page()
        home.addView(label("X配音", 30f, bold = true))
        home.addView(label("离线声音克隆 · 输入文字就能生成", 14f, color = subColor()).apply {
            setPadding(0, dp(5), 0, dp(18))
        })

        val inputCard = card()
        inputCard.addView(label("文案", 16f, bold = true))
        input = EditText(this).apply {
            hint = "在这里输入要配音的文字…"
            val voiceText = allVoices()
                .getOrNull(selectedVoiceIndex)?.referenceText?.trim()
            val initialText = restoredInput
                ?: voiceText?.ifEmpty { null }
                ?: "[平静]你好。这是我生成的声音。"
            // Restored text may be the user's manual script: only mark
            // it auto when it came from the voice/default, or when the
            // saved auto text says so (restored in onCreate).
            if (restoredInput == null) autoScriptText = initialText
            setText(initialText)
            setSelection(text.length)
            minLines = 5
            gravity = Gravity.TOP or Gravity.START
            textSize = 17f
            setTextColor(textColor())
            setHintTextColor(subColor())
            background = rounded(innerColor(), 18, strokeColor())
            setPadding(dp(15), dp(15), dp(15), dp(15))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        }
        inputCard.addView(input)
        // Editing the script (incl. inserting emotion tags) means the
        // last generation no longer matches: FAB back to generate.
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                resetFabToGenerate()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        // Inline emotion tag chips: tap inserts [情绪] at the cursor;
        // generation then speaks the following text in that emotion.
        val chipNames = emotionNames + "停顿"
        chipNames.chunked(8).forEach { rowNames ->
            val chipRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(10)
                }
            }
            rowNames.forEachIndexed { i, name ->
                val chipColor = if (name == "停顿") subColor() else accentColor()
                chipRow.addView(label(name, 14f, color = chipColor).apply {
                    gravity = Gravity.CENTER
                    background = rounded(Color.TRANSPARENT, 16, chipColor)
                    setPadding(0, dp(8), 0, dp(8))
                    isClickable = true
                    isFocusable = true
                    contentDescription = "插入[$name]标签，长按看说明"
                    setOnClickListener { insertEmotionTag(name) }
                    setOnLongClickListener {
                        showEmotionDescription(name); true
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (i < rowNames.lastIndex) rightMargin = dp(8)
                })
            }
            inputCard.addView(chipRow)
        }
        inputCard.addView(label(
            "在文字前加[情绪]，这句就用这个情绪念；[停顿]停一下，[笑声]单独放就是笑声，[叹息]单独放就是叹气，[哼]单独放就是傲娇哼一声。连续多个标签可多选叠加，如[御姐音][妩媚]你好。",
            12.5f, color = subColor()).apply {
            setPadding(dp(2), dp(10), dp(2), 0)
        })
        home.addView(inputCard)

        val optionCard = card()
        // Two voice rows: 全部音色 on top, 收藏 below; the voice in use
        // sits first in each row (see refreshHomeVoiceRows).
        homeVoiceBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        optionCard.addView(homeVoiceBox)
        refreshHomeVoiceRows()
        optionCard.addView(label("生成模式", 16f, bold = true))
        optionCard.addView(capsuleToggle("快速", "高质量", if (qualitySteps == 4) 0 else 1, { index ->
            qualitySteps = if (index == 0) 4 else 8
            prefs().edit().putInt("quality_steps", qualitySteps).apply()
            resetFabToGenerate()
        }))
        optionCard.addView(label(
            "高质量：中文/英文生成更细致，日语/微调音色真克隆（首次需下载约462MB模型）；快速：生成更快，日语/微调音色仍真克隆。",
            12.5f, color = subColor()).apply {
            setPadding(dp(2), dp(6), dp(2), 0)
        })
        val speedTitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        speedTitleRow.addView(label("语速", 16f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        speedValueLabel = label(formatSpeed(speed), 15f, color = subColor())
        speedTitleRow.addView(speedValueLabel)
        optionCard.addView(speedTitleRow)
        // 0.50x–1.50x in 0.05 steps (progress 0..20)
        speedSeek = SeekBar(this).apply {
            max = 20
            progress = Math.round((speed - 0.5f) / 0.05f).coerceIn(0, 20)
            progressTintList = android.content.res.ColorStateList.valueOf(accentColor())
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) {
                        speed = 0.5f + value * 0.05f
                        resetFabToGenerate()
                        speedValueLabel?.text = formatSpeed(speed)
                        refreshSavedSpeedLabel()
                    }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        optionCard.addView(speedSeek, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(4); bottomMargin = dp(6)
        })
        val saveSpeedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        saveSpeedRow.addView(Button(this).apply {
            text = "保存语速"
            textSize = 15f
            setTextColor(Color.WHITE)
            setShadowLayer(3f, 0f, 1f, Color.argb(90, 0, 0, 0))
            background = rounded(accentColor(), 22)
            stateListAnimator = null
            setPadding(dp(20), 0, dp(20), 0)
            setOnClickListener {
                val name = currentVoiceName()
                if (name.isEmpty()) {
                    toast("还没有音色，先去音色页克隆一个")
                    return@setOnClickListener
                }
                prefs().edit().putFloat("voice_speed_$name", speed).apply()
                refreshSavedSpeedLabel()
                toast("已保存「$name」语速 ${formatSpeed(speed)}，下次选它自动用这个语速")
            }
        }, LinearLayout.LayoutParams(-2, dp(46)))
        savedSpeedLabel = label("", 13f, color = subColor()).apply {
            setPadding(dp(14), 0, 0, 0)
        }
        saveSpeedRow.addView(savedSpeedLabel, LinearLayout.LayoutParams(0, -2, 1f))
        optionCard.addView(saveSpeedRow)
        optionCard.addView(label("音效", 16f, bold = true).apply {
            setPadding(0, dp(16), 0, 0)
        })
        optionCard.addView(segmented(effectNames, effectPreset) { index ->
            effectPreset = index
            prefs().edit().putInt("effect_preset", index).apply()
            resetFabToGenerate()
            if (index == 4) toast("酒吧音效是背景音乐，每次生成换一首")
        })
        applySavedSpeedForCurrentVoice(initial = true)
        home.addView(optionCard)

        // Generation entry is the floating 🎙 button (bottom-left,
        // above the Dock); it turns into ▶ play after a generation
        // (long-press downloads). Share icon sits after 保存语速.

        val resultCard = card()
        progress = ProgressBar(this).apply {
            visibility = View.GONE
            indeterminateTintList = android.content.res.ColorStateList.valueOf(accentColor())
        }
        resultCard.addView(progress, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(8)
        })
        status = label(restoredStatus ?: "", 15f, color = subColor())
        resultCard.addView(status)
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) }
        }
        fun actionButton(text: String, onClick: () -> Unit): Button = Button(this).apply {
            this.text = text
            textSize = 15f
            setTextColor(textColor())
            background = rounded(if (darkMode) Color.parseColor("#26262B") else Color.parseColor("#EFF4FC"), 22, strokeColor())
            stateListAnimator = null
            isEnabled = restoredLastFile?.let { File(it).exists() } == true
            alpha = if (isEnabled) 1f else 0.45f
            setOnClickListener { onClick() }
        }
        playBtn = actionButton("▶ 播放") { onPlay() }
        actionRow.addView(playBtn, LinearLayout.LayoutParams(0, dp(52), 1f))
        // 重新生成 sits beside the result-card play button (not a
        // floating button): same script/voice/emotion/effect again
        // (酒吧 music re-rolls every take).
        regenBtn = actionButton("↻ 重新生成") {
            if (!generating) onGenerate()
        }
        actionRow.addView(regenBtn, LinearLayout.LayoutParams(0, dp(52), 1f).apply {
            leftMargin = dp(10)
        })
        // 分享 as a text button after 重新生成, same style.
        shareBtn = actionButton("分享") { onSave(shareAfter = true) }
        actionRow.addView(shareBtn, LinearLayout.LayoutParams(0, dp(52), 1f).apply {
            leftMargin = dp(10)
        })
        resultCard.addView(actionRow)
        resultCard.addView(label(
            "长文案会自动按句拆分生成再拼接。保存的音频是 MP3 格式，在「下载/X配音」文件夹。",
            13f, color = subColor()).apply { setPadding(0, dp(14), 0, 0) })
        home.addView(resultCard)

        // ---------------------------------------------------------- 音色页
        val (voicesScrollView, voicesPage) = page()
        voicesScroll = voicesScrollView
        voicesPage.addView(label("音色", 30f, bold = true))
        voicesPage.addView(label("选择生成配音时使用的声音", 13f, color = subColor()).apply {
            setPadding(0, dp(5), 0, dp(14))
        })
        val voiceSearch = EditText(this).apply {
            hint = "搜索音色…"
            isSingleLine = true
            textSize = 15f
            setTextColor(textColor())
            setHintTextColor(subColor())
            background = rounded(innerColor(), 16, strokeColor())
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    filterVoiceCards(s?.toString() ?: "")
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        voicesPage.addView(voiceSearch)
        val voiceStatusLabel = label("", 13f, color = subColor()).apply {
            setPadding(dp(2), dp(10), dp(2), dp(14))
        }
        voiceStatus = voiceStatusLabel
        val addRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        addRow.addView(Button(this).apply {
            text = "🎙 录音克隆"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(onAccentColor())
            background = rounded(accentColor(), 24)
            stateListAnimator = null
            setOnClickListener { showRecordSheet(voiceStatusLabel) }
        }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(10) })
        addRow.addView(Button(this).apply {
            text = "⬆ 上传文件克隆"
            textSize = 15f
            setTextColor(accentColor())
            background = rounded(
                Color.argb(28, Color.red(accentColor()), Color.green(accentColor()),
                    Color.blue(accentColor())), 24, accentColor())
            stateListAnimator = null
            setOnClickListener { pickAudioFile() }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        voicesPage.addView(addRow)
        voicesPage.addView(Button(this).apply {
            text = "⬇ 导入微调音色包"
            textSize = 15f
            setTextColor(accentColor())
            background = rounded(
                Color.argb(28, Color.red(accentColor()),
                    Color.green(accentColor()),
                    Color.blue(accentColor())), 24, accentColor())
            stateListAnimator = null
            setOnClickListener { pickFtPack() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply {
            topMargin = dp(10)
        })
        voicesPage.addView(voiceStatusLabel)
        val cardsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        voiceCardsContainer = cardsContainer
        voicesPage.addView(cardsContainer)
        if (allVoices().isEmpty()) {
            cardsContainer.addView(label(
                "还没有音色。点上面「录音克隆」或「上传文件克隆」，" +
                    "也可以到解析页提取视频声音克隆。",
                15f, color = subColor()).apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(28), dp(12), dp(28))
            })
        }
        allVoices().forEachIndexed { index, voice ->
            val voiceCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(cardColor(), 20, if (index == selectedVoiceIndex) accentColor() else strokeColor())
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                elevation = dp(2).toFloat()
                setOnClickListener { selectVoice(index); toast("已切换音色：${voice.name}") }
                // Long-press a Douyin-extracted voice: open its Douyin.
                isLongClickable = true
                setOnLongClickListener { openVoiceDouyin(voice); true }
            }
            voiceCard.addView(voiceAvatarView(voice), LinearLayout.LayoutParams(dp(40), dp(40)))
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, 0, 0)
            }
            val nameRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            nameRow.addView(label(voice.name, 16f, bold = true))
            // Clone emotion tag by the name (auto-analysed, tap to fix).
            nameRow.addView(label(
                voice.emotion.ifEmpty { "平静" }, 11f,
                color = accentColor()).apply {
                background = rounded(
                    Color.argb(30, Color.red(accentColor()),
                        Color.green(accentColor()), Color.blue(accentColor())),
                    10, accentColor())
                setPadding(dp(8), dp(3), dp(8), dp(3))
                isClickable = true
                isLongClickable = true
                setOnLongClickListener { openVoiceDouyin(voice); true }
                contentDescription = "修改音色情绪"
                setOnClickListener {
                    showEmotionPicker(
                        voice.emotion.ifEmpty { "平静" }) { picked ->
                        try {
                            val arr = org.json.JSONArray(
                                prefs().getString("custom_voices", "[]"))
                            for (i in 0 until arr.length()) {
                                val o = arr.optJSONObject(i) ?: continue
                                if (o.optString("path") == voice.assetPath) {
                                    o.put("emotion", picked)
                                }
                            }
                            prefs().edit()
                                .putString("custom_voices", arr.toString())
                                .apply()
                            toast("「${voice.name}」情绪已改成$picked")
                            recreate()
                        } catch (e: Exception) {
                            toast("修改失败：${e.message}")
                        }
                    }
                }
            }, LinearLayout.LayoutParams(-2, -2).apply {
                leftMargin = dp(8)
            })
            if (voice.isFt || voice.ftMissing) {
                nameRow.addView(label(
                    if (voice.isFt) "微调" else "微调权重未导入", 11f,
                    color = accentColor()).apply {
                    background = rounded(
                        Color.argb(30, Color.red(accentColor()),
                            Color.green(accentColor()),
                            Color.blue(accentColor())),
                        10, accentColor())
                    setPadding(dp(8), dp(3), dp(8), dp(3))
                }, LinearLayout.LayoutParams(-2, -2).apply {
                    leftMargin = dp(8)
                })
            }
            column.addView(nameRow)
            voiceCard.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
            voiceCard.addView(label(if (index == selectedVoiceIndex) "✓" else "", 18f, bold = true, color = accentColor()))
            // 试听: play the stored reference recording.
            voiceCard.addView(label("▶", 16f, bold = true,
                color = accentColor()).apply {
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(6), dp(2), dp(6))
                contentDescription = "试听参考音"
                isLongClickable = true
                setOnLongClickListener { openVoiceDouyin(voice); true }
                setOnClickListener { previewVoice(voice) }
            })
            val isFav = voice.name in favoriteNames()
            voiceCard.addView(label(if (isFav) "★" else "☆", 18f,
                color = if (isFav) Color.parseColor("#FFC24B") else subColor()).apply {
                setPadding(dp(8), dp(6), dp(2), dp(6))
                isLongClickable = true
                setOnLongClickListener { openVoiceDouyin(voice); true }
                setOnClickListener { toggleFavorite(voice) }
            })
            val isPinned = voice.assetPath in pinnedPaths(allVoices())
            voiceCard.addView(PinIconView(this).apply {
                pinned = isPinned
                accent = accentColor()
                outline = subColor()
                isLongClickable = true
                setOnLongClickListener { openVoiceDouyin(voice); true }
                setOnClickListener { togglePinned(voice, this) }
            }, LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                leftMargin = dp(4); rightMargin = dp(0)
            })
            if (voice.assetPath.startsWith("/")) {
                voiceCard.addView(label("✕", 16f, bold = true,
                    color = Color.parseColor("#FF6B6B")).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(6), dp(2), dp(6))
                    contentDescription = "删除音色"
                    isLongClickable = true
                    setOnLongClickListener { openVoiceDouyin(voice); true }
                    setOnClickListener { deleteCustomVoice(voice) }
                })
            }
            voiceCards.add(voiceCard)
            cardsContainer.addView(voiceCard)
        }
        reorderVoiceCards()
        voiceSearchEmpty = label("没有找到匹配的音色", 15f, color = subColor()).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, dp(18), 0, dp(18))
        }
        voicesPage.addView(voiceSearchEmpty)
        voicesPage.addView(label("所有音色都在手机本地离线生成，不上传文案和音频。",
            13f, color = subColor()).apply { setPadding(dp(4), dp(4), dp(4), 0) })


        // ---------------------------------------------------------- 解析页
        val (_, parsePage) = page()
        parsePage.addView(label("去水印", 30f, bold = true))
        parsePage.addView(label("粘贴抖音分享链接，下载无水印视频和语音，还能提取声音克隆", 14f, color = subColor()).apply {
            setPadding(0, dp(5), 0, dp(14))
        })
        // 单视频 / 批量 tabs with accent underline
        var batchMode = false
        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var singleTab: LinearLayout
        lateinit var batchTab: LinearLayout
        lateinit var linkInput: EditText
        fun makeTab(title: String, selected: Boolean, onClick: () -> Unit): LinearLayout {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(8), 0, dp(4))
                setOnClickListener { onClick() }
            }
            col.addView(label(title, 19f, bold = selected,
                color = if (selected) textColor() else subColor()).apply {
                gravity = Gravity.CENTER
            })
            col.addView(View(this).apply {
                background = rounded(if (selected) accentColor() else Color.TRANSPARENT, 3)
            }, LinearLayout.LayoutParams(dp(34), dp(4)).apply { topMargin = dp(8) })
            return col
        }
        fun refreshTabs() {
            tabRow.removeAllViews()
            singleTab = makeTab("单视频解析", !batchMode) {
                batchMode = false; refreshTabs()
                linkInput.hint = "请输入复制的媒体平台分享链接....."
            }
            batchTab = makeTab("批量解析", batchMode) {
                batchMode = true; refreshTabs()
                linkInput.hint = "每行粘贴一个分享链接，可一次解析多个....."
            }
            tabRow.addView(singleTab, LinearLayout.LayoutParams(0, -2, 1f))
            tabRow.addView(batchTab, LinearLayout.LayoutParams(0, -2, 1f))
        }
        refreshTabs()
        parsePage.addView(tabRow)

        // big input card with clear action
        val parseInputCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(cardColor(), 24, strokeColor())
            setPadding(dp(18), dp(16), dp(18), dp(14))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) }
        }
        linkInput = EditText(this).apply {
            hint = "请输入复制的媒体平台分享链接....."
            textSize = 16f
            setTextColor(textColor())
            setHintTextColor(subColor())
            background = null
            minLines = 5
            gravity = Gravity.TOP
        }
        parseInputCard.addView(linkInput, LinearLayout.LayoutParams(-1, -2))
        parseInputCard.addView(label("⌫ 清除内容", 16f).apply {
            setPadding(0, dp(10), 0, 0)
            setOnClickListener { linkInput.setText("") }
        })
        parsePage.addView(parseInputCard)

        val parseStatus = label("解析后可以下载无水印视频、语音，或提取声音做克隆音色。", 13f, color = subColor()).apply {
            setPadding(dp(2), dp(14), dp(2), 0)
        }
        val parseActionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) }
        }
        parseActionRow.addView(Button(this).apply {
            text = "粘贴内容"
            textSize = 18f
            setTextColor(accentColor())
            background = rounded(
                Color.argb(28, Color.red(accentColor()), Color.green(accentColor()),
                    Color.blue(accentColor())), 24, accentColor())
            stateListAnimator = null
            setOnClickListener {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()
                if (clip.isNullOrBlank()) toast("剪贴板是空的")
                else linkInput.setText(clip)
            }
        }, LinearLayout.LayoutParams(0, dp(64), 1f).apply { rightMargin = dp(14) })
        parseActionRow.addView(Button(this).apply {
            text = "✦ 开始解析"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(onAccentColor())
            background = rounded(accentColor(), 24)
            stateListAnimator = null
            setOnClickListener {
                if (batchMode) parseDouyinBatch(linkInput.text.toString(), parseStatus)
                else parseDouyinLink(linkInput.text.toString(), parseStatus)
            }
        }, LinearLayout.LayoutParams(0, dp(64), 1f))
        parsePage.addView(parseActionRow)
        parsePage.addView(parseStatus)

        val douyinCard = card()
        val douyinTitle = label("", 17f, bold = true)
        val douyinMeta = label("", 13f, color = subColor()).apply { setPadding(0, dp(6), 0, 0) }
        douyinCard.addView(douyinTitle)
        douyinCard.addView(douyinMeta)
        fun parseActionBtn(text: String, primary: Boolean, action: () -> Unit): Button =
            Button(this).apply {
                this.text = text
                textSize = 15f
                if (primary) typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (primary) onAccentColor() else textColor())
                background = rounded(
                    if (primary) accentColor()
                    else if (darkMode) Color.parseColor("#232327") else Color.parseColor("#EFF0F4"),
                    24, if (primary) null else strokeColor())
                stateListAnimator = null
                setOnClickListener { action() }
                layoutParams = LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(12) }
            }
        douyinCard.addView(parseActionBtn("下载无水印视频", true) { downloadDouyinVideo(parseStatus) })
        douyinCard.addView(parseActionBtn("下载语音", false) { downloadDouyinAudio(parseStatus) })
        douyinCard.addView(parseActionBtn("提取声音克隆", false) { extractDouyinVoice(parseStatus) })
        douyinCard.visibility = View.GONE
        parsePage.addView(douyinCard)
        parseResultCard = douyinCard
        parseResultTitle = douyinTitle
        parseResultMeta = douyinMeta
        parseLinkInput = linkInput

        // 历史记录
        val historyHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(28) }
        }
        historyHeader.addView(View(this).apply {
            background = rounded(accentColor(), 3)
        }, LinearLayout.LayoutParams(dp(5), dp(22)).apply { rightMargin = dp(10) })
        historyHeader.addView(label("历史记录", 20f, bold = true))
        parsePage.addView(historyHeader)
        val historyBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
        }
        parsePage.addView(historyBox)
        parseHistoryBox = historyBox
        refreshParseHistory()

        // ---------------------------------------------------------- 设置页
        val (_, settingsPage) = page()
        settingsPage.addView(label("设置", 30f, bold = true))
        settingsPage.addView(label("外观、玻璃质感与更新", 14f, color = subColor()).apply {
            setPadding(0, dp(5), 0, dp(18))
        })

        val appearance = card()
        appearance.addView(label("模式", 17f))
        appearance.addView(capsuleToggle("浅色模式", "深色模式", if (darkMode) 1 else 0,
            onSelect = { /* wait for the finger to lift before recreating */ },
            onSettled = { index ->
                val newDark = index == 1
                if (newDark != darkMode) {
                    darkMode = newDark
                    prefs().edit().putBoolean("dark_mode", darkMode).apply()
                    recreate()
                }
            }))
        val themeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(10))
        }
        themeRow.addView(label("主题颜色", 17f), LinearLayout.LayoutParams(0, -2, 1f))
        themeRow.addView(View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accentColor()) }
        }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(10) })
        themeRow.addView(label(themeName(accentColor()) + "  ›", 16f, color = subColor()))
        themeRow.setOnClickListener { showThemePicker() }
        appearance.addView(themeRow)

        val transparencyTitle = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        transparencyTitle.addView(label("透明度", 17f), LinearLayout.LayoutParams(0, -2, 1f))
        val transparencyValue = label("$glassTransparency%", 15f, color = subColor())
        transparencyTitle.addView(transparencyValue)
        appearance.addView(transparencyTitle)
        appearance.addView(label("底部导航栏背景的透明度，拖动实时生效", 13f, color = subColor()).apply {
            setPadding(0, dp(4), 0, dp(6))
        })
        appearance.addView(SeekBar(this).apply {
            max = 95
            progress = glassTransparency.coerceIn(0, 95)
            progressTintList = android.content.res.ColorStateList.valueOf(accentColor())
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    glassTransparency = value
                    transparencyValue.text = "$value%"
                    // Live-update the dock background alpha only; recreating
                    // the whole page on every tick was the drag jank.
                    dockAlphaState.floatValue = alphaFromTransparency(value)
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {
                    prefs().edit().putInt("glass_transparency", glassTransparency).apply()
                }
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        appearance.addView(label("玻璃质感", 17f))
        appearance.addView(capsuleToggle("液态玻璃", "毛玻璃", if (liquidGlass) 0 else 1, { index ->
            liquidGlass = index == 0
            liquidGlassState.value = liquidGlass
            prefs().edit().putBoolean("liquid_glass", liquidGlass).apply()
        }).apply { (layoutParams as LinearLayout.LayoutParams).bottomMargin = 0 })
        settingsPage.addView(appearance)

        val backupCard = card()
        backupCard.addView(label("数据备份与迁移", 17f, bold = true))
        backupCard.addView(settingRow("⬆", "导出音色备份",
            "自加音色、收藏、置顶、保存语速和设置打包成一个文件") {
            exportBackup()
        })
        backupCard.addView(divider())
        backupCard.addView(settingRow("⬇", "从备份文件恢复",
            "合并音色并恢复收藏、置顶、语速和设置") {
            pickBackupFile()
        })
        backupCard.addView(divider())
        backupCard.addView(settingRow("⬇", "导入微调音色包",
            "导入专门微调的音色包（.zip），中文/日语都用微调权重生成") {
            pickFtPack()
        })
        settingsPage.addView(backupCard)

        val updateCard = card()
        updateCard.addView(settingRow("⬇", "检查更新", null, currentVersionName()) {
            checkForUpdates(manual = true)
        })
        updateCard.addView(divider())
        val autoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(13), 0, dp(13))
        }
        autoRow.addView(label("⬇", 18f, color = subColor()).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(dp(38), -2))
        val autoColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        autoColumn.addView(label("自动检测更新", 17f))
        autoColumn.addView(label("启动时检查新版本，关闭后仍可手动检查",
            13f, color = subColor()).apply { setPadding(0, dp(3), dp(10), 0) })
        autoRow.addView(autoColumn, LinearLayout.LayoutParams(0, -2, 1f))
        autoRow.addView(Switch(this).apply {
            isChecked = autoCheckUpdate
            thumbTintList = android.content.res.ColorStateList.valueOf(accentColor())
            trackTintList = android.content.res.ColorStateList.valueOf(
                Color.argb(120, Color.red(accentColor()), Color.green(accentColor()),
                    Color.blue(accentColor())))
            setOnCheckedChangeListener { _, checked ->
                autoCheckUpdate = checked
                prefs().edit().putBoolean("auto_check_update", checked).apply()
            }
        })
        updateCard.addView(autoRow)
        updateCard.addView(divider())
        val mirrorNow = prefs().getString("update_mirror", "") ?: ""
        updateCard.addView(settingRow("⬇", "更新加速镜像",
            "留空则直连；",
            if (mirrorNow.isBlank()) "直连 GitHub" else mirrorNow.removePrefix("https://").trimEnd('/') + " ›") {
            showMirrorSheet()
        })
        settingsPage.addView(updateCard)

        // About: plain text only, not clickable, no card background or border.
        val aboutRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(6), dp(18), dp(6))
            isClickable = false
            isFocusable = false
        }
        val aboutColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        aboutColumn.addView(label("关于 X配音", 15f, color = subColor()))
        aboutColumn.addView(label("ZipVoice + sherpa-onnx · 完全离线生成", 12f, color = subColor()).apply {
            setPadding(0, dp(3), 0, 0)
        })
        aboutRow.addView(aboutColumn, LinearLayout.LayoutParams(0, -2, 1f))
        aboutRow.addView(label(currentVersionName(), 14f, color = subColor()))
        settingsPage.addView(aboutRow)

        // 音色页右下角置顶按钮（悬浮在 Dock 上方，仅音色页显示）
        backToTopBtn = Button(this).apply {
            text = "↑"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(onAccentColor())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(accentColor())
            }
            stateListAnimator = null
            elevation = dp(6).toFloat()
            contentDescription = "回到顶部"
            visibility = View.GONE
            setOnClickListener { voicesScroll?.smoothScrollTo(0, 0) }
        }
        root.addView(backToTopBtn, FrameLayout.LayoutParams(dp(52), dp(52)).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            rightMargin = dp(18)
            bottomMargin = dp(96)
        })

        // 配音页左下角悬浮按钮（Dock 上方）：🎙 生成，生成成功后
        // 变 ▶ 播放（长按下载 MP3）；文案/音色/语速变化后恢复 🎙。
        generateFab = FabIconView(this).apply {
            state = if (fabPlayReady && lastFile?.exists() == true)
                FabIconView.State.PLAY else FabIconView.State.MIC
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(accentColor())
            }
            stateListAnimator = null
            elevation = dp(8).toFloat()
            contentDescription = "生成配音"
            setOnClickListener {
                when {
                    generating && downloadingModel -> {
                        cancelModelDownload = true
                        toast("正在取消模型下载…")
                    }
                    generating -> toast("正在生成，稍等一下")
                    fabPlayReady -> onPlay()
                    else -> onGenerate()
                }
            }
            isLongClickable = true
            setOnLongClickListener {
                if (fabPlayReady && !generating) {
                    onSave(shareAfter = false)
                } else if (!generating) {
                    toast("生成好之后长按这里下载")
                }
                true
            }
        }
        root.addView(generateFab, FrameLayout.LayoutParams(dp(64), dp(64)).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            leftMargin = dp(18)
            bottomMargin = dp(96)
        })

        // ------------------------------------------------------ 液态玻璃 Dock
        // MicMask FloatingBottomBar (Kyant0/AndroidLiquidGlass) hosted in a
        // ComposeView; the View pages are captured as the backdrop layer so
        // the dock refracts real page content scrolling beneath it.
        val pageContainer = root
        val composeRoot = ComposeView(this).apply {
            setContent {
                val surface = ComposeColor(bgColor())
                val backdrop = rememberLayerBackdrop {
                    drawRect(surface, style = Fill)
                    drawContent()
                }
                Box(Modifier.fillMaxSize()) {
                    AndroidView(
                        factory = { pageContainer },
                        modifier = Modifier.fillMaxSize().layerBackdrop(backdrop),
                    )
                    val navData = listOf("⌂" to "配音", "♪" to "音色", "⬇" to "解析", "⚙" to "设置")
                    FloatingBottomBar(
                        modifier = Modifier.align(Alignment.BottomCenter)
                            .navigationBarsPadding().padding(bottom = 12.dp)
                            .clickable(remember { MutableInteractionSource() }, null) {},
                        selectedIndex = { navState.intValue },
                        onSelected = { i -> if (i != currentPage) showPage(i) },
                        backdrop = backdrop,
                        tabsCount = navData.size,
                        isDarkTheme = darkMode,
                        accent = ComposeColor(accentColor()),
                        surfaceContainer = ComposeColor(cardColor()),
                        isBlurEnabled = liquidGlassState.value,
                        containerAlpha = dockAlphaState.floatValue,
                        isGaussianBlurEnabled = true,
                    ) {
                        navData.forEachIndexed { i, (icon, title) ->
                            FloatingBottomBarItem(
                                onClick = { showPage(i) },
                                modifier = Modifier.sizeIn(minWidth = 72.dp),
                            ) {
                                BasicText(
                                    icon,
                                    style = TextStyle(
                                        color = ComposeColor(textColor()),
                                        fontSize = 19.sp,
                                    ),
                                )
                                BasicText(
                                    title,
                                    style = TextStyle(
                                        color = ComposeColor(textColor()),
                                        fontSize = 11.sp,
                                        lineHeight = 14.sp,
                                    ),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }
        setContentView(composeRoot)
        showPage(currentPage)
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
        if (checkingUpdate || downloadingUpdate || updateBusy) {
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
                // API first; on failure (e.g. GitHub API rate limit,
                // which otherwise reads as 检测更新失败 even when the
                // app is current) fall back to the releases/latest
                // redirect, which is not API-rate-limited.
                val latest = try {
                    fetchLatestRelease()
                } catch (apiError: Exception) {
                    fetchLatestReleaseFallback() ?: throw apiError
                }
                runOnUiThread {
                    when {
                        // No usable release info (draft/prerelease/no APK
                        // asset/bad tag): that's a failed check, not
                        // "already latest". Network errors land in catch.
                        latest == null -> if (manual) {
                            toast("检测更新失败：没拿到最新版本信息")
                        }
                        compareVersions(latest.version, currentVersionName()) > 0 -> {
                            // Manual check shows the dialog even for an
                            // ignored version; auto check stays silent.
                            if (manual ||
                                prefs().getString("ignored_version", null) != latest.version) {
                                showUpdateDialog(latest)
                            }
                        }
                        // tag <= current: genuinely up to date.
                        manual -> toast("当前已是最新版本")
                    }
                }
            } catch (e: Exception) {
                if (manual) toast("检查更新失败：${e.message ?: "网络不可用"}")
            } finally {
                checkingUpdate = false
                runOnUiThread {
                    checkUpdateBtn.isEnabled = true
                    checkUpdateBtn.text = currentVersionName()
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
            val version = extractVersion(tag) ?: return null
            val assets = json.optJSONArray("assets") ?: return null
            var best: JSONObject? = null
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                // Three packages: mini -> -mini APK, lite -> -lite,
                // full -> plain; never cross over.
                val isMiniAsset = name.contains("-mini", ignoreCase = true)
                val isLiteAsset = name.contains("-lite", ignoreCase = true)
                if (isMiniAsset != BuildConfig.MINI) continue
                if (isLiteAsset != (BuildConfig.LITE && !BuildConfig.MINI)) continue
                if (best == null || name.startsWith("BodleVoice", ignoreCase = true)) best = asset
            }
            val asset = best ?: return null
            val digest = asset.optString("digest").trim()
            return UpdateInfo(
                version = version,
                title = json.optString("name").ifBlank { "X配音 v$version" },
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

    /**
     * Fallback latest-release lookup via the github.com
     * /releases/latest redirect (Location: .../releases/tag/vX.Y.Z).
     * Asset name/URL follow the project's fixed naming; size/SHA are
     * unknown here, so download verification relies on the API path
     * when available.
     */
    private fun fetchLatestReleaseFallback(): UpdateInfo? {
        val conn = (URL(
            "https://github.com/510790312-qq/bodle-voice/releases/latest")
            .openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "BodleVoice/${currentVersionName()}")
        }
        try {
            val location = conn.getHeaderField("Location") ?: return null
            val tag = location.substringAfterLast("/tag/").trim()
            if (tag == location) return null
            val version = extractVersion(tag) ?: return null
            val apkName = when {
                BuildConfig.MINI -> "BodleVoice-v$version-mini.apk"
                BuildConfig.LITE -> "BodleVoice-v$version-lite.apk"
                else -> "BodleVoice-v$version.apk"
            }
            return UpdateInfo(
                version = version,
                title = "X配音 v$version",
                notes = "",
                apkName = apkName,
                downloadUrl = "https://github.com/510790312-qq/bodle-voice" +
                    "/releases/download/$tag/$apkName",
                sizeBytes = -1L,
                sha256 = null,
            )
        } catch (e: Exception) {
            return null
        } finally {
            conn.disconnect()
        }
    }

    /** Tags look like x-v1.1.2 (new package) or v1.3.15 (old). */
    private fun extractVersion(tag: String): String? =
        Regex("""\d+\.\d+\.\d+""").find(tag)?.value

    private fun compareVersions(a: String, b: String): Int {
        fun parts(v: String) = (extractVersion(v) ?: v.substringBefore('-')).split('.')
            .map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val diff = (pa.getOrElse(i) { 0 }) - (pb.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }

    private class UpdateSheet(
        val dialog: android.app.Dialog,
        val progressBar: ProgressBar,
        val progressText: TextView,
        val updateBtn: Button,
        val laterBtn: Button,
        val ignoreBtn: TextView,
    )

    private fun showUpdateDialog(update: UpdateInfo) {
        if (isFinishing || isDestroyed) return
        createUpdateSheet(update).dialog.show()
    }

    private fun createUpdateSheet(update: UpdateInfo): UpdateSheet {
        val green = accentColor()
        val sheetBg = if (darkMode) Color.parseColor("#101013") else Color.WHITE
        val notes = update.notes
            .replace(Regex("(?m)^#{1,6}\\s*"), "")
            .lines()
            .filter { it.isNotBlank() }
            .joinToString("\n")
            .trim()
            .take(1200)
        val sizeText = if (update.sizeBytes > 0) {
            "安装包 %.1f MB".format(update.sizeBytes / 1024.0 / 1024.0)
        } else "安装包大小未知"

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(sheetBg, 28, strokeColor())
            setPadding(dp(24), dp(24), dp(24), dp(20))
        }
        // download icon in a green ring
        content.addView(label("⬇", 24f, bold = true, color = green).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(36, Color.red(green), Color.green(green), Color.blue(green)))
                setStroke(dp(2), green)
            }
        }, LinearLayout.LayoutParams(dp(58), dp(58)))
        content.addView(label("发现新版本 ${update.version}", 24f, bold = true).apply {
            setPadding(0, dp(18), 0, 0)
        })
        content.addView(label(
            "当前 ${currentVersionName()} · $sizeText · 直连 GitHub（SHA-256 校验）",
            14f, color = subColor()).apply { setPadding(0, dp(8), 0, 0) })

        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(green)
            progressBackgroundTintList =
                android.content.res.ColorStateList.valueOf(Color.parseColor("#333338"))
            layoutParams = LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(18) }
        }
        content.addView(progressBar)
        val progressText = label("正在下载 0%", 14f, color = subColor()).apply {
            visibility = View.GONE
            setPadding(0, dp(10), 0, 0)
        }
        content.addView(progressText)

        content.addView(label("更新内容", 16f, bold = true).apply {
            setPadding(0, dp(20), 0, dp(10))
        })
        val notesScroll = ScrollView(this).apply {
            addView(label(notes.ifBlank { update.title }, 15f, color = textColor()).apply {
                setLineSpacing(dp(4).toFloat(), 1f)
            })
            layoutParams = LinearLayout.LayoutParams(-1, dp(240))
        }
        content.addView(notesScroll)

        lateinit var sheet: UpdateSheet
        val updateBtn = Button(this).apply {
            text = "更新"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#141414"))
            background = rounded(green, 28)
            stateListAnimator = null
            setOnClickListener { startUpdateDownload(update, sheet) }
        }
        content.addView(updateBtn, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(18) })
        val laterBtn = Button(this).apply {
            text = "稍后"
            textSize = 16f
            setTextColor(textColor())
            background = rounded(
                if (darkMode) Color.parseColor("#232327") else Color.parseColor("#EFF0F4"),
                28, strokeColor())
            stateListAnimator = null
            setOnClickListener { sheet.dialog.dismiss() }
        }
        content.addView(laterBtn, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(12) })
        val ignoreBtn = label("忽略此版本", 15f, bold = true, color = green).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(4))
            setOnClickListener {
                prefs().edit().putString("ignored_version", update.version).apply()
                sheet.dialog.dismiss()
                toast("已忽略版本 ${update.version}")
            }
        }
        content.addView(ignoreBtn)

        val dialog = android.app.Dialog(this).apply {
            setContentView(content)
            window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                setLayout(
                    (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                )
                attributes = attributes.apply { y = dp(18) }
                setDimAmount(0.72f)
            }
        }
        sheet = UpdateSheet(dialog, progressBar, progressText, updateBtn, laterBtn, ignoreBtn)
        return sheet
    }

    private fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()

    private fun startUpdateDownload(update: UpdateInfo, sheet: UpdateSheet? = null) {
        if (downloadingUpdate || updateBusy) {
            toast("正在下载更新，请稍等")
            return
        }
        if (!canInstallPackages()) {
            pendingUpdate = update
            waitingInstallPermission = true
            AlertDialog.Builder(this)
                .setTitle("需要允许安装更新")
                .setMessage("请在系统设置里允许「X配音」安装未知应用，返回后会自动继续下载更新。")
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
                .setOnCancelListener {
                    pendingUpdate = null
                    waitingInstallPermission = false
                }
                .show()
            return
        }

        downloadingUpdate = true
        updateBusy = true
        cancelUpdateDownload = false
        val activeSheet = sheet ?: createUpdateSheet(update).also { it.dialog.show() }
        activeSheet.dialog.setCancelable(false)
        activeSheet.progressBar.visibility = View.VISIBLE
        activeSheet.progressBar.progress = 0
        activeSheet.progressText.visibility = View.VISIBLE
        activeSheet.progressText.text = "正在下载 0%"
        activeSheet.laterBtn.visibility = View.GONE
        activeSheet.ignoreBtn.visibility = View.GONE
        // The update button becomes the cancel button while downloading
        // (a slow-drip mirror could otherwise only be stopped by
        // killing the app).
        activeSheet.updateBtn.isEnabled = true
        activeSheet.updateBtn.text = "取消下载"
        activeSheet.updateBtn.setOnClickListener {
            cancelUpdateDownload = true
            activeSheet.updateBtn.isEnabled = false
            activeSheet.updateBtn.text = "正在取消…"
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        updateExecutor.execute {
            try {
                val apk = downloadUpdateApk(update) { downloaded, total, speedBps ->
                    runOnUiThread {
                        val speedText = "%.1f MB/s".format(speedBps / 1024.0 / 1024.0)
                        if (total > 0) {
                            val percent = (downloaded * 100 / total).toInt().coerceIn(0, 100)
                            activeSheet.progressBar.progress = percent
                            activeSheet.progressText.text =
                                "正在下载 $percent% · $speedText"
                        } else {
                            activeSheet.progressText.text =
                                "正在下载 %.1f MB · $speedText".format(
                                    downloaded / 1024.0 / 1024.0)
                        }
                    }
                }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        activeSheet.dialog.dismiss()
                        installApk(apk)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    activeSheet.dialog.setCancelable(true)
                    activeSheet.progressBar.visibility = View.GONE
                    activeSheet.progressText.visibility = View.GONE
                    activeSheet.laterBtn.visibility = View.VISIBLE
                    activeSheet.ignoreBtn.visibility = View.VISIBLE
                    activeSheet.updateBtn.isEnabled = true
                    activeSheet.updateBtn.text = "更新"
                    activeSheet.updateBtn.setOnClickListener {
                        startUpdateDownload(update, activeSheet)
                    }
                    if (!cancelUpdateDownload) {
                        toast("更新下载失败：${e.message ?: "网络不可用"}，可重试")
                    } else {
                        toast("已取消更新下载")
                    }
                }
            } finally {
                downloadingUpdate = false
                updateBusy = false
                runOnUiThread { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }
        }
    }


    private fun showMirrorSheet() {
        val green = accentColor()
        val sheetBg = if (darkMode) Color.parseColor("#101013") else Color.WHITE
        val input = EditText(this).apply {
            setText(prefs().getString("update_mirror", "") ?: "")
            hint = "https://gh-proxy.com/（留空直连）"
            setSingleLine(true)
            textSize = 15f
            setTextColor(textColor())
            setHintTextColor(subColor())
            background = rounded(innerColor(), 28, strokeColor())
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(sheetBg, 28, strokeColor())
            setPadding(dp(24), dp(24), dp(24), dp(20))
        }
        content.addView(label("更新加速镜像", 24f, bold = true))
        content.addView(label("留空则直连 GitHub；通过镜像下载安装包时会强制校验官方 SHA-256 与系统签名。",
            14f, color = subColor()).apply { setPadding(0, dp(8), 0, dp(16)) })
        content.addView(input, LinearLayout.LayoutParams(-1, -2))
        val presets = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        listOf("直连" to "", "gh-proxy.com" to "https://gh-proxy.com/",
            "ghfast.top" to "https://ghfast.top/").forEach { (name, value) ->
            presets.addView(Button(this).apply {
                text = name
                textSize = 14f
                setTextColor(textColor())
                background = rounded(innerColor(), 28, strokeColor())
                stateListAnimator = null
                setOnClickListener { input.setText(value) }
            }, LinearLayout.LayoutParams(-2, dp(44)).apply { rightMargin = dp(10) })
        }
        content.addView(presets)
        lateinit var dialog: android.app.Dialog
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(20), 0, 0)
        }
        buttons.addView(Button(this).apply {
            text = "保存"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(onAccentColor())
            background = rounded(green, 28)
            stateListAnimator = null
            setOnClickListener {
                var v = input.text.toString().trim()
                if (v.isNotEmpty() && !v.endsWith("/")) v += "/"
                prefs().edit().putString("update_mirror", v).apply()
                dialog.dismiss()
                toast(if (v.isEmpty()) "已改为直连 GitHub" else "镜像已保存：$v")
                recreate()
            }
        }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(10) })
        buttons.addView(Button(this).apply {
            text = "取消"
            textSize = 16f
            setTextColor(textColor())
            background = rounded(
                if (darkMode) Color.parseColor("#232327") else Color.parseColor("#EFF0F4"),
                28, strokeColor())
            stateListAnimator = null
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(0, dp(56), 1f))
        content.addView(buttons)
        dialog = android.app.Dialog(this).apply {
            setContentView(content)
            window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                setLayout(
                    (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                )
                attributes = attributes.apply { y = dp(18) }
                setDimAmount(0.72f)
            }
        }
        dialog.show()
    }

    private fun downloadUpdateApk(
        update: UpdateInfo,
        onProgress: (downloaded: Long, total: Long, speedBps: Double) -> Unit,
    ): File {
        val dir = File(getExternalFilesDir(null), "updates").apply { mkdirs() }
        val safeName = update.apkName.substringAfterLast('/').ifBlank { "BodleVoice-update.apk" }
        val dest = File(dir, safeName)
        val part = File(dir, "$safeName.part")
        if (part.exists()) part.delete()

        val mirror = prefs().getString("update_mirror", "") ?: ""
        val effectiveUrl = if (mirror.isBlank()) update.downloadUrl else mirror + update.downloadUrl
        try {
            val downloaded = downloadFileMultiThread(
                effectiveUrl, part, update.sizeBytes,
                isCancelled = { cancelUpdateDownload },
                onProgress = onProgress)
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
        }
    }

    private fun downloadFileMultiThread(
        url: String, dest: File, expectedSize: Long,
        isCancelled: () -> Boolean = { false },
        onProgress: (done: Long, total: Long, speedBps: Double) -> Unit,
    ): Long = Downloader.download(
        url, dest, expectedSize, isCancelled,
        userAgent = "BodleVoice/${currentVersionName()}",
        onProgress = onProgress)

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

    private fun bundledModel(): Boolean = try {
        assets.open("model/decoder.int8.onnx").use { true }
    } catch (e: Exception) { false }

    private fun modelDir(): File = File(filesDir, "model")

    private fun downloadedModelReady(): Boolean =
        MODEL_FILES.all { (name, size, _) ->
            File(modelDir(), name).let { it.exists() && it.length() == size }
        }

    /**
     * Lite package: download the model once (~176MB) into
     * filesDir/model, via the update mirror when set, SHA-256
     * verified per file. Full package has it in assets: no-op.
     * Runs on the generation thread; progress goes to the status.
     */
    /**
     * Mini package: download + load the native engine libraries
     * once (~28MB) before any sherpa-onnx class is touched.
     * No-op for full/lite (libraries bundled in the APK).
     * Reuses the model-download cancel flag/button.
     */
    private fun ensureEngineLibs() {
        if (!BuildConfig.MINI) return
        val mirror = prefs().getString("update_mirror", "")?.trim() ?: ""
        downloadingModel = true
        try {
            EngineLibs.ensure(this, mirror,
                download = { url, dest, size, onProgress ->
                    downloadFileMultiThread(
                        url, dest, size,
                        isCancelled = { cancelModelDownload },
                        onProgress = onProgress)
                },
                onStatus = { setStatus(it) })
        } catch (e: Exception) {
            if (cancelModelDownload) {
                throw IllegalStateException("已取消语音引擎下载")
            }
            throw e
        } finally {
            downloadingModel = false
        }
    }

    private fun ensureModelDownloaded() {
        if (bundledModel()) return
        if (downloadedModelReady()) {
            // Size alone is not proof (same-size corruption would make
            // every generation fail with no in-app recovery): verify
            // SHA once per process, delete bad files, re-download.
            if (modelVerified) return
            var allOk = true
            for ((name, _, sha) in MODEL_FILES) {
                val f = File(modelDir(), name)
                if (sha256(f) != sha) { f.delete(); allOk = false }
            }
            if (allOk) { modelVerified = true; return }
        }
        val dir = modelDir().apply { mkdirs() }
        val mirror = prefs().getString("update_mirror", "")?.trim() ?: ""
        val total = MODEL_FILES.sumOf { it.second }
        var done = MODEL_FILES.sumOf { (name, size, _) ->
            val f = File(dir, name)
            if (f.exists() && f.length() == size) size else 0L
        }
        setStatus("首次使用需下载模型（约 ${total / 1024 / 1024}MB），" +
            "下载后离线可用…")
        for ((name, size, sha) in MODEL_FILES) {
            val dest = File(dir, name)
            if (dest.exists() && dest.length() == size &&
                sha256(dest) == sha) continue
            if (dest.exists()) dest.delete()
            val url = MODEL_BASE_URL + name
            val effective = if (mirror.isBlank()) url else mirror + url
            val part = File(dir, "$name.part")
            if (part.exists()) part.delete()
            val baseDone = done
            downloadingModel = true
            try {
                fun fetch(fetchUrl: String) {
                    if (part.exists()) part.delete()
                    downloadFileMultiThread(
                        fetchUrl, part, size,
                        isCancelled = { cancelModelDownload },
                    ) { d, _, speedBps ->
                        val pct = ((baseDone + d) * 100 / total).toInt()
                            .coerceIn(0, 100)
                        setStatus("正在下载模型 $pct% · " +
                            "%.1f MB/s（约 ${total / 1024 / 1024}MB，只下一次）…"
                                .format(speedBps / 1024.0 / 1024.0))
                    }
                }
                if (mirror.isBlank()) {
                    fetch(url)
                } else {
                    try {
                        fetch(effective)
                    } catch (e: Exception) {
                        if (cancelModelDownload) throw e
                        // Dead mirror must not brick first use.
                        setStatus("镜像下载失败，改直连下载模型…")
                        fetch(url)
                    }
                }
            } catch (e: Exception) {
                part.delete()
                if (cancelModelDownload) {
                    throw IllegalStateException("已取消模型下载")
                }
                throw IllegalStateException(
                    "模型下载失败：${e.message}，检查网络后重试")
            } finally {
                downloadingModel = false
            }
            done = baseDone + size
            if (part.length() != size || sha256(part) != sha) {
                part.delete()
                throw IllegalStateException(
                    "模型文件校验失败，已删除，请重新生成重试")
            }
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true); part.delete()
            }
        }
        modelVerified = true
        setStatus("模型下载好了，正在加载…")
    }

    /** GPT-SoVITS model pack (~462MB, ja-model-v3) on first 高质量 use. */
    private fun ensureJaModel(): File {
        val mirror = prefs().getString("update_mirror", "")?.trim() ?: ""
        downloadingModel = true
        try {
            return JaModel.ensure(this, mirror,
                isCancelled = { cancelModelDownload },
                download = { url, dest, size, onProgress ->
                    downloadFileMultiThread(
                        url, dest, size,
                        isCancelled = { cancelModelDownload },
                        onProgress = onProgress)
                },
                onStatus = { setStatus(it) })
        } finally {
            downloadingModel = false
        }
    }

    private fun ensureEngine(): OfflineTts {
        tts?.let { return it }
        setStatus("正在加载模型…（第一次可能要十几秒）")
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val engine = if (bundledModel()) {
            val zipvoice = OfflineTtsZipVoiceModelConfig(
                tokens = "model/tokens.txt",
                encoder = "model/encoder.int8.onnx",
                decoder = "model/decoder.int8.onnx",
                vocoder = "model/vocoder.onnx",
                lexicon = "model/lexicon.txt",
            )
            OfflineTts(assets, OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    zipvoice = zipvoice,
                    numThreads = threads,
                    provider = "cpu",
                ),
                maxNumSentences = 1,
            ))
        } else {
            // Lite: model in filesDir/model; tokens/lexicon still ship
            // in assets, copy them next to the model and load by path.
            val dir = modelDir().apply { mkdirs() }
            for (name in listOf("tokens.txt", "lexicon.txt")) {
                val dest = File(dir, name)
                val assetSize = try {
                    assets.openFd("model/$name").use { it.length }
                } catch (e: Exception) { -1L }
                if (!dest.exists() ||
                    (assetSize > 0 && dest.length() != assetSize)) {
                    assets.open("model/$name").use { input ->
                        dest.outputStream().use { input.copyTo(it) }
                    }
                }
            }
            val zipvoice = OfflineTtsZipVoiceModelConfig(
                tokens = File(dir, "tokens.txt").absolutePath,
                encoder = File(dir, "encoder.int8.onnx").absolutePath,
                decoder = File(dir, "decoder.int8.onnx").absolutePath,
                vocoder = File(dir, "vocoder.onnx").absolutePath,
                lexicon = File(dir, "lexicon.txt").absolutePath,
            )
            OfflineTts(null, OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    zipvoice = zipvoice,
                    numThreads = threads,
                    provider = "cpu",
                ),
                maxNumSentences = 1,
            ))
        }
        tts = engine
        return engine
    }

    /** Reads a bundled reference WAV (mono PCM16) into floats in [-1, 1]. */
    private fun readReferenceWav(path: String): FloatArray =
        referenceCache.getOrPut(path) { parseWav(path) }

    private fun parseWav(path: String): FloatArray {
        val bytes = if (path.startsWith("/")) File(path).readBytes()
            else assets.open(path).use { it.readBytes() }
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

    /**
     * Make script text speakable by ZipVoice: English words resolve
     * through the lexicon's English IPA entries (added v1.3.15;
     * without them English collapsed to noise), but digits/symbols
     * have no pronunciation, so expand them. Digit runs read as
     * Chinese digits inside Chinese text, English number words in
     * English text.
     */

    /** True when the text contains hiragana/katakana. */
    private fun hasKana(text: String): Boolean =
        text.any { it in '\u3040'..'\u30ff' }

    /**
     * Japanese -> space-separated kana for the lexicon kana->IPA
     * entries (romaji syllables read as English words, garbled). Common kanji words map to kana first;
     * remaining kanji in a kana sentence are left for the Chinese
     * reading (approximate). Text without kana is returned as-is,
     * so pure-Chinese/English scripts are untouched. Kanji-only
     * Japanese cannot be told apart from Chinese and reads as
     * Chinese — include kana for Japanese generation.
     */
    private fun japaneseToRomaji(text: String): String {
        if (!hasKana(text)) return text
        var t = text
        // Common kanji words -> kana (longest first).
        val words = listOf(
            "ありがとう" to "ありがとう", "日本語" to "にほんご",
            "こんにちは" to "こんにちわ", "こんばんは" to "こんばんわ",
            "おはよう" to "おはよう", "さようなら" to "さようなら",
            "すみません" to "すみません", "お願い" to "おねがい",
            "今日" to "きょう", "明日" to "あした", "昨日" to "きのう",
            "今年" to "ことし", "来年" to "らいねん", "去年" to "きょねん",
            "日本" to "にほん", "東京" to "とうきょう", "大阪" to "おおさか",
            "京都" to "きょうと", "先生" to "せんせい", "学生" to "がくせい",
            "学校" to "がっこう", "電車" to "でんしゃ", "天気" to "てんき",
            "友達" to "ともだち", "家族" to "かぞく", "仕事" to "しごと",
            "会社" to "かいしゃ", "時間" to "じかん", "午前" to "ごぜん",
            "午後" to "ごご", "朝" to "あさ", "夜" to "よる", "晩" to "ばん",
            "昼" to "ひる", "今" to "いま", "何" to "なに", "誰" to "だれ",
            "私" to "わたし", "僕" to "ぼく", "俺" to "おれ",
            "君" to "きみ", "彼" to "かれ", "彼女" to "かのじょ",
            "人" to "ひと", "男" to "おとこ", "女" to "おんな",
            "子供" to "こども", "大人" to "おとな", "家" to "いえ",
            "店" to "みせ", "駅" to "えき", "道" to "みち",
            "山" to "やま", "川" to "かわ", "海" to "うみ",
            "空" to "そら", "雨" to "あめ", "雪" to "ゆき",
            "花" to "はな", "桜" to "さくら", "猫" to "ねこ",
            "犬" to "いぬ", "鳥" to "とり", "魚" to "さかな",
            "水" to "みず", "お茶" to "おちゃ", "酒" to "さけ",
            "ご飯" to "ごはん", "本" to "ほん", "歌" to "うた",
            "映画" to "えいが", "音楽" to "おんがく", "写真" to "しゃしん",
            "言葉" to "ことば", "声" to "こえ", "心" to "こころ",
            "夢" to "ゆめ", "愛" to "あい", "恋" to "こい",
            "好き" to "すき", "大好き" to "だいすき", "元気" to "げんき",
            "大丈夫" to "だいじょうぶ", "本当" to "ほんとう",
            "一番" to "いちばん", "一緒" to "いっしょ",
            "全部" to "ぜんぶ", "少し" to "すこし", "沢山" to "たくさん",
            "早い" to "はやい", "遅い" to "おそい", "大きい" to "おおきい",
            "小さい" to "ちいさい", "新しい" to "あたらしい",
            "古い" to "ふるい", "暑い" to "あつい", "寒い" to "さむい",
            "忙しい" to "いそがしい", "楽しい" to "たのしい",
            "嬉しい" to "うれしい", "悲しい" to "かなしい",
            "美味しい" to "おいしい", "可愛い" to "かわいい",
            "綺麗" to "きれい", "有名" to "ゆうめい",
            "行く" to "いく", "来る" to "くる", "帰る" to "かえる",
            "見る" to "みる", "聞く" to "きく", "話す" to "はなす",
            "言う" to "いう", "思う" to "おもう", "知る" to "しる",
            "会う" to "あう", "買う" to "かう", "食べる" to "たべる",
            "飲む" to "のむ", "寝る" to "ねる", "起きる" to "おきる",
            "働く" to "はたらく", "遊ぶ" to "あそぶ", "笑う" to "わらう",
            "泣く" to "なく", "歌う" to "うたう", "踊る" to "おどる",
            "走る" to "はしる", "歩く" to "あるく", "止まる" to "とまる",
            "始まる" to "はじまる", "終わる" to "おわる",
            "頑張る" to "がんばる", "頑張って" to "がんばって",
            "値段" to "ねだん", "自分" to "じぶん",
            "今月" to "こんげつ", "先月" to "せんげつ",
            "来月" to "らいげつ", "毎月" to "まいげつ",
            "毎日" to "まいにち", "毎年" to "まいねん",
            "半分" to "はんぶん", "週間" to "しゅうかん",
            "静か" to "しずか", "来ます" to "きます",
            "来ました" to "きました", "来ません" to "きません",
            "来ない" to "こない", "来て" to "きて",
            "見ます" to "みます", "見ました" to "みました",
            "見て" to "みて", "知らない" to "しらない",
            "知って" to "しって",
        ).sortedByDescending { it.first.length }
        for ((kanji, kana) in words) t = t.replace(kanji, kana)
        // Numbers in a Japanese run read in Japanese, counter
        // included (100円 -> ひゃくえん, 21日 -> にじゅういちにち);
        // must run before the single-kanji map below, which would
        // read 日 as ひ / 月 as つき.
        t = JaG2p.expandNumbers(t)
        // Single-kanji readings for SenseVoice transcripts (俺/鑑賞/
        // 大性...). Approximate on/kun choice; unmapped kanji are
        // left and read as Chinese, which mismatches the reference.
        val singleKanji = mapOf(
            "俺" to "おれ", "私" to "わたし", "僕" to "ぼく", "君" to "きみ",
            "彼" to "かれ", "彼女" to "かのじょ", "誰" to "だれ", "何" to "なに",
            "鑑" to "かん", "賞" to "しょう", "感" to "かん", "傷" to "しょう",
            "大" to "だい", "性" to "せい", "好" to "す", "見" to "み",
            "手" to "て", "今" to "いま", "日" to "ひ", "月" to "つき",
            "年" to "とし", "時" to "とき", "間" to "あいだ", "分" to "ふん",
            "秒" to "びょう", "朝" to "あさ", "昼" to "ひる", "夜" to "よる",
            "晩" to "ばん", "先" to "さき", "生" to "せい", "学" to "がく",
            "校" to "こう", "電" to "でん", "車" to "しゃ", "天" to "てん",
            "気" to "き", "友" to "とも", "達" to "だち", "家" to "いえ",
            "族" to "ぞく", "仕" to "し", "事" to "ごと", "会" to "かい",
            "社" to "しゃ", "店" to "みせ", "駅" to "えき", "道" to "みち",
            "山" to "やま", "川" to "かわ", "海" to "うみ", "空" to "そら",
            "雨" to "あめ", "雪" to "ゆき", "花" to "はな", "桜" to "さくら",
            "猫" to "ねこ", "犬" to "いぬ", "鳥" to "とり", "魚" to "さかな",
            "水" to "みず", "茶" to "ちゃ", "酒" to "さけ", "飯" to "はん",
            "本" to "ほん", "歌" to "うた", "映" to "えい", "画" to "が",
            "音" to "おん", "楽" to "がく", "写" to "しゃ", "真" to "しん",
            "言" to "こと", "葉" to "ば", "声" to "こえ", "心" to "こころ",
            "夢" to "ゆめ", "愛" to "あい", "恋" to "こい", "元" to "げん",
            "丈" to "じょう", "夫" to "ぶ", "当" to "とう", "番" to "ばん",
            "緒" to "しょ", "全" to "ぜん", "部" to "ぶ", "少" to "すこ",
            "沢" to "たく", "早" to "はや", "遅" to "おそ", "小" to "ちい",
            "新" to "あたら", "古" to "ふる", "暑" to "あつ", "寒" to "さむ",
            "忙" to "いそが", "嬉" to "うれ", "悲" to "かな", "美" to "おい",
            "味" to "み", "可" to "か", "綺" to "き", "麗" to "れい",
            "有" to "ゆう", "名" to "めい", "行" to "い", "来" to "く",
            "帰" to "かえ", "聞" to "き", "話" to "はな", "言" to "い",
            "思" to "おも", "知" to "し", "買" to "か", "食" to "た",
            "飲" to "の", "寝" to "ね", "起" to "お", "働" to "はたら",
            "遊" to "あそ", "笑" to "わら", "泣" to "な", "踊" to "おど",
            "走" to "はし", "歩" to "ある", "止" to "と", "始" to "はじ",
            "終" to "お", "頑" to "がん", "張" to "ば", "男" to "おとこ",
            "女" to "おんな", "子" to "こ", "供" to "ども", "人" to "ひと",
            "東" to "とう", "京" to "きょう", "大" to "おお", "阪" to "さか",
            "都" to "と", "午" to "ご", "前" to "ぜん", "後" to "ご",
            "昨" to "きのう", "明" to "あした", "来" to "らい", "去" to "きょ",
            "谷" to "たに", "洋" to "よう", "部" to "ぶ", "月" to "がつ",
            "対" to "たい", "戦" to "せん", "長" to "ちょう", "押" to "お",
            "死" to "し", "夏" to "なつ", "光" to "ひかり", "闇" to "やみ",
            "怖" to "こわ", "痛" to "いた", "強" to "つよ", "弱" to "よわ",
            "近" to "ちか", "遠" to "とお", "高" to "たか", "安" to "やす",
            "低" to "ひく", "広" to "ひろ", "狭" to "せま", "明" to "あか",
            "暗" to "くら", "重" to "おも", "軽" to "かる", "多" to "おお",
            "同" to "おな", "違" to "ちが", "正" to "ただ", "悪" to "わる",
            "良" to "よ", "真" to "ま", "嘘" to "うそ", "神" to "かみ",
            "悪" to "あく", "魔" to "ま", "王" to "おう", "姫" to "ひめ",
            "様" to "さま", "殿" to "どの", "君" to "くん", "氏" to "し",
            "疲" to "つか", "欲" to "ほ", "値" to "ね", "段" to "だん",
            "円" to "えん", "個" to "こ", "枚" to "まい",
            "台" to "だい", "歳" to "さい", "才" to "さい",
            "回" to "かい", "階" to "かい", "匹" to "ひき",
            "杯" to "はい", "頭" to "とう", "羽" to "わ",
            "冊" to "さつ", "着" to "ちゃく", "足" to "そく",
            "泊" to "はく", "度" to "ど", "番" to "ばん",
            "号" to "ごう", "割" to "わり",
        )
        t = t.map { c -> singleKanji[c.toString()] ?: c.toString() }
            .joinToString("")
        // Katakana -> hiragana for one table.
        t = t.map { c ->
            if (c in '\u30a1'..'\u30f6') (c.code - 0x60).toChar() else c
        }.joinToString("")
        // Feed space-separated kana: the lexicon carries kana->IPA
        // entries (scripts/make-ja-lexicon.py). Romaji syllables
        // pronounced as English words (hi=hai, te=ti) and garbled
        // Japanese — measured 2026-12-21, kana IPA back-transcribes
        // recognisably better. Digraphs stay one token (きょ).
        val digraphs = setOf(
            "きゃ", "きゅ", "きょ", "しゃ", "しゅ", "しょ",
            "ちゃ", "ちゅ", "ちょ", "にゃ", "にゅ", "にょ",
            "ひゃ", "ひゅ", "ひょ", "みゃ", "みゅ", "みょ",
            "りゃ", "りゅ", "りょ", "ぎゃ", "ぎゅ", "ぎょ",
            "じゃ", "じゅ", "じょ", "びゃ", "びゅ", "びょ",
            "ぴゃ", "ぴゅ", "ぴょ",
        )
        val out = StringBuilder()
        var i = 0
        var lastKana = ""
        while (i < t.length) {
            val two = if (i + 1 < t.length) t.substring(i, i + 2) else ""
            val one = t.substring(i, i + 1)
            when {
                two in digraphs -> {
                    out.append(' ').append(two).append(' ')
                    lastKana = two; i += 2
                }
                one == "っ" -> {
                    out.append(" っ "); lastKana = one; i++
                }
                one == "ー" -> {
                    if (lastKana.isNotEmpty()) {
                        out.append(' ').append(lastKana).append(' ')
                    }
                    i++
                }
                one[0] in '\u3040'..'\u30ff' -> {
                    out.append(' ').append(one).append(' ')
                    lastKana = one; i++
                }
                one == "、" -> { out.append(", "); i++ }
                one == "。" -> { out.append(". "); i++ }
                one == "！" -> { out.append("! "); i++ }
                one == "？" -> { out.append("? "); i++ }
                one == "・" || one == "〜" || one == "~" -> {
                    out.append(' '); i++
                }
                else -> { out.append(one); i++ }
            }
        }
        return out.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun normalizeForTts(text: String): String {
        // Japanese: ZipVoice is zh/en only, kana has no pronunciation
        // in the lexicon and collapses to noise. Convert kana to
        // space-separated romaji syllables (each syllable is an
        // English-lexicon entry; whole romaji words are unknown and
        // get dropped — measured on CPU 2026-12-21: syllable-spaced
        // こんにちは… back-transcribes recognisably, word romaji
        // collapsed to 0.8s). Approximate Japanese reading, not
        // native pitch accent.
        var t = japaneseToRomaji(text)
        t = t.replace(Regex("\\s+"), " ").trim()
        val hasCjk = t.any { it in '\u4e00'..'\u9fff' }
        t = Regex("\\d+(\\.\\d+)?").replace(t) { m ->
            val num = m.value
            if (hasCjk) {
                val digits = mapOf(
                    '0' to "零", '1' to "一", '2' to "二", '3' to "三",
                    '4' to "四", '5' to "五", '6' to "六", '7' to "七",
                    '8' to "八", '9' to "九", '.' to "点")
                num.map { digits[it] ?: "" }.joinToString("")
            } else {
                englishNumber(num)
            }
        }
        t = t.replace("%", if (hasCjk) "百分之" else " percent ")
            .replace("&", if (hasCjk) "和" else " and ")
            .replace("@", if (hasCjk) "" else " at ")
            .replace("_", " ")
            .replace(Regex("[#*~^|\\\\/<>+=]"), " ")
        return t.replace(Regex("\\s+"), " ").trim()
    }

    private fun englishNumber(num: String): String {
        val ones = listOf("zero", "one", "two", "three", "four", "five",
            "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
            "thirteen", "fourteen", "fifteen", "sixteen", "seventeen",
            "eighteen", "nineteen")
        val tens = listOf("", "", "twenty", "thirty", "forty", "fifty",
            "sixty", "seventy", "eighty", "ninety")
        fun under1000(n: Int): String {
            val parts = mutableListOf<String>()
            if (n >= 100) {
                parts += ones[n / 100] + " hundred"
            }
            val rest = n % 100
            if (rest >= 20) {
                parts += tens[rest / 10] +
                    if (rest % 10 > 0) " " + ones[rest % 10] else ""
            } else if (rest > 0 || parts.isEmpty()) {
                parts += ones[rest]
            }
            return parts.joinToString(" ")
        }
        val (intPart, fracPart) = num.split(".").let {
            it[0] to it.getOrElse(1) { "" }
        }
        val value = intPart.toLongOrNull()
        val intWords = when {
            value == null -> intPart.map { ones[it - '0'] }
                .joinToString(" ")
            value >= 1000000 -> under1000((value / 1000000).toInt()) +
                " million" + if (value % 1000000 > 0) {
                    " " + englishNumber((value % 1000000).toString())
                } else ""
            value >= 1000 -> under1000((value / 1000).toInt()) +
                " thousand" + if (value % 1000 > 0) {
                    " " + under1000((value % 1000).toInt())
                } else ""
            else -> under1000(value.toInt())
        }
        return if (fracPart.isEmpty()) intWords else {
            intWords + " point " +
                fracPart.map { ones[it - '0'] }.joinToString(" ")
        }
    }

    private fun splitText(text: String): List<String> {
        val cleaned = normalizeForTts(text)
        if (cleaned.isEmpty()) return emptyList()
        // Chinese sentence enders, plus English ". " (but not the
        // decimal point in numbers, already expanded above).
        val sentences = Regex("(?<=[。！？!?；;…])|(?<=\\.)\\s+|(?<=\\n)")
            .split(cleaned).map { it.trim() }.filter { it.isNotEmpty() }
        val chunks = mutableListOf<String>()
        var current = ""
        fun flushCurrent() {
            if (current.isNotEmpty()) { chunks.add(current); current = "" }
        }
        for (s in sentences) {
            if (s.length > 90) {
                flushCurrent()
                // Split very long sentences on commas, then on word
                // boundaries (never mid-word: English chunks cut at
                // 60 chars used to slice words in half).
                var part = ""
                for (piece in Regex("(?<=[，,、])").split(s)) {
                    val words = piece.split(" ")
                    for (word in words) {
                        val pieces = if (word.length > 60) {
                            word.chunked(60)
                        } else listOf(word)
                        for (pc in pieces) {
                            val joined = if (part.isEmpty()) pc
                                else "$part $pc"
                            if (joined.length > 90 && part.isNotEmpty()) {
                                chunks.add(part); part = pc
                            } else part = joined
                        }
                    }
                }
                if (part.isNotEmpty()) chunks.add(part)
            } else if (current.length + s.length <= 70) {
                current = if (current.isEmpty()) s else "$current $s"
            } else {
                flushCurrent(); current = s
            }
        }
        flushCurrent()
        // Pure-punctuation chunks ("。。。") would generate a noise
        // segment; drop anything without a letter/digit.
        return chunks.filter { chunk ->
            chunk.any { it.isLetterOrDigit() }
        }
    }

    // ---------------------------------------------------------- 情绪预设
    // ZipVoice has no emotion switch; presets combine punctuation prosody
    // injection, a speed multiplier, and pitch/gain post-processing.
    // Preset 0 （平静） is a strict no-op everywhere.
    /** Emotion mask helpers: bit i = preset i; consecutive tags
     *  stack (multi-select), params combine in the DSP below. */
    private fun emoList(mask: Int): List<Int> =
        emotionNames.indices.filter { mask and (1 shl it) != 0 }
    private fun emoLabel(mask: Int): String =
        emoList(mask).filter { it != 0 }
            .joinToString("+") { emotionNames[it] }

    private fun emotionText(
        chunk: String,
        mask: Int,
        isFirst: Boolean = true,
        isLast: Boolean = true,
        hasLaughter: Boolean = false,
    ): String {
        if (mask == 0 || mask == 1) return chunk
        // Punctuation: strongest ending wins when stacked.
        val preset = listOf(9, 2, 8, 1, 3, 15, 14, 5, 10,
            4, 6, 7, 11, 12, 16, 17, 13)
            .firstOrNull { mask and (1 shl it) != 0 } ?: 0
        var s = chunk.trimEnd()
        if (s.isEmpty()) return chunk
        val question = s.endsWith("？") || s.endsWith("?")
        s = when (preset) {
            // 开心 / 笑声 / 哼： bright single exclamation endings
            // (哼 tail rises, tsundere-style).
            1, 3, 15 -> s.replace("。", "！").replace("!", "！")
                .replace(Regex("！{2,}"), "！")
            // 愤怒： strongest triple-exclamation endings.
            9 -> s.replace("!", "！").replace("。", "！！！")
                .replace(Regex("！+"), "！！！")
            // 兴奋 / 生气： stronger double-exclamation endings.
            2, 8 -> s.replace("。", "！！")
                .replace(Regex("(?<!！)！(?!！)"), "！！")
                .replace("!", "！！")
                .replace(Regex("！{3,}"), "！！")
            // 害羞/难过/悲伤/低语/叹息/御姐音/妩媚： trailing-off.
            4, 6, 7, 11, 12, 16, 17 -> s.replace("。", "…").replace("！", "…").replace("!", "…")
                .replace(Regex("…{2,}"), "…")
            5, 10 -> {
                // 诱惑 / 偷摸： trailing-off endings + slight pauses after
                // commas in longer sentences, slow and lingering.
                var t = s.replace("。", "…").replace("！", "…").replace("!", "…")
                    .replace(Regex("…{2,}"), "…")
                if (t.length > 14) t = t.replace("，", "，…")
                    .replace(Regex("…{2,}"), "…")
                t
            }
            // 重点： keep the writer's punctuation, but drop a trailing
            // 。/… so the ！ suffix below doesn't produce 。！.
            14 -> s.trimEnd('。', '…').ifEmpty { s }
            // 休息： keep calm full stops, soften exclamations to ….
            13 -> s.replace("！", "…").replace("!", "…")
                .replace(Regex("…{2,}"), "…")
            else -> s
        }
        if (!question) {
            val suffix = when (preset) {
                1, 3, 14, 15 -> "！"; 2, 8 -> "！！"; 9 -> "！！！"
                4, 5, 6, 7, 10, 11, 12, 13, 16, 17 -> "…"; else -> ""
            }
            // Drop a trailing soft punctuation so the ending lands cleanly.
            s = s.trimEnd('，', ',', '、', '；', ';', '：', ':')
            // 休息 may legitimately end with 。; don't force … after it.
            val alreadyEnded = s.endsWith(suffix) ||
                (preset == 13 && s.endsWith("。"))
            if (suffix.isNotEmpty() && !alreadyEnded) s += suffix
        }
        // Standalone prefix jobs (哼 / 唉…) must not prefix each
        // other when 哼+叹息 stack: skip both on special text.
        if (mask and (1 shl 15) != 0 && isFirst &&
            !s.startsWith("哼") && !s.startsWith("唉")) {
            // Tsundere huff first, then the line in 哼 emotion.
            // Standalone [哼] arrives as plain 哼 and is untouched.
            s = "哼，$s"
        }
        if (mask and (1 shl 12) != 0 && isFirst &&
            !s.startsWith("唉") && !s.startsWith("哼")) {
            // One drawn-out sigh, then speak. Repeated 唉…… sounded
            // staged; a single 唉 with breath decay reads natural.
            s = "唉，$s"
        }
        // 笑声 no longer hard-splices 哈哈哈…哈哈 around the line
        // (sounded forced); the preset's pitch/gain/decay carries it,
        // standalone [笑声] generates a short two-beat 哈哈.
        return s
    }

    // ZipVoice's speed is strongly non-linear (measured 2026-12-19 with
    // the Bodle voice: 1.15 roughly halves the audio and squeezes the
    // words together, 0.82 stretches it ~1.7x), so keep the multipliers
    // close to 1.0. 偷摸 (10) keeps its user-approved 0.88.
    private val emoSpeed = floatArrayOf(
        1f, 1.03f, 1.05f, 1.02f, 0.95f, 0.90f, 0.96f, 0.90f, 1.03f,
        1.06f, 0.85f, 0.96f, 0.92f, 0.93f, 0.94f, 0.94f, 0.92f, 0.88f)
    private fun emotionSpeedMultiplier(mask: Int): Float {
        var m = 1f
        for (i in emoList(mask)) m *= emoSpeed[i]
        return m.coerceIn(0.80f, 1.12f)
    }

    /**
     * Pitch shift by Catmull-Rom cubic resampling + gain/soft-clip.
     * Linear interpolation left audible aliasing fizz （电流音） on the
     * pitch-shifted presets; cubic interpolation plus a gentle
     * anti-alias lowpass when decimating (pitch > 1) keeps it clean.
     */
    private fun applyEmotionAudio(samples: FloatArray, mask: Int): FloatArray {
        if (mask == 0 || mask == 1 || samples.isEmpty()) return samples
        val presets = emoList(mask).filter { it != 0 }
        val pitchTable = floatArrayOf(
            1f, 1.06f, 1.10f, 1.04f, 1.05f, 0.96f, 0.94f, 0.92f, 1.03f,
            1.06f, 0.92f, 0.98f, 0.98f, 0.93f, 1.02f, 1.04f, 0.90f, 0.97f)
        val gainTable = floatArrayOf(
            1f, 1.1f, 1.15f, 1.0f, 0.8f, 0.85f, 0.9f, 0.8f, 1.1f,
            1.2f, 0.26f, 0.45f, 0.9f, 0.85f, 1.12f, 0.95f, 1.0f, 0.88f)
        var pitch = 1f; var gain = 1f
        for (i in presets) { pitch *= pitchTable[i]; gain *= gainTable[i] }
        pitch = pitch.coerceIn(0.85f, 1.18f)
        gain = gain.coerceIn(0.18f, 1.25f)
        // Windowed-sinc interpolation: Catmull-Rom cubic left image
        // spurs only ~14dB down at 8kHz (sibilant fizz / 电流声） and
        // a one-pole pre-filter could not remove kernel images.
        val src = samples
        val outSize = (src.size / pitch).toInt().coerceAtLeast(1)
        val out = FloatArray(outSize)
        fun at(index: Int): Float =
            src[index.coerceIn(0, src.size - 1)]
        // 哼 pitch contour: standalone short huff rises then falls
        // (傲娇哼声); longer line keeps base pitch and lifts the
        // last quarter (尾音上扬). Other presets: constant pitch.
        var varPos = 0.0
        for (i in 0 until outSize) {
            val pos = if (15 in presets || 17 in presets) {
                val t = i.toFloat() / outSize
                val contour = if (17 in presets) {
                    // 妩媚: soft base, tail rises and drags.
                    if (t < 0.7f) pitch
                    else pitch + 0.10f * ((t - 0.7f) / 0.3f)
                } else if (outSize < 24000) {
                    // ~<1s: 1.00 -> 1.18 (40%) -> 0.98
                    if (t < 0.4f) 1.0f + 0.18f * (t / 0.4f)
                    else 1.18f - 0.20f * ((t - 0.4f) / 0.6f)
                } else {
                    if (t < 0.75f) pitch
                    else pitch + 0.12f * ((t - 0.75f) / 0.25f)
                }
                val p = varPos
                varPos += contour
                p.toFloat()
            } else i * pitch
            val center = kotlin.math.floor(pos).toInt()
            val maxPitch = maxOf(pitch, 1.18f)
            val cutoff = 0.92 / maxOf(1f, maxPitch).toDouble()
            val half = 16
            var acc = 0.0; var wsum = 0.0
            for (k in center - half + 1..center + half) {
                val d = pos - k
                val ad = kotlin.math.abs(d)
                if (ad >= half) continue
                val win = 0.42 - 0.5 * kotlin.math.cos(
                    2 * Math.PI * (d + half) / (2 * half)) +
                    0.08 * kotlin.math.cos(
                        4 * Math.PI * (d + half) / (2 * half))
                val sinc = if (ad < 1e-9) cutoff
                    else kotlin.math.sin(Math.PI * cutoff * d) / (Math.PI * d)
                val w = sinc * win
                acc += w * at(k)
                wsum += w
            }
            val interp = if (wsum != 0.0) (acc / wsum).toFloat() else 0f
            var v = interp * gain
            // Soft clip so the extra gain cannot hard-clip.
            // Asymptote 1.0 (0.95 + d/(1+20d) -> 0.95+0.05): the old
            // /4 form asymptoted at 1.20 and then hard-clipped at 1.0,
            // so loud 愤怒/兴奋 peaks flat-topped audibly.
            if (v > 0.95f) v = 0.95f + (v - 0.95f) / (1f + (v - 0.95f) * 20f)
            else if (v < -0.95f) v = -0.95f + (v + 0.95f) / (1f - (v + 0.95f) * 20f)
            out[i] = v.coerceIn(-1f, 1f)
        }
        // Breath/muffle combine when stacked: most muffled alpha,
        // strongest breath (capped), 妩媚 echo on top.
        val whisperParams = mapOf(
            4 to (0.50f to 0.07f), 5 to (0.45f to 0.13f),
            7 to (0.45f to 0.06f), 10 to (0.18f to 0.22f),
            11 to (0.30f to 0.23f), 12 to (0.50f to 0.08f),
            13 to (0.60f to 0f), 15 to (0.65f to 0.06f),
            16 to (0.72f to 0.02f), 17 to (0.45f to 0.16f))
        val wp = presets.mapNotNull { whisperParams[it] }
        if (wp.isNotEmpty()) {
            whisperify(out,
                alpha = wp.minOf { it.first },
                noiseLevel = wp.maxOf { it.second }.coerceAtMost(0.30f))
        }
        if (17 in presets) {
            val srcCopy = out.copyOf()
            val d1 = 2160; val d2 = 4320 // 90/180ms @24kHz
            for (i in out.indices) {
                var v = out[i]
                if (i - d1 >= 0) v += srcCopy[i - d1] * 0.10f
                if (i - d2 >= 0) v += srcCopy[i - d2] * 0.05f
                out[i] = v.coerceIn(-0.98f, 0.98f)
            }
        }
        if (3 in presets || 12 in presets) {
            // Laugh/sigh taper off instead of stopping abruptly:
            // gentle quadratic decay over the whole segment.
            val depth = if (12 in presets) 0.45f else 0.35f
            for (i in out.indices) {
                val t = i.toFloat() / out.size
                out[i] *= 1f - depth * t * t
            }
        }
        return out
    }

    /**
     * Whisper-ify in place: one-pole lowpass muffles the voice and
     * breath noise shaped by the signal envelope is mixed in.
     *
     * v1.3.10 anti-电流音 rework: the breath used to be highpassed
     * white noise, which sounds like static hiss. It is now heavily
     * lowpassed (one-pole alpha 0.08, brown/pink-ish) so it reads as
     * soft breath, the envelope has slow attack/release, and a gate
     * keeps it fully out of silence gaps. Levels were also cut ~40%
     * at the call sites.
     */
    private fun whisperify(x: FloatArray, alpha: Float, noiseLevel: Float) {
        var lp = 0f                 // lowpassed signal state
        var env = 0f                // smoothed |signal| envelope
        var noiseLp = 0f            // heavily lowpassed (brown-ish) noise
        var seed = 0x2545F491       // deterministic LCG, no allocation
        for (i in x.indices) {
            val input = x[i]
            lp += alpha * (input - lp)
            // Slow attack (~150ms) / slower release (~200ms) at 24kHz
            // so the breath swells instead of bursting at segment start.
            val target = kotlin.math.abs(input)
            env += (if (target > env) 0.00028f else 0.0002f) * (target - env)
            seed = seed * 1103515245 + 12345
            val white = ((seed ushr 16) and 0x7FFF) / 16384f - 1f
            noiseLp += 0.08f * (white - noiseLp)
            // Gate: no breath at all once the voice falls silent.
            val gate = (env / (env + 0.02f)).let { it * it }
            // x3 restores the level the heavy lowpass removed, while
            // keeping the spectrum soft (no hiss band left).
            // No breath in the first 100ms, ramp in by 250ms: segment
            // onsets already carry model noise, breath on top of it
            // read as 第一秒杂音.
            val onset = when {
                i < 2400 -> 0f
                i < 6000 -> (i - 2400) / 3600f
                else -> 1f
            }
            val breath = noiseLp * 3f * env * gate * noiseLevel * onset
            var v = lp + breath
            // Asymptote 1.0 (0.95 + d/(1+20d) -> 0.95+0.05): the old
            // /4 form asymptoted at 1.20 and then hard-clipped at 1.0,
            // so loud 愤怒/兴奋 peaks flat-topped audibly.
            if (v > 0.95f) v = 0.95f + (v - 0.95f) / (1f + (v - 0.95f) * 20f)
            else if (v < -0.95f) v = -0.95f + (v + 0.95f) / (1f - (v + 0.95f) * 20f)
            x[i] = v.coerceIn(-1f, 1f)
        }
    }

    /**
     * Raised-cosine fade in/out (default 8ms) on one generated segment
     * so segment boundaries cannot click/pop when concatenated with
     * the silence gaps. Applied to every preset including 平静.
     */
    private fun fadeSegmentEdges(
        x: FloatArray, sampleRate: Int, fadeInMs: Float = 20f,
    ) {
        // 20ms fade-in: trimSegmentArtifacts already removes the
        // onset burst; 40ms ate consonant heads （吞字头）, esp. with
        // many emotion/comma segments.
        val fadeIn = minOf((sampleRate * fadeInMs / 1000f).toInt(), x.size / 2)
        val fadeOut = minOf((sampleRate * 0.015f).toInt(), x.size / 2)
        for (i in 0 until fadeIn) {
            x[i] *= 0.5f - 0.5f * kotlin.math.cos(
                Math.PI.toFloat() * i / fadeIn)
        }
        for (i in 0 until fadeOut) {
            x[x.size - 1 - i] *= 0.5f - 0.5f * kotlin.math.cos(
                Math.PI.toFloat() * i / fadeOut)
        }
    }

    /**
     * Trim the ZipVoice segment-onset artifact: measured on CPU
     * generations, most chunks start with a ~50ms noise burst
     * (peak ~0.27) followed by a near-silent dip, speech only
     * starting at ~0.15-0.21s. That burst is the 第一秒杂音 heard
     * with multi-emotion/comma scripts (more segments = more
     * bursts). If a quiet dip follows initial energy within the
     * first 300ms, drop everything up to the end of the dip.
     * Chunks that start speaking immediately have no dip and are
     * untouched. Symmetric tail trim for the end-of-segment blip.
     */
    private fun trimSegmentArtifacts(
        x: FloatArray, sampleRate: Int, skipHead: Boolean = false,
    ): FloatArray {
        if (x.size < sampleRate / 2) return x
        val win = (sampleRate / 100).coerceAtLeast(1) // 10ms
        fun rms(from: Int): Float {
            var acc = 0.0
            val end = minOf(from + win, x.size)
            for (i in from until end) acc += x[i].toDouble() * x[i]
            return kotlin.math.sqrt(acc / (end - from)).toFloat()
        }
        var start = 0
        // 600ms window: speech starting after 300ms used to make
        // the burst untrimmable （第一秒杂音漏检）.
        val headWins = minOf(60, x.size / win)
        var priorMax = 0f
        if (!skipHead) for (w in 0 until headWins) {
            val r = rms(w * win)
            // Only a SHORT initial burst (dip starts within ~90ms)
            // is the artifact. Speech that starts immediately has a
            // first syllable longer than that before any word gap;
            // trimming there would delete the first word / first
            // laugh. Standalone 哈哈/唉 skip head trim entirely.
            if (w in 1..9 && r < 0.012f && priorMax > 0.03f) {
                var j = w
                while (j < headWins && rms(j * win) < 0.02f) j++
                // Speech must actually resume inside the window;
                // otherwise this was a short utterance + silence.
                // Back off 20ms so the first consonant head survives.
                if (j < headWins) start = maxOf(0, (j - 2) * win)
                break
            }
            if (r > priorMax) priorMax = r
        }
        var end = x.size
        // Tail blip = short weak burst after a quiet dip, possibly
        // followed by trailing silence (the old scan broke on that
        // trailing silence and never trimmed; it could also cut a
        // soft final syllable). Require: blip <=120ms, blip RMS
        // <=0.05, and real speech (RMS>0.08) before the dip.
        run {
            val totalWins = x.size / win
            var lastActive = -1
            for (w in totalWins - 1 downTo maxOf(0, totalWins - 60)) {
                if (rms(w * win) >= 0.012f) { lastActive = w; break }
            }
            if (lastActive > 0) {
                var dip = -1
                var w = lastActive
                while (w > maxOf(0, lastActive - 15)) {
                    if (rms(w * win) < 0.012f) { dip = w; break }
                    w--
                }
                if (dip > 0 && lastActive - dip <= 12) {
                    var blipMax = 0f
                    for (k in dip + 1..lastActive) {
                        blipMax = maxOf(blipMax, rms(k * win))
                    }
                    var speechMax = 0f
                    for (k in maxOf(0, dip - 30) until dip) {
                        speechMax = maxOf(speechMax, rms(k * win))
                    }
                    val cut = dip * win
                    if (blipMax in 0.012f..0.05f && speechMax > 0.08f &&
                        cut > start + sampleRate / 5) {
                        end = cut
                    }
                }
            }
        }
        if (start == 0 && end == x.size) return x
        if (end - start < sampleRate / 5) return x
        return x.copyOfRange(start, end)
    }

    /**
     * Final polish for the whole buffer before MP3 encoding, all
     * presets: DC block (removes offset thumps/buzz), gentle one-pole
     * lowpass at ~9kHz (takes the fizz off the top without dulling
     * the voice), peak ceiling 0.92 (only ever turns down, so quiet
     * presets like 偷摸 stay quiet), and 8ms overall fades.
     */

    /**
     * 音效混响 (Schroeder: 4 damped combs + 2 allpasses, O(n)).
     * 0 录音室 dry no-op; 1 浴室 small/bright/short; 2 电影院 big/long;
     * 3 广场 open echo taps; 5 雨天 soft rain bed + light reverb;
     * 6 室内 small-room natural reverb; 7 车内 muffled/close with
     * low-frequency resonance; 8 楼梯 stairwell discrete reflections
     * with long predelay; 9 商场 big-space reverb + very low
     * crowd murmur bed; 10 海边 slow-swell wave bed + open light
     * reverb; 4 酒吧 synthesized background music
     * (bass + chord pad + soft drums + pluck melody, random key/
     * tempo/progression every generation) under a lightly reverbed
     * voice. Returns
     * a possibly longer array so the reverb tail is not cut off.
     */
    private fun applyEffect(
        x: FloatArray, sampleRate: Int, preset: Int,
    ): FloatArray {
        if (preset == 0 || x.isEmpty()) return x
        val rnd = java.util.Random(
            System.nanoTime() xor (x.size.toLong() shl 17))
        var roomScale: Float
        var feedback: Float
        var wet: Float
        var damp: Float        // comb-loop lowpass amount 0..1
        var predelayMs: Float
        var tailSec: Float
        var echoTaps: List<Pair<Float, Float>> = emptyList()
        when (preset) {
            1 -> { // 浴室
                roomScale = 0.55f; feedback = 0.62f; wet = 0.28f
                damp = 0.25f; predelayMs = 8f; tailSec = 0.6f
            }
            2 -> { // 电影院
                roomScale = 1.6f; feedback = 0.74f; wet = 0.24f
                damp = 0.58f; predelayMs = 35f; tailSec = 1.8f
            }
            3 -> { // 广场
                roomScale = 2.2f; feedback = 0.66f; wet = 0.26f
                damp = 0.50f; predelayMs = 20f; tailSec = 1.4f
                echoTaps = listOf(180f to 0.16f, 360f to 0.09f)
            }
            5 -> { // 雨天: light reverb; rain bed mixed in below
                roomScale = 0.8f; feedback = 0.50f; wet = 0.14f
                damp = 0.45f; predelayMs = 12f; tailSec = 1.2f
            }
            6 -> { // 室内: small room, natural short reverb
                roomScale = 0.7f; feedback = 0.55f; wet = 0.18f
                damp = 0.40f; predelayMs = 10f; tailSec = 0.7f
            }
            7 -> { // 车内: tiny cabin, very short damped reverb;
                // muffle + LF resonance applied after the loop
                roomScale = 0.35f; feedback = 0.40f; wet = 0.12f
                damp = 0.65f; predelayMs = 4f; tailSec = 0.4f
            }
            8 -> { // 楼梯: hard stairwell, long predelay + discrete
                // reflections bouncing down the flights
                roomScale = 1.4f; feedback = 0.72f; wet = 0.30f
                damp = 0.45f; predelayMs = 70f; tailSec = 1.6f
                echoTaps = listOf(
                    120f to 0.20f, 240f to 0.14f,
                    380f to 0.09f, 540f to 0.05f)
            }
            9 -> { // 商场: big space; crowd murmur mixed in below
                roomScale = 1.8f; feedback = 0.70f; wet = 0.22f
                damp = 0.50f; predelayMs = 30f; tailSec = 1.6f
            }
            10 -> { // 海边: open light reverb; waves mixed in below
                roomScale = 1.2f; feedback = 0.55f; wet = 0.16f
                damp = 0.50f; predelayMs = 18f; tailSec = 1.4f
            }
            else -> { // 酒吧: light room; the music is mixed in below
                roomScale = 1.0f; feedback = 0.55f; wet = 0.15f
                damp = 0.40f; predelayMs = 15f; tailSec = 1.6f
            }
        }
        val tail = (sampleRate * tailSec).toInt()
        val n = x.size + tail
        val out = FloatArray(n)
        val predelay = (sampleRate * predelayMs / 1000f).toInt()
        // Comb filters (Freeverb base delays at 44.1k, scaled).
        val combBase = intArrayOf(1116, 1188, 1277, 1356)
        val combs = combBase.map { base ->
            val len = maxOf(1, (base * sampleRate / 44100f * roomScale).toInt())
            Triple(FloatArray(len), intArrayOf(0), floatArrayOf(0f))
        }
        val apBase = intArrayOf(556, 441)
        val allpasses = apBase.map { base ->
            val len = maxOf(1, (base * sampleRate / 44100f * roomScale).toInt())
            Pair(FloatArray(len), intArrayOf(0))
        }
        val apGain = 0.5f
        for (i in 0 until n) {
            val dry = if (i < x.size) x[i] else 0f
            val input = if (i - predelay in x.indices) x[i - predelay] else 0f
            var wetSum = 0f
            for ((buf, idxBox, lpBox) in combs) {
                val idx = idxBox[0]
                val y = buf[idx]
                lpBox[0] = y * (1f - damp) + lpBox[0] * damp
                buf[idx] = input + lpBox[0] * feedback
                idxBox[0] = if (idx + 1 >= buf.size) 0 else idx + 1
                wetSum += y
            }
            var v = wetSum * 0.25f
            for ((buf, idxBox) in allpasses) {
                val idx = idxBox[0]
                val buffered = buf[idx]
                val y = -v + buffered
                buf[idx] = v + buffered * apGain
                idxBox[0] = if (idx + 1 >= buf.size) 0 else idx + 1
                v = y
            }
            var echo = 0f
            for ((ms, gain) in echoTaps) {
                val d = (sampleRate * ms / 1000f).toInt()
                if (i - d in x.indices) echo += x[i - d] * gain
            }
            out[i] = dry * (1f - wet * 0.5f) + v * wet + echo
        }
        if (preset == 4) mixBarMusic(out, x, sampleRate, rnd)
        if (preset == 5) mixRain(out, x, sampleRate, rnd)
        if (preset == 7) carCabin(out, sampleRate)
        if (preset == 9) mixCrowd(out, x, sampleRate, rnd)
        if (preset == 10) mixWaves(out, x, sampleRate, rnd)
        // Fade the last 300ms so reverb/music tail does not stop
        // dead (audible as a cut-off rumble in 酒吧）.
        val fadeTail = minOf((sampleRate * 0.3f).toInt(), n)
        for (i in 0 until fadeTail) {
            val idx = n - fadeTail + i
            out[idx] *= 1f - i.toFloat() / fadeTail
        }
        // Peak guard: scale down only, never up.
        var peak = 0f
        for (v in out) {
            val a = kotlin.math.abs(v)
            if (a > peak) peak = a
        }
        if (peak > 0.95f) {
            val scale = 0.95f / peak
            for (i in out.indices) out[i] *= scale
        }
        return out
    }

    /**
     * 雨天 rain bed: heavily lowpassed (pink-ish) noise, slow
     * swells, gentle patter modulation. No high-frequency hiss
     * band, so it cannot read as 电流音； level ~-28dB under voice,
     * faded in/out over the take + tail.
     */
    /** Voice RMS for relative bed levels: fixed absolute beds were
     *  only ~14dB under voice (comments claimed -28dB) and filled
     *  every pause at full level, heard as 电流声. */
    private fun voiceRms(x: FloatArray): Float {
        if (x.isEmpty()) return 0f
        var acc = 0.0
        for (v in x) if (v.isFinite()) acc += v.toDouble() * v
        return kotlin.math.sqrt(acc / x.size).toFloat()
    }

    /** Gap gate gain: beds duck to 22% when the voice is silent. */
    private fun bedGate(env: Float, voiceLevel: Float): Float {
        val t = env / (voiceLevel + 1e-6f)
        return 0.22f + 0.78f * (t / (t + 0.25f))
    }

    private fun mixRain(out: FloatArray, voice: FloatArray,
                        sampleRate: Int,
                        rnd: java.util.Random) {
        var lp1 = 0f; var lp2 = 0f; var vEnv = 0f
        val vLevel = voiceRms(voice)
        val coeff = minOf(0.04f, vLevel * 0.37f)
        val fade = minOf(sampleRate / 2, out.size / 2)
        for (i in out.indices) {
            val white = rnd.nextFloat() * 2f - 1f
            val vv = if (i < voice.size) kotlin.math.abs(voice[i]) else 0f
            vEnv += (if (vv > vEnv) 0.002f else 0.0002f) * (vv - vEnv)
            val gate = bedGate(vEnv, vLevel)
            // Two cascaded one-poles (~1.2kHz) -> soft pink rain.
            lp1 += 0.28f * (white - lp1)
            lp2 += 0.28f * (lp1 - lp2)
            val t = i.toFloat() / sampleRate
            // Slow swell + faint patter, deterministic-ish per take.
            val swell = 0.8f + 0.2f *
                kotlin.math.sin(2f * Math.PI.toFloat() * 0.11f * t)
            val patter = 0.9f + 0.1f *
                kotlin.math.sin(2f * Math.PI.toFloat() * 7.3f * t +
                    kotlin.math.sin(2f * Math.PI.toFloat() * 0.9f * t))
            val env = when {
                i < fade -> i.toFloat() / fade
                i > out.size - fade ->
                    (out.size - i).toFloat() / fade
                else -> 1f
            }
            out[i] += lp2 * coeff * swell * patter * env * gate
        }
    }

    /**
     * 商场 crowd murmur: band-limited (lowpassed, ~400-900Hz feel
     * via cascaded one-poles minus slow pole) noise with random
     * slow amplitude wander from several detuned swells, very low
     * level (~-34dB) so it reads as distant chatter, no hiss band.
     */
    private fun mixCrowd(out: FloatArray, voice: FloatArray,
                         sampleRate: Int,
                         rnd: java.util.Random) {
        var lp = 0f; var lp2 = 0f; var slow = 0f; var vEnv = 0f
        val vLevel = voiceRms(voice)
        val coeff = minOf(0.035f, vLevel * 0.33f)
        val fade = minOf(sampleRate / 2, out.size / 2)
        val ph = FloatArray(4) { rnd.nextFloat() * 6.28f }
        val fr = floatArrayOf(0.13f, 0.29f, 0.47f, 0.71f)
        for (i in out.indices) {
            val white = rnd.nextFloat() * 2f - 1f
            lp += 0.10f * (white - lp)
            lp2 += 0.10f * (lp - lp2)
            slow += 0.012f * (lp2 - slow)
            val band = lp2 - slow
            val vv = if (i < voice.size) kotlin.math.abs(voice[i]) else 0f
            vEnv += (if (vv > vEnv) 0.002f else 0.0002f) * (vv - vEnv)
            val gate = bedGate(vEnv, vLevel)
            val t = i.toFloat() / sampleRate
            var swell = 0.75f
            for (k in 0..3) {
                swell += 0.09f * kotlin.math.sin(
                    2f * Math.PI.toFloat() * fr[k] * t + ph[k])
            }
            val env = when {
                i < fade -> i.toFloat() / fade
                i > out.size - fade -> (out.size - i).toFloat() / fade
                else -> 1f
            }
            out[i] += band * coeff * swell * env * gate
        }
    }

    /**
     * 海边 waves: heavily lowpassed noise with slow ~9s swell
     * cycles (wash in/out), soft top end only, level ~-26dB peak
     * of swell, faded over the take + tail. No hiss band.
     */
    private fun mixWaves(out: FloatArray, voice: FloatArray,
                         sampleRate: Int,
                         rnd: java.util.Random) {
        var lp1 = 0f; var lp2 = 0f; var vEnv = 0f
        val vLevel = voiceRms(voice)
        val coeff = minOf(0.14f, vLevel * 1.3f)
        val fade = minOf(sampleRate / 2, out.size / 2)
        val phase = rnd.nextFloat() * 6.28f
        for (i in out.indices) {
            val white = rnd.nextFloat() * 2f - 1f
            lp1 += 0.20f * (white - lp1)
            lp2 += 0.20f * (lp1 - lp2)
            val vv = if (i < voice.size) kotlin.math.abs(voice[i]) else 0f
            vEnv += (if (vv > vEnv) 0.002f else 0.0002f) * (vv - vEnv)
            val gate = bedGate(vEnv, vLevel)
            val t = i.toFloat() / sampleRate
            val cyc = 0.5f + 0.5f * kotlin.math.sin(
                2f * Math.PI.toFloat() * t / 9f + phase)
            val swell = 0.25f + 0.75f * cyc * cyc
            val env = when {
                i < fade -> i.toFloat() / fade
                i > out.size - fade -> (out.size - i).toFloat() / fade
                else -> 1f
            }
            out[i] += lp2 * coeff * swell * env * gate
        }
    }

    /**
     * 车内 cabin: lowpass muffle (~2.5kHz one-pole) + low shelf
     * resonance (slow one-pole added back) for close, boomy cabin
     * feel. Applied to voice+reverb together.
     */
    private fun carCabin(out: FloatArray, sampleRate: Int) {
        var lp = 0f; var lf = 0f
        // alpha for ~2.5kHz at 24kHz; scale roughly with rate.
        val a = (0.48f * 24000f / sampleRate).coerceIn(0.1f, 0.9f)
        val aLf = (0.04f * 24000f / sampleRate).coerceIn(0.01f, 0.2f)
        for (i in out.indices) {
            lp += a * (out[i] - lp)
            lf += aLf * (out[i] - lf)
            out[i] = lp * 0.92f + lf * 0.55f
        }
    }

    /**
     * 酒吧 background music, synthesized per generation (random key,
     * tempo, progression, melody) and mixed under the voice in
     * [out] (which already holds voice + light reverb, length =
     * voice + tail). Pure DSP: chord pad (sine + soft harmonics,
     * slow attack), bass line, soft kick/hat, pentatonic pluck
     * melody. Sidechain ducking keeps it under the words; overall
     * fade in/out; level targeted well below voice RMS so it reads
     * as bar BGM, not a second speaker. No noise bed (the old
     * brown-noise ambience was heard as rumble/电流音 in pauses).
     */
    private fun mixBarMusic(
        out: FloatArray, voice: FloatArray, sampleRate: Int,
        rnd: java.util.Random,
    ) {
        val n = out.size
        val music = FloatArray(n)
        // Random minor key (A2..E3 roots) and tempo.
        val rootMidi = 45 + rnd.nextInt(8)
        val bpm = 72f + rnd.nextFloat() * 24f
        val beatSec = 60f / bpm
        val barSec = beatSec * 4f
        // Progressions as semitone offsets from root (minor key):
        // i-VI-III-VII, i-iv-VI-V, ii-V-i-VI (jazzy), i-VII-VI-VII.
        val progressions = listOf(
            listOf(0, 8, 3, 10),
            listOf(0, 5, 8, 7),
            listOf(2, 7, 0, 8),
            listOf(0, 10, 8, 10),
        )
        val progression = progressions[rnd.nextInt(progressions.size)]
        // Chord quality per offset: minor for i/iv/ii, major else.
        fun chordTones(offset: Int): List<Int> {
            val minor = offset == 0 || offset == 5 || offset == 2
            return if (minor) listOf(0, 3, 7, 10) else listOf(0, 4, 7, 11)
        }
        fun freq(midi: Int): Double =
            440.0 * Math.pow(2.0, (midi - 69) / 12.0)
        fun addTone(
            startSec: Float, durSec: Float, midi: Int, amp: Float,
            attackSec: Float, decayPow: Float, harmonics: Float,
        ) {
            val start = (startSec * sampleRate).toInt()
            val len = (durSec * sampleRate).toInt()
            if (start >= n) return
            val f = freq(midi)
            val attack = maxOf(1, (attackSec * sampleRate).toInt())
            for (i in 0 until len) {
                val idx = start + i
                if (idx >= n) break
                val t = i.toFloat() / sampleRate
                val env = if (i < attack) {
                    val a = i.toFloat() / attack
                    a * a * (3f - 2f * a)
                } else {
                    Math.pow(
                        (1f - (i - attack).toFloat() /
                            maxOf(1, len - attack)).toDouble(),
                        decayPow.toDouble()).toFloat()
                }
                val phase = 2.0 * Math.PI * f * t
                val v = kotlin.math.sin(phase) +
                    harmonics * kotlin.math.sin(2.0 * phase) +
                    harmonics * 0.4f * kotlin.math.sin(3.0 * phase)
                music[idx] += (amp * env * v).toFloat()
            }
        }
        val totalSec = n.toFloat() / sampleRate
        var barStart = 0f
        var barIndex = 0
        val pentatonic = listOf(0, 3, 5, 7, 10, 12, 15)
        while (barStart < totalSec) {
            val offset = progression[barIndex % progression.size]
            val chordRoot = rootMidi + 12 + offset
            // Pad: whole-bar chord, slow attack, quiet.
            for (tone in chordTones(offset)) {
                addTone(barStart, barSec * 1.05f, chordRoot + tone,
                    amp = 0.016f, attackSec = 0.4f, decayPow = 0.6f,
                    harmonics = 0.25f)
            }
            // Bass: root on 1 and 3, fifth/octave walk on 4.
            addTone(barStart, beatSec * 1.8f, rootMidi + offset,
                amp = 0.05f, attackSec = 0.01f, decayPow = 1.6f,
                harmonics = 0.35f)
            addTone(barStart + beatSec * 2f, beatSec * 1.4f,
                rootMidi + offset, amp = 0.045f, attackSec = 0.01f,
                decayPow = 1.6f, harmonics = 0.35f)
            addTone(barStart + beatSec * 3f, beatSec * 0.9f,
                rootMidi + offset + if (rnd.nextBoolean()) 7 else 12,
                amp = 0.035f, attackSec = 0.01f, decayPow = 1.8f,
                harmonics = 0.3f)
            // Soft kick on 1/3, hat ticks on offbeats (filtered
            // short noise at very low level, not a noise bed).
            for (beat in listOf(0f, 2f)) {
                val start = ((barStart + beat * beatSec) *
                    sampleRate).toInt()
                val len = (0.12f * sampleRate).toInt()
                for (i in 0 until len) {
                    val idx = start + i
                    if (idx >= n) break
                    val t = i.toFloat() / sampleRate
                    val f = 110.0 - 55.0 * (i.toFloat() / len)
                    val env = Math.exp(-t * 28.0)
                    music[idx] += (0.05 * env *
                        kotlin.math.sin(2.0 * Math.PI * f * t)).toFloat()
                }
            }
            for (beat in listOf(0.5f, 1.5f, 2.5f, 3.5f)) {
                if (rnd.nextFloat() < 0.25f) continue
                val start = ((barStart + beat * beatSec) *
                    sampleRate).toInt()
                val len = (0.018f * sampleRate).toInt()
                var lp = 0f
                for (i in 0 until len) {
                    val idx = start + i
                    if (idx >= n) break
                    val noise = rnd.nextFloat() * 2f - 1f
                    lp += 0.55f * (noise - lp)
                    val env = 1f - i.toFloat() / len
                    music[idx] += lp * 0.005f * env * env
                }
            }
            // Pluck melody: sparse pentatonic notes on eighth grid.
            for (eighth in 0 until 8) {
                if (rnd.nextFloat() < 0.55f) continue
                val note = rootMidi + 24 + offset +
                    pentatonic[rnd.nextInt(pentatonic.size)]
                addTone(barStart + eighth * beatSec / 2f,
                    beatSec * (0.8f + rnd.nextFloat() * 0.8f), note,
                    amp = 0.02f, attackSec = 0.005f, decayPow = 2.2f,
                    harmonics = 0.45f)
            }
            barStart += barSec
            barIndex++
        }
        // Normalize music RMS to a fixed bed level, then duck under
        // the voice envelope and fade in/out.
        var sumSq = 0.0
        for (v in music) sumSq += v.toDouble() * v
        val rms = kotlin.math.sqrt(sumSq / maxOf(1, n)).toFloat()
        val targetRms = minOf(0.02f, voiceRms(voice) * 0.16f) * (0.85f + rnd.nextFloat() * 0.3f)
        val gain = if (rms > 0.0001f) targetRms / rms else 0f
        val fadeIn = (0.6f * sampleRate).toInt()
        val fadeOut = (1.2f * sampleRate).toInt()
        var voiceEnv = 0f
        val envAttack = 1f - kotlin.math.exp(-1f / (0.01f * sampleRate))
        val envRelease = 1f - kotlin.math.exp(-1f / (0.25f * sampleRate))
        for (i in 0 until n) {
            val v = if (i < voice.size) kotlin.math.abs(voice[i]) else 0f
            voiceEnv += (if (v > voiceEnv) envAttack else envRelease) *
                (v - voiceEnv)
            // Duck to ~45% while speaking, full in pauses/tail.
            val duck = 1f - 0.55f *
                (voiceEnv / (voiceEnv + 0.08f))
            var fade = 1f
            if (i < fadeIn) fade = i.toFloat() / fadeIn
            if (i > n - fadeOut) {
                fade = minOf(fade, (n - i).toFloat() / fadeOut)
            }
            out[i] += music[i] * gain * duck * fade
        }
    }

    private fun polishAudio(x: FloatArray, sampleRate: Int) {
        if (x.isEmpty()) return
        // Sanitize first: one NaN poisons the DC-blocker IIR for
        // the rest of the take; one huge spike used to make the
        // peak ceiling crush the whole file to near-silence.
        for (i in x.indices) {
            val v = x[i]
            x[i] = if (v.isFinite()) v.coerceIn(-2f, 2f) else 0f
        }
        var prevIn = 0f
        var prevOut = 0f
        var lp = 0f
        // alpha for ~9kHz one-pole at this sample rate.
        val alpha = 1f - kotlin.math.exp(
            -2f * Math.PI.toFloat() * 9000f / sampleRate)
        var peak = 0f
        for (i in x.indices) {
            val input = x[i]
            // DC blocker, pole 0.995 (~19Hz at 24kHz).
            val blocked = input - prevIn + 0.995f * prevOut
            prevIn = input
            prevOut = blocked
            lp += alpha * (blocked - lp)
            x[i] = lp
            val a = kotlin.math.abs(lp)
            if (a > peak) peak = a
        }
        // 99.9th-percentile peak: a lone outlier click must not
        // scale the whole take down.
        val absSorted = FloatArray(x.size) { kotlin.math.abs(x[it]) }
            .sortedArray()
        val pPeak = absSorted[
            (absSorted.size * 0.999).toInt()
                .coerceIn(0, absSorted.size - 1)]
        if (pPeak > 0.92f) {
            val scale = 0.92f / pPeak
            for (i in x.indices) x[i] *= scale
        }
        for (i in x.indices) {
            if (!x[i].isFinite()) x[i] = 0f
            else x[i] = x[i].coerceIn(-0.98f, 0.98f)
        }
        // Whole-file fades are just anti-click (8ms); the first
        // segment already had its own fade-in.
        fadeSegmentEdges(x, sampleRate, fadeInMs = 8f)
    }

    /** Insert [name] at the cursor in the 文案 input, replacing any
     *  selection, and leave the cursor right after the tag. */
    private val emotionDescriptions = mapOf(
        "平静" to "正常语气，不做任何处理。\n示例：[平静]你好。这是我生成的声音。",
        "开心" to "语调上扬、句尾感叹，听起来高兴。\n示例：[开心]今天天气真好！",
        "兴奋" to "比开心更冲，语速更快、音调更高。\n示例：[兴奋]我们赢啦！",
        "笑声" to "带笑意念这句话；单独放（后面没文字）就是短促两声笑。\n示例：[开心]你好[笑声]",
        "害羞" to "声音放轻、音调稍高、句尾拖长，难为情的感觉。\n示例：[害羞]别这样看着我…",
        "诱惑" to "语速放慢、音调压低、气声加重、句尾拖长。\n示例：[诱惑]过来一点…",
        "难过" to "语速变慢、音调降低、句尾拖长。\n示例：[难过]他走了…",
        "悲伤" to "比难过更沉，音调更低、更慢。\n示例：[悲伤]再也回不去了…",
        "生气" to "音量加大、句尾双感叹。\n示例：[生气]你说什么！！",
        "愤怒" to "比生气更强，句尾三感叹、音量最大。\n示例：[愤怒]给我滚！！！",
        "偷摸" to "说悄悄话的感觉：更轻、贴耳气声、语速稍慢、音调压低，像凑近耳边小声说话。\n示例：[偷摸]别出声，有人来了…",
        "低语" to "耳语感，气声最重，比偷摸没那么闷。\n示例：[低语]我只告诉你一个人…",
        "叹息" to "先叹一口气再说话；单独放就是一声叹气。\n示例：[叹息]又失败了…",
        "休息" to "慢、软、放松，懒洋洋的语气。\n示例：[休息]躺一会儿吧…",
        "重点" to "放慢加重，强调这句话。\n示例：[重点]记住，明天九点！",
        "哼" to "傲娇哼声：先哼一声再说话，语速稍慢、尾音上扬、带鼻音气声；单独放就是短促哼一声。\n示例：[哼]才不是为你准备的呢！",
        "御姐音" to "成熟低音，语速稍慢、音调压低、尾音拖长，姐姐的感觉。\n示例：[御姐音]过来，坐下慢慢说…",
        "妩媚" to "气声加重、语速放慢、尾音上扬拖长，带一点轻混响。\n示例：[妩媚]今晚别走了…",
        "停顿" to "停一下（约0.6秒）再继续，不改变情绪。\n示例：你好[停顿]我们走吧",
    )

    /** Long-press explanation sheet for an emotion chip. */
    private fun showEmotionDescription(name: String) {
        val green = accentColor()
        val sheetBg = if (darkMode) Color.parseColor("#101013") else Color.WHITE
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(sheetBg, 28, strokeColor())
            setPadding(dp(24), dp(24), dp(24), dp(20))
        }
        content.addView(label("[$name]", 24f, bold = true, color = green))
        content.addView(label(
            (emotionDescriptions[name] ?: "") +
                "\n可多选叠加：连续多个标签如[御姐音][妩媚]你好，效果叠加。", 16f, color = textColor()).apply {
            setPadding(0, dp(14), 0, 0)
        })
        lateinit var dialog: android.app.Dialog
        content.addView(Button(this).apply {
            text = "插入[$name]"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setShadowLayer(3f, 0f, 1f, Color.argb(90, 0, 0, 0))
            background = rounded(green, 28)
            stateListAnimator = null
            setOnClickListener { dialog.dismiss(); insertEmotionTag(name) }
        }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(20) })
        content.addView(Button(this).apply {
            text = "关闭"
            textSize = 16f
            setTextColor(textColor())
            background = rounded(
                if (darkMode) Color.parseColor("#232327")
                else Color.parseColor("#EFF0F4"), 28, strokeColor())
            stateListAnimator = null
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(12) })
        dialog = android.app.Dialog(this).apply {
            setContentView(content)
            window?.apply {
                setBackgroundDrawable(
                    android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                setLayout(
                    (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT)
                attributes = attributes.apply { y = dp(18) }
                setDimAmount(0.72f)
            }
        }
        dialog.show()
    }

    private fun insertEmotionTag(name: String) {
        val tag = "[$name]"
        val start = input.selectionStart.coerceIn(0, input.text.length)
        val end = input.selectionEnd.coerceIn(start, input.text.length)
        input.text.replace(start, end, tag)
        input.setSelection(start + tag.length)
        input.requestFocus()
    }

    // One unit of generation work: either a chunk of text spoken in one
    // emotion, or a [停顿] silence.
    private sealed class GenJob {
        data class Speech(
            val text: String, val emotion: Int, // bitmask, bit i = preset i
            val isFirst: Boolean, val isLast: Boolean,
            val hasLaughter: Boolean,
            // Kana segment: GPT-SoVITS true clone instead of
            // ZipVoice; text keeps the raw Japanese.
            val isJapanese: Boolean = false,
            // GPT-SoVITS true clone (Japanese always; Chinese
            // only for fine-tuned voices). English / standalone
            // sounds stay on ZipVoice.
            val useGpt: Boolean = false,
            // mua jobs only: level scale from the emotion in
            // force where the kiss sits ([偷摸]/[低语] kiss
            // quieter). The job emotion itself stays 平静 so
            // the emotion DSP cannot muffle the pop.
            val kissLevelScale: Float = 1f,
        ) : GenJob()
        object Pause : GenJob()
    }

    /**
     * Parse inline emotion tags, e.g.
     * "[开心]你好[停顿][兴奋]一块去玩呀！[笑声]".
     * Text before the first tag uses [defaultEmotion] (the picker row);
     * each tag sets the emotion for the text after it until the next
     * tag; CONSECUTIVE tags stack (multi-select, e.g.
     * [御姐音][妩媚]你好 = combined params, strongest punctuation).
     * [停顿] becomes ~0.6s of silence and keeps the emotion.
     * [笑声] with text after it is the laugh emotion for that text;
     * [笑声] with no text after it (end, or another tag next) is a
     * standalone laugh and leaves the current emotion unchanged.
     * Unknown [xxx] is not a tag and stays literal text.
     */
    /** Split Japanese raw text into <=60-char sentence chunks. */
    private fun splitJapanese(segment: String): List<String> {
        val parts = Regex("[^。！？!?\n]+[。！？!?]?")
            .findAll(segment).map { it.value.trim() }
            .filter { it.any { c -> c.isLetterOrDigit() } }.toList()
        val out = ArrayList<String>()
        var cur = ""
        for (part in parts) {
            if (cur.isNotEmpty() && cur.length + part.length > 60) {
                out.add(cur); cur = ""
            }
            if (part.length > 60) {
                if (cur.isNotEmpty()) { out.add(cur); cur = "" }
                var rest = part
                while (rest.length > 60) {
                    val cut = rest.lastIndexOf('、', 60)
                        .takeIf { it > 20 } ?: 60
                    out.add(rest.substring(0, cut + 1))
                    rest = rest.substring(cut + 1)
                }
                cur = rest
            } else {
                cur += part
            }
        }
        if (cur.isNotBlank()) out.add(cur)
        return out.ifEmpty { listOf(segment.trim()) }
    }

    /** Split Chinese raw text into <=48-char sentence chunks for GPT. */
    private fun splitGptZh(segment: String): List<String> {
        val parts = Regex("[^。！？!?；;…\\n]+[。！？!?；;…]?")
            .findAll(segment).map { it.value.trim() }
            .filter { it.any { c -> c.isLetterOrDigit() } }.toList()
        val out = ArrayList<String>()
        var cur = ""
        fun flush() {
            if (cur.isNotBlank()) out.add(cur.trim())
            cur = ""
        }
        for (part in parts) {
            if (part.length > 48) {
                flush()
                var rest = part
                while (rest.length > 48) {
                    var cut = -1
                    for (i in 47 downTo 20) {
                        if (rest[i] in "，、；：,") { cut = i; break }
                    }
                    if (cut < 0) cut = 47
                    out.add(rest.substring(0, cut + 1).trim())
                    rest = rest.substring(cut + 1)
                }
                cur = rest
            } else if (cur.length + part.length > 48) {
                flush(); cur = part
            } else {
                cur += part
            }
        }
        flush()
        return out.ifEmpty { listOf(segment.trim()) }
            .filter { it.any { c -> c.isLetterOrDigit() } }
    }

    /**
     * Split a Chinese/English run for a fine-tuned voice into
     * (text, useGpt) spans: Han spans go to GPT-SoVITS,
     * English phrases stay on ZipVoice (no English G2P for the
     * GPT symbol set in-app). A single short/common Latin token
     * (OK / AI / iPhone) merges into the neighbouring Chinese
     * span and is read the Chinese way by ZhG2p, so mixed
     * sentences do not fragment across engines for one word.
     */
    private fun splitZhEnSpans(text: String): List<Pair<String, Boolean>> {
        data class Span(var text: String, var latin: Boolean)
        val spans = ArrayList<Span>()
        val tokenRe = Regex(
            "[A-Za-z]+(?:['\\-][A-Za-z]+)*|\\d+(?:\\.\\d+)?%?|.",
            RegexOption.DOT_MATCHES_ALL)
        for (m in tokenRe.findAll(text)) {
            val tok = m.value
            val isLatinWord = tok[0] in 'a'..'z' || tok[0] in 'A'..'Z'
            val isHan = tok[0] in '\u4e00'..'\u9fff' ||
                tok[0] in '\u3400'..'\u4dbf'
            when {
                isLatinWord -> {
                    val last = spans.lastOrNull()
                    if (last != null && last.latin) {
                        last.text += tok
                    } else spans.add(Span(tok, true))
                }
                isHan -> {
                    val last = spans.lastOrNull()
                    if (last != null && !last.latin) {
                        last.text += tok
                    } else spans.add(Span(tok, false))
                }
                else -> {
                    // Digits / punctuation / spaces attach to the
                    // span before them (numbers read in that
                    // span's language); leading ones start a
                    // Chinese span.
                    val last = spans.lastOrNull()
                    if (last != null) last.text += tok
                    else spans.add(Span(tok, false))
                }
            }
        }
        // Merge readable single Latin tokens into a neighbouring
        // Chinese span; a script with no Chinese at all keeps
        // them Latin (ZipVoice English).
        if (spans.any { !it.latin && it.text.any { c ->
                c in '\u4e00'..'\u9fff' } }) {
            var i = 0
            while (i < spans.size) {
                val span = spans[i]
                val words = span.text.trim()
                    .split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (span.latin && words.size == 1 &&
                    ZhG2p.latinReadable(words[0])) {
                    val prev = spans.getOrNull(i - 1)
                    val next = spans.getOrNull(i + 1)
                    when {
                        prev != null && !prev.latin -> {
                            prev.text += span.text
                            spans.removeAt(i)
                            continue
                        }
                        next != null && !next.latin -> {
                            next.text = span.text + next.text
                            spans.removeAt(i)
                            continue
                        }
                    }
                }
                i++
            }
            // Re-merge adjacent same-type spans after removals.
            var j = 1
            while (j < spans.size) {
                if (spans[j].latin == spans[j - 1].latin) {
                    spans[j - 1].text += spans[j].text
                    spans.removeAt(j)
                } else j++
            }
        }
        return spans
            .map { it.text.trim() to !it.latin }
            .filter { it.first.any { c -> c.isLetterOrDigit() } }
    }

    private fun parseEmotionJobs(
        text: String, defaultEmotion: Int, gptChinese: Boolean,
    ): List<GenJob> {
        val tagRegex = Regex(
            "\\[(平静|开心|兴奋|笑声|害羞|诱惑|难过|悲伤|生气|愤怒|偷摸|低语|叹息|休息|重点|哼|御姐音|妩媚|停顿)\\]")
        // Tokenize into tag names and the text between them.
        val tokens = mutableListOf<Pair<Boolean, String>>() // isTag to value
        var pos = 0
        for (m in tagRegex.findAll(text)) {
            if (m.range.first > pos) {
                tokens.add(false to text.substring(pos, m.range.first))
            }
            tokens.add(true to m.groupValues[1])
            pos = m.range.last + 1
        }
        if (pos < text.length) tokens.add(false to text.substring(pos))

        val jobs = mutableListOf<GenJob>()
        var currentMask = 1 shl defaultEmotion
        var pendingMask = 0 // tags seen since last text (stacking)
        fun addTextSegment(segment: String, emotion: Int) {
            // Mixed Chinese/Japanese: split into language runs and
            // route each to its engine, concatenated in order with
            // the usual chunk gap. Emotion mask carries across
            // runs. Japanese always uses GPT-SoVITS; Chinese uses
            // it ONLY for fine-tuned voices (1.1.17: ordinary
            // voices sounded less like the reference on GPT
            // zero-shot than on ZipVoice, device verdict
            // 2026-12-24, so 高质量/快速 both stay ZipVoice and
            // differ only in diffusion steps); English phrases
            // stay on ZipVoice either way.
            data class Chunk(
                val text: String, val isJapanese: Boolean,
                val useGpt: Boolean, val hasLaughter: Boolean,
            )
            val chunks = ArrayList<Chunk>()
            for (run in LangRuns.split(segment)) {
                if (run.isJapanese) {
                    for (chunk in splitJapanese(run.text)) {
                        chunks.add(Chunk(chunk, true, true, false))
                    }
                } else if (gptChinese) {
                    for ((spanText, useGpt) in splitZhEnSpans(run.text)) {
                        val parts = if (useGpt) splitGptZh(spanText)
                            else splitText(spanText)
                        val laughter = parts.any { it.contains('哈') }
                        for (chunk in parts) {
                            chunks.add(Chunk(
                                chunk, false, useGpt, laughter))
                        }
                    }
                } else {
                    val parts = splitText(run.text)
                    val laughter = parts.any { it.contains('哈') }
                    for (chunk in parts) {
                        chunks.add(Chunk(chunk, false, false, laughter))
                    }
                }
            }
            // [哼]/[叹息] prefix sound: emotionText prepends 哼，
            // 唉， to the first ZipVoice chunk, but when Japanese
            // comes first that chunk is GPT-SoVITS and the prefix
            // never sounded. Insert it as its own ZipVoice job in
            // front, so both language orders start with the sound.
            val prefixInserted =
                chunks.firstOrNull()?.isJapanese == true &&
                    emotion and ((1 shl 15) or (1 shl 12)) != 0
            if (prefixInserted) {
                for (idx in listOf(15, 12)) {
                    if (emotion and (1 shl idx) == 0) continue
                    jobs.add(GenJob.Speech(
                        if (idx == 15) "哼" else "唉…", emotion,
                        isFirst = true, isLast = false,
                        hasLaughter = false))
                }
            }
            chunks.forEachIndexed { index, chunk ->
                jobs.add(GenJob.Speech(
                    chunk.text, emotion,
                    isFirst = index == 0 && !prefixInserted,
                    isLast = index == chunks.lastIndex,
                    hasLaughter = chunk.hasLaughter,
                    isJapanese = chunk.isJapanese,
                    useGpt = chunk.useGpt))
            }
        }
        fun addSegment(segment: String, emotion: Int) {
            // mua / 么么哒 / 啵: no engine can read these (no
            // lexicon entry, English run drops mua), so they
            // become synthesised kiss segments in place.
            val kissRe = Regex(
                "(?i)mua+~*|么么哒|么么|啵+~*")
            if (kissRe.containsMatchIn(segment)) {
                var pos = 0
                for (m in kissRe.findAll(segment)) {
                    val before = segment.substring(pos, m.range.first)
                    if (before.isNotBlank()) addTextSegment(before, emotion)
                    val count = when {
                        m.value.contains("么么哒") -> 2
                        m.value.startsWith("啵") ->
                            m.value.count { it == '啵' }.coerceIn(1, 4)
                        else -> 1
                    }
                    repeat(count) {
                        jobs.add(GenJob.Speech(
                            "mua", 1, isFirst = false, isLast = false,
                            hasLaughter = false,
                            kissLevelScale =
                                KissSound.levelScaleForEmotion(emotion)))
                    }
                    pos = m.range.last + 1
                }
                val tail = segment.substring(pos)
                if (tail.isNotBlank()) addTextSegment(tail, emotion)
                return
            }
            addTextSegment(segment, emotion)
        }
        fun flushStandalone(mask: Int) {
            // Trailing special tags with no following text speak
            // themselves (stacked DSP), in tag order.
            for (idx in listOf(15, 3, 12)) {
                if (mask and (1 shl idx) == 0) continue
                val text = when (idx) {
                    15 -> "哼"; 3 -> "哈哈"; else -> "唉…"
                }
                jobs.add(GenJob.Speech(
                    text, mask,
                    isFirst = true, isLast = true,
                    hasLaughter = idx == 3))
            }
        }
        tokens.forEachIndexed { i, (isTag, value) ->
            if (!isTag) {
                if (value.isNotBlank()) {
                    if (pendingMask != 0) {
                        currentMask = pendingMask; pendingMask = 0
                    }
                    addSegment(value, currentMask)
                }
            } else if (value == "停顿") {
                if (pendingMask != 0) {
                    if (pendingMask and ((1 shl 15) or (1 shl 3) or
                            (1 shl 12)) != 0) {
                        flushStandalone(pendingMask)
                    } else {
                        currentMask = pendingMask
                    }
                    pendingMask = 0
                }
                jobs.add(GenJob.Pause)
            } else {
                val idx = emotionNames.indexOf(value).coerceAtLeast(0)
                // 平静 resets the stack; others accumulate while
                // tags are consecutive (pendingMask != 0).
                pendingMask = if (idx == 0) 1
                    else pendingMask or (1 shl idx)
                val next = tokens.getOrNull(i + 1)
                val nextIsText = next != null && !next.first &&
                    next.second.any { it.isLetterOrDigit() }
                val nextIsTag = next != null && next.first &&
                    next.second != "停顿"
                if (!nextIsText && !nextIsTag) {
                    // End (or pause next): specials speak themselves,
                    // plain trailing tags just set current emotion.
                    if (pendingMask and ((1 shl 15) or (1 shl 3) or
                            (1 shl 12)) != 0 &&
                        !(next != null && next.first)) {
                        flushStandalone(pendingMask)
                    } else if (pendingMask and ((1 shl 15) or (1 shl 3) or
                            (1 shl 12)) == 0) {
                        currentMask = pendingMask
                    }
                    // pause-next special case handled at 停顿 above
                    if (!(next != null && next.first)) pendingMask = 0
                }
            }
        }
        // A pause with nothing before/after it is just dead air.
        while (jobs.firstOrNull() is GenJob.Pause) jobs.removeAt(0)
        while (jobs.lastOrNull() is GenJob.Pause) {
            jobs.removeAt(jobs.lastIndex)
        }
        return jobs
    }


    /**
     * One GPT-SoVITS segment (Japanese, or Chinese for a
     * fine-tuned voice) at 24kHz, peak-normalised like the old
     * Japanese path. FT Chinese additionally gets WSOLA tempo
     * correction toward the reference speech rate, with the
     * speed slider and emotion multiplier stacked on top;
     * Japanese keeps its measured parameters untouched (no
     * tempo except the FT fixed factor, denoise on,
     * 80-phoneme prompt cap).
     */
    private fun generateGptSegment(
        job: GenJob.Speech,
        gptDir: File,
        refRaw: FloatArray,
        extraRefs: List<FloatArray>,
        refPhonemes: LongArray,
        refRate: Double,
        baseSpeed: Float,
        voice: Voice,
    ): FloatArray {
        val ftOverride = if (voice.isFt) {
            File(File(voice.ftDir), "model")
        } else null
        val voiceKey = voice.assetPath +
            voice.extraRefPaths.joinToString("|", prefix = "|") +
            "|" + voice.packId
        val audio32: FloatArray
        var hanMapped = 0
        if (job.isJapanese) {
            // Genie prepends 。 to avoid dropping the first
            // sentence (unchanged Japanese behaviour).
            val phonemes = JaG2p.phonemeIds(
                "。" + japaneseToRomaji(job.text))
            if (phonemes.isEmpty()) {
                throw IllegalStateException("日语文案没有可读的假名")
            }
            audio32 = JaEngine.generateGpt(
                this, gptDir,
                targetPhonemes = phonemes,
                refPhonemes = refPhonemes,
                ref24k = refRaw,
                extraRefs24k = extraRefs,
                voiceKey = voiceKey,
                denoiseRef = !voice.isFt,
                refPhonemeCap = if (voice.isFt) 160 else 80,
                label = "日语",
                onStatus = { setStatus(it) },
                overrideDir = ftOverride,
                exactRef = voice.isFt)
        } else {
            val text = emotionText(
                job.text, job.emotion,
                isFirst = job.isFirst, isLast = job.isLast,
                hasLaughter = job.hasLaughter)
            val result = ZhG2p.analyze(this, text)
            hanMapped = result.hanMapped
            if (result.dropped.isNotEmpty()) {
                JaEngine.log(this,
                    "zh g2p dropped '${result.dropped}' " +
                        "(${result.hanMapped}/${result.hanTotal} han) " +
                        "in '${job.text.take(40)}'")
            }
            if (result.phonemeIds.isEmpty() || hanMapped == 0) {
                throw IllegalStateException("中文文案没有可读的汉字")
            }
            // Too many unmapped chars would silently lose words;
            // fall back to ZipVoice for this segment instead.
            if (result.dropped.length >= 2 &&
                result.dropped.length * 3 > result.hanTotal) {
                throw IllegalStateException(
                    "文案里生僻字太多（${result.dropped}）")
            }
            audio32 = JaEngine.generateGpt(
                this, gptDir,
                targetPhonemes = result.phonemeIds,
                refPhonemes = refPhonemes,
                ref24k = refRaw,
                extraRefs24k = extraRefs,
                voiceKey = voiceKey,
                denoiseRef = false,
                refPhonemeCap = if (voice.isFt) 160 else 96,
                label = "中文",
                onStatus = { setStatus(it) },
                overrideDir = ftOverride,
                exactRef = voice.isFt)
        }
        var samples = JaEngine.resample(audio32, 32000, 24000)
        if (job.isJapanese && voice.isFt) {
            // Quantized FT output ran ~23% slow on desktop; the
            // Chinese path corrects by measured rate below, the
            // Japanese path gets the fixed factor. Slider and
            // emotion multipliers stack the same way.
            val total = (1.23f * baseSpeed *
                emotionSpeedMultiplier(job.emotion))
                .coerceIn(0.5f, 1.75f)
            JaEngine.log(this, "ft ja tempo total=$total")
            if (kotlin.math.abs(total - 1f) > 0.03f) {
                samples = Tempo.timeStretch(samples, 24000, total)
            }
        }
        if (!job.isJapanese) {
            // Tempo: match the reference rate first (GPT output
            // ran ~25% slow on the desktop sample), then the
            // slider and emotion multipliers stack on top.
            // Same silence trim as the reference rate: GPT
            // output carries fixed head/tail silence, which on
            // a short sentence (default script = 10 chars)
            // crushed actualRate and slammed the correction
            // into the 1.40 clamp — rushed, warbly WSOLA.
            val actualSeconds = Tempo.trimmedSeconds(samples, 24000)
            val actualRate = if (actualSeconds > 0) {
                hanMapped / actualSeconds
            } else 0.0
            val match = Tempo.rateFactor(refRate, actualRate, hanMapped)
            val total = (match * baseSpeed *
                emotionSpeedMultiplier(job.emotion))
                .coerceIn(0.5f, 1.75f)
            JaEngine.log(this,
                "zh tempo refRate=$refRate actualRate=$actualRate " +
                    "match=$match total=$total")
            if (kotlin.math.abs(total - 1f) > 0.03f) {
                samples = Tempo.timeStretch(samples, 24000, total)
            }
        }
        // VITS level varies and every later stage only turns
        // down; normalize to peak 0.85 (max +24dB) before
        // emotion DSP so quiet takes are actually audible.
        var pk = 0f
        for (v in samples) {
            if (v.isFinite()) {
                val a = kotlin.math.abs(v)
                if (a > pk) pk = a
            }
        }
        if (pk > 0.001f && pk < 0.85f) {
            val g = minOf(0.85f / pk, 16f)
            for (i in samples.indices) samples[i] *= g
        }
        return samples
    }

    // Set when script/voice/speed/mode/effect changes while a
    // generation is running: the finished audio no longer matches
    // the UI, so it must not turn the FAB into ▶.
    @Volatile private var genDirty = false

    private fun resetFabToGenerate() {
        if (generating) { genDirty = true; return }
        if (player?.isPlaying == true) {
            try { player?.pause(); playerPaused = true } catch (e: Exception) {}
            if (::playBtn.isInitialized) playBtn.text = "▶ 播放"
        }
        fabPlayReady = false
        generateFab?.apply {
            state = FabIconView.State.MIC
            contentDescription = "生成配音"
            isEnabled = true
            setAlpha(1f)
        }
    }

    private fun setFabPlayReady() {
        fabPlayReady = true
        regenBtn?.apply { isEnabled = true; alpha = 1f }
        generateFab?.apply {
            state = FabIconView.State.PLAY
            contentDescription = "播放配音，长按下载"
            isEnabled = true
            setAlpha(1f)
        }
        toast("生成好了，点 ▶ 播放，长按下载")
    }

    /** Keep the floating button + result-card button in sync. */
    private fun syncPlayIcons(playing: Boolean) {
        if (::playBtn.isInitialized) {
            playBtn.text = if (playing) "⏸ 暂停" else "▶ 播放"
        }
        if (fabPlayReady) {
            generateFab?.apply {
                state = if (playing) FabIconView.State.PAUSE else FabIconView.State.PLAY
                contentDescription =
                    if (playing) "暂停播放，长按下载" else "播放配音，长按下载"
            }
        }
    }

    private fun onGenerate() {
        if (generating) return
        if (generationBusy) {
            toast("上一条还在生成（或模型下载中），稍等一下")
            return
        }
        val text = input.text.toString().trim()
        if (text.isEmpty()) {
            toast("先输入要配音的文字")
            return
        }
        // Snapshot the picker emotion as the default for untagged text;
        // inline [情绪] tags override it per segment. Emotion speed
        // multipliers stack on the slider speed for this run only
        // (saved per-voice speed is untouched).
        // Snapshot the voice first: FT voices route Chinese and
        // Japanese through their fine-tuned GPT weights whatever
        // the quality capsule says; English stays on ZipVoice.
        val voice = allVoices().getOrNull(
            selectedVoiceIndex.coerceIn(0, (allVoices().size - 1).coerceAtLeast(0)))
        if (voice == null) {
            toast("还没有音色，先去音色页录音克隆，或到解析页提取声音")
            showPage(1)
            return
        }
        // FT weights missing/corrupt: degrade to ZipVoice openly
        // instead of silently generating with base weights.
        val ftProblem = when {
            voice.ftMissing -> "微调权重未包含在备份里，已改用快速模式生成，请重新导入微调音色包。"
            voice.isFt -> FtPack.installedProblem(File(voice.ftDir))
                ?.let { "微调权重有问题（$it），已改用快速模式生成，请重新导入微调音色包。" }
            else -> null
        }
        val ftUsable = voice.isFt && ftProblem == null
        // 语气跟样本一样 (1.1.19): untagged text uses the
        // clone-time analysed (or manually set) emotion of the
        // voice as the default; inline [情绪] tags override it
        // per segment, [平静] resets. Standalone-sound presets
        // (笑声/叹息/哼) never become a default tone.
        val defaultEmotion = emotionNames.indexOf(voice.emotion)
            .takeIf { it > 0 && it !in listOf(3, 12, 15) } ?: 0
        val jobs = parseEmotionJobs(
            text, defaultEmotion,
            // Chinese GPT only for fine-tuned voices (see
            // parseEmotionJobs); ordinary Chinese is ZipVoice
            // in both quality modes since 1.1.17.
            gptChinese = ftUsable)
        val speechJobs = jobs.filterIsInstance<GenJob.Speech>()
        if (speechJobs.isEmpty()) {
            toast("先输入要配音的文字")
            return
        }
        val baseSpeed = this.speed
        val steps = qualitySteps
        val effect = effectPreset

        stopPreview()
        generating = true
        generationBusy = true
        genDirty = false
        cancelModelDownload = false
        fabPlayReady = false
        // Keep the FAB tappable so a model download can be cancelled;
        // play/share are disabled so they cannot grab the half-written
        // last.mp3 or queue behind this generation with a stale name.
        generateFab?.apply { isEnabled = true; setAlpha(0.6f); state = FabIconView.State.BUSY }
        regenBtn?.apply { isEnabled = false; alpha = 0.45f }
        if (::playBtn.isInitialized) { playBtn.isEnabled = false; playBtn.alpha = 0.45f }
        shareBtn?.apply { isEnabled = false; alpha = 0.45f }
        progress.visibility = View.VISIBLE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Release (not stop) so no stale player survives into the
        // next play tap holding the previous take's file.
        releasePlayer()

        executor.execute {
            val started = System.currentTimeMillis()
            try {
                ensureEngineLibs()
                val hasJapanese = speechJobs.any { it.isJapanese }
                val hasGpt = speechJobs.any { it.useGpt }
                val hasZipVoice = speechJobs.any { !it.useGpt }
                // GPT-only scripts skip the ZipVoice model
                // download; mixed scripts fetch both packs. A GPT
                // failure falls back per segment (below), which
                // downloads the ZipVoice model lazily then.
                if (hasZipVoice) ensureModelDownloaded()
                var gptDir: File? = null
                var gptNotice: String? = ftProblem
                if (hasGpt && ftProblem == null) {
                    try {
                        gptDir = ensureJaModel()
                    } catch (e: Throwable) {
                        if (e is InterruptedException) throw e
                        // Japanese has no fallback engine; Chinese
                        // 高质量 falls back to ZipVoice with a
                        // notice instead of failing the take.
                        if (hasJapanese && !ftUsable) throw e
                        JaEngine.log(this@MainActivity,
                            "gpt model unavailable, fallback: ${e.message}")
                        gptNotice = if (ftUsable) {
                            "底座模型没下载好，微调音色已改用快速模式生成。"
                        } else {
                            "真克隆模型没下载好，已改用快速模式生成。"
                        }
                    }
                }
                if (gptDir != null) {
                    // Free ZipVoice + ASR sessions before the GPT
                    // model loads: together they held several
                    // hundred MB and OOMed generation. ZipVoice
                    // reloads lazily for a following segment.
                    try { tts?.release() } catch (e: Exception) {}
                    tts = null
                    Asr.release()
                    System.gc()
                }
                var engine: OfflineTts? = null
                val refRaw = readReferenceWav(voice.assetPath)
                // Adaptive prompt cleanup (1.1.18): clean stored
                // references pass through exactly as 1.1.13
                // (always-on denoise dulled likeness); only a
                // high noise floor gets light denoise. GPT keeps
                // the raw clip; JaEngine decides per language.
                val ref = cleanReferenceCache.getOrPut(voice.assetPath) {
                    RefAudio.clean(refRaw, selectWindow = false)
                }
                // Extra reference segments (multi-segment
                // embedding average); old voices have none.
                val extraRefs = voice.extraRefPaths.mapNotNull { path ->
                    try { readReferenceWav(path) }
                    catch (e: Exception) { null }
                }
                // Reference phonemes by reference script: kana ->
                // Japanese, otherwise Chinese pinyin. A Chinese
                // voice can speak Japanese and vice versa.
                val refHasKana = voice.referenceText.any {
                    it in '\u3040'..'\u30ff' }
                val refPhonemes = if (refHasKana) {
                    JaG2p.phonemeIds(
                        japaneseToRomaji(voice.referenceText))
                } else {
                    ZhG2p.phonemeIds(this@MainActivity, voice.referenceText)
                }
                // Reference speech rate (Han chars/sec) for GPT
                // Chinese tempo matching; 0 = unknown (Japanese
                // reference, or text too short to trust).
                val refHanChars = voice.referenceText.count {
                    it in '\u4e00'..'\u9fff' }
                // Trim leading/trailing silence: the stored
                // reference can carry head/tail dead air that
                // dilutes the rate and then over/under-corrects
                // every generated segment (1.1.15 语速不对）.
                val refSeconds = Tempo.trimmedSeconds(refRaw, 24000)
                val refRate = if (!refHasKana && refHanChars >= 8 &&
                    refSeconds >= 2.0) {
                    refHanChars / refSeconds
                } else 0.0
                var englishNotice = false
                var prevWasKiss = false
                // Real mua resolved once per take (stored file,
                // or detected across main + extra references
                // for a pre-1.1.20 voice); spans recorded for
                // the level post-pass after the loop.
                var realKiss: FloatArray? = null
                var kissResolved = false
                val kissRanges = ArrayList<KissSound.KissRange>()
                val all = ArrayList<Float>()
                var sampleRate = 24000
                var speechIndex = 0
                var afterPause = false
                for (job in jobs) {
                    when (job) {
                        is GenJob.Pause -> {
                            // [停顿]: ~0.6s silence total (the usual
                            // 0.25s chunk gap is skipped after it, so
                            // it does not silently become 0.85s).
                            if (all.isNotEmpty()) {
                                repeat((sampleRate * 0.6f).toInt()) {
                                    all.add(0f)
                                }
                            }
                            afterPause = true
                        }
                        is GenJob.Speech -> {
                            speechIndex++
                            val emoTag = emoLabel(job.emotion)
                                .let { if (it.isEmpty()) "" else "（$it）" }
                            setStatus("正在生成第 $speechIndex/${speechJobs.size} 段$emoTag…\n「${job.text.take(40)}」")
                            var segmentSamples: FloatArray? = null
                            if (job.text == "mua") {
                                // Prefer the voice's own recorded
                                // mua (stored at extraction, or
                                // found in the references of a
                                // voice extracted before 1.1.20 —
                                // main AND extra segments: the
                                // mua sits at the clip tail,
                                // usually outside the main
                                // window); synth only when there
                                // is none. Level is matched in a
                                // post-pass (KissSound.levelKisses)
                                // so a sentence-initial mua can
                                // match the speech after it and
                                // the synth gets matched too.
                                if (!kissResolved) {
                                    kissResolved = true
                                    realKiss = try {
                                        if (voice.kissPath.isNotEmpty()) {
                                            readReferenceWav(
                                                voice.kissPath)
                                        } else {
                                            Interjections.extractKissFrom(
                                                listOf(refRaw) +
                                                    extraRefs, 24000)
                                        }
                                    } catch (e: Exception) { null }
                                }
                                segmentSamples =
                                    if (realKiss != null &&
                                        realKiss!!.isNotEmpty()) {
                                        realKiss!!.copyOf()
                                    } else {
                                        KissSound.synth(24000, 1)
                                    }
                            }
                            if (segmentSamples == null &&
                                job.useGpt && gptDir != null) {
                                // Mixed script: ZipVoice would sit
                                // in memory through the GPT model
                                // load (the 1.1.9 OOM). Release it;
                                // a later ZipVoice segment reloads
                                // it via ensureEngine().
                                if (engine != null) {
                                    try { engine!!.release() } catch (e: Exception) {}
                                    engine = null
                                    tts = null
                                    System.gc()
                                }
                                try {
                                    segmentSamples = generateGptSegment(
                                        job, gptDir, refRaw, extraRefs,
                                        refPhonemes, refRate, baseSpeed,
                                        voice)
                                } catch (e: Throwable) {
                                    if (e is InterruptedException) throw e
                                    // Japanese: no fallback, surface
                                    // the failure. Chinese 高质量：
                                    // fall back to ZipVoice for this
                                    // segment and say so; never fake
                                    // a GPT success.
                                    if (job.isJapanese && !ftUsable) throw e
                                    JaEngine.log(this@MainActivity,
                                        "gpt segment fallback: " +
                                            "${e.javaClass.name}: ${e.message}")
                                    gptNotice = if (ftUsable) {
                                        "微调生成失败，已改用快速模式生成。"
                                    } else {
                                        "真克隆生成失败，已改用快速模式生成。"
                                    }
                                    segmentSamples = null
                                }
                                System.gc()
                            }
                            if (segmentSamples == null) {
                                if (ftUsable && !job.useGpt &&
                                    job.text.any {
                                        it in 'a'..'z' || it in 'A'..'Z'
                                    } && job.text.none {
                                        it in '\u4e00'..'\u9fff'
                                    }) {
                                    englishNotice = true
                                }
                                // Fallback path may need the
                                // ZipVoice model downloaded first.
                                ensureModelDownloaded()
                                val gen = GenerationConfig(
                                    silenceScale = 0.2f,
                                    speed = (baseSpeed *
                                        emotionSpeedMultiplier(job.emotion))
                                        .coerceIn(0.5f, 1.6f),
                                    referenceAudio = ref,
                                    referenceSampleRate = 24000,
                                    referenceText =
                                        japaneseToRomaji(voice.referenceText),
                                    numSteps = steps,
                                )
                                if (engine == null) engine = ensureEngine()
                                val audio = engine!!.generateWithConfig(
                                    emotionText(
                                        job.text, job.emotion,
                                        isFirst = job.isFirst,
                                        isLast = job.isLast,
                                        hasLaughter = job.hasLaughter,
                                    ), gen)
                                segmentSamples = audio.samples
                                // 语速跟样本一样 (1.1.19): ZipVoice
                                // copies prompt prosody only loosely,
                                // so measure the segment rate (silence
                                // trimmed both sides) and WSOLA-correct
                                // toward the reference rate. Slider and
                                // emotion multipliers scale the target,
                                // so slider=1.0 matches the sample and
                                // an offset slider still offsets.
                                // Conservative damping/clamp (see
                                // Tempo.zipRateFactor): 1.1.15 rushed
                                // when correction was full-strength.
                                val segHan = job.text.count {
                                    it in '\u4e00'..'\u9fff' }
                                if (refRate > 0 && segHan >= 8) {
                                    val segSeconds = Tempo.trimmedSeconds(
                                        segmentSamples!!, 24000)
                                    if (segSeconds > 0) {
                                        val target = refRate * baseSpeed *
                                            emotionSpeedMultiplier(job.emotion)
                                        val factor = Tempo.zipRateFactor(
                                            target, segHan / segSeconds,
                                            segHan)
                                        JaEngine.log(this@MainActivity,
                                            "zip tempo refRate=$refRate " +
                                                "target=$target " +
                                                "actual=${segHan / segSeconds} " +
                                                "factor=$factor")
                                        if (kotlin.math.abs(factor - 1f) > 0.03f) {
                                            segmentSamples =
                                                Tempo.timeStretch(
                                                    segmentSamples!!, 24000,
                                                    factor)
                                        }
                                    }
                                }
                            }
                            if (all.isNotEmpty() && !afterPause) {
                                // 么么哒 repeats sit closer than
                                // sentence chunks (0.16s vs 0.25s).
                                val gap = if (prevWasKiss &&
                                    job.text == "mua") {
                                    (sampleRate * 0.16f).toInt()
                                } else sampleRate / 4
                                repeat(gap) { all.add(0f) }
                            }
                            prevWasKiss = job.text == "mua"
                            afterPause = false
                            // DSP per segment so mixed emotions each get
                            // their own pitch/gain/whisper treatment;
                            // edge fades stop boundary clicks.
                            val seg = segmentSamples!!
                            for (i in seg.indices) {
                                val v = seg[i]
                                seg[i] =
                                    if (v.isFinite())
                                        v.coerceIn(-2f, 2f) else 0f
                            }
                            val segment = applyEmotionAudio(
                                trimSegmentArtifacts(
                                    seg, sampleRate,
                                    skipHead = job.text.trim() in
                                        listOf("哈哈", "唉…", "唉", "哼",
                                            "mua") ||
                                        job.text.trimStart().firstOrNull()
                                            in listOf('嗯', '啊', '哦',
                                                '哎', '呜', '唉', '嘿',
                                                '哈')),
                                job.emotion)
                            fadeSegmentEdges(segment, sampleRate)
                            for (s in segment) all.add(s)
                            if (job.text == "mua") {
                                kissRanges.add(KissSound.KissRange(
                                    all.size - segment.size, all.size,
                                    job.kissLevelScale))
                            }
                        }
                    }
                }
                val generationNotice = listOfNotNull(
                    gptNotice,
                    if (englishNotice) "英文段用快速模式生成。" else null,
                ).joinToString("").ifEmpty { null }
                // Kiss level post-pass: now the speech on both
                // sides exists, so sentence-initial mua matches
                // what follows and the synth fallback is matched
                // like a real segment (偷摸/低语 scaled down).
                val joined = FloatArray(all.size) { all[it] }
                KissSound.levelKisses(joined, kissRanges, sampleRate)
                // 音效混响 on the whole take (酒吧 randomises per run),
                // then DC block + gentle top-end lowpass + peak ceiling
                // + edge fades: the anti-电流音 final chain.
                val samples = applyEffect(joined, sampleRate, effect)
                polishAudio(samples, sampleRate)
                setStatus("配音生成好了，正在转成 MP3…")
                // Unique file per generation: overwriting last.mp3 in
                // place left any existing player / MediaPlayer cache
                // pointing at a truncated-then-rewritten file, which
                // played as silence. Old take is deleted after.
                val outFile = File(cacheDir,
                    "last-${System.currentTimeMillis()}.mp3")
                // Content validation, not just file size: a silent
                // take encodes to the same CBR size as a real one.
                run {
                    var pk = 0f; var sumSq = 0.0
                    for (v in samples) {
                        if (v.isFinite()) {
                            val a = kotlin.math.abs(v)
                            if (a > pk) pk = a
                            sumSq += v.toDouble() * v
                        }
                    }
                    val rms = if (samples.isEmpty()) 0.0
                        else kotlin.math.sqrt(sumSq / samples.size)
                    JaEngine.log(this@MainActivity,
                        "take n=${samples.size} peak=$pk rms=$rms")
                    if (samples.size < sampleRate / 10 ||
                        pk < 0.01f || rms < 0.001) {
                        throw IllegalStateException(
                            "生成的音频近乎静音，重新生成一下")
                    }
                }
                Mp3Encoder.encode(samples, sampleRate, outFile)
                val expectedBytes =
                    samples.size.toLong() * 16000 / sampleRate
                if (outFile.length() < expectedBytes / 2) {
                    throw IllegalStateException(
                        "生成的音频文件异常（${outFile.length()} 字节），重新生成一下")
                }
                val previous = lastFile
                lastFile = outFile
                if (previous != null && previous != outFile &&
                    previous.parentFile == cacheDir) {
                    try { previous.delete() } catch (e: Exception) {}
                }
                generatedScript = text
                val seconds = samples.size.toFloat() / sampleRate
                val took = (System.currentTimeMillis() - started) / 1000
                runOnUiThread {
                    playBtn.isEnabled = true; playBtn.alpha = 1f
                    regenBtn?.apply { isEnabled = true; alpha = 1f }
                    shareBtn?.apply { isEnabled = true; alpha = 1f }
                    // Edited/switched during generation: this audio is
                    // the old script/settings. Keep 🎙 so the next tap
                    // regenerates; play/share still work on this take
                    // (named from generatedScript, so no mismatch).
                    if (genDirty) {
                        fabPlayReady = false
                        regenBtn?.apply { isEnabled = true; alpha = 1f }
                        generateFab?.apply {
                            state = FabIconView.State.MIC; isEnabled = true; setAlpha(1f)
                            contentDescription = "生成配音"
                        }
                    } else setFabPlayReady()
                    val usedEmotions = speechJobs.map { it.emotion }
                        .distinct().filter { emoLabel(it).isNotEmpty() }
                    val emoTag = when {
                        usedEmotions.size > 1 -> "（多情绪）"
                        usedEmotions.size == 1 ->
                            "（${emoLabel(usedEmotions[0])}）"
                        else -> ""
                    }
                    val tail = if (genDirty) {
                        "生成期间改过文案/设置，这是改之前的音频；" +
                            "点✨按新设置重新生成，播放/分享仍是这一条。"
                    } else "点 ▶ 播放，长按下载。"
                    setStatus(("生成好了$emoTag（${effectNames[effect]}音效）：" +
                        "%.1f 秒音频，用了 %d 秒。$tail")
                        .format(seconds, took) +
                        (generationNotice?.let { "\n$it" } ?: ""))
                }
            } catch (e: Throwable) {
                // UnsatisfiedLinkError / OutOfMemoryError are Errors,
                // not Exceptions: catching only Exception let the
                // Japanese engine crash the whole app. Surface the
                // reason instead, and keep a log for diagnosis.
                if (e is InterruptedException) throw e
                JaEngine.log(this@MainActivity,
                    "generation failed: ${e.javaClass.name}: ${e.message}")
                val reason = when (e) {
                    is UnsatisfiedLinkError ->
                        "日语引擎加载失败（${e.message}）"
                    is OutOfMemoryError ->
                        "内存不足，关掉其他应用或换短一点的文案再试"
                    else -> e.message ?: e.javaClass.simpleName
                }
                setStatus("生成失败：$reason\n可以换一段短一点的文字再试。")
                toast("生成失败：$reason")
            } finally {
                generating = false
                generationBusy = false
                runOnUiThread {
                    if (!fabPlayReady) {
                        // Direct restore (resetFabToGenerate would see
                        // generating=false now, but keep it explicit).
                        generateFab?.apply {
                            state = FabIconView.State.MIC; isEnabled = true; setAlpha(1f)
                            contentDescription = "生成配音"
                        }
                    }
                    val hasFile = lastFile?.exists() == true
                    if (::playBtn.isInitialized) {
                        playBtn.isEnabled = hasFile
                        playBtn.alpha = if (hasFile) 1f else 0.45f
                    }
                    regenBtn?.apply {
                        isEnabled = hasFile
                        alpha = if (hasFile) 1f else 0.45f
                    }
                    shareBtn?.apply {
                        isEnabled = hasFile
                        alpha = if (hasFile) 1f else 0.45f
                    }
                    progress.visibility = View.GONE
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }
    }

    // ------------------------------------------------------------- play

    private fun releasePlayer() {
        try { player?.release() } catch (e: Exception) {}
        player = null
        playerFilePath = null
        playerPaused = false
    }

    private fun onPlay() {
        if (generating) { toast("正在生成，稍等一下"); return }
        stopPreview()
        val file = lastFile
        if (file == null || !file.exists() || file.length() == 0L) {
            toast("还没有可播放的音频，先生成一条")
            return
        }
        try {
            val current = player
            if (current != null && playerFilePath == file.absolutePath) {
                if (current.isPlaying) {
                    current.pause()
                    playerPaused = true
                    syncPlayIcons(false)
                    return
                }
                if (playerPaused) {
                    current.start()
                    playerPaused = false
                    syncPlayIcons(true)
                    return
                }
                // Completed / stopped / errored: fall through and
                // load the file fresh rather than start() on a
                // player in an unknown state.
            }
            releasePlayer()
            val fresh = MediaPlayer()
            player = fresh
            playerFilePath = file.absolutePath
            playerPaused = false
            fresh.setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(
                        android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build())
            fresh.setDataSource(file.absolutePath)
            fresh.setOnCompletionListener {
                playerPaused = false
                syncPlayIcons(false)
            }
            fresh.setOnErrorListener { _, what, extra ->
                toast("播放失败（错误 $what/$extra），重新生成一下")
                releasePlayer()
                syncPlayIcons(false)
                true
            }
            fresh.prepare()
            if (fresh.duration <= 0) {
                toast("音频文件读不出来（${file.length()} 字节），重新生成一下")
                releasePlayer()
                syncPlayIcons(false)
                return
            }
            fresh.start()
            if (!fresh.isPlaying) {
                toast("播放没启动起来，再点一次")
                syncPlayIcons(false)
                return
            }
            syncPlayIcons(true)
        } catch (e: Exception) {
            toast("播放失败：${e.message ?: e.javaClass.simpleName}")
            releasePlayer()
            syncPlayIcons(false)
        }
    }

    // ------------------------------------------------------ save / share

    private fun onSave(shareAfter: Boolean) {
        if (generating) { toast("正在生成，稍等一下"); return }
        val file = lastFile ?: return
        if (!file.exists()) { toast("音频文件不在了，重新生成一下"); return }
        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
            toast("请先允许存储权限，然后再点一次保存")
            return
        }
        val name = scriptFileName()
        executor.execute {
            try {
                val uri = saveToDownloads(file, name)
                setStatus("已保存到「下载/X配音/$name」")
                if (shareAfter && uri != null) {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "audio/mpeg"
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

    /** Saved/shared MP3 name comes from the script itself: emotion tags
     *  stripped, illegal filename characters removed, ~40 chars max. */
    private fun scriptFileName(): String {
        val raw = generatedScript
            ?: if (::input.isInitialized) input.text.toString() else ""
        val cleaned = raw
            .replace(Regex("\\[(平静|开心|兴奋|笑声|害羞|诱惑|难过|悲伤|生气|愤怒|偷摸|低语|叹息|休息|重点|哼|御姐音|妩媚|停顿)]"), "")
            .replace(Regex("[/\\\\:*?\"<>|\\r\\n\\t]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim().trim('.', ' ')
        val base = cleaned.take(40).trimEnd { it.isHighSurrogate() }.trim().trim('.', ' ')
        return if (base.isEmpty()) {
            "X配音-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".mp3"
        } else "$base.mp3"
    }

    private fun saveToDownloads(src: File, name: String, mime: String = "audio/mpeg"): Uri? {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/X配音")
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
            "X配音"
        )
        dir.mkdirs()
        val dest = File(dir, name)
        src.copyTo(dest, overwrite = true)
        return Uri.fromFile(dest)
    }



    /**
     * ASR for clone reference text with honest first-use download
     * UX: real percent + speed in [statusView], tap the status to
     * cancel, and failures are returned as an error string for the
     * caller to show (never silently swallowed into empty text).
     * Returns heard text to error-or-null.
     */
    private fun transcribeForClone(
        wav: File, statusView: TextView, hint: String = "",
    ): Pair<String, String?> {
        cancelCloneDownload = false
        runOnUiThread {
            statusView.setOnClickListener {
                cancelCloneDownload = true
                statusView.text = "正在取消下载…"
            }
        }
        // Japanese/Korean/English speech: the Chinese Paraformer
        // returns non-empty garble (mixed latin fragments), so the
        // old "blank or too short" fallback never fired — measured
        // 2026-12-21 on a Kansai-dialect Douyin sample whose title
        // has no kana: Paraformer gave "your ski ol ..." while
        // SenseVoice gave kana. Route to SenseVoice when the hint
        // (video title/author) has kana, the Chinese result looks
        // garbled, or the multilingual model is already downloaded.
        fun garbled(text: String): Boolean {
            val letters = text.count { it.isLetter() }
            if (letters == 0) return true
            val latin = text.count { it in 'a'..'z' || it in 'A'..'Z' }
            val cjk = text.count { it in '\u4e00'..'\u9fff' }
            return latin > letters * 0.15 || cjk < letters * 0.5
        }
        fun multi(): String {
            runOnUiThread {
                statusView.text = "正在用多语言模型识别（日语等）…"
            }
            return Asr.transcribeMultilingual(
                this, wav,
                isCancelled = { cancelCloneDownload },
            ) { msg ->
                runOnUiThread {
                    statusView.text = "$msg（点这里取消）"
                }
            }
        }
        // 语气词/mua: keep ASR interjections as-is (nothing
        // strips them), normalise kiss spellings to mua, and
        // detect an isolated lip pop ASR cannot tokenise.
        fun finish(text: String): String {
            var t = Interjections.normalizeAsr(text)
            try {
                val samples = readReferenceWav(wav.absolutePath)
                val dur = samples.size / 24000.0
                val hits = Interjections.detectKiss(samples, 24000)
                if (hits.isNotEmpty()) {
                    t = Interjections.insertKisses(t, hits, dur)
                }
            } catch (e: Exception) { /* transcript stands */ }
            return t
        }
        return try {
            if (hasKana(hint)) {
                val m = multi()
                if (m.isNotBlank()) return finish(m) to null
            }
            runOnUiThread { statusView.text = "正在识别视频里说的话…" }
            val heard = Asr.transcribeWav(
                this, wav,
                isCancelled = { cancelCloneDownload },
            ) { msg ->
                runOnUiThread {
                    statusView.text = "$msg（点这里取消）"
                }
            }
            val durationSec = (wav.length() / 48000.0).coerceAtLeast(1.0)
            val suspicious = heard.isBlank() || garbled(heard) ||
                heard.length < durationSec * 1.0 ||
                Asr.hasSenseModel(this)
            if (!suspicious) return finish(heard) to null
            try {
                val m = multi()
                when {
                    m.isNotBlank() && (hasKana(m) || garbled(heard) ||
                        m.length > heard.length) -> finish(m) to null
                    heard.isNotBlank() && !garbled(heard) ->
                        finish(heard) to null
                    m.isNotBlank() -> finish(m) to null
                    else -> finish(heard) to null
                }
            } catch (e: Exception) {
                if (heard.isNotBlank() && !garbled(heard)) {
                    finish(heard) to null
                } else {
                    "" to ("多语言识别失败：${e.message}。" +
                        "可点「日语/多语言重新识别」重试或手动填参考文字")
                }
            }
        } catch (e: Exception) {
            "" to (e.message ?: "识别失败")
        } finally {
            runOnUiThread { statusView.setOnClickListener(null) }
        }
    }

    // ------------------------------------------------------------ douyin
    private var douyinVideo: DouyinVideo? = null
    private var parseResultCard: LinearLayout? = null
    private var parseResultTitle: TextView? = null
    private var parseResultMeta: TextView? = null
    private var parseHistoryBox: LinearLayout? = null
    private var parseLinkInput: EditText? = null
    private var voiceStatus: TextView? = null
    private var douyinBusy = false

    /** Long-press on a voice card: jump to the author's Douyin
     *  homepage. The app scheme snssdk1128://user/profile/<id>
     *  needs the numeric uid; passing the sec_uid opens a blank
     *  page. Numeric uid -> scheme; else https homepage via the
     *  Douyin package, then a chooser, then the share/video link.
     *  Voices extracted before links were stored are backfilled
     *  from parse history, else offered paste-a-link. */
    private fun openVoiceDouyin(voice: Voice) {
        var url = voice.douyinUrl.trim()
        var secUid = voice.douyinSecUid.trim()
        var uid = voice.douyinUid.trim()
        if (url.isEmpty() && secUid.isEmpty() && uid.isEmpty()) {
            val backfilled = backfillDouyinUrl(voice)
            url = backfilled[0]; secUid = backfilled[1]; uid = backfilled[2]
        }
        if (secUid.isEmpty()) secUid = secUidFromUrl(url)
        if (url.isEmpty() && secUid.isEmpty() && uid.isEmpty()) {
            showPasteDouyinSheet(voice)
            return
        }
        // snssdk1128://user/profile/<id> takes the NUMERIC uid;
        // feeding it the sec_uid (MS4w...) opens a blank page, which
        // is what users hit. Only use the scheme with a numeric uid;
        // otherwise the https homepage (Douyin package first, then
        // a chooser so a browser can take it), then the share link.
        val attempts = mutableListOf<Pair<String, Int>>()
        if (uid.isNotEmpty() && uid.all(Char::isDigit)) {
            attempts += "snssdk1128://user/profile/$uid" to 1
        }
        if (secUid.isNotEmpty()) {
            attempts += "https://www.douyin.com/user/$secUid" to 1
            attempts += "https://www.douyin.com/user/$secUid" to 2
        }
        if (url.isNotEmpty() && attempts.none { it.first == url }) {
            attempts += url to 1
            attempts += url to 2
        }
        for ((target, mode) in attempts) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target))
                when (mode) {
                    1 -> {
                        intent.setPackage("com.ss.android.ugc.aweme")
                        startActivity(intent)
                    }
                    else -> startActivity(
                        Intent.createChooser(intent, "打开抖音首页"))
                }
                return
            } catch (e: Exception) { /* try next route */ }
        }
        showDouyinOpenFailedSheet(voice, url.ifEmpty {
            "https://www.douyin.com/user/$secUid"
        })
    }

    private fun secUidFromUrl(url: String): String =
        Regex("""/user/([^/?#\s]+)""").find(url)?.groupValues?.get(1)
            ?.let { Uri.decode(it) } ?: ""

    /** All jump routes failed: say so plainly and offer copying
     *  the link (paste into Douyin search/browser manually). */
    private fun showDouyinOpenFailedSheet(voice: Voice, url: String) {
        val green = accentColor()
        val sheetBg = if (darkMode) Color.parseColor("#101013")
            else Color.WHITE
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(sheetBg, 28, strokeColor())
            setPadding(dp(24), dp(24), dp(24), dp(20))
        }
        content.addView(label("打不开抖音首页", 20f, bold = true))
        content.addView(label(
            "「${voice.name}」的抖音首页没能打开（抖音 App 可能没装，" +
                "或链接失效）。可以复制链接，粘贴到抖音或浏览器打开。\n$url",
            14f, color = subColor()).apply { setPadding(0, dp(8), 0, 0) })
        lateinit var dialog: android.app.Dialog
        content.addView(Button(this).apply {
            text = "复制链接"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(onAccentColor())
            background = rounded(green, 28)
            stateListAnimator = null
            setOnClickListener {
                val cm = getSystemService(
                    android.content.Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                cm.setPrimaryClip(
                    android.content.ClipData.newPlainText("抖音链接", url))
                toast("链接已复制")
                dialog.dismiss()
            }
        }, LinearLayout.LayoutParams(-1, dp(54)).apply {
            topMargin = dp(16)
        })
        content.addView(Button(this).apply {
            text = "重新粘贴链接"
            textSize = 16f
            setTextColor(textColor())
            background = rounded(innerColor(), 28, strokeColor())
            stateListAnimator = null
            setOnClickListener {
                dialog.dismiss()
                showPasteDouyinSheet(voice)
            }
        }, LinearLayout.LayoutParams(-1, dp(54)).apply {
            topMargin = dp(12)
        })
        dialog = android.app.Dialog(this).apply {
            setContentView(content)
            window?.apply {
                setBackgroundDrawable(
                    android.graphics.drawable.ColorDrawable(
                        Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                setLayout(-1, WindowManager.LayoutParams.WRAP_CONTENT)
                setDimAmount(0.65f)
            }
        }
        dialog.show()
    }

    /** Match a link-less voice against parse history (author name ==
     *  voice name, or voice name inside the video title) and persist
     *  the found link + sec_uid onto the voice. */
    private fun backfillDouyinUrl(voice: Voice): List<String> {
        try {
            val hist = org.json.JSONArray(
                prefs().getString("parse_history", "[]"))
            for (i in 0 until hist.length()) {
                val o = hist.optJSONObject(i) ?: continue
                val author = o.optString("author").trim()
                val title = o.optString("title")
                val match = (author.isNotEmpty() &&
                    author == voice.name.trim()) ||
                    (voice.name.isNotBlank() &&
                        title.contains(voice.name.trim()))
                if (!match) continue
                val url = listOf(
                    o.optString("author_url"), o.optString("page_url"),
                    o.optString("share_url"),
                    extractUrl(o.optString("link")),
                ).firstOrNull { it.isNotBlank() } ?: continue
                val secUid = o.optString("sec_uid")
                    .ifEmpty { secUidFromUrl(url) }
                val uid = o.optString("uid")
                saveDouyinUrlForVoice(voice, url, secUid, uid)
                return listOf(url, secUid, uid)
            }
        } catch (e: Exception) { /* ignore */ }
        return listOf("", "", "")
    }

    private fun extractUrl(text: String): String =
        Regex("""https?://[^\s，。；、]+""").find(text)?.value
            ?.trimEnd('/', ' ', '。') ?: ""

    private fun saveDouyinUrlForVoice(
        voice: Voice, url: String, secUid: String = "",
        uid: String = "",
    ) {
        try {
            val arr = org.json.JSONArray(
                prefs().getString("custom_voices", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("path") == voice.assetPath) {
                    o.put("douyin_url", url)
                    val sec = secUid.ifEmpty { secUidFromUrl(url) }
                    if (sec.isNotEmpty()) o.put("douyin_sec_uid", sec)
                    if (uid.isNotEmpty()) o.put("douyin_uid", uid)
                }
            }
            prefs().edit().putString("custom_voices", arr.toString())
                .apply()
        } catch (e: Exception) { /* ignore */ }
    }

    /** No link known for this voice: let the user paste its Douyin
     *  link once; it is saved and long-press jumps there after. */
    private fun showPasteDouyinSheet(voice: Voice) {
        val green = accentColor()
        val sheetBg = if (darkMode) Color.parseColor("#101013") else Color.WHITE
        val input = EditText(this).apply {
            hint = "粘贴抖音分享链接"
            textSize = 15f
            setTextColor(textColor())
            setHintTextColor(subColor())
            background = rounded(innerColor(), 28, strokeColor())
            setPadding(dp(16), dp(14), dp(16), dp(14))
            // Pre-fill from clipboard when it holds a link.
            try {
                val cm = getSystemService(
                    android.content.Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                val clip = cm.primaryClip?.getItemAt(0)?.text?.toString() ?: ""
                val url = extractUrl(clip)
                if (url.isNotEmpty()) setText(clip)
            } catch (e: Exception) { /* ignore */ }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(sheetBg, 28, strokeColor())
            setPadding(dp(24), dp(24), dp(24), dp(20))
        }
        content.addView(label("这个音色没有对应抖音", 20f, bold = true))
        content.addView(label(
            "「${voice.name}」提取时没存上链接。粘贴它的抖音分享链接保存后，" +
                "以后长按音色就能跳转。",
            14f, color = subColor()).apply { setPadding(0, dp(8), 0, 0) })
        content.addView(input, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(16)
        })
        lateinit var dialog: android.app.Dialog
        content.addView(Button(this).apply {
            text = "保存链接"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(onAccentColor())
            background = rounded(green, 28)
            stateListAnimator = null
            setOnClickListener {
                val url = extractUrl(input.text.toString())
                if (url.isEmpty()) {
                    toast("没找到链接，粘贴抖音分享链接再保存")
                    return@setOnClickListener
                }
                saveDouyinUrlForVoice(voice, url)
                dialog.dismiss()
                toast("已保存，长按「${voice.name}」跳转抖音")
                recreate()
            }
        }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(18) })
        content.addView(Button(this).apply {
            text = "取消"
            textSize = 16f
            setTextColor(textColor())
            background = rounded(
                if (darkMode) Color.parseColor("#232327")
                else Color.parseColor("#EFF0F4"), 28, strokeColor())
            stateListAnimator = null
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(12) })
        dialog = android.app.Dialog(this).apply {
            setContentView(content)
            window?.apply {
                setBackgroundDrawable(
                    android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                setLayout(
                    (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT)
                attributes = attributes.apply { y = dp(18) }
                setDimAmount(0.72f)
            }
        }
        dialog.show()
    }

    private fun allVoices(): List<Voice> {
        val custom = mutableListOf<Voice>()
        try {
            val arr = org.json.JSONArray(prefs().getString("custom_voices", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val path = o.optString("path")
                if (path.isNotEmpty() && File(path).exists()) {
                    val extras = ArrayList<String>()
                    val extraArr = o.optJSONArray("extra_refs")
                    if (extraArr != null) {
                        for (k in 0 until extraArr.length()) {
                            val p = extraArr.optString(k)
                            if (p.isNotEmpty() && File(p).exists()) {
                                extras.add(p)
                            }
                        }
                    }
                    custom.add(Voice(
                        o.optString("name"), path, o.optString("text"),
                        o.optString("avatar"), o.optString("emotion"),
                        o.optString("douyin_url"),
                        o.optString("douyin_sec_uid"),
                        o.optString("douyin_uid"),
                        extras,
                        o.optString("engine"),
                        o.optString("ft_dir"),
                        o.optString("pack_id"),
                        o.optString("kiss_path").takeIf {
                            it.isNotEmpty() && File(it).exists()
                        } ?: ""))
                }
            }
        } catch (e: Exception) { /* ignore */ }
        return custom
    }


    private fun saveParseHistory(video: DouyinVideo, link: String) {
        try {
            val arr = org.json.JSONArray(prefs().getString("parse_history", "[]"))
            val kept = org.json.JSONArray()
            kept.put(org.json.JSONObject().apply {
                put("title", video.title); put("author", video.author)
                put("link", link); put("time", System.currentTimeMillis())
                put("page_url", video.pageUrl)
                put("author_url", video.authorUrl)
                put("share_url", video.shareUrl)
                put("sec_uid", video.secUid)
                put("uid", video.authorUid)
            })
            for (i in 0 until arr.length()) {
                if (kept.length() >= 20) break
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("link") != link) kept.put(o)
            }
            prefs().edit().putString("parse_history", kept.toString()).apply()
        } catch (e: Exception) { /* ignore */ }
        refreshParseHistory()
    }

    private fun refreshParseHistory() {
        val box = parseHistoryBox ?: return
        box.removeAllViews()
        val arr = try {
            org.json.JSONArray(prefs().getString("parse_history", "[]"))
        } catch (e: Exception) { org.json.JSONArray() }
        if (arr.length() == 0) {
            box.addView(label("暂无历史解析记录~", 15f, color = subColor()).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(36), 0, dp(36))
            })
            return
        }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(cardColor(), 24, strokeColor())
                setPadding(dp(18), dp(14), dp(18), dp(14))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                setOnClickListener { parseLinkInput?.setText(o.optString("link")) }
            }
            row.addView(label(o.optString("title").ifBlank { "抖音视频" }, 16f, bold = true))
            val time = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                .format(java.util.Date(o.optLong("time")))
            row.addView(label("${o.optString("author")} · $time", 13f, color = subColor()).apply {
                setPadding(0, dp(4), 0, 0)
            })
            box.addView(row)
        }
    }

    private fun parseDouyinBatch(text: String, statusView: TextView) {
        if (douyinBusy) return
        val links = Regex("https?://\\S+").findAll(text).map { it.value }.toList()
        if (links.isEmpty()) { toast("先粘贴抖音分享链接"); return }
        douyinBusy = true
        statusView.text = "正在批量解析 ${links.size} 个链接…"
        Thread {
            var ok = 0
            var last: DouyinVideo? = null
            for ((index, link) in links.withIndex()) {
                try {
                    val video = Douyin.parse(link)
                    last = video; ok++
                    runOnUiThread {
                        saveParseHistory(video, link)
                        statusView.text = "批量解析中 ${index + 1}/${links.size}，成功 $ok 个…"
                    }
                } catch (e: Exception) { /* count failures */ }
            }
            val result = last
            runOnUiThread {
                if (result != null) {
                    douyinVideo = result
                    parseResultTitle?.text = result.title
                    parseResultMeta?.text = "${result.author} · ${(result.durationMs / 1000).toInt()} 秒"
                    parseResultCard?.visibility = View.VISIBLE
                }
                statusView.text = "批量解析完成：成功 $ok/${links.size}，点历史记录可重新打开。"
            }
            douyinBusy = false
        }.start()
    }

    private fun parseDouyinLink(text: String, statusView: TextView) {
        if (douyinBusy) return
        if (text.isBlank()) { toast("先粘贴抖音分享链接"); return }
        douyinBusy = true
        statusView.text = "正在解析…"
        Thread {
            try {
                val video = Douyin.parse(text)
                douyinVideo = video
                runOnUiThread {
                    parseResultTitle?.text = video.title
                    val seconds = (video.durationMs / 1000).toInt()
                    parseResultMeta?.text = "${video.author} · ${seconds} 秒"
                    parseResultCard?.visibility = View.VISIBLE
                    statusView.text = "解析成功，可以下载了。"
                    saveParseHistory(video, text)
                }
            } catch (e: Exception) {
                runOnUiThread { statusView.text = "解析失败：${e.message ?: "网络不可用"}" }
            } finally {
                douyinBusy = false
            }
        }.start()
    }

    private fun douyinCacheFile(video: DouyinVideo, statusView: TextView): File {
        val cache = File(cacheDir, "douyin-${video.id}.mp4")
        if (!cache.exists() || cache.length() == 0L) {
            Douyin.download(video.playUrl, cache) { done, total ->
                runOnUiThread {
                    statusView.text = if (total > 0) {
                        "正在下载 ${done * 100 / total}%"
                    } else {
                        "正在下载 %.1f MB".format(done / 1024.0 / 1024.0)
                    }
                }
            }
        }
        return cache
    }

    private fun safeFileName(title: String): String =
        title.replace(Regex("""[\\/:*?"<>|\s]+"""), "").take(24).ifBlank { "抖音视频" }

    private fun downloadDouyinVideo(statusView: TextView) {
        val video = douyinVideo ?: return
        if (douyinBusy) return
        douyinBusy = true
        Thread {
            try {
                val cache = douyinCacheFile(video, statusView)
                val name = safeFileName(video.title) + ".mp4"
                saveToDownloads(cache, name, "video/mp4")
                runOnUiThread {
                    statusView.text = "无水印视频已保存到「下载/X配音/$name」"
                    resetFabToGenerate()
                }
            } catch (e: Exception) {
                runOnUiThread { statusView.text = "下载失败：${e.message}" }
            } finally { douyinBusy = false }
        }.start()
    }

    private fun downloadDouyinAudio(statusView: TextView) {
        val video = douyinVideo ?: return
        if (douyinBusy) return
        douyinBusy = true
        Thread {
            try {
                val cache = douyinCacheFile(video, statusView)
                runOnUiThread { statusView.text = "正在提取语音…" }
                val m4a = File(cacheDir, "douyin-${video.id}.m4a")
                Douyin.extractAudioM4a(cache, m4a)
                val name = safeFileName(video.title) + ".m4a"
                saveToDownloads(m4a, name, "audio/mp4")
                runOnUiThread {
                    statusView.text = "语音已保存到「下载/X配音/$name」"
                    resetFabToGenerate()
                }
            } catch (e: Exception) {
                runOnUiThread { statusView.text = "下载语音失败：${e.message}" }
            } finally { douyinBusy = false }
        }.start()
    }

    private fun extractDouyinVoice(statusView: TextView) {
        val video = douyinVideo ?: return
        if (douyinBusy) return
        douyinBusy = true
        Thread {
            try {
                val cache = douyinCacheFile(video, statusView)
                runOnUiThread { statusView.text = "正在提取声音…" }
                val dir = File(filesDir, "voices").apply { mkdirs() }
                val wav = File(dir, "custom-${System.currentTimeMillis()}.wav")
                val extracted = Douyin.extractReferenceWav(cache, wav)
                val kissWav = extracted.firstOrNull {
                    it.name.endsWith("-kiss.wav") }
                val extraWavs = extracted.filter { it != kissWav }
                // Save the Douyin author's avatar for the voice card.
                val avatarFile = video.avatarUrl?.let { url ->
                    try {
                        val f = File(dir, "avatar-${System.currentTimeMillis()}.jpg")
                        Douyin.download(url, f) { _, _ -> }
                        if (f.length() > 0) f else { f.delete(); null }
                    } catch (e: Exception) { null }
                }
                runOnUiThread { statusView.text = "正在识别视频里说的话（首次需下载识别模型）…" }
                val (heard, asrError) = transcribeForClone(
                    wav, statusView,
                    hint = video.title + " " + video.author)
                runOnUiThread {
                    statusView.text = if (asrError != null) {
                        "声音已提取，但识别失败：$asrError。参考文字请手动填写视频里说的话。"
                    } else "声音已提取，确认名字和参考文字后添加。"
                    showExtractSheet(video, wav, heard, statusView, avatarFile,
                        extraWavs, kissWav)
                }
            } catch (e: Exception) {
                runOnUiThread { statusView.text = "提取失败：${e.message}" }
            } finally { douyinBusy = false }
        }.start()
    }

    private fun showExtractSheet(
        video: DouyinVideo, wav: File, heardText: String, statusView: TextView,
        avatarFile: File? = null, extraWavs: List<File> = emptyList(),
        kissWav: File? = null,
    ) = showVoiceSheet(video.author, wav, heardText, statusView, avatarFile,
        extraWavs = extraWavs, kissWav = kissWav,
        // Long-press jumps to the author's Douyin homepage first;
        // video page / original share link only as fallback.
        douyinUrl = video.authorUrl.ifEmpty { video.pageUrl }
            .ifEmpty { video.shareUrl },
        douyinSecUid = video.secUid,
        douyinUid = video.authorUid)

    /**
     * Rough emotion guess for a clone reference WAV (24kHz mono):
     * loudness (RMS), pitch (autocorrelation F0 + its variation),
     * speech rate (ASR chars / voiced seconds), breathiness
     * (high-frequency energy ratio) and volume dynamics (frame-RMS
     * variation). Coarse rules only — shown as 分析情绪 in the add
     * sheet and stored on the voice; generation stays tag/default
     * controlled, never forced by this.
     */
    private fun analyzeEmotion(wav: File, text: String): String {
        return try {
            val x = parseWav(wav.absolutePath)
            if (x.size < 24000 / 2) return "平静"
            val sr = 24000
            var sumSq = 0.0
            var diffSq = 0.0
            for (i in x.indices) {
                sumSq += x[i].toDouble() * x[i]
                if (i > 0) {
                    val d = (x[i] - x[i - 1]).toDouble()
                    diffSq += d * d
                }
            }
            val rms = kotlin.math.sqrt(sumSq / x.size)
            // High-frequency energy share: breathy/whispery voices and
            // fricative-heavy loud voices score high.
            val hfRatio = if (sumSq > 0) diffSq / (4.0 * sumSq) else 0.0
            // Frame stats (25ms frames): voiced ratio + volume dynamics.
            val frame = sr / 40
            val frameRms = mutableListOf<Double>()
            var i = 0
            while (i + frame <= x.size) {
                var acc = 0.0
                for (j in i until i + frame) acc += x[j].toDouble() * x[j]
                frameRms.add(kotlin.math.sqrt(acc / frame))
                i += frame
            }
            val voiced = frameRms.filter { it > 0.02 }
            val voicedSeconds = voiced.size * frame.toDouble() / sr
            val meanVoiced = if (voiced.isEmpty()) rms
                else voiced.average()
            val dynamics = if (voiced.size > 2 && meanVoiced > 0) {
                val varSum = voiced.sumOf {
                    (it - meanVoiced) * (it - meanVoiced)
                } / voiced.size
                kotlin.math.sqrt(varSum) / meanVoiced
            } else 0.0
            // Speech rate from the ASR transcript.
            val chars = text.count { it.isLetterOrDigit() }
            val rate = if (voicedSeconds > 0.5) chars / voicedSeconds
                else 3.5
            // F0 by autocorrelation on a few loud frames (80–400Hz).
            val f0s = mutableListOf<Double>()
            val corrs = mutableListOf<Double>()
            val loudFrames = frameRms.indices
                .sortedByDescending { frameRms[it] }.take(6)
            for (fi in loudFrames) {
                val start = fi * frame
                val len = minOf(frame * 2, x.size - start)
                if (len < sr / 80) continue
                var bestLag = -1
                var bestCorr = 0.0
                var energy = 0.0
                for (j in 0 until len) {
                    energy += x[start + j].toDouble() * x[start + j]
                }
                if (energy <= 0) continue
                for (lag in sr / 400..sr / 80) {
                    var corr = 0.0
                    for (j in 0 until len - lag) {
                        corr += x[start + j].toDouble() *
                            x[start + j + lag]
                    }
                    corr /= energy
                    if (corr > bestCorr) { bestCorr = corr; bestLag = lag }
                }
                if (bestLag > 0) corrs.add(bestCorr)
                if (bestLag > 0 && bestCorr > 0.35) {
                    f0s.add(sr.toDouble() / bestLag)
                }
            }
            val f0 = if (f0s.isEmpty()) 160.0 else f0s.sorted()[f0s.size / 2]
            val periodicity = if (corrs.isEmpty()) 0.0
                else corrs.sorted()[corrs.size / 2]
            val f0Var = if (f0s.size > 2) {
                val m = f0s.average()
                kotlin.math.sqrt(f0s.sumOf { (it - m) * (it - m) } /
                    f0s.size) / m
            } else 0.0
            // Relative features only: reference WAVs are peak-
            // normalized to 0.95 before this runs, so absolute RMS
            // says nothing about how loud the person actually was.
            // Conservative: strong multi-feature evidence or 平静.
            val sortedRms = frameRms.sorted()
            fun pct(q: Double): Double = if (sortedRms.isEmpty()) 0.0
                else sortedRms[(q * (sortedRms.size - 1)).toInt()]
            val p90 = pct(0.90)
            val pauseRatio = if (frameRms.isEmpty() || p90 <= 0) 0.0
                else frameRms.count { it < p90 * 0.10 }
                    .toDouble() / frameRms.size
            val dynRange = if (pct(0.50) > 0) p90 / pct(0.50) else 1.0
            when {
                // Whisper: breathy spectrum + weak pitch periodicity.
                hfRatio > 0.18 && periodicity < 0.45 &&
                    dynamics < 0.55 -> "低语"
                hfRatio > 0.14 && periodicity < 0.40 &&
                    dynamics < 0.45 && rate < 4.2 -> "偷摸"
                // Excited/angry need speed + pitch movement + dynamics
                // together; one loud frame is not enough.
                rate > 5.2 && f0Var > 0.14 && dynamics > 0.60 -> "兴奋"
                dynamics > 0.75 && hfRatio > 0.16 && rate > 4.2 &&
                    dynRange > 3.0 -> "生气"
                rate > 4.8 && f0Var > 0.10 && dynamics > 0.45 -> "开心"
                // Slow, flat, lots of pauses.
                rate < 2.8 && dynamics < 0.40 && pauseRatio > 0.35 ->
                    "难过"
                rate < 2.6 && pauseRatio > 0.30 && dynamics < 0.50 ->
                    "休息"
                else -> "平静"
            }
        } catch (e: Exception) {
            "平静"
        }
    }

    /** Bottom-sheet picker over the 18 emotions (manual override). */
    private fun showEmotionPicker(current: String, onPick: (String) -> Unit) {
        val green = accentColor()
        val sheetBg = if (darkMode) Color.parseColor("#101013") else Color.WHITE
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(sheetBg, 28, strokeColor())
            setPadding(dp(24), dp(24), dp(24), dp(20))
        }
        content.addView(label("选择情绪", 22f, bold = true))
        lateinit var dialog: android.app.Dialog
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        for (name in emotionNames) {
            val selected = name == current
            list.addView(label(
                if (selected) "$name  ✓" else name, 17f,
                bold = selected,
                color = if (selected) green else textColor()).apply {
                setPadding(dp(14), dp(13), dp(14), dp(13))
                if (selected) background = rounded(
                    Color.argb(30, Color.red(green), Color.green(green),
                        Color.blue(green)), 18)
                isClickable = true
                setOnClickListener { dialog.dismiss(); onPick(name) }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        content.addView(ScrollView(this).apply { addView(list) },
            LinearLayout.LayoutParams(-1, dp(430)))
        content.addView(Button(this).apply {
            text = "取消"
            textSize = 16f
            setTextColor(textColor())
            background = rounded(
                if (darkMode) Color.parseColor("#232327")
                else Color.parseColor("#EFF0F4"), 28, strokeColor())
            stateListAnimator = null
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(12) })
        dialog = android.app.Dialog(this).apply {
            setContentView(content)
            window?.apply {
                setBackgroundDrawable(
                    android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                setLayout(
                    (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT)
                attributes = attributes.apply { y = dp(18) }
                setDimAmount(0.72f)
            }
        }
        dialog.show()
    }

    private fun showVoiceSheet(
        defaultName: String, wav: File, heardText: String, statusView: TextView,
        avatarFile: File? = null, douyinUrl: String = "",
        douyinSecUid: String = "", douyinUid: String = "",
        extraWavs: List<File> = emptyList(),
        kissWav: File? = null,
    ) {
        var chosenEmotion = analyzeEmotion(wav, heardText)
        val green = accentColor()
        val sheetBg = if (darkMode) Color.parseColor("#101013") else Color.WHITE
        val nameInput = EditText(this).apply {
            setText(defaultName)
            hint = "音色名字"
            setSingleLine(true)
            textSize = 16f
            setTextColor(textColor())
            setHintTextColor(subColor())
            background = rounded(innerColor(), 28, strokeColor())
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val textInput = EditText(this).apply {
            // auto-filled by offline ASR from the extracted speech itself
            setText(heardText)
            hint = "视频里说的话（逐字稿，越准越像）"
            minLines = 2
            gravity = Gravity.TOP
            textSize = 16f
            setTextColor(textColor())
            setHintTextColor(subColor())
            background = rounded(innerColor(), 28, strokeColor())
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(sheetBg, 28, strokeColor())
            setPadding(dp(24), dp(24), dp(24), dp(20))
        }
        content.addView(label("🎙", 24f, color = green).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(36, Color.red(green), Color.green(green), Color.blue(green)))
                setStroke(dp(2), green)
            }
        }, LinearLayout.LayoutParams(dp(58), dp(58)))
        content.addView(label("提取声音克隆", 24f, bold = true).apply { setPadding(0, dp(18), 0, 0) })
        content.addView(label("已自动识别出说的话，参考文字可修改；请确认你有权使用这个声音。",
            14f, color = subColor()).apply { setPadding(0, dp(8), 0, 0) })
        val emotionLabel = label("分析情绪：$chosenEmotion（点按可改）",
            14f, bold = true, color = green).apply {
            setPadding(0, dp(10), 0, 0)
            isClickable = true
            setOnClickListener {
                showEmotionPicker(chosenEmotion) { picked ->
                    chosenEmotion = picked
                    text = "情绪：$picked（点按可改）"
                }
            }
        }
        content.addView(emotionLabel)
        content.addView(label("音色名字", 13f, color = subColor()).apply { setPadding(0, dp(18), 0, dp(8)) })
        content.addView(nameInput, LinearLayout.LayoutParams(-1, -2))
        content.addView(label("参考文字（识别结果）", 13f, color = subColor()).apply { setPadding(0, dp(16), 0, dp(8)) })
        content.addView(textInput, LinearLayout.LayoutParams(-1, -2))
        // Explicit multilingual re-transcribe for Japanese/Korean/
        // English voices the Chinese model garbles. Downloads the
        // SenseVoice model once (~239MB, mirror + SHA-256 check).
        val multiBtn = label("日语/多语言重新识别", 14f, bold = true, color = green).apply {
            setPadding(0, dp(10), 0, 0)
            isClickable = true
        }
        multiBtn.setOnClickListener {
            if (multiBtn.tag == "busy") {
                cancelCloneDownload = true
                multiBtn.text = "正在取消…"
                return@setOnClickListener
            }
            multiBtn.tag = "busy"
            cancelCloneDownload = false
            multiBtn.text = "正在识别…（点这里取消）"
            Thread {
                try {
                    val heard = Asr.transcribeMultilingual(
                        this, wav,
                        isCancelled = { cancelCloneDownload },
                    ) { msg ->
                        runOnUiThread { multiBtn.text = "$msg（点这里取消）" }
                    }
                    runOnUiThread {
                        multiBtn.tag = null
                        multiBtn.text = "日语/多语言重新识别"
                        if (heard.isNotBlank()) {
                            textInput.setText(heard)
                            chosenEmotion = analyzeEmotion(wav, heard)
                            emotionLabel.text =
                                "分析情绪：$chosenEmotion（点按可改）"
                            toast("多语言识别完成")
                        } else toast("多语言识别没听清，可手动填参考文字")
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        multiBtn.tag = null
                        multiBtn.text = "日语/多语言重新识别"
                        toast(e.message ?: "多语言识别失败")
                    }
                }
            }.start()
        }
        content.addView(multiBtn)
        lateinit var dialog: android.app.Dialog
        content.addView(Button(this).apply {
            text = "添加并使用这个音色"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(onAccentColor())
            background = rounded(green, 28)
            stateListAnimator = null
            setOnClickListener {
                val name = nameInput.text.toString().trim()
                    .ifBlank { defaultName.trim() }.ifBlank { "我的音色" }
                val refText = textInput.text.toString().trim()
                if (refText.isEmpty()) {
                    toast("请填写视频里说的话，克隆才像")
                    return@setOnClickListener
                }
                dialog.dismiss()
                val arr = try {
                    org.json.JSONArray(prefs().getString("custom_voices", "[]"))
                } catch (e: Exception) { org.json.JSONArray() }
                arr.put(org.json.JSONObject().apply {
                    put("name", name)
                    put("path", wav.absolutePath)
                    put("text", refText)
                    put("emotion", chosenEmotion)
                    if (douyinUrl.isNotEmpty()) put("douyin_url", douyinUrl)
                    if (douyinSecUid.isNotEmpty()) {
                        put("douyin_sec_uid", douyinSecUid)
                    }
                    if (douyinUid.isNotEmpty()) {
                        put("douyin_uid", douyinUid)
                    }
                    if (avatarFile != null) put("avatar", avatarFile.absolutePath)
                    if (extraWavs.isNotEmpty()) {
                        put("extra_refs", org.json.JSONArray().apply {
                            for (f in extraWavs) put(f.absolutePath)
                        })
                    }
                    if (kissWav != null) {
                        put("kiss_path", kissWav.absolutePath)
                    }
                })
                // New voice becomes the selected one right away. Index
                // in the filtered allVoices() list (stale entries whose
                // files are gone are skipped there), not raw arr size.
                val newIndex = allVoices().size
                // New voice defaults to pinned (top of voice page
                // and dubbing rows) and selected.
                val pinned = pinnedPaths(allVoices()).toMutableSet()
                    .apply { add(wav.absolutePath) }
                prefs().edit()
                    .putString("custom_voices", arr.toString())
                    .putInt("selected_voice", newIndex)
                    .putStringSet("pinned_voices", pinned)
                    .putBoolean("script_reset_to_voice", true)
                    .apply()
                selectedVoiceIndex = newIndex
                // New voice landing: previous take is not this
                // voice's audio; play/regen/share reset with it.
                lastFile?.let { f ->
                    if (f.parentFile == cacheDir) {
                        try { f.delete() } catch (e: Exception) {}
                    }
                }
                lastFile = null
                restoredLastFile = null
                generatedScript = null
                // Land on the dubbing page after recreate: the FAB
                // only shows there, so staying on the parse page
                // left no generate button to tap.
                currentPage = 0
                fabPlayReady = false
                statusView.text = "音色「$name」已添加并选中，去配音页直接生成。"
                toast("已添加并选中音色：$name")
                recreate()
            }
        }, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(20) })
        content.addView(Button(this).apply {
            text = "取消"
            textSize = 16f
            setTextColor(textColor())
            background = rounded(
                if (darkMode) Color.parseColor("#232327") else Color.parseColor("#EFF0F4"),
                28, strokeColor())
            stateListAnimator = null
            setOnClickListener {
                dialog.dismiss(); wav.delete(); avatarFile?.delete()
                extraWavs.forEach { it.delete() }
                kissWav?.delete()
            }
        }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(12) })
        dialog = android.app.Dialog(this).apply {
            setContentView(content)
            window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                setLayout(
                    (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                )
                attributes = attributes.apply { y = dp(18) }
                setDimAmount(0.72f)
            }
        }
        dialog.show()
    }


    // ------------------------------------------------------ 录音 / 上传克隆
    private var recording = false
    private var recordThread: Thread? = null
    private var recordStartMs = 0L

    private fun showRecordSheet(statusView: TextView) {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 41)
            toast("请先允许录音权限，再点一次录音克隆")
            return
        }
        val green = accentColor()
        val sheetBg = if (darkMode) Color.parseColor("#101013") else Color.WHITE
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(sheetBg, 28, strokeColor())
            setPadding(dp(24), dp(24), dp(24), dp(20))
        }
        content.addView(label("🎙", 24f, color = green).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(36, Color.red(green), Color.green(green), Color.blue(green)))
                setStroke(dp(2), green)
            }
        }, LinearLayout.LayoutParams(dp(58), dp(58)))
        content.addView(label("录音克隆", 24f, bold = true).apply { setPadding(0, dp(18), 0, 0) })
        content.addView(label(
            "在安静环境朗读下面这段话，录 6~12 秒效果最好：\n\n" +
                "“今天天气不错，我准备出门走走，顺便买杯咖啡。最近工作有点忙，但生活还是要慢慢过。”",
            15f, color = subColor()).apply { setPadding(0, dp(10), 0, 0) })
        val timer = label("00:00", 30f, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, 0)
        }
        content.addView(timer)
        lateinit var dialog: android.app.Dialog
        val recordBtn = Button(this).apply {
            text = "开始录音"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(onAccentColor())
            background = rounded(green, 28)
            stateListAnimator = null
        }
        val handler = android.os.Handler(mainLooper)
        val tick = object : Runnable {
            override fun run() {
                if (!recording) return
                val sec = ((System.currentTimeMillis() - recordStartMs) / 1000).toInt()
                timer.text = String.format("%02d:%02d", sec / 60, sec % 60)
                if (sec >= 15) recordBtn.performClick()
                else handler.postDelayed(this, 250)
            }
        }
        recordBtn.setOnClickListener {
            if (!recording) {
                recording = true
                recordStartMs = System.currentTimeMillis()
                recordBtn.text = "停止录音"
                recordBtn.background = rounded(Color.parseColor("#FF6B6B"), 28)
                handler.post(tick)
                recordThread = Thread { recordToWav(statusView, dialog) }.apply { start() }
            } else {
                recording = false
                recordBtn.text = "处理中…"
                recordBtn.isEnabled = false
            }
        }
        content.addView(recordBtn, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(18) })
        content.addView(Button(this).apply {
            text = "取消"
            textSize = 16f
            setTextColor(textColor())
            background = rounded(
                if (darkMode) Color.parseColor("#232327") else Color.parseColor("#EFF0F4"),
                28, strokeColor())
            stateListAnimator = null
            setOnClickListener { recording = false; dialog.dismiss() }
        }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(12) })
        dialog = android.app.Dialog(this).apply {
            setContentView(content)
            setOnDismissListener { recording = false }
            window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                setLayout(
                    (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                )
                attributes = attributes.apply { y = dp(18) }
                setDimAmount(0.72f)
            }
        }
        dialog.show()
    }

    private fun recordToWav(statusView: TextView, dialog: android.app.Dialog) {
        val sampleRate = 24000
        val minBuf = android.media.AudioRecord.getMinBufferSize(
            sampleRate, android.media.AudioFormat.CHANNEL_IN_MONO,
            android.media.AudioFormat.ENCODING_PCM_16BIT)
        val recorder = android.media.AudioRecord(
            android.media.MediaRecorder.AudioSource.MIC, sampleRate,
            android.media.AudioFormat.CHANNEL_IN_MONO,
            android.media.AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, sampleRate))
        val samples = mutableListOf<Float>()
        try {
            recorder.startRecording()
            val buf = ShortArray(2400)
            while (recording && samples.size < sampleRate * 15) {
                val n = recorder.read(buf, 0, buf.size)
                if (n > 0) for (i in 0 until n) samples.add(buf[i] / 32768f)
            }
        } catch (e: Exception) {
            runOnUiThread { toast("录音失败：${e.message}") }
        } finally {
            try { recorder.stop() } catch (e: Exception) { /* ignore */ }
            recorder.release()
        }
        if (samples.size < sampleRate * 3) {
            runOnUiThread {
                if (dialog.isShowing) dialog.dismiss()
                toast("录音太短，至少录 3 秒")
            }
            return
        }
        // Same adaptive cleanup as extracted references:
        // clean recordings keep the 1.1.13 route, noisy ones
        // get best window + light denoise.
        val rawSamples = samples.toFloatArray()
        val segments = RefAudio.cleanSegments(
            rawSamples, maxSegments = 4)
        val dir = File(filesDir, "voices").apply { mkdirs() }
        val wav = File(dir, "custom-${System.currentTimeMillis()}.wav")
        writePcmWav(wav, segments.first())
        // Own recorded mua for verbatim reuse (see Douyin).
        val kissWav = try {
            Interjections.extractKiss(rawSamples, sampleRate)?.let {
                File(dir, wav.nameWithoutExtension + "-kiss.wav")
                    .also { f -> writePcmWav(f, it) }
            }
        } catch (e: Exception) { null }
        val extraWavs = segments.drop(1).mapIndexed { index, segment ->
            File(dir, wav.nameWithoutExtension + "-x${index + 1}.wav")
                .also { writePcmWav(it, segment) }
        }
        runOnUiThread {
            if (dialog.isShowing) dialog.dismiss()
            statusView.text = "录音完成，正在识别说的话…"
        }
        val (heard, asrError) = transcribeForClone(wav, statusView)
        runOnUiThread {
            statusView.text = if (asrError != null) {
                "识别失败：$asrError。参考文字请手动填写你说的话。"
            } else "确认名字和参考文字后添加音色。"
            showVoiceSheet("我的录音", wav, heard, statusView,
                extraWavs = extraWavs, kissWav = kissWav)
        }
    }

    private fun writePcmWav(dest: File, samples: FloatArray) {
        val dataSize = samples.size * 2
        val buf = java.nio.ByteBuffer.allocate(44 + dataSize)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII)); buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII)); buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16); buf.putShort(1); buf.putShort(1)
        buf.putInt(24000); buf.putInt(24000 * 2); buf.putShort(2); buf.putShort(16)
        buf.put("data".toByteArray(Charsets.US_ASCII)); buf.putInt(dataSize)
        for (s in samples) buf.putShort((s.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        dest.writeBytes(buf.array())
    }

    private fun pickAudioFile() {
        val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(android.content.Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        startActivityForResult(intent, 42)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            43 -> { writeBackup(uri); return }
            44 -> { confirmRestoreBackup(uri); return }
            45 -> { inspectFtPack(uri); return }
            42 -> Unit
            else -> return
        }
        val statusView = voiceStatus ?: return
        statusView.text = "正在处理上传的音频…"
        Thread {
            try {
                val src = File(cacheDir, "upload-${System.currentTimeMillis()}")
                contentResolver.openInputStream(uri)?.use { input ->
                    src.outputStream().use { input.copyTo(it) }
                } ?: throw IllegalStateException("打不开这个文件")
                val dir = File(filesDir, "voices").apply { mkdirs() }
                val wav = File(dir, "custom-${System.currentTimeMillis()}.wav")
                val extracted = Douyin.extractReferenceWav(src, wav)
                val kissWav = extracted.firstOrNull {
                    it.name.endsWith("-kiss.wav") }
                val extraWavs = extracted.filter { it != kissWav }
                src.delete()
                runOnUiThread { statusView.text = "正在识别音频里说的话…" }
                val (heard, asrError) = transcribeForClone(wav, statusView)
                runOnUiThread {
                    statusView.text = if (asrError != null) {
                        "识别失败：$asrError。参考文字请手动填写音频里说的话。"
                    } else "确认名字和参考文字后添加音色。"
                    showVoiceSheet("上传音色", wav, heard, statusView,
                        extraWavs = extraWavs, kissWav = kissWav)
                }
            } catch (e: Exception) {
                runOnUiThread { statusView.text = "处理失败：${e.message}，换个 mp3/m4a/wav 文件试试" }
            }
        }.start()
    }


    // ------------------------------------------------- 微调音色包导入
    @Volatile private var cancelFtImport = false
    private var ftImportBusy = false

    private fun pickFtPack() {
        if (ftImportBusy) { toast("微调包正在导入，稍等一下"); return }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            // Chat/cloud transfers often rename zip to octet-stream.
            type = "*/*"
        }
        startActivityForResult(intent, 45)
    }

    /** Copy picked zip to cache, validate manifest, then confirm. */
    private fun inspectFtPack(uri: Uri) {
        if (ftImportBusy) return
        ftImportBusy = true
        cancelFtImport = false
        val statusView = voiceStatus
        statusView?.text = "正在读取微调音色包…"
        Thread {
            val cacheZip = File(cacheDir,
                "ft-import-${System.currentTimeMillis()}.zip")
            try {
                val input = contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("打不开这个文件")
                FtPack.copyToFile(input, cacheZip,
                    isCancelled = { cancelFtImport }) { done ->
                    runOnUiThread {
                        statusView?.text =
                            "正在读取微调音色包… ${done / 1024 / 1024}MB"
                    }
                }
                val manifest = FtPack.inspect(cacheZip)
                runOnUiThread {
                    statusView?.text = ""
                    confirmFtImport(cacheZip, manifest)
                }
            } catch (e: Throwable) {
                cacheZip.delete()
                ftImportBusy = false
                runOnUiThread {
                    statusView?.text = ""
                    toast("导入失败：${e.message ?: "文件不对"}")
                }
            }
        }.start()
    }

    private fun confirmFtImport(
        cacheZip: File, manifest: FtPackValidate.Manifest,
    ) {
        val green = accentColor()
        val sheetBg = if (darkMode) Color.parseColor("#101013")
            else Color.WHITE
        val sameName = allVoices().any { it.name == manifest.voiceName }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(sheetBg, 28, strokeColor())
            setPadding(dp(24), dp(24), dp(24), dp(20))
        }
        content.addView(label("导入微调音色「${manifest.voiceName}」？",
            22f, bold = true))
        content.addView(label(
            "解压占用约 ${manifest.totalSize / 1024 / 1024}MB。" +
                "首次生成需底座模型 ja-model-v3 约 462MB" +
                "（已下载过日语/高质量模型则不用）。" +
                if (sameName) "\n已有同名音色，覆盖会替换它。" else "",
            14f, color = subColor()).apply {
            setPadding(0, dp(10), 0, 0)
        })
        lateinit var dialog: android.app.Dialog
        fun addButton(text: String, primary: Boolean, action: () -> Unit) {
            content.addView(Button(this).apply {
                this.text = text
                textSize = 16f
                if (primary) {
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(onAccentColor())
                    background = rounded(green, 28)
                } else {
                    setTextColor(textColor())
                    background = rounded(
                        if (darkMode) Color.parseColor("#232327")
                        else Color.parseColor("#EFF0F4"), 28, strokeColor())
                }
                stateListAnimator = null
                setOnClickListener { dialog.dismiss(); action() }
            }, LinearLayout.LayoutParams(-1, dp(54)).apply {
                topMargin = dp(12)
            })
        }
        if (sameName) {
            addButton("覆盖同名音色", true) {
                runFtImport(cacheZip, manifest, overwrite = true)
            }
            addButton("自动改名导入", false) {
                runFtImport(cacheZip, manifest, overwrite = false)
            }
        } else {
            addButton("导入", true) {
                runFtImport(cacheZip, manifest, overwrite = false)
            }
        }
        addButton("取消", false) {
            cacheZip.delete()
            ftImportBusy = false
        }
        dialog = android.app.Dialog(this).apply {
            setContentView(content)
            window?.apply {
                setBackgroundDrawable(
                    android.graphics.drawable.ColorDrawable(
                        Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                setLayout(
                    (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT)
                attributes = attributes.apply { y = dp(18) }
                setDimAmount(0.72f)
            }
            setOnCancelListener {
                cacheZip.delete()
                ftImportBusy = false
            }
        }
        dialog.show()
    }

    private fun runFtImport(
        cacheZip: File, manifest: FtPackValidate.Manifest,
        overwrite: Boolean,
    ) {
        cancelFtImport = false
        val statusView = voiceStatus
        // Progress sheet with cancel.
        val green = accentColor()
        val sheetBg = if (darkMode) Color.parseColor("#101013")
            else Color.WHITE
        val progressLabel = label("正在导入微调音色…", 16f, bold = true)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(sheetBg, 28, strokeColor())
            setPadding(dp(24), dp(24), dp(24), dp(20))
        }
        content.addView(progressLabel)
        lateinit var dialog: android.app.Dialog
        content.addView(Button(this).apply {
            text = "取消导入"
            textSize = 16f
            setTextColor(textColor())
            background = rounded(
                if (darkMode) Color.parseColor("#232327")
                else Color.parseColor("#EFF0F4"), 28, strokeColor())
            stateListAnimator = null
            setOnClickListener {
                cancelFtImport = true
                text = "正在取消…"
            }
        }, LinearLayout.LayoutParams(-1, dp(54)).apply {
            topMargin = dp(16)
        })
        dialog = android.app.Dialog(this).apply {
            setContentView(content)
            setCancelable(false)
            window?.apply {
                setBackgroundDrawable(
                    android.graphics.drawable.ColorDrawable(
                        Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                setLayout(
                    (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT)
                attributes = attributes.apply { y = dp(18) }
                setDimAmount(0.72f)
            }
        }
        dialog.show()
        Thread {
            val ftRoot = File(filesDir, "ft-voices").apply { mkdirs() }
            val tmpDir = File(ftRoot,
                "${manifest.packId}.tmp-${System.currentTimeMillis()}")
            try {
                val need = manifest.totalSize + 50L * 1024 * 1024
                val free = ftRoot.usableSpace
                if (free < need) {
                    throw IllegalStateException(
                        "手机空间不够，还差约 ${(need - free) / 1024 / 1024}MB")
                }
                FtPack.extract(cacheZip, manifest, tmpDir,
                    isCancelled = { cancelFtImport }) { done, total ->
                    runOnUiThread {
                        val pct = if (total > 0) done * 100 / total else 0
                        progressLabel.text =
                            "正在导入微调音色… $pct%" +
                                "（${done / 1024 / 1024}/${total / 1024 / 1024}MB）"
                        statusView?.text = progressLabel.text
                    }
                }
                // Atomic swap into place; keep the old dir until the
                // new one is in, restore it if the rename fails.
                val destDir = File(ftRoot, manifest.packId)
                val bakDir = File(ftRoot,
                    "${manifest.packId}.bak-${System.currentTimeMillis()}")
                var movedOld = false
                if (destDir.exists()) {
                    movedOld = destDir.renameTo(bakDir)
                    if (!movedOld) {
                        throw IllegalStateException("旧微调权重占用中，稍后再导入")
                    }
                }
                if (!tmpDir.renameTo(destDir)) {
                    if (movedOld) bakDir.renameTo(destDir)
                    throw IllegalStateException("导入失败：目录切换失败")
                }
                if (movedOld) bakDir.deleteRecursively()
                JaEngine.clearRefCache()
                registerFtVoice(manifest, destDir, overwrite)
                runOnUiThread {
                    dialog.dismiss()
                    statusView?.text = ""
                    toast("微调音色「${manifest.voiceName}」已导入并选中")
                    recreate()
                }
            } catch (e: Throwable) {
                tmpDir.deleteRecursively()
                runOnUiThread {
                    dialog.dismiss()
                    statusView?.text = ""
                    toast("导入失败：${e.message ?: "文件不对"}")
                }
            } finally {
                cacheZip.delete()
                ftImportBusy = false
            }
        }.start()
    }

    private fun registerFtVoice(
        manifest: FtPackValidate.Manifest, destDir: File,
        overwrite: Boolean,
    ) {
        val arr = try {
            org.json.JSONArray(prefs().getString("custom_voices", "[]"))
        } catch (e: Exception) { org.json.JSONArray() }
        var name = manifest.voiceName
        val kept = org.json.JSONArray()
        val existingNames = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val samePack = o.optString("pack_id") == manifest.packId &&
                manifest.packId.isNotEmpty()
            val sameName = o.optString("name") == name
            if (samePack || (overwrite && sameName)) {
                // Replaced voice: clean its old FT dir when it is a
                // different pack's directory.
                val oldFt = o.optString("ft_dir")
                if (oldFt.isNotEmpty() &&
                    File(oldFt).canonicalFile != destDir.canonicalFile &&
                    File(oldFt).parentFile?.name == "ft-voices") {
                    File(oldFt).deleteRecursively()
                }
                continue
            }
            existingNames.add(o.optString("name"))
            kept.put(o)
        }
        if (!overwrite) {
            var candidate = name
            var suffix = 2
            while (candidate in existingNames) {
                candidate = if (suffix == 2) "$name（微调）"
                    else "$name（微调$suffix）"
                suffix++
            }
            name = candidate
        }
        val refPath = File(destDir, "reference.wav").absolutePath
        kept.put(org.json.JSONObject().apply {
            put("name", name)
            put("path", refPath)
            put("text", manifest.referenceText)
            put("engine", FtPack.ENGINE_FT)
            put("ft_dir", destDir.absolutePath)
            put("pack_id", manifest.packId)
            put("base_pack", manifest.basePack)
        })
        val pinned = pinnedPaths(allVoices()).toMutableSet()
            .apply { add(refPath) }
        prefs().edit()
            .putString("custom_voices", kept.toString())
            .putStringSet("pinned_voices", pinned)
            .putFloat("voice_speed_$name",
                manifest.speed.toFloat().coerceIn(0.5f, 1.5f))
            .putBoolean("script_reset_to_voice", true)
            .apply()
        val newIndex = allVoices().indexOfFirst {
            it.assetPath == refPath
        }
        if (newIndex >= 0) {
            selectedVoiceIndex = newIndex
            prefs().edit().putInt("selected_voice", newIndex).apply()
        }
        lastFile?.let { f ->
            if (f.parentFile == cacheDir) {
                try { f.delete() } catch (e: Exception) {}
            }
        }
        lastFile = null
        restoredLastFile = null
        generatedScript = null
        currentPage = 0
        fabPlayReady = false
        referenceCache.remove(refPath)
        cleanReferenceCache.remove(refPath)
    }

    // ------------------------------------------------- 数据备份与迁移
    private var pendingRestoreUri: Uri? = null

    private fun exportBackup() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, "X配音备份-" +
                SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".zip")
        }
        startActivityForResult(intent, 43)
    }

    private fun pickBackupFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            // Not application/zip: a backup moved via chat/cloud apps
            // often arrives as octet-stream and would be unselectable.
            // readBackupManifest validates the file anyway.
            type = "*/*"
        }
        startActivityForResult(intent, 44)
    }

    private fun writeBackup(uri: Uri) {
        Thread {
            try {
                val p = prefs()
                val voicesArr = org.json.JSONArray()
                val voiceFiles = mutableListOf<Pair<String, File>>()
                try {
                    val arr = org.json.JSONArray(p.getString("custom_voices", "[]"))
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val f = File(o.optString("path"))
                        if (!f.exists()) continue
                        val entry = "voices/${voiceFiles.size}.wav"
                        val avatarFile = File(o.optString("avatar"))
                        val avatarEntry = if (o.optString("avatar").isNotEmpty() &&
                            avatarFile.exists()) "voices/avatar-${voiceFiles.size}.jpg" else ""
                        val kissFile = File(o.optString("kiss_path"))
                        val kissEntry = if (o.optString("kiss_path")
                                .isNotEmpty() && kissFile.exists()) {
                            entry.removeSuffix(".wav") + "-kiss.wav"
                        } else ""
                        val extraEntries = ArrayList<String>()
                        val extraFiles = ArrayList<File>()
                        val extraArr = o.optJSONArray("extra_refs")
                        if (extraArr != null) {
                            for (k in 0 until extraArr.length()) {
                                val ef = File(extraArr.optString(k))
                                if (ef.exists()) {
                                    extraEntries.add(
                                        entry.removeSuffix(".wav") +
                                            "-x${extraEntries.size + 1}.wav")
                                    extraFiles.add(ef)
                                }
                            }
                        }
                        voicesArr.put(JSONObject().apply {
                            put("name", o.optString("name"))
                            put("text", o.optString("text"))
                            put("file", entry)
                            if (o.optString("emotion").isNotEmpty()) {
                                put("emotion", o.optString("emotion"))
                            }
                            if (o.optString("douyin_url").isNotEmpty()) {
                                put("douyin_url", o.optString("douyin_url"))
                            }
                            if (o.optString("douyin_sec_uid").isNotEmpty()) {
                                put("douyin_sec_uid",
                                    o.optString("douyin_sec_uid"))
                            }
                            if (o.optString("douyin_uid").isNotEmpty()) {
                                put("douyin_uid",
                                    o.optString("douyin_uid"))
                            }
                            // FT voices: markers only, weights stay
                            // out of the backup (~217MB per voice).
                            if (o.optString("engine").isNotEmpty()) {
                                put("engine", o.optString("engine"))
                            }
                            if (o.optString("pack_id").isNotEmpty()) {
                                put("pack_id", o.optString("pack_id"))
                            }
                            if (o.optString("base_pack").isNotEmpty()) {
                                put("base_pack", o.optString("base_pack"))
                            }
                            if (avatarEntry.isNotEmpty()) put("avatar", avatarEntry)
                            if (extraEntries.isNotEmpty()) {
                                put("extra_files",
                                    org.json.JSONArray(extraEntries))
                            }
                            if (kissEntry.isNotEmpty()) {
                                put("kiss_file", kissEntry)
                            }
                        })
                        voiceFiles.add(entry to f)
                        if (avatarEntry.isNotEmpty()) voiceFiles.add(avatarEntry to avatarFile)
                        for (k in extraEntries.indices) {
                            voiceFiles.add(extraEntries[k] to extraFiles[k])
                        }
                        if (kissEntry.isNotEmpty()) {
                            voiceFiles.add(kissEntry to kissFile)
                        }
                    }
                } catch (e: Exception) { /* no custom voices */ }
                val speeds = JSONObject()
                for ((k, v) in p.all) {
                    if (k.startsWith("voice_speed_") && v is Float) {
                        speeds.put(k.removePrefix("voice_speed_"), v.toDouble())
                    }
                }
                val manifest = JSONObject().apply {
                    put("app", "X配音")
                    put("version", 1)
                    put("exported_at", System.currentTimeMillis())
                    put("voices", voicesArr)
                    put("favorites", org.json.JSONArray(
                        (p.getStringSet("favorite_voices", emptySet()) ?: emptySet()).toList()))
                    // Pins are stored as paths now; export names
                    // (paths mean nothing on another phone).
                    // Restore writes names back and pinnedPaths
                    // expands them.
                    put("pinned", org.json.JSONArray(
                        allVoices().filter {
                            it.assetPath in pinnedPaths(allVoices())
                        }.map { it.name }.distinct()))
                    put("speeds", speeds)
                    put("settings", JSONObject().apply {
                        put("theme_color", accentColor())
                        put("dark_mode", darkMode)
                        put("liquid_glass", liquidGlass)
                        put("glass_transparency", glassTransparency)
                        put("update_mirror", p.getString("update_mirror", "") ?: "")
                        put("quality_steps", qualitySteps)
                        put("effect_preset", effectPreset)
                        put("auto_check_update", autoCheckUpdate)
                    })
                }
                contentResolver.openOutputStream(uri)?.use { out ->
                    java.util.zip.ZipOutputStream(out).use { zip ->
                        zip.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
                        zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                        for ((entry, f) in voiceFiles) {
                            zip.putNextEntry(java.util.zip.ZipEntry(entry))
                            f.inputStream().use { it.copyTo(zip) }
                            zip.closeEntry()
                        }
                    }
                } ?: throw IllegalStateException("无法写入文件")
                toast("备份已导出（${voicesArr.length()} 个自加音色）")
            } catch (e: Exception) {
                toast("导出备份失败：${e.message}")
            }
        }.start()
    }

    private fun readBackupManifest(uri: Uri): JSONObject? {
        return try {
            contentResolver.openInputStream(uri)?.use { input ->
                java.util.zip.ZipInputStream(input).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        if (entry.name == "manifest.json") {
                            val text = zip.readBytes().toString(Charsets.UTF_8)
                            val json = JSONObject(text)
                            return if (json.optString("app") == "X配音" &&
                                json.optInt("version", 0) >= 1) json else null
                        }
                        entry = zip.nextEntry
                    }
                    null
                }
            }
        } catch (e: Exception) { null }
    }

    private fun confirmRestoreBackup(uri: Uri) {
        Thread {
            val manifest = readBackupManifest(uri)
            runOnUiThread {
                if (manifest == null) {
                    toast("这个文件不是 X配音备份，恢复取消")
                    return@runOnUiThread
                }
                pendingRestoreUri = uri
                val voiceCount = manifest.optJSONArray("voices")?.length() ?: 0
                val accent = accentColor()
                val sheetBg = if (darkMode) Color.parseColor("#101013") else Color.WHITE
                val content = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = rounded(sheetBg, 28, strokeColor())
                    setPadding(dp(24), dp(24), dp(24), dp(20))
                }
                content.addView(label("从备份恢复？", 22f, bold = true))
                content.addView(label(
                    "备份里有 $voiceCount 个自加音色。恢复会合并音色（已有的不重复加），" +
                        "并覆盖当前收藏、置顶、保存语速和设置。",
                    14f, color = subColor()).apply { setPadding(0, dp(10), 0, 0) })
                lateinit var dialog: android.app.Dialog
                content.addView(Button(this).apply {
                    text = "恢复"
                    textSize = 17f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    setShadowLayer(3f, 0f, 1f, Color.argb(90, 0, 0, 0))
                    background = rounded(accent, 28)
                    stateListAnimator = null
                    setOnClickListener {
                        dialog.dismiss()
                        restoreBackup(uri, manifest)
                    }
                }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(18) })
                content.addView(Button(this).apply {
                    text = "取消"
                    textSize = 16f
                    setTextColor(textColor())
                    background = rounded(
                        if (darkMode) Color.parseColor("#232327")
                        else Color.parseColor("#EFF0F4"), 28, strokeColor())
                    stateListAnimator = null
                    setOnClickListener { dialog.dismiss() }
                }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(12) })
                dialog = android.app.Dialog(this).apply {
                    setContentView(content)
                    window?.apply {
                        setBackgroundDrawable(
                            android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                        setGravity(Gravity.BOTTOM)
                        setLayout(
                            (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                            WindowManager.LayoutParams.WRAP_CONTENT)
                        attributes = attributes.apply { y = dp(18) }
                        setDimAmount(0.72f)
                    }
                }
                dialog.show()
            }
        }.start()
    }

    private fun restoreBackup(uri: Uri, manifest: JSONObject) {
        Thread {
            try {
                // Extract voice wavs from the zip first.
                val wanted = mutableMapOf<String, ByteArray>()
                val voicesArr = manifest.optJSONArray("voices") ?: org.json.JSONArray()
                val wantedNames = mutableSetOf<String>()
                for (i in 0 until voicesArr.length()) {
                    val vo = voicesArr.optJSONObject(i) ?: continue
                    vo.optString("file").takeIf { it.isNotEmpty() }
                        ?.let { wantedNames.add(it) }
                    vo.optString("avatar").takeIf { it.isNotEmpty() }
                        ?.let { wantedNames.add(it) }
                    vo.optString("kiss_file").takeIf { it.isNotEmpty() }
                        ?.let { wantedNames.add(it) }
                    val extraArr = vo.optJSONArray("extra_files")
                    if (extraArr != null) {
                        for (k in 0 until extraArr.length()) {
                            extraArr.optString(k)
                                .takeIf { it.isNotEmpty() }
                                ?.let { wantedNames.add(it) }
                        }
                    }
                }
                contentResolver.openInputStream(uri)?.use { input ->
                    java.util.zip.ZipInputStream(input).use { zip ->
                        var entry = zip.nextEntry
                        while (entry != null) {
                            if (entry.name in wantedNames) {
                                wanted[entry.name] = zip.readBytes()
                            }
                            entry = zip.nextEntry
                        }
                    }
                } ?: throw IllegalStateException("打不开备份文件")
                val dir = File(filesDir, "voices").apply { mkdirs() }
                val existing = try {
                    org.json.JSONArray(prefs().getString("custom_voices", "[]"))
                } catch (e: Exception) { org.json.JSONArray() }
                val existingByKey = mutableMapOf<String, JSONObject>()
                for (i in 0 until existing.length()) {
                    val o = existing.optJSONObject(i) ?: continue
                    existingByKey.putIfAbsent(
                        o.optString("name") + "\u0000" +
                            o.optString("text"), o)
                }
                var restored = 0
                var kissRestored = 0
                for (i in 0 until voicesArr.length()) {
                    val o = voicesArr.optJSONObject(i) ?: continue
                    val name = o.optString("name")
                    val text = o.optString("text")
                    if (name.isEmpty()) continue
                    val dup = existingByKey[name + "\u0000" + text]
                    if (dup != null) {
                        // Already on the phone: skip the voice,
                        // but not its real mua — an existing
                        // copy extracted before 1.1.20 has no
                        // kiss, and skipping whole silently
                        // dropped the backup's.
                        val kissBytes =
                            wanted[o.optString("kiss_file")]
                        val curKiss = dup.optString("kiss_path")
                        if (BackupRestore.shouldAttachKiss(
                                curKiss,
                                curKiss.isNotEmpty() &&
                                    File(curKiss).exists(),
                                kissBytes != null)) {
                            val dest = File(dir,
                                "custom-${System.currentTimeMillis()}" +
                                    "-$i-kiss.wav")
                            dest.writeBytes(kissBytes!!)
                            dup.put("kiss_path", dest.absolutePath)
                            kissRestored++
                        }
                        continue
                    }
                    val bytes = wanted[o.optString("file")] ?: continue
                    var dest = File(dir, "custom-${System.currentTimeMillis()}-$i.wav")
                    var suffix = 1
                    while (dest.exists()) {
                        dest = File(dir,
                            "custom-${System.currentTimeMillis()}-$i-${suffix++}.wav")
                    }
                    dest.writeBytes(bytes)
                    // FT marker: reconnect when this phone already
                    // has the pack installed, else restore as a
                    // plain voice flagged ft-missing.
                    val packId = o.optString("pack_id")
                    val ftDirFile = if (packId.isNotEmpty()) {
                        File(File(filesDir, "ft-voices"), packId)
                    } else null
                    val ftReconnect = ftDirFile != null &&
                        FtPack.installedProblem(ftDirFile) == null
                    val restoreEngine = when {
                        ftReconnect -> FtPack.ENGINE_FT
                        o.optString("engine") == FtPack.ENGINE_FT ||
                            o.optString("engine") ==
                                FtPack.ENGINE_FT_MISSING ->
                            FtPack.ENGINE_FT_MISSING
                        else -> ""
                    }
                    val extraPaths = ArrayList<String>()
                    val extraArr = o.optJSONArray("extra_files")
                    if (extraArr != null) {
                        for (k in 0 until extraArr.length()) {
                            val bytes = wanted[extraArr.optString(k)]
                                ?: continue
                            val extraDest = File(dir,
                                dest.nameWithoutExtension +
                                    "-x${extraPaths.size + 1}.wav")
                            extraDest.writeBytes(bytes)
                            extraPaths.add(extraDest.absolutePath)
                        }
                    }
                    val kissBytes = wanted[o.optString("kiss_file")]
                    val kissDest = if (kissBytes != null) {
                        File(dir, dest.nameWithoutExtension +
                            "-kiss.wav")
                            .apply { writeBytes(kissBytes) }
                    } else null
                    val avatarBytes = wanted[o.optString("avatar")]
                    val avatarDest = if (avatarBytes != null) {
                        File(dir, "avatar-${System.currentTimeMillis()}-$i.jpg")
                            .apply { writeBytes(avatarBytes) }
                    } else null
                    val restoredVoice = JSONObject().apply {
                        put("name", name)
                        put("path", if (ftReconnect) {
                            File(ftDirFile, "reference.wav").absolutePath
                        } else dest.absolutePath)
                        put("text", text)
                        if (restoreEngine.isNotEmpty()) {
                            put("engine", restoreEngine)
                        }
                        if (packId.isNotEmpty()) put("pack_id", packId)
                        if (o.optString("base_pack").isNotEmpty()) {
                            put("base_pack", o.optString("base_pack"))
                        }
                        if (ftReconnect) {
                            put("ft_dir", ftDirFile!!.absolutePath)
                        }
                        if (o.optString("emotion").isNotEmpty()) {
                            put("emotion", o.optString("emotion"))
                        }
                        if (o.optString("douyin_url").isNotEmpty()) {
                            put("douyin_url", o.optString("douyin_url"))
                        }
                        if (o.optString("douyin_sec_uid").isNotEmpty()) {
                            put("douyin_sec_uid",
                                o.optString("douyin_sec_uid"))
                        }
                        if (o.optString("douyin_uid").isNotEmpty()) {
                            put("douyin_uid",
                                o.optString("douyin_uid"))
                        }
                        if (avatarDest != null) put("avatar", avatarDest.absolutePath)
                        if (extraPaths.isNotEmpty()) {
                            put("extra_refs",
                                org.json.JSONArray(extraPaths))
                        }
                        if (kissDest != null) {
                            put("kiss_path", kissDest.absolutePath)
                        }
                    }
                    existing.put(restoredVoice)
                    existingByKey[name + "\u0000" + text] =
                        restoredVoice
                    restored++
                }
                val editor = prefs().edit()
                editor.putString("custom_voices", existing.toString())
                fun nameSet(key: String): Set<String> {
                    val arr = manifest.optJSONArray(key) ?: return emptySet()
                    return (0 until arr.length()).mapNotNull {
                        arr.optString(it).takeIf { n -> n.isNotEmpty() }
                    }.toSet()
                }
                editor.putStringSet("favorite_voices", nameSet("favorites"))
                editor.putStringSet("pinned_voices", nameSet("pinned"))
                val speeds = manifest.optJSONObject("speeds")
                if (speeds != null) {
                    val keys = speeds.keys()
                    while (keys.hasNext()) {
                        val name = keys.next()
                        editor.putFloat("voice_speed_$name",
                            speeds.optDouble(name, 1.0).toFloat().coerceIn(0.5f, 1.5f))
                    }
                }
                val settings = manifest.optJSONObject("settings")
                if (settings != null) {
                    if (settings.has("theme_color")) {
                        editor.putInt("theme_color", settings.optInt("theme_color"))
                    }
                    editor.putBoolean("dark_mode", settings.optBoolean("dark_mode", true))
                    editor.putBoolean("liquid_glass",
                        settings.optBoolean("liquid_glass", true))
                    editor.putInt("glass_transparency",
                        settings.optInt("glass_transparency", 75).coerceIn(0, 95))
                    editor.putString("update_mirror", settings.optString("update_mirror", ""))
                    editor.putInt("quality_steps",
                        if (settings.optInt("quality_steps", 8) == 4) 4 else 8)
                    editor.putInt("effect_preset",
                        BackupRestore.clampEffectPreset(
                            settings.optInt("effect_preset", 0),
                            effectNames.size))
                    editor.putBoolean("auto_check_update",
                        settings.optBoolean("auto_check_update", true))
                }
                editor.apply()
                runOnUiThread {
                    toast("恢复完成：新增 $restored 个音色" +
                        (if (kissRestored > 0) {
                            "，给 $kissRestored 个已有音色补上真实 mua"
                        } else "") + "，设置已恢复")
                    recreate()
                }
            } catch (e: Exception) {
                toast("恢复失败：${e.message}")
            }
        }.start()
    }

    private fun deleteCustomVoice(voice: Voice) {
        val green = accentColor()
        val sheetBg = if (darkMode) Color.parseColor("#101013") else Color.WHITE
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(sheetBg, 28, strokeColor())
            setPadding(dp(24), dp(24), dp(24), dp(20))
        }
        content.addView(label("🗑", 24f, color = green).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(36, Color.red(green), Color.green(green), Color.blue(green)))
                setStroke(dp(2), green)
            }
        }, LinearLayout.LayoutParams(dp(58), dp(58)))
        content.addView(label("删除音色「${voice.name}」？", 22f, bold = true).apply {
            setPadding(0, dp(18), 0, 0)
        })
        content.addView(label(
            if (voice.isFt) {
                val mb = FtPack.dirSize(File(voice.ftDir)) / 1024 / 1024
                "删除后这个音色就没了，微调权重也会一起删掉，释放约 ${mb}MB。"
            } else {
                "删除后这个音色就没了，提取的声音文件也会一起删掉。"
            },
            14f, color = subColor()).apply { setPadding(0, dp(8), 0, 0) })
        lateinit var dialog: android.app.Dialog
        content.addView(Button(this).apply {
            text = "删除"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#141414"))
            background = rounded(green, 28)
            stateListAnimator = null
            setOnClickListener {
                dialog.dismiss()
                try {
                    val arr = org.json.JSONArray(prefs().getString("custom_voices", "[]"))
                    val kept = org.json.JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        if (o.optString("path") != voice.assetPath) kept.put(o)
                    }
                    val deletedIndex = allVoices().indexOfFirst { it.assetPath == voice.assetPath }
                    val wasSelected = deletedIndex == selectedVoiceIndex
                    prefs().edit().putString("custom_voices", kept.toString()).apply()
                    File(voice.assetPath).delete()
                    if (voice.ftDir.isNotEmpty() &&
                        File(voice.ftDir).parentFile?.name == "ft-voices" &&
                        allVoices().none {
                            it.ftDir == voice.ftDir &&
                                it.assetPath != voice.assetPath
                        }) {
                        File(voice.ftDir).deleteRecursively()
                        JaEngine.clearRefCache()
                    }
                    voice.extraRefPaths.forEach {
                        File(it).delete()
                        referenceCache.remove(it)
                    }
                    if (voice.kissPath.isNotEmpty() &&
                        allVoices().none {
                            it.kissPath == voice.kissPath &&
                                it.assetPath != voice.assetPath
                        }) {
                        File(voice.kissPath).delete()
                    }
                    referenceCache.remove(voice.assetPath)
                    cleanReferenceCache.remove(voice.assetPath)
                    // Drop the favorite/pinned entries and saved speed too,
                    // unless another voice shares the name.
                    run {
                        val pinned = pinnedPaths(allVoices())
                            .toMutableSet()
                        val editor = prefs().edit()
                        if (pinned.remove(voice.assetPath)) {
                            editor.putStringSet("pinned_voices", pinned)
                        }
                        if (allVoices().none { it.name == voice.name }) {
                            val favs = favoriteNames().toMutableSet()
                            if (favs.remove(voice.name)) {
                                editor.putStringSet("favorite_voices", favs)
                            }
                            editor.remove("voice_speed_${voice.name}")
                        }
                        editor.apply()
                    }
                    // Indices after the deleted voice shift down by one.
                    if (deletedIndex >= 0 && selectedVoiceIndex > deletedIndex) selectedVoiceIndex--
                    if (selectedVoiceIndex >= allVoices().size) selectedVoiceIndex = 0
                    // Keep the persisted selection in step with the shift, so
                    // a cold start doesn't restore a stale index.
                    val ed = prefs().edit()
                        .putInt("selected_voice", selectedVoiceIndex)
                    // Deleted the selected voice: script/speed must
                    // follow the voice that takes its place, not keep
                    // speaking the deleted voice's reference text.
                    if (wasSelected) {
                        ed.putBoolean("script_reset_to_voice", true)
                        // Deleted voice's take must not stay
                        // playable under the voice taking its place.
                        lastFile?.let { f ->
                            if (f.parentFile == cacheDir) {
                                try { f.delete() } catch (e: Exception) {}
                            }
                        }
                        lastFile = null
                        restoredLastFile = null
                        generatedScript = null
                        fabPlayReady = false
                    }
                    ed.apply()
                    toast("已删除音色：${voice.name}")
                    recreate()
                } catch (e: Exception) {
                    toast("删除失败：${e.message}")
                }
            }
        }, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(20) })
        content.addView(Button(this).apply {
            text = "取消"
            textSize = 16f
            setTextColor(textColor())
            background = rounded(
                if (darkMode) Color.parseColor("#232327") else Color.parseColor("#EFF0F4"),
                28, strokeColor())
            stateListAnimator = null
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(12) })
        dialog = android.app.Dialog(this).apply {
            setContentView(content)
            window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                setLayout(
                    (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                )
                attributes = attributes.apply { y = dp(18) }
                setDimAmount(0.72f)
            }
        }
        dialog.show()
    }


    private fun favoriteNames(): Set<String> =
        prefs().getStringSet("favorite_voices", emptySet()) ?: emptySet()

    private fun homeVoiceIndices(): List<Int> {
        val voices = allVoices()
        val favs = favoriteNames()
        val indices = voices.indices.filter { voices[it].name in favs }
        return if (indices.isEmpty()) voices.indices.toList() else indices
    }

    private fun toggleFavorite(voice: Voice) {
        val favs = favoriteNames().toMutableSet()
        val added = if (voice.name in favs) { favs.remove(voice.name); false }
            else { favs.add(voice.name); true }
        prefs().edit().putStringSet("favorite_voices", favs).apply()
        toast(if (added) "已收藏音色：${voice.name}，配音页会显示" else "已取消收藏：${voice.name}")
        recreate()
    }

    // ------------------------------------------------------------ theme
    private val themePresets = listOf(
        "荧光绿" to "#C8F542", "青碧" to "#2ED3B7", "蔚蓝" to "#5EA8FF",
        "紫罗兰" to "#B79CFF", "玫红" to "#FF5C8A", "珊瑚橙" to "#FF8A5C",
        "琥珀金" to "#FFC24B", "石墨" to "#E8E8EC",
    )

    private fun themeName(color: Int): String =
        themePresets.firstOrNull { Color.parseColor(it.second) == color }?.first ?: "自定义"

    private fun applyThemeColor(color: Int) {
        prefs().edit().putInt("theme_color", color).apply()
        recreate()
    }

    private fun showThemePicker() {
        val current = accentColor()
        val hsv = FloatArray(3)
        Color.colorToHSV(current, hsv)
        var hue = hsv[0]
        var sat = hsv[1]
        var value = hsv[2]

        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(if (darkMode) Color.parseColor("#141416") else Color.WHITE, 28, strokeColor())
            setPadding(dp(22), dp(14), dp(22), dp(24))
        }
        sheet.addView(View(this).apply {
            background = rounded(Color.parseColor("#3A3A40"), 3)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(5)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        lateinit var dialog: android.app.Dialog
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(16))
        }
        header.addView(label("", 17f), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(label("主题颜色", 19f, bold = true))
        header.addView(label("完成", 16f, bold = true, color = accentColor()).apply {
            gravity = Gravity.END
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        sheet.addView(header)

        val previewDot = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(current) }
        }
        val previewName = label(themeName(current), 18f, bold = true)
        val previewRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        previewRow.addView(previewDot, LinearLayout.LayoutParams(dp(52), dp(52)).apply { rightMargin = dp(16) })
        val previewText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        previewText.addView(previewName)
        previewText.addView(label("选色立即生效；太暗或太亮的自定义色会自动调整明度，保证文字读得清",
            13f, color = subColor()).apply { setPadding(0, dp(4), 0, 0) })
        previewRow.addView(previewText, LinearLayout.LayoutParams(0, -2, 1f))
        sheet.addView(previewRow)

        sheet.addView(label("预置颜色", 16f, bold = true).apply { setPadding(0, dp(20), 0, dp(12)) })
        var paletteView: View? = null
        var hueView: View? = null
        val hexInput = EditText(this).apply {
            setText("#%06X".format(current and 0xFFFFFF))
            textSize = 16f
            setSingleLine(true)
            setTextColor(textColor())
            background = rounded(innerColor(), 16, strokeColor())
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        fun refreshPalette() {
            val hueColor = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
            paletteView?.background = android.graphics.drawable.LayerDrawable(arrayOf(
                GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(Color.WHITE, hueColor)).apply { cornerRadius = dp(18).toFloat() },
                GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.TRANSPARENT, Color.BLACK)).apply { cornerRadius = dp(18).toFloat() },
            ))
        }
        fun pick(color: Int, name: String) {
            (previewDot.background as GradientDrawable).setColor(color)
            previewName.text = name
            hexInput.setText("#%06X".format(color and 0xFFFFFF))
            Color.colorToHSV(color, hsv)
            hue = hsv[0]; sat = hsv[1]; value = hsv[2]
            refreshPalette()
            applyThemeColor(color)
        }
        themePresets.chunked(4).forEach { rowPresets ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowPresets.forEach { (name, hex) ->
                val color = Color.parseColor(hex)
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(0, dp(6), 0, dp(6))
                    setOnClickListener { pick(color, name) }
                }
                cell.addView(label(if (color == current) "✓" else "", 20f, bold = true,
                    color = if (Color.luminance(color) > 0.55f) Color.BLACK else Color.WHITE).apply {
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(color)
                        if (color == current) setStroke(dp(3), textColor())
                    }
                }, LinearLayout.LayoutParams(dp(58), dp(58)))
                cell.addView(label(name, 13f, color = subColor()).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(7), 0, 0)
                })
                row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
            }
            sheet.addView(row)
        }

        sheet.addView(label("自定义色值", 16f, bold = true).apply { setPadding(0, dp(18), 0, dp(12)) })
        val hexRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hexRow.addView(hexInput, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(12) })
        hexRow.addView(Button(this).apply {
            text = "应用"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentColor())
            background = rounded(
                Color.argb(46, Color.red(current), Color.green(current), Color.blue(current)), 24)
            stateListAnimator = null
            setOnClickListener {
                try {
                    val parsed = Color.parseColor(hexInput.text.toString().trim())
                    pick(parsed, themeName(parsed))
                } catch (e: Exception) {
                    toast("色值不对，填 #RRGGBB 这种格式")
                }
            }
        }, LinearLayout.LayoutParams(dp(92), dp(52)))
        sheet.addView(hexRow)

        sheet.addView(label("调色板", 16f, bold = true).apply { setPadding(0, dp(18), 0, dp(12)) })
        val palette = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(190))
            setOnTouchListener { view, event ->
                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN ||
                    event.actionMasked == android.view.MotionEvent.ACTION_MOVE) {
                    sat = (event.x / view.width).coerceIn(0f, 1f)
                    value = (1f - event.y / view.height).coerceIn(0.25f, 1f)
                    val color = Color.HSVToColor(floatArrayOf(hue, sat, value))
                    (previewDot.background as GradientDrawable).setColor(color)
                    previewName.text = "自定义"
                    hexInput.setText("#%06X".format(color and 0xFFFFFF))
                    if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                        // apply on release-ish: tap applies immediately
                        applyThemeColor(color)
                    }
                }
                true
            }
        }
        paletteView = palette
        sheet.addView(palette)
        val hueBar = View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(
                Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
                Color.BLUE, Color.MAGENTA, Color.RED,
            )).apply { cornerRadius = dp(16).toFloat() }
            layoutParams = LinearLayout.LayoutParams(-1, dp(32)).apply { topMargin = dp(16) }
            setOnTouchListener { view, event ->
                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN ||
                    event.actionMasked == android.view.MotionEvent.ACTION_MOVE) {
                    hue = (event.x / view.width).coerceIn(0f, 1f) * 360f
                    refreshPalette()
                    val color = Color.HSVToColor(floatArrayOf(hue, sat.coerceAtLeast(0.35f), value.coerceAtLeast(0.55f)))
                    (previewDot.background as GradientDrawable).setColor(color)
                    previewName.text = "自定义"
                    hexInput.setText("#%06X".format(color and 0xFFFFFF))
                    if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                        applyThemeColor(color)
                    }
                }
                true
            }
        }
        hueView = hueBar
        sheet.addView(hueBar)
        refreshPalette()

        val scroll = ScrollView(this).apply { addView(sheet) }
        dialog = android.app.Dialog(this).apply {
            setContentView(scroll)
            window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                setLayout(-1, (resources.displayMetrics.heightPixels * 0.92f).toInt())
                setDimAmount(0.65f)
            }
        }
        dialog.show()
    }

    companion object {
        // Process-level (not per-Activity) busy flags: recreate() on
        // dark-mode/theme/rotation must not let the new instance start
        // a second generation/model-or-update download writing the
        // same .part file while the old thread is still running
        // (shutdownNow cannot interrupt a blocked socket read).
        @Volatile private var generationBusy = false
        @Volatile private var updateBusy = false
        @Volatile private var modelVerified = false
        private const val UPDATE_API_URL =
            "https://api.github.com/repos/510790312-qq/bodle-voice/releases/latest"

        // Lite-package model pack: fixed release tag, per-file assets,
        // SHA-256 pinned to the exact files the full package bundles.
        private const val MODEL_BASE_URL =
            "https://github.com/510790312-qq/bodle-voice" +
                "/releases/download/model-v1/"
        private val MODEL_FILES = listOf(
            Triple("encoder.int8.onnx", 5570211L,
                "f2de9a761a85e5ddd125dee6e05bad1c7ee92c11b83b4d775dab216a6aa41379"),
            Triple("decoder.int8.onnx", 124657100L,
                "3cc2e08a96610d7ea1b227398e97cdbbe0414499741d3aec0b8113db2a2ab251"),
            Triple("vocoder.onnx", 54157409L,
                "bcb3b970e384161c4d634f0bb9e999ff1c471b34c9bc0b1049a5014065ed3cc0"),
        )

        private data class Voice(
            val name: String, val assetPath: String, val referenceText: String,
            val avatarPath: String = "", val emotion: String = "",
            val douyinUrl: String = "",
            val douyinSecUid: String = "",
            val douyinUid: String = "",
            // Extra reference segments (1.1.15 multi-segment
            // embedding average); empty for older voices.
            val extraRefPaths: List<String> = emptyList(),
            // Fine-tuned pack voice (1.1.16): engine "gpt-ft"
            // with weights in ftDir, or "gpt-ft-missing" after a
            // backup restore without the weights.
            val engine: String = "",
            val ftDir: String = "",
            val packId: String = "",
            // The voice's own recorded mua segment (1.1.20),
            // replayed verbatim for mua in the script; empty
            // when the reference had no kiss (synth fallback).
            val kissPath: String = "",
        ) {
            val isFt: Boolean get() = engine == FtPack.ENGINE_FT
            val ftMissing: Boolean
                get() = engine == FtPack.ENGINE_FT_MISSING
        }

    }
}
