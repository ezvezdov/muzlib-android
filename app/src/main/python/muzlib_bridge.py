"""Python half of ChaquopyMuzlibAdapter: a thin layer over the muzlib core's API.

Keeps everything Java receives simple (str, int, list, dict) and never raises:
failures are returned as {"error": kind, "message": text}, with kind one of
"library", "service", "connection", "invalid_link", "unsupported_link" or "unexpected"
(matching MuzlibException.Kind).
"""

import logging
import os
import re
import threading
import traceback

import android_env

# Not under the "muzlib" logger: muzlib gives that one a NullHandler, which would
# swallow these messages. Chaquopy sends stderr to logcat (tag python.stderr).
_log = logging.getLogger("muzlib_android")
if not _log.handlers:
    _handler = logging.StreamHandler()
    _handler.setFormatter(logging.Formatter("%(levelname)s %(message)s"))
    _log.addHandler(_handler)
    _log.setLevel(logging.INFO)
    _log.propagate = False

# Formats muzlib supports; Java passes AudioFormat names
_FORMATS = ("M4A", "OPUS", "MP3")


_NETWORK_PROBLEM = re.compile(
    r"failed to resolve|name resolution|no address associated|network is unreachable|"
    r"connection (refused|reset|aborted)|timed out|max retries exceeded|urlopen error|"
    r"remotedisconnected|unable to download (webpage|api page)|getaddrinfo|errno 7\b|errno 101\b",
    re.IGNORECASE)

NO_CONNECTION = "No connection to YouTube. Check the internet connection."

_NOT_AVAILABLE = re.compile(
    r"video unavailable|this video is not available|private video|no content returned by the server|"
    r"has been removed|not available in your country|sign in to confirm your age",
    re.IGNORECASE)

NOT_AVAILABLE = "This isn't available on YouTube Music: it may have been removed, be private, or be blocked here."


def _is_network_problem(e: BaseException) -> bool:
    """Whether an error (or what caused it) means YouTube couldn't be reached at all."""
    seen = set()
    while e is not None and id(e) not in seen:
        seen.add(id(e))
        if isinstance(e, (ConnectionError, TimeoutError)) or _NETWORK_PROBLEM.search(str(e)):
            return True
        e = e.__cause__ or e.__context__
    return False


def _service_error(e: BaseException) -> dict:
    """A "connection" error (YouTube couldn't be reached: worth trying again) with a readable
    message and the details after it, or a "service" error (it answered with an error)."""
    if _is_network_problem(e):
        _log.warning("No connection: %s", e)
        return {"error": "connection", "message": f"{NO_CONNECTION}\n\n{e.__cause__ or e}"}
    if _NOT_AVAILABLE.search(str(e)):
        _log.warning("Not available: %s", e)
        return {"error": "service", "message": f"{NOT_AVAILABLE}\n\n{e}"}
    return _error("service", e)


def _error(kind: str, e: BaseException) -> dict:
    _log.error("%s error: %s", kind, traceback.format_exc())
    return {"error": kind, "message": str(e) or type(e).__name__}


def _copy_included_cookies() -> str:
    """Copies muzlib's bundled cookies to private storage and returns the copy's path.

    yt-dlp writes updated cookies back to the file it's given, so it gets a copy
    (refreshed from the original every time this source is chosen).
    """
    from importlib.resources import files
    source = files("muzlib") / "assets" / "cookies.txt"
    if not source.is_file():
        raise FileNotFoundError("This muzlib build has no included cookies")
    target_dir = os.path.abspath("cookies")  # the working directory is the app's files dir
    os.makedirs(target_dir, exist_ok=True)
    target = os.path.join(target_dir, "included.txt")
    with open(target, "w", encoding="utf-8") as out:
        out.write(source.read_text(encoding="utf-8"))
    return target


def _thumbnail_url(result: dict) -> str:
    # Like muzlib-desktop: the largest thumbnail that is at most 200 px wide,
    # or the smallest one when all are bigger (common for artists)
    thumbnails = result.get("thumbnails") or []
    url = ""
    for thumbnail in thumbnails:
        if thumbnail.get("width", 0) > 200:
            break
        url = thumbnail.get("url", "")
    if not url and thumbnails:
        url = thumbnails[0].get("url", "")
    return url


def _key(st, result: dict) -> str:
    """A stable id for a result, or "" if it has no YouTube Music id."""
    native = result.get("videoId") if st.name == "SONG" else result.get("browseId")
    return f"{st.name}:{native}" if native else ""


_LINKS = {"SONG": "https://music.youtube.com/watch?v={}", "ALBUM": "https://music.youtube.com/browse/{}",
          "ARTIST": "https://music.youtube.com/channel/{}"}


def _link(st, result: dict) -> str:
    """Where to open or share a result on YouTube Music, or ""."""
    native = result.get("videoId") if st.name == "SONG" else result.get("browseId")
    return _LINKS[st.name].format(native) if native else ""


def _info(result: dict) -> str:
    """For an artist's releases (see Muzlib.list_releases): "Album • 2001" or "EP • 2013" in
    the albums section, just "2013" for singles (their section says what they are)."""
    kind, year = result.get("type") or "", result.get("year") or ""
    if kind == "Single":
        return year
    return f"{kind} • {year}" if kind and year else kind or year


def _artist_picture(result: dict, details: dict) -> str:
    """A large picture of the artist, for the top of the artist page.

    The artist page itself only has a wide banner (1080 x 450), which a tall header must
    crop heavily. Search results have the artist's square photo, small; Google's image
    server serves any size of it, so a 1080 x 1080 copy is asked for. Without a square
    photo (e.g. an artist opened from a link) the banner is used.
    """
    square = [t for t in result.get("thumbnails") or [] if t.get("width") and t.get("width") == t.get("height")]
    if square:
        url = max(square, key=lambda t: t["width"]).get("url", "")
        if re.search(r"=w\d+-h\d+", url):
            return re.sub(r"=w\d+-h\d+", "=w1080-h1080", url)
    banners = sorted(details.get("thumbnails") or [], key=lambda t: t.get("width", 0))
    return banners[-1].get("url", "") if banners else ""


def album_artists(album: dict) -> list:
    """An album's artists that have a YouTube Music ID (pages can be opened only for those)."""
    seen = set()
    artists = []
    for artist in album.get("artists") or []:
        if artist.get("id") and artist["id"] not in seen:
            seen.add(artist["id"])
            artists.append(artist)
    return artists


def _year(value) -> int:
    """A year as a number, or 0 if unknown."""
    text = str(value or "")
    return int(text) if text.isdigit() else 0


def _artist_names(result: dict) -> str:
    return ", ".join(artist["name"] for artist in result.get("artists") or [])


class Bridge:
    """One muzlib library. Search results are kept so they can be downloaded by id.

    Ids are stable ("SONG:<video id>", "ALBUM:<browse id>", ...), so the same song found by
    a search and through its album is the same item for Java (e.g. in the download queue).
    """

    # Downloads run on their own Python thread (start_download) while Java keeps calling in
    # for searches, so state both use is guarded by _lock, and lookups (search, links, track
    # lists) use a different Muzlib instance than the download.
    _LOOKUP = "lookup"

    def __init__(self, library_path: str):
        self._library_path = library_path
        self._instances = {}
        self._callbacks = None
        self._results = {}
        self._lock = threading.RLock()
        self._cookie_file = None

    def _muzlib(self, audio_format: str, purpose: str = "download"):
        # One Muzlib per format, since the format is fixed when it's created, and a separate
        # one for lookups, so a search never shares a Muzlib with a running download
        key = (purpose, audio_format)
        with self._lock:
            if key in self._instances:
                return self._instances[key]
        from muzlib.muzlib import Muzlib
        ml = Muzlib(
                self._library_path, audio_format=audio_format.lower(),
                cookie_file=self._cookie_file,
                # Set yt-dlp's cookie file explicitly as well: some muzlib versions treat
                # cookie_file=None as "use the bundled cookies", which makes YouTube answer
                # 403. ydl_options are applied last, so this always wins.
                ydl_options={**android_env.ydl_options(), "cookiefile": self._cookie_file},
                progress_hook=self._on_progress)
        _log.info("Cookies in use: %s", ml.ydl_opts.get("cookiefile") or "none")
        with self._lock:
            return self._instances.setdefault(key, ml)

    def set_cookies(self, kind: str, path: str):
        """Chooses the cookies for the next searches and downloads.

        kind is "NONE", "INCLUDED" (the file shipped with muzlib) or "FILE" (path).
        Returns {"cookie_file": path or None} or an error dict.
        """
        try:
            if kind == "NONE":
                cookie_file = None
            elif kind == "INCLUDED":
                cookie_file = _copy_included_cookies()
            elif kind == "FILE":
                if not os.path.isfile(path):
                    raise FileNotFoundError(f"Cookies file not found: {path}")
                cookie_file = path
            else:
                raise ValueError(f"Unknown cookie source {kind!r}")
        except Exception as e:
            return _error("unexpected", e)
        with self._lock:
            self._cookie_file = cookie_file
            # The cookie file is fixed when a Muzlib is created, so start over (a running
            # download keeps its own)
            self._instances.clear()
        _log.info("Cookie source: %s", cookie_file or "none")
        return {"cookie_file": cookie_file}

    def search(self, search_type: str, artist: str, title: str):
        """Returns {"results": [{"id", "title", "name", "artists", "album", "thumbnail"}, ...]} or an error dict."""
        from muzlib.errors import LibraryError, MuzlibError
        from muzlib.muzlib import SearchType

        try:
            # Searching doesn't depend on the format; any instance will do
            ml = self._muzlib(_FORMATS[0], self._LOOKUP)
        except LibraryError as e:
            return _error("library", e)
        except Exception as e:
            return _error("unexpected", e)

        # The Java SearchType names match muzlib's SearchType members
        st = SearchType[search_type]
        try:
            raw = ml.search(st, artist_name=artist,
                            album_name=title if st == SearchType.ALBUM else "",
                            song_name=title if st == SearchType.SONG else "")
            return {"results": [self._keep(ml, st, result) for result in raw]}
        except MuzlibError as e:
            return _error("library", e)
        except Exception as e:
            # ytmusicapi/network failures aren't typed by muzlib yet
            return _service_error(e)

    def search_all(self, query: str):
        """Songs, albums and artists in YouTube Music's own order.

        Returns {"results": [{"id", "type", "title", "name", "artists", "album", "thumbnail"}, ...]}
        or an error dict.
        """
        from muzlib.errors import LibraryError, MuzlibError

        try:
            ml = self._muzlib(_FORMATS[0], self._LOOKUP)
        except LibraryError as e:
            return _error("library", e)
        except Exception as e:
            return _error("unexpected", e)
        if not hasattr(ml, "search_all"):
            return _error("unexpected", RuntimeError("This muzlib version can't search everything at once"))

        try:
            results = []
            for st, result in ml.search_all(query):
                item = self._keep(ml, st, result)
                item["type"] = st.name
                results.append(item)
            return {"results": results}
        except MuzlibError as e:
            return _error("library", e)
        except Exception as e:
            return _service_error(e)

    def _keep(self, ml, st, result: dict, with_info: bool = False) -> dict:
        """Stores a search result for download() and returns what Java shows of it."""
        # Read the fields before go_though_search_results rewrites "title"
        if st.name == "ARTIST":
            name = artists = result.get("artist", "")
            album = ""
        else:
            name, artists = result.get("title", ""), _artist_names(result)
            album = (result.get("album") or {}).get("name", "") if st.name == "SONG" else ""
        thumbnail = _thumbnail_url(result)
        display = next(ml.go_though_search_results([result], st))["title"]

        with self._lock:
            key = _key(st, result) or f"{st.name}:#{len(self._results)}"
            self._results[key] = (st, result)
        return {"id": key, "title": display, "name": name, "artists": artists,
                "album": album, "thumbnail": thumbnail, "info": _info(result) if with_info else "", "link": _link(st, result)}

    def resolve_link(self, link: str):
        """Returns {"result": {"id", "type", "title", "name", "artists", "album", "thumbnail"}} or an error dict."""
        from muzlib.errors import LibraryError, MuzlibError
        try:
            from muzlib.errors import LinkError, UnsupportedLinkError
        except ImportError:
            return _error("unexpected", RuntimeError("This muzlib version can't download by link"))
        from muzlib.muzlib import SearchType

        try:
            ml = self._muzlib(_FORMATS[0], self._LOOKUP)
        except LibraryError as e:
            return _error("library", e)
        except Exception as e:
            return _error("unexpected", e)

        try:
            st, result = ml.resolve_link(link)
        except UnsupportedLinkError as e:
            _log.info("Unsupported link: %s", e)
            return {"error": "unsupported_link", "message": str(e)}
        except LinkError as e:
            _log.info("Invalid link: %s", e)
            return {"error": "invalid_link", "message": str(e)}
        except MuzlibError as e:
            return _error("library", e)
        except Exception as e:
            return _service_error(e)

        if st == SearchType.ARTIST:
            artists = result.get("artist", "")
        else:
            artists = _artist_names(result)
        # Older muzlib versions have no "name"; fall back to the display title
        name = result.get("name") or result.get("title", "")
        album = (result.get("album") or {}).get("name", "") if st == SearchType.SONG else ""
        with self._lock:
            key = _key(st, result) or f"{st.name}:#{len(self._results)}"
            self._results[key] = (st, result)
        _log.info("Link resolved to %s %s", st.name, result.get("title"))
        return {"result": {"id": key, "type": st.name, "title": result.get("title", ""), "name": name,
                           "artists": artists, "album": album, "thumbnail": _thumbnail_url(result),
                           "info": "", "link": _link(st, result)}}

    def _lookup(self, result_id: str):
        """A kept result, or one rebuilt from its stable id (e.g. after Android restarted the
        app while an album page was open); None if neither works."""
        with self._lock:
            found = self._results.get(result_id)
        if found is not None:
            return found
        from muzlib.muzlib import SearchType
        kind, _, native = result_id.partition(":")
        if not native or native.startswith("#"):
            return None
        if kind == "ALBUM":
            return SearchType.ALBUM, {"browseId": native}
        if kind == "ARTIST":
            return SearchType.ARTIST, {"browseId": native}
        if kind == "SONG":
            # get_track_info looks up the song's album when downloading
            return SearchType.SONG, {"videoId": native, "title": ""}
        return None

    def artist_page(self, result_id: str):
        """An artist page: their albums (and EPs), singles and songs, kept for list_tracks()
        and download(). The artist is looked up once for all three.

        Returns {"albums": [...], "singles": [...], "songs": [...]}: releases are
        {"id", "title", "name", "artists", "album", "thumbnail", "info", "link",
        "year" (int, 0 if unknown), "popularity" (0 = most popular)}, songs are like
        search results with the same "year" (their album's, if it's one of the artist's
        releases) and "popularity"; "image" is the artist's largest picture. Or an error dict.
        """
        from muzlib.errors import LibraryError, MuzlibError
        from muzlib.muzlib import SearchType

        found = self._lookup(result_id)
        if found is None or found[0] != SearchType.ARTIST:
            return {"error": "unexpected", "message": f"Not an artist: {result_id}"}
        try:
            ml = self._muzlib(_FORMATS[0], self._LOOKUP)
        except LibraryError as e:
            return _error("library", e)
        except Exception as e:
            return _error("unexpected", e)
        if not hasattr(ml, "list_artist_songs"):
            return _error("unexpected", RuntimeError("This muzlib version can't show artist pages"))
        try:
            details = ml.ytmusic.get_artist(found[1]["browseId"])
            releases = ml.list_releases(found[1], details)
            # A song's year is its album's: the artist's songs list doesn't give years
            years = {release["browseId"]: release.get("year") for release in releases}
            songs = []
            for rank, song in enumerate(ml.list_artist_songs(found[1], details)):
                item = self._keep(ml, SearchType.SONG, dict(song))
                item["year"] = _year(years.get((song.get("album") or {}).get("id")))
                item["popularity"] = rank  # the songs list is most popular first
                songs.append(item)
            albums, singles = [], []
            for release in releases:
                single = release.get("type") == "Single"
                item = self._keep(ml, SearchType.ALBUM, dict(release), with_info=True)
                item["year"] = _year(release.get("year"))
                item["popularity"] = int(release.get("popularity", 0))
                (singles if single else albums).append(item)
            return {"albums": albums, "singles": singles, "songs": songs,
                    "image": _artist_picture(found[1], details)}
        except MuzlibError as e:
            return _error("library", e)
        except Exception as e:
            return _service_error(e)

    def album_page(self, result_id: str):
        """An album page: its songs (kept for download()) and release year.

        Returns {"results": [...songs like list_tracks()], "year": int (0 if unknown),
        "artists": the album's artists like search results} or an error dict.
        """
        found = self._lookup(result_id)
        response = self.list_tracks(result_id)
        if "error" in response or found is None:
            return response
        st, result = found
        year = _year(result.get("year"))
        artists = album_artists(result)
        if result.get("browseId"):
            # The album itself names all its artists (one found on an artist page names only
            # that artist) and its year (one opened from a link has none yet)
            try:
                album = self._muzlib(_FORMATS[0], self._LOOKUP).ytmusic.get_album(result["browseId"])
                year = year or _year(album.get("year"))
                result["year"] = year or ""
                artists = album_artists(album) or artists
            except Exception as e:
                _log.info("No album details for %s: %s", result_id, e)
        response["year"] = year
        response["artists"] = [self._album_artist(artist) for artist in artists]
        return response

    def song_page(self, result_id: str):
        """Where a song leads: its album and its artists, kept like search results (for the
        song sheet's Open album and Open artist).

        Returns {"album": album or None, "artists": [...]}; artists have a photo only if one
        is known already (see artist_picture). Songs that don't name their album
        or artists with IDs (e.g. an album's songs, or one rebuilt after a restart) are looked
        up once.
        """
        from muzlib.muzlib import SearchType
        response = {"album": None, "artists": []}
        found = self._lookup(result_id)
        if found is None:
            return response
        st, song = found
        album = song.get("album") if isinstance(song.get("album"), dict) else None
        artists = album_artists(song)
        ml = self._muzlib(_FORMATS[0], self._LOOKUP)
        if (not (album and album.get("id")) or not artists) and song.get("videoId"):
            try:
                tracks = ml.ytmusic.get_watch_playlist(song["videoId"], limit=1).get("tracks") or [{}]
                track = tracks[0]
                if not (album and album.get("id")) and isinstance(track.get("album"), dict):
                    album = track["album"]
                artists = artists or album_artists(track)
            except Exception as e:
                _log.info("No album or artists for %s: %s", result_id, e)
        if album and album.get("id"):
            response["album"] = self._kept_or_new(ml, SearchType.ALBUM, {
                "browseId": album["id"], "title": album.get("name", ""),
                "artists": song.get("artists") or artists, "thumbnails": song.get("thumbnails") or []})
        response["artists"] = [self._kept_or_new(ml, SearchType.ARTIST, {
            "browseId": artist["id"], "artist": artist.get("name", ""), "thumbnails": []}) for artist in artists]
        return response

    def stream(self, result_id: str):
        """Where to stream a song's audio from, instead of downloading it.

        yt-dlp picks the audio as for an M4A download (AAC, which every Android device
        plays) without fetching it. The address expires after a few hours.
        Returns {"url", "headers": {name: value}, "duration": seconds (0 if unknown)}
        or an error dict.
        """
        found = self._lookup(result_id)
        if found is None or found[0].name != "SONG" or not found[1].get("videoId"):
            return _error("unexpected", ValueError(f"Not a song: {result_id}"))
        try:
            ml = self._muzlib(_FORMATS[0], self._LOOKUP)
        except Exception as e:
            return _error("library", e)
        try:
            info = ml.ydl.extract_info(_LINKS["SONG"].format(found[1]["videoId"]), download=False)
        except Exception as e:
            return _service_error(e)
        if not info.get("url"):
            return _error("service", RuntimeError("No audio to stream"))
        return {"url": info["url"],
                "headers": {str(k): str(v) for k, v in (info.get("http_headers") or {}).items()},
                "duration": int(info.get("duration") or 0)}

    def artist_picture(self, result_id: str):
        """A small square photo of an artist, looked up by name (matched by ID).

        Returns {"thumbnail": url or ""}.
        """
        found = self._lookup(result_id)
        if found is None:
            return {"thumbnail": ""}
        st, artist = found
        thumbnail = _thumbnail_url(artist)
        if not thumbnail and artist.get("browseId"):
            name = artist.get("artist") or artist.get("name") or ""
            item = self._album_artist({"id": artist["browseId"], "name": name})
            thumbnail = item.get("thumbnail", "")
        return {"thumbnail": thumbnail}

    def _kept_or_new(self, ml, st, result: dict) -> dict:
        """An album or artist as Java shows it, kept under its ID unless it already is (the
        kept one, e.g. from a search, knows more, like its year or photo)."""
        key = _key(st, result)
        with self._lock:
            kept = self._results.get(key)
        item = self._keep(ml, st, result)
        if kept is not None:
            with self._lock:
                self._results[key] = kept
        item["type"] = st.name
        return item

    def _album_artist(self, artist: dict) -> dict:
        """One of an album's artists, kept like a search result (for the artist cards and page).

        Albums name their artists without a picture; the artist's search result has their
        square photo, so each artist is looked up by name once (matched by ID).
        """
        from muzlib.muzlib import SearchType
        ml = self._muzlib(_FORMATS[0], self._LOOKUP)
        found = {"browseId": artist["id"], "artist": artist.get("name", ""), "thumbnails": []}
        try:
            for result in ml.ytmusic.search(artist.get("name", ""), filter="artists", limit=5):
                if result.get("browseId") == artist["id"]:
                    found = result
                    break
        except Exception as e:
            _log.info("No picture for artist %s: %s", artist.get("name"), e)
        item = self._keep(ml, SearchType.ARTIST, dict(found))
        item["type"] = "ARTIST"
        return item

    def list_tracks(self, result_id: str):
        """The songs of an album or an artist's discography, kept for download().

        Returns {"results": [{"id", "title", "name", "artists", "album", "thumbnail"}, ...]}
        or an error dict.
        """
        from muzlib.errors import LibraryError, MuzlibError
        from muzlib.muzlib import SearchType

        found = self._lookup(result_id)
        if found is None:
            return {"error": "unexpected", "message": f"Unknown search result: {result_id}"}
        st, result = found
        try:
            ml = self._muzlib(_FORMATS[0], self._LOOKUP)
        except LibraryError as e:
            return _error("library", e)
        except Exception as e:
            return _error("unexpected", e)
        if not hasattr(ml, "list_tracks"):
            return _error("unexpected", RuntimeError("This muzlib version can't list tracks"))

        try:
            tracks = ml.list_tracks(result, st)
            _log.info("%s %s has %d tracks", st.name, result.get("title"), len(tracks))
            return {"results": [self._keep(ml, SearchType.SONG, dict(track)) for track in tracks]}
        except MuzlibError as e:
            return _error("library", e)
        except Exception as e:
            return _service_error(e)

    def start_download(self, result_id: str, audio_format: str, callbacks):
        """Runs download() on its own Python thread and returns at once.

        The result goes to callbacks.finished(downloaded, skipped, failed, cancelled,
        error_kind, error_message) as plain values, so Java never has to call back into
        Python from another thread. The Java thread that calls into Python stays free for
        searches meanwhile; Python lets them run while the download waits on the network,
        QuickJS or FFmpeg.
        """
        def run():
            result = {"error": "unexpected", "message": "The download stopped unexpectedly"}
            try:
                result = self.download(result_id, audio_format, callbacks)
            except BaseException as e:
                result = _error("unexpected", e)
            finally:
                callbacks.finished(int(result.get("downloaded", 0)), int(result.get("skipped", 0)),
                                   int(result.get("failed", 0)), bool(result.get("cancelled", False)),
                                   result.get("error") or "", result.get("message") or "")

        threading.Thread(target=run, name="muzlib-download", daemon=True).start()
        return {"started": True}

    def download(self, result_id: str, audio_format: str, callbacks):
        """Downloads a search result, reporting to `callbacks`. Returns counts or an error dict."""
        from muzlib.errors import DownloadError, LibraryError

        found = self._lookup(result_id)
        if found is None or audio_format not in _FORMATS:
            return {"error": "unexpected", "message": f"Unknown search result or format: {result_id}, {audio_format}"}
        st, result = found

        counts = {"downloaded": 0, "skipped": 0, "failed": 0, "cancelled": False}
        self._callbacks = callbacks
        try:
            ml = self._muzlib(audio_format)
            total = ml.get_download_summary(result, st)
            for index, track_info in enumerate(ml.get_track_info(result, st), start=1):
                if callbacks.isCancelled():
                    counts["cancelled"] = True
                    break
                name = f"{track_info['track_artists_str']} - {track_info['track_name']}"
                callbacks.trackStarted(name, index, total)
                if callbacks.isCancelled():  # stopped while the track's metadata was fetched
                    counts["cancelled"] = True
                    break
                try:
                    path = ml.download_track(track_info)
                except DownloadError as e:
                    if callbacks.isCancelled():  # stopped part-way (see _on_progress)
                        counts["cancelled"] = True
                        break
                    if _is_network_problem(e):
                        # Not this track's fault: report a connection problem, so the queue tries
                        # the download again later (tracks already in the library are skipped)
                        return _service_error(e)
                    counts["failed"] += 1
                    callbacks.trackFailed(name, str(e.__cause__ or e))
                    continue
                if path is None:
                    counts["skipped"] += 1
                    callbacks.trackSkipped(name)
                else:
                    counts["downloaded"] += 1
                    callbacks.trackDownloaded(name, path)
            return counts
        except LibraryError as e:
            return _error("library", e)
        except Exception as e:
            # Fetching track metadata (ytmusicapi, network) failed part-way
            return _service_error(e)
        finally:
            self._callbacks = None

    def _on_progress(self, event):
        if self._callbacks is not None and self._callbacks.isCancelled():
            # Stops the track part-way: yt-dlp aborts the download, muzlib skips the rest
            from yt_dlp.utils import DownloadCancelled
            raise DownloadCancelled("Stopped")
        if self._callbacks is not None:
            self._callbacks.progress(event.stage.name,
                                     -1 if event.downloaded_bytes is None else event.downloaded_bytes,
                                     -1 if event.total_bytes is None else event.total_bytes)
