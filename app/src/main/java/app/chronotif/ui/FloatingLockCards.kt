// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import app.chronotif.Prefs
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.animation.ValueAnimator
import android.view.ViewTreeObserver
import android.widget.Toast
import app.chronotif.CardSource
import app.chronotif.FingerprintSensor
import app.chronotif.LockPolicy
import app.chronotif.NotifStore
import app.chronotif.R
import kotlin.math.abs

/** A bounded, non-focusable card window, never a replacement keyguard. */
internal class FloatingLockCards(private val service: AccessibilityService) : NotifList.Host {
    override val context: Context = ContextThemeWrapper(service, R.style.Theme_Chronotif_Lock)
    private val wm = service.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var panel: CardScroll? = null
    private var stackWindow: StableStackWindow? = null
    private var list: NotifList? = null
    private var ownUiClear = true
    private var nativeShadeOpen = false
    private var credentialActive = false
    private var confirmedPin = false
    private var credentialResumeExpanded: Boolean? = null
    private var credentialIcons: LinearLayout? = null
    private var credentialIconTokens = emptyList<String>()
    val hasNormalPanel: Boolean get() = panel != null
    // Preserve only the outer layout choice, not notification content or
    // stale views, while yielding both windows to the native shade.
    private var shadeResumeExpanded: Boolean? = null
    private var observing = false
    private var listening = false
    private var expanded = false
    private var folding = false
    private var activeGeometry: FloatingCardGeometry.Bounds? = null
    private var rowsView: LinearLayout? = null
    private val source = CardSource.Real
    // Running notifications can update their content many times without
    // changing the compact front, badge or visible section membership.
    private data class CompactSignature(val ordinary: List<app.chronotif.Entry>,
        val visible: List<Pair<String, LockPolicy.Vis>>)
    private var compactSignature: CompactSignature? = null
    private var foldIdleSince = 0L
    private var foldTarget: Boolean? = null
    private var mediaAfterFold: MediaPlayerView? = null
    private var mediaStackPending = false

    // The compact stack window never grows or contracts for the expanded
    // player. A second, exactly bounded window is present only while open.
    private class MediaPopup(val owner: MediaPlayerView, val player: MediaPlayerView,
        val root: MediaPopupFrame, val anchorBottom: Int, val observer: ViewTreeObserver) {
        var closing = false
        var guard: ViewTreeObserver.OnPreDrawListener? = null
        val closed = ArrayList<() -> Unit>()
    }
    private var mediaPopup: MediaPopup? = null
    private val mediaAnchorLocation = IntArray(2)

    private fun showSeparateMedia(owner: MediaPlayerView): Boolean {
        if (!allowed() || folding || owner.parent !== rowsView || !owner.isShown || owner.width <= 0) return false
        if (mediaPopup != null) return mediaPopup?.owner === owner
        val g = activeGeometry ?: return false
        val host = panel ?: return false
        owner.getLocationOnScreen(mediaAnchorLocation)
        val bottom = mediaAnchorLocation[1] + owner.height
        // The compact row must be completely visible. Never put a window
        // over the reserved status/fingerprint regions or outside the host.
        host.getLocationOnScreen(mediaAnchorLocation)
        if (bottom - owner.height < maxOf(g.top, mediaAnchorLocation[1]) ||
                bottom > minOf(g.bottom, mediaAnchorLocation[1] + host.height)) return false
        val player = owner.createSeparateMedia(owner.width, bottom - g.top) ?: return false
        val height = player.measuredHeight
        val top = MediaPopupGeometry.top(g.top, g.bottom, bottom, height) ?: return false
        val root = MediaPopupFrame(context, player)
        val p = params(owner.width, height, top, "Chronotif expanded media player")
        val popup = MediaPopup(owner, player, root, bottom, host.viewTreeObserver)
        player.closeSeparateMedia = { animate, done -> closeMediaPopup(animate, done) }
        try {
            // Reuse the existing authorized overlay type and flags, without
            // a larger touchable region, new permissions or any keyguard changes.
            player.alpha = 0f
            player.translationY = service.dp(10).toFloat()
            wm.addView(root, p)
            mediaPopup = popup
            owner.visibility = View.INVISIBLE
            val guard = ViewTreeObserver.OnPreDrawListener {
                if (mediaPopup === popup) {
                    if (!allowed() || owner.parent !== rowsView || !owner.isAttachedToWindow) {
                        closeMediaPopup(false)
                    } else {
                        owner.getLocationOnScreen(mediaAnchorLocation)
                        if (mediaAnchorLocation[1] + owner.height != popup.anchorBottom)
                            closeMediaPopup(false)
                    }
                }
                true
            }
            popup.guard = guard
            popup.observer.addOnPreDrawListener(guard)
            if (ValueAnimator.areAnimatorsEnabled()) {
                player.animate().alpha(1f).translationY(0f).setDuration(Motion.ms(240L))
                    .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            } else {
                player.alpha = 1f
                player.translationY = 0f
            }
            return true
        } catch (_: RuntimeException) {
            if (mediaPopup === popup) closeMediaPopup(false)
            else {
                player.closeSeparateMedia = null
                runCatching { wm.removeViewImmediate(root) }
                owner.visibility = View.VISIBLE
            }
            return false
        }
    }

    private fun syncMediaPopup() {
        val popup = mediaPopup ?: return
        if (!allowed() || popup.owner.parent !== rowsView ||
                !popup.owner.syncSeparateMedia(popup.player)) {
            closeMediaPopup(false)
        }
    }

    private fun closeMediaPopup(animate: Boolean, done: () -> Unit = {}) {
        val popup = mediaPopup ?: run { done(); return }
        popup.closed += done
        if (popup.closing && animate) return
        popup.closing = true
        popup.player.animate().withEndAction(null).cancel()
        fun finish() {
            if (mediaPopup !== popup) return
            mediaPopup = null
            popup.guard?.let { if (popup.observer.isAlive) popup.observer.removeOnPreDrawListener(it) }
            popup.player.closeSeparateMedia = null
            // Hide the independent surface before detaching; the already
            // measured compact row returns at exactly its original coordinates.
            popup.root.visibility = View.INVISIBLE
            if (popup.owner.parent === rowsView) popup.owner.visibility = View.VISIBLE
            runCatching { wm.removeViewImmediate(popup.root) }
            val callbacks = popup.closed.toList()
            popup.closed.clear()
            main.post { callbacks.forEach { it() } }
        }
        if (!animate || !allowed() || !ValueAnimator.areAnimatorsEnabled() ||
                !popup.root.isAttachedToWindow) {
            finish()
        } else {
            // Fade only media; the notification stack itself never animates.
            if (popup.owner.parent === rowsView) popup.owner.visibility = View.VISIBLE
            popup.player.animate().alpha(0f).translationY(service.dp(10).toFloat())
                .setDuration(Motion.ms(200L))
                .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
                .withEndAction { finish() }.start()
        }
    }

    private fun compactSignature(): CompactSignature {
        val entries = source.visible().filterNot(NotifStore::isFloatingChargingHidden)
        val policy = LockPolicy.Snapshot(context)
        val visible = entries.map { it.key to LockPolicy.visibility(it, policy) }
            .filter { it.second != LockPolicy.Vis.HIDE }
        val keys = visible.mapTo(HashSet()) { it.first }
        return CompactSignature(entries.filter {
            it.key in keys && it.kind != app.chronotif.core.Kind.RUNNING
        }, visible)
    }

    private val changed: () -> Unit = {
        if (credentialActive) {
            updateCredentialIcons()
        } else if (allowed()) {
            val cards = list
            if (cards == null) refresh(ownUiClear)
            else {
                // Never delay removals or privacy/redaction changes. Keep the
                // compact measurement for ordinary Running content-only updates.
                val signature = compactSignature()
                if (compactSignature != signature) panel?.transition?.invalidateCompactHeight()
                compactSignature = signature
                cards.render()
                syncMediaPopup()
                if (rowsView?.childCount == 0) closePanel()
            }
        } else if (nativeShadeOpen && ownUiClear) closePanel() else hideAll()
    }
    private val privacyObserver = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) { hideAll(); refresh(ownUiClear) }
    }
    private val watchdog = object : Runnable {
        override fun run() {
            if (!allowed()) hideAll()
            else if (panel != null) {
                val now = android.os.SystemClock.uptimeMillis()
                val v = panel
                if (folding && v != null) {
                    if (v.hasLiveDrag()) {
                        foldIdleSince = now
                        v.recoverLostRelease(now)
                    } else if (FloatingFoldRecovery.stuck(now - foldIdleSince)) {
                        // Finish the accepted endpoint, or restore the current
                        // logical layout when no endpoint was committed.
                        val endpoint = v.recoverTransition() ?: foldTarget
                        folding = false
                        foldTarget = null
                        list?.suspendFloatingMotion(false)
                        if (endpoint != null && endpoint != expanded) applyExpanded(endpoint, false)
                        list?.render()
                        if (rowsView?.childCount == 0) closePanel()
                        else {
                            v.requestLayout()
                            stackWindow?.requestLayout()
                            finishMediaRoomRequest()
                        }
                    }
                }
                if (panel != null) main.postDelayed(this, 250L)
            }
        }
    }
    private fun allowed() = !nativeShadeOpen && !credentialActive && baseAllowed()

    private fun closeCredentialIcons() {
        credentialIcons?.let { view ->
            view.visibility = View.INVISIBLE
            runCatching { wm.removeViewImmediate(view) }
        }
        credentialIcons = null
        credentialIconTokens = emptyList()
    }

    /** The credential surface never receives touches, focus, text or actions.
     * Render only existing privacy-permitted notification glyphs; no screen
     * inspection, keypad coordinates, credentials or input observation. */
    private fun updateCredentialIcons() {
        if (!credentialActive || !confirmedPin || !Prefs.floatingPinIcons ||
            nativeShadeOpen || credentialResumeExpanded == null || !baseAllowed()) {
            closeCredentialIcons()
            return
        }
        val g = geometry() ?: run { closeCredentialIcons(); return }
        val h = service.dp(24)
        val y = g.top + service.dp(4)
        // A conservative upper strip, outside the status/cutout inset.
        // If even that strip does not fit well above the main screen area,
        // show nothing. Never guess a keypad location or expand the window.
        if (y < 0 || y + h > minOf(g.bottom, g.screenHeight / 5)) {
            closeCredentialIcons()
            return
        }
        val policy = LockPolicy.Snapshot(context)
        val eligible = source.visible().filterNot(NotifStore::isFloatingChargingHidden)
            .filter { !it.isSample && LockPolicy.visibility(it, policy) == LockPolicy.Vis.SHOW &&
                (it.kind != app.chronotif.core.Kind.MEDIA || Prefs.floatingLockMedia) }
            .sortedByDescending { it.alertTime }.distinctBy { it.pkg }
        val icons = eligible.mapNotNull { entry ->
            val icon = entry.n.smallIcon ?: return@mapNotNull null
            val glyph = runCatching { icon.loadDrawable(context)?.mutate() }.getOrNull()
                ?: return@mapNotNull null
            glyph.setTint(Color.WHITE)
            (entry.appId + "|" + icon.toString()) to glyph
        }.take(6)
        val pad = service.dp(6)
        val step = service.dp(20)
        val w = pad * 2 + icons.size * step
        if (icons.isEmpty() || w > g.width) { closeCredentialIcons(); return }
        val tokens = icons.map { it.first }
        if (credentialIcons != null && tokens == credentialIconTokens) return
        closeCredentialIcons()
        val strip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(pad, 0, pad, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            isClickable = false
            isFocusable = false
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = h / 2f
                setColor(0xD9363636.toInt())
            }
            for ((_, icon) in icons) {
                addView(android.widget.ImageView(context).apply {
                    setImageDrawable(icon)
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    setPadding(service.dp(3), service.dp(3), service.dp(3), service.dp(3))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(step, h))
            }
        }
        val p = params(w, h, y, "Chronotif credential icons").apply {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        try {
            wm.addView(strip, p)
            credentialIcons = strip
            credentialIconTokens = tokens
        } catch (_: RuntimeException) {
            runCatching { wm.removeViewImmediate(strip) }
        }
    }

    private fun baseAllowed() = ownUiClear &&
        service.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT &&
        service.getSystemService(PowerManager::class.java).isInteractive &&
        Settings.canDrawOverlays(service) && LockPolicy.allowsFloatingCards(service)

    // Leave the top/status bar and entire lower fingerprint/shortcut region to SystemUI.
    private fun geometry(): FloatingCardGeometry.Bounds? {
        val b = wm.currentWindowMetrics.bounds
        val statusTop = wm.currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.displayCutout()).top
        val navBottom = wm.currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars() or android.view.WindowInsets.Type.displayCutout()).bottom
        return FloatingCardGeometry.calculate(b.width(), b.height(), service.dp(12),
            FingerprintSensor.positionedTop(service), statusTop, navBottom, Prefs.floatingCardLift)
            ?.let { it.copy(width = FloatingCardAppearance.panelWidth(b.width(), it.width,
                Prefs.floatingSamsungStyle, Prefs.floatingCardShape,
                service.dp(FloatingCardAppearance.shadowGutter(Prefs.floatingCardDepth)))) }
    }
    fun recheckWake(refresh: () -> Unit) {
        main.removeCallbacksAndMessages(WAKE_TOKEN)
        for (delay in listOf(150L, 500L, 1200L)) {
            main.postAtTime({ refresh() }, WAKE_TOKEN, android.os.SystemClock.uptimeMillis() + delay)
        }
    }
    fun refresh(noOwnUi: Boolean, shadeOpen: Boolean = nativeShadeOpen,
        credential: Boolean = credentialActive, pin: Boolean = confirmedPin) {
        ownUiClear = noOwnUi
        nativeShadeOpen = shadeOpen
        val wasCredential = credentialActive
        credentialActive = credential
        confirmedPin = pin && credential
        if (!wasCredential && credential && panel != null)
            credentialResumeExpanded = foldTarget ?: expanded
        if (wasCredential && !credential) {
            closeCredentialIcons()
            if (credentialResumeExpanded != null) shadeResumeExpanded = credentialResumeExpanded
            credentialResumeExpanded = null
        }
        if (!listening) {
            source.addListener(changed)
            listening = true
        }
        if (!baseAllowed()) { hideAll(); return }
        if (credentialActive) {
            // Close the original interactive card and separate media surfaces
            // before considering an independent, untouchable icon strip.
            if (panel != null) closePanel()
            updateCredentialIcons()
            return
        }
        if (nativeShadeOpen) {
            if (panel != null) shadeResumeExpanded = foldTarget ?: expanded
            closePanel()
            return
        }
        if (panel != null && geometry() == activeGeometry) return
        if (panel != null) closePanel()
        try {
            if (!observing) {
                for (key in listOf("lock_screen_show_notifications", "lock_screen_allow_private_notifications")) {
                    service.contentResolver.registerContentObserver(Settings.Secure.getUriFor(key), false, privacyObserver)
                }
                observing = true
            }
            showStack()
        } catch (_: RuntimeException) { hideAll() }
    }
    private fun params(w: Int, h: Int, y: Int, name: String) =
        WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            this.y = y
            title = name
            setFitInsetsTypes(0)
        }
    private fun showStack() {
        if (!allowed()) { hideAll(); return }
        val g = geometry() ?: return
        // Read once on creation. Live refreshes must not override the user's
        // manual collapse/expansion during the lifetime of this overlay.
        expanded = shadeResumeExpanded ?: !Prefs.floatingStartInMainStack
        shadeResumeExpanded = null
        val shadowGutter = FloatingCardAppearance.shadowGutter(Prefs.floatingCardDepth)
        val rows = FloatingPileRows(context).apply {
            orientation = LinearLayout.VERTICAL
            // Keep shadows inside the existing safe window. Never extend its lower bound.
            if (shadowGutter > 0) {
                clipChildren = false
                clipToPadding = false
            }
            val side = if (Prefs.floatingSamsungStyle) 0
                else FloatingCardAppearance.glassSidePadding(wm.currentWindowMetrics.bounds.width(),
                    service.dp(shadowGutter))
            setPadding(side, service.dp(maxOf(4, shadowGutter)), side, service.dp(shadowGutter))
            setBackgroundColor(Color.TRANSPARENT)
        }
        val scroll = CardScroll(context, g.bottom - g.top, g.collapsedHeight, { expanded },
            { detail -> setExpanded(true, detail) }, { setExpanded(false) }, { folding },
            { opening -> beginInteractiveStack(opening) },
            { id, closing, detailId -> allowed() && expanded && !folding && mediaPopup == null &&
                list?.beginFloatingGroupDrag(id, closing, detailId) == true },
            { id -> list?.floatingGroupDragRows(id).orEmpty() },
            { id, commit -> list?.finishFloatingGroupDrag(id, commit) },
            { list?.hasOpenFloatingSubstack() != false }).apply {
            setBackgroundColor(Color.TRANSPARENT)
            if (shadowGutter > 0) clipToPadding = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(rows, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        }
        rows.onIndividualTapOpening = { card -> scroll.captureIndividualOpening(card, false) }
        // Give each expanded card the safe window height less its row gap and padding.
        val cardBudget = (g.bottom - g.top - rows.paddingTop - rows.paddingBottom - service.dp(8)).coerceAtLeast(1)
        val cards = NotifList(this, rows, onLock = true, floatingLock = true,
            expandedCardMaxHeight = cardBudget, floatingMediaViewportHeight = g.bottom - g.top,
            openSeparateFloatingMedia = ::showSeparateMedia,
            requestFloatingMediaRoom = { player ->
                if (!expanded || folding || !allowed()) false
                else {
                    mediaAfterFold = player
                    setExpanded(false)
                    true
                }
            })
        try {
            // Select the real initial list before measuring or attaching the
            // window. No compact-to-expanded flash or startup cascade.
            // Render normally so nested app/conversation groups stay folded.
            cards.floatingCollapsed = !expanded
            cards.render()
            if (rows.childCount == 0) return
            // The outer surface must be fixed from creation, including compact
            // mode. Resizing it at main-swipe claim or completion can expose
            // a new buffer at the previous bottom-gravity surface origin.
            val p = params(g.width, g.bottom - g.top, 0, "Chronotif floating notification stack")
            // Only the child viewport grows upward inside the safe surface.
            p.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            p.y = g.screenHeight - g.bottom
            // Public Android compositor blur: no screen capture, no new window.
            // This blurs the whole backdrop, so it is explicitly opt-in and defaults to 0.
            if (android.os.Build.VERSION.SDK_INT >= 31 && FloatingGlass.liveEnabled() &&
                Prefs.floatingLiveBlur > 0 && Backdrop.offered(service)) {
                p.flags = p.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                p.blurBehindRadius = service.dp(24) * Prefs.floatingLiveBlur / 100
            }
            // Keep the window surface independent of the live ScrollView's
            // wrap-content measurements throughout the entire pile lifetime. Android can
            // otherwise present a newly measured child before moving the bottom-
            // gravity window, producing the short-pile up/down flash. The child
            // still wraps, remains bottom aligned, and owns every gesture.
            val root = StableStackWindow(context, g.bottom - g.top,
                viewportTouchOnly = { !folding },
                allowPillPassThrough = { !folding }).apply {
                setBackgroundColor(Color.TRANSPARENT)
                addView(scroll, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            }
            wm.addView(root, p)
            stackWindow = root
            panel = scroll
            activeGeometry = g
            rowsView = rows
            list = cards
            compactSignature = compactSignature()
            main.removeCallbacks(watchdog)
            main.post(watchdog)
        } catch (_: RuntimeException) { hideAll() }
    }
    private fun setExpanded(value: Boolean, tapOpening: Boolean = false) {
        if (!allowed()) { hideAll(); return }
        val v = panel ?: return
        if (expanded == value || folding || mediaStackPending) return
        val media = openMediaRow()
        if (media != null) {
            mediaStackPending = true
            media.collapseForStack {
                mediaStackPending = false
                if (panel === v && !folding && allowed() && expanded != value)
                    setExpanded(value, tapOpening)
            }
            return
        }
        animateStackChange(value) { applyExpanded(value, tapOpening) }
    }

    private fun openMediaRow(): MediaPlayerView? {
        mediaPopup?.let { return it.player }
        val rows = rowsView ?: return null
        return (0 until rows.childCount).asSequence().mapNotNull {
            rows.getChildAt(it) as? MediaPlayerView
        }.firstOrNull { it.usesFullMediaViewport }
    }

    private fun beginInteractiveStack(opening: Boolean): Boolean {
        if (!allowed() || folding || expanded == opening || mediaStackPending || openMediaRow() != null) return false
        val v = panel ?: return false
        val cards = list ?: return false
        val g = activeGeometry ?: return false
        folding = true
        stackWindow?.restoreFullTouchRegion()
        foldIdleSince = android.os.SystemClock.uptimeMillis()
        foldTarget = null
        cards.suspendFloatingMotion(true)
        val started = v.transition.beginDrag(opening, g.bottom - g.top,
            valid = { panel === v && allowed() },
            change = { value ->
                cards.cancelFloatingCardMorphs()
                applyExpanded(value, false)
            },
            finished = {
                if (panel === v) {
                    folding = false
                    foldTarget = null
                    cards.suspendFloatingMotion(false)
                    stackWindow?.requestLayout()
                }
            })
        if (!started && panel === v) {
            folding = false
            cards.suspendFloatingMotion(false)
            stackWindow?.requestLayout()
        }
        return started
    }

    override fun animateTappedGroupOpen(id: String, anchor: CardView, detailId: String?): Boolean {
        if (!allowed()) { hideAll(); return true }
        val v = panel ?: return false
        if (folding) return true
        if (!expanded || mediaPopup != null) return false
        return v.animateTappedGroupOpen(id, anchor, detailId)
    }

    override fun animateTappedGroupClose(id: String, anchor: CardView): Boolean {
        if (!allowed()) { hideAll(); return true }
        val v = panel ?: return false
        // Do not restart the accepted main or inner transition on a second tap.
        if (folding) return true
        if (!expanded || mediaPopup != null) return false
        return v.animateTappedGroupClose(id, anchor)
    }

    override fun animateStackChange(change: () -> Unit) = animateStackChange(null, change)

    private fun animateStackChange(opening: Boolean?, change: () -> Unit) {
        if (!allowed()) { hideAll(); return }
        val v = panel ?: return
        val cards = list ?: return
        // The initial programmatic expansion of a front app/conversation stack
        // belongs to this same hidden layout change. Never start a nested animation.
        if (folding) { change(); return }
        if (mediaPopup != null) closeMediaPopup(false)
        folding = true
        stackWindow?.restoreFullTouchRegion()
        foldIdleSince = android.os.SystemClock.uptimeMillis()
        foldTarget = opening
        cards.suspendFloatingMotion(true)
        v.transition.run(
            valid = {
                if (panel !== v) false
                else if (!allowed()) { hideAll(); false }
                else true
            },
            change = {
                cards.cancelFloatingCardMorphs()
                change()
            },
            finished = {
                if (panel === v) {
                    folding = false
                    foldTarget = null
                    cards.suspendFloatingMotion(false)
                    stackWindow?.requestLayout()
                    finishMediaRoomRequest()
                }
            },
            opening = opening
        )
    }

    private fun finishMediaRoomRequest() {
        val player = mediaAfterFold ?: return
        mediaAfterFold = null
        val v = panel ?: return
        // The existing fold owns all notification motion. Open media only after
        // the folded rows have been laid out at their final size.
        v.postOnAnimation {
            if (panel === v && !expanded && !folding && allowed()) {
                if (player.isAttachedToWindow && player.isShown && !player.expandFloatingMedia())
                    player.showMediaSpaceHint()
            }
        }
    }

    private fun applyExpanded(value: Boolean, tapOpening: Boolean) {
        if (!allowed()) { hideAll(); return }
        val v = panel ?: return
        val cards = list ?: return
        val rows = rowsView ?: return
        if (expanded == value) return
        expanded = value
        if (value) stackWindow?.restoreFullTouchRegion()
        cards.resetUi()
        cards.floatingCollapsed = !value
        // A tap reveals only compact cards. Preserve swipe-only sole-group disclosure.
        if (value && !tapOpening) cards.renderOpeningFloatingPile() else cards.render()
        if (rows.childCount == 0) { closePanel(); return }
        v.scrollTo(0, 0)
        v.requestLayout()
        // The new live list is measured while the window is invisible.
    }
    private fun closePanel() {
        mediaAfterFold = null
        mediaStackPending = false
        main.removeCallbacks(watchdog)
        folding = false
        foldTarget = null
        compactSignature = null
        val old = panel
        val oldWindow = stackWindow
        // Do not expose an intermediate wrap-content layout while tearing
        // down the last card's reserve and animation state.
        oldWindow?.visibility = View.INVISIBLE
        old?.visibility = View.INVISIBLE
        closeMediaPopup(false)
        list?.stopFloatingMotion()
        list = null
        rowsView = null
        expanded = false
        panel = null
        stackWindow = null
        activeGeometry = null
        oldWindow?.let { runCatching { wm.removeViewImmediate(it) } }
    }
    fun hideAll() {
        shadeResumeExpanded = null
        credentialResumeExpanded = null
        closeCredentialIcons()
        closePanel()
    }
    fun destroy() {
        main.removeCallbacksAndMessages(null)
        hideAll()
        if (listening) source.removeListener(changed)
        listening = false
        if (observing) runCatching { service.contentResolver.unregisterContentObserver(privacyObserver) }
        observing = false
    }
    override fun launched() { hideAll() }
    override fun floatingRemovalFinished(rows: LinearLayout) {
        // Only the current empty list may close its own surface.
        // Privacy/authentication/screen-off teardown remains immediate.
        if (rowsView === rows && rows.childCount == 0) closePanel()
    }

    override fun requestNotificationUnlock(e: app.chronotif.Entry) {
        if (!allowed()) return
        if (UnlockNotificationActivity.request(service, e)) {
            hideAll()
        } else {
            Toast.makeText(service, R.string.floating_action_unavailable, Toast.LENGTH_SHORT).show()
        }
    }
    override fun requestActionUnlock(e: app.chronotif.Entry, action: android.app.Notification.Action, index: Int) {
        if (!allowed() || LockPolicy.visibility(service, e) != LockPolicy.Vis.SHOW) return
        // An actual text reply needs a keyboard, not the plain action sender.
        // The dedicated composer is transient and sends only after native unlock.
        if (WhatsAppReplyActivity.request(service, e, action, index)) {
            hideAll()
            return
        }
        // Other supported actions keep the native authentication route.
        if (UnlockActionActivity.shouldRequestUnlock(e, action) &&
            UnlockActionActivity.request(service, e, action, index)) {
            hideAll()
            return
        }
        // Unsupported actions must leave the current lock-screen cards in place.
        // Never open the notification shade as a side effect of a button.
        Toast.makeText(service, R.string.floating_action_unavailable, Toast.LENGTH_SHORT).show()
    }
    override fun guarded(action: () -> Unit) {
        // Leave the lock screen and its cards unchanged; no authentication prompt.
        Toast.makeText(service, R.string.floating_action_unavailable, Toast.LENGTH_SHORT).show()
    }
    /** Owns only gestures within the fixed-size expanded media window.
     * Do not steal transport or seek gestures from the live player. */
    private class MediaPopupFrame(ctx: Context, private val player: MediaPlayerView) : FrameLayout(ctx) {
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
        private var armed = false
        private var sideArmed = false
        private var claimed = 0
        private var x = 0f
        private var y = 0f
        init {
            addView(player, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            clipChildren = true
            clipToPadding = true
            isClickable = true
        }

        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    claimed = 0
                    armed = player.canStartMediaDownSwipe(e)
                    sideArmed = player.canStartMediaSideSwipe(e)
                    x = e.rawX
                    y = e.rawY
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    if (armed || claimed != 0) {
                        val dx = e.rawX - x
                        val dy = e.rawY - y
                        if (claimed == 0) {
                            val side = sideArmed && player.canSwitchFloatingPlayer &&
                                MediaRefinements.sidewaysSwipe(dx, dy, slop)
                            val down = MediaRefinements.downwardSwipe(dx, dy,
                                maxOf(slop, context.dp(MediaRefinements.MEDIA_DOWN_CLAIM_DP).toFloat()))
                            if (side || down) {
                                val cancel = MotionEvent.obtain(e)
                                cancel.action = MotionEvent.ACTION_CANCEL
                                super.dispatchTouchEvent(cancel)
                                cancel.recycle()
                                player.swipe.abort(player)
                                claimed = if (side) 1 else 2
                            } else if (abs(dx) > slop && abs(dx) >= abs(dy)) armed = false
                        }
                        if (claimed != 0) {
                            if (e.actionMasked == MotionEvent.ACTION_UP) {
                                val action = claimed
                                armed = false
                                claimed = 0
                                if (action == 1 && MediaRefinements.sidewaysSwipe(dx, dy,
                                        maxOf(slop, context.dp(MediaRefinements.MEDIA_SIDE_COMMIT_DP).toFloat()))) {
                                    player.switchFloatingPlayer(if (dx < 0) 1 else -1)
                                } else if (action == 2 && MediaRefinements.downwardSwipe(dx, dy,
                                        maxOf(slop, context.dp(MediaRefinements.MEDIA_DOWN_COMMIT_DP).toFloat()))) {
                                    player.collapseFromMediaSwipe()
                                }
                            }
                            return true
                        }
                        if (e.actionMasked == MotionEvent.ACTION_UP) armed = false
                    }
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    val consumed = claimed != 0
                    armed = false
                    claimed = 0
                    if (consumed) return true
                }
            }
            return super.dispatchTouchEvent(e)
        }
    }

    private class CardScroll(ctx: Context, private val maxHeight: Int, private val collapsedHeight: Int,
        private val expanded: () -> Boolean, private val open: (Boolean) -> Unit, private val close: () -> Unit,
        private val folding: () -> Boolean,
        private val beginInteractive: (Boolean) -> Boolean,
        beginGroup: (String, Boolean, String?) -> Boolean,
        groupRows: (String) -> List<View>,
        finishGroup: (String, Boolean) -> Unit,
        private val hasOpenSubstack: () -> Boolean) : UnboundedHeightScrollView(ctx) {
        private val innerDrag = FloatingInnerGroupDrag(this, beginGroup, groupRows, finishGroup)

        fun animateTappedGroupOpen(id: String, anchor: CardView, detailId: String?): Boolean {
            if (innerDrag.active) return true
            if (!innerDrag.start(id, anchor, detailId = detailId)) return false
            innerDrag.releaseTappedOpening()
            return true
        }

        fun animateTappedGroupClose(id: String, anchor: CardView): Boolean {
            if (innerDrag.active) return true
            // Same live rows, same height previews, same atomic handoff
            // as an upward swipe. Only the input is a tap rather than a drag.
            if (!innerDrag.start(id, anchor, closing = true)) return false
            innerDrag.release(true)
            return true
        }
        private var groupOpenId: String? = null
        private var groupDirection = 0
        private val recoverInnerDrag = Runnable {
            if (innerDrag.active && !innerDrag.settling) {
                innerDrag.release(Prefs.floatingSwipeOpenGroup && innerDrag.distance >= dp(32))
                groupSwipeClaimed = false
            }
        }
        private var collapseCap: Int? = null
        val transition = FloatingStackTransition(this) { cap ->
            if (collapseCap != cap) {
                collapseCap = cap
                requestLayout()
            }
        }
        private var x = 0f
        private var y = 0f
        private var atTop = false
        private var gesture = 0
        private var single = false
        private var collapsedTouch = false
        private var heldFoldedCard: CardView? = null
        private var heldFoldedIdentity: Pair<String, Any?>? = null
        private var deliberateListScroll = false
        // Drawing-only rest fit. Keep the real scroll range, safe window,
        // row geometry and all gesture/transition clocks intact.
        private var boundaryTouchActive = false
        private var boundaryWasBusy = true
        private var boundarySignature = 0
        private var boundaryLastScroll = 0L
        private var boundaryMoreAbove = false
        private var boundaryMoreBelow = false
        private val boundaryFit = Runnable { settleCardBoundaries() }

        private fun clearBoundaryFit() {
            removeCallbacks(boundaryFit)
            if (clipBounds != null || boundaryMoreAbove || boundaryMoreBelow) {
                clipBounds = null
                boundaryMoreAbove = false
                boundaryMoreBelow = false
                (parent as? View)?.invalidate()
            }
        }

        private fun scheduleBoundaryFit() {
            removeCallbacks(boundaryFit)
            if (Prefs.floatingWholeCardFit && expanded() && !boundaryTouchActive && isAttachedToWindow)
                postDelayed(boundaryFit, 80L)
        }

        private fun boundaryFaces(forReserveRecovery: Boolean = false): List<FloatingBoundaryFit.Row>? {
            // Only apply optional resting visual bounds where the existing
            // native surface touch-region support can release clipped areas.
            // Recovery of a stale layout reserve is independent of that option.
            if ((!forReserveRecovery && (!Prefs.floatingWholeCardFit || Build.VERSION.SDK_INT < 33)) ||
                !isAttachedToWindow || !expanded() || folding() || liveDrag ||
                innerDrag.active || individualGestureClaimed ||
                individualGestureSettling?.let { it.individualSwipeOpening || it.individualSwipeClosing } == true ||
                openingAnchor != null || isLayoutRequested) return null
            val rows = getChildAt(0) as? FloatingPileRows ?: return null
            if (rows.isLayoutRequested || rows.removalReflowHeld || rows.atomicRemovalPending ||
                rows.translationY != 0f) return null
            val faces = ArrayList<FloatingBoundaryFit.Row>()
            for (i in 0 until rows.childCount) {
                val row = rows.getChildAt(i)
                if (row.visibility != View.VISIBLE || row.height <= 0) continue
                if (row.translationY != 0f || row.alpha < .99f || row.isLayoutRequested) return null
                val card = when (row) {
                    is CardView -> row
                    is StackView -> row.card
                    else -> null
                }
                if (card != null && (card.swipe.inMotion || card.individualSwipeOpening ||
                        card.individualSwipeClosing || card.individualOpeningAnimating)) return null
                if (row is MediaPlayerView && (row.mediaHeightChanging || row.usesFullMediaViewport)) return null
                faces += FloatingBoundaryFit.Row(rows.top + row.top - paddingTop,
                    rows.top + row.bottom - paddingTop, card != null)
            }
            return faces
        }

        private fun settleCardBoundaries(faces: List<FloatingBoundaryFit.Row>? = boundaryFaces()) {
            if (boundaryTouchActive || faces == null) return
            val viewport = height - paddingTop - paddingBottom
            val trim = FloatingBoundaryFit.wholeRows(faces, viewport, scrollY)
            val next = trim?.let { Rect(0, paddingTop + it.top, width, paddingTop + it.bottom) }
            val top = scrollY + (trim?.top ?: 0)
            val bottom = scrollY + (trim?.bottom ?: viewport)
            val above = faces.any { it.card && it.top < top }
            val below = faces.any { it.card && it.bottom > bottom }
            if (clipBounds != next || boundaryMoreAbove != above || boundaryMoreBelow != below) {
                clipBounds = next
                boundaryMoreAbove = above
                boundaryMoreBelow = below
                (parent as? View)?.invalidate()
            }
        }

        // Drawing-only overflow indicators. No row, extra spacing or
        // touch target; use existing empty trim space where it fits.
        fun drawBoundaryIndicators(canvas: Canvas, paint: Paint) {
            if (!Prefs.floatingWholeCardFit || !expanded() || folding() ||
                boundaryTouchActive || (!boundaryMoreAbove && !boundaryMoreBelow)) return
            val trim = clipBounds
            val h = dp(14).toFloat()
            val w = dp(28).toFloat()
            val cx = left + width / 2f
            val edge = dp(2).toFloat()
            val pal = Palette(context)
            val fg = FloatingGlass.text(pal.text)
            val bg = FloatingGlass.solidColour(pal.card)
            fun arrow(up: Boolean) {
                val available = if (up) (trim?.top ?: 0) else height - (trim?.bottom ?: height)
                val y = if (up) {
                    if (available >= h + edge) top + available - h - edge else top + edge
                } else {
                    if (available >= h + edge) top + height - available + edge else top + height - h - edge
                }
                paint.style = Paint.Style.FILL
                paint.color = bg
                canvas.drawRoundRect(cx - w / 2f, y, cx + w / 2f, y + h, h / 2f, h / 2f, paint)
                paint.color = fg
                paint.strokeWidth = dp(2).toFloat()
                paint.strokeCap = Paint.Cap.ROUND
                val cy = y + h / 2f
                val dx = dp(4).toFloat()
                val dy = dp(2).toFloat() * if (up) 1 else -1
                canvas.drawLine(cx - dx, cy + dy, cx, cy - dy, paint)
                canvas.drawLine(cx, cy - dy, cx + dx, cy + dy, paint)
            }
            if (boundaryMoreAbove) arrow(true)
            if (boundaryMoreBelow) arrow(false)
        }

        private fun checkBoundaryFit() {
            // No changes under a finger unless a real scroll/layout or
            // transition invalidates the previous resting bounds.
            val faces = boundaryFaces()
            if (faces == null) {
                boundaryWasBusy = true
                clearBoundaryFit()
                return
            }
            val signature = 31 * (31 * (31 * faces.hashCode() + scrollY) + height) + width
            if (boundaryWasBusy || signature != boundarySignature) {
                boundaryWasBusy = false
                boundarySignature = signature
                clearBoundaryFit()
                // Initial expansion or a settled layout need not wait for
                // another timer. Only real scrolling needs an idle debounce.
                if (!boundaryTouchActive &&
                    android.os.SystemClock.uptimeMillis() - boundaryLastScroll >= 80L)
                    settleCardBoundaries(faces)
                else scheduleBoundaryFit()
            }
        }

        private var geometryTraceUntil = 0L
        private var lastGeometryTrace = 0L
        private val traceLocation = IntArray(2)
        private var individualGestureTarget: CardView? = null
        private var individualGestureIdentity: Pair<String, Any?>? = null
        private var individualGestureClaimed = false
        private var individualDownTime: Long? = null
        private var individualOpening = false
        private var individualGestureX = 0f
        private var individualGestureY = 0f
        private var individualGestureSettling: CardView? = null
        private data class OpeningAnchor(val card: CardView, val identity: Pair<String, Any?>,
            val startHeight: Int, val startGap: Int, val startViewport: Int,
            val safeViewport: Int, val bottomAnchor: Boolean, var targetHeight: Int = 0)
        private var openingAnchor: OpeningAnchor? = null
        private val openingCardLocation = IntArray(2)
        private val openingViewportLocation = IntArray(2)

        private fun openingBottomGap(card: CardView): Int {
            card.getLocationInWindow(openingCardLocation)
            getLocationInWindow(openingViewportLocation)
            return openingViewportLocation[1] + height - openingCardLocation[1] - card.height
        }

        fun captureIndividualOpening(card: CardView, swipe: Boolean) {
            val rows = getChildAt(0) as? FloatingPileRows ?: return
            if (!expanded() || folding() || innerDrag.active || rows.removalReflowHeld ||
                rows.atomicRemovalPending || card.parent !== rows || card.height <= 0 || height <= 0) return
            val gap = openingBottomGap(card)
            val safeViewport = ((parent as? View)?.height ?: maxHeight).takeIf { it > 0 } ?: maxHeight
            openingAnchor = OpeningAnchor(card, card.swipeIdentity(), card.height, gap, height,
                safeViewport, swipe && FloatingLowerOpeningAnchor.lowerCard(card.height, gap, height))
        }

        private fun beginIndividualOpening(card: CardView): Boolean {
            if (!card.beginIndividualSwipeOpen()) return false
            captureIndividualOpening(card, true)
            return true
        }

        private fun alignIndividualOpening() {
            val anchor = openingAnchor ?: return
            val card = anchor.card
            val rows = getChildAt(0) as? FloatingPileRows
            if (!expanded() || folding() || innerDrag.active || rows == null ||
                rows.removalReflowHeld || rows.atomicRemovalPending || !card.isAttachedToWindow ||
                card.parent !== rows || !card.isShown || card.swipeIdentity() != anchor.identity) {
                openingAnchor = null
                return
            }
            val animating = card.individualOpeningAnimating || card.individualSwipeOpening
            val target = card.individualOpeningTargetHeight ?: when {
                !animating && card.individualExpanded -> card.height
                // A cancelled swipe can finish on the compact bind before
                // its last measured frame. Restore the original alignment.
                !animating && anchor.targetHeight > 0 -> anchor.targetHeight
                else -> {
                    if (!animating) openingAnchor = null
                    return
                }
            }
            anchor.targetHeight = target
            val desiredGap = FloatingLowerOpeningAnchor.visibleGap(anchor.startHeight, target,
                anchor.startGap, anchor.startViewport, anchor.safeViewport, card.height,
                anchor.bottomAnchor)
            if (desiredGap != null) {
                val correction = desiredGap - openingBottomGap(card)
                // Follow the existing measured-height clock in the same layout.
                // Native scrolling is never animated separately or intercepted here.
                if (correction != 0) scrollTo(scrollX, (scrollY + correction).coerceAtLeast(0))
            }
            if (!animating) openingAnchor = null
        }
        private var groupSwipeTarget: CardView? = null
        private var groupSwipeIdentity: Pair<String, Any?>? = null
        private var groupSwipeClaimed = false
        private var groupSwipeDownTime: Long? = null
        private var groupSwipeX = 0f
        private var groupSwipeY = 0f
        private var moved = false
        private var mediaTouch = false
        private var mediaCancelled = false
        private var mediaDownTarget: MediaPlayerView? = null
        private var mediaSideEligible = false
        private var mediaDownX = 0f
        private var mediaDownY = 0f
        private var mediaDownClaimed = false
        private var mediaSideClaimed = false
        private var mediaUpTarget: MediaPlayerView? = null
        private var mediaUpX = 0f
        private var mediaUpY = 0f
        private var mediaUpClaimed = false
        private var readingGesture = false
        private var readingBody: CardDetailScroll? = null
        // Only distance left over from a real reading body is damped.
        private val readingHandoff = FloatingReadingHandoff(ctx.dp(24).toFloat())
        private var handoffBody: CardDetailScroll? = null

        override fun onNestedScrollAccepted(child: View, target: View, axes: Int) {
            if (target is CardDetailScroll) {
                handoffBody = target
                readingHandoff.reset()
            }
            super.onNestedScrollAccepted(child, target, axes)
        }

        override fun onNestedScroll(target: View, dxConsumed: Int, dyConsumed: Int,
            dxUnconsumed: Int, dyUnconsumed: Int) {
            if (target is CardDetailScroll && target.ownsReadingGesture() && expanded()) {
                if (handoffBody !== target) {
                    handoffBody = target
                    readingHandoff.reset()
                }
                // Consumed reading motion is untouched. Only unconsumed
                // edge travel is reduced before the native parent scroll.
                if (dyUnconsumed == 0 && dyConsumed != 0) readingHandoff.reset()
                val damped = readingHandoff.transfer(dyUnconsumed)
                super.onNestedScroll(target, dxConsumed, dyConsumed, dxUnconsumed, damped)
            } else {
                super.onNestedScroll(target, dxConsumed, dyConsumed, dxUnconsumed, dyUnconsumed)
            }
        }

        override fun onNestedFling(target: View, velocityX: Float, velocityY: Float,
            consumed: Boolean): Boolean {
            // A fling still owned by the message keeps its native speed.
            // Only a fling handed off to the list receives the speed limit.
            val inherited = !consumed && target is CardDetailScroll &&
                target.ownsReadingGesture() && expanded()
            val y = if (inherited) FloatingReadingHandoff.flingVelocity(
                velocityY, context.dp(1000).toFloat()) else velocityY
            return super.onNestedFling(target, velocityX, y, consumed)
        }

        override fun onStopNestedScroll(target: View) {
            if (handoffBody === target) {
                handoffBody = null
                readingHandoff.reset()
            }
            super.onStopNestedScroll(target)
        }
        private var headerDrag = false
        private var startedOnCard = false
        private var cardSideFold = false
        private var openGroupCenterFold = false
        private var middleFoldOrigin = false
        private var middleFoldEligible = false
        private var startX = 0f
        private var startY = 0f
        private var downTime = 0L
        private var swipeTarget: CardView? = null
        private var swipeIdentity: Pair<String, Any?>? = null
        private var swipeX = 0f
        private var swipeY = 0f
        private var swipeDirection = FloatingSwipeDirection.UNDECIDED
        private var swipeClaimed = false
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
        // Only the outer vertical gesture uses a smaller touch threshold.
        // Horizontal dismissal and Android child scrolling retain their own slop.
        private val pileSlop = minOf(slop, maxOf(dp(3).toFloat(), slop * .45f), dp(4).toFloat())
        private val verticalMotion = FloatingVerticalMotion()
        private var liveDrag = false
        private var dragOpening = false
        private var acceptedDrag = false
        private val collapseIntent = FloatingCollapseIntent()
        private var peakDragTravel = 0f
        private var consumeDragTail = false
        private var lastDragEvent = 0L

        fun hasLiveDrag(): Boolean = liveDrag

        fun recoverLostRelease(now: Long) {
            if (liveDrag && FloatingFoldRecovery.lostRelease(now - lastDragEvent)) {
                consumeDragTail = true
                finishLiveDrag(acceptedDrag)
            }
        }

        fun recoverTransition(): Boolean? {
            val endpoint = transition.requestedExpanded()
            liveDrag = false
            acceptedDrag = false
            consumeDragTail = true
            single = false
            collapsedTouch = false
            gesture = 0
            readingGesture = false
            readingBody = null
            headerDrag = false
            startedOnCard = false
            clearDepthPress()
            cancelSwipe()
            transition.cancel()
            return endpoint
        }

        private fun recordVerticalMotion(e: MotionEvent) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> verticalMotion.reset(e.rawY, e.eventTime)
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    if (e.pointerCount != 1) return
                    // Convert batched local coordinates to the screen origin
                    // for this event; the viewport itself can move mid-drag.
                    val offset = e.rawY - e.y
                    // The child viewport moves within its fixed parent during a
                    // live fold. Historical local points may belong to another
                    // viewport origin; only the current raw point is authoritative.
                    if (!liveDrag) for (i in 0 until e.historySize)
                        verticalMotion.sample(e.getHistoricalY(0, i) + offset, e.getHistoricalEventTime(i))
                    verticalMotion.sample(e.rawY, e.eventTime)
                }
            }
        }

        private fun verticalIntent(dy: Float, dx: Float): Boolean =
            FloatingCascadeTiming.verticalIntent(dy, dx, pileSlop, slop)

        private fun releaseSwipe(e: MotionEvent, opening: Boolean): Boolean {
            val vertical = if (opening) y - e.rawY else e.rawY - y
            val velocity = verticalMotion.velocityAt(e.eventTime) * if (opening) -1f else 1f
            // A deliberate side-origin fold needs real downward distance; a fast
            // tiny flick must not bypass this threshold. Other swipes are unchanged.
            if (!opening && cardSideFold &&
                !FloatingMainFoldGate.longEnough(vertical, pileSlop, dp(16).toFloat())) return false
            if (!opening && middleFoldOrigin &&
                !FloatingMainFoldGate.longEnough(vertical, pileSlop, dp(48).toFloat())) return false
            return FloatingCascadeTiming.releaseSwipe(vertical, e.rawX - x, pileSlop,
                e.eventTime - downTime, dp(FloatingCascadeTiming.PILE_RELEASE_DP).toFloat(),
                dp(FloatingCascadeTiming.PILE_FLICK_DP_PER_SEC).toFloat(),
                dp(FloatingCascadeTiming.PILE_FLICK_DISTANCE_DP).toFloat(), velocity, slop)
        }

        // Use the already proven Stage 13T release predicate before resizing.
        // An accepted MOVE is retained if the changing window interrupts input.
        private fun startLiveDrag(e: MotionEvent, opening: Boolean): Boolean {
            if (!opening && !mainFoldAllowed()) return false
            if (!releaseSwipe(e, opening)) return false
            if (!beginInteractive(opening)) return false
            liveDrag = true
            lastDragEvent = android.os.SystemClock.uptimeMillis()
            dragOpening = opening
            acceptedDrag = if (opening) true else collapseIntent.accepted
            peakDragTravel = if (opening) y - e.rawY else e.rawY - y
            cancelSwipe()
            updateLiveDrag(e)
            return true
        }

        private fun updateLiveDrag(e: MotionEvent) {
            val travel = if (dragOpening) y - e.rawY else e.rawY - y
            transition.updateDrag(travel - pileSlop)
            peakDragTravel = maxOf(peakDragTravel, travel)
            acceptedDrag = if (dragOpening) FloatingCascadeTiming.retainCommit(
                acceptedDrag, releaseSwipe(e, true), travel, peakDragTravel,
                maxOf(slop, dp(12).toFloat()), pileSlop)
            else updateCollapseIntent(e)
        }

        private fun updateCollapseIntent(e: MotionEvent): Boolean =
            collapseIntent.update(e.rawY - y, releaseSwipe(e, false),
                maxOf(slop, dp(12).toFloat()), pileSlop)

        private fun finishLiveDrag(advance: Boolean) {
            if (!liveDrag) return
            liveDrag = false
            acceptedDrag = false
            collapsedTouch = false
            single = false
            gesture = 0
            readingGesture = false
            readingBody = null
            headerDrag = false
            startedOnCard = false
            clearDepthPress()
            cancelSwipe()
            transition.endDrag(advance && (dragOpening || !middleFoldOrigin || Prefs.floatingSwipeMiddleFold))
        }

        override fun onMeasure(w: Int, h: Int) {
            val rows = getChildAt(0) as? LinearLayout
            val openMedia = rows != null && (0 until rows.childCount).any {
                (rows.getChildAt(it) as? MediaPlayerView)?.usesFullMediaViewport == true
            }
            // Only an explicitly expanded media player may grow beyond the
            // original folded-notification height. The sensor/status bounds stay fixed.
            val baseCap = FloatingMediaViewport.cap(maxHeight, collapsedHeight, expanded(), openMedia, collapseCap)
            val extra = if (!expanded() && !folding() && !openMedia)
                (rows as? FloatingPileRows)?.compactPeelRoom ?: 0 else 0
            val cap = minOf(maxHeight, baseCap + extra)
            val available = View.MeasureSpec.getSize(h).takeIf { it > 0 } ?: maxHeight
            val mode = if (collapseCap != null && transition.holdsClosingViewport())
                View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST
            super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(minOf(cap, available), mode))
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            // If compact media and the Pile are taller than the safe room, keep the
            // front notification and count at the bottom visible, rather than cropping them.
            if (!expanded()) {
                val child = getChildAt(0)
                if (child != null) {
                    child.translationY = 0f
                    scrollTo(0, maxOf(0, child.height - height))
                }
            } else if (collapseCap != null) {
                // Only while the existing closing animator contracts the viewport.
                // Align the live list to the compact front using the actual
                // measured height, including the compact-only count badge.
                val rows = getChildAt(0) as? android.view.ViewGroup
                if (rows != null) transition.alignClosingRows(rows, height)
            }
            alignIndividualOpening()
            (parent as? View)?.invalidate()
        }

        // Drawing-only boundary feedback; never changes list geometry or input.
        fun boundaryFeedbackEligible(): Boolean = expanded() && !folding() && !innerDrag.active

        fun topBoundaryCard(): CardView? {
            if (!boundaryFeedbackEligible() || canScrollVertically(-1)) return null
            var first: CardView? = null
            var firstY = Int.MAX_VALUE
            val at = IntArray(2)
            fun visit(view: View) {
                if (!view.isShown || view.alpha <= 0f) return
                if (view is CardView) {
                    if (!view.swipe.dismissing && view.width > 0 && view.height > 0) {
                        view.getLocationInWindow(at)
                        if (at[1] < firstY) { firstY = at[1]; first = view }
                    }
                } else if (view is android.view.ViewGroup) {
                    for (i in 0 until view.childCount) visit(view.getChildAt(i))
                }
            }
            getChildAt(0)?.let { visit(it) }
            return first
        }

        override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
            super.onScrollChanged(l, t, oldl, oldt)
            if (middleFoldOrigin && t != 0) middleFoldEligible = false
            if (t != oldt) (parent as? View)?.invalidate()
            if (t != oldt) {
                boundaryLastScroll = android.os.SystemClock.uptimeMillis()
                clearBoundaryFit()
                scheduleBoundaryFit()
            }
            if (expanded() && t != oldt && deliberateListScroll) {
                postOnAnimation {
                    if (isAttachedToWindow && expanded() && !folding() && !innerDrag.active) {
                        (getChildAt(0) as? FloatingPileRows)?.releaseConsumedReserve()
                    }
                }
            }
        }

        private fun hitsMedia(e: MotionEvent): Boolean {
            val rows = getChildAt(0) as? LinearLayout ?: return false
            val at = IntArray(2)
            for (i in 0 until rows.childCount) {
                val child = rows.getChildAt(i)
                if (child is FloatingActionPills) {
                    if (child.hitsPill(e.rawX, e.rawY)) return true
                    continue
                }
                if ((child.tag as? String)?.startsWith("mp:") != true) continue
                if (child is MediaPlayerView) {
                    if (child.hitsFloatingMedia(e.rawX, e.rawY)) return true
                    continue
                }
                child.getLocationOnScreen(at)
                if (e.rawX >= at[0] && e.rawX < at[0] + child.width &&
                    e.rawY >= at[1] && e.rawY < at[1] + child.height) return true
            }
            return false
        }

        private fun hitCard(view: View, e: MotionEvent): CardView? {
            if (!view.isShown) return null
            val at = IntArray(2)
            view.getLocationOnScreen(at)
            if (e.rawX < at[0] || e.rawX >= at[0] + view.width ||
                e.rawY < at[1] || e.rawY >= at[1] + view.height) return null
            if (view is CardView) return view
            if (view is android.view.ViewGroup) {
                for (i in view.childCount - 1 downTo 0) {
                    hitCard(view.getChildAt(i), e)?.let { return it }
                }
            }
            return null
        }

        private var depthPressedCard: CardView? = null

        private fun clearDepthPress() {
            depthPressedCard?.setDepthPressed(false)
            depthPressedCard = null
        }

        // ScrollView may apply a native scroll correction after onLayout.
        // During the main preview, the transition owns that alignment through
        // drawing, not just measurement. Inner-group drags remain independent.
        // Temporary, geometry-only diagnostics: never log notification contents,
        // package names, card tags, or precise touch coordinates.
        private fun traceScrollGeometry() {
            val now = android.os.SystemClock.uptimeMillis()
            if (now > geometryTraceUntil || now - lastGeometryTrace < 100L) return
            lastGeometryTrace = now
            val pile = getChildAt(0) as? FloatingPileRows ?: return
            getLocationOnScreen(traceLocation)
            val top = traceLocation[1]
            val root = parent as? View
            root?.getLocationOnScreen(traceLocation)
            val rootBottom = if (root == null) top + height else traceLocation[1] + root.height
            var first = Int.MAX_VALUE
            var last = Int.MIN_VALUE
            for (i in 0 until pile.childCount) {
                val row = pile.getChildAt(i)
                if (row.visibility != View.VISIBLE || row.height <= 0 || row.alpha <= .01f) continue
                row.getLocationOnScreen(traceLocation)
                first = minOf(first, traceLocation[1])
                last = maxOf(last, traceLocation[1] + row.height)
            }
            android.util.Log.i("ChronotifScroll", "expanded=${expanded()} folding=${folding()} inner=${innerDrag.active} groups=${hasOpenSubstack()} " +
                "gesture=$gesture live=$liveDrag scroll=$scrollY viewport=$top..${top + height} rootBottom=$rootBottom " +
                "rowsHeight=${pile.height} rowsTranslation=${pile.translationY} realRows=$first..$last ${pile.scrollGeometry()}")
        }

        private val mainAlignmentDraw = ViewTreeObserver.OnPreDrawListener {
            if (expanded() && folding() && collapseCap != null) {
                (getChildAt(0) as? android.view.ViewGroup)?.let {
                    transition.alignClosingRows(it, height)
                }
            }
            val pile = getChildAt(0) as? FloatingPileRows
            val recovered = !boundaryTouchActive && pile?.hasSettledReserve == true &&
                boundaryFaces(forReserveRecovery = true) != null &&
                pile.recoverStrandedReserve()
            if (recovered) {
                clearBoundaryFit()
                boundaryWasBusy = true
            } else checkBoundaryFit()
            traceScrollGeometry()
            !recovered
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            viewTreeObserver.addOnPreDrawListener(mainAlignmentDraw)
        }

        override fun onDetachedFromWindow() {
            if (viewTreeObserver.isAlive) viewTreeObserver.removeOnPreDrawListener(mainAlignmentDraw)
            removeCallbacks(recoverInnerDrag)
            clearBoundaryFit()
            boundaryTouchActive = false
            boundaryWasBusy = true
            handoffBody = null
            readingHandoff.reset()
            individualGestureTarget?.abortIndividualSwipeClose()
            individualGestureTarget?.abortIndividualSwipeOpen()
            individualGestureSettling?.abortIndividualSwipeClose()
            individualGestureSettling?.abortIndividualSwipeOpen()
            individualGestureTarget = null
            individualGestureSettling = null
            individualGestureClaimed = false
            innerDrag.detach()
            liveDrag = false
            acceptedDrag = false
            transition.cancel()
            readingBody = null
            heldFoldedCard = null
            heldFoldedIdentity = null
            clearDepthPress()
            super.onDetachedFromWindow()
        }

        private fun cancelSwipe() {
            swipeTarget?.let { it.swipe.abort(it) }
            swipeTarget = null
            swipeIdentity = null
            swipeDirection = FloatingSwipeDirection.UNDECIDED
            swipeClaimed = false
        }

        private fun stillSwipeable(card: CardView): Boolean =
            card.isAttachedToWindow && card.isShown && card.swipeIdentity() == swipeIdentity &&
                !card.swipe.dismissing && card.swipeAllowed() &&
                LockPolicy.allowsFloatingCards(context)

        /**
         * A horizontal gesture belongs to the exact card where the finger landed.
         * A vertical gesture stays with the existing body/list scroll. Once selected,
         * direction cannot change; a diagonal drag or a second finger cannot dismiss.
         */
        private fun routeCardSwipe(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                cancelSwipe()
                val target = hitCard(this, e) ?: return false
                if (!target.swipeAllowed() || target.swipe.dismissing) return false
                swipeTarget = target
                swipeIdentity = target.swipeIdentity()
                swipeX = e.rawX
                swipeY = e.rawY
                target.swipe.onTouch(target, e)
                return false
            }
            val target = swipeTarget ?: return swipeClaimed
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (!swipeClaimed) {
                        swipeDirection = FloatingSwipeDirection.choose(swipeDirection,
                            e.rawX - swipeX, e.rawY - swipeY, slop)
                        if (swipeDirection == FloatingSwipeDirection.VERTICAL) {
                            cancelSwipe()
                            return false
                        }
                        if (swipeDirection != FloatingSwipeDirection.HORIZONTAL) return false
                        if (!stillSwipeable(target)) { cancelSwipe(); return false }
                        // Cancel any child tap, long press or inner scroll before moving
                        // the card. A folded non-media card never got the initial down.
                        if (!collapsedTouch) {
                            val cancel = MotionEvent.obtain(e)
                            cancel.action = MotionEvent.ACTION_CANCEL
                            super.dispatchTouchEvent(cancel)
                            cancel.recycle()
                        }
                        swipeClaimed = true
                    }
                    if (stillSwipeable(target)) target.swipe.onTouch(target, e)
                    else {
                        target.swipe.abort(target)
                        swipeTarget = null
                    }
                    return true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    val consumed = swipeClaimed
                    target.swipe.abort(target)
                    swipeTarget = null
                    swipeIdentity = null
                    swipeDirection = FloatingSwipeDirection.VERTICAL
                    // Once a child stream was cancelled, consume it through final UP.
                    swipeClaimed = consumed
                    return consumed
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val consumed = swipeClaimed
                    if (consumed && e.actionMasked == MotionEvent.ACTION_UP && stillSwipeable(target)) {
                        target.swipe.onTouch(target, e)
                        target.parent?.requestDisallowInterceptTouchEvent(false)
                    } else target.swipe.abort(target)
                    swipeTarget = null
                    swipeIdentity = null
                    swipeDirection = FloatingSwipeDirection.UNDECIDED
                    swipeClaimed = false
                    return consumed
                }
            }
            return swipeClaimed
        }

        // The first actual card at the top edge belongs to the main fold.
        // Section headers and transparent removal gaps are not cards.
        private fun isFirstCard(card: CardView): Boolean {
            val rows = getChildAt(0) as? LinearLayout ?: return false
            for (i in 0 until rows.childCount) {
                val row = rows.getChildAt(i)
                val front = when (row) {
                    is CardView -> row
                    is StackView -> row.card
                    else -> null
                }
                if (front != null && front.isShown) return front === card
            }
            return false
        }

        private fun centerOfCard(card: CardView, e: MotionEvent): Boolean {
            val at = IntArray(2)
            card.getLocationOnScreen(at)
            return FloatingInnerGroupTiming.centerSwipe(e.rawX - at[0], card.width.toFloat())
        }

        // Preserve the default open-only routing. Optional edge collapse
        // is captured at DOWN outside the reading area, never mid-scroll.
        private fun routeIndividualGesture(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                individualGestureTarget?.abortIndividualSwipeClose()
                individualGestureTarget?.abortIndividualSwipeOpen()
                individualGestureTarget = null
                individualGestureIdentity = null
                individualDownTime = null
                individualGestureClaimed = false
                individualOpening = false
                individualGestureSettling = null
                openingAnchor = null
                if (!expanded() || folding() || hitsMedia(e)) return false
                val card = hitCard(this, e) ?: return false
                if (!centerOfCard(card, e) || !LockPolicy.allowsFloatingCards(context)) return false
                individualOpening = card.canStartIndividualSwipeOpen()
                // Preserve the compact center-down reservation even when
                // expansion is disabled: it must not become a main fold.
                if (individualOpening && !Prefs.floatingSwipeOpenIndividual) return false
                if (!individualOpening && (!Prefs.floatingSwipeClose ||
                        findReadingBody(this, e) != null ||
                        !card.canStartIndividualSwipeCloseAt(e.rawY))) return false
                individualGestureTarget = card
                individualGestureIdentity = card.swipeIdentity()
                individualDownTime = e.downTime
                individualGestureX = e.rawX
                individualGestureY = e.rawY
                return false
            }
            val card = individualGestureTarget
            val claimed = individualGestureClaimed
            val enabled = if (individualOpening) Prefs.floatingSwipeOpenIndividual else Prefs.floatingSwipeClose
            val valid = FloatingGestureSwitchGate.accepts(individualDownTime, e.downTime, enabled) &&
                card != null && card.isAttachedToWindow && card.isShown &&
                expanded() && !folding() && card.swipeIdentity() == individualGestureIdentity &&
                LockPolicy.allowsFloatingCards(context)
            val dx = e.rawX - individualGestureX
            val direction = if (individualOpening) 1f else -1f
            val travel = (e.rawY - individualGestureY) * direction
            fun update(target: CardView) {
                if (individualOpening) target.updateIndividualSwipeOpen(travel)
                else target.updateIndividualSwipeClose(travel)
            }
            fun release(target: CardView, commit: Boolean) {
                individualGestureSettling = target
                if (individualOpening) target.releaseIndividualSwipeOpen(commit)
                else target.releaseIndividualSwipeClose(commit)
            }
            fun clear(consumed: Boolean = claimed) {
                individualGestureTarget = null
                individualGestureIdentity = null
                individualDownTime = null
                individualGestureClaimed = false
                if (consumed) {
                    single = false
                    gesture = 0
                    readingGesture = false
                    readingBody = null
                    headerDrag = false
                    startedOnCard = false
                    deliberateListScroll = false
                }
            }
            if (claimed) {
                if (!enabled && card != null) {
                    // Return the preview using its existing settle animation.
                    release(card, false)
                    consumeDragTail = e.actionMasked != MotionEvent.ACTION_UP &&
                        e.actionMasked != MotionEvent.ACTION_CANCEL
                    clear()
                    return true
                }
                if (!valid || card == null ||
                    !(if (individualOpening) card.individualSwipeOpening else card.individualSwipeClosing)) {
                    card?.abortIndividualSwipeClose()
                    card?.abortIndividualSwipeOpen()
                    // Even if live content was replaced, never send the tail
                    // of a cancelled child stream into a second gesture.
                    if (e.actionMasked != MotionEvent.ACTION_MOVE) {
                        if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN ||
                            e.actionMasked == MotionEvent.ACTION_POINTER_UP) consumeDragTail = true
                        clear()
                    }
                    return true
                }
                when (e.actionMasked) {
                    MotionEvent.ACTION_MOVE -> update(card)
                    MotionEvent.ACTION_UP -> {
                        update(card)
                        val commit = FloatingInnerGroupTiming.commit(travel.coerceAtLeast(0f),
                            verticalMotion.velocityAt(e.eventTime) * direction, dp(32).toFloat(),
                            dp(12).toFloat(), dp(650).toFloat())
                        release(card, commit)
                        clear()
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        release(card, false)
                        clear()
                    }
                    MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                        release(card, false)
                        consumeDragTail = true
                        clear()
                    }
                }
                return true
            }
            if (!valid || card == null) { clear(); return false }
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (maxOf(abs(dx), abs(travel)) <= slop) return false
                    if (travel <= slop || travel <= abs(dx) * 1.5f ||
                        !(if (individualOpening) beginIndividualOpening(card)
                        else card.beginIndividualSwipeClose())) {
                        clear()
                        return false
                    }
                    val cancel = MotionEvent.obtain(e)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    cancelSwipe()
                    groupSwipeTarget = null
                    groupSwipeIdentity = null
                    individualGestureClaimed = true
                    deliberateListScroll = false
                    update(card)
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    // Fast release without a qualifying MOVE still belongs
                    // to the original individual direction and touch zone.
                    if (travel >= dp(32) && travel > abs(dx) * 1.5f &&
                        (if (individualOpening) beginIndividualOpening(card)
                         else card.beginIndividualSwipeClose())) {
                        val cancel = MotionEvent.obtain(e)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        cancelSwipe()
                        groupSwipeTarget = null
                        groupSwipeIdentity = null
                        update(card)
                        release(card, true)
                        clear(consumed = true)
                        return true
                    }
                    clear()
                }
                MotionEvent.ACTION_CANCEL,
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> clear()
            }
            return false
        }

        private fun routeGroupToggle(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                groupSwipeTarget = null
                groupSwipeIdentity = null
                groupSwipeDownTime = null
                groupSwipeClaimed = false
                groupOpenId = null
                groupDirection = 0
                if (!Prefs.floatingSwipeOpenGroup || !expanded() ||
                    findReadingBody(this, e) != null || hitsMedia(e)) return false
                val card = hitCard(this, e) ?: return false
                if (card.tapOverride == null || card.swipe.dismissing) return false
                // Only folded substacks own this route. Upward gestures on
                // any unfolded member belong to reading/list scrolling or
                // the individual bottom-edge router, never group collapse.
                if (!centerOfCard(card, e)) return false
                val tag = (card.parent as? StackView)?.tag as? String
                groupOpenId = tag?.takeIf {
                    it.startsWith("as:") || it.startsWith("cs:") }?.substring(3)
                if (groupOpenId == null) return false
                groupSwipeTarget = card
                groupSwipeIdentity = card.swipeIdentity()
                groupSwipeDownTime = e.downTime
                groupSwipeX = e.rawX
                groupSwipeY = e.rawY
                return false
            }
            val target = groupSwipeTarget
            val dx = e.rawX - groupSwipeX
            val down = e.rawY - groupSwipeY
            fun valid() = FloatingGestureSwitchGate.accepts(groupSwipeDownTime, e.downTime,
                Prefs.floatingSwipeOpenGroup) && target != null && expanded() && target.isAttachedToWindow &&
                target.isShown && target.parent is StackView && target.tapOverride != null &&
                !target.swipe.dismissing &&
                target.swipeIdentity() == groupSwipeIdentity && LockPolicy.allowsFloatingCards(context)
            fun claim() {
                if (groupSwipeClaimed) return
                val cancel = MotionEvent.obtain(e)
                cancel.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
                cancelSwipe()
                groupSwipeClaimed = true
                deliberateListScroll = false
            }
            fun clearGesture() {
                groupSwipeTarget = null
                groupSwipeIdentity = null
                groupSwipeClaimed = false
                groupOpenId = null
                groupDirection = 0
                single = false
                gesture = 0
                readingGesture = false
                readingBody = null
                headerDrag = false
                startedOnCard = false
            }
            fun startOpening(): Boolean {
                val id = groupOpenId ?: return false
                val card = target ?: return false
                if (!valid()) return false
                val direction = FloatingInnerGroupTiming.openDownDirection(down, dx,
                    maxOf(slop, dp(8).toFloat()))
                if (direction != 1) return false
                claim()
                groupDirection = direction
                if (!innerDrag.start(id, card, commitAllowed = { Prefs.floatingSwipeOpenGroup })) {
                    // Retain the pre-existing release-only toggle if the
                    // group cannot safely enter interactive layout.
                    return true
                }
                innerDrag.update((down * direction).coerceAtLeast(0f))
                removeCallbacks(recoverInnerDrag)
                postDelayed(recoverInnerDrag, 5000L)
                return true
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (groupSwipeClaimed) return true
                    if (!valid()) { groupSwipeTarget = null; return false }
                    if (abs(dx) > slop && abs(dx) >= abs(down)) {
                        groupSwipeTarget = null
                        return false
                    }
                    if (down > slop) {
                        if (groupOpenId != null) return startOpening()
                        groupSwipeTarget = null
                        return false
                    }
                    if (down < -slop) {
                        groupSwipeTarget = null
                        return false
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                    groupSwipeTarget = null
                    return groupSwipeClaimed
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val direction = if (groupDirection != 0) groupDirection
                        else if (groupOpenId != null && FloatingInnerGroupTiming.openDownDirection(down, dx, slop) == 1) 1
                        else 0
                    val distance = down * direction
                    val toggle = e.actionMasked == MotionEvent.ACTION_UP && valid() &&
                        distance >= dp(32) && distance > abs(dx) * 1.5f
                    if (toggle) claim()
                    val consumed = groupSwipeClaimed
                    if (consumed) {
                        clearGesture()
                        if (toggle && direction == 1) target?.tapOverride?.invoke()
                    } else {
                        groupSwipeTarget = null
                        groupSwipeIdentity = null
                        groupOpenId = null
                    }
                    return consumed
                }
            }
            return groupSwipeClaimed
        }

        private fun routeInnerDrag(e: MotionEvent): Boolean {
            if (!innerDrag.active) return false
            if (innerDrag.settling) return true
            if (groupSwipeClaimed && !Prefs.floatingSwipeOpenGroup) {
                removeCallbacks(recoverInnerDrag)
                innerDrag.release(false)
                groupSwipeClaimed = false
                groupSwipeTarget = null
                consumeDragTail = e.actionMasked != MotionEvent.ACTION_UP &&
                    e.actionMasked != MotionEvent.ACTION_CANCEL
                return true
            }
            val distance = ((e.rawY - groupSwipeY) * groupDirection).coerceAtLeast(0f)
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    innerDrag.update(distance)
                    removeCallbacks(recoverInnerDrag)
                    postDelayed(recoverInnerDrag, 5000L)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(recoverInnerDrag)
                    // A window relayout may cancel the touch stream. Keep a
                    // deliberate accepted swipe, but never commit a tiny pull.
                    if (e.actionMasked == MotionEvent.ACTION_UP) innerDrag.update(distance)
                    val travel = innerDrag.distance
                    val velocity = verticalMotion.velocityAt(e.eventTime) * groupDirection
                    val commit = Prefs.floatingSwipeOpenGroup && LockPolicy.allowsFloatingCards(context) &&
                        FloatingInnerGroupTiming.commit(travel, velocity, dp(32).toFloat(),
                            dp(12).toFloat(), dp(650).toFloat())
                    innerDrag.release(commit)
                    groupSwipeClaimed = false
                    groupSwipeTarget = null
                    groupSwipeIdentity = null
                    groupOpenId = null
                    groupDirection = 0
                    single = false
                    gesture = 0
                    readingGesture = false
                    readingBody = null
                    headerDrag = false
                    startedOnCard = false
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_DOWN -> {
                    removeCallbacks(recoverInnerDrag)
                    innerDrag.release(false)
                    groupSwipeClaimed = false
                    groupSwipeTarget = null
                }
            }
            return true
        }

        private fun findReadingBody(view: View, e: MotionEvent): CardDetailScroll? {
            if (!view.isShown) return null
            val at = IntArray(2)
            view.getLocationOnScreen(at)
            if (e.rawX < at[0] || e.rawX >= at[0] + view.width ||
                e.rawY < at[1] || e.rawY >= at[1] + view.height) return null
            if (view is CardDetailScroll) return view.takeIf { it.ownsReadingGesture() }
            if (view is android.view.ViewGroup) {
                for (i in view.childCount - 1 downTo 0)
                    findReadingBody(view.getChildAt(i), e)?.let { return it }
            }
            return null
        }

        private fun hitsRunningLabel(e: MotionEvent): Boolean {
            val rows = getChildAt(0) as? LinearLayout ?: return false
            val at = IntArray(2)
            for (i in 0 until rows.childCount) {
                val child = rows.getChildAt(i)
                if (!child.isShown || !FloatingRunningSection.isSectionRow(child.tag)) continue
                child.getLocationOnScreen(at)
                if (e.rawX >= at[0] && e.rawX < at[0] + child.width &&
                    e.rawY >= at[1] && e.rawY < at[1] + child.height) return true
            }
            return false
        }

        private fun bodyCanScrollBack(): Boolean {
            val body = readingBody ?: return false
            return body.isAttachedToWindow && body.ownsReadingGesture() &&
                body.canScrollVertically(-1)
        }

        private fun collapseEdgeAvailable(): Boolean =
            !canScrollVertically(-1) && !bodyCanScrollBack()

        // Keep the existing top-edge test. Sides and real members of an
        // already open group may fold the main pile. A folded nested group
        // still owns its center-down disclosure gesture.
        private fun mainFoldAllowed(): Boolean =
            !individualOpening && (!middleFoldOrigin || (middleFoldEligible && Prefs.floatingSwipeMiddleFold)) &&
                FloatingMainFoldGate.allows(hasOpenSubstack(), cardSideFold, openGroupCenterFold)

        // A short, deliberate flick from the card outside its reading region
        // may fold even when the outer list has been scrolled. Longer gestures
        // remain ordinary list navigation. Keep the true DOWN origin separate
        // from the edge-handoff origin so scrolling does not erase a flick.
        private fun directCloseFlick(e: MotionEvent): Boolean =
            startedOnCard && readingBody == null && !mediaTouch &&
                FloatingCascadeTiming.directFoldFlick(e.rawY - startY, e.rawX - startX,
                    pileSlop, slop, verticalMotion.velocityAt(e.eventTime),
                    dp(FloatingCascadeTiming.PILE_RELEASE_DP).toFloat(),
                    dp(48).toFloat(), dp(300).toFloat(),
                    dp(FloatingCascadeTiming.PILE_FLICK_DISTANCE_DP).toFloat())

        // Distance already used to scroll text/the list is not a collapse
        // gesture. Start a fresh displacement once both reach their top.
        private fun resetCollapseOrigin(e: MotionEvent) {
            x = e.rawX
            y = e.rawY
            downTime = e.eventTime
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            // An expanded media gesture belongs to the media row. The seek bar
            // and every ordinary notification keep their original touch path.
            if (mediaDownTarget != null) return false
            // Preserve inner reading touch ownership; native nested scrolling
            // still delivers unconsumed vertical movement to this ScrollView.
            if (expanded() && readingGesture) return false
            return super.onInterceptTouchEvent(e)
        }

        override fun performClick(): Boolean {
            if (!expanded()) {
                super.performClick()
                open(true)
                return true
            }
            return super.performClick()
        }

        /** Claim only an upward gesture that began on the normal media pill.
         * Existing horizontal capsule swipes and the expanded-player down
         * gesture retain their original routes. */
        private fun routeMediaUpSwipe(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    mediaUpClaimed = false
                    mediaUpTarget = null
                    val rows = getChildAt(0) as? LinearLayout ?: return false
                    for (i in 0 until rows.childCount) {
                        val player = rows.getChildAt(i) as? MediaPlayerView ?: continue
                        if (player.canStartMediaUpSwipe(e)) {
                            mediaUpTarget = player
                            mediaUpX = e.rawX
                            mediaUpY = e.rawY
                            break
                        }
                    }
                    return false
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    val player = mediaUpTarget ?: run {
                        val claimed = mediaUpClaimed
                        if (e.actionMasked == MotionEvent.ACTION_UP) mediaUpClaimed = false
                        return claimed
                    }
                    val dx = e.rawX - mediaUpX
                    val dy = e.rawY - mediaUpY
                    val up = e.actionMasked == MotionEvent.ACTION_UP
                    // Lock out a horizontal or downward start before the
                    // pill's original action overlay can claim the stream.
                    if (!mediaUpClaimed && ((abs(dx) > slop && abs(dx) >= abs(dy)) ||
                            (dy > slop && dy >= abs(dx)))) {
                        mediaUpTarget = null
                        return false
                    }
                    if (!mediaUpClaimed && player.isAttachedToWindow &&
                        !player.floatingMediaExpanded &&
                        MediaRefinements.upwardSwipe(dx, dy,
                            maxOf(slop, dp(MediaRefinements.MEDIA_UP_CLAIM_DP).toFloat()))) {
                        val cancel = MotionEvent.obtain(e)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        mediaUpClaimed = true
                        collapsedTouch = false
                        single = false
                        mediaCancelled = true
                        clearDepthPress()
                        cancelSwipe()
                    }
                    if (mediaUpClaimed) {
                        if (up) {
                            mediaUpTarget = null
                            mediaUpClaimed = false
                            if (player.isAttachedToWindow &&
                                LockPolicy.allowsFloatingCards(context) &&
                                MediaRefinements.upwardSwipe(dx, dy,
                                    maxOf(slop, dp(MediaRefinements.MEDIA_UP_COMMIT_DP).toFloat())))
                                player.expandFromMediaSwipe()
                        }
                        return true
                    }
                    if (up) mediaUpTarget = null
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    val claimed = mediaUpClaimed
                    mediaUpTarget = null
                    // If the child already lost its stream, consume the tail.
                    mediaUpClaimed = claimed && e.actionMasked != MotionEvent.ACTION_CANCEL
                    return claimed
                }
            }
            if (e.actionMasked == MotionEvent.ACTION_UP) mediaUpClaimed = false
            return mediaUpClaimed
        }

        private fun routeMediaDownSwipe(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    mediaDownClaimed = false
                    mediaSideClaimed = false
                    mediaDownTarget = null
                    mediaSideEligible = false
                    val rows = getChildAt(0) as? LinearLayout ?: return false
                    for (i in 0 until rows.childCount) {
                        val player = rows.getChildAt(i) as? MediaPlayerView ?: continue
                        if (player.canStartMediaDownSwipe(e)) {
                            mediaDownTarget = player
                            mediaSideEligible = player.canStartMediaSideSwipe(e)
                            mediaDownX = e.rawX
                            mediaDownY = e.rawY
                            break
                        }
                    }
                    return false
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    val player = mediaDownTarget ?: return false
                    val dx = e.rawX - mediaDownX
                    val dy = e.rawY - mediaDownY
                    val up = e.actionMasked == MotionEvent.ACTION_UP
                    val side = mediaSideEligible && player.canSwitchFloatingPlayer &&
                        MediaRefinements.sidewaysSwipe(dx, dy, slop)
                    if (!mediaDownClaimed && !side && abs(dx) > slop && abs(dx) >= abs(dy)) {
                        mediaDownTarget = null
                        return false
                    }
                    if (!mediaDownClaimed && player.isAttachedToWindow && player.floatingMediaExpanded &&
                        (side || MediaRefinements.downwardSwipe(dx, dy,
                            maxOf(slop, dp(MediaRefinements.MEDIA_DOWN_CLAIM_DP).toFloat())))) {
                        val cancel = MotionEvent.obtain(e)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        mediaDownClaimed = true
                        mediaSideClaimed = side
                        collapsedTouch = false
                        single = false
                        mediaCancelled = true
                        clearDepthPress()
                        cancelSwipe()
                    }
                    if (mediaDownClaimed) {
                        if (up) {
                            mediaDownTarget = null
                            mediaDownClaimed = false
                            val sideways = mediaSideClaimed
                            mediaSideClaimed = false
                            if (player.isAttachedToWindow && player.floatingMediaExpanded) {
                                if (sideways) {
                                    if (MediaRefinements.sidewaysSwipe(dx, dy,
                                            maxOf(slop, dp(MediaRefinements.MEDIA_SIDE_COMMIT_DP).toFloat())))
                                        player.switchFloatingPlayer(if (dx < 0f) 1 else -1)
                                } else if (MediaRefinements.downwardSwipe(dx, dy,
                                        maxOf(slop, dp(MediaRefinements.MEDIA_DOWN_COMMIT_DP).toFloat())))
                                    player.collapseFromMediaSwipe()
                            }
                        }
                        return true
                    }
                    if (up) mediaDownTarget = null
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    val claimed = mediaDownClaimed
                    mediaDownTarget = null
                    mediaDownClaimed = false
                    mediaSideClaimed = false
                    return claimed
                }
            }
            return false
        }

        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                boundaryTouchActive = true
                removeCallbacks(boundaryFit)
                (parent as? View)?.invalidate()
            } else if (e.actionMasked == MotionEvent.ACTION_CANCEL ||
                e.actionMasked == MotionEvent.ACTION_UP) {
                boundaryTouchActive = false
                scheduleBoundaryFit()
                (parent as? View)?.invalidate()
            }
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE ||
                e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                geometryTraceUntil = android.os.SystemClock.uptimeMillis() + 700L
            }
            if (consumeDragTail) {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) consumeDragTail = false
                else {
                    if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL)
                        consumeDragTail = false
                    return true
                }
            }
            if (e.actionMasked == MotionEvent.ACTION_DOWN && !liveDrag) {
                cardSideFold = false
                openGroupCenterFold = false
                middleFoldOrigin = false
                middleFoldEligible = false
                // The next DOWN owns a new direction; a rejected compact
                // center-down remains reserved until this fresh touch.
                if (!individualGestureClaimed) {
                    individualOpening = false
                    individualGestureTarget = null
                    individualGestureIdentity = null
                    individualDownTime = null
                }
                if (!groupSwipeClaimed) {
                    groupSwipeTarget = null
                    groupSwipeIdentity = null
                    groupSwipeDownTime = null
                    groupOpenId = null
                }
                // A new touch owns ordinary scrolling. Do not keep a tap
                // opening alignment active underneath it.
                if (!individualGestureClaimed && individualGestureSettling?.individualSwipeOpening != true)
                    openingAnchor = null
            }
            recordVerticalMotion(e)
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_CANCEL ||
                e.actionMasked == MotionEvent.ACTION_UP) deliberateListScroll = false
            if (liveDrag) {
                if (!dragOpening && middleFoldOrigin && !Prefs.floatingSwipeMiddleFold) {
                    consumeDragTail = e.actionMasked != MotionEvent.ACTION_UP &&
                        e.actionMasked != MotionEvent.ACTION_CANCEL
                    finishLiveDrag(false)
                    return true
                }
                lastDragEvent = android.os.SystemClock.uptimeMillis()
                when (e.actionMasked) {
                    MotionEvent.ACTION_MOVE -> updateLiveDrag(e)
                    MotionEvent.ACTION_UP -> {
                        // A release sample alone must not undo a collapse that
                        // was already accepted on MOVE. Genuine reversal on
                        // MOVE still updates collapseIntent and cancels it.
                        val acceptedMove = acceptedDrag
                        updateLiveDrag(e)
                        finishLiveDrag(FloatingCascadeTiming.mainRelease(acceptedMove, acceptedDrag, dragOpening))
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        // A claimed, accepted swipe may lose its stream while
                        // the child contracts. Keep that accepted endpoint;
                        // explicit reversal and multi-touch still cancel.
                        finishLiveDrag(acceptedDrag)
                    }
                    MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                        consumeDragTail = true
                        finishLiveDrag(false)
                    }
                    MotionEvent.ACTION_DOWN -> {
                        consumeDragTail = true
                        finishLiveDrag(dragOpening && acceptedDrag)
                    }
                }
                return true
            }
            if (individualGestureClaimed && routeIndividualGesture(e)) return true
            // Let the short release settle reach its endpoint; a fresh touch
            // must not snap the card open or undo an accepted collapse.
            if (individualGestureSettling?.individualSwipeClosing == true ||
                individualGestureSettling?.individualSwipeOpening == true) {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) consumeDragTail = true
                return true
            }
            individualGestureSettling = null
            if (routeInnerDrag(e)) return true
            if (folding()) return true
            if (routeMediaUpSwipe(e)) return true
            if (routeMediaDownSwipe(e)) return true
            // A folded card is the opener: intercept only its bounded window, not the keyguard.
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                collapsedTouch = !expanded()
                clearDepthPress()
                if (collapsedTouch && Prefs.floatingCardDepth > 0) {
                    depthPressedCard = hitCard(this, e)
                    depthPressedCard?.setDepthPressed(true)
                }
            } else if (e.actionMasked != MotionEvent.ACTION_MOVE ||
                abs(e.rawX - x) > slop || abs(e.rawY - y) > slop) {
                clearDepthPress()
            }
            if (groupSwipeClaimed && routeGroupToggle(e)) return true
            if (routeCardSwipe(e)) {
                individualGestureTarget = null
                individualGestureIdentity = null
                groupSwipeTarget = null
                groupSwipeIdentity = null
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                    collapsedTouch = false
                    single = false
                    gesture = 0
                    readingGesture = false
                    readingBody = null
                    headerDrag = false
                    startedOnCard = false
                    cancelSwipe()
                }
                return true
            }
            if (expanded() && !collapsedTouch && routeIndividualGesture(e)) return true
            if (expanded() && !collapsedTouch && routeGroupToggle(e)) return true
            if (collapsedTouch) {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        x = e.rawX; y = e.rawY
                        downTime = e.eventTime
                        single = true
                        moved = false
                        mediaTouch = hitsMedia(e)
                        mediaCancelled = false
                        heldFoldedCard = if (mediaTouch) null else hitCard(this, e)
                        heldFoldedIdentity = heldFoldedCard?.swipeIdentity()
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> single = false
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - x
                        val dy = e.rawY - y
                        if (abs(dx) > slop || abs(dy) > slop) moved = true
                        if (!mediaTouch && single && verticalIntent(-dy, dx)) {
                            moved = true
                            if (startLiveDrag(e, true)) return true
                        }
                        if (mediaTouch && !mediaCancelled && single && -dy > dp(32) && -dy > abs(dx)) {
                            val cancel = MotionEvent.obtain(e)
                            cancel.action = MotionEvent.ACTION_CANCEL
                            super.dispatchTouchEvent(cancel)
                            cancel.recycle()
                            mediaCancelled = true
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        single = false
                        heldFoldedCard = null
                        heldFoldedIdentity = null
                        collapsedTouch = false
                    }
                    MotionEvent.ACTION_UP -> {
                        val dx = e.rawX - x
                        val dy = e.rawY - y
                        val swipe = if (mediaTouch) -dy > dp(32) && -dy > abs(dx)
                            else releaseSwipe(e, true)
                        val stationary = !moved && abs(dx) <= slop && abs(dy) <= slop
                        val held = e.eventTime - downTime >= ViewConfiguration.getLongPressTimeout()
                        val tap = stationary && !held
                        val longCard = heldFoldedCard?.takeIf {
                            single && !mediaTouch && stationary && held && !swipe &&
                                it.isAttachedToWindow && it.isShown && !it.swipe.dismissing &&
                                it.swipeIdentity() == heldFoldedIdentity && hitCard(this, e) === it
                        }
                        heldFoldedCard = null
                        heldFoldedIdentity = null
                        collapsedTouch = false
                        // Restore finger-follow opening on the main card only.
                        // Cancel a media drag without treating it as a transport tap.
                        if (single && mediaTouch && swipe && !mediaCancelled) {
                            val cancel = MotionEvent.obtain(e)
                            cancel.action = MotionEvent.ACTION_CANCEL
                            super.dispatchTouchEvent(cancel)
                            cancel.recycle()
                            mediaCancelled = true
                        }
                        if (longCard != null && LockPolicy.allowsFloatingCards(context)) {
                            longCard.performLongClick()
                        } else if (single && !mediaTouch && (swipe || tap)) {
                            if (swipe) open(false) else performClick()
                        }
                        single = false
                    }
                }
                if (mediaTouch && !mediaCancelled) return super.dispatchTouchEvent(e)
                return true
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = e.rawX; y = e.rawY
                    downTime = e.eventTime
                    readingBody = findReadingBody(this, e)
                    readingGesture = readingBody != null
                    mediaTouch = hitsMedia(e)
                    val card = hitCard(this, e)
                    val runningLabel = hitsRunningLabel(e)
                    startedOnCard = card != null || runningLabel
                    cardSideFold = card != null && !card.swipe.dismissing &&
                        !centerOfCard(card, e) && !mediaTouch
                    openGroupCenterFold = card != null && !card.swipe.dismissing && !mediaTouch &&
                        centerOfCard(card, e) && card.groupCloseId != null && card.parent !is StackView
                    headerDrag = (runningLabel ||
                        card?.isFloatingHeaderTouch(e.rawX, e.rawY) == true) &&
                        !readingGesture && !mediaTouch
                    startX = e.rawX
                    startY = e.rawY
                    atTop = collapseEdgeAvailable()
                    middleFoldOrigin = !cardSideFold
                    // Middle-origin scrolling owns the entire stream if it
                    // started away from the top or in a reading body.
                    // Disabled group disclosure must not turn into an
                    // accidental whole-stack collapse from that same face.
                    val disabledGroupOrigin = !Prefs.floatingSwipeOpenGroup &&
                        card?.parent is StackView && card?.tapOverride != null
                    middleFoldEligible = FloatingMainFoldGate.middleEligible(atTop, readingGesture,
                        Prefs.floatingSwipeMiddleFold, disabledGroupOrigin)
                    collapseIntent.reset(0f, false)
                    gesture = 0
                    single = true
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                    single = false
                    readingBody = null
                    headerDrag = false
                    startedOnCard = false
                    if (gesture != 0) { gesture = 0; return true }
                }
                MotionEvent.ACTION_MOVE -> if (single && gesture == 0) {
                    // Only a deliberate outer vertical gesture can consume reserve.
                    // Automatic ScrollView layout/focus corrections must not release it.
                    if (!readingGesture && !mediaTouch &&
                        abs(e.rawY - startY) > slop && abs(e.rawY - startY) > abs(e.rawX - startX)) {
                        deliberateListScroll = true
                    }
                    // Header drags are an explicit fold affordance at any
                    // scroll position. Ordinary reading/list drags retain the
                    // edge handoff when there is still content to scroll.
                    val edgeNow = collapseEdgeAvailable()
                    if (middleFoldOrigin && !edgeNow) middleFoldEligible = false
                    if (!edgeNow || !atTop) resetCollapseOrigin(e)
                    atTop = edgeNow
                    if (expanded() && mainFoldAllowed() && edgeNow && !mediaTouch && groupSwipeTarget == null &&
                        verticalIntent(e.rawY - y, e.rawX - x) &&
                        (!middleFoldOrigin || releaseSwipe(e, false))) {
                        val cancel = MotionEvent.obtain(e)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        // Preserve the release-only fallback if geometry is unavailable.
                        cancelSwipe()
                        gesture = -1
                        collapseIntent.reset(e.rawY - y, releaseSwipe(e, false))
                        if (collapseIntent.accepted && startLiveDrag(e, false)) return true
                    }
                } else if (single && gesture == -1 && !mediaTouch) {
                    if (mainFoldAllowed() && updateCollapseIntent(e) && startLiveDrag(e, false)) return true
                }
                MotionEvent.ACTION_UP -> {
                    if (gesture != 0) {
                        val action = gesture
                        gesture = 0
                        if (action < 0 && mainFoldAllowed() && updateCollapseIntent(e)) close()
                        return true
                    }
                    // A short, fast DOWN-to-UP gesture can skip an eligible
                    // MOVE entirely. Preserve media and internal reading taps.
                    if (single && mainFoldAllowed() && !mediaTouch && groupSwipeTarget == null &&
                        atTop && collapseEdgeAvailable() && releaseSwipe(e, false)) {
                        val cancel = MotionEvent.obtain(e)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        single = false
                        close()
                        return true
                    }
                }
            }
            return if (gesture != 0) true else super.dispatchTouchEvent(e)
        }
    }
    /** Stable bounded surface; only the child viewport changes size. */
    private class StableStackWindow(ctx: Context, private val safeHeight: Int,
        private val viewportTouchOnly: () -> Boolean,
        private val allowPillPassThrough: () -> Boolean) : FrameLayout(ctx) {

        // Android 13+ exposes an input region independently of the visual
        // surface. Preserve the stable full-height window and all child
        // measurements. Both idle layouts release empty space outside their
        // measured viewport. The viewport includes media, cards, rear layers,
        // shadows and their existing gesture padding.
        private val viewportLocation = IntArray(2)
        private val windowLocation = IntArray(2)
        private var appliedTouchBounds: Region? = null
        private var touchBoundsApplied = false
        private val boundaryPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val overflowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val boundaryRect = RectF()
        private val boundaryCardLocation = IntArray(2)
        private val boundaryRootLocation = IntArray(2)
        private val boundaryFeedback = FloatingTopBoundaryFeedback()

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            val viewport = getChildAt(0) as? CardScroll
            val rows = viewport?.getChildAt(0) as? FloatingPileRows
            // The separate draw-only icon strip must obey the same resting
            // boundary when it shares a media row with the viewport.
            val trim = viewport?.clipBounds
            if (viewport != null && trim != null && rows != null && (0 until rows.childCount).any {
                    rows.getChildAt(it) is FloatingActionPills || rows.getChildAt(it) is MediaPlayerView ||
                        rows.getChildAt(it).tag == "pile:icons"
                }) {
                val save = canvas.save()
                canvas.clipRect(viewport.left + trim.left, viewport.top + trim.top,
                    viewport.left + trim.right, viewport.top + trim.bottom)
                rows.recentIcons.draw(canvas)
                canvas.restoreToCount(save)
            } else rows?.recentIcons?.draw(canvas)
            viewport?.drawBoundaryIndicators(canvas, overflowPaint)
            val eligible = viewport?.boundaryFeedbackEligible() == true
            val atTop = eligible && viewport?.canScrollVertically(-1) == false
            val now = android.os.SystemClock.uptimeMillis()
            val pulse = boundaryFeedback.update(eligible, atTop, now, ValueAnimator.areAnimatorsEnabled())
            val card = if (atTop) viewport?.topBoundaryCard() else null
            if (card == null) return
            card.getLocationInWindow(boundaryCardLocation)
            getLocationInWindow(boundaryRootLocation)
            val left = (boundaryCardLocation[0] - boundaryRootLocation[0]).toFloat()
            val top = (boundaryCardLocation[1] - boundaryRootLocation[1]).toFloat()
            val right = left + card.width
            val bottom = top + card.height
            if (bottom <= 0f || top >= height || right <= 0f || left >= width) return
            val red = Color.rgb(232, 58, 65)
            if (pulse > 0f) {
                boundaryRect.set(left, top, right, bottom)
                boundaryPaint.color = red
                boundaryPaint.alpha = (80 * pulse).toInt()
                val save = canvas.save()
                canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
                canvas.drawRoundRect(boundaryRect, context.dp(18).toFloat(), context.dp(18).toFloat(), boundaryPaint)
                canvas.restoreToCount(save)
            }
            // Keep the two boundary flashes, but no permanent red bar.
            if (boundaryFeedback.animating(now)) postInvalidateOnAnimation()
        }
        private val touchRegionDraw = ViewTreeObserver.OnPreDrawListener {
            syncTouchRegion()
            val viewport = getChildAt(0) as? CardScroll
            val rows = viewport?.getChildAt(0) as? FloatingPileRows
            if (rows?.recentIcons?.prepare(this, viewport, rows) == true)
                invalidate()
            // Retain the exact original count row and margins. Fall back
            // to its badge whenever the capsule cannot show the full counter.
            if (rows != null) {
                for (i in 0 until rows.childCount) {
                    val row = rows.getChildAt(i)
                    if (row.tag == "pile:count" && row is FrameLayout) {
                        (row.getChildAt(0) as? OuterCountBadgeView)?.integratedInIcons =
                            rows.recentIcons.drawsCounter
                        break
                    }
                }
            }
            true
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            // Region changes remain SDK-gated in syncTouchRegion. Drawing
            // the optional icons needs the same layout sample on older SDKs.
            viewTreeObserver.addOnPreDrawListener(touchRegionDraw)
        }

        override fun onDetachedFromWindow() {
            if (viewTreeObserver.isAlive)
                viewTreeObserver.removeOnPreDrawListener(touchRegionDraw)
            appliedTouchBounds = null
            touchBoundsApplied = false
            boundaryFeedback.reset()
            super.onDetachedFromWindow()
        }

        fun restoreFullTouchRegion() = syncTouchRegion(forceFull = true)

        private fun syncTouchRegion(forceFull: Boolean = false) {
            if (Build.VERSION.SDK_INT < 33 || width <= 0 || height <= 0) return
            val surface = rootSurfaceControl ?: return
            val viewport = getChildAt(0)
            // Keep full input during a fold, but release the unused upper
            // surface in either idle layout. Existing gestures still own
            // their Android touch streams; never synthesize events.
            val compactBounds = if (!forceFull && viewportTouchOnly() && viewport != null && viewport.isShown &&
                viewport.width > 0 && viewport.height > 0) {
                getLocationInWindow(windowLocation)
                viewport.getLocationInWindow(viewportLocation)
                val trim = viewport.clipBounds
                StableExpandedSurface.compactTouchBounds(width, height,
                    viewportLocation[0] - windowLocation[0] + (trim?.left ?: 0),
                    viewportLocation[1] - windowLocation[1] + (trim?.top ?: 0),
                    trim?.width() ?: viewport.width, trim?.height() ?: viewport.height)
            } else null
            // Always send an explicit rectangle, including during transitions.
            // Resetting to null may leave the previous viewport insets active
            // on some devices. Never rely on that reset to recover input.
            val bounds = StableExpandedSurface.touchBounds(width, height, compactBounds)
            val region = Region(bounds)
            // The capsule is intentionally right-aligned inside a wide row.
            // Release the transparent remainder to the native lockscreen,
            // without moving the media, shrinking the surface or changing
            // an already-delivered Android touch stream.
            if (!forceFull && allowPillPassThrough() && viewport is CardScroll) {
                val rows = viewport.getChildAt(0) as? LinearLayout
                if (rows != null) {
                    getLocationInWindow(windowLocation)
                    val at = IntArray(2)
                    for (i in 0 until rows.childCount) {
                        val row = rows.getChildAt(i)
                        if (!row.isShown || row.height <= 0) continue
                        if (row.tag == "pile:icons" || row.tag == "pile:rear-space") {
                            // A drawing-only strip and rear decoration never
                            // intercept the native lockscreen.
                            row.getLocationInWindow(at)
                            val y = at[1] - windowLocation[1]
                            region.op(Rect(0, y, width, y + row.height), Region.Op.DIFFERENCE)
                            continue
                        }
                        val pill = when (row) {
                            is FloatingActionPills -> row.compactTouchBoundsInWindow()
                            is MediaPlayerView -> row.compactPillTouchBoundsInWindow()
                            else -> null
                        } ?: continue
                        pill.offset(-windowLocation[0], -windowLocation[1])
                        row.getLocationInWindow(at)
                        val top = at[1] - windowLocation[1]
                        val band = Rect(0, top, width, top + row.height)
                        StableExpandedSurface.releasePillGutters(region, band, pill)
                    }
                }
            }
            if (!forceFull && touchBoundsApplied && region == appliedTouchBounds) return
            try {
                surface.setTouchableRegion(region)
                appliedTouchBounds = Region(region)
                touchBoundsApplied = true
            } catch (_: RuntimeException) {
                // Unsupported vendor behavior must not break the visual
                // overlay or block drawing. Keep the original touch mode.
                runCatching { surface.setTouchableRegion(Region(0, 0, width, height)) }
                touchBoundsApplied = false
                appliedTouchBounds = null
            }
        }

        override fun onMeasure(w: Int, h: Int) {
            val cap = StableExpandedSurface.height(safeHeight,
                View.MeasureSpec.getMode(h), View.MeasureSpec.getSize(h))
            super.onMeasure(w, if (cap == null) h else
                View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.EXACTLY))
        }
    }
    private companion object { val WAKE_TOKEN = Any() }
}

/** A candidate belongs only to the touch stream that captured it. */
internal object FloatingGestureSwitchGate {
    fun accepts(capturedDownTime: Long?, eventDownTime: Long, enabled: Boolean): Boolean =
        enabled && capturedDownTime != null && capturedDownTime == eventDownTime
}

/** Open groups normally block main folding. Card sides and central
 * gestures on unfolded members are exceptions; the caller must reach the edge. */
internal object FloatingMainFoldGate {
    fun allows(openSubstack: Boolean, cardSideOrigin: Boolean, openGroupCenterOrigin: Boolean = false): Boolean =
        !openSubstack || cardSideOrigin || openGroupCenterOrigin

    fun middleEligible(atTopOnDown: Boolean, readingBody: Boolean,
        enabled: Boolean = true, disabledGroupOrigin: Boolean = false): Boolean =
        enabled && atTopOnDown && !readingBody && !disabledGroupOrigin

    fun longEnough(vertical: Float, slop: Float, requiredTravel: Float): Boolean =
        vertical - slop >= requiredTravel
}

/** A full safe-height surface independent of compact/expanded/gesture state. */
internal object StableExpandedSurface {
    /** An expanded, transitioning or unresolved viewport must have the
     * complete original input area. Always use explicit non-null bounds. */
    fun touchBounds(windowWidth: Int, windowHeight: Int, compact: Rect?): Rect =
        compact?.let { Rect(it) } ?: Rect(0, 0, windowWidth, windowHeight)

    /** Clip a measured viewport to the unchanged window, or retain the
     * original input region when live geometry is unavailable. */
    fun compactTouchBounds(windowWidth: Int, windowHeight: Int,
        left: Int, top: Int, viewportWidth: Int, viewportHeight: Int): Rect? {
        if (windowWidth <= 0 || windowHeight <= 0 ||
            viewportWidth <= 0 || viewportHeight <= 0) return null
        val bounds = Rect(left, top, left + viewportWidth, top + viewportHeight)
        return if (bounds.intersect(0, 0, windowWidth, windowHeight)) bounds else null
    }

    /** Subtract only empty space on the media row. Never add input area. */
    fun releasePillGutters(region: Region, band: Rect, pill: Rect) {
        if (band.isEmpty || pill.isEmpty || !Rect.intersects(band, pill)) return
        val hit = Region(region)
        hit.op(pill, Region.Op.INTERSECT)
        hit.op(band, Region.Op.INTERSECT)
        region.op(band, Region.Op.DIFFERENCE)
        region.op(hit, Region.Op.UNION)
    }

    fun height(safeHeight: Int, measureMode: Int, available: Int): Int? {
        if (safeHeight <= 0) return null
        return if (measureMode == View.MeasureSpec.UNSPECIFIED || available <= 0) safeHeight
            else minOf(safeHeight, available)
    }
}

/** Absolute bounds for the media-only window, independent of notification layout. */
internal object MediaPopupGeometry {
    fun top(safeTop: Int, safeBottom: Int, anchorBottom: Int, height: Int): Int? {
        if (height <= 0 || anchorBottom > safeBottom || anchorBottom <= safeTop ||
                height > anchorBottom - safeTop) return null
        return anchorBottom - height
    }
}
