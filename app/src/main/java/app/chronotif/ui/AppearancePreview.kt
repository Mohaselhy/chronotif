// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.chronotif.Prefs
import app.chronotif.R
import app.chronotif.core.Appearance

/**
 * A small Panel for *Settings → Appearance*: a made-up app screen behind, the Backdrop over it,
 * then a New and an Earlier card, redrawn as each setting moves. Its colours follow the phone's
 * light or dark mode, as the Panel's do, not Settings' own.
 */
@SuppressLint("ViewConstructor")
class AppearancePreview(context: Context) : FrameLayout(context) {
    /** The Panel's context: light or dark as the phone is, whatever Settings is set to. */
    private val panelContext = context.applicationContext
    private val scene = Scene(context)
    private val dim = View(context)
    private val newHeader = header(R.string.section_new)
    private val earlierHeader = header(R.string.section_earlier)
    private val newCard = Card(context, R.string.appearance_sample_app, R.string.appearance_sample_title, R.string.appearance_sample_body, count = true)
    private val earlierCard = Card(context, R.string.appearance_sample_app2, R.string.appearance_sample_title2, R.string.appearance_sample_body2, count = false)

    init {
        Ui.clipRounded(this, dp(24).toFloat())
        addView(scene, LayoutParams(-1, -1))
        addView(dim, LayoutParams(-1, -1))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(newHeader, Ui.lp().apply { marginStart = dp(4); bottomMargin = dp(6) })
            addView(newCard, Ui.lp())
            addView(earlierHeader, Ui.lp().apply { marginStart = dp(4); topMargin = dp(12); bottomMargin = dp(6) })
            addView(earlierCard, Ui.lp())
        }, LayoutParams(-1, -2, Gravity.TOP))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        refresh()
    }

    /** Draws the current settings. Cheap enough to run on every slider step. */
    fun refresh() {
        val blurs = Backdrop.blurs(context)
        if (Build.VERSION.SDK_INT >= 31) {
            // The window's blur spreads over a whole screen; this is about half a screen across.
            val r = dp(Appearance.blurDp(Prefs.blur)) / 2f
            scene.setRenderEffect(if (blurs && r > 0f) RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP) else null)
        }
        dim.setBackgroundColor((Backdrop.dim(blurs) * 255).toInt() shl 24)
        val pal = Palette(panelContext)
        newCard.paint(pal, receded = false)
        earlierCard.paint(pal, receded = true)
    }

    companion object {
        /**
         * A Style's tile picture: the same made-up screen with [picked]'s blur and dim over it and a
         * card at its opacity, in the colours picked now. Drawn once; picking rebuilds the page.
         */
        fun thumbnail(context: Context, picked: Appearance.Style): View {
            val app = context.applicationContext
            // Stock's tile shows what it is on this phone.
            val style = if (picked == Appearance.Style.STOCK) Prefs.stockStyle else picked
            val blurs = style.blur > 0 && Backdrop.offered(context)
            val dark = Palette(app).dark
            val system = if (picked == Appearance.Style.STOCK && style.finish == Appearance.Finish.FLAT) Ui.systemCard(app, dark) else null
            val cards = Appearance.cards(dark, Prefs.cardColour, Ui.accent(app), style.opacity, system)
            val card = if (style.finish == Appearance.Finish.GLASS) {
                GlassDrawable(Appearance.glass(dark, blurs).card, context.dp(8).toFloat(), context.resources.displayMetrics.density)
            } else {
                Ui.rounded(cards.card, context.dp(8).toFloat())
            }
            return FrameLayout(context).apply {
                Ui.clipRounded(this, dp(12).toFloat())
                addView(Scene(context).apply {
                    // A tile is about a sixth of a screen across, so the blur shrinks with it.
                    val r = dp(Appearance.blurDp(style.blur)) / 6f
                    if (Build.VERSION.SDK_INT >= 31 && blurs && r > 0f) {
                        setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
                    }
                }, LayoutParams(-1, -1))
                addView(View(context).apply {
                    setBackgroundColor((Appearance.dim(blurs, style.dimBlurred, style.dimPlain) * 255).toInt() shl 24)
                }, LayoutParams(-1, -1))
                val ink = if (dark) 0xCCFFFFFF.toInt() else 0xCC000000.toInt()
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = card
                    setPadding(dp(7), dp(7), dp(7), dp(7))
                    addView(View(context).apply { background = Ui.rounded(ink, dp(2).toFloat()) }, LinearLayout.LayoutParams(dp(28), dp(4)))
                    addView(View(context).apply { background = Ui.rounded(ink and 0x80FFFFFF.toInt(), dp(2).toFloat()) },
                        LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(4) })
                }, LayoutParams(-1, -2, Gravity.CENTER_VERTICAL).apply { setMargins(dp(8), 0, dp(8), 0) })
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
        }
    }

    private fun header(text: Int) = Ui.text(context, 13f, 0xB3FFFFFF.toInt(), bold = true, lines = 1).apply {
        setText(text)
        Ui.shadow(this)
    }

    /** A made-up app behind the Panel: bright shapes and lines of text, so blur and dim show. */
    private class Scene(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val sky = Paint()

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            sky.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xFFFFB86B.toInt(), 0xFF5B7CFA.toInt(), Shader.TileMode.CLAMP)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            canvas.drawRect(0f, 0f, w, h, sky)
            paint.color = 0xFFFF5E7E.toInt()
            canvas.drawCircle(w * 0.78f, h * 0.28f, h * 0.22f, paint)
            paint.color = 0xFF3DDC97.toInt()
            canvas.drawCircle(w * 0.18f, h * 0.82f, h * 0.2f, paint)
            // Lines of "text", dark on light, as in most apps.
            paint.color = 0xCC1C1C1E.toInt()
            val line = h / 16f
            var y = line * 2
            var i = 0
            while (y < h) {
                val end = w * (if (i % 3 == 2) 0.55f else 0.9f)
                canvas.drawRoundRect(w * 0.08f, y, end, y + line * 0.5f, line / 4, line / 4, paint)
                y += line * 1.3f
                i++
            }
        }
    }

    /** One sample notification card, coloured as the Panel would colour it. */
    private class Card(context: Context, app: Int, title: Int, body: Int, private val count: Boolean) : LinearLayout(context) {
        private val app = Ui.text(context, 12f, 0, lines = 1).apply { setText(app) }
        private val title = Ui.text(context, 15f, 0, bold = true, lines = 1).apply { setText(title) }
        private val body = Ui.text(context, 15f, 0, lines = 1).apply { setText(body) }
        private val badge = Ui.text(context, 12f, 0xFFFFFFFF.toInt(), bold = true, lines = 1).apply {
            text = "2"
            gravity = Gravity.CENTER
            minWidth = context.dp(20)
            setPadding(context.dp(6), context.dp(2), context.dp(6), context.dp(2))
        }

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(this@Card.app)
                addView(this@Card.title, Ui.lp().apply { topMargin = context.dp(4) })
                addView(this@Card.body, Ui.lp().apply { topMargin = context.dp(2) })
            }, LayoutParams(0, -2, 1f))
            if (count) addView(badge, Ui.lp(-2).apply { marginStart = context.dp(8) })
        }

        fun paint(pal: Palette, receded: Boolean) {
            background = pal.card(context.dp(22).toFloat(), receded)
            app.setTextColor(pal.textSecondary)
            title.setTextColor(pal.text)
            body.setTextColor(pal.text)
            badge.background = Ui.rounded(pal.accent, context.dp(10).toFloat())
            badge.setTextColor(pal.onAccent)
        }
    }
}
