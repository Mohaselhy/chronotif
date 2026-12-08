// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import app.chronotif.CardSource
import app.chronotif.Prefs
import app.chronotif.R
import app.chronotif.SeenChannels
import app.chronotif.core.AppMatch
import app.chronotif.core.Level
import java.util.concurrent.Executors

/**
 * Settings → Panel → App levels (ADR 0031), the Panel's Tab that lists apps: the Priority time
 * limit, then every app, the ones given a level first, searchable. An app's page sets its level and
 * its seen channels' own levels, in the same place, and Back returns to the list. The list is a
 * ListView, not a Settings page's ScrollView, so a phone with hundreds of apps recycles their rows,
 * and labels and icons load off the main thread. Settings puts the page's top (its title and any
 * notice) above the list with [setTop].
 */
class AppLevelsView(
    private val host: Activity,
    private val c: M3,
    /** Told when an app's page opens (true) or closes, so Back can return to the list. */
    private val onPage: (Boolean) -> Unit,
) : FrameLayout(host) {

    /** One app in one profile: a launcher entry, or an app that only ever posted notifications. */
    private class App(val appId: String, val label: String, val pkg: String, val user: android.os.UserHandle, val work: Boolean)

    private val source = CardSource.Real
    private val topSlot = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private val search = searchField()
    private lateinit var list: ListView
    private var apps: List<App> = emptyList()
    private var shown: List<Any> = emptyList()
    private var loaded = false
    /** The app whose page is open, or null on the list. */
    private var open: App? = null

    /** On an app's page rather than the list. */
    val onApp get() = open != null


    /** [v] above the list's own header: the page's title and anything Settings shows on every Panel Tab. */
    fun setTop(v: View) {
        (v.parent as? ViewGroup)?.removeView(v)
        topSlot.removeAllViews()
        topSlot.addView(v, Ui.lp())
    }

    /** Shows the list, reading the apps the first time and their levels each time. */
    fun refresh() {
        if (!loaded) {
            loaded = true
            load()
        }
        filter()
    }

    /** Room at the bottom for the keyboard, as Settings' pages leave. */
    fun setBottomInset(px: Int) {
        list.setPadding(list.paddingLeft, list.paddingTop, list.paddingRight, dp(32) + px)
    }

    // --- The list

    /** Back to the list from an app's page. */
    fun showList() {
        val wasOpen = open != null
        open = null
        removeAllViews()
        addView(list, LayoutParams(-1, -1))
        filter()
        if (wasOpen) onPage(false)
    }

    /** Launcher entries in every profile, and apps that posted without one, read off the main thread. */
    private fun load() {
        val ctx = host.applicationContext
        // Copied here: both change on the main thread whenever a notification posts.
        val known = SeenChannels.apps.toList() + Prefs.appLevels.keys
        io.execute {
            val la = ctx.getSystemService(android.content.pm.LauncherApps::class.java)
            val me = Process.myUserHandle()
            val byId = LinkedHashMap<String, App>()
            for (user in la.profiles) {
                val entries = runCatching { la.getActivityList(null, user) }.getOrDefault(emptyList())
                for (a in entries) {
                    val pkg = a.componentName.packageName
                    if (pkg == ctx.packageName) continue
                    val id = "$pkg|${user.hashCode()}"
                    byId.putIfAbsent(id, App(id, a.applicationInfo.loadLabel(ctx.packageManager).toString(), pkg, user, user != me))
                }
            }
            // Apps that notified but have no launcher entry (system parts, carrier apps) can be set here too.
            val gone = ArrayList<String>()
            for (id in known) {
                if (id in byId) continue
                val pkg = id.substringBefore('|')
                val uid = id.substringAfter('|').toIntOrNull() ?: continue
                val user = android.os.UserHandle.getUserHandleForUid(uid * PER_USER_RANGE)
                val info = runCatching { la.getApplicationInfo(pkg, 0, user) }.getOrNull()
                if (info == null) {
                    gone += id
                    continue
                }
                byId[id] = App(id, info.loadLabel(ctx.packageManager).toString(), pkg, user, user != me)
            }
            val all = byId.values.sortedBy { AppMatch.fold(it.label) }
            main.post {
                gone.forEach(SeenChannels::forget)
                if (host.isDestroyed) return@post
                apps = all
                filter()
            }
        }
    }

    private fun changed(a: App) = source.appLevel(a.appId) != Level.NORMAL ||
        SeenChannels.channels(a.appId).any { source.channelLevel(a.appId, it.id) != null }

    private fun filter() {
        val q = search.text?.toString().orEmpty()
        shown = if (q.isNotBlank()) AppMatch.search(apps, q) { it.label } else {
            val (set, rest) = apps.partition(::changed)
            (if (set.isEmpty()) emptyList() else listOf<Any>(getString(R.string.app_levels_changed)) + set) +
                (if (rest.isEmpty()) emptyList() else listOf<Any>(getString(R.string.app_levels_all)) + rest)
        }
        rows.notifyDataSetChanged()
    }

    private val rows = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (shown[position] is App) 0 else 1
        override fun isEnabled(position: Int) = shown[position] is App
        override fun areAllItemsEnabled() = false

        override fun getView(position: Int, convert: View?, parent: ViewGroup): View {
            val item = shown[position]
            if (item !is App) return (convert as? TextView ?: heading("")).apply { text = item as String }
            val row = convert as? AppRow ?: AppRow()
            row.bind(item)
            return row
        }
    }

    /** An app: its icon, its name, and its level when it isn't Normal. */
    private inner class AppRow : LinearLayout(host) {
        val icon = ImageView(context)
        val name = text("", 16f, weight = 500).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val level = text("", 13.5f, secondary = true)
        var bound: App? = null

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = Ui.pressable(0, dp(16).toFloat(), c.ripple)
            addView(icon, LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(16) })
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(name)
                addView(level)
            }, LayoutParams(0, -2, 1f))
        }

        fun bind(a: App) {
            bound = a
            name.text = if (a.work) getString(R.string.app_levels_work, a.label) else a.label
            val l = source.appLevel(a.appId)
            val own = SeenChannels.channels(a.appId).count { source.channelLevel(a.appId, it.id) != null }
            level.text = buildList {
                if (l != Level.NORMAL) add(getString(levelLabel(l)))
                if (own > 0) add(resources.getQuantityString(R.plurals.app_level_channels_set, own, own))
            }.joinToString(" · ")
            level.visibility = if (level.text.isEmpty()) View.GONE else View.VISIBLE
            icon.setImageDrawable(null)
            iconOf(a) { d -> if (bound === a) icon.setImageDrawable(RoundedIcon(d)) }
        }
    }

    /** The time limit, a note on what levels do, and the search field, above the apps. */
    private fun header(): View = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        val group = SettingGroup(context, c)
        group.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            // Settings' search finds it by this, as it does a page's titled rows.
            tag = R.string.priority_limit
            addView(text(getString(R.string.priority_limit), 16f, weight = 500))
            addView(text(getString(R.string.priority_limit_desc), 13.5f, secondary = true), gap(3))
            addView(limitChoices(), gap(12))
        }, Ui.lp())
        addView(group, gap(16))
        addView(text(getString(R.string.app_levels_note), 13f, secondary = true).apply { setPadding(dp(4), 0, dp(4), 0) }, gap(12))
        addView(searchBar(), LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(20); bottomMargin = dp(4) })
    }

    /** 4 hours, 24 hours, 3 days, Never: one picked, as Settings' other segmented rows. */
    private fun limitChoices(): View {
        val row = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            dividerDrawable = GradientDrawable().apply { setSize(dp(2), 0) }
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        }
        val labels = listOf(R.string.priority_limit_4h, R.string.priority_limit_24h, R.string.priority_limit_3d, R.string.priority_limit_never)
        val check = host.getDrawable(R.drawable.ic_check)!!.mutate()
        val views = labels.map { l ->
            text(getString(l), 14f, weight = 500).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                minHeight = dp(40)
                setPadding(dp(6), dp(8), dp(6), dp(8))
                compoundDrawablePadding = dp(4)
            }.also { row.addView(it, LinearLayout.LayoutParams(0, -1, 1f)) }
        }
        fun paint() {
            val picked = Prefs.PRIORITY_LIMITS.indexOf(Prefs.priorityLimitHours)
            views.forEachIndexed { i, v ->
                val on = i == picked
                val full = dp(20).toFloat()
                val tight = dp(6).toFloat()
                val l = if (on || i == 0) full else tight
                val r = if (on || i == views.size - 1) full else tight
                v.background = c.pressable(if (on) c.primary else c.highest, floatArrayOf(l, l, r, r, r, r, l, l))
                v.setTextColor(if (on) c.onPrimary else c.text)
                v.setCompoundDrawablesRelativeWithIntrinsicBounds(if (on) check else null, null, null, null)
                v.compoundDrawableTintList = ColorStateList.valueOf(c.onPrimary)
                v.isSelected = on
            }
        }
        views.forEachIndexed { i, v ->
            v.setOnClickListener {
                Prefs.priorityLimitHours = Prefs.PRIORITY_LIMITS[i]
                paint()
            }
        }
        paint()
        return row
    }

    // --- An app's page

    private fun showApp(a: App) {
        val wasOpen = open != null
        open = a
        hideKeyboard()
        val body = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(32))
        }
        fun render() {
            body.removeAllViews()
            val level = source.appLevel(a.appId)
            body.addView(heading(getString(R.string.app_level_this_app)))
            val group = SettingGroup(host, c)
            for (l in Level.entries) {
                group.addView(choiceRow(getString(levelLabel(l)), getString(levelDescription(l)), l == level) {
                    if (l != level) source.setAppLevel(a.appId, l)
                    render()
                }, Ui.lp())
            }
            body.addView(group, gap(4))
            val channels = SeenChannels.channels(a.appId)
            body.addView(heading(getString(R.string.app_level_channels)))
            if (channels.isNotEmpty()) {
                val excluded = level == Level.EXCLUDED
                val chGroup = SettingGroup(host, c)
                for (ch in channels) {
                    val own = source.channelLevel(a.appId, ch.id)
                    val trailing = own?.let { getString(levelLabel(it)) } ?: getString(R.string.level_same_as_app)
                    chGroup.addView(valueRow(ch.name, trailing, enabled = !excluded) {
                        pickChannelLevel(a, ch, own, level) { render() }
                    }, Ui.lp())
                }
                body.addView(chGroup, gap(4))
            }
            val note = if (level == Level.EXCLUDED && channels.isNotEmpty()) R.string.app_level_channels_excluded
            else R.string.app_level_channels_note
            body.addView(text(getString(note), 13f, secondary = true).apply { setPadding(dp(4), 0, dp(4), 0) }, gap(12))
        }
        render()
        removeAllViews()
        val title = if (a.work) getString(R.string.app_levels_work, a.label) else a.label
        addView(LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            addView(topBar(title), Ui.lp(h = dp(64)))
            addView(ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                addView(body)
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        }, LayoutParams(-1, -1))
        if (!wasOpen) onPage(true)
    }

    private fun pickChannelLevel(a: App, ch: SeenChannels.Channel, own: Level?, app: Level, done: () -> Unit) {
        val options = listOf<Level?>(null) + Level.entries
        val labels = options.map { l ->
            if (l == null) getString(R.string.level_same_as_app_named, getString(levelLabel(app))) else getString(levelLabel(l))
        }
        android.app.AlertDialog.Builder(host)
            .setTitle(ch.name)
            .setSingleChoiceItems(labels.toTypedArray(), options.indexOf(own)) { d, i ->
                d.dismiss()
                if (options[i] != own) source.setChannelLevel(a.appId, ch.id, options[i])
                done()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    // --- Pieces

    private fun topBar(title: String) = LinearLayout(host).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), 0, dp(16), 0)
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_arrow_back)
            imageTintList = ColorStateList.valueOf(c.text)
            scaleType = ImageView.ScaleType.CENTER
            background = Ui.pressable(0, dp(24).toFloat(), c.ripple)
            contentDescription = getString(R.string.close)
            setOnClickListener { showList() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        addView(text(title, 22f).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
    }

    private fun heading(s: String) = text(s, 14f, weight = 600).apply {
        setTextColor(c.primary)
        setPadding(dp(12), dp(24), dp(12), dp(10))
    }

    /** A row picked from a set: its name, what it does, and a check when it's the one set. */
    private fun choiceRow(title: String, desc: String, on: Boolean, onClick: () -> Unit) = LinearLayout(host).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), dp(14), dp(18), dp(14))
        minimumHeight = dp(56)
        isSelected = on
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(title, 16f, weight = 500).apply { if (on) setTextColor(c.primary) })
            addView(text(desc, 13.5f, secondary = true), gap(3))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_check)
            imageTintList = ColorStateList.valueOf(c.primary)
            visibility = if (on) View.VISIBLE else View.INVISIBLE
        }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(12) })
        setOnClickListener { onClick() }
    }

    /** A row with a value beside its name, greyed when [enabled] is false. */
    private fun valueRow(title: String, value: String, enabled: Boolean, onClick: () -> Unit) = LinearLayout(host).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), dp(14), dp(18), dp(14))
        minimumHeight = dp(56)
        alpha = if (enabled) 1f else 0.5f
        addView(text(title, 16f, weight = 500), LinearLayout.LayoutParams(0, -2, 1f))
        addView(text(value, 14f, secondary = true), Ui.lp(-2).apply { marginStart = dp(16) })
        if (enabled) setOnClickListener { onClick() }
    }

    private fun searchField() = EditText(host).apply {
        background = null
        hint = getString(R.string.app_levels_search)
        setHintTextColor(c.textSecondary)
        setTextColor(c.text)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setPadding(0, 0, 0, 0)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) = Unit
            override fun afterTextChanged(s: Editable?) = filter()
        })
    }

    private fun searchBar() = LinearLayout(host).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.rounded(c.high, dp(26).toFloat())
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_search)
            imageTintList = ColorStateList.valueOf(c.textSecondary)
            scaleType = ImageView.ScaleType.CENTER
        }, LinearLayout.LayoutParams(dp(48), -1).apply { marginStart = dp(4) })
        addView(search, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(16) })
        setOnClickListener {
            search.requestFocus()
            host.getSystemService(InputMethodManager::class.java).showSoftInput(search, 0)
        }
    }

    private fun hideKeyboard() {
        host.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(search.windowToken, 0)
    }

    private fun text(s: CharSequence, sp: Float, weight: Int = 400, secondary: Boolean = false) = TextView(host).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (weight != 400) typeface = Typeface.create(Typeface.DEFAULT, weight, false)
        setTextColor(if (secondary) c.textSecondary else c.text)
        setLineSpacing(0f, 1.1f)
    }

    private fun gap(top: Int) = Ui.lp().apply { topMargin = dp(top) }

    /** [a]'s icon, badged for a work profile, loaded off the main thread and kept for the next bind. */
    private fun iconOf(a: App, done: (Drawable) -> Unit) {
        icons.get(a.appId)?.let { return done(it) }
        val ctx = host.applicationContext
        io.execute {
            val pm = ctx.packageManager
            val d = runCatching {
                val la = ctx.getSystemService(android.content.pm.LauncherApps::class.java)
                val plain = la.getApplicationInfo(a.pkg, 0, a.user).loadIcon(pm)
                if (a.work) pm.getUserBadgedIcon(plain, a.user) else plain
            }.getOrNull() ?: return@execute
            main.post {
                icons.put(a.appId, d)
                done(d)
            }
        }
    }

    // After every property above, which the list and its adapter use.
    init {
        val head = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            addView(topSlot, Ui.lp())
            addView(header(), Ui.lp())
        }
        list = ListView(host).apply {
            divider = null
            selector = ColorDrawable(0)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(16), 0, dp(16), dp(32))
            addHeaderView(head, null, false)
            adapter = rows
            setOnItemClickListener { _, _, i, _ -> (shown.getOrNull(i - headerViewsCount) as? App)?.let(::showApp) }
        }
        showList()
    }

    private fun getString(id: Int) = host.getString(id)
    private fun getString(id: Int, vararg args: Any) = host.getString(id, *args)

    private companion object {
        /** UIDs per Android user; an appId keeps only the user's number. */
        const val PER_USER_RANGE = 100000
        val io = Executors.newSingleThreadExecutor()
        val main = Handler(Looper.getMainLooper())
        val icons = LruCache<String, Drawable>(96)
    }
}
