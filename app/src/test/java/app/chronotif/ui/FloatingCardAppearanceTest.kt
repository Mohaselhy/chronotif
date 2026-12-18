// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import org.junit.Assert.*
import org.junit.Test

class FloatingCardAppearanceTest {
    @Test fun appLabelRevealTracksHeaderSpaceAndReversal() {
        assertEquals(0, FloatingCardAppearance.openingLabelHeight(20, 30f, 0f))
        assertEquals(0, FloatingCardAppearance.openingLabelHeight(20, -4f, .5f))
        assertEquals(6, FloatingCardAppearance.openingLabelHeight(20, 6f, .5f))
        assertEquals(10, FloatingCardAppearance.openingLabelHeight(20, 30f, .5f))
        assertEquals(20, FloatingCardAppearance.openingLabelHeight(20, 30f, 1f))
        assertEquals(10, FloatingCardAppearance.openingLabelHeight(20, 30f, .5f))
        assertEquals(0, FloatingCardAppearance.openingLabelHeight(20, 30f, 0f))
    }

    @Test fun tallIndividualCloseIsLimitedToBottomFifth() {
        assertFalse(FloatingCardAppearance.individualCloseZone(0f, 500))
        assertFalse(FloatingCardAppearance.individualCloseZone(250f, 500))
        assertFalse(FloatingCardAppearance.individualCloseZone(399.9f, 500))
        assertTrue(FloatingCardAppearance.individualCloseZone(400f, 500))
        assertTrue(FloatingCardAppearance.individualCloseZone(499.9f, 500))
        assertFalse(FloatingCardAppearance.individualCloseZone(500f, 500))
    }

    @Test fun shortIndividualCloseAlsoRequiresBottomFifth() {
        for (y in listOf(0f, 50f, 79.9f))
            assertFalse(FloatingCardAppearance.individualCloseZone(y, 100))
        assertTrue(FloatingCardAppearance.individualCloseZone(80f, 100))
        assertTrue(FloatingCardAppearance.individualCloseZone(99.9f, 100))
        assertFalse(FloatingCardAppearance.individualCloseZone(-1f, 100))
        assertFalse(FloatingCardAppearance.individualCloseZone(100f, 100))
        assertFalse(FloatingCardAppearance.individualCloseZone(0f, 0))
        assertFalse(FloatingCardAppearance.individualCloseZone(Float.NaN, 100))
    }

    @Test fun individualCloseTracksFingerAndReverses() {
        assertEquals(0f, FloatingCardAppearance.individualCloseProgress(-20f, 200f, 32f), 0f)
        assertEquals(.5f, FloatingCardAppearance.individualCloseProgress(100f, 200f, 32f), 0f)
        assertEquals(.25f, FloatingCardAppearance.individualCloseProgress(50f, 200f, 32f), 0f)
        assertEquals(1f, FloatingCardAppearance.individualCloseProgress(300f, 200f, 32f), 0f)
        assertEquals(.5f, FloatingCardAppearance.individualCloseProgress(16f, 0f, 32f), 0f)
    }

    @Test fun compactRevealOnlyExposesUncoveredStrip() {
        assertEquals(0f to 0f, FloatingCardAppearance.compactRevealSpan(320f, 0f, 0f))
        assertEquals(0f to 80f, FloatingCardAppearance.compactRevealSpan(320f, 80f, 80f))
        assertEquals(240f to 320f, FloatingCardAppearance.compactRevealSpan(320f, -80f, 240f))
        assertEquals(0f to 320f, FloatingCardAppearance.compactRevealSpan(320f, 400f, 400f))
        assertEquals(0f to 320f, FloatingCardAppearance.compactRevealSpan(320f, -400f, -80f))
        assertEquals(0f to 0f, FloatingCardAppearance.compactRevealSpan(0f, 10f, 10f))
    }
    @Test fun compactRevealReversesWithoutOvershoot() {
        for (dx in 320 downTo 1) {
            assertEquals(dx.toFloat(), FloatingCardAppearance.compactRevealSpan(
                320f, dx.toFloat(), dx.toFloat()).second, 0f)
        }
    }

    private fun radius(shape: Int, height: Int, expanded: Boolean = false, width: Int = 320) =
        FloatingCardAppearance.radius(shape, 22f, 30f, 36f, width, height, expanded)

    @Test fun classicPreservesExistingRadius() { assertEquals(22f, radius(0, 100), 0f) }
    @Test fun roundedUsesSofterCorners() { assertEquals(30f, radius(1, 100), 0f) }
    @Test fun pillTracksCompactHeight() { assertEquals(40f, radius(2, 80), 0f); assertEquals(28f, radius(2, 120), .001f) }
    @Test fun tallCollapsedPillHasBoundedCorners() { assertEquals(28f, radius(2, 280), .001f) }
    @Test fun compactPillRetainsCapsuleEnds() { assertEquals(24f, radius(2, 48), 0f); assertEquals(35.2f, radius(2, 96), .001f) }
    @Test fun expandedPillKeepsReadableCorners() { assertEquals(28f, radius(2, 400, true), .001f) }
    @Test fun radiusNeverExceedsHalfOfSmallestDimension() { assertEquals(10f, radius(2, 200, width = 20), 0f) }
    @Test fun adaptivePillAlignmentUsesActualContent() {
        assertFalse(FloatingCardAppearance.tallContent(false, 2, false))
        assertTrue(FloatingCardAppearance.tallContent(false, 3, false))
        assertTrue(FloatingCardAppearance.tallContent(false, 1, true))
        assertTrue(FloatingCardAppearance.tallContent(true, 0, false))
    }
    @Test fun fontsPreserveDefaultAndClampSettings() {
        assertEquals(15f, FloatingCardAppearance.font(15f, 15), 0f)
        assertEquals(12f, FloatingCardAppearance.font(15f, 1), 0f)
        assertEquals(22f, FloatingCardAppearance.font(15f, 80), 0f)
    }
    @Test fun liquidGlassPreviewMetricsAreIsolated() {
        for (shape in 0..3) {
            assertEquals(shape == 3, FloatingCardAppearance.compactGlass(true, shape, false))
            assertFalse(FloatingCardAppearance.compactGlass(true, shape, true))
            assertFalse(FloatingCardAppearance.compactGlass(false, shape, false))
            assertEquals(945,
                FloatingCardAppearance.panelWidth(1000, 940, false, shape))
            assertEquals(if (shape == 3) 0 else 6,
                FloatingCardAppearance.panelSidePadding(false, shape, 0))
            assertEquals(12, FloatingCardAppearance.panelSidePadding(false, shape, 12))
        }
        assertEquals(945, FloatingCardAppearance.panelWidth(1000, 940, true, 2))
        assertEquals(0, FloatingCardAppearance.panelSidePadding(true, 2, 0))
        assertEquals(14, FloatingCardAppearance.previewPadding(true, true, 18))
        assertEquals(13, FloatingCardAppearance.previewPadding(false, true, 12))
        assertEquals(42, FloatingCardAppearance.floatingIconSize(true, 28))
        assertEquals(42, FloatingCardAppearance.floatingIconSize(true, 36))
        assertEquals(28, FloatingCardAppearance.floatingIconSize(false, 28))
        assertEquals(70, FloatingCardAppearance.previewMinimumHeight(true))
        assertEquals(0, FloatingCardAppearance.previewMinimumHeight(false))
        assertEquals(18, FloatingCardAppearance.previewPadding(true, false, 18))
        assertEquals(12, FloatingCardAppearance.previewPadding(false, false, 12))
        assertEquals(2, FloatingCardAppearance.previewLines(true, 4))
        assertEquals(1, FloatingCardAppearance.previewLines(true, 1))
        assertEquals(Int.MAX_VALUE, FloatingCardAppearance.previewLines(false, Int.MAX_VALUE))
    }

    @Test fun glassFaceWidthExcludesShadowGutters() {
        for (screen in listOf(709, 1080, 1440)) {
            for (gutter in listOf(0, 12, 22, 48)) {
                val side = FloatingCardAppearance.glassSidePadding(screen, gutter)
                val window = FloatingCardAppearance.panelWidth(screen, screen - 48, false, 3, gutter)
                assertEquals(screen * 945 / 1000, window - 2 * side)
                assertTrue(window <= screen)
                for (shape in 0..3) {
                    assertEquals(screen * 945 / 1000, FloatingCardAppearance.panelWidth(screen, screen - 48, false, shape, gutter) - 2 * side)
                }
                assertEquals(screen * 945 / 1000, FloatingCardAppearance.panelWidth(screen, screen - 48, true, 2, gutter))
            }
        }
    }

    @Test fun glassHasRoundedCornersAndBoundedAlpha() {
        assertEquals(30f, radius(3, 100), 0f)
        assertEquals(10f, radius(3, 100, width = 20), 0f)
        assertEquals(244, FloatingCardAppearance.glassAlpha(-1))
        assertEquals(189, FloatingCardAppearance.glassAlpha(101))
        assertTrue(FloatingCardAppearance.glassAlpha(80) < FloatingCardAppearance.glassAlpha(20))
    }
    @Test fun customColourParsesOnlyOpaqueRgb() {
        assertEquals(0xA6D5FF, FloatingCardAppearance.rgb("#a6d5ff"))
        assertNull(FloatingCardAppearance.rgb("auto"))
        assertNull(FloatingCardAppearance.rgb("#10FFFFFF"))
        assertNull(FloatingCardAppearance.rgb("#XYZ123"))
        assertTrue(FloatingCardAppearance.lightText(0xFFFFFF))
        assertFalse(FloatingCardAppearance.lightText(0x000000))
    }
    @Test fun trueAlphaIncludesBothEndpoints() {
        assertEquals(0, FloatingCardAppearance.opacityAlpha(0))
        assertEquals(89, FloatingCardAppearance.opacityAlpha(35))
        assertEquals(128, FloatingCardAppearance.opacityAlpha(50))
        assertEquals(255, FloatingCardAppearance.opacityAlpha(100))
        assertEquals(0, FloatingCardAppearance.opacityAlpha(-1))
        assertEquals(255, FloatingCardAppearance.opacityAlpha(110))
    }
    @Test fun samsungSurfacePreservesOriginalDarkAndUsesIndependentAlpha() {
        assertEquals(0xFF2F2F2F.toInt(), FloatingCardAppearance.samsungSurface(0x2F2F2F, 100))
        assertEquals(0xFFF2F2F2.toInt(), FloatingCardAppearance.samsungSurface(0xF2F2F2, 100))
        assertEquals(0x80A6D5FF.toInt(), FloatingCardAppearance.samsungSurface(0xA6D5FF, 50))
        assertEquals(0x00F2F2F2, FloatingCardAppearance.samsungSurface(0xF2F2F2, 0))
    }

    @Test fun opacityMigrationAndFontAlpha() {
        assertEquals(85, FloatingCardAppearance.displayedOpacity(-1, 50))
        assertEquals(0, FloatingCardAppearance.displayedOpacity(0, 50))
        assertEquals(0x00ABCDEF, FloatingCardAppearance.withOpacity(0xFFABCDEF.toInt(), 0))
        assertEquals(0x80ABCDEF.toInt(), FloatingCardAppearance.withOpacity(0xFFABCDEF.toInt(), 50))
        assertEquals(0xFFABCDEF.toInt(), FloatingCardAppearance.withOpacity(0xFFABCDEF.toInt(), 100))
    }
    @Test fun customGradientKeepsRgbIndependentOfAlpha() {
        assertEquals(0x123456, FloatingCardAppearance.mixRgb(0x123456, 0xFFFFFF, 0))
        assertEquals(0xFFFFFF, FloatingCardAppearance.mixRgb(0x123456, 0xFFFFFF, 100))
        assertEquals(0x808080, FloatingCardAppearance.mixRgb(0, 0xFFFFFF, 50))
    }
    @Test fun swipeTiltIsSmallSymmetricAndOptional() {
        assertEquals(0f, FloatingCardAppearance.swipeTilt(100f, 300, 0), 0f)
        assertEquals(0f, FloatingCardAppearance.swipeTilt(100f, 0, 12), 0f)
        assertEquals(0f, FloatingCardAppearance.swipeTilt(Float.NaN, 300, 12), 0f)
        assertEquals(6f, FloatingCardAppearance.swipeTilt(500f, 300, 12), 0f)
        assertEquals(-6f, FloatingCardAppearance.swipeTilt(-500f, 300, 12), 0f)
        assertEquals(1.5f, FloatingCardAppearance.swipeTilt(75f, 300, 6), .001f)
    }
    @Test fun measuredHeightMorphHasFixedEndpointsAndNoOvershoot() {
        assertEquals(80, FloatingCardAppearance.morphHeight(80, 240, 300, 0f))
        assertEquals(160, FloatingCardAppearance.morphHeight(80, 240, 300, .5f))
        assertEquals(240, FloatingCardAppearance.morphHeight(80, 240, 300, 1f))
        assertEquals(160, FloatingCardAppearance.morphHeight(240, 80, 300, .5f))
        assertEquals(80, FloatingCardAppearance.morphHeight(240, 80, 300, 1.5f))
        assertEquals(200, FloatingCardAppearance.morphHeight(400, 250, 200, .5f))
        assertEquals(80, FloatingCardAppearance.morphHeight(240, 80, 300, Float.NaN))
    }
    @Test fun rowOffsetsStayInsideViewport() {
        assertEquals(0f, FloatingCardAppearance.boundedRowOffset(40f, 100, 100, 0, 200, 48f), 0f)
        assertEquals(-20f, FloatingCardAppearance.boundedRowOffset(-60f, 20, 100, 0, 200, 48f), 0f)
        assertEquals(48f, FloatingCardAppearance.boundedRowOffset(100f, 30, 100, 0, 300, 48f), 0f)
        assertEquals(0f, FloatingCardAppearance.boundedRowOffset(-10f, -10, 100, 0, 200, 48f), 0f)
        assertEquals(-8f, FloatingCardAppearance.arrivalOffset(100, 100, 0, 200, 8f), 0f)
        assertEquals(8f, FloatingCardAppearance.arrivalOffset(0, 100, 0, 200, 8f), 0f)
    }
    @Test fun pilePeekUsesAtMostTwoProgressivelyNarrowerLayers() {
        assertEquals(0, FloatingCardAppearance.pileLayers(0))
        assertEquals(0, FloatingCardAppearance.pilePeekHeight(1))
        assertEquals(1, FloatingCardAppearance.pileLayers(2))
        assertEquals(4, FloatingCardAppearance.pilePeekHeight(2))
        assertEquals(2, FloatingCardAppearance.pileLayers(3))
        assertEquals(7, FloatingCardAppearance.pilePeekHeight(3))
        assertEquals(7, FloatingCardAppearance.pilePeekHeight(100))
        assertTrue(FloatingCardAppearance.pileLayerInset(1) > FloatingCardAppearance.pileLayerInset(0))
        assertTrue(FloatingCardAppearance.pileLayerHeight(1) < FloatingCardAppearance.pileLayerHeight(0))
    }
    @Test fun shadowElevationAndGutterAreBoundedAndOptional() {
        assertEquals(0f, FloatingCardAppearance.shadowElevation(0), 0f)
        assertEquals(2f, FloatingCardAppearance.shadowElevation(6), 0f)
        assertEquals(4f, FloatingCardAppearance.shadowElevation(100), 0f)
        assertEquals(0, FloatingCardAppearance.shadowGutter(0))
        assertEquals(12, FloatingCardAppearance.shadowGutter(12))
    }
    @Test fun shadowCannotMakeFullyTransparentGlassOpaque() {
        assertEquals(0f, FloatingCardAppearance.shadowAlpha(12, 0), 0f)
        assertEquals(0f, FloatingCardAppearance.shadowAlpha(0, 255), 0f)
        assertEquals(.5f, FloatingCardAppearance.shadowAlpha(6, 255), 0f)
        assertEquals(1f, FloatingCardAppearance.shadowAlpha(20, 300), 0f)
    }
    @Test fun customBackgroundPreservesOpacityAndAutomaticFallback() {
        val fallback = 0x80203040.toInt()
        assertEquals(fallback, FloatingCardAppearance.surfaceColour(fallback, null))
        assertEquals(0x80FFFFFF.toInt(), FloatingCardAppearance.surfaceColour(fallback, 0xFFFFFF))
        assertEquals(0xFF000000.toInt(), FloatingCardAppearance.surfaceColour(0xFFFFFFFF.toInt(), 0))
    }
    @Test fun customWhiteRearCardsStayDistinct() {
        assertEquals(0xEDEDED, FloatingCardAppearance.customRearRgb(0xFFFFFF, 0))
        assertEquals(0xDBDBDB, FloatingCardAppearance.customRearRgb(0xFFFFFF, 1))
        assertTrue(FloatingCardAppearance.customRearRgb(0, 1) > FloatingCardAppearance.customRearRgb(0, 0))
    }
    @Test fun pillHasExtraPadding() { assertTrue(FloatingCardAppearance.padding(2) > FloatingCardAppearance.padding(0)) }
    @org.junit.Test
    fun samsungIconsMatchNativeInsetAndPreserveOtherStyles() {
        org.junit.Assert.assertEquals(44, FloatingCardAppearance.floatingIconSize(true, 36, true))
        org.junit.Assert.assertEquals(42, FloatingCardAppearance.floatingIconSize(true, 36, false))
        org.junit.Assert.assertEquals(36, FloatingCardAppearance.floatingIconSize(false, 36, false))
        org.junit.Assert.assertEquals(14, FloatingCardAppearance.floatingIconInset(true, 22))
        org.junit.Assert.assertEquals(22, FloatingCardAppearance.floatingIconInset(false, 22))
        org.junit.Assert.assertEquals(14, FloatingCardAppearance.floatingIconGap(true))
        org.junit.Assert.assertEquals(12, FloatingCardAppearance.floatingIconGap(false))
    }
    @org.junit.Test
    fun samsungRearLipsAreShallowerAndOtherStylesUnchanged() {
        org.junit.Assert.assertEquals(4, FloatingCardAppearance.pilePeekHeight(3, true))
        org.junit.Assert.assertEquals(7, FloatingCardAppearance.pilePeekHeight(3))
        org.junit.Assert.assertEquals(0, FloatingCardAppearance.pilePeekHeight(1, true))
        org.junit.Assert.assertEquals(8, FloatingCardAppearance.pileLayerInset(1, true))
    }

    @org.junit.Test
    fun soleGroupDisclosureIgnoresMediaAndSectionLabelsButNotOtherCards() {
        org.junit.Assert.assertEquals("app|x", FloatingGroupDisclosure.soleGroup(
            listOf("mp:active", "h:earlier", "as:app|x")))
        org.junit.Assert.assertEquals("new|x", FloatingGroupDisclosure.soleGroup(listOf("cs:new|x")))
        org.junit.Assert.assertNull(FloatingGroupDisclosure.soleGroup(listOf("as:app|x", "c:y")))
        org.junit.Assert.assertNull(FloatingGroupDisclosure.soleGroup(listOf("c:x")))
    }
    @org.junit.Test
    fun innerStackShadePreservesAlphaAndNormalCards() {
        val normal = 0x802F2F2F.toInt()
        org.junit.Assert.assertEquals(0x80282828.toInt(),
            FloatingCardAppearance.stackFaceColour(normal, true, 15))
        org.junit.Assert.assertEquals(normal, FloatingCardAppearance.stackFaceColour(normal, false, 15))
        org.junit.Assert.assertEquals(normal, FloatingCardAppearance.stackFaceColour(normal, true, 0))
        org.junit.Assert.assertEquals(0x801C1C1C.toInt(),
            FloatingCardAppearance.stackFaceColour(normal, true, 100))
    }
    @org.junit.Test
    fun customInnerGroupColourAndMovingMediaGap() {
        val normal = 0x802F2F2F.toInt()
        org.junit.Assert.assertEquals(0x80204060.toInt(), FloatingCardAppearance.stackFaceColour(normal, true, 0, 0x204060))
        org.junit.Assert.assertEquals(normal, FloatingCardAppearance.stackFaceColour(normal, false, 40, 0x204060))
        // 1x, 2x and 3x density: the original badge/card positions are
        // untouched, while both media gap paths equal the same pixel target.
        for (density in 1..3) {
            val badge = 18 * density
            val slot = 22 * density
            val margin = 8 * density
            val target = FloatingCardAppearance.mediaGapPixels(badge)
            org.junit.Assert.assertEquals((badge * 95 + 50) / 100, target)
            org.junit.Assert.assertEquals(target,
                FloatingCardAppearance.mediaSpacerPixels(badge, margin) + margin)
            org.junit.Assert.assertEquals(target,
                slot + margin + FloatingCardAppearance.mediaBadgeBottomMargin(badge, slot, margin))
        }
        org.junit.Assert.assertEquals(17, FloatingCardAppearance.mediaGapPixels(18))
        org.junit.Assert.assertEquals("mp:active", FloatingCardAppearance.mediaBadgePill(listOf("mp:active", "pile:count", "c:x", "c:y")))
        org.junit.Assert.assertEquals("ap:media", FloatingCardAppearance.mediaBadgePill(listOf("ap:media", "pile:count", "as:x")))
        org.junit.Assert.assertNull(FloatingCardAppearance.mediaBadgePill(listOf("ap:media", "pile:media-gap", "as:x")))
        org.junit.Assert.assertNull(FloatingCardAppearance.mediaBadgePill(listOf("pile:count", "c:x")))
        org.junit.Assert.assertEquals(listOf("h:earlier", "mp:active", "as:x", "c:y"),
            FloatingCardAppearance.mediaAdjacentOrder(listOf("mp:active", "h:earlier", "as:x", "c:y")))
        org.junit.Assert.assertEquals(listOf("ap:media", "c:x", "h:earlier", "as:y"),
            FloatingCardAppearance.mediaAdjacentOrder(listOf("ap:media", "c:x", "h:earlier", "as:y")))
        org.junit.Assert.assertEquals(listOf("h:running", "c:x"),
            FloatingCardAppearance.mediaAdjacentOrder(listOf("h:running", "c:x")))
    }
    @org.junit.Test
    fun upwardGroupCollapseDirectionAndSharedTravel() {
        org.junit.Assert.assertEquals(-1, FloatingInnerGroupTiming.closeDirection(-32f, 3f, 12f))
        org.junit.Assert.assertEquals(0, FloatingInnerGroupTiming.closeDirection(32f, 3f, 12f))
        org.junit.Assert.assertEquals(0, FloatingInnerGroupTiming.closeDirection(-20f, 30f, 12f))
        org.junit.Assert.assertEquals(0, FloatingInnerGroupTiming.closeDirection(-8f, 0f, 12f))
        val shrink = FloatingInnerGroupTiming.closeShrink(400f, 100f)
        org.junit.Assert.assertEquals(300f, shrink, 0.001f)
        org.junit.Assert.assertEquals(0.5f, FloatingInnerGroupTiming.progress(150f, shrink), 0.001f)
        org.junit.Assert.assertEquals(0f, FloatingInnerGroupTiming.closeShrink(100f, 120f), 0.001f)
        org.junit.Assert.assertTrue(FloatingInnerGroupTiming.keepOpen(true, false))
        org.junit.Assert.assertFalse(FloatingInnerGroupTiming.keepOpen(true, true))
    }
    @org.junit.Test
    fun distinctGroupSlotsAndConsistentContrastForOneUi() {
        val occupied = linkedSetOf<Int>()
        for (i in 0 until FloatingCardAppearance.GROUP_COLOUR_SLOTS) {
            val slot = FloatingCardAppearance.groupSlot("group:$i", occupied)
            org.junit.Assert.assertTrue(occupied.add(slot))
        }
        for (lightForeground in listOf(true, false)) {
            val base = if (lightForeground) 0x2F2F2F else 0xF2F2F2
            val colours = occupied.map { slot ->
                FloatingCardAppearance.groupRgb(2, slot, base, lightForeground, 15, "app.example")!!
            }
            org.junit.Assert.assertEquals(colours.size, colours.toSet().size)
            org.junit.Assert.assertTrue(colours.all { FloatingCardAppearance.lightText(it) != lightForeground })
            for (style in 1..5) {
                val rgb = FloatingCardAppearance.groupRgb(style, 3, base, lightForeground, 15, "app.example")!!
                val surface = FloatingCardAppearance.surfaceColour(0x802F2F2F.toInt(), rgb)
                org.junit.Assert.assertEquals(128, surface ushr 24)
            }
        }
        org.junit.Assert.assertNull(FloatingCardAppearance.groupRgb(0, 1, 0x2F2F2F, true, 15, "app.example"))
    }
    @org.junit.Test
    fun vibrantGroupPaletteKeepsDistinctHuesAndReadableForeground() {
        for (lightForeground in listOf(true, false)) {
            val base = if (lightForeground) 0x2F2F2F else 0xF2F2F2
            val colours = (0 until FloatingCardAppearance.GROUP_COLOUR_SLOTS).map { slot ->
                FloatingCardAppearance.groupRgb(5, slot, base, lightForeground, 15, "app.example")!!
            }
            org.junit.Assert.assertEquals(colours.size, colours.toSet().size)
            org.junit.Assert.assertTrue(colours.all { FloatingCardAppearance.lightText(it) != lightForeground })
            org.junit.Assert.assertTrue(colours.all { rgb ->
                val channels = listOf((rgb shr 16) and 255, (rgb shr 8) and 255, rgb and 255)
                channels.maxOrNull()!! - channels.minOrNull()!! >= 45
            })
        }
    }
    @org.junit.Test
    fun centerCollapseZonesAndDownwardOpen() {
        for (width in listOf(100f, 360f, 720f)) {
            org.junit.Assert.assertFalse(FloatingInnerGroupTiming.centerSwipe(width * 0.2f, width))
            org.junit.Assert.assertTrue(FloatingInnerGroupTiming.centerSwipe(width * 0.25f, width))
            org.junit.Assert.assertTrue(FloatingInnerGroupTiming.centerSwipe(width * 0.29f, width))
            org.junit.Assert.assertTrue(FloatingInnerGroupTiming.centerSwipe(width * 0.31f, width))
            org.junit.Assert.assertTrue(FloatingInnerGroupTiming.centerSwipe(width * 0.5f, width))
            org.junit.Assert.assertTrue(FloatingInnerGroupTiming.centerSwipe(width * 0.69f, width))
            org.junit.Assert.assertTrue(FloatingInnerGroupTiming.centerSwipe(width * 0.71f, width))
            org.junit.Assert.assertTrue(FloatingInnerGroupTiming.centerSwipe(width * 0.75f, width))
            org.junit.Assert.assertFalse(FloatingInnerGroupTiming.centerSwipe(width * 0.8f, width))
        }
        org.junit.Assert.assertFalse(FloatingInnerGroupTiming.centerSwipe(0f, 0f))
        org.junit.Assert.assertTrue(FloatingInnerGroupTiming.centerSwipe(25f, 100f))
        org.junit.Assert.assertFalse(FloatingInnerGroupTiming.centerSwipe(24f, 100f))
        org.junit.Assert.assertTrue(FloatingInnerGroupTiming.centerSwipe(75f, 100f))
        org.junit.Assert.assertFalse(FloatingInnerGroupTiming.centerSwipe(76f, 100f))
        org.junit.Assert.assertEquals(1, FloatingInnerGroupTiming.openDownDirection(32f, 3f, 12f))
        org.junit.Assert.assertEquals(0, FloatingInnerGroupTiming.openDownDirection(-32f, 3f, 12f))
        org.junit.Assert.assertEquals(0, FloatingInnerGroupTiming.openDownDirection(32f, 30f, 12f))
    }
    @org.junit.Test
    fun everyOpenGroupCardCanOwnClosingSwipe() {
        org.junit.Assert.assertEquals(listOf("c:a", "m:b", "cs:c", "as:d", "c:e"),
            FloatingGroupDisclosure.swipeMembers(listOf("sh:x", "c:a", "m:b", "cs:c", "as:d", "c:e", "mp:active", "pile:media-gap")))
    }
    @org.junit.Test
    fun longMainFoldFaceShrinksAndFadesActionsOnSameClock() {
        val full = 480
        val compact = 104
        val bottom = 800f
        val destination = FloatingCascadeTiming.foldFaceTop(0f, bottom, compact, 20)
        val heights = (0..20).map { frame ->
            val p = frame / 20f
            val h = FloatingCascadeTiming.foldFaceHeight(full, compact, p)
            val y = FloatingCascadeTiming.foldRowTop(220f, destination, bottom, h, p)
            org.junit.Assert.assertTrue(y + h <= bottom + .01f)
            org.junit.Assert.assertEquals(1f - p, FloatingCascadeTiming.foldActionAlpha(p), .001f)
            h
        }
        org.junit.Assert.assertEquals(full, heights.first())
        org.junit.Assert.assertEquals(compact, heights.last())
        org.junit.Assert.assertTrue(heights.zipWithNext().all { (a, b) -> a > b })
        org.junit.Assert.assertEquals(destination,
            FloatingCascadeTiming.foldRowTop(220f, destination, bottom, compact, 1f), .001f)
        // Reversal uses the same clock and restores the original live height.
        org.junit.Assert.assertEquals(full, FloatingCascadeTiming.foldFaceHeight(full, compact, 0f))
        org.junit.Assert.assertEquals(1f, FloatingCascadeTiming.foldActionAlpha(0f), .001f)
    }
    @org.junit.Test
    fun innerGroupExpandedFacesFollowExistingReversibleProgress() {
        val openExtent = 720f
        val foldedExtent = 120f
        val travel = FloatingInnerGroupTiming.closeShrink(openExtent, foldedExtent)
        val distances = listOf(0f, 150f, 300f, 150f, 0f, 600f)
        val heights = distances.map { distance ->
            val p = FloatingInnerGroupTiming.progress(distance, travel)
            // An expanded member and an ordinary compact member share the clock.
            org.junit.Assert.assertEquals(96, FloatingCascadeTiming.foldFaceHeight(96, 96, p))
            org.junit.Assert.assertEquals(1f - p, FloatingCascadeTiming.foldActionAlpha(p), .001f)
            FloatingCascadeTiming.foldFaceHeight(480, 96, p)
        }
        org.junit.Assert.assertEquals(listOf(480, 384, 288, 384, 480, 96), heights)
        org.junit.Assert.assertEquals(600f, travel, .001f)
    }
    @org.junit.Test
    fun foldedFaceRevealGrowsWithoutAnInitialFullHeightFrame() {
        val compact = 96
        val expanded = 480
        val frames = (0..20).map { frame ->
            FloatingCardAppearance.morphHeight(compact, expanded, 600, frame / 20f)
        }
        org.junit.Assert.assertEquals(compact, frames.first())
        org.junit.Assert.assertEquals(expanded, frames.last())
        org.junit.Assert.assertTrue(frames.zipWithNext().all { (a, b) -> a < b })
    }
    @org.junit.Test
    fun individualTapCloseKeepsLiveHeightAndActionsOnOneClock() {
        val expanded = 480
        val compact = 96
        val heights = (0..20).map { frame ->
            val p = frame / 20f
            org.junit.Assert.assertEquals(1f - p, FloatingCascadeTiming.foldActionAlpha(p), .001f)
            FloatingCardAppearance.morphHeight(expanded, compact, 600, p)
        }
        org.junit.Assert.assertEquals(expanded, heights.first())
        org.junit.Assert.assertEquals(compact, heights.last())
        org.junit.Assert.assertTrue(heights.zipWithNext().all { (a, b) -> a > b })
    }
    @org.junit.Test
    fun individualContentMotionIsReversibleAndBounded() {
        val frames = (0..20).map { frame ->
            FloatingCardAppearance.individualContentOffset(384, 12, 32, frame / 20f)
        }
        org.junit.Assert.assertEquals(32f, frames.first(), .001f)
        org.junit.Assert.assertEquals(0f, frames.last(), .001f)
        org.junit.Assert.assertTrue(frames.zipWithNext().all { (a, b) -> a > b })
        org.junit.Assert.assertEquals(12f,
            FloatingCardAppearance.individualContentOffset(0, 12, 32, 0f), .001f)
        org.junit.Assert.assertEquals(16f,
            FloatingCardAppearance.individualContentOffset(384, 12, 32, .5f), .001f)
        // At every opening or reversed closing frame the body must remain
        // below the header, even when their untransformed edges touch.
        for (travel in listOf(0, 1, 12, 32, 384)) {
            for (step in 0..100) {
                val offset = FloatingCardAppearance.individualContentOffset(travel, 12, 32, step / 100f)
                org.junit.Assert.assertTrue(offset in 0f..32f)
            }
        }
    }
    @org.junit.Test
    fun closingTextMovesDirectlyToCompactPositionsAndReverses() {
        for ((start, end) in listOf(52f to 18f, 118f to 48f, 24f to 32f)) {
            val frames = (0..100).map {
                FloatingCardAppearance.closingTextPosition(start, end, it / 100f)
            }
            org.junit.Assert.assertEquals(start, frames.first(), .001f)
            org.junit.Assert.assertEquals(end, frames.last(), .001f)
            org.junit.Assert.assertTrue(frames.all { it in minOf(start, end)..maxOf(start, end) })
            org.junit.Assert.assertTrue(frames.zipWithNext().all { (a,b) ->
                if (start >= end) a >= b else a <= b
            })
        }
        val body = (0..100).map {
            val p = it / 100f
            val headerBottom = FloatingCardAppearance.closingTextPosition(90f, 35f, p)
            FloatingCardAppearance.closingBodyTop(100f, 40f, headerBottom, p).also { y ->
                org.junit.Assert.assertTrue(y >= headerBottom)
            }
        }
        org.junit.Assert.assertEquals(100f, body.first(), .001f)
        org.junit.Assert.assertEquals(40f, body.last(), .001f)
        org.junit.Assert.assertTrue(body.zipWithNext().all { (a,b) -> a >= b })
    }

    @org.junit.Test
    fun closingBodyHorizontalOffsetSupportsBothParagraphDirections() {
        for (delta in listOf(-10f, -6f, 0f, 6f, 10f)) {
            val offsets = (0..100).map {
                FloatingCardAppearance.closingTextPosition(0f, delta, it / 100f)
            }
            org.junit.Assert.assertEquals(0f, offsets.first(), .001f)
            org.junit.Assert.assertEquals(delta, offsets.last(), .001f)
            org.junit.Assert.assertTrue(offsets.all { it in minOf(0f, delta)..maxOf(0f, delta) })
            org.junit.Assert.assertTrue(offsets.zipWithNext().all { (a,b) ->
                if (delta < 0f) a >= b else a <= b
            })
        }
    }

    @org.junit.Test
    fun closingIconTracksCompactPositionInEitherVerticalDirection() {
        for ((start, end) in listOf(12f to 32f, 42f to 14f, 20f to 20f)) {
            val frames = (0..100).map {
                FloatingCardAppearance.closingTextPosition(start, end, it / 100f)
            }
            org.junit.Assert.assertEquals(start, frames.first(), .001f)
            org.junit.Assert.assertEquals(end, frames.last(), .001f)
            org.junit.Assert.assertTrue(frames.zipWithNext().all { (a,b) ->
                if (end < start) a >= b else a <= b
            })
        }
    }

    @org.junit.Test
    fun openingIconKeepsFoldedPositionUntilExistingProgressAdvances() {
        for ((compact, expanded) in listOf(32f to 12f, 12f to 32f, 20f to 20f)) {
            fun translation(progress: Float) =
                FloatingCardAppearance.closingTextPosition(compact, expanded, progress) - expanded
            org.junit.Assert.assertEquals(compact, expanded + translation(0f), .001f)
            org.junit.Assert.assertEquals((compact + expanded) / 2f,
                expanded + translation(.5f), .001f)
            org.junit.Assert.assertEquals(0f, translation(1f), .001f)
            val forward = (0..100).map { translation(it / 100f) }
            org.junit.Assert.assertTrue(forward.zipWithNext().all { (a, b) ->
                if (expanded < compact) a >= b else a <= b
            })
            org.junit.Assert.assertEquals(0f, translation(1.1f), .001f)
            org.junit.Assert.assertEquals(translation(0f), translation(-.1f), .001f)
        }
    }

    @Test fun shapeMotionKeepsEveryStyleEndpointAndIsReversible() {
        for (shape in 0..3) {
            val compact = radius(shape, 80)
            val expanded = radius(shape, 320, true)
            assertEquals(compact, FloatingCardAppearance.morphRadius(compact, expanded, 0f, 320, 80), .001f)
            assertEquals(expanded, FloatingCardAppearance.morphRadius(compact, expanded, 1f, 320, 320), .001f)
            assertEquals(expanded, FloatingCardAppearance.morphRadius(expanded, compact, 0f, 320, 320), .001f)
            assertEquals(compact, FloatingCardAppearance.morphRadius(expanded, compact, 1f, 320, 80), .001f)
            for (step in 0..100) {
                val p = step / 100f
                val h = (80 + 240 * p).toInt()
                val opening = FloatingCardAppearance.morphRadius(compact, expanded, p, 320, h)
                assertEquals(opening, FloatingCardAppearance.morphRadius(expanded, compact, 1f-p, 320, h), .001f)
                assertTrue(opening in 0f..(h / 2f))
            }
        }
    }

    @Test fun pillCornerChangesGraduallyInsteadOfAtTheFinalBind() {
        val start = radius(2, 320, true)
        val end = radius(2, 80)
        val closing = (0..100).map {
            FloatingCardAppearance.morphRadius(start, end, it / 100f, 320, 320 - 240 * it / 100)
        }
        assertEquals(28f, closing.first(), .001f)
        assertEquals(34f, closing[50], .001f)
        assertEquals(40f, closing.last(), .001f)
        assertTrue(closing.zipWithNext().all { (a,b) -> a <= b && b-a < .13f })
        assertEquals(10f, FloatingCardAppearance.morphRadius(start, end, .5f, 320, 20), .001f)
    }

    @Test fun groupOpeningFaceAndHeaderShareReversibleProgress() {
        val frames = (0..100).map {
            val p = it / 100f
            FloatingCardAppearance.morphHeight(72, 248, 248, p)
        }
        assertEquals(72, frames.first())
        assertEquals(160, frames[50])
        assertEquals(248, frames.last())
        assertTrue(frames.zipWithNext().all { (a, b) -> b >= a && b - a <= 2 })
        assertEquals(116, FloatingCardAppearance.morphHeight(72, 248, 248, .25f))
    }

}
