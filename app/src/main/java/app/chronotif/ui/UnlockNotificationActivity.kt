// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.app.Activity
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import app.chronotif.BuildConfig
import app.chronotif.CardSource
import app.chronotif.Entry
import app.chronotif.LockPolicy
import app.chronotif.Prefs
import app.chronotif.R
import app.chronotif.StatusBarSwipe

/** Native authentication for one explicitly tapped notification, not an action or a reply. */
class UnlockNotificationActivity : Activity() {
    private data class Request(val key: String, val pkg: String, val intent: PendingIntent?,
        val postTime: Long, val tappedAt: Long)
    private var request: Request? = null
    private var asked = false
    private var completed = false
    private var suppressingCards = false

    companion object {
        private const val MAX_AGE = 30_000L
        private var pending: Request? = null

        private fun eligible(e: Entry, pi: PendingIntent): Boolean =
            !e.isSample && e.sbn.user == android.os.Process.myUserHandle() &&
                pi.creatorUserHandle == e.sbn.user && pi.creatorPackage == e.pkg &&
                e.n.contentIntent == pi

        internal fun request(context: Context, e: Entry): Boolean {
            val live = CardSource.Real.get(e.key) ?: return false
            if (!BuildConfig.CUSTOM || !LockPolicy.allowsFloatingCards(context) ||
                live.isSample || live.sbn.user != android.os.Process.myUserHandle() ||
                live.pkg != e.pkg || live.sbn.postTime != e.sbn.postTime ||
                LockPolicy.visibility(context, live) == LockPolicy.Vis.HIDE) return false
            val pi = live.n.contentIntent?.takeIf { eligible(live, it) }
            if (pi == null && context.packageManager.getLaunchIntentForPackage(live.pkg) == null) return false
            pending = Request(live.key, live.pkg, pi, live.sbn.postTime, SystemClock.elapsedRealtime())
            return try {
                context.startActivity(Intent(context, UnlockNotificationActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                true
            } catch (_: RuntimeException) {
                pending = null
                false
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val next = pending
        pending = null
        if (savedInstanceState != null || next == null || !BuildConfig.CUSTOM ||
            SystemClock.elapsedRealtime() - next.tappedAt > MAX_AGE) {
            finish()
            return
        }
        request = next
        // Keep the floating window out of the native authentication UI, including
        // if a new notification arrives while the bouncer is open.
        suppressingCards = true
        StatusBarSwipe.ownUiVisible(true)
        // No content, no replacement lock UI. Only Android's authentication prompt.
        setShowWhenLocked(true)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { abandon() }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || asked || isFinishing || request == null) return
        asked = true
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked && !km.isDeviceLocked) {
            finish() // Do not replay a stale locked tap.
            return
        }
        try {
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() { executeOnce() }
                override fun onDismissCancelled() { abandon() }
                override fun onDismissError() { abandon() }
            })
        } catch (_: RuntimeException) { abandon() }
    }

    // Release as soon as the finishing activity is no longer visible; Android
    // may delay destruction. Keep suppression during normal authentication.
    override fun onStop() {
        super.onStop()
        if (isFinishing) releaseCardSuppression()
    }

    private fun releaseCardSuppression() {
        if (suppressingCards) {
            suppressingCards = false
            StatusBarSwipe.ownUiVisible(false)
        }
        StatusBarSwipe.unlockHandoffFinished()
    }

    private fun abandon() {
        completed = true
        request = null
        finish()
    }

    private fun executeOnce() {
        if (completed || isFinishing || isDestroyed) return
        completed = true
        val r = request
        request = null
        val km = getSystemService(KeyguardManager::class.java)
        if (r == null || km.isKeyguardLocked || km.isDeviceLocked ||
            !getSystemService(PowerManager::class.java).isInteractive ||
            !Prefs.enabled || !Prefs.floatingLockCards ||
            SystemClock.elapsedRealtime() - r.tappedAt > MAX_AGE) {
            finish()
            return
        }
        val live = CardSource.Real.get(r.key)
        if (!CardSource.Real.connected || live == null || live.pkg != r.pkg ||
            live.sbn.postTime != r.postTime || live.isSample ||
            live.sbn.user != android.os.Process.myUserHandle()) {
            Toast.makeText(this, R.string.notification_action_changed, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        // Prefer the original, still-current notification action. If it is
        // absent, changed or fails, open only the same app's public launcher
        // AFTER the successful native keyguard dismissal and live recheck.
        val original = r.intent?.takeIf { eligible(live, it) }
        val opened = original != null &&
            runCatching { CardSource.Real.open(this, live) }.getOrDefault(false)
        val launched = opened || runCatching {
            val launch = packageManager.getLaunchIntentForPackage(r.pkg) ?: return@runCatching false
            startActivity(launch)
            true
        }.getOrDefault(false)
        if (!launched) Toast.makeText(this, R.string.notification_action_failed, Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onDestroy() {
        // A cancelled/backed-out/expired request must not replay.
        completed = true
        request = null
        super.onDestroy()
        releaseCardSuppression()
    }
}
