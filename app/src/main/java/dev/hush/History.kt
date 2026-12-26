package dev.hush

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.mutableIntStateOf
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

private val io = Executors.newSingleThreadExecutor()
private val main = Handler(Looper.getMainLooper())

/** Every notification Hush saw (as the History setting allows), kept 14 days, on the phone only. */
object History {
    data class Entry(
        val id: Long = 0,
        val time: Long,
        val pkg: String,
        val app: String,
        val title: String,
        val body: String,
        /** Ids of the rules that matched. */
        val rules: List<String>,
        /** What Hush did, as codes like "MUTE" or "BATCH:1733900000000", comma separated. */
        val outcome: String,
        /** Everything readable in it, so a rule can be tested on it later. Empty for entries from before 0.7.0. */
        val raw: String = "",
        /** The phone at that moment: "screen on,in call,do not disturb,ringer,importance". Empty: not saved. */
        val state: String = "",
        /** Which chat it's from, as a number. Empty: not a chat, or from before 0.8.1. */
        val chat: String = "",
    ) {
        /** Entries with the same one belong together; null when nothing says so. */
        fun thread(): String? = chat.ifEmpty { title }.ifBlank { null }

        private fun numbers(): List<Int>? = state.split(',').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 5 }
        fun env(): Env? = numbers()?.let { Env(time, it[0] == 1, it[1] == 1, it[2] == 1, it[3]) }
        fun importance(): Int? = numbers()?.get(4)

        /** A second entry for a notification that was already saved when it arrived. */
        fun isFollowUp(): Boolean = outcome.substringBefore(',').substringBefore(':') in setOf("NOW", "AGED", "DELIVERED")
    }

    /** counted: every notification once. handled: how many of those a rule did something with. */
    data class Tally(val counted: List<Entry>, val handled: Int)

    /**
     * The numbers on Rules and History. A follow-up (run later, or back from a batch) isn't a new
     * notification: it only marks the one that arrived as handled. When that one isn't in the list
     * (another day, or not saved), the follow-up stands for it.
     */
    fun tally(list: List<Entry>): Tally {
        fun key(e: Entry) = listOf(e.pkg, e.title, e.body)
        val (later, arrived) = list.partition { it.isFollowUp() }
        val byKey = arrived.groupBy { key(it) }
        val alone = LinkedHashMap<List<String>, Entry>()
        val handled = arrived.filter { it.rules.isNotEmpty() }.map { it.id }.toHashSet()
        for (f in later) {
            val first = byKey[key(f)]?.filter { it.time <= f.time }?.maxByOrNull { it.time } ?: alone.getOrPut(key(f)) { f }
            if (f.rules.isNotEmpty()) handled += first.id
        }
        return Tally(arrived + alone.values, handled.size)
    }

    /** Puts entries that follow each other and come from one chat (or have one title) together. */
    fun folds(list: List<Entry>): List<List<Entry>> {
        val out = ArrayList<ArrayList<Entry>>()
        for (e in list) {
            val prev = out.lastOrNull()?.last()
            if (prev != null && prev.pkg == e.pkg && e.thread() != null && prev.thread() == e.thread()) out.last() += e
            else out += arrayListOf(e)
        }
        return out
    }

    private const val KEEP_MS = 14L * 24 * 3_600_000
    val version = mutableIntStateOf(0)
    private var helper: Helper? = null
    private var added = 0

    /** What the usage table counts per app: a new notification, one you tapped, one you swiped away. */
    const val POSTED = 0
    const val OPENED = 1
    const val SWIPED = 2

    private class Helper(ctx: Context) : SQLiteOpenHelper(ctx, "history.db", null, 4) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE n (id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER, pkg TEXT, app TEXT, title TEXT, body TEXT, rules TEXT, outcome TEXT, raw TEXT, state TEXT, chat TEXT)")
            db.execSQL("CREATE INDEX n_time ON n(time)")
            createUsage(db)
        }

        /** Version 2 adds the usage table, version 3 what rule tests need, version 4 the chat. The history stays. */
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) createUsage(db)
            if (oldVersion < 3) {
                db.execSQL("ALTER TABLE n ADD COLUMN raw TEXT")
                db.execSQL("ALTER TABLE n ADD COLUMN state TEXT")
            }
            if (oldVersion < 4) db.execSQL("ALTER TABLE n ADD COLUMN chat TEXT")
        }

        private fun createUsage(db: SQLiteDatabase) {
            // Only app, time and kind: no titles or text. Used for rule suggestions.
            db.execSQL("CREATE TABLE IF NOT EXISTS u (time INTEGER, pkg TEXT, kind INTEGER)")
            db.execSQL("CREATE INDEX IF NOT EXISTS u_time ON u(time)")
        }
    }

    private fun db(ctx: Context): SQLiteDatabase {
        val h = helper ?: Helper(ctx.applicationContext).also { helper = it }
        return h.writableDatabase
    }

    fun add(ctx: Context, e: Entry) {
        io.execute {
            runCatching {
                val db = db(ctx)
                db.insert("n", null, ContentValues().apply {
                    put("time", e.time); put("pkg", e.pkg); put("app", e.app)
                    put("title", e.title.take(300)); put("body", e.body.take(1000))
                    put("rules", e.rules.joinToString(",")); put("outcome", e.outcome)
                    put("raw", e.raw.take(2000)); put("state", e.state); put("chat", e.chat)
                })
                if (added++ % 200 == 0) prune(db)
            }
            main.post { version.intValue++ }
        }
    }

    private fun prune(db: SQLiteDatabase) {
        val old = arrayOf((System.currentTimeMillis() - KEEP_MS).toString())
        db.delete("n", "time < ?", old)
        db.delete("u", "time < ?", old)
    }

    /** Deletes what's older than 14 days, also while nothing new is being saved. */
    fun prune(ctx: Context) {
        io.execute { runCatching { prune(db(ctx)) } }
    }

    /** Entries since a time, newest first. Call off the main thread. */
    fun since(ctx: Context, from: Long, limit: Int = 3000): List<Entry> = between(ctx, from, Long.MAX_VALUE, limit)

    /** Entries from one time up to (not including) another, newest first. Call off the main thread. */
    fun between(ctx: Context, from: Long, to: Long, limit: Int = 3000): List<Entry> = runCatching {
        db(ctx).rawQuery(
            "SELECT id, time, pkg, app, title, body, rules, outcome, raw, state, chat FROM n WHERE time >= ? AND time < ? ORDER BY time DESC LIMIT $limit",
            arrayOf(from.toString(), to.toString()),
        ).use { c ->
            val out = ArrayList<Entry>(c.count)
            while (c.moveToNext()) {
                out += Entry(
                    id = c.getLong(0), time = c.getLong(1), pkg = c.getString(2).orEmpty(), app = c.getString(3).orEmpty(),
                    title = c.getString(4).orEmpty(), body = c.getString(5).orEmpty(),
                    rules = c.getString(6).orEmpty().split(',').filter { it.isNotEmpty() },
                    outcome = c.getString(7).orEmpty(), raw = c.getString(8).orEmpty(), state = c.getString(9).orEmpty(), chat = c.getString(10).orEmpty(),
                )
            }
            out
        }
    }.getOrDefault(emptyList())

    /** All 14 days, newest first, for searching and rule tests. Call off the main thread. */
    fun everything(ctx: Context): List<Entry> = since(ctx, System.currentTimeMillis() - KEEP_MS, 10_000)

    /** Package names that ever showed up in the history (for the app picker). */
    fun packages(ctx: Context): List<String> = runCatching {
        db(ctx).rawQuery("SELECT DISTINCT pkg FROM n", null).use { c ->
            val out = ArrayList<String>()
            while (c.moveToNext()) c.getString(0)?.let { out += it }
            out
        }
    }.getOrDefault(emptyList())

    /** Counts one notification event for rule suggestions (posted, opened or swiped). */
    fun count(ctx: Context, pkg: String, kind: Int) {
        val now = System.currentTimeMillis()
        io.execute {
            runCatching {
                val db = db(ctx)
                db.insert("u", null, ContentValues().apply { put("time", now); put("pkg", pkg); put("kind", kind) })
                if (added++ % 200 == 0) prune(db)
            }
        }
    }

    /** Per app since a time: [posted, opened, swiped]. Call off the main thread. */
    fun usage(ctx: Context, from: Long): Map<String, IntArray> = runCatching {
        db(ctx).rawQuery("SELECT pkg, kind, COUNT(*) FROM u WHERE time >= ? GROUP BY pkg, kind", arrayOf(from.toString())).use { c ->
            val out = HashMap<String, IntArray>()
            while (c.moveToNext()) {
                val k = c.getInt(1)
                if (k in 0..2) out.getOrPut(c.getString(0).orEmpty()) { IntArray(3) }[k] = c.getInt(2)
            }
            out
        }
    }.getOrDefault(emptyMap())

    /** When counting started (the oldest event kept), or null. Call off the main thread. */
    fun usageStart(ctx: Context): Long? = runCatching {
        db(ctx).rawQuery("SELECT MIN(time) FROM u", null).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
    }.getOrNull()

    fun clearUsage(ctx: Context) {
        io.execute { runCatching { db(ctx).delete("u", null, null) } }
    }

    fun clear(ctx: Context) {
        io.execute {
            runCatching { db(ctx).delete("n", null, null) }
            main.post { version.intValue++ }
        }
    }
}

/** A plain-text log of what Hush decided, so problems can be traced. Saved to Downloads on request. */
object HushLog {
    private const val MAX = 3000
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
    private var file: File? = null
    val version = mutableIntStateOf(0)

    fun init(ctx: Context) {
        if (file != null) return
        val f = File(ctx.filesDir, "log.txt")
        file = f
        runCatching { if (f.exists()) synchronized(this) { f.readLines().takeLast(MAX).forEach { lines.addLast(it) } } }
    }

    fun add(msg: String) {
        val line = synchronized(this) {
            val l = fmt.format(Date()) + "  " + msg
            lines.addLast(l)
            while (lines.size > MAX) lines.removeFirst()
            l
        }
        val f = file
        io.execute {
            runCatching {
                if (f != null) {
                    if (f.length() > 600_000) f.writeText(text() + "\n") else f.appendText(line + "\n")
                }
            }
        }
        main.post { version.intValue++ }
    }

    fun text(): String = synchronized(this) { lines.joinToString("\n") }

    fun clear() {
        synchronized(this) { lines.clear() }
        val f = file
        io.execute { runCatching { f?.writeText("") } }
        main.post { version.intValue++ }
    }

    /** Writes the log to Downloads/hush-log-<time>.txt. Returns the file name, or null. */
    fun saveToDownloads(ctx: Context): String? {
        return try {
            val name = "hush-log-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(text().toByteArray()) }
            name
        } catch (e: Exception) {
            null
        }
    }
}
