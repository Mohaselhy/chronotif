// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.app.Application
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CardDetailScrollTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
    private fun atMost(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.AT_MOST)

    @Test fun longSingleTextInExpandedBodyIsMeasuredBeyondViewport() {
        val scroll = CardDetailScroll(ctx).apply { reading = true }
        val text = TextView(ctx).apply {
            setSingleLine(false)
            maxLines = Int.MAX_VALUE
            this.text = (1..60).joinToString("\n") { "Line $it" }
        }
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(text, LinearLayout.LayoutParams(-1, -2))
        }
        scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
        scroll.measure(exact(ctx.dp(220)), atMost(ctx.dp(200)))
        scroll.layout(0, 0, scroll.measuredWidth, scroll.measuredHeight)
        assertTrue("Full body must exceed the reading viewport", body.measuredHeight > scroll.measuredHeight)
        assertTrue(scroll.canScrollVertically(1))
        scroll.scrollTo(0, Int.MAX_VALUE)
        assertTrue(scroll.scrollY > 0)
        assertFalse(scroll.canScrollVertically(1))
    }

    @Test fun shortBodyDoesNotNeedFullCapHeight() {
        val scroll = CardDetailScroll(ctx).apply { reading = true }
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(ctx).apply { text = "Short notification" }, LinearLayout.LayoutParams(-1, -2))
        }
        scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
        scroll.measure(exact(ctx.dp(220)), atMost(ctx.dp(200)))
        assertTrue(scroll.measuredHeight < ctx.dp(200))
    }
}
