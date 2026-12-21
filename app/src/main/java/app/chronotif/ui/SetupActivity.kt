// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.app.Activity
import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.quicksettings.TileService
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import app.chronotif.AppVersion
import app.chronotif.EdgeHandle
import app.chronotif.ListenerService
import app.chronotif.PanelTile
import app.chronotif.FingerprintSensor
import app.chronotif.HyperOsSidebar
import app.chronotif.Prefs
import app.chronotif.R
import app.chronotif.SearchSetup
import app.chronotif.Tutorial
import app.chronotif.StatusBarSwipe
import app.chronotif.Updater
import app.chronotif.UsageData
import app.chronotif.core.Appearance
import app.chronotif.core.LockClock
import app.chronotif.core.SettingMatch
import app.chronotif.core.SupportAsk
import kotlin.math.abs

/**
 * Setup and settings, not needed in daily use. Each section is its own page, and a drawer lists the
 * sections in groups. On a narrow screen the page has the full width and the drawer slides in over
 * it from the menu button; on a wide one the drawer stays open beside the page. A section with a
 * lot in it splits into Tabs, picked from a row of chips under the search bar, each showing only
 * its own settings. Settings reopen on the last section and its last Tab, or on General while a
 * permission is missing.
 *
 * The look is Material 3: settings sit in rows joined into rounded groups, in colours built from
 * the Accent colour ([M3]). General starts with the setup checklist, and Search's General Tab with its own ([SearchSetup]).
 */
@Suppress("SetTextI18n")
class SetupActivity : Activity() {

    /**
     * A drawer entry and its page. A section with a lot in it splits into [tabs], each a string
     * naming the Tab; the row under the search bar picks one, and only its settings show.
     */
    private enum class Section(val title: Int, val icon: Int, val tabs: List<Int> = emptyList()) {
        GENERAL(R.string.setup_general, R.drawable.ic_section_general),
        TUTORIAL(R.string.setup_tutorial, R.drawable.ic_section_tutorial),
        TIPS(R.string.setup_tips, R.drawable.ic_section_tips),
        PANEL(R.string.setup_panel, R.drawable.ic_section_panel,
            listOf(R.string.settings_tab_general, R.string.header_title, R.string.app_levels)),
        APPEARANCE(R.string.setup_appearance, R.drawable.ic_section_appearance,
            listOf(R.string.appearance_style, R.string.appearance_backdrop, R.string.appearance_cards)),
        HANDLE(R.string.handle_enabled, R.drawable.ic_section_handle,
            listOf(R.string.handle_gestures, R.string.handle_look, R.string.handle_colours, R.string.handle_placement)),
        SWIPE(R.string.status_swipe_title, R.drawable.ic_section_swipe),
        LOCK(R.string.setup_lock, R.drawable.ic_lock,
            listOf(R.string.settings_tab_general, R.string.lock_clock, R.string.lock_shortcuts)),
        SEARCH(R.string.setup_search, R.drawable.ic_search,
            listOf(R.string.settings_tab_general, R.string.settings_tab_finds, R.string.settings_tab_can_do)),
        UPDATES(R.string.setup_updates, R.drawable.ic_section_updates),
        ABOUT(R.string.setup_about, R.drawable.ic_section_about),
        FEEDBACK(R.string.setup_feedback, R.drawable.ic_section_feedback),
        SUPPORT(R.string.setup_support, R.drawable.ic_section_support),
    }

    /** The open section's page content. */
    private lateinit var body: LinearLayout
    private lateinit var page: ScrollView
    /** The open section's Tabs, under the search bar; gone for a section without them. */
    private lateinit var tabScroll: android.widget.HorizontalScrollView
    private lateinit var tabRow: LinearLayout
    /** Panel's App levels Tab, in place of [page]: a list that recycles its rows. Made when first opened. */
    private var appLevels: AppLevelsView? = null
    private lateinit var pageHolder: FrameLayout
    /** Where the setting helpers add their rows: a [SettingGroup], or [body] between groups. */
    private lateinit var target: LinearLayout
    /** The sections, full height: over the page on a narrow screen, beside it on a wide one. */
    private lateinit var drawer: View
    private lateinit var rows: LinearLayout
    private var drawerWidth = 0
    private var scrim: View? = null
    /** Wide enough for the drawer to stay beside the page rather than over it. */
    private var wide = false
    private var expanded = false
    private var current = Section.GENERAL
    /** The open Tab of [current], or 0 for a section without Tabs. */
    private var tab = 0
    private var imeInset = 0
    private val refreshers = ArrayList<() -> Unit>()
    private val isXiaomi = Build.MANUFACTURER.equals("xiaomi", true) ||
        Build.BRAND.lowercase() in setOf("xiaomi", "redmi", "poco")

    private companion object {
        /** A listener the system is still binding looks disconnected for a moment after launch. */
        const val SETTLE_MS = 2000L
        /** How long after the first Back a second one leaves settings; a short toast's length. */
        const val LEAVE_WINDOW_MS = 2000L
        const val REQUEST_SEARCH_PERMISSION = 10
        const val REQUEST_SPEECH = 1
        const val REQUEST_REFRACTION_IMAGE = 42
        /** Results shown at most; more means the query is too short to be useful. */
        const val RESULTS = 30
        /** Every field Usage data sends, for people using the app. */
        const val USAGE_DATA_DOC = "https://github.com/nagarete/chronotif/blob/main/docs/usage-data.md"
        const val NEW_ISSUE = "https://github.com/nagarete/chronotif/issues/new/choose"
        // The Play build leaves this link and the Support sheet out (ADR 0021).
        const val KOFI = "https://ko-fi.com/nagarete"

        /** The page's scroll, kept through a recreate. */
        private const val SCROLL = "scroll"
    }

    private var settled = false
    private val settle = Runnable {
        settled = true
        refreshAll()
    }

    private val c by lazy { M3(this) }

    /** Light or dark as picked in General, or as the system is: the whole screen, system parts too. */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        val night = when (Prefs.settingsTheme) {
            Prefs.THEME_LIGHT -> android.content.res.Configuration.UI_MODE_NIGHT_NO
            Prefs.THEME_DARK -> android.content.res.Configuration.UI_MODE_NIGHT_YES
            else -> return
        }
        applyOverrideConfiguration(android.content.res.Configuration().apply {
            uiMode = (base.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(window)
        window.decorView.setBackgroundColor(c.surface)
        val light = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (c.dark) 0 else light, light)
        wide = resources.configuration.screenWidthDp >= 600
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(32))
        }
        target = body
        page = ScrollView(this).apply {
            addView(body)
            isVerticalScrollBarEnabled = false
        }
        val main = FrameLayout(this).apply {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(searchBar(), Ui.lp(h = dp(56)).apply {
                    setMargins(dp(12), dp(8), dp(12), dp(4))
                })
                addView(tabBar(), Ui.lp())
                pageHolder = FrameLayout(context).apply { addView(page, FrameLayout.LayoutParams(-1, -1)) }
                addView(pageHolder, LinearLayout.LayoutParams(-1, 0, 1f))
            }, FrameLayout.LayoutParams(-1, -1))
            addView(searchLayer(), FrameLayout.LayoutParams(-1, -1))
        }
        rows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(16), dp(12), dp(16))
        }
        drawer = Swipes(this, onRight = {}, onLeft = { if (!wide) expand(false) }).apply {
            background = if (wide) GradientDrawable().apply { setColor(c.drawer) }
            else GradientDrawable().apply {
                setColor(c.drawer)
                val r = dp(28).toFloat()
                cornerRadii = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
                else floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            }
            addView(ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(rows) })
            elevation = if (wide) 0f else dp(16).toFloat()
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        drawerWidth = if (wide) dp(300) else minOf(dp(340), (resources.displayMetrics.widthPixels * 0.82f).toInt())
        if (wide) row.addView(drawer, LinearLayout.LayoutParams(drawerWidth, -1))
        row.addView(main, LinearLayout.LayoutParams(0, -1, 1f))
        val root = FrameLayout(this)
        root.addView(row, FrameLayout.LayoutParams(-1, -1))
        if (!wide) {
            scrim = View(this).apply {
                setBackgroundColor(0x52000000)
                setOnClickListener { expand(false) }
            }
            root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
            root.addView(drawer, FrameLayout.LayoutParams(drawerWidth, -1))
        }
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            row.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            if (!wide) drawer.setPadding(bars.left, bars.top, 0, bars.bottom)
            // Results, and a page's text fields (Send feedback), end above the keyboard.
            val ime = maxOf(0, insets.getInsets(WindowInsets.Type.ime()).bottom - bars.bottom)
            searchLayer.setPadding(0, 0, 0, ime)
            page.setPadding(page.paddingLeft, page.paddingTop, page.paddingRight, ime)
            imeInset = ime
            appLevels?.setBottomInset(ime)
            insets
        }
        setContentView(root)
        current = when {
            missingPermission() -> Section.GENERAL
            else -> Section.entries.firstOrNull { it.name == Prefs.settingsSection } ?: Section.GENERAL
        }
        expanded = wide
        show(current)
        // Back where it was after a rotation, or a recreate for Settings' new colours.
        savedInstanceState?.getInt(SCROLL)?.let { y -> page.post { page.scrollTo(0, y) } }
        renderDrawer()
        applyExpanded(animate = false)
        // A fresh open only: not a rotation or a recreate for new colours, not mid-setup or mid-Tutorial.
        if (savedInstanceState == null && !missingPermission() && Tutorial.run == null &&
            SupportAsk.due(System.currentTimeMillis(), Prefs.supportSince, Prefs.supportShown, Prefs.supportTapped)
        ) askSupport(root)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(SCROLL, page.scrollY)
    }

    /** The Updates page follows the updater only while Settings is in front, so a download never holds its views. */
    private val onUpdater = { if (current == Section.UPDATES) refreshAll() }

    /** The Search page follows the dictionary's download the same way. */
    private val onDictionary = { if (current == Section.SEARCH) refreshAll() }

    override fun onResume() {
        super.onResume()
        // Back from Android's settings, a permission may have changed.
        refreshAll()
        // Back from granting a permission (e.g. display over other apps): let the strip re-check.
        StatusBarSwipe.instance?.refresh()
        Updater.foreground = true
        Updater.watch(onUpdater)
        app.chronotif.Dictionary.watch(onDictionary)
        body.postDelayed(settle, SETTLE_MS)
    }

    override fun onPause() {
        super.onPause()
        body.removeCallbacks(settle)
        settled = false
        // Coming back to settings starts over: one Back doesn't leave.
        disarm()
        Updater.foreground = false
        Updater.unwatch(onUpdater)
        app.chronotif.Dictionary.unwatch(onDictionary)

        // Settings changed here may change how the panel looks; the next open builds it afresh.
        Panel.drop()
    }

    /**
     * Back closes search, then the drawer over the page. Leaving settings then takes a second
     * Back: the first only says so, since one stray edge swipe shouldn't drop the user out.
     */
    private val collapseOnBack = if (Build.VERSION.SDK_INT >= 33) android.window.OnBackInvokedCallback { back() } else null
    private var backRegistered = false
    /** Within [LEAVE_WINDOW_MS] of the first Back, so the next one leaves. */
    private var leaveArmed = false
    private var leaveToast: android.widget.Toast? = null
    private val disarmLeave = Runnable {
        leaveArmed = false
        updateBack()
    }

    private fun backCloses() = supportSheet != null || searching || (!wide && expanded) || appLevels?.onApp == true

    /** Back stays in settings: it closes something, or it's the first of the two that leave. */
    private fun backStays() = backCloses() || !leaveArmed

    private fun back() {
        when {
            supportSheet != null -> closeSupportSheet()
            searching -> closeSearch()
            !wide && expanded -> expand(false)
            appLevels?.onApp == true -> appLevels?.showList()
            else -> armLeave()
        }
    }

    private fun armLeave() {
        leaveArmed = true
        leaveToast?.cancel()
        leaveToast = android.widget.Toast.makeText(this, R.string.settings_back_again, android.widget.Toast.LENGTH_SHORT)
            .also { it.show() }
        body.removeCallbacks(disarmLeave)
        body.postDelayed(disarmLeave, LEAVE_WINDOW_MS)
        // The second Back goes to Android, so it gets the predictive back-to-home animation.
        updateBack()
    }

    private fun disarm() {
        body.removeCallbacks(disarmLeave)
        leaveToast?.cancel()
        leaveToast = null
        leaveArmed = false
        updateBack()
    }

    private fun updateBack() {
        if (Build.VERSION.SDK_INT < 33) return
        val want = backStays()
        if (want == backRegistered) return
        backRegistered = want
        if (want) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, collapseOnBack!!)
        } else {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(collapseOnBack!!)
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        // Before Android 13, and where the system still sends Back as a key, it arrives here.
        if (event.keyCode == android.view.KeyEvent.KEYCODE_BACK && backStays()) {
            if (event.action == android.view.KeyEvent.ACTION_UP && !event.isCanceled) back()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun refreshAll() {
        refreshers.forEach { it() }
        renderDrawer()
    }

    // --- Setup state ---

    /** Notification access and display over other apps: without them Chronotif can't work. */
    private fun missingPermission() = !ListenerService.isEnabled(this) || !Settings.canDrawOverlays(this)

    private fun disconnected() = settled && ListenerService.isEnabled(this) && ListenerService.instance == null

    private fun listenerReady() = ListenerService.isEnabled(this) && !disconnected()

    /** The setup steps done, out of [setupSteps]: notification access (connected), and display over other apps. */
    private fun stepsDone() = listOf(listenerReady(), Settings.canDrawOverlays(this)).count { it }

    private val setupSteps = 2

    // --- Drawer ---

    private fun expand(open: Boolean) {
        if (expanded == open) return
        expanded = open
        applyExpanded()
    }

    /** Slides the drawer in or out over the page; a wide screen keeps it in place. */
    private fun applyExpanded(animate: Boolean = true) {
        updateBack()
        val scrim = scrim ?: return
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val away = (drawerWidth + dp(16)).toFloat() * if (rtl) 1 else -1
        drawer.animate().cancel()
        scrim.animate().cancel()
        if (expanded) {
            drawer.visibility = View.VISIBLE
            scrim.visibility = View.VISIBLE
            if (!animate) {
                drawer.translationX = 0f
                scrim.alpha = 1f
                return
            }
            drawer.animate().translationX(0f).setDuration(Motion.ms(260))
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
            scrim.animate().alpha(1f).setDuration(Motion.ms(260)).start()
        } else {
            if (!animate) {
                drawer.translationX = away
                drawer.visibility = View.GONE
                scrim.alpha = 0f
                scrim.visibility = View.GONE
                return
            }
            drawer.animate().translationX(away).setDuration(Motion.ms(200))
                .setInterpolator(android.view.animation.AccelerateInterpolator(1.5f))
                .withEndAction { if (!expanded) drawer.visibility = View.GONE }.start()
            scrim.animate().alpha(0f).setDuration(Motion.ms(200))
                .withEndAction { if (!expanded) scrim.visibility = View.GONE }.start()
        }
    }

    private fun select(s: Section) {
        if (s != current) {
            current = s
            Prefs.settingsSection = s.name
            show(s)
            renderDrawer()
        }
        // The new page is in place before the drawer slides off it.
        if (!wide) expand(false)
    }

    /** The app's name, setup progress while it's unfinished, then the sections in groups. */
    private fun renderDrawer() {
        rows.removeAllViews()
        rows.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(10))
            addView(text(getString(R.string.app_name), 22f, weight = 600))
            addView(text(getString(R.string.version, AppVersion.name), 13f, secondary = true), gap(2))
        }, Ui.lp())
        val done = stepsDone()
        if (done < setupSteps) rows.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = c.pressable(c.high, dp(20).toFloat())
            addView(text(getString(R.string.setup_progress), 13f, weight = 600))
            addView(View(context).apply {
                background = LayerDrawable(arrayOf(
                    Ui.rounded(c.highest, dp(3).toFloat()),
                    ClipDrawable(Ui.rounded(c.primary, dp(3).toFloat()), Gravity.START, ClipDrawable.HORIZONTAL).apply {
                        level = 10000 * done / setupSteps
                    },
                ))
            }, LinearLayout.LayoutParams(0, dp(6), 1f).apply { marginStart = dp(12); marginEnd = dp(12) })
            addView(text(getString(R.string.setup_progress_count, done, setupSteps), 13f))
            setOnClickListener { select(Section.GENERAL) }
        }, Ui.lp().apply { bottomMargin = dp(6) })
        val groups = listOf(
            null to listOf(Section.GENERAL, Section.TUTORIAL, Section.TIPS),
            R.string.settings_group_features to listOf(Section.PANEL, Section.APPEARANCE, Section.HANDLE, Section.SWIPE, Section.LOCK, Section.SEARCH),
            R.string.settings_group_app to listOf(Section.UPDATES, Section.ABOUT, Section.FEEDBACK, Section.SUPPORT),
        )
        for ((title, sections) in groups) {
            if (title != null) {
                rows.addView(text(getString(title), 13f, weight = 600, secondary = true).apply {
                    setPadding(dp(16), dp(14), dp(16), dp(6))
                }, Ui.lp())
            }
            for (s in sections) rows.addView(drawerRow(s), Ui.lp())
        }
    }

    private fun drawerRow(s: Section): View {
        val on = s == current
        val tint = if (on) c.onPrimaryContainer else c.textSecondary
        val missing = when (s) {
            Section.GENERAL -> setupSteps - stepsDone()
            Section.SEARCH -> SearchSetup.left(this)
            else -> 0
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(16), 0, dp(16), 0)
            background = c.pressable(if (on) c.primaryContainer else 0, dp(26).toFloat())
            addView(ImageView(context).apply {
                setImageResource(s.icon)
                imageTintList = ColorStateList.valueOf(tint)
                scaleType = ImageView.ScaleType.CENTER
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
            addView(text(getString(s.title), 15f, weight = if (on) 600 else 500).apply {
                maxLines = 1
                if (on) setTextColor(c.onPrimaryContainer)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
            if (missing > 0) addView(text(missing.toString(), 11f, weight = 700).apply {
                setTextColor(c.onErrorContainer)
                gravity = Gravity.CENTER
                minWidth = dp(20)
                setPadding(dp(6), dp(2), dp(6), dp(2))
                background = Ui.rounded(c.errorContainer, dp(10).toFloat())
            })
            isSelected = on
            setOnClickListener { select(s) }
        }
    }

    private fun menuButton() = ImageView(this).apply {
        setImageResource(R.drawable.ic_menu)
        imageTintList = ColorStateList.valueOf(c.text)
        scaleType = ImageView.ScaleType.CENTER
        background = c.pressable(0, dp(24).toFloat())
        contentDescription = getString(R.string.settings_sections)
        setOnClickListener { expand(!expanded) }
    }

    private val shapes = listOf(
        R.string.shape_half to Prefs.SHAPE_HALF_SMALL,
        R.string.shape_half_large to Prefs.SHAPE_HALF_LARGE,
        R.string.shape_tab to Prefs.SHAPE_TAB,
        R.string.shape_circle to Prefs.SHAPE_CIRCLE,
        R.string.shape_line to Prefs.SHAPE_LINE,
        R.string.shape_button to Prefs.SHAPE_BUTTON,
    )

    private val engines = listOf(R.string.search_engine_google, R.string.search_engine_duckduckgo,
        R.string.search_engine_bing, R.string.search_engine_brave)

    // Each pick's options, as its page offers them and as Search reads its value back.
    private val themes = listOf(
        Prefs.THEME_SYSTEM to R.string.theme_system,
        Prefs.THEME_LIGHT to R.string.theme_light,
        Prefs.THEME_DARK to R.string.theme_dark,
    )
    private val looks = listOf(
        Prefs.LOOK_FROSTED to R.string.fill_frosted,
        Prefs.LOOK_SOLID to R.string.fill_solid,
        Prefs.LOOK_COUNT to R.string.style_count_short,
    )
    private val usualColours = listOf(
        Prefs.COLOUR_GREY to R.string.colour_grey,
        Prefs.COLOUR_WHITE to R.string.colour_white,
        Prefs.COLOUR_BLACK to R.string.colour_black,
    )
    private val newColours = listOf(
        Prefs.NEW_ACCENT to R.string.colour_accent,
        Prefs.NEW_BLUE to R.string.colour_blue,
        Prefs.NEW_GREEN to R.string.colour_green,
        Prefs.NEW_ORANGE to R.string.colour_orange,
        Prefs.NEW_RED to R.string.colour_red,
        Prefs.NEW_PURPLE to R.string.colour_purple,
        Prefs.NEW_UNCHANGED to R.string.colour_unchanged,
    )
    private val styles = listOf(
        Appearance.Style.CLASSIC to R.string.style_classic,
        Appearance.Style.STOCK to R.string.style_stock,
        Appearance.Style.GLASS to R.string.style_glass,
        Appearance.Style.FROSTED to R.string.style_frosted,
        Appearance.Style.SOLID to R.string.style_solid,
        Appearance.Style.CLEAR to R.string.style_clear,
        Appearance.Style.SOFT to R.string.style_soft,
        Appearance.Style.DEEP to R.string.style_deep,
        Appearance.Style.SMOKED to R.string.style_smoked,
        Appearance.Style.BRIGHT to R.string.style_bright,
    )
    private val finishes = listOf(
        Appearance.Finish.FLAT to R.string.finish_flat,
        Appearance.Finish.GLASS to R.string.finish_glass,
    )
    private val cardColours = listOf(
        Appearance.CardColour.NEUTRAL to R.string.card_colour_neutral,
        Appearance.CardColour.TINTED to R.string.card_colour_tinted,
        Appearance.CardColour.PURE to R.string.card_colour_pure,
    )
    private val accents = listOf(
        Appearance.Accent.WALLPAPER to R.string.accent_wallpaper,
        Appearance.Accent.BLUE to R.string.colour_blue,
        Appearance.Accent.GREEN to R.string.colour_green,
        Appearance.Accent.ORANGE to R.string.colour_orange,
        Appearance.Accent.RED to R.string.colour_red,
        Appearance.Accent.PURPLE to R.string.colour_purple,
        Appearance.Accent.CUSTOM to R.string.accent_custom,
    )
    private val priorityLimits = listOf(R.string.priority_limit_4h, R.string.priority_limit_24h, R.string.priority_limit_3d, R.string.priority_limit_never)
    private val lockModes = listOf(R.string.lock_off, R.string.lock_new, R.string.lock_any)
    private val dateAligns = listOf(R.string.header_align_top, R.string.header_align_center, R.string.header_align_bottom)

    // --- Pages ---

    /** Builds section [s]'s page, showing [t] if it has Tabs: the one picked, else the one last open. */
    private fun show(s: Section, t: Int = savedTab(s)) {
        tab = t
        renderTabs(s)
        body.removeAllViews()
        refreshers.clear()
        pendingPermission.clear()
        target = body
        body.addView(text(getString(s.title), 30f, weight = 500).apply {
            setPadding(dp(4), dp(12), dp(4), 0)
        }, Ui.lp())
        build(s)
        refreshers.forEach { it() }
        reshapeGroups()
        if (s == Section.PANEL && tab == R.string.app_levels) showAppLevels() else showPage()
        page.scrollTo(0, 0)
    }

    /** The App levels list in place of the page, with the page's title and notice above it. */
    private fun showAppLevels() {
        // Kept once made, so coming back to the Tab doesn't read every app again.
        val list = appLevels ?: AppLevelsView(this, c) { updateBack() }.also { appLevels = it }
        list.setBottomInset(imeInset)
        if (list.parent == null) pageHolder.addView(list, FrameLayout.LayoutParams(-1, -1))
        // Its own rows have the page's side margins already.
        body.setPadding(0, 0, 0, 0)
        list.setTop(body)
        list.showList()
        list.refresh()
        page.visibility = View.GONE
    }

    private fun showPage() {
        if (body.parent !== page) {
            (body.parent as? ViewGroup)?.removeView(body)
            body.setPadding(dp(16), 0, dp(16), dp(32))
            page.addView(body)
        }
        appLevels?.let {
            if (it.onApp) it.showList()
            pageHolder.removeView(it)
        }
        page.visibility = View.VISIBLE
    }

    private fun build(s: Section) {
        when (s) {
            Section.GENERAL -> general()
            Section.TUTORIAL -> tutorial()
            Section.TIPS -> tips()
            Section.PANEL -> panel()
            Section.APPEARANCE -> appearance()
            Section.HANDLE -> handle()
            Section.SWIPE -> swipe()
            Section.LOCK -> lock()
            Section.SEARCH -> search()
            Section.UPDATES -> updates()
            Section.ABOUT -> about()
            Section.FEEDBACK -> FeedbackForm(this, c) { open(Intent(Intent.ACTION_VIEW, Uri.parse(NEW_ISSUE))) }.build(body)
            Section.SUPPORT -> support()
        }
    }

    /** The Tab of [s] last open, or its first; 0 for a section without Tabs. */
    private fun savedTab(s: Section): Int {
        val name = Prefs.settingsTab(s.name)
        return s.tabs.firstOrNull { resources.getResourceEntryName(it) == name } ?: s.tabs.firstOrNull() ?: 0
    }

    private fun selectTab(t: Int) {
        if (t == tab) return
        Prefs.setSettingsTab(current.name, resources.getResourceEntryName(t))
        show(current, t)
    }

    /**
     * The Tab row: fixed under the search bar so it stays in reach while a Tab scrolls. Changed by
     * a tap only, since a sideways swipe would fight the pages' sliders.
     */
    private fun tabBar(): View {
        tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(4), dp(16), dp(8))
        }
        tabScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(tabRow)
            visibility = View.GONE
        }
        return tabScroll
    }

    /** The chips for [s]'s Tabs, the open one filled in the accent colour. */
    private fun renderTabs(s: Section) {
        tabRow.removeAllViews()
        tabScroll.visibility = if (s.tabs.isEmpty()) View.GONE else View.VISIBLE
        var picked: View? = null
        s.tabs.forEachIndexed { i, t ->
            val on = t == tab
            val chip = text(getString(t), 14f, weight = if (on) 600 else 500).apply {
                gravity = Gravity.CENTER
                minHeight = dp(40)
                maxLines = 1
                setPadding(dp(18), 0, dp(18), 0)
                setTextColor(if (on) c.onPrimary else c.text)
                background = c.pressable(if (on) c.primary else c.high, dp(20).toFloat())
                isSelected = on
                setTag(R.id.settings_tab, t)
                setOnClickListener { selectTab(t) }
            }
            tabRow.addView(chip, Ui.lp(-2).apply { if (i > 0) marginStart = dp(8) })
            if (on) picked = chip
        }
        // The open Tab in view, for a row wider than the screen.
        picked?.let { v -> tabScroll.post { tabScroll.requestChildRectangleOnScreen(tabRow, android.graphics.Rect(v.left, 0, v.right, v.height), false) } }
    }

    private fun reshapeGroups() {
        for (i in 0 until body.childCount) (body.getChildAt(i) as? SettingGroup)?.reshape()
    }

    /** Builds [current] again where it was scrolled to, after a change its previews show. */
    private fun reshow() {
        val y = page.scrollY
        show(current, tab)
        page.post { page.scrollTo(0, y) }
        renderDrawer()
    }

    private fun general() {
        group {
            toggle(R.string.enabled, R.string.enabled_desc, { Prefs.enabled }) {
                Prefs.enabled = it
                applyHandle()
                StatusBarSwipe.instance?.refresh()
                TileService.requestListeningState(this, ComponentName(this, PanelTile::class.java))
            }
        }
        footnote(getString(R.string.setup_intro))
        progressCard()
        group(R.string.setup_permissions) {
            step(R.string.perm_listener, R.string.perm_listener_desc,
                done = { ListenerService.isEnabled(this) }, broken = { disconnected() },
                hint = {
                    when {
                        disconnected() -> getString(if (isXiaomi) R.string.perm_disconnected_xiaomi else R.string.perm_disconnected)
                        Build.VERSION.SDK_INT >= 33 && !ListenerService.isEnabled(this) -> getString(R.string.perm_restricted_hint)
                        else -> null
                    }
                }) { openListenerSettings() }
            step(R.string.perm_overlay, R.string.perm_overlay_desc, done = { Settings.canDrawOverlays(this) }) {
                open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        }
        if (isXiaomi) group(R.string.setup_xiaomi) {
            permission(R.string.perm_autostart, R.string.perm_autostart_desc, granted = null) {
                open(
                    Intent().setComponent(
                        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                    ),
                )
            }
            permission(R.string.perm_xiaomi, R.string.perm_xiaomi_desc, granted = null) {
                open(
                    Intent("miui.intent.action.APP_PERM_EDITOR")
                        .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
                        .putExtra("extra_pkgname", packageName),
                )
            }
        }
        group {
            segmented(R.string.settings_theme, themes.map { getString(it.second) }, themeIndex()) {
                if (Prefs.settingsTheme == themes[it].first) return@segmented
                Prefs.settingsTheme = themes[it].first
                // Let the pick show before the screen redraws in the new colours.
                body.postDelayed({ recreate() }, 150)
            }
        }
        autoUpdateNotice()
        usageNotice()
    }

    /**
     * Says once that Auto-update is on (ADR 0025), with the switch a tap away, and asks for what
     * lets updates install without waiting on a prompt: "Install unknown apps", and notifications
     * for when Android still asks. Gone once answered.
     */
    private fun autoUpdateNotice() {
        if (!Prefs.autoUpdate || Prefs.autoUpdateNoticed) return
        group {
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                addView(button(getString(R.string.usage_notice_off), filled = false) {
                    Prefs.autoUpdate = false
                    Prefs.autoUpdateNoticed = true
                    Updater.sync(this@SetupActivity)
                    reshow()
                }, Ui.lp(-2))
                val canInstall = packageManager.canRequestPackageInstalls()
                val answer = if (canInstall) R.string.usage_notice_ok else R.string.auto_update_notice_allow
                addView(button(getString(answer), filled = true) {
                    Prefs.autoUpdateNoticed = true
                    if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 0)
                    if (!canInstall) open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                    reshow()
                }, Ui.lp(-2).apply { marginStart = dp(8) })
            }
            item(R.string.auto_update_notice_title, getString(R.string.auto_update_notice_body), content = content)
        }
    }

    /** Says once that Usage data is on (ADR 0016), with the switch a tap away. Gone once answered. */
    private fun usageNotice() {
        if (Prefs.usageNoticed) return
        group {
            // One row: the link to what's sent on the left, the answer on the right.
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(text(getString(R.string.usage_data_whats_sent), 14f, weight = 600).apply {
                    setTextColor(c.primary)
                    minHeight = dp(40)
                    gravity = Gravity.CENTER_VERTICAL
                    setOnClickListener { openWhatsSent() }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(button(getString(R.string.usage_notice_off), filled = false) {
                    UsageData.set(false)
                    Prefs.usageNoticed = true
                    reshow()
                }, Ui.lp(-2))
                addView(button(getString(R.string.usage_notice_ok), filled = true) {
                    Prefs.usageNoticed = true
                    reshow()
                }, Ui.lp(-2).apply { marginStart = dp(8) })
            }
            item(R.string.usage_notice_title, getString(R.string.usage_notice_body), content = content)
        }
    }

    private fun openWhatsSent() = open(Intent(Intent.ACTION_VIEW, Uri.parse(USAGE_DATA_DOC)))

    /** How much of setup is left, in words, with a ring; "All set" once nothing is. */
    private fun progressCard() = progressCard({ stepsDone() }, setupSteps) {
        getString(when {
            !ListenerService.isEnabled(this) -> R.string.setup_next_listener
            disconnected() -> R.string.setup_next_reconnect
            !Settings.canDrawOverlays(this) -> R.string.setup_next_overlay
            else -> R.string.setup_done_desc
        })
    }

    /** A checklist's card: [done] of [total] on a ring, the steps left (or "All set"), and [next] under them. */
    private fun progressCard(done: () -> Int, total: Int, next: () -> String) {
        val ring = ProgressRing(this)
        val title = text("", 17f, weight = 600).apply { setTextColor(c.onPrimaryContainer) }
        val desc = text("", 13.5f).apply { setTextColor(c.onPrimaryContainer); alpha = 0.85f }
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = Ui.rounded(c.primaryContainer, dp(28).toFloat())
            addView(ring, LinearLayout.LayoutParams(dp(60), dp(60)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(desc, gap(4))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(16) })
        }, gap(16))
        refreshers += {
            val n = done()
            val left = total - n
            ring.set(n, total, c.onPrimaryContainer)
            title.text = if (left == 0) getString(R.string.setup_all_set)
            else resources.getQuantityString(R.plurals.setup_steps_left, left, left)
            desc.text = next()
        }
    }

    /** The Tutorial's parts, each with how far it got and a button to start, continue or redo it. */
    private fun tutorial() {
        footnote(getString(R.string.tutorial_intro), top = 6)
        group {
            Tutorial.Part.entries.forEach(::tutorialPart)
        }
    }

    private fun tutorialPart(part: Tutorial.Part) {
        val steps = Tutorial.steps(part).size
        val mark = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER }
        val status = text("", 13.5f, secondary = true)
        val start = button("", filled = true) {
            open(TutorialActivity.intent(this, part, fromStart = Tutorial.placeOf(part) == null && Tutorial.finished(part)))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(14), dp(18), dp(14))
            tag = part.title
            addView(mark, LinearLayout.LayoutParams(dp(28), dp(28)).apply { topMargin = dp(1) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(getString(part.title), 16f, weight = 500))
                addView(text(getString(part.desc), 13.5f, secondary = true), gap(3))
                addView(status, gap(6))
                addView(start, gap(12).apply { width = -2 })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
        }
        target.addView(row, Ui.lp())
        refreshers += {
            val place = Tutorial.placeOf(part)
            val done = Tutorial.finished(part)
            mark.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (done) setColor(c.goodContainer) else setStroke(dp(2), c.outline)
            }
            mark.setImageResource(if (done) R.drawable.ic_check else 0)
            mark.imageTintList = ColorStateList.valueOf(c.good)
            status.text = when {
                place != null -> getString(R.string.tutorial_part_at, place + 1, steps)
                done -> getString(R.string.tutorial_part_done)
                else -> resources.getQuantityString(R.plurals.tutorial_part_steps, steps, steps)
            }
            status.setTextColor(if (done && place == null) c.good else c.textSecondary)
            start.setText(when {
                place != null -> R.string.tutorial_continue_part
                done -> R.string.tutorial_again
                else -> R.string.tutorial_start
            })
        }
    }

    /** The gestures nobody can see: a row each, always a tap away in the drawer. */
    private fun tips() {
        group {
            listOf(
                R.string.tip_open_title to R.string.tip_open_body,
                R.string.tip_check_title to R.string.tip_check_body,
                R.string.tip_search_title to R.string.tip_search_body,
                R.string.tip_preview_title to R.string.tip_preview_body,
                R.string.tip_stacks_title to R.string.tip_stacks_body,
                R.string.tip_pictures_title to R.string.tip_pictures_body,
                R.string.tip_move_title to R.string.tip_move_body,
                R.string.tip_close_title to R.string.tip_close_body,
                R.string.tip_lock_title to R.string.tip_lock_body,
            ).forEach { (title, tip) -> item(title, getString(tip)) }
        }
    }

    private fun panel() {
        // On every Tab while it applies: Back failing over the home screen isn't one Tab's matter.
        sidebarNotice()
        if (tab == R.string.header_title) {
            header()
            return
        }
        // The list itself is [AppLevelsView], put in place of the page by [show]. Back from Android's
        // settings or the Panel, where a card's Preview sets levels, it shows them as they are now.
        if (tab == R.string.app_levels) {
            refreshers += { appLevels?.refresh() }
            return
        }
        group {
            item(null, getString(R.string.tile_hint), content = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(button(getString(R.string.open_panel), filled = true) { Panel.open(context) })
                if (Build.VERSION.SDK_INT >= 33) addView(button("+ " + getString(R.string.tile_label), filled = false) {
                    getSystemService(StatusBarManager::class.java).requestAddTileService(
                        ComponentName(context, PanelTile::class.java),
                        getString(R.string.tile_label),
                        Icon.createWithResource(context, R.drawable.ic_tile),
                        mainExecutor,
                    ) {}
                }, Ui.lp(-2).apply { marginStart = dp(8) })
            })
            toggle(R.string.swipe_to_clear, R.string.swipe_to_clear_desc, { Prefs.swipeToClear }) {
                Prefs.swipeToClear = it
            }
            segmented(R.string.animation_speed,
                listOf(getString(R.string.animation_quick), getString(R.string.animation_normal), getString(R.string.animation_relaxed)),
                Prefs.animationSpeed, note = getString(R.string.animation_speed_desc)) {
                Prefs.animationSpeed = it
            }
        }
    }

    /**
     * On HyperOS 4 with its Sidebar on, says why Back can't close the panel over the home screen,
     * with the Sidebar's switch a tap away. Gone once the Sidebar is off.
     */
    private fun sidebarNotice() {
        val blocks = HyperOsSidebar.blocksBack(this)
        // Back from turning the Sidebar off in Side toolbox, the page drops the notice.
        refreshers += { if (current == Section.PANEL && blocks != HyperOsSidebar.blocksBack(this)) body.post { reshow() } }
        if (!blocks) return
        group {
            item(R.string.sidebar_back_title, getString(R.string.sidebar_back_body), content = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                addView(button(getString(R.string.sidebar_back_open), filled = true) {
                    if (!tryOpen(HyperOsSidebar.settings)) open(Intent(Settings.ACTION_SETTINGS))
                }, Ui.lp(-2))
            })
        }
    }

    /**
     * How the Panel, Search and the lock-screen view look (ADR 0033): a Style, the Backdrop, card
     * opacity and colours, over a preview that follows every change as it's made.
     */
    private fun appearance() {
        val preview = AppearancePreview(this)
        group {
            item(null, content = preview)
            preview.layoutParams.height = dp(236)
            item(null, getString(R.string.appearance_try_desc), content = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(button(getString(R.string.open_panel), filled = false) { Panel.open(context) })
            })
        }
        if (tab == R.string.appearance_style) group {
            tiles(R.string.appearance_style,
                styles.map { (style, name) -> getString(name) to { AppearancePreview.thumbnail(this, style) } },
                columns = 4, selected = styles.indexOfFirst { it.first == Prefs.style },
                note = getString(if (Prefs.style == null) R.string.appearance_style_custom else R.string.appearance_style_desc)) {
                Prefs.applyStyle(styles[it].first)
                reshow()
            }
        }
        val offered = Backdrop.offered(this)
        if (tab == R.string.appearance_backdrop) group(R.string.appearance_backdrop) {
            slider(R.string.appearance_blur, 100 / Appearance.BLUR_STEP, Prefs.blur / Appearance.BLUR_STEP,
                label = { blurLabel(it * Appearance.BLUR_STEP) }, onDone = ::reshow) {
                Prefs.blur = it * Appearance.BLUR_STEP
                preview.refresh()
            }
            if (!offered) item(null, getString(if (Build.VERSION.SDK_INT >= 31) R.string.appearance_blur_off else R.string.appearance_blur_old))
            // One slider for the dim in use: the blurred one, or the one kept for no blur.
            val blurs = Backdrop.blurs(this)
            slider(R.string.appearance_dim, Appearance.DIM_MAX / Appearance.DIM_STEP, dimNow() / Appearance.DIM_STEP,
                label = { getString(R.string.appearance_dim, it * Appearance.DIM_STEP) }, onDone = ::reshow) {
                if (blurs) Prefs.dimBlurred = it * Appearance.DIM_STEP else Prefs.dimPlain = it * Appearance.DIM_STEP
                preview.refresh()
            }
            item(null, getString(if (blurs) R.string.appearance_dim_blurred else R.string.appearance_dim_plain))
        }
        if (tab == R.string.appearance_cards) group(R.string.appearance_cards) {
            val glass = Prefs.finish == Appearance.Finish.GLASS
            segmented(R.string.appearance_finish, finishes.map { getString(it.second) },
                finishes.indexOfFirst { it.first == Prefs.finish }, note = getString(R.string.appearance_finish_desc)) {
                Prefs.finish = finishes[it].first
                // Card opacity and colour turn on or off with it.
                reshow()
            }
            slider(R.string.appearance_opacity,
                (Appearance.OPACITY_MAX - Appearance.OPACITY_MIN) / Appearance.OPACITY_STEP,
                (Prefs.cardOpacity - Appearance.OPACITY_MIN) / Appearance.OPACITY_STEP,
                label = { getString(R.string.appearance_opacity, Appearance.OPACITY_MIN + it * Appearance.OPACITY_STEP) },
                onDone = ::reshow) {
                Prefs.cardOpacity = Appearance.OPACITY_MIN + it * Appearance.OPACITY_STEP
                preview.refresh()
            }.also { if (glass) unavailable(it) }
            // Glass takes the colour of what's behind it, and Stock elsewhere the phone's own (ADR 0035).
            val colourNote = when {
                glass -> R.string.appearance_card_colour_glass
                Prefs.systemCardColour -> R.string.appearance_card_colour_stock
                else -> R.string.appearance_card_colour_desc
            }
            segmented(R.string.appearance_card_colour, cardColours.map { getString(it.second) },
                cardColours.indexOfFirst { it.first == Prefs.cardColour }.takeUnless { Prefs.systemCardColour } ?: -1,
                note = getString(colourNote)) {
                val wasStock = Prefs.stock
                Prefs.cardColour = cardColours[it].first
                // Picked under Stock, it leaves Stock, so the Style tiles change too.
                if (wasStock) reshow() else preview.refresh()
            }.also { if (glass) unavailable(it) }
            accentRow(preview)
        }
        if (tab == R.string.appearance_cards && app.chronotif.BuildConfig.CUSTOM) {
            val floatingPreview = FloatingCardPreview(this)
            group(R.string.floating_appearance_group) {
                item(null, content = floatingPreview)
                segmented(R.string.floating_notification_grouping, listOf(
                    getString(R.string.floating_group_chronological),
                    getString(R.string.floating_group_application)),
                    if (Prefs.floatingGroupByApp) 1 else 0,
                    note = getString(R.string.floating_notification_grouping_desc)) {
                    Prefs.floatingGroupByApp = it == 1
                    changed()
                    StatusBarSwipe.instance?.refresh()
                    reshow()
                }
                tiles(R.string.floating_group_colour_style, listOf(
                    R.string.floating_group_colour_original, R.string.floating_group_colour_neutral,
                    R.string.floating_group_colour_muted, R.string.floating_group_colour_pastel,
                    R.string.floating_group_colour_app, R.string.floating_group_colour_vibrant).map { getString(it) to null },
                    columns = 2, selected = Prefs.floatingGroupColourStyle,
                    note = getString(R.string.floating_group_colour_style_desc)) {
                    Prefs.floatingGroupColourStyle = it
                    floatingPreview.refresh()
                    changed()
                    StatusBarSwipe.instance?.refresh()
                    reshow()
                }
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    item(R.string.refraction_lab_title, getString(R.string.refraction_lab_desc),
                        onClick = {
                            val demo = RefractionLabPreview(this)
                            android.app.AlertDialog.Builder(this)
                                .setTitle(R.string.refraction_lab_title)
                                .setView(demo)
                                .setPositiveButton(android.R.string.ok, null)
                                .show()
                        })
                }
                toggle(R.string.floating_samsung_style, R.string.floating_samsung_style_desc, { Prefs.floatingSamsungStyle }) {
                    Prefs.floatingSamsungStyle = it
                    floatingPreview.refresh()
                    changed()
                    StatusBarSwipe.instance?.refresh()
                    reshow()
                }
                if (Prefs.floatingSamsungStyle) {
                    segmented(R.string.floating_samsung_variant, listOf(
                        getString(R.string.floating_samsung_variant_dark),
                        getString(R.string.floating_samsung_variant_light)),
                        if (Prefs.floatingSamsungLight) 1 else 0) {
                        Prefs.floatingSamsungLight = it == 1
                        Prefs.floatingSamsungBackground = "auto"
                        Prefs.floatingSamsungText = "auto"
                        floatingPreview.refresh()
                        changed()
                        StatusBarSwipe.instance?.refresh()
                        reshow()
                    }
                    item(R.string.floating_background_colour, floatingColourLabel(Prefs.floatingSamsungBackground),
                        onClick = { chooseFloatingColour(floatingPreview, glass = false, background = true) })
                    item(R.string.floating_text_colour, floatingColourLabel(Prefs.floatingSamsungText),
                        onClick = { chooseFloatingColour(floatingPreview, glass = false) })
                    toggle(R.string.floating_samsung_outline, R.string.floating_samsung_outline_desc,
                        { Prefs.floatingSamsungOutline }) {
                        Prefs.floatingSamsungOutline = it
                        floatingPreview.refresh()
                        changed()
                        StatusBarSwipe.instance?.refresh()
                    }
                    item(R.string.floating_samsung_stack_colour, floatingColourLabel(Prefs.floatingSamsungStackColour),
                        onClick = { chooseFloatingColour(floatingPreview, glass = false, stack = true) })
                    slider(R.string.floating_samsung_stack_darkness, 40, Prefs.floatingSamsungStackDarkness,
                        label = { getString(R.string.floating_samsung_stack_darkness_value, it) }) {
                        Prefs.floatingSamsungStackDarkness = it
                        floatingPreview.refresh()
                    }
                    item(null, getString(R.string.floating_samsung_stack_darkness_desc))
                    slider(R.string.floating_samsung_opacity, 100, Prefs.floatingSamsungOpacity,
                        label = { getString(R.string.floating_samsung_opacity_value, it) }) {
                        Prefs.floatingSamsungOpacity = it
                        floatingPreview.refresh()
                    }
                } else {
                tiles(R.string.floating_card_shape, floatingShapeLabels().map { getString(it) to null },
                    columns = 2, selected = Prefs.floatingCardShape, note = getString(R.string.floating_card_shape_desc)) {
                    Prefs.floatingCardShape = it
                    floatingPreview.refresh()
                }
                toggle(R.string.floating_samsung_outline, R.string.floating_samsung_outline_desc,
                    { Prefs.floatingOtherCardOutline }) {
                    Prefs.floatingOtherCardOutline = it
                    floatingPreview.refresh()
                    changed()
                    StatusBarSwipe.instance?.refresh()
                }
                item(R.string.floating_background_colour, floatingColourLabel(Prefs.floatingBackgroundColour),
                    onClick = { chooseFloatingColour(floatingPreview, glass = false, background = true) })
                item(null, getString(R.string.floating_background_colour_desc))
                item(R.string.floating_text_colour, floatingTextColourLabel(),
                    onClick = { chooseFloatingColour(floatingPreview, glass = false) })
                slider(R.string.floating_card_font, 10, Prefs.floatingCardFont - 12,
                    label = { getString(R.string.floating_card_font_value, it + 12) }) {
                    Prefs.floatingCardFont = it + 12
                    floatingPreview.refresh()
                }
                slider(R.string.floating_action_gap, 16, Prefs.floatingActionGap - 8,
                    label = { getString(R.string.floating_action_gap_value, it + 8) }) {
                    Prefs.floatingActionGap = it + 8
                    floatingPreview.refresh()
                }
                toggle(R.string.floating_live_glass, R.string.floating_live_glass_desc,
                    { Prefs.floatingLiveGlass }) {
                    Prefs.floatingLiveGlass = it
                    floatingPreview.refresh()
                    changed()
                    reshow()
                }
                if (Prefs.floatingLiveGlass) {
                    slider(R.string.floating_live_tint, 100, Prefs.floatingLiveTint,
                        label = { getString(R.string.floating_live_tint) + ": $it%" }) {
                        Prefs.floatingLiveTint = it
                        floatingPreview.refresh()
                    }
                    slider(R.string.floating_live_rim, 100, Prefs.floatingLiveRim,
                        label = { getString(R.string.floating_live_rim) + ": $it%" }) {
                        Prefs.floatingLiveRim = it
                        floatingPreview.refresh()
                    }
                    if (Build.VERSION.SDK_INT >= 31) {
                        slider(R.string.floating_live_blur, 100, Prefs.floatingLiveBlur,
                            label = { getString(R.string.floating_live_blur) + ": $it%" }) {
                            Prefs.floatingLiveBlur = it
                        }
                        item(null, getString(R.string.floating_live_blur_desc))
                        if (!Backdrop.offered(this)) item(null, getString(R.string.floating_live_blur_unavailable))
                    }
                }
                if (Build.VERSION.SDK_INT >= 33 && !Prefs.floatingLiveGlass) {
                    toggle(R.string.floating_refraction, R.string.floating_refraction_desc,
                        { Prefs.floatingRefraction }) {
                        Prefs.floatingRefraction = it
                        changed()
                        reshow()
                    }
                    if (Prefs.floatingRefraction) {
                        item(R.string.floating_refraction_pick, getString(
                            if (FloatingRefraction.hasImage(this)) R.string.floating_refraction_ready
                            else R.string.floating_refraction_missing), onClick = {
                            try {
                                @Suppress("DEPRECATION")
                                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    type = "image/*"
                                }, REQUEST_REFRACTION_IMAGE)
                            } catch (_: ActivityNotFoundException) {
                                android.widget.Toast.makeText(this, R.string.floating_refraction_failed,
                                    android.widget.Toast.LENGTH_SHORT).show()
                            }
                        })
                        slider(R.string.floating_refraction_strength, 100, Prefs.floatingRefractionStrength,
                            label = { getString(R.string.floating_refraction_strength) + ": $it%" }) { Prefs.floatingRefractionStrength = it }
                        slider(R.string.floating_refraction_tint, 100, Prefs.floatingRefractionTint,
                            label = { getString(R.string.floating_refraction_tint) + ": $it%" }) { Prefs.floatingRefractionTint = it }
                        slider(R.string.floating_refraction_blur, 100, Prefs.floatingRefractionBlur,
                            label = { getString(R.string.floating_refraction_blur) + ": $it%" }) { Prefs.floatingRefractionBlur = it }
                        slider(R.string.floating_refraction_rim, 100, Prefs.floatingRefractionRim,
                            label = { getString(R.string.floating_refraction_rim) + ": $it%" }) { Prefs.floatingRefractionRim = it }
                        slider(R.string.floating_refraction_zoom, 60, Prefs.floatingRefractionZoom - 100,
                            label = { getString(R.string.floating_refraction_zoom) + ": ${it + 100}%" }) { Prefs.floatingRefractionZoom = it + 100 }
                        slider(R.string.floating_refraction_offset_x, 40, Prefs.floatingRefractionOffsetX + 20,
                            label = { getString(R.string.floating_refraction_offset_x) + ": ${it - 20}%" }) { Prefs.floatingRefractionOffsetX = it - 20 }
                        slider(R.string.floating_refraction_offset_y, 40, Prefs.floatingRefractionOffsetY + 20,
                            label = { getString(R.string.floating_refraction_offset_y) + ": ${it - 20}%" }) { Prefs.floatingRefractionOffsetY = it - 20 }
                        item(R.string.floating_refraction_reset, onClick = {
                            Prefs.resetFloatingRefractionTuning()
                            changed()
                            reshow()
                        })
                        if (FloatingRefraction.hasImage(this)) item(R.string.floating_refraction_clear, onClick = {
                            FloatingRefraction.clear(this)
                            changed()
                            reshow()
                        })
                    }
                }
                toggle(R.string.floating_enhanced_glass, R.string.floating_enhanced_glass_desc,
                     { Prefs.floatingEnhancedGlass }) {
                     Prefs.floatingEnhancedGlass = it
                     floatingPreview.refresh()
                     changed()
                     StatusBarSwipe.instance?.refresh()
                 }
                 slider(R.string.floating_glass_intensity, 100,
                    FloatingCardAppearance.displayedOpacity(Prefs.floatingGlassOpacity, Prefs.floatingGlassIntensity),
                    label = { getString(R.string.floating_glass_intensity_value, it) }) {
                    Prefs.floatingGlassOpacity = it
                    floatingPreview.refresh()
                }
                item(R.string.floating_glass_colour, floatingColourLabel(Prefs.floatingGlassColour),
                    onClick = { chooseFloatingColour(floatingPreview, glass = true) })
                slider(R.string.floating_text_opacity, 100, Prefs.floatingTextOpacity,
                    label = { getString(R.string.floating_text_opacity_value, it) }) {
                    Prefs.floatingTextOpacity = it
                    floatingPreview.refresh()
                }
                segmented(R.string.floating_glass_tint, listOf(getString(R.string.floating_glass_neutral),
                    getString(R.string.floating_glass_cool)), Prefs.floatingGlassTint,
                    note = getString(R.string.floating_glass_note)) {
                    Prefs.floatingGlassTint = it
                    floatingPreview.refresh()
                }
                slider(R.string.floating_card_depth, 12, Prefs.floatingCardDepth,
                    label = { getString(R.string.floating_card_depth_value, it) }) {
                    Prefs.floatingCardDepth = it
                    floatingPreview.refresh()
                }
                item(null, getString(R.string.floating_card_depth_desc))
                }
                item(R.string.floating_appearance_reset, onClick = {
                    Prefs.resetFloatingAppearance()
                    changed()
                    StatusBarSwipe.instance?.refresh()
                    reshow()
                })
            }
        }
        footnote(getString(R.string.appearance_lock_note))
    }

    /**
     * The Accent colour in one line: the wallpaper's, the fixed ones, then the colour picker,
     * shrunk to fit a narrow screen rather than wrapping.
     */
    private fun floatingShapeLabels() = listOf(
        R.string.floating_shape_classic, R.string.floating_shape_rounded, R.string.floating_shape_pill,
        R.string.floating_shape_glass)

    private fun floatingTextColourLabel(): String = floatingColourLabel(Prefs.floatingTextColour)

    private fun floatingColourLabel(value: String): String = when (value.uppercase(java.util.Locale.ROOT)) {
        "AUTO" -> getString(R.string.floating_colour_auto)
        "#FFFFFF" -> getString(R.string.colour_white)
        "#000000" -> getString(R.string.colour_black)
        "#BDBDBD" -> getString(R.string.colour_grey)
        "#2F2F2F" -> getString(R.string.floating_samsung_dark)
        else -> value
    }

    private fun chooseFloatingColour(preview: FloatingCardPreview, glass: Boolean, background: Boolean = false, stack: Boolean = false) {
        val current = when {
            stack -> Prefs.floatingSamsungStackColour
            background -> if (Prefs.floatingSamsungStyle) Prefs.floatingSamsungBackground else Prefs.floatingBackgroundColour
            glass -> Prefs.floatingGlassColour
            else -> if (Prefs.floatingSamsungStyle) Prefs.floatingSamsungText else Prefs.floatingTextColour
        }
        val presets = listOf("auto", "#FFFFFF", "#000000", "#BDBDBD", "#A6D5FF", "#B8E8D0", "#EEDCA7", "#E3C5FF") +
            if (background) listOf("#2F2F2F") else emptyList()
        val labels = listOf(getString(R.string.floating_colour_auto), getString(R.string.colour_white),
            getString(R.string.colour_black), getString(R.string.colour_grey), getString(R.string.colour_blue),
            getString(R.string.colour_green), getString(R.string.floating_colour_gold), getString(R.string.colour_purple),
            ) + (if (background) listOf(getString(R.string.floating_samsung_dark)) else emptyList()) +
            listOf(getString(R.string.floating_colour_hex))
        val selected = presets.indexOfFirst { it.equals(current, ignoreCase = true) }
            .takeIf { it >= 0 } ?: presets.size
        fun applyColour(value: String) {
            when {
                stack -> Prefs.floatingSamsungStackColour = value
                background -> if (Prefs.floatingSamsungStyle) Prefs.floatingSamsungBackground = value
                    else Prefs.floatingBackgroundColour = value
                glass -> Prefs.floatingGlassColour = value
                else -> if (Prefs.floatingSamsungStyle) Prefs.floatingSamsungText = value
                    else Prefs.floatingTextColour = value
            }
            preview.refresh()
            changed()
            StatusBarSwipe.instance?.refresh()
            reshow()
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(when {
                stack -> R.string.floating_samsung_stack_colour
                background -> R.string.floating_background_colour
                glass -> R.string.floating_glass_colour
                else -> R.string.floating_text_colour
            })
            .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, which ->
                dialog.dismiss()
                if (which < presets.size) applyColour(presets[which])
                else {
                    val field = android.widget.EditText(this).apply {
                        setSingleLine(true)
                        hint = "#RRGGBB"
                        setText(current.takeIf { FloatingCardAppearance.rgb(it) != null } ?: "#FFFFFF")
                        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                        selectAll()
                    }
                    val frame = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(24), dp(4), dp(24), dp(4))
                        addView(field, Ui.lp())
                    }
                    val custom = android.app.AlertDialog.Builder(this)
                        .setTitle(R.string.floating_colour_hex)
                        .setMessage(R.string.floating_colour_hex_desc)
                        .setView(frame)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(android.R.string.ok, null).create()
                    custom.show()
                    custom.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val raw = field.text.toString().trim()
                        val hex = (if (raw.startsWith("#")) raw else "#$raw").uppercase(java.util.Locale.ROOT)
                        if (FloatingCardAppearance.rgb(hex) == null) field.error = getString(R.string.floating_colour_invalid)
                        else {
                            custom.dismiss()
                            applyColour(hex)
                        }
                    }
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun accentRow(preview: AppearancePreview) {
        val fixed = accents.filter { it.first != Appearance.Accent.CUSTOM }
        val count = fixed.size + 1
        val gapPx = dp(6)
        val sideWidth = if (wide) drawerWidth else 0
        val room = resources.displayMetrics.widthPixels - sideWidth - dp(32 + 36)
        val size = minOf(dp(40), (room - gapPx * (count - 1)) / count)
        val views = fixed.map { (a, name) ->
            Swatch(this, a.rgb ?: (Ui.wallpaperAccent(this) and 0xFFFFFF), c.high, c.primary).apply {
                contentDescription = getString(name)
            }
        }
        val picker = RainbowSwatch(this, c.primary).apply { contentDescription = getString(R.string.accent_custom) }
        fun mark() {
            views.forEachIndexed { i, v -> v.picked = fixed[i].first == Prefs.accent; v.isSelected = v.picked }
            picker.custom = if (Prefs.accent == Appearance.Accent.CUSTOM) Prefs.accentCustom.rgb else null
            picker.isSelected = picker.custom != null
        }
        fun use(a: Appearance.Accent) {
            Prefs.accent = a
            mark()
            preview.refresh()
            changed()
            // The edge handle's New tint follows the Accent colour unless it has its own.
            applyHandle()
            // Settings' own colours follow it too (ADR 0037). Let the pick show before the screen
            // redraws in them.
            body.postDelayed({ recreate() }, 150)
        }
        views.forEachIndexed { i, v -> v.setOnClickListener { use(fixed[i].first) } }
        picker.setOnClickListener {
            // Light or dark as Settings is, so the picker's labels read on it.
            val theme = if (c.dark) android.R.style.Theme_DeviceDefault_Dialog_Alert
            else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
            val builder = android.app.AlertDialog.Builder(this, theme)
            val pick = ColourPicker(builder.context, Prefs.accentCustom)
            builder
                .setTitle(R.string.accent_custom_title)
                .setView(pick)
                .setPositiveButton(R.string.accent_custom_use) { _, _ ->
                    Prefs.accentCustom = pick.colour
                    use(Appearance.Accent.CUSTOM)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        mark()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        (views + picker).forEachIndexed { i, v ->
            row.addView(v, LinearLayout.LayoutParams(size, size).apply { if (i > 0) marginStart = gapPx })
        }
        item(R.string.appearance_accent, null, content = row).also { labelStyle(it, R.string.appearance_accent) }
    }

    /**
     * Greys out a setting that the Card finish has set aside, leaving its note readable so it
     * can say why.
     */
    private fun unavailable(row: View) {
        fun off(v: View) {
            v.isEnabled = false
            v.isClickable = false
            if (v is ViewGroup) for (i in 0 until v.childCount) off(v.getChildAt(i))
        }
        off(row)
        val content = (row as ViewGroup).getChildAt(row.childCount - 1)
        content.alpha = 0.38f
    }

    private fun blurLabel(blur: Int) =
        if (blur == 0) getString(R.string.appearance_blur_none) else getString(R.string.appearance_blur, blur)

    /** The dim in use now: kept for a blurred Backdrop, or for one without. */
    private fun dimNow() = if (Backdrop.blurs(this)) Prefs.dimBlurred else Prefs.dimPlain

    private fun styleName() = getString(styles.firstOrNull { it.first == Prefs.style }?.second ?: R.string.style_custom)

    private fun handle() {
        when (tab) {
            R.string.handle_gestures -> handleGestures()
            R.string.handle_look -> handleLook()
            R.string.handle_colours -> handleColours()
            R.string.handle_placement -> handlePlacement()
        }
    }

    /** The handle's switch, then what each Handle gesture does (ADR 0022). */
    private fun handleGestures() {
        group {
            toggle(R.string.handle_enabled, R.string.handle_enabled_desc, { Prefs.handleEnabled }) {
                Prefs.handleEnabled = it
                applyHandle()
            }
        }
        group(R.string.handle_gestures) {
            app.chronotif.core.HandleGesture.entries.forEach { gestureRow(it) }
        }
        footnote(getString(R.string.handle_gestures_desc))
    }

    private fun handleLook() {
        group(R.string.handle_look) {
            segmented(R.string.handle_side, listOf(getString(R.string.side_left), getString(R.string.side_right)),
                if (Prefs.handleRight) 1 else 0) {
                Prefs.handleRight = it == 1
                applyHandle()
            }
            tiles(R.string.handle_shape, shapes.map { (name, shape) -> getString(name) to { EdgeHandle.preview(this, shape) } },
                columns = 3, selected = shapes.indexOfFirst { it.second == Prefs.handleShape }) {
                Prefs.handleShape = shapes[it].second
                applyHandle()
            }
            segmented(R.string.handle_fill, looks.map { getString(it.second) }, looks.indexOfFirst { it.first == Prefs.handleLook },
                note = getString(R.string.fill_count_desc)) {
                Prefs.handleLook = looks[it].first
                applyHandle()
                reshow()
            }
            // The handle follows the slider live; the shape previews catch up when it's let go.
            slider(R.string.handle_opacity, (Prefs.HANDLE_OPACITY_MAX - Prefs.HANDLE_OPACITY_MIN) / Prefs.HANDLE_OPACITY_STEP,
                (Prefs.handleOpacity - Prefs.HANDLE_OPACITY_MIN) / Prefs.HANDLE_OPACITY_STEP,
                label = { opacityLabel(Prefs.HANDLE_OPACITY_MIN + it * Prefs.HANDLE_OPACITY_STEP) }, onDone = ::reshow) {
                Prefs.handleOpacity = Prefs.HANDLE_OPACITY_MIN + it * Prefs.HANDLE_OPACITY_STEP
                applyHandle()
            }
        }
    }

    private fun handleColours() {
        group(R.string.handle_colours) {
            swatches(R.string.handle_colour, usualColours.map { EdgeHandle.idleColour(it.first) },
                usualColours.map { it.second }, usualColours.indexOfFirst { it.first == Prefs.handleColour }) {
                Prefs.handleColour = usualColours[it].first
                applyHandle()
                reshow()
            }
            swatches(R.string.handle_new_colour, newColours.map { EdgeHandle.newColour(this, it.first) },
                newColours.map { it.second }, newColours.indexOfFirst { it.first == Prefs.handleNewColour }) {
                Prefs.handleNewColour = newColours[it].first
                applyHandle()
            }
        }
    }

    private fun handlePlacement() {
        group(R.string.handle_placement) {
            slider(R.string.handle_position, 100, (Prefs.handleY * 100).toInt()) {
                Prefs.handleY = it / 100f
                applyHandle()
            }
            toggle(R.string.handle_landscape, null, { Prefs.handleHideLandscape }) {
                Prefs.handleHideLandscape = it
                applyHandle()
            }
        }
    }

    private fun swipe() {
        // The feature is optional, so the restricted-settings hint waits until someone tries it.
        var swipeAsked = false
        group {
            permission(R.string.status_swipe_title, R.string.status_swipe_desc,
                granted = { StatusBarSwipe.isEnabled(this) },
                broken = { settled && StatusBarSwipe.isEnabled(this) && StatusBarSwipe.instance == null }) {
                swipeAsked = true
                open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            val swipeRestricted = item(null, getString(R.string.perm_restricted_hint))
            refreshers += {
                swipeRestricted.visibility =
                    if (Build.VERSION.SDK_INT >= 33 && swipeAsked && !StatusBarSwipe.isEnabled(this)) View.VISIBLE else View.GONE
            }
            toggle(R.string.status_swipe_enabled, null, { Prefs.statusSwipeEnabled }) {
                Prefs.statusSwipeEnabled = it
                StatusBarSwipe.instance?.refresh()
            }
        }
    }

    private fun lock() {
        when (tab) {
            R.string.lock_clock -> lockClock()
            R.string.lock_shortcuts -> lockShortcuts()
            else -> lockGeneral()
        }
    }

    /** When the lock-screen view shows, what it hides, Double-tap to sleep and the fingerprint fit. */
    private fun lockGeneral() {
        group {
            if (app.chronotif.BuildConfig.CUSTOM) {
                item(R.string.lock_mode, getString(R.string.lock_off))
                toggle(R.string.floating_lock_cards, R.string.floating_lock_cards_desc, { Prefs.floatingLockCards }) {
                    Prefs.floatingLockCards = it
                    StatusBarSwipe.instance?.refresh()
                }
                toggle(R.string.floating_foreground_enabled, R.string.floating_foreground_desc, { Prefs.floatingForegroundExclusions }) {
                    Prefs.floatingForegroundExclusions = it
                    StatusBarSwipe.instance?.refresh()
                }
                item(R.string.floating_foreground_apps,
                    getString(R.string.floating_foreground_count, Prefs.floatingForegroundApps.size),
                    onClick = {
                        ForegroundAppPicker.show(this) {
                            StatusBarSwipe.instance?.refresh()
                            changed()
                            reshow()
                        }
                    })
                toggle(R.string.floating_lock_media, R.string.floating_lock_media_desc, { Prefs.floatingLockMedia }) {
                    Prefs.floatingLockMedia = it
                    StatusBarSwipe.instance?.refresh()
                }
                toggle(R.string.floating_recent_app_icons, R.string.floating_recent_app_icons_desc, { Prefs.floatingRecentAppIcons }) {
                    Prefs.floatingRecentAppIcons = it
                }
                toggle(R.string.floating_start_in_main_stack, R.string.floating_start_in_main_stack_desc, { Prefs.floatingStartInMainStack }) {
                    Prefs.floatingStartInMainStack = it
                }
                toggle(R.string.floating_media_below, R.string.floating_media_below_desc, { Prefs.floatingMediaBelow }) {
                    Prefs.floatingMediaBelow = it
                    StatusBarSwipe.instance?.refresh()
                }
                toggle(R.string.floating_icons_below, R.string.floating_icons_below_desc, { Prefs.floatingIconsBelow }) {
                    Prefs.floatingIconsBelow = it
                    StatusBarSwipe.instance?.refresh()
                }
                toggle(R.string.floating_pin_icons, R.string.floating_pin_icons_desc, { Prefs.floatingPinIcons }) {
                    Prefs.floatingPinIcons = it
                    StatusBarSwipe.instance?.refresh()
                }
                toggle(R.string.floating_whole_card_fit, R.string.floating_whole_card_fit_desc, { Prefs.floatingWholeCardFit }) {
                    Prefs.floatingWholeCardFit = it
                    StatusBarSwipe.instance?.refresh()
                }
                toggle(R.string.floating_swipe_open_individual, R.string.floating_swipe_open_individual_desc, { Prefs.floatingSwipeOpenIndividual }) {
                    Prefs.floatingSwipeOpenIndividual = it
                }
                toggle(R.string.floating_swipe_open_group, R.string.floating_swipe_open_group_desc, { Prefs.floatingSwipeOpenGroup }) {
                    Prefs.floatingSwipeOpenGroup = it
                }
                toggle(R.string.floating_swipe_middle_fold, R.string.floating_swipe_middle_fold_desc, { Prefs.floatingSwipeMiddleFold }) {
                    Prefs.floatingSwipeMiddleFold = it
                }
                toggle(R.string.floating_swipe_close, R.string.floating_swipe_close_desc, { Prefs.floatingSwipeClose }) {
                    Prefs.floatingSwipeClose = it
                }
                 toggle(R.string.floating_lock_sync_dismiss, R.string.floating_lock_sync_dismiss_desc, { Prefs.floatingLockSyncDismiss }) {
                    Prefs.floatingLockSyncDismiss = it
                    StatusBarSwipe.instance?.refresh()
                }
                slider(R.string.floating_card_lift, 12, Prefs.floatingCardLift,
                    label = { "${getString(R.string.floating_card_lift)}: $it%" }) {
                    Prefs.floatingCardLift = it
                    StatusBarSwipe.instance?.refresh()
                }
                permission(R.string.floating_lock_access, R.string.floating_lock_access_desc,
                    granted = { StatusBarSwipe.isEnabled(this) },
                    broken = { settled && StatusBarSwipe.isEnabled(this) && StatusBarSwipe.instance == null }) {
                    open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            } else {
                tiles(R.string.lock_mode, lockModes.map { getString(it) to null },
                    columns = 3, selected = Prefs.lockMode) { Prefs.lockMode = it }
            }
            toggle(R.string.lock_privacy, R.string.lock_privacy_desc, { Prefs.lockHideContent }) {
                Prefs.lockHideContent = it
            }
            toggle(R.string.lock_double_tap, R.string.lock_double_tap_desc, { Prefs.lockDoubleTapSleep }) {
                Prefs.lockDoubleTapSleep = it
            }
            // On every phone: some with a sensor under the screen don't say so (a Xiaomi 17T).
            val fitted = Prefs.fingerprintTop > 0f
            val fit = button(getString(if (fitted) R.string.fingerprint_fit_again else R.string.fingerprint_fit_button), filled = false) {
                open(Intent(this, FingerprintFitActivity::class.java))
            }
            item(R.string.fingerprint_fit, fingerprintDesc(), trailing = fit)
            // Back from fitting or removing the fit: show which it is now.
            refreshers += { if (current == Section.LOCK && fitted != Prefs.fingerprintTop > 0f) body.post { reshow() } }
        }
    }

    /** Where the lock-screen view's clock rests and how big it is (ADR 0036), over a preview that follows. */
    private fun lockClock() {
        val preview = LockClockPreview(this)
        group(R.string.lock_clock) {
            item(null, content = FrameLayout(this).apply {
                addView(preview, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL))
            })
            slider(R.string.lock_clock_position, LockClock.POSITION_MAX / LockClock.POSITION_STEP, Prefs.lockClockPosition / LockClock.POSITION_STEP,
                label = { lockClockPositionLabel(it * LockClock.POSITION_STEP) }) {
                Prefs.lockClockPosition = it * LockClock.POSITION_STEP
                preview.refresh()
            }
            slider(R.string.lock_clock_size, LockClock.SIZE_MAX - LockClock.SIZE_MIN, Prefs.lockClockSize - LockClock.SIZE_MIN,
                label = { getString(R.string.lock_clock_size, LockClock.SIZE_MIN + it) }) {
                Prefs.lockClockSize = LockClock.SIZE_MIN + it
                preview.refresh()
            }
            item(null, getString(R.string.lock_clock_desc))
        }
    }

    private fun lockClockPositionLabel(position: Int) =
        if (position == 0) getString(R.string.lock_clock_position_top) else getString(R.string.lock_clock_position, position)

    /** What Fit to your fingerprint sensor says: whether it's fitted, or whether the phone says it has one. */
    private fun fingerprintDesc() = getString(when {
        Prefs.fingerprintTop > 0f -> R.string.fingerprint_fit_desc_fitted
        FingerprintSensor.present(this) -> R.string.fingerprint_fit_desc
        else -> R.string.fingerprint_fit_desc_unknown
    })

    private fun clockSizeLabel(size: Int) = getString(R.string.header_clock_size, size)

    private fun opacityLabel(percent: Int) = getString(R.string.handle_opacity, percent)

    private fun themeIndex() = themes.indexOfFirst { it.first == Prefs.settingsTheme }.coerceAtLeast(0)

    /** The two Lock-screen shortcuts, the QR scanner's need for Google Lens (ADR 0017), and its tile. */
    private fun lockShortcuts() {
        val lens = app.chronotif.GoogleLens.installed(this)
        val haptics = app.chronotif.Haptics.on(this)
        group(R.string.lock_shortcuts) {
            slot(R.string.lock_shortcut_left, left = true, lens)
            slot(R.string.lock_shortcut_right, left = false, lens)
            // Android drops every app's touch vibration while it's off, so holding a shortcut can't be felt.
            if (!haptics) item(R.string.lock_shortcut_haptics_off, getString(R.string.lock_shortcut_haptics_off_desc),
                trailing = button(getString(R.string.lock_shortcut_haptics_open), filled = false) {
                    open(Intent(Settings.ACTION_SOUND_SETTINGS))
                })
            if (!lens) {
                item(R.string.qr_scanner, getString(R.string.qr_needs_lens),
                    trailing = button(getString(R.string.qr_get_lens), filled = false) { app.chronotif.GoogleLens.get(this) })
            } else if (Build.VERSION.SDK_INT >= 33 && !Prefs.qrTileAdded) {
                item(null, getString(R.string.qr_tile_hint), content = LinearLayout(this).apply {
                    addView(button("+ " + getString(R.string.qr_tile_label), filled = false) {
                        getSystemService(StatusBarManager::class.java).requestAddTileService(
                            ComponentName(context, app.chronotif.QrTile::class.java),
                            getString(R.string.qr_tile_label),
                            Icon.createWithResource(context, R.drawable.ic_qr),
                            mainExecutor,
                        ) { body.post { if (current == Section.LOCK) reshow() } }
                    })
                })
            }
        }
        footnote(getString(R.string.lock_shortcuts_desc))
        // Back from the Play Store with Lens, or from Quick Settings with the tile: show it.
        val tile = Prefs.qrTileAdded
        refreshers += {
            if (current == Section.LOCK && (lens != app.chronotif.GoogleLens.installed(this) || tile != Prefs.qrTileAdded ||
                    haptics != app.chronotif.Haptics.on(this))) {
                body.post { reshow() }
            }
        }
    }

    /** A Handle gesture's row: what it does, with its icon, and a sheet to change it. */
    private fun gestureRow(g: app.chronotif.core.HandleGesture) {
        val action = Prefs.handleAction(g)
        val appKey = Prefs.handleActionApp(g)
        val lens = app.chronotif.GoogleLens.installed(this)
        // Tap waits to tell one tap from two only while Double-tap does something.
        val desc = if (g == app.chronotif.core.HandleGesture.DOUBLE_TAP && action != app.chronotif.core.HandleAction.NONE)
            getString(R.string.handle_double_tap_wait) else null
        item(gestureTitle(g), desc, trailing = actionValue(action, appKey), onClick = {
            ShortcutPicker(this, c, getString(gestureTitle(g)), app.chronotif.core.HandleAction.entries, action, appKey, lens) { picked, chosen ->
                if (picked == app.chronotif.core.HandleAction.QR_SCANNER && !lens) {
                    showLensMissing(this, unlockFirst = { it() })
                    return@ShortcutPicker
                }
                Prefs.setHandleAction(g, picked, chosen?.let { app.chronotif.Launchables.key(this, it) })
                reshow()
            }.show()
        })
    }

    private fun gestureTitle(g: app.chronotif.core.HandleGesture) = when (g) {
        app.chronotif.core.HandleGesture.TAP -> R.string.handle_gesture_tap
        app.chronotif.core.HandleGesture.DOUBLE_TAP -> R.string.handle_gesture_double_tap
        app.chronotif.core.HandleGesture.HOLD -> R.string.handle_gesture_hold
        app.chronotif.core.HandleGesture.SWIPE_DOWN -> R.string.handle_gesture_swipe_down
        app.chronotif.core.HandleGesture.SWIPE_UP -> R.string.handle_gesture_swipe_up
        app.chronotif.core.HandleGesture.SWIPE_INWARD -> R.string.handle_gesture_swipe_inward
    }

    /** What a gesture or corner is set to, for its row: the action's name and icon, or the app's. */
    private fun actionValue(action: app.chronotif.core.HandleAction, appKey: String?): View {
        val chosen = if (action == app.chronotif.core.HandleAction.APP) app.chronotif.Launchables.find(this, appKey) else null
        val now = when {
            action != app.chronotif.core.HandleAction.APP -> getString(ShortcutPicker.label(action))
            else -> chosen?.label ?: getString(R.string.lock_shortcut_app_missing)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val icon = ImageView(context)
            val res = ShortcutPicker.icon(action)
            if (res != null) {
                icon.setImageResource(res)
                icon.imageTintList = ColorStateList.valueOf(c.textSecondary)
                icon.setPadding(dp(2), dp(2), dp(2), dp(2))
            } else if (chosen != null) {
                app.chronotif.Launchables.icon(context, chosen) { icon.setImageDrawable(RoundedIcon(it)) }
            }
            if (res != null || chosen != null) addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) })
            addView(text(now, 14f, secondary = true).apply { maxLines = 1 })
        }
    }

    /** One corner's row: what it's set to, with its icon, and a sheet to change it. */
    private fun slot(title: Int, left: Boolean, lens: Boolean) {
        val kind = if (left) Prefs.lockShortcutLeft else Prefs.lockShortcutRight
        val appKey = if (left) Prefs.lockShortcutLeftApp else Prefs.lockShortcutRightApp
        val value = actionValue(ShortcutPicker.action(kind), appKey)
        item(title, trailing = value, onClick = {
            val other = if (left) Prefs.lockShortcutRight else Prefs.lockShortcutLeft
            ShortcutPicker(this, c, getString(title), app.chronotif.core.LockShortcut.choicesBeside(other).map(ShortcutPicker::action),
                ShortcutPicker.action(kind), appKey, lens) { action, chosen ->
                val picked = app.chronotif.core.LockShortcut.of(action.key, app.chronotif.core.LockShortcut.NONE)
                when {
                    picked == app.chronotif.core.LockShortcut.QR_SCANNER && !lens -> showLensMissing(this, unlockFirst = { it() })
                    chosen != null -> setSlot(left, picked, app.chronotif.Launchables.key(this, chosen))
                    else -> setSlot(left, picked, null)
                }
            }.show()
        })
    }

    private fun setSlot(left: Boolean, kind: app.chronotif.core.LockShortcut, appKey: String?) {
        if (left) {
            Prefs.lockShortcutLeft = kind
            Prefs.lockShortcutLeftApp = appKey
        } else {
            Prefs.lockShortcutRight = kind
            Prefs.lockShortcutRightApp = appKey
        }
        changed()
        reshow()
    }

    private fun search() {
        when (tab) {
            R.string.settings_tab_finds -> searchFinds()
            R.string.settings_tab_can_do -> searchCanDo()
            else -> searchGeneral()
        }
    }

    /** The checklist, how Search opens and where it sends the web, and where its look is set. */
    private fun searchGeneral() {
        searchChecklist()
        group {
            toggle(R.string.search_pull_down, R.string.search_pull_down_desc, { Prefs.pullDownSearch }) {
                Prefs.pullDownSearch = it
            }
            toggle(R.string.search_suggestions_switch, R.string.search_suggestions_switch_desc, { Prefs.searchSuggestions }) {
                Prefs.searchSuggestions = it
            }
            tiles(R.string.search_engine, engines.map { getString(it) to null }, columns = 2, selected = Prefs.searchEngine,
                note = getString(R.string.search_engine_desc)) { Prefs.searchEngine = it }
        }
        // Search's look is the Panel's, set under Appearance (ADR 0041); this says where.
        group {
            item(R.string.search_look, getString(R.string.search_look_desc), content = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(button(getString(R.string.search_look_open), filled = false) { select(Section.APPEARANCE) })
            })
        }
    }

    private fun searchFinds() {
        group {
            permissionToggle(R.string.search_find_contacts, R.string.search_find_contacts_desc,
                android.Manifest.permission.READ_CONTACTS, { Prefs.searchContacts }) { Prefs.searchContacts = it }
            permissionToggle(R.string.search_calls, R.string.search_calls_desc,
                android.Manifest.permission.CALL_PHONE, { Prefs.searchCalls }) { Prefs.searchCalls = it }
            toggle(R.string.search_currency_rates, R.string.search_currency_rates_desc, { Prefs.currencyRates }) {
                Prefs.currencyRates = it
            }
            definitionsToggle()
            permissionToggle(R.string.search_find_calendar, R.string.search_find_calendar_desc,
                android.Manifest.permission.READ_CALENDAR, { Prefs.searchCalendar }) { Prefs.searchCalendar = it }
            filesToggle()
        }
    }

    /** What Search can do, as reference: no settings, so it's a Tab of its own after them. */
    private fun searchCanDo() {
        group {
            listOf(
                R.string.search_can_apps to R.string.search_can_apps_desc,
                R.string.search_can_math to R.string.search_can_math_desc,
                R.string.search_can_units to R.string.search_can_units_desc,
                R.string.search_can_time to R.string.search_can_time_desc,
                R.string.search_can_currency to R.string.search_can_currency_desc,
                R.string.search_can_definitions to R.string.search_can_definitions_desc,
                R.string.search_can_contacts to R.string.search_can_contacts_desc,
                R.string.search_can_calendar to R.string.search_can_calendar_desc,
                R.string.search_can_files to R.string.search_can_files_desc,
                R.string.search_can_clock to R.string.search_can_clock_desc,
                R.string.search_can_number to R.string.search_can_number_desc,
                R.string.search_can_settings to R.string.search_can_settings_desc,
                R.string.search_can_web to R.string.search_can_web_desc,
                R.string.search_can_tabs to R.string.search_can_tabs_desc,
                R.string.search_can_handoff to R.string.search_can_handoff_desc,
            ).forEach { (title, desc) -> item(title, getString(desc)) }
        }
        footnote(getString(R.string.search_can_private))
    }

    private fun updates() {
        group {
            segmented(R.string.update_channel_label, listOf(getString(R.string.update_stable), getString(R.string.update_nightly)),
                if (Prefs.nightlyUpdates) 1 else 0, note = getString(R.string.update_channel_desc)) {
                Prefs.nightlyUpdates = it == 1
                Prefs.updateFailedVersion = null
            }
        }
        group {
            toggle(R.string.update_auto, R.string.update_auto_desc, { Prefs.autoUpdate }) {
                Prefs.autoUpdate = it
                Prefs.autoUpdateNoticed = true
                Updater.sync(this)
                if (it && Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 0)
                refreshers.forEach { r -> r() }
            }
            val install = permission(R.string.perm_install, R.string.perm_install_desc,
                granted = { packageManager.canRequestPackageInstalls() }) {
                open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            }
            refreshers += { install.visibility = if (Prefs.autoUpdate) View.VISIBLE else View.GONE }
            // Without notifications, Update available goes unseen.
            permission(R.string.perm_update_notifications, R.string.perm_update_notifications_desc,
                granted = { Updater.canNotify(this) }) {
                // Android's page for Chronotif's notifications covers both being blocked and the Updates channel being off.
                open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
        }
        val updateStatus = text("", 13f, secondary = true).apply { visibility = View.GONE }
        val check = button(getString(R.string.update_check_now), filled = true) { Updater.run(this, manual = true) }
        // Also run by [onUpdater] while Settings is in front, so a daily check's progress shows too.
        refreshers += {
            val status = Updater.status
            updateStatus.text = status
            updateStatus.visibility = if (status == null) View.GONE else View.VISIBLE
            check.text = Updater.available?.let { getString(R.string.update_install_now, it) } ?: getString(R.string.update_check_now)
            check.isEnabled = !Updater.busy
            check.alpha = if (Updater.busy) 0.6f else 1f
        }
        body.addView(check, gap(16).apply { width = -2; marginStart = dp(4) })
        body.addView(updateStatus, gap(8).apply { marginStart = dp(4) })
    }

    private fun about() {
        group(R.string.setup_privacy) {
            item(null, getString(R.string.privacy_body))
            toggle(R.string.usage_data, R.string.usage_data_desc, { Prefs.usageData }) {
                UsageData.set(it)
                Prefs.usageNoticed = true
            }
            item(R.string.usage_data_whats_sent, getString(R.string.usage_data_whats_sent_desc)) { openWhatsSent() }
        }
        footnote(getString(R.string.version, AppVersion.name))
    }

    private fun support() {
        group {
            item(null, getString(R.string.support_body), content = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(button(getString(R.string.support_kofi), filled = true) {
                    Prefs.supportTapped = true
                    if (!tryOpen(Intent(Intent.ACTION_VIEW, Uri.parse(KOFI)))) {
                        android.widget.Toast.makeText(this@SetupActivity, R.string.link_open_failed, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }, Ui.lp(-2))
            })
        }
        footnote(getString(R.string.support_note))
    }

    // --- Support sheet ---

    private var supportSheet: View? = null

    /**
     * Asks, over Settings only, whether Chronotif is worth supporting. Support leads to its
     * section; Not now, Back or a tap beside it just close it. Either way it counts as shown.
     */
    private fun askSupport(root: FrameLayout) {
        Prefs.supportShown = System.currentTimeMillis()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(16))
            background = Ui.rounded(c.high, dp(28).toFloat())
            // Taps on the card stay on it rather than closing the sheet.
            isClickable = true
            addView(text(getString(R.string.support_ask_title), 22f, weight = 500))
            addView(text(getString(R.string.support_body), 14f, secondary = true), gap(12))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                addView(button(getString(R.string.support_ask_later), filled = false) { closeSupportSheet() }, Ui.lp(-2))
                addView(button(getString(R.string.support_ask_go), filled = true) {
                    Prefs.supportTapped = true
                    closeSupportSheet()
                    select(Section.SUPPORT)
                }, Ui.lp(-2).apply { marginStart = dp(8) })
            }, gap(20))
        }
        val sheet = FrameLayout(this).apply {
            setBackgroundColor(0x52000000)
            isClickable = true
            setOnClickListener { closeSupportSheet() }
            addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                val side = if (wide) maxOf(dp(16), (resources.displayMetrics.widthPixels - dp(560)) / 2) else dp(12)
                setMargins(side, 0, side, dp(12))
            })
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        root.addView(sheet, FrameLayout.LayoutParams(-1, -1))
        sheet.requestApplyInsets()
        supportSheet = sheet
        updateBack()
        sheet.alpha = 0f
        card.translationY = dp(48).toFloat()
        sheet.animate().alpha(1f).setDuration(Motion.ms(180)).start()
        card.animate().translationY(0f).setDuration(Motion.ms(260))
            .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
    }

    private fun closeSupportSheet() {
        val sheet = supportSheet ?: return
        supportSheet = null
        updateBack()
        sheet.animate().alpha(0f).setDuration(Motion.ms(150)).withEndAction {
            (sheet.parent as? ViewGroup)?.removeView(sheet)
        }.start()
    }

    /** The panel header's clock and date. Changes show the next time the panel opens. */
    private fun header() {
        group(R.string.header_title) {
            item(null, getString(R.string.header_desc))
            // Hidden with the clock, or unless the date sits beside it.
            val clockOptions = ArrayList<View>()
            val besideOptions = ArrayList<View>()
            fun refresh() {
                clockOptions.forEach { it.visibility = if (Prefs.headerClock) View.VISIBLE else View.GONE }
                besideOptions.forEach {
                    it.visibility = if (Prefs.headerClock && Prefs.headerDateBeside) View.VISIBLE else View.GONE
                }
            }
            toggle(R.string.header_clock, null, { Prefs.headerClock }) {
                Prefs.headerClock = it
                refresh()
            }
            clockOptions += slider(R.string.header_clock_size, Prefs.CLOCK_SIZE_MAX - Prefs.CLOCK_SIZE_MIN,
                Prefs.headerClockSize - Prefs.CLOCK_SIZE_MIN, label = { clockSizeLabel(Prefs.CLOCK_SIZE_MIN + it) }) {
                Prefs.headerClockSize = Prefs.CLOCK_SIZE_MIN + it
            }
            clockOptions += segmented(R.string.header_date_position,
                listOf(getString(R.string.header_date_under), getString(R.string.header_date_beside)),
                if (Prefs.headerDateBeside) 1 else 0) {
                Prefs.headerDateBeside = it == 1
                refresh()
            }
            besideOptions += segmented(R.string.header_date_align, dateAligns.map { getString(it) },
                Prefs.headerDateAlign) { Prefs.headerDateAlign = it }
            toggle(R.string.header_weekday, null, { Prefs.headerWeekday }) { Prefs.headerWeekday = it }
            toggle(R.string.header_year, null, { Prefs.headerYear }) { Prefs.headerYear = it }
            toggle(R.string.header_short_names, null, { Prefs.headerShortNames }) { Prefs.headerShortNames = it }
            toggle(R.string.header_settings, null, { Prefs.headerSettings }) { Prefs.headerSettings = it }
            refresh()
        }
    }

    /**
     * A setting changed. The panel can open over settings (edge handle, Open panel) while this
     * screen stays resumed, so the kept panel goes now, not only in [onPause]: the next open
     * builds one that shows the change.
     */
    private fun changed() {
        Panel.drop()
    }

    private fun applyHandle() {
        ListenerService.instance?.refreshHandle()
    }

    private fun openListenerSettings() {
        // Granted but not connected (process killed and never rebound): ask for a rebind first.
        if (ListenerService.isEnabled(this) && ListenerService.instance == null) {
            try {
                NotificationListenerService.requestRebind(ComponentName(this, ListenerService::class.java))
            } catch (_: RuntimeException) {
            }
        }
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
            Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
            ComponentName(this, ListenerService::class.java).flattenToString(),
        )
        if (!tryOpen(detail)) open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    /** Opens a settings screen, falling back to this app's info page. */
    private fun open(intent: Intent) {
        if (!tryOpen(intent)) {
            tryOpen(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private fun tryOpen(intent: Intent) = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    // --- Search ---

    /**
     * One searchable setting: a row on a section's page, or the page itself (no [title] row), on
     * its [tab], or 0 for a row every Tab shows.
     */
    private class Entry(
        val section: Section,
        val tab: Int,
        val title: Int?,
        val label: String,
        val path: String,
        val doc: SettingMatch.Doc,
    )

    /** Every setting, read from res/xml/settings_search.xml when search opens; see [buildIndex]. */
    private var index: List<Entry>? = null

    private var searching = false
    private lateinit var searchLayer: LinearLayout
    private lateinit var query: android.widget.EditText
    private lateinit var results: LinearLayout
    private lateinit var resultsScroll: ScrollView
    private lateinit var clearQuery: View

    private val speech by lazy {
        Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, getString(R.string.settings_search_hint))
    }

    /** Voice input is Android's: its speech service listens and hands back the words. */
    private val canSpeak by lazy { packageManager.resolveActivity(speech, 0) != null }

    private fun listen() {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(speech, REQUEST_SPEECH)
        } catch (e: RuntimeException) {
            // ActivityNotFoundException, or a SecurityException from a speech app that isn't exported.
            android.util.Log.w("SetupActivity", "Couldn't start voice input", e)
            android.widget.Toast.makeText(this, R.string.voice_unavailable, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_REFRACTION_IMAGE) {
            if (resultCode == RESULT_OK) {
                val uri = data?.data
                if (uri != null) {
                    val ok = FloatingRefraction.chooseImage(this, uri)
                    android.widget.Toast.makeText(this, if (ok) R.string.floating_refraction_ready
                        else R.string.floating_refraction_failed, android.widget.Toast.LENGTH_SHORT).show()
                    changed()
                    reshow()
                }
            }
            return
        }
        if (requestCode != REQUEST_SPEECH || resultCode != RESULT_OK) return
        val said = data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        openSearch(said)
    }

    private fun micButton() = ImageView(this).apply {
        setImageResource(R.drawable.ic_mic)
        imageTintList = ColorStateList.valueOf(c.textSecondary)
        scaleType = ImageView.ScaleType.CENTER
        background = c.pressable(0, dp(24).toFloat())
        contentDescription = getString(R.string.settings_search_voice)
        setOnClickListener { listen() }
    }

    /** The bar over every page: the drawer's menu button, then a field that opens search. */
    private fun searchBar() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), 0, dp(4), 0)
        background = c.pressable(c.high, dp(28).toFloat())
        if (!wide) addView(menuButton(), LinearLayout.LayoutParams(dp(48), dp(48)))
        else addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_search)
            imageTintList = ColorStateList.valueOf(c.textSecondary)
            scaleType = ImageView.ScaleType.CENTER
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        addView(text(getString(R.string.settings_search_hint), 16f, secondary = true).apply {
            setPadding(dp(4), 0, 0, 0)
            maxLines = 1
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (canSpeak) addView(micButton(), LinearLayout.LayoutParams(dp(48), dp(48)))
        contentDescription = getString(R.string.settings_search_hint)
        setOnClickListener { openSearch() }
    }

    /** Search over the page: a field, and results that change as you type. */
    private fun searchLayer(): View {
        query = android.widget.EditText(this).apply {
            background = null
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(c.text)
            setHintTextColor(c.textSecondary)
            hint = getString(R.string.settings_search_hint)
            isSingleLine = true
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(dp(4), 0, dp(4), 0)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    if (searching) showResults()
                }
            })
            setOnEditorActionListener { _, _, _ ->
                resultRows.firstOrNull()?.view?.takeIf { it.visibility == View.VISIBLE }
                    ?.let { (it.getTag(R.id.search_entry) as? Entry)?.let(::pick) }
                true
            }
        }
        clearQuery = ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = ColorStateList.valueOf(c.textSecondary)
            scaleType = ImageView.ScaleType.CENTER
            background = c.pressable(0, dp(24).toFloat())
            contentDescription = getString(R.string.clear)
            setOnClickListener { query.setText("") }
        }
        results = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(24))
        }
        resultsScroll = ScrollView(this).apply {
            addView(results)
            isVerticalScrollBarEnabled = false
            // Scrolling the results puts the keyboard away, so more of them show.
            setOnScrollChangeListener { _, _, y, _, oldY -> if (abs(y - oldY) > 0 && y > dp(8)) hideKeyboard() }
        }
        searchLayer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.high)
            visibility = View.GONE
            isClickable = true
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
                addView(ImageView(context).apply {
                    setImageResource(R.drawable.ic_arrow_back)
                    imageTintList = ColorStateList.valueOf(c.text)
                    scaleType = ImageView.ScaleType.CENTER
                    background = c.pressable(0, dp(24).toFloat())
                    contentDescription = getString(R.string.close)
                    setOnClickListener { closeSearch() }
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(query, LinearLayout.LayoutParams(0, dp(48), 1f))
                addView(clearQuery, LinearLayout.LayoutParams(dp(48), dp(48)))
                if (canSpeak) addView(micButton(), LinearLayout.LayoutParams(dp(48), dp(48)))
            }, Ui.lp())
            addView(View(context).apply { setBackgroundColor(c.highest) }, Ui.lp(h = dp(1)))
            addView(resultsScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        return searchLayer
    }

    private fun openSearch(text: String? = null) {
        if (!wide) expand(false)
        searching = true
        updateBack()
        searchLayer.visibility = View.VISIBLE
        query.setText(text ?: "")
        query.setSelection(query.text.length)
        showResults()
        // The index and the result rows are ready before the first letter: made once search has
        // drawn, not on the keystroke.
        searchLayer.postOnAnimation {
            searchLayer.post {
                if (!searching) return@post
                index = buildIndex()
                for (i in resultRows.size until RESULTS) resultRow(i).view.visibility = View.GONE
            }
        }
        if (text == null) {
            query.requestFocus()
            query.post {
                getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    .showSoftInput(query, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun closeSearch() {
        if (!searching) return
        searching = false
        updateBack()
        hideKeyboard()
        query.clearFocus()
        searchLayer.visibility = View.GONE
    }

    private fun hideKeyboard() {
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(query.windowToken, 0)
    }

    /**
     * Reads the settings from res/xml/settings_search.xml, each page also findable by its name,
     * without building any page: a row's words are its section, group, description and keywords.
     * Rows a page shows only sometimes ("when") are left out while it doesn't.
     */
    private fun buildIndex(): List<Entry> {
        val out = ArrayList<Entry>()
        val p = resources.getXml(R.xml.settings_search)
        fun res(name: String) = p.getAttributeResourceValue(null, name, 0).takeIf { it != 0 }
        fun shown() = when (p.getAttributeValue(null, "when")) {
            null -> true
            "xiaomi" -> isXiaomi
            "usage_notice" -> !Prefs.usageNoticed
            "auto_update_notice" -> Prefs.autoUpdate && !Prefs.autoUpdateNoticed
            "haptics_off" -> !app.chronotif.Haptics.on(this)
            "lens_missing" -> !app.chronotif.GoogleLens.installed(this)
            "sidebar_blocks_back" -> HyperOsSidebar.blocksBack(this)
            "custom" -> app.chronotif.BuildConfig.CUSTOM
            else -> error("Unknown when in settings_search.xml")
        }
        try {
            var section = Section.GENERAL
            var sectionStart = 0
            var sectionKeywords: String? = null
            var tab = 0
            var heading: Int? = null
            var groupShown = true
            while (p.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                when (p.eventType) {
                    org.xmlpull.v1.XmlPullParser.START_TAG -> when (p.name) {
                        "section" -> {
                            section = Section.valueOf(p.getAttributeValue(null, "name"))
                            sectionStart = out.size
                            sectionKeywords = res("keywords")?.let(::getString)
                        }
                        "tab" -> {
                            tab = res("title")?.takeIf { it in section.tabs } ?: error("A tab its section lacks in settings_search.xml")
                            res("keywords")?.let { keywords ->
                                val name = getString(tab)
                                val other = listOfNotNull(getString(section.title), res("summary")?.let(::getString), getString(keywords))
                                out += Entry(section, tab, null, name, getString(section.title), SettingMatch.Doc(name, other.joinToString(" ")))
                            }
                        }
                        "group" -> {
                            heading = res("heading")
                            groupShown = shown()
                        }
                        "setting" -> if (groupShown && shown()) {
                            val title = res("title") ?: error("A setting without a title in settings_search.xml")
                            val label = when (title) {
                                R.string.header_clock_size -> clockSizeLabel(Prefs.headerClockSize)
                                R.string.lock_clock_position -> lockClockPositionLabel(Prefs.lockClockPosition)
                                R.string.lock_clock_size -> getString(R.string.lock_clock_size, Prefs.lockClockSize)
                                R.string.handle_opacity -> opacityLabel(Prefs.handleOpacity)
                                R.string.appearance_blur -> blurLabel(Prefs.blur)
                                R.string.appearance_dim -> getString(R.string.appearance_dim, dimNow())
                                R.string.appearance_opacity -> getString(R.string.appearance_opacity, Prefs.cardOpacity)
                                R.string.floating_samsung_stack_darkness -> getString(R.string.floating_samsung_stack_darkness_value, Prefs.floatingSamsungStackDarkness)
                                R.string.floating_samsung_opacity -> getString(R.string.floating_samsung_opacity_value, Prefs.floatingSamsungOpacity)
                                R.string.floating_glass_intensity -> getString(R.string.floating_glass_intensity_value, FloatingCardAppearance.displayedOpacity(Prefs.floatingGlassOpacity, Prefs.floatingGlassIntensity))
                                R.string.floating_card_depth -> getString(R.string.floating_card_depth_value, Prefs.floatingCardDepth)
                                R.string.floating_text_opacity -> getString(R.string.floating_text_opacity_value, Prefs.floatingTextOpacity)
                                R.string.floating_card_font -> getString(R.string.floating_card_font_value, Prefs.floatingCardFont)
                                R.string.floating_action_gap -> getString(R.string.floating_action_gap_value, Prefs.floatingActionGap)
                                else -> getString(title)
                            }
                            val desc = when (title) {
                                R.string.fingerprint_fit -> fingerprintDesc()
                                R.string.search_definitions -> definitionsDesc()
                                else -> res("summary")?.let(::getString)
                            }
                            val sectionName = getString(section.title)
                            val headingName = heading?.let(::getString)
                            // Where to find it: the Tab when the section has them, else the group.
                            val place = if (tab != 0) getString(tab) else headingName
                            val path = if (place != null) "$sectionName › $place" else sectionName
                            val other = listOfNotNull(sectionName, place, headingName, desc, res("keywords")?.let(::getString))
                                .distinct().joinToString(" ")
                            out += Entry(section, tab, title, label, path, SettingMatch.Doc(label, other))
                        }
                    }
                    org.xmlpull.v1.XmlPullParser.END_TAG -> when (p.name) {
                        "tab" -> tab = 0
                        "group" -> {
                            heading = null
                            groupShown = true
                        }
                        // The page itself, unless a row already has its name (Edge handle's switch).
                        "section" -> {
                            val name = getString(section.title)
                            if (out.subList(sectionStart, out.size).none { it.label == name }) {
                                out.add(sectionStart, Entry(section, 0, null, name, getString(R.string.settings_search_page),
                                    SettingMatch.Doc(name, sectionKeywords ?: "")))
                            }
                        }
                    }
                }
            }
        } finally {
            p.close()
        }
        return out
    }

    /**
     * What a setting is set to, for a shown result: a switch's On or Off, or the picked option's
     * name, read from the setting itself. Null for a row that shows no value.
     */
    private fun valueOf(e: Entry): String? {
        fun onOff(on: Boolean) = getString(if (on) R.string.value_on else R.string.value_off)
        fun <T> picked(options: List<Pair<T, Int>>, value: T) = options.firstOrNull { it.first == value }?.let { getString(it.second) }
        return when (e.title) {
            R.string.enabled -> onOff(Prefs.enabled)
            R.string.settings_theme -> getString(themes[themeIndex()].second)
            R.string.header_clock -> onOff(Prefs.headerClock)
            R.string.header_date_position -> getString(if (Prefs.headerDateBeside) R.string.header_date_beside else R.string.header_date_under)
            R.string.header_date_align -> dateAligns.getOrNull(Prefs.headerDateAlign)?.let(::getString)
            R.string.header_weekday -> onOff(Prefs.headerWeekday)
            R.string.header_year -> onOff(Prefs.headerYear)
            R.string.header_short_names -> onOff(Prefs.headerShortNames)
            R.string.header_settings -> onOff(Prefs.headerSettings)
            R.string.swipe_to_clear -> onOff(Prefs.swipeToClear)
            R.string.priority_limit -> priorityLimits.getOrNull(Prefs.PRIORITY_LIMITS.indexOf(Prefs.priorityLimitHours))?.let(::getString)
            R.string.appearance_style -> styleName()
            R.string.appearance_finish -> picked(finishes, Prefs.finish)
            R.string.appearance_card_colour -> picked(cardColours, Prefs.cardColour)
            R.string.floating_notification_grouping -> getString(if (Prefs.floatingGroupByApp)
                R.string.floating_group_application else R.string.floating_group_chronological)
            R.string.floating_group_colour_style -> getString(listOf(
                R.string.floating_group_colour_original, R.string.floating_group_colour_neutral,
                R.string.floating_group_colour_muted, R.string.floating_group_colour_pastel,
                R.string.floating_group_colour_app, R.string.floating_group_colour_vibrant)[Prefs.floatingGroupColourStyle])
            R.string.floating_card_shape -> getString(floatingShapeLabels()[Prefs.floatingCardShape])
            R.string.floating_samsung_variant -> getString(if (Prefs.floatingSamsungLight) R.string.floating_samsung_variant_light else R.string.floating_samsung_variant_dark)
            R.string.floating_samsung_stack_colour -> floatingColourLabel(Prefs.floatingSamsungStackColour)
            R.string.floating_background_colour -> floatingColourLabel(if (Prefs.floatingSamsungStyle) Prefs.floatingSamsungBackground else Prefs.floatingBackgroundColour)
            R.string.floating_glass_colour -> floatingColourLabel(Prefs.floatingGlassColour)
            R.string.floating_text_colour -> if (Prefs.floatingSamsungStyle) floatingColourLabel(Prefs.floatingSamsungText) else floatingTextColourLabel()
            R.string.floating_glass_tint -> getString(if (Prefs.floatingGlassTint == 1) R.string.floating_glass_cool else R.string.floating_glass_neutral)
            R.string.appearance_accent -> picked(accents, Prefs.accent)
            R.string.animation_speed -> getString(when (Prefs.animationSpeed) {
                Prefs.ANIMATION_NORMAL -> R.string.animation_normal
                Prefs.ANIMATION_RELAXED -> R.string.animation_relaxed
                else -> R.string.animation_quick
            })
            R.string.handle_enabled -> onOff(Prefs.handleEnabled)
            R.string.handle_side -> getString(if (Prefs.handleRight) R.string.side_right else R.string.side_left)
            R.string.handle_shape -> shapes.firstOrNull { it.second == Prefs.handleShape }?.let { getString(it.first) }
            R.string.handle_fill -> picked(looks, Prefs.handleLook)
            R.string.handle_colour -> picked(usualColours, Prefs.handleColour)
            R.string.handle_new_colour -> picked(newColours, Prefs.handleNewColour)
            R.string.handle_landscape -> onOff(Prefs.handleHideLandscape)
            R.string.status_swipe_enabled -> onOff(Prefs.statusSwipeEnabled)
            R.string.lock_mode -> lockModes.getOrNull(Prefs.lockMode)?.let(::getString)
            R.string.floating_foreground_enabled -> onOff(Prefs.floatingForegroundExclusions)
            R.string.lock_privacy -> onOff(Prefs.lockHideContent)
            R.string.lock_double_tap -> onOff(Prefs.lockDoubleTapSleep)
            R.string.search_pull_down -> onOff(Prefs.pullDownSearch)
            R.string.search_suggestions_switch -> onOff(Prefs.searchSuggestions)
            R.string.search_engine -> engines.getOrNull(Prefs.searchEngine)?.let(::getString)
            R.string.search_find_contacts -> onOff(Prefs.searchContacts && granted(android.Manifest.permission.READ_CONTACTS))
            R.string.search_calls -> onOff(Prefs.searchCalls && granted(android.Manifest.permission.CALL_PHONE))
            R.string.search_currency_rates -> onOff(Prefs.currencyRates)
            R.string.search_definitions -> onOff(Prefs.definitions)
            R.string.search_find_calendar -> onOff(Prefs.searchCalendar && granted(android.Manifest.permission.READ_CALENDAR))
            R.string.search_find_files -> onOff(app.chronotif.Files.on(this))
            R.string.update_channel_label -> getString(if (Prefs.nightlyUpdates) R.string.update_nightly else R.string.update_stable)
            R.string.update_auto -> onOff(Prefs.autoUpdate)
            R.string.usage_data -> onOff(Prefs.usageData)
            else -> null
        }
    }

    /** A search result as a test holds it to the pages: its section, Tab (0 on every Tab), title and value. */
    internal data class IndexRow(val section: String, val tab: Int, val title: Int?, val value: String?)

    internal fun searchIndex(): List<IndexRow> =
        buildIndex().map { IndexRow(it.section.name, it.tab, it.title, valueOf(it)) }

    /** Result rows, made once and reused, so typing only rebinds them. */
    private class ResultRow(val view: LinearLayout, val icon: ImageView, val label: TextView, val path: TextView, val value: TextView)
    private val resultRows = ArrayList<ResultRow>()
    private var noResults: TextView? = null

    private fun resultRow(i: Int): ResultRow {
        resultRows.getOrNull(i)?.let { return it }
        val icon = ImageView(this).apply {
            imageTintList = ColorStateList.valueOf(c.textSecondary)
            scaleType = ImageView.ScaleType.CENTER
        }
        val label = text("", 16f).apply { maxLines = 2 }
        val path = text("", 13f, secondary = true).apply { maxLines = 1 }
        val value = text("", 13f, secondary = true).apply {
            maxLines = 1
            maxWidth = dp(120)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            background = c.pressable(0, 0f)
            addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(label)
                addView(path, gap(2))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(20) })
            addView(value, Ui.lp(-2).apply { marginStart = dp(12) })
        }
        results.addView(view, i, Ui.lp())
        return ResultRow(view, icon, label, path, value).also { resultRows += it }
    }

    private fun bind(i: Int, s: Section, label: String, path: String?, value: String?, typed: String, entry: Entry?, onClick: () -> Unit) {
        val r = resultRow(i)
        r.icon.setImageResource(s.icon)
        r.label.text = highlight(label, typed)
        r.path.text = path
        r.path.visibility = if (path == null) View.GONE else View.VISIBLE
        r.value.text = value
        r.value.visibility = if (value == null) View.GONE else View.VISIBLE
        r.view.setTag(R.id.search_entry, entry)
        r.view.setOnClickListener { onClick() }
        r.view.visibility = View.VISIBLE
    }

    private fun showResults() {
        val typed = query.text.toString()
        clearQuery.visibility = if (typed.isEmpty()) View.GONE else View.VISIBLE
        resultsScroll.scrollTo(0, 0)
        var shown = 0
        if (typed.isBlank()) {
            // Before typing: the pages, as in the drawer.
            for (s in Section.entries) bind(shown++, s, getString(s.title), null, null, typed, null) { closeSearch(); select(s) }
        } else {
            val all = index ?: buildIndex().also { index = it }
            for (e in SettingMatch.search(all, typed, RESULTS) { it.doc }) {
                bind(shown++, e.section, e.label, e.path, valueOf(e), typed, e) { pick(e) }
            }
        }
        for (i in shown until resultRows.size) resultRows[i].view.visibility = View.GONE
        val none = noResults ?: text("", 15f, secondary = true).apply {
            setPadding(dp(24), dp(20), dp(24), dp(20))
            results.addView(this, Ui.lp())
            noResults = this
        }
        none.text = if (shown == 0) getString(R.string.settings_search_none, typed.trim()) else ""
        none.visibility = if (shown == 0) View.VISIBLE else View.GONE
    }

    /** The typed text, where the name has it, in bold and the accent colour. */
    private fun highlight(label: String, typed: String): CharSequence {
        val q = typed.trim()
        val at = if (q.isEmpty()) -1 else label.indexOf(q, ignoreCase = true)
        if (at < 0) return label
        return android.text.SpannableString(label).apply {
            setSpan(android.text.style.StyleSpan(Typeface.BOLD), at, at + q.length, 0)
            setSpan(android.text.style.ForegroundColorSpan(c.primary), at, at + q.length, 0)
        }
    }

    /** Opens a result's page and Tab, scrolled to its row, which flashes so the eye finds it. */
    private fun pick(e: Entry) {
        closeSearch()
        if (e.section != current || (e.tab != 0 && e.tab != tab)) {
            current = e.section
            Prefs.settingsSection = e.section.name
            if (e.tab != 0) Prefs.setSettingsTab(e.section.name, resources.getResourceEntryName(e.tab))
            show(e.section)
            renderDrawer()
        }
        val title = e.title ?: return
        page.post {
            val row = body.findViewWithTag<View>(title) ?: return@post
            var y = 0
            var v: View = row
            while (v !== body) {
                y += v.top
                v = v.parent as? View ?: break
            }
            page.smoothScrollTo(0, maxOf(0, y - dp(24)))
            flash(row)
        }
    }

    private fun flash(row: View) {
        val radii = when (val bg = row.background) {
            is GradientDrawable -> bg.cornerRadii
            is android.graphics.drawable.RippleDrawable -> (bg.getDrawable(0) as? GradientDrawable)?.cornerRadii
            else -> null
        }
        val glow = GradientDrawable().apply {
            setColor(c.primary)
            if (radii != null) cornerRadii = radii
            alpha = 0
        }
        row.foreground = glow
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.ms(1400)
            startDelay = 250
            addUpdateListener {
                val t = it.animatedFraction
                // Up quickly, then a slow fade.
                glow.alpha = (60 * if (t < 0.2f) t / 0.2f else (1 - t) / 0.8f).toInt()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { row.foreground = null }
            })
            start()
        }
    }

    // --- Setting helpers ---

    private fun text(s: CharSequence, sp: Float, weight: Int = 400, secondary: Boolean = false) =
        TextView(this).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            if (weight != 400) typeface = Typeface.create(Typeface.DEFAULT, weight, false)
            setTextColor(if (secondary) c.textSecondary else c.text)
            setLineSpacing(0f, 1.1f)
        }

    private fun gap(top: Int) = Ui.lp().apply { topMargin = dp(top) }

    /**
     * Rows joined into one [SettingGroup], under an optional heading. The helpers called in [block]
     * add their rows to it.
     */
    private fun group(heading: Int? = null, block: () -> Unit): SettingGroup {
        // The open Tab's chip already names it.
        @Suppress("NAME_SHADOWING") val heading = heading?.takeIf { it != tab }
        if (heading != null) body.addView(text(getString(heading), 14f, weight = 600).apply {
            setTextColor(c.primary)
            setPadding(dp(16), 0, dp(16), 0)
        }, gap(24))
        val g = SettingGroup(this, c)
        body.addView(g, gap(if (heading != null) 10 else 16))
        target = g
        block()
        target = body
        return g
    }

    /** Small print between groups. */
    private fun footnote(s: CharSequence, top: Int = 12) {
        body.addView(text(s, 13f, secondary = true).apply { setPadding(dp(4), 0, dp(4), 0) }, gap(top))
    }

    /**
     * A row: optional [title], optional [desc], then [content] below or [trailing] beside them.
     * Settings' search finds a titled row once it's listed in res/xml/settings_search.xml, where
     * SettingsSearchTest expects every one.
     */
    private fun item(
        title: Int?,
        desc: CharSequence? = null,
        trailing: View? = null,
        content: View? = null,
        onClick: (() -> Unit)? = null,
    ): LinearLayout {
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (title != null) addView(text(getString(title), 16f, weight = 500))
            if (desc != null) addView(text(desc, 13.5f, secondary = true), if (title != null) gap(3) else Ui.lp())
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            minimumHeight = dp(56)
            if (title != null) tag = title
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
                if (trailing != null) addView(trailing, Ui.lp(-2).apply { marginStart = dp(16) })
            }, Ui.lp())
            if (content != null) addView(content, gap(if (title != null || desc != null) 12 else 0))
            if (onClick != null) setOnClickListener { onClick() }
        }
        target.addView(row, Ui.lp())
        return row
    }

    /** A pill-shaped button: filled for the thing to do next, tonal otherwise. */
    private fun button(label: CharSequence, filled: Boolean, onClick: () -> Unit) = text(label, 14f, weight = 600).apply {
        gravity = Gravity.CENTER
        minHeight = dp(40)
        setPadding(dp(20), 0, dp(20), 0)
        setTextColor(if (filled) c.onPrimary else c.text)
        background = c.pressable(if (filled) c.primary else c.highest, dp(20).toFloat())
        setOnClickListener { onClick() }
    }

    private fun toggle(title: Int, desc: Int?, value: () -> Boolean, onChange: (Boolean) -> Unit): M3Switch {
        val sw = M3Switch(this, c)
        sw.setChecked(value(), animate = false)
        val row = item(title, desc?.let { getString(it) }, trailing = sw)
        row.accessibilityDelegate = M3Switch.RowAccessibility(sw)
        row.setOnClickListener {
            sw.setChecked(!sw.isChecked, animate = true)
            onChange(sw.isChecked)
            changed()
            renderDrawer()
        }
        // Kept in step with the setting, which a checklist step above may change, or a permission taken away.
        refreshers += { if (sw.isChecked != value()) sw.setChecked(value(), animate = true) }
        return sw
    }

    // --- Search's checklist ([SearchSetup]).

    /** Search's card and steps: what it can do once allowed, its widget, and the tile as an extra. */
    private fun searchChecklist() {
        val counted = SearchSetup.counted
        progressCard({ counted.size - SearchSetup.left(this) }, counted.size) {
            SearchSetup.next(this)?.let { getString(R.string.search_setup_next, getString(stepTitle(it))) }
                ?: getString(R.string.search_setup_done)
        }
        group(R.string.search_setup) {
            searchStep(SearchSetup.Step.CONTACTS, R.string.search_setup_contacts_desc, R.string.allow,
                permissionRequest(android.Manifest.permission.READ_CONTACTS) { Prefs.searchContacts = it })
            searchStep(SearchSetup.Step.CALLS, R.string.search_setup_calls_desc, R.string.allow,
                permissionRequest(android.Manifest.permission.CALL_PHONE) { Prefs.searchCalls = it })
            searchStep(SearchSetup.Step.CURRENCY, R.string.search_setup_currency_desc, R.string.turn_on, onAct = {
                Prefs.currencyRates = true
                refreshAll()
            })
            searchStep(SearchSetup.Step.DEFINITIONS, getString(R.string.search_setup_definitions_desc, size(app.chronotif.Dictionary.DOWNLOAD_BYTES)),
                R.string.turn_on, onAct = {
                    app.chronotif.Dictionary.turnOn(this)
                    refreshAll()
                })
            searchStep(SearchSetup.Step.CALENDAR, R.string.search_setup_calendar_desc, R.string.allow,
                permissionRequest(android.Manifest.permission.READ_CALENDAR) { Prefs.searchCalendar = it })
            searchStep(SearchSetup.Step.FILES,
                if (app.chronotif.Files.allFilesBuild(this)) R.string.search_setup_files_desc else R.string.search_setup_files_media_desc,
                R.string.allow, askFiles)
            searchStep(SearchSetup.Step.WIDGET, R.string.search_setup_widget_desc, R.string.add, ::addSearchWidget,
                hint = { getString(R.string.search_setup_widget_manual).takeUnless { canPinWidget() } })
            searchStep(SearchSetup.Step.TILE, R.string.search_setup_tile_desc, R.string.add, ::addSearchTile,
                hint = { getString(R.string.search_setup_tile_manual).takeIf { Build.VERSION.SDK_INT < 33 } })
        }
    }

    private fun stepTitle(step: SearchSetup.Step) = SearchSetup.title(step)

    /**
     * One step of Search's checklist: a mark, its name and what it does, then [act] (Allow, Turn on
     * or Add) and Not now. Done, it shows a check and no buttons; put off, it keeps [act] so the
     * user can still do it here. The optional tile has no Not now and never counts. When the
     * step's own button can't work, [hint] says how to do it by hand.
     */
    private fun searchStep(step: SearchSetup.Step, desc: Int, act: Int, onAct: () -> Unit, hint: () -> String? = { null }) =
        searchStep(step, getString(desc), act, onAct, hint)

    private fun searchStep(step: SearchSetup.Step, desc: String, act: Int, onAct: () -> Unit, hint: () -> String? = { null }) {
        val title = stepTitle(step)
        val mark = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER }
        val descView = text("", 13.5f, secondary = true)
        val hintView = text("", 13f, secondary = true)
        val action = button(getString(act), filled = true, onAct)
        val notNow = button(getString(R.string.not_now), filled = false) {
            SearchSetup.skip(step)
            refreshAll()
        }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(action, LinearLayout.LayoutParams(-2, -2))
            if (step.counted) addView(notNow, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(14), dp(18), dp(14))
            tag = title
            addView(mark, LinearLayout.LayoutParams(dp(28), dp(28)).apply { topMargin = dp(1) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(getString(title), 16f, weight = 500))
                addView(descView, gap(3))
                addView(hintView, gap(6))
                addView(buttons, gap(12))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
        }
        target.addView(row, Ui.lp())
        refreshers += {
            val done = SearchSetup.done(this, step)
            val skipped = !done && SearchSetup.skipped(step)
            mark.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                when {
                    done -> setColor(c.goodContainer)
                    skipped -> setColor(c.highest)
                    else -> setStroke(dp(2), c.outline)
                }
            }
            mark.setImageResource(if (done) R.drawable.ic_check else 0)
            mark.imageTintList = ColorStateList.valueOf(c.good)
            val placed = step == SearchSetup.Step.WIDGET || step == SearchSetup.Step.TILE
            descView.text = when {
                done -> getString(if (placed) R.string.search_setup_added else R.string.search_setup_on)
                skipped -> getString(if (placed) R.string.search_setup_skipped_widget else R.string.search_setup_skipped)
                step.counted -> desc
                else -> getString(R.string.search_setup_optional, desc)
            }
            descView.setTextColor(if (done) c.good else c.textSecondary)
            val h = if (done) null else hint()
            hintView.text = h
            hintView.visibility = if (h == null) View.GONE else View.VISIBLE
            // A button that can't work is left out; the hint says what to do instead.
            action.visibility = if (h == null) View.VISIBLE else View.GONE
            notNow.visibility = if (skipped || !step.counted) View.GONE else View.VISIBLE
            buttons.visibility = if (done || (action.visibility == View.GONE && notNow.visibility == View.GONE)) View.GONE
            else View.VISIBLE
        }
    }

    private fun canPinWidget() = SearchSetup.canPinWidget(this)

    private fun addSearchWidget() = SearchSetup.pinWidget(this)

    private fun addSearchTile() = SearchSetup.addTile(this) { refreshAll() }

    /** What to do with a permission answer, by request code: a switch or a checklist step waits on each. */
    private val pendingPermission = HashMap<Int, (Boolean) -> Unit>()

    private fun granted(permission: String) =
        checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /**
     * Turns on what needs [permission]: at once if it's granted, otherwise after Android asks and
     * the user allows it. [set] gets the answer.
     */
    private fun permissionRequest(permission: String, set: (Boolean) -> Unit): () -> Unit {
        val code = REQUEST_SEARCH_PERMISSION + pendingPermission.size
        pendingPermission[code] = set
        return {
            if (!granted(permission)) {
                requestPermissions(arrayOf(permission), code)
            } else {
                set(true)
                refreshAll()
            }
        }
    }

    /**
     * A switch that needs [permission] (ADR 0008): turning it on asks for it, and it stays on only
     * if granted. Once Android stops asking, the switch points to the app's permission page.
     */
    private fun permissionToggle(title: Int, desc: Int, permission: String, value: () -> Boolean, set: (Boolean) -> Unit) {
        lateinit var s: M3Switch
        val ask = permissionRequest(permission) { granted ->
            set(granted)
            s.setChecked(granted, animate = true)
        }
        s = toggle(title, desc, { value() && granted(permission) }) { on ->
            if (!on || granted(permission)) set(on) else ask()
        }
    }

    /**
     * Turns on Files (ADR 0023). All files access isn't a permission Android asks about: it's a
     * page in Android's settings, so the switch is set first and shows on once the user is back
     * with it allowed. A build without it asks for the media permissions instead.
     */
    private val askFiles: () -> Unit by lazy {
        val media = app.chronotif.Files.mediaPermissions(this)
        val code = REQUEST_SEARCH_PERMISSION + pendingPermission.size
        pendingPermission[code] = { granted -> Prefs.searchFiles = granted || app.chronotif.Files.allowed(this) }
        val ask: () -> Unit = {
            when {
                app.chronotif.Files.allowed(this) -> {
                    Prefs.searchFiles = true
                    refreshAll()
                }
                app.chronotif.Files.allFilesBuild(this) -> {
                    Prefs.searchFiles = true
                    android.widget.Toast.makeText(this, R.string.search_files_page, android.widget.Toast.LENGTH_LONG).show()
                    open(app.chronotif.Files.allFilesPage(this))
                }
                media.isNotEmpty() -> requestPermissions(media, code)
            }
        }
        ask
    }

    private fun size(bytes: Long): String = android.text.format.Formatter.formatShortFileSize(this, bytes)

    private fun definitionsDesc() = getString(R.string.search_definitions_desc,
        size(app.chronotif.Dictionary.DOWNLOAD_BYTES), size(app.chronotif.Dictionary.INSTALLED_BYTES))

    /**
     * Definitions (ADR 0026). Turning it on starts the download at once; the line under the switch
     * follows it. Turning it off deletes the dictionary, so it asks first: Cancel leaves it on.
     */
    private fun definitionsToggle() {
        val download = size(app.chronotif.Dictionary.DOWNLOAD_BYTES)
        val installed = size(app.chronotif.Dictionary.INSTALLED_BYTES)
        val sw = M3Switch(this, c)
        sw.setChecked(Prefs.definitions, animate = false)
        val status = text("", 13f, secondary = true)
        val row = item(R.string.search_definitions, definitionsDesc(), trailing = sw, content = status)

        row.accessibilityDelegate = M3Switch.RowAccessibility(sw)
        row.setOnClickListener {
            if (!Prefs.definitions) {
                app.chronotif.Dictionary.turnOn(this)
                changed()
                refreshAll()
                renderDrawer()
                return@setOnClickListener
            }
            android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.search_definitions_delete_title)
                .setMessage(getString(R.string.search_definitions_delete_body, installed, download))
                .setPositiveButton(R.string.search_definitions_delete) { _, _ ->
                    app.chronotif.Dictionary.turnOff(this)
                    changed()
                    refreshAll()
                    renderDrawer()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        refreshers += {
            if (sw.isChecked != Prefs.definitions) sw.setChecked(Prefs.definitions, animate = true)
            val line = when (app.chronotif.Dictionary.state()) {
                app.chronotif.Dictionary.State.OFF -> null
                app.chronotif.Dictionary.State.DOWNLOADING -> getString(R.string.search_definitions_downloading, app.chronotif.Dictionary.progress)
                app.chronotif.Dictionary.State.FAILED -> getString(R.string.search_definitions_waiting)
                app.chronotif.Dictionary.State.READY -> getString(R.string.search_definitions_ready, installed)
            }
            status.text = line
            status.visibility = if (line == null) View.GONE else View.VISIBLE
        }
    }

    private fun filesToggle() {
        val desc = if (app.chronotif.Files.allFilesBuild(this)) R.string.search_find_files_desc else R.string.search_find_files_media_desc
        toggle(R.string.search_find_files, desc, { app.chronotif.Files.on(this) }) { on ->
            if (!on) Prefs.searchFiles = false else askFiles()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val answer = pendingPermission[requestCode] ?: return
        // Files asks for photos, videos and music at once; any one of them is enough.
        val granted = grantResults.any { it == android.content.pm.PackageManager.PERMISSION_GRANTED }
        answer(granted)
        refreshAll()
        if (!granted && permissions.firstOrNull()?.let(::shouldShowRequestPermissionRationale) == false) {
            android.widget.Toast.makeText(this, R.string.search_permission_denied, android.widget.Toast.LENGTH_LONG).show()
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    /**
     * A permission Chronotif asks for elsewhere, with a button that opens it. [granted] null means
     * Android can't tell us, so the button just opens the page.
     */
    private fun permission(
        title: Int,
        desc: Int,
        granted: (() -> Boolean)?,
        broken: () -> Boolean = { false },
        onClick: () -> Unit,
    ): View {
        val button = button("", filled = true, onClick)
        val row = item(title, getString(desc), trailing = button)
        val refresh = {
            if (granted == null) {
                button.setText(R.string.open)
                styleButton(button, filled = false)
            } else {
                // Stays tappable when granted: ROMs can drop a grant (or the binding) behind
                // our back, and the settings screen is the only way to repair it.
                val ok = granted() && !broken()
                button.setText(when {
                    !granted() -> R.string.grant
                    broken() -> R.string.reconnect
                    else -> R.string.granted
                })
                styleButton(button, filled = !ok)
            }
        }
        refresh()
        refreshers += refresh
        return row
    }

    private fun styleButton(b: TextView, filled: Boolean) {
        b.setTextColor(if (filled) c.onPrimary else c.text)
        b.background = c.pressable(if (filled) c.primary else c.highest, dp(20).toFloat())
    }

    /**
     * A setup step: a check once [done], else a button that does it. A [broken] step (done but not
     * working) gets the button back, and [hint] explains what's wrong.
     */
    private fun step(
        title: Int,
        desc: Int,
        done: () -> Boolean,
        broken: () -> Boolean = { false },
        hint: () -> String? = { null },
        onClick: () -> Unit,
    ) {
        val mark = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER }
        val titleView = text(getString(title), 16f, weight = 500)
        val descView = text("", 13.5f, secondary = true)
        val hintView = text("", 13f, secondary = true)
        val action = button(getString(R.string.allow), filled = true, onClick)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(14), dp(18), dp(14))
            tag = title
            addView(mark, LinearLayout.LayoutParams(dp(28), dp(28)).apply { topMargin = dp(1) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(titleView)
                addView(descView, gap(3))
                addView(hintView, gap(6))
                addView(action, gap(12).apply { width = -2 })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
            // Done stays tappable: ROMs drop grants, and their settings page is where to fix it.
            setOnClickListener { onClick() }
        }
        target.addView(row, Ui.lp())
        refreshers += {
            val ok = done() && !broken()
            mark.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (ok) setColor(c.goodContainer) else setStroke(dp(2), if (broken()) c.error else c.outline)
            }
            mark.setImageResource(if (ok) R.drawable.ic_check else 0)
            mark.imageTintList = ColorStateList.valueOf(c.good)
            descView.text = if (ok) getString(R.string.step_allowed) else getString(desc)
            descView.setTextColor(if (ok) c.good else c.textSecondary)
            val h = if (ok) null else hint()
            hintView.text = h
            hintView.visibility = if (h == null) View.GONE else View.VISIBLE
            action.visibility = if (ok) View.GONE else View.VISIBLE
            action.setText(if (broken()) R.string.reconnect else R.string.allow)
        }
    }

    /** A pick of one, picked by tapping it. Notifies [onPick] and updates the drawer. */
    private fun choose(views: List<View>, selected: Int, style: (View, Boolean) -> Unit, onPick: (Int) -> Unit) {
        views.forEachIndexed { i, v ->
            style(v, i == selected)
            v.setOnClickListener {
                views.forEachIndexed { j, w -> style(w, j == i) }
                onPick(i)
                changed()
                renderDrawer()
            }
        }
    }

    /** Two or three options joined into a button group, the picked one a filled pill with a check. */
    private fun segmented(title: Int, labels: List<String>, selected: Int, note: String? = null, onPick: (Int) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            dividerDrawable = GradientDrawable().apply { setSize(dp(2), 0) }
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        }
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val full = dp(20).toFloat()
        val tight = dp(6).toFloat()
        val check = getDrawable(R.drawable.ic_check)!!.mutate()
        val views = labels.mapIndexed { i, l ->
            text(l, 14f, weight = 500).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                minHeight = dp(40)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                compoundDrawablePadding = dp(4)
            }.also { row.addView(it, LinearLayout.LayoutParams(0, -1, 1f)) }
        }
        fun radii(i: Int, picked: Boolean): FloatArray {
            if (picked) return FloatArray(8) { full }
            val first = if (rtl) i == labels.size - 1 else i == 0
            val last = if (rtl) i == 0 else i == labels.size - 1
            val l = if (first) full else tight
            val r = if (last) full else tight
            return floatArrayOf(l, l, r, r, r, r, l, l)
        }
        choose(views, selected, { v, on ->
            val i = views.indexOf(v)
            v.background = c.pressable(if (on) c.primary else c.highest, radii(i, on))
            (v as TextView).setTextColor(if (on) c.onPrimary else c.text)
            v.setCompoundDrawablesRelativeWithIntrinsicBounds(if (on) check else null, null, null, null)
            v.compoundDrawableTintList = ColorStateList.valueOf(c.onPrimary)
            v.isSelected = on
        }, onPick)
        return item(title, note, content = row).also { labelStyle(it, title) }
    }

    /** Options as tiles in [columns], each with an optional picture above its name, one picked. */
    private fun tiles(
        title: Int,
        options: List<Pair<String, (() -> View)?>>,
        columns: Int,
        selected: Int,
        note: String? = null,
        onPick: (Int) -> Unit,
    ): View {
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val views = options.map { (name, picture) ->
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(12), dp(6), dp(12))
                minimumHeight = dp(52)
                picture?.let { addView(it(), LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(6) }) }
                addView(text(name, 13f, weight = 500).apply {
                    gravity = Gravity.CENTER
                    maxLines = 3
                })
            }
        }
        choose(views, selected, { v, on ->
            v.background = c.pressable(if (on) c.primaryContainer else c.high, dp(if (on) 22 else 14).toFloat())
            ((v as LinearLayout).getChildAt(v.childCount - 1) as TextView).setTextColor(if (on) c.onPrimaryContainer else c.text)
            v.isSelected = on
        }, onPick)
        views.chunked(columns).forEachIndexed { r, chunk ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (col in 0 until columns) {
                val v = chunk.getOrNull(col) ?: View(this)
                row.addView(v, LinearLayout.LayoutParams(0, -1, 1f).apply { if (col > 0) marginStart = dp(6) })
            }
            grid.addView(row, gap(if (r == 0) 0 else 6))
        }
        return item(title, note, content = grid).also { labelStyle(it, title) }
    }

    /** Colour dots, wrapping to fit; a null colour is "none", drawn struck through. */
    private fun swatches(title: Int, colours: List<Int?>, names: List<Int>, selected: Int, onPick: (Int) -> Unit): View {
        val size = dp(40)
        val gapPx = dp(6)
        val sideWidth = if (wide) drawerWidth else 0
        val room = resources.displayMetrics.widthPixels - sideWidth - dp(32 + 36)
        val perRow = (room / (size + gapPx)).coerceAtLeast(3)
        val views = colours.mapIndexed { i, col -> Swatch(this, col, c.high, c.primary).apply { contentDescription = getString(names[i]) } }
        choose(views, selected, { v, on -> (v as Swatch).picked = on; v.isSelected = on }, onPick)
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        views.chunked(perRow).forEachIndexed { r, chunk ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { row.addView(it, LinearLayout.LayoutParams(size, size).apply { marginEnd = gapPx }) }
            grid.addView(row, gap(if (r == 0) 0 else 4))
        }
        return item(title, null, content = grid).also { labelStyle(it, title) }
    }

    /** A thick Material 3 slider; [label] replaces the title with one that shows the value. */
    private fun slider(
        title: Int, max: Int, progress: Int, label: ((Int) -> String)? = null, onDone: (() -> Unit)? = null,
        onChange: (Int) -> Unit,
    ): View {
        val bar = SeekBar(this).apply {
            this.max = max
            this.progress = progress
            val r = dp(8).toFloat()
            progressDrawable = LayerDrawable(arrayOf(
                Ui.rounded(if (c.dark) c.highest else c.primaryContainer, r),
                ClipDrawable(Ui.rounded(c.primary, r), Gravity.START, ClipDrawable.HORIZONTAL),
            )).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            // A narrow bar with a gap either side, cut out of the track.
            thumb = InsetDrawable(GradientDrawable().apply {
                setColor(c.primary)
                cornerRadius = dp(2).toFloat()
                setSize(dp(4), dp(40))
            }, dp(6), 0, dp(6), 0)
            splitTrack = true
            minHeight = dp(16)
            maxHeight = dp(16)
            setPadding(dp(8), 0, dp(8), 0)
            background = null
        }
        val row = item(title, null, content = bar).also { labelStyle(it, title) }
        val titleView = (row.getChildAt(0) as LinearLayout).getChildAt(0).let { (it as LinearLayout).getChildAt(0) as TextView }
        if (label != null) titleView.text = label(progress)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (label != null) titleView.text = label(p)
                onChange(p)
                changed()
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {
                onDone?.invoke()
            }
        })
        return row
    }

    /** A control's title reads as a small label over it, so the control is what stands out. */
    private fun labelStyle(row: View, title: Int) {
        val texts = ((row as LinearLayout).getChildAt(0) as LinearLayout).getChildAt(0) as LinearLayout
        (texts.getChildAt(0) as TextView).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(c.textSecondary)
        }
        row.tag = title
    }

    /** One colour dot; picked, it's ringed in the accent colour. */
    private class Swatch(context: Context, private val colour: Int?, private val empty: Int, private val accent: Int) : View(context) {
        var picked = false
            set(v) {
                field = v
                invalidate()
            }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            background = Ui.pressable(0, context.dp(20).toFloat(), 0x22808080)
        }

        override fun onDraw(canvas: Canvas) {
            val c = width / 2f
            val r = c - context.dp(6)
            paint.style = Paint.Style.FILL
            paint.color = colour?.let { it or 0xFF000000.toInt() } ?: empty
            canvas.drawCircle(c, c, r, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = context.dp(1).toFloat()
            paint.color = 0x55808080
            canvas.drawCircle(c, c, r, paint)
            if (colour == null) {
                // None: struck through.
                paint.strokeWidth = context.dp(2).toFloat()
                paint.color = 0xFF808088.toInt()
                val d = r * 0.7f
                canvas.drawLine(c - d, c + d, c + d, c - d, paint)
            }
            if (picked) {
                paint.strokeWidth = context.dp(2).toFloat()
                paint.color = accent
                canvas.drawCircle(c, c, c - context.dp(2), paint)
            }
        }
    }

    /** The colour picker's dot: a colour wheel, or the colour made with it, ringed, once picked. */
    private class RainbowSwatch(context: Context, private val accent: Int) : View(context) {
        var custom: Int? = null
            set(v) {
                field = v
                invalidate()
            }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val wheel = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            background = Ui.pressable(0, context.dp(20).toFloat(), 0x22808080)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            val colours = IntArray(13) { Appearance.hsl(it * 30f, 0.85f, 0.55f) or 0xFF000000.toInt() }
            wheel.shader = android.graphics.SweepGradient(w / 2f, h / 2f, colours, null)
        }

        override fun onDraw(canvas: Canvas) {
            val c = width / 2f
            val r = c - context.dp(6)
            canvas.drawCircle(c, c, r, wheel)
            val chosen = custom
            if (chosen != null) {
                paint.style = Paint.Style.FILL
                paint.color = chosen or 0xFF000000.toInt()
                canvas.drawCircle(c, c, r * 0.62f, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = context.dp(2).toFloat()
                paint.color = accent
                canvas.drawCircle(c, c, c - context.dp(2), paint)
            }
        }
    }

    /**
     * Holds the drawer and notices a sideways swipe across it ([onLeft] closes it) without getting
     * in the way of taps and scrolling.
     */
    private class Swipes(context: Context, private val onRight: () -> Unit, private val onLeft: () -> Unit) : FrameLayout(context) {
        private var downX = 0f
        private var downY = 0f
        private var done = false
        private val reach = context.dp(48)

        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    done = false
                }
                MotionEvent.ACTION_MOVE -> if (!done) {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > reach && abs(dx) > abs(dy) * 2) {
                        done = true
                        val cancel = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        if (dx > 0) onRight() else onLeft()
                        return true
                    }
                }
            }
            if (done) return true
            return super.dispatchTouchEvent(e)
        }
    }
}
