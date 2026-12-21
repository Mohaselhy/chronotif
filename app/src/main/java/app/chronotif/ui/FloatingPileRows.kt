// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.widget.LinearLayout
import android.view.View
import android.graphics.Rect
import android.graphics.Typeface
import android.util.TypedValue

/** Bottom-anchor handoff for removal. No animation ever fills a gap from below. */
internal object FloatingRemovalAnchor {
    data class Handoff(val topReserve: Int, val scroll: Int)

    fun canReleaseFittingInnerReserve(natural: Int, viewport: Int, canScrollForward: Boolean): Boolean =
        natural > 0 && viewport > 0 && natural <= viewport && !canScrollForward

    // With a fixed window and no surviving row pins, a valid final layout
    // is drawable immediately. Ordinary dismissal retains its stability wait.
    fun innerHandoffReady(inner: Boolean, hasPins: Boolean, layoutReady: Boolean,
        scrollMatches: Boolean, bottomMatches: Boolean): Boolean =
        inner && !hasPins && layoutReady && scrollMatches && bottomMatches

    // getLocationOnScreen includes the view's current translation.
    fun pinOffset(targetTop: Int, visualTop: Int, translation: Float): Float =
        translation + (targetTop - visualTop)

    /** During a large group clear, the held extent can become mostly empty
     * top reserve. Advance only as much as needed to keep real rows in view.
     * If the remaining natural list fits, align it to the safe bottom. */
    fun groupClearScroll(held: Int, natural: Int, viewport: Int, originalScroll: Int): Int {
        val range = (held - viewport).coerceAtLeast(0)
        val reserve = (held - natural).coerceAtLeast(0)
        return maxOf(originalScroll, minOf(reserve, range)).coerceIn(0, range)
    }

    // A settled reserve must not consume the only visible portion of a
    // real list that fits inside the existing safe viewport.
    fun strandedReserve(held: Int, natural: Int, viewport: Int, scroll: Int): Boolean =
        natural > 0 && viewport > 0 && natural <= viewport &&
            held > natural && scroll < (held - viewport).coerceAtLeast(0)

    fun handoff(oldHeight: Int, naturalHeight: Int, viewportHeight: Int, oldScroll: Int): Handoff {
        val shrink = (oldHeight - naturalHeight).coerceAtLeast(0)
        // A fitting list, or a list shrinking below the viewport while already
        // at its bottom, can wrap to the new size without changing the anchor.
        if (oldHeight <= viewportHeight ||
            (naturalHeight <= viewportHeight && oldHeight - oldScroll <= viewportHeight + 1))
            return Handoff(0, 0)
        // A long list keeps its current lower rows stationary. When the
        // scroll range cannot absorb the shrink, keep an empty top reserve
        // until ordinary scrolling consumes it or the pile is folded.
        return Handoff((shrink - oldScroll).coerceAtLeast(0),
            (oldScroll - shrink).coerceAtLeast(0))
    }
}

/** The folded preview gets real space on the existing horizontal clock. */
internal object FloatingCompactPeel {
    fun growth(outgoing: Int, incoming: Int, translation: Float, width: Int): Int {
        if (outgoing <= 0 || incoming <= 0 || width <= 0 || !translation.isFinite()) return 0
        val p = (kotlin.math.abs(translation) / width * 3f).coerceIn(0f, 1f)
        return kotlin.math.round((incoming - outgoing).coerceAtLeast(0) * p).toInt()
    }

    // A shorter incoming card cannot clip the still-visible outgoing face.
    // Contract only after the authoritative row swap, keeping its bottom fixed.
    fun handoff(oldExtent: Int, naturalExtent: Int, fraction: Float): Int {
        if (oldExtent <= 0 || naturalExtent <= 0) return 0
        return kotlin.math.round((oldExtent - naturalExtent).coerceAtLeast(0) *
            (1f - fraction.coerceIn(0f, 1f))).toInt()
    }
}

/** Floating list container. Removal is anchored at its bottom, not its top. */
internal class FloatingPileRows(context: Context) : LinearLayout(context) {
    internal val recentIcons = FloatingRecentIcons(context)
    // Only an explicit individual open asks the viewport to maintain visibility.
    var onIndividualTapOpening: ((CardView) -> Unit)? = null
    private var compactFront: String? = null
    private var compactCount = 0
    private val compactPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val compactPalette = Palette(context)
    private var compactExtension = 0
    private var compactPaddingExtension = 0
    private val compactRear = FloatingRearCards(context)
    // Detached, noninteractive next face. It never contributes to the list's
    // measured size, touch region, accessibility tree, or dismissal callbacks.
    private var compactReveal: CardView? = null
    private var compactRevealCount = 0
    private val compactRevealBounds = RectF()
    private val compactRevealStrip = RectF()
    private val compactRevealMask = Path()
    private val compactMovingOutline = Path()
    private val compactRevealTrailingBounds = RectF()
    private val compactRevealCenter = FloatArray(2)
    private val compactRevealLocation = IntArray(2)

    private var compactNextId: String? = null
    private var compactSwipeExtra = 0
    private var compactLayoutExtra = 0
    private var compactHandoffHeight = 0
    private var compactHandoffFraction = 1f
    private var compactHandoffClock: android.animation.ValueAnimator? = null

    // Reserve real vertical space above the front without resizing its face.
    // The outer surface and bottom edge remain fixed.
    internal val compactPeelRoom: Int get() = maxOf(compactSwipeExtra, compactLayoutExtra)

    private fun compactRow(): View? = (0 until childCount).asSequence().map { getChildAt(it) }
        .firstOrNull { it.tag == compactFront && it.isShown }

    fun setCompactReveal(next: CardView?, count: Int, nextId: String? = null) {
        compactReveal = next
        compactRevealCount = count
        compactNextId = nextId
        layoutCompactReveal()
        onCompactSwipeFrame()
    }

    internal fun onCompactSwipeFrame() {
        val front = compactRow()?.let(::compactFace)
        val next = compactReveal
        val extra = if (front != null && next != null && front.swipe.inMotion &&
            app.chronotif.Prefs.swipeToClear && front.width > 0 && next.width == front.width &&
            next.height > 0) {
            val nextExtension = context.dp(FloatingCardAppearance.pilePeekHeight(
                compactRevealCount, app.chronotif.Prefs.floatingSamsungStyle))
            FloatingCompactPeel.growth(front.height + compactExtension,
                next.height + nextExtension, front.translationX, front.width)
        } else 0
        if (extra != compactSwipeExtra) {
            compactSwipeExtra = extra
            requestLayout()
        }
        invalidate()
    }

    private fun clearCompactHandoff() {
        val clock = compactHandoffClock
        compactHandoffClock = null
        clock?.cancel()
        compactHandoffHeight = 0
        compactHandoffFraction = 1f
    }

    private fun startCompactHandoff() {
        if (compactHandoffHeight <= 0 || compactHandoffClock != null) return
        if (compactLayoutExtra <= 0 || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            clearCompactHandoff()
            if (compactLayoutExtra > 0) requestLayout()
            return
        }
        val a = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.ms(180L)
            interpolator = android.view.animation.DecelerateInterpolator(1.5f)
        }
        compactHandoffClock = a
        a.addUpdateListener {
            if (compactHandoffClock === a) {
                compactHandoffFraction = it.animatedValue as Float
                requestLayout()
            }
        }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (compactHandoffClock !== a) return
                clearCompactHandoff()
                requestLayout()
            }
        })
        a.start()
    }

    private fun compactFace(row: View?): CardView? = when (row) {
        is CardView -> row
        is StackView -> row.card
        else -> null
    }

    private fun layoutCompactReveal() {
        val next = compactReveal ?: return
        val row = (0 until childCount).asSequence().map { getChildAt(it) }
            .firstOrNull { it.tag == compactFront }
        val w = compactFace(row)?.width?.takeIf { it > 0 }
            ?: (width - paddingLeft - paddingRight).coerceAtLeast(0)
        if (w <= 0) return
        if (next.width != w || next.isLayoutRequested || next.height <= 0) {
            next.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            next.layout(0, 0, next.measuredWidth, next.measuredHeight)
        }
    }

    // Reveal the stationary face along the moving card's actual rounded
    // silhouette, not its axis-aligned bounding-box edge. Keep the old
    // rectangular strip only for the decorative extension below the face.
    private fun prepareCompactRevealMask(row: View, card: CardView): Boolean {
        val next = compactReveal ?: return false
        val dx = card.translationX
        if (!app.chronotif.Prefs.swipeToClear || !card.swipe.inMotion || dx == 0f ||
            next.width != card.width || next.height <= 0) return false
        val x = row.left.toFloat() + if (row === card) 0f else card.left + row.translationX
        val y = row.top.toFloat() + if (row === card) 0f else card.top + row.translationY
        compactRevealBounds.set(0f, 0f, card.width.toFloat(), card.height.toFloat())
        card.matrix.mapRect(compactRevealBounds)
        val edge = if (dx > 0) compactRevealBounds.left else compactRevealBounds.right
        val span = FloatingCardAppearance.compactRevealSpan(card.width.toFloat(), dx, edge)
        val w = card.width.toFloat()
        val h = card.height.toFloat()
        val radius = card.pileRadius.coerceIn(0f, minOf(w, h) / 2f)
        // Transform exactly as the live view is drawn, including swipe tilt.
        compactMovingOutline.rewind()
        compactMovingOutline.addRoundRect(0f, 0f, w, h, radius, radius, Path.Direction.CW)
        compactMovingOutline.transform(card.matrix)
        compactMovingOutline.offset(x, y)

        // Only the trailing side can reveal the next face. The midpoint
        // lies inside the moving pill, so it cannot cut its visible edge.
        // Subtract the full outline to leave the naturally curved boundary
        // along both corners. Never draw next-card ink under the front.
        compactRevealCenter[0] = w / 2f
        compactRevealCenter[1] = h / 2f
        card.matrix.mapPoints(compactRevealCenter)
        val split = (x + compactRevealCenter[0]).coerceIn(x, x + w)
        val nextExtension = context.dp(FloatingCardAppearance.pilePeekHeight(
            compactRevealCount, app.chronotif.Prefs.floatingSamsungStyle))
        val nextBottom = y + h + compactExtension - nextExtension
        val nextTop = nextBottom - next.height
        // The trailing-side mask follows the real additional layout room,
        // rather than permanently clipping the taller incoming card at y.
        val revealTop = minOf(y, maxOf(nextTop, y - compactLayoutExtra))
        compactRevealTrailingBounds.set(
            if (dx > 0f) x else split, revealTop,
            if (dx > 0f) split else x + w, maxOf(y + h, nextBottom))
        compactRevealMask.rewind()
        if (!compactRevealTrailingBounds.isEmpty) {
            compactRevealMask.addRect(compactRevealTrailingBounds, Path.Direction.CW)
            if (!compactRevealMask.op(compactMovingOutline, Path.Op.DIFFERENCE)) {
                compactRevealMask.rewind()
                return false
            }
        }

        // The tiny rear lip is not a card face. Reveal it on its original
        // horizontal clock, without adding a second visible notification.
        if (span.second > span.first && compactExtension > 0) {
            compactRevealStrip.set(x + span.first, y + h, x + span.second,
                y + h + compactExtension)
            compactRevealMask.addRect(compactRevealStrip, Path.Direction.CW)
        }
        return !compactRevealMask.isEmpty
    }

    private fun drawCompactReveal(canvas: Canvas, row: View, card: CardView) {
        val next = compactReveal ?: return
        val x = row.left.toFloat() + if (row === card) 0f else card.left + row.translationX
        val y = row.top.toFloat() + if (row === card) 0f else card.top + row.translationY
        val nextExtension = context.dp(FloatingCardAppearance.pilePeekHeight(
            compactRevealCount, app.chronotif.Prefs.floatingSamsungStyle))
        // Both faces share the existing bottom anchor, including the final
        // rear-extension size. Keep the real media and viewport untouched.
        val bottom = y + card.height + compactExtension - nextExtension
        val top = bottom - next.height
        val saved = canvas.save()
        canvas.clipPath(compactRevealMask)
        canvas.translate(x, top)
        getLocationOnScreen(compactRevealLocation)
        next.drawCompactReveal(canvas,
            compactRevealLocation[0] + kotlin.math.round(x).toInt(),
            compactRevealLocation[1] + kotlin.math.round(top).toInt())
        compactRear.draw(canvas, next, 0f, 0f, (next.height + nextExtension).toFloat(),
            FloatingCardAppearance.pileLayers(compactRevealCount))
        canvas.restoreToCount(saved)
    }
    // Media height morphs use a separate pin set. Never share or interfere
    // with the existing notification removal/stack reflow machinery.
    private data class MediaPin(val tag: Any?, val screenTop: Int, val baseline: Float)
    private val mediaPins = LinkedHashMap<View, MediaPin>()
    private var mediaPinOwner: MediaPlayerView? = null
    private var mediaPinObserver: android.view.ViewTreeObserver? = null
    private var mediaPinTail = 0
    private var mediaPinStable = 0
    private var mediaAtomicShrink = false
    private var mediaSavedBottom = 0
    private var mediaLastViewportHeight = -1
    private val mediaLocation = IntArray(2)
    private val mediaPinDraw = android.view.ViewTreeObserver.OnPreDrawListener {
        val owner = mediaPinOwner
        if (owner == null || owner.parent !== this || removalReflowHeld || atomicRemovalPending) {
            clearMediaPins()
            true
        } else {
            val viewport = parent as? android.widget.ScrollView
            var settled = true
            for ((child, pin) in mediaPins.toMap()) {
                if (child.parent !== this || child.tag != pin.tag || !child.isShown) {
                    if (child.parent === this) child.translationY = pin.baseline
                    mediaPins.remove(child)
                    continue
                }
                child.getLocationOnScreen(mediaLocation)
                val next = FloatingRemovalAnchor.pinOffset(pin.screenTop, mediaLocation[1], child.translationY)
                if (kotlin.math.abs(next - pin.baseline) > 1f) settled = false
                if (child.translationY != next) child.translationY = next
            }
            if (mediaAtomicShrink && viewport != null) {
                // The window manager can report the new measured height before
                // applying its bottom gravity to the actual surface. Do not
                // submit that intermediate frame, even with translated rows.
                viewport.getLocationOnScreen(mediaLocation)
                val atBottom = kotlin.math.abs(mediaLocation[1] + viewport.height - mediaSavedBottom) <= 1
                val ready = atBottom && settled && !isLayoutRequested &&
                    !viewport.isLayoutRequested && viewport.height == mediaLastViewportHeight
                mediaLastViewportHeight = viewport.height
                mediaPinStable = if (ready) mediaPinStable + 1 else 0
                mediaPinTail++
                if (mediaPinStable >= 2 || mediaPinTail >= 12) {
                    clearMediaPins()
                    true
                } else {
                    viewport.postInvalidateOnAnimation()
                    false
                }
            } else {
                if (owner.mediaHeightChanging) {
                    mediaPinTail = 0
                    mediaPinStable = 0
                } else {
                    mediaPinTail++
                    mediaPinStable = if (settled && !isLayoutRequested) mediaPinStable + 1 else 0
                    if (mediaPinStable >= 2 || mediaPinTail >= 10) clearMediaPins()
                    else postInvalidateOnAnimation()
                }
                true
            }
        }
    }

    internal fun beginMediaReflow(owner: MediaPlayerView, atomicShrink: Boolean = false) {
        if (!isAttachedToWindow || removalReflowHeld || atomicRemovalPending || owner.parent !== this) return
        val viewport = parent as? android.widget.ScrollView ?: return
        // A folded pile can be bottom-aligned with a nonzero scrollY when
        // its compact cap clips the top. Only skip a list that is not at bottom.
        if (viewport.canScrollVertically(1)) return
        // Preserve the original anchor if an earlier media-only transition
        // still owns the pins. Never recapture an intermediate translation.
        if (mediaPinOwner === owner && mediaPins.isNotEmpty()) {
            if (atomicShrink) {
                mediaAtomicShrink = true
                mediaPinTail = 0
                mediaPinStable = 0
                mediaLastViewportHeight = -1
            }
            return
        }
        clearMediaPins()
        viewport.getLocationOnScreen(mediaLocation)
        mediaSavedBottom = mediaLocation[1] + viewport.height
        val index = indexOfChild(owner)
        if (index < 0) return
        for (i in index + 1 until childCount) {
            val child = getChildAt(i)
            if (!child.isShown || child.height <= 0) continue
            child.getLocationOnScreen(mediaLocation)
            mediaPins[child] = MediaPin(child.tag, mediaLocation[1], child.translationY)
        }
        if (mediaPins.isEmpty()) return
        mediaPinOwner = owner
        mediaPinTail = 0
        mediaPinStable = 0
        mediaAtomicShrink = atomicShrink
        mediaLastViewportHeight = -1
        mediaPinObserver = viewTreeObserver.also { it.addOnPreDrawListener(mediaPinDraw) }
    }

    private fun clearMediaPins() {
        mediaPinObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(mediaPinDraw)
        mediaPinObserver = null
        mediaPinOwner = null
        mediaAtomicShrink = false
        mediaLastViewportHeight = -1
        for ((child, pin) in mediaPins) {
            if (child.parent === this && child.tag == pin.tag) child.translationY = pin.baseline
        }
        mediaPins.clear()
    }

    fun setCompactStack(front: String?, count: Int, trailingPill: Boolean = false) {
        val changed = compactFront != front || compactCount != count
        if (compactFront != front || front == null) {
            val outgoing = compactRow()?.let(::compactFace)
            val handoff = front != null && front == compactNextId &&
                outgoing?.swipe?.dismissing == true && height > 0
            val oldExtent = height
            clearCompactHandoff()
            if (handoff) {
                compactHandoffHeight = oldExtent
                compactHandoffFraction = 0f
            }
            if (compactSwipeExtra != 0 || compactLayoutExtra != 0 || handoff) requestLayout()
            compactSwipeExtra = 0
            compactReveal = null
            compactRevealCount = 0
            compactNextId = null
        }
        compactFront = front
        compactCount = count
        val extension = if (front != null && count > 1)
            context.dp(FloatingCardAppearance.pilePeekHeight(count, app.chronotif.Prefs.floatingSamsungStyle)) else 0
        val paddingExtension = if (trailingPill) 0 else extension
        if (extension != compactExtension || paddingExtension != compactPaddingExtension) {
            val base = paddingBottom - compactPaddingExtension
            compactExtension = extension
            compactPaddingExtension = paddingExtension
            setPadding(paddingLeft, paddingTop, paddingRight, base + paddingExtension)
            requestLayout()
        }
        if (changed || front != null) invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val front = compactFront
        if (front != null && compactCount > 1) {
            val row = (0 until childCount).asSequence().map { getChildAt(it) }
                .firstOrNull { it.tag == front && it.isShown }
            val card = when (row) {
                is CardView -> row
                is StackView -> row.card
                else -> null
            }
            if (row != null && card != null && card.width > 0 && card.pileRadius > 0f) {
                // Draw in the same local coordinate system as the live face.
                // StackView's nested card owns the dismissal translation, tilt
                // and alpha; a standalone CardView owns the row transform itself.
                val peeling = prepareCompactRevealMask(row, card)
                val saved = canvas.save()
                // The old rear art must not bleed through the exposed glass face.
                if (peeling) canvas.clipOutPath(compactRevealMask)
                canvas.translate(row.left.toFloat(), row.top.toFloat())
                if (!peeling || row !== card) canvas.concat(row.matrix)
                if (row !== card) {
                    canvas.translate(card.left.toFloat(), card.top.toFloat())
                    if (!peeling) canvas.concat(card.matrix)
                }
                compactRear.draw(canvas, card, 0f, 0f,
                    (card.height + compactExtension).toFloat(),
                    FloatingCardAppearance.pileLayers(compactCount),
                    motionAlpha = if (peeling) 1f else if (row === card) card.alpha else row.alpha * card.alpha)
                canvas.restoreToCount(saved)
                if (peeling) drawCompactReveal(canvas, row, card)
            }
        }
        super.dispatchDraw(canvas)
    }

    private var heldHeight = 0
    private var naturalHeight = 0
    // Inner-group closing uses the natural content extent, not persistent
    // empty tail space. Predict the correction from bottom gravity and any
    // existing dismissal reserve while the live rows follow the finger.
    internal fun groupCloseBottomCorrection(shrink: Float): Float {
        val viewport = parent as? android.widget.ScrollView ?: return 0f
        return FloatingInnerGroupTiming.closeBottomCorrection(shrink, height,
            viewport.height, viewport.scrollY, reserveExtent)
    }
    // Keep the inner-close hold separate in purpose from a dismissal hold.
    // Once its bottom-aligned short list is settled, the fixed outer surface
    // no longer needs the old artificial extent for ordinary scrolling.
    private var innerCloseReserve = false
    private var topReserve = 0
    private var reserveExtent = 0
    private var savedBottom = 0
    private var savedScroll = 0
    private var groupClearReflow = false
    private var groupClearOriginalScroll = 0
    private var groupClearRebased = false
    private val location = IntArray(2)
    private var guard: android.view.ViewTreeObserver.OnPreDrawListener? = null
    private var guardObserver: android.view.ViewTreeObserver? = null
    val removalReflowHeld: Boolean get() = heldHeight > 0
    val atomicRemovalPending: Boolean get() = guard != null
    val hasSettledReserve: Boolean get() = topReserve > 0 && heldHeight == 0 &&
        guard == null && lowerPins.isEmpty() && mediaPinOwner == null

    // Called only at an idle, fully laid-out pre-draw. Drop the artificial
    // extent and remeasure the real content at the same safe window bottom.
    // This also covers a media-only list, with no CardView to trigger fitting.
    fun recoverStrandedReserve(): Boolean {
        val viewport = parent as? android.widget.ScrollView ?: return false
        if (!hasSettledReserve || !FloatingRemovalAnchor.strandedReserve(
                height, naturalHeight, viewport.height, viewport.scrollY)) return false
        viewport.getLocationOnScreen(location)
        val bottom = location[1] + viewport.height
        topReserve = 0
        reserveExtent = 0
        innerCloseReserve = false
        settleWindow(viewport, bottom, 0, innerHandoff = true)
        return true
    }
    private data class RowPin(val tag: Any?, val screenTop: Int, val baseline: Float)
    private val lowerPins = LinkedHashMap<View, RowPin>()
    private var pinObserver: android.view.ViewTreeObserver? = null
    private val pinDraw = android.view.ViewTreeObserver.OnPreDrawListener {
        if (heldHeight > 0) {
            (parent as? android.widget.ScrollView)?.let { viewport ->
                if (groupClearReflow) {
                    val target = FloatingRemovalAnchor.groupClearScroll(
                        height, naturalHeight, viewport.height, groupClearOriginalScroll)
                    if (target > groupClearOriginalScroll || groupClearRebased) {
                        // A screen-space pin from the old scroll offset would
                        // undo the correction and keep survivors off-screen.
                        if (!groupClearRebased) {
                            for ((child, pin) in lowerPins) {
                                if (child.parent === this && child.tag == pin.tag)
                                    child.translationY = pin.baseline
                            }
                            lowerPins.clear()
                        }
                        groupClearRebased = true
                        savedScroll = target
                    }
                }
                if (viewport.scrollY != savedScroll) viewport.scrollTo(0, savedScroll)
            }
        }
        applyLowerPins()
        true
    }

    // The card identity, not the current list index, owns the anchor.
    private fun pinLowerRows(below: List<View>) {
        val keep = below.toHashSet()
        for ((child, pin) in lowerPins.toMap()) {
            if (child !in keep || child.parent !== this || child.tag != pin.tag) {
                if (child.parent === this && child.tag == pin.tag) child.translationY = pin.baseline
                lowerPins.remove(child)
            }
        }
        for (child in below) {
            if (child.parent !== this || !child.isShown || child.height <= 0 || child in lowerPins) continue
            child.getLocationOnScreen(location)
            lowerPins[child] = RowPin(child.tag, location[1], child.translationY)
        }
        if (pinObserver == null) {
            pinObserver = viewTreeObserver.also { it.addOnPreDrawListener(pinDraw) }
        }
    }

    private fun applyLowerPins() {
        for ((child, pin) in lowerPins.toMap()) {
            if (child.parent !== this || child.tag != pin.tag) {
                lowerPins.remove(child)
                continue
            }
            child.getLocationOnScreen(location)
            child.translationY = FloatingRemovalAnchor.pinOffset(
                pin.screenTop, location[1], child.translationY)
        }
    }

    private fun lowerPinsSettled(): Boolean = lowerPins.all { (child, pin) ->
        child.parent !== this || child.tag != pin.tag ||
            kotlin.math.abs(child.translationY - pin.baseline) <= 1f
    }

    private fun clearLowerPins() {
        pinObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(pinDraw)
        pinObserver = null
        for ((child, pin) in lowerPins) {
            if (child.parent === this && child.tag == pin.tag) child.translationY = pin.baseline
        }
        lowerPins.clear()
    }

    fun beginRemovalReflow(below: List<View>, groupClear: Boolean = false) {
        clearMediaPins()
        if (heldHeight > 0) {
            if (groupClear && !groupClearReflow) {
                groupClearReflow = true
                groupClearOriginalScroll = savedScroll
            }
            if (!groupClearRebased) pinLowerRows(below)
            return
        }
        val viewport = parent as? android.widget.ScrollView ?: return
        if (height <= 0 || viewport.height <= 0) return
        clearGuard()
        viewport.getLocationOnScreen(location)
        savedBottom = location[1] + viewport.height
        savedScroll = viewport.scrollY
        groupClearReflow = groupClear
        groupClearOriginalScroll = savedScroll
        groupClearRebased = false
        innerCloseReserve = false
        heldHeight = height
        pinLowerRows(below)
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val baseHeight = measuredHeight
        // Keep this compact-only gap separate from the expanded-list reflow
        // reserve: only rows above the front move as the next face appears.
        compactLayoutExtra = if (compactFront != null && heldHeight == 0 && reserveExtent == 0) {
            maxOf(compactSwipeExtra, FloatingCompactPeel.handoff(
                compactHandoffHeight, baseHeight, compactHandoffFraction))
        } else 0
        naturalHeight = baseHeight + compactLayoutExtra
        // Measure all real rows naturally. Reserve only empty space above them;
        // do not remeasure or stretch the real card heights to fill the hold.
        val target = maxOf(naturalHeight, if (heldHeight > 0) heldHeight else reserveExtent)
        if (heldHeight == 0) {
            // New real rows consume the reserve instead of increasing the window.
            topReserve = (target - naturalHeight).coerceAtLeast(0)
            if (topReserve == 0) {
                reserveExtent = 0
                innerCloseReserve = false
            }
        }
        if (target != measuredHeight) setMeasuredDimension(measuredWidth, target)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (heldHeight == 0 && topReserve == 0) {
            val front = compactRow()
            if (front != null && compactLayoutExtra > 0) {
                var reached = false
                for (i in 0 until childCount) {
                    val child = getChildAt(i)
                    if (child === front) reached = true
                    if (reached && child.visibility != View.GONE)
                        child.offsetTopAndBottom(compactLayoutExtra)
                }
            }
            layoutCompactReveal()
            startCompactHandoff()
            return
        }
        layoutCompactReveal()
        // Explicit bottom-to-top layout. A shrinking removal spacer moves only
        // rows ABOVE the gap downward; rows below it keep their coordinates.
        // The measured height and ScrollView window remain stable during exit.
        var bottom = height - paddingBottom
        for (i in childCount - 1 downTo 0) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            val lp = child.layoutParams as LinearLayout.LayoutParams
            bottom -= lp.bottomMargin
            val top = bottom - child.measuredHeight
            child.layout(child.left, top, child.right, bottom)
            bottom = top - lp.topMargin
        }
    }

    fun endRemovalReflow(settle: Boolean = false) {
        if (heldHeight == 0) return
        val viewport = parent as? android.widget.ScrollView
        val oldHeight = height
        val groupClear = groupClearReflow
        groupClearReflow = false
        groupClearRebased = false
        heldHeight = 0
        clearGuard()
        if (!settle || viewport == null || !isAttachedToWindow) {
            topReserve = 0
            reserveExtent = 0
            clearLowerPins()
            requestLayout()
            return
        }
        // Keep the exact old measured extent after the shrinking gap finishes.
        // The window and its scroll range must not resize in the dismissal frame.
        // Reserve only transparent space above the real rows; a subsequent
        // deliberate scroll/fold can consume it without retaining dismissed content.
        topReserve = (oldHeight - naturalHeight).coerceAtLeast(0)
        reserveExtent = if (topReserve > 0) oldHeight else 0
        // Once a group clear leaves a fitting list, the old tall extent is
        // no longer useful. Reuse the established bottom-aligned reserve
        // release path after the existing pin/scroll handoff settles.
        if (groupClear && naturalHeight <= viewport.height && topReserve > 0) {
            val target = (oldHeight - viewport.height).coerceAtLeast(0)
            // Once the survivors fit, the bottom-aligned layout owns the
            // final positions. Even unchanged scroll can leave stale pins
            // from a partly/off-screen lower row.
            clearLowerPins()
            savedScroll = target
            innerCloseReserve = true
        }
        settleWindow(viewport, savedBottom, savedScroll, innerHandoff = groupClear && innerCloseReserve)
    }

    // Reuse the dismissal reserve for an inner group that has just folded.
    // Called after the synchronous row replacement (which clears old gaps),
    // but before its first layout. Keep the existing overlay surface extent:
    // bottom-aligned real rows occupy the new natural content, not a snapshot.
    internal fun retainInnerCloseViewport(oldHeight: Int, oldViewportHeight: Int,
        oldScroll: Int, oldBottom: Int, shrink: Float) {
        val viewport = parent as? android.widget.ScrollView ?: return
        if (!isAttachedToWindow || childCount == 0 || oldHeight <= 0 ||
            oldViewportHeight <= 0 || shrink <= 0f) return
        clearGuard()
        val removed = kotlin.math.round(shrink).toInt().coerceIn(0, oldHeight)
        // When the folded content still fills the viewport, there is no
        // window resize to avoid. Let the ordinary layout clamp its scroll.
        if (oldHeight - removed >= oldViewportHeight) return
        innerCloseReserve = true
        reserveExtent = oldHeight
        topReserve = removed
        // A bottom-aligned old list needs no additional scroll. If it was
        // scrolled above its bottom, consume the tail as the group shrinks.
        val target = (oldScroll + removed).coerceIn(0,
            (oldHeight + viewport.paddingTop + viewport.paddingBottom - oldViewportHeight).coerceAtLeast(0))
        settleWindow(viewport, oldBottom, target, innerHandoff = true)
    }

    // Geometry only: no card IDs, notification content or app names.
    internal fun scrollGeometry(): String =
        "natural=$naturalHeight reserve=$topReserve innerReserve=$innerCloseReserve held=$heldHeight guard=${guard != null}"

    private fun releaseSettledInnerReserve(viewport: android.widget.ScrollView): Boolean {
        if (!innerCloseReserve || topReserve == 0 || heldHeight != 0 || guard != null ||
            mediaPinOwner != null || !FloatingRemovalAnchor.canReleaseFittingInnerReserve(
                naturalHeight, viewport.height, viewport.canScrollVertically(1))) return false
        // Both old and new short lists share the same screen bottom. At the
        // native bottom edge, shrinking the child and dropping the offset
        // changes neither the visible row bottoms nor their relative spacing.
        releaseConsumedReserve()
        return !innerCloseReserve
    }

    /** Empty top reserve is consumed by natural scrolling, not a reverse animation. */
    fun releaseConsumedReserve() {
        if (heldHeight != 0 || topReserve == 0 || guard != null) return
        val viewport = parent as? android.widget.ScrollView ?: return
        val scroll = viewport.scrollY
        val wrapsAtBottom = naturalHeight <= viewport.height && !viewport.canScrollVertically(1)
        if (scroll < topReserve && !wrapsAtBottom) return
        val target = if (wrapsAtBottom) 0 else (scroll - topReserve).coerceAtLeast(0)
        viewport.getLocationOnScreen(location)
        val bottom = location[1] + viewport.height
        val fromInnerClose = innerCloseReserve
        innerCloseReserve = false
        topReserve = 0
        reserveExtent = 0
        settleWindow(viewport, bottom, target, innerHandoff = fromInnerClose)
    }

    private fun settleWindow(viewport: android.widget.ScrollView, bottom: Int, targetScroll: Int,
        innerHandoff: Boolean = false) {
        clearGuard()
        var traversals = 0
        var lastHeight = -1
        var stable = 0
        val listener = android.view.ViewTreeObserver.OnPreDrawListener {
            val range = (height + viewport.paddingTop + viewport.paddingBottom - viewport.height).coerceAtLeast(0)
            val target = targetScroll.coerceIn(0, range)
            val needsScroll = viewport.scrollY != target
            if (needsScroll) viewport.scrollTo(0, target)
            viewport.getLocationOnScreen(location)
            // The pin callback runs before this guard, but a scroll correction
            // above may have moved the children again in this very traversal.
            applyLowerPins()
            val layoutReady = !viewport.isLayoutRequested && !isLayoutRequested
            val bottomMatches = kotlin.math.abs(location[1] + viewport.height - bottom) <= 1
            val ready = !needsScroll && layoutReady && bottomMatches && lowerPinsSettled()
            // After a large group closes, the real upper rows must be drawn
            // in the first valid folded frame. Do not wait for a second
            // identical frame if there are no pins to settle, including when
            // the required scroll correction was applied synchronously above.
            val immediate = FloatingRemovalAnchor.innerHandoffReady(innerHandoff,
                lowerPins.isNotEmpty() || mediaPinOwner != null, layoutReady,
                viewport.scrollY == target, bottomMatches)
            stable = if (ready && lastHeight == viewport.height) stable + 1 else 0
            lastHeight = viewport.height
            traversals++
            if (isAttachedToWindow && !immediate && stable < 1 && traversals < 12) {
                viewport.postInvalidateOnAnimation()
                false
            } else {
                // Bounded fallback for a real height/geometry change. Never
                // keep interactive rows translated indefinitely.
                clearLowerPins()
                clearGuard()
                // R24L-style reserve cleanup, adapted to the newer bottom
                // anchor and fixed surface. Never retain phantom scroll room
                // after a fitting inner-close layout has safely settled.
                if ((ready || immediate) && releaseSettledInnerReserve(viewport)) {
                    viewport.postInvalidateOnAnimation()
                    // Current folded geometry was already validated. Draw it
                    // now; the reserve cleanup will be checked on its own
                    // next layout. Do not leave the old expanded frame on
                    // screen during both handoffs.
                    immediate
                } else true
            }
        }
        guard = listener
        guardObserver = viewTreeObserver.also { it.addOnPreDrawListener(listener) }
        requestLayout()
        viewport.requestLayout()
    }

    fun cancelRemovalReflow() {
        val relayout = heldHeight != 0 || topReserve != 0
        heldHeight = 0
        groupClearReflow = false
        groupClearRebased = false
        innerCloseReserve = false
        topReserve = 0
        reserveExtent = 0
        clearLowerPins()
        clearGuard()
        if (relayout) requestLayout()
    }

    private fun clearGuard() {
        guard?.let { listener ->
            guardObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(listener)
        }
        guard = null
        guardObserver = null
    }

    override fun onDetachedFromWindow() {
        compactReveal = null
        compactRevealCount = 0
        compactNextId = null
        compactSwipeExtra = 0
        compactLayoutExtra = 0
        clearCompactHandoff()
        clearMediaPins()
        cancelRemovalReflow()
        super.onDetachedFromWindow()
    }
}

/** Draw the actual numeral's ink bounds at the circle's geometric centre. */
internal class OuterCountBadgeView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Rect()
    private var label = ""
    private var textSizeSp = 11f
    // Only suppress painting, not the measured badge slot or its animation.
    var integratedInIcons = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bind(count: Int) {
        val next = count.toString()
        if (label == next) return
        label = next
        textSizeSp = FloatingCardAppearance.outerBadgeTextSize(count)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (integratedInIcons || width <= 0 || height <= 0 || label.isEmpty()) return
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(cx, cy)
        paint.color = 0xFFFF4148.toInt()
        canvas.drawCircle(cx, cy, radius, paint)
        paint.color = 0xFF000000.toInt()
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
            textSizeSp, resources.displayMetrics)
        paint.getTextBounds(label, 0, label.length, ink)
        val limit = radius * 1.6f
        val extent = maxOf(ink.width(), ink.height()).toFloat()
        if (extent > limit && extent > 0f) {
            paint.textSize *= limit / extent
            paint.getTextBounds(label, 0, label.length, ink)
        }
        canvas.drawText(label, FloatingCardAppearance.centerInk(cx, ink.left, ink.right),
            FloatingCardAppearance.centerInk(cy, ink.top, ink.bottom), paint)
    }
}

/** Same non-overlapping rounded silhouettes for compact piles and expanded-list groups. */
internal class FloatingRearCards(private val context: Context) {
    private val frontOutline = Path()
    private val rearOutlines = arrayOf(Path(), Path())
    private val bounds = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pal = Palette(context)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.resources.displayMetrics.density
        color = 0x668F8F8F
    }
    private val rimPath = Path()
    private val rearBounds = arrayOf(RectF(), RectF())
    private val rearRadii = FloatArray(2)

    fun draw(canvas: Canvas, card: CardView, left: Float, top: Float, limitBottom: Float, count: Int,
        outerPile: Boolean = false, motionAlpha: Float = 1f) {
        if (motionAlpha <= 0f || count !in 1..2 || card.width <= 0 || card.height <= 0 || card.pileRadius <= 0f) return
        val right = left + card.width
        val bottom = top + card.height
        val radius = card.pileRadius
        bounds.set(left, top, right, bottom)
        frontOutline.rewind()
        frontOutline.addRoundRect(bounds, radius, radius, Path.Direction.CW)

        val samsung = app.chronotif.Prefs.floatingSamsungStyle
        var offset = 0f
        for (layer in 0 until count) {
            offset += context.dp(if (outerPile && !samsung) FloatingCardAppearance.outerPilePeekHeight(2)
                else FloatingCardAppearance.pileLayerHeight(layer, samsung))
            val inset = context.dp(FloatingCardAppearance.pileLayerInset(layer, samsung)).toFloat()
            bounds.set(left + inset, top + offset, right - inset, bottom + offset)
            if (bounds.width() <= 0f) return
            val rearRadius = minOf(radius, bounds.width() / 2f, bounds.height() / 2f)
            rearOutlines[layer].rewind()
            rearOutlines[layer].addRoundRect(bounds, rearRadius, rearRadius, Path.Direction.CW)
            rearBounds[layer].set(bounds)
            rearRadii[layer] = rearRadius
        }

        // Draw the visible portions only, avoiding dark overlaps through translucent
        // cards. For the outer pile the front outline is excluded even when
        // painting after the live children; only the exposed extension is drawn.
        val saved = canvas.save()
        canvas.clipRect(left, bottom - radius, right, minOf(bottom + offset, limitBottom))
        canvas.clipOutPath(frontOutline)
        for (layer in count - 1 downTo 0) {
            val clip = canvas.save()
            if (layer == 1) canvas.clipOutPath(rearOutlines[0])
            val colour = FloatingGlass.pilePeekColour(FloatingGlass.text(pal.text), card.pileColour, layer, card.groupSurfaceRgb)
            val tint = if (outerPile && !samsung) FloatingCardAppearance.outerPileColour(colour) else colour
            paint.color = FloatingCardAppearance.withOpacity(tint,
                (motionAlpha.coerceIn(0f, 1f) * 100f + .5f).toInt())
            canvas.drawPath(rearOutlines[layer], paint)
            if (app.chronotif.Prefs.floatingSamsungStyle && app.chronotif.Prefs.floatingSamsungOutline) {
                // Same grey stroke as the visible front face, drawn only on
                // each exposed extension; it cannot bleed over the front.
                val inset = rimPaint.strokeWidth / 2f
                bounds.set(rearBounds[layer])
                bounds.inset(inset, inset)
                val r = (rearRadii[layer] - inset).coerceAtLeast(0f)
                rimPaint.alpha = (102f * motionAlpha.coerceIn(0f, 1f)).toInt()
                rimPath.rewind()
                rimPath.addRoundRect(bounds, r, r, Path.Direction.CW)
                canvas.drawPath(rimPath, rimPaint)
            }
            canvas.restoreToCount(clip)
        }
        canvas.restoreToCount(saved)
    }
}
