// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.chronotif.core.Definitions
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

/**
 * The dictionary behind Definitions (ADR 0026): Open English WordNet, built into SQLite by
 * `tools/definitions/build.py` and published as a release asset. Nothing is downloaded until
 * *Settings → Search → Definitions* is turned on, and the request carries nothing typed: it's the
 * same file for everyone, checked against [SHA256] before it's used.
 *
 * Turned on, the download starts at once on any network, since the user just asked for it; a
 * failure retries in a job. A newer [VERSION] shipped in an app update waits for Wi-Fi with the
 * battery not low, and the older file keeps answering until the new one is in place.
 */
object Dictionary {
    private const val TAG = "Dictionary"
    const val VERSION = "oewn-2025"
    private const val URL_BASE = "https://github.com/nagarete/chronotif/releases/download/definitions-$VERSION"
    private const val FILE = "definitions-$VERSION.db"
    /** Where the file comes from; tests point it elsewhere so they never reach the network. */
    internal var source = "$URL_BASE/$FILE.gz"
    private const val SHA256 = "569b17ce9862885351fc1a30e073d434466014081e979151a5ce6ba408082c9d"
    /** The compressed size, for progress when the server sends no length. */
    const val DOWNLOAD_BYTES = 6_090_602L
    /** What the file takes once in place, for Settings to say. */
    const val INSTALLED_BYTES = 14_770_176L
    /** The schema `build.py` writes; a file with another is refused. */
    private const val SCHEMA = "1"
    private const val JOB_ID = 3

    enum class State { OFF, DOWNLOADING, FAILED, READY }

    private val main = Handler(Looper.getMainLooper())
    private val watchers = LinkedHashSet<() -> Unit>()

    @Volatile private var downloading = false
    @Volatile private var cancelled = false
    /** 0 to 100 while [downloading]. */
    @Volatile var progress = 0
        private set
    private val waiting = ArrayList<(Boolean) -> Unit>()

    /** Guards [db], which [lookup] reads on Search's lane and [turnOff] closes on the main thread. */
    private val lock = Any()
    private var db: SQLiteDatabase? = null
    private var dbFile: File? = null

    private fun dir(context: Context) = File(context.noBackupFilesDir, "definitions")
    private fun current(context: Context) = File(dir(context), FILE)

    /** The newest dictionary file on the phone, which may be an older version while a new one waits for Wi-Fi. Disk reads: not on the main thread. */
    private fun installed(context: Context): File? {
        val now = current(context)
        val found = if (now.isFile) now else dir(context).listFiles { f -> f.isFile && f.name.startsWith("definitions-") && f.name.endsWith(".db") }
            ?.maxByOrNull { it.lastModified() }
        have = found != null
        scanned = true
        return found
    }

    /** What [installed] last found, so [state] needn't touch the disk on the main thread. */
    @Volatile private var have = false
    @Volatile private var scanned = false

    /**
     * Main thread: off, getting the file, waiting to try again with nothing to answer from, or
     * answering. Before the first look at the disk it says ready; a lookup then finds out.
     */
    fun state(): State = when {
        !Prefs.definitions -> State.OFF
        have || !scanned -> State.READY
        downloading -> State.DOWNLOADING
        else -> State.FAILED
    }

    /** Called on the main thread when [state] or [progress] changes. */
    fun watch(w: () -> Unit) {
        watchers += w
    }

    fun unwatch(w: () -> Unit) {
        watchers -= w
    }

    private fun changed() = main.post { watchers.toList().forEach { it() } }

    /**
     * Turns Definitions on and starts the download now, on any network. A job on any network backs
     * it up: it joins the download under way, finishes it if Chronotif is closed first, and tries
     * again after a failure.
     */
    fun turnOn(context: Context) {
        Prefs.definitions = true
        cancelled = false
        val app = context.applicationContext
        download(app) {}
        schedule(app, upgrade = false)
        changed()
    }

    /** Turns Definitions off and deletes the dictionary; the caller has asked the user first. */
    fun turnOff(context: Context) {
        Prefs.definitions = false
        cancelled = true
        val app = context.applicationContext
        app.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
        close()
        have = false
        Background.run { dir(app).deleteRecursively() }
        changed()
    }

    /**
     * On every app start: with Definitions on but this version's file missing, gets it in a job;
     * with it off, clears anything left behind. Cheap; runs off the main thread.
     */
    fun sync(context: Context) {
        val app = context.applicationContext
        Background.run {
            if (!Prefs.definitions) {
                if (dir(app).exists()) dir(app).deleteRecursively()
                return@run
            }
            if (installed(app) == current(app)) return@run
            // An older version still answers, so the new one can wait for Wi-Fi.
            schedule(app, upgrade = installed(app) != null)
        }
    }

    private fun schedule(context: Context, upgrade: Boolean) {
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, DictionaryJob::class.java))
            .setRequiredNetworkType(if (upgrade) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
            .setRequiresBatteryNotLow(upgrade)
            .setPersisted(false)
            .build()
        runCatching { context.getSystemService(JobScheduler::class.java).schedule(job) }
    }

    /**
     * Downloads this version's file unless one is under way, then tells [done] on the main thread
     * whether it's in place. Every caller waiting on the same download is told.
     */
    fun download(context: Context, done: (Boolean) -> Unit) {
        val app = context.applicationContext
        synchronized(waiting) {
            waiting += done
            if (downloading) return
            downloading = true
        }
        cancelled = false
        progress = 0
        // Checked on the background lane, after any deletion asked for just before (turned off, then on again).
        Background.run {
            val target = current(app)
            if (target.isFile && readable(target)) {
                have = true
                finish(true)
            } else {
                thread(name = "definitions") {
                    finish(runCatching { fetch(app) }.onFailure { Log.w(TAG, "Couldn't download definitions", it) }.getOrDefault(false))
                }
            }
        }
    }

    private fun finish(ok: Boolean) {
        val tell = synchronized(waiting) {
            downloading = false
            waiting.toList().also { waiting.clear() }
        }
        main.post { tell.forEach { it(ok) } }
        changed()
    }

    /** Ends a download under way; JobScheduler calls for it when the job's network goes. */
    fun stop() {
        cancelled = true
    }

    /** Streams the gzipped file to disk, checking its hash on the way, then swaps it in. */
    private fun fetch(context: Context): Boolean {
        val dir = dir(context).apply { mkdirs() }
        val part = File(dir, "$FILE.part")
        val c = URL(source).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", "Chronotif/${BuildConfig.VERSION_NAME}")
        try {
            if (c.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${c.responseCode}")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: DOWNLOAD_BYTES
            val sha = MessageDigest.getInstance("SHA-256")
            var read = 0L
            val counted = object : java.io.FilterInputStream(c.inputStream) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (cancelled) throw IOException("cancelled")
                    val n = super.read(b, off, len)
                    if (n > 0) {
                        read += n
                        val p = (read * 100 / total).toInt().coerceIn(0, 99)
                        if (p != progress) {
                            progress = p
                            changed()
                        }
                    }
                    return n
                }
            }
            DigestInputStream(counted.buffered(64 * 1024), sha).use { digest ->
                GZIPInputStream(digest, 64 * 1024).use { gz -> part.outputStream().use { gz.copyTo(it, 64 * 1024) } }
            }
            val got = sha.digest().joinToString("") { "%02x".format(it) }
            if (got != SHA256) throw IOException("SHA-256 mismatch: $got")
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            c.disconnect()
        }
        if (!readable(part) || cancelled || !Prefs.definitions) {
            part.delete()
            return false
        }
        val target = current(context)
        synchronized(lock) {
            close()
            if (!part.renameTo(target)) return false
        }
        // Older versions go once this one is in place.
        dir.listFiles()?.filter { it != target }?.forEach { it.delete() }
        progress = 100
        have = true
        return true
    }

    /** The file opens and has the schema this version reads. */
    private fun readable(f: File): Boolean = runCatching {
        SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { d ->
            d.rawQuery("SELECT value FROM meta WHERE name = 'schema'", null).use { it.moveToFirst() && it.getString(0) == SCHEMA }
        }
    }.getOrDefault(false)

    private fun close() = synchronized(lock) {
        db?.close()
        db = null
        dbFile = null
    }

    /** The open dictionary, opened on first use and again when a newer file replaces it. Call under [lock]. */
    private fun open(context: Context): SQLiteDatabase? {
        val file = installed(context) ?: return null
        if (db != null && dbFile == file) return db
        db?.close()
        db = runCatching {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
        }.onFailure { Log.w(TAG, "Couldn't open definitions", it) }.getOrNull()
        dbFile = file
        return db
    }

    /**
     * [word]'s meanings, or of the word it's a form of (geese → goose, ran → run, cats → cat), or
     * null. Reads the database, so never on the main thread: Search calls it on its lane.
     */
    fun lookup(context: Context, word: String): Definitions.Found? {
        if (!Prefs.definitions) return null
        synchronized(lock) {
            val d = open(context) ?: return null
            return runCatching { find(d, word) }.onFailure { Log.w(TAG, "Lookup failed", it) }.getOrNull()
        }
    }

    private fun find(d: SQLiteDatabase, word: String): Definitions.Found? {
        val key = Definitions.key(word)
        entries(d, key)?.let { return Definitions.Found(word, it.first().word, it) }
        val listed = d.rawQuery("SELECT key FROM form WHERE form = ?", arrayOf(key)).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
        for (base in listed + Definitions.bases(key)) {
            entries(d, base)?.let { return Definitions.Found(word, it.first().word, it) }
        }
        return null
    }

    /** Every part of speech filed under [key], in the card's order, or null when there's none. */
    private fun entries(d: SQLiteDatabase, key: String): List<Definitions.Entry>? {
        class Row(val word: String, val pos: Definitions.Pos, val ipa: String?, val synsets: List<Long>)
        val rows = d.rawQuery("SELECT word, pos, ipa, senses FROM word WHERE key = ?", arrayOf(key)).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val pos = Definitions.Pos.of(c.getString(1)) ?: continue
                    add(Row(c.getString(0), pos, c.getString(2), c.getString(3).split(',').mapNotNull { it.toLongOrNull() }))
                }
            }
        }
        if (rows.isEmpty()) return null
        val ids = rows.flatMap { it.synsets }.distinct()
        val senses = HashMap<Long, Definitions.Sense>(ids.size)
        // SQLite allows 999 parameters; a word has a few dozen senses at most.
        ids.chunked(500).forEach { chunk ->
            d.rawQuery("SELECT id, definition, example FROM synset WHERE id IN (${chunk.joinToString(",") { "?" }})",
                chunk.map { it.toString() }.toTypedArray()).use { c ->
                while (c.moveToNext()) senses[c.getLong(0)] = Definitions.Sense(c.getString(1), c.getString(2))
            }
        }
        // The same spelling as a noun and a verb are one row each; "a" and "s" adjectives were merged by the build.
        val merged = rows.groupBy { it.pos }.map { (pos, same) ->
            Definitions.Entry(same.first().word, pos, same.firstNotNullOfOrNull { it.ipa },
                same.flatMap { it.synsets }.distinct().mapNotNull { senses[it] })
        }.filter { it.senses.isNotEmpty() }
        return Definitions.order(merged).ifEmpty { null }
    }
}

/** Gets the dictionary in the background: after a failed download, or a new version on Wi-Fi. */
class DictionaryJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        if (!Prefs.definitions) return false
        Dictionary.download(this) { ok -> jobFinished(params, !ok && Prefs.definitions) }
        return true
    }

    // True: cut short by losing Wi-Fi or the network, it tries again when the constraints hold.
    override fun onStopJob(params: JobParameters): Boolean {
        Dictionary.stop()
        return Prefs.definitions
    }
}
