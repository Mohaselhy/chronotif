// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import app.chronotif.Entry
import app.chronotif.Act
import app.chronotif.CardSource
import app.chronotif.MediaActionSignal
import app.chronotif.MediaDismiss
import app.chronotif.core.Kind
import android.media.session.MediaController
import android.media.session.PlaybackState
import app.chronotif.LockPolicy
import app.chronotif.Prefs
import app.chronotif.core.Level

/** Explicit user-tapped app shortcuts and media session playback commands.
 * Keep only an in-memory package name of a visible, same-profile media session. */
internal object MediaAppShortcuts {
    const val MORPHE = "app.morphe.android.youtube"
    private var lastPackage: String? = null

    fun isPlayer(pkg: String): Boolean =
        pkg != MORPHE && pkg != "com.google.android.youtube" &&
            pkg != RecorderPillView.PACKAGE && pkg != "app.chronotif.custom"

    fun canOpen(context: Context, pkg: String): Boolean =
        Prefs.appLevel("$pkg|${android.os.Process.myUserHandle().hashCode()}").level != Level.EXCLUDED &&
            runCatching { context.packageManager.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)

    fun remember(context: Context, e: Entry) {
        if (isPlayer(e.pkg) && e.sbn.user == android.os.Process.myUserHandle() &&
            LockPolicy.visibility(context, e) == LockPolicy.Vis.SHOW && canOpen(context, e.pkg))
            lastPackage = e.pkg
    }

    fun lastPlayer(context: Context): String? =
        if (LockPolicy.hidesContent(context)) null else lastPackage?.takeIf { canOpen(context, it) }

    fun available(context: Context): Boolean = canOpen(context, MORPHE) || lastPlayer(context) != null

    fun openYouTube(context: Context) {
        if (canOpen(context, MORPHE)) OpenRecorderActivity.requestApp(context, MORPHE)
        else Toast.makeText(context, "Morphe YouTube not available", Toast.LENGTH_SHORT).show()
    }

    private fun eligiblePlayers(context: Context): List<Entry> {
        if (!LockPolicy.allowsFloatingCards(context) || LockPolicy.hidesContent(context)) return emptyList()
        return CardSource.Real.visible().filter {
            it.kind == Kind.MEDIA && !it.isSample && isPlayer(it.pkg) &&
                it.sbn.user == android.os.Process.myUserHandle() &&
                LockPolicy.visibility(context, it) == LockPolicy.Vis.SHOW
        }.sortedWith(compareByDescending<Entry> { it.pkg == lastPackage }.thenByDescending { it.alertTime })
    }

    private fun controller(context: Context, e: Entry): MediaController? =
        MediaDismiss.mediaToken(e.n)?.let { token ->
            runCatching { MediaController(context, token) }.getOrNull()?.takeIf { it.packageName == e.pkg }
        }

    private fun alreadyPlaying(state: PlaybackState?) = state?.state in setOf(
        PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING)

    internal fun canResume(state: PlaybackState?): Boolean =
        state != null && (state.actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE)) != 0L

    fun hasResumeTarget(context: Context): Boolean = eligiblePlayers(context).any { e ->
        val state = runCatching { controller(context, e)?.playbackState }.getOrNull()
        alreadyPlaying(state) || canResume(state) ||
            MediaActionSignal.playAction(e.n, context)?.let { Act.canRunFloatingAction(context, e, it) } == true
    }

    fun resumeLastPlayer(context: Context) {
        // Re-read the active notifications and session at the actual tap.
        // No generic media key, app launch, stale pending intent, or fabricated session.
        for (candidate in eligiblePlayers(context)) {
            val e = CardSource.Real.get(candidate.key) ?: continue
            if (e.pkg != candidate.pkg || e.sbn.user != android.os.Process.myUserHandle() ||
                e.kind != Kind.MEDIA || LockPolicy.visibility(context, e) != LockPolicy.Vis.SHOW) continue
            val ctl = controller(context, e)
            val state = runCatching { ctl?.playbackState }.getOrNull()
            if (alreadyPlaying(state)) return
            if (ctl != null && canResume(state) &&
                runCatching { ctl.transportControls.play() }.isSuccess) {
                remember(context, e)
                return
            }
            val action = MediaActionSignal.playAction(e.n, context)
            if (action != null && Act.canRunFloatingAction(context, e, action) &&
                CardSource.Real.dispatchAction(context, e, action, showFailure = false) == Act.Sent.SENT) {
                remember(context, e)
                return
            }
        }
        Toast.makeText(context, "No resumable background music or video", Toast.LENGTH_SHORT).show()
    }

    fun button(context: Context, label: String, youtube: Boolean, action: () -> Unit): TextView =
        Ui.text(context, 16f, if (youtube) 0xFFFF6666.toInt() else Color.WHITE, lines = 1).apply {
            text = if (youtube) "▣" else "▶"
            gravity = Gravity.CENTER
            contentDescription = label
            setOnClickListener { action() }
        }
}
