// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import app.chronotif.AppShortcuts

/**
 * The Open panel entry (ADR 0028): an exported activity with no window of its own, so gesture
 * apps (GMD Gestures, One Hand Control) and launchers can open the panel the way the Quick
 * Settings tile does. It opens the panel, or closes it if it's open. While locked it asks to
 * unlock first, like the tile, since the panel shows what the lock screen may hide.
 */
class OpenPanelActivity : Activity() {

    companion object {
        const val ACTION = "app.chronotif.action.OPEN_PANEL"

        fun intent(context: Context): Intent =
            Intent(context, OpenPanelActivity::class.java)
                .setAction(ACTION)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (app.chronotif.BuildConfig.CUSTOM) { finishQuietly(); return }
        AppShortcuts.reportUsed(this, AppShortcuts.PANEL)
        val app = applicationContext
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked && !km.isDeviceLocked) {
            // Finished first, so its (empty) window is on its way out when the panel's takes focus.
            finishQuietly()
            val focus = intent?.getStringExtra(PanelActivity.EXTRA_FOCUS_KEY)
            if (focus != null) Panel.open(app, focus) else Panel.toggle(app)
            return
        }
        // Asking to unlock needs a window over the lock screen; the ask waits for it to have focus.
        setShowWhenLocked(true)
    }

    private var asked = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || asked || isFinishing) return
        asked = true
        // Asked any earlier, HyperOS cancels it as this window covers the lock screen.
        getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                finishQuietly()
                val km = getSystemService(KeyguardManager::class.java)
                if (!km.isKeyguardLocked && !km.isDeviceLocked) {
                    Panel.open(applicationContext, intent?.getStringExtra(PanelActivity.EXTRA_FOCUS_KEY))
                }
            }

            override fun onDismissCancelled() {
                Log.i("OpenPanel", "Unlock cancelled")
                finishQuietly()
            }

            override fun onDismissError() {
                Log.w("OpenPanel", "Couldn't ask to unlock")
                finishQuietly()
            }
        })
    }

    @Suppress("DEPRECATION")
    private fun finishQuietly() {
        finish()
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            overridePendingTransition(0, 0)
        }
    }
}
