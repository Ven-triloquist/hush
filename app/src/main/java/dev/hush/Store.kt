package dev.hush

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf
import org.json.JSONArray
import org.json.JSONObject

/** Rules (one JSON array) and settings, in SharedPreferences. */
object Store {
    private const val KEY_RULES = "rules"
    private const val KEY_SOUND = "sound"
    private const val KEY_RESTORE = "restore"
    private lateinit var prefs: SharedPreferences
    private lateinit var app: Context

    /** Bumped on every change, so Compose screens that read settings or rules redraw. */
    val version = mutableIntStateOf(0)

    @Volatile
    private var cache: List<Rule>? = null

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        cache = null
        version.intValue++
        when (key) {
            KEY_RULES -> HushListener.instance?.onRulesChanged()
            KEY_SOUND -> HushListener.instance?.applyHints()
            // History off: the texts kept for after a restart go too.
            KEY_RESTORE, "history" -> if (restoreWanted()) HushListener.instance?.saveShowing() else Restore.clear(app)
        }
    }

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        app = ctx.applicationContext
        prefs = app.getSharedPreferences("hush", Context.MODE_PRIVATE)
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    // ---- settings ----

    /** "auto" (only while a rule needs it), "always" or "off". */
    var soundControl: String
        get() { version.intValue; return prefs.getString(KEY_SOUND, "auto") ?: "auto" }
        set(v) = prefs.edit().putString(KEY_SOUND, v).apply()

    /** Lowest notification importance that rules look at: 0 all, 3 normal and up, 4 important only. */
    var minImportance: Int
        get() { version.intValue; return prefs.getInt("minImportance", 0) }
        set(v) = prefs.edit().putInt("minImportance", v).apply()

    /** "all", "matched" or "off". */
    var historyMode: String
        get() { version.intValue; return prefs.getString("history", "all") ?: "all" }
        set(v) = prefs.edit().putString("history", v).apply()

    var speakScreenOn: Boolean
        get() { version.intValue; return prefs.getBoolean("speakScreenOn", true) }
        set(v) = prefs.edit().putBoolean("speakScreenOn", v).apply()

    /** Rule suggestions on the Rules page (and counting what they need). Off clears the counts. */
    var suggestions: Boolean
        get() { version.intValue; return prefs.getBoolean("suggestions", true) }
        set(v) = prefs.edit().putBoolean("suggestions", v).apply()

    /** Put notifications back after the phone restarts. */
    var restore: Boolean
        get() { version.intValue; return prefs.getBoolean(KEY_RESTORE, true) }
        set(v) = prefs.edit().putBoolean(KEY_RESTORE, v).apply()

    /** Restoring needs saved texts, so not while History is off. */
    fun restoreWanted(): Boolean = restore && historyMode != "off"

    fun soundControlWanted(): Boolean = when (soundControl) {
        "always" -> true
        "off" -> false
        else -> rules().any { it.enabled && it.needsSoundControl() }
    }

    // ---- rules ----

    @Synchronized
    fun rules(): List<Rule> {
        version.intValue
        cache?.let { return it }
        val raw = prefs.getString(KEY_RULES, null)
        val list = if (raw == null) emptyList() else runCatching { JSONArray(raw).objects().map { Rule.from(it) } }.getOrDefault(emptyList())
        cache = list
        return list
    }

    fun rule(id: String): Rule? = rules().firstOrNull { it.id == id }

    @Synchronized
    fun save(r: Rule) {
        val list = rules().toMutableList()
        val i = list.indexOfFirst { it.id == r.id }
        if (i >= 0) list[i] = r else list.add(r)
        write(list)
    }

    @Synchronized
    fun update(id: String, change: (Rule) -> Rule) {
        val list = rules().toMutableList()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        list[i] = change(list[i])
        write(list)
    }

    @Synchronized
    fun delete(id: String) = write(rules().filter { it.id != id })

    @Synchronized
    fun deleteAll() = write(emptyList())

    /** Moves a rule up (-1) or down (+1). Rules higher in the list win when two clash. */
    @Synchronized
    fun move(id: String, delta: Int) {
        val list = rules().toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j < 0 || j >= list.size) return
        val r = list.removeAt(i)
        list.add(j, r)
        write(list)
    }

    @Synchronized
    fun duplicate(id: String, copyName: String) {
        val list = rules().toMutableList()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        val src = list[i]
        list.add(i + 1, src.copy(id = java.util.UUID.randomUUID().toString(), name = copyName))
        write(list)
    }

    private fun write(list: List<Rule>) {
        cache = list
        prefs.edit().putString(KEY_RULES, JSONArray(list.map { it.toJson() }).toString()).apply()
    }

    // ---- backup ----

    fun exportJson(): String = JSONObject()
        .put("app", "hush")
        .put("format", 1)
        .put("rules", JSONArray(rules().map { it.toJson() }))
        .toString(2)

    /** Adds the rules from a backup; a rule with the same id is replaced. Returns how many were read. */
    @Synchronized
    fun importJson(text: String): Int {
        val o = JSONObject(text)
        val incoming = o.getJSONArray("rules").objects().map { Rule.from(it) }
        val list = rules().toMutableList()
        for (r in incoming) {
            val i = list.indexOfFirst { it.id == r.id }
            if (i >= 0) list[i] = r else list.add(r)
        }
        write(list)
        return incoming.size
    }
}
