"""Python half of ChaquopyMuzlibAdapter: a thin layer over the muzlib core's API.

Keeps everything Java receives simple (str, int, list, dict) and never raises:
failures are returned as {"error": kind, "message": text}, with kind one of
"library", "service" or "unexpected" (matching MuzlibException.Kind).
"""

import logging
import traceback

import android_env

_log = logging.getLogger("muzlib.android")


def _error(kind: str, e: BaseException) -> dict:
    _log.error("%s error: %s", kind, traceback.format_exc())
    return {"error": kind, "message": str(e) or type(e).__name__}


class Bridge:
    """One muzlib library. Search results are kept so they can be downloaded by id."""

    def __init__(self, library_path: str, audio_format: str):
        self._library_path = library_path
        self._audio_format = audio_format
        self._ml = None
        self._callbacks = None
        self._results = {}

    def _muzlib(self):
        # Created lazily so a broken library path is reported as an error, not a crash
        if self._ml is None:
            from muzlib.muzlib import Muzlib
            self._ml = Muzlib(self._library_path, audio_format=self._audio_format,
                              ydl_options=android_env.ydl_options(),
                              progress_hook=self._on_progress)
        return self._ml

    def search(self, search_type: str, artist: str, title: str):
        """Returns {"results": [{"id", "title"}, ...]} or an error dict."""
        from muzlib.errors import LibraryError, MuzlibError
        from muzlib.muzlib import SearchType

        try:
            ml = self._muzlib()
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
            for result in ml.go_though_search_results(raw, st):
                key = f"{st.name}:{len(self._results)}"
                self._results[key] = (st, result)
                results.append({"id": key, "title": result["title"]})
            return {"results": results}
        except MuzlibError as e:
            return _error("library", e)
        except Exception as e:
            # ytmusicapi/network failures aren't typed by muzlib yet
            return _error("service", e)

    def download(self, result_id: str, callbacks):
        """Downloads a search result, reporting to `callbacks`. Returns counts or an error dict."""
        from muzlib.errors import DownloadError, LibraryError

        if result_id not in self._results:
            return {"error": "unexpected", "message": f"Unknown search result {result_id}"}
        st, result = self._results[result_id]
        ml = self._muzlib()

        counts = {"downloaded": 0, "skipped": 0, "failed": 0}
        self._callbacks = callbacks
        try:
            total = ml.get_download_summary(result, st)
            for index, track_info in enumerate(ml.get_track_info(result, st), start=1):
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
