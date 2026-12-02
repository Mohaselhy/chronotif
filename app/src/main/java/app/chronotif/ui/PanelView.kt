// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import app.chronotif.CardSource
import app.chronotif.TutorialSource
import app.chronotif.UsageData
import kotlin.math.abs

/**
 * The panel's content: scrim, header and notification list, with its close gestures (outside
 * tap, tap below the list, upward fling at the end of the list) and the pull-down that opens App
 * search. Hosted by [Panel] as an overlay
 * window, or by [PanelActivity] when overlays aren't allowed. Being on screen for a moment (or
 * interacting) counts as a meaningful check: on [dismissed], what was shown moves to EARLIER.
 *
 * The window, dim and header draw first, sliding in; the cards are built right after that frame,
 * so building them never holds the panel back. A check counts from when the cards first showed, once the panel
 * has opened fully: closing before the cards show, or letting a status-bar pull slide back, is no
 * check.
 *
 * [Panel] keeps one between opens, so the cards are already built; [reset] starts each open afresh.
 */
@SuppressLint("ViewConstructor")
class PanelView(
    context: Context,
    private val host: NotifList.Host,
    blur: Boolean,
    private val windowDims: Boolean = false,
    /** Whose notifications the panel shows: the phone's, or the Tutorial's samples. */
    source: CardSource = CardSource.Real,
    private val onClose: () -> Unit,
) : FrameLayout(context) {

    companion object {
        private const val CHECK_DWELL_MS = 1500L
        /**
         * How long the panel takes to slide in when it opens without a pull. Pulling down to
         * Search only counts from a touch that starts after it.
         */
        const val OPEN_MS = 300L
        private const val CLOSE_MS = 200L
        /**
         * How far the panel slides down as it comes in, by a pull or on its own. A tap opens it
         * with the motion a full pull ends with, so every way in looks the same.
         */
        private const val PULL_TRAVEL_DP = 96

        /**
         * How dark the backdrop is. Over a blur it's a light tint, like the stock shade, so the
         * wallpaper or app behind keeps its brightness; without a blur it dims hard so the list
         * doesn't compete with what's behind.
         */
        fun scrimAlpha(blur: Boolean) = if (blur) 0x33 / 255f else 0xD9 / 255f

        /** Only an unmoving tap that begins and ends below the list may dismiss it. */
        internal fun isEmptySpaceTap(
            startedInBlank: Boolean,
            endedInBlank: Boolean,
            dx: Float,
            dy: Float,
            slop: Float,
        ): Boolean = startedInBlank && endedInBlank &&
            abs(dx) <= slop && abs(dy) <= slop
    }

    private val scrim: View
    private val scroll: ScrollView
    private val content: LinearLayout
    private val header: LinearLayout
    private val list: NotifList
    private val main = Handler(Looper.getMainLooper())
    private var showing = false
    private var revealed = false
    /** When the cards came on screen; 0 until then. */
    private var cardsAt = 0L
    /** Fully open; a status-bar pull still in progress isn't. */
    private var settled = false
    /**
     * When the cards were first on screen, once the panel is settled open; 0 until then. A check
     * counts from here, so a pull that opens counts from its cards showing during the pull.
     */
    private var seenSince = 0L
    private var interacted = false
    /** Something covers the cards (What's new): the panel isn't seen, so nothing counts toward a check. */
    private var held = false
    /** What's new is looked for once per open, once the cards are on screen and the panel is open. */
    private var whatsNewLooked = false
    /** Counts opens, so What's new found after one has closed doesn't show over the next. */
    private var opens = 0
    private var closing = false
    private var blankDownX = 0f
    private var blankDownY = 0f
    private var blankTapCandidate = false

    private val render: () -> Unit = { if (cardsAt != 0L) list.render() }
    private val ticker = object : Runnable {
        override fun run() {
            render()
            main.postDelayed(this, 60_000)
        }
    }

    init {
        scrim = View(context).apply {
            setBackgroundColor((scrimAlpha(blur) * 255).toInt() shl 24)
            // When the host window dims, this only catches outside taps, or dims during a pull.
            if (windowDims) alpha = 0f
            setOnClickListener { close() }
        }
        addView(scrim, LayoutParams(-1, -1))

        content = NearColumn(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(12), dp(24))
        }
        header = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // Match the horizontal inset of notification and media cards.
            setPadding(dp(12), dp(8), dp(12), dp(4))
        }
        PanelHeader.fill(header, host)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(header)
            addView(content)
            // Taps on empty space between cards close the panel, like a shade.
            setOnClickListener { close() }
        }
        scroll = ScrollView(context).apply {
            // Cards come into drawing range as they scroll near: see NearColumn.
            setOnScrollChangeListener { _, _, _, _, _ -> content.invalidate() }
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(column, LayoutParams(-1, -2))
        }
        // ScrollView fills the screen but its child column only wraps the cards.
        // The full-screen scroll view receives touches BELOW that column, not the scrim.
        // A passive touch listener keeps normal scrolling and all child interactions.
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        scroll.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    blankDownX = ev.x
                    blankDownY = ev.y
                    blankTapCandidate = ev.y > column.bottom - scroll.scrollY
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL ->
                    blankTapCandidate = false
                MotionEvent.ACTION_MOVE -> if (blankTapCandidate &&
                    (abs(ev.x - blankDownX) > touchSlop || abs(ev.y - blankDownY) > touchSlop)) {
                    blankTapCandidate = false
                }
                MotionEvent.ACTION_UP -> {
                    val shouldClose = isEmptySpaceTap(
                        blankTapCandidate,
                        ev.y > column.bottom - scroll.scrollY,
                        ev.x - blankDownX,
                        ev.y - blankDownY,
                        touchSlop,
                    )
                    blankTapCandidate = false
                    if (shouldClose) {
                        close()
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
        addView(scroll, LayoutParams(-1, -1, Gravity.TOP))
        // The Tutorial's card sits at the bottom, over the cards; they scroll up clear of it.
        val guide = if (source is TutorialSource) TutorialGuide(context, inPanel = true) { close() } else null
        guide?.let { g ->
            addView(g, LayoutParams(-1, -2, Gravity.BOTTOM).apply { leftMargin = dp(12); rightMargin = dp(12) })
            g.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if (bottom - top != oldBottom - oldTop) requestApplyInsets()
            }
        }
        setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            // While typing a reply, the keyboard takes the guide's place.
            val guideRoom = guide?.let { g ->
                g.visibility = if (ime.bottom > 0) View.GONE else View.VISIBLE
                (g.layoutParams as LayoutParams).bottomMargin = bars.bottom + dp(12)
                if (ime.bottom > 0) 0 else g.height + dp(24)
            } ?: 0
            scroll.setPadding(bars.left, bars.top + dp(8), bars.right, maxOf(bars.bottom, ime.bottom) + guideRoom)
            // The window doesn't resize for the keyboard, so keep what's being typed above it.
            if (ime.bottom > 0) scroll.post(::revealFocusedEditor)
            insets
        }
        list = NotifList(host, content, onLock = false, source = source)
        if (source === CardSource.Real) WhatsNewSheet.prepare(context)
    }

    /** Scrolls the focused reply box above the keyboard; the scroll view's bottom padding is the keyboard. */
    private fun revealFocusedEditor() {
        val editor = findFocus() as? EditText ?: return
        val r = Rect(0, 0, editor.width, editor.height)
        scroll.offsetDescendantRectToMyCoords(editor, r)
        val visibleBottom = scroll.scrollY + scroll.height - scroll.paddingBottom - dp(8)
        if (r.bottom > visibleBottom) scroll.smoothScrollBy(0, r.bottom - visibleBottom)
    }

    fun focus(key: String, replyIndex: Int) {
        list.focus(key, replyIndex)
        interacted = true
        // Before the cards are first built, building them picks this up.
        if (cardsAt != 0L) list.render()
    }

    /** When an open was asked for and whether it reused the kept panel, to time it for Usage data. */
    class Timing(val requestedAt: Long, val kept: Boolean)

    /**
     * The panel is on screen: show the header now, the cards once it has drawn, then follow
     * notifications. A [pulling] panel isn't open yet: [pull] moves it until [settle].
     */
    fun shown(pulling: Boolean = false, timing: Timing? = null) {
        showing = true
        settled = !pulling
        // The header was filled when the panel was built. Its clock and date keep themselves
        // current, and a kept panel is dropped once settings change, so it needs no refill.
        list.source.addListener(render)
        afterNextFrame {
            if (!showing || cardsAt != 0L) return@afterNextFrame
            cardsAt = android.os.SystemClock.uptimeMillis()
            list.render()
            if (timing != null && list.source === CardSource.Real) {
                UsageData.panelSpeed(android.os.SystemClock.uptimeMillis() - timing.requestedAt,
                    list.source.visible().size, timing.kept, pulling)
            }
            revealCards()
            startSeen()
            list.source.noticed(CardSource.Noticed.PANEL_OPENED)
        }
        main.removeCallbacks(ticker)
        main.postDelayed(ticker, 60_000)
    }

    /** How far a status-bar pull has brought the panel in, from 0 (gone) to 1 (open). */
    var pullProgress = 1f
        private set

    fun pull(progress: Float) {
        pullProgress = progress
        scroll.alpha = progress
        scroll.translationY = (progress - 1f) * dp(PULL_TRAVEL_DP)
    }

    /** The panel's own dim, for a host window that dims but can't follow a pull every frame. */
    fun dim(amount: Float) {
        if (windowDims) scrim.alpha = amount
    }

    /** A status-bar pull was let go far enough: the panel is open like any other. */
    fun settle() {
        settled = true
        openedAt = android.os.SystemClock.uptimeMillis()
        startSeen()
    }

    private fun startSeen() {
        if (held) return
        if (settled && cardsAt != 0L && seenSince == 0L) seenSince = cardsAt
        whatsNew()
    }

    /**
     * After an update, the first open shows What's new over the cards. While it does, the panel is
     * held: closing then is no check, and the check counts from when the sheet goes, as if the
     * panel had only just opened.
     */
    private fun whatsNew() {
        // The Tutorial's panel is practice: What's new waits for the real one.
        if (list.source !== CardSource.Real) return
        if (whatsNewLooked || !settled || cardsAt == 0L) return
        whatsNewLooked = true
        val open = opens
        WhatsNewSheet.pending(context) { releases ->
            // The notes are read off the main thread the first time; this open may be over by then.
            if (releases == null || open != opens || !showing || !settled || closing) return@pending
            held = true
            seenSince = 0L
            val shown = WhatsNewSheet.show(this, host, releases) {
                held = false
                interacted = false
                if (showing && settled && cardsAt != 0L) seenSince = android.os.SystemClock.uptimeMillis()
            }
            if (!shown) {
                held = false
                startSeen()
            }
        }
    }

    /** Ready to open again. A panel kept between opens starts each one the way a new one would. */
    fun reset() {
        opens++
        closing = false
        interacted = false
        held = false
        whatsNewLooked = false
        swallowGesture = false
        cardsAt = 0L
        seenSince = 0L
        settled = false
        revealed = false
        scrim.animate().cancel()
        scroll.animate().cancel()
        content.animate().cancel()
        if (windowDims) scrim.alpha = 0f
        scroll.alpha = 1f
        scroll.translationY = 0f
        scroll.scrollTo(0, 0)
        list.resetUi()
    }

    /** Runs [action] once the next frame has been drawn: posted from that frame, it runs after its drawing. */
    private fun afterNextFrame(action: () -> Unit) {
        Choreographer.getInstance().postFrameCallback { main.post(action) }
    }

    /** The panel left the screen, by any route: stop following, and record the check. */
    fun dismissed() {
        showing = false
        list.source.removeListener(render)
        main.removeCallbacks(ticker)
        // Coming back (the activity resuming) brings the cards up to date again.
        cardsAt = 0L
        val since = seenSince
        seenSince = 0L
        if (since != 0L && (interacted || android.os.SystemClock.uptimeMillis() - since >= CHECK_DWELL_MS)) {
            list.source.markChecked(list.shownUpTo)
        }
        list.source.noticed(CardSource.Noticed.PANEL_CLOSED)
    }

    // --- Gestures: upward fling at the bottom of the list closes, like pushing a shade up.

    private var downX = 0f
    private var downY = 0f
    private var atBottomOnDown = false
    private var tracker: VelocityTracker? = null
    private var edgeSwipe = false
    private var swallowGesture = false
    private var openedAt = 0L

    /** Pulling down at the top of the list opens Search, once the panel has finished opening. */
    private val pull = PullToSearch(
        list = scroll,
        atTop = { !scroll.canScrollVertically(-1) },
        ready = { !closing && seenSince != 0L && android.os.SystemClock.uptimeMillis() - openedAt >= Motion.ms(OPEN_MS) },
        open = {
            SearchOverlay.show(this, host)
            list.source.noticed(CardSource.Noticed.SEARCH)
        },
    )

    // --- Back swipe from a screen edge. Over the home screen, MIUI turns its Back gesture off
    // and the swipe reaches the panel window instead; elsewhere the system's gesture wins.

    @SuppressLint("Recycle")
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (swallowGesture) {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) swallowGesture = false else return true
        }
        if (pull.onTouch(ev) { cancelChildren(ev) }) return true
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!held) interacted = true
                downX = ev.rawX
                downY = ev.rawY
                edgeSwipe = ev.x < dp(24) || ev.x > width - dp(24)
                atBottomOnDown = !scroll.canScrollVertically(1)
                tracker?.recycle()
                tracker = VelocityTracker.obtain().also { it.addMovement(ev) }
            }
            MotionEvent.ACTION_POINTER_DOWN -> edgeSwipe = false
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(ev)
                if (edgeSwipe) {
                    val dx = abs(ev.rawX - downX)
                    val dy = abs(ev.rawY - downY)
                    if (dx > dp(56) && dx > dy * 2) {
                        edgeSwipe = false
                        cancelChildren(ev)
                        swallowGesture = true
                        close()
                        return true
                    } else if (dy > dp(48)) {
                        edgeSwipe = false
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                val t = tracker
                t?.addMovement(ev)
                t?.computeCurrentVelocity(1000)
                val vy = t?.yVelocity ?: 0f
                t?.recycle()
                tracker = null
                if (atBottomOnDown && downY - ev.rawY > dp(90) && vy < -dp(600)) {
                    close()
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Children stop tracking this gesture (e.g. a card swipe). */
    private fun cancelChildren(ev: MotionEvent) {
        MotionEvent.obtain(ev).also {
            it.action = MotionEvent.ACTION_CANCEL
            super.dispatchTouchEvent(it)
            it.recycle()
        }
    }

    // --- Animation ---

    /**
     * Slides the panel in with its own backdrop, for [PanelActivity]. [Panel] runs the same motion
     * itself, since its window's dim and blur have to follow along.
     */
    fun animateIn() {
        openedAt = android.os.SystemClock.uptimeMillis()
        opening?.cancel()
        opening = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.ms(OPEN_MS)
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener {
                val v = it.animatedValue as Float
                pull(v)
                scrim.alpha = v
            }
            start()
        }
    }

    /**
     * The cards' first arrival fades in, inside the panel that is already sliding in. Coming back
     * to the panel (the activity resuming) doesn't fade them.
     */
    private fun revealCards() {
        openedAt = android.os.SystemClock.uptimeMillis()
        if (revealed) return
        revealed = true
        content.alpha = 0f
        content.animate().alpha(1f).setDuration(Motion.ms(150)).start()
    }

    private var opening: ValueAnimator? = null

    val isClosing get() = closing

    /** Animates out, then asks the host to remove the panel. */
    fun close() {
        if (closing) return
        closing = true
        opening?.cancel()
        scrim.animate().alpha(0f).setDuration(Motion.ms(CLOSE_MS)).start()
        // Out the way it came in: back up by the distance it slid down.
        scroll.animate().alpha(0f).translationY(-dp(PULL_TRAVEL_DP).toFloat()).setDuration(Motion.ms(CLOSE_MS))
            .setInterpolator(AccelerateInterpolator(1.5f))
            .withEndAction { onClose() }.start()
    }
}

/**
 * The column of cards, drawing only those within half a screen of what's visible. A long list (a
 * hundred cards in Earlier) would otherwise draw every card each time the panel comes back,
 * though only a screenful can be seen; the rest are drawn as scrolling brings them near.
 */
private class NearColumn(context: Context) : LinearLayout(context) {
    override fun drawChild(canvas: android.graphics.Canvas, child: View, drawingTime: Long): Boolean {
        val scroll = parent?.parent as? ScrollView ?: return super.drawChild(canvas, child, drawingTime)
        val column = parent as View
        val visibleTop = scroll.scrollY - column.top - top
        val margin = scroll.height / 2
        if (scroll.height > 0 && (child.bottom + child.translationY < visibleTop - margin ||
                child.top + child.translationY > visibleTop + scroll.height + margin)) {
            return false
        }
        return super.drawChild(canvas, child, drawingTime)
    }
}
