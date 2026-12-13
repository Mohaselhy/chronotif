// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.widget.ScrollView
import kotlin.math.abs

/**
 * Finger-driven disclosure of a single live inner group. The actual group rows
 * are reconciled once on claim. Every MOVE subsequently changes only their
 * drawing transforms, never the notification window's measured height.
 */
internal class FloatingInnerGroupDrag(
    private val viewport: ScrollView,
    private val open: (String, Boolean) -> Boolean,
    private val groupRows: (String) -> List<View>,
    private val finish: (String, Boolean) -> Unit
) {
    private data class Original(val top: Float, val alpha: Float, val z: Float)
    private data class MotionRow(val baselineAlpha: Float, val baselineZ: Float)
    private class Drag(val id: String, val anchor: Float, val old: Map<View, Original>,
        val closing: Boolean) {
        val touched = LinkedHashMap<View, MotionRow>()
        var distance = 0f
        var fraction = 0f
        var extent = 0f
        var settling = false
        var animator: ValueAnimator? = null
        var drawn = false
        var commit = false
    }
    private var drag: Drag? = null
    private var observer: ViewTreeObserver? = null
    private val location = IntArray(2)
    val active get() = drag != null
    val settling get() = drag?.settling == true
    val distance get() = drag?.distance ?: 0f

    private fun top(view: View): Float {
        view.getLocationOnScreen(location)
        return location[1].toFloat()
    }

    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        val d = drag
        if (d != null) {
            val group = groupRows(d.id)
            if (group.isEmpty()) {
                // Content may disappear or change privacy while the gesture
                // is active. Never retain a stale notification snapshot.
                complete(d, false)
            } else {
                apply(d, group)
                d.drawn = true
            }
        }
        true
    }

    fun start(id: String, anchor: CardView, closing: Boolean = false): Boolean {
        if (active || !viewport.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) return false
        val rows = viewport.getChildAt(0) as? FloatingPileRows ?: return false
        val old = (0 until rows.childCount).map { rows.getChildAt(it) }
            .filter { it.isShown && it.height > 0 }
            .associateWith { Original(top(it), it.alpha, it.translationZ) }
        val d = Drag(id, top(anchor), old, closing)
        drag = d
        observer = viewport.viewTreeObserver.also { it.addOnPreDrawListener(preDraw) }
        if (!open(id, closing)) {
            detach()
            return false
        }
        viewport.invalidate()
        return true
    }

    fun update(distance: Float) {
        val d = drag ?: return
        if (d.settling) return
        d.distance = distance.coerceAtLeast(0f)
        viewport.invalidate()
    }

    private fun apply(d: Drag, group: List<View>) {
        val rows = viewport.getChildAt(0) as? FloatingPileRows ?: return
        val front = group.firstOrNull { it is CardView || it is StackView }
        val groupSet = group.toHashSet()
        val positions = (0 until rows.childCount).map { rows.getChildAt(it) }
        // Capture the natural positions with the previous transform removed.
        // Use the largest visible travel as the finger distance needed for
        // complete disclosure, bounded for very long groups.
        if (!d.drawn) {
            val travel = group.filter { it.height > 0 }.maxOfOrNull {
                abs(top(it) - it.translationY - d.anchor)
            } ?: 0f
            d.extent = travel.coerceIn(viewport.dp(72).toFloat(), viewport.dp(220).toFloat())
        }
        if (!d.settling) d.fraction = FloatingInnerGroupTiming.progress(d.distance, d.extent)
        if (d.closing) {
            applyClosing(d, group, front)
            return
        }
        val p = d.fraction.coerceIn(0f, 1f)
        var member = 0
        for (child in positions) {
            // The media capsule/window must not be translated or faded by
            // group gestures. Its playback and independent geometry stay live.
            if (child is MediaPlayerView || !child.isShown || child.height <= 0) continue
            val prior = d.old[child]
            val isMember = child in groupSet
            if (!isMember && prior == null) continue
            val natural = top(child) - child.translationY
            val face = child === front
            val header = isMember && child.tag == "sh:${d.id}"
            val start = when {
                isMember && header -> d.anchor - child.height
                isMember -> d.anchor + viewport.dp((member++).coerceAtMost(2) * 2)
                else -> prior!!.top
            }
            val state = d.touched.getOrPut(child) {
                MotionRow(prior?.alpha ?: child.alpha, prior?.z ?: child.translationZ)
            }
            val offset = (start - natural).coerceIn(-viewport.height.toFloat(), viewport.height.toFloat())
            child.translationY = offset * (1f - p)
            child.alpha = if (isMember && !face) state.baselineAlpha * p else state.baselineAlpha
            child.translationZ = if (face && p < .99f) state.baselineZ + viewport.dp(2) else state.baselineZ
        }
    }

    /** Keep the original group layout while the live rows converge into the
     * compact face. The front travels downward with the pull, secondary cards
     * slide behind it, and unrelated rows are not transformed. */
    private fun applyClosing(d: Drag, group: List<View>, front: View?) {
        val face = front ?: return
        val p = d.fraction.coerceIn(0f, 1f)
        val viewportBottom = top(viewport) + viewport.height
        val naturalFront = top(face) - face.translationY
        val groupBottom = group.filter { it.height > 0 }.maxOfOrNull {
            top(it) - it.translationY + it.height
        } ?: (naturalFront + face.height)
        val landing = FloatingInnerGroupTiming.closeLanding(naturalFront, face.height.toFloat(),
            groupBottom, viewportBottom)
        var member = 0
        for (child in group) {
            if (!child.isShown || child.height <= 0) continue
            val prior = d.old[child]
            val state = d.touched.getOrPut(child) {
                MotionRow(prior?.alpha ?: child.alpha, prior?.z ?: child.translationZ)
            }
            val natural = top(child) - child.translationY
            val isFront = child === face
            val header = child.tag == "sh:${d.id}"
            val target = if (header) landing - child.height
                else landing + viewport.dp((member++).coerceAtMost(2) * 2)
            child.translationY = (target - natural).coerceIn(-viewport.height.toFloat(),
                viewport.height.toFloat()) * p
            child.alpha = if (isFront) state.baselineAlpha else state.baselineAlpha * (1f - p)
            child.translationZ = if (isFront && p > .01f)
                state.baselineZ + viewport.dp(2) else state.baselineZ
        }
    }

    fun release(commit: Boolean) {
        val d = drag ?: return
        if (d.settling) return
        d.settling = true
        d.commit = commit
        d.fraction = if (d.drawn) d.fraction else FloatingInnerGroupTiming.progress(d.distance, viewport.dp(100).toFloat())
        val target = if (commit) 1f else 0f
        if (!ValueAnimator.areAnimatorsEnabled() || !viewport.isAttachedToWindow) {
            complete(d, commit)
            return
        }
        val a = ValueAnimator.ofFloat(d.fraction, target)
        d.animator = a
        a.duration = Motion.ms((200f * abs(target - d.fraction)).toLong().coerceAtLeast(85L))
        a.interpolator = DecelerateInterpolator(1.5f)
        a.addUpdateListener {
            if (drag === d) {
                d.fraction = it.animatedValue as Float
                viewport.invalidate()
            }
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (drag === d) complete(d, commit)
            }
        })
        a.start()
    }

    private fun clear(d: Drag) {
        drag = null
        observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(preDraw)
        observer = null
        d.animator?.cancel()
        for ((child, state) in d.touched) {
            child.translationY = 0f
            child.alpha = state.baselineAlpha
            child.translationZ = state.baselineZ
        }
        viewport.invalidate()
    }

    private fun complete(d: Drag, commit: Boolean) {
        if (drag !== d) return
        clear(d)
        finish(d.id, commit)
    }

    /** The owner tears down its list together with the viewport. */
    fun detach() {
        drag?.let(::clear)
    }
}

internal object FloatingInnerGroupTiming {
    // At the main collapse edge, a downward pull still belongs to the outer
    // pile. An upward pull opens the individual closed group.
    fun direction(dy: Float, dx: Float, slop: Float, mainEdge: Boolean): Int {
        if (abs(dy) < slop || abs(dy) <= abs(dx) * 1.5f) return 0
        if (dy > 0f && mainEdge) return 0
        return if (dy > 0f) 1 else -1
    }

    fun progress(distance: Float, extent: Float): Float =
        (distance / extent.coerceAtLeast(1f)).coerceIn(0f, 1f)

    fun keepOpen(closing: Boolean, commit: Boolean): Boolean =
        if (closing) !commit else commit

    fun closeLanding(front: Float, faceHeight: Float, groupBottom: Float, viewportBottom: Float): Float =
        (minOf(groupBottom, viewportBottom) - faceHeight).coerceAtLeast(front)

    fun commit(distance: Float, velocity: Float, threshold: Float,
        flickDistance: Float, flickVelocity: Float): Boolean =
        distance >= threshold || distance >= flickDistance && velocity >= flickVelocity
}
