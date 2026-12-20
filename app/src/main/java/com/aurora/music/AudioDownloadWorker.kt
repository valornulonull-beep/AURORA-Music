package com.aurora.music

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.io.File

private data class PendingSpotifyTrack(
    val index: Int,
    val title: String,
    val metadata: JSONObject,
    val stem: String,
    val expectedFile: File,
    val youtubeUrl: String
)

private data class SpotifyTrackOutcome(
    val track: PendingSpotifyTrack,
    val file: File?,
    val error: Exception?
)

class AudioDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val selectionFile = inputData.getString(KEY_SELECTION_FILE)?.let(::File)
        return try {
            doWorkInternal(selectionFile)
        } finally {
            try { selectionFile?.delete() } catch (_: Exception) { }
        }
    }

    private suspend fun doWorkInternal(selectionFile: File?): Result = withContext(Dispatchers.IO) {
        val selection = try {
            selectionFile?.takeIf { it.isFile }?.readText()?.let(::JSONObject) ?: JSONObject()
        } catch (_: Exception) { JSONObject() }
        val selectedTrackIds = try {
            val array = selection.optJSONArray("trackIds") ?: org.json.JSONArray()
            (0 until array.length()).mapNotNull { array.optString(it).takeIf { id -> id.isNotBlank() } }.toSet()
        } catch (_: Exception) { emptySet() }
        val selectedPlaylistIndices = selection.optString("playlistIndices")
            .split(',').mapNotNull { it.trim().toIntOrNull()?.takeIf { index -> index > 0 } }.toSet()
        val url = inputData.getString(KEY_URL)?.trim().orEmpty()
        if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) {
            return@withContext fail("Informe um link HTTP/HTTPS válido.")
        }

        Engine.ensure(applicationContext)
        if (!Engine.ready) {
            return@withContext fail("O motor de download não iniciou (${Engine.error}). Reabra o app e tente de novo.")
        }

        val folder = Library.dir(applicationContext)
        val before = Library.audioFiles(applicationContext).map { it.absolutePath }.toSet()
        val processId = "aurora-$id"
        val allowAny = inputData.getBoolean(KEY_ANY, false)

        try { setForeground(createForegroundInfo("Preparando download…", 0)) } catch (_: Exception) { }

        // O yt-dlp embutido envelhece rápido (sites mudam). Atualiza a cada 12 h antes de baixar.
        maybeUpdateEngine()

        // Spotify: SpotAPI lê metadados públicos e YTMusicAPI pesquisa correspondências.
        // O áudio autorizado é processado pelo motor yt-dlp/FFmpeg já integrado ao AURORA.
        if (isSpotifyLink(url)) {
            return@withContext downloadSpotify(url, folder, before, processId, allowAny, selectedTrackIds, selectedPlaylistIndices)
        }

        val request = YoutubeDLRequest(url).apply {
            addOption("--no-warnings")
            addOption("--no-mtime")
            addOption("--no-overwrites")
            addOption("--yes-playlist")
            addOption("--socket-timeout", "30")
            addOption("--retries", "3")
            // Por padrão importa apenas vídeos marcados como Creative Commons.
            // Com a opção "qualquer link" ligada, usa o download normal do yt-dlp (DRM continua bloqueado).
            if (!allowAny) addOption("--match-filter", "license ~= 'Creative Commons'")
            selectedPlaylistIndices.takeIf { it.isNotEmpty() }?.let {
                addOption("--playlist-items", it.sorted().joinToString(","))
            }
            addOption("--ignore-errors")
            addOption("--extract-audio")
            addOption("--audio-format", "mp3")
            addOption("--audio-quality", "0")
            addOption("--embed-metadata")
            addOption("--embed-thumbnail")
            addOption("--convert-thumbnails", "jpg")
            // Playlist → subpasta com o nome dela (vira uma playlist no app). Vídeo solto → pasta raiz.
            addOption("-o", File(folder, "%(playlist_title|)s/%(title).180B [%(id)s].%(ext)s").absolutePath)
        }

        var lastPct = -1
        var lastPush = 0L
        var lastOutputLine = ""
        val failure = executeWithNetworkRetry(request, processId) { progress, line ->
            if (line.isNotBlank()) lastOutputLine = line.trim().take(300)
            val pct = progress.toInt().coerceIn(0, 100)
            val now = System.currentTimeMillis()
            if (pct != lastPct || now - lastPush > 700) {
                val changed = pct != lastPct
                lastPct = pct
                lastPush = now
                setProgressAsync(workDataOf(KEY_PROGRESS to pct, KEY_STATUS to line.trim().take(180)))
                if (changed) setForegroundAsync(createForegroundInfo("Baixando… $pct%", pct))
            }
        }

        val newFiles = Library.audioFiles(applicationContext).filter { it.absolutePath !in before }
        val added = newFiles.size
        if (added > 0) {
            try { Playlists.importFolderPlaylists(applicationContext, newFiles, folder) } catch (_: Exception) { }
        }
        when {
            added > 0 -> Result.success(workDataOf(KEY_COUNT to added))
            failure != null -> fail(friendlyError(listOfNotNull(failure.message, lastOutputLine).joinToString(" | ").ifBlank { "Falha no download" }))
            allowAny -> fail("Nenhuma faixa foi baixada. Verifique se o link é de um vídeo ou playlist público.")
            else -> fail(
                if (!allowAny)
                    "Nenhuma faixa nova foi adicionada. As faixas podem já estar na biblioteca ou não passar pelo filtro Creative Commons."
                else
                    "Nenhuma faixa nova foi adicionada. Verifique se o conteúdo está público e se já não foi importado."
            )
        }
    }

    /** Importa Spotify: resolve faixas em série e inicia até dois downloads enquanto continua buscando. */
    private suspend fun downloadSpotify(
        spotifyUrl: String,
        root: File,
        filesBefore: Set<String>,
        processId: String,
        allowAny: Boolean,
        selectedIds: Set<String>,
        selectedPositions: Set<Int>
    ): Result {
        setProgressAsync(workDataOf(KEY_PROGRESS to 0, KEY_STATUS to "Lendo metadados do Spotify…"))
        setForegroundAsync(createForegroundInfo("Lendo playlist do Spotify…", 0))

        val resolved = try {
            SpotifyBridge.resolve(applicationContext, spotifyUrl)
        } catch (e: Exception) {
            return fail(spotifyError(e.message ?: e.javaClass.simpleName))
        }

        val allTracks = resolved.optJSONArray("tracks")
        if (allTracks == null || allTracks.length() == 0) {
            return fail("O Spotify não retornou músicas. Confira se o link é público e está disponível.")
        }
        val tracks = if (selectedIds.isEmpty() && selectedPositions.isEmpty()) allTracks else org.json.JSONArray().apply {
            for (i in 0 until allTracks.length()) {
                val item = allTracks.optJSONObject(i) ?: continue
                val position = item.optInt("list_position", i + 1).takeIf { it > 0 } ?: (i + 1)
                // A posição original também diferencia entradas repetidas com o mesmo spotify_id.
                val isSelected = if (selectedPositions.isNotEmpty()) {
                    position in selectedPositions
                } else {
                    item.optString("spotify_id") in selectedIds || "spotify-$i" in selectedIds
                }
                if (isSelected) put(item)
            }
        }
        if (tracks.length() == 0) return fail("Nenhuma faixa foi selecionada para importação.")

        val playlistName = resolved.optString("playlist_name").trim()
        val destination = if (playlistName.isNotBlank()) {
            File(root, safePathSegment(playlistName)).apply { mkdirs() }
        } else root
        val playlistFiles = mutableListOf<File>()
        var downloaded = 0
        var alreadyPresent = 0
        var noMatch = 0
        var failed = 0
        var restricted = 0
        var matchErrors = 0
        var lastMatchError = ""
        var lastTrackError = ""
        val total = tracks.length()
        val trackProgress = IntArray(total)
        val progressLock = Any()
        var lastPublishedProgress = -1
        var lastForegroundBucket = -1

        fun reportTrackProgress(index: Int, title: String, percent: Int, detail: String) {
            var overall = 0
            var completedTracks = 0
            var publish = false
            var updateNotification = false
            synchronized(progressLock) {
                trackProgress[index] = maxOf(trackProgress[index], percent.coerceIn(0, 100))
                overall = (trackProgress.sum() / total).coerceIn(0, 100)
                completedTracks = trackProgress.count { it >= 100 }
                if (overall > lastPublishedProgress || percent == 0 || percent >= 100) {
                    lastPublishedProgress = maxOf(lastPublishedProgress, overall)
                    publish = true
                    val bucket = overall / 5
                    if (bucket > lastForegroundBucket) {
                        lastForegroundBucket = bucket
                        updateNotification = true
                    }
                }
            }
            if (publish) {
                setProgressAsync(workDataOf(
                    KEY_PROGRESS to overall,
                    KEY_STATUS to "$completedTracks/$total concluídas • $title • ${detail.trim().take(90)}"
                ))
            }
            if (updateNotification) {
                setForegroundAsync(createForegroundInfo("Spotify • até 2 downloads em paralelo • $overall%", overall))
            }
        }

        // A pesquisa de correspondências permanece sequencial para controlar chamadas externas.
        // Cada URL encontrada inicia um job IO; o semáforo global limita dois áudios simultâneos.
        val outcomes = coroutineScope {
            val downloadJobs = mutableListOf<kotlinx.coroutines.Deferred<SpotifyTrackOutcome>>()
            val completedOutcomes = mutableListOf<SpotifyTrackOutcome>()
            for (index in 0 until total) {
                if (isStopped) throw CancellationException("Download cancelado")

                val metadata = tracks.optJSONObject(index)
                if (metadata == null) {
                    failed++
                    reportTrackProgress(index, "Faixa ${index + 1}", 100, "Metadados inválidos")
                    continue
                }
                val title = metadata.optString("title", "Faixa sem título").trim().ifBlank { "Faixa sem título" }
                val artist = metadata.optString("artist", "Artista desconhecido").trim().ifBlank { "Artista desconhecido" }
                val spotifyId = safePathSegment(metadata.optString("spotify_id").ifBlank { "track-${index + 1}" })
                val position = metadata.optInt("list_position", index + 1).takeIf { it > 0 } ?: index + 1
                val stem = "${position.toString().padStart(3, '0')} - ${safePathSegment(artist, 70)} - ${safePathSegment(title, 70)} [$spotifyId]"
                val expectedFile = File(destination, "$stem.mp3")

                if (expectedFile.exists() && expectedFile.length() > 0L) {
                    playlistFiles += expectedFile
                    alreadyPresent++
                    reportTrackProgress(index, title, 100, "Já está na biblioteca")
                    continue
                }

                reportTrackProgress(index, title, 0, "Procurando correspondência no YouTube Music")
                val youtubeUrl = try {
                    SpotifyBridge.findYouTubeMatch(applicationContext, metadata).trim()
                } catch (e: Exception) {
                    matchErrors++
                    lastMatchError = e.message ?: e.javaClass.simpleName
                    ""
                }
                if (youtubeUrl.isBlank()) {
                    noMatch++
                    reportTrackProgress(index, title, 100, "Não encontrada no YouTube Music")
                    continue
                }

                // Não acumula centenas de coroutines esperando pelo semáforo: mantém no
                // máximo dois downloads pendentes por playlist e no máximo dois no processo.
                if (downloadJobs.size >= 2) {
                    completedOutcomes += downloadJobs.removeAt(0).await()
                }
                val track = PendingSpotifyTrack(index, title, metadata, stem, expectedFile, youtubeUrl)
                downloadJobs += async(Dispatchers.IO) {
                    spotifyDownloadSemaphore.withPermit {
                        if (isStopped) throw CancellationException("Download cancelado")
                        try {
                            val request = YoutubeDLRequest(track.youtubeUrl).apply {
                                addOption("--no-warnings")
                                addOption("--no-mtime")
                                addOption("--no-playlist")
                                addOption("--no-overwrites")
                                addOption("--socket-timeout", "30")
                                addOption("--retries", "3")
                                if (!allowAny) addOption("--match-filter", "license ~= 'Creative Commons'")
                                addOption("--extract-audio")
                                addOption("--audio-format", "mp3")
                                // Qualidade original: VBR máxima; concorrência não reduz qualidade.
                                addOption("--audio-quality", "0")
                                addOption("--embed-metadata")
                                addOption("-o", File(destination, "${track.stem}.%(ext)s").absolutePath)
                            }
                            val perTrackProcessId = "$processId-track-${track.index}"
                            val error = executeWithNetworkRetry(request, perTrackProcessId) { progress, line ->
                                reportTrackProgress(
                                    track.index,
                                    track.title,
                                    progress.toInt().coerceIn(0, 100),
                                    line.trim().ifBlank { "Baixando" }
                                )
                            }
                            val downloadedFile = track.expectedFile.takeIf { it.isFile && it.length() > 0L }
                                ?: destination.listFiles()?.firstOrNull {
                                    it.isFile && it.name.startsWith(track.stem) &&
                                        it.extension.lowercase() in AUDIO_EXTENSIONS && it.length() > 0L
                                }
                            if (downloadedFile != null) {
                                try {
                                    SpotifyBridge.embedMetadata(applicationContext, downloadedFile, track.metadata)
                                } catch (_: Exception) {
                                    // O áudio permanece válido mesmo se as tags falharem.
                                }
                            }
                            reportTrackProgress(track.index, track.title, 100, if (downloadedFile != null) "Importada" else "Falha")
                            SpotifyTrackOutcome(track, downloadedFile, error)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            reportTrackProgress(track.index, track.title, 100, "Falha: ${error.javaClass.simpleName}")
                            SpotifyTrackOutcome(track, null, error)
                        }
                    }
                }
            }
            completedOutcomes += downloadJobs.awaitAll()
            completedOutcomes
        }

        // Agrega resultados na ordem original da playlist; as coroutines não mutam os contadores.
        for (outcome in outcomes.sortedBy { it.track.index }) {
            val downloadedFile = outcome.file
            if (downloadedFile != null) {
                playlistFiles += downloadedFile
                if (downloadedFile.absolutePath !in filesBefore) downloaded++ else alreadyPresent++
            } else {
                failed++
                outcome.error?.let { lastTrackError = it.message ?: it.javaClass.simpleName }
                val errorText = outcome.error?.message.orEmpty().lowercase()
                if (!allowAny && (outcome.error == null || "match filter" in errorText || "does not pass" in errorText || "no video" in errorText)) {
                    restricted++
                }
            }
        }

        if (playlistName.isNotBlank() && playlistFiles.isNotEmpty()) {
            try { Playlists.importFolderPlaylists(applicationContext, playlistFiles, root) } catch (_: Exception) { }
        }

        val totalAvailable = downloaded + alreadyPresent
        setProgressAsync(workDataOf(KEY_PROGRESS to 100, KEY_STATUS to "Importação Spotify concluída"))
        setForegroundAsync(createForegroundInfo("Importação concluída", 100))

        return when {
            totalAvailable > 0 -> Result.success(workDataOf(
                KEY_COUNT to totalAvailable,
                KEY_STATUS to "$downloaded baixada(s), $alreadyPresent já existente(s), $noMatch sem correspondência, $failed falha(s)"
            ))
            !allowAny && restricted > 0 -> fail(
                "O AURORA encontrou as músicas, mas nenhuma correspondência passou pelo filtro Creative Commons. Ative “Permitir qualquer link” somente para conteúdo que você tem direito de salvar."
            )
            noMatch == total && matchErrors == total ->
                fail(spotifyError(lastMatchError.ifBlank { "Falha desconhecida ao pesquisar no YouTube Music." }))
            noMatch == total -> fail("O AURORA não encontrou correspondências para estas músicas no YouTube Music.")
            lastTrackError.isNotBlank() -> fail(friendlyError(lastTrackError))
            else -> fail("A importação terminou sem arquivos válidos. Consulte o diagnóstico do download e tente novamente.")
        }
    }

    /** Retry curto para falhas transitórias; erros de configuração e links inválidos não são repetidos. */
    private suspend fun executeWithNetworkRetry(
        request: YoutubeDLRequest,
        processId: String,
        onProgress: (Float, String) -> Unit
    ): Exception? {
        var last: Exception? = null
        for (attempt in 1..3) {
            if (isStopped) throw CancellationException("Download cancelado")
            last = executeRequest(request, "$processId-attempt-$attempt", onProgress)
            if (last == null) return null
            val message = last.message.orEmpty().lowercase()
            val transient = listOf(
                "timeout", "timed out", "connection reset", "connection aborted",
                "connection refused", "temporary failure", "temporary failure in name resolution",
                "network is unreachable", "unable to download webpage", "http error 5",
                "http error 429", "429", "503", "502", "ssl: eof occurred"
            ).any { it in message }
            if (!transient || attempt == 3) break
            setProgressAsync(workDataOf(KEY_STATUS to "Conexão instável; nova tentativa $attempt/2…"))
            delay(1_500L * attempt)
        }
        return last
    }

    /** Executa yt-dlp com cancelamento real e devolve a exceção sem interromper o restante da playlist. */
    private suspend fun executeRequest(
        request: YoutubeDLRequest,
        processId: String,
        onProgress: (Float, String) -> Unit
    ): Exception? = coroutineScope {
        var finished = false
        var failure: Exception? = null
        val watcher = launch(Dispatchers.Default) {
            try {
                awaitCancellation()
            } finally {
                if (!finished) YoutubeDL.getInstance().destroyProcessById(processId)
            }
        }
        try {
            YoutubeDL.getInstance().execute(request, processId) { progress, _, line ->
                onProgress(progress, line)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e
        } finally {
            finished = true
            watcher.cancel()
        }
        failure
    }

    private fun safePathSegment(value: String, maxUtf8Bytes: Int = 90): String {
        val cleaned = value
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.', ' ')
        val output = StringBuilder()
        for (char in cleaned) {
            val candidate = output.toString() + char
            if (candidate.toByteArray(Charsets.UTF_8).size > maxUtf8Bytes) break
            output.append(char)
        }
        return output.toString().ifBlank { "Sem nome" }
    }

    private fun spotifyError(raw: String): String {
        val text = raw.lowercase()
        return when {
            "private" in text || "not found" in text || "invalid url" in text ->
                "Playlist ou música do Spotify privada, removida ou com link inválido. Use um link público."
            "429" in text || "rate limit" in text || "too many requests" in text ->
                "O Spotify limitou temporariamente a consulta de metadados. Aguarde um pouco e tente novamente."
            "python path configuration" in text || "pythonhome" in text || "pythonpath" in text ->
                "O ambiente Python do AURORA falhou ao iniciar. Isso não indica falta de internet. Envie o diagnóstico do download."
            "no module named" in text || "modulenotfounderror" in text || "importerror" in text ->
                "Uma dependência Python do Spotify está ausente ou incompatível. Envie o diagnóstico do download."
            "timeout" in text || "connection" in text || "network" in text || "temporary failure" in text ->
                "Falha de rede ao consultar Spotify/YouTube Music. A conexão do aparelho pode estar normal; tente novamente."
            else -> "O AURORA não conseguiu ler os metadados públicos do Spotify. (${raw.take(120)})"
        }
    }

    private fun maybeUpdateEngine() {
        val prefs = applicationContext.getSharedPreferences("aurora", Context.MODE_PRIVATE)
        val last = prefs.getLong("engine_updated", 0L)
        if (System.currentTimeMillis() - last < 12 * 3600_000L) return
        try {
            setProgressAsync(workDataOf(KEY_PROGRESS to 0, KEY_STATUS to "Atualizando o motor de download…"))
            YoutubeDL.getInstance().updateYoutubeDL(applicationContext)
            prefs.edit().putLong("engine_updated", System.currentTimeMillis()).apply()
        } catch (_: Exception) {
            // sem internet ou falha na atualização: segue com a versão embutida
        }
    }

    private fun fail(message: String): Result = Result.failure(Data.Builder().putString(KEY_ERROR, message).build())

    private fun createForegroundInfo(text: String, progress: Int): ForegroundInfo {
        val channelId = "aurora_downloads"
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(channelId, "Downloads AURORA", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            applicationContext, 0,
            Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: Notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("AURORA Music")
            .setContentText(text)
            .setContentIntent(open)
            .setProgress(100, progress, progress == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(4201, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(4201, notification)
        }
    }

    companion object {
        // Limit global within the app process, even if WorkManager runs several playlist workers.
        private val spotifyDownloadSemaphore = Semaphore(2)
        private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "opus", "ogg", "wav", "flac", "aac")
        const val KEY_URL = "url"
        const val KEY_PROGRESS = "progress"
        const val KEY_STATUS = "status"
        const val KEY_COUNT = "count"
        const val KEY_ANY = "allow_any"
        const val KEY_SELECTION_FILE = "selection_file"
        const val KEY_ERROR = "error"
        const val TAG = "aurora-dl"
    }
}
