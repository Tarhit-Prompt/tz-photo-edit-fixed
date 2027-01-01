package com.tzerone.tzphotoedit.model

import android.content.Context
import org.json.JSONArray
import java.io.File

/**
 * Lightweight persistent store of recently used texture file paths.
 * Keeps up to [MAX_ITEMS] entries, drops missing local files on read,
 * and avoids duplicate entries by moving re-used paths to the front.
 */
object TextureHistoryStore {
    private const val PREFS_NAME = "tz_texture_history"
    private const val KEY_PATHS = "recent_paths"
    private const val MAX_ITEMS = 5

    fun record(context: Context, path: String?) {
        val cleaned = path?.trim().orEmpty()
        if (cleaned.isEmpty()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = loadRaw(prefs).toMutableList()
        current.removeAll { it == cleaned }
        current.add(0, cleaned)
        while (current.size > MAX_ITEMS) {
            current.removeAt(current.lastIndex)
        }
        val arr = JSONArray()
        for (p in current) arr.put(p)
        prefs.edit().putString(KEY_PATHS, arr.toString()).apply()
    }

    fun load(context: Context): List<String> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = loadRaw(prefs)
        val valid = ArrayList<String>(raw.size)
        var pruned = false
        for (p in raw) {
            val f = File(p.removePrefix("file://"))
            if (p.startsWith("content://") || (f.exists() && f.isFile && f.length() > 0L)) {
                valid.add(p)
            } else {
                pruned = true
            }
        }
        while (valid.size > MAX_ITEMS) {
            valid.removeAt(valid.lastIndex)
            pruned = true
        }
        if (pruned) {
            val arr = JSONArray()
            for (p in valid) arr.put(p)
            prefs.edit().putString(KEY_PATHS, arr.toString()).apply()
        }
        return valid
    }

    fun remove(context: Context, path: String?) {
        val cleaned = path?.trim().orEmpty()
        if (cleaned.isEmpty()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = loadRaw(prefs).toMutableList()
        if (current.removeAll { it == cleaned }) {
            val arr = JSONArray()
            for (p in current) arr.put(p)
            prefs.edit().putString(KEY_PATHS, arr.toString()).apply()
        }
    }

    private fun loadRaw(prefs: android.content.SharedPreferences): List<String> {
        val json = prefs.getString(KEY_PATHS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            val list = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val s = arr.optString(i).trim()
                if (s.isNotEmpty()) list.add(s)
            }
            list
        }.getOrDefault(emptyList())
    }
}
