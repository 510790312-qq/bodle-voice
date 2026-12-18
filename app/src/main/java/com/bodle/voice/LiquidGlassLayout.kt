package com.bodle.voice

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/**
 * Apple-style Liquid Glass capsule: a live, blurred and saturation-boosted
 * snapshot of whatever is behind the bar, layered with a translucent tint,
 * a diagonal specular sheen, a bright refractive rim and a soft inner
 * shadow. Frosted mode uses a heavier, more uniform tint with less sheen.
 */
class LiquidGlassLayout(context: Context) : LinearLayout(context) {

    private var darkMode = true
    private var liquid = true
    private var transparency = 75
    private var backdrop: Bitmap? = null
    private var lastCaptureMs = 0L

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()

    init {
        setWillNotDraw(false)
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
            }
        }
    }

    fun updateStyle(dark: Boolean, liquidGlass: Boolean, transparencyPercent: Int) {
        darkMode = dark
        liquid = liquidGlass
        transparency = transparencyPercent.coerceIn(0, 90)
        invalidate()
    }

    /** Re-capture the blurred backdrop from the parent view. */
    fun refreshBackdrop(force: Boolean = false) {
        val parentView = parent as? ViewGroup ?: return
        if (width == 0 || height == 0) {
            post { refreshBackdrop(force) }
            return
        }
        val now = System.currentTimeMillis()
        if (!force && now - lastCaptureMs < 90) return
        lastCaptureMs = now
        try {
            val scale = if (liquid) 0.28f else 0.14f
            val bw = (width * scale).toInt().coerceAtLeast(1)
            val bh = (height * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.scale(scale, scale)
            canvas.translate(-left.toFloat(), -top.toFloat())
            visibility = View.INVISIBLE
            parentView.draw(canvas)
            visibility = View.VISIBLE
            backdrop?.recycle()
            backdrop = bitmap
            invalidate()
        } catch (_: Exception) {
            visibility = View.VISIBLE
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val radius = h / 2f
        val rect = RectF(0f, 0f, w, h)

        canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW)
        canvas.clipPath(clipPath)

        // 1) Backdrop with edge-only refraction (per the Liquid Glass spec):
        //    the centre stays clear, only a band near the rim is displaced
        //    outward through a mesh, like light bending at a glass edge.
        backdrop?.let { bmp ->
            val matrix = ColorMatrix()
            matrix.setSaturation(if (liquid) 1.55f else 1.15f)
            paint.reset()
            paint.isAntiAlias = true
            paint.isFilterBitmap = true
            paint.colorFilter = ColorMatrixColorFilter(matrix)
            if (liquid) {
                val meshW = 28
                val meshH = 10
                val verts = FloatArray((meshW + 1) * (meshH + 1) * 2)
                val band = h * 0.42f
                val bulge = h * 0.16f
                var i = 0
                for (gy in 0..meshH) {
                    for (gx in 0..meshW) {
                        val x = gx * w / meshW
                        val y = gy * h / meshH
                        // distance to nearest edge, 0 at rim -> 1 inside
                        val dxEdge = minOf(x, w - x)
                        val dyEdge = minOf(y, h - y)
                        val d = minOf(dxEdge, dyEdge)
                        val t = (1f - (d / band).coerceIn(0f, 1f))
                        val amount = bulge * t * t
                        // push destination vertices outward near the rim so
                        // edge pixels stretch and bend; centre is untouched
                        val dirX = when {
                            dxEdge > dyEdge -> 0f
                            x < w / 2f -> -1f
                            else -> 1f
                        }
                        val dirY = when {
                            dyEdge >= dxEdge -> 0f
                            y < h / 2f -> -1f
                            else -> 1f
                        }
                        verts[i++] = x + dirX * amount
                        verts[i++] = y + dirY * amount
                    }
                }
                canvas.drawBitmapMesh(bmp, meshW, meshH, verts, 0, null, 0, paint)
            } else {
                canvas.drawBitmap(bmp, null, rect, paint)
            }
            paint.colorFilter = null
        }

        // 2) Translucent tint; transparency setting controls how much shows through
        val opacity = (100 - transparency).coerceIn(10, 92)
        val tintAlpha = ((opacity * 255 / 100) * if (liquid) 0.52f else 1f).toInt().coerceIn(14, 235)
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = if (darkMode) {
            LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    Color.argb((tintAlpha + 46).coerceAtMost(255), 255, 255, 255),
                    Color.argb(tintAlpha, 150, 160, 185),
                    Color.argb((tintAlpha - 18).coerceAtLeast(16), 30, 32, 44),
                ),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
            )
        } else {
            LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    Color.argb(238, 255, 255, 255),
                    Color.argb((tintAlpha + 120).coerceAtMost(248), 228, 238, 252),
                    Color.argb((tintAlpha + 92).coerceAtMost(238), 206, 220, 240),
                ),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
            )
        }
        if (!liquid) paint.alpha = 235
        canvas.drawRect(rect, paint)
        paint.shader = null
        paint.alpha = 255

        // 3) Diagonal specular sheen, stronger in liquid mode
        val sheen = if (liquid) 96 else 42
        paint.shader = LinearGradient(
            0f, 0f, w * 0.85f, h,
            intArrayOf(
                Color.argb(sheen, 255, 255, 255),
                Color.argb(sheen / 3, 255, 255, 255),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.38f, 0.72f), Shader.TileMode.CLAMP,
        )
        canvas.drawRect(rect, paint)
        paint.shader = null

        // 4) Top highlight band (light catching the upper rim)
        paint.shader = LinearGradient(
            0f, 0f, 0f, h * 0.55f,
            intArrayOf(
                Color.argb(if (liquid) 120 else 70, 255, 255, 255),
                Color.TRANSPARENT,
            ),
            null, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h * 0.55f, paint)
        paint.shader = null

        // 5) Bottom refraction glow
        paint.shader = LinearGradient(
            0f, h * 0.62f, 0f, h,
            intArrayOf(Color.TRANSPARENT, Color.argb(if (liquid) 66 else 34, 255, 255, 255)),
            null, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, h * 0.62f, w, h, paint)
        paint.shader = null

        canvas.restore()

        // 6) Refractive rim: bright outer edge + soft inner shadow line
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.2f
        paint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(
                Color.argb(190, 255, 255, 255),
                Color.argb(70, 255, 255, 255),
                Color.argb(130, 255, 255, 255),
            ),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(
            RectF(1.1f, 1.1f, w - 1.1f, h - 1.1f), radius, radius, paint,
        )
        paint.shader = null
        paint.strokeWidth = 1.4f
        paint.color = if (darkMode) Color.argb(56, 0, 0, 0) else Color.argb(36, 60, 80, 120)
        canvas.drawRoundRect(
            RectF(3.2f, 3.2f, w - 3.2f, h - 3.2f), radius, radius, paint,
        )
        paint.reset()
        paint.isAntiAlias = true

        super.onDraw(canvas)
    }
}
