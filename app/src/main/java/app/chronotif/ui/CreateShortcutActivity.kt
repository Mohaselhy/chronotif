// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.app.Activity
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle
import app.chronotif.AppShortcuts
import app.chronotif.R

/**
 * What gesture apps (GMD Gestures, One Hand Control) and launchers list as Chronotif's shortcuts
 * (ADR 0028). Android shows the app icon's long-press shortcuts to the default launcher only, so
 * any other app finds shortcuts through ACTION_CREATE_SHORTCUT, answered here. One manifest alias
 * per shortcut gives each its own name in their pickers.
 */
class CreateShortcutActivity : Activity() {

    companion object {
        const val PANEL_ALIAS = "app.chronotif.ui.PanelShortcut"
        const val SEARCH_ALIAS = "app.chronotif.ui.SearchShortcut"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action != Intent.ACTION_CREATE_SHORTCUT) return finish()
        val search = componentName.className == SEARCH_ALIAS
        val id = if (search) AppShortcuts.SEARCH else AppShortcuts.PANEL
        val label = getString(if (search) R.string.search_tile_label else R.string.panel_shortcut_label)
        val icon = if (search) R.drawable.ic_shortcut_search else R.drawable.ic_shortcut_panel
        val target = if (search) SearchActivity.intent(this) else OpenPanelActivity.intent(this)
        val info = ShortcutInfo.Builder(this, id)
            .setShortLabel(label)
            .setIcon(Icon.createWithResource(this, icon))
            .setIntent(target)
            .build()
        // Launchers read the pin request; gesture apps read the older extras, deprecated but the
        // only ones they know.
        val result = runCatching { getSystemService(ShortcutManager::class.java)?.createShortcutResultIntent(info) }
            .getOrNull() ?: Intent()
        @Suppress("DEPRECATION")
        result.putExtra(Intent.EXTRA_SHORTCUT_INTENT, target)
            .putExtra(Intent.EXTRA_SHORTCUT_NAME, label)
            .putExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE, Intent.ShortcutIconResource.fromContext(this, icon))
        setResult(RESULT_OK, result)
        finish()
    }
}
