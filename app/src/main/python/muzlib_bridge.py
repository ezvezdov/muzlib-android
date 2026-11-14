"""Python half of ChaquopyMuzlibAdapter: a thin layer over the muzlib core's API.

Keeps everything Java receives simple (str, int, list, dict) and never raises:
failures are returned as {"error": kind, "message": text}, with kind one of
"library", "service" or "unexpected" (matching MuzlibException.Kind).
"""

import logging
import traceback

import android_env

_log = logging.getLogger("muzlib.android")

# Formats muzlib supports; Java passes AudioFormat names
_FORMATS = ("M4A", "OPUS", "MP3")


def _error(kind: str, e: BaseException) -> dict:
    _log.error("%s error: %s", kind, traceback.format_exc())
    return {"error": kind, "message": str(e) or type(e).__name__}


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


def _artist_names(result: dict) -> str:
    return ", ".join(artist["name"] for artist in result.get("artists") or [])


class Bridge:
    """One muzlib library. Search results are kept so they can be downloaded by id."""

    def __init__(self, library_path: str):
        self._library_path = library_path
        self._instances = {}
        self._callbacks = None
        self._results = {}

    def _muzlib(self, audio_format: str):
        # One Muzlib per format, since the format is fixed when it's created
        if audio_format not in self._instances:
            from muzlib.muzlib import Muzlib
            self._instances[audio_format] = Muzlib(
                self._library_path, audio_format=audio_format.lower(),
                ydl_options=android_env.ydl_options(),
                progress_hook=self._on_progress)
        return self._instances[audio_format]

    def search(self, search_type: str, artist: str, title: str):
        """Returns {"results": [{"id", "title", "name", "artists", "album", "thumbnail"}, ...]} or an error dict."""
        from muzlib.errors import LibraryError, MuzlibError
        from muzlib.muzlib import SearchType

        try:
            # Searching doesn't depend on the format; any instance will do
            ml = self._muzlib(_FORMATS[0])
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
            results = []
            for result in raw:
                # Read the fields before go_though_search_results rewrites "title"
                if st == SearchType.ARTIST:
                    name = artists = result.get("artist", "")
                    album = ""
                else:
                    name, artists = result.get("title", ""), _artist_names(result)
                    album = (result.get("album") or {}).get("name", "") if st == SearchType.SONG else ""
                thumbnail = _thumbnail_url(result)
                display = next(ml.go_though_search_results([result], st))["title"]

                key = f"{st.name}:{len(self._results)}"
                self._results[key] = (st, result)
                results.append({"id": key, "title": display, "name": name, "artists": artists,
                                "album": album, "thumbnail": thumbnail})
            return {"results": results}
        except MuzlibError as e:
            return _error("library", e)
        except Exception as e:
            # ytmusicapi/network failures aren't typed by muzlib yet
            return _error("service", e)

    def download(self, result_id: str, audio_format: str, callbacks):
        """Downloads a search result, reporting to `callbacks`. Returns counts or an error dict."""
        from muzlib.errors import DownloadError, LibraryError

        if result_id not in self._results or audio_format not in _FORMATS:
            return {"error": "unexpected", "message": f"Unknown search result or format: {result_id}, {audio_format}"}
        st, result = self._results[result_id]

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
                try:
                    path = ml.download_track(track_info)
                except DownloadError as e:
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
            return _error("service", e)
        finally:
            self._callbacks = None

    def _on_progress(self, event):
        if self._callbacks is not None:
            self._callbacks.progress(event.stage.name,
                                     -1 if event.downloaded_bytes is None else event.downloaded_bytes,
                                     -1 if event.total_bytes is None else event.total_bytes)
