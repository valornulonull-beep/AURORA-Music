package com.aurora.music

import android.app.Application
import android.content.Context
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL

/**
 * Motor de download (yt-dlp + FFmpeg). A primeira inicialização descompacta o Python embutido
 * e é pesada, por isso roda fora da thread principal e é protegida contra chamadas simultâneas.
 */
object Engine {
    @Volatile var ready = false
        private set
    @Volatile var error: String? = null
        private set

    @Synchronized
    fun ensure(context: Context) {
        if (ready) return
        try {
            YoutubeDL.getInstance().init(context.applicationContext)
            FFmpeg.getInstance().init(context.applicationContext)
            ready = true
            error = null
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
            Log.e("AURORA", "Falha ao inicializar o motor de mídia", e)
        }
    }

    /**
     * Mantém o executável yt-dlp atualizado antes de prévias e downloads.
     * A biblioteca obtém o binário oficial estável e a atualização só é repetida
     * após 12 horas; force=true é usado pelo botão manual das configurações.
     */
    @Synchronized
    fun updateIfNeeded(context: Context, force: Boolean = false): YoutubeDL.UpdateStatus? {
        val appContext = context.applicationContext
        ensure(appContext)
        check(ready) { "Motor de mídia não iniciou: ${error ?: "erro desconhecido"}" }

        val prefs = appContext.getSharedPreferences("aurora", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastUpdate = prefs.getLong("engine_updated", 0L)
        if (!force && now - lastUpdate < 12 * 3600_000L) return null

        val status = YoutubeDL.getInstance().updateYoutubeDL(appContext)
        prefs.edit().putLong("engine_updated", now).apply()
        return status
    }
}

class AuroraApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val app = this
        Thread { Engine.ensure(app) }.start()
    }
}
