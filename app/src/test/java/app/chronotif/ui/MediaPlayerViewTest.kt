// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.app.Activity
import android.app.Notification
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Looper
import android.os.Process
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import android.view.View
import android.widget.FrameLayout
import app.chronotif.Content
import app.chronotif.Entry
import app.chronotif.Viewable
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** A closed Panel is kept hidden (ADR 0009); its Media player mustn't keep ticking or listening. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaPlayerViewTest {
    private object NoCallbacks : CardCallbacks {
        override fun onTap(e: Entry, c: Content) {}
        override fun onToggleExpand(e: Entry, id: String) {}
        override fun onAction(e: Entry, id: String, index: Int) {}
        override fun onSendReply(e: Entry, id: String, index: Int, text: CharSequence) {}
        override fun onDismiss(e: Entry) {}
        override fun onViewImages(anchor: View, e: Entry, items: List<Viewable>, start: Int) {}
        override fun onPreview(anchor: View, e: Entry, c: Content, at: Long) {}
    }

    @Test
    fun upwardMediaPillSwipeRejectsDownAndSidewaysTravel() {
        assertTrue(MediaRefinements.upwardSwipe(0f, -32f, 32f))
        assertTrue(MediaRefinements.upwardSwipe(10f, -40f, 32f))
        assertFalse(MediaRefinements.upwardSwipe(0f, -31f, 32f))
        assertFalse(MediaRefinements.upwardSwipe(0f, 64f, 32f))
        assertFalse(MediaRefinements.upwardSwipe(80f, -40f, 32f))
        assertFalse(MediaRefinements.upwardSwipe(30f, -32f, 32f))
    }

    @Test
    fun compactMediaRadiusMatchesSelectedStyle() {
        val height = 31f
        for (shape in listOf(0, 1, 3)) {
            org.junit.Assert.assertEquals(FloatingRecentIcons.miniatureRadius(shape, height),
                FloatingActionPills.compactRadius(shape, false, height), 0.001f)
        }
        org.junit.Assert.assertEquals(height / 2f,
            FloatingActionPills.compactRadius(2, false, height), 0.001f)
        org.junit.Assert.assertEquals(FloatingRecentIcons.miniatureRadius(2, height),
            FloatingActionPills.compactRadius(2, true, height), 0.001f)
    }

    @Test
    fun floatingMediaStartsSlimAndExpandsOnlyWithSpace() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        var available = 0
        val player = MediaPlayerView(activity, NoCallbacks, floatingLock = true,
            availableMediaHeight = { available })
        val width = activity.dp(340)
        val widthSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        fun layout() {
            player.measure(widthSpec, heightSpec)
            player.layout(0, 0, width, player.measuredHeight)
        }
        layout()
        org.junit.Assert.assertEquals(activity.dp(31), player.measuredHeight)
        assertFalse(player.floatingMediaExpanded)
        val host = player.getChildAt(0) as android.view.ViewGroup
        val bar = host.getChildAt(host.childCount - 1)
        org.junit.Assert.assertEquals(activity.dp(103), bar.width)
        org.junit.Assert.assertEquals(width, bar.right)
        org.junit.Assert.assertEquals(width, host.width)
        // All three faces occupy the same fixed capsule, even when invisible.
        for (i in 0 until host.childCount) {
            val child = host.getChildAt(i)
            org.junit.Assert.assertEquals(bar.left, child.left)
            org.junit.Assert.assertEquals(bar.right, child.right)
            org.junit.Assert.assertEquals(bar.height, child.height)
        }
        val buttons = bar as android.view.ViewGroup
        org.junit.Assert.assertEquals(3, buttons.childCount)
        org.junit.Assert.assertEquals(activity.dp(20), buttons.getChildAt(1).width)
        assertTrue(buttons.getChildAt(1).isClickable)
        assertTrue(kotlin.math.abs(buttons.getChildAt(0).width - ((bar.width - activity.dp(20)) / 2)) <= 1)
        assertTrue(kotlin.math.abs(buttons.getChildAt(2).width - ((bar.width - activity.dp(20)) / 2)) <= 1)
        bar.performClick()
        assertFalse(player.floatingMediaExpanded)
        available = activity.dp(700)
        bar.performClick()
        assertTrue(player.floatingMediaExpanded)
        assertTrue(player.usesFullMediaViewport)
        layout()
        assertTrue(player.measuredHeight > activity.dp(200))
        org.junit.Assert.assertEquals(activity.dp(56), host.height)
        org.junit.Assert.assertEquals(activity.dp(168), player.thumb.layoutParams.width)
        assertTrue(player.collapseFromMediaSwipe())
        layout()
        assertFalse(player.floatingMediaExpanded)
        org.junit.Assert.assertEquals(activity.dp(31), player.measuredHeight)
        assertFalse(player.usesFullMediaViewport)
    }

    @Test
    fun mediaPagingWrapsAndOnlyClaimsHorizontalGestures() {
        org.junit.Assert.assertEquals(1, MediaRefinements.pageIndex(0, 1, 2))
        org.junit.Assert.assertEquals(0, MediaRefinements.pageIndex(1, 1, 2))
        org.junit.Assert.assertEquals(1, MediaRefinements.pageIndex(0, -1, 2))
        assertTrue(MediaRefinements.sidewaysSwipe(60f, 8f, 48f))
        assertTrue(MediaRefinements.sidewaysSwipe(-60f, 8f, 48f))
        assertFalse(MediaRefinements.sidewaysSwipe(20f, 2f, 48f))
        assertFalse(MediaRefinements.sidewaysSwipe(60f, 55f, 48f))
    }

    @Test
    fun mediaExpansionUsesSafeRoomNotTheFoldedNotificationLimit() {
        org.junit.Assert.assertEquals(200, MediaPopupGeometry.top(100, 800, 700, 500))
        org.junit.Assert.assertEquals(100, MediaPopupGeometry.top(100, 800, 700, 600))
        org.junit.Assert.assertNull(MediaPopupGeometry.top(100, 800, 700, 601))
        org.junit.Assert.assertNull(MediaPopupGeometry.top(100, 800, 801, 500))
        org.junit.Assert.assertNull(MediaPopupGeometry.top(100, 800, 700, 0))
        val safe = 600
        val folded = 320
        // The old guard rejected a 280px player with 160px of other rows.
        org.junit.Assert.assertEquals(440, FloatingMediaViewport.room(safe, 196, 36, false))
        org.junit.Assert.assertEquals(folded, FloatingMediaViewport.cap(safe, folded, false, false, null))
        org.junit.Assert.assertEquals(safe, FloatingMediaViewport.cap(safe, folded, false, true, null))
        org.junit.Assert.assertEquals(400, FloatingMediaViewport.cap(safe, folded, true, true, 400))
        org.junit.Assert.assertEquals(0, FloatingMediaViewport.room(safe, 196, 36, true))
    }

    @Test
    fun relativeSeekIsClampedAndDownSwipeDoesNotClaimHorizontalOrUpwardGestures() {
        org.junit.Assert.assertEquals(0L, MediaRefinements.relativePosition(4000L, -10000L, 60000L))
        org.junit.Assert.assertEquals(60000L, MediaRefinements.relativePosition(55000L, 10000L, 60000L))
        org.junit.Assert.assertEquals(30000L, MediaRefinements.relativePosition(20000L, 10000L, 60000L))
        assertTrue(MediaRefinements.downwardSwipe(5f, 40f, 20f))
        assertFalse(MediaRefinements.downwardSwipe(40f, 30f, 20f))
        assertFalse(MediaRefinements.downwardSwipe(0f, -40f, 20f))
        assertFalse(MediaRefinements.downwardSwipe(0f, 10f, 20f))
        assertFalse(MediaRefinements.downwardSwipe(0f, 30f, MediaRefinements.MEDIA_DOWN_COMMIT_DP.toFloat()))
        assertTrue(MediaRefinements.downwardSwipe(0f, 40f, MediaRefinements.MEDIA_DOWN_COMMIT_DP.toFloat()))
        assertTrue(MediaRefinements.downwardSwipe(3f, 22f, MediaRefinements.MEDIA_DOWN_CLAIM_DP.toFloat()))
        assertFalse(MediaRefinements.downwardSwipe(22f, 22f, MediaRefinements.MEDIA_DOWN_CLAIM_DP.toFloat()))
        assertTrue(MediaRefinements.downwardSwipe(8f, 70f, MediaRefinements.MEDIA_DOWN_COMMIT_DP.toFloat()))
        assertFalse(MediaRefinements.downwardSwipe(50f, 70f, MediaRefinements.MEDIA_DOWN_COMMIT_DP.toFloat()))
    }

    @Test
    fun identicalMediaRefreshKeepsTextAndControlsStable() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val session = MediaSession(activity, "stable")
        try {
            session.setPlaybackState(PlaybackState.Builder()
                .setState(PlaybackState.STATE_PAUSED, 0, 0f).build())
            session.isActive = true
            val n = Notification.Builder(activity, "media")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("A long media title")
                .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken)).build()
            @Suppress("DEPRECATION")
            val sbn = StatusBarNotification(activity.packageName, activity.packageName, 1, null,
                1000, 0, 0, n, Process.myUserHandle(), 1000L)
            val e = Entry(sbn, Ranking(), 1000)
            val content = Content.of(activity, e, false)
            val player = MediaPlayerView(activity, NoCallbacks, floatingLock = true)
            player.bind(e, content)
            val title = ReflectionHelpers.getField<android.widget.TextView>(player, "title")
            val controls = ReflectionHelpers.getField<android.widget.LinearLayout>(player, "controls")
            var changes = 0
            title.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { changes++ }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
            val first = controls.getChildAt(0)
            player.bind(e, content)
            org.junit.Assert.assertEquals(0, changes)
            org.junit.Assert.assertSame(first, controls.getChildAt(0))
            org.junit.Assert.assertEquals(5, controls.childCount)
        } finally {
            session.release()
        }
    }

    @Test
    fun hidingTheKeptPanelStopsThePlayerAndShowingItResumes() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val session = MediaSession(activity, "test")
        try {
            session.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
            session.isActive = true
            val n = Notification.Builder(activity, "media")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Song")
                .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken))
                .build()
            @Suppress("DEPRECATION")
            val sbn = StatusBarNotification(activity.packageName, activity.packageName, 1, null, 1000, 0, 0,
                n, Process.myUserHandle(), 1000L)
            val e = Entry(sbn, Ranking(), 1000)

            val root = FrameLayout(activity)
            activity.setContentView(root)
            val player = MediaPlayerView(activity, NoCallbacks)
            player.bind(e, Content.of(activity, e, false))
            root.addView(player)
            // Robolectric never tells the window it's visible, as the system does once it's on screen.
            ReflectionHelpers.callInstanceMethod<Unit>(root.rootView.parent, "dispatchAppVisibility",
                ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(player.isListening)

            // What OverlayPanel.remove() does to the kept Panel's root.
            root.visibility = View.INVISIBLE
            assertFalse(player.isListening)

            root.visibility = View.VISIBLE
            assertTrue(player.isListening)

            root.removeView(player)
            assertFalse(player.isListening)
        } finally {
            session.release()
        }
    }
}
