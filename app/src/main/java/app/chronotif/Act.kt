// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle

/**
 * Performs notification interactions on behalf of the user. A made-up notification ([Entry.isSample])
 * is never acted on: its source handles what the user does with it, and this is the backstop.
 */
object Act {

    /** Opens the notification. Returns true if there was something to open. */
    fun open(context: Context, e: Entry): Boolean {
        if (e.isSample) return false
        val pi = e.n.contentIntent ?: return false
        val sent = send(context, pi)
        if (sent && e.n.flags and Notification.FLAG_AUTO_CANCEL != 0) dismiss(e)
        return sent
    }

    fun dismiss(e: Entry) {
        if (e.clearable && !e.isSample) ListenerService.instance?.cancelNotification(e.key)
    }

    fun dismissAll(entries: List<Entry>) {
        val keys = entries.filter { it.clearable && !it.isSample }.map { it.key }
        if (keys.isNotEmpty()) ListenerService.instance?.cancelNotifications(keys.toTypedArray())
    }

    /** Hides [e] until [until], when Android posts it again and it counts as New (ADR 0010). */
    fun snooze(e: Entry, until: Long) {
        val service = ListenerService.instance ?: return
        if (!e.clearable || e.isSample) return
        Prefs.snoozed(e.key, until)
        service.snoozeNotification(e.key, (until - System.currentTimeMillis()).coerceAtLeast(60_000L))
    }

    /** What running a button did. */
    enum class Sent {
        /** Nothing: no intent, or the app had cancelled it. */
        FAILED,
        /** Delivered to the app, which does its work in the background. */
        SENT,
        /** Delivered, and expected to bring up an activity (the panel should close). */
        OPENS,
    }

    fun action(context: Context, a: Notification.Action): Sent {
        val pi = a.actionIntent ?: return Sent.FAILED
        if (!send(context, pi)) return Sent.FAILED
        return if (launchesActivity(pi)) Sent.OPENS else Sent.SENT
    }

    fun reply(context: Context, a: Notification.Action, text: CharSequence): Boolean {
        val inputs = a.remoteInputs ?: return false
        val pi = a.actionIntent ?: return false
        val results = Bundle()
        for (input in inputs) if (input.allowFreeFormInput) results.putCharSequence(input.resultKey, text)
        val fill = Intent()
        RemoteInput.addResultsToIntent(inputs, fill, results)
        RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
        return send(context, pi, fill)
    }

    /**
     * Whether [a] has to wait for an unlock on the lock screen: when the app asks for that, or
     * when it brings up an activity, which Android can't show over the keyguard. A reply or a
     * button that works in the background runs right away (ADR 0013).
     */
    fun needsUnlock(a: Notification.Action): Boolean {
        if (Build.VERSION.SDK_INT < 31) return replyInput(a) == null
        if (a.isAuthenticationRequired) return true
        val pi = a.actionIntent ?: return false
        return replyInput(a) == null && pi.isActivity
    }

    /**
     * Conservative policy for a floating notification action. A false authentication
     * flag is not a grant to bypass SystemUI's authentication decision on secure locks.
     * Keep existing media controls and a narrow set of user-tapped, app-authored
     * notification actions; unknown actions remain system-only on a secure lock.
     * Do not add privileges, cross profiles, or send authentication-required actions.
     */
    fun canRunFloatingAction(context: Context, e: Entry, a: Notification.Action): Boolean =
        floatingActionBlockReason(context, e, a) == null

    /** Read-only explanation of the existing policy. No action is sent during diagnosis.
     * Return only a localized category, never notification content, identifiers or intent data.
     */
    fun floatingActionBlockReason(context: Context, e: Entry, a: Notification.Action): Int? {
        if (Build.VERSION.SDK_INT < 31 || e.isSample ||
            !LockPolicy.allowsFloatingCards(context) ||
            LockPolicy.visibility(context, e) != LockPolicy.Vis.SHOW)
            return R.string.action_diag_unavailable
        val pi = a.actionIntent
        val km = context.getSystemService(android.app.KeyguardManager::class.java)
        val reason = app.chronotif.core.FloatingActionPolicy.block(
            sameProfile = e.sbn.user == android.os.Process.myUserHandle(),
            requiresAuthentication = a.isAuthenticationRequired,
            hasRemoteInput = !a.remoteInputs.isNullOrEmpty(),
            hasIntent = pi != null,
            sameCreator = pi != null && pi.creatorUserHandle == e.sbn.user && pi.creatorPackage == e.pkg,
            backgroundOnly = pi != null && !pi.isActivity &&
                (pi.isBroadcast || pi.isService || pi.isForegroundService),
            media = e.kind == app.chronotif.core.Kind.MEDIA,
            secure = km.isDeviceSecure,
            knownBenignAction = app.chronotif.core.FloatingActionPolicy.knownBenignAction(
                packageName = e.pkg,
                markAsRead = a.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ,
                title = a.title?.toString().orEmpty(),
                ongoing = e.n.flags and Notification.FLAG_ONGOING_EVENT != 0,
                service = pi != null && pi.isService,
            ),
        )
        return when (reason) {
            app.chronotif.core.FloatingActionPolicy.Block.PROFILE -> R.string.action_diag_profile
            app.chronotif.core.FloatingActionPolicy.Block.SYSTEM -> R.string.action_diag_system
            app.chronotif.core.FloatingActionPolicy.Block.UNAVAILABLE -> R.string.action_diag_unavailable
            app.chronotif.core.FloatingActionPolicy.Block.LOCAL_POLICY -> R.string.action_diag_local_policy
            null -> null
        }
    }

    /** Send the existing background action without lending activity-launch privileges. */
    fun floatingAction(context: Context, e: Entry, a: Notification.Action): Sent {
        if (!canRunFloatingAction(context, e, a)) return Sent.FAILED
        return try {
            a.actionIntent.send()
            ActionDiagnostic.record(R.string.action_diag_sent_unverified)
            Sent.SENT
        } catch (_: PendingIntent.CanceledException) {
            ActionDiagnostic.record(R.string.action_diag_send_failed)
            Sent.FAILED
        } catch (_: SecurityException) {
            ActionDiagnostic.record(R.string.action_diag_send_failed)
            Sent.FAILED
        }
    }

    fun replyInput(a: Notification.Action): RemoteInput? =
        a.remoteInputs?.firstOrNull { it.allowFreeFormInput }

    private fun launchesActivity(pi: PendingIntent) =
        if (Build.VERSION.SDK_INT >= 31) pi.isActivity else true

    /** We send while visible to the user, so lend the target our right to start activities. */
    @Suppress("DEPRECATION")
    private fun send(context: Context, pi: PendingIntent, fill: Intent? = null): Boolean {
        val options = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= 34) {
            options.setPendingIntentBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            )
        }
        return try {
            pi.send(context, 0, fill, null, null, null, options.toBundle())
            true
        } catch (_: PendingIntent.CanceledException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
