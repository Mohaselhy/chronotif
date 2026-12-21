// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import android.widget.LinearLayout
import app.chronotif.Entry
import app.chronotif.Prefs

/** Draw only: no added layout row, touch target or notification snapshot. */
internal class FloatingRecentIcons(private val context: Context) {
    private data class Glyph(val token: String, val drawable: Drawable)
    private var glyphs = emptyList<Glyph>()
    private var surface: Drawable? = null
    private var surfaceKey: List<Any>? = null
    private var surfaceRadius = 0f
    private var surfaceOwner: View? = null
    private var refraction: FloatingRefraction.Lens? = null
    private val screenOrigin = IntArray(2)
    private val samsungRim = MediaSurfaceOutline(context)
    private var dirty = false
    private var started = 0L
    private var membershipChanged = false
    private var widthFrom = 0
    private var widthTarget = 0
    private var widthStarted = 0L
    private val arriving = HashMap<String, Long>()
    private var alpha = 0
    private var size = 0
    private var count = 0
    private var notificationCount = 0
    private var integratedBadge = false
    private val badgePainter = OuterCountBadgeView(context)
    internal val drawsCounter: Boolean get() = integratedBadge && alpha > 0
    private val box = Rect()
    private val clip = Rect()
    private val origin = IntArray(2)
    private val at = IntArray(2)

    fun bind(entries: List<Entry>, outerCount: Int) {
        val nextCount = if (Prefs.floatingRecentAppIcons &&
            FloatingCardAppearance.showOuterCountBadge(outerCount)) outerCount else 0
        if (notificationCount != nextCount) {
            notificationCount = nextCount
            badgePainter.bind(nextCount)
            dirty = true
        }
        if (!Prefs.floatingRecentAppIcons) {
            if (glyphs.isNotEmpty()) dirty = true
            glyphs = emptyList()
            arriving.clear()
            widthTarget = 0
            membershipChanged = false
            surface = null
            surfaceKey = null
            refraction = null
            return
        }
        val cached = glyphs.associateBy { it.token }
        val next = ArrayList<Glyph>()
        val seen = HashSet<String>()
        for (e in entries.sortedByDescending { it.alertTime }) {
            if (e.pkg in seen || e.isSample) continue
            val icon = e.n.smallIcon ?: continue
            val token = e.appId + "|" + icon.toString()
            val glyph = cached[token] ?: runCatching {
                val d = icon.loadDrawable(context)?.mutate() ?: return@runCatching null
                d.setTint(FloatingGlass.text(Palette(context).text))
                Glyph(token, d)
            }.getOrNull() ?: continue
            seen += e.pkg
            next += glyph
            if (next.size == MAX_ICONS) break
        }
        if (glyphs.map { it.token } != next.map { it.token }) {
            if (glyphs.isEmpty() && next.isNotEmpty()) started = SystemClock.uptimeMillis()
            val now = SystemClock.uptimeMillis()
            val tokens = next.mapTo(HashSet()) { it.token }
            arriving.keys.retainAll(tokens)
            for (g in next) if (g.token !in cached) arriving[g.token] = now
            // Never retain removed or newly private icons for a fade-out.
            // Their space contracts smoothly instead.
            glyphs = next
            membershipChanged = true
            dirty = true
        }
        if (next.isEmpty()) {
            surface = null
            surfaceKey = null
            refraction = null
        } else updateSurface(surfaceOwner)
    }

    /** Same compact card radius policy, base material and optional outline.
     * Keep the drawable cached; no separate animation or touch surface. */
    private fun updateSurface(owner: View?) {
        val pal = Palette(context)
        val fg = FloatingGlass.text(pal.text)
        val colour = FloatingGlass.solidColour(pal.card)
        val shape = Prefs.floatingCardShape
        val glass = shape == 3 && !Prefs.floatingSamsungStyle
        val live = glass && FloatingGlass.liveEnabled()
        // Applying a full card's radius directly to a 28dp face clamps
        // every style to a semicircle. Scale the reference card's curvature
        // instead, so the miniature face retains visibly rounded corners.
        val radius = miniatureRadius(shape, context.dp(28).toFloat())
        val key = listOf(shape, Prefs.floatingSamsungStyle, Prefs.floatingSamsungOutline,
            fg, colour, pal.ripple, radius, glass, live,
            Prefs.floatingGlassIntensity, Prefs.floatingGlassTint, Prefs.floatingGlassColour,
            Prefs.floatingBackgroundColour, Prefs.floatingGlassOpacity,
            Prefs.floatingEnhancedGlass, Prefs.floatingLiveTint, Prefs.floatingLiveRim,
            Prefs.floatingRefraction, Prefs.floatingRefractionStrength, Prefs.floatingRefractionTint,
            Prefs.floatingRefractionBlur, Prefs.floatingRefractionRim, Prefs.floatingRefractionZoom,
            Prefs.floatingRefractionOffsetX, Prefs.floatingRefractionOffsetY, FloatingRefraction.revision,
            owner != null)
        if (surface != null && key == surfaceKey && surfaceOwner === owner) return
        surfaceKey = key
        surfaceOwner = owner
        surfaceRadius = radius
        // Use the same optional static-image lens as real cards. The only
        // image source remains the user's existing selected image.
        refraction = if (glass && !live && owner != null)
            FloatingRefraction.create(owner, radius, fg, pal.ripple) else null
        surface = when {
            live -> FloatingGlass.liveBackground(radius, fg, pal.ripple)
            glass -> refraction?.ripple(pal.ripple) ?: FloatingGlass.background(radius, fg, pal.ripple)
            else -> Ui.pressable(colour, radius, pal.ripple)
        }
        glyphs.forEach { it.drawable.setTint(fg) }
        dirty = true
    }

    /** Sample the actual drawn pill coordinates after layout. The strip follows
     * the media row and its transition alpha; no competing translation clock. */
    fun prepare(root: View, viewport: View?, rows: LinearLayout?): Boolean {
        val oldBox = Rect(box)
        val oldClip = Rect(clip)
        val oldAlpha = alpha
        val oldSize = size
        val oldCount = count
        val oldIntegrated = integratedBadge
        val now = SystemClock.uptimeMillis()
        val animate = android.animation.ValueAnimator.areAnimatorsEnabled()
        arriving.entries.removeAll { !animate || now - it.value >= MORPH_MS }
        var needsFrame = false
        integratedBadge = false
        box.setEmpty()
        clip.setEmpty()
        alpha = 0
        count = 0
        if (glyphs.isNotEmpty() && viewport != null && rows != null &&
            viewport.isShown && root.width > 0 && root.height > 0) {
            if (surfaceOwner !== root) updateSurface(root)
            root.getLocationOnScreen(screenOrigin)
            root.getLocationInWindow(origin)
            viewport.getLocationInWindow(at)
            val viewportLeft = at[0] - origin[0]
            val viewportTop = at[1] - origin[1]
            val viewportRight = viewportLeft + viewport.width
            val viewportBottom = viewportTop + viewport.height
            val left = (viewportLeft + rows.paddingLeft + context.dp(8)).coerceAtLeast(0)
            val gap = context.dp(6)
            val h = context.dp(28)
            var right = minOf(root.width, viewportRight - rows.paddingRight - context.dp(8))
            var top = viewportTop - gap - h
            var opacity = viewport.alpha * rows.alpha
            val media = (0 until rows.childCount).asSequence().map { rows.getChildAt(it) }
                .firstOrNull { it is FloatingActionPills || it is MediaPlayerView }
            val independent = (0 until rows.childCount).asSequence().map { rows.getChildAt(it) }
                .firstOrNull { it.tag == "pile:icons" }
            var room = true
            if (independent != null) {
                independent.getLocationInWindow(at)
                top = at[1] - origin[1]
                opacity *= independent.alpha
                room = independent.isShown && independent.height >= h
                clip.set(viewportLeft, viewportTop, viewportRight, viewportBottom)
            } else if (media != null) {
                val pill = when (media) {
                    is FloatingActionPills -> media.compactTouchBoundsInWindow()
                    is MediaPlayerView -> media.compactPillTouchBoundsInWindow()
                    else -> null
                }
                if (pill == null || !media.isShown) room = false
                else {
                    right = minOf(right, pill.left - origin[0] - gap)
                    top = alignedTop(pill.top - origin[1], pill.height(), h,
                        Prefs.floatingMediaBelow)
                    opacity *= media.alpha
                    clip.set(viewportLeft, viewportTop, viewportRight, viewportBottom)
                }
            } else {
                // Without a media row use only free space above the viewport.
                // Never add height or cover a real notification to fit the capsule.
                room = top >= 0
                clip.set(0, 0, root.width, viewportTop.coerceAtLeast(0))
            }
            if (room && right > left && !clip.isEmpty) {
                val pad = context.dp(6)
                val stepGap = context.dp(2)
                val badgeSize = context.dp(16)
                val reserve = if (notificationCount > 0) badgeSize + stepGap else 0
                val fit = fit(right - left - reserve, glyphs.size, pad, stepGap,
                    context.dp(16), context.dp(11))
                if (fit.first > 0) {
                    count = fit.first
                    size = fit.second
                    integratedBadge = notificationCount > 0
                    val w = pad * 2 + reserve + count * size + (count - 1) * stepGap
                    if (w != widthTarget) {
                        widthFrom = if (animate && membershipChanged && !oldBox.isEmpty)
                            oldBox.width().coerceAtMost(right - left) else w
                        widthTarget = w
                        widthStarted = now
                    }
                    val elapsed = now - widthStarted
                    val displayWidth = if (animate) morphWidth(widthFrom, widthTarget, elapsed)
                        .coerceAtMost(right - left) else w
                    box.set(left, top, left + displayWidth, top + h)
                    val fade = if (animate)
                        ((now - started) / 140f).coerceIn(0f, 1f) else 1f
                    needsFrame = animate && ((widthFrom != widthTarget && elapsed < MORPH_MS) ||
                        fade < 1f || arriving.isNotEmpty())
                    alpha = (255 * opacity.coerceIn(0f, 1f) * fade).toInt()
                    if (!Rect.intersects(box, clip)) alpha = 0
                    // Do not replace the old counter with a clipped one.
                    if (integratedBadge && !clip.contains(box)) {
                        integratedBadge = false
                        alpha = 0
                    }
                }
            }
        }
        val changed = dirty || box != oldBox || clip != oldClip || alpha != oldAlpha ||
            count != oldCount || size != oldSize || integratedBadge != oldIntegrated
        dirty = false
        membershipChanged = false
        if (box.isEmpty || alpha == 0 && !needsFrame) widthTarget = 0
        if (needsFrame && root.isShown) root.postInvalidateOnAnimation()
        return changed || needsFrame
    }

    fun draw(canvas: Canvas) {
        val bg = surface ?: return
        if (alpha <= 0 || box.isEmpty || count == 0) return
        val save = canvas.save()
        canvas.clipRect(clip)
        val layer = canvas.saveLayerAlpha(box.left.toFloat(), box.top.toFloat(),
            box.right.toFloat(), box.bottom.toFloat(), alpha)
        canvas.clipRect(box)
        // Draw material in the same local coordinates as a real card.
        // The shader's position is the actual miniature face screen origin.
        val face = canvas.save()
        canvas.translate(box.left.toFloat(), box.top.toFloat())
        bg.setBounds(0, 0, box.width(), box.height())
        refraction?.setRevealOrigin(screenOrigin[0] + box.left, screenOrigin[1] + box.top)
        bg.draw(canvas)
        canvas.restoreToCount(face)
        if (Prefs.floatingSamsungStyle && Prefs.floatingSamsungOutline) {
            samsungRim.draw(canvas, box.left.toFloat(), box.top.toFloat(),
                box.right.toFloat(), box.bottom.toFloat(), surfaceRadius)
        }
        var x = box.left + context.dp(6)
        if (integratedBadge) {
            val badgeSize = context.dp(16)
            val saveBadge = canvas.save()
            canvas.translate(x.toFloat(), (box.centerY() - badgeSize / 2).toFloat())
            // Reuse the original count rendering, with a smaller draw-only
            // bounds; this view is never attached to the actual row hierarchy.
            if (badgePainter.width != badgeSize || badgePainter.height != badgeSize) {
                val spec = View.MeasureSpec.makeMeasureSpec(badgeSize, View.MeasureSpec.EXACTLY)
                badgePainter.measure(spec, spec)
                badgePainter.layout(0, 0, badgeSize, badgeSize)
            }
            badgePainter.draw(canvas)
            canvas.restoreToCount(saveBadge)
            x += badgeSize + context.dp(2)
        }
        val y = box.centerY() - size / 2
        for (g in glyphs.take(count)) {
            g.drawable.setBounds(x, y, x + size, y + size)
            val since = arriving[g.token]
            val previousAlpha = g.drawable.alpha
            if (since != null) g.drawable.alpha = (previousAlpha *
                ((SystemClock.uptimeMillis() - since).toFloat() / MORPH_MS).coerceIn(0f, 1f)).toInt()
            g.drawable.draw(canvas)
            if (since != null) g.drawable.alpha = previousAlpha
            x += size + context.dp(2)
        }
        canvas.restoreToCount(layer)
        canvas.restoreToCount(save)
    }

    companion object {
        const val MAX_ICONS = 10
        private const val MORPH_MS = 180L

        // Match the edge nearest the notification cards on either side.
        internal fun alignedTop(mediaTop: Int, mediaHeight: Int, iconsHeight: Int,
            below: Boolean): Int = if (below) mediaTop else mediaTop + mediaHeight - iconsHeight

        internal fun miniatureRadius(shape: Int, height: Float): Float {
            val reference = FloatingCardAppearance.radius(shape, 22f, 30f, 36f, 300, 120, false)
            return (reference / 120f * height).coerceIn(0f, height / 2f)
        }

        internal fun representedKeys(rowKeys: Iterable<String>, runningKeys: Iterable<String>): Set<String> =
            (rowKeys + runningKeys).toSet()

        internal fun morphWidth(from: Int, to: Int, elapsed: Long): Int {
            val t = (elapsed.toFloat() / MORPH_MS).coerceIn(0f, 1f)
            val eased = t * t * (3f - 2f * t)
            return (from + (to - from) * eased).toInt()
        }
        /** Prefer all ten; reduce icon size before reducing count. */
        fun fit(width: Int, requested: Int, padding: Int, gap: Int,
            preferred: Int, minimum: Int): Pair<Int, Int> {
            for (n in requested.coerceIn(0, MAX_ICONS) downTo 1) {
                val s = minOf(preferred, (width - 2 * padding - (n - 1) * gap) / n)
                if (s >= minimum && s > 0) return n to s
            }
            return 0 to 0
        }
    }
}
