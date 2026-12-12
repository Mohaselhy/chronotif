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

/** Explicitly tapped media card app opening, after native authentication. */
class OpenMediaAppActivity : Activity() {
    private var tappedAt = 0L
    private var targetPackage: String? = null
    private var asked = false
    private var completed = false
    private var suppressing = false

    companion object {
        private var pendingAt = 0L
        private var pendingPackage: String? = null
         internal fun requestApp(context: Context, pkg: String) {
            if (!LockPolicy.allowsFloatingCards(context) ||
                !MediaAppShortcuts.canOpen(context, pkg)) return
            pendingPackage = pkg
            pendingAt = SystemClock.elapsedRealtime()
            try {
                context.startActivity(Intent(context, OpenMediaAppActivity::class.java)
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
        if (!km.isKeyguardLocked && !km.isDeviceLocked) { openMediaApp(); return }
        try {
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() { openMediaApp() }
                override fun onDismissCancelled() { finish() }
                override fun onDismissError() { fail(); finish() }
            })
        } catch (_: RuntimeException) { fail(); finish() }
    }

    private fun openMediaApp() {
        if (completed || isFinishing || isDestroyed) return
        completed = true
        val km = getSystemService(KeyguardManager::class.java)
        val pkg = targetPackage
        if (pkg != null && !km.isDeviceLocked && !km.isKeyguardLocked && Prefs.enabled && Prefs.floatingLockCards &&
            MediaAppShortcuts.canOpen(this, pkg) && getSystemService(PowerManager::class.java).isInteractive &&
            SystemClock.elapsedRealtime() - tappedAt <= 30000L) {
            val launched = runCatching {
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
