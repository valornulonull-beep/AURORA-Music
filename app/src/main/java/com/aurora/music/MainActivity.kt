package com.aurora.music

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.BitmapFactory
import android.webkit.MimeTypeMap
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.work.*
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class AuroraPalette(
    val background: Color, val panel: Color, val panelHigh: Color,
    val accent: Color, val muted: Color, val danger: Color, val onSurface: Color
)
private val DarkPalette = AuroraPalette(
    Color(0xFF090A10), Color(0xFF171923), Color(0xFF22243A),
    Color(0xFF9B7BFF), Color(0xFF9A9CAB), Color(0xFFFF7B8A), Color.White
)
private val LightPalette = AuroraPalette(
    Color(0xFFF7F6FB), Color(0xFFFFFFFF), Color(0xFFEAE7F3),
    Color(0xFF6547C7), Color(0xFF626171), Color(0xFFB3263A), Color(0xFF17151D)
)
private val LocalAuroraPalette = compositionLocalOf { DarkPalette }
private val Bg: Color @Composable get() = LocalAuroraPalette.current.background
private val Panel: Color @Composable get() = LocalAuroraPalette.current.panel
private val PanelHi: Color @Composable get() = LocalAuroraPalette.current.panelHigh
private val Accent: Color @Composable get() = LocalAuroraPalette.current.accent
private val Muted: Color @Composable get() = LocalAuroraPalette.current.muted
private val Danger: Color @Composable get() = LocalAuroraPalette.current.danger
private val OnAuroraSurface: Color @Composable get() = LocalAuroraPalette.current.onSurface

/** (mensagem opcional, ação em segundo plano) → executa, recarrega tudo e mostra a mensagem. */
private typealias RunOp = (String?, () -> Unit) -> Unit
private typealias PlayFn = (List<Track>, Int, Boolean) -> Unit

private data class ImportPreviewTrack(
    /** Chave única na interface, mesmo quando uma playlist repete a mesma faixa. */
    val id: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val playlistIndex: Int
)

private data class ImportPreview(
    val url: String,
    val playlistName: String,
    val provider: String,
    val tracks: List<ImportPreviewTrack>,
    /** JSON resolvido na prévia para o Worker não consultar o Spotify uma segunda vez. */
    val spotifyPayload: String? = null
)

/** Identifica bloqueios de acesso devolvidos pelo próprio YouTube. */
private fun isYouTubeBotCheckError(message: String?): Boolean =
    message?.contains("Sign in to confirm you're not a bot", ignoreCase = true) == true

/** Traduz o erro técnico sem tentar contornar a verificação do serviço. */
private fun formatImportPreviewError(error: Throwable): String {
    val details = generateSequence(error) { it.cause }
        .mapNotNull { it.message }
        .joinToString("\n")
    return if (isYouTubeBotCheckError(details)) {
        "O YouTube recusou temporariamente a consulta automática e exigiu uma verificação de acesso. " +
            "Essa verificação é controlada pelo próprio YouTube e o AURORA não consegue concluí-la. " +
            "Tente novamente mais tarde. Nenhuma música foi baixada."
    } else {
        details.ifBlank { "Não foi possível listar as faixas." }
    }
}

private val auroraThemeMode = mutableStateOf("dark")
private val auroraAccent = mutableIntStateOf(0xFF9B7BFF.toInt())

class MainActivity : ComponentActivity() {
    companion object {
        const val ACTION_OPEN_PLAYER = "com.aurora.music.action.OPEN_PLAYER"
    }

    private val incomingLink = mutableStateOf<String?>(null)
    private val openPlayerFromNotification = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        handleIntent(intent)
        PlaybackClient.connect(this)
        val appearancePrefs = getSharedPreferences("aurora", Context.MODE_PRIVATE)
        auroraThemeMode.value = appearancePrefs.getString("theme_mode", "dark") ?: "dark"
        auroraAccent.intValue = appearancePrefs.getInt("accent_color", 0xFF9B7BFF.toInt())
        setContent {
            AuroraTheme {
                AuroraScreen(
                    incoming = incomingLink.value,
                    onIncomingConsumed = { incomingLink.value = null },
                    openPlayer = openPlayerFromNotification.value,
                    onOpenPlayerConsumed = { openPlayerFromNotification.value = false }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** Link recebido pelo "Compartilhar" de outro app. */
    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            ACTION_OPEN_PLAYER -> openPlayerFromNotification.value = true
            Intent.ACTION_SEND -> {
                intent.getStringExtra(Intent.EXTRA_TEXT)?.let { extractUrl(it) }?.let { incomingLink.value = it }
            }
        }
    }
}

/** Lê metadados de playlist antes de iniciar o download; nenhum áudio é baixado nesta etapa. */
private fun buildImportPreview(context: Context, link: String): ImportPreview? {
    if (isSpotifyLink(link)) {
        val data = SpotifyBridge.resolve(context, link)
        val source = data.optJSONArray("tracks") ?: return null
        val entries = (0 until source.length()).mapNotNull { index ->
            val item = source.optJSONObject(index) ?: return@mapNotNull null
            ImportPreviewTrack(
                id = "spotify-${item.optInt("list_position", index + 1)}-${item.optString("spotify_id").ifBlank { index.toString() }}",
                trackId = item.optString("spotify_id").ifBlank { "spotify-$index" },
                title = item.optString("title", "Faixa ${index + 1}"),
                artist = item.optString("artist", "Artista desconhecido"),
                playlistIndex = item.optInt("list_position", index + 1).coerceAtLeast(1)
            )
        }
        if (entries.isEmpty()) return null
        return ImportPreview(link, data.optString("playlist_name", "Playlist do Spotify"), "Spotify", entries, data.toString())
    }

    Engine.ensure(context)
    if (!Engine.ready) throw IllegalStateException("Motor de mídia não iniciou: ${Engine.error ?: "erro desconhecido"}")
    // A prévia também precisa usar um yt-dlp recente; o worker ainda atualiza antes do download.
    try {
        Engine.updateIfNeeded(context)
    } catch (e: Exception) {
        android.util.Log.w("AURORA", "Não foi possível atualizar yt-dlp antes da prévia; usando o binário instalado.", e)
    }
    val request = com.yausername.youtubedl_android.YoutubeDLRequest(link).apply {
        addOption("--flat-playlist")
        addOption("--dump-single-json")
        addOption("--skip-download")
        addOption("--no-warnings")
        // --no-call-home foi depreciado pelo yt-dlp; não é necessário nesta consulta.
        addOption("--ignore-errors")
    }
    val raw = com.yausername.youtubedl_android.YoutubeDL.getInstance().execute(request).out
    val start = raw.indexOf('{')
    val end = raw.lastIndexOf('}')
    if (start < 0 || end <= start) throw IllegalStateException("O serviço não forneceu metadados de playlist para pré-visualização.")
    val root = org.json.JSONObject(raw.substring(start, end + 1))
    val entriesJson = root.optJSONArray("entries")
    val entries = if (entriesJson != null) {
        (0 until minOf(entriesJson.length(), 1000)).mapNotNull { index ->
            val item = entriesJson.optJSONObject(index) ?: return@mapNotNull null
            ImportPreviewTrack(
                id = "${item.optInt("playlist_index", index + 1)}-${item.optString("id", "item-$index")}",
                trackId = item.optString("id", "item-$index"),
                title = item.optString("title", "Faixa ${index + 1}"),
                artist = item.optString("uploader").ifBlank { item.optString("channel", "Artista desconhecido") },
                playlistIndex = item.optInt("playlist_index", index + 1).coerceAtLeast(1)
            )
        }
    } else {
        listOf(ImportPreviewTrack("1-${root.optString("id", "single")}", root.optString("id", "single"), root.optString("title", "Vídeo"), root.optString("uploader", "Artista desconhecido"), 1))
    }
    if (entries.isEmpty()) return null
    val title = root.optString("playlist_title").ifBlank { root.optString("title", "Playlist") }
    val provider = root.optString("extractor_key").ifBlank { "Fonte de vídeo" }
    return ImportPreview(link, title, provider, entries)
}

@Composable
private fun ImportSelectionDialog(
    preview: ImportPreview,
    onCancel: () -> Unit,
    onConfirm: (List<ImportPreviewTrack>) -> Unit
) {
    var selected by remember(preview.url) { mutableStateOf(preview.tracks.map { it.id }.toSet()) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Selecionar músicas") },
        text = {
            Column(Modifier.heightIn(max = 460.dp)) {
                Text(preview.playlistName, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${preview.tracks.size} faixa(s) • ${preview.provider}", color = Muted, style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { selected = preview.tracks.map { it.id }.toSet() }) { Text("Selecionar todas") }
                    TextButton(onClick = { selected = emptySet() }) { Text("Limpar") }
                    Spacer(Modifier.weight(1f))
                    Text("${selected.size}/${preview.tracks.size}", color = Accent)
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(preview.tracks, key = { it.id }) { track ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                selected = if (track.id in selected) selected - track.id else selected + track.id
                            }.padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = track.id in selected, onCheckedChange = { checked ->
                                selected = if (checked) selected + track.id else selected - track.id
                            })
                            Column(Modifier.weight(1f)) {
                                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(track.artist, color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = selected.isNotEmpty(), onClick = {
                onConfirm(preview.tracks.filter { it.id in selected })
            }) { Text("Baixar selecionadas (${selected.size})") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancelar") } }
    )
}

@Composable
private fun AuroraTheme(content: @Composable () -> Unit) {
    val mode = auroraThemeMode.value
    val light = mode == "light" || (mode == "system" && !androidx.compose.foundation.isSystemInDarkTheme())
    val basePalette = if (light) LightPalette else DarkPalette
    val palette = basePalette.copy(accent = Color(auroraAccent.intValue))
    CompositionLocalProvider(LocalAuroraPalette provides palette) {
        MaterialTheme(
            colorScheme = if (light) lightColorScheme(
                primary = palette.accent, onPrimary = Color.White, background = palette.background,
                surface = palette.panel, onBackground = palette.onSurface, onSurface = palette.onSurface,
                surfaceVariant = palette.panelHigh
            ) else darkColorScheme(
                primary = palette.accent, onPrimary = Color.White, background = palette.background,
                surface = palette.panel, onBackground = palette.onSurface, onSurface = palette.onSurface,
                surfaceVariant = palette.panelHigh
            ),
            content = content
        )
    }
}

@Composable
private fun AuroraScreen(
    incoming: String?, onIncomingConsumed: () -> Unit,
    openPlayer: Boolean, onOpenPlayerConsumed: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current
    val prefs = remember { context.getSharedPreferences("aurora", Context.MODE_PRIVATE) }

    var url by remember { mutableStateOf("") }
    var tab by remember { mutableIntStateOf(0) }
    var tracks by remember { mutableStateOf(emptyList<Track>()) }
    var playlists by remember { mutableStateOf(emptyList<Playlist>()) }
    var guideDismissed by remember { mutableStateOf(prefs.getBoolean("guide_dismissed", false)) }
    var showPlayer by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showOpenSource by remember { mutableStateOf(false) }
    var allowAny by remember { mutableStateOf(prefs.getBoolean("allow_any", false)) }
    var allowMobileData by remember { mutableStateOf(prefs.getBoolean("allow_mobile_data", false)) }
    var importPreview by remember { mutableStateOf<ImportPreview?>(null) }
    var previewLoading by remember { mutableStateOf(false) }
    var importPreviewError by remember { mutableStateOf<String?>(null) }
    var importFallbackLink by remember { mutableStateOf<String?>(null) }

    val player by PlaybackClient.state.collectAsStateWithLifecycle()
    val workManager = remember { WorkManager.getInstance(context) }
    val jobs by workManager.getWorkInfosByTagFlow(AudioDownloadWorker.TAG)
        .collectAsStateWithLifecycle(initialValue = emptyList())

    fun refresh() {
        scope.launch {
            withContext(Dispatchers.IO) { Playlists.prune(context) }
            val loadedTracks = Library.load(context)
            Library.pruneFavorites(context, loadedTracks.mapTo(mutableSetOf()) { it.path })
            tracks = loadedTracks
            playlists = withContext(Dispatchers.IO) { Playlists.load(context) }
        }
    }

    val runOp: RunOp = { message, block ->
        scope.launch {
            withContext(Dispatchers.IO) { block() }
            refresh()
            if (message != null) snackbar.showSnackbar(message)
        }
    }

    val play: PlayFn = { list, index, shuffle -> PlaybackClient.playQueue(context, list, index, shuffle) }

    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun enqueueImport(
        link: String,
        selected: List<ImportPreviewTrack> = emptyList(),
        spotifyPayload: String? = null
    ) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

        val selectionFile = if (selected.isNotEmpty() || !spotifyPayload.isNullOrBlank()) {
            val dir = File(context.filesDir, "download_selections").apply { mkdirs() }
            File(dir, "selection-${java.util.UUID.randomUUID()}.json").apply {
                writeText(org.json.JSONObject()
                    .put("trackIds", org.json.JSONArray(selected.map { it.trackId }.filter { it.isNotBlank() }))
                    .put("playlistIndices", selected.map { it.playlistIndex }.filter { it > 0 }.distinct().sorted().joinToString(","))
                    .put("spotifyPayload", spotifyPayload)
                    .toString())
            }
        } else null
        val input = workDataOf(
            AudioDownloadWorker.KEY_URL to link,
            AudioDownloadWorker.KEY_ANY to allowAny,
            AudioDownloadWorker.KEY_SELECTION_FILE to selectionFile?.absolutePath
        )
        val constraintType = if (allowMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED
        val request = OneTimeWorkRequestBuilder<AudioDownloadWorker>()
            .setInputData(input)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(constraintType).build())
            .addTag(AudioDownloadWorker.TAG)
            .addTag("url:$link")
            .build()
        workManager.enqueueUniqueWork("aurora-queue", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        url = ""
        tab = 0
        importPreview = null
        scope.launch { snackbar.showSnackbar(if (allowMobileData) "Download adicionado à fila (Wi-Fi ou dados móveis)" else "Download adicionado à fila; aguardará uma rede sem cobrança por dados móveis") }
    }

    fun startImport(raw: String) {
        val link = extractUrl(raw)
        if (link == null) {
            scope.launch { snackbar.showSnackbar("Isso não parece um link. Cole um endereço que comece com https://") }
            return
        }
        unsupportedService(link)?.let { service ->
            scope.launch {
                snackbar.showSnackbar(
                    "$service usa proteção (DRM) e não é suportado. Use apenas conteúdo público que você tenha direito de salvar.",
                    duration = SnackbarDuration.Long
                )
            }
            return
        }
        if (previewLoading) return
        previewLoading = true
        importPreviewError = null
        scope.launch {
            val preview = try {
                withContext(Dispatchers.IO) { buildImportPreview(context, link) }
            } catch (e: Exception) {
                importPreviewError = formatImportPreviewError(e)
                null
            } finally {
                previewLoading = false
            }
            if (preview == null) {
                // Nunca inicia uma playlist inteira silenciosamente quando não foi possível mostrar a seleção.
                importFallbackLink = link
            } else {
                importPreview = preview
            }
        }
    }

    // Link vindo do "Compartilhar": já importa, sem exigir mais um toque.
    LaunchedEffect(incoming) {
        if (incoming != null) {
            startImport(incoming)
            onIncomingConsumed()
        }
    }

    LaunchedEffect(Unit) { refresh() }
    LaunchedEffect(tab) { if (tab != 0) refresh() }
    LaunchedEffect(openPlayer, player.hasItem) {
        if (openPlayer && player.hasItem) {
            showPlayer = true
            onOpenPlayerConsumed()
        }
    }

    // Quando um download termina, atualiza a biblioteca e avisa.
    val doneCount = jobs.count { it.state == WorkInfo.State.SUCCEEDED }
    var lastDone by remember { mutableIntStateOf(-1) }
    LaunchedEffect(doneCount) {
        refresh()
        if (lastDone >= 0 && doneCount > lastDone) snackbar.showSnackbar("Música nova na sua biblioteca ✔")
        lastDone = doneCount
    }

    Scaffold(
        containerColor = Bg,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Column {
                if (player.hasItem) {
                    MiniPlayer(player, onOpen = { showPlayer = true })
                }
                NavigationBar(containerColor = Panel, contentColor = OnAuroraSurface) {
                    NavigationBarItem(
                        selected = tab == 0, onClick = { tab = 0 },
                        icon = { Icon(Icons.Rounded.Download, null) }, label = { Text("Importar") }
                    )
                    NavigationBarItem(
                        selected = tab == 1, onClick = { tab = 1 },
                        icon = { Icon(Icons.Rounded.LibraryMusic, null) },
                        label = { Text(if (tracks.isEmpty()) "Biblioteca" else "Biblioteca (${tracks.size})") }
                    )
                    NavigationBarItem(
                        selected = tab == 2, onClick = { tab = 2 },
                        icon = { Icon(Icons.Rounded.QueueMusic, null) },
                        label = { Text(if (playlists.isEmpty()) "Playlists" else "Playlists (${playlists.size})") }
                    )
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("AURORA", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)
                    Text("SUA MÚSICA, DO SEU JEITO", color = Muted, style = MaterialTheme.typography.labelSmall)
                }
                IconButton(onClick = { showSettings = true }) {
                    Icon(Icons.Rounded.Settings, "Ajustes", tint = Muted)
                }
            }

            when (tab) {
                0 -> HomeTab(
                    url = url, onUrlChange = { url = it },
                    onPaste = { clipboard.getText()?.text?.let { url = it } },
                    onImport = { startImport(url) },
                    allowAny = allowAny,
                    onAllowAnyChange = {
                        allowAny = it
                        prefs.edit().putBoolean("allow_any", it).apply()
                    },
                    allowMobileData = allowMobileData,
                    onAllowMobileDataChange = {
                        allowMobileData = it
                        prefs.edit().putBoolean("allow_mobile_data", it).apply()
                    },
                    previewLoading = previewLoading,
                    guideDismissed = guideDismissed,
                    onDismissGuide = {
                        guideDismissed = true
                        prefs.edit().putBoolean("guide_dismissed", true).apply()
                    },
                    jobs = jobs,
                    onCancel = { workManager.cancelWorkById(it) },
                    onClearJobs = { workManager.pruneWork() },
                    recent = tracks.take(3),
                    player = player,
                    onPlayRecent = { i -> play(tracks, i, false) },
                    onSeeAll = { tab = 1 }
                )
                1 -> LibraryTab(
                    tracks = tracks, playlists = playlists, player = player,
                    onPlay = play, onOp = runOp, onGoImport = { tab = 0 }
                )
                else -> PlaylistsTab(
                    tracks = tracks, playlists = playlists, player = player,
                    onPlay = play, onOp = runOp
                )
            }
        }
    }

    val lyricPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val path = player.currentPath
        if (uri != null && path != null) {
            val success = LyricsStore.import(context, path, uri)
            scope.launch { snackbar.showSnackbar(if (success) "Letras locais importadas" else "Não foi possível importar o arquivo de letras") }
        }
    }
    if (showPlayer && player.hasItem) FullPlayer(
        player, tracks,
        onDismiss = { showPlayer = false },
        onChooseLyrics = { lyricPicker.launch(arrayOf("text/plain", "application/octet-stream")) }
    )

    importFallbackLink?.let { link ->
        val youtubeVerificationRequired = isYouTubeBotCheckError(importPreviewError)
        AlertDialog(
            onDismissRequest = { importFallbackLink = null },
            title = {
                Text(if (youtubeVerificationRequired) "O YouTube bloqueou a prévia" else "Não foi possível listar as faixas")
            },
            text = {
                Text(
                    (importPreviewError ?: "A fonte não forneceu uma prévia de playlist.") +
                        if (youtubeVerificationRequired) {
                            "\n\nVocê ainda pode tentar importar o link completo. O AURORA fará uma nova tentativa pelo fluxo normal de download."
                        } else {
                            "\n\nNenhuma música foi baixada. Você pode tentar importar o link completo mesmo assim."
                        }
                )
            },
            confirmButton = {
                TextButton(onClick = { importFallbackLink = null; enqueueImport(link) }) {
                    Text("Importar link completo")
                }
            },
            dismissButton = {
                TextButton(onClick = { importFallbackLink = null }) { Text("Cancelar") }
            }
        )
    }

    importPreview?.let { preview ->
        ImportSelectionDialog(
            preview = preview,
            onCancel = { importPreview = null },
            onConfirm = { selected -> enqueueImport(preview.url, selected, preview.spotifyPayload) }
        )
    }

    if (showOpenSource) OpenSourceDialog(onDismiss = { showOpenSource = false })

    if (showSettings) SettingsDialog(onDismiss = { showSettings = false }, onShowOpenSource = {
        showSettings = false
        showOpenSource = true
    }, onShowGuide = {
        guideDismissed = false
        prefs.edit().putBoolean("guide_dismissed", false).apply()
        showSettings = false
        tab = 0
    })
}

// ───────────────────────────── Aba Importar ─────────────────────────────

@Composable
private fun HomeTab(
    url: String, onUrlChange: (String) -> Unit, onPaste: () -> Unit, onImport: () -> Unit,
    allowAny: Boolean, onAllowAnyChange: (Boolean) -> Unit,
    allowMobileData: Boolean, onAllowMobileDataChange: (Boolean) -> Unit,
    previewLoading: Boolean,
    guideDismissed: Boolean, onDismissGuide: () -> Unit,
    jobs: List<WorkInfo>, onCancel: (java.util.UUID) -> Unit, onClearJobs: () -> Unit,
    recent: List<Track>, player: PlayerUi, onPlayRecent: (Int) -> Unit, onSeeAll: () -> Unit
) {
    val ordered = jobs.sortedBy {
        when (it.state) {
            WorkInfo.State.RUNNING -> 0
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> 1
            else -> 2
        }
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!guideDismissed) item {
            Card(colors = CardDefaults.cardColors(containerColor = PanelHi), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Como usar o AURORA", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text("1. Copie o link de um vídeo/playlist ou uma música/playlist pública do Spotify (ou use Compartilhar › AURORA).", color = Muted)
                    Text("2. Cole aqui e toque em Importar. Acompanhe a fila logo abaixo.", color = Muted)
                    Text("3. Playlists importadas viram playlists no app. Na Biblioteca, segure uma música para selecionar várias.", color = Muted)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Spotify: o AURORA lê metadados públicos e encontra a faixa correspondente no YouTube Music; o áudio é baixado de lá, nunca do Spotify. Por padrão, só entram correspondências Creative Commons. Para outros links, ligue “Permitir qualquer link” apenas quando tiver direito de salvar o conteúdo.",
                        color = Accent, style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Código próprio sob GPLv3 ou posterior. Licenças e código-fonte em Ajustes › Código aberto e licenças.",
                        color = Muted, style = MaterialTheme.typography.bodySmall
                    )
                    TextButton(onClick = onDismissGuide, modifier = Modifier.align(Alignment.End)) { Text("Entendi") }
                }
            }
        }

        item {
            Column {
                Text("Importar música", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text("Cole o link de um vídeo, playlist ou música do Spotify.", color = Muted)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = url, onValueChange = onUrlChange,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("https://…") },
                    leadingIcon = { Icon(Icons.Rounded.Link, null) },
                    trailingIcon = {
                        if (url.isEmpty()) IconButton(onClick = onPaste) { Icon(Icons.Rounded.ContentPaste, "Colar") }
                        else IconButton(onClick = { onUrlChange("") }) { Icon(Icons.Rounded.Close, "Limpar") }
                    },
                    shape = RoundedCornerShape(18.dp),
                    singleLine = true
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onImport,
                    enabled = url.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Rounded.Download, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (previewLoading) "Analisando playlist…" else "Listar músicas antes de importar")
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().clickable { onAllowAnyChange(!allowAny) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = allowAny, onCheckedChange = onAllowAnyChange)
                    Column {
                        Text("Permitir qualquer link (download normal)")
                        Text(
                            if (allowAny) "Use somente para conteúdo que você tem direito de salvar. O app não remove DRM nem acessa áudio protegido do Spotify."
                            else "Desligado: só importa correspondências do YouTube marcadas como Creative Commons.",
                            color = Muted, style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clickable { onAllowMobileDataChange(!allowMobileData) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = allowMobileData, onCheckedChange = onAllowMobileDataChange)
                    Column {
                        Text("Permitir downloads por dados móveis")
                        Text(
                            if (allowMobileData) "Ativado: downloads podem usar Wi-Fi ou dados móveis."
                            else "Desativado por padrão: os downloads aguardam uma conexão sem cobrança de dados.",
                            color = Muted, style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        if (ordered.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Downloads", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (ordered.any { it.state.isFinished }) TextButton(onClick = onClearJobs) { Text("Limpar concluídos") }
                }
            }
            items(ordered, key = { it.id }) { job -> JobCard(job, onCancel) }
        }

        item {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Adicionadas recentemente", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (recent.isNotEmpty()) TextButton(onClick = onSeeAll) { Text("Ver tudo") }
            }
        }
        if (recent.isEmpty()) {
            item { Text("Nada por aqui ainda. Suas músicas importadas aparecerão aqui.", color = Muted) }
        } else {
            items(recent.size) { i ->
                val t = recent[i]
                TrackRow(t, current = player.currentPath == t.path, playing = player.isPlaying, onClick = { onPlayRecent(i) })
            }
        }
    }
}

@Composable
private fun JobCard(job: WorkInfo, onCancel: (java.util.UUID) -> Unit) {
    val link = job.tags.firstOrNull { it.startsWith("url:") }?.removePrefix("url:").orEmpty()
    val pct = job.progress.getInt(AudioDownloadWorker.KEY_PROGRESS, 0)
    val status = job.progress.getString(AudioDownloadWorker.KEY_STATUS).orEmpty()
    val active = job.state == WorkInfo.State.RUNNING || job.state == WorkInfo.State.ENQUEUED || job.state == WorkInfo.State.BLOCKED

    val (icon, tint, label) = when (job.state) {
        WorkInfo.State.RUNNING -> Triple(Icons.Rounded.Download, Accent, if (pct == 0) "Preparando…" else "Baixando… $pct%")
        WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> Triple(Icons.Rounded.Schedule, Muted, "Na fila")
        WorkInfo.State.SUCCEEDED -> {
            val n = job.outputData.getInt(AudioDownloadWorker.KEY_COUNT, 0)
            val detail = job.outputData.getString(AudioDownloadWorker.KEY_STATUS).orEmpty()
            val label = if (detail.isNotBlank()) "Concluído · $detail"
                else if (n == 1) "Concluído · 1 faixa" else "Concluído · $n faixas"
            Triple(Icons.Rounded.CheckCircle, Accent, label)
        }
        WorkInfo.State.FAILED -> Triple(
            Icons.Rounded.ErrorOutline, Danger,
            job.outputData.getString(AudioDownloadWorker.KEY_ERROR) ?: "Falha no download"
        )
        WorkInfo.State.CANCELLED -> Triple(Icons.Rounded.Cancel, Muted, "Cancelado")
    }

    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = tint)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(link.removePrefix("https://").removePrefix("http://"), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text(label, color = if (job.state == WorkInfo.State.FAILED) Danger else Muted, style = MaterialTheme.typography.bodySmall)
                }
                if (active) IconButton(onClick = { onCancel(job.id) }) { Icon(Icons.Rounded.Close, "Cancelar", tint = Muted) }
            }
            if (job.state == WorkInfo.State.RUNNING) {
                Spacer(Modifier.height(8.dp))
                if (pct == 0) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                if (status.isNotBlank()) Text(status, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            } else if (job.state == WorkInfo.State.SUCCEEDED) {
                job.outputData.getString(AudioDownloadWorker.KEY_STATUS)?.takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

// ───────────────────────────── Aba Biblioteca ─────────────────────────────

@Composable
private fun LibraryTab(
    tracks: List<Track>, playlists: List<Playlist>, player: PlayerUi,
    onPlay: PlayFn, onOp: RunOp, onGoImport: () -> Unit
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var showPicker by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showEdit by remember { mutableStateOf(false) }
    var duplicateGroups by remember { mutableStateOf<List<DuplicateGroup>?>(null) }
    var scanningDuplicates by remember { mutableStateOf(false) }
    var favoritePaths by remember(tracks) { mutableStateOf(Library.favoritePaths(context)) }
    var favoritesOnly by remember { mutableStateOf(false) }
    var historyOnly by remember { mutableStateOf(false) }
    var selectedArtist by remember { mutableStateOf<String?>(null) }
    var selectedAlbum by remember { mutableStateOf<String?>(null) }
    var selectedGenre by remember { mutableStateOf<String?>(null) }
    var sortMode by remember { mutableIntStateOf(0) }
    var showSortMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }

    if (tracks.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Rounded.LibraryMusic, null, tint = Muted, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(12.dp))
            Text("Sua biblioteca está vazia", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text("Importe a primeira música colando um link na aba Importar.", color = Muted, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onGoImport, shape = RoundedCornerShape(14.dp)) { Text("Importar música") }
        }
        return
    }

    val filtered = remember(tracks, query, favoritesOnly, historyOnly, favoritePaths, selectedArtist, selectedAlbum, selectedGenre, player.currentPath) {
        tracks.filter { track ->
            val matchesQuery = query.isBlank() || track.title.contains(query, true) || track.artist.contains(query, true) || track.album.contains(query, true) || track.genre.contains(query, true)
            val matchesFavorite = !favoritesOnly || track.path in favoritePaths
            val matchesHistory = !historyOnly || track.path in PlaybackStats.recentPaths(context)
            val matchesArtist = selectedArtist == null || track.artist.equals(selectedArtist, true)
            val matchesAlbum = selectedAlbum == null || track.album.equals(selectedAlbum, true)
            val matchesGenre = selectedGenre == null || track.genre.equals(selectedGenre, true)
            matchesQuery && matchesFavorite && matchesHistory && matchesArtist && matchesAlbum && matchesGenre
        }
    }
    val shown = remember(filtered, sortMode) {
        when (sortMode) {
            1 -> filtered.sortedBy { it.title.lowercase() }
            2 -> filtered.sortedBy { it.artist.lowercase() }
            3 -> filtered.sortedByDescending { it.durationMs }
            4 -> filtered.sortedBy { it.album.lowercase() }
            5 -> filtered.sortedBy { it.genre.lowercase() }
            6 -> filtered.sortedBy { File(it.path).name.lowercase() }
            else -> filtered // A biblioteca já chega ordenada pelas adições mais recentes.
        }
    }
    val selecting = selected.isNotEmpty()

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        if (selecting) {
            SelectionBar(
                count = selected.size,
                onClose = { selected = emptySet() },
                onSelectAll = { selected = shown.map { it.path }.toSet() }
            ) {
                IconButton(onClick = {
                    PlaybackClient.addToQueue(context, tracks.filter { it.path in selected })
                    selected = emptySet()
                }) { Icon(Icons.Rounded.QueueMusic, "Adicionar à fila") }
                IconButton(onClick = { showPicker = true }) { Icon(Icons.Rounded.PlaylistAdd, "Adicionar à playlist") }
                IconButton(enabled = selected.size == 1, onClick = { showEdit = true }) { Icon(Icons.Rounded.Edit, "Editar informações") }
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Rounded.Delete, "Apagar", tint = Danger) }
            }
        } else {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Buscar na biblioteca") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Limpar") } },
                shape = RoundedCornerShape(18.dp), singleLine = true
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !favoritesOnly,
                    onClick = { favoritesOnly = false; historyOnly = false },
                    label = { Text("Todas") }
                )
                FilterChip(
                    selected = favoritesOnly,
                    onClick = { favoritesOnly = !favoritesOnly; if (favoritesOnly) historyOnly = false },
                    label = { Text("Gostei (${tracks.count { it.path in favoritePaths }})") },
                    leadingIcon = { Icon(Icons.Rounded.Favorite, null, modifier = Modifier.size(16.dp)) }
                )
                FilterChip(
                    selected = historyOnly,
                    onClick = { historyOnly = !historyOnly; if (historyOnly) favoritesOnly = false },
                    label = { Text("Histórico") },
                    leadingIcon = { Icon(Icons.Rounded.History, null, modifier = Modifier.size(16.dp)) }
                )
                Spacer(Modifier.weight(1f))
                Box {
                    IconButton(onClick = { showSortMenu = true }) {
                        Icon(Icons.Rounded.Sort, "Ordenar músicas", tint = Accent)
                    }
                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                        listOf("Mais recentes", "Nome (A–Z)", "Artista (A–Z)", "Maior duração", "Álbum (A–Z)", "Gênero (A–Z)", "Arquivo (A–Z)").forEachIndexed { index, label ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = { sortMode = index; showSortMenu = false },
                                trailingIcon = { if (sortMode == index) Icon(Icons.Rounded.Check, null, tint = Accent) }
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            PlayButtons(enabled = shown.isNotEmpty(), onPlay = { onPlay(shown, 0, false) }, onShuffle = { onPlay(shown, 0, true) })
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                var filterMenu by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { filterMenu = true }) { Icon(Icons.Rounded.FilterList, null); Text("Filtros") }
                    DropdownMenu(expanded = filterMenu, onDismissRequest = { filterMenu = false }) {
                        DropdownMenuItem(text = { Text("Todos os artistas") }, onClick = { selectedArtist = null; filterMenu = false })
                        tracks.map { it.artist }.filter { it.isNotBlank() }.distinct().sorted().forEach { value ->
                            DropdownMenuItem(text = { Text("Artista: $value") }, onClick = { selectedArtist = value; selectedAlbum = null; selectedGenre = null; filterMenu = false })
                        }
                        tracks.map { it.album }.filter { it.isNotBlank() }.distinct().sorted().forEach { value ->
                            DropdownMenuItem(text = { Text("Álbum: $value") }, onClick = { selectedAlbum = value; filterMenu = false })
                        }
                        tracks.map { it.genre }.filter { it.isNotBlank() }.distinct().sorted().forEach { value ->
                            DropdownMenuItem(text = { Text("Gênero: $value") }, onClick = { selectedGenre = value; filterMenu = false })
                        }
                        DropdownMenuItem(text = { Text("Limpar filtros") }, onClick = { selectedArtist = null; selectedAlbum = null; selectedGenre = null; filterMenu = false })
                    }
                }
                TextButton(enabled = !scanningDuplicates, onClick = {
                    scanningDuplicates = true
                    scope.launch {
                        duplicateGroups = withContext(Dispatchers.IO) { LibraryMaintenance.duplicateGroups(context) }
                        scanningDuplicates = false
                    }
                }) { Icon(Icons.Rounded.FindInPage, null); Text(if (scanningDuplicates) "Analisando…" else "Duplicadas") }
                Text("${shown.size} faixas", color = Muted, style = MaterialTheme.typography.labelSmall)
            }
            Text(
                "Dica: segure uma música para selecionar várias.",
                color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
        if (shown.isEmpty()) {
            val emptyMessage = when {
                favoritesOnly && query.isNotBlank() -> "Nenhuma música curtida encontrada para “$query”."
                favoritesOnly -> "Você ainda não curtiu nenhuma música. Toque no coração de uma faixa para adicioná-la aqui."
                historyOnly -> "Seu histórico de reprodução está vazio. Comece a ouvir uma música para vê-la aqui."
                else -> "Nenhuma música encontrada para “$query”."
            }
            Text(emptyMessage, color = Muted, modifier = Modifier.padding(top = 16.dp))
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(shown.size, key = { shown[it].path }) { i ->
                    val t = shown[i]
                    val toggle = { selected = if (t.path in selected) selected - t.path else selected + t.path }
                    TrackRow(
                        t, current = player.currentPath == t.path, playing = player.isPlaying,
                        selectionMode = selecting, selected = t.path in selected,
                        favoriteOverride = t.path in favoritePaths,
                        onFavoriteChanged = { nowFavorite ->
                            favoritePaths = if (nowFavorite) favoritePaths + t.path else favoritePaths - t.path
                        },
                        onClick = { if (selecting) toggle() else onPlay(shown, i, false) },
                        onLongClick = { toggle() }
                    )
                }
            }
        }
    }

    if (showEdit && selected.size == 1) {
        val track = tracks.firstOrNull { it.path in selected }
        if (track != null) TrackMetadataEditorDialog(track, onDismiss = { showEdit = false }) { metadata ->
            onOp("Informações salvas no AURORA; tags MP3 atualizadas quando possível") {
                TrackMetadataStore.save(context, track.path, metadata)
                try { SpotifyBridge.updateFileTags(context, File(track.path), metadata) } catch (_: Exception) { }
            }
            showEdit = false
            selected = emptySet()
        }
    }

    duplicateGroups?.let { groups ->
        AlertDialog(
            onDismissRequest = { duplicateGroups = null },
            title = { Text("Arquivos duplicados") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    if (groups.isEmpty()) Text("Nenhum arquivo idêntico foi encontrado. A análise compara o conteúdo dos arquivos, não apenas o nome.")
                    else {
                        Text("${groups.size} grupo(s) de duplicatas. A remoção mantém a cópia modificada mais recentemente.", color = Muted)
                        groups.forEach { group ->
                            Spacer(Modifier.height(8.dp))
                            Text(group.files.first().name, fontWeight = FontWeight.SemiBold)
                            Text("${group.files.size} cópias", color = Muted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                if (groups.isNotEmpty()) TextButton(onClick = {
                    onOp("Cópias duplicadas removidas") { LibraryMaintenance.removeDuplicateCopies(context, groups, setOfNotNull(player.currentPath)) }
                    duplicateGroups = null
                }) { Text("Remover cópias extras", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { duplicateGroups = null }) { Text("Fechar") } }
        )
    }

    if (showPicker) PickPlaylistDialog(
        title = "Adicionar à playlist", playlists = playlists, exclude = null,
        onPick = { pl ->
            val paths = selected.toList()
            onOp("Adicionadas a “${pl.name}”") { Playlists.addTracks(context, pl.id, paths) }
            selected = emptySet(); showPicker = false
        },
        onCreate = { name ->
            val paths = selected.toList()
            onOp("Playlist “$name” criada") {
                val p = Playlists.create(context, name)
                Playlists.addTracks(context, p.id, paths)
            }
            selected = emptySet(); showPicker = false
        },
        onDismiss = { showPicker = false }
    )

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Apagar músicas?") },
        text = { Text("${selected.size} música(s) serão removidas do aparelho e de todas as playlists.") },
        confirmButton = {
            TextButton(onClick = {
                val paths = selected.toList()
                onOp("Músicas apagadas") { paths.forEach { File(it).delete() } }
                selected = emptySet(); confirmDelete = false
            }) { Text("Apagar", color = Danger) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } }
    )
}

// ───────────────────────────── Aba Playlists ─────────────────────────────

@Composable
private fun PlaylistsTab(
    tracks: List<Track>, playlists: List<Playlist>, player: PlayerUi,
    onPlay: PlayFn, onOp: RunOp
) {
    val context = LocalContext.current
    var openId by remember { mutableStateOf<String?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var showSmartCreate by remember { mutableStateOf(false) }

    val open = playlists.firstOrNull { it.id == openId }
    if (open != null) {
        PlaylistDetail(open, tracks, playlists, player, onBack = { openId = null }, onPlay = onPlay, onOp = onOp)
        return
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Suas playlists", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { showSmartCreate = true }) { Icon(Icons.Rounded.AutoAwesome, null); Text("Automática") }
            Button(onClick = { showCreate = true }, shape = RoundedCornerShape(14.dp)) {
                Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(4.dp)); Text("Nova")
            }
        }
        Spacer(Modifier.height(12.dp))
        if (playlists.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.QueueMusic, null, tint = Muted, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(12.dp))
                Text("Nenhuma playlist ainda", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Playlists baixadas viram playlists aqui automaticamente. Você também pode criar uma e adicionar músicas segurando-as na Biblioteca.",
                    color = Muted, textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(playlists, key = { it.id }) { pl ->
                    val count = Playlists.resolvedPaths(context, pl, tracks).size
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel)
                            .clickable { openId = pl.id }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(48.dp).background(Color(0xFF29243D), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                            if (pl.coverPath != null) CoverThumb(pl.coverPath, Modifier.fillMaxSize())
                            else Icon(Icons.Rounded.QueueMusic, null, tint = Accent)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(pl.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (count == 1) "1 música" else "$count músicas", color = Muted, style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
                    }
                }
            }
        }
    }

    if (showCreate) NameDialog(
        title = "Nova playlist", initial = "",
        onConfirm = { name -> onOp("Playlist criada") { Playlists.create(context, name) }; showCreate = false },
        onDismiss = { showCreate = false }
    )

    if (showSmartCreate) SmartPlaylistDialog(
        tracks = tracks,
        onDismiss = { showSmartCreate = false },
        onCreate = { name, rule, query ->
            onOp("Playlist automática criada") { Playlists.createSmart(context, name, rule, query) }
            showSmartCreate = false
        }
    )
}

@Composable
private fun SmartPlaylistDialog(
    tracks: List<Track>, onDismiss: () -> Unit,
    onCreate: (String, String, String) -> Unit
) {
    var name by remember { mutableStateOf("Minhas favoritas") }
    var rule by remember { mutableStateOf("favorites") }
    var query by remember { mutableStateOf("") }
    val genres = tracks.map { it.genre }.filter { it.isNotBlank() }.distinct().sorted()
    val artists = tracks.map { it.artist }.filter { it.isNotBlank() }.distinct().sorted()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nova playlist automática") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Nome") }, singleLine = true)
                listOf("favorites" to "Músicas curtidas", "recent" to "Adicionadas recentemente", "most_played" to "Mais ouvidas", "artist" to "Por artista", "genre" to "Por gênero").forEach { (value, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { rule = value }) {
                        RadioButton(selected = rule == value, onClick = { rule = value })
                        Text(label)
                    }
                }
                if (rule == "artist" || rule == "genre") {
                    var expanded by remember { mutableStateOf(false) }
                    val options = if (rule == "artist") artists else genres
                    Box {
                        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(query.ifBlank { if (rule == "artist") "Escolher artista" else "Escolher gênero" })
                        }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            options.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { query = option; expanded = false }) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank() && (rule !in setOf("artist", "genre") || query.isNotBlank()), onClick = { onCreate(name.trim(), rule, query) }) { Text("Criar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

@Composable
private fun PlaylistDetail(
    pl: Playlist, allTracks: List<Track>, playlists: List<Playlist>, player: PlayerUi,
    onBack: () -> Unit, onPlay: PlayFn, onOp: RunOp
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val byPath = remember(allTracks) { allTracks.associateBy { it.path } }
    val resolvedPaths = remember(pl, allTracks) { Playlists.resolvedPaths(context, pl, allTracks) }
    val items = remember(pl, byPath, resolvedPaths) { resolvedPaths.mapNotNull { byPath[it] } }
    val isSmart = pl.smartRule != null
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val saved = copyPlaylistCover(context, uri, pl.id)
            if (saved != null) onOp("Capa da playlist atualizada") { Playlists.setCover(context, pl.id, saved) }
        }
    }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var picker by remember { mutableStateOf<String?>(null) } // "move" ou "add"
    var showRename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmShare by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()

    BackHandler(enabled = selecting) { selected = emptySet() }
    BackHandler(enabled = !selecting) { onBack() }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Voltar") }
            Box(Modifier.size(46.dp).clip(RoundedCornerShape(10.dp)).clickable { coverPicker.launch("image/*") }) {
                if (pl.coverPath != null) CoverThumb(pl.coverPath, Modifier.fillMaxSize()) else Icon(Icons.Rounded.QueueMusic, null, tint = Accent, modifier = Modifier.align(Alignment.Center))
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(pl.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text((if (items.size == 1) "1 música" else "${items.size} músicas") + if (isSmart) " · automática" else "", color = Muted, style = MaterialTheme.typography.bodySmall)
                var listenedMs by remember(pl.id, resolvedPaths) { mutableLongStateOf(PlaybackStats.totalMs(context, resolvedPaths)) }
                LaunchedEffect(pl.id) {
                    while (true) {
                        listenedMs = PlaybackStats.totalMs(context, resolvedPaths)
                        delay(5_000L)
                    }
                }
                Text("Ouvida por ${PlaybackStats.formatDuration(listenedMs)}", color = Accent, style = MaterialTheme.typography.labelSmall)
            }
            IconButton(onClick = { confirmShare = true }) {
                Icon(Icons.Rounded.Share, "Compartilhar playlist", tint = Muted)
            }
            IconButton(onClick = { coverPicker.launch("image/*") }) { Icon(Icons.Rounded.Image, "Alterar capa", tint = Muted) }
            IconButton(onClick = { showRename = true }) { Icon(Icons.Rounded.Edit, "Renomear", tint = Muted) }
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Rounded.Delete, "Excluir playlist", tint = Muted) }
        }
        Spacer(Modifier.height(8.dp))

        if (selecting) {
            SelectionBar(
                count = selected.size,
                onClose = { selected = emptySet() },
                onSelectAll = { selected = items.map { it.path }.toSet() }
            ) {
                IconButton(onClick = {
                    val paths = selected.toList()
                    onOp("Ordem atualizada") { Playlists.shiftTracks(context, pl.id, paths, -1) }
                }) { Icon(Icons.Rounded.ArrowUpward, "Mover para cima") }
                IconButton(onClick = {
                    val paths = selected.toList()
                    onOp("Ordem atualizada") { Playlists.shiftTracks(context, pl.id, paths, 1) }
                }) { Icon(Icons.Rounded.ArrowDownward, "Mover para baixo") }
                IconButton(onClick = { picker = "move" }) { Icon(Icons.Rounded.DriveFileMove, "Mover para outra playlist") }
                IconButton(onClick = { picker = "add" }) { Icon(Icons.Rounded.PlaylistAdd, "Adicionar a outra playlist") }
                IconButton(onClick = {
                    val paths = selected.toList()
                    onOp("Removidas da playlist") { Playlists.removeTracks(context, pl.id, paths) }
                    selected = emptySet()
                }) { Icon(Icons.Rounded.RemoveCircleOutline, "Remover da playlist", tint = Danger) }
            }
        } else {
            PlayButtons(enabled = items.isNotEmpty(), onPlay = { onPlay(items, 0, false) }, onShuffle = { onPlay(items, 0, true) })
        }
        Spacer(Modifier.height(10.dp))

        if (items.isEmpty()) {
            Text(
                "Playlist vazia. Na aba Biblioteca, segure uma música e toque em “Adicionar à playlist”.",
                color = Muted, modifier = Modifier.padding(top = 16.dp)
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(items.size, key = { items[it].path }) { i ->
                    val t = items[i]
                    val toggle = { selected = if (t.path in selected) selected - t.path else selected + t.path }
                    TrackRow(
                        t, current = player.currentPath == t.path, playing = player.isPlaying,
                        selectionMode = selecting, selected = t.path in selected,
                        onClick = { if (selecting) toggle() else onPlay(items, i, false) },
                        onLongClick = if (isSmart) null else ({ toggle() })
                    )
                }
            }
        }
    }


    if (confirmShare) AlertDialog(
        onDismissRequest = { confirmShare = false },
        title = { Text("Compartilhar playlist inteira?") },
        text = { Text("O AURORA vai criar um arquivo ZIP com as músicas locais, a lista M3U e a capa. Compartilhe somente arquivos que você criou ou tem autorização para redistribuir.") },
        confirmButton = {
            TextButton(onClick = {
                confirmShare = false
                scope.launch {
                    try {
                        val shareable = pl.copy(trackPaths = resolvedPaths)
                        val zip = withContext(Dispatchers.IO) { PlaylistSharing.createZip(context, shareable, allTracks) }
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", zip)
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, pl.name)
                            putExtra(Intent.EXTRA_TEXT, "Playlist ${pl.name} — ${items.size} faixas")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            clipData = android.content.ClipData.newUri(context.contentResolver, pl.name, uri)
                        }
                        context.startActivity(Intent.createChooser(intent, "Compartilhar playlist"))
                    } catch (error: Exception) {
                        android.widget.Toast.makeText(context, "Não foi possível preparar a playlist: ${error.message ?: "erro"}", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }) { Text("Continuar") }
        },
        dismissButton = { TextButton(onClick = { confirmShare = false }) { Text("Cancelar") } }
    )

    picker?.let { mode ->
        val moving = mode == "move"
        PickPlaylistDialog(
            title = if (moving) "Mover para…" else "Adicionar à playlist…",
            playlists = playlists, exclude = pl.id,
            onPick = { target ->
                val paths = selected.toList()
                if (moving) onOp("Movidas para “${target.name}”") { Playlists.moveTracks(context, pl.id, target.id, paths) }
                else onOp("Adicionadas a “${target.name}”") { Playlists.addTracks(context, target.id, paths) }
                selected = emptySet(); picker = null
            },
            onCreate = { name ->
                val paths = selected.toList()
                onOp("Playlist “$name” criada") {
                    val p = Playlists.create(context, name)
                    if (moving) Playlists.moveTracks(context, pl.id, p.id, paths) else Playlists.addTracks(context, p.id, paths)
                }
                selected = emptySet(); picker = null
            },
            onDismiss = { picker = null }
        )
    }

    if (showRename) NameDialog(
        title = "Renomear playlist", initial = pl.name,
        onConfirm = { name -> onOp(null) { Playlists.rename(context, pl.id, name) }; showRename = false },
        onDismiss = { showRename = false }
    )

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Excluir playlist?") },
        text = { Text("A playlist “${pl.name}” será excluída. As músicas continuam na Biblioteca.") },
        confirmButton = {
            TextButton(onClick = {
                onOp("Playlist excluída") { Playlists.delete(context, pl.id) }
                confirmDelete = false
                onBack()
            }) { Text("Excluir", color = Danger) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } }
    )
}

// ───────────────────────────── Componentes compartilhados ─────────────────────────────

@Composable
private fun PlayButtons(enabled: Boolean, onPlay: () -> Unit, onShuffle: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = onPlay, enabled = enabled, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
            Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Tocar tudo")
        }
        OutlinedButton(onClick = onShuffle, enabled = enabled, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
            Icon(Icons.Rounded.Shuffle, null); Spacer(Modifier.width(6.dp)); Text("Aleatório")
        }
    }
}

@Composable
private fun SelectionBar(count: Int, onClose: () -> Unit, onSelectAll: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PanelHi).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Cancelar seleção") }
        Text(if (count == 1) "1 selecionada" else "$count selecionadas", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        IconButton(onClick = onSelectAll) { Icon(Icons.Rounded.SelectAll, "Selecionar tudo") }
        actions()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrackRow(
    track: Track, current: Boolean, playing: Boolean, onClick: () -> Unit,
    selectionMode: Boolean = false, selected: Boolean = false, onLongClick: (() -> Unit)? = null,
    favoriteOverride: Boolean? = null, onFavoriteChanged: ((Boolean) -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (selected) PanelHi else Panel)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selectionMode) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                Checkbox(checked = selected, onCheckedChange = null)
            }
        } else {
            Box(Modifier.size(48.dp).background(Color(0xFF29243D), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                if (track.coverPath != null) CoverThumb(track.coverPath, Modifier.fillMaxSize())
                else Icon(if (current && playing) Icons.Rounded.GraphicEq else Icons.Rounded.MusicNote, null, tint = Accent)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (current) Accent else OnAuroraSurface
            )
            Text(
                listOf(track.artist, track.album.takeIf { it.isNotBlank() }, formatTime(track.durationMs)).filterNotNull().joinToString(" · "), color = Muted,
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (!selectionMode) {
            val context = LocalContext.current
            var storedLiked by remember(track.path) { mutableStateOf(Library.isFavorite(context, track.path)) }
            val liked = favoriteOverride ?: storedLiked
            IconButton(onClick = {
                val nowFavorite = Library.toggleFavorite(context, track.path)
                storedLiked = nowFavorite
                onFavoriteChanged?.invoke(nowFavorite)
            }) {
                Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = if (liked) "Descurtir música" else "Curtir música",
                    tint = if (liked) Color(0xFFFF6B8A) else Muted)
            }
            IconButton(onClick = { shareTrack(context, track) }) {
                Icon(Icons.Rounded.Share, contentDescription = "Compartilhar música", tint = Muted)
            }
        }
    }
}

private fun copyPlaylistCover(context: Context, uri: Uri, playlistId: String): String? {
    return try {
        val dir = File(context.filesDir, "playlist_covers").apply { mkdirs() }
        val mime = context.contentResolver.getType(uri)
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            ?.lowercase()?.takeIf { it in setOf("jpg", "jpeg", "png", "webp") } ?: "jpg"
        val output = File(dir, "$playlistId.$extension")
        val input = context.contentResolver.openInputStream(uri) ?: return null
        input.use { source -> output.outputStream().use { source.copyTo(it) } }
        if (output.length() > 0L) output.absolutePath else null
    } catch (_: Exception) { null }
}

@Composable
private fun CoverThumb(path: String?, modifier: Modifier = Modifier) {
    val bitmap = remember(path) {
        path?.let {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(it, bounds)
            val sample = maxOf(1, minOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1) / 512)
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(it, options)?.asImageBitmap()
        }
    }
    if (bitmap != null) {
        Image(bitmap = bitmap, contentDescription = "Capa", modifier = modifier.clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
    } else {
        Box(modifier, contentAlignment = Alignment.Center) { Icon(Icons.Rounded.MusicNote, null, tint = Accent) }
    }
}

@Composable
private fun TrackMetadataEditorDialog(
    track: Track,
    onDismiss: () -> Unit,
    onSave: (TrackMetadataStore.Override) -> Unit
) {
    val context = LocalContext.current
    val existing = remember(track.path) { TrackMetadataStore.get(context, track.path) }
    var title by remember(track.path) { mutableStateOf(existing?.title?.takeIf { it.isNotBlank() } ?: track.title) }
    var artist by remember(track.path) { mutableStateOf(existing?.artist?.takeIf { it.isNotBlank() } ?: track.artist) }
    var album by remember(track.path) { mutableStateOf(existing?.album?.takeIf { it.isNotBlank() } ?: track.album) }
    var genre by remember(track.path) { mutableStateOf(existing?.genre?.takeIf { it.isNotBlank() } ?: track.genre) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editar informações") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Título") }, singleLine = true)
                OutlinedTextField(artist, { artist = it }, label = { Text("Artista") }, singleLine = true)
                OutlinedTextField(album, { album = it }, label = { Text("Álbum") }, singleLine = true)
                OutlinedTextField(genre, { genre = it }, label = { Text("Gênero") }, singleLine = true)
                Text("As alterações ficam salvas no AURORA para todos os formatos. Em MP3, o app também tenta atualizar as tags internas; se o formato ou arquivo não permitir, os dados continuam corretos dentro do AURORA.", color = Muted, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = title.isNotBlank(), onClick = { onSave(TrackMetadataStore.Override(title, artist, album, genre)) }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

private fun shareTrack(context: Context, track: Track) {
    try {
        val file = File(track.path)
        if (!file.exists()) return
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, track.title)
            putExtra(Intent.EXTRA_TEXT, "${track.title} — ${track.artist}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = android.content.ClipData.newUri(context.contentResolver, track.title, uri)
        }
        context.startActivity(Intent.createChooser(intent, "Compartilhar música"))
    } catch (_: Exception) {
        val fallback = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "${track.title} — ${track.artist}")
        }
        context.startActivity(Intent.createChooser(fallback, "Compartilhar música"))
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name, onValueChange = { name = it },
                singleLine = true, placeholder = { Text("Nome da playlist") },
                shape = RoundedCornerShape(14.dp)
            )
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onConfirm(name.trim()) }) { Text("Salvar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

@Composable
private fun PickPlaylistDialog(
    title: String, playlists: List<Playlist>, exclude: String?,
    onPick: (Playlist) -> Unit, onCreate: (String) -> Unit, onDismiss: () -> Unit
) {
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    val options = playlists.filter { it.id != exclude }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            if (creating) {
                OutlinedTextField(
                    value = newName, onValueChange = { newName = it },
                    singleLine = true, placeholder = { Text("Nome da nova playlist") },
                    shape = RoundedCornerShape(14.dp)
                )
            } else {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { creating = true }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Add, null, tint = Accent)
                        Spacer(Modifier.width(12.dp))
                        Text("Nova playlist…", color = Accent, fontWeight = FontWeight.SemiBold)
                    }
                    options.forEach { pl ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(pl) }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.QueueMusic, null, tint = Muted)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(pl.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (pl.smartRule != null) "Playlist inteligente" else "${pl.trackPaths.size} músicas", color = Muted, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (creating) TextButton(enabled = newName.isNotBlank(), onClick = { onCreate(newName.trim()) }) { Text("Criar e usar") }
        },
        dismissButton = {
            TextButton(onClick = { if (creating) creating = false else onDismiss() }) { Text(if (creating) "Voltar" else "Cancelar") }
        }
    )
}

// ───────────────────────────── Player ─────────────────────────────

@Composable
private fun rememberPosition(): State<Long> {
    val pos = remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            pos.value = PlaybackClient.position()
            delay(400)
        }
    }
    return pos
}

@Composable
private fun MiniPlayer(p: PlayerUi, onOpen: () -> Unit) {
    val pos by rememberPosition()
    Column(Modifier.fillMaxWidth().background(PanelHi).clickable(onClick = onOpen)) {
        LinearProgressIndicator(
            progress = { if (p.durationMs > 0) (pos.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f },
            modifier = Modifier.fillMaxWidth().height(2.dp), trackColor = Color.Transparent
        )
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(p.artist, color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { PlaybackClient.previous() }) { Icon(Icons.Rounded.SkipPrevious, "Anterior") }
            IconButton(onClick = { PlaybackClient.togglePlay() }) {
                Icon(if (p.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (p.isPlaying) "Pausar" else "Tocar", tint = Accent)
            }
            IconButton(onClick = { PlaybackClient.next() }) { Icon(Icons.Rounded.SkipNext, "Próxima") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FullPlayer(
    p: PlayerUi,
    tracks: List<Track>,
    onDismiss: () -> Unit,
    onChooseLyrics: () -> Unit
) {
    val context = LocalContext.current
    val pos by rememberPosition()
    var drag by remember { mutableStateOf<Float?>(null) }
    var showQueue by remember { mutableStateOf(false) }
    var showEqualizer by remember { mutableStateOf(false) }
    var showTimer by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }
    var eqEnabled by remember { mutableStateOf(context.getSharedPreferences("aurora_player", Context.MODE_PRIVATE).getBoolean("eq_enabled", false)) }
    val eqLevels = remember { (0..4).map { context.getSharedPreferences("aurora_player", Context.MODE_PRIVATE).getInt("eq_$it", 0) } }
    val currentTrack = tracks.firstOrNull { it.path == p.currentPath }
    val lyricLine = p.currentPath?.let { LyricsStore.currentLine(context, it, pos) }
    val dur = p.durationMs.coerceAtLeast(1L)
    val fraction = drag ?: (pos.toFloat() / dur).coerceIn(0f, 1f)

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Panel) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.size(180.dp).background(Color(0xFF29243D), RoundedCornerShape(24.dp)), contentAlignment = Alignment.Center) {
                if (currentTrack?.coverPath != null) CoverThumb(currentTrack.coverPath, Modifier.fillMaxSize())
                else Icon(Icons.Rounded.MusicNote, null, tint = Accent, modifier = Modifier.size(80.dp))
            }
            Spacer(Modifier.height(20.dp))
            Text(p.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            Text(p.artist, color = Muted)
            if (lyricLine != null) {
                Spacer(Modifier.height(12.dp))
                Text(lyricLine, color = Accent, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
            } else {
                Text("Letras locais LRC: importe um arquivo para esta faixa.", color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onChooseLyrics) { Icon(Icons.Rounded.Subtitles, null); Text("Importar letras") }
                TextButton(enabled = p.currentPath?.let { LyricsStore.content(context, it) != null } == true, onClick = { showLyrics = true }) { Text("Ver letras") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { showQueue = true }) { Icon(Icons.Rounded.QueueMusic, null); Text("Fila (${p.queue.size})") }
                TextButton(onClick = { showEqualizer = true }) { Icon(Icons.Rounded.Equalizer, null); Text("Equalizador") }
                TextButton(onClick = { showTimer = true }) { Icon(Icons.Rounded.Timer, null); Text("Temporizador") }
            }
            Slider(
                value = fraction,
                onValueChange = { drag = it },
                onValueChangeFinished = {
                    drag?.let { PlaybackClient.seekTo((it * dur).toLong()) }
                    drag = null
                }
            )
            Row(Modifier.fillMaxWidth()) {
                Text(formatTime((fraction * dur).toLong()), color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Text(formatTime(p.durationMs), color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { PlaybackClient.toggleShuffle() }) {
                    Icon(Icons.Rounded.Shuffle, "Aleatório", tint = if (p.shuffle) Accent else Muted)
                }
                IconButton(onClick = { PlaybackClient.previous() }) { Icon(Icons.Rounded.SkipPrevious, "Anterior", modifier = Modifier.size(36.dp)) }
                FilledIconButton(onClick = { PlaybackClient.togglePlay() }, modifier = Modifier.size(64.dp), shape = CircleShape) {
                    Icon(if (p.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (p.isPlaying) "Pausar" else "Tocar", modifier = Modifier.size(36.dp))
                }
                IconButton(onClick = { PlaybackClient.next() }) { Icon(Icons.Rounded.SkipNext, "Próxima", modifier = Modifier.size(36.dp)) }
                IconButton(onClick = { PlaybackClient.cycleRepeat() }) {
                    Icon(
                        if (p.repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        "Repetir", tint = if (p.repeatMode != Player.REPEAT_MODE_OFF) Accent else Muted
                    )
                }
            }
        }
    }

    if (showLyrics && p.currentPath != null) LyricsDialog(
        trackPath = p.currentPath,
        positionMs = pos,
        onDismiss = { showLyrics = false }
    )
    if (showQueue) QueueDialog(p, onDismiss = { showQueue = false })
    if (showEqualizer) EqualizerDialog(
        enabled = eqEnabled,
        levels = eqLevels,
        onEnabled = { enabled -> eqEnabled = enabled; PlaybackClient.setEqualizerEnabled(context, enabled) },
        onBand = { index, value -> PlaybackClient.setEqualizerBand(context, index, value) },
        onDismiss = { showEqualizer = false }
    )
    if (showTimer) SleepTimerDialog(
        onSet = { minutes -> PlaybackClient.setSleepTimer(context, minutes); showTimer = false },
        onCancel = { PlaybackClient.cancelSleepTimer(context); showTimer = false },
        onDismiss = { showTimer = false }
    )
}

@Composable
private fun QueueDialog(p: PlayerUi, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Fila de reprodução") },
        text = {
            if (p.queue.isEmpty()) Text("A fila está vazia.") else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(p.queue.size, key = { p.queue[it].path + it }) { index ->
                    val entry = p.queue[index]
                    Row(Modifier.fillMaxWidth().clickable { PlaybackClient.playQueueItem(index) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.title.ifBlank { File(entry.path).nameWithoutExtension }, color = if (index == p.queueIndex) Accent else OnAuroraSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(entry.artist + if (index == p.queueIndex) " · Tocando" else "", color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(enabled = index > 0, onClick = { PlaybackClient.moveQueueItem(index, index - 1) }) { Icon(Icons.Rounded.ArrowUpward, "Mover acima") }
                        IconButton(enabled = index < p.queue.lastIndex, onClick = { PlaybackClient.moveQueueItem(index, index + 1) }) { Icon(Icons.Rounded.ArrowDownward, "Mover abaixo") }
                        IconButton(onClick = { PlaybackClient.removeQueueItem(index) }) { Icon(Icons.Rounded.Close, "Remover da fila", tint = Danger) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } }
    )
}

@Composable
private fun EqualizerDialog(
    enabled: Boolean, levels: List<Int>, onEnabled: (Boolean) -> Unit,
    onBand: (Int, Int) -> Unit, onDismiss: () -> Unit
) {
    val bandValues = remember { mutableStateListOf<Int>().apply { addAll((0 until 5).map { levels.getOrElse(it) { 0 } }) } }
    var presetMenu by remember { mutableStateOf(false) }
    val presets = listOf(
        "Personalizado" to null,
        "Neutro" to listOf(0, 0, 0, 0, 0),
        "Graves" to listOf(650, 400, 100, 0, -100),
        "Voz" to listOf(-250, 100, 500, 350, 50),
        "Agudos" to listOf(-100, 0, 150, 450, 650),
        "Clássico" to listOf(300, 200, 0, 200, 350)
    )
    var preset by remember { mutableStateOf("Personalizado") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Equalizador") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Ativar equalizador", modifier = Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = onEnabled)
                }
                Box {
                    OutlinedButton(onClick = { presetMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Predefinição: $preset")
                    }
                    DropdownMenu(expanded = presetMenu, onDismissRequest = { presetMenu = false }) {
                        presets.forEach { (name, values) ->
                            DropdownMenuItem(text = { Text(name) }, onClick = {
                                preset = name
                                values?.forEachIndexed { index, level ->
                                    bandValues[index] = level
                                    onBand(index, level)
                                }
                                presetMenu = false
                            })
                        }
                    }
                }
                listOf("Graves", "Médio-graves", "Médios", "Médio-agudos", "Agudos").forEachIndexed { index, label ->
                    Text("$label · ${bandValues[index]} mB", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = bandValues[index].toFloat(),
                        onValueChange = { value -> bandValues[index] = value.toInt(); preset = "Personalizado" },
                        valueRange = -1500f..1500f,
                        onValueChangeFinished = { onBand(index, bandValues[index]) },
                        enabled = enabled
                    )
                }
                Text("Os controles usam as bandas disponíveis no efeito de áudio do aparelho; alguns modelos podem limitar o ajuste.", color = Muted, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } }
    )
}

@Composable
private fun LyricsDialog(trackPath: String, positionMs: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val content = remember(trackPath) { LyricsStore.content(context, trackPath).orEmpty() }
    val timed = remember(content) { LyricsStore.linesFromText(content) }
    val staticLines = remember(content) { content.lineSequence().map(String::trim).filter { it.isNotEmpty() }.toList() }
    val currentTimedIndex = timed.indexOfLast { it.timeMs <= positionMs }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Letras da música") },
        text = {
            if (timed.isNotEmpty()) {
                LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(timed.size) { index ->
                        Text(timed[index].text, color = if (index == currentTimedIndex) Accent else OnAuroraSurface,
                            fontWeight = if (index == currentTimedIndex) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            } else {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    staticLines.forEach { Text(it, color = OnAuroraSurface) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } }
    )
}

@Composable
private fun SleepTimerDialog(onSet: (Int) -> Unit, onCancel: () -> Unit, onDismiss: () -> Unit) {
    var minutes by remember { mutableStateOf("30") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Temporizador") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pausar a reprodução depois de quantos minutos?")
                OutlinedTextField(minutes, { value -> minutes = value.filter(Char::isDigit).take(3) }, label = { Text("Minutos (1 a 720)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(enabled = (minutes.toIntOrNull() ?: 0) in 1..720, onClick = { onSet(minutes.toInt()) }) { Text("Iniciar") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onCancel) { Text("Cancelar timer") }
                TextButton(onClick = onDismiss) { Text("Fechar") }
            }
        }
    )
}

// ───────────────────────────── Ajustes ─────────────────────────────

@Composable
private fun SettingsDialog(onDismiss: () -> Unit, onShowGuide: () -> Unit, onShowOpenSource: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var updating by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var fadeSeconds by remember {
        mutableIntStateOf((context.getSharedPreferences("aurora_player", Context.MODE_PRIVATE).getLong("fade_ms", 0L) / 1000L).toInt())
    }
    var savedFolder by remember {
        mutableStateOf(context.getSharedPreferences("aurora", Context.MODE_PRIVATE).getString("export_tree_uri", null)?.let(Uri::parse))
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) { }
            context.getSharedPreferences("aurora", Context.MODE_PRIVATE).edit().putString("export_tree_uri", uri.toString()).apply()
            savedFolder = uri
            scope.launch {
                result = try {
                    val (copied, failed) = withContext(Dispatchers.IO) { FolderExport.export(context, uri) }
                    "Exportação concluída: $copied arquivo(s) copiado(s), $failed falha(s). Playlists M3U salvas em Playlists."
                } catch (e: Exception) { "Falha ao exportar: ${e.message ?: "erro desconhecido"}" }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ajustes") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Aparência", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("dark" to "Escuro", "light" to "Claro", "system" to "Sistema").forEach { (value, label) ->
                        FilterChip(
                            selected = auroraThemeMode.value == value,
                            onClick = {
                                auroraThemeMode.value = value
                                context.getSharedPreferences("aurora", Context.MODE_PRIVATE).edit().putString("theme_mode", value).apply()
                            },
                            label = { Text(label) }
                        )
                    }
                }
                Text("Cor de destaque", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf(0xFF9B7BFF.toInt() to "Violeta", 0xFF25A9A0.toInt() to "Turquesa", 0xFFE08B45.toInt() to "Âmbar", 0xFFE05A83.toInt() to "Rosa").forEach { (argb, label) ->
                        FilterChip(
                            selected = auroraAccent.intValue == argb,
                            onClick = {
                                auroraAccent.intValue = argb
                                context.getSharedPreferences("aurora", Context.MODE_PRIVATE).edit().putInt("accent_color", argb).apply()
                            },
                            label = { Text(label) }
                        )
                    }
                }
                HorizontalDivider()
                Text("Suas músicas ficam em:", fontWeight = FontWeight.SemiBold)
                Text(Library.dir(context).absolutePath, color = Muted, style = MaterialTheme.typography.bodySmall)
                Text(
                    "A pasta original é privada do app. Exporte uma cópia para uma pasta pública para abrir os arquivos no gerenciador e mantê-los fora do armazenamento privado do AURORA.",
                    color = Muted, style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(onClick = { folderPicker.launch(savedFolder) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.FolderOpen, null); Spacer(Modifier.width(6.dp)); Text("Exportar músicas e subpastas")
                }
                savedFolder?.let { folder ->
                    OutlinedButton(onClick = {
                        result = if (FolderExport.openFolder(context, folder)) "Abrindo a pasta exportada…" else "Este gerenciador de arquivos não aceita abrir a pasta diretamente. Abra-a pelo seletor de arquivos do Android."
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Folder, null); Spacer(Modifier.width(6.dp)); Text("Abrir pasta exportada")
                    }
                }
                HorizontalDivider()
                Text("Transição entre faixas", fontWeight = FontWeight.SemiBold)
                Text("Fade gradual de saída e entrada (0 a 10 segundos). Não sobrepõe duas faixas; não é crossfade verdadeiro.", color = Muted, style = MaterialTheme.typography.bodySmall)
                Text(if (fadeSeconds == 0) "Desativado" else "$fadeSeconds s", color = Accent)
                Slider(value = fadeSeconds.toFloat(), onValueChange = { fadeSeconds = it.toInt() }, valueRange = 0f..10f, steps = 9, onValueChangeFinished = {
                    PlaybackClient.setFadeTransition(context, fadeSeconds * 1000L)
                })
                HorizontalDivider()
                Text("Motor de download", fontWeight = FontWeight.SemiBold)
                Text(
                    "O motor (yt-dlp) é atualizado sozinho a cada 12 horas. Se os downloads falharem, force a atualização aqui.",
                    color = Muted, style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(
                    enabled = !updating,
                    onClick = {
                        updating = true
                        result = null
                        scope.launch {
                            result = try {
                                val status = withContext(Dispatchers.IO) {
                                    Engine.updateIfNeeded(context, force = true)
                                }
                                "Atualização concluída${status?.let { " ($it)" } ?: ""}."
                            } catch (e: Exception) {
                                "Não foi possível atualizar: ${e.message ?: "erro desconhecido"}"
                            }
                            updating = false
                        }
                    }
                ) { Text(if (updating) "Atualizando…" else "Atualizar motor") }
                result?.let { Text(it, color = Accent, style = MaterialTheme.typography.bodySmall) }
                HorizontalDivider()
                TextButton(onClick = onShowOpenSource) { Text("Código aberto e licenças") }
                TextButton(onClick = onShowGuide) { Text("Ver o guia “Como usar” de novo") }
                Text(
                    "O AURORA não remove DRM nem contorna acesso restrito. Baixe apenas o que você tem direito de salvar.",
                    color = Muted, style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fechar") } }
    )
}
