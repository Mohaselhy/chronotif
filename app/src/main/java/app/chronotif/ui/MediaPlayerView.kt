// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.annotation.SuppressLint
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.animation.PathInterpolator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.SystemClock
import android.text.format.DateUtils
import android.text.TextUtils
import android.widget.TextView
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import app.chronotif.Apps
import app.chronotif.Content
import app.chronotif.Entry
import app.chronotif.MediaActionSignal
import app.chronotif.MediaDismiss
import app.chronotif.R
import app.chronotif.Prefs
import kotlin.math.abs
import kotlin.math.sin

/**
 * A media notification drawn as a player, like the system shade's: artwork, title and artist,
 * transport controls and a seek bar, all read live from the app's media session. Apps that
 * don't share a session fall back to their notification actions.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class MediaPlayerView(context: Context, private val cb: CardCallbacks,
    private val floatingLock: Boolean = false,
    private val availableMediaHeight: (MediaPlayerView) -> Int = { Int.MAX_VALUE },
    private val allowMediaMorph: () -> Boolean = { true },
    private val requestMediaRoom: (MediaPlayerView) -> Boolean = { false }) : LinearLayout(context) {

    private val pal = Palette(context)
    private val art = ImageView(context)
    private val artBox = FrameLayout(context)
    private val texts = LinearLayout(context)
    private val sourceLabel = Ui.text(context, 12f, pal.textSecondary, lines = 1)
    private val pageDots = MediaPageDots(context)
    private val badge = ImageView(context)
    private val title = Ui.text(context, 17f, pal.text, bold = true, lines = 1)
    private val artist = Ui.text(context, 14f, pal.textSecondary, lines = 1)
    private val controls = LinearLayout(context)
    private val prev = control(R.drawable.ic_media_prev, R.string.media_previous, 44)
    private val playPause = control(R.drawable.ic_media_play, R.string.media_play, 56)
    private val next = control(R.drawable.ic_media_next, R.string.media_next, 44)
    private val rewindTen by lazy { MediaTimeSkipView(context, false) }
    private val forwardTen by lazy { MediaTimeSkipView(context, true) }
    private val seekRow = LinearLayout(context)
    private val elapsed = Ui.text(context, 12f, pal.textSecondary, lines = 1)
    private val total = Ui.text(context, 12f, pal.textSecondary, lines = 1)
    private val seek: SeekBar = if (floatingLock) PixelMediaSeekBar(context) else SeekBar(context)
    private val mediaBar = LinearLayout(context)
    private val actionPills by lazy { FloatingActionPills(context, cb, mediaBar) }
    private var mediaClosing = false
    private val mediaBody = LinearLayout(context)
    private val pillGlyph = MediaPillGlyph(context)
    private val youtubeButton = MediaAppShortcuts.button(context, MediaAppShortcuts.Target.YOUTUBE)
    private val pillPlay = ImageView(context).apply {
        setImageResource(R.drawable.ic_media_play)
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        scaleType = ImageView.ScaleType.FIT_CENTER
        FloatingActionPills.compactButtonPadding(context, this)
        background = Ui.pressable(0, dp(FloatingActionPills.CORNER_DP).toFloat(), 0x33FFFFFF)
        contentDescription = context.getString(R.string.media_play)
        isEnabled = false
        alpha = .35f
    }
    private var afterMediaCollapse: (() -> Unit)? = null
    // The lock-screen host may supply an independent expanded media window.
    // The original compact row stays measured in the notification stack.
    internal var openSeparateMedia: ((MediaPlayerView) -> Boolean)? = null
    internal var closeSeparateMedia: ((Boolean, () -> Unit) -> Unit)? = null

    internal fun createSeparateMedia(width: Int, available: Int): MediaPlayerView? {
        val e = entry ?: return null
        val c = content ?: return null
        if (c.redacted || (!e.isSample &&
                app.chronotif.LockPolicy.visibility(context, e) != app.chronotif.LockPolicy.Vis.SHOW)) return null
        val popup = MediaPlayerView(context, cb, floatingLock = true)
        popup.bindFloatingPlayers(e, c, mediaPages)
        popup.applyMediaExpanded(true)
        if (!popup.fitArtwork(width, available)) return null
        popup.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        return popup.takeIf { it.measuredHeight in 1..available }
    }

    /** Sync only live lock-policy-filtered content; never restore a hidden page. */
    internal fun syncSeparateMedia(popup: MediaPlayerView): Boolean {
        val e = entry ?: return false
        val c = content ?: return false
        val current = popup.entry ?: return false
        val live = (mediaPages + (e to c)).firstOrNull { it.first.key == current.key } ?: return false
        if (c.redacted || live.second.redacted || (!live.first.isSample &&
                app.chronotif.LockPolicy.visibility(context, live.first) != app.chronotif.LockPolicy.Vis.SHOW)) return false
        popup.bindFloatingPlayers(e, c, mediaPages)
        return true
    }

    // Draw-only animation: a wrap-content WindowManager window must NOT be
    // remeasured for every animation frame. Commit the natural size once.
    private var revealAnimator: ValueAnimator? = null
    private var reveal = 1f
    private val revealClip = Path()
    private val revealBounds = RectF()
    private var pageAnimator: ValueAnimator? = null
    private var mediaExpanded = false
    private var surfaceState: String? = null
    private val mediaRim = MediaSurfaceOutline(context)
    private var mediaRadius = 0f
    private var pendingSeekAt = 0L
    private var pendingSeekPosition = 0L
    private var sessionControlsBuilt = false
    private var fallbackNotification: android.app.Notification? = null
    internal val floatingMediaExpanded get() = mediaExpanded
    internal val mediaHeightChanging get() = revealAnimator != null || mediaClosing || pageAnimator != null
    private var mediaPages: List<Pair<Entry, Content>> = emptyList()
    private var manualMediaKey: String? = null
    internal val canSwitchFloatingPlayer get() = floatingLock && mediaExpanded && !mediaHeightChanging &&
        mediaPages.size > 1 && content?.redacted == false
    internal val usesFullMediaViewport get() = floatingLock && (mediaExpanded || (revealAnimator != null))

    /**
     * The track's artwork, for the lock-screen view to show large: null when content is hidden or
     * the app gives none. The same object until the picture itself changes.
     */
    var artwork: Drawable? = null
        private set
    private var artSource: Any? = null

    /** The thumbnail the large artwork shrinks into. */
    val thumb: android.view.View get() = art

    private var entry: Entry? = null
    private var content: Content? = null
    private var controller: MediaController? = null
    /** The session's last state and track, as its callback reported them, so drawing and touch don't ask it again. */
    private var playback: PlaybackState? = null
    private var meta: MediaMetadata? = null
    /** Whether the callback and ticker run: only while the player can be seen (ADR 0009 keeps a hidden Panel). */
    private var listening = false
    /** [MediaActionSignal]'s answer for this notification, worked out on the first swipe that needs it. */
    private var playSignal: Boolean? = null
    private var seeking = false
    private var swipeInterceptArmed = false
    private var swipeDownX = 0f
    private var swipeDownY = 0f

    val swipe = SwipeDismiss(::canSwipe, { entry?.let(cb::onDismiss) })

    /**
     * Runs on every touch move, so it reads only what this view already holds. Dismissal itself
     * re-reads the live notification and playback state ([MediaDismiss.dismiss]).
     */
    private fun canSwipe(): Boolean {
        val e = entry ?: return false
        return MediaDismiss.canSwipe(e, playback, context) {
            playSignal ?: MediaActionSignal.hasPlayWithoutPause(e.n, context).also { playSignal = it }
        }
    }

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            playback = state
            pendingSeekAt = 0L
            refresh()
        }
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            meta = metadata
            refresh()
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            if (playing()) postDelayed(this, 1000)
        }
    }

    init {
        orientation = VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(12))
        background = pal.pressableCard(dp(22).toFloat())
        val body = if (floatingLock) mediaBody else this
        if (floatingLock) {
            setPadding(0, 0, 0, 0)
            clipChildren = true
            mediaBar.orientation = HORIZONTAL
            mediaBar.gravity = Gravity.CENTER_VERTICAL
            mediaBar.layoutDirection = LAYOUT_DIRECTION_LTR
            FloatingActionPills.compactButtonPadding(context, youtubeButton)
            mediaBar.addView(youtubeButton, LayoutParams(0, -1, 1f))
            mediaBar.addView(pillGlyph, LayoutParams(dp(20), -1))
            mediaBar.addView(pillPlay, LayoutParams(0, -1, 1f))
            pillGlyph.setOnClickListener { toggleFloatingMedia() }
            pillGlyph.contentDescription = "Expand media player"
            mediaBar.contentDescription = "Expand media player"
            mediaBar.setOnClickListener { toggleFloatingMedia() }
            // Keep the row full width for the existing bottom anchor, but only the
            // actual right-aligned capsule is visible and accepts media taps.
            addView(actionPills, Ui.lp(-1, dp(FloatingActionPills.HEIGHT_DP)))
            mediaBody.orientation = VERTICAL
            mediaBody.gravity = Gravity.CENTER_HORIZONTAL
            mediaBody.setPadding(dp(14), 0, dp(14), dp(12))
            mediaBody.visibility = GONE
            addView(mediaBody, Ui.lp())
            updateMediaSurface()
        }
        val artworkSize = dp(if (floatingLock) 168 else 64)

        art.scaleType = ImageView.ScaleType.CENTER_CROP
        Ui.clipRounded(art, dp(14).toFloat())
        Ui.clipRounded(badge, dp(6).toFloat())
        artBox.apply {
            addView(art, FrameLayout.LayoutParams(artworkSize, artworkSize))
            addView(badge, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, -dp(4), -dp(4))
            })
            clipChildren = false
        }
        texts.apply {
            orientation = VERTICAL
            addView(title)
            addView(artist, Ui.lp().apply { topMargin = dp(4) })
        }
        if (floatingLock) {
            title.gravity = Gravity.CENTER
            artist.gravity = Gravity.CENTER
            title.setSingleLine(true)
            artist.setSingleLine(true)
            title.ellipsize = TextUtils.TruncateAt.END
            artist.ellipsize = TextUtils.TruncateAt.END
            title.setHorizontallyScrolling(false)
            artist.setHorizontallyScrolling(false)
            texts.gravity = Gravity.CENTER_HORIZONTAL
            sourceLabel.gravity = Gravity.CENTER
            sourceLabel.visibility = GONE
            texts.addView(sourceLabel, Ui.lp().apply { topMargin = dp(4) })
            pageDots.visibility = GONE
            texts.addView(pageDots, Ui.lp(-1, dp(14)).apply { topMargin = dp(2) })
            body.addView(artBox, Ui.lp(artworkSize, artworkSize).apply { gravity = Gravity.CENTER_HORIZONTAL })
            body.addView(texts, Ui.lp().apply { topMargin = dp(8) })
        } else {
            body.addView(LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                addView(artBox, Ui.lp(dp(64), dp(64)).apply { marginEnd = dp(14) })
                addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            })
        }

        controls.orientation = HORIZONTAL
        controls.gravity = Gravity.CENTER
        if (floatingLock) controls.minimumHeight = dp(56)
        body.addView(controls, Ui.lp().apply { topMargin = dp(if (floatingLock) 4 else 10) })

        seek.progressTintList = ColorStateList.valueOf(pal.text)
        seek.thumbTintList = ColorStateList.valueOf(pal.text)
        seek.progressBackgroundTintList = ColorStateList.valueOf(pal.textSecondary)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) elapsed.text = clock(p.toLong())
            }
            override fun onStartTrackingTouch(s: SeekBar) {
                seeking = true
                pendingSeekAt = 0L
            }
            override fun onStopTrackingTouch(s: SeekBar) {
                seeking = false
                controller?.transportControls?.seekTo(s.progress.toLong())
            }
        })
        seekRow.orientation = HORIZONTAL
        seekRow.gravity = Gravity.CENTER_VERTICAL
        seekRow.addView(elapsed, Ui.lp(dp(44)))
        seekRow.addView(seek, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        seekRow.addView(total, Ui.lp(dp(44)).apply { marginStart = dp(4) })
        total.gravity = Gravity.END
        body.addView(seekRow, Ui.lp().apply { topMargin = dp(4) })
        if (floatingLock) seek.layoutDirection = LAYOUT_DIRECTION_LTR

        // Floating taps only expand/collapse media; opening the source keeps its existing callback.
        val open = { val e = entry; val c = content; if (e != null && c != null) cb.onTap(e, c) }
        if (!floatingLock) setOnClickListener { open() }
        if (floatingLock) {
            val openMedia = {
                val e = entry
                val c = content
                if (e != null && c != null && !c.redacted &&
                    app.chronotif.LockPolicy.allowsFloatingCards(context)) {
                    if (e.n.contentIntent != null) cb.onTap(e, c)
                    else OpenMediaAppActivity.requestApp(context, e.pkg)
                }
            }
            mediaBody.setOnClickListener { openMedia() }
            artBox.setOnClickListener { openMedia() }
            texts.setOnClickListener { openMedia() }
            // App opening belongs only to the expanded player body, not the compact pill.
        }
        setOnTouchListener(swipe)
    }

    internal fun bindFloatingPills(clearAll: (() -> Unit)?) {
        if (floatingLock) actionPills.bind(clearAll)
    }

    /** No notification animation is changed; the existing bottom-anchored host sizes this row. */
    private fun toggleFloatingMedia() {
        if (!floatingLock || !allowMediaMorph() || afterMediaCollapse != null || (revealAnimator != null) || mediaClosing || swipe.dismissing) return
        if (mediaExpanded) {
            setMediaExpanded(false, true)
            return
        }
        if (!expandFloatingMedia() && !requestMediaRoom(this)) showMediaSpaceHint()
    }

    // Called after an existing pile collapse completes, with no recursive request.
    internal fun expandFloatingMedia(): Boolean {
        if (!floatingLock || !allowMediaMorph() || (revealAnimator != null) || mediaClosing || swipe.dismissing) return false
        if (mediaExpanded) return true
        if (width <= 0) return false
        openSeparateMedia?.let { return it(this) }
        val available = availableMediaHeight(this)
        if (!fitArtwork(width, available)) return false
        setMediaExpanded(true, true)
        return true
    }

    private fun fitArtwork(width: Int, available: Int): Boolean {
        // Prefer substantially larger album art. On short screens, keep the
        // same safe-window rule and reduce the artwork before denying expansion.
        val sizes = intArrayOf(168, 152, 136, 112)
        for (size in sizes) {
            val px = minOf(dp(size), (width - dp(28)).coerceAtLeast(1))
            val boxParams = artBox.layoutParams
            boxParams.width = px
            boxParams.height = px
            artBox.layoutParams = boxParams
            val imageParams = art.layoutParams
            imageParams.width = px
            imageParams.height = px
            art.layoutParams = imageParams
            mediaBody.forceLayout()
            mediaBody.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (dp(FloatingActionPills.EXPANDED_HEADER_DP) + mediaBody.measuredHeight <= available) return true
        }
        return false
    }

    internal fun showMediaSpaceHint() {
        android.widget.Toast.makeText(context, "Not enough room for the media player", android.widget.Toast.LENGTH_SHORT).show()
    }

    internal fun compactPillTouchBoundsInWindow(): android.graphics.Rect? =
        if (floatingLock && !usesFullMediaViewport && !mediaHeightChanging)
            actionPills.compactTouchBoundsInWindow() else null

    internal fun hitsFloatingMedia(rawX: Float, rawY: Float): Boolean {
        if (!mediaExpanded && actionPills.hitsPill(rawX, rawY)) return true
        val target = if (mediaExpanded) this else mediaBar
        if (!target.isShown) return false
        val at = IntArray(2)
        target.getLocationOnScreen(at)
        return rawX >= at[0] && rawX < at[0] + target.width &&
            rawY >= at[1] && rawY < at[1] + target.height
    }

    internal fun canStartMediaUpSwipe(event: MotionEvent): Boolean =
        floatingLock && !mediaExpanded && !mediaClosing && revealAnimator == null &&
            afterMediaCollapse == null && !swipe.inMotion && allowMediaMorph() &&
            actionPills.hitsExpandableMediaPill(event.rawX, event.rawY)

    /** Same expansion path as tapping the media glyph, including the existing
     * safe-room check and separate player window when available. */
    internal fun expandFromMediaSwipe() {
        if (!floatingLock || mediaExpanded || mediaClosing || revealAnimator != null ||
            afterMediaCollapse != null || swipe.dismissing || !allowMediaMorph()) return
        swipe.abort(this)
        toggleFloatingMedia()
    }

    internal fun canStartMediaDownSwipe(event: MotionEvent): Boolean =
        floatingLock && mediaExpanded && !mediaClosing && !(revealAnimator != null) && !swipe.inMotion &&
            allowMediaMorph() && hitsFloatingMedia(event.rawX, event.rawY) &&
            !hitsMediaView(seekRow, event)

    // Preserve the original horizontal paging area: only a deliberate
    // vertical collapse may start over the transport-control row.
    internal fun canStartMediaSideSwipe(event: MotionEvent): Boolean =
        canStartMediaDownSwipe(event) && !hitsMediaView(controls, event)

    private fun hitsMediaView(view: android.view.View, event: MotionEvent): Boolean {
        if (!view.isShown || view.width <= 0 || view.height <= 0) return false
        val at = IntArray(2)
        view.getLocationOnScreen(at)
        return event.rawX >= at[0] && event.rawX < at[0] + view.width &&
            event.rawY >= at[1] && event.rawY < at[1] + view.height
    }

    internal fun collapseFromMediaSwipe(): Boolean {
        if (!floatingLock || !mediaExpanded || mediaClosing || (revealAnimator != null) || swipe.dismissing || !allowMediaMorph()) return false
        swipe.abort(this)
        setMediaExpanded(false, true)
        return true
    }

    internal fun collapseFloatingMedia() {
        if (!floatingLock) return
        closeSeparateMedia?.let { it(false) {}; return }
        cancelReveal()
        cancelPageAnimation()
        animate().cancel()
        alpha = 1f
        mediaClosing = false
        if (mediaExpanded) applyMediaExpanded(false)
        requestLayout()
        finishMediaCollapse()
    }

    // Finish the media's own height morph before starting the existing pile
    // transition. Its compact-height cache must never include the large player.
    internal fun collapseForStack(done: () -> Unit) {
        if (!floatingLock) { done(); return }
        closeSeparateMedia?.let { it(true, done); return }
        afterMediaCollapse = done
        if (mediaExpanded) setMediaExpanded(false, true)
        if (!(revealAnimator != null)) finishMediaCollapse()
    }

    private fun finishMediaCollapse() {
        if (mediaExpanded || (revealAnimator != null)) return
        val done = afterMediaCollapse ?: return
        afterMediaCollapse = null
        // Post through the main loop even if the media notification vanished.
        android.os.Handler(android.os.Looper.getMainLooper()).post(done)
    }

    private fun cancelReveal() {
        val old = revealAnimator
        revealAnimator = null
        old?.cancel()
        reveal = 1f
        mediaClosing = false
        invalidate()
    }

    private fun setMediaExpanded(value: Boolean, animate: Boolean) {
        if (!floatingLock || value == mediaExpanded || mediaClosing) return
        if (!value) closeSeparateMedia?.let { it(animate) {}; return }
        val visual = animate && allowMediaMorph() && isAttachedToWindow && isLaidOut &&
            ValueAnimator.areAnimatorsEnabled()
        cancelPageAnimation()
        cancelReveal()
        if (!visual) {
            applyMediaExpanded(value)
            finishMediaCollapse()
            return
        }
        if (value) {
            // Resize to the full endpoint once, then reveal only the media pixels.
            (parent as? FloatingPileRows)?.beginMediaReflow(this)
            reveal = 0f
            applyMediaExpanded(true)
        } else {
            // Retain full layout while closing; shrink once at the very end.
            mediaClosing = true
        }
        val a = ValueAnimator.ofFloat(reveal, if (value) 1f else 0f)
        revealAnimator = a
        a.duration = Motion.ms(if (value) 260L else 220L)
        a.interpolator = PathInterpolator(.25f, .1f, .25f, 1f)
        a.addUpdateListener {
            if (revealAnimator === a) {
                reveal = it.animatedValue as Float
                invalidate()
            }
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (revealAnimator !== a) return
                revealAnimator = null
                reveal = 1f
                if (!value) {
                    (parent as? FloatingPileRows)?.beginMediaReflow(this@MediaPlayerView, atomicShrink = true)
                    mediaClosing = false
                    applyMediaExpanded(false)
                }
                invalidate()
                finishMediaCollapse()
            }
        })
        postOnAnimation {
            if (revealAnimator === a && isAttachedToWindow) a.start()
        }
    }

    private fun applyMediaExpanded(value: Boolean) {
        mediaExpanded = value
        mediaBody.visibility = if (value) VISIBLE else GONE
        actionPills.setExpandedMedia(value)
        actionPills.layoutParams = actionPills.layoutParams.apply {
            height = dp(if (value) FloatingActionPills.EXPANDED_HEADER_DP else FloatingActionPills.HEIGHT_DP)
        }
        pillGlyph.layoutParams = LayoutParams(if (value) 0 else dp(20), -1, if (value) 1f else 0f)
        pillPlay.visibility = if (value) GONE else VISIBLE
        youtubeButton.visibility = if (value) GONE else VISIBLE
        pillGlyph.expanded = value
        pillGlyph.contentDescription = if (value) "Collapse media player" else "Expand media player"
        mediaBar.contentDescription = if (value) "Collapse media player" else "Expand media player"
        updateMediaSurface()
        updateWave()
        requestLayout()
    }

    override fun draw(canvas: Canvas) {
        // Clip the whole media surface, including its background. The clip
        // grows upward from its fixed lower edge; no child requests layout.
        if (!floatingLock || !mediaExpanded || reveal >= 1f) {
            super.draw(canvas)
            return
        }
        val visible = dp(FloatingActionPills.HEIGHT_DP) +
            (height - dp(FloatingActionPills.HEIGHT_DP)).coerceAtLeast(0) * reveal
        val top = (height - visible).coerceAtLeast(0f)
        val radius = minOf(mediaRadius, visible / 2f, width / 2f)
        revealBounds.set(0f, top, width.toFloat(), height.toFloat())
        revealClip.rewind()
        revealClip.addRoundRect(revealBounds, radius, radius, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(revealClip)
        super.draw(canvas)
        mediaRim.draw(canvas, 0f, top, width.toFloat(), height.toFloat(), radius)
        canvas.restoreToCount(save)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (floatingLock && mediaExpanded && reveal >= 1f) {
            mediaRim.draw(canvas, 0f, 0f, width.toFloat(), height.toFloat(), mediaRadius)
        }
    }

    private fun mediaText(default: Int): Int = if (floatingLock) FloatingGlass.text(default) else default

    private fun updateMediaSurface() {
        if (!floatingLock) return
        val fg = mediaText(pal.text)
        val secondary = mediaText(pal.textSecondary)
        val colour = FloatingGlass.solidColour(pal.card)
        val glass = Prefs.floatingCardShape == 3
        val live = glass && FloatingGlass.liveEnabled()
        val state = "$mediaExpanded:$fg:$secondary:$colour:$glass:$live:${Prefs.floatingCardShape}:" +
            "${Prefs.floatingGlassIntensity}:${Prefs.floatingGlassTint}:${Prefs.floatingGlassColour}:" +
            "${Prefs.floatingBackgroundColour}:${Prefs.floatingGlassOpacity}:${Prefs.floatingEnhancedGlass}:" +
            "${Prefs.floatingLiveTint}:${Prefs.floatingLiveRim}:${Prefs.floatingSamsungStyle}"
        if (surfaceState == state) return
        surfaceState = state
        val radius = FloatingCardAppearance.radius(Prefs.floatingCardShape, dp(22).toFloat(),
            dp(30).toFloat(), dp(36).toFloat(), width, 0, true)
        mediaRadius = radius
        if (mediaExpanded) {
            // Same configured solid / glass / live-glass palette as floating
            // notification cards. Album art does not override the user's colour.
            background = when {
                live -> FloatingGlass.liveBackground(radius, fg, pal.ripple)
                glass -> FloatingGlass.background(radius, fg, pal.ripple)
                else -> Ui.pressable(colour, radius, pal.ripple)
            }
            mediaBar.background = null
            pillGlyph.ink = fg
        } else {
            background = null
            mediaBar.background = FloatingActionPills.surface(context)
            pillGlyph.ink = fg
        }
        title.setTextColor(fg)
        artist.setTextColor(secondary)
        sourceLabel.setTextColor(secondary)
        pageDots.ink = fg
        elapsed.setTextColor(secondary)
        total.setTextColor(secondary)
        val chip = if (glass || FloatingGlass.backgroundRgb() != null) FloatingGlass.chip(fg) else pal.chip
        for (button in listOf(prev, playPause, next)) button.imageTintList = ColorStateList.valueOf(fg)
        playPause.background = Ui.pressable(chip, dp(28).toFloat(), pal.ripple)
        for (button in listOf(rewindTen, forwardTen)) {
            button.ink = fg
            button.background = Ui.pressable(0, dp(22).toFloat(), pal.ripple)
        }
        (seek as? PixelMediaSeekBar)?.ink = fg
    }

    private fun updateWave() {
        if (!floatingLock) return
        val active = listening && playback?.state == PlaybackState.STATE_PLAYING &&
            content?.redacted == false
        pillGlyph.moving = active && !mediaExpanded
        actionPills.setPlaybackGlow(active && !mediaExpanded)
        (seek as? PixelMediaSeekBar)?.moving = active && mediaExpanded
    }

    /**
     * ViewGroup children (media buttons, artwork, titles) can consume DOWN before the
     * parent's OnTouchListener sees it. Track DOWN here and intercept only an actual
     * horizontal swipe; taps still go to children and the seek bar keeps its drag.
     */
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (floatingLock && mediaHeightChanging) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeDownX = event.rawX
                swipeDownY = event.rawY
                swipeInterceptArmed = !swipe.dismissing && canSwipe() && !touchesSeekBar(event) &&
                    (!floatingLock || (mediaExpanded && hitsFloatingMedia(event.rawX, event.rawY)))
                if (swipeInterceptArmed) swipe.onTouch(this, event)
            }
            MotionEvent.ACTION_MOVE -> {
                if (swipeInterceptArmed && canSwipe()) {
                    val dx = event.rawX - swipeDownX
                    val dy = event.rawY - swipeDownY
                    val slop = ViewConfiguration.get(context).scaledTouchSlop
                    if (abs(dx) > slop && abs(dx) > abs(dy) * 1.5f) return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> swipeInterceptArmed = false
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (floatingLock && mediaHeightChanging) return true
        return super.onTouchEvent(event)
    }

    private fun touchesSeekBar(event: MotionEvent): Boolean {
        if ((floatingLock && !mediaExpanded) || seekRow.visibility != VISIBLE || seek.visibility != VISIBLE || seek.width == 0) return false
        val screen = IntArray(2)
        seek.getLocationOnScreen(screen)
        return event.rawX >= screen[0] && event.rawX < screen[0] + seek.width &&
            event.rawY >= screen[1] && event.rawY < screen[1] + seek.height
    }

    /** Keep the manually selected app through notification refreshes.
     * All pages come from the already lock-policy-filtered list. */
    internal fun bindFloatingPlayers(defaultEntry: Entry, defaultContent: Content,
        pages: List<Pair<Entry, Content>>) {
        mediaPages = pages.filter { !it.second.redacted }
            .distinctBy { it.first.pkg }.sortedBy { it.first.pkg }
        if (pageAnimator != null && mediaPages.size < 2) cancelPageAnimation()
        val preferred = mediaPages.firstOrNull { it.first.key == manualMediaKey }
            ?: mediaPages.firstOrNull { mediaExpanded && it.first.key == entry?.key }
        if (mediaPages.none { it.first.key == manualMediaKey }) manualMediaKey = null
        val chosen = preferred ?: (defaultEntry to defaultContent)
        bind(chosen.first, chosen.second, preserveExpanded = preferred != null)
        updateSourceLabel()
    }

    internal fun switchFloatingPlayer(direction: Int): Boolean {
        if (!canSwitchFloatingPlayer || direction == 0) return false
        val current = mediaPages.indexOfFirst { it.first.key == entry?.key }
        if (current < 0) return false
        val next = MediaRefinements.pageIndex(current, direction, mediaPages.size)
        val (e, c) = mediaPages[next]
        if (c.redacted || (!e.isSample &&
                app.chronotif.LockPolicy.visibility(context, e) != app.chronotif.LockPolicy.Vis.SHOW)) return false
        swipe.abort(this)
        if (!ValueAnimator.areAnimatorsEnabled() || !isAttachedToWindow || width <= 0) {
            manualMediaKey = e.key
            bind(e, c, preserveExpanded = true)
            updateSourceLabel()
            return true
        }
        // Slide the media body, not the surrounding window or the lower rows.
        // Re-read the page after the outgoing animation so a removed/hidden
        // notification cannot be restored from a stale snapshot.
        val sign = if (direction > 0) 1f else -1f
        val travel = minOf(width * .35f, dp(120).toFloat())
        val a = ValueAnimator.ofFloat(0f, 1f)
        pageAnimator = a
        a.duration = Motion.ms(280L)
        var switched = false
        a.addUpdateListener {
            if (pageAnimator !== a) return@addUpdateListener
            val f = it.animatedValue as Float
            if (f < .4f) {
                mediaBody.translationX = -sign * travel * (f / .4f)
                mediaBody.alpha = 1f - f / .4f
            } else {
                if (!switched) {
                    switched = true
                    val live = mediaPages.firstOrNull { page -> page.first.key == e.key && !page.second.redacted }
                    if (live == null || (!live.first.isSample &&
                            app.chronotif.LockPolicy.visibility(context, live.first) != app.chronotif.LockPolicy.Vis.SHOW)) {
                        cancelPageAnimation()
                        return@addUpdateListener
                    }
                    (parent as? FloatingPileRows)?.beginMediaReflow(this)
                    manualMediaKey = live.first.key
                    bind(live.first, live.second, preserveExpanded = true)
                    updateSourceLabel()
                }
                val part = ((f - .4f) / .6f).coerceIn(0f, 1f)
                mediaBody.translationX = sign * travel * (1f - part)
                mediaBody.alpha = part
            }
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (pageAnimator === a) cancelPageAnimation()
            }
        })
        a.start()
        return true
    }

    private fun cancelPageAnimation() {
        val old = pageAnimator
        pageAnimator = null
        old?.cancel()
        mediaBody.translationX = 0f
        mediaBody.alpha = 1f
    }

    private fun updateSourceLabel() {
        if (!floatingLock) return
        val index = mediaPages.indexOfFirst { it.first.key == entry?.key }
        val visible = mediaPages.size > 1 && index >= 0 && content?.redacted == false
        sourceLabel.visibility = if (visible) VISIBLE else GONE
        pageDots.visibility = if (visible) VISIBLE else GONE
        pageDots.bind(if (visible) mediaPages.size else 0, index)
        if (visible) setMediaText(sourceLabel,
            "${content?.appName?.toString().orEmpty()}  •  ${index + 1}/${mediaPages.size}")
        else setMediaText(sourceLabel, "")
    }

    fun bind(e: Entry, c: Content, preserveExpanded: Boolean = false) {
        if (entry?.key != e.key) {
            swipe.reset(this)
            if (!preserveExpanded || c.redacted || content?.redacted != false) collapseFloatingMedia()
        }
        if (floatingLock && c.redacted && content?.redacted != true) collapseFloatingMedia()
        if (entry?.n !== e.n) playSignal = null
        entry = e
        content = c
        val token = MediaDismiss.mediaToken(e.n)
        if (controller?.sessionToken != token) {
            pendingSeekAt = 0L
            if (listening) controller?.unregisterCallback(callback)
            controller = token?.let { runCatching { MediaController(context, it) }.getOrNull() }
            if (listening) controller?.registerCallback(callback)
            // The same session keeps these current through its callback.
            readSession()
        }
        refresh()
    }

    private fun readSession() {
        playback = controller?.playbackState
        meta = controller?.metadata
    }

    /**
     * Seen or not, counting its window and every parent: a closed Panel is kept but hidden
     * (ADR 0009) and never detaches this view, and the lock screen's window hides when the
     * screen goes off. Hidden, the player stops its ticker and its session callback.
     */
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) listen() else stopListening()
    }

    override fun onDetachedFromWindow() {
        stopListening()
        animate().cancel()
        alpha = 1f
        cancelReveal()
        cancelPageAnimation()
        if (afterMediaCollapse != null) {
            if (mediaExpanded) applyMediaExpanded(false)
            finishMediaCollapse()
        }
        super.onDetachedFromWindow()
    }

    private fun listen() {
        if (listening) return
        listening = true
        controller?.registerCallback(callback)
        // What changed while it was hidden.
        readSession()
        refresh()
    }

    private fun stopListening() {
        if (!listening) return
        listening = false
        controller?.unregisterCallback(callback)
        removeCallbacks(ticker)
        updateWave()
    }

    /** For tests: whether the session callback and ticker are running. */
    internal val isListening get() = listening

    private fun refresh() {
        val e = entry ?: return
        val c = content ?: return
        val meta = meta
        val redacted = c.redacted

        val appIcon = Apps.icon(context, e)
        if (badge.drawable !== appIcon) badge.setImageDrawable(appIcon)
        val bitmap = if (redacted) null else meta?.let(::artBitmap)
        val artwork = if (redacted) null else bitmap?.let { keep(it) } ?: Apps.largeIcon(context, e)?.let { keep(it) }
        if (artwork == null) { this.artwork = null; artSource = null }
        val displayArt = artwork ?: appIcon
        if (art.drawable !== displayArt) art.setImageDrawable(displayArt)
        badge.visibility = if (artwork != null) VISIBLE else GONE
        if (floatingLock) updateMediaSurface()

        val track = if (redacted) c.appName else meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?.takeIf { it.isNotBlank() } ?: c.title
        val by = if (redacted) null else meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?.takeIf { it.isNotBlank() } ?: c.text
        setMediaText(title, track)
        setMediaText(artist, by)
        artist.visibility = if (!by.isNullOrEmpty()) VISIBLE
            else if (floatingLock && !redacted) INVISIBLE else GONE

        bindControls(e)

        val duration = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        seekRow.visibility = if (duration > 0 && !redacted) VISIBLE
            else if (floatingLock && !redacted) INVISIBLE else GONE
        val max = duration.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (seek.max != max) seek.max = max
        seek.isEnabled = (playback?.actions ?: 0L) and PlaybackState.ACTION_SEEK_TO != 0L
        setMediaText(total, clock(duration))
        tick()

        removeCallbacks(ticker)
        if (playing() && listening) postDelayed(ticker, 1000)
        updateWave()
    }

    private fun updateShortcutIcons() {
        MediaAppShortcuts.updateButton(context, pillPlay, MediaAppShortcuts.Target.MUSIC)
        MediaAppShortcuts.updateButton(context, youtubeButton, MediaAppShortcuts.Target.YOUTUBE)
    }

    private fun bindControls(e: Entry) {
        val ctl = controller
        if (floatingLock) {
            updateShortcutIcons()
            pillPlay.setOnClickListener {
                MediaAppShortcuts.toggle(context, MediaAppShortcuts.Target.MUSIC)
                postDelayed({ if (isAttachedToWindow) updateShortcutIcons() }, 350L)
            }
            enable(pillPlay, true)
        }
        if (ctl == null) {
            // Keep unchanged notification action views attached.
            if (!sessionControlsBuilt && fallbackNotification === e.n) return
            controls.removeAllViews()
            sessionControlsBuilt = false
            fallbackNotification = e.n
            // No session to drive: offer the notification's own actions, as icons.
            e.n.actions.orEmpty().take(5).forEachIndexed { i, a ->
                controls.addView(ImageView(context).apply {
                    setImageDrawable(Apps.actionIcon(context, a))
                    imageTintList = ColorStateList.valueOf(mediaText(pal.text))
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    background = Ui.pressable(0, dp(22).toFloat(), pal.ripple)
                    contentDescription = a.title
                    setOnClickListener { cb.onAction(e, e.key, i) }
                }, Ui.lp(dp(44), dp(44)).apply { marginStart = dp(8); marginEnd = dp(8) })
            }
            controls.visibility = if (controls.childCount > 0) VISIBLE else GONE
            return
        }
        controls.visibility = VISIBLE
        val rebuild = !sessionControlsBuilt
        if (rebuild) {
            controls.removeAllViews()
            sessionControlsBuilt = true
            fallbackNotification = null
        }
        val actions = playback?.actions ?: 0L
        val playing = playing()
        playPause.setImageResource(if (playing) R.drawable.ic_media_pause else R.drawable.ic_media_play)
        playPause.contentDescription = context.getString(if (playing) R.string.media_pause else R.string.media_play)
        playPause.setOnClickListener {
            if (playing()) ctl.transportControls.pause() else ctl.transportControls.play()
        }
        prev.setOnClickListener { ctl.transportControls.skipToPrevious() }
        next.setOnClickListener { ctl.transportControls.skipToNext() }
        enable(prev, actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L)
        enable(next, actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L)
        if (rebuild) controls.addView(prev, Ui.lp(dp(44), dp(44)))
        if (floatingLock) {
            val canSeek = content?.redacted == false &&
                (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L) > 0L &&
                actions and PlaybackState.ACTION_SEEK_TO != 0L
            for (button in listOf(rewindTen, forwardTen)) {
                button.isEnabled = canSeek
                button.alpha = if (canSeek) 1f else .35f
            }
            rewindTen.setOnClickListener { seekRelative(-10_000L) }
            forwardTen.setOnClickListener { seekRelative(10_000L) }
            if (rebuild) {
                controls.addView(rewindTen, Ui.lp(dp(44), dp(44)))
                controls.addView(playPause, Ui.lp(dp(56), dp(56)).apply { marginStart = dp(4); marginEnd = dp(4) })
                controls.addView(forwardTen, Ui.lp(dp(44), dp(44)))
            }
        } else if (rebuild) {
            controls.addView(playPause, Ui.lp(dp(56), dp(56)).apply { marginStart = dp(28); marginEnd = dp(28) })
        }
        if (rebuild) controls.addView(next, Ui.lp(dp(44), dp(44)))
    }

    private fun seekRelative(delta: Long) {
        val ctl = controller ?: return
        val state = playback ?: return
        val duration = seek.max.toLong()
        if (content?.redacted != false || duration <= 0 ||
            state.actions and PlaybackState.ACTION_SEEK_TO == 0L) return
        val now = SystemClock.elapsedRealtime()
        val position = if (pendingSeekAt != 0L && now - pendingSeekAt < 1500L) pendingSeekPosition
            else currentPosition(state, now, duration)
        val target = MediaRefinements.relativePosition(position, delta, duration)
        if (runCatching { ctl.transportControls.seekTo(target) }.isSuccess) {
            pendingSeekPosition = target
            pendingSeekAt = now
            seek.progress = target.toInt()
            elapsed.text = clock(target)
        }
    }

    private fun currentPosition(state: PlaybackState, now: Long, duration: Long): Long {
        var position = state.position
        if (state.state == PlaybackState.STATE_PLAYING && state.lastPositionUpdateTime > 0) {
            position += ((now - state.lastPositionUpdateTime) * state.playbackSpeed).toLong()
        }
        return position.coerceIn(0, duration.coerceAtLeast(0))
    }

    /** Moves the seek bar along without re-reading everything else. */
    private fun tick() {
        if (seeking) return
        val state = playback ?: return
        val duration = seek.max.toLong()
        val now = SystemClock.elapsedRealtime()
        if (pendingSeekAt != 0L && now - pendingSeekAt < 1500L) return
        pendingSeekAt = 0L
        val position = currentPosition(state, now, duration)
        seek.progress = position.toInt()
        setMediaText(elapsed, clock(position))
    }

    private fun playing(): Boolean = when (playback?.state) {
        PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING -> true
        else -> false
    }

    private fun artBitmap(meta: MediaMetadata): Bitmap? =
        meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

    /**
     * Keeps [artwork] the same object while the picture is the same: sessions hand out a fresh
     * copy of the bitmap with every update, and the lock-screen view redraws its backdrop on change.
     */
    private fun keep(source: Any): Drawable {
        val old = artSource
        val same = old === source || (old is Bitmap && source is Bitmap && !old.isRecycled &&
            old.width == source.width && old.height == source.height && old.sameAs(source))
        if (!same || artwork == null) {
            artSource = source
            artwork = if (source is Bitmap) BitmapDrawable(resources, source) else source as Drawable
        }
        return artwork!!
    }

    /**
     * How much of the player the lock-screen view's large artwork stands in for: at 1 the
     * thumbnail is hidden and the titles move into its place, at 0 the player looks as usual.
     */
    fun feature(f: Float) {
        artBox.alpha = if (f > 0f) 0f else 1f
        texts.translationX = -f * (artBox.width + dp(14)) * (if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1)
    }

    private fun control(icon: Int, label: Int, size: Int) = ImageView(context).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(pal.text)
        val pad = dp(if (size > 44) 14 else 10)
        setPadding(pad, pad, pad, pad)
        background = Ui.pressable(if (size > 44) pal.chip else 0, dp(size / 2).toFloat(), pal.ripple)
        contentDescription = context.getString(label)
    }

    private fun enable(v: ImageView, on: Boolean) {
        v.isEnabled = on
        v.alpha = if (on) 1f else 0.35f
    }

    private fun clock(ms: Long) = DateUtils.formatElapsedTime(ms / 1000)

    // Do not restart TextView layout for an identical metadata update.
    private fun setMediaText(view: TextView, value: CharSequence?) {
        val text = value ?: ""
        if (!TextUtils.equals(view.text, text)) view.text = text
    }
}


/** Draw at dp sizes, not font-glyph sizes: no clipping on large-font devices. */
internal class MediaPillGlyph(context: Context) : android.view.View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    var ink: Int = Color.WHITE
        set(value) { field = value; invalidate() }
    var moving = false
        set(value) { if (field != value) { field = value; invalidate() } }
    var expanded = false
        set(value) { field = value; invalidate() }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Compact expansion keeps its existing tap and swipe handlers,
        // but no chevron is drawn. The full player retains its collapse glyph.
        if (!expanded) return
        val d = resources.displayMetrics.density
        val cy = height / 2f
        paint.color = ink
        paint.strokeWidth = 2.2f * d
        val cx = width / 2f
        val sign = if (expanded) 1f else -1f
        canvas.drawLine(cx - 6*d, cy - sign * 3*d, cx, cy + sign * 3*d, paint)
        canvas.drawLine(cx, cy + sign * 3*d, cx + 6*d, cy - sign * 3*d, paint)
    }
}

/** Media-only cosmetic rim. Draw above children so the background, glass
 * effects and swipe overlay remain untouched and the outer stroke stays fixed. */
internal class MediaSurfaceOutline(context: Context) {
    private val stroke = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        color = 0x668F8F8F
    }
    private val rect = RectF()

    fun draw(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, radius: Float,
        glow: Boolean = false) {
        if (right - left <= stroke || bottom - top <= stroke) return
        // Thin nested strokes give a subtle inner glow without blur layers,
        // frame scheduling, new bounds or layout invalidations.
        fun ring(width: Float, colour: Int) {
            val inset = width / 2f
            if (right - left <= width || bottom - top <= width) return
            paint.strokeWidth = width
            paint.color = colour
            rect.set(left + inset, top + inset, right - inset, bottom - inset)
            val r = (radius - inset).coerceIn(0f, minOf(rect.width(), rect.height()) / 2f)
            canvas.drawRoundRect(rect, r, r, paint)
        }
        if (glow) {
            ring(stroke * 6f, 0x2861D8C8)
            ring(stroke * 4f, 0x6661D8C8)
            ring(stroke * 2f, 0xFF8BFFF0.toInt())
        } else ring(stroke, 0x668F8F8F)
    }
}

/** Actual source count, fixed-size indicators; no layout animation or text reflow. */
private class MediaPageDots(context: Context) : android.view.View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var count = 0
    private var selected = -1
    var ink = Color.WHITE
        set(value) { if (field != value) { field = value; invalidate() } }

    fun bind(count: Int, selected: Int) {
        if (this.count == count && this.selected == selected) return
        this.count = count
        this.selected = selected
        contentDescription = if (count > 1) "Media source ${selected + 1} of $count" else null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (count < 2) return
        val d = resources.displayMetrics.density
        val step = 11f * d
        val start = (width - (count - 1) * step) / 2f
        for (i in 0 until count) {
            paint.color = ink
            paint.alpha = if (i == selected) 255 else 90
            canvas.drawCircle(start + step * i, height / 2f, if (i == selected) 3f*d else 2.5f*d, paint)
        }
    }
}

/** Native SeekBar touch, accessibility and seek callbacks; only the painted track is replaced. */
private class PixelMediaSeekBar(context: Context) : SeekBar(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val path = Path()
    var ink: Int = Color.WHITE
        set(value) { field = value; invalidate() }
    var moving = false
        set(value) { if (field != value) { field = value; invalidate() } }
    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        val left = paddingLeft.toFloat()
        val right = (width - paddingRight).toFloat()
        val center = height / 2f
        val end = left + (right-left) * (if (max > 0) progress.toFloat()/max else 0f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.6f * density
        paint.color = (ink and 0xFFFFFF) or 0x55000000
        canvas.drawLine(end, center, right, center, paint)
        paint.color = ink
        paint.strokeWidth = 2.8f * density
        val phase = (SystemClock.uptimeMillis() % 1400L) / 1400.0 * 2.0 * Math.PI
        path.reset()
        path.moveTo(left, center)
        var x = left
        while (x < end) {
            val edge = minOf(1f, (x-left)/(6*density), (end-x)/(6*density)).coerceAtLeast(0f)
            val offset = if (moving) (sin((x-left)/(4*density) - phase) * 2.8 * density * edge).toFloat() else 0f
            path.lineTo(x, center+offset)
            x += 2*density
        }
        path.lineTo(end, center)
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(end-2*density, center-7*density, end+2*density, center+7*density, 2*density, 2*density, paint)
        if (moving && isShown && windowVisibility == VISIBLE) postInvalidateDelayed(32L)
    }
}


/** The full safe window is available only for an explicitly opened media row. */
internal object FloatingMediaViewport {
    fun cap(maxHeight: Int, collapsedHeight: Int, stackExpanded: Boolean,
        mediaOpen: Boolean, transitionCap: Int?): Int =
        if (stackExpanded || mediaOpen) minOf(maxHeight, transitionCap ?: maxHeight)
        else collapsedHeight

    fun room(maxHeight: Int, rowsHeight: Int, playerHeight: Int, scrolled: Boolean): Int =
        if (scrolled) 0 else (maxHeight - (rowsHeight - playerHeight).coerceAtLeast(0)).coerceAtLeast(0)
}


/** Seek controls use the existing Android media session, not notification actions. */
private class MediaTimeSkipView(context: Context, private val forward: Boolean) : android.view.View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arrow = Path()
    var ink: Int = Color.WHITE
        set(value) { field = value; invalidate() }

    init {
        contentDescription = if (forward) "Forward 10 seconds" else "Rewind 10 seconds"
        isFocusable = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = resources.displayMetrics.density
        val x = width / 2f
        val y = height / 2f
        val r = 10f * d
        paint.color = ink
        paint.strokeWidth = 1.8f * d
        paint.strokeCap = Paint.Cap.ROUND
        paint.style = Paint.Style.STROKE
        val saved = canvas.save()
        if (!forward) canvas.scale(-1f, 1f, x, y)
        // Clockwise arc ends at the top, tangent pointing right.
        // Mirror the entire arrow for rewind, never the numeral.
        canvas.drawArc(x-r, y-r, x+r, y+r, -48f, 318f, false, paint)
        arrow.reset()
        arrow.moveTo(x-4*d, y-r-4*d)
        arrow.lineTo(x, y-r)
        arrow.lineTo(x-4*d, y-r+4*d)
        canvas.drawPath(arrow, paint)
        canvas.restoreToCount(saved)
        paint.style = Paint.Style.FILL
        paint.textSize = 9f*d
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("10", x, y-(paint.ascent()+paint.descent())/2f, paint)
    }
}

internal object MediaRefinements {
    fun relativePosition(position: Long, delta: Long, duration: Long): Long =
        (position.coerceIn(0L, duration.coerceAtLeast(0L)) + delta).coerceIn(0L, duration.coerceAtLeast(0L))

    fun pageIndex(current: Int, direction: Int, count: Int): Int =
        if (count <= 0) 0 else ((current + (if (direction < 0) -1 else 1)) % count + count) % count

    fun sidewaysSwipe(dx: Float, dy: Float, threshold: Float): Boolean =
        abs(dx) >= threshold && abs(dx) > abs(dy) * 1.5f

    const val MEDIA_SIDE_COMMIT_DP = 48
    const val MEDIA_DOWN_COMMIT_DP = 36
    const val MEDIA_DOWN_CLAIM_DP = 20
    const val MEDIA_UP_CLAIM_DP = 24
    const val MEDIA_UP_COMMIT_DP = 32

    fun upwardSwipe(dx: Float, dy: Float, threshold: Float): Boolean =
        downwardSwipe(dx, -dy, threshold)

    fun downwardSwipe(dx: Float, dy: Float, threshold: Float): Boolean =
        dy >= threshold && dy > abs(dx) * 1.8f
}
