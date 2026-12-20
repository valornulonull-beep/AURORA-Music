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
}

class AuroraApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val app = this
        Thread { Engine.ensure(app) }.start()
    }
}
