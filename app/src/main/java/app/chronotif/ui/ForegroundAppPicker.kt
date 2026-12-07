// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.app.Activity
import android.app.AlertDialog
import android.text.Editable
import android.text.TextWatcher
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import app.chronotif.Launchables
import app.chronotif.Prefs
import app.chronotif.R
import java.util.Locale

/** Local package-based exclusions. Selection never changes notification-source filters. */
internal object ForegroundAppPicker {
    fun show(activity: Activity, saved: () -> Unit) {
        Launchables.load(activity) { apps ->
            if (activity.isFinishing || activity.isDestroyed) return@load
            val selected = Prefs.floatingForegroundApps.toMutableSet()
            // Events do not identify a profile reliably, so one package covers its visible copies.
            val labels = linkedMapOf<String, String>()
            for (app in apps) labels.putIfAbsent(app.component.packageName, app.label)
            for (pkg in selected) labels.putIfAbsent(pkg, pkg)
            val ordered = labels.entries.sortedBy { it.value.lowercase(Locale.ROOT) }
            val content = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(8))
            }
            val search = EditText(activity).apply {
                hint = activity.getString(R.string.floating_foreground_search)
                setSingleLine(true)
            }
            content.addView(search, LinearLayout.LayoutParams(-1, -2))
            val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val scroll = ScrollView(activity).apply {
                addView(rows, android.widget.FrameLayout.LayoutParams(-1, -2))
            }
            val height = minOf(activity.dp(380), activity.resources.displayMetrics.heightPixels / 2)
            content.addView(scroll, LinearLayout.LayoutParams(-1, height))
            val boxes = ordered.map { (pkg, label) ->
                val box = CheckBox(activity).apply {
                    text = label.ifBlank { pkg }
                    isChecked = pkg in selected
                    minHeight = activity.dp(48)
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selected.add(pkg) else selected.remove(pkg)
                    }
                }
                rows.addView(box, LinearLayout.LayoutParams(-1, -2))
                Triple(pkg, label, box)
            }
            search.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    val q = s?.toString()?.trim().orEmpty()
                    for ((pkg, label, box) in boxes) {
                        box.visibility = if (label.contains(q, ignoreCase = true) ||
                            pkg.contains(q, ignoreCase = true)) android.view.View.VISIBLE else android.view.View.GONE
                    }
                }
                override fun afterTextChanged(s: Editable?) {}
            })
            val dialog = AlertDialog.Builder(activity)
                .setTitle(R.string.floating_foreground_apps)
                .setView(content)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    Prefs.floatingForegroundApps = selected.toSet()
                    saved()
                }.create()
            dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            dialog.show()
        }
    }
}
