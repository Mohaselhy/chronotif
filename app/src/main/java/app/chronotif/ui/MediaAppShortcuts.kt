// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.browse.MediaBrowser
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.media.MediaBrowserService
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
    private var lastVideoPackage: String? = null
    private val resumeRequests = mutableMapOf<Target, PlayerResume>()
    private val pendingChecks = mutableSetOf<Target>()
    private val main = Handler(Looper.getMainLooper())

    fun isPlayer(pkg: String): Boolean = pkg in musicPackages

    private fun supportsResume(kind: Target) = kind == Target.MUSIC || kind == Target.VIDEO

    private fun playerPackages(kind: Target): Set<String> = when (kind) {
        Target.MUSIC -> musicPackages
        Target.VIDEO -> videoPackages
        Target.YOUTUBE -> emptySet()
    }

    private fun rememberedPackage(kind: Target): String? = when (kind) {
        Target.MUSIC -> lastPackage
        Target.VIDEO -> lastVideoPackage
        Target.YOUTUBE -> null
    }

    private fun rememberPackage(kind: Target, pkg: String) {
        if (pkg !in playerPackages(kind)) return
        when (kind) {
            Target.MUSIC -> lastPackage = pkg
            Target.VIDEO -> lastVideoPackage = pkg
            Target.YOUTUBE -> Unit
        }
    }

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
        // The system's current media-key target can exist even when a player
        // has no visible active notification. Only accept the requested player.
        val systemPlayer = if (supportsResume(kind) && android.os.Build.VERSION.SDK_INT >= 33) {
            runCatching {
                val token = context.getSystemService(MediaSessionManager::class.java).mediaKeyEventSession
                    ?: return@runCatching null
                MediaController(context, token).takeIf { playerAllowed(context, kind, it.packageName) }
            }.getOrNull()
        } else null
        return (eligible + fromNotifications + listOfNotNull(systemPlayer)).distinctBy { it.sessionToken }
            .sortedWith(compareByDescending<MediaController> { playing(state(it)) }
                .thenByDescending { it.packageName == rememberedPackage(kind) }
                .thenByDescending { state(it)?.lastPositionUpdateTime ?: 0L })
    }

    fun available(context: Context): Boolean =
        canOpen(context, MORPHE) || canOpen(context, "com.google.android.youtube") ||
            lastPlayer(context) != null || samsungPlayers.any { canOpen(context, it) } ||
            Target.entries.any { sessions(context, it).isNotEmpty() }

    /** Visual signal only; use the same allowed sessions as the existing
     * shortcuts. No commands, app launches, or broader audio monitoring. */
    internal fun hasPlayingShortcut(context: Context): Boolean =
        Target.entries.any { kind ->
            sessions(context, kind).any { state(it)?.state == PlaybackState.STATE_PLAYING }
        }

    fun isPlaying(context: Context, kind: Target): Boolean {
        val target = sessions(context, kind).firstOrNull() ?: return false
        val active = playing(state(target))
        if (active) rememberPackage(kind, target.packageName)
        return active
    }

    fun toggle(context: Context, kind: Target) {
        if (!allowed(context)) return
        if (kind in resumeRequests || kind in pendingChecks) return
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
                rememberPackage(kind, target.packageName)
                if (supportsResume(kind) && !pause) {
                    confirmPlayback(context.applicationContext, kind, target.packageName) {
                        resumePlayer(context.applicationContext, kind)
                    }
                }
                return
            }
        }
        // Fallback: only the live, unambiguous app-provided background action.
        val candidates = shownMedia(context, entries(context)).filter { matches(it.pkg, kind) }
            .sortedWith(compareByDescending<Entry> { it.pkg == target?.packageName }
                .thenByDescending { it.pkg == rememberedPackage(kind) }.thenByDescending { it.alertTime })
        for (candidate in candidates) {
            if (target != null && candidate.pkg != target.packageName) continue
            val e = CardSource.Real.get(candidate.key) ?: continue
            if (e.pkg != candidate.pkg || e.sbn.user != android.os.Process.myUserHandle() ||
                LockPolicy.visibility(context, e) != LockPolicy.Vis.SHOW) continue
            val wasPlaying = LockPolicy.playing(context, e)
            val action = if (wasPlaying) MediaActionSignal.pauseAction(e.n, context)
                else MediaActionSignal.playAction(e.n, context)
            if (android.os.Build.VERSION.SDK_INT >= 31 && action != null && action.actionIntent != null &&
                !action.actionIntent.isActivity && Act.canRunFloatingAction(context, e, action) &&
                CardSource.Real.dispatchAction(context, e, action, showFailure = false) == Act.Sent.SENT) {
                rememberPackage(kind, e.pkg)
                if (supportsResume(kind) && !wasPlaying) {
                    confirmPlayback(context.applicationContext, kind, e.pkg) {
                        resumePlayer(context.applicationContext, kind)
                    }
                }
                return
            }
        }
        if (supportsResume(kind) && !playing(target?.let(::state)) && resumePlayer(context, kind)) return
        Toast.makeText(context, "No active ${label(kind)} playback session", Toast.LENGTH_SHORT).show()
    }

    // Only the player itself can restore its last media after its process dies.
    // A user tap requests the documented recent-media root from an exported,
    // authorized browser service. No file scanning, private intents, or app launch.
    private fun playerAllowed(context: Context, kind: Target, pkg: String): Boolean =
        allowed(context) && Prefs.floatingLockMedia && pkg in playerPackages(kind) && included(pkg) &&
            context.getSystemService(android.os.PowerManager::class.java).isInteractive &&
            entries(context).none { it.pkg == pkg && LockPolicy.visibility(context, it) != LockPolicy.Vis.SHOW }

    private fun confirmPlayback(context: Context, kind: Target, pkg: String, onFailure: () -> Unit) {
        pendingChecks.add(kind)
        main.postDelayed({
            pendingChecks.remove(kind)
            if (playerAllowed(context, kind, pkg) &&
                sessions(context, kind).none { playing(state(it)) }) {
                onFailure()
            }
        }, 1800L)
    }

    /** The documented media-button receiver is opt-in, and may restart
     * an inactive player. Never broadcast to other apps or guess a private component. */
    private fun resumeViaReceiver(context: Context, kind: Target): Boolean {
        val app = context.applicationContext
        val packages = (listOfNotNull(rememberedPackage(kind)) + playerPackages(kind)).distinct()
        val pm = app.packageManager
        val receivers = packages.filter { playerAllowed(app, kind, it) }.flatMap { pkg ->
            runCatching {
                pm.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg), 0)
                    .mapNotNull { result ->
                        val info = result.activityInfo ?: return@mapNotNull null
                        if (info.packageName != pkg || !info.exported || !info.enabled ||
                            !info.applicationInfo.enabled ||
                            (info.permission != null && app.checkSelfPermission(info.permission) !=
                                PackageManager.PERMISSION_GRANTED)) null
                        else ComponentName(info.packageName, info.name)
                    }
            }.getOrDefault(emptyList())
        }.distinct()
        val component = receivers.filter { it.packageName == rememberedPackage(kind) }.singleOrNull()
            ?: receivers.singleOrNull() ?: return false
        if (!playerAllowed(app, kind, component.packageName)) return false
        val sent = runCatching {
            val now = android.os.SystemClock.uptimeMillis()
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                app.sendBroadcast(Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(component)
                    .putExtra(Intent.EXTRA_KEY_EVENT,
                        KeyEvent(now, android.os.SystemClock.uptimeMillis(), action,
                            KeyEvent.KEYCODE_MEDIA_PLAY, 0)))
            }
            true
        }.getOrDefault(false)
        if (sent) confirmPlayback(app, kind, component.packageName) {
            Toast.makeText(app, "${label(kind)} did not confirm playback", Toast.LENGTH_SHORT).show()
        }
        return sent
    }

    private fun resumePlayer(context: Context, kind: Target): Boolean {
        val app = context.applicationContext
        val packages = (listOfNotNull(rememberedPackage(kind)) + playerPackages(kind)).distinct()
        val pm = app.packageManager
        val components = packages.filter { playerAllowed(app, kind, it) }.flatMap { pkg ->
            runCatching {
                pm.queryIntentServices(Intent(MediaBrowserService.SERVICE_INTERFACE).setPackage(pkg), 0)
                    .mapNotNull { result ->
                        val info = result.serviceInfo ?: return@mapNotNull null
                        if (info.packageName != pkg || !info.exported || !info.enabled ||
                            !info.applicationInfo.enabled ||
                            (info.permission != null && app.checkSelfPermission(info.permission) !=
                                PackageManager.PERMISSION_GRANTED)) null
                        else ComponentName(info.packageName, info.name)
                    }
            }.getOrDefault(emptyList())
        }.distinct()
        if (components.isEmpty()) {
            if (!resumeViaReceiver(app, kind)) {
                Toast.makeText(app, "${label(kind)} has no accessible playback resume service or receiver", Toast.LENGTH_SHORT).show()
            }
            return true
        }
        PlayerResume(app, kind, components).also { resumeRequests[kind] = it; it.start() }
        return true
    }

    private class PlayerResume(private val context: Context, private val kind: Target,
        private val components: List<ComponentName>) {
        private val handler = Handler(Looper.getMainLooper())
        private var browser: MediaBrowser? = null
        private var index = 0
        private var generation = 0
        private var done = false

        fun start() = next()

        private fun close() {
            generation++
            handler.removeCallbacksAndMessages(null)
            val previous = browser
            browser = null
            runCatching { previous?.disconnect() }
        }

        private fun finish(success: Boolean) {
            if (done) return
            done = true
            close()
            if (resumeRequests[kind] === this) resumeRequests.remove(kind)
            if (!success && allowed(context) && !resumeViaReceiver(context, kind)) {
                Toast.makeText(context, "${label(kind)} could not resume the last playback", Toast.LENGTH_SHORT).show()
            }
        }

        private fun next() {
            if (done) return
            close()
            if (index >= components.size || !allowed(context)) { finish(false); return }
            val component = components[index++]
            if (!playerAllowed(context, kind, component.packageName)) { next(); return }
            val attempt = generation
            val hints = Bundle().apply { putBoolean(MediaBrowserService.BrowserRoot.EXTRA_RECENT, true) }
            val connection = object : MediaBrowser.ConnectionCallback() {
                override fun onConnected() {
                    if (done || generation != attempt) return
                    val b = browser ?: return
                    if (!playerAllowed(context, kind, component.packageName)) { finish(false); return }
                    // Android's standard resumption sequence reconnects with a
                    // recent-root hint, then prepares and plays the player's
                    // restored session. Samsung Video may not publish a
                    // browsable recent child even when it can restore playback.
                    // Try this ONLY for Video, via the same authorized service.
                    if (kind == Target.VIDEO) {
                        val ctl = runCatching { MediaController(context, b.sessionToken) }.getOrNull()
                        if (ctl != null && ctl.packageName == component.packageName &&
                            playerAllowed(context, kind, ctl.packageName)) {
                            val sent = runCatching {
                                if (!playing(state(ctl))) {
                                    ctl.transportControls.prepare()
                                    ctl.transportControls.play()
                                }
                                true
                            }.getOrDefault(false)
                            if (sent) {
                                handler.removeCallbacksAndMessages(null)
                                handler.postDelayed({
                                    if (done || generation != attempt) return@postDelayed
                                    if (!playerAllowed(context, kind, component.packageName)) {
                                        finish(false)
                                        return@postDelayed
                                    }
                                    val observed = playing(state(ctl)) || sessions(context, kind).any {
                                        it.packageName == component.packageName && playing(state(it))
                                    }
                                    if (observed) {
                                        rememberPackage(kind, component.packageName)
                                        finish(true)
                                    } else next()
                                }, 2500L)
                                return
                            }
                        }
                    }
                    // EXTRA_RECENT is a client root hint. Android's documented
                    // service contract does not require echoing it in root extras.
                    // Only accept a single playable recent item and let the
                    // player's own onPlay callback decide how to resume.
                    val subscribed = runCatching {
                        b.subscribe(b.root, object : MediaBrowser.SubscriptionCallback() {
                            override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowser.MediaItem>) {
                                if (done || generation != attempt) return
                                if (!playerAllowed(context, kind, component.packageName)) { finish(false); return }
                                val item = children.singleOrNull { it.isPlayable }
                                if (item == null || item.mediaId.isNullOrBlank()) { next(); return }
                                val sent = runCatching {
                                    val ctl = MediaController(context, b.sessionToken)
                                    if (ctl.packageName != component.packageName) false
                                    else {
                                        // onPlay is the documented Android resumption callback;
                                        // avoid restarting a specific file from the beginning.
                                        if (!playing(state(ctl))) ctl.transportControls.play()
                                        rememberPackage(kind, component.packageName)
                                        true
                                    }
                                }.getOrDefault(false)
                                if (sent) {
                                    // Give the player time to receive the command before unbinding.
                                    handler.removeCallbacksAndMessages(null)
                                    handler.postDelayed({
                                        val observed = sessions(context, kind).any {
                                            it.packageName == component.packageName && playing(state(it))
                                        }
                                        val stillPlaying = runCatching {
                                            playing(state(MediaController(context, b.sessionToken)))
                                        }.getOrDefault(false)
                                        finish(observed || stillPlaying)
                                    }, 1800L)
                                } else next()
                            }

                            override fun onError(parentId: String) {
                                if (!done && generation == attempt) next()
                            }
                        })
                    }.isSuccess
                    if (!subscribed && !done && generation == attempt) next()
                }

                override fun onConnectionFailed() {
                    if (!done && generation == attempt) next()
                }

                override fun onConnectionSuspended() {
                    if (!done && generation == attempt) next()
                }
            }
            val connected = runCatching {
                browser = MediaBrowser(context, component, connection, hints)
                browser!!.connect()
            }.isSuccess
            if (!connected) { next(); return }
            if (!done && generation == attempt) {
                handler.postDelayed({ if (!done && generation == attempt) next() }, 2000L)
            }
        }
    }

    private fun label(kind: Target) = when (kind) {
        Target.YOUTUBE -> "Morphe YouTube"
        Target.MUSIC -> "Samsung Music"
        Target.VIDEO -> "Samsung Video"
    }

    fun updateButton(context: Context, button: ImageView, kind: Target) {
        val target = sessions(context, kind).firstOrNull()
        val current = target?.let(::state)
        val active = playing(current)
        if (active && target != null) rememberPackage(kind, target.packageName)
        // Activation is strictly actual playback, not buffering/connecting.
        // The existing button update path invalidates the decorative rim.
        val glowing = current?.state == PlaybackState.STATE_PLAYING
        if (button.isActivated != glowing) {
            button.isActivated = glowing
            (button.parent as? android.view.View)?.invalidate()
        }
        button.setImageResource(when {
            active -> R.drawable.ic_media_pause
            kind == Target.MUSIC -> R.drawable.ic_media_music_play
            else -> R.drawable.ic_media_play
        })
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
            // Keep the YouTube play mark visually as large as Samsung Music's glyph.
            // Match its drawable scale by using the same compact icon inset.
            val padding = context.dp(if (kind == Target.YOUTUBE) 8 else 14)
            val verticalPadding = context.dp(if (kind == Target.YOUTUBE) 12 else 18)
            setPadding(padding, verticalPadding, padding, verticalPadding)
            setImageResource(if (kind == Target.MUSIC) R.drawable.ic_media_music_play else R.drawable.ic_media_play)
            contentDescription = "Play or pause " + label(kind)
            setOnClickListener {
                toggle(context, kind)
                postDelayed({ if (isAttachedToWindow) updateButton(context, this, kind) }, 350L)
            }
        }
}
