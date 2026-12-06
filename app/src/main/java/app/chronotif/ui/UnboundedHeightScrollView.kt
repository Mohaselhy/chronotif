// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView

/**
 * Measure scroll content at its natural height, independent of the height hint
 * from a surrounding card/window. Both scroll viewports retain their own caps.
 * A nested vertical layout must not measure a long text body with only the
 * remaining height of a compact notification or a preceding row.
 */
internal open class UnboundedHeightScrollView(context: Context) : ScrollView(context) {
    private fun naturalHeight() = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)

    override fun measureChild(child: View, parentWidthMeasureSpec: Int, parentHeightMeasureSpec: Int) {
        val lp = child.layoutParams
        val width = getChildMeasureSpec(parentWidthMeasureSpec, paddingLeft + paddingRight, lp.width)
        child.measure(width, naturalHeight())
    }

    override fun measureChildWithMargins(child: View, parentWidthMeasureSpec: Int, widthUsed: Int,
        parentHeightMeasureSpec: Int, heightUsed: Int) {
        val lp = child.layoutParams as ViewGroup.MarginLayoutParams
        val width = getChildMeasureSpec(parentWidthMeasureSpec,
            paddingLeft + paddingRight + lp.leftMargin + lp.rightMargin + widthUsed, lp.width)
        child.measure(width, naturalHeight())
    }
}
