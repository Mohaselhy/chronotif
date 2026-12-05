// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.app.KeyguardManager
import android.app.Notification
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService.Ranking
import app.chronotif.core.Kind

/** Decides when the lock-screen view appears and what it may reveal. */
object LockPolicy {
    enum class Vis { SHOW, REDACT, HIDE }

    /**
     * Mirrors SystemUI: content is only hidden when the device has a secure lock. The most
     * restrictive of the app's notification visibility and the channel override wins; the
     * system "hide sensitive content" setting (or ours) redacts everything not marked public.
     */
    fun visibility(context: Context, e: Entry): Vis = visibility(e, Snapshot(context))

    /** [visibility] for one of many notifications, with what it reads from the system read once in [lock]. */
    fun visibility(e: Entry, lock: Snapshot): Vis {
        // The Tutorial's samples are made up: nothing in them is private.
        if (e.isSample) return Vis.SHOW
        if (!lock.secure) return if (lock.hideContent) Vis.REDACT else Vis.SHOW

        var v = e.n.visibility
        val overrides = listOf(
            if (Build.VERSION.SDK_INT >= 31) e.ranking.lockscreenVisibilityOverride else null,
            e.ranking.channel?.lockscreenVisibility,
        )
        for (o in overrides) if (o != null && o != Ranking.VISIBILITY_NO_OVERRIDE) v = minOf(v, o)
        if (v == Notification.VISIBILITY_SECRET) return Vis.HIDE
        if (v == Notification.VISIBILITY_PUBLIC) return Vis.SHOW
        return if (lock.hideContent || !lock.allowsPrivate) Vis.REDACT else Vis.SHOW
    }

    /**
     * What [visibility] reads from the system and settings, read once for a whole list rather than
     * per card: whether the device is secure is a call into another process.
     */
    class Snapshot(context: Context) {
        val secure = context.getSystemService(KeyguardManager::class.java).isDeviceSecure
        val hideContent = Prefs.lockHideContent
        /** Read only if a card needs it. */
        val allowsPrivate by lazy(LazyThreadSafetyMode.NONE) { systemAllowsPrivate(context) }
    }

    /**
     * Whether the lock screen hides private content in general: our setting, or the system's
     * with a secure lock. Search keeps contacts, events and Files back behind an unlock then.
     */
    fun hidesContent(context: Context): Boolean {
        if (Prefs.lockHideContent) return true
        val secure = context.getSystemService(KeyguardManager::class.java).isDeviceSecure
        return secure && !systemAllowsPrivate(context)
    }

    fun shouldShow(context: Context): Boolean {
        val mode = Prefs.lockMode
        val locked = context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (BuildConfig.DEBUG) {
            android.util.Log.d("Chronotif", "lock? enabled=${Prefs.enabled} mode=$mode connected=${NotifStore.connected} locked=$locked " +
                "system=${systemShowsNotifications(context)} busy=${busy(context)} new=${NotifStore.newCount()}")
        }
        if (!Prefs.enabled || mode == Prefs.LOCK_OFF || !NotifStore.connected) return false
        if (!locked) return false
        if (!systemShowsNotifications(context)) return false
        if (busy(context)) return false

        val lastCheck = Prefs.lastCheck
        // Playing media brings the view up, to show its artwork and controls (ADR 0012).
        // Paused players don't: apps leave them around for hours.
        if (NotifStore.visible().any { it.kind == Kind.MEDIA && playing(context, it) && visibility(context, it) != Vis.HIDE }) return true
        // Calls and running work never bring the view up on their own.
        val shown = NotifStore.visible().filter {
            it.kind == Kind.NOTIFICATION && NotifStore.showsAnything(it) && visibility(context, it) != Vis.HIDE
        }
        return when (mode) {
            Prefs.LOCK_ALWAYS -> shown.isNotEmpty()
            else -> shown.any { NotifStore.showsNew(it, lastCheck) }
        }
    }

    /** Diagnose without exposing notification contents; retain all system privacy protections. */
    fun compactBlockReason(context: Context): String? = when {
        !Prefs.enabled || !Prefs.compactLock -> "Compact mode disabled"
        !NotifStore.connected -> "Notification listener disconnected"
        !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked -> "Device unlocked"
        !systemShowsNotifications(context) -> "System lock-screen notifications disabled"
        busy(context) -> "Call or alarm in progress"
        else -> null
    }

    fun compactEntries(context: Context): List<Entry> {
        if (compactBlockReason(context) != null) return emptyList()
        val lock = Snapshot(context)
        return NotifStore.visible().filter {
            !it.isSample && it.kind == Kind.NOTIFICATION && NotifStore.showsAnything(it) &&
                visibility(it, lock) != Vis.HIDE
        }.sortedByDescending { it.sbn.postTime }
    }

    /**
     * Whether a Media player is playing. Its session says so when it shares one; otherwise the
     * ongoing flag does, which players drop when paused.
     */
    internal fun playing(context: Context, e: Entry): Boolean {
        val state = MediaDismiss.mediaToken(e.n)?.let { token ->
            runCatching { android.media.session.MediaController(context.applicationContext, token).playbackState?.state }.getOrNull()
        }
        return when (state) {
            null -> e.n.flags and Notification.FLAG_ONGOING_EVENT != 0
            android.media.session.PlaybackState.STATE_PLAYING,
            android.media.session.PlaybackState.STATE_BUFFERING,
            android.media.session.PlaybackState.STATE_CONNECTING -> true
            else -> false
        }
    }

    /**
     * Never cover a ringing call or an alarm/call screen that just launched full-screen. A call
     * in progress doesn't count: the view shows it as a card, and the call screen is a tap away.
     * Taking the phone from the ear turns the screen on without a screen-on broadcast, so the view
     * never comes up mid-call on its own.
     */
    private fun busy(context: Context): Boolean {
        if (context.getSystemService(AudioManager::class.java).mode == AudioManager.MODE_RINGTONE) return true

        val now = System.currentTimeMillis()
        // An Excluded app's call or alarm still rings on screen; Chronotif mustn't cover it (ADR 0032).
        return NotifStore.visible(includeExcluded = true).any {
            it.n.fullScreenIntent != null && now - it.sbn.postTime < 60_000 &&
                (it.n.category == Notification.CATEGORY_CALL || it.n.category == Notification.CATEGORY_ALARM)
        }
    }

    // Hidden-but-readable secure settings. If a ROM blocks reading them, the view still comes up
    // and private content is hidden.
    private fun systemShowsNotifications(context: Context) =
        secureInt(context, "lock_screen_show_notifications", default = 1, unreadable = 1) != 0

    private fun systemAllowsPrivate(context: Context) =
        secureInt(context, "lock_screen_allow_private_notifications", default = 1, unreadable = 0) != 0

    private fun secureInt(context: Context, name: String, default: Int, unreadable: Int) = try {
        Settings.Secure.getInt(context.contentResolver, name, default)
    } catch (_: Exception) {
        unreadable
    }
}

/**
 * Lock-screen viewing counts as a check only once the user actually unlocks after seeing
 * it (like iOS moving lock-screen notifications into Notification Center on unlock).
 */
object LockSession {
    private var seenUpTo = 0L

    fun seen(upTo: Long) {
        if (BuildConfig.DEBUG) android.util.Log.d("Chronotif", "lock seen upTo=$upTo")
        seenUpTo = maxOf(seenUpTo, upTo)
    }

    fun unlocked() {
        if (BuildConfig.DEBUG) android.util.Log.d("Chronotif", "unlocked seenUpTo=$seenUpTo")
        if (seenUpTo > 0) Prefs.markChecked(seenUpTo)
        seenUpTo = 0
    }

    fun reset() {
        if (BuildConfig.DEBUG) android.util.Log.d("Chronotif", "lock session reset")
        seenUpTo = 0
    }
}
