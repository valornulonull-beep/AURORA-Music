"""Offline tests for AURORA's public Spotify metadata adapter.

The tests use typed stand-ins for SpotAPI/YouTube Music. They do not contact
Spotify, access accounts, or download audio.
"""
import importlib.util
import json
import pathlib
import sys
import types
import unittest
from unittest.mock import patch

MODULE_PATH = pathlib.Path(__file__).parents[1] / "app" / "src" / "main" / "python" / "aurora_spotdl.py"
spec = importlib.util.spec_from_file_location("aurora_spotdl", MODULE_PATH)
aurora_spotdl = importlib.util.module_from_spec(spec)
assert spec.loader is not None
sys.modules[spec.name] = aurora_spotdl
spec.loader.exec_module(aurora_spotdl)


def ns(**kwargs):
    return types.SimpleNamespace(**kwargs)


def fake_track(track_id, title, artist="Artista de teste", duration_ms=120_000, uri=None):
    return ns(
        id=track_id,
        uri=uri or f"spotify:track:{track_id}",
        name=title,
        artists=ns(items=[ns(profile=ns(name=artist))]),
        first_artist=None,
        other_artists=None,
        album_of_track=ns(
            name="Álbum de teste",
            cover_art=ns(sources=[
                ns(url="https://example.test/small.jpg", width=64, height=64),
                ns(url="https://example.test/large.jpg", width=640, height=640),
            ]),
            date=ns(iso_string="2024-01-01", year=2024),
        ),
        duration=ns(total_milliseconds=duration_ms),
    )


class FakePublic:
    playlist = None
    entries = []
    track = None
    album = None
    tracks = []
    calls = []

    async def get_playlist(self, url):
        FakePublic.calls.append(("get_playlist", url))
        return FakePublic.playlist

    async def iter_playlist_items(self, url, limit=100):
        FakePublic.calls.append(("iter_playlist_items", url, limit))
        for entry in FakePublic.entries:
            yield entry

    async def get_track(self, url):
        FakePublic.calls.append(("get_track", url))
        return FakePublic.track

    async def get_album(self, url):
        FakePublic.calls.append(("get_album", url))
        return FakePublic.album

    async def get_tracks(self, uris):
        FakePublic.calls.append(("get_tracks", list(uris)))
        return FakePublic.tracks


class FakeCatalogue:
    async def __aenter__(self):
        return FakePublic()

    async def __aexit__(self, exc_type, exc, traceback):
        return False


class SpotifyAdapterTests(unittest.TestCase):
    def setUp(self):
        FakePublic.playlist = None
        FakePublic.entries = []
        FakePublic.track = None
        FakePublic.album = None
        FakePublic.tracks = []
        FakePublic.calls = []
        aurora_spotdl._spotify_catalogue = None
        aurora_spotdl._ytmusic = None

    def test_dependency_check_reports_exact_missing_module(self):
        checked = []

        def fake_importer(module_name):
            checked.append(module_name)
            if module_name == "wreq":
                raise ModuleNotFoundError("No module named 'wreq'")
            return types.ModuleType(module_name)

        with self.assertRaisesRegex(RuntimeError, "Dependência Spotify.*wreq"):
            aurora_spotdl.verify_spotify_dependencies(fake_importer)
        self.assertEqual(checked, ["wreq"])

    def test_dependency_check_accepts_required_modules(self):
        checked = []
        result = aurora_spotdl.verify_spotify_dependencies(
            lambda name: checked.append(name) or types.ModuleType(name)
        )
        self.assertEqual(result, ["wreq", "spotapi", "ytmusicapi", "requests", "mutagen"])
        self.assertEqual(result, checked)

    def test_playlist_preserves_order_repeated_tracks_and_original_positions(self):
        first = fake_track("same123", "Faixa repetida")
        second = fake_track("other456", "Faixa do meio")
        duplicate = fake_track("same123", "Faixa repetida")
        FakePublic.playlist = ns(
            name="Projeto Sola",
            total_count=3,
            images=ns(items=[ns(sources=[ns(url="https://example.test/playlist.jpg", width=300, height=300)])]),
        )
        FakePublic.entries = [
            ns(uid="occ-1", item=first),
            ns(uid="occ-2", item=second),
            ns(uid="occ-3", item=duplicate),
        ]
        with patch.object(aurora_spotdl, "_get_spotify_catalogue", return_value=FakeCatalogue):
            result = json.loads(aurora_spotdl.resolve_spotify("https://open.spotify.com/playlist/test123"))

        self.assertEqual(result["playlist_name"], "Projeto Sola")
        self.assertEqual(result["track_count"], 3)
        self.assertEqual([t["title"] for t in result["tracks"]], ["Faixa repetida", "Faixa do meio", "Faixa repetida"])
        self.assertEqual([t["list_position"] for t in result["tracks"]], [1, 2, 3])
        self.assertEqual([t["occurrence_id"] for t in result["tracks"]], ["occ-1", "occ-2", "occ-3"])
        self.assertTrue(all(t["cover_url"] == "https://example.test/large.jpg" for t in result["tracks"]))
        self.assertEqual(FakePublic.calls[1][2], 100)

    def test_non_track_items_keep_position_but_are_not_imported(self):
        FakePublic.playlist = ns(name="Podcast misto", total_count=2, images=ns(items=[]))
        FakePublic.entries = [
            ns(uid="episode", item=ns(uri="spotify:episode:abc")),
            ns(uid="track", item=fake_track("track123", "Faixa válida")),
        ]
        with patch.object(aurora_spotdl, "_get_spotify_catalogue", return_value=FakeCatalogue):
            result = json.loads(aurora_spotdl.resolve_spotify("https://open.spotify.com/playlist/test123"))
        self.assertEqual(result["track_count"], 1)
        self.assertEqual(result["tracks"][0]["list_position"], 2)

    def test_empty_playlist_raises_clear_error(self):
        FakePublic.playlist = ns(name="Vazia", total_count=0, images=ns(items=[]))
        FakePublic.entries = []
        with patch.object(aurora_spotdl, "_get_spotify_catalogue", return_value=FakeCatalogue):
            with self.assertRaisesRegex(RuntimeError, "não retornou músicas"):
                aurora_spotdl.resolve_spotify("https://open.spotify.com/playlist/test123")

    def test_track_url_resolves_single_track_metadata(self):
        FakePublic.track = fake_track("track999", "Música única", artist="Banda")
        with patch.object(aurora_spotdl, "_get_spotify_catalogue", return_value=FakeCatalogue):
            result = json.loads(aurora_spotdl.resolve_spotify("https://open.spotify.com/track/track999"))
        self.assertEqual(result["track_count"], 1)
        self.assertEqual(result["tracks"][0]["spotify_id"], "track999")
        self.assertEqual(result["tracks"][0]["artist"], "Banda")
        self.assertEqual(result["tracks"][0]["duration_seconds"], 120)

    def test_album_tracks_follow_album_order(self):
        a = fake_track("albumA", "Faixa A")
        b = fake_track("albumB", "Faixa B")
        # API returns details in a different order; adapter maps them back by URI.
        FakePublic.album = ns(
            name="Álbum completo",
            cover_art=ns(sources=[ns(url="https://example.test/album.jpg", width=600, height=600)]),
            tracks=ns(items=[
                ns(track=ns(uri=a.uri, track_number=1)),
                ns(track=ns(uri=b.uri, track_number=2)),
            ]),
        )
        FakePublic.tracks = [b, a]
        with patch.object(aurora_spotdl, "_get_spotify_catalogue", return_value=FakeCatalogue):
            result = json.loads(aurora_spotdl.resolve_spotify("https://open.spotify.com/album/album123"))
        self.assertEqual([t["title"] for t in result["tracks"]], ["Faixa A", "Faixa B"])
        self.assertEqual([t["list_position"] for t in result["tracks"]], [1, 2])

    def test_non_spotify_link_is_rejected_before_client_initialization(self):
        with patch.object(aurora_spotdl, "_get_spotify_catalogue") as client:
            with self.assertRaisesRegex(ValueError, "Spotify"):
                aurora_spotdl.resolve_spotify("https://example.com/playlist")
            client.assert_not_called()

    def test_unknown_spotify_resource_is_rejected(self):
        with patch.object(aurora_spotdl, "_get_spotify_catalogue", return_value=FakeCatalogue):
            with self.assertRaisesRegex(ValueError, "Use um link"):
                aurora_spotdl.resolve_spotify("https://open.spotify.com/artist/artist123")

    def test_ytmusic_match_scores_title_artist_and_duration(self):
        fake_yt = ns(search=lambda query, filter, limit: [
            {"videoId": "wrong", "title": "Outro louvor", "artists": [{"name": "Outro artista"}], "duration_seconds": 120},
            {"videoId": "right", "title": "Canção da esperança", "artists": [{"name": "Projeto Sola"}], "duration_seconds": 121},
        ])
        metadata = {
            "title": "Canção da esperança", "artist": "Projeto Sola", "duration_seconds": 120,
        }
        with patch.object(aurora_spotdl, "_get_ytmusic", return_value=fake_yt):
            match = aurora_spotdl.find_youtube_match(json.dumps(metadata))
        self.assertEqual(match, "https://music.youtube.com/watch?v=right")

    def test_ytmusic_match_rejects_weak_candidate(self):
        fake_yt = ns(search=lambda *args, **kwargs: [
            {"videoId": "weak", "title": "Faixa completamente diferente", "artists": [{"name": "Outro"}], "duration_seconds": 400},
        ])
        with patch.object(aurora_spotdl, "_get_ytmusic", return_value=fake_yt):
            match = aurora_spotdl.find_youtube_match(json.dumps({"title": "Minha música", "artist": "Meu artista"}))
        self.assertEqual(match, "")

    def test_safe_int_uses_fallback_for_invalid_values(self):
        self.assertEqual(aurora_spotdl._safe_int("12", 0), 12)
        self.assertEqual(aurora_spotdl._safe_int("x", 7), 7)
        self.assertEqual(aurora_spotdl._safe_int(None, 9), 9)

    def test_update_file_tags_preserves_only_requested_id3_fields(self):
        saved = {}

        class FakeTags:
            def delall(self, frame_id):
                saved.pop(frame_id, None)
            def add(self, frame):
                saved[frame.frame_id] = frame.text

        class FakeAudio:
            def __init__(self, _path):
                self.tags = FakeTags()
            def save(self, **_kwargs):
                saved["saved"] = True

        class FakeFrame:
            def __init__(self, encoding, text):
                self.text = text

        def frame_type(frame_id):
            return type(frame_id, (FakeFrame,), {"frame_id": frame_id})

        id3 = types.ModuleType("mutagen.id3")
        id3.TIT2 = frame_type("TIT2")
        id3.TPE1 = frame_type("TPE1")
        id3.TALB = frame_type("TALB")
        id3.TCON = frame_type("TCON")
        mp3 = types.ModuleType("mutagen.mp3")
        mp3.MP3 = FakeAudio
        mutagen = types.ModuleType("mutagen")
        mutagen.__path__ = []
        with patch.dict(sys.modules, {"mutagen": mutagen, "mutagen.id3": id3, "mutagen.mp3": mp3}):
            ok = aurora_spotdl.update_file_tags(
                "/tmp/fake.mp3",
                json.dumps({"title": "Novo título", "artist": "Artista", "album": "Álbum", "genre": "Gospel"}),
            )
        self.assertTrue(ok)
        self.assertEqual(saved["TIT2"], "Novo título")
        self.assertEqual(saved["TPE1"], "Artista")
        self.assertEqual(saved["TALB"], "Álbum")
        self.assertEqual(saved["TCON"], "Gospel")
        self.assertTrue(saved["saved"])

    def test_update_file_tags_returns_false_for_non_mp3(self):
        self.assertFalse(aurora_spotdl.update_file_tags("/tmp/audio.flac", "{}"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
