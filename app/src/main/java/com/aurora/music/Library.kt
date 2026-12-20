package com.aurora.music

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class Track(
    val path: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val album: String = "",
    val genre: String = "",
    val coverPath: String? = null
)

object Library {
    private const val FAVORITES_PREFS = "aurora_favorites"
    private const val FAVORITES_KEY = "paths"

    fun favoritePaths(context: Context): Set<String> = context.getSharedPreferences(FAVORITES_PREFS, Context.MODE_PRIVATE)
        .getStringSet(FAVORITES_KEY, emptySet())?.toSet() ?: emptySet()

    fun isFavorite(context: Context, path: String): Boolean = path in favoritePaths(context)

    fun toggleFavorite(context: Context, path: String): Boolean {
        val prefs = context.getSharedPreferences(FAVORITES_PREFS, Context.MODE_PRIVATE)
        val updated = (prefs.getStringSet(FAVORITES_KEY, emptySet())?.toMutableSet() ?: mutableSetOf())
        val nowFavorite = if (updated.contains(path)) { updated.remove(path); false } else { updated.add(path); true }
        prefs.edit().putStringSet(FAVORITES_KEY, updated).apply()
        return nowFavorite
    }

    /** Remove favoritos órfãos quando o arquivo correspondente deixa de existir na biblioteca. */
    fun pruneFavorites(context: Context, validPaths: Set<String>) {
        val prefs = context.getSharedPreferences(FAVORITES_PREFS, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(FAVORITES_KEY, emptySet())?.toSet() ?: emptySet()
        val kept = current.filterTo(mutableSetOf()) { it in validPaths }
        if (kept != current) prefs.edit().putStringSet(FAVORITES_KEY, kept).apply()
    }

    fun removeFavorite(context: Context, path: String) {
        val prefs = context.getSharedPreferences(FAVORITES_PREFS, Context.MODE_PRIVATE)
        val values = prefs.getStringSet(FAVORITES_KEY, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (values.remove(path)) prefs.edit().putStringSet(FAVORITES_KEY, values).apply()
    }
    private val audioExtensions = setOf("mp3", "m4a", "opus", "ogg", "wav", "flac", "aac")
    private val idSuffix = Regex("""\s*\[[\w-]{6,}]$""")
    private val spotifyFilePrefix = Regex("""^\d{1,4}\s*[-_.]\s*(.+?)\s+-\s+(.+)$""")

    /**
     * Pasta de músicas do app: Android/data/com.aurora.music/files/Music/AURORA.
     * Não exige nenhuma permissão de armazenamento em nenhuma versão do Android
     * e é apagada junto se o app for desinstalado.
     */
    fun dir(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        return File(base, "AURORA").also { it.mkdirs() }
    }

    fun audioFiles(context: Context): List<File> =
        dir(context).walkTopDown()
            .filter { it.isFile && it.extension.lowercase() in audioExtensions }
            .toList()

    suspend fun load(context: Context): List<Track> = withContext(Dispatchers.IO) {
        audioFiles(context)
            .sortedByDescending { it.lastModified() }
            .map { readTrack(context, it) }
    }

    internal fun readTrack(context: Context, file: File): Track {
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var genre: String? = null
        var duration = 0L
        var embeddedPicture: ByteArray? = null
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            embeddedPicture = retriever.embeddedPicture
        } catch (_: Exception) {
        } finally {
            try { retriever.release() } catch (_: Exception) { }
        }
        val fallback = file.nameWithoutExtension.replace(idSuffix, "")
        val spotifyParts = spotifyFilePrefix.matchEntire(fallback)
        val fallbackArtist = spotifyParts?.groupValues?.getOrNull(1)
        val fallbackTitle = spotifyParts?.groupValues?.getOrNull(2)
        val cover = extractCover(context, file, embeddedPicture)
        val override = TrackMetadataStore.get(context, file.absolutePath)
        return Track(
            path = file.absolutePath,
            title = override?.title?.takeIf { it.isNotBlank() } ?: title?.takeIf { it.isNotBlank() } ?: fallbackTitle?.takeIf { it.isNotBlank() } ?: fallback,
            artist = override?.artist?.takeIf { it.isNotBlank() } ?: artist?.takeIf { it.isNotBlank() } ?: fallbackArtist?.takeIf { it.isNotBlank() } ?: "Artista desconhecido",
            durationMs = duration,
            album = override?.album?.takeIf { it.isNotBlank() } ?: album?.takeIf { it.isNotBlank() }.orEmpty(),
            genre = override?.genre?.takeIf { it.isNotBlank() } ?: genre?.takeIf { it.isNotBlank() }.orEmpty(),
            coverPath = cover
        )
    }

    private fun extractCover(context: Context, audio: File, bytes: ByteArray?): String? {
        if (bytes == null || bytes.isEmpty()) return null
        return try {
            val dir = File(context.cacheDir, "album_art").apply { mkdirs() }
            val key = java.security.MessageDigest.getInstance("SHA-256")
                .digest(audio.absolutePath.toByteArray()).take(16)
                .joinToString("") { "%02x".format(it) }
            val target = File(dir, "$key.jpg")
            if (!target.exists() || target.length() == 0L) target.writeBytes(bytes)
            target.absolutePath
        } catch (_: Exception) { null }
    }
}

/** Pega o primeiro link http(s) de um texto (útil para "Compartilhar" e para colar). */
fun extractUrl(text: String): String? =
    Regex("""https?://\S+""", RegexOption.IGNORE_CASE).find(text)?.value?.trimEnd(')', '.', ',', ';')

private val drmServices = mapOf(
    "music.apple.com" to "Apple Music",
    "deezer.com" to "Deezer",
    "tidal.com" to "Tidal",
    "music.amazon" to "Amazon Music",
    "netflix.com" to "Netflix",
    "primevideo.com" to "Prime Video",
    "disneyplus.com" to "Disney+"
)

/** Spotify fornece apenas metadados; o áudio é procurado no YouTube Music. */
fun isSpotifyLink(url: String): Boolean {
    val host = try { java.net.URI(url).host?.lowercase().orEmpty() } catch (_: Exception) { "" }
    return host == "spotify.com" || host.endsWith(".spotify.com") ||
        host == "spotify.link" || host.endsWith(".spotify.link")
}

/** Nome do serviço cuja mídia protegida não é suportada. Null se estiver ok. */
fun unsupportedService(url: String): String? {
    val host = try { java.net.URI(url).host?.lowercase().orEmpty() } catch (_: Exception) { "" }
    return drmServices.entries.firstOrNull { host == it.key || host.endsWith(".${it.key}") || host.contains(it.key) }?.value
}

/** Traduz mensagens de erro técnicas do yt-dlp para algo que o usuário entenda. */
fun friendlyError(raw: String): String {
    val r = raw.lowercase()
    return when {
        "drm" in r -> "Esse conteúdo tem proteção (DRM) e não pode ser importado."
        "unsupported url" in r -> "Link não suportado. Use o link de um vídeo ou playlist."
        "private video" in r || "sign in" in r || "login" in r -> "Esse vídeo é privado ou exige login."
        "python path configuration" in r || "pythonhome" in r || "pythonpath" in r ->
            "Falha ao iniciar o Python interno do motor de mídia. Feche e reabra o AURORA; se persistir, envie o diagnóstico do download."
        "unable to download" in r || "urlopen" in r || "timed out" in r || "network" in r || "connection reset" in r || "http error 5" in r ->
            "A conexão com o serviço de vídeo falhou durante o download. A internet do aparelho pode estar normal; tente novamente em instantes."
        "unavailable" in r || "not available" in r -> "Vídeo indisponível (removido ou bloqueado na sua região)."
        else -> "Não foi possível importar este link. (${raw.take(140)})"
    }
}

fun formatTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) / 1000).toInt()
    return "%d:%02d".format(total / 60, total % 60)
}
