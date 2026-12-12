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
    private var targetPackage: String? = null
    private var asked = false
    private var completed = false
    private var suppressing = false

    companion object {
        private var pendingAt = 0L
        private var pendingPackage: String? = null
        internal fun request(context: Context) {
            if (!RecorderPillView.shortcutAvailable(context)) return
            requestApp(context, RecorderPillView.PACKAGE)
        }

        internal fun requestApp(context: Context, pkg: String) {
            if (!LockPolicy.allowsFloatingCards(context) ||
                !MediaAppShortcuts.canOpen(context, pkg)) return
            pendingPackage = pkg
            pendingAt = SystemClock.elapsedRealtime()
            try {
                context.startActivity(Intent(context, OpenRecorderActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            } catch (_: RuntimeException) {
                pendingAt = 0L
                pendingPackage = null
                android.widget.Toast.makeText(context, "Unable to open app shortcut", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tappedAt = pendingAt
        targetPackage = pendingPackage
        pendingAt = 0L
        pendingPackage = null
        if (savedInstanceState != null || targetPackage == null || tappedAt == 0L ||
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
                override fun onDismissError() { fail(); finish() }
            })
        } catch (_: RuntimeException) { fail(); finish() }
    }

    private fun openRecorder() {
        if (completed || isFinishing || isDestroyed) return
        completed = true
        val km = getSystemService(KeyguardManager::class.java)
        val pkg = targetPackage
        if (pkg != null && !km.isDeviceLocked && !km.isKeyguardLocked && Prefs.enabled && Prefs.floatingLockCards &&
            MediaAppShortcuts.canOpen(this, pkg) && getSystemService(PowerManager::class.java).isInteractive &&
            SystemClock.elapsedRealtime() - tappedAt <= 30000L) {
            var launched = false
            if (pkg == RecorderPillView.PACKAGE && RecorderPillView.shortcutAvailable(this)) {
                launched = launchRecordingShortcut()
                if (!launched) {
                    // A rejected RECORD_SOUND activity must not prevent the ordinary launch fallback.
                    launched = runCatching {
                        val record = Intent("android.provider.MediaStore.RECORD_SOUND").setPackage(pkg)
                        if (record.resolveActivity(packageManager) == null) false else {
                            startActivity(record)
                            true
                        }
                    }.getOrDefault(false)
                }
            }
            if (!launched) launched = runCatching {
                val app = packageManager.getLaunchIntentForPackage(pkg) ?: return@runCatching false
                startActivity(app)
                true
            }.getOrDefault(false)
            if (!launched) fail()
        } else fail()
        finish()
    }

    private fun fail() {
        android.widget.Toast.makeText(this, "App shortcut unavailable", android.widget.Toast.LENGTH_SHORT).show()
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
