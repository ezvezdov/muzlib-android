"""Week 1 smoke test: checks that the embedded Python runtime and muzlib's
pure-Python dependencies can be imported on the device."""

import platform
import sys


def versions() -> str:
    import mutagen
    import yt_dlp.version
    import ytmusicapi

    lines = [
        f"Python {sys.version.split()[0]} ({platform.machine()})",
        f"yt-dlp {yt_dlp.version.__version__}",
        f"ytmusicapi {ytmusicapi.__version__}",
        f"mutagen {mutagen.version_string}",
    ]
    return "\n".join(lines)
