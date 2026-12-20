"""Spotify public-metadata resolver for AURORA Music.

Spotify is used only to read playlist/track metadata. AURORA never obtains audio
from Spotify: any media download is performed separately by yt-dlp and remains
subject to the app's Creative Commons filter and the user's rights.
"""
from __future__ import annotations

import difflib
import importlib
import json
import re
import threading
import unicodedata
from typing import Any

_spotify_catalogue = None
_ytmusic = None
_spotify_lock = threading.RLock()
_ytmusic_lock = threading.RLock()

# SpotAPI 2 uses wreq's Android ABI3 wheel instead of the older
# SpotipyFree -> SpotAPI 1 -> curl_cffi/CFFI/PyMongo/Redis dependency chain.
SPOTIFY_REQUIRED_MODULES = ("wreq", "spotapi", "ytmusicapi", "requests", "mutagen")


def verify_spotify_dependencies(importer=None) -> list[str]:
    """Import every runtime dependency and report the exact missing module."""
    load_module = importer or importlib.import_module
    loaded = []
    for module_name in SPOTIFY_REQUIRED_MODULES:
        try:
            load_module(module_name)
        except Exception as exc:
            detail = str(exc).strip() or exc.__class__.__name__
            raise RuntimeError(
                f"Dependência Spotify ausente ou incompatível: {module_name}. {detail}"
            ) from exc
        loaded.append(module_name)
    return loaded


def _get_spotify_catalogue():
    """Return SpotAPI's reusable async catalogue class after checking imports."""
    global _spotify_catalogue
    with _spotify_lock:
        if _spotify_catalogue is None:
            verify_spotify_dependencies()
            try:
                from spotapi import Catalogue
            except Exception as exc:
                raise RuntimeError(
                    "Não foi possível iniciar o leitor Spotify (SpotAPI): "
                    f"{exc.__class__.__name__}: {exc}"
                ) from exc
            _spotify_catalogue = Catalogue
        return _spotify_catalogue


def _get_ytmusic():
    global _ytmusic
    with _ytmusic_lock:
        if _ytmusic is None:
            try:
                from ytmusicapi import YTMusic
                _ytmusic = YTMusic()
            except Exception as exc:
                raise RuntimeError(
                    "Não foi possível iniciar a pesquisa do YouTube Music: "
                    f"{exc.__class__.__name__}: {exc}"
                ) from exc
        return _ytmusic


def _safe_int(value: Any, fallback: int = 0) -> int:
    try:
        return int(value) if value is not None else fallback
    except (TypeError, ValueError):
        return fallback


def _first_image_url(source_container: Any) -> str:
    """Extract the largest available image URL from SpotAPI's typed models."""
    sources = getattr(source_container, "sources", None) or []
    valid = [source for source in sources if str(getattr(source, "url", "")).startswith("https://")]
    if not valid:
        return ""
    valid.sort(
        key=lambda source: _safe_int(getattr(source, "width", None), 0)
        * _safe_int(getattr(source, "height", None), 0),
        reverse=True,
    )
    return str(getattr(valid[0], "url", ""))


def _playlist_image_url(playlist: Any) -> str:
    images = getattr(playlist, "images", None)
    items = getattr(images, "items", None) or []
    for item in items:
        url = _first_image_url(item)
        if url:
            return url
    return ""


def _artist_names(track: Any) -> list[str]:
    names: list[str] = []
    artists = getattr(track, "artists", None)
    for entry in getattr(artists, "items", None) or []:
        profile = getattr(entry, "profile", None)
        name = str(getattr(profile, "name", "") or "").strip()
        if name and name not in names:
            names.append(name)

    # TrackDetails uses first_artist / other_artists, while PlaylistTrack uses artists.
    for group_name in ("first_artist", "other_artists"):
        group = getattr(track, group_name, None)
        for entry in getattr(group, "items", None) or []:
            profile = getattr(entry, "profile", None)
            name = str(getattr(profile, "name", "") or "").strip()
            if name and name not in names:
                names.append(name)
    return names


def _track_metadata(track: Any, position: int, total: int, playlist_name: str,
                    fallback_cover: str = "", occurrence_id: str = "") -> dict[str, Any]:
    uri = str(getattr(track, "uri", "") or "")
    spotify_id = str(getattr(track, "id", "") or uri.rsplit(":", 1)[-1])
    title = str(getattr(track, "name", "") or "Faixa sem título").strip()
    artists = _artist_names(track)
    artist = ", ".join(artists) if artists else "Artista desconhecido"

    album_obj = getattr(track, "album_of_track", None)
    album = str(getattr(album_obj, "name", "") or "")
    cover = _first_image_url(getattr(album_obj, "cover_art", None)) or fallback_cover
    duration_obj = getattr(track, "duration", None)
    duration_ms = _safe_int(getattr(duration_obj, "total_milliseconds", None), 0)
    release_date = getattr(getattr(album_obj, "date", None), "iso_string", "") or ""
    if not release_date:
        release_date = str(getattr(getattr(album_obj, "date", None), "year", "") or "")

    return {
        "spotify_id": spotify_id,
        "spotify_uri": uri,
        "spotify_url": f"https://open.spotify.com/track/{spotify_id}" if spotify_id else "",
        "title": title,
        "name": title,
        "artist": artist,
        "artists": artists,
        "album": album,
        "album_name": album,
        "cover_url": cover,
        "date": str(release_date),
        "list_name": playlist_name,
        "list_position": position,
        "list_length": total,
        "duration_seconds": round(duration_ms / 1000) if duration_ms else 0,
        "duration_ms": duration_ms,
        "occurrence_id": occurrence_id,
    }


def _validate_spotify_url(url: str) -> str:
    if not isinstance(url, str) or "spotify" not in url.lower():
        raise ValueError("Informe um link válido do Spotify.")

    value = url.strip()
    if "spotify.link" in value.lower():
        import requests
        response = requests.get(
            value, allow_redirects=True, timeout=15,
            headers={"User-Agent": "Mozilla/5.0 (Linux; Android 14) AURORA-Music"},
        )
        response.raise_for_status()
        value = response.url

    lower = value.lower()
    valid = (
        lower.startswith("https://open.spotify.com/")
        or lower.startswith("http://open.spotify.com/")
        or lower.startswith(("spotify:playlist:", "spotify:track:", "spotify:album:"))
    )
    if not valid:
        raise ValueError("O link não é um endereço público válido do Spotify.")
    return value


def _resource_kind(value: str) -> str:
    if value.startswith("spotify:"):
        parts = value.split(":")
        return parts[1].lower() if len(parts) > 2 else ""
    parts = [part for part in value.split("?", 1)[0].split("/") if part]
    return parts[-2].lower() if len(parts) >= 2 else ""


def resolve_spotify(url: str) -> str:
    """Resolve public playlist, album or single-track metadata in source order."""
    url = _validate_spotify_url(url)
    kind = _resource_kind(url)
    if kind not in {"playlist", "track", "album"}:
        raise ValueError("Use um link de playlist, álbum ou faixa do Spotify.")

    async def read_playlist(public) -> dict[str, Any]:
        playlist = await public.get_playlist(url)
        playlist_name = str(getattr(playlist, "name", "") or "Playlist do Spotify")
        playlist_cover = _playlist_image_url(playlist)
        declared_total = _safe_int(getattr(playlist, "total_count", None), 0)
        tracks: list[dict[str, Any]] = []
        position = 0
        async for entry in public.iter_playlist_items(url, limit=100):
            position += 1
            item = getattr(entry, "item", None)
            if item is None or not getattr(item, "uri", ""):
                continue
            # The app imports music tracks only; podcast episodes and unavailable
            # occurrences keep their source positions but are not treated as songs.
            if not str(getattr(item, "uri", "")).startswith("spotify:track:"):
                continue
            tracks.append(_track_metadata(
                item, position, declared_total, playlist_name,
                playlist_cover, str(getattr(entry, "uid", "") or ""),
            ))
        if not tracks:
            raise RuntimeError("O Spotify não retornou músicas. Confira se a playlist é pública e está disponível.")
        final_total = declared_total or position or len(tracks)
        for track in tracks:
            track["list_length"] = final_total
        return {"playlist_name": playlist_name, "track_count": len(tracks), "tracks": tracks}

    async def read_track(public) -> dict[str, Any]:
        item = await public.get_track(url)
        if item is None:
            raise RuntimeError("O Spotify não retornou os metadados desta faixa.")
        metadata = _track_metadata(item, 1, 1, "")
        return {"playlist_name": "", "track_count": 1, "tracks": [metadata]}

    async def read_album(public) -> dict[str, Any]:
        album = await public.get_album(url)
        album_name = str(getattr(album, "name", "") or "Álbum do Spotify")
        album_cover = _first_image_url(getattr(album, "cover_art", None))
        album_tracks = getattr(album, "tracks", None)
        refs = []
        for item in getattr(album_tracks, "items", None) or []:
            track_ref = getattr(item, "track", None)
            uri = str(getattr(track_ref, "uri", "") or "")
            if uri:
                refs.append((uri, _safe_int(getattr(track_ref, "track_number", None), len(refs) + 1)))
        if not refs:
            raise RuntimeError("O Spotify não retornou faixas para este álbum.")
        details = await public.get_tracks([uri for uri, _ in refs])
        by_uri = {str(getattr(track, "uri", "")): track for track in details}
        tracks = []
        for uri, position in refs:
            item = by_uri.get(uri)
            if item is None:
                continue
            metadata = _track_metadata(item, position, len(refs), album_name, album_cover)
            if not metadata["album"]:
                metadata["album"] = album_name
                metadata["album_name"] = album_name
            tracks.append(metadata)
        tracks.sort(key=lambda value: value["list_position"])
        if not tracks:
            raise RuntimeError("Não foi possível ler as músicas deste álbum.")
        return {"playlist_name": album_name, "track_count": len(tracks), "tracks": tracks}

    import asyncio

    async def read_with_reusable_catalogue() -> dict[str, Any]:
        catalogue_type = _get_spotify_catalogue()
        # Reuse one HTTP/session scope for playlist/album metadata and pagination.
        async with catalogue_type() as catalogue:
            if kind == "playlist":
                return await read_playlist(catalogue)
            if kind == "track":
                return await read_track(catalogue)
            if kind == "album":
                return await read_album(catalogue)
            raise ValueError("Use um link de playlist, álbum ou faixa do Spotify.")

    try:
        payload = asyncio.run(read_with_reusable_catalogue())
    except (RuntimeError, ValueError):
        raise
    except Exception as exc:
        raise RuntimeError(
            f"Falha ao consultar os metadados públicos do Spotify: {exc.__class__.__name__}: {exc}"
        ) from exc

    return json.dumps(payload, ensure_ascii=False, separators=(",", ":"))


def _normalize_for_match(value: str) -> str:
    value = unicodedata.normalize("NFKD", str(value or "").casefold())
    value = "".join(char for char in value if not unicodedata.combining(char))
    value = re.sub(r"\([^)]*\)|\[[^]]*\]", " ", value)
    value = re.sub(r"[^a-z0-9]+", " ", value)
    return " ".join(value.split())


def _similarity(left: str, right: str) -> float:
    a, b = _normalize_for_match(left), _normalize_for_match(right)
    if not a or not b:
        return 0.0
    return difflib.SequenceMatcher(None, a, b).ratio()


def find_youtube_match(metadata_json: str) -> str:
    """Search YouTube Music and return the best plausible song result URL."""
    metadata = json.loads(metadata_json)
    title = str(metadata.get("title") or metadata.get("name") or "").strip()
    artist = str(metadata.get("artist") or "").strip()
    artists = metadata.get("artists") or []
    if not artist and artists:
        artist = ", ".join(str(item) for item in artists if item)
    if not title:
        return ""

    query = f"{title} {artist}".strip()
    results = _get_ytmusic().search(query, filter="songs", limit=10)
    best_url = ""
    best_score = 0.0
    expected_duration = _safe_int(metadata.get("duration_seconds"), 0)
    for result in results or []:
        video_id = str(result.get("videoId") or "").strip()
        candidate_title = str(result.get("title") or "").strip()
        if not video_id or not candidate_title:
            continue
        candidate_artists = [
            str(item.get("name")) for item in (result.get("artists") or [])
            if isinstance(item, dict) and item.get("name")
        ]
        title_score = _similarity(title, candidate_title)
        artist_score = max((_similarity(artist, name) for name in candidate_artists), default=0.5) if artist else 0.5
        candidate_duration = _safe_int(result.get("duration_seconds"), 0)
        duration_score = 0.5
        if expected_duration and candidate_duration:
            delta = abs(expected_duration - candidate_duration)
            duration_score = max(0.0, 1.0 - min(delta / 45.0, 1.0))
        score = title_score * 0.62 + artist_score * 0.28 + duration_score * 0.10
        if score > best_score:
            best_score = score
            best_url = f"https://music.youtube.com/watch?v={video_id}"

    # Prevent weak fuzzy hits from silently pairing an unrelated recording.
    return best_url if best_score >= 0.66 else ""


def update_file_tags(file_path: str, metadata_json: str) -> bool:
    """Update common ID3 tags on MP3 without replacing embedded album-art frames.

    Other formats still receive AURORA-local metadata overrides; unsupported or
    unwritable files return False instead of breaking the library editor.
    """
    if not str(file_path).lower().endswith(".mp3"):
        return False

    from mutagen.id3 import TALB, TCON, TIT2, TPE1
    from mutagen.mp3 import MP3

    data = json.loads(metadata_json)
    audio = MP3(file_path)
    if audio.tags is None:
        audio.add_tags()
    tags = audio.tags
    if tags is None:
        return False

    fields = (
        ("TIT2", TIT2, str(data.get("title") or "")),
        ("TPE1", TPE1, str(data.get("artist") or "")),
        ("TALB", TALB, str(data.get("album") or "")),
        ("TCON", TCON, str(data.get("genre") or "")),
    )
    for frame_id, frame_type, value in fields:
        tags.delall(frame_id)
        if value.strip():
            tags.add(frame_type(encoding=3, text=value.strip()))
    audio.save(v2_version=3)
    return True


def embed_metadata(file_path: str, metadata_json: str) -> bool:
    """Write Spotify tags and album art into a downloaded MP3."""
    from mutagen.id3 import APIC, TALB, TCON, TIT2, TPE1, TPE2, TRCK, TSRC, TXXX, TYER
    from mutagen.mp3 import MP3

    data = json.loads(metadata_json)
    audio = MP3(file_path)
    if audio.tags is None:
        audio.add_tags()
    tags = audio.tags
    if tags is None:
        raise RuntimeError("Não foi possível abrir as tags ID3 do MP3.")

    def replace(frame_id: str, frame) -> None:
        tags.delall(frame_id)
        tags.add(frame)

    title = str(data.get("title") or "")
    artists = data.get("artists") or []
    artist = ", ".join(str(x) for x in artists if x) or str(data.get("artist") or "")
    album = str(data.get("album") or data.get("list_name") or "")
    album_artist = str(data.get("album_artist") or artist)
    date = str(data.get("date") or data.get("year") or "")
    track_number = _safe_int(data.get("list_position"), _safe_int(data.get("track_number"), 0))
    track_total = _safe_int(data.get("list_length"), 0)
    track_text = str(track_number) if track_number > 0 else ""
    if track_total > 0 and track_text:
        track_text = f"{track_text}/{track_total}"

    replace("TIT2", TIT2(encoding=1, text=title))
    replace("TPE1", TPE1(encoding=1, text=artist))
    replace("TALB", TALB(encoding=1, text=album))
    replace("TPE2", TPE2(encoding=1, text=album_artist))
    if date:
        replace("TYER", TYER(encoding=1, text=date[:4]))
    if track_text:
        replace("TRCK", TRCK(encoding=1, text=track_text))
    genres = data.get("genres") or []
    if genres:
        replace("TCON", TCON(encoding=1, text=", ".join(str(x) for x in genres)))
    isrc = str(data.get("isrc") or "")
    if isrc:
        replace("TSRC", TSRC(encoding=1, text=isrc))
    spotify_id = str(data.get("spotify_id") or "")
    if spotify_id:
        replace("TXXX:SPOTIFY_ID", TXXX(encoding=1, desc="SPOTIFY_ID", text=spotify_id))

    cover_url = str(data.get("cover_url") or "")
    if cover_url.startswith("https://"):
        try:
            import requests
            response = requests.get(
                cover_url, timeout=10,
                headers={"User-Agent": "AURORA-Music/0.4"},
            )
            response.raise_for_status()
            content = response.content
            content_type = response.headers.get("Content-Type", "image/jpeg").split(";")[0]
            if content and len(content) <= 8 * 1024 * 1024 and content_type.startswith("image/"):
                tags.delall("APIC")
                tags.add(APIC(
                    encoding=1,
                    mime=content_type,
                    type=3,
                    desc="Capa do álbum",
                    data=content,
                ))
        except Exception:
            # Metadata tags are still useful even if the cover cannot be fetched.
            pass

    audio.save(v2_version=3)
    return True
