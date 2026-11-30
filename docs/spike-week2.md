# Week 2 feasibility spike: running muzlib on Android

**Date:** 2026-11-11 · **Device:** Android 17 emulator (x86_64, Medium Phone API 37)

## Question
Can the existing Python `muzlib` core run **unmodified** inside the Android app,
including the parts that depend on native tools (FFmpeg, a JavaScript runtime)?

## Result: yes
The unmodified `muzlib-cli` runs inside the app (Chaquopy, Python 3.14) and
downloads a fully tagged track (see `spike-console.png`):

| Check | Result |
|---|---|
| Search (ytmusicapi) | works |
| Download (yt-dlp) | works, ~45–60 s per track on the emulator |
| FFmpeg remux to Ogg Opus | works (ffmpeg 7.1.1 runs as a subprocess) |
| Tags + cover art (mutagen) | works (title, artist, album, date, track no., cover) |
| Synced lyrics (syncedlyrics) | works (pure-Python rapidfuzz) |
| JS runtime | QuickJS 2025-04-26 accepted by yt-dlp (`supported=True`) |

## Problems found and how they were solved

| # | Problem | Solution in the spike |
|---|---|---|
| 1 | No FFmpeg in Chaquopy; muzlib's yt-dlp postprocessor always needs it | Reuse the Termux-built ffmpeg from the `youtubedl-android` AAR (`libffmpeg.so`), extracted at build time; its zipped shared libraries are unpacked once at first start |
| 2 | Android only lets apps execute binaries from `nativeLibraryDir` | Binaries ship as `lib*.so`, `useLegacyPackaging = true`, symlinks `bin/ffmpeg`, `bin/ffprobe`, `bin/qjs` on `PATH` |
| 3 | ffmpeg needs 5 libraries youtubedl-android ships in its *Python* bundle (`libc++_shared`, `libexpat`, `libcrypto`, `libandroid-support`, `libandroid-posix-semaphore`) | Extracted from that bundle and packaged under unique `libffx_*.so` names, linked back to their real names at runtime |
| 4 | `deno` (muzlib's JS runtime dependency) has no Android build | Use QuickJS (`libqjs.so`) from the same AAR; yt-dlp supports it |
| 5 | yt-dlp enables only deno by default, and muzlib creates its own `YoutubeDL` | **Spike hack:** `YoutubeDL.__init__` is patched to enable QuickJS |
| 6 | `syncedlyrics` depends on `rapidfuzz`, which has no Android wheels | Local pure-Python wheel (`app/wheels/`, C++ extensions stripped, rapidfuzz falls back to `*_py` modules) |
| 7 | muzlib writes `logs/` and `db.json` relative to the working directory (`/` on Android) | `os.chdir(filesDir)` before importing muzlib |
| 8 | Android's umask 077 makes downloaded tracks unreadable outside the app | `os.umask(0o007)` |
| 9 | No terminal: `questionary` prompts can't work | Only `--non_interactive` mode is usable; output is streamed to a TextView |

## Findings in muzlib itself (input for the Week 2 refactoring)
- `cli.py`: with `--non_interactive`, `-a/--audio_format` is ignored and always set to `opus`.
- The core can't be configured with extra yt-dlp options (needed for the JS runtime instead of hack #5).
- Errors are printed instead of raised; no progress callbacks (the console only sees rich's text output).
- `sys.platform` is `"android"` on Python 3.13+, so `get_default_music_directory()` falls back to `~/Music/Muzlib`.
- Without a JS runtime, downloads currently still work through yt-dlp's fallback client, but yt-dlp marks this as deprecated, so a JS runtime is needed for reliability.

## Costs and risks
- **APK size:** ~116 MB debug APK for two ABIs (ffmpeg libraries are ~35–39 MB per ABI zipped, ~92 MB unpacked on the device). Splitting APKs per ABI or using a smaller ffmpeg build would reduce this.
- **Third-party binaries:** ffmpeg, QuickJS and the extra libraries come from the `youtubedl-android` project (Termux builds); updates depend on that project.
- **Not tested yet:** a real ARM device, long downloads in the background (WorkManager), cookies.

## Architectural takeaway
The core ran unmodified, but only thanks to an **environment adapter**
(`android_env.py`) that recreates the desktop assumptions (tools on PATH, a writable
working directory, a JS runtime). Hacks #5 and #7 show where muzlib needs proper
**ports** (configuration and storage) instead of global/implicit dependencies.

## Follow-up: refactoring the muzlib core (same day)
The muzlib core now has an explicit API for front-ends (branch
`claude/muzlib-project-scope-f408bc` in the muzlib repo); the original API keeps
working for muzlib-cli and muzlib-desktop.

| Spike problem | Now in the core |
|---|---|
| #5 yt-dlp patched to enable QuickJS | `Muzlib(..., ydl_options={...})` merges extra yt-dlp options |
| Cookies read from (and written back to) the package directory | `Muzlib(..., cookie_file=path)`; the app keeps its own writable copy |
| #7 `logs/` created in the working directory on import | importing muzlib has no side effects; the CLI calls `logging_utils.configure_file_logging()` |
| Errors printed, `None` returned | `download_track()` raises `DownloadError` (with the track's metadata); `LibraryError` for an unusable library; `download_by_track_info()` keeps the old behaviour |
| No progress information | `Muzlib(..., progress_hook=fn)` receives `DownloadProgress` events: downloading (bytes), converting, tagging, done |
| CLI ignored `-a` with `--non_interactive` | fixed |
| CLI crashed on a relative `-l` path (pre-existing) | fixed |

The app's console no longer runs `cli.main()`: `console.py` (Python side of the
adapter) parses the same arguments and drives the core through this API, so
the yt-dlp patch is gone. Verified on the emulator (see `refactor-console.png`)
and with the desktop CLI; 128 unit tests pass (11 new).

Still open: search/metadata failures (ytmusicapi, network) are not typed yet,
`restore_library()` still prints errors, and the Java-side `MusicDownloader`
port is not written yet.

## Follow-up: HTTP 403 on every download (2026-11-14)
Every download started failing with `HTTP Error 403: Forbidden`, in the app
and with the desktop CLI alike. Cause: muzlib's bundled `assets/cookies.txt`
is a signed-in Google session; with cookies, yt-dlp switches to YouTube's web
clients, whose media URLs are now refused. Without cookies yt-dlp uses the
TV/visionOS clients and downloads work.

Fix: the core sends no cookies unless a front-end passes `cookie_file`, and
the app no longer copies the bundled file (and deletes its old copy). Signing
in through a WebView (Week 3) is the planned way to provide cookies.

Also fixed: `android_env.setup()` could run on two threads at once (one per
activity instance) and crash while replacing symlinks; it now holds a lock.

## Follow-up: MusicDownloader port and ChaquopyMuzlibAdapter (2026-11-14)
The app now follows the ports-and-adapters structure (see `port-ui.png`):

| Package | Role | Knows about |
|---|---|---|
| `core` | **Port**: `MusicDownloader` (search, download, prepare), `SearchResult`, `DownloadListener`, `Stage`, `DownloadSummary`, `MuzlibException` (kind: library / service / unexpected) | plain Java only |
| `python` | **Driven adapter**: `ChaquopyMuzlibAdapter` + `muzlib_bridge.py` over the muzlib core API | Chaquopy, Python |
| `ui` | **Driving adapter**: `MainActivity` (search form, result list, progress) | the port only |
| `MuzlibApplication` | **Composition root**: picks the adapter, one per process | everything |

- The port is synchronous; callers choose the thread (an executor now, WorkManager next).
- Python returns errors as data (`{"error": kind, "message": ...}`) instead of raising,
  so Java never parses Python exception text.
- `ArchitectureTest` (JVM unit test) enforces the dependency rules by scanning imports:
  `core` may not import Android/Chaquopy/adapters, `ui` may not import Chaquopy or `python`.
  Verified it fails when a forbidden import is added.

## Follow-up: UI modelled on muzlib-desktop (2026-11-14)
`MainActivity` now reproduces muzlib-desktop's single page and its phases
(setup → result preview → downloading → done): library folder and audio
format, Artist/Album/Song choice, search fields, a preview of each result with
its cover and up/down buttons to browse results, a track-count progress bar,
and "Open downloaded music" (see `desktop-ui-setup.png`, `desktop-ui-download.png`).

Port changes this needed: `download()` takes an `AudioFormat`, `SearchResult`
carries preview data (name, artists, album, thumbnail URL), `DownloadListener`
can cancel (`isCancelled()`, polled before each track), and `DownloadSummary`
reports whether the download was cancelled.

Differences from the desktop app, forced by Android:
- The library folder can't be chosen (muzlib needs file paths; Android's folder
  picker gives content URIs). The app's own storage is shown instead.
- Cancel can't kill the engine's thread: the screen resets immediately and the
  download stops before the next track.
- "Open downloaded music" opens the last track in a music player (via a
  FileProvider) instead of a file manager.

Verified on the emulator: album search with 12 results browsed with the arrows,
album download with progress [2/11] then Cancel (no further tracks saved),
a song saved as `.mp3` (tags and cover checked with ffprobe), and the player
opening from "Open downloaded music".

## Material You redesign

The desktop-style single page was replaced by a screen in the style of the Android system apps:

- Material 3 with dynamic colour: the palette follows the wallpaper, and light and dark themes are supported.
- A large collapsing title, a rounded search field, and Songs/Albums/Artists filter chips. One search box replaces the separate artist and title fields; muzlib's `search()` now joins only the non-empty terms.
- Results appear as a list (round pictures for artists) with a download button on each row. A whole artist's discography asks for confirmation first.
- A card at the bottom follows the download, like a mini player: cover, current track, "n of m", a progress bar that moves within each track, and stop. When the download finishes, the card offers Play.
- The audio format and library folder moved to a Settings screen styled like the Android 16 Settings app (rounded groups, single-choice dialog). The format is saved in SharedPreferences.

Screenshots: `material-ui-download.png`, `material-ui-settings.png`, `material-ui-dark.png`.

**Finding: the embedded interpreter must be used from one thread.** Searching on one Java thread and downloading on another deadlocked: the download thread stayed blocked inside `PyObject.callAttr` and no Python code was running (confirmed with a Java stack dump and a `faulthandler` dump). `ChaquopyMuzlibAdapter` now confines all Python work to a single `muzlib-python` thread, so callers on other threads wait their turn. This is thread confinement behind the port: the UI doesn't need to know about it. As a result, a search started during a download runs after the download finishes, and the UI says so. This is a constraint for the WorkManager design in Week 3. *(Later change, 2026-11-18: downloads now run on a thread created inside Python, so searches no longer wait for them; measured in `evaluation-week4.md`, P2.)*

Known limitation: results and the download card are lost when the activity is recreated (rotation, theme change). They'll survive once state moves to a ViewModel and the download moves to WorkManager in Week 3.

## Cookie settings

Settings → YouTube account offers three sources: **no cookies** (default), **included cookies** (muzlib's bundled file), or **your cookies**. Your cookies come from either:

- **Signing in** to YouTube Music in an in-app WebView. On Done, the session's cookies are read from `CookieManager` and converted to Netscape format.
- **Importing** a `cookies.txt` file through the system file picker.

Android apps can't read other browsers' cookies, so yt-dlp's `--cookies-from-browser` isn't an option. The user's file is stored privately in `files/cookies/user.txt` and excluded from backups, along with the WebView's data. "Sign out and remove" deletes both.

- Format handling (`core/NetscapeCookies`) is plain Java with unit tests.
- The port gained `setCookies(CookieSource)`. It doesn't block: the adapter applies the choice on the Python thread before its next call, and the bridge recreates its `Muzlib` instances with the new `cookie_file`.

Tested on the emulator:

- Included cookies → HTTP 403 again.
- Imported anonymous cookies → the download works.
- Removal → falls back to no cookies.

A real signed-in session wasn't tested (it needs the user's Google account). Screenshot: `settings-cookies.png`.

## Library folder

On first launch, a setup screen asks where music should go:

- **Music folder** (recommended): the system folder picker opens at `Music/` and the user confirms it.
- **Choose a folder**: any folder on the phone or an SD card.
- **App storage**: no access needed, but deleted on uninstall.

Settings → Library folder opens the same screen. The default audio format is now Opus (YouTube's own format, so there's no conversion).

**Design: folder-only access through the Storage Access Framework.** "All files access" was tried first and rejected: it's broader than needed. The system folder picker grants access to the chosen folder only, persisted across restarts, with no storage permission on any Android version. SAF gives `content://` URIs, but yt-dlp, ffmpeg and mutagen need file paths. So:

- The engine always works in app storage.
- A new decorator, `core/ExportingDownloader`, wraps the `MusicDownloader` port. It hands each finished track to a new port, `TrackDestination`, then deletes the private copy.
- `storage/SafTrackDestination` writes the track into the granted folder, keeping muzlib's `Artist/[year] Album/` layout. A file that already exists goes to `DUPLICATE/`, as muzlib does on desktop.
- muzlib's database and JSON files stay in app storage.
- The Python adapter didn't change.
- `ExportingDownloader` is plain Java and unit-tested with a fake engine and a fake destination.

Tested on the emulator: setup → Music folder → picker → Allow. A downloaded single appeared in `/sdcard/Music/Daft Punk/[2000] One More Time/` as `.opus`, the private copy was removed, and Play opened it in the music player. Music downloaded before this change stays in app storage; it isn't migrated.
