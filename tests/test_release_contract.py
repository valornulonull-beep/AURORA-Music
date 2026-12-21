"""Static release-contract checks for AURORA 0.6.7-beta.

These tests verify that the Android source contains the integration points for
requested features. They are not a substitute for an Android/Compose build or
a test on a physical device.
"""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/com/aurora/music"
MAIN = (JAVA / "MainActivity.kt").read_text(encoding="utf-8")
WORKER = (JAVA / "AudioDownloadWorker.kt").read_text(encoding="utf-8")
SERVICE = (JAVA / "PlaybackService.kt").read_text(encoding="utf-8")
BRIDGE = (JAVA / "SpotifyBridge.kt").read_text(encoding="utf-8")
LIBRARY = (JAVA / "Library.kt").read_text(encoding="utf-8")
PLAYLISTS = (JAVA / "Playlists.kt").read_text(encoding="utf-8")
FEATURES = (JAVA / "MediaFeatureStore.kt").read_text(encoding="utf-8")
PYTHON = (ROOT / "app/src/main/python/aurora_spotdl.py").read_text(encoding="utf-8")
GRADLE = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")


class ReleaseContractTests(unittest.TestCase):
    def test_version_name_is_067_beta(self):
        self.assertIn('versionName = "0.6.7-beta"', GRADLE)
        self.assertIn("versionCode = 17", GRADLE)

    def test_playlist_track_preselection_is_explicit_and_applied(self):
        self.assertIn("ImportSelectionDialog", MAIN)
        self.assertIn('Text("Selecionar músicas")', MAIN)
        self.assertIn('addOption("--playlist-items"', WORKER)
        self.assertIn('"playlistIndices"', MAIN)
        self.assertIn("selectedPositions", WORKER)
        self.assertIn("if (selectedPositions.isNotEmpty())", WORKER)
        self.assertIn("position in selectedPositions", WORKER)
        self.assertIn("mesmo spotify_id", WORKER)

    def test_mobile_data_is_opt_in_and_wifi_only_by_default(self):
        self.assertIn('getBoolean("allow_mobile_data", false)', MAIN)
        self.assertIn("NetworkType.UNMETERED", MAIN)
        self.assertIn("NetworkType.CONNECTED", MAIN)

    def test_album_art_is_read_and_embedded_when_available(self):
        self.assertIn("retriever.embeddedPicture", LIBRARY)
        self.assertIn('addOption("--embed-thumbnail")', WORKER)
        self.assertIn('addOption("--convert-thumbnails", "jpg")', WORKER)
        self.assertIn('tags.add(APIC(', PYTHON)

    def test_custom_playlist_cover_is_persisted_and_shared(self):
        self.assertIn("fun setCover", PLAYLISTS)
        self.assertIn("coverPicker.launch", MAIN)
        self.assertIn('ZipEntry("cover.', FEATURES)

    def test_playlist_sharing_uses_zip_and_user_rights_warning(self):
        self.assertIn("PlaylistSharing.createZip", MAIN)
        self.assertIn('type = "application/zip"', MAIN)
        self.assertIn("autorização para redistribuir", MAIN)

    def test_export_copies_files_and_fileprovider_allows_shared_zip_cache(self):
        self.assertIn("FolderExport.export", MAIN)
        self.assertIn("playlists M3U", FEATURES)
        self.assertIn('StringBuilder("#EXTM3U\\n")', FEATURES)
        self.assertIn("DocumentsContract.buildDocumentUriUsingTree", FEATURES)
        paths = ET.parse(ROOT / "app/src/main/res/xml/file_paths.xml").getroot()
        self.assertTrue(any(node.tag.endswith("cache-path") and node.attrib.get("path") == "shared_playlists/" for node in paths))

    def test_queue_supports_add_play_reorder_and_remove(self):
        for token in ("addToQueue", "playQueueItem", "moveQueueItem", "removeQueueItem"):
            self.assertIn(token, SERVICE)
        self.assertIn('Text("Fila de reprodução")', MAIN)

    def test_equalizer_is_attached_to_media_audio_session(self):
        self.assertIn("onAudioSessionIdChanged", SERVICE)
        self.assertIn("Equalizer(0, sessionId)", SERVICE)
        self.assertIn("setEqualizerBand", SERVICE)
        self.assertIn('Text("Equalizador")', MAIN)

    def test_sleep_timer_is_scheduled_and_cancellable(self):
        self.assertIn("ACTION_SET_SLEEP_TIMER", SERVICE)
        self.assertIn("ACTION_CANCEL_SLEEP_TIMER", SERVICE)
        self.assertIn("setSleepTimer", MAIN)

    def test_fade_is_described_as_not_true_crossfade(self):
        self.assertIn("beginFade(1f, 0f", SERVICE)
        self.assertIn("beginFade(0f, 1f", SERVICE)
        self.assertIn("Não sobrepõe duas faixas; não é crossfade verdadeiro", MAIN)

    def test_favorites_and_playback_history_are_persisted(self):
        self.assertIn("toggleFavorite", LIBRARY)
        self.assertIn("recordHistory", SERVICE)
        self.assertIn('Text("Histórico")', MAIN)

    def test_theme_modes_and_accent_color_are_persisted(self):
        self.assertIn('"dark" to "Escuro"', MAIN)
        self.assertIn('"light" to "Claro"', MAIN)
        self.assertIn('"system" to "Sistema"', MAIN)
        self.assertIn('"accent_color"', MAIN)

    def test_library_search_filters_and_sorting_are_present(self):
        for token in ("selectedArtist", "selectedAlbum", "selectedGenre", "Maior duração", "Nome (A–Z)"):
            self.assertIn(token, MAIN)

    def test_smart_playlists_have_dynamic_rules(self):
        for rule in ('"favorites"', '"recent"', '"most_played"', '"artist"', '"genre"'):
            self.assertIn(rule, PLAYLISTS)
        self.assertIn("fun createSmart", PLAYLISTS)

    def test_duplicate_detection_uses_content_hash(self):
        self.assertIn("MessageDigest.getInstance(\"SHA-256\")", FEATURES)
        self.assertIn("fun removeDuplicateCopies", FEATURES)
        self.assertIn("preservePaths", FEATURES)
        self.assertIn("removeDuplicateCopies(context, groups, setOfNotNull(player.currentPath))", MAIN)

    def test_metadata_editor_saves_persistent_app_overrides(self):
        self.assertIn("TrackMetadataEditorDialog", MAIN)
        self.assertIn("TrackMetadataStore.save", MAIN)
        self.assertIn("SpotifyBridge.updateFileTags", MAIN)
        self.assertIn("def update_file_tags", PYTHON)
        self.assertIn("fun save(context: Context, path: String", FEATURES)

    def test_lyrics_import_and_lrc_timestamps_are_present(self):
        self.assertIn("LyricsStore.import", MAIN)
        self.assertIn("linesFromText", FEATURES)
        self.assertIn(r"\\[(\\d{1,2}):(\\d{2})", FEATURES)

    def test_media_notification_opens_player(self):
        self.assertIn("setSessionActivity(openPlayerPendingIntent)", SERVICE)
        self.assertIn("ACTION_OPEN_PLAYER", MAIN)

    def test_manifest_has_audio_settings_permission(self):
        manifest = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
        permissions = {node.attrib.get("{http://schemas.android.com/apk/res/android}name") for node in manifest if node.tag.endswith("uses-permission")}
        self.assertIn("android.permission.MODIFY_AUDIO_SETTINGS", permissions)

    def test_spotify_dependency_tree_uses_spotapi2_and_android_wreq(self):
        for token in (
            'install("spotapi==2.1.3")',
            'install("wreq==0.12.3+aurora1")',
            'install("ytmusicapi==1.12.4")',
            'install("requests==2.32.3")',
            'install("certifi==2026.10.19")',
            'install("charset-normalizer==3.4.4")',
            'install("idna==3.10")',
            'install("urllib3==2.5.0")',
            'version = "3.14"',
            'options("--find-links", "$projectDir/chaquopy-wheels")',
        ):
            self.assertIn(token, GRADLE)
        for legacy in ("spotipyFree", "curl_cffi", "pymongo", "redis", "pytz", "typing_extensions"):
            self.assertNotIn(legacy, GRADLE.lower())
        self.assertIn("SPOTIFY_REQUIRED_MODULES = (\"wreq\", \"spotapi\", \"ytmusicapi\", \"requests\", \"mutagen\")", PYTHON)
        self.assertIn("from spotapi import Catalogue", PYTHON)
        self.assertIn("async with catalogue_type() as catalogue", PYTHON)

    def test_spotify_downloads_use_bounded_parallelism_without_quality_loss(self):
        self.assertIn("Semaphore(2)", WORKER)
        self.assertIn("async(Dispatchers.IO)", WORKER)
        self.assertIn("awaitAll()", WORKER)
        self.assertIn("withPermit", WORKER)
        self.assertIn("if (downloadJobs.size >= 2)", WORKER)
        self.assertIn("downloadJobs.removeAt(0).await()", WORKER)
        self.assertIn('addOption("--audio-quality", "0")', WORKER)
        self.assertIn('addOption("--match-filter", "license ~= \'Creative Commons\'")', WORKER)
        self.assertIn('"$processId-track-${track.index}"', WORKER)

    def test_spotify_bridge_serializes_shared_python_runtime_calls(self):
        self.assertIn("private val spotifyCallsLock = Any()", BRIDGE)
        self.assertIn("synchronized(spotifyCallsLock)", BRIDGE)
        self.assertEqual(BRIDGE.count("synchronized(spotifyCallsLock)"), 4)

    def test_native_spotify_dependency_targets_arm64_and_x86_64(self):
        self.assertIn('abiFilters += listOf("arm64-v8a", "x86_64")', GRADLE)

    def test_default_download_filter_remains_enabled(self):
        self.assertIn('getBoolean("allow_any", false)', MAIN)
        self.assertIn('addOption("--match-filter", "license ~= \'Creative Commons\'")', WORKER)

    def test_youtube_bot_check_has_clear_message_and_keeps_explicit_fallback(self):
        self.assertIn("isYouTubeBotCheckError", MAIN)
        self.assertIn("formatImportPreviewError", MAIN)
        self.assertIn("O YouTube bloqueou a prévia", MAIN)
        self.assertIn("o AURORA não consegue concluí-la", MAIN)
        self.assertIn('Text("Importar link completo")', MAIN)
        self.assertIn("Você ainda pode tentar importar o link completo", MAIN)
        self.assertIn("Engine.updateIfNeeded(context)", MAIN)

    def test_build_config_requires_matching_python_and_prepares_wheels_early(self):
        build_script = (ROOT / "build_apk.sh").read_text(encoding="utf-8")
        building = (ROOT / "BUILDING.md").read_text(encoding="utf-8")
        self.assertIn('buildPython("python3.14")', GRADLE)
        self.assertIn('name.startsWith("generate") || name.startsWith("install")', GRADLE)
        self.assertIn("Python 3.14", building)
        self.assertIn("versionName", build_script)
        self.assertNotIn("AURORA_Music_v0.6.5", build_script)

    def test_spotify_preview_metadata_is_reused_by_worker(self):
        # Preview and download must use the same resolved public metadata snapshot.
        # This avoids a second Spotify request after the user has selected tracks.
        self.assertIn("spotifyPayload: String? = null", MAIN)
        self.assertIn('.put("spotifyPayload", spotifyPayload)', MAIN)
        self.assertIn("preview.spotifyPayload", MAIN)
        self.assertIn('selection.optString("spotifyPayload")', WORKER)
        self.assertIn("resolvedPayload ?: try", WORKER)

    def test_ytdlp_is_updated_before_playlist_preview_and_download(self):
        engine = (JAVA / "AuroraApp.kt").read_text(encoding="utf-8")
        self.assertIn("fun updateIfNeeded(context: Context, force: Boolean = false)", engine)
        self.assertIn("Engine.updateIfNeeded(context)", MAIN)
        self.assertIn("Engine.updateIfNeeded(applicationContext)", WORKER)
        self.assertIn("12 * 3600_000L", engine)
        self.assertIn("updateIfNeeded(context, force = true)", MAIN)


if __name__ == "__main__":
    unittest.main(verbosity=2)
