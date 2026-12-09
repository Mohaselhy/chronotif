// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.Notification
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.InputType
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.Toast
import app.chronotif.BuildConfig
import app.chronotif.CardSource
import app.chronotif.Entry
import app.chronotif.LockPolicy
import app.chronotif.Prefs
import app.chronotif.R
import app.chronotif.StatusBarSwipe
import app.chronotif.core.FloatingActionPolicy

/** An explicit reply composer. No message is sent while the device remains locked. */
class WhatsAppReplyActivity : Activity() {
    private data class Request(val key: String, val pkg: String, val postTime: Long,
        val index: Int, val action: Notification.Action, val started: Long)

    companion object {
        private const val MAX_AGE = 120_000L
        private var pending: Request? = null

        internal fun eligible(e: Entry, a: Notification.Action): Boolean {
            if (Build.VERSION.SDK_INT < 31 || e.isSample) return false
            val pi = a.actionIntent ?: return false
            return FloatingActionPolicy.whatsAppReplyCandidate(
                packageName = e.pkg,
                singleTextInput = a.remoteInputs?.singleOrNull()?.allowFreeFormInput == true,
                noDataOnlyInput = a.dataOnlyRemoteInputs.isNullOrEmpty(),
                mutable = !pi.isImmutable,
                background = !pi.isActivity && (pi.isBroadcast || pi.isService || pi.isForegroundService),
                sameProfile = e.sbn.user == android.os.Process.myUserHandle(),
                sameCreator = pi.creatorPackage == e.pkg && pi.creatorUserHandle == e.sbn.user,
            )
        }

        private fun matches(a: Notification.Action, b: Notification.Action): Boolean =
            Build.VERSION.SDK_INT >= 31 &&
                a.actionIntent != null && a.actionIntent == b.actionIntent &&
                a.title?.toString() == b.title?.toString() && a.semanticAction == b.semanticAction &&
                a.isAuthenticationRequired == b.isAuthenticationRequired &&
                a.remoteInputs?.singleOrNull()?.resultKey == b.remoteInputs?.singleOrNull()?.resultKey

        internal fun request(context: Context, entry: Entry, action: Notification.Action, index: Int): Boolean {
            if (!BuildConfig.CUSTOM || !eligible(entry, action) || !LockPolicy.allowsFloatingCards(context)) return false
            val e = CardSource.Real.get(entry.key) ?: return false
            val live = e.n.actions?.getOrNull(index) ?: return false
            if (entry.pkg != e.pkg || entry.sbn.postTime != e.sbn.postTime ||
                LockPolicy.visibility(context, e) != LockPolicy.Vis.SHOW ||
                !eligible(e, live) || !matches(action, live)) return false
            pending = Request(e.key, e.pkg, e.sbn.postTime, index, live, SystemClock.elapsedRealtime())
            return try {
                context.startActivity(Intent(context, WhatsAppReplyActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                true
            } catch (_: RuntimeException) {
                pending = null
                false
            }
        }
    }

    private var request: Request? = null
    private var dialog: AlertDialog? = null
    private var draft: String? = null
    private var asking = false
    private var done = false
    private var suppressing = false
    private val main = Handler(Looper.getMainLooper())

    private fun current(): Pair<Entry, Notification.Action>? {
        val r = request ?: return null
        if (SystemClock.elapsedRealtime() - r.started > MAX_AGE ||
            !Prefs.enabled || !Prefs.floatingLockCards || !CardSource.Real.connected ||
            !getSystemService(PowerManager::class.java).isInteractive) return null
        val e = CardSource.Real.get(r.key) ?: return null
        val a = e.n.actions?.getOrNull(r.index) ?: return null
        if (e.pkg != r.pkg || e.sbn.postTime != r.postTime ||
            LockPolicy.visibility(this, e) != LockPolicy.Vis.SHOW ||
            !eligible(e, a) || !matches(r.action, a)) return null
        return e to a
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        request = pending
        pending = null
        if (savedInstanceState != null || !BuildConfig.CUSTOM || !LockPolicy.allowsFloatingCards(this) ||
            current() == null) {
            finish()
            return
        }
        suppressing = true
        StatusBarSwipe.ownUiVisible(true)
        setShowWhenLocked(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        main.postDelayed({ abandon() }, MAX_AGE)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { abandon() }
        }
        val (entry, action) = current() ?: run { abandon(); return }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE
            hint = action.remoteInputs?.singleOrNull()?.label ?: getString(R.string.reply_hint)
            minLines = 2
            maxLines = 4
            isSaveEnabled = false
        }
        val recipient = entry.n.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val title = if (recipient.isBlank()) getString(R.string.reply_hint)
            else getString(R.string.reply_hint) + " · " + recipient
        val d = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setNegativeButton(android.R.string.cancel) { _, _ -> abandon() }
            .setPositiveButton(R.string.send, null)
            .setOnCancelListener { abandon() }
            .create()
        dialog = d
        // Configure the dialog before its first layout. A single IME request
        // avoids an initial center-position layout followed by two adjustments.
        d.window?.apply {
            addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setWindowAnimations(0)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        input.requestFocus()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val text = input.text?.toString()?.trim().orEmpty()
            if (text.isEmpty() || done || asking) return@setOnClickListener
            if (current() == null) { fail(); return@setOnClickListener }
            draft = text
            input.text?.clear()
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
            d.dismiss()
            dialog = null
            // Native authentication runs when the activity itself regains window focus.
            window.decorView.post { if (hasWindowFocus()) authenticate() }
        }

    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && draft != null && dialog == null) authenticate()
    }

    private fun authenticate() {
        if (asking || done || isFinishing || draft == null) return
        if (current() == null) { fail(); return }
        asking = true
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked && !km.isDeviceLocked) {
            sendOnce()
            return
        }
        try {
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() { sendOnce() }
                override fun onDismissCancelled() { abandon() }
                override fun onDismissError() { abandon() }
            })
        } catch (_: RuntimeException) { abandon() }
    }

    private fun sendOnce() {
        if (done || isFinishing || isDestroyed) return
        val km = getSystemService(KeyguardManager::class.java)
        val text = draft
        val live = current()
        if (km.isKeyguardLocked || km.isDeviceLocked || text.isNullOrBlank() || live == null) {
            fail()
            return
        }
        done = true
        draft = null
        val (entry, action) = live
        val sent = runCatching { CardSource.Real.reply(this, entry, action, text) }.getOrDefault(false)
        if (!sent) Toast.makeText(this, R.string.notification_action_failed, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun fail() {
        if (!done && !isFinishing)
            Toast.makeText(this, R.string.notification_action_changed, Toast.LENGTH_LONG).show()
        abandon()
    }

    private fun abandon() {
        done = true
        draft = null
        request = null
        dialog?.dismiss()
        dialog = null
        finish()
    }

    override fun onStop() {
        super.onStop()
        if (!asking && !isFinishing) abandon()
        if (isFinishing) releaseSuppression()
    }

    private fun releaseSuppression() {
        if (!suppressing) return
        suppressing = false
        StatusBarSwipe.ownUiVisible(false)
        StatusBarSwipe.unlockHandoffFinished()
    }

    override fun onDestroy() {
        done = true
        draft = null
        request = null
        main.removeCallbacksAndMessages(null)
        dialog?.dismiss()
        dialog = null
        super.onDestroy()
        releaseSuppression()
    }
}
