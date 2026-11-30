# Week 4 evaluation: reliability, responsiveness, portability

**Date:** 2026-11-30 · **Device:** Android 17 emulator (x86_64, API 37, "Medium Phone") ·
**Build:** debug build of the current `main` plus the changes listed at the end ·
**Raw evidence:** [evaluation/logs](evaluation/logs) (timestamped UI states, timings), [evaluation/img](evaluation/img)

The scenarios come from the topic's quality table. Each fault was injected on the running
app, and what the user sees was recorded every ~2 s from the download bar (UI Automator
dump), together with the app's log.

| Instrument | What it gives |
|---|---|
| `adb shell svc wifi/data disable` | network loss mid-download, for a chosen time |
| files written into the app's private storage (`run-as`) | fake/expired cookies, a missing cookie file, a saved queue entry for a song that doesn't exist |
| `kill -9` on the app process | Android ending the app in the background (week 3) |
| `MuzlibTiming` log lines (debug) | engine start time; search time, and whether a download was running |
| StrictMode (debug): network and slow calls on the main thread; the engine adapter reports any call from the main thread as a slow call | proof that the UI never waits for Python |
| `dumpsys gfxinfo` | frame times while scrolling |
| crash buffer, dropbox | crashes and ANRs |

## 1. Reliability (fault injection)

Expected for every scenario (topic): the failure shows up as a meaningful error, the job can be
retried, the app doesn't crash.

| # | Fault | First result | Change made | Result after the change |
|---|---|---|---|---|
| R1a | Network off for 20 s while a song downloads | ✅ Recovered by itself: the song waited at "Finding audio…", then finished (60 s in total). yt-dlp's own retries covered the gap. | none | – |
| R1b | Network off for 100 s while a song downloads | ❌ The song failed after ~28 s with yt-dlp's raw message ("HTTPSConnection … Failed to resolve … Giving up after 5 retries"). The queue's retries never ran: the bridge reported a network error as a *track* failure. **Try again** (new, see below) finished it once the network was back. | Network errors are classified in the bridge and reported as a new `CONNECTION` kind; the queue retries only those, with backoff 5, 15, 30, 60, 120 s (~4 min). Readable message. | ✅ "No connection, trying again…" while offline; the download resumed at the next retry after the network came back and finished without any action ([r1b_fixed](evaluation/logs/r1b_fixed.log), re-checked in [r1b_recheck](evaluation/logs/r1b_recheck.log)). |
| R1c | Search while offline | ⚠️ Readable ("Search failed · No connection to YouTube…", [img](evaluation/img/r1c_offline.png)) but the text said "the download is tried again", wrong for a search. | Message made general. | ✅ After reconnecting, the same search worked (1.0 s). |
| R2a | "Your cookies" chosen, cookie file deleted | ✅ Settings says "Your cookies · Sign in or import cookies first" ([img](evaluation/img/r2a_settings.png)); the engine falls back to no cookies ("Cookies in use: none") and downloads. | none | (This download hit the storage problem F3 below, unrelated to cookies.) |
| R2b | Expired and invalid cookies (fake file) | ✅ The engine uses the file; YouTube ignores the bad session; the song downloads normally (54 s). | none | – |
| R3a | Link to a video that doesn't exist | ✅ "Can't download from this link · Couldn't find this song on YouTube Music: <link>" ([img](evaluation/img/r3a_link.png)). | none | – |
| R3b | Extraction failure: a saved-queue entry for a song that doesn't exist, restored on start | ❌ Shown as "No connection, trying again…" and retried for minutes: the bridge turned *every* metadata error into a retryable error. | `SERVICE` (YouTube answered with an error) vs `CONNECTION` (couldn't reach it); "not available" errors get a readable message. | ✅ Fails at once: "This isn't available on YouTube Music: it may have been removed, be private, or be blocked here." with the details under it and Copy error ([img](evaluation/img/r3b_dialog.png)). Try again fails the same way, as it should. |
| R4 | App ended by the system mid-download (`kill -9`), app in the background | ✅ (week 3) Restarted by WorkManager within a second; the download went on from the saved queue. Today the saved queue was also used to inject R3b. | – | – |
| R5 | Crashes and ANRs over all of the above | ✅ none (crash buffer and dropbox). | – | – |

### F3: a fault found by accident: the storage provider's listings
During R2a a save failed with "Couldn't save it to your music folder: Failed to create unique
file". The music folder (granted through the Storage Access Framework) held **33** folders
`Big Baby Tape`, `Big Baby Tape (1)` … and 5 `DUPLICATE (n)`. Logging the provider's answers
showed why: from some point on, listing a folder returned **0 children** (no error, no
"loading" flag), even folders just created, while creating documents still worked. The app
trusted the empty listing and created a new artist folder for every song, until Android ran
out of unique names (32) and every later save of that artist failed.

The cause is in the platform's provider (it also hit the shell), but the app must cope:

| Change (`SafTrackDestination`) | Why |
|---|---|
| Folders found or created are remembered (one destination per granted folder) | no repeated listings, no duplicates within a run |
| An empty listing is read again (2 × 250 ms) before it's believed | short-lived empty answers |
| A child missing from the listing is looked up by its id (the phone's storage uses paths as ids) and checked by name | finds existing folders even when listings stay empty |
| A folder or file the provider renamed on creation ("X (1)") is deleted again; a renamed file means "exists", so it goes to `DUPLICATE` as muzlib intends | never leaves junk folders |
| If none of that works: "The music folder can't be read right now; try again later" | refuse rather than corrupt the library |

A second consequence: the engine records a track as downloaded **before** it is delivered, so
a track whose save failed was skipped on every later attempt and never reached the music
folder. `ExportingDownloader` now ends every download by delivering such leftovers (any audio
file still in the engine's private folder), with a unit test.

Result: a 13-track album by a new artist went into one folder; new and earlier stranded songs
by an artist with an existing folder went into that folder; all 5 stranded tracks were
delivered; the private folder is empty; no new duplicate folders ([storage_fix](evaluation/logs/storage_fix.log),
[leftovers](evaluation/logs/leftovers.log), [byid](evaluation/logs/byid.log)). The 33 old folders were left on the emulator.

## 2. Responsiveness

| # | Measure | Result |
|---|---|---|
| P1 | Cold start, 3 runs: activity shown (`am start -W` TotalTime) / Python engine ready | 2136 / 2654 ms, 1985 / 2431 ms, 2144 / 2390 ms. The engine starts on a background thread; the screen is usable before it's ready. |
| P2 | Search time, idle vs while an album downloads | idle: 2801 ms (first search, cold), 613, 695 ms · downloading: 721, 613, 729 ms. Downloads don't slow searches: they run on the engine's own Python thread, searches on the adapter's. |
| P3 | Frames while scrolling results (20 flings), `gfxinfo` | downloading: 361 frames, 19.9 % janky, p50 32 ms, p90 46 ms, p99 85 ms · idle: 332 frames, 42.8 % janky, p50 36 ms, p90 69 ms, p99 93 ms. Idle was *worse*: the emulator renders in software, so these numbers say nothing absolute, only that downloading doesn't make scrolling worse. A real device is needed for absolute frame times. |
| P4 | Work on the main thread | 0 StrictMode reports over a session using every engine call (start, search, album and artist pages, song window, stream and play, link, download), with the adapter reporting any engine call from the main thread. One "Skipped 59 frames" warning at one app start. |

## 3. Portability and reusability

| Measure | Value |
|---|---|
| muzlib core (Python) | 2272 non-blank lines (1699 before the project) |
| Changes to the core during the project | +788 / −114 lines in 7 files: typed errors, progress events, configuration, link support, new listings. **No Android-specific code**: the only mention of Android is a docstring. The same core still runs the CLI and the desktop app. |
| Reused unchanged (pip, inside the APK) | yt-dlp (~214 k lines), mutagen (~15 k), ytmusicapi (~6 k), requests, syncedlyrics (with a pure-Python rapidfuzz wheel) |
| Reused native tools | FFmpeg, FFprobe and QuickJS taken from the youtubedl-android AARs at build time |
| Written for Android | Java: core 1389 lines, Chaquopy adapter 366, UI 4005, work 221, storage 439, playback 88, composition root 92; Python glue: bridge and environment setup 710 lines; 59 unit tests (945 lines) |
| ABIs | arm64-v8a (phones; the author's Pixel 9) and x86_64 (emulator) from one build |
| Cost | APK 119 MB: per ABI ~56–60 MB of native code (FFmpeg alone 36 MB), 25 MB of Python packages, 10 MB dex. Engine start 2.4–2.7 s on the emulator. |

## Threats to validity
- One emulator, one run per fault scenario (three for timings); results from YouTube vary
  from day to day (e.g. search results, server answers).
- Network loss was simulated by switching interfaces off, not by packet loss or slow links.
- Frame times on the emulator aren't representative (software rendering).
- The storage fault (F3) appeared after hours of emulator use and couldn't be triggered on
  purpose; the fixes were verified while it was present.
- Not covered: a real ARM phone in this run, Android's 6-hour limit for `dataSync`
  foreground services, a reboot mid-queue.

## Changes made because of the evaluation
- **Try again** for failed downloads (`DownloadQueue.retry`, button in the failure dialog), 3 tests.
- `MuzlibException.Kind.CONNECTION`; network errors classified in the bridge; the queue retries
  only connection errors, with a ~4-minute backoff; 1 test (service errors aren't retried).
- Readable messages for no connection and "not available"; details kept for Copy error.
- `SafTrackDestination` made robust against empty listings (F3); one destination per folder.
- `ExportingDownloader` delivers tracks stranded by failed saves; 1 test.
- The download worker updates its notification and WorkManager progress only when they change
  (it wrote to WorkManager's database every second before).
- Debug instrumentation: timing log lines, StrictMode, and the main-thread check in the adapter.
