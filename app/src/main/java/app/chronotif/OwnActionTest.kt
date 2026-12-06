// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * A deliberately public, app-owned test. Never invokes an external app's PendingIntent,
 * changes lock settings, or handles actual messages. The receiver only records a local result.
 */
internal object OwnActionTest {
    private const val CHANNEL = "own_action_test"
    private const val ID = 810026
    private const val TEST = "app.chronotif.OWN_ACTION_TEST"
    private var token: PendingIntent? = null
    private var result = R.string.own_action_test_idle

    fun summary(context: Context): String =
        context.getString(R.string.own_action_test_summary, context.getString(result))

    fun clear(context: Context) {
        token?.cancel()
        token = null
        context.getSystemService(NotificationManager::class.java).cancel(ID)
        result = R.string.own_action_test_idle
    }

    fun create(context: Context): Boolean {
        if (!BuildConfig.CUSTOM || Build.VERSION.SDK_INT < 31) return false
        val km = context.getSystemService(KeyguardManager::class.java)
        if (km.isKeyguardLocked || km.isDeviceLocked) return false
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return false
        clear(context)
        nm.createNotificationChannel(NotificationChannel(CHANNEL,
            context.getString(R.string.own_action_test_channel), NotificationManager.IMPORTANCE_LOW))
        if (nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        val pi = PendingIntent.getBroadcast(context, ID,
            Intent(context, OwnActionTestReceiver::class.java).setAction(TEST),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_CANCEL_CURRENT)
        token = pi
        val action = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(context, android.R.drawable.ic_dialog_info),
            context.getString(R.string.own_action_test_button), pi)
            .setAuthenticationRequired(false).build()
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(context.getString(R.string.own_action_test_notification))
            .setContentText(context.getString(R.string.own_action_test_body))
            .setStyle(Notification.BigTextStyle().bigText(context.getString(R.string.own_action_test_body)))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action).build()
        return try {
            nm.notify(ID, notification)
            result = R.string.own_action_test_waiting
            true
        } catch (_: SecurityException) {
            clear(context)
            false
        }
    }

    /** Only our own active, exact, one-shot token is eligible for this isolated test. */
    fun tryOwnTest(context: Context, e: Entry, a: Notification.Action): Boolean {
        if (Build.VERSION.SDK_INT < 31 || !BuildConfig.CUSTOM || e.isSample ||
            e.pkg != context.packageName || e.sbn.id != ID ||
            e.sbn.user != android.os.Process.myUserHandle() ||
            !LockPolicy.allowsFloatingCards(context) ||
            LockPolicy.visibility(context, e) != LockPolicy.Vis.SHOW) return false
        val pi = token ?: return false
        if (a.actionIntent != pi || a.isAuthenticationRequired ||
            !a.remoteInputs.isNullOrEmpty() || !pi.isBroadcast ||
            pi.creatorPackage != context.packageName || pi.creatorUserHandle != e.sbn.user) return false
        result = R.string.own_action_test_requested
        try {
            pi.send()
        } catch (_: PendingIntent.CanceledException) {
            result = R.string.own_action_test_failed
        } catch (_: SecurityException) {
            result = R.string.own_action_test_failed
        }
        return true
    }

    fun received(context: Context, intent: Intent) {
        if (!BuildConfig.CUSTOM || intent.action != TEST || token == null) return
        val km = context.getSystemService(KeyguardManager::class.java)
        result = if (km.isKeyguardLocked || km.isDeviceLocked)
            R.string.own_action_test_received_locked else R.string.own_action_test_received_unlocked
        token = null
        context.getSystemService(NotificationManager::class.java).cancel(ID)
    }
}

class OwnActionTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        OwnActionTest.received(context, intent)
    }
}
