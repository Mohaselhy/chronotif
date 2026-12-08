// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.TextView
import app.chronotif.Prefs
import app.chronotif.R
import app.chronotif.core.Appearance
import app.chronotif.core.RelTime
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.roundToInt

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
fun View.dp(v: Int): Int = context.dp(v)

/**
 * Colours for cards floating over a dimmed/blurred backdrop, following light/dark mode.
 * [overBlur] is whether a blur lies behind the cards: the Panel and Search when the phone
 * blurs, never the lock-screen view, which sits on the bare wallpaper (ADR 0011).
 */
class Palette(context: Context, val overBlur: Boolean = !Ui.isLockView(context) && Backdrop.blurs(context)) {
    private val density = context.resources.displayMetrics.density
    val dark = context.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val accent = Ui.accent(context)
    /** Text and icons on the accent colour: white, or black on a light one. */
    val onAccent = Appearance.onAccent(accent)
    // Card colour and opacity as set under Appearance (ADR 0033); text stays black or white.
    // Stock on a phone it doesn't copy as Glass uses the phone's own card colour (ADR 0035).
    private val cards = Appearance.cards(
        dark, Prefs.cardColour, accent, Prefs.cardOpacity,
        system = if (Prefs.systemCardColour) Ui.systemCard(context, dark) else null,
    )
    /** The Glass finish's colours, or null when cards are Flat (ADR 0035). */
    val glass: Appearance.GlassCards? =
        if (Prefs.finish == Appearance.Finish.GLASS) Appearance.glass(dark, overBlur) else null
    val card = cards.card
    val cardReceded = cards.receded
    val sliver1 = cards.sliver1
    val sliver2 = cards.sliver2
    val text = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
    val textSecondary = if (dark) 0x99EBEBF5.toInt() else 0x993C3C43.toInt()
    val chip = if (dark) 0x1FFFFFFF else 0x14000000
    val ripple = if (dark) 0x33FFFFFF else 0x22000000
    /** Section headers sit directly on the panel's dark scrim, or the bare wallpaper on the lock screen. */
    val onScrim = 0xFFFFFFFF.toInt()
    val onScrimSecondary = 0xB3FFFFFF.toInt()
    val pill = 0x33FFFFFF

    private fun rimWidth() = 1.5f * density

    /** A card's background, Flat or Glass as Appearance has it. */
    fun card(radius: Float, receded: Boolean = false): Drawable = glass?.let {
        GlassDrawable(if (receded) it.receded else it.card, radius, rimWidth())
    } ?: Ui.rounded(if (receded) cardReceded else card, radius)

    /** [card] with a ripple on touch. */
    fun pressableCard(radius: Float, receded: Boolean = false): Drawable =
        RippleDrawable(ColorStateList.valueOf(ripple), card(radius, receded), Ui.rounded(-1, radius))

    /** A sliver under a collapsed stack, [depth] 1 or 2, rounded at the bottom only. */
    fun sliver(depth: Int, radius: Float): Drawable {
        val radii = floatArrayOf(0f, 0f, 0f, 0f, radius, radius, radius, radius)
        val g = glass
        if (g != null) return GlassDrawable(if (depth == 1) g.sliver1 else g.sliver2, radii, rimWidth())
        return GradientDrawable().apply {
            setColor(if (depth == 1) sliver1 else sliver2)
            cornerRadii = radii
        }
    }

    /** A pill on the scrim or wallpaper, such as Clear: the same faint fill, with a rim under Glass. */
    fun pressablePill(radius: Float): Drawable {
        val fill: Drawable = if (glass != null) {
            GlassDrawable(Appearance.Glass(0, pill, 0x66FFFFFF, 0x26FFFFFF, 0), radius, rimWidth())
        } else {
            Ui.rounded(pill, radius)
        }
        return RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), fill, Ui.rounded(-1, radius))
    }
}

object Ui {
    /** Edge-to-edge is the default from Android 15; opt in explicitly before that. */
    @Suppress("DEPRECATION")
    fun edgeToEdge(window: android.view.Window) {
        if (Build.VERSION.SDK_INT < 35) window.setDecorFitsSystemWindows(false)
    }

    /** The Accent colour: the one picked under Appearance, or the wallpaper's. */
    fun accent(context: Context): Int = when (val a = Prefs.accent) {
        Appearance.Accent.WALLPAPER -> wallpaperAccent(context)
        Appearance.Accent.CUSTOM -> Prefs.accentCustom.rgb or 0xFF000000.toInt()
        else -> a.rgb!! or 0xFF000000.toInt()
    }

    /** Whether [context] belongs to the lock-screen view, which has no Backdrop. */
    fun isLockView(context: Context): Boolean {
        var c: Context? = context
        while (c is android.content.ContextWrapper) {
            if (c is LockActivity) return true
            c = c.baseContext
        }
        return false
    }

    /** The phone's own card colour, for Stock where it doesn't copy the shade as Glass (ADR 0035). */
    fun systemCard(context: Context, dark: Boolean): Int =
        if (Build.VERSION.SDK_INT >= 31) {
            context.getColor(if (dark) android.R.color.system_neutral1_800 else android.R.color.system_neutral1_10) and 0xFFFFFF
        } else if (dark) 0x2C2C2E else 0xFAFAFC

    fun wallpaperAccent(context: Context): Int =
        if (Build.VERSION.SDK_INT >= 31) context.getColor(android.R.color.system_accent1_300) else 0xFF0A84FF.toInt()

    fun rounded(color: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = radius }

    fun pressable(color: Int, radius: Float, ripple: Int): Drawable =
        RippleDrawable(ColorStateList.valueOf(ripple), rounded(color, radius), rounded(-1, radius))

    fun text(context: Context, sp: Float, color: Int, bold: Boolean = false, lines: Int = 0) =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(color)
            if (bold) typeface = Typeface.create(Typeface.DEFAULT, 600, false)
            if (lines > 0) {
                maxLines = lines
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            includeFontPadding = false
            setLineSpacing(0f, 1.12f)
        }

    /** Keeps white text legible on a bright wallpaper, the way the stock lock screen does. */
    fun shadow(v: TextView) = v.setShadowLayer(v.dp(4).toFloat(), 0f, 0f, 0x66000000)

    fun clipRounded(v: View, radius: Float) {
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        v.clipToOutline = true
    }

    fun clipOval(v: View) {
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        v.clipToOutline = true
    }

    fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT) =
        LinearLayout.LayoutParams(w, h)

    /**
     * The time as one pass over a list sees it: [now], the start of today and the date format,
     * worked out once for every card rather than per card.
     */
    class Today(val now: Long = System.currentTimeMillis()) {
        val start: Long = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val dates: DateFormat by lazy(LazyThreadSafetyMode.NONE) { DateFormat.getDateInstance(DateFormat.SHORT) }
    }

    fun relTime(context: Context, t: Long, today: Today = Today()): String =
        when (val l = RelTime.of(today.now, t, today.start)) {
            RelTime.Label.Now -> context.getString(R.string.time_now)
            is RelTime.Label.Minutes -> context.getString(R.string.time_min, l.m)
            is RelTime.Label.Hours -> context.getString(R.string.time_hour, l.h)
            RelTime.Label.Yesterday -> context.getString(R.string.time_yesterday)
            RelTime.Label.Older -> today.dates.format(Date(t))
        }
}
