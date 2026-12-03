// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.content.Context

/**
 * The installed version name and code, read from the package. BuildConfig leaves them out on
 * purpose (app/build.gradle.kts): with them in compiled code, every nightly number rebuilds the
 * app from scratch instead of reusing the main build's cached classes.
 */
object AppVersion {
    private lateinit var app: Context

    /** Called by Prefs.init. Stores the context only; the package is read the first time a version is asked for. */
    fun init(context: Context) {
        app = context.applicationContext
    }

    // One package lookup per process, on first use, so app start doesn't pay for it.
    private val info by lazy { app.packageManager.getPackageInfo(app.packageName, 0) }

    /** e.g. "0.3.3", "0.3.3-nightly.457" or "0.3.3-debug". */
    val name: String get() = info.versionName.orEmpty()

    val code: Long get() = info.longVersionCode
}
