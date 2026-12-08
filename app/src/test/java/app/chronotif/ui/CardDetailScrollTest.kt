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

    @Test fun adaptiveBodyGrowsPastOldCapAndStillScrolls() {
        val scroll = CardDetailScroll(ctx).apply { reading = true }
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(View(ctx).apply { minimumHeight = ctx.dp(800) }, LinearLayout.LayoutParams(-1, -2))
        }
        scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
        val budget = ctx.dp(420)
        val chrome = ctx.dp(70)
        val bodyLimit = expandedBodyLimit(budget, chrome, ctx.dp(48))
        assertTrue(scroll.updateReadingLimit(bodyLimit))
        val natural = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        scroll.measure(exact(ctx.dp(220)), natural)
        scroll.layout(0, 0, scroll.measuredWidth, scroll.measuredHeight)
        assertEquals(bodyLimit, scroll.measuredHeight)
        assertTrue(scroll.measuredHeight > ctx.dp(200))
        assertTrue(scroll.canScrollVertically(1))
        assertTrue(scroll.updateReadingLimit(ctx.dp(260)))
        scroll.measure(exact(ctx.dp(220)), natural)
        assertEquals(ctx.dp(260), scroll.measuredHeight)
    }

    @Test fun adaptiveLimitAccountsForCardChrome() {
        assertEquals(350, expandedBodyLimit(450, 100, 48))
        assertEquals(48, expandedBodyLimit(100, 90, 48))
    }

    @Test fun mediumBodyFitsWithoutScrollingWhenSpacePermits() {
        val scroll = CardDetailScroll(ctx).apply {
            reading = true
            updateReadingLimit(ctx.dp(400))
        }
        val body = View(ctx).apply { minimumHeight = ctx.dp(280) }
        scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
        scroll.measure(exact(ctx.dp(220)), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        scroll.layout(0, 0, scroll.measuredWidth, scroll.measuredHeight)
        assertEquals(ctx.dp(280), scroll.measuredHeight)
        assertFalse(scroll.canScrollVertically(1))
    }

    @Test fun readingBodyEnablesNestedScrollOnlyWhileExpanded() {
        val scroll = CardDetailScroll(ctx)
        assertFalse(scroll.isNestedScrollingEnabled)
        scroll.reading = true
        assertTrue(scroll.isNestedScrollingEnabled)
        scroll.reading = false
        assertFalse(scroll.isNestedScrollingEnabled)
    }

    @Test fun outerListConsumesRemainingDragAtBothReadingEdges() {
        val outer = UnboundedHeightScrollView(ctx)
        val rows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val inner = CardDetailScroll(ctx).apply {
            reading = true
            updateReadingLimit(180)
            addView(View(ctx).apply { minimumHeight = 600 }, FrameLayout.LayoutParams(-1, -2))
        }
        rows.addView(inner, LinearLayout.LayoutParams(-1, -2))
        rows.addView(View(ctx).apply { minimumHeight = 600 }, LinearLayout.LayoutParams(-1, -2))
        outer.addView(rows, FrameLayout.LayoutParams(-1, -2))
        outer.measure(exact(300), exact(240))
        outer.layout(0, 0, 300, 240)
        assertTrue(inner.canScrollVertically(1))
        assertTrue(outer.canScrollVertically(1))
        assertTrue(inner.startNestedScroll(View.SCROLL_AXIS_VERTICAL))
        try {
            // While the body consumes all of the drag, the surrounding list stays still.
            inner.scrollBy(0, 60)
            inner.dispatchNestedScroll(0, 60, 0, 0, null)
            assertEquals(0, outer.scrollY)
            inner.scrollTo(0, Int.MAX_VALUE)
            assertFalse(inner.canScrollVertically(1))
            // The remaining upward drag moves the list, not the body.
            assertTrue(inner.dispatchNestedScroll(0, 0, 0, 90, null))
            assertEquals(90, outer.scrollY)
            inner.scrollTo(0, 0)
            assertFalse(inner.canScrollVertically(-1))
            inner.dispatchNestedScroll(0, 0, 0, -40, null)
            assertEquals(50, outer.scrollY)
        } finally {
            inner.stopNestedScroll()
        }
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
