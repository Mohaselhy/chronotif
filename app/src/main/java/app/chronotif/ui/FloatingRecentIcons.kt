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
    private var dirty = false
    private var started = 0L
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
            surface = null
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
            // Never keep removed/hidden app icons around for a fade-out.
            glyphs = next
            dirty = true
        }
        if (next.isEmpty()) surface = null
        else if (surface == null) surface = FloatingActionPills.surface(context)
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
        integratedBadge = false
        box.setEmpty()
        clip.setEmpty()
        alpha = 0
        count = 0
        if (glyphs.isNotEmpty() && viewport != null && rows != null &&
            viewport.isShown && root.width > 0 && root.height > 0) {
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
            var room = true
            if (media != null) {
                val pill = when (media) {
                    is FloatingActionPills -> media.compactTouchBoundsInWindow()
                    is MediaPlayerView -> media.compactPillTouchBoundsInWindow()
                    else -> null
                }
                if (pill == null || !media.isShown) room = false
                else {
                    right = minOf(right, pill.left - origin[0] - gap)
                    top = (pill.top + pill.bottom) / 2 - origin[1] - h / 2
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
                    box.set(left, top, left + w, top + h)
                    val fade = if (android.animation.ValueAnimator.areAnimatorsEnabled())
                        ((SystemClock.uptimeMillis() - started) / 140f).coerceIn(0f, 1f) else 1f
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
        return changed
    }

    fun draw(canvas: Canvas) {
        val bg = surface ?: return
        if (alpha <= 0 || box.isEmpty || count == 0) return
        val save = canvas.save()
        canvas.clipRect(clip)
        val layer = canvas.saveLayerAlpha(box.left.toFloat(), box.top.toFloat(),
            box.right.toFloat(), box.bottom.toFloat(), alpha)
        bg.bounds = box
        bg.draw(canvas)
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
            g.drawable.draw(canvas)
            x += size + context.dp(2)
        }
        canvas.restoreToCount(layer)
        canvas.restoreToCount(save)
    }

    companion object {
        const val MAX_ICONS = 10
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
