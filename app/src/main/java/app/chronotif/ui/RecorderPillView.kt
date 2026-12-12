// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.annotation.SuppressLint
import android.app.Notification
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import app.chronotif.Act
import app.chronotif.Apps
import app.chronotif.Content
import app.chronotif.Entry
import app.chronotif.LockPolicy
import app.chronotif.CardSource
import app.chronotif.Prefs
import app.chronotif.core.Level
import app.chronotif.R

/** A visible, active recorder notification's shortcut. Never creates a recording,
 * changes microphone permissions, hides the original notification or bypasses keyguard. */
@SuppressLint("ViewConstructor")
internal class RecorderPillView(context: Context, private val cb: CardCallbacks) : LinearLayout(context) {
    private val pill = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = LAYOUT_DIRECTION_LTR
        setPadding(dp(8), 0, dp(8), 0)
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(0xC52D2D30.toInt())
            setStroke(dp(1), 0x44FFFFFF)
        }
    }
    private val swipeClear = SwipeClearPill(context, pill)

    init {
        orientation = VERTICAL
        addView(swipeClear, Ui.lp(-1, dp(36)).apply { gravity = Gravity.LEFT })
    }

    fun bindClear(dismissAll: (() -> Unit)?) = swipeClear.bind(dismissAll)

    fun bindIdle() {
        pill.removeAllViews()
        pill.addView(Ui.text(context, 13f, Color.WHITE, lines = 1).apply {
            text = "●"
            setTextColor(0xFFFF6666.toInt())
            gravity = Gravity.CENTER
            contentDescription = context.getString(R.string.recorder_open)
            setOnClickListener { OpenRecorderActivity.request(context) }
        }, Ui.lp(dp(32), -1))
        pill.addView(Ui.text(context, 13f, Color.WHITE, lines = 1).apply {
            text = context.getString(R.string.recorder_record)
            gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(8), 0)
            contentDescription = context.getString(R.string.recorder_open)
            setOnClickListener { OpenRecorderActivity.request(context) }
        }, Ui.lp(-2, -1))
    }

    fun bind(e: Entry, c: Content) {
        pill.removeAllViews()
        val app = ImageView(context).apply {
            setImageDrawable(Apps.icon(context, e))
            setPadding(dp(6), dp(6), dp(6), dp(6))
            contentDescription = "Voice Recorder — open"
            setOnClickListener { openLive(e) }
        }
        pill.addView(app, Ui.lp(dp(36), -1))
        val actions = e.n.actions.orEmpty().mapIndexedNotNull { i, action ->
            if (recorderAction(action.title?.toString().orEmpty()) &&
                action.actionIntent != null && (Act.canRunFloatingAction(context, e, action) ||
                    UnlockActionActivity.shouldRequestUnlock(e, action))) i to action else null
        }.take(2)
        if (actions.isEmpty()) {
            // If Android requires authentication or no eligible action is exposed,
            // offer the normal explicit app-opening handoff instead.
            pill.addView(Ui.text(context, 12f, Color.WHITE, lines = 1).apply {
                text = "Recorder ↗"
                gravity = Gravity.CENTER
                setPadding(dp(4), 0, dp(6), 0)
                contentDescription = "Open Voice Recorder to control recording"
                setOnClickListener { openLive(e) }
            }, Ui.lp(-2, -1))
        } else {
            for ((index, action) in actions) {
                val label = action.title?.toString().orEmpty()
                val normalized = label.trim().lowercase(java.util.Locale.ROOT)
                val glyph = when (normalized) {
                    "pause", "pause recording", "إيقاف مؤقت" -> "Ⅱ"
                    "resume", "resume recording", "استئناف" -> "▶"
                    else -> "■"
                }
                pill.addView(Ui.text(context, 14f, Color.WHITE, lines = 1).apply {
                    text = glyph
                    gravity = Gravity.CENTER
                    setPadding(dp(6), 0, dp(6), 0)
                    contentDescription = label
                    setOnClickListener { cb.onAction(e, e.key, index) }
                }, Ui.lp(dp(32), -1))
            }
        }
    }

    private fun openLive(e: Entry) {
        val live = CardSource.Real.get(e.key) ?: return
        if (!LockPolicy.allowsFloatingCards(context) ||
            LockPolicy.visibility(context, live) != LockPolicy.Vis.SHOW || !eligible(live)) return
        cb.onTap(live, Content.of(context, live, false))
    }

    fun hitsPill(x: Float, y: Float): Boolean {
        if (!swipeClear.isShown) return false
        val at = IntArray(2)
        swipeClear.getLocationOnScreen(at)
        return x >= at[0] && x < at[0] + swipeClear.width && y >= at[1] && y < at[1] + swipeClear.height
    }

    companion object {
        const val PACKAGE = "com.sec.android.app.voicenote"

        fun shortcutAvailable(context: Context): Boolean =
            Prefs.floatingRecorderPill &&
                Prefs.appLevel("$PACKAGE|${android.os.Process.myUserHandle().hashCode()}").level != Level.EXCLUDED &&
                runCatching { context.packageManager.getLaunchIntentForPackage(PACKAGE) != null }.getOrDefault(false)

        fun recorderAction(title: String): Boolean =
            title.trim().lowercase(java.util.Locale.ROOT) in setOf(
                "pause", "pause recording", "resume", "resume recording", "stop", "stop recording",
                "إيقاف مؤقت", "استئناف", "إيقاف التسجيل", "إيقاف")

        fun eligible(e: Entry): Boolean =
            e.pkg == PACKAGE && !e.isSummary &&
                e.sbn.user == android.os.Process.myUserHandle() &&
                e.n.flags and Notification.FLAG_ONGOING_EVENT != 0 &&
                e.n.actions.orEmpty().any { recorderAction(it.title?.toString().orEmpty()) }
    }
}
