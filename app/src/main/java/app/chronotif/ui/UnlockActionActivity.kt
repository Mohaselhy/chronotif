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
import app.chronotif.BuildConfig
import app.chronotif.CardSource
import app.chronotif.Entry
import app.chronotif.LockPolicy
import app.chronotif.R

/** No notification panel or replacement lock UI. Native authentication for one explicit tap. */
class UnlockActionActivity : Activity() {
    private data class Request(val key: String, val action: Notification.Action, val whenTapped: Long)
    private var request: Request? = null
    private var asked = false
    private var completed = false

    companion object {
        // Main-thread only. Never persist a command across a restart or recreation.
        private var pending: Request? = null
        private const val MAX_AGE = 30_000L

        // Only the originating profile and application may supply this destructive action.
        private fun eligibleDelete(entry: Entry, action: Notification.Action): Boolean {
            val pi = action.actionIntent ?: return false
            return android.os.Build.VERSION.SDK_INT >= 31 &&
                !entry.isSample && entry.sbn.user == android.os.Process.myUserHandle() &&
                pi.creatorUserHandle == entry.sbn.user && pi.creatorPackage == entry.pkg &&
                action.remoteInputs.isNullOrEmpty() && action.dataOnlyRemoteInputs.isNullOrEmpty() &&
                (action.semanticAction == Notification.Action.SEMANTIC_ACTION_DELETE ||
                    action.title?.toString()?.trim()?.let { it.equals("Delete", ignoreCase = true) || it == "حذف" } == true)
        }

        internal fun request(context: Context, entry: Entry, action: Notification.Action): Boolean {
            if (!BuildConfig.CUSTOM || entry.isSample || !LockPolicy.allowsFloatingCards(context) ||
                LockPolicy.visibility(context, entry) != LockPolicy.Vis.SHOW ||
                !eligibleDelete(entry, action)) return false
            pending = Request(entry.key, action, SystemClock.elapsedRealtime())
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
        // Only this transient authentication activity is visible to the system bouncer.
        // It draws no custom fingerprint, notification content, or unlock UI.
        setShowWhenLocked(true)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || asked || isFinishing || request == null) return
        asked = true
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked && !km.isDeviceLocked) {
            finish() // The locked tap must not replay later if no authentication occurred here.
            return
        }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { executeOnce() }
            override fun onDismissCancelled() { finish() }
            override fun onDismissError() { finish() }
        })
    }

    private fun executeOnce() {
        if (completed || isFinishing || isDestroyed) return
        completed = true
        val r = request
        request = null
        val km = getSystemService(KeyguardManager::class.java)
        if (r == null || km.isKeyguardLocked || km.isDeviceLocked ||
            !getSystemService(PowerManager::class.java).isInteractive ||
            SystemClock.elapsedRealtime() - r.whenTapped > MAX_AGE) {
            finish()
            return
        }
        val e = CardSource.Real.get(r.key)
        val live = e?.let { entry -> entry.n.actions?.firstOrNull {
            it.actionIntent == r.action.actionIntent && it.title?.toString() == r.action.title?.toString() &&
                it.semanticAction == r.action.semanticAction && eligibleDelete(entry, it)
        } }
        val reason = when {
            !CardSource.Real.connected -> R.string.notification_action_listener_missing
            e == null -> R.string.notification_action_gone
            e.isSample || e.sbn.user != android.os.Process.myUserHandle() -> R.string.notification_action_user_mismatch
            live == null || !eligibleDelete(e, live) -> R.string.notification_action_changed
            else -> null
        }
        if (reason == null && e != null && live != null) {
            CardSource.Real.action(this, e, live)
        } else if (reason != null) {
            Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
        }
        finish()
    }

    override fun onDestroy() {
        request = null
        super.onDestroy()
    }
}
