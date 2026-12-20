package com.aurora.music

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.content.Intent
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Metadados de apresentação editáveis; a ponte de tags tenta gravar os campos ID3 em MP3. */
object TrackMetadataStore {
    private const val PREFS = "aurora_track_metadata"
    private const val KEY = "overrides"
    private val lock = Any()

    data class Override(val title: String, val artist: String, val album: String, val genre: String)

    fun get(context: Context, path: String): Override? = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val root = try { JSONObject(prefs.getString(KEY, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        val item = root.optJSONObject(key(path)) ?: return@synchronized null
        Override(
            item.optString("title"), item.optString("artist"),
            item.optString("album"), item.optString("genre")
        )
    }

    fun save(context: Context, path: String, value: Override) = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val root = try { JSONObject(prefs.getString(KEY, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        root.put(key(path), JSONObject()
            .put("title", value.title.trim())
            .put("artist", value.artist.trim())
            .put("album", value.album.trim())
            .put("genre", value.genre.trim()))
        prefs.edit().putString(KEY, root.toString()).apply()
    }

    fun remove(context: Context, path: String) = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val root = try { JSONObject(prefs.getString(KEY, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        root.remove(key(path))
        prefs.edit().putString(KEY, root.toString()).apply()
    }

    private fun key(path: String): String = sha256(path.toByteArray()).take(32)
}

data class LyricLine(val timeMs: Long, val text: String)

/** Letras locais LRC/ TXT; não consulta nem redistribui letras protegidas por terceiros. */
object LyricsStore {
    private fun file(context: Context, trackPath: String): File {
        val dir = File(context.filesDir, "lyrics").apply { mkdirs() }
        val digest = MessageDigest.getInstance("SHA-256").digest(trackPath.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(dir, "$digest.lrc")
    }

    fun import(context: Context, trackPath: String, uri: Uri): Boolean {
        return try {
            val target = file(context, trackPath)
            val input = context.contentResolver.openInputStream(uri) ?: return false
            input.use { source -> FileOutputStream(target).use { output -> source.copyTo(output) } }
            target.length() > 0L
        } catch (_: Exception) { false }
    }

    fun lines(context: Context, trackPath: String): List<LyricLine> =
        content(context, trackPath)?.let(::linesFromText).orEmpty()

    fun linesFromText(content: String): List<LyricLine> {
        val stamp = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]" )
        return try {
            content.lineSequence().flatMap { line ->
                val matches = stamp.findAll(line).toList()
                val lyric = stamp.replace(line, "").trim()
                matches.map { m ->
                    val min = m.groupValues[1].toLongOrNull() ?: 0L
                    val sec = m.groupValues[2].toLongOrNull() ?: 0L
                    val rawFraction = m.groupValues[3]
                    val fraction = when (rawFraction.length) {
                        1 -> (rawFraction.toLongOrNull() ?: 0L) * 100L
                        2 -> (rawFraction.toLongOrNull() ?: 0L) * 10L
                        else -> rawFraction.toLongOrNull() ?: 0L
                    }
                    LyricLine((min * 60L + sec) * 1000L + fraction, lyric)
                }
            }.sortedBy { it.timeMs }.toList()
        } catch (_: Exception) { emptyList() }
    }

    fun content(context: Context, trackPath: String): String? = try {
        file(context, trackPath).takeIf { it.isFile && it.length() > 0L }?.readText(Charsets.UTF_8)
    } catch (_: Exception) { null }

    fun currentLine(context: Context, trackPath: String, positionMs: Long): String? =
        lines(context, trackPath).lastOrNull { it.timeMs <= positionMs }?.text
}

data class DuplicateGroup(val hash: String, val files: List<File>)

object LibraryMaintenance {
    /** SHA-256 exato: arquivos apenas com nomes iguais não são tratados como duplicados. */
    fun duplicateGroups(context: Context): List<DuplicateGroup> {
        val byHash = linkedMapOf<String, MutableList<File>>()
        Library.audioFiles(context).forEach { file ->
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                FileInputStream(file).use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                byHash.getOrPut(hash) { mutableListOf() }.add(file)
            } catch (_: Exception) { }
        }
        return byHash.filterValues { it.size > 1 }
            .map { DuplicateGroup(it.key, it.value.sortedByDescending(File::lastModified)) }
    }

    /** Mantém a cópia mais recente de cada grupo; remove referências persistidas das cópias apagadas. */
    fun removeDuplicateCopies(
        context: Context,
        groups: List<DuplicateGroup>,
        preservePaths: Set<String> = emptySet()
    ): Int {
        var removed = 0
        groups.forEach { group ->
            // Mantém a faixa atualmente em reprodução, caso ela faça parte do grupo.
            val keep = group.files.firstOrNull { it.absolutePath in preservePaths }
                ?: group.files.firstOrNull()
            group.files.filter { it != keep }.forEach { file ->
                if (file.delete()) {
                    Playlists.removePathEverywhere(context, file.absolutePath)
                    Library.removeFavorite(context, file.absolutePath)
                    TrackMetadataStore.remove(context, file.absolutePath)
                    removed++
                }
            }
        }
        return removed
    }
}

object PlaylistSharing {
    /** Gera um ZIP com os áudios locais e uma playlist M3U relativa, pronto para compartilhar. */
    fun createZip(context: Context, playlist: Playlist, tracks: List<Track>): File {
        val dir = File(context.cacheDir, "shared_playlists").apply { mkdirs() }
        val safeName = playlist.name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(60).ifBlank { "AURORA_Playlist" }
        val output = File(dir, "$safeName-${System.currentTimeMillis()}.zip")
        val byPath = tracks.associateBy { it.path }
        ZipOutputStream(FileOutputStream(output)).use { zip ->
            val used = mutableSetOf<String>()
            val m3u = StringBuilder("#EXTM3U\n")
            playlist.trackPaths.forEachIndexed { index, path ->
                val track = byPath[path] ?: return@forEachIndexed
                val source = File(path)
                if (!source.isFile || !source.canRead()) return@forEachIndexed
                var entryName = "audio/${source.name}"
                var suffix = 2
                while (!used.add(entryName)) {
                    entryName = "audio/${source.nameWithoutExtension}_$suffix.${source.extension}"
                    suffix++
                }
                zip.putNextEntry(ZipEntry(entryName))
                source.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
                m3u.append("#EXTINF:${(track.durationMs / 1000L).coerceAtLeast(-1)},${track.artist} - ${track.title}\n")
                m3u.append(entryName).append('\n')
            }
            zip.putNextEntry(ZipEntry("playlist.m3u"))
            zip.write(m3u.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            playlist.coverPath?.let { cover ->
                val f = File(cover)
                if (f.isFile) {
                    zip.putNextEntry(ZipEntry("cover.${f.extension.ifBlank { "jpg" }}"))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
        return output
    }
}

object FolderExport {
    /** Copia músicas e exporta playlists M3U para a pasta escolhida pelo usuário. */
    fun export(context: Context, treeUri: Uri): Pair<Int, Int> {
        val files = Library.audioFiles(context)
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return 0 to files.size
        if (!root.canWrite()) return 0 to files.size
        var copied = 0
        var failed = 0
        val sourceRoot = Library.dir(context).canonicalFile
        val copiedRelativePaths = mutableMapOf<String, String>()

        files.forEach { file ->
            try {
                val relative = file.canonicalFile.relativeTo(sourceRoot).invariantSeparatorsPath
                val relativeParent = file.canonicalFile.parentFile?.relativeTo(sourceRoot)?.path.orEmpty()
                var destination = root
                if (relativeParent.isNotBlank() && relativeParent != ".") {
                    relativeParent.split(File.separatorChar).filter { it.isNotBlank() }.forEach { segment ->
                        destination = destination.findFile(segment)?.takeIf { it.isDirectory }
                            ?: destination.createDirectory(segment)
                            ?: throw IllegalStateException("Não foi possível criar a pasta $segment")
                    }
                }
                val mime = when (file.extension.lowercase()) {
                    "mp3" -> "audio/mpeg"
                    "m4a", "aac" -> "audio/mp4"
                    "flac" -> "audio/flac"
                    "ogg", "opus" -> "audio/ogg"
                    "wav" -> "audio/wav"
                    else -> "audio/*"
                }
                val target = destination.findFile(file.name) ?: destination.createFile(mime, file.name)
                if (target == null) failed++ else {
                    val output = context.contentResolver.openOutputStream(target.uri, "wt")
                    if (output == null) failed++ else {
                        output.use { out -> file.inputStream().use { input -> input.copyTo(out) } }
                        copied++
                        copiedRelativePaths[file.absolutePath] = relative
                    }
                }
            } catch (_: Exception) { failed++ }
        }

        // Exporta playlists manuais e inteligentes como listas M3U que apontam para
        // os arquivos já copiados, sem duplicar o áudio dentro da pasta Playlists.
        try {
            val playlistFolder = root.findFile("Playlists")?.takeIf { it.isDirectory }
                ?: root.createDirectory("Playlists")
                ?: throw IllegalStateException("Não foi possível criar a pasta Playlists")
            val tracks = files.map { Library.readTrack(context, it) }
            val byPath = tracks.associateBy { it.path }
            Playlists.load(context).forEach { playlist ->
                try {
                    val playlistPaths = Playlists.resolvedPaths(context, playlist, tracks)
                    val name = playlist.name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(70).ifBlank { "Playlist" }
                    val uniqueName = "$name-${playlist.id.take(8)}.m3u"
                    val target = playlistFolder.findFile(uniqueName)
                        ?: playlistFolder.createFile("audio/x-mpegurl", uniqueName)
                        ?: throw IllegalStateException("Não foi possível criar $uniqueName")
                    val m3u = StringBuilder("#EXTM3U\n#PLAYLIST:${playlist.name}\n")
                    playlistPaths.forEach pathLoop@{ path ->
                        val track = byPath[path] ?: return@pathLoop
                        val relative = copiedRelativePaths[path] ?: return@pathLoop
                        m3u.append("#EXTINF:").append((track.durationMs / 1000L).coerceAtLeast(-1))
                            .append(',').append(track.artist).append(" - ").append(track.title).append('\n')
                        m3u.append("../").append(relative).append('\n')
                    }
                    context.contentResolver.openOutputStream(target.uri, "wt")?.use { it.write(m3u.toString().toByteArray(Charsets.UTF_8)) }
                        ?: throw IllegalStateException("Não foi possível gravar $uniqueName")

                    playlist.coverPath?.let { cover ->
                        val source = File(cover)
                        if (source.isFile) {
                            val coverFolder = playlistFolder.findFile("Covers")?.takeIf { it.isDirectory }
                                ?: playlistFolder.createDirectory("Covers")
                            val extension = source.extension.ifBlank { "jpg" }
                            val coverName = "${playlist.id.take(8)}.$extension"
                            val mime = when (extension.lowercase()) { "png" -> "image/png"; "webp" -> "image/webp"; else -> "image/jpeg" }
                            val coverFile = coverFolder?.findFile(coverName)
                                ?: coverFolder?.createFile(mime, coverName)
                            if (coverFile != null) context.contentResolver.openOutputStream(coverFile.uri, "wt")?.use { out ->
                                source.inputStream().use { input -> input.copyTo(out) }
                            }
                        }
                    }
                } catch (_: Exception) { failed++ }
            }
        } catch (_: Exception) { failed++ }
        return copied to failed
    }

    fun openFolder(context: Context, treeUri: Uri): Boolean = try {
        val documentId = DocumentsContract.getTreeDocumentId(treeUri)
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(documentUri, "vnd.android.document/directory")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        context.startActivity(intent)
        true
    } catch (_: Exception) { false }
}

private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
    .joinToString("") { "%02x".format(it) }
