"""Python side of the app's muzlib adapter (spike console).

Drives the muzlib core through its public API (configuration, typed errors,
progress events) instead of its CLI. Accepts the same arguments as
`muzlib-cli --non_interactive` and reports to a Java `LineSink`.
"""

import argparse
import shlex
import traceback

import android_env


class _ArgumentError(Exception):
    pass


class _Parser(argparse.ArgumentParser):
    # argparse would print usage and call sys.exit(), which isn't useful in the app
    def error(self, message):
        raise _ArgumentError(message)


def _parse(args: str) -> argparse.Namespace:
    parser = _Parser(prog="muzlib", add_help=False)
    parser.add_argument("-l", "--library_path", required=True)
    parser.add_argument("-a", "--audio_format", default="opus", choices=["m4a", "opus", "mp3"])
    parser.add_argument("-d", "--download_type", required=True, choices=["album", "artist", "song"])
    parser.add_argument("--artist", default="")
    parser.add_argument("--album", default="")
    parser.add_argument("--song", default="")
    # Accepted for compatibility with muzlib-cli; the app is always non-interactive
    parser.add_argument("--non_interactive", action="store_true")
    return parser.parse_args(shlex.split(args))


class _ProgressPrinter:
    """Turns DownloadProgress events into console lines (download progress in 25 % steps)."""

    def __init__(self, sink):
        self._sink = sink
        self._last = None

    def __call__(self, event):
        from muzlib.progress import Stage

        if event.stage == Stage.DOWNLOADING:
            if not event.total_bytes:
                return
            step = min(100, event.downloaded_bytes * 100 // event.total_bytes) // 25 * 25
            key = (event.track_id, step)
            if key == self._last:
                return
            self._last = key
            self._sink.onLine(f"  {event.track_id}: downloading {step}% of {event.total_bytes // 1024} KiB")
        else:
            self._sink.onLine(f"  {event.track_id}: {event.stage.value}")


def run(args: str, sink) -> int:
    """Runs a download described by muzlib-cli style arguments. Returns 0 if every track succeeded."""
    from muzlib.errors import DownloadError, MuzlibError
    from muzlib.muzlib import Muzlib, SearchType

    try:
        opts = _parse(args)
    except _ArgumentError as e:
        sink.onLine(f"Invalid arguments: {e}")
        return 2

    search_type = {"artist": SearchType.ARTIST, "album": SearchType.ALBUM, "song": SearchType.SONG}[opts.download_type]
    try:
        ml = Muzlib(opts.library_path, audio_format=opts.audio_format,
                    cookie_file=android_env.cookie_file(),
                    ydl_options=android_env.ydl_options(),
                    progress_hook=_ProgressPrinter(sink))

        results = ml.search(search_type, artist_name=opts.artist, album_name=opts.album, song_name=opts.song)
        selected = next(ml.go_though_search_results(results, search_type), None)
        if selected is None:
            sink.onLine("Nothing found.")
            return 1
        sink.onLine(f"Selected: {selected['title']}")

        failed = downloaded = 0
        for track_info in ml.get_track_info(selected, search_type):
            name = f"{track_info['track_artists_str']} - {track_info['track_name']}"
            try:
                path = ml.download_track(track_info)
            except DownloadError as e:
                failed += 1
                sink.onLine(f"Failed: {name}: {e.__cause__ or e}")
                continue
            if path is None:
                sink.onLine(f"Skipped: {name}")
            else:
                downloaded += 1
                sink.onLine(f"Downloaded: {path}")

        sink.onLine(f"{downloaded} downloaded, {failed} failed")
        return 1 if failed else 0
    except MuzlibError as e:
        sink.onLine(f"Error: {e}")
        return 1
    except Exception:
        sink.onLine(traceback.format_exc())
        return 1
