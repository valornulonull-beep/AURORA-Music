package com.aurora.music

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Uma playlist guarda só os caminhos dos arquivos. A mesma música pode estar em várias playlists. */
data class Playlist(
    val id: String,
    val name: String,
    val trackPaths: List<String>,
    val coverPath: String? = null,
    val smartRule: String? = null,
    val smartQuery: String? = null
)

object Playlists {
    private val lock = Any()
    private fun store(ctx: Context) = File(ctx.filesDir, "playlists.json")

    fun load(ctx: Context): List<Playlist> = synchronized(lock) { read(ctx) }

    private fun read(ctx: Context): List<Playlist> {
        val f = store(ctx)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val t = o.getJSONArray("tracks")
                Playlist(
                    o.getString("id"), o.getString("name"), (0 until t.length()).map { t.getString(it) },
                    o.optString("coverPath").takeIf { it.isNotBlank() },
                    o.optString("smartRule").takeIf { it.isNotBlank() },
                    o.optString("smartQuery").takeIf { it.isNotBlank() }
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun write(ctx: Context, list: List<Playlist>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(JSONObject().put("id", p.id).put("name", p.name).put("tracks", JSONArray(p.trackPaths))
                .put("coverPath", p.coverPath).put("smartRule", p.smartRule).put("smartQuery", p.smartQuery))
        }
        val tmp = File(ctx.filesDir, "playlists.json.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(store(ctx))) {
            store(ctx).writeText(arr.toString())
            tmp.delete()
        }
    }

    private fun mutate(ctx: Context, block: (MutableList<Playlist>) -> Unit) = synchronized(lock) {
        val list = read(ctx).toMutableList()
        block(list)
        write(ctx, list)
    }

    fun create(ctx: Context, name: String): Playlist {
        val p = Playlist(UUID.randomUUID().toString(), name.trim().ifBlank { "Nova playlist" }, emptyList())
        mutate(ctx) { it.add(p) }
        return p
    }

    fun rename(ctx: Context, id: String, name: String) = mutate(ctx) { l ->
        val i = l.indexOfFirst { it.id == id }
        if (i >= 0 && name.isNotBlank()) l[i] = l[i].copy(name = name.trim())
    }

    fun delete(ctx: Context, id: String) = mutate(ctx) { l -> l.removeAll { it.id == id } }

    fun setCover(ctx: Context, id: String, path: String?) = mutate(ctx) { l ->
        val i = l.indexOfFirst { it.id == id }
        if (i >= 0) l[i] = l[i].copy(coverPath = path)
    }

    fun createSmart(ctx: Context, name: String, rule: String, query: String = ""): Playlist {
        val p = Playlist(UUID.randomUUID().toString(), name.trim().ifBlank { "Playlist automática" }, emptyList(), smartRule = rule, smartQuery = query.trim())
        mutate(ctx) { it.add(p) }
        return p
    }

    fun resolvedPaths(ctx: Context, playlist: Playlist, tracks: List<Track>): List<String> {
        val rule = playlist.smartRule ?: return playlist.trackPaths.filter { path -> tracks.any { it.path == path } }
        return when (rule) {
            "favorites" -> tracks.filter { Library.isFavorite(ctx, it.path) }.map { it.path }
            "recent" -> tracks.sortedByDescending { File(it.path).lastModified() }.take(100).map { it.path }
            "most_played" -> tracks.sortedByDescending { PlaybackStats.trackMs(ctx, it.path) }.take(100).map { it.path }
            "artist" -> tracks.filter { it.artist.equals(playlist.smartQuery, true) }.map { it.path }
            "genre" -> tracks.filter { it.genre.equals(playlist.smartQuery, true) }.map { it.path }
            else -> emptyList()
        }
    }

    fun removePathEverywhere(ctx: Context, path: String) = mutate(ctx) { l ->
        for (i in l.indices) l[i] = l[i].copy(trackPaths = l[i].trackPaths.filterNot { it == path })
    }

    fun addTracks(ctx: Context, id: String, paths: List<String>) = mutate(ctx) { l -> addTo(l, id, paths) }

    fun removeTracks(ctx: Context, id: String, paths: List<String>) = mutate(ctx) { l -> removeFrom(l, id, paths) }

    fun moveTracks(ctx: Context, fromId: String, toId: String, paths: List<String>) = mutate(ctx) { l ->
        addTo(l, toId, paths)
        removeFrom(l, fromId, paths)
    }

    /** Move selected tracks one position up (-1) or down (+1), preserving their order. */
    fun shiftTracks(ctx: Context, id: String, paths: List<String>, direction: Int) = mutate(ctx) { l ->
        if (direction != -1 && direction != 1) return@mutate
        val i = l.indexOfFirst { it.id == id }
        if (i < 0 || l[i].smartRule != null) return@mutate
        val selected = paths.toSet()
        if (selected.isEmpty()) return@mutate
        val ordered = l[i].trackPaths.toMutableList()
        if (direction < 0) {
            for (index in 1 until ordered.size) {
                if (ordered[index] in selected && ordered[index - 1] !in selected) {
                    val current = ordered[index]
                    ordered[index] = ordered[index - 1]
                    ordered[index - 1] = current
                }
            }
        } else {
            for (index in ordered.size - 2 downTo 0) {
                if (ordered[index] in selected && ordered[index + 1] !in selected) {
                    val current = ordered[index]
                    ordered[index] = ordered[index + 1]
                    ordered[index + 1] = current
                }
            }
        }
        l[i] = l[i].copy(trackPaths = ordered)
    }

    /** Remove das playlists os arquivos que não existem mais (apagados). */
    fun prune(ctx: Context) = mutate(ctx) { l ->
        for (i in l.indices) {
            val kept = l[i].trackPaths.filter { File(it).exists() }
            if (kept.size != l[i].trackPaths.size) l[i] = l[i].copy(trackPaths = kept)
        }
    }

    /**
     * Downloads de playlists ficam numa subpasta com o nome da playlist.
     * Cada subpasta com arquivos novos vira (ou completa) uma playlist com o mesmo nome.
     */
    fun importFolderPlaylists(ctx: Context, newFiles: List<File>, root: File) {
        val groups = newFiles.filter { it.parentFile != null && it.parentFile != root }
            .groupBy { it.parentFile!!.name }
        if (groups.isEmpty()) return
        mutate(ctx) { l ->
            for ((name, files) in groups) {
                val positionPattern = Regex("""^(\d{1,5})\s*[-_.]""")
                val hasNumberedTracks = files.any { positionPattern.find(it.name)?.groupValues?.getOrNull(1) != null }
                val orderedFiles = if (hasNumberedTracks) {
                    files.sortedWith(
                        compareBy<File> { positionPattern.find(it.name)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: Int.MAX_VALUE }
                            .thenBy { it.name.lowercase() }
                    )
                } else {
                    files.sortedBy { it.lastModified() }
                }
                val ordered = orderedFiles.map { it.absolutePath }
                var i = l.indexOfFirst { it.name.equals(name, ignoreCase = true) }
                if (i < 0) {
                    l.add(Playlist(UUID.randomUUID().toString(), name, emptyList()))
                    i = l.lastIndex
                }
                val p = l[i]
                val merged = (p.trackPaths + ordered).distinct()
                // For numbered imports (including Spotify), sort the complete playlist,
                // not only the newest batch. This keeps order correct after partial retries.
                val allFromThisFolder = merged.all { File(it).parentFile?.name == name }
                val mergedHasNumbers = merged.any { positionPattern.find(File(it).name) != null }
                val finalPaths = if (hasNumberedTracks && allFromThisFolder && mergedHasNumbers) {
                    merged.sortedWith(
                        compareBy<String> { path ->
                            positionPattern.find(File(path).name)?.groupValues?.getOrNull(1)?.toIntOrNull()
                                ?: Int.MAX_VALUE
                        }.thenBy { File(it).name.lowercase() }
                    )
                } else merged
                l[i] = p.copy(trackPaths = finalPaths)
            }
        }
    }

    private fun addTo(l: MutableList<Playlist>, id: String, paths: List<String>) {
        val i = l.indexOfFirst { it.id == id }
        if (i >= 0 && l[i].smartRule == null) {
            val p = l[i]
            l[i] = p.copy(trackPaths = p.trackPaths + paths.filter { it !in p.trackPaths })
        }
    }

    private fun removeFrom(l: MutableList<Playlist>, id: String, paths: List<String>) {
        val i = l.indexOfFirst { it.id == id }
        if (i >= 0 && l[i].smartRule == null) {
            val drop = paths.toSet()
            l[i] = l[i].copy(trackPaths = l[i].trackPaths.filter { it !in drop })
        }
    }
}
