// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.ScrollView
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import app.chronotif.Act
import app.chronotif.Apps
import app.chronotif.Content
import app.chronotif.Entry
import app.chronotif.Images
import app.chronotif.Prefs
import app.chronotif.R
import app.chronotif.Viewable
import app.chronotif.core.Kind
import app.chronotif.core.ActionButtonOrder

/** [id] names the card: a notification's key, or one of a conversation's message cards. */
interface CardCallbacks {
    fun onTap(e: Entry, c: Content)
    /** Explicit floating-card long press; ordinary taps must never request app launch. */
    fun onFloatingLongPress(e: Entry) {}
    fun onToggleExpand(e: Entry, id: String)
    fun onAction(e: Entry, id: String, index: Int)
    fun onSendReply(e: Entry, id: String, index: Int, text: CharSequence)
    fun onDismiss(e: Entry)
    /** Presentation-only marker for an actual completed horizontal exit. */
    fun onFloatingSwipeReleased(card: CardView) {}
    /** Opens [items] full screen at [start], over the window that holds [anchor]. */
    fun onViewImages(anchor: View, e: Entry, items: List<Viewable>, start: Int)
    /** Holds the card showing [c] (sent at [at]) up on its own, over the window that holds [anchor]. */
    fun onPreview(anchor: View, e: Entry, c: Content, at: Long)
}

/** One notification, iOS-style: app icon or avatar, title + time, body, optional large icon; expands in place. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class CardView(context: Context, private val cb: CardCallbacks,
    private val inlineLockDetails: Boolean = false, private val expandedCardMaxHeight: Int = 0,
    private val allowHeightMorph: () -> Boolean = { true }) : LinearLayout(context) {

    enum class Style { FULL, RECEDED, COMPACT }

    private val pal = Palette(context)
    private val samsungRim = MediaSurfaceOutline(context)
    private val iconBox = AvatarView(context)
    private val top = LinearLayout(context)
    private val app = Ui.text(context, 12f, pal.textSecondary, lines = 1)
    private val title = Ui.text(context, 15f, pal.text, bold = true, lines = 1)
    private val time = Ui.text(context, 13f, pal.textSecondary, lines = 1)
    private val chevron = ImageView(context)
    private val body = Ui.text(context, 15f, pal.text)
    /** The right-hand thumbnail: a message's Attachment, or another notification's large icon. */
    private val large = ImageView(context)
    private val thumbPlay = ImageView(context)
    private val morePhotos = Ui.text(context, 11f, 0xFFFFFFFF.toInt(), bold = true, lines = 1)
    private val thumb = FrameLayout(context)
    private val more = LinearLayout(context)
    private val lines = LinearLayout(context)
    private val picture = ImageView(context)
    private val inlinePhotos = LinearLayout(context).apply { orientation = VERTICAL }
    private val detailBody = Ui.text(context, 15f, pal.text)
    private val details = CardDetailScroll(context)
    private var detailKey: String? = null
    private var detailText: String? = null
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
    private val actions = LinearLayout(context)
    private val reply = LinearLayout(context)
    private val replyInput = EditText(context)
    private val replySend = ImageView(context)

    private var entry: Entry? = null
    private var id = ""
    private var at = 0L
    private var style: Style? = null
    private var cardExpanded = false
    private val heightMorph = FloatingHeightMorph(this).apply {
        shapeFrame = { fraction ->
            if (fraction == null) clearShapeMotion(0)
            else advanceShapeMotion(0, fraction)
        }
        revealFrame = { fraction, travel ->
            if (fraction == null) {
                resetIndividualContentMotion()
                resetOpeningIcon()
            } else {
                applyIndividualContentMotion(fraction, travel)
                updateOpeningIcon(fraction)
            }
        }
    }

    // Capture the actual visible positions before the layout handoff. The
    // existing icon clock also carries the timestamp, chevron and thumbnail.
    internal data class FacePoint(val x: Float, val y: Float, val rotation: Float)
    internal data class TextAnchor(val x: Float, val baseline: Float, val rtl: Boolean, val height: Int)
    internal data class GlassFace(val icon: FacePoint?, val title: TextAnchor?, val body: TextAnchor?)
    internal data class FacePositions(val iconTop: Float?, val timestamp: FacePoint?,
        val arrow: FacePoint?, val thumbnail: FacePoint?, val glass: GlassFace? = null,
        val titleAnchor: TextAnchor? = null, val appLabel: FacePoint? = null)

    private fun usesGlassFaceMotion(): Boolean =
        inlineLockDetails && !Prefs.floatingSamsungStyle && Prefs.floatingCardShape == 3

    private fun textAnchor(view: android.widget.TextView): TextAnchor? {
        val point = facePoint(view) ?: return null
        val layout = view.layout ?: return null
        if (layout.lineCount == 0) return null
        val rtl = layout.getParagraphDirection(0) < 0
        val x = point.x + view.compoundPaddingLeft - view.scrollX +
            if (rtl) layout.getLineRight(0) else layout.getLineLeft(0)
        return TextAnchor(x, point.y + view.baseline - view.scrollY, rtl, view.height)
    }

    private fun glassFace(): GlassFace? = if (usesGlassFaceMotion()) GlassFace(
        facePoint(iconBox), textAnchor(title),
        if (detailBody.visibility == VISIBLE && details.visibility == VISIBLE && more.visibility == VISIBLE)
            textAnchor(detailBody) else textAnchor(body)) else null

    private fun facePoint(view: View): FacePoint? {
        if (view.visibility != VISIBLE || !view.isLaidOut || view.width <= 0 || view.height <= 0) return null
        var x = 0f
        var y = 0f
        var child = view
        while (child !== this) {
            val parent = child.parent as? View ?: return null
            x += child.left + child.translationX - parent.scrollX
            y += child.top + child.translationY - parent.scrollY
            child = parent
        }
        return FacePoint(x, y, view.rotation)
    }

    internal fun openingFacePositions(): FacePositions? =
        if (isLaidOut && width > 0 && height > 0) FacePositions(
            if (iconBox.isLaidOut && iconBox.height > 0) localTextTop(iconBox) + iconBox.translationY else null,
            facePoint(time), facePoint(chevron), facePoint(thumb), glassFace(),
            textAnchor(title), facePoint(app)) else null

    // Use card-local physical positions, including moving ancestors. This
    // avoids both double-counting header translation and RTL coordinate jumps.
    private inner class RightFacePart(val view: View, val start: FacePoint?) {
        private val originalX = view.translationX
        private val originalY = view.translationY
        private val originalRotation = view.rotation

        fun apply(progress: Float, target: FacePoint? = null, opening: Boolean) {
            val from = start ?: return
            val live = facePoint(view) ?: return
            val end = if (opening) FacePoint(
                live.x - view.translationX + originalX,
                live.y - view.translationY + originalY,
                if (view === chevron) if (cardExpanded) 180f else 0f else originalRotation)
                else target ?: return
            val p = progress.coerceIn(0f, 1f)
            view.translationX += FloatingCardAppearance.closingTextPosition(from.x, end.x, p) - live.x
            view.translationY += FloatingCardAppearance.closingTextPosition(from.y, end.y, p) - live.y
            if (view === chevron) view.rotation =
                FloatingCardAppearance.closingTextPosition(from.rotation, end.rotation, p)
        }

        fun restore(opening: Boolean) {
            view.translationX = originalX
            view.translationY = originalY
            if (view === chevron) view.rotation =
                if (opening) { if (cardExpanded) 180f else 0f } else originalRotation
        }
    }

    // Glass uses different compact and expanded insets. Track the visible
    // first-line ink edge and baseline, not the TextView's layout bounds.
    // All values are card-local geometry; no snapshots of notification text.
    private inner class GlassTextPart(private val view: android.widget.TextView,
        private val start: TextAnchor?) {
        private val originalX = view.translationX
        private val originalY = view.translationY
        private val originalClip = view.clipBounds

        fun apply(progress: Float, target: TextAnchor?, opening: Boolean, clipTitle: Boolean = false) {
            val from = start ?: return
            val live = textAnchor(view) ?: return
            val end = if (opening) live.copy(
                x = live.x - view.translationX + originalX,
                baseline = live.baseline - view.translationY + originalY)
                else target ?: return
            if (from.rtl != end.rtl || live.rtl != end.rtl) return
            val p = progress.coerceIn(0f, 1f)
            view.translationX += FloatingCardAppearance.closingTextPosition(from.x, end.x, p) - live.x
            // The existing closing body row already keeps its text below
            // the header. Only opening or the title needs independent Y.
            if (opening || view === title) {
                view.translationY += FloatingCardAppearance.closingTextPosition(
                    from.baseline, end.baseline, p) - live.baseline
            }
            if (clipTitle) {
                val h = FloatingCardAppearance.closingTextPosition(
                    from.height.toFloat(), end.height.toFloat(), p).toInt().coerceIn(0, view.height)
                val clip = android.graphics.Rect(0, 0, view.width, h)
                originalClip?.let { if (!clip.intersect(it)) clip.setEmpty() }
                view.clipBounds = clip
            }
        }

        fun restore() {
            view.translationX = originalX
            view.translationY = originalY
            view.clipBounds = originalClip
        }
    }

    private inner class GlassFaceMotion(start: GlassFace) {
        private val icon = RightFacePart(iconBox, start.icon)
        private val titlePart = GlassTextPart(title, start.title)
        private val previewPart = GlassTextPart(body, start.body)
        private val detailPart = GlassTextPart(detailBody, start.body)

        fun apply(progress: Float, target: GlassFace?, opening: Boolean) {
            icon.apply(progress, target?.icon, opening)
            titlePart.apply(progress, target?.title, opening, clipTitle = opening)
            if (detailBody.visibility == VISIBLE && details.visibility == VISIBLE && more.visibility == VISIBLE)
                detailPart.apply(progress, target?.body, opening)
            else previewPart.apply(progress, target?.body, opening)
        }

        fun restore(opening: Boolean) {
            icon.restore(opening)
            titlePart.restore()
            previewPart.restore()
            detailPart.restore()
        }
    }

    private inner class RightFaceMotion(start: FacePositions) {
        private val timestamp = RightFacePart(time, start.timestamp)
        private val arrow = RightFacePart(chevron, start.arrow)
        private val thumbnail = RightFacePart(thumb, start.thumbnail)
        private val glass = start.glass?.let { GlassFaceMotion(it) }
        private val revealAppLabel = start.appLabel == null
        // Glass already owns the title's physical first-line motion.
        // Other faces need that same handoff when the app-name row appears.
        private val titleReveal = if (start.glass == null && revealAppLabel)
            GlassTextPart(title, start.titleAnchor) else null
        private val appAlpha = app.alpha
        private val appClip = app.clipBounds
        private var appLabelAnimated = false

        private fun applyAppLabel(progress: Float) {
            if (!revealAppLabel || app.visibility != VISIBLE) return
            appLabelAnimated = true
            val p = progress.coerceIn(0f, 1f)
            app.alpha = appAlpha * p
            val labelPoint = facePoint(app)
            val titlePoint = facePoint(title)
            if (labelPoint != null && titlePoint != null) {
                val h = FloatingCardAppearance.openingLabelHeight(
                    app.height, titlePoint.y - labelPoint.y, p)
                val clip = android.graphics.Rect(0, 0, app.width, h)
                appClip?.let { if (!clip.intersect(it)) clip.setEmpty() }
                app.clipBounds = clip
            }
        }

        // On opening the old timestamp can be above the new title band.
        // Relax only these child clips during the handoff; the card's live
        // drawing bounds and existing closing header clip remain authoritative.
        private val column = floatingHeader.parent as? android.view.ViewGroup
        private val headerClip = floatingHeader.clipChildren
        private val columnClip = column?.clipChildren
        private var unclipped = false

        fun apply(progress: Float, target: FacePositions? = null, opening: Boolean) {
            if (opening && !unclipped) {
                floatingHeader.clipChildren = false
                column?.clipChildren = false
                unclipped = true
            }
            timestamp.apply(progress, target?.timestamp, opening)
            arrow.apply(progress, target?.arrow, opening)
            thumbnail.apply(progress, target?.thumbnail, opening)
            glass?.apply(progress, target?.glass, opening)
            if (opening && revealAppLabel && app.visibility == VISIBLE) {
                titleReveal?.apply(progress, null, opening = true, clipTitle = true)
                applyAppLabel(progress)
            }
        }

        fun restore(opening: Boolean) {
            glass?.restore(opening)
            if (opening) {
                titleReveal?.restore()
                if (appLabelAnimated) {
                    app.alpha = appAlpha
                    app.clipBounds = appClip
                }
            }
            timestamp.restore(opening)
            arrow.restore(opening)
            thumbnail.restore(opening)
            if (unclipped) {
                floatingHeader.clipChildren = headerClip
                columnClip?.let { column?.clipChildren = it }
            }
        }
    }

    private inner class OpeningIcon(val start: FacePositions, val baseline: Float, val external: Boolean) {
        var progress = 0f
        val right = RightFaceMotion(start)
    }
    private var openingIcon: OpeningIcon? = null

    private fun beginOpeningIcon(start: FacePositions?, external: Boolean = false) {
        resetOpeningIcon()
        if (inlineLockDetails && start != null)
            openingIcon = OpeningIcon(start, iconBox.translationY, external)
    }

    private fun updateOpeningIcon(progress: Float) {
        val motion = openingIcon ?: return
        motion.progress = progress.coerceIn(0f, 1f)
        val natural = localTextTop(iconBox)
        if (motion.start.glass == null) motion.start.iconTop?.let { start ->
            iconBox.translationY = FloatingCardAppearance.closingTextPosition(
                start, natural + motion.baseline, motion.progress) - natural
        }
        motion.right.apply(motion.progress, opening = true)
    }

    private fun resetOpeningIcon() {
        val motion = openingIcon ?: return
        openingIcon = null
        iconBox.translationY = motion.baseline
        motion.right.restore(opening = true)
    }

    internal fun applyStackOpeningIcon(start: FacePositions?, progress: Float) {
        // A tapped reveal or individual expansion already owns the icon.
        if (!inlineLockDetails || current?.redacted != false ||
            heightMorph.running || mainFoldFullHeight > 0 || tapClose != null || start == null) return
        if (openingIcon?.external != true) beginOpeningIcon(start, external = true)
        updateOpeningIcon(progress)
    }

    internal fun clearStackOpeningIcon() {
        if (openingIcon?.external == true) resetOpeningIcon()
    }

    // Only the individual height clocks own these child properties. The
    // header stays readable and the text retains its real size/scroll state.
    private data class ContentMotion(val detailAlpha: Float, val detailY: Float,
        val actionAlpha: Float, val actionY: Float)
    private var individualContentMotion: ContentMotion? = null

    private fun applyIndividualContentMotion(visible: Float, travel: Int, moveDetails: Boolean = true) {
        // Opening retains its original R25Z motion. A group/main fold owns
        // the live text only after it has actually started closing.
        if (mainFoldTextMotion != null) return
        val baseline = individualContentMotion ?: ContentMotion(
            details.alpha, details.translationY, actions.alpha, actions.translationY
        ).also { individualContentMotion = it }
        val p = visible.coerceIn(0f, 1f)
        val offset = FloatingCardAppearance.individualContentOffset(
            travel, dp(12), dp(32), p)
        details.translationY = baseline.detailY + if (moveDetails) offset else 0f
        // Keep live text at its original opacity; only its position and clipping animate.
        details.alpha = baseline.detailAlpha
        actions.translationY = baseline.actionY + offset
        actions.alpha = baseline.actionAlpha * p
    }

    private fun resetIndividualContentMotion() {
        val baseline = individualContentMotion ?: return
        individualContentMotion = null
        details.alpha = baseline.detailAlpha
        details.translationY = baseline.detailY
        actions.alpha = baseline.actionAlpha
        actions.translationY = baseline.actionY
    }

    // Independent, explicitly armed tap-close. Neither group-fold clock nor
    // R25T opening is changed. The live children stay in their full layout
    // until the measured card and the surrounding rows finish shrinking.
    // Capture only live child geometry, not a bitmap or a second displayed
    // notification. The detached compact card already used for the height
    // target supplies its exact laid-out header and preview positions.
    private class ClosingTextPart(val view: View) {
        val originalY = view.translationY
        val originalClip = view.clipBounds
        fun clipHeight(height: Int) {
            val bounds = android.graphics.Rect(0, 0, view.width, height.coerceIn(0, view.height))
            originalClip?.let {
                if (!bounds.intersect(it)) bounds.setEmpty()
            }
            view.clipBounds = bounds
        }
        fun restore() {
            view.translationY = originalY
            view.clipBounds = originalClip
        }
    }

    private fun localTextTop(view: View): Float {
        var y = 0f
        var child = view
        while (child !== this) {
            val parent = child.parent as? View ?: break
            y += child.top - parent.scrollY
            child = parent
        }
        return y
    }

    /** Physical leading edge of a laid-out line, not the view's left edge.
     * Arabic and other RTL paragraphs anchor to their right edge even when
     * the surrounding card uses an LTR layout. */
    private fun localBodyLeadingX(view: android.widget.TextView, rtl: Boolean): Float? {
        val layout = view.layout ?: return null
        if (layout.lineCount == 0 || view.width <= 0) return null
        var x = view.compoundPaddingLeft.toFloat() +
            if (rtl) layout.getLineRight(0) else layout.getLineLeft(0)
        var child: View = view
        while (child !== this) {
            val parent = child.parent as? View ?: return null
            x += child.left + child.translationX - parent.scrollX
            child = parent
        }
        return x
    }

    private inner class ClosingTextMotion(compact: CardView) {
        private val shapeStart = openingShapeRadius()
        private val shapeTarget = compact.naturalShapeRadius(compact.width, compact.height)
        private val icon = ClosingTextPart(iconBox)
        private val iconStart = localTextTop(iconBox) + icon.originalY
        private val iconEnd = compact.localTextTop(compact.iconBox)
        private val label = ClosingTextPart(app)
        private val labelAlpha = app.alpha
        private val header = ClosingTextPart(floatingHeader)
        private val right = openingFacePositions()?.let { RightFaceMotion(it) }
        private val rightTarget = compact.openingFacePositions()
        private val detailRow = ClosingTextPart(more)
        private val detailClip = ClosingTextPart(details)
        private val headerStart = localTextTop(floatingHeader) + header.originalY
        private val headerEnd = compact.localTextTop(compact.floatingHeader)
        private val headerHeight = floatingHeader.height
        private val headerEndHeight = compact.floatingHeader.height
        private val labelHeight = app.height
        private val hasBody = details.visibility == VISIBLE && more.visibility == VISIBLE
        private val compactPreview = when {
            compact.body.visibility == VISIBLE -> compact.body
            compact.details.visibility == VISIBLE -> compact.details
            else -> null
        }
        private val bodyStart = localTextTop(details) + detailRow.originalY + detailClip.originalY
        private val bodyEnd = compactPreview?.let { compact.localTextTop(it) }
            ?: (headerEnd + headerEndHeight)
        private val bodyHeight = details.height
        private val bodyEndHeight = compactPreview?.height ?: 0
        private val originalBodyX = detailBody.translationX
        // Only match a real expanded body to its compact text preview. Do
        // not shift pictures, inbox rows, progress indicators or buttons.
        private val bodyXDelta = if (hasBody && detailBody.visibility == VISIBLE &&
            compact.body.visibility == VISIBLE) {
            val expandedLayout = detailBody.layout
            val compactLayout = compact.body.layout
            if (expandedLayout != null && compactLayout != null &&
                expandedLayout.lineCount > 0 && compactLayout.lineCount > 0 &&
                expandedLayout.getParagraphDirection(0) == compactLayout.getParagraphDirection(0)) {
                val rtl = expandedLayout.getParagraphDirection(0) < 0
                val start = localBodyLeadingX(detailBody, rtl)
                val end = compact.localBodyLeadingX(compact.body, rtl)
                if (start != null && end != null) end - start else 0f
            } else 0f
        } else 0f

        fun apply(progress: Float) {
            val p = progress.coerceIn(0f, 1f)
            if (shapeMotion?.owner != 2) beginShapeMotion(2, shapeStart, shapeTarget)
            advanceShapeMotion(2, p)
            // The icon is centered in the expanded header. Match its actual
            // compact position continuously, including multiline previews.
            if (!usesGlassFaceMotion()) icon.view.translationY = FloatingCardAppearance.closingTextPosition(
                iconStart, iconEnd, p) - localTextTop(iconBox)
            val y = FloatingCardAppearance.closingTextPosition(headerStart, headerEnd, p)
            val visibleHeader = FloatingCardAppearance.closingTextPosition(
                headerHeight.toFloat(), headerEndHeight.toFloat(), p)
                .coerceIn(0f, headerHeight.toFloat())
            header.view.translationY = y - localTextTop(floatingHeader)
            header.clipHeight(kotlin.math.round(visibleHeader).toInt())
            // Match the real compact right-hand geometry on the same clock,
            // accounting for the header's own translation above.
            if (app.visibility == VISIBLE) {
                val gap = (y - localTextTop(app) - label.originalY).coerceAtLeast(0f)
                label.clipHeight(kotlin.math.round(minOf(labelHeight * (1f - p), gap)).toInt())
                app.alpha = labelAlpha * (1f - p)
            }
            if (hasBody) {
                // Use the existing closing fraction, with the physical
                // paragraph edge captured from the final compact layout.
                // No horizontal offset is applied during any opening.
                if (!usesGlassFaceMotion()) detailBody.translationX = originalBodyX +
                    FloatingCardAppearance.closingTextPosition(0f, bodyXDelta, p)
                val bodyY = FloatingCardAppearance.closingBodyTop(
                    bodyStart, bodyEnd, y + visibleHeader, p)
                // Move the entire details container, not its scroll offset.
                // This prevents clipping by the old parent bounds and keeps
                // title and body on the same closing progress clock.
                detailRow.view.translationY = bodyY - localTextTop(details) - detailClip.originalY
                detailClip.clipHeight(kotlin.math.round(
                    FloatingCardAppearance.closingTextPosition(
                        bodyHeight.toFloat(), bodyEndHeight.toFloat(), p)).toInt())
            }
            right?.apply(p, rightTarget, opening = false)
        }

        fun restore() {
            clearShapeMotion(2)
            icon.restore()
            label.restore()
            app.alpha = labelAlpha
            header.restore()
            right?.restore(opening = false)
            detailRow.restore()
            detailClip.restore()
            detailBody.translationX = originalBodyX
        }
    }

    private class TapClose(val start: Int, val target: Int, val actionAlpha: Float,
        val textMotion: ClosingTextMotion, val interactive: Boolean, val applyCompact: () -> Unit) {
        var fraction = 0f
        var liveHeight = start
        var animator: ValueAnimator? = null
    }
    private var tapCloseArmed = false
    private var tapClose: TapClose? = null
    private var finishingTapClose = false

    internal fun armIndividualTapOpen(e: Entry, cardId: String) {
        if (inlineLockDetails && !cardExpanded && !individualOpenPreview &&
            entry?.key == e.key && id == cardId && current?.redacted == false &&
            isAttachedToWindow && isLaidOut && height > 0)
            (parent as? FloatingPileRows)?.onIndividualTapOpening?.invoke(this)
    }

    internal fun armIndividualTapClose(e: Entry, cardId: String) {
        if (!finishingTapClose && inlineLockDetails && entry?.key == e.key && id == cardId && cardExpanded)
            tapCloseArmed = true
    }

    private fun startIndividualTapClose(e: Entry, c: Content, s: Style,
        newSince: Long, today: Ui.Today, cardId: String, time: Long,
        interactive: Boolean = false): Boolean {
        if (!isAttachedToWindow || !isLaidOut || width <= 0 || height <= 0 ||
            replyIndex >= 0 || mainFoldFullHeight > 0 || !ValueAnimator.areAnimatorsEnabled()) return false
        val compact = CardView(context, cb, inlineLockDetails = true,
            expandedCardMaxHeight = expandedCardMaxHeight, allowHeightMorph = { false })
        compact.groupedStackFace = groupedStackFace
        compact.applyGroupColourSlot(groupColourSlot)
        compact.bind(e, c, s, false, -1, today, newSince, cardId, time)
        compact.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val target = compact.measuredHeight
        if (target <= 0 || target > height) return false
        heightMorph.cancel()
        compact.layout(0, 0, compact.measuredWidth, target)
        val state = TapClose(height, target, actions.alpha, ClosingTextMotion(compact), interactive) {
            bind(e, c, s, false, -1, today, newSince, cardId, time)
        }
        tapClose = state
        if (interactive) return true
        val clock = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.ms(260L)
            interpolator = android.view.animation.DecelerateInterpolator(1.5f)
        }
        state.animator = clock
        clock.addUpdateListener {
            if (tapClose === state) {
                applyIndividualCloseFrame(state, it.animatedValue as Float)
            }
        }
        clock.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (tapClose === state) finishIndividualTapClose()
            }
        })
        requestLayout()
        clock.start()
        return true
    }

    private fun applyIndividualCloseFrame(state: TapClose, fraction: Float) {
        state.fraction = fraction.coerceIn(0f, 1f)
        // The existing live face clock owns text, icon, shape and buttons.
        applyIndividualContentMotion(1f - state.fraction, state.start - state.target,
            moveDetails = false)
        state.textMotion.apply(state.fraction)
        requestLayout()
        invalidate()
    }

    // Capture the bottom boundary on the initial touch, never after
    // consuming part of the same gesture as native nested scrolling.
    private var individualOpenPreview = false
    private var bindingOpenPreview = false

    internal fun canStartIndividualSwipeOpen(): Boolean =
        inlineLockDetails && !cardExpanded && parent is FloatingPileRows &&
            current?.redacted == false && replyIndex < 0 && tapOverride == null &&
            !individualOpenPreview && tapClose == null && !heightMorph.running &&
            mainFoldFullHeight == 0 && groupOpeningFullHeight == 0 &&
            !swipe.inMotion && allowHeightMorph() && ValueAnimator.areAnimatorsEnabled() &&
            isLaidOut && height > 0

    internal fun beginIndividualSwipeOpen(): Boolean {
        if (!Prefs.floatingSwipeOpenIndividual || !canStartIndividualSwipeOpen()) return false
        val e = entry ?: return false
        val c = current ?: return false
        val s = style ?: return false
        val start = height
        val face = openingFacePositions()
        val radius = openingShapeRadius()
        // Bind the live expanded face locally. The authoritative list
        // remains compact until the gesture commits. A newer bind wins.
        individualOpenPreview = true
        bindingOpenPreview = true
        try {
            bind(e, c, s, true, -1, Ui.Today(), boundNewSince, id, at)
        } finally { bindingOpenPreview = false }
        if (!heightMorph.beginInteractiveOpening(start, dp(32).toFloat())) {
            abortIndividualSwipeOpen()
            return false
        }
        beginOpeningIcon(face)
        beginShapeMotion(0, radius)
        requestLayout()
        return true
    }

    internal val individualSwipeOpening: Boolean get() = individualOpenPreview
    internal val individualOpeningTargetHeight: Int? get() = heightMorph.openingTargetHeight
    internal val individualOpeningAnimating: Boolean get() = heightMorph.opening
    internal val individualExpanded: Boolean get() = cardExpanded && current?.redacted == false

    internal fun updateIndividualSwipeOpen(distance: Float) {
        if (individualOpenPreview && Prefs.floatingSwipeOpenIndividual)
            heightMorph.updateInteractiveOpening(distance)
    }

    internal fun releaseIndividualSwipeOpen(commit: Boolean) {
        if (!individualOpenPreview) return
        if (!heightMorph.interactiveOpening) {
            abortIndividualSwipeOpen()
            return
        }
        heightMorph.settleInteractiveOpening(commit && Prefs.floatingSwipeOpenIndividual) { accepted ->
            if (individualOpenPreview && accepted && Prefs.floatingSwipeOpenIndividual && isAttachedToWindow &&
                current?.redacted == false) {
                val e = entry
                if (e != null) cb.onToggleExpand(e, id)
            }
            // A successful authoritative expanded bind clears the preview.
            // A refused commit or reversed swipe restores the compact face.
            if (individualOpenPreview) abortIndividualSwipeOpen()
        }
    }

    internal fun abortIndividualSwipeOpen() {
        if (!individualOpenPreview) return
        individualOpenPreview = false
        heightMorph.cancel()
        val e = entry ?: return
        val c = current ?: return
        val s = style ?: return
        bindingOpenPreview = true
        try { bind(e, c, s, false, -1, Ui.Today(), boundNewSince, id, at) }
        finally { bindingOpenPreview = false }
        requestLayout()
        invalidate()
    }

    internal fun canStartIndividualSwipeClose(): Boolean =
        inlineLockDetails && cardExpanded && parent is FloatingPileRows &&
            current?.redacted == false && replyIndex < 0 && tapOverride == null &&
            !individualOpenPreview && tapClose == null && !heightMorph.running && mainFoldFullHeight == 0 &&
            groupOpeningFullHeight == 0 && !swipe.inMotion && allowHeightMorph() &&
            (!details.reading || !details.canScrollVertically(1)) &&
            ValueAnimator.areAnimatorsEnabled() && isLaidOut && height > 0

    // A compact grouped member can collapse its group, but an expanded
    // individual must never fall through to that group gesture.
    internal fun isExpandedIndividualCard(): Boolean =
        inlineLockDetails && cardExpanded && parent is FloatingPileRows

    internal fun canStartIndividualSwipeCloseAt(rawY: Float): Boolean {
        if (!canStartIndividualSwipeClose()) return false
        val location = IntArray(2)
        getLocationOnScreen(location)
        return FloatingCardAppearance.individualCloseZone(rawY - location[1], height)
    }

    internal fun beginIndividualSwipeClose(): Boolean {
        if (!Prefs.floatingSwipeClose || !canStartIndividualSwipeClose()) return false
        val e = entry ?: return false
        val c = current ?: return false
        val s = style ?: return false
        return startIndividualTapClose(e, c, s, boundNewSince, Ui.Today(), id, at, interactive = true)
    }

    internal val individualSwipeClosing: Boolean get() = tapClose?.interactive == true

    internal fun updateIndividualSwipeClose(distance: Float) {
        val state = tapClose?.takeIf { it.interactive } ?: return
        if (!Prefs.floatingSwipeClose) return
        applyIndividualCloseFrame(state, FloatingCardAppearance.individualCloseProgress(
            distance, (state.start - state.target).toFloat(), dp(32).toFloat()))
    }

    internal fun releaseIndividualSwipeClose(commit: Boolean) {
        val state = tapClose?.takeIf { it.interactive } ?: return
        // Clear the old clock identity before cancel: Android also calls
        // onAnimationEnd on cancellation.
        val previous = state.animator
        state.animator = null
        previous?.cancel()
        if (tapClose !== state) return
        val goal = if (commit && Prefs.floatingSwipeClose) 1f else 0f
        val clock = ValueAnimator.ofFloat(state.fraction, goal).apply {
            duration = Motion.ms((260f * kotlin.math.abs(goal - state.fraction)).toLong().coerceIn(80L, 260L))
            interpolator = android.view.animation.DecelerateInterpolator(1.5f)
        }
        state.animator = clock
        clock.addUpdateListener {
            if (tapClose === state) applyIndividualCloseFrame(state, it.animatedValue as Float)
        }
        clock.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (tapClose !== state || state.animator !== animation) return
                val e = entry
                val cardId = id
                cancelIndividualTapClose()
                // Commit only through the authoritative list callback, which
                // rechecks the current lock policy and changes this card alone.
                // No second tap-close or generic height animation is armed.
                if (goal == 1f && Prefs.floatingSwipeClose && e != null && cardExpanded && isAttachedToWindow &&
                    current?.redacted == false) {
                    finishingTapClose = true
                    try { cb.onToggleExpand(e, cardId) }
                    finally { finishingTapClose = false }
                }
                requestLayout()
                invalidate()
            }
        })
        clock.start()
    }

    internal fun abortIndividualSwipeClose() {
        if (!individualSwipeClosing) return
        cancelIndividualTapClose()
        requestLayout()
        invalidate()
    }

    private fun cancelIndividualTapClose(): TapClose? {
        tapCloseArmed = false
        val state = tapClose ?: return null
        tapClose = null
        state.textMotion.restore()
        resetIndividualContentMotion()
        actions.alpha = state.actionAlpha
        state.animator?.cancel()
        return state
    }

    private fun finishIndividualTapClose() {
        val state = cancelIndividualTapClose() ?: return
        // Detachment or a host transition must not commit an interactive
        // gesture. Only its explicit release may change the logical state.
        if (state.interactive) {
            requestLayout()
            invalidate()
            return
        }
        // Bind the compact content before the terminal layout, not a frame
        // later. The old expanded bind must never replay after a new bind.
        finishingTapClose = true
        try {
            state.applyCompact()
        } finally {
            finishingTapClose = false
            requestLayout()
            invalidate()
        }
    }

    private var boundNewSince = Long.MAX_VALUE
    private var groupOpeningFullHeight = 0

    // Inner disclosure measures the real expanded list once. Reveal only the
    // front face's drawing bounds on the group's shared finger/tap clock.
    // Keep the original live child geometry, so no second layout animation
    // competes with the header or surrounding rows.
    internal fun applyGroupOpeningHeight(start: Int, progress: Float) {
        if (!inlineLockDetails || heightMorph.running || mainFoldFullHeight > 0 ||
            tapClose != null || start <= 0 || measuredHeight <= 0) return
        val full = measuredHeight
        val initial = minOf(start, full)
        if (initial >= full) return
        groupOpeningFullHeight = full
        val p = progress.coerceIn(0f, 1f)
        val next = FloatingCardAppearance.morphHeight(initial, full, full, p)
        if (height != next) setBottom(getTop() + next)
        if (cardExpanded) applyIndividualContentMotion(p, full - initial)
        invalidate()
    }

    internal fun clearGroupOpeningHeight() {
        if (groupOpeningFullHeight <= 0) return
        val full = measuredHeight.takeIf { it > 0 } ?: groupOpeningFullHeight
        groupOpeningFullHeight = 0
        resetIndividualContentMotion()
        if (height != full) setBottom(getTop() + full)
        invalidate()
    }

    private var mainFoldFullHeight = 0
    private var mainFoldCompactHeight = 0
    private var mainFoldActionAlpha = 1f
    private var mainFoldTextMotion: ClosingTextMotion? = null

    /** Main-pile convergence owns the live front face, without changing the
     * list's measured extent or reflowing its expanded children. */
    internal val mainFoldTargetHeight: Int
        get() = if (mainFoldFullHeight > 0) mainFoldCompactHeight else height

    internal fun prepareMainFoldHeight() {
        if (!inlineLockDetails || !cardExpanded || mainFoldFullHeight > 0 ||
            width <= 0 || height <= 0 || replyIndex >= 0) return
        val e = entry ?: return
        val c = current ?: return
        if (c.redacted) return
        val s = style ?: return
        // Measure the exact compact face once, using the current live content.
        // No bitmap, new window or retained notification drawing.
        val compact = CardView(context, cb, inlineLockDetails = true,
            expandedCardMaxHeight = expandedCardMaxHeight, allowHeightMorph = { false })
        compact.groupedStackFace = groupedStackFace
        compact.applyGroupColourSlot(groupColourSlot)
        compact.bind(e, c, s, false, -1, Ui.Today(), boundNewSince, id, at)
        compact.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val target = compact.measuredHeight
        if (target <= 0 || target > height) return
        compact.layout(0, 0, compact.measuredWidth, target)
        resetIndividualContentMotion()
        resetOpeningIcon()
        mainFoldTextMotion = ClosingTextMotion(compact)
        mainFoldFullHeight = height
        mainFoldCompactHeight = target
        mainFoldActionAlpha = actions.alpha
    }

    internal fun applyMainFoldHeight(progress: Float) {
        if (mainFoldFullHeight <= 0) return
        val next = FloatingCascadeTiming.foldFaceHeight(
            mainFoldFullHeight, mainFoldCompactHeight, progress)
        // Resize only the live drawing bounds. Keep measured height and
        // child positions unchanged; the existing fold clock owns movement.
        if (height != next) setBottom(getTop() + next)
        actions.alpha = mainFoldActionAlpha * FloatingCascadeTiming.foldActionAlpha(progress)
        mainFoldTextMotion?.apply(progress)
        invalidate()
    }

    internal fun clearMainFoldHeight() {
        if (mainFoldFullHeight <= 0) return
        val full = measuredHeight.takeIf { it > 0 } ?: mainFoldFullHeight
        mainFoldFullHeight = 0
        mainFoldCompactHeight = 0
        mainFoldTextMotion?.restore()
        mainFoldTextMotion = null
        actions.alpha = mainFoldActionAlpha
        if (height != full) setBottom(getTop() + full)
        invalidate()
    }
    // Separate draw-only curvature state. Owner 0 = measured-height morph,
    // 1 = enclosing stack opening clock, 2 = existing live closing clock.
    private class ShapeMotion(val owner: Int, val start: Float, var target: Float?) {
        var progress = 0f
    }
    private var shapeMotion: ShapeMotion? = null

    internal fun openingShapeRadius(): Float? =
        appliedRadius.takeIf { isLaidOut && width > 0 && height > 0 && it >= 0f }

    private fun naturalShapeRadius(w: Int, h: Int): Float {
        val classic = dp(if (style == Style.COMPACT) 18 else 22).toFloat()
        return if (inlineLockDetails) FloatingCardAppearance.radius(
            Prefs.floatingCardShape, classic, dp(30).toFloat(), dp(36).toFloat(), w, h, cardExpanded
        ) else classic
    }

    private fun beginShapeMotion(owner: Int, start: Float?, target: Float? = null) {
        if (inlineLockDetails && start != null && start >= 0f)
            shapeMotion = ShapeMotion(owner, start, target)
    }

    private fun advanceShapeMotion(owner: Int, progress: Float) {
        val motion = shapeMotion?.takeIf { it.owner == owner } ?: return
        motion.progress = progress.coerceIn(0f, 1f)
        if (width > 0 && height > 0) paintCard(width, height)
    }

    private fun clearShapeMotion(owner: Int? = null) {
        val motion = shapeMotion ?: return
        if (owner != null && motion.owner != owner) return
        shapeMotion = null
        if (width > 0 && height > 0) paintCard(width, height)
    }

    internal fun applyStackOpeningShape(start: Float?, progress: Float) {
        if (!inlineLockDetails || start == null || heightMorph.running ||
            mainFoldFullHeight > 0 || tapClose != null || width <= 0 || height <= 0) return
        if (shapeMotion?.owner != 1)
            beginShapeMotion(1, start, naturalShapeRadius(width, measuredHeight.takeIf { it > 0 } ?: height))
        advanceShapeMotion(1, progress)
    }

    internal fun clearStackOpeningShape() = clearShapeMotion(1)

    private var appliedRadius = -1f
    private var appliedColour = 0
    // Set only by an inner StackView with actual exposed rear layers.
    internal var groupedStackFace = false
    private var groupColourSlot: Int? = null
    internal var groupSurfaceRgb: Int? = null
        private set

    internal fun applyGroupColourSlot(slot: Int?) {
        if (!inlineLockDetails) return
        groupColourSlot = slot
        paintCard(width, height)
        (parent as? View)?.invalidate()
    }
    private var appliedGlass = ""
    private var refraction: FloatingRefraction.Lens? = null
    private val refractionPositionListener = android.view.ViewTreeObserver.OnPreDrawListener {
        refraction?.syncPosition()
        true
    }
    private fun trackRefraction() {
        if (!isAttachedToWindow) return
        viewTreeObserver.removeOnPreDrawListener(refractionPositionListener)
        if (refraction != null) viewTreeObserver.addOnPreDrawListener(refractionPositionListener)
    }
    // A detached compact preview is drawn only inside the uncovered strip.
    // Pass its real destination origin to the existing refraction lens.
    internal fun drawCompactReveal(canvas: android.graphics.Canvas, screenX: Int, screenY: Int) {
        if (android.os.Build.VERSION.SDK_INT >= 33) refraction?.setRevealOrigin(screenX, screenY)
        try {
            draw(canvas)
        } finally {
            if (android.os.Build.VERSION.SDK_INT >= 33) refraction?.setRevealOrigin(null, 0)
        }
    }

    internal val pileRadius: Float get() = appliedRadius
    // Geometry and a flat surface colour only; no drawable, text, image,
    // notification or live refraction is retained by a removal spacer.
    internal val removalSurfaceColour: Int get() = appliedColour

    internal val pileColour: Int get() = appliedColour
    private var depthEffect: FloatingCardDepth? = FloatingCardDepth(this, inlineLockDetails)
    private var replyIndex = -1

    private val floatingHeader = LinearLayout(context)

    /** Owners (e.g. a collapsed stack) can redirect gestures. */
    var tapOverride: (() -> Unit)? = null
    internal var groupCloseOverride: (() -> Unit)? = null
    internal var groupCloseId: String? = null
    internal var groupSwipeCloseOverride: (() -> Unit)? = null
    internal fun groupToggle(): (() -> Unit)? = groupSwipeCloseOverride ?: groupCloseOverride ?: tapOverride.takeIf { parent is StackView }
    internal var allowLocalChargingDismiss = false
    var swipeAllowed: () -> Boolean = { entry?.clearable == true || allowLocalChargingDismiss }
    var onSwiped: () -> Unit = { entry?.let(cb::onDismiss) }
    val swipe = SwipeDismiss({ swipeAllowed() }, {
        if (inlineLockDetails) cb.onFloatingSwipeReleased(this)
        onSwiped()
    }, resist = { !Prefs.swipeToClear }).apply {
        floatingMotion = inlineLockDetails
        if (inlineLockDetails) onMotionFrame = { (parent as? FloatingPileRows)?.onCompactSwipeFrame() }
        depth = { if (inlineLockDetails) Prefs.floatingCardDepth else 0 }
    }

    init {
        orientation = VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))

        chevron.setImageResource(R.drawable.ic_chevron)
        chevron.imageTintList = ColorStateList.valueOf(pal.textSecondary)
        chevron.contentDescription = context.getString(R.string.expand)
        chevron.setPadding(dp(4), dp(2), 0, dp(2))
        chevron.setOnClickListener {
            val e = entry
            val group = tapOverride
            // Group previews use a synthetic "#top" ID. Toggling that
            // ID cannot expand a real message row. Open the group through
            // the same local path as its card tap, including latest details.
            if (inlineLockDetails && group != null) {
                if (current?.redacted == false) group()
            } else if (e != null) cb.onToggleExpand(e, id)
        }

        if (inlineLockDetails) chevron.setOnLongClickListener { performLongClick() }

        val head = floatingHeader.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(time, Ui.lp(LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
            addView(chevron, Ui.lp(dp(24), dp(20)))
        }
        val column = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(app, Ui.lp().apply { bottomMargin = dp(2) })
            addView(head)
            addView(body, Ui.lp().apply { topMargin = dp(3) })
        }
        Ui.clipRounded(large, dp(10).toFloat())
        large.scaleType = ImageView.ScaleType.CENTER_CROP
        thumbPlay.setImageResource(R.drawable.ic_media_play)
        thumbPlay.imageTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
        thumbPlay.background = Ui.rounded(0x80000000.toInt(), dp(10).toFloat())
        thumbPlay.setPadding(dp(5), dp(5), dp(5), dp(5))
        morePhotos.gravity = Gravity.CENTER
        morePhotos.setPadding(dp(5), 0, dp(5), 0)
        morePhotos.background = Ui.rounded(0xB3000000.toInt(), dp(8).toFloat())
        thumb.apply {
            addView(large, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(thumbPlay, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            addView(morePhotos, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(16), Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, dp(3), dp(3))
            })
        }

        top.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(iconBox, Ui.lp(dp(36), dp(36)).apply { marginEnd = dp(12) })
            addView(column, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(thumb, Ui.lp(dp(44), dp(44)).apply { marginStart = dp(10) })
            clipChildren = false
        }
        clipChildren = false
        clipToPadding = false
        addView(top)

        lines.orientation = VERTICAL
        picture.adjustViewBounds = true
        picture.maxHeight = dp(240)
        picture.scaleType = ImageView.ScaleType.CENTER_CROP
        Ui.clipRounded(picture, dp(12).toFloat())
        actions.orientation = HORIZONTAL

        replyInput.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(pal.text)
            setHintTextColor(pal.textSecondary)
            background = Ui.rounded(pal.chip, dp(18).toFloat())
            setPadding(dp(14), dp(8), dp(14), dp(8))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            maxLines = 4
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, id, _ ->
                if (id == EditorInfo.IME_ACTION_SEND) sendReply()
                id == EditorInfo.IME_ACTION_SEND
            }
        }
        replySend.apply {
            setImageResource(R.drawable.ic_send)
            imageTintList = ColorStateList.valueOf(pal.onAccent)
            background = Ui.rounded(pal.accent, dp(18).toFloat())
            setPadding(dp(7), dp(7), dp(7), dp(7))
            contentDescription = context.getString(R.string.send)
            setOnClickListener { sendReply() }
        }
        reply.orientation = HORIZONTAL
        reply.gravity = Gravity.BOTTOM
        reply.addView(replyInput, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        reply.addView(replySend, Ui.lp(dp(36), dp(36)).apply { marginStart = dp(8) })

        more.orientation = VERTICAL
        if (inlineLockDetails) {
            details.addView(LinearLayout(context).apply {
                orientation = VERTICAL
                // Reading-body taps toggle locally. Long press alone requests app opening.
                // Keep the existing inner scroll and horizontal gesture ownership.
                setOnClickListener { toggleFloatingCard() }
                setOnLongClickListener { this@CardView.performLongClick() }
                addView(detailBody, Ui.lp())
                addView(lines, Ui.lp())
                addView(picture, Ui.lp().apply { topMargin = dp(8) })
                addView(inlinePhotos, Ui.lp())
            }, FrameLayout.LayoutParams(-1, -2))
            more.addView(details, Ui.lp())
        } else {
            more.addView(lines)
            more.addView(picture, Ui.lp().apply { topMargin = dp(8) })
            more.addView(inlinePhotos, Ui.lp())
        }
        more.addView(progress, Ui.lp().apply { topMargin = dp(8) })
        if (!inlineLockDetails) more.addView(actions, Ui.lp().apply { topMargin = dp(10) })
        more.addView(reply, Ui.lp().apply { topMargin = dp(10) })
        addView(more, Ui.lp().apply { marginStart = dp(48) })
        // Use the full inner width for actions, not just the text column.
        if (inlineLockDetails) addView(actions, Ui.lp().apply { topMargin = dp(10) })

        setOnClickListener {
            if (inlineLockDetails) {
                toggleFloatingCard()
            } else {
                val tap = groupCloseOverride ?: tapOverride
                val e = entry
                when {
                    tap != null -> tap()
                    e != null && current != null -> cb.onTap(e, current!!)
                }
            }
        }
        // Floating cards use an explicit long press to open the original notification.
        // The ordinary panel keeps its existing Preview behavior.
        setOnLongClickListener {
            val e = entry
            val c = current
            if (inlineLockDetails) openFloatingNotification()
            else if (e != null && c != null) cb.onPreview(this, e, c, at)
            true
        }
        // Floating cards route horizontal gestures at the bounded list, including
        // gestures that start on a scrolling body or a child action button.
        if (!inlineLockDetails) setOnTouchListener(swipe)
    }

    /** A short tap opens a folded group or toggles only this notification's details.
     * Group collapse remains on its dedicated swipe and header callbacks. */
    private fun toggleFloatingCard() {
        val e = entry ?: return
        val group = tapOverride
        if (group != null) group()
        else if (current?.redacted == false) cb.onToggleExpand(e, id)
    }

    /** Explicit long press; the host requires native authentication before opening. */
    private fun openFloatingNotification() {
        val e = entry ?: return
        if (current == null) return
        cb.onFloatingLongPress(e)
    }

    /** Measure the collapsed group using the real card layout, once per
     * gesture. Detached view only; no launch or notification action. */
    internal fun measureCollapsedGroupHeight(count: Int): Int {
        val e = entry ?: return height
        val c = current ?: return height
        if (width <= 0) return height
        val preview = StackView(context, cb, inlineLockDetails = true,
            expandedCardMaxHeight = expandedCardMaxHeight, allowHeightMorph = { false })
        preview.bind(count.coerceAtLeast(2))
        preview.card.applyGroupColourSlot(groupColourSlot)
        preview.card.bind(e, c, style ?: Style.FULL, false, -1, Ui.Today(), id = id, at = at)
        preview.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        return preview.measuredHeight.takeIf { it > 0 } ?: height
    }

    /** Programmatic opening of the folded pile is local only, never launches an app. */
    internal fun expandInline() {
        val e = entry ?: return
        val tap = tapOverride
        if (tap != null) tap()
        else if (current?.redacted == false && !cardExpanded) cb.onToggleExpand(e, id)
    }

    // Match the existing title/time/chevron band, without adding a new
    // touch surface or changing the header's normal click behavior.
    internal fun isFloatingHeaderTouch(rawX: Float, rawY: Float): Boolean {
        if (!inlineLockDetails || !floatingHeader.isShown) return false
        val at = IntArray(2)
        getLocationOnScreen(at)
        if (rawX < at[0] || rawX >= at[0] + width) return false
        floatingHeader.getLocationOnScreen(at)
        return rawY >= at[1] && rawY < at[1] + floatingHeader.height
    }

    // A progress update replaces Entry but not the running notification row.
    // Other cards retain the original strict Entry identity.
    internal fun swipeIdentity(): Pair<String, Any?> {
        val e = entry
        return id to if (e?.kind == Kind.RUNNING) e.key else e
    }
    internal fun setDepthPressed(pressed: Boolean) { depthEffect?.pressed(pressed) }
    /** Only an explicit group tap supplies a compact height to a new
     * live, non-redacted expanded card. No changes to swipe-fold previews. */
    internal fun beginTappedReveal(start: Int, iconStart: FacePositions? = null, shapeStart: Float? = null) {
        if (inlineLockDetails && cardExpanded && current?.redacted == false &&
            replyIndex < 0 && start > 0) {
            // Arm before the new row's first measure, even when attachment
            // is deferred. This explicit handoff is not a generic rebind.
            if (heightMorph.beginOpening(start, seeded = true)) {
                beginOpeningIcon(iconStart)
                beginShapeMotion(0, shapeStart)
            }
        }
    }

    internal fun cancelHeightMorph() {
        abortIndividualSwipeOpen()
        finishIndividualTapClose()
        if (heightMorph.running) { heightMorph.cancel(); requestLayout() }
    }

    private fun cardFont(base: Float): Float =
        if (inlineLockDetails) FloatingCardAppearance.font(base, Prefs.floatingCardFont) else base

    private fun cardText(default: Int): Int = if (inlineLockDetails) FloatingGlass.text(default) else default

    private fun actionSurface(): Int =
        if (inlineLockDetails && (Prefs.floatingCardShape == 3 || FloatingGlass.backgroundRgb() != null)) FloatingGlass.chip(cardText(pal.text))
        else pal.chip

    private fun paintCard(w: Int, h: Int) {
        val s = style ?: return
        val natural = naturalShapeRadius(w, h)
        val radius = shapeMotion?.let {
            FloatingCardAppearance.morphRadius(it.start, it.target ?: it.start, it.progress, w, h)
        } ?: natural
        val defaultColour = if (s == Style.RECEDED) pal.cardReceded else pal.card
        val normalColour = if (inlineLockDetails) FloatingGlass.solidColour(defaultColour) else defaultColour
        val foreground = cardText(pal.text)
        val groupRgb = if (inlineLockDetails) groupColourSlot?.let { slot ->
            FloatingCardAppearance.groupRgb(Prefs.floatingGroupColourStyle, slot,
                FloatingGlass.groupBaseRgb(pal.card, foreground), FloatingCardAppearance.lightText(foreground),
                if (Prefs.floatingSamsungStyle) Prefs.floatingSamsungStackDarkness else 15,
                entry?.pkg.orEmpty())
        } else null
        groupSurfaceRgb = groupRgb
        val colour = if (groupRgb != null) FloatingCardAppearance.surfaceColour(normalColour, groupRgb)
            else FloatingCardAppearance.stackFaceColour(normalColour,
                inlineLockDetails && Prefs.floatingSamsungStyle && groupedStackFace,
                Prefs.floatingSamsungStackDarkness, FloatingCardAppearance.rgb(Prefs.floatingSamsungStackColour))
        val glass = inlineLockDetails && Prefs.floatingCardShape == 3
        val material = if (glass) "${Prefs.floatingGlassIntensity}:${Prefs.floatingGlassTint}:${Prefs.floatingGlassColour}:${Prefs.floatingBackgroundColour}:${Prefs.floatingGlassOpacity}:${Prefs.floatingEnhancedGlass}:${Prefs.floatingLiveGlass}:${Prefs.floatingLiveTint}:${Prefs.floatingLiveRim}:${Prefs.floatingRefraction}:${Prefs.floatingRefractionStrength}:${Prefs.floatingRefractionTint}:${Prefs.floatingRefractionBlur}:${Prefs.floatingRefractionRim}:${Prefs.floatingRefractionZoom}:${Prefs.floatingRefractionOffsetX}:${Prefs.floatingRefractionOffsetY}:${FloatingRefraction.revision}:${cardText(pal.text)}" else ""
        val liveGlass = glass && FloatingGlass.liveEnabled()
        if (inlineLockDetails) depthEffect?.apply(radius, if (liveGlass)
            FloatingCardAppearance.opacityAlpha(Prefs.floatingLiveTint)
            else if (glass) FloatingGlass.surfaceAlpha() else colour ushr 24)
        if (radius == appliedRadius && colour == appliedColour && material == appliedGlass) return
        // Radius-only changes update existing drawable layers; do not replace
        // the ripple, glass shader or touch surface on every animation frame.
        if (inlineLockDetails && colour == appliedColour && material == appliedGlass) {
            val updated = refraction?.let { it.updateRadius(radius); true }
                ?: FloatingGlass.updateRadius(background, radius)
            if (updated) {
                appliedRadius = radius
                invalidateOutline()
                invalidate()
                (parent as? View)?.invalidate()
                return
            }
        }
        appliedRadius = radius
        appliedColour = colour
        appliedGlass = material
        refraction = if (glass && !liveGlass && android.os.Build.VERSION.SDK_INT >= 33)
            FloatingRefraction.create(this, radius, cardText(pal.text), pal.ripple, groupRgb) else null
        trackRefraction()
        background = if (!inlineLockDetails) pal.pressableCard(radius, receded = s == Style.RECEDED)
            else if (liveGlass) FloatingGlass.liveBackground(radius, cardText(pal.text), pal.ripple, groupRgb)
            else if (glass) refraction?.ripple(pal.ripple) ?: FloatingGlass.background(radius, cardText(pal.text), pal.ripple, groupRgb)
            else Ui.pressable(colour, radius, pal.ripple)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        // The native pressed state changes only the shadow, not touch geometry.
        if (inlineLockDetails) depthEffect?.pressed(isPressed)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        trackRefraction()
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(refractionPositionListener)
        if (inlineLockDetails) {
            abortIndividualSwipeOpen()
            finishIndividualTapClose()
            tapCloseArmed = false
            clearMainFoldHeight()
            clearGroupOpeningHeight()
            heightMorph.cancel()
            resetOpeningIcon()
            clearShapeMotion()
            depthEffect?.reset()
        }
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        paintCard(w, h)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (inlineLockDetails && Prefs.floatingCardShape == 2) {
            val tall = FloatingCardAppearance.tallContent(cardExpanded,
                if (body.visibility == VISIBLE) body.lineCount else 0,
                lines.visibility == VISIBLE)
            val desiredGravity = if (tall) Gravity.TOP else Gravity.CENTER_VERTICAL
            val vpad = dp(if (tall) 8 else 13)
            if (top.gravity != (Gravity.START or desiredGravity) || paddingTop != vpad) {
                top.gravity = Gravity.START or desiredGravity
                if (paddingTop != vpad) setPadding(paddingLeft, vpad, paddingRight, vpad)
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        } else if (inlineLockDetails && top.gravity != (Gravity.START or Gravity.CENTER_VERTICAL)) {
            top.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
        if (inlineLockDetails && details.reading && details.visibility == VISIBLE &&
            expandedCardMaxHeight > 0) {
            // Measure the full reading content before applying the animated height.
            val chrome = (measuredHeight - details.measuredHeight).coerceAtLeast(0)
            val limit = expandedBodyLimit(expandedCardMaxHeight, chrome, dp(48))
            if (details.updateReadingLimit(limit)) {
                more.forceLayout()
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
        shapeMotion?.takeIf { it.owner == 0 }?.target = naturalShapeRadius(measuredWidth, measuredHeight)
        val closingTap = tapClose
        if (closingTap != null) {
            val mode = View.MeasureSpec.getMode(heightMeasureSpec)
            closingTap.liveHeight = measuredHeight
            if (mode != View.MeasureSpec.EXACTLY) {
                val cap = if (mode == View.MeasureSpec.UNSPECIFIED)
                    maxOf(closingTap.liveHeight, closingTap.start, expandedCardMaxHeight)
                    else View.MeasureSpec.getSize(heightMeasureSpec)
                setMeasuredDimension(measuredWidth, FloatingCardAppearance.morphHeight(
                    closingTap.start, closingTap.target, cap, closingTap.fraction))
            }
            return
        }
        if (inlineLockDetails && heightMorph.running) {
            val mode = View.MeasureSpec.getMode(heightMeasureSpec)
            val natural = measuredHeight
            val cap = if (mode == View.MeasureSpec.UNSPECIFIED)
                maxOf(natural, expandedCardMaxHeight, height)
                else View.MeasureSpec.getSize(heightMeasureSpec)
            if (mode != View.MeasureSpec.EXACTLY)
                setMeasuredDimension(measuredWidth, heightMorph.height(natural, cap))
            else heightMorph.cancel()
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        // Keep children anchored in the original expanded layout while the
        // real measured row contracts. dispatchDraw clips at the live edge.
        val closingTap = tapClose
        super.onLayout(changed, l, t, r,
            if (closingTap != null) t + closingTap.liveHeight else b)
        closingTap?.let { it.textMotion.apply(it.fraction) }
        openingIcon?.let { updateOpeningIcon(it.progress) }
        if (shapeMotion != null) paintCard(width, height)
    }

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        if (!inlineLockDetails || (!heightMorph.running && mainFoldFullHeight <= 0 && groupOpeningFullHeight <= 0 && tapClose == null)) {
            super.dispatchDraw(canvas)
            drawSamsungRim(canvas)
            return
        }
        // Reveal the live text within the growing rounded card, never stretch it.
        val checkpoint = canvas.save()
        canvas.clipRect(0, 0, width, height)
        super.dispatchDraw(canvas)
        drawSamsungRim(canvas)
        canvas.restoreToCount(checkpoint)
    }

    private fun drawSamsungRim(canvas: android.graphics.Canvas) {
        if (inlineLockDetails && Prefs.floatingSamsungStyle && Prefs.floatingSamsungOutline && appliedRadius >= 0f) {
            samsungRim.draw(canvas, 0f, 0f, width.toFloat(), height.toFloat(), appliedRadius)
        }
    }

    private var current: Content? = null

    /**
     * [newSince]: a New card lists every message sent after it, not just the latest. A message
     * card passes its own [id] and the message's send time as [at].
     */
    fun bind(
        e: Entry, c: Content, style: Style, expanded: Boolean, replyIndex: Int, today: Ui.Today,
        newSince: Long = Long.MAX_VALUE, id: String = e.key, at: Long = e.alertTime,
    ) {
        // A newer bind (including redaction, replacement or content updates)
        // is authoritative; never replay deferred text over it.
        val interruptedOpenPreview = individualOpenPreview && !bindingOpenPreview
        if (interruptedOpenPreview) {
            individualOpenPreview = false
            heightMorph.cancel()
        }
        val armed = tapCloseArmed
        val interruptedTapClose = cancelIndividualTapClose() != null
        val keyChanged = this.id != id
        if (keyChanged || c.redacted || !expanded) resetOpeningIcon()
        if (keyChanged || c.redacted) clearShapeMotion()
        if (armed && !interruptedTapClose && inlineLockDetails && allowHeightMorph() &&
            !keyChanged && entry === e && current?.redacted == false && !c.redacted &&
            cardExpanded && !expanded && replyIndex < 0 &&
            startIndividualTapClose(e, c, style, newSince, today, id, at)) return
        // Existing group previews and opening behavior are otherwise unchanged.
        clearMainFoldHeight()
        boundNewSince = newSince
        if (inlineLockDetails) {
            val keepSeededReveal = heightMorph.seededOpening && !keyChanged &&
                entry === e && cardExpanded && expanded && replyIndex < 0 &&
                current?.redacted == false && !c.redacted
            if (bindingOpenPreview || interruptedOpenPreview || finishingTapClose || interruptedTapClose ||
                (!allowHeightMorph() && !keepSeededReveal) ||
                keyChanged || current?.redacted != c.redacted || c.redacted) heightMorph.cancel()
            else if (cardExpanded != expanded) {
                val shapeStart = openingShapeRadius()
                if (expanded && isAttachedToWindow && isLaidOut) {
                    val iconStart = openingFacePositions()
                    if (heightMorph.beginOpening(height, animateFaceOnly = usesGlassFaceMotion())) {
                        beginOpeningIcon(iconStart)
                        beginShapeMotion(0, shapeStart)
                    }
                } else if (heightMorph.begin()) beginShapeMotion(0, shapeStart)
            }
        }
        entry = e
        this.id = id
        this.at = at
        current = c
        if (keyChanged) swipe.reset(this, force = true)

        cardExpanded = expanded
        this.style = style
        val samsung = inlineLockDetails && Prefs.floatingSamsungStyle
        val iconSize = dp(FloatingCardAppearance.floatingIconSize(inlineLockDetails,
            when (style) { Style.FULL -> 36; Style.RECEDED -> 32; Style.COMPACT -> 28 }, samsung))
        val iconGap = dp(FloatingCardAppearance.floatingIconGap(samsung))
        val iconLp = iconBox.layoutParams as LayoutParams
        if (iconLp.width != iconSize || iconLp.height != iconSize || iconLp.marginEnd != iconGap) {
            iconLp.width = iconSize
            iconLp.height = iconSize
            iconLp.marginEnd = iconGap
            iconBox.layoutParams = iconLp
        }
        if (inlineLockDetails) {
            title.setTextColor(cardText(pal.text))
            body.setTextColor(cardText(pal.text))
            detailBody.setTextColor(cardText(pal.text))
            app.setTextColor(cardText(pal.textSecondary))
            time.setTextColor(cardText(pal.textSecondary))
            chevron.imageTintList = ColorStateList.valueOf(cardText(pal.textSecondary))
            replyInput.setTextColor(cardText(pal.text))
            replyInput.setHintTextColor(cardText(pal.textSecondary))
            replyInput.background = Ui.rounded(actionSurface(), dp(18).toFloat())
        }
        val textSp = cardFont(if (style == Style.FULL) 15f else 14f)
        // ClearSMS puts the spaced OTP digits in the notification title.
        // Enlarge only an already-visible OTP; never change lockscreen redaction.
        val clearSmsOtp = inlineLockDetails && !c.redacted &&
            e.pkg == "app.clearsms" && e.n.channelId == "otp"
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (clearSmsOtp) cardFont(24f) else textSp)
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
        app.setTextSize(TypedValue.COMPLEX_UNIT_SP, cardFont(12f))
        time.setTextSize(TypedValue.COMPLEX_UNIT_SP, cardFont(13f))
        val compactGlass = FloatingCardAppearance.compactGlass(inlineLockDetails,
            if (inlineLockDetails) Prefs.floatingCardShape else 0, expanded)
        val collapsedFloating = inlineLockDetails && !expanded
        val hpad = dp(FloatingCardAppearance.previewPadding(true, collapsedFloating,
            if (inlineLockDetails) FloatingCardAppearance.padding(Prefs.floatingCardShape) else 14))
        val startPad = dp(FloatingCardAppearance.floatingIconInset(samsung,
            FloatingCardAppearance.previewPadding(true, collapsedFloating,
                if (inlineLockDetails) FloatingCardAppearance.padding(Prefs.floatingCardShape) else 14)))
        val vpad = dp(FloatingCardAppearance.previewPadding(false, collapsedFloating,
            if (style == Style.FULL) 12 else 10))
        if (paddingStart != startPad || paddingEnd != hpad || paddingTop != vpad || paddingBottom != vpad)
            setPaddingRelative(startPad, vpad, hpad, vpad)
        if (inlineLockDetails) {
            val minHeight = dp(FloatingCardAppearance.previewMinimumHeight(collapsedFloating))
            if (minimumHeight != minHeight) minimumHeight = minHeight
            val cardGravity = Gravity.START or (if (collapsedFloating) Gravity.CENTER_VERTICAL else Gravity.TOP)
            if (gravity != cardGravity) gravity = cardGravity
        }
        paintCard(width, height)

        iconBox.bind(e, c)
        if (inlineLockDetails) {
            iconBox.setOnClickListener { toggleFloatingCard() }
            iconBox.contentDescription = c.appName
            // Title and icon behave like the rest of the card, not launch buttons.
            title.setOnClickListener { toggleFloatingCard() }
            title.setOnLongClickListener { performLongClick() }
            iconBox.setOnLongClickListener { performLongClick() }
        }

        val showApp = expanded && !c.redacted
        app.visibility = if (showApp) VISIBLE else GONE
        if (showApp) app.text = listOfNotNull(c.appName, c.subText).joinToString(" · ")

        title.text = c.title
        if (inlineLockDetails) {
            title.maxLines = if (expanded && !c.redacted) Int.MAX_VALUE else 1
            title.ellipsize = if (expanded && !c.redacted) null else android.text.TextUtils.TruncateAt.END
        }
        time.text = if (e.kind != Kind.NOTIFICATION) "" else Ui.relTime(context, at, today)

        val acts = if (c.redacted) emptyList() else e.n.actions.orEmpty().toList()
        // Reorder presentation only. Callbacks must keep the original Android action index.
        val markReadIndex = if (inlineLockDetails) {
            acts.indexOfFirst { it.semanticAction == android.app.Notification.Action.SEMANTIC_ACTION_MARK_AS_READ }
                .takeIf { it >= 0 }
                ?: acts.indexOfFirst { ActionButtonOrder.readLabel(it.title?.toString()) }
        } else -1
        val displayIndices = ActionButtonOrder.indices(acts.size, markReadIndex)
            .filter { !inlineLockDetails || acts[it].actionIntent != null }
        val canExpand = !c.redacted && (c.expandable || acts.isNotEmpty() || inlineLockDetails)
        chevron.visibility = if (canExpand) VISIBLE else GONE
        chevron.rotation = if (expanded) 180f else 0f

        val conversationExpanded = expanded && c.lines.size > 1 && c.text == c.lines.last()
        val newMessages = if (expanded) emptyList() else c.messagesSince(newSince)
        val shownLines = when {
            expanded && c.lines.size > 1 -> c.lines.indices.toList()
            expanded && inlineLockDetails && c.lines.size == 1 && c.lines.first().toString() != (c.bigText ?: c.text)?.toString() -> c.lines.indices.toList()
            newMessages.size > 1 -> (c.lines.size - newMessages.size until c.lines.size).toList()
            else -> emptyList()
        }
        val bodyText = when {
            // A non-conversation may provide both inbox lines and its full expanded text.
            // Do not discard the full text merely because the compact text equals the last line.
            expanded && inlineLockDetails && c.messages.isEmpty() && c.bigText != null -> c.bigText
            conversationExpanded || newMessages.size > 1 -> null
            expanded -> c.bigText ?: c.text
            else -> c.text
        }
        val inlineExpanded = inlineLockDetails && expanded && !c.redacted
        body.text = if (inlineExpanded) null else bodyText
        body.visibility = if (bodyText.isNullOrEmpty() || inlineExpanded) GONE else VISIBLE
        if (inlineLockDetails) {
            // Preserve the reading position when a mere ranking/time update rebinds this card.
            val textKey = if (inlineExpanded) bodyText?.toString().orEmpty() + "\n" +
                c.lines.joinToString("\n") else null
            if (!inlineExpanded || detailKey != id || detailText != textKey) details.scrollTo(0, 0)
            detailKey = if (inlineExpanded) id else null
            detailText = textKey
            details.reading = inlineExpanded
            detailBody.text = if (inlineExpanded) bodyText else null
            detailBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, cardFont(if (style == Style.FULL) 15f else 14f))
            detailBody.setSingleLine(false)
            detailBody.setHorizontallyScrolling(false)
            detailBody.maxLines = Int.MAX_VALUE
            detailBody.ellipsize = null
            detailBody.visibility = if (inlineExpanded && !bodyText.isNullOrEmpty()) VISIBLE else GONE
        }
        body.maxLines = FloatingCardAppearance.previewLines(compactGlass, when {
            expanded && inlineLockDetails -> Int.MAX_VALUE
            expanded -> 24
            style == Style.FULL -> 4
            style == Style.RECEDED -> 2
            else -> 1
        })
        body.ellipsize = if (expanded && inlineLockDetails) null else android.text.TextUtils.TruncateAt.END

        // A conversation's large icon is its avatar, already shown on the left; its thumbnail is
        // the latest Attachment the card shows. Tapping it opens the app, like the rest of the card.
        val attachment = if (c.redacted) null else c.attachments.lastOrNull { it != null }
        thumbPlay.visibility = if (attachment?.isVideo == true) VISIBLE else GONE
        morePhotos.visibility = GONE
        if (attachment != null) {
            thumb.visibility = VISIBLE
            large.contentDescription = context.getString(if (attachment.isVideo) R.string.video else R.string.view_image)
            // Unreadable (the app revoked it, or never shared it): just the text.
            Images.into(large, attachment, Images.CARD_PX) { ok -> if (!ok) thumb.visibility = GONE }
        } else {
            large.tag = null
            large.contentDescription = null
            val icon = if (c.redacted || Content.isConversation(e.n)) null else Apps.largeIcon(context, e)
            large.setImageDrawable(icon)
            thumb.visibility = if (icon != null) VISIBLE else GONE
        }

        // Expanded extras, and the messages a New card lists.
        lines.removeAllViews()
        // Match the panel's short preview; full conversation details stay available on expansion.
        for (i in if (compactGlass) shownLines.takeLast(1) else shownLines) {
            lines.addView(Ui.text(context, cardFont(14f), cardText(pal.text)).apply {
                text = c.lines[i]
                if (!expanded) {
                    maxLines = FloatingCardAppearance.previewLines(compactGlass, 3)
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
            }, Ui.lp().apply { topMargin = dp(3) })
        }
        lines.visibility = if (lines.childCount > 0) VISIBLE else GONE

        // Inline lock details are limited to the attachments of this exact card, not
        // the whole conversation gallery (which can include hidden or earlier messages).
        for (i in 0 until inlinePhotos.childCount) {
            (inlinePhotos.getChildAt(i) as? ImageView)?.apply {
                tag = null
                setImageDrawable(null)
            }
        }
        inlinePhotos.removeAllViews()
        if (inlineLockDetails && expanded && !c.redacted) {
            c.attachments.filterNotNull().filterNot { it.isVideo }.distinctBy { it.uri }.forEach { attachment ->
                val image = ImageView(context).apply {
                    adjustViewBounds = true
                    maxHeight = dp(320)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    contentDescription = context.getString(R.string.view_image)
                    Ui.clipRounded(this, dp(12).toFloat())
                }
                inlinePhotos.addView(image, Ui.lp().apply { topMargin = dp(8) })
                Images.into(image, attachment, Images.CARD_PX) { ok ->
                    image.visibility = if (ok) VISIBLE else GONE
                }
            }
        }
        inlinePhotos.visibility = if (inlinePhotos.childCount == 0) GONE else VISIBLE

        val pic = if (expanded && !c.redacted) Apps.picture(context, e) else null
        bindImage(picture, pic)
        if (inlineLockDetails) {
            picture.scaleType = ImageView.ScaleType.FIT_CENTER
            picture.maxHeight = dp(320)
        }
        picture.setOnClickListener(if (pic == null || inlineLockDetails) null else OnClickListener {
            cb.onViewImages(this, e, listOf(Viewable(null, pic)), 0)
        })

        val p = c.progress
        progress.visibility = if (p != null && !c.redacted) VISIBLE else GONE
        if (p != null) {
            progress.isIndeterminate = p.indeterminate
            progress.max = p.max.coerceAtLeast(1)
            progress.progress = p.value
            progress.progressTintList = ColorStateList.valueOf(e.n.color.takeIf { it != 0 } ?: pal.accent)
        }

        actions.removeAllViews()
        val readOnRight = markReadIndex in displayIndices
        // Physical right, even in an RTL locale. Only the row with a read button changes.
        actions.layoutDirection = if (readOnRight) View.LAYOUT_DIRECTION_LTR else View.LAYOUT_DIRECTION_INHERIT
        actions.gravity = if (readOnRight) Gravity.RIGHT else Gravity.START
        if (expanded) displayIndices.forEachIndexed { position, originalIndex ->
            val chip = actionChip(acts[originalIndex], e, originalIndex)
            val lp = if (inlineLockDetails) {
                val gap = if (position == displayIndices.lastIndex) 0 else dp(Prefs.floatingActionGap)
                LayoutParams(0, LayoutParams.WRAP_CONTENT,
                    if (originalIndex == markReadIndex && displayIndices.size > 1) 1.35f else 1f).apply {
                    marginEnd = gap
                }
            } else if (readOnRight && originalIndex != markReadIndex) {
                // Reserve the read button's natural width; fit the remaining buttons beside it.
                LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(8) }
            } else {
                Ui.lp(LayoutParams.WRAP_CONTENT, dp(34)).apply {
                    marginEnd = if (readOnRight) 0 else dp(8)
                }
            }
            actions.addView(chip, lp)
        }
        actions.visibility = if (actions.childCount > 0) VISIBLE else GONE

        val wasReplying = this.replyIndex >= 0 && reply.visibility == VISIBLE
        this.replyIndex = if (expanded) replyIndex else -1
        val replying = this.replyIndex in displayIndices
        reply.visibility = if (replying) VISIBLE else GONE
        if (replying) {
            replyInput.hint = Act.replyInput(acts[this.replyIndex])?.label ?: context.getString(R.string.reply_hint)
            if (!wasReplying || keyChanged) {
                replyInput.setText("")
                replyInput.requestFocus()
                replyInput.post {
                    context.getSystemService(InputMethodManager::class.java)
                        .showSoftInput(replyInput, InputMethodManager.SHOW_IMPLICIT)
                }
            }
        }
        val hasDetails = detailBody.visibility == VISIBLE && inlineLockDetails ||
            lines.visibility == VISIBLE || picture.visibility == VISIBLE || inlinePhotos.visibility == VISIBLE
        if (inlineLockDetails) details.visibility = if (hasDetails) VISIBLE else GONE
        more.visibility =
            if (hasDetails || progress.visibility == VISIBLE ||
                (!inlineLockDetails && actions.visibility == VISIBLE) || reply.visibility == VISIBLE
            ) VISIBLE else GONE
    }

    private fun actionChip(a: android.app.Notification.Action, e: Entry, index: Int): View {
        val originalLabel = a.title?.takeIf { it.isNotBlank() }
        // Presentation only: the existing live-action checks remain the sole
        // authority for execution. Do not infer permission from a button title.
        val restriction = if (!inlineLockDetails || e.isSample ||
            Act.canRunFloatingAction(context, e, a)) null
            else if (UnlockActionActivity.shouldRequestUnlock(e, a) ||
                WhatsAppReplyActivity.eligible(e, a)) R.string.floating_action_unlock_label
            else R.string.floating_action_system_label
        // Keep the original app label. The native-authentication marker is
        // visual only; execution follows the same native action routing.
        val label = originalLabel
        val click = OnClickListener { cb.onAction(e, id, index) }
        val chip: View = if (label != null) {
            Ui.text(context, if (inlineLockDetails) cardFont(14f).coerceAtMost(18f) else 14f,
                cardText(pal.text), bold = true, lines = if (inlineLockDetails) 2 else 1).apply {
                text = label
                gravity = Gravity.CENTER
                contentDescription = label
                if (inlineLockDetails) {
                    minHeight = dp(40)
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                } else setPadding(dp(14), 0, dp(14), 0)
            }
        } else {
            ImageView(context).apply {
                setImageDrawable(Apps.actionIcon(context, a))
                imageTintList = ColorStateList.valueOf(cardText(pal.text))
                if (inlineLockDetails) {
                    minimumHeight = dp(40)
                    maxHeight = dp(48)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setPadding(dp(6), dp(7), dp(6), dp(7))
                } else setPadding(dp(14), dp(7), dp(14), dp(7))
                contentDescription = a.title
            }
        }
        chip.background = Ui.pressable(actionSurface(), dp(if (inlineLockDetails) 20 else 17).toFloat(), pal.ripple)
        if (restriction != null) {
            chip.contentDescription = context.getString(restriction, originalLabel ?: "")
        }
        chip.setOnClickListener(click)
        if (restriction == R.string.floating_action_unlock_label) {
            val marker = context.getDrawable(android.R.drawable.ic_lock_lock)?.mutate()?.apply {
                setTint(cardText(pal.text))
                setBounds(0, 0, dp(9), dp(9))
            }
            if (marker != null) {
                if (chip is android.widget.TextView) {
                    chip.compoundDrawablePadding = dp(2)
                    chip.setCompoundDrawablesRelative(null, null, marker, null)
                } else {
                    // A native icon-only button keeps its original icon and
                    // click target, with a passive miniature lock in the corner.
                    return FrameLayout(context).apply {
                        addView(chip, FrameLayout.LayoutParams(-1, -1))
                        addView(ImageView(context).apply {
                            setImageDrawable(marker)
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            isClickable = false
                            isFocusable = false
                        }, FrameLayout.LayoutParams(dp(9), dp(9), Gravity.TOP or Gravity.END).apply {
                            topMargin = dp(4)
                            marginEnd = dp(4)
                        })
                        minimumHeight = chip.minimumHeight
                    }
                }
            }
        }
        return chip
    }

    private fun sendReply() {
        val e = entry ?: return
        val text = replyInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty() || replyIndex < 0) return
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        cb.onSendReply(e, id, replyIndex, text)
    }

    /** The message count on a collapsed Conversation stack's avatar; 0 hides it. */
    fun showCount(n: Int) = iconBox.showCount(n)

    /** "+n" on the thumbnail: a collapsed stack's other photos. Reset by every [bind]. */
    fun showMorePhotos(n: Int) {
        morePhotos.text = context.getString(R.string.more_photos, n)
        morePhotos.visibility = if (n > 0 && thumb.visibility == VISIBLE) VISIBLE else GONE
    }

    private fun bindImage(v: ImageView, d: Drawable?) {
        v.setImageDrawable(d)
        v.visibility = if (d != null) VISIBLE else GONE
    }
}

/**
 * A bounded, independently scrollable notification body. The header and action buttons
 * remain outside this view. The parent lock window retains its original sensor clearance.
 */
internal fun expandedBodyLimit(cardBudget: Int, chrome: Int, minimumReadable: Int): Int =
    (cardBudget - chrome).coerceAtLeast(minimumReadable.coerceAtLeast(1))

internal class CardDetailScroll(context: Context) : UnboundedHeightScrollView(context) {
    private var readingLimit = Int.MAX_VALUE

    internal fun updateReadingLimit(limit: Int): Boolean {
        val next = limit.coerceAtLeast(1)
        if (next == readingLimit) return false
        readingLimit = next
        forceLayout()
        return true
    }

    var reading = false
        set(value) {
            field = value
            isVerticalScrollBarEnabled = value
            // Native nested scrolling passes only the unconsumed vertical drag
            // to the enclosing card list once this reading body reaches an edge.
            isNestedScrollingEnabled = value
            if (!value) scrollTo(0, 0)
            requestLayout()
        }

    init {
        isFillViewport = false
        isVerticalScrollBarEnabled = false
        isNestedScrollingEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!reading) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val mode = View.MeasureSpec.getMode(heightMeasureSpec)
        if (readingLimit == Int.MAX_VALUE && mode == View.MeasureSpec.UNSPECIFIED) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val limit = if (mode == View.MeasureSpec.UNSPECIFIED) readingLimit
            else minOf(readingLimit, View.MeasureSpec.getSize(heightMeasureSpec))
        super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST))
    }

    fun ownsReadingGesture(): Boolean = reading && isShown &&
        (canScrollVertically(-1) || canScrollVertically(1) ||
            (getChildAt(0)?.measuredHeight ?: 0) > height - paddingTop - paddingBottom)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!reading) return false
        // Keep the child touch stream intact; nested scroll, not interception,
        // hands remaining vertical distance to the outer ScrollView.
        if (event.actionMasked == MotionEvent.ACTION_DOWN && ownsReadingGesture()) {
            parent?.requestDisallowInterceptTouchEvent(true)
        } else if (event.actionMasked == MotionEvent.ACTION_MOVE && ownsReadingGesture()) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        val handled = super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)
            parent?.requestDisallowInterceptTouchEvent(false)
        return handled
    }
}

/** A collapsed EARLIER stack: the newest card with the rest peeking out underneath. */
@SuppressLint("ViewConstructor")
class StackView(context: Context, cb: CardCallbacks, private val inlineLockDetails: Boolean = false,
    expandedCardMaxHeight: Int = 0, allowHeightMorph: () -> Boolean = { true }) : FrameLayout(context) {
    val card = CardView(context, cb, inlineLockDetails, expandedCardMaxHeight, allowHeightMorph)
    private val pal = Palette(context)
    private val sliver1 = View(context)
    private val sliver2 = View(context)
    private val rearCards = FloatingRearCards(context)
    private var rearCount = 0
    private var closingPreviewOwnsRear = false

    internal fun suppressRearForClosingPreview(suppress: Boolean) {
        if (closingPreviewOwnsRear != suppress) {
            closingPreviewOwnsRear = suppress
            invalidate()
        }
    }

    init {
        clipChildren = false
        // Rear artwork is recorded in this parent's display list, not the card's.
        // Redraw it for every drag and property animation frame.
        if (inlineLockDetails) card.swipe.onMotionFrame = {
            invalidate()
            // The outer compact extension is painted by the pile, not this
            // wrapper. Invalidate both display lists on every swipe frame.
            (parent as? FloatingPileRows)?.onCompactSwipeFrame()
        }
        // Slivers sit below the card rather than behind it: the card is translucent.
        sliver2.background = pal.sliver(2, dp(12).toFloat())
        sliver1.background = pal.sliver(1, dp(14).toFloat())
        addView(sliver2, LayoutParams(LayoutParams.MATCH_PARENT, dp(7), Gravity.BOTTOM).apply {
            marginStart = dp(30); marginEnd = dp(30)
        })
        addView(sliver1, LayoutParams(LayoutParams.MATCH_PARENT, dp(7), Gravity.BOTTOM).apply {
            marginStart = dp(14); marginEnd = dp(14); bottomMargin = dp(7)
        })
        addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14)
        })
    }

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        if (inlineLockDetails && rearCount > 0 && !closingPreviewOwnsRear) {
            val saved = canvas.save()
            canvas.translate(card.left.toFloat(), card.top.toFloat())
            canvas.concat(card.matrix)
            rearCards.draw(canvas, card, 0f, 0f, (height - card.top).toFloat(),
                rearCount, motionAlpha = card.alpha)
            canvas.restoreToCount(saved)
        }
        super.dispatchDraw(canvas)
    }

    fun bind(count: Int, compactPile: Boolean = false) {
        if (inlineLockDetails) {
            // The compact pile is decorated by FloatingPileRows; expanded-list
            // groups use exactly the same rear shapes and surface alpha locally.
            rearCount = if (compactPile) 0 else FloatingCardAppearance.pileLayers(count)
            card.groupedStackFace = rearCount > 0
            sliver1.visibility = GONE
            sliver2.visibility = GONE
            val margin = dp(if (compactPile) 0 else FloatingCardAppearance.pilePeekHeight(count, Prefs.floatingSamsungStyle))
            val lp = card.layoutParams as LayoutParams
            if (lp.bottomMargin != margin) {
                lp.bottomMargin = margin
                card.layoutParams = lp
            }
            invalidate()
            contentDescription = context.getString(R.string.more_in_stack, count - 1)
            return
        }
        // Keep the original non-floating panel appearance unchanged.
        sliver2.visibility = if (count > 2) VISIBLE else GONE
        (sliver1.layoutParams as LayoutParams).bottomMargin = dp(if (count > 2) 7 else 0)
        (card.layoutParams as LayoutParams).bottomMargin = dp(if (count > 2) 14 else 7)
        contentDescription = context.getString(R.string.more_in_stack, count - 1)
    }
}

/** An app icon, or for a conversation its Avatar badged with the app icon; optionally a message count. */
@SuppressLint("ViewConstructor")
class AvatarView(context: Context) : FrameLayout(context) {
    private val pal = Palette(context)
    private val icon = ImageView(context)
    private val avatar = ImageView(context)
    private val badge = ImageView(context)
    private val count = Ui.text(context, 11f, pal.onAccent, bold = true, lines = 1)

    init {
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        Ui.clipRounded(icon, dp(9).toFloat())
        avatar.scaleType = ImageView.ScaleType.CENTER_CROP
        Ui.clipOval(avatar)
        badge.background = Ui.rounded(pal.card or 0xFF000000.toInt(), dp(10).toFloat())
        badge.setPadding(dp(1), dp(1), dp(1), dp(1))
        Ui.clipOval(badge)
        count.gravity = Gravity.CENTER
        count.minWidth = dp(18)
        count.setPadding(dp(5), 0, dp(5), 0)
        count.background = Ui.rounded(pal.accent, dp(9).toFloat())
        count.visibility = GONE
        addView(icon, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(avatar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(badge, LayoutParams(dp(16), dp(16), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, -dp(3), -dp(3))
        })
        addView(count, LayoutParams(LayoutParams.WRAP_CONTENT, dp(18), Gravity.TOP or Gravity.END).apply {
            setMargins(0, -dp(5), -dp(6), 0)
        })
        clipChildren = false
    }

    fun bind(e: Entry, c: Content) {
        val appIcon = Apps.icon(context, e)
        val face = if (c.redacted) null else Apps.avatar(context, e)
        icon.setImageDrawable(if (face == null) appIcon else null)
        icon.visibility = if (face == null) VISIBLE else GONE
        avatar.setImageDrawable(face)
        avatar.visibility = if (face != null) VISIBLE else GONE
        badge.setImageDrawable(if (face != null) appIcon else null)
        badge.visibility = if (face != null) VISIBLE else GONE
        contentDescription = c.appName
    }

    fun showCount(n: Int) {
        count.text = java.text.NumberFormat.getIntegerInstance().format(n)
        count.visibility = if (n > 1) VISIBLE else GONE
    }
}
