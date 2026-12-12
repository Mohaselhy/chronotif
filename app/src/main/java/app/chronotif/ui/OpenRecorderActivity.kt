// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import app.chronotif.LockPolicy
import app.chronotif.Prefs
import app.chronotif.StatusBarSwipe

/** Explicit shortcut to the official recorder UI. No microphone permission or automatic capture. */
class OpenRecorderActivity : Activity() {
    private var tappedAt = 0L
    private var asked = false
    private var completed = false
    private var suppressing = false

    companion object {
        private var pendingAt = 0L
        internal fun request(context: Context) {
            if (!LockPolicy.allowsFloatingCards(context) || !RecorderPillView.shortcutAvailable(context)) return
            pendingAt = SystemClock.elapsedRealtime()
            try {
                context.startActivity(Intent(context, OpenRecorderActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            } catch (_: RuntimeException) { pendingAt = 0L }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tappedAt = pendingAt
        pendingAt = 0L
        if (savedInstanceState != null || tappedAt == 0L ||
            SystemClock.elapsedRealtime() - tappedAt > 30000L) { finish(); return }
        suppressing = true
        StatusBarSwipe.ownUiVisible(true)
        setShowWhenLocked(true)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || asked || isFinishing) return
        asked = true
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked && !km.isDeviceLocked) { openRecorder(); return }
        try {
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() { openRecorder() }
                override fun onDismissCancelled() { finish() }
                override fun onDismissError() { finish() }
            })
        } catch (_: RuntimeException) { finish() }
    }

    private fun openRecorder() {
        if (completed || isFinishing || isDestroyed) return
        completed = true
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isDeviceLocked && !km.isKeyguardLocked && Prefs.enabled && Prefs.floatingLockCards &&
            RecorderPillView.shortcutAvailable(this) && getSystemService(PowerManager::class.java).isInteractive &&
            SystemClock.elapsedRealtime() - tappedAt <= 30000L) {
            runCatching {
                if (!launchRecordingShortcut()) {
                    // Public Android recording activity, restricted to the chosen recorder.
                    // This may open a recording interface rather than begin capture.
                    val record = Intent("android.provider.MediaStore.RECORD_SOUND")
                        .setPackage(RecorderPillView.PACKAGE)
                    if (record.resolveActivity(packageManager) != null) startActivity(record)
                    else packageManager.getLaunchIntentForPackage(RecorderPillView.PACKAGE)?.let { startActivity(it) }
                }
            }
        }
        finish()
    }

    private fun launchRecordingShortcut(): Boolean = runCatching {
        val apps = getSystemService(android.content.pm.LauncherApps::class.java)
        // Only use the public shortcut API if Android already authorizes this app.
        // Never request launcher role, elevate permissions or invoke private components.
        if (!apps.hasShortcutHostPermission()) return@runCatching false
        val user = android.os.Process.myUserHandle()
        val query = android.content.pm.LauncherApps.ShortcutQuery()
            .setPackage(RecorderPillView.PACKAGE)
            .setQueryFlags(android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
        val start = apps.getShortcuts(query, user).orEmpty().firstOrNull { shortcut ->
            shortcut.isEnabled && listOf(shortcut.shortLabel, shortcut.longLabel).any { label ->
                label?.toString()?.trim()?.lowercase(java.util.Locale.ROOT) in
                    setOf("start recording", "record", "بدء التسجيل", "تسجيل")
            }
        } ?: return@runCatching false
        apps.startShortcut(start, null, null)
        true
    }.getOrDefault(false)

    private fun releaseSuppression() {
        if (suppressing) {
            suppressing = false
            StatusBarSwipe.ownUiVisible(false)
            StatusBarSwipe.unlockHandoffFinished()
        }
    }

    override fun onStop() {
        super.onStop()
        if (isFinishing) releaseSuppression()
    }

    override fun onDestroy() {
        completed = true
        super.onDestroy()
        releaseSuppression()
    }
}
