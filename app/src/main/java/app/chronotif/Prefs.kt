// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.content.Context
import android.content.SharedPreferences
import app.chronotif.core.AppLevel
import app.chronotif.core.Appearance
import app.chronotif.core.Attention
import app.chronotif.core.Level
import app.chronotif.core.LockClock

/**
 * What's kept across restarts: the settings (App levels among them), the last-check watermark, when
 * apps last notified, snoozes, pins, open times, currency rates, and Usage data waiting to be sent.
 */
object Prefs {
    const val SHAPE_TAB = 0
    const val SHAPE_HALF_SMALL = 1
    const val SHAPE_HALF_LARGE = 2
    const val SHAPE_CIRCLE = 3
    /** A thin line in a wider, unseen touch area. */
    const val SHAPE_LINE = 4
    /** A rounded square with a ring inside, sitting whole just inside the edge. */
    const val SHAPE_BUTTON = 5
    const val COLOUR_GREY = 0
    const val COLOUR_WHITE = 1
    const val COLOUR_BLACK = 2
    const val NEW_ACCENT = 0
    const val NEW_BLUE = 1
    const val NEW_GREEN = 2
    const val NEW_ORANGE = 3
    const val NEW_RED = 4
    const val NEW_PURPLE = 5
    /** The handle keeps its usual colour when something is New. */
    const val NEW_UNCHANGED = 6
    const val LOOK_FROSTED = 0
    const val LOOK_SOLID = 1
    const val LOOK_COUNT = 2
    const val LOCK_OFF = 0
    const val LOCK_WHEN_NEW = 1
    const val LOCK_ALWAYS = 2

    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        // Here rather than in App, because tests set up Prefs without App and read the version too.
        AppVersion.init(context)
        sp = context.applicationContext.getSharedPreferences("chronotif", Context.MODE_PRIVATE)
        notifiedMemo = null
        levels = null
        channels = null
        pins = null
        opened = null
        if (notifiedDirty) main.removeCallbacks(notifiedWrite)
        notifiedDirty = false
        // Asked before either writes its marker, which would make a new install look old.
        val old = existingInstall(context)
        keepOldDefaults(old)
        // Custom build returns to the original app. Select the existing native-lock option
        // once, including upgrades from experimental lock-screen builds.
        if (BuildConfig.CUSTOM && !sp.getBoolean("custom_native_lock_v1", false)) {
            sp.edit().putInt("lock_mode", LOCK_OFF).putBoolean("custom_native_lock_v1", true).apply()
        }
        keepOldGestures(old)
        keepOldOpacity(old)
        // Starts the Support sheet's quiet first week from the first run of a version that has it.
        if (!sp.contains(SUPPORT_SINCE)) sp.edit().putLong(SUPPORT_SINCE, System.currentTimeMillis()).apply()
    }

    /**
     * Two defaults changed in 0.2.7: the lock-screen view shows whenever there are notifications,
     * and Search's currency rates are on (ADR 0015). An install from before keeps what it had: its
     * first start after the update writes the old default into each of these it never set. A new
     * install, with nothing saved yet, gets the new ones. Runs once.
     */
    private fun keepOldDefaults(old: Boolean) {
        if (sp.getBoolean(DEFAULTS_SETTLED, false)) return
        val edit = sp.edit()
        if (old) {
            if (!sp.contains("lock_mode")) edit.putInt("lock_mode", LOCK_WHEN_NEW)
            if (!sp.contains("currency_rates")) edit.putBoolean("currency_rates", false)
        }
        edit.putBoolean(DEFAULTS_SETTLED, true).apply()
    }

    private const val DEFAULTS_SETTLED = "defaults_0_2_7"

    /** Updated from an older version, or with settings already saved (a restored backup, say). */
    private fun existingInstall(context: Context): Boolean {
        val info = try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            null
        }
        return (info != null && info.firstInstallTime != info.lastUpdateTime) || sp.all.isNotEmpty()
    }

    /**
     * The edge handle's defaults changed in 0.3.3 (ADR 0024): tap and swipe inward open Search and
     * hold is Sleep. An install from before keeps the map it had, written into each gesture it
     * never set, so nobody's handle changes under their finger. Runs once.
     */
    private fun keepOldGestures(old: Boolean) {
        if (sp.getBoolean(GESTURES_SETTLED, false)) return
        val edit = sp.edit()
        if (old) {
            for (g in app.chronotif.core.HandleGesture.entries) {
                if (!sp.contains("handle_gesture_${g.key}")) edit.putString("handle_gesture_${g.key}", g.before.key)
            }
        }
        edit.putBoolean(GESTURES_SETTLED, true).apply()
    }

    private const val GESTURES_SETTLED = "defaults_0_3_3"

    /**
     * A new install's edge handle starts faint, at [HANDLE_OPACITY_NEW]. An install from before
     * keeps the full-strength handle it had until the user moves the slider. Runs once.
     */
    private fun keepOldOpacity(old: Boolean) {
        if (sp.getBoolean(OPACITY_SETTLED, false)) return
        val edit = sp.edit()
        if (old && !sp.contains("handle_opacity")) edit.putInt("handle_opacity", HANDLE_OPACITY_MAX)
        edit.putBoolean(OPACITY_SETTLED, true).apply()
    }

    private const val OPACITY_SETTLED = "defaults_handle_opacity"

    /** Wall-clock time up to which the user has seen notifications. */
    val lastCheck: Long get() = sp.getLong("last_check", 0L)

    fun markChecked(seenUpTo: Long) {
        val next = Attention.advance(lastCheck, seenUpTo)
        if (next != lastCheck) {
            sp.edit().putLong("last_check", next).apply()
            NotifStore.changed()
        }
    }

    private const val SEP = '\u001F'

    /**
     * What the user made each app, by [Entry.appId] (ADR 0031), with when. An app that isn't here is
     * Normal. Kept as "appId␟LEVEL␟since" strings, read once and then cached.
     */
    val appLevels: Map<String, AppLevel>
        get() = levels ?: sp.getStringSet("app_levels", null).orEmpty().mapNotNull { s ->
            val (id, level, since) = s.split(SEP).takeIf { it.size == 3 } ?: return@mapNotNull null
            val l = runCatching { Level.valueOf(level) }.getOrNull() ?: return@mapNotNull null
            id to AppLevel(l, since.toLongOrNull() ?: 0L)
        }.toMap().also { levels = it }
    private var levels: Map<String, AppLevel>? = null

    fun appLevel(appId: String): AppLevel = appLevels[appId] ?: AppLevel.NORMAL

    /**
     * A channel's own level, or with a null [level] one following its app's, split no earlier than
     * [since] so that changing it back to its app's level brings nothing checked back up.
     */
    class ChannelLevel(val level: Level?, val since: Long)

    /** By "appId␟channelId". A channel that isn't here follows its app. */
    val channelLevels: Map<String, ChannelLevel>
        get() = channels ?: sp.getStringSet("channel_levels", null).orEmpty().mapNotNull { s ->
            val parts = s.split(SEP).takeIf { it.size == 4 } ?: return@mapNotNull null
            val l = if (parts[2] == "") null else runCatching { Level.valueOf(parts[2]) }.getOrNull() ?: return@mapNotNull null
            "${parts[0]}$SEP${parts[1]}" to ChannelLevel(l, parts[3].toLongOrNull() ?: 0L)
        }.toMap().also { channels = it }
    private var channels: Map<String, ChannelLevel>? = null

    /** The level [channelId] was given itself, or null while it follows its app. */
    fun channelLevel(appId: String, channelId: String): Level? = channelLevels[channelKey(appId, channelId)]?.level

    /**
     * What a notification on [channelId] is: its channel's own level, or its app's. An Excluded app
     * leaves all its channels out, whatever they were given, and they keep it for when it comes back.
     */
    fun levelOf(appId: String, channelId: String): AppLevel {
        val app = appLevel(appId)
        if (app.level == Level.EXCLUDED) return app
        val ch = channelLevels[channelKey(appId, channelId)] ?: return app
        return if (ch.level == null) AppLevel(app.level, maxOf(app.since, ch.since)) else AppLevel(ch.level, ch.since)
    }

    fun levelOf(e: Entry): AppLevel = levelOf(e.appId, e.channelId)

    /** Makes [appId] a [level] app now, moving its cards as [Attention.relevel] says. */
    fun setAppLevel(appId: String, level: Level, now: Long = System.currentTimeMillis()) {
        val from = appLevel(appId)
        val next = Attention.relevel(from, level, lastCheck, now)
        // A Normal app's own split matters only until the next check passes it.
        val kept = (appLevels + (appId to next)).filter { (_, l) -> l.level != Level.NORMAL || l.since > lastCheck }
        levels = kept
        sp.edit().putStringSet("app_levels", kept.entries.map { (id, l) -> "$id$SEP${l.level}$SEP${l.since}" }.toSet()).apply()
        // Excluding counts as a check of every channel's cards, those with a level of their own too
        // (ADR 0031); following channels take it from the app's split.
        if (level == Level.EXCLUDED && from.level != Level.EXCLUDED) {
            val prefix = channelKey(appId, "")
            val all = channelLevels
            if (all.any { (k, c) -> k.startsWith(prefix) && c.level != null }) keepChannels(all.mapValues { (k, c) ->
                if (k.startsWith(prefix) && c.level != null) ChannelLevel(c.level, maxOf(c.since, now)) else c
            })
        }
        NotifStore.changed()
    }

    /** Gives [channelId] its own [level] now, or with null makes it follow its app again. */
    fun setChannelLevel(appId: String, channelId: String, level: Level?, now: Long = System.currentTimeMillis()) {
        val key = channelKey(appId, channelId)
        val app = appLevel(appId)
        val next = Attention.relevel(levelOf(appId, channelId), level ?: app.level, lastCheck, now)
        val all = channelLevels.toMutableMap()
        // Following its app with nothing to hold back, a channel needs no entry.
        if (level == null && next.since <= app.since) all.remove(key) else all[key] = ChannelLevel(level, next.since)
        keepChannels(all)
        NotifStore.changed()
    }

    private fun keepChannels(all: Map<String, ChannelLevel>) {
        channels = all
        sp.edit().putStringSet("channel_levels", all.entries.map { (k, c) ->
            "$k$SEP${c.level?.name.orEmpty()}$SEP${c.since}"
        }.toSet()).apply()
    }

    private fun channelKey(appId: String, channelId: String) = "$appId$SEP$channelId"

    /** Priority time limit choices, in hours; 0 is Never. */
    val PRIORITY_LIMITS = listOf(4, 24, 72, 0)

    /** How long a Priority app's card may stay in Priority unopened, in hours; 0 is Never (ADR 0031). */
    var priorityLimitHours: Int
        get() = sp.getInt("priority_limit_hours", 24)
        set(v) {
            sp.edit().putInt("priority_limit_hours", v).apply()
            NotifStore.changed()
        }

    val priorityLimit: Long get() = priorityLimitHours.let { if (it == 0) Attention.NO_LIMIT else it * 3_600_000L }

    /** The end of a pin that lasts until the card is unpinned. */
    const val PIN_FOREVER = Long.MAX_VALUE

    /**
     * Pinned cards, as "until<TAB>key", kept across restarts (ADR 0031). Forgotten once the
     * notification is gone, unless it's only snoozed.
     */
    private fun pinTimes(): Map<String, Long> = pins ?: readTimes("pins").also { pins = it }
    private var pins: Map<String, Long>? = null

    fun pinnedUntil(key: String): Long = pinTimes()[key] ?: 0L

    fun pin(key: String, until: Long) = keepPins(pinTimes() + (key to until))

    fun unpin(key: String) {
        if (key in pinTimes()) keepPins(pinTimes() - key)
    }

    /** Forgets pins on notifications not in [active] and not snoozed, and pins that have ended. */
    fun forgetPins(active: Set<String>, now: Long = System.currentTimeMillis()) {
        val all = pinTimes()
        if (all.isEmpty()) return
        val snoozed = snoozes().mapTo(HashSet()) { it.substringAfter('\t') }
        val kept = all.filter { (k, until) -> until > now && (k in active || k in snoozed) }
        if (kept.size != all.size) keepPins(kept)
    }

    private fun keepPins(all: Map<String, Long>) {
        pins = all
        writeTimes("pins", all)
    }

    /**
     * When each notification was last opened from Chronotif, as "time<TAB>key", kept across restarts:
     * a Priority card stays up until it's opened (ADR 0031). Forgotten once the notification is gone.
     */
    private fun openedTimes(): Map<String, Long> = opened ?: readTimes("opened").also { opened = it }
    private var opened: Map<String, Long>? = null

    fun openedAt(key: String): Long = openedTimes()[key] ?: 0L

    fun markOpened(key: String, at: Long = System.currentTimeMillis()) = keepOpened(openedTimes() + (key to at))

    /** Forgets every notification not in [active]. */
    fun forgetOpened(active: Set<String>) {
        val all = openedTimes()
        if (all.keys.any { it !in active }) keepOpened(all.filterKeys { it in active })
    }

    private fun keepOpened(all: Map<String, Long>) {
        opened = all
        writeTimes("opened", all)
    }

    /** A notification key to a time, kept as "time<TAB>key" strings under [name]. */
    private fun readTimes(name: String): Map<String, Long> = sp.getStringSet(name, null).orEmpty().mapNotNull { s ->
        s.substringBefore('\t').toLongOrNull()?.let { s.substringAfter('\t') to it }
    }.toMap()

    private fun writeTimes(name: String, all: Map<String, Long>) {
        sp.edit().putStringSet(name, all.entries.map { (k, t) -> "$t\t$k" }.toSet()).apply()
        NotifStore.changed()
    }

    /** Off withholds the edge handle and lock-screen view without touching their settings. */
    var enabled: Boolean
        get() = sp.getBoolean("enabled", true)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    /** Swiping a card sideways clears it; off, cards clear from their Preview or a section's Clear. */
    var swipeToClear: Boolean
        get() = sp.getBoolean("swipe_to_clear", true)
        set(v) = sp.edit().putBoolean("swipe_to_clear", v).apply()

    /**
     * Notifications snoozed from Chronotif, as "until<TAB>key", kept across restarts: when Android
     * posts one again it has come back from its snooze and counts as New (ADR 0010).
     */
    private fun snoozes(): Set<String> = sp.getStringSet("snoozed", null).orEmpty()

    fun snoozed(key: String, until: Long) {
        val kept = snoozes().filterNot { it.substringAfter('\t') == key } + "$until\t$key"
        sp.edit().putStringSet("snoozed", kept.toSet()).apply()
    }

    /**
     * Whether [key] was snoozed, forgetting it. A snooze whose notification the app removed in the
     * meantime never comes back; it's dropped a day after it would have.
     */
    fun unsnooze(key: String, now: Long = System.currentTimeMillis()): Boolean {
        val all = snoozes()
        if (all.isEmpty()) return false
        var found = false
        val kept = all.filter { s ->
            val k = s.substringAfter('\t')
            val until = s.substringBefore('\t').toLongOrNull() ?: 0L
            if (k == key) found = true
            k != key && until + 86_400_000L > now
        }.toSet()
        if (kept != all) sp.edit().putStringSet("snoozed", kept).apply()
        return found
    }

    /** The status-bar swipe; it also needs Chronotif's accessibility service turned on. */
    var statusSwipeEnabled: Boolean
        get() = sp.getBoolean("status_swipe_enabled", true)
        set(v) = sp.edit().putBoolean("status_swipe_enabled", v).apply()

    var handleEnabled: Boolean
        get() = sp.getBoolean("handle_enabled", true)
        set(v) = sp.edit().putBoolean("handle_enabled", v).apply()

    var handleRight: Boolean
        get() = sp.getBoolean("handle_right", true)
        set(v) = sp.edit().putBoolean("handle_right", v).apply()

    /** Vertical position of the handle as a fraction of screen height. */
    var handleY: Float
        get() = sp.getFloat("handle_y", 0.22f)
        set(v) = sp.edit().putFloat("handle_y", v).apply()

    /** What's new: the release notes already shown, as [app.chronotif.core.WhatsNew.key]s; null before any. */
    var whatsNewSeen: Set<String>?
        get() = sp.getStringSet("whats_new_seen", null)
        set(v) = sp.edit().putStringSet("whats_new_seen", v).apply()

    /** What's new: the version code last looked at, so the notes are read once per update. */
    var whatsNewCode: Long
        get() = sp.getLong("whats_new_code", 0L)
        set(v) = sp.edit().putLong("whats_new_code", v).apply()

    private const val SUPPORT_SINCE = "support_since"

    /** When this install first ran a version with the Support sheet; [app.chronotif.core.SupportAsk] counts from it. */
    val supportSince: Long get() = sp.getLong(SUPPORT_SINCE, 0L)

    /** When the Support sheet last showed; 0 before it ever has. */
    var supportShown: Long
        get() = sp.getLong("support_shown", 0L)
        set(v) = sp.edit().putLong("support_shown", v).apply()

    /** Support was tapped once, on the sheet or the Ko-fi button. Whether anyone paid, nothing here knows. */
    var supportTapped: Boolean
        get() = sp.getBoolean("support_tapped", false)
        set(v) = sp.edit().putBoolean("support_tapped", v).apply()

    /** The name of the settings section last open, reopened next time unless a permission is missing. */
    var settingsSection: String?
        get() = sp.getString("settings_section_name", null)
        set(v) = sp.edit().putString("settings_section_name", v).apply()

    /**
     * The Tab last open in a settings section, by the name of its title's string resource, so a
     * Tab added or moved later doesn't land on the wrong one.
     */
    fun settingsTab(section: String): String? = sp.getString("settings_tab_$section", null)

    fun setSettingsTab(section: String, tab: String) = sp.edit().putString("settings_tab_$section", tab).apply()

    /** Settings in light or dark: one of the THEME_ constants. */
    var settingsTheme: Int
        get() = sp.getInt("settings_theme", THEME_SYSTEM)
        set(v) = sp.edit().putInt("settings_theme", v).apply()

    /**
     * How long Chronotif's own animations take: one of the ANIMATION_ constants. Android's
     * animation scale applies on top, so Remove animations still turns them off.
     */
    var animationSpeed: Int
        get() = sp.getInt("animation_speed", ANIMATION_QUICK)
        set(v) = sp.edit().putInt("animation_speed", v).apply()

    /** What [animationSpeed] multiplies each animation's length by. */
    val animationFactor: Float
        get() = when (animationSpeed) {
            ANIMATION_NORMAL -> 1.5f
            ANIMATION_RELAXED -> 2f
            else -> 1f
        }

    /**
     * Whether Stock is picked (ADR 0035). It isn't saved as numbers: the blur, dim, card opacity
     * and Card finish below are [Appearance.stock]'s for the phone, worked out at each read, so
     * a system update moves Stock with it. Changing any of them leaves Stock for Custom.
     */
    val stock: Boolean get() = sp.getBoolean("appearance_stock", false)

    /** The Style Stock stands for on this phone. */
    val stockStyle: Appearance.Style get() = Appearance.stock(SystemLook.hyperOs)

    /** Whether cards take the phone's own card colour: Stock on a phone it doesn't copy as Glass. */
    val systemCardColour: Boolean get() = stock && stockStyle.finish == Appearance.Finish.FLAT

    /** Stock's numbers saved as the user's own, so a change made under Stock starts from them. */
    private fun leaveStock() {
        if (!stock) return
        val s = stockStyle
        sp.edit()
            .putBoolean("appearance_stock", false)
            .putInt("appearance_blur", s.blur)
            .putInt("appearance_dim_blurred", s.dimBlurred)
            .putInt("appearance_dim_plain", s.dimPlain)
            .putInt("appearance_card_opacity", s.opacity)
            .putString("appearance_finish", s.finish.key)
            .apply()
    }

    /** The Backdrop's blur in percent of [Appearance.BLUR_MAX_DP] (ADR 0033). */
    var blur: Int
        get() = if (stock) stockStyle.blur else sp.getInt("appearance_blur", Appearance.BLUR_DEFAULT).coerceIn(0, 100)
        set(v) {
            leaveStock()
            sp.edit().putInt("appearance_blur", v.coerceIn(0, 100)).apply()
        }

    /** The Backdrop's dim in percent while it blurs; see [dimPlain] for without. */
    var dimBlurred: Int
        get() = if (stock) {
            stockStyle.dimBlurred
        } else {
            sp.getInt("appearance_dim_blurred", Appearance.DIM_BLURRED_DEFAULT).coerceIn(0, Appearance.DIM_MAX)
        }
        set(v) {
            leaveStock()
            sp.edit().putInt("appearance_dim_blurred", v.coerceIn(0, Appearance.DIM_MAX)).apply()
        }

    /** The Backdrop's dim in percent with no blur: turned down, or not offered by the phone right now. */
    var dimPlain: Int
        get() = if (stock) {
            stockStyle.dimPlain
        } else {
            sp.getInt("appearance_dim_plain", Appearance.DIM_PLAIN_DEFAULT).coerceIn(0, Appearance.DIM_MAX)
        }
        set(v) {
            leaveStock()
            sp.edit().putInt("appearance_dim_plain", v.coerceIn(0, Appearance.DIM_MAX)).apply()
        }

    /** How opaque cards are, in percent from [Appearance.OPACITY_MIN]. Not used under Glass. */
    var cardOpacity: Int
        get() = if (stock) {
            stockStyle.opacity
        } else {
            sp.getInt("appearance_card_opacity", Appearance.OPACITY_DEFAULT).coerceIn(Appearance.OPACITY_MIN, Appearance.OPACITY_MAX)
        }
        set(v) {
            leaveStock()
            sp.edit().putInt("appearance_card_opacity", v.coerceIn(Appearance.OPACITY_MIN, Appearance.OPACITY_MAX)).apply()
        }

    /** How cards are drawn: Flat, or Glass in place of the card colour and opacity (ADR 0035). */
    var finish: Appearance.Finish
        get() = if (stock) stockStyle.finish else Appearance.Finish.of(sp.getString("appearance_finish", null))
        set(v) {
            leaveStock()
            sp.edit().putString("appearance_finish", v.key).apply()
        }

    var accent: Appearance.Accent
        get() = Appearance.Accent.of(sp.getString("appearance_accent", null))
        set(v) = sp.edit().putString("appearance_accent", v.key).apply()

    /** The colour made with the picker; kept while another Accent colour is picked. */
    var accentCustom: Appearance.Custom
        get() = Appearance.Custom(
            sp.getInt("appearance_accent_hue", Appearance.Custom.DEFAULT.hue).coerceIn(0, 359),
            sp.getInt("appearance_accent_vividness", Appearance.Custom.DEFAULT.vividness).coerceIn(0, 100),
            sp.getInt("appearance_accent_shade", Appearance.Custom.DEFAULT.shade).coerceIn(0, 100),
        )
        set(v) = sp.edit()
            .putInt("appearance_accent_hue", v.hue)
            .putInt("appearance_accent_vividness", v.vividness)
            .putInt("appearance_accent_shade", v.shade)
            .apply()

    /** The card colour picked. Picking one under Stock leaves it, as Stock may use the phone's own. */
    var cardColour: Appearance.CardColour
        get() = Appearance.CardColour.of(sp.getString("appearance_card_colour", null))
        set(v) {
            leaveStock()
            sp.edit().putString("appearance_card_colour", v.key).apply()
        }

    /**
     * Sets the Backdrop, card opacity and Card finish [style] stands for; colours stay as
     * picked. Stock is kept as picked, so its numbers follow the phone.
     */
    fun applyStyle(style: Appearance.Style) {
        sp.edit()
            .putBoolean("appearance_stock", style == Appearance.Style.STOCK)
            .putInt("appearance_blur", style.blur)
            .putInt("appearance_dim_blurred", style.dimBlurred)
            .putInt("appearance_dim_plain", style.dimPlain)
            .putInt("appearance_card_opacity", style.opacity)
            .putString("appearance_finish", style.finish.key)
            .apply()
    }

    /** The Style picked, or the one the current settings match, or null for Custom. */
    val style: Appearance.Style?
        get() = if (stock) Appearance.Style.STOCK else Appearance.Style.of(blur, dimBlurred, dimPlain, cardOpacity, finish)

    const val ANIMATION_QUICK = 0
    const val ANIMATION_NORMAL = 1
    const val ANIMATION_RELAXED = 2

    const val THEME_SYSTEM = 0
    const val THEME_LIGHT = 1
    const val THEME_DARK = 2

    /** The edge handle's shape: one of the SHAPE_ constants. */
    var handleShape: Int
        get() = sp.getInt("handle_shape", SHAPE_HALF_SMALL)
        set(v) = sp.edit().putInt("handle_shape", v).apply()

    /** The edge handle's usual colour: one of the COLOUR_ constants. */
    var handleColour: Int
        get() = sp.getInt("handle_colour", COLOUR_GREY)
        set(v) = sp.edit().putInt("handle_colour", v).apply()

    /** The edge handle's colour while anything is New: one of the NEW_ constants. */
    var handleNewColour: Int
        get() = sp.getInt("handle_new_colour", NEW_ACCENT)
        set(v) = sp.edit().putInt("handle_new_colour", v).apply()

    /** The edge handle's style: one of the LOOK_ constants (subtle, bold, subtle with the New count). */
    var handleLook: Int
        get() = sp.getInt("handle_look", LOOK_FROSTED)
        set(v) = sp.edit().putInt("handle_look", v).apply()

    /** What each Handle gesture does (ADR 0022); unset, a new install's default (ADR 0024). */
    fun handleAction(g: app.chronotif.core.HandleGesture): app.chronotif.core.HandleAction =
        app.chronotif.core.HandleAction.of(sp.getString("handle_gesture_${g.key}", null), g.default)

    /** The app a gesture set to An app opens, as [Launchables.key]; never sent anywhere. */
    fun handleActionApp(g: app.chronotif.core.HandleGesture): String? = sp.getString("handle_gesture_${g.key}_app", null)

    fun setHandleAction(g: app.chronotif.core.HandleGesture, action: app.chronotif.core.HandleAction, appKey: String?) {
        sp.edit().putString("handle_gesture_${g.key}", action.key).putString("handle_gesture_${g.key}_app", appKey).apply()
    }

    /**
     * How opaque the edge handle is at rest, in percent from [HANDLE_OPACITY_MIN] to
     * [HANDLE_OPACITY_MAX]; touched, it shows at full strength.
     */
    var handleOpacity: Int
        get() = sp.getInt("handle_opacity", HANDLE_OPACITY_NEW).coerceIn(HANDLE_OPACITY_MIN, HANDLE_OPACITY_MAX)
        set(v) = sp.edit().putInt("handle_opacity", v.coerceIn(HANDLE_OPACITY_MIN, HANDLE_OPACITY_MAX)).apply()

    // Below 10% the handle can't be found again.
    const val HANDLE_OPACITY_MIN = 10
    const val HANDLE_OPACITY_MAX = 100
    const val HANDLE_OPACITY_NEW = 25
    const val HANDLE_OPACITY_STEP = 5

    var handleHideLandscape: Boolean
        get() = sp.getBoolean("handle_hide_landscape", true)
        set(v) = sp.edit().putBoolean("handle_hide_landscape", v).apply()

    /** When the lock-screen view shows. Whenever there are notifications, unless the install predates 0.2.7. */
    var lockMode: Int
        get() = sp.getInt("lock_mode", LOCK_ALWAYS)
        set(v) = sp.edit().putInt("lock_mode", v).apply()

    var floatingLockCards: Boolean
        get() = sp.getBoolean("floating_lock_cards", true)
        set(v) = sp.edit().putBoolean("floating_lock_cards", v).apply()

    /** Package-based floating-card exclusions, independent of notification-source filtering. */
    var floatingForegroundExclusions: Boolean
        get() = sp.getBoolean("floating_foreground_exclusions", true)
        set(v) = sp.edit().putBoolean("floating_foreground_exclusions", v).apply()

    var floatingForegroundApps: Set<String>
        get() = sp.getStringSet("floating_foreground_apps", emptySet()).orEmpty().toSet()
        set(v) = sp.edit().putStringSet("floating_foreground_apps", v.toSet()).apply()

    /** Optional application grouping for floating notification cards only. */
    var floatingGroupByApp: Boolean
        get() = sp.getBoolean("floating_group_by_app", true)
        set(v) = sp.edit().putBoolean("floating_group_by_app", v).apply()

    /** Inner group palette, separate from the selected card material and opacity. */
    var floatingGroupColourStyle: Int
        get() = sp.getInt("floating_group_colour_style", 2).coerceIn(0, 5)
        set(v) = sp.edit().putInt("floating_group_colour_style", v.coerceIn(0, 5)).apply()

    /** Display media cards only in the floating lock notification list. */
    var floatingLockMedia: Boolean
        get() = sp.getBoolean("floating_lock_media", true)
        set(v) = sp.edit().putBoolean("floating_lock_media", v).apply()

     /** Opt in to dismissing an entire Android notification when a lock card is removed. */
    var floatingLockSyncDismiss: Boolean
        get() = sp.getBoolean("floating_lock_sync_dismiss", false)
        set(v) = sp.edit().putBoolean("floating_lock_sync_dismiss", v).apply()

    /** Drawing-only recent notification icon capsule. */
    var floatingRecentAppIcons: Boolean
        get() = sp.getBoolean("floating_recent_app_icons", false)
        set(v) = sp.edit().putBoolean("floating_recent_app_icons", v).apply()

    /** Initial outer pile layout only; manual folds remain available. */
    /** Whole-card resting viewport; opt out to keep ordinary clipping. */
    var floatingMediaBelow: Boolean
        get() = sp.getBoolean("floating_media_below", false)
        set(v) = sp.edit().putBoolean("floating_media_below", v).apply()

    var floatingIconsBelow: Boolean
        get() = sp.getBoolean("floating_icons_below", false)
        set(v) = sp.edit().putBoolean("floating_icons_below", v).apply()

    var floatingPinIcons: Boolean
        get() = sp.getBoolean("floating_pin_icons", true)
        set(v) = sp.edit().putBoolean("floating_pin_icons", v).apply()

    var floatingWholeCardFit: Boolean
        get() = sp.getBoolean("floating_whole_card_fit", true)
        set(v) = sp.edit().putBoolean("floating_whole_card_fit", v).apply()

    var floatingStartInMainStack: Boolean
        get() = sp.getBoolean("floating_start_in_main_stack", true)
        set(v) = sp.edit().putBoolean("floating_start_in_main_stack", v).apply()

    /** Existing floating gestures are opt-out and retain their original defaults. */
    var floatingSwipeOpenIndividual: Boolean
        get() = sp.getBoolean("floating_swipe_open_individual", true)
        set(v) = sp.edit().putBoolean("floating_swipe_open_individual", v).apply()

    var floatingSwipeOpenGroup: Boolean
        get() = sp.getBoolean("floating_swipe_open_group", true)
        set(v) = sp.edit().putBoolean("floating_swipe_open_group", v).apply()

    var floatingSwipeMiddleFold: Boolean
        get() = sp.getBoolean("floating_swipe_middle_fold", true)
        set(v) = sp.edit().putBoolean("floating_swipe_middle_fold", v).apply()

    /** Optional individual bottom-edge fold; scrolling remains the default. */
    var floatingSwipeClose: Boolean
        get() = sp.getBoolean("floating_swipe_close", false)
        set(v) = sp.edit().putBoolean("floating_swipe_close", v).apply()

    /** Appearance of floating notification cards only. */
    /** Screenshot-matched preset. Stored custom appearance remains untouched. */
    var floatingSamsungStyle: Boolean
        get() = sp.getBoolean("floating_samsung_style", false)
        set(v) = sp.edit().putBoolean("floating_samsung_style", v).apply()

    /** Cosmetic outline on One UI floating notification faces and rear layers. */
    var floatingSamsungOutline: Boolean
        get() = sp.getBoolean("floating_samsung_outline", true)
        set(v) = sp.edit().putBoolean("floating_samsung_outline", v).apply()

    /** Independent outline preference for Classic, Rounded, Pill and Liquid Glass. */
    var floatingOtherCardOutline: Boolean
        get() = sp.getBoolean("floating_other_card_outline", true)
        set(v) = sp.edit().putBoolean("floating_other_card_outline", v).apply()

    val floatingCardOutline: Boolean
        get() = if (floatingSamsungStyle) floatingSamsungOutline else floatingOtherCardOutline

    /** Inner group surface base and darkness, preserving the selected alpha. */
    var floatingSamsungStackColour: String
        get() = sp.getString("floating_samsung_stack_colour", "auto") ?: "auto"
        set(v) = sp.edit().putString("floating_samsung_stack_colour", v).apply()

    var floatingSamsungStackDarkness: Int
        get() = sp.getInt("floating_samsung_stack_darkness", 15).coerceIn(0, 40)
        set(v) = sp.edit().putInt("floating_samsung_stack_darkness", v.coerceIn(0, 40)).apply()

    var floatingSamsungLight: Boolean
        get() = sp.getBoolean("floating_samsung_light", false)
        set(v) = sp.edit().putBoolean("floating_samsung_light", v).apply()

    var floatingSamsungBackground: String
        get() = sp.getString("floating_samsung_background", "auto") ?: "auto"
        set(v) = sp.edit().putString("floating_samsung_background", v).apply()

    var floatingSamsungOpacity: Int
        get() = sp.getInt("floating_samsung_opacity", 100).coerceIn(0, 100)
        set(v) = sp.edit().putInt("floating_samsung_opacity", v.coerceIn(0, 100)).apply()

    var floatingSamsungText: String
        get() = sp.getString("floating_samsung_text", "auto") ?: "auto"
        set(v) = sp.edit().putString("floating_samsung_text", v).apply()

    var floatingCardShape: Int
        get() = if (floatingSamsungStyle) 2 else sp.getInt("floating_card_shape", 0).coerceIn(0, 3)
        set(v) = sp.edit().putInt("floating_card_shape", v.coerceIn(0, 3)).apply()

    /** Automatic or a custom RGB background shared by all floating card shapes. */
    var floatingBackgroundColour: String
        get() = if (floatingSamsungStyle) (floatingSamsungBackground.takeUnless { it.equals("auto", true) }
            ?: if (floatingSamsungLight) "#F2F2F2" else "#2F2F2F")
            else sp.getString("floating_background_colour", "auto") ?: "auto"
        set(v) = sp.edit().putString("floating_background_colour", v).apply()

    /** Automatic or an opaque #RRGGBB colour, local to floating notification text. */
    var floatingTextColour: String
        get() = if (floatingSamsungStyle) (floatingSamsungText.takeUnless { it.equals("auto", true) }
            ?: if (!floatingSamsungLight && floatingSamsungBackground.equals("auto", true)) "#E5E5E5" else "auto")
            else sp.getString("floating_text_colour", "auto") ?: "auto"
        set(v) = sp.edit().putString("floating_text_colour", v).apply()

    /** Optional edge lighting on floating Liquid Glass only. */
    var floatingEnhancedGlass: Boolean
        get() = sp.getBoolean("floating_enhanced_glass", false)
        set(v) = sp.edit().putBoolean("floating_enhanced_glass", v).apply()

    /** Opt-in static image refraction, never a system wallpaper or screen capture. */
    /** Live translucent glass uses no sampled image. Static lens preferences stay saved. */
    var floatingLiveGlass: Boolean
        get() = sp.getBoolean("floating_live_glass", false)
        set(v) = sp.edit().putBoolean("floating_live_glass", v).apply()

    var floatingLiveTint: Int
        get() = sp.getInt("floating_live_tint", 35).coerceIn(0, 100)
        set(v) = sp.edit().putInt("floating_live_tint", v.coerceIn(0, 100)).apply()

    var floatingLiveRim: Int
        get() = sp.getInt("floating_live_rim", 65).coerceIn(0, 100)
        set(v) = sp.edit().putInt("floating_live_rim", v.coerceIn(0, 100)).apply()

    /** Whole backdrop system blur is optional, never enabled by default. */
    var floatingLiveBlur: Int
        get() = sp.getInt("floating_live_blur", 0).coerceIn(0, 100)
        set(v) = sp.edit().putInt("floating_live_blur", v.coerceIn(0, 100)).apply()

    var floatingRefraction: Boolean
        get() = sp.getBoolean("floating_refraction", false)
        set(v) = sp.edit().putBoolean("floating_refraction", v).apply()

    var floatingRefractionStrength: Int
        get() = sp.getInt("floating_refraction_strength", 50).coerceIn(0, 100)
        set(v) = sp.edit().putInt("floating_refraction_strength", v.coerceIn(0, 100)).apply()

    var floatingRefractionTint: Int
        get() = sp.getInt("floating_refraction_tint", 30).coerceIn(0, 100)
        set(v) = sp.edit().putInt("floating_refraction_tint", v.coerceIn(0, 100)).apply()

    var floatingRefractionBlur: Int
        get() = sp.getInt("floating_refraction_blur", 10).coerceIn(0, 100)
        set(v) = sp.edit().putInt("floating_refraction_blur", v.coerceIn(0, 100)).apply()

    var floatingRefractionRim: Int
        get() = sp.getInt("floating_refraction_rim", 65).coerceIn(0, 100)
        set(v) = sp.edit().putInt("floating_refraction_rim", v.coerceIn(0, 100)).apply()

    var floatingRefractionZoom: Int
        get() = sp.getInt("floating_refraction_zoom", 100).coerceIn(100, 160)
        set(v) = sp.edit().putInt("floating_refraction_zoom", v.coerceIn(100, 160)).apply()

    var floatingRefractionOffsetX: Int
        get() = sp.getInt("floating_refraction_offset_x", 0).coerceIn(-20, 20)
        set(v) = sp.edit().putInt("floating_refraction_offset_x", v.coerceIn(-20, 20)).apply()

    var floatingRefractionOffsetY: Int
        get() = sp.getInt("floating_refraction_offset_y", 0).coerceIn(-20, 20)
        set(v) = sp.edit().putInt("floating_refraction_offset_y", v.coerceIn(-20, 20)).apply()

    fun resetFloatingRefractionTuning() {
        sp.edit().putInt("floating_refraction_strength", 50)
            .putInt("floating_refraction_tint", 30)
            .putInt("floating_refraction_blur", 10)
            .putInt("floating_refraction_rim", 65)
            .putInt("floating_refraction_zoom", 100)
            .putInt("floating_refraction_offset_x", 0)
            .putInt("floating_refraction_offset_y", 0).apply()
    }

    var floatingGlassIntensity: Int
        get() = sp.getInt("floating_glass_intensity", 50).coerceIn(0, 100)
        set(v) = sp.edit().putInt("floating_glass_intensity", v.coerceIn(0, 100)).apply()

    var floatingGlassTint: Int
        get() = sp.getInt("floating_glass_tint", 0).coerceIn(0, 1)
        set(v) = sp.edit().putInt("floating_glass_tint", v.coerceIn(0, 1)).apply()

    /** -1 retains the exact Stage 11A gradient until the new opacity is adjusted. */
    var floatingGlassOpacity: Int
        get() = sp.getInt("floating_glass_opacity", -1).coerceIn(-1, 100)
        set(v) = sp.edit().putInt("floating_glass_opacity", v.coerceIn(-1, 100)).apply()

    var floatingGlassColour: String
        get() = sp.getString("floating_glass_colour", "auto") ?: "auto"
        set(v) = sp.edit().putString("floating_glass_colour", v).apply()

    var floatingTextOpacity: Int
        get() = if (floatingSamsungStyle) 100 else sp.getInt("floating_text_opacity", 100).coerceIn(0, 100)
        set(v) = sp.edit().putInt("floating_text_opacity", v.coerceIn(0, 100)).apply()

    /** Off by default; a bounded visual effect for floating cards only. */
    var floatingCardDepth: Int
        get() = if (floatingSamsungStyle) 0 else sp.getInt("floating_card_depth", 0).coerceIn(0, 12)
        set(v) = sp.edit().putInt("floating_card_depth", v.coerceIn(0, 12)).apply()

    fun resetFloatingAppearance() {
        sp.edit().putBoolean("floating_samsung_style", false).putInt("floating_card_shape", 0)
            .putBoolean("floating_samsung_light", false).putBoolean("floating_samsung_outline", true)
            .putBoolean("floating_other_card_outline", true)
            .putInt("floating_samsung_stack_darkness", 15).putString("floating_samsung_stack_colour", "auto")
            .putString("floating_samsung_background", "auto")
            .putInt("floating_samsung_opacity", 100).putString("floating_samsung_text", "auto")
            .putInt("floating_card_font", 15).putInt("floating_action_gap", 16)
            .putString("floating_text_colour", "auto").putString("floating_background_colour", "auto")
            .putInt("floating_glass_intensity", 50).putInt("floating_glass_tint", 0)
            .putBoolean("floating_enhanced_glass", false)
            .putBoolean("floating_live_glass", false).putInt("floating_live_tint", 35)
            .putInt("floating_live_rim", 65).putInt("floating_live_blur", 0)
            .putBoolean("floating_refraction", false).putInt("floating_refraction_strength", 50)
            .putInt("floating_refraction_tint", 30)
            .putInt("floating_refraction_blur", 10)
            .putInt("floating_refraction_rim", 65)
            .putInt("floating_refraction_zoom", 100)
            .putInt("floating_refraction_offset_x", 0)
            .putInt("floating_refraction_offset_y", 0)
            .putInt("floating_glass_opacity", -1).putString("floating_glass_colour", "auto")
            .putInt("floating_text_opacity", 100).putInt("floating_card_depth", 0).apply()
    }

    var floatingCardFont: Int
        get() = sp.getInt("floating_card_font", 15).coerceIn(12, 22)
        set(v) = sp.edit().putInt("floating_card_font", v.coerceIn(12, 22)).apply()

    var floatingActionGap: Int
        get() = sp.getInt("floating_action_gap", 16).coerceIn(8, 24)
        set(v) = sp.edit().putInt("floating_action_gap", v.coerceIn(8, 24)).apply()

    var floatingCardLift: Int
        get() = sp.getInt("floating_card_lift", 0).coerceIn(0, 12)
        set(v) = sp.edit().putInt("floating_card_lift", v.coerceIn(0, 12)).apply()

    var lockHideContent: Boolean
        get() = sp.getBoolean("lock_hide_content", false)
        set(v) = sp.edit().putBoolean("lock_hide_content", v).apply()

    /** Double-tapping empty space on the lock-screen view puts the display to sleep (ADR 0014). */
    var lockDoubleTapSleep: Boolean
        get() = sp.getBoolean("lock_double_tap_sleep", true)
        set(v) = sp.edit().putBoolean("lock_double_tap_sleep", v).apply()

    /** How far down the lock-screen view's clock rests, 0 (top) to [LockClock.POSITION_MAX] (ADR 0036). */
    var lockClockPosition: Int
        get() = sp.getInt("lock_clock_position", LockClock.POSITION_DEFAULT).coerceIn(0, LockClock.POSITION_MAX)
        set(v) = sp.edit().putInt("lock_clock_position", v.coerceIn(0, LockClock.POSITION_MAX)).apply()

    /** The lock-screen view's clock size in sp (ADR 0036). */
    var lockClockSize: Int
        get() = sp.getInt("lock_clock_size", LockClock.SIZE_DEFAULT).coerceIn(LockClock.SIZE_MIN, LockClock.SIZE_MAX)
        set(v) = sp.edit().putInt("lock_clock_size", v.coerceIn(LockClock.SIZE_MIN, LockClock.SIZE_MAX)).apply()

    /**
     * The Lock-screen shortcuts, left and right. Flashlight and Camera unless changed, older
     * installs included: the lock-screen view covered the stock lock screen's own shortcuts.
     */
    var lockShortcutLeft: app.chronotif.core.LockShortcut
        get() = app.chronotif.core.LockShortcut.of(sp.getString("lock_shortcut_left", null), app.chronotif.core.LockShortcut.DEFAULT_LEFT)
        set(v) = sp.edit().putString("lock_shortcut_left", v.key).apply()

    var lockShortcutRight: app.chronotif.core.LockShortcut
        get() = app.chronotif.core.LockShortcut.of(sp.getString("lock_shortcut_right", null), app.chronotif.core.LockShortcut.DEFAULT_RIGHT)
        set(v) = sp.edit().putString("lock_shortcut_right", v.key).apply()

    /** The app a slot set to An app opens, as [Launchables.key]; never sent anywhere. */
    var lockShortcutLeftApp: String?
        get() = sp.getString("lock_shortcut_left_app", null)
        set(v) = sp.edit().putString("lock_shortcut_left_app", v).apply()

    var lockShortcutRightApp: String?
        get() = sp.getString("lock_shortcut_right_app", null)
        set(v) = sp.edit().putString("lock_shortcut_right_app", v).apply()

    /** Whether the Chronotif QR scanner tile is in Quick Settings, as far as Android has told the tile. */
    var qrTileAdded: Boolean
        get() = sp.getBoolean("qr_tile_added", false)
        set(v) = sp.edit().putBoolean("qr_tile_added", v).apply()

    /** Where the person's touch put their under-display fingerprint sensor's top edge, as a
     *  fraction of the screen's height; 0 when it hasn't been fitted (see FingerprintSpot). */
    var fingerprintTop: Float
        get() = sp.getFloat("fingerprint_top", 0f)
        set(v) = sp.edit().putFloat("fingerprint_top", v).apply()

    // --- Panel header. Android decides what the time and date say; these choose what shows,
    // where and how big (ADR 0005).

    const val DATE_ALIGN_TOP = 0
    const val DATE_ALIGN_CENTER = 1
    const val DATE_ALIGN_BOTTOM = 2
    const val CLOCK_SIZE_MIN = 32
    const val CLOCK_SIZE_MAX = 64

    var headerClock: Boolean
        get() = sp.getBoolean("header_clock", true)
        set(v) = sp.edit().putBoolean("header_clock", v).apply()

    /** In sp, so it still grows with the system font size. */
    var headerClockSize: Int
        get() = sp.getInt("header_clock_size", 48).coerceIn(CLOCK_SIZE_MIN, CLOCK_SIZE_MAX)
        set(v) = sp.edit().putInt("header_clock_size", v.coerceIn(CLOCK_SIZE_MIN, CLOCK_SIZE_MAX)).apply()

    /** The date beside the clock instead of under it. */
    var headerDateBeside: Boolean
        get() = sp.getBoolean("header_date_beside", false)
        set(v) = sp.edit().putBoolean("header_date_beside", v).apply()

    /** How the date lines up with the clock beside it. */
    var headerDateAlign: Int
        get() = sp.getInt("header_date_align", DATE_ALIGN_BOTTOM)
        set(v) = sp.edit().putInt("header_date_align", v).apply()

    var headerWeekday: Boolean
        get() = sp.getBoolean("header_weekday", true)
        set(v) = sp.edit().putBoolean("header_weekday", v).apply()

    var headerYear: Boolean
        get() = sp.getBoolean("header_year", false)
        set(v) = sp.edit().putBoolean("header_year", v).apply()

    var headerShortNames: Boolean
        get() = sp.getBoolean("header_short_names", false)
        set(v) = sp.edit().putBoolean("header_short_names", v).apply()

    /** A gear at the header's end that opens Android's Settings. */
    var headerSettings: Boolean
        get() = sp.getBoolean("header_settings", true)
        set(v) = sp.edit().putBoolean("header_settings", v).apply()

    /** Search: pulled down from the top of the panel or lock-screen view (ADR 0008). */
    var pullDownSearch: Boolean
        get() = sp.getBoolean("app_search", true)
        set(v) = sp.edit().putBoolean("app_search", v).apply()

    /**
     * Search shows its Suggestions, the apps that notified most recently, before anything is typed.
     * [lastNotified] is kept either way, since the shortcut picker suggests from it too (ADR 0040).
     */
    var searchSuggestions: Boolean
        get() = sp.getBoolean("search_suggestions", true)
        set(v) = sp.edit().putBoolean("search_suggestions", v).apply()

    /** Search's web row: an index into [app.chronotif.core.WebQuery.Engine], Google by default. */
    var searchEngine: Int
        get() = sp.getInt("search_engine", 0)
        set(v) = sp.edit().putInt("search_engine", v).apply()

    /** Search finds contacts. Off until turned on, which asks for the Contacts permission. */
    var searchContacts: Boolean
        get() = sp.getBoolean("search_contacts", false)
        set(v) = sp.edit().putBoolean("search_contacts", v).apply()

    /** Search's call buttons place calls, WhatsApp ones included. Off until turned on, which asks for the Phone permission. */
    var searchCalls: Boolean
        get() = sp.getBoolean("search_calls", false)
        set(v) = sp.edit().putBoolean("search_calls", v).apply()

    /**
     * Search converts currencies with the ECB's daily rates, downloaded when a currency is typed.
     * On, unless the install predates 0.2.7, when it was opt-in (ADR 0015).
     */
    var currencyRates: Boolean
        get() = sp.getBoolean("currency_rates", true)
        set(v) = sp.edit().putBoolean("currency_rates", v).apply()

    /** The last downloaded rates, in [app.chronotif.core.Money.encode]'s form. */
    var exchangeRates: String?
        get() = sp.getString("exchange_rates", null)
        set(v) = sp.edit().putString("exchange_rates", v).apply()

    var exchangeRatesFetchedAt: Long
        get() = sp.getLong("exchange_rates_at", 0L)
        set(v) = sp.edit().putLong("exchange_rates_at", v).apply()

    /**
     * Search gives Definitions from a downloaded dictionary (ADR 0026). Off until turned on, even on
     * new installs, since turning it on downloads 6 MB.
     */
    var definitions: Boolean
        get() = sp.getBoolean("definitions", false)
        set(v) = sp.edit().putBoolean("definitions", v).apply()

    /** Search finds calendar events. Off until turned on, which asks for the Calendar permission. */
    var searchCalendar: Boolean
        get() = sp.getBoolean("search_calendar", false)
        set(v) = sp.edit().putBoolean("search_calendar", v).apply()

    /** Search finds Files. Off until turned on, which asks for All files access or the media permissions (ADR 0023). */
    var searchFiles: Boolean
        get() = sp.getBoolean("search_files", false)
        set(v) = sp.edit().putBoolean("search_files", v).apply()

    /** The Tutorial part and step the user left at, as "PART:step", or null. */
    var tutorialPlace: String?
        get() = sp.getString("tutorial_place", null)
        set(v) = sp.edit().putString("tutorial_place", v).apply()

    /** Tutorial parts the user has finished, by [Tutorial.Part] name. */
    var tutorialDone: Set<String>
        get() = sp.getStringSet("tutorial_done", null).orEmpty().toSet()
        set(v) = sp.edit().putStringSet("tutorial_done", v).apply()

    /** Search checklist steps the user said Not now to, by [SearchSetup.Step] name. */
    var searchSetupSkipped: Set<String>
        get() = sp.getStringSet("search_setup_skipped", null).orEmpty().toSet()
        set(v) = sp.edit().putStringSet("search_setup_skipped", v).apply()

    /** Whether the Search tile is in Quick Settings, as far as Android has told the tile. */
    var searchTileAdded: Boolean
        get() = sp.getBoolean("search_tile_added", false)
        set(v) = sp.edit().putBoolean("search_tile_added", v).apply()

    /**
     * When each app last notified, for Search's suggestion row: app id (package|user) to
     * arrival time. Times only, never content, and only the most recent few apps are kept.
     */
    val lastNotified: Map<String, Long> get() = HashMap(notifiedNow())

    /**
     * [lastNotified] as it stands. Every arrival updates it here, and [flushNotified] writes it out
     * later, so a burst of notifications doesn't parse and rewrite the preferences file each time.
     * A process killed before the write loses only those last few seconds of recency.
     */
    private var notifiedMemo: MutableMap<String, Long>? = null
    private var notifiedDirty = false
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private val notifiedWrite = Runnable { flushNotified() }

    private fun notifiedNow(): MutableMap<String, Long> = notifiedMemo
        ?: sp.getString("last_notified", null).orEmpty().split(';').mapNotNull { pair ->
            val i = pair.lastIndexOf('=')
            if (i <= 0) null else pair.substring(i + 1).toLongOrNull()?.let { pair.substring(0, i) to it }
        }.toMap(HashMap()).also { notifiedMemo = it }

    /** Called on the main thread, as each notification arrives. */
    fun notified(appId: String, at: Long) {
        val all = notifiedNow()
        if ((all[appId] ?: 0L) >= at) return
        all[appId] = at
        if (all.size > LAST_NOTIFIED_KEPT) all.remove(all.minBy { it.value }.key)
        if (!notifiedDirty) {
            notifiedDirty = true
            main.postDelayed(notifiedWrite, NOTIFIED_WRITE_DELAY_MS)
        }
    }

    /** Writes [lastNotified] out now, if it changed: a while after an arrival, when the screen goes off, and when the listener stops. */
    fun flushNotified() {
        if (!notifiedDirty) return
        notifiedDirty = false
        main.removeCallbacks(notifiedWrite)
        val kept = notifiedNow().entries.sortedByDescending { it.value }
        sp.edit().putString("last_notified", kept.joinToString(";") { "${it.key}=${it.value}" }).apply()
    }

    /** How long arrivals gather before [lastNotified] is written. */
    private const val NOTIFIED_WRITE_DELAY_MS = 10_000L

    /** Enough to fill the row when some of them can't be launched (uninstalled, no launcher entry). */
    private const val LAST_NOTIFIED_KEPT = 16

    /**
     * Auto-update (ADR 0025): on unless turned off, including installs from before it was, which
     * never stored a choice. Someone who turned it off keeps it off.
     */
    var autoUpdate: Boolean
        get() = sp.getBoolean("auto_update", true)
        set(v) = sp.edit().putBoolean("auto_update", v).apply()

    /**
     * The notice that Auto-update is on has been answered. Someone who already chose, on or off,
     * has nothing to be told.
     */
    var autoUpdateNoticed: Boolean
        get() = sp.getBoolean("auto_update_noticed", sp.contains("auto_update"))
        set(v) = sp.edit().putBoolean("auto_update_noticed", v).apply()

    /** Nightly APKs opt into nightly updates on first install; existing choices persist. */
    var nightlyUpdates: Boolean
        get() = sp.getBoolean("nightly_updates", BuildConfig.NIGHTLY)
        set(v) = sp.edit().putBoolean("nightly_updates", v).apply()

    // --- Usage data (ADR 0016) ---

    /** Usage data is sent; on unless turned off. */
    var usageData: Boolean
        get() = sp.getBoolean("usage_data", true)
        set(v) = sp.edit().putBoolean("usage_data", v).apply()

    /** The notice that Usage data is on has been answered in settings. */
    var usageNoticed: Boolean
        get() = sp.getBoolean("usage_noticed", false)
        set(v) = sp.edit().putBoolean("usage_noticed", v).apply()

    /** The random install ID events carry; null while Usage data is off. */
    var usageId: String?
        get() = sp.getString("usage_id", null)
        set(v) = sp.edit().putString("usage_id", v).apply()

    /** The day (epoch day) the waiting counts began. */
    var usageDay: Long
        get() = sp.getLong("usage_day", 0L)
        set(v) = sp.edit().putLong("usage_day", v).apply()

    /** The day's counts, in [app.chronotif.core.Usage.encodeCounts]'s form. */
    val usageCounts: String? get() = sp.getString("usage_counts", null)

    /** The day's timed Panel opens, in [app.chronotif.core.Usage.encodeSpeeds]'s form. */
    val usageSpeeds: String? get() = sp.getString("usage_speeds", null)

    /** Crashes waiting to be sent. */
    val usageCrashes: String? get() = sp.getString("usage_crashes", null)

    /** The counts and speeds kept in memory; null leaves that one as it is. */
    fun keepUsage(counts: String?, speeds: String?) {
        sp.edit().apply {
            if (counts != null) putString("usage_counts", counts)
            if (speeds != null) putString("usage_speeds", speeds)
        }.apply()
    }

    /** Written at once with the counts and speeds kept in memory: it's called as the process ends. */
    @android.annotation.SuppressLint("ApplySharedPref")
    fun keepUsageCrashes(v: String, counts: String?, speeds: String?) {
        sp.edit().apply {
            putString("usage_crashes", v)
            if (counts != null) putString("usage_counts", counts)
            if (speeds != null) putString("usage_speeds", speeds)
        }.commit()
    }

    /** A batch built and not yet taken by PostHog: its exact request body, sent again unchanged. */
    val usageBatch: String? get() = sp.getString("usage_batch", null)

    /**
     * Keeps [batch] and takes what went into it out of what's waiting, in one write that's on disk
     * before the batch is sent: a lost answer then resends this batch, never a second one.
     */
    @android.annotation.SuppressLint("ApplySharedPref")
    fun keepUsageBatch(batch: String?, day: Long, counts: String, speeds: String, crashes: String) {
        sp.edit().putString("usage_batch", batch).putLong("usage_day", day).putString("usage_counts", counts)
            .putString("usage_speeds", speeds).putString("usage_crashes", crashes).putBoolean("usage_on_pending", false)
            .commit()
    }

    /** PostHog has [batch], or never will; a different batch kept since stays. */
    @android.annotation.SuppressLint("ApplySharedPref")
    fun dropUsageBatch(batch: String) {
        if (usageBatch == batch) sp.edit().remove("usage_batch").commit()
    }

    /** The newest app exit already looked at, so each ANR is counted once. */
    var usageExitsSeen: Long
        get() = sp.getLong("usage_exits_seen", 0L)
        set(v) = sp.edit().putLong("usage_exits_seen", v).apply()

    /** A new install of Usage data hasn't sent its first event yet. */
    var usageOnPending: Boolean
        get() = sp.getBoolean("usage_on_pending", false)
        set(v) = sp.edit().putBoolean("usage_on_pending", v).apply()

    /** Forgets the install ID and everything waiting to be sent. */
    fun clearUsage() {
        sp.edit().remove("usage_id").remove("usage_day").remove("usage_counts").remove("usage_speeds")
            .remove("usage_crashes").remove("usage_exits_seen").remove("usage_on_pending").remove("usage_batch").apply()
    }

    /** A version that failed to install; automatic checks skip it until a manual retry. */
    var updateFailedVersion: String?
        get() = sp.getString("update_failed_version", null)
        set(v) = sp.edit().putString("update_failed_version", v).apply()

    /** The newest version Update available asked about. */
    var updateAvailable: String?
        get() = sp.getString("update_available", null)
        set(v) = sp.edit().putString("update_available", v).apply()

    /** The version Update available last notified about; a Nightly build is notified once (ADR 0027). */
    var updateOffered: String?
        get() = sp.getString("update_offered", null)
        set(v) = sp.edit().putString("update_offered", v).apply()

    /** When the daily update job last started a check, in epoch ms; 0 if it never has. */
    var updateDailyAt: Long
        get() = sp.getLong("update_daily_at", 0L)
        set(v) = sp.edit().putLong("update_daily_at", v).apply()

    /** How the last update check, or the install it started, ended: an [Updater.Outcome] key, or null before the first. */
    val updateOutcome: String? get() = sp.getString("update_outcome", null)

    /** The HTTP status or install status behind [updateOutcome], 0 when there's none. */
    val updateOutcomeCode: Int get() = sp.getInt("update_outcome_code", 0)

    /** [updateOutcome] came from "Check for updates" in Settings, not the daily job. */
    val updateOutcomeManual: Boolean get() = sp.getBoolean("update_outcome_manual", false)

    fun keepUpdateOutcome(outcome: String, code: Int, manual: Boolean) {
        sp.edit().putString("update_outcome", outcome).putInt("update_outcome_code", code)
            .putBoolean("update_outcome_manual", manual).apply()
    }
}
