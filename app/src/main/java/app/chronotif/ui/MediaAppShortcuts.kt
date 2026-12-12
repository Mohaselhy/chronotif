// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import app.chronotif.Entry
import app.chronotif.LockPolicy
import app.chronotif.Prefs
import app.chronotif.core.Level

/** Explicit app-opening shortcuts. No playback automation, activity spoofing or lock bypass.
 * Keep only an in-memory package name of a visible, same-profile media session. */
internal object MediaAppShortcuts {
    const val MORPHE = "app.morphe.android.youtube"
    private var lastPackage: String? = null

    fun isPlayer(pkg: String): Boolean =
        pkg != MORPHE && pkg != "com.google.android.youtube" &&
            pkg != RecorderPillView.PACKAGE && pkg != "app.chronotif.custom"

    fun canOpen(context: Context, pkg: String): Boolean =
        Prefs.appLevel("$pkg|${android.os.Process.myUserHandle().hashCode()}").level != Level.EXCLUDED &&
            runCatching { context.packageManager.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)

    fun remember(context: Context, e: Entry) {
        if (isPlayer(e.pkg) && e.sbn.user == android.os.Process.myUserHandle() &&
            LockPolicy.visibility(context, e) == LockPolicy.Vis.SHOW && canOpen(context, e.pkg))
            lastPackage = e.pkg
    }

    fun lastPlayer(context: Context): String? =
        if (LockPolicy.hidesContent(context)) null else lastPackage?.takeIf { canOpen(context, it) }

    fun available(context: Context): Boolean = canOpen(context, MORPHE) || lastPlayer(context) != null

    fun openYouTube(context: Context) {
        if (canOpen(context, MORPHE)) OpenRecorderActivity.requestApp(context, MORPHE)
        else Toast.makeText(context, "Morphe YouTube not available", Toast.LENGTH_SHORT).show()
    }

    fun openLastPlayer(context: Context) {
        val pkg = lastPlayer(context)
        if (pkg != null) OpenRecorderActivity.requestApp(context, pkg)
        else Toast.makeText(context, "No recent music or video app", Toast.LENGTH_SHORT).show()
    }

    fun button(context: Context, label: String, youtube: Boolean, action: () -> Unit): TextView =
        Ui.text(context, 16f, if (youtube) 0xFFFF6666.toInt() else Color.WHITE, lines = 1).apply {
            text = if (youtube) "▣" else "▶"
            gravity = Gravity.CENTER
            contentDescription = label
            setOnClickListener { action() }
        }
}
