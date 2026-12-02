// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.content.Context
import android.content.SharedPreferences

/**
 * The apps and channels Chronotif has seen post, so App levels can offer a channel a level of its
 * own (ADR 0031). A notification listener can't read an app's channel list; it only learns a channel
 * when something is posted on it. Kept in a file of its own, apart from the settings, since it comes
 * from notifications.
 */
object SeenChannels {
    /** A channel Chronotif has seen, under its app. */
    class Channel(val id: String, val name: String)

    private const val SEP = '\u001F'
    private var sp: SharedPreferences? = null
    /** appId to channel id to name, in the order first seen. */
    private val seen = LinkedHashMap<String, LinkedHashMap<String, String>>()

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences("seen_channels", Context.MODE_PRIVATE)
        sp = p
        seen.clear()
        for (s in p.getStringSet("seen", null).orEmpty()) {
            val (app, id, name) = s.split(SEP, limit = 3).takeIf { it.size == 3 } ?: continue
            seen.getOrPut(app) { LinkedHashMap() }[id] = name
        }
    }

    /** The apps that have posted, by [Entry.appId]. */
    val apps: Set<String> get() = seen.keys

    /** [appId]'s channels in the order first seen. */
    fun channels(appId: String): List<Channel> = seen[appId].orEmpty().map { (id, name) -> Channel(id, name) }

    /** [e]'s channel's name: as Android gives it, else as last seen, else its id. */
    fun name(e: Entry): String = e.channelName ?: seen[e.appId]?.get(e.channelId) ?: e.channelId

    /** Remembers [e]'s app and channel. Writes only when something is new or renamed. */
    fun note(e: Entry) {
        val p = sp ?: return
        if (e.pkg == BuildConfig.APPLICATION_ID || e.isSample) return
        val id = e.channelId
        val name = name(e)
        val chs = seen.getOrPut(e.appId) { LinkedHashMap() }
        if (chs[id] == name) return
        chs[id] = name
        write(p)
    }

    /** Forgets an app that is no longer installed. */
    fun forget(appId: String) {
        val p = sp ?: return
        if (seen.remove(appId) != null) write(p)
    }

    private fun write(p: SharedPreferences) {
        p.edit().putStringSet("seen", seen.flatMap { (app, c) -> c.map { (id, n) -> "$app$SEP$id$SEP$n" } }.toHashSet()).apply()
    }
}
