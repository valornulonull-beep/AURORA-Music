package com.aurora.music

import android.content.Context
import org.json.JSONObject

/** Tempo real de reprodução por arquivo, persistido entre sessões. */
object PlaybackStats {
    private const val PREFS = "aurora_playback_stats"
    private const val KEY = "track_ms"
    private const val HISTORY_KEY = "recent_paths"
    private val lock = Any()

    fun add(context: Context, path: String, elapsedMs: Long) = synchronized(lock) {
        if (path.isBlank() || elapsedMs <= 0L) return@synchronized
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val values = try { JSONObject(prefs.getString(KEY, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        values.put(path, values.optLong(path, 0L) + elapsedMs.coerceAtMost(15_000L))
        prefs.edit().putString(KEY, values.toString()).apply()
    }

    fun trackMs(context: Context, path: String): Long = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val values = try { JSONObject(prefs.getString(KEY, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        values.optLong(path, 0L).coerceAtLeast(0L)
    }

    fun recordHistory(context: Context, path: String) = synchronized(lock) {
        if (path.isBlank()) return@synchronized
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val paths = try {
            org.json.JSONArray(prefs.getString(HISTORY_KEY, "[]") ?: "[]").let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }
        } catch (_: Exception) { emptyList() }
        val updated = (listOf(path) + paths.filterNot { it == path }).take(100)
        prefs.edit().putString(HISTORY_KEY, org.json.JSONArray(updated).toString()).apply()
    }

    fun recentPaths(context: Context): List<String> = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        try {
            val arr = org.json.JSONArray(prefs.getString(HISTORY_KEY, "[]") ?: "[]")
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { path -> path.isNotBlank() && java.io.File(path).isFile } }
        } catch (_: Exception) { emptyList() }
    }

    fun totalMs(context: Context, paths: List<String>): Long = synchronized(lock) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val values = try { JSONObject(prefs.getString(KEY, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        paths.distinct().sumOf { values.optLong(it, 0L).coerceAtLeast(0L) }
    }

    fun formatDuration(ms: Long): String {
        val totalMinutes = ms.coerceAtLeast(0L) / 60_000L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return if (hours > 0) "${hours}h ${minutes}min" else "${minutes}min"
    }
}
