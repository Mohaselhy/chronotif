// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import app.chronotif.ui.OpenPanelActivity
import app.chronotif.ui.SearchActivity

/**
 * The shortcuts on a long press of the app icon: Search (ADR 0008) and Open panel (ADR 0028).
 * Launchers such as Nova and gesture apps such as GMD Gestures can bind them to their own gestures.
 */
object AppShortcuts {
    const val SEARCH = "search"
    const val PANEL = "panel"

    /**
     * Called at every app start, so it runs on [Background]: each ShortcutManager call goes to the
     * system. It publishes again only when a label or intent differs (a new language, a new
     * shortcut), since Android limits how often an app in the background may update its shortcuts.
     */
    fun publish(context: Context) {
        val app = context.applicationContext
        Background.run {
            val sm = app.getSystemService(ShortcutManager::class.java) ?: return@run
            val wanted = listOf(
                Wanted(SEARCH, app.getString(R.string.search_label), R.drawable.ic_shortcut_search, SearchActivity.intent(app)),
                Wanted(PANEL, app.getString(R.string.open_panel_label), R.drawable.ic_shortcut_panel, OpenPanelActivity.intent(app)),
            )
            val published = runCatching { sm.dynamicShortcuts }.getOrNull().orEmpty()
            val same = published.size == wanted.size && wanted.all { w ->
                published.any { it.id == w.id && it.shortLabel?.toString() == w.label && it.intent?.filterEquals(w.intent) == true }
            }
            if (same) return@run
            val shortcuts = wanted.mapIndexed { rank, w ->
                ShortcutInfo.Builder(app, w.id)
                    .setShortLabel(w.label)
                    .setIcon(Icon.createWithResource(app, w.icon))
                    .setIntent(w.intent)
                    .setRank(rank)
                    .build()
            }
            runCatching { sm.dynamicShortcuts = shortcuts }
        }
    }

    /** Tells the launcher a shortcut was used, so it ranks it for prediction. A binder call, so off the main thread. */
    fun reportUsed(context: Context, id: String) {
        val app = context.applicationContext
        Background.run { runCatching { app.getSystemService(ShortcutManager::class.java)?.reportShortcutUsed(id) } }
    }

    private class Wanted(val id: String, val label: String, val icon: Int, val intent: Intent)
}
