// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.annotation.TargetApi
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.ImageDecoder
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.util.AtomicFile
import android.view.View
import android.view.WindowManager
import app.chronotif.Prefs
import java.io.File
import kotlin.math.roundToInt

/**
 * Experimental static-image lens. Its only source is an image explicitly picked
 * in Settings, copied into app-private no-backup storage. Never read the system
 * wallpaper, another window, notification content, or a screen capture.
 */
internal object FloatingRefraction {
    private fun file(context: Context) = File(context.noBackupFilesDir, "floating-refraction-source.jpg")
    private var cached: Bitmap? = null
    private var loaded = false
    var revision: Long = 0
        private set

    fun hasImage(context: Context): Boolean = file(context).isFile

    @Synchronized
    fun chooseImage(context: Context, uri: Uri): Boolean {
        return try {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val scale = minOf(1f, 1440f / maxOf(w, h).coerceAtLeast(1))
                decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1),
                    (h * scale).roundToInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            val atomic = AtomicFile(file(context))
            val stream = atomic.startWrite()
            try {
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream))
                atomic.finishWrite(stream)
            } catch (e: Exception) {
                atomic.failWrite(stream)
                throw e
            }
            cached = BitmapFactory.decodeFile(file(context).absolutePath)
            loaded = true
            revision++
            cached != null
        } catch (_: Exception) { false } catch (_: OutOfMemoryError) { false }
    }

    @Synchronized
    fun clear(context: Context) {
        AtomicFile(file(context)).delete()
        cached = null
        loaded = true
        revision++
    }

    @Synchronized
    private fun image(context: Context): Bitmap? {
        if (!loaded) {
            cached = try { BitmapFactory.decodeFile(file(context).absolutePath) }
                catch (_: OutOfMemoryError) { null }
            loaded = true
        }
        return cached
    }

    fun create(owner: View, radius: Float, fg: Int, ripple: Int, groupRgb: Int? = null): Lens? {
        if (Build.VERSION.SDK_INT < 33 || !Prefs.floatingRefraction) return null
        val bitmap = image(owner.context) ?: return null
        return try {
            Lens(owner, bitmap, radius, fg, ripple, groupRgb)
        } catch (_: RuntimeException) { null } catch (_: OutOfMemoryError) { null }
    }

    @TargetApi(33)
    internal class Lens(
        private val owner: View, bitmap: Bitmap, private var radius: Float,
        fg: Int, ripple: Int, groupRgb: Int? = null,
    ) : Drawable() {
        private val source = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
        }
        private val shader = RuntimeShader(PROGRAM).apply {
            setInputShader("image", source)
            setFloatUniform("imageSize", bitmap.width.toFloat(), bitmap.height.toFloat())
        }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = this@Lens.shader }
        private val area = RectF()
        private val position = IntArray(2)
        private var revealOriginX: Int? = null
        private var revealOriginY = 0

        internal fun setRevealOrigin(x: Int?, y: Int) {
            revealOriginX = x
            revealOriginY = y
        }
        private var lastX = Int.MIN_VALUE
        private var lastY = Int.MIN_VALUE
        private val fallback = FloatingGlass.background(radius, fg, ripple, groupRgb)
        private val dark = FloatingCardAppearance.lightText(fg)
        private val density = owner.resources.displayMetrics.density
        private val tint = groupRgb ?: FloatingGlass.backgroundRgb()
            ?: FloatingCardAppearance.rgb(Prefs.floatingGlassColour)
            ?: if (dark) 0x17191C else 0xF2F2F5
        private val strength = Prefs.floatingRefractionStrength / 100f
        // Independent of the R18 glass opacity: keep its saved value intact.
        private val tintAmount = Prefs.floatingRefractionTint / 100f
        private val blur = Prefs.floatingRefractionBlur / 100f
        private val rim = Prefs.floatingRefractionRim / 100f
        private val zoom = Prefs.floatingRefractionZoom / 100f
        private val offsetX = Prefs.floatingRefractionOffsetX / 100f
        private val offsetY = Prefs.floatingRefractionOffsetY / 100f

        private val rippleMask = Ui.rounded(-1, radius)

        fun ripple(colour: Int): Drawable =
            RippleDrawable(ColorStateList.valueOf(colour), this, rippleMask)

        fun updateRadius(value: Float) {
            if (radius == value) return
            radius = value
            rippleMask.cornerRadius = value
            FloatingGlass.updateRadius(fallback, value)
            invalidateSelf()
        }

        // Re-render only after the view's screen position actually changes.
        fun syncPosition() {
            owner.getLocationOnScreen(position)
            if (position[0] == lastX && position[1] == lastY) return
            lastX = position[0]
            lastY = position[1]
            invalidateSelf()
        }

        override fun onBoundsChange(bounds: Rect) {
            area.set(bounds)
            fallback.bounds = bounds
        }

        override fun draw(canvas: Canvas) {
            if (!canvas.isHardwareAccelerated || area.width() <= 0 || area.height() <= 0) {
                fallback.draw(canvas)
                return
            }
            try {
                val origin = revealOriginX
                if (origin == null) owner.getLocationOnScreen(position)
                else {
                    position[0] = origin
                    position[1] = revealOriginY
                }
                lastX = position[0]
                lastY = position[1]
                val screen = owner.context.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
                val r = radius.coerceAtMost(minOf(area.width(), area.height()) / 2f)
                shader.setFloatUniform("size", area.width(), area.height())
                shader.setFloatUniform("origin", (position[0] - screen.left).toFloat(), (position[1] - screen.top).toFloat())
                shader.setFloatUniform("screenSize", screen.width().coerceAtLeast(1).toFloat(), screen.height().coerceAtLeast(1).toFloat())
                shader.setFloatUniform("radius", r)
                shader.setFloatUniform("band", (18f * density).coerceAtMost(area.height() / 2f))
                shader.setFloatUniform("bend", 44f * density * strength)
                shader.setFloatUniform("fringe", 2.2f * density * strength)
                shader.setFloatUniform("blurRadius", 10f * density * blur)
                shader.setFloatUniform("rimStrength", rim)
                shader.setFloatUniform("rimWidth", density * 1.5f)
                shader.setFloatUniform("zoom", zoom)
                shader.setFloatUniform("imageOffset", offsetX * screen.width(), offsetY * screen.height())
                shader.setFloatUniform("tintColor", ((tint shr 16) and 255) / 255f,
                    ((tint shr 8) and 255) / 255f, (tint and 255) / 255f)
                shader.setFloatUniform("tintAmount", tintAmount)
                canvas.drawRoundRect(area, r, r, paint)
            } catch (_: RuntimeException) {
                fallback.draw(canvas)
            }
        }

        override fun getOutline(outline: Outline) {
            outline.setRoundRect(bounds, radius.coerceAtMost(minOf(bounds.width(), bounds.height()) / 2f))
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha; fallback.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            fallback.colorFilter = colorFilter
            invalidateSelf()
        }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    // Original AGSL implementation of a rounded lens sampling a known image.
    // The sample coordinates are center-cropped to the display; only the edge
    // band bends the image. No render-to-bitmap or background capture per frame.
    private const val PROGRAM = """
        uniform shader image;
        uniform float2 imageSize;
        uniform float2 screenSize;
        uniform float2 origin;
        uniform float2 size;
        uniform float radius;
        uniform float band;
        uniform float bend;
        uniform float fringe;
        uniform float3 tintColor;
        uniform float tintAmount;
        uniform float blurRadius;
        uniform float rimStrength;
        uniform float rimWidth;
        uniform float zoom;
        uniform float2 imageOffset;
        half4 main(float2 p) {
            float2 c = p - size * 0.5;
            float2 q = abs(c) - (size * 0.5 - float2(radius));
            float2 pos = max(q, float2(0.0));
            float distance = length(pos) + min(max(q.x, q.y), 0.0) - radius;
            float edge = 1.0 - smoothstep(0.0, max(band, 1.0), -distance);
            float2 normal = float2(0.0);
            if (length(pos) > 0.001) {
                normal = normalize(pos) * sign(c);
            } else if (q.x > q.y) {
                normal = float2(sign(c.x), 0.0);
            } else {
                normal = float2(0.0, sign(c.y));
            }
            float scale = max(screenSize.x / imageSize.x, screenSize.y / imageSize.y) * zoom;
            float2 uv = (origin + p - screenSize * 0.5 - imageOffset - normal * bend * edge * edge) / scale + imageSize * 0.5;
            float2 shift = normal * fringe * edge / scale;
            half4 middle = image.eval(uv);
            half3 rgb = half3(image.eval(uv + shift).r, middle.g, image.eval(uv - shift).b);
            // A bounded five-tap static image blur, skipped at zero.
            if (blurRadius > 0.01) {
                float step = blurRadius / scale;
                half3 nearby = image.eval(uv + float2(step, 0.0)).rgb
                    + image.eval(uv - float2(step, 0.0)).rgb
                    + image.eval(uv + float2(0.0, step)).rgb
                    + image.eval(uv - float2(0.0, step)).rgb;
                rgb = rgb * half(0.4) + nearby * half(0.15);
            }
            rgb = mix(rgb, half3(tintColor), half(tintAmount));
            float rim = 1.0 - smoothstep(0.0, max(rimWidth, 1.0), -distance);
            float light = 0.35 + 0.65 * abs(normal.y);
            float glow = edge * edge * 0.12;
            rgb = mix(rgb, half3(1.0), half(clamp((rim * light * 0.85 + glow) * rimStrength, 0.0, 1.0)));
            return half4(rgb, 1.0);
        }
    """
}
