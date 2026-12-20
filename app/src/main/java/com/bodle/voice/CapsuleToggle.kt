package com.bodle.voice

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import kotlin.math.abs

/**
 * Sliding capsule toggle as ONE custom view: track, pill and both labels
 * are drawn in onDraw and touches handled in onTouchEvent, so no child
 * view or parent can steal the drag. Tap a side or drag the pill;
 * release snaps to the nearest side with a slight overshoot.
 * onSelect fires when the settled side changes; onSettled after every
 * gesture (dark mode recreates the activity there).
 */
class CapsuleToggleView(
    context: Context,
    private val labels: List<String>,
    selected: Int,
    private val trackColor: Int,
    private val strokeColor: Int,
    private val pillColor: Int,
    private val selectedTextColor: Int,
    private val unselectedTextColor: Int,
    private val onSelect: (Int) -> Unit,
    private val onSettled: ((Int) -> Unit)? = null,
) : View(context) {

    constructor(
        context: Context, leftLabel: String, rightLabel: String, selected: Int,
        trackColor: Int, strokeColor: Int, pillColor: Int,
        selectedTextColor: Int, unselectedTextColor: Int,
        onSelect: (Int) -> Unit, onSettled: ((Int) -> Unit)? = null,
    ) : this(context, listOf(leftLabel, rightLabel), selected, trackColor,
        strokeColor, pillColor, selectedTextColor, unselectedTextColor,
        onSelect, onSettled)

    private var current = selected.coerceIn(0, labels.size - 1)
    private var fraction = current.toFloat() // pill position in slot units
    private var animator: ValueAnimator? = null
    private var downX = 0f
    private var downFraction = 0f
    private var dragging = false

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = trackColor }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = strokeColor; style = Paint.Style.STROKE; strokeWidth = dp(1f)
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pillColor }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(if (labels.size > 2) 15f else 16f)
        // Selected label is white (user preference); soft shadow keeps it
        // readable on bright accent pills.
        setShadowLayer(dp(2f), 0f, dp(1f), Color.argb(110, 0, 0, 0))
    }

    init {
        isClickable = true
        isFocusable = true
        contentDescription = labels.joinToString(" / ")
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, dp(52f).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val track = RectF(dp(0.5f), dp(0.5f), w - dp(0.5f), h - dp(0.5f))
        canvas.drawRoundRect(track, h / 2f, h / 2f, trackPaint)
        canvas.drawRoundRect(track, h / 2f, h / 2f, strokePaint)

        val inset = dp(4f)
        val pillW = (w - inset * 2) / labels.size
        val pillX = inset + fraction * pillW
        val pill = RectF(pillX, inset, pillX + pillW, h - inset)
        canvas.drawRoundRect(pill, (h - inset * 2) / 2f, (h - inset * 2) / 2f, pillPaint)

        val baseline = h / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        // Blend label colors by how much the pill covers each slot.
        val nearest = fraction.toInt().coerceIn(0, labels.size - 1)
        labels.forEachIndexed { i, label ->
            val cover = (1f - abs(fraction - i)).coerceIn(0f, 1f)
            textPaint.typeface = if (i == nearest ||
                (fraction - nearest > 0.5f && i == nearest + 1))
                Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textPaint.color = blend(unselectedTextColor, selectedTextColor, cover)
            canvas.drawText(label, w * (i + 0.5f) / labels.size, baseline, textPaint)
        }
    }

    private fun blend(from: Int, to: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun ch(shift: Int): Int {
            val a = (from shr shift) and 0xFF
            val b = (to shr shift) and 0xFF
            return (a + (b - a) * k).toInt()
        }
        return Color.argb(255, ch(16), ch(8), ch(0))
    }

    private fun settle(index: Int) {
        val changed = index != current
        current = index
        animator?.cancel()
        animator = ValueAnimator.ofFloat(fraction, index.toFloat()).apply {
            duration = 240
            interpolator = OvershootInterpolator(1.1f)
            addUpdateListener {
                fraction = (it.animatedValue as Float).coerceIn(-0.04f, labels.size - 1 + 0.04f)
                invalidate()
            }
            start()
        }
        if (changed) onSelect(index)
        onSettled?.invoke(index)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animator?.cancel()
                downX = event.x
                downFraction = fraction
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                if (abs(dx) > dp(4f)) dragging = true
                if (dragging && width > 0) {
                    val pillW = (width - dp(8f)) / labels.size
                    fraction = (downFraction + dx / pillW).coerceIn(0f, (labels.size - 1).toFloat())
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val index = if (dragging) {
                    kotlin.math.round(fraction).toInt()
                } else {
                    (event.x / width * labels.size).toInt()
                }.coerceIn(0, labels.size - 1)
                settle(index)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/**
 * Pushpin icon drawn as vector paths. Unpinned: gray outline （无色）.
 * Pinned: filled accent theme color.
 */
class PinIconView(context: Context) : View(context) {
    var pinned: Boolean = false
        set(value) { field = value; invalidate() }
    var accent: Int = Color.parseColor("#5EA8FF")
    var outline: Int = Color.parseColor("#9A9AA3")

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init {
        isClickable = true
        contentDescription = "置顶"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(dp(40f).toInt(), dp(40f).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        // Pin in a 24x24 unit space, tilted like a classic map pin tack:
        // round head, trapezoid body, collar, needle.
        val s = minOf(width, height) / 24f
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.rotate(45f)
        canvas.scale(s, s)
        canvas.translate(-12f, -12f)

        val body = Path().apply {
            // head
            addCircle(12f, 5.2f, 3.4f, Path.Direction.CW)
            // body trapezoid
            moveTo(7.2f, 9.4f)
            lineTo(16.8f, 9.4f)
            lineTo(14.6f, 15.2f)
            lineTo(9.4f, 15.2f)
            close()
        }
        if (pinned) {
            paint.style = Paint.Style.FILL
            paint.color = accent
            canvas.drawPath(body, paint)
            // collar
            canvas.drawRoundRect(RectF(8.6f, 15.2f, 15.4f, 17.4f), 1.1f, 1.1f, paint)
            // needle
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.9f
            canvas.drawLine(12f, 17.4f, 12f, 22.2f, paint)
        } else {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.7f
            paint.color = outline
            canvas.drawPath(body, paint)
            canvas.drawRoundRect(RectF(8.6f, 15.2f, 15.4f, 17.4f), 1.1f, 1.1f, paint)
            canvas.drawLine(12f, 17.4f, 12f, 22.2f, paint)
        }
        canvas.restore()
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/**
 * Share icon drawn as vector paths: the standard Android share
 * glyph — three dots connected by lines. Replaces the iOS-style
 * box-and-arrow (v1.3.13), which read as "upload" at small size.
 */
class ShareIconView(context: Context) : View(context) {
    var accent: Int = Color.parseColor("#5EA8FF")

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    init {
        isClickable = true
        contentDescription = "分享配音"
    }

    override fun onDraw(canvas: Canvas) {
        // 24x24 unit space, centred with padding.
        val s = minOf(width, height) / 40f
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(s, s)
        canvas.translate(-12f, -12f)
        // Dot centres: left-middle, top-right, bottom-right.
        val dots = arrayOf(
            floatArrayOf(6f, 12f),
            floatArrayOf(18f, 5.5f),
            floatArrayOf(18f, 18.5f),
        )
        linePaint.color = accent
        linePaint.strokeWidth = 2.2f
        canvas.drawLine(dots[0][0], dots[0][1], dots[1][0], dots[1][1], linePaint)
        canvas.drawLine(dots[0][0], dots[0][1], dots[2][0], dots[2][1], linePaint)
        dotPaint.color = accent
        for ((cx, cy) in dots) canvas.drawCircle(cx, cy, 3.1f, dotPaint)
        canvas.restore()
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/**
 * Floating generate/play button icon, self-drawn vector (white on
 * the accent circle background set by the host): rounded play
 * triangle, pause bars, microphone, and a busy ring. Replaces
 * emoji/glyph text (🎙/▶/⏸/◌), which rendered inconsistently.
 */
class FabIconView(context: Context) : View(context) {
    enum class State { MIC, PLAY, PAUSE, BUSY }

    var state: State = State.MIC
        set(value) {
            if (field != value) { field = value; invalidate() }
        }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = Color.WHITE
    }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.WHITE
        strokeCap = Paint.Cap.ROUND
    }

    init { isClickable = true }

    override fun onDraw(canvas: Canvas) {
        // 24x24 unit space centred in the circular button.
        val s = minOf(width, height) / 44f
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(s, s)
        canvas.translate(-12f, -12f)
        when (state) {
            State.PLAY -> {
                // Rounded-corner triangle, optically centred right.
                val p = Path().apply {
                    moveTo(9.2f, 6.4f)
                    lineTo(17.6f, 10.9f)
                    quadTo(19.0f, 12f, 17.6f, 13.1f)
                    lineTo(9.2f, 17.6f)
                    quadTo(7.6f, 18.4f, 7.6f, 16.6f)
                    lineTo(7.6f, 7.4f)
                    quadTo(7.6f, 5.6f, 9.2f, 6.4f)
                    close()
                }
                canvas.drawPath(p, fill)
            }
            State.PAUSE -> {
                canvas.drawRoundRect(
                    RectF(7.4f, 6f, 10.6f, 18f), 1.6f, 1.6f, fill)
                canvas.drawRoundRect(
                    RectF(13.4f, 6f, 16.6f, 18f), 1.6f, 1.6f, fill)
            }
            State.MIC -> {
                // Sparkles: one big four-point star + two small
                // ones (generate = AI magic, replaces the mic).
                fun star(cx: Float, cy: Float, r: Float) {
                    val w = r * 0.22f
                    val p = Path().apply {
                        moveTo(cx, cy - r)
                        quadTo(cx + w, cy - w, cx + r, cy)
                        quadTo(cx + w, cy + w, cx, cy + r)
                        quadTo(cx - w, cy + w, cx - r, cy)
                        quadTo(cx - w, cy - w, cx, cy - r)
                        close()
                    }
                    canvas.drawPath(p, fill)
                }
                star(10.6f, 12.6f, 6.4f)
                star(17.6f, 6.4f, 3.0f)
                star(18.4f, 15.8f, 2.2f)
            }
            State.BUSY -> {
                stroke.strokeWidth = 2.1f
                canvas.drawArc(
                    RectF(6f, 6f, 18f, 18f), -60f, 270f, false, stroke)
            }
        }
        canvas.restore()
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
