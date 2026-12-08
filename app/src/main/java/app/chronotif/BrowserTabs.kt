// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/**
 * How the default browser opens a private tab for another app (ADR 0038), behind Search's
 * private row. [carriesQuery] is false for a browser that opens only an empty private tab;
 * [incognito] is true for Chrome, which calls its private tabs Incognito. See
 * docs/research/browser-tab-shortcuts.md for where each way in comes from.
 */
class PrivateTab(val pkg: String, val carriesQuery: Boolean, val incognito: Boolean, private val receiver: String?) {
    /** Opens [url] in a private tab, or an empty private tab when the browser can't take one. */
    fun open(context: Context, url: String): Boolean = runCatching {
        val intent = if (carriesQuery) {
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .setClassName(pkg, receiver!!)
                .putExtra(BrowserTabs.FENIX_PRIVATE_EXTRA, true)
        } else {
            Intent(BrowserTabs.CHROMIUM_PRIVATE).setPackage(pkg)
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
}

object BrowserTabs {
    /** Chromium's exported "new Incognito tab" launcher. It takes no address. */
    const val CHROMIUM_PRIVATE = "org.chromium.chrome.browser.incognito.OPEN_PRIVATE_TAB"
    /** Firefox for Android's link receiver, which opens a link in a private tab when this extra is set. */
    private const val FENIX_RECEIVER = "org.mozilla.fenix.IntentReceiverActivity"
    const val FENIX_PRIVATE_EXTRA = "private_browsing_mode"

    /** Chrome's own builds; other Chromium browsers name their private tabs differently. */
    private val CHROME = setOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary")

    /**
     * The default browser's private tab, or null when there's no default browser or it gives
     * other apps no way in. Package manager calls, so it runs off the main thread.
     */
    fun private(context: Context): PrivateTab? {
        val pm = context.packageManager
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        val default = runCatching { pm.resolveActivity(web, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo }.getOrNull()
            ?: return null
        val pkg = default.packageName
        // With no default browser, Android resolves to its own chooser.
        if (runCatching { pm.queryIntentActivities(web, PackageManager.MATCH_ALL) }.getOrDefault(emptyList())
                .none { it.activityInfo.packageName == pkg }) return null
        if (default.name == FENIX_RECEIVER) return PrivateTab(pkg, carriesQuery = true, incognito = false, receiver = FENIX_RECEIVER)
        // Chromium turns the launcher off while Incognito is disabled (by a policy or parental
        // controls), so the row goes with it.
        val launcher = Intent(CHROMIUM_PRIVATE).setPackage(pkg)
        if (runCatching { pm.queryIntentActivities(launcher, 0) }.getOrDefault(emptyList()).isNotEmpty()) {
            return PrivateTab(pkg, carriesQuery = false, incognito = pkg in CHROME, receiver = null)
        }
        return null
    }
}
