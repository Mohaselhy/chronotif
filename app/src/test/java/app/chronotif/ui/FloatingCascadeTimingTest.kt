package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class FloatingCascadeTimingTest {
    @Test fun actualRowBoundsIgnoreLeadingAndTrailingBlankSpace() {
        assertEquals(300..300, FloatingScrollBounds.laidOutRange(600, 900, 900, 600))
        assertEquals(100..400, FloatingScrollBounds.laidOutRange(100, 1000, 1200, 600))
        assertEquals(0..0, FloatingScrollBounds.laidOutRange(0, 350, 350, 600))
        assertEquals(800..800, FloatingScrollBounds.laidOutRange(900, 1400, 1400, 600))
    }

    @Test fun retainedSpaceDoesNotCreateScrollForFittingCards() {
        assertEquals(0..0, FloatingScrollBounds.range(300, 300, 600))
        assertEquals(200..200, FloatingScrollBounds.range(800, 300, 600))
        assertEquals(100..100, FloatingScrollBounds.range(700, 600, 600))
        assertEquals(0..0, FloatingScrollBounds.range(500, 300, 600))
    }

    @Test fun overflowingRowsKeepOnlyRealScrollDistance() {
        assertEquals(0..300, FloatingScrollBounds.range(900, 900, 600))
        assertEquals(200..500, FloatingScrollBounds.range(1100, 900, 600))
        assertEquals(200..500, FloatingScrollBounds.range(1100, 900, 600))
    }

    @Test fun mainFoldUsesOnlyDownwardTravelBeyondRealEdge() {
        assertEquals(0f, FloatingScrollBounds.excessDown(30f, 300, 200), .001f)
        assertEquals(0f, FloatingScrollBounds.excessDown(100f, 300, 200), .001f)
        assertEquals(20f, FloatingScrollBounds.excessDown(120f, 300, 200), .001f)
        assertEquals(12f, FloatingScrollBounds.excessDown(12f, 200, 200), .001f)
        assertEquals(0f, FloatingScrollBounds.excessDown(-20f, 200, 200), .001f)
    }

    @Test fun openSubstackOrActiveReadingBlocksMainFold() {
        assertFalse(FloatingScrollBounds.canFold(true, false))
        assertFalse(FloatingScrollBounds.canFold(true, true))
        assertFalse(FloatingScrollBounds.canFold(false, true))
        assertTrue(FloatingScrollBounds.canFold(false, false))
    }

    @Test
    fun reversedMainCollapseDoesNotCommitUntilRenewedDownwardIntent() {
        val intent = FloatingCollapseIntent()
        intent.reset(20f, true)
        assertTrue(intent.update(180f, true, 12f, 4f))
        assertTrue(intent.update(175f, true, 12f, 4f))
        assertFalse(intent.update(160f, true, 12f, 4f))
        assertFalse(intent.update(160f, true, 12f, 4f))
        assertFalse(intent.update(120f, true, 12f, 4f))
        assertFalse(intent.update(126f, true, 12f, 4f))
        assertTrue(intent.update(135f, true, 12f, 4f))
        assertFalse(intent.update(0f, false, 12f, 4f))
    }

    @Test
    fun collapseOvershootReopensImmediatelyOnReversal() {
        val limit = 100f
        val folded = FloatingCascadeTiming.reversibleTravel(0f, 0f, 240f, limit)
        assertEquals(100f, folded, .001f)
        val reversed = FloatingCascadeTiming.reversibleTravel(folded, 240f, 220f, limit)
        assertEquals(80f, reversed, .001f)
        assertEquals(0f, FloatingCascadeTiming.reversibleTravel(reversed, 220f, 0f, limit), .001f)
    }

    @Test fun stuckTransitionRecoveryDoesNotInterruptNormalAnimation() {
        assertTrue(!FloatingFoldRecovery.stuck(520L))
        assertTrue(!FloatingFoldRecovery.stuck(1999L))
        assertTrue(FloatingFoldRecovery.stuck(2000L))
        assertTrue(!FloatingFoldRecovery.lostRelease(4999L))
        assertTrue(FloatingFoldRecovery.lostRelease(5000L))
    }

    @Test fun floatingRunningCardsFollowOuterPileWhileOriginalPanelKeepsDisclosure() {
        assertTrue(!FloatingRunningSection.showCards(true, true, false))
        assertTrue(!FloatingRunningSection.showCards(true, true, true))
        assertTrue(FloatingRunningSection.showCards(true, false, false))
        assertTrue(FloatingRunningSection.showCards(true, false, true))
        assertTrue(!FloatingRunningSection.showCards(false, false, false))
        assertTrue(FloatingRunningSection.showCards(false, false, true))
    }

    @Test fun lowerRowsStayAtCapturedScreenCoordinates() {
        assertEquals(60f, FloatingRemovalAnchor.pinOffset(500, 440, 0f), .001f)
        assertEquals(-20f, FloatingRemovalAnchor.pinOffset(500, 520, 0f), .001f)
        assertEquals(60f, FloatingRemovalAnchor.pinOffset(500, 500, 60f), .001f)
        assertEquals(0f, FloatingRemovalAnchor.pinOffset(500, 560, 60f), .001f)
    }

    @Test fun downwardRemovalKeepsBottomAnchorInShortAndLongLists() {
        assertEquals(FloatingRemovalAnchor.Handoff(0, 0),
            FloatingRemovalAnchor.handoff(400, 300, 400, 0))
        assertEquals(FloatingRemovalAnchor.Handoff(0, 0),
            FloatingRemovalAnchor.handoff(700, 350, 500, 200))
        assertEquals(FloatingRemovalAnchor.Handoff(0, 100),
            FloatingRemovalAnchor.handoff(900, 800, 500, 200))
        assertEquals(FloatingRemovalAnchor.Handoff(60, 0),
            FloatingRemovalAnchor.handoff(900, 800, 500, 40))
        assertEquals(FloatingRemovalAnchor.Handoff(100, 0),
            FloatingRemovalAnchor.handoff(900, 800, 500, 0))
    }

    @Test fun runningPillAndHeaderShareAnchorWithoutMatchingOrdinaryCards() {
        assertTrue(FloatingRunningSection.anchorMatches("p:running", "h:running"))
        assertTrue(FloatingRunningSection.anchorMatches("h:running", "p:running"))
        assertTrue(FloatingRunningSection.anchorMatches("c:example", "c:example"))
        assertTrue(!FloatingRunningSection.anchorMatches("p:running", "c:example"))
        assertTrue(!FloatingRunningSection.anchorMatches(null, null))
        assertTrue(FloatingRunningSection.isSectionRow("h:running"))
        assertTrue(!FloatingRunningSection.isSectionRow("h:earlier"))
    }

    @Test fun outerCountBadgeOnlyForMultipleNotifications() {
        assertTrue(!FloatingCardAppearance.showOuterCountBadge(0))
        assertTrue(!FloatingCardAppearance.showOuterCountBadge(1))
        assertTrue(FloatingCardAppearance.showOuterCountBadge(2))
        assertTrue(FloatingCardAppearance.showOuterCountBadge(120))
        assertEquals(18, FloatingCardAppearance.OUTER_BADGE_SIZE)
        assertEquals(4, FloatingCardAppearance.OUTER_BADGE_GAP)
        assertTrue(FloatingCardAppearance.outerBadgeTextSize(100) <
            FloatingCardAppearance.outerBadgeTextSize(5))
    }

    @Test fun opticalInkCentreUsesActualGlyphBounds() {
        assertEquals(4f, FloatingCardAppearance.centerInk(9f, 1, 9), .001f)
        assertEquals(13f, FloatingCardAppearance.centerInk(9f, -8, 0), .001f)
        assertEquals(9f, FloatingCardAppearance.centerInk(9f, -4, 4), .001f)
    }

    @Test fun singleOuterPileIsIndependentOfNotificationCountAndRetainsAlpha() {
        assertEquals(0, FloatingCardAppearance.outerPilePeekHeight(1))
        assertEquals(6, FloatingCardAppearance.outerPilePeekHeight(2))
        assertEquals(6, FloatingCardAppearance.outerPilePeekHeight(10))
        val original = 0x80303030.toInt()
        val lighter = FloatingCardAppearance.outerPileColour(original)
        assertEquals(original ushr 24, lighter ushr 24)
        assertTrue((lighter and 255) > (original and 255))
        assertTrue(FloatingCascadeTiming.previewSpace(100, 101))
        assertTrue(!FloatingCascadeTiming.previewSpace(100, 100))
    }

    @Test fun rearPreviewStartsOnlyInFinalViewportRange() {
        assertTrue(!FloatingCascadeTiming.previewReady(180, 229, 48))
        assertTrue(FloatingCascadeTiming.previewReady(180, 228, 48))
        assertTrue(FloatingCascadeTiming.previewReady(180, 180, 48))
        assertTrue(!FloatingCascadeTiming.previewReady(0, 180, 48))
        assertTrue(!FloatingCascadeTiming.previewReady(180, 179, 48))
    }

    @Test fun openingOffsetCannotPushCardBelowBaseline() {
        assertEquals(20f, FloatingCascadeTiming.boundOpeningOffset(80f, 880f, 900f), .001f)
        assertEquals(0f, FloatingCascadeTiming.boundOpeningOffset(80f, 920f, 900f), .001f)
        assertEquals(-20f, FloatingCascadeTiming.boundOpeningOffset(-20f, 920f, 900f), .001f)
    }

    @Test fun closingAnchorAlsoAccountsForLiveCardHeight() {
        assertEquals(0, FloatingCascadeTiming.boundedAnchorScrollY(56, 120, 156, 20, 400, 600))
        assertEquals(96, FloatingCascadeTiming.boundedAnchorScrollY(56, 120, 196, 20, 120, 600))
        assertEquals(30, FloatingCascadeTiming.boundedAnchorScrollY(56, 120, 196, 20, 120, 30))
    }

    @Test fun compactHandoffOnlyOccursNearFinalHeight() {
        assertTrue(!FloatingCascadeTiming.compactReady(800, 180, 205, 24))
        assertTrue(FloatingCascadeTiming.compactReady(800, 180, 204, 24))
        assertTrue(FloatingCascadeTiming.compactReady(800, 180, 180, 24))
        assertTrue(!FloatingCascadeTiming.compactReady(200, 180, 184, 24))
        assertTrue(FloatingCascadeTiming.compactReady(200, 180, 183, 24))
        assertTrue(!FloatingCascadeTiming.compactReady(800, 180, 217, 36))
        assertTrue(FloatingCascadeTiming.compactReady(800, 180, 216, 36))
    }

    @Test fun anchorScrollOnlyCorrectsClippingNearCompactViewport() {
        assertEquals(0, FloatingCascadeTiming.anchorScrollY(56, 120, 400, 600))
        assertEquals(0, FloatingCascadeTiming.anchorScrollY(56, 120, 176, 600))
        assertEquals(56, FloatingCascadeTiming.anchorScrollY(56, 120, 120, 600))
        assertEquals(30, FloatingCascadeTiming.anchorScrollY(56, 120, 120, 30))
    }

    @Test fun closingAnchorIncludesNegativeBadgeOffsetWithoutLastFrameJump() {
        assertEquals(0f, FloatingCascadeTiming.closingAnchorOffset(400, 120, 400, 0, -22), .001f)
        assertEquals(-11f, FloatingCascadeTiming.closingAnchorOffset(400, 120, 260, 0, -22), .001f)
        assertEquals(-22f, FloatingCascadeTiming.closingAnchorOffset(400, 120, 120, 0, -22), .001f)
        // As the viewport shrinks, the live front approaches its final screen
        // position continuously even when normal ScrollView cannot scroll negative.
        var previous = -400f
        for (height in 399 downTo 120) {
            val offset = FloatingCascadeTiming.closingAnchorOffset(400, 120, height, 0, -22)
            val position = -height - offset
            assertTrue(position >= previous)
            assertTrue(position - previous <= 1.1f)
            previous = position
        }
        assertEquals(-98f, previous, .001f)
    }

    @Test fun closingRowsConvergeWithoutCrossingBottomBoundary() {
        val bottom = 800f
        val target = FloatingCascadeTiming.foldFaceTop(100f, bottom, 100, 8)
        assertEquals(692f, target, .001f)
        for (step in 0..20) {
            val p = step / 20f
            val first = FloatingCascadeTiming.foldRowTop(200f, target, bottom, 100, p)
            val second = FloatingCascadeTiming.foldRowTop(600f, target, bottom, 180, p)
            assertTrue(first + 100 <= bottom)
            assertTrue(second + 180 <= bottom)
        }
        assertEquals(692f, FloatingCascadeTiming.foldRowTop(200f, target, bottom, 100, 1f), .001f)
        assertEquals(620f, FloatingCascadeTiming.foldRowTop(600f, target, bottom, 180, 1f), .001f)
        assertEquals(200f, FloatingCascadeTiming.foldRowTop(200f, target, bottom, 100, 0f), .001f)
    }

    @Test fun compactHandoffKeepsLiveFaceAboveBottom() {
        assertEquals(-22, FloatingCascadeTiming.visibleCompactAnchor(-22, 90, 120, 8))
        assertEquals(68, FloatingCascadeTiming.visibleCompactAnchor(-22, 180, 120, 8))
        assertEquals(100, FloatingCascadeTiming.visibleCompactAnchor(100, 180, 120, 8))
    }

    @Test fun acceptedClosingMoveSurvivesReleaseButOpeningIsUnchanged() {
        assertTrue(FloatingCascadeTiming.mainRelease(true, false, false))
        assertTrue(FloatingCascadeTiming.mainRelease(false, true, false))
        assertFalse(FloatingCascadeTiming.mainRelease(false, false, false))
        assertFalse(FloatingCascadeTiming.mainRelease(true, false, true))
    }

    @Test fun closingAnchorHandlesPositiveScrollAndAlreadyScrolledList() {
        assertEquals(40f, FloatingCascadeTiming.closingAnchorOffset(500, 180, 500, 40, 100), .001f)
        assertEquals(70f, FloatingCascadeTiming.closingAnchorOffset(500, 180, 340, 40, 100), .001f)
        assertEquals(100f, FloatingCascadeTiming.closingAnchorOffset(500, 180, 180, 40, 100), .001f)
        assertEquals(0f, FloatingCascadeTiming.closingEase(0f, 0f), .001f)
        assertEquals(1f, FloatingCascadeTiming.closingEase(1f, 1f), .001f)
        assertTrue(FloatingCascadeTiming.closingEase(.99f, 1f) < 1f)
    }

    @Test fun dragHeightFollowsDistanceAndReversesWithoutOvershoot() {
        assertEquals(0f, FloatingCascadeTiming.dragProgress(-20f, 300), .001f)
        assertEquals(.5f, FloatingCascadeTiming.dragProgress(150f, 300), .001f)
        assertEquals(250, FloatingCascadeTiming.dragHeight(100, 400, .5f))
        assertEquals(175, FloatingCascadeTiming.dragHeight(100, 400, .25f))
        assertEquals(400, FloatingCascadeTiming.dragHeight(100, 400, 2f))
        assertEquals(100, FloatingCascadeTiming.dragHeight(100, 400, -1f))
    }

    @Test fun releaseUsesFixedDistanceOrVelocity() {
        assertTrue(!FloatingCascadeTiming.commitDrag(3f, 0f, 12f, 300f, 2f))
        assertTrue(!FloatingCascadeTiming.commitDrag(11f, 0f, 12f, 300f, 2f))
        assertTrue(FloatingCascadeTiming.commitDrag(12f, 0f, 12f, 300f, 2f))
        assertTrue(FloatingCascadeTiming.commitDrag(2f, 300f, 12f, 300f, 2f))
        assertTrue(!FloatingCascadeTiming.commitDrag(1f, 800f, 12f, 300f, 2f))
        assertTrue(!FloatingCascadeTiming.commitDrag(40f, -400f, 12f, 300f, 2f))
    }

    @Test fun identicalPhysicalGestureWorksAcrossAllCardHeights() {
        for (travel in listOf(0, 5, 30, 100, 1000)) {
            // Progress is allowed to differ with geometry. Release does not.
            val progress = FloatingCascadeTiming.dragProgress(12f, travel)
            assertTrue(progress in 0f..1f)
            assertTrue(FloatingCascadeTiming.commitDrag(12f, 0f, 12f, 300f, 2f))
            assertTrue(!FloatingCascadeTiming.commitDrag(1f, 0f, 12f, 300f, 2f))
        }
    }

    @Test fun longReadingBodyYieldsOnlyAtBothTopEdges() {
        assertTrue(FloatingCascadeTiming.collapseEdgeAvailable(false, false))
        assertTrue(!FloatingCascadeTiming.collapseEdgeAvailable(false, true))
        assertTrue(!FloatingCascadeTiming.collapseEdgeAvailable(true, false))
        assertTrue(!FloatingCascadeTiming.collapseEdgeAvailable(true, true))
    }

    @Test fun headerCanFoldAtAnyListPositionWithoutStealingReading() {
        assertTrue(FloatingCascadeTiming.collapseFromPosition(true, true, false))
        assertTrue(FloatingCascadeTiming.collapseFromPosition(true, false, false))
        assertTrue(!FloatingCascadeTiming.collapseFromPosition(true, true, true))
        assertTrue(!FloatingCascadeTiming.collapseFromPosition(false, true, false))
        assertTrue(FloatingCascadeTiming.collapseFromPosition(false, false, false))
    }

    @Test fun acceptedShortSwipeDoesNotDependOnPreviewProgress() {
        for (height in listOf(100, 400, 1000)) {
            val preview = FloatingCascadeTiming.dragProgress(6f, height)
            assertTrue(preview < .1f)
            assertTrue(FloatingCascadeTiming.releaseSwipe(10f, 0f, 4f,
                300L, 6f, 300f, 2f, 0f, 8f))
        }
        assertTrue(!FloatingCascadeTiming.releaseSwipe(10f, 0f, 4f,
            300L, 6f, 300f, 2f, -500f, 8f))
    }

    @Test fun acceptedSwipeSurvivesSlowReleaseButAllowsDeliberateRetreat() {
        assertTrue(FloatingCascadeTiming.retainCommit(true, false, 6f, 7f, 12f, 4f))
        assertTrue(FloatingCascadeTiming.retainCommit(true, false, 5f, 10f, 12f, 4f))
        assertFalse(FloatingCascadeTiming.retainCommit(true, false, 2f, 20f, 12f, 4f))
        assertFalse(FloatingCascadeTiming.retainCommit(false, false, 2f, 20f, 12f, 4f))
        assertTrue(FloatingCascadeTiming.retainCommit(false, true, 16f, 20f, 12f, 4f))
    }

    @Test fun shortReleaseCompletesWithoutFullTravel() {
        assertTrue(FloatingCascadeTiming.releaseSwipe(10f, 0f, 4f, 300L, 6f, 300f, 2f, 0f, 8f))
        assertTrue(FloatingCascadeTiming.releaseSwipe(6f, 0f, 4f, 20L, 6f, 300f, 2f, 500f, 8f))
        assertTrue(!FloatingCascadeTiming.releaseSwipe(5f, 0f, 4f, 300L, 6f, 300f, 2f, 0f, 8f))
        assertTrue(!FloatingCascadeTiming.releaseSwipe(20f, 0f, 4f, 100L, 6f, 300f, 2f, -500f, 8f))
        assertTrue(FloatingCascadeTiming.directFoldFlick(10f, 0f, 4f, 8f, 0f, 6f, 48f, 300f, 2f))
        assertTrue(!FloatingCascadeTiming.directFoldFlick(60f, 0f, 4f, 8f, 500f, 6f, 48f, 300f, 2f))
    }

    @Test fun directFoldFlickRejectsLongHorizontalAndReverseGestures() {
        assertTrue(FloatingCascadeTiming.directFoldFlick(7f, 1f, 4f, 8f, 400f, 2f, 48f, 300f))
        assertTrue(FloatingCascadeTiming.directFoldFlick(24f, 3f, 4f, 8f, 500f, 2f, 48f, 300f))
        assertTrue(FloatingCascadeTiming.directFoldFlick(24f, 3f, 4f, 8f, 100f, 2f, 48f, 300f))
        assertTrue(!FloatingCascadeTiming.directFoldFlick(60f, 3f, 4f, 8f, 800f, 2f, 48f, 300f))
        assertTrue(!FloatingCascadeTiming.directFoldFlick(7f, 8f, 4f, 8f, 800f, 2f, 48f, 300f))
        assertTrue(!FloatingCascadeTiming.directFoldFlick(24f, 3f, 4f, 8f, -500f, 2f, 48f, 300f))
    }

    @Test fun earlyVerticalClaimRejectsDiagonalAndJitter() {
        assertTrue(FloatingCascadeTiming.verticalIntent(5f, 2f, 4f, 8f))
        assertTrue(!FloatingCascadeTiming.verticalIntent(5f, 4.5f, 4f, 8f))
        assertTrue(!FloatingCascadeTiming.verticalIntent(3f, 0f, 4f, 8f))
        assertTrue(!FloatingCascadeTiming.verticalIntent(-8f, 0f, 4f, 8f))
    }

    @Test fun quickReleaseWithoutMoveRespectsSlopAndDirection() {
        assertTrue(FloatingCascadeTiming.releaseSwipe(6f, 1f, 4f, 20L, 10f, 240f, 1f))
        assertTrue(!FloatingCascadeTiming.releaseSwipe(6f, 1f, 4f, 200L, 10f, 240f, 1f))
        assertTrue(!FloatingCascadeTiming.releaseSwipe(4.5f, 0f, 4f, 10L, 10f, 240f, 1f))
        assertTrue(!FloatingCascadeTiming.releaseSwipe(6f, 7f, 4f, 20L, 10f, 240f, 1f))
        assertTrue(!FloatingCascadeTiming.releaseSwipe(-20f, 0f, 4f, 20L, 10f, 240f, 1f))
        assertTrue(FloatingCascadeTiming.releaseSwipe(14f, 4f, 4f, 300L, 10f, 240f, 1f))
        assertTrue(!FloatingCascadeTiming.releaseSwipe(20f, 4f, 4f, 300L, 10f, 240f, 1f, -300f))
    }

    @Test fun recentMotionSurvivesRepeatedUpButExpiresWhenStopped() {
        val motion = FloatingVerticalMotion()
        motion.reset(100f, 1000L)
        motion.sample(100f, 1200L)
        motion.sample(106f, 1210L)
        motion.sample(106f, 1240L)
        assertEquals(600f, motion.velocityAt(1240L), .001f)
        assertEquals(0f, motion.velocityAt(1330L), .001f)
        motion.sample(102f, 1250L)
        assertEquals(-400f, motion.velocityAt(1250L), .001f)
        motion.reset(100f, 2000L)
        motion.sample(94f, 2020L)
        assertEquals(-300f, motion.velocityAt(2020L), .001f)
    }

    @Test fun collapseHeightIsMonotoneAndStopsAtCompactHeight() {
        var previous = 800
        for (i in 0..20) {
            val next = FloatingCascadeTiming.collapseHeight(800, 180, i / 20f)
            assertTrue(next in 180..previous)
            previous = next
        }
        assertEquals(180, previous)
        assertEquals(800, FloatingCascadeTiming.collapseHeight(800, 180, -1f))
        assertEquals(180, FloatingCascadeTiming.collapseHeight(800, 180, 2f))
    }

    @Test fun frontCardRemainsOpaqueAndOtherRowsNeverDisappearCompletely() {
        for (step in 0..10) {
            val travel = step / 10f
            assertEquals(1f, FloatingCascadeTiming.opacity(travel, true), .001f)
            assertTrue(FloatingCascadeTiming.opacity(travel, false) >= .34f)
        }
    }

    @Test fun laterRowsStartLater() {
        assertTrue(FloatingCascadeTiming.delay(0) < FloatingCascadeTiming.delay(1))
        assertEquals(0f, FloatingCascadeTiming.progress(.04f, FloatingCascadeTiming.delay(1)), .001f)
        assertTrue(FloatingCascadeTiming.progress(.5f, FloatingCascadeTiming.delay(0)) >
            FloatingCascadeTiming.progress(.5f, FloatingCascadeTiming.delay(3)))
    }

    @Test fun everyRowFinishesTogetherAndDelayIsBounded() {
        for (i in 0..30) {
            val delay = FloatingCascadeTiming.delay(i)
            assertTrue(delay <= .33f)
            assertEquals(1f, FloatingCascadeTiming.progress(1f, delay), .001f)
        }
    }
    @org.junit.Test
    fun innerGroupPullFollowsFingerAndPreservesOuterCollapse() {
        org.junit.Assert.assertEquals(-1, FloatingInnerGroupTiming.direction(-40f, 3f, 8f, true))
        org.junit.Assert.assertEquals(0, FloatingInnerGroupTiming.direction(40f, 3f, 8f, true))
        org.junit.Assert.assertEquals(1, FloatingInnerGroupTiming.direction(40f, 3f, 8f, false))
        org.junit.Assert.assertEquals(0, FloatingInnerGroupTiming.direction(40f, 45f, 8f, false))
        org.junit.Assert.assertEquals(.5f, FloatingInnerGroupTiming.progress(60f, 120f), .001f)
        org.junit.Assert.assertEquals(1f, FloatingInnerGroupTiming.progress(180f, 120f), .001f)
        org.junit.Assert.assertTrue(FloatingInnerGroupTiming.commit(35f, 0f, 32f, 12f, 650f))
        org.junit.Assert.assertTrue(FloatingInnerGroupTiming.commit(15f, 700f, 32f, 12f, 650f))
        org.junit.Assert.assertFalse(FloatingInnerGroupTiming.commit(15f, 100f, 32f, 12f, 650f))
    }
    @Test
    fun clippedGroupMemberCannotFallIntoViewDuringCollapse() {
        assertEquals(0f, FloatingInnerGroupTiming.clippedCloseOffset(140f, 20f, 20f), .001f)
        assertEquals(-30f, FloatingInnerGroupTiming.clippedCloseOffset(140f, 20f, 50f), .001f)
        assertEquals(-50f, FloatingInnerGroupTiming.clippedCloseOffset(-50f, 20f, 50f), .001f)
        assertEquals(20f, FloatingInnerGroupTiming.clippedCloseOffset(140f, 20f, 0f), .001f)
    }

    @Test
    fun innerCollapseKeepsNaturalBottomAlignmentWithoutEmptyTail() {
        // Plenty of content below: keep the upper rows stationary.
        assertEquals(0f, FloatingInnerGroupTiming.closeBottomCorrection(200f, 1000, 600, 0), .001f)
        // Near the bottom of a long list: account for the clamped scroll.
        assertEquals(150f, FloatingInnerGroupTiming.closeBottomCorrection(200f, 1000, 600, 350), .001f)
        // A fitting list must return to the bottom of the safe viewport.
        assertEquals(200f, FloatingInnerGroupTiming.closeBottomCorrection(200f, 500, 500, 0), .001f)
        // A list that becomes shorter than the viewport must wrap naturally.
        assertEquals(250f, FloatingInnerGroupTiming.closeBottomCorrection(350f, 700, 600, 0), .001f)
        // Existing dismissal reserve remains independent.
        assertEquals(150f, FloatingInnerGroupTiming.closeBottomCorrection(150f, 800, 600, 0, 800), .001f)
        // Reversal returns the correction to zero, with no persistent reserve.
        assertEquals(0f, FloatingInnerGroupTiming.closeBottomCorrection(0f, 500, 500, 0), .001f)
    }

    @org.junit.Test
    fun innerGroupClosingSettlesOrCancelsWithoutChangingOpening() {
        org.junit.Assert.assertTrue(FloatingInnerGroupTiming.keepOpen(false, true))
        org.junit.Assert.assertFalse(FloatingInnerGroupTiming.keepOpen(false, false))
        org.junit.Assert.assertFalse(FloatingInnerGroupTiming.keepOpen(true, true))
        org.junit.Assert.assertTrue(FloatingInnerGroupTiming.keepOpen(true, false))
        org.junit.Assert.assertEquals(320f, FloatingInnerGroupTiming.closeLanding(100f, 80f, 400f, 500f), .001f)
        org.junit.Assert.assertEquals(220f, FloatingInnerGroupTiming.closeLanding(100f, 80f, 400f, 300f), .001f)
        org.junit.Assert.assertEquals(100f, FloatingInnerGroupTiming.closeLanding(100f, 80f, 150f, 500f), .001f)
    }
}
