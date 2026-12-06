// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

/** Presentation only. Never determines permission to run an action. */
internal object ActionButtonOrder {
    fun indices(count: Int, readIndex: Int, limit: Int = 3): List<Int> {
        if (count <= 0 || limit <= 0) return emptyList()
        if (readIndex !in 0 until count) return (0 until minOf(count, limit)).toList()
        return (0 until count).filter { it != readIndex }.take(limit - 1) + readIndex
    }

    // Display fallback only for apps that omit the Android semantic action.
    fun readLabel(title: String?): Boolean =
        title?.trim()?.lowercase(java.util.Locale.ROOT) in setOf(
            "mark as read", "mark read", "mark as seen",
            "تحديد كمقروء", "تحديد كمقروءة", "وضع علامة كمقروء",
            "وضع علامة كمقروءة", "تمييز كمقروء"
        )
}
