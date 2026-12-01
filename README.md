# Muzlib for Android

An Android app that searches YouTube Music and downloads songs, albums and whole
discographies as tagged audio files (cover art, lyrics, track numbers) into a music folder
on the phone. It runs [muzlib](https://github.com/ezvezdov/muzlib), a Python engine, **on the
phone itself**: no server is involved.

<p>
  <img src="docs/screenshots/search.png" width="200" alt="Search">
  <img src="docs/screenshots/artist.png" width="200" alt="Artist page">
  <img src="docs/screenshots/song.png" width="200" alt="Song window, streaming">
  <img src="docs/screenshots/downloads.png" width="200" alt="Download notification">
</p>

## Features
- Search YouTube Music (songs, albums, artists), or paste or share a YouTube Music link.
- Artist pages (albums and EPs, singles, songs, sortable), album pages, a song window.
- Download queue that keeps going in the background, survives the app being closed by
  Android, and retries after connection problems.
- Opus, M4A or MP3, tagged with cover art and synced lyrics; saved to a folder you choose.
- Stream a song before downloading it.
- Optional YouTube cookies (sign in, or import a `cookies.txt`).
- Material 3 design; optional layout with the controls at the bottom of the screen.

## Architecture
Ports and adapters (hexagonal): a plain-Java core with ports for the music engine
(`MusicDownloader`), the saved queue (`QueueStore`) and the music folder (`TrackDestination`),
and adapters around it: the Python engine through [Chaquopy](https://chaquo.com/chaquopy/),
a WorkManager foreground worker for background downloads, a Media3 playback service, and the
Storage Access Framework. `ArchitectureTest` checks the dependency rules on every build.

- C4 diagrams (context, container, component): [docs/architecture](docs/architecture/README.md)
- Background downloads: [docs/week3-background-downloads.md](docs/week3-background-downloads.md)
- Evaluation (fault injection, responsiveness, reuse): [docs/evaluation-week4.md](docs/evaluation-week4.md)
- How the Python engine was brought to Android: [docs/spike-week2.md](docs/spike-week2.md)

The app was built as a prototype for a university software architecture course (study of
architectural patterns with a prototype).

## Building

Requirements:
- Android SDK (Android Studio) with API level 37; the app runs on Android 8.0 (API 26) and newer.
  Gradle finds the SDK through `local.properties` (Android Studio creates it) or the
  `ANDROID_HOME` environment variable.
- **Python 3.14 on the `PATH`** (Chaquopy needs a matching Python to build the app's Python part).
- A JDK for Gradle; the Gradle wrapper can download one (`gradle/gradle-daemon-jvm.properties`).
- **muzlib checked out next to this repository**: the app compiles muzlib's sources from
  `../muzlib/src`.

```bash
git clone https://github.com/ezvezdov/muzlib.git
git clone <this repository> muzlib-android
cd muzlib-android
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # unit and architecture tests
```

To use muzlib from another place (for example a git worktree):
`./gradlew assembleDebug -PmuzlibSrc=/path/to/muzlib/src`.

A local release build (`./gradlew assembleRelease`) is signed with the local debug key, so it
installs over a debug build. Optional build settings: `-Pabi=arm64-v8a` (one architecture only),
`-PversionName=1.2.0 -PversionCode=12`.

## Releases
Publishing a release on GitHub (with a tag like `v1.2.0`) runs
[`.github/workflows/release-apk.yml`](.github/workflows/release-apk.yml): it runs the tests,
builds the APKs and attaches them to the release. It can also be run by hand from the Actions
tab (the APKs are then kept as workflow artifacts, or attached to a release you name).

| APK | For |
|---|---|
| `muzlib-<version>-arm64-v8a.apk` | Phones and tablets (almost all current devices) |
| `muzlib-<version>-x86_64.apk` | Emulators, Chromebooks |
| `muzlib-<version>-universal.apk` | Both, if unsure (larger) |

Only these two architectures exist because Python 3.14 for Android is 64-bit only.

**Signing.** So that each release installs as an update of the previous one, add a release key
to the repository's secrets once (Settings > Secrets and variables > Actions). Create the key
(keytool asks for the passwords; keep the file and the passwords safe: a lost key means users
have to uninstall before installing a new release):

```bash
keytool -genkeypair -keystore muzlib-release.jks -alias muzlib -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 muzlib-release.jks   # the value for MUZLIB_KEYSTORE_BASE64
```

| Secret | Value |
|---|---|
| `MUZLIB_KEYSTORE_BASE64` | the keystore file, base64 |
| `MUZLIB_KEYSTORE_PASSWORD` | the keystore password |
| `MUZLIB_KEY_ALIAS` | `muzlib` (the alias above) |
| `MUZLIB_KEY_PASSWORD` | the key password |

Without these secrets the workflow still builds, but signs with a throwaway key, so those APKs
can't update each other.

## Project layout
| Path | Contents |
|---|---|
| `app/src/main/java/.../core` | The core: domain types, ports, the download queue (plain Java, no Android) |
| `app/src/main/java/.../python` | `ChaquopyMuzlibAdapter`: the engine adapter (all Python calls on one thread) |
| `app/src/main/python` | The Python side: `muzlib_bridge.py` (bridge to muzlib), `android_env.py` (FFmpeg, QuickJS, environment) |
| `app/src/main/java/.../work` | `DownloadWorker`: background downloads with WorkManager |
| `app/src/main/java/.../storage` | Saved queue (JSON) and the music folder (Storage Access Framework) |
| `app/src/main/java/.../playback` | Streaming (Media3) |
| `app/src/main/java/.../ui` | Screens |
| `app/src/test` | Unit tests and `ArchitectureTest` |
| `app/wheels` | A pure-Python `rapidfuzz` wheel (it has no Android build; needed by syncedlyrics) |
| `art/make_launcher_icon.py` | Generates the launcher icon from muzlib-desktop's SVG |
| `scripts/measure-on-phone.sh` | Responsiveness measurements on a real phone |
| `docs` | Architecture, design notes, evaluation |

FFmpeg, FFprobe and QuickJS for Android are taken from the
[youtubedl-android](https://github.com/JunkFood02/youtubedl-android) packages at build time.

## License
GPL-3.0, like muzlib, whose code is part of the app. See [LICENSE](LICENSE). The app also
bundles FFmpeg (GPL) and Python packages under their own licenses, among them yt-dlp,
ytmusicapi, mutagen and syncedlyrics.

Downloading from YouTube may be against YouTube's terms of service; use the app for music you
have the right to download.
