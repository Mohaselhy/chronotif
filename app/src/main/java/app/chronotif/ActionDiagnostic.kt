// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif

import android.content.Context

/** Process-local diagnostic only. No identifiers, content, timestamps or intent data. */
internal object ActionDiagnostic {
    private var presses = 0
    private var result = R.string.action_diag_no_tap

    fun tapped() {
        presses++
        result = R.string.action_diag_unavailable
    }

    fun record(category: Int) { result = category }

    fun reset() {
        presses = 0
        result = R.string.action_diag_no_tap
    }

    fun summary(context: Context): String =
        context.getString(R.string.action_diag_summary, presses, context.getString(result))
}
