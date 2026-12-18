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
    private var pillFraction = 1f / 8f
    var tabCount = 4
    private var pillStretch = 1f
    private var pillPressed = false

    fun setPill(fraction: Float, stretch: Float = 1f, pressed: Boolean = false) {
        pillFraction = fraction.coerceIn(0f, 1f)
        pillStretch = stretch.coerceIn(0.92f, 1.45f)
        pillPressed = pressed
        invalidate()
    }

    fun pillFraction(): Float = pillFraction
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
            val scale = if (liquid) 0.35f else 0.16f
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
            backdrop = boxBlur(bitmap, if (liquid) 1 else 8)
            invalidate()
        } catch (_: Exception) {
            visibility = View.VISIBLE
        }
    }

    /** Two-pass box blur approximating a Gaussian blur of the backdrop. */
    private fun boxBlur(src: Bitmap, radius: Int): Bitmap {
        if (radius < 1) return src
        val w = src.width
        val h = src.height
        var pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        repeat(2) {
            val tmp = IntArray(w * h)
            // horizontal
            for (y in 0 until h) {
                var a = 0; var r = 0; var g = 0; var b = 0
                for (x in -radius..radius) {
                    val c = pixels[y * w + x.coerceIn(0, w - 1)]
                    a += c ushr 24; r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF
                }
                val count = radius * 2 + 1
                for (x in 0 until w) {
                    tmp[y * w + x] = ((a / count) shl 24) or ((r / count) shl 16) or
                        ((g / count) shl 8) or (b / count)
                    val outC = pixels[y * w + (x - radius).coerceIn(0, w - 1)]
                    val inC = pixels[y * w + (x + radius + 1).coerceIn(0, w - 1)]
                    a += (inC ushr 24) - (outC ushr 24)
                    r += ((inC shr 16) and 0xFF) - ((outC shr 16) and 0xFF)
                    g += ((inC shr 8) and 0xFF) - ((outC shr 8) and 0xFF)
                    b += (inC and 0xFF) - (outC and 0xFF)
                }
            }
            // vertical
            val out = IntArray(w * h)
            for (x in 0 until w) {
                var a = 0; var r = 0; var g = 0; var b = 0
                for (y in -radius..radius) {
                    val c = tmp[y.coerceIn(0, h - 1) * w + x]
                    a += c ushr 24; r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF
                }
                val count = radius * 2 + 1
                for (y in 0 until h) {
                    out[y * w + x] = ((a / count) shl 24) or ((r / count) shl 16) or
                        ((g / count) shl 8) or (b / count)
                    val outC = tmp[(y - radius).coerceIn(0, h - 1) * w + x]
                    val inC = tmp[(y + radius + 1).coerceIn(0, h - 1) * w + x]
                    a += (inC ushr 24) - (outC ushr 24)
                    r += ((inC shr 16) and 0xFF) - ((outC shr 16) and 0xFF)
                    g += ((inC shr 8) and 0xFF) - ((outC shr 8) and 0xFF)
                    b += (inC and 0xFF) - (outC and 0xFF)
                }
            }
            pixels = out
        }
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(pixels, 0, w, 0, 0, w, h)
        if (result !== src) src.recycle()
        return result
    }


    // Refraction lens shader adapted from Kyant0/AndroidLiquidGlass
    // (Apache-2.0) via miuix example Lens.kt, as used by MicMask:
    // circleMap profile, refraction only within refractionHeight of rim.
    private val refractionShaderSrc = """
        uniform shader src;
        uniform float2 size;
        uniform float radius;
        uniform float strength;
        uniform float2 center;
        uniform float2 halfSize;
        uniform float dispersion;
        float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
            float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
            float outside = length(max(cornerCoord, float2(0.0))) - radius;
            float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
            return outside + inside;
        }
        float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
            float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
            if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
                return sign(coord) * normalize(max(cornerCoord, float2(0.0)) + float2(0.0001));
            } else {
                float gradX = step(cornerCoord.y, cornerCoord.x);
                return sign(coord) * float2(gradX, 1.0 - gradX);
            }
        }
        float circleMap(float x) {
            return 1.0 - sqrt(max(0.0, 1.0 - x * x));
        }
        half4 main(float2 coord) {
            float2 p = coord - center;
            float refractionHeight = radius * 0.85;
            float sd = sdRoundedRect(p, halfSize, radius);
            if (-sd >= refractionHeight) {
                return src.eval(coord);
            }
            sd = min(sd, 0.0);
            float d = circleMap(1.0 - -sd / refractionHeight) * -strength;
            float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
            float2 grad = normalize(gradSdRoundedRect(p, halfSize, gradRadius)
                + normalize(p + float2(0.0001)));
            float2 refracted = coord + d * grad;
            if (dispersion <= 0.0) {
                return src.eval(refracted);
            }
            float intensity = dispersion * ((p.x * p.y) / (halfSize.x * halfSize.y));
            float2 dispersed = d * grad * intensity;
            half4 color = half4(0.0);
            half4 red = src.eval(refracted + dispersed);
            color.r += red.r / 3.5; color.a += red.a / 7.0;
            half4 orange = src.eval(refracted + dispersed * 0.6667);
            color.r += orange.r / 3.5; color.g += orange.g / 7.0; color.a += orange.a / 7.0;
            half4 yellow = src.eval(refracted + dispersed * 0.3333);
            color.r += yellow.r / 3.5; color.g += yellow.g / 3.5; color.a += yellow.a / 7.0;
            half4 green = src.eval(refracted);
            color.g += green.g / 3.5; color.a += green.a / 7.0;
            half4 cyan = src.eval(refracted - dispersed * 0.3333);
            color.g += cyan.g / 3.5; color.b += cyan.b / 3.0; color.a += cyan.a / 7.0;
            half4 blue = src.eval(refracted - dispersed * 0.6667);
            color.b += blue.b / 3.0; color.a += blue.a / 7.0;
            half4 purple = src.eval(refracted - dispersed);
            color.r += purple.r / 7.0; color.b += purple.b / 3.0; color.a += purple.a / 7.0;
            return color;
        }
    """.trimIndent()

    private fun refractionPaint(
        bmp: Bitmap, viewW: Float, viewH: Float,
        centerX: Float, centerY: Float, halfW: Float, halfH: Float,
        strength: Float, dispersion: Float = 0f,
    ): Paint? {
        if (android.os.Build.VERSION.SDK_INT < 33) return null
        return try {
            val shader = android.graphics.RuntimeShader(refractionShaderSrc)
            val bmpShader = android.graphics.BitmapShader(
                bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val matrix = android.graphics.Matrix()
            matrix.setScale(viewW / bmp.width, viewH / bmp.height)
            bmpShader.setLocalMatrix(matrix)
            shader.setInputShader("src", bmpShader)
            shader.setFloatUniform("size", viewW, viewH)
            shader.setFloatUniform("radius", halfH)
            shader.setFloatUniform("strength", strength)
            shader.setFloatUniform("center", centerX, centerY)
            shader.setFloatUniform("halfSize", halfW, halfH)
            shader.setFloatUniform("dispersion", dispersion)
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.shader = shader
                isFilterBitmap = true
            }
        } catch (e: Exception) {
            null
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
            matrix.setSaturation(if (liquid) 1.9f else 1.15f)
            paint.reset()
            paint.isAntiAlias = true
            paint.isFilterBitmap = true
            paint.colorFilter = ColorMatrixColorFilter(matrix)
            val shaderPaint = if (liquid) refractionPaint(
                bmp, w, h, w / 2f, h / 2f, w / 2f, h / 2f, h * 0.42f) else null
            if (shaderPaint != null) {
                shaderPaint.colorFilter = ColorMatrixColorFilter(matrix)
                canvas.drawRect(rect, shaderPaint)
            } else if (liquid) {
                val meshW = 28
                val meshH = 10
                val verts = FloatArray((meshW + 1) * (meshH + 1) * 2)
                val band = h * 0.52f
                val bulge = h * 0.24f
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
        val tintAlpha = ((opacity * 255 / 100) * if (liquid) 0.10f else 1f).toInt().coerceIn(6, 235)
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
        val sheen = if (liquid) 56 else 42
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
                Color.argb(if (liquid) 90 else 90, 255, 255, 255),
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

        // 5b) Bottom inner shadow: grounds the capsule and sells the float
        paint.shader = LinearGradient(
            0f, h * 0.58f, 0f, h,
            intArrayOf(Color.TRANSPARENT, Color.argb(if (darkMode) 92 else 54, 0, 0, 0)),
            null, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, h * 0.58f, w, h, paint)
        paint.shader = null

        // 5c) Inset glow (inset box-shadow: 0 0 20px -5px rgba(255,255,255,.45))
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        for (i in 0 until 7) {
            val inset = 2f + i * 2.4f
            paint.strokeWidth = 2.6f
            paint.color = Color.argb((30 - i * 4).coerceAtLeast(4), 255, 255, 255)
            canvas.drawRoundRect(
                RectF(inset, inset, w - inset, h - inset),
                (radius - inset).coerceAtLeast(1f), (radius - inset).coerceAtLeast(1f), paint,
            )
        }
        paint.reset()
        paint.isAntiAlias = true

        canvas.restore()

        // 6) Refractive rim: bright outer edge + soft inner shadow line
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(
                Color.argb(225, 255, 255, 255),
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
        // Shine layer: inset 2px 2px 1px rgba(255,255,255,.5) top-left
        // plus inset -1px -1px 1px rgba(255,255,255,.5) bottom-right
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.4f
        paint.color = Color.argb(128, 255, 255, 255)
        canvas.drawArc(RectF(2f, 2f, w - 2f, h - 2f), 100f, 190f, false, paint)
        paint.color = Color.argb(96, 255, 255, 255)
        canvas.drawArc(RectF(2f, 2f, w - 2f, h - 2f), -80f, 170f, false, paint)
        paint.reset()
        paint.isAntiAlias = true

        super.onDraw(canvas)
    }

    private var childBitmap: Bitmap? = null

    private fun pillRect(): RectF {
        val w = width.toFloat()
        val h = height.toFloat()
        val pillW = (w / tabCount.coerceAtLeast(1) - 6f) * pillStretch
        val pillH = h + if (pillPressed) 14f else 8f
        val cx = (pillFraction * w).coerceIn(pillW / 2f + 4f, w - pillW / 2f - 4f)
        return RectF(cx - pillW / 2f, (h - pillH) / 2f, cx + pillW / 2f, (h + pillH) / 2f)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) {
            super.dispatchDraw(canvas)
            return
        }
        // Hide the flat labels under the pill: only the refracted copy drawn
        // by drawPillLens may show there, otherwise the unmagnified original
        // ghosts through the lens as a double image.
        val rect = pillRect()
        val path = Path().apply {
            addRoundRect(rect, rect.height() / 2f, rect.height() / 2f, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipOutPath(path)
        super.dispatchDraw(canvas)
        canvas.restore()
        drawPillLens(canvas)
    }

    // The selection pill is a lens ABOVE the labels: centre undistorted,
    // rim refracts/compresses whatever text/icon passes under its edge,
    // instead of the pill sliding behind flat labels.
    private fun drawPillLens(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val pillRect = pillRect()
        val cx = pillRect.centerX()
        val pillRadius = pillRect.height() / 2f
        val pillPath = Path().apply { addRoundRect(pillRect, pillRadius, pillRadius, Path.Direction.CW) }

        // snapshot of the labels/icons only
        val bmp = childBitmap?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { childBitmap = it }
        bmp.eraseColor(Color.TRANSPARENT)
        val childCanvas = Canvas(bmp)
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            childCanvas.save()
            childCanvas.translate(child.left.toFloat(), child.top.toFloat())
            child.draw(childCanvas)
            childCanvas.restore()
        }

        paint.reset()
        paint.isAntiAlias = true
        // glass body
        paint.shader = LinearGradient(
            pillRect.left, pillRect.top, pillRect.right, pillRect.bottom,
            if (darkMode) intArrayOf(
                Color.argb(if (pillPressed) 56 else 34, 255, 255, 255),
                Color.argb(16, 190, 210, 240),
                Color.argb(if (pillPressed) 48 else 28, 255, 255, 255),
            ) else intArrayOf(
                Color.argb(150, 255, 255, 255),
                Color.argb(90, 220, 235, 252),
                Color.argb(130, 255, 255, 255),
            ),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(pillRect, pillRadius, pillRadius, paint)
        paint.shader = null

        // True refraction like the reference: the centre is undistorted
        // (1:1), and content near/outside the rim is compressed into the
        // edge band, so icons/text bend as the pill passes over them.
        val satMatrix = ColorMatrix().apply { setSaturation(1.5f) }
        paint.colorFilter = ColorMatrixColorFilter(satMatrix)
        val meshW = 56
        val meshH = 18
        val verts = FloatArray((meshW + 1) * (meshH + 1) * 2)
        val halfW = pillRect.width() / 2f
        val halfH = pillRect.height() / 2f
        val cy = pillRect.centerY()
        var vi = 0
        for (gy in 0..meshH) {
            for (gx in 0..meshW) {
                val sx = w * gx / meshW
                val sy = h * gy / meshH
                val nx = (sx - cx) / halfW
                val ny = (sy - cy) / halfH
                // capsule-ish radial coordinate
                val r = kotlin.math.sqrt(nx * nx + ny * ny)
                val scale = when {
                    r <= 0.62f -> 1f
                    r >= 1.45f -> 0.70f
                    else -> {
                        val t = (r - 0.62f) / 0.83f
                        1f - 0.30f * (t * t * (3f - 2f * t))
                    }
                }
                verts[vi++] = cx + (sx - cx) * scale
                verts[vi++] = cy + (sy - cy) * scale
            }
        }
        canvas.save()
        canvas.clipPath(pillPath)
        val lensPaint = refractionPaint(
            bmp, w, h, cx, cy, halfW, halfH, halfH * 0.55f, dispersion = 0.6f)
        if (lensPaint != null) {
            lensPaint.colorFilter = ColorMatrixColorFilter(satMatrix)
            canvas.drawRect(pillRect, lensPaint)
        } else {
            canvas.drawBitmapMesh(bmp, meshW, meshH, verts, 0, null, 0, paint)
        }
        canvas.restore()
        paint.reset()
        paint.isAntiAlias = true

        // specular sheen + rim over the lens
        paint.shader = LinearGradient(
            pillRect.left, pillRect.top, pillRect.right, pillRect.bottom,
            intArrayOf(
                Color.argb(if (pillPressed) 120 else 84, 255, 255, 255),
                Color.argb(0, 255, 255, 255),
                Color.argb(0, 255, 255, 255),
                Color.argb(if (pillPressed) 90 else 60, 255, 255, 255),
            ),
            floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(pillRect, pillRadius, pillRadius, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.2f
        paint.color = Color.argb(if (pillPressed) 245 else 215, 255, 255, 255)
        canvas.drawRoundRect(pillRect, pillRadius, pillRadius, paint)
        paint.reset()
        paint.isAntiAlias = true
    }
}
