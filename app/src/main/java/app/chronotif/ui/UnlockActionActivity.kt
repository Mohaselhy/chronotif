// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import app.chronotif.Act
import app.chronotif.core.FloatingActionPolicy
import app.chronotif.BuildConfig
import app.chronotif.CardSource
import app.chronotif.Entry
import app.chronotif.LockPolicy
import app.chronotif.Prefs
import app.chronotif.R
import app.chronotif.StatusBarSwipe

/** Native authentication for one explicit action tap; never an alternate lock UI. */
class UnlockActionActivity : Activity() {
    private data class Request(val key: String, val pkg: String, val postTime: Long,
        val index: Int, val action: Notification.Action, val whenTapped: Long)
    private var request: Request? = null
    private var asked = false
    private var completed = false
    private var suppressingCards = false

    companion object {
        // Main-thread only. Never persist a command across a restart or recreation.
        private var pending: Request? = null
        private const val MAX_AGE = 30_000L

        // Authorization comes from native unlock, not the title of a button.
        // Only original same-profile, same-application intents without input may replay.
        internal fun eligibleAction(entry: Entry, action: Notification.Action): Boolean {
            val pi = action.actionIntent ?: return false
            return android.os.Build.VERSION.SDK_INT >= 31 &&
                !entry.isSample && entry.sbn.user == android.os.Process.myUserHandle() &&
                pi.creatorUserHandle == entry.sbn.user && pi.creatorPackage == entry.pkg &&
                action.remoteInputs.isNullOrEmpty() && action.dataOnlyRemoteInputs.isNullOrEmpty()
        }

        internal fun shouldRequestUnlock(entry: Entry, action: Notification.Action): Boolean =
            FloatingActionPolicy.useNativeUnlock(
                Act.needsUnlock(action),
                eligibleAction(entry, action),
                FloatingActionPolicy.gmailReadHandoff(
                    entry.pkg, action.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ,
                    action.title?.toString().orEmpty(),
                ) || FloatingActionPolicy.runningCloseHandoff(
                    entry.kind == app.chronotif.core.Kind.RUNNING,
                    action.title?.toString().orEmpty(),
                ) || FloatingActionPolicy.installerXCompletionHandoff(
                    entry.pkg, action.title?.toString().orEmpty(),
                ) || FloatingActionPolicy.softwareUpdateReminder(
                    entry.pkg, action.title?.toString().orEmpty(),
                ) || FloatingActionPolicy.samsungHealthReminderHandoff(
                    entry.pkg, action.title?.toString().orEmpty(),
                ) || (RecorderPillView.eligible(entry) &&
                    RecorderPillView.recorderAction(action.title?.toString().orEmpty())),
            )

        private fun matches(a: Notification.Action, b: Notification.Action): Boolean =
            a.actionIntent != null && a.actionIntent == b.actionIntent &&
                a.title?.toString() == b.title?.toString() && a.semanticAction == b.semanticAction

        internal fun request(context: Context, entry: Entry, action: Notification.Action, index: Int): Boolean {
            val current = CardSource.Real.get(entry.key) ?: return false
            val live = current.n.actions?.getOrNull(index) ?: return false
            if (!BuildConfig.CUSTOM || !LockPolicy.allowsFloatingCards(context) ||
                current.pkg != entry.pkg || current.sbn.postTime != entry.sbn.postTime ||
                LockPolicy.visibility(context, current) != LockPolicy.Vis.SHOW ||
                !matches(action, live) || !shouldRequestUnlock(current, live)) return false
            pending = Request(current.key, current.pkg, current.sbn.postTime, index, live,
                SystemClock.elapsedRealtime())
            return try {
                context.startActivity(Intent(context, UnlockActionActivity::class.java)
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
            SystemClock.elapsedRealtime() - next.whenTapped > MAX_AGE) {
            finish()
            return
        }
        request = next
        // Keep the floating window out of the native authentication UI, including
        // if a new notification arrives while the bouncer is open.
        suppressingCards = true
        StatusBarSwipe.ownUiVisible(true)
        // Empty transient activity; Android owns authentication.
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
            // A fingerprint or another native unlock can finish before this activity
            // gains focus. The explicit tap is still subject to every live request,
            // expiry, visibility, profile and lock-state check in executeOnce().
            executeOnce()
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
            SystemClock.elapsedRealtime() - r.whenTapped > MAX_AGE) {
            finish()
            return
        }
        val e = CardSource.Real.get(r.key)
        val live = e?.n?.actions?.getOrNull(r.index)
        val reason = when {
            !CardSource.Real.connected -> R.string.notification_action_listener_missing
            e == null -> R.string.notification_action_gone
            e.isSample || e.sbn.user != android.os.Process.myUserHandle() -> R.string.notification_action_user_mismatch
            e.pkg != r.pkg || e.sbn.postTime != r.postTime ||
                LockPolicy.visibility(this, e) != LockPolicy.Vis.SHOW ||
                live == null || !matches(r.action, live) || !eligibleAction(e, live) ->
                R.string.notification_action_changed
            else -> null
        }
        if (reason == null && e != null && live != null) {
            // The existing sender revalidates again; never fabricate a reply,
            // dismiss a notification in place of its action, or auto-confirm a dialog.
            try {
                CardSource.Real.action(this, e, live)
            } catch (_: RuntimeException) {
                Toast.makeText(this, R.string.notification_action_failed, Toast.LENGTH_LONG).show()
            }
        } else if (reason != null) {
            Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
        }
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
