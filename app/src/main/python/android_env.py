"""Prepares the Android process so the unmodified muzlib core can run.

muzlib (through yt-dlp) expects a desktop environment: ffmpeg/ffprobe on PATH,
a JavaScript runtime for YouTube challenges, and a writable working directory.
This module provides all three on Android:

* ffmpeg, ffprobe and qjs ship as lib*.so files in nativeLibraryDir, the only
  location Android lets apps execute binaries from. A bin/ directory of symlinks
  gives them their usual names, and is put on PATH.
* ffmpeg's shared libraries ship zipped (libffmpeg.zip.so) and are unpacked once
  into the app's private storage, then found through LD_LIBRARY_PATH.
* yt-dlp only enables deno by default; `ydl_options()` returns the options
  that make it use QuickJS, to pass to muzlib.
* Cookies are off by default: muzlib's bundled cookies made YouTube answer 403
  (see docs/spike-week2.md). The user can pick cookies in Settings; the bridge
  passes the chosen file to muzlib (see Bridge.set_cookies).
"""

import os
import stat
import threading
import zipfile

# setup() runs once, when the engine adapter starts Python; the lock keeps it safe should
# another thread ever call it
_lock = threading.Lock()
_ready = False
_bin_dir = None
_files_dir = None

# Libraries ffmpeg needs that ship renamed in nativeLibraryDir (see FFMPEG_EXTRA_LIBS
# in app/build.gradle.kts; keep both lists in sync) -> the name ffmpeg looks for.
_FFMPEG_EXTRA_LIBS = {
    "libffx_cxx_shared.so": "libc++_shared.so",
    "libffx_expat.so": "libexpat.so.1",
    "libffx_crypto.so": "libcrypto.so.3",
    "libffx_android_support.so": "libandroid-support.so",
    "libffx_android_posix_semaphore.so": "libandroid-posix-semaphore.so",
}


def setup(native_lib_dir: str, files_dir: str) -> str:
    """Idempotently configures the process. Returns a short status report."""
    with _lock:
        if not _ready:
            _setup(native_lib_dir, files_dir)
    return _report()


def _setup(native_lib_dir: str, files_dir: str):
    global _ready, _bin_dir, _files_dir
    bin_dir = os.path.join(files_dir, "bin")
    ffmpeg_dir = os.path.join(files_dir, "ffmpeg")

    # muzlib writes logs/ and db.json relative to the working directory, which is "/" on Android
    os.chdir(files_dir)
    # Android's default umask (077) leaves downloaded tracks readable only by the app,
    # so they can't be copied off over adb/USB
    os.umask(0o007)

    _unpack_ffmpeg_libs(os.path.join(native_lib_dir, "libffmpeg.zip.so"), ffmpeg_dir)
    for shipped, real in _FFMPEG_EXTRA_LIBS.items():
        _symlink(os.path.join(native_lib_dir, shipped), os.path.join(ffmpeg_dir, "usr", "lib", real))

    os.makedirs(bin_dir, exist_ok=True)
    for name, lib in (("ffmpeg", "libffmpeg.so"), ("ffprobe", "libffprobe.so"), ("qjs", "libqjs.so")):
        _symlink(os.path.join(native_lib_dir, lib), os.path.join(bin_dir, name))

    os.environ["PATH"] = bin_dir + os.pathsep + os.environ.get("PATH", "")
    os.environ["LD_LIBRARY_PATH"] = os.path.join(ffmpeg_dir, "usr", "lib")

    # Earlier builds copied muzlib's bundled (leaked) cookies here; don't keep them
    old_cookies = os.path.join(files_dir, "cookies.txt")
    if os.path.exists(old_cookies):
        os.remove(old_cookies)

    _bin_dir, _files_dir = bin_dir, files_dir
    _ready = True


def _unpack_ffmpeg_libs(archive: str, target: str):
    # Re-extract only when the bundled archive changes (i.e. after an app update)
    marker = os.path.join(target, ".source-size")
    size = str(os.path.getsize(archive))
    if os.path.exists(marker) and open(marker).read() == size:
        return

    with zipfile.ZipFile(archive) as zf:
        for info in zf.infolist():
            path = os.path.join(target, info.filename)
            if info.is_dir():
                os.makedirs(path, exist_ok=True)
                continue
            os.makedirs(os.path.dirname(path), exist_ok=True)
            mode = info.external_attr >> 16
            if stat.S_ISLNK(mode):
                # The archive comes from Termux and links e.g. libz.so -> libz.so.1
                _symlink(zf.read(info).decode(), path)
            else:
                with zf.open(info) as src, open(path, "wb") as dst:
                    dst.write(src.read())

    with open(marker, "w") as f:
        f.write(size)


def _symlink(src: str, dst: str):
    if os.path.lexists(dst):
        os.remove(dst)
    os.symlink(src, dst)


def ydl_options() -> dict:
    """Extra yt-dlp options for muzlib on Android: use the bundled QuickJS."""
    return {"js_runtimes": {"quickjs": {"path": os.path.join(_bin_dir, "qjs")}}}


def _report() -> str:
    import subprocess

    lines = []
    for cmd in (["ffmpeg", "-version"], ["qjs", "--help"]):
        try:
            out = subprocess.run(cmd, capture_output=True, text=True, timeout=10)
            first = (out.stdout or out.stderr).strip().splitlines()[0]
            lines.append(f"{cmd[0]}: {first}")
        except Exception as e:
            lines.append(f"{cmd[0]}: FAILED ({e})")

    import yt_dlp
    with yt_dlp.YoutubeDL({"quiet": True, **ydl_options()}) as ydl:
        for name, runtime in ydl._js_runtimes.items():
            info = runtime.info
            status = f"{info.name} {info.version}, supported={info.supported}" if info else "not usable"
            lines.append(f"yt-dlp JS runtime {name}: {status}")
    return "\n".join(lines)


def versions() -> str:
    """The Python runtime and the main engine libraries, for the log at startup."""
    import platform
    import sys

    import mutagen
    import yt_dlp.version
    import ytmusicapi

    return "\n".join([
        f"Python {sys.version.split()[0]} ({platform.machine()})",
        f"yt-dlp {yt_dlp.version.__version__}",
        f"ytmusicapi {ytmusicapi.__version__}",
        f"mutagen {mutagen.version_string}",
    ])
