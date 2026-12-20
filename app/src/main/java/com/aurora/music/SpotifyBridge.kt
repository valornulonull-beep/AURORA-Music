package com.aurora.music

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject

/** Bridge for public Spotify metadata and YouTube Music search. */
object SpotifyBridge {
    private val startLock = Any()
    // Serialize calls into the embedded Python runtime. Network work is invoked from
    // Dispatchers.IO by preview and WorkManager, never from the Compose main thread.
    private val spotifyCallsLock = Any()

    private fun module(context: Context) = synchronized(startLock) {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context.applicationContext))
        }
        Python.getInstance().getModule("aurora_spotdl")
    }

    fun resolve(context: Context, url: String): JSONObject = synchronized(spotifyCallsLock) {
        val raw = module(context).callAttr("resolve_spotify", url).toString()
        JSONObject(raw)
    }

    fun findYouTubeMatch(context: Context, metadata: JSONObject): String = synchronized(spotifyCallsLock) {
        module(context).callAttr("find_youtube_match", metadata.toString()).toString()
    }

    fun embedMetadata(context: Context, file: java.io.File, metadata: JSONObject) = synchronized(spotifyCallsLock) {
        module(context).callAttr("embed_metadata", file.absolutePath, metadata.toString())
    }

    fun updateFileTags(context: Context, file: java.io.File, metadata: TrackMetadataStore.Override): Boolean = synchronized(spotifyCallsLock) {
        val payload = JSONObject()
            .put("title", metadata.title)
            .put("artist", metadata.artist)
            .put("album", metadata.album)
            .put("genre", metadata.genre)
        module(context).callAttr("update_file_tags", file.absolutePath, payload.toString()).toString().toBoolean()
    }
}
