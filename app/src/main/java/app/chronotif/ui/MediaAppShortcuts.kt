// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.view.Gravity
import android.view.KeyEvent
import android.widget.ImageView
import android.content.res.ColorStateList
import app.chronotif.R
import android.widget.Toast
import app.chronotif.Act
import app.chronotif.CardSource
import app.chronotif.Entry
import app.chronotif.ListenerService
import app.chronotif.LockPolicy
import app.chronotif.MediaActionSignal
import app.chronotif.MediaDismiss
import app.chronotif.Prefs
import app.chronotif.core.Kind
import app.chronotif.core.Level

/** Playback only: no shortcut launches, generic key broadcasts, or new permissions.
 * Android's notification-listener session API supplies current-user active controllers. */
internal object MediaAppShortcuts {
    const val MORPHE = "app.morphe.android.youtube"
    private val youtubePackages = setOf(MORPHE, "com.google.android.youtube")
    private val musicPackages = setOf("com.sec.android.app.music", "com.samsung.android.app.music")
    private val videoPackages = setOf("com.samsung.android.video", "com.sec.android.app.videoplayer",
        "com.samsung.android.videoplayer", "com.samsung.android.app.video")
    private val samsungPlayers = musicPackages + videoPackages
    enum class Target { YOUTUBE, MUSIC, VIDEO }
    private var lastPackage: String? = null

    fun isPlayer(pkg: String): Boolean = pkg in musicPackages

    private fun included(pkg: String): Boolean =
        Prefs.appLevel("$pkg|${android.os.Process.myUserHandle().hashCode()}").level != Level.EXCLUDED

    fun canOpen(context: Context, pkg: String): Boolean = included(pkg) &&
        runCatching { context.packageManager.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)

    fun remember(context: Context, e: Entry) {
        if (isPlayer(e.pkg) && e.sbn.user == android.os.Process.myUserHandle() &&
            LockPolicy.visibility(context, e) == LockPolicy.Vis.SHOW && included(e.pkg))
            lastPackage = e.pkg
    }

    fun lastPlayer(context: Context): String? =
        if (LockPolicy.hidesContent(context)) null else lastPackage?.takeIf(::included)

    private fun allowed(context: Context) =
        LockPolicy.allowsFloatingCards(context) && !LockPolicy.hidesContent(context) &&
            ListenerService.instance != null

    private fun entries(context: Context) = CardSource.Real.visible().filter {
        it.sbn.user == android.os.Process.myUserHandle() && !it.isSample
    }

    private fun shownMedia(context: Context, all: List<Entry>) = all.filter {
        it.kind == Kind.MEDIA && LockPolicy.visibility(context, it) == LockPolicy.Vis.SHOW &&
            included(it.pkg)
    }

    private fun controller(context: Context, e: Entry): MediaController? =
        MediaDismiss.mediaToken(e.n)?.let { token ->
            runCatching { MediaController(context, token) }.getOrNull()?.takeIf { it.packageName == e.pkg }
        }

    private fun state(c: MediaController): PlaybackState? =
        runCatching { c.playbackState }.getOrNull()

    private fun playing(state: PlaybackState?): Boolean = state?.state in setOf(
        PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING)

    private fun matches(pkg: String, target: Target) = when (target) {
        Target.YOUTUBE -> pkg in youtubePackages
        Target.MUSIC -> pkg in musicPackages
        Target.VIDEO -> pkg in videoPackages
    }

    private fun sessions(context: Context, kind: Target): List<MediaController> {
        if (!allowed(context)) return emptyList()
        val all = entries(context)
        val media = shownMedia(context, all)
        val active = runCatching {
            context.getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(ComponentName(context, ListenerService::class.java))
        }.getOrDefault(emptyList())
        // Do not expose or control sessions whose associated notifications are hidden.
        // The explicit Samsung/YouTube targets may also publish a session without a media notification.
        val eligible = active.filter { c ->
            val pkg = c.packageName
            matches(pkg, kind) && included(pkg) &&
                all.none { it.pkg == pkg && LockPolicy.visibility(context, it) != LockPolicy.Vis.SHOW } &&
                (pkg in samsungPlayers || pkg in youtubePackages ||
                    media.any { it.pkg == pkg && MediaDismiss.mediaToken(it.n) == c.sessionToken })
        }
        val fromNotifications = media.filter { matches(it.pkg, kind) }
            .mapNotNull { controller(context, it) }
        return (eligible + fromNotifications).distinctBy { it.sessionToken }
            .sortedWith(compareByDescending<MediaController> { playing(state(it)) }
                .thenByDescending { kind == Target.MUSIC && it.packageName == lastPackage }
                .thenByDescending { state(it)?.lastPositionUpdateTime ?: 0L })
    }

    fun available(context: Context): Boolean =
        canOpen(context, MORPHE) || canOpen(context, "com.google.android.youtube") ||
            lastPlayer(context) != null || samsungPlayers.any { canOpen(context, it) } ||
            Target.entries.any { sessions(context, it).isNotEmpty() }

    fun isPlaying(context: Context, kind: Target): Boolean =
        sessions(context, kind).firstOrNull()?.let { playing(state(it)) } ?: false

    fun toggle(context: Context, kind: Target) {
        if (!allowed(context)) return
        val target = sessions(context, kind).firstOrNull()
        if (target != null) {
            val current = state(target)
            val pause = playing(current)
            val command = if (pause) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY
            // One targeted command only. Never route a key to a different app.
            val sent = runCatching {
                if ((current?.actions ?: 0L) and (command or PlaybackState.ACTION_PLAY_PAUSE) != 0L) {
                    if (pause) target.transportControls.pause() else target.transportControls.play()
                    true
                } else {
                    val key = if (current == null) KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                        else if (pause) KeyEvent.KEYCODE_MEDIA_PAUSE else KeyEvent.KEYCODE_MEDIA_PLAY
                    val down = target.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                    val up = target.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                    down || up
                }
            }.getOrDefault(false)
            if (sent) {
                if (kind == Target.MUSIC) lastPackage = target.packageName
                return
            }
        }
        // Fallback: only the live, unambiguous app-provided background action.
        val candidates = shownMedia(context, entries(context)).filter { matches(it.pkg, kind) }
            .sortedWith(compareByDescending<Entry> { it.pkg == target?.packageName }
                .thenByDescending { it.pkg == lastPackage }.thenByDescending { it.alertTime })
        for (candidate in candidates) {
            if (target != null && candidate.pkg != target.packageName) continue
            val e = CardSource.Real.get(candidate.key) ?: continue
            if (e.pkg != candidate.pkg || e.sbn.user != android.os.Process.myUserHandle() ||
                LockPolicy.visibility(context, e) != LockPolicy.Vis.SHOW) continue
            val action = if (LockPolicy.playing(context, e)) MediaActionSignal.pauseAction(e.n, context)
                else MediaActionSignal.playAction(e.n, context)
            if (android.os.Build.VERSION.SDK_INT >= 31 && action != null && action.actionIntent != null &&
                !action.actionIntent.isActivity && Act.canRunFloatingAction(context, e, action) &&
                CardSource.Real.dispatchAction(context, e, action, showFailure = false) == Act.Sent.SENT) {
                if (kind == Target.MUSIC) lastPackage = e.pkg
                return
            }
        }
        Toast.makeText(context, "No active ${label(kind)} playback session", Toast.LENGTH_SHORT).show()
    }

    private fun label(kind: Target) = when (kind) {
        Target.YOUTUBE -> "Morphe YouTube"
        Target.MUSIC -> "Samsung Music"
        Target.VIDEO -> "Samsung Video"
    }

    fun updateButton(context: Context, button: ImageView, kind: Target) {
        val active = isPlaying(context, kind)
        button.setImageResource(if (active) R.drawable.ic_media_pause else R.drawable.ic_media_play)
        button.contentDescription = (if (active) "Pause " else "Play ") + label(kind)
        val tint = when (kind) {
            Target.YOUTUBE -> 0xFFFF6666.toInt()
            Target.MUSIC -> FloatingGlass.text(Palette(context).text)
            Target.VIDEO -> Color.WHITE
        }
        button.imageTintList = ColorStateList.valueOf(tint)
    }

    fun button(context: Context, kind: Target): ImageView =
        ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            val padding = context.dp(9)
            setPadding(padding, padding, padding, padding)
            setImageResource(R.drawable.ic_media_play)
            contentDescription = "Play or pause " + label(kind)
            setOnClickListener {
                toggle(context, kind)
                postDelayed({ if (isAttachedToWindow) updateButton(context, this, kind) }, 350L)
            }
        }
}
