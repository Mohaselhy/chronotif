// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

internal object FloatingCardAppearance {
    fun padding(shape: Int): Int = when (shape) { 1, 3 -> 18; 2 -> 22; else -> 14 }
    // Compact preview metrics only; expanded details and other styles retain their sizing.
    fun compactGlass(floating: Boolean, shape: Int, expanded: Boolean): Boolean =
        floating && shape == 3 && !expanded
    fun previewPadding(horizontal: Boolean, glass: Boolean, original: Int): Int =
        if (glass) (if (horizontal) 14 else 13) else original
    fun previewMinimumHeight(collapsedFloating: Boolean): Int = if (collapsedFloating) 70 else 0
    fun floatingIconSize(floating: Boolean, original: Int, samsung: Boolean = false): Int =
        if (floating && samsung) 44 else if (floating) 42 else original
    fun floatingIconInset(samsung: Boolean, original: Int): Int = if (samsung) 14 else original
    fun floatingIconGap(samsung: Boolean): Int = if (samsung) 14 else 12
    fun previewLines(glass: Boolean, original: Int): Int = if (glass) minOf(original, 2) else original
    // The target is the visible card face, not the shadow-padded window.
    fun glassSidePadding(screen: Int, shadowPx: Int): Int =
        minOf(shadowPx.coerceAtLeast(0), (screen - screen * 945 / 1000).coerceAtLeast(0) / 2)
    fun panelWidth(screen: Int, original: Int, samsung: Boolean, shape: Int, shadowPx: Int = 0): Int =
        when {
            samsung -> screen * 945 / 1000
            else -> screen * 945 / 1000 + 2 * glassSidePadding(screen, shadowPx)
        }
    fun panelSidePadding(samsung: Boolean, shape: Int, shadow: Int): Int =
        if (samsung) 0 else if (shape == 3) shadow else maxOf(6, shadow)
    fun font(base: Float, size: Int): Float = (base + size.coerceIn(12, 22) - 15).coerceAtLeast(10f)

    fun rgb(value: String): Int? = value.takeIf { it.matches(Regex("#[0-9a-fA-F]{6}")) }
        ?.substring(1)?.toIntOrNull(16)

    fun lightText(rgb: Int): Boolean =
        299 * ((rgb shr 16) and 255) + 587 * ((rgb shr 8) and 255) + 114 * (rgb and 255) >= 140000

    /** A bounded translucent surface, never completely transparent. */
    fun glassAlpha(intensity: Int): Int = 244 - intensity.coerceIn(0, 100) * 55 / 100

    /** True alpha, with exact transparent and opaque endpoints. */
    fun opacityAlpha(percent: Int): Int = (percent.coerceIn(0, 100) * 255 + 50) / 100

    fun withOpacity(colour: Int, percent: Int): Int =
        (((colour ushr 24) * percent.coerceIn(0, 100) + 50) / 100 shl 24) or (colour and 0xFFFFFF)

    fun displayedOpacity(override: Int, legacyIntensity: Int): Int =
        if (override >= 0) override.coerceIn(0, 100) else (glassAlpha(legacyIntensity) * 100 + 127) / 255

    /** Samsung-style surface uses its own absolute opacity, independent of the main panel. */
    fun samsungSurface(rgb: Int, opacity: Int): Int =
        (opacityAlpha(opacity) shl 24) or (rgb and 0xFFFFFF)

    /** Only inner group faces are shaded; keep RGB selection and alpha independent. */
    fun stackFaceColour(colour: Int, grouped: Boolean, darkness: Int, customRgb: Int? = null): Int =
        if (!grouped) colour else (colour and 0xFF000000.toInt()) or
            mixRgb(customRgb ?: colour, 0, darkness.coerceIn(0, 40))

    // Stable palette slots. A session assigns unused slots before recycling them.
    const val GROUP_COLOUR_SLOTS = 12
    private val mutedDark = intArrayOf(0x30483E, 0x303E54, 0x48384E, 0x51402F,
        0x2F474D, 0x50383B, 0x414833, 0x393B59, 0x4D3E50, 0x4D4634, 0x334C49, 0x4D3A32)
    private val mutedLight = intArrayOf(0xB9CEC3, 0xBDC9DF, 0xCEBFD4, 0xD8C8B6,
        0xB9CDD0, 0xD7BDBF, 0xC8CEB5, 0xC4C4DF, 0xD0BED2, 0xD2CBB4, 0xB9D0CB, 0xD5C1B7)

    private val vibrantDark = intArrayOf(0x12764D, 0x245BB2, 0x783CA0, 0xA14D1B,
        0x087D88, 0xAE3454, 0x637D19, 0x4A46B3, 0x9A3687, 0x93711A, 0x137D69, 0xAA4531)
    private val vibrantLight = intArrayOf(0x80DDB0, 0x98BDFF, 0xD4ABF4, 0xFFC18B,
        0x84DDE7, 0xFFA8BE, 0xC8E68A, 0xB7B3FF, 0xF2A6DF, 0xF5D77E, 0x86E0CB, 0xFFAC99)

    fun groupSlot(id: String, occupied: Set<Int>): Int {
        val preferred = Math.floorMod(id.hashCode(), GROUP_COLOUR_SLOTS)
        return (0 until GROUP_COLOUR_SLOTS).map { (preferred + it) % GROUP_COLOUR_SLOTS }
            .firstOrNull { it !in occupied } ?: preferred
    }

    /** One hue per group, shared by its folded face and all disclosed rows.
     * Choose a light/dark family compatible with the existing text colour;
     * opacity is not touched. Original style leaves the prior surface intact. */
    fun groupRgb(style: Int, slot: Int, base: Int, lightForeground: Boolean,
        darkness: Int, packageName: String): Int? {
        if (style !in 1..5) return null
        val i = Math.floorMod(slot, GROUP_COLOUR_SLOTS)
        val family = if (lightForeground) mutedDark else mutedLight
        val target = when (style) {
            1 -> {
                val level = if (lightForeground) 32 + i * 3 else 185 + i * 4
                (level shl 16) or (level shl 8) or level
            }
            3 -> mixRgb(family[i], 0xFFFFFF, if (lightForeground) 12 else 35)
            4 -> {
                val pkg = packageName.lowercase(java.util.Locale.ROOT)
                val hue = when {
                    "whatsapp" in pkg -> 0
                    "clearsms" in pkg -> 1
                    "gmail" in pkg || "google.android.gm" in pkg -> 5
                    "telegram" in pkg -> 4
                    "outlook" in pkg -> 7
                    "youtube" in pkg -> 5
                    else -> i
                }
                mixRgb(family[hue], family[i], 20)
            }
            5 -> if (lightForeground) vibrantDark[i] else vibrantLight[i]
            else -> family[i]
        }
        // Vibrant mode deliberately bypasses the muted palette's dark
        // luminance ceiling, while retaining the selected darkness and alpha.
        if (style == 5) {
            val vibrant = mixRgb(target, 0, darkness.coerceIn(0, 40) / 3)
            return if (!lightForeground && !lightText(vibrant)) mixRgb(vibrant, 0xFFFFFF, 25) else vibrant
        }
        // Use the configured group surface as a secondary influence, not a
        // replacement for the palette; maintain contrast even on custom bases.
        val compatibleBase = if (lightText(base) == lightForeground) target else base
        val shade = mixRgb(target, compatibleBase, 20)
        val shaded = mixRgb(shade, 0, darkness.coerceIn(0, 40) / 3)
        if (!lightForeground || lightText(base)) return shaded
        // A dark One UI group should be visibly darker than its ungrouped
        // base wherever that is possible, but never crush all hues to black.
        fun luminance(rgb: Int): Int =
            (299 * ((rgb shr 16) and 255) + 587 * ((rgb shr 8) and 255) + 114 * (rgb and 255)) / 1000
        val baseLevel = luminance(base)
        val ceiling = (baseLevel * (100 - darkness.coerceIn(0, 40)) / 100).coerceAtLeast(24)
        val level = luminance(shaded)
        return if (level <= ceiling) shaded else mixRgb(shaded, 0, (100 - ceiling * 100 / level))
    }

    /** Override RGB without changing the existing card opacity. */
    fun surfaceColour(fallback: Int, custom: Int?): Int =
        if (custom == null) fallback else (fallback and 0xFF000000.toInt()) or (custom and 0xFFFFFF)

    /** On white/light surfaces, darker rear tints keep the thin layers visible. */
    fun customRearRgb(rgb: Int, layer: Int): Int = if (lightText(rgb))
        mixRgb(rgb, 0, if (layer == 0) 7 else 14)
        else mixRgb(rgb, 0xFFFFFF, if (layer == 0) 15 else 25)

    /** RGB-only gradient shading. Alpha is applied independently to every stop. */
    fun mixRgb(rgb: Int, target: Int, percent: Int): Int {
        val p = percent.coerceIn(0, 100)
        fun channel(shift: Int) = (((rgb shr shift) and 255) * (100 - p) +
            ((target shr shift) and 255) * p + 50) / 100
        return (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    /** Every expanded individual reserves the upper four fifths for
     * ordinary scrolling. Only a fresh bottom-edge touch can minimize it. */
    fun individualCloseZone(localY: Float, cardHeight: Int): Boolean {
        if (cardHeight <= 0 || !localY.isFinite() || localY < 0f || localY >= cardHeight) return false
        return localY >= cardHeight * .8f
    }

    /** Measured row contracts one pixel per upward finger pixel; a
     * face-only close still has a useful minimum interactive travel. */
    fun individualCloseProgress(distance: Float, heightDelta: Float, minimumTravel: Float): Float {
        if (!distance.isFinite() || !heightDelta.isFinite() || !minimumTravel.isFinite()) return 0f
        return (distance / maxOf(heightDelta, minimumTravel, 1f)).coerceIn(0f, 1f)
    }

    /** Exposed horizontal strip in the original stationary card coordinates.
     * The moving edge already includes the live matrix/tilt. */
    fun compactRevealSpan(width: Float, displacement: Float, movingEdge: Float): Pair<Float, Float> {
        if (width <= 0f || !width.isFinite() || !displacement.isFinite() ||
            !movingEdge.isFinite() || displacement == 0f) return 0f to 0f
        val edge = movingEdge.coerceIn(0f, width)
        return if (displacement > 0f) 0f to edge else edge to width
    }

    /** Keep camera rotation small and proportional to the visible horizontal displacement. */
    fun swipeTilt(displacement: Float, width: Int, depth: Int): Float {
        if (width <= 0 || !displacement.isFinite()) return 0f
        return (displacement / width * 2f).coerceIn(-1f, 1f) * depth.coerceIn(0, 12) * .5f
    }

    /** Bounded native elevation; allow a soft fade within a small reserved gutter. */
    fun shadowElevation(depth: Int): Float = depth.coerceIn(0, 12) / 3f

    fun shadowGutter(depth: Int): Int = if (depth > 0) 12 else 0

    /** Two restrained rear layers at most; a single card needs none. */
    const val OUTER_BADGE_SIZE = 18
    const val OUTER_BADGE_GAP = 4
    // 95% of the 18dp count badge = 17.1dp, rounded once to a real pixel.
    fun mediaGapPixels(badgePixels: Int): Int = (badgePixels * 95 + 50) / 100

    fun mediaSpacerPixels(badgePixels: Int, cardMarginPixels: Int): Int =
        (mediaGapPixels(badgePixels) - cardMarginPixels).coerceAtLeast(0)

    fun mediaBadgeBottomMargin(badgePixels: Int, badgeSlotPixels: Int, cardMarginPixels: Int): Int =
        mediaGapPixels(badgePixels) - badgeSlotPixels - cardMarginPixels

    /** Only a compact pill followed by the original count slot overlaps the
     * unused right side of the slot. Neither the count nor card moves. */
    fun mediaBadgePill(ids: List<String>): String? {
        for (i in 2 until ids.size) {
            val media = ids[i - 2]
            if ((media.startsWith("mp:") || media.startsWith("ap:")) &&
                ids[i - 1] == "pile:count" && notificationFace(ids[i]) &&
                ids[i] != "m:access") return media
        }
        return null
    }

    fun notificationFace(id: String): Boolean =
        id.startsWith("c:") || id.startsWith("m:") ||
            id.startsWith("as:") || id.startsWith("cs:")

    /** Move the media row only if a leading label separates it from the
     * first card; keep every non-media row in its original order. */
    fun mediaAdjacentOrder(ids: List<String>): List<String> {
        val media = ids.firstOrNull { it.startsWith("mp:") || it.startsWith("ap:") } ?: return ids
        val first = ids.firstOrNull { notificationFace(it) } ?: return ids
        val result = ids.toMutableList()
        result.remove(media)
        result.add(result.indexOf(first), media)
        return result
    }
    fun separateIconPill(hasMedia: Boolean, mediaBelow: Boolean, iconsBelow: Boolean): Boolean =
        if (hasMedia) iconsBelow != mediaBelow else iconsBelow

    fun positionedPills(ids: List<String>, mediaBelow: Boolean, iconsBelow: Boolean,
        separateIcons: Boolean): List<String> {
        val result = ids.toMutableList()
        val media = result.firstOrNull { it.startsWith("mp:") || it.startsWith("ap:") }
        if (media != null && mediaBelow) {
            result.remove(media)
            result.add(media)
        }
        if (separateIcons) {
            if (iconsBelow) result.add("pile:icons") else result.add(0, "pile:icons")
        }
        return result
    }
    fun centerInk(center: Float, low: Int, high: Int): Float = center - (low + high) / 2f
    fun showOuterCountBadge(count: Int): Boolean = count > 1
    fun outerBadgeTextSize(count: Int): Float = when {
        count < 10 -> 11f
        count < 100 -> 9f
        count < 1000 -> 7f
        else -> 6f
    }

    fun pileLayers(count: Int): Int = (count.coerceIn(1, 3) - 1)
    fun pileLayerHeight(layer: Int, samsung: Boolean = false): Int =
        if (samsung) 2 else if (layer == 0) 4 else 3
    fun pileLayerInset(layer: Int, samsung: Boolean = false): Int =
        if (samsung) (if (layer == 0) 4 else 8) else if (layer == 0) 2 else 5
    fun pilePeekHeight(count: Int, samsung: Boolean = false): Int =
        (0 until pileLayers(count)).sumOf { pileLayerHeight(it, samsung) }

    // Outer floating pile only; leave app/conversation groups unchanged.
    fun outerPilePeekHeight(count: Int): Int = if (count > 1) 6 else 0

    fun outerPileColour(colour: Int): Int =
        (colour and 0xFF000000.toInt()) or mixRgb(colour, 0xFFFFFF, 10)

    fun shadowAlpha(depth: Int, surfaceAlpha: Int): Float =
        depth.coerceIn(0, 12) / 12f * surfaceAlpha.coerceIn(0, 255) / 255f

    /** Move expanded details and actions together on the content side of
     * the header. An upward (negative) local translation crosses the sender
     * and timestamp because the detail row starts directly below them.
     * Reveal from below, keeping the same height clock and original opacity. */
    fun individualContentOffset(travel: Int, minimum: Int, maximum: Int, visible: Float): Float {
        val cap = maximum.coerceAtLeast(0)
        val distance = travel.coerceIn(minimum.coerceIn(0, cap), cap)
        return distance * (1f - visible.coerceIn(0f, 1f))
    }

    /** Closing-only interpolation between the real expanded and compact
     * content positions. No overshoot, and reverse drags use the same path. */
    fun closingTextPosition(start: Float, target: Float, progress: Float): Float =
        start + (target - start) * progress.coerceIn(0f, 1f)

    /** Reveal the app label without painting across the moving sender title. */
    fun openingLabelHeight(labelHeight: Int, titleGap: Float, progress: Float): Int {
        val h = labelHeight.coerceAtLeast(0)
        val p = progress.coerceIn(0f, 1f)
        return kotlin.math.floor(minOf(h * p, titleGap.coerceAtLeast(0f), h.toFloat())).toInt()
    }

    /** The body cannot travel through the still-visible header. */
    fun closingBodyTop(start: Float, target: Float, headerBottom: Float, progress: Float): Float =
        maxOf(headerBottom, closingTextPosition(start, target, progress))

    /** Interpolate physical height without overshoot or leaving the safe viewport. */
    fun morphHeight(start: Int, target: Int, cap: Int, fraction: Float): Int {
        val limit = cap.coerceAtLeast(1)
        val a = start.coerceIn(1, limit)
        val b = target.coerceIn(1, limit)
        val p = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 1f
        return kotlin.math.round(a + (b - a) * p).toInt().coerceIn(1, limit)
    }

    /** Avoid moving the row farther outside the bounded lock screen viewport. */
    fun boundedRowOffset(desired: Float, y: Int, height: Int, top: Int, bottom: Int, limit: Float): Float {
        if (!desired.isFinite() || height <= 0 || bottom <= top || limit <= 0f) return 0f
        val low = maxOf(-limit, minOf(0f, (top - y).toFloat()))
        val high = minOf(limit, maxOf(0f, (bottom - y - height).toFloat()))
        return desired.coerceIn(low, high)
    }

    fun arrivalOffset(y: Int, height: Int, top: Int, bottom: Int, distance: Float): Float {
        val above = (y - top).coerceAtLeast(0)
        val below = (bottom - y - height).coerceAtLeast(0)
        return if (above >= below) -minOf(distance, above.toFloat()) else minOf(distance, below.toFloat())
    }

    /** Use measured content, not character count, for wrapped text and font sizes. */
    fun tallContent(expanded: Boolean, bodyLines: Int, extraLines: Boolean): Boolean =
        expanded || bodyLines >= 3 || extraLines

    /** Radius in pixels. Keep short capsules, but cap tall collapsed cards as well as expanded cards. */
    /** Interpolate actual endpoint curvature, bounded by the live drawing face. */
    fun morphRadius(start: Float, target: Float, progress: Float, width: Int, height: Int): Float {
        val p = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 1f
        val radius = start + (target - start) * p
        val half = if (width > 0 && height > 0) minOf(width, height) / 2f else maxOf(start, target)
        return radius.coerceIn(0f, half.coerceAtLeast(0f))
    }

    fun radius(shape: Int, classic: Float, rounded: Float, expandedPill: Float,
        width: Int, height: Int, expanded: Boolean): Float {
        val half = if (width > 0 && height > 0) minOf(width, height) / 2f else expandedPill
        val requested = when (shape) {
            1, 3 -> rounded
            2 -> {
                // 80dp or less is a capsule; smoothly move to 28dp by 120dp.
                val shortHeight = expandedPill * 80f / 36f
                val tallHeight = expandedPill * 120f / 36f
                val tallRadius = expandedPill * 28f / 36f
                val fraction = ((height - shortHeight) / (tallHeight - shortHeight)).coerceIn(0f, 1f)
                if (expanded) tallRadius
                else if (height <= shortHeight) half
                else minOf(half, shortHeight / 2f + (tallRadius - shortHeight / 2f) * fraction)
            }
            else -> classic
        }
        return minOf(requested, half).coerceAtLeast(0f)
    }
}
